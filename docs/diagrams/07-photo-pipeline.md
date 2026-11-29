# 07. Фото блюда → компоненты → КБЖУ (планируется, срез 4.7)

Схемы по ADR-0003 (своя VLM), ADR-0005 (очередь в PostgreSQL) и ADR-0007 (модель называет компоненты и граммы, калории считаются по каталогу). В коде сейчас есть только каркас ML-воркера: клиент OpenAI-совместимого VLM-сервера, промпт `dish_v1`, разбор и валидация JSON-ответа, подготовка изображения и бенчмарк. Эндпоинтов `/v1/photos`, таблицы `photo_jobs` и забора задач пока нет.

## Последовательность (планируется)

```mermaid
sequenceDiagram
    autonumber
    actor U as Пользователь
    participant App as Клиент
    participant API as Backend
    participant DB as PostgreSQL
    participant FS as Хранилище фото
    participant W as ML-воркер
    participant M as VLM (своя)

    U->>App: Фото тарелки
    App->>App: Сжать до 1280 px, JPEG, удалить EXIF
    App->>App: Черновик записи со статусом recognizing (работает офлайн)
    App->>API: POST /v1/photos (Idempotency-Key, entry_id) при синке
    API->>API: Проверка типа и размера, перекодирование, удаление EXIF, квота в день
    API->>FS: Сохранить фото
    API->>DB: INSERT photo_jobs (queued) и NOTIFY
    API-->>App: 202 job_id
    W->>DB: UPDATE ... WHERE id = (SELECT ... FOR UPDATE SKIP LOCKED) RETURNING
    W->>FS: Прочитать фото
    W->>M: chat/completions: изображение + JSON-схема
    M-->>W: dish, components с name, grams, confidence
    W->>W: Валидация по схеме, при ошибке одна повторная попытка
    W->>DB: Сопоставить компоненты с foods (tsvector + pg_trgm), КБЖУ из каталога
    W->>DB: result, status done
    W->>FS: Удалить фото, если нет opt-in
    App->>API: GET /v1/photos/job_id (WorkManager)
    API-->>App: компоненты, граммы, найденные продукты
    App->>U: Уведомление, экран «Проверка фото»
    U->>App: Правка граммов и состава, подтверждение
    App->>App: Запись становится confirmed, попадает в итоги дня
    App->>API: sync push: diary_entry confirmed и пара «предсказание → подтверждение» (при opt-in)
```

## Состояния задачи `photo_jobs` (планируется)

```mermaid
stateDiagram-v2
    state "queued" as Queued
    state "processing" as Processing
    state "done" as Done
    state "failed" as Failed

    [*] --> Queued: POST /v1/photos
    Queued --> Processing: воркер забрал (SKIP LOCKED), attempts + 1
    Processing --> Done: результат сохранён
    Processing --> Queued: блокировка протухла (воркер упал), повтор после run_after
    Processing --> Queued: ошибка, attempts меньше max_attempts
    Processing --> Failed: attempts = max_attempts, причина в error
    Failed --> Queued: пользователь нажал «повторить»
    Done --> [*]
```

- Воркер просыпается по `LISTEN/NOTIFY`, опрос — запасной вариант. Если GPU-машина выключена, задачи просто ждут в очереди.
- Та же очередь обслуживает задачу `kind = label`: фото этикетки → таблица пищевой ценности → предзаполненная форма продукта.
- Модель и квантизация выбираются бенчмарком ([benchmark-plan.md](../ml/benchmark-plan.md)); смена модели — изменение `VLM_BASE_URL` / `VLM_MODEL` и повторный прогон бенчмарка.

## Где возникает каждое число

```mermaid
flowchart LR
    Photo["Фото"] --> VLM["VLM: компоненты<br/>и граммы"]
    VLM --> Match["Сопоставление<br/>с каталогом foods"]
    Match --> Per100["КБЖУ на 100 г<br/>из каталога"]
    VLM --> Grams["граммы"]
    Per100 --> Calc["граммы × КБЖУ / 100"]
    Grams --> Calc
    Calc --> Draft["Черновик:<br/>видно, откуда каждое число"]
    Draft --> User["Пользователь правит<br/>граммы и состав"]
    User --> Confirmed["confirmed:<br/>участвует в итогах дня"]
```

Модель калорий не выдаёт: ошибка распадается на две измеримые части — распознавание компонентов и оценку граммов.
