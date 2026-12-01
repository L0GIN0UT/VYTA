package app.vyta.shared.presentation.diary

import app.vyta.shared.diary.DiaryDayView
import app.vyta.shared.weight.WeightEntry
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlinx.datetime.plus

/** What the sync strip above the diary says; typed, the UI maps it to Russian text. */
sealed interface DiarySyncBanner {
    data object None : DiarySyncBanner

    /** No network: everything is kept on the phone and goes out later. Calm, nothing is lost. */
    data object Offline : DiarySyncBanner

    /** [count] changes have been waiting for a while; the user may send them now. */
    data class Unsent(
        val count: Int,
    ) : DiarySyncBanner

    /** [count] changes were refused by the server; they can be put back for another try. */
    data class Failed(
        val count: Int,
    ) : DiarySyncBanner
}

/**
 * [day] is null until the first load of the shown date. [date] always belongs to [day]. [showDetails] is the
 * "always show fibre, sugar and salt" setting.
 */
data class DiaryUiState(
    val date: LocalDate,
    val today: LocalDate,
    val day: DiaryDayView?,
    val banner: DiarySyncBanner = DiarySyncBanner.None,
    val showDetails: Boolean = false,
    /** False until the first real sync status arrived: nothing about the strip is announced before that. */
    val syncKnown: Boolean = false,
    /** The weigh-in of [date] (the diary shows the weight card on today); null when not weighed that day. */
    val weight: WeightEntry? = null,
) {
    /** Negative for the past, 0 for today. */
    val daysFromToday: Int get() = today.daysUntil(date)
    val canGoForward: Boolean get() = date < today.plusDays(MAX_DAYS_AHEAD)

    companion object {
        /** The future is only reachable for "copy to tomorrow"; planning further ahead is not a feature. */
        const val MAX_DAYS_AHEAD = 1

        fun initial(today: LocalDate) = DiaryUiState(today, today, null)
    }
}

internal fun LocalDate.plusDays(days: Int): LocalDate = plus(days, DateTimeUnit.DAY)

/** Something the snackbar can take back. */
sealed interface DiaryUndo {
    /** The exact glass that was added, not "the latest of the day". */
    data class Water(
        val entryId: String,
        val ml: Int,
    ) : DiaryUndo

    data class Repeated(
        val slotKey: String,
        val kcal: Int,
        val entryIds: List<String>,
    ) : DiaryUndo

    /** An undo handed over by the meal editor that was closed before the snackbar ran out. */
    data class FromEditor(
        val undo: MealUndo,
    ) : DiaryUndo
}

enum class DiaryFailure { WATER, REPEAT, UNDO }

sealed interface DiaryEffect {
    /** Show "done" with an "Отменить" action that sends [DiaryEvent.Undo]. */
    data class Undoable(
        val undo: DiaryUndo,
    ) : DiaryEffect

    data object NothingToRepeat : DiaryEffect

    data class Failed(
        val reason: DiaryFailure,
    ) : DiaryEffect
}

sealed interface DiaryEvent {
    data object PreviousDay : DiaryEvent

    data object NextDay : DiaryEvent

    data object GoToToday : DiaryEvent

    data class PickDate(
        val date: LocalDate,
    ) : DiaryEvent

    data object AddWater : DiaryEvent

    data class RepeatYesterday(
        val slotKey: String,
    ) : DiaryEvent

    /** "Закрыть день": the day is marked complete (synced like any other change). */
    data object CloseDay : DiaryEvent

    /** "Открыть снова". */
    data object ReopenDay : DiaryEvent

    data object SendNow : DiaryEvent

    data object RetryFailed : DiaryEvent

    data class Undo(
        val undo: DiaryUndo,
    ) : DiaryEvent
}
