package app.vyta.shared.presentation

import app.vyta.shared.diary.ComputeWeekAverage
import app.vyta.shared.diary.ObserveDiaryDay
import app.vyta.shared.diary.RemoveDiaryEntry
import app.vyta.shared.diary.RemoveWater
import app.vyta.shared.diary.RestoreDiaryEntry
import app.vyta.shared.presentation.diary.CopyToArgs
import app.vyta.shared.presentation.diary.CopyToViewModel
import app.vyta.shared.presentation.diary.DiaryActions
import app.vyta.shared.presentation.diary.DiaryHandoff
import app.vyta.shared.presentation.diary.DiarySync
import app.vyta.shared.presentation.diary.DiaryViewModel
import app.vyta.shared.presentation.diary.MealEditActions
import app.vyta.shared.presentation.diary.MealEditViewModel
import app.vyta.shared.presentation.diary.UndoMealEdit
import app.vyta.shared.sync.AppScope
import app.vyta.shared.sync.SyncScheduler
import kotlinx.datetime.LocalDate
import org.koin.core.module.dsl.viewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

/** Diary and meal editor: read model, use cases that only the diary needs, and the two ViewModels. */
val diaryUiModule =
    module {
        factory { ComputeWeekAverage(get()) }
        factory { ObserveDiaryDay(get(), get(), get(), get(), get(), get(), get()) }
        factory { RemoveDiaryEntry(get()) }
        factory { RestoreDiaryEntry(get(), get(), get()) }
        factory { RemoveWater(get()) }
        factory { UndoMealEdit(get(), get(), get()) }
        single { DiaryHandoff() }
        factory { DiaryActions(get(), get(), get(), get(), get(), get()) }
        factory {
            // "Send now" asks the scheduler like every other trigger: one path to the engine, no second caller.
            val scheduler = get<SyncScheduler>()
            DiarySync(status = get(), retry = get(), sendNow = { scheduler.requestSync() })
        }
        factory { MealEditActions(get(), get(), get(), get()) }
        viewModelOf(::DiaryViewModel)
        viewModel { (args: CopyToArgs) -> CopyToViewModel(args, get(), get(), get(), get(), get()) }
        // Arguments come from the typed route: the day and the meal slot being edited.
        viewModel { (date: LocalDate, slotKey: String) ->
            MealEditViewModel(date, slotKey, get(), get(), get(), get(AppScope), get(), get())
        }
    }
