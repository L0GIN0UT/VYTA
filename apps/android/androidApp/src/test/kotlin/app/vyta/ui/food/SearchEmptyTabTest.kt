package app.vyta.ui.food

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import app.vyta.R
import app.vyta.shared.diary.MealSlotKeys
import app.vyta.shared.food.SearchTab
import app.vyta.shared.presentation.food.SearchContent
import app.vyta.shared.presentation.food.SearchEvent
import app.vyta.shared.presentation.food.SearchUiState
import app.vyta.ui.theme.VytaTheme
import kotlinx.datetime.LocalDate
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.assertEquals

private val DAY = LocalDate(2026, 11, 29)

/** V8 board "empty tab": a tab with nothing similar says so and sends the user to «Всё»; no add-your-own card. */
@RunWith(RobolectricTestRunner::class)
class SearchEmptyTabTest {
    @get:Rule
    val compose = createComposeRule()

    private val resources get() = ApplicationProvider.getApplicationContext<Context>().resources
    private val events = mutableListOf<SearchEvent>()

    private fun show(tab: SearchTab) {
        compose.setContent {
            VytaTheme {
                SearchScreen(
                    state =
                        SearchUiState(
                            query = "борщ",
                            tab = tab,
                            slotKey = MealSlotKeys.LUNCH,
                            content = SearchContent.Empty.NoMatches("борщ"),
                            date = DAY,
                            today = DAY,
                        ),
                    onEvent = { events += it },
                    onBack = {},
                    onOpenItem = {},
                    onManual = {},
                    onScan = {},
                    requestFocus = false,
                )
            }
        }
    }

    @Test
    fun aTabWithNothingSimilarOffersSearchingEverywhereAndNoAddYourOwnCard() {
        show(SearchTab.FAVORITES)

        compose.onNodeWithText(resources.getString(R.string.search_nothing_title_tab)).assertIsDisplayed()
        compose.onNodeWithText(resources.getString(R.string.search_nothing_body_tab)).assertIsDisplayed()
        compose.onNodeWithTag(FoodTags.SEARCH_MANUAL).assertDoesNotExist()

        compose.onNodeWithTag(FoodTags.SEARCH_EVERYWHERE).performClick()

        assertEquals(listOf<SearchEvent>(SearchEvent.TabSelected(SearchTab.ALL)), events)
    }

    @Test
    fun theAllTabStillOffersAddingYourOwn() {
        show(SearchTab.ALL)

        compose.onNodeWithTag(FoodTags.SEARCH_MANUAL).assertExists()
    }
}
