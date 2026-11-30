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
        if (imageWidth <= 0 || imageHeight <= 0 || viewWidth <= 0 || viewHeight <= 0) return whole
        if (frame.width <= 0 || frame.height <= 0) return whole
        val sideways = rotationDegrees == QUARTER || rotationDegrees == THREE_QUARTERS
        val uprightWidth = if (sideways) imageHeight else imageWidth
        val uprightHeight = if (sideways) imageWidth else imageHeight
        val scale = max(viewWidth.toDouble() / uprightWidth, viewHeight.toDouble() / uprightHeight)
        val offsetX = (viewWidth - uprightWidth * scale) / 2
        val offsetY = (viewHeight - uprightHeight * scale) / 2
        val marginX = frame.width * MARGIN
        val marginY = frame.height * MARGIN
        val left = (frame.left - marginX - offsetX) / scale
        val top = (frame.top - marginY - offsetY) / scale
        val right = (frame.right + marginX - offsetX) / scale
        val bottom = (frame.bottom + marginY - offsetY) / scale
        val rect = toSensor(left, top, right, bottom, rotationDegrees, imageWidth, imageHeight)
        return clamp(rect, imageWidth, imageHeight) ?: whole
    }

    /** Maps an upright rectangle back to the delivered image (inverse of the rotation that makes it upright). */
    @Suppress("LongParameterList") // the four sides and the image size
    private fun toSensor(
        left: Double,
        top: Double,
        right: Double,
        bottom: Double,
        rotation: Int,
        width: Int,
        height: Int,
    ): DoubleArray =
        when (rotation) {
            QUARTER -> doubleArrayOf(top, height - right, bottom, height - left)
            HALF_TURN -> doubleArrayOf(width - right, height - bottom, width - left, height - top)
            THREE_QUARTERS -> doubleArrayOf(width - bottom, left, width - top, right)
            else -> doubleArrayOf(left, top, right, bottom)
        }

    private fun clamp(sides: DoubleArray, width: Int, height: Int): PixelRect? {
        val left = max(0, floor(sides[0]).toInt())
        val top = max(0, floor(sides[1]).toInt())
        val right = min(width, ceil(sides[2]).toInt())
        val bottom = min(height, ceil(sides[3]).toInt())
        return PixelRect(left, top, right, bottom).takeIf { it.width > 0 && it.height > 0 }
    }
}
