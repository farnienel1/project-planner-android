package us.projectplanner.android.ui.tasks

import java.io.File
import javax.inject.Provider
import androidx.lifecycle.ViewModelStore
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.AttachmentOutcome
import us.projectplanner.android.data.AttachmentPlace
import us.projectplanner.android.data.JobTasksState
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.TaskBoardState
import us.projectplanner.android.data.TaskDetailState
import us.projectplanner.android.data.TaskDraft
import us.projectplanner.android.data.TaskEditing
import us.projectplanner.android.data.TaskHubState
import us.projectplanner.android.data.TaskProof
import us.projectplanner.android.data.TaskSave
import us.projectplanner.android.data.TaskSlice
import us.projectplanner.android.data.UploadSource
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.ui.files.AttachmentIntake
import us.projectplanner.android.ui.files.FakeRedraw

/**
 * The task pages' controller (parity A42). The words, people, priorities, limits and the complete step are the
 * rulebook's (`tasks-controller-canned.json`, produced with node from the packed `canonical-business.js` 1.125.0); the
 * writes are a fake [TaskEditing] answering each outcome, so these tests check only what the pages show and when they
 * close. The writes themselves are `TaskEditorTest`'s.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TaskEditControllerTest {
    private val canned: JsonObject = Json.parseToJsonElement(javaClass.getResource("/tasks-controller-canned.json")!!.readText()).jsonObject
    private val refs = canned["refs"]!!.jsonObject

    internal class Canned(private val calls: List<JsonObject>) : RulebookEngine {
        val asked = mutableListOf<String>()
        val missed = mutableListOf<String>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = answer(function, args)
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { answer(it.function, it.args) }
        private fun answer(function: String, args: JsonArray): RuleAnswer {
            asked += function
            val hit = calls.firstOrNull { it["function"]!!.jsonPrimitive.content == function && it["args"] == args }
            if (hit == null) {
                missed += "$function $args"
                return RuleAnswer.NoAnswer("not canned: $function $args")
            }
            return RuleAnswer.Value(hit["answer"]!!)
        }
    }

    internal class FakeEditing : TaskEditing {
        override val connection: StateFlow<Boolean> = MutableStateFlow(true)
        val answers = ArrayDeque<TaskSave>()
        /** A slow server: the next save waits for this. */
        var slow: CompletableDeferred<TaskSave>? = null
        private suspend fun answer(): TaskSave = slow?.also { slow = null }?.await() ?: answers.removeFirst()
        val created = mutableListOf<TaskDraft>()
        val updated = mutableListOf<Pair<JsonObject, TaskDraft>>()
        /** The task each Start, Reopen, Complete and Save progress was given: as the screen opened it. */
        val opened = mutableListOf<JsonObject>()
        val acted = mutableListOf<String>()
        val completed = mutableListOf<Pair<List<String>, String>>()
        val proofs = mutableListOf<TaskProof>()
        var refusal: TaskSave? = null
        override suspend fun formRefusal(session: Session, draft: TaskDraft, creating: Boolean): TaskSave? = refusal
        val deleted = mutableListOf<String>()
        override suspend fun blocked(): TaskSave? = null
        override suspend fun create(session: Session, draft: TaskDraft): TaskSave { created += draft; return answer() }
        override suspend fun update(session: Session, opened: JsonObject, draft: TaskDraft): TaskSave { updated += opened to draft; return answer() }
        override suspend fun act(session: Session, opened: JsonObject, action: String, isAssignee: Boolean): TaskSave { this.opened += opened; acted += action; return answers.removeFirst() }
        override suspend fun complete(session: Session, opened: JsonObject, ticks: List<String>, notes: String, isAssignee: Boolean, proof: TaskProof): TaskSave {
            this.opened += opened
            completed += ticks to notes
            proofs += proof
            return answer()
        }
        override suspend fun saveProgress(session: Session, opened: JsonObject, ticks: List<String>, notes: String, isAssignee: Boolean, proof: TaskProof): TaskSave {
            this.opened += opened
            completed += ticks to notes
            proofs += proof
            return answer()
        }
        override suspend fun delete(session: Session, taskId: String): TaskSave { deleted += taskId; return answers.removeFirst() }
    }

    private val session = Session(
        uid = "u1", email = null, organizationId = "org1", organizationName = "Test organisation",
        timeZone = "Europe/London", permissionLevel = "admin", user = JsonObject(emptyMap()), userDocument = JsonObject(emptyMap()),
    )

    private fun engine() = Canned(canned["calls"]!!.jsonArray.map { it.jsonObject })

    /** The same with [maker] as `newTaskAssignees` for whoever has [email]: recognisable ids, not the rule itself (`NewTaskRulesTest`). */
    private fun engineWithMaker(email: String, maker: String) = Canned(
        canned["calls"]!!.jsonArray.map { it.jsonObject } + JsonObject(mapOf(
            "function" to JsonPrimitive("newTaskAssignees"),
            "args" to JsonArray(listOf(JsonObject(mapOf("email" to JsonPrimitive(email), "managers" to refs["managers"]!!, "operatives" to refs["operatives"]!!)))),
            "answer" to Json.parseToJsonElement(maker),
        )),
    )

    private val makerEmail = "olu@site.example"
    private fun makerSession() = session.copy(email = makerEmail)
    private fun makerEngine() = engineWithMaker(makerEmail, """{"managerIds":[],"operativeIds":["op1"]}""")

    /** The controller's clock: `refs.nowIso`, the moment `dayKeyInOrganizationZone` was asked about. */
    private val clock = 1_797_500_000_123L

    private fun rows(name: String) = refs[name]!!.jsonArray.map { it.jsonObject }

    private val task: JsonObject = Json.parseToJsonElement(
        """{"id":"T1","projectId":"J1","title":"Fix gate","details":"","status":"To Do","priority":"High",
           "assignedOperativeId":"op1","assignedOperativeIds":["op1"],"assignedManagerIds":[],"dueDayKey":"2026-12-12",
           "items":[{"id":"i1","title":"Isolate supply"},{"id":"i2","title":"Fit new gate"}],"completedItemIds":[]}""",
    ).jsonObject

    private fun board(role: String = "adminRole", mine: Set<String> = emptySet()) = TaskBoardState.Ready(
        visible = listOf(task),
        mineIds = mine,
        role = refs[role]!!.jsonObject,
        access = emptyMap(),
        defaultScope = "everyone",
        scopes = emptyList(),
        tabLabels = emptyList(),
        tabKeys = emptyMap(),
        words = emptyMap(),
        people = emptyMap(),
        jobs = mapOf("J1" to JsonObject(mapOf("jobNumber" to JsonPrimitive("P-104"), "siteName" to JsonPrimitive("High Street")))),
        nowMs = 0L,
        fromCache = false,
        failedSources = 0,
        roster = rows("roster"),
        managerRows = rows("managers"),
        operativeRows = rows("operatives"),
    )

    @Test fun newTaskOpensOnTheJobWithTheRulebooksPeopleAndWords() = runTest {
        val engine = engine()
        val c = TaskEditController(engine, FakeEditing(), this, session, nowMs = { clock })
        c.openNew(board(), "J1")
        advanceUntilIdle()
        val ui = c.form.value!!
        assertTrue(engine.missed.toString(), engine.missed.isEmpty())
        assertNull(ui.editingId)
        assertEquals("J1", ui.draft.locationId)
        assertEquals("Normal", ui.draft.priority)
        // RULEBOOK 1.91.0 decision C and iOS `AddProjectTaskView`: a new task starts due today, the organisation's day.
        assertEquals(refs["today"]!!.jsonPrimitive.content, ui.draft.dueDayKey)
        assertEquals("2026-12-17", ui.draft.dueDayKey)
        assertEquals(refs["todayText"]!!.jsonPrimitive.content, ui.dueText)
        assertEquals("P-104 High Street", ui.jobLine)
        assertEquals("New task", ui.copy["titleNew"])
        // `taskAssigneeCandidates`: the inactive operative is not offered.
        assertEquals(listOf(PersonChoice("m1", "Max Field")), ui.managers)
        // `staffTradeLabel`: "—" (no trade) is left empty, never offered as a trade.
        assertEquals(listOf(PersonChoice("op1", "Olu Ade", trade = "Electrician")), ui.operatives)
        assertEquals(listOf("Electrician"), tradeChoices(ui.managers + ui.operatives))
        assertEquals(listOf("Low", "Normal", "High", "Urgent"), ui.priorities.map { it.first })
        assertTrue("New task has no status", ui.statuses.isEmpty())
    }

    /** P767: whoever makes the task is on it when it opens, and Back does not ask about that. */
    @Test fun aNewTaskStartsWithWhoeverMakesIt() = runTest {
        val engine = makerEngine()
        val c = TaskEditController(engine, FakeEditing(), this, makerSession(), nowMs = { clock })
        c.openNew(board(), "J1")
        advanceUntilIdle()
        assertTrue(engine.missed.toString(), engine.missed.isEmpty())
        val ui = c.form.value!!
        assertEquals(emptyList<String>() to listOf("op1"), ui.draft.managerIds to ui.draft.operativeIds)
        assertFalse("nothing was changed yet", ui.changed)
        c.cancelForm()
        assertNull("Back at once closes it", c.form.value)
    }

    /**
     * Max has a row on both lists (the website's server gives a manager one on Managers, their first qualification makes the other on
     * Operatives): listed once, under Managers, ticked under either row, and taken off whole.
     */
    @Test fun somebodyOnBothListsIsOnePersonInThePicker() = runTest {
        val engine = withMaxOnBothLists(canned("newTaskAssignees", """{"email":"$makerEmail","managers":${refs["managers"]},"operatives":$withMax}""", """{"managerIds":[],"operativeIds":["OP9"]}"""))
        val c = TaskEditController(engine, FakeEditing(), this, makerSession(), nowMs = { clock })
        c.openNew(maxBoard(), "J1")
        advanceUntilIdle()
        assertTrue(engine.missed.toString(), engine.missed.isEmpty())
        val opened = c.form.value!!
        assertEquals("once, under Managers", listOf("m1") to listOf("op1"), opened.managers.map { it.id } to opened.operatives.map { it.id })
        val shown = opened.managers.single()
        assertTrue("on the task by the row on the other list", opened.isOn(shown))
        assertFalse(opened.isOn(opened.operatives.single()))
        c.togglePerson(manager = true, id = "m1")
        assertEquals("off, whichever row the task had", emptyList<String>() to emptyList<String>(), c.form.value!!.draft.run { managerIds to operativeIds })
        c.togglePerson(manager = true, id = "m1")
        c.togglePerson(manager = false, id = "op1")
        assertEquals("on by the row that was tapped", listOf("m1") to listOf("op1"), c.form.value!!.draft.run { managerIds to operativeIds })
        assertTrue(c.form.value!!.isOn(shown))
    }

    /** An older task may hold both of one person's rows: opened and saved with nothing changed, it keeps both. */
    @Test fun anOlderTaskWithBothRowsOfSomebodyKeepsThemUntilTheyAreTakenOff() = runTest {
        val editing = FakeEditing().apply { answers += TaskSave.NothingToSave }
        val c = TaskEditController(withMaxOnBothLists(), editing, this, session, nowMs = { clock })
        c.openEdit(maxBoard(), JsonObject(task + mapOf("assignedManagerIds" to JsonArray(listOf(JsonPrimitive("m1"))), "assignedOperativeId" to JsonPrimitive("OP9"), "assignedOperativeIds" to JsonArray(listOf(JsonPrimitive("OP9"))))))
        advanceUntilIdle()
        val opened = c.form.value!!
        assertEquals(listOf("m1") to listOf("op1"), opened.managers.map { it.id } to opened.operatives.map { it.id })
        assertTrue(opened.isOn(opened.managers.single()))
        c.saveForm()
        advanceUntilIdle()
        assertEquals(listOf("m1") to listOf("OP9"), editing.updated.single().second.run { managerIds to operativeIds })
    }

    /** The lists coming after the form: the same person is known by the keys that came with them. */
    @Test fun thePeopleThatComeLaterAreKnownByTheirOwnKeys() = runTest {
        val engine = withMaxOnBothLists(
            canned("newTaskAssignees", """{"email":"$makerEmail","managers":[],"operatives":[]}""", """{"managerIds":[],"operativeIds":[]}"""),
            canned("taskAssigneeCandidates", """{"managers":[],"operatives":[],"roster":${refs["roster"]}}""", """{"managerIds":[],"operativeIds":[],"goneIds":[],"leftovers":[]}"""),
            canned("newTaskAssignees", """{"email":"$makerEmail","managers":${refs["managers"]},"operatives":$withMax}""", """{"managerIds":[],"operativeIds":["OP9"]}"""),
        )
        val c = TaskEditController(engine, FakeEditing(), this, makerSession(), nowMs = { clock })
        c.openNew(board().copy(managerRows = emptyList(), operativeRows = emptyList()), "J1")
        advanceUntilIdle()
        c.peopleCame(maxBoard().copy(listsLoaded = true))
        advanceUntilIdle()
        val ui = c.form.value!!
        assertEquals(listOf("m1") to listOf("op1"), ui.managers.map { it.id } to ui.operatives.map { it.id })
        assertTrue("the maker, by the row on the other list", ui.isOn(ui.managers.single()))
    }

    private val withMax: JsonArray
        get() = JsonArray(rows("operatives") + Json.parseToJsonElement("""{"id":"op9","firstName":"Max","lastName":"Field","email":"max@site.example"}""").jsonObject)

    /** Max (m1) has a row on Operatives too. */
    private fun maxBoard() = board().copy(
        operativeRows = withMax.map { it.jsonObject },
        personKeys = mapOf("m1" to "account:max", "op9" to "account:max", "op1" to "account:olu"),
    )

    private fun withMaxOnBothLists(vararg more: JsonObject) = Canned(
        canned["calls"]!!.jsonArray.map { it.jsonObject } + more + canned(
            "taskAssigneeCandidates", """{"managers":${refs["managers"]},"operatives":$withMax,"roster":${refs["roster"]}}""",
            """{"managerIds":["m1"],"operativeIds":["op1","op9"],"goneIds":[],"leftovers":[]}""",
        ),
    )

    /** The rulebook's answers for [makerEngine] when nobody is loaded yet: it names and offers nobody (`taskOwnPerson`, `taskAssigneeCandidates`). */
    private fun slowPeopleEngine() = Canned(slowPeopleAnswers())

    private fun slowPeopleAnswers(): List<JsonObject> =
        canned["calls"]!!.jsonArray.map { it.jsonObject } + listOf(
            canned("newTaskAssignees", """{"email":"$makerEmail","managers":[],"operatives":[]}""", """{"managerIds":[],"operativeIds":[]}"""),
            canned("newTaskAssignees", """{"email":"$makerEmail","managers":${refs["managers"]},"operatives":${refs["operatives"]}}""", """{"managerIds":[],"operativeIds":["op1"]}"""),
            canned("taskAssigneeCandidates", """{"managers":[],"operatives":[],"roster":${refs["roster"]}}""", """{"managerIds":[],"operativeIds":[],"goneIds":[],"leftovers":[]}"""),
            canned("newTaskAssignees", """{"email":"$makerEmail","managers":${refs["managers"]},"operatives":[]}""", """{"managerIds":[],"operativeIds":[]}"""),
            canned("taskAssigneeCandidates", """{"managers":${refs["managers"]},"operatives":[],"roster":${refs["roster"]}}""", """{"managerIds":["m1"],"operativeIds":[],"goneIds":[],"leftovers":[]}"""),
        )

    private fun canned(function: String, input: String, answer: String) = JsonObject(mapOf(
        "function" to JsonPrimitive(function), "args" to JsonArray(listOf(Json.parseToJsonElement(input))), "answer" to Json.parseToJsonElement(answer),
    ))

    /** Known issue #1400: opened before the phone had the people lists, the form gets them, and its maker, when they come. */
    @Test fun aNewTaskOpenedBeforeThePeopleListsGetsItsMakerWhenTheyCome() = runTest {
        val engine = slowPeopleEngine()
        val c = TaskEditController(engine, FakeEditing(), this, makerSession(), nowMs = { clock })
        val early = board().copy(managerRows = emptyList(), operativeRows = emptyList())
        c.openNew(early, "J1")
        advanceUntilIdle()
        assertTrue(engine.missed.toString(), engine.missed.isEmpty())
        assertTrue(c.form.value!!.waitsForPeople)
        c.change(c.form.value!!.draft.copy(title = "Order sand"))
        c.peopleCame(early)
        assertEquals("nobody yet", emptyList<String>(), c.form.value!!.draft.operativeIds)
        c.peopleCame(board())
        val ui = c.form.value!!
        assertTrue(engine.missed.toString(), engine.missed.isEmpty())
        assertEquals(emptyList<String>() to listOf("op1"), ui.draft.managerIds to ui.draft.operativeIds)
        assertEquals(listOf("m1") to listOf("op1"), ui.managers.map { it.id } to ui.operatives.map { it.id })
        assertEquals("what was typed stays", "Order sand", ui.draft.title)
        // The maker is no change of theirs, as when the lists were there from the start.
        assertEquals(ui.opened.copy(title = "Order sand"), ui.draft)
    }

    /** After the whole test, so that nothing of the page's own still runs. */
    @After fun mainAgain() = Dispatchers.resetMain()

    private object NoFilters : TaskFilterStore {
        override fun get(key: String): String? = null
        override fun set(key: String, value: String) = Unit
    }

    private fun <T> never() = Provider<T> { error("only the app's own open makes these") }

    /** The job's Tasks page hands the lists on by itself as soon as they are read. */
    @Test fun theOpenNewTaskGetsThePeopleListsFromTheJobsPage() = runTest(UnconfinedTestDispatcher()) {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val engine = slowPeopleEngine()
        val read = MutableStateFlow<TaskBoardState>(board().copy(managerRows = emptyList(), operativeRows = emptyList()))
        val c = TaskEditController(engine, FakeEditing(), backgroundScope, makerSession(), nowMs = { clock })
        val model = JobTasksViewModel(NoFilters, never(), never(), never())
        model.open(makerSession(), engine, read, flowOf(JobTasksState.Loading), "J1", c)
        model.newTask()
        assertEquals(emptyList<String>(), c.form.value!!.draft.operativeIds)
        read.value = board()
        assertEquals(listOf("op1"), c.form.value!!.draft.operativeIds)
        assertEquals(listOf("op1"), c.form.value!!.operatives.map { it.id })
    }

    /** The managers' list and the operatives' come one after the other: the form waits for both. */
    @Test fun theSecondPeopleListComesInToo() = runTest {
        val engine = slowPeopleEngine()
        val c = TaskEditController(engine, FakeEditing(), this, makerSession(), nowMs = { clock })
        c.openNew(board().copy(operativeRows = emptyList()), "J1")
        advanceUntilIdle()
        assertEquals(listOf("m1") to emptyList<String>(), c.form.value!!.let { it.managers.map { p -> p.id } to it.operatives.map { p -> p.id } })
        c.peopleCame(board().copy(listsLoaded = true))
        val ui = c.form.value!!
        assertTrue(engine.missed.toString(), engine.missed.isEmpty())
        assertEquals(listOf("op1"), ui.operatives.map { it.id })
        assertEquals("the maker, an operative", listOf("op1"), ui.draft.operativeIds)
        assertFalse(ui.changed)
        assertFalse("both have come", ui.waitsForPeople)
    }

    /** Whoever the person ticked or took off while the lists were still coming stays as they left it. */
    @Test fun theListsComingAgainPutNobodyBack() = runTest {
        val c = TaskEditController(slowPeopleEngine(), FakeEditing(), this, makerSession(), nowMs = { clock })
        c.openNew(board(), "J1")
        advanceUntilIdle()
        assertTrue("the server has not answered yet", c.form.value!!.waitsForPeople)
        c.togglePerson(manager = false, id = "op1")
        c.togglePerson(manager = true, id = "m1")
        c.peopleCame(board().copy(listsLoaded = true))
        assertEquals(listOf("m1") to emptyList<String>(), c.form.value!!.draft.let { it.managerIds to it.operativeIds })
        assertFalse(c.form.value!!.waitsForPeople)
    }

    /** With the lists there from the start nothing is asked again. */
    @Test fun aNewTaskWithBothListsReadDoesNotWait() = runTest {
        val engine = slowPeopleEngine()
        val c = TaskEditController(engine, FakeEditing(), this, makerSession(), nowMs = { clock })
        c.openNew(board().copy(listsLoaded = true), "J1")
        advanceUntilIdle()
        assertFalse(c.form.value!!.waitsForPeople)
        val asked = engine.asked.size
        c.peopleCame(board())
        assertEquals(asked, engine.asked.size)
    }

    /** Android closed the app while the form still waited: brought back with the lists there, its maker is on it. */
    @Test fun aNewTaskBroughtBackGetsItsMakerToo() = runTest {
        val first = TaskEditController(slowPeopleEngine(), FakeEditing(), this, makerSession(), nowMs = { clock })
        first.openNew(board().copy(managerRows = emptyList(), operativeRows = emptyList()), "J1")
        advanceUntilIdle()
        first.change(first.form.value!!.draft.copy(title = "Order sand"))
        val filled = first.filled()!!
        val c = TaskEditController(slowPeopleEngine(), FakeEditing(), this, makerSession(), nowMs = { clock })
        c.reopen(board().copy(listsLoaded = true), null, filled)
        advanceUntilIdle()
        assertTrue(c.form.value!!.waitsForPeople)
        c.peopleCame(board().copy(listsLoaded = true))
        assertEquals(listOf("op1"), c.form.value!!.draft.operativeIds)
        assertEquals("Order sand", c.form.value!!.draft.title)
        assertFalse(c.form.value!!.waitsForPeople)
    }

    /** No answer from the rulebook while nobody can be offered: said, with Try again, and what was typed stays. */
    @Test fun noAnswerForThePeopleThatCameIsSaid() = runTest {
        val engine = Canned(slowPeopleAnswers().filterNot { it["function"]!!.jsonPrimitive.content == "newTaskAssignees" && "\"op1\"" in it["answer"].toString() })
        val c = TaskEditController(engine, FakeEditing(), this, makerSession(), nowMs = { clock })
        c.openNew(board().copy(managerRows = emptyList(), operativeRows = emptyList()), "J1")
        advanceUntilIdle()
        assertNull(c.alert.value)
        c.peopleCame(board())
        assertTrue(c.alert.value is TaskAlert.RulesUnavailable)
        assertTrue(c.form.value!!.waitsForPeople)
    }

    /** Named from the phone's older copy, and gone once the server has answered: the rulebook's last answer is the answer. */
    @Test fun aMakerTheServerNoLongerHasIsTakenOff() = runTest {
        val c = TaskEditController(slowPeopleEngine(), FakeEditing(), this, makerSession(), nowMs = { clock })
        c.openNew(board(), "J1")
        advanceUntilIdle()
        c.peopleCame(board().copy(operativeRows = emptyList()))
        assertEquals("their list may still be coming", listOf("op1"), c.form.value!!.draft.operativeIds)
        c.peopleCame(board().copy(operativeRows = emptyList(), listsLoaded = true))
        assertEquals(emptyList<String>(), c.form.value!!.draft.operativeIds)
        assertFalse(c.form.value!!.changed)
    }

    /** The email of the person's own document first, as elsewhere. */
    @Test fun theMakerIsFoundByTheirOwnEmail() = runTest {
        val own = session.copy(email = "sign-in@site.example", user = JsonObject(mapOf("email" to JsonPrimitive("max@site.example"))))
        val engine = engineWithMaker("max@site.example", """{"managerIds":["m1"],"operativeIds":[]}""")
        val c = TaskEditController(engine, FakeEditing(), this, own, nowMs = { clock })
        c.openNew(board(), "J1")
        advanceUntilIdle()
        assertEquals(listOf("m1") to emptyList<String>(), c.form.value!!.draft.let { it.managerIds to it.operativeIds })
    }

    @Test fun theMakerTakenOffIsNotOnTheSavedTask() = runTest {
        val editing = FakeEditing()
        val c = TaskEditController(makerEngine(), editing, this, makerSession(), nowMs = { clock })
        c.openNew(board(), "J1")
        advanceUntilIdle()
        c.togglePerson(manager = false, id = "op1")
        assertTrue(c.form.value!!.changed)
        editing.answers += TaskSave.Saved
        c.saveForm()
        advanceUntilIdle()
        assertEquals(emptyList<String>() to emptyList<String>(), editing.created.single().let { it.managerIds to it.operativeIds })
    }

    /** Edit keeps the people the task has: the rule is for a new task only. */
    @Test fun editAddsNobody() = runTest {
        val engine = engineWithMaker("max@site.example", """{"managerIds":["m1"],"operativeIds":[]}""")
        val c = TaskEditController(engine, FakeEditing(), this, session.copy(email = "max@site.example"), nowMs = { clock })
        c.openEdit(board(), task)
        advanceUntilIdle()
        assertEquals(emptyList<String>() to listOf("op1"), c.form.value!!.draft.let { it.managerIds to it.operativeIds })
        assertFalse("newTaskAssignees" in engine.asked)
    }

    @Test fun withoutAnAnswerAboutTheMakerNewTaskSaysSo() = runTest {
        val c = TaskEditController(engine(), FakeEditing(), this, makerSession(), nowMs = { clock })
        c.openNew(board(), "J1")
        advanceUntilIdle()
        assertNull(c.form.value)
        assertTrue(c.alert.value is TaskAlert.RulesUnavailable)
    }

    /** New task from a small work whose id a project has too: the form names the small work (its page's own collection). */
    @Test fun newTaskOnASmallWorkStoredAsAProjectTooNamesTheSmallWork() = runTest {
        fun job(id: String, kind: String, number: String) = JsonObject(mapOf("id" to id, "collection" to kind, "jobNumber" to number, "siteName" to "High Street").mapValues { JsonPrimitive(it.value) })
        suspend fun line(id: String, kind: String?): String? {
            val project = job("J1", "projects", "P-104")
            val board = board().copy(jobs = mapOf("J1" to project), everyJob = listOf(project, job("J1", "smallWorks", "S-104"), job("j1", "smallWorks", "S-105")))
            val c = TaskEditController(engine(), FakeEditing(), this, session, nowMs = { clock }, jobKind = kind)
            c.openNew(board, id)
            advanceUntilIdle()
            return c.form.value!!.jobLine
        }
        assertEquals("S-104 High Street", line("J1", "smallWorks"))
        assertEquals("P-104 High Street", line("J1", "projects"))
        assertEquals("P-104 High Street", line("J1", null))
        assertEquals("an id the project has in other capitals", "S-105 High Street", line("j1", "smallWorks"))
    }

    /** iOS `TaskPeoplePickerSheet`: name, email or trade, together with the Trade filter; whoever is chosen stays. */
    @Test fun theSearchAndTheTradeFilterNarrowThePeopleButKeepWhoIsChosen() {
        val olu = PersonChoice("op1", "Olu Ade", "olu@example.com", "Electrician")
        val sam = PersonChoice("op3", "Sam Field", "sam@example.com", "Plumber")
        val ann = PersonChoice("op4", "Ann Lee", "ann@example.com")
        val people = listOf(olu, sam, ann)
        assertEquals("everybody, A to Z as the iPhone", listOf(ann, olu, sam), people.shownFor("  ", null, emptyList()))
        assertEquals("Electrician · olu@example.com", olu.detail())
        assertEquals("no trade", "ann@example.com", ann.detail())
        assertEquals(listOf(sam), people.shownFor(" field ", null, emptyList()))
        assertEquals(listOf(ann), people.shownFor("ANN@", null, emptyList()))
        assertEquals(listOf(olu), people.shownFor("electr", null, emptyList()))
        assertEquals(listOf(sam), people.shownFor("", "Plumber", emptyList()))
        assertEquals(emptyList<PersonChoice>(), people.shownFor("olu", "Plumber", emptyList()))
        assertEquals(listOf(olu, sam), people.shownFor("sam", null, listOf("OP1")))
        assertEquals(listOf("Electrician", "Plumber"), tradeChoices(people))
    }

    /** Refused twice for the same thing: the second counts too, so the page goes there again. A new form starts at none. */
    @Test fun aSaveRefusedForTheSameThingAgainCountsAgain() = runTest {
        val editing = FakeEditing()
        val c = TaskEditController(engine(), editing, this, session, nowMs = { clock })
        c.openNew(board(), "J1")
        advanceUntilIdle()
        assertEquals(0, c.form.value!!.refusals)
        repeat(2) {
            editing.answers += TaskSave.Invalid(mapOf("title" to "Add a task name."))
            c.saveForm()
            advanceUntilIdle()
        }
        assertEquals(mapOf("title" to "Add a task name."), c.form.value!!.errors)
        assertEquals(2, c.form.value!!.refusals)
        c.discard()
        c.openNew(board(), "J1")
        advanceUntilIdle()
        assertEquals(0, c.form.value!!.refusals)
    }

    @Test fun savingWithErrorsKeepsThePageAndShowsThem() = runTest {
        val editing = FakeEditing()
        val c = TaskEditController(engine(), editing, this, session, nowMs = { clock })
        c.openNew(board(), "J1")
        advanceUntilIdle()
        editing.answers += TaskSave.Invalid(mapOf("title" to "Add a task name."))
        c.saveForm()
        advanceUntilIdle()
        assertEquals(mapOf("title" to "Add a task name."), c.form.value!!.errors)
        c.change(c.form.value!!.draft.copy(title = "Fix gate"))
        c.togglePerson(manager = false, id = "op1")
        c.pickDue("2026-12-12")
        advanceUntilIdle()
        assertEquals("12 Dec", c.form.value!!.dueText)
        editing.answers += TaskSave.Saved
        c.saveForm()
        advanceUntilIdle()
        assertNull("the page closes once saved", c.form.value)
        assertEquals("Task created", c.toast.value)
        assertEquals(listOf("op1"), editing.created.last().operativeIds)
        assertEquals("2026-12-12", editing.created.last().dueDayKey)
    }

    @Test fun aFullJobRefusesTheNewTaskInTheRulebooksWordsBeforeAnyWrite() = runTest {
        // P209: 500 tasks on the job (`JOB_TASK_LIMIT`). The answer is the packed rule's message for them; the rule
        // itself runs against the real engine in `HomeQuickActionRulesTest` (`:core:rulebook`).
        val full = (1..500).map { JsonObject(mapOf("id" to JsonPrimitive("t$it"), "projectId" to JsonPrimitive("J1"))) }
        val message = "Task limit reached. Please delete the first 50 completed tasks to clear some space."
        val calls = canned["calls"]!!.jsonArray.map { it.jsonObject } + JsonObject(mapOf(
            "function" to JsonPrimitive("jobTaskLimitError"),
            "args" to JsonArray(listOf(JsonPrimitive("J1"), JsonArray(full))),
            "answer" to JsonPrimitive(message),
        ))
        val editing = FakeEditing()
        val c = TaskEditController(Canned(calls), editing, this, session, nowMs = { clock })
        c.openNew(board().copy(allTasks = full), "J1")
        advanceUntilIdle()
        c.change(c.form.value!!.draft.copy(title = "Fix gate"))
        c.saveForm()
        advanceUntilIdle()
        assertEquals(TaskAlert.Failed(message), c.alert.value)
        assertTrue("nothing is written", editing.created.isEmpty())
        assertFalse(c.form.value!!.busy)
    }

    @Test fun theLimitCountsTheTasksHeldWhenCreateIsPressedNotWhenTheFormOpened() = runTest {
        // iOS `ProjectTaskStore.addTask` counts its live store: the job filled up while the form was open.
        val full = (1..500).map { JsonObject(mapOf("id" to JsonPrimitive("t$it"), "projectId" to JsonPrimitive("J1"))) }
        val message = "Task limit reached. Please delete the first 50 completed tasks to clear some space."
        val calls = canned["calls"]!!.jsonArray.map { it.jsonObject } + JsonObject(mapOf(
            "function" to JsonPrimitive("jobTaskLimitError"),
            "args" to JsonArray(listOf(JsonPrimitive("J1"), JsonArray(full))),
            "answer" to JsonPrimitive(message),
        ))
        var live: List<JsonObject> = emptyList()
        val editing = FakeEditing()
        val c = TaskEditController(Canned(calls), editing, this, session, nowMs = { clock }, latestTasks = { live })
        c.openNew(board(), "J1")
        advanceUntilIdle()
        c.change(c.form.value!!.draft.copy(title = "Fix gate"))
        live = full
        c.saveForm()
        advanceUntilIdle()
        assertEquals(TaskAlert.Failed(message), c.alert.value)
        assertTrue("nothing is written", editing.created.isEmpty())
    }

    // MARK: - With files (parity A42)

    private val uploads = FakeTaskUploads()
    private val redraw = FakeRedraw()
    private fun TestScope.withFiles(
        editing: FakeEditing, rules: RulebookEngine = TaskFilesEngine(engine()), scope: CoroutineScope = CoroutineScope(backgroundScope.coroutineContext), sends: CoroutineScope = scope,
    ) = TaskEditController(
        rules, editing, scope, session, sendScope = sends, newId = { "NEW" }, nowMs = { clock },
        attaching = TaskAttaching(uploads, AttachmentIntake(uploads, "task_attachment", redraw, "unreadable", UnconfinedTestDispatcher(testScheduler)), "not uploaded", { _, _, _ -> error("no camera here") }, null),
    )
    private fun TestScope.pick(c: TaskEditController, name: String) {
        c.files!!.pick(UploadSource(File.createTempFile("pick", ".bin").apply { deleteOnExit(); writeBytes(ByteArray(10)) }, name, null, photo = false))
        runCurrent()
    }

    /** The form is checked, then its file goes up under the new task's id, then the task is saved once, with the link. */
    @Test fun aNewTasksFileGoesUpBeforeTheTaskIsSaved() = runTest {
        val editing = FakeEditing()
        val c = withFiles(editing)
        c.openNew(board(), "J1")
        runCurrent()
        pick(c, "one.jpg")
        editing.refusal = TaskSave.Invalid(mapOf("title" to "Add a task name."))
        c.saveForm()
        runCurrent()
        assertEquals(mapOf("title" to "Add a task name."), c.form.value!!.errors)
        assertEquals("a refusal before the files counts as well", 1, c.form.value!!.refusals)
        assertTrue("nothing goes up for a form that can't be saved", uploads.sent.isEmpty())
        editing.refusal = null
        uploads.answers["one.jpg"] = ArrayDeque(listOf(AttachmentOutcome.Failed()))
        c.saveForm()
        runCurrent()
        assertEquals(TaskAlert.Failed("not uploaded"), c.alert.value)
        assertTrue("nothing is saved without its file", editing.created.isEmpty())
        assertFalse(c.form.value!!.busy)
        c.dismissAlert()
        editing.answers += TaskSave.Saved
        c.saveForm()
        runCurrent()
        assertNull(c.form.value)
        val saved = editing.created.single()
        assertEquals("NEW" to listOf("https://files.test/one.jpg"), saved.id to saved.attachments!!.newImages)
        assertEquals(AttachmentPlace.Task("NEW", image = true), uploads.sent.last().first)
        assertTrue(uploads.back.isEmpty())
    }

    /** A file still on its way from the camera or the phone: neither the form nor the complete step is saved without it. */
    @Test fun nothingIsSavedWhileAFileIsOnItsWay() = runTest {
        for (step in listOf(false, true)) {
            val editing = FakeEditing()
            val c = withFiles(editing)
            if (step) c.openComplete(task, isAssignee = true) else c.openNew(board(), "J1")
            runCurrent()
            val moved = CompletableDeferred<Unit>()
            val photo = UploadSource(File.createTempFile("pick", ".bin").apply { deleteOnExit(); writeBytes(ByteArray(10)) }, "one.jpg", null, photo = true)
            c.files!!.bring { moved.await(); c.files!!.pick(photo) }
            runCurrent()
            assertTrue(c.files!!.ui.value!!.coming)
            fun save() = if (step) c.saveProgress() else c.saveForm()
            fun saving() = if (step) c.complete.value!!.busy else c.form.value!!.busy
            save()
            assertFalse("Save would leave the file out", saving())
            moved.complete(Unit)
            runCurrent()
            assertFalse(c.files!!.busy)
            assertEquals(listOf("one.jpg"), c.files!!.ui.value!!.files.map { it.name })
            uploads.sent.clear()
            editing.answers += TaskSave.Saved
            save()
            runCurrent()
            assertEquals("and with it once it is here", listOf("one.jpg"), uploads.sent.map { it.second })
        }
    }

    /** The save's answer never came: the task may name the file, so leaving the form does not take it out of Storage. */
    @Test fun aFileOfASaveThatMayBeStoredIsNotTakenBack() = runTest {
        val answers = listOf(TaskSave.Failed("Not saved."), TaskSave.Failed("Not saved.", maybeSaved = true), TaskSave.RulesUnavailable, TaskSave.RulesUnavailableMaybeSaved)
        for (answer in answers) for (step in listOf(false, true)) {
            val editing = FakeEditing()
            val c = withFiles(editing)
            if (step) c.openComplete(task, isAssignee = true) else c.openEdit(board(), task)
            runCurrent()
            pick(c, "one.jpg")
            editing.answers += answer
            if (step) c.saveProgress() else c.saveForm()
            runCurrent()
            if (answer is TaskSave.Failed) assertEquals(TaskAlert.Failed("Not saved."), c.alert.value) else assertTrue(c.alert.value is TaskAlert.RulesUnavailable)
            uploads.back.clear()
            if (step) c.closeComplete() else c.discard()
            runCurrent()
            assertNull(c.form.value)
            assertNull(c.complete.value)
            assertEquals("$answer, on the step: $step", if (answer.maybeSaved) 0 else 1, uploads.back.size)
        }
    }

    /**
     * Cancel or back while the task is being saved (iOS: Cancel is never off, and the save outlives the sheet): the page
     * closes at once and the save carries on. Its answer settles its own files at once, and is said with the task's name once
     * the page open now has closed.
     */
    @Test fun aSaveCarriesOnWhenItsPageIsLeft() = runTest {
        val answers = listOf(
            TaskSave.Saved, TaskSave.Failed("Not saved."), TaskSave.Failed("Not saved.", maybeSaved = true), TaskSave.RulesUnavailable, TaskSave.NotReady("Tick 1 more to complete"),
        )
        for (answer in answers) for (step in listOf(false, true)) {
            uploads.back.clear()
            val editing = FakeEditing()
            val server = CompletableDeferred<TaskSave>()
            editing.slow = server
            val c = withFiles(editing)
            if (step) c.openComplete(task, isAssignee = true) else c.openEdit(board(), task)
            runCurrent()
            pick(c, "one.jpg")
            if (step) c.saveProgress() else c.saveForm()
            runCurrent()
            assertTrue("it is being saved", if (step) c.complete.value!!.busy else c.form.value!!.busy)
            if (step) c.closeComplete() else c.cancelForm()
            assertNull("closed at once, without asking", c.form.value)
            assertNull(c.complete.value)
            assertNull(c.files!!.ui.value)
            assertTrue("its file waits for the answer", uploads.back.isEmpty())
            c.openNew(board(), "J1")
            runCurrent()
            server.complete(answer)
            runCurrent()
            val case = "$answer, on the step: $step"
            assertNull(case, c.form.value!!.editingId)
            assertFalse("the page open now is left alone", c.form.value!!.busy)
            assertEquals(case, if (answer == TaskSave.Saved || answer.maybeSaved) 0 else 1, uploads.back.size)
            assertNull("not over another task's form", c.toast.value)
            assertNull(case, c.alert.value)
            c.cancelForm()
            assertNull("and it can be left as ever", c.form.value)
            runCurrent()
            assertEquals(case, if (answer != TaskSave.Saved) null else if (step) "Fix gate · Progress saved" else "Fix gate · Changes saved", c.toast.value)
            when (answer) {
                TaskSave.Saved -> assertNull(case, c.alert.value)
                is TaskSave.Failed -> assertEquals(case, TaskAlert.Failed("Not saved.", "Fix gate"), c.alert.value)
                else -> assertEquals("no page to tick a line or try again on", TaskAlert.Failed("The task wasn\u2019t saved. Check your connection and try again.", "Fix gate"), c.alert.value)
            }
        }
    }

    /** What became of a left save waits for the alert that is showing, and for the page it is on; then one after the other. */
    @Test fun whatBecameOfALeftSaveWaitsItsTurn() = runTest {
        val editing = FakeEditing()
        val c = withFiles(editing)
        val servers = listOf("first", "second").associateWith { CompletableDeferred<TaskSave>() }
        for (server in servers.values) {
            editing.slow = server
            c.openEdit(board(), task)
            runCurrent()
            c.saveForm()
            runCurrent()
            c.cancelForm()
        }
        c.openNew(board(), "J1")
        runCurrent()
        editing.answers += TaskSave.Failed("The new one.")
        c.saveForm()
        runCurrent()
        assertEquals(TaskAlert.Failed("The new one."), c.alert.value)
        servers.forEach { (which, server) -> server.complete(TaskSave.Failed("The $which.")) }
        runCurrent()
        assertEquals("the page's own alert stays", TaskAlert.Failed("The new one."), c.alert.value)
        c.dismissAlert()
        runCurrent()
        assertNull("its page is still open", c.alert.value)
        c.cancelForm()
        runCurrent()
        assertEquals(TaskAlert.Failed("The first.", "Fix gate"), c.alert.value)
        assertEquals(LateReason.Words("The first.", "Fix gate"), c.failed.first())
        c.dismissAlert()
        runCurrent()
        assertEquals(TaskAlert.Failed("The second.", "Fix gate"), c.alert.value)
        c.dismissAlert()
        runCurrent()
        assertNull(c.alert.value)
    }

    /**
     * Known issue #1392: another company opens while a task's file goes up, and everything of the page is cleared. The task is
     * saved with the file, in the company it was started in; of one that was refused the file is taken back.
     */
    @Test fun aSaveWithItsFilesGoesOnWhenThePageIsGone() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        for (answer in listOf(TaskSave.Saved, TaskSave.Failed("Not saved."), TaskSave.Failed("Not saved.", maybeSaved = true))) for (step in listOf(false, true)) {
            val case = "$answer, on the step: $step"
            uploads.back.clear()
            val editing = FakeEditing()
            val page = CoroutineScope(StandardTestDispatcher(testScheduler))
            val c = withFiles(editing, scope = page, sends = CoroutineScope(backgroundScope.coroutineContext))
            val model = JobTasksViewModel(NoFilters, never(), never(), never())
            model.open(session, engine(), flowOf(board()), flowOf(JobTasksState.Loading), "J1", c)
            if (step) c.openComplete(task, isAssignee = true) else c.openNew(board(), "J1")
            runCurrent()
            pick(c, "one.jpg")
            uploads.holds["one.jpg"] = CompletableDeferred()
            if (step) c.saveProgress() else c.saveForm()
            runCurrent()
            assertTrue(case, c.files!!.uploading)
            page.cancel()
            ViewModelStore().also { it.put("tasks", model) }.clear()
            editing.answers += answer
            uploads.holds.getValue("one.jpg").complete(AttachmentOutcome.Stored(uploads.up("one.jpg")))
            runCurrent()
            if (step) assertEquals(case, listOf("https://files.test/one.jpg"), editing.proofs.single().images)
            else assertEquals(case, listOf("https://files.test/one.jpg"), editing.created.single().attachments!!.newImages)
            assertEquals(case, if (answer == TaskSave.Saved || answer.maybeSaved) emptyList() else listOf(uploads.up("one.jpg")), uploads.back)
            assertNull(case, c.form.value)
            assertNull(case, c.complete.value)
        }
    }

    @Test fun leavingWhileAFileGoesUpStopsIt() = runTest {
        val editing = FakeEditing()
        val c = withFiles(editing)
        c.openNew(board(), "J1")
        runCurrent()
        pick(c, "one.jpg")
        uploads.holds["one.jpg"] = CompletableDeferred()
        c.saveForm()
        runCurrent()
        assertTrue(c.files!!.uploading)
        c.cancelForm()
        assertTrue("it asks first", c.form.value!!.confirmDiscard)
        c.discard()
        assertNull(c.form.value)
        uploads.holds.getValue("one.jpg").complete(AttachmentOutcome.Stored(uploads.up("one.jpg")))
        runCurrent()
        assertTrue(editing.created.isEmpty())
        // The complete step too: its proof goes up first, and leaving stops it.
        uploads.holds.clear()
        c.openComplete(task, isAssignee = true)
        runCurrent()
        pick(c, "done.jpg")
        editing.answers += TaskSave.Saved
        c.saveProgress()
        runCurrent()
        assertNull(c.complete.value)
        assertEquals(TaskProof(images = listOf("https://files.test/done.jpg")), editing.proofs.single())
        c.openComplete(task, isAssignee = true)
        runCurrent()
        pick(c, "more.jpg")
        uploads.holds["more.jpg"] = CompletableDeferred()
        c.saveProgress()
        runCurrent()
        c.closeComplete()
        assertNull(c.complete.value)
        uploads.holds.getValue("more.jpg").complete(AttachmentOutcome.Stored(uploads.up("more.jpg")))
        runCurrent()
        assertEquals(1, editing.proofs.size)
    }

    /**
     * Files can take minutes to go up on site, and the page closes once the task is saved: what was typed meanwhile showed on the
     * page and was never sent. Nothing changes until the answer; after a failed save all of it can be changed again.
     */
    @Test fun nothingIsTypedThatWillNotBeSentWhileTheFilesGoUp() = runTest {
        for (form in listOf("complete", "new", "edit")) {
            val step = form == "complete"
            val editing = FakeEditing()
            val c = withFiles(editing)
            if (step) c.openComplete(task, isAssignee = true) else if (form == "new") c.openNew(board(), "J1") else c.openEdit(board(), task)
            runCurrent()
            pick(c, "one.jpg")
            fun typed(words: String) {
                if (step) return c.changeNotes(words)
                c.change(c.form.value!!.draft.copy(title = words))
                c.pickDue(if (words == "late") "2026-12-24" else "2026-12-12")
                c.togglePerson(manager = true, "m1")
                c.addItem()
                c.changeItem(c.form.value!!.draft.items.last().id, words)
                if (words == "late") c.removeItem(c.form.value!!.draft.items.first().id)
            }
            fun shown(): Any = if (step) c.complete.value!!.let { it.notes to it.ticks } else c.form.value!!.draft
            typed("before")
            runCurrent()
            val before = shown()
            uploads.holds["one.jpg"] = CompletableDeferred()
            if (step) c.completeTask() else c.saveForm()
            runCurrent()
            assertTrue(form, c.files!!.uploading)
            typed("late")
            if (step) c.toggleTick("i1") else c.toggleFormTick("i1")
            runCurrent()
            assertEquals("$form: not on the page, as it would not be sent", before, shown())
            uploads.holds.remove("one.jpg")!!.complete(AttachmentOutcome.Failed())
            runCurrent()
            assertEquals(form, TaskAlert.Failed("not uploaded"), c.alert.value)
            c.dismissAlert()
            assertEquals("$form: a failed save keeps what was typed", before, shown())
            if (step) c.changeNotes("after") else c.change(c.form.value!!.draft.copy(title = "after"))
            editing.answers += TaskSave.Saved
            if (step) c.completeTask() else c.saveForm()
            runCurrent()
            val sent = if (step) editing.completed.single().second else (editing.created + editing.updated.map { it.second }).single().title
            assertEquals("$form: and it can be changed again", "after", sent)
        }
    }

    /** Known issue #815: the page closed with New task open. What was typed goes; a save on its way, its file included, does not. */
    @Test fun oncePageClosesItsSheetsGoUnlessTheyAreBeingSaved() = runTest {
        val editing = FakeEditing()
        val c = withFiles(editing)
        c.openNew(board(), "J1")
        runCurrent()
        c.change(c.form.value!!.draft.copy(title = "half"))
        c.pageClosed()
        assertNull(c.form.value)
        c.openComplete(task, isAssignee = true)
        runCurrent()
        c.pageClosed()
        assertNull(c.complete.value)
        c.askDelete("T1", "Fix gate")
        runCurrent()
        c.pageClosed()
        assertNull(c.deleteConfirm.value)
        c.openNew(board(), "J1")
        runCurrent()
        pick(c, "one.jpg")
        uploads.holds["one.jpg"] = CompletableDeferred()
        editing.answers += TaskSave.Saved
        c.saveForm()
        runCurrent()
        c.pageClosed()
        assertTrue("the upload goes on", c.files!!.uploading)
        uploads.holds.getValue("one.jpg").complete(AttachmentOutcome.Stored(uploads.up("one.jpg")))
        runCurrent()
        assertEquals("saved once", 1, editing.created.size)
        assertNull("and its form closed", c.form.value)
    }

    @Test fun cancelAsksFirstOnlyWhenSomethingChanged() = runTest {
        val c = TaskEditController(engine(), FakeEditing(), this, session, nowMs = { clock })
        c.openNew(board(), "J1")
        advanceUntilIdle()
        c.cancelForm()
        assertNull(c.form.value)
        c.openNew(board(), "J1")
        advanceUntilIdle()
        c.change(c.form.value!!.draft.copy(title = "x"))
        c.cancelForm()
        assertTrue(c.form.value!!.confirmDiscard)
        c.keepEditing()
        assertFalse(c.form.value!!.confirmDiscard)
        c.cancelForm()
        c.discard()
        assertNull(c.form.value)
    }

    /**
     * Known issue #1552: a tapped notice leaves the form where it is while Cancel would ask about it, and only then. Once the task
     * itself is on its way the page may go, as Cancel then closes at once.
     */
    @Test fun aFormIsUnsavedWhileCancelWouldAsk() = runTest {
        val editing = FakeEditing()
        val server = CompletableDeferred<TaskSave>()
        editing.slow = server
        val c = withFiles(editing)
        assertFalse("no form", c.unsaved)
        c.openEdit(board(), task)
        runCurrent()
        assertFalse("nothing changed", c.unsaved)
        pick(c, "one.jpg")
        assertTrue("a file alone", c.unsaved)
        c.saveForm()
        runCurrent()
        assertTrue(c.form.value!!.busy)
        assertFalse("on its way", c.unsaved)
        server.complete(TaskSave.Failed("Not saved."))
        runCurrent()
        assertTrue("not saved after all", c.unsaved)
        c.discard()
        assertFalse(c.unsaved)
    }

    /** A task whose job was deleted: the form has no job line (the page says "Unknown job"), never the job's id. */
    @Test fun editOfATaskWhoseJobIsGoneHasNoJobLine() = runTest {
        val c = TaskEditController(engine(), FakeEditing(), this, session, nowMs = { clock })
        c.openEdit(board().copy(jobs = emptyMap(), everyJob = emptyList()), task)
        advanceUntilIdle()
        val ui = c.form.value!!
        assertEquals("T1", ui.editingId)
        assertNull(ui.jobLine)
        assertEquals("the task stays on its job", "J1", ui.draft.locationId)
    }

    @Test fun editOpensFilledWithTheStatusOptions() = runTest {
        val c = TaskEditController(engine(), FakeEditing(), this, session, nowMs = { clock })
        c.openEdit(board(), task)
        advanceUntilIdle()
        val ui = c.form.value!!
        assertEquals("T1", ui.editingId)
        assertEquals("Fix gate", ui.draft.title)
        assertEquals(listOf("op1"), ui.draft.operativeIds)
        assertEquals(listOf("To Do", "In Progress"), ui.statuses)
        assertEquals("12 Dec", ui.dueText)
        assertEquals(2, ui.draft.items.size)
    }

    /**
     * Two people on one task (RULEBOOK §34, 1.174.0): the save is given the task as the form opened it, whatever a
     * colleague saved since, and the rulebook's own message is shown in place of "Changes saved".
     */
    @Test fun anEditIsSavedWithTheTaskAsTheFormOpenedItAndSaysWhatTheRulebookSays() = runTest {
        val editing = FakeEditing()
        val c = TaskEditController(engine(), editing, this, session, nowMs = { clock })
        val replaced = "Changes saved. Your PDF replaced one somebody else put on this task while you had it open."
        for ((answer, said) in listOf(TaskSave.Saved to "Changes saved", TaskSave.SavedWith(replaced) to replaced, TaskSave.NothingToSave to null)) {
            c.consumeToast()
            c.openEdit(board(), task)
            advanceUntilIdle()
            c.change(c.form.value!!.draft.copy(title = "Fix front gate"))
            editing.answers += answer
            c.saveForm()
            advanceUntilIdle()
            assertNull("the page closes", c.form.value)
            assertEquals(said, c.toast.value)
            assertNull(c.alert.value)
            assertEquals(task to "Fix front gate", editing.updated.last().let { (opened, draft) -> opened to draft.title })
        }
    }

    /** Web `TaskForm`: the boxes on Edit start from the task's ticks, and Save changes sends what they say now. */
    @Test fun theBoxesOnEditTickAndUntickThroughTheRulebook() = runTest {
        val editing = FakeEditing()
        val c = TaskEditController(engine(), editing, this, session, nowMs = { clock })
        c.openEdit(board(), JsonObject(task + ("completedItemIds" to JsonArray(listOf(JsonPrimitive("i1"))))))
        advanceUntilIdle()
        assertEquals(listOf("i1"), c.form.value!!.ticks)
        assertEquals("`taskItemTicked` says which boxes are ticked", setOf("i1"), c.form.value!!.ticked)
        assertFalse(c.form.value!!.changed)
        c.openEdit(board(), task)
        advanceUntilIdle()
        // Two taps, one straight after the other: both count.
        c.toggleFormTick("i1")
        c.toggleFormTick("i2")
        advanceUntilIdle()
        assertEquals(listOf("i1", "i2"), c.form.value!!.ticks)
        assertEquals(setOf("i1", "i2"), c.form.value!!.ticked)
        assertTrue("Cancel asks first", c.form.value!!.changed)
        // No answer: the boxes stay as they are.
        c.toggleFormTick("i9")
        advanceUntilIdle()
        assertTrue(c.alert.value is TaskAlert.RulesUnavailable)
        assertEquals(listOf("i1", "i2"), c.form.value!!.ticks)
        c.dismissAlert()
        editing.answers += TaskSave.Saved
        c.saveForm()
        advanceUntilIdle()
        assertEquals(task to listOf("i1", "i2"), editing.updated.single().let { (opened, draft) -> opened to draft.ticks })
    }

    /** A box tapped, then Save before the rulebook has answered: the tick is saved too, on Edit and on the complete step. */
    @Test fun aTickStillWaitingWhenSaveIsPressedIsSaved() = runTest {
        val editing = FakeEditing()
        val c = TaskEditController(engine(), editing, this, session, nowMs = { clock })
        c.openEdit(board(), task)
        advanceUntilIdle()
        editing.answers += TaskSave.Saved
        c.toggleFormTick("i1")
        c.toggleFormTick("i2")
        c.saveForm()
        advanceUntilIdle()
        assertEquals(listOf("i1", "i2"), editing.updated.single().second.ticks)
        assertNull(c.form.value)
        c.openComplete(task, isAssignee = true)
        advanceUntilIdle()
        editing.answers += TaskSave.Saved
        c.toggleTick("i1")
        c.toggleTick("i2")
        c.saveProgress()
        advanceUntilIdle()
        assertEquals(listOf("i1", "i2"), editing.completed.single().first)
        assertNull(c.complete.value)
    }

    /** No answer for a box tapped just before Save: that is said, and nothing is saved without the tick. */
    @Test fun aTickWithNoAnswerStopsTheSaveThatWaitedForIt() = runTest {
        val editing = FakeEditing()
        val c = TaskEditController(engine(), editing, this, session, nowMs = { clock })
        c.openEdit(board(), task)
        advanceUntilIdle()
        c.toggleFormTick("i9")
        c.saveForm()
        advanceUntilIdle()
        assertTrue(c.alert.value is TaskAlert.RulesUnavailable)
        assertTrue(editing.updated.isEmpty())
        assertFalse(c.form.value!!.busy)
        // Read and closed: the next Save goes.
        c.dismissAlert()
        editing.answers += TaskSave.Saved
        c.saveForm()
        advanceUntilIdle()
        assertEquals(1, editing.updated.size)
    }

    /** The Delete question goes with its form, on its way or already asked: the next task's form never opens with it. */
    @Test fun theDeleteQuestionGoesWithItsForm() = runTest {
        val c = TaskEditController(engine(), FakeEditing(), this, session, nowMs = { clock })
        val mayDelete = board().copy(access = mapOf("canDelete" to true))
        c.openEdit(mayDelete, task)
        advanceUntilIdle()
        c.askDelete("T1", "Fix gate")
        c.cancelForm()
        advanceUntilIdle()
        assertNull(c.form.value)
        assertNull(c.deleteConfirm.value)
        c.openEdit(mayDelete, task)
        advanceUntilIdle()
        c.askDelete("T1", "Fix gate")
        advanceUntilIdle()
        assertEquals("T1", c.deleteConfirm.value!!.taskId)
        c.cancelForm()
        assertNull(c.deleteConfirm.value)
    }

    @Test fun newTaskHasNoBoxes() = runTest {
        val c = TaskEditController(engine(), FakeEditing(), this, session, nowMs = { clock })
        c.openNew(board(), "J1")
        advanceUntilIdle()
        c.toggleFormTick("i1")
        advanceUntilIdle()
        assertNull(c.form.value!!.draft.ticks)
        assertNull(c.alert.value)
    }

    /** iOS `EditProjectTaskView`: Delete task on the form, where `taskAccess` says so; the form closes with its task. */
    @Test fun editOffersDeleteTaskWhereTheRulebookLetsThem() = runTest {
        val editing = FakeEditing()
        val c = TaskEditController(engine(), editing, this, session, nowMs = { clock })
        c.openEdit(board(), task)
        advanceUntilIdle()
        assertNull(c.form.value!!.deleteLabel)
        c.openEdit(board().copy(access = mapOf("canDelete" to true)), task)
        advanceUntilIdle()
        assertEquals("Delete task", c.form.value!!.deleteLabel)
        editing.answers += TaskSave.Failed("Only an admin can delete a task.")
        c.delete("T1")
        advanceUntilIdle()
        assertEquals("still there to edit", "T1", c.form.value!!.editingId)
        c.dismissAlert()
        editing.answers += TaskSave.Saved
        c.delete("T1")
        advanceUntilIdle()
        assertNull(c.form.value)
        assertEquals("Task deleted", c.toast.value)
    }

    @Test fun anEditWithNoRulebookAnswerStaysOpenAndOffersTryAgain() = runTest {
        val editing = FakeEditing()
        val c = TaskEditController(engine(), editing, this, session, nowMs = { clock })
        c.openEdit(board(), task)
        advanceUntilIdle()
        c.change(c.form.value!!.draft.copy(title = "Fix front gate"))
        editing.answers += listOf(TaskSave.RulesUnavailable, TaskSave.Saved)
        c.saveForm()
        advanceUntilIdle()
        assertTrue(c.alert.value is TaskAlert.RulesUnavailable)
        assertEquals("Fix front gate", c.form.value!!.draft.title)
        c.retryAlert()
        advanceUntilIdle()
        assertNull(c.form.value)
        assertEquals(listOf(task, task), editing.updated.map { it.first })
    }

    @Test fun theCompleteStepFollowsTheRulebook() = runTest {
        val editing = FakeEditing()
        val c = TaskEditController(engine(), editing, this, session, nowMs = { clock })
        c.openComplete(task, isAssignee = true)
        advanceUntilIdle()
        assertFalse(c.complete.value!!.step.completeEnabled)
        assertEquals("Tick 2 more to complete", c.complete.value!!.step.hint)
        assertEquals("Assignees tick every item before they can complete the task.", c.complete.value!!.copy[TaskEditController.CHECKLIST_HELPER])
        c.toggleTick("i1")
        advanceUntilIdle()
        c.toggleTick("i2")
        advanceUntilIdle()
        assertTrue(c.complete.value!!.step.completeEnabled)
        c.changeNotes("All done")
        editing.answers += TaskSave.Saved
        c.completeTask()
        advanceUntilIdle()
        assertNull(c.complete.value)
        assertEquals(listOf("i1", "i2") to "All done", editing.completed.single())
        assertEquals("the task as the step opened it", task, editing.opened.single())
        assertEquals("Task completed", c.toast.value)
    }

    /** A colleague added a line while the step was open: Complete is refused, and the line is there to tick. */
    @Test fun aLineAddedMeanwhileShowsOnTheStep() = runTest {
        val items = """[{"id":"i1","title":"Isolate supply"},{"id":"i2","title":"Fit new gate"},{"id":"i3","title":"Lock the gate"}]"""
        val asked = Json.parseToJsonElement(
            """{"function":"taskCompleteStep","args":[{"items":$items,"completedItemIds":["i1","i2"]}],
                "answer":{"total":3,"done":2,"remaining":1,"completeEnabled":false,"saveProgressEnabled":true,"hint":"Tick 1 more to complete","showChecklist":true}}""",
        ).jsonObject
        val editing = FakeEditing()
        val c = TaskEditController(Canned(canned["calls"]!!.jsonArray.map { it.jsonObject } + asked), editing, this, session, nowMs = { clock })
        c.openComplete(task, isAssignee = true)
        advanceUntilIdle()
        for (line in listOf("i1", "i2")) { c.toggleTick(line); advanceUntilIdle() }
        val now = JsonObject(mapOf("items" to Json.parseToJsonElement(items), "completedItemIds" to JsonArray(emptyList())))
        editing.answers += TaskSave.NotReady(
            "Tick 1 more to complete", JsonObject(task + now + mapOf("title" to JsonPrimitive("Fix rear gate"), "completedItemIds" to JsonArray(listOf("i1", "i2").map(::JsonPrimitive)))), stored = now,
        )
        c.completeTask()
        advanceUntilIdle()
        assertEquals(TaskAlert.Failed("Tick 1 more to complete"), c.alert.value)
        val ui = c.complete.value!!
        assertFalse(ui.busy || ui.step.completeEnabled)
        assertEquals("Lock the gate", ui.items.last().title)
        assertEquals(listOf("i1", "i2"), ui.ticks)
        assertEquals(setOf("i1", "i2"), ui.ticked)
        assertEquals("judged against the lines as they are stored now, and the rest of the task as the step opened it", JsonObject(task + now), ui.task)
    }

    /** A line that opened ticked, unticked by a colleague meanwhile: ticking it again is this person's change, so Complete goes through. */
    @Test fun aLineUntickedMeanwhileCanBeTickedAgain() = runTest {
        fun ticked(vararg ids: String) = JsonObject(mapOf("items" to task.getValue("items"), "completedItemIds" to JsonArray(ids.map(::JsonPrimitive))))
        val editing = FakeEditing()
        val c = TaskEditController(engine(), editing, this, session, nowMs = { clock })
        c.openComplete(JsonObject(task + ticked("i1", "i2")), isAssignee = true)
        advanceUntilIdle()
        assertTrue(c.complete.value!!.step.completeEnabled)
        editing.answers += TaskSave.NotReady("Tick 1 more to complete", JsonObject(task + ticked("i1")), stored = ticked("i1"))
        c.completeTask()
        advanceUntilIdle()
        assertEquals(TaskAlert.Failed("Tick 1 more to complete"), c.alert.value)
        assertEquals(listOf("i1"), c.complete.value!!.ticks)
        c.dismissAlert()
        c.toggleTick("i2")
        advanceUntilIdle()
        editing.answers += TaskSave.Saved
        c.completeTask()
        advanceUntilIdle()
        assertNull(c.complete.value)
        assertEquals(listOf("i1", "i2"), editing.completed.last().first)
        assertEquals("the tick is a change against what is stored", JsonObject(task + ticked("i1")), editing.opened.last())
    }

    @Test fun theButtonsFollowTaskAccessAndTaskActions() = runTest {
        val engine = engine()
        val admin = TaskEditController.actionsFor(engine, board(), task, blocked = null)!!
        assertEquals(listOf("start", "complete"), admin.actions.map { it.first })
        assertEquals("start", admin.primary)
        assertTrue(admin.canEdit && admin.canDelete)
        // An operative not on the task may not act, edit or delete it.
        val stranger = TaskEditController.actionsFor(engine, board("operativeRole"), task, blocked = null)!!
        assertTrue(stranger.actions.isEmpty())
        assertFalse(stranger.canEdit || stranger.canDelete)
        // On the task, they may act on it.
        val assignee = TaskEditController.actionsFor(engine, board("operativeRole", mine = setOf("T1")), task, blocked = "Offline")!!
        assertEquals(listOf("start", "complete"), assignee.actions.map { it.first })
        assertEquals("Offline", assignee.blocked)
        assertTrue(engine.missed.toString(), engine.missed.isEmpty())
    }

    @Test fun deleteAsksInTheRulebooksWordsAndClosesThePage() = runTest {
        val editing = FakeEditing()
        val c = TaskEditController(engine(), editing, this, session, nowMs = { clock })
        c.askDelete("T1", "Fix gate")
        advanceUntilIdle()
        assertEquals("Delete Fix gate?", c.deleteConfirm.value!!.title)
        editing.answers += TaskSave.Failed("Only an admin can delete a task.")
        c.delete("T1")
        advanceUntilIdle()
        assertEquals(TaskAlert.Failed("Only an admin can delete a task."), c.alert.value)
        assertFalse(c.deleted.value)
        c.dismissAlert()
        editing.answers += TaskSave.Saved
        c.delete("T1")
        advanceUntilIdle()
        assertTrue(c.deleted.value)
        assertEquals("Task deleted", c.toast.value)
    }

    @Test fun startAndReopenWriteAtOnce() = runTest {
        val editing = FakeEditing()
        val c = TaskEditController(engine(), editing, this, session, nowMs = { clock })
        editing.answers += TaskSave.Saved
        c.act(task, "start", isAssignee = false)
        advanceUntilIdle()
        assertEquals(listOf("start"), editing.acted)
        assertEquals("the task as the page shows it", listOf(task), editing.opened)
        assertEquals("Task started", c.toast.value)
        editing.answers += TaskSave.RulesUnavailable
        c.act(task, "reopen", isAssignee = false)
        advanceUntilIdle()
        assertTrue(c.alert.value is TaskAlert.RulesUnavailable)
    }

    // MARK: - The buttons on the hub's cards (iOS `MyTasksRedesignTaskCard`)

    private fun taskIn(id: String, status: String) = JsonObject(task + mapOf("id" to JsonPrimitive(id), "status" to JsonPrimitive(status)))
    private val three = listOf(taskIn("T1", "To Do"), taskIn("T2", "In Progress"), taskIn("T3", "Completed"))

    @Test fun eachCardHasTheRulebooksPrimaryActionForWhoeverMayAct() = runTest {
        val engine = engine()
        assertEquals(
            listOf("start" to "Start", "complete" to "Complete", "reopen" to "Reopen"),
            TaskEditController.cardActionsFor(engine, board(), three)!!.values.map { it.action to it.label },
        )
        // `taskAccess(role, { isAssignee })`: an operative acts on the tasks they are on, and has no button on the others.
        assertEquals(
            mapOf("T2" to TaskCardAction("complete", "Complete", isAssignee = true)),
            TaskEditController.cardActionsFor(engine, board("operativeRole", mine = setOf("T2")), three),
        )
        assertTrue(engine.missed.toString(), engine.missed.isEmpty())
    }

    @Test fun withoutTheRulesTheCardsHaveNoButtonAndTryAgainAsksAgain() = runTest {
        var silent = true
        val rules = engine()
        val engine = object : RulebookEngine by rules {
            override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer =
                if (silent && function == "taskActions") RuleAnswer.NoAnswer("silent") else rules.call(function, args, memo)
        }
        val hub = TaskHubState.Ready(board(), "everyone", TaskSlice(emptyMap(), emptyMap()), three)
        val retries = MutableStateFlow(0)
        val seen = mutableListOf<TaskCardActionsState>()
        val job = launch { TasksHubViewModel.cardActionsOf(flowOf(hub), flowOf(engine), retries).collect { seen += it } }
        advanceUntilIdle()
        assertEquals(listOf<TaskCardActionsState>(TaskCardActionsState.RulesUnavailable), seen)
        silent = false
        retries.value += 1
        advanceUntilIdle()
        assertEquals(setOf("T1", "T2", "T3"), (seen.last() as TaskCardActionsState.Ready).byTask.keys)
        job.cancel()
    }

    @Test fun startOnACardSaysSavingOnThatCardAndWhyItWasRefusedUnderIt() = runTest {
        val editing = FakeEditing()
        val c = TaskEditController(engine(), editing, this, session, nowMs = { clock })
        val start = TaskCardAction("start", "Start", isAssignee = false)
        editing.answers += listOf(TaskSave.OnlineOnly("Connect to the internet to change this"), TaskSave.Saved)
        c.actOnCard(three[0], start)
        assertEquals(setOf("T1"), c.cardWrites.value.saving)
        c.actOnCard(three[0], start)
        advanceUntilIdle()
        assertEquals("a second tap while it saves writes nothing", listOf("start"), editing.acted)
        assertEquals(TaskCardWrites(refused = mapOf("T1" to "Connect to the internet to change this")), c.cardWrites.value)
        assertNull("under the card, not over the page", c.alert.value)
        assertNull(c.toast.value)
        // The next try takes the words away at once; saved, the card says no more.
        c.actOnCard(three[0], start)
        assertTrue(c.cardWrites.value.refused.isEmpty())
        advanceUntilIdle()
        assertEquals(TaskCardWrites(), c.cardWrites.value)
        assertEquals("Task started", c.toast.value)
    }

    @Test fun aCardsRefusalGoesWithThePageAndNoRulesOffersTryAgain() = runTest {
        val editing = FakeEditing()
        val c = TaskEditController(engine(), editing, this, session, nowMs = { clock })
        val reopen = TaskCardAction("reopen", "Reopen", isAssignee = true)
        editing.answers += listOf(TaskSave.Failed("Not saved."), TaskSave.RulesUnavailable, TaskSave.Saved)
        c.actOnCard(three[2], reopen)
        advanceUntilIdle()
        assertEquals(mapOf("T3" to "Not saved."), c.cardWrites.value.refused)
        c.pageClosed()
        assertTrue(c.cardWrites.value.refused.isEmpty())
        c.actOnCard(three[2], reopen)
        advanceUntilIdle()
        assertTrue(c.alert.value is TaskAlert.RulesUnavailable)
        c.retryAlert()
        advanceUntilIdle()
        assertEquals(listOf("reopen", "reopen", "reopen"), editing.acted)
        assertEquals("Task reopened", c.toast.value)
    }

    @Test fun completeOnACardOpensTheCompleteStepAndWritesNothing() = runTest {
        val editing = FakeEditing()
        val c = TaskEditController(engine(), editing, this, session, nowMs = { clock })
        c.actOnCard(three[1], TaskCardAction("complete", "Complete", isAssignee = true))
        advanceUntilIdle()
        assertEquals("T2" to true, c.complete.value!!.let { it.taskId to it.isAssignee })
        assertTrue(editing.acted.isEmpty())
        // The hub and a job's page list many tasks: what is kept names the one that was open.
        assertEquals("T2", TaskEditController.taskIdIn(c.filled()!!))
        c.closeComplete()
        c.openEdit(board(), task)
        advanceUntilIdle()
        assertEquals("T1", TaskEditController.taskIdIn(c.filled()!!))
        c.cancelForm()
        c.openNew(board(), "J1")
        advanceUntilIdle()
        assertNull("New task is no task yet", TaskEditController.taskIdIn(c.filled()!!))
    }

    @Test fun withNoAnswerForTodayTheNewTaskPageDoesNotOpen() = runTest {
        // A clock the rulebook was never asked about: `dayKeyInOrganizationZone` has no answer.
        val c = TaskEditController(engine(), FakeEditing(), this, session, nowMs = { 0L })
        c.openNew(board(), "J1")
        advanceUntilIdle()
        assertNull(c.form.value)
        assertTrue(c.alert.value is TaskAlert.RulesUnavailable)
    }

    @Test fun aWordMissingFromTheRulebooksFormCopyIsNoAnswer() = runTest {
        val calls = canned["calls"]!!.jsonArray.map { it.jsonObject }.map { call ->
            if (call["function"]!!.jsonPrimitive.content != "TASK_COPY") call else {
                val copy = call["answer"]!!.jsonObject
                val form = JsonObject(copy["form"]!!.jsonObject - "create")
                JsonObject(call + ("answer" to JsonObject(copy + ("form" to form))))
            }
        }
        val c = TaskEditController(Canned(calls), FakeEditing(), this, session, nowMs = { clock })
        c.openNew(board(), "J1")
        advanceUntilIdle()
        assertNull("never a page with a blank button", c.form.value)
        assertTrue(c.alert.value is TaskAlert.RulesUnavailable)
    }

    @Test fun tryAgainOnTheButtonsAsksTheRulesAgain() = runTest {
        val engine = engine()
        val retries = MutableStateFlow(0)
        val ready = TaskDetailState.Ready(board(), task, createdDay = null, completedAt = null, ticked = emptyList(), reassignNote = "")
        val seen = mutableListOf<TaskActionsState>()
        val job = launch {
            TaskDetailViewModel.actionsOf(flowOf(ready), MutableStateFlow(engine), MutableStateFlow(true), retries) { null }.collect { seen += it }
        }
        advanceUntilIdle()
        val once = engine.asked.count { it == "taskActions" }
        assertEquals(1, once)
        assertTrue(seen.last() is TaskActionsState.Ready)
        retries.value += 1
        advanceUntilIdle()
        assertEquals("Try again asks taskActions a second time", 2, engine.asked.count { it == "taskActions" })
        assertTrue(engine.missed.toString(), engine.missed.isEmpty())
        job.cancel()
    }

    // MARK: - Android closed the app behind the camera or a file picker

    @Test fun aNewTaskComesBackAsItWasTyped() = runTest {
        val first = withFiles(FakeEditing())
        assertNull("closed: nothing to keep", first.filled())
        first.openNew(board(), "J1")
        runCurrent()
        first.change(first.form.value!!.draft.copy(title = "Fix gate", details = "Rear gate"))
        first.addItem()
        first.changeItem("NEW", "Hinges")
        pick(first, "one.jpg")
        val filled = first.filled()!!

        val again = withFiles(FakeEditing())
        again.reopen(board(), null, filled)
        runCurrent()
        val ui = again.form.value!!
        assertEquals(listOf("Fix gate", "Rear gate", "J1"), with(ui.draft) { listOf(title, details, locationId) })
        assertEquals(listOf("Hinges"), ui.draft.items.map { it.title })
        assertEquals(listOf("one.jpg"), again.files!!.ui.value!!.files.map { it.name })
        assertTrue("Cancel still asks before it is thrown away", ui.changed)

        // Still open (the phone was only turned): what was typed since stays.
        again.change(ui.draft.copy(title = "Fix rear gate"))
        again.reopen(board(), null, filled)
        runCurrent()
        assertEquals("Fix rear gate", again.form.value!!.draft.title)

        // While it is being saved nothing is kept: a form brought back then could make the task twice.
        uploads.holds["one.jpg"] = CompletableDeferred()
        again.saveForm()
        runCurrent()
        assertTrue(again.form.value!!.busy)
        assertNull(again.filled())
    }

    /** Known issue #810: only a form brought back waits behind "Couldn't load the rules", so only there is the other button "Cancel". */
    @Test fun aFormBroughtBackWithoutTheRulesSaysItIsWaiting() = runTest {
        val quiet = Quiet(engine())
        val first = TaskEditController(quiet, FakeEditing(), this, session, nowMs = { clock })
        first.openNew(board(), "J1")
        advanceUntilIdle()
        first.change(first.form.value!!.draft.copy(title = "Fix gate"))
        val filled = first.filled()!!

        quiet.silent = true
        val c = TaskEditController(quiet, FakeEditing(), this, session, nowMs = { clock })
        c.openNew(board(), "J1")
        advanceUntilIdle()
        assertFalse((c.alert.value as TaskAlert.RulesUnavailable).broughtBack)
        c.dismissAlert()
        c.reopen(board(), null, filled)
        advanceUntilIdle()
        assertTrue((c.alert.value as TaskAlert.RulesUnavailable).broughtBack)
        // Try again brings the same form back.
        quiet.silent = false
        c.retryAlert()
        advanceUntilIdle()
        assertEquals("Fix gate", c.form.value!!.draft.title)
    }

    /** Known issue #810: a phone short of memory closes the app again and again. What waits behind that box is kept each time. */
    @Test fun aFormStillWaitingIsKeptWhenAndroidClosesTheAppAgain() = runTest {
        val quiet = Quiet(engine())
        fun app() = TaskEditController(quiet, FakeEditing(), this, session, nowMs = { clock })
        val new = app()
        new.openNew(board(), "J1")
        advanceUntilIdle()
        new.change(new.form.value!!.draft.copy(title = "Fix gate"))
        val completing = app()
        completing.openComplete(task, isAssignee = true)
        advanceUntilIdle()
        completing.changeNotes("Lock fitted")

        for ((on, filled) in listOf(null to new.filled()!!, task to completing.filled()!!)) {
            quiet.silent = true
            val second = app()
            second.reopen(board(), on, filled)
            assertEquals("while the rulebook is asked", filled, second.filled())
            advanceUntilIdle()
            assertEquals("behind the box", filled, second.filled())
            assertTrue("a notice leaves its page open", second.unsaved)
            second.retryAlert()
            advanceUntilIdle()
            assertEquals("Try again had no answer either", filled, second.filled())

            // Closed again: the next one has it from there.
            val third = app()
            third.reopen(board(), on, second.filled()!!)
            advanceUntilIdle()
            quiet.silent = false
            third.retryAlert()
            advanceUntilIdle()
            if (on == null) {
                assertEquals("Fix gate", third.form.value!!.draft.title)
                // Open: from here on what is typed is kept, not what it came back with, and nothing once it is closed.
                third.change(third.form.value!!.draft.copy(title = "Fix rear gate"))
                val fourth = app()
                fourth.reopen(board(), null, third.filled()!!)
                advanceUntilIdle()
                assertEquals("Fix rear gate", fourth.form.value!!.draft.title)
                third.discard()
            } else {
                assertEquals("Lock fitted", third.complete.value!!.notes)
                third.closeComplete()
            }
            assertNull(third.filled())

            // Cancel gives it up: it never comes back.
            second.dismissAlert()
            assertNull(second.filled())
            assertFalse(second.unsaved)
        }
    }

    /** New task with a title and "one.jpg", and the complete step of [task] with notes and "one.jpg", as the page keeps them: with the file kept, the photo drawn again. */
    private fun TestScope.leftWithAFile(): List<Triple<JsonObject?, String, File>> = listOf(null, task).map { on ->
        val c = withFiles(FakeEditing())
        if (on == null) c.openNew(board(), "J1") else c.openComplete(on, isAssignee = true)
        runCurrent()
        if (on == null) c.change(c.form.value!!.draft.copy(title = "Fix gate")) else c.changeNotes("Lock fitted")
        val file = File.createTempFile("pick", ".bin").apply { deleteOnExit(); writeBytes(ByteArray(10)) }
        val picked = UploadSource(file, "one.jpg", null, photo = false)
        c.files!!.pick(picked)
        runCurrent()
        assertFalse("not kept as it was picked", file.exists())
        Triple(on, c.filled()!!, redraw.of(picked))
    }

    /** Known issue #810: the files picked for a form wait with it, however often the app is closed, and go when Cancel gives it up. */
    @Test fun aWaitingFormKeepsItsFilesUntilItIsGivenUp() = runTest {
        for ((on, filled, file) in leftWithAFile()) {
            val quiet = Quiet(TaskFilesEngine(engine())).apply { silent = true }
            val second = withFiles(FakeEditing(), quiet)
            second.reopen(board(), on, filled)
            runCurrent()
            val third = withFiles(FakeEditing(), quiet)
            third.reopen(board(), on, second.filled()!!)
            runCurrent()
            assertTrue(file.exists())
            quiet.silent = false
            third.retryAlert()
            runCurrent()
            assertEquals(listOf("one.jpg"), third.files!!.ui.value!!.files.map { it.name })
            assertNull("no file is missing", third.alert.value)

            second.dismissAlert()
            runCurrent()
            assertNull(second.alert.value)
            assertNull(second.filled())
            assertFalse("Cancel: its file goes too", file.exists())
        }
    }

    /** A push tap closes a page under its box: what waited there goes with it, and never opens by itself on the next visit. */
    @Test fun aWaitingFormGoesWhenItsPageCloses() = runTest {
        for (stillAsked in listOf(false, true)) for ((on, filled, file) in leftWithAFile()) {
            val asked = CompletableDeferred<Unit>()
            val quiet = Quiet(TaskFilesEngine(engine()))
            if (stillAsked) quiet.held = asked else quiet.silent = true
            val c = withFiles(FakeEditing(), quiet)
            c.reopen(board(), on, filled)
            runCurrent()
            assertEquals("the box is up", !stillAsked, (c.alert.value as? TaskAlert.RulesUnavailable)?.broughtBack == true)
            c.pageClosed()
            assertNull(c.alert.value)
            assertNull(c.filled())
            asked.complete(Unit)
            runCurrent()
            assertNull(c.form.value)
            assertNull(c.complete.value)
            assertNull(c.files!!.ui.value)
            assertNull("nothing is said on a page that has closed", c.alert.value)
            assertFalse(file.exists())
        }
    }

    /** Given up while the rulebook is asked, and then it has no answer: no box for a form that is not waiting. */
    @Test fun noBoxForAFormGivenUpMeanwhile() = runTest {
        for ((on, filled, _) in leftWithAFile()) {
            val asked = CompletableDeferred<Unit>()
            val quiet = Quiet(TaskFilesEngine(engine())).apply { held = asked }
            val c = withFiles(FakeEditing(), quiet)
            c.reopen(board(), on, filled)
            runCurrent()
            c.pageClosed()
            quiet.silent = true
            asked.complete(Unit)
            runCurrent()
            assertNull(c.alert.value)
        }
    }

    /** [rules], once [held] is over; no answer to anything while [silent]. */
    private class Quiet(private val rules: RulebookEngine) : RulebookEngine by rules {
        var silent = false
        var held: CompletableDeferred<Unit>? = null
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
            held?.await()
            return if (silent) RuleAnswer.NoAnswer("silent") else rules.call(function, args, memo)
        }
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> {
            held?.await()
            return if (silent) calls.map { RuleAnswer.NoAnswer("silent") } else rules.batch(calls)
        }
    }

    @Test fun anEditAndTheCompleteStepComeBackOnTheirOwnTask() = runTest {
        val editing = withFiles(FakeEditing())
        editing.openEdit(board(), task)
        runCurrent()
        editing.change(editing.form.value!!.draft.copy(title = "Fix front gate"))
        val typed = editing.filled()!!
        val saves = FakeEditing()
        val edited = withFiles(saves)
        // Not New task's.
        edited.reopen(board(), null, typed)
        runCurrent()
        assertNull(edited.form.value)
        // A colleague saved the task while the app was closed: this person's change is still judged against what they opened.
        val since = JsonObject(task + ("details" to JsonPrimitive("Use the grey paint")))
        edited.reopen(board(), since, typed)
        runCurrent()
        assertEquals("T1" to "Fix front gate", edited.form.value!!.let { it.editingId to it.draft.title })
        saves.answers += TaskSave.Saved
        edited.saveForm()
        runCurrent()
        assertEquals(task, saves.updated.single().first)

        val completing = withFiles(FakeEditing())
        completing.openComplete(task, isAssignee = true)
        runCurrent()
        completing.toggleTick("i1")
        runCurrent()
        completing.changeNotes("Lock fitted")
        pick(completing, "done.jpg")
        val again = withFiles(FakeEditing())
        again.reopen(board(mine = setOf("T1")), since, completing.filled()!!)
        runCurrent()
        val step = again.complete.value!!
        assertEquals(listOf("i1") to "Lock fitted", step.ticks to step.notes)
        assertEquals("the task as the step first opened it", task, step.task)
        assertTrue(step.isAssignee)
        assertEquals(listOf("done.jpg"), again.files!!.ui.value!!.files.map { it.name })
    }
}
