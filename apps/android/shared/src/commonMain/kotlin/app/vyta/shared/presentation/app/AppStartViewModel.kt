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
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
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
import kotlinx.coroutines.flow.update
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
     * [retrying] is true while a retry runs (the failed state keeps its buttons, the retry one shows progress).
     */
    data class RestoringData(
        val canContinue: Boolean,
        val failed: Boolean,
        val retrying: Boolean = false,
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
    /** What the user and the clock changed while waiting; the session-scoped parts are reset on sign-out. */
    private data class Waiting(
        /**
         * The user whose "continue without sync" choice is in force. Compared with the current user, so the choice
         * of somebody who signed out can never apply to the next session; never stored.
         */
        val continuedFor: String? = null,
        /** The first pull has been awaited for [SLOW_AFTER_MILLIS]; reset when the wait ends. */
        val slow: Boolean = false,
        /** A retry runs: the screen shows progress for at least [MIN_RETRY_PROGRESS_MILLIS]. */
        val retrying: Boolean = false,
    )

    private val waiting = MutableStateFlow(Waiting())
    private var retryJob: Job? = null

    init {
        // On the sign-out path itself, not as a side effect of routing (nobody may be subscribed to the state):
        // notices and the choices of the user who left must go. The destinations also read the session, so no
        // stale state shows.
        viewModelScope.launch {
            auth.currentUser.filter { it is SessionState.SignedOut }.collect {
                userMessages.clear()
                waiting.update { it.copy(continuedFor = null, retrying = false) }
                retryJob?.cancel()
            }
        }
        // Do not rely on the login trigger alone: waiting on the first pull needs a run to be in flight.
        viewModelScope.launch {
            waitingForInitialPull()
                .filter { it }
                .collect { sync.syncNow() }
        }
        viewModelScope.launch {
            waitingForInitialPull()
                .collectLatest { awaiting ->
                    waiting.update { it.copy(slow = false) }
                    if (awaiting) {
                        delay(SLOW_AFTER_MILLIS)
                        waiting.update { it.copy(slow = true) }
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
            // Continuing shows onboarding until a plan arrives.
            RestoringEvent.ContinueWithoutSync -> {
                val user = (auth.currentUser.value as? SessionState.SignedIn)?.user?.id
                waiting.update { it.copy(continuedFor = user) }
            }

            // One retry at a time: taps while it runs are ignored.
            RestoringEvent.Retry -> {
                if (retryJob?.isActive != true) retryJob = viewModelScope.launch { retry() }
            }
        }
    }

    /**
     * The failure marker stays (the engine clears it on success), so the dock of the failed state stays too and its
     * button shows work in progress for at least [MIN_RETRY_PROGRESS_MILLIS]: an immediate failure does not flicker.
     */
    private suspend fun retry() {
        waiting.update { it.copy(retrying = true) }
        try {
            coroutineScope {
                val minimum = launch { delay(MIN_RETRY_PROGRESS_MILLIS) }
                sync.syncNow()
                minimum.join()
            }
        } finally {
            waiting.update { it.copy(retrying = false) }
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
                        SessionState.SignedOut -> flowOf(AppDestination.Auth)
                        is SessionState.SignedIn -> signedInDestinations()
                    }
                },
            )
        }

    private fun signedInDestinations(): Flow<AppDestination> =
        combine(
            planPresence(),
            syncState.observe(SyncStateStore.LAST_FAILURE),
            waiting,
            auth.currentUser,
        ) { presence, lastFailure, wait, _ ->
            // The session is read when the result is computed, not taken from the input that may still carry the
            // previous value while another input (the sign-out reset) already changed: no flash of a stale state.
            val session = auth.currentUser.value
            val user = (session as? SessionState.SignedIn)?.user?.id
            when {
                session is SessionState.SignedOut -> AppDestination.Auth
                presence == PlanPresence.HasPlan -> AppDestination.Main
                presence == PlanPresence.NoPlan || wait.continuedFor == user -> AppDestination.Onboarding
                else -> restoring(failed = lastFailure != null, wait)
            }
        }

    private fun restoring(failed: Boolean, wait: Waiting) =
        AppDestination.RestoringData(
            canContinue = failed || wait.slow,
            failed = failed,
            retrying = wait.retrying,
        )

    companion object {
        /** Wait this long for the first pull before offering to continue without it. */
        const val SLOW_AFTER_MILLIS = 10_000L

        /** After a retry the progress state is shown at least this long. */
        const val MIN_RETRY_PROGRESS_MILLIS = 600L
        private const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
