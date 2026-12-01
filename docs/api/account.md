# API: экспорт данных и удаление аккаунта

Эти маршруты работают только с данными самого пользователя (из токена); идентификатор владельца клиент не передаёт. Контекст и решения — [ADR-0011](../adr/0011-background-jobs-and-backups.md).

| Метод и путь | Назначение | Успех | Ошибки |
|---|---|---|---|
| `GET /v1/me/export?format=json` | все данные пользователя одним JSON | `200`, `Content-Disposition: attachment; filename="vyta-export-YYYYMMDD.json"` | `401`, `422`, `429 rate_limited` |
| `GET /v1/me/export?format=csv&dataset=diary` | дневник в CSV | `200`, файл `vyta-export-YYYYMMDD-diary.csv` | то же |
| `GET /v1/me/export?format=csv&dataset=water` | вода в CSV | `200`, `…-water.csv` | то же |
| `GET /v1/me/export?format=csv&dataset=weight` | вес в CSV | `200`, `…-weight.csv` | то же |
| `POST /v1/me/delete` `{password}` | удалить аккаунт и все данные | `204` | `401`, `403 invalid_password`, `409 last_admin`, `422`, `429`, `503 temporarily_unavailable` |

Ответ экспорта всегда с `Cache-Control: no-store`. Поток ограничен: простой транзакции (медленный клиент) не дольше `EXPORT_IDLE_TX_TIMEOUT_MS` (60 с), общая длительность — `EXPORT_MAX_DURATION_S` (600 с); превысивший лимит поток обрывается без маркера `"complete": true`, клиент должен считать файл неполным и повторить. Лимит — `EXPORT_RATE_LIMIT` запросов за `EXPORT_RATE_WINDOW_S` (5 в час) на пользователя; проверяется до начала потока.

## JSON

Ответ формируется потоком из одного снимка БД (`REPEATABLE READ READ ONLY`, `statement_timeout = EXPORT_STATEMENT_TIMEOUT_MS`), пачками по 500 строк.

```json
{
  "format": "vyta-export",
  "version": 1,
  "exported_at": "2026-11-29T12:00:00+00:00",
  "user": { "id": "…", "email": "…", "role": "user", "created_at": "…", "photo_dataset_consent": false, "photo_dataset_consent_at": null },
  "foods": [], "food_units": [], "favorites": [], "recipes": [], "recipe_items": [],
  "diary_entries": [], "diary_days": [], "water_entries": [], "meal_slots": [],
  "profile": [], "goal_plans": [], "weight_entries": [],
  "photo_jobs": [], "dataset_samples": [],
  "invites_created": [ { "id": "…", "note": "…", "created_at": "…", "expires_at": "…", "status": "active|used|revoked|expired" } ],
  "end": { "row_counts": { "foods": 0, "…": 0 }, "complete": true }
}
```

- Поля `photo_dataset_consent` / `photo_dataset_consent_at` в `user` и секции `photo_jobs`, `dataset_samples` появятся **со срезом 4.7** (см. пункт «Фото» ниже); до него их в ответе нет.
- Строки секций — в той же форме, что `pull` (`data`), только живые (без tombstones). `diary_entries` содержат `nutrients_snapshot`.
- `profile` — массив из нуля или одного элемента (как и все секции — список, форма `pull`); `goal_plans` — упорядочены по `valid_from`; `weight_entries` — по `date`, живые (без tombstones). CSV-набор `weight` — отдельный (см. ниже).
- `foods` и `food_units` — только созданные пользователем. Каталожные продукты, на которые ссылаются записи, не включены (общие данные).
- `invites_created` — без кодов (хранятся только хэши, наружу не отдаются).
- Объект `end` пишется последним: **документ без `"end": {"complete": true}` оборван** и не должен считаться полным. `row_counts` равны длинам массивов.
- Не входят: `refresh_tokens`, `email_codes`, `sync_ops`, `user_sync_state`, хэш пароля. Перечень исключений закреплён тестом: добавляя таблицу со ссылкой на `users`, её нужно либо экспортировать, либо внести в список с причиной (`services/export/sections.py`).
- **Фото (со срезом 4.7, [ADR-0016](../adr/0016-photo-pipeline.md) D5):** в `user` добавляются `photo_dataset_consent` и `photo_dataset_consent_at`; новые секции `photo_jobs` (`id`, `kind`, `status`, `date`, `meal_slot`, `created_at`, `finished_at`, `confirmed_at`, `error_code`, `result`, `model`, `prompt_version`) и `dataset_samples` (`id`, `job_id`, `prediction`, `confirmed`, `created_at`). Изображения не экспортируются (они на телефоне, на сервере по умолчанию удаляются). Служебные поля не входят: `storage_key`, `photo_key`, `lease_token`, `lease_expires_at`, `image_sha256`, `bytes`, `locked_by`, `attempts`, `run_after`, `consent_dataset`. Обе таблицы — в `EXPORTED_TABLES`. `worker_heartbeats` не ссылается на пользователя и в экспорт не входит.

## CSV

- UTF-8 с BOM, разделитель `;`, CRLF, кавычки по RFC 4180; десятичный разделитель — точка.
- Ячейки с текстом, начинающимся с `=`, `+`, `-`, `@`, табуляции или `\r`, получают префикс `'` (защита от формул в Excel/Sheets).
- `diary`: `date;meal_slot;meal_name;item_name;grams;kcal;protein_g;fat_g;carbs_g;fiber_g;sugar_g;salt_g;status`.
  - `item_name` — название собственного продукта, рецепта или каталожного продукта, **видимого пользователю** (правило `visible_to`); иначе пусто.
  - Нутриенты берутся из `nutrients_snapshot` записи (значения на порцию, как их видел пользователь), отсутствующие — пусто.
  - Округление «половина вверх»: `grams` и макро — 1 знак, `kcal` — целое, `salt_g` — 2 знака (соль в порции мала).
- `water`: `date;ml;created_at` (`created_at` — ISO 8601, UTC).
- `weight`: `date;weight_kg` — живые взвешивания по возрастанию даты, вес с 1 знаком (половина вверх).

## Удаление аккаунта

`POST /v1/me/delete` с телом `{"password": "…"}` (лишние поля — `422`).

1. Лимит: `ACCOUNT_DELETE_RATE_LIMIT` за `ACCOUNT_DELETE_RATE_WINDOW_S` (5 за 15 мин) на пользователя и на IP.
2. Пароль проверяется Argon2 **без удержания блокировок**; неверный — `403 invalid_password` (не `401`: сессия валидна, клиент не должен разлогиниваться), ничего не удалено.
3. Одна транзакция (порядок блокировок: токены → `user_sync_state` → `users`; ожидание ограничено `SYNC_LOCK_TIMEOUT_MS`, при таймауте `503` + `Retry-After`, ничего не удалено; при взаимоблокировке до двух повторов):
   - последний активный администратор не может удалить себя: `409 last_admin`;
   - собственные продукты не в статусе `approved` удаляются вместе с мерами;
   - **одобренные продукты анонимизируются** (`created_by` и `owner_id` мер = `NULL`) и остаются в каталоге: на них ссылаются записи других пользователей;
   - ключи файлов ставятся в очередь `pending_file_deletions` в той же транзакции: со срезом 4.7 участник фото отдаёт ключи из `photo_jobs.storage_key` и `dataset_samples.photo_key`; блокировка `user_sync_state` берётся до опроса участников, поэтому файл параллельной загрузки или подтверждения не теряется (они берут ту же блокировку);
   - удаляется строка `users`; всё остальное — каскадом (токены, коды, инвайты, записи дневника, избранное, рецепты, вода, приёмы пищи, профиль и история норм, счётчик и журнал синка; со срезом 4.7 — задачи фото `photo_jobs` и образцы датасета `dataset_samples`);
   - непосредственно перед `COMMIT` строка `{event, user_id, at}` добавляется в журнал удалений (fsync).
4. После коммита файлы удаляются «по возможности»; не удалённые добирает задача `file_deletions_drain`.
5. В логе — только `account_deleted` и `user_id`.

Параллельный push того же пользователя либо завершается раньше, либо ждёт блокировки и после удаления получает `401 token_invalid` (не 500); осиротевших строк нет (все таблицы ссылаются на `users` с `ON DELETE CASCADE`). Повторное (двойное нажатие) удаление после успешного первого также отвечает `204`. Коды регистрации на email аккаунта (`email_codes` без `user_id`) удаляются явно. Сбой удаления файлов после коммита не меняет ответ (`204`); оставшееся добирает `file_deletions_drain`. После удаления тот же email можно зарегистрировать заново по новому инвайту.

Копии в бэкапах живут до `BACKUP_RETENTION_DAYS` (14) суток; после восстановления из бэкапа аккаунты из журнала удаляются повторно.
