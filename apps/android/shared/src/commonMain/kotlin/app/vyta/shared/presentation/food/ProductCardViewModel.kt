package app.vyta.shared.presentation.food

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.vyta.shared.common.AppClock
import app.vyta.shared.common.DomainError
import app.vyta.shared.common.DomainResult
import app.vyta.shared.common.minuteOfDay
import app.vyta.shared.diary.AddDiaryEntry
import app.vyta.shared.diary.AddEntryRequest
import app.vyta.shared.diary.DefaultMealSlot
import app.vyta.shared.diary.EntryTarget
import app.vyta.shared.diary.MealSlot
import app.vyta.shared.diary.Portion
import app.vyta.shared.food.CardItem
import app.vyta.shared.food.DayBudget
import app.vyta.shared.food.Food
import app.vyta.shared.food.FoodOrigin
import app.vyta.shared.food.FoodSource
import app.vyta.shared.food.FoodStatus
import app.vyta.shared.food.FoodUnit
import app.vyta.shared.food.Limits
import app.vyta.shared.food.LoadCardItem
import app.vyta.shared.food.Nutrients
import app.vyta.shared.food.ObserveDayBudget
import app.vyta.shared.food.ObserveFavoriteIds
import app.vyta.shared.food.ObserveLoggableSlots
import app.vyta.shared.food.PortionPreview
import app.vyta.shared.food.SetCatalogSharing
import app.vyta.shared.food.ToggleFavorite
import app.vyta.shared.presentation.UserMessage
import app.vyta.shared.presentation.UserMessages
import app.vyta.shared.settings.SettingsStore
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import kotlin.math.floor

/** Route arguments: [itemId] is a food id or a recipe id; [slotKey] is the meal chosen on the way here. */
data class ProductCardArgs(
    val itemId: String,
    val date: LocalDate,
    val slotKey: String,
)

data class UnitOption(
    val id: String,
    val name: String,
    val grams: Double,
)

data class SlotOption(
    val key: String,
    val name: String,
)

enum class ProductCardError { INVALID_PORTION, ITEM_GONE, FAILED }

/** Where the data of a food comes from, shown on its card (the Open Food Facts licence requires the credit). */
enum class CardSource { OWN, VYTA_CATALOG, OPEN_FOOD_FACTS }

/**
 * What the author can do with the sharing of an own food; null when nothing (hidden by a moderator). A rejected
 * food offers [OFFER] again, as it is or after its content was fixed.
 */
enum class ShareAction {
    /** Private: "Предложить в общий каталог". */
    OFFER,

    /** On review: "Отозвать заявку". */
    WITHDRAW_REQUEST,

    /** In the shared catalog: "Убрать из общего каталога" (asks to confirm). */
    REMOVE_FROM_CATALOG,
}

/** The sharing status line and action of an own food (ADR-0013). */
data class SharingState(
    val status: FoodStatus,
    val action: ShareAction?,
    /** The request was saved but has not reached the server yet ("Отправим на проверку, когда появится сеть"). */
    val queued: Boolean = false,
    /** Content of an approved or rejected food can be edited again; hidden and private ones are edited elsewhere. */
    val canEdit: Boolean = false,
)

/** A confirmation the sharing needs before anything changes. */
enum class SharingDialog {
    /** Before offering: the name, brand, code and nutrition become visible to everyone after review. */
    CONSENT_OFFER,

    /** Before taking an approved food back: others stop finding it, their diaries stay as they are. */
    CONFIRM_REMOVE,
}

sealed interface ProductCardUiState {
    data object Loading : ProductCardUiState

    data object NotFound : ProductCardUiState

    /** A recipe whose values are impossible (usually a wrong cooked weight): it cannot be logged until fixed. */
    data object Unavailable : ProductCardUiState

    @Suppress("LongParameterList") // a flat immutable screen state
    data class Ready(
        val name: String,
        val brand: String?,
        val per100: Nutrients,
        val isFavorite: Boolean,
        val canFavorite: Boolean,
        val units: List<UnitOption>,
        /** Null means plain grams. */
        val selectedUnitId: String?,
        val quantity: Double,
        val quantityStep: Double,
        val quantityMin: Double,
        val quantityMax: Double,
        /** Null when the portion cannot be logged (zero, or above the limit). */
        val preview: PortionPreview?,
        val slots: List<SlotOption>,
        val slotKey: String,
        /** Kcal left of the day's plan after this portion (negative: over); null without a plan. */
        val remainingAfterKcal: Int?,
        val detailsExpanded: Boolean,
        val saving: Boolean,
        val error: ProductCardError?,
        val source: CardSource? = null,
        /** Null for foods that are not the user's own, and for recipes. */
        val sharing: SharingState? = null,
        val sharingDialog: SharingDialog? = null,
    ) : ProductCardUiState {
        val canIncrement: Boolean get() = quantity < quantityMax
        val canDecrement: Boolean get() = quantity - quantityStep >= quantityMin
        val selectedUnit: UnitOption? get() = units.firstOrNull { it.id == selectedUnitId }
    }
}

sealed interface ProductCardEvent {
    /** Moves the amount by one step: +1 or -1. */
    data class Step(
        val direction: Int,
    ) : ProductCardEvent

    data class QuantityChanged(
        val value: Double,
    ) : ProductCardEvent

    /** Null selects grams. */
    data class UnitSelected(
        val unitId: String?,
    ) : ProductCardEvent

    data class SlotSelected(
        val slotKey: String,
    ) : ProductCardEvent

    data object ToggleFavorite : ProductCardEvent

    data object ToggleDetails : ProductCardEvent

    /** The "offer to the shared catalog" button: asks for consent first. */
    data object OfferToCatalog : ProductCardEvent

    /** "Withdraw the request" / "remove from the shared catalog": the second one asks to confirm first. */
    data object WithdrawFromCatalog : ProductCardEvent

    data object ConfirmSharingDialog : ProductCardEvent

    data object DismissSharingDialog : ProductCardEvent

    /** The screen came back (after editing the food): reads the food again. */
    data object Refresh : ProductCardEvent

    data object Save : ProductCardEvent
}

sealed interface ProductCardEffect {
    /** The entry is stored; the screen confirms with a haptic and returns to the diary. */
    data object Logged : ProductCardEffect
}

private data class CardInput(
    val quantity: Double? = null,
    val unitId: String? = null,
    val slotKey: String? = null,
    val detailsToggled: Boolean = false,
    val sharingDialog: SharingDialog? = null,
    val saving: Boolean = false,
    val error: ProductCardError? = null,
)

private data class Context(
    val favorites: Set<String>,
    val slots: List<MealSlot>,
    val budget: DayBudget,
    val unsent: Boolean,
)

private sealed interface Loaded {
    data object Loading : Loaded

    data object Missing : Loaded

    data object Impossible : Loaded

    data class Found(
        val item: CardItem,
    ) : Loaded
}

/** The amount rules of a card; pure, and read from the latest input so a fast second tap never sees stale state. */
private class Amounts(
    item: CardItem,
    unitId: String?,
) {
    val unit: FoodUnit? = (item as? CardItem.OfFood)?.units?.firstOrNull { it.id == unitId }
    val default = if (unit == null) DEFAULT_GRAMS else DEFAULT_UNIT_QUANTITY
    val step = if (unit == null) GRAMS_STEP else UNIT_STEP
    val min = if (unit == null) MIN_GRAMS else MIN_UNIT_QUANTITY
    val max = if (unit == null) Limits.MAX_ENTRY_GRAMS else floor(Limits.MAX_ENTRY_GRAMS / unit.grams * TENTHS) / TENTHS

    private companion object {
        const val DEFAULT_GRAMS = 100.0
        const val DEFAULT_UNIT_QUANTITY = 1.0
        const val GRAMS_STEP = 10.0
        const val UNIT_STEP = 0.5
        const val MIN_GRAMS = 1.0
        const val MIN_UNIT_QUANTITY = 0.1
        const val TENTHS = 10.0
    }
}

@Suppress("LongParameterList", "TooManyFunctions") // constructor-injected collaborators; one handler per action
class ProductCardViewModel(
    private val args: ProductCardArgs,
    private val clock: AppClock,
    private val loadItem: LoadCardItem,
    observeFavoriteIds: ObserveFavoriteIds,
    observeUnsent: (String) -> Flow<Boolean>,
    private val observeSlots: ObserveLoggableSlots,
    observeBudget: ObserveDayBudget,
    settings: SettingsStore,
    private val addEntry: AddDiaryEntry,
    private val toggleFavorite: ToggleFavorite,
    private val messages: UserMessages,
    /** Null hides the sharing actions. */
    private val setSharing: SetCatalogSharing? = null,
    /** The signed-in owner of the local data: a food is "own" only when it belongs to them. */
    private val ownerOf: suspend () -> String? = { null },
) : ViewModel() {
    private var owner: String? = null
    private val input = MutableStateFlow(CardInput())
    private val loaded = MutableStateFlow<Loaded>(Loaded.Loading)
    private val effectChannel = Channel<ProductCardEffect>(Channel.BUFFERED)

    val effects: Flow<ProductCardEffect> = effectChannel.receiveAsFlow()

    init {
        reload()
    }

    private var loadVersion = 0

    private fun reload() {
        viewModelScope.launch { load() }
    }

    /** Reads the item; of two reads in flight only the one started last is shown. A failure is shown, not hidden. */
    private suspend fun load() {
        val version = ++loadVersion
        owner = ownerOf()
        val next =
            when (val result = loadItem(args.itemId)) {
                is DomainResult.Success -> Loaded.Found(result.value)
                is DomainResult.Failure -> missingOrImpossible(result.error)
            }
        if (version == loadVersion) loaded.value = next
    }

    val state: StateFlow<ProductCardUiState> =
        combine(
            loaded,
            combine(
                observeFavoriteIds(),
                observeSlots(),
                observeBudget(args.date),
                observeUnsent(args.itemId),
                ::Context,
            ),
            combine(input, settings.settings.map { it.alwaysShowDetailedNutrients }, ::Pair),
        ) { loadedItem, context, (cardInput, showDetails) ->
            when (loadedItem) {
                Loaded.Loading -> ProductCardUiState.Loading
                Loaded.Missing -> ProductCardUiState.NotFound
                Loaded.Impossible -> ProductCardUiState.Unavailable
                is Loaded.Found -> build(loadedItem.item, context, cardInput, showDetails)
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), ProductCardUiState.Loading)

    fun onEvent(event: ProductCardEvent) {
        when (event) {
            is ProductCardEvent.Step -> changeAmount { amounts, current -> stepped(amounts, current, event.direction) }

            is ProductCardEvent.QuantityChanged -> changeAmount { amounts, _ -> typed(amounts, event.value) }

            is ProductCardEvent.UnitSelected -> input.update { it.copy(unitId = event.unitId, quantity = null) }

            is ProductCardEvent.SlotSelected -> input.update { it.copy(slotKey = event.slotKey) }

            ProductCardEvent.ToggleDetails -> input.update { it.copy(detailsToggled = !it.detailsToggled) }

            ProductCardEvent.ToggleFavorite -> toggleFavoriteOfFood()

            ProductCardEvent.Save -> save()

            ProductCardEvent.OfferToCatalog -> input.update { it.copy(sharingDialog = SharingDialog.CONSENT_OFFER) }

            ProductCardEvent.WithdrawFromCatalog -> withdrawRequested()

            ProductCardEvent.ConfirmSharingDialog -> confirmSharing()

            ProductCardEvent.DismissSharingDialog -> input.update { it.copy(sharingDialog = null) }

            // The first read is already under way; only a card that has been shown reads again.
            ProductCardEvent.Refresh -> if (loaded.value != Loaded.Loading) reload()
        }
    }

    private fun ownFood(): Food? = (foundItem() as? CardItem.OfFood)?.food?.takeIf { it.isOwnedBy(owner) }

    /** Taking back an approved food asks first; withdrawing a request on review does not. */
    private fun withdrawRequested() {
        val food = ownFood() ?: return
        if (food.status == FoodStatus.APPROVED) {
            input.update { it.copy(sharingDialog = SharingDialog.CONFIRM_REMOVE) }
        } else {
            applySharing(offer = false)
        }
    }

    private fun confirmSharing() {
        val dialog = input.getAndUpdate { it.copy(sharingDialog = null) }.sharingDialog ?: return
        applySharing(offer = dialog == SharingDialog.CONSENT_OFFER)
    }

    private fun applySharing(offer: Boolean) {
        val food = ownFood() ?: return
        val use = setSharing ?: return
        viewModelScope.launch {
            when (use(food.id, offer)) {
                is DomainResult.Success -> {
                    // The card shows the status the save derived, not the one it was opened with.
                    load()
                    if (offer) messages.post(UserMessage.ShareRequestSaved)
                }

                is DomainResult.Failure -> {
                    input.update { it.copy(error = ProductCardError.ITEM_GONE) }
                }
            }
        }
    }

    private fun foundItem(): CardItem? = (loaded.value as? Loaded.Found)?.item

    /** Applies [change] to the latest input atomically: two quick taps are two steps, not one stale step twice. */
    private fun changeAmount(change: (Amounts, Double) -> Double?) {
        val item = foundItem() ?: return
        input.update { current ->
            val amounts = Amounts(item, current.unitId)
            val next = change(amounts, current.quantity ?: amounts.default)
            if (next == null) current else current.copy(quantity = next)
        }
    }

    private fun stepped(
        amounts: Amounts,
        current: Double,
        direction: Int,
    ): Double? {
        val next = current + direction * amounts.step
        return when {
            direction > 0 -> next.coerceAtMost(amounts.max)
            next >= amounts.min -> next
            else -> null
        }
    }

    private fun typed(amounts: Amounts, value: Double): Double? =
        value.takeIf { it.isFinite() }?.coerceIn(0.0, amounts.max)

    private fun toggleFavoriteOfFood() {
        val item = foundItem() as? CardItem.OfFood ?: return
        viewModelScope.launch { toggleFavorite(item.id) }
    }

    private fun save() {
        val item = foundItem() ?: return
        // Claimed on the latest input, not on the rendered state: a second tap before the first one is rendered
        // finds `saving` already set.
        val claimed = input.getAndUpdate { if (it.saving) it else it.copy(saving = true, error = null) }
        if (claimed.saving) return
        viewModelScope.launch {
            val amounts = Amounts(item, claimed.unitId)
            val quantity = claimed.quantity ?: amounts.default
            val portion = amounts.unit?.let { Portion.OfUnit(it.id, quantity) } ?: Portion.Grams(quantity)
            val preview = PortionPreview.of(item.per100, portion, amounts.unit)
            if (preview == null) {
                input.update { it.copy(saving = false) }
            } else {
                log(item, claimed, portion, preview)
            }
        }
    }

    private suspend fun log(
        item: CardItem,
        claimed: CardInput,
        portion: Portion,
        preview: PortionPreview,
    ) {
        val slotKey = effectiveSlot(claimed.slotKey ?: args.slotKey, observeSlots().first())
        val target =
            when (item) {
                is CardItem.OfFood -> EntryTarget.OfFood(item.id)
                is CardItem.OfRecipe -> EntryTarget.OfRecipe(item.id)
            }
        when (val result = addEntry(AddEntryRequest(args.date, slotKey, target, portion))) {
            is DomainResult.Success -> {
                messages.post(UserMessage.EntryLogged(result.value.id, slotKey, preview.kcalRounded))
                effectChannel.send(ProductCardEffect.Logged)
            }

            is DomainResult.Failure -> {
                input.update { it.copy(saving = false, error = result.error.toCardError()) }
            }
        }
    }

    private fun build(
        item: CardItem,
        context: Context,
        cardInput: CardInput,
        showDetails: Boolean,
    ): ProductCardUiState.Ready {
        val amounts = Amounts(item, cardInput.unitId)
        val units = (item as? CardItem.OfFood)?.units.orEmpty()
        val quantity = cardInput.quantity ?: amounts.default
        val portion = amounts.unit?.let { Portion.OfUnit(it.id, quantity) } ?: Portion.Grams(quantity)
        val preview = PortionPreview.of(item.per100, portion, amounts.unit)
        val budget = context.budget
        return ProductCardUiState.Ready(
            name = item.name,
            brand = (item as? CardItem.OfFood)?.food?.brand,
            per100 = item.per100,
            isFavorite = item.id in context.favorites,
            canFavorite = item is CardItem.OfFood,
            units = units.map { UnitOption(it.id, it.name, it.grams) },
            selectedUnitId = amounts.unit?.id,
            quantity = quantity,
            quantityStep = amounts.step,
            quantityMin = amounts.min,
            quantityMax = amounts.max,
            preview = preview,
            slots = context.slots.map { SlotOption(it.key, it.name) },
            slotKey = effectiveSlot(cardInput.slotKey ?: args.slotKey, context.slots),
            remainingAfterKcal = budget.planKcal?.let { plan -> preview?.remainingKcalAfter(plan, budget.eatenKcal) },
            // XOR: the setting is the default and a tap flips it, without writing anything while combining.
            detailsExpanded = showDetails != cardInput.detailsToggled,
            saving = cardInput.saving,
            error = cardInput.error,
            source = (item as? CardItem.OfFood)?.food?.cardSource(owner),
            sharing = sharingOf(item, context.unsent),
            sharingDialog = cardInput.sharingDialog,
        )
    }

    private fun sharingOf(item: CardItem, unsent: Boolean): SharingState? {
        val food = (item as? CardItem.OfFood)?.food?.takeIf { it.isOwnedBy(owner) && setSharing != null } ?: return null
        val action =
            when (food.status) {
                FoodStatus.PRIVATE -> ShareAction.OFFER
                FoodStatus.PENDING -> ShareAction.WITHDRAW_REQUEST
                FoodStatus.APPROVED -> ShareAction.REMOVE_FROM_CATALOG
                FoodStatus.REJECTED -> ShareAction.OFFER
                FoodStatus.HIDDEN -> null
            }
        val canEdit = food.status == FoodStatus.APPROVED || food.status == FoodStatus.REJECTED
        return SharingState(
            status = food.status,
            action = action,
            queued = unsent && food.status == FoodStatus.PENDING,
            canEdit = canEdit,
        )
    }

    /** A hidden or removed slot is replaced by the one that fits the time of day: the row always has a choice. */
    private fun effectiveSlot(wanted: String, slots: List<MealSlot>): String {
        val keys = slots.map { it.key }
        val byTime = DefaultMealSlot.forMinuteOfDay(clock.minuteOfDay())
        return listOf(wanted, byTime).firstOrNull { it in keys } ?: keys.firstOrNull() ?: wanted
    }

    private fun missingOrImpossible(error: DomainError): Loaded =
        if (error is DomainError.Invalid) Loaded.Impossible else Loaded.Missing

    private fun DomainError.toCardError(): ProductCardError =
        when (this) {
            is DomainError.Invalid -> ProductCardError.INVALID_PORTION
            is DomainError.NotFound -> ProductCardError.ITEM_GONE
            DomainError.SyncPending -> ProductCardError.FAILED
        }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}

private fun Food.cardSource(owner: String?): CardSource =
    when {
        isOwnedBy(owner) -> CardSource.OWN
        source == FoodSource.OFF -> CardSource.OPEN_FOOD_FACTS
        else -> CardSource.VYTA_CATALOG
    }
