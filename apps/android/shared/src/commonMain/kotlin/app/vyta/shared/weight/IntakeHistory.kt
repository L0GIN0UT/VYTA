package app.vyta.shared.weight

import app.vyta.shared.db.VytaDatabase
import app.vyta.shared.db.VytaJson
import app.vyta.shared.food.Nutrients
import app.vyta.shared.goals.AdaptiveTdee
import app.vyta.shared.goals.DiaryDay
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate

/** Read side of the diary for the adaptive TDEE: what was eaten per day and which days the user closed. */
fun interface IntakeHistory {
    /**
     * One [DiaryDay] per date in `from..to` that has logged food, with its confirmed kcal and whether the user
     * marked it complete. A day without any logged kcal is left out even if marked: a closed empty day is far more
     * likely a forgotten diary than a fast, and counting it would drag the average intake down. A day above
     * [AdaptiveTdee.MAX_INTAKE_KCAL] is left out as implausible rather than failing the whole recompute.
     */
    suspend fun days(from: LocalDate, to: LocalDate): List<DiaryDay>
}

class SqlDelightIntakeHistory(
    private val database: VytaDatabase,
    private val dispatcher: CoroutineDispatcher,
) : IntakeHistory {
    override suspend fun days(from: LocalDate, to: LocalDate): List<DiaryDay> =
        withContext(dispatcher) {
            val queries = database.weightQueries
            val intake =
                queries
                    .selectConfirmedSnapshotsBetween(from.toString(), to.toString())
                    .executeAsList()
                    .groupBy({ it.date }, { kcalOf(it.nutrients_snapshot) })
                    .mapValues { (_, kcal) -> kcal.sum() }
            val completed =
                queries
                    .selectDayFlagsBetween(from.toString(), to.toString())
                    .executeAsList()
                    .associate { it.date to (it.completed == 1L) }
            intake
                .filterValues { it > 0.0 && it <= AdaptiveTdee.MAX_INTAKE_KCAL }
                .map { (date, kcal) -> DiaryDay(LocalDate.parse(date).epochDay(), kcal, completed[date] == true) }
                .sortedBy { it.day }
        }
}

/** The snapshot column holds JSON; an unreadable, missing or non-finite value counts as 0. */
private fun kcalOf(snapshot: String?): Double =
    snapshot
        ?.let { runCatching { VytaJson.decodeFromString(Nutrients.serializer(), it) }.getOrNull() }
        ?.kcal
        ?.takeIf { it.isFinite() && it >= 0.0 }
        ?: 0.0
