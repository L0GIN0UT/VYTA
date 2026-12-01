package app.vyta.shared.presentation

import app.vyta.shared.DefaultDispatcher
import app.vyta.shared.account.AccountPasswordApi
import app.vyta.shared.account.AccountPasswordRepository
import app.vyta.shared.account.DefaultAccountPasswordRepository
import app.vyta.shared.account.KtorAccountPasswordApi
import app.vyta.shared.auth.ApiConfig
import app.vyta.shared.auth.SessionManager
import app.vyta.shared.catalog.LookupBarcode
import app.vyta.shared.catalog.RemoteFoodSearch
import app.vyta.shared.db.LocalDataGuard
import app.vyta.shared.diary.MealSlotRepository
import app.vyta.shared.diary.ObserveDay
import app.vyta.shared.diary.ObserveLastPortions
import app.vyta.shared.food.FoodRepository
import app.vyta.shared.food.LoadCardItem
import app.vyta.shared.food.ObserveDayBudget
import app.vyta.shared.food.ObserveFavoriteIds
import app.vyta.shared.food.ObserveFoodSearch
import app.vyta.shared.food.ObserveLoggableSlots
import app.vyta.shared.food.SetCatalogSharing
import app.vyta.shared.goals.ProfileRepository
import app.vyta.shared.presentation.app.AppActionsViewModel
import app.vyta.shared.presentation.app.AppStartViewModel
import app.vyta.shared.presentation.app.AppThemeViewModel
import app.vyta.shared.presentation.auth.EmailFlowKind
import app.vyta.shared.presentation.auth.EmailFlowViewModel
import app.vyta.shared.presentation.auth.LoginViewModel
import app.vyta.shared.presentation.food.ManualFoodViewModel
import app.vyta.shared.presentation.food.ProductCardViewModel
import app.vyta.shared.presentation.food.SearchLogging
import app.vyta.shared.presentation.food.SearchViewModel
import app.vyta.shared.presentation.onboarding.OnboardingViewModel
import app.vyta.shared.presentation.profile.ChangePasswordViewModel
import app.vyta.shared.presentation.profile.DefaultProfileSync
import app.vyta.shared.presentation.profile.ProfileSync
import app.vyta.shared.presentation.profile.ProfileViewModel
import app.vyta.shared.presentation.progress.DefaultNormSuggestionGateway
import app.vyta.shared.presentation.progress.EatenOn
import app.vyta.shared.presentation.progress.NormSuggestionGateway
import app.vyta.shared.presentation.progress.NormSuggestionViewModel
import app.vyta.shared.presentation.progress.ProgressViewModel
import app.vyta.shared.presentation.progress.UndoWeighInDelete
import app.vyta.shared.presentation.progress.WeighInArgs
import app.vyta.shared.presentation.progress.WeighInSheetViewModel
import app.vyta.shared.presentation.scanner.ScannerViewModel
import app.vyta.shared.sync.AppScope
import app.vyta.shared.sync.NetworkMonitor
import io.ktor.client.HttpClient
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.koin.core.module.Module
import org.koin.core.module.dsl.viewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module
import kotlin.math.roundToInt

/** App-wide presentation objects: the root routing state and the user-message mailbox. */
val appUiModule =
    module {
        single { UserMessages(get()) }
        viewModelOf(::AppStartViewModel)
        viewModelOf(::AppThemeViewModel)
        viewModelOf(::AppActionsViewModel)
    }

// One module per feature so each feature slice only touches its own file; the feature ViewModels are added
// there. Screens receive navigation arguments through Koin `parametersOf`, built from the typed routes.
val authUiModule =
    module {
        viewModel { (kind: EmailFlowKind) -> EmailFlowViewModel(kind, get(), get(), get(), get()) }
        viewModelOf(::LoginViewModel)
    }

val onboardingUiModule =
    module {
        viewModel { OnboardingViewModel(get(), get(), get(), get()) }
    }

// diaryUiModule lives in DiaryUiModule.kt (diary slice).
// diaryUiModule lives in DiaryUiModule.kt (diary slice).
val foodUiModule =
    module {
        factory { ObserveFoodSearch(get(), get(), get()) }
        factory { LoadCardItem(get(), get(), get()) }
        factory { ObserveFavoriteIds(get()) }
        factory { ObserveLoggableSlots(get()) }
        factory { ObserveDayBudget(get(), get()) }
        factory { ObserveLastPortions(get(), get()) }
        viewModel { params ->
            SearchViewModel(
                params.get(),
                get(),
                get(),
                get(),
                get<RemoteFoodSearch>(),
                get<NetworkMonitor>().isOnline,
                SearchLogging(get(), get(), get(), get(), get()),
            )
        }
        viewModel { params ->
            val foods = get<FoodRepository>()
            ProductCardViewModel(
                params.get(),
                get(),
                get(),
                get(),
                foods::observeHasUnsentChanges,
                get(),
                get(),
                get(),
                get(),
                get(),
                get(),
                get<SetCatalogSharing>(),
                get<LocalDataGuard>()::ownerUserId,
            )
        }
        viewModel { params -> ManualFoodViewModel(params.get(), get(), get(), get()) }
    }
val scannerUiModule =
    module {
        viewModel { params ->
            val lookup = get<LookupBarcode>()
            ScannerViewModel(
                args = params.get(),
                clock = get(),
                lookup = { gtin14 -> lookup(gtin14) },
                loadItem = get(),
                observeFavoriteIds = get(),
                observeSlots = get(),
                observeBudget = get(),
                addEntry = get(),
                messages = get(),
                settings = get(),
                isOnline = get<NetworkMonitor>().isOnline,
                ownerOf = get<LocalDataGuard>()::ownerUserId,
            )
        }
    }
val profileUiModule =
    module {
        single<AccountPasswordApi> { KtorAccountPasswordApi(get<HttpClient>(), get<ApiConfig>()) }
        single<AccountPasswordRepository> {
            DefaultAccountPasswordRepository(get(), get<SessionManager>(), get(), get(), get())
        }
        factory<ProfileSync> { DefaultProfileSync(get(), get(), get()) }
        viewModel {
            ProfileViewModel(
                get(),
                get(),
                get(),
                get(),
                get<MealSlotRepository>().observeSlots(),
                get<ProfileRepository>().observePlans(),
                get(),
                get(),
                get(),
                get(AppScope),
            )
        }
        viewModelOf(::ChangePasswordViewModel)
    }

/** Progress screen, weigh-in sheet and the new-norm card (shared by the diary and the progress screen). */
val progressUiModule =
    module {
        factory<NormSuggestionGateway> { DefaultNormSuggestionGateway(get(), get(), get(), get(), get()) }
        viewModel { ProgressViewModel(get(), get(), get(), get(), get(DefaultDispatcher)) }
        factory { UndoWeighInDelete(get()) }
        viewModel { (args: WeighInArgs) -> WeighInSheetViewModel(args.date, get(), get(), get(), get(), get()) }
        factory {
            val day = get<ObserveDay>()
            EatenOn { date -> day(date).map { it.totals.kcal.roundToInt() } }
        }
        viewModel { NormSuggestionViewModel(get(), get(), get(), get(), get()) }
    }

fun presentationModules(): List<Module> =
    listOf(
        appUiModule,
        authUiModule,
        onboardingUiModule,
        diaryUiModule,
        foodUiModule,
        scannerUiModule,
        profileUiModule,
        settingsUiModule,
        progressUiModule,
    )
