"""Recognition result schema (docs/architecture.md section 4). Strict, no extra fields."""

from __future__ import annotations

from typing import Any

from pydantic import BaseModel, ConfigDict, Field

MIN_GRAMS = 1.0
MAX_GRAMS = 2000.0
MAX_COMPONENTS = 15
MAX_NAME_LEN = 100
MAX_DISH_LEN = 200


class Component(BaseModel):
    model_config = ConfigDict(extra="forbid")

    name: str = Field(min_length=1, max_length=MAX_NAME_LEN)
    grams: float = Field(ge=MIN_GRAMS, le=MAX_GRAMS)
    confidence: float = Field(ge=0.0, le=1.0)


class RecognitionResult(BaseModel):
    model_config = ConfigDict(extra="forbid")

    dish: str = Field(min_length=1, max_length=MAX_DISH_LEN)
    components: list[Component] = Field(min_length=1, max_length=MAX_COMPONENTS)


def json_schema() -> dict[str, Any]:
    """JSON schema passed to the server for constrained decoding."""
    return RecognitionResult.model_json_schema()
