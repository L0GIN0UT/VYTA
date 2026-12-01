package app.vyta.shared.reminders

import app.vyta.shared.common.today
import app.vyta.shared.diary.DbTest
import app.vyta.shared.diary.MealSlotKeys
import app.vyta.shared.presentation.profile.RemindersEvent
import app.vyta.shared.presentation.profile.RemindersViewModel
import app.vyta.shared.presentation.runVmTest
import app.vyta.shared.settings.InMemorySettingsStore
import app.vyta.shared.settings.ReminderConfig
import app.vyta.shared.settings.ReminderSettings
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.minus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private class RecordingScheduler : ReminderScheduler {
    val calls = mutableListOf<List<ScheduledReminder>>()

    override fun reschedule(reminders: List<ScheduledReminder>) {
        calls.add(reminders)
    }
}

class ScheduledRemindersTest : DbTest() {
    @Test
    fun onlyEnabledVisibleMealsAndTheWeighInAreScheduled() =
        runTest {
            val slots =
                env.slots.observeSlots().first().map {
                    if (it.key ==
                        MealSlotKeys.SNACK
                    ) {
                        it.copy(hidden = true)
                    } else {
                        it
                    }
                }
            val reminders =
                ReminderSettings()
                    .withMeal(MealSlotKeys.BREAKFAST, ReminderConfig(true, 9 * 60))
                    .withMeal(MealSlotKeys.LUNCH, ReminderConfig(false, null))
                    .withMeal(MealSlotKeys.SNACK, ReminderConfig(true, null))
                    .copy(weighIn = ReminderConfig(true, null))

            assertEquals(
                listOf(
                    ScheduledReminder(ReminderId.Meal(MealSlotKeys.BREAKFAST), 9 * 60),
                    ScheduledReminder(ReminderId.WeighIn, ReminderSettings.DEFAULT_WEIGH_IN),
                ),
                reminders.scheduled(slots),
            )
        }

    @Test
    fun aMealWithoutItsOwnTimeUsesTheSlotsUsualTime() =
        runTest {
            val slots = env.slots.observeSlots().first()
            val dinner = slots.first { it.key == MealSlotKeys.DINNER }
            val scheduled = ReminderSettings().withMeal(dinner.key, ReminderConfig(true, null)).scheduled(slots)
            assertEquals(dinner.defaultMinute, scheduled.single().minuteOfDay)
        }

    @Test
    fun idsRoundTripThroughTheirKey() {
        listOf(ReminderId.WeighIn, ReminderId.Meal("breakfast"), ReminderId.Meal("custom-1")).forEach {
            assertEquals(it, ReminderId.parse(it.key))
        }
        assertEquals(null, ReminderId.parse("meal:"))
        assertEquals(null, ReminderId.parse("nonsense"))
    }
}

class DecideReminderTest : DbTest() {
    private val settings = InMemorySettingsStore()
    private var weighed = false
    private val decide get() = DecideReminder(settings, env.slots, env.diary, { weighed }, env.clock)
    private val today get() = env.clock.today()

    private suspend fun enableLunch() =
        settings.setReminders(ReminderSettings().withMeal(MealSlotKeys.LUNCH, ReminderConfig(true, null)))

    @Test
    fun anEnabledMealWithNothingLoggedReminds() =
        runTest {
            enableLunch()
            val decision = decide(ReminderId.Meal(MealSlotKeys.LUNCH))
            assertEquals(ReminderDecision.Remind(ReminderId.Meal(MealSlotKeys.LUNCH), "Обед"), decision)
        }

    @Test
    fun aMealAlreadyLoggedTodayIsSkipped() =
        runTest {
            enableLunch()
            add(food().id, 100.0, date = today, slot = MealSlotKeys.LUNCH)
            assertEquals(
                ReminderDecision.Skip(SkipReason.ALREADY_LOGGED),
                decide(ReminderId.Meal(MealSlotKeys.LUNCH)),
            )
        }

    @Test
    fun aMealLoggedYesterdayOrInAnotherSlotStillReminds() =
        runTest {
            enableLunch()
            val food = food()
            add(food.id, 100.0, date = today.minus(1, DateTimeUnit.DAY), slot = MealSlotKeys.LUNCH)
            add(food.id, 100.0, date = today, slot = MealSlotKeys.BREAKFAST)
            assertTrue(decide(ReminderId.Meal(MealSlotKeys.LUNCH)) is ReminderDecision.Remind)
        }

    @Test
    fun aDisabledOrHiddenMealIsSkipped() =
        runTest {
            assertEquals(ReminderDecision.Skip(SkipReason.DISABLED), decide(ReminderId.Meal(MealSlotKeys.LUNCH)))
            enableLunch()
            env.slots.setHidden(MealSlotKeys.LUNCH, true)
            assertEquals(ReminderDecision.Skip(SkipReason.MEAL_HIDDEN), decide(ReminderId.Meal(MealSlotKeys.LUNCH)))
            assertEquals(ReminderDecision.Skip(SkipReason.DISABLED), decide(ReminderId.Meal("gone")))
        }

    @Test
    fun theWeighInIsSkippedWhenAlreadyWeighedToday() =
        runTest {
            settings.setReminders(ReminderSettings().copy(weighIn = ReminderConfig(true, null)))
            assertEquals(ReminderDecision.Remind(ReminderId.WeighIn, null), decide(ReminderId.WeighIn))
            weighed = true
            assertEquals(ReminderDecision.Skip(SkipReason.ALREADY_LOGGED), decide(ReminderId.WeighIn))
        }
}

class RemindersViewModelTest : DbTest() {
    private val settings = InMemorySettingsStore()

    private fun vm() = RemindersViewModel(settings, env.slots)

    @Test
    fun listsVisibleMealsAndTheWeighInAllOff() =
        runVmTest {
            env.slots.setHidden(MealSlotKeys.SNACK, true)
            val state = vm().state.value
            assertEquals(3, state.meals.size)
            assertTrue(state.meals.none { it.enabled })
            assertFalse(state.weighIn.enabled)
            assertEquals(ReminderSettings.DEFAULT_WEIGH_IN, state.weighIn.minuteOfDay)
        }

    @Test
    fun switchingOnStoresTheChoices() =
        runVmTest {
            val vm = vm()
            vm.onEvent(RemindersEvent.SetEnabled(ReminderId.Meal(MealSlotKeys.BREAKFAST), true))
            vm.onEvent(RemindersEvent.SetTime(ReminderId.Meal(MealSlotKeys.BREAKFAST), 9 * 60))
            vm.onEvent(RemindersEvent.SetEnabled(ReminderId.WeighIn, true))
            val row =
                vm.state.value.meals
                    .first { it.id == ReminderId.Meal(MealSlotKeys.BREAKFAST) }
            assertTrue(row.enabled)
            assertEquals(9 * 60, row.minuteOfDay)
            assertTrue(vm.state.value.weighIn.enabled)
        }

    @Test
    fun withoutThePermissionSwitchesDoNothing() =
        runVmTest {
            val vm = vm()
            vm.onEvent(RemindersEvent.NotificationsPermission(false))
            assertFalse(vm.state.value.notificationsAllowed)
            vm.onEvent(RemindersEvent.SetEnabled(ReminderId.WeighIn, true))
            assertFalse(vm.state.value.weighIn.enabled)
            vm.onEvent(RemindersEvent.NotificationsPermission(true))
            vm.onEvent(RemindersEvent.SetEnabled(ReminderId.WeighIn, true))
            assertTrue(vm.state.value.weighIn.enabled)
        }
}

class KeepRemindersInSyncTest : DbTest() {
    private val settings = InMemorySettingsStore()
    private val scheduler = RecordingScheduler()

    private fun keeper() = KeepRemindersInSync(settings, env.slots, scheduler)

    @Test
    fun hidingAMealDropsItsJobAndShowingItBringsItBack() =
        runTest {
            settings.setReminders(ReminderSettings().withMeal(MealSlotKeys.LUNCH, ReminderConfig(true, 13 * 60)))
            val job = launch(UnconfinedTestDispatcher(testScheduler)) { keeper()() }
            val lunch = ScheduledReminder(ReminderId.Meal(MealSlotKeys.LUNCH), 13 * 60)
            assertEquals(listOf(lunch), scheduler.calls.last())

            env.slots.setHidden(MealSlotKeys.LUNCH, true)
            assertEquals(emptyList(), scheduler.calls.last())

            env.slots.setHidden(MealSlotKeys.LUNCH, false)
            assertEquals(listOf(lunch), scheduler.calls.last())
            job.cancel()
        }

    @Test
    fun anUnchangedListIsNotRescheduledAgain() =
        runTest {
            settings.setReminders(ReminderSettings().copy(weighIn = ReminderConfig(true, 420)))
            val job = launch(UnconfinedTestDispatcher(testScheduler)) { keeper()() }
            val before = scheduler.calls.size

            settings.setThemeMode(app.vyta.shared.settings.ThemeMode.DARK)

            assertEquals(before, scheduler.calls.size)
            job.cancel()
        }

    @Test
    fun aJobStopsChainingOnceItsReminderIsOffHiddenOrMovedToAnotherTime() =
        runTest {
            settings.setReminders(ReminderSettings().withMeal(MealSlotKeys.LUNCH, ReminderConfig(true, 13 * 60)))
            val id = ReminderId.Meal(MealSlotKeys.LUNCH)
            assertTrue(keeper().isStillScheduled(id, 13 * 60))
            assertFalse(keeper().isStillScheduled(id, 14 * 60), "moved to another time: a newer job exists")

            env.slots.setHidden(MealSlotKeys.LUNCH, true)
            assertFalse(keeper().isStillScheduled(id, 13 * 60))

            env.slots.setHidden(MealSlotKeys.LUNCH, false)
            settings.setReminders(ReminderSettings())
            assertFalse(keeper().isStillScheduled(id, 13 * 60))
        }
}
