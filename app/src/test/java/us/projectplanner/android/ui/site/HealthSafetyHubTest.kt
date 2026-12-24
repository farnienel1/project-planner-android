package us.projectplanner.android.ui.site

import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.R
import us.projectplanner.android.data.HealthSafetyPage
import us.projectplanner.android.data.HsIssueView
import us.projectplanner.android.data.HsRamsView
import us.projectplanner.android.data.HsScheduledTalk
import us.projectplanner.android.data.HsScheduledTalks
import us.projectplanner.android.data.SiteJob

/** The Hub's figures (parity A54, iOS `managerHub`'s `HSStatTile`s): counts of the reader's rows and where each opens. */
class HealthSafetyHubTest {
    private fun issue(id: String) = HsIssueView(id, "Talk $id", null, null, false, null, null, null, null, "awaiting", 2)
    private val rams = HsRamsView("R1", "Roof RAMS", "Roofing", "1", "live", null, null, null, null)

    @Test fun talksAwaitingAndRams() {
        val page = HealthSafetyPage(
            SiteJob("p1", "projects", "P1", "High Street"), operativeMode = false,
            issues = listOf(issue("I1"), issue("I2")), rams = listOf(rams, rams.copy(id = "R2"), rams.copy(id = "R3")), others = emptyList(),
            pendingSignatures = 4,
            scheduled = HsScheduledTalks("Scheduled Toolbox Talks", "", listOf(HsScheduledTalk(issue("I9"), "Ladders", "Scheduled for 17 Dec 2026, 08:00", "3 recipients"))),
        )
        assertEquals(
            listOf(
                HubStat("issued", 2, R.string.hs_talks_issued, "tracking"),
                HubStat("awaiting", 4, R.string.hs_awaiting_signatures, "tracking"),
                HubStat("rams", 3, R.string.hs_rams_documents, "rams"),
                HubStat("scheduled", 1, R.string.tbi_scheduled_talks, "scheduled"),
            ),
            hubStats(page),
        )
    }

    @Test fun anEmptyJobShowsNoughts() {
        val page = HealthSafetyPage(SiteJob("p1", "projects", "P1", "High Street"), false, emptyList(), emptyList(), emptyList())
        assertEquals(listOf(0, 0, 0, 0), hubStats(page).map { it.value })
    }
}
