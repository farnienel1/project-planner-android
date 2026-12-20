package us.projectplanner.android.ui.site

import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.data.HealthSafetyPage
import us.projectplanner.android.data.HsIssueView
import us.projectplanner.android.data.HsSignatureView
import us.projectplanner.android.data.PendingSignature
import us.projectplanner.android.data.SiteJob

/** "Will sync" stays only on the signatures this phone sent and the server has not confirmed (iOS `pendingSyncSignatureKeys`). */
class HealthSafetyUnconfirmedTest {
    private fun signed(id: String, pending: Boolean) = HsSignatureView(id, "u1", signed = true, signedAtMs = 1L, signedText = "1 Dec 2026", imageBase64 = null, pendingSync = pending)
    private fun issue(id: String, mine: HsSignatureView?) = HsIssueView(id, "Talk $id", null, null, false, null, null, null, null, "awaiting", 1, mine = mine)

    // The document holds an unconfirmed write, so the reader marks both signed talks.
    private val page = HealthSafetyPage(
        SiteJob("p1", "projects", "P1", "High Street"), true,
        listOf(issue("I1", signed("S1", true)), issue("I2", signed("S2", true)), issue("I3", null)),
        emptyList(), emptyList(),
    )

    @Test fun onlyTheSignatureThisPhoneSentStaysWaiting() {
        val shown = withUnconfirmed(page, setOf(PendingSignature("I2", "S2")))
        assertEquals(listOf(false, true, null), shown.issues.map { it.mine?.pendingSync })
    }

    @Test fun nothingSentNothingWaiting() {
        assertEquals(listOf(false, false, null), withUnconfirmed(page, emptySet()).issues.map { it.mine?.pendingSync })
    }

    @Test fun aConfirmedDocumentIsNeverWaiting() {
        val confirmed = page.copy(issues = page.issues.map { it.copy(mine = it.mine?.copy(pendingSync = false)) })
        assertEquals(listOf(false, false, null), withUnconfirmed(confirmed, setOf(PendingSignature("I1", "S1"))).issues.map { it.mine?.pendingSync })
    }
}
