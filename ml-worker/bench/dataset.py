"""Benchmark dataset loader (dataset.jsonl, one JSON object per line)."""

from __future__ import annotations

from pathlib import Path

from pydantic import BaseModel, ConfigDict, Field


class TruthComponent(BaseModel):
    model_config = ConfigDict(extra="forbid")

    food_id: str | None = None
    name: str
    grams: float = Field(gt=0)


class Sample(BaseModel):
    model_config = ConfigDict(extra="forbid")

    id: str
    image: str
    dish: str
    components: list[TruthComponent]
    kcal_total: float | None = None
    tags: list[str] = Field(default_factory=list)


def load_dataset(path: Path) -> list[Sample]:
    samples: list[Sample] = []
    for line in path.read_text(encoding="utf-8").splitlines():
        if line.strip():
            samples.append(Sample.model_validate_json(line))
    return samples
