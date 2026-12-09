package us.projectplanner.android.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.cannedWriteRules

/** Mark as read with a stand-in engine (web notificationReadWriteFields: `{ set: { isRead: true } }` or null). */
class NotificationReadWriterTest {
    private val engine = CannedEngine(cannedWriteRules + mapOf(
        "notificationReadWriteFields" to { a ->
            if (a[0].jsonObject["isRead"]?.jsonPrimitive?.content == "true") JsonNull
            else JsonObject(mapOf("set" to JsonObject(mapOf("isRead" to JsonPrimitive(true)))))
        },
    ))
    private val sink = FakeSink()
    private val online = MutableStateFlow(true)

    private fun kotlinx.coroutines.test.TestScope.reads(e: CannedEngine = engine) =
        NotificationReadWriter(e, FirestoreWriter(e, sink, PendingWrites(), waitMillis = 1_000), online, backgroundScope)

    @Test fun anUnreadRowWritesIsReadOnlyWithNoMetadata() = runTest {
        assertEquals(NotificationReadWriter.Result.Sending, reads().markRead("o1", "n1", wasRead = false, uid = "u1"))
        testScheduler.runCurrent()
        val (path, fields) = sink.written.single()
        assertEquals("organizations/o1/notifications/n1", path)
        assertEquals(mapOf("isRead" to true), fields)
    }

    @Test fun anAlreadyReadRowWritesNothing() = runTest {
        assertEquals(NotificationReadWriter.Result.AlreadyRead, reads().markRead("o1", "n1", wasRead = true, uid = "u1"))
        testScheduler.runCurrent()
        assertTrue(sink.written.isEmpty())
    }

    @Test fun offlineNothingIsWritten() = runTest {
        online.value = false
        assertEquals(NotificationReadWriter.Result.Offline, reads().markRead("o1", "n1", wasRead = false, uid = "u1"))
        testScheduler.runCurrent()
        assertTrue(sink.written.isEmpty())
    }

    @Test fun withoutARulebookAnswerNothingIsWritten() = runTest {
        val bare = CannedEngine(cannedWriteRules)
        assertEquals(NotificationReadWriter.Result.RulesUnavailable, reads(bare).markRead("o1", "n1", wasRead = false, uid = "u1"))
        testScheduler.runCurrent()
        assertTrue(sink.written.isEmpty())
    }

    @Test fun aBadIdWritesNothing() = runTest {
        assertEquals(NotificationReadWriter.Result.RulesUnavailable, reads().markRead("o1", "a/b", wasRead = false, uid = "u1"))
        assertEquals(NotificationReadWriter.Result.RulesUnavailable, reads().markRead("", "n1", wasRead = false, uid = "u1"))
        testScheduler.runCurrent()
        assertTrue(sink.written.isEmpty())
    }
}
