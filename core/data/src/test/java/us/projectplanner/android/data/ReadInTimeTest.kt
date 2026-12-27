package us.projectplanner.android.data

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import kotlin.time.Duration.Companion.seconds

/** A read from the server that takes too long says so in the rulebook's words (`READ_TIMED_OUT_MESSAGE`); any other failure in plain words too, never the platform's ([PlainReasonsTest]). */
class ReadInTimeTest {
    private val engine = CannedEngine(mapOf<String, (JsonArray) -> JsonElement>("READ_TIMED_OUT_MESSAGE" to { JsonPrimitive("Too slow.") }))

    @Test fun aReadThatTakesTooLongSaysSoInTheRulebooksWords() = runTest {
        assertEquals(ServerRead.Failed(null, "Too slow."), readInTime<Int>(engine, 15.seconds) { awaitCancellation() })
        assertEquals("no words: still failed", ServerRead.Failed(null, "Please try again."), readInTime<Int>(CannedEngine(emptyMap()), 15.seconds) { awaitCancellation() })
    }

    @Test fun anAnswerAndAFailureAreAsTheyCome() = runTest {
        assertEquals(ServerRead.Found(3), readInTime(engine, 15.seconds) { 3 })
        assertEquals(ServerRead.Failed(null, "Please try again."), readInTime<Int>(engine, 15.seconds) { error("no network") })
        assertTrue("the words are only for a slow read", "READ_TIMED_OUT_MESSAGE" !in engine.calls)
    }
}
