package us.projectplanner.android.ui.warnings

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.CardWords
import us.projectplanner.android.data.ClashApprovalResult
import us.projectplanner.android.data.ClashCard
import us.projectplanner.android.data.DecisionsState
import us.projectplanner.android.data.NoticeCard
import us.projectplanner.android.data.NoticeCards
import us.projectplanner.android.data.NoticeDismiss
import us.projectplanner.android.data.NoticeRow
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.WarningDismissing
import us.projectplanner.android.data.WarningsState
import us.projectplanner.android.rulebook.WarningDismissCopy

/** The Dismiss question ([WarningDismissModel]): when it opens, stays open and closes, and what is sent. */
class WarningDismissModelTest {
    private val copy = WarningDismissCopy(
        "Dismiss this warning?", "Are you sure?", "All admins will get a notification.", "Dismiss permanently", "Dismissing…", "Keep warning", "Dismiss",
        "Could not dismiss this warning. Try again.",
    )
    private val ada = NoticeRow("unbooked-1-ada", NoticeRow.UNBOOKED, "2026-12-15", "", "Ada is missing 8h.")
    private val bob = NoticeRow("unbooked-1-bob", NoticeRow.UNBOOKED, "2026-12-15", "", "Bob is missing 8h.")
    private val clashAsk = NoticeDismiss.Ask(JsonObject(emptyMap()), listOf("b1|b2", "b2|b3"), "Operative booking clash", "Ollie Op on Tue 8 Dec 2026: Operative booking clash.")
    private val clash = ClashCard("b1|b2", "operative", "2026-12-08", "Ollie Op", emptyList(), dismiss = clashAsk)
    private val ask = NoticeDismiss.Ask(JsonObject(emptyMap()), listOf(ada.key, bob.key), "Unbooked labour", "Ada and Bob are not booked.")
    private val qualification = NoticeDismiss.Qualification("op1", "cscs", "2026-12-05")
    private fun card(key: String, dismiss: NoticeDismiss?, vararg rows: String) =
        NoticeCard(key, NoticeRow.UNBOOKED, "2026-12-15", "Unbooked labour", "high", listOf(CardWords("2 people are not booked.", false)), emptyList(), emptyList(), null, rows.toList(), dismiss)

    private val day = card("unbooked-day-2026-12-15", ask, ada.key, bob.key)
    private val expired = card("qual-op1-cscs", qualification, "qual-op1-cscs")
    private val soon = card("qual-op2-ipaf", null, "qual-op2-ipaf")
    private val state = WarningsState.Ready(
        active = listOf(clash, ada, bob), approved = emptyList(), fallbackNotice = null, fromCache = false, failedSources = 0,
        decisions = DecisionsState.Ready(Json.parseToJsonElement("""{"resolvedKeys":["b8|b9","leave-1"]}""").jsonObject),
        cards = NoticeCards(mapOf(ada.key to day, bob.key to day, expired.key to expired, soon.key to soon), copy),
    )

    private var result: ClashApprovalResult = ClashApprovalResult.Saved
    private var hold: CompletableDeferred<Unit>? = null
    private val sent = mutableListOf<Pair<NoticeDismiss, List<String>>>()
    private val shown = mutableListOf<WarningsMessage>()
    private val played = mutableListOf<Pair<ClashApprovalResult, Int>>()
    private val haptics = mutableListOf<ClashApprovalResult>()

    private val model = WarningDismissModel(
        object : WarningDismissing {
            override suspend fun dismiss(session: Session, ask: NoticeDismiss.Ask, resolvedKeys: List<String>): ClashApprovalResult {
                sent += ask to resolvedKeys
                hold?.await()
                return result
            }
            override suspend fun dismissQualification(session: Session, qualification: NoticeDismiss.Qualification): ClashApprovalResult {
                sent += qualification to emptyList()
                hold?.await()
                return result
            }
        },
        message = { kind, text -> WarningsMessage(1, kind, text) },
        show = { shown += it },
        dismissed = { r, remaining -> played += r to remaining },
        qualificationDismissed = { haptics += it },
    )
    private val session = Session("u1", null, "orgA", "Acme", "Europe/London", "manager", JsonObject(emptyMap()), JsonObject(emptyMap()))

    @Test fun dismissAsksFirstWithTheRulebooksWordsAndKeepWritesNothing() = runTest {
        assertNull(model.press(state, day.key))
        assertEquals(DismissQuestion("Unbooked labour", "Ada and Bob are not booked.", copy), model.question.first())
        model.keep()
        assertNull(model.question.first())
        assertTrue(sent.isEmpty())
    }

    @Test fun dismissPermanentlyClosesTheQuestionAndCountsWhatIsLeft() = runTest {
        model.press(state, day.key)
        model.confirm(session) { state }
        // With every stored key, so an approval is never written over.
        assertEquals(listOf<Pair<NoticeDismiss, List<String>>>(ask to listOf("b8|b9", "leave-1")), sent)
        assertNull(model.question.first())
        // The clash is still active; both of the card's people are not.
        assertEquals(listOf<Pair<ClashApprovalResult, Int>>(ClashApprovalResult.Saved to 1), played)
        assertTrue(shown.isEmpty())
    }

    /** A double booking's own question (P544): each overlapping pair's key is written, and only that card is gone. */
    @Test fun aClashAsksFirstAndDismissesEachOfItsPairs() = runTest {
        assertNull(model.press(state, clash.key))
        assertEquals(DismissQuestion("Operative booking clash", "Ollie Op on Tue 8 Dec 2026: Operative booking clash.", copy), model.question.first())
        model.confirm(session) { state }
        assertEquals(listOf<Pair<NoticeDismiss, List<String>>>(clashAsk to listOf("b8|b9", "leave-1")), sent)
        assertNull(model.question.first())
        // Ada and Bob are still active.
        assertEquals(listOf<Pair<ClashApprovalResult, Int>>(ClashApprovalResult.Saved to 2), played)
    }

    /** Two days' cards can share a `resolutionKey`: the one pressed is asked about, by its [ClashCard.cardId]. */
    @Test fun ofTwoClashesWithOneKeyThePressedOneIsAskedAbout() = runTest {
        val laterAsk = clashAsk.copy(keys = listOf("b1|b2", "b1|b3"), detail = "Ollie Op on Wed 9 Dec 2026: Operative booking clash.")
        val later = clash.copy(dayKey = "2026-12-09", dismiss = laterAsk, cardId = "b1|b2|b3")
        assertNull(model.press(state.copy(active = listOf(clash, later)), later.cardId))
        assertEquals("Ollie Op on Wed 9 Dec 2026: Operative booking clash.", model.question.first()?.detail)
    }

    /** The other card has a pair of its own left, so it is still there: "all clear" is not said ([FeedbackOutcomes]). */
    @Test fun aClashThatSharesOnlyOneKeyIsStillCounted() = runTest {
        val firstAsk = clashAsk.copy(keys = listOf("b1|b2"))
        val first = clash.copy(dismiss = firstAsk)
        val later = clash.copy(dayKey = "2026-12-09", dismiss = clashAsk.copy(keys = listOf("b1|b2", "b1|b3")), cardId = "b1|b2|b3")
        val both = state.copy(active = listOf(first, later))
        model.press(both, first.cardId)
        model.confirm(session) { both }
        // Dismissing the one with both keys leaves neither.
        model.press(both, later.cardId)
        model.confirm(session) { both }
        assertEquals(listOf(1, 0), played.map { it.second })
    }

    /** With no question's words, or an approved clash, there is nothing to press. */
    @Test fun aClashThatCannotBeAskedAboutDoesNothing() = runTest {
        assertNull(model.press(state.copy(cards = state.cards.copy(copy = null)), clash.key))
        assertNull(model.press(state.copy(active = listOf(ada, bob), approved = listOf(clash)), clash.key))
        assertNull(model.question.first())
    }

    @Test fun whileItRunsTheQuestionStaysAndASecondTapDoesNothing() = runTest {
        hold = CompletableDeferred()
        model.press(state, day.key)
        val running = launch { model.confirm(session) { state } }
        runCurrent()
        assertTrue(model.question.first()!!.busy)
        model.confirm(session) { state }
        model.keep()
        assertNotNull(model.question.first())
        assertEquals(1, sent.size)
        hold!!.complete(Unit)
        running.join()
        assertNull(model.question.first())
    }

    @Test fun aFailureIsSaidInTheQuestionWhichStaysOpenToTryAgain() = runTest {
        result = ClashApprovalResult.Failed("x", "permission-denied")
        model.press(state, day.key)
        model.confirm(session) { state }
        val question = model.question.first()!!
        assertEquals(WarningsMessage(1, WarningsMessageKind.DISMISS_FAILED, copy.failed), question.problem)
        assertEquals(false, question.busy)
        assertTrue(shown.isEmpty())
        result = ClashApprovalResult.Saved
        model.confirm(session) { state }
        assertNull(model.question.first())
        assertEquals(2, sent.size)
    }

    /** Closed or cancelled part way: never left on "Dismissing…". */
    @Test fun aCancelledDismissalIsNotLeftDismissing() = runTest {
        hold = CompletableDeferred()
        model.press(state, day.key)
        val running = launch { model.confirm(session) { state } }
        runCurrent()
        running.cancel()
        running.join()
        assertEquals(false, model.question.first()!!.busy)
    }

    @Test fun aHeldWriteClosesTheQuestionAndSaysPendingSync() = runTest {
        result = ClashApprovalResult.PendingSync
        model.press(state, day.key)
        model.confirm(session) { state }
        assertNull(model.question.first())
        assertEquals(WarningsMessageKind.PENDING_SYNC, shown.single().kind)
    }

    /** Without the stored keys an approval could be written over: nothing is sent. */
    @Test fun withoutTheStoredKeysNothingIsSent() = runTest {
        val unread = state.copy(decisions = null)
        model.press(unread, day.key)
        model.confirm(session) { unread }
        assertTrue(sent.isEmpty())
        assertEquals(WarningsMessageKind.RULES_UNAVAILABLE, model.question.first()!!.problem!!.kind)
    }

    @Test fun anExpiredQualificationIsDismissedWithNoQuestion() = runTest {
        val (card, dismiss) = model.press(state, expired.key)!!
        assertNull(model.question.first())
        result = ClashApprovalResult.Failed("x", null)
        hold = CompletableDeferred()
        val running = launch { model.qualification(session, card, dismiss, copy.failed) }
        runCurrent()
        assertEquals(setOf(expired.key), model.busyCards.value)
        model.qualification(session, card, dismiss, copy.failed)
        hold!!.complete(Unit)
        running.join()
        assertEquals(1, sent.size)
        assertEquals(emptySet<String>(), model.busyCards.value)
        assertEquals(listOf(WarningsMessage(1, WarningsMessageKind.DISMISS_FAILED, copy.failed)), shown)
        assertEquals(1, haptics.size)
    }

    @Test fun aCardWithNoDismissDoesNothing() = runTest {
        assertNull(model.press(state, soon.key))
        assertNull(model.press(state, "gone"))
        assertNull(model.press(state.copy(cards = state.cards.copy(copy = null)), day.key))
        assertNull(model.question.first())
    }

    /** The page was closed and opened again while it ran: the failure has no question left, so the page says it. */
    @Test fun aFailureAfterANewVisitIsSaidOnThePage() = runTest {
        hold = CompletableDeferred()
        result = ClashApprovalResult.Failed("x", null)
        model.press(state, day.key)
        val running = launch { model.confirm(session) { state } }
        runCurrent()
        model.reset()
        hold!!.complete(Unit)
        running.join()
        assertNull(model.question.first())
        assertEquals(listOf(WarningsMessage(1, WarningsMessageKind.DISMISS_FAILED, copy.failed)), shown)
    }

    /** The page was left while it ran and it failed before the next visit: the new visit says so. */
    @Test fun aFailureNobodySawIsSaidByTheNextVisit() = runTest {
        result = ClashApprovalResult.Failed("x", null)
        model.press(state, day.key)
        model.confirm(session) { state }
        assertTrue(shown.isEmpty())
        model.reset()
        assertNull(model.question.first())
        assertEquals(listOf(WarningsMessage(1, WarningsMessageKind.DISMISS_FAILED, copy.failed)), shown)
    }

    /** As [aFailureAfterANewVisitIsSaidOnThePage], with a question asked again by then: that question is left alone. */
    @Test fun aLateFailureLeavesTheNextQuestionAlone() = runTest {
        hold = CompletableDeferred()
        result = ClashApprovalResult.Failed("x", null)
        model.press(state, day.key)
        val running = launch { model.confirm(session) { state } }
        runCurrent()
        model.reset()
        model.press(state, day.key)
        hold!!.complete(Unit)
        running.join()
        assertEquals(DismissQuestion(ask.title, ask.detail, copy), model.question.first())
        assertEquals(1, shown.size)
    }

    /** A new visit forgets the question the last one left open. */
    @Test fun aNewVisitHasNoQuestion() = runTest {
        model.press(state, day.key)
        model.reset()
        assertNull(model.question.first())
        assertTrue(shown.isEmpty())
    }
}
