# 09. Штрихкоды и «Честный знак»

Разбор кода — полностью офлайн, чистая функция `BarcodeParser.parse(raw, format)` в `shared/commonMain/barcode` (срез 4.5a, есть). Камера и распознавание символов (CameraX + ML Kit Barcode, bundled) и цепочка поиска продукта — срез 4.5b, планируется.

## Разбор кода (есть, 4.5a)

```mermaid
flowchart TD
    Scan["Скан камерой: строка + символика<br/>(CameraX + ML Kit, планируется 4.5b)"] --> Chars{"только печатные символы и GS?"}
    Chars -- "нет" --> Bad["Invalid ILLEGAL_CHARACTER"]
    Chars -- "да" --> Aim["Снять AIM-префикс, если есть<br/>]E0 ]E3 ]E4 ]C1 ]d1 ]d2 ]Q3"]
    Aim --> Route{"символика"}
    Route -- "EAN-13, EAN-8, UPC-A, UPC-E" --> Retail["Розничный код<br/>UPC-E разворачивается в UPC-A"]
    Route -- "DataMatrix, GS1-128, QR" --> Gs1["GS1: строка элементов с FNC1 и GS,<br/>HRI в скобках или GS1 Digital Link"]
    Route -- "не указана" --> Guess{"только цифры?"}
    Guess -- "да" --> Retail
    Guess -- "нет" --> Gs1
    Gs1 --> Ai01{"есть Application Identifier 01<br/>(GTIN-14)?"}
    Ai01 -- "нет" --> NoGtin["Invalid NO_GTIN или MALFORMED_GS1"]
    Ai01 -- "да" --> Drop["Серийный номер (21) и криптохвост (91, 92, 93)<br/>только отделяются и отбрасываются:<br/>не возвращаются, не хранятся, не логируются"]
    Retail --> Check{"контрольная цифра верна?"}
    Drop --> Check
    Check -- "нет" --> BadCd["Invalid BAD_CHECK_DIGIT"]
    Check -- "да" --> Norm["GTIN-14 с ведущими нулями<br/>+ вид для показа: EAN-13, EAN-8 или UPC-A"]
    Norm --> Kind{"префикс"}
    Kind -- "02, 04, 20–29" --> InStore["NotAProduct IN_STORE"]
    Kind -- "05, 98, 99" --> Coupon["NotAProduct COUPON"]
    Kind -- "977–979" --> Book["NotAProduct BOOK"]
    Kind -- "индикатор 9 у GTIN-14" --> Var["NotAProduct VARIABLE_MEASURE"]
    Kind -- "остальные" --> Product["Product: gtin14, gtinDisplay,<br/>source, hasSerial, hasCryptoKey"]
```

- DataMatrix «Честного знака» — это GS1 DataMatrix: нужен только GTIN из Application Identifier 01. Официальное API «Честного знака» не используется (требует регистрации участника оборота и не содержит БЖУ).
- Флаги `hasSerial` и `hasCryptoKey` говорят только о том, что поля были в коде; их значения парсер не выдаёт.
- Фикстуры тестов не содержат реальных серийных номеров.

## Поиск продукта по GTIN (планируется, 4.5b)

```mermaid
flowchart TD
    G["Product.gtin14"] --> Cache{"есть в локальной БД<br/>(foods.gtin)?"}
    Cache -- "да" --> Card["Карточка продукта, меньше 1 с, офлайн"]
    Cache -- "нет" --> Net{"есть сеть и сервер?"}
    Net -- "нет" --> Save["Сохранить код, искать при появлении сети"]
    Save --> Manual
    Net -- "да" --> Catalog{"GET /v1/foods/by-gtin:<br/>есть в общем каталоге?<br/>(одобренные + свои pending)"}
    Catalog -- "да" --> Store["Сохранить в локальный кэш"]
    Catalog -- "нет" --> Off{"сервер нашёл в Open Food Facts?"}
    Off -- "да" --> OffSave["Нормализовать в foods (source = off),<br/>закэшировать в каталоге"]
    OffSave --> Store
    Off -- "нет" --> Label{"сфотографировать этикетку?"}
    Label -- "да" --> Vlm["VLM читает таблицу пищевой ценности<br/>(4.7) → предзаполненная форма"]
    Label -- "нет" --> Manual["Ручной ввод продукта"]
    Vlm --> NewFood["Новый продукт: source = user,<br/>status = pending (виден автору сразу)"]
    Manual --> NewFood
    Store --> Card
    NewFood --> Card
```

Без сети доступны только локальный кэш и ручной ввод. Повторный скан уже известного продукта работает без сети.
