package app.vyta.shared.db

import app.vyta.shared.AppBootstrap
import app.vyta.shared.auth.AuthFixture
import app.vyta.shared.auth.DefaultAuthRepository
import app.vyta.shared.auth.FakeAuthRepository
import app.vyta.shared.auth.InMemoryTokenStore
import app.vyta.shared.auth.json
import app.vyta.shared.auth.sessionJson
import app.vyta.shared.auth.storedSession
import app.vyta.shared.diary.DbTest
import app.vyta.shared.diary.successOrFail
import app.vyta.shared.goals.ActivityLevel
import app.vyta.shared.goals.PlanInput
import app.vyta.shared.goals.Sex
import app.vyta.shared.sync.SyncLogger
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Signing out takes everything the server has a copy of off the phone, the profile and the goal plans included;
 * only the owner and the server's pause stay. This is what the sign-out dialog and the docs promise.
 */
class LogoutWipeTest : DbTest() {
    private val logged = mutableListOf<String>()
    private val logger =
        object : SyncLogger {
            override fun warn(message: String) {
                logged += message
            }
        }

    private fun repository(offline: Boolean, guard: LocalDataGuard = env.guard): DefaultAuthRepository {
        val fixture =
            AuthFixture(InMemoryTokenStore()) { _ ->
                if (offline) error("offline") else json(sessionJson("acc", "ref"))
            }
        return DefaultAuthRepository(fixture.api, fixture.sessions, guard, fixture.scheduler, fixture.lock, logger)
    }

    private suspend fun planned() {
        env.savePlan(PlanInput(Sex.FEMALE, 30, 168.0, 62.0, ActivityLevel.LIGHT, 0.0)).successOrFail()
    }

    @Test
    fun theGuardWipesSyncedDataIncludingProfileAndPlansButKeepsTheOwner() =
        runTest {
            env.guard.onLogin("user-a")
            add(food().id, 100.0)
            planned()
            env.database.outboxQueries
                .selectAll(MAX)
                .executeAsList()
                .also { assertTrue(it.isNotEmpty()) }

            env.guard.onLogout()

            assertEquals("user-a", env.guard.ownerUserId())
            assertEquals(0, env.diary.entries(DAY).size)
            assertTrue(env.outbox().isEmpty())
            assertNull(env.profiles.observeProfile().first())
            assertEquals(0, env.profiles.plans().size)
            assertTrue(
                env.slots
                    .observeSlots()
                    .first()
                    .isNotEmpty(),
                "default meal slots are back for the next login",
            )
        }

    private suspend fun weighedAndDismissed() {
        val clock = env.clock
        val weights =
            app.vyta.shared.weight.SqlDelightWeightRepository(
                env.database,
                OutboxWriter(env.database.outboxQueries, env.ids, clock),
                clock,
                kotlinx.coroutines.Dispatchers.Unconfined,
            )
        weights.upsert(DAY, 80.0)
        weights.upsert(YESTERDAY, 80.5)
        weights.delete(YESTERDAY)
        env.database.appMetaQueries.upsert(NORM_DISMISSED_KEY, "2026-03-09")
        env.database.appMetaQueries.upsert(NORM_REOPENED_KEY, "plan-1:5")
    }

    private fun reopening() =
        env.database.appMetaQueries
            .selectValue(NORM_REOPENED_KEY)
            .executeAsOneOrNull()

    private fun weightRows() =
        env.database.weightQueries
            .selectAnyByDate(DAY.toString())
            .executeAsOneOrNull()

    private fun dismissal() =
        env.database.appMetaQueries
            .selectValue(NORM_DISMISSED_KEY)
            .executeAsOneOrNull()

    @Test
    fun signingOutWipesWeighInsTombstonesAndTheDismissalDate() =
        runTest {
            env.guard.onLogin("user-a")
            weighedAndDismissed()
            assertTrue(weightRows() != null && dismissal() != null)

            env.guard.onLogout()

            assertNull(weightRows())
            assertNull(
                env.database.weightQueries
                    .selectAnyByDate(YESTERDAY.toString())
                    .executeAsOneOrNull(),
            )
            assertNull(dismissal())
            assertNull(reopening())
            assertTrue(env.outbox().isEmpty())
        }

    @Test
    fun aDifferentUserSigningInWipesWeighInsAndTheDismissalDate() =
        runTest {
            env.guard.onLogin("user-a")
            weighedAndDismissed()

            assertEquals(LoginDataOutcome.WIPED, env.guard.onLogin("someone-else"))

            assertNull(weightRows())
            assertNull(dismissal())
            assertNull(reopening())
        }

    @Test
    fun aWipeThatFailsAtTheDismissalKeyRollsTheWeighInsBack() =
        runTest {
            env.guard.onLogin("user-a")
            weighedAndDismissed()
            env.driver.execute(
                null,
                "CREATE TRIGGER fail_wipe BEFORE DELETE ON app_meta BEGIN SELECT RAISE(ABORT, 'boom'); END",
                0,
            )

            runCatching { env.guard.onLogout() }

            // The weigh-ins are wiped before the dismissal key; it is one transaction, so nothing stays half-wiped.
            assertTrue(weightRows() != null)
            assertEquals("2026-03-09", dismissal())
        }

    @Test
    fun signingOutOfflineStillWipesTheSyncedData() =
        runTest {
            repository(offline = false).login("a@b.ru", "pw")
            add(food().id, 100.0)
            planned()

            repository(offline = true).logout()

            assertEquals(0, env.diary.entries(DAY).size)
            assertTrue(env.outbox().isEmpty())
            assertEquals(0, env.profiles.plans().size)
        }

    @Test
    fun theSameUserSigningBackInStartsEmptyUntilTheInitialPull() =
        runTest {
            val repository = repository(offline = false)
            repository.login("a@b.ru", "pw")
            add(food().id, 100.0)
            planned()

            repository.logout()
            repository.login("a@b.ru", "pw")

            assertEquals("u-1", env.guard.ownerUserId())
            assertEquals(0, env.diary.entries(DAY).size)
            assertEquals(0, env.profiles.plans().size, "restored by the initial pull, not kept on the phone")
        }

    @Test
    fun aDifferentUserSigningInAfterwardsWipesTheProfileAndPlansToo() =
        runTest {
            repository(offline = false).login("a@b.ru", "pw")
            planned()
            repository(offline = false).logout()

            assertEquals(LoginDataOutcome.WIPED, env.guard.onLogin("someone-else"))

            assertEquals(0, env.profiles.plans().size)
            assertNull(env.profiles.observeProfile().first())
        }

    @Test
    fun aWipeThatFailsIsLoggedByClassNameAndRepeatedOnTheNextStart() =
        runTest {
            repository(offline = false).login("a@b.ru", "pw")
            add(food().id, 100.0)
            planned()
            // A wipe cut short after its marker was stored.
            val failing =
                object : LocalDataGuard by env.guard {
                    override suspend fun onLogout() {
                        env.database.appMetaQueries.upsert(WIPE_PENDING_KEY, "1")
                        error("disk full")
                    }
                }

            repository(offline = true, guard = failing).logout()

            assertEquals(listOf("sign-out wipe failed: IllegalStateException"), logged)
            assertEquals(1, env.diary.entries(DAY).size, "the data is still there until the wipe is repeated")

            env.guard.finishPendingWipe()

            assertEquals(0, env.diary.entries(DAY).size)
            assertEquals(0, env.profiles.plans().size)
            assertNull(
                env.database.appMetaQueries
                    .selectValue(WIPE_PENDING_KEY)
                    .executeAsOneOrNull(),
            )
        }

    @Test
    fun aPendingWipeIsAlsoFinishedBeforeTheNextLogin() =
        runTest {
            env.guard.onLogin("user-a")
            add(food().id, 100.0)
            env.database.appMetaQueries.upsert(WIPE_PENDING_KEY, "1")

            assertEquals(LoginDataOutcome.UNCHANGED, env.guard.onLogin("user-a"))

            assertEquals(0, env.diary.entries(DAY).size)
        }

    @Test
    fun theMarkerIsStoredBeforeTheSessionIsClearedAndAKilledProcessIsWipedAtNextStart() =
        runTest {
            val store = InMemoryTokenStore(storedSession())
            val fixture = AuthFixture(store) { _ -> error("offline") }
            fixture.sessions.restore()
            add(food().id, 100.0)
            var sessionAtMark: Boolean? = null
            val marking =
                object : LocalDataGuard by env.guard {
                    override suspend fun markWipePending() {
                        sessionAtMark = store.session != null
                        env.guard.markWipePending()
                    }

                    // The process is killed right after the session was cleared: the wipe never runs.
                    override suspend fun onLogout() = Unit
                }
            DefaultAuthRepository(fixture.api, fixture.sessions, marking, fixture.scheduler, fixture.lock, logger)
                .logout()

            assertEquals(true, sessionAtMark, "the marker is written while the session still exists")
            assertEquals(1, env.diary.entries(DAY).size, "nothing was wiped yet")

            AppBootstrap(FakeAuthRepository(), env.slots, { env.guard.finishPendingWipe() }) {}.run()

            assertEquals(0, env.diary.entries(DAY).size)
        }

    @Test
    fun aWipeTransactionThatFailsKeepsTheMarkerAndTheData() =
        runTest {
            env.guard.onLogin("user-a")
            add(food().id, 100.0)
            env.driver.execute(
                null,
                "CREATE TRIGGER fail_wipe BEFORE DELETE ON diary_entries BEGIN SELECT RAISE(ABORT, 'boom'); END",
                0,
            )

            val failure = runCatching { env.guard.onLogout() }

            assertTrue(failure.isFailure)
            assertEquals(1, env.diary.entries(DAY).size, "the failed wipe rolled back")
            assertEquals(
                "1",
                env.database.appMetaQueries
                    .selectValue(WIPE_PENDING_KEY)
                    .executeAsOneOrNull(),
            )

            env.driver.execute(null, "DROP TRIGGER fail_wipe", 0)
            env.guard.finishPendingWipe()

            assertEquals(0, env.diary.entries(DAY).size)
            assertNull(
                env.database.appMetaQueries
                    .selectValue(WIPE_PENDING_KEY)
                    .executeAsOneOrNull(),
            )
        }

    @Test
    fun theServersRetryAfterPauseSurvivesTheSignOutWipe() =
        runTest {
            env.guard.onLogin("user-a")
            env.syncState.set(SyncStateStore.NOT_BEFORE, "1234")
            env.syncState.set(SyncStateStore.LAST_SUCCESS_AT, "99")

            env.guard.onLogout()

            assertEquals("1234", env.syncState.get(SyncStateStore.NOT_BEFORE))
            assertNull(env.syncState.get(SyncStateStore.LAST_SUCCESS_AT))
        }

    private companion object {
        const val MAX = 1000L
    }
}
