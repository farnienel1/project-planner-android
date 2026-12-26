package us.projectplanner.android.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** When a person's pay-rate history counts as read: a new rate is saved only then. */
class RateHistoryReadTest {
    private fun read(fromCache: Boolean = false, failed: Int = 0, skipped: List<String> = emptyList()) =
        PlannedRows(emptyList(), fromCache = fromCache, failedSources = failed, skipped = skipped)

    @Test fun aHistoryOnlyUnderTheAccountThatWasRefusedIsNotAnEmptyOne() {
        assertFalse(historyRead(read(skipped = listOf("o2")), found = false))
        assertTrue("their own rates were read", historyRead(read(skipped = listOf("o2")), found = true))
    }

    @Test fun onlyTheServersWholeAnswerCounts() {
        assertTrue("nobody set a rate yet", historyRead(read(), found = false))
        assertFalse(historyRead(read(fromCache = true), found = true))
        assertFalse(historyRead(read(failed = 1), found = true))
    }
}
