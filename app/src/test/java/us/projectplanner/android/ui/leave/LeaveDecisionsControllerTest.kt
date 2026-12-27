package us.projectplanner.android.ui.leave

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.LeaveDecision
import us.projectplanner.android.data.LeaveDecisionBasis
import us.projectplanner.android.data.LeaveDecisionKind
import us.projectplanner.android.data.LeaveDecisionResult
import us.projectplanner.android.data.LeaveDeciding
import us.projectplanner.android.data.OrganizationData
import us.projectplanner.android.data.Session
import us.projectplanner.android.rulebook.Answered

/**
 * The decision buttons (parity A62, A63). The writes are a fake [LeaveDeciding] answering each outcome, so these tests
 * check only what is asked, what the buttons show and what the person is told. The writes are `LeaveDeciderTest`'s.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LeaveDecisionsControllerTest {
    private class FakeDeciding : LeaveDeciding {
        override val connection = MutableStateFlow(true)
        var blockedAnswer: LeaveDecisionResult? = null
        var answer: LeaveDecisionResult = LeaveDecisionResult.Saved
        val decided = mutableListOf<Pair<String, LeaveDecision>>()
        val shown = mutableListOf<JsonObject?>()
        var slow: CompletableDeferred<Unit>? = null
        var offer: (JsonObject) -> Answered<LeaveDecisionKind>? = { Answered(LeaveDecisionKind.REQUEST) }
        var asked = 0
        override suspend fun blocked(): LeaveDecisionResult? = blockedAnswer
        override suspend fun noteHint() = "HINT"
        override suspend fun basis(session: Session, org: OrganizationData): LeaveDecisionBasis? = null
        override suspend fun offers(basis: LeaveDecisionBasis, record: JsonObject): Answered<LeaveDecisionKind>? {
            asked++
            return offer(record)
        }
        override suspend fun decide(session: Session, basis: LeaveDecisionBasis, recordId: String, decision: LeaveDecision, seen: JsonObject?): LeaveDecisionResult {
            decided += recordId to decision
            shown += seen
            slow?.await()
            return answer
        }
    }

    private val session = Session(
        uid = "boss", email = null, organizationId = "org1", organizationName = "Test organisation",
        timeZone = "Europe/London", permissionLevel = "manager", user = JsonObject(emptyMap()), userDocument = JsonObject(emptyMap()),
    )
    /** Somebody else answered first: the rulebook's words. */
    private val closed = LeaveDecisionResult.Closed("Already decided by somebody else.")
    private val basis = LeaveDecisionBasis(JsonObject(mapOf("id" to JsonPrimitive("boss"))), emptyList())

    private fun TestScope.controller(deciding: FakeDeciding, withBasis: Boolean = true) =
        LeaveDecisionsController(deciding, backgroundScope, session) { if (withBasis) basis else null }

    @Test fun approveDeclineAndApproveCancellationAreAskedOfTheDecider() = runTest(UnconfinedTestDispatcher()) {
        val deciding = FakeDeciding()
        val c = controller(deciding)
        c.approve("h1")
        c.approveCancellation("h2")
        c.declineNow("h3")
        c.keepBooking("h4")
        assertEquals(
            listOf(
                "h1" to LeaveDecision.Approve, "h2" to LeaveDecision.ApproveCancellation, "h3" to LeaveDecision.Decline(""),
                "h4" to LeaveDecision.KeepBooking,
            ),
            deciding.decided,
        )
        assertEquals(LeaveDecisionAlert.Done(approved = false), c.alert.value)
        assertNull(c.ui.value.busyId)
    }

    @Test fun theDeclineSheetCarriesTheReasonTyped() = runTest(UnconfinedTestDispatcher()) {
        val deciding = FakeDeciding()
        val c = controller(deciding)
        c.openDecline("h1", "Ollie Op", "18 Dec 2026")
        assertEquals(DeclineDraft("h1", "Ollie Op", "18 Dec 2026"), c.decline.value)
        assertEquals("under the reason", "HINT", c.ui.value.noteHint)
        c.changeReason("Busy week")
        c.confirmDecline()
        assertNull(c.decline.value)
        assertEquals(listOf("h1" to LeaveDecision.Decline("Busy week")), deciding.decided)
    }

    /** Row 1766: the sheet went before the answer, and the reason typed with it when the decision was not saved. */
    @Test fun aReasonIsKeptUntilTheDecisionIsSaved() = runTest(UnconfinedTestDispatcher()) {
        val deciding = FakeDeciding().apply { answer = LeaveDecisionResult.Failed("No access."); slow = CompletableDeferred() }
        val c = controller(deciding)
        c.openDecline("h1", "Ollie Op", "18 Dec 2026")
        c.changeReason("Busy week")
        c.confirmDecline()
        assertEquals("Busy week" to false, c.decline.value?.reason to c.ui.value.enabled)
        deciding.slow!!.complete(Unit)
        assertEquals(LeaveDecisionAlert.Failed("No access."), c.alert.value)
        assertEquals("Busy week" to true, c.decline.value?.reason to c.ui.value.enabled)
        // Somebody else answered it: there is nothing left to decline.
        deciding.answer = closed
        c.confirmDecline()
        assertNull(c.decline.value)
    }

    /** Point 34: what is decided on is the request as the person saw it; for Decline, as it was when the sheet opened. */
    @Test fun theRequestAsItWasShownGoesWithTheDecision() = runTest(UnconfinedTestDispatcher()) {
        val deciding = FakeDeciding()
        val c = controller(deciding)
        fun days(end: String) = mapOf("h1" to JsonObject(mapOf("endDayKey" to JsonPrimitive(end))))
        c.check(days("2026-12-08"))
        c.openDecline("h1", "Ollie Op", "8 Dec 2026")
        c.check(days("2026-12-11"))
        c.confirmDecline()
        c.approve("h1")
        assertEquals(listOf(days("2026-12-08")["h1"], days("2026-12-11")["h1"]), deciding.shown)
    }

    /** The box shows the page's own copy: each letter is in it at once, before anything else runs, so none typed fast is lost. */
    @Test fun lettersTypedFastAreAllKept() = runTest {
        val c = controller(FakeDeciding())
        c.openDecline("h1", "Ollie Op", "18 Dec 2026")
        for (n in 1.."Busy week".length) {
            val letters = "Busy week".take(n)
            c.changeReason(letters)
            assertEquals(letters, c.decline.value!!.reason)
        }
    }

    /** The website and the iPhone kept what was typed for one person in the box for the next (audit, 27 Dec 2026): here each sheet starts empty. */
    @Test fun aReasonTypedForOnePersonIsNeverInTheBoxForTheNext() = runTest(UnconfinedTestDispatcher()) {
        val deciding = FakeDeciding()
        val c = controller(deciding)
        c.openDecline("h1", "Ollie Op", "18 Dec 2026")
        c.changeReason("Busy week")
        c.cancelDecline()
        c.openDecline("h2", "Mia Manager", "21 Dec 2026")
        assertEquals("", c.decline.value!!.reason)
        c.confirmDecline()
        assertEquals(listOf("h2" to LeaveDecision.Decline("")), deciding.decided)
    }

    @Test fun cancellingTheSheetDecidesNothing() = runTest(UnconfinedTestDispatcher()) {
        val deciding = FakeDeciding()
        val c = controller(deciding)
        c.openDecline("h1", "Ollie Op", "18 Dec 2026")
        c.cancelDecline()
        assertNull(c.decline.value)
        assertTrue(deciding.decided.isEmpty())
    }

    @Test fun offlineTheButtonsAreGreyedOutWithTheRulebooksWords() = runTest(UnconfinedTestDispatcher()) {
        val deciding = FakeDeciding().apply { blockedAnswer = LeaveDecisionResult.OnlineOnly("Connect to the internet to change this") }
        val c = controller(deciding)
        assertEquals("Connect to the internet to change this", c.ui.value.blocked)
        assertFalse(c.ui.value.enabled)
        c.approve("h1")
        assertTrue(deciding.decided.isEmpty())
        // Back online: asked again.
        deciding.blockedAnswer = null
        deciding.connection.value = false
        deciding.connection.value = true
        assertTrue(c.ui.value.enabled)
    }

    /** "Request approved." and the Decline sheet go with their page (iOS: the view's own); why a decision was not saved is still told. */
    @Test fun whatWasSaidGoesWithItsPage() = runTest(UnconfinedTestDispatcher()) {
        val deciding = FakeDeciding()
        val c = controller(deciding)
        c.approve("h1")
        assertEquals(LeaveDecisionAlert.Done(approved = true), c.alert.value)
        c.openDecline("h2", "Ollie Op", "18 Dec 2026")
        c.startAgain()
        assertNull(c.alert.value)
        assertNull(c.decline.value)
        deciding.answer = closed
        c.approve("h1")
        c.startAgain()
        assertEquals(LeaveDecisionAlert.Failed(closed.message), c.alert.value)
    }

    /** Back before the answer has come: "Request approved." is not kept for the next visit; why a decision was not saved is. */
    @Test fun whatIsAnsweredAfterThePageClosedIsOnlySaidWhenItWasNotSaved() = runTest(UnconfinedTestDispatcher()) {
        val deciding = FakeDeciding()
        val c = controller(deciding)
        fun closedBeforeTheAnswer(answer: LeaveDecisionResult): LeaveDecisionAlert? {
            val slow = CompletableDeferred<Unit>()
            deciding.slow = slow
            deciding.answer = answer
            c.approve("h1")
            c.startAgain()
            slow.complete(Unit)
            assertNull(c.ui.value.busyId)
            return c.alert.value
        }
        assertNull(closedBeforeTheAnswer(LeaveDecisionResult.Saved))
        assertEquals(LeaveDecisionAlert.Failed(closed.message), closedBeforeTheAnswer(closed))
        assertEquals(2, deciding.decided.size)
    }

    @Test fun whatADecisionSaysWhenItDoesNotGoThrough() = runTest(UnconfinedTestDispatcher()) {
        val deciding = FakeDeciding().apply { answer = closed }
        val c = controller(deciding)
        c.approve("h1")
        assertEquals(LeaveDecisionAlert.Failed(closed.message), c.alert.value)
        c.alertShown()
        deciding.answer = LeaveDecisionResult.Failed("Missing or insufficient permissions.")
        c.approve("h1")
        assertEquals(LeaveDecisionAlert.Failed("Missing or insufficient permissions."), c.alert.value)
    }

    @Test fun withoutTheViewerAndRosterNothingIsDecided() = runTest(UnconfinedTestDispatcher()) {
        val deciding = FakeDeciding()
        val c = controller(deciding, withBasis = false)
        c.approve("h1")
        assertTrue(deciding.decided.isEmpty())
        assertEquals(LeaveDecisionAlert.RulesUnavailable, c.alert.value)
    }

    @Test fun theDecisionsEachRecordOffersAreTheDecidersAnswerAskedOnce() = runTest(UnconfinedTestDispatcher()) {
        fun user(r: JsonObject) = (r["userId"] as JsonPrimitive).content
        val deciding = FakeDeciding().apply {
            offer = { r ->
                when (user(r)) {
                    "u1" -> Answered(LeaveDecisionKind.REQUEST)
                    "u2" -> Answered(LeaveDecisionKind.CANCELLATION)
                    "kim" -> Answered(null)
                    else -> null
                }
            }
        }
        val c = controller(deciding)
        fun rec(user: String) = JsonObject(mapOf("userId" to JsonPrimitive(user)))
        val records = mapOf("h1" to rec("u1"), "h2" to rec("u2"), "h3" to rec("kim"), "h4" to rec("x"))
        c.check(records)
        assertEquals(mapOf("h1" to LeaveDecisionKind.REQUEST, "h2" to LeaveDecisionKind.CANCELLATION, "h3" to null), c.ui.value.offers)
        assertEquals(setOf("h4"), c.ui.value.undecided)
        assertEquals(4, deciding.asked)
        // The same records again: only the one with no answer is asked again.
        c.check(records)
        assertEquals(5, deciding.asked)
        // A record that changed is asked again.
        c.check(records + ("h1" to rec("u2")))
        assertEquals(LeaveDecisionKind.CANCELLATION, c.ui.value.offers["h1"])
    }

    private fun leave(cancel: Boolean) = JsonObject(mapOf("id" to JsonPrimitive("h1"), "cancellationRequested" to JsonPrimitive(cancel)))
    private val requestOrCancellation: (JsonObject) -> Answered<LeaveDecisionKind>? =
        { r -> Answered(if (r == leave(cancel = true)) LeaveDecisionKind.CANCELLATION else LeaveDecisionKind.REQUEST) }

    /** Row 1880: leave approved here came back as a request to cancel it with Decline and Approve, which could only be refused. */
    @Test fun leaveThatComesBackAsACancellationIsAskedAboutAgain() = runTest(UnconfinedTestDispatcher()) {
        val deciding = FakeDeciding().apply { offer = requestOrCancellation }
        val c = controller(deciding)
        val other = mapOf("h2" to JsonObject(emptyMap()))
        c.check(other + ("h1" to leave(cancel = false)))
        assertEquals(LeaveDecisionKind.REQUEST, c.ui.value.offers["h1"])
        c.approve("h1")
        // Approved: gone from "Waiting for you", until the person asks to cancel it.
        c.check(other)
        c.check(other + ("h1" to leave(cancel = true)))
        assertEquals(LeaveDecisionKind.CANCELLATION, c.ui.value.offers["h1"])
        assertEquals("the other one is asked about once", 3, deciding.asked)
    }

    /** Row 1880: the answer about the older copy comes last, and is not put over the newer one's. */
    @Test fun aLateAnswerAboutAnOlderCopyIsLetGo() = runTest(UnconfinedTestDispatcher()) {
        val older = CompletableDeferred<Unit>()
        val newer = CompletableDeferred<Unit>()
        val waits = ArrayDeque(listOf(older, newer))
        val c = LeaveDecisionsController(FakeDeciding().apply { offer = requestOrCancellation }, backgroundScope, session) {
            waits.removeFirst().await()
            basis
        }
        c.check(mapOf("h1" to leave(cancel = false)))
        c.check(mapOf("h1" to leave(cancel = true)))
        newer.complete(Unit)
        older.complete(Unit)
        assertEquals(LeaveDecisionKind.CANCELLATION, c.ui.value.offers["h1"])
    }

    @Test fun anAcceptedCancellationShowsNoApprovedToast() {
        // iOS plays `.leaveRemoved` and shows no words; never "Request approved.".
        assertEquals(LeaveDecisionAlert.Removed, LeaveDecisionsController.alertFor(LeaveDecisionResult.Saved, LeaveDecision.ApproveCancellation))
        assertEquals(LeaveDecisionAlert.Done(approved = true), LeaveDecisionsController.alertFor(LeaveDecisionResult.Saved, LeaveDecision.Approve))
        assertEquals(LeaveDecisionAlert.Done(approved = false), LeaveDecisionsController.alertFor(LeaveDecisionResult.Saved, LeaveDecision.Decline("")))
        assertEquals(LeaveDecisionAlert.Done(approved = false), LeaveDecisionsController.alertFor(LeaveDecisionResult.Saved, LeaveDecision.KeepBooking))
    }

    @Test fun theFeedbackFollowsIos() {
        assertEquals(us.projectplanner.android.ui.feedback.FeedbackEvent.LEAVE_APPROVED, LeaveDecisionsController.feedback(LeaveDecisionResult.Saved, LeaveDecision.Approve))
        assertEquals(us.projectplanner.android.ui.feedback.FeedbackEvent.LEAVE_DECLINED, LeaveDecisionsController.feedback(LeaveDecisionResult.Saved, LeaveDecision.Decline("")))
        assertEquals(us.projectplanner.android.ui.feedback.FeedbackEvent.LEAVE_REMOVED, LeaveDecisionsController.feedback(LeaveDecisionResult.Saved, LeaveDecision.ApproveCancellation))
        // iOS `refuseCancellation` plays `.leaveDeclined`.
        assertEquals(us.projectplanner.android.ui.feedback.FeedbackEvent.LEAVE_DECLINED, LeaveDecisionsController.feedback(LeaveDecisionResult.Saved, LeaveDecision.KeepBooking))
        assertEquals(us.projectplanner.android.ui.feedback.FeedbackEvent.ACTION_REFUSED, LeaveDecisionsController.feedback(closed, LeaveDecision.Approve))
    }
}
