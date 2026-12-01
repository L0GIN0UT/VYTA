# VYTA — архитектура

Версия: 0.1 · Связанные документы: [product-spec.md](product-spec.md), [adr/](adr/), [roadmap.md](roadmap.md)

## 1. Обзор

Система из трёх частей:

1. **Клиент** — Kotlin Multiplatform (сначала Android). Источник истины для пользователя — локальная БД; сеть нужна только для синхронизации и серверных функций.
2. **Backend** — FastAPI + PostgreSQL. Авторизация, синхронизация, общий каталог продуктов, приём фото, очередь задач, админка.
3. **ML-воркер** — отдельный Python-сервис. Забирает задачи из очереди в PostgreSQL и вызывает self-hosted vision-language модель через OpenAI-совместимый API.

```mermaid
flowchart TB
    subgraph Client["Android-клиент (KMP)"]
        direction TB
        UI["androidApp: Compose MP UI, Material 3"]
        Cam["CameraX + zxing-cpp"]
        WM["WorkManager: sync, photo polling"]
        subgraph Shared["shared (commonMain)"]
            Dom["Domain: goals, TDEE, nutrition, GS1 parser"]
            Repo["Repositories"]
            SQL[("SQLDelight DB")]
            Out["Outbox (pending ops)"]
            Net["Ktor Client"]
        end
        UI --> Dom
        Cam --> Dom
        Dom --> Repo --> SQL
        Repo --> Out --> Net
        WM --> Net
    end

    subgraph Host["Домашний сервер — Docker Compose"]
        CFD["cloudflared"]
        API["backend: FastAPI (uvicorn)"]
        PG[("PostgreSQL 16+: данные + jobs")]
        FS[("Photo storage: volume / MinIO")]
        W["ml-worker"]
        LLM["VLM server: vLLM / llama.cpp / Ollama"]
        BK["backup: nightly pg_dump"]
        CFD --> API
        API --> PG
        MP["Mailpit (профиль dev)"]
        API -.-> MP
        API --> FS
        W --> PG
        W --> FS
        W --> LLM
        BK --> PG
    end

    Net -- "HTTPS /v1" --> CF["Cloudflare Edge (api.vyta.pillpal.xyz)"] --> CFD
    API -. "lookup + cache" .-> OFF["Open Food Facts API"]
    API -. "коды из письма (TLS)" .-> SMTP["SMTP-провайдер"]
```

## 2. Клиент (Kotlin Multiplatform)

| Слой | Технологии | Ответственность |
|---|---|---|
| UI | Jetpack Compose (только Android), Material 3, Navigation Compose | Экраны, тема (светлая/тёмная), строки в ресурсах (RU, i18n-ready), типобезопасные маршруты |
| Presentation | ViewModel (KMP `androidx.lifecycle`) в `shared/commonMain`, StateFlow | Состояние экранов, UDF: `state` / `onEvent` / `effects`; маршрутизация верхнего уровня выводится из сессии и плана ([ADR-0009](adr/0009-ui-architecture.md)) |
| Domain | Чистый Kotlin (commonMain) | Расчёт норм, адаптивный TDEE, суммирование КБЖУ, разбор GS1, правила рецептов |
| Data | SQLDelight, Ktor Client, kotlinx.serialization | Локальная БД, outbox, синк, API |
| DI | Koin | Связывание модулей |
| Platform (androidMain) | CameraX, zxing-cpp (декодер штрихкодов), WorkManager, локальные уведомления | Камера, фоновые задачи |

Принципы:

- Вся бизнес-логика — в `shared/commonMain` и покрыта unit-тестами (kotlin.test). Так iOS позже переиспользует домен и данные целиком.
- UI никогда не ходит в сеть напрямую: только через репозитории, которые пишут в локальную БД и outbox.
- UI-состояние ViewModel типизировано и не содержит строк: русский текст собирается из ресурсов в `androidApp`. Корневой граф навигации выбирает `AppStartViewModel` (Loading / Auth / Onboarding / Main), экраны сами графы не переключают.
- Скриншот-тесты (Roborazzi) и Compose UI-тесты (Robolectric) входят в `testDebugUnitTest`; эталоны скриншотов записывает и проверяет Linux-CI.
- Секреты (сессия с refresh-токеном) — шифруются Tink AEAD (AES-256-GCM) и хранятся в DataStore; ключевой набор обёрнут ключом Android Keystore. Данные авторизации исключены из бэкапа и переноса на новое устройство.
- Штрихкоды читает zxing-cpp (Apache-2.0) поверх CameraX, офлайн и без Google Play Services ([ADR-0012](adr/0012-barcode-decoder-zxing-cpp.md)). Исходные строки «Честного знака» не покидают анализатор кадров: наружу выходит только GTIN. *Проверить на реальном устройстве без GMS.*

**Прогресс (срез 4.6).** `shared/presentation/progress`: `ProgressViewModel` (период, график веса, график питания, таблица; состояние `ProgressUiState`), `WeighInSheetViewModel` (лист записи и правки веса), `NormSuggestionViewModel` (карточка новой нормы поверх `NormSuggestionState`). Математика графиков — `ChartMath` (шкала, разбиение на серии по разрывам, недельные средние, ось ккал, положение цели), без зависимостей от Compose и покрыта unit-тестами. Ряд «ккал по дням» строит `ObserveIntakeSeries` из подтверждённых записей и планов (`ProfileRepository.observePlans`); черновики в него не попадают. Графики рисуются на Compose Canvas в `androidApp/ui/progress`, сторонней библиотеки графиков нет. Правила — [ADR-0015](adr/0015-adaptive-tdee.md) (D6).

## 3. Backend (FastAPI)

- Python 3.12+, FastAPI, Pydantic v2, SQLAlchemy 2 (async) + asyncpg, Alembic.
- Модульная структура по доменам: `auth`, `users`, `catalog`, `diary`, `sync`, `photos`, `admin`.
- Каждое изменяющее состояние действие идемпотентно (см. §6).
- Open Food Facts: сервер ходит в публичное API по GTIN (только код, без данных пользователя), очищает недоверенный ответ, одобряет только правдоподобные продукты (остальные — в карантин `pending`, невидимый никому) и кэширует в `foods` (`source = off`); негативный результат — в `barcode_lookups` без пользователя. Осмысленный User-Agent из окружения, общий лимит и предохранитель, один запрос на GTIN при параллельных сканах; сбои не кэшируются (`503`). Подробности — [ADR-0010](adr/0010-catalog-open-food-facts.md), контракт — [api/catalog.md](api/catalog.md). *Актуальные лимиты OFF сверить перед релизом.* Начальное наполнение — оператор загружает «Базовые продукты» (`source = reference`, USDA SR Legacy, русские названия и меры из рецензируемого `backend/data/catalog_seed/generic_ru.csv`), российские товары из выгрузки OFF и медианы OFF для русских продуктов, которых нет в USDA (творог, кефир, бородинский хлеб; лицензия ODbL, на карточке «Среднее по N товарам»), командами `python -m app.cli import-generic` / `import-off` / `import-staples`; те же проверки правдоподобия, идемпотентно, без участия клиента ([ADR-0014](adr/0014-catalog-seed-data-sources.md), [ops/catalog-seed.md](ops/catalog-seed.md)).

### 3.1 Очередь задач в PostgreSQL

Задачи (`photo_jobs`, в будущем — другие типы) лежат в таблице, воркер забирает их так:

```sql
UPDATE photo_jobs SET status = 'processing', locked_by = :worker, locked_at = now(), attempts = attempts + 1
WHERE id = (
  SELECT id FROM photo_jobs
  WHERE status = 'queued' AND run_after <= now()
  ORDER BY created_at
  FOR UPDATE SKIP LOCKED
  LIMIT 1
)
RETURNING *;
```

- Протухшие блокировки (`locked_at` старше таймаута) возвращаются в `queued` — воркер мог упасть.
- После `max_attempts` — статус `failed` с причиной, пользователь может повторить.
- Почему без Redis/брокера: нагрузка — единицы задач в минуту; Postgres уже есть, задачи транзакционно связаны с данными, меньше движущихся частей на домашнем сервере (ADR-0005).

## 4. ML-воркер

- Отдельный контейнер (или процесс на машине с GPU), Python.
- Цикл: забрать задачу → загрузить фото → вызвать VLM → провалидировать JSON по схеме → сопоставить компоненты с каталогом → сохранить результат → удалить фото (если нет opt-in).
- VLM вызывается через OpenAI-совместимый HTTP API (`/v1/chat/completions` с изображением). Бэкенд модели — vLLM, llama.cpp server или Ollama — выбирается конфигом (`VLM_BASE_URL`, `VLM_MODEL`). Это *self-hosted* сервер, а не внешний сервис (ADR-0003).
- Ответ модели — строго структурированный JSON (constrained decoding / JSON schema там, где бэкенд поддерживает; иначе валидация + одна повторная попытка):

```json
{
  "dish": "гречка с курицей",
  "components": [
    {"name": "гречка отварная", "grams": 150, "confidence": 0.8},
    {"name": "куриная грудка жареная", "grams": 120, "confidence": 0.7},
    {"name": "масло подсолнечное", "grams": 5, "confidence": 0.3}
  ]
}
```

- Сопоставление с каталогом: нормализация названия → полнотекстовый поиск (PostgreSQL `tsvector`, русский словарь) + триграммы (`pg_trgm`). КБЖУ считается по найденному продукту, модель калории не выдаёт (ADR-0007).
- Тот же воркер обслуживает задачу «фото этикетки → таблица пищевой ценности».
- Конкретная модель и квантизация выбираются бенчмарком после того, как станут известны характеристики серверного ПК (`docs/ml/benchmark-plan.md`). Воркер сообщает текущую модель в `/v1/admin/worker`.

### 4.1 Распознавание фото — последовательность

```mermaid
sequenceDiagram
    autonumber
    participant U as Пользователь
    participant App as Клиент
    participant API as Backend
    participant DB as PostgreSQL
    participant W as ML-воркер
    participant M as VLM

    U->>App: Фото блюда
    App->>App: Сжать, удалить EXIF, создать черновик (recognizing)
    App->>API: POST /v1/photos (Idempotency-Key, entry_id)
    API->>DB: INSERT photo_jobs (queued)
    API-->>App: 202 {job_id}
    W->>DB: SELECT ... FOR UPDATE SKIP LOCKED
    W->>M: chat/completions (image + JSON schema)
    M-->>W: components + grams
    W->>DB: match components → foods, save result (done)
    W->>W: Удалить фото, если нет opt-in
    App->>API: GET /v1/photos/{job_id} (WorkManager)
    API-->>App: result
    App->>U: Уведомление «готово» → подтвердить/поправить граммы
    App->>API: sync: diary_entry confirmed + correction
```

## 5. Модель данных (черновик)

Все идентификаторы — UUIDv7 (генерируются клиентом для синхронизируемых сущностей). У синхронизируемых таблиц есть `updated_at`, `deleted_at` (tombstone, где он предусмотрен), `server_seq` (номер изменения на пользователя для pull), `last_op_id` (последняя записавшая операция) и `server_updated_at`. Синхронизируемые пользовательские таблицы (`diary_entries`, `diary_days`, `water_entries`, `meal_slots`, `recipes`, `recipe_items`, `favorites`, `user_profiles`, `goal_plans`) имеют составной первичный ключ `(user_id, …)` и `UNIQUE (user_id, server_seq)`: id клиента не может пересечься с чужим. `foods` и `food_units` — общий каталог с PK `id`; принадлежность задают `created_by` и `owner_id`. Подробности — [ADR-0008](adr/0008-sync-sequence-and-tombstones.md).

| Таблица | Ключевые поля | Примечания |
|---|---|---|
| `users` | id, email (unique, citext), password_hash, role (user/admin), status, session_version, created_at | `session_version` растёт при сбросе пароля и блокировке: вход, проверивший старые данные, отклоняется |
| `invites` | id, code_hash, created_by, expires_at, used_by, used_at, revoked_at | Код хранится в виде хэша |
| `refresh_tokens` | id, user_id, token_hash, family_id, expires_at, revoked_at, replaced_by | Ротация + обнаружение повторного использования |
| `user_profiles` | user_id PK, sex, age_years, age_recorded_on, height_cm, weight_kg, activity + служебные поля синка | Синхронизируемый синглтон (`entity_id = self`), без tombstone; CHECK зеркалят `BodyProfile` (возраст 18–100, рост 120–230, вес 30–300). Настройки (`settings`) отложены: приёмы пищи вынесены в `meal_slots`, остальное появится вместе с конкретной настройкой |
| `goal_plans` | (user_id, valid_from) PK, id (UUIDv7, обычная колонка), goal_type (cut/maintain/gain), rate_kg_week, effective_rate_kg_week, protein_g_kg, fat_g_kg, bmr, tdee, kcal_target, protein_g, fat_g, carb_g, below_floor_confirmed, target_weight_kg (nullable), created_at + служебные поля синка | История норм, без tombstone. CHECK: темп −1,5…1,0 и знак согласован с `goal_type`, `kcal_target` 1000…13500, `target_weight_kg` 30–300 и NULL для `maintain`. Не проверяются `kcal ≈ 4Б+9Ж+4У` и `tdee ≥ bmr`. Два устройства с планом на один день и разными `id` сходятся к одной строке (победитель LWW); см. [api/sync.md](api/sync.md) |
| `weight_entries` | (user_id, date) PK, weight_kg (30…300), created_at, deleted_at + служебные поля синка | Одно взвешивание на локальный день; ключ — дата, поэтому tombstone «оживает» более новым взвешиванием (чистый LWW, как `favorites`); миграция 0011; тренд и адаптивный TDEE считает клиент ([ADR-0015](adr/0015-adaptive-tdee.md)) |
| `foods` | id, gtin (nullable, index), name, brand, per_100 (kcal, protein, fat, carbs, fiber, sugar, salt), source (off/user/admin/reference), status (private/pending/approved/rejected/hidden), share_requested (bool, только `user`), created_by, gtin14 (вычисляемый, уникален для off), search_text и search_vector (вычисляемые, GIN), quality_flags, synonyms (входят в поиск), external_id (`<набор>:<id>`, только reference, уникален), fetched_at, off_last_modified, locked_at | Общий каталог |
| `barcode_lookups` | gtin14 (PK), outcome (found/not_found/needs_review), food_id (SET NULL), payload (черновик needs_review), fetched_at, next_attempt_at, attempts; **без столбца пользователя** | Негативный кэш запросов к OFF |
| `food_units` | id, food_id, name, grams | «штука», «упаковка», «ложка» |
| `recipes` | (user_id, id) PK, name, cooked_weight_g | Синхронизируемая |
| `recipe_items` | (user_id, id) PK, recipe_id, food_id, grams | |
| `diary_entries` | (user_id, id) PK, date, meal_slot, food_id / recipe_id, grams, unit_id, nutrients_snapshot (jsonb), status (draft/recognizing/confirmed), photo_job_id | Снимок КБЖУ на момент записи |
| `diary_days` | (user_id, date) PK, completed, updated_at | Только флаг «день завершён» (свой `updated_at`) |
| `water_entries` | (user_id, id) PK, date, ml, created_at, updated_at, deleted_at | Append-only; «отмена» = tombstone последней записи; вода за день = сумма живых записей |
| `meal_slots` | (user_id, key) PK, name, sort_order, default_minute, hidden, updated_at | Синхронизируемая сущность (PK `(user_id, key)`). Дефолтные 4 слота создаются клиентом локально с `updated_at = 0`, поэтому любая версия с сервера выигрывает LWW у «семени» |
| `photo_jobs` | id, user_id, entry_id, kind (dish/label), status (queued/processing/done/failed), attempts, run_after, locked_by, locked_at, result (jsonb), model, error, consent_dataset | |
| `dataset_samples` | id, user_id, photo_key, prediction (jsonb), confirmed (jsonb), created_at | Только при opt-in |
| `user_sync_state` | user_id (PK), last_seq | Счётчик `server_seq` пользователя; строка блокируется на время push |
| `sync_ops` | (user_id, op_id) PK, entity, entity_id, request_hash, result (jsonb), received_at | Журнал операций для идемпотентности; хранение 90 дней |
| `email_codes` | id, purpose (register/password_reset/password_change), email (citext), user_id (CASCADE, NULL только для register), code_hash (HMAC-SHA256 с серверным pepper), attempts, failed_attempts (только неверные), max_attempts, created_by (SET NULL, если код выдал админ), invite_id (CASCADE, только register), last_failed_at, created_at, expires_at, consumed_at, revoked_at | Одноразовые коды из письма; один активный код на (purpose, email); число попыток ограничено; код в открытом виде не хранится |
| `email_tokens` | id, kind (registration/password_reset), token_hash (SHA-256, unique), email (citext), user_id (CASCADE, только сброс), invite_id (CASCADE, только регистрация), created_at, expires_at (10 минут), consumed_at | Одноразовые токены после верного кода: `registration_token` привязан к адресу и инвайту, `reset_token` к пользователю; погашаются атомарным `UPDATE ... WHERE consumed_at IS NULL` |
| `server_state` | id (всегда 1), sync_epoch | Единственная строка; эпоха синхронизации растёт после восстановления из бэкапа, старые курсоры pull сбрасываются |
| `job_runs` | name (PK), last_started_at, last_finished_at, last_success_at, last_status (ok/error/running), last_error, last_rows | Последний запуск фоновой задачи; без пользовательских данных |
| `pending_file_deletions` | id, storage_key (unique), reason, created_at, attempts, next_attempt_at, last_error | Очередь удаления файлов, ставится в той же транзакции, что и удаление владельца |

Ограничения — в схеме, а не только в коде: `CHECK (grams > 0)`, `grams <= 5000` для записи дневника и `<= 2000` для бытовой меры (мл и г считаются 1:1), `date GLOB 'YYYY-MM-DD'`, `updated_at >= created_at`, непустые имена, `CHECK (weight_kg BETWEEN 30 AND 300)`, внешние ключи с индексами, первичный ключ `(user_id, date)` для `diary_days`, `cooked_weight_g <= 50000`, `ml BETWEEN 1 AND 5000`.

### Вес и рекомендация нормы на клиенте (синхронизируются: вес)

Схема версии 8 (`7.sqm`). Таблица `weight_entries`: `date` (PK, `YYYY-MM-DD`), `weight_kg` (CHECK 30…300), `created_at`, `updated_at`, `deleted_at` (`NULL` или `= updated_at`). Строки уходят в outbox как `weight_entry` (`entity_id = date`); конфликты — чистый LWW (`shouldApply`), `LocalDataGuard` стирает таблицу при выходе. Пакет `shared/weight`: `WeightRepository`, `LogWeight` (вес с шагом 0,1 кг в границах 30…300, дата не в будущем), `WeightTrendSeries` (единственная реализация тренда для графиков и TDEE), `SuggestNorm` → `NormSuggestionState` (`NoPlan` / `NotDue` / `Insufficient` / `Unchanged` / `Invalid` / `Proposal`), `AcceptNormSuggestion`, `DismissNormSuggestion`. Рекомендация — предложение: сама норма не меняется, пока пользователь не примет; принятие сохраняет новый `goal_plan` и профиль через `ProfileRepository.saveIfCurrent` (проверка, что план и профиль не менялись после расчёта, и запись — одна транзакция) ([ADR-0015](adr/0015-adaptive-tdee.md)).

### Профиль и планы на клиенте (синхронизируются)

Профиль и история норм лежат в локальной БД (SQLDelight, миграции `3.sqm` и `4.sqm`, схема версии 5; `5.sqm` — приватные продукты и кэш каталога, схема 6; `6.sqm` — источник `reference`, схема 7) и синхронизируются как сущности `profile` (синглтон, `entity_id = "self"`) и `goal_plan` (`entity_id = valid_from`): запись и две операции outbox идут в одной транзакции. `LocalDataGuard` стирает обе таблицы и при выходе, и при входе другого пользователя; тот же пользователь получает их обратно первичной загрузкой. Подробности (очередь, миграция, маршрутизация) — в `docs/api/sync.md`, раздел «Профиль и планы на клиенте».

| Таблица (клиент) | Поля | Примечания |
|---|---|---|
| `user_profile` | id (всегда 1), sex, age_years, age_recorded_on, height_cm, weight_kg, activity, updated_at | Одна строка. **Дата рождения не хранится**: возраст сегодня = `age_years` + полных лет с `age_recorded_on` (`UserProfile.ageOn`). `weight_kg` — вес **на момент расчёта**, а не текущий (учёт веса — отдельный срез). CHECK зеркалят границы `BodyProfile` (возраст 18–100, рост 120–230, вес 30–300) |
| `goal_plans` | id (UUIDv7), valid_from (**естественный ключ**, UNIQUE), goal_type (cut/maintain/gain), rate_kg_week (запрошенный темп, CHECK −1.5…+1.0 и знак согласован с goal_type), **effective_rate_kg_week** (темп, который реально даёт итоговая норма), protein_g_kg, fat_g_kg, bmr, tdee, kcal_target (CHECK ≥ 1000), protein_g, fat_g, carb_g, below_floor_confirmed, **target_weight_kg** (nullable, CHECK 30–300), created_at, updated_at | Один план на `valid_from`; план на день D — последний с `valid_from <= D` (`ObservePlanFor`). Повторное сохранение в тот же день **обновляет строку на месте**: `id` и `created_at` сохраняются (id не меняется, а значит нет tombstone на каждое сохранение) |

**Эффективный темп** — `(kcal_target − tdee) · 7 / 7700`: планка калорий или жёсткий минимум могут поднять норму над запрошенной, и реальный темп окажется меньше (52 кг, малоподвижная, −0,75 кг/нед. даёт 1210 ккал и около −0,22 кг/нед.). Ожидаемая дата считается по эффективному темпу (`SavedPlan.expectedGoalDate`); если при снижении итоговая норма не ниже TDEE, даты нет и `SavePlan` добавляет предупреждение `TargetUnreachable`. Запрошенный темп жёстко ограничен (снижение не быстрее 1.5, набор не быстрее 1.0 кг/нед. — `InputError.RATE`); превышение рекомендованной доли веса (1 %/нед. при снижении, 0.5 % при наборе) остаётся предупреждением `RateTooAggressive`, но сохранение требует явного подтверждения (`PlanInput.acknowledgeAggressivePace`, иначе `Invalid("pace_unconfirmed")`), как и `allowBelowFloor` для калорийной планки.

Маршрутизация «онбординг пройден» опирается на **наличие любого плана** (`ObservePlanPresence`: `HasPlan` / `NoPlan` / `AwaitingInitialPull`), а не на «план действует сегодня»: перевод часов назад не должен отправлять пользователя в онбординг. Пустая локальная таблица сама по себе не значит «новый пользователь»: пока первичная загрузка не завершена, показывается `RestoringData`, и только пустой ответ сервера ведёт в онбординг. `ObserveCurrentPlan` следит за датой (`todayFlow`) и переключается в полночь сам.

Целевой вес (`target_weight_kg`): для набора и снижения необязателен; для «поддержания» всегда `NULL`. `SavePlan` проверяет, что цель **ниже** текущего веса при снижении и **выше** при наборе и лежит в границах веса, иначе возвращает `DomainError.Invalid("target_weight")`. Ожидаемая дата достижения — чистая функция `ExpectedGoalDate(currentKg, targetKg, rateKgPerWeek, today)`: прямая линия по постоянной скорости, целые недели с округлением вверх; `null` при нулевой скорости, скорости «от цели», нечисловых данных или дате дальше 10 лет. Это **оценка**, а не обещание: реальный вес меняется неравномерно, а адаптивный TDEE корректирует скорость.

Статус синка для UI считает `ObserveSyncStatus`: ожидающие операции outbox, **`dead` и `parked` раздельно** (`dead` — сервер отказал окончательно, их возвращает ручное «Повторить» `RetryUnsynced`; `parked` — сервер не знает сущность, они ждут новую версию приложения и возвращаются сами при обновлении, поэтому «Повторить» их не трогает и интерфейс не обещает, что повтор поможет), время последнего успешного прогона (`sync_state.last_success_at`) и состояние сети (`NetworkMonitor`). Настройки отображения (тема, детальные нутриенты) хранятся на устройстве в отдельном файле DataStore `settings`, не в БД и не вместе с токенами.

## 6. Офлайн-first синхронизация

Контракт API — [docs/api/sync.md](api/sync.md); решения — [ADR-0004](adr/0004-offline-first-sync.md) и [ADR-0008](adr/0008-sync-sequence-and-tombstones.md).

```mermaid
sequenceDiagram
    autonumber
    participant App as Клиент
    participant Out as Outbox (SQLDelight)
    participant API as Backend /v1/sync
    participant DB as PostgreSQL

    App->>Out: Локальная запись + op {op_id, entity, entity_id, op_type, payload}
    Note over App,Out: Работает без сети
    App->>API: POST /v1/sync/push [ops...]
    API->>DB: Блокировка user_sync_state, для каждой op: есть в sync_ops (user_id, op_id)? → прошлый результат
    API->>DB: Иначе LWW / delete-wins, server_seq = last_seq + 1, запись результата в sync_ops
    API-->>App: [{op_id, status: applied|stale|rejected, current?}]
    App->>Out: Удалить applied/stale, rejected → dead/parked, current применить как pull-строку
    App->>API: GET /v1/sync/pull?cursor=C
    API-->>App: изменения с server_seq > C (включая tombstones), next_cursor, has_more
    App->>App: Применить страницу и курсор одной транзакцией
```

Правила:

- **Идентификаторы** — UUIDv7, генерирует клиент; создание записи не требует сервера.
- **Outbox** — каждая локальная мутация пишется в ту же транзакцию, что и данные, с `op_id`. Поля `attempts`, `last_error`, `status` (`pending` / `dead` / `parked`): `dead` — отклонено сервером, `parked` — сервер не знает сущность; оба не отправляются автоматически и возвращаются в `pending` при смене версии приложения.
- **`server_seq`** — счётчик на пользователя (`user_sync_state.last_seq`), единый для всех таблиц. Push блокирует строку счётчика до `COMMIT`, поэтому транзакции пользователя фиксируются в порядке номеров, а pull в снимке `REPEATABLE READ` видит префикс без «дыр». Единственный путь выдачи номера — `allocate_seq`; любой новый писатель синхронизируемых строк (модерация, админка, воркер) обязан использовать его.
- **Идемпотентность** — журнал `sync_ops (user_id, op_id)` хранит хэш содержимого и результат; повтор возвращает тот же результат (для `stale`/`rejected` `current` читается заново), тот же `op_id` с другим содержимым — `rejected/op_id_reused`.
- **Конфликты** — LWW по паре `(updated_at, op_id)`: при равных `updated_at` выигрывает больший `op_id`, порядок детерминирован на всех устройствах.
- **Удаления** — **delete-wins**: `delete` по живой строке всегда превращает её в tombstone (`updated_at = deleted_at = max(входящее, сохранённое)`), tombstone «липкий» — любая последующая операция `stale`. Исключения — `favorites` и `weight_entries` (ключ — день, не id): множество по `food_id`, чистый LWW в обе стороны, более новый `upsert` оживляет tombstone. Сущности без tombstone (`food`, `diary_day`, `meal_slot`, `profile`, `goal_plan`) не удаляются. Физическая очистка tombstones **не реализована**; для неё понадобятся `purged_through_seq` и `409 cursor_reset` (см. ADR-0008). Журнал `sync_ops` очищается по сроку `SYNC_OPS_RETENTION_DAYS` (функция есть, расписание — в срезе фоновых задач).
- **Часы клиента** — если время операции больше `server_now + 5 мин`, сервер **не отвергает** операцию, а подрезает значение до `server_now` и логирует это.
- **Монотонность `updated_at`** — при любой мутации существующей строки клиент ставит `updated_at = max(now, previous.updated_at + 1)`; значения одной строки строго возрастают, даже если часы устройства откатились.
- **Pull** — по непрозрачному курсору (`base64url({"v":2,"seq":N,"e":E})`, `e` — эпоха синка из `server_state`; после восстановления БД оператор увеличивает её, старые курсоры получают `409 cursor_reset` с `reason = "epoch_changed"`; см. ADR-0011), страницами до 500 (по умолчанию 200); первичная загрузка нового устройства — тот же механизм без курсора. `409 cursor_reset` (курсор впереди сервера или из другой эпохи) и `422 invalid_cursor` → клиент один раз начинает с начала. Только собственные данные пользователя; каталожные продукты (OFF/админ), на которые ссылаются записи, клиент получает по id через `GET /v1/foods?ids=` ([api/catalog.md](api/catalog.md), [ADR-0010](adr/0010-catalog-open-food-facts.md)).
- **Pull — сервер авторитетен** — для сущности без ожидающей локальной op клиент применяет строку сервера безусловно; при ожидающей op сервер выигрывает, если его `(updated_at, op_id)` больше. Серверный tombstone применяется всегда; живая строка не оживляет локальный tombstone, пока удаление ждёт отправки (кроме `favorites`). Результат `stale` и `rejected` содержит `current` — победившую строку, которая применяется тем же кодом, что и pull; `updated_at` из ответа push клиент не использует. Строки, нарушающие локальные CHECK, при pull пропускаются и логируются, после обновления приложения история загружается заново.
- **Каталог** — продукты добавляются только `food`-операцией sync (отдельного `POST /v1/foods` нет); сервер игнорирует присланные клиентом `source`, `status`, `created_by` продуктов: они выставляются сервером (пользовательский продукт — `user`, `private` по умолчанию; `pending` только после явной просьбы автора `share_requested = true`, см. [ADR-0013](adr/0013-private-user-foods.md)). Клиент редактирует на месте только продукты с `source = user` **и** `created_by` = текущий владелец локальных данных (`created_by` хранится только локально и на сервер не уходит; продукты, созданные до первого входа, получают его при первом входе); правка любого другого продукта (OFF/админ/чужой) создаёт пользовательскую копию с новым id. Правка одобренного общего продукта возвращает его в `pending` (повторная модерация), правка приватного модерации не касается. Чужой или каталожный продукт нельзя изменить через push (`rejected/not_found`).
- **Кэш каталога на клиенте** (ADR-0013, `5.sqm`) — в `foods` строки двух видов (`origin`): `local` — продукты пользователя, синхронизируются; `catalog` — копии общего каталога (`cached_at`, `catalog_etag`), только для чтения: не попадают в outbox, не «усыновляются» при входе, не правятся на месте (правка создаёт пользовательскую копию), не заменяют свой продукт с тем же id, стираются при выходе, а неиспользуемые старше 90 суток удаляются при запуске. Цепочка кода: свой продукт → кэш (офлайн, меньше секунды; фоном проверка `If-None-Match`) → `GET /v1/foods/by-gtin`; при отсутствии сети или `503` код ждёт в `pending_lookups` (повтор с задержкой 1 мин → 6 ч, не больше 10 попыток, 7 суток, 50 кодов) и после ответа тихо кэшируется. После pull недостающие продукты, на которые ссылаются записи, догружаются по id пачками по 100; `missing` не считается удалением. Статус своего продукта клиент выводит той же функцией, что и сервер (`CatalogSharing`, общая таблица `contracts/catalog/share-transitions.json`).
- **Схема сервера зеркалит CHECK клиента** — лимиты граммов (запись дневника ≤ 5000, бытовая мера ≤ 2000, ингредиент ≤ 5000), вес готового блюда ≤ 50000, вода 1…5000 мл, формат `date`, непустые имена, `updated_at >= created_at`; границы снимка КБЖУ считаются от граммов записи. Текстовые поля отклоняют управляющие символы C0/C1/DEL, bidi-управляющие и одиночные суррогаты.
- **Защита push** — один push на пользователя одновременно (иначе `429 sync_busy`), `lock_timeout`/`statement_timeout` транзакции, при транзиентных сбоях БД `503 sync_unavailable`; оба ответа с `Retry-After`. Тело push до 256 KiB только при корректно сформированном Bearer, иначе общий лимит 64 KiB.
- **Ошибки на клиенте** — транзиентные (сеть, 408, 429, 5xx, ответы без нашего `problem+json`) никогда не переводят op в `dead`; только `400`/`413`/`422` с `problem+json` делят пакет пополам до единственной op-причины. `Retry-After` сохраняется как `not_before` (30 с … 6 ч).
- **Владелец локальных данных** — id пользователя хранится в `app_meta`; при входе под другим пользователем локальные данные, outbox и `sync_state` стираются (схема остаётся, заново создаются 4 слота по умолчанию), идущий синк отменяется (`SyncLock.exclusive`), синк отказывается от push, если владелец не совпадает. При выходе дневник и прочие синхронизируемые данные, очередь отправки и `sync_state` стираются (работает и без сети; перед стиранием ставится метка «стирание не закончено», и оно повторяется при следующем запуске и перед следующим входом; метка ставится до очистки сессии, после успешного стирания WAL усекается `PRAGMA wal_checkpoint(TRUNCATE)`, пауза `not_before` сохраняется); профиль и планы целей стираются вместе с ними (они синхронизируются, возвращаются первичной загрузкой, а маршрутизация «есть план» ждёт `initial_pull_complete`); остаются только владелец и пауза `not_before`. Стирает только явный выход: принудительное завершение сессии (отозванный или истёкший refresh-токен) оставляет данные и очередь для повторного входа того же пользователя.
- **Приёмы пищи на свежей установке** — до завершения первой полной загрузки (`initial_pull_complete`) клиент не разрешает править слоты (`DomainError.SyncPending`), иначе локальное «семя» с `updated_at = 0` конфликтовало бы с серверными слотами. Дефолтные слоты создаются локально с `updated_at = 0`, поэтому любая версия сервера выигрывает LWW.
- **Курсор** — лежит в локальной таблице `sync_state` (вместе с `not_before`, `app_version`, `pull_skipped`, `initial_pull_complete`).
- **Триггеры** — WorkManager: уникальные работы `vyta-sync-now` (после локальных изменений с debounce 3 с, входа, при остатке работы, отложенный по `Retry-After`) и `vyta-sync-periodic` (раз в час); условие — сеть. Выход отменяет обе.

## 7. API (набросок, `/v1`)

| Метод и путь | Назначение |
|---|---|
| `POST /v1/auth/register/start` → `/verify` → `/complete` | инвайт + email → код из письма → токен регистрации + пароль → сессия |
| `POST /v1/auth/password/forgot` → `/verify` → `/reset` | забытый пароль по коду из письма; `POST /v1/me/password/start` / `complete` / `forgot-start` / `complete-forgot` — смена пароля; `POST /v1/admin/users/{id}/password-reset` — запасной код от админа; см. [api/auth.md](api/auth.md) |
| `GET /v1/me` | текущий пользователь |
| `POST /v1/auth/login` / `POST /v1/auth/refresh` / `POST /v1/auth/logout` | сессии |
| `POST /v1/sync/push` | пакет операций outbox (до 100), результат по каждой; см. [api/sync.md](api/sync.md) |
| `GET /v1/sync/pull?cursor=&limit=` | изменения пользователя после курсора (tombstones включены); см. [api/sync.md](api/sync.md). Синхронизируются: `food`, `food_unit`, `favorite`, `recipe`, `recipe_item`, `diary_entry`, `diary_day`, `water_entry`, `meal_slot`, `profile`, `goal_plan`; вес — в своём срезе |
| `GET /v1/foods/by-gtin/{gtin}` | поиск по штрихкоду: свои → каталог → OFF; `found` или `needs_review` (черновик); `ETag`; см. [api/catalog.md](api/catalog.md) |
| `GET /v1/foods?ids=` | продукты по id (до 100) + `missing`: каталожные продукты, на которые ссылаются записи |
| `GET /v1/foods/search?q=` | поиск: словоформы, опечатки, `ё`/`е`; пагинация по курсору (до 200) |
| `POST /v1/photos` | загрузить фото блюда/этикетки → 202 + job_id |
| `GET /v1/photos/{job_id}` | статус и результат |
| `GET /v1/me/export?format=json` / `?format=csv&dataset=diary|water` | экспорт данных потоком; см. [api/account.md](api/account.md) |
| `POST /v1/me/delete` `{password}` → 204 | удаление аккаунта; см. [api/account.md](api/account.md) |
| `/v1/admin/invites`, `/v1/admin/foods` (очередь, `approve`/`reject`/`hide`, `PATCH`), `/v1/admin/users` (список, `disable`/`enable`) | админка (role = admin); контракт — [api/admin.md](api/admin.md); `GET /v1/admin/maintenance` — состояние фоновых задач и бэкапов. Статус воркера (`/v1/admin/worker`) — со срезом 4.7 |
| `GET /health`, `GET /ready` | liveness / readiness |

Ошибки — единый формат (RFC 9457 Problem Details). Списки — только с пагинацией и лимитом.

## 8. Безопасность

- Пароли — Argon2id (`argon2-cffi`), параметры проверяются на целевом железе.
- Access-токен JWT, TTL 15 мин; refresh-токен непрозрачный, хранится хэшем, ротация при каждом использовании, повторное использование старого токена отзывает всё семейство (кроме окна 30 с сразу после ротации — защита от двойного refresh на плохой сети); подробности — `docs/api/auth.md`.
- Авторизация на каждом запросе: все запросы к пользовательским данным фильтруются по `user_id` из токена (защита от IDOR); админские маршруты — проверка роли.
- Коды из письма: 6 цифр, HMAC-SHA256 с серверным pepper (в БД только хэш), TTL 15 мин, 5 попыток (счётчик коммитится даже при неверном вводе), пауза 60 с, не более 10 кодов на адрес в сутки, блокировка после 20 неверных за сутки; ответы `start`/`forgot` одинаковы для любого адреса, письмо уходит фоновой задачей; токены регистрации и сброса одноразовы, 10 мин, хранятся хэшем и привязаны к адресу (и инвайту). Секреты и коды не логируются. Лимиты и блокировка считаются по назначению; публичный запрос не заменяет код, выданный админом. Остаточный риск по времени ответа описан в `docs/api/auth.md` (ветки «адрес есть / нет» делают одинаковые запросы, но не идентичную работу). Подробности: `docs/api/auth.md`.
- Rate limiting: логин/регистрация/коды, синхронизация (push 60/мин, pull 120/мин на пользователя; параллельный push — `429 sync_busy`), загрузка фото (в т.ч. квота фото в день на пользователя).
- Загрузка фото: проверка типа и размера, перекодирование на сервере, удаление EXIF (геолокация) — и на клиенте, и на сервере.
- Фото без opt-in удаляются после обработки; удаление аккаунта каскадно удаляет данные и файлы.
- Секреты — только через переменные окружения / docker secrets, не в репозитории.
- Наружу открыт только `cloudflared`; PostgreSQL, воркер и VLM не публикуются.
- Удаление аккаунта (`POST /v1/me/delete`, [api/account.md](api/account.md)): `refresh_tokens` и `invites` связаны с `users` через `ON DELETE CASCADE`. Порядок блокировок: сначала `SELECT ... FROM refresh_tokens WHERE user_id = :id ORDER BY id FOR UPDATE`, затем `user_sync_state` (`FOR UPDATE`), затем `DELETE FROM users` (`lock_user_for_deletion` в `app/services/sessions.py`). `DELETE` берёт `FOR UPDATE` на строке пользователя, а она конфликтует с `FOR KEY SHARE` от вставки токена и от push синхронизации (push держит `user_sync_state` и затем берёт этот `KEY SHARE`), поэтому счётчик синхронизации нужно заблокировать до удаления. При ошибке `40P01` (deadlock) транзакция повторяется.
- Канонический порядок блокировок: `refresh_tokens` (по `id`) → `user_sync_state` → строка `users`. Refresh/logout/обнаружение повторного использования после advisory-lock семейства блокируют ВСЕ токены семейства по `id` и только потом перечитывают предъявленный токен (иначе при самом большом `id` порядок инвертируется относительно массового отзыва). Блокировка/разблокировка/сброс и смена пароля (в том числе по коду из письма и админский запасной код) берут строку `users` как `FOR NO KEY UPDATE` только через `lock_user_for_credential_change` (токены, затем строка пользователя; `lock_user` всегда идёт после `lock_user_tokens`), чтобы не конфликтовать с `KEY SHARE` вставки токена, и `user_sync_state` им не нужен. Если цель блокировки — администратор, строки цели, актора и всех активных администраторов берутся одним запросом в порядке `id` (проверка «последний администратор» и перепроверка актора под блокировкой); иначе два администратора, блокирующих друг друга, взаимоблокировались бы. Порядок по `id` (UUIDv7) важен только как единый для всех. Для регистрации по коду из письма порядок такой: `invites` (`FOR NO KEY UPDATE`; `start` берёт `FOR KEY SHARE`) → `email_codes` / `email_tokens`; `FOR NO KEY UPDATE` на инвайте не конфликтует с `KEY SHARE`, который берёт вставка строки кода или токена, поэтому проверка кода и повторная отправка не блокируют друг друга. Предполагается `READ COMMITTED`.
- Сессии после сброса пароля, смены пароля и блокировки: все refresh-токены отзываются и `users.session_version` увеличивается. Access-токен несёт claim `sv` (версия на момент выдачи); `current_user` сравнивает его с `users.session_version`, поэтому старые access-токены перестают действовать сразу, а не через `JWT_ACCESS_TTL_S`. Login после Argon2 перечитывает строку `FOR SHARE` и отклоняет вход, если версия изменилась; обновление хэша пароля (rehash) выполняется отдельной короткой транзакцией с условием `WHERE password_hash = :old AND session_version = :sv`, без Argon2 под блокировками.

## 9. Развёртывание

- Docker Compose на домашнем сервере: `backend`, `postgres`, `maintenance` (периодические задачи, ADR-0011), `backup`, `ml-worker`, `vlm` (профиль с GPU), `cloudflared`, опционально `minio`. Тома: `pgdata`, `ledger` (журнал удалений аккаунтов), `backups` (дампы, доступны только сервису backup), `backup-status` (`status.json`, его читает `maintenance`).
- Хранилище фото: по умолчанию локальный volume; абстракция `PhotoStorage` позволяет переключиться на MinIO/S3 без изменения кода.
- Доступ извне — Cloudflare Tunnel, поддомен на `pillpal.xyz` (например `api.vyta.pillpal.xyz`); домен и все адреса — переменные окружения (ADR-0006).
- ML-воркер может работать на другой машине с GPU — ему нужен только доступ к PostgreSQL и хранилищу фото (через приватную сеть / туннель). Если воркер офлайн, задачи ждут в очереди.
- Разработка: тот же compose локально на ноутбуке.

## 10. Наблюдаемость

- Структурированные JSON-логи (`structlog`), `request_id` в каждом запросе и в задачах воркера.
- `/health` — процесс жив; `/ready` — есть соединение с БД и применены миграции.
- Метрики задач: длина очереди, время обработки, доля `failed` — видны в админке.
- Логи не содержат паролей, токенов и содержимого фото.

## 11. Бэкапы

- Сервис `backup` (не root, роль `vyta_backup`, только чтение; дамп и счётчики строк — из одного снимка): раз в сутки `pg_dump -Fc`, проверка архива, SHA-256, атомарная публикация; ротация 14 дней, три последних набора неприкосновенны.
- Раз в неделю `restore-verify.sh` поднимает одноразовый кластер на tmpfs, восстанавливает дамп и проверяет версию схемы, чтение таблиц, **совпадение числа строк с `.meta`** (счётчики сняты в том же снимке, что и дамп) и инвариант `last_seq >= max(server_seq)`.
- Порядок восстановления: дамп в свежую БД → миграции → эпоха синка (строго монотонная) → повтор удалений из журнала → отзыв сессий → обмен имён баз (старая сохраняется для отката) — [ops/backup-restore.md](ops/backup-restore.md), решения — [ADR-0011](adr/0011-background-jobs-and-backups.md).
- База `<db>_pre_restore_<метка>`, оставшаяся после восстановления, хранит данные удалённых аккаунтов: её нужно удалить за 24 часа (`rollback-restore.sh` откатывает восстановление).
- Удалённые данные живут в бэкапах до 14 суток; журнал удалений (`ledger.jsonl`, только id и время) лежит вне БД.
- Фото датасета (opt-in) бэкапятся отдельно.

## 12. CI/CD (GitHub Actions)

| Пайплайн | Шаги |
|---|---|
| backend | ruff (lint + format check) → mypy → pytest с сервисом PostgreSQL → проверка миграций Alembic (upgrade/downgrade) |
| ml-worker | ruff → mypy → pytest (VLM замокан на уровне HTTP-контракта) |
| android | ktlint + detekt → unit-тесты shared и androidApp (включая Compose UI-тесты на Robolectric) → проверка эталонов скриншотов Roborazzi (`verifyRoborazziDebug`, если эталоны есть) → `assembleRelease`. Ручной запуск (`workflow_dispatch`) записывает эталоны и выкладывает их артефактом |
| release | по тегу `v*`: сборка подписанного APK (ключ — в секретах GitHub) → GitHub Releases |

Ветки: `main` защищена, работа в feature-ветках, слияние через PR после зелёного CI.

## 13. Решения, требующие проверки

- Модель VLM и квантизация — после получения характеристик сервера (бенчмарк).
- Чтение штрихкодов (zxing-cpp) на реальных упаковках и на устройстве без GMS — проверить вручную перед релизом APK.
- Лимиты и условия Open Food Facts API — значения в конфигурации консервативные и не сверены с актуальной документацией OFF (ADR-0010); проверить перед релизом.
- Формат DataMatrix «Честного знака» на разных категориях товаров — собрать образцы.
