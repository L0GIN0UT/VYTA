package app.vyta.shared.goals

import app.vyta.shared.db.Goal_plans
import app.vyta.shared.db.User_profile
import kotlinx.serialization.Serializable

/**
 * Wire payload of the singleton `profile` entity (`entity_id` is always [PROFILE_ENTITY_ID]).
 * Field names are the snake_case contract of `/v1/sync/push` (see docs/api/sync.md); changing them is a wire change.
 */
@Serializable
internal data class ProfilePayload(
    val sex: String,
    val ageYears: Int,
    val ageRecordedOn: String,
    val heightCm: Double,
    val weightKg: Double,
    val activity: String,
    val updatedAt: Long,
)

/** Wire payload of `goal_plan`; `entity_id` is [validFrom]. A null target weight is omitted from the JSON. */
@Serializable
internal data class GoalPlanPayload(
    val id: String,
    val validFrom: String,
    val goalType: String,
    val rateKgWeek: Double,
    val effectiveRateKgWeek: Double,
    val proteinGKg: Double,
    val fatGKg: Double,
    val bmr: Double,
    val tdee: Double,
    val kcalTarget: Int,
    val proteinG: Int,
    val fatG: Int,
    val carbG: Int,
    val belowFloorConfirmed: Boolean,
    val targetWeightKg: Double? = null,
    val createdAt: Long,
    val updatedAt: Long,
)

/** `entity_id` of the single profile row. */
internal const val PROFILE_ENTITY_ID = "self"

internal fun UserProfile.toPayload() =
    ProfilePayload(
        sex = sex.name.lowercase(),
        ageYears = ageYears,
        ageRecordedOn = ageRecordedOn.toString(),
        heightCm = heightCm,
        weightKg = weightKg,
        activity = activity.name.lowercase(),
        updatedAt = updatedAt,
    )

internal fun SavedPlan.toPayload() =
    GoalPlanPayload(
        id = id,
        validFrom = validFrom.toString(),
        goalType = goalType.name.lowercase(),
        rateKgWeek = rateKgPerWeek,
        effectiveRateKgWeek = effectiveRateKgPerWeek,
        proteinGKg = macros.proteinGPerKg,
        fatGKg = macros.fatGPerKg,
        bmr = bmr,
        tdee = tdee,
        kcalTarget = kcalTarget,
        proteinG = proteinG,
        fatG = fatG,
        carbG = carbG,
        belowFloorConfirmed = belowFloorConfirmed,
        targetWeightKg = targetWeightKg,
        createdAt = createdAt,
        updatedAt = updatedAt,
    )

internal fun User_profile.toPayload() =
    ProfilePayload(sex, age_years.toInt(), age_recorded_on, height_cm, weight_kg, activity, updated_at)

internal fun ProfilePayload.toRow() =
    User_profile(SINGLE_PROFILE_ROW_ID, sex, ageYears.toLong(), ageRecordedOn, heightCm, weightKg, activity, updatedAt)

internal fun Goal_plans.toPayload() =
    GoalPlanPayload(
        id = id,
        validFrom = valid_from,
        goalType = goal_type,
        rateKgWeek = rate_kg_week,
        effectiveRateKgWeek = effective_rate_kg_week,
        proteinGKg = protein_g_kg,
        fatGKg = fat_g_kg,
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

internal fun GoalPlanPayload.toRow() =
    Goal_plans(
        id = id,
        valid_from = validFrom,
        goal_type = goalType,
        rate_kg_week = rateKgWeek,
        effective_rate_kg_week = effectiveRateKgWeek,
        protein_g_kg = proteinGKg,
        fat_g_kg = fatGKg,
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

internal const val SINGLE_PROFILE_ROW_ID = 1L
