package us.projectplanner.android.data

import us.projectplanner.android.data.write.CannedEngine
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.rulebook.BookingSaveOutcomeText
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import us.projectplanner.android.rulebook.BookingSavePlan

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
        refusals.refusedFor(session)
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
        refusals.refusedFor(session)
        refusals.refusedFor(session, noAccess)
        refusals.refusedFor(session)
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

    /** A change to annual leave: whose leave and its days (`leaveSpanText`), as a booking is named. */
    @Test fun aLeaveChangeRefusedLateIsNamed() {
        val engine = CannedEngine(mapOf("leaveSpanText" to { a -> a[0].jsonObject["span"] ?: JsonNull }))
        val refusals = LateRefusals(signedInUid = { "u1" }, openOrganizationId = { "orgA" })
        val leave = LateBookingRefusals(engine, refusals, CoroutineScope(Dispatchers.Unconfined))
        fun said() = refusals.pending.value.also { refusals.shown() }
        val days = JsonObject(mapOf("span" to JsonPrimitive("Mon 8 Dec – Fri 12 Dec")))
        for ((late, expected) in listOf(
            LateLeave("u1", "orgA", "Ann Lee", days) to LateReason.BookingOf("Ann Lee, Mon 8 Dec – Fri 12 Dec"),
            LateLeave("u1", "orgA", "Ann Lee") to LateReason.BookingOf("Ann Lee"),
            LateLeave("u1", "orgA", " ", days) to LateReason.BookingOf("Mon 8 Dec – Fri 12 Dec"),
            LateLeave("u1", "orgA", null, JsonObject(emptyMap())) to LateReason.Booking,
        )) {
            leave.refused(late)
            assertEquals("$late", listOf(expected), said())
        }
        leave.refused(LateLeave("u2", "orgA", "Ann Lee", days))
        leave.refused(LateLeave("u1", "orgB", "Ann Lee", days))
        assertEquals("only to who changed it, in its company", emptyList<LateReason>(), said())
    }

    /** A new booking whose page was left: the bookings that were not saved are named over the words, one to a line. */
    @Test fun aBookingSaveNamesWhatWasNotSaved() = runTest {
        val engine = CannedEngine(mapOf("timesheetChangeDayLabel" to { a -> JsonPrimitive(if (a[0].jsonPrimitive.content == "2026-12-09") "Wed 9 Dec" else "Thu 10 Dec") }))
        fun ended(kind: String) = BookingSaveOutcome.Finished(BookingSaveOutcomeText(kind, "Some bookings not saved", "Ann is on leave", clearsSelection = false, closesScreen = false))
        val sam = AskedBooking("Sam Lee", "2026-12-09")
        val ann = AskedBooking("Ann Roe", "2026-12-10")
        val notSaved = ended(BookingSaveOutcomeText.NOT_SAVED)
        assertEquals(LateReason.Words("Ann is on leave", "Sam Lee, Wed 9 Dec"), BookingSaveReport(notSaved, notSaved = listOf(sam)).lateReason(engine))
        assertEquals(LateReason.Words("Ann is on leave", "Sam Lee, Wed 9 Dec\nAnn Roe, Thu 10 Dec"), BookingSaveReport(notSaved, notSaved = listOf(sam, ann)).lateReason(engine))
        assertEquals("none known", LateReason.Words("Ann is on leave"), BookingSaveReport(notSaved).lateReason(engine))
        assertEquals("too many to read out", LateReason.Words("Ann is on leave"), BookingSaveReport(notSaved, notSaved = List(11) { AskedBooking("P$it", "2026-12-09") }).lateReason(engine))
        assertEquals(
            LateReason.Words("Ann is on leave", "Some bookings not saved\nAnn Roe, Thu 10 Dec"),
            BookingSaveReport(ended(BookingSaveOutcomeText.SAVED_WITH_PROBLEM), notSaved = listOf(ann)).lateReason(engine),
        )
        val plan = BookingSaveOutcome.NotReady(
            BookingSavePlan(false, emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), "", null, false),
        )
        assertEquals(LateReason.BookingOf("Sam Lee, Wed 9 Dec"), BookingSaveReport(plan, notSaved = listOf(sam)).lateReason(engine))
        assertEquals(LateReason.NoRules("Sam Lee, Wed 9 Dec"), BookingSaveReport(BookingSaveOutcome.RulesUnavailable, notSaved = listOf(sam)).lateReason(engine))
        assertNull(BookingSaveReport(ended(BookingSaveOutcomeText.CONFIRMED)).lateReason(engine))
        assertEquals("a firm's", LateReason.Words("Ann is on leave", "Sam Lee, Wed 9 Dec"), SubcontractorSaveReport(notSaved, notSaved = listOf(sam)).lateReason(engine))
    }

    /** The rulebook's words name the bookings themselves (1.200.0): only what they leave out, the day, is said over them. */
    @Test fun wordsThatNameTheBookingsAreNotNamedTwice() = runTest {
        val engine = CannedEngine(mapOf("timesheetChangeDayLabel" to { _ -> JsonPrimitive("Thu 10 Dec") }))
        fun said(kind: String, message: String, label: String, noRules: Boolean = false) = BookingSaveReport(
            BookingSaveOutcome.Finished(BookingSaveOutcomeText(kind, "Some bookings not saved", message, clearsSelection = false, closesScreen = false), noRules),
            notSaved = listOf(AskedBooking("Ann Roe", "2026-12-10", label)),
        )
        val (partly, day) = BookingSaveOutcomeText.SAVED_WITH_PROBLEM to "Ann Roe — Thu 10 Dec"
        val several = "Ann Roe — Thu 10 Dec: On leave. Already saved: Sam Lee — Wed 9 Dec. The rest were not saved."
        assertEquals(LateReason.Words(several, "Some bookings not saved"), said(partly, several, day).lateReason(engine))
        val one = "Ann Roe: On leave. Already saved: Sam Lee. The rest were not saved."
        assertEquals("the day they leave out", LateReason.Words(one, "Some bookings not saved\nThu 10 Dec"), said(partly, one, "Ann Roe").lateReason(engine))
        // The last one of several: the reason alone, which names nobody.
        assertEquals(LateReason.Words("On leave", "Ann Roe, Thu 10 Dec"), said(BookingSaveOutcomeText.NOT_SAVED, "On leave", "Ann Roe").lateReason(engine))
        assertEquals("the words are not said", LateReason.NoRules("Ann Roe, Thu 10 Dec"), said(partly, one, "Ann Roe", noRules = true).lateReason(engine))
    }

    /** The page's own work is stopped by the time the save has ended: the name is still asked for. */
    @Test fun aBookingIsNamedEvenOnceItsPagesWorkIsStopped() = runTest {
        val engine = CannedEngine(mapOf("timesheetChangeDayLabel" to { _ -> JsonPrimitive("Wed 9 Dec") }))
        val over = BookingSaveOutcome.Finished(BookingSaveOutcomeText(BookingSaveOutcomeText.NOT_SAVED, "T", "No access", clearsSelection = false, closesScreen = false))
        var said: LateReason? = null
        launch(Dispatchers.Unconfined) {
            currentCoroutineContext().cancel()
            said = BookingSaveReport(over, notSaved = listOf(AskedBooking("Sam Lee", "2026-12-09"))).lateReason(engine)
        }.join()
        assertEquals(LateReason.Words("No access", "Sam Lee, Wed 9 Dec"), said)
    }

    @Test fun aBookingSaveIsSaidInTheWordsItsPageWouldHaveShown() {
        fun ended(kind: String, rules: Boolean = false) =
            BookingSaveOutcome.Finished(BookingSaveOutcomeText(kind, "Title $kind", "Message $kind", clearsSelection = false, closesScreen = false), rules).lateReason()
        assertEquals(LateReason.Words("Message notSaved"), ended(BookingSaveOutcomeText.NOT_SAVED))
        assertEquals("part of it was saved", LateReason.Words("Message savedWithProblem", "Title savedWithProblem"), ended(BookingSaveOutcomeText.SAVED_WITH_PROBLEM))
        assertEquals(LateReason.NoRules(), ended(BookingSaveOutcomeText.NOT_SAVED, rules = true))
        assertEquals(LateReason.NoRules(), BookingSaveOutcome.RulesUnavailable.lateReason())
        assertEquals(LateReason.NoRules(), BookingSaveOutcome.Unworded.lateReason())
        val plan = BookingSaveOutcome.NotReady(
            BookingSavePlan(false, emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), "", null, false),
        )
        assertEquals(LateReason.Booking, plan.lateReason())
        for (kind in listOf(BookingSaveOutcomeText.CONFIRMED, BookingSaveOutcomeText.PENDING_SYNC, BookingSaveOutcomeText.NOTHING_TO_SAVE)) assertNull(kind, ended(kind))
    }
}
