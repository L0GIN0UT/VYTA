import pytest

from bench.metrics import (
    NamedGrams,
    mae,
    mape,
    names_match,
    score_components,
    share_within_abs,
    share_within_rel,
)


def test_mae() -> None:
    assert mae([100, 200], [110, 180]) == pytest.approx(15.0)


def test_mape() -> None:
    # (10/110 + 20/180) / 2
    assert mape([100, 200], [110, 180]) == pytest.approx(0.101010, abs=1e-6)


def test_mape_zero_true_rejected() -> None:
    with pytest.raises(ValueError, match="positive"):
        mape([1], [0])


def test_length_mismatch_rejected() -> None:
    with pytest.raises(ValueError, match="equal-length"):
        mae([1, 2], [1])


def test_share_within() -> None:
    assert share_within_abs([100, 200], [110, 180], 10) == 0.5
    assert share_within_rel([100, 200], [110, 180], 0.1) == 0.5
    assert share_within_rel([100, 200], [110, 180], 0.2) == 1.0


def test_names_match() -> None:
    assert names_match("Гречка  отварная", "гречка отварная.")
    assert names_match("Ёж", "еж")
    assert not names_match("гречка", "гречка отварная")
    assert not names_match("", "")


def test_score_components() -> None:
    pred = [NamedGrams("гречка", 150), NamedGrams("курица", 100), NamedGrams("масло", 5)]
    true = [
        NamedGrams("Гречка", 160),
        NamedGrams("курица", 120),
        NamedGrams("рис", 100),
        NamedGrams("яйцо", 50),
    ]
    s = score_components(pred, true)
    assert s.matched == 2
    assert s.recall == pytest.approx(0.5)
    assert s.precision == pytest.approx(2 / 3)
    assert s.grams_mae == pytest.approx(15.0)
    # (10/160 + 20/120) / 2
    assert s.grams_mape == pytest.approx(0.114583, abs=1e-6)


def test_score_one_to_one() -> None:
    s = score_components([NamedGrams("a", 10), NamedGrams("a", 10)], [NamedGrams("a", 10)])
    assert s.matched == 1
    assert s.recall == 1.0
    assert s.precision == 0.5


def test_score_no_matches() -> None:
    s = score_components([NamedGrams("a", 1)], [NamedGrams("b", 1)])
    assert (s.recall, s.precision, s.grams_mae, s.grams_mape) == (0.0, 0.0, None, None)
