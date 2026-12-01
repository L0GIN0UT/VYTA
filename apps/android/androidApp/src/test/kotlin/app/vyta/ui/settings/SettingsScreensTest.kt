package app.vyta.ui.settings

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import app.vyta.R
import app.vyta.shared.account.ExportFormat
import app.vyta.shared.goals.ActivityLevel
import app.vyta.shared.goals.Sex
import app.vyta.shared.presentation.goal.AboutSummary
import app.vyta.shared.presentation.goal.EditAboutUiState
import app.vyta.shared.presentation.goal.EditGoalEvent
import app.vyta.shared.presentation.goal.EditGoalUiState
import app.vyta.shared.presentation.goal.PaceRowPreview
import app.vyta.shared.presentation.goal.TargetHint
import app.vyta.shared.presentation.onboarding.GoalChoice
import app.vyta.shared.presentation.onboarding.PaceTag
import app.vyta.shared.presentation.profile.AccountDataProblem
import app.vyta.shared.presentation.profile.DeleteAccountEvent
import app.vyta.shared.presentation.profile.DeleteAccountUiState
import app.vyta.shared.presentation.profile.ExportEvent
import app.vyta.shared.presentation.profile.ExportUiState
import app.vyta.shared.presentation.profile.MealSlotRow
import app.vyta.shared.presentation.profile.MealSlotsEvent
import app.vyta.shared.presentation.profile.MealSlotsUiState
import app.vyta.shared.presentation.profile.ProteinEffect
import app.vyta.shared.presentation.profile.ProteinSheetEvent
import app.vyta.shared.presentation.profile.ProteinSheetUiState
import app.vyta.shared.presentation.profile.ReminderRow
import app.vyta.shared.presentation.profile.RemindersEvent
import app.vyta.shared.presentation.profile.RemindersUiState
import app.vyta.shared.presentation.profile.WaterSheetEvent
import app.vyta.shared.presentation.profile.WaterSheetUiState
import app.vyta.shared.reminders.ReminderId
import app.vyta.ui.profile.formatWeight
import app.vyta.ui.theme.VytaTheme
import kotlinx.datetime.LocalDate
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The stateless screens and sheets behind the profile (goal, protein and water sheets, meals, reminders, export,
 * account deletion): what each state shows and which event each control sends. Nodes are found by test tag or by
 * the resource string, never by hard-coded Russian copy.
 */
@RunWith(RobolectricTestRunner::class)
class SettingsScreensTest {
    @get:Rule
    val compose = createComposeRule()

    private fun text(
        @StringRes id: Int,
        vararg args: Any,
    ) = ApplicationProvider.getApplicationContext<Context>().getString(id, *args)

    private fun show(content: @Composable () -> Unit) {
        compose.setContent { VytaTheme { content() } }
    }

    private fun field(tag: String) =
        compose.onNode(hasSetTextAction() and (hasTestTag(tag) or hasAnyAncestor(hasTestTag(tag))))

    private fun typeInto(tag: String, value: String) {
        field(tag).performTextInput(value)
    }

    // --- Edit about -----------------------------------------------------------------------------------------------

    @Test
    fun theWeightCardLinksToProgressAndOffersNoEditing() {
        var opened = 0
        show {
            EditAboutScreen(
                EditAboutUiState(loading = false, sex = Sex.MALE, ageYears = 34, heightCm = 180, weightKg = 78.4),
                onEvent = {},
                onBack = {},
                onOpenProgress = { opened++ },
            )
        }

        compose
            .onNodeWithTag(EditAboutTags.WEIGHT_LINK)
            .performScrollTo()
            .assertHasClickAction()
            .performClick()

        assertEquals(1, opened)
        // No weigh-in date is known until progress logging exists: the card shows no "из записи …" line.
        compose.onNodeWithText(text(R.string.edit_about_weight_from, "29 ноября")).assertDoesNotExist()
    }

    // --- Edit goal ----------------------------------------------------------------------------------------------

    private val rows =
        listOf(
            PaceRowPreview(0.25, PaceTag.SOFT, 2430, LocalDate(2027, 5, 9), false, clamped = false, current = false),
            PaceRowPreview(0.5, PaceTag.USUAL, 2150, LocalDate(2027, 2, 28), false, clamped = false, current = true),
            PaceRowPreview(0.75, PaceTag.FAST, 1880, LocalDate(2027, 1, 24), false, clamped = false, current = false),
        )

    private val goalState =
        EditGoalUiState(
            loading = false,
            goal = GoalChoice.CUT,
            paceKgPerWeek = 0.5,
            targetKg = 72.0,
            weightKg = 78.4,
            rows = rows,
            hint = TargetHint.Estimate(78.4, LocalDate(2026, 11, 29), 6.4),
            kcal = 2150,
            changed = false,
            about = AboutSummary(34, 180, ActivityLevel.MODERATE),
        )

    // The state lives in a holder so a test can change it after the first composition, as the view model would.
    private val goalHolder = mutableStateOf(goalState)

    private fun showGoal(state: EditGoalUiState, events: MutableList<EditGoalEvent> = mutableListOf()) {
        goalHolder.value = state
        show { EditGoalScreen(goalHolder.value, { events += it }, onBack = {}, onAbout = {}) }
    }

    @Test
    fun theCurrentPaceIsMarkedSelectedAndEveryPaceRowIsThere() {
        showGoal(goalState)

        compose.onNodeWithTag(EditGoalTags.pace(0.5)).assertIsSelected()
        compose.onAllNodesWithTag(EditGoalTags.pace(0.25)).assertCountEquals(1)
        compose.onAllNodesWithTag(EditGoalTags.pace(0.75)).assertCountEquals(1)
    }

    @Test
    fun choosingAPaceSendsItAndTheGoalChoicesSendTheirOwn() {
        val events = mutableListOf<EditGoalEvent>()
        showGoal(goalState, events)

        compose.onNodeWithTag(EditGoalTags.pace(0.75)).performScrollTo().performClick()
        compose.onNodeWithTag(EditGoalTags.goal(GoalChoice.GAIN)).performScrollTo().performClick()

        assertEquals(
            listOf(EditGoalEvent.PaceSelected(0.75), EditGoalEvent.GoalSelected(GoalChoice.GAIN)),
            events,
        )
    }

    @Test
    fun theSaveButtonIsOffUntilSomethingChangedAndThenSavesWithTheNewNorm() {
        val events = mutableListOf<EditGoalEvent>()
        showGoal(goalState, events)
        compose.onNodeWithTag(EditGoalTags.SAVE).assertIsNotEnabled()

        goalHolder.value = goalState.copy(paceKgPerWeek = 0.75, kcal = 1880, changed = true)
        compose.waitForIdle()

        compose.onNodeWithTag(EditGoalTags.SAVE).assertIsEnabled().performClick()
        assertEquals(listOf<EditGoalEvent>(EditGoalEvent.Save), events)
    }

    @Test
    fun aTargetOnTheWrongSideKeepsTheSaveButtonOffAndSaysWhy() {
        showGoal(
            goalState.copy(
                targetKg = 80.0,
                hint = TargetHint.WrongSide(GoalChoice.CUT, 78.4),
                changed = true,
            ),
        )

        compose.onNodeWithTag(EditGoalTags.SAVE).assertIsNotEnabled()
        compose
            .onNodeWithText(
                text(R.string.edit_goal_hint_wrong_cut, formatWeight(78.4)),
                substring = true,
            ).assertExists()
    }

    @Test
    fun theAboutLinkOpensTheBodyDataScreen() {
        var opened = 0
        show { EditGoalScreen(goalState, {}, onBack = {}, onAbout = { opened++ }) }

        compose.onNodeWithTag(EditGoalTags.ABOUT).performScrollTo().performClick()

        assertEquals(1, opened)
    }

    // --- Protein and water sheets -------------------------------------------------------------------------------

    private val proteinState =
        ProteinSheetUiState(
            loading = false,
            tenths = 19,
            currentTenths = 18,
            weightKg = 78.4,
            weightRecordedOn = LocalDate(2026, 11, 29),
            effect = ProteinEffect(149, 63, 247, 2150, 8, -8),
        )

    @Test
    fun theProteinSheetSendsItsStepsSaveAndCancel() {
        val events = mutableListOf<ProteinSheetEvent>()
        var cancelled = 0
        show { Column { ProteinSheetContent(proteinState, { events += it }, { cancelled++ }) } }

        compose.onNodeWithContentDescription(text(R.string.protein_less)).performClick()
        compose.onNodeWithContentDescription(text(R.string.protein_more)).performClick()
        compose.onNodeWithTag(SheetTags.SHEET_SAVE).assertIsEnabled().performClick()
        compose.onNodeWithTag(SheetTags.SHEET_CANCEL).performClick()

        assertEquals(listOf(ProteinSheetEvent.Less, ProteinSheetEvent.More, ProteinSheetEvent.Save), events)
        assertEquals(1, cancelled)
    }

    @Test
    fun theProteinSheetCannotSaveWhatIsAlreadySaved() {
        show { Column { ProteinSheetContent(proteinState.copy(tenths = 18), {}, {}) } }

        compose.onNodeWithTag(SheetTags.SHEET_SAVE).assertIsNotEnabled()
    }

    @Test
    fun theProteinSheetStopsAtItsLimits() {
        show {
            Column {
                ProteinSheetContent(proteinState.copy(tenths = ProteinSheetUiState.MAX_TENTHS), {}, {})
            }
        }

        compose.onNodeWithContentDescription(text(R.string.protein_more)).assertIsNotEnabled()
        compose.onNodeWithContentDescription(text(R.string.protein_less)).assertIsEnabled()
    }

    @Test
    fun theWaterSheetSendsItsStepsAndSavesOnlyAChangedGoal() {
        val events = mutableListOf<WaterSheetEvent>()
        show {
            Column {
                WaterSheetContent(WaterSheetUiState(loading = false, goalMl = 2250, currentMl = 2000), {
                    events +=
                        it
                }, {})
            }
        }

        compose.onNodeWithContentDescription(text(R.string.water_less)).performClick()
        compose.onNodeWithContentDescription(text(R.string.water_more)).performClick()
        compose.onNodeWithTag(SheetTags.SHEET_SAVE).assertIsEnabled().performClick()

        assertEquals(listOf(WaterSheetEvent.Less, WaterSheetEvent.More, WaterSheetEvent.Save), events)
    }

    @Test
    fun theWaterSheetHasNothingToSaveWhenUnchanged() {
        show {
            Column {
                WaterSheetContent(
                    WaterSheetUiState(loading = false, goalMl = 2000, currentMl = 2000),
                    {},
                    {},
                )
            }
        }

        compose.onNodeWithTag(SheetTags.SHEET_SAVE).assertIsNotEnabled()
    }

    // --- Meals ---------------------------------------------------------------------------------------------------

    private val mealRows =
        listOf(
            MealSlotRow("breakfast", "Завтрак", hidden = false, canMoveUp = false, canMoveDown = true, canHide = true),
            MealSlotRow("lunch", "Обед", hidden = false, canMoveUp = true, canMoveDown = true, canHide = true),
            MealSlotRow("snack", "Перекус", hidden = true, canMoveUp = true, canMoveDown = false, canHide = true),
        )

    @Test
    fun holdingTheHandleAndDraggingDownDropsTheRowOnItsNewSlotOnce() {
        val events = mutableListOf<MealSlotsEvent>()
        showMeals(events)

        compose.onNodeWithTag(MealsTags.handle("breakfast")).performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + LONG_PRESS_MARGIN_MILLIS)
            // Rows are 64 dp apart plus an 8 dp gap: 90 px is past the middle of the next slot.
            moveBy(Offset(0f, DRAG_PX))
            up()
        }
        compose.waitForIdle()

        assertEquals(listOf<MealSlotsEvent>(MealSlotsEvent.MoveTo("breakfast", 1)), events)
    }

    @Test
    fun aPlainTapOnTheHandleStillOpensTheUpDownMenu() {
        showMeals(mutableListOf())

        compose.onNodeWithTag(MealsTags.handle("lunch")).performClick()

        compose.onNodeWithTag(MealsTags.MENU_UP).assertExists()
    }

    private fun showMeals(events: MutableList<MealSlotsEvent>, rows: List<MealSlotRow> = mealRows) {
        show { MealsSettingsScreen(MealSlotsUiState(rows = rows), { events += it }, onBack = {}) }
    }

    @Test
    fun theHandleMenuMovesARowDownAndAFirstRowCannotMoveUp() {
        val events = mutableListOf<MealSlotsEvent>()
        showMeals(events)

        compose.onNodeWithTag(MealsTags.handle("breakfast")).performClick()
        compose.onNodeWithTag(MealsTags.MENU_UP).assertIsNotEnabled()
        compose.onNodeWithTag(MealsTags.MENU_DOWN).assertIsEnabled().performClick()

        assertEquals(listOf<MealSlotsEvent>(MealSlotsEvent.MoveDown("breakfast")), events)
    }

    @Test
    fun theHandleMenuMovesAMiddleRowUp() {
        val events = mutableListOf<MealSlotsEvent>()
        showMeals(events)

        compose.onNodeWithTag(MealsTags.handle("lunch")).performClick()
        compose.onNodeWithTag(MealsTags.MENU_UP).assertIsEnabled().performClick()

        assertEquals(listOf<MealSlotsEvent>(MealSlotsEvent.MoveUp("lunch")), events)
    }

    @Test
    fun theEyeHidesAVisibleRowAndShowsAHiddenOne() {
        val events = mutableListOf<MealSlotsEvent>()
        showMeals(events)

        compose.onNodeWithTag(MealsTags.hide("lunch")).performClick()
        compose.onNodeWithTag(MealsTags.hide("snack")).performClick()

        assertEquals(
            listOf<MealSlotsEvent>(MealSlotsEvent.SetHidden("lunch", true), MealSlotsEvent.SetHidden("snack", false)),
            events,
        )
    }

    @Test
    fun theOnlyVisibleMealCannotBeHidden() {
        showMeals(
            mutableListOf(),
            listOf(
                MealSlotRow("lunch", "Обед", hidden = false, canMoveUp = false, canMoveDown = false, canHide = false),
            ),
        )

        compose.onNodeWithTag(MealsTags.hide("lunch")).assertIsNotEnabled()
    }

    @Test
    fun addingAMealSendsTheTypedName() {
        val events = mutableListOf<MealSlotsEvent>()
        showMeals(events)

        compose.onNodeWithTag(MealsTags.ADD).performClick()
        typeInto(MealsTags.FIELD, "Полдник")
        field(MealsTags.FIELD).performImeAction()

        assertTrue(events.any { it == MealSlotsEvent.Add("Полдник") }, "events: $events")
    }

    // --- Reminders -----------------------------------------------------------------------------------------------

    private val breakfast = ReminderRow(ReminderId.Meal("breakfast"), "Завтрак", enabled = true, minuteOfDay = 9 * 60)
    private val lunch = ReminderRow(ReminderId.Meal("lunch"), "Обед", enabled = false, minuteOfDay = 13 * 60)
    private val weigh = ReminderRow(ReminderId.WeighIn, null, enabled = false, minuteOfDay = 7 * 60)

    @Test
    fun tappingTheTimeOpensTheSheetAndAQuickPickIsSaved() {
        val events = mutableListOf<RemindersEvent>()
        show { RemindersScreen(RemindersUiState(listOf(breakfast), weigh), { events += it }, {}, {}) }

        compose.onNodeWithTag(RemindersTags.time(breakfast.id)).performClick()
        compose.onNodeWithTag(ReminderTimeTags.SHEET).assertExists()
        // Opened at 9:00: the quick picks are 8:00, 9:00 and 10:00.
        compose.onNodeWithTag(ReminderTimeTags.preset(8 * 60)).performClick()
        compose.onNodeWithTag(ReminderTimeTags.SAVE).assertTextContains("8:00", substring = true).performClick()
        compose.waitForIdle()

        assertEquals(listOf<RemindersEvent>(RemindersEvent.SetTime(breakfast.id, 8 * 60)), events)
    }

    @Test
    fun theSwitchesShowTheStateAndSendTheNewOne() {
        val events = mutableListOf<RemindersEvent>()
        show { RemindersScreen(RemindersUiState(listOf(breakfast, lunch), weigh), { events += it }, {}, {}) }

        compose.onNodeWithTag(RemindersTags.switch(breakfast.id)).assertIsOn().performClick()
        compose.onNodeWithTag(RemindersTags.switch(lunch.id)).assertIsOff().performClick()

        assertEquals(
            listOf<RemindersEvent>(
                RemindersEvent.SetEnabled(breakfast.id, false),
                RemindersEvent.SetEnabled(lunch.id, true),
            ),
            events,
        )
    }

    @Test
    fun withNotificationsAllowedThereIsNoBanner() {
        show { RemindersScreen(RemindersUiState(listOf(breakfast), weigh), {}, {}, {}) }

        compose.onAllNodesWithTag(RemindersTags.DENIED).assertCountEquals(0)
    }

    @Test
    fun deniedNotificationsShowTheBannerSwitchesAreInertAndTheBannerOpensTheSystemSettings() {
        val events = mutableListOf<RemindersEvent>()
        var opened = 0
        show {
            RemindersScreen(
                RemindersUiState(listOf(breakfast, lunch), weigh, notificationsAllowed = false),
                { events += it },
                {},
                { opened++ },
            )
        }

        compose.onNodeWithTag(RemindersTags.DENIED).assertExists()
        compose.onNodeWithTag(RemindersTags.switch(breakfast.id)).assertIsNotEnabled().assertIsOff()
        compose.onNodeWithText(text(R.string.reminders_open_settings)).performClick()

        assertEquals(1, opened)
        assertTrue(events.isEmpty(), "inert switches send nothing: $events")
    }

    @Test
    fun theSoonPhotoReminderRowOpensTheExplanation() {
        var opened = 0
        show { RemindersScreen(RemindersUiState(listOf(breakfast), weigh), {}, {}, {}, onPhotoSoon = { opened++ }) }

        compose.onNodeWithTag(RemindersTags.PHOTO_SOON).performScrollTo().performClick()

        assertEquals(1, opened)
    }

    // --- Export --------------------------------------------------------------------------------------------------

    @Test
    fun theExportSheetMarksTheChosenFormatAndSendsAnotherChoiceAndStart() {
        val events = mutableListOf<ExportEvent>()
        var cancelled = 0
        show { Column { ExportSheetContent(ExportUiState(), { events += it }, { cancelled++ }) } }

        compose.onNodeWithTag(ExportTags.JSON).assertIsSelected()
        compose.onNodeWithTag(ExportTags.CSV).performClick()
        compose.onNodeWithTag(ExportTags.GO).performClick()
        compose.onNodeWithTag(ExportTags.CANCEL).performClick()

        assertEquals(listOf(ExportEvent.SelectFormat(ExportFormat.CSV), ExportEvent.Start), events)
        assertEquals(1, cancelled)
    }

    @Test
    fun aFailedExportShowsTheErrorAndOffersToRetry() {
        show { Column { ExportSheetContent(ExportUiState(problem = AccountDataProblem.TRY_AGAIN), {}, {}) } }

        compose.onNodeWithTag(ExportTags.ERROR).assertExists()
        compose.onNodeWithText(text(R.string.export_retry)).assertExists()
    }

    // --- Delete account ------------------------------------------------------------------------------------------

    private fun showDelete(
        state: DeleteAccountUiState,
        events: MutableList<DeleteAccountEvent> = mutableListOf(),
        onStay: () -> Unit = {},
    ) {
        show { Column { DeleteAccountContent(state, { events += it }, onStay, {}) } }
    }

    @Test
    fun deletionNeedsTheConfirmationAndThePasswordBeforeItIsOffered() {
        showDelete(DeleteAccountUiState())
        compose.onNodeWithTag(DeleteTags.DELETE).assertIsNotEnabled()
    }

    @Test
    fun theConfirmationAloneIsNotEnough() {
        showDelete(DeleteAccountUiState(confirmed = true))
        compose.onNodeWithTag(DeleteTags.DELETE).assertIsNotEnabled()
    }

    @Test
    fun confirmedWithAPasswordTheDeleteButtonSendsDelete() {
        val events = mutableListOf<DeleteAccountEvent>()
        showDelete(DeleteAccountUiState(confirmed = true, password = "secret"), events)

        compose.onNodeWithTag(DeleteTags.DELETE).assertIsEnabled().performClick()

        assertEquals(listOf<DeleteAccountEvent>(DeleteAccountEvent.Delete), events)
    }

    @Test
    fun theCheckboxAndThePasswordFieldSendTheirEventsAndStayLeavesTheSheet() {
        val events = mutableListOf<DeleteAccountEvent>()
        var stayed = 0
        showDelete(DeleteAccountUiState(), events) { stayed++ }

        compose.onNodeWithTag(DeleteTags.CONFIRM).performClick()
        typeInto(DeleteTags.PASSWORD, "p")
        compose.onNodeWithTag(DeleteTags.STAY).performClick()

        assertEquals(
            listOf(DeleteAccountEvent.ToggleConfirmed, DeleteAccountEvent.PasswordChanged("p")),
            events,
        )
        assertEquals(1, stayed)
    }

    @Test
    fun offlineTheDeleteButtonStaysOffEvenWhenConfirmed() {
        showDelete(DeleteAccountUiState(confirmed = true, password = "x", online = false))

        compose.onNodeWithTag(DeleteTags.OFFLINE).assertExists()
        compose.onNodeWithTag(DeleteTags.DELETE).assertIsNotEnabled()
    }

    @Test
    fun aWrongPasswordIsExplainedUnderTheField() {
        showDelete(DeleteAccountUiState(confirmed = true, password = "x", problem = AccountDataProblem.WRONG_PASSWORD))

        compose.onNodeWithText(text(R.string.delete_password_wrong), substring = true).assertExists()
    }
}

private const val LONG_PRESS_MARGIN_MILLIS = 100L
private const val DRAG_PX = 90f
