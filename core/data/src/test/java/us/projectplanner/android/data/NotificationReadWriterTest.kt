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

/**
 * Mark as read with a stand-in engine (web notificationReadWriteFields: `{ set: { isRead: true } }` or null;
 * `offlineAvailability('notifications.mark_read')` is `allowedOffline` from 1.124.0, P39).
 */
class NotificationReadWriterTest {
    private var markReadOffline = "allowedOffline"
    private val readRules: Map<String, (kotlinx.serialization.json.JsonArray) -> kotlinx.serialization.json.JsonElement> = mapOf(
        "notificationReadWriteFields" to { a ->
            if (a[0].jsonObject["isRead"]?.jsonPrimitive?.content == "true") JsonNull
            else JsonObject(mapOf("set" to JsonObject(mapOf("isRead" to JsonPrimitive(true)))))
        },
        "offlineAvailability" to { a ->
            JsonPrimitive(if (a[0].jsonPrimitive.content == NotificationReadWriter.MARK_READ_ACTION) markReadOffline else "onlineOnly")
        },
        "OFFLINE_ONLINE_ONLY_MESSAGE" to { _ -> JsonPrimitive("You're offline.") },
    )
    private val engine = CannedEngine(cannedWriteRules + readRules)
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

    private fun row(id: String, isRead: Boolean) =
        InboxRow(id, type = "booked_onto_job", title = "Title", message = "Message", detail = null, createdAtMs = null, isRead = isRead, destination = null)

    /** "Mark all read": only the rows not read yet, each as a tap writes it. */
    @Test fun markAllReadWritesEveryUnreadRow() = runTest {
        val rows = listOf(row("n1", isRead = false), row("n2", isRead = true), row("n3", isRead = false))
        assertEquals(NotificationReadWriter.Result.Sending, reads().markAllRead("o1", rows, uid = "u1"))
        testScheduler.runCurrent()
        assertEquals(listOf("n1", "n3").map { "organizations/o1/notifications/$it" to mapOf("isRead" to true) }, sink.written)
        assertEquals(NotificationReadWriter.Result.AlreadyRead, reads().markAllRead("o1", listOf(row("n2", isRead = true)), uid = "u1"))
        assertEquals(NotificationReadWriter.Result.RulesUnavailable, reads(CannedEngine(cannedWriteRules)).markAllRead("o1", rows, uid = "u1"))
        testScheduler.runCurrent()
        assertEquals(2, sink.written.size)
    }

    @Test fun offlineTheRowIsMarkedReadAsTheRulebookAllows() = runTest {
        // P39 (1.124.0): `notifications.mark_read` is allowed offline; Firestore holds the write until it can send it.
        online.value = false
        sink.answerAtOnce = null
        assertEquals(NotificationReadWriter.Result.Sending, reads().markRead("o1", "n1", wasRead = false, uid = "u1"))
        testScheduler.runCurrent()
        val (path, fields) = sink.written.single()
        assertEquals("organizations/o1/notifications/n1", path)
        assertEquals(mapOf("isRead" to true), fields)
        assertTrue("asked the rulebook", "offlineAvailability" in engine.calls)
    }

    @Test fun offlineNothingIsWrittenWhenTheRulebookKeepsItOnlineOnly() = runTest {
        markReadOffline = "onlineOnly"
        online.value = false
        assertEquals(NotificationReadWriter.Result.Offline, reads().markRead("o1", "n1", wasRead = false, uid = "u1"))
        testScheduler.runCurrent()
        assertTrue(sink.written.isEmpty())
    }

    @Test fun withoutAnOfflineAnswerNothingIsWritten() = runTest {
        val noGate = CannedEngine(cannedWriteRules + (readRules - "offlineAvailability"))
        assertEquals(NotificationReadWriter.Result.RulesUnavailable, reads(noGate).markRead("o1", "n1", wasRead = false, uid = "u1"))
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
        assertEquals(NotificationReadWriter.Result.Invalid, reads().markRead("o1", "a/b", wasRead = false, uid = "u1"))
        assertEquals(NotificationReadWriter.Result.Invalid, reads().markRead("", "n1", wasRead = false, uid = "u1"))
        testScheduler.runCurrent()
        assertTrue(sink.written.isEmpty())
    }
}
