package us.projectplanner.android.data.push

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal
import us.projectplanner.android.data.write.cannedWriteRules

/**
 * "Send test notification" (parity A19, RULEBOOK §13 `push_test`) with a stand-in engine and sink. The canned answers
 * copy web lib/canonical (notificationRecipients.ts `pushTestRecipients`, notificationPreferences.ts
 * `PUSH_TEST_NOTICE_TYPE`, offlinePolicy.ts, createWrites.ts `notificationCreateDocument`) for the cases used; the real
 * rulebook answers them on the emulator (core/rulebook PushTokenRulesTest, NoticeRulesTest).
 */
class PushTestSenderTest {
    private fun text(e: JsonElement?) = (e as? JsonPrimitive)?.takeIf { it.isString }?.content

    /** The `stored` each `notificationCreateDocument` call was given. */
    private val storedArgs = mutableListOf<String>()

    private val rules: Map<String, (JsonArray) -> JsonElement> = mapOf(
        "PUSH_TEST_NOTICE_TYPE" to { _ -> JsonPrimitive("push_test") },
        "PUSH_TEST_NOTICE_TITLE" to { _ -> JsonPrimitive("Test notification") },
        "PUSH_TEST_NOTICE_MESSAGE" to { _ -> JsonPrimitive("If you can read this on your phone, notifications are working.") },
        // As the rulebook: the signed-in user only.
        "pushTestRecipients" to { a -> JsonArray(listOfNotNull(text(a[0])?.trim()?.takeIf { it.isNotEmpty() }).map(::JsonPrimitive)) },
        // As the rulebook: an action not in OFFLINE_ACTIONS is online only.
        "offlineAvailability" to { _ -> JsonPrimitive("onlineOnly") },
        "OFFLINE_ONLINE_ONLY_MESSAGE" to { _ -> JsonPrimitive("Connect to the internet to change this") },
        "OFFLINE_PENDING_SYNC_LABEL" to { _ -> JsonPrimitive("Pending sync") },
        // As the rulebook (P190): the row whole, `createdAt` the server time, no write metadata.
        "notificationCreateDocument" to { a ->
            val i = a[0].jsonObject
            storedArgs += a[1].jsonPrimitive.content
            val set = LinkedHashMap<String, JsonElement>()
            for (k in listOf("organizationId", "type", "title", "message", "userId", "actorUserId")) set[k] = i[k]!!
            set["relatedId"] = i["relatedId"] ?: JsonNull
            set["isRead"] = JsonPrimitive(false)
            JsonObject(mapOf(
                "ok" to JsonPrimitive(true),
                "documentId" to i["id"]!!,
                "set" to JsonObject(set),
                "timestampFields" to JsonArray(emptyList()),
                "serverTimeFields" to JsonArray(listOf(JsonPrimitive("createdAt"))),
                "withWriteMetadata" to JsonPrimitive(false),
            ))
        },
    )

    private val sink = FakeSink()
    private val online = MutableStateFlow(true)
    private var authUid: String? = "uid-ann"

    private fun sender(engine: CannedEngine = CannedEngine(cannedWriteRules + rules)) = PushTestSender(
        engine = engine,
        writer = FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000),
        registrar = null,
        online = online,
        currentUid = { authUid },
        newId = { "ROW-1" },
    )

    @Test fun oneRowGoesToTheSignedInUserWithNoMetadata() = runTest {
        assertEquals(PushTestResult.Sent, sender().send("o1", "uid-ann"))
        val (path, fields, merge) = sink.sets.single()
        assertEquals("organizations/o1/notifications/ROW-1", path)
        assertFalse("a create is a plain set", merge)
        assertEquals("push_test", fields["type"])
        assertEquals("Test notification", fields["title"])
        assertEquals("If you can read this on your phone, notifications are working.", fields["message"])
        assertEquals("uid-ann", fields["userId"])
        assertEquals("uid-ann", fields["actorUserId"])
        assertEquals(null, fields["relatedId"])
        assertEquals("SERVER_TIME", fields["createdAt"])
        assertFalse(fields.containsKey("updatedBy"))
        assertFalse(fields.containsKey("id"))
        assertEquals(listOf("missing"), storedArgs)
    }

    @Test fun offlineNothingIsWrittenAndTheRulebooksWordsAreShown() = runTest {
        online.value = false
        assertEquals(PushTestResult.OnlineOnly("Connect to the internet to change this"), sender().send("o1", "uid-ann"))
        assertTrue(sink.written.isEmpty())
    }

    @Test fun withoutAnOrganisationOrAnAccountNothingIsWritten() = runTest {
        assertEquals(PushTestResult.NoOrganisation, sender().send(null, "uid-ann"))
        assertEquals(PushTestResult.NoOrganisation, sender().send(" ", "uid-ann"))
        assertEquals(PushTestResult.NotSignedIn, sender().send("o1", null))
        authUid = null
        assertEquals(PushTestResult.NotSignedIn, sender().send("o1", "uid-ann"))
        assertTrue(sink.written.isEmpty())
    }

    @Test fun aProfileThatIsNotTheSignedInAccountIsRefused() = runTest {
        // iOS: the row would go where no token is saved.
        assertEquals(PushTestResult.AccountMismatch("uid-ann", "uid-old"), sender().send("o1", "uid-old"))
        assertTrue(sink.written.isEmpty())
    }

    @Test fun withoutARulebookAnswerNothingIsWritten() = runTest {
        for (missing in listOf("pushTestRecipients", "PUSH_TEST_NOTICE_TYPE", "PUSH_TEST_NOTICE_TITLE", "PUSH_TEST_NOTICE_MESSAGE", "offlineAvailability", "notificationCreateDocument")) {
            val result = sender(CannedEngine(cannedWriteRules + (rules - missing))).send("o1", "uid-ann")
            assertEquals(missing, PushTestResult.RulesUnavailable, result)
        }
        assertTrue(sink.written.isEmpty())
    }

    @Test fun aRecipientOtherThanTheSignedInUserIsNeverWritten() = runTest {
        val bob: (JsonArray) -> JsonElement = { JsonArray(listOf(JsonPrimitive("uid-bob"))) }
        val other = rules + ("pushTestRecipients" to bob)
        assertEquals(PushTestResult.RulesUnavailable, sender(CannedEngine(cannedWriteRules + other)).send("o1", "uid-ann"))
        assertTrue(sink.written.isEmpty())
    }

    @Test fun aServerRefusalSaysWhy() = runTest {
        sink.answerAtOnce = Result.failure(Refusal("permission-denied"))
        val result = sender().send("o1", "uid-ann")
        assertTrue(result.toString(), result is PushTestResult.Failed)
    }

    @Test fun aWriteTheServerDoesNotConfirmInTimeIsPendingSync() = runTest {
        sink.answerAtOnce = null
        assertEquals(PushTestResult.PendingSync("Pending sync"), sender().send("o1", "uid-ann"))
        assertEquals(1, sink.sets.size)
    }
}
