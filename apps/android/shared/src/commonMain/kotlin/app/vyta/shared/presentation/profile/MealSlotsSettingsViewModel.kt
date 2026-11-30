package app.vyta.shared.presentation.profile

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.vyta.shared.common.DomainError
import app.vyta.shared.common.DomainResult
import app.vyta.shared.common.codePointLength
import app.vyta.shared.diary.AddMealSlot
import app.vyta.shared.diary.MealSlot
import app.vyta.shared.diary.MealSlotRepository
import app.vyta.shared.diary.RenameMealSlot
import app.vyta.shared.diary.ReorderMealSlots
import app.vyta.shared.diary.SetMealSlotHidden
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** One row of the meal list. Hidden slots stay in the list (and keep their entries). */
data class MealSlotRow(
    val key: String,
    val name: String,
    val hidden: Boolean,
    val canMoveUp: Boolean,
    val canMoveDown: Boolean,
    /** The only visible slot cannot be hidden: the diary needs somewhere to log. */
    val canHide: Boolean,
)

enum class MealSlotProblem { NAME_INVALID, SYNC_PENDING, FAILED }

data class MealSlotsUiState(
    val rows: List<MealSlotRow> = emptyList(),
    val problem: MealSlotProblem? = null,
)

sealed interface MealSlotsEvent {
    data class Rename(
        val key: String,
        val name: String,
    ) : MealSlotsEvent

    data class MoveUp(
        val key: String,
    ) : MealSlotsEvent

    data class MoveDown(
        val key: String,
    ) : MealSlotsEvent

    data class SetHidden(
        val key: String,
        val hidden: Boolean,
    ) : MealSlotsEvent

    data class Add(
        val name: String,
    ) : MealSlotsEvent

    data object DismissProblem : MealSlotsEvent
}

/**
 * Settings of the meal list: rename (up to [MAX_NAME_LENGTH] characters), reorder, hide and add. Every change goes
 * through the meal-slot use cases, which write the local row and the outbox together, so edits sync like any other
 * entity (and wait for the first pull on a fresh install through the edit gate).
 */
@Suppress("LongParameterList") // one injected use case per action
class MealSlotsSettingsViewModel(
    slots: MealSlotRepository,
    private val rename: RenameMealSlot,
    private val reorder: ReorderMealSlots,
    private val setHidden: SetMealSlotHidden,
    private val add: AddMealSlot,
) : ViewModel() {
    private val problem = MutableStateFlow<MealSlotProblem?>(null)
    private var current: List<MealSlot> = emptyList()

    val state: StateFlow<MealSlotsUiState> =
        combine(slots.observeSlots(), problem) { all, problem ->
            current = all
            MealSlotsUiState(rowsOf(all), problem)
        }.stateIn(viewModelScope, SharingStarted.Eagerly, MealSlotsUiState())

    private fun rowsOf(all: List<MealSlot>): List<MealSlotRow> {
        val visible = all.count { !it.hidden }
        return all.mapIndexed { index, slot ->
            MealSlotRow(
                key = slot.key,
                name = slot.name,
                hidden = slot.hidden,
                canMoveUp = index > 0,
                canMoveDown = index < all.lastIndex,
                canHide = slot.hidden || visible > 1,
            )
        }
    }

    fun onEvent(event: MealSlotsEvent) {
        when (event) {
            is MealSlotsEvent.Rename -> named(event.name) { rename(event.key, event.name) }
            is MealSlotsEvent.Add -> named(event.name) { add(event.name, DEFAULT_NEW_MINUTE) }
            is MealSlotsEvent.MoveUp -> move(event.key, -1)
            is MealSlotsEvent.MoveDown -> move(event.key, 1)
            is MealSlotsEvent.SetHidden -> hide(event.key, event.hidden)
            MealSlotsEvent.DismissProblem -> problem.value = null
        }
    }

    private fun named(name: String, action: suspend () -> DomainResult<*>) {
        if (name.isBlank() || name.trim().codePointLength() > MAX_NAME_LENGTH) {
            problem.value = MealSlotProblem.NAME_INVALID
            return
        }
        run(action)
    }

    private fun hide(key: String, hidden: Boolean) {
        val row = state.value.rows.firstOrNull { it.key == key } ?: return
        if (hidden && !row.canHide) return
        run { setHidden(key, hidden) }
    }

    private fun move(key: String, by: Int) {
        val keys = current.map { it.key }
        val from = keys.indexOf(key)
        val to = from + by
        if (from < 0 || to !in keys.indices) return
        val reordered = keys.toMutableList().apply { add(to, removeAt(from)) }
        run { reorder(reordered) }
    }

    private fun run(action: suspend () -> DomainResult<*>) {
        problem.value = null
        viewModelScope.launch {
            val result = action()
            if (result is DomainResult.Failure) problem.update { problemOf(result.error) }
        }
    }

    private fun problemOf(error: DomainError): MealSlotProblem =
        when (error) {
            DomainError.SyncPending -> MealSlotProblem.SYNC_PENDING
            is DomainError.Invalid -> MealSlotProblem.NAME_INVALID
            is DomainError.NotFound -> MealSlotProblem.FAILED
        }

    companion object {
        const val MAX_NAME_LENGTH = 30
        private const val DEFAULT_NEW_MINUTE = 12 * 60
    }
}
