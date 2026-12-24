package us.projectplanner.android.ui.pay

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.EntryReviewRequest
import us.projectplanner.android.data.ManagerAction
import us.projectplanner.android.data.ManagerSaveOutcome
import us.projectplanner.android.data.SheetDetail
import us.projectplanner.android.data.SheetReview
import us.projectplanner.android.data.SheetReviewer
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.feedback.FeedbackDecision
import us.projectplanner.android.ui.feedback.SaveFeedback

/** The order of a reviewer's saves (RULEBOOK §8 1.171.0): the next one waits until the page shows the last. */
@OptIn(ExperimentalCoroutinesApi::class)
class ReviewSavesTest {
    private val who = SheetReviewer(reviewer = true, subjectSelfSigned = false)
    private fun stored(note: String) = JsonObject(mapOf("managerNote" to JsonPrimitive(note)))
    private fun page(id: String, note: String): PageState<SheetDetail> = PageState.Ready(SheetDetail(
        documentId = id, personName = "Ollie Op", startDayKey = "2026-11-30", endDayKey = "2026-12-06", revisionLabel = "", exists = true, bucket = "awaiting",
        operativeSigned = true, operativeSignedBy = "Ollie Op", operativeSignedDayKey = "2026-12-07", managerSigned = false, managerSignedBy = "", managerSignedDayKey = null,
        payVisible = true, priceWork = emptyList(), expenses = emptyList(), labourTotal = null, extrasTotal = null, total = null, managerNote = null,
        review = SheetReview(who, canDecide = true, request = EntryReviewRequest(id, "ollie", listOf("ollie"), "2026-11-30", "2026-12-06", who, stored(note))),
    ))

    private val played = mutableListOf<SaveFeedback?>()
    private val a = MutableStateFlow(page("a", "before"))
    private val b = MutableStateFlow(page("b", "before"))
    private fun TestScope.saves() = ReviewSaves(backgroundScope) { played += it }.apply { page("a", a); page("b", b) }

    /** One press that answers [answer] at once, and whether it was taken. */
    private fun TestScope.press(saves: ReviewSaves, sheet: String = "a", key: String = "expense:e1", answer: ReviewAnswer = ReviewAnswer(null, wrote = true)): Boolean {
        var taken = false
        saves.save(sheet, key) { taken = true; answer }
        runCurrent()
        return taken
    }

    /** The reviewer pressed nothing: a signed copy built again whose answer was lost says nothing. Every other outcome, and every press, still does. */
    @Test fun aSignedCopyBuiltAgainWithoutAnAnswerIsLeftUnsaid() {
        assertTrue(isLeftUnsaid(ManagerAction.RebuildSignedCopy, ManagerSaveOutcome.Unconfirmed))
        for (told in listOf(ManagerSaveOutcome.Saved, ManagerSaveOutcome.RulesUnavailable, ManagerSaveOutcome.Offline("offline"), ManagerSaveOutcome.Failed("no"))) {
            assertFalse("$told", isLeftUnsaid(ManagerAction.RebuildSignedCopy, told))
        }
        for (pressed in listOf(ManagerAction.SignOff("png"), ManagerAction.ApproveLine("op-b1-normal"))) {
            assertFalse("$pressed", isLeftUnsaid(pressed, ManagerSaveOutcome.Unconfirmed))
        }
    }

    /** Failed before: the buttons came back at once, and a quick second press was compared with a page from before the first. */
    @Test fun theNextPressWaitsForThePageToShowTheLast() = runTest {
        val saves = saves()
        assertTrue(press(saves))
        assertEquals("its box closes and it is heard at once", "expense:e1" to listOf(FeedbackDecision.save(true)), saves.state.value.closed to played)
        assertEquals("the page still says Saving", "expense:e1", saves.state.value.busy)
        assertFalse("and takes no other press", press(saves, key = "expense:e2"))
        // The page loses the signal for a moment: that is no newer sheet.
        a.value = PageState.Loading
        runCurrent()
        assertEquals("expense:e1", saves.state.value.busy)
        a.value = page("a", "with e1 approved")
        runCurrent()
        assertNull(saves.state.value.busy)
        assertEquals("a screen drawn after a rotation still learns what closed", "expense:e1", saves.state.value.closed)
        assertTrue(press(saves, key = "expense:e2"))
    }

    @Test fun itStopsWaitingAfterTenSeconds() = runTest {
        val saves = saves()
        press(saves)
        advanceTimeBy(NEXT_PAGE_LIMIT_MS - 1)
        runCurrent()
        assertEquals("expense:e1", saves.state.value.busy)
        advanceTimeBy(1)
        runCurrent()
        assertNull(saves.state.value.busy)
        assertTrue(press(saves))
    }

    /** Refused, or so already: there is nothing for the page to show. */
    @Test fun nothingIsWaitedForWhenNothingWasWritten() = runTest {
        val saves = saves()
        press(saves, answer = ReviewAnswer("Connect to the internet to change this"))
        assertEquals("Connect to the internet to change this" to "expense:e1", saves.state.value.let { it.message to it.entryKey })
        assertNull("a refused amount keeps its box", saves.state.value.closed)
        press(saves, answer = ReviewAnswer(null))
        assertEquals("already as asked: the box closes", SheetReviewUi(documentId = "a", entryKey = "expense:e1", closed = "expense:e1"), saves.state.value)
        press(saves, answer = ReviewAnswer("This timesheet changed after you opened it.", closes = true))
        assertEquals("the new figures are looked at first", "expense:e1", saves.state.value.closed)
        assertEquals("This timesheet changed after you opened it.", saves.state.value.message)
        assertEquals(listOf(false, true, false).map { FeedbackDecision.save(it) }, played)
    }

    @Test fun anotherSheetWaitsOnlyWhileASaveRuns() = runTest {
        val saves = saves()
        val answer = CompletableDeferred<ReviewAnswer>()
        saves.save("a", "expense:e1") { answer.await() }
        runCurrent()
        assertFalse("one save at a time", press(saves, "b"))
        answer.complete(ReviewAnswer(null, wrote = true))
        runCurrent()
        assertFalse(press(saves, "a"))
        assertTrue("a only waits for its page", press(saves, "b", key = "priceWork:p1", answer = ReviewAnswer("Not saved.")))
        // The page of a shows its save now: b's words stay.
        a.value = page("a", "with e1 approved")
        runCurrent()
        assertEquals(listOf("b", "Not saved.", null), saves.state.value.let { listOf(it.documentId, it.message, it.busy) })
    }

    /** A page that is not open has nothing to wait for, and another person sees nothing of the last one's. */
    @Test fun aSheetWithoutAPageAndAnotherPerson() = runTest {
        val saves = saves()
        press(saves, "c")
        assertNull(saves.state.value.busy)
        press(saves)
        saves.clear()
        a.value = page("a", "with e1 approved")
        runCurrent()
        assertEquals(SheetReviewUi(), saves.state.value)
    }

    /** Another sheet's page or box opened while a save runs leaves it alone (`PayViewModel.reviewOpened`); another person never sees its answer. */
    @Test fun anAnswerFindsItsSheetButNotAnotherPerson() = runTest {
        val saves = saves()
        val first = CompletableDeferred<ReviewAnswer>()
        saves.save("a", "expense:e1") { first.await() }
        runCurrent()
        for (sheet in listOf("b", "a")) saves.state.value = saves.state.value.opened(sheet)
        assertEquals("still saving", SheetReviewUi(documentId = "a", busy = "expense:e1"), saves.state.value)
        first.complete(ReviewAnswer("Not saved."))
        runCurrent()
        assertEquals(SheetReviewUi(documentId = "a", message = "Not saved.", entryKey = "expense:e1"), saves.state.value)
        assertEquals("the other sheet's page shows none of it", SheetReviewUi(), saves.state.value.forSheet("b"))

        val second = CompletableDeferred<ReviewAnswer>()
        saves.save("a", "expense:e2") { second.await() }
        runCurrent()
        saves.clear()
        assertTrue("another person waits for nobody", press(saves, "a", key = "priceWork:p1", answer = ReviewAnswer("Connect to the internet to change this")))
        val theirs = saves.state.value
        assertEquals("priceWork:p1", theirs.entryKey)
        second.complete(ReviewAnswer(null, wrote = true))
        runCurrent()
        assertEquals("their words stay", theirs, saves.state.value)
    }

    @Test fun openingABoxAnswersTheLastRefusalUnlessItAsksWhetherItWasSaved() {
        val refused = SheetReviewUi(documentId = "a", message = "Not saved.", entryKey = "sign", closed = "sign")
        assertEquals(SheetReviewUi(), refused.opened("a"))
        assertEquals("another sheet's", refused, refused.opened("b"))
        assertEquals(refused.copy(asksWhetherSaved = true), refused.copy(asksWhetherSaved = true).opened("a"))
        assertEquals(SheetReviewUi(documentId = "a", busy = "sign"), SheetReviewUi(documentId = "a", busy = "sign").opened("a"))
    }

    @Test fun anotherSheetThanTheOneSentIsWaitedFor() = runTest {
        assertTrue(nextPageAfter(flowOf(stored("before"), null, stored("after")), stored("before")))
        assertFalse("never shown", nextPageAfter(MutableStateFlow(stored("before")), stored("before")))
        assertEquals(NEXT_PAGE_LIMIT_MS, testScheduler.currentTime)
    }
}
