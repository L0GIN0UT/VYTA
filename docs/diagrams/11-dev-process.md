# 11. Процесс разработки

## Фазы проекта

```mermaid
flowchart LR
    P0["Фаза 0<br/>спецификация"] --> P1["Фаза 1<br/>инструменты"]
    P1 --> P2["Фаза 2<br/>каркас монорепо + CI"]
    P2 --> P3["Фаза 3<br/>дизайн: 3 направления,<br/>выбор, макеты, токены"]
    P3 --> P4["Фаза 4<br/>вертикальные срезы MVP<br/>4.1 … 4.10"]
    P4 --> MVP{"MVP: две недели<br/>ежедневного использования<br/>без потери данных"}
    MVP --> V11["v1.1<br/>Health Connect"]
    V11 --> V2["v2<br/>ассистент на своей LLM"]
    V2 --> V3["v3<br/>iOS"]
```

Каждая фаза закрывается только по своим критериям выхода ([roadmap.md](../roadmap.md)). Текущие статусы — [12-roadmap.md](12-roadmap.md).

## Конвейер одного среза

Один срез роадмапа — одна ветка и один PR: домен → API → клиент → тесты.

```mermaid
flowchart TD
    Plan["План среза<br/>задачи, критерии приёмки,<br/>затронутые файлы"] --> Approve{"план утверждён?"}
    Approve -- "нет" --> Plan
    Approve -- "да" --> Branch["Ветка feat/slug от свежего main"]
    Branch --> Tests["Сначала тесты: RED<br/>домен, API, синк, разбор"]
    Tests --> Impl["Реализация: GREEN, затем рефакторинг"]
    Impl --> Verify["Локальная проверка:<br/>ruff, mypy, pytest на PostgreSQL,<br/>ktlint, detekt, тесты shared, assembleRelease"]
    Verify -- "красное" --> Impl
    Verify -- "зелёное" --> Review["Ревью: код, безопасность, данные и синхронизация,<br/>нутрициология, соответствие спецификации"]
    Review -- "замечания" --> Impl
    Review -- "принято" --> PR["PR: Summary, Changes, How tested,<br/>Notes/risks, ссылка на пункт роадмапа"]
    PR --> CI{"CI: backend, android, ml-worker"}
    CI -- "красное" --> Impl
    CI -- "зелёное" --> Merge["Владелец проверяет и сливает:<br/>squash merge в main"]
    Merge --> Docs["Документация и схемы<br/>обновлены в том же PR"]
```

- Каждое исправление ошибки начинается с регрессионного теста. Тесты backend ходят в настоящий PostgreSQL, у каждого эндпоинта есть тест «чужая запись → 404».
- Ревью — только проверка и вердикт; исправления вносятся в реализацию, затем ревью повторяется.
- Коммиты — Conventional Commits на английском, каждый собирается и проходит тесты.

## CI (GitHub Actions)

Запускается на каждый `pull_request` и на `push` в `main`; новый запуск для той же ветки отменяет предыдущий.

```mermaid
flowchart LR
    Trigger(["pull_request<br/>или push в main"]) --> BE
    Trigger --> AN
    Trigger --> MW

    subgraph BE["backend"]
        B1["uv sync --locked"] --> B2["ruff check<br/>ruff format --check"]
        B2 --> B3["mypy app"]
        B3 --> B4["pytest с сервисом postgres:17"]
        B4 --> B5["docker build"]
    end

    subgraph AN["android"]
        A1["JDK 17, Android SDK"] --> A2["ktlintCheck, detekt"]
        A2 --> A3[":shared:allTests<br/>:androidApp:testDebugUnitTest"]
        A3 --> A4[":androidApp:assembleRelease"]
    end

    subgraph MW["ml-worker"]
        M1["uv sync --locked"] --> M2["ruff check<br/>ruff format --check"]
        M2 --> M3["mypy worker bench"]
        M3 --> M4["pytest, VLM замокан<br/>на уровне HTTP"]
    end
```

## Защита `main` и слияние

```mermaid
flowchart TD
    Feature["Ветка feat/, fix/, docs/, chore/, ci/"] -- "git push -u origin" --> Open["Открыт PR в main"]
    Open --> Checks{"обязательные проверки зелёные:<br/>backend, android, ml-worker<br/>и ветка актуальна относительно main"}
    Checks -- "нет" --> Fix["Исправить в ветке"]
    Fix --> Checks
    Checks -- "да" --> Threads{"все обсуждения закрыты?"}
    Threads -- "нет" --> Fix
    Threads -- "да" --> Squash["Squash merge владельцем<br/>линейная история"]
    Squash --> Main["main"]
    Main -.- Rules["Запрещено: прямой push, force push,<br/>удаление ветки; правила действуют и для админов"]
```

## Релиз (планируется, 4.10)

```mermaid
flowchart LR
    Tag["Тег v* на main"] --> Build["CI release:<br/>сборка APK"]
    Build --> Sign["Подпись ключом<br/>из секретов GitHub"]
    Sign --> GHR["GitHub Releases<br/>APK + заметки"]
    GHR --> Update["Приложение проверяет<br/>обновления"]
    Tag --> Deploy["Деплой сервера:<br/>docker compose pull и up"]
    Deploy --> Migr["alembic upgrade head<br/>при старте контейнера backend"]
    Migr --> Tunnel["Доступ через<br/>Cloudflare Tunnel"]

    classDef planned stroke-dasharray: 5 5
    class Tag,Build,Sign,GHR,Update,Deploy,Tunnel planned
```

Сплошная рамка — уже есть: `docker-entrypoint.sh` backend применяет миграции перед запуском uvicorn. Ключ подписи хранится только в секретах GitHub; в APK нет ключей API. После слияния ветка PR удаляется автоматически.
