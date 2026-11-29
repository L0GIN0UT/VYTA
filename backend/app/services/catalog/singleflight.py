import asyncio
import functools
from collections.abc import Awaitable, Callable


class SingleFlight[T]:
    """Concurrent callers with the same key share one execution and its result.

    The work runs as its own task, so a caller that disconnects (is cancelled) does not abort
    the shared fetch for the others. Process-local, like the rate limiter.
    """

    def __init__(self) -> None:
        self._tasks: dict[str, asyncio.Task[T]] = {}

    def in_flight(self, key: str) -> bool:
        return key in self._tasks

    async def run(self, key: str, factory: Callable[[], Awaitable[T]]) -> T:
        task = self._tasks.get(key)
        if task is None:
            task = asyncio.ensure_future(factory())
            self._tasks[key] = task
            task.add_done_callback(functools.partial(self._finish, key))
        return await asyncio.shield(task)

    def _finish(self, key: str, task: asyncio.Task[T]) -> None:
        self._tasks.pop(key, None)
        if not task.cancelled():
            task.exception()  # mark as retrieved: waiters re-raise it, nobody may be left
