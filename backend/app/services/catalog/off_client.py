"""Client for the Open Food Facts product API (the only outbound call of the backend).

Privacy and safety rules, enforced here and covered by tests:
- the request carries only the product code (path) and a fixed field list; no user, device or
  session identifiers, no client IP, no credentials; server cookies are never stored;
- redirects are not followed; the body is read as a capped stream; total time is bounded;
- every failure becomes a typed `OffUnavailable`; nothing is cached for it by the callers;
- a circuit breaker and a global (all users) rate limit protect OFF from us and us from OFF.
"""

import asyncio
import json
import math
import time
from collections.abc import Callable
from dataclasses import dataclass
from http.cookiejar import DefaultCookiePolicy
from typing import Any

import httpx
import structlog

from app.core.config import Settings
from app.core.gtin import Gtin
from app.core.ratelimit import RateLimiter

log = structlog.get_logger()

PRODUCT_PATH = "/api/v2/product/"
# Only what cleaning reads: keeps responses small and reveals nothing else.
FIELDS = ",".join(
    (
        "code",
        "product_name",
        "product_name_ru",
        "generic_name_ru",
        "brands",
        "nutriments",
        "serving_quantity",
        "serving_quantity_unit",
        "product_quantity",
        "product_quantity_unit",
        "countries_tags",
        "nutrition_data_per",
        "last_modified_t",
        "status",
    )
)
RATE_LIMIT_KEY = "off-global"
DEV_USER_AGENT = "VYTA-dev/0.1"
# Suggested client back-off when the failure itself gives no hint.
DEFAULT_RETRY_AFTER_S = 30
MAX_RETRY_AFTER_S = 300  # never let upstream park us for longer
HTTP_TOO_MANY_REQUESTS = 429
HTTP_OK = 200
HTTP_NOT_FOUND = 404


@dataclass(frozen=True)
class OffFound:
    product: dict[str, Any]


@dataclass(frozen=True)
class OffNotFound:
    pass


@dataclass(frozen=True)
class OffUnavailable:
    retry_after_s: int
    reason: str


OffResult = OffFound | OffNotFound | OffUnavailable


class _UpstreamError(Exception):
    """Any response or transport problem that must not be treated as an answer."""

    def __init__(self, message: str, retry_after_s: int | None = None) -> None:
        super().__init__(message)
        self.retry_after_s = retry_after_s


def parse_retry_after(value: str | None) -> int | None:
    """Delay-seconds form of Retry-After, bounded to 1..MAX_RETRY_AFTER_S; None if unusable."""
    if value is None or not value.strip().isdigit():
        return None
    seconds = int(value.strip())
    return min(seconds, MAX_RETRY_AFTER_S) if seconds > 0 else None


class CircuitBreaker:
    """Opens after N consecutive failures; after the pause one trial request probes upstream.

    States: closed, open (until `open_until`), half-open (pause over, failures still at the
    threshold: exactly one request may be in flight until it reports success or failure).
    """

    def __init__(self, failures: int, open_s: int, clock: Callable[[], float]) -> None:
        self._threshold = failures
        self._open_s = open_s
        self._clock = clock
        self._failures = 0
        self._open_until = 0.0
        self._trial_running = False

    def acquire(self) -> int:
        """0 = the request may go (and must report back); else seconds to wait."""
        remaining = self._open_until - self._clock()
        if remaining > 0:
            return math.ceil(remaining)
        if self._failures >= self._threshold:
            if self._trial_running:
                return 1
            self._trial_running = True
        return 0

    def release(self) -> None:
        """The request ended without an upstream verdict (e.g. cancelled)."""
        self._trial_running = False

    def record_success(self) -> None:
        self._failures = 0
        self._open_until = 0.0
        self._trial_running = False

    def record_failure(self, open_for_s: int | None = None) -> None:
        """`open_for_s`: upstream told us how long to stay away (Retry-After)."""
        self._trial_running = False
        self._failures += 1
        if open_for_s is not None:
            self._failures = max(self._failures, self._threshold)
            self._open_until = self._clock() + open_for_s
        elif self._failures >= self._threshold:
            self._open_until = self._clock() + self._open_s


class OffClient:
    def __init__(
        self,
        settings: Settings,
        limiter: RateLimiter,
        *,
        transport: httpx.AsyncBaseTransport | None = None,
        clock: Callable[[], float] = time.monotonic,
    ) -> None:
        self._settings = settings
        self._limiter = limiter
        self._breaker = CircuitBreaker(
            settings.OFF_CIRCUIT_FAILURES, settings.OFF_CIRCUIT_OPEN_S, clock
        )
        self._http = httpx.AsyncClient(
            base_url=settings.OFF_BASE_URL,
            headers={
                "User-Agent": settings.OFF_USER_AGENT.strip() or DEV_USER_AGENT,
                "Accept": "application/json",
                # Identity only: a compressed body could expand far past our size cap.
                "Accept-Encoding": "identity",
            },
            timeout=httpx.Timeout(
                settings.OFF_TOTAL_TIMEOUT_S, connect=settings.OFF_CONNECT_TIMEOUT_S
            ),
            follow_redirects=False,
            trust_env=False,  # no proxy / netrc credentials from the environment
            transport=transport,
        )
        # Never remember cookies OFF may set: nothing may link two requests.
        self._http.cookies.jar.set_policy(DefaultCookiePolicy(allowed_domains=[]))

    async def aclose(self) -> None:
        await self._http.aclose()

    async def fetch(self, gtin: Gtin) -> OffResult:
        wait = self._breaker.acquire()
        if wait:
            return OffUnavailable(wait, "circuit_open")
        s = self._settings
        try:
            allowed = await self._limiter.hit(
                RATE_LIMIT_KEY, limit=s.OFF_GLOBAL_RATE_LIMIT, window_s=s.OFF_GLOBAL_RATE_WINDOW_S
            )
            if not allowed.allowed:
                self._breaker.release()
                return OffUnavailable(allowed.retry_after_s, "rate_limited")
            async with asyncio.timeout(s.OFF_TOTAL_TIMEOUT_S):
                result = await self._request(gtin.off_code)
        except (TimeoutError, httpx.HTTPError, _UpstreamError) as exc:
            retry_after = exc.retry_after_s if isinstance(exc, _UpstreamError) else None
            self._breaker.record_failure(retry_after)
            reason = type(exc).__name__
            log.warning("off_unavailable", reason=reason)
            return OffUnavailable(retry_after or DEFAULT_RETRY_AFTER_S, reason)
        except BaseException:
            self._breaker.release()
            raise
        self._breaker.record_success()
        return result

    async def _request(self, code: str) -> OffFound | OffNotFound:
        async with self._http.stream(
            "GET", f"{PRODUCT_PATH}{code}", params={"fields": FIELDS}
        ) as response:
            if response.status_code == HTTP_NOT_FOUND:
                return OffNotFound()
            if response.status_code == HTTP_TOO_MANY_REQUESTS:
                raise _UpstreamError(
                    "rate limited", parse_retry_after(response.headers.get("retry-after"))
                )
            if response.status_code != HTTP_OK:
                raise _UpstreamError(f"status {response.status_code}")
            body = await self._read_capped(response)
        try:
            data = json.loads(body)
        except ValueError as exc:
            raise _UpstreamError("invalid json") from exc
        if not isinstance(data, dict):
            raise _UpstreamError("unexpected json shape")
        product = data.get("product")
        if data.get("status") != 1 or product is None:
            return OffNotFound()
        if not isinstance(product, dict):
            raise _UpstreamError("unexpected product shape")
        return OffFound(product)

    async def _read_capped(self, response: httpx.Response) -> bytes:
        limit = self._settings.OFF_MAX_RESPONSE_BYTES
        declared = response.headers.get("content-length", "")
        if declared.isdigit() and int(declared) > limit:
            raise _UpstreamError("response too large")
        body = bytearray()
        async for chunk in response.aiter_bytes():
            body.extend(chunk)
            if len(body) > limit:
                raise _UpstreamError("response too large")
        return bytes(body)
