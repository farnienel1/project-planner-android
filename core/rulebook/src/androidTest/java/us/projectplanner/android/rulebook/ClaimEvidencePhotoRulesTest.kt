package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** The claim evidence photo wrappers against the real packed rulebook (RULEBOOK 1.134.0 §26). */
@RunWith(AndroidJUnit4::class)
class ClaimEvidencePhotoRulesTest {
    private val engine get() = TestEngine.engine

    @Test fun theStampIsTheMomentInTheOrganisationsZone() = runTest {
        // 2026-12-21T14:05:00Z, and a summer moment.
        assertEquals("21 Dec 2026, 14:05", engine.claimEvidencePhotoStampText(1_797_861_900_000, "Europe/London"))
        assertEquals("21 Dec 2026, 09:05", engine.claimEvidencePhotoStampText(1_797_861_900_000, "America/New_York"))
    }

    @Test fun theEncodingsStartAt2560AndNeverEnlarge() = runTest {
        val big = answered(engine.claimEvidencePhotoEncodeAttempts(4000, 3000))
        assertEquals(listOf(0.85, 0.6, 0.45, 0.3, 0.2, 0.12).map { ClaimEvidencePhotoAttempt(2560, it) }, big.take(6))
        assertEquals(1920, big[6].longEdge)
        assertEquals(800, answered(engine.claimEvidencePhotoEncodeAttempts(600, 800)).first().longEdge)
    }

    @Test fun theStampGrowsWithThePhoto() = runTest {
        assertEquals(mapOf(2560 to 2.0, 1280 to 1.0, 480 to 1.0), engine.claimEvidencePhotoStampScales(listOf(2560, 1280, 480)))
        assertEquals(2_621_440L, engine.claimEvidencePhotoTargetBytes())
    }
}
