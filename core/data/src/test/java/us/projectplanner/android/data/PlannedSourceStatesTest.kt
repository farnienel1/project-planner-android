package us.projectplanner.android.data

import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.rulebook.StoredDocument

/** The flags [FirestorePlannedListener] gives the data check: `pendingWrites` and `serverAnswered` (iOS ledger twin). */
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
}
