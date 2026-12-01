package app.vyta.shared.presentation.scanner

import app.vyta.shared.catalog.DeferReason
import app.vyta.shared.food.CardItem
import app.vyta.shared.presentation.food.CardSource
import app.vyta.shared.presentation.food.ManualFoodPrefill
import app.vyta.shared.presentation.food.PortionInput
import app.vyta.shared.presentation.food.ProductCardError
import app.vyta.shared.scanner.CameraAccess

/** The code a sheet is about: [gtin14] for the lookup, [display] is the number as printed on the pack. */
internal data class Target(
    val gtin14: String,
    val display: String,
)

/** What the sheet over the scanner holds, with the data the screen state is built from. */
internal sealed interface SheetModel {
    data object None : SheetModel

    /** The lookup is running; [visible] turns on after a short wait, so a fast answer never flashes a sheet. */
    data class Looking(
        val target: Target,
        val visible: Boolean,
    ) : SheetModel

    data class Found(
        val target: Target,
        val item: CardItem,
        val source: CardSource,
    ) : SheetModel

    data class NotFound(
        val target: Target,
    ) : SheetModel

    data class NeedsReview(
        val target: Target,
        val prefill: ManualFoodPrefill,
    ) : SheetModel

    data class Deferred(
        val target: Target,
        val reason: DeferReason,
    ) : SheetModel

    data object NotAProduct : SheetModel

    data class RateLimited(
        val target: Target,
        val secondsLeft: Int,
    ) : SheetModel

    data class Failed(
        val target: Target,
    ) : SheetModel

    /** The code the sheet is about, for the actions that go on from it ("Ввести вручную"). */
    val targetOrNull: Target?
        get() =
            when (this) {
                is Looking -> target
                is Found -> target
                is NotFound -> target
                is NeedsReview -> target
                is Deferred -> target
                is RateLimited -> target
                is Failed -> target
                None, NotAProduct -> null
            }
}

internal data class Model(
    val access: CameraAccess = CameraAccess.CHECKING,
    /** The access the permission dialog was asked from: asking again after a refusal that shows nothing is final. */
    val requestedFrom: CameraAccess = CameraAccess.CHECKING,
    /** The system showed no dialog for a second request: only the app settings can help (until the next grant). */
    val settingsOnly: Boolean = false,
    val cameraError: Boolean = false,
    val cameraAttempt: Int = 0,
    val sheet: SheetModel = SheetModel.None,
    val portion: PortionInput = PortionInput(),
    val saving: Boolean = false,
    val error: ProductCardError? = null,
    /** "Подробнее" of the found sheet is open; every new code starts closed. */
    val detailsExpanded: Boolean = false,
)

/** The sheet as the screen shows it; [found] builds the card of a found product. */
internal fun SheetModel.toSheet(found: (SheetModel.Found) -> ScannerSheet.Found): ScannerSheet =
    when (this) {
        SheetModel.None -> ScannerSheet.None
        is SheetModel.Looking -> if (visible) ScannerSheet.Looking(target.display) else ScannerSheet.None
        is SheetModel.Found -> found(this)
        is SheetModel.NotFound -> ScannerSheet.NotFound(target.display)
        is SheetModel.NeedsReview -> ScannerSheet.NeedsReview(target.display)
        is SheetModel.Deferred -> ScannerSheet.Deferred(target.display, reason)
        SheetModel.NotAProduct -> ScannerSheet.NotAProduct
        is SheetModel.RateLimited -> ScannerSheet.RateLimited(target.display, secondsLeft)
        is SheetModel.Failed -> ScannerSheet.Failed(target.display)
    }
