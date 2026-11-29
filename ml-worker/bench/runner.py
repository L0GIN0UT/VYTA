"""Benchmark runner (stub): iterate the dataset, call the pipeline, collect predictions.

Kcal computation needs the food catalog and is not wired yet; `kcal_fn` is the injection
point. Without it, only component metrics are produced.
"""

from __future__ import annotations

import argparse
import asyncio
import json
import time
from collections.abc import Callable, Sequence
from pathlib import Path
from typing import Any

from bench.dataset import Sample, load_dataset
from bench.metrics import NamedGrams, mae, mape, score_components
from worker.config import Settings
from worker.image import ImageError
from worker.parsing import ParseError
from worker.recognize import recognize_dish
from worker.schemas import Component
from worker.vlm_client import VlmClient, VlmError

KcalFn = Callable[[Sequence[Component]], float]


async def run_benchmark(
    samples: Sequence[Sample],
    data_dir: Path,
    settings: Settings,
    client: VlmClient,
    kcal_fn: KcalFn | None = None,
) -> dict[str, Any]:
    rows: list[dict[str, Any]] = []
    for s in samples:
        t0 = time.perf_counter()
        row: dict[str, Any] = {"id": s.id, "tags": s.tags}
        try:
            result = await recognize_dish(client, settings, (data_dir / s.image).read_bytes())
        except (VlmError, ParseError, ImageError) as e:
            row.update(valid=False, error=str(e))
        else:
            score = score_components(
                [NamedGrams(c.name, c.grams) for c in result.components],
                [NamedGrams(c.name, c.grams) for c in s.components],
            )
            row.update(
                valid=True,
                recall=score.recall,
                precision=score.precision,
                grams_mae=score.grams_mae,
                kcal_pred=kcal_fn(result.components) if kcal_fn else None,
                kcal_true=s.kcal_total,
            )
        row["latency_s"] = time.perf_counter() - t0
        rows.append(row)
    return {
        "prompt_version": settings.prompt_version,
        "model": settings.vlm_model,
        "summary": summarize(rows),
        "rows": rows,
    }


def summarize(rows: Sequence[dict[str, Any]]) -> dict[str, Any]:
    valid = [r for r in rows if r["valid"]]
    out: dict[str, Any] = {
        "n": len(rows),
        "valid_rate": len(valid) / len(rows) if rows else 0.0,
    }
    if valid:
        out["recall"] = sum(r["recall"] for r in valid) / len(valid)
        out["precision"] = sum(r["precision"] for r in valid) / len(valid)
    kc = [r for r in valid if r["kcal_pred"] is not None and (r["kcal_true"] or 0) > 0]
    if kc:
        preds = [r["kcal_pred"] for r in kc]
        trues = [r["kcal_true"] for r in kc]
        out["kcal_mae"] = mae(preds, trues)
        out["kcal_mape"] = mape(preds, trues)
    return out


async def _main(dataset: Path, out: Path) -> None:
    settings = Settings()
    samples = load_dataset(dataset)
    async with VlmClient(settings) as client:
        report = await run_benchmark(samples, dataset.parent, settings, client)
    text = json.dumps(report, ensure_ascii=False, indent=2)
    await asyncio.to_thread(out.write_text, text, encoding="utf-8")


if __name__ == "__main__":
    ap = argparse.ArgumentParser()
    ap.add_argument("dataset", type=Path)
    ap.add_argument("--out", type=Path, default=Path("bench/reports/report.json"))
    a = ap.parse_args()
    asyncio.run(_main(a.dataset, a.out))
