package app.vyta.shared.diary

import app.vyta.shared.common.DomainResult
import app.vyta.shared.common.invalid
import app.vyta.shared.common.isValidName
import app.vyta.shared.common.notFound
import app.vyta.shared.food.Limits

private const val MINUTES_PER_DAY = 1440

private fun invalidName(name: String): Boolean = !isValidName(name, Limits.MAX_MEAL_SLOT_NAME_LENGTH)

/** All four use cases first ask the [MealSlotEditGate]; see its documentation. */
class RenameMealSlot(
    private val slots: MealSlotRepository,
    private val gate: MealSlotEditGate,
) {
    suspend operator fun invoke(key: String, name: String): DomainResult<Unit> {
        gate.check()?.let { return it }
        return when {
            invalidName(name) -> invalid("name")
            slots.rename(key, name.trim()) -> DomainResult.Success(Unit)
            else -> notFound("meal_slot", key)
        }
    }
}

class AddMealSlot(
    private val slots: MealSlotRepository,
    private val gate: MealSlotEditGate,
) {
    /** [defaultMinute] is minutes since midnight, 0..1439. */
    suspend operator fun invoke(name: String, defaultMinute: Int): DomainResult<MealSlot> {
        gate.check()?.let { return it }
        return when {
            invalidName(name) -> invalid("name")
            defaultMinute !in 0 until MINUTES_PER_DAY -> invalid("defaultMinute")
            else -> DomainResult.Success(slots.add(name.trim(), defaultMinute))
        }
    }
}

class SetMealSlotHidden(
    private val slots: MealSlotRepository,
    private val gate: MealSlotEditGate,
) {
    suspend operator fun invoke(key: String, hidden: Boolean): DomainResult<Unit> {
        gate.check()?.let { return it }
        return if (slots.setHidden(key, hidden)) DomainResult.Success(Unit) else notFound("meal_slot", key)
    }
}

class ReorderMealSlots(
    private val slots: MealSlotRepository,
    private val gate: MealSlotEditGate,
) {
    /** [keys] must not contain duplicates; slots not listed keep their relative order after the listed ones. */
    suspend operator fun invoke(keys: List<String>): DomainResult<Unit> {
        gate.check()?.let { return it }
        return if (keys.toSet().size != keys.size) {
            invalid("keys")
        } else {
            slots.reorder(keys)
            DomainResult.Success(Unit)
        }
    }
}
