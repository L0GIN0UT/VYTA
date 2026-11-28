"""Recognition pipeline: prepare image -> VLM -> parse, with bounded repair retries."""

from __future__ import annotations

from pathlib import Path
from typing import Any

from worker.config import Settings
from worker.image import prepare_image
from worker.parsing import ParseError, parse_recognition
from worker.schemas import RecognitionResult
from worker.vlm_client import VlmClient

PROMPTS_DIR = Path(__file__).parent / "prompts"

REPAIR_PROMPT = (
    "Предыдущий ответ не прошёл проверку: {error}. "
    "Верни ТОЛЬКО корректный JSON-объект по заданной схеме, без пояснений."
)


def load_prompt(version: str) -> str:
    path = PROMPTS_DIR / f"{version}.md"
    if path.resolve().parent != PROMPTS_DIR.resolve() or not path.is_file():
        raise FileNotFoundError(f"unknown prompt version: {version}")
    return path.read_text(encoding="utf-8").strip()


async def recognize_dish(
    client: VlmClient, settings: Settings, image_bytes: bytes
) -> RecognitionResult:
    """Run recognition; raises ParseError after exhausting repair attempts."""
    jpeg = prepare_image(image_bytes, settings.max_image_side_px)
    prompt = load_prompt(settings.prompt_version)
    extra: list[dict[str, Any]] = []
    last_error: ParseError | None = None
    for _ in range(settings.vlm_max_repair_attempts + 1):
        text = await client.complete(jpeg, prompt, extra or None)
        try:
            return parse_recognition(text)
        except ParseError as e:
            last_error = e
            extra = [
                {"role": "assistant", "content": text[:2000]},
                {"role": "user", "content": REPAIR_PROMPT.format(error=str(e)[:300])},
            ]
    assert last_error is not None  # noqa: S101
    raise last_error
