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
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.number
import us.projectplanner.android.rulebook.text

/**
 * The reminder lines of a job's deadlines (A77, P679) with a stand-in for `deadlineReminderRowPlan` in the shape of the
 * contract's samples; the real one is asked on the emulator (core/rulebook `LocalReminderRulesTest`, `DeadlineRulesEmulatorTest`).
 */
class DeadlineReminderRowsTest {
    private fun obj(text: String) = Json.parseToJsonElement(text).jsonObject

    private val planned = mutableListOf<JsonObject>()

    /** Two rows for everybody on the deadline, their ids from its own. A moved one's have the day at their end when the first id is taken. */
    private val plan: (JsonArray) -> JsonElement = { args ->
        val input = args[0].jsonObject.also { planned += it }
        val deadline = input.getValue("deadline").jsonObject
        val org = input.text("organizationId")
        val due = deadline.due()
        val moved = input["previous"]?.jsonObject?.let { it.due() != due } == true
        val stored = input["stored"]?.jsonArray?.map { it.jsonObject }
        JsonArray(deadline.getValue("assigneeUserIds").jsonArray.map { it.jsonPrimitive.content }.flatMap { person ->
            listOf("REMINDER" to "deadline_reminder", "DUE" to "deadline_due").mapNotNull { (kind, type) ->
                val first = "$kind-${deadline.text("id")}-${person.uppercase()}"
                val dated = "$first-$due"
                val standing = stored.orEmpty().filter { it.text("type") == type && it.text("userId") == person }
                if (standing.any { it.number("createdAtMs")?.toLong() == due }) return@mapNotNull null
                val id = if (standing.any { it.text("id") == first }) dated else first
                val ifTaken = if (stored == null && moved) """{"id":"$dated","path":"organizations/$org/notifications/$dated"}""" else "null"
                obj(
                    """{"id":"$id","path":"organizations/$org/notifications/$id","timestampFields":["createdAt"],"createOnly":true,"ifTaken":$ifTaken,
                    "set":{"organizationId":"$org","type":"$type","title":"Deadline due today","message":"${input.text("jobName")}: ${deadline.text("title")}",
                    "userId":"$person","relatedId":"${deadline.text("id")}","isRead":false,"createdAt":$due}}""",
                )
            }
        })
    }

    private fun JsonObject.due() = number("dueMs")?.toLong() ?: 1_800_000_000_000

    /** The rows of another day than the deadline's that were not shown yet. */
    private val takeBack: (JsonArray) -> JsonElement = { args ->
        val input = args[0].jsonObject
        val rows = input.getValue("stored").jsonArray.map { it.jsonObject }
        val wrong = rows.filter { it.number("createdAtMs")!! > input.number("nowMs")!! && it.number("createdAtMs")!!.toLong() != input.getValue("deadline").jsonObject.due() }
        JsonArray(wrong.map { it.getValue("id") })
    }

    private val rules = cannedWriteRules + mapOf(
        "deadlineReminderRowPlan" to plan,
        "deadlineReminderRowsToDelete" to takeBack,
        "stableManagerId" to { args -> JsonPrimitive(args.single().jsonPrimitive.content.uppercase()) },
        "parseNotificationDocument" to { args ->
            val row = args[1].jsonObject
            val at = row.text("createdAt")!!.filter(Char::isDigit).toLong()
            JsonObject(mapOf("id" to args[0], "type" to row.getValue("type"), "userId" to row.getValue("userId"), "createdAtMs" to JsonPrimitive(at)))
        },
    )

    private val sink = FakeSink()
    /** Each row a transaction created, with its fields. */
    private val made get() = sink.committed.flatten()
    private val online = MutableStateFlow(true)
    private var signedIn: String? = "u-pat"
    private val logged = mutableListOf<String>()
    private val session = Session("u-pat", null, "o1", "Acme", "Europe/London", "manager", JsonObject(emptyMap()), JsonObject(emptyMap()))

    private var roster: List<JsonObject>? = listOf(obj("""{"id":"u-pat"}"""))
    /** What was asked of the inbox, each time. */
    private val looked = mutableListOf<List<Pair<String, String>>>()
    private var inboxFails = false
    /** Another phone, between that read and the first delete. */
    private var meanwhile: () -> Unit = {}

    /** The inbox as [sink] holds it. */
    private val inbox = object : UserDeleteReads {
        override suspend fun document(path: String): ServerRead<JsonObject?> = error("not asked")
        override suspend fun query(collectionPath: String, equals: List<Pair<String, String>>, inField: String?, inValues: List<String>, limit: Long?): ServerRead<List<StoredDocument>> {
            looked += equals
            if (inboxFails) return ServerRead.Failed("unavailable", "no signal")
            val (field, value) = equals.single()
            val found = sink.docs.filter { (path, row) -> path.startsWith("$collectionPath/") && row.text(field) == value }
            return ServerRead.Found(found.map { (path, row) -> StoredDocument(path.substringAfterLast('/'), row) }).also { meanwhile() }
        }
    }

    private fun TestScope.rows(rules: Map<String, (JsonArray) -> JsonElement> = this@DeadlineReminderRowsTest.rules): DeadlineReminderRows {
        val engine = CannedEngine(rules)
        val people = DeadlineReminderPeople({ roster }, { listOf(obj("""{"id":"OP-1"}""")) }, inbox)
        return DeadlineReminderRows(engine, FirestoreWriter(engine, sink, PendingWrites()), online, backgroundScope, people, { signedIn }, nowMs = { NOW }, refused = { (it.error as? Refusal)?.code == "permission-denied" }) { logged += it }
    }

    private fun deadline(id: String, vararg people: String) =
        JsonObject(mapOf("id" to JsonPrimitive(id), "title" to JsonPrimitive("First fix"), "assigneeUserIds" to JsonArray(people.map(::JsonPrimitive))))

    private fun job(vararg deadlines: JsonObject) =
        DeadlineReminderJob("Lancelot Place · P-104", deadlines.toList(), listOf(obj("""{"id":"u-pat"}""")), listOf(obj("""{"id":"OP-1"}""")))

    private fun moved(due: Long, vararg people: String) = JsonObject(deadline("D1", *people) + ("dueMs" to JsonPrimitive(due)))
    private val job = DeadlineJob("job-1", smallWorks = false, name = "Lancelot Place · P-104")
    private val admin = session.copy(permissionLevel = "admin")

    /** A line in somebody's inbox that shows at [due]. */
    private fun line(id: String, due: Long, person: String = "u-mia") {
        val type = if (id.startsWith("DUE")) "deadline_due" else "deadline_reminder"
        sink.docs[path(id)] = obj("""{"type":"$type","userId":"$person","relatedId":"D1","createdAt":"$due"}""")
    }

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
        rows(rules - "deadlineReminderRowPlan").write(session, job(deadline("D1", "u-pat")))
        for (field in listOf("path", "id", "set", "timestampFields", "createOnly")) {
            val without = { args: JsonArray -> JsonArray(plan(args).jsonArray.map { JsonObject(it.jsonObject - field) }) }
            rows(rules + ("deadlineReminderRowPlan" to without)).write(session, job(deadline("D1", "u-pat")))
        }
        runCurrent()
        assertEquals(0, sink.transactionRuns)
        assertEquals(List(6) { "deadline reminders: no rulebook answer; not written" }, logged)
    }

    // MARK: - After a save (1.188.0, point 67)

    @Test fun thePageGivesTheTimeAndNeitherTheOldDeadlineNorTheRows() = runTest {
        rows().write(admin, job(deadline("D1", "u-pat")))
        runCurrent()
        assertEquals(JsonPrimitive(NOW), planned.single()["nowMs"])
        assertTrue("previous" !in planned.single() && "stored" !in planned.single())
        assertTrue(looked.isEmpty())
    }

    /** An admin's phone takes back the old day's lines, then makes the new day's: never one write, as the old ones have the ids. */
    @Test fun anAdminsMoveTakesTheOldLinesBackFirst() = runTest {
        line("REMINDER-D1-U-MIA", OLD)
        line("DUE-D1-U-MIA", OLD)
        rows().saved(admin, job, moved(NEW, "u-mia"), moved(OLD, "u-mia"))
        runCurrent()
        assertEquals(listOf(listOf("relatedId" to "D1")), looked)
        val ids = listOf("REMINDER-D1-U-MIA", "DUE-D1-U-MIA").map(::path)
        assertEquals("one transaction each, the deletes first", (ids.map { it to true } + ids.map { it to false }).map(::listOf), sink.committed.map { writes -> writes.map { (path, fields) -> path to (fields == null) } })
        assertEquals(List(2) { "TIMESTAMP($NEW)" }, made.mapNotNull { it.second?.get("createdAt") })
        assertEquals("the rows that are gone are not given as stored", JsonArray(emptyList()), planned.single()["stored"])
        assertEquals("Lancelot Place · P-104: First fix", made.last().second!!["message"])
        assertEquals("OP-1", planned.single().getValue("catalogue").jsonArray.single().jsonObject.text("id"))
        assertEquals(emptyList<String>(), logged)
    }

    /** It was shown between the read and the delete, so it stays, and the new day's line goes beside it. */
    @Test fun aLineShownMeanwhileIsNotTakenBack() = runTest {
        line("DUE-D1-U-MIA", OLD)
        meanwhile = { line("DUE-D1-U-MIA", NOW) }
        rows().saved(admin, job, moved(NEW, "u-mia"), moved(OLD, "u-mia"))
        runCurrent()
        assertTrue("nothing is deleted", made.none { it.second == null })
        assertEquals(listOf("REMINDER-D1-U-MIA", "DUE-D1-U-MIA-$NEW").map(::path), made.map { it.first })
    }

    /** The security rules let nobody but an admin read or delete them: a manager's phone puts the new line beside the old one. */
    @Test fun aManagersMoveMakesTheNewLineBesideTheOldOne() = runTest {
        line("REMINDER-D1-U-PAT", OLD, "u-pat")
        rows().saved(session, job, moved(NEW, "u-pat"), moved(OLD, "u-pat"))
        runCurrent()
        assertTrue(looked.isEmpty())
        assertEquals(listOf("REMINDER-D1-U-PAT-$NEW", "DUE-D1-U-PAT").map(::path), made.map { it.first })
        assertEquals(OLD.toString(), sink.docs[path("REMINDER-D1-U-PAT")]!!.text("createdAt"))
        assertEquals(moved(OLD, "u-pat"), planned.single()["previous"])
    }

    /** Somebody else's old line cannot be read: the refusal says it is there. So for an admin whose read of the inbox failed. */
    @Test fun aRefusedLineIsPutBesideToo() = runTest {
        inboxFails = true
        for ((round, who) in listOf(session, admin).withIndex()) {
            sink.committed.clear()
            sink.docs.clear()
            repeat(2) { sink.transactionErrors += listOf(Refusal("permission-denied"), null) }
            rows().saved(who, job, moved(NEW, "u-mia"), moved(OLD, "u-mia"))
            runCurrent()
            assertEquals(listOf("REMINDER-D1-U-MIA-$NEW", "DUE-D1-U-MIA-$NEW").map(::path), made.map { it.first })
            assertEquals("only an admin's phone asks for them", round, looked.size)
        }
    }

    /** The page writes too as its list changes: the line it has just made for the new day is not made twice. */
    @Test fun thePageAndTheSaveMakeOneLine() = runTest {
        val rows = rows()
        val now = moved(NEW, "u-pat")
        rows.write(session, job(now))
        rows.saved(session, job, now, moved(OLD, "u-pat"))
        rows.write(session, job(now))
        runCurrent()
        assertEquals(listOf("REMINDER-D1-U-PAT", "DUE-D1-U-PAT").map(::path), made.map { it.first })
    }

    @Test fun withoutTheRosterTheRulesOrTheAccountNothingIsMadeAfterASave() = runTest {
        rows(rules - "deadlineReminderRowPlan").saved(session, job, moved(NEW, "u-pat"), null)
        runCurrent()
        roster = null
        rows().saved(admin, job, moved(NEW, "u-pat"), null)
        signedIn = "u-mia"
        rows().saved(session, job, moved(NEW, "u-pat"), null)
        runCurrent()
        assertEquals(0, sink.transactionRuns)
        assertTrue(looked.isEmpty())
        assertEquals(listOf("no rulebook answer; not written", "1 not written", "1 not written").map { "deadline reminders: $it" }, logged)
    }

    private companion object {
        const val NOW = 1_790_000_000_000
        const val OLD = 1_800_000_000_000
        const val NEW = 1_800_500_000_000
    }
}
