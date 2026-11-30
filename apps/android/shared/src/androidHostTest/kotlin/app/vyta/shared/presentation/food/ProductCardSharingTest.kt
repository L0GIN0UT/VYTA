@file:Suppress("MagicNumber")

package app.vyta.shared.presentation.food

import app.vyta.shared.catalog.CatalogFoodDto
import app.vyta.shared.catalog.SqlDelightCatalogRepository
import app.vyta.shared.catalog.store
import app.vyta.shared.diary.DbTest
import app.vyta.shared.diary.MealSlotKeys
import app.vyta.shared.diary.ObserveDay
import app.vyta.shared.diary.successOrFail
import app.vyta.shared.food.FoodStatus
import app.vyta.shared.food.LoadCardItem
import app.vyta.shared.food.ManualFoodInput
import app.vyta.shared.food.Nutrients
import app.vyta.shared.food.ObserveDayBudget
import app.vyta.shared.food.ObserveFavoriteIds
import app.vyta.shared.food.ObserveLoggableSlots
import app.vyta.shared.food.SetCatalogSharing
import app.vyta.shared.food.ToggleFavorite
import app.vyta.shared.goals.ObservePlanFor
import app.vyta.shared.presentation.UserMessage
import app.vyta.shared.presentation.UserMessages
import app.vyta.shared.settings.InMemorySettingsStore
import app.vyta.shared.sync.SyncLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** The sharing status and actions of an own food, the source line, and the confirmations (ADR-0013). */
@OptIn(ExperimentalCoroutinesApi::class)
class ProductCardSharingTest : DbTest() {
    private val messages =
        UserMessages(
            object : SyncLogger {
                override fun warn(message: String) = Unit
            },
        )

    @BeforeTest
    fun setMain() = Dispatchers.setMain(UnconfinedTestDispatcher())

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
                SetCatalogSharing(env.foods, env.guard),
                env.guard::ownerUserId,
            )
        backgroundScope.launch { vm.state.collect {} }
        runCurrent()
        return vm
    }

    private fun ProductCardViewModel.ready() = assertIs<ProductCardUiState.Ready>(state.value)

    @Test
    fun aNewOwnFoodIsPrivateAndOffersToShare() =
        runTest {
            val vm = viewModel(food("Борщ").id)
            assertEquals(SharingState(FoodStatus.PRIVATE, ShareAction.OFFER), vm.ready().sharing)
            assertEquals(CardSource.OWN, vm.ready().source)
        }

    @Test
    fun offeringAsksForConsentFirstAndThenQueuesTheRequest() =
        runTest {
            val mine = food("Борщ")
            val vm = viewModel(mine.id)

            vm.onEvent(ProductCardEvent.OfferToCatalog)
            assertEquals(SharingDialog.CONSENT_OFFER, vm.ready().sharingDialog)
            assertEquals(FoodStatus.PRIVATE, env.foods.get(mine.id)?.status) // nothing changed yet

            vm.onEvent(ProductCardEvent.DismissSharingDialog)
            assertNull(vm.ready().sharingDialog)
            assertEquals(FoodStatus.PRIVATE, env.foods.get(mine.id)?.status)

            val received = mutableListOf<UserMessage>()
            backgroundScope.launch { messages.messages.collect { received += it } }
            vm.onEvent(ProductCardEvent.OfferToCatalog)
            vm.onEvent(ProductCardEvent.ConfirmSharingDialog)
            runCurrent()
            assertEquals(listOf<UserMessage>(UserMessage.ShareRequestSaved), received)
            assertEquals(FoodStatus.PENDING, env.foods.get(mine.id)?.status)
            // The request has not been sent yet: the card says so.
            assertEquals(
                SharingState(FoodStatus.PENDING, ShareAction.WITHDRAW_REQUEST, queued = true),
                vm.ready().sharing,
            )
            assertNull(vm.ready().sharingDialog)
        }

    @Test
    fun withdrawingARequestOnReviewNeedsNoConfirmation() =
        runTest {
            val id =
                env
                    .saveFood(
                        ManualFoodInput(
                            name = "Борщ",
                            per100 = Nutrients(100.0, 5.0, 3.0, 15.0),
                            shareRequested = true,
                        ),
                    ).successOrFail()
                    .food.id
            val vm = viewModel(id)
            assertEquals(ShareAction.WITHDRAW_REQUEST, vm.ready().sharing?.action)

            vm.onEvent(ProductCardEvent.WithdrawFromCatalog)

            assertEquals(FoodStatus.PRIVATE, env.foods.get(id)?.status)
            assertEquals(false, env.foods.get(id)?.shareRequested)
        }

    @Test
    fun takingAnApprovedFoodBackAsksToConfirmAndHiddenOffersNoAction() =
        runTest {
            val id = food("Борщ").id
            env.foods.save(
                assertNotNull(env.foods.get(id)).copy(status = FoodStatus.APPROVED, shareRequested = true),
                emptyList(),
            )
            val vm = viewModel(id)
            assertEquals(ShareAction.REMOVE_FROM_CATALOG, vm.ready().sharing?.action)

            vm.onEvent(ProductCardEvent.WithdrawFromCatalog)
            assertEquals(SharingDialog.CONFIRM_REMOVE, vm.ready().sharingDialog)
            assertEquals(FoodStatus.APPROVED, env.foods.get(id)?.status)
            vm.onEvent(ProductCardEvent.ConfirmSharingDialog)
            assertEquals(FoodStatus.PRIVATE, env.foods.get(id)?.status)

            env.foods.save(
                assertNotNull(env.foods.get(id)).copy(status = FoodStatus.HIDDEN, shareRequested = true),
                emptyList(),
            )
            val hidden = viewModel(id).ready().sharing
            assertNull(hidden?.action)
            assertEquals(false, hidden?.canEdit)
            env.foods.save(env.foods.get(id)!!.copy(status = FoodStatus.REJECTED, shareRequested = true), emptyList())
            val rejected = viewModel(id).ready().sharing
            assertEquals(ShareAction.OFFER, rejected?.action) // offering again is allowed
            assertEquals(true, rejected?.canEdit)
        }

    @Test
    fun aCachedCatalogFoodShowsItsSourceAndHasNoSharing() =
        runTest {
            val catalog = SqlDelightCatalogRepository(env.database, env.clock, Dispatchers.Unconfined)
            val per100 = Nutrients(100.0, 5.0, 3.0, 15.0)
            catalog.store(CatalogFoodDto("off-1", null, "Йогурт", null, per100, "off", "approved", false, 1, 2), null)
            catalog.store(CatalogFoodDto("adm-1", null, "Хлеб", null, per100, "admin", "approved", false, 1, 2), null)

            catalog.store(
                CatalogFoodDto("ref-1", null, "Гречка отварная", null, per100, "reference", "approved", false, 1, 2),
                null,
            )

            catalog.store(
                CatalogFoodDto(
                    "med-1",
                    null,
                    "Творог 5 %",
                    null,
                    per100,
                    "reference",
                    "approved",
                    false,
                    1,
                    2,
                    medianCount = 77,
                ),
                null,
            )

            val off = viewModel("off-1").ready()
            assertEquals(CardSource.OPEN_FOOD_FACTS, off.source)
            assertNull(off.sharing)
            assertEquals(CardSource.VYTA_CATALOG, viewModel("adm-1").ready().source)
            val reference = viewModel("ref-1").ready()
            assertEquals(CardSource.REFERENCE, reference.source)
            assertNull(reference.sharing)
            val median = viewModel("med-1").ready()
            assertEquals(CardSource.OFF_MEDIAN, median.source)
            assertEquals(77, median.medianCount)
        }

    @Test
    fun aFoodOfAnotherOwnerIsNotOfferedForSharing() =
        runTest {
            env.guard.onLogin("user-1")
            val theirs = food("Чужой")
            env.foods.save(theirs.copy(createdBy = "user-2"), emptyList())

            val ready = viewModel(theirs.id).ready()

            assertNull(ready.sharing)
            assertEquals(CardSource.VYTA_CATALOG, ready.source)
        }
}
