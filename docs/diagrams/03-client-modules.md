# 03. Модули клиента (Kotlin Multiplatform)

Проект `apps/android` состоит из двух Gradle-модулей: `:shared` (вся логика, общая для будущего iOS) и `:androidApp` (Android-приложение). Бизнес-логика и схема БД — в `shared/commonMain`; платформенные части — в `shared/androidMain` и `androidApp` (ADR-0001).

## Gradle-модули и source sets

```mermaid
flowchart TB
    subgraph AndroidApp[":androidApp"]
        Main["MainActivity<br/>VytaApplication (startKoin)"]
        UI["ui: HomeScreen, VytaTheme<br/>Compose, Material 3"]
        Res["res: strings.xml (RU), темы,<br/>правила бэкапа без данных авторизации"]
    end

    subgraph Shared[":shared"]
        subgraph Common["commonMain"]
            Domain["Домен: goals, diary, food, barcode"]
            Data["Данные: db, репозитории, outbox"]
            Auth["auth: Ktor API, SessionManager"]
            SyncPkg["sync (в работе, 4.4)"]
            SQ[("SQLDelight: *.sq,<br/>миграции *.sqm")]
        end
        subgraph AMain["androidMain"]
            ADrv["AndroidSqliteDriver"]
            ATok["AndroidTokenStore<br/>Tink AEAD + Keystore + DataStore"]
            AWork["WorkManager-синк<br/>(в работе, 4.4)"]
        end
    end

    Main --> UI
    UI --> Domain
    Main --> AMain
    AMain --> Common
    Domain --> Data
    Data --> SQ

    classDef wip stroke-dasharray: 3 3
    class SyncPkg,AWork wip
```

Планируется: CameraX + ML Kit Barcode (bundled) в `androidApp` (4.5b), экраны по утверждённым макетам, ViewModel со `StateFlow`.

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
    Sync["sync (в работе, 4.4)<br/>SyncEngine, OutboxPusher,<br/>PullApplier, SyncApi"]

    Diary --> Food
    Diary --> Db
    Food --> Db
    Diary --> Common
    Food --> Common
    Db --> Common
    Goals --> Common
    Sync --> Db
    Sync --> AuthP
    AuthP -. "onLogin: стирание чужих данных (4.4)" .-> Db

    classDef wip stroke-dasharray: 3 3
    class Sync wip
```

- `goals` и `barcode` — чистые функции без БД и сети: покрыты unit-тестами в `commonTest`.
- Репозитории пишут данные и операцию outbox **в одной транзакции** SQLDelight (`OutboxWriter`).
- UI не ходит в сеть: только через репозитории и use cases.

## Граф Koin

```mermaid
flowchart TB
    App["VytaApplication.startKoin"]

    subgraph SM["sharedModule (commonMain)"]
        Clock["AppClock, IdGenerator (UUIDv7)"]
        Out["OutboxWriter"]
        Guard["LocalDataGuard, SyncStateStore"]
        Repos["FoodRepository, RecipeRepository,<br/>DiaryRepository, MealSlotRepository"]
        UC["factory: use cases<br/>AddDiaryEntry, CopyDiaryEntries,<br/>SaveRecipe, AddWater и др."]
    end

    subgraph ASM["androidSharedModule (androidMain)"]
        Driver["SqlDriver → VytaDatabase"]
        Http["HttpClient (OkHttp)<br/>Bearer + single-flight refresh"]
        Tok["TokenStore (зашифрованный)"]
        Disp["CoroutineDispatcher 'db' = IO"]
    end

    subgraph AM["authModule (commonMain)"]
        AApi["AuthApi, AdminInvitesApi"]
        Sess["SessionManager"]
        ARepo["AuthRepository"]
    end

    Cfg["module: ApiConfig(BuildConfig.API_BASE_URL)"]
    SyncM["syncModule<br/>(в работе, 4.4)"]

    App --> SM
    App --> ASM
    App --> AM
    App --> Cfg
    App -.-> SyncM
    Repos --> Driver
    Repos --> Disp
    UC --> Repos
    Http --> Sess
    Sess --> Tok
    AApi --> Http
    AApi --> Cfg
    ARepo --> AApi

    classDef wip stroke-dasharray: 3 3
    class SyncM wip
```

Платформенный модуль предоставляет драйвер БД, HTTP-движок, хранилище токенов и диспетчер `db`; общие модули от платформы не зависят — iOS позже подставит свой платформенный модуль.
