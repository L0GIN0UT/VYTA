# 13. Админка: модерация и блокировка пользователя

Контракт — [api/admin.md](../api/admin.md). Схемы описывают срез 4.8 (без статуса воркера и сброса пароля).

## Решение модератора по продукту

Если продукт изменился с момента просмотра (в том числе автор отозвал заявку), решение отклоняется и ничего не пишет. Повторное решение с тем же статусом — не операция. В очереди только предложенные автором продукты (`share_requested = true`); приватные (`private`) администратору не видны: запрос с `status=private` — `422`, чтение и решения по ним — `404` ([ADR-0013](../adr/0013-private-user-foods.md)).

```mermaid
sequenceDiagram
    actor M as Модератор
    participant API as Backend
    participant DB as PostgreSQL
    actor A as Автор продукта

    M->>API: POST /v1/admin/foods/{id}/approve {expected_updated_at, expected_status}
    API->>DB: актор всё ещё активный админ (FOR SHARE), блокировка user_sync_state автора, затем строки продукта
    alt актор заблокирован или разжалован
        API-->>M: 403 forbidden
    else updated_at или владелец изменились
        API-->>M: 409 moderation_conflict (ничего не записано)
    else продукт приватный (автор не предлагал его)
        API-->>M: 404 food_not_found
    else статус уже approved
        API-->>M: 200 AdminFood (без записи, без нового server_seq)
    else статус не равен expected_status (решил другой модератор)
        API-->>M: 409 moderation_conflict
    else значения неправдоподобны
        API-->>M: 422 moderation_invalid
    else
        API->>DB: status = approved, новый server_seq автора (updated_at не меняется)
        API-->>M: 200 AdminFood
        A->>API: GET /v1/sync/pull
        API-->>A: food со статусом approved
    end
```

## Блокировка пользователя

```mermaid
sequenceDiagram
    actor Adm as Администратор
    participant API as Backend
    participant DB as PostgreSQL
    actor U as Пользователь

    Adm->>API: POST /v1/admin/users/{id}/disable
    alt id совпадает с администратором
        API-->>Adm: 409 cannot_modify_self
    else
        API->>DB: refresh_tokens пользователя FOR UPDATE
        alt цель — администратор
            API->>DB: цель, актор и активные админы одним запросом по id
        else обычный пользователь
            API->>DB: строка цели, затем строка актора
        end
        opt актор уже не активный админ
            API-->>Adm: 403 forbidden
        end
        API->>DB: status = disabled, session_version + 1, отзыв refresh-токенов
        API-->>Adm: 200 AdminUserDetail
        U->>API: любой запрос со старым access-токеном
        API-->>U: 401 token_invalid
        U->>API: POST /v1/auth/login
        API-->>U: 403 account_disabled
    end
```

## Запасной код сброса пароля

```mermaid
sequenceDiagram
    actor Adm as Администратор
    participant API as Backend
    participant DB as PostgreSQL
    actor U as Пользователь

    Adm->>API: POST /v1/admin/users/{id}/password-reset
    API->>API: Лимит админки и отдельный лимит на выдачу кодов
    API->>DB: refresh_tokens, затем строка цели (lock_user_for_credential_change)
    alt цель — другой администратор
        API-->>Adm: 403 forbidden
    else цель отключена
        API-->>Adm: 409 user_disabled
    else
        API->>DB: отозвать прежний код, INSERT email_codes (HMAC, created_by = админ, TTL 24 ч)
        API-->>Adm: 201 code, expires_at (больше код не показывается)
        Adm->>U: передаёт код по надёжному каналу
        U->>API: POST /v1/auth/password/verify, затем /reset
        API-->>U: токен сброса, затем 204 (все сессии отозваны)
    end
```
