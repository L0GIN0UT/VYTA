package app.vyta.shared.presentation

import app.vyta.shared.goals.GoalType
import app.vyta.shared.goals.MacroSettings
import app.vyta.shared.goals.SavedPlan
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.LocalDate

fun aPlan() =
    SavedPlan(
        id = "plan-1",
        validFrom = LocalDate(2026, 3, 10),
        goalType = GoalType.MAINTAIN,
        rateKgPerWeek = 0.0,
        effectiveRateKgPerWeek = 0.0,
        macros = MacroSettings(),
        bmr = 1700.0,
        tdee = 2600.0,
        kcalTarget = 2600,
        proteinG = 144,
        fatG = 64,
        carbG = 400,
        belowFloorConfirmed = false,
        targetWeightKg = null,
        createdAt = 1L,
        updatedAt = 1L,
    )

/** ViewModels launch on `Dispatchers.Main`; tests run them eagerly on the test thread. */
@OptIn(ExperimentalCoroutinesApi::class)
fun installTestMain() = Dispatchers.setMain(UnconfinedTestDispatcher())

@OptIn(ExperimentalCoroutinesApi::class)
fun removeTestMain() = Dispatchers.resetMain()
