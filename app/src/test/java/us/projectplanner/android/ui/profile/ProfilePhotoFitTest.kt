package us.projectplanner.android.ui.profile

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [ProfilePhotoFit] tries the qualities and sizes in iOS `jpegDataFittingUploadLimit`'s order and stops at the first
 * JPEG under the target. The "encoder" here returns a size from the try's quality and edge, so only the order is tested.
 */
class ProfilePhotoFitTest {
    private val cap = 2L * 1024 * 1024
    private val tries = mutableListOf<Pair<Int?, Int>>()

    private fun encoder(size: (Int?, Int) -> Int?): (Int?, Int) -> ByteArray? = { edge, quality ->
        tries += edge to quality
        size(edge, quality)?.let { ByteArray(it) }
    }

    @Test fun aSmallPhotoIsTheFirstTryAtQuality82() {
        val result = ProfilePhotoFit.fit(2000, cap, OTHER_PHOTO_REDRAW, encoder { _, _ -> 1000 })
        assertTrue(result is ProfilePhotoFit.Result.Fits)
        assertEquals(listOf<Pair<Int?, Int>>(null to 82), tries)
    }

    @Test fun lowerQualitiesComeBeforeSmallerSizes() {
        val result = ProfilePhotoFit.fit(2560, cap, OTHER_PHOTO_REDRAW, encoder { edge, q -> if (edge == null && q == 30) 2_000_000 else 3_000_000 })
        assertTrue(result is ProfilePhotoFit.Result.Fits)
        assertEquals(listOf<Pair<Int?, Int>>(null to 82, null to 60, null to 45, null to 30), tries)
    }

    @Test fun thenEachSmallerSizeWithEveryQuality() {
        // 2560 × 0.75 = 1920 is the first smaller size; it fits at quality 45.
        ProfilePhotoFit.fit(2560, cap, OTHER_PHOTO_REDRAW, encoder { edge, q -> if (edge == 1920 && q == 45) 100 else 3_000_000 })
        assertEquals(6 + 3, tries.size)
        assertEquals(1920 to 45, tries.last())
    }

    @Test fun theSizesShrinkBy0point7AndStopUnder480() {
        ProfilePhotoFit.fit(2560, cap, OTHER_PHOTO_REDRAW, encoder { _, _ -> 3_000_000 })
        val edges = tries.mapNotNull { it.first }.distinct()
        // 1920, 1344, 940, 658; the next (460) is under 480.
        assertEquals(listOf(1920, 1344, 940, 658), edges)
    }

    @Test fun nothingUnderTheCapIsTooLargeAndATryUnderTheTargetIsUsed() {
        val small = 1_000
        val result = ProfilePhotoFit.fit(600, 500, OTHER_PHOTO_REDRAW, encoder { edge, q -> if (edge == null && q == 12) small else 2_000 })
        // Target is min(500, 2.5 MB) = 500: nothing fits it; the smallest (1000) is over the 500 cap too.
        assertEquals(ProfilePhotoFit.Result.TooLarge, result)
        tries.clear()
        val fits = ProfilePhotoFit.fit(600, 1_500, OTHER_PHOTO_REDRAW, encoder { edge, q -> if (edge == null && q == 12) small else 2_000 })
        // Target 1500 > 1000, so the q12 try fits directly.
        assertArrayEquals(ByteArray(small), (fits as ProfilePhotoFit.Result.Fits).bytes)
    }

    @Test fun overTheTargetButUnderTheCapTheSmallestTryIsUsed() {
        // Cap 3 MB, target 2.5 MB (iOS photoTargetBytes): no try is under 2.5 MB, the smallest (2.55 MB) is used.
        val result = ProfilePhotoFit.fit(2560, 3_000_000, OTHER_PHOTO_REDRAW, encoder { edge, q -> if (edge == 658 && q == 12) 2_550_000 else 2_700_000 })
        assertEquals(2_550_000, (result as ProfilePhotoFit.Result.Fits).bytes.size)
    }

    @Test fun nothingEncodedIsAProcessFailure() {
        assertEquals(ProfilePhotoFit.Result.EncodeFailed, ProfilePhotoFit.fit(2560, cap, OTHER_PHOTO_REDRAW, encoder { _, _ -> null }))
    }
}
