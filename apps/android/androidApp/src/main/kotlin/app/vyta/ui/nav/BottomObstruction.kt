package app.vyta.ui.nav

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Height of what a screen docks at its bottom edge (the scan/photo/search dock, a primary button bar). The
 * snackbar host reads it, so a message appears above that element instead of covering it.
 */
@Stable
class BottomObstruction {
    var height: Dp by mutableStateOf(0.dp)
        private set
    private var owner: Any? = null

    /** Reported by the element [by]; the latest reporter owns the value. */
    fun report(by: Any, value: Dp) {
        owner = by
        height = value
    }

    /** Resets only if [by] still owns the value: a screen leaving must not erase the one that replaced it. */
    fun release(by: Any) {
        if (owner === by) {
            owner = null
            height = 0.dp
        }
    }
}

val LocalBottomObstruction = staticCompositionLocalOf { BottomObstruction() }

/** Marks this element as docked at the bottom: its measured height is reported until it leaves the composition. */
fun Modifier.reportsBottomObstruction(): Modifier =
    composed {
        val obstruction = LocalBottomObstruction.current
        val density = LocalDensity.current
        val owner = remember { Any() }
        DisposableEffect(obstruction, owner) { onDispose { obstruction.release(owner) } }
        onSizeChanged { obstruction.report(owner, with(density) { it.height.toDp() }) }
    }
