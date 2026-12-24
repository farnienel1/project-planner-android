package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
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
import us.projectplanner.android.data.offline.OpenSessionReads
import us.projectplanner.android.data.offline.ReplayBookingAccess
import us.projectplanner.android.data.offline.ReplaySessionContext
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SyncWriteTrigger

/**
 * [TaskNotifier] and [MaterialNotifier] against the contract's own cases (`task-material-notices-contract.json`: the
 * `ruleCalls` of `taskCreatedNotices`, `taskCompletedNotices` and `materialAddedNotices`, copied from
 * `CrossPlatformContract.json`): the people, task and job of the case go in, and each row of its answer is stored. Who is
 * told and the words are the rulebook's; the real engine is asked the same cases on the emulator (`TaskWriteRulesTest`,
 * `MaterialsRulesTest`).
 */
class TaskMaterialNoticesTest {
    private val cases = Json.parseToJsonElement(javaClass.getResource("/task-material-notices-contract.json")!!.readText()).jsonArray.map { it.jsonObject }

    private fun case(function: String, name: String = "") =
        cases.first { it["function"]!!.jsonPrimitive.content == function && name in it["name"]!!.jsonPrimitive.content }

    /** Answers one function with a case's answer, and keeps what it was asked. */
    private class Answers(private val function: String, private val answer: JsonElement?, private val idsCompared: Boolean = true) : RulebookEngine {
        var asked: JsonObject? = null
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args) }
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
            if (function == "normalizeDocumentId") return if (idsCompared) RuleAnswer.Value(JsonPrimitive(args[0].jsonPrimitive.content.trim().lowercase())) else RuleAnswer.NoAnswer("silent")
            assertEquals(this.function, function)
            asked = args.single().jsonObject
            return answer?.let { RuleAnswer.Value(it) } ?: RuleAnswer.NoAnswer("silent")
        }
    }

    private fun JsonObject.list(name: String) = getValue(name).jsonArray.map { it.jsonObject }

    private fun session(uid: String, email: String) = Session(
        uid = uid, email = email, organizationId = "org", organizationName = "Test", timeZone = "Europe/London", permissionLevel = "manager",
        user = JsonObject(emptyMap()), userDocument = JsonObject(mapOf("email" to JsonPrimitive(email))),
    )

    /** The company as this phone has it open; a null list is not loaded. */
    private fun open(session: Session, jobs: List<JsonObject> = emptyList(), managers: List<JsonObject>? = emptyList(), operatives: List<JsonObject>? = emptyList(), twins: List<JsonObject> = emptyList()) =
        ReplaySessionContext().apply {
            opened(object : OpenSessionReads {
                override val session: Session = session
                override suspend fun bookingAccess() = managers?.let { ReplayBookingAccess(JsonObject(emptyMap()), jobs, it, twins) }
                override suspend fun linkedRowInputs(): LinkedRowInputs? = null
                override suspend fun operatives() = operatives
            })
        }

    private val written = mutableListOf<JsonObject>()
    private val log = mutableListOf<String>()
    private val scope = CoroutineScope(Dispatchers.Unconfined)

    private fun rows(uid: String) = NoticeRowWriter { org, actor, inputs, trigger ->
        assertEquals(listOf("org", uid, SyncWriteTrigger.USER_ACTION), listOf(org, actor, trigger))
        written += inputs
        NoticeReport(written = inputs.size)
    }

    private fun stored(row: JsonObject) = listOf("id", "type", "title", "message", "userId", "actorUserId", "relatedId", "organizationId").map { row[it]?.jsonPrimitive?.content }

    @Test fun eachAssigneeButTheCreatorIsTold() = runTest {
        val case = case("taskCreatedNotices")
        val input = case["input"]!!.jsonObject
        val pat = session("u-pat", "pat@site.test")
        val engine = Answers("taskCreatedNotices", case["expected"])
        val notifier = TaskNotifier(engine, open(pat, managers = input.list("managers"), operatives = input.list("operatives")), { input.list("roster") }, rows("u-pat"), scope) { log += it }
        // The task as saved carries more than the rule reads: only its own fields go in.
        notifier.created(pat, JsonObject(input["task"]!!.jsonObject + ("status" to JsonPrimitive("To Do"))))
        assertEquals("the contract's own input", input, engine.asked)
        assertEquals(
            case["expected"]!!.jsonArray.map { it.jsonObject }.map { listOf(it["id"], it["recipientUserId"]).map { v -> v!!.jsonPrimitive.content } },
            written.map { listOf(it["id"], it["userId"]).map { v -> v!!.jsonPrimitive.content } },
        )
        assertEquals(
            listOf("C9BE4FCE-3255-4F23-9A0C-ECCFBBA08891", "task_created", "New Task Assigned", "Pat Lee assigned you a new task: Fit sockets", "u-olly", "u-pat", "TASK-1", "org"),
            stored(written.first()),
        )
        assertTrue(log.isEmpty())
    }

    @Test fun theCreatorIsToldItIsDone() = runTest {
        val case = case("taskCompletedNotices", "the creator is told")
        val input = case["input"]!!.jsonObject
        val olly = session("u-olly", "olly@site.test")
        val engine = Answers("taskCompletedNotices", case["expected"])
        // The lists a new task needs are not asked for.
        TaskNotifier(engine, open(olly, managers = null, operatives = null), { input.list("roster") }, rows("u-olly"), scope) { log += it }
            .completed(olly, input["task"]!!.jsonObject)
        val task = input["task"]!!.jsonObject.filterKeys { !it.startsWith("assigned") }
        assertEquals(JsonObject(task), engine.asked!!["task"])
        assertEquals(listOf(input["actor"], input["actor"], input["roster"]), listOf("actor", "actorName", "roster").map { engine.asked!![it] })
        assertEquals(
            listOf("7C06BC78-7596-4D69-ACA9-87B0BD3B6038", "task_completed", "Task Completed", "Olly Operative completed the task: Fit sockets", "u-pat", "u-olly", "TASK-1", "org"),
            stored(written.single()),
        )
        // The creator finished it themselves: nobody is told, and nothing is written.
        written.clear()
        val own = case("taskCompletedNotices", "the creator completed it")
        TaskNotifier(Answers("taskCompletedNotices", own["expected"]), open(olly), { input.list("roster") }, rows("u-olly"), scope) { log += it }
            .completed(olly, input["task"]!!.jsonObject)
        assertTrue(written.isEmpty() && log.isEmpty())
    }

    @Test fun aTaskNoticeThatIsNotSentIsLoggedAndNothingIsGuessed() = runTest {
        val case = case("taskCreatedNotices")
        val input = case["input"]!!.jsonObject
        val task = input["task"]!!.jsonObject
        val pat = session("u-pat", "pat@site.test")
        val roster = input.list("roster")
        val answers = { Answers("taskCreatedNotices", case["expected"]) }
        fun notifier(engine: RulebookEngine, context: ReplaySessionContext, people: List<JsonObject>?, rows: NoticeRowWriter = rows("u-pat")) =
            TaskNotifier(engine, context, { people }, rows, scope) { log += it }
        notifier(answers(), open(pat), null).created(pat, task)
        notifier(answers(), open(pat, operatives = null), roster).created(pat, task)
        notifier(answers(), open(pat, managers = null), roster).created(pat, task)
        notifier(answers(), ReplaySessionContext(), roster).created(pat, task)
        assertEquals(List(4) { "task_created: 1 not written" }, log)
        log.clear()
        notifier(Answers("taskCreatedNotices", null), open(pat), roster).created(pat, task)
        notifier(Answers("taskCompletedNotices", null), open(pat), roster).completed(pat, task)
        notifier(answers(), open(pat), roster, { _, _, _, _ -> error("gone") }).created(pat, task)
        assertEquals(
            listOf("task_created: no rulebook answer; not sent", "task_completed: no rulebook answer; not sent", "task_created: not sent (IllegalStateException)"), log,
        )
        assertTrue(written.isEmpty())
    }

    @Test fun theJobsManagersAreToldOfANewMaterial() = runTest {
        val case = case("materialAddedNotices", "the job")
        val input = case["input"]!!.jsonObject
        val ada = session("U-1", "ada@x.test")
        val engine = Answers("materialAddedNotices", case["expected"])
        val job = JsonObject(input["job"]!!.jsonObject + ("jobNumber" to JsonPrimitive("J-1")))
        fun notifier(engine: RulebookEngine, context: ReplaySessionContext, people: List<JsonObject>? = input.list("roster")) =
            MaterialNotifier(engine, context, { people }, rows("U-1"), scope, { log += it }, newId = { "N1" })
        val company = open(ada, jobs = listOf(job), managers = input.list("managers"))
        notifier(engine, company).added(ada, "J1", " Pipe ", "Ada Booked", null)
        assertEquals("the contract's own input", input, engine.asked)
        assertEquals(JsonObject(case["expected"]!!.jsonArray.single().jsonObject + ("id" to JsonPrimitive("N1"))), written.single())
        assertTrue(log.isEmpty())

        // A job this phone does not have, no roster, no answer: nobody is told, and the log says why.
        written.clear()
        notifier(engine, company).added(ada, "J2", "Pipe", "Ada Booked", null)
        notifier(engine, company, people = null).added(ada, "J1", "Pipe", "Ada Booked", null)
        notifier(Answers("materialAddedNotices", null), company).added(ada, "J1", "Pipe", "Ada Booked", null)
        assertEquals(List(2) { "material_order_placed: 1 not written" } + "material_order_placed: no rulebook answer; not sent", log)
        assertTrue(written.isEmpty())
    }

    /**
     * A small work whose id a project has too: a material added on it tells the small work's managers about the small work,
     * one added on the project the project's; with its id in other capitals (`normalizeDocumentId`) the same.
     */
    @Test fun aMaterialOnASmallWorkStoredAsAProjectTooIsTheSmallWorks() = runTest {
        val case = case("materialAddedNotices", "the job")
        val input = case["input"]!!.jsonObject
        val ada = session("U-1", "ada@x.test")
        fun job(id: String, name: String) = JsonObject(input["job"]!!.jsonObject + mapOf("id" to JsonPrimitive(id), "siteName" to JsonPrimitive(name)))
        fun site(engine: Answers) = engine.asked?.get("job")?.jsonObject?.get("siteName")?.jsonPrimitive?.content
        suspend fun told(added: String, kind: String?, twin: String, idsCompared: Boolean = true): String? {
            val engine = Answers("materialAddedNotices", case["expected"], idsCompared)
            val company = open(ada, jobs = listOf(job("j1", "The project")), managers = input.list("managers"), twins = listOf(job(twin, "The small work")))
            MaterialNotifier(engine, company, { input.list("roster") }, rows("U-1"), scope, { log += it }).added(ada, added, "Pipe", "Ada Booked", kind)
            return site(engine)
        }
        assertEquals("The small work", told("j1", "smallWorks", twin = "j1"))
        assertEquals("The project", told("j1", "projects", twin = "j1"))
        assertEquals("The project", told("j1", null, twin = "j1"))
        assertEquals("The small work", told("J1", "smallWorks", twin = "J1"))
        assertEquals("no kind known: the job of that id, whatever its capitals", "The project", told("J1", null, twin = "J1"))
        assertTrue(log.isEmpty())
        assertEquals("without an answer nothing is guessed", null, told("J1", null, twin = "J1", idsCompared = false))
        assertEquals(listOf("material_order_placed: no rulebook answer; not sent"), log)
    }
}
