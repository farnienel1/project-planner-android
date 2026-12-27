package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal
import us.projectplanner.android.data.write.cannedWriteRules

/**
 * Starting an update to your own exported timesheet ([OwnTimesheetRevisions]) with a stand-in for
 * `timesheetRevisionCreateFields`; its real answers are `OwnTimesheetRevisionRulesTest`'s, the security rules
 * `OwnTimesheetRevisionRulesEmulatorTest`'s.
 */
class OwnTimesheetRevisionsTest {
    private val base = "timesheet_u1_1794787200"
    private val rev = "${base}_rev1"
    private fun path(id: String) = "organizations/org1/settings/$id"
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private val session = Session("u1", "sam@example.test", "org1", "Acme", "Europe/London", "operative", json("""{"id":"u1"}"""), JsonObject(emptyMap()))
    private val exported = json("""{"userId":"u1","weekStart":{"seconds":1794787200,"nanoseconds":0},"exportedAt":{"seconds":1796120130,"nanoseconds":5}}""")
    private val made = json(
        """{"documentId":"$rev","revision":1,"fields":{"userId":"u1","weekStart":{"seconds":1794787200,"nanoseconds":7},"expenseEntries":[{"id":"e1","date":{"seconds":1794900000,"nanoseconds":0}}],
            "revisionOf":"$base","revision":1,"previousVersionId":"$base","revisionCreatedBy":"u1"},
            "timestampFields":["weekStart","expenseEntries.0.date"],"serverTimestampFields":["revisionCreatedAt","updatedAt"]}""",
    )
    private var asked: JsonObject? = null

    private fun rules(answer: JsonElement? = made): Map<String, (JsonArray) -> JsonElement> = cannedWriteRules + mapOf<String, (JsonArray) -> JsonElement>(
        "offlineAvailability" to { _ -> JsonPrimitive("onlineOnly") },
        "OFFLINE_ONLINE_ONLY_MESSAGE" to { _ -> JsonPrimitive("Connect to the internet to change this") },
        "TIMESHEET_REVISION_NOT_EXPORTED_MESSAGE" to { _ -> JsonPrimitive("Not exported.") },
    ) + answer?.let { mapOf<String, (JsonArray) -> JsonElement>("timesheetRevisionCreateFields" to { a -> asked = a[0].jsonObject; it }) }.orEmpty()

    private class Rig(val sink: FakeSink, val revisions: OwnTimesheetRevisions)

    private fun rig(rules: Map<String, (JsonArray) -> JsonElement> = rules(), online: Boolean = true, stored: Map<String, JsonObject> = mapOf(base to exported)): Rig {
        val engine = CannedEngine(rules)
        val sink = FakeSink()
        stored.forEach { (id, doc) -> sink.docs[path(id)] = doc }
        val writer = FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000)
        return Rig(sink, OwnTimesheetRevisions(engine, writer, OfflineGate(engine), MutableStateFlow(online), CoroutineScope(Dispatchers.Unconfined)))
    }

    @Test fun theUpdateIsWrittenWholeAsTheRuleSaysAndTheExportedVersionIsLeftAlone() = runTest {
        val r = rig()
        assertEquals(OwnRevisionOutcome.Open(rev, created = true), r.revisions.start(session, base))
        val input = asked!!
        assertEquals(exported, input["previous"]!!.jsonObject["data"])
        assertEquals(listOf(JsonPrimitive(base), JsonPrimitive("u1"), JsonPrimitive(true)), listOf(input["previous"]!!.jsonObject["documentId"], input["writerUserId"], input["writerIsSubject"]))
        val (where, fields) = r.sink.committed.single().single()
        assertEquals(path(rev), where)
        // Each copied time goes back as it was stored, to the nanosecond: the security rules compare every copied field.
        assertEquals(r.sink.timestamp(1_794_787_200, 7), fields!!["weekStart"])
        assertEquals(r.sink.timestamp(1_794_900_000, 0), ((fields["expenseEntries"] as List<*>).single() as Map<*, *>)["date"])
        assertEquals(listOf("u1", base, base, "SERVER_TIME", "SERVER_TIME", "android"), listOf("revisionCreatedBy", "revisionOf", "previousVersionId", "revisionCreatedAt", "updatedAt", "updatedFrom").map(fields::get))
        assertTrue(r.sink.committedUpdates.isEmpty())
        assertEquals(exported, r.sink.docs[path(base)])
    }

    /** A second press, another device's update, or a press whose answer was lost: the one update is opened. */
    @Test fun anUpdateThatIsThereIsOpenedNeverWrittenAgain() = runTest {
        val r = rig()
        r.sink.lostReplies.addLast(null)
        assertEquals(OwnRevisionOutcome.Open(rev, created = false), r.revisions.start(session, base))
        assertEquals(OwnRevisionOutcome.Open(rev, created = false), r.revisions.start(session, base))
        assertEquals(1, r.sink.committed.flatten().size)
    }

    @Test fun aSheetThatIsNotExportedOrIsGoneIsRefused() = runTest {
        assertEquals(OwnRevisionOutcome.Refused("Not exported."), rig(rules(JsonNull)).revisions.start(session, base))
        val gone = rig(stored = emptyMap())
        assertEquals(OwnRevisionOutcome.Refused("Not exported."), gone.revisions.start(session, base))
        assertTrue(gone.sink.committed.all { it.isEmpty() })
    }

    @Test fun offlineOrWithoutTheRulesNothingIsWritten() = runTest {
        val offline = rig(online = false)
        assertEquals(OwnRevisionOutcome.Offline("Connect to the internet to change this"), offline.revisions.start(session, base))
        assertEquals(0, offline.sink.transactionRuns)
        for (r in listOf(rig(rules(null)), rig(rules() - "TIMESHEET_REVISION_NOT_EXPORTED_MESSAGE"), rig(rules(JsonObject(made - "timestampFields"))))) {
            assertEquals(OwnRevisionOutcome.RulesUnavailable, r.revisions.start(session, base))
            assertTrue(r.sink.committed.all { it.isEmpty() })
        }
    }

    @Test fun aRefusalOfTheServersIsSaidAndASignalThatWentIsOffline() = runTest {
        val refused = rig().apply { sink.transactionErrors.addLast(Refusal("permission-denied")) }
        assertEquals(OwnRevisionOutcome.Failed("The update could not be made. The server refused it."), refused.revisions.start(session, base))
        val cut = rig().apply { sink.transactionErrors.addLast(Refusal("unavailable")) }
        assertEquals(OwnRevisionOutcome.Offline("Connect to the internet to change this"), cut.revisions.start(session, base))
    }

    @Test fun oneAtATime() = runTest {
        val r = rig()
        r.sink.holdTransactions = true
        val first = async { r.revisions.start(session, base) }
        runCurrent()
        assertEquals(OwnRevisionOutcome.AlreadyRunning, r.revisions.start(session, base))
        r.sink.heldTransaction!!()
        assertEquals(OwnRevisionOutcome.Open(rev, created = true), first.await())
    }
}
