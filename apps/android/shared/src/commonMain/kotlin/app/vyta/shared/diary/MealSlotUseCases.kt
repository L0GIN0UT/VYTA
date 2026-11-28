package app.vyta.shared.diary

import app.vyta.shared.common.DomainResult
import app.vyta.shared.common.invalid
import app.vyta.shared.common.notFound

private const val MINUTES_PER_DAY = 1440

class RenameMealSlot(
    private val slots: MealSlotRepository,
) {
    suspend operator fun invoke(key: String, name: String): DomainResult<Unit> =
        when {
            name.isBlank() -> invalid("name")
            slots.rename(key, name.trim()) -> DomainResult.Success(Unit)
            else -> notFound("meal_slot", key)
        }
}

class AddMealSlot(
    private val slots: MealSlotRepository,
) {
    /** [defaultMinute] is minutes since midnight, 0..1439. */
    suspend operator fun invoke(name: String, defaultMinute: Int): DomainResult<MealSlot> =
        when {
            name.isBlank() -> invalid("name")
            defaultMinute !in 0 until MINUTES_PER_DAY -> invalid("defaultMinute")
            else -> DomainResult.Success(slots.add(name.trim(), defaultMinute))
        }
}

class SetMealSlotHidden(
    private val slots: MealSlotRepository,
) {
    suspend operator fun invoke(key: String, hidden: Boolean): DomainResult<Unit> =
        if (slots.setHidden(key, hidden)) DomainResult.Success(Unit) else notFound("meal_slot", key)
}

class ReorderMealSlots(
    private val slots: MealSlotRepository,
) {
    /** [keys] must not contain duplicates; slots not listed keep their relative order after the listed ones. */
    suspend operator fun invoke(keys: List<String>): DomainResult<Unit> =
        if (keys.toSet().size != keys.size) {
            invalid("keys")
        } else {
            slots.reorder(keys)
            DomainResult.Success(Unit)
        }
}
