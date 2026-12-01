@file:Suppress("MagicNumber")

package app.vyta.shared.weight

import app.vyta.shared.common.AppClock
import app.vyta.shared.common.DomainError
import app.vyta.shared.common.DomainResult
import app.vyta.shared.diary.successOrFail
import app.vyta.shared.food.Nutrients
import app.vyta.shared.goals.ActivityLevel
import app.vyta.shared.goals.PlanInput
import app.vyta.shared.goals.SavePlan
import app.vyta.shared.goals.Sex
import app.vyta.shared.sync.RecordingSyncLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

private const val MS_PER_DAY = 86_400_000L

/** 2026-03-09 22:30 UTC, which is already 2026-03-10 01:30 in Moscow (UTC+3). */
private const val LATE_EVENING_UTC = 1_773_095_400_000L

private class ZonedClock(
    var millis: Long,
    private val zone: TimeZone,
) : AppClock {
    override fun nowMillis() = millis

    override fun timeZone() = zone
}

/** "Today" is the user's local day, not the UTC day: the weigh-in date limit and the window follow the zone. */
class LocalTodayTest : WeightDbTest() {
    private val moscow = ZonedClock(LATE_EVENING_UTC, TimeZone.of("Europe/Moscow"))
    private val localToday = LocalDate(2026, 3, 10)
    private val logger = RecordingSyncLogger()

    @Test
    fun aWeighInOfTheLocalTodayIsAcceptedEvenThoughTheUtcDateIsYesterday() =
        runTest {
            val log = LogWeight(weights, moscow)

            assertEquals(localToday, log(localToday, 80.0).successOrFail().date)
            val tomorrow = assertIs<DomainResult.Failure>(log(LocalDate(2026, 3, 11), 80.0))
            assertEquals(WeightField.DATE, assertIs<DomainError.Invalid>(tomorrow.error).field)
        }

    @Test
    fun theReviewWeekAndTheWindowFollowTheLocalDay() =
        runTest {
            val reviews = SqlDelightNormReviewStore(env.database, Dispatchers.Unconfined, logger)
            val intake = SqlDelightIntakeHistory(env.database, Dispatchers.Unconfined, logger)
            val suggest = SuggestNorm(env.profiles, weights, intake, reviews, moscow)

            // A plan saved "today" (local) is due a week after the LOCAL date: 03-17, not 03-16.
            SavePlan(env.profiles, moscow, env.ids)(PlanInput(Sex.MALE, 30, 180.0, 80.0, ActivityLevel.MODERATE, 0.0))
                .successOrFail()
            assertEquals(NormSuggestionState.NotDue(LocalDate(2026, 3, 17)), suggest())

            // Two weeks later it is 03-24 locally (03-23 in UTC): the window is the 14 local days ending 03-23.
            moscow.millis += 14 * MS_PER_DAY
            val windowEnd = LocalDate(2026, 3, 23)
            val foodId = food(per100 = Nutrients(100.0, 5.0, 2.0, 15.0)).id
            val first = windowEnd.plus(DatePeriod(days = -13))
            val log = LogWeight(weights, moscow)
            for (i in -10..13) log(first.plus(DatePeriod(days = i)), 80.0)
            for (i in 0..13) add(foodId, 2000.0, first.plus(DatePeriod(days = i)))

            val proposal = assertIs<NormSuggestionState.Proposal>(suggest()).suggestion
            assertEquals(first to windowEnd, proposal.windowStart to proposal.windowEnd)
            assertEquals(LocalDate(2026, 3, 24), proposal.effectiveFrom)
        }
}
