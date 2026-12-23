package us.projectplanner.android.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Review of #353 (4): a stored logo or photo is decoded at a reduced size for its box ([remotePhotoSampleSize]), never at
 * full size, so an allowed 8000 × 4000 PNG does not run the phone out of memory on Company details or the hub.
 */
class RemotePhotoSampleTest {
    @Test fun aHugeLogoFittedInItsBoxIsDecodedSmall() {
        // Company details' 72-point preview at 3x: 216 px. 8000 × 4000 → sample 32 → 250 × 125 (the longer side fills it).
        val sample = remotePhotoSampleSize(8000, 4000, 216, crop = false)
        assertEquals(32, sample)
        assertEquals(250, 8000 / sample)
    }

    @Test fun aCroppedPhotoKeepsItsShorterSideAtLeastTheBox() {
        // A 64-point avatar at 3x: 192 px. 4000 × 3000 → sample 8 → 500 × 375 (the shorter side fills it).
        assertEquals(8, remotePhotoSampleSize(4000, 3000, 192, crop = true))
        assertEquals(375, 3000 / 8)
    }

    @Test fun aSmallPictureIsNotSampled() {
        assertEquals(1, remotePhotoSampleSize(180, 120, 216, crop = false))
        assertEquals(1, remotePhotoSampleSize(0, 0, 216, crop = true))
    }
}
