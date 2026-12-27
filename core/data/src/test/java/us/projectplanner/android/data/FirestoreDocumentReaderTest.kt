package us.projectplanner.android.data

import com.google.firebase.firestore.Source
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** When a document is answered from this phone's own copy, and when not ([FirestoreDocumentReader]). */
@OptIn(ExperimentalCoroutinesApi::class)
class FirestoreDocumentReaderTest {
    private val path = "organizations/o1/clients/c1"
    private val fresh = DocumentRead.Found(mapOf("name" to "Now"), fromCache = false)
    private val copy = DocumentRead.Found(mapOf("name" to "Kept"), fromCache = true)
    private val refusal = DocumentRead.Failed(IllegalStateException("not allowed"), refused = true)

    /** Where each read was sent, in order. */
    private val asked = mutableListOf<Source>()

    private fun reader(cache: suspend () -> DocumentRead = { copy }, server: suspend () -> DocumentRead) = FirestoreDocumentReader { at, source ->
        assertEquals(path, at)
        asked += source
        if (source == Source.SERVER) server() else cache()
    }

    @Test fun theServersAnswerNeedsNoCopy() = runTest {
        for (answer in listOf(fresh, DocumentRead.Missing)) {
            asked.clear()
            assertEquals(answer, reader { answer }.serverThenCache(path))
            assertEquals(listOf(Source.SERVER), asked)
        }
    }

    /** Failed before: the copy came back as if nothing had been refused. */
    @Test fun aRefusedReadIsRefusedAndTheCopyIsNotAskedFor() = runTest {
        val read = reader { refusal }.serverThenCache(path)
        assertTrue("got $read", (read as DocumentRead.Failed).refused)
        assertEquals(listOf(Source.SERVER), asked)
    }

    @Test fun withNoConnectionTheCopyAnswers() = runTest {
        assertEquals(copy, reader { error("offline") }.serverThenCache(path))
        assertEquals(listOf(Source.SERVER, Source.CACHE), asked)
    }

    @Test fun aServerThatTakesTooLongLeavesItToTheCopy() = runTest {
        assertEquals(copy, reader { awaitCancellation() }.serverThenCache(path))
        assertEquals(8_000L, currentTime)
    }

    @Test fun withNeitherItSaysWhyTheServerDidNotAnswer() = runTest {
        val read = reader(cache = { error("no copy") }) { error("offline") }.serverThenCache(path) as DocumentRead.Failed
        assertEquals("offline", read.error.message)
        assertFalse(read.refused)
    }

    /** The session's own reads and a notice this phone wrote ask for it by name. */
    @Test fun onlyWhoAsksForItGetsTheCopyAfterARefusal() = runTest {
        assertEquals(copy, reader { refusal }.serverThenCacheEvenRefused(path))
        assertEquals("refused, and nothing here either", refusal, reader(cache = { error("no copy") }) { refusal }.serverThenCacheEvenRefused(path))
        assertEquals(copy, reader { error("offline") }.serverThenCacheEvenRefused(path))
        assertEquals(fresh, reader { fresh }.serverThenCacheEvenRefused(path))
    }

    @Test fun theServerAloneIsNeverTheCopy() = runTest {
        assertTrue(reader { error("offline") }.serverOnly(path) is DocumentRead.Failed)
        assertTrue(reader { awaitCancellation() }.serverOnly(path) is DocumentRead.Failed)
        assertEquals(2_500L, currentTime)
        assertEquals(listOf(Source.SERVER, Source.SERVER), asked)
    }
}
