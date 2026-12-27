package us.projectplanner.android.ui.tasks

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.AttachableAudit
import us.projectplanner.android.data.AttachableAudits
import us.projectplanner.android.data.AttachmentOutcome
import us.projectplanner.android.data.AttachmentPlace
import us.projectplanner.android.data.AttachmentUploads
import us.projectplanner.android.data.DeadlineAudit
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.StoredUpload
import us.projectplanner.android.data.TaskAttachments
import us.projectplanner.android.data.TaskDocument
import us.projectplanner.android.data.TaskProof
import us.projectplanner.android.data.UploadCheckResult
import us.projectplanner.android.data.UploadSource
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.ui.files.AttachmentIntake
import us.projectplanner.android.ui.files.FakeRedraw
import us.projectplanner.android.ui.files.PLACE
import us.projectplanner.android.ui.files.photoWithPlace
import us.projectplanner.android.ui.files.pickChecks
import us.projectplanner.android.ui.pay.claims.PreparedEvidence
import java.io.File

/** Stand-in answers for a task's files, asked after [rest] (the recorded answers of the rest of the page). */
internal class TaskFilesEngine(private val rest: RulebookEngine? = null) : RulebookEngine {
    val counted = mutableListOf<Pair<Int, Int>>()
    private fun json(text: String) = Json.parseToJsonElement(text)
    var silent = emptySet<String>()
    /** While it is set, the count of what is attached is not answered. */
    var counting: CompletableDeferred<Unit>? = null
    override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
    override suspend fun start() = Unit
    override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args, false) }
    override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
        if (function == "taskAttachmentCheck") counting?.await()
        if (function in silent) return RuleAnswer.NoAnswer("silent")
        rest?.call(function, args, memo)?.let { if (it is RuleAnswer.Value) return it }
        return RuleAnswer.Value(when (function) {
            "taskAttachmentSources" -> json("""["camera","library","files","site_audit"]""")
            "TASK_ATTACHMENT_SOURCE_LABELS" -> json("""{"camera":"Take photo","library":"Photo library","files":"Files","site_audit":"Site audit"}""")
            "TASK_ATTACHMENT_HELP" -> JsonPrimitive("Photos or PDF")
            "TASK_ATTACHMENT_RULES" -> json("""{"upload":{"parallel":3,"stallTimeoutSeconds":45,"maxRetries":2}}""")
            "TASK_COPY" -> json("""{"form":{"attachmentsLabel":"Attachments"},"complete":{"proofOfWork":"Proof of work"},"attachments":{"failed":"failed {name}","retry":"Retry","remove":"Remove"},"errors":{"uploadStalled":"stalled {name}"}}""")
            "taskCopyText" -> JsonPrimitive(args[0].jsonPrimitive.content.replace("{name}", args[1].jsonObject.getValue("name").jsonPrimitive.content))
            "taskAttachmentCheck" -> args[0].jsonObject.let { a ->
                counted += a.getValue("existingFiles").jsonPrimitive.int to a.getValue("existingDocuments").jsonPrimitive.int
                if (a.getValue("mime").jsonPrimitive.content == "application/pdf" && a.getValue("existingDocuments").jsonPrimitive.int > 0) json("""{"result":"tooMany","message":"One PDF only."}""") else json("""{"result":"ok"}""")
            }
            "taskUploadProgressText" -> JsonPrimitive(args.joinToString("/") { it.jsonPrimitive.content })
            else -> return RuleAnswer.NoAnswer("not canned: $function")
        })
    }
}

/** Uploads that answer as told: `Stored` unless held or given an answer. */
internal class FakeTaskUploads : AttachmentUploads {
    val sent = mutableListOf<Pair<AttachmentPlace, String>>()
    /** What was in each file sent, by its name. */
    val bytes = mutableMapOf<String, String>()
    val back = mutableListOf<StoredUpload>()
    val holds = mutableMapOf<String, CompletableDeferred<AttachmentOutcome>>()
    val answers = mutableMapOf<String, ArrayDeque<AttachmentOutcome>>()
    val progress = mutableMapOf<String, (Long) -> Unit>()
    /** While it is set, a picked file is still being checked. */
    var checking: CompletableDeferred<Unit>? = null
    override suspend fun checkBeforeCopy(kind: String, fileName: String, declaredType: String?, sizeBytes: Long): UploadCheckResult? = null
    override suspend fun check(kind: String, source: UploadSource): UploadCheckResult {
        checking?.await()
        return UploadCheckResult.Allowed(if (source.fileName.endsWith("pdf")) "application/pdf" else if (source.fileName.endsWith("heic")) "image/heic" else "image/jpeg")
    }
    override fun picks(kind: String) = pickChecks { check(kind, it) }
    override suspend fun upload(session: Session, place: AttachmentPlace, source: UploadSource, stallMs: Long?, onSent: (Long) -> Unit): AttachmentOutcome {
        sent += place to source.fileName
        bytes[source.fileName] = source.file.readText()
        assertEquals(45_000L, stallMs)
        progress[source.fileName] = onSent
        return holds[source.fileName]?.await() ?: answers[source.fileName]?.removeFirstOrNull() ?: AttachmentOutcome.Stored(up(source.fileName))
    }
    override fun takeBack(session: Session, files: List<StoredUpload>) { back += files }
    fun up(name: String) = StoredUpload("path/$name", "https://files.test/$name")
}

/**
 * A task's files (parity A42): picking, sending three at a time, a file that does not go up, and leaving. The words and
 * limits are stand-ins; the rulebook's own are checked on the emulator (`AttachmentRulesTest`).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TaskFilesControllerTest {
    private fun json(text: String) = Json.parseToJsonElement(text)
    private val counted get() = engine.counted
    private val uploads = FakeTaskUploads()
    private val engine = TaskFilesEngine()
    private val alerts = mutableListOf<TaskAlert>()
    private val session = Session(
        uid = "u1", email = null, organizationId = "org1", organizationName = "Test", timeZone = "Europe/London", permissionLevel = "manager",
        user = JsonObject(emptyMap()), userDocument = JsonObject(emptyMap()),
    )
    /** What was asked to be stamped (name, type, when it was taken), and what comes of it: drawn again into a new file. */
    private val stampAsked = mutableListOf<Triple<String, String, Long>>()
    private var stamps: (UploadSource) -> PreparedEvidence = { PreparedEvidence.Ready(source("stamped.jpg").copy(declaredType = "image/jpeg", photo = true), redrawn = true) }
    private val offered = AttachableAudit("A-7", "Riser cupboard", "Snagging", "P-104 High Street", "Mia Manager", 2, "11 Dec 2026")

    private val redraw = FakeRedraw()

    private fun TestScope.files(audits: Boolean = true) = TaskFilesController(
        engine,
        TaskAttaching(uploads, AttachmentIntake(uploads, "task_attachment", redraw, "This photo could not be read.", UnconfinedTestDispatcher(testScheduler)), "not uploaded", { source, type, at -> stampAsked += Triple(source.fileName, type, at); stamps(source) }, if (audits) { _ -> flowOf(AttachableAudits.Ready(listOf(offered))) } else null),
        CoroutineScope(backgroundScope.coroutineContext), session,
    ) { alerts += it }

    private fun source(name: String) = UploadSource(File.createTempFile("pick", ".bin").apply { deleteOnExit(); writeBytes(ByteArray(100)) }, name, null, photo = false)
    private fun TestScope.pick(c: TaskFilesController, vararg names: String): List<UploadSource> = names.map { name -> source(name).also { c.pick(it); runCurrent() } }
    private fun states(c: TaskFilesController) = c.ui.value!!.files.map { it.name to it.state }

    private val task = json(
        """{"id":"T1","attachedImageURLs":["https://files.test/a.jpg","https://files.test/b.jpg"],"attachedFileURL":"https://files.test/old.pdf","attachedFileName":"old.pdf",
           "attachedSiteAuditId":"SA-1","attachedSiteAuditTitle":"Snagging","completionImages":["x"],"completionFiles":["y","z"]}""",
    ).jsonObject

    /** Up only on Save, under the new task's own id, three at a time; then the links go with the task. */
    @Test fun filesGoUpWhenTheTaskIsSaved() = runTest {
        val c = files()
        assertTrue(c.open("T9", "J1", null, proof = false))
        assertEquals("Attachments" to listOf("camera", "library", "files", "site_audit"), c.ui.value!!.let { it.title to it.sources.map { s -> s.first } })
        assertFalse(c.changed)
        assertNull(c.attachments())
        val copies = pick(c, "1.jpg", "2.jpg", "3.jpg", "4.jpg", "spec.pdf")
        c.pickAudit(offered)
        assertTrue(uploads.sent.isEmpty())
        assertEquals(listOf(0, 1, 2, 3, 4), counted.map { it.first })
        listOf("1.jpg", "2.jpg", "3.jpg", "4.jpg").forEach { uploads.holds[it] = CompletableDeferred() }
        var up: Boolean? = null
        backgroundScope.launch { up = c.sendAll() }
        runCurrent()
        assertEquals("three at a time", 3, uploads.sent.size)
        assertTrue(c.uploading)
        uploads.progress.getValue("1.jpg")(50)
        runCurrent()
        assertEquals(50, c.ui.value!!.files.first().percent)
        assertEquals("0/5/10", c.ui.value!!.progress)
        listOf("1.jpg", "2.jpg", "3.jpg", "4.jpg").forEach { uploads.holds.getValue(it).complete(AttachmentOutcome.Stored(uploads.up(it))) }
        runCurrent()
        assertEquals(true, up)
        assertFalse(c.uploading)
        assertNull(c.ui.value!!.progress)
        assertEquals(AttachmentPlace.Task("T9", image = true) to "1.jpg", uploads.sent.first())
        assertTrue(AttachmentPlace.Task("T9", image = false) to "spec.pdf" in uploads.sent)
        assertEquals(
            TaskAttachments(
                siteAudit = DeadlineAudit("A-7", "Riser cupboard"), newImages = (1..4).map { "https://files.test/$it.jpg" }, newDocument = TaskDocument("https://files.test/spec.pdf", "spec.pdf"),
            ),
            c.attachments(),
        )
        // A save refused after that is tried again without sending anything twice.
        assertTrue(c.sendAll())
        assertEquals(5, uploads.sent.size)
        c.close(saved = true)
        runCurrent()
        assertTrue(uploads.back.isEmpty())
        assertTrue("the app's copies are gone", copies.none { it.file.exists() } && copies.take(4).none { redraw.of(it).exists() })
        assertNull(c.ui.value)
    }

    @Test fun aFileThatDoesNotGoUpIsRetriedOrRemoved() = runTest {
        val c = files()
        c.open("T9", "J1", null, proof = false)
        pick(c, "1.jpg", "2.jpg", "3.jpg")
        // One that sends nothing is tried twice more by itself; a refusal is not.
        uploads.answers["1.jpg"] = ArrayDeque(List(3) { AttachmentOutcome.Failed(stalled = true) })
        uploads.answers["2.jpg"] = ArrayDeque(listOf(AttachmentOutcome.Failed()))
        assertFalse(c.sendAll())
        assertEquals(TaskAlert.Failed("not uploaded"), alerts.single())
        assertEquals(3, uploads.sent.count { it.second == "1.jpg" })
        assertEquals(1, uploads.sent.count { it.second == "2.jpg" })
        assertEquals(listOf("stalled 1.jpg", "failed 2.jpg", null), c.ui.value!!.files.map { it.error })
        c.retry(c.ui.value!!.files[0].key)
        runCurrent()
        assertEquals(listOf(TaskFileUi.State.UPLOADED, TaskFileUi.State.FAILED, TaskFileUi.State.UPLOADED), states(c).map { it.second })
        c.remove(c.ui.value!!.files[1].key)
        assertTrue(c.sendAll())
        c.remove(c.ui.value!!.files[0].key)
        assertEquals("one that is up is taken back", listOf(uploads.up("1.jpg")), uploads.back)
        assertEquals(listOf("https://files.test/3.jpg"), c.attachments()!!.newImages)
    }

    /**
     * A photo still on its way here is not dropped by Retry on another file. Fails without the cure: the file went up at once, and
     * the photo that came meanwhile was thrown away without a word.
     */
    @Test fun retryWaitsForAPhotoOnItsWay() = runTest {
        val c = files()
        c.open("T9", "J1", null, proof = false)
        pick(c, "1.jpg")
        uploads.answers["1.jpg"] = ArrayDeque(listOf(AttachmentOutcome.Failed()))
        assertFalse(c.sendAll())
        val hold = CompletableDeferred<Unit>()
        uploads.checking = hold
        val goingUp = CompletableDeferred<AttachmentOutcome>()
        uploads.holds["1.jpg"] = goingUp
        pick(c, "2.jpg")
        assertTrue(c.ui.value!!.coming)
        c.retry(c.ui.value!!.files.single().key)
        runCurrent()
        assertFalse("not while one is on its way", c.uploading)
        hold.complete(Unit)
        runCurrent()
        assertEquals(listOf("1.jpg" to TaskFileUi.State.FAILED, "2.jpg" to TaskFileUi.State.WAITING), states(c))
        c.retry(c.ui.value!!.files.first().key)
        runCurrent()
        assertTrue("then it can be pressed", c.uploading)
        goingUp.complete(AttachmentOutcome.Stored(uploads.up("1.jpg")))
        runCurrent()
        assertEquals(listOf("1.jpg" to TaskFileUi.State.UPLOADED, "2.jpg" to TaskFileUi.State.WAITING), states(c))
    }

    @Test fun anEditTakesOffWhatIsStoredAndCountsIt() = runTest {
        val c = files()
        assertTrue(c.open("T1", "J1", task, proof = false))
        val stored = c.ui.value!!
        assertEquals(listOf(1 to "", 2 to "", 0 to "old.pdf"), stored.files.map { it.number to it.name })
        assertEquals(DeadlineAudit("SA-1", "Snagging"), stored.audit)
        pick(c, "new.pdf")
        assertEquals(3 to 1, counted.single())
        assertEquals(TaskAlert.Failed("One PDF only."), alerts.single())
        assertFalse(c.changed)
        c.remove(TaskFilesController.DOCUMENT)
        c.remove("https://files.test/a.jpg")
        c.pickAudit(null)
        assertEquals("the photos keep their numbers", listOf(2), c.ui.value!!.files.map { it.number })
        assertEquals(TaskAttachments(imageUrls = listOf("https://files.test/b.jpg")), c.attachments())
    }

    /** Proof is added to what is there: it counts toward the limit, and it is not shown as something to take off. */
    @Test fun proofOfWorkGoesAfterWhatIsStored() = runTest {
        val c = files()
        assertTrue(c.open("T1", "", task, proof = true))
        assertEquals("Proof of work" to listOf("camera", "library", "files"), c.ui.value!!.let { it.title to it.sources.map { s -> s.first } })
        assertTrue(c.ui.value!!.files.isEmpty() && c.ui.value!!.audit == null)
        pick(c, "done.jpg", "cert.pdf")
        assertEquals(listOf(3 to 0, 4 to 0), counted)
        assertTrue(c.sendAll())
        assertEquals(TaskProof(listOf("https://files.test/done.jpg"), listOf("https://files.test/cert.pdf")), c.proof())
    }

    /** RULEBOOK §34 (1.187.0): only a proof photo of this phone's camera is stamped, with the moment it was taken. */
    @Test fun aProofPhotoFromTheCameraIsStamped() = runTest {
        val c = files()
        assertTrue(c.open("T1", "", task, proof = true))
        val shot = source("Photo.jpg").copy(photo = true, takenAtMs = 1_797_861_900_000)
        c.pick(shot)
        runCurrent()
        pick(c, "library.jpg", "cert.pdf")
        assertEquals(listOf(Triple("Photo.jpg", "image/jpeg", 1_797_861_900_000)), stampAsked)
        assertEquals("the stamped copy goes up, not the photo", listOf("stamped.jpg", "library.jpg", "cert.pdf"), c.ui.value!!.files.map { it.name })
        assertFalse("the photo without a stamp is gone from the phone", redraw.left(shot))
        assertTrue(c.sendAll())
        assertEquals(TaskProof(listOf("https://files.test/stamped.jpg", "https://files.test/library.jpg"), listOf("https://files.test/cert.pdf")), c.proof())

        // An attachment of the task itself is not proof: no stamp.
        val form = files()
        assertTrue(form.open("T9", "J1", null, proof = false))
        form.pick(source("Photo.jpg").copy(photo = true, takenAtMs = 1))
        runCurrent()
        assertEquals(listOf("Photo.jpg"), form.ui.value!!.files.map { it.name })
        assertEquals(1, stampAsked.size)
    }

    /** A photo with the place it was taken goes up without it, a HEIC's too, in the form and as proof; one the phone can't read never does. */
    @Test fun aPhotoGoesUpWithoutThePlaceItWasTaken() = runTest {
        for (proof in listOf(false, true)) {
            uploads.bytes.clear()
            redraw.unreadable = { false }
            val c = files()
            assertTrue(c.open("T1", "J1", task, proof))
            val photos = listOf("Site.heic", "Site 2.jpg").map { photoWithPlace(it).also { photo -> c.pick(photo); runCurrent() } }
            assertTrue(c.sendAll())
            assertEquals(setOf("Site.jpg", "Site 2.jpg"), uploads.bytes.keys)
            assertTrue(uploads.bytes.values.none { PLACE in it } && photos.none { it.file.exists() })
            val before = c.ui.value!!.files
            redraw.unreadable = { true }
            val broken = photoWithPlace("Other.heic")
            c.pick(broken)
            runCurrent()
            assertEquals(TaskAlert.Failed("This photo could not be read."), alerts.last())
            assertEquals(before, c.ui.value!!.files)
            assertFalse(broken.file.exists())
            assertTrue(c.sendAll())
            assertEquals(2, uploads.bytes.size)
        }
    }

    /** No stamp from the rulebook: the photo waits to be tried again. One that can't be read is refused, and gone. */
    @Test fun aProofPhotoIsNeverAddedWithoutItsStamp() = runTest {
        val c = files()
        assertTrue(c.open("T1", "", task, proof = true))
        val stamping = stamps
        stamps = { PreparedEvidence.RulesUnavailable }
        val shot = source("Photo.jpg").copy(photo = true, takenAtMs = 5)
        c.pick(shot)
        runCurrent()
        assertTrue("without its place", c.ui.value!!.files.isEmpty() && redraw.of(shot).exists() && !shot.file.exists())
        stamps = stamping
        (alerts.single() as TaskAlert.RulesUnavailable).retry()
        runCurrent()
        assertEquals(listOf("stamped.jpg"), c.ui.value!!.files.map { it.name })
        assertEquals("the same moment", listOf(5L, 5L), stampAsked.map { it.third })
        assertEquals("drawn once", 1, redraw.asked.size)

        stamps = { PreparedEvidence.Refused("This photo could not be read.") }
        val broken = source("Photo.jpg").copy(photo = true, takenAtMs = 6)
        c.pick(broken)
        runCurrent()
        assertEquals(TaskAlert.Failed("This photo could not be read."), alerts.last())
        assertEquals(1, c.ui.value!!.files.size)
        assertFalse(broken.file.exists() || redraw.of(broken).exists())
    }

    @Test fun leavingTakesBackWhatWentUp() = runTest {
        val c = files(audits = false)
        c.open("T9", "J1", null, proof = false)
        assertEquals("no audits to offer", listOf("camera", "library", "files"), c.ui.value!!.sources.map { it.first })
        pick(c, "1.jpg")
        assertTrue(c.sendAll())
        c.close(saved = false)
        assertEquals(listOf(uploads.up("1.jpg")), uploads.back)
        // A pick still being checked when the page closed goes nowhere.
        val late = source("late.jpg")
        c.pick(late)
        runCurrent()
        assertNull(c.ui.value)
    }

    @Test fun withoutTheRulebookNothingIsOffered() = runTest {
        for (missing in listOf("taskAttachmentSources", "TASK_ATTACHMENT_SOURCE_LABELS", "TASK_ATTACHMENT_HELP", "TASK_COPY")) {
            engine.silent = setOf(missing)
            assertFalse(missing, files().open("T9", "J1", null, proof = false))
        }
        engine.silent = setOf("taskAttachmentCheck")
        val c = files()
        c.open("T9", "J1", null, proof = false)
        pick(c, "1.jpg")
        assertTrue(alerts.single() is TaskAlert.RulesUnavailable)
        assertTrue(c.ui.value!!.files.isEmpty())
        engine.silent = emptySet()
        (alerts.single() as TaskAlert.RulesUnavailable).retry()
        runCurrent()
        assertEquals(listOf("1.jpg" to TaskFileUi.State.WAITING), states(c))
    }

    /** "Stop waiting" (known issue #1131): the form goes on at once without a photo that is slow to come, with the ones it has. */
    @Test fun aPhotoOnItsWayCanBeLetGo() = runTest {
        val c = files()
        c.open("T1", "J1", task, proof = true)
        pick(c, "1.jpg")
        val slow = CompletableDeferred<Unit>()
        var wanted: Boolean? = null
        c.bring { stillWanted -> slow.await(); wanted = stillWanted() }
        val hold = CompletableDeferred<Unit>()
        uploads.checking = hold
        val late = pick(c, "2.jpg").single()
        assertTrue(c.ui.value!!.busy)
        c.stopWaiting()
        assertFalse("Save is there again", c.ui.value!!.busy)
        slow.complete(Unit)
        hold.complete(Unit)
        runCurrent()
        assertEquals(false, wanted)
        assertEquals(listOf("1.jpg" to TaskFileUi.State.WAITING), states(c))
        assertTrue("nothing is said of it", alerts.isEmpty())
        assertFalse("its copy is gone", late.file.exists())
    }

    /** Closed and opened again on the same task while a file is checked, or counted: it was not picked for this one. */
    @Test fun aFilePickedForAFormThatClosedIsNotTheNextOnesOnTheSameTask() = runTest {
        for (at in listOf("checked", "counted", "counted, with no answer")) {
            val c = files()
            c.open("T1", "J1", task, proof = true)
            val hold = CompletableDeferred<Unit>()
            if (at == "checked") uploads.checking = hold else engine.counting = hold
            val late = pick(c, "1.jpg").single()
            assertTrue(at, c.ui.value!!.coming)
            assertTrue("Cancel asks about it: $at", c.changed)
            c.leave()
            c.open("T1", "J1", task, proof = true)
            assertFalse(at, c.ui.value!!.coming || c.changed)
            if (at.endsWith("no answer")) engine.silent = setOf("taskAttachmentCheck")
            hold.complete(Unit)
            runCurrent()
            assertTrue(at, c.ui.value!!.files.isEmpty())
            assertTrue("nothing is said of it: $at", alerts.isEmpty())
            assertFalse("its copy is gone: $at", redraw.left(late))
            uploads.checking = null
            engine.counting = null
            engine.silent = emptySet()
        }
    }

    /** Android closed the app with the form open: what was taken off stays off, what was added stays added. */
    @Test fun whatWasTakenOffAndPickedComesBack() = runTest {
        val first = files()
        first.open("T1", "J1", task, proof = false)
        first.remove("https://files.test/a.jpg")
        first.remove(TaskFilesController.DOCUMENT)
        first.pickAudit(offered)
        val (here, gone) = pick(first, "1.jpg", "2.jpg")
        val filled = first.filled()!!
        assertTrue(redraw.of(here).exists() && redraw.of(gone).delete())

        val again = files()
        assertTrue(again.open("T1", "J1", task, proof = false, before = filled))
        assertEquals(listOf("", "1.jpg"), again.ui.value!!.files.map { it.name })
        assertEquals("https://files.test/b.jpg", again.ui.value!!.files.first().key)
        assertEquals(DeadlineAudit("A-7", "Riser cupboard"), again.ui.value!!.audit)
        assertTrue(again.changed)
        assertEquals("the one gone from the phone is said", TaskAlert.FilesGone(1), alerts.single())
        alerts.clear()
        assertTrue(files().open("T1", "J1", task, proof = false, before = again.filled()))
        assertTrue("nothing to say", alerts.isEmpty())
    }
}
