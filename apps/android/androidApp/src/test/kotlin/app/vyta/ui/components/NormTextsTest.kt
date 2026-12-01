package app.vyta.ui.components

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.vyta.shared.format.NumberFormat
import app.vyta.shared.goals.InsufficientReason
import app.vyta.ui.progress.NormSamples
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.math.roundToInt
import kotlin.test.assertTrue

/** The texts of the norm card are built from the numbers of the proposal, so they must say what the maths used. */
@RunWith(RobolectricTestRunner::class)
class NormTextsTest {
    private val resources = ApplicationProvider.getApplicationContext<Context>().resources

    @Test
    fun theWhyLineNamesTheSpanTheObservedExpenditureWasDividedBy() {
        val s = NormSamples.down().suggestion

        val line = resources.normWhy(s, weeklyLimitKcal = 150)

        // 14 days of window, but 13 between the first and the last weigh-in: that is what the line says.
        assertTrue(s.trendSpanDays.toString() in line, line)
        assertTrue(s.completeDays.toString() in line, line)
        assertTrue(NumberFormat.integer(s.tdeeObserved.roundToInt()) in line, line)
        assertTrue(NumberFormat.integer(s.avgIntakeKcal.roundToInt()) in line, line)
    }

    @Test
    fun theMissingDataLineUsesTheWindowOfTheConfiguration() {
        val text =
            resources.insufficientTitle(InsufficientReason.TooFewWeighIns(found = 2, required = 4), windowDays = 14)

        assertTrue("14" in text && "2" in text && "4" in text, text)
    }
}
