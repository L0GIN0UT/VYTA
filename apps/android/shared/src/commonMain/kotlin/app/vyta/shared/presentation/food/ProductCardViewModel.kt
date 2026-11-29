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
import app.vyta.shared.food.FoodUnit
import app.vyta.shared.food.Limits
import app.vyta.shared.food.LoadCardItem
import app.vyta.shared.food.Nutrients
import app.vyta.shared.food.ObserveDayBudget
import app.vyta.shared.food.ObserveFavoriteIds
import app.vyta.shared.food.ObserveLoggableSlots
import app.vyta.shared.food.PortionPreview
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
import kotlinx.coroutines.flow.flow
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

sealed interface ProductCardUiState {
    data object Loading : ProductCardUiState

    data object NotFound : ProductCardUiState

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
    val saving: Boolean = false,
    val error: ProductCardError? = null,
)

private data class Context(
    val favorites: Set<String>,
    val slots: List<MealSlot>,
    val budget: DayBudget,
)

@Suppress("LongParameterList") // constructor-injected collaborators
class ProductCardViewModel(
    private val args: ProductCardArgs,
    private val clock: AppClock,
    loadItem: LoadCardItem,
    observeFavoriteIds: ObserveFavoriteIds,
    observeSlots: ObserveLoggableSlots,
    observeBudget: ObserveDayBudget,
    settings: SettingsStore,
    private val addEntry: AddDiaryEntry,
    private val toggleFavorite: ToggleFavorite,
    private val messages: UserMessages,
) : ViewModel() {
    private val input = MutableStateFlow(CardInput())
    private val effectChannel = Channel<ProductCardEffect>(Channel.BUFFERED)
    private var item: CardItem? = null

    val effects: Flow<ProductCardEffect> = effectChannel.receiveAsFlow()

    private val loaded: Flow<CardItem?> =
        flow { emit((loadItem(args.itemId) as? DomainResult.Success)?.value) }

    val state: StateFlow<ProductCardUiState> =
        combine(
            loaded,
            combine(observeFavoriteIds(), observeSlots(), observeBudget(args.date), ::Context),
            combine(input, settings.settings.map { it.alwaysShowDetailedNutrients }, ::Pair),
        ) { loadedItem, context, (cardInput, showDetails) ->
            item = loadedItem
            loadedItem?.let { build(it, context, cardInput, showDetails) } ?: ProductCardUiState.NotFound
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), ProductCardUiState.Loading)

    fun onEvent(event: ProductCardEvent) {
        when (event) {
            is ProductCardEvent.Step -> step(event.direction)
            is ProductCardEvent.QuantityChanged -> changeQuantity(event.value)
            is ProductCardEvent.UnitSelected -> input.update { it.copy(unitId = event.unitId, quantity = null) }
            is ProductCardEvent.SlotSelected -> input.update { it.copy(slotKey = event.slotKey) }
            ProductCardEvent.ToggleDetails -> input.update { it.copy(detailsToggled = !it.detailsToggled) }
            ProductCardEvent.ToggleFavorite -> toggleFavoriteOfFood()
            ProductCardEvent.Save -> save()
        }
    }

    private fun ready(): ProductCardUiState.Ready? = state.value as? ProductCardUiState.Ready

    private fun step(direction: Int) {
        val ready = ready() ?: return
        val next = ready.quantity + direction * ready.quantityStep
        when {
            direction > 0 -> input.update { it.copy(quantity = next.coerceAtMost(ready.quantityMax)) }
            next >= ready.quantityMin -> input.update { it.copy(quantity = next) }
        }
    }

    private fun changeQuantity(value: Double) {
        val ready = ready() ?: return
        if (value.isFinite()) input.update { it.copy(quantity = value.coerceIn(0.0, ready.quantityMax)) }
    }

    private fun toggleFavoriteOfFood() {
        val ready = ready() ?: return
        if (ready.canFavorite) viewModelScope.launch { toggleFavorite(args.itemId) }
    }

    private fun save() {
        val ready = ready() ?: return
        val loadedItem = item ?: return
        if (ready.saving || ready.preview == null) return
        input.update { it.copy(saving = true, error = null) }
        val portion =
            ready.selectedUnitId?.let { Portion.OfUnit(it, ready.quantity) } ?: Portion.Grams(ready.quantity)
        val target =
            when (loadedItem) {
                is CardItem.OfFood -> EntryTarget.OfFood(loadedItem.id)
                is CardItem.OfRecipe -> EntryTarget.OfRecipe(loadedItem.id)
            }
        viewModelScope.launch {
            when (val result = addEntry(AddEntryRequest(args.date, ready.slotKey, target, portion))) {
                is DomainResult.Success -> {
                    messages.post(UserMessage.EntryLogged(result.value.id, ready.slotKey, ready.preview.kcalRounded))
                    effectChannel.send(ProductCardEffect.Logged)
                }

                is DomainResult.Failure -> {
                    input.update { it.copy(saving = false, error = result.error.toCardError()) }
                }
            }
        }
    }

    private fun build(
        loaded: CardItem,
        context: Context,
        cardInput: CardInput,
        showDetails: Boolean,
    ): ProductCardUiState.Ready {
        val units = (loaded as? CardItem.OfFood)?.units.orEmpty()
        val unit = units.firstOrNull { it.id == cardInput.unitId }
        val quantity = cardInput.quantity ?: if (unit == null) DEFAULT_GRAMS else DEFAULT_UNIT_QUANTITY
        val portion = unit?.let { Portion.OfUnit(it.id, quantity) } ?: Portion.Grams(quantity)
        val preview = PortionPreview.of(loaded.per100, portion, unit)
        val budget = context.budget
        return ProductCardUiState.Ready(
            name = loaded.name,
            brand = (loaded as? CardItem.OfFood)?.food?.brand,
            per100 = loaded.per100,
            isFavorite = loaded.id in context.favorites,
            canFavorite = loaded is CardItem.OfFood,
            units = units.map { UnitOption(it.id, it.name, it.grams) },
            selectedUnitId = unit?.id,
            quantity = quantity,
            quantityStep = if (unit == null) GRAMS_STEP else UNIT_STEP,
            quantityMin = if (unit == null) MIN_GRAMS else MIN_UNIT_QUANTITY,
            quantityMax = maxQuantity(unit),
            preview = preview,
            slots = context.slots.map { SlotOption(it.key, it.name) },
            slotKey = effectiveSlot(cardInput.slotKey ?: args.slotKey, context.slots),
            remainingAfterKcal = budget.planKcal?.let { plan -> preview?.remainingKcalAfter(plan, budget.eatenKcal) },
            detailsExpanded = showDetails != cardInput.detailsToggled,
            saving = cardInput.saving,
            error = cardInput.error,
        )
    }

    /** A hidden or removed slot is replaced by the one that fits the time of day: the row always has a choice. */
    private fun effectiveSlot(wanted: String, slots: List<MealSlot>): String {
        val keys = slots.map { it.key }
        val byTime = DefaultMealSlot.forMinuteOfDay(clock.minuteOfDay())
        return listOf(wanted, byTime).firstOrNull { it in keys } ?: keys.firstOrNull() ?: wanted
    }

    private fun maxQuantity(unit: FoodUnit?): Double =
        if (unit == null) Limits.MAX_ENTRY_GRAMS else floor(Limits.MAX_ENTRY_GRAMS / unit.grams * TENTHS) / TENTHS

    private fun DomainError.toCardError(): ProductCardError =
        when (this) {
            is DomainError.Invalid -> ProductCardError.INVALID_PORTION
            is DomainError.NotFound -> ProductCardError.ITEM_GONE
            DomainError.SyncPending -> ProductCardError.FAILED
        }

    private companion object {
        const val DEFAULT_GRAMS = 100.0
        const val DEFAULT_UNIT_QUANTITY = 1.0
        const val GRAMS_STEP = 10.0
        const val UNIT_STEP = 0.5
        const val MIN_GRAMS = 1.0
        const val MIN_UNIT_QUANTITY = 0.1
        const val TENTHS = 10.0
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
