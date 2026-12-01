package app.vyta.shared.presentation.scanner

import app.vyta.shared.catalog.DeferReason
import app.vyta.shared.presentation.food.ManualFoodPrefill
import app.vyta.shared.presentation.food.ProductCardEvent
import app.vyta.shared.presentation.food.ProductCardUiState
import app.vyta.shared.scanner.CameraAccess
import app.vyta.shared.scanner.ManualCode
import app.vyta.shared.scanner.ScanOutcome
import kotlinx.datetime.LocalDate

/** Route arguments: the day and the meal the user came from ([slotKey] null: the meal of the time of day). */
data class ScannerArgs(
    val date: LocalDate,
    val slotKey: String?,
)

/** The meal and day a scan is for ("Перекус · сегодня"); [slotName] is null while the meals are still loading. */
data class ScanContext(
    val slotName: String?,
    val date: LocalDate,
    val today: LocalDate,
)

/** What is wrong with a typed code; the screen turns it into Russian text. */
enum class ManualCodeError { LENGTH, CHECKSUM }

data class ManualCodeState(
    val code: String = "",
    val error: ManualCodeError? = null,
) {
    val canSubmit: Boolean get() = error == null && code.length in ManualCode.VALID_LENGTHS
}

/** The sheet over the scanner: the answer for the code that was read. [code] is the number printed on the pack. */
sealed interface ScannerSheet {
    data object None : ScannerSheet

    /** The answer took longer than the short wait: "Ищем продукт…" with a cancel. */
    data class Looking(
        val code: String,
    ) : ScannerSheet

    /** A product to log: the card of the product card screen, in a sheet. */
    data class Found(
        val code: String,
        val card: ProductCardUiState.Ready,
    ) : ScannerSheet

    data class NotFound(
        val code: String,
    ) : ScannerSheet

    /** The catalog knows the code but its data is incomplete: a draft to check and save as the user's own. */
    data class NeedsReview(
        val code: String,
    ) : ScannerSheet

    /** The code is kept and looked up later; [reason] says why it could not be resolved now. */
    data class Deferred(
        val code: String,
        val reason: DeferReason,
    ) : ScannerSheet

    /** A code that is no product: a link, a service code, a coupon, a book. */
    data object NotAProduct : ScannerSheet

    /** The server asked for a pause; [secondsLeft] counts down to 0 and then "Повторить" is enabled. */
    data class RateLimited(
        val code: String,
        val secondsLeft: Int,
    ) : ScannerSheet

    /** The lookup was refused or unreadable: scan again or type the product in. */
    data class Failed(
        val code: String,
    ) : ScannerSheet
}

data class ScannerUiState(
    val access: CameraAccess = CameraAccess.CHECKING,
    val sheet: ScannerSheet = ScannerSheet.None,
    /** The manual code screen; null while the camera screen is shown. */
    val manual: ManualCodeState? = null,
    val offline: Boolean = false,
    /** The camera did not start or stopped: "Камера не запустилась". */
    val cameraError: Boolean = false,
    /** Bumped on "Повторить": the screen binds the camera again. */
    val cameraAttempt: Int = 0,
    /** The camera should be reading codes now (granted, nothing on top, no pending answer). */
    val analyzing: Boolean = false,
    /** Where the scanned food will be logged; shown on the sheet of a deferred code. */
    val context: ScanContext? = null,
)

sealed interface ScannerEvent {
    /** The screen reports what the device says about the camera (on start and on every return to the screen). */
    data class CameraStatus(
        val hasCamera: Boolean,
        val granted: Boolean,
        val shouldShowRationale: Boolean,
    ) : ScannerEvent

    /** The system permission dialog is about to be shown. */
    data object PermissionRequested : ScannerEvent

    data class PermissionResult(
        val granted: Boolean,
        val shouldShowRationale: Boolean,
    ) : ScannerEvent

    data object CameraFailed : ScannerEvent

    data object RetryCamera : ScannerEvent

    /** A code was read by the camera. */
    data class Scanned(
        val outcome: ScanOutcome,
    ) : ScannerEvent

    /** "Сканировать дальше" and every other way to leave a sheet and read the next code. */
    data object DismissSheet : ScannerEvent

    /** "Отмена" while looking. */
    data object CancelLookup : ScannerEvent

    data object RetryLookup : ScannerEvent

    data object OpenManualCode : ScannerEvent

    data object CloseManualCode : ScannerEvent

    data class ManualCodeChanged(
        val text: String,
    ) : ScannerEvent {
        // The digits of a typed code are the user's data: an event is never printed with them.
        override fun toString(): String = "ManualCodeChanged(${text.length} chars)"
    }

    data object SubmitManualCode : ScannerEvent

    /** The amount, unit, meal, "Подробнее" (opens in place) and "Записать" of the found sheet: the card's events. */
    data class Card(
        val event: ProductCardEvent,
    ) : ScannerEvent

    /** "Ввести вручную" and "Проверить и сохранить": the manual food form with what is known. */
    data object EnterFoodManually : ScannerEvent
}

sealed interface ScannerEffect {
    /** A product code was read: the screen confirms with a haptic. */
    data object ScanSucceeded : ScannerEffect

    /** The entry is stored; the screen confirms and returns to the diary. */
    data object Logged : ScannerEffect

    data class OpenManualFood(
        val prefill: ManualFoodPrefill,
        val review: Boolean,
        val slotKey: String,
    ) : ScannerEffect
}
