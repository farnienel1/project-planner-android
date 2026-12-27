package us.projectplanner.android.ui.deadlines

import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.R
import us.projectplanner.android.data.AttachableAudit
import us.projectplanner.android.data.AttachableAudits
import us.projectplanner.android.data.AttachmentOutcome
import us.projectplanner.android.data.AttachmentPlace
import us.projectplanner.android.data.AttachmentUploads
import us.projectplanner.android.data.DeadlineAudit
import us.projectplanner.android.data.DeadlineDraft
import us.projectplanner.android.data.DeadlineEditing
import us.projectplanner.android.data.DeadlineFile
import us.projectplanner.android.data.DeadlineFormChoices
import us.projectplanner.android.data.DeadlineJob
import us.projectplanner.android.data.DeadlinePerson
import us.projectplanner.android.data.DeadlineSave
import us.projectplanner.android.data.DeadlinesState
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.ReadRetries
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.StoredUpload
import us.projectplanner.android.data.UploadCheckResult
import us.projectplanner.android.data.UploadSource
import us.projectplanner.android.rulebook.DeadlineCopy
import us.projectplanner.android.rulebook.DeadlineDependants
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.files.AttachmentIntake
import us.projectplanner.android.ui.files.FakeRedraw
import us.projectplanner.android.ui.files.PLACE
import us.projectplanner.android.ui.files.photoWithPlace
import us.projectplanner.android.ui.files.pickChecks
import java.io.File

/**
 * The New / Edit, Reschedule and progress steps (parity A43). Days, notes, reasons and which reason needs a note are the
 * rulebook's recorded answers ([DeadlinesPageCanned]); the writes are a fake answering each outcome, as `DeadlineEditorTest`
 * tests the writes themselves.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DeadlineEditControllerTest {
    private val page = DeadlinesPageCanned()

    private class Fake : DeadlineEditing {
        override val connection = MutableStateFlow(true)
        var stop: DeadlineSave? = null
        var hold: (DeadlineDraft) -> DeadlineSave? = { null }
        var holdMove: (String?, String?, String) -> DeadlineSave? = { _, _, _ -> null }
        val answers = ArrayDeque<DeadlineSave>()
        val asked = mutableListOf<String>()
        val drafts = mutableListOf<DeadlineDraft>()
        val opened = mutableListOf<DeadlineCopy>()
        var settled = 0
        override fun settleUnconfirmed() { settled++ }
        /** A slow connection: when set, a save answers once it is completed. */
        var slow: CompletableDeferred<Unit>? = null
        private suspend fun next(what: String): DeadlineSave { asked += what; slow?.await(); return answers.removeFirst() }
        override suspend fun blocked(session: Session) = if (connection.value) stop else DeadlineSave.OnlineOnly("Online only")
        override suspend fun formRefusal(session: Session, job: DeadlineJob, opened: DeadlineCopy?, id: String, draft: DeadlineDraft) = hold(draft)
        override suspend fun rescheduleRefusal(session: Session, opened: DeadlineCopy, dueDayKey: String?, reason: String?, note: String) = holdMove(dueDayKey, reason, note)
        override suspend fun create(session: Session, job: DeadlineJob, id: String, draft: DeadlineDraft): DeadlineSave { drafts += draft; return next("create $id ${job.id} ${job.name}") }
        override suspend fun edit(session: Session, job: DeadlineJob, opened: DeadlineCopy, draft: DeadlineDraft): DeadlineSave { drafts += draft; this.opened += opened; return next("edit ${opened.item.text("id")}") }
        override suspend fun reschedule(session: Session, job: DeadlineJob, opened: DeadlineCopy, dueDayKey: String?, reason: String?, note: String): DeadlineSave { this.opened += opened; return next("move ${opened.item.text("id")} $dueDayKey $reason $note") }
        override suspend fun progress(session: Session, job: DeadlineJob, opened: DeadlineCopy, percent: Int) = next("progress ${opened.item.text("id")} $percent")
        override suspend fun complete(session: Session, job: DeadlineJob, opened: DeadlineCopy) = next("complete ${opened.item.text("id")}")
        override suspend fun reopen(session: Session, job: DeadlineJob, opened: DeadlineCopy) = next("reopen ${opened.item.text("id")}")
    }

    private val editing = Fake()
    private val engine = page.Engine()
    private val session = Session(
        uid = "u-mia", email = null, organizationId = "org1", organizationName = "Test", timeZone = "Europe/London", permissionLevel = "manager",
        user = JsonObject(emptyMap()), userDocument = JsonObject(emptyMap()),
    )
    private var shown: DeadlinesState.Ready? = page.state
    private var choices: DeadlineFormChoices? = DeadlineFormChoices(listOf(DeadlinePerson("u-olly", "Olly Operative"), DeadlinePerson("u-max", "Max Manager")))

    private fun TestScope.controller() = DeadlineEditController(
        engine, editing, CoroutineScope(backgroundScope.coroutineContext), session, current = { shown }, formChoices = { choices }, newId = { "NEW-1" }, nowMs = { page.nowMs + 123 },
    )

    // MARK: - Attach

    private class Uploads : AttachmentUploads {
        var checked: UploadCheckResult = UploadCheckResult.Allowed("application/pdf")
        var hold: CompletableDeferred<Unit>? = null
        /** While it is set, a picked file is still being checked. */
        var checking: CompletableDeferred<Unit>? = null
        val outcomes = ArrayDeque<AttachmentOutcome>()
        val sent = mutableListOf<Pair<AttachmentPlace, String>>()
        val bytes = mutableListOf<String>()
        val back = mutableListOf<StoredUpload>()
        override fun picks(kind: String) = pickChecks { check(kind, it) }
        override suspend fun checkBeforeCopy(kind: String, fileName: String, declaredType: String?, sizeBytes: Long) = checked.takeIf { sizeBytes > 10 }
        override suspend fun check(kind: String, source: UploadSource): UploadCheckResult {
            checking?.await()
            return checked
        }
        override suspend fun upload(session: Session, place: AttachmentPlace, source: UploadSource, stallMs: Long?, onSent: (Long) -> Unit): AttachmentOutcome {
            sent += place to source.fileName
            bytes += source.file.readText()
            hold?.await()
            return outcomes.removeFirst()
        }
        override fun takeBack(session: Session, files: List<StoredUpload>) { back += files }
    }

    private val uploads = Uploads()
    private val redraw = FakeRedraw()
    private val offered = AttachableAudit("A-7", "Riser cupboard", "Snagging", "P-104 High Street", "Mia Manager", 2, "11 Dec 2026")
    private fun TestScope.attaching(scope: CoroutineScope = CoroutineScope(backgroundScope.coroutineContext), sends: CoroutineScope = scope) = DeadlineEditController(
        engine, editing, scope, session, sendScope = sends, current = { shown }, formChoices = { choices }, newId = { "NEW-1" }, nowMs = { page.nowMs + 123 },
        attaching = DeadlineAttaching(uploads, AttachmentIntake(uploads, "health_safety", redraw, "This photo could not be read.", UnconfinedTestDispatcher(testScheduler)), flowOf(AttachableAudits.Ready(listOf(offered)))),
    )
    private fun picked(name: String) = UploadSource(File.createTempFile("pick", ".pdf").apply { deleteOnExit() }, name, "application/pdf", photo = false)
    private fun up(name: String) = StoredUpload("path/$name", "https://files.test/$name")

    /** A file still on its way from the phone: the deadline is not saved without it. Closed meanwhile, the next form does not wait for it. */
    @Test fun nothingIsSavedWhileTheFileIsOnItsWay() = runTest {
        val c = attaching()
        c.openEdit("D-1")
        runCurrent()
        val copied = CompletableDeferred<Unit>()
        c.bringFile { copied.await(); c.pickFile(picked("plan.pdf")) }
        runCurrent()
        assertTrue(c.fileComing.value)
        c.saveForm()
        runCurrent()
        assertFalse("Save would leave the file out", c.form.value!!.busy)
        assertTrue(editing.drafts.isEmpty())
        copied.complete(Unit)
        runCurrent()
        assertFalse(c.fileComing.value)
        assertEquals("plan.pdf", c.form.value!!.fileName)

        val late = CompletableDeferred<Unit>()
        var wanted: Boolean? = null
        c.bringFile { stillWanted -> late.await(); wanted = stillWanted() }
        runCurrent()
        c.closeForm()
        assertFalse(c.fileComing.value)
        c.openEdit("D-1")
        runCurrent()
        late.complete(Unit)
        runCurrent()
        assertEquals(false, wanted)
        assertFalse(c.fileComing.value)
        assertNull(c.form.value!!.fileName)
    }

    /** "Stop waiting" (known issue #1131): Save is there again, with the file the form had. */
    @Test fun aFileOnItsWayCanBeLetGo() = runTest {
        val c = attaching()
        c.openEdit("D-1")
        runCurrent()
        c.pickFile(picked("first.pdf"))
        runCurrent()
        val slow = CompletableDeferred<Unit>()
        var wanted: Boolean? = null
        c.bringFile { stillWanted -> slow.await(); wanted = stillWanted() }
        runCurrent()
        assertTrue(c.fileComing.value)
        c.stopWaiting()
        assertFalse(c.fileComing.value)
        slow.complete(Unit)
        runCurrent()
        assertEquals(false, wanted)
        assertEquals("first.pdf", c.form.value!!.fileName)
    }

    /** A file that is slow to come is let go by picking another: the one picked last is kept, whichever comes last. */
    @Test fun theFilePickedLastIsTheDeadlines() = runTest {
        val c = attaching()
        c.openEdit("D-1")
        runCurrent()
        val slow = CompletableDeferred<Unit>()
        var wanted: Boolean? = null
        c.bringFile { stillWanted -> slow.await(); wanted = stillWanted() }
        runCurrent()
        c.bringFile { c.pickFile(picked("second.pdf")) }
        runCurrent()
        assertFalse("Save does not wait for the first", c.fileComing.value)
        assertEquals("second.pdf", c.form.value!!.fileName)
        slow.complete(Unit)
        runCurrent()
        assertEquals(false, wanted)
        assertEquals("second.pdf", c.form.value!!.fileName)

        // The same for one that is here and still being checked.
        val checking = CompletableDeferred<Unit>()
        uploads.checking = checking
        val third = picked("third.pdf")
        c.pickFile(third)
        runCurrent()
        uploads.checking = null
        c.pickFile(picked("fourth.pdf"))
        runCurrent()
        checking.complete(Unit)
        runCurrent()
        assertEquals("fourth.pdf", c.form.value!!.fileName)
        assertFalse("its copy is gone", third.file.exists())
        assertFalse(c.fileComing.value)
    }

    /** The file goes up first and the deadline is saved with its link; a refused save tried again never sends it twice. */
    @Test fun aPickedFileGoesUpBeforeTheDeadlineIsSaved() = runTest {
        val c = attaching()
        c.openEdit("D-1")
        runCurrent()
        assertNull(c.form.value!!.fileName)
        val source = picked("Riser plan.pdf")
        c.pickFile(source)
        c.pickAudit(offered)
        runCurrent()
        assertEquals("Riser plan.pdf" to DeadlineAudit("A-7", "Riser cupboard"), c.form.value!!.let { it.fileName to it.siteAudit })
        assertTrue("nothing goes up before Save", uploads.sent.isEmpty())
        uploads.outcomes += AttachmentOutcome.Stored(up("plan"))
        editing.answers += listOf(DeadlineSave.Failed("permission-denied"), DeadlineSave.Saved("D-1"))
        c.saveForm()
        runCurrent()
        assertEquals(DeadlineAlert.NotSaved, c.alert.value)
        c.dismissAlert()
        c.saveForm()
        runCurrent()
        assertNull(c.form.value)
        assertEquals(listOf<Pair<AttachmentPlace, String>>(AttachmentPlace.Deadline("job-1") to "Riser plan.pdf"), uploads.sent)
        assertEquals(List(2) { DeadlineFile("Riser plan.pdf", "https://files.test/plan") }, editing.drafts.map { it.file })
        assertEquals(DeadlineAudit("A-7", "Riser cupboard"), editing.drafts.last().siteAudit)
        assertTrue("a saved file is never taken back", uploads.back.isEmpty())
        assertFalse("the app's copy is gone", source.file.exists())
    }

    /** A photo with the place it was taken goes up without it, a HEIC's too; one the phone can't read is refused. */
    @Test fun aPhotoGoesUpWithoutThePlaceItWasTaken() = runTest {
        val c = attaching()
        uploads.checked = UploadCheckResult.Allowed("image/heic")
        c.openEdit("D-1")
        runCurrent()
        redraw.unreadable = { true }
        val broken = photoWithPlace("Riser.heic")
        c.pickFile(broken)
        runCurrent()
        assertEquals(DeadlineAlert.Words("This photo could not be read."), c.alert.value)
        assertNull(c.form.value!!.picked)
        assertFalse(broken.file.exists())
        c.dismissAlert()
        redraw.unreadable = { false }
        val photo = photoWithPlace("Riser.heic")
        c.pickFile(photo)
        runCurrent()
        assertEquals("Riser.jpg", c.form.value!!.fileName)
        uploads.outcomes += AttachmentOutcome.Stored(up("riser"))
        editing.answers += DeadlineSave.Saved("D-1")
        c.saveForm()
        runCurrent()
        assertNull(c.form.value)
        assertEquals(listOf<Pair<AttachmentPlace, String>>(AttachmentPlace.Deadline("job-1") to "Riser.jpg"), uploads.sent)
        assertFalse(PLACE in uploads.bytes.single())
        assertFalse("nothing is left on the phone", photo.file.exists() || redraw.of(photo).exists())
    }

    @Test fun aFileThatDoesNotGoUpSavesNothing() = runTest {
        val c = attaching()
        c.openEdit("D-1")
        runCurrent()
        c.pickFile(picked("plan.pdf"))
        runCurrent()
        listOf(
            AttachmentOutcome.Failed(stalled = true) to DeadlineAlert.FileNotAttached,
            AttachmentOutcome.Refused("Use a photo or a PDF.") to DeadlineAlert.Words("Use a photo or a PDF."),
        ).forEach { (outcome, alert) ->
            uploads.outcomes += outcome
            c.saveForm()
            runCurrent()
            assertEquals(alert, c.alert.value)
            assertEquals(Triple("plan.pdf", false, false), c.form.value!!.let { Triple(it.fileName, it.busy, it.uploading) })
            c.dismissAlert()
        }
        assertTrue(editing.asked.isEmpty())
    }

    @Test fun closingStopsAnUploadAndTakesTheFileBack() = runTest {
        val c = attaching()
        c.openEdit("D-1")
        runCurrent()
        c.pickFile(picked("plan.pdf"))
        runCurrent()
        uploads.hold = CompletableDeferred()
        c.saveForm()
        runCurrent()
        assertTrue(c.form.value!!.uploading)
        c.closeForm()
        assertNull(c.form.value)
        uploads.hold!!.complete(Unit)
        runCurrent()
        assertTrue("nothing was saved", editing.asked.isEmpty())

        // Up, but the save was refused: closing the form takes it back.
        uploads.hold = null
        c.openEdit("D-1")
        runCurrent()
        c.pickFile(picked("plan.pdf"))
        runCurrent()
        uploads.outcomes += AttachmentOutcome.Stored(up("one"))
        editing.answers += DeadlineSave.NotAllowed
        c.saveForm()
        runCurrent()
        c.closeForm()
        assertEquals(listOf(up("one")), uploads.back)

        // No answer came: the deadline may name it, so it stays, even once another file is picked.
        c.openEdit("D-1")
        runCurrent()
        c.pickFile(picked("plan.pdf"))
        runCurrent()
        uploads.outcomes += AttachmentOutcome.Stored(up("two"))
        editing.answers += DeadlineSave.Unconfirmed()
        c.saveForm()
        runCurrent()
        c.dismissAlert()
        c.pickFile(picked("other.pdf"))
        runCurrent()
        assertEquals("other.pdf" to null, c.form.value!!.let { it.fileName to it.stored })
        c.closeForm()
        assertEquals(listOf(up("one")), uploads.back)
    }

    /** Known issue #1392: another company opens while the file goes up. The deadline is saved with it, or the file is taken back. */
    @Test fun aSaveWithItsFileGoesOnWhenThePageIsGone() = runTest {
        val ends = listOf(
            Triple(AttachmentOutcome.Stored(up("saved")), DeadlineSave.Saved("D-1"), emptyList<StoredUpload>()),
            Triple(AttachmentOutcome.Stored(up("refused")), DeadlineSave.NotAllowed, listOf(up("refused"))),
            Triple(AttachmentOutcome.Failed(), null, emptyList()),
        )
        for ((sent, answer, back) in ends) {
            uploads.back.clear()
            editing.asked.clear()
            val page = CoroutineScope(StandardTestDispatcher(testScheduler))
            val c = attaching(page, CoroutineScope(backgroundScope.coroutineContext))
            c.openEdit("D-1")
            runCurrent()
            val copy = picked("plan.pdf")
            c.pickFile(copy)
            runCurrent()
            uploads.hold = CompletableDeferred()
            c.saveForm()
            runCurrent()
            assertTrue(c.form.value!!.uploading)
            page.cancel()
            c.pageGone()
            uploads.outcomes += sent
            answer?.let { editing.answers += it }
            uploads.hold!!.complete(Unit)
            runCurrent()
            assertEquals("$answer", if (answer == null) emptyList() else listOf("edit D-1"), editing.asked)
            assertEquals("$answer", back, uploads.back)
            assertFalse("the app's copy goes: $answer", copy.file.exists())
        }
        assertEquals("the file saved is the one that went up", up("saved").url, editing.drafts.first().file!!.url)
    }

    /** Known issue #815: the page closed with its form open. What was typed goes; a save on its way, its file included, does not. */
    @Test fun oncePageClosesItsFormGoesUnlessItIsBeingSaved() = runTest {
        val c = attaching()
        c.openEdit("D-1")
        runCurrent()
        c.pageClosed()
        assertNull(c.form.value)
        c.openEdit("D-1")
        runCurrent()
        c.pickFile(picked("plan.pdf"))
        runCurrent()
        uploads.hold = CompletableDeferred()
        uploads.outcomes += AttachmentOutcome.Stored(up("plan"))
        editing.answers += DeadlineSave.Saved("D-1")
        c.saveForm()
        runCurrent()
        c.pageClosed()
        assertTrue("the upload goes on", c.form.value!!.uploading)
        uploads.hold!!.complete(Unit)
        runCurrent()
        assertEquals("saved once", 1, editing.asked.size)
        assertNull("and its form closed", c.form.value)
        assertTrue(uploads.back.isEmpty())
    }

    @Test fun aFileTheRulebookRefusesIsNotPicked() = runTest {
        val c = attaching()
        c.openEdit("D-1")
        runCurrent()
        uploads.checked = UploadCheckResult.Refused("This file is too large.")
        assertFalse(c.mayPick("plan.pdf", "application/pdf", 11))
        assertEquals(DeadlineAlert.Words("This file is too large."), c.alert.value)
        c.dismissAlert()
        val source = picked("plan.pdf")
        c.pickFile(source)
        runCurrent()
        assertEquals(DeadlineAlert.Words("This file is too large."), c.alert.value)
        assertNull(c.form.value!!.picked)
        assertFalse(source.file.exists())
        // No answer is no "no": it is asked again with the same file.
        c.dismissAlert()
        uploads.checked = UploadCheckResult.RulesUnavailable
        c.pickFile(picked("plan.pdf"))
        runCurrent()
        uploads.checked = UploadCheckResult.Allowed("application/pdf")
        c.retryAlert()
        runCurrent()
        assertEquals("plan.pdf", c.form.value!!.fileName)
    }

    // MARK: - New / Edit

    @Test fun aNewDeadlineOpensAsTheOtherAppsAndIsSavedAsTyped() = runTest {
        val c = controller()
        c.openNew()
        runCurrent()
        val open = c.form.value!!
        assertEquals(DeadlineJob("job-1", false, "High Street · P-104"), open.job)
        assertEquals(DeadlineFormFields(trade = "General", hasStart = true, startDayKey = "2026-12-24", dueDayKey = "2026-12-24", reminder = true), open.fields)
        assertEquals("Thu 24 Dec 2026", open.dueText)
        assertEquals("the rulebook's trades, as the website offers them", page.trades(null), open.trades)
        c.change(open.fields.copy(title = "Second fix", floors = listOf("Roof"), customFloor = true, customFloors = "Plant deck, Lift 2", dueDayKey = "2027-01-08", people = listOf("u-max")))
        runCurrent()
        assertEquals("Fri 8 Jan 2027", c.form.value!!.dueText)
        editing.answers += DeadlineSave.Saved("NEW-1")
        c.saveForm()
        assertTrue("Saving… until the server has answered", c.form.value!!.busy)
        runCurrent()
        assertNull(c.form.value)
        assertNull(c.alert.value)
        assertEquals(listOf("create NEW-1 job-1 High Street · P-104"), editing.asked)
        val draft = editing.drafts.single()
        assertEquals("floors go as typed; the rulebook trims them", listOf("Roof", "Plant deck", " Lift 2"), draft.floors)
        assertEquals(listOf(DeadlinePerson("u-max", "Max Manager")), draft.people)
        assertEquals("2026-12-24" to "2027-01-08", draft.startDayKey to draft.dueDayKey)
        assertEquals(engine.missed.toString(), 0, engine.missed.size)
    }

    /** The form waits for the company's lists. Tapped again meanwhile, it opened a second time over what was typed by then. */
    @Test fun aSecondTapWhileTheFormIsOnItsWayOpensNothing() = runTest {
        val lists = CompletableDeferred<Unit>()
        val c = DeadlineEditController(
            engine, editing, CoroutineScope(backgroundScope.coroutineContext), session, current = { shown }, formChoices = { lists.await(); choices }, newId = { "NEW-1" }, nowMs = { page.nowMs + 123 },
        )
        c.openNew()
        c.openNew()
        runCurrent()
        assertTrue("the page says that it is on its way", c.opening.value)
        lists.complete(Unit)
        runCurrent()
        assertFalse(c.opening.value)
        c.change(c.form.value!!.fields.copy(title = "Second fix"))
        c.openNew()
        runCurrent()
        assertEquals("Second fix", c.form.value!!.fields.title)
    }

    /** Back, or the page left, while the form is on its way: it does not open by itself later. */
    @Test fun aFormGivenUpOnItsWayDoesNotOpen() = runTest {
        val lists = CompletableDeferred<Unit>()
        val c = DeadlineEditController(
            engine, editing, CoroutineScope(backgroundScope.coroutineContext), session, current = { shown }, formChoices = { lists.await(); choices }, newId = { "NEW-1" }, nowMs = { page.nowMs + 123 },
        )
        c.openNew()
        runCurrent()
        c.pageClosed()
        lists.complete(Unit)
        runCurrent()
        assertNull(c.form.value)
        assertFalse(c.opening.value)
    }

    /** "Select all live users" ticks everybody on this job, and once they all are, "Clear live" takes them off again: whoever else is on it stays. */
    @Test fun everybodyOnThisJobIsTickedAndClearedInOneTap() = runTest {
        choices = choices!!.copy(people = listOf(
            DeadlinePerson("u-ann", "Ann Lee", "On this job", isLive = true), DeadlinePerson("u-zed", "Zed Lee", "On this job · Electrician", isLive = true),
        ) + choices!!.people)
        val c = controller()
        c.openEdit("D-1")
        runCurrent()
        // Olly, and somebody no longer offered: neither is on this job.
        assertEquals(listOf("u-olly", "u-gone"), c.form.value!!.fields.people)
        assertEquals("kept, and shown first (1.190.0, point 39)", DeadlinePerson("u-gone", "Gone Person", ALREADY_ON_IT), c.form.value!!.people.first())
        assertFalse(c.form.value!!.allLive)
        c.change(c.form.value!!.liveTapped())
        runCurrent()
        assertEquals(listOf("u-olly", "u-gone", "u-ann", "u-zed"), c.form.value!!.fields.people)
        assertTrue(c.form.value!!.allLive)
        c.change(c.form.value!!.fields.copy(people = c.form.value!!.fields.people - "u-zed"))
        runCurrent()
        assertFalse("one of them is off again", c.form.value!!.allLive)
        c.change(c.form.value!!.liveTapped())
        c.change(c.form.value!!.liveTapped())
        runCurrent()
        assertEquals(listOf("u-olly", "u-gone"), c.form.value!!.fields.people)
    }

    /** What Save waits for is the rulebook's words, asked again with each change; turning the start off sends none. */
    @Test fun theRulebooksWordsHoldTheForm() = runTest {
        editing.hold = { if (it.title.isBlank()) DeadlineSave.Refused("Give the deadline a title to continue.") else null }
        val c = controller()
        c.openNew()
        runCurrent()
        assertEquals(DeadlineSave.Refused("Give the deadline a title to continue."), c.form.value!!.hold)
        c.change(c.form.value!!.fields.copy(title = "x"))
        runCurrent()
        assertNull(c.form.value!!.hold)
        c.toggleStart(false)
        runCurrent()
        assertNull(c.form.value!!.draft.startDayKey)
        c.toggleStart(true)
        runCurrent()
        assertEquals("the day comes back", "2026-12-24", c.form.value!!.draft.startDayKey)
        // A day in words that can't be had holds the form rather than showing the old one as if it were right.
        engine.without += "deadlineDayText"
        c.change(c.form.value!!.fields.copy(dueDayKey = "2027-01-15"))
        runCurrent()
        assertEquals(DeadlineSave.RulesUnavailable, c.form.value!!.hold)
    }

    @Test fun anEditOpensFilledWithWhatIsStored() = runTest {
        val c = controller()
        c.openEdit("D-1")
        runCurrent()
        val ui = c.form.value!!
        assertEquals("D-1", ui.id)
        assertEquals("First fix" to "Sockets", ui.fields.title to ui.fields.detail)
        assertEquals("its own trade first, as it is spelled", page.trades("Joinery") to "Joinery", ui.trades to ui.trades.first())
        assertEquals("then those of a new one", page.trades(null), ui.trades.drop(1))
        assertEquals("the chips, then the rest under Custom", listOf("Ground Floor") to "Plant deck, Lift 2", ui.fields.floors to ui.fields.customFloors)
        assertTrue(ui.fields.customFloor)
        assertEquals("2026-12-01" to "2027-01-08", ui.fields.startDayKey to ui.fields.dueDayKey)
        assertEquals("the linked audit is kept", DeadlineAudit("A-1", "Snagging"), ui.draft.siteAudit)
        // Somebody on it who is no longer offered stays, under the name stored with it.
        assertEquals(listOf(DeadlinePerson("u-olly", "Olly Operative"), DeadlinePerson("u-gone", "Gone Person", ALREADY_ON_IT)), ui.draft.people)
        editing.answers += DeadlineSave.NothingToSave
        c.saveForm()
        runCurrent()
        assertEquals(listOf("edit D-1"), editing.asked)
        assertNull(c.form.value)
    }

    /** Points 39 and 40: an id in another letter case is the same person, ticked once and saved as it is stored; no answer opens no form. */
    @Test fun somebodyOfferedUnderAnotherSpellingIsNotShownTwice() = runTest {
        choices = choices!!.copy(people = listOf(DeadlinePerson("U-OLLY", "Olly Operative"), DeadlinePerson("u-max", "Max Manager")))
        val c = controller()
        c.openEdit("D-1")
        runCurrent()
        assertEquals(listOf("u-gone", "u-olly", "u-max"), c.form.value!!.people.map { it.id })
        assertEquals(listOf("u-olly", "u-gone"), c.form.value!!.draft.people.map { it.id })
        c.pageClosed()
        engine.without += "deadlineFormKept"
        c.openEdit("D-1")
        runCurrent()
        assertNull(c.form.value)
        assertTrue(c.alert.value is DeadlineAlert.RulesUnavailable)
    }

    /** No day is ever filled in for a due date that is not there, nor a reminder or a start. */
    @Test fun editingADeadlineWithNoDueDateLeavesItUnchosen() = runTest {
        val c = controller()
        c.openEdit("D-2")
        runCurrent()
        val ui = c.form.value!!
        assertNull(ui.fields.dueDayKey)
        assertNull(ui.draft.dueDayKey)
        assertEquals("" to "", ui.dueText to ui.startText)
        assertFalse(ui.fields.hasStart || ui.fields.reminder)
        // Something else is changed and saved: it goes without a day (rulebook 1.187.0).
        c.change(ui.fields.copy(title = "Undated, level 2"))
        runCurrent()
        assertEquals("" to null, c.form.value!!.let { it.dueText to it.hold })
        editing.answers += DeadlineSave.Saved("D-2")
        c.saveForm()
        runCurrent()
        assertNull(c.form.value)
        assertEquals("Undated, level 2" to null, editing.drafts.single().let { it.title to it.dueDayKey })
        c.openReschedule("D-2")
        runCurrent()
        val move = c.reschedule.value!!
        assertNull(move.dayKey)
        assertEquals("No due date" to "", move.currentText to move.movedNote)
        assertEquals(engine.missed.toString(), 0, engine.missed.size)
    }

    /** iOS "No due date" and "Clear due date": today goes in with a tap, and out again only on one stored without a day. */
    @Test fun aDueDateIsPutInWithATapAndCanBeTakenOutAgain() = runTest {
        val c = controller()
        c.openEdit("D-2")
        runCurrent()
        assertTrue(c.form.value!!.mayClearDue)
        c.addDue()
        runCurrent()
        c.openedDue().let { (day, words) ->
            assertEquals("2026-12-24", day)
            assertTrue(words, words.isNotEmpty())
        }
        c.change(c.form.value!!.fields.copy(dueDayKey = "2027-01-15"))
        c.addDue()
        runCurrent()
        assertEquals("a day that is there stays", "2027-01-15", c.openedDue().first)
        c.clearDue()
        runCurrent()
        assertEquals(null to "", c.openedDue())
        editing.answers += DeadlineSave.Saved("D-2")
        c.saveForm()
        runCurrent()
        assertNull("what no day means is the rulebook's", editing.drafts.single().dueDayKey)
        // Stored with a day, or new: it can be changed, not taken out.
        for (open in listOf<() -> Unit>({ c.openEdit("D-1") }, { c.openNew() })) {
            open()
            runCurrent()
            val day = c.openedDue().first
            assertFalse(c.form.value!!.mayClearDue)
            c.clearDue()
            runCurrent()
            assertEquals(day, c.openedDue().first)
            assertTrue(day != null)
            c.closeForm()
        }
        // Without the company's day nothing is put in.
        c.openEdit("D-2")
        runCurrent()
        engine.without += "dayKeyInOrganizationZone"
        c.addDue()
        runCurrent()
        assertNull(c.openedDue().first)
        assertTrue(c.alert.value is DeadlineAlert.RulesUnavailable)
    }

    private fun DeadlineEditController.openedDue() = form.value!!.let { it.fields.dueDayKey to it.dueText }

    /** A refusal keeps the page and everything typed, says why, and can be tried again. */
    @Test fun aRefusedSaveKeepsWhatWasTyped() = runTest {
        val c = controller()
        c.openEdit("D-1")
        runCurrent()
        c.change(c.form.value!!.fields.copy(title = "First fix, level 2"))
        runCurrent()
        listOf(
            DeadlineSave.Refused("Not saved — changed or deleted on another device") to DeadlineAlert.Words("Not saved — changed or deleted on another device"),
            DeadlineSave.OnlineOnly("Online only") to DeadlineAlert.Words("Online only"),
            DeadlineSave.NotAllowed to DeadlineAlert.NotAllowed,
            DeadlineSave.Failed("permission-denied") to DeadlineAlert.NotSaved,
            DeadlineSave.Unconfirmed() to DeadlineAlert.NotConfirmed,
        ).forEach { (answer, alert) ->
            editing.answers += answer
            c.saveForm()
            runCurrent()
            assertEquals(alert, c.alert.value)
            assertEquals("First fix, level 2" to false, c.form.value!!.let { it.fields.title to it.busy })
            c.dismissAlert()
            assertNull(c.alert.value)
        }
        editing.answers += listOf(DeadlineSave.RulesUnavailable, DeadlineSave.Saved("D-1"))
        c.saveForm()
        runCurrent()
        assertTrue(c.alert.value is DeadlineAlert.RulesUnavailable)
        c.retryAlert()
        runCurrent()
        assertNull(c.form.value)
        assertNull(c.alert.value)
    }

    /** D-1 as somebody else has meanwhile changed it: another title, trade and floors, a week later, Max on it. */
    private fun newerD1(vararg more: Pair<String, String>): DeadlineCopy {
        val copy = page.state.rows.first { it.item.text("id") == "D-1" }.copy
        return DeadlineCopy(JsonObject(copy.item + mapOf(
            "title" to JsonPrimitive("First fix, block B"), "trade" to JsonPrimitive("Plumbing"),
            "location" to JsonPrimitive("Plant deck"), "locations" to JsonArray(listOf(JsonPrimitive("Plant deck"), JsonPrimitive("Roof"))),
            "dueDayKey" to JsonPrimitive("2027-01-15"), "dueMs" to page.dayStart("2027-01-15"),
            "assignees" to JsonArray(listOf(JsonPrimitive("Max Manager"))), "assigneeUserIds" to JsonArray(listOf(JsonPrimitive("u-max"))),
        ) + more.associate { it.first to JsonPrimitive(it.second) }), copy.raw)
    }

    private val keptWords = "Not saved yet: somebody else changed this deadline while you had it open. The form now shows their changes and keeps yours."

    /**
     * Known issue #601: somebody else saved the deadline meanwhile. What was typed stays, everything else shows theirs, the
     * form says so in the rulebook's words, and saving again is made on their copy. The same after a lost answer.
     */
    @Test fun whatWasTypedIsKeptOverTheirCopyAndSavedOnIt() = runTest {
        for (answer in listOf(DeadlineSave.Refused("Not saved, changed", newerD1()), DeadlineSave.Unconfirmed(newerD1()))) {
            editing.asked.clear()
            editing.opened.clear()
            val c = controller()
            c.openEdit("D-1")
            runCurrent()
            c.change(c.form.value!!.fields.copy(title = "First fix, level 2"))
            runCurrent()
            editing.answers += listOf(answer, DeadlineSave.Saved("D-1"))
            c.saveForm()
            runCurrent()
            val said = "$keptWords You both changed: title. Yours is shown, and saving again replaces theirs. Check it, then save again."
            assertEquals(DeadlineAlert.Words(said), c.alert.value)
            c.dismissAlert()
            val ui = c.form.value!!
            assertEquals("still said once the alert is closed", listOf(said, null, false), listOf(ui.said, ui.overtaken, ui.busy))
            assertEquals("typed stays, the rest is theirs", listOf("First fix, level 2", "Plumbing", "2027-01-15", "Fri 15 Jan 2027"), listOf(ui.fields.title, ui.fields.trade, ui.fields.dueDayKey, ui.dueText))
            assertEquals("their trade can be picked", page.trades("Plumbing"), ui.trades)
            assertEquals(listOf("Roof") to "Plant deck", ui.fields.floors to ui.fields.customFloors)
            assertEquals(listOf(DeadlinePerson("u-max", "Max Manager")), ui.draft.people)
            assertEquals("the linked audit stays", DeadlineAudit("A-1", "Snagging"), ui.draft.siteAudit)
            c.saveForm()
            runCurrent()
            assertNull(c.form.value)
            assertEquals("made on their copy", newerD1(), editing.opened.last())
            assertEquals("floors nobody touched go back as stored, the first one first", listOf("Plant deck", "Roof"), editing.drafts.last().floors)
        }
        assertEquals(engine.missed.toString(), 0, engine.missed.size)
    }

    /** Overtaken a second time: what was typed since is laid over the newest copy, with the audit they linked. */
    @Test fun theFormMayBeOvertakenAgain() = runTest {
        val c = controller()
        c.openEdit("D-1")
        runCurrent()
        c.change(c.form.value!!.fields.copy(title = "First fix, level 2"))
        runCurrent()
        val newest = newerD1("trade" to "Joinery", "siteAuditId" to "A-2", "siteAuditTitle" to "Handover")
        editing.answers += listOf(DeadlineSave.Refused("Changed", newerD1()), DeadlineSave.Refused("Changed", newest), DeadlineSave.Saved("D-1"))
        c.saveForm()
        runCurrent()
        c.change(c.form.value!!.fields.copy(detail = "Risers"))
        runCurrent()
        c.saveForm()
        runCurrent()
        val ui = c.form.value!!
        assertEquals(listOf("First fix, level 2", "Risers", "Joinery"), listOf(ui.fields.title, ui.fields.detail, ui.fields.trade))
        assertEquals(DeadlineAudit("A-2", "Handover"), ui.draft.siteAudit)
        assertEquals("$keptWords Check it, then save again.", ui.said)
        c.saveForm()
        runCurrent()
        assertNull(c.form.value)
        assertEquals(newest, editing.opened.last())
        assertEquals(engine.missed.toString(), 0, engine.missed.size)
    }

    /** Floors typed under "Custom" are kept as floors, not as the text between two commas. */
    @Test fun floorsTypedAreKeptOverTheirs() = runTest {
        val c = controller()
        c.openEdit("D-1")
        runCurrent()
        c.change(c.form.value!!.fields.copy(title = "First fix, level 2", floors = listOf("Roof"), customFloors = " Lift 3, "))
        runCurrent()
        editing.answers += DeadlineSave.Refused("Changed", newerD1())
        c.saveForm()
        runCurrent()
        val ui = c.form.value!!
        assertEquals(listOf("Roof") to "Lift 3", ui.fields.floors to ui.fields.customFloors)
        assertEquals("$keptWords You both changed: title, floors. Yours is shown, and saving again replaces theirs. Check it, then save again.", ui.said)
        assertEquals(engine.missed.toString(), 0, engine.missed.size)
    }

    /** The file picked, up already, goes with the next save: it is neither sent again nor taken back. */
    @Test fun aPickedFileStaysOverTheirCopy() = runTest {
        val c = attaching()
        c.openEdit("D-1")
        runCurrent()
        c.pickFile(picked("plan.pdf"))
        runCurrent()
        uploads.outcomes += AttachmentOutcome.Stored(up("plan"))
        editing.answers += listOf(DeadlineSave.Refused("Changed", newerD1()), DeadlineSave.Saved("D-1"))
        c.saveForm()
        runCurrent()
        assertEquals("First fix, block B" to "plan.pdf", c.form.value!!.let { it.fields.title to it.fileName })
        c.saveForm()
        runCurrent()
        assertNull(c.form.value)
        assertEquals(1, uploads.sent.size)
        assertEquals(DeadlineFile("plan.pdf", "https://files.test/plan"), editing.drafts.last().file)
        assertTrue(uploads.back.isEmpty())
        assertEquals(engine.missed.toString(), 0, engine.missed.size)
    }

    /**
     * P793: they attached a file meanwhile too, by the same name. Fails without the fix: theirs was replaced without a word.
     * Ours goes up once however often Save is pressed.
     */
    @Test fun aFileBothAttachedIsSaidBeforeTheirsIsReplaced() = runTest {
        val c = attaching()
        c.openEdit("D-1")
        runCurrent()
        c.pickFile(picked("plan.pdf"))
        runCurrent()
        uploads.outcomes += AttachmentOutcome.Stored(up("plan"))
        val theirs = newerD1("fileName" to "plan.pdf", "fileURL" to "https://files.test/theirs")
        editing.answers += listOf(DeadlineSave.Refused("Changed", theirs), DeadlineSave.Failed("unavailable"), DeadlineSave.Saved("D-1"))
        c.saveForm()
        runCurrent()
        val said = "$keptWords You both changed: file. Yours is shown, and saving again replaces theirs. Check it, then save again."
        assertEquals(DeadlineAlert.Words(said), c.alert.value)
        assertEquals(listOf(said, "plan.pdf", null, false), c.form.value!!.let { listOf(it.said, it.fileName, it.overtaken, it.busy) })
        repeat(2) {
            c.dismissAlert()
            c.saveForm()
            runCurrent()
        }
        assertNull(c.form.value)
        assertEquals("made on their copy", listOf(theirs, theirs), editing.opened.takeLast(2))
        assertEquals("up once", listOf("plan.pdf"), uploads.sent.map { it.second })
        assertEquals(List(3) { DeadlineFile("plan.pdf", "https://files.test/plan") }, editing.drafts.map { it.file })
        assertTrue(uploads.back.isEmpty())
        assertEquals(engine.missed.toString(), 0, engine.missed.size)
    }

    /** Our own save went in without an answer, then they changed the deadline: the file on it is ours, and no clash is said. */
    @Test fun ourOwnFileStoredByALostSaveIsNoClash() = runTest {
        val c = attaching()
        c.openEdit("D-1")
        runCurrent()
        c.pickFile(picked("plan.pdf"))
        runCurrent()
        uploads.outcomes += AttachmentOutcome.Stored(up("plan"))
        editing.answers += listOf(DeadlineSave.Unconfirmed(), DeadlineSave.Unconfirmed(newerD1("fileName" to "plan.pdf", "fileURL" to "https://files.test/plan")))
        c.saveForm()
        runCurrent()
        assertEquals(DeadlineAlert.NotConfirmed, c.alert.value)
        c.dismissAlert()
        c.saveForm()
        runCurrent()
        assertEquals("$keptWords Check it, then save again.", c.form.value!!.said)
        assertEquals(1, uploads.sent.size)
        assertEquals(engine.missed.toString(), 0, engine.missed.size)
    }

    /** Deleted meanwhile: what was typed stays to be copied, the rulebook says it can't be saved, and it is never sent again. */
    @Test fun aDeletedDeadlineKeepsWhatWasTypedAndIsNotSaved() = runTest {
        for (answer in listOf(DeadlineSave.Refused("Changed or deleted", deleted = true), DeadlineSave.Unconfirmed(deleted = true))) {
            editing.asked.clear()
            val c = controller()
            c.openEdit("D-1")
            runCurrent()
            c.change(c.form.value!!.fields.copy(title = "First fix, level 2"))
            runCurrent()
            editing.answers += answer
            c.saveForm()
            runCurrent()
            val said = "This deadline was deleted on another device, so your changes cannot be saved. Copy anything you need, then close this."
            assertEquals(DeadlineAlert.Words(said), c.alert.value)
            c.dismissAlert()
            c.refreshForm()
            c.saveForm()
            runCurrent()
            assertEquals(listOf("First fix, level 2", said, answer, false), c.form.value!!.let { listOf(it.fields.title, it.said, it.overtaken, it.busy) })
            assertEquals("sent once", 1, editing.asked.size)
            c.closeForm()
            assertNull(c.form.value)
        }
        assertEquals(engine.missed.toString(), 0, engine.missed.size)
    }

    /** No rulebook answer: it says so, everything typed stays, that copy is never sent again, and it can be asked again. */
    @Test fun withoutAnAnswerWhatWasTypedStaysAndNothingIsSent() = runTest {
        for (missing in listOf("deadlineFormOverNewer", "deadlineDayText")) {
            editing.asked.clear()
            val c = controller()
            c.openEdit("D-1")
            runCurrent()
            c.change(c.form.value!!.fields.copy(title = "First fix, level 2"))
            runCurrent()
            val refused = DeadlineSave.Refused("Not saved, changed", newerD1())
            editing.answers += refused
            engine.without += missing
            c.saveForm()
            runCurrent()
            assertTrue(c.alert.value is DeadlineAlert.RulesUnavailable)
            c.saveForm()
            runCurrent()
            assertEquals("sent once", 1, editing.asked.size)
            assertEquals(listOf("First fix, level 2", "2027-01-08", refused, null, false), c.form.value!!.let { listOf(it.fields.title, it.fields.dueDayKey, it.overtaken, it.said, it.busy) })
            engine.without.clear()
            c.retryAlert()
            runCurrent()
            assertEquals(listOf("First fix, level 2", "2027-01-15", null), c.form.value!!.let { listOf(it.fields.title, it.fields.dueDayKey, it.overtaken) })
            c.closeForm()
        }
        assertEquals(engine.missed.toString(), 0, engine.missed.size)
    }

    /** Save pressed before the day just picked is in words: a refusal keeps that day's words, never the old day's (known issue #631). */
    @Test fun aRefusedSaveKeepsTheWordsOfADayPickedJustBefore() = runTest {
        for (answer in listOf(DeadlineSave.Failed("unavailable"), DeadlineSave.Refused("Not saved, changed", newerD1()))) {
            editing.hold = { if (it.dueDayKey == "2027-01-15") DeadlineSave.Refused("Too late") else null }
            val c = controller()
            c.openEdit("D-1")
            runCurrent()
            c.change(c.form.value!!.fields.copy(dueDayKey = "2027-01-15"))
            editing.answers += answer
            c.saveForm()
            runCurrent()
            val ui = c.form.value!!
            assertEquals("2027-01-15" to "Fri 15 Jan 2027", ui.fields.dueDayKey to ui.dueText)
            assertEquals("what Save waits for is that day's too", DeadlineSave.Refused("Too late"), ui.hold)
            assertEquals("what was typed is over theirs", false to null, ui.busy to ui.overtaken)
        }
        assertEquals(engine.missed.toString(), 0, engine.missed.size)
    }

    /** Closing the form gives up on pressing again, so a save whose answer never came is looked up. */
    @Test fun closingTheFormLooksUpALostSave() = runTest {
        val c = controller()
        c.openNew()
        runCurrent()
        assertEquals(0, editing.settled)
        c.closeForm()
        assertEquals(1, editing.settled)
    }

    /**
     * Owner decision 17 Nov ("A save never sticks on Saving…") and iOS's cross, never greyed out: a slow save does not hold
     * the person in the form. It carries on, a form opened since is left alone, and a late refusal still says so, naming the deadline.
     */
    @Test fun closingDuringASaveLetsItCarryOnAndALateFailureStillSaysSo() = runTest {
        val c = attaching()
        for ((answer, said) in listOf(
            DeadlineSave.NotAllowed to DeadlineAlert.NotAllowed, DeadlineSave.Unconfirmed() to DeadlineAlert.Overtaken, DeadlineSave.Saved("D-1") to null,
            // Nothing to repeat: OK only.
            DeadlineSave.RulesUnavailable to DeadlineAlert.RulesUnavailable(retry = null),
        )) {
            val slow = CompletableDeferred<Unit>()
            editing.slow = slow
            val settled = editing.settled
            c.openEdit("D-1")
            runCurrent()
            c.pickFile(picked("plan.pdf"))
            runCurrent()
            uploads.outcomes += AttachmentOutcome.Stored(up(answer.toString()))
            editing.answers += answer
            c.saveForm()
            runCurrent()
            assertEquals(true to false, c.form.value!!.let { it.busy to it.uploading })
            c.closeForm()
            assertNull(c.form.value)
            c.openNew()
            runCurrent()
            slow.complete(Unit)
            runCurrent()
            assertEquals(said?.let { DeadlineAlert.Late("First fix", it) }, c.alert.value)
            val overTheApp = when (said) {
                null -> null
                DeadlineAlert.NotAllowed -> LateReason.Own(R.string.deadline_not_allowed, "First fix")
                DeadlineAlert.Overtaken -> LateReason.Own(R.string.server_wait_not_confirmed, "First fix")
                else -> LateReason.NoRules("First fix")
            }
            assertEquals("the app names it too, in the same words", overTheApp, c.failed.first())
            assertEquals("the form opened since stays, and is free", "NEW-1" to false, c.form.value!!.let { it.id to it.busy })
            assertEquals("a press never confirmed is looked up once the save has answered", 1, editing.settled - settled)
            c.dismissAlert()
            c.closeForm()
        }
        assertEquals(4, editing.asked.size)
        assertEquals(
            "only a file whose save did not happen is taken back",
            listOf(DeadlineSave.NotAllowed, DeadlineSave.RulesUnavailable).map { up(it.toString()) }, uploads.back,
        )
    }

    /** The same on Reschedule. */
    @Test fun closingRescheduleDuringItsSaveLetsItCarryOnAndALateFailureStillSaysSo() = runTest {
        val c = controller()
        for ((answer, said) in listOf(DeadlineSave.Failed("unavailable") to DeadlineAlert.NotSaved, DeadlineSave.Unconfirmed() to DeadlineAlert.Overtaken, DeadlineSave.Saved("D-1") to null)) {
            val slow = CompletableDeferred<Unit>()
            editing.slow = slow
            c.openReschedule("D-1")
            runCurrent()
            c.pickDay("2027-01-15")
            runCurrent()
            editing.answers += answer
            c.confirmReschedule()
            runCurrent()
            assertTrue(c.reschedule.value!!.busy)
            c.closeReschedule()
            assertNull(c.reschedule.value)
            c.openReschedule("D-1")
            runCurrent()
            slow.complete(Unit)
            runCurrent()
            assertEquals(said?.let { DeadlineAlert.Late("First fix", it) }, c.alert.value)
            assertFalse("the page opened since stays, and is free", c.reschedule.value!!.busy)
            c.dismissAlert()
            c.closeReschedule()
        }
        assertEquals(3, editing.asked.size)
    }

    /** A new deadline keeps the id its form opened with: pressing again after a lost answer is the same deadline. */
    @Test fun aNewDeadlineKeepsItsIdUntilTheFormCloses() = runTest {
        var made = 0
        val c = DeadlineEditController(
            engine, editing, CoroutineScope(backgroundScope.coroutineContext), session, current = { shown }, formChoices = { choices }, newId = { "NEW-${++made}" }, nowMs = { page.nowMs + 123 },
        )
        c.openNew()
        runCurrent()
        editing.answers += listOf(DeadlineSave.Unconfirmed(), DeadlineSave.Saved("NEW-1"))
        c.saveForm()
        runCurrent()
        assertEquals(DeadlineAlert.NotConfirmed, c.alert.value)
        c.change(c.form.value!!.fields.copy(title = "Second thoughts"))
        runCurrent()
        c.saveForm()
        runCurrent()
        assertNull(c.form.value)
        c.openNew()
        runCurrent()
        assertEquals("another form is another deadline", "NEW-2", c.form.value!!.id)
        assertEquals(List(2) { "create NEW-1 job-1 High Street · P-104" }, editing.asked)
    }

    @Test fun nothingOpensOfflineOrWithoutTheRules() = runTest {
        val c = controller()
        editing.connection.value = false
        c.openNew()
        runCurrent()
        assertNull(c.form.value)
        assertEquals(DeadlineAlert.Words("Online only"), c.alert.value)
        c.dismissAlert()
        editing.connection.value = true
        engine.without += "deadlineFormValues"
        c.openNew()
        runCurrent()
        assertNull("not a day of this phone's own", c.form.value)
        assertTrue(c.alert.value is DeadlineAlert.RulesUnavailable)
        engine.without.clear()
        c.retryAlert()
        runCurrent()
        assertNotNull(c.form.value)
        c.closeForm()
        // The trades have no answer: no list of Kotlin's own, for a new one or a stored one.
        engine.without += "deadlineFormTrades"
        for (open in listOf({ c.openNew() }, { c.openEdit("D-1") })) {
            c.dismissAlert()
            open()
            runCurrent()
            assertNull(c.form.value)
            assertTrue(c.alert.value is DeadlineAlert.RulesUnavailable)
        }
        engine.without.clear()
        c.dismissAlert()
        choices = null
        c.openEdit("D-1")
        runCurrent()
        assertNull(c.form.value)
        assertTrue(c.alert.value is DeadlineAlert.RulesUnavailable)
    }

    // MARK: - Reschedule

    @Test fun aRescheduleShowsTheRulebooksPreviewAndReasons() = runTest {
        editing.holdMove = { day, reason, note -> if (day == "2027-01-08") DeadlineSave.Refused("Pick a different date to continue") else if (reason == "Other" && note.isBlank()) DeadlineSave.Refused("Add a note to say why.") else null }
        val c = controller()
        c.openReschedule("D-1")
        runCurrent()
        assertEquals(engine.missed.toString(), 0, engine.missed.size)
        val open = c.reschedule.value!!
        assertEquals(page.answer("DEADLINE_RESCHEDULE_REASONS").jsonArray.map { it.jsonPrimitive.content }, open.reasons)
        assertEquals("Fri 8 Jan" to "", open.currentText to open.movedNote)
        assertEquals("the week each day is in", "Mon 4 Jan" to "Mon 4 Jan", open.currentWeek to open.dayWeek)
        assertEquals(DeadlineSave.Refused("Pick a different date to continue"), open.hold)
        c.pickDay("2027-01-15")
        runCurrent()
        assertEquals("Moved 7 days from 8 Jan" to true, c.reschedule.value!!.let { it.movedNote to it.later })
        assertEquals("Mon 11 Jan", c.reschedule.value!!.dayWeek)
        c.pickDay("2027-01-04")
        runCurrent()
        assertEquals("Brought forward 4 days from 8 Jan" to false, c.reschedule.value!!.let { it.movedNote to it.later })
        c.pickReason("Other")
        runCurrent()
        assertTrue("the rulebook asks for a note with this one", c.reschedule.value!!.noteRequired)
        assertEquals(DeadlineSave.Refused("Add a note to say why."), c.reschedule.value!!.hold)
        c.changeNote("Road closed")
        runCurrent()
        assertNull(c.reschedule.value!!.hold)
        c.pickReason("Weather")
        runCurrent()
        assertFalse(c.reschedule.value!!.noteRequired)
        editing.answers += listOf(DeadlineSave.Refused("Changed meanwhile"), DeadlineSave.Saved("D-1"))
        c.confirmReschedule()
        runCurrent()
        assertEquals(DeadlineAlert.Words("Changed meanwhile"), c.alert.value)
        assertEquals("the page stays", "Road closed", c.reschedule.value!!.note)
        c.confirmReschedule()
        runCurrent()
        assertNull(c.reschedule.value)
        assertEquals(List(2) { "move D-1 2027-01-04 Weather Road closed" }, editing.asked)
        assertEquals(engine.missed.toString(), 0, engine.missed.size)
    }

    /** What waits on the deadline (`deadlineDependants`) comes with it, also after somebody else changed it. */
    @Test fun rescheduleNamesWhatWaitsOnTheDeadline() = runTest {
        val waiting = DeadlineDependants("1 deadline depends on this", listOf("· Steels — currently due 20 Dec"), "Review them.")
        shown = page.state.copy(rows = page.state.rows.map { if (it.item.text("id") == "D-1") it.copy(dependants = waiting) else it })
        val c = controller()
        c.openReschedule("D-1")
        runCurrent()
        assertEquals(waiting, c.reschedule.value!!.dependants)
        c.pickDay("2027-01-15")
        runCurrent()
        assertEquals(waiting to true, c.reschedule.value!!.let { it.dependants to it.later })
        c.closeReschedule()
        c.openReschedule("D-2")
        runCurrent()
        assertEquals(DeadlineDependants(), c.reschedule.value!!.dependants)
    }

    /** Reschedule the same way: refused with what was picked still shown, then opened on the day it has now. */
    @Test fun aRescheduleSomebodyElseOvertookIsOpenedAgainOnTheirCopy() = runTest {
        val c = controller()
        c.openReschedule("D-1")
        runCurrent()
        c.pickDay("2027-01-04")
        c.pickReason("Weather")
        runCurrent()
        val refused = DeadlineSave.Refused("Not saved, changed", newerD1())
        editing.answers += refused
        c.confirmReschedule()
        runCurrent()
        assertEquals(DeadlineAlert.Words("Not saved, changed"), c.alert.value)
        c.changeNote("Road closed")
        runCurrent()
        c.confirmReschedule()
        runCurrent()
        val ui = c.reschedule.value!!
        assertEquals(listOf("Fri 8 Jan", "2027-01-04", "Weather", "Road closed"), listOf(ui.currentText, ui.dayKey, ui.reason, ui.note))
        assertEquals("sent once", refused to 1, ui.overtaken to editing.asked.size)
        c.refreshReschedule()
        runCurrent()
        val now = c.reschedule.value!!
        assertEquals(listOf("First fix, block B", "Fri 15 Jan", "Mon 11 Jan", "2027-01-15", ""), listOf(now.title, now.currentText, now.currentWeek, now.dayKey, now.movedNote))
        assertEquals("nothing picked is carried over", listOf(null, "", null), listOf(now.reason, now.note, now.overtaken))
        assertEquals(newerD1(), now.opened)
        assertEquals(engine.missed.toString(), 0, engine.missed.size)
    }

    /** No due date stays none (1.164.0, owner 24 Dec): Reschedule says so and starts with no day picked; Edit leaves it to be chosen. */
    @Test fun aMissingDueDateIsNeverFilledIn() = runTest {
        val c = controller()
        c.openReschedule("D-2")
        runCurrent()
        val move = c.reschedule.value!!
        assertEquals(listOf("No due date", "", null, "", ""), listOf(move.currentText, move.currentWeek, move.dayKey, move.dayText, move.movedNote))
        c.pickDay("2027-01-04")
        runCurrent()
        assertEquals("the first day it has is no move", "Mon 4 Jan" to "", c.reschedule.value!!.let { it.dayText to it.movedNote })
        c.closeReschedule()
        c.openEdit("D-2")
        runCurrent()
        assertEquals(null to "", c.form.value!!.let { it.draft.dueDayKey to it.dueText })
        assertEquals(engine.missed.toString(), 0, engine.missed.size)
    }

    /** The same on Reschedule, where Confirm stops the day check: a refusal runs it again (known issue #631). */
    @Test fun aRefusedRescheduleKeepsTheWordsOfADayPickedJustBefore() = runTest {
        for (answer in listOf(DeadlineSave.Failed("unavailable"), DeadlineSave.Refused("Not saved, changed", newerD1()))) {
            editing.holdMove = { day, _, _ -> if (day == "2027-01-15") DeadlineSave.Refused("Too late") else null }
            val c = controller()
            c.openReschedule("D-1")
            runCurrent()
            c.pickDay("2027-01-15")
            editing.answers += answer
            c.confirmReschedule()
            runCurrent()
            val ui = c.reschedule.value!!
            assertEquals(listOf("2027-01-15", "Fri 15 Jan", "Mon 11 Jan", "Moved 7 days from 8 Jan"), listOf(ui.dayKey, ui.dayText, ui.dayWeek, ui.movedNote))
            assertEquals("what Confirm waits for is that day's too", DeadlineSave.Refused("Too late"), ui.hold)
            assertEquals(false to answer.takeIf { it is DeadlineSave.Refused }, ui.busy to ui.overtaken)
        }
        assertEquals(engine.missed.toString(), 0, engine.missed.size)
    }

    // MARK: - Progress, Mark complete, Reopen

    @Test fun eachPressSavesOnceAndSaysWhatWentWrong() = runTest {
        val c = controller()
        editing.answers += listOf(DeadlineSave.Saved("D-1"), DeadlineSave.Saved("D-1"), DeadlineSave.Failed("unavailable"))
        c.progress("D-1", 75)
        assertTrue(c.busy.value)
        c.progress("D-1", 75)
        runCurrent()
        c.complete("D-1")
        runCurrent()
        assertNull(c.alert.value)
        c.reopen("D-4")
        runCurrent()
        assertEquals(DeadlineAlert.NotSaved, c.alert.value)
        assertFalse(c.busy.value)
        assertEquals(listOf("progress D-1 75", "complete D-1", "reopen D-4"), editing.asked)
    }

    /** The buttons follow the connection: greyed out offline with the rulebook's words, back when it returns. */
    @Test fun theGateFollowsTheConnection() = runTest {
        val c = controller()
        assertNull(c.gate.value)
        runCurrent()
        assertEquals(DeadlineGate(null), c.gate.value)
        editing.connection.value = false
        runCurrent()
        assertEquals(DeadlineGate(DeadlineSave.OnlineOnly("Online only")), c.gate.value)
        editing.connection.value = true
        runCurrent()
        assertEquals(DeadlineGate(null), c.gate.value)
    }

    // MARK: - When Android closes the app (known issue #810)

    /** The controller of a new app, given what [before] held. */
    private fun TestScope.again(before: DeadlineEditController): DeadlineEditController {
        val kept = before.kept()
        return attaching().apply { kept?.let { bringBack(it) } }
    }

    /** An edit is saved on the copy it was opened on, with its file, so what somebody else saved since is noticed as before. */
    @Test fun anEditComesBackOnTheCopyItWasOpenedOn() = runTest {
        val c = attaching()
        assertNull("nothing is open", c.kept())
        c.openEdit("D-1")
        runCurrent()
        val opened = c.form.value!!.opened!!
        c.pickFile(picked("Riser plan.pdf").apply { file.writeText("pdf") })
        c.change(c.form.value!!.fields.copy(title = "First fix, level 2"))
        runCurrent()
        editing.hold = { if (it.title == "First fix, level 2") DeadlineSave.Refused("Too late") else null }
        val back = again(c)
        runCurrent()
        assertEquals("the words of Save are asked again", c.form.value!!.copy(hold = DeadlineSave.Refused("Too late")), back.form.value)
        uploads.outcomes += AttachmentOutcome.Stored(up("plan"))
        editing.answers += listOf(DeadlineSave.Refused("Not saved, changed", newerD1()), DeadlineSave.Saved("D-1"))
        back.saveForm()
        runCurrent()
        assertEquals("made on the copy it was opened on", opened, editing.opened.single())

        // Kept over theirs, and the app closed once more: the file is up and is not sent twice.
        val once = again(back)
        runCurrent()
        assertEquals(back.form.value, once.form.value)
        assertEquals(newerD1(), once.form.value!!.opened)
        once.saveForm()
        runCurrent()
        assertNull(once.form.value)
        assertEquals(1, uploads.sent.size)
        assertEquals(DeadlineFile("Riser plan.pdf", "https://files.test/plan"), editing.drafts.last().file)
        assertEquals(engine.missed.toString(), 0, engine.missed.size)
    }

    @Test fun aNewDeadlineComesBackWithItsIdAndWithoutAFileGoneFromThePhone() = runTest {
        val c = attaching()
        c.openNew()
        runCurrent()
        val plan = picked("plan.pdf").apply { file.writeText("pdf") }
        c.pickFile(plan)
        c.change(c.form.value!!.fields.copy(title = "First fix"))
        runCurrent()
        val kept = c.kept()!!
        plan.file.delete()
        val back = attaching().apply { bringBack(kept, "This file could not be read.") }
        runCurrent()
        assertEquals(c.form.value!!.copy(picked = null), back.form.value)
        assertEquals(DeadlineAlert.Words("This file could not be read."), back.alert.value)
        back.dismissAlert()
        assertEquals("NEW-1", back.form.value!!.id)
        // Turning the phone: the open form stays.
        back.change(back.form.value!!.fields.copy(title = "Second fix"))
        back.bringBack(kept)
        assertEquals("Second fix", back.form.value!!.fields.title)
        editing.answers += DeadlineSave.Saved("NEW-1")
        back.saveForm()
        assertNull("it could be saved twice", back.kept())
        runCurrent()
        attaching().run {
            bringBack("not a form")
            assertNull(form.value)
        }
    }

    /** A file a save without an answer named stays up after the app was closed too: the deadline may have it. */
    @Test fun aFileADeadlineMayHaveIsNeverTakenBackAfterwards() = runTest {
        val c = attaching()
        c.openNew()
        runCurrent()
        c.pickFile(picked("plan.pdf").apply { file.writeText("pdf") })
        runCurrent()
        uploads.outcomes += AttachmentOutcome.Stored(up("plan"))
        editing.answers += DeadlineSave.Unconfirmed()
        c.saveForm()
        runCurrent()
        val back = again(c)
        runCurrent()
        assertEquals("plan.pdf", back.form.value!!.fileName)
        back.closeForm()
        runCurrent()
        assertTrue(uploads.back.isEmpty())
    }

    @Test fun oneSomebodyElseDeletedComesBackSayingSo() = runTest {
        for (answer in listOf(DeadlineSave.Refused("Changed or deleted", deleted = true), DeadlineSave.Unconfirmed(deleted = true))) {
            val c = controller()
            c.openEdit("D-1")
            runCurrent()
            c.change(c.form.value!!.fields.copy(title = "First fix, level 2"))
            runCurrent()
            editing.answers += answer
            c.saveForm()
            runCurrent()
            val back = again(c)
            runCurrent()
            assertEquals(c.form.value, back.form.value)
            assertEquals(answer, back.form.value!!.overtaken)
        }
    }

    @Test fun aRescheduleComesBackWithTheDayReasonAndNotePicked() = runTest {
        val c = controller()
        c.openReschedule("D-1")
        runCurrent()
        c.pickDay("2027-01-04")
        c.pickReason("Other")
        c.changeNote("Road closed")
        runCurrent()
        val back = again(c)
        runCurrent()
        assertEquals("its words are asked again", c.reschedule.value, back.reschedule.value)
        editing.answers += DeadlineSave.Refused("Not saved, changed", newerD1())
        back.confirmReschedule()
        assertNull("it could be saved twice", back.kept())
        runCurrent()
        val overtaken = again(back)
        runCurrent()
        assertEquals("never saved until it is opened on theirs", back.reschedule.value, overtaken.reschedule.value)
        overtaken.closeReschedule()
        assertNull(overtaken.kept())
        assertEquals(engine.missed.toString(), 0, engine.missed.size)
    }

    /** Known issue #792: Try again asks whether changes can be made, and what Save would say, while they had no answer. */
    @Test fun tryAgainAsksForTheHeldButtonsAgain() = runTest {
        val retries = ReadRetries()
        editing.stop = DeadlineSave.RulesUnavailable
        editing.hold = { DeadlineSave.RulesUnavailable }
        val c = DeadlineEditController(
            engine, editing, CoroutineScope(backgroundScope.coroutineContext), session, current = { shown }, formChoices = { choices }, newId = { "NEW-1" }, nowMs = { page.nowMs + 123 },
            asked = retries.asked,
        )
        runCurrent()
        assertEquals(DeadlineGate(DeadlineSave.RulesUnavailable), c.gate.value)
        editing.stop = null
        retries.askAndWait()
        runCurrent()
        assertEquals(DeadlineGate(null), c.gate.value)
        c.openEdit("D-1")
        runCurrent()
        val before = c.form.value!!
        c.change(before.fields)
        runCurrent()
        assertEquals(DeadlineSave.RulesUnavailable, c.form.value!!.hold)
        editing.hold = { null }
        retries.askAndWait()
        runCurrent()
        assertNull(c.form.value!!.hold)
        assertEquals("what was typed stays", before.fields, c.form.value!!.fields)
    }
}
