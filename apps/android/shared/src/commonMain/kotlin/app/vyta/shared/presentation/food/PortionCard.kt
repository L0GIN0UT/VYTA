package app.vyta.shared.presentation.food

import app.vyta.shared.common.AppClock
import app.vyta.shared.common.DomainError
import app.vyta.shared.common.minuteOfDay
import app.vyta.shared.common.today
import app.vyta.shared.diary.DefaultMealSlot
import app.vyta.shared.diary.MealSlot
import app.vyta.shared.diary.Portion
import app.vyta.shared.food.CardItem
import app.vyta.shared.food.DayBudget
import app.vyta.shared.food.FoodUnit
import app.vyta.shared.food.Limits
import app.vyta.shared.food.PortionPreview
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlin.math.floor

/*
 * The portion logic shared by every screen that logs a food with an amount: the product card and the scanner's
 * "found" sheet. It is pure (no coroutines, no state of its own), so both screens keep the amount in their own
 * state and apply the same rules.
 */

/** What the user chose so far for one item; null means "the default". */
internal data class PortionInput(
    val quantity: Double? = null,
    val unitId: String? = null,
    val slotKey: String? = null,
)

/** The amount rules of an item in the chosen unit. */
internal class Amounts(
    item: CardItem,
    unitId: String?,
) {
    val unit: FoodUnit? = (item as? CardItem.OfFood)?.units?.firstOrNull { it.id == unitId }
    val default = if (unit == null) DEFAULT_GRAMS else DEFAULT_UNIT_QUANTITY
    val step = if (unit == null) GRAMS_STEP else UNIT_STEP
    val min = if (unit == null) MIN_GRAMS else MIN_UNIT_QUANTITY
    val max = if (unit == null) Limits.MAX_ENTRY_GRAMS else floor(Limits.MAX_ENTRY_GRAMS / unit.grams * TENTHS) / TENTHS

    /** One step up or down from [current]; null when a step down would go below the minimum. */
    fun stepped(current: Double, direction: Int): Double? {
        val next = current + direction * step
        return when {
            direction > 0 -> next.coerceAtMost(max)
            next >= min -> next
            else -> null
        }
    }

    fun typed(value: Double): Double? = value.takeIf { it.isFinite() }?.coerceIn(0.0, max)

    fun portion(quantity: Double): Portion = unit?.let { Portion.OfUnit(it.id, quantity) } ?: Portion.Grams(quantity)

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

/** Applies a step to the latest input: two quick taps are two steps, not one stale step twice. */
internal fun PortionInput.stepped(item: CardItem, direction: Int): PortionInput {
    val amounts = Amounts(item, unitId)
    val next = amounts.stepped(quantity ?: amounts.default, direction)
    return if (next == null) this else copy(quantity = next)
}

internal fun PortionInput.typed(item: CardItem, value: Double): PortionInput {
    val next = Amounts(item, unitId).typed(value)
    return if (next == null) this else copy(quantity = next)
}

/** Changing the unit forgets the typed amount: 150 g and 150 pieces are not the same wish. */
internal fun PortionInput.withUnit(unitId: String?): PortionInput = copy(unitId = unitId, quantity = null)

/** The portion and its nutrition; the nutrition is null when the amount cannot be logged (zero, above the limit). */
internal fun PortionInput.preview(item: CardItem): Pair<Portion, PortionPreview?> {
    val amounts = Amounts(item, unitId)
    val portion = amounts.portion(quantity ?: amounts.default)
    return portion to PortionPreview.of(item.per100, portion, amounts.unit)
}

/** What the screens observe besides the item itself. */
internal data class PortionContext(
    val favorites: Set<String>,
    val slots: List<MealSlot>,
    val budget: DayBudget,
)

/** The state of the amount, meal and result of an item; the card adds what only it shows (source, sharing). */
@Suppress("LongParameterList") // one flat description of a portion
internal fun buildPortionCard(
    item: CardItem,
    input: PortionInput,
    context: PortionContext,
    wantedSlot: String?,
    clock: AppClock,
    date: LocalDate,
    detailsExpanded: Boolean,
    saving: Boolean,
    error: ProductCardError?,
): ProductCardUiState.Ready {
    val amounts = Amounts(item, input.unitId)
    val units = (item as? CardItem.OfFood)?.units.orEmpty()
    val quantity = input.quantity ?: amounts.default
    val preview = PortionPreview.of(item.per100, amounts.portion(quantity), amounts.unit)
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
        slotKey = effectiveSlot(input.slotKey ?: wantedSlot, context.slots, clock),
        remainingAfterKcal = budget.planKcal?.let { plan -> preview?.remainingKcalAfter(plan, budget.eatenKcal) },
        detailsExpanded = detailsExpanded,
        saving = saving,
        error = error,
        loggingDay = loggingDay(date, clock.today()),
        gtin = (item as? CardItem.OfFood)?.food?.gtin,
    )
}

private fun loggingDay(date: LocalDate, today: LocalDate): LoggingDay? =
    today.daysUntil(date).takeIf { it != 0 }?.let { LoggingDay(date, it) }

/**
 * The meal a portion is logged into: the wanted one, or the one that fits the time of day when none was chosen or
 * it is hidden or removed, so the row always has a choice.
 */
internal fun effectiveSlot(
    wanted: String?,
    slots: List<MealSlot>,
    clock: AppClock,
): String {
    val keys = slots.map { it.key }
    val byTime = DefaultMealSlot.forMinuteOfDay(clock.minuteOfDay())
    return listOfNotNull(wanted, byTime).firstOrNull { it in keys } ?: keys.firstOrNull() ?: wanted ?: byTime
}

internal fun DomainError.toCardError(): ProductCardError =
    when (this) {
        is DomainError.Invalid -> ProductCardError.INVALID_PORTION
        is DomainError.NotFound -> ProductCardError.ITEM_GONE
        DomainError.SyncPending -> ProductCardError.FAILED
    }
