# Бэкапы и восстановление

Решения и причины — [ADR-0011](../adr/0011-background-jobs-and-backups.md). Все команды выполняются на сервере из каталога `infra/`.

## Что настроено

- Сервис `backup` (не root, uid 999) раз в сутки делает `pg_dump` (custom, `-Z6`) из одного снимка БД, читает архив целиком, считает SHA-256 и публикует набор файлов `vyta-<UTC-метка>.{dump,sha256,meta,ledger.jsonl}` в томе `backups` (права `700`/`600`). Набор существует, только если есть `.sha256`. В `.meta` — версия схемы и число строк основных таблиц из того же снимка.
- Раз в 7 дней он же проверяет восстановление в одноразовом кластере (RAM-диск): контрольная сумма, `pg_restore`, версия схемы, **совпадение числа строк с `.meta`**, `server_state`, инвариант синка.
- Хранение 14 суток, но три последних набора не удаляются никогда.
- Статус — `status.json` в отдельном томе `backup-status` (`backup`, `restore_verify`, `oldest_set_at`); `maintenance` монтирует только его и переносит в `job_runs`. Администратор видит всё в `GET /v1/admin/maintenance`.
- Пароль роли `vyta_backup` — `BACKUP_DB_PASSWORD` в `infra/.env` (в репозиторий не попадает), в контейнеры попадает как docker-секрет (файл `/run/secrets/backup_db_password`).
- Тома: `pgdata`, `ledger` (журнал удалений, общий для `backend`, `maintenance` и `backup` только на чтение), `backups`, `backup-status`.

## Первая настройка и существующая БД

Роль `vyta_backup` создаётся при **первой** инициализации тома `pgdata`. Если БД уже существует:

```bash
docker compose exec -e BACKUP_DB_PASSWORD="$BACKUP_DB_PASSWORD" postgres \
  bash /docker-entrypoint-initdb.d/10-backup-role.sh
docker compose up -d backup maintenance
```

Скрипт идемпотентен (повторный запуск меняет только пароль). Добавьте `BACKUP_DB_PASSWORD` в `infra/.env` (длинный случайный пароль, не совпадающий с `POSTGRES_PASSWORD`).

## Проверка, что всё работает

```bash
docker compose logs --tail 20 backup
docker compose exec backup cat /status/status.json
docker compose exec backup ls -l /backups
```

Тревога: `"status":"error"` в `backup` или `restore_verify`, либо `last_success_at` старше суток (бэкап) / 8 суток (проверка). Ошибка в `error` — имя этапа (`dump`, `verify_archive`, `checksum`, `check_row_counts`, `check_sync_invariant`, …), без данных.

Ручной запуск:

```bash
docker compose exec backup bash /opt/backup/backup.sh
docker compose exec backup bash /opt/backup/restore-verify.sh            # самый новый набор
docker compose exec backup bash /opt/backup/restore-verify.sh /backups/vyta-….dump
```

## Восстановление

Когда: потеря или порча БД, откат после неудачной миграции. Допустимые потери — всё, что записано после выбранного бэкапа. Рабочая БД **не уничтожается**: восстановление идёт в свежую базу, обмен именами выполняется последним шагом, старая база остаётся для отката.

1. Выберите набор: `docker compose exec backup ls -1 /backups/vyta-*.dump`. По возможности сначала проверьте его: `restore-verify.sh <dump>`.
2. Запустите скрипт (путь — строго `/backups/vyta-<YYYYMMDDTHHMMSSZ>.dump`):

   ```bash
   backup/restore.sh /backups/vyta-20261129T020000Z.dump --yes
   ```

   | Шаг | Действие | Зачем |
   |---|---|---|
   | 1 | проверка SHA-256 | не восстанавливаться из порченого файла |
   | 2 | `docker compose stop backend maintenance backup` | никто не пишет в БД и не снимает бэкап во время восстановления |
   | 3 | `CREATE DATABASE <db>_restore` и `pg_restore --exit-on-error` в неё | рабочая БД не затронута |
   | 4 | `alembic upgrade head` на копии | копия может быть на более старой схеме |
   | 5 | `python -m app.cli bump-sync-epoch` на копии | курсоры клиентов перестают действовать (`409 cursor_reset`, `epoch_changed`); эпоха строго больше любой выданной раньше |
   | 6 | `python -m app.cli reapply-deletions --ledger …` на копии | удалённые после бэкапа аккаунты не воскресают (берётся **живой** журнал с тома `ledger`, не копия из бэкапа) |
   | 7 | `python -m app.cli revoke-all-sessions` на копии | токены в копии могли быть отозваны уже после неё; все входят заново |
   | 8 | завершение чужих соединений, `RENAME`: `<db>` → `<db>_pre_restore_<метка>`, `<db>_restore` → `<db>`; `docker compose up -d backend maintenance backup` | обмен одной транзакцией, запуск |

3. Проверьте: `curl -fsS http://127.0.0.1:8000/ready` → `{"status":"ready"}`; зайдите в приложение (потребуется повторный вход), убедитесь, что дневник на месте.
4. Когда убедитесь, что всё в порядке, **в течение 24 часов** удалите старую базу: `docker compose exec postgres psql -U vyta -d postgres -c 'DROP DATABASE "<db>_pre_restore_<метка>"'`. В ней данные в том числе аккаунтов, удалённых пользователями после бэкапа, — это нарушение их запроса на удаление, если она останется. Оставшиеся базы перечисляет `GET /v1/admin/maintenance` (`pre_restore_databases`).

### Если скрипт остановился

Скрипт печатает `FAILED at step N`.

| Где | Состояние | Что делать |
|---|---|---|
| шаги 1–7 | рабочая БД **не изменена**; `backend`, `maintenance`, `backup` остановлены; возможна недособранная `<db>_restore` | устранить причину и запустить скрипт снова (он пересоздаёт `<db>_restore`); либо отказаться: `docker compose up -d backend maintenance backup` |
| шаг 8, до обмена | то же | то же |
| шаг 8, после обмена | новая БД уже на месте; сервисы могут быть не запущены | `docker compose up -d backend maintenance backup` |

### Откат восстановления

```bash
backup/rollback-restore.sh vyta_pre_restore_<метка> --yes
```

Скрипт останавливает сервисы, меняет базы местами (неудачная копия остаётся как `<db>_failed_<метка>`) и **заново выполняет** `bump-sync-epoch`, `reapply-deletions` и `revoke-all-sessions`: старая база не знает ни о смене эпохи, ни об удалениях и отзывах, сделанных после восстановления (клиенты, успевшие синхронизироваться с неудачной копией, перезагрузятся с нуля). Затем запускает сервисы. Неудачную копию удалите, когда она больше не нужна.

### Если восстановление удалило последнего администратора

Повтор журнала удалений (шаг 6) может удалить аккаунт администратора, который был удалён уже после бэкапа; если он был единственным, в логе будет `reapply_removes_last_admin`. Создайте администратора заново:

```bash
docker compose run --rm --no-deps --entrypoint python backend -m app.cli create-admin --email you@example.com
```

## После восстановления: что увидят пользователи

- Повторный вход.
- Данные, записанные после бэкапа и не успевшие уйти на другое устройство, пропадут с сервера. Клиент, у которого они есть локально, должен отправить их заново (задача клиента: при `epoch_changed` поставить живые локальные строки в outbox; описано в [api/sync.md](../api/sync.md)). Пока клиент этого не делает, такие строки остаются только на устройстве.

## Учебное восстановление

Раз в квартал (и после изменений схемы) полезно пройти шаги 1–8 на копии (`docker compose -p vyta-drill …`), а не на рабочем проекте. CI выполняет `restore.sh` на каждый PR, затрагивающий `infra/` (включая откат «более новой» схемы), а `restore-verify.sh` подтверждает целостность копии, но не заменяет знакомства с процедурой.

## Приватность

Удалённый аккаунт остаётся в бэкапах до 14 суток. После восстановления из такого бэкапа шаг 6 удаляет его снова. Журнал удалений содержит только `user_id` и время; строки старше самого старого бэкапа на диске (и 16 суток) удаляются задачей `deletion_ledger_prune`.
