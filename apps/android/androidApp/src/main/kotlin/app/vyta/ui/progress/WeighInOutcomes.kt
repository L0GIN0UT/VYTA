package app.vyta.ui.progress

import app.vyta.shared.common.DomainResult
import app.vyta.shared.presentation.progress.UndoWeighInDelete
import app.vyta.shared.presentation.progress.WeighInUndo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

/**
 * What the weigh-in sheet leaves behind for the screen under it. The sheet is its own destination and closes at
 * once, so a deleted weigh-in is handed over here and the screen that becomes visible again offers "Отменить".
 * One consumer at a time (the visible screen); buffered, so an outcome posted while nobody listens is delivered once.
 *
 * The undo runs in [scope], which outlives every screen: leaving the screen right after "Отменить" must not drop the
 * write. A failure comes back as an effect on [undoFailed].
 */
class WeighInOutcomes(
    private val scope: CoroutineScope,
    private val undoDelete: UndoWeighInDelete,
) {
    private val deletedChannel = Channel<WeighInUndo>(Channel.BUFFERED)
    private val failedChannel = Channel<Unit>(Channel.BUFFERED)

    val deleted: Flow<WeighInUndo> = deletedChannel.receiveAsFlow()
    val undoFailed: Flow<Unit> = failedChannel.receiveAsFlow()

    fun postDeleted(undo: WeighInUndo) {
        deletedChannel.trySend(undo)
    }

    fun undo(undo: WeighInUndo) {
        scope.launch {
            if (undoDelete(undo) is DomainResult.Failure) failedChannel.trySend(Unit)
        }
    }
}
