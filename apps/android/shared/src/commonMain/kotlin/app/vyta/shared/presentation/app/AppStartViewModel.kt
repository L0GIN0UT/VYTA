package app.vyta.shared.presentation.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.vyta.shared.auth.AuthRepository
import app.vyta.shared.auth.SessionState
import app.vyta.shared.goals.ObserveCurrentPlan
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** Which top-level graph the app shows. This is the UI state of the root; screens never switch graphs. */
sealed interface AppDestination {
    /** The stored session is still being read; the system splash stays on screen. */
    data object Loading : AppDestination

    data object Auth : AppDestination

    /** Signed in, but no plan yet (first run). */
    data object Onboarding : AppDestination

    data object Main : AppDestination
}

/**
 * Single source of truth for top-level routing: derives the destination from the session and the plan.
 * Nothing is emitted before the stored session was restored, so a signed-in user never sees the welcome screen
 * flash by. Because it is derived, logging out, losing the session or saving the first plan switches graphs
 * on its own.
 */
class AppStartViewModel(
    private val auth: AuthRepository,
    private val currentPlan: ObserveCurrentPlan,
) : ViewModel() {
    val state: StateFlow<AppDestination> =
        destinations().stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            AppDestination.Loading,
        )

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun destinations(): Flow<AppDestination> =
        flow {
            emit(AppDestination.Loading)
            auth.awaitRestored()
            emitAll(
                auth.currentUser.flatMapLatest { session ->
                    when (session) {
                        SessionState.SignedOut -> {
                            flowOf(AppDestination.Auth)
                        }

                        is SessionState.SignedIn -> {
                            currentPlan().map { if (it == null) AppDestination.Onboarding else AppDestination.Main }
                        }
                    }
                },
            )
        }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
