package app.vyta.shared.scanner

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** A rectangle in pixels; [right] and [bottom] are exclusive. */
data class PixelRect(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
}

/**
 * Where the on-screen viewfinder frame lies in the camera image, so only that part is decoded (faster, and a code
 * beside the frame is not read by accident). Pure geometry; the preview fills the view (centre crop).
 */
object ViewfinderCrop {
    /** Extra room around the frame, as a share of its size, so a code on the edge of the frame still reads. */
    private const val MARGIN = 0.1

    private const val QUARTER = 90
    private const val HALF_TURN = 180
    private const val THREE_QUARTERS = 270

    /**
     * @param imageWidth width of the camera image as delivered (sensor orientation)
     * @param imageHeight height of the camera image as delivered
     * @param rotationDegrees clockwise rotation that makes the image upright (0, 90, 180 or 270)
     * @param viewWidth width of the preview view in pixels
     * @param viewHeight height of the preview view in pixels
     * @param frame the viewfinder frame in view pixels
     * @return the region of the delivered image, clamped to it; the whole image when the inputs make no sense
     */
    @Suppress("LongParameterList") // plain geometry inputs
    fun region(
        imageWidth: Int,
        imageHeight: Int,
        rotationDegrees: Int,
        viewWidth: Int,
        viewHeight: Int,
        frame: PixelRect,
    ): PixelRect {
        val whole = PixelRect(0, 0, imageWidth, imageHeight)
        val sizes = listOf(imageWidth, imageHeight, viewWidth, viewHeight, frame.width, frame.height)
        if (sizes.any { it <= 0 }) return whole
        val sideways = rotationDegrees == QUARTER || rotationDegrees == THREE_QUARTERS
        val uprightWidth = if (sideways) imageHeight else imageWidth
        val uprightHeight = if (sideways) imageWidth else imageHeight
        val scale = max(viewWidth.toDouble() / uprightWidth, viewHeight.toDouble() / uprightHeight)
        val offsetX = (viewWidth - uprightWidth * scale) / 2
        val offsetY = (viewHeight - uprightHeight * scale) / 2
        val marginX = frame.width * MARGIN
        val marginY = frame.height * MARGIN
        val upright =
            Sides(
                left = (frame.left - marginX - offsetX) / scale,
                top = (frame.top - marginY - offsetY) / scale,
                right = (frame.right + marginX - offsetX) / scale,
                bottom = (frame.bottom + marginY - offsetY) / scale,
            )
        return clamp(toSensor(upright, rotationDegrees, imageWidth, imageHeight), imageWidth, imageHeight) ?: whole
    }

    private class Sides(
        val left: Double,
        val top: Double,
        val right: Double,
        val bottom: Double,
    )

    /** Maps an upright rectangle back to the delivered image (inverse of the rotation that makes it upright). */
    private fun toSensor(
        s: Sides,
        rotation: Int,
        width: Int,
        height: Int,
    ): Sides =
        when (rotation) {
            QUARTER -> Sides(s.top, height - s.right, s.bottom, height - s.left)
            HALF_TURN -> Sides(width - s.right, height - s.bottom, width - s.left, height - s.top)
            THREE_QUARTERS -> Sides(width - s.bottom, s.left, width - s.top, s.right)
            else -> s
        }

    private fun clamp(
        sides: Sides,
        width: Int,
        height: Int,
    ): PixelRect? {
        val left = max(0, floor(sides.left).toInt())
        val top = max(0, floor(sides.top).toInt())
        val right = min(width, ceil(sides.right).toInt())
        val bottom = min(height, ceil(sides.bottom).toInt())
        return PixelRect(left, top, right, bottom).takeIf { it.width > 0 && it.height > 0 }
    }
}
