"""Worker entrypoint: placeholder poll loop and a `--once --image` manual mode."""

from __future__ import annotations

import argparse
import asyncio
import logging
import signal
import sys
from pathlib import Path

import structlog

from worker.config import Settings
from worker.recognize import recognize_dish
from worker.vlm_client import VlmClient, VlmError

log = structlog.get_logger()


def configure_logging(level: str) -> None:
    structlog.configure(
        processors=[
            structlog.processors.add_log_level,
            structlog.processors.TimeStamper(fmt="iso"),
            structlog.processors.JSONRenderer(),
        ],
        wrapper_class=structlog.make_filtering_bound_logger(logging.getLevelName(level.upper())),
        logger_factory=structlog.PrintLoggerFactory(file=sys.stderr),
    )


def install_signal_handlers(stop: asyncio.Event) -> None:
    loop = asyncio.get_running_loop()
    for sig in (signal.SIGINT, signal.SIGTERM):
        try:
            loop.add_signal_handler(sig, stop.set)
        except NotImplementedError:  # Windows event loop
            signal.signal(sig, lambda *_: loop.call_soon_threadsafe(stop.set))


async def run_once(settings: Settings, image_path: Path) -> int:
    data = await asyncio.to_thread(image_path.read_bytes)
    async with VlmClient(settings) as client:
        try:
            result = await recognize_dish(client, settings, data)
        except VlmError as e:
            log.error("vlm_error", error=str(e))
            return 2
        except ValueError as e:  # ParseError / ImageError
            log.error("invalid_result", error=str(e))
            return 3
    print(result.model_dump_json(indent=2))
    return 0


async def run_loop(settings: Settings) -> int:
    """Placeholder: job claiming against the backend is not implemented yet."""
    stop = asyncio.Event()
    install_signal_handlers(stop)
    log.info("worker_started", model=settings.vlm_model, prompt=settings.prompt_version)
    while not stop.is_set():
        # TODO: claim job -> download image -> recognize_dish -> post result.
        # On VlmUnavailable: exponential backoff (capped) before the next claim.
        log.debug("poll_idle")
        try:
            await asyncio.wait_for(stop.wait(), timeout=settings.poll_interval_s)
        except TimeoutError:
            pass
    log.info("worker_stopped")
    return 0


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(prog="vyta-ml-worker")
    parser.add_argument("--once", action="store_true", help="recognize one local image and exit")
    parser.add_argument("--image", type=Path, help="image path (with --once)")
    args = parser.parse_args(argv)
    if args.once and args.image is None:
        parser.error("--once requires --image")
    settings = Settings()
    configure_logging(settings.log_level)
    if args.once:
        return asyncio.run(run_once(settings, args.image))
    return asyncio.run(run_loop(settings))


if __name__ == "__main__":
    raise SystemExit(main())
