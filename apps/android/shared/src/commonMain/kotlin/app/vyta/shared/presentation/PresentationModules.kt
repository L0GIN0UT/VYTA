package app.vyta.shared.presentation

import app.vyta.shared.food.LoadCardItem
import app.vyta.shared.food.ObserveDayBudget
import app.vyta.shared.food.ObserveFavoriteIds
import app.vyta.shared.food.ObserveFoodSearch
import app.vyta.shared.food.ObserveLoggableSlots
import app.vyta.shared.presentation.app.AppActionsViewModel
import app.vyta.shared.presentation.app.AppStartViewModel
import app.vyta.shared.presentation.app.AppThemeViewModel
import app.vyta.shared.presentation.food.ManualFoodViewModel
import app.vyta.shared.presentation.food.ProductCardViewModel
import app.vyta.shared.presentation.food.SearchViewModel
import org.koin.core.module.Module
import org.koin.core.module.dsl.viewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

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
val authUiModule = module { }
val onboardingUiModule = module { }
val diaryUiModule = module { }
val foodUiModule =
    module {
        factory { ObserveFoodSearch(get(), get(), get()) }
        factory { LoadCardItem(get(), get(), get()) }
        factory { ObserveFavoriteIds(get()) }
        factory { ObserveLoggableSlots(get()) }
        factory { ObserveDayBudget(get(), get()) }
        viewModel { params -> SearchViewModel(params.get(), get(), get(), get()) }
        viewModel { params ->
            ProductCardViewModel(params.get(), get(), get(), get(), get(), get(), get(), get(), get(), get())
        }
        viewModel { params -> ManualFoodViewModel(params.get(), get(), get()) }
    }
val profileUiModule = module { }

fun presentationModules(): List<Module> =
    listOf(appUiModule, authUiModule, onboardingUiModule, diaryUiModule, foodUiModule, profileUiModule)
