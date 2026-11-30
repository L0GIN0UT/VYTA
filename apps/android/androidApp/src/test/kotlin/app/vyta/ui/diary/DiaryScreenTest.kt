package app.vyta.ui.diary

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import app.vyta.R
import app.vyta.shared.db.VytaDatabase
import app.vyta.shared.diary.DefaultMealSlot
import app.vyta.shared.presentation.diary.UNSENT_BANNER_DELAY_MILLIS
import app.vyta.shared.settings.SettingsStore
import app.vyta.shared.sync.NetworkMonitor
import app.vyta.shared.sync.SyncScheduler
import app.vyta.testing.FakeNetworkMonitor
import app.vyta.testing.RecordingScheduler
import app.vyta.testing.TestApp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals

private const val WATER_STEP_ML = 250

/** The diary on the real object graph; a tall screen so the whole list is composed. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w390dp-h1600dp")
class DiaryScreenTest : DiaryUiTestBase() {
    private fun tagCount(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().size

    private val dinnerName = DefaultMealSlot.defaults.first { it.key == "dinner" }.name

    /** A change must wait a few seconds before the "unsent" strip shows; the test lets that time pass. */
    private fun settleSyncStrip() {
        ShadowLooper.idleMainLooper(UNSENT_BANNER_DELAY_MILLIS + 1, TimeUnit.MILLISECONDS)
        compose.waitForIdle()
    }

    @Test
    fun repeatingYesterdaysMealCopiesItIntoToday() {
        startDiary {
            log(food("Творог"), 200.0, date = YESTERDAY, slot = "dinner")
        }
        val repeat = text(R.string.diary_meal_repeat_description, dinnerName)

        compose.onNodeWithContentDescription(repeat).performClick()
        compose.waitForIdle()

        runBlocking { assertEquals(1, diary().entries(TODAY, "dinner").size) }
        compose.onAllNodesWithContentDescription(repeat).assertCountEquals(0)
        compose.onNodeWithTag(DiaryTags.meal("dinner")).assertIsDisplayed()
    }

    @Test
    fun theRepeatIsUndoneFromTheSnackbar() {
        startDiary { log(food("Творог"), 200.0, date = YESTERDAY, slot = "dinner") }

        compose.onNodeWithContentDescription(text(R.string.diary_meal_repeat_description, dinnerName)).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.action_undo)).performClick()
        compose.waitForIdle()

        runBlocking { assertEquals(0, diary().entries(TODAY, "dinner").size) }
    }

    @Test
    fun addingWaterWritesAGlassAndUndoTakesItBack() {
        startDiary()
        assertWater("0")

        compose.onNodeWithTag(DiaryTags.WATER_ADD).performClick()
        compose.waitForIdle()

        runBlocking { assertEquals(WATER_STEP_ML, diary().observeDay(TODAY).first().waterMl) }
        assertWater("0,25")

        compose.onNodeWithText(text(R.string.action_undo)).performClick()
        compose.waitForIdle()
        assertWater("0")
    }

    private fun assertWater(drunkLitres: String) {
        val expected = text(R.string.diary_water_progress, drunkLitres, "2")
        compose.onNodeWithTag(DiaryTags.WATER_VALUE).assertTextContains(expected)
    }

    @Test
    fun waitingChangesShowNoStripAndGoingOfflineShowsTheCalmOne() {
        startDiary { food() }
        // Saving the food wrote ops that wait for a sync: nothing to tell, they go out by themselves.
        settleSyncStrip()
        assertEquals(0, tagCount(DiaryTags.BANNER))

        (TestApp.get<NetworkMonitor>() as FakeNetworkMonitor).isOnline.value = false
        compose.waitForIdle()

        compose.onNodeWithText(text(R.string.sync_banner_offline)).assertIsDisplayed()
    }

    @Test
    fun aFailedSyncOffersARetryThatPutsTheOpsBackAndAsksForASync() {
        startDiary { food("Овсянка") }
        val database = TestApp.get<VytaDatabase>()
        val scheduler = TestApp.get<SyncScheduler>() as RecordingScheduler
        runBlocking {
            database.outboxQueries
                .selectAll(100)
                .executeAsList()
                .forEach { database.outboxQueries.markDead(it.op_id) }
        }
        compose.waitForIdle()

        compose.onNodeWithText(text(R.string.sync_retry)).performClick()
        compose.waitForIdle()

        assertEquals(0L, database.outboxQueries.countDead().executeAsOne())
        assertEquals(1, scheduler.syncRequests)
    }

    @Test
    fun goingToThePreviousDayShowsItAndTheNextArrowComesBack() {
        startDiary()
        compose.onNodeWithTag(DiaryTags.TITLE).assertTextContains(text(R.string.diary_title_today))

        compose.onNodeWithTag(DiaryTags.PREVIOUS).performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(DiaryTags.TITLE).assertTextContains(text(R.string.diary_title_yesterday))

        compose.onNodeWithTag(DiaryTags.NEXT).performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(DiaryTags.TITLE).assertTextContains(text(R.string.diary_title_today))
    }

    @Test
    fun theTodayActionAppearsOnAnotherDayAndComesBack() {
        startDiary()
        assertEquals(0, tagCount(DiaryTags.TODAY))

        compose.onNodeWithTag(DiaryTags.PREVIOUS).performClick()
        compose.waitForIdle()
        assertEquals(1, tagCount(DiaryTags.TODAY))

        compose.onNodeWithTag(DiaryTags.TODAY).performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(DiaryTags.TITLE).assertTextContains(text(R.string.diary_title_today))
        assertEquals(0, tagCount(DiaryTags.TODAY))
    }

    @Test
    fun fibreSugarAndSaltAppearOnlyWhenTheDetailsSettingIsOn() {
        startDiary { log(food(), 100.0) }
        assertEquals(0, tagCount(DiaryTags.DETAILS))

        runBlocking { TestApp.get<SettingsStore>().setAlwaysShowDetailedNutrients(true) }
        compose.waitForIdle()

        assertEquals(1, tagCount(DiaryTags.DETAILS))
    }

    @Test
    fun theMenuClosesTheDayAndReopensIt() {
        // Closing is offered once every shown meal has something (or in the evening): fill all four.
        startDiary {
            val oats = food()
            listOf("breakfast", "lunch", "dinner", "snack").forEach { log(oats, 100.0, slot = it) }
        }
        assertEquals(0, tagCount(DiaryTags.CLOSED_DAY))

        compose.onNodeWithTag(DiaryTags.MENU).performClick()
        compose.onNodeWithTag(DiaryTags.MENU_TOGGLE_DAY).performClick()
        compose.waitForIdle()
        assertEquals(1, tagCount(DiaryTags.CLOSED_DAY))

        compose.onNodeWithTag(DiaryTags.REOPEN_DAY).performClick()
        compose.waitForIdle()
        assertEquals(0, tagCount(DiaryTags.CLOSED_DAY))
    }

    @Test
    fun aMealOpensTheEditorWhenTapped() {
        startDiary { log(food(), 250.0) }

        compose.onNodeWithTag(DiaryTags.meal("breakfast")).performClick()
        compose.waitForIdle()

        compose.onNodeWithTag(app.vyta.ui.mealedit.MealEditTags.SCREEN).assertExists()
    }

    @Test
    @Config(qualifiers = "w390dp-h500dp") // short enough that the list really scrolls
    fun scrollingPastTheSummaryShowsTheCompactHeader() {
        startDiary { log(food(), 250.0) }
        assertEquals(0, tagCount(DiaryTags.COMPACT))

        compose.onNodeWithTag(DiaryTags.FEED).performScrollToIndex(5)
        compose.waitForIdle()

        assertEquals(1, tagCount(DiaryTags.COMPACT))
    }
}
