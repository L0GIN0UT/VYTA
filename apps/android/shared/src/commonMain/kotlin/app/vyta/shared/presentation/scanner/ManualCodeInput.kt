package app.vyta.shared.presentation.scanner

import app.vyta.shared.scanner.ManualCode
import app.vyta.shared.scanner.ManualCodeCheck
import app.vyta.shared.scanner.ScanOutcome
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The typed-code screen: the digits typed so far and what is wrong with them. A wrong check digit is shown at once;
 * a wrong length only after the typing paused, because halfway through a code it would just nag.
 */
internal class ManualCodeInput(
    private val scope: CoroutineScope,
) {
    private val mutableState = MutableStateFlow<ManualCodeState?>(null)
    private var lengthErrorJob: Job? = null

    /** Null while the camera screen is shown. */
    val state: StateFlow<ManualCodeState?> = mutableState.asStateFlow()

    fun open() {
        mutableState.value = ManualCodeState()
    }

    fun close() {
        lengthErrorJob?.cancel()
        mutableState.value = null
    }

    fun change(text: String) {
        val code = ManualCode.sanitize(text)
        lengthErrorJob?.cancel()
        val check = ManualCode.check(code)
        mutableState.value =
            ManualCodeState(code, if (check == ManualCodeCheck.BadChecksum) ManualCodeError.CHECKSUM else null)
        if (check == ManualCodeCheck.BadLength) lengthErrorJob = scope.launch { showLengthErrorLater(code) }
    }

    private suspend fun showLengthErrorLater(code: String) {
        delay(LENGTH_ERROR_DELAY_MILLIS)
        mutableState.update { typed ->
            if (typed?.code == code) typed.copy(error = ManualCodeError.LENGTH) else typed
        }
    }

    /** What the typed code amounts to, or null while it cannot be submitted. */
    fun submittable(): ScanOutcome? {
        val code = mutableState.value?.code ?: return null
        return (ManualCode.check(code) as? ManualCodeCheck.Valid)?.outcome
    }

    private companion object {
        /** A typed code of a wrong length is reported after this pause in typing. */
        const val LENGTH_ERROR_DELAY_MILLIS = 1_000L
    }
}
