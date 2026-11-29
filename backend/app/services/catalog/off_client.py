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


class CircuitBreaker:
    """Opens after N consecutive failures for a fixed time, then lets a trial request through."""

    def __init__(self, failures: int, open_s: int, clock: Callable[[], float]) -> None:
        self._threshold = failures
        self._open_s = open_s
        self._clock = clock
        self._failures = 0
        self._open_until = 0.0

    def retry_after_s(self) -> int:
        """Seconds until requests are allowed again; 0 when closed (or a trial may go)."""
        remaining = self._open_until - self._clock()
        return math.ceil(remaining) if remaining > 0 else 0

    def record_success(self) -> None:
        self._failures = 0
        self._open_until = 0.0

    def record_failure(self) -> None:
        self._failures += 1
        if self._failures >= self._threshold:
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
        retry_after = self._breaker.retry_after_s()
        if retry_after:
            return OffUnavailable(retry_after, "circuit_open")
        s = self._settings
        allowed = await self._limiter.hit(
            RATE_LIMIT_KEY, limit=s.OFF_GLOBAL_RATE_LIMIT, window_s=s.OFF_GLOBAL_RATE_WINDOW_S
        )
        if not allowed.allowed:
            return OffUnavailable(allowed.retry_after_s, "rate_limited")
        try:
            async with asyncio.timeout(s.OFF_TOTAL_TIMEOUT_S):
                result = await self._request(gtin.off_code)
        except (TimeoutError, httpx.HTTPError, _UpstreamError) as exc:
            self._breaker.record_failure()
            reason = type(exc).__name__
            log.warning("off_unavailable", reason=reason)
            return OffUnavailable(DEFAULT_RETRY_AFTER_S, reason)
        self._breaker.record_success()
        return result

    async def _request(self, code: str) -> OffFound | OffNotFound:
        async with self._http.stream(
            "GET", f"{PRODUCT_PATH}{code}", params={"fields": FIELDS}
        ) as response:
            if response.status_code == HTTP_NOT_FOUND:
                return OffNotFound()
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
