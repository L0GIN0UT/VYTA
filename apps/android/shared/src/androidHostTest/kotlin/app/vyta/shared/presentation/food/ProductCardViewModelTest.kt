@file:Suppress("MagicNumber")

package app.vyta.shared.presentation.food

import app.cash.turbine.test
import app.vyta.shared.common.today
import app.vyta.shared.diary.DbTest
import app.vyta.shared.diary.MealSlotKeys
import app.vyta.shared.diary.ObserveDay
import app.vyta.shared.diary.successOrFail
import app.vyta.shared.food.LoadCardItem
import app.vyta.shared.food.ManualFoodInput
import app.vyta.shared.food.Nutrients
import app.vyta.shared.food.ObserveDayBudget
import app.vyta.shared.food.ObserveFavoriteIds
import app.vyta.shared.food.ObserveLoggableSlots
import app.vyta.shared.food.ToggleFavorite
import app.vyta.shared.food.UnitInput
import app.vyta.shared.goals.ObservePlanFor
import app.vyta.shared.presentation.UserMessage
import app.vyta.shared.presentation.UserMessages
import app.vyta.shared.settings.InMemorySettingsStore
import app.vyta.shared.sync.SyncLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ProductCardViewModelTest : DbTest() {
    private val messages =
        UserMessages(
            object : SyncLogger {
                override fun warn(message: String) = Unit
            },
        )
    private val settings = InMemorySettingsStore()
    private val buckwheat = Nutrients(343.0, 12.6, 3.3, 62.1, fiber = 10.3, sugar = 1.3, salt = 0.05)

    @BeforeTest
    fun setMain() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterTest
    fun resetMain() = Dispatchers.resetMain()

    private fun TestScope.viewModel(
        itemId: String,
        slot: String = MealSlotKeys.DINNER,
        date: LocalDate = DAY,
    ): ProductCardViewModel {
        val vm =
            ProductCardViewModel(
                ProductCardArgs(itemId, date, slot),
                env.clock,
                LoadCardItem(env.foods, env.recipes, env.computeRecipePer100),
                ObserveFavoriteIds(env.foods),
                env.foods::observeHasUnsentChanges,
                ObserveLoggableSlots(env.slots),
                ObserveDayBudget(ObservePlanFor(env.profiles), ObserveDay(env.diary)),
                settings,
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
    fun anUnknownItemIsReportedAsNotFound() =
        runTest {
            assertEquals(ProductCardUiState.NotFound, viewModel("nope").state.value)
        }

    @Test
    fun startsAt100GramsInTheSlotOfTheRoute() =
        runTest {
            val vm = viewModel(food("Гречка", buckwheat).id)

            val ready = vm.ready()
            assertEquals(100.0, ready.quantity)
            assertEquals(null, ready.selectedUnitId)
            assertEquals(MealSlotKeys.DINNER, ready.slotKey)
            assertEquals(343, assertNotNull(ready.preview).kcalRounded)
            assertEquals(listOf("breakfast", "lunch", "dinner", "snack"), ready.slots.map { it.key })
        }

    @Test
    fun theDayIsNamedOnlyWhenTheEntryGoesToAnotherDay() =
        runTest {
            val today = env.clock.today()
            val id = food("Гречка", buckwheat).id

            assertEquals(null, viewModel(id, date = today).ready().loggingDay)
            val yesterday = today.minus(1, DateTimeUnit.DAY)
            assertEquals(LoggingDay(yesterday, -1), viewModel(id, date = yesterday).ready().loggingDay)
            val inThreeDays = today.plus(3, DateTimeUnit.DAY)
            assertEquals(LoggingDay(inThreeDays, 3), viewModel(id, date = inThreeDays).ready().loggingDay)
        }

    @Test
    fun theBarcodeOfAFoodIsExposedForTheDetails() =
        runTest {
            val withCode =
                env
                    .saveFood(
                        ManualFoodInput(name = "Гречка", per100 = buckwheat, gtin = "4006381333931"),
                    ).successOrFail()
            assertEquals("4006381333931", viewModel(withCode.food.id).ready().gtin)
            assertEquals(null, viewModel(food("Рис", buckwheat).id).ready().gtin)
        }

    @Test
    fun anUnknownSlotFallsBackToTheTimeOfDay() =
        runTest {
            val vm = viewModel(food("Гречка", buckwheat).id, slot = "gone")

            assertEquals(MealSlotKeys.LUNCH, vm.ready().slotKey)
        }

    @Test
    fun steppingChangesGramsByTenAndStaysInBounds() =
        runTest {
            val vm = viewModel(food("Гречка", buckwheat).id)

            vm.onEvent(ProductCardEvent.Step(1))
            assertEquals(110.0, vm.ready().quantity)
            vm.onEvent(ProductCardEvent.QuantityChanged(5.0))
            vm.onEvent(ProductCardEvent.Step(-1))
            assertEquals(5.0, vm.ready().quantity)
            vm.onEvent(ProductCardEvent.QuantityChanged(99999.0))
            assertEquals(5000.0, vm.ready().quantity)
            assertEquals(false, vm.ready().canIncrement)
        }

    @Test
    fun choosingAUnitStartsAtOneOfIt() =
        runTest {
            val saved = food("Гречка", buckwheat, units = listOf(UnitInput(name = "пачка", grams = 800.0)))
            val unit = env.foods.units(saved.id).single()
            val vm = viewModel(saved.id)

            vm.onEvent(ProductCardEvent.UnitSelected(unit.id))

            val ready = vm.ready()
            assertEquals(1.0, ready.quantity)
            assertEquals(800.0, assertNotNull(ready.preview).grams)
            assertEquals(6.2, ready.quantityMax)
            vm.onEvent(ProductCardEvent.UnitSelected(null))
            assertEquals(100.0, vm.ready().quantity)
        }

    @Test
    fun afterLoggingTheRemainderUsesThePlanOfTheDay() =
        runTest {
            env.savePlan(
                app.vyta.shared.goals.PlanInput(
                    app.vyta.shared.goals.Sex.FEMALE,
                    30,
                    168.0,
                    62.0,
                    app.vyta.shared.goals.ActivityLevel.LIGHT,
                    rateKgPerWeek = 0.0,
                ),
            )
            val plan = assertNotNull(env.profiles.observePlanFor(DAY).first())
            val oats = food("Овсянка", Nutrients(400.0, 10.0, 5.0, 70.0))
            add(oats.id, 100.0)
            val vm = viewModel(food("Гречка", buckwheat).id)

            assertEquals(plan.kcalTarget - 400 - 343, vm.ready().remainingAfterKcal)
        }

    @Test
    fun withoutAPlanThereIsNoRemainder() =
        runTest {
            assertEquals(null, viewModel(food("Гречка", buckwheat).id).ready().remainingAfterKcal)
        }

    @Test
    fun detailsFollowTheSettingUntilTheUserToggles() =
        runTest {
            val vm = viewModel(food("Гречка", buckwheat).id)
            assertEquals(false, vm.ready().detailsExpanded)

            settings.setAlwaysShowDetailedNutrients(true)
            assertEquals(true, vm.ready().detailsExpanded)

            vm.onEvent(ProductCardEvent.ToggleDetails)
            assertEquals(false, vm.ready().detailsExpanded)
        }

    @Test
    fun favoritingTheFoodFlipsTheFlag() =
        runTest {
            val vm = viewModel(food("Гречка", buckwheat).id)

            vm.onEvent(ProductCardEvent.ToggleFavorite)
            assertTrue(vm.ready().isFavorite)
            vm.onEvent(ProductCardEvent.ToggleFavorite)
            assertEquals(false, vm.ready().isFavorite)
        }

    @Test
    fun savingWritesTheEntryPostsTheMessageAndAsksTheScreenToLeave() =
        runTest {
            val saved = food("Гречка", buckwheat, units = listOf(UnitInput(name = "ложка", grams = 17.0)))
            val unit = env.foods.units(saved.id).single()
            val vm = viewModel(saved.id)
            vm.onEvent(ProductCardEvent.UnitSelected(unit.id))
            vm.onEvent(ProductCardEvent.SlotSelected(MealSlotKeys.SNACK))

            vm.effects.test {
                messages.messages.test {
                    vm.onEvent(ProductCardEvent.Save)

                    val entry = env.diary.entries(DAY).single()
                    assertEquals(MealSlotKeys.SNACK, entry.mealSlot)
                    assertEquals(unit.id, entry.unitId)
                    assertEquals(17.0, entry.grams)
                    assertEquals(UserMessage.EntryLogged(entry.id, MealSlotKeys.SNACK, 58), awaitItem())
                }
                assertEquals(ProductCardEffect.Logged, awaitItem())
            }
        }

    @Test
    fun aSecondTapWhileSavingDoesNotLogTwice() =
        runTest {
            val vm = viewModel(food("Гречка", buckwheat).id)

            vm.onEvent(ProductCardEvent.Save)
            vm.onEvent(ProductCardEvent.Save)

            assertEquals(1, env.diary.entries(DAY).size)
        }

    @Test
    fun anImpossiblePortionCannotBeSaved() =
        runTest {
            val vm = viewModel(food("Гречка", buckwheat).id)
            vm.onEvent(ProductCardEvent.QuantityChanged(0.0))

            assertEquals(null, vm.ready().preview)
            vm.onEvent(ProductCardEvent.Save)

            assertEquals(0, env.diary.entries(DAY).size)
        }

    @Test
    fun aRecipeCanBeLoggedByGrams() =
        runTest {
            val oats = food("Овсянка", Nutrients(400.0, 10.0, 5.0, 70.0))
            env.recipes.save(
                app.vyta.shared.food.Recipe(
                    "r1",
                    "Каша",
                    200.0,
                    listOf(
                        app.vyta.shared.food
                            .RecipeItem("i1", "r1", oats.id, 100.0),
                    ),
                    1,
                    1,
                ),
            )
            val vm = viewModel("r1")

            val ready = vm.ready()
            assertEquals(false, ready.canFavorite)
            assertEquals(200, assertNotNull(ready.preview).kcalRounded)
            vm.onEvent(ProductCardEvent.Save)
            assertEquals(
                "r1",
                env.diary
                    .entries(DAY)
                    .single()
                    .recipeId,
            )
        }
}
