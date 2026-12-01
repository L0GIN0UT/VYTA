package app.vyta.shared.presentation.progress

import app.vyta.shared.common.DomainResult
import app.vyta.shared.goals.InsufficientReason
import app.vyta.shared.goals.SavedPlan
import app.vyta.shared.weight.AcceptedNorm
import app.vyta.shared.weight.NormSuggestion
import app.vyta.shared.weight.NormSuggestionState
import kotlinx.coroutines.flow.Flow
import kotlinx.datetime.LocalDate

/** What the new-norm card shows. The text is chosen by the UI; everything here is typed data. */
sealed interface NormCardUi {
    /** Not computed yet. */
    data object Loading : NormCardUi

    /** Nothing to say: no plan yet, or the inputs were unusable. */
    data object Hidden : NormCardUi

    /**
     * A proposal to accept or keep. [eatenTodayKcal] is what was eaten today, for the "Останется N из M" line
     * ([remainingAfterKcal] = proposed norm - eaten, negative when already over it); null when unknown.
     */
    data class Proposal(
        val suggestion: NormSuggestion,
        val eatenTodayKcal: Int?,
    ) : NormCardUi {
        val remainingAfterKcal: Int? get() = eatenTodayKcal?.let { suggestion.proposedKcal - it }
    }

    /** Not enough data yet: [reason] carries the numbers ("Нужно 4 взвешивания за 2 недели — сейчас 2"). */
    data class Insufficient(
        val reason: InsufficientReason,
        /** The length of the window the check looks at, from the domain configuration. */
        val windowDays: Int,
    ) : NormCardUi

    /** The norm was set or reviewed recently; the next check is on [dueOn]. */
    data class NextCheck(
        val dueOn: LocalDate,
    ) : NormCardUi

    /** The data confirms the norm [normKcal]; checked on [checkedOn], the next check is [nextCheckOn]. */
    data class Fine(
        val normKcal: Int,
        val checkedOn: LocalDate,
        val nextCheckOn: LocalDate,
    ) : NormCardUi
}

/** A calm notice above the card. */
enum class NormNotice {
    /** The plan changed while the card was open: the proposal was recalculated ("Норма успела измениться"). */
    STALE_RECOMPUTED,
}

data class NormSuggestionUiState(
    val card: NormCardUi = NormCardUi.Loading,
    val accepting: Boolean = false,
    /** The confirmation sheet for a norm below the calorie floor is open. */
    val belowFloorOpen: Boolean = false,
    /** The "Подробнее" sheet is open. */
    val detailsOpen: Boolean = false,
    val notice: NormNotice? = null,
) {
    /**
     * The diary shows the card for a proposal only, and only on today's page: quiet lines (not enough data, next
     * check, fine) belong to the progress screen.
     */
    fun diaryProposal(viewingToday: Boolean): NormCardUi.Proposal? =
        (card as? NormCardUi.Proposal)?.takeIf { viewingToday }
}

enum class NormFailure { ACCEPT, UNDO, UNDO_STALE }

sealed interface NormEvent {
    /** "Принять": the proposed norm (the floor-respecting one). */
    data object Accept : NormEvent

    /** "Поставить 1 420…": opens the confirmation sheet; nothing is saved yet. */
    data object OpenBelowFloor : NormEvent

    data object CloseBelowFloor : NormEvent

    /** The explicit confirmation: saves the calculated norm under the floor. */
    data object ConfirmBelowFloor : NormEvent

    /** "Оставить": keep the current norm; the next check is in a week. */
    data object Keep : NormEvent

    /** "Отменить" in the snackbar after an accept. */
    data class Undo(
        val accepted: AcceptedNorm,
    ) : NormEvent

    data object OpenDetails : NormEvent

    data object CloseDetails : NormEvent

    data object DismissNotice : NormEvent
}

sealed interface NormEffect {
    /** "Норма [kcal] ккал — с сегодняшнего дня · Отменить": offer [undo] for about ten seconds. */
    data class Accepted(
        val kcal: Int,
        val belowFloor: Boolean,
        val undo: AcceptedNorm,
    ) : NormEffect

    /** "Оставили: следующая проверка [nextCheck]". No undo. */
    data class Kept(
        val nextCheck: LocalDate,
    ) : NormEffect

    data object UndoDone : NormEffect

    data class Failed(
        val reason: NormFailure,
    ) : NormEffect
}

/** Confirmed kcal of a day as a live value; the card needs it for the "Останется N из M" line to follow the diary. */
fun interface EatenOn {
    fun observe(date: LocalDate): Flow<Int>
}

/** The domain side of the card, behind an interface so the view model is tested without a database. */
interface NormSuggestionGateway {
    suspend fun current(): NormSuggestionState

    suspend fun accept(suggestion: NormSuggestion, allowBelowFloor: Boolean): DomainResult<AcceptedNorm>

    suspend fun undo(accepted: AcceptedNorm): DomainResult<SavedPlan>

    /** Keeps the current norm and returns the date of the next check. */
    suspend fun keep(): LocalDate
}
