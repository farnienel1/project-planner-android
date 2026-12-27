package us.projectplanner.android.data

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.cannedReasons
import java.util.concurrent.TimeoutException

/** The email claims read where `userEmailClaimPath` says and as `parseUserEmailClaim` says (P61), with canned answers. */
class FirestoreLinkedRowReadsTest {
    private val rules: Map<String, (JsonArray) -> JsonElement> = mapOf(
        "userEmailClaimPath" to { a -> a[1].jsonPrimitive.content.let { if ('/' in it) JsonNull else JsonPrimitive("claims/$it") } },
        "parseUserEmailClaim" to { a -> a[0].jsonObject["userId"] ?: JsonNull },
    )

    private class Reader(private val documents: Map<String, DocumentRead>) : DocumentReader {
        val asked = mutableListOf<String>()
        override suspend fun serverThenCache(path: String): DocumentRead {
            asked += path
            return documents[path] ?: DocumentRead.Missing
        }
        override suspend fun serverOnly(path: String): DocumentRead = error("not used")
    }

    private val reader = Reader(mapOf(
        "claims/a@x.test" to DocumentRead.Found(mapOf("userId" to "u1"), fromCache = false),
        "claims/b@x.test" to DocumentRead.Found(mapOf("other" to 1L), fromCache = false),
        "claims/broken@x.test" to DocumentRead.Failed(IllegalStateException("offline")),
    ))

    @Test fun eachClaimIsReadWhereTheRuleSays() = runTest {
        val reads = FirestoreLinkedRowReads(CannedEngine(rules), reader)
        assertEquals(LinkedRowClaims.Read(mapOf("a@x.test" to "u1")), reads.emailClaims("org1", listOf("a@x.test", "b/c@x.test", "b@x.test", "gone@x.test")))
        assertEquals("no path, no read", listOf("claims/a@x.test", "claims/b@x.test", "claims/gone@x.test"), reader.asked)
        assertEquals("none could be read", LinkedRowClaims.Read(null), reads.emailClaims("org1", listOf("broken@x.test")))
        assertEquals("read, and nobody's", LinkedRowClaims.Read(emptyMap()), reads.emailClaims("org1", listOf("gone@x.test")))
        assertEquals(LinkedRowClaims.Read(null), reads.emailClaims("org1", emptyList()))
    }

    /** Shown after "Saved. Updating your Operatives record failed:", so in plain words. */
    @Test fun aRowThatCouldNotBeReadSaysWhy() = runTest {
        val row = operativeRowPath("org1", "op1")
        suspend fun read(error: Exception, engine: CannedEngine = CannedEngine(rules + cannedReasons)) =
            FirestoreLinkedRowReads(engine, Reader(mapOf(row to DocumentRead.Failed(error)))).storedRow("org1", "op1")
        assertEquals(StoredRowRead.Failed("Check your connection and try again."), read(TimeoutException("took longer than 8s")))
        assertEquals("nothing a person can do", StoredRowRead.Failed("Please try again."), read(IllegalStateException("offline")))
        assertEquals("no rulebook answer", StoredRowRead.Failed("Please try again."), read(TimeoutException("took longer than 8s"), CannedEngine(rules)))
    }

    @Test fun withoutTheRulesNothingIsRead() = runTest {
        for (missing in rules.keys) {
            assertEquals(LinkedRowClaims.RulesUnavailable, FirestoreLinkedRowReads(CannedEngine(rules - missing), reader).emailClaims("org1", listOf("a@x.test")))
        }
    }
}
