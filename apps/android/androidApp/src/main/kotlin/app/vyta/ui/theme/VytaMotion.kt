package app.vyta.ui.theme

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext

/**
 * Motion tokens. Springs are critically damped by default (no bounce) and interruptible,
 * since they run through animate*AsState / Animatable which start from the current value.
 */
object VytaMotion {
    /** Default for value changes (progress, selection). */
    fun <T> standard(): AnimationSpec<T> =
        spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow)

    /** Small, quick feedback (press, toggle). */
    fun <T> fast(): AnimationSpec<T> =
        spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium)

    /** Only after a fling / celebratory commit; never for plain state changes. */
    fun <T> lowBounce(): AnimationSpec<T> =
        spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMediumLow)

    /** "Remove animations" (animator duration scale 0): values jump to their target. */
    fun <T> reduced(): AnimationSpec<T> = snap()
}

/** True when the user disabled animations system-wide. */
val LocalReduceMotion = compositionLocalOf { false }

/** Picks [VytaMotion.standard] or a static spec depending on [LocalReduceMotion]. */
@Composable
@ReadOnlyComposable
fun <T> vytaSpec(): AnimationSpec<T> = if (LocalReduceMotion.current) VytaMotion.reduced() else VytaMotion.standard()

private fun Context.animationsDisabled(): Boolean =
    Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

/** Observes the system animator scale, so toggling "Remove animations" applies without recreating the app. */
@Composable
internal fun rememberAnimationsDisabled(): Boolean {
    val context = LocalContext.current
    var disabled by remember(context) { mutableStateOf(context.animationsDisabled()) }
    DisposableEffect(context) {
        val observer =
            object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) {
                    disabled = context.animationsDisabled()
                }
            }
        val uri = Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE)
        context.contentResolver.registerContentObserver(uri, false, observer)
        disabled = context.animationsDisabled()
        onDispose { context.contentResolver.unregisterContentObserver(observer) }
    }
    return disabled
}
