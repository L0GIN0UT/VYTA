package app.vyta.ui.diary

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import app.vyta.shared.common.DomainResult
import app.vyta.shared.diary.AddDiaryEntry
import app.vyta.shared.diary.AddEntryRequest
import app.vyta.shared.diary.DiaryEntry
import app.vyta.shared.diary.DiaryRepository
import app.vyta.shared.diary.EntryTarget
import app.vyta.shared.diary.MealSlotRepository
import app.vyta.shared.diary.Portion
import app.vyta.shared.food.ManualFoodInput
import app.vyta.shared.food.Nutrients
import app.vyta.shared.food.SaveManualFood
import app.vyta.shared.presentation.UserMessages
import app.vyta.shared.presentation.app.AppDestination
import app.vyta.testing.TestApp
import app.vyta.ui.VytaApp
import app.vyta.ui.nav.VytaNavigator
import app.vyta.ui.theme.VytaTheme
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import org.junit.Rule
import kotlin.test.fail

/** The test clock stands on this day (see `FixedClock`). */
val TODAY = LocalDate(2026, 3, 10)
val YESTERDAY = LocalDate(2026, 3, 9)

/**
 * Base of the diary and meal-editor UI tests: the real app shell (navigation, snackbars) on the real object graph with
 * an in-memory database, started on the main graph with a plan and the default meal slots.
 */
abstract class DiaryUiTestBase {
    @get:Rule
    val compose: ComposeContentTestRule = createComposeRule()

    protected lateinit var nav: NavHostController
    protected lateinit var navigator: VytaNavigator

    protected fun text(
        @StringRes id: Int,
        vararg args: Any,
    ): String = ApplicationProvider.getApplicationContext<Context>().getString(id, *args)

    protected fun diary(): DiaryRepository = TestApp.get()

    /** Seeds the slots and a plan, then shows the main graph (the diary). */
    protected fun startDiary(seed: suspend () -> Unit = {}) {
        runBlocking {
            TestApp.get<MealSlotRepository>().ensureDefaults()
            seed()
        }
        TestApp.savePlan()
        compose.setContent {
            nav = rememberNavController()
            navigator = VytaNavigator(nav)
            VytaTheme { VytaApp(AppDestination.Main, TestApp.get<UserMessages>().messages, navController = nav) }
        }
        compose.waitForIdle()
    }

    /** A food of exactly 1 kcal per gram, so the grams logged are the kcal. */
    protected suspend fun food(name: String = "Овсянка"): String =
        when (
            val result =
                TestApp.get<SaveManualFood>()(ManualFoodInput(name = name, per100 = Nutrients(100.0, 0.0, 0.0, 0.0)))
        ) {
            is DomainResult.Success -> result.value.food.id
            is DomainResult.Failure -> fail("food not saved: ${result.error}")
        }

    protected suspend fun log(
        foodId: String,
        grams: Double,
        date: LocalDate = TODAY,
        slot: String = "breakfast",
    ): DiaryEntry =
        when (
            val result =
                TestApp.get<AddDiaryEntry>()(
                    AddEntryRequest(date, slot, EntryTarget.OfFood(foodId), Portion.Grams(grams)),
                )
        ) {
            is DomainResult.Success -> result.value
            is DomainResult.Failure -> fail("entry not added: ${result.error}")
        }
}
