package app.vyta.shared.presentation

import app.vyta.shared.account.AccountDataApi
import app.vyta.shared.account.AccountDataRepository
import app.vyta.shared.account.DefaultAccountDataRepository
import app.vyta.shared.account.KtorAccountDataApi
import app.vyta.shared.auth.ApiConfig
import app.vyta.shared.presentation.goal.EditAboutViewModel
import app.vyta.shared.presentation.goal.EditGoalViewModel
import app.vyta.shared.presentation.profile.DeleteAccountViewModel
import app.vyta.shared.presentation.profile.ExportViewModel
import app.vyta.shared.presentation.profile.MealSlotsSettingsViewModel
import app.vyta.shared.presentation.profile.ProteinSheetViewModel
import app.vyta.shared.presentation.profile.RemindersViewModel
import app.vyta.shared.presentation.profile.WaterSheetViewModel
import app.vyta.shared.reminders.DecideReminder
import app.vyta.shared.reminders.KeepRemindersInSync
import app.vyta.shared.reminders.NoWeighInLog
import app.vyta.shared.reminders.WeighInLog
import app.vyta.shared.sync.NetworkMonitor
import io.ktor.client.HttpClient
import org.koin.core.module.dsl.viewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

/** Goal editing, nutrition sheets, meal list, reminders, export and deletion: the profile's sub-screens. */
val settingsUiModule =
    module {
        viewModelOf(::EditGoalViewModel)
        viewModelOf(::EditAboutViewModel)
        viewModelOf(::ProteinSheetViewModel)
        viewModelOf(::WaterSheetViewModel)
        viewModelOf(::MealSlotsSettingsViewModel)
        viewModelOf(::RemindersViewModel)
        single<AccountDataApi> { KtorAccountDataApi(get<HttpClient>(), get<ApiConfig>()) }
        single<AccountDataRepository> { DefaultAccountDataRepository(get(), get(), get()) }
        viewModelOf(::ExportViewModel)
        viewModel { DeleteAccountViewModel(get(), get<NetworkMonitor>().isOnline) }
        single<WeighInLog> { NoWeighInLog }
        factory { DecideReminder(get(), get(), get(), get(), get()) }
        factory { KeepRemindersInSync(get(), get(), get()) }
    }
