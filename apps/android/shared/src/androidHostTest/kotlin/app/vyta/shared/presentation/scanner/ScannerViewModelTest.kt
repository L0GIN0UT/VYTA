@file:Suppress("MagicNumber")

package app.vyta.shared.presentation.scanner

import app.cash.turbine.test
import app.vyta.shared.catalog.BarcodeLookup
import app.vyta.shared.catalog.DeferReason
import app.vyta.shared.catalog.FoundVia
import app.vyta.shared.catalog.NeedsReviewDto
import app.vyta.shared.catalog.PrefillDto
import app.vyta.shared.catalog.PrefillPer100Dto
import app.vyta.shared.diary.DbTest
import app.vyta.shared.diary.MealSlotKeys
import app.vyta.shared.diary.ObserveDay
import app.vyta.shared.food.LoadCardItem
import app.vyta.shared.food.ObserveDayBudget
import app.vyta.shared.food.ObserveFavoriteIds
import app.vyta.shared.food.ObserveLoggableSlots
import app.vyta.shared.goals.ObservePlanFor
import app.vyta.shared.presentation.UserMessages
import app.vyta.shared.presentation.food.CardSource
import app.vyta.shared.presentation.food.ManualFoodPrefill
import app.vyta.shared.presentation.food.ProductCardEvent
import app.vyta.shared.scanner.CameraAccess
import app.vyta.shared.scanner.ScanOutcome
import app.vyta.shared.settings.InMemorySettingsStore
import app.vyta.shared.sync.SyncLogger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ScannerViewModelTest : DbTest() {
    private val messages =
        UserMessages(
            object : SyncLogger {
                override fun warn(message: String) = Unit
            },
        )
    private val settings = InMemorySettingsStore()
    private val online = MutableStateFlow(true)
    private val lookups = mutableListOf<String>()
    private var answer: suspend (String) -> BarcodeLookup = { BarcodeLookup.NotFound }

    private val product = ScanOutcome.Product("04006381333931", "4006381333931")

    @BeforeTest
    fun setMain() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterTest
    fun resetMain() = Dispatchers.resetMain()

    private fun TestScope.viewModel(slot: String? = null): ScannerViewModel {
        val vm =
            ScannerViewModel(
                ScannerArgs(DAY, slot),
                env.clock,
                { code ->
                    lookups += code
                    answer(code)
                },
                LoadCardItem(env.foods, env.recipes, env.computeRecipePer100),
                ObserveFavoriteIds(env.foods),
                ObserveLoggableSlots(env.slots),
                ObserveDayBudget(ObservePlanFor(env.profiles), ObserveDay(env.diary)),
                env.addEntry,
                messages,
                settings,
                online,
            )
        backgroundScope.launch { vm.state.collect {} }
        runCurrent()
        return vm
    }

    private fun ScannerViewModel.granted() {
        onEvent(ScannerEvent.CameraStatus(hasCamera = true, granted = true, shouldShowRationale = false))
    }

    private val ScannerViewModel.sheet get() = state.value.sheet

    // ---- permission ----

    private fun ScannerViewModel.status(granted: Boolean = false, rationale: Boolean = false) {
        onEvent(ScannerEvent.CameraStatus(hasCamera = true, granted = granted, shouldShowRationale = rationale))
    }

    @Test
    fun theFirstVisitAsksAtOnceAndAskingStoresNothing() =
        runTest {
            val vm = viewModel()
            vm.status()
            runCurrent()
            assertEquals(CameraAccess.NEEDS_REQUEST, vm.state.value.access)

            vm.onEvent(ScannerEvent.PermissionRequested)
            runCurrent()

            assertEquals(CameraAccess.REQUESTING, vm.state.value.access)
            assertEquals(false, settings.settings.first().cameraDeniedWithoutRationale)
        }

    @Test
    fun aRefusalWithARationaleExplainsAndAllowsAskingAgain() =
        runTest {
            val vm = viewModel()
            vm.onEvent(ScannerEvent.PermissionRequested)
            vm.onEvent(ScannerEvent.PermissionResult(granted = false, shouldShowRationale = true))
            runCurrent()

            assertEquals(CameraAccess.DENIED, vm.state.value.access)
            assertEquals(false, settings.settings.first().cameraDeniedWithoutRationale)
        }

    @Test
    fun aDismissedDialogLooksLikeAForeverRefusalSoTheScreenAsksOnceMoreBeforePointingToSettings() =
        runTest {
            val vm = viewModel()
            vm.onEvent(ScannerEvent.PermissionRequested)
            // Tapped outside the dialog: denied and no rationale, exactly like "don't ask again".
            vm.onEvent(ScannerEvent.PermissionResult(granted = false, shouldShowRationale = false))
            runCurrent()
            assertEquals(CameraAccess.DENIED, vm.state.value.access)
            assertTrue(settings.settings.first().cameraDeniedWithoutRationale)

            // "Разрешить" asks again; the dialog really shows this time and the user allows.
            vm.onEvent(ScannerEvent.PermissionRequested)
            vm.onEvent(ScannerEvent.PermissionResult(granted = true, shouldShowRationale = false))
            runCurrent()

            assertEquals(CameraAccess.GRANTED, vm.state.value.access)
            assertEquals(false, settings.settings.first().cameraDeniedWithoutRationale)
        }

    @Test
    fun onlyAnotherRefusalWithoutADialogSendsToTheSettingsAndItSticksOnReturn() =
        runTest {
            val vm = viewModel()
            vm.onEvent(ScannerEvent.PermissionRequested)
            vm.onEvent(ScannerEvent.PermissionResult(granted = false, shouldShowRationale = false))
            vm.onEvent(ScannerEvent.PermissionRequested)
            vm.onEvent(ScannerEvent.PermissionResult(granted = false, shouldShowRationale = false))
            runCurrent()
            assertEquals(CameraAccess.PERMANENTLY_DENIED, vm.state.value.access)

            vm.status()
            runCurrent()
            assertEquals(CameraAccess.PERMANENTLY_DENIED, vm.state.value.access)

            // Back from the app settings with the camera switched on.
            vm.status(granted = true)
            runCurrent()
            assertEquals(CameraAccess.GRANTED, vm.state.value.access)
            assertTrue(vm.state.value.analyzing)
        }

    @Test
    fun aRememberedRefusalIsAskedAgainAfterARestart() =
        runTest {
            settings.setCameraDeniedWithoutRationale(true)
            val vm = viewModel()
            vm.status()
            runCurrent()

            assertEquals(CameraAccess.DENIED, vm.state.value.access)
        }

    @Test
    fun aOneTimeGrantThatExpiredAsksAgainInsteadOfSendingToSettings() =
        runTest {
            val vm = viewModel()
            vm.onEvent(ScannerEvent.PermissionRequested)
            vm.onEvent(ScannerEvent.PermissionResult(granted = true, shouldShowRationale = false))
            runCurrent()
            assertEquals(CameraAccess.GRANTED, vm.state.value.access)

            // Later the "only this time" grant is gone: not granted, no rationale, nothing remembered as refused.
            vm.status()
            runCurrent()

            assertEquals(CameraAccess.NEEDS_REQUEST, vm.state.value.access)
        }

    @Test
    fun aDeviceWithoutACameraOffersOnlyManualEntry() =
        runTest {
            val vm = viewModel()
            vm.onEvent(ScannerEvent.CameraStatus(hasCamera = false, granted = false, shouldShowRationale = false))
            runCurrent()

            assertEquals(CameraAccess.NO_CAMERA, vm.state.value.access)
            assertEquals(false, vm.state.value.analyzing)
        }

    @Test
    fun aStatusReadWhileTheSystemDialogIsUpDoesNotFlickerTheScreen() =
        runTest {
            val vm = viewModel()
            vm.onEvent(ScannerEvent.PermissionRequested)
            vm.onEvent(ScannerEvent.CameraStatus(hasCamera = true, granted = false, shouldShowRationale = false))
            runCurrent()

            assertEquals(CameraAccess.REQUESTING, vm.state.value.access)
        }

    @Test
    fun aCameraFailureShowsTheErrorAndRetryBindsAgain() =
        runTest {
            val vm = viewModel()
            vm.granted()
            runCurrent()

            vm.onEvent(ScannerEvent.CameraFailed)
            assertTrue(vm.state.value.cameraError)
            assertEquals(false, vm.state.value.analyzing)

            vm.onEvent(ScannerEvent.RetryCamera)
            assertEquals(false, vm.state.value.cameraError)
            assertEquals(1, vm.state.value.cameraAttempt)
        }

    // ---- results ----

    @Test
    fun aReadProductIsLookedUpByItsGtin14AndFoundShowsACardToLog() =
        runTest {
            val yogurt = food("Йогурт греческий")
            answer = { BarcodeLookup.Found(yogurt, FoundVia.CACHE) }
            val vm = viewModel()
            vm.granted()
            runCurrent()

            vm.effects.test {
                vm.onEvent(ScannerEvent.Scanned(product))
                assertEquals(ScannerEffect.ScanSucceeded, awaitItem())
            }

            assertEquals(listOf("04006381333931"), lookups)
            val found = assertIs<ScannerSheet.Found>(vm.sheet)
            assertEquals("4006381333931", found.code)
            assertEquals("Йогурт греческий", found.card.name)
            assertEquals(100.0, found.card.quantity)
            assertEquals(false, vm.state.value.analyzing)
        }

    @Test
    fun aFoundOwnProductNamesYouAsTheSource() =
        runTest {
            val own = food("Мой хлеб")
            answer = { BarcodeLookup.Found(own, FoundVia.OWN) }
            val vm = viewModel()
            vm.onEvent(ScannerEvent.Scanned(product))
            runCurrent()

            assertEquals(CardSource.OWN, assertIs<ScannerSheet.Found>(vm.sheet).card.source)
        }

    @Test
    fun theLookingSheetAppearsOnlyAfterAShortWait() =
        runTest {
            val gate = CompletableDeferred<BarcodeLookup>()
            answer = { gate.await() }
            val vm = viewModel()
            vm.onEvent(ScannerEvent.Scanned(product))

            advanceTimeBy(299)
            assertEquals(ScannerSheet.None, vm.sheet)
            assertEquals(false, vm.state.value.analyzing, "reading stops as soon as a code is accepted")

            advanceTimeBy(2)
            assertEquals(ScannerSheet.Looking("4006381333931"), vm.sheet)

            gate.complete(BarcodeLookup.NotFound)
            runCurrent()
            assertEquals(ScannerSheet.NotFound("4006381333931"), vm.sheet)
        }

    @Test
    fun aFastAnswerNeverFlashesTheLookingSheet() =
        runTest {
            answer = { BarcodeLookup.NotFound }
            val vm = viewModel()
            val seen = mutableListOf<ScannerSheet>()
            backgroundScope.launch { vm.state.collect { seen += it.sheet } }
            vm.onEvent(ScannerEvent.Scanned(product))
            advanceTimeBy(1_000)

            assertTrue(seen.none { it is ScannerSheet.Looking }, seen.toString())
            assertEquals(ScannerSheet.NotFound("4006381333931"), seen.last())
        }

    @Test
    fun cancellingTheLookupIgnoresItsLateAnswer() =
        runTest {
            val gate = CompletableDeferred<BarcodeLookup>()
            answer = { gate.await() }
            val vm = viewModel()
            vm.granted()
            vm.onEvent(ScannerEvent.Scanned(product))
            advanceTimeBy(400)
            assertIs<ScannerSheet.Looking>(vm.sheet)

            vm.onEvent(ScannerEvent.CancelLookup)
            gate.complete(BarcodeLookup.NotFound)
            runCurrent()

            assertEquals(ScannerSheet.None, vm.sheet)
        }

    @Test
    fun aSecondReadWhileASheetIsUpIsIgnored() =
        runTest {
            val vm = viewModel()
            vm.onEvent(ScannerEvent.Scanned(product))
            runCurrent()
            vm.onEvent(ScannerEvent.Scanned(ScanOutcome.Product("04607098765437", "4607098765437")))
            runCurrent()

            assertEquals(1, lookups.size)
        }

    @Test
    fun notFoundOffersTheManualFormWithTheCode() =
        runTest {
            answer = { BarcodeLookup.NotFound }
            val vm = viewModel()
            vm.onEvent(ScannerEvent.Scanned(product))
            runCurrent()
            assertEquals(ScannerSheet.NotFound("4006381333931"), vm.sheet)

            vm.effects.test {
                skipItems(1) // the haptic of the read
                vm.onEvent(ScannerEvent.EnterFoodManually)
                assertEquals(
                    ScannerEffect.OpenManualFood(
                        ManualFoodPrefill(gtin = "4006381333931"),
                        review = false,
                        slotKey = MealSlotKeys.LUNCH,
                    ),
                    awaitItem(),
                )
            }
            assertEquals(
                ScannerSheet.NotFound("4006381333931"),
                vm.sheet,
                "the sheet is dismissed when the screen is back",
            )
            assertEquals(false, vm.state.value.analyzing, "nothing is read while the form is open")

            vm.onEvent(ScannerEvent.DismissSheet)
            assertEquals(ScannerSheet.None, vm.sheet)
        }

    @Test
    fun needsReviewPrefillsTheFormAndAsksForAReview() =
        runTest {
            val draft =
                NeedsReviewDto(
                    "04006381333931",
                    PrefillDto("Хлебцы", "Лавка ржи", PrefillPer100Dto(kcal = 310.0, protein = 11.5)),
                )
            answer = { BarcodeLookup.NeedsReview(draft) }
            val vm = viewModel()
            vm.onEvent(ScannerEvent.Scanned(product))
            runCurrent()
            assertEquals(ScannerSheet.NeedsReview("4006381333931"), vm.sheet)

            vm.effects.test {
                skipItems(1) // the haptic of the read
                vm.onEvent(ScannerEvent.EnterFoodManually)
                val effect = assertIs<ScannerEffect.OpenManualFood>(awaitItem())
                assertTrue(effect.review)
                assertEquals(MealSlotKeys.LUNCH, effect.slotKey)
                assertEquals(ManualFoodPrefill("Хлебцы", "Лавка ржи", "4006381333931", "310", "11,5"), effect.prefill)
            }
        }

    @Test
    fun deferredAndFailedAreShownAsTheirOwnSheets() =
        runTest {
            val vm = viewModel()
            answer = { BarcodeLookup.Deferred(DeferReason.OFFLINE) }
            vm.onEvent(ScannerEvent.Scanned(product))
            runCurrent()
            assertEquals(ScannerSheet.Deferred("4006381333931", DeferReason.OFFLINE), vm.sheet)

            vm.onEvent(ScannerEvent.DismissSheet)
            answer = { BarcodeLookup.Failed }
            vm.onEvent(ScannerEvent.Scanned(product))
            runCurrent()
            assertEquals(ScannerSheet.Failed("4006381333931"), vm.sheet)
        }

    @Test
    fun theDeferredSheetCarriesWhyTheCodeWasKept() =
        runTest {
            val vm = viewModel()
            listOf(DeferReason.RETRY_SOON, DeferReason.OWN_FOOD).forEach { reason ->
                answer = { BarcodeLookup.Deferred(reason) }
                vm.onEvent(ScannerEvent.Scanned(product))
                runCurrent()
                assertEquals(ScannerSheet.Deferred("4006381333931", reason), vm.sheet)
                vm.onEvent(ScannerEvent.DismissSheet)
            }
        }

    @Test
    fun aCodeThatIsNoProductHasItsOwnSheetAndNeverLooksAnythingUp() =
        runTest {
            val vm = viewModel()
            vm.onEvent(ScannerEvent.Scanned(ScanOutcome.NotAProduct(null)))
            runCurrent()

            assertEquals(ScannerSheet.NotAProduct, vm.sheet)
            assertTrue(lookups.isEmpty())
        }

    @Test
    fun rateLimitedCountsDownAndAllowsRetryOnlyAtZero() =
        runTest {
            answer = { BarcodeLookup.RateLimited(3) }
            val vm = viewModel()
            vm.onEvent(ScannerEvent.Scanned(product))
            runCurrent()
            assertEquals(ScannerSheet.RateLimited("4006381333931", 3), vm.sheet)

            vm.onEvent(ScannerEvent.RetryLookup)
            runCurrent()
            assertEquals(1, lookups.size, "too early")

            advanceTimeBy(3_100)
            assertEquals(ScannerSheet.RateLimited("4006381333931", 0), vm.sheet)

            answer = { BarcodeLookup.NotFound }
            vm.onEvent(ScannerEvent.RetryLookup)
            runCurrent()
            assertEquals(2, lookups.size)
            assertEquals(ScannerSheet.NotFound("4006381333931"), vm.sheet)
        }

    @Test
    fun aMissingOrHugeRetryAfterIsBounded() =
        runTest {
            answer = { BarcodeLookup.RateLimited(null) }
            val vm = viewModel()
            vm.onEvent(ScannerEvent.Scanned(product))
            runCurrent()
            assertEquals(30, assertIs<ScannerSheet.RateLimited>(vm.sheet).secondsLeft)

            vm.onEvent(ScannerEvent.DismissSheet)
            answer = { BarcodeLookup.RateLimited(86_400) }
            vm.onEvent(ScannerEvent.Scanned(product))
            runCurrent()
            assertEquals(120, assertIs<ScannerSheet.RateLimited>(vm.sheet).secondsLeft)
        }

    @Test
    fun dismissingASheetResumesReading() =
        runTest {
            answer = { BarcodeLookup.NotFound }
            val vm = viewModel()
            vm.granted()
            vm.onEvent(ScannerEvent.Scanned(product))
            runCurrent()
            assertEquals(false, vm.state.value.analyzing)

            vm.onEvent(ScannerEvent.DismissSheet)

            assertEquals(ScannerSheet.None, vm.sheet)
            assertTrue(vm.state.value.analyzing)
        }

    @Test
    fun theOfflineBannerFollowsTheNetwork() =
        runTest {
            val vm = viewModel()
            assertEquals(false, vm.state.value.offline)
            online.value = false
            runCurrent()
            assertTrue(vm.state.value.offline)
        }

    // ---- manual code ----

    @Test
    fun aTypedCodeKeepsOnlyDigitsAndAWrongCheckDigitShowsAtOnce() =
        runTest {
            val vm = viewModel()
            vm.onEvent(ScannerEvent.OpenManualCode)

            vm.onEvent(ScannerEvent.ManualCodeChanged("4006 3813-33932"))

            assertEquals(ManualCodeState("4006381333932", ManualCodeError.CHECKSUM), vm.state.value.manual)
            assertEquals(
                false,
                vm.state.value.manual
                    ?.canSubmit,
            )
        }

    @Test
    fun aWrongLengthIsReportedOnlyAfterTypingPaused() =
        runTest {
            val vm = viewModel()
            vm.onEvent(ScannerEvent.OpenManualCode)
            vm.onEvent(ScannerEvent.ManualCodeChanged("46070987654"))
            assertEquals(
                null,
                vm.state.value.manual
                    ?.error,
            )

            advanceTimeBy(1_100)
            assertEquals(
                ManualCodeError.LENGTH,
                vm.state.value.manual
                    ?.error,
            )

            // Typing on clears it and restarts the wait.
            vm.onEvent(ScannerEvent.ManualCodeChanged("4607098"))
            assertEquals(
                null,
                vm.state.value.manual
                    ?.error,
            )
        }

    @Test
    fun aValidTypedCodeIsLookedUpLikeAScannedOneWithoutAHaptic() =
        runTest {
            val vm = viewModel()
            vm.onEvent(ScannerEvent.OpenManualCode)
            vm.onEvent(ScannerEvent.ManualCodeChanged("4006381333931"))
            assertTrue(assertNotNull(vm.state.value.manual).canSubmit)

            vm.effects.test {
                vm.onEvent(ScannerEvent.SubmitManualCode)
                runCurrent()
                expectNoEvents()
            }
            assertEquals(listOf("04006381333931"), lookups)
            assertEquals(null, vm.state.value.manual)
            assertEquals(ScannerSheet.NotFound("4006381333931"), vm.sheet)
        }

    @Test
    fun anInvalidTypedCodeCannotBeSubmitted() =
        runTest {
            val vm = viewModel()
            vm.onEvent(ScannerEvent.OpenManualCode)
            vm.onEvent(ScannerEvent.ManualCodeChanged("4006381333932"))
            vm.onEvent(ScannerEvent.SubmitManualCode)
            runCurrent()

            assertTrue(lookups.isEmpty())
        }

    @Test
    fun closingManualEntryReturnsToTheCamera() =
        runTest {
            val vm = viewModel()
            vm.onEvent(ScannerEvent.OpenManualCode)
            vm.onEvent(ScannerEvent.CloseManualCode)
            assertEquals(null, vm.state.value.manual)
        }

    // ---- logging ----

    @Test
    fun loggingAFoundProductWritesTheEntryIntoTheMealAndReportsIt() =
        runTest {
            val yogurt = food("Йогурт", units = emptyList())
            answer = { BarcodeLookup.Found(yogurt, FoundVia.CATALOG) }
            val vm = viewModel(slot = MealSlotKeys.SNACK)
            vm.onEvent(ScannerEvent.Scanned(product))
            runCurrent()
            vm.onEvent(ScannerEvent.Card(ProductCardEvent.Step(1)))
            assertEquals(110.0, assertIs<ScannerSheet.Found>(vm.sheet).card.quantity)

            vm.effects.test {
                skipItems(1)
                vm.onEvent(ScannerEvent.Card(ProductCardEvent.Save))
                assertEquals(ScannerEffect.Logged, awaitItem())
            }

            val entries = env.diary.entries(DAY)
            assertEquals(1, entries.size)
            assertEquals(MealSlotKeys.SNACK, entries.single().mealSlot)
            assertEquals(110.0, entries.single().grams)
        }

    @Test
    fun aDoubleTapOnRecordLogsOnce() =
        runTest {
            val yogurt = food("Йогурт")
            answer = { BarcodeLookup.Found(yogurt, FoundVia.CATALOG) }
            val vm = viewModel()
            vm.onEvent(ScannerEvent.Scanned(product))
            runCurrent()

            vm.onEvent(ScannerEvent.Card(ProductCardEvent.Save))
            vm.onEvent(ScannerEvent.Card(ProductCardEvent.Save))
            runCurrent()

            assertEquals(1, env.diary.entries(DAY).size)
        }

    @Test
    fun detailsOpenInPlaceAndEveryNewCodeStartsClosed() =
        runTest {
            val yogurt = food("Йогурт")
            answer = { BarcodeLookup.Found(yogurt, FoundVia.CATALOG) }
            val vm = viewModel()
            vm.onEvent(ScannerEvent.Scanned(product))
            runCurrent()

            vm.onEvent(ScannerEvent.Card(ProductCardEvent.ToggleDetails))
            assertEquals(true, (vm.state.value.sheet as ScannerSheet.Found).card.detailsExpanded)
            vm.onEvent(ScannerEvent.DismissSheet)
            vm.onEvent(ScannerEvent.Scanned(product))
            runCurrent()

            assertEquals(false, (vm.state.value.sheet as ScannerSheet.Found).card.detailsExpanded)
        }

    @Test
    fun theScanContextNamesTheExplicitMealAndTheDay() =
        runTest {
            val vm = viewModel(slot = MealSlotKeys.DINNER)

            val context = assertNotNull(vm.state.value.context)
            assertEquals("Ужин", context.slotName)
            assertEquals(DAY, context.date)
            assertEquals(DAY, context.today)
        }

    @Test
    fun withoutAMealTheScanContextFallsBackToTheMealOfTheTimeOfDay() =
        runTest {
            // The fixed test clock stands at noon: the same meal the scan would be logged into.
            val vm = viewModel()

            assertEquals(
                "Обед",
                vm.state.value.context
                    ?.slotName,
            )
        }
}
