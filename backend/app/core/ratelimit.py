import time
from collections import OrderedDict, deque
from collections.abc import Callable
from dataclasses import dataclass
from typing import Protocol


@dataclass(frozen=True)
class RateLimitResult:
    allowed: bool
    retry_after_s: int = 0


class RateLimiter(Protocol):
    """Counts an attempt for `key` and says whether it is within `limit` per `window_s`.

    Async so a Postgres/Redis-backed implementation can replace the in-memory one.
    """

    async def hit(self, key: str, *, limit: int, window_s: int) -> RateLimitResult: ...


class InMemoryRateLimiter:
    """Sliding-window log per key. Process-local (MVP, single backend instance).

    Memory is bounded: at most `max_keys` keys (least recently used evicted first), and a full
    sweep of expired keys runs at most once per `sweep_interval_s` (amortized, not per call).
    """

    def __init__(
        self,
        clock: Callable[[], float] = time.monotonic,
        *,
        max_keys: int = 10_000,
        sweep_interval_s: float = 60.0,
    ) -> None:
        self._clock = clock
        self._max_keys = max_keys
        self._sweep_interval_s = sweep_interval_s
        self._next_sweep = clock() + sweep_interval_s
        # key -> (window_s, hits); ordered by last use, oldest first.
        self._entries: OrderedDict[str, tuple[int, deque[float]]] = OrderedDict()

    def __len__(self) -> int:
        return len(self._entries)

    async def hit(self, key: str, *, limit: int, window_s: int) -> RateLimitResult:
        now = self._clock()
        if now >= self._next_sweep:
            self._sweep(now)
        entry = self._entries.pop(key, None)
        hits = entry[1] if entry else deque()
        while hits and hits[0] <= now - window_s:
            hits.popleft()
        allowed = len(hits) < limit
        if allowed:
            hits.append(now)
        self._entries[key] = (window_s, hits)  # re-insert = most recently used
        while len(self._entries) > self._max_keys:
            self._entries.popitem(last=False)
        if allowed:
            return RateLimitResult(allowed=True)
        retry = int(hits[0] + window_s - now) + 1
        return RateLimitResult(allowed=False, retry_after_s=max(retry, 1))

    def _sweep(self, now: float) -> None:
        self._next_sweep = now + self._sweep_interval_s
        for key in list(self._entries):
            window_s, hits = self._entries[key]
            while hits and hits[0] <= now - window_s:
                hits.popleft()
            if not hits:
                del self._entries[key]
