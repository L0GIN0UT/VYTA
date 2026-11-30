package app.vyta.shared.scanner

/**
 * Where the camera permission stands, as the scanner screen needs to react to it. Android does not say "never
 * asked" and "refused for good" apart (both report no rationale), so the app remembers the outcome of the last
 * request ([CameraAccessPolicy]).
 */
enum class CameraAccess {
    /** Nothing is known yet: the screen has not reported the device state. */
    CHECKING,

    /** The device has no camera: manual code entry only. */
    NO_CAMERA,

    /** First visit: the system dialog is shown right away. */
    NEEDS_REQUEST,

    /** The system dialog is on screen. */
    REQUESTING,

    GRANTED,

    /** Refused, but the system will ask again: an explanation and "Разрешить". */
    DENIED,

    /** Refused for good: only the app settings can switch it on ("Открыть настройки"). */
    PERMANENTLY_DENIED,
}

object CameraAccessPolicy {
    /**
     * @param deniedWithoutRationale the last request ended refused with no rationale (remembered, cleared on a grant).
     *   Both "don't ask again" and a dialog dismissed by a tap outside look like this, so it alone only leads to
     *   [CameraAccess.DENIED] ("Разрешить"); a one-time grant that expired leaves it cleared and simply asks again.
     * @param shouldShowRationale the system's answer: it will show the dialog again
     * @param settingsOnly asking again after a refusal showed no dialog: the app settings are the only way
     */
    fun resolve(
        hasCamera: Boolean,
        granted: Boolean,
        deniedWithoutRationale: Boolean,
        shouldShowRationale: Boolean,
        settingsOnly: Boolean = false,
    ): CameraAccess =
        when {
            !hasCamera -> CameraAccess.NO_CAMERA
            granted -> CameraAccess.GRANTED
            shouldShowRationale -> CameraAccess.DENIED
            deniedWithoutRationale && settingsOnly -> CameraAccess.PERMANENTLY_DENIED
            deniedWithoutRationale -> CameraAccess.DENIED
            else -> CameraAccess.NEEDS_REQUEST
        }
}
