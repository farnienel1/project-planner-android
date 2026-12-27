package us.projectplanner.android.ui.site

import us.projectplanner.android.ui.session.PageSends
import us.projectplanner.android.ui.session.SendTurn
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import us.projectplanner.android.ui.components.ServerWaitState
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.Job
import us.projectplanner.android.data.LateReason
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.ObjectStore
import us.projectplanner.android.data.PersonalAuditProgress
import us.projectplanner.android.data.PersonalSiteAuditEditor
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.StorageUploader
import us.projectplanner.android.data.UploadSource
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.SinkOp
import us.projectplanner.android.data.write.TransactionScope
import us.projectplanner.android.data.write.WriteSink
import us.projectplanner.android.data.write.afterwardsScope
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SiteAuditPhotoSpec
import us.projectplanner.android.ui.files.PickedFacts
import java.io.File
import us.projectplanner.android.R

/**
 * Create Personal Site Audit's controller (parity A53, wave 7 slice 1) against hand-canned rulebook answers: the form
 * opens on the organisation's today with the person's name and the rulebook's title, note and labels; the counters are
 * `siteAuditFieldCounter`'s; a photo the rulebook refuses, or whose location could not be removed, is not added; a
 * photo's "Taken" day is the rulebook's; Save shows "Uploading photo i of n" then closes once saved; a refusal is
 * shown in the rulebook's words; no rulebook answer is "Couldn't load the rules — try again". The real answers:
 * `PersonalSiteAuditRulesTest` (emulator).
 */
private const val UNREADABLE = "That file could not be read."

@OptIn(ExperimentalCoroutinesApi::class)
class PersonalAuditFormControllerTest {
    private class Engine(val answers: Map<String, (JsonArray) -> JsonElement>) : RulebookEngine {
        val asked = mutableListOf<Pair<String, JsonArray>>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
            asked += function to args
            return answers[function]?.let { RuleAnswer.Value(it(args)) } ?: RuleAnswer.NoAnswer("not canned: $function")
        }
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args, false) }
    }

    private class Sink : WriteSink {
        val sets = mutableListOf<Pair<String, Map<String, Any?>>>()
        override val serverTimestamp: Any = "SERVER_TIME"
        override val deleteField: Any = "DELETE"
        override fun timestamp(epochMs: Long): Any = "TIMESTAMP($epochMs)"
        override fun update(path: String, fields: Map<String, Any?>, onComplete: (Throwable?) -> Unit) = onComplete(null)
        override fun set(path: String, fields: Map<String, Any?>, merge: Boolean, onComplete: (Throwable?) -> Unit) { sets += path to fields; if (held?.add(onComplete) != true) onComplete(null) }
        /** Set: a write's answer waits here until the test gives it. */
        var held: MutableList<(Throwable?) -> Unit>? = null
        override fun runTransaction(body: (TransactionScope) -> Unit, onComplete: (Throwable?) -> Unit) = onComplete(null)
        override fun commitBatch(ops: List<SinkOp>, onComplete: (Throwable?) -> Unit) = onComplete(null)
        override fun errorCode(error: Throwable): String? = null
    }

    private class Store : ObjectStore {
        val puts = mutableListOf<String>()
        /** Set: an upload waits for it. */
        var gate: CompletableDeferred<Unit>? = null
        override suspend fun put(path: String, file: File, contentType: String) { gate?.await(); puts += path }
        override suspend fun delete(path: String) = Unit
    }

    private fun obj(vararg pairs: Pair<String, JsonElement>) = JsonObject(mapOf(*pairs))
    private fun s(v: String) = JsonPrimitive(v)

    private var session = Session("u1", "pat@example.test", "org1", "Acme", "Europe/London", "operative", obj("id" to s("u1"), "firstName" to s("Pat"), "surname" to s("Paye"), "email" to s("pat@example.test")), obj())
    private var allowed = true
    private var uploadRules = true
    private var saveRefusal: String? = null

    private fun answers(extra: Map<String, (JsonArray) -> JsonElement> = emptyMap()): Map<String, (JsonArray) -> JsonElement> = mapOf<String, (JsonArray) -> JsonElement>(
        "syncWriteAllowed" to { _ -> JsonPrimitive(true) },
        "writeMetadataFields" to { a -> obj("updatedBy" to a[0], "updatedFrom" to a[1]) },
        "editOfMissingDocumentIsRefused" to { _ -> JsonPrimitive(false) },
        "offlineAvailability" to { _ -> s("onlineOnly") },
        "OFFLINE_ONLINE_ONLY_MESSAGE" to { _ -> s("Connect to the internet to change this") },
        "PERSONAL_SITE_AUDIT_CREATE_LABEL" to { _ -> s("Create Personal Site Audit") },
        "PERSONAL_SITE_AUDIT_PRIVATE_NOTE" to { _ -> s("Only you can see your personal site audits.") },
        "PERSONAL_SITE_AUDITS_COLLECTION" to { _ -> s("personalSiteAudits") },
        "SITE_AUDIT_FIELD_LABELS" to { _ -> obj("jobNumber" to s("Job number"), "jobName" to s("Job name"), "customTitle" to s("Title (optional)"), "title" to s("Title"), "location" to s("Location"), "comments" to s("Comments")) },
        "SITE_AUDIT_TYPES" to { _ -> JsonArray(listOf("Pre-Start", "General", "Variations", "Snags").map(::s)) },
        "siteAuditTypeChip" to { a -> s(a[0].jsonPrimitive.content.ifEmpty { "General" }) },
        "siteAuditFieldCounter" to { a -> val n = a[1].jsonPrimitive.content.length; obj("label" to s("$n / 10"), "over" to JsonPrimitive(n > 10), "blocksSave" to JsonPrimitive(n > 10)) },
        "dayKeyInOrganizationZone" to { _ -> s("2026-12-11") },
        "taskDateText" to { a -> s("text " + a[0].jsonPrimitive.content) },
        // timesheetNotices.ts `personSignatureName`: first name and surname, else the email.
        "personSignatureName" to { a ->
            fun field(name: String) = (a[0].jsonObject[name] as? JsonPrimitive)?.content.orEmpty()
            s("${field("firstName")} ${field("surname")}".trim().ifEmpty { field("email") })
        },
        "UPLOAD_DIMENSION_HEAD_BYTES" to { _ -> JsonPrimitive(4) },
        "imageDimensionsFromHeader" to { _ -> JsonNull },
        "photoPrepareRefusal" to { _ -> JsonNull },
        "UPLOAD_HEAD_BYTES" to { _ -> JsonPrimitive(4) },
        "detectUploadContentType" to { _ -> s("image/jpeg") },
        "uploadAllowed" to { _ ->
            if (allowed) obj("allowed" to JsonPrimitive(true), "contentType" to s("image/jpeg"))
            else obj("allowed" to JsonPrimitive(false), "reason" to s("too_large"), "message" to s("This file is too large."))
        },
        "uploadFileExtension" to { _ -> s("jpg") },
        "siteAuditPhotoObjectPath" to { a -> s("organizations/org1/personalSiteAudits/u1/a1/u1_${a[0].jsonObject["createdAtMs"]!!.jsonPrimitive.long + a[0].jsonObject["index"]!!.jsonPrimitive.long}.jpg") },
        "personalSiteAuditValidationError" to { _ -> saveRefusal?.let(::s) ?: JsonNull },
        "siteAuditFieldLimitError" to { _ -> JsonNull },
        "SITE_AUDIT_PHOTO_SPEC" to { _ -> obj("maxLongEdge" to JsonPrimitive(1920), "quality" to JsonPrimitive(0.85)) },
        "siteAuditPhotoStampText" to { a -> s("stamp ${a[0].jsonPrimitive.content} ${a[1].jsonPrimitive.content}") },
        "personalSiteAuditWriteFields" to { a -> obj("ownerUserId" to s("u1"), "items" to a[0].jsonObject["draft"]!!.jsonObject["items"]!!) },
    ) + extra

    private class Rig(val form: PersonalAuditFormController, val engine: Engine, val sink: Sink, val store: Store, val scheduler: TestCoroutineScheduler)

    /** The editors' `afterwards` scopes this test made, cancelled when it ends (see [cancelScopes]). */
    private val scopes = java.util.concurrent.ConcurrentLinkedQueue<CoroutineScope>()

    /** The editor's default scope, kept so its late clean-ups stop with the test instead of running on into the next. */
    private fun afterwards() = afterwardsScope().also { scopes += it }

    @After fun cancelScopes() {
        scopes.forEach { it.cancel() }
    }

    /** What the app was given to say. */
    private val said = mutableListOf<LateReason>()

    /** What each photo was drawn again as. */
    private val redrawn = mutableListOf<Pair<SiteAuditPhotoSpec, String>>()

    private fun TestScope.rig(
        extra: Map<String, (JsonArray) -> JsonElement> = emptyMap(),
        drawable: Boolean = true,
        online: Boolean = true,
        redrawHold: CompletableDeferred<Unit>? = null,
        keeps: Boolean = true,
        model: CoroutineScope = this,
        afterwards: CoroutineScope = afterwards(),
        sends: CoroutineScope = model,
        turn: SendTurn = SendTurn(sends),
        keeping: CompletableDeferred<Unit>? = null,
    ): Rig {
        val engine = Engine(answers(extra).let { if (uploadRules) it else it - "uploadAllowed" })
        val sink = Sink()
        val store = Store()
        val editor = PersonalSiteAuditEditor(
            engine, FirestoreWriter(engine, sink, PendingWrites()), StorageUploader(engine, store, io = Dispatchers.Unconfined),
            OfflineGate(engine), MutableStateFlow(online), nowMs = { 5_000L }, newId = { "a1" }, afterwards = afterwards,
            keep = { _, _, _ -> keeping?.await(); keeps },
        )
        var ids = 0
        val form = PersonalAuditFormController(engine, editor, session, model, redraw = { _, spec, stamp -> redrawHold?.await(); redrawn += spec to stamp; drawable }, unreadable = UNREADABLE, nowMs = { 1_000L }, newId = { "p${++ids}" }, sends = turn) { said += it }
        return Rig(form, engine, sink, store, testScheduler)
    }

    private fun photoFile(): UploadSource {
        val file = File.createTempFile("audit", ".jpg").apply { deleteOnExit(); writeBytes(byteArrayOf(-1, -40, -1, -32)) }
        return UploadSource(file, "camera.jpg", null, photo = true)
    }

    /** A photo already in the form's own folder. */
    private fun PersonalAuditFormController.addPhoto(source: UploadSource) = addPhoto { source }

    @Test
    fun theFormOpensOnTheOrganisationsTodayWithTheRulebooksWords() = runTest {
        val r = rig()
        r.form.open()
        advanceUntilIdle()
        val ui = r.form.ui.value!!
        assertEquals("Create Personal Site Audit", ui.words!!.title)
        assertEquals("Only you can see your personal site audits.", ui.words!!.note)
        assertEquals("Job name", ui.words!!.label("jobName"))
        assertEquals(listOf("Pre-Start", "General", "Variations", "Snags"), ui.words!!.types)
        assertEquals("General", ui.draft.type)
        assertEquals("2026-12-11", ui.draft.date)
        assertEquals("text 2026-12-11", ui.dateText)
        assertEquals("Pat Paye", ui.draft.authorName)
        assertEquals("0 / 10", ui.counters["jobName"]!!.label)
        // Today is asked of the rulebook with the phone clock's UTC moment and the organisation's zone.
        val today = r.engine.asked.first { it.first == "dayKeyInOrganizationZone" }.second
        assertEquals("1970-01-01T00:00:01Z", today[0].jsonPrimitive.content)
        assertEquals("Europe/London", today[1].jsonPrimitive.content)
        assertTrue(ui.canSave)
    }

    /** 1.190.0, point 64: without a signal Save keeps it on the phone; the form says so, locked, until it is closed. */
    @Test
    fun withoutASignalSaveKeepsItAndSaysSo() = runTest {
        for (keeps in listOf(true, false)) {
            val r = rig(extra = mapOf("offlineAvailability" to { _ -> s("allowedOffline") }), online = false, keeps = keeps)
            r.form.open()
            advanceUntilIdle()
            assertTrue(r.form.ui.value!!.canSave)
            r.form.save()
            advanceUntilIdle()
            val ui = r.form.ui.value!!
            assertEquals(keeps, ui.kept)
            assertEquals("changed and saved again only when it was not kept", !keeps, ui.canEdit && ui.canSave)
            assertEquals(if (keeps) null else PersonalAuditNotice.NotKept, ui.notice)
            assertNull(ui.savedId)
            assertTrue(r.sink.sets.isEmpty() && r.store.puts.isEmpty())
        }
    }

    /** P79 (a): the author of a person with no name is their email (`personSignatureName`; iOS `fullName`, else email). */
    @Test
    fun aPersonWithNoNameSignsWithTheirEmail() = runTest {
        session = session.copy(user = obj("id" to s("u1"), "firstName" to s(""), "surname" to s(""), "email" to s("pat@example.test")))
        val r = rig()
        r.form.open()
        advanceUntilIdle()
        assertEquals("pat@example.test", r.form.ui.value!!.draft.authorName)
    }

    @Test
    fun withoutTheAuthorsNameTheFormSaysTheRulesDidNotLoad() = runTest {
        val r = rig(extra = mapOf("personSignatureName" to { _ -> JsonNull }))
        r.form.open()
        advanceUntilIdle()
        assertNull(r.form.ui.value!!.words)
        assertTrue(r.form.ui.value!!.notice is PersonalAuditNotice.RulesUnavailable)
    }

    @Test
    fun typingUpdatesTheRulebooksCounter() = runTest {
        val r = rig()
        r.form.open()
        advanceUntilIdle()
        r.form.edit { it.copy(jobName = "A very long job name") }
        advanceUntilIdle()
        val counter = r.form.ui.value!!.counters["jobName"]!!
        assertEquals("20 / 10", counter.label)
        assertTrue(counter.over)
    }

    @Test
    fun aPhotoIsAddedTakenNowWithTheOrganisationsDay() = runTest {
        val r = rig()
        r.form.open()
        advanceUntilIdle()
        r.form.addPhoto(photoFile())
        advanceUntilIdle()
        val ui = r.form.ui.value!!
        val photo = ui.draft.photos.single()
        assertEquals("p1", photo.id)
        assertEquals(1_000L, photo.takenAtMs)
        assertEquals("the moment, not the day alone (known issue #78)", "stamp 1000 Europe/London", ui.taken["p1"])
        assertEquals("0 / 10", ui.counters[PersonalAuditFormUi.counterKey("title", "p1")]!!.label)
        assertNull(ui.photoError)
    }

    @Test
    fun aPhotoTheRulebookRefusesIsNotAdded() = runTest {
        allowed = false
        val r = rig()
        r.form.open()
        advanceUntilIdle()
        r.form.addPhoto(photoFile())
        advanceUntilIdle()
        assertTrue(r.form.ui.value!!.draft.photos.isEmpty())
        assertEquals("This file is too large.", r.form.ui.value!!.photoError)
    }

    /** 1.187.0: as a job audit's, a JPEG of `SITE_AUDIT_PHOTO_SPEC` with the date of its own moment in the organisation's zone. */
    @Test
    fun aPhotoIsDrawnAgainWithItsDateAndGoesUpAsAJpeg() = runTest {
        val r = rig()
        r.form.open()
        advanceUntilIdle()
        r.form.addPhoto(photoFile().copy(fileName = "Front door.HEIC", declaredType = "image/heic"))
        advanceUntilIdle()
        assertEquals(listOf(SiteAuditPhotoSpec(1920, 0.85) to "stamp 1000 Europe/London"), redrawn)
        val sent = r.form.ui.value!!.draft.photos.single().source
        assertEquals("Front door.jpg" to "image/jpeg", sent.fileName to sent.declaredType)
    }

    @Test
    fun withoutTheSizeOrTheDateAPhotoIsNotAddedUndated() = runTest {
        for (missing in listOf("SITE_AUDIT_PHOTO_SPEC", "siteAuditPhotoStampText")) {
            val r = rig(extra = mapOf(missing to { _ -> JsonNull }))
            r.form.open()
            advanceUntilIdle()
            r.form.addPhoto(photoFile())
            advanceUntilIdle()
            assertTrue(missing, r.form.ui.value!!.draft.photos.isEmpty())
            assertTrue(missing, r.form.ui.value!!.notice is PersonalAuditNotice.RulesUnavailable)
            assertTrue(missing, redrawn.isEmpty())
        }
    }

    @Test
    fun aPhotoThePhoneCannotDrawIsNotAdded() = runTest {
        val r = rig(drawable = false)
        r.form.open()
        advanceUntilIdle()
        r.form.addPhoto(photoFile())
        advanceUntilIdle()
        assertTrue(r.form.ui.value!!.draft.photos.isEmpty())
        assertEquals(UNREADABLE, r.form.ui.value!!.photoError)
    }

    @Test
    fun saveUploadsThenWritesAndCloses() = runTest {
        val r = rig()
        r.form.open()
        advanceUntilIdle()
        r.form.edit { it.copy(jobName = "Shop", type = "Snags") }
        r.form.addPhoto(photoFile())
        advanceUntilIdle()
        r.form.editPhoto("p1") { it.copy(title = "Door") }
        advanceUntilIdle()
        r.form.save()
        advanceUntilIdle()
        val ui = r.form.ui.value!!
        assertEquals("a1", ui.savedId)
        assertNull(ui.progress)
        assertEquals(listOf("organizations/org1/personalSiteAudits/u1/a1/u1_5000.jpg"), r.store.puts)
        val (path, fields) = r.sink.sets.single()
        assertEquals("organizations/org1/personalSiteAudits/a1", path)
        assertEquals("SERVER_TIME", fields["createdAt"])
        // The draft handed to the builder: the typed fields, the chosen type and the photo.
        val draft = r.engine.asked.last { it.first == "personalSiteAuditWriteFields" }.second[0].jsonObject["draft"]!!.jsonObject
        assertEquals("Shop", draft["jobName"]!!.jsonPrimitive.content)
        assertEquals("Snags", draft["type"]!!.jsonPrimitive.content)
        assertEquals("2026-12-11", draft["date"]!!.jsonPrimitive.content)
        val item = draft["items"]!!.jsonArray.single().jsonObject
        assertEquals("Door", item["title"]!!.jsonPrimitive.content)
        assertEquals(1_000L, item["takenAtMs"]!!.jsonPrimitive.long)
        assertFalse(ui.canSave)
    }

    @Test
    fun aRefusalIsShownInTheRulebooksWordsAndTheFormStaysOpen() = runTest {
        saveRefusal = "Enter a job name."
        val r = rig()
        r.form.open()
        advanceUntilIdle()
        r.form.addPhoto(photoFile())
        advanceUntilIdle()
        r.form.save()
        advanceUntilIdle()
        val ui = r.form.ui.value!!
        assertEquals(PersonalAuditNotice.Text("Enter a job name."), ui.notice)
        assertNull(ui.savedId)
        assertEquals(1, ui.draft.photos.size)
        assertTrue(r.store.puts.isEmpty())
        assertTrue(ui.canSave)
    }

    @Test
    fun offlineSaveIsGreyedWithTheRulebooksWords() = runTest {
        val r = rig(online = false)
        r.form.open()
        advanceUntilIdle()
        val ui = r.form.ui.value!!
        assertEquals("Connect to the internet to change this", ui.offlineMessage)
        assertFalse(ui.canSave)
    }

    @Test
    fun noRulebookAnswerShowsCouldntLoadTheRules() = runTest {
        val store = Store()
        val engineless = Engine(answers() - "SITE_AUDIT_FIELD_LABELS")
        val editor = PersonalSiteAuditEditor(engineless, FirestoreWriter(engineless, Sink(), PendingWrites()), StorageUploader(engineless, store), OfflineGate(engineless), MutableStateFlow(true), afterwards = afterwards())
        val form = PersonalAuditFormController(engineless, editor, session, this, redraw = { _, _, _ -> true }, unreadable = UNREADABLE, sends = SendTurn(this))
        form.open()
        advanceUntilIdle()
        val ui = form.ui.value!!
        assertNull(ui.words)
        assertTrue(ui.notice is PersonalAuditNotice.RulesUnavailable)
        assertFalse(ui.canSave)
        assertTrue(store.puts.isEmpty())
    }

    @Test
    fun progressIsUploadingThenSaving() = runTest {
        val r = rig()
        r.form.open()
        advanceUntilIdle()
        r.form.addPhoto(photoFile())
        advanceUntilIdle()
        val seen = mutableListOf<PersonalAuditProgress?>()
        val job = backgroundScope.launch(Dispatchers.Unconfined) { r.form.ui.collect { seen += it?.progress } }
        r.form.save()
        advanceUntilIdle()
        job.cancel()
        assertTrue("saw $seen", PersonalAuditProgress.Uploading(1, 1) in seen)
    }

    /** Picked copies are deleted off the main thread: wait (briefly, for real) until [file] is gone. */
    private suspend fun gone(file: File): Boolean = withContext(Dispatchers.IO) {
        repeat(100) { if (!file.exists()) return@withContext true; Thread.sleep(20) }
        !file.exists()
    }

    /** A ViewModel's `onCleared` closes in place: its scope is already cancelled, so nothing may be launched. */
    @Test
    fun closingInPlaceDeletesThePicksAtOnce() = runTest {
        val r = rig()
        r.form.open()
        advanceUntilIdle()
        val picked = photoFile()
        r.form.addPhoto(picked)
        advanceUntilIdle()
        assertEquals(1, r.form.ui.value!!.draft.photos.size)
        r.form.close(synchronously = true)
        assertFalse(picked.file.exists())
        assertNull(r.form.ui.value)
    }

    /** A photo waiting on Try again (no rulebook answer for it) is not left behind when the form closes. */
    @Test
    fun aPhotoWaitingOnTryAgainIsDeletedWhenTheFormCloses() = runTest {
        uploadRules = false
        val r = rig()
        r.form.open()
        advanceUntilIdle()
        val picked = photoFile()
        r.form.addPhoto(picked)
        advanceUntilIdle()
        assertTrue(r.form.ui.value!!.notice is PersonalAuditNotice.RulesUnavailable)
        assertTrue(picked.file.exists())
        r.form.close(synchronously = true)
        assertFalse(picked.file.exists())
    }

    /** A photo still being checked when the form closed and opened again belongs to neither: not added, and deleted. */
    @Test
    fun aPhotoCheckedAcrossACloseIsNotAddedToTheNextForm() = runTest {
        val hold = CompletableDeferred<Unit>()
        val r = rig(redrawHold = hold)
        r.form.open()
        advanceUntilIdle()
        val picked = photoFile()
        r.form.addPhoto(picked)
        advanceUntilIdle()
        r.form.close()
        r.form.open()
        advanceUntilIdle()
        hold.complete(Unit)
        advanceUntilIdle()
        assertTrue(r.form.ui.value!!.draft.photos.isEmpty())
        assertTrue(gone(picked.file))
    }

    /**
     * The camera's photo is moved by the form, not by the page, which Android makes again when the phone is turned: it was
     * lost then, and a quick Save left it out.
     */
    @Test
    fun saveWaitsWhileTheCamerasPhotoIsMoved() = runTest {
        val r = rig()
        r.form.open()
        advanceUntilIdle()
        val moved = CompletableDeferred<File?>()
        r.form.cameraPhoto(UNREADABLE) { moved.await() }
        advanceUntilIdle()
        assertEquals(1, r.form.ui.value!!.photosComing)
        assertFalse("Save would leave the photo out", r.form.ui.value!!.canSave)
        moved.complete(photoFile().file)
        advanceUntilIdle()
        assertEquals(1, r.form.ui.value!!.draft.photos.size)
        assertNull(r.form.ui.value!!.photoError)
        assertTrue(r.form.ui.value!!.canSave)

        // The camera gave nothing: the form says so, and Save waits no longer.
        r.form.cameraPhoto(UNREADABLE) { null }
        advanceUntilIdle()
        assertEquals(1, r.form.ui.value!!.draft.photos.size)
        assertEquals(UNREADABLE, r.form.ui.value!!.photoError)
        assertTrue(r.form.ui.value!!.canSave)
    }

    /** A photo picked from the library that is slow to come (a cloud drive): Save pressed meanwhile saved the audit without it. */
    @Test
    fun saveWaitsWhileALibraryPhotoIsCopied() = runTest {
        val r = rig()
        r.form.open()
        advanceUntilIdle()
        val copied = CompletableDeferred<File?>()
        r.form.libraryPhoto(UNREADABLE, { PickedFacts("Hall.jpg", 4, "image/jpeg") }) { copied.await() }
        advanceUntilIdle()
        assertEquals(1, r.form.ui.value!!.photosComing)
        assertFalse(r.form.ui.value!!.canSave)
        r.form.save()
        advanceUntilIdle()
        assertTrue("no audit without its photo", r.sink.sets.isEmpty())
        copied.complete(photoFile().file)
        advanceUntilIdle()
        assertEquals(listOf("Hall.jpg"), r.form.ui.value!!.draft.photos.map { it.source.fileName })
        assertTrue(r.form.ui.value!!.canSave)
    }

    /** "Stop waiting" (known issue #1131): the form goes on without the photo, which is not added when it comes after all. */
    @Test
    fun aPhotoOnItsWayCanBeLetGo() = runTest {
        val r = rig()
        r.form.open()
        advanceUntilIdle()
        val copied = CompletableDeferred<File?>()
        r.form.libraryPhoto(UNREADABLE, { PickedFacts("Hall.jpg", 4, "image/jpeg") }) { copied.await() }
        advanceUntilIdle()
        assertFalse(r.form.ui.value!!.canSave)
        r.form.stopWaiting()
        assertEquals(0, r.form.ui.value!!.photosComing)
        assertTrue(r.form.ui.value!!.canSave)
        // One picked after it is waited for by itself.
        r.form.libraryPhoto(UNREADABLE, { PickedFacts("Roof.jpg", 4, "image/jpeg") }) { photoFile().file }
        copied.complete(photoFile().file)
        advanceUntilIdle()
        assertEquals(listOf("Roof.jpg"), r.form.ui.value!!.draft.photos.map { it.source.fileName })
        assertEquals(0, r.form.ui.value!!.photosComing)
        assertEquals(null, r.form.ui.value!!.photoError)
    }

    /** One that cannot be read or copied, and one over the cap (never copied), say so and hold Save up no longer. */
    @Test
    fun aLibraryPhotoThatCannotBeAddedSaysWhy() = runTest {
        val r = rig()
        r.form.open()
        advanceUntilIdle()
        r.form.libraryPhoto(UNREADABLE, { null }) { error("not copied") }
        advanceUntilIdle()
        assertEquals(UNREADABLE, r.form.ui.value!!.photoError)
        assertTrue(r.form.ui.value!!.canSave)
        r.form.photoRefused("")
        r.form.libraryPhoto(UNREADABLE, { PickedFacts("Hall.jpg", null, null) }) { null }
        advanceUntilIdle()
        assertEquals(UNREADABLE, r.form.ui.value!!.photoError)
        allowed = false
        r.form.libraryPhoto(UNREADABLE, { PickedFacts("Hall.jpg", 50_000_000, "image/jpeg") }) { error("not copied") }
        advanceUntilIdle()
        assertEquals("This file is too large.", r.form.ui.value!!.photoError)
        assertTrue(r.form.ui.value!!.canSave)
        assertTrue(r.form.ui.value!!.draft.photos.isEmpty())
    }

    /** Too large, but the form it was picked for is closed: the next form is not told about it. */
    @Test
    fun aLibraryPhotoRefusedAfterTheFormClosedIsNotSaidOnTheNext() = runTest {
        val r = rig()
        r.form.open()
        advanceUntilIdle()
        allowed = false
        val facts = CompletableDeferred<PickedFacts?>()
        r.form.libraryPhoto(UNREADABLE, { facts.await() }) { error("not copied") }
        advanceUntilIdle()
        r.form.close()
        r.form.open()
        advanceUntilIdle()
        facts.complete(PickedFacts("Hall.jpg", 50_000_000, "image/jpeg"))
        advanceUntilIdle()
        assertNull(r.form.ui.value!!.photoError)
        assertTrue(r.form.ui.value!!.canSave)
    }

    /** Closed while photos were on their way, and opened again: the new form does not wait for them, get them or hear of them. */
    @Test
    fun aPhotoStillOnItsWayWhenTheFormClosesIsNotTheNextForms() = runTest {
        val r = rig()
        r.form.open()
        advanceUntilIdle()
        val moved = CompletableDeferred<File?>()
        val none = CompletableDeferred<File?>()
        r.form.cameraPhoto(UNREADABLE) { moved.await() }
        r.form.cameraPhoto(UNREADABLE) { none.await() }
        advanceUntilIdle()
        r.form.close()
        r.form.open()
        advanceUntilIdle()
        assertTrue(r.form.ui.value!!.canSave)
        val file = photoFile().file
        moved.complete(file)
        none.complete(null)
        advanceUntilIdle()
        val ui = r.form.ui.value!!
        assertTrue(ui.draft.photos.isEmpty())
        assertNull(ui.photoError)
        assertEquals(0, ui.photosComing)
        assertTrue(ui.canSave)
        assertTrue(gone(file))
    }

    /** Android closed the app behind the camera: its photo can be here before the form is open again. */
    @Test
    fun aPhotoThatComesBeforeTheFormIsOpenIsAdded() = runTest {
        val r = rig()
        r.form.cameraPhoto(UNREADABLE) { photoFile().file }
        advanceUntilIdle()
        r.form.open()
        advanceUntilIdle()
        assertEquals(1, r.form.ui.value!!.draft.photos.size)
        assertEquals(0, r.form.ui.value!!.photosComing)
        assertTrue(r.form.ui.value!!.canSave)
    }

    /** Android closed the app behind the camera or the photo library: the page gives the form back what it held. */
    @Test
    fun theFormComesBackAsItWasLeftWhenAndroidClosedTheApp() = runTest {
        val first = rig()
        assertNull("closed: nothing to keep", first.form.filled())
        first.form.open()
        advanceUntilIdle()
        first.form.edit { it.copy(jobName = "High St", customTitle = "Riser", date = "2026-12-10", type = "Snags") }
        first.form.addPhoto(photoFile())
        advanceUntilIdle()
        first.form.editPhoto("p1") { it.copy(title = "Door", comments = "Sticks") }
        advanceUntilIdle()
        val filled = first.form.filled()

        val again = rig()
        again.form.open(filled)
        // The camera's photo can be here before the rulebook's words are.
        again.form.addPhoto(photoFile())
        advanceUntilIdle()
        val ui = again.form.ui.value!!
        assertEquals(listOf("High St", "Riser", "2026-12-10", "Snags", "Pat Paye"), with(ui.draft) { listOf(jobName, customTitle, date, type, authorName) })
        assertEquals(listOf("Door" to "Sticks", "" to ""), ui.draft.photos.map { it.title to it.comments })
        assertEquals(first.form.ui.value!!.draft.photos.single(), ui.draft.photos.first())
        assertTrue(ui.canSave)

        // Still open (the phone was only turned): what was typed since stays.
        again.form.edit { it.copy(jobName = "Low St") }
        again.form.open(filled)
        advanceUntilIdle()
        assertEquals("Low St", again.form.ui.value!!.draft.jobName)

        // A photo gone from the phone is left out; the rest of the form comes back.
        first.form.ui.value!!.draft.photos.single().source.file.delete()
        val third = rig()
        third.form.open(filled)
        advanceUntilIdle()
        assertEquals("High St", third.form.ui.value!!.draft.jobName)
        assertTrue(third.form.ui.value!!.draft.photos.isEmpty())
        assertEquals("and the form says so", 1, third.form.ui.value!!.photosGone)

        // Closed again: it still says so, until a photo is added again.
        val fourth = rig()
        fourth.form.open(third.form.filled())
        advanceUntilIdle()
        assertEquals(1, fourth.form.ui.value!!.photosGone)
        // The photo whose camera Android closed the app behind arrives: it is not the one that is gone.
        fourth.form.addPhoto(photoFile())
        advanceUntilIdle()
        assertEquals(1, fourth.form.ui.value!!.draft.photos.size)
        assertEquals("the photo that is gone is still missing", 1, fourth.form.ui.value!!.photosGone)
        fourth.form.pickerOpened()
        val behindThePicker = fourth.form.filled()
        fourth.form.addPhoto(photoFile())
        advanceUntilIdle()
        assertEquals(0, fourth.form.ui.value!!.photosGone)

        // Android closed the app behind that picker too, as a phone short of memory does each time: what it brings still counts.
        val fifth = rig()
        fifth.form.open(behindThePicker)
        advanceUntilIdle()
        assertEquals(1, fifth.form.ui.value!!.photosGone)
        fifth.form.addPhoto(photoFile())
        advanceUntilIdle()
        assertEquals(0, fifth.form.ui.value!!.photosGone)
        // The next picker opens with nothing missing. A photo that goes behind it is not replaced by what it brings.
        fifth.form.pickerOpened()
        val behindTheNext = fifth.form.filled()
        fifth.form.ui.value!!.draft.photos.last().source.file.delete()
        val sixth = rig()
        sixth.form.open(behindTheNext)
        advanceUntilIdle()
        sixth.form.addPhoto(photoFile())
        advanceUntilIdle()
        assertEquals(1, sixth.form.ui.value!!.photosGone)
    }

    /** Known issue #1341: the audit waits for the server; its form is closed, or goes with the person's access; it is refused after that. */
    @Test
    fun anAuditRefusedOnceItsFormHasGoneIsSaidOverTheApp() = runTest {
        val title: Map<String, (JsonArray) -> JsonElement> = mapOf("personalSiteAuditTitle" to { a -> s("Site audit · " + a[0].jsonObject["jobName"]!!.jsonPrimitive.content) })
        for (modelGone in listOf(false, true)) for (refused in listOf(true, false)) {
            said.clear()
            val model = CoroutineScope(coroutineContext + Job())
            val r = rig(title, model = model, afterwards = backgroundScope)
            r.sink.held = mutableListOf()
            r.form.open()
            runCurrent()
            r.form.edit { it.copy(jobName = "Mill Lane") }
            runCurrent()
            r.form.save()
            advanceTimeBy(20_000)
            assertEquals(ServerWaitState.WAITING, r.form.ui.value!!.serverWait)
            if (modelGone) model.cancel()
            r.form.close()
            r.sink.held!!.single()(if (refused) IllegalStateException("Missing or insufficient permissions.") else null)
            runCurrent()
            val expected = if (refused) listOf<LateReason>(LateReason.Words("This audit could not be saved. Try again.", "Site audit · Mill Lane")) else emptyList()
            // One saved is said only when its page has gone; closed by the person, it is in their list.
            val saved = listOf<LateReason>(LateReason.Warning(R.string.site_audit_saved, "Site audit · Mill Lane")).takeIf { modelGone && !refused }
            assertEquals("model gone $modelGone, refused $refused", saved ?: expected, said)
        }
    }

    /**
     * Known issue #1695: the person's access changes while the audit's photo goes up. The save goes on to its end, a refusal is said once
     * over the app with the audit's name, and the photo's copy is there until the upload is done with it, then gone.
     */
    @Test
    fun anAuditBeingSavedGoesOnWhenItsPageGoes() = runTest {
        val title: Map<String, (JsonArray) -> JsonElement> = mapOf("personalSiteAuditTitle" to { a -> s("Site audit · " + a[0].jsonObject["jobName"]!!.jsonPrimitive.content) })
        for (waited in listOf(false, true)) for (refused in listOf(true, false)) {
            val case = "waited $waited, refused $refused"
            said.clear()
            val model = CoroutineScope(coroutineContext + Job())
            val r = rig(title, model = model, afterwards = backgroundScope, sends = PageSends(MutableStateFlow("u1"), "u1", UnconfinedTestDispatcher(testScheduler)))
            val picked = r.fillAndSave()
            model.cancel()
            r.form.pageGone()
            runCurrent()
            assertTrue("$case: the upload still needs it", picked.exists())
            r.store.gate!!.complete(Unit)
            runCurrent()
            if (waited) advanceTimeBy(20_000)
            r.sink.held!!.single()(if (refused) IllegalStateException("Missing or insufficient permissions.") else null)
            runCurrent()
            assertEquals(case, listOf(if (refused) LateReason.Words("This audit could not be saved. Try again.", "Site audit · Mill Lane") else LateReason.Warning(R.string.site_audit_saved, "Site audit · Mill Lane")), said.toList())
            assertFalse("$case: its copy goes with it", picked.exists())
            assertEquals("$case: written once", 1, r.sink.sets.size)
        }
    }

    /**
     * The page opened again by itself while the first audit's photo still goes up: its form waits, so the same audit is not made twice.
     * Saved, it closes; not saved, it is there to fill in. Failed before: the new form was open and empty.
     */
    @Test
    fun theFormOpenedAgainWaitsForTheAuditStillGoingUp() = runTest {
        for (refused in listOf(false, true)) {
            val turn = SendTurn(PageSends(MutableStateFlow("u1"), "u1", UnconfinedTestDispatcher(testScheduler)))
            val before = CoroutineScope(coroutineContext + Job())
            val first = rig(model = before, afterwards = backgroundScope, turn = turn)
            first.fillAndSave()
            before.cancel()
            first.form.pageGone()
            val now = CoroutineScope(coroutineContext + Job())
            val again = rig(model = now, afterwards = backgroundScope, turn = turn)
            again.fillAndSave(goesUp = false)
            assertTrue(again.form.ui.value!!.waitsForEarlier)
            assertEquals("nothing typed is lost: nothing can be typed", "", again.form.ui.value!!.draft.jobName)
            first.store.gate!!.complete(Unit)
            runCurrent()
            assertTrue("until the server has answered", again.form.ui.value!!.waitsForEarlier)
            first.sink.held!!.single()(if (refused) IllegalStateException("No") else null)
            runCurrent()
            val ui = again.form.ui.value!!
            assertEquals("refused $refused", !refused, ui.earlierSaved)
            assertEquals("refused $refused", refused, ui.canSave && ui.canEdit)
            again.form.save()
            again.store.gate!!.complete(Unit)
            runCurrent()
            assertEquals("only one that was not saved is saved again", if (refused) 1 else 0, again.sink.sets.size)
            now.cancel()
        }
    }

    /** Kept on the phone, its page having gone meanwhile: that is said, in the form's own words. */
    @Test
    fun anAuditKeptOnceItsPageHasGoneIsSaid() = runTest {
        val model = CoroutineScope(coroutineContext + Job())
        val kept = CompletableDeferred<Unit>()
        val title: Map<String, (JsonArray) -> JsonElement> = mapOf("personalSiteAuditTitle" to { _ -> s("Site audit · Mill Lane") }, "offlineAvailability" to { _ -> s("allowedOffline") })
        val r = rig(title, model = model, online = false, afterwards = backgroundScope, sends = PageSends(MutableStateFlow("u1"), "u1", UnconfinedTestDispatcher(testScheduler)), keeping = kept)
        r.form.open()
        runCurrent()
        r.form.save()
        runCurrent()
        model.cancel()
        r.form.pageGone()
        kept.complete(Unit)
        runCurrent()
        assertEquals(listOf<LateReason>(LateReason.Warning(R.string.site_audit_saved, "Site audit · Mill Lane", R.string.site_audit_kept_note)), said)
    }

    /** Signing out stops it as before, whichever of the page and the sign-out is heard first: nothing is written or said, and its photo goes. */
    @Test
    fun anAuditBeingSavedStopsWhenItsPersonSignsOut() = runTest {
        for (pageFirst in listOf(false, true)) {
            val model = CoroutineScope(coroutineContext + Job())
            val uid = MutableStateFlow<String?>("u1")
            val r = rig(model = model, afterwards = backgroundScope, sends = PageSends(uid, "u1", UnconfinedTestDispatcher(testScheduler)))
            val picked = r.fillAndSave()
            fun pageGoes() { model.cancel(); r.form.pageGone() }
            if (pageFirst) pageGoes()
            uid.value = null
            if (!pageFirst) pageGoes()
            r.store.gate!!.complete(Unit)
            runCurrent()
            assertEquals("page first $pageFirst", 0, r.sink.sets.size)
            assertEquals(emptyList<LateReason>(), said)
            assertFalse(picked.exists())
        }
    }

    /** The form as it is typed in, with one photo, its upload held and its write's answer held too. Answers the photo's copy. [goesUp] false: a form that waits. */
    private fun Rig.fillAndSave(goesUp: Boolean = true): File {
        store.gate = CompletableDeferred()
        sink.held = mutableListOf()
        val photo = photoFile()
        form.open()
        scheduler.runCurrent()
        form.edit { it.copy(jobName = "Mill Lane") }
        form.addPhoto(photo)
        scheduler.runCurrent()
        form.save()
        scheduler.runCurrent()
        assertEquals("held mid-upload", goesUp, form.ui.value!!.progress != null)
        return photo.file
    }

    /**
     * The first audit is sent and the server has not answered, which without a signal may take long: the form opened again says so as the
     * first one did, and takes another audit meanwhile. One whose form the person had closed is not mentioned. Failed before: it waited.
     */
    @Test
    fun theFormOpenedAgainIsFreeOnceTheEarlierAuditIsSent() = runTest {
        for (closed in listOf(false, true)) {
            val turn = SendTurn(PageSends(MutableStateFlow("u1"), "u1", UnconfinedTestDispatcher(testScheduler)))
            val before = CoroutineScope(coroutineContext + Job())
            val first = rig(model = before, afterwards = backgroundScope, turn = turn)
            first.sink.held = mutableListOf()
            first.form.open()
            runCurrent()
            first.form.edit { it.copy(jobName = "Mill Lane") }
            runCurrent()
            first.form.save()
            advanceTimeBy(20_000)
            assertEquals(ServerWaitState.WAITING, first.form.ui.value!!.serverWait)
            if (closed) first.form.close()
            before.cancel()
            first.form.pageGone()
            val now = CoroutineScope(coroutineContext + Job())
            val again = rig(model = now, afterwards = backgroundScope, turn = turn)
            again.form.open()
            runCurrent()
            assertEquals("closed $closed", if (closed) null else ServerWaitState.WAITING, again.form.ui.value!!.earlierWait)
            again.form.edit { it.copy(jobName = "High Street") }
            runCurrent()
            assertTrue("another audit can be saved", again.form.ui.value!!.canSave)
            advanceTimeBy(90_000)
            assertEquals("closed $closed", if (closed) null else ServerWaitState.NOT_CONFIRMED, again.form.ui.value!!.earlierWait)
            first.sink.held!!.single()(null)
            runCurrent()
            val ui = again.form.ui.value!!
            assertEquals(null, ui.earlierWait)
            assertFalse("what is typed stays", ui.earlierSaved)
            assertEquals("High Street", ui.draft.jobName)
            now.cancel()
        }
    }
}
