# Benchmark harness

Implements the plan in `docs/ml/benchmark-plan.md`. The dataset itself lives outside the
public repo; put it under `bench/data/` (git-ignored).

## dataset.jsonl

One JSON object per line, image paths relative to the file:

```json
{"id": "2026-12-01-lunch-01", "image": "images/2026-12-01-lunch-01.jpg",
 "dish": "гречка с куриной грудкой",
 "components": [{"food_id": "abc", "name": "гречка отварная", "grams": 152}],
 "kcal_total": 488, "tags": ["mixed_plate", "home"]}
```

(Each record is a single line in the real file.) Unknown fields are rejected. `food_id`
and `kcal_total` are optional (cafe dishes without exact grams can omit `kcal_total`).

## Metrics (`metrics.py`)

MAE / MAPE (fraction), share within abs/rel tolerance, component recall/precision, grams
MAE/MAPE on matched components. Name matching is a normalized exact match (casefold,
yo->ye, punctuation removed, whitespace collapsed), one-to-one greedy. Catalog-based
matching and kcal computation are not wired yet (`runner.py` takes a `kcal_fn`).

## Run

    uv run python -m bench.runner bench/data/dataset.jsonl --out bench/reports/report.json

Any prompt/model/schema change needs a run (regression gate, plan section 6).
