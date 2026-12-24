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

    @Test
    fun aDocumentThatIsNotAListReplacesWhateverTheSource() {
        val s = PlannedSourceStates(1)
        s.attached(0)
        s.snapshot(0, docs("org"), fromCache = false, pendingWrites = false, liveMerge = false)
        s.snapshot(0, emptyList(), fromCache = true, pendingWrites = false, liveMerge = false)
        assertEquals(emptyList<String>(), s.rows().documents.map { it.id })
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
    }

    /** A listener that names no sources: the whole answer's flags. */
    @Test
    fun withoutSourcesTheWholeAnswerSpeaks() {
        assertEquals(SourceAnswer.Failed, PlannedRows(emptyList(), fromCache = false, failedSources = 1).source(0))
        assertEquals(SourceAnswer.Waiting, PlannedRows(emptyList(), fromCache = true, failedSources = 0).source(0))
        assertEquals(SourceAnswer.Server, PlannedRows(emptyList(), fromCache = false, failedSources = 0).source(0))
    }
}
