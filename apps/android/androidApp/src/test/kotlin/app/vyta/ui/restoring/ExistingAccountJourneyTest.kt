package app.vyta.ui.restoring

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.printToString
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.vyta.MainActivity
import app.vyta.R
import app.vyta.shared.goals.ObserveHasPlan
import app.vyta.shared.sync.PullChangeDto
import app.vyta.shared.sync.PullResponse
import app.vyta.shared.sync.PushOpDto
import app.vyta.shared.sync.PushResponse
import app.vyta.shared.sync.SyncApi
import app.vyta.shared.sync.SyncResult
import app.vyta.testing.FakeAuthApi
import app.vyta.testing.TestApp
import app.vyta.ui.auth.AuthTags
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import kotlin.test.assertTrue

/** An existing account signs in on a phone without a plan: it waits for the first pull and never sees onboarding. */
@RunWith(RobolectricTestRunner::class)
class ExistingAccountJourneyTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val auth = FakeAuthApi()
    private val pullGate = CompletableDeferred<Unit>()
    private var scenario: ActivityScenario<MainActivity>? = null

    /** The server's whole history of the account: a profile and one plan, delivered once the test opens the gate. */
    private val server =
        object : SyncApi {
            override suspend fun push(ops: List<PushOpDto>): SyncResult<PushResponse> =
                SyncResult.Success(PushResponse(emptyList(), serverTime = 1L))

            override suspend fun pull(cursor: String?, limit: Int): SyncResult<PullResponse> {
                pullGate.await()
                return SyncResult.Success(PullResponse(history(), "c1", hasMore = false))
            }
        }

    @After
    fun close() {
        scenario?.close()
    }

    private fun text(
        @StringRes id: Int,
    ) = ApplicationProvider.getApplicationContext<Context>().getString(id)

    private fun waitForTag(tag: String) =
        compose.waitUntil(WAIT_MILLIS) { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }

    private fun type(tag: String, value: String) {
        waitForTag(tag)
        compose
            .onNode(
                hasSetTextAction() and (hasTestTag(tag) or hasAnyAncestor(hasTestTag(tag))),
            ).performTextInput(value)
    }

    @Test
    fun signingInOnANewPhoneWaitsForThePullAndLandsInTheDiaryNeverInOnboarding() {
        auth.install()
        TestApp.koin.loadModules(listOf(module { single<SyncApi> { server } }))
        TestApp.boot()
        scenario = ActivityScenario.launch(MainActivity::class.java)

        waitForTag(AuthTags.WELCOME_LOGIN)
        compose.onNodeWithTag(AuthTags.WELCOME_LOGIN).performClick()
        type(AuthTags.LOGIN_EMAIL, "demo@example.com")
        type(AuthTags.LOGIN_PASSWORD, "whatever-password")
        compose.onNodeWithTag(AuthTags.LOGIN_SUBMIT).performClick()

        waitForTag(RestoringDataTags.SCREEN)
        compose.onAllNodesWithText(text(R.string.about_title)).assertCountEquals(0)

        pullGate.complete(Unit)

        compose.waitUntil(WAIT_MILLIS) {
            compose.onAllNodesWithText(text(R.string.nav_diary)).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onAllNodesWithText(text(R.string.about_title)).assertCountEquals(0)
        assertTrue(runBlocking { TestApp.get<ObserveHasPlan>()().first() })
    }

    private fun history(): List<PullChangeDto> =
        listOf(
            PullChangeDto(
                "profile",
                "self",
                "op-profile",
                JsonObject(
                    mapOf(
                        "sex" to JsonPrimitive("female"),
                        "age_years" to JsonPrimitive(30),
                        "age_recorded_on" to JsonPrimitive("2026-03-10"),
                        "height_cm" to JsonPrimitive(168.0),
                        "weight_kg" to JsonPrimitive(62.0),
                        "activity" to JsonPrimitive("light"),
                        "updated_at" to JsonPrimitive(PROFILE_UPDATED_AT),
                    ),
                ),
            ),
            PullChangeDto(
                "goal_plan",
                "2026-03-10",
                "op-plan",
                JsonObject(
                    mapOf(
                        "id" to JsonPrimitive("019ab697-e80b-7ab0-8ab0-5f000000000b"),
                        "valid_from" to JsonPrimitive("2026-03-10"),
                        "goal_type" to JsonPrimitive("maintain"),
                        "rate_kg_week" to JsonPrimitive(0.0),
                        "effective_rate_kg_week" to JsonPrimitive(0.0),
                        "protein_g_kg" to JsonPrimitive(1.8),
                        "fat_g_kg" to JsonPrimitive(0.8),
                        "bmr" to JsonPrimitive(1359.0),
                        "tdee" to JsonPrimitive(1868.0),
                        "kcal_target" to JsonPrimitive(1870),
                        "protein_g" to JsonPrimitive(112),
                        "fat_g" to JsonPrimitive(50),
                        "carb_g" to JsonPrimitive(244),
                        "below_floor_confirmed" to JsonPrimitive(false),
                        "created_at" to JsonPrimitive(PROFILE_UPDATED_AT),
                        "updated_at" to JsonPrimitive(PROFILE_UPDATED_AT),
                    ),
                ),
            ),
        )

    private companion object {
        const val WAIT_MILLIS = 5_000L
        const val PROFILE_UPDATED_AT = 1_773_144_000_000L
    }
}
