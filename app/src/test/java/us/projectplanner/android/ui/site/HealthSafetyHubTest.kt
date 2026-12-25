package us.projectplanner.android.ui.site

import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.R
import us.projectplanner.android.rulebook.HealthSafetyHubStats

/** The Hub's figures (parity A54, iOS `managerHub`'s `HSStatTile`s): counts of the reader's rows and where each opens. */
class HealthSafetyHubTest {
    /** The rulebook's own figures (`healthSafetyHubStats`), each on its tile and opening its page; nothing is counted here. */
    @Test fun talksAwaitingAndRams() {
        val stats = HealthSafetyHubStats(talksIssued = 2, scheduledTalks = 1, ramsDocuments = 3, signatureCount = 9, signedCount = 5, awaitingSignatures = 4)
        assertEquals(
            listOf(
                HubStat("issued", 2, R.string.hs_talks_issued, "tracking"),
                HubStat("awaiting", 4, R.string.hs_awaiting_signatures, "tracking"),
                HubStat("rams", 3, R.string.hs_rams_documents, "rams"),
                HubStat("scheduled", 1, R.string.tbi_scheduled_talks, "scheduled"),
            ),
            hubStats(stats),
        )
    }

    @Test fun anEmptyJobShowsNoughts() {
        assertEquals(listOf(0, 0, 0, 0), hubStats(HealthSafetyHubStats()).map { it.value })
    }
}
