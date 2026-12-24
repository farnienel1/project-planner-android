package us.projectplanner.android.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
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
import us.projectplanner.android.rulebook.text

/**
 * The reminder lines of a job's deadlines (A77, P679) with a stand-in for `deadlineReminderRowPlan` in the shape of the
 * contract's samples; the real one is asked on the emulator (core/rulebook `LocalReminderRulesTest`, `DeadlineRulesEmulatorTest`).
 */
class DeadlineReminderRowsTest {
    private fun obj(text: String) = Json.parseToJsonElement(text).jsonObject

    private val planned = mutableListOf<JsonObject>()

    /** Two rows for everybody on the deadline, their ids from its own. */
    private val plan: (JsonArray) -> JsonElement = { args ->
        val input = args[0].jsonObject.also { planned += it }
        val deadline = input.getValue("deadline").jsonObject
        val org = input.text("organizationId")
        JsonArray(deadline.getValue("assigneeUserIds").jsonArray.map { it.jsonPrimitive.content }.flatMap { person ->
            listOf("REMINDER" to "deadline_reminder", "DUE" to "deadline_due").map { (kind, type) ->
                val id = "$kind-${deadline.text("id")}-${person.uppercase()}"
                obj(
                    """{"id":"$id","path":"organizations/$org/notifications/$id","timestampFields":["createdAt"],"createOnly":true,
                    "set":{"organizationId":"$org","type":"$type","title":"Deadline due today","message":"${input.text("jobName")}: ${deadline.text("title")}",
                    "userId":"$person","relatedId":"${deadline.text("id")}","isRead":false,"createdAt":1800000000000}}""",
                )
            }
        })
    }

    private val sink = FakeSink()
    private val reads = mutableListOf<String>()
    private val stored = mutableMapOf<String, DocumentRead>()
    private val reader = object : DocumentReader {
        override suspend fun serverThenCache(path: String): DocumentRead = error("only the server's own copy counts")
        override suspend fun serverOnly(path: String): DocumentRead {
            reads += path
            return stored[path] ?: DocumentRead.Missing
        }
    }
    private val online = MutableStateFlow(true)
    private var signedIn: String? = "u-pat"
    private val logged = mutableListOf<String>()
    private val session = Session("u-pat", null, "o1", "Acme", "Europe/London", "manager", JsonObject(emptyMap()), JsonObject(emptyMap()))

    private fun TestScope.rows(rules: Map<String, (JsonArray) -> JsonElement> = cannedWriteRules + ("deadlineReminderRowPlan" to plan)): DeadlineReminderRows {
        val engine = CannedEngine(rules)
        return DeadlineReminderRows(engine, reader, FirestoreWriter(engine, sink, PendingWrites()), online, backgroundScope, { signedIn }, refused = { it.error is Refusal }) { logged += it }
    }

    private fun deadline(id: String, vararg people: String) =
        JsonObject(mapOf("id" to JsonPrimitive(id), "title" to JsonPrimitive("First fix"), "assigneeUserIds" to JsonArray(people.map(::JsonPrimitive))))

    private fun job(vararg deadlines: JsonObject) =
        DeadlineReminderJob("Lancelot Place · P-104", deadlines.toList(), listOf(obj("""{"id":"u-pat"}""")), listOf(obj("""{"id":"OP-1"}""")))

    private fun path(id: String) = "organizations/o1/notifications/$id"

    @Test fun eachMissingRowIsWrittenAsTheRulebookGaveIt() = runTest {
        rows().write(session, job(deadline("D1", "u-pat", "u-mia")))
        runCurrent()
        assertEquals(listOf("REMINDER-D1-U-PAT", "DUE-D1-U-PAT", "REMINDER-D1-U-MIA", "DUE-D1-U-MIA").map(::path), sink.sets.map { it.first })
        val (_, fields, merge) = sink.sets.first()
        assertFalse("written whole", merge)
        assertEquals("its own moment, not the server's", "TIMESTAMP(1800000000000)", fields["createdAt"])
        assertEquals("nobody caused it, and no write metadata", setOf("organizationId", "type", "title", "message", "userId", "relatedId", "isRead", "createdAt"), fields.keys)
        assertEquals("Lancelot Place · P-104: First fix", fields["message"])
        val input = planned.single()
        assertEquals("Europe/London", input.text("timeZone"))
        assertEquals("u-pat", input.getValue("roster").jsonArray.single().jsonObject.text("id"))
        assertEquals("OP-1", input.getValue("catalogue").jsonArray.single().jsonObject.text("id"))
        assertEquals(emptyList<String>(), logged)
    }

    @Test fun aStoredRowIsLeftAloneReadOrNot() = runTest {
        stored[path("REMINDER-D1-U-PAT")] = DocumentRead.Found(mapOf("isRead" to true), fromCache = false)
        rows().write(session, job(deadline("D1", "u-pat")))
        runCurrent()
        assertEquals(listOf(path("DUE-D1-U-PAT")), sink.sets.map { it.first })
    }

    /** Somebody else's row: the server does not show it. It is written, and the rules refuse that when it is there already. */
    @Test fun aRowThePersonMayNotReadIsWrittenAndARefusalMeansItIsThere() = runTest {
        val refused = DocumentRead.Failed(Refusal("permission-denied"))
        listOf("REMINDER-D1-U-MIA", "DUE-D1-U-MIA").forEach { stored[path(it)] = refused }
        sink.answerAtOnce = Result.failure(Refusal("permission-denied"))
        val rows = rows()
        rows.write(session, job(deadline("D1", "u-mia")))
        runCurrent()
        assertEquals(2, sink.sets.size)
        rows.write(session, job(deadline("D1", "u-mia")))
        runCurrent()
        assertEquals("not tried again", 2, sink.sets.size)
        assertEquals(emptyList<String>(), logged)
    }

    /** No signal, or no answer in time: written blind, a line this person has read would be unread again. */
    @Test fun aRowThatCouldNotBeReadWaitsForTheNextTime() = runTest {
        stored[path("DUE-D1-U-PAT")] = DocumentRead.Failed(IllegalStateException("took too long"))
        val rows = rows()
        rows.write(session, job(deadline("D1", "u-pat")))
        runCurrent()
        assertEquals(listOf(path("REMINDER-D1-U-PAT")), sink.sets.map { it.first })
        assertEquals(listOf("deadline reminders: 1 not written"), logged)
        stored.clear()
        rows.write(session, job(deadline("D1", "u-pat")))
        runCurrent()
        assertEquals(listOf("REMINDER-D1-U-PAT", "DUE-D1-U-PAT").map(::path), sink.sets.map { it.first })
    }

    @Test fun eachIsReadOncePerAppRunAndSomebodyAddedGetsTheirs() = runTest {
        val rows = rows()
        rows.write(session, job(deadline("D1", "u-pat")))
        rows.write(session, job(deadline("D1", "u-pat", "u-mia"), deadline("D2", "u-pat")))
        runCurrent()
        assertEquals("one read each", reads.distinct(), reads)
        assertEquals(6, reads.size)
        assertEquals(6, sink.sets.size)
    }

    @Test fun offlineOrSignedOutNothingIsReadOrWritten() = runTest {
        val rows = rows()
        online.value = false
        rows.write(session, job(deadline("D1", "u-pat")))
        runCurrent()
        assertTrue(planned.isEmpty())
        online.value = true
        signedIn = "u-mia"
        rows.write(session, job(deadline("D1", "u-pat")))
        runCurrent()
        assertEquals(emptyList<String>(), reads)
        assertTrue(sink.written.isEmpty())
    }

    @Test fun aRefusedConnectionIsTriedAgain() = runTest {
        sink.answerAtOnce = Result.failure(Refusal("unavailable"))
        val rows = rows()
        rows.write(session, job(deadline("D1", "u-pat")))
        runCurrent()
        assertEquals(listOf("deadline reminders: 2 not written"), logged)
        sink.answerAtOnce = Result.success(Unit)
        rows.write(session, job(deadline("D1", "u-pat")))
        runCurrent()
        assertEquals(4, sink.sets.size)
    }

    /** No answer, or one without what makes it safe to write: nothing at all, never half of a plan. */
    @Test fun withoutARulebookAnswerNothingIsWritten() = runTest {
        rows(cannedWriteRules).write(session, job(deadline("D1", "u-pat")))
        for (field in listOf("path", "id", "set", "timestampFields", "createOnly")) {
            val without = { args: JsonArray -> JsonArray(plan(args).jsonArray.map { JsonObject(it.jsonObject - field) }) }
            rows(cannedWriteRules + ("deadlineReminderRowPlan" to without)).write(session, job(deadline("D1", "u-pat")))
        }
        runCurrent()
        assertTrue(sink.written.isEmpty())
        assertEquals(List(6) { "deadline reminders: no rulebook answer; not written" }, logged)
    }
}
