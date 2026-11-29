# 02. Контейнеры и развёртывание

Всё серверное — один проект Docker Compose (`infra/docker-compose.yml`, имя `vyta`). Сейчас в нём два сервиса: `postgres` и `backend`. Остальные описаны в архитектуре (§9) и помечены в compose как TODO — на схемах они пунктирные.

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
    end

    Client -- "HTTPS /v1" --> Edge
    Edge --> CFD
    CFD -- "http://backend:8000" --> BE
    BE -- "asyncpg, DATABASE_URL" --> PG
    BE -.-> FS
    MW -. "FOR UPDATE SKIP LOCKED" .-> PG
    MW -.-> FS
    MW -. "OpenAI-совместимый API" .-> VLM
    BK -.-> PG

    classDef planned stroke-dasharray: 5 5
    class CFD,MW,VLM,BK,FS planned
```

- `backend` стартует только после `postgres` в состоянии healthy (`pg_isready`).
- Порт backend привязан к `127.0.0.1`: с других машин сети он недоступен, публичный вход — только через `cloudflared`. Поэтому `TRUST_PROXY_HEADERS=true` (доверие `CF-Connecting-IP` для rate limit) допустим только в такой схеме.
- Секреты (`POSTGRES_PASSWORD`, `JWT_SECRET`) приходят из `infra/.env`, который не коммитится; без них compose не стартует.

## Ноутбук разработчика и сервер

```mermaid
flowchart LR
    subgraph Laptop["Ноутбук разработчика (Windows 11, RTX 4060 8 GB)"]
        Gradle["Gradle: сборка APK<br/>эмулятор / телефон по USB"]
        DevCompose["docker compose<br/>+ docker-compose.dev.yml"]
        DevPG[("postgres<br/>127.0.0.1:5432")]
        DevBE["backend<br/>127.0.0.1:8000"]
        DevVLM["локальная VLM<br/>для бенчмарка"]
        DevCompose --> DevPG
        DevCompose --> DevBE
    end

    subgraph Server["Домашний сервер (железо уточняется)"]
        ProdCompose["docker compose<br/>без dev-override"]
        ProdBE["backend<br/>127.0.0.1:8000"]
        ProdPG[("postgres<br/>только внутри сети")]
        Tunnel["cloudflared<br/>(планируется)"]
        ProdCompose --> ProdBE
        ProdCompose --> ProdPG
        ProdCompose -.-> Tunnel
    end

    Gradle -- "debug: API_BASE_URL на ноутбук" --> DevBE
    Gradle -. "release: API_BASE_URL на туннель" .-> Tunnel
    DevBE --> DevPG
    ProdBE --> ProdPG

    classDef planned stroke-dasharray: 5 5
    class Tunnel planned
```

| | Ноутбук | Сервер |
|---|---|---|
| Compose | `docker-compose.yml` + `docker-compose.dev.yml` | `docker-compose.yml` |
| PostgreSQL | опубликован на `127.0.0.1:5432` (для тестов и миграций с хоста) | не опубликован |
| Backend | `127.0.0.1:8000` | `127.0.0.1:8000`, наружу — через туннель |
| VLM | локально, для бенчмарка (`VLM_BASE_URL`, `VLM_MODEL`) | выбирается бенчмарком под железо (планируется) |
| Домен | не нужен | поддомен `pillpal.xyz`, задаётся env (ADR-0006) |
