package app.vyta.ui.components

import android.content.Context
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import app.vyta.R
import app.vyta.shared.format.DayProgress
import app.vyta.shared.format.NumberFormat
import app.vyta.ui.theme.VytaTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.assertEquals

private const val GOAL = 2150
private const val EATEN_OVER = 2380
private const val EATEN_UNDER = 1700

/** A past day is read as a fact, and what TalkBack says is exactly what the screen shows. */
@RunWith(RobolectricTestRunner::class)
class PastDaySummaryTest {
    @get:Rule
    val compose = createComposeRule()

    private val resources get() = ApplicationProvider.getApplicationContext<Context>().resources

    private fun kcal(amount: Int) =
        resources.getQuantityString(R.plurals.spoken_kcal, amount, NumberFormat.integer(amount))

    private fun kcalOf(amount: Int) =
        resources.getQuantityString(R.plurals.spoken_kcal_genitive, amount, NumberFormat.integer(amount))

    private fun spoken(): String =
        compose
            .onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ContentDescription))
            .fetchSemanticsNode()
            .config[SemanticsProperties.ContentDescription]
            .joinToString(" ")

    private fun show(eaten: Int) {
        compose.setContent {
            VytaTheme { VytaDayProgress(DayProgress.of(GOAL, eaten, 0), isToday = false) }
        }
    }

    @Test
    fun anOverPastDayIsSpokenAsEatenOfNormAndTheExcess() {
        show(EATEN_OVER)

        val over = EATEN_OVER - GOAL
        assertEquals(
            resources.getString(
                R.string.day_progress_description_past_over,
                kcal(EATEN_OVER),
                kcalOf(GOAL),
                kcal(over),
            ),
            spoken(),
        )
        // The same day on screen: the line says by how much it was over.
        compose
            .onNodeWithText(
                resources.getString(R.string.day_progress_past_over, NumberFormat.integer(over)),
                useUnmergedTree = true,
            ).assertExists()
    }

    @Test
    fun anUnderPastDayIsSpokenAsEatenOfNormAndTheShortfall() {
        show(EATEN_UNDER)

        val under = GOAL - EATEN_UNDER
        assertEquals(
            resources.getString(
                R.string.day_progress_description_past_under,
                kcal(EATEN_UNDER),
                kcalOf(GOAL),
                kcal(under),
            ),
            spoken(),
        )
        compose
            .onNodeWithText(
                resources.getString(R.string.day_progress_past_under, NumberFormat.integer(under)),
                useUnmergedTree = true,
            ).assertExists()
    }
}
