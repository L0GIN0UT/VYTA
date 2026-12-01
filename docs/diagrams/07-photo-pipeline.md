# 07. Фото блюда → компоненты → КБЖУ (планируется, срез 4.7)

Схемы по ADR-0003 (своя VLM), ADR-0005 (очередь в PostgreSQL), ADR-0007 (модель называет компоненты и граммы, калории считаются по каталогу), [ADR-0016](../adr/0016-photo-pipeline.md) (воркер через внутренний API, хранение, согласие) и [ADR-0017](../adr/0017-photo-drafts-client.md) (черновики на клиенте). Контракт — [api/photos.md](../api/photos.md). В коде сейчас есть только каркас ML-воркера: клиент OpenAI-совместимого VLM-сервера, промпт `dish_v1`, разбор и валидация JSON-ответа, подготовка изображения и бенчмарк. Эндпоинтов `/v1/photos`, таблицы `photo_jobs` и забора задач пока нет.

## Последовательность (планируется)

```mermaid
sequenceDiagram
    autonumber
    actor U as Пользователь
    participant App as Клиент
    participant API as Backend :8000
    participant INT as worker-api :8001
    participant DB as PostgreSQL
    participant FS as Том photos
    participant W as ML-воркер
    participant M as VLM (своя)

    U->>App: Фото тарелки (CameraX или Photo Picker)
    App->>App: Сжать до 1280 px, JPEG без EXIF, файл во внутреннем хранилище
    App->>App: Черновик в photo_drafts (pending_upload, account_id), работает офлайн
    App->>API: PUT /v1/photos/{job_id} (multipart), когда есть сеть
    API->>API: 4 МиБ, сигнатура, 40 Мп, один кадр, предпроверка квоты
    API->>FS: Новый JPEG до 1280 px без метаданных во временный файл
    API->>DB: lock_sync_state, повтор проверки id и квоты 60 за 24 ч
    API->>DB: INSERT photo_jobs (queued, копия согласия) и NOTIFY
    API->>FS: Переименовать во photos/user_id/job_id.jpg, затем COMMIT
    API-->>App: 202 job
    W->>INT: POST claim (долгий опрос до 20 с, Bearer)
    INT->>DB: Жатва исчерпанных, затем UPDATE ... FOR UPDATE SKIP LOCKED
    INT-->>W: job_id, lease_token
    W->>INT: GET jobs/{id}/image
    INT->>FS: Прочитать фото
    W->>W: Уменьшить до 1024 px
    W->>M: chat/completions: изображение и JSON-схема
    M-->>W: dish, components с name, grams, confidence
    W->>W: Валидация по схеме, при ошибке один повторный запрос
    W->>INT: POST jobs/{id}/result
    INT->>DB: Проверка аренды и схемы, сопоставление с foods, done
    INT->>DB: Без согласия фото в pending_file_deletions (та же транзакция)
    App->>API: GET /v1/photos?ids= (на экране ~3 с, в фоне WorkManager)
    API-->>App: компоненты, граммы, найденные продукты с per100
    App->>U: Локальное уведомление, экран «Проверка фото»
    U->>App: Правка граммов и состава, подтверждение
    App->>App: ready → confirming и N записей confirmed (одна транзакция), outbox
    App->>API: POST /v1/photos/{job_id}/confirmation
    API->>DB: lock_sync_state, confirmed_at, образец только при согласии в задаче и сейчас
    App->>App: Удалить локальный файл
```

## Состояния задачи `photo_jobs` (планируется)

```mermaid
stateDiagram-v2
    state "queued" as Queued
    state "processing" as Processing
    state "done" as Done
    state "failed" as Failed
    state "cancelled" as Cancelled
    state "expired" as Expired

    [*] --> Queued: PUT /v1/photos/job_id
    Queued --> Processing: claim (SKIP LOCKED), attempts + 1
    Processing --> Done: результат прошёл схему и сопоставлен
    Processing --> Queued: VLM нездоров, пауза, попытка не расходуется
    Processing --> Queued: ошибка модели, попытки остались
    Processing --> Processing: аренда истекла, попытки остались, забрана заново
    Processing --> Failed: попытки исчерпаны (в том числе жатва) или image_unreadable
    Queued --> Expired: старше 72 часов
    Processing --> Expired: старше 72 часов
    Queued --> Cancelled: DELETE
    Processing --> Cancelled: DELETE
    Done --> Cancelled: DELETE до подтверждения
    Done --> Done: confirmation, confirmed_at
    Done --> [*]: строка удаляется через 30 дней
    Failed --> [*]
    Cancelled --> [*]
    Expired --> [*]
```

- «Повторить» после `failed` или `expired` создаёт **новую** задачу с новым `job_id` из того же локального файла; старая не оживает.
- «Жатву» (`processing` с истёкшей арендой и исчерпанными попытками → `failed`) выполняет и `claim`, и задача обслуживания `photo_jobs_expire`.
- Воркер просыпается по долгому опросу `claim`: `worker-api` слушает `LISTEN/NOTIFY`. Если GPU-машина выключена, задачи ждут в очереди до 72 часов.
- Та же очередь обслуживает задачу `kind = label`: фото этикетки → таблица пищевой ценности → предзаполненная форма продукта (приватный продукт). Фото этикеток не хранятся.
- Модель и квантизация выбираются бенчмарком в бюджете 8 ГБ VRAM ([benchmark-plan.md](../ml/benchmark-plan.md)); смена модели — изменение `VLM_BASE_URL` / `VLM_MODEL` и повторный прогон бенчмарка.

## Черновик на клиенте (`photo_drafts`, планируется)

```mermaid
stateDiagram-v2
    state "pending_upload: «Отправим, когда появится сеть»" as Pending
    state "queued: «В очереди»" as QueuedD
    state "processing: «Распознаётся…»" as ProcessingD
    state "ready: «Готово к проверке»" as Ready
    state "failed: «Не получилось — записать вручную?»" as FailedD
    state "expired: «Не записано — записать вручную?»" as ExpiredD
    state "cancelling" as Cancelling
    state "confirming" as Confirming
    state "done" as DoneD

    [*] --> Pending: снимок
    Pending --> Pending: 401 или 5xx, 408, 429, ждать входа или паузу
    Pending --> QueuedD: PUT 202 или 200
    Pending --> FailedD: прочие 4xx
    QueuedD --> ProcessingD: опрос
    ProcessingD --> Ready: опрос, done
    QueuedD --> FailedD: опрос, failed
    ProcessingD --> FailedD: опрос, failed
    QueuedD --> ExpiredD: опрос, expired
    ProcessingD --> ExpiredD: опрос, expired
    QueuedD --> Pending: missing, файл есть, моложе 72 ч, новый job_id
    ProcessingD --> Pending: missing, файл есть, моложе 72 ч, новый job_id
    Ready --> ExpiredD: 7 дней без подтверждения, файл удалён
    Pending --> ExpiredD: 7 дней, файл удалён
    QueuedD --> ExpiredD: 7 дней, файл удалён
    ProcessingD --> ExpiredD: 7 дней, файл удалён
    FailedD --> [*]: «Повторить» = новый черновик или «Закрыть»
    ExpiredD --> [*]: «Записать вручную» или «Закрыть»
    Pending --> Cancelling: отмена
    QueuedD --> Cancelling: отмена
    ProcessingD --> Cancelling: отмена
    Ready --> Cancelling: отмена
    Cancelling --> [*]: DELETE 204 или 404, файл удалён
    Ready --> Confirming: подтвердить (UPDATE ... WHERE status = ready), записи confirmed
    Confirming --> DoneD: confirmation 204, 404 или 409
    DoneD --> [*]: файл удалён
```

- Черновик не синхронизируется и не входит в итоги дня; `confirming`, `cancelling` и `done` не рисуются. Локальный файл живёт не дольше 7 дней и в галерею не пишется ([ADR-0017](../adr/0017-photo-drafts-client.md)).
- `missing` у черновика старше 72 часов или без файла → `failed`. Работы загрузки и опроса сверяют `account_id` с текущим владельцем; при запуске приложения и в ежечасном синке незавершённые черновики снова ставятся в работу.

## Хранение фото на сервере

```mermaid
flowchart TD
    Up["Загрузка: временный файл →<br/>photos/user_id/job_id.jpg в транзакции INSERT"] --> Final{"Задача финальная?"}
    Final -- "failed, cancelled, expired" --> Del["pending_file_deletions<br/>и storage_key = NULL<br/>в той же транзакции"]
    Final -- "done" --> Consent{"Согласие в задаче?<br/>(label: всегда нет)"}
    Consent -- "нет" --> Del
    Consent -- "да" --> Wait["Ждёт подтверждения"]
    Wait -- "отзыв согласия" --> Del
    Wait -- "7 дней без подтверждения" --> Del
    Wait -- "confirmation" --> Now{"Согласие у пользователя<br/>сейчас? (под блокировкой)"}
    Now -- "нет" --> Del
    Now -- "да" --> DS["копия в tmp, в транзакции INSERT<br/>dataset_samples переименование в<br/>dataset/user_id/job_id.jpg, старый ключ на удаление"]
    DS -- "отзыв согласия<br/>или удаление аккаунта" --> Del
    Del --> Drain["file_deletions_drain<br/>удаляет файл"]
    Orphan["photo_orphan_sweep сам удаляет:<br/>файлы без строки с mtime старше 24 ч,<br/>tmp старше 1 ч"]
```

Том `photos` в бэкапы не входит. После восстановления БД: повтор отзывов согласия из журнала, удаление образцов без файла, `queued`/`processing` без файла → `failed`, полная проверка сирот ([ADR-0016](../adr/0016-photo-pipeline.md) D5).

## Где возникает каждое число

```mermaid
flowchart LR
    Photo["Фото"] --> VLM["VLM: компоненты<br/>и граммы"]
    VLM --> Match["Сопоставление<br/>с каталогом foods<br/>(backend)"]
    Match --> Per100["КБЖУ на 100 г<br/>из каталога"]
    VLM --> Grams["граммы"]
    Per100 --> Calc["граммы × КБЖУ / 100"]
    Grams --> Calc
    Calc --> Draft["Черновик:<br/>видно, откуда каждое число"]
    Draft --> User["Пользователь правит<br/>граммы и состав"]
    User --> Confirmed["confirmed:<br/>участвует в итогах дня"]
```

Модель калорий не выдаёт: ошибка распадается на две измеримые части — распознавание компонентов и оценку граммов. Составные русские блюда (борщ, плов, оливье) добавляются в каталог отдельным PR — от них зависит, найдётся ли продукт.
