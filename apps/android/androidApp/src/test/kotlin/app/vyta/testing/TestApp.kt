package app.vyta.testing

import app.cash.sqldelight.db.SqlDriver
import app.vyta.shared.AppBootstrap
import app.vyta.shared.auth.StoredSession
import app.vyta.shared.auth.TokenStore
import app.vyta.shared.auth.User
import app.vyta.shared.common.DomainResult
import app.vyta.shared.db.SyncStateStore
import app.vyta.shared.goals.ActivityLevel
import app.vyta.shared.goals.PlanInput
import app.vyta.shared.goals.SavePlan
import app.vyta.shared.goals.Sex
import kotlinx.coroutines.runBlocking
import org.koin.core.Koin
import org.koin.core.context.GlobalContext
import kotlin.test.fail

/** Arrange helpers for UI tests that talk to the real (fake-platform) object graph started by TestVytaApplication. */
object TestApp {
    val koin: Koin get() = GlobalContext.get()

    inline fun <reified T : Any> get(): T = koin.get()

    private val user = User("user-1", "demo@example.com", "user")

    /** A session that does not need a refresh: the HTTP client of tests only answers 503. */
    fun storeSession() {
        runBlocking { get<TokenStore>().save(StoredSession("access", Long.MAX_VALUE, "refresh", user)) }
    }

    /** Stores a plan, as finishing onboarding would. */
    fun savePlan() {
        val input = PlanInput(Sex.FEMALE, 30, 168.0, 62.0, ActivityLevel.LIGHT, rateKgPerWeek = 0.0)
        runBlocking {
            when (val result = get<SavePlan>()(input)) {
                is DomainResult.Success -> Unit
                is DomainResult.Failure -> fail("could not store the test plan: ${result.error}")
            }
            // The profile and plan ops it queued are dropped: tests that use this arrange their own outbox.
            get<SqlDriver>().execute(null, "DELETE FROM outbox WHERE entity IN ('profile', 'goal_plan')", 0)
        }
    }

    /** What a finished first pull of an account without a plan leaves behind: routing may leave "restoring data". */
    fun completeInitialPull() {
        runBlocking { get<SyncStateStore>().set(SyncStateStore.INITIAL_PULL_COMPLETE, "1") }
    }

    /** What VytaApplication does at start: seed slots, restore the stored session, start the sync lifecycle. */
    fun boot() {
        runBlocking { get<AppBootstrap>().run() }
    }
}
