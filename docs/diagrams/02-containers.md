# 02. Контейнеры и развёртывание

Всё серверное — один проект Docker Compose (`infra/docker-compose.yml`, имя `vyta`). Сейчас в нём `postgres`, `backend` и (только профиль `dev`) `mailpit`. Остальные описаны в архитектуре (§9) и помечены в compose как TODO — на схемах они пунктирные.

## Домашний сервер

```mermaid
flowchart TB
    Client["Приложение VYTA"]
    Edge["Cloudflare Edge<br/>api.vyta.pillpal.xyz (через env)"]

    subgraph Compose["Docker Compose: проект vyta"]
        CFD["cloudflared<br/>исходящий туннель<br/>(планируется)"]
        BE["backend<br/>FastAPI, uvicorn :8000<br/>порт 127.0.0.1:8000"]
        PG[("postgres:17<br/>volume pgdata<br/>порт не публикуется")]
        MW["ml-worker<br/>(планируется, 4.7)"]
        VLM["vlm<br/>vLLM / llama.cpp / Ollama<br/>профиль GPU (планируется)"]
        BK["backup<br/>ночной pg_dump<br/>(планируется, 4.9)"]
        FS[("Хранилище фото<br/>volume или MinIO<br/>(планируется)")]
        MP["mailpit<br/>ловушка писем, профиль dev<br/>127.0.0.1:8025"]
    end
    SMTP["SMTP-провайдер<br/>коды из письма, TLS (prod)"]

    Client -- "HTTPS /v1" --> Edge
    Edge --> CFD
    CFD -- "http://backend:8000" --> BE
    BE -- "asyncpg, DATABASE_URL" --> PG
    BE -.-> FS
    MW -. "FOR UPDATE SKIP LOCKED" .-> PG
    MW -.-> FS
    MW -. "OpenAI-совместимый API" .-> VLM
    BK -.-> PG
    BE -- "SMTP + TLS (prod)" --> SMTP
    BE -. "SMTP без TLS (только ENV=dev)" .-> MP

    classDef planned stroke-dasharray: 5 5
    classDef devonly stroke-dasharray: 2 4
    class CFD,MW,VLM,BK,FS planned
    class MP devonly
```

- `backend` стартует только после `postgres` в состоянии healthy (`pg_isready`).
- Порт backend привязан к `127.0.0.1`: с других машин сети он недоступен, публичный вход — только через `cloudflared`. Поэтому `TRUST_PROXY_HEADERS=true` (доверие `CF-Connecting-IP` для rate limit) допустим только в такой схеме.
- `mailpit` существует только в профиле `dev` и слушает loopback; в prod `backend` шлёт письма во внешний SMTP-провайдер по TLS, сертификат проверяется.
- Секреты (`POSTGRES_PASSWORD`, `JWT_SECRET`, `EMAIL_CODE_PEPPER`, `SMTP_PASSWORD`) приходят из `infra/.env`, который не коммитится; без них compose не стартует.

## Ноутбук разработчика и сервер

```mermaid
flowchart LR
    subgraph Laptop["Ноутбук разработчика (Windows 11, RTX 4060 8 GB)"]
        Gradle["Gradle: сборка APK<br/>эмулятор / телефон по USB"]
        DevCompose["docker compose<br/>+ docker-compose.dev.yml"]
        DevPG[("postgres<br/>127.0.0.1:5432")]
        DevBE["backend<br/>127.0.0.1:8000"]
        DevVLM["локальная VLM<br/>для бенчмарка"]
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
| VLM | локально, для бенчмарка (`VLM_BASE_URL`, `VLM_MODEL`) | выбирается бенчмарком под железо (планируется) |
| Домен | не нужен | поддомен `pillpal.xyz`, задаётся env (ADR-0006) |
