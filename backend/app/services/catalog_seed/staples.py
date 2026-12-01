"""Reviewed name patterns of the Russian staples (see off_medians.py for the method).

Patterns run on the product name, lower-cased with ё folded to е. They are deliberately strict:
a staple must be the plain product ("Творог 5 %"), not a dessert, a drink or a flavoured variant.

Household units are the usual declared sizes of the plain product (a 250 ml glass (258 g of kefir),
a 200 g or 180 g curd pack, a 50 g syrnik, a 45 g glazed curd bar, a 10 g sushka, a 12 g dumpling,
a 30 g slice of bread, an 80 g sheet of lavash), not measurements of OFF data.
"""

import re

from app.services.catalog_seed.mapping import SeedUnit
from app.services.catalog_seed.off_medians import StapleRule

# Words that make a dairy product something else than the plain staple.
_NOT_PLAIN = (
    r"мягк|зерн|сливк|детск|агуш|творожок|творожн|глазир|сырок|сырки|десерт|масса|запеканк|сырник|"
    r"паста\b|мусс|йогурт|ванил|ягод|фрукт|крем|снек|шоколад|какао|кокос|мороженое|напиток|"
    r"коктейль|чипс|конфет|торт|печень|начинк|варен|изюм|курага|банан|клубник|вишн|персик|малин|"
    r"груш|яблок|черник|абрикос|слив|ананас|карамел|орех|сгущ|смородин|манго|для\s"
)
_BAKERY = r"сухар|крекер|чипс|хлебц|снек|сушк"


def pct(*values: str) -> str:
    """Fat percentages as printed on Russian packs: 5 %, 5%, 5,0 %, 1,8 %."""
    alternatives = "|".join(v.replace(".", "[.,]") for v in values)
    return rf"(?<![\d.,])(?:{alternatives})(?:[.,]0)?\s?%"


def _rule(
    slug: str,
    name: str,
    synonyms: str,
    include: str,
    exclude: str | None = None,
    units: str = "",
) -> StapleRule:
    parsed = tuple(
        SeedUnit(n.strip(), float(g))
        for n, _, g in (part.rpartition("=") for part in units.split(";") if part)
    )
    return StapleRule(
        slug=slug,
        name_ru=name,
        synonyms=tuple(s for s in synonyms.split(";") if s),
        include=re.compile(include),
        exclude=re.compile(exclude) if exclude else None,
        units=parsed,
    )


def _dairy(
    slug: str,
    name: str,
    word: str,
    percents: tuple[str, ...],
    synonyms: str,
    extra: str = "",
    units: str = "",
) -> StapleRule:
    percent = pct(*percents) + extra
    include = rf"\b{word}\w*\b.*(?:{percent})|(?:{percent}).*\b{word}\w*\b"
    return _rule(slug, name, synonyms, include, _NOT_PLAIN, units)


GLASS = "стакан=258"  # 250 ml of a 1.03 g/ml fermented milk
BRICK = "упаковка=200;пачка=180"

STAPLES: tuple[StapleRule, ...] = (
    _dairy(
        "tvorog-0",
        "Творог 0 %",
        "творог",
        ("0", "0.1", "0.5"),
        "творог обезжиренный;нежирный творог;творог без жира",
        r"|обезжирен",
        BRICK,
    ),
    _dairy("tvorog-2", "Творог 2 %", "творог", ("1.8", "2", "1.5"), "творог нежирный", "", BRICK),
    _dairy("tvorog-5", "Творог 5 %", "творог", ("5",), "творог", "", BRICK),
    _dairy("tvorog-9", "Творог 9 %", "творог", ("9",), "творог", "", BRICK),
    _dairy("kefir-1", "Кефир 1 %", "кефир", ("1",), "кефир", "", GLASS),
    _dairy("kefir-2.5", "Кефир 2,5 %", "кефир", ("2.5",), "кефир", "", GLASS),
    _dairy("kefir-3.2", "Кефир 3,2 %", "кефир", ("3.2",), "кефир", "", GLASS),
    # One row for 2,5 / 3,2 / 4 %: each alone has too few products on OFF.
    _dairy(
        "ryazhenka",
        "Ряженка",
        "ряженк",
        ("2.5", "3.2", "3.5", "4"),
        "топлёное молоко кисломолочное;кисломолочный напиток",
        "",
        GLASS,
    ),
    _rule("varenets", "Варенец", "ряженка;кисломолочный напиток", r"\bваренец\b|\bваренц"),
    _rule(
        "prostokvasha",
        "Простокваша",
        "кисломолочный напиток;кефир",
        r"\bпростокваш(?:а|и|у|ей)\b",
    ),
    _rule(
        "syrok-glazirovanny",
        "Сырок глазированный",
        "творожный сырок;сырок;глазированный сырок",
        r"(сырок|сырки)\b.*глазир|глазир\w*.*\b(сырок|сырки)",
        r"\bбатончик\w* для|продукт для|кето",
        "шт=45",
    ),
    _rule(
        "suluguni",
        "Сыр сулугуни",
        "сулугуни;сыр",
        r"\bсулугуни\b",
        r"ломтик|нарезк|копчен|снек|колбас|палочк",
    ),
    _rule(
        "adygeysky",
        "Сыр адыгейский",
        "адыгейский сыр;сыр;адыгейский",
        r"\bадыгейск\w*\b",
        r"копчен|снек|колбас|салат",
    ),
    _rule(
        "sgushchenka-varenaya",
        "Сгущённое молоко варёное",
        "сгущёнка варёная;варёная сгущёнка;сгущенка варенная;вареная сгущенка",
        r"^(?:молоко\s+)?сгущ\w*\s.*варен|^варен\w*\s+сгущ",
        r"вафл|сырок|сырки|трубочк|слойк|круассан|маффин|пломбир|мороженое|пряник|рулет|блин|масса|"
        r"карамел|орешк|рожок|торт|печень|конфет",
    ),
    _rule(
        "pelmeni",
        "Пельмени",
        "пельмени замороженные;пельмень",
        r"\bпельмен",
        r"бульон|соус|бесплатн|форма|мука|тесто для|картоф|тофу|немясо|чечев|фасол|капуст|гриб",
        "шт=12",
    ),
    _rule(
        "syrniki",
        "Сырники замороженные",
        "сырники;творожные сырники",
        r"\bсырник",
        r"мука|смесь|продукт для|кето",
        "шт=50",
    ),
    _rule(
        "hleb-borodinsky",
        "Хлеб бородинский",
        "бородинский хлеб;бородинский;хлеб ржаной",
        r"бородинск",
        _BAKERY + r"|гренк|отруб",
        "ломтик=30",
    ),
    _rule(
        "hleb-darnitsky",
        "Хлеб дарницкий",
        "дарницкий хлеб;дарницкий;хлеб ржано-пшеничный",
        r"хлеб\w*.*дарницк|дарницк\w*.*хлеб",
        _BAKERY + r"|балык|нарезк",
        "ломтик=30",
    ),
    _rule(
        "lavash-armyansky",
        "Лаваш армянский",
        "лаваш;армянский лаваш;лепёшка тонкая",
        r"\bлаваш",
        r"чипс|снек|хруст|начинк|рулет|с \w+ сыром|сухар",
        "лист=80",
    ),
    _rule(
        "sushki",
        "Сушки",
        "сушки;баранки;бублики сушёные",
        r"\bсушки\b|\bсушка\b",
        r"\bсушк\w* (для|из)|варен|ягод|хлебн\w* дом|таралли|цельнозерн",
        "шт=10",
    ),
    _rule(
        "vafli",
        "Вафли",
        "вафли;вафельное печенье",
        r"^вафл\w*|\bвафли\b",
        r"торт|рулет|шоколад|трубочк|сироп|конус|форма|мягк|стакан|мороженое|батончик|сгущ|варен|"
        r"венск|голландск|парижск|протеин|маскарпоне|с яблок",
    ),
    _rule(
        "kvas",
        "Квас",
        "квас хлебный;напиток квас",
        r"\bквас\b",
        r"сухой|концентрат|закваск|пряност|окрошк|бард|ржан\w* солод|набор|для окрошки",
        "стакан=250",
    ),
    _rule(
        "seld-solenaya",
        "Сельдь солёная",
        "сельдь;селёдка;селедка солёная;сельдь слабосолёная",
        r"\bсельд\w*|\bселед\w*",
        r"в масле|под шуб|салат|паштет|икра|майонез|рулет|маринован|копчен|сельдерей|консерв",
    ),
    _rule(
        "skumbria-hk",
        "Скумбрия холодного или горячего копчения",
        "скумбрия копчёная;скумбрия х/к;скумбрия г/к",
        r"скумбри\w*.*(копчен|х/к|г/к)|копчен\w*.*скумбри",
        r"паштет|масл|филе в|консерв|салат",
    ),
    _rule(
        "pechen-treski",
        "Печень трески",
        "печень трески консервированная;печень трески натуральная",
        r"печен\w* трески",
        r"паштет|салат|масса",
    ),
    _rule(
        "shproty",
        "Шпроты в масле",
        "шпроты;шпроты консервированные",
        r"\bшпрот",
        r"паштет|салат|масса|крем|намазка",
    ),
)
