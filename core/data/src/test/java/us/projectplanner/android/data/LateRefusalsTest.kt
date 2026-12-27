package us.projectplanner.android.data

import us.projectplanner.android.data.write.CannedEngine
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.rulebook.BookingSaveOutcomeText
import kotlinx.serialization.json.JsonObject

/** [LateRefusals]: what waits to be said as "Change not saved", why, and to whom. */
class LateRefusalsTest {
    private val noAccess = LateReason.Words("You don't have permission", about = "Acme Ltd")
    private val session = Session("u1", null, "orgA", "Acme", "Europe/London", "manager", JsonObject(emptyMap()), JsonObject(emptyMap()))

    @Test fun aSaveRefusedAfterItsPageWasLeftIsSaidOnlyToWhoeverAskedForIt() {
        var signedIn: String? = "u1"
        val refusals = LateRefusals(signedInUid = { signedIn })
        refusals.refusedFor(session, noAccess)
        assertEquals(listOf(noAccess), refusals.pending.value)
        refusals.shown()
        signedIn = "u2"
        refusals.refusedFor(session, noAccess)
        signedIn = null
        refusals.refusedFor(session)
        assertEquals(emptyList<LateReason>(), refusals.pending.value)
    }

    /** Another company opened meanwhile: it names the first one's people and jobs. */
    @Test fun aSaveRefusedAfterAnotherCompanyWasOpenedIsNotSaidThere() {
        var open: String? = "orgB"
        val refusals = LateRefusals(signedInUid = { "u1" }, openOrganizationId = { open })
        refusals.refusedFor(session, noAccess)
        assertEquals(emptyList<LateReason>(), refusals.pending.value)
        // Its own company; and none open yet, as while a changed access opens it afresh.
        for (now in listOf(" orgA ", null)) {
            open = now
            refusals.refusedFor(session, noAccess)
            assertEquals("$now", listOf(noAccess), refusals.pending.value)
            refusals.shown()
        }
    }

    /** Refused while one company closes and the next one opens: not said in the next one. */
    @Test fun whatWaitedWhileNoCompanyWasOpenIsNotSaidInAnotherOne() {
        val refusals = LateRefusals(signedInUid = { "u1" }, openOrganizationId = { null })
        refusals.refused()
        refusals.refusedFor(session, noAccess)
        refusals.opened("orgA")
        assertEquals("its own company", listOf(LateReason.Booking, noAccess), refusals.pending.value)
        refusals.opened("orgB")
        assertEquals("the rulebook's own words name nobody", listOf(LateReason.Booking), refusals.pending.value)
    }

    /** Refused with another company open: said once its own is opened again, and only once. */
    @Test fun whatWasRefusedInAnotherCompanyIsSaidWhenThatOneIsOpenedAgain() {
        var open = "orgB"
        val refusals = LateRefusals(signedInUid = { "u1" }, openOrganizationId = { open })
        fun openNow(id: String) { open = id; refusals.opened(id) }
        refusals.refusedFor(session, noAccess)
        refusals.refusedFor(session)
        openNow("orgC")
        assertEquals(emptyList<LateReason>(), refusals.pending.value)
        openNow("orgA")
        assertEquals(listOf(noAccess, LateReason.Booking), refusals.pending.value)
        // Not read yet, and the person goes on to the other company: it waits again.
        refusals.told(LateReason.Booking)
        openNow("orgB")
        assertEquals(emptyList<LateReason>(), refusals.pending.value)
        openNow("orgA")
        assertEquals(listOf(noAccess), refusals.pending.value)
        refusals.told(noAccess)
        openNow("orgB")
        openNow("orgA")
        assertEquals("said already", emptyList<LateReason>(), refusals.pending.value)
    }

    /** Somebody else signs in: what waited for one of the first person's companies is not theirs to read. */
    @Test fun whatWaitsForACompanyGoesWithThePerson() {
        val refusals = LateRefusals(signedInUid = { "u1" }, openOrganizationId = { "orgB" })
        refusals.refusedFor(session, noAccess)
        refusals.shown()
        refusals.opened("orgA")
        assertEquals(emptyList<LateReason>(), refusals.pending.value)
    }

    /** A sign-out nobody heard ([LateRefusals.shown] not called): the next person of the same company is told nothing of the first one's. */
    @Test fun whatWaitsIsSaidOnlyToThePersonWhoAskedForIt() {
        var signedIn = "u1"
        var open: String? = "orgB"
        val refusals = LateRefusals(signedInUid = { signedIn }, openOrganizationId = { open })
        fun openNow(uid: String, id: String) { signedIn = uid; open = id; refusals.opened(id) }
        val waiting = LateReason.Words("No signal", about = "Site A")
        refusals.refusedFor(session, noAccess)
        open = null
        refusals.refusedFor(session, waiting)
        assertEquals(listOf(waiting), refusals.pending.value)
        openNow("u2", "orgA")
        assertEquals(emptyList<LateReason>(), refusals.pending.value)
        openNow("u1", "orgA")
        assertEquals(listOf(noAccess, waiting), refusals.pending.value)
    }

    @Test fun eachReasonIsSaidOnceAndOneAtATime() {
        val refusals = LateRefusals()
        refusals.refused()
        refusals.refusedFor(session, noAccess)
        refusals.refused()
        assertEquals("two bookings refused late are one message, as before", listOf(LateReason.Booking, noAccess), refusals.pending.value)
        refusals.told(LateReason.Booking)
        assertEquals("the one that was not read yet stays", listOf(noAccess), refusals.pending.value)
        refusals.told(noAccess)
        assertEquals(emptyList<LateReason>(), refusals.pending.value)
        refusals.refusedFor(session, noAccess)
        assertEquals("the same refused again later is said again", listOf(noAccess), refusals.pending.value)
    }

    /** "Change not saved" may come up over another booking: it says which one it is about, as Edit booking's "Booking not saved" does. */
    @Test fun aBookingRefusedLateIsNamed() {
        val engine = CannedEngine(mapOf("timesheetChangeDayLabel" to { a -> if (a[0].jsonPrimitive.content == "2026-12-09") JsonPrimitive("Wed 9 Dec") else JsonNull }))
        val refusals = LateRefusals(signedInUid = { "u1" }, openOrganizationId = { "orgA" })
        val bookings = LateBookingRefusals(engine, refusals, CoroutineScope(Dispatchers.Unconfined))
        fun said() = refusals.pending.value.also { refusals.shown() }
        for ((who, day, expected) in listOf(
            Triple("Sam Lee", "2026-12-09", LateReason.BookingOf("Sam Lee, Wed 9 Dec")),
            Triple(null, "2026-12-09", LateReason.BookingOf("Wed 9 Dec")),
            Triple("Sam Lee", "", LateReason.BookingOf("Sam Lee")),
            Triple(" ", "", LateReason.Booking),
        )) {
            bookings.refused(session, who, day)
            assertEquals("$who $day", listOf(expected), said())
        }
        bookings.refused(session, "Sam Lee, Wed 9 Dec")
        assertEquals("a change to one, already named", listOf(LateReason.BookingOf("Sam Lee, Wed 9 Dec")), said())
        bookings.refused(session, "")
        assertEquals(listOf(LateReason.Booking), said())
        bookings.refused(session.copy(uid = "u2"), "Sam Lee", "2026-12-09")
        bookings.refused(session.copy(organizationId = "orgB"), "Sam Lee", "2026-12-09")
        assertEquals("only to who saved it, in its company", emptyList<LateReason>(), said())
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
