package app.vyta.shared.sync

import app.vyta.shared.db.OutboxEntity
import app.vyta.shared.db.VytaDatabase
import app.vyta.shared.goals.GoalPlanPayload
import app.vyta.shared.goals.PROFILE_ENTITY_ID
import app.vyta.shared.goals.ProfilePayload
import app.vyta.shared.goals.toRow
import app.vyta.shared.weight.WeightEntryPayload
import app.vyta.shared.weight.toRow
import kotlinx.serialization.KSerializer

/** The singleton profile: one row, `entity_id` is always "self". Never tombstoned. */
internal object ProfileRowSpec : RowSpec<ProfilePayload> {
    override val entity = OutboxEntity.PROFILE
    override val serializer: KSerializer<ProfilePayload> = ProfilePayload.serializer()

    override fun key(row: ProfilePayload) = PROFILE_ENTITY_ID

    override fun updatedAt(row: ProfilePayload) = row.updatedAt

    override fun deletedAt(row: ProfilePayload): Long? = null

    override fun isValid(row: ProfilePayload) = PulledRowValidator.profile(row)

    override fun local(database: VytaDatabase, row: ProfilePayload) =
        database.profileQueries
            .selectProfile()
            .executeAsOneOrNull()
            ?.let { LocalVersion(it.updated_at, null) }

    override fun write(context: ApplyContext, row: ProfilePayload) {
        context.database.profileQueries.upsertProfile(row.toRow())
    }
}

/**
 * A plan keyed by its start date. Two devices may have created a plan for the same day with different ids: the
 * row is looked up by `valid_from` and written with INSERT OR REPLACE, which also replaces a local row that holds
 * the date under another id (the unique index on `valid_from`), so the winner's id converges on every device.
 */
internal object GoalPlanRowSpec : RowSpec<GoalPlanPayload> {
    override val entity = OutboxEntity.GOAL_PLAN
    override val serializer: KSerializer<GoalPlanPayload> = GoalPlanPayload.serializer()

    override fun key(row: GoalPlanPayload) = row.validFrom

    override fun updatedAt(row: GoalPlanPayload) = row.updatedAt

    override fun deletedAt(row: GoalPlanPayload): Long? = null

    override fun isValid(row: GoalPlanPayload) = PulledRowValidator.goalPlan(row)

    override fun local(database: VytaDatabase, row: GoalPlanPayload) =
        database.profileQueries
            .selectPlanByValidFrom(row.validFrom)
            .executeAsOneOrNull()
            ?.let { LocalVersion(it.updated_at, null) }

    override fun write(context: ApplyContext, row: GoalPlanPayload) {
        context.database.profileQueries.upsertPlan(row.toRow())
    }
}

/**
 * A weigh-in keyed by its day. Plain last-write-wins in both directions (see `shouldApply`): the server revives a
 * tombstoned day when a later weigh-in arrives, so the local row follows the newer of the two.
 */
internal object WeightEntryRowSpec : RowSpec<WeightEntryPayload> {
    override val entity = OutboxEntity.WEIGHT_ENTRY
    override val serializer: KSerializer<WeightEntryPayload> = WeightEntryPayload.serializer()

    override fun key(row: WeightEntryPayload) = row.date

    override fun updatedAt(row: WeightEntryPayload) = row.updatedAt

    override fun deletedAt(row: WeightEntryPayload) = row.deletedAt

    override fun isValid(row: WeightEntryPayload) = PulledRowValidator.weightEntry(row)

    override fun local(database: VytaDatabase, row: WeightEntryPayload) =
        database.weightQueries.selectAnyByDate(row.date).executeAsOneOrNull()?.let {
            LocalVersion(it.updated_at, it.deleted_at)
        }

    override fun write(context: ApplyContext, row: WeightEntryPayload) {
        context.database.weightQueries.upsertWeight(row.toRow())
    }
}
