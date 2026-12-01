@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@file:Suppress("MagicNumber")

package app.vyta.shared.presentation.progress

import app.cash.turbine.test
import app.vyta.shared.common.DomainResult
import app.vyta.shared.common.MutableClock
import app.vyta.shared.common.invalid
import app.vyta.shared.goals.InsufficientReason
import app.vyta.shared.presentation.aPlan
import app.vyta.shared.presentation.installTestMain
import app.vyta.shared.presentation.removeTestMain
import app.vyta.shared.weight.AcceptedNorm
import app.vyta.shared.weight.BelowFloorOption
import app.vyta.shared.weight.NormSuggestion
import app.vyta.shared.weight.NormSuggestionState
import app.vyta.shared.weight.ObserveWeights
import app.vyta.shared.weight.STALE_SUGGESTION
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.plus
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NormSuggestionViewModelTest {
    private val clock = MutableClock()
    private val goals = FakeGoals()
    private val weights = FakeWeights(clock)
    private val gateway = FakeGateway(clock)
    private val eaten = MutableStateFlow(0)

    @BeforeTest
    fun setUp() = installTestMain()

    @AfterTest
    fun tearDown() = removeTestMain()

    private fun TestScope.viewModel(): NormSuggestionViewModel {
        val viewModel = NormSuggestionViewModel(gateway, goals, ObserveWeights(weights), EatenOn { eaten }, clock)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.state.collect {} }
        return viewModel
    }

    private fun suggestion(
        proposed: Int = 2050,
        belowFloor: BelowFloorOption? = null,
        effectiveFrom: kotlinx.datetime.LocalDate = TODAY,
    ) = NormSuggestion(
        basedOnPlanId = "plan-1",
        basedOnPlanUpdatedAt = 1L,
        basedOnProfileUpdatedAt = 1L,
        effectiveFrom = effectiveFrom,
        previousKcal = 2200,
        proposedKcal = proposed,
        proteinG = 145,
        fatG = 64,
        carbG = 220,
        tdeeNew = 2300.0,
        tdeeObserved = 2250.0,
        bmr = 1750.0,
        trendWeightKg = 80.4,
        windowStart = day(-14),
        windowEnd = day(-1),
        reasons = emptyList(),
        warnings = emptyList(),
        requiresConfirmation = false,
        avgIntakeKcal = 2100.0,
        trendStartKg = 80.9,
        trendEndKg = 80.4,
        completeDays = 13,
        weighInsInWindow = 9,
        calculatedKcal = 2050,
        dailyDeltaKcal = -250.0,
        floorKcal = 1500,
        trendSpanDays = 13,
        tdeePrevious = 2250.0,
        tdeeSmoothed = 2265.0,
        rateKgPerWeek = -0.5,
        belowFloor = belowFloor,
    )

    private fun accepted(plan: app.vyta.shared.goals.SavedPlan) = AcceptedNorm(plan, 2L, aPlan(), aProfile())

    private fun floorOption() = BelowFloorOption(kcal = 1420, floorKcal = 1500, proteinG = 140, fatG = 60, carbG = 150)

    @Test
    fun everyDomainStateMapsToACard() =
        runTest {
            val vm = viewModel()
            val cases =
                listOf(
                    NormSuggestionState.NoPlan to NormCardUi.Hidden,
                    NormSuggestionState.Invalid to NormCardUi.Hidden,
                    NormSuggestionState.NotDue(day(5)) to NormCardUi.NextCheck(day(5)),
                    NormSuggestionState.Unchanged(2200, TODAY) to
                        NormCardUi.Fine(2200, TODAY, TODAY.plus(DatePeriod(days = 7))),
                    NormSuggestionState.Insufficient(InsufficientReason.TooFewWeighIns(2, 4)) to
                        NormCardUi.Insufficient(InsufficientReason.TooFewWeighIns(2, 4), windowDays = 14),
                )
            cases.forEach { (domain, card) ->
                gateway.state = domain
                // A weigh-in is a change that triggers a recompute after the debounce.
                weights.seed(day(-cases.indexOfFirst { it.first == domain } - 1) to 80.0)
                advanceTimeBy(NORM_RECOMPUTE_DEBOUNCE_MILLIS + 1)
                runCurrent()
                assertEquals(card, vm.state.value.card, domain.toString())
            }
        }

    @Test
    fun aProposalCarriesWhatWasEatenTodayForTheRemainingLine() =
        runTest {
            eaten.value = 420
            gateway.state = NormSuggestionState.Proposal(suggestion(proposed = 2050))

            val card = assertIs<NormCardUi.Proposal>(viewModel().state.value.card)

            assertEquals(420, card.eatenTodayKcal)
            assertEquals(1630, card.remainingAfterKcal)
        }

    @Test
    fun theRemainingLineFollowsTheDiaryWithoutARecompute() =
        runTest {
            gateway.state = NormSuggestionState.Proposal(suggestion(proposed = 2050))
            val vm = viewModel()
            val calls = gateway.currentCalls

            eaten.value = 900
            runCurrent()

            val card = assertIs<NormCardUi.Proposal>(vm.state.value.card)
            assertEquals(900, card.eatenTodayKcal)
            assertEquals(1150, card.remainingAfterKcal)
            assertEquals(calls, gateway.currentCalls, "the proposal itself was not recomputed")
        }

    @Test
    fun theDiaryShowsTheCardOnlyForAProposalAndOnlyOnToday() =
        runTest {
            gateway.state = NormSuggestionState.Proposal(suggestion())
            val vm = viewModel()
            assertTrue(vm.state.value.diaryProposal(viewingToday = true) != null)
            assertNull(vm.state.value.diaryProposal(viewingToday = false))

            listOf(
                NormSuggestionState.NotDue(day(3)),
                NormSuggestionState.Unchanged(2200, TODAY),
                NormSuggestionState.Insufficient(InsufficientReason.TooFewWeighIns(1, 4)),
                NormSuggestionState.NoPlan,
            ).forEachIndexed { i, domain ->
                gateway.state = domain
                weights.seed(day(-i - 1) to 80.0)
                advanceTimeBy(NORM_RECOMPUTE_DEBOUNCE_MILLIS + 1)
                runCurrent()
                assertNull(vm.state.value.diaryProposal(viewingToday = true), domain.toString())
            }
        }

    @Test
    fun acceptingSavesExactlyTheShownProposalAndOffersUndo() =
        runTest {
            val shown = suggestion(proposed = 2050)
            gateway.state = NormSuggestionState.Proposal(shown)
            val plan = aPlan().copy(kcalTarget = 2050)
            gateway.acceptResult = { _, _ ->
                gateway.state = NormSuggestionState.NotDue(day(7))
                DomainResult.Success(accepted(plan))
            }
            val vm = viewModel()

            vm.effects.test {
                vm.onEvent(NormEvent.Accept)
                val effect = assertIs<NormEffect.Accepted>(awaitItem())
                assertEquals(2050, effect.kcal)
                assertFalse(effect.belowFloor)
                assertEquals(plan, effect.undo.plan)
            }
            assertEquals(listOf(shown to false), gateway.accepts)
            assertFalse(vm.state.value.accepting)
        }

    @Test
    fun aDoubleTapOnAcceptSavesOnceAndTheButtonStaysOffUntilAnotherCardArrives() =
        runTest {
            gateway.state = NormSuggestionState.Proposal(suggestion())
            gateway.acceptResult = { _, _ -> DomainResult.Success(accepted(aPlan())) }
            val vm = viewModel()

            vm.onEvent(NormEvent.Accept)
            vm.onEvent(NormEvent.Accept)
            runCurrent()

            assertEquals(1, gateway.accepts.size)
            // The card is still the same proposal (the fake does not move on): the lock holds.
            assertTrue(vm.state.value.accepting)

            gateway.state = NormSuggestionState.NotDue(day(7))
            weights.seed(day(-1) to 80.0)
            advanceTimeBy(NORM_RECOMPUTE_DEBOUNCE_MILLIS + 1)
            runCurrent()

            assertFalse(vm.state.value.accepting)
        }

    @Test
    fun aDoubleTapOnKeepKeepsOnce() =
        runTest {
            gateway.state = NormSuggestionState.Proposal(suggestion())
            val vm = viewModel()

            vm.onEvent(NormEvent.Keep)
            vm.onEvent(NormEvent.Keep)
            runCurrent()

            assertEquals(1, gateway.keeps)
        }

    @Test
    fun belowTheFloorOnlyThroughTheConfirmationSheet() =
        runTest {
            val option = floorOption()
            gateway.state = NormSuggestionState.Proposal(suggestion(proposed = 1500, belowFloor = option))
            gateway.acceptResult = { _, allow ->
                DomainResult.Success(
                    accepted(aPlan().copy(kcalTarget = if (allow) 1420 else 1500, belowFloorConfirmed = allow)),
                )
            }
            val vm = viewModel()

            // Confirming without opening the sheet is ignored.
            vm.onEvent(NormEvent.ConfirmBelowFloor)
            assertTrue(gateway.accepts.isEmpty())

            vm.onEvent(NormEvent.OpenBelowFloor)
            assertTrue(vm.state.value.belowFloorOpen)
            vm.effects.test {
                vm.onEvent(NormEvent.ConfirmBelowFloor)
                val effect = assertIs<NormEffect.Accepted>(awaitItem())
                assertEquals(1420, effect.kcal)
                assertTrue(effect.belowFloor)
            }
            assertEquals(true, gateway.accepts.single().second)
            assertFalse(vm.state.value.belowFloorOpen)
        }

    @Test
    fun theSafeChoiceInTheSheetIsTheNormalAccept() =
        runTest {
            gateway.state = NormSuggestionState.Proposal(suggestion(proposed = 1500, belowFloor = floorOption()))
            gateway.acceptResult = { _, _ -> DomainResult.Success(accepted(aPlan().copy(kcalTarget = 1500))) }
            val vm = viewModel()
            vm.onEvent(NormEvent.OpenBelowFloor)

            vm.onEvent(NormEvent.Accept)

            assertEquals(false, gateway.accepts.single().second)
            assertFalse(vm.state.value.belowFloorOpen)
        }

    @Test
    fun noBelowFloorSheetWithoutAnOptionAndClosingIsPossible() =
        runTest {
            gateway.state = NormSuggestionState.Proposal(suggestion())
            val vm = viewModel()
            vm.onEvent(NormEvent.OpenBelowFloor)
            assertFalse(vm.state.value.belowFloorOpen)

            gateway.state = NormSuggestionState.Proposal(suggestion(belowFloor = floorOption()))
            weights.seed(day(-1) to 80.0)
            advanceTimeBy(NORM_RECOMPUTE_DEBOUNCE_MILLIS + 1)
            runCurrent()
            vm.onEvent(NormEvent.OpenBelowFloor)
            assertTrue(vm.state.value.belowFloorOpen)
            vm.onEvent(NormEvent.CloseBelowFloor)
            assertFalse(vm.state.value.belowFloorOpen)
        }

    @Test
    fun keepingHidesTheCardUntilNextWeekAndReportsTheDate() =
        runTest {
            gateway.state = NormSuggestionState.Proposal(suggestion())
            val vm = viewModel()

            vm.effects.test {
                // The domain answers "not due" once the proposal was declined.
                gateway.state = NormSuggestionState.NotDue(day(7))
                vm.onEvent(NormEvent.Keep)
                assertEquals(NormEffect.Kept(day(7)), awaitItem())
            }
            assertEquals(1, gateway.keeps)
            assertEquals(NormCardUi.NextCheck(day(7)), vm.state.value.card)
            assertNull(vm.state.value.diaryProposal(viewingToday = true))
        }

    @Test
    fun aStaleAcceptRecomputesAndSaysSoInsteadOfOverwriting() =
        runTest {
            gateway.state = NormSuggestionState.Proposal(suggestion(proposed = 2050))
            gateway.acceptResult = { _, _ -> invalid(STALE_SUGGESTION) }
            val vm = viewModel()
            val callsBefore = gateway.currentCalls
            gateway.state = NormSuggestionState.Proposal(suggestion(proposed = 2100))

            vm.onEvent(NormEvent.Accept)

            assertEquals(NormNotice.STALE_RECOMPUTED, vm.state.value.notice)
            assertTrue(gateway.currentCalls > callsBefore)
            assertEquals(2100, assertIs<NormCardUi.Proposal>(vm.state.value.card).suggestion.proposedKcal)
            assertFalse(vm.state.value.accepting)

            vm.onEvent(NormEvent.DismissNotice)
            assertNull(vm.state.value.notice)
        }

    @Test
    fun anotherFailureIsReportedWithoutANotice() =
        runTest {
            gateway.state = NormSuggestionState.Proposal(suggestion())
            gateway.acceptResult = { _, _ -> invalid("plan_out_of_bounds") }
            val vm = viewModel()

            vm.effects.test {
                vm.onEvent(NormEvent.Accept)
                assertEquals(NormEffect.Failed(NormFailure.ACCEPT), awaitItem())
            }
            assertNull(vm.state.value.notice)
        }

    @Test
    fun undoingTakesTheNormBackAndTheProposalReturns() =
        runTest {
            val shown = suggestion(proposed = 2050)
            gateway.state = NormSuggestionState.Proposal(shown)
            val acceptedNorm = accepted(aPlan().copy(kcalTarget = 2050))
            gateway.acceptResult = { _, _ -> DomainResult.Success(acceptedNorm) }
            val vm = viewModel()
            vm.effects.test {
                vm.onEvent(NormEvent.Accept)
                assertIs<NormEffect.Accepted>(awaitItem())
                // After the accept the domain says "not due"; after the undo the proposal is back.
                gateway.state = NormSuggestionState.NotDue(day(7))
                vm.onEvent(NormEvent.Undo(acceptedNorm))
                assertEquals(NormEffect.UndoDone, awaitItem())
            }
            gateway.state = NormSuggestionState.Proposal(shown)
            weights.seed(day(-1) to 80.0)
            advanceTimeBy(NORM_RECOMPUTE_DEBOUNCE_MILLIS + 1)
            runCurrent()

            assertEquals(1, gateway.undos)
            assertEquals(2050, assertIs<NormCardUi.Proposal>(vm.state.value.card).suggestion.proposedKcal)
        }

    @Test
    fun aRefusedUndoIsReportedAsStale() =
        runTest {
            gateway.undoResult = invalid(STALE_SUGGESTION)
            val vm = viewModel()

            vm.effects.test {
                vm.onEvent(NormEvent.Undo(accepted(aPlan())))
                assertEquals(NormEffect.Failed(NormFailure.UNDO_STALE), awaitItem())
            }
        }

    @Test
    fun theDayRolloverRecomputesSoTheProposalIsForToday() =
        runTest {
            gateway.state = NormSuggestionState.Proposal(suggestion(effectiveFrom = TODAY))
            val vm = viewModel()
            val before = gateway.currentCalls

            clock.millis += 24 * 3_600_000L
            gateway.state = NormSuggestionState.Proposal(suggestion(effectiveFrom = day(1)))
            advanceTimeBy(13 * 3_600_000L)
            runCurrent()

            assertTrue(gateway.currentCalls > before)
            assertEquals(day(1), assertIs<NormCardUi.Proposal>(vm.state.value.card).suggestion.effectiveFrom)
        }

    @Test
    fun aBurstOfChangesIsRecomputedOnceAfterTheyStop() =
        runTest {
            val vm = viewModel()
            runCurrent()
            val before = gateway.currentCalls

            repeat(5) {
                weights.seed(day(-it - 1) to 80.0)
                advanceTimeBy(NORM_RECOMPUTE_DEBOUNCE_MILLIS / 4)
            }
            assertEquals(before, gateway.currentCalls)

            advanceTimeBy(NORM_RECOMPUTE_DEBOUNCE_MILLIS)
            runCurrent()
            assertEquals(before + 1, gateway.currentCalls)
            assertTrue(vm.state.value.card is NormCardUi.Hidden)
        }

    @Test
    fun aPlanOrProfileChangeAlsoRecomputes() =
        runTest {
            viewModel()
            runCurrent()
            val before = gateway.currentCalls

            goals.plans.value = listOf(planOf(day(-3), 2100))
            advanceTimeBy(NORM_RECOMPUTE_DEBOUNCE_MILLIS + 1)
            runCurrent()
            val afterPlan = gateway.currentCalls
            goals.profile.value = aProfile(79.0)
            advanceTimeBy(NORM_RECOMPUTE_DEBOUNCE_MILLIS + 1)
            runCurrent()

            assertTrue(afterPlan > before)
            assertTrue(gateway.currentCalls > afterPlan)
        }

    @Test
    fun detailsOpenAndClose() =
        runTest {
            val vm = viewModel()
            vm.onEvent(NormEvent.OpenDetails)
            assertTrue(vm.state.value.detailsOpen)
            vm.onEvent(NormEvent.CloseDetails)
            assertFalse(vm.state.value.detailsOpen)
        }
}
