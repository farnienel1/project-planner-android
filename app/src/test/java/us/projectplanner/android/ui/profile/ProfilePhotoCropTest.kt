package us.projectplanner.android.ui.profile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The square of a profile photo (iOS's picker with `allowsEditing`): always full, and cut where the person put it. */
class ProfilePhotoCropTest {
    private val wide = PhotoFraming.centred(400, 200, frame = 100f)

    @Test fun aNewPhotoGivesItsMiddle() {
        assertEquals(Triple(100, 0, 200), wide.square.pixels(400, 200))
        // The same square of the photo at another size (the preview is smaller than what is sent).
        assertEquals(Triple(200, 0, 400), wide.square.pixels(800, 400))
    }

    @Test fun movingStopsAtThePhotosEdge() {
        assertEquals(Triple(0, 0, 200), wide.moved(500f, 40f, 1f, 50f, 50f).square.pixels(400, 200))
        assertEquals(Triple(200, 0, 200), wide.moved(-500f, -40f, 1f, 50f, 50f).square.pixels(400, 200))
    }

    @Test fun zoomingKeepsThePointUnderTheFingersAndNeverGoesBelowFull() {
        val closer = wide.moved(0f, 0f, 2f, 50f, 50f)
        assertEquals(Triple(150, 50, 100), closer.square.pixels(400, 200))
        assertEquals("pinched back past full: full again", 1f, closer.moved(0f, 0f, 0.1f, 50f, 50f).zoom)
        assertEquals(PhotoFraming.MAX_ZOOM, wide.moved(0f, 0f, 100f, 50f, 50f).zoom)
    }

    @Test fun theSquareIsAlwaysInsideThePicture() {
        for (square in listOf(PhotoSquare(0.99f, 0.99f, 1f), PhotoSquare(-0.1f, -0.1f, 0f), wide.square)) {
            val (left, top, side) = square.pixels(33, 21)
            assertTrue("$square", left >= 0 && top >= 0 && side >= 1 && left + side <= 33 && top + side <= 21)
        }
    }
}
