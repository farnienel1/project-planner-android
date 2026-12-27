package us.projectplanner.android.ui.subcontractors

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.DocumentRead
import us.projectplanner.android.data.DocumentReader
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.ObjectStore
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.StorageUploader
import us.projectplanner.android.data.SubcontractorDocumentEditor
import us.projectplanner.android.data.UploadSource
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.SinkOp
import us.projectplanner.android.data.write.TransactionScope
import us.projectplanner.android.data.write.WriteSink
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SubcontractorDocument
import us.projectplanner.android.ui.nav.LeftPage
import us.projectplanner.android.ui.files.FakeRedraw
import us.projectplanner.android.ui.files.PLACE
import us.projectplanner.android.ui.files.PickedFacts
import us.projectplanner.android.ui.files.photoWithPlace
import java.io.File

/**
 * The firm page's documents section (parity A46, wave 6 slice 4a) against hand-canned rulebook answers: the gate follows
 * the connection; the upload sheet uploads each picked file in turn, closes either way, names the files that did not
 * save after "Not uploaded — " and deletes every cache copy; Edit expiry closes once saved and keeps a refusal on the
 * sheet; Remove shows `FILE_KEPT_ON_REMOVE_COPY` when the file is kept. The real answers: `SubcontractorDocumentRulesTest`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SubcontractorDocumentsControllerTest {
    private class Engine(val answers: Map<String, (JsonArray) -> JsonElement>) : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer =
            answers[function]?.let { RuleAnswer.Value(it(args)) } ?: RuleAnswer.NoAnswer("not canned: $function")
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args, false) }
    }

    /** Transactions read the firm and commit its update. */
    private class Sink : WriteSink {
        val updates = mutableListOf<Pair<String, Map<String, Any?>>>()
        /** A slow server: when set, a transaction's answer is handed to it instead of given at once. */
        var hold: ((() -> Unit) -> Unit)? = null
        override val serverTimestamp: Any = "SERVER_TIME"
        override val deleteField: Any = "DELETE"
        override fun timestamp(epochMs: Long): Any = "TIMESTAMP($epochMs)"
        override fun update(path: String, fields: Map<String, Any?>, onComplete: (Throwable?) -> Unit) = onComplete(null)
        override fun set(path: String, fields: Map<String, Any?>, merge: Boolean, onComplete: (Throwable?) -> Unit) = onComplete(null)
        override fun runTransaction(body: (TransactionScope) -> Unit, onComplete: (Throwable?) -> Unit) {
            val staged = mutableListOf<Pair<String, Map<String, Any?>>>()
            val scope = object : TransactionScope {
                override fun read(path: String): JsonObject? = JsonObject(mapOf("name" to JsonPrimitive("Acme")))
                override fun set(path: String, fields: Map<String, Any?>) = Unit
                override fun setMerge(path: String, fields: Map<String, Any?>) = Unit
                override fun update(path: String, fields: Map<String, Any?>) { staged += path to fields }
                override fun delete(path: String) = Unit
            }
            try {
                body(scope)
            } catch (e: Exception) {
                onComplete(e)
                return
            }
            updates += staged
            hold?.invoke { onComplete(null) } ?: onComplete(null)
        }
        override fun commitBatch(ops: List<SinkOp>, onComplete: (Throwable?) -> Unit) = onComplete(null)
        override fun errorCode(error: Throwable): String? = null
    }

    private class Store : ObjectStore {
        val puts = mutableListOf<String>()
        val bytes = mutableListOf<String>()
        val deletes = mutableListOf<String>()
        /** True: a put never finishes (until cancelled). */
        var hang = false
        override suspend fun put(path: String, file: File, contentType: String) {
            puts += path
            bytes += file.readText()
            if (hang) awaitCancellation()
        }
        override suspend fun delete(path: String) { deletes += path }
    }

    private class Reader : DocumentReader {
        override suspend fun serverThenCache(path: String): DocumentRead = DocumentRead.Missing
        override suspend fun serverOnly(path: String): DocumentRead = DocumentRead.Missing
    }

    private fun obj(vararg pairs: Pair<String, Any?>): JsonObject = JsonObject(pairs.associate { (k, v) -> k to element(v) })
    private fun element(v: Any?): JsonElement = when (v) {
        null -> JsonNull
        is JsonElement -> v
        is String -> JsonPrimitive(v)
        is Number -> JsonPrimitive(v)
        is Boolean -> JsonPrimitive(v)
        is List<*> -> JsonArray(v.map(::element))
        else -> error("bad value $v")
    }

    /** The type the canned `uploadAllowed` "reads from the bytes": by the name's extension. */
    private fun typeOf(name: String) = when (name.substringAfterLast('.').lowercase()) {
        "jpg" -> "image/jpeg"
        "heic" -> "image/heic"
        else -> "application/pdf"
    }

    private val redraw = FakeRedraw()

    /** The add builder refuses files whose name has "full" in it (a full list). */
    private var expiryOutcome = "changed"
    private var deleteAllowed = true

    private fun answers(): Map<String, (JsonArray) -> JsonElement> = mapOf(
        "syncWriteAllowed" to { _ -> JsonPrimitive(true) },
        "TASK_COPY" to { _ -> obj("errors" to obj("uploadStalled" to "{name} stopped uploading. Check your connection and retry.")) },
        "taskCopyText" to { a -> JsonPrimitive(a[0].jsonPrimitive.content.replace("{name}", a[1].jsonObject["name"]!!.jsonPrimitive.content)) },
        "writeMetadataFields" to { a -> obj("updatedBy" to a[0], "updatedFrom" to a[1]) },
        "offlineAvailability" to { _ -> JsonPrimitive("onlineOnly") },
        "OFFLINE_ONLINE_ONLY_MESSAGE" to { _ -> JsonPrimitive("Connect to the internet to change this") },
        "SUBCONTRACTOR_DOCUMENTS_FULL_MESSAGE" to { _ -> JsonPrimitive("Full.") },
        "SUBCONTRACTOR_DOCUMENT_EXPIRY_INVALID_MESSAGE" to { _ -> JsonPrimitive("Enter the expiry date as a date, or leave it empty.") },
        "FILE_KEPT_ON_REMOVE_COPY" to { _ -> JsonPrimitive("Removed from this list. The file itself is kept so an admin can restore it.") },
        "ORG_COMPLIANCE_MESSAGES" to { _ -> obj("missing" to "This document was removed on another device.") },
        "UPLOAD_HEAD_BYTES" to { _ -> JsonPrimitive(4) },
        "uploadAllowed" to { a ->
            if (a[0].jsonObject["sizeBytes"]?.jsonPrimitive?.content == "0") obj("allowed" to false, "reason" to "empty", "message" to "This file is empty.")
            else obj("allowed" to true, "contentType" to typeOf(a[0].jsonObject["fileName"]!!.jsonPrimitive.content))
        },
        "UPLOAD_ALLOWED_TYPES" to { _ -> obj("subcontractor_document" to obj("maxBytes" to 10_485_760)) },
        "UPLOAD_DIMENSION_HEAD_BYTES" to { _ -> JsonPrimitive(4) },
        "imageDimensionsFromHeader" to { _ -> JsonNull },
        "photoPrepareRefusal" to { _ -> JsonNull },
        "uploadFileExtension" to { _ -> JsonPrimitive("pdf") },
        "subcontractorDocumentStoragePath" to { a -> JsonPrimitive("organizations/org1/subcontractors/s1/documents/u1_${a[0].jsonObject["unixMs"]}.pdf") },
        "subcontractorDocumentAddWriteFields" to { a ->
            val name = a[1].jsonObject["entry"]!!.jsonObject["name"]!!.jsonPrimitive.content
            if ("full" in name) obj("set" to null, "outcome" to "refused")
            else obj("set" to obj("fieldPath" to "documents.insurance", "value" to listOf(a[1].jsonObject["entry"])), "outcome" to "added")
        },
        "subcontractorDocumentExpiryWriteFields" to { a ->
            if (expiryOutcome == "changed") obj("set" to obj("fieldPath" to "documents.rams", "value" to listOf(obj("id" to "d1"))), "outcome" to "changed")
            else obj("set" to null, "outcome" to expiryOutcome)
        },
        "subcontractorDocumentRemoveWriteFields" to { _ -> obj("set" to obj("fieldPath" to "documents.rams", "value" to listOf<Any>()), "removedPath" to "organizations/org1/subcontractors/s1/documents/u9_5.pdf") },
        "taskViewerRole" to { _ -> obj("isSuperAdmin" to false, "isAdmin" to false, "isManager" to true, "isOperativeMode" to false) },
        "fileDeletePermission" to { _ -> obj("allowed" to deleteAllowed) },
    )

    private val words = DocumentWords(
        "Not uploaded — ", "This document could not be saved. Try again.",
        "Couldn't load the rules — try again", "Photo not read.",
    )
    private val session = Session("u1", null, "org1", "Acme", "Europe/London", "manager", obj("id" to "u1"), obj())
    private val document = SubcontractorDocument("d1", "organizations/org1/subcontractors/s1/documents/u9_5.pdf", "Old.pdf", "application/pdf", 5, "u9", null)

    private class Rig(val page: CoroutineScope, val controller: SubcontractorDocumentsController, val sink: Sink, val store: Store, val online: MutableStateFlow<Boolean>, val discarded: MutableList<String>)

    private fun kotlinx.coroutines.test.TestScope.rig(withoutKeptWords: Boolean = false, withoutUploadCheck: Boolean = false): Rig {
        var canned = answers()
        if (withoutKeptWords) canned = canned - "FILE_KEPT_ON_REMOVE_COPY"
        if (withoutUploadCheck) canned = canned - "uploadAllowed"
        val engine = Engine(canned)
        val sink = Sink()
        val store = Store()
        val online = MutableStateFlow(true)
        var clock = 1_000L
        val editor = SubcontractorDocumentEditor(
            engine, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), Reader(), StorageUploader(engine, store, Dispatchers.Unconfined),
            OfflineGate(engine), online, nowMs = { clock++ },
        )
        val discarded = mutableListOf<String>()
        // On the test scheduler but not a child of the test: the gate's connection watch never ends.
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler))
        val sends = CoroutineScope(StandardTestDispatcher(testScheduler))
        val controller = SubcontractorDocumentsController(editor, scope, words, redraw, sends) { discarded += it.name }
        controller.open(session, "s1")
        return Rig(scope, controller, sink, store, online, discarded)
    }

    private fun file(name: String, bytes: ByteArray = "%PDF".toByteArray()): PendingFile {
        val f = File.createTempFile("doc", ".bin").apply { deleteOnExit(); writeBytes(bytes) }
        return PendingFile(UploadSource(f, name, typeOf(name), photo = false), name)
    }

    @Test
    fun theGateFollowsTheConnection() = runTest {
        val r = rig()
        advanceUntilIdle()
        assertEquals(ActionGate.Enabled, r.controller.state.value.gate)
        r.online.value = false
        advanceUntilIdle()
        assertEquals(ActionGate.Disabled("Connect to the internet to change this"), r.controller.state.value.gate)
    }

    @Test
    fun uploadSavesEachFileNamesTheOnesThatDidNotAndClosesTheSheet() = runTest {
        val r = rig()
        val empty = file("Empty.pdf", ByteArray(0))
        r.controller.picked("insurance", "Insurance", listOf(file("Cover.pdf"), file("full.pdf"), empty))
        assertFalse(empty.source.file.exists())
        assertEquals("an empty file is refused when picked", 2, r.controller.state.value.pending!!.files.size)
        assertEquals("Not uploaded — Empty.pdf: This file is empty.", r.controller.state.value.message)
        r.controller.upload("2027-01-01")
        advanceUntilIdle()
        val state = r.controller.state.value
        assertNull(state.pending)
        assertEquals(false, state.uploading)
        assertNull(state.busyKind)
        assertEquals("Not uploaded — full.pdf: Full.", state.message)
        assertEquals(1, r.sink.updates.size)
        assertEquals(listOf("Cover.pdf", "full.pdf"), r.discarded)
    }

    /** A large file from a cloud drive takes a while to copy: the section is busy with it from the pick until the sheet opens. */
    @Test
    fun pickedFilesStillBeingCopiedShowTheSectionBusy() = runTest {
        val r = rig()
        r.controller.copying("insurance")
        assertEquals("insurance", r.controller.state.value.busyKind)
        assertNull(r.controller.state.value.pending)
        r.controller.picked("insurance", "Insurance", listOf(file("Cover.pdf")))
        assertNull(r.controller.state.value.busyKind)
        assertEquals(1, r.controller.state.value.pending!!.files.size)
        r.controller.cancelPending()
        r.controller.copying("rams")
        r.controller.picked("rams", "RAMS", listOf(file("Empty.pdf", ByteArray(0))))
        assertNull("nor once every file was refused", r.controller.state.value.busyKind)
    }

    /** A cloud drive that stopped answering: every Upload of the firm stayed off until the app was started again. */
    @Test
    fun thePageClosingFreesUploadFromACopyThatNeverEnds() = runTest {
        val r = rig()
        val stuck = r.controller.copying("insurance")
        assertTrue(r.controller.wanted(stuck))
        r.controller.pageClosed()
        assertNull("Upload is there again", r.controller.state.value.busyKind)
        assertFalse("the rest is not copied", r.controller.wanted(stuck))

        // Opened again and picked again; then the first files do come.
        val next = r.controller.copying("rams")
        r.controller.picked("insurance", "Insurance", listOf(file("Late.pdf")), listOf("Big.pdf: This file is too large."), stuck)
        assertEquals(listOf("Late.pdf"), r.discarded)
        assertNull("no sheet for them", r.controller.state.value.pending)
        assertNull("nor a word", r.controller.state.value.message)
        assertEquals("the new ones are still waited for", "rams", r.controller.state.value.busyKind)
        r.controller.picked("rams", "RAMS", listOf(file("Next.pdf")), pick = next)
        assertEquals(listOf("Next.pdf"), r.controller.state.value.pending!!.files.map { it.name })
        assertNull(r.controller.state.value.busyKind)
    }

    /** Known issue #1131: files no longer waited for are let go at once, the rest not asked for. Failed before: they used a slow line until they had come. */
    @Test
    fun filesReplacedOnTheirWayAreLetGo() = runTest {
        for (slow in listOf("name", "copy")) {
            val r = rig()
            val asked = mutableListOf<String>()
            val letGo = mutableListOf<String>()
            suspend fun never(what: String): Nothing = try { awaitCancellation() } finally { letGo += what }
            val stuck = r.controller.copying("insurance")
            launch {
                r.controller.bring("insurance", "Insurance", listOf("First.pdf", "Rest.pdf"), stuck, "This file could not be read.", facts = {
                    asked += it
                    if (slow == "name") never(slow) else PickedFacts(it, null, "application/pdf")
                }) { _, _ -> never(slow) }
            }
            advanceTimeBy(60_000)
            assertEquals("waited for while nothing else is picked", emptyList<String>(), letGo)
            val next = r.controller.copying("rams")
            val file = file("Next.pdf")
            r.controller.bring("rams", "RAMS", listOf(file), next, "This file could not be read.", facts = { PickedFacts(it.name, null, "application/pdf") }) { it, _ -> it.source.file }
            advanceTimeBy(1_000)
            assertEquals(listOf(slow), letGo)
            assertEquals(listOf("First.pdf"), asked)
            assertEquals(listOf("Next.pdf"), r.controller.state.value.pending!!.files.map { it.name })
            assertNull("nothing is said of them", r.controller.state.value.message)
        }
    }

    /** One that could not be read is named, and the others go on to the sheet. */
    @Test
    fun aPickedFileThatCannotBeReadIsNamed() = runTest {
        val r = rig()
        r.controller.bring("rams", "RAMS", listOf("Gone.pdf", "Here.pdf"), r.controller.copying("rams"), "This file could not be read.", facts = { PickedFacts(it, null, "application/pdf") }) { it, name ->
            if (it == "Gone.pdf") null else file(name).source.file
        }
        assertEquals(listOf("Here.pdf"), r.controller.state.value.pending!!.files.map { it.name })
        assertTrue(r.controller.state.value.message.orEmpty(), r.controller.state.value.message.orEmpty().endsWith("Gone.pdf: This file could not be read."))
    }

    /** The page closing never stops an upload: it stays busy until its files are up. */
    @Test
    fun thePageClosingLeavesAnUploadOnItsWay() = runTest {
        val r = rig()
        r.controller.picked("insurance", "Insurance", listOf(file("Cover.pdf")))
        r.controller.upload(null)
        r.controller.pageClosed()
        assertEquals("insurance", r.controller.state.value.busyKind)
        assertTrue(r.discarded.isEmpty())
        advanceUntilIdle()
        assertEquals(1, r.store.puts.size)
        assertNull(r.controller.state.value.busyKind)
        assertNull(r.controller.state.value.pending)
    }

    private fun photo(name: String) = photoWithPlace(name, typeOf(name)).let { PendingFile(it, it.fileName) }

    @Test
    fun aPhotoWhoseLocationCouldNotBeRemovedIsNeverUploaded() = runTest {
        redraw.unreadable = { true }
        val r = rig()
        val photos = listOf(photo("Site.jpg"), photo("Scan.heic"))
        r.controller.picked("insurance", "Insurance", photos + file("Cover.pdf"))
        assertEquals("a PDF is not drawn", 2, redraw.asked.size)
        assertEquals(listOf("Cover.pdf"), r.controller.state.value.pending!!.files.map { it.name })
        assertEquals("Not uploaded — Site.jpg: Photo not read. · Scan.heic: Photo not read.", r.controller.state.value.message)
        assertTrue("its copy is deleted at once", photos.none { it.source.file.exists() })
        r.controller.upload(null)
        advanceUntilIdle()
        assertEquals(1, r.store.puts.size)
        assertEquals(listOf("Cover.pdf"), r.sink.updates.flatMap { (_, f) -> (f["documents.insurance"] as List<*>).map { (it as Map<*, *>)["name"] } })
    }

    /** A photo with the place it was taken goes up without it, a HEIC's too, and its name says what it now is (iOS). */
    @Test
    fun aPhotoGoesUpWithoutThePlaceItWasTakenAndAPdfAsPicked() = runTest {
        val r = rig()
        val photos = listOf(photo("Scan.heic"), photo("Site.jpg"))
        val pdf = file("Cover.pdf")
        r.controller.picked("insurance", "Insurance", photos + pdf)
        assertEquals(listOf("Scan.jpg", "Site.jpg", "Cover.pdf"), r.controller.state.value.pending!!.files.map { it.name })
        assertNull(r.controller.state.value.message)
        assertTrue("no photo as it was picked is left", photos.none { it.source.file.exists() } && pdf.source.file.exists())
        r.controller.upload(null)
        advanceUntilIdle()
        assertEquals(3, r.store.puts.size)
        assertTrue(r.store.bytes.none { PLACE in it } && r.store.bytes.last() == "%PDF")
        assertEquals(listOf("Scan.jpg", "Site.jpg", "Cover.pdf"), r.sink.updates.flatMap { (_, f) -> (f["documents.insurance"] as List<*>).map { (it as Map<*, *>)["name"] } })
        assertEquals(listOf("Scan.jpg", "Site.jpg", "Cover.pdf"), r.discarded)
        // One the picker gave no name keeps none: the rulebook's builder names it.
        r.controller.picked("insurance", "Insurance", listOf(PendingFile(photoWithPlace(".heic", "image/heic"), "")))
        assertEquals("" to "photo.jpg", r.controller.state.value.pending!!.files.single().let { it.name to it.source.fileName })
    }

    @Test
    fun aFileWithNoNameIsNamedByTheReasonAloneNeverAnAndroidWord() = runTest {
        val r = rig()
        val empty = file("", ByteArray(0))
        r.controller.picked("rams", "RAMS", listOf(empty))
        assertNull(r.controller.state.value.pending)
        assertFalse(empty.source.file.exists())
        assertEquals("Not uploaded — This file is empty.", r.controller.state.value.message)
    }

    @Test
    fun noRulebookAnswerWhenPickedDropsTheFileWithTheRulesWords() = runTest {
        val r = rig(withoutUploadCheck = true)
        val cover = file("Cover.pdf")
        r.controller.picked("rams", "RAMS", listOf(cover))
        assertNull(r.controller.state.value.pending)
        assertTrue(redraw.asked.isEmpty())
        assertFalse(cover.source.file.exists())
        assertEquals("Not uploaded — Cover.pdf: Couldn't load the rules — try again", r.controller.state.value.message)
    }

    @Test
    fun aNewPickDeletesTheCopiesOfTheFilesItReplaces() = runTest {
        val r = rig()
        r.controller.picked("insurance", "Insurance", listOf(file("First.pdf"), file("Second.pdf")))
        assertTrue(r.discarded.isEmpty())
        r.controller.picked("rams", "RAMS", listOf(file("Third.pdf")))
        assertEquals(listOf("Third.pdf"), r.controller.state.value.pending!!.files.map { it.name })
        assertEquals("rams", r.controller.state.value.pending!!.kind)
        assertEquals(listOf("First.pdf", "Second.pdf"), r.discarded)

        // A pick whose files are all refused still replaces the sheet: the waiting copy goes too.
        r.controller.picked("rams", "RAMS", listOf(file("Empty.pdf", ByteArray(0))))
        assertNull(r.controller.state.value.pending)
        assertEquals(listOf("First.pdf", "Second.pdf", "Third.pdf"), r.discarded)

        r.controller.upload(null)
        advanceUntilIdle()
        assertTrue("nothing left to upload", r.store.puts.isEmpty())
    }

    @Test
    fun aPickDuringAnUploadLeavesTheUploadingCopiesToTheUpload() = runTest {
        val r = rig()
        r.controller.picked("insurance", "Insurance", listOf(file("Cover.pdf")))
        r.controller.upload(null)
        assertTrue(r.controller.state.value.uploading)
        r.controller.picked("rams", "RAMS", listOf(file("Next.pdf")))
        assertTrue("the upload still uses Cover.pdf", r.discarded.isEmpty())
        advanceUntilIdle()
        assertEquals(1, r.store.puts.size)
        assertEquals("deleted once, by the upload", listOf("Cover.pdf"), r.discarded.filter { it == "Cover.pdf" })
    }

    @Test
    fun aKeptFileWithNoRulebookWordsSaysTheRulesCouldNotLoad() = runTest {
        deleteAllowed = false
        val r = rig(withoutKeptWords = true)
        r.controller.remove("rams", document)
        advanceUntilIdle()
        assertEquals("Couldn't load the rules — try again", r.controller.state.value.message)
    }

    @Test
    fun refusedPicksAreNamedAndCancelDropsTheCopies() = runTest {
        val r = rig()
        r.controller.picked("rams", "RAMS", listOf(file("A.pdf")), listOf("Big.pdf: This file is too large."))
        assertEquals("Not uploaded — Big.pdf: This file is too large.", r.controller.state.value.message)
        r.controller.cancelPending()
        assertNull(r.controller.state.value.pending)
        assertEquals(listOf("A.pdf"), r.discarded)
        assertTrue(r.store.puts.isEmpty())
        r.controller.pickStarted()
        assertNull(r.controller.state.value.message)
    }

    @Test
    fun editExpiryClosesOnceSavedAndKeepsARefusalOnTheSheet() = runTest {
        val r = rig()
        r.controller.editExpiry("rams", document)
        r.controller.saveExpiry("2027-01-01")
        advanceUntilIdle()
        assertNull(r.controller.state.value.editing)

        expiryOutcome = "missing"
        r.controller.editExpiry("rams", document)
        r.controller.saveExpiry(null)
        advanceUntilIdle()
        assertEquals("This document was removed on another device.", r.controller.state.value.editing!!.error)
        assertEquals(false, r.controller.state.value.editing!!.saving)
        r.controller.cancelEdit()
        assertNull(r.controller.state.value.editing)
    }

    /** iOS's Cancel is never greyed out: the save carries on, a sheet opened since stays, and a late refusal is said under the section. */
    @Test
    fun cancelDuringAnExpirySaveClosesTheSheetAndALateFailureStillSaysSo() = runTest {
        val r = rig()
        expiryOutcome = "missing"
        r.controller.editExpiry("rams", document)
        r.controller.saveExpiry(null)
        assertEquals(true, r.controller.state.value.editing!!.saving)
        r.controller.cancelEdit()
        assertNull(r.controller.state.value.editing)
        r.controller.editExpiry("rams", document)
        advanceUntilIdle()
        assertEquals("Old.pdf: This document was removed on another device.", r.controller.state.value.message)
        assertEquals("the sheet opened since stays", null to false, r.controller.state.value.editing!!.let { it.error to it.saving })
    }

    @Test
    fun removeSaysWhenTheFileIsKept() = runTest {
        deleteAllowed = false
        val r = rig()
        r.controller.remove("rams", document)
        advanceUntilIdle()
        assertEquals("Removed from this list. The file itself is kept so an admin can restore it.", r.controller.state.value.message)
        assertTrue(r.store.deletes.isEmpty())

        deleteAllowed = true
        val deleted = rig()
        deleted.controller.remove("rams", document)
        advanceUntilIdle()
        assertNull(deleted.controller.state.value.message)
        assertEquals(listOf(document.path), deleted.store.deletes)
    }

    @Test
    fun offlineActionsSayTheRulebooksWords() = runTest {
        val r = rig()
        r.online.value = false
        r.controller.remove("rams", document)
        advanceUntilIdle()
        assertEquals("Connect to the internet to change this", r.controller.state.value.message)
        assertTrue(r.sink.updates.isEmpty())
    }


    /** Known issue #810: Android closed the app with files waiting on the upload sheet. */
    @Test
    fun theFilesWaitingComeBackWithoutTheOnesGoneFromThePhone() = runTest {
        val r = rig()
        assertNull("none waiting", r.controller.filled())
        val cover = file("Cover.pdf")
        val old = file("Old.pdf")
        r.controller.picked("rams", "RAMS", listOf(cover, old))
        val kept = r.controller.filled()!!
        val back = rig()
        back.controller.reopen(kept)
        assertEquals(r.controller.state.value.pending, back.controller.state.value.pending)

        // Files picked since are not replaced.
        val since = rig()
        val new = file("New.pdf")
        since.controller.picked("insurance", "Insurance", listOf(new))
        since.controller.reopen(kept)
        assertEquals(listOf(new), since.controller.state.value.pending!!.files)

        old.source.file.delete()
        val one = rig()
        one.controller.reopen(kept, "This file could not be read.")
        assertEquals(PendingUpload("rams", "RAMS", listOf(cover)), one.controller.state.value.pending)
        assertEquals("Old.pdf: This file could not be read.", one.controller.state.value.message)
        cover.source.file.delete()
        val none = rig()
        none.controller.reopen(kept)
        assertNull("nothing to offer", none.controller.state.value.pending)
    }

    /** Known issue #1542: the expiry chosen for the files comes back with them, also with fewer of them. */
    @Test
    fun theExpiryChosenComesBackWithTheFilesThatAreStillThere() = runTest {
        val r = rig()
        val cover = file("Cover.pdf")
        val old = file("Old.pdf")
        r.controller.picked("insurance", "Insurance", listOf(cover, old))
        r.controller.expiryChosen("2027-01-01")
        val kept = r.controller.filled()!!
        old.source.file.delete()
        val back = rig()
        back.controller.reopen(kept, "This file could not be read.")
        assertEquals(PendingUpload("insurance", "Insurance", listOf(cover), "2027-01-01"), back.controller.state.value.pending)
        // Files picked next have none.
        back.controller.picked("insurance", "Insurance", listOf(file("New.pdf")))
        assertNull(back.controller.state.value.pending!!.expiresOn)
    }

    /** Known issue #1549: the rulebook's sentence says which file it was, so it is not named a second time. */
    @Test
    fun aFileThatStoodStillIsNamedOnce() = runTest {
        val r = rig()
        r.store.hang = true
        r.controller.picked("insurance", "Insurance", listOf(file("Cover.pdf")))
        r.controller.upload(null)
        advanceUntilIdle()
        assertEquals("Not uploaded — Cover.pdf stopped uploading. Check your connection and retry.", r.controller.state.value.message)
    }

    @Test
    fun filesBeingUploadedAreNotKept() = runTest {
        val r = rig()
        r.controller.picked("rams", "RAMS", listOf(file("Cover.pdf")))
        r.controller.upload(null)
        assertNull("they could be sent twice", r.controller.filled())
        advanceUntilIdle()
        assertEquals(1, r.store.puts.size)
    }

    /** Known issue #1341: Upload, then Back, and only then the answer. A line that stood on the page is not said again. */
    @Test
    fun aDocumentNotUploadedAfterThePageWasLeftIsSaidOverTheApp() = runTest {
        val r = rig()
        val page = LeftPage(this, r.controller.failed) { r.controller.failedTold() }
        r.controller.picked("insurance", "Insurance", listOf(file("Empty.pdf", ByteArray(0)), file("full.pdf")))
        r.controller.upload("2027-01-01")
        page.leave()
        r.controller.pageClosed()
        advanceUntilIdle()
        runCurrent()
        assertEquals("only what was being saved", listOf<LateReason>(LateReason.Words("Not uploaded — full.pdf: Full.")), page.said)
        assertNull("not a second time on the page", r.controller.state.value.message)

        page.open()
        r.controller.picked("insurance", "Insurance", listOf(file("full.pdf")))
        r.controller.upload("2027-01-01")
        advanceUntilIdle()
        runCurrent()
        page.leave()
        assertEquals("the page has said it", emptyList<LateReason>(), page.said)
    }

    /** Known issue #1392: another company opens while the first of two files is sent. Both are kept on their firm, and the copies go. */
    @Test
    fun anUploadGoesOnWhenThePageGoesMeanwhile() = runTest {
        val r = rig()
        var answer: () -> Unit = {}
        r.sink.hold = { answer = it }
        r.controller.picked("insurance", "Insurance", listOf(file("One.pdf"), file("Two.pdf")))
        r.controller.upload("2027-01-01")
        runCurrent()
        assertEquals(1, r.store.puts.size)
        r.page.cancel()
        r.sink.hold = null
        answer()
        advanceUntilIdle()
        assertEquals(2, r.store.puts.size)
        assertEquals("in the company and firm it was started in", 2, r.sink.updates.count { it.first == "organizations/org1/subcontractors/s1" })
        assertEquals(listOf("One.pdf", "Two.pdf"), r.discarded)
        assertFalse(r.controller.state.value.uploading)
    }

    /** A changed access or another company takes the page while a document is removed: its file is still deleted after the list. */
    @Test
    fun aRemoveFinishesWhenThePageGoesMeanwhile() = runTest {
        val r = rig()
        var answer: () -> Unit = {}
        r.sink.hold = { answer = it }
        r.controller.remove("rams", document)
        runCurrent()
        r.page.cancel()
        runCurrent()
        assertTrue(r.store.deletes.isEmpty())
        answer()
        advanceUntilIdle()
        assertEquals(listOf(document.path), r.store.deletes)
    }
}
