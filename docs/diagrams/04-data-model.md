# 04. Модель данных

Идентификаторы — UUIDv7; для синхронизируемых сущностей их генерирует клиент. Ограничения живут в схеме (CHECK, UNIQUE, FK), а не только в коде. Сервер зеркалит CHECK клиента.

## Сервер: авторизация (есть, 4.1)

Миграция `20261129_0002_auth_users_invites_refresh_tokens`.

```mermaid
erDiagram
    users ||--o{ invites : "создал (created_by)"
    users |o--o{ invites : "использовал (used_by)"
    users ||--o{ refresh_tokens : "владеет"
    refresh_tokens |o--o| refresh_tokens : "replaced_by"

    users {
        uuid id PK "UUIDv7"
        citext email UK
        text password_hash "Argon2id"
        enum role "user или admin"
        enum status "active или disabled"
        timestamptz created_at
        timestamptz updated_at
    }
    invites {
        uuid id PK
        varchar code_hash UK "SHA-256 нормализованного кода"
        uuid created_by FK "ON DELETE CASCADE"
        varchar note "до 100 символов"
        timestamptz created_at
        timestamptz expires_at "больше created_at"
        uuid used_by FK "вместе с used_at"
        timestamptz used_at
        timestamptz revoked_at "не вместе с used_at"
    }
    refresh_tokens {
        uuid id PK
        uuid user_id FK "ON DELETE CASCADE"
        varchar token_hash UK "SHA-256"
        uuid family_id "индекс, advisory-lock"
        timestamptz created_at
        timestamptz expires_at
        timestamptz revoked_at
        uuid replaced_by FK "уникален, требует revoked_at"
    }
```

## Сервер: синхронизация (есть, 4.4)

Миграция `20261129_0003_sync_tables` (ADR-0008, контракт — [docs/api/sync.md](../api/sync.md)). У каждой синхронизируемой таблицы также есть `server_seq` (уникален в пределах пользователя), `last_op_id`, `server_updated_at`; время клиента — `bigint` в мс. Ссылки записей на продукты и рецепты — «мягкие», без FK (D3).

```mermaid
erDiagram
    users ||--|| user_sync_state : "счётчик"
    users ||--o{ sync_ops : "журнал"
    users ||--o{ diary_entries : "владеет"
    users ||--o{ diary_days : "владеет"
    users ||--o{ water_entries : "владеет"
    users ||--o{ meal_slots : "владеет"
    users ||--o{ recipes : "владеет"
    users ||--o{ favorites : "владеет"
    users |o--o{ foods : "created_by"
    foods ||--o{ food_units : "FK CASCADE"
    recipes ||..o{ recipe_items : "мягкая ссылка"
    foods ||..o{ diary_entries : "мягкая ссылка"

    user_sync_state {
        uuid user_id PK
        bigint last_seq "растёт под FOR UPDATE"
    }
    sync_ops {
        uuid user_id PK
        uuid op_id PK
        text entity
        text entity_id
        bytea request_hash "SHA-256 op"
        jsonb result
        timestamptz received_at
    }
    diary_entries {
        uuid user_id PK
        uuid id PK
        date date
        text meal_slot
        uuid food_id "или recipe_id"
        uuid recipe_id
        float8 grams "больше 0, до 5000"
        jsonb nutrients_snapshot
        text status "draft, recognizing, confirmed"
        bigint updated_at
        bigint deleted_at "tombstone"
    }
    diary_days {
        uuid user_id PK
        date date PK
        bool completed
    }
    water_entries {
        uuid user_id PK
        uuid id PK
        int ml "1..5000"
        bigint deleted_at
    }
    meal_slots {
        uuid user_id PK
        text key PK
        text name
        int sort_order
        bool hidden
    }
    recipes {
        uuid user_id PK
        uuid id PK
        text name
        float8 cooked_weight_g "больше 0, до 50000"
        bigint deleted_at
    }
    recipe_items {
        uuid user_id PK
        uuid id PK
        uuid recipe_id
        uuid food_id
        float8 grams
    }
    favorites {
        uuid user_id PK
        uuid food_id PK
        bigint deleted_at "оживает по LWW"
    }
    foods {
        uuid id PK "глобальный каталог"
        text gtin
        text name
        float8 kcal "на 100 г"
        enum source "off, user, admin, reference"
        enum status "private, pending, approved, rejected, hidden"
        bool share_requested "просьба автора; только user"
        text synonyms "в поиске; reference"
        text external_id "usda:id; только reference, уникален"
        uuid created_by FK "SET NULL"
    }
    food_units {
        uuid id PK
        uuid food_id FK
        uuid owner_id FK
        text name
        float8 grams "до 2000"
    }
```

## Сервер: каталог и Open Food Facts (есть, 4.5b)

Миграция `20261129_0004_catalog` ([ADR-0010](../adr/0010-catalog-open-food-facts.md), [api/catalog.md](../api/catalog.md)). К `foods` добавлены вычисляемые столбцы (Postgres генерирует сам): `gtin14` (код, дополненный нулями до 14 цифр), `search_text` (нижний регистр, `ё → е`, название + бренд) и `search_vector` (русский tsvector); индексы — GIN по `search_text` (триграммы) и по `search_vector`, уникальный частичный `uq_foods_off_gtin14` (не больше одной строки `off` на GTIN). CHECK: одобренный `off` продукт правдоподобен (освобождены только неодобренные); у `off` нет владельца и `server_seq`.

```mermaid
erDiagram
    foods |o--o{ barcode_lookups : "food_id, SET NULL"

    foods {
        uuid id PK
        text gtin
        text gtin14 "вычисляемый, индекс; уникален для off"
        text search_text "вычисляемый, GIN trigram"
        tsvector search_vector "вычисляемый, GIN"
        text_array quality_flags "флаги очистки"
        timestamptz fetched_at "off: когда получен"
        bigint off_last_modified "last_modified_t из OFF"
        bigint locked_at "правка админа: не обновлять"
    }
    barcode_lookups {
        char14 gtin14 PK
        enum outcome "found, not_found, needs_review"
        uuid food_id FK "SET NULL"
        jsonb payload "needs_review: черновик"
        timestamptz fetched_at
        timestamptz next_attempt_at "TTL негативного кэша"
        int attempts
    }
```

`barcode_lookups` намеренно без столбца пользователя: не хранится, кто что сканировал. Временные сбои не кэшируются. Частичный индекс `ix_barcode_lookups_food_id` — по внешнему ключу.

## Сервер: администрирование и жизненный цикл данных (схема, 4.8/4.9)

Миграция `20261129_0005_admin_and_lifecycle`. `users.session_version` (int, по умолчанию 0) растёт при сбросе пароля и блокировке. `email_codes` — одноразовые коды из письма (регистрация, забытый пароль, смена пароля; админский сброс — запасной путь). Хэш кода — HMAC-SHA256 с серверным pepper из окружения: 6-значный код против голого хэша подбирается мгновенно. Один активный код на пару (purpose, email) — частичный уникальный индекс. Миграция `20261129_0006_email_auth`: `email_codes.invite_id` (код регистрации привязан к инвайту) и `failed_attempts` и `last_failed_at` (временная блокировка по назначению и адресу), индекс `(email, created_at)`; `email_tokens` — одноразовые токены регистрации и сброса после верного кода (в БД только SHA-256). `created_by` — `ON DELETE SET NULL`.

```mermaid
erDiagram
    users |o--o{ email_codes : "для (user_id, CASCADE)"
    users |o--o{ email_codes : "выдал (created_by, SET NULL)"
    invites |o--o{ email_codes : "для регистрации (invite_id, CASCADE)"
    users |o--o{ email_tokens : "сброс (user_id, CASCADE)"
    invites |o--o{ email_tokens : "регистрация (invite_id, CASCADE)"

    email_codes {
        uuid id PK "UUIDv7"
        varchar purpose "register, password_reset, password_change"
        citext email "до создания пользователя тоже"
        uuid user_id FK "NULL только для register"
        varchar code_hash "HMAC-SHA256, 64 символа"
        int attempts "от 0 до max_attempts"
        smallint max_attempts "больше 0, по умолчанию 5"
        uuid created_by FK "nullable, админ"
        timestamptz created_at
        timestamptz expires_at "больше created_at"
        timestamptz consumed_at "не вместе с revoked_at"
        timestamptz revoked_at
        uuid invite_id FK "nullable, только для register"
        int failed_attempts "только неверные, не больше attempts"
        timestamptz last_failed_at "последняя неверная попытка"
    }
    email_tokens {
        uuid id PK "UUIDv7"
        varchar kind "registration, password_reset"
        varchar token_hash "SHA-256, уникален"
        citext email
        uuid user_id FK "только для password_reset"
        uuid invite_id FK "только для registration"
        timestamptz created_at
        timestamptz expires_at "10 минут"
        timestamptz consumed_at "одноразовый"
    }
    server_state {
        smallint id PK "всегда 1"
        bigint sync_epoch "не меньше 1"
    }
    job_runs {
        text name PK
        timestamptz last_started_at
        timestamptz last_finished_at
        timestamptz last_success_at
        varchar last_status "ok, error, running"
        varchar last_error "до 500 символов"
        bigint last_rows
    }
    pending_file_deletions {
        uuid id PK
        text storage_key UK
        varchar reason
        timestamptz created_at
        int attempts
        timestamptz next_attempt_at "индекс"
        varchar last_error
    }
```

## Сервер: профиль и нормы (есть, 4.2)

Миграция `20261130_0008_profile_goal_plans` ([docs/api/sync.md](../api/sync.md)). Обе таблицы синхронизируются как остальные (`server_seq`, `last_op_id`, `server_updated_at`, `updated_at`), без tombstone. Профиль — синглтон (`entity_id = self`), планы — по дате `valid_from`; `id` плана — обычная колонка, а не часть ключа. CHECK зеркалят клиента (границы — в [api/sync.md](../api/sync.md)).

```mermaid
erDiagram
    users ||--o| user_profiles : "владеет (одна строка)"
    users ||--o{ goal_plans : "владеет (по valid_from)"

    user_profiles {
        uuid user_id PK
        text sex "male, female"
        int age_years "18..100"
        date age_recorded_on
        float8 height_cm "120..230"
        float8 weight_kg "30..300"
        text activity "sedentary..very_high"
        bigint updated_at
    }
    goal_plans {
        uuid user_id PK
        date valid_from PK
        uuid id "обычная колонка"
        text goal_type "cut, maintain, gain"
        float8 rate_kg_week "-1.5..1.0, знак как у goal_type"
        float8 effective_rate_kg_week "до 3.0 по модулю"
        float8 protein_g_kg "больше 0, до 5"
        float8 fat_g_kg "больше 0, до 5"
        float8 bmr
        float8 tdee
        int kcal_target "1000..13500"
        int protein_g "0..2000"
        int fat_g "0..2000"
        int carb_g "0..2000"
        bool below_floor_confirmed
        float8 target_weight_kg "NULL, 30..300; NULL для maintain"
        bigint created_at
        bigint updated_at
    }
```

## Сервер: планируется (фото, 4.7)

Таблицы из архитектуры (§5) и [ADR-0016](../adr/0016-photo-pipeline.md), которых в коде ещё нет. Ничего из этого не синхронизируется. Записи дневника с задачей не связаны: подтверждение создаёт обычные `confirmed` строки `diary_entries` ([ADR-0017](../adr/0017-photo-drafts-client.md)). `dataset_samples.job_id` — без внешнего ключа: строка задачи удаляется через 30 дней, а образец живёт до отзыва согласия.

```mermaid
erDiagram
    users ||--o{ photo_jobs : "CASCADE"
    users ||--o{ dataset_samples : "только opt-in, CASCADE"
    photo_jobs ||..o| dataset_samples : "job_id, без FK"

    users {
        uuid id PK
        bool photo_dataset_consent "NOT NULL, по умолчанию false"
        timestamptz photo_dataset_consent_at
    }
    photo_jobs {
        uuid id PK "UUIDv7 клиента, ключ идемпотентности"
        uuid user_id FK
        text kind "dish, label"
        text status "queued, processing, done, failed, cancelled, expired"
        date date "null для label"
        text meal_slot "null для label"
        text storage_key "null после удаления или переноса"
        text image_sha256 "SHA-256 загруженных байтов"
        int bytes "1..4 МиБ"
        int attempts "0..max_attempts"
        int max_attempts "3"
        timestamptz run_after
        text lease_token "NOT NULL только в processing"
        timestamptz lease_expires_at "NOT NULL только в processing"
        text locked_by
        jsonb result "NOT NULL только в done"
        text model
        text prompt_version
        text error_code "только у failed"
        bool consent_dataset "копия согласия; false для label"
        timestamptz created_at
        timestamptz finished_at "NOT NULL у финальных"
        timestamptz confirmed_at "только у done"
    }
    dataset_samples {
        uuid id PK
        uuid user_id FK "индекс"
        uuid job_id UK
        text photo_key UK "dataset/user_id/job_id.jpg"
        jsonb prediction
        jsonb confirmed
        timestamptz created_at
    }
    worker_heartbeats {
        text worker_id PK
        text model
        text prompt_version
        bool vlm_ok
        timestamptz seen_at
    }
```

CHECK `photo_jobs`: `kind` и `status` из списков; `dish` ⇒ `date` и `meal_slot` NOT NULL, `label` ⇒ оба NULL и `consent_dataset = false`; `0 <= attempts <= max_attempts`; `processing` ⇔ аренда задана; финальный статус ⇔ `finished_at`; `done` ⇔ `result`; `error_code` ⇔ `failed`; `confirmed_at` только у `done`; `bytes` 1…4 МиБ. Любой выход из `processing` обнуляет аренду; любая постановка фото на удаление обнуляет `storage_key`.

Индексы `photo_jobs`: частичные `(run_after, created_at) WHERE status = 'queued'` и `(lease_expires_at) WHERE status = 'processing'` (забор и «жатва»), `(created_at) WHERE status IN ('queued','processing')` (истечение 72 часа), `(finished_at) WHERE` финальный статус (очистка 30 дней); `(user_id, created_at)` — квота 60 за 24 часа и удаление аккаунта. `dataset_samples (user_id)` — отзыв согласия.

### Клиент: черновики по фото (планируется, 4.7)

Миграция `8.sqm`, схема 9. Не входит в outbox; `LocalDataGuard` сначала отменяет работы с тегом `photo`, потом стирает строки и файлы. Работы сверяют `account_id` черновика с текущим владельцем перед каждым запросом.

```mermaid
erDiagram
    photo_drafts {
        text id PK "= job_id"
        text account_id "владелец, id пользователя на сервере"
        text kind "dish, label"
        text date
        text meal_slot
        text local_path "внутреннее хранилище; NULL после удаления файла"
        text status "pending_upload, queued, processing, ready, failed, expired, cancelling, confirming, done"
        text result_json
        text error_code
        integer attempts
        integer not_before
        integer created_at
        integer updated_at
    }
```

## Клиент: SQLDelight (есть, 4.3)

Файлы `apps/android/shared/src/commonMain/sqldelight/app/vyta/shared/db/*.sq`, версия схемы 3 (миграция `2.sqm`: статус `parked` и индекс outbox, CHECK рецептов и воды как на сервере). Время — `INTEGER` в мс, `deleted_at` — tombstone. Здесь нет `user_id`: все данные принадлежат одному владельцу из `app_meta`.

```mermaid
erDiagram
    foods ||--o{ food_units : "food_id FK"
    foods ||--o| favorites : "food_id"
    foods |o..o{ diary_entries : "food_id"
    recipes |o..o{ diary_entries : "recipe_id"
    recipes ||--o{ recipe_items : "recipe_id FK"
    foods ||..o{ recipe_items : "food_id"
    meal_slots ||..o{ diary_entries : "meal_slot = key"
    diary_days ||..o{ diary_entries : "date"
    diary_days ||..o{ water_entries : "date"

    foods {
        text id PK
        text gtin "индекс"
        text name
        text search_key
        real kcal "на 100 г"
        real protein
        real fat
        real carbs
        text source "off, user, admin"
        text status "private, pending, approved, rejected, hidden"
        text created_by "только локально"
        integer deleted_at
        integer share_requested "0/1, синхронизируется"
        text origin "local или catalog"
        integer cached_at "только у catalog"
        text catalog_etag
        text gtin14 "индекс, добивка нулями"
    }
    pending_lookups {
        text gtin14 PK
        integer created_at
        integer attempts
        integer next_attempt_at
    }
    food_units {
        text id PK
        text food_id FK
        text name
        real grams "больше 0, до 2000"
    }
    favorites {
        text food_id PK
        integer deleted_at
    }
    recipes {
        text id PK
        text name
        real cooked_weight_g "больше 0, до 50000"
        integer deleted_at
    }
    recipe_items {
        text id PK
        text recipe_id FK
        text food_id
        real grams "до 5000"
    }
    diary_entries {
        text id PK
        text date "YYYY-MM-DD"
        text meal_slot
        text food_id "либо recipe_id"
        text recipe_id
        real grams "больше 0, до 5000"
        text unit_id
        text nutrients_snapshot "обязателен для confirmed"
        text status "draft, recognizing, confirmed"
        integer updated_at
        integer deleted_at
    }
    diary_days {
        text date PK
        integer completed
    }
    water_entries {
        text id PK
        text date
        integer ml "1..5000"
        integer deleted_at
    }
    meal_slots {
        text key PK
        text name
        integer sort_order
        integer default_minute "0..1439"
        integer hidden
    }
```

## Сервер: вес (есть, 4.6)

Миграция `20261130_0011_weight_entries` ([docs/api/sync.md](../api/sync.md)). Одна строка на пользователя и локальный день; ключ — дата, поэтому tombstone оживает более новым взвешиванием (чистый LWW, как у `favorites`). CHECK зеркалят клиента.

```mermaid
erDiagram
    users ||--o{ weight_entries : "владеет (по date)"

    weight_entries {
        uuid user_id PK
        date date PK "не раньше 2000-01-01"
        float8 weight_kg "30..300"
        bigint created_at
        bigint deleted_at "NULL или равен updated_at"
        bigint updated_at
        bigint server_seq "уникален в паре с user_id"
        uuid last_op_id
    }
```

### Вес на клиенте (синхронизируется)

Схема версии 8 (`7.sqm`). Строки уходят в outbox как `weight_entry` (`entity_id = date`); `LocalDataGuard` стирает таблицу при выходе и при входе другого пользователя.

```mermaid
erDiagram
    weight_entries {
        text date PK "YYYY-MM-DD, одно взвешивание в день"
        real weight_kg "30..300, шаг 0.1 задаёт LogWeight"
        integer created_at
        integer updated_at
        integer deleted_at "NULL или равен updated_at"
    }
```

### Профиль и планы целей на клиенте (синхронизируются)

Схема версии 5 (миграции `3.sqm`, `4.sqm`). Строки уходят в outbox как `profile` (`entity_id = self`) и `goal_plan` (`entity_id = valid_from`); `LocalDataGuard` стирает обе таблицы при выходе и при входе другого пользователя.

```mermaid
erDiagram
    user_profile ||..o{ goal_plans : "вес и параметры на момент расчёта"

    user_profile {
        integer id PK "всегда 1"
        text sex "male или female"
        integer age_years "18..100 на дату age_recorded_on"
        text age_recorded_on "YYYY-MM-DD, возраст сегодня считается от неё"
        real height_cm "120..230"
        real weight_kg "30..300, на момент расчёта"
        text activity "sedentary до very_high"
        integer updated_at
    }
    goal_plans {
        text id PK "UUIDv7"
        text valid_from UK "YYYY-MM-DD, естественный ключ; повторное сохранение за день обновляет строку на месте"
        text goal_type "cut, maintain, gain"
        real rate_kg_week "запрошенный темп, -1.5..1.0, знак как у goal_type"
        real effective_rate_kg_week "темп итоговой нормы: (kcal_target - tdee) * 7 / 7700"
        real protein_g_kg
        real fat_g_kg
        real bmr
        real tdee
        integer kcal_target "не меньше 1000"
        integer protein_g
        integer fat_g
        integer carb_g
        integer below_floor_confirmed "0 или 1"
        real target_weight_kg "NULL для maintain, 30..300"
        integer created_at
        integer updated_at
    }
```

### Служебные таблицы клиента

```mermaid
erDiagram
    app_meta ||..o{ outbox : "владелец данных"
    app_meta ||..|| sync_state : "стираются вместе"

    app_meta {
        text key PK "например id владельца"
        text value
    }
    sync_state {
        text key PK "pull_cursor, initial_pull_complete, app_version, pull_skipped, not_before, last_success_at, last_failure, profile_backfill_pending"
        text value
    }
    outbox {
        integer seq PK "порядок отправки"
        text op_id UK "UUIDv7, idempotency key"
        text entity "food, diary_entry, meal_slot и др."
        text entity_id
        text op_type "upsert или delete"
        text payload "JSON"
        integer created_at
        integer attempts
        text last_error
        text status "pending, dead, parked"
    }
```

- `app_meta` хранит id владельца локальных данных. При входе под другим пользователем `LocalDataGuard` стирает пользовательские таблицы, outbox и `sync_state` (схема и `app_meta` остаются), а также профиль и планы целей, и заново создаёт 4 слота приёмов пищи. При выходе (`onLogout`) стираются всё синхронизируемое, outbox и `sync_state`, и профиль с планами целей (остаются владелец и `not_before`); метка `wipe_pending` в `app_meta` переживает сбой стирания и повторяет его при запуске. При первом входе на свежей установке (владельца ещё нет) те же 4 слота создаются, если их нет.
- Индекс `outbox (entity, entity_id, status)` нужен синку: поиск ожидающей op по строке при pull.
- `sync_state`: курсор pull, флаг первичной загрузки, версия приложения (для возврата `parked` и `dead` после обновления), флаг пропущенных при pull строк, пауза `not_before` после `Retry-After`, время последнего успешного прогона `last_success_at` (для индикатора синка в профиле), `last_failure` (класс ошибки последнего неудачного прогона; снимается успехом; по нему экран «Загружаем ваши данные» предлагает продолжить) и `profile_backfill_pending` (метка: колбэк обновления не смог поставить профиль и планы в очередь, движок повторит). Сброс курсора и повторная загрузка после обновления снимают и `initial_pull_complete`.
