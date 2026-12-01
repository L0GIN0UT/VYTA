package app.vyta.shared.weight

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import app.vyta.shared.common.AppClock
import app.vyta.shared.db.VytaDatabase
import app.vyta.shared.db.VytaJson
import app.vyta.shared.food.Nutrients
import app.vyta.shared.goals.AdaptiveTdee
import app.vyta.shared.goals.ProfileRepository
import app.vyta.shared.goals.SavedPlan
import app.vyta.shared.goals.todayFlow
import app.vyta.shared.sync.SyncLogger
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlinx.serialization.SerializationException

/**
 * One calendar day of the intake chart. [eatenKcal] is null when the day has no confirmed food (or its nutrient
 * snapshot cannot be read): a gap in the chart, never a zero bar. Drafts never count. [targetKcal] is the norm of
 * the plan in force that day (null before the first plan), so a past day keeps the norm it was logged under.
 * [outlier] marks an implausible total (above [AdaptiveTdee.MAX_INTAKE_KCAL], the bound the adaptive TDEE uses): the
 * value is kept so the chart can clip and label it instead of hiding the day.
 */
data class DayIntake(
    val date: LocalDate,
    val eatenKcal: Double?,
    val targetKcal: Int?,
    val completed: Boolean,
    val isToday: Boolean,
    val outlier: Boolean,
)

/** What the diary holds for one date: the confirmed kcal (null when unreadable) and the "day closed" flag. */
data class LoggedIntake(
    val date: LocalDate,
    val kcal: Double?,
    val completed: Boolean,
)

/** Live read side of the intake chart; only dates with confirmed entries or a closed flag are listed. */
fun interface IntakeSeriesSource {
    fun observe(from: LocalDate, to: LocalDate): Flow<List<LoggedIntake>>
}

/**
 * One [DayIntake] per date of `from..to`, re-emitted when the diary, the plans or the date change (so [DayIntake.isToday]
 * moves on at midnight). Works on local data only.
 */
class ObserveIntakeSeries(
    private val source: IntakeSeriesSource,
    private val profiles: ProfileRepository,
    private val clock: AppClock,
) {
    operator fun invoke(from: LocalDate, to: LocalDate): Flow<List<DayIntake>> =
        combine(source.observe(from, to), profiles.observePlans(), todayFlow(clock)) { logged, plans, today ->
            build(from, to, logged.associateBy { it.date }, plans, today)
        }

    private fun build(
        from: LocalDate,
        to: LocalDate,
        logged: Map<LocalDate, LoggedIntake>,
        plans: List<SavedPlan>,
        today: LocalDate,
    ): List<DayIntake> =
        generateSequence(from) { it.plus(DatePeriod(days = 1)) }
            .takeWhile { it <= to }
            .map { date ->
                val day = logged[date]
                val kcal = day?.kcal
                DayIntake(
                    date = date,
                    eatenKcal = kcal,
                    targetKcal = plans.lastOrNull { it.validFrom <= date }?.kcalTarget,
                    completed = day?.completed == true,
                    isToday = date == today,
                    outlier = kcal != null && kcal > AdaptiveTdee.MAX_INTAKE_KCAL,
                )
            }.toList()
}

class SqlDelightIntakeSeriesSource(
    private val database: VytaDatabase,
    private val dispatcher: CoroutineDispatcher,
    private val logger: SyncLogger,
) : IntakeSeriesSource {
    private val queries get() = database.weightQueries

    private fun warnOnce(
        logged: MutableSet<String>,
        date: String,
        kind: String,
    ) {
        if (logged.add("$date:$kind")) logger.warn("intake series: $kind in a nutrient snapshot on $date")
    }

    /** The log-once set is local to one observation (and so to its one collecting coroutine): no shared state. */
    override fun observe(from: LocalDate, to: LocalDate): Flow<List<LoggedIntake>> =
        flow {
            val logged = mutableSetOf<String>()
            emitAll(
                combine(
                    queries
                        .selectConfirmedSnapshotsBetween(
                            from.toString(),
                            to.toString(),
                        ).asFlow()
                        .mapToList(dispatcher),
                    queries.selectDayFlagsBetween(from.toString(), to.toString()).asFlow().mapToList(dispatcher),
                ) { snapshots, flags ->
                    val completed = flags.associate { it.date to (it.completed == 1L) }
                    val kcalByDate =
                        snapshots
                            .groupBy({ it.date }, { it.nutrients_snapshot })
                            .mapValues { (date, json) -> totalKcal(logged, date, json) }
                    (kcalByDate.keys + completed.keys)
                        .sorted()
                        .map { LoggedIntake(LocalDate.parse(it), kcalByDate[it], completed[it] == true) }
                },
            )
        }

    /** Null when any snapshot of the day cannot be read: the day is a gap, not a zero. Logged by class name only. */
    private fun totalKcal(
        logged: MutableSet<String>,
        date: String,
        snapshots: List<String?>,
    ): Double? {
        var total = 0.0
        for (json in snapshots) {
            val kcal = readKcal(logged, date, json) ?: return null
            total += kcal
        }
        return total
    }

    private fun readKcal(
        logged: MutableSet<String>,
        date: String,
        json: String?,
    ): Double? =
        try {
            val kcal = json?.let { VytaJson.decodeFromString(Nutrients.serializer(), it).kcal }
            if (kcal != null && kcal.isFinite() && kcal >= 0.0) {
                kcal
            } else {
                warnOnce(logged, date, "missing or invalid kcal")
                null
            }
        } catch (e: SerializationException) {
            warnOnce(logged, date, "unreadable (${e::class.simpleName})")
            null
        } catch (e: IllegalArgumentException) {
            warnOnce(logged, date, "unreadable (${e::class.simpleName})")
            null
        }
}
