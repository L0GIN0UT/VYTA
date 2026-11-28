package app.vyta.shared.goals

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class AdaptiveTdeeTest {
    // Window end = day 100, N = 14 -> window days 87..100.
    private val end = 100

    // Weigh-ins on days 87, 91, 95, 99 with weights 80, 79, 79, 78.
    // EMA (alpha 0.1): d87 = 80.0
    //   d91 = 80 + 0.1 * (79 - 80)        = 79.9
    //   d95 = 79.9 + 0.1 * (79 - 79.9)    = 79.81
    //   d99 = 79.81 + 0.1 * (78 - 79.81)  = 79.629
    // trend delta = 79.629 - 80 = -0.371 over 12 days
    // -(-0.371) * 7700 / 12 = +238.058333 kcal/day on top of the average intake
    private val weighIns =
        listOf(
            WeighIn(87, 480, 80.0),
            WeighIn(91, 480, 79.0),
            WeighIn(95, 480, 79.0),
            WeighIn(99, 480, 78.0),
        )
    private val extra = 238.0583333333

    private fun diary(
        kcal: Double,
        days: IntRange = 87..100,
        marked: Boolean = false,
    ) = days.map { DiaryDay(it, kcal, marked) }

    private fun run(
        diary: List<DiaryDay>,
        weighIns: List<WeighIn> = this.weighIns,
        prev: Double = 2500.0,
        bmr: Double = 1780.0,
        rate: Double = -0.5,
    ) = AdaptiveTdee.recompute(weighIns, diary, end, prev, bmr, rate)

    @Test
    fun emaSequenceWithGapsAndDuplicateSameDayWeighIns() {
        val trend =
            WeightTrend.compute(
                listOf(
                    WeighIn(5, 480, 80.0),
                    WeighIn(1, 1200, 79.0), // evening weigh-in on day 1 listed first: ignored
                    WeighIn(1, 480, 80.0),
                    WeighIn(4, 480, 79.0),
                ),
            )
        // d1 = 80 (first weight; the 20:00 reading is ignored)
        // d4 = 80 + 0.1 * (79 - 80) = 79.9    (days 2, 3 not filled)
        // d5 = 79.9 + 0.1 * (80 - 79.9) = 79.91
        assertEquals(listOf(1, 4, 5), trend.map { it.day })
        assertEquals(80.0, trend[0].trendKg, 1e-9)
        assertEquals(79.9, trend[1].trendKg, 1e-9)
        assertEquals(79.91, trend[2].trendKg, 1e-9)
    }

    @Test
    fun emaEmptyAndSingle() {
        assertTrue(WeightTrend.compute(emptyList()).isEmpty())
        assertEquals(70.5, WeightTrend.compute(listOf(WeighIn(3, 0, 70.5))).single().trendKg, 1e-9)
    }

    @Test
    fun happyPath() {
        // avg intake 2200 -> obs = 2200 + 238.058333 = 2438.058333
        // new = 0.7 * 2500 + 0.3 * 2438.058333 = 1750 + 731.4175 = 2481.4175 (change -18.58, no clamp)
        // proposed = 2481.4175 - 550 = 1931.4175 -> 1931
        val r = assertIs<TdeeResult.Updated>(run(diary(2200.0)))
        assertEquals(2200.0 + extra, r.tdeeObserved, 1e-6)
        assertEquals(2481.4175, r.tdeeNew, 1e-6)
        assertEquals(2481, r.tdeeNewKcal)
        assertEquals(-550.0, r.dailyDeltaKcal, 1e-9)
        assertEquals(1931, r.proposedTargetKcal)
        assertEquals(false, r.limitedByWeeklyChange)
        assertEquals(false, r.limitedByBmrRange)
    }

    @Test
    fun onlyCompleteDaysCountTowardAverageIntake() {
        // 12 complete days at 2200 + 2 incomplete days (day 99, 100) at 500 kcal not marked -> ignored
        val days = diary(2200.0, 87..98) + diary(500.0, 99..100)
        val r = assertIs<TdeeResult.Updated>(run(days))
        assertEquals(2200.0 + extra, r.tdeeObserved, 1e-6)
    }

    @Test
    fun lowIntakeDaysCountWhenMarkedComplete() {
        // 10 unmarked days at 2200 + 4 marked days at 800 -> avg = (22000 + 3200) / 14 = 1800
        val days = diary(2200.0, 87..96) + diary(800.0, 97..100, marked = true)
        val r = assertIs<TdeeResult.Updated>(run(days))
        assertEquals(1800.0 + extra, r.tdeeObserved, 1e-6)
    }

    @Test
    fun clampsUpwardTo150() {
        // obs = 3500 + 238.058333 = 3738.058333; new = 1750 + 1121.4175 = 2871.4175 (+371) -> 2650
        // proposed = 2650 - 550 = 2100
        val r = assertIs<TdeeResult.Updated>(run(diary(3500.0)))
        assertEquals(2650.0, r.tdeeNew, 1e-9)
        assertEquals(2100, r.proposedTargetKcal)
        assertTrue(r.limitedByWeeklyChange)
        assertEquals(false, r.limitedByBmrRange)
    }

    @Test
    fun clampsDownwardTo150() {
        // obs = 1500 + 238.058333 = 1738.058333; new = 1750 + 521.4175 = 2271.4175 (-228.6) -> 2350
        // proposed = 2350 - 550 = 1800
        val r = assertIs<TdeeResult.Updated>(run(diary(1500.0)))
        assertEquals(2350.0, r.tdeeNew, 1e-9)
        assertEquals(1800, r.proposedTargetKcal)
        assertTrue(r.limitedByWeeklyChange)
    }

    @Test
    fun clampsToBmrLowerBound() {
        // BMR 1780 -> range [1958, 4450]. prev 2000, intake 1000 (days marked complete): obs = 1238.058333
        // new = 1400 + 371.4175 = 1771.4175; weekly clamp -> 1850; BMR*1.1 = 1958 wins
        val r = assertIs<TdeeResult.Updated>(run(diary(1000.0, marked = true), prev = 2000.0))
        assertEquals(1958.0, r.tdeeNew, 1e-9)
        assertEquals(1958 - 550, r.proposedTargetKcal)
        assertTrue(r.limitedByBmrRange)
    }

    @Test
    fun clampsToBmrUpperBound() {
        // BMR 1000 -> range [1100, 2500]. prev 2480, intake 3500: obs = 3738.058333
        // new = 1736 + 1121.4175 = 2857.4175; weekly clamp -> 2630; BMR*2.5 = 2500 wins
        val r = assertIs<TdeeResult.Updated>(run(diary(3500.0), prev = 2480.0, bmr = 1000.0))
        assertEquals(2500.0, r.tdeeNew, 1e-9)
        assertTrue(r.limitedByBmrRange)
    }

    @Test
    fun insufficientWeighIns() {
        val r = run(diary(2200.0), weighIns = weighIns.take(3))
        val result = assertIs<TdeeResult.Insufficient>(r)
        assertEquals(InsufficientReason.TooFewWeighIns(found = 3, required = 4), result.reason)
    }

    @Test
    fun multipleWeighInsSameDayCountOnce() {
        val dup = weighIns.take(3) + WeighIn(95, 900, 78.5)
        val result = assertIs<TdeeResult.Insufficient>(run(diary(2200.0), weighIns = dup))
        assertEquals(InsufficientReason.TooFewWeighIns(found = 3, required = 4), result.reason)
    }

    @Test
    fun insufficientCompleteDays() {
        // 9 days at 2200 + 5 days at 900 (unmarked, < 1200) -> 9 complete days
        val days = diary(2200.0, 87..95) + diary(900.0, 96..100)
        val result = assertIs<TdeeResult.Insufficient>(run(days))
        assertEquals(InsufficientReason.TooFewCompleteDays(found = 9, required = 10), result.reason)
    }

    @Test
    fun windowShorterThanTenDays() {
        // data only from day 93 -> 93..100 = 8 days
        val shortWeighIns =
            listOf(
                WeighIn(93, 480, 80.0),
                WeighIn(95, 480, 79.8),
                WeighIn(97, 480, 79.7),
                WeighIn(99, 480, 79.6),
            )
        val result = assertIs<TdeeResult.Insufficient>(run(diary(2200.0, 93..100), weighIns = shortWeighIns))
        assertEquals(InsufficientReason.WindowTooShort(availableDays = 8, requiredDays = 10), result.reason)
    }

    @Test
    fun noDataAtAll() {
        val result = assertIs<TdeeResult.Insufficient>(run(emptyList(), weighIns = emptyList()))
        assertEquals(InsufficientReason.WindowTooShort(0, 10), result.reason)
    }

    @Test
    fun priorHistoryContinuesTheTrend() {
        // A weigh-in on day 80 (before the window) shifts the EMA: d80 = 82
        // d87 = 82 + 0.1 * (80 - 82) = 81.8; d91 = 81.8 + 0.1 * (79 - 81.8) = 81.52
        // d95 = 81.52 + 0.1 * (79 - 81.52) = 81.268; d99 = 81.268 + 0.1 * (78 - 81.268) = 80.9412
        // delta = 80.9412 - 81.8 = -0.8588 over 12 days -> +0.8588 * 7700 / 12 = 551.0567 kcal/day
        val withPrior = listOf(WeighIn(80, 480, 82.0)) + weighIns
        val r = assertIs<TdeeResult.Updated>(run(diary(2200.0), weighIns = withPrior))
        assertEquals(2200.0 + 0.8588 * 7700.0 / 12.0, r.tdeeObserved, 1e-6)
    }
}
