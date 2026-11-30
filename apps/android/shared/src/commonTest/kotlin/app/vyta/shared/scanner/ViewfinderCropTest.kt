package app.vyta.shared.scanner

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ViewfinderCropTest {
    // A 1280x720 image shown upright in a 720x1280 view (rotation 90): the view is the image turned, scale 1.
    private val frame = PixelRect(100, 400, 620, 600)

    @Test
    fun anUprightImageMapsTheFrameStraightThroughTheCentreCrop() {
        // 1280x720 image in a 640x360 view: scale 0.5, nothing cropped.
        val region = ViewfinderCrop.region(1280, 720, 0, 640, 360, PixelRect(160, 90, 480, 270))
        // Frame is 320x180 view px; with 10% margin on each side and 2 image px per view px.
        assertEquals(PixelRect(256, 144, 1024, 576), region)
    }

    @Test
    fun aSidewaysImageIsMappedBackToSensorCoordinates() {
        val region = ViewfinderCrop.region(1280, 720, 90, 720, 1280, frame)
        // Upright (720x1280) point (ux, uy) is sensor (uy, 720 - ux): the wide frame becomes tall, and the other way.
        assertEquals(PixelRect(380, 48, 620, 672), region)
    }

    @Test
    fun anImageTurnedTwoSeventyDegreesIsMappedBackExactly() {
        // Upright 720x1280: sensor (x, y) = (width - uy, ux) with width 1280. The frame 520x200 gets 52/20 px margins.
        val region = ViewfinderCrop.region(1280, 720, 270, 720, 1280, frame)
        // upright left 48, top 380, right 672, bottom 620 -> x from 1280 - 620 to 1280 - 380, y from 48 to 672.
        assertEquals(PixelRect(660, 48, 900, 672), region)
    }

    @Test
    fun anUpsideDownImageIsMappedBackExactly() {
        val region = ViewfinderCrop.region(1280, 720, 180, 1280, 720, PixelRect(160, 90, 480, 270))
        // Scale 1: upright (128, 72)..(512, 288) with the margins; turned half a turn in 1280x720.
        assertEquals(PixelRect(768, 432, 1152, 648), region)
    }

    @Test
    fun theViewIsCentreCroppedSoTheOffsetIsAccountedFor() {
        // 1280x720 upright in a 720x720 view: scale 1, 280 px cut off each side horizontally.
        val region = ViewfinderCrop.region(1280, 720, 0, 720, 720, PixelRect(200, 200, 520, 520))
        // Frame 320x320 + 32 margin each side; left = 200 - 32 + 280 = 448.
        assertEquals(PixelRect(448, 168, 832, 552), region)
    }

    @Test
    fun theRegionNeverLeavesTheImage() {
        val region = ViewfinderCrop.region(1280, 720, 0, 640, 360, PixelRect(-50, -50, 700, 400))
        assertEquals(PixelRect(0, 0, 1280, 720), region)
    }

    @Test
    fun nonsenseInputsReadTheWholeImage() {
        val whole = PixelRect(0, 0, 1280, 720)
        assertEquals(whole, ViewfinderCrop.region(1280, 720, 0, 0, 0, frame))
        assertEquals(whole, ViewfinderCrop.region(1280, 720, 0, 640, 360, PixelRect(10, 10, 10, 10)))
        assertEquals(PixelRect(0, 0, 0, 0), ViewfinderCrop.region(0, 0, 0, 640, 360, frame))
    }

    @Test
    fun everyRotationGivesANonEmptyRegionInsideTheImage() {
        listOf(0, 90, 180, 270).forEach { rotation ->
            val region = ViewfinderCrop.region(1280, 720, rotation, 720, 1280, frame)
            assertTrue(region.width > 0 && region.height > 0, "rotation $rotation: $region")
            assertTrue(region.left >= 0 && region.top >= 0 && region.right <= 1280 && region.bottom <= 720, "$region")
        }
    }
}
