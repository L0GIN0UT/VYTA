@file:Suppress("MagicNumber")

package app.vyta.shared.presentation.food

import app.cash.turbine.test
import app.vyta.shared.diary.DbTest
import app.vyta.shared.diary.successOrFail
import app.vyta.shared.food.FoodSource
import app.vyta.shared.food.FoodStatus
import app.vyta.shared.food.LoadCardItem
import app.vyta.shared.food.ManualFoodInput
import app.vyta.shared.food.Nutrients
import app.vyta.shared.food.UnitInput
import app.vyta.shared.settings.InMemorySettingsStore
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
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ManualFoodViewModelTest : DbTest() {
    private val settings = InMemorySettingsStore()

    @BeforeTest
    fun setMain() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterTest
    fun resetMain() = Dispatchers.resetMain()

    private fun TestScope.viewModel(prefill: String? = null): ManualFoodViewModel {
        val vm = ManualFoodViewModel(ManualFoodArgs(prefill), env.saveFood, settings)
        backgroundScope.launch { vm.state.collect {} }
        runCurrent()
        return vm
    }

    private fun ManualFoodViewModel.type(field: ManualFoodField, text: String) =
        onEvent(ManualFoodEvent.FieldChanged(field, text))

    private fun ManualFoodViewModel.fillValid(kcal: String = "335") {
        type(ManualFoodField.NAME, "Хлебцы")
        type(ManualFoodField.KCAL, kcal)
        type(ManualFoodField.PROTEIN, "11,5")
        type(ManualFoodField.FAT, "2.8")
        type(ManualFoodField.CARBS, "66")
    }

    private fun ManualFoodViewModel.errors() = state.value.errors

    @Test
    fun theNameIsPrefilledFromTheSearchQuery() =
        runTest {
            assertEquals(
                "пудинг чиа",
                viewModel("пудинг чиа")
                    .state.value.form.name,
            )
            assertEquals(
                "",
                viewModel()
                    .state.value.form.name,
            )
        }

    @Test
    fun aScannerDraftFillsTheKnownFieldsAndMarksTheFormForReview() =
        runTest {
            val prefill = ManualFoodPrefill(name = "Хлебцы", brand = "Лавка ржи", gtin = "4607098765437", kcal = "310")
            val vm = ManualFoodViewModel(ManualFoodArgs(null, prefill = prefill, review = true), env.saveFood, settings)
            backgroundScope.launch { vm.state.collect {} }
            runCurrent()

            val state = vm.state.value
            assertTrue(state.review)
            assertEquals("Хлебцы", state.form.name)
            assertEquals("Лавка ржи", state.form.brand)
            assertEquals("4607098765437", state.form.gtin)
            assertEquals("310", state.form.kcal)
            assertEquals("", state.form.fat, "unknown values stay empty for the user to type from the pack")
            assertEquals(false, viewModel().state.value.review)
        }

    @Test
    fun savingAnEmptyFormMarksTheRequiredFieldsAndStoresNothing() =
        runTest {
            val vm = viewModel()

            vm.onEvent(ManualFoodEvent.Save)

            assertEquals(
                mapOf(
                    ManualFoodField.NAME to FieldError.REQUIRED,
                    ManualFoodField.KCAL to FieldError.REQUIRED,
                    ManualFoodField.PROTEIN to FieldError.REQUIRED,
                    ManualFoodField.FAT to FieldError.REQUIRED,
                    ManualFoodField.CARBS to FieldError.REQUIRED,
                ),
                vm.errors(),
            )
            assertEquals(
                0,
                env.foods
                    .observeSearch("")
                    .first()
                    .size,
            )
        }

    @Test
    fun editingAFieldClearsItsOwnError() =
        runTest {
            val vm = viewModel()
            vm.onEvent(ManualFoodEvent.Save)

            vm.type(ManualFoodField.NAME, "Х")

            assertNull(vm.errors()[ManualFoodField.NAME])
            assertNotNull(vm.errors()[ManualFoodField.KCAL])
        }

    @Test
    fun numbersAcceptACommaAndRejectTextAndNegatives() =
        runTest {
            val vm = viewModel()
            vm.fillValid()
            vm.type(ManualFoodField.FIBER, "abc")
            vm.type(ManualFoodField.SUGAR, "-1")

            vm.onEvent(ManualFoodEvent.Save)

            assertEquals(FieldError.NOT_A_NUMBER, vm.errors()[ManualFoodField.FIBER])
            assertEquals(FieldError.NOT_A_NUMBER, vm.errors()[ManualFoodField.SUGAR])
            assertNull(vm.errors()[ManualFoodField.PROTEIN])
            assertTrue(vm.state.value.detailsExpanded, "errors in the details must be visible")
        }

    @Test
    fun theBarcodeNeedsEightTwelveThirteenOrFourteenDigitsWithAValidCheckDigit() =
        runTest {
            val vm = viewModel()
            vm.fillValid()

            listOf(
                "12345" to FieldError.GTIN_LENGTH,
                "4006381333932" to FieldError.GTIN_CHECKSUM,
                "40063813a3931" to FieldError.GTIN_LENGTH,
                "036000291453" to FieldError.GTIN_CHECKSUM,
                "04006381333932" to FieldError.GTIN_CHECKSUM,
                "004006381333931" to FieldError.GTIN_LENGTH, // 15 digits
            ).forEach { (code, error) ->
                vm.type(ManualFoodField.GTIN, code)
                vm.onEvent(ManualFoodEvent.Save)
                assertEquals(error, vm.errors()[ManualFoodField.GTIN], code)
            }
            // Valid codes of every printed length are accepted: EAN-8, UPC-A, EAN-13 and GTIN-14.
            val form = ManualFoodForm(name = "Хлебцы", kcal = "335", protein = "11", fat = "3", carbs = "66")
            for (code in listOf("96385074", "036000291452", "4006381333931", "04006381333931")) {
                assertNull(FormParser.parse(form.copy(gtin = code)).errors[ManualFoodField.GTIN], code)
            }
            vm.type(ManualFoodField.GTIN, "")
            vm.onEvent(ManualFoodEvent.Save)
            assertNull(vm.errors()[ManualFoodField.GTIN])
        }

    @Test
    fun valuesBeyondPhysicalLimitsGetFieldErrors() =
        runTest {
            val vm = viewModel()
            vm.fillValid(kcal = "1000")

            vm.onEvent(ManualFoodEvent.Save)
            assertEquals(FieldError.KCAL_TOO_HIGH, vm.errors()[ManualFoodField.KCAL])

            vm.fillValid()
            vm.type(ManualFoodField.SUGAR, "90")
            vm.onEvent(ManualFoodEvent.Save)
            assertEquals(FieldError.SUGAR_ABOVE_CARBS, vm.errors()[ManualFoodField.SUGAR])
        }

    @Test
    fun macrosThatAddUpToMoreThanTheWeightGiveAFormError() =
        runTest {
            val vm = viewModel()
            vm.fillValid()
            vm.type(ManualFoodField.PROTEIN, "50")
            vm.type(ManualFoodField.CARBS, "60")

            vm.onEvent(ManualFoodEvent.Save)

            assertEquals(FormError.MACROS_EXCEED_WEIGHT, vm.state.value.formError)
        }

    @Test
    fun aKcalThatDoesNotMatchTheMacrosAsksBeforeSavingAndOffersTheComputedValue() =
        runTest {
            val vm = viewModel()
            vm.fillValid(kcal = "200")

            vm.onEvent(ManualFoodEvent.Save)

            assertEquals(KcalMismatchPrompt(entered = 200.0, suggested = 335), vm.state.value.mismatch)
            assertEquals(
                0,
                env.foods
                    .observeSearch("Хлебцы")
                    .first()
                    .size,
            )
        }

    @Test
    fun aKcalAboveWhatTheMacrosGiveCannotBeFixedDownBecauseOfAlcoholAndSweeteners() =
        runTest {
            val vm = viewModel()
            vm.fillValid(kcal = "600")

            vm.onEvent(ManualFoodEvent.Save)

            assertEquals(KcalMismatchPrompt(entered = 600.0, suggested = 335, canFix = false), vm.state.value.mismatch)
            vm.onEvent(ManualFoodEvent.FixKcal)
            assertEquals("600", vm.form.value.kcal)
        }

    @Test
    fun pastedLineBreaksNeverReachTheNameOrBrand() =
        runTest {
            val vm = viewModel()

            vm.type(ManualFoodField.NAME, "Хлеб\nржаной\r")
            vm.type(ManualFoodField.BRAND, "Лавка\nржи")

            assertEquals("Хлеб ржаной ", vm.form.value.name)
            assertEquals("Лавка ржи", vm.form.value.brand)
        }

    @Test
    fun aNameWithAControlCharacterIsAFieldErrorNotAGenericFailure() =
        runTest {
            val vm = viewModel()
            vm.fillValid()
            vm.type(ManualFoodField.NAME, "Хлеб\u0007")

            vm.onEvent(ManualFoodEvent.Save)

            assertEquals(FieldError.INVALID_TEXT, vm.errors()[ManualFoodField.NAME])
            assertNull(vm.state.value.formError)
        }

    @Test
    fun theTextFieldsAreServedStraightFromTheSourceFlow() =
        runTest {
            val vm = viewModel("чиа")

            vm.type(ManualFoodField.BRAND, "Б")

            assertEquals("чиа", vm.form.value.name)
            assertEquals("Б", vm.form.value.brand)
        }

    @Test
    fun aLongPrefillIsCutByCodePointsNotByUtf16Units() =
        runTest {
            val bread = "🍞"

            assertEquals(
                200,
                viewModel(bread.repeat(300))
                    .form.value.name.length / 2,
            )
        }

    @Test
    fun everyRejectedSaveCountsSoTheScreenCanMoveFocusEachTime() =
        runTest {
            val vm = viewModel()

            vm.onEvent(ManualFoodEvent.Save)
            vm.onEvent(ManualFoodEvent.Save)

            assertEquals(2, vm.state.value.failedSaves)
        }

    @Test
    fun fixingTheKcalPutsTheComputedValueInTheFieldAndSavesNothingYet() =
        runTest {
            val vm = viewModel()
            vm.fillValid(kcal = "200")
            vm.onEvent(ManualFoodEvent.Save)

            vm.onEvent(ManualFoodEvent.FixKcal)

            assertEquals("335", vm.state.value.form.kcal)
            assertNull(vm.state.value.mismatch)
            vm.effects.test {
                vm.onEvent(ManualFoodEvent.Save)
                assertNotNull(awaitItem())
            }
        }

    @Test
    fun keepingTheKcalSavesWithTheEnteredValue() =
        runTest {
            val vm = viewModel()
            vm.fillValid(kcal = "200")
            vm.onEvent(ManualFoodEvent.Save)

            vm.effects.test {
                vm.onEvent(ManualFoodEvent.KeepKcal)

                val saved = assertNotNull(awaitItem() as? ManualFoodEffect.Saved)
                assertEquals(
                    200.0,
                    env.foods
                        .get(saved.foodId)
                        ?.per100
                        ?.kcal,
                )
            }
        }

    @Test
    fun editingANutrientDismissesThePrompt() =
        runTest {
            val vm = viewModel()
            vm.fillValid(kcal = "200")
            vm.onEvent(ManualFoodEvent.Save)

            vm.type(ManualFoodField.FAT, "3")

            assertNull(vm.state.value.mismatch)
        }

    @Test
    fun savingStoresAPrivateUserFoodWithItsUnitsAndNavigatesToIt() =
        runTest {
            val vm = viewModel()
            vm.fillValid()
            vm.type(ManualFoodField.BRAND, "Лавка ржи")
            vm.type(ManualFoodField.GTIN, "4006381333931")
            vm.type(ManualFoodField.FIBER, "7")
            vm.onEvent(ManualFoodEvent.OpenUnitEditor)
            vm.onEvent(ManualFoodEvent.UnitNameChanged("ломтик"))
            vm.onEvent(ManualFoodEvent.UnitGramsChanged("30"))
            vm.onEvent(ManualFoodEvent.ConfirmUnit)

            vm.effects.test {
                vm.onEvent(ManualFoodEvent.Save)

                val saved = assertNotNull(awaitItem() as? ManualFoodEffect.Saved)
                val food = assertNotNull(env.foods.get(saved.foodId))
                assertEquals(FoodSource.USER, food.source)
                assertEquals(FoodStatus.PRIVATE, food.status)
                assertEquals("Лавка ржи", food.brand)
                assertEquals(Nutrients(335.0, 11.5, 2.8, 66.0, fiber = 7.0), food.per100)
                assertEquals(listOf("ломтик" to 30.0), env.foods.units(food.id).map { it.name to it.grams })
            }
        }

    @Test
    fun aSecondTapOnSaveDoesNotCreateTwoFoods() =
        runTest {
            val vm = viewModel()
            vm.fillValid()

            vm.onEvent(ManualFoodEvent.Save)
            vm.onEvent(ManualFoodEvent.Save)

            assertEquals(
                1,
                env.foods
                    .observeSearch("Хлебцы")
                    .first()
                    .size,
            )
        }

    @Test
    fun theUnitEditorValidatesNameGramsAndDuplicates() =
        runTest {
            val vm = viewModel()
            vm.onEvent(ManualFoodEvent.OpenUnitEditor)

            vm.onEvent(ManualFoodEvent.ConfirmUnit)
            assertEquals(FieldError.REQUIRED, vm.errors()[ManualFoodField.UNIT_NAME])
            assertEquals(FieldError.REQUIRED, vm.errors()[ManualFoodField.UNIT_GRAMS])

            vm.onEvent(ManualFoodEvent.UnitNameChanged("ложка"))
            vm.onEvent(ManualFoodEvent.UnitGramsChanged("2001"))
            vm.onEvent(ManualFoodEvent.ConfirmUnit)
            assertEquals(FieldError.UNIT_TOO_HEAVY, vm.errors()[ManualFoodField.UNIT_GRAMS])

            vm.onEvent(ManualFoodEvent.UnitGramsChanged("17"))
            vm.onEvent(ManualFoodEvent.ConfirmUnit)
            assertEquals(listOf(ManualUnit("ложка", 17.0)), vm.state.value.units)
            assertNull(vm.state.value.unitEditor)

            vm.onEvent(ManualFoodEvent.OpenUnitEditor)
            vm.onEvent(ManualFoodEvent.UnitNameChanged(" Ложка "))
            vm.onEvent(ManualFoodEvent.UnitGramsChanged("20"))
            vm.onEvent(ManualFoodEvent.ConfirmUnit)
            assertEquals(FieldError.DUPLICATE_UNIT, vm.errors()[ManualFoodField.UNIT_NAME])
        }

    @Test
    fun aUnitCanBeRemovedAndTheirNumberIsCapped() =
        runTest {
            val vm = viewModel()
            repeat(ManualFoodViewModel.MAX_UNITS) { index ->
                vm.onEvent(ManualFoodEvent.OpenUnitEditor)
                vm.onEvent(ManualFoodEvent.UnitNameChanged("мера $index"))
                vm.onEvent(ManualFoodEvent.UnitGramsChanged("10"))
                vm.onEvent(ManualFoodEvent.ConfirmUnit)
            }
            assertEquals(ManualFoodViewModel.MAX_UNITS, vm.state.value.units.size)
            assertEquals(false, vm.state.value.canAddUnit)

            vm.onEvent(ManualFoodEvent.RemoveUnit(0))

            assertEquals(ManualFoodViewModel.MAX_UNITS - 1, vm.state.value.units.size)
            assertEquals(true, vm.state.value.canAddUnit)
        }

    @Test
    fun detailsFollowTheSettingUntilToggled() =
        runTest {
            val vm = viewModel()
            assertEquals(false, vm.state.value.detailsExpanded)

            settings.setAlwaysShowDetailedNutrients(true)
            assertEquals(true, vm.state.value.detailsExpanded)

            vm.onEvent(ManualFoodEvent.ToggleDetails)
            assertEquals(false, vm.state.value.detailsExpanded)
            settings.setAlwaysShowDetailedNutrients(false)
            assertEquals(false, vm.state.value.detailsExpanded)
        }

    @Test
    fun theShareSwitchIsOffByDefaultSoTheFoodStaysPrivate() =
        runTest {
            val vm = viewModel()
            assertEquals(false, vm.state.value.shareRequested)
            vm.fillValid()
            vm.effects.test {
                vm.onEvent(ManualFoodEvent.Save)
                val food = assertNotNull(env.foods.get((awaitItem() as ManualFoodEffect.Saved).foodId))
                assertEquals(FoodStatus.PRIVATE, food.status)
                assertEquals(false, food.shareRequested)
            }
        }

    @Test
    fun offeringAsksForConsentAndOnlyThenSavesTheFoodForReview() =
        runTest {
            val vm = viewModel()
            vm.fillValid()
            vm.onEvent(ManualFoodEvent.ShareChanged(true))

            vm.effects.test {
                vm.onEvent(ManualFoodEvent.Save)
                assertEquals(true, vm.state.value.consentOpen)
                assertTrue(env.outbox().none { it.entity == "food" })

                vm.onEvent(ManualFoodEvent.ConfirmShareConsent)
                val food = assertNotNull(env.foods.get((awaitItem() as ManualFoodEffect.Saved).foodId))
                assertEquals(FoodStatus.PENDING, food.status)
                assertEquals(true, food.shareRequested)
                assertEquals(false, vm.state.value.consentOpen)
            }
        }

    @Test
    fun decliningTheConsentSavesNothingAndKeepsTheForm() =
        runTest {
            val vm = viewModel()
            vm.fillValid()
            vm.onEvent(ManualFoodEvent.ShareChanged(true))
            vm.onEvent(ManualFoodEvent.Save)
            vm.onEvent(ManualFoodEvent.DismissShareConsent)

            assertEquals(false, vm.state.value.consentOpen)
            assertEquals("Хлебцы", vm.form.value.name)
            assertTrue(env.outbox().none { it.entity == "food" })
        }

    @Test
    fun editingFillsTheFormFromTheFoodAndKeepsItsMeasuresAndTheConsent() =
        runTest {
            env.guard.onLogin("user-1")
            val saved =
                env
                    .saveFood(
                        ManualFoodInput(
                            name = "Хлебцы",
                            brand = "Лавка",
                            per100 = Nutrients(335.0, 11.5, 2.8, 66.0, fiber = 7.0),
                            units = listOf(UnitInput(name = "ломтик", grams = 30.0)),
                            shareRequested = true,
                        ),
                    ).successOrFail()
                    .food
            val vm =
                ManualFoodViewModel(
                    ManualFoodArgs(null, saved.id),
                    env.saveFood,
                    settings,
                    LoadCardItem(env.foods, env.recipes, env.computeRecipePer100),
                )
            backgroundScope.launch { vm.state.collect {} }
            runCurrent()

            val form = vm.form.value
            assertEquals("Хлебцы", form.name)
            assertEquals("11,5", form.protein)
            assertEquals("335", form.kcal)
            assertEquals("7", form.fiber)
            assertEquals("", form.sugar)
            assertEquals(true, vm.state.value.shareRequested)

            vm.effects.test {
                vm.type(ManualFoodField.NAME, "Хлебцы цельные")
                vm.onEvent(ManualFoodEvent.Save)
                assertEquals(saved.id, (awaitItem() as ManualFoodEffect.Saved).foodId) // edited in place, no consent
            }
            val unitsAfter = env.foods.units(saved.id)
            assertEquals(listOf("ломтик"), unitsAfter.map { it.name })
            assertEquals(FoodStatus.PENDING, env.foods.get(saved.id)?.status)
        }
}
