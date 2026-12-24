package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.Collections
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.offline.OpenSessionReads
import us.projectplanner.android.data.offline.OutboxFile
import us.projectplanner.android.data.offline.ReplayBookingAccess
import us.projectplanner.android.data.offline.ReplaySessionContext
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.parseJobs
import us.projectplanner.android.rulebook.parseTasks
import us.projectplanner.android.rulebook.taskCompleteStep
import us.projectplanner.android.rulebook.taskCopy
import us.projectplanner.android.rulebook.text

/**
 * "New Task Assigned", "Task Completed" and "Material added" ([TaskNotifier], [MaterialNotifier]) against **web's real
 * security rules** on the Firebase emulator (web's `firestore.rules` read in place, never copied), with the app's own
 * writer and the real rulebook: the task or line is saved first, then each row is created in somebody else's inbox
 * (`actorUserId` is the sender) and they can read it. The security switches are on, and the people are read by the sender's
 * own phone, an operative's among them.
 *
 * Skipped (not failed) when the emulators are not running. To run it (owner, on the Mac, from the Android folder):
 *
 *     firebase emulators:start --only firestore,auth --project demo-pp-rules --config ../project-planner-web/firebase.json
 *
 * then, in a second Terminal window, `./gradlew :core:data:connectedDebugAndroidTest
 * -Pandroid.testInstrumentationRunnerArguments.class=us.projectplanner.android.data.TaskMaterialNoticeRulesEmulatorTest`.
 */
@RunWith(AndroidJUnit4::class)
class TaskMaterialNoticeRulesEmulatorTest {
    companion object {
        private var rig: WriterRulesRig? = null
        private lateinit var manager: WriterRulesRig.Person
        private lateinit var operative: WriterRulesRig.Person

        @BeforeClass @JvmStatic
        fun setUp() {
            if (!WriterRulesRig.emulatorsUp) return
            runBlocking {
                val r = WriterRulesRig("tasknotices")
                r.organisation()
                // The security switches on for this company, as in production.
                r.seed("platformConfig", "app", rigObj(*listOf("enforcedReads", "privatePay", "operativeOwnLeave").map { "${it}OrganizationIds" to listOf(r.org) }.toTypedArray()))
                r.person("ada", "admin")
                manager = r.person("mia", "manager")
                operative = r.person("ollie", "operative")
                rig = r
            }
        }
    }

    private fun rig(): WriterRulesRig {
        assumeTrue(WriterRulesRig.SKIPPED, rig != null)
        return rig!!
    }

    private val engine get() = TestEngine.engine
    private val managerRow get() = rigObj("id" to "row-mia", "email" to manager.email)
    private val operativeRow get() = rigObj("id" to "row-ollie", "email" to operative.email)

    /** What the notifiers logged: a notice that was not sent. */
    private val log: MutableList<String> = Collections.synchronizedList(mutableListOf())

    private object NoQueue : OutboxFile {
        override fun read(): String? = null
        override fun write(text: String) = Unit
        override fun keepAside(text: String) = Unit
    }

    /** The company as [who]'s phone has it open: one job with Mia as its manager, one Operatives row and one manager row. */
    private suspend fun open(who: WriterRulesRig.Person): ReplaySessionContext {
        val session = rig().session(who)
        val job = engine.parseJobs(
            listOf(StoredDocument("JOB-1", rigObj("jobNumber" to "J-1", "siteName" to "Station Road", "managerIds" to listOf("row-mia")))), "projects", WriterRulesRig.ZONE,
        )!!
        return ReplaySessionContext().apply {
            opened(object : OpenSessionReads {
                override val session: Session = session
                override suspend fun bookingAccess() = ReplayBookingAccess(JsonObject(emptyMap()), job, listOf(managerRow))
                override suspend fun linkedRowInputs(): LinkedRowInputs? = null
                override suspend fun operatives() = listOf(operativeRow)
            })
        }
    }

    /** [work] with the app's own notice writer for [who]; its notices have been sent (or refused) by the time this returns. */
    private suspend fun <T> withNotices(who: WriterRulesRig.Person, work: suspend (NoticeRosterSource, NoticeRowWriter, ReplaySessionContext, CoroutineScope) -> T): T {
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        // The list of people as [who]'s own phone reads it, with the switches on.
        val context = open(who)
        val rosters = SessionNoticeRosters(engine, context, { who.uid }, FirestoreDocumentReader(who.db), FirestoreOrganizationUsersQuery(who.db))
        val rows = BookingLeaveNotices(engine, rig().writer(who.db), FirestoreDocumentReader(who.db), rosters, DeferredLeaveNoticeQueue(NoQueue), scope) { who.uid }
        val result = work(rosters, rows, context, scope)
        scope.coroutineContext.job.children.toList().joinAll()
        return result
    }

    private suspend fun tasks(who: WriterRulesRig.Person, id: String, work: suspend (TaskEditor) -> TaskSave): TaskSave =
        withNotices(who) { rosters, rows, context, scope ->
            work(TaskEditor(
                engine, rig().writer(who.db), MutableStateFlow(true), scope, { who.uid },
                TaskNotifier(engine, context, rosters, rows, scope) { log += it }, newId = { id },
            ))
        }

    /** What is in [who]'s inbox about [relatedId], as their own phone reads it. */
    private suspend fun inbox(who: WriterRulesRig.Person, relatedId: String): List<JsonObject> =
        who.db.collection("organizations/${rig().org}/notifications").whereEqualTo("userId", who.uid).get().await().documents
            .map { FirestoreJson.document(it.data) }.filter { it.text("relatedId") == relatedId }

    /** The task as [who]'s screen shows it now. */
    private suspend fun onScreen(who: WriterRulesRig.Person, id: String): JsonObject =
        engine.parseTasks(listOf(StoredDocument(id, rig().stored(who.db, "organizations/${rig().org}/tasks/$id")!!)), WriterRulesRig.ZONE)!!.single()

    private fun JsonObject.said() = listOf("type", "title", "message", "actorUserId", "organizationId").map { text(it) }

    @Test fun theAssigneeIsToldOfANewTaskAndItsCreatorWhenItIsDone() = runBlocking<Unit> {
        val r = rig()
        val id = "TASK-${r.run.uppercase()}"
        val draft = TaskDraft(title = "Fit sockets", locationId = "JOB-1", operativeIds = listOf("row-ollie"), managerIds = listOf("row-mia"), dueDayKey = "2027-01-08", items = listOf(TaskDraftItem("i1", "First fix")))
        val mia = r.session(manager)
        assertEquals(TaskSave.Saved, tasks(manager, id) { it.create(mia, draft) })
        val name = r.stored(manager.db, "organizations/${r.org}/tasks/$id")!!.text("createdBy")
        assertEquals(listOf("task_created", "New Task Assigned", "$name assigned you a new task: Fit sockets", manager.uid, r.org), inbox(operative, id).single().said())
        assertTrue("whoever made the task is not told of it", inbox(manager, id).isEmpty())

        val ollie = r.session(operative)
        assertEquals(TaskSave.Saved, tasks(operative, id) { it.complete(ollie, onScreen(operative, id), listOf("i1"), "Done", isAssignee = true) })
        val by = r.stored(manager.db, "organizations/${r.org}/tasks/$id")!!.text("completedBy")
        assertEquals(listOf("task_completed", "Task Completed", "$by completed the task: Fit sockets", operative.uid, r.org), inbox(manager, id).single().said())

        assertEquals("every row was written", emptyList<String>(), log)

        // Reopened and completed again: the creator has that notice already, so there is still one.
        assertEquals(TaskSave.Saved, tasks(operative, id) { it.act(ollie, onScreen(operative, id), "reopen", isAssignee = true) })
        assertEquals(TaskSave.Saved, withNotices(operative) { rosters, rows, context, scope ->
            TaskEditor(engine, r.writer(operative.db), MutableStateFlow(true), scope, { operative.uid }, TaskNotifier(engine, context, rosters, rows, scope))
                .complete(ollie, onScreen(operative, id), listOf("i1"), "Done", isAssignee = true)
        })
        assertEquals(1, inbox(manager, id).size)
    }

    /**
     * Two people on one task (RULEBOOK §34, 1.174.0), with the real rulebook and the real security rules: both open it,
     * and what each changed stays. Before, the second save put the first person's title, details and photos back.
     */
    @Test fun twoPeopleOnOneTaskKeepWhatEachChanged() = runBlocking<Unit> {
        val r = rig()
        val id = "TWO-${r.run.uppercase()}"
        fun link(name: String) = "https://files.test/$name"
        val first = TaskDraft(
            title = "Fit sockets", locationId = "JOB-1", operativeIds = listOf("row-ollie"), dueDayKey = "2027-01-08", items = listOf(TaskDraftItem("i1", "First fix")),
            attachments = TaskAttachments(newImages = listOf(link("one.jpg")), newDocument = TaskDocument(link("old.pdf"), "old.pdf")),
        )
        val mia = r.session(manager)
        val ollie = r.session(operative)
        assertEquals(TaskSave.Saved, tasks(manager, id) { it.create(mia, first) })
        val opened = onScreen(manager, id)
        val onHisPhone = onScreen(operative, id)

        // Mia's first save: a title, the day, a photo and another PDF. The page she opened before it is still open elsewhere.
        val meanwhile = first.copy(title = "Fit all sockets", dueDayKey = "2027-01-12", status = "To Do", attachments = TaskAttachments(listOf(link("one.jpg")), null, null, listOf(link("mia.jpg")), TaskDocument(link("mia.pdf"), "mia.pdf")))
        assertEquals("she took the old PDF's place herself", TaskSave.Saved, tasks(manager, id) { it.update(mia, opened, meanwhile) })
        // Ollie completes it from the task as his phone opened it.
        assertEquals(TaskSave.Saved, tasks(operative, id) { it.complete(ollie, onHisPhone, listOf("i1"), "Done", isAssignee = true, proof = TaskProof(listOf(link("done.jpg")))) })
        // The older page is saved: details, a photo and a PDF of its own.
        val older = first.copy(details = "Rear wall", status = "In Progress", attachments = TaskAttachments(listOf(link("one.jpg")), null, null, listOf(link("max.jpg")), TaskDocument(link("max.pdf"), "max.pdf")))
        assertEquals(TaskSave.SavedWith(engine.taskCopy("toasts", "pdfReplaced")!!), tasks(manager, id) { it.update(mia, opened, older) })

        val now = onScreen(manager, id)
        assertEquals(listOf("Fit all sockets", "Rear wall", "2027-01-12", "Completed", "max.pdf"), listOf("title", "details", "dueDayKey", "status", "attachedFileName").map { now.text(it) })
        fun links(name: String) = (now[name] as JsonArray).map { (it as JsonPrimitive).content }
        assertEquals(listOf("one.jpg", "mia.jpg", "max.jpg").map(::link), links("attachedImageURLs"))
        assertEquals(listOf(link("done.jpg")), links("completionImages"))
        val stored = r.stored(manager.db, "organizations/${r.org}/tasks/$id")!!
        assertTrue("the times are Timestamps", listOf("dueDate", "completedAt").all { (stored[it] as? JsonObject)?.keys == setOf("seconds", "nanoseconds") })
        // His phone still shows Start: the task stays completed, by him.
        assertEquals(TaskSave.NothingToSave, tasks(operative, id) { it.act(ollie, onHisPhone, "start", isAssignee = true) })
        assertEquals("Completed", onScreen(manager, id).text("status"))
    }

    /** A line added while the complete step is open: the task waits for it, and ticking it on the older screen completes it. */
    @Test fun aLineAddedMeanwhileIsTickedBeforeTheTaskIsCompleted() = runBlocking<Unit> {
        val r = rig()
        val id = "LINE-${r.run.uppercase()}"
        val first = TaskDraft(title = "Fit sockets", locationId = "JOB-1", operativeIds = listOf("row-ollie"), dueDayKey = "2027-01-08", items = listOf(TaskDraftItem("i1", "First fix")))
        val mia = r.session(manager)
        val ollie = r.session(operative)
        assertEquals(TaskSave.Saved, tasks(manager, id) { it.create(mia, first) })
        val onHisPhone = onScreen(operative, id)
        val longer = first.copy(status = "To Do", items = first.items + TaskDraftItem("i2", "Second fix"))
        assertEquals(TaskSave.Saved, tasks(manager, id) { it.update(mia, onScreen(manager, id), longer) })

        val refused = tasks(operative, id) { it.complete(ollie, onHisPhone, listOf("i1"), "Done", isAssignee = true) }
        assertTrue("got $refused", refused is TaskSave.NotReady)
        assertEquals(engine.taskCompleteStep(listOf("i1", "i2").map { JsonObject(mapOf("id" to JsonPrimitive(it))) }, listOf("i1"))!!.hint, (refused as TaskSave.NotReady).hint)
        assertEquals(listOf("First fix", "Second fix"), (refused.task!!["items"] as JsonArray).map { (it as JsonObject).text("title") })
        assertEquals("nothing was written", "To Do", onScreen(manager, id).text("status"))

        assertEquals(TaskSave.Saved, tasks(operative, id) { it.complete(ollie, onHisPhone, listOf("i1", "i2"), "Done", isAssignee = true) })
        val now = onScreen(manager, id)
        assertEquals("Completed", now.text("status"))
        assertEquals(2, (now["completedItemIds"] as JsonArray).size)
        assertEquals(2, (now["items"] as JsonArray).size)
    }

    /** A line that opened ticked was unticked meanwhile: ticking it again, against the ticks as they are stored, completes the task. */
    @Test fun aLineUntickedMeanwhileCanBeTickedAgain() = runBlocking<Unit> {
        val r = rig()
        val id = "UNTICK-${r.run.uppercase()}"
        val mia = r.session(manager)
        val ollie = r.session(operative)
        assertEquals(TaskSave.Saved, tasks(manager, id) { it.create(mia, TaskDraft(title = "Fit sockets", locationId = "JOB-1", operativeIds = listOf("row-ollie"), dueDayKey = "2027-01-08", items = listOf(TaskDraftItem("i1", "First fix"), TaskDraftItem("i2", "Second fix")))) })
        assertEquals(TaskSave.Saved, tasks(operative, id) { it.saveProgress(ollie, onScreen(operative, id), listOf("i2"), "", isAssignee = true) })
        val onHisPhone = onScreen(operative, id)
        assertEquals(TaskSave.Saved, tasks(manager, id) { it.saveProgress(mia, onScreen(manager, id), emptyList(), "", isAssignee = false) })

        val refused = tasks(operative, id) { it.complete(ollie, onHisPhone, listOf("i1", "i2"), "Done", isAssignee = true) }
        assertTrue("got $refused", refused is TaskSave.NotReady)
        assertEquals(0, ((refused as TaskSave.NotReady).stored!!["completedItemIds"] as JsonArray).size)
        val asStored = JsonObject(onHisPhone + refused.stored!!)
        assertEquals(TaskSave.Saved, tasks(operative, id) { it.complete(ollie, asStored, listOf("i1", "i2"), "Done", isAssignee = true) })
        assertEquals("Completed", onScreen(manager, id).text("status"))
        assertEquals(2, (onScreen(manager, id)["completedItemIds"] as JsonArray).size)
    }

    @Test fun theJobsManagerIsToldOfAMaterialSomebodyElseAdds() = runBlocking<Unit> {
        val r = rig()
        val line = MaterialLineInput(name = "Pipe", dayKey = "2027-01-08")
        suspend fun add(who: WriterRulesRig.Person) = withNotices(who) { rosters, rows, context, scope ->
            MaterialLineEditor(
                engine, r.writer(who.db), FirestoreDocumentReader(who.db), MutableStateFlow(true),
                MaterialNotifier(engine, context, rosters, rows, scope, { log += it }),
            ).create(r.session(who), "JOB-1", line)
        }
        assertEquals(MaterialLineSave.Saved, add(operative))
        val told = inbox(manager, "JOB-1").single()
        assertEquals("material_order_placed", told.text("type"))
        assertEquals("Material added", told.text("title"))
        assertTrue("$told", told.text("message").orEmpty().endsWith("added Pipe on Station Road."))
        assertEquals(listOf(operative.uid, "projects"), listOf(told.text("actorUserId"), told.text("catalogue")))
        // The manager's own material tells them nothing.
        assertEquals(MaterialLineSave.Saved, add(manager))
        assertEquals(1, inbox(manager, "JOB-1").size)
        assertEquals(emptyList<JsonObject>(), inbox(operative, "JOB-1"))
        assertEquals("every row was written", emptyList<String>(), log)
    }
}
