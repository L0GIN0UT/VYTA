package app.vyta.shared.presentation.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.vyta.shared.auth.AuthRepository
import app.vyta.shared.auth.SessionState
import app.vyta.shared.db.SyncStateStore
import app.vyta.shared.goals.ObservePlanPresence
import app.vyta.shared.goals.PlanPresence
import app.vyta.shared.presentation.UserMessages
import app.vyta.shared.presentation.profile.ProfileSync
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Which top-level graph the app shows. This is the UI state of the root; screens never switch graphs. */
sealed interface AppDestination {
    /** The stored session is still being read; the system splash stays on screen. */
    data object Loading : AppDestination

    data object Auth : AppDestination

    /** Signed in, but no plan yet (first run). */
    data object Onboarding : AppDestination

    /**
     * Signed in on a phone that has no plan yet while the first pull from the server is still running: the account
     * may already have one. [failed] is true while the last sync run failed (offline, server down): the screen then
     * offers "retry" first. [canContinue] (a failure, or the wait took longer than
     * [AppStartViewModel.SLOW_AFTER_MILLIS]) offers "continue without sync", so nobody is locked behind a spinner.
     */
    data class RestoringData(
        val canContinue: Boolean,
        val failed: Boolean,
    ) : AppDestination

    data object Main : AppDestination
}

/** User actions of the "restoring data" screen. */
sealed interface RestoringEvent {
    /** Run the initial pull again. */
    data object Retry : RestoringEvent

    /** Go on to onboarding without waiting for the server. */
    data object ContinueWithoutSync : RestoringEvent
}

/**
 * Single source of truth for top-level routing: derives the destination from the session and from [PlanPresence]
 * (any plan counts, not whether one is valid today: a device clock that moves back must not send the user to
 * onboarding; a missing plan only means "new user" once the initial pull has finished).
 * Nothing is emitted before the stored session was restored, so a signed-in user never sees the welcome screen
 * flash by. Because it is derived, logging out, losing the session or saving the first plan switches graphs
 * on its own.
 */
class AppStartViewModel(
    private val auth: AuthRepository,
    private val planPresence: ObservePlanPresence,
    private val syncState: SyncStateStore,
    private val sync: ProfileSync,
    private val userMessages: UserMessages,
) : ViewModel() {
    /** Session-scoped: "continue without sync" is forgotten on sign-out and never stored. */
    private val continuedWithoutSync = MutableStateFlow(false)

    /** True once the initial pull has been awaited for [SLOW_AFTER_MILLIS]; reset when the wait ends. */
    private val slow = MutableStateFlow(false)

    init {
        // On the sign-out path itself, not as a side effect of routing: notices of the user who left must go.
        viewModelScope.launch {
            auth.currentUser.filter { it is SessionState.SignedOut }.collect { userMessages.clear() }
        }
        // Do not rely on the login trigger alone: waiting on the first pull needs a run to be in flight.
        viewModelScope.launch {
            waitingForInitialPull()
                .filter { it }
                .collect { sync.syncNow() }
        }
        viewModelScope.launch {
            waitingForInitialPull()
                .collectLatest { waiting ->
                    slow.value = false
                    if (waiting) {
                        delay(SLOW_AFTER_MILLIS)
                        slow.value = true
                    }
                }
        }
    }

    /**
     * True while a signed-in user waits for the first pull. Built per session: the owner of the local data (part of
     * [PlanPresence]) is set at sign-in and emits nothing by itself, so presence must be read after the session starts.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun waitingForInitialPull(): Flow<Boolean> =
        auth.currentUser
            .flatMapLatest { session ->
                when (session) {
                    is SessionState.SignedIn -> planPresence().map { it == PlanPresence.AwaitingInitialPull }
                    SessionState.SignedOut -> flowOf(false)
                }
            }.distinctUntilChanged()

    fun onEvent(event: RestoringEvent) {
        when (event) {
            // Continuing shows onboarding until a plan arrives; the choice is forgotten on sign-out.
            RestoringEvent.ContinueWithoutSync -> {
                continuedWithoutSync.value = true
            }

            // The failure marker is cleared first so the screen shows progress again; a new failure sets it anew.
            RestoringEvent.Retry -> {
                viewModelScope.launch {
                    syncState.remove(SyncStateStore.LAST_FAILURE)
                    sync.syncNow()
                }
            }
        }
    }

    val state: StateFlow<AppDestination> =
        destinations().stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            AppDestination.Loading,
        )

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun destinations(): Flow<AppDestination> =
        flow {
            // No Loading emitted here: the initial value of stateIn already is Loading, and re-emitting it after the
            // collector restarted would tear the whole UI down again.
            auth.awaitRestored()
            emitAll(
                auth.currentUser.flatMapLatest { session ->
                    when (session) {
                        SessionState.SignedOut -> {
                            // Reset before Auth is emitted, so the next session cannot see the old choice.
                            flow {
                                continuedWithoutSync.value = false
                                emit(AppDestination.Auth)
                            }
                        }

                        is SessionState.SignedIn -> {
                            signedInDestinations()
                        }
                    }
                },
            )
        }

    private fun signedInDestinations(): Flow<AppDestination> =
        combine(
            planPresence(),
            syncState.observe(SyncStateStore.LAST_FAILURE),
            continuedWithoutSync,
            slow,
        ) { presence, lastFailure, continued, isSlow ->
            when (presence) {
                PlanPresence.HasPlan -> {
                    AppDestination.Main
                }

                PlanPresence.NoPlan -> {
                    AppDestination.Onboarding
                }

                PlanPresence.AwaitingInitialPull -> {
                    if (continued) {
                        AppDestination.Onboarding
                    } else {
                        AppDestination.RestoringData(
                            canContinue = lastFailure != null || isSlow,
                            failed =
                                lastFailure != null,
                        )
                    }
                }
            }
        }

    companion object {
        /** Wait this long for the first pull before offering to continue without it. */
        const val SLOW_AFTER_MILLIS = 10_000L
        private const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
