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
)

data class SlotChoice(
    val key: String,
    /** Stored name; null for a slot that is not known locally. */
    val name: String?,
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
    /** "Copy to tomorrow" is offered only on days other than tomorrow and only until the copy is undone or kept. */
    val canCopyToTomorrow: Boolean = false,
    /** The row whose typed value was outside the allowed range and was clamped (the UI says what is allowed). */
    val rangeHintEntryId: String? = null,
    /** The day that "copy to tomorrow" copies to (always the day after today). */
    val tomorrow: LocalDate = date,
)

sealed interface MealUndo {
    /** [entry] is the deleted row; undo restores it as a new row. */
    data class Deleted(
        val entry: DiaryEntry,
        val name: String?,
    ) : MealUndo

    data class Copied(
        val entryIds: List<String>,
        val target: LocalDate,
    ) : MealUndo

    /** An item moved to [toSlotName] (null: a slot without a local name); undo puts it back into [fromSlot]. */
    data class Moved(
        val entryId: String,
        val fromSlot: String,
        val toSlotName: String?,
    ) : MealUndo
}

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

    data object CopyToTomorrow : MealEditEvent

    data class Undo(
        val undo: MealUndo,
    ) : MealEditEvent

    data object Done : MealEditEvent
}
