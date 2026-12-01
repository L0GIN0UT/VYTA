package app.vyta.shared.goals

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import app.cash.sqldelight.coroutines.mapToOne
import app.cash.sqldelight.coroutines.mapToOneOrNull
import app.vyta.shared.common.nextUpdatedAt
import app.vyta.shared.db.Goal_plans
import app.vyta.shared.db.OutboxEntity
import app.vyta.shared.db.OutboxOp
import app.vyta.shared.db.OutboxWriter
import app.vyta.shared.db.User_profile
import app.vyta.shared.db.VytaDatabase
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate

/** Local profile and plan history, synced as the `profile` and `goal_plan` entities; validation lives in [SavePlan]. */
interface ProfileRepository {
    fun observeProfile(): Flow<UserProfile?>

    /** The plan in force on [date]: the latest one with `validFrom <= date`, or null before the first plan. */
    fun observePlanFor(date: LocalDate): Flow<SavedPlan?>

    /** True once any plan exists, whatever its date: routing must not depend on today's date. */
    fun observeHasAnyPlan(): Flow<Boolean>

    /** The whole history, oldest first. */
    suspend fun plans(): List<SavedPlan>

    /** The whole history, oldest first, re-emitted whenever a plan is written or pulled. */
    fun observePlans(): Flow<List<SavedPlan>>

    /**
     * Writes the profile and the plan plus two outbox operations (profile, then plan) in one transaction. A plan of
     * the same `validFrom` day is updated in place: it keeps its id and `createdAt`. `updatedAt` of both rows is
     * strictly greater than the stored one, even if the clock went back. Returns the plan as stored.
     */
    suspend fun save(profile: UserProfile, plan: SavedPlan): SavedPlan

    /**
     * [save], but only if the plan in force on `plan.validFrom` is still the one the caller based the change on
     * (`id == basedOnPlanId` and `updatedAt == basedOnPlanUpdatedAt`) and the stored profile still has
     * `updatedAt == basedOnProfileUpdatedAt` (a profile pulled in between is never overwritten); the check and the
     * write share one transaction, so a concurrent plan edit cannot slip in between. Null (nothing written) when the
     * plan or the profile changed, or the plan is gone.
     */
    suspend fun saveIfCurrent(
        profile: UserProfile,
        plan: SavedPlan,
        basedOnPlanId: String,
        basedOnPlanUpdatedAt: Long,
        basedOnProfileUpdatedAt: Long,
    ): SavedGoal?
}

/** What a conditional save stored: the plan row and the `updatedAt` of the profile row of the same transaction. */
data class SavedGoal(
    val plan: SavedPlan,
    val profileUpdatedAt: Long,
)

class SqlDelightProfileRepository(
    private val database: VytaDatabase,
    private val outbox: OutboxWriter,
    private val dispatcher: CoroutineDispatcher,
) : ProfileRepository {
    private val queries get() = database.profileQueries

    override fun observeProfile(): Flow<UserProfile?> =
        queries
            .selectProfile()
            .asFlow()
            .mapToOneOrNull(dispatcher)
            .map { it?.toDomain() }

    override fun observePlanFor(date: LocalDate): Flow<SavedPlan?> =
        queries
            .selectPlanFor(date.toString())
            .asFlow()
            .mapToOneOrNull(dispatcher)
            .map { it?.toDomain() }

    override fun observeHasAnyPlan(): Flow<Boolean> = queries.hasAnyPlan().asFlow().mapToOne(dispatcher)

    override suspend fun plans(): List<SavedPlan> =
        withContext(dispatcher) { queries.selectPlans().executeAsList().map { it.toDomain() } }

    override fun observePlans(): Flow<List<SavedPlan>> =
        queries
            .selectPlans()
            .asFlow()
            .mapToList(dispatcher)
            .map { rows -> rows.map { it.toDomain() } }

    override suspend fun save(profile: UserProfile, plan: SavedPlan): SavedPlan =
        withContext(dispatcher) { database.transactionWithResult { write(profile, plan).plan } }

    override suspend fun saveIfCurrent(
        profile: UserProfile,
        plan: SavedPlan,
        basedOnPlanId: String,
        basedOnPlanUpdatedAt: Long,
        basedOnProfileUpdatedAt: Long,
    ): SavedGoal? =
        withContext(dispatcher) {
            database.transactionWithResult {
                val current = queries.selectPlanFor(plan.validFrom.toString()).executeAsOneOrNull()
                val storedProfile = queries.selectProfile().executeAsOneOrNull()
                if (current?.id == basedOnPlanId &&
                    current.updated_at == basedOnPlanUpdatedAt &&
                    storedProfile?.updated_at == basedOnProfileUpdatedAt
                ) {
                    write(profile, plan)
                } else {
                    null
                }
            }
        }

    /** Must run inside a transaction. */
    private fun write(profile: UserProfile, plan: SavedPlan): SavedGoal {
        val existing = queries.selectPlanByValidFrom(plan.validFrom.toString()).executeAsOneOrNull()
        // The row keeps its identity; updatedAt is monotonic per row (server last-write-wins relies on it).
        val stored =
            existing?.let {
                plan.copy(
                    id = it.id,
                    createdAt = it.created_at,
                    updatedAt = nextUpdatedAt(plan.updatedAt, it.updated_at),
                )
            } ?: plan
        val storedProfile =
            profile.copy(
                updatedAt =
                    nextUpdatedAt(
                        profile.updatedAt,
                        queries.selectProfile().executeAsOneOrNull()?.updated_at,
                    ),
            )
        queries.upsertPlan(stored.toRow())
        queries.upsertProfile(storedProfile.toRow())
        outbox.enqueue(
            OutboxEntity.PROFILE,
            PROFILE_ENTITY_ID,
            OutboxOp.UPSERT,
            ProfilePayload.serializer(),
            storedProfile.toPayload(),
        )
        outbox.enqueue(
            OutboxEntity.GOAL_PLAN,
            stored.validFrom.toString(),
            OutboxOp.UPSERT,
            GoalPlanPayload.serializer(),
            stored.toPayload(),
        )
        return SavedGoal(stored, storedProfile.updatedAt)
    }
}

private fun User_profile.toDomain() =
    UserProfile(
        sex = Sex.valueOf(sex.uppercase()),
        ageYears = age_years.toInt(),
        ageRecordedOn = LocalDate.parse(age_recorded_on),
        heightCm = height_cm,
        weightKg = weight_kg,
        activity = ActivityLevel.valueOf(activity.uppercase()),
        updatedAt = updated_at,
    )

private fun UserProfile.toRow() =
    User_profile(
        id = SINGLE_PROFILE_ROW_ID,
        sex = sex.name.lowercase(),
        age_years = ageYears.toLong(),
        age_recorded_on = ageRecordedOn.toString(),
        height_cm = heightCm,
        weight_kg = weightKg,
        activity = activity.name.lowercase(),
        updated_at = updatedAt,
    )

private fun Goal_plans.toDomain() =
    SavedPlan(
        id = id,
        validFrom = LocalDate.parse(valid_from),
        goalType = GoalType.valueOf(goal_type.uppercase()),
        rateKgPerWeek = rate_kg_week,
        effectiveRateKgPerWeek = effective_rate_kg_week,
        macros = MacroSettings(protein_g_kg, fat_g_kg),
        bmr = bmr,
        tdee = tdee,
        kcalTarget = kcal_target.toInt(),
        proteinG = protein_g.toInt(),
        fatG = fat_g.toInt(),
        carbG = carb_g.toInt(),
        belowFloorConfirmed = below_floor_confirmed == 1L,
        targetWeightKg = target_weight_kg,
        createdAt = created_at,
        updatedAt = updated_at,
    )

private fun SavedPlan.toRow() =
    Goal_plans(
        id = id,
        valid_from = validFrom.toString(),
        goal_type = goalType.name.lowercase(),
        rate_kg_week = rateKgPerWeek,
        effective_rate_kg_week = effectiveRateKgPerWeek,
        protein_g_kg = macros.proteinGPerKg,
        fat_g_kg = macros.fatGPerKg,
        bmr = bmr,
        tdee = tdee,
        kcal_target = kcalTarget.toLong(),
        protein_g = proteinG.toLong(),
        fat_g = fatG.toLong(),
        carb_g = carbG.toLong(),
        below_floor_confirmed = if (belowFloorConfirmed) 1L else 0L,
        target_weight_kg = targetWeightKg,
        created_at = createdAt,
        updated_at = updatedAt,
    )
