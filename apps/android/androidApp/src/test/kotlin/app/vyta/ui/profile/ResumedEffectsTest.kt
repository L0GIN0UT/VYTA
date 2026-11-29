package app.vyta.ui.profile

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.assertEquals

/** A navigation effect that arrives while the screen is paused waits and runs once when it is resumed again. */
@RunWith(RobolectricTestRunner::class)
class ResumedEffectsTest {
    @get:Rule
    val compose = createComposeRule()

    private val owner =
        object : LifecycleOwner {
            val registry = LifecycleRegistry.createUnsafe(this)
            override val lifecycle: Lifecycle get() = registry
        }

    @Test
    fun anEffectEmittedWhilePausedIsHeldUntilResumedAndRunsOnce() {
        val effects = Channel<String>(Channel.BUFFERED)
        val handled = mutableListOf<String>()
        compose.runOnUiThread { owner.registry.currentState = Lifecycle.State.RESUMED }
        compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                ResumedEffects(effects.receiveAsFlow()) { handled += it }
            }
        }
        compose.runOnUiThread { owner.registry.currentState = Lifecycle.State.STARTED }
        compose.waitForIdle()

        effects.trySend("open")
        compose.waitForIdle()
        assertEquals(emptyList(), handled, "nothing runs while paused")

        compose.runOnUiThread { owner.registry.currentState = Lifecycle.State.RESUMED }
        compose.waitForIdle()
        assertEquals(listOf("open"), handled)

        compose.runOnUiThread { owner.registry.currentState = Lifecycle.State.STARTED }
        compose.runOnUiThread { owner.registry.currentState = Lifecycle.State.RESUMED }
        compose.waitForIdle()
        assertEquals(listOf("open"), handled, "it is not replayed on the next resume")
    }
}
