package us.projectplanner.android.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.ArrayUnionMarker
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal
import us.projectplanner.android.data.write.cannedWriteRules
import java.io.File

/**
 * "Remind pending" ([ToolboxReminderSender], parity A54, RULEBOOK §39 P472). The rulebook's answers are the contract's own
 * samples (`toolboxTalkReminder`), read from the mirrored fixture; core/rulebook ToolboxSignRulesTest runs the real pack
 * on the emulator.
 */
class ToolboxReminderSenderTest {
    private fun answer(name: String): JsonObject = contract
        .single { it["function"]!!.jsonPrimitive.content == "toolboxTalkReminder" && it["name"]!!.jsonPrimitive.content.startsWith(name) }["expected"]!!.jsonObject

    private val phones = answer("the phones")
    private val nobody = answer("a scheduled talk")

    private val asked = mutableListOf<JsonObject>()
    private val sink = FakeSink()
    private val online = MutableStateFlow(true)
    private val rowsWritten = mutableListOf<JsonObject>()
    private var noticeReport: (JsonObject) -> NoticeReport = { NoticeReport(written = 1) }
    private var clock = 1_797_422_400_000L

    private fun obj(text: String) = Json.parseToJsonElement(text).jsonObject

    private val sender = obj("""{"id":"mgr","email":"m@x.test"}""")
    private val session = Session("mgr-uid", "m@x.test", "o1", "TEST", "Europe/London", "manager", sender, JsonObject(emptyMap()))
    private val path = "organizations/o1/settings/healthSafety_projects_JOB-1"
    private val olderPath = "organizations/o1/settings/healthSafety_JOB-1"
    private val roster = listOf(obj("""{"id":"u-1"}"""), obj("""{"id":"mgr"}"""))
    private val request = ToolboxRemindRequest("JOB-1", false, "THIS-WEEK", roster)
    private val stored = obj("""{"issues":[{"id":"other"},{"id":"this-week","talkId":"up-1","publishAtMs":5}],"talks":[{"id":"up-1"}],"signatures":[{"id":"s1","issueId":"this-week"}],"ramsDocuments":[{"id":"r1"}]}""")

    private val builtIn = obj("""{"id":"TBT-GEN-001","title":"Ladders"}""")

    private fun rules(reminder: JsonObject): Map<String, (JsonArray) -> JsonElement> = cannedWriteRules + cannedTakeBack + mapOf(
        "healthSafetyDocumentIds" to { _ -> JsonArray(listOf("healthSafety_projects_JOB-1", "healthSafety_JOB-1").map(::JsonPrimitive)) },
        "offlineAvailability" to { _ -> JsonPrimitive("onlineOnly") },
        "OFFLINE_ONLINE_ONLY_MESSAGE" to { _ -> JsonPrimitive("You need a connection.") },
        "normalizeDocumentId" to { a -> JsonPrimitive(a[0].jsonPrimitive.content.trim().lowercase()) },
        // The reader's rows are the stored ones here; both copies' rows are joined.
        "parseHealthSafetyDocument" to { a -> a[0] },
        "mergeHealthSafetyRowCopies" to { a -> JsonArray(a[0].jsonArray + a[1].jsonArray) },
        // The library has one talk; an uploaded one is not in it.
        "toolboxTalkById" to { a -> if (a[0].jsonObject["talkId"] == builtIn["id"]) builtIn else JsonNull },
        "toolboxReminderTalkTitle" to { a -> asked += a[0].jsonObject; JsonPrimitive("Safe Isolation") },
        "toolboxTalkReminder" to { a -> asked += a[0].jsonObject; reminder },
    )

    private fun TestScope.sender(reminder: JsonObject = phones, rules: Map<String, (JsonArray) -> JsonElement> = rules(reminder)): ToolboxReminderSender {
        val engine = CannedEngine(rules)
        var next = 0
        return ToolboxReminderSender(
            engine, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), online,
            notices = { _, _, inputs, _ ->
                // The notices are written only once the server has the stamps.
                assertTrue(sink.committedUpdates.isNotEmpty())
                rowsWritten += inputs
                noticeReport(inputs.single())
            },
            scope = backgroundScope, nowMs = { clock++ }, newId = { "ID-${++next}" },
        )
    }

    @Test fun theUnsignedAreStampedAtTheirOwnFieldsAndEachIsToldOnce() = runTest {
        sink.docs[path] = stored
        assertEquals(ToolboxRemindOutcome.Sent(1), sender().remind(session, request))

        val (written, fields) = sink.committedUpdates.single()
        assertEquals(path, written)
        // Only the rulebook's own field paths, never a whole entry: a signature made meanwhile is kept.
        val entry = { key: String -> listOf("id", "issueId", "userId", "reminderSentAt").map { "signatureRecords.$key.$it" } }
        assertEquals((entry("this-week__u-1") + entry("this-week__mgr") + listOf("signatures", "updatedBy", "updatedFrom", "updatedAt")).toSet(), fields.keys)
        assertEquals("u-1", fields["signatureRecords.this-week__u-1.userId"])
        assertEquals("TIMESTAMP(1797422400000)", fields["signatureRecords.this-week__u-1.reminderSentAt"])
        val rows = (fields["signatures"] as ArrayUnionMarker).values.map { it as Map<*, *> }
        assertEquals(listOf("this-week-u-1", "this-week-mgr"), rows.map { it["id"] })
        assertEquals(listOf("TIMESTAMP(1797422400000)", "TIMESTAMP(1797422400000)"), rows.map { it["reminderSentAt"] })
        assertEquals("pending", rows.first()["status"])
        assertEquals("android", fields["updatedFrom"])

        // The sender is stamped too, but is not told of their own reminder.
        val notice = rowsWritten.single()
        assertEquals(JsonObject(phones["notices"]!!.jsonArray.single().jsonObject + obj("""{"id":"ID-1","organizationId":"o1","actorUserId":"mgr-uid"}""")), notice)
    }

    @Test fun theRulebookIsAskedAboutTheStoredTalkAndRows() = runTest {
        sink.docs[path] = stored
        sender().remind(session, request)
        val (title, reminder) = asked
        assertEquals(stored["issues"]!!.jsonArray[1], title["issue"])
        assertEquals(listOf(stored["talks"], stored["ramsDocuments"]), listOf(title["talks"], title["ramsDocuments"]))
        assertEquals(obj("""{"id":"this-week","publishAtMs":5}"""), reminder["issue"])
        assertEquals(stored["signatures"], reminder["signatures"])
        assertEquals(listOf(JsonPrimitive("Safe Isolation"), sender, JsonArray(roster)), listOf(reminder["talkTitle"], reminder["sender"], reminder["roster"]))
        assertEquals(listOf("JOB-1", "projects", "phone"), listOf("jobId", "jobCollection", "words").map { reminder[it]!!.jsonPrimitive.content })
    }

    /** A job may hold no copy of a talk from the library: the reminder still names it. */
    @Test fun aBuiltInTalkTheJobHasNoCopyOfIsNamedFromTheLibrary() = runTest {
        sink.docs[path] = JsonObject(stored + ("issues" to JsonArray(listOf(obj("""{"id":"this-week","talkId":"TBT-GEN-001"}""")))))
        assertEquals(ToolboxRemindOutcome.Sent(1), sender().remind(session, request))
        assertEquals("the job's own talks first", JsonArray(stored["talks"]!!.jsonArray + builtIn), asked.first()["talks"])
    }

    /** Firestore may run a transaction twice: the same moment and the same rows, and each person is told once. */
    @Test fun aTransactionRunTwiceStampsTheSameMoment() = runTest {
        sink.docs[path] = stored
        sink.lostReplies += null
        assertEquals(ToolboxRemindOutcome.Sent(1), sender().remind(session, request))
        assertEquals(2, sink.transactionRuns)
        assertEquals(1, sink.committedUpdates.map { it.second }.distinct().size)
        assertEquals(1, rowsWritten.size)
    }

    @Test fun aTalkOnlyOnTheOlderCopyIsStampedThere() = runTest {
        sink.docs[path] = obj("""{"issues":[{"id":"other"}],"signatures":[]}""")
        sink.docs[olderPath] = stored
        assertEquals(ToolboxRemindOutcome.Sent(1), sender().remind(session, request))
        assertEquals(olderPath, sink.committedUpdates.single().first)
    }

    @Test fun nobodyPendingWritesNothing() = runTest {
        sink.docs[path] = stored
        assertEquals(ToolboxRemindOutcome.NobodyPending, sender(nobody).remind(session, request))
        assertEquals(ToolboxRemindOutcome.Gone, sender(nobody).remind(session, request.copy(issueId = "removed")))
        sink.docs.clear()
        assertEquals(ToolboxRemindOutcome.Gone, sender(nobody).remind(session, request))
        assertTrue(sink.committedUpdates.isEmpty() && rowsWritten.isEmpty())
    }

    @Test fun onlyTheSenderPendingIsStampedAndNobodyIsTold() = runTest {
        sink.docs[path] = stored
        assertEquals(ToolboxRemindOutcome.NobodyPending, sender(JsonObject(phones + ("notices" to JsonArray(emptyList())))).remind(session, request))
        assertEquals(1, sink.committedUpdates.size)
        assertTrue(rowsWritten.isEmpty())
    }

    @Test fun aNoticeThatCouldNotBeWrittenIsCounted() = runTest {
        sink.docs[path] = stored
        noticeReport = { NoticeReport(notWritten = 1) }
        assertEquals(ToolboxRemindOutcome.Sent(1, notTold = 1), sender().remind(session, request))
        noticeReport = { error("no connection") }
        assertEquals(ToolboxRemindOutcome.Sent(1, notTold = 1), sender().remind(session, request))
    }

    @Test fun offlineNobodyIsReminded() = runTest {
        sink.docs[path] = stored
        online.value = false
        assertEquals(ToolboxRemindOutcome.Offline("You need a connection."), sender().remind(session, request))
        assertEquals(0, sink.transactionRuns)
        // The connection drops as it is sent.
        online.value = true
        sink.transactionErrors += Refusal("unavailable")
        assertEquals(ToolboxRemindOutcome.Offline("You need a connection."), sender().remind(session, request))
        assertTrue(rowsWritten.isEmpty())
    }

    @Test fun aRefusedSaveTellsNobody() = runTest {
        sink.docs[path] = stored
        sink.transactionErrors += Refusal("invalid-argument", OVER_THE_LIMIT)
        assertEquals("the job's page is full: the rulebook's words", ToolboxRemindOutcome.PageFull("PAGE FULL"), sender().remind(session, request))
        sink.transactionErrors += Refusal("permission-denied")
        assertTrue(sender().remind(session, request) is ToolboxRemindOutcome.Failed)
        assertTrue(rowsWritten.isEmpty())
    }

    @Test fun noRulesNoReminder() = runTest {
        sink.docs[path] = stored
        for (silent in listOf("offlineAvailability", "healthSafetyDocumentIds", "parseHealthSafetyDocument", "toolboxTalkById", "toolboxReminderTalkTitle", "toolboxTalkReminder")) {
            assertEquals(silent, ToolboxRemindOutcome.RulesUnavailable, sender(rules = rules(phones) - silent).remind(session, request))
        }
        assertTrue(sink.committedUpdates.isEmpty() && rowsWritten.isEmpty())
    }

    private companion object {
        val contract: List<JsonObject> by lazy {
            generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "core/rulebook/src/androidTest/assets/CrossPlatformContract.json") }.first { it.isFile }
                .let { Json.parseToJsonElement(it.readText()).jsonObject["ruleCalls"]!!.jsonArray.map { row -> row.jsonObject } }
        }
    }
}
