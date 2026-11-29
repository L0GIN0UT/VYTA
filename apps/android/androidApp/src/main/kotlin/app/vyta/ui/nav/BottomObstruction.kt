package app.vyta.ui.nav

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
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
}

val LocalBottomObstruction = staticCompositionLocalOf { BottomObstruction() }

/** Marks this element as docked at the bottom: its measured height is reported until it leaves the composition. */
fun Modifier.reportsBottomObstruction(): Modifier =
    composed {
        val obstruction = LocalBottomObstruction.current
        val density = LocalDensity.current
        DisposableEffect(obstruction) { onDispose { obstruction.height = 0.dp } }
        onSizeChanged { obstruction.height = with(density) { it.height.toDp() } }
    }
