package app.vyta.ui.components

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.vyta.shared.format.NumberFormat
import app.vyta.shared.goals.InsufficientReason
import app.vyta.ui.progress.NormSamples
import app.vyta.ui.progress.spokenKg
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.roundToInt
import kotlin.test.assertTrue

/** The texts of the norm card are built from the numbers of the proposal, so they must say what the maths used. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "ru")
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

    @Test
    fun theWhyLineKeepsTheWindowAndTheSpanApart() {
        val s = NormSamples.down().suggestion

        val line = resources.normWhy(s, weeklyLimitKcal = 150)

        // "За 14 дней ... за 13 дней": the window the average covers, the span the weight change was divided by.
        assertTrue(s.windowDays().toString() in line && s.trendSpanDays.toString() in line, line)
    }

    @Test
    fun theWeeklyLimitIsNamedInTheWhyLineOnlyWhenTheReasonLineDoesNotSayIt() {
        val limited = NormSamples.down().suggestion
        val flooredToo = NormSamples.floor().suggestion.copy(reasons = limited.reasons)

        assertTrue("150" !in resources.normWhy(limited, 150), "the reason line already says «меняем плавно»")
        assertTrue("150" in resources.normWhy(flooredToo, 150), "another reason took the line, so the limit is named")
    }

    @Test
    fun theNewNormShowsItsArithmetic() {
        val s = NormSamples.down().suggestion

        val line = resources.newNormLine(s)

        val expected = "${NumberFormat.integer(2_600)} − 550 = ${NumberFormat.integer(2_050)}"
        assertTrue(line.startsWith(expected), line)
    }

    @Test
    fun whenTheFloorChangedTheResultTheLineSaysSoWithTheDomainsNumbers() {
        val base = NormSamples.floor().suggestion
        val option = checkNotNull(base.belowFloor)
        val s = base.copy(calculatedKcal = option.kcal)

        val line = resources.newNormLine(s)

        // The calculated target and the below-floor option are one number, and both end up in the line.
        assertTrue(NumberFormat.integer(option.kcal) in line, line)
        assertTrue(NumberFormat.integer(s.proposedKcal) in line && "→" in line, line)
    }

    @Test
    fun theHardMinimumFlagOfTheDomainSelectsTheHardMinimumNote() {
        val base = NormSamples.floor().suggestion
        val hard = base.copy(belowFloor = checkNotNull(base.belowFloor).copy(atHardMin = true), calculatedKcal = 900)
        val soft = base.copy(calculatedKcal = 1_420)

        assertTrue(NumberFormat.integer(1_000) in resources.newNormLine(hard))
        assertTrue(NumberFormat.integer(1_000) !in resources.newNormLine(soft))
    }

    @Test
    fun aDecimalWeightIsSpokenInTheGenitiveSingularAndAWholeOneDeclines() {
        assertTrue(resources.spokenKg(80.2).endsWith("килограмма"), resources.spokenKg(80.2))
        assertTrue(resources.spokenKg(81.0).endsWith("килограмм"), resources.spokenKg(81.0))
        assertTrue(resources.spokenKg(85.0).endsWith("килограммов"), resources.spokenKg(85.0))
    }
}
