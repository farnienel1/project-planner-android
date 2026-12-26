package us.projectplanner.android.ui.site

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.data.HsIssueView
import us.projectplanner.android.data.HsSignerView
import us.projectplanner.android.data.IssueRemoveOutcome

/** The sign-off tracking page (parity A54, iOS `HSTrackIssueView`): who signed, who is awaiting, and the initials. */
class HealthSafetyTrackingTest {
    private val signers = listOf(
        HsSignerView("u1", "Sam Site", "Electrician", signed = true, signedText = "1 Dec 2026"),
        HsSignerView("u2", "Jo Bloggs", "Plumber", signed = false, signedText = null),
        HsSignerView("u3", "ana", "—", signed = true, signedText = "2 Dec 2026"),
    )
    private val issue = HsIssueView("I1", "Ladders", null, null, false, null, null, null, null, "awaiting", 3, signers = signers)

    @Test fun signersSplitBySignedInTheReadersOrder() {
        val (signed, awaiting) = signerGroups(issue)
        assertEquals(listOf("u1", "u3"), signed.map { it.userId })
        assertEquals(listOf("u2"), awaiting.map { it.userId })
    }

    /** A removal that removed nothing (another phone took it off first) is worded, never silent; Saved says nothing. */
    @Test fun aRemovalThatRemovedNothingIsWorded() {
        assertEquals(IssueRemoveOutcome.NothingToRemove, removeOutcomeToWord(IssueRemoveOutcome.NothingToRemove))
        assertEquals(IssueRemoveOutcome.RulesUnavailable, removeOutcomeToWord(IssueRemoveOutcome.RulesUnavailable))
        assertEquals(IssueRemoveOutcome.Failed("x"), removeOutcomeToWord(IssueRemoveOutcome.Failed("x")))
        assertNull(removeOutcomeToWord(IssueRemoveOutcome.Saved))
    }

    @Test fun nobodyYet() {
        val (signed, awaiting) = signerGroups(issue.copy(signers = emptyList()))
        assertEquals(emptyList<HsSignerView>(), signed)
        assertEquals(emptyList<HsSignerView>(), awaiting)
    }

    @Test fun initialsAreTheFirstTwoWords() {
        assertEquals("SS", initials("Sam Site"))
        assertEquals("JB", initials("Jo  Bloggs Junior"))
        assertEquals("A", initials("ana"))
        assertEquals("", initials(""))
    }
}
