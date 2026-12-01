package app.vyta.shared.presentation.profile

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.vyta.shared.auth.AuthRepository
import app.vyta.shared.auth.SessionState
import app.vyta.shared.common.AppClock
import app.vyta.shared.common.today
import app.vyta.shared.diary.MealSlot
import app.vyta.shared.goals.GoalType
import app.vyta.shared.goals.ObserveCurrentPlan
import app.vyta.shared.goals.ObserveProfile
import app.vyta.shared.goals.SavedPlan
import app.vyta.shared.goals.UserProfile
import app.vyta.shared.goals.planWeightOf
import app.vyta.shared.presentation.UserMessage
import app.vyta.shared.presentation.UserMessages
import app.vyta.shared.presentation.goal.samePace
import app.vyta.shared.presentation.onboarding.GoalChoice
import app.vyta.shared.presentation.onboarding.GoalMath
import app.vyta.shared.presentation.onboarding.PaceTag
import app.vyta.shared.settings.ReminderSettings
import app.vyta.shared.settings.SettingsStore
import app.vyta.shared.sync.SyncOutcome
import app.vyta.shared.sync.SyncStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.math.abs

private const val STOP_TIMEOUT_MILLIS = 5_000L
private const val CLOCK_TICK_MILLIS = 60_000L

/** Shortest time the sync button shows its spinner, so a run that fails at once is still seen to have run. */
private const val MIN_PROGRESS_MILLIS = 600L

/** Mutable part of the screen that no repository knows about. */
private data class Local(
    val syncing: Boolean = false,
    val retrying: Boolean = false,
    val notice: SyncNotice? = null,
    val signingOut: Boolean = false,
    /** Bumped by every cancel, so a send that was cancelled never signs the user out when it ends. */
    val signOutAttempt: Int = 0,
    val signOutOpen: Boolean = false,
    val signOutSending: Boolean = false,
    val sendFailed: Boolean = false,
)

@Suppress("LongParameterList", "TooManyFunctions") // injected collaborators; one small handler per event
class ProfileViewModel(
    private val auth: AuthRepository,
    observePlan: ObserveCurrentPlan,
    observeProfile: ObserveProfile,
    private val settings: SettingsStore,
    mealSlots: Flow<List<MealSlot>>,
    /** Every saved plan: the weight date of a plan restored by an undo is that of the plan it copies. */
    planHistory: Flow<List<SavedPlan>>,
    private val sync: ProfileSync,
    private val clock: AppClock,
    private val messages: UserMessages,
    /** Outlives the screen: sign-out must finish after the profile left the composition. */
    private val appScope: CoroutineScope,
) : ViewModel() {
    private val local = MutableStateFlow(Local())
    private val effectChannel = Channel<ProfileEffect>(Channel.BUFFERED)
    val effects: Flow<ProfileEffect> = effectChannel.receiveAsFlow()

    private val account: Flow<AccountInfo?> =
        auth.currentUser.map { session ->
            (session as? SessionState.SignedIn)?.user?.let { AccountInfo(it.email, it.role == ADMIN_ROLE) }
        }

    private val plan: Flow<PlanSummary?> =
        combine(
            observePlan(),
            observeProfile(),
            planHistory,
        ) { plan, profile, history -> summarize(plan, profile, history) }

    /** The last known sync status; null until the database answered, and a sign-out never guesses before that. */
    private val status: StateFlow<SyncStatus?> =
        sync.status().stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val state: StateFlow<ProfileUiState> =
        combine(
            account,
            plan,
            combine(settings.settings, mealSlots, ::Pair),
            combine(status, ticker(), ::Pair),
            local,
        ) { account, plan, (prefs, slots), sync, local ->
            val (status, now) = sync
            ProfileUiState(
                loaded = status != null,
                account = account,
                plan = plan,
                themeMode = prefs.themeMode,
                alwaysShowDetails = prefs.alwaysShowDetailedNutrients,
                waterGoalMl = prefs.waterGoalMl,
                mealNames = slots.filter { !it.hidden }.map { it.name },
                reminders = reminderSummary(prefs.reminders, slots),
                sync = status?.let { SyncSectionState.of(it, now) } ?: SyncSectionState.Synced(LastSyncAge.Never),
                syncing = local.syncing,
                retrying = local.retrying,
                syncNotice = local.notice,
                signOut = if (local.signOutOpen && status != null) dialogFor(status, local) else null,
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), ProfileUiState())

    @Suppress("CyclomaticComplexMethod", "LongMethod") // one line per event
    fun onEvent(event: ProfileEvent) {
        when (event) {
            is ProfileEvent.SelectTheme -> {
                viewModelScope.launch { settings.setThemeMode(event.mode) }
            }

            is ProfileEvent.SetDetails -> {
                viewModelScope.launch { settings.setAlwaysShowDetailedNutrients(event.enabled) }
            }

            ProfileEvent.SyncNow -> {
                syncNow()
            }

            ProfileEvent.RetryFailed -> {
                retryFailed()
            }

            ProfileEvent.EditGoal -> {
                emit(ProfileEffect.EditGoal)
            }

            ProfileEvent.EditProtein -> {
                emit(ProfileEffect.EditProtein)
            }

            ProfileEvent.PhotoConsentSoon -> {
                emit(ProfileEffect.PhotoSoon)
            }

            ProfileEvent.EditWater -> {
                emit(ProfileEffect.EditWater)
            }

            ProfileEvent.OpenMeals -> {
                emit(ProfileEffect.Meals)
            }

            ProfileEvent.OpenReminders -> {
                emit(ProfileEffect.Reminders)
            }

            ProfileEvent.OpenExport -> {
                emit(ProfileEffect.Export)
            }

            ProfileEvent.OpenAbout -> {
                emit(ProfileEffect.About)
            }

            ProfileEvent.DeleteAccount -> {
                emit(ProfileEffect.DeleteAccount)
            }

            ProfileEvent.OpenProgress -> {
                emit(ProfileEffect.Progress)
            }

            ProfileEvent.ChangePassword -> {
                emit(ProfileEffect.ChangePassword)
            }

            ProfileEvent.OpenAdmin -> {
                emit(ProfileEffect.Admin)
            }

            ProfileEvent.SignOutClicked -> {
                signOutClicked()
            }

            ProfileEvent.SendAndSignOut -> {
                sendAndSignOut()
            }

            ProfileEvent.SignOutWithoutSending -> {
                signOut()
            }

            ProfileEvent.DismissSignOut -> {
                dismissSignOut()
            }
        }
    }

    private fun emit(effect: ProfileEffect) {
        effectChannel.trySend(effect)
    }

    private fun syncNow() {
        if (local.value.syncing) return
        local.update { it.copy(syncing = true, notice = null) }
        viewModelScope.launch {
            val outcome = withMinimumProgress { sync.syncNow() }
            val failed = outcome is SyncOutcome.Failed
            local.update { it.copy(syncing = false, notice = if (failed) SyncNotice.SYNC_FAILED else null) }
        }
    }

    /** Guarded so a double tap puts the ops back once, not twice. */
    private fun retryFailed() {
        if (local.value.retrying) return
        local.update { it.copy(retrying = true, notice = null) }
        viewModelScope.launch {
            when (withMinimumProgress { sync.retryFailed() }) {
                RetryResult.DONE -> {
                    messages.post(UserMessage.SyncRetried)
                    local.update { it.copy(retrying = false) }
                }

                RetryResult.FAILED -> {
                    local.update { it.copy(retrying = false, notice = SyncNotice.RETRY_FAILED) }
                }
            }
        }
    }

    /**
     * Offline, a run fails within milliseconds: the spinner would flash or not show at all and the notice would jump
     * in as if nothing had been tried. The busy state therefore lasts at least [MIN_PROGRESS_MILLIS].
     */
    private suspend fun <T> withMinimumProgress(block: suspend () -> T): T =
        coroutineScope {
            val minimum = launch { delay(MIN_PROGRESS_MILLIS) }
            val result = block()
            minimum.join()
            result
        }

    private fun signOutClicked() {
        // Before the first status nothing is known about unsent changes: ignoring the tap loses nothing.
        if (status.value == null) return
        // Even with everything sent the user is asked once: leaving wipes this phone, and the dialog says it is safe.
        local.update { it.copy(signOutOpen = true, sendFailed = false) }
    }

    /** Cancel, scrim and back all end the intent; a send already running carries on but no longer signs out. */
    private fun dismissSignOut() {
        local.update {
            it.copy(
                signOutOpen = false,
                signOutSending = false,
                sendFailed = false,
                signOutAttempt =
                    it.signOutAttempt + 1,
            )
        }
    }

    private fun sendAndSignOut() {
        val before = status.value ?: return
        if (local.value.signOutSending || !before.online || before.pending == 0) return
        val attempt = local.value.signOutAttempt
        local.update { it.copy(signOutSending = true, sendFailed = false) }
        viewModelScope.launch {
            sync.syncNow()
            // Judged by what is left in the database, not by the run's report: nothing left means safe to leave.
            val left = sync.status().first().unsynced
            if (local.value.signOutAttempt != attempt) return@launch
            if (left == 0) {
                signOut()
            } else {
                local.update { it.copy(signOutSending = false, sendFailed = true) }
            }
        }
    }

    private fun signOut() {
        if (local.value.signingOut) return
        local.update { it.copy(signingOut = true) }
        appScope.launch { auth.logout() }
    }

    private fun dialogFor(status: SyncStatus, local: Local): SignOutDialog =
        when {
            status.unsynced == 0 && !local.signOutSending -> SignOutDialog.Clean
            local.signOutSending -> SignOutDialog.Sending(status.unsynced)
            !status.online -> SignOutDialog.Offline(status.unsynced)
            status.pending > 0 -> SignOutDialog.CanSend(status.unsynced, local.sendFailed)
            else -> SignOutDialog.Unsendable(status.unsynced)
        }

    private fun summarize(
        plan: SavedPlan?,
        profile: UserProfile?,
        history: List<SavedPlan>,
    ): PlanSummary? {
        plan ?: return null
        val today = clock.today()
        return PlanSummary(
            goalType = plan.goalType,
            rateKgPerWeek = plan.rateKgPerWeek,
            kcalTarget = plan.kcalTarget,
            proteinG = plan.proteinG,
            fatG = plan.fatG,
            carbG = plan.carbG,
            weightKg = profile?.weightKg,
            targetWeightKg = plan.targetWeightKg,
            expectedGoalDate = profile?.let { plan.expectedGoalDate(it.weightKg, today) },
            today = today,
            weightRecordedOn = planWeightOf(profile, plan, history)?.recordedOn,
            proteinGPerKg = plan.macros.proteinGPerKg,
            paceTag = paceTagOf(plan),
        )
    }

    private fun paceTagOf(plan: SavedPlan): PaceTag? {
        val choice =
            when (plan.goalType) {
                GoalType.CUT -> GoalChoice.CUT
                GoalType.GAIN -> GoalChoice.GAIN
                GoalType.MAINTAIN -> return null
            }
        val pace = abs(plan.rateKgPerWeek)
        // Offered paces depend on the weight at the time; any weight is fine for naming a pace of the tables.
        return GoalMath.paceOptions(choice, REFERENCE_WEIGHT_KG).firstOrNull { samePace(it.kgPerWeek, pace) }?.tag
    }

    private fun reminderSummary(reminders: ReminderSettings, slots: List<MealSlot>): ReminderSummary {
        val visible = slots.filter { !it.hidden }
        val enabled = visible.count { reminders.meal(it.key).enabled } + if (reminders.weighIn.enabled) 1 else 0
        return ReminderSummary(enabled = enabled, total = visible.size + 1)
    }

    /** Re-reads the clock every minute so "5 мин назад" does not freeze. */
    private fun ticker(): Flow<Long> =
        flow {
            while (true) {
                emit(clock.nowMillis())
                delay(CLOCK_TICK_MILLIS)
            }
        }

    private companion object {
        const val ADMIN_ROLE = "admin"

        /** Heavy enough that every pace of the tables is on offer. */
        const val REFERENCE_WEIGHT_KG = 100.0
    }
}
