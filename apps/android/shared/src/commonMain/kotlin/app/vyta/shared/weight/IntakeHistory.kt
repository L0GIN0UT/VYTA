package app.vyta.shared.weight

import app.vyta.shared.db.VytaDatabase
import app.vyta.shared.db.VytaJson
import app.vyta.shared.food.Nutrients
import app.vyta.shared.goals.AdaptiveTdee
import app.vyta.shared.goals.DiaryDay
import app.vyta.shared.sync.SyncLogger
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlinx.serialization.SerializationException

/** Read side of the diary for the adaptive TDEE: what was eaten per day and which days the user closed. */
fun interface IntakeHistory {
    /**
     * One [DiaryDay] per date in `from..to` that has logged food, with its confirmed kcal and whether the user
     * marked it complete. Drafts and deleted entries do not count. Left out:
     * - a day without any logged kcal, even if marked: a closed empty day is far more likely a forgotten diary than a
     *   fast, and counting it would drag the average intake down;
     * - a day above [AdaptiveTdee.MAX_INTAKE_KCAL], as implausible, rather than failing the whole recompute;
     * - a day with an unreadable nutrient snapshot: its total is unknown, and guessing 0 kcal would lower the TDEE.
     *   It is logged (class name and date only, never the payload).
     */
    suspend fun days(from: LocalDate, to: LocalDate): List<DiaryDay>
}

class SqlDelightIntakeHistory(
    private val database: VytaDatabase,
    private val dispatcher: CoroutineDispatcher,
    private val logger: SyncLogger,
) : IntakeHistory {
    override suspend fun days(from: LocalDate, to: LocalDate): List<DiaryDay> =
        withContext(dispatcher) {
            val queries = database.weightQueries
            val intake =
                queries
                    .selectConfirmedSnapshotsBetween(from.toString(), to.toString())
                    .executeAsList()
                    .groupBy({ it.date }, { it.nutrients_snapshot })
                    .mapNotNull { (date, snapshots) -> totalKcal(date, snapshots)?.let { date to it } }
                    .toMap()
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

    /** Null when any snapshot of the day cannot be read: the day is dropped, not counted as zero. */
    private fun totalKcal(date: String, snapshots: List<String?>): Double? {
        var total = 0.0
        for (json in snapshots) {
            val kcal = readKcal(date, json) ?: return null
            total += kcal
        }
        return total
    }

    private fun readKcal(date: String, json: String?): Double? =
        try {
            val kcal = json?.let { VytaJson.decodeFromString(Nutrients.serializer(), it).kcal }
            if (kcal != null && kcal.isFinite() && kcal >= 0.0) {
                kcal
            } else {
                logger.warn("intake: missing or invalid kcal in a nutrient snapshot on $date")
                null
            }
        } catch (e: SerializationException) {
            logger.warn("intake: unreadable nutrient snapshot on $date: ${e::class.simpleName}")
            null
        } catch (e: IllegalArgumentException) {
            logger.warn("intake: unreadable nutrient snapshot on $date: ${e::class.simpleName}")
            null
        }
}
