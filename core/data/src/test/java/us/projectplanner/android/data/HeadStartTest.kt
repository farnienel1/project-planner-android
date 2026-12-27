package us.projectplanner.android.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The read that warms the connection while the rules start ([headStart], from `ProjectPlannerApp.onCreate`): one, of their own account. */
class HeadStartTest {
    private class Reader(private val answer: () -> DocumentRead) : DocumentReader {
        val asked = mutableListOf<String>()
        override suspend fun serverThenCache(path: String): DocumentRead = error("never this phone's copy")
        override suspend fun serverOnly(path: String): DocumentRead {
            asked += path
            return answer()
        }
    }

    @Test fun theirOwnAccountIsReadOnceFromTheServer() = runBlocking {
        for (answer in listOf(DocumentRead.Found(mapOf("firstName" to "Ann"), fromCache = false), DocumentRead.Missing, DocumentRead.Failed(Exception("offline")))) {
            val reader = Reader { answer }
            headStart("ann") { reader }
            assertEquals("$answer", listOf("users/ann"), reader.asked)
        }
    }

    @Test fun nothingIsReadWhenNobodyIsSignedIn() = runBlocking {
        headStart(null) { error("Firestore is not even opened") }
    }

    @Test fun whateverGoesWrongStaysHere() = runBlocking {
        headStart("ann") { throw IllegalStateException("no Firestore") }
        headStart("ann") { Reader { throw IllegalArgumentException("a bad path") } }
        val stopped = runCatching { headStart("ann") { Reader { throw CancellationException("the app is closing") } } }
        assertTrue("$stopped", stopped.exceptionOrNull() is CancellationException)
    }
}
