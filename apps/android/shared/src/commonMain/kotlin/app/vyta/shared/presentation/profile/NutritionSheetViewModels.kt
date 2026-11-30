package app.vyta.shared.presentation.profile

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.vyta.shared.common.AppClock
import app.vyta.shared.common.DomainResult
import app.vyta.shared.common.today
import app.vyta.shared.goals.BodyProfile
import app.vyta.shared.goals.MacroSettings
import app.vyta.shared.goals.PlanCalculator
import app.vyta.shared.goals.PlanInput
import app.vyta.shared.goals.PlanResult
import app.vyta.shared.goals.ProfileRepository
import app.vyta.shared.goals.SavePlan
import app.vyta.shared.goals.SavedPlan
import app.vyta.shared.goals.UserProfile
import app.vyta.shared.settings.SettingsStore
import app.vyta.shared.settings.WaterGoal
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

/** What changing the protein setting does to the day's macros; the norm itself stays (spec 3.1). */
data class ProteinEffect(
    val proteinG: Int,
    val fatG: Int,
    val carbG: Int,
    val kcal: Int,
    val deltaProteinG: Int,
    val deltaCarbG: Int,
)

data class ProteinSheetUiState(
    val loading: Boolean = true,
    val missing: Boolean = false,
    /** Grams of protein per kg in tenths (18 = 1,8): integer steps keep the stepper free of float drift. */
    val tenths: Int = DEFAULT_TENTHS,
    val currentTenths: Int = DEFAULT_TENTHS,
    val weightKg: Double = 0.0,
    val weightRecordedOn: LocalDate? = null,
    val effect: ProteinEffect? = null,
    val saving: Boolean = false,
    val failed: Boolean = false,
) {
    val changed: Boolean get() = tenths != currentTenths
    val canDecrease: Boolean get() = tenths > MIN_TENTHS
    val canIncrease: Boolean get() = tenths < MAX_TENTHS
    val canSave: Boolean get() = !loading && !missing && changed && !saving && effect != null

    companion object {
        /** Mirrors [MacroSettings]: 1,2 to 2,4 g per kg, usually 1,8. */
        const val MIN_TENTHS = 12
        const val MAX_TENTHS = 24
        const val DEFAULT_TENTHS = 18
    }
}

sealed interface ProteinSheetEvent {
    data object Less : ProteinSheetEvent

    data object More : ProteinSheetEvent

    data object Save : ProteinSheetEvent
}

sealed interface SheetEffect {
    data object Close : SheetEffect
}

/** The protein sheet: the new setting is previewed with [PlanCalculator] and saved as a new plan through [SavePlan]. */
class ProteinSheetViewModel(
    private val profiles: ProfileRepository,
    private val savePlan: SavePlan,
    private val clock: AppClock,
) : ViewModel() {
    private val mutableState = MutableStateFlow(ProteinSheetUiState())
    val state: StateFlow<ProteinSheetUiState> = mutableState.asStateFlow()
    private val effectChannel = Channel<SheetEffect>(Channel.BUFFERED)
    val effects: Flow<SheetEffect> = effectChannel.receiveAsFlow()

    private var profile: UserProfile? = null
    private var plan: SavedPlan? = null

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
        val current = (storedPlan.macros.proteinGPerKg * TENTH).roundToInt()
        mutableState.update {
            it
                .copy(
                    loading = false,
                    tenths = current,
                    currentTenths = current,
                    weightKg = storedProfile.weightKg,
                    // The weight has no date of its own until progress logging (4.6): the date of the age is not the weigh-in day.
                    weightRecordedOn = null,
                ).withEffect()
        }
    }

    fun onEvent(event: ProteinSheetEvent) {
        val current = state.value
        when (event) {
            ProteinSheetEvent.Less -> if (current.canDecrease) mutableState.update { it.step(-1) }
            ProteinSheetEvent.More -> if (current.canIncrease) mutableState.update { it.step(1) }
            ProteinSheetEvent.Save -> save()
        }
    }

    private fun ProteinSheetUiState.step(by: Int) = copy(tenths = tenths + by, failed = false).withEffect()

    private fun ProteinSheetUiState.withEffect(): ProteinSheetUiState {
        val storedProfile = profile ?: return this
        val storedPlan = plan ?: return this
        return copy(effect = effectOf(storedProfile, storedPlan, tenths))
    }

    private fun effectOf(
        storedProfile: UserProfile,
        storedPlan: SavedPlan,
        tenths: Int,
    ): ProteinEffect? {
        val result =
            PlanCalculator.initialPlan(
                BodyProfile(
                    storedProfile.sex,
                    storedProfile.ageOn(clock.today()),
                    storedProfile.heightCm,
                    storedProfile.weightKg,
                ),
                storedProfile.activity,
                storedPlan.rateKgPerWeek,
                storedPlan.macros.copy(proteinGPerKg = tenths / TENTH),
                storedPlan.belowFloorConfirmed,
            )
        val preview = (result as? PlanResult.Success)?.plan ?: return null
        return ProteinEffect(
            proteinG = preview.proteinG,
            fatG = preview.fatG,
            carbG = preview.carbG,
            kcal = preview.kcalTarget,
            deltaProteinG = preview.proteinG - storedPlan.proteinG,
            deltaCarbG = preview.carbG - storedPlan.carbG,
        )
    }

    @Suppress("ReturnCount") // guard clauses
    private fun save() {
        val current = state.value
        val storedProfile = profile ?: return
        val storedPlan = plan ?: return
        if (!current.canSave) return
        val input =
            PlanInput(
                sex = storedProfile.sex,
                ageYears = storedProfile.ageOn(clock.today()),
                heightCm = storedProfile.heightCm,
                weightKg = storedProfile.weightKg,
                activity = storedProfile.activity,
                rateKgPerWeek = storedPlan.rateKgPerWeek,
                macros = storedPlan.macros.copy(proteinGPerKg = current.tenths / TENTH),
                allowBelowFloor = storedPlan.belowFloorConfirmed,
                targetWeightKg = storedPlan.targetWeightKg,
                acknowledgeAggressivePace = true,
            )
        mutableState.update { it.copy(saving = true, failed = false) }
        viewModelScope.launch {
            when (savePlan(input)) {
                is DomainResult.Success -> {
                    mutableState.update { it.copy(saving = false) }
                    effectChannel.trySend(SheetEffect.Close)
                }

                is DomainResult.Failure -> {
                    mutableState.update { it.copy(saving = false, failed = true) }
                }
            }
        }
    }

    private companion object {
        const val TENTH = 10.0
    }
}

data class WaterSheetUiState(
    /** The stored goal is still being read: the default shown meanwhile must not be stepped from or saved. */
    val loading: Boolean = true,
    val goalMl: Int = WaterGoal.DEFAULT_ML,
    val currentMl: Int = WaterGoal.DEFAULT_ML,
) {
    val changed: Boolean get() = !loading && goalMl != currentMl
    val canDecrease: Boolean get() = !loading && goalMl > WaterGoal.MIN_ML
    val canIncrease: Boolean get() = !loading && goalMl < WaterGoal.MAX_ML

    /** Whole 250 ml glasses in the goal: the diary's "+250 мл" button adds one. */
    val glasses: Int get() = goalMl / WaterGoal.STEP_ML
}

sealed interface WaterSheetEvent {
    data object Less : WaterSheetEvent

    data object More : WaterSheetEvent

    data object Save : WaterSheetEvent
}

/** The water goal sheet: one device-local setting, saved on the button. */
class WaterSheetViewModel(
    private val settings: SettingsStore,
) : ViewModel() {
    private val mutableState = MutableStateFlow(WaterSheetUiState())
    val state: StateFlow<WaterSheetUiState> = mutableState.asStateFlow()
    private val effectChannel = Channel<SheetEffect>(Channel.BUFFERED)
    val effects: Flow<SheetEffect> = effectChannel.receiveAsFlow()

    init {
        viewModelScope.launch {
            val stored = settings.settings.first().waterGoalMl
            mutableState.value = WaterSheetUiState(loading = false, goalMl = stored, currentMl = stored)
        }
    }

    fun onEvent(event: WaterSheetEvent) {
        if (state.value.loading) return
        when (event) {
            WaterSheetEvent.Less -> {
                mutableState.update {
                    it.copy(
                        goalMl = WaterGoal.clamp(it.goalMl - WaterGoal.STEP_ML),
                    )
                }
            }

            WaterSheetEvent.More -> {
                mutableState.update {
                    it.copy(
                        goalMl = WaterGoal.clamp(it.goalMl + WaterGoal.STEP_ML),
                    )
                }
            }

            WaterSheetEvent.Save -> {
                save()
            }
        }
    }

    private fun save() {
        val goal = state.value.goalMl
        if (!state.value.changed) return
        viewModelScope.launch {
            settings.setWaterGoalMl(goal)
            effectChannel.trySend(SheetEffect.Close)
        }
    }
}
