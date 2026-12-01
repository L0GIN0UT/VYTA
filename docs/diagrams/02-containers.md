# 02. Контейнеры и развёртывание

Всё серверное — один проект Docker Compose (`infra/docker-compose.yml`, имя `vyta`). Сейчас в нём `postgres`, `backend`, `maintenance`, `backup` (с одноразовым `backup-init`) и (только профиль `dev`) `mailpit`. Остальные описаны в архитектуре (§9) и помечены в compose как TODO — на схемах они пунктирные.

## Домашний сервер

```mermaid
flowchart TB
    Client["Приложение VYTA"]
    Edge["Cloudflare Edge<br/>api.vyta.pillpal.xyz (через env)"]

    subgraph Compose["Docker Compose: проект vyta"]
        CFD["cloudflared<br/>исходящий туннель<br/>(планируется)"]
        BE["backend<br/>FastAPI, uvicorn :8000<br/>порт 127.0.0.1:8000"]
        BEI["worker-api :8001<br/>образ backend, API воркера<br/>порт не публикуется (планируется, 4.7)"]
        PG[("postgres:17<br/>volume pgdata<br/>порт не публикуется")]
        MW["ml-worker<br/>без портов, токен из docker secret<br/>(планируется, 4.7)"]
        VLM["vlm<br/>llama.cpp server, 8 ГБ VRAM<br/>профиль gpu (планируется)"]
        MT["maintenance<br/>python -m app.jobs run<br/>очистка, очередь файлов"]
        BK["backup<br/>pg_dump + проверка восстановления<br/>роль vyta_backup, только чтение"]
        BI["backup-init<br/>одноразово: chown томов"]
        LV[("volume ledger<br/>журнал удалений и отзывов согласия")]
        BV[("volume backups<br/>только backup, 0700")]
        SV[("volume backup-status<br/>status.json")]
        FS[("volume photos<br/>фото задач и датасета<br/>не в бэкапе (планируется)")]
        MP["mailpit<br/>ловушка писем, профиль dev<br/>127.0.0.1:8025"]
    end
    SMTP["SMTP-провайдер<br/>коды из письма, TLS (prod)"]

    Client -- "HTTPS /v1" --> Edge
    Edge --> CFD
    CFD -- "http://backend:8000" --> BE
    BE -- "asyncpg, DATABASE_URL" --> PG
    BE -.-> FS
    BEI -. "claim: FOR UPDATE SKIP LOCKED,<br/>LISTEN/NOTIFY" .-> PG
    BEI -.-> FS
    MW -. "HTTP :8001, Bearer" .-> BEI
    MW -. "OpenAI-совместимый API" .-> VLM
    MT -. "истечение 72 ч, неподтверждённые 7 дней,<br/>очистка 30 дней, сироты, удаление файлов" .-> FS
    MT -- "advisory lock на задачу, job_runs" --> PG
    BK -- "pg_dump" --> PG
    BI -. "одноразово: права томов" .-> BV
    BI -.-> SV
    BK --> BV
    BK -- "status.json" --> SV
    BK -- "копия журнала (ro)" --> LV
    BE -- "строка перед COMMIT<br/>(удаление аккаунта, отзыв согласия на фото)" --> LV
    MT --> LV
    MT -- "status.json (ro)" --> SV
    BE -- "SMTP + TLS (prod)" --> SMTP
    BE -. "SMTP без TLS (только ENV=dev)" .-> MP

    classDef planned stroke-dasharray: 5 5
    classDef devonly stroke-dasharray: 2 4
    class CFD,MW,VLM,FS,BEI planned
    class MP devonly
```

- `backend` стартует только после `postgres` в состоянии healthy (`pg_isready`).
- Порт backend привязан к `127.0.0.1`: с других машин сети он недоступен, публичный вход — только через `cloudflared`. Поэтому `TRUST_PROXY_HEADERS=true` (доверие `CF-Connecting-IP` для rate limit) допустим только в такой схеме.
- `mailpit` существует только в профиле `dev` и слушает loopback; в prod `backend` шлёт письма во внешний SMTP-провайдер по TLS, сертификат проверяется.
- `maintenance` — тот же образ, что `backend`, команда `python -m app.jobs run`; `backup` — образ `postgres:17.8`, не root, подключается ролью `vyta_backup` (только чтение), ничего не публикует; `maintenance` не получает `JWT_SECRET` и не видит дампов (только том `backup-status`). Подробности — [ADR-0011](../adr/0011-background-jobs-and-backups.md), порядок восстановления — [ops/backup-restore.md](../ops/backup-restore.md).
- Срез 4.7 (планируется, [ADR-0016](../adr/0016-photo-pipeline.md)): внутренний API воркера — отдельный сервис `worker-api` (образ backend, порт 8001), а не второй порт `backend`, чтобы `cloudflared` до него не дотягивался. `ml-worker` не имеет портов и не подключается к PostgreSQL и тому `photos` — только к `worker-api` с токеном из docker secret и к `vlm`. Том `photos` монтируется в `backend`, `worker-api` и `maintenance`; бэкап (`pg_dump`) его не копирует. Без GPU для разработки — профиль с заглушкой VLM.
- Сети (планируется, 4.7) — вместо одной общей:

| Сеть | Сервисы | Зачем |
|---|---|---|
| `edge` | `cloudflared`, `backend` | туннель видит только `backend:8000`; у `backend` есть выход наружу (OFF, SMTP) |
| `db` | `postgres`, `backend`, `worker-api`, `maintenance`, `backup` | доступ к БД только у тех, кому он нужен |
| `worker` | `worker-api`, `ml-worker` | API воркера на 8001 |
| `vlm` | `ml-worker`, `vlm` | `internal: true`: VLM разбирает изображения и не имеет ни выхода наружу, ни пути к БД |

  CI проверяет, что `cloudflared` и `vlm` не делят сеть ни с `postgres`, ни с `worker-api`, а ingress туннеля указывает только на `backend:8000`. Воркер на отдельной GPU-машине — будущее, отдельный ADR (VPN или mTLS).
- Секреты (`POSTGRES_PASSWORD`, `BACKUP_DB_PASSWORD`, `JWT_SECRET`, `EMAIL_CODE_PEPPER`, `SMTP_PASSWORD`) приходят из `infra/.env`, который не коммитится; без них compose не стартует.

## Ноутбук разработчика и сервер

```mermaid
flowchart LR
    subgraph Laptop["Ноутбук разработчика (Windows 11, RTX 4060 8 GB)"]
        Gradle["Gradle: сборка APK<br/>эмулятор / телефон по USB"]
        DevCompose["docker compose<br/>+ docker-compose.dev.yml"]
        DevPG[("postgres<br/>127.0.0.1:5432")]
        DevBE["backend<br/>127.0.0.1:8000"]
        DevVLM["локальная VLM, RTX 4060 8 ГБ<br/>GPU-хост до появления сервера"]
        DevMail["mailpit<br/>профиль dev, 127.0.0.1:8025"]
        DevCompose --> DevPG
        DevCompose --> DevBE
        DevCompose -.-> DevMail
    end

    subgraph Server["Домашний сервер (железо уточняется)"]
        ProdCompose["docker compose<br/>без dev-override"]
        ProdBE["backend<br/>127.0.0.1:8000"]
        ProdPG[("postgres<br/>только внутри сети")]
        Tunnel["cloudflared<br/>(планируется)"]
        ProdSMTP["SMTP-провайдер<br/>(внешний)"]
        ProdCompose --> ProdBE
        ProdCompose --> ProdPG
        ProdCompose -.-> Tunnel
    end

    Gradle -- "debug: API_BASE_URL на ноутбук" --> DevBE
    Gradle -. "release: API_BASE_URL на туннель" .-> Tunnel
    DevBE --> DevPG
    DevBE -. "SMTP, только dev" .-> DevMail
    ProdBE --> ProdPG
    ProdBE -- "SMTP + TLS" --> ProdSMTP

    classDef planned stroke-dasharray: 5 5
    classDef devonly stroke-dasharray: 2 4
    class Tunnel planned
    class DevMail devonly
```

| | Ноутбук | Сервер |
|---|---|---|
| Compose | `docker-compose.yml` + `docker-compose.dev.yml` | `docker-compose.yml` |
| PostgreSQL | опубликован на `127.0.0.1:5432` (для тестов и миграций с хоста) | не опубликован |
| Backend | `127.0.0.1:8000` | `127.0.0.1:8000`, наружу — через туннель |
| VLM | локально (`VLM_BASE_URL`, `VLM_MODEL`): бенчмарк и обработка очереди, пока нет сервера | вероятно RTX 3060 Ti 8 ГБ; тот же бюджет VRAM, модель подтверждается повторным бенчмарком (планируется) |
| Домен | не нужен | поддомен `pillpal.xyz`, задаётся env (ADR-0006) |
