# 09. Штрихкоды и «Честный знак»

Разбор кода — полностью офлайн, чистая функция `BarcodeParser.parse(raw, format)` в `shared/commonMain/barcode` (срез 4.5a, есть). Серверная часть поиска продукта (каталог, Open Food Facts, поиск по названию) — срез 4.5b, PR A (есть). Клиентский слой каталога и поиск по коду (PR B) и камера со сканером (PR C, [ADR-0012](../adr/0012-barcode-decoder-zxing-cpp.md)) есть.

## Разбор кода (есть, 4.5a)

```mermaid
flowchart TD
    Scan["Скан камерой: строка + символика<br/>(CameraX + zxing-cpp, офлайн)"] --> Chars{"только печатные символы и GS?"}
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

## Камера и анализатор кадров (есть, 4.5b PR C)

```mermaid
flowchart TD
    Cam["CameraX: Preview + ImageAnalysis<br/>около 1280x720, только последний кадр"] --> Crop["Обрезка по рамке видоискателя<br/>(ViewfinderCrop)"]
    Crop --> Dec["zxing-cpp: EAN-13/8, UPC-A/E,<br/>DataMatrix, Code 128, QR"]
    Dec --> Proc["ScanFrameProcessor (shared)<br/>BarcodeParser: строка → GTIN-14"]
    Proc --> Raw["Исходная строка здесь и остаётся:<br/>не логируется, не хранится, дальше не передаётся"]
    Proc -- "верный код" --> Stop["Product: чтение останавливается"]
    Proc -- "купон, книга, внутримагазинный" --> NotProd["NotAProduct: чтение останавливается"]
    Proc -- "ссылка в QR: два совпадающих чтения подряд" --> NotProd
    Proc -- "неверная контрольная цифра" --> Cam
    Stop --> Lookup["ScannerViewModel → LookupBarcode(gtin14)"]
    Lookup --> Sheet["Лист: найден, не найден, ищем,<br/>проверить цифры, отложен, пауза, не продукт"]
    Sheet -- "«Сканировать дальше»" --> Cam
```

Анализатор всегда закрывает кадр (`finally`). Включается и выключается экраном: пока открыт лист, камера кадры не читает.

## Поиск продукта по GTIN (4.5b)

Клиентская цепочка (`LookupBarcode`: свой продукт, кэш каталога, сеть, отложенный код; есть) и серверная часть (есть, [api/catalog.md](../api/catalog.md), [ADR-0010](../adr/0010-catalog-open-food-facts.md)).

```mermaid
flowchart TD
    G["Product.gtin14"] --> Own{"свой продукт<br/>(origin local, gtin14)?"}
    Own -- "да" --> Card["Карточка продукта, меньше 1 с, офлайн"]
    Own -- "нет" --> Cache{"кэш каталога<br/>(origin catalog, gtin14)?"}
    Cache -- "да" --> Card
    Cache -. "фоном, If-None-Match" .-> Server
    Cache -- "нет" --> Net{"есть сеть и сервер?"}
    Net -- "нет" --> Save["Сохранить код в pending_lookups,<br/>повтор при появлении сети<br/>(1 мин → 6 ч, до 10 попыток, 7 суток, до 50 кодов)"]
    Save --> Manual
    Net -- "да" --> Server["GET /v1/foods/by-gtin/{gtin}"]
    Server --> Result{"ответ сервера"}
    Result -- "found" --> Store["Сохранить в кэш каталога<br/>(только чтение, не в outbox)"]
    Result -- "needs_review" --> Draft["Форма с предзаполнением:<br/>«из Open Food Facts, проверьте»"]
    Result -- "404 food_not_found" --> Label{"сфотографировать этикетку?"}
    Result -- "503 upstream_unavailable" --> Save
    Label -- "да" --> Vlm["VLM читает таблицу пищевой ценности<br/>(4.7) → предзаполненная форма"]
    Label -- "нет" --> Manual["Ручной ввод продукта"]
    Draft --> NewFood
    Vlm --> NewFood["Новый продукт: source = user,<br/>status = private (виден только автору);<br/>pending — только если автор предложил его в каталог"]
    Manual --> NewFood
    Store --> Card
    NewFood --> Card
```

Без сети доступны только локальный кэш и ручной ввод. Повторный скан уже известного продукта работает без сети.

### Что происходит на сервере

```mermaid
flowchart TD
    Req["by-gtin: GTIN проверен,<br/>не внутримагазинный, не купон, не книга"] --> Own{"свой продукт с этим GTIN<br/>(любой статус)?"}
    Own -- "да" --> Found
    Own -- "нет" --> Appr{"одобренный: admin, затем off,<br/>затем чужой user?"}
    Appr -- "да" --> Found["found (+ ETag);<br/>старше 30 суток — фоновое обновление"]
    Appr -- "нет" --> Neg{"свежий негативный кэш<br/>barcode_lookups (168 ч)?"}
    Neg -- "not_found" --> NF["404 food_not_found"]
    Neg -- "needs_review" --> NR["needs_review (черновик из кэша)"]
    Neg -- "нет записи" --> Off["Запрос к OFF: один на GTIN,<br/>общий лимит, предохранитель"]
    Off -- "сбой" --> Unav["503 + Retry-After, ничего не кэшируется"]
    Off -- "не знает код" --> Cache404["записать not_found"]
    Cache404 --> NF
    Off -- "нашёл" --> Clean{"очистка и проверки:<br/>данные полные, правдоподобные,<br/>энергия сходится?"}
    Clean -- "да" --> Approved["сохранить source=off, approved"]
    Approved --> Found
    Clean -- "нет" --> Quar["карантин: pending, без владельца,<br/>невидим всем; черновик в barcode_lookups"]
    Quar --> NR
```

Чужой `private`/`pending` продукт с тем же GTIN в цепочку не попадает: он виден только автору.
