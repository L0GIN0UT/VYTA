package app.vyta.shared.presentation.diary

import app.vyta.shared.diary.DetailSums
import app.vyta.shared.diary.DiaryEntry
import app.vyta.shared.diary.DiaryItem
import app.vyta.shared.diary.MacroSums
import kotlinx.datetime.LocalDate

/** One row of the editor: the item as currently shown (with a pending, not yet saved portion applied). */
data class MealEditItem(
    val item: DiaryItem,
    val canDecrement: Boolean,
    val canIncrement: Boolean,
    /** Allowed range of a typed value, in the unit the row shows (grams or units). */
    val minValue: Double,
    val maxValue: Double,
    /**
     * A typed value outside [minValue]..[maxValue]. It is shown as typed, with the allowed range, and is not saved;
     * [item] keeps the last valid portion.
     */
    val invalidValue: Double? = null,
)

data class SlotChoice(
    val key: String,
    /** Stored name; null for a slot that is not known locally. */
    val name: String?,
    /** What the meal already holds, so the move sheet can say "486 ккал" or "пока пусто". */
    val kcal: Int = 0,
    val isEmpty: Boolean = true,
)

data class MealEditUiState(
    val date: LocalDate,
    val slotKey: String,
    val loaded: Boolean = false,
    val slotName: String? = null,
    val items: List<MealEditItem> = emptyList(),
    /** Sums of what is shown, so the header follows every tap on the steppers before anything is saved. */
    val sums: MacroSums = MacroSums(0.0, 0.0, 0.0, 0.0),
    /** Fibre, sugar and salt of what is shown; the UI shows them when the "details" setting is on. */
    val details: DetailSums = DetailSums.EMPTY,
    val showDetails: Boolean = false,
    val firstMinute: Int? = null,
    /** Slots an item can be moved to (the current one excluded). */
    val moveTargets: List<SlotChoice> = emptyList(),
    /** The item whose "move to" sheet is open. */
    val movingEntryId: String? = null,
    /** The day of the meal, to name it in the header ("сегодня, 29 ноября"). */
    val today: LocalDate = date,
    /** Calories left in the day's plan with what is shown here applied; null when there is no plan. */
    val remainingKcal: Int? = null,
    /** Calories of the whole day with what is shown here applied. */
    val dayKcal: Int = 0,
)

sealed interface MealUndo {
    /** [entry] is the deleted row; undo restores it as a new row. */
    data class Deleted(
        val entry: DiaryEntry,
        val name: String?,
    ) : MealUndo

    /** An item moved to [toSlotName] (null: a slot without a local name); undo puts it back into [fromSlot]. */
    data class Moved(
        val entryId: String,
        val fromSlot: String,
        val toSlotName: String?,
    ) : MealUndo
}

/** True when a typed value is waiting to be corrected; the editor does not close until then. */
val MealEditUiState.hasInvalidValue: Boolean get() = items.any { it.invalidValue != null }

sealed interface MealEditEffect {
    data class Undoable(
        val undo: MealUndo,
    ) : MealEditEffect

    data object ActionFailed : MealEditEffect
}

sealed interface MealEditEvent {
    data class Step(
        val entryId: String,
        val up: Boolean,
    ) : MealEditEvent

    /** A number typed into the row: grams, or units for a household unit. */
    data class SetValue(
        val entryId: String,
        val value: Double,
    ) : MealEditEvent

    data class Delete(
        val entryId: String,
    ) : MealEditEvent

    data class OpenMove(
        val entryId: String,
    ) : MealEditEvent

    data object DismissMove : MealEditEvent

    data class MoveTo(
        val slotKey: String,
    ) : MealEditEvent

    data class Undo(
        val undo: MealUndo,
    ) : MealEditEvent

    data object Done : MealEditEvent
}
