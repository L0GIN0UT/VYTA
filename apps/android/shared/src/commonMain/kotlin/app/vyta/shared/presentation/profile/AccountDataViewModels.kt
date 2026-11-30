package app.vyta.shared.presentation.profile

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.vyta.shared.account.AccountDataError
import app.vyta.shared.account.AccountDataRepository
import app.vyta.shared.account.AccountDataResult
import app.vyta.shared.account.ExportFile
import app.vyta.shared.account.ExportFormat
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Why an export or deletion did not happen, reduced to what the screen says about it. */
enum class AccountDataProblem {
    /** No connection or an unreadable answer: nothing was changed, try again. */
    TRY_AGAIN,

    /** The server limits exports (a few per hour). */
    RATE_LIMITED,

    WRONG_PASSWORD,
    LAST_ADMIN,
    SESSION_EXPIRED,
}

internal fun AccountDataError.toProblem(): AccountDataProblem =
    when (this) {
        AccountDataError.WrongPassword -> AccountDataProblem.WRONG_PASSWORD

        AccountDataError.LastAdmin -> AccountDataProblem.LAST_ADMIN

        is AccountDataError.RateLimited -> AccountDataProblem.RATE_LIMITED

        AccountDataError.SessionExpired -> AccountDataProblem.SESSION_EXPIRED

        AccountDataError.Network, AccountDataError.Incomplete, AccountDataError.Unavailable,
        is AccountDataError.Unknown,
        -> AccountDataProblem.TRY_AGAIN
    }

// --- Export ---------------------------------------------------------------------------------------------------------

data class ExportUiState(
    val format: ExportFormat = ExportFormat.JSON,
    val busy: Boolean = false,
    val problem: AccountDataProblem? = null,
)

sealed interface ExportEvent {
    data class SelectFormat(
        val format: ExportFormat,
    ) : ExportEvent

    data object Start : ExportEvent

    /** "Отмена" while preparing: the download stops and nothing is shared. */
    data object Cancel : ExportEvent

    /** The UI could not write the files or no app took them: shown like any other failed export. */
    data object ShareFailed : ExportEvent
}

sealed interface ExportEffect {
    /** The files are ready: the UI hands them to the system share sheet. */
    class Share(
        val files: List<ExportFile>,
    ) : ExportEffect
}

class ExportViewModel(
    private val repository: AccountDataRepository,
) : ViewModel() {
    private val mutableState = MutableStateFlow(ExportUiState())
    val state: StateFlow<ExportUiState> = mutableState.asStateFlow()
    private val effectChannel = Channel<ExportEffect>(Channel.BUFFERED)
    val effects: Flow<ExportEffect> = effectChannel.receiveAsFlow()
    private var job: Job? = null

    fun onEvent(event: ExportEvent) {
        when (event) {
            is ExportEvent.SelectFormat -> {
                if (!state.value.busy) mutableState.update { it.copy(format = event.format, problem = null) }
            }

            ExportEvent.Start -> {
                start()
            }

            ExportEvent.Cancel -> {
                cancel()
            }

            ExportEvent.ShareFailed -> {
                mutableState.update { it.copy(busy = false, problem = AccountDataProblem.TRY_AGAIN) }
            }
        }
    }

    private fun start() {
        if (state.value.busy) return
        val format = state.value.format
        mutableState.update { it.copy(busy = true, problem = null) }
        job =
            viewModelScope.launch {
                when (val result = repository.export(format)) {
                    is AccountDataResult.Success -> {
                        mutableState.update { it.copy(busy = false) }
                        effectChannel.trySend(ExportEffect.Share(result.value))
                    }

                    is AccountDataResult.Failure -> {
                        mutableState.update { it.copy(busy = false, problem = result.error.toProblem()) }
                    }
                }
            }
    }

    private fun cancel() {
        job?.cancel()
        job = null
        mutableState.update { it.copy(busy = false) }
    }
}

// --- Delete ---------------------------------------------------------------------------------------------------------

data class DeleteAccountUiState(
    /** "Понимаю, что данные удалятся навсегда". */
    val confirmed: Boolean = false,
    val password: String = "",
    val online: Boolean = true,
    val deleting: Boolean = false,
    val problem: AccountDataProblem? = null,
) {
    val canDelete: Boolean get() = confirmed && password.isNotEmpty() && online && !deleting

    // Credentials never reach a log through the state.
    override fun toString() = "DeleteAccountUiState(confirmed=$confirmed, online=$online, deleting=$deleting)"
}

sealed interface DeleteAccountEvent {
    data object ToggleConfirmed : DeleteAccountEvent

    data class PasswordChanged(
        val text: String,
    ) : DeleteAccountEvent

    data object Delete : DeleteAccountEvent

    /** The sheet left the screen: what was typed (the password above all) is not kept. */
    data object Dismissed : DeleteAccountEvent
}

/**
 * Account deletion. The device needs the network (the deletion happens on the server) and the account password
 * (the server asks for it: a stolen unlocked phone should not be able to erase an account). On success the
 * repository signs the phone out and the app returns to the welcome screen by itself.
 */
class DeleteAccountViewModel(
    private val repository: AccountDataRepository,
    isOnline: Flow<Boolean>,
) : ViewModel() {
    private val local = MutableStateFlow(DeleteAccountUiState())

    val state: StateFlow<DeleteAccountUiState> =
        combine(local, isOnline) { local, online -> local.copy(online = online) }
            .stateIn(viewModelScope, SharingStarted.Eagerly, DeleteAccountUiState())

    fun onEvent(event: DeleteAccountEvent) {
        when (event) {
            DeleteAccountEvent.ToggleConfirmed -> {
                if (!local.value.deleting) {
                    local.update { it.copy(confirmed = !it.confirmed, problem = null) }
                }
            }

            is DeleteAccountEvent.PasswordChanged -> {
                if (!local.value.deleting) local.update { it.copy(password = event.text, problem = null) }
            }

            DeleteAccountEvent.Delete -> {
                delete()
            }

            DeleteAccountEvent.Dismissed -> {
                if (!local.value.deleting) local.value = DeleteAccountUiState()
            }
        }
    }

    private fun delete() {
        val current = state.value
        if (current.deleting) return
        if (!current.canDelete) return
        local.update { it.copy(deleting = true, problem = null) }
        viewModelScope.launch {
            val result = repository.deleteAccount(current.password)
            if (result is AccountDataResult.Failure) {
                val problem = result.error.toProblem()
                // A refused password is not kept: the field is empty again and the user types it anew.
                local.update {
                    it.copy(
                        deleting = false,
                        problem = problem,
                        password = if (problem == AccountDataProblem.WRONG_PASSWORD) "" else it.password,
                    )
                }
            }
            // On success the session is gone and the whole screen is torn down by the root graph switch.
        }
    }
}
