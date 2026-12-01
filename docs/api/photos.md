# API: фото блюда и этикетки (срез 4.7)

Контракт между backend, клиентом и ML-воркером. Тела — JSON (кроме загрузки и изображения), ошибки — `application/problem+json` (RFC 9457) с полем `code`, как в [auth.md](auth.md). Решения — [ADR-0016](../adr/0016-photo-pipeline.md) (очередь, воркер, хранение, согласие) и [ADR-0017](../adr/0017-photo-drafts-client.md) (черновики на клиенте).

Публичные маршруты `/v1/photos*` и `/v1/me/photo-consent` требуют `Authorization: Bearer` пользователя и работают только с его задачами. **Чужая задача неотличима от несуществующей: `404 photo_not_found`** на любом маршруте, включая `PUT` с чужим `job_id`. `job_id` — UUID версии 7 в каноническом виде (нижний регистр, с дефисами); иное в пути или в `ids` — `422 validation_error`. Время — миллисекунды Unix (как в [catalog.md](catalog.md)).

## Эндпоинты

| Метод и путь | Назначение | Успех | Ошибки |
|---|---|---|---|
| `PUT /v1/photos/{job_id}` | загрузить фото, создать задачу | `202 {job}` — создана; `200 {job}` — повтор той же загрузки | `401`, `404 photo_not_found`, `409 job_id_reused`, `413 payload_too_large`, `415 unsupported_media_type`, `422 image_invalid`, `422 validation_error`, `429 photo_quota`, `429 rate_limited` |
| `GET /v1/photos/{job_id}` | статус и результат | `200 {job}` | `401`, `404 photo_not_found`, `422 validation_error`, `429 rate_limited` |
| `GET /v1/photos?ids=a,b,…` | статусы пачкой (до 50 id) | `200 { jobs, missing }` | `401`, `422 validation_error`, `429 rate_limited` |
| `GET /v1/photos?active=true` | незавершённые задачи (`queued`, `processing`), до 50, новые первыми | `200 { jobs, missing: [] }` | `401`, `422 validation_error`, `429 rate_limited` |
| `DELETE /v1/photos/{job_id}` | отменить задачу | `204` (идемпотентно) | `401`, `404 photo_not_found`, `422 validation_error`, `429 rate_limited` |
| `POST /v1/photos/{job_id}/confirmation` | сообщить подтверждённый состав | `204` (идемпотентно) | `401`, `404 photo_not_found`, `409 photo_not_done`, `422 validation_error`, `429 rate_limited` |
| `GET /v1/me/photo-consent` | согласие «Помочь улучшить распознавание» | `200 {consent}` | `401`, `429 rate_limited` |
| `PUT /v1/me/photo-consent` | включить или отозвать согласие | `200 {consent}` | `401`, `422 validation_error`, `429 rate_limited` |

`GET /v1/photos` требует ровно один из параметров `ids` или `active=true`, иначе `422 validation_error`.

## Задача (`PhotoJob`)

```json
{
  "id": "019ae0a1-7c3e-7d10-9a51-3b2f00000001",
  "kind": "dish",
  "status": "done",
  "date": "2026-12-02",
  "meal_slot": "lunch",
  "created_at": 1764670000000,
  "finished_at": 1764670021000,
  "confirmed_at": null,
  "error_code": null,
  "result": {
    "dish": "гречка с курицей",
    "components": [
      {
        "name": "гречка отварная",
        "grams": 150,
        "confidence": 0.8,
        "match": { "food": { "…": "Food" }, "score": 0.93 },
        "alternatives": [ { "food": { "…": "Food" }, "score": 0.71 } ]
      },
      {
        "name": "соус песто",
        "grams": 15,
        "confidence": 0.4,
        "match": null,
        "alternatives": []
      }
    ],
    "model": "<VLM_MODEL>",
    "prompt_version": "dish_v1"
  }
}
```

- `kind`: `dish` (блюдо) или `label` (этикетка). Для `label` `date` и `meal_slot` — `null`; форма `result` этикетки описывается вместе с её срезом (см. ниже).
- `status`:

| Статус | Значение | Финальный |
|---|---|---|
| `queued` | ждёт воркер (в том числе пока GPU-хост выключен) | нет |
| `processing` | воркер обрабатывает | нет |
| `done` | есть `result` | да |
| `failed` | распознать не удалось, причина в `error_code` | да |
| `cancelled` | отменена пользователем | да |
| `expired` | не обработана за 72 часа (`PHOTO_JOB_TTL_H`) | да |

- `error_code` (только у `failed`): `attempts_exhausted` (3 попытки исчерпаны), `image_unreadable` (воркер не смог прочитать изображение). Текстов ошибок наружу нет.
- `result` — только у `done`, иначе `null`. До 15 компонентов. `dish` и `name` — до 120 символов, без управляющих символов (это текст модели, клиент показывает его как обычный текст). `grams` — 1…2000, `confidence` — 0…1 (оценка модели, не вероятность). `match.food` — каталожный продукт в форме `Food` из [catalog.md](catalog.md) (с `per100` и `units`), только видимый пользователю; `score` — оценка поиска 0…1. `match = null` — продукт не найден, клиент просит выбрать его вручную. `alternatives` — до 3 вариантов. **Калорий в результате нет**: клиент считает их из `per100` и граммов (ADR-0007).
- `finished_at` — `null`, пока задача не финальная. `confirmed_at` — время первого подтверждения (`null`, пока его не было).
- Финальные задачи хранятся 30 дней после `finished_at`, затем удаляются (в `ids` — в `missing`).

## `PUT /v1/photos/{job_id}`

`job_id` генерирует клиент; это и ключ идемпотентности. Тело — `multipart/form-data`, ровно одна файловая часть `image` и поля ниже; любые другие части — `422 validation_error`.

| Поле | Тип | Обязательно |
|---|---|---|
| `image` | файл JPEG (PNG и WebP тоже принимаются) | да |
| `kind` | `dish` или `label` | да |
| `date` | `YYYY-MM-DD`, день дневника | для `dish` (для `label` — запрещено) |
| `meal_slot` | ключ приёма пищи, правила как у `diary_entry.meal_slot` ([sync.md](sync.md)) | для `dish` (для `label` — запрещено) |

Лимиты (ADR-0016 D3):

- `PHOTO_MAX_BYTES` = **4 МиБ** на всё тело: `Content-Length` больше лимита — `413 payload_too_large` сразу; тело без `Content-Length` считается при чтении и обрывается на лимите; тот же лимит — на часть `image`.
- `PHOTO_MAX_PIXELS` = **40 Мп**, проверяется по заголовку изображения до декодирования.
- Многокадровые изображения (анимированные WebP/PNG) не принимаются.

Порядок проверок:

1. Авторизация, размер тела, форма multipart и поля.
2. Задача с этим `id` уже есть:
   - чужая — `404 photo_not_found`;
   - своя, SHA-256 загруженных байтов `image` и поля совпадают — `200` с текущим состоянием задачи (в том числе финальным: отменённая задача не оживает); квота не расходуется;
   - своя, но что-то отличается — `409 job_id_reused`.
3. Квота: не больше **60 задач за скользящие 24 часа** на пользователя (`PHOTO_DAILY_QUOTA`, все виды). Сверх — `429 photo_quota` с `Retry-After` (секунды до освобождения места в окне).
4. Тип по сигнатуре файла: не JPEG/PNG/WebP — `415 unsupported_media_type`.
5. Изображение: больше `PHOTO_MAX_PIXELS`, несколько кадров или не декодируется — `422 image_invalid`.
6. Ориентация EXIF применяется, длинная сторона уменьшается до ≤ 1280 px, из пикселей собирается новый JPEG без EXIF, ICC и XMP.
7. Под блокировкой пользователя шаги 2–3 повторяются (параллельные загрузки не обходят квоту и не создают одну задачу дважды), создаётся задача `queued` (согласие на датасет копируется в задачу; для `label` — всегда «нет»), и только в этой транзакции временный файл получает итоговый ключ. Если транзакция не прошла, файл удаляется; если исход `COMMIT` неизвестен — только после проверки, что строки нет (иначе его уберёт ежедневная проверка сирот).

Ответ `202`:

```json
{ "id": "019ae0a1-7c3e-7d10-9a51-3b2f00000001", "kind": "dish", "status": "queued", "date": "2026-12-02", "meal_slot": "lunch", "created_at": 1764670000000, "finished_at": null, "confirmed_at": null, "error_code": null, "result": null }
```

```json
{ "type": "about:blank", "title": "Too Many Requests", "status": 429, "code": "photo_quota", "detail": "Daily photo limit reached" }
```

## `GET /v1/photos?ids=…`

```json
{ "jobs": [ { "…": "PhotoJob" } ], "missing": ["019ae0a1-0000-7000-8000-000000000009"] }
```

`missing` — id, которых нет у пользователя (не созданы, удалены через 30 дней или чужие). Клиент опрашивает так свои активные черновики: примерно раз в 3 с на экране и цепочкой работ WorkManager в фоне; что он делает с `missing` — ADR-0017 D4.

## `DELETE /v1/photos/{job_id}`

- `queued`, `processing`, `done` без подтверждения (`confirmed_at = null`) → `cancelled`; фото ставится на удаление в той же транзакции. Воркер, который ещё обрабатывает задачу, получит `409 stale_lease` на результат.
- Уже `failed`, `cancelled`, `expired` или подтверждённая (`confirmed_at` есть) — `204` без изменений. Сохранённый образец датасета остаётся (удаляется отзывом согласия).

## `POST /v1/photos/{job_id}/confirmation`

Клиент сообщает, что пользователь подтвердил результат. Записи дневника сюда **не входят** — они уходят обычным синком как `confirmed` `diary_entry`.

```json
{
  "components": [ { "index": 0, "food_id": "019ab697-e803-7a30-8a30-5f0000000003", "grams": 140 } ],
  "removed": [1],
  "added": [ { "food_id": "019ab697-e803-7a30-8a30-5f0000000044", "grams": 10 } ]
}
```

- `components` — компоненты результата, которые остались: `index` в `result.components`, выбранный продукт и итоговые граммы (> 0, ≤ 5000, как у записи дневника). `removed` — индексы убранных компонентов, `added` — добавленные пользователем. Каждый массив — не больше 15 элементов; каждый индекс результата — ровно в одном из `components` / `removed`. Нарушение — `422 validation_error`. `food_id`, не видимый пользователю (нет или чужой приватный), — тоже `422 validation_error`.
- Только для `done`; иначе `409 photo_not_done`.
- Образец датасета создаётся, только если согласие было в задаче **и** включено у пользователя сейчас (проверяется под блокировкой): `dataset_samples` (предсказание + подтверждённый состав). Фото попадает в датасет через временную копию, которая получает итоговый ключ только в транзакции, вставившей образец; иначе копия удаляется. Без согласия ничего не сохраняется, фото удаляется, ответ тот же.
- Повтор — `204`; первое подтверждение не перезаписывается (`confirmed_at`).

## `GET` / `PUT /v1/me/photo-consent`

```json
{ "dataset": false, "updated_at": null }
```

`PUT` с телом `{ "dataset": true }` или `{ "dataset": false }` (лишние поля — `422`) возвращает новое состояние. Согласие копируется в задачу при загрузке. Отзыв (`false`) в одной транзакции:

- снимает согласие со **всех** задач без образца — `queued`, `processing` и неподтверждённых `done`; у `done` фото сразу ставится на удаление, у незавершённых удалится по общему правилу;
- удаляет все `dataset_samples` пользователя и ставит их фото на удаление.

Подтверждение после отзыва образца не создаёт.

## Хранение фото (кратко)

- Без согласия фото удаляется с сервера, как только задача финальная. С согласием — после подтверждения переносится в датасет; неподтверждённое удаляется через 7 дней после `finished_at`; при `failed` / `cancelled` / `expired` удаляется всегда.
- Фото этикеток не хранятся никогда. Фото не входят в бэкапы.
- Удаление аккаунта удаляет задачи, образцы датасета и все файлы; экспорт содержит задачи и образцы без изображений ([account.md](account.md)).

## Этикетка (`kind = label`)

Загрузка, статусы, отмена и ошибки — те же. Форма `result` (энергия, БЖУ, основа «на 100 г / 100 мл / порцию», флаги правдоподобия) фиксируется в PR этикетки и добавляется в этот документ. **Продукт сервер не создаёт**: клиент открывает форму «Проверьте данные»; сохранённый продукт — приватный, без переключателя «Поделиться» (ADR-0017 D8).

## Внутренний API воркера

Отдельный сервис `worker-api` (образ backend) на порту **8001** в изолированной сети `worker` (ADR-0016 D7): порт не публикуется, `cloudflared` в эту сеть не входит, публичное приложение `/internal/*` не обслуживает. Каждый запрос — `Authorization: Bearer <token>` из docker secret (`WORKER_TOKEN_FILE`, можно два токена на время смены), сравнение за постоянное время; нет или неверный — `401 unauthorized`. Маршруты задачи требуют действующий `lease_token`; неверный, чужой или истёкший — `409 stale_lease` (воркер бросает задачу без повтора). `worker_id`, `model`, `prompt_version` — до 64 символов.

| Метод и путь | Назначение | Успех | Ошибки |
|---|---|---|---|
| `POST /internal/v1/worker/claim` | взять задачу (долгий опрос) | `200 {claim}`; `204` — задач нет за время ожидания | `401 unauthorized`, `422 validation_error` |
| `GET /internal/v1/worker/jobs/{job_id}/image` | изображение задачи (заголовок `X-Lease-Token`) | `200 image/jpeg` | `401 unauthorized`, `404 photo_not_found`, `409 stale_lease` |
| `POST /internal/v1/worker/jobs/{job_id}/result` | сдать результат | `200 {status}` | `401 unauthorized`, `404 photo_not_found`, `409 stale_lease`, `422 result_invalid` |
| `POST /internal/v1/worker/jobs/{job_id}/failure` | сообщить об отказе | `200 {status, run_after}` | `401 unauthorized`, `404 photo_not_found`, `409 stale_lease`, `422 validation_error` |
| `POST /internal/v1/worker/heartbeat` | сигнал «жив», текущая модель | `204` | `401 unauthorized`, `422 validation_error` |
| `POST /internal/v1/worker/match` | сопоставить названия с каталогом (для бенчмарка) | `200 {components}` | `401 unauthorized`, `422 validation_error` |

### `claim`

```json
{ "worker_id": "gpu-laptop-1", "kinds": ["dish"], "wait_s": 20 }
```

`wait_s` — 0…20. В одной транзакции `worker-api` сначала переводит `processing` с истёкшей арендой и исчерпанными попытками в `failed` (`attempts_exhausted`, фото на удаление), затем выбирает старейшую задачу `queued` с `run_after <= now()` или `processing` с истёкшей арендой (`FOR UPDATE SKIP LOCKED`), ставит `processing`, `attempts + 1`, новый `lease_token` (`secrets.token_urlsafe(32)`) и `lease_expires_at = now() + PHOTO_LEASE_S`. Если задач нет — ждёт `NOTIFY` до `wait_s` и отвечает `204`.

```json
{ "job_id": "019ae0a1-7c3e-7d10-9a51-3b2f00000001", "kind": "dish", "lease_token": "q1Vx…", "lease_expires_at": 1764670180000, "attempt": 1, "max_attempts": 3 }
```

Пользователь, дата и приём пищи воркеру не передаются.

### `result`

```json
{
  "lease_token": "q1Vx…",
  "model": "<VLM_MODEL>",
  "prompt_version": "dish_v1",
  "output": {
    "dish": "гречка с курицей",
    "components": [ { "name": "гречка отварная", "grams": 150, "confidence": 0.8 } ]
  }
}
```

`output` проверяется по общей схеме `contracts/photos/recognition.schema.json` (её же использует воркер: `additionalProperties: false`, до 15 компонентов, строки до 120 символов); не прошёл — `422 result_invalid`, задача не меняется (воркер сообщает `failure` с `model_output_invalid`). Затем компоненты сопоставляются с каталогом (строки модели — только связанными параметрами запроса), задача становится `done`; без согласия в той же транзакции фото ставится на удаление. Ответ: `{ "status": "done" }`.

### `failure`

```json
{ "lease_token": "q1Vx…", "code": "vlm_unavailable", "vlm_healthy": false }
```

| `code` | Что делает backend | Попытка |
|---|---|---|
| `vlm_unavailable`, `vlm_healthy = false` | `queued`, `run_after` с растущей паузой (потолок — конфиг) | не расходуется |
| `vlm_unavailable`, `vlm_healthy = true` | как `model_output_invalid` (VLM жив, но падает на этом изображении) | расходуется |
| `model_output_invalid` | `queued`, если `attempts < max_attempts`, иначе `failed` (`attempts_exhausted`) | расходуется |
| `image_unreadable` | `failed` сразу | — |

`vlm_healthy` обязателен только для `vlm_unavailable`. Ответ: `{ "status": "queued", "run_after": 1764670240000 }` или `{ "status": "failed", "run_after": null }`. При `failed` фото ставится на удаление в той же транзакции.

### `heartbeat`

```json
{ "worker_id": "gpu-laptop-1", "model": "<VLM_MODEL>", "prompt_version": "dish_v1", "vlm_ok": true }
```

Раз в 15 с. Строка `worker_heartbeats` обновляется; `GET /v1/admin/worker` считает воркер онлайн, если сигнал моложе `WORKER_ONLINE_WINDOW_S` (60 с).

### `match`

```json
{ "components": [ { "name": "гречка отварная" }, { "name": "макароны" } ] }
```

До 50 названий, каждое до 120 символов. Ответ — `components` в той же форме, что в `result` (`name`, `match`, `alternatives`), без `grams`. Без пользователя: ищутся только общедоступные продукты (`reference` и одобренные). Тот же код, что при сдаче результата.

## Коды ошибок

| HTTP | `code` | Где | Когда |
|---|---|---|---|
| 401 | `token_invalid` | публичные | нет или неверный токен пользователя, аккаунт удалён |
| 401 | `unauthorized` | внутренние | нет или неверный токен воркера |
| 404 | `photo_not_found` | публичные, внутренние | нет задачи или она чужая |
| 409 | `job_id_reused` | `PUT` | тот же `job_id` с другими данными |
| 409 | `photo_not_done` | `confirmation` | задача не в `done` |
| 409 | `stale_lease` | внутренние | аренда неверна или истекла |
| 413 | `payload_too_large` | `PUT` | тело или часть `image` больше 4 МиБ |
| 415 | `unsupported_media_type` | `PUT` | не JPEG/PNG/WebP |
| 422 | `image_invalid` | `PUT` | не декодируется, больше 40 Мп или несколько кадров |
| 422 | `validation_error` | все | неверные поля, части multipart, UUID, параметры, невидимый `food_id` |
| 422 | `result_invalid` | `result` | ответ модели не прошёл схему |
| 429 | `photo_quota` | `PUT` | больше 60 фото за 24 часа, `Retry-After` |
| 429 | `rate_limited` | публичные | лимит частоты, `Retry-After` |
