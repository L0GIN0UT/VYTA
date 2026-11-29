import json

import pytest

from worker.parsing import ParseError, extract_json, normalize_name, parse_recognition
from worker.schemas import RecognitionResult

VALID = {
    "dish": "гречка с курицей",
    "components": [
        {"name": "гречка отварная", "grams": 150, "confidence": 0.8},
        {"name": "куриная грудка жареная", "grams": 120, "confidence": 0.7},
    ],
}


def test_valid_plain() -> None:
    r = parse_recognition(json.dumps(VALID, ensure_ascii=False))
    assert isinstance(r, RecognitionResult)
    assert r.dish == "гречка с курицей"
    assert [c.grams for c in r.components] == [150, 120]


def test_fenced_with_leading_text() -> None:
    text = "Вот ответ:\n```json\n" + json.dumps(VALID, ensure_ascii=False) + "\n```\nГотово."
    assert len(parse_recognition(text).components) == 2


def test_garbage_raises() -> None:
    with pytest.raises(ParseError):
        parse_recognition("I cannot help with that")
    with pytest.raises(ParseError):
        parse_recognition("{not json")
    with pytest.raises(ParseError):
        extract_json("[1, 2, 3]")


def test_out_of_bounds_clamped() -> None:
    raw = {
        "dish": "x",
        "components": [
            {"name": "a", "grams": 99999, "confidence": 7},
            {"name": "b", "grams": 0.2, "confidence": -1},
            {"name": "c", "grams": 0, "confidence": 0.5},
            {"name": "d", "grams": -5, "confidence": 0.5},
        ],
    }
    r = parse_recognition(json.dumps(raw))
    assert [(c.name, c.grams, c.confidence) for c in r.components] == [
        ("a", 2000.0, 1.0),
        ("b", 1.0, 0.0),
    ]


def test_all_dropped_raises() -> None:
    raw = {"dish": "x", "components": [{"name": "a", "grams": 0, "confidence": 0.5}]}
    with pytest.raises(ParseError):
        parse_recognition(json.dumps(raw))


def test_duplicates_merged() -> None:
    raw = {
        "dish": "салат",
        "components": [
            {"name": "  Огурец  свежий ", "grams": 50, "confidence": 0.4},
            {"name": "огурец свежий.", "grams": 30, "confidence": 0.9},
            {"name": "помидор", "grams": 40, "confidence": 0.5},
        ],
    }
    r = parse_recognition(json.dumps(raw, ensure_ascii=False))
    assert len(r.components) == 2
    assert r.components[0].name == "Огурец свежий"
    assert r.components[0].grams == 80
    assert r.components[0].confidence == 0.9


def test_merged_sum_capped() -> None:
    raw = {
        "dish": "x",
        "components": [
            {"name": "a", "grams": 1500, "confidence": 0.5},
            {"name": "A", "grams": 1500, "confidence": 0.5},
        ],
    }
    assert parse_recognition(json.dumps(raw)).components[0].grams == 2000


def test_unknown_fields_rejected() -> None:
    top = {**VALID, "kcal": 500}
    with pytest.raises(ParseError):
        parse_recognition(json.dumps(top, ensure_ascii=False))
    comp = {
        "dish": "x",
        "components": [{"name": "a", "grams": 5, "confidence": 0.5, "kcal": 10}],
    }
    with pytest.raises(ParseError):
        parse_recognition(json.dumps(comp))


def test_too_many_components_rejected() -> None:
    raw = {
        "dish": "x",
        "components": [{"name": f"item{i}", "grams": 5, "confidence": 0.5} for i in range(16)],
    }
    with pytest.raises(ParseError):
        parse_recognition(json.dumps(raw))


def test_wrong_types_rejected() -> None:
    raw = {"dish": "x", "components": [{"name": "a", "grams": "lots", "confidence": 0.5}]}
    with pytest.raises(ParseError):
        parse_recognition(json.dumps(raw))
    with pytest.raises(ParseError):
        parse_recognition(json.dumps({"dish": "x", "components": "none"}))
    with pytest.raises(ParseError):
        parse_recognition(json.dumps({"components": VALID["components"]}))


def test_long_name_truncated() -> None:
    raw = {"dish": "x", "components": [{"name": "я" * 500, "grams": 5, "confidence": 0.5}]}
    assert len(parse_recognition(json.dumps(raw, ensure_ascii=False)).components[0].name) == 100


def test_normalize_name() -> None:
    assert normalize_name("  Ёжик, В  Тумане! ") == "ежик в тумане"
