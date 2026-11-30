@file:Suppress("MagicNumber")

package app.vyta.shared.presentation.food

import app.vyta.shared.diary.DbTest
import app.vyta.shared.diary.MealSlotKeys
import app.vyta.shared.diary.ObserveDay
import app.vyta.shared.food.LoadCardItem
import app.vyta.shared.food.Nutrients
import app.vyta.shared.food.ObserveDayBudget
import app.vyta.shared.food.ObserveFavoriteIds
import app.vyta.shared.food.ObserveLoggableSlots
import app.vyta.shared.food.Recipe
import app.vyta.shared.food.RecipeItem
import app.vyta.shared.food.ToggleFavorite
import app.vyta.shared.goals.ObservePlanFor
import app.vyta.shared.presentation.UserMessages
import app.vyta.shared.settings.InMemorySettingsStore
import app.vyta.shared.sync.SyncLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/**
 * Taps that arrive faster than the screen renders: nothing may be decided from the rendered state, because the
 * rendered state lags the input by a frame.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ProductCardRaceTest : DbTest() {
    private val messages =
        UserMessages(
            object : SyncLogger {
                override fun warn(message: String) = Unit
            },
        )

    @BeforeTest
    fun setMain() = Dispatchers.setMain(StandardTestDispatcher())

    @AfterTest
    fun resetMain() = Dispatchers.resetMain()

    private fun TestScope.viewModel(itemId: String): ProductCardViewModel {
        val vm =
            ProductCardViewModel(
                ProductCardArgs(itemId, DAY, MealSlotKeys.DINNER),
                env.clock,
                LoadCardItem(env.foods, env.recipes, env.computeRecipePer100),
                ObserveFavoriteIds(env.foods),
                env.foods::observeHasUnsentChanges,
                ObserveLoggableSlots(env.slots),
                ObserveDayBudget(ObservePlanFor(env.profiles), ObserveDay(env.diary)),
                InMemorySettingsStore(),
                env.addEntry,
                ToggleFavorite(env.foods),
                messages,
            )
        backgroundScope.launch { vm.state.collect {} }
        runCurrent()
        return vm
    }

    private fun ProductCardViewModel.ready() = assertIs<ProductCardUiState.Ready>(state.value)

    @Test
    fun twoSavesBeforeTheFirstIsRenderedLogOnlyOnce() =
        runTest {
            val vm = viewModel(food("Гречка").id)

            vm.onEvent(ProductCardEvent.Save)
            vm.onEvent(ProductCardEvent.Save)
            runCurrent()

            assertEquals(1, env.diary.entries(DAY).size)
        }

    @Test
    fun twoStepsBeforeARenderAreTwoSteps() =
        runTest {
            val vm = viewModel(food("Гречка").id)

            vm.onEvent(ProductCardEvent.Step(1))
            vm.onEvent(ProductCardEvent.Step(1))
            runCurrent()

            assertEquals(120.0, vm.ready().quantity)
        }

    @Test
    fun aStepAfterATypedValueUsesTheTypedValue() =
        runTest {
            val vm = viewModel(food("Гречка").id)

            vm.onEvent(ProductCardEvent.QuantityChanged(55.0))
            vm.onEvent(ProductCardEvent.Step(1))
            runCurrent()

            assertEquals(65.0, vm.ready().quantity)
        }

    @Test
    fun aChangeBeforeSaveIsInTheEntryEvenIfNotRenderedYet() =
        runTest {
            val vm = viewModel(food("Гречка").id)

            vm.onEvent(ProductCardEvent.Step(1))
            vm.onEvent(ProductCardEvent.Save)
            runCurrent()

            assertEquals(
                110.0,
                env.diary
                    .entries(DAY)
                    .single()
                    .grams,
            )
        }

    @Test
    fun aFailedSaveReleasesTheButtonAndNamesTheReason() =
        runTest {
            val oats = food("Овсянка", Nutrients(400.0, 10.0, 5.0, 70.0))
            env.recipes.save(Recipe("r1", "Каша", 200.0, listOf(RecipeItem("i1", "r1", oats.id, 100.0)), 1, 1))
            val vm = viewModel("r1")
            env.recipes.delete("r1")

            vm.onEvent(ProductCardEvent.Save)
            runCurrent()

            val ready = vm.ready()
            assertEquals(ProductCardError.ITEM_GONE, ready.error)
            assertEquals(false, ready.saving)
            assertEquals(0, env.diary.entries(DAY).size)
        }

    @Test
    fun aRecipeWithImpossibleValuesShowsTheUnavailableState() =
        runTest {
            val oats = food("Овсянка", Nutrients(400.0, 10.0, 5.0, 70.0))
            env.recipes.save(Recipe("r1", "Каша", 10.0, listOf(RecipeItem("i1", "r1", oats.id, 100.0)), 1, 1))

            assertEquals(ProductCardUiState.Unavailable, viewModel("r1").state.value)
        }
}
