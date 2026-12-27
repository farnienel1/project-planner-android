package us.projectplanner.android.data

import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.rulebook.StoredDocument

/**
 * The flags [FirestorePlannedListener] gives the data check: `pendingWrites` and `serverAnswered` (iOS ledger twin), and
 * RULEBOOK §27's cache-snapshot rule on each source's rows (known issue #85; iOS `DataParityListenerLedger.record`
 * merges each part, DataParityListenerLedger.swift:73).
 */
class PlannedSourceStatesTest {
    private fun docs(vararg ids: String) = ids.map { StoredDocument(it, JsonObject(emptyMap())) }

    @Test
    fun noServerAnswerUntilEverySourceHasOne() {
        val s = PlannedSourceStates(2)
        s.attached(0); s.attached(1)
        assertFalse(s.rows().serverAnswered)
        s.snapshot(0, docs("a"), fromCache = true, pendingWrites = false)
        s.snapshot(1, docs("b"), fromCache = false, pendingWrites = false)
        assertFalse(s.rows().serverAnswered)
        s.snapshot(0, docs("a"), fromCache = false, pendingWrites = false)
        val rows = s.rows()
        assertTrue(rows.serverAnswered)
        assertFalse(rows.fromCache)
        assertEquals(listOf("a", "b"), rows.documents.map { it.id })
    }

    /** One source for each of an operative's jobs: the first document is a list without the others. */
    @Test
    fun everySourceSpokeOnlyWhenEachHasSaidSomething() {
        val s = PlannedSourceStates(3)
        (0..2).forEach(s::attached)
        s.snapshot(0, docs("a"), fromCache = false, pendingWrites = false)
        assertFalse(s.rows().everySourceSpoke)
        s.failed(1)
        assertFalse("one still says nothing", s.rows().everySourceSpoke)
        s.snapshot(2, docs(), fromCache = true, pendingWrites = false)
        assertTrue("a failure and this phone's copy count", s.rows().everySourceSpoke)
        assertFalse("which is not the server's answer", s.rows().serverAnswered)
        s.attached(1)
        assertTrue("asked again: it has spoken", s.rows().everySourceSpoke)
        s.waiting(1)
        assertFalse("another read in its place has not", s.rows().everySourceSpoke)
    }

    @Test
    fun ownUnconfirmedWriteKeepsTheServerAnswerButFlagsPendingWrites() {
        val s = PlannedSourceStates(1)
        s.attached(0)
        s.snapshot(0, docs("a"), fromCache = false, pendingWrites = false)
        s.snapshot(0, docs("a", "b"), fromCache = true, pendingWrites = true)
        val rows = s.rows()
        assertTrue(rows.pendingWrites)
        assertTrue(rows.serverAnswered)
        assertTrue(rows.fromCache)
        s.snapshot(0, docs("a", "b"), fromCache = false, pendingWrites = false)
        assertFalse(s.rows().pendingWrites)
    }

    @Test
    fun failedSourceCountsAsAnsweredWithItsLastRowsAsOnIos() {
        val s = PlannedSourceStates(1)
        s.attached(0)
        s.snapshot(0, docs("a"), fromCache = false, pendingWrites = false)
        s.failed(0)
        val rows = s.rows()
        assertTrue(rows.serverAnswered)
        assertEquals(1, rows.failedSources)
        assertEquals(listOf("a"), rows.documents.map { it.id })
    }

    /** A colleague whose account the server hides from now on is hidden, not gone: what was read of them stays. */
    @Test
    fun whatWasReadStaysWhenTheServerRefusesItLater() {
        val s = PlannedSourceStates(1)
        s.attached(0)
        s.snapshot(0, docs("a"), fromCache = false, pendingWrites = false)
        s.failed(0, denied = true)
        assertTrue(s.rows().refused)
        assertEquals(listOf("a"), s.rows().documents.map { it.id })
    }

    @Test
    fun reattachAfterAnErrorWaitsForItsOwnServerAnswer() {
        val s = PlannedSourceStates(1)
        s.attached(0)
        s.snapshot(0, docs("a"), fromCache = false, pendingWrites = false)
        s.failed(0)
        s.attached(0) // the retry
        assertTrue("still failed: counted with its last rows", s.rows().serverAnswered)
        s.snapshot(0, docs("a"), fromCache = true, pendingWrites = false)
        assertFalse("the retry's cache answer is not a server answer", s.rows().serverAnswered)
        s.snapshot(0, docs("a", "c"), fromCache = false, pendingWrites = false)
        assertTrue(s.rows().serverAnswered)
    }

    @Test
    fun fallbackWithoutTheDateBoundWaitsForItsOwnServerAnswer() {
        val s = PlannedSourceStates(1)
        s.attached(0)
        s.snapshot(0, docs("a"), fromCache = false, pendingWrites = false)
        s.attached(0) // FAILED_PRECONDITION: the same source listens without the bound
        assertFalse(s.rows().serverAnswered)
    }

    @Test
    fun refusedJobDocumentIsAnsweredAndNotListed() {
        val s = PlannedSourceStates(2)
        s.attached(0); s.attached(1)
        s.snapshot(0, docs("a"), fromCache = false, pendingWrites = false)
        s.refused(1)
        val rows = s.rows()
        assertTrue(rows.serverAnswered)
        assertEquals(0, rows.failedSources)
        assertEquals(listOf("a"), rows.documents.map { it.id })
    }

    /** A manager's page without the variations' settings copies, which the rules refuse them: nothing failed, no retry. */
    @Test
    fun aRefusalIsAnAnswerWhereThePageWorksWithoutTheSource() {
        val s = PlannedSourceStates(1)
        s.attached(0)
        assertFalse("not asked again", s.queryStopped(0, refused = true, refusalAnswers = true))
        val rows = s.rows()
        assertEquals(0, rows.failedSources)
        assertFalse(rows.fromCache)
        assertTrue(rows.serverAnswered)
        assertTrue(rows.documents.isEmpty())
    }

    @Test
    fun anyOtherErrorOfThatSourceStillCountsAndIsRetried() {
        val s = PlannedSourceStates(1)
        s.attached(0)
        s.snapshot(0, docs("a"), fromCache = false, pendingWrites = false)
        assertTrue("asked again", s.queryStopped(0, refused = false, refusalAnswers = true))
        assertEquals(1, s.rows().failedSources)
        assertEquals("keeps what it had", listOf("a"), s.rows().documents.map { it.id })
        // Asked again, and refused this time: the failure is over.
        s.attached(0)
        assertFalse(s.queryStopped(0, refused = true, refusalAnswers = true))
        assertEquals(0, s.rows().failedSources)
        assertTrue(s.rows().documents.isEmpty())
    }

    @Test
    fun aRefusalOfAnyOtherQueryStillCountsAndIsRetried() {
        val s = PlannedSourceStates(1)
        s.attached(0)
        assertTrue(s.queryStopped(0, refused = true, refusalAnswers = false))
        assertEquals(1, s.rows().failedSources)
    }

    // MARK: RULEBOOK §27 cache snapshots (known issue #85)

    @Test
    fun partialCacheSnapshotOnlyAddsAndUpdates() {
        val s = PlannedSourceStates(1)
        s.attached(0)
        s.snapshot(0, docs("a", "b", "c"), fromCache = false, pendingWrites = false)
        s.snapshot(0, docs("b", "d").take(1), fromCache = true, pendingWrites = false)
        assertEquals(listOf("a", "b", "c"), s.rows().documents.map { it.id })
    }

    @Test
    fun emptyCacheSnapshotNeverEmptiesTheSource() {
        val s = PlannedSourceStates(1)
        s.attached(0)
        s.snapshot(0, docs("a", "b"), fromCache = false, pendingWrites = false)
        s.snapshot(0, emptyList(), fromCache = true, pendingWrites = false)
        val rows = s.rows()
        assertEquals(listOf("a", "b"), rows.documents.map { it.id })
        assertTrue("its flags still follow the snapshot", rows.fromCache)
    }

    @Test
    fun onlyAServerSnapshotRemovesARow() {
        val s = PlannedSourceStates(1)
        s.attached(0)
        s.snapshot(0, docs("a", "b", "c"), fromCache = false, pendingWrites = false)
        s.snapshot(0, docs("a"), fromCache = true, pendingWrites = false)
        assertEquals(listOf("a", "b", "c"), s.rows().documents.map { it.id })
        s.snapshot(0, docs("a"), fromCache = false, pendingWrites = false)
        assertEquals(listOf("a"), s.rows().documents.map { it.id })
        s.snapshot(0, emptyList(), fromCache = false, pendingWrites = false)
        assertEquals(emptyList<String>(), s.rows().documents.map { it.id })
    }

    @Test
    fun eachSourceIsMergedOnItsOwn() {
        val s = PlannedSourceStates(2)
        s.attached(0); s.attached(1)
        s.snapshot(0, docs("a", "b"), fromCache = false, pendingWrites = false)
        s.snapshot(1, docs("c", "d"), fromCache = false, pendingWrites = false)
        s.snapshot(1, docs("d"), fromCache = true, pendingWrites = false)
        s.snapshot(0, docs("a"), fromCache = false, pendingWrites = false)
        assertEquals(listOf("a", "c", "d"), s.rows().documents.map { it.id })
    }

    @Test
    fun retryAfterAnErrorMergesItsFirstCacheSnapshotIntoTheRowsItKept() {
        val s = PlannedSourceStates(1)
        s.attached(0)
        s.snapshot(0, docs("a", "b", "c"), fromCache = false, pendingWrites = false)
        s.failed(0)
        s.attached(0)
        s.snapshot(0, docs("b"), fromCache = true, pendingWrites = false)
        assertEquals(listOf("a", "b", "c"), s.rows().documents.map { it.id })
        assertFalse(s.rows().serverAnswered)
    }

    /** Retry with no signal. Fails without the fix: the phone's own empty copy read as "none", so Tasks said "No active tasks". */
    @Test
    fun aFailedSourceThatHoldsNothingStaysFailedOnThePhonesEmptyCopy() {
        for (list in listOf(true, false)) {
            val s = PlannedSourceStates(1)
            s.attached(0)
            s.failed(0, denied = true)
            s.attached(0)
            s.snapshot(0, emptyList(), fromCache = true, pendingWrites = false, liveMerge = list)
            assertEquals(listOf(1, true, true, SourceAnswer.Failed), s.rows().let { listOf(it.failedSources, it.refused, it.fromCache, it.source(0)) })
            assertTrue("a Retry still waits for it", s.isFailed(0))
            s.snapshot(0, emptyList(), fromCache = false, pendingWrites = false, liveMerge = list)
            assertEquals("the server says there is nothing", listOf(0, false, SourceAnswer.Server), s.rows().let { listOf(it.failedSources, it.refused, it.source(0)) })
        }
        // A copy with something in it is shown, and an empty copy of a source that never failed is still being waited for.
        val s = PlannedSourceStates(2)
        s.failed(0)
        s.snapshot(0, docs("a"), fromCache = true, pendingWrites = false)
        s.snapshot(1, emptyList(), fromCache = true, pendingWrites = false)
        assertEquals(listOf(0, listOf(SourceAnswer.Waiting, SourceAnswer.Waiting)), s.rows().let { listOf(it.failedSources, it.sources) })
    }

    @Test
    fun aDocumentThatIsNotAListReplacesWhateverTheSource() {
        val s = PlannedSourceStates(1)
        s.attached(0)
        s.snapshot(0, docs("org"), fromCache = false, pendingWrites = false, liveMerge = false)
        s.snapshot(0, emptyList(), fromCache = true, pendingWrites = false, liveMerge = false)
        assertEquals(emptyList<String>(), s.rows().documents.map { it.id })
    }

    /** Fails without the fix: refused once and asked again without a signal, the company on screen lost its zone and currency. */
    @Test
    fun theOrganisationStaysWhenThePhonesOwnCopyHasNothing() {
        val s = PlannedSourceStates(1)
        fun copy(vararg ids: String, fromCache: Boolean) = s.snapshot(0, docs(*ids), fromCache, pendingWrites = false, liveMerge = false, outlivesEmptyCopy = true)
        s.attached(0)
        copy("org", fromCache = false)
        s.failed(0, denied = true)
        s.attached(0)
        copy(fromCache = true)
        assertEquals(listOf(listOf("org"), 1, true, true), s.rows().let { r -> listOf(r.documents.map { it.id }, r.failedSources, r.refused, r.fromCache) })
        // The phone's copy with something in it is an answer, as before.
        copy("org", fromCache = true)
        assertEquals(listOf(listOf("org"), 0, true), s.rows().let { r -> listOf(r.documents.map { it.id }, r.failedSources, r.fromCache) })
        copy(fromCache = false)
        assertEquals("the server says that it is gone", listOf(emptyList<String>(), 0, false), s.rows().let { r -> listOf(r.documents.map { it.id }, r.failedSources, r.fromCache) })
    }

    /** Annual leave → Team reads several people in one listener: each source's own answer is told apart. */
    @Test
    fun eachSourceSaysWhereItStands() {
        val s = PlannedSourceStates(4)
        (0..3).forEach(s::attached)
        s.snapshot(0, docs("a"), fromCache = false, pendingWrites = false)
        s.snapshot(1, docs("b"), fromCache = true, pendingWrites = false)
        s.failed(2)
        s.refused(3)
        assertEquals(listOf(SourceAnswer.Server, SourceAnswer.Waiting, SourceAnswer.Failed, SourceAnswer.Refused), s.rows().sources)
        // Allowed again: its answer counts.
        s.snapshot(3, docs(), fromCache = false, pendingWrites = false)
        assertEquals(SourceAnswer.Server, s.rows().source(3))
        // Refused once more, then asked again on a re-attach and failed for another reason: failed, not refused.
        s.refused(3)
        s.attached(3)
        s.failed(3)
        assertEquals(SourceAnswer.Failed, s.rows().source(3))
        // A single document that stopped for another reason than the rules: answered for the list, but said to have failed.
        s.refused(3, SourceAnswer.Failed)
        assertEquals(SourceAnswer.Failed, s.rows().source(3))
    }

    /** A listener that names no sources: the whole answer's flags. */
    @Test
    fun withoutSourcesTheWholeAnswerSpeaks() {
        assertEquals(SourceAnswer.Failed, PlannedRows(emptyList(), fromCache = false, failedSources = 1).source(0))
        assertEquals(SourceAnswer.Waiting, PlannedRows(emptyList(), fromCache = true, failedSources = 0).source(0))
        assertEquals(SourceAnswer.Server, PlannedRows(emptyList(), fromCache = false, failedSources = 0).source(0))
    }

    /** The signal went: a list the server had given is the phone's copy again. Not one still loading or being retried. */
    @Test
    fun theSignalIsLostOnlyOnceTheServerHadAnswered() {
        val s = PlannedSourceStates(2)
        s.attached(0); s.attached(1)
        s.snapshot(0, docs("a"), fromCache = true, pendingWrites = false)
        assertFalse("still loading", s.rows().signalLost)
        s.snapshot(0, docs("a"), fromCache = false, pendingWrites = false)
        s.snapshot(1, docs("b"), fromCache = false, pendingWrites = false)
        assertFalse(s.rows().signalLost)
        s.snapshot(1, docs("b"), fromCache = true, pendingWrites = false)
        assertTrue(s.rows().signalLost)
        s.failed(1)
        assertFalse("being retried", s.rows().signalLost)
        s.attached(1)
        s.snapshot(1, docs("b"), fromCache = true, pendingWrites = false)
        assertFalse("attached again: loading", s.rows().signalLost)
    }

    /** This phone's own unsent booking is not a lost signal, though the list is not the server's until it is confirmed. */
    @Test
    fun anOwnUnsentWriteIsNotALostSignal() {
        val s = PlannedSourceStates(1)
        s.attached(0)
        s.snapshot(0, docs("a"), fromCache = false, pendingWrites = false)
        s.snapshot(0, docs("a", "b"), fromCache = false, pendingWrites = true)
        assertTrue(s.rows().fromCache)
        assertFalse(s.rows().signalLost)
        s.snapshot(0, docs("a", "b"), fromCache = true, pendingWrites = true)
        assertTrue("written with no signal", s.rows().signalLost)
    }

    /** One chunk of three ids: "a", "gone" and "b", as [plannedSources] gives it with its single-value reads. */
    private fun chunk() = PlannedSlots(listOf(listOf("a", "gone", "b")), { ids -> ids.map { listOf(it) } }, { ids -> ids.singleOrNull() })

    /** Web `queryIdsSkippingRefused`: one refused id never takes the others asked with it off the list. */
    @Test
    fun aRefusedGroupIsAskedOneByOneAndOnlyTheRefusedIdIsLeftOut() {
        val slots = chunk()
        assertEquals(1, slots.first)
        slots.states.attached(0)
        assertTrue("nothing has answered yet", slots.states.rows().fromCache)
        assertEquals(listOf(1, 2, 3), slots.refused(0))
        assertEquals("the ids asked on their own have not answered", List(3) { SourceAnswer.Waiting }, slots.states.rows().sources.drop(slots.first))
        assertEquals(listOf(listOf("a"), listOf("gone"), listOf("b")), (1..3).map { slots.all[it] })
        slots.states.snapshot(1, docs("sheet-a"), fromCache = false, pendingWrites = false)
        assertEquals("left out for good: nothing more to ask", emptyList<Int>(), slots.refused(2))
        assertTrue("b has not answered, so the list is not whole", slots.states.rows().fromCache)
        slots.states.snapshot(3, docs("sheet-b"), fromCache = false, pendingWrites = false)
        val rows = slots.states.rows()
        assertEquals(listOf("sheet-a", "sheet-b"), rows.documents.map { it.id })
        assertFalse(rows.fromCache)
        assertEquals("a refusal that was skipped is not a failure", 0, rows.failedSources)
        assertEquals("but it is named", listOf("gone"), rows.skipped)
        assertTrue(rows.serverAnswered)
    }

    @Test
    fun aSkippedIdThatAnswersLaterIsNoLongerNamed() {
        val slots = chunk()
        slots.refused(0); slots.refused(2)
        slots.states.attached(2)
        assertEquals(listOf("gone"), slots.states.rows().skipped)
        slots.states.snapshot(2, docs("sheet-gone"), fromCache = false, pendingWrites = false)
        assertEquals(emptyList<String>(), slots.states.rows().skipped)
    }

    /** What is signed or paid from asks without `skipRefused`: a refusal there stays a failed read. */
    @Test
    fun aReadThatMayNotBeSkippedStaysAFailure() {
        val slots = PlannedSlots(listOf(listOf("a", "gone")), { emptyList() }, { null })
        slots.states.attached(0)
        assertEquals(null, slots.refused(0))
        slots.states.failed(0)
        assertEquals(1, slots.states.rows().failedSources)
        assertTrue(slots.states.rows().fromCache)
    }

    /** What a Retry asks again: a source that failed, and a job document that was refused or gone; never one that works. */
    @Test
    fun aFailedOrStoppedSourceIsKnownUntilItAnswers() {
        val s = PlannedSourceStates(3)
        (0..2).forEach(s::attached)
        s.failed(0)
        s.refused(1)
        s.snapshot(2, docs("a"), fromCache = false, pendingWrites = false)
        assertEquals(listOf(true, false, false), (0..2).map(s::isFailed))
        assertEquals(listOf(false, true, false), (0..2).map(s::isStopped))
        s.snapshot(0, docs("b"), fromCache = false, pendingWrites = false)
        s.snapshot(1, docs("c"), fromCache = false, pendingWrites = false)
        assertFalse(s.isFailed(0))
        assertFalse(s.isStopped(1))
    }
}
