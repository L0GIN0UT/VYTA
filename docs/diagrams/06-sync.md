# 06. Синхронизация (срез 4.4)

Offline-first: каждая локальная мутация в той же транзакции пишется в outbox (ADR-0004). Синк — сначала `push` outbox, затем `pull` изменений по курсору. Контракт — [docs/api/sync.md](../api/sync.md), решения — [ADR-0008](../adr/0008-sync-sequence-and-tombstones.md): счётчик изменений на пользователя под блокировкой строки, delete-wins (кроме избранного), составные ключи, мягкие ссылки.

## Один запуск синка

```mermaid
sequenceDiagram
    autonumber
    participant WM as WorkManager
    participant Eng as SyncEngine
    participant Out as Outbox (SQLDelight)
    participant API as Backend /v1/sync
    participant DB as PostgreSQL

    WM->>Eng: sync() (vyta-sync-now после записей, vyta-sync-periodic раз в час)
    Eng->>Eng: SyncLock: один запуск, вход или выход отменяет идущий
    Eng->>Eng: SignedIn и владелец app_meta совпадает, иначе Skipped без HTTP
    Eng->>Eng: not_before в будущем? Сразу RateLimited без запроса
    Eng->>Eng: Новая версия приложения? Вернуть parked и часть dead в pending
    loop пачки до 50 ops и 200 KiB, до 20 запросов за запуск
        Eng->>Out: selectPending по порядку seq
        Eng->>API: POST /v1/sync/push (1..100 ops)
        alt другой push того же пользователя идёт
            API-->>Eng: 429 sync_busy, Retry-After
        end
        API->>DB: SELECT user_sync_state FOR UPDATE (lock_timeout 5 с)
        loop каждая op в SAVEPOINT
            API->>DB: Есть в sync_ops? Повтор вернёт сохранённый результат
            API->>DB: Валидация, подрезка часов, решение LWW или delete-wins
            API->>DB: applied получает server_seq = last_seq + 1, запись в sync_ops
        end
        alt deadlock, сбой сериализации, таймаут блокировки или запроса
            API-->>Eng: 503 sync_unavailable, Retry-After, пакет не применён
        else успех
            API->>DB: COMMIT
            API-->>Eng: results в порядке ops: applied, stale или rejected, у stale и rejected есть current
            Eng->>Out: Одна транзакция: удалить applied и stale, rejected в dead или parked, применить current
        end
    end
    loop страницы до 200 изменений, до 50 страниц
        Eng->>API: GET /v1/sync/pull?cursor и limit
        API->>DB: REPEATABLE READ READ ONLY, server_seq больше курсора по всем таблицам
        API-->>Eng: changes, next_cursor, has_more
        Eng->>Eng: Одна транзакция: применить строки и сохранить курсор
    end
    Eng->>Eng: После последней страницы: initial_pull_complete
    Eng-->>WM: Success, Skipped или Failed (Retry-After сохраняется в not_before)
```

- Блокировка строки `user_sync_state` держится до `COMMIT`: транзакции одного пользователя фиксируются в порядке номеров, и `pull` всегда видит префикс последовательности без «дыр».
- Время клиента больше `server_now + 5 мин` подрезается до `server_now` (и логируется), операция не отвергается. Подрезанное значение клиент получает обычным pull.
- `current` в результате — та же форма, что элемент `changes` в pull; в журнале не хранится, при повторе читается заново.
- Курсор непрозрачный: `base64url({"v":1,"seq":N})`.

## Смена аккаунта во время синка

```mermaid
sequenceDiagram
    autonumber
    actor U as Пользователь
    participant Auth as AuthRepository
    participant Lock as SyncLock
    participant Eng as SyncEngine
    participant Guard as LocalDataGuard
    participant SM as SessionManager
    participant Sch as SyncScheduler

    Eng->>Lock: runCancellable: идёт синк
    U->>Auth: Вход, регистрация или выход
    Auth->>Lock: exclusive
    Lock->>Eng: cancel, запуск завершается без записи результатов
    Lock->>Auth: блок выполняется после остановки синка
    Auth->>Guard: onLogin(user_id): чужой владелец? стереть данные, outbox, sync_state, профиль и планы
    Auth->>Guard: onLogout(): метка wipe_pending, стереть синхронизируемое, профиль и планы, outbox, sync_state (остаются владелец и not_before)
    Auth->>SM: startSession только после решения о владельце
    Auth->>Sch: requestSync
    Note over Auth,Sch: При выходе планировщик отменяет vyta-sync-now и vyta-sync-periodic
```

Если `onLogin` не удался, сессия не создаётся: без чистого решения о владельце синк мог бы отправить чужие данные. Перед каждым запросом и перед записью результатов движок снова проверяет пользователя и владельца, иначе завершает запуск с `OWNER_MISMATCH`.

## Вход на новом телефоне: первая загрузка и маршрутизация

```mermaid
sequenceDiagram
    participant U as Пользователь
    participant Auth as AuthRepository
    participant Guard as LocalDataGuard
    participant VM as AppStartViewModel
    participant Eng as SyncEngine
    participant API as Сервер

    U->>Auth: Вход
    Auth->>Guard: onLogin(user_id): владелец записан, локальных данных нет
    Auth->>VM: SignedIn
    VM->>VM: PlanPresence: плана нет, initial_pull_complete нет, значит AwaitingInitialPull
    VM-->>U: Загружаем ваши данные (RestoringData)
    VM->>Eng: syncNow
    Eng->>API: GET /v1/sync/pull с начала истории
    alt загрузка прошла и план пришёл
        API-->>Eng: профиль и планы
        Eng->>Eng: применить, initial_pull_complete
        VM-->>U: Главный экран, онбординга нет
    else загрузка прошла, на сервере плана нет
        Eng->>Eng: initial_pull_complete
        VM-->>U: Онбординг
    else дольше 10 с
        VM-->>U: Можно «Продолжить без синхронизации»
    else нет связи или ошибка
        Eng->>Eng: last_failure
        VM-->>U: «Повторить» (ожидание держится не меньше 600 мс) или «Продолжить без синхронизации»
        U->>VM: Повторить
        VM->>Eng: syncNow
    end
```

Выбор «Продолжить без синхронизации» ведёт в онбординг, не хранится и забывается при выходе; план, пришедший позже, открывает главный экран. Сброс курсора и повторная загрузка после обновления снимают `initial_pull_complete`, пока идёт повторная загрузка, пользователь без плана снова видит «Загружаем ваши данные».

## Состояния операции outbox (клиент)

```mermaid
stateDiagram-v2
    state "pending" as Pending
    state "dead" as Dead
    state "parked" as Parked
    state "удалена из outbox" as Removed

    [*] --> Pending: локальная мутация в той же транзакции
    Pending --> Removed: applied
    Pending --> Removed: stale, current применён
    Pending --> Dead: rejected с code (validation_error, not_found, op_id_reused и др.)
    Pending --> Parked: rejected unknown_entity
    Pending --> Pending: транзиентная ошибка, attempts + 1, никогда не dead
    Pending --> Dead: 400, 413 или 422 с problem+json, найдена делением пачки пополам
    Pending --> Dead: повреждённый payload (bad_payload)
    Dead --> Pending: обновление приложения, коды server_400, server_413, server_422
    Parked --> Pending: обновление приложения
    Removed --> [*]
```

- Транзиентные ошибки: сеть, `408`, `429` (в т.ч. `sync_busy`), `5xx` (в т.ч. `sync_unavailable`) и любой ответ без нашего `problem+json` (`403`, `404`, `3xx`, страница прокси). Они только увеличивают `attempts` и пишут `last_error`.
- Делятся пополам только отказы по телу: `400`, `413`, `422` с `application/problem+json` и полем `code`. `dead` становится единственная операция-причина (`last_error = server_<status>`).
- `dead` и `parked` автоматически не отправляются. При смене версии (`app_version` в `sync_state`) `RequeueDeadOps` возвращает `parked` и `dead` с кодами `unknown_entity`, `server_400`, `server_413`, `server_422` в `pending` с обнулёнными попытками.
- Результаты, не совпадающие с отправленными ops (число, набор `op_id`, неизвестный статус), — ошибка протокола: пакет остаётся в outbox.

## Решение сервера по одной операции

```mermaid
flowchart TD
    Start(["op из пачки"]) --> Seen{"op_id уже в sync_ops?"}
    Seen -- "да, хэш совпал" --> Replay["Вернуть сохранённый результат,<br/>current перечитать заново"]
    Seen -- "да, хэш другой" --> Reused["rejected op_id_reused<br/>не журналируется"]
    Seen -- "нет" --> Known{"entity известна?"}
    Known -- "нет" --> Unknown["rejected unknown_entity<br/>не журналируется"]
    Known -- "да" --> Valid{"payload валиден,<br/>entity_id совпадает,<br/>deleted_at согласован с op_type?"}
    Valid -- "нет" --> Rej["rejected validation_error<br/>или entity_id_mismatch<br/>+ current, если строка есть"]
    Valid -- "да" --> Own{"продукт или мера чужие<br/>или каталожные?"}
    Own -- "да" --> NotFound["rejected not_found<br/>чужие строки в current не попадают"]
    Own -- "нет" --> Clamp["Подрезать время,<br/>если больше now + 5 мин"]
    Clamp --> Row{"строка есть?"}
    Row -- "нет" --> Insert["Вставить (delete вставляет tombstone)<br/>applied"]
    Row -- "да" --> Tomb{"строка — tombstone<br/>и это не favorite / weight_entry?"}
    Tomb -- "да" --> Stale["stale + current"]
    Tomb -- "нет" --> Del{"op = delete<br/>и это не favorite / weight_entry?"}
    Del -- "да" --> DeleteWins["Delete-wins: tombstone<br/>updated_at = deleted_at = max(входящий, сохранённый)<br/>applied"]
    Del -- "нет" --> Lww{"(updated_at, op_id) больше<br/>сохранённой пары?"}
    Lww -- "да" --> Apply["Записать, server_seq + 1<br/>applied"]
    Lww -- "нет" --> Stale
```

Избранное (`favorite`) — множество по `food_id`, а взвешивание (`weight_entry`) — строка по дате: у обоих и `upsert`, и `delete` проходят обычный LWW, поэтому tombstone «оживает» более новым добавлением или взвешиванием того же дня.

## Продукты: статус и кэш каталога (клиент)

Статус собственного продукта клиент выводит так же, как сервер (`CatalogSharing` и `derive_user_food_status`, общая таблица `contracts/catalog/share-transitions.json`), поэтому офлайн карточка показывает то, что сервер потом подтвердит. Операция `food` несёт `share_requested` только когда именно она его изменила (`true` — предложить, `false` — отозвать); без ключа сервер оставляет сохранённое значение, поэтому правка из устаревшего состояния не отменяет отзыв с другого телефона (api/sync.md, ADR-0013). Повторное предложение отклонённого продукта — две операции подряд: флаг снят, затем поднят (сервер рассматривает только новую просьбу). Строки кэша каталога (`origin = catalog`) в outbox не попадают и pull их не заменяет; после pull недостающие продукты, на которые ссылаются записи, догружаются по id.

## Применение строки из pull и из current (клиент)

```mermaid
flowchart TD
    Change(["строка из pull или current"]) --> Ok{"проходит локальные CHECK?"}
    Ok -- "нет" --> Skip["Пропустить, в лог только entity и id,<br/>флаг pull_skipped"]
    Ok -- "да" --> Fav{"entity = favorite<br/>или weight_entry?"}
    Fav -- "нет" --> SrvTomb{"с сервера пришёл tombstone?"}
    SrvTomb -- "да" --> ApplyIt["Применить"]
    SrvTomb -- "нет" --> LocTomb{"локально tombstone и delete<br/>ещё ждёт в outbox (pending или parked)?"}
    LocTomb -- "да" --> Keep["Оставить локальную"]
    LocTomb -- "нет" --> Pending
    Fav -- "да" --> Pending{"есть локальная строка<br/>и ожидающая op по ней?"}
    Pending -- "нет" --> ApplyIt
    Pending -- "да" --> Cmp{"(server.updated_at, op_id) больше<br/>(local.updated_at, pending op_id)?"}
    Cmp -- "да" --> ApplyIt
    Cmp -- "нет" --> Keep
```

- Без ожидающей локальной op сервер авторитетен: строка применяется безусловно. Поэтому локальный tombstone, удаление которого уже ушло (или стало `dead`), уступает живой строке сервера — устройства сходятся.
- Применение не пишет в outbox: строки из pull — не локальные мутации. Страница применяется вместе с курсором в одной транзакции; если владелец данных сменился посередине, страница отбрасывается.

## Курсор, сброс и пауза

```mermaid
flowchart TD
    Pull["GET /v1/sync/pull с pull_cursor"] --> Resp{"ответ"}
    Resp -- "200" --> Save["Применить страницу и сохранить next_cursor"]
    Save --> More{"has_more?"}
    More -- "да, меньше 50 страниц" --> Pull
    More -- "да, лимит страниц" --> Again["Success с more: worker запустит ещё раз"]
    More -- "нет" --> Done["initial_pull_complete"]
    Resp -- "409 cursor_reset или 422 invalid_cursor" --> First{"первый сброс в этом запуске?"}
    First -- "да" --> Epoch{"reason = epoch_changed?"}
    Epoch -- "да" --> Requeue["Поставить живые локальные строки в outbox как upsert<br/>(клиентская задача)"]
    Epoch -- "нет" --> Reset["Удалить pull_cursor и initial_pull_complete"]
    Requeue --> Reset
    Reset --> Pull
    First -- "нет" --> Fail["Failed, повтор с backoff"]
    Resp -- "429 или 5xx с Retry-After" --> Pause["not_before = now + пауза<br/>от 30 с до 6 ч"]
    Pause --> Fail
    Resp -- "сеть" --> Fail
    Upgrade(["обновление приложения<br/>и был pull_skipped"]) --> Full["Удалить pull_cursor и pull_skipped:<br/>полная повторная загрузка"]
    Full --> Pull
```

- `409 cursor_reset` — курсор впереди счётчика пользователя (`reason = "ahead"`) или выдан в другой эпохе синка (`reason = "epoch_changed"`: оператор восстановил БД и увеличил `server_state.sync_epoch`); клиент заново выбирает всё с начала — тот же механизм, что первичная загрузка нового устройства. Курсор версии 2 несёт эпоху: `{"v":2,"seq":N,"e":E}`.
- При `epoch_changed` восстановленный сервер мог потерять изменения, которые клиент уже имел: перед загрузкой с нуля клиент ставит свои живые локальные строки в outbox как `upsert` (клиентская задача, не в 4.9).
- Повторная загрузка идемпотентна. Новая версия может понять строки, которые старая пропустила, поэтому после обновления с `pull_skipped` история тянется заново.
- Успешный запуск снимает паузу `not_before`; до неё любой триггер сразу получает `RateLimited` без запроса.
- Вход под другим пользователем стирает курсор вместе с данными (`LocalDataGuard`). Пока у владельца нет `initial_pull_complete`, правка слотов приёмов пищи заблокирована (`DomainError.SyncPending`, D6): иначе локальные слоты по умолчанию конфликтовали бы с серверными.
