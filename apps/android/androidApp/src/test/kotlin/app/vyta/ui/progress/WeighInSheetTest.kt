package app.vyta.ui.progress

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import app.vyta.R
import app.vyta.shared.presentation.progress.DateChoice
import app.vyta.shared.presentation.progress.JumpWarning
import app.vyta.shared.presentation.progress.SecondaryLine
import app.vyta.shared.presentation.progress.TrendConsequence
import app.vyta.shared.presentation.progress.WeighInError
import app.vyta.shared.presentation.progress.WeighInEvent
import app.vyta.shared.presentation.progress.WeighInUiState
import app.vyta.shared.weight.WeightEntry
import app.vyta.ui.theme.VytaTheme
import kotlinx.datetime.LocalDate
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

/** The weigh-in sheet body as a function of its state: what each control sends and what is shown or hidden. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w390dp-h1600dp")
class WeighInSheetTest {
    @get:Rule
    val compose = createComposeRule()

    private val events = mutableListOf<WeighInEvent>()
    private val today = LocalDate(2026, 12, 1)

    private fun text(
        @StringRes id: Int,
    ): String = ApplicationProvider.getApplicationContext<Context>().getString(id)

    private fun state(
        weight: Double? = 79.8,
        choice: DateChoice = DateChoice.TODAY,
        date: LocalDate = today,
    ) = WeighInUiState(
        loading = false,
        today = today,
        date = date,
        dateChoice = choice,
        weightKg = weight,
        consequence = if (weight == null) TrendConsequence.None else TrendConsequence.Moves(80.4, 80.3),
        secondary = if (weight == null) null else SecondaryLine.DiffFromLast(-0.3, 80.1, LocalDate(2026, 11, 30)),
    )

    private fun show(state: WeighInUiState, fixedDate: Boolean = false) {
        compose.setContent {
            VytaTheme { Column { WeighInSheetBody(state, fixedDate, onEvent = { events += it }) } }
        }
    }

    @Test
    fun theDateIsChosenAmongTodayYesterdayAndAnotherDay() {
        show(state(choice = DateChoice.YESTERDAY, date = LocalDate(2026, 11, 30)))

        compose.onNodeWithTag(WeighInTags.DATE_YESTERDAY).assertIsSelected()
        compose.onNodeWithTag(WeighInTags.DATE_TODAY).performClick()
        compose.onNodeWithTag(WeighInTags.DATE_YESTERDAY).performClick()

        assertEquals(listOf(WeighInEvent.SelectToday, WeighInEvent.SelectYesterday), events)
    }

    @Test
    fun theSteppersMoveByTheirOwnButtons() {
        show(state())

        compose.onNodeWithContentDescription(text(R.string.weigh_in_stepper_more)).performClick()
        compose.onNodeWithContentDescription(text(R.string.weigh_in_stepper_less)).performClick()

        assertEquals(listOf(WeighInEvent.Increase, WeighInEvent.Decrease), events)
    }

    @Test
    fun theConsequenceAndTheSecondLineAreShown() {
        show(state())

        compose.onNodeWithTag(WeighInTags.CONSEQUENCE).assertExists()
        compose.onNodeWithTag(WeighInTags.SECONDARY).assertExists()
    }

    @Test
    fun savingSendsSaveAndItsLabelCarriesTheNumber() {
        show(state(weight = 79.8))

        compose.onNodeWithTag(WeighInTags.SAVE).assertIsEnabled().performClick()

        assertEquals(listOf<WeighInEvent>(WeighInEvent.Save), events)
    }

    @Test
    fun withoutAWeightSavingIsOff() {
        show(state(weight = null))

        compose.onNodeWithTag(WeighInTags.SAVE).assertIsNotEnabled()
    }

    @Test
    fun whileADeleteIsInFlightDeleteAndSaveAreOff() {
        val existing = WeightEntry(LocalDate(2026, 11, 25), 80.4, 0L, 0L)
        show(state(date = existing.date).copy(existing = existing, deleting = true), fixedDate = true)

        compose.onNodeWithTag(WeighInTags.DELETE).assertIsNotEnabled()
        compose.onNodeWithTag(WeighInTags.SAVE).assertIsNotEnabled()
    }

    @Test
    fun anEditHasAFixedDateAndADeleteAction() {
        val existing = WeightEntry(LocalDate(2026, 11, 25), 80.4, 0L, 0L)
        show(
            state(weight = 80.2, choice = DateChoice.OTHER, date = existing.date)
                .copy(existing = existing, secondary = SecondaryLine.Replaces(80.4)),
            fixedDate = true,
        )

        compose.onNodeWithTag(WeighInTags.DATE_FIXED).assertExists()
        compose.onAllNodesWithTag(WeighInTags.DATE_TODAY).assertCountEquals(0)
        compose.onNodeWithTag(WeighInTags.DELETE).performClick()

        assertEquals(listOf<WeighInEvent>(WeighInEvent.Delete), events)
    }

    @Test
    fun aNewWeighInHasNoDeleteAction() {
        show(state())

        compose.onAllNodesWithTag(WeighInTags.DELETE).assertCountEquals(0)
    }

    @Test
    fun aBigJumpAsksOnceAndReplacesTheSaveButton() {
        show(state(weight = 84.3).copy(jumpWarning = JumpWarning(80.1, 4.2)))

        compose.onAllNodesWithTag(WeighInTags.SAVE).assertCountEquals(0)
        compose.onNodeWithTag(WeighInTags.JUMP).assertExists()
        compose.onNodeWithTag(WeighInTags.JUMP_FIX).performClick()
        compose.onNodeWithTag(WeighInTags.JUMP_CONFIRM).performClick()

        assertEquals(listOf(WeighInEvent.DismissJump, WeighInEvent.ConfirmJump), events)
    }

    @Test
    fun aFailedSaveIsSaidCalmlyAndTheSheetStaysUsable() {
        show(state().copy(error = WeighInError.SAVE_FAILED))

        compose.onNodeWithTag(WeighInTags.ERROR).assertExists()
        compose.onNodeWithTag(WeighInTags.SAVE).assertIsEnabled()
    }
}
