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
    /** Each row a transaction created, with its fields. */
    private val made get() = sink.committed.flatten()
    private val online = MutableStateFlow(true)
    private var signedIn: String? = "u-pat"
    private val logged = mutableListOf<String>()
    private val session = Session("u-pat", null, "o1", "Acme", "Europe/London", "manager", JsonObject(emptyMap()), JsonObject(emptyMap()))

    private fun TestScope.rows(rules: Map<String, (JsonArray) -> JsonElement> = cannedWriteRules + ("deadlineReminderRowPlan" to plan)): DeadlineReminderRows {
        val engine = CannedEngine(rules)
        return DeadlineReminderRows(engine, FirestoreWriter(engine, sink, PendingWrites()), online, backgroundScope, { signedIn }, refused = { (it.error as? Refusal)?.code == "permission-denied" }) { logged += it }
    }

    private fun deadline(id: String, vararg people: String) =
        JsonObject(mapOf("id" to JsonPrimitive(id), "title" to JsonPrimitive("First fix"), "assigneeUserIds" to JsonArray(people.map(::JsonPrimitive))))

    private fun job(vararg deadlines: JsonObject) =
        DeadlineReminderJob("Lancelot Place · P-104", deadlines.toList(), listOf(obj("""{"id":"u-pat"}""")), listOf(obj("""{"id":"OP-1"}""")))

    private fun path(id: String) = "organizations/o1/notifications/$id"

    /** Created in a transaction, which commits or fails at once: a plain write could wait on the phone and be sent much later. */
    @Test fun eachMissingRowIsCreatedAsTheRulebookGaveIt() = runTest {
        rows().write(session, job(deadline("D1", "u-pat", "u-mia")))
        runCurrent()
        assertEquals(listOf("REMINDER-D1-U-PAT", "DUE-D1-U-PAT", "REMINDER-D1-U-MIA", "DUE-D1-U-MIA").map(::path), made.map { it.first })
        assertTrue("nothing that could be queued", sink.written.isEmpty())
        val fields = made.first().second!!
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
        val read = obj("""{"isRead":true}""")
        sink.docs[path("REMINDER-D1-U-PAT")] = read
        rows().write(session, job(deadline("D1", "u-pat")))
        runCurrent()
        assertEquals(listOf(path("DUE-D1-U-PAT")), made.map { it.first })
        assertEquals(read, sink.docs[path("REMINDER-D1-U-PAT")])
        assertEquals("there already is done", emptyList<String>(), logged)
    }

    /** The server refuses to show a row that is not there, also this person's own. It is created. */
    @Test fun aRowThePersonMayNotReadIsWritten() = runTest {
        sink.refusesMissingRead = { true }
        rows().write(session, job(deadline("D1", "u-mia")))
        runCurrent()
        assertEquals(listOf("REMINDER-D1-U-MIA", "DUE-D1-U-MIA").map(::path), made.map { it.first })
    }

    /** Somebody else's row that is there: neither shown nor written over, and not tried again. */
    @Test fun aRefusedRowIsThereAlready() = runTest {
        sink.refusesMissingRead = { true }
        repeat(2) { sink.transactionErrors += Refusal("permission-denied") }
        val rows = rows()
        repeat(2) {
            rows.write(session, job(deadline("D1", "u-mia")))
            runCurrent()
        }
        assertEquals(2, sink.transactionRuns)
        assertTrue(made.isEmpty())
        assertEquals(emptyList<String>(), logged)
    }

    /** No signal: written blind, a line this person has read would be unread again. */
    @Test fun aRowThatCouldNotBeLookedForWaitsForTheNextTime() = runTest {
        sink.refusesMissingRead = { if (it == path("DUE-D1-U-PAT")) throw Refusal("unavailable") else false }
        val rows = rows()
        rows.write(session, job(deadline("D1", "u-pat")))
        runCurrent()
        assertEquals(listOf(path("REMINDER-D1-U-PAT")), made.map { it.first })
        assertEquals(listOf("deadline reminders: 1 not written"), logged)
        sink.refusesMissingRead = { false }
        rows.write(session, job(deadline("D1", "u-pat")))
        runCurrent()
        assertEquals(listOf("REMINDER-D1-U-PAT", "DUE-D1-U-PAT").map(::path), made.map { it.first })
    }

    @Test fun eachIsAskedForOncePerAppRunAndSomebodyAddedGetsTheirs() = runTest {
        val rows = rows()
        rows.write(session, job(deadline("D1", "u-pat")))
        rows.write(session, job(deadline("D1", "u-pat", "u-mia"), deadline("D2", "u-pat")))
        runCurrent()
        assertEquals("one transaction each", 6, sink.transactionRuns)
        assertEquals(6, made.map { it.first }.distinct().size)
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
        assertEquals(0, sink.transactionRuns)
    }

    @Test fun aLostConnectionIsTriedAgain() = runTest {
        repeat(2) { sink.transactionErrors += Refusal("unavailable") }
        val rows = rows()
        rows.write(session, job(deadline("D1", "u-pat")))
        runCurrent()
        assertEquals(listOf("deadline reminders: 2 not written"), logged)
        assertTrue(made.isEmpty())
        rows.write(session, job(deadline("D1", "u-pat")))
        runCurrent()
        assertEquals(2, made.size)
    }

    /** No answer, or one without what makes it safe to write: nothing at all, never half of a plan. */
    @Test fun withoutARulebookAnswerNothingIsWritten() = runTest {
        rows(cannedWriteRules).write(session, job(deadline("D1", "u-pat")))
        for (field in listOf("path", "id", "set", "timestampFields", "createOnly")) {
            val without = { args: JsonArray -> JsonArray(plan(args).jsonArray.map { JsonObject(it.jsonObject - field) }) }
            rows(cannedWriteRules + ("deadlineReminderRowPlan" to without)).write(session, job(deadline("D1", "u-pat")))
        }
        runCurrent()
        assertEquals(0, sink.transactionRuns)
        assertEquals(List(6) { "deadline reminders: no rulebook answer; not written" }, logged)
    }
}
