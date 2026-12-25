package us.projectplanner.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.rulebook.BookingSaveOutcomeText

/** [LateRefusals]: what waits to be said as "Change not saved", why, and to whom. */
class LateRefusalsTest {
    private val noAccess = LateReason.Words("You don't have permission", about = "Acme Ltd")

    @Test fun aSaveRefusedAfterItsPageWasLeftIsSaidOnlyToWhoeverAskedForIt() {
        var signedIn: String? = "u1"
        val refusals = LateRefusals(signedInUid = { signedIn })
        refusals.refusedFor("u1", noAccess)
        assertEquals(listOf(noAccess), refusals.pending.value)
        refusals.shown()
        signedIn = "u2"
        refusals.refusedFor("u1", noAccess)
        signedIn = null
        refusals.refusedFor("u1")
        assertEquals(emptyList<LateReason>(), refusals.pending.value)
    }

    @Test fun eachReasonIsSaidOnceAndOneAtATime() {
        val refusals = LateRefusals()
        refusals.refused()
        refusals.refusedFor("u1", noAccess)
        refusals.refused()
        assertEquals("two bookings refused late are one message, as before", listOf(LateReason.Booking, noAccess), refusals.pending.value)
        refusals.told(LateReason.Booking)
        assertEquals("the one that was not read yet stays", listOf(noAccess), refusals.pending.value)
        refusals.told(noAccess)
        assertEquals(emptyList<LateReason>(), refusals.pending.value)
        refusals.refusedFor("u1", noAccess)
        assertEquals("the same refused again later is said again", listOf(noAccess), refusals.pending.value)
    }

    @Test fun aBookingSaveIsSaidInTheWordsItsPageWouldHaveShown() {
        fun ended(kind: String, rules: Boolean = false) =
            BookingSaveOutcome.Finished(BookingSaveOutcomeText(kind, "Title $kind", "Message $kind", clearsSelection = false, closesScreen = false), rules).lateReason()
        assertEquals(LateReason.Words("Message notSaved"), ended(BookingSaveOutcomeText.NOT_SAVED))
        assertEquals("part of it was saved", LateReason.Words("Message savedWithProblem", "Title savedWithProblem"), ended(BookingSaveOutcomeText.SAVED_WITH_PROBLEM))
        assertEquals(LateReason.NoRules(), ended(BookingSaveOutcomeText.NOT_SAVED, rules = true))
        assertEquals(LateReason.NoRules(), BookingSaveOutcome.RulesUnavailable.lateReason())
        assertEquals(LateReason.NoRules(), BookingSaveOutcome.Unworded.lateReason())
        for (kind in listOf(BookingSaveOutcomeText.CONFIRMED, BookingSaveOutcomeText.PENDING_SYNC, BookingSaveOutcomeText.NOTHING_TO_SAVE)) assertNull(kind, ended(kind))
    }
}
