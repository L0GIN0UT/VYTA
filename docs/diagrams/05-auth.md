# 05. Авторизация и инвайты (срез 4.1)

Контракт — [docs/api/auth.md](../api/auth.md). Access — JWT HS256 на 15 минут, не хранится на сервере. Refresh — непрозрачная строка на 30 дней, на сервере только SHA-256 хэш, `family_id` и `replaced_by`. Ошибки — `application/problem+json` с полем `code`.

## Регистрация по инвайту

```mermaid
sequenceDiagram
    autonumber
    actor U as Пользователь
    participant App as Клиент
    participant API as Backend
    participant DB as PostgreSQL

    U->>App: Код XXXX-XXXX-XXXX, email, пароль
    App->>App: Нормализация кода и email, проверка длины пароля 10–128
    App->>API: POST /v1/auth/register
    API->>API: Rate limit 5 в час на IP
    alt превышен лимит
        API-->>App: 429 rate_limited, Retry-After
    end
    alt пароль короче 10 или длиннее 128
        API-->>App: 422 weak_password
    else код неверного формата или слишком длинный
        API-->>App: 400 invite_invalid (без работы Argon2)
    end
    API->>API: Argon2id хэш пароля до блокировки (не более ARGON2_MAX_CONCURRENCY параллельно)
    API->>DB: BEGIN, SELECT invite по SHA-256 кода FOR UPDATE
    alt инвайт не найден, истёк, использован или отозван
        API-->>App: 400 invite_invalid (без уточнения причины)
    else инвайт действителен, но email занят
        API-->>App: 409 email_taken (проверяется только после инвайта)
    else всё в порядке
        API->>DB: INSERT users, UPDATE invites SET used_by, used_at
        API->>DB: INSERT refresh_tokens (новое семейство)
        API->>DB: COMMIT
        API-->>App: 201 Session (access, refresh, user)
        App->>App: onLogin, затем сохранить сессию зашифрованной (Tink + Keystore)
    end
```

Два одновременных запроса с одним кодом сериализуются блокировкой строки инвайта: второй получит `invite_invalid`.

## Вход

```mermaid
sequenceDiagram
    autonumber
    actor U as Пользователь
    participant App as Клиент
    participant API as Backend
    participant DB as PostgreSQL

    U->>App: Email и пароль
    App->>API: POST /v1/auth/login
    API->>API: Лимит 30 за 15 мин на IP, затем 10 за 15 мин на IP + email
    alt превышен лимит
        API-->>App: 429 rate_limited, Retry-After
        App->>U: Экран «много попыток» с таймером
    end
    API->>DB: SELECT user по email (citext)
    API->>API: Проверка Argon2id (и для несуществующего email — одинаковое время)
    alt неверный email или пароль
        API-->>App: 401 invalid_credentials
    else пользователь отключён
        API-->>App: 403 account_disabled (только после верного пароля)
    else успех
        API->>DB: INSERT refresh_tokens (новое семейство)
        API-->>App: 200 Session
        App->>App: SyncLock.exclusive, LocalDataGuard.onLogin, затем сохранить сессию и запросить синк
    end
```

## Ротация refresh-токена

```mermaid
sequenceDiagram
    autonumber
    participant App as Клиент
    participant SM as SessionManager
    participant API as Backend
    participant DB as PostgreSQL

    App->>API: Запрос с Bearer access
    API-->>App: 401 (access истёк)
    App->>SM: refreshAfterUnauthorized
    Note over SM: Single-flight: параллельные запросы ждут один refresh
    SM->>API: POST /v1/auth/refresh
    API->>DB: pg_advisory_xact_lock по family_id
    API->>DB: SELECT token по SHA-256 FOR UPDATE
    alt токен неизвестен, истёк или отозван выходом
        API-->>SM: 401 token_invalid
    else уже заменён, прошло меньше REFRESH_REUSE_GRACE_S (30 с)
        API-->>SM: 401 token_invalid, семейство живо
    else уже заменён, окно прошло
        API->>DB: Отозвать всё семейство
        API-->>SM: 401 refresh_reused
    else пользователь отключён
        API->>DB: Отозвать семейство
        API-->>SM: 401 token_invalid
    else токен действителен
        API->>DB: revoked_at = now, replaced_by = новый, INSERT новый токен
        API-->>SM: 200 Session (новая пара)
        SM->>SM: Сохранить новую пару
        SM-->>App: Новый access, повтор исходного запроса один раз
    end
    opt refresh_reused или token_invalid
        SM->>SM: Удалить локальную сессию
        SM-->>App: SignedOut, экран входа
    end
```

## Выход

```mermaid
sequenceDiagram
    autonumber
    actor U as Пользователь
    participant App as Клиент
    participant API as Backend
    participant DB as PostgreSQL

    U->>App: Выйти
    App->>API: POST /v1/auth/logout с refresh_token
    API->>DB: advisory-lock семейства, отозвать всё семейство
    API-->>App: 204 (и для неизвестного токена — тоже 204)
    App->>App: Удалить сессию, состояние SignedOut
    Note over App: Локальный дневник не стирается: он стирается только при входе другого пользователя
```

## Жизненный цикл refresh-токена

Одна строка `refresh_tokens`. Семейство — цепочка ротаций от одного входа.

```mermaid
stateDiagram-v2
    [*] --> Active: register или login или ротация
    Active --> Rotated: refresh (revoked_at и replaced_by)
    Active --> Revoked: logout, отзыв семейства, пользователь отключён
    Active --> Expired: прошло 30 дней
    Rotated --> Rotated: повтор в льготном окне 30 с, ответ token_invalid
    Rotated --> Revoked: повтор после окна, отзыв семейства, ответ refresh_reused
    Revoked --> [*]
    Expired --> [*]
```

```mermaid
stateDiagram-v2
    state "Семейство активно" as FamilyActive
    state "Семейство отозвано" as FamilyRevoked
    [*] --> FamilyActive: вход или регистрация
    FamilyActive --> FamilyActive: ротация (один живой токен)
    FamilyActive --> FamilyRevoked: logout
    FamilyActive --> FamilyRevoked: повторное использование заменённого токена
    FamilyActive --> FamilyRevoked: refresh отключённого пользователя
    FamilyRevoked --> [*]
```

Операции refresh и logout одного семейства выполняются строго по очереди (advisory-lock), поэтому одновременная ротация не может «проскочить» мимо отзыва.
