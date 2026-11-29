# API: админка (срез 4.8)

Контракт между backend и клиентом админки. Тела — JSON, ошибки — `application/problem+json` (RFC 9457) с полем `code`, как в [auth.md](auth.md). Все маршруты `/v1/admin/*` требуют `Authorization: Bearer` и роль `admin`: без токена — `401`, с токеном обычного пользователя — `403 forbidden`. Роль берётся из строки в БД, а не из JWT, поэтому разжалованный админ теряет доступ на следующем запросе. Это проверяет мета-тест `tests/test_admin_authz.py`: он обходит все маршруты `/v1/admin/*` по схеме OpenAPI.

Инвайты (`/v1/admin/invites`) описаны в [auth.md](auth.md). Статус воркера (`/v1/admin/worker`) появится вместе со срезом 4.7, сброс пароля администратором — со срезом почтовых кодов; здесь их нет.

## Модерация каталога

Основа — [ADR-0010](../adr/0010-catalog-open-food-facts.md). Очередь — продукты в статусе `pending`: карантин OFF (значения не прошли проверки) и пользовательские продукты на модерации.

| Метод и путь | Назначение | Успех | Ошибки |
|---|---|---|---|
| `GET /v1/admin/foods?status=&source=&limit=&cursor=` | очередь; `status` по умолчанию `pending`, `source` — `off`/`user`/`admin`, `limit` 1..100 (50) | `200 { items, next_cursor }` | `422 validation_error`, `422 invalid_cursor` |
| `GET /v1/admin/foods/{id}` | один продукт | `200 AdminFood` | `404 food_not_found` (в том числе для неверного формата id) |
| `POST /v1/admin/foods/{id}/approve` | одобрить | `200 AdminFood` | `404`, `409 moderation_conflict`, `422 moderation_invalid` |
| `POST /v1/admin/foods/{id}/reject` | отклонить | `200 AdminFood` | `404`, `409 moderation_conflict` |
| `POST /v1/admin/foods/{id}/hide` | скрыть | `200 AdminFood` | `404`, `409 moderation_conflict` |
| `PATCH /v1/admin/foods/{id}` | исправить вручную, одобрить и защитить от обновления из OFF | `200 AdminFood` | `404`, `409 moderation_conflict`, `422 moderation_invalid` / `validation_error` |

Тело `approve`/`reject`/`hide`: `{ "expected_updated_at": 1764000000000 }`. Тело `PATCH`: `{ "expected_updated_at": …, "fixes": { "name"?, "brand"?, "kcal"?, "protein"?, "fat"?, "carbs"?, "fiber"?, "sugar"?, "salt"? } }`. Лишние поля — `422`; отсутствующее поле не меняется, `null` очищает `brand`, `fiber`, `sugar`, `salt` (для `name`, `kcal`, `protein`, `fat`, `carbs` — `422`).

### `AdminFood`

```json
{
  "id": "…", "name": "Йогурт", "brand": null, "gtin": "4601000000012",
  "per100": { "kcal": 120.0, "protein": 5.0, "fat": 7.0, "carbs": 9.6, "fiber": null, "sugar": 9.0, "salt": 0.1 },
  "source": "off", "status": "pending", "quality_flags": ["salt_from_sodium"],
  "created_at": 1764000000000, "updated_at": 1764000000000, "locked": false,
  "author": { "id": "…", "email": "alice@example.com" },
  "units": [{ "id": "…", "name": "порция", "grams": 125.0 }],
  "plausibility": null
}
```

- `author` — автор пользовательского продукта, `null` для OFF и админских. Это единственное место, где наружу уходит чужой email, и только администратору.
- `plausibility` — имя первого нарушенного правила правдоподобия (`kcal`, `protein`, …, `macros`, `sugar`) или `null`. Подсказка модератору: такой продукт `approve` не пройдёт.
- `locked` — продукт исправлен вручную и не перезаписывается обновлением из OFF.

### Правила решений

- **Оптимистичная блокировка.** `expected_updated_at` — `updated_at`, который модератор видел. Если продукт изменился (автор отредактировал, OFF обновил, другой модератор решил) или сменил владельца, сервер отвечает `409 moderation_conflict` и ничего не меняет: клиент перечитывает продукт и решает заново.
- **Повтор решения — не операция.** Если у продукта уже нужный статус (и `expected_updated_at` актуален), ответ `200` без записи: новый `server_seq` не выдаётся, `updated_at` не растёт.
- **Пользовательский продукт.** Решение выдаёт автору новый `server_seq`, и его следующий `pull` получает новый статус. `updated_at` (часы LWW автора) не трогается.
- **Каталожный продукт** (OFF/админ): `updated_at` растёт, чтобы клиентские кэши обновились.
- **Нельзя одобрить неправдоподобные значения** — `422 moderation_invalid`; сначала `PATCH`. `PATCH` пользовательского продукта запрещён (`422`): содержимое принадлежит автору.
- **`reject`/`hide` продукта OFF** превращают закэшированный по штрихкоду результат в «не найдено» на `CATALOG_NOT_FOUND_TTL_H`: `GET /v1/foods/by-gtin/…` отвечает `404`, обращения к OFF нет. Решения сильнее импорта: скрытый или отклонённый продукт не воскресает при обновлении.
- Каждое решение пишется в лог строкой `admin_action` (`admin_id`, `action`, `food_id`, `changed`) без содержимого продукта.

## Пользователи

| Метод и путь | Назначение | Успех | Ошибки |
|---|---|---|---|
| `GET /v1/admin/users?status=&q=&limit=&cursor=` | список, новые первыми; `status` — `active`/`disabled`; `q` — подстрока email без учёта регистра (до 64 символов; `%`, `_` — обычные символы) | `200 { items: [AdminUserItem], next_cursor }` | `422` |
| `GET /v1/admin/users/{id}` | детали | `200 AdminUserDetail` | `404 not_found` |
| `POST /v1/admin/users/{id}/disable` | заблокировать | `200 AdminUserDetail` | `404`, `409 cannot_modify_self`, `409 last_admin`, `503 temporarily_unavailable` |
| `POST /v1/admin/users/{id}/enable` | разблокировать | `200 AdminUserDetail` | `404`, `409 cannot_modify_self`, `503` |

`AdminUserItem`: `id`, `email`, `role`, `status`, `created_at`. `AdminUserDetail` добавляет `last_active_at` (начало последней сессии: вход или refresh; `null`, если не было) и `active_sessions` (неотозванные и неистёкшие refresh-токены). Статистики дневника нет намеренно: админка не читает чужие данные.

- **Блокировка** отзывает все refresh-токены и увеличивает `users.session_version`: access-токен перестаёт действовать на следующем запросе (`401`), refresh — `401`, вход — `403 account_disabled`. Повторная блокировка и разблокировка идемпотентны. Разблокировка старые сессии не воскрешает: нужен новый вход.
- **Защиты.** Своя учётная запись — `409 cannot_modify_self`. Последнего активного администратора заблокировать нельзя — `409 last_admin` (активные админы блокируются по `id` до проверки, поэтому два админа, блокирующие друг друга одновременно, не оставят систему без администратора).
- **Порядок блокировок** — [architecture.md](../architecture.md) §8: токены пользователя → его строка (`lock_user_for_credential_change`) → строки активных админов. При взаимной блокировке (`40P01`) транзакция повторяется до 2 раз, затем `503` с `Retry-After`.

## Пагинация

Курсоры непрозрачные (base64url), версионированные; битый или чужой курсор — `422 invalid_cursor`. Очередь продуктов упорядочена по `(created_at, id)` по возрастанию (старые заявки первыми), пользователи — по `id` по убыванию (UUIDv7: новые первыми); ключевая пагинация не даёт дублей и пропусков, пока записи решаются.
