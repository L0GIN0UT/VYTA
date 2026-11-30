package app.vyta.ui.food

import android.content.Context
import android.os.Looper
import androidx.annotation.StringRes
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import app.vyta.R
import app.vyta.shared.common.DomainResult
import app.vyta.shared.diary.AddDiaryEntry
import app.vyta.shared.diary.AddEntryRequest
import app.vyta.shared.diary.DefaultMealSlot
import app.vyta.shared.diary.DiaryRepository
import app.vyta.shared.diary.EntryTarget
import app.vyta.shared.diary.MealSlotKeys
import app.vyta.shared.diary.MealSlotRepository
import app.vyta.shared.diary.Portion
import app.vyta.shared.food.FoodRepository
import app.vyta.shared.food.ManualFoodInput
import app.vyta.shared.food.Nutrients
import app.vyta.shared.food.SaveManualFood
import app.vyta.shared.food.UnitInput
import app.vyta.shared.format.NumberFormat
import app.vyta.shared.presentation.UserMessages
import app.vyta.shared.presentation.app.AppDestination
import app.vyta.testing.TestApp
import app.vyta.ui.VytaApp
import app.vyta.ui.diary.DiaryTags
import app.vyta.ui.nav.DiaryRoute
import app.vyta.ui.nav.VytaNavigator
import app.vyta.ui.theme.VytaTheme
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * The food-logging journeys on the real graph (in-memory database, real ViewModels), driven through the UI.
 * The test clock is at 12:00 on 2026-03-10, so a search without a meal in mind logs into lunch.
 */
@RunWith(RobolectricTestRunner::class)
class FoodLoggingJourneyTest {
    @get:Rule
    val compose = createComposeRule()

    private val date = LocalDate(2026, 3, 10)
    private lateinit var nav: NavHostController
    private lateinit var navigator: VytaNavigator
    private var taps = 0

    private fun text(
        @StringRes id: Int,
        vararg args: Any,
    ) = ApplicationProvider.getApplicationContext<Context>().getString(id, *args)

    @Before
    fun start() {
        TestApp.boot()
        compose.setContent {
            nav = rememberNavController()
            navigator = VytaNavigator(nav)
            VytaTheme {
                VytaApp(AppDestination.Main, TestApp.get<UserMessages>().messages, navController = nav)
            }
        }
        compose.waitForIdle()
    }

    private fun seed(
        name: String,
        per100: Nutrients,
        units: List<UnitInput> = emptyList(),
    ) = runBlocking {
        when (
            val result =
                TestApp.get<SaveManualFood>()(
                    ManualFoodInput(name = name, per100 = per100, units = units),
                )
        ) {
            is DomainResult.Success -> result.value.food
            is DomainResult.Failure -> fail("seed failed: ${result.error}")
        }
    }

    /** The real "Поиск" button of the diary dock (icon only on a narrow screen, so its spoken name is accepted too). */
    private fun tapDockSearch() {
        taps++
        compose
            .onNode(
                hasText(text(R.string.dock_search)) or hasContentDescription(text(R.string.dock_search_description)),
            ).performClick()
    }

    private fun tap(tag: String) {
        taps++
        compose.onNodeWithTag(tag).performClick()
    }

    /** A tap on something inside the scrolling part of a screen: it may be below the fold of the small test screen. */
    private fun tapInScroll(tag: String) {
        taps++
        compose.onNodeWithTag(tag).performScrollTo().performClick()
    }

    /** Lets the search debounce (250 ms of looper time) and the resulting database emission through. */
    private fun settle() {
        shadowOf(Looper.getMainLooper()).idleFor(400, TimeUnit.MILLISECONDS)
        compose.waitForIdle()
    }

    private fun waitForTag(tag: String) {
        compose.waitUntil(TIMEOUT_MILLIS) {
            settle()
            compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun waitForText(value: String) {
        compose.waitUntil(TIMEOUT_MILLIS) {
            settle()
            compose.onAllNodes(hasText(value)).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun typeInto(label: Int, value: String) {
        compose.onNode(hasContentDescription(text(label)) and hasSetTextAction()).performTextInput(value)
    }

    private fun entries() = runBlocking { TestApp.get<DiaryRepository>().entries(date) }

    private fun assertBackOnDiary() {
        compose.waitUntil(TIMEOUT_MILLIS) {
            settle()
            nav.currentDestination?.hasRoute<DiaryRoute>() == true
        }
    }

    @Test
    fun searchProductUnitSlotRecordReturnsToTheDiaryWithTheLoggedMessage() {
        val buckwheat =
            seed(
                "Гречка ядрица",
                Nutrients(343.0, 12.6, 3.3, 62.1),
                units = listOf(UnitInput(name = "упаковка", grams = 800.0)),
            )
        val pack = runBlocking { TestApp.get<FoodRepository>().units(buckwheat.id).single() }

        // Tap 1 is the "Поиск" button of the diary dock.
        tapDockSearch()
        waitForTag(FoodTags.SEARCH_FIELD)
        compose.onNode(hasSetTextAction()).performTextInput("греч")
        waitForTag(FoodTags.SEARCH_ROW)
        compose.onNode(hasText("Гречка ядрица")).assertExists()

        tap(FoodTags.SEARCH_ROW)
        waitForTag(FoodTags.PRODUCT_RECORD)
        tapInScroll(FoodTags.unit(pack.id))
        tapInScroll(FoodTags.slot(MealSlotKeys.DINNER))
        val kcal = NumberFormat.integer(PACK_KCAL)
        waitForText(text(R.string.product_record_dinner, kcal))
        tap(FoodTags.PRODUCT_RECORD)
        assertBackOnDiary()

        val entry = entries().single()
        assertEquals(MealSlotKeys.DINNER, entry.mealSlot)
        assertEquals(800.0, entry.grams)
        assertEquals(pack.id, entry.unitId)
        val expected =
            text(R.string.message_entry_logged, text(R.string.message_logged_dinner), text(R.string.message_kcal, kcal))
        compose.waitUntil(TIMEOUT_MILLIS) {
            compose.onAllNodes(hasText(expected)).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun aFoodIsLoggedInThreeTapsFromTheDiary() {
        seed("Овсянка", Nutrients(370.0, 13.0, 7.0, 60.0))

        // The dock "Поиск" (1), the food row (2) and "Записать" (3). Typing is not a tap.
        tapDockSearch()
        waitForTag(FoodTags.SEARCH_FIELD)
        compose.onNode(hasSetTextAction()).performTextInput("овс")
        waitForTag(FoodTags.SEARCH_ROW)
        tap(FoodTags.SEARCH_ROW)
        waitForTag(FoodTags.PRODUCT_RECORD)
        tap(FoodTags.PRODUCT_RECORD)
        assertBackOnDiary()

        assertTrue(taps <= MAX_TAPS, "took $taps taps")
        val entry = entries().single()
        assertEquals(MealSlotKeys.LUNCH, entry.mealSlot)
        assertEquals(100.0, entry.grams)
    }

    @Test
    fun noResultsLeadsToManualEntryWithTheQueryThroughAFieldErrorAndBackToARecordedFood() {
        compose.runOnIdle { navigator.openSearch(date, null) }
        waitForTag(FoodTags.SEARCH_FIELD)
        compose.onNode(hasSetTextAction()).performTextInput("пудинг чиа")
        waitForTag(FoodTags.SEARCH_MANUAL)
        compose.onAllNodesWithText(text(R.string.search_nothing_title, "пудинг чиа")).assertCountEquals(1)

        // The empty state now also explains and offers the scan: on a small screen the button is below the fold.
        tapInScroll(FoodTags.SEARCH_MANUAL)
        waitForTag(FoodTags.MANUAL_SAVE)
        compose.onNode(hasText("пудинг чиа")).assertExists()

        // Nothing but the name is filled: the numbers are required.
        tap(FoodTags.MANUAL_SAVE)
        compose.waitUntil(TIMEOUT_MILLIS) {
            settle()
            compose.onAllNodesWithText(text(R.string.manual_error_required_number)).fetchSemanticsNodes().isNotEmpty()
        }

        typeInto(R.string.manual_kcal, "335")
        typeInto(R.string.manual_protein, "11,5")
        typeInto(R.string.manual_fat, "2,8")
        typeInto(R.string.manual_carbs, "66")
        compose.waitUntil(TIMEOUT_MILLIS) {
            settle()
            compose.onAllNodesWithText(text(R.string.manual_error_required_number)).fetchSemanticsNodes().isEmpty()
        }

        tap(FoodTags.MANUAL_SAVE)
        waitForTag(FoodTags.PRODUCT_RECORD)
        // The card replaced the form: back from it does not return to a form whose food already exists.
        compose.onAllNodesWithTag(FoodTags.MANUAL_SCREEN).assertCountEquals(0)

        tap(FoodTags.PRODUCT_RECORD)
        assertBackOnDiary()

        val entry = assertNotNull(entries().singleOrNull())
        val food = runBlocking { TestApp.get<FoodRepository>().get(assertNotNull(entry.foodId)) }
        assertEquals("пудинг чиа", food?.name)
        assertEquals(335.0, food?.per100?.kcal)
    }

    @Test
    fun aMealThatAlreadyHasFoodTakesAnotherPortionInTwoTaps() {
        val oats = seed("Овсянка", Nutrients(370.0, 13.0, 7.0, 60.0))
        TestApp.savePlan()
        runBlocking {
            TestApp.get<MealSlotRepository>().ensureDefaults()
            TestApp.get<AddDiaryEntry>()(
                AddEntryRequest(date, MealSlotKeys.BREAKFAST, EntryTarget.OfFood(oats.id), Portion.Grams(250.0)),
            )
        }
        // The "+" of the filled breakfast (1) opens the search for that meal (not for lunch, the meal of the clock);
        // the "+" of the recent row (2) logs the last portion again; the empty search already suggests it.
        val breakfastName = DefaultMealSlot.defaults.first { it.key == MealSlotKeys.BREAKFAST }.name
        // The cards are below the fold of the small test screen: the list scrolls them into view first.
        compose.onNodeWithTag(DiaryTags.FEED).performScrollToNode(hasTestTag(DiaryTags.add(MealSlotKeys.BREAKFAST)))
        taps++
        compose
            .onNode(
                hasContentDescription(text(R.string.diary_meal_add_description, breakfastName)) and hasClickAction(),
            ).performClick()
        waitForTag(FoodTags.QUICK_ADD)
        tap(FoodTags.QUICK_ADD)
        // The search stays open with an "Отменить" snackbar, so the next food can be added at once.
        compose.waitUntil(TIMEOUT_MILLIS) {
            settle()
            entries().size == 2
        }

        assertTrue(taps <= MAX_TAPS, "took $taps taps")
        val logged = entries()
        assertEquals(listOf(MealSlotKeys.BREAKFAST, MealSlotKeys.BREAKFAST), logged.map { it.mealSlot })
        assertEquals(listOf(250.0, 250.0), logged.map { it.grams })
    }

    @Test
    fun aKcalThatDoesNotFitTheMacrosAsksBeforeSaving() {
        compose.runOnIdle { navigator.openManualFood(date, MealSlotKeys.LUNCH, "Хлебцы") }
        waitForTag(FoodTags.MANUAL_SAVE)
        typeInto(R.string.manual_kcal, "200")
        typeInto(R.string.manual_protein, "11,5")
        typeInto(R.string.manual_fat, "2,8")
        typeInto(R.string.manual_carbs, "66")

        tap(FoodTags.MANUAL_SAVE)
        compose.waitUntil(TIMEOUT_MILLIS) {
            settle()
            compose.onAllNodesWithText(text(R.string.manual_mismatch_title)).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNode(hasText(text(R.string.manual_mismatch_fix, "335"))).performScrollTo().performClick()
        compose.waitUntil(TIMEOUT_MILLIS) {
            settle()
            compose.onAllNodesWithText(text(R.string.manual_mismatch_title)).fetchSemanticsNodes().isEmpty()
        }

        tap(FoodTags.MANUAL_SAVE)
        waitForTag(FoodTags.PRODUCT_RECORD)
    }

    private companion object {
        const val TIMEOUT_MILLIS = 10_000L
        const val MAX_TAPS = 3

        /** 800 g of food at 343 kcal per 100 g. */
        const val PACK_KCAL = 2744
    }
}
