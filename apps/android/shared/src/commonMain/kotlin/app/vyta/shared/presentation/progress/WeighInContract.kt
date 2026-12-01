package app.vyta.shared.presentation.progress

import app.vyta.shared.goals.BodyProfile
import app.vyta.shared.weight.WeightEntry
import kotlinx.datetime.LocalDate

/** Which quick date is selected; [OTHER] is any picked day. */
enum class DateChoice { TODAY, YESTERDAY, OTHER }

/** Where the number in the stepper came from before the user touched it. */
enum class WeightPrefill {
    /** The weigh-in already stored for the chosen day (the sheet edits it). */
    EXISTING,

    /** The most recent weigh-in. */
    LAST_WEIGH_IN,

    /** The weight of the profile (first weigh-in); only a suggestion, nothing is saved automatically. */
    PROFILE,

    /** Nothing to suggest: the user types the number. */
    NONE,
}

/** What saving does to the trend line, in the user's terms (the trend, not the raw scale value). */
sealed interface TrendConsequence {
    /** No valid weight yet. */
    data object None : TrendConsequence

    /** The very first weigh-in: the trend starts at [weightKg]. */
    data class Starts(
        val weightKg: Double,
    ) : TrendConsequence

    /** The trend moves from [fromKg] to [toKg] (both to 0,1 kg, and different at that precision). */
    data class Moves(
        val fromKg: Double,
        val toKg: Double,
    ) : TrendConsequence

    /** The trend stays at [trendKg] at display precision. */
    data class Unchanged(
        val trendKg: Double,
    ) : TrendConsequence
}

/** The quieter second line under the consequence. */
sealed interface SecondaryLine {
    /** The chosen day already has a weigh-in: saving replaces [oldKg]. */
    data class Replaces(
        val oldKg: Double,
    ) : SecondaryLine

    /** Raw difference from the previous weigh-in [lastKg] of [lastDate] (positive = heavier). */
    data class DiffFromLast(
        val deltaKg: Double,
        val lastKg: Double,
        val lastDate: LocalDate,
    ) : SecondaryLine
}

/** A jump over [JUMP_CONFIRM_KG] from the neighbouring weigh-in: asks once more. */
data class JumpWarning(
    val referenceKg: Double,
    val deltaKg: Double,
)

/** Navigation argument of the weigh-in sheet: the day to edit, or null for today. */
data class WeighInArgs(
    val date: LocalDate?,
)

enum class WeighInError { INVALID_DATE, SAVE_FAILED, DELETE_FAILED }

data class WeighInUiState(
    val loading: Boolean = true,
    val today: LocalDate,
    val date: LocalDate,
    val dateChoice: DateChoice = DateChoice.TODAY,
    /** The valid weight (0,1 kg) or null while nothing valid is entered. */
    val weightKg: Double? = null,
    val prefill: WeightPrefill = WeightPrefill.NONE,
    /** The stored weigh-in of [date]; saving replaces it and deleting removes it. */
    val existing: WeightEntry? = null,
    val consequence: TrendConsequence = TrendConsequence.None,
    val secondary: SecondaryLine? = null,
    val jumpWarning: JumpWarning? = null,
    val saving: Boolean = false,
    /** A delete is in flight (or done and the sheet is closing): Delete and Save are off, a second tap does nothing. */
    val deleting: Boolean = false,
    val error: WeighInError? = null,
) {
    val isEdit: Boolean get() = existing != null
    val canIncrease: Boolean get() = weightKg != null && weightKg < MAX_KG
    val canDecrease: Boolean get() = weightKg != null && weightKg > MIN_KG
    val canSave: Boolean get() = !loading && !saving && !deleting && weightKg != null
    val canGoToToday: Boolean get() = date != today

    companion object {
        const val MIN_KG = BodyProfile.MIN_WEIGHT_KG
        const val MAX_KG = BodyProfile.MAX_WEIGHT_KG
        const val STEP_KG = 0.1
    }
}

sealed interface WeighInEvent {
    data object SelectToday : WeighInEvent

    data object SelectYesterday : WeighInEvent

    data class PickDate(
        val date: LocalDate,
    ) : WeighInEvent

    data object Increase : WeighInEvent

    data object Decrease : WeighInEvent

    /** A number typed into the stepper: rounded to 0,1 kg and kept inside 30..300 kg, like the stepper itself. */
    data class Typed(
        val kg: Double,
    ) : WeighInEvent

    data object Save : WeighInEvent

    /** "Да, [weight]": the second confirmation of a big jump. */
    data object ConfirmJump : WeighInEvent

    data object DismissJump : WeighInEvent

    data object Delete : WeighInEvent
}

sealed interface WeighInEffect {
    /** Saved: close the sheet. [replacedKg] is the value that was there before, if any. */
    data class Saved(
        val entry: WeightEntry,
        val replacedKg: Double?,
    ) : WeighInEffect

    /** Deleted: close the sheet and offer "Отменить" with [undo] (handled by the screen's view model). */
    data class Deleted(
        val undo: WeighInUndo,
    ) : WeighInEffect
}

/** "Отменить" after a deleted weigh-in: re-logs the exact old value; the date and range rules of the weigh-in apply. */
class UndoWeighInDelete(
    private val logWeight: app.vyta.shared.weight.LogWeight,
) {
    suspend operator fun invoke(
        undo: WeighInUndo,
    ): app.vyta.shared.common.DomainResult<app.vyta.shared.weight.WeightEntry> = logWeight(undo.date, undo.weightKg)
}
