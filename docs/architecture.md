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
        Cam["CameraX + ML Kit Barcode"]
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
        API --> FS
        W --> PG
        W --> FS
        W --> LLM
        BK --> PG
    end

    Net -- "HTTPS /v1" --> CF["Cloudflare Edge (api.vyta.pillpal.xyz)"] --> CFD
    API -. "lookup + cache" .-> OFF["Open Food Facts API"]
```

## 2. Клиент (Kotlin Multiplatform)

| Слой | Технологии | Ответственность |
|---|---|---|
| UI | Compose Multiplatform, Material 3, Navigation | Экраны, тема (светлая/тёмная), строки в ресурсах (RU, i18n-ready) |
| Presentation | ViewModel (KMP lifecycle), StateFlow | Состояние экранов, UDF |
| Domain | Чистый Kotlin (commonMain) | Расчёт норм, адаптивный TDEE, суммирование КБЖУ, разбор GS1, правила рецептов |
| Data | SQLDelight, Ktor Client, kotlinx.serialization | Локальная БД, outbox, синк, API |
| DI | Koin | Связывание модулей |
| Platform (androidMain) | CameraX, ML Kit Barcode Scanning, WorkManager, локальные уведомления | Камера, фоновые задачи |

Принципы:

- Вся бизнес-логика — в `shared/commonMain` и покрыта unit-тестами (kotlin.test). Так iOS позже переиспользует домен и данные целиком.
- UI никогда не ходит в сеть напрямую: только через репозитории, которые пишут в локальную БД и outbox.
- Секреты (сессия с refresh-токеном) — шифруются Tink AEAD (AES-256-GCM) и хранятся в DataStore; ключевой набор обёрнут ключом Android Keystore. Данные авторизации исключены из бэкапа и переноса на новое устройство.
- ML Kit Barcode Scanning используется в «bundled»-варианте (модель внутри APK), чтобы не зависеть от Google Play Services. *Проверить на этапе каркаса: размер APK и работу на устройстве без GMS.*

## 3. Backend (FastAPI)

- Python 3.12+, FastAPI, Pydantic v2, SQLAlchemy 2 (async) + asyncpg, Alembic.
- Модульная структура по доменам: `auth`, `users`, `catalog`, `diary`, `sync`, `photos`, `admin`.
- Каждое изменяющее состояние действие идемпотентно (см. §6).
- Open Food Facts: сервер ходит в публичное API по GTIN, нормализует ответ в свою модель `foods` (`source = off`) и кэширует. Соблюдаем правила OFF: осмысленный User-Agent с названием приложения, без массовых запросов. *Проверить актуальные лимиты OFF перед реализацией.*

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
- Конкретная модель и квантизация выбираются бенчмарком после того, как станут известны характеристики серверного ПК (`docs/ml/benchmark-plan.md`). Воркер сообщает текущую модель в `/admin/worker-status`.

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

Все идентификаторы — UUIDv7 (генерируются клиентом для синхронизируемых сущностей). У синхронизируемых таблиц есть `updated_at`, `deleted_at` (tombstone) и `server_seq` (монотонный номер изменения для pull).

| Таблица | Ключевые поля | Примечания |
|---|---|---|
| `users` | id, email (unique, citext), password_hash, role (user/admin), status, created_at | |
| `invites` | id, code_hash, created_by, expires_at, used_by, used_at, revoked_at | Код хранится в виде хэша |
| `refresh_tokens` | id, user_id, token_hash, family_id, expires_at, revoked_at, replaced_by | Ротация + обнаружение повторного использования |
| `profiles` | user_id, sex, birth_date, height_cm, activity_level, settings (jsonb) | Настройки отображения (приёмы пищи вынесены в `meal_slots`) |
| `goals` | id, user_id, type (cut/bulk/maintain), rate_kg_week, protein_g_kg, fat_g_kg, kcal_target, tdee, valid_from | История норм |
| `foods` | id, gtin (nullable, index), name, brand, per_100 (kcal, protein, fat, carbs, fiber, sugar, salt), source (off/user/admin), status (pending/approved/rejected/hidden), created_by, search_vector | Общий каталог |
| `food_units` | id, food_id, name, grams | «штука», «упаковка», «ложка» |
| `recipes` | id, user_id, name, cooked_weight_g | Синхронизируемая |
| `recipe_items` | id, recipe_id, food_id, grams | |
| `diary_entries` | id, user_id, date, meal_slot, food_id / recipe_id, grams, unit_id, nutrients_snapshot (jsonb), status (draft/recognizing/confirmed), photo_job_id | Снимок КБЖУ на момент записи |
| `diary_days` | user_id, date, completed, updated_at | Только флаг «день завершён» (свой `updated_at`) |
| `water_entries` | id, user_id, date, ml, created_at, updated_at, deleted_at | Append-only; «отмена» = tombstone последней записи; вода за день = сумма живых записей |
| `meal_slots` | user_id, key, name, sort_order, default_minute, hidden, updated_at | Синхронизируемая сущность (PK `(user_id, key)`). Дефолтные 4 слота создаются клиентом локально с `updated_at = 0`, поэтому любая версия с сервера выигрывает LWW у «семени» |
| `weight_entries` | id, user_id, measured_at, kg | |
| `photo_jobs` | id, user_id, entry_id, kind (dish/label), status (queued/processing/done/failed), attempts, run_after, locked_by, locked_at, result (jsonb), model, error, consent_dataset | |
| `dataset_samples` | id, user_id, photo_key, prediction (jsonb), confirmed (jsonb), created_at | Только при opt-in |
| `sync_ops` | idempotency_key (PK), user_id, received_at, result | Журнал применённых операций |

Ограничения — в схеме, а не только в коде: `CHECK (grams > 0)`, `grams <= 5000` для записи дневника и `<= 2000` для бытовой меры (мл и г считаются 1:1), `date GLOB 'YYYY-MM-DD'`, `updated_at >= created_at`, непустые имена, `CHECK (kg BETWEEN 20 AND 400)`, внешние ключи с индексами, уникальность `(user_id, date)` для `diary_days`.

## 6. Офлайн-first синхронизация

```mermaid
sequenceDiagram
    autonumber
    participant App as Клиент
    participant Out as Outbox (SQLDelight)
    participant API as Backend /v1/sync
    participant DB as PostgreSQL

    App->>Out: Локальная запись + op {idempotency_key, entity, id, payload, updated_at}
    Note over App,Out: Работает без сети
    App->>API: POST /v1/sync/push [ops...]
    API->>DB: Для каждой op: уже есть в sync_ops? → вернуть прошлый результат
    API->>DB: Иначе применить LWW по updated_at, записать server_seq, сохранить в sync_ops
    API-->>App: [{key, status: applied|stale|rejected}]
    App->>Out: Удалить подтверждённые ops
    App->>API: GET /v1/sync/pull?cursor=N
    API-->>App: изменения с server_seq > N (включая tombstones), next_cursor
    App->>App: Применить, если server.updated_at > local.updated_at
```

Правила:

- **Идентификаторы** — UUIDv7, генерирует клиент; создание записи не требует сервера.
- **Outbox** — каждая локальная мутация пишется в ту же транзакцию, что и данные, вместе с `idempotency_key`.
- **Идемпотентность** — повтор того же `idempotency_key` возвращает сохранённый результат и ничего не меняет.
- **Конфликты** — last-write-wins на уровне записи по `updated_at` клиента; на сервере дополнительно хранится `server_seq`. Для дневника этого достаточно: конфликт — это один и тот же пользователь на двух устройствах.
- **Удаления** — tombstone (`deleted_at`), физическая очистка tombstones старше 90 дней.
- **Pull** — по курсору `server_seq`, страницами; первичная загрузка нового устройства — тот же механизм с `cursor = 0`.
- **Часы клиента** — если `updated_at` клиента больше `server_now + 5 мин`, сервер **не отвергает** операцию, а подрезает значение до `server_now` и логирует это.
- **Монотонность `updated_at`** — при любой мутации существующей строки клиент ставит `updated_at = max(now, previous.updated_at + 1)`; значения одной строки строго возрастают, даже если часы устройства откатились.
- **Ничья в LWW** — при равных `updated_at` побеждает операция с большим `(updated_at, op_id)` (op_id — UUIDv7 из outbox), порядок детерминирован на всех устройствах.
- **Tombstone «липкий»** — upsert к id, у которого есть tombstone, сервер отвечает `stale`; pull никогда не очищает локальный `deleted_at`; клиент так же не «оживляет» tombstone в своих путях записи (исключение — `favorites`: это множество по `food_id`, повторное добавление в избранное допустимо, LWW).
- **Каталог** — сервер игнорирует присланные клиентом `source`, `status`, `created_by` продуктов: они выставляются сервером (пользовательский продукт — `user`/`pending`). Клиент редактирует на месте только продукты с `source = user` **и** `created_by` = текущий владелец локальных данных (`created_by` хранится только локально и на сервер не уходит; продукты, созданные до первого входа, получают его при первом входе); правка любого другого продукта (OFF/админ/чужой) создаёт пользовательскую копию с новым id. Правка одобренного пользовательского продукта возвращает его в `pending` (повторная модерация).
- **Владелец локальных данных** — id пользователя хранится в `app_meta`; при входе под другим пользователем локальные данные и outbox стираются (схема остаётся), синк обязан отказаться от push, если владелец не совпадает.
- **Pull — сервер авторитетен** — для сущности без ожидающей локальной op клиент применяет строку сервера безусловно (включая серверный `updated_at`); сравнение `updated_at` выполняется только если по сущности есть ожидающая локальная op. Ответ push возвращает сохранённый `updated_at` (после подрезки часов), и клиент перезаписывает им свою строку. Строки, нарушающие локальные CHECK, при pull пропускаются и логируются.
- **Схема сервера зеркалит CHECK клиента** — лимиты граммов (запись дневника ≤ 5000, бытовая мера ≤ 2000, ингредиент ≤ 5000), формат `date`, непустые имена, `updated_at >= created_at`.
- **Приёмы пищи на свежей установке** — до первого полного pull клиент не разрешает править слоты (иначе локальное «семя» с `updated_at = 0` конфликтовало бы с серверными слотами); проверка реализуется в слайсе 4.4.
- **Курсор и сброс** — курсор pull лежит в локальной таблице `sync_state` и стирается вместе с данными при входе под другим пользователем; в той же транзакции заново создаются 4 слота по умолчанию.
- **Tombstone** — `deleted_at` и `updated_at` при удалении всегда равны.
- **Outbox** — помимо `op_id`, `entity`, `entity_id`, `op_type`, `payload` хранит `attempts`, `last_error`, `status` (`pending`/`dead`) для учёта доставки; `dead` не отправляются повторно автоматически.
- Синк запускает WorkManager: периодически, при появлении сети и сразу после локальных изменений (с debounce).

## 7. API (набросок, `/v1`)

| Метод и путь | Назначение |
|---|---|
| `POST /v1/auth/register` | инвайт-код + email + пароль |
| `GET /v1/me` | текущий пользователь |
| `POST /v1/auth/login` / `POST /v1/auth/refresh` / `POST /v1/auth/logout` | сессии |
| `GET/PUT /v1/me/profile` | профиль и настройки |
| `POST /v1/sync/push`, `GET /v1/sync/pull` | синхронизация дневника, веса, рецептов, целей |
| `GET /v1/foods/by-gtin/{gtin}` | поиск по штрихкоду (каталог → OFF) |
| `GET /v1/foods/search?q=` | полнотекстовый поиск, пагинация по курсору |
| `POST /v1/foods` | добавить продукт (status = pending) |
| `POST /v1/photos` | загрузить фото блюда/этикетки → 202 + job_id |
| `GET /v1/photos/{job_id}` | статус и результат |
| `GET /v1/me/export?format=json|csv` | экспорт данных |
| `DELETE /v1/me` | удаление аккаунта |
| `/v1/admin/invites`, `/v1/admin/foods/pending`, `/v1/admin/users`, `/v1/admin/worker-status` | админка (role = admin) |
| `GET /health`, `GET /ready` | liveness / readiness |

Ошибки — единый формат (RFC 9457 Problem Details). Списки — только с пагинацией и лимитом.

## 8. Безопасность

- Пароли — Argon2id (`argon2-cffi`), параметры проверяются на целевом железе.
- Access-токен JWT, TTL 15 мин; refresh-токен непрозрачный, хранится хэшем, ротация при каждом использовании, повторное использование старого токена отзывает всё семейство (кроме окна 30 с сразу после ротации — защита от двойного refresh на плохой сети); подробности — `docs/api/auth.md`.
- Авторизация на каждом запросе: все запросы к пользовательским данным фильтруются по `user_id` из токена (защита от IDOR); админские маршруты — проверка роли.
- Rate limiting: логин/регистрация, загрузка фото (в т.ч. квота фото в день на пользователя).
- Загрузка фото: проверка типа и размера, перекодирование на сервере, удаление EXIF (геолокация) — и на клиенте, и на сервере.
- Фото без opt-in удаляются после обработки; удаление аккаунта каскадно удаляет данные и файлы.
- Секреты — только через переменные окружения / docker secrets, не в репозитории.
- Наружу открыт только `cloudflared`; PostgreSQL, воркер и VLM не публикуются.
- Удаление аккаунта (`DELETE /v1/me`, ещё не реализовано): `refresh_tokens` и `invites` связаны с `users` через `ON DELETE CASCADE`. Чтобы не получить взаимную блокировку с конкурирующим refresh (он берёт advisory-lock семейства, затем блокирует строку токена), порядок такой: сначала `SELECT ... FROM refresh_tokens WHERE user_id = :id ORDER BY id FOR UPDATE`, затем `DELETE FROM users`; при ошибке `40P01` (deadlock) — повторить транзакцию.

## 9. Развёртывание

- Docker Compose на домашнем сервере: `backend`, `postgres`, `ml-worker`, `vlm` (профиль с GPU), `cloudflared`, `backup`, опционально `minio`.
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

- Ночной `pg_dump` (custom format) в отдельный volume, ротация 14 дней.
- Еженедельная автоматическая проверка восстановления в одноразовый контейнер Postgres + контрольные запросы.
- Фото датасета (opt-in) бэкапятся отдельно.

## 12. CI/CD (GitHub Actions)

| Пайплайн | Шаги |
|---|---|
| backend | ruff (lint + format check) → mypy → pytest с сервисом PostgreSQL → проверка миграций Alembic (upgrade/downgrade) |
| ml-worker | ruff → mypy → pytest (VLM замокан на уровне HTTP-контракта) |
| android | ktlint + detekt → unit-тесты shared и androidApp → `assembleRelease` |
| release | по тегу `v*`: сборка подписанного APK (ключ — в секретах GitHub) → GitHub Releases |

Ветки: `main` защищена, работа в feature-ветках, слияние через PR после зелёного CI.

## 13. Решения, требующие проверки

- Модель VLM и квантизация — после получения характеристик сервера (бенчмарк).
- ML Kit bundled без GMS — проверить на реальном устройстве.
- Лимиты и условия Open Food Facts API — проверить перед реализацией.
- Формат DataMatrix «Честного знака» на разных категориях товаров — собрать образцы.
