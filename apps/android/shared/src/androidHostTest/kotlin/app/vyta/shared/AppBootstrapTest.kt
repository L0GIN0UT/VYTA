package app.vyta.shared

import app.vyta.shared.auth.FakeAuthRepository
import app.vyta.shared.diary.MealSlotRepository
import app.vyta.shared.diary.TestEnv
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class AppBootstrapTest {
    private val env = TestEnv()

    @AfterTest
    fun close() = env.close()

    @Test
    fun seedsSlotsBeforeRestoringTheSessionAndThenStartsSync() =
        runTest {
            val auth = FakeAuthRepository()
            val recording =
                object : MealSlotRepository by env.slots {
                    override suspend fun ensureDefaults() {
                        auth.journal += "seed"
                        env.slots.ensureDefaults()
                    }
                }

            AppBootstrap(auth, recording) { auth.journal += "sync-start" }.run()

            assertEquals(listOf("seed", "restore", "sync-start"), auth.journal)
            assertEquals(
                4,
                env.slots
                    .observeSlots()
                    .first()
                    .size,
            )
        }

    @Test
    fun appliesTheUpgradeStepBeforeTheSessionIsRestoredSoRoutingNeverSeesTheOldFlag() =
        runTest {
            val auth = FakeAuthRepository()

            AppBootstrap(
                auth,
                env.slots,
                afterUpgrade = { auth.journal += "upgrade" },
            ) { auth.journal += "sync-start" }.run()

            assertEquals(listOf("upgrade", "restore", "sync-start"), auth.journal)
        }

    @Test
    fun stillRestoresAndStartsSyncWhenSeedingFails() =
        runTest {
            val auth = FakeAuthRepository()
            val broken =
                object : MealSlotRepository by env.slots {
                    override suspend fun ensureDefaults() = error("disk full")
                }
            var started = false

            assertFailsWith<IllegalStateException> { AppBootstrap(auth, broken) { started = true }.run() }

            assertEquals(listOf("restore"), auth.journal)
            assertEquals(true, started)
        }
}
