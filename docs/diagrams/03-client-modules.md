# 03. Модули клиента (Kotlin Multiplatform)

Проект `apps/android` состоит из двух Gradle-модулей: `:shared` (вся логика, общая для будущего iOS) и `:androidApp` (Android-приложение, тема и компоненты дизайн-системы). Бизнес-логика, синк и схема БД — в `shared/commonMain`; платформенные части — в `shared/androidMain` и `androidApp` (ADR-0001).

## Gradle-модули и source sets

```mermaid
flowchart TB
    subgraph AndroidApp[":androidApp"]
        Main["MainActivity, VytaApplication<br/>startKoin(appModules()), SyncLifecycle"]
        Theme["ui/theme: дизайн-система<br/>VytaTheme, цвета, типографика (Onest),<br/>формы и отступы, motion, контраст"]
        Comp["ui/components: кнопки, чипы, степпер,<br/>прогресс дня, карточки приёма и черновика,<br/>строка БЖУ, табличные цифры"]
        Screens["ui: HomeScreen (каркас),<br/>экраны по макетам — планируется"]
        Res["res: строки RU, иконки, шрифт,<br/>правила бэкапа без данных авторизации"]
    end

    subgraph Shared[":shared"]
        subgraph Common["commonMain"]
            Domain["Домен: goals, diary, food, barcode"]
            Data["Данные: db, репозитории, outbox"]
            Auth["auth: Ktor API, SessionManager"]
            SyncPkg["sync: SyncEngine, push и pull"]
            SQ[("SQLDelight: *.sq,<br/>миграции 1.sqm, 2.sqm")]
        end
        subgraph AMain["androidMain"]
            ADrv["AndroidSqliteDriver"]
            ATok["AndroidTokenStore<br/>Tink AEAD + Keystore + DataStore"]
            AWork["SyncWorker,<br/>WorkManagerSyncScheduler"]
        end
    end

    Main --> Screens
    Screens --> Comp
    Comp --> Theme
    Screens --> Domain
    Main --> AMain
    AMain --> Common
    Domain --> Data
    SyncPkg --> Data
    Data --> SQ

    classDef planned stroke-dasharray: 5 5
    class Screens planned
```

Планируется: экраны по утверждённым макетам (ViewModel со `StateFlow`), CameraX + ML Kit Barcode (bundled) в `androidApp` (4.5b).

## Пакеты `app.vyta.shared` (commonMain)

```mermaid
flowchart LR
    Common["common<br/>AppClock, UuidV7, DomainResult"]
    Goals["goals<br/>Bmr, Tdee, PlanCalculator,<br/>AdaptiveTdee, WeightTrend"]
    Barcode["barcode<br/>BarcodeParser, Gs1ElementString, Gtin"]
    Food["food<br/>FoodRepository, RecipeRepository,<br/>Nutrients, NutrientPlausibility"]
    Diary["diary<br/>DiaryRepository, MealSlotRepository,<br/>use cases"]
    Db["db<br/>OutboxWriter, LocalDataGuard,<br/>SyncStateStore"]
    AuthP["auth<br/>AuthApi, AdminInvitesApi,<br/>AuthRepository, SessionManager, TokenStore"]
    Sync["sync<br/>SyncEngine, SyncLock, OutboxPusher,<br/>PullApplier, RequeueDeadOps, SyncApi,<br/>OutboxSyncTrigger, SyncLifecycle"]

    Diary --> Food
    Diary --> Db
    Food --> Db
    Diary --> Common
    Food --> Common
    Db --> Common
    Goals --> Common
    Sync --> Db
    Sync --> AuthP
    AuthP -- "SyncLock.exclusive, затем onLogin" --> Db
    AuthP -- "SyncLock, SyncScheduler" --> Sync
```

- `goals` и `barcode` — чистые функции без БД и сети: покрыты unit-тестами в `commonTest`.
- Репозитории пишут данные и операцию outbox **в одной транзакции** SQLDelight (`OutboxWriter`).
- `AuthRepository` при входе берёт `SyncLock.exclusive` (идущий синк отменяется), вызывает `LocalDataGuard.onLogin` и только потом сохраняет сессию и запрашивает синк.
- UI не ходит в сеть: только через репозитории и use cases.

## Граф Koin

`appModules()` в `androidApp/AppModule.kt` — единый список модулей для приложения и для теста графа: `sharedModule`, `androidSharedModule`, `authModule`, `syncModule`, `appModule`.

```mermaid
flowchart TB
    App["VytaApplication: startKoin(appModules())"]

    subgraph SM["sharedModule (commonMain)"]
        Clock["AppClock, IdGenerator (UUIDv7)"]
        Out["OutboxWriter, LocalDataGuard,<br/>SyncStateStore, SyncLock"]
        Repos["Food, Recipe, Diary,<br/>MealSlot репозитории"]
        UC["factory: use cases"]
    end

    subgraph ASM["androidSharedModule (androidMain)"]
        Driver["SqlDriver → VytaDatabase"]
        Http["HttpClient (OkHttp)<br/>Bearer + single-flight refresh"]
        Tok["TokenStore (зашифрованный)"]
        Disp["диспетчеры 'db' = IO,<br/>'default' = Default"]
        Sch["SyncScheduler = WorkManager,<br/>SyncLogger"]
    end

    subgraph AM["authModule (commonMain)"]
        AApi["AuthApi, AdminInvitesApi"]
        Sess["SessionManager"]
        ARepo["AuthRepository"]
    end

    subgraph SY["syncModule (commonMain)"]
        SApi["SyncApi (Ktor)"]
        Eng["SyncEngine, OutboxPusher,<br/>PullApplier, RequeueDeadOps"]
        Scope["CoroutineScope 'app'<br/>SupervisorJob"]
        Trig["OutboxSyncTrigger, SyncLifecycle,<br/>factory SyncNow"]
    end

    Cfg["appModule: ApiConfig,<br/>appVersion = VERSION_NAME + VERSION_CODE"]

    App --> SM
    App --> ASM
    App --> AM
    App --> SY
    App --> Cfg
    Repos --> Driver
    UC --> Repos
    Http --> Sess
    Sess --> Tok
    AApi --> Http
    ARepo --> AApi
    SApi --> Http
    Eng --> SApi
    Eng --> Cfg
    Trig --> Eng
    Trig --> Sch
    Trig --> Scope
```

Платформенный модуль предоставляет драйвер БД, HTTP-движок, хранилище токенов, диспетчеры, планировщик и логгер синка; общие модули от платформы не зависят — iOS позже подставит свой платформенный модуль. При старте приложение восстанавливает сессию и запускает `SyncLifecycle`: пока пользователь вошёл, работают триггер outbox и периодический синк.
