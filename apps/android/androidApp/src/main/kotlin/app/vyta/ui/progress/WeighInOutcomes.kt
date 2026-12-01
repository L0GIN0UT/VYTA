package app.vyta.ui.progress

import app.vyta.shared.presentation.progress.WeighInUndo
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow

/**
 * What the weigh-in sheet leaves behind for the screen under it. The sheet is its own destination and closes at
 * once, so a deleted weigh-in is handed over here and the screen that becomes visible again offers "Отменить".
 * One consumer at a time (the visible screen); buffered, so an outcome posted while nobody listens is delivered once.
 */
class WeighInOutcomes {
    private val channel = Channel<WeighInUndo>(Channel.BUFFERED)

    val deleted: Flow<WeighInUndo> = channel.receiveAsFlow()

    fun postDeleted(undo: WeighInUndo) {
        channel.trySend(undo)
    }
}
