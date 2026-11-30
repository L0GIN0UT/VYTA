package app.vyta.shared.scanner

/**
 * Where the camera permission stands, as the scanner screen needs to react to it. Android does not say "never
 * asked" and "asked and refused for good" apart (both report no rationale), which is why [asked] is stored by the
 * app and passed in.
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
     * @param asked the system dialog was shown at least once on this phone
     * @param shouldShowRationale the system's answer: it will show the dialog again
     */
    fun resolve(
        hasCamera: Boolean,
        granted: Boolean,
        asked: Boolean,
        shouldShowRationale: Boolean,
    ): CameraAccess =
        when {
            !hasCamera -> CameraAccess.NO_CAMERA
            granted -> CameraAccess.GRANTED
            shouldShowRationale -> CameraAccess.DENIED
            !asked -> CameraAccess.NEEDS_REQUEST
            else -> CameraAccess.PERMANENTLY_DENIED
        }
}
