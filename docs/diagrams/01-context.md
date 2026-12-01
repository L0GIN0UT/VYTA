# 01. Контекст системы

Кто пользуется VYTA и с чем система взаимодействует. Приложение работает офлайн; сервер нужен для синхронизации, общего каталога, распознавания фото и админки. Внешних LLM/vision API нет (ADR-0003): модель распознавания — своя, на домашнем сервере.

```mermaid
flowchart LR
    Owner["Владелец (admin)<br/>держит сервер, выдаёт инвайты"]
    Friend["Друг по инвайту<br/>Android, возможно без Google-сервисов"]

    subgraph Phone["Телефон пользователя"]
        App["Приложение VYTA<br/>Android, KMP<br/>локальная БД — источник истины"]
    end

    subgraph Home["Домашний сервер"]
        API["Backend API /v1<br/>FastAPI + PostgreSQL"]
        Worker["ML-воркер + своя VLM<br/>(планируется, 4.7)"]
    end

    CF["Cloudflare Tunnel<br/>поддомен pillpal.xyz<br/>(планируется)"]
    OFF["Open Food Facts<br/>(запрашивает сервер, 4.5b)"]
    SMTP["SMTP-провайдер<br/>(коды из письма; в dev — Mailpit)"]
    GH["GitHub Releases<br/>подписанный APK<br/>(планируется, 4.10)"]

    Owner -- "дневник, админка" --> App
    Friend -- "дневник" --> App
    App -- "HTTPS: auth, sync, фото" --> CF
    CF --> API
    API -- "очередь задач в PostgreSQL" --> Worker
    API -. "поиск по GTIN + кэш" .-> OFF
    API -. "письма с кодами" .-> SMTP
    Owner -. "скачивание APK" .-> GH
    Friend -. "скачивание APK" .-> GH

    classDef planned stroke-dasharray: 5 5
    class Worker,CF,GH planned
```

| Элемент | Статус в коде |
|---|---|
| Приложение: авторизация, цели (домен), дневник локально, разбор кодов | есть (4.1, 4.2a, 4.3, 4.4, 4.5a, 4.6) и дизайн-система в коде (тема, компоненты); экраны по утверждённым макетам — впереди |
| Backend: auth, инвайты, `/health`, `/ready`, каталог | есть: auth (4.1), синхронизация push/pull (4.4), каталог: поиск по GTIN, ids, поиск, Open Food Facts с очисткой и карантином (4.5b) |
| ML-воркер | каркас: клиент VLM, разбор ответа, бенчмарк; забор задач из очереди не реализован |
| Open Food Facts | есть на сервере (4.5b): анонимные запросы по коду, кэш и негативный кэш |
| Почта (SMTP) | есть на сервере (auth-email): коды регистрации, восстановления и смены пароля; в dev письма ловит Mailpit; провайдер для prod ещё выбирается |
| Cloudflare Tunnel, GitHub Releases | планируется |

## Границы доверия

```mermaid
flowchart TB
    subgraph Public["Публичная сеть"]
        Dev["Устройство пользователя"]
        Edge["Cloudflare Edge"]
    end
    subgraph Private["Частная сеть compose (наружу не публикуется)"]
        CFD["cloudflared<br/>(планируется)"]
        BE["backend"]
        PG[("PostgreSQL")]
        W["ml-worker + VLM<br/>(планируется)"]
    end
    Dev -- "TLS, Bearer JWT" --> Edge
    Edge -- "исходящий туннель" --> CFD
    CFD --> BE
    BE --> PG
    W --> PG

    classDef planned stroke-dasharray: 5 5
    class CFD,W planned
```

- В APK нет ключей и секретов; сессия хранится зашифрованной (Tink AEAD, ключ в Android Keystore).
- Наружу открыт только туннель; PostgreSQL, воркер и VLM видны лишь внутри compose.
- Фото не покидают свою инфраструктуру и удаляются после обработки, если нет opt-in.
