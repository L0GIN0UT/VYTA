# 06. Синхронизация (в работе, срез 4.4)

Offline-first: каждая локальная мутация в той же транзакции пишется в outbox (ADR-0004). Синк — сначала `push` outbox, затем `pull` изменений по курсору. Уточнения протокола — [ADR-0008](../adr/0008-sync-sequence-and-tombstones.md) (появится в `main` вместе со срезом 4.4): счётчик изменений на пользователя под блокировкой строки, delete-wins (кроме избранного), составные ключи, мягкие ссылки.

## Один запуск синка

```mermaid
sequenceDiagram
    autonumber
    participant WM as WorkManager
    participant Eng as SyncEngine
    participant Out as Outbox (SQLDelight)
    participant API as Backend /v1/sync
    participant DB as PostgreSQL

    WM->>Eng: sync() (периодически, при сети, после записей с debounce 3 с)
    Eng->>Eng: SyncLock: один запуск за раз
    Eng->>Eng: SignedIn и владелец app_meta совпадает, иначе Skipped без HTTP
    loop пачки до 50 ops и 200 КиБ, до 20 пачек за запуск
        Eng->>Out: selectPending по порядку seq
        Eng->>API: POST /v1/sync/push (1..100 ops)
        API->>DB: SELECT user_sync_state FOR UPDATE
        loop каждая op в SAVEPOINT
            API->>DB: Есть в sync_ops? Повтор вернёт сохранённый результат
            API->>DB: Валидация, подрезка часов, решение LWW или delete-wins
            API->>DB: applied получает server_seq = last_seq + 1, запись в sync_ops
        end
        API->>DB: COMMIT
        API-->>Eng: results в том же порядке: applied, stale с текущей строкой, rejected с code
        Eng->>Out: В одной транзакции удалить applied и stale, применить строку из stale, rejected в dead
    end
    loop страницы до 200 изменений, до 50 страниц
        Eng->>API: GET /v1/sync/pull?cursor и limit
        API->>DB: REPEATABLE READ READ ONLY, server_seq больше курсора по всем таблицам
        API-->>Eng: changes, next_cursor, has_more
        Eng->>Eng: Одна транзакция: применить строки и сохранить курсор
    end
    Eng->>Eng: После полной выборки: INITIAL_PULL_COMPLETE
    Eng-->>WM: Success, Skipped или Failed
```

- Блокировка строки `user_sync_state` держится до `COMMIT`: транзакции одного пользователя фиксируются в порядке номеров, и `pull` всегда видит префикс последовательности без «дыр».
- Время клиента больше `server_now + 5 мин` подрезается до `server_now` (и логируется), операция не отвергается.
- Курсор непрозрачный: `base64url({"v":1,"seq":N})`.

## Состояния операции outbox (клиент)

```mermaid
stateDiagram-v2
    state "pending" as Pending
    state "dead" as Dead
    state "parked" as Parked
    state "удалена из outbox" as Removed

    [*] --> Pending: локальная мутация в той же транзакции
    Pending --> Removed: applied
    Pending --> Removed: stale, текущая строка сервера применена
    Pending --> Dead: rejected (validation_error, not_found, op_id_reused и др.)
    Pending --> Parked: rejected unknown_entity
    Pending --> Pending: сеть, 408, 429, 5xx (attempts + 1)
    Pending --> Dead: 400, 413 или 422 на пачку, найдена делением пачки пополам
    Pending --> Dead: повреждённый payload (bad_payload)
    Dead --> Pending: новая версия приложения (коды server_400, server_413, server_422)
    Parked --> Pending: новая версия приложения
    Removed --> [*]
```

`dead` и `parked` автоматически не отправляются. При смене версии приложения (`APP_VERSION` в `sync_state`) они возвращаются в `pending`, если причина могла исчезнуть.

## Решение сервера по одной операции

```mermaid
flowchart TD
    Start(["op из пачки"]) --> Seen{"op_id уже в sync_ops?"}
    Seen -- "да, хэш совпал" --> Replay["Вернуть сохранённый результат<br/>для stale перечитать текущую строку"]
    Seen -- "да, хэш другой" --> Reused["rejected op_id_reused<br/>не журналируется"]
    Seen -- "нет" --> Known{"entity известна?"}
    Known -- "нет" --> Unknown["rejected unknown_entity<br/>не журналируется"]
    Known -- "да" --> Valid{"payload валиден,<br/>entity_id совпадает,<br/>deleted_at согласован с op_type?"}
    Valid -- "нет" --> Rej["rejected validation_error<br/>или entity_id_mismatch"]
    Valid -- "да" --> Own{"продукт или мера чужие<br/>или каталожные?"}
    Own -- "да" --> NotFound["rejected not_found"]
    Own -- "нет" --> Clamp["Подрезать updated_at,<br/>если больше now + 5 мин"]
    Clamp --> Row{"строка есть?"}
    Row -- "нет" --> Insert["Вставить (delete вставляет tombstone)<br/>applied"]
    Row -- "да" --> Tomb{"строка — tombstone<br/>и это не favorite?"}
    Tomb -- "да" --> Stale["stale + текущая строка"]
    Tomb -- "нет" --> Del{"op = delete<br/>и это не favorite?"}
    Del -- "да" --> DeleteWins["Delete-wins: tombstone<br/>updated_at = deleted_at = max(входящий, сохранённый)<br/>applied"]
    Del -- "нет" --> Lww{"(updated_at, op_id) новее<br/>сохранённой пары?"}
    Lww -- "да" --> Apply["Записать, server_seq + 1<br/>applied"]
    Lww -- "нет" --> Stale
```

Избранное (`favorite`) — множество по `food_id`: и `upsert`, и `delete` проходят обычный LWW, поэтому tombstone избранного «оживает» более новым добавлением.

## Применение строки из pull (клиент)

```mermaid
flowchart TD
    Change(["изменение из pull"]) --> Ok{"строка проходит<br/>локальные CHECK?"}
    Ok -- "нет" --> Skip["Пропустить, в лог только entity и id"]
    Ok -- "да" --> Fav{"entity = favorite?"}
    Fav -- "нет" --> SrvTomb{"с сервера пришёл tombstone?"}
    SrvTomb -- "да" --> ApplyIt["Применить"]
    SrvTomb -- "нет" --> LocTomb{"локально tombstone?"}
    LocTomb -- "да" --> Keep["Оставить локальную"]
    LocTomb -- "нет" --> Pending
    Fav -- "да" --> Pending{"есть локальная строка<br/>и ожидающая op по ней?"}
    Pending -- "нет" --> ApplyIt
    Pending -- "да" --> Cmp{"(server.updated_at, op_id) больше<br/>(local.updated_at, pending op_id)?"}
    Cmp -- "да" --> ApplyIt
    Cmp -- "нет" --> Keep
```

Применение не пишет в outbox: строки из pull — не локальные мутации. Страница применяется вместе с курсором в одной транзакции; если владелец данных сменился посередине, страница отбрасывается.

## Курсор и его сброс

```mermaid
flowchart TD
    Pull["GET /v1/sync/pull с курсором из sync_state"] --> Resp{"ответ"}
    Resp -- "200" --> Save["Применить страницу и сохранить next_cursor"]
    Save --> More{"has_more?"}
    More -- "да, меньше 50 страниц" --> Pull
    More -- "да, лимит страниц" --> Again["Success с more: worker запустит ещё раз"]
    More -- "нет" --> Done["INITIAL_PULL_COMPLETE = 1"]
    Resp -- "409 cursor_reset или 422 invalid_cursor" --> First{"первый сброс в этом запуске?"}
    First -- "да" --> Reset["Удалить PULL_CURSOR и INITIAL_PULL_COMPLETE"]
    Reset --> Pull
    First -- "нет" --> Fail["Failed, повтор с backoff"]
    Resp -- "сеть, 429, 5xx" --> Fail
```

- `409 cursor_reset` — курсор впереди счётчика пользователя на сервере; клиент заново выбирает всё с начала (тот же механизм, что и первичная загрузка нового устройства).
- Вход под другим пользователем стирает курсор вместе с данными (`LocalDataGuard`), поэтому новое устройство или аккаунт всегда начинает с пустого курсора.
- Пока у владельца нет `INITIAL_PULL_COMPLETE`, правка слотов приёмов пищи заблокирована (`DomainError.SyncPending`, D6): иначе локальные слоты по умолчанию конфликтовали бы с серверными.
