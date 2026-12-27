package us.projectplanner.android.ui.compliance

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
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
import us.projectplanner.android.data.ComplianceDocumentType
import us.projectplanner.android.data.ComplianceEditor
import us.projectplanner.android.data.ComplianceEntryView
import us.projectplanner.android.data.ComplianceSectionView
import us.projectplanner.android.data.ComplianceShareAnswer
import us.projectplanner.android.data.ComplianceShareLinkRow
import us.projectplanner.android.data.ComplianceSharer
import us.projectplanner.android.data.ComplianceZipper
import us.projectplanner.android.data.DocumentRead
import us.projectplanner.android.data.DocumentReader
import us.projectplanner.android.data.DownloadAnswer
import us.projectplanner.android.data.FileLinkUnreachable
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.ObjectStore
import us.projectplanner.android.data.ReadRetries
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.StorageUploader
import us.projectplanner.android.data.UploadSource
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.SinkOp
import us.projectplanner.android.data.write.TransactionScope
import us.projectplanner.android.data.write.WriteSink
import us.projectplanner.android.rulebook.ComplianceShareLink
import us.projectplanner.android.rulebook.ComplianceShareLinkLine
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.ui.files.FakeRedraw
import us.projectplanner.android.ui.files.PLACE
import us.projectplanner.android.ui.files.PickedFacts
import us.projectplanner.android.ui.files.photoWithPlace
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.test.runCurrent

/**
 * The Insurance & accreditations page's controller (parity A47) against hand-canned rulebook answers: the form opens
 * as iOS (first type and its label, the stored values), a type change renames an untouched name, the rulebook's form
 * check and "Choose a file." come before any upload, a refused pick shows `uploadAllowed`'s words, a save closes the
 * form, Remove waits for its confirm, offline greys every change with the rulebook's words, the zip takes the ticked
 * documents in page order, and a share link is only there once the website said so. The real answers: `OrgComplianceWriteRulesTest` (emulator).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ComplianceControllerTest {
    private class Engine(val answers: Map<String, (JsonArray) -> JsonElement>) : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer =
            answers[function]?.let { RuleAnswer.Value(it(args)) } ?: RuleAnswer.NoAnswer("not canned")
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args) }
    }

    /** Commits every transaction against [docs] (enough for the controller; the writer has its own tests). */
    private class Sink : WriteSink {
        val docs = mutableMapOf<String, JsonObject>()
        var transactions = 0
        override val serverTimestamp: Any = "SERVER_TIME"
        override val deleteField: Any = "DELETE"
        override fun timestamp(epochMs: Long): Any = "TIMESTAMP($epochMs)"
        override fun update(path: String, fields: Map<String, Any?>, onComplete: (Throwable?) -> Unit) = onComplete(null)
        override fun set(path: String, fields: Map<String, Any?>, merge: Boolean, onComplete: (Throwable?) -> Unit) = onComplete(null)
        override fun runTransaction(body: (TransactionScope) -> Unit, onComplete: (Throwable?) -> Unit) {
            transactions++
            try {
                body(object : TransactionScope {
                    override fun read(path: String): JsonObject? = docs[path]
                    override fun set(path: String, fields: Map<String, Any?>) = Unit
                    override fun update(path: String, fields: Map<String, Any?>) = Unit
                    override fun setMerge(path: String, fields: Map<String, Any?>) = Unit
                    override fun delete(path: String) = Unit
                })
                onComplete(null)
            } catch (e: Exception) {
                onComplete(e)
            }
        }
        override fun commitBatch(ops: List<SinkOp>, onComplete: (Throwable?) -> Unit) = onComplete(null)
        override fun errorCode(error: Throwable): String? = null
    }

    private class Store : ObjectStore {
        val puts = mutableListOf<String>()
        /** Holds each upload until completed (a save mid-upload). The clock stands meanwhile (`runCurrent`): a minute with nothing sent ends it. */
        var gate: kotlinx.coroutines.CompletableDeferred<Unit>? = null
        /** Whether each uploaded file was still on disk when its bytes were sent. */
        val present = mutableListOf<Boolean>()
        val bytes = mutableListOf<String>()
        /** The upload fails once the gate opens. */
        var fail = false
        override suspend fun put(path: String, file: File, contentType: String) {
            gate?.await()
            present += file.exists()
            if (file.exists()) bytes += file.readText()
            if (fail) throw java.io.IOException("upload failed")
            puts += path
        }
        override suspend fun delete(path: String) = Unit
    }

    private fun obj(vararg pairs: Pair<String, Any?>): JsonObject = JsonObject(pairs.associate { (k, v) -> k to json(v) })
    private fun json(v: Any?): JsonElement = when (v) {
        null -> JsonNull
        is JsonElement -> v
        is String -> JsonPrimitive(v)
        is Number -> JsonPrimitive(v)
        is Boolean -> JsonPrimitive(v)
        is List<*> -> JsonArray(v.map(::json))
        else -> error("bad $v")
    }

    private var validation: String? = null
    private val zipped = mutableListOf<String>()
    private var downloadsTakeMs = 0L

    /** What Edit details and Replace file asked the rulebook to save. */
    private val changes = mutableListOf<JsonObject>()

    /** False: the offline table has no answer. */
    private var tableAnswers = true

    private fun answers(availability: String): Map<String, (JsonArray) -> JsonElement> = mapOf(
        "offlineAvailability" to { _ -> if (tableAnswers) JsonPrimitive(availability) else JsonNull },
        "OFFLINE_ONLINE_ONLY_MESSAGE" to { _ -> JsonPrimitive("Connect to the internet to change this") },
        "syncWriteAllowed" to { _ -> JsonPrimitive(true) },
        "writeMetadataFields" to { a -> obj("updatedBy" to a[0], "updatedFrom" to a[1]) },
        "orgComplianceTodayKey" to { _ -> JsonPrimitive("2026-12-11") },
        "orgComplianceDocumentPath" to { _ -> JsonPrimitive("organizations/org1/orgCompliance/documents") },
        "orgComplianceDetailsError" to { _ -> validation?.let(::JsonPrimitive) ?: JsonNull },
        "orgComplianceDocTypeLabel" to { a -> a[1] },
        "subcontractorDocumentExpiryDateText" to { a -> JsonPrimitive("day ${a[0].jsonPrimitive.content}") },
        "UPLOAD_HEAD_BYTES" to { _ -> JsonPrimitive(4) },
        "detectUploadContentType" to { _ -> JsonNull },
        "uploadAllowed" to { a ->
            if (a[0].jsonObject["fileName"]!!.jsonPrimitive.content.endsWith(".exe")) obj("allowed" to false, "reason" to "type_not_allowed", "message" to "Use a photo or a PDF.")
            else obj("allowed" to true, "contentType" to when (a[0].jsonObject["fileName"]!!.jsonPrimitive.content.substringAfterLast('.')) { "heic" -> "image/heic"; "jpg" -> "image/jpeg"; else -> "application/pdf" })
        },
        "UPLOAD_ALLOWED_TYPES" to { _ -> obj("org_compliance_document" to obj("maxBytes" to 10_485_760)) },
        "UPLOAD_DIMENSION_HEAD_BYTES" to { _ -> JsonPrimitive(4) },
        "imageDimensionsFromHeader" to { _ -> JsonNull },
        "photoPrepareRefusal" to { _ -> JsonNull },
        "uploadFileExtension" to { _ -> JsonPrimitive("pdf") },
        "orgComplianceStoragePath" to { _ -> JsonPrimitive("organizations/org1/compliance/u1_1.pdf") },
        "orgComplianceFileName" to { a -> namesAsked += a[0].jsonPrimitive.content; a[0] },
        "orgComplianceAddWriteFields" to { a ->
            obj("set" to obj("section" to a[1].jsonObject["section"], "value" to listOf(a[1].jsonObject["file"])), "outcome" to "added", "error" to null)
        },
        "orgComplianceReplaceWriteFields" to { a ->
            changes += a[1].jsonObject
            obj("set" to obj("section" to a[1].jsonObject["section"], "value" to listOf(a[1].jsonObject["file"])), "outcome" to "replaced", "error" to null, "replacedPath" to null)
        },
        "orgComplianceUpdateWriteFields" to { a -> changes += a[1].jsonObject; obj("set" to null, "outcome" to "unchanged", "error" to null) },
        "orgComplianceRemoveWriteFields" to { _ -> obj("set" to null, "removedPath" to null) },
        "orgComplianceMergePayload" to { a -> obj("documents" to obj(a[0].jsonObject["section"]!!.jsonPrimitive.content to a[0].jsonObject["value"])) },
        "orgCompliancePathLinked" to { _ -> JsonPrimitive(true) },
        "orgComplianceZipFileName" to { _ -> JsonPrimitive("Insurance-and-accreditations-2026-12-11.zip") },
        "ORG_COMPLIANCE_ZIP_MAX_DOCUMENTS" to { _ -> JsonPrimitive(50) },
        "ORG_COMPLIANCE_ZIP_MAX_BYTES" to { _ -> JsonPrimitive(1_000_000) },
        "ORG_COMPLIANCE_ZIP_TOO_LARGE_MESSAGE" to { _ -> JsonPrimitive("Too large.") },
        "orgComplianceZipEntryNames" to { a -> JsonArray((a[0] as JsonArray).map { it.jsonObject["fileName"]!! }) },
        "safeExternalUrl" to { a -> a[0] },
        "orgComplianceShareSelection" to { a -> obj("refs" to (a[1] as JsonArray).map { obj("ref" to it) }, "error" to null) },
        "orgComplianceDocumentRefKey" to { a -> a[0].jsonObject["ref"]!! },
        "orgComplianceShareRequest" to { a -> obj("method" to "POST", "path" to "/${a[0].jsonObject["route"]!!.jsonPrimitive.content}", "body" to a[0]) },
        "orgComplianceShareOutcome" to { a ->
            val body = a[2] as? JsonObject
            if (a[1] == JsonPrimitive(200)) obj("kind" to "ok", "message" to null, "link" to body?.get("link"), "links" to body?.get("links"))
            else obj("kind" to "tryAgain", "message" to "That did not work. Try again.", "link" to null, "links" to null)
        },
        "orgComplianceShareLinksHeading" to { a -> JsonPrimitive("links: ${a[0].jsonPrimitive.content}") },
        "orgComplianceShareLinkRowText" to { _ -> obj("text" to "1 document · Opened 1 time", "title" to "1 document", "detail" to "Opened 1 time", "warning" to null) },
    )

    /** What the website is asked for ("create", "list", "revoke"), the links it has, and whether it answers. */
    private val website = mutableListOf<String>()
    private val shared = mutableListOf<String>()
    private var websiteAnswers = true
    private val address = "https://projectplanner.us/shared/compliance/token-1"

    private val session = Session("u1", "admin@example.test", "org1", "Acme", "Europe/London", "admin", obj("id" to "u1"), obj())
    private val tmp: File = kotlin.io.path.createTempDirectory("compliance-ctl").toFile().apply { deleteOnExit() }

    private val insurance = ComplianceSectionView(
        "insurance", "PI & PL insurance", "help", "empty", "empty body", emptyList(),
        issuerLabel = "Insurer", referenceLabel = "Policy number", coverLabel = "Limit of indemnity",
        documentTypes = listOf(ComplianceDocumentType("public_liability", "Public liability"), ComplianceDocumentType("employers_liability", "Employer’s liability")),
    )
    private val pl = ComplianceEntryView(
        "e1", "insurance", "PL 2026", "Aviva", "P-1", "£10,000,000", "Valid to 31 Mar 2027", "green", true,
        "organizations/org1/compliance/u1_9.pdf", docType = "public_liability", expiresOn = "2027-03-31", coverAmount = "10000000", fileName = "PL.pdf",
    )

    private class Rig(val controller: ComplianceController, val sink: Sink, val store: Store)

    private val redraw = FakeRedraw()

    /** The picker's names `orgComplianceFileName` was asked with. */
    private val namesAsked = mutableListOf<String>()

    private fun TestScope.rig(online: Boolean = true, silent: String? = null): Rig {
        val engine = Engine(answers("onlineOnly").filterKeys { it != silent })
        val sink = Sink()
        val store = Store()
        val gate = OfflineGate(engine)
        val onlineFlow = MutableStateFlow(online)
        val reader = object : DocumentReader {
            override suspend fun serverThenCache(path: String) = DocumentRead.Missing
            override suspend fun serverOnly(path: String) = DocumentRead.Missing
        }
        val editor = ComplianceEditor(engine, FirestoreWriter(engine, sink, PendingWrites()), reader, StorageUploader(engine, store, StandardTestDispatcher(testScheduler)), gate, onlineFlow)
        val counter = AtomicInteger()
        val zipper = ComplianceZipper(
            engine, { path -> "https://files.test/$path" },
            { url, into -> zipped += url; if (downloadsTakeMs > 0) delay(downloadsTakeMs); into.writeText("x${counter.incrementAndGet()}"); DownloadAnswer(200, null) },
            gate, onlineFlow, { File(tmp, "work") }, { File(tmp, "share") }, io = StandardTestDispatcher(testScheduler),
        )
        val sharer = ComplianceSharer(engine, gate, onlineFlow) { request, _ ->
            val route = request.path.drop(1)
            website += route
            // The link is made even when its answer never comes.
            if (route == "create") shared += "link-${shared.size + 1}"
            if (route == "revoke" && websiteAnswers) shared -= request.body!!["id"]!!.jsonPrimitive.content
            if (!websiteAnswers && route != "list") return@ComplianceSharer ComplianceShareAnswer.NONE
            val body = obj(
                "link" to if (route == "create") obj("id" to shared.last(), "url" to address) else null,
                "links" to if (route == "list") shared.map { obj("id" to it, "state" to "active", "documents" to listOf("insurance:e1")) } else null,
            )
            ComplianceShareAnswer(200, body.toString())
        }
        return Rig(ComplianceController(engine, editor, zipper, sharer, session, this, redraw, io = StandardTestDispatcher(testScheduler)), sink, store)
    }

    private fun pick(name: String = "PL.pdf"): PickedComplianceFile {
        val file = File(tmp, "pick-${System.nanoTime()}-$name").apply { writeText("%PDF") }
        return PickedComplianceFile(UploadSource(file, name, "application/pdf", photo = false), name)
    }

    @Test
    fun addOpensWithTheSectionsFirstTypeAndATypeChangeRenamesAnUntouchedName() = runTest {
        val r = rig()
        r.controller.openAdd(insurance, "2026-12-11")
        advanceUntilIdle()
        val form = r.controller.ui.value.form!!
        assertEquals("public_liability", form.docType)
        assertEquals("Public liability", form.title)
        assertFalse(form.hasExpiry)
        assertEquals("day 2026-12-11", form.expiryText)
        r.controller.edit { it.copy(docType = "employers_liability") }
        assertEquals("Employer’s liability", r.controller.ui.value.form!!.title)
        r.controller.edit { it.copy(title = "Mine", titleTouched = true) }
        r.controller.edit { it.copy(docType = "public_liability") }
        assertEquals("Mine", r.controller.ui.value.form!!.title)
    }

    @Test
    fun whileSavingTheFormCanStillBeEditedAsOnIos() = runTest {
        val r = rig()
        r.controller.openAdd(insurance, "2026-12-11")
        advanceUntilIdle()
        r.controller.save()
        assertTrue(r.controller.ui.value.form!!.saving)
        r.controller.edit { it.copy(hasExpiry = true) }
        assertTrue(r.controller.ui.value.form!!.hasExpiry)
        assertTrue(r.controller.ui.value.form!!.saving)
        advanceUntilIdle()
        val form = r.controller.ui.value.form!!
        assertEquals(ComplianceProblem.ChooseFile, form.problem)
        assertTrue(form.hasExpiry)
        assertFalse(form.saving)
    }

    /** Known issue #815: the page closed with its form open. What was typed goes; a save on its way does not. */
    @Test
    fun oncePageClosesItsFormGoesUnlessItIsBeingSaved() = runTest {
        val r = rig()
        r.controller.openAdd(insurance, "2026-12-11")
        advanceUntilIdle()
        val left = pick()
        r.controller.pick(left)
        advanceUntilIdle()
        r.controller.pageClosed()
        advanceUntilIdle()
        assertNull(r.controller.ui.value.form)
        assertFalse("the app's copy is gone", left.source.file.exists())
        r.store.gate = kotlinx.coroutines.CompletableDeferred()
        r.controller.openAdd(insurance, "2026-12-11")
        r.controller.pick(pick())
        advanceUntilIdle()
        r.controller.save()
        runCurrent()
        r.controller.pageClosed()
        assertTrue("the upload goes on", r.controller.ui.value.form!!.saving)
        r.store.gate!!.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf(true), r.store.present)
        assertEquals("saved once", listOf("organizations/org1/compliance/u1_1.pdf"), r.store.puts)
        assertNull("and its form closed", r.controller.ui.value.form)
    }

    @Test
    fun editOpensWithTheStoredValues() = runTest {
        val r = rig()
        r.controller.openEdit(insurance, pl, "2026-12-11")
        advanceUntilIdle()
        val form = r.controller.ui.value.form!!
        assertEquals("PL 2026", form.title)
        assertEquals("10000000", form.cover)
        assertTrue(form.hasExpiry)
        assertEquals("2027-03-31", form.expiresOn)
        assertEquals("2027-03-31", form.details().expiresOn)
        assertFalse(form.mode.needsFile)
    }

    /** Known issue #1593: a save says how the form opened the document, so what another admin changed meanwhile is not put back. */
    @Test
    fun editAndReplaceSaySaveOnlyWhatWasChangedOnTheForm() = runTest {
        val r = rig()
        r.controller.openEdit(insurance, pl, "2026-12-11")
        r.controller.edit { it.copy(title = "PL 2027") }
        r.controller.save()
        advanceUntilIdle()
        r.controller.openReplace(insurance, pl, "2026-12-11")
        r.controller.edit { it.copy(title = "PL 2028") }
        r.controller.pick(pick(), r.controller.pickStarted()!!)
        advanceUntilIdle()
        r.controller.save()
        advanceUntilIdle()
        val asOpened = obj("docType" to "public_liability", "title" to "PL 2026", "issuer" to "Aviva", "reference" to "P-1", "coverAmount" to "10000000", "expiresOn" to "2027-03-31")
        assertEquals(listOf<JsonElement?>(asOpened, asOpened), changes.map { it["opened"] })
        assertEquals(listOf("PL 2027", "PL 2028"), changes.map { it["details"]!!.jsonObject["title"]!!.jsonPrimitive.content })
    }

    @Test
    fun theRulebooksFormCheckThenChooseAFileComeBeforeAnyUpload() = runTest {
        val r = rig()
        r.controller.openAdd(insurance, "2026-12-11")
        validation = "Enter a name."
        r.controller.save()
        advanceUntilIdle()
        assertEquals(ComplianceProblem.Words("Enter a name."), r.controller.ui.value.form!!.problem)
        validation = null
        r.controller.save()
        advanceUntilIdle()
        assertEquals(ComplianceProblem.ChooseFile, r.controller.ui.value.form!!.problem)
        assertTrue(r.store.puts.isEmpty())
        assertEquals(0, r.sink.transactions)
    }

    @Test
    fun aRefusedPickShowsTheRulebooksWordsAndIsDeleted() = runTest {
        val r = rig()
        r.controller.openAdd(insurance, "2026-12-11")
        val bad = pick("virus.exe")
        r.controller.pick(bad)
        advanceUntilIdle()
        assertEquals(ComplianceProblem.Words("Use a photo or a PDF."), r.controller.ui.value.form!!.problem)
        assertNull(r.controller.ui.value.form!!.file)
        assertFalse(bad.source.file.exists())
    }

    /** "Change file", then Save before the new one had been copied: the file picked first was saved and the new one lost. */
    @Test
    fun saveWaitsForAFileStillBeingCopied() = runTest {
        val r = rig()
        r.controller.openAdd(insurance, "2026-12-11")
        val first = pick("first.pdf")
        r.controller.pick(first, r.controller.pickStarted()!!)
        advanceUntilIdle()
        assertFalse(r.controller.ui.value.form!!.reading)
        val form = r.controller.pickStarted()!!
        assertFalse(r.controller.ui.value.form!!.mayPressSave)
        r.controller.save()
        advanceUntilIdle()
        assertTrue("nothing was sent", r.store.puts.isEmpty())
        val second = pick("second.pdf")
        r.controller.pick(second, form)
        advanceUntilIdle()
        assertEquals(second, r.controller.ui.value.form!!.file)
        assertTrue(r.controller.ui.value.form!!.mayPressSave)
        r.controller.pickFailed(ComplianceProblem.ChooseFile, r.controller.pickStarted()!!)
        assertTrue("a refused one is waited for no longer", r.controller.ui.value.form!!.mayPressSave)
    }

    /** A file that never comes held Save until Cancel, and all that was typed went with it: "Change file" takes its place. */
    @Test
    fun anotherFileTakesThePlaceOfOneThatNeverComes() = runTest {
        val r = rig()
        r.controller.openAdd(insurance, "2026-12-11")
        r.controller.edit { it.copy(issuer = "Aviva") }
        val stuck = r.controller.pickStarted()!!
        val second = pick("second.pdf")
        r.controller.pick(second, r.controller.pickStarted()!!)
        advanceUntilIdle()
        val form = r.controller.ui.value.form!!
        assertTrue("Save waits for the second alone", form.mayPressSave)
        assertEquals("Aviva", form.issuer)

        // The first does come after all: the one picked last stays.
        val late = pick("late.pdf")
        r.controller.pick(late, stuck)
        r.controller.pickFailed(ComplianceProblem.ChooseFile, stuck)
        advanceUntilIdle()
        assertEquals(second, r.controller.ui.value.form!!.file)
        assertNull(r.controller.ui.value.form!!.problem)
        assertFalse("and its copy is gone", late.source.file.exists())
    }

    /** Known issue #1131: one no longer waited for is let go at once. Failed before: it used a slow line beside the next one until it had come. */
    @Test
    fun aFileReplacedOrClosedOnItsWayIsLetGo() = runTest {
        for (slow in listOf("name", "copy")) {
            val r = rig()
            val letGo = mutableListOf<String>()
            /** Answers [what] unless that is the slow one, which never does. */
            suspend fun <T> say(what: String, answer: T): T = if (what != slow) answer else try { awaitCancellation() } finally { letGo += what }
            fun bring(file: PickedComplianceFile, slowly: Boolean) {
                val form = r.controller.pickStarted()!!
                val facts = PickedFacts(file.name, null, "application/pdf")
                launch {
                    r.controller.bring(form, "Unreadable", facts = { if (slowly) say("name", facts) else facts }) { if (slowly) say("copy", file.source.file) else file.source.file }
                }
            }
            r.controller.openAdd(insurance, "2026-12-11")
            bring(pick("stuck.pdf"), slowly = true)
            advanceTimeBy(60_000)
            assertEquals("waited for while the form has no other", emptyList<String>(), letGo)
            val second = pick("second.pdf")
            bring(second, slowly = false)
            advanceTimeBy(1_000)
            assertEquals(listOf(slow), letGo)
            assertEquals(second.source.file, r.controller.ui.value.form!!.file!!.source.file)
            assertNull("nothing is said of it", r.controller.ui.value.form!!.problem)

            bring(pick("stuck too.pdf"), slowly = true)
            advanceTimeBy(1_000)
            r.controller.closeForm()
            advanceTimeBy(1_000)
            assertEquals("nor once the form has closed", listOf(slow, slow), letGo)
        }
    }

    /** Cancelled while its file was still being copied, then another document's form: the file is not that one's. */
    @Test
    fun aFileCopiedForAClosedFormNeverReachesTheNextOne() = runTest {
        val r = rig()
        assertNull("no form, no pick", r.controller.pickStarted())
        r.controller.openAdd(insurance, "2026-12-11")
        val form = r.controller.pickStarted()!!
        r.controller.closeForm()
        r.controller.openReplace(insurance, pl, "2026-12-11")
        val late = pick("late.pdf")
        r.controller.pick(late, form)
        r.controller.pickFailed(ComplianceProblem.ChooseFile, form)
        advanceUntilIdle()
        assertNull(r.controller.ui.value.form!!.file)
        assertNull(r.controller.ui.value.form!!.problem)
        assertFalse("and its copy is gone", late.source.file.exists())
    }

    /** A photo with the place it was taken goes up without it, a HEIC's too; one the phone can't read is refused and deleted. */
    @Test
    fun aPhotoWhoseLocationCannotBeRemovedIsRefusedAndDeleted() = runTest {
        for (name in listOf("PL.heic", "PL.jpg", "")) {
            val r = rig()
            if (name == "PL.jpg") r.controller.openReplace(insurance, pl, "2026-12-11") else r.controller.openAdd(insurance, "2026-12-11")
            redraw.unreadable = { true }
            val type = "image/heic".takeIf { name.isEmpty() }
            val broken = photoWithPlace(name, type).let { PickedComplianceFile(it.copy(fileName = name.ifEmpty { ".heic" }), name) }
            r.controller.pick(broken)
            advanceUntilIdle()
            assertEquals(ComplianceProblem.PhotoUnreadable, r.controller.ui.value.form!!.problem)
            assertNull(r.controller.ui.value.form!!.file)
            assertFalse(broken.source.file.exists())

            redraw.unreadable = { false }
            val photo = photoWithPlace(name, type).let { PickedComplianceFile(it.copy(fileName = name.ifEmpty { ".heic" }), name) }
            r.controller.pick(photo)
            advanceUntilIdle()
            assertNull(r.controller.ui.value.form!!.problem)
            assertEquals("the name the picker gave, on the form and to the rulebook", name, r.controller.ui.value.form!!.file!!.name)
            assertEquals(name.ifEmpty { "photo.heic" }.replace(".heic", ".jpg"), r.controller.ui.value.form!!.file!!.source.fileName)
            r.controller.save()
            advanceUntilIdle()
            assertNull(r.controller.ui.value.form)
            assertFalse(PLACE in r.store.bytes.single())
            assertEquals(name, namesAsked.last())
            assertFalse("nothing is left on the phone", photo.source.file.exists() || redraw.of(photo.source).exists())
        }
    }

    @Test
    fun aPdfIsKeptAsItIs() = runTest {
        val r = rig()
        r.controller.openAdd(insurance, "2026-12-11")
        val file = pick()
        r.controller.pick(file)
        advanceUntilIdle()
        assertEquals(file, r.controller.ui.value.form!!.file)
        assertNull(r.controller.ui.value.form!!.problem)
        assertTrue(file.source.file.exists() && redraw.asked.isEmpty())
    }

    @Test
    fun aSavedUploadClosesTheFormAndDeletesThePick() = runTest {
        val r = rig()
        r.controller.openAdd(insurance, "2026-12-11")
        val file = pick()
        r.controller.pick(file)
        advanceUntilIdle()
        r.controller.save()
        advanceUntilIdle()
        assertNull(r.controller.ui.value.form)
        assertEquals(listOf("organizations/org1/compliance/u1_1.pdf"), r.store.puts)
        assertEquals(1, r.sink.transactions)
        assertFalse(file.source.file.exists())
    }

    /**
     * Known issue #138, now reachable as Choose file works while saving (owner decision 14 Dec, Q-compliance, match the
     * iPhone: `InsuranceAccreditationsView.swift:527` is never disabled). iOS's save takes its own copy of the picked
     * file when Save is pressed (`save(details, file)`, :627, a value); a pick during the save only replaces the form's
     * `file` (:606), never what the save is sending, and a saved form closes with the newer pick (`dismiss()`, :632).
     * Here: a file picked while the save uploads never deletes the file being uploaded; once saved, both are deleted.
     */
    @Test
    fun aPickDuringSaveNeverDeletesTheFileBeingUploadedAsOnIos() = runTest {
        val r = rig()
        r.store.gate = kotlinx.coroutines.CompletableDeferred()
        r.controller.openAdd(insurance, "2026-12-11")
        val first = pick()
        r.controller.pick(first)
        advanceUntilIdle()
        r.controller.save()
        runCurrent()
        assertTrue("held mid-upload", r.controller.ui.value.form!!.saving)
        val second = pick("PL-2027.pdf")
        r.controller.pick(second)
        runCurrent()
        assertEquals("the newer pick shows in the form, as iOS", second, r.controller.ui.value.form!!.file)
        assertTrue("the file being uploaded is still there", first.source.file.exists())
        r.store.gate!!.complete(Unit)
        advanceUntilIdle()
        assertEquals("the upload sent its file", listOf(true), r.store.present)
        assertEquals(listOf("organizations/org1/compliance/u1_1.pdf"), r.store.puts)
        assertNull("saved: the form closes", r.controller.ui.value.form)
        assertFalse("the uploaded copy is deleted", first.source.file.exists())
        assertFalse("the newer pick closes with the form, as iOS", second.source.file.exists())
    }

    /**
     * As iOS (`submit()`, :629–630): a failed save keeps the form open with the newer pick for the next Save; the
     * file the failed save tried is no longer in the form, so it is deleted.
     */
    @Test
    fun aFailedSaveKeepsTheNewerPickAndDeletesTheOneItTried() = runTest {
        val r = rig()
        r.store.gate = kotlinx.coroutines.CompletableDeferred()
        r.store.fail = true
        r.controller.openAdd(insurance, "2026-12-11")
        val first = pick()
        r.controller.pick(first)
        advanceUntilIdle()
        r.controller.save()
        runCurrent()
        val second = pick("PL-2027.pdf")
        r.controller.pick(second)
        runCurrent()
        r.store.gate!!.complete(Unit)
        advanceUntilIdle()
        assertEquals("the upload had its file", listOf(true), r.store.present)
        val form = r.controller.ui.value.form!!
        assertFalse(form.saving)
        assertTrue(form.problem is ComplianceProblem.SaveFailed)
        assertEquals(second, form.file)
        assertTrue(second.source.file.exists())
        assertFalse(first.source.file.exists())
        // With the page closed the app says it, once: the form, opened again, does not.
        assertTrue(r.controller.failed.value != null)
        r.controller.failedTold()
        assertNull(r.controller.failed.value)
        assertEquals(form.copy(problem = null), r.controller.ui.value.form)
    }

    @Test
    fun offlineGreysEveryChangeWithTheRulebooksWords() = runTest {
        val r = rig(online = false)
        r.controller.refreshGate()
        advanceUntilIdle()
        val ui = r.controller.ui.value
        assertEquals("Connect to the internet to change this", ui.saveOffline)
        assertEquals("Connect to the internet to change this", ui.zipOffline)
        assertEquals("Connect to the internet to change this", ui.shareOffline)
        assertFalse(ui.mayShare)
        assertFalse(ui.mayChange)
        assertFalse(ui.mayZip)
    }

    @Test
    fun removeWaitsForItsConfirm() = runTest {
        val r = rig()
        r.controller.askRemove(pl)
        assertEquals(pl, r.controller.ui.value.removing)
        r.controller.cancelRemove()
        advanceUntilIdle()
        assertEquals(0, r.sink.transactions)
        r.controller.askRemove(pl)
        r.controller.confirmRemove()
        advanceUntilIdle()
        assertNull(r.controller.ui.value.removing)
        assertNull(r.controller.ui.value.problem)
        assertEquals(1, r.sink.transactions)
    }

    @Test
    fun theZipTakesTheTickedDocumentsInPageOrder() = runTest {
        val r = rig()
        val other = pl.copy(id = "e2", path = "organizations/org1/compliance/u1_8.pdf", fileName = "EL.pdf")
        val page = us.projectplanner.android.data.CompliancePage(
            "t", "s", "h", true, "no", "View", us.projectplanner.android.data.ComplianceCounts(2, 0, 0, 0), "", listOf(insurance.copy(entries = listOf(pl, other))),
            todayKey = "2026-12-11",
        )
        r.controller.toggle(other)
        r.controller.toggle(pl)
        assertEquals(listOf(pl, other), r.controller.chosen(page))
        r.controller.downloadZip(page)
        advanceUntilIdle()
        val ui = r.controller.ui.value
        assertFalse(ui.zipping)
        assertEquals("Insurance-and-accreditations-2026-12-11.zip", ui.zip!!.name)
        assertEquals(listOf("https://files.test/${pl.path}", "https://files.test/${other.path}"), zipped)
        r.controller.zipShared()
        assertNull(r.controller.ui.value.zip)
    }

    /** No space left on the phone: about the zip, never "This document could not be saved". */
    @Test
    fun aZipThatCannotBeWrittenIsSaidOfTheZip() = runTest {
        val r = rig()
        File(tmp, "share").writeText("a file where the folder should be")
        r.controller.toggle(pl)
        r.controller.downloadZip(onePage)
        advanceUntilIdle()
        assertEquals(ComplianceProblem.ZipFailed, r.controller.ui.value.problem)
        assertFalse(r.controller.ui.value.zipping)
    }

    /** Known issue #1547: big files on a weak signal take as long as they need, so leaving the page stops them. */
    @Test
    fun closingThePageStopsAZipOnItsWay() = runTest {
        val r = rig()
        downloadsTakeMs = 60 * 60_000L
        r.controller.toggle(pl)
        r.controller.downloadZip(onePage)
        advanceTimeBy(5_000)
        assertTrue(r.controller.ui.value.zipping)
        r.controller.pageClosed()
        assertFalse(r.controller.ui.value.zipping)
        advanceUntilIdle()
        assertNull("no share sheet over another page", r.controller.ui.value.zip)
        assertTrue("it did not go on for the hour", testScheduler.currentTime < 60_000L)
        // Nothing of it is in the way when the page is opened again.
        downloadsTakeMs = 0
        r.controller.toggle(pl)
        r.controller.downloadZip(onePage)
        advanceUntilIdle()
        assertEquals("Insurance-and-accreditations-2026-12-11.zip", r.controller.ui.value.zip!!.name)
    }

    /** Known issue #1860: the line of a View that failed stood over every later one, so why a zip or a Remove failed was never said. */
    @Test
    fun whatWentWrongLastIsWhatThePageSays() = runTest {
        val r = rig()
        r.controller.view(pl) { throw FileLinkUnreachable() }
        assertEquals(pl.path, r.controller.ui.value.opening)
        advanceUntilIdle()
        assertEquals(ComplianceProblem.FileNoConnection, r.controller.ui.value.problem)
        assertNull(r.controller.ui.value.opening)
        File(tmp, "share").writeText("a file where the folder should be")
        r.controller.toggle(pl)
        r.controller.downloadZip(onePage)
        advanceUntilIdle()
        assertEquals(ComplianceProblem.ZipFailed, r.controller.ui.value.problem)
        // And the other way round: the next View starts without the zip's line, and says its own.
        r.controller.view(pl) { path -> "https://files.test/$path" }
        assertNull(r.controller.ui.value.problem)
        advanceUntilIdle()
        assertEquals("https://files.test/${pl.path}", r.controller.ui.value.fileLink)
        r.controller.linkHandled(opened = false)
        assertNull("opened once", r.controller.ui.value.fileLink)
        assertEquals(ComplianceProblem.FileCannotOpen, r.controller.ui.value.problem)
    }

    /** Known issue #1860: left while its link was on the way, the document opened by itself at the next visit, under the old red line. */
    @Test
    fun closingThePageStopsAViewOnItsWayAndTakesItsLine() = runTest {
        val r = rig()
        r.controller.view(pl) { path -> delay(10_000); "https://files.test/$path" }
        advanceTimeBy(1_000)
        assertEquals(pl.path, r.controller.ui.value.opening)
        r.controller.pageClosed()
        assertNull(r.controller.ui.value.opening)
        advanceUntilIdle()
        assertNull("nothing opens by itself", r.controller.ui.value.fileLink)
        r.controller.view(pl) { error("no such file") }
        advanceUntilIdle()
        assertEquals(ComplianceProblem.FileCannotOpen, r.controller.ui.value.problem)
        r.controller.pageClosed()
        assertNull("the next visit starts without it", r.controller.ui.value.problem)
    }

    private val onePage = us.projectplanner.android.data.CompliancePage(
        "t", "s", "h", true, "no", "View", us.projectplanner.android.data.ComplianceCounts(1, 0, 0, 0), "", listOf(insurance.copy(entries = listOf(pl))),
        todayKey = "2026-12-11",
    )

    @Test
    fun aShareLinkIsMadeListedAndTurnedOff() = runTest {
        val r = rig()
        r.controller.createLink(onePage)
        advanceUntilIdle()
        assertEquals("nothing is ticked", emptyList<String>(), website)
        r.controller.toggle(pl)
        r.controller.createLink(onePage)
        assertTrue(r.controller.ui.value.sharing)
        assertFalse("the zip waits, as on iOS", r.controller.ui.value.mayZip)
        r.controller.createLink(onePage)
        advanceUntilIdle()
        val made = r.controller.ui.value
        assertEquals("a second tap makes no second link", listOf("create", "list"), website)
        assertEquals(ComplianceShareLink("link-1", address), made.createdLink)
        assertEquals(listOf(ComplianceShareLinkRow("link-1", ComplianceShareLinkLine("1 document", "Opened 1 time", null))), made.links)
        assertEquals("links: 1", made.linksHeading)
        assertFalse(made.sharing)
        assertEquals("the ticks stay, as on iOS", setOf("insurance:e1"), made.selected)
        r.controller.turnOffLink(made.links.single())
        advanceUntilIdle()
        assertEquals(listOf("create", "list", "revoke", "list"), website)
        assertNull("its address goes with it", r.controller.ui.value.createdLink)
        assertTrue(r.controller.ui.value.links.isEmpty())
        assertEquals("links: 0", r.controller.ui.value.linksHeading)
    }

    /** No clear answer is never said to be a link; one that was made all the same is in the list, to turn off. */
    @Test
    fun withoutAClearAnswerNoLinkIsShownAndTheListIsReadAgain() = runTest {
        val r = rig()
        websiteAnswers = false
        r.controller.toggle(pl)
        r.controller.createLink(onePage)
        advanceUntilIdle()
        val ui = r.controller.ui.value
        assertNull(ui.createdLink)
        assertEquals(ComplianceProblem.Words("That did not work. Try again."), ui.problem)
        val said: LateReason = LateReason.Words("That did not work. Try again.")
        assertEquals("said over the app when the page has closed", said, r.controller.failed.value)
        assertEquals(listOf("create", "list"), website)
        assertEquals(listOf("link-1"), ui.links.map { it.id })
        r.controller.turnOffLink(ui.links.single())
        advanceUntilIdle()
        val after = r.controller.ui.value
        assertEquals("not said to be off", listOf("link-1"), after.links.map { it.id })
        assertEquals(ComplianceProblem.Words("That did not work. Try again."), after.linksProblem)
        assertEquals(said, r.controller.failed.value)
        assertFalse(after.sharing)
        assertEquals("the list is read again: it may be off", listOf("create", "list", "revoke", "list"), website)
        shared.clear()
        r.controller.turnOffLink(after.links.single())
        advanceUntilIdle()
        assertTrue("the website had turned it off", r.controller.ui.value.links.isEmpty())
        assertNull(r.controller.failed.value)
        assertNull(r.controller.ui.value.linksProblem)
    }

    /** 1.187.0: the heading over the links is the rulebook's; without one the list is not shown with words of Android's own. */
    @Test
    fun withoutTheHeadingsWordsTheLinksSayTheRulesDidNotLoad() = runTest {
        val r = rig(silent = "orgComplianceShareLinksHeading")
        shared += "link-1"
        r.controller.loadLinks()
        advanceUntilIdle()
        assertEquals(ComplianceProblem.RulesUnavailable, r.controller.ui.value.linksProblem)
        assertFalse(r.controller.ui.value.linksRead)
    }

    /** Offline nothing is asked; the page closed keeps no address (iOS: the view's own state). */
    @Test
    fun offlineNoLinkIsAskedForAndTheClosedPageForgetsIt() = runTest {
        val away = rig(online = false)
        away.controller.loadLinks()
        away.controller.toggle(pl)
        away.controller.createLink(onePage)
        advanceUntilIdle()
        assertEquals(emptyList<String>(), website)
        assertEquals("not read is not none", ComplianceProblem.Words("Connect to the internet to change this"), away.controller.ui.value.linksProblem)
        assertFalse(away.controller.ui.value.linksRead)
        assertNull("no number is guessed", away.controller.ui.value.linksHeading)
        assertEquals(ComplianceProblem.Words("Connect to the internet to change this"), away.controller.ui.value.problem)

        val r = rig()
        r.controller.toggle(pl)
        r.controller.createLink(onePage)
        advanceUntilIdle()
        r.controller.pageClosed()
        assertNull(r.controller.ui.value.createdLink)
        assertTrue(r.controller.ui.value.links.isEmpty())
        r.controller.toggle(pl)
        r.controller.createLink(onePage)
        r.controller.pageClosed()
        advanceUntilIdle()
        assertNull("an address that comes after the page closed waits for nobody", r.controller.ui.value.createdLink)
    }

    /** Known issue #810: Android closed the app behind the file picker, or later. */
    @Test
    fun theFormComesBackWithWhatItWasOpenedOnAndItsFile() = runTest {
        val r = rig()
        assertNull("no form", r.controller.filled())
        val file = pick()
        r.controller.openReplace(insurance.copy(entries = listOf(pl)), pl, "2026-12-11")
        r.controller.edit { it.copy(title = "PL 2027", issuer = "Zurich", reference = "P-2", cover = "5000000", expiresOn = "2028-03-31") }
        r.controller.pick(file)
        advanceUntilIdle()
        val kept = r.controller.filled()!!

        val back = rig()
        back.controller.reopen(kept)
        advanceUntilIdle()
        assertEquals("as it was, the day in words too", r.controller.ui.value.form, back.controller.ui.value.form)
        assertEquals("day 2028-03-31", back.controller.ui.value.form!!.expiryText)
        back.controller.save()
        assertNull("not while it is saved", back.controller.filled())
        advanceUntilIdle()

        val open = rig()
        open.controller.openAdd(insurance, "2026-12-11")
        open.controller.reopen(kept)
        assertEquals("an open form stays", "Public liability", open.controller.ui.value.form!!.title)

        // The copy is gone from the phone: what was typed is still there.
        file.source.file.delete()
        val without = rig()
        val gone = ComplianceProblem.Words("This file could not be read.")
        without.controller.reopen(kept, gone)
        advanceUntilIdle()
        assertEquals(r.controller.ui.value.form!!.copy(file = null, problem = gone), without.controller.ui.value.form)
    }

    /** Known issue #792: whether the page may save, asked again on a Try again while the rulebook had no answer. */
    @Test
    fun tryAgainAsksWhetherItMaySaveAgain() = runTest {
        val retries = ReadRetries()
        val r = rig()
        tableAnswers = false
        backgroundScope.launch { r.controller.watchGate(MutableStateFlow(true), retries.asked) }
        runCurrent()
        assertTrue(r.controller.ui.value.gateUnavailable)
        tableAnswers = true
        retries.askAndWait()
        runCurrent()
        assertFalse(r.controller.ui.value.gateUnavailable)
    }
}
