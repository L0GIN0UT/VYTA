import io
import json
from pathlib import Path

import httpx
import respx
from PIL import Image

from bench.dataset import load_dataset
from bench.runner import run_benchmark
from worker.config import Settings
from worker.schemas import Component
from worker.vlm_client import VlmClient

URL = "http://vlm.test/v1/chat/completions"
GOOD = {
    "dish": "гречка с курицей",
    "components": [
        {"name": "гречка отварная", "grams": 150, "confidence": 0.8},
        {"name": "масло", "grams": 5, "confidence": 0.3},
    ],
}


def _write_dataset(tmp_path: Path) -> Path:
    (tmp_path / "images").mkdir()
    buf = io.BytesIO()
    Image.new("RGB", (64, 64), (10, 120, 10)).save(buf, format="JPEG")
    rows = []
    for i in range(2):
        (tmp_path / "images" / f"{i}.jpg").write_bytes(buf.getvalue())
        rows.append(
            {
                "id": f"s{i}",
                "image": f"images/{i}.jpg",
                "dish": "гречка",
                "components": [
                    {"name": "гречка отварная", "grams": 160},
                    {"name": "курица", "grams": 100},
                ],
                "kcal_total": 400,
                "tags": ["home"],
            }
        )
    path = tmp_path / "dataset.jsonl"
    path.write_text("\n".join(json.dumps(r, ensure_ascii=False) for r in rows), encoding="utf-8")
    return path


@respx.mock
async def test_runner_iterates_dataset(tmp_path: Path) -> None:
    path = _write_dataset(tmp_path)
    content = json.dumps(GOOD, ensure_ascii=False)
    good = httpx.Response(200, json={"choices": [{"message": {"content": content}}]})
    bad = httpx.Response(200, json={"choices": [{"message": {"content": "garbage"}}]})
    # sample 0: valid; sample 1: garbage twice (initial + 1 repair) -> invalid
    route = respx.post(URL).mock(side_effect=[good, bad, bad])
    settings = Settings(_env_file=None, vlm_base_url="http://vlm.test")
    samples = load_dataset(path)

    def kcal(comps: list[Component] | object) -> float:
        return 420.0

    async with VlmClient(settings) as client:
        report = await run_benchmark(samples, tmp_path, settings, client, kcal_fn=kcal)

    assert route.call_count == 3
    rows = report["rows"]
    assert rows[0]["valid"] is True
    assert rows[0]["recall"] == 0.5
    assert rows[0]["precision"] == 0.5
    assert rows[1]["valid"] is False
    s = report["summary"]
    assert s["n"] == 2
    assert s["valid_rate"] == 0.5
    assert s["kcal_mae"] == 20.0
