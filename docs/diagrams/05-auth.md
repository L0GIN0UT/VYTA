# 05. Авторизация, коды из письма и инвайты (срезы 4.1, auth-email)

Контракт — [docs/api/auth.md](../api/auth.md). Access — JWT HS256 на 15 минут, не хранится на сервере. Refresh — непрозрачная строка на 30 дней, на сервере только SHA-256 хэш, `family_id` и `replaced_by`. Ошибки — `application/problem+json` с полем `code`.

## Регистрация по инвайту и коду из письма

```mermaid
sequenceDiagram
    autonumber
    actor U as Пользователь
    participant App as Клиент
    participant API as Backend
    participant DB as PostgreSQL
    participant Mail as SMTP

    U->>App: Код XXXX-XXXX-XXXX и email
    App->>API: POST /v1/auth/register/start
    API->>API: Лимит на IP (429 только по IP), тихий лимит на адрес
    API->>DB: Проверить инвайт (без блокировки)
    alt инвайт недействителен
        API-->>App: 400 invite_invalid
    else адрес уже зарегистрирован
        API-->>App: 202 {}
        API--)Mail: письмо «У вас уже есть аккаунт» (после ответа, без кода)
    else новый адрес
        API->>DB: Отозвать прежний код, INSERT email_codes (HMAC, invite_id)
        API-->>App: 202 {} (и при паузе или лимите на адрес: письмо просто не уходит)
        API--)Mail: письмо с кодом (после ответа)
    end
    U->>App: 6 цифр из письма
    App->>API: POST /v1/auth/register/verify
    API->>DB: Блокировка активного кода FOR UPDATE, attempts + 1 (при ошибке и failed_attempts + 1), COMMIT до ответа
    alt код неверный, просрочен, исчерпан или адрес заблокирован
        API-->>App: 400 code_invalid (одна ошибка на всё)
    else верный
        API->>DB: Инвайт FOR UPDATE: ещё действителен? Погасить код, INSERT email_tokens
        API-->>App: 200 registration_token (10 минут)
    end
    U->>App: Пароль
    App->>API: POST /v1/auth/register/complete
    API->>API: Длина пароля 10–128 (иначе 422, токен цел), Argon2id до блокировок
    API->>DB: BEGIN, погасить токен (UPDATE WHERE consumed_at IS NULL)
    API->>DB: Инвайт FOR UPDATE, INSERT users, used_by и used_at, INSERT refresh_tokens, COMMIT
    alt токен использован, просрочен или инвайт погас
        API-->>App: 400 registration_token_invalid
    else
        API-->>App: 201 Session
    end
```

Инвайт тратится только при создании аккаунта. Два токена по одному инвайту: победит завершивший первым, второй получит `registration_token_invalid`.

## Забытый пароль

```mermaid
sequenceDiagram
    autonumber
    actor U as Пользователь
    participant App as Клиент
    participant API as Backend
    participant DB as PostgreSQL
    participant Mail as SMTP

    U->>App: Email
    App->>API: POST /v1/auth/password/forgot
    API->>DB: Есть активный пользователь? Блокировки: токены, затем users
    API-->>App: 202 {} (одинаково для любого адреса и при паузе)
    opt пользователь есть и код выпущен
        API--)Mail: письмо с кодом (после ответа)
    end
    U->>App: Код из письма
    App->>API: POST /v1/auth/password/verify
    API->>DB: attempts + 1 (COMMIT), сравнение HMAC, погасить код, INSERT email_tokens
    API-->>App: 200 reset_token или 400 code_invalid
    U->>App: Новый пароль
    App->>API: POST /v1/auth/password/reset
    API->>API: Argon2id вне блокировок
    API->>DB: lock_user_for_credential_change, погасить токен, новый хэш
    API->>DB: revoke_all_sessions (session_version + 1), погасить прочие коды и токены, COMMIT
    API-->>App: 204
    App->>U: Экран входа (все устройства вышли)
```

## Смена пароля в профиле

```mermaid
sequenceDiagram
    autonumber
    actor U as Пользователь
    participant App as Клиент
    participant API as Backend
    participant DB as PostgreSQL
    participant Mail as SMTP

    U->>App: Текущий пароль
    App->>API: POST /v1/me/password/start
    API->>API: Лимит на пользователя и IP до Argon2, проверка текущего пароля
    alt пароль неверный
        API-->>App: 403 invalid_password (сессия остаётся)
    else верный
        API->>DB: Выпустить код password_change для адреса аккаунта
        API-->>App: 202 {} (пауза: 429 code_cooldown)
        API--)Mail: письмо с кодом
    end
    Note over U,App: «Не помню текущий пароль»: POST /v1/me/password/forgot-start, затем complete-forgot
    U->>App: Код и новый пароль
    App->>API: POST /v1/me/password/complete
    API->>DB: Проверка кода (attempts + 1, при ошибке failed_attempts + 1, COMMIT до ответа об ошибке), Argon2id, блокировки, смена хэша
    API->>DB: revoke_all_sessions, INSERT refresh_tokens для этого устройства, COMMIT
    API-->>App: 200 Session (остальные устройства вышли)
```

## Запасной путь: код от админа

```mermaid
sequenceDiagram
    autonumber
    actor A as Админ
    actor U as Пользователь
    participant API as Backend
    participant DB as PostgreSQL

    U->>A: Почта не работает, прошу помочь
    A->>API: POST /v1/admin/users/{id}/password-reset
    API->>API: Лимит на админа, проверка роли на сервере
    API->>DB: Код password_reset с created_by (HMAC, TTL PASSWORD_RESET_TTL_H)
    API-->>A: 201 code, expires_at (показывается один раз)
    A->>U: Передаёт код по надёжному каналу
    U->>API: POST /v1/auth/password/verify, затем /reset
    API-->>U: reset_token, затем 204
```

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
        SM-->>App: SignedOut, экран входа (данные и очередь остаются: стирает только явный выход)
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
    App->>App: Поставить метку «стирание не закончено», затем удалить сессию, состояние SignedOut
    App->>App: Стереть дневник и прочие синхронизируемые данные, очередь отправки (работает и без сети)
    Note over App: Профиль и планы стираются вместе с остальным (они синхронизируются), при повторном входе возвращаются первичной загрузкой, при неотправленных изменениях приложение предупреждает заранее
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
