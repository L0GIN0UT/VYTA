package app.vyta.ui.settings

import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.vyta.shared.presentation.profile.ReorderMath
import app.vyta.ui.theme.VytaMotion
import app.vyta.ui.theme.VytaShapes
import app.vyta.ui.theme.VytaTheme
import app.vyta.ui.theme.vytaSpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

/** How much a lifted row grows: enough to read as "in the hand", not enough to cover its neighbours. */
internal const val LIFT_SCALE = 1.02f
private const val CLICK_AFTER_DRAG_MILLIS = 400L
private const val NEVER = Long.MIN_VALUE / 2
private val LiftShadow = 8.dp
private val LiftBorder = 1.5.dp

/**
 * Drag-to-reorder state of the meal list. The list keeps its order while a row is held (the others only slide out of
 * its way, see [shiftOf]) and the order changes once, on the drop. [order] is what is shown: after a drop it already
 * holds the new order, so the rows do not flicker back while the change travels through the database, and it is
 * replaced by the stored order as soon as that arrives ([sync]).
 *
 * Every row has one [settleOf] animatable: its visual offset from the slot it is laid out in. On a drop the offsets are
 * rewritten in the same frame as the order (what a row was displaced by becomes "how far it still has to travel"), so
 * no neighbour jumps; then they spring to zero.
 */
@Stable
@Suppress("TooManyFunctions") // one small step of the drag gesture each
class MealsDragState(
    private val gapPx: Float,
    private val scope: CoroutineScope,
    private val now: () -> Long = SystemClock::uptimeMillis,
    private val onDropped: (key: String, toIndex: Int) -> Unit,
) {
    private val heights = mutableStateMapOf<String, Float>()
    private val settle = mutableMapOf<String, Animatable<Float, AnimationVector1D>>()
    private var pending: List<String>? by mutableStateOf(null)
    private var base: List<String> = emptyList()

    /** The spring of the settling rows; the composition sets it from the system's animation setting. */
    var motion: AnimationSpec<Float> = VytaMotion.standard()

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

    /** The row's visual offset from the slot it is laid out in (px, positive = down) while it is not held. */
    fun settleOf(key: String): Animatable<Float, AnimationVector1D> = settle.getOrPut(key) { Animatable(0f) }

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
        val top = ReorderMath.slotTop(heightList, gapPx, from)
        val bottom = heightList.sumOf { (it + gapPx).toDouble() }.toFloat() - gapPx
        // The row stays inside the list: past the first or last slot there is nothing to drop on.
        offset = (offset + deltaY).coerceIn(-top, bottom - top - heightList[from])
    }

    /** The finger lifted: drops the row on the slot it hovers over; on its own slot nothing is reported. */
    fun end() {
        val key = draggedKey ?: return
        val from = fromIndex() ?: return cancel()
        val oldHeights = heightList()
        val to = ReorderMath.targetIndex(oldHeights, gapPx, from, offset)
        // Before anything moves: what each neighbour is still displaced by, and where the held row was let go.
        val residual = order.associateWith { if (it == key) 0f else settleOf(it).value - shiftOf(it) }
        val released = offset
        endedAtMillis = now()
        draggedKey = null
        offset = 0f
        if (to == from) {
            settleAll(residual = residual, held = key, heldFrom = released)
            return
        }
        val newOrder = ReorderMath.moved(order, key, to)
        val newHeights = newOrder.map { heights[it] ?: 0f }
        val slotChange = ReorderMath.slotTop(newHeights, gapPx, to) - ReorderMath.slotTop(oldHeights, gapPx, from)
        base = order
        order = newOrder
        pending = newOrder
        settleAll(residual = residual, held = key, heldFrom = released - slotChange)
        onDropped(key, to)
    }

    fun cancel() {
        val key = draggedKey ?: return
        val released = offset
        val residual = order.associateWith { if (it == key) 0f else settleOf(it).value - shiftOf(it) }
        endedAtMillis = now()
        draggedKey = null
        offset = 0f
        settleAll(residual, key, released)
    }

    /** Rewrites every offset at once (no animation), then lets them all spring to zero. */
    private fun settleAll(
        residual: Map<String, Float>,
        held: String,
        heldFrom: Float,
    ) {
        order.forEach { key ->
            val from = if (key == held) heldFrom else residual[key] ?: 0f
            val animatable = settleOf(key)
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                animatable.snapTo(from)
                animatable.animateTo(0f, motion)
            }
        }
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
 * is lifted (scale, shadow and a 1.5 dp accent border spring in, drawn above its neighbours), the others glide aside on
 * a critically damped spring. After a drop every row settles from where it visually was.
 */
@Composable
internal fun Modifier.draggableRow(state: MealsDragState, key: String): Modifier {
    val held = state.draggedKey == key
    val lift by animateFloatAsState(if (held) 1f else 0f, vytaSpec(), label = "meal-row-lift")
    val settle = state.settleOf(key)
    val target = if (state.dragging && !held) state.shiftOf(key) else 0f
    LaunchedEffect(target, held) {
        if (state.dragging && !held) settle.animateTo(target, state.motion)
    }
    val accent = VytaTheme.colors.accent
    return this
        .zIndex(if (lift > 0f) 1f else 0f)
        .onGloballyPositioned { state.measured(key, it.size.height.toFloat()) }
        .graphicsLayer {
            translationY = if (held) state.offset else settle.value
            val grow = 1f + (LIFT_SCALE - 1f) * lift
            scaleX = grow
            scaleY = grow
            shadowElevation = LiftShadow.toPx() * lift
            shape = VytaShapes.Button
        }.let {
            if (lift >
                0f
            ) {
                it.border(BorderStroke(LiftBorder, accent.copy(alpha = lift)), VytaShapes.Button)
            } else {
                it
            }
        }
}

/** The drag of a row by its handle: it starts as soon as the finger moves; a tap that does not move stays a tap. */
internal fun Modifier.dragHandle(state: MealsDragState, key: String): Modifier =
    pointerInput(key) {
        detectDragGestures(
            onDragStart = { state.start(key) },
            onDrag = { change, amount ->
                change.consume()
                state.dragBy(amount.y)
            },
            onDragEnd = { state.end() },
            onDragCancel = { state.cancel() },
        )
    }
