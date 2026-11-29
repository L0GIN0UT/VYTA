package app.vyta.ui.theme

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import kotlin.math.abs

private const val PULSE_MILLIS = 1600
private const val PULSE_MIN_ALPHA = 0.45f
private const val PULSE_REDUCED_ALPHA = 0.7f
private const val SPIN_MILLIS = 1100
private const val FULL_TURN = 360f
private const val TRIANGLE_PEAK = 2f

/**
 * Looping "in progress" pulse (alpha 0.45 <-> 1 over 1.6 s). [alpha] must be read in a draw-phase
 * lambda (`graphicsLayer { alpha = pulse.alpha() }`) so frames never trigger recomposition.
 * With animations disabled it is a constant 0.7. [offset] (a fraction of the period) staggers several
 * users of one shared transition.
 */
@Stable
class VytaPulse internal constructor(
    private val phase: State<Float>?,
) {
    fun alpha(offset: Float = 0f): Float {
        val current = phase?.value ?: return PULSE_REDUCED_ALPHA
        val t = ((current - offset) % 1f + 1f) % 1f
        val triangle = 1f - abs(TRIANGLE_PEAK * t - 1f)
        return PULSE_MIN_ALPHA + (1f - PULSE_MIN_ALPHA) * triangle
    }
}

@Composable
fun rememberVytaPulse(): VytaPulse {
    if (LocalReduceMotion.current) return remember { VytaPulse(null) }
    val phase =
        rememberInfiniteTransition(label = "pulse").animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(PULSE_MILLIS, easing = LinearEasing)),
            label = "phase",
        )
    return remember(phase) { VytaPulse(phase) }
}

/** Spinner angle in degrees as a [State]; read it inside `graphicsLayer { rotationZ = ... }`. Static when reduced. */
@Composable
fun rememberVytaSpinAngle(): State<Float> {
    if (LocalReduceMotion.current) return remember { mutableFloatStateOf(0f) }
    return rememberInfiniteTransition(label = "spinner").animateFloat(
        initialValue = 0f,
        targetValue = FULL_TURN,
        animationSpec = infiniteRepeatable(tween(SPIN_MILLIS, easing = LinearEasing)),
        label = "angle",
    )
}
