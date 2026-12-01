package app.vyta.ui

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import app.vyta.R
import app.vyta.shared.presentation.UserMessage
import app.vyta.shared.presentation.UserMessages
import app.vyta.shared.presentation.app.AppDestination
import app.vyta.shared.presentation.food.ManualFoodPrefill
import app.vyta.shared.sync.SyncLogger
import app.vyta.ui.diary.DiaryTags
import app.vyta.ui.food.FoodTags
import app.vyta.ui.mealedit.MealEditTags
import app.vyta.ui.nav.ComingSoonFeature
import app.vyta.ui.nav.VytaNavigator
import app.vyta.ui.profile.ProfileTags
import app.vyta.ui.progress.ProgressTags
import app.vyta.ui.scanner.ScannerTags
import app.vyta.ui.theme.VytaTheme
import kotlinx.datetime.LocalDate
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Root graph switching, tabs, pushed screens and the "soon" sheet, on the real navigation graph with stub screens. */
@RunWith(RobolectricTestRunner::class)
class VytaAppNavigationTest {
    @get:Rule
    val compose = createComposeRule()

    private val destination = mutableStateOf<AppDestination>(AppDestination.Loading)
    private val messages =
        UserMessages(
            object : SyncLogger {
                override fun warn(message: String) = Unit
            },
        )
    private lateinit var nav: NavHostController
    private lateinit var navigator: VytaNavigator
    private val date = LocalDate(2026, 3, 10)

    private fun text(
        @StringRes id: Int,
        vararg args: Any,
    ) = ApplicationProvider.getApplicationContext<Context>().getString(id, *args)

    private fun start(initial: AppDestination) {
        destination.value = initial
        compose.setContent {
            nav = rememberNavController()
            navigator = VytaNavigator(nav)
            VytaTheme { VytaApp(destination.value, messages.messages, navController = nav) }
        }
    }

    private fun assertShown(
        @StringRes id: Int,
    ) = compose.onNodeWithText(text(id)).assertExists()

    private fun assertTagShown(tag: String) {
        compose.waitUntil { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun assertNotShown(
        @StringRes id: Int,
    ) = compose.onAllNodesWithText(text(id)).assertCountEquals(0)

    private fun assertDiaryShown() = compose.onNodeWithTag(DiaryTags.SCREEN).assertExists()

    private fun assertDiaryNotShown() = compose.onAllNodesWithTag(DiaryTags.SCREEN).assertCountEquals(0)

    @Test
    fun aMealOpensTheEditorAndBackReturnsToTheDiary() {
        start(AppDestination.Main)

        compose.runOnIdle { navigator.openMealEdit(date, "lunch") }
        compose.onNodeWithTag(MealEditTags.SCREEN).assertExists()

        compose.runOnIdle { navigator.back() }
        assertDiaryShown()
    }

    @Test
    fun nothingIsShownWhileTheSessionIsStillBeingRestored() {
        start(AppDestination.Loading)

        assertNotShown(R.string.welcome_title)
        assertDiaryNotShown()
    }

    @Test
    fun theRestoredDestinationIsShownDirectlyWithoutPassingThroughAnotherGraph() {
        start(AppDestination.Main)

        assertDiaryShown()
        assertNotShown(R.string.welcome_title)
    }

    @Test
    fun theRootGraphFollowsTheDerivedDestinationAndDropsTheOldBackStack() {
        start(AppDestination.Auth)
        assertShown(R.string.welcome_title)

        destination.value = AppDestination.Onboarding
        compose.waitForIdle()
        assertShown(R.string.about_title)
        assertNotShown(R.string.welcome_title)

        destination.value = AppDestination.Main
        compose.waitForIdle()
        assertDiaryShown()
        assertNull(nav.previousBackStackEntry, "the previous graph must not stay on the back stack")

        destination.value = AppDestination.Auth
        compose.waitForIdle()
        assertShown(R.string.welcome_title)
        assertDiaryNotShown()
    }

    @Test
    fun theBottomBarIsOnlyOnTheThreeTabs() {
        start(AppDestination.Main)
        compose.onNodeWithText(text(R.string.nav_progress)).assertExists()

        compose.runOnIdle { navigator.openSearch(date, "lunch") }
        assertTagShown(FoodTags.SEARCH_FIELD)
        compose.onAllNodesWithText(text(R.string.nav_progress)).assertCountEquals(0)

        compose.runOnIdle { navigator.back() }
        compose.onNodeWithText(text(R.string.nav_progress)).assertExists()
    }

    @Test
    fun tabsSwitchScreens() {
        start(AppDestination.Main)

        compose.onNodeWithText(text(R.string.nav_profile)).performClick()
        compose.onNodeWithTag(ProfileTags.SCREEN).assertExists()

        compose.onNodeWithText(text(R.string.nav_progress)).performClick()
        compose.onNodeWithTag(ProgressTags.SCREEN).assertExists()

        compose.onNodeWithText(text(R.string.nav_diary)).performClick()
        assertDiaryShown()
    }

    @Test
    fun everyPushedRouteOpensItsScreenAndBackReturns() {
        start(AppDestination.Main)
        val opens =
            listOf<Pair<() -> Unit, Any>>(
                { navigator.openSearch(date, null) } to FoodTags.SEARCH_FIELD,
                { navigator.openProduct("food-1", date, "lunch") } to FoodTags.PRODUCT_NOT_FOUND,
                { navigator.openManualFood(date, "lunch", "Борщ") } to FoodTags.MANUAL_SCREEN,
                { navigator.openScanner(date, "lunch") } to ScannerTags.SCREEN,
            )
        opens.forEach { (open, title) ->
            compose.runOnIdle(open)
            if (title is String) assertTagShown(title) else assertShown(title as Int)
            compose.runOnIdle { navigator.back() }
            assertDiaryShown()
        }
    }

    @Test
    fun editingTheGoalOverMainDoesNotKickTheUserOutOfMain() {
        start(AppDestination.Main)

        compose.runOnIdle { navigator.open(app.vyta.ui.settings.EditGoalRoute) }
        assertShown(R.string.edit_goal_title)

        // The plan is saved while editing: the derived destination is Main again, which must keep the editor open.
        destination.value = AppDestination.Main
        compose.waitForIdle()
        assertShown(R.string.edit_goal_title)

        compose.runOnIdle { navigator.back() }
        assertDiaryShown()
    }

    @Test
    fun theSoonSheetNamesTheFeatureAndClosesWithItsButton() {
        start(AppDestination.Main)

        compose.runOnIdle { navigator.openComingSoon(ComingSoonFeature.PHOTO) }
        assertShown(R.string.coming_soon_photo)
        compose.onNodeWithText(text(R.string.coming_soon_title)).assertExists()

        compose.onNodeWithText(text(R.string.action_ok)).performClick()
        compose.waitForIdle()
        assertNotShown(R.string.coming_soon_photo)
        assertDiaryShown()
    }

    @Test
    fun theSoonSheetOfAFoodFeatureOffersSearchForTheMealTheUserCameFrom() {
        start(AppDestination.Main)

        compose.runOnIdle { navigator.openComingSoon(ComingSoonFeature.PHOTO, date, "lunch") }
        compose.onNodeWithText(text(R.string.coming_soon_meanwhile)).assertExists()

        compose.onAllNodesWithText(text(R.string.coming_soon_search)).onLast().performClick()
        compose.waitForIdle()

        assertTagShown(FoodTags.SEARCH_FIELD)
        assertNotShown(R.string.coming_soon_photo)
    }

    @Test
    fun aDraftFormOpensOnceAndAnIgnoredSecondCallSaysSo() {
        start(AppDestination.Main)
        val results = mutableListOf<Boolean>()

        compose.runOnIdle {
            val draft = ManualFoodPrefill(gtin = "4006381333931")
            results += navigator.openManualFood(date, "lunch", draft, review = false)
            results += navigator.openManualFood(date, "lunch", draft, review = false)
        }

        assertEquals(listOf(true, false), results)
    }

    @Test
    fun theTabBarStaysWhileASheetIsOpenOverATab() {
        start(AppDestination.Main)

        compose.runOnIdle { navigator.openComingSoon(ComingSoonFeature.ADMIN) }

        compose.onNodeWithText(text(R.string.nav_progress)).assertExists()
    }

    @Test
    fun aDoubleBackPopsOnlyOneScreen() {
        start(AppDestination.Main)
        compose.runOnIdle { navigator.openSearch(date, null) }
        compose.runOnIdle { navigator.openManualFood(date, "lunch") }

        compose.runOnIdle {
            navigator.back()
            navigator.back()
        }
        compose.waitForIdle()

        assertTagShown(FoodTags.SEARCH_FIELD)
    }

    @Test
    fun aDoubleOpenPushesTheScreenOnlyOnce() {
        start(AppDestination.Main)

        compose.runOnIdle {
            navigator.openSearch(date, null)
            navigator.openSearch(date, null)
        }
        compose.waitForIdle()
        compose.runOnIdle { navigator.back() }
        compose.waitForIdle()

        assertDiaryShown()
    }

    @Test
    fun pressingUndoOnALoggedEntryReportsItsId() {
        val undone = mutableListOf<String>()
        destination.value = AppDestination.Main
        compose.setContent {
            nav = rememberNavController()
            navigator = VytaNavigator(nav)
            VytaTheme {
                VytaApp(destination.value, messages.messages, onUndoEntry = { undone += it }, navController = nav)
            }
        }

        messages.post(UserMessage.EntryLogged("entry-7", "lunch", 480))
        compose.waitUntil { compose.onAllNodes(hasText(text(R.string.action_undo))).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(text(R.string.action_undo)).performClick()
        compose.waitForIdle()

        assertEquals(listOf("entry-7"), undone)
    }

    @Test
    fun aLaterLoadingStateDoesNotTearTheScreenDown() {
        start(AppDestination.Main)
        compose.runOnIdle { navigator.openSearch(date, null) }

        destination.value = AppDestination.Loading
        compose.waitForIdle()

        assertTagShown(FoodTags.SEARCH_FIELD)
    }

    @Test
    fun appLevelMessagesAppearAsASnackbarWithTheirOwnText() {
        start(AppDestination.Main)

        messages.post(UserMessage.EntryLogged("entry-1", "lunch", 480))

        val expected =
            text(R.string.message_entry_logged, text(R.string.message_logged_lunch), text(R.string.message_kcal, "480"))
        compose.waitUntil { compose.onAllNodes(hasText(expected)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(expected).assertExists()
    }
}
