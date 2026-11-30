package app.vyta.shared.presentation.goal

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.vyta.shared.common.AppClock
import app.vyta.shared.common.DomainResult
import app.vyta.shared.common.today
import app.vyta.shared.goals.ActivityLevel
import app.vyta.shared.goals.BodyProfile
import app.vyta.shared.goals.PlanCalculator
import app.vyta.shared.goals.PlanInput
import app.vyta.shared.goals.PlanResult
import app.vyta.shared.goals.ProfileRepository
import app.vyta.shared.goals.SavePlan
import app.vyta.shared.goals.SavedPlan
import app.vyta.shared.goals.Sex
import app.vyta.shared.goals.UserProfile
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import kotlin.math.roundToInt

data class EditAboutUiState(
    val loading: Boolean = true,
    val missing: Boolean = false,
    val sex: Sex = Sex.MALE,
    val ageYears: Int = MIN_AGE,
    val heightCm: Int = DEFAULT_HEIGHT,
    val activity: ActivityLevel = ActivityLevel.LIGHT,
    /** Read only: the weight lives in Progress; this is the stored one and the day it was recorded. */
    val weightKg: Double = 0.0,
    val weightRecordedOn: LocalDate? = null,
    val normBefore: Int? = null,
    val normAfter: Int? = null,
    val changed: Boolean = false,
    val saving: Boolean = false,
    val failed: Boolean = false,
) {
    companion object {
        const val MIN_AGE = 18
        const val MAX_AGE = 100
        const val DEFAULT_HEIGHT = 170
    }
}

sealed interface EditAboutEvent {
    data class SexSelected(
        val sex: Sex,
    ) : EditAboutEvent

    data class AgeChanged(
        val years: Int,
    ) : EditAboutEvent

    data class HeightChanged(
        val cm: Int,
    ) : EditAboutEvent

    data class ActivitySelected(
        val level: ActivityLevel,
    ) : EditAboutEvent

    data object Save : EditAboutEvent
}

sealed interface EditAboutEffect {
    data object Close : EditAboutEffect
}

/**
 * "Данные о себе": sex, age, height and activity of the stored profile. The norm that would result is calculated
 * with [PlanCalculator] and shown as "было → станет" before saving; the goal, pace, target and macros of the plan
 * in force are kept, only the body data change (past days keep the plan they were logged under).
 */
class EditAboutViewModel(
    private val profiles: ProfileRepository,
    private val savePlan: SavePlan,
    private val clock: AppClock,
) : ViewModel() {
    private val mutableState = MutableStateFlow(EditAboutUiState())
    val state: StateFlow<EditAboutUiState> = mutableState.asStateFlow()
    private val effectChannel = Channel<EditAboutEffect>(Channel.BUFFERED)
    val effects: Flow<EditAboutEffect> = effectChannel.receiveAsFlow()

    private var profile: UserProfile? = null
    private var plan: SavedPlan? = null
    private var original: EditAboutUiState? = null

    init {
        viewModelScope.launch { load() }
    }

    private suspend fun load() {
        val storedProfile = profiles.observeProfile().first()
        val storedPlan = profiles.plans().lastOrNull()
        if (storedProfile == null || storedPlan == null) {
            mutableState.update { it.copy(loading = false, missing = true) }
            return
        }
        profile = storedProfile
        plan = storedPlan
        val first =
            EditAboutUiState(
                loading = false,
                sex = storedProfile.sex,
                ageYears =
                    storedProfile
                        .ageOn(
                            clock.today(),
                        ).coerceIn(EditAboutUiState.MIN_AGE, EditAboutUiState.MAX_AGE),
                heightCm = storedProfile.heightCm.roundToInt(),
                activity = storedProfile.activity,
                weightKg = storedProfile.weightKg,
                // The weight has no date of its own until progress logging (4.6): the date of the age is not the weigh-in day.
                weightRecordedOn = null,
            )
        original = first
        mutableState.value = first.withNorms()
    }

    fun onEvent(event: EditAboutEvent) {
        if (state.value.loading || state.value.missing) return
        when (event) {
            is EditAboutEvent.SexSelected -> change { copy(sex = event.sex) }
            is EditAboutEvent.AgeChanged -> change { copy(ageYears = event.years.coerceIn(MIN, MAX)) }
            is EditAboutEvent.HeightChanged -> change { copy(heightCm = event.cm.coerceIn(MIN_H, MAX_H)) }
            is EditAboutEvent.ActivitySelected -> change { copy(activity = event.level) }
            EditAboutEvent.Save -> save()
        }
    }

    private fun change(edit: EditAboutUiState.() -> EditAboutUiState) {
        mutableState.update { it.edit().copy(failed = false).withNorms() }
    }

    private fun EditAboutUiState.withNorms(): EditAboutUiState {
        val first = original ?: return this
        val storedPlan = plan ?: return this
        return copy(
            normBefore = normOf(first, storedPlan),
            normAfter = normOf(this, storedPlan),
            changed =
                sex != first.sex || ageYears != first.ageYears || heightCm != first.heightCm ||
                    activity != first.activity,
        )
    }

    /** The norm these body data give with the pace and macros of the plan in force. */
    private fun normOf(body: EditAboutUiState, storedPlan: SavedPlan): Int? {
        val result =
            PlanCalculator.initialPlan(
                BodyProfile(body.sex, body.ageYears, body.heightCm.toDouble(), body.weightKg),
                body.activity,
                storedPlan.rateKgPerWeek,
                storedPlan.macros,
                storedPlan.belowFloorConfirmed,
            )
        return (result as? PlanResult.Success)?.plan?.kcalTarget
    }

    private fun save() {
        val current = state.value
        val storedPlan = plan ?: return
        if (!current.changed || current.saving) return
        val input =
            PlanInput(
                sex = current.sex,
                ageYears = current.ageYears,
                heightCm = current.heightCm.toDouble(),
                weightKg = current.weightKg,
                activity = current.activity,
                rateKgPerWeek = storedPlan.rateKgPerWeek,
                macros = storedPlan.macros,
                allowBelowFloor = storedPlan.belowFloorConfirmed,
                targetWeightKg = storedPlan.targetWeightKg,
                acknowledgeAggressivePace = true,
            )
        mutableState.update { it.copy(saving = true, failed = false) }
        viewModelScope.launch {
            when (savePlan(input)) {
                is DomainResult.Success -> {
                    mutableState.update { it.copy(saving = false) }
                    effectChannel.trySend(EditAboutEffect.Close)
                }

                is DomainResult.Failure -> {
                    mutableState.update { it.copy(saving = false, failed = true) }
                }
            }
        }
    }

    private companion object {
        const val MIN = EditAboutUiState.MIN_AGE
        const val MAX = EditAboutUiState.MAX_AGE
        const val MIN_H = 120
        const val MAX_H = 230
    }
}
