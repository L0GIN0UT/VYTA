# 03. Модули клиента (Kotlin Multiplatform)

Проект `apps/android` состоит из двух Gradle-модулей: `:shared` (вся логика и слой представления, общие для будущего iOS) и `:androidApp` (Android-приложение: Compose-экраны, навигация, тема и компоненты дизайн-системы). Бизнес-логика, ViewModel, синк и схема БД — в `shared/commonMain`; платформенные части — в `shared/androidMain` и `androidApp` ([ADR-0001](../adr/0001-kmp-android-first.md), [ADR-0009](../adr/0009-ui-architecture.md)).

## Gradle-модули и source sets

```mermaid
flowchart TB
    subgraph AndroidApp[":androidApp"]
        Main["MainActivity (сплэш, edge-to-edge, тема из настроек)<br/>VytaApplication: startKoin(appModules()), AppBootstrap"]
        Nav["ui/nav: Routes (типобезопасные), VytaNavigator,<br/>VytaApp (корневой NavHost, нижняя панель,<br/>снэкбар), лист «Скоро», заглушки ещё не готовых экранов"]
        Theme["ui/theme: дизайн-система<br/>VytaTheme, VytaThemeHost, цвета, типографика (Onest),<br/>формы и отступы, motion, контраст"]
        Comp["ui/components: кнопки, чипы, степпер (удержание, ввод),<br/>поле ввода, верхняя панель, баннер, док, лист, диалог,<br/>прогресс дня, карточки приёма и черновика, БЖУ"]
        Screens["ui/auth, onboarding: экраны есть (вход, регистрация и<br/>восстановление по коду, онбординг, план);<br/>ui/food (поиск, карточка продукта, свой продукт)<br/>и ui/profile (профиль, синк, смена пароля) готовы;<br/>ui/diary и ui/mealedit (дневник, редактор приёма) готовы;<br/>ui/progress (прогресс, лист веса, карточка нормы) готов"]
        Res["res: строки RU по фичам (strings_*.xml), иконки,<br/>шрифт, сплэш, правила бэкапа без данных авторизации"]
        Tests["src/test: Robolectric UI-тесты, TestVytaApplication,<br/>Roborazzi + ComposablePreviewScanner"]
    end

    subgraph Shared[":shared"]
        subgraph Common["commonMain"]
            Domain["Домен: goals, diary, food, barcode"]
            Pres["presentation: AppStartViewModel, AppThemeViewModel,<br/>UserMessages, модули Koin по фичам;<br/>food: SearchViewModel, ProductCardViewModel,<br/>ManualFoodViewModel;<br/>diary: DiaryViewModel, MealEditViewModel,<br/>DiaryHandoff, UndoMealEdit"]
            Settings["settings: AppSettings, SettingsStore"]
            Data["Данные: db, репозитории, outbox"]
            Auth["auth: Ktor API, SessionManager"]
            SyncPkg["sync: SyncEngine, push и pull"]
            SQ[("SQLDelight: *.sq,<br/>миграции 1.sqm, 2.sqm, 3.sqm")]
        end
        subgraph AMain["androidMain"]
            ADrv["AndroidSqliteDriver"]
            ATok["AndroidTokenStore<br/>Tink AEAD + Keystore + DataStore"]
            AWork["SyncWorker,<br/>WorkManagerSyncScheduler"]
            ANet["AndroidNetworkMonitor,<br/>PreferencesSettingsStore (DataStore settings)"]
        end
    end

    Main --> Nav
    Nav --> Screens
    Screens --> Comp
    Comp --> Theme
    Screens --> Pres
    Pres --> Domain
    Pres --> Settings
    Tests -.-> Screens
    Main --> AMain
    AMain --> Common
    Domain --> Data
    SyncPkg --> Data
    Data --> SQ

    classDef planned stroke-dasharray: 5 5
```

Экраны «поиск», «карточка продукта», «свой продукт» (`ui/food`), «профиль» (цель, статус синка, тема, выход, смена пароля), «дневник» и «редактор приёма» (`ui/diary`, `ui/mealedit`), а также вход, регистрация и онбординг готовы; ViewModel — в `shared/presentation/<фича>`. Экран «Прогресс» (`ui/progress`: графики на Compose Canvas, таблица, карточка новой нормы) и лист «Записать вес» готовы (4.6). Слой данных каталога (`shared/catalog`: клиент API, кэш только для чтения, цепочка поиска кода, отложенные коды, догрузка продуктов, фоновые задачи) готов; камера и сканер (`ui/scanner`: CameraX, декодер zxing-cpp без Google — [ADR-0012](../adr/0012-barcode-decoder-zxing-cpp.md); в `shared`: `ScanFrameProcessor`, правила ввода кода, `ScannerViewModel`, права камеры) готовы.

### Навигация и маршрутизация

Корневой граф выбирает `AppStartViewModel`, экраны графы не переключают ([ADR-0009](../adr/0009-ui-architecture.md)).

```mermaid
flowchart TB
    Start["AppStartViewModel:<br/>restore() завершён? сессия? PlanPresence: есть ли любой план,<br/>завершена ли первичная загрузка?"]
    Start -- "не восстановлено" --> L["Loading: сплэш остаётся"]
    Start -- "SignedOut" --> A["AuthGraph<br/>Welcome → Register или Login"]
    Start -- "SignedIn, плана нет, загрузка не завершена" --> R["RestoringData<br/>«Загружаем ваши данные»: Повторить / Продолжить без синхронизации"]
    R -- "план пришёл" --> M
    R -- "загрузка завершена, плана нет<br/>или «Продолжить без синхронизации»" --> O
    Start -- "SignedIn, плана нет, загрузка завершена" --> O["OnboardingGraph<br/>About → Activity → Goal → PlanResult"]
    Start -- "SignedIn, план есть" --> M["MainGraph"]

    M --> T["Вкладки: Diary, Progress, Profile<br/>(saveState и restoreState)"]
    M --> P["Поверх вкладок: MealEdit, Search,<br/>ProductCard, ManualFood, Scanner"]
    M --> S["Лист «Скоро»: фото,<br/>админка"]
    M -- "Профиль: цель" --> E["EditGoalRoute<br/>отдельный экран поверх вкладок"]

    O -- "сохранён первый план" --> M
    M -- "выход или потеря сессии" --> A
```

## Пакеты `app.vyta.shared` (commonMain)

```mermaid
flowchart LR
    Common["common<br/>AppClock, UuidV7, DomainResult"]
    Goals["goals<br/>Bmr, Tdee, PlanCalculator, AdaptiveTdee,<br/>ProfileRepository, SavePlan, ExpectedGoalDate"]
    Pres["presentation<br/>ViewModel и UserMessages"]
    Sett["settings<br/>AppSettings, SettingsStore"]
    Barcode["barcode<br/>BarcodeParser, Gs1ElementString, Gtin"]
    Food["food<br/>FoodRepository, RecipeRepository,<br/>Nutrients, NutrientPlausibility"]
    Diary["diary<br/>DiaryRepository, MealSlotRepository, use cases,<br/>ObserveDiaryDay, ComputeWeekAverage,<br/>RemoveDiaryEntry, RestoreDiaryEntry, RemoveWater"]
    Db["db<br/>OutboxWriter, LocalDataGuard,<br/>SyncStateStore"]
    AuthP["auth<br/>AuthApi, AdminInvitesApi,<br/>AuthRepository, SessionManager, TokenStore"]
    Sync["sync<br/>SyncEngine, SyncLock, OutboxPusher,<br/>PullApplier, RequeueDeadOps, SyncApi,<br/>OutboxSyncTrigger, SyncLifecycle,<br/>ObserveSyncStatus, NetworkMonitor"]

    Diary --> Food
    Diary --> Db
    Food --> Db
    Diary --> Common
    Food --> Common
    Db --> Common
    Goals --> Common
    Goals --> Db
    Pres --> Goals
    Pres --> AuthP
    Pres --> Sett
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

`appModules()` в `androidApp/AppModule.kt` — единый список модулей для приложения и для теста графа: `sharedModule`, `androidSharedModule`, `authModule`, `syncModule`, `catalogModule`, `appModule` и `presentationModules()` (по модулю на фичу: `appUiModule`, `authUiModule`, `onboardingUiModule`, `diaryUiModule`, `foodUiModule`, `profileUiModule`). `KoinGraphTest` разрешает все определения, включая ViewModel; UI-тесты берут те же модули плюс `testPlatformModule()` (SQLite в памяти, `MockEngine`, фейки, фиксированные часы).

```mermaid
flowchart TB
    App["VytaApplication: startKoin(appModules())"]

    subgraph SM["sharedModule (commonMain)"]
        Clock["AppClock, IdGenerator (UUIDv7)"]
        Out["OutboxWriter, LocalDataGuard,<br/>SyncStateStore, SyncLock"]
        Repos["Food, Recipe, Diary,<br/>MealSlot, Profile репозитории"]
        UC["factory: use cases<br/>(в т.ч. SavePlan, ObserveCurrentPlan)"]
    end

    subgraph PM["presentationModules() (commonMain)"]
        UiApp["appUiModule: UserMessages,<br/>AppStartViewModel, AppThemeViewModel,<br/>AppActionsViewModel (отмена записи)"]
        UiFood["foodUi: ObserveFoodSearch, LoadCardItem,<br/>ObserveFavoriteIds, ObserveLoggableSlots,<br/>ObserveDayBudget, SetCatalogSharing, RemoteFoodSearch;<br/>SearchViewModel, ProductCardViewModel,<br/>ManualFoodViewModel (параметры через parametersOf)"]
        UiFeat["authUi: EmailFlowViewModel (регистрация, сброс пароля),<br/>LoginViewModel; onboardingUi: OnboardingViewModel;<br/>profileUi: ProfileViewModel, ChangePasswordViewModel"]
        UiDiary["diaryUiModule (DiaryUiModule.kt): ObserveDiaryDay,<br/>DiaryViewModel, MealEditViewModel"]
    end

    subgraph ASM["androidSharedModule (androidMain)"]
        Driver["SqlDriver → VytaDatabase"]
        Http["HttpClient (OkHttp)<br/>Bearer + single-flight refresh"]
        Tok["TokenStore (зашифрованный)"]
        Disp["диспетчеры 'db' = IO,<br/>'default' = Default"]
        Sch["SyncScheduler = WorkManager,<br/>SyncLogger"]
        Net["NetworkMonitor, SettingsStore"]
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
        Trig["OutboxSyncTrigger, SyncLifecycle,<br/>factory SyncNow, AppBootstrap"]
        Stat["factory ObserveSyncStatus (dead и parked раздельно),<br/>RetryUnsynced (только dead)"]
    end

    Cfg["appModule: ApiConfig,<br/>appVersion = VERSION_NAME + VERSION_CODE"]

    App --> SM
    App --> PM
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
    Stat --> Net
    UiApp --> UC
```

Платформенный модуль предоставляет драйвер БД, HTTP-движок, хранилище токенов, диспетчеры, планировщик и логгер синка; общие модули от платформы не зависят — iOS позже подставит свой платформенный модуль. При старте `AppBootstrap` по порядку создаёт слоты приёмов пищи по умолчанию, восстанавливает сессию и запускает `SyncLifecycle`: пока пользователь вошёл, работают триггер outbox и периодический синк. Слоты создаются и в `LocalDataGuard.onLogin` при первом входе на свежей установке, поэтому первая запись в «Обед» не падает.
