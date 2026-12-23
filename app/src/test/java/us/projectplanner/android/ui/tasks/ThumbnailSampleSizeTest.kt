package us.projectplanner.android.ui.tasks

import org.junit.Assert.assertEquals
import org.junit.Test

/** Proof photo thumbnails are decoded small (review of #338), never below the tile's size. */
class ThumbnailSampleSizeTest {
    @Test
    fun aCameraPhotoIsSampledDownButStaysAtLeastTheTilesSize() {
        // 4032 x 3024 for a 270 px tile side: 3024 / 8 = 378 ≥ 270, 3024 / 16 = 189 < 270.
        assertEquals(8, thumbnailSampleSize(4032, 3024, 270))
    }

    @Test
    fun aSmallPhotoIsNotSampled() {
        assertEquals(1, thumbnailSampleSize(300, 200, 270))
        assertEquals(1, thumbnailSampleSize(0, 0, 270))
    }
}
