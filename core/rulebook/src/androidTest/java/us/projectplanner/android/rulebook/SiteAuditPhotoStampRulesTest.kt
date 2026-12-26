package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** The date printed on a site audit photo, against the real packed rulebook (RULEBOOK 1.181.0 §29, P700). */
@RunWith(AndroidJUnit4::class)
class SiteAuditPhotoStampRulesTest {
    private val engine get() = TestEngine.engine

    @Test fun theDateIsTheMomentInTheCompanysZone() = runTest {
        // 2026-12-21T14:05:00Z.
        assertEquals("21 Dec 2026, 14:05", engine.siteAuditPhotoStampText(1_797_861_900_000, "Europe/London"))
        assertEquals("22 Dec 2026, 01:05", engine.siteAuditPhotoStampText(1_797_861_900_000, "Australia/Sydney"))
        // 2026-07-01T23:30:00Z: summer time, so the next day in London.
        assertEquals("2 Jul 2026, 00:30", engine.siteAuditPhotoStampText(1_782_948_600_000, "Europe/London"))
    }

    @Test fun eachMomentOfAListHasItsOwnWords() = runTest {
        assertEquals(listOf("21 Dec 2026, 14:05", "2 Jul 2026, 00:30"), engine.siteAuditPhotoStampTexts(listOf(1_797_861_900_000, 1_782_948_600_000), "Europe/London"))
        assertEquals(emptyList<String>(), engine.siteAuditPhotoStampTexts(emptyList(), "Europe/London"))
    }
}
