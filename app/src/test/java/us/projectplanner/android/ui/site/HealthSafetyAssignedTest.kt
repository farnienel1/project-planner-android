package us.projectplanner.android.ui.site

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.data.HealthSafetyPage
import us.projectplanner.android.data.HsIssueView
import us.projectplanner.android.data.HsSignatureView
import us.projectplanner.android.data.OwnSignatureRow
import us.projectplanner.android.data.SiteJob
import us.projectplanner.android.data.ToolboxSignRequest

/**
 * A manager or admin who is a signer (parity A54, iOS `myAssignedIssueEntries` / `assignedTalkCard` on Tracking and
 * `HSSignOffHero`): which talks are theirs, how many show before "See all", and the hero's percentage.
 */
class HealthSafetyAssignedTest {
    private val mine = HsSignatureView("S", "admin", signed = false, signedAtMs = null, signedText = null, imageBase64 = null, pendingSync = false)
    private fun issue(id: String, own: HsSignatureView?) = HsIssueView(id, "Talk $id", null, null, false, null, null, null, null, "awaiting", 2, mine = own)

    private val page = HealthSafetyPage(
        SiteJob("p1", "projects", "P1", "High Street"), operativeMode = false,
        issues = listOf(issue("I1", mine), issue("I2", null), issue("I3", mine), issue("I4", mine), issue("I5", mine)),
        rams = emptyList(), others = emptyList(),
    )

    @Test fun onlyTalksIssuedToThePersonInTheReadersOrder() {
        assertEquals(listOf("I1", "I3", "I4", "I5"), assignedTalks(page).map { it.id })
    }

    @Test fun threeShowUntilSeeAll() {
        val talks = assignedTalks(page)
        assertEquals(listOf("I1", "I3", "I4"), assignedShown(talks, showAll = false).map { it.id })
        assertEquals(listOf("I1", "I3", "I4", "I5"), assignedShown(talks, showAll = true).map { it.id })
    }

    @Test fun aManagerWithNothingIssuedToThemHasNoList() {
        assertEquals(emptyList<HsIssueView>(), assignedTalks(page.copy(issues = listOf(issue("I2", null)))))
    }

    /** Known issue #1595: under an old and a new login both rows are signed, or the talk never finishes. */
    @Test fun everyRowOfTheirsIsAskedToBeSigned() {
        val old = OwnSignatureRow("S-old", "admin-old")
        assertEquals(
            ToolboxSignRequest("p1", true, "I1", "S", "admin", "ink", listOf(old)),
            signRequest("p1", "smallWorks", issue("I1", mine.copy(others = listOf(old))), "ink"),
        )
        assertNull(signRequest("p1", "projects", issue("I2", null), "ink"))
    }

    @Test fun thePercentageIsCutAsTheIphones() {
        assertEquals(0, signOffPercent(0, 0))
        assertEquals(66, signOffPercent(2, 3))
        assertEquals(99, signOffPercent(199, 200))
        assertEquals(100, signOffPercent(3, 3))
    }
}
