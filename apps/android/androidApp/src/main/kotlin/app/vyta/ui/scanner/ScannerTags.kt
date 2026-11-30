package app.vyta.ui.scanner

/** Test tags of the scanner; tests look nodes up by these or by resource text, never by literal Russian. */
object ScannerTags {
    const val SCREEN = "scanner_screen"
    const val CAMERA = "scanner_camera"
    const val VIEWFINDER = "scanner_viewfinder"
    const val CLOSE = "scanner_close"
    const val TORCH = "scanner_torch"
    const val OFFLINE = "scanner_offline"
    const val MANUAL_BUTTON = "scanner_manual_button"

    const val SHEET = "scanner_sheet"
    const val SHEET_PRIMARY = "scanner_sheet_primary"
    const val SHEET_SECONDARY = "scanner_sheet_secondary"
    const val SHEET_FOUND = "scanner_sheet_found"
    const val SHEET_DETAILS = "scanner_sheet_details"
    const val SHEET_NOT_FOUND = "scanner_sheet_not_found"
    const val SHEET_LOOKING = "scanner_sheet_looking"
    const val SHEET_REVIEW = "scanner_sheet_review"
    const val SHEET_DEFERRED = "scanner_sheet_deferred"
    const val SHEET_NOT_PRODUCT = "scanner_sheet_not_product"
    const val SHEET_RATE_LIMITED = "scanner_sheet_rate_limited"
    const val SHEET_FAILED = "scanner_sheet_failed"

    const val STATUS_PERMISSION = "scanner_status_permission"
    const val STATUS_SETTINGS = "scanner_status_settings"
    const val STATUS_NO_CAMERA = "scanner_status_no_camera"
    const val STATUS_CAMERA_ERROR = "scanner_status_camera_error"
    const val STATUS_PRIMARY = "scanner_status_primary"
    const val STATUS_MANUAL = "scanner_status_manual"

    const val MANUAL_SCREEN = "scanner_manual_screen"
    const val MANUAL_FIELD = "scanner_manual_field"
    const val MANUAL_FIND = "scanner_manual_find"
    const val MANUAL_BACK = "scanner_manual_back"
}
