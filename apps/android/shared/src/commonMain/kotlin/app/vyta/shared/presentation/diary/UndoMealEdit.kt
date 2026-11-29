package app.vyta.shared.presentation.diary

import app.vyta.shared.common.DomainResult
import app.vyta.shared.diary.DeleteDiaryEntry
import app.vyta.shared.diary.RestoreDiaryEntry
import app.vyta.shared.diary.UpdateDiaryEntry
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow

/** Takes back one editor action; shared by the editor and by the diary that inherits its undo when it closes. */
class UndoMealEdit(
    private val restore: RestoreDiaryEntry,
    private val delete: DeleteDiaryEntry,
    private val update: UpdateDiaryEntry,
) {
    /** True when the action was taken back. */
    suspend operator fun invoke(undo: MealUndo): Boolean =
        when (undo) {
            is MealUndo.Deleted -> restore(undo.entry) is DomainResult.Success
            is MealUndo.Copied -> undo.entryIds.map { delete(it) }.none { it is DomainResult.Failure }
            is MealUndo.Moved -> update(undo.entryId, mealSlot = undo.fromSlot) is DomainResult.Success
        }
}

/** An editor undo on its way to the diary, with the time it was offered (epoch millis). */
data class HandedUndo(
    val undo: MealUndo,
    val offeredAtMillis: Long,
)

/**
 * Carries an editor undo to the diary when the editor is closed while its snackbar is still alive, so "Удалено ·
 * Отменить" does not vanish with the screen. Buffered: the diary below the editor is not collecting until it is
 * visible again.
 */
class DiaryHandoff {
    private val channel = Channel<HandedUndo>(Channel.BUFFERED)

    val undos: Flow<HandedUndo> = channel.receiveAsFlow()

    /** [offeredAtMillis]: when the editor offered it; the diary drops it after [UNDO_WINDOW_MILLIS]. */
    fun post(undo: MealUndo, offeredAtMillis: Long) {
        channel.trySend(HandedUndo(undo, offeredAtMillis))
    }

    companion object {
        /** About as long as a long snackbar stays on screen. */
        const val UNDO_WINDOW_MILLIS = 10_000L
    }
}
