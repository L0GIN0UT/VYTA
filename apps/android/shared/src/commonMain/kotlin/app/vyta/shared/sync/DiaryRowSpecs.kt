package app.vyta.shared.sync

import app.vyta.shared.db.Diary_days
import app.vyta.shared.db.Diary_entries
import app.vyta.shared.db.Meal_slots
import app.vyta.shared.db.OutboxEntity
import app.vyta.shared.db.VytaDatabase
import app.vyta.shared.db.VytaJson
import app.vyta.shared.db.Water_entries
import app.vyta.shared.diary.DiaryDayPayload
import app.vyta.shared.diary.DiaryEntryPayload
import app.vyta.shared.diary.MealSlotPayload
import app.vyta.shared.diary.WaterEntryPayload
import app.vyta.shared.food.Nutrients
import kotlinx.serialization.KSerializer

internal object DiaryEntryRowSpec : RowSpec<DiaryEntryPayload> {
    override val entity = OutboxEntity.DIARY_ENTRY
    override val serializer: KSerializer<DiaryEntryPayload> = DiaryEntryPayload.serializer()

    override fun key(row: DiaryEntryPayload) = row.id

    override fun updatedAt(row: DiaryEntryPayload) = row.updatedAt

    override fun deletedAt(row: DiaryEntryPayload) = row.deletedAt

    override fun isValid(row: DiaryEntryPayload) = PulledRowValidator.diaryEntry(row)

    override fun local(database: VytaDatabase, row: DiaryEntryPayload) =
        database.diaryQueries.selectEntryAnyById(row.id).executeAsOneOrNull()?.let {
            LocalVersion(it.updated_at, it.deleted_at)
        }

    override fun write(context: ApplyContext, row: DiaryEntryPayload) {
        context.database.diaryQueries.upsertEntry(
            Diary_entries(
                id = row.id,
                date = row.date,
                meal_slot = row.mealSlot,
                food_id = row.foodId,
                recipe_id = row.recipeId,
                grams = row.grams,
                unit_id = row.unitId,
                nutrients_snapshot = row.nutrientsSnapshot?.let { VytaJson.encodeToString(Nutrients.serializer(), it) },
                status = row.status,
                created_at = row.createdAt,
                updated_at = row.updatedAt,
                deleted_at = row.deletedAt,
            ),
        )
    }
}

internal object DiaryDayRowSpec : RowSpec<DiaryDayPayload> {
    override val entity = OutboxEntity.DIARY_DAY
    override val serializer: KSerializer<DiaryDayPayload> = DiaryDayPayload.serializer()

    override fun key(row: DiaryDayPayload) = row.date

    override fun updatedAt(row: DiaryDayPayload) = row.updatedAt

    override fun deletedAt(row: DiaryDayPayload): Long? = null

    override fun isValid(row: DiaryDayPayload) = PulledRowValidator.diaryDay(row)

    override fun local(database: VytaDatabase, row: DiaryDayPayload) =
        database.diaryQueries
            .selectDay(row.date)
            .executeAsOneOrNull()
            ?.let { LocalVersion(it.updated_at, null) }

    override fun write(context: ApplyContext, row: DiaryDayPayload) {
        context.database.diaryQueries.upsertDay(Diary_days(row.date, if (row.completed) 1L else 0L, row.updatedAt))
    }
}

internal object WaterEntryRowSpec : RowSpec<WaterEntryPayload> {
    override val entity = OutboxEntity.WATER_ENTRY
    override val serializer: KSerializer<WaterEntryPayload> = WaterEntryPayload.serializer()

    override fun key(row: WaterEntryPayload) = row.id

    override fun updatedAt(row: WaterEntryPayload) = row.updatedAt

    override fun deletedAt(row: WaterEntryPayload) = row.deletedAt

    override fun isValid(row: WaterEntryPayload) = PulledRowValidator.waterEntry(row)

    override fun local(database: VytaDatabase, row: WaterEntryPayload) =
        database.diaryQueries.selectWaterAnyById(row.id).executeAsOneOrNull()?.let {
            LocalVersion(it.updated_at, it.deleted_at)
        }

    override fun write(context: ApplyContext, row: WaterEntryPayload) {
        context.database.diaryQueries.upsertWater(
            Water_entries(row.id, row.date, row.ml.toLong(), row.createdAt, row.updatedAt, row.deletedAt),
        )
    }
}

internal object MealSlotRowSpec : RowSpec<MealSlotPayload> {
    override val entity = OutboxEntity.MEAL_SLOT
    override val serializer: KSerializer<MealSlotPayload> = MealSlotPayload.serializer()

    override fun key(row: MealSlotPayload) = row.key

    override fun updatedAt(row: MealSlotPayload) = row.updatedAt

    override fun deletedAt(row: MealSlotPayload): Long? = null

    override fun isValid(row: MealSlotPayload) = PulledRowValidator.mealSlot(row)

    override fun local(database: VytaDatabase, row: MealSlotPayload) =
        database.mealSlotQueries
            .selectSlot(row.key)
            .executeAsOneOrNull()
            ?.let { LocalVersion(it.updated_at, null) }

    override fun write(context: ApplyContext, row: MealSlotPayload) {
        context.database.mealSlotQueries.upsertSlot(
            Meal_slots(
                row.key,
                row.name,
                row.sortOrder.toLong(),
                row.defaultMinute.toLong(),
                if (row.hidden) 1L else 0L,
                row.updatedAt,
            ),
        )
    }
}

private fun <P : Any> RowSpec<P>.applier(): Pair<String, EntityApplier> = entity.dbValue to TypedApplier(this)

internal fun entityAppliers(): Map<String, EntityApplier> =
    mapOf(
        FoodRowSpec.applier(),
        FoodUnitRowSpec.applier(),
        FavoriteRowSpec.applier(),
        RecipeRowSpec.applier(),
        RecipeItemRowSpec.applier(),
        DiaryEntryRowSpec.applier(),
        DiaryDayRowSpec.applier(),
        WaterEntryRowSpec.applier(),
        MealSlotRowSpec.applier(),
        ProfileRowSpec.applier(),
        GoalPlanRowSpec.applier(),
        WeightEntryRowSpec.applier(),
    )
