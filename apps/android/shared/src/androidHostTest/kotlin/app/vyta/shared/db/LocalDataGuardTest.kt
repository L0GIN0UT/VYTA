package app.vyta.shared.db

import app.vyta.shared.diary.DbTest
import app.vyta.shared.diary.successOrFail
import app.vyta.shared.goals.ActivityLevel
import app.vyta.shared.goals.PlanInput
import app.vyta.shared.goals.Sex
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LocalDataGuardTest : DbTest() {
    @Test
    fun firstLoginAdoptsDataCreatedWhileLoggedOut() =
        runTest {
            add(food().id, 100.0)
            assertNull(env.guard.ownerUserId())

            assertEquals(LoginDataOutcome.ADOPTED, env.guard.onLogin("user-a"))

            assertEquals("user-a", env.guard.ownerUserId())
            assertEquals(1, env.diary.entries(DAY).size)
            assertTrue(env.outbox().isNotEmpty())
        }

    @Test
    fun sameUserKeepsEverything() =
        runTest {
            env.guard.onLogin("user-a")
            add(food().id, 100.0)
            val ops = env.outbox().size

            assertEquals(LoginDataOutcome.UNCHANGED, env.guard.onLogin("user-a"))

            assertEquals(ops, env.outbox().size)
            assertEquals(1, env.diary.entries(DAY).size)
        }

    @Test
    fun profileAndPlansCreatedWhileLoggedOutSurviveAdoptionAndSameUserLogin() =
        runTest {
            env.savePlan(PlanInput(Sex.FEMALE, 30, 168.0, 62.0, ActivityLevel.LIGHT, 0.0)).successOrFail()

            env.guard.onLogin("user-a")
            env.guard.onLogin("user-a")

            assertEquals(1, env.profiles.plans().size)
            assertEquals(
                62.0,
                env.profiles
                    .observeProfile()
                    .first()
                    ?.weightKg,
            )
        }

    @Test
    fun differentUserWipesDataAndOutboxButKeepsSchemaAndMetaAndRequiresReseed() =
        runTest {
            env.guard.onLogin("user-a")
            val oats = food()
            add(oats.id, 100.0)
            env.diary.addWater(DAY, 250)
            env.diary.setCompleted(DAY, true)
            env.foods.toggleFavorite(oats.id)
            env.database.appMetaQueries.upsert("schema", "keep-me")
            env.syncState.set(SyncStateStore.PULL_CURSOR, "42")
            env.savePlan(PlanInput(Sex.FEMALE, 30, 168.0, 62.0, ActivityLevel.LIGHT, 0.0)).successOrFail()

            assertEquals(LoginDataOutcome.WIPED, env.guard.onLogin("user-b"))

            assertEquals("user-b", env.guard.ownerUserId())
            assertTrue(env.outbox().isEmpty())
            assertTrue(env.diary.entries(DAY).isEmpty())
            assertEquals(
                0,
                env.diary
                    .observeDay(DAY)
                    .first()
                    .waterMl,
            )
            assertFalse(
                env.diary
                    .observeDay(DAY)
                    .first()
                    .completed,
            )
            assertNull(env.foods.get(oats.id))
            assertTrue(
                env.foods
                    .observeFavoriteIds()
                    .first()
                    .isEmpty(),
            )
            assertEquals(
                4,
                env.slots
                    .observeSlots()
                    .first()
                    .size,
            ) // re-seeded in the same transaction
            assertNull(env.syncState.get(SyncStateStore.PULL_CURSOR))
            assertNull(env.profiles.observeProfile().first())
            assertTrue(env.profiles.plans().isEmpty())
            assertEquals(
                "keep-me",
                env.database.appMetaQueries
                    .selectValue("schema")
                    .executeAsOne(),
            )

            add(food().id, 10.0) // the database is fully usable again
        }

    @Test
    fun canSyncOnlyForTheOwner() =
        runTest {
            assertFalse(env.guard.canSync("user-a"))
            env.guard.onLogin("user-a")
            assertTrue(env.guard.canSync("user-a"))
            assertFalse(env.guard.canSync("user-b"))
        }

    @Test
    fun syncStateSurvivesSameUserLoginAndIsClearedOnAccountSwitch() =
        runTest {
            env.guard.onLogin("user-a")
            env.syncState.set(SyncStateStore.PULL_CURSOR, "42")
            env.guard.onLogin("user-a")
            assertEquals("42", env.syncState.get(SyncStateStore.PULL_CURSOR))

            env.guard.onLogin("user-b")

            assertNull(env.syncState.get(SyncStateStore.PULL_CURSOR))
        }
}
