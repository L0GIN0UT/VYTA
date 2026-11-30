@file:Suppress("MagicNumber")

package app.vyta.shared.sync

import app.vyta.shared.db.OutboxEntity
import app.vyta.shared.db.SyncStateStore
import app.vyta.shared.db.VytaJson
import app.vyta.shared.diary.TestEnv
import app.vyta.shared.diary.successOrFail
import app.vyta.shared.goals.ActivityLevel
import app.vyta.shared.goals.GoalPlanPayload
import app.vyta.shared.goals.PlanInput
import app.vyta.shared.goals.ProfilePayload
import app.vyta.shared.goals.Sex
import app.vyta.shared.goals.toPayload
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.jsonObject
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val USER = "user-1"
private const val DAY = "2026-03-10"

private fun input(weight: Double = 62.0, rate: Double = 0.0) =
    PlanInput(Sex.FEMALE, 30, 168.0, weight, ActivityLevel.LIGHT, rate)

/** Profile and goal-plan sync: repository ops, pull application and cross-device convergence. */
class GoalsSyncTest {
    private val env = TestEnv()
    private val logger = RecordingSyncLogger()
    private val applier get() = PullApplier(env.database, Dispatchers.Unconfined, logger)

    @AfterTest
    fun close() = env.close()

    private fun <T> change(
        entity: OutboxEntity,
        entityId: String,
        opId: String,
        serializer: KSerializer<T>,
        payload: T,
    ) = PullChangeDto(entity.dbValue, entityId, opId, VytaJson.encodeToJsonElement(serializer, payload).jsonObject)

    private fun profilePayload(updatedAt: Long, weight: Double = 70.0) =
        ProfilePayload("male", 35, DAY, 180.0, weight, "moderate", updatedAt)

    private fun planPayload(
        id: String,
        updatedAt: Long,
        kcal: Int = 2200,
        validFrom: String = DAY,
    ) = GoalPlanPayload(
        id,
        validFrom,
        "maintain",
        0.0,
        0.0,
        1.8,
        0.8,
        1700.0,
        2300.0,
        kcal,
        126,
        56,
        300,
        false,
        null,
        1,
        updatedAt,
    )

    private fun page(vararg changes: PullChangeDto) = PullResponse(changes.toList(), "c1", false)

    @Test
    fun savingAPlanWritesProfilePlanAndTwoOpsInOneStep() =
        runTest {
            env.guard.onLogin(USER)

            val saved = env.savePlan(input()).successOrFail().plan

            val ops = env.outbox()
            assertEquals(listOf("profile", "goal_plan"), ops.map { it.entity })
            assertEquals(listOf("self", saved.validFrom.toString()), ops.map { it.entity_id })
            assertEquals(
                saved.toPayload(),
                VytaJson.decodeFromString(GoalPlanPayload.serializer(), ops[1].payload),
            )
            assertEquals(
                env.profiles
                    .observeProfile()
                    .first()
                    ?.toPayload(),
                VytaJson.decodeFromString(ProfilePayload.serializer(), ops[0].payload),
            )
        }

    @Test
    fun savingAgainKeepsThePlanIdAndUpdatedAtGrowsEvenWhenTheClockWentBack() =
        runTest {
            val first = env.savePlan(input()).successOrFail().plan
            val profileBefore = env.profiles.observeProfile().first()
            env.clock.millis -= 60_000

            val second = env.savePlan(input(weight = 61.0)).successOrFail().plan

            assertEquals(first.id, second.id)
            assertTrue(second.updatedAt > first.updatedAt)
            assertTrue(
                env.profiles
                    .observeProfile()
                    .first()!!
                    .updatedAt > profileBefore!!.updatedAt,
            )
            assertEquals(4, env.outbox().size)
        }

    @Test
    fun pullingAProfileAndPlansWritesThemWithoutTouchingTheOutbox() =
        runTest {
            env.guard.onLogin(USER)
            val result =
                applier.apply(
                    USER,
                    page(
                        change(OutboxEntity.PROFILE, "self", "op-1", ProfilePayload.serializer(), profilePayload(5)),
                        change(
                            OutboxEntity.GOAL_PLAN,
                            DAY,
                            "op-2",
                            GoalPlanPayload.serializer(),
                            planPayload("019ab697-e80a-7aa0-8aa0-5f0000000001", 6),
                        ),
                    ),
                )

            assertEquals(PageResult.Applied(2, 0), result)
            assertEquals(
                70.0,
                env.profiles
                    .observeProfile()
                    .first()
                    ?.weightKg,
            )
            assertEquals(
                "019ab697-e80a-7aa0-8aa0-5f0000000001",
                env.profiles
                    .plans()
                    .single()
                    .id,
            )
            assertTrue(env.outbox().isEmpty())
        }

    @Test
    fun aPulledPlanReplacesALocalOneOfTheSameDayUnderAnotherId() =
        runTest {
            env.guard.onLogin(USER)
            env.savePlan(input()).successOrFail()
            env.database.outboxQueries.deleteByOpId(env.outbox().first().op_id)
            env.database.outboxQueries.deleteByOpId(env.outbox().first().op_id)
            val local = env.profiles.plans().single()

            applier.apply(
                USER,
                page(
                    change(
                        OutboxEntity.GOAL_PLAN,
                        local.validFrom.toString(),
                        "op-9",
                        GoalPlanPayload.serializer(),
                        planPayload(
                            "019ab697-e80a-7aa0-8aa0-5f0000000002",
                            local.updatedAt + 1,
                            kcal = 2400,
                            validFrom = local.validFrom.toString(),
                        ),
                    ),
                ),
            )

            val plan = env.profiles.plans().single()
            assertEquals("019ab697-e80a-7aa0-8aa0-5f0000000002", plan.id)
            assertEquals(2400, plan.kcalTarget)
        }

    @Test
    fun invalidPulledRowsAreSkippedLoggedAndMarkTheRePull() =
        runTest {
            env.guard.onLogin(USER)
            val badPlan = planPayload("019ab697-e80a-7aa0-8aa0-5f0000000003", 6, kcal = 99_999)
            val badProfile = profilePayload(5).copy(heightCm = 5.0)

            val result =
                applier.apply(
                    USER,
                    page(
                        change(OutboxEntity.PROFILE, "self", "op-1", ProfilePayload.serializer(), badProfile),
                        change(OutboxEntity.GOAL_PLAN, DAY, "op-2", GoalPlanPayload.serializer(), badPlan),
                        change(
                            OutboxEntity.GOAL_PLAN,
                            "2026-01-01",
                            "op-3",
                            GoalPlanPayload.serializer(),
                            planPayload("p", 7),
                        ),
                    ),
                )

            assertEquals(PageResult.Applied(0, 3), result)
            assertNull(env.profiles.observeProfile().first())
            assertTrue(env.profiles.plans().isEmpty())
            assertEquals("1", env.syncState.get(SyncStateStore.PULL_SKIPPED))
            assertEquals(3, logger.messages.size)
        }

    @Test
    fun anOlderServerProfileDoesNotOverwriteAPendingLocalEdit() =
        runTest {
            env.guard.onLogin(USER)
            env.savePlan(input(weight = 62.0)).successOrFail()
            val local = env.profiles.observeProfile().first()!!

            applier.apply(
                USER,
                page(
                    change(
                        OutboxEntity.PROFILE,
                        "self",
                        "op-old",
                        ProfilePayload.serializer(),
                        profilePayload(local.updatedAt - 1, weight = 99.0),
                    ),
                ),
            )

            assertEquals(
                62.0,
                env.profiles
                    .observeProfile()
                    .first()
                    ?.weightKg,
            )
        }

    /** One phone with its own database, syncing against the shared fake server. */
    private class Phone(
        server: SyncApi,
    ) {
        val env = TestEnv()
        private val log = RecordingSyncLogger()
        private val auth = FakeAuthRepository()
        private val engine =
            SyncEngine(
                auth,
                env.guard,
                server,
                OutboxPusher(env.database, server, Dispatchers.Unconfined),
                PullApplier(env.database, Dispatchers.Unconfined, log),
                env.syncState,
                log,
                env.clock,
                SyncLock(),
                RequeueDeadOps(env.database, Dispatchers.Unconfined),
                "1.0",
            )

        suspend fun signIn() {
            env.slots.ensureDefaults()
            env.guard.onLogin(USER)
            auth.signIn(USER)
        }

        suspend fun sync() = engine.sync()
    }

    @Test
    fun twoPhonesPlanningTheSameDayConvergeOnOneWinner() =
        runTest {
            val server = FakeSyncServer()
            val a = Phone(server).also { it.signIn() }
            val b = Phone(server).also { it.signIn() }
            a.env.clock.millis += 1_000
            b.env.clock.millis += 5_000
            a.env.savePlan(input(weight = 60.0)).successOrFail()
            b.env.savePlan(input(weight = 65.0)).successOrFail()
            assertNotEquals(
                a.env.profiles
                    .plans()
                    .single()
                    .id,
                b.env.profiles
                    .plans()
                    .single()
                    .id,
            )

            a.sync()
            b.sync()
            a.sync()
            b.sync()

            val planA =
                a.env.profiles
                    .plans()
                    .single()
            val planB =
                b.env.profiles
                    .plans()
                    .single()
            assertEquals(planA, planB)
            assertEquals(
                a.env.profiles
                    .observeProfile()
                    .first(),
                b.env.profiles
                    .observeProfile()
                    .first(),
            )
            assertEquals(
                65.0,
                a.env.profiles
                    .observeProfile()
                    .first()
                    ?.weightKg,
                "the later edit wins",
            )
            assertNotNull(server.row("goal_plan", planA.validFrom.toString()))
        }

    @Test
    fun aNewPhoneRestoresTheProfileAndPlansByTheInitialPull() =
        runTest {
            val server = FakeSyncServer()
            val old = Phone(server).also { it.signIn() }
            old.env.savePlan(input()).successOrFail()
            old.sync()
            val fresh = Phone(server).also { it.signIn() }
            assertTrue(
                fresh.env.profiles
                    .plans()
                    .isEmpty(),
            )

            fresh.sync()

            assertEquals(old.env.profiles.plans(), fresh.env.profiles.plans())
            assertEquals("1", fresh.env.syncState.get(SyncStateStore.INITIAL_PULL_COMPLETE))
        }
}
