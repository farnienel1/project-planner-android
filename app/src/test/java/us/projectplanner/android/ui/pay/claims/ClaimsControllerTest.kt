package us.projectplanner.android.ui.pay.claims

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.DocumentRead
import us.projectplanner.android.data.DocumentReader
import us.projectplanner.android.data.ObjectStore
import us.projectplanner.android.data.PayeClaimEditor
import us.projectplanner.android.data.PayeClaims
import us.projectplanner.android.data.PendingClaimEvidence
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.StorageUploader
import us.projectplanner.android.data.UploadSource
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
import java.io.File

/**
 * The claim pages' controllers (parity A69) against hand-canned rulebook answers: the reviewer's ✓ / ✕ are planned by
 * `payeClaimReviewWrites` and Approve shows its message; the form offers `priceWorkApproverCandidates`, shows the
 * rulebook's draft error once something is typed, refuses a file with `uploadAllowed`'s words, and closes once saved;
 * a report that cannot be drawn says so and nothing is shared. The real answers: `PayeClaimRulesTest` (emulator).
 */
private const val LOCATION_REFUSED = "This photo's location could not be removed, so it was not added. Try another photo."
private const val NOT_CHECKED = "This file could not be checked. Try again."

@OptIn(ExperimentalCoroutinesApi::class)
class ClaimsControllerTest {
    private class Engine(val answers: Map<String, (JsonArray) -> JsonElement>) : RulebookEngine {
        val asked = mutableListOf<String>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
            asked += function
            return answers[function]?.let { RuleAnswer.Value(it(args)) } ?: RuleAnswer.NoAnswer("not canned: $function")
        }
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args, false) }
    }

    private class Sink : WriteSink {
        val sets = mutableListOf<Pair<String, Map<String, Any?>>>()
        val batches = mutableListOf<List<SinkOp>>()
        override val serverTimestamp: Any = "SERVER_TIME"
        override val deleteField: Any = "DELETE"
        override fun update(path: String, fields: Map<String, Any?>, onComplete: (Throwable?) -> Unit) = onComplete(null)
        /** False: the server never answers the claim's write (known issue #128: the form then waits for it). */
        var answerAtOnce = true
        override fun set(path: String, fields: Map<String, Any?>, merge: Boolean, onComplete: (Throwable?) -> Unit) { sets += path to fields; if (answerAtOnce) onComplete(null) }
        override fun runTransaction(body: (TransactionScope) -> Unit, onComplete: (Throwable?) -> Unit) = onComplete(null)
        override fun commitBatch(ops: List<SinkOp>, onComplete: (Throwable?) -> Unit) { batches += ops; onComplete(null) }
        override fun errorCode(error: Throwable): String? = null
    }

    private class Store : ObjectStore {
        val puts = mutableListOf<String>()
        /** Set: an upload waits for it (a save held mid-upload, so the form is saving). */
        var gate: CompletableDeferred<Unit>? = null
        override suspend fun put(path: String, file: File, contentType: String) { gate?.await(); puts += path }
        override suspend fun delete(path: String) = Unit
    }

    private fun obj(vararg pairs: Pair<String, JsonElement>) = JsonObject(mapOf(*pairs))
    private fun s(v: String) = JsonPrimitive(v)

    private val session = Session("u1", "pat@example.test", "org1", "Acme", "Europe/London", "operative", obj("id" to s("u1")), obj())
    private val item = obj("id" to s("i1"), "userId" to s("u2"), "evidence" to JsonArray(emptyList()))
    private val claims = PayeClaims(
        "Sam", true, true, emptyList(), "£10.00", "1 Dec – 24 Dec",
        items = listOf(item), personIds = listOf("u2"), subject = obj("id" to s("u2")),
        approverRoster = listOf(obj("id" to s("u1"), "name" to s("Pat Paye"))), currency = "GBP", defaultDay = "2026-12-11",
    )

    private fun answers(extra: Map<String, (JsonArray) -> JsonElement> = emptyMap()): Map<String, (JsonArray) -> JsonElement> = mapOf<String, (JsonArray) -> JsonElement>(
        "syncWriteAllowed" to { _ -> JsonPrimitive(true) },
        "writeMetadataFields" to { a -> obj("updatedBy" to a[0], "updatedFrom" to a[1]) },
        "offlineAvailability" to { _ -> s("onlineOnly") },
        "OFFLINE_ONLINE_ONLY_MESSAGE" to { _ -> s("Connect to the internet to change this") },
        "PAYE_CLAIM_REVIEWS_COLLECTION" to { _ -> s("payeClaimReviews") },
        "PAYE_CLAIM_REPORTS_COLLECTION" to { _ -> s("payeClaimReports") },
        "payeClaimReviewWrites" to { a ->
            val ids = a[0].jsonObject["items"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content }
            val decisions = JsonObject(a[0].jsonObject["decisions"]!!.jsonObject.filterKeys { it in ids })
            obj(
                "writes" to JsonArray(decisions.map { (id, d) -> obj("docId" to s("priceWork_$id"), "fields" to obj("itemId" to s(id), "decision" to d)) }),
                "outcomes" to JsonObject(decisions.mapValues { s("applied") }),
                "message" to s("Approved ${decisions.size} of 1."),
            )
        },
        "payeClaimReviewOutcomeLabel" to { _ -> JsonNull },
        "priceWorkApproverCandidates" to { _ -> JsonArray(listOf(obj("id" to s("m1"), "name" to s("Man Ager"), "level" to s("manager")))) },
        "PAYE_CLAIM_EVIDENCE_MAX" to { _ -> JsonPrimitive(20) },
        "priceWorkValidationError" to { a -> if (a[0].jsonObject["title"]!!.jsonPrimitive.content.isEmpty()) s("Enter a name.") else JsonNull },
        "formatPayePayrunDay" to { a -> s("day ${a[0].jsonPrimitive.content}") },
        "UPLOAD_HEAD_BYTES" to { _ -> JsonPrimitive(4) },
        "detectUploadContentType" to { _ -> JsonNull },
        "uploadAllowed" to { _ -> obj("allowed" to JsonPrimitive(false), "reason" to s("type"), "message" to s("Use a photo or a PDF.")) },
        "payeClaimReportSnapshot" to { a -> obj("userId" to a[0].jsonObject["userId"]!!, "generatedBy" to s("u1")) },
        "parsePayeClaimReportDocument" to { a -> obj("id" to a[0], "generatedBy" to s("u1")) },
        "rosterPersonName" to { a -> a[0].jsonObject["name"] ?: s("") },
    ) + extra

    private fun editor(engine: RulebookEngine, sink: Sink, store: Store = Store(), online: Boolean = true, afterwards: CoroutineScope? = null) =
        if (afterwards == null) editorWith(engine, sink, store, online) else editorWith(engine, sink, store, online, afterwards)

    private fun editorWith(engine: RulebookEngine, sink: Sink, store: Store, online: Boolean, afterwards: CoroutineScope) = PayeClaimEditor(
        engine, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000),
        object : DocumentReader {
            override suspend fun serverThenCache(path: String): DocumentRead = DocumentRead.Missing
            override suspend fun serverOnly(path: String): DocumentRead = DocumentRead.Found(mapOf("generatedBy" to "u1"), false)
        },
        StorageUploader(engine, store, Dispatchers.Unconfined), OfflineGate(engine), MutableStateFlow(online), nowMs = { 1L }, newId = { "r1" },
        afterwards = afterwards,
    )

    private fun editorWith(engine: RulebookEngine, sink: Sink, store: Store, online: Boolean) = PayeClaimEditor(
        engine, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000),
        object : DocumentReader {
            override suspend fun serverThenCache(path: String): DocumentRead = DocumentRead.Missing
            override suspend fun serverOnly(path: String): DocumentRead = DocumentRead.Found(mapOf("generatedBy" to "u1"), false)
        },
        StorageUploader(engine, store, Dispatchers.Unconfined), OfflineGate(engine), MutableStateFlow(online), nowMs = { 1L }, newId = { "r1" },
    )

    private fun TestScope.claimsController(engine: Engine, sink: Sink, pdf: ClaimPdfMaker = ClaimPdfMaker { _, _, _ -> null }, online: Boolean = true) =
        ClaimsController(engine, editor(engine, sink, online = online), session, this, pdf)

    @Test
    fun tickingPlansTheReviewAndApproveSavesItWithTheRulebooksMessage() = runTest {
        val engine = Engine(answers())
        val sink = Sink()
        val c = claimsController(engine, sink)
        assertTrue(!c.ui.value.canApprove)
        c.decide(claims, "i1", "approved")
        advanceUntilIdle()
        assertTrue(c.ui.value.canApprove)
        c.approve(claims)
        advanceUntilIdle()
        assertEquals(ClaimNotice.Text("Approved 1 of 1."), c.ui.value.notice)
        assertEquals("organizations/org1/payeClaimReviews/priceWork_i1", sink.batches.single().single().path)
        assertTrue(c.ui.value.decisions.isEmpty())
    }

    @Test
    fun aReportThatCannotBeDrawnSaysSoAndSharesNothing() = runTest {
        val engine = Engine(answers())
        val sink = Sink()
        val c = claimsController(engine, sink)
        c.generate(claims, "priceWork", "2026-12-01", "2026-12-24", words)
        advanceUntilIdle()
        assertEquals("organizations/org1/payeClaimReports/r1", sink.sets.single().first)
        assertEquals(ClaimNotice.PdfFailed, c.ui.value.notice)
        assertNull(c.ui.value.share)
    }

    @Test
    fun aDrawnReportGoesToTheShareSheet() = runTest {
        val file = File.createTempFile("report", ".pdf").apply { deleteOnExit() }
        var named: String? = "unset"
        val c = claimsController(Engine(answers()), Sink(), ClaimPdfMaker { _, name, _ -> named = name; file })
        c.generate(claims, "priceWork", "2026-12-01", "2026-12-24", words)
        advanceUntilIdle()
        assertEquals(SharedFile(file, "application/pdf"), c.ui.value.share)
        assertEquals("Pat Paye", named)
    }

    @Test
    fun theFormOffersTheRulebooksApproversAndChecksTheDraft() = runTest {
        val engine = Engine(answers())
        val form = ClaimFormController(engine, editor(engine, Sink()), session, this, "priceWork", claims, noStrip, LOCATION_REFUSED, NOT_CHECKED)
        form.open(null)
        advanceUntilIdle()
        val ui = form.ui.value!!
        assertEquals(listOf(Approver("m1", "Man Ager", "manager")), ui.approvers)
        assertEquals("2026-12-11", ui.fields.from)
        assertEquals("day 2026-12-11", ui.fromText)
        assertEquals("Enter a name.", ui.draftError)
        assertNull("not shown until something is typed", ui.shownError)
        form.edit { it.copy(title = "Tiling") }
        advanceUntilIdle()
        assertNull(form.ui.value!!.draftError)
        assertTrue(form.ui.value!!.canSave)
    }

    @Test
    fun aFileTheRulebookRefusesIsNotAddedAndItsWordsShow() = runTest {
        val engine = Engine(answers())
        val form = ClaimFormController(engine, editor(engine, Sink()), session, this, "expense", claims, noStrip, LOCATION_REFUSED, NOT_CHECKED)
        form.open(null)
        advanceUntilIdle()
        val file = File.createTempFile("note", ".txt").apply { deleteOnExit(); writeText("hello") }
        form.addEvidence(PendingClaimEvidence(UploadSource(file, "note.txt", "text/plain", false), "note.txt", "file"))
        advanceUntilIdle()
        assertEquals("Use a photo or a PDF.", form.ui.value!!.evidenceError)
        assertTrue(form.ui.value!!.pending.isEmpty())
    }

    private val words = ClaimWords(
        "Add Price Work", "Generate price work report", "Amount", "Approve", "Edit", "Delete", "Save changes", "Delete this item?",
        "Saving changes sends it back to Needs review.", "They are not notified; the report names them.", "Job number", "Evidence",
        "Photos and PDFs up to 10MB.", "Take photo", "Choose photo", "Add site audit", "Add file", "A frozen copy", "Receipt noted",
        "No evidence", "Up to 20 pieces of evidence.", "Not drawn", "Unreadable", mapOf("admin" to "Admin", "manager" to "Manager"),
    )

    @Test
    fun offlineEveryClaimActionIsBlockedWithTheRulebooksMessage() = runTest {
        val c = claimsController(Engine(answers()), Sink(), online = false)
        c.refreshGates()
        advanceUntilIdle()
        val message = "Connect to the internet to change this"
        assertEquals(mapOf("paye_claims.save" to message, "paye_claims.review" to message, "paye_claims.report" to message), c.ui.value.blocked)
        assertEquals(message, c.ui.value.offlineMessage)
        c.decide(claims, "i1", "approved")
        advanceUntilIdle()
        assertTrue("Approve stays greyed out offline", !c.ui.value.canApprove)
    }

    @Test
    fun approveMakesThePlanAgainFromTheLatestClaims() = runTest {
        val sink = Sink()
        val c = claimsController(Engine(answers()), sink)
        c.decide(claims, "i1", "approved")
        advanceUntilIdle()
        assertTrue(c.ui.value.canApprove)
        // The item was deleted meanwhile: the fresh plan has nothing to write, so nothing is saved.
        val gone = claims.copy(items = emptyList())
        c.claimsChanged(gone)
        advanceUntilIdle()
        assertTrue(!c.ui.value.canApprove)
        c.approve(gone)
        advanceUntilIdle()
        assertTrue(sink.batches.isEmpty())
    }

    private val noStrip: suspend (File, String) -> LocationStrip = { _, _ -> LocationStrip.Clean }

    /** `uploadAllowed` allows everything as the type the bytes say (here always the [type] given). */
    private fun allowedAs(type: String) = answers(
        mapOf(
            "uploadAllowed" to { _ -> obj("allowed" to JsonPrimitive(true), "contentType" to s(type)) },
            "UPLOAD_DIMENSION_HEAD_BYTES" to { _ -> JsonPrimitive(4) },
            "imageDimensionsFromHeader" to { _ -> obj("width" to JsonPrimitive(40), "height" to JsonPrimitive(30)) },
            "photoPrepareRefusal" to { _ -> JsonNull },
        ),
    )

    private fun pick(name: String): File = File.createTempFile("pick", name).apply { deleteOnExit(); writeBytes(byteArrayOf(-1, -40, -1, -32)) }

    @Test
    fun aPhotoWhoseLocationCannotBeRemovedIsRefusedDeletedAndNeverUploaded() = runTest {
        val engine = Engine(allowedAs("image/jpeg"))
        val stripped = mutableListOf<Pair<File, String>>()
        val form = ClaimFormController(engine, editor(engine, Sink()), session, this, "expense", claims, { f, t -> stripped += f to t; LocationStrip.Failed }, LOCATION_REFUSED, NOT_CHECKED)
        form.open(null)
        advanceUntilIdle()
        val file = pick(".jpg")
        form.addEvidence(PendingClaimEvidence(UploadSource(file, "camera.jpg", null, true), "Photo 1", "photo"))
        advanceUntilIdle()
        // Stripped with the type the rulebook read from the bytes.
        assertEquals(listOf(file to "image/jpeg"), stripped)
        assertEquals(LOCATION_REFUSED, form.ui.value!!.evidenceError)
        assertTrue(form.ui.value!!.pending.isEmpty())
        // The pick is deleted off the main thread.
        kotlinx.coroutines.withContext(Dispatchers.Default) { kotlinx.coroutines.withTimeout(5_000) { while (file.exists()) kotlinx.coroutines.delay(10) } }
        assertTrue(!file.exists())
    }

    @Test
    fun aCleanedPhotoAndAHeicThatCannotBeRewrittenAreBothKept() = runTest {
        for ((type, strip) in listOf("image/jpeg" to LocationStrip.Clean, "image/heic" to LocationStrip.NotRewritable)) {
            val engine = Engine(allowedAs(type))
            val form = ClaimFormController(engine, editor(engine, Sink()), session, this, "expense", claims, { _, _ -> strip }, LOCATION_REFUSED, NOT_CHECKED)
            form.open(null)
            advanceUntilIdle()
            form.addEvidence(PendingClaimEvidence(UploadSource(pick(".img"), "photo.img", type, true), "Photo 1", "photo"))
            advanceUntilIdle()
            assertNull(form.ui.value!!.evidenceError)
            assertEquals(1, form.ui.value!!.pending.size)
        }
    }

    @Test
    fun aSiteAuditCopyIsNotStripped() = runTest {
        val engine = Engine(allowedAs("application/pdf"))
        var asked = false
        val form = ClaimFormController(engine, editor(engine, Sink()), session, this, "expense", claims, { _, _ -> asked = true; LocationStrip.Failed }, LOCATION_REFUSED, NOT_CHECKED)
        form.open(null)
        advanceUntilIdle()
        val copy = pick(".pdf")
        form.addEvidence(PendingClaimEvidence(UploadSource(copy, copy.name, "application/pdf", false), "Audit", "personalSiteAudit", obj("id" to s("a1"))))
        advanceUntilIdle()
        assertTrue(!asked)
        assertEquals(1, form.ui.value!!.pending.size)
    }

    @Test
    fun aPickedFileOverTheCapIsRefusedBeforeItIsCopied() = runTest {
        val engine = Engine(answers())
        val form = ClaimFormController(engine, editor(engine, Sink()), session, this, "expense", claims, noStrip, LOCATION_REFUSED, NOT_CHECKED)
        form.open(null)
        advanceUntilIdle()
        assertTrue(!form.mayCopy("big.pdf", "application/pdf", 20_000_000))
        assertEquals("Use a photo or a PDF.", form.ui.value!!.evidenceError)
    }

    /** A price work form with a name typed: the canned draft check then passes and Save is on. */
    private suspend fun TestScope.readyPriceWork(form: ClaimFormController) {
        form.open(null)
        advanceUntilIdle()
        form.edit { it.copy(title = "Tiling") }
        advanceUntilIdle()
        assertTrue("ready to save", form.ui.value!!.canSave)
    }

    /**
     * Owner decision 14 Dec (Q-claim-pick, match the iPhone): Save does not wait for a pick still being copied or
     * checked. iOS adds each pick to the form at once, in the picker's own callback (`ClaimEvidenceEditor.swift:107–109`,
     * :112–114, :117–123, with `pending.append` at :155–158 and :198–201), so it never has a pick in flight; its Save is
     * on whenever the draft passes (`PayeClaimsViews.swift:928`) and uploads the `evidence` copied at Save (:1131). So
     * here a pick still on its way when Save is pressed is not in that save: it joins the form when it lands, and goes
     * with the form when the saved form closes, as iOS's `dismiss()` (:1165) drops a pick added during the save. The
     * pick being uploaded is never deleted before its upload ends.
     */
    @Test
    fun saveDoesNotWaitForAPickStillOnItsWayAsOnIos() = runTest {
        val drafts = mutableListOf<JsonObject>()
        val engine = Engine(
            HashMap(editAnswers()).apply {
                put("payeClaimEvidenceWriteFields") { a -> a[0] }
                put("priceWorkUpdateWriteFields") { a ->
                    val draft = a[0].jsonObject["draft"]!!.jsonObject
                    drafts += draft
                    obj("set" to obj("title" to draft["title"]!!), "remove" to JsonArray(emptyList()))
                }
            },
        )
        val store = Store()
        val late = pick(".pdf")
        val cleaned = CompletableDeferred<Unit>()
        val strip: suspend (File, String) -> LocationStrip = { f, _ -> if (f == late) cleaned.await(); LocationStrip.Clean }
        val form = ClaimFormController(engine, editor(engine, Sink(), store), session, this, "priceWork", claims, strip, LOCATION_REFUSED, NOT_CHECKED)
        form.open(item)
        advanceUntilIdle()
        form.addEvidence(pdfPick())
        advanceUntilIdle()
        val picked = form.ui.value!!.pending.single()
        form.addEvidence(pdfPick(late))
        advanceUntilIdle()
        assertTrue("Save is on while a pick is still on its way, as iOS", form.ui.value!!.canSave)
        form.save()
        advanceUntilIdle()
        assertEquals("one upload: the pick in the form at Save", listOf("organizations/org1/payeClaims/u2/new.pdf"), store.puts)
        val evidence = drafts.single()["evidence"]!!.jsonArray.map { it.jsonObject["path"]!!.jsonPrimitive.content }
        assertEquals("the kept receipt and the pick taken at Save", listOf("organizations/org1/payeClaims/u2/old.pdf", "organizations/org1/payeClaims/u2/new.pdf"), evidence)
        assertTrue("saved", form.ui.value!!.done)
        awaitDeleted(picked.source.file)
        assertTrue("the pick still on its way is untouched", late.exists())
        cleaned.complete(Unit)
        advanceUntilIdle()
        form.close()
        awaitDeleted(late)
    }

    /**
     * As iOS: a pick still on its way at Save lands in the form when the save fails, kept for the next Save (iOS keeps
     * `evidence` when `submit()` fails, `PayeClaimsViews.swift:1134–1138`).
     */
    @Test
    fun aPickOnItsWayAtSaveStaysInTheFormWhenTheSaveFails() = runTest {
        val engine = Engine(HashMap(editAnswers()).apply { put("payeClaimEvidenceWriteFields") { a -> a[0] } })
        val store = Store().apply { gate = CompletableDeferred() }
        val late = pick(".pdf")
        val cleaned = CompletableDeferred<Unit>()
        val strip: suspend (File, String) -> LocationStrip = { f, _ -> if (f == late) cleaned.await(); LocationStrip.Clean }
        val form = ClaimFormController(engine, editor(engine, Sink(), store), session, this, "priceWork", claims, strip, LOCATION_REFUSED, NOT_CHECKED)
        form.open(item)
        advanceUntilIdle()
        form.addEvidence(pdfPick())
        advanceUntilIdle()
        form.addEvidence(pdfPick(late))
        advanceUntilIdle()
        form.save()
        advanceUntilIdle()
        assertTrue("saving without waiting for the pick", form.ui.value!!.saving != null)
        cleaned.complete(Unit)
        advanceUntilIdle()
        assertEquals("the pick joins the form, not the save", 2, form.ui.value!!.pending.size)
        // No `priceWorkUpdateWriteFields` answer: the write has no rules, so the save ends without saving.
        store.gate!!.complete(Unit)
        advanceUntilIdle()
        assertTrue("not saved", !form.ui.value!!.done)
        assertNull(form.ui.value!!.saving)
        assertEquals(2, form.ui.value!!.pending.size)
        assertTrue(late.exists())
    }

    /** The screen's part (moving the camera's file, copying a picked one, drawing an audit copy) keeps Save off too. */
    @Test
    fun saveStaysOffWhileTheScreenPreparesAPick() = runTest {
        val engine = Engine(answers())
        val form = ClaimFormController(engine, editor(engine, Sink()), session, this, "priceWork", claims, noStrip, LOCATION_REFUSED, NOT_CHECKED)
        readyPriceWork(form)
        val copied = CompletableDeferred<Unit>()
        val preparing = launch { form.whileAddingEvidence { copied.await() } }
        advanceUntilIdle()
        assertTrue("Save is off while the pick is copied", !form.ui.value!!.canSave)
        copied.complete(Unit)
        preparing.join()
        advanceUntilIdle()
        assertTrue(form.ui.value!!.canSave)
    }

    /**
     * #179 review (B): an evidence check with no rulebook answer shows on the Evidence card ([ClaimFormUi.evidenceRetry]),
     * never as the form's notice, so it can't replace a waiting-for-the-server note and lift its locks. Try again
     * checks the same pick again.
     */
    @Test
    fun anEvidenceCheckWithNoAnswerShowsOnTheEvidenceCardNotAsTheFormsNotice() = runTest {
        val canned = HashMap(allowedAs("application/pdf")).apply { remove("uploadAllowed") }
        val engine = Engine(canned)
        val form = ClaimFormController(engine, editor(engine, Sink()), session, this, "expense", claims, noStrip, LOCATION_REFUSED, NOT_CHECKED)
        form.open(null)
        advanceUntilIdle()
        val file = pick(".pdf")
        form.addEvidence(PendingClaimEvidence(UploadSource(file, "receipt.pdf", "application/pdf", false), "receipt.pdf", "file"))
        advanceUntilIdle()
        assertNull("the form's notice is left alone", form.ui.value!!.notice)
        val retry = form.ui.value!!.evidenceRetry
        assertTrue("Try again on the Evidence card", retry != null)
        assertTrue(form.ui.value!!.pending.isEmpty())
        assertTrue("the pick is kept for Try again", file.exists())
        canned["uploadAllowed"] = allowedAs("application/pdf").getValue("uploadAllowed")
        retry!!()
        advanceUntilIdle()
        assertNull(form.ui.value!!.evidenceRetry)
        assertEquals(1, form.ui.value!!.pending.size)
    }

    /**
     * #185 review: the check before a picked file is copied had no answer. Nothing was copied, so there is no Try again
     * row: the Evidence card shows iOS's `uploadNoAnswerMessage` words (pick the file again), never the form's notice.
     */
    @Test
    fun aCheckBeforeCopyWithNoAnswerAsksForTheFileAgain() = runTest {
        val engine = Engine(answers() - "uploadAllowed")
        val form = ClaimFormController(engine, editor(engine, Sink()), session, this, "expense", claims, noStrip, LOCATION_REFUSED, NOT_CHECKED)
        form.open(null)
        advanceUntilIdle()
        assertTrue(!form.mayCopy("receipt.pdf", "application/pdf", 2_000))
        assertNull(form.ui.value!!.notice)
        assertEquals(NOT_CHECKED, form.ui.value!!.evidenceError)
        assertNull("no Try again with nothing to retry", form.ui.value!!.evidenceRetry)
    }

    /** The pick's file is deleted off the main thread: waits for it (real time), at most 5 s. */
    private suspend fun awaitDeleted(file: File) {
        kotlinx.coroutines.withContext(Dispatchers.Default) { kotlinx.coroutines.withTimeoutOrNull(5_000) { while (file.exists()) kotlinx.coroutines.delay(10) } }
        assertTrue("$file deleted", !file.exists())
    }

    private fun pdfPick(file: File = pick(".pdf")) = PendingClaimEvidence(UploadSource(file, "receipt.pdf", "application/pdf", false), "receipt.pdf", "file")

    /** #185 review: a pick whose screen work ends after the form closed is deleted, not checked into nothing. */
    @Test
    fun aPickThatArrivesAfterTheFormClosedIsDeleted() = runTest {
        val engine = Engine(allowedAs("application/pdf"))
        val form = ClaimFormController(engine, editor(engine, Sink()), session, this, "expense", claims, noStrip, LOCATION_REFUSED, NOT_CHECKED)
        form.open(null)
        advanceUntilIdle()
        form.close()
        val file = pick(".pdf")
        form.addEvidence(pdfPick(file))
        advanceUntilIdle()
        awaitDeleted(file)
    }

    /**
     * #185 review: a pick whose check is still running when the form closes, and ends once the next form is open, never
     * lands in that next form; its file is deleted.
     */
    @Test
    fun aPickThatArrivesAfterCloseNeverLandsInTheNextForm() = runTest {
        val engine = Engine(allowedAs("application/pdf"))
        val cleaned = CompletableDeferred<Unit>()
        val form = ClaimFormController(engine, editor(engine, Sink()), session, this, "expense", claims, { _, _ -> cleaned.await(); LocationStrip.Clean }, LOCATION_REFUSED, NOT_CHECKED)
        form.open(null)
        advanceUntilIdle()
        val file = pick(".pdf")
        form.addEvidence(pdfPick(file))
        advanceUntilIdle()
        assertEquals("the pick is being cleaned", 1, form.ui.value!!.addingEvidence)
        form.close()
        form.open(null)
        advanceUntilIdle()
        cleaned.complete(Unit)
        advanceUntilIdle()
        assertTrue("the next form starts empty", form.ui.value!!.pending.isEmpty())
        assertEquals(0, form.ui.value!!.addingEvidence)
        awaitDeleted(file)
    }

    /** #185 review: screen work begun before a form opened never changes that form's count (open() starts a new form). */
    @Test
    fun aCountFromBeforeTheFormOpenedNeverTouchesIt() = runTest {
        val engine = Engine(allowedAs("image/jpeg"))
        val cleaned = CompletableDeferred<Unit>()
        val form = ClaimFormController(engine, editor(engine, Sink()), session, this, "priceWork", claims, { _, _ -> cleaned.await(); LocationStrip.Clean }, LOCATION_REFUSED, NOT_CHECKED)
        val earlier = CompletableDeferred<Unit>()
        val before = launch { form.whileAddingEvidence { earlier.await() } }
        advanceUntilIdle()
        readyPriceWork(form)
        form.addEvidence(PendingClaimEvidence(UploadSource(pick(".jpg"), "camera.jpg", null, true), "Photo 1", "photo"))
        advanceUntilIdle()
        assertEquals(1, form.ui.value!!.addingEvidence)
        earlier.complete(Unit)
        before.join()
        advanceUntilIdle()
        assertEquals("the photo is still on its way", 1, form.ui.value!!.addingEvidence)
        assertTrue(!form.ui.value!!.canSave)
        cleaned.complete(Unit)
        advanceUntilIdle()
        assertEquals(0, form.ui.value!!.addingEvidence)
    }

    /** The count goes back down when the screen's work throws or is cancelled, so Save never stays off for good. */
    @Test
    fun theCountGoesBackWhenTheScreensWorkFailsOrIsCancelled() = runTest {
        val engine = Engine(answers())
        val form = ClaimFormController(engine, editor(engine, Sink()), session, this, "priceWork", claims, noStrip, LOCATION_REFUSED, NOT_CHECKED)
        readyPriceWork(form)
        val failed = runCatching { form.whileAddingEvidence { throw java.io.IOException("copy failed") } }
        assertTrue(failed.isFailure)
        advanceUntilIdle()
        assertEquals(0, form.ui.value!!.addingEvidence)
        assertTrue(form.ui.value!!.canSave)
        val copying = launch { form.whileAddingEvidence { awaitCancellation() } }
        advanceUntilIdle()
        assertTrue(!form.ui.value!!.canSave)
        copying.cancel()
        advanceUntilIdle()
        assertEquals(0, form.ui.value!!.addingEvidence)
        assertTrue(form.ui.value!!.canSave)
    }

    /** A pick held for Try again (its check had no answer) is deleted when the form closes. */
    @Test
    fun closingDeletesAPickHeldForTryAgain() = runTest {
        val engine = Engine(HashMap(allowedAs("application/pdf")).apply { remove("uploadAllowed") })
        val form = ClaimFormController(engine, editor(engine, Sink()), session, this, "expense", claims, noStrip, LOCATION_REFUSED, NOT_CHECKED)
        form.open(null)
        advanceUntilIdle()
        val file = pick(".pdf")
        form.addEvidence(pdfPick(file))
        advanceUntilIdle()
        assertTrue(form.ui.value!!.evidenceRetry != null)
        assertTrue("held", file.exists())
        form.close()
        awaitDeleted(file)
    }

    /** A check that ends after the form closed deletes its pick (it is in no form any more). */
    @Test
    fun aCheckThatEndsAfterCloseDeletesItsPick() = runTest {
        val engine = Engine(allowedAs("application/pdf"))
        val cleaned = CompletableDeferred<Unit>()
        val form = ClaimFormController(engine, editor(engine, Sink()), session, this, "expense", claims, { _, _ -> cleaned.await(); LocationStrip.Clean }, LOCATION_REFUSED, NOT_CHECKED)
        form.open(null)
        advanceUntilIdle()
        val file = pick(".pdf")
        form.addEvidence(pdfPick(file))
        advanceUntilIdle()
        form.close()
        cleaned.complete(Unit)
        advanceUntilIdle()
        awaitDeleted(file)
    }

    private val keptReceipt = obj("path" to s("organizations/org1/payeClaims/u2/old.pdf"), "name" to s("old.pdf"), "kind" to s("file"))

    /** Rules for an Edit form with one kept receipt, whose save uploads a PDF ([Store.gate] holds it mid-upload). */
    private fun editAnswers() = HashMap(allowedAs("application/pdf")).apply {
        put("payeClaimEditDraft") { _ ->
            obj("title" to s("Tiling"), "startDate" to s("2026-12-01"), "endDate" to s("2026-12-01"), "approvedByUserId" to s("m1"), "amount" to s("10"), "evidence" to JsonArray(listOf(keptReceipt)))
        }
        put("PRICE_WORK_ITEMS_COLLECTION") { _ -> s("priceWorkItems") }
        put("uploadFileExtension") { _ -> s("pdf") }
        put("payeClaimEvidencePath") { _ -> s("organizations/org1/payeClaims/u2/new.pdf") }
    }

    /**
     * Owner decision 14 Dec (match the iPhone). While a save uploads: Add evidence works, and its pick joins the form but
     * not that save (iOS uploads the `evidence` copied at Save, `PayeClaimsViews.swift:1126–1131`); Remove works on a kept
     * or picked file (`ClaimEvidenceEditor.swift:51–59`). The draft is built once the upload is done (:1137–1150), so a
     * title changed and a kept file removed meanwhile are saved; a pick removed meanwhile is still uploaded and saved, as
     * on iOS, and its file is kept until the save is done with it, then deleted.
     */
    @Test
    fun whileSavingEvidenceCanBeAddedAndRemovedAsOnIos() = runTest {
        val drafts = mutableListOf<JsonObject>()
        val engine = Engine(
            HashMap(editAnswers()).apply {
                put("payeClaimEvidenceWriteFields") { a -> a[0] }
                // One options object (`priceWorkUpdateWriteFields({ item, userId, draft, person, roster, organizationId })`).
                put("priceWorkUpdateWriteFields") { a ->
                    val draft = a[0].jsonObject["draft"]!!.jsonObject
                    drafts += draft
                    obj("set" to obj("title" to draft["title"]!!), "remove" to JsonArray(emptyList()))
                }
            },
        )
        val store = Store().apply { gate = CompletableDeferred() }
        val form = ClaimFormController(engine, editor(engine, Sink(), store), session, this, "priceWork", claims, noStrip, LOCATION_REFUSED, NOT_CHECKED)
        form.open(item)
        advanceUntilIdle()
        form.addEvidence(pdfPick())
        advanceUntilIdle()
        val picked = form.ui.value!!.pending.single()
        assertTrue("ready to save", form.ui.value!!.canSave)
        form.save()
        advanceUntilIdle()
        assertTrue("held mid-upload", form.ui.value!!.saving != null)

        assertTrue("Add evidence works while saving, as iOS", form.ui.value!!.canAddEvidence)
        val late = pick(".pdf")
        form.addEvidence(pdfPick(late))
        advanceUntilIdle()
        assertEquals("the pick joins the form", 2, form.ui.value!!.pending.size)
        form.edit { it.copy(title = "Tiling, day 2") }
        form.removeKept(keptReceipt)
        form.removePending(picked)
        advanceUntilIdle()
        assertEquals(emptyList<JsonObject>(), form.ui.value!!.kept)
        assertEquals(listOf(late), form.ui.value!!.pending.map { it.source.file })
        assertTrue("the upload under way still has its file", picked.source.file.exists())

        store.gate!!.complete(Unit)
        advanceUntilIdle()
        assertEquals("one upload: the pick taken at Save", listOf("organizations/org1/payeClaims/u2/new.pdf"), store.puts)
        val written = drafts.single()
        assertEquals("the title as it was after the upload", "Tiling, day 2", written["title"]!!.jsonPrimitive.content)
        val evidence = written["evidence"]!!.jsonArray.map { it.jsonObject["path"]!!.jsonPrimitive.content }
        assertEquals("the kept file removed meanwhile is left out; the pick removed meanwhile is saved", listOf("organizations/org1/payeClaims/u2/new.pdf"), evidence)
        assertTrue("saved", form.ui.value!!.done)
        awaitDeleted(picked.source.file)
        assertTrue("the late pick stays with the form until it closes", late.exists())
        form.close()
        awaitDeleted(late)
    }

    /**
     * #179 review (B) for real: a save waiting for the server (the write never answered, known issue #128). A pick and a
     * check before copy with no answer now leave the waiting note (and its locks) as they are.
     */
    @Test
    fun anEvidenceCheckWithNoAnswerLeavesTheServerWaitNote() = runTest {
        val canned = HashMap(allowedAs("application/pdf")).apply {
            remove("uploadAllowed")
            put("PRICE_WORK_ITEMS_COLLECTION") { _ -> s("priceWorkItems") }
            put("priceWorkWriteFields") { _ -> obj("userId" to s("u2"), "title" to s("Tiling")) }
        }
        val engine = Engine(canned)
        val sink = Sink().apply { answerAtOnce = false }
        // The test's own scope, so advanceUntilIdle runs the save (it skips backgroundScope's work). The editor's own
        // follow-up of the late answer runs in backgroundScope; the form's follows it here and is ended by cancelChildren().
        val form = ClaimFormController(engine, editor(engine, sink, afterwards = backgroundScope), session, this, "priceWork", claims, noStrip, LOCATION_REFUSED, NOT_CHECKED)
        form.open(null)
        advanceUntilIdle()
        form.edit { it.copy(title = "Tiling") }
        advanceUntilIdle()
        form.save()
        advanceUntilIdle()
        assertTrue("waiting for the server", form.ui.value!!.notice is ClaimNotice.WaitingForServer)
        form.addEvidence(pdfPick())
        advanceUntilIdle()
        assertTrue("still waiting", form.ui.value!!.notice is ClaimNotice.WaitingForServer)
        assertTrue(!form.mayCopy("receipt.pdf", "application/pdf", 2_000))
        assertTrue("still waiting", form.ui.value!!.notice is ClaimNotice.WaitingForServer)
        assertTrue("Save stays off", !form.ui.value!!.canSave)
        assertTrue(form.ui.value!!.pending.isEmpty())
        // The server never answers here, so the form's follow-up of the wait (in this test's scope) would never end:
        // cancelChildren() ends it so the test can finish. close() only clears the form; it doesn't stop that follow-up.
        form.close()
        coroutineContext.cancelChildren()
    }
}
