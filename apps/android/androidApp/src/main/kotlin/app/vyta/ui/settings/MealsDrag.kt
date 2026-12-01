package app.vyta.ui.settings

import android.os.SystemClock
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.vyta.shared.presentation.profile.ReorderMath
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.vytaSpec

/** How much a lifted row grows: enough to read as "in the hand", not enough to cover its neighbours. */
internal const val LIFT_SCALE = 1.02f
private const val CLICK_AFTER_DRAG_MILLIS = 400L
private const val NEVER = Long.MIN_VALUE / 2
private val LiftShadow = 8.dp

/**
 * Drag-to-reorder state of the meal list. The list keeps its order while a row is held (the others only slide out of
 * its way, see [shiftOf]) and the order changes once, on the drop. [order] is what is shown: after a drop it already
 * holds the new order, so the rows do not flicker back while the change travels through the database, and it is
 * replaced by the stored order as soon as that arrives ([sync]).
 */
@Stable
@Suppress("TooManyFunctions") // one small step of the drag gesture each
class MealsDragState(
    private val gapPx: Float,
    private val now: () -> Long = SystemClock::uptimeMillis,
    private val onDropped: (key: String, toIndex: Int) -> Unit,
) {
    private val heights = mutableStateMapOf<String, Float>()
    private var pending: List<String>? by mutableStateOf(null)
    private var base: List<String> = emptyList()

    var order: List<String> by mutableStateOf(emptyList())
        private set
    var draggedKey: String? by mutableStateOf(null)
        private set
    var offset: Float by mutableFloatStateOf(0f)
        private set

    val dragging: Boolean get() = draggedKey != null

    private var endedAtMillis: Long = NEVER

    /** A drag ended an instant ago: the tap its finger-up also produces must not be taken as a click. */
    fun justDragged(): Boolean = dragging || now() - endedAtMillis < CLICK_AFTER_DRAG_MILLIS

    fun measured(key: String, height: Float) {
        heights[key] = height
    }

    /** Adopts the stored order unless it is the old one that the change we just made has not replaced yet. */
    fun sync(stored: List<String>, failed: Boolean) {
        val waiting = pending
        if (waiting != null && stored == waiting) {
            pending = null
        } else if (waiting != null && stored == base && !failed) {
            return
        } else {
            pending = null
        }
        if (!dragging) order = stored
    }

    /** A held row, for previews and tests: [order] shown, [key] lifted and carried [by] px from its place. */
    fun lift(
        order: List<String>,
        key: String,
        by: Float,
    ) {
        this.order = order
        draggedKey = key
        offset = by
    }

    fun start(key: String) {
        draggedKey = key
        offset = 0f
    }

    fun dragBy(deltaY: Float) {
        val from = fromIndex() ?: return
        val heightList = heightList()
        val top = heightList.take(from).sumOf { (it + gapPx).toDouble() }.toFloat()
        val total = heightList.sumOf { (it + gapPx).toDouble() }.toFloat() - gapPx
        // The row stays inside the list: past the first or last slot there is nothing to drop on.
        offset = (offset + deltaY).coerceIn(-top, total - top - heightList[from])
    }

    fun end() {
        val key = draggedKey ?: return
        val from = fromIndex() ?: return cancel()
        val to = ReorderMath.targetIndex(heightList(), gapPx, from, offset)
        draggedKey = null
        offset = 0f
        endedAtMillis = now()
        if (to != from) {
            base = order
            order = ReorderMath.moved(order, key, to)
            pending = order
            onDropped(key, to)
        } else {
            onDropped(key, from)
        }
    }

    fun cancel() {
        draggedKey = null
        offset = 0f
        endedAtMillis = now()
    }

    /** How far row [key] has to give way (px, positive = down) while the held row hovers over its new slot. */
    fun shiftOf(key: String): Float {
        val from = fromIndex() ?: return 0f
        val index = order.indexOf(key)
        val heightList = heightList()
        val to = ReorderMath.targetIndex(heightList, gapPx, from, offset)
        return ReorderMath.shiftOf(index, from, to, heightList, gapPx)
    }

    private fun fromIndex(): Int? = draggedKey?.let { order.indexOf(it) }?.takeIf { it >= 0 }

    private fun heightList(): List<Float> = order.map { heights[it] ?: 0f }
}

/**
 * Everything a row of the list needs to be draggable: it reports its height, the held row follows the finger 1:1 and
 * is lifted (scale + shadow, drawn above its neighbours), the others glide aside on a critically damped spring.
 */
@Composable
internal fun Modifier.draggableRow(state: MealsDragState, key: String): Modifier {
    val held = state.draggedKey == key
    val shift by animateFloatAsState(
        targetValue = if (state.dragging && !held) state.shiftOf(key) else 0f,
        animationSpec = vytaSpec(),
        label = "meal-row-shift",
    )
    return this
        .zIndex(if (held) 1f else 0f)
        .onGloballyPositioned { state.measured(key, it.size.height.toFloat()) }
        .graphicsLayer {
            translationY = if (held) state.offset else shift
            if (held) {
                scaleX = LIFT_SCALE
                scaleY = LIFT_SCALE
            }
        }.let { if (held) it.shadow(LiftShadow, VytaShapes.Button) else it }
}

/** The drag of a row by its handle: long press lifts it, moving the finger carries it, lifting it drops it. */
internal fun Modifier.dragHandle(state: MealsDragState, key: String): Modifier =
    pointerInput(key) {
        detectDragGesturesAfterLongPress(
            onDragStart = { state.start(key) },
            onDrag = { change, amount ->
                change.consume()
                state.dragBy(amount.y)
            },
            onDragEnd = { state.end() },
            onDragCancel = { state.cancel() },
        )
    }
