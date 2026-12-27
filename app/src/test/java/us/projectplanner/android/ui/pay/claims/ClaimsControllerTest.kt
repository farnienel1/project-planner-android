package us.projectplanner.android.ui.pay.claims

import us.projectplanner.android.data.NotRead
import us.projectplanner.android.ui.session.PageSends
import us.projectplanner.android.ui.session.SendTurn
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.cancel
import kotlinx.coroutines.Job
import us.projectplanner.android.data.LateReason
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.DocumentRead
import us.projectplanner.android.data.DocumentReader
import us.projectplanner.android.data.ObjectStore
import us.projectplanner.android.data.ClaimReportRow
import us.projectplanner.android.data.PayeClaimEditor
import us.projectplanner.android.data.PayeClaims
import us.projectplanner.android.data.PendingClaimEvidence
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.StorageUploader
import us.projectplanner.android.data.UploadSource
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.NewRecordSaver
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.SinkOp
import us.projectplanner.android.data.write.TransactionScope
import us.projectplanner.android.data.write.WriteSink
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.ui.pay.ShownPages
import java.io.File
import us.projectplanner.android.R
import us.projectplanner.android.data.ClaimOutcome
import us.projectplanner.android.ui.components.ServerWaitState

/**
 * The claim pages' controllers (parity A69) against hand-canned rulebook answers: the reviewer's ✓ / ✕ are planned by
 * `payeClaimReviewWrites` and Approve shows its message; the form offers `priceWorkApproverCandidates`, shows the
 * rulebook's draft error once something is typed, refuses a file with `uploadAllowed`'s words, and closes once saved;
 * a report that cannot be drawn says so and nothing is shared. The real answers: `PayeClaimRulesTest` (emulator).
 */
private const val PHOTO_UNREADABLE = "This photo could not be read."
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
        override fun timestamp(epochMs: Long): Any = "TIMESTAMP($epochMs)"
        override fun update(path: String, fields: Map<String, Any?>, onComplete: (Throwable?) -> Unit) = onComplete(null)
        /** False: the server never answers the claim's write (known issue #128: the form then waits for it). */
        var answerAtOnce = true
        override fun set(path: String, fields: Map<String, Any?>, merge: Boolean, onComplete: (Throwable?) -> Unit) { sets += path to fields; lastAnswer = onComplete; if (answerAtOnce) onComplete(null) }
        /** Answers the last [set]. */
        var lastAnswer: ((Throwable?) -> Unit)? = null
        override fun runTransaction(body: (TransactionScope) -> Unit, onComplete: (Throwable?) -> Unit) = onComplete(null)
        /** Set: a batch's answer waits here until the test gives it. */
        var held: MutableList<(Throwable?) -> Unit>? = null
        override fun commitBatch(ops: List<SinkOp>, onComplete: (Throwable?) -> Unit) { batches += ops; if (held?.add(onComplete) != true) onComplete(null) }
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
        approverRoster = listOf(obj("id" to s("u1"), "firstName" to s("Pat"), "surname" to s("Paye"))), currency = "GBP", defaultDay = "2026-12-11",
    )

    private fun answers(extra: Map<String, (JsonArray) -> JsonElement> = emptyMap()): Map<String, (JsonArray) -> JsonElement> = mapOf<String, (JsonArray) -> JsonElement>(
        "syncWriteAllowed" to { _ -> JsonPrimitive(true) },
        "writeMetadataFields" to { a -> obj("updatedBy" to a[0], "updatedFrom" to a[1]) },
        "editOfMissingDocumentIsRefused" to { _ -> JsonPrimitive(false) },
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
        "PRICE_WORK_JOB_NUMBER_MAX" to { _ -> JsonPrimitive(60) },
        "currencySymbol" to { _ -> s("£") },
        "priceWorkValidationError" to { a -> if (a[0].jsonObject["title"]!!.jsonPrimitive.content.isEmpty()) s("Enter a name.") else JsonNull },
        "formatPayePayrunDay" to { a -> s("day ${a[0].jsonPrimitive.content}") },
        "UPLOAD_HEAD_BYTES" to { _ -> JsonPrimitive(4) },
        "detectUploadContentType" to { _ -> JsonNull },
        "uploadAllowed" to { _ -> obj("allowed" to JsonPrimitive(false), "reason" to s("type"), "message" to s("Use a photo or a PDF.")) },
        "payeClaimReportSnapshot" to { a -> obj("userId" to a[0].jsonObject["userId"]!!, "generatedBy" to s("u1")) },
        "parsePayeClaimReportDocument" to { a -> obj("id" to a[0], "generatedBy" to s("u1")) },
        // timesheetNotices.ts `personSignatureName`: first name and surname, else the email.
        "personSignatureName" to { a ->
            fun field(name: String) = (a[0].jsonObject[name] as? JsonPrimitive)?.content.orEmpty()
            s("${field("firstName")} ${field("surname")}".trim().ifEmpty { field("email") })
        },
    ) + extra

    private fun records(engine: RulebookEngine, sink: Sink): NewRecordSaver {
        var id = 0
        return NewRecordSaver(engine, FirestoreWriter(engine, sink, PendingWrites()), CoroutineScope(Dispatchers.Unconfined), newId = { "r${++id}" })
    }

    private fun editor(engine: RulebookEngine, sink: Sink, store: Store = Store(), online: Boolean = true, afterwards: CoroutineScope? = null) =
        if (afterwards == null) editorWith(engine, sink, store, online) else editorWith(engine, sink, store, online, afterwards)

    private fun editorWith(engine: RulebookEngine, sink: Sink, store: Store, online: Boolean, afterwards: CoroutineScope) = PayeClaimEditor(
        engine, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), records(engine, sink),
        object : DocumentReader {
            override suspend fun serverThenCache(path: String): DocumentRead = DocumentRead.Missing
            override suspend fun serverOnly(path: String): DocumentRead = DocumentRead.Found(mapOf("generatedBy" to "u1"), false)
        },
        StorageUploader(engine, store, Dispatchers.Unconfined), OfflineGate(engine), MutableStateFlow(online), nowMs = { 1L }, newId = { "r1" },
        afterwards = afterwards,
    )

    private fun editorWith(engine: RulebookEngine, sink: Sink, store: Store, online: Boolean) = PayeClaimEditor(
        engine, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), records(engine, sink),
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

    /** Row 1782: with an item that may be missing nothing is approved and no report is saved; once the list is whole both go. */
    @Test
    fun nothingIsApprovedOrReportedFromAListThatMayMissSome() = runTest {
        val sink = Sink()
        val c = claimsController(Engine(answers()), sink)
        c.decide(claims, "i1", "approved")
        advanceUntilIdle()
        for (why in NotRead.entries) {
            c.approve(claims.copy(missing = why))
            c.generate(claims.copy(missing = why), "priceWork", "2026-12-01", "2026-12-24", words)
            advanceUntilIdle()
        }
        assertEquals("nothing was written", 0 to 0, sink.batches.size to sink.sets.size)
        assertFalse(c.ui.value.busy)
        c.approve(claims)
        advanceUntilIdle()
        c.generate(claims, "priceWork", "2026-12-01", "2026-12-24", words)
        advanceUntilIdle()
        assertEquals(1 to 1, sink.batches.size to sink.sets.size)
    }

    /** The iPhone keeps ✓ and ✕ not saved, and what was said, in the view: they go with the page, a save that is running does not. */
    @Test
    fun theNextVisitStartsWithoutWhatWasMarkedAndSaid() = runTest {
        val away = claimsController(Engine(answers()), Sink(), online = false)
        away.refreshGates()
        away.decide(claims, "i1", "approved")
        away.askDelete("i1")
        advanceUntilIdle()
        val left = away.ui.value
        assertEquals(mapOf("i1" to "approved") to "i1", left.decisions to left.confirmDelete)
        assertTrue("no signal is still no signal", left.blocked.isNotEmpty())
        away.startAgain()
        assertEquals(ClaimsUi(blocked = left.blocked), away.ui.value)

        val saving = claimsController(Engine(answers()), Sink())
        saving.decide(claims, "i1", "approved")
        advanceUntilIdle()
        saving.approve(claims)
        saving.startAgain()
        assertTrue(saving.ui.value.busy)
        advanceUntilIdle()
        assertEquals("the answer is still told", ClaimNotice.Text("Approved 1 of 1."), saving.ui.value.notice)

        val file = File.createTempFile("report", ".pdf").apply { deleteOnExit() }
        val report = claimsController(Engine(answers(mapOf("payeClaimReportNotice" to { _ -> s("ready") }))), Sink(), ClaimPdfMaker { _, _, _ -> ClaimPdf(file) })
        report.generate(claims, "priceWork", "2026-12-01", "2026-12-24", words)
        report.startAgain()
        advanceUntilIdle()
        assertEquals("said, but no share sheet by itself", ClaimNotice.Text("ready") to null, report.ui.value.let { it.notice to it.share })
    }

    /** Known issue #1210: a saved report still being drawn as Past PAYE payruns closes opens no share sheet at the next visit. */
    @Test
    fun aSavedReportStillBeingDrawnGoesWithThePage() = runTest {
        val file = File.createTempFile("report", ".pdf").apply { deleteOnExit() }
        val gate = CompletableDeferred<Unit>()
        val said = answers(mapOf("payeClaimReportNotice" to { _ -> s("ready") }))
        val c = claimsController(Engine(said), Sink(), ClaimPdfMaker { _, _, _ -> gate.await(); ClaimPdf(file) })
        val row = ClaimReportRow("r7", "1 Dec – 24 Dec · £10.00", 1, "saving…", obj("id" to s("r7")), null)
        c.share(row, words)
        advanceUntilIdle()
        assertEquals("r7", c.ui.value.sharing)
        c.startAgain()
        assertEquals("its Share can be pressed again", ClaimsUi(), c.ui.value)
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(ClaimsUi(), c.ui.value)
        c.share(row, words)
        advanceUntilIdle()
        assertEquals(SharedFile(file, "application/pdf"), c.ui.value.share)
    }

    /** Another page opened while a saved report is drawn, or as it is ready: no share sheet by itself on the way back; the page stays as it was. */
    @Test
    fun aSavedReportStillBeingDrawnIsNotSharedOnTheWayBack() = runTest {
        val file = File.createTempFile("report", ".pdf").apply { deleteOnExit() }
        val gate = CompletableDeferred<Unit>()
        val c = claimsController(Engine(answers(mapOf("payeClaimReportNotice" to { _ -> s("ready") }))), Sink(), ClaimPdfMaker { _, _, _ -> gate.await(); ClaimPdf(file) })
        val row = ClaimReportRow("r7", "1 Dec – 24 Dec · £10.00", 1, "saving…", obj("id" to s("r7")), null)
        c.share(row, words)
        advanceUntilIdle()
        c.stopSharing()
        assertEquals("its Share can be pressed again", ClaimsUi(), c.ui.value)
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(ClaimsUi(), c.ui.value)
        c.share(row, words)
        advanceUntilIdle()
        assertEquals(SharedFile(file, "application/pdf"), c.ui.value.share)
        c.stopSharing()
        assertEquals("ready, not opened yet", null, c.ui.value.share)
    }

    /**
     * RULEBOOK §1 "A save whose answer was lost" (1.186.0): not known is said in the rulebook's words, and no PDF is made;
     * Generate for the same report, after the page was closed and its answer came, makes the PDF of the one saved.
     */
    @Test
    fun aReportWhoseAnswerWasLostIsNeverSavedTwice() = runTest {
        val file = File.createTempFile("report", ".pdf").apply { deleteOnExit() }
        val sink = Sink().apply { answerAtOnce = false }
        val words = mapOf<String, (JsonArray) -> JsonElement>(
            "newRecordSaveOutcome" to { _ -> s("saved") },
            "CLAIM_REPORT_UNKNOWN_MESSAGE" to { _ -> s("Not known yet") }, "payeClaimReportNotice" to { _ -> s("ready") },
        )
        val c = claimsController(Engine(answers(words)), sink, ClaimPdfMaker { _, _, _ -> ClaimPdf(file) })
        fun generate() = c.generate(claims, "priceWork", "2026-12-01", "2026-12-24", this@ClaimsControllerTest.words)
        generate()
        advanceUntilIdle()
        assertEquals(listOf(ClaimNotice.Text("Not known yet"), false, null), c.ui.value.let { listOf(it.notice, it.busy, it.share) })
        c.startAgain()
        sink.lastAnswer!!(null)
        sink.answerAtOnce = true
        generate()
        advanceUntilIdle()
        assertEquals(ClaimNotice.Text("ready"), c.ui.value.notice)
        assertTrue("the PDF is offered", c.ui.value.share != null)
        assertEquals("nothing was written again", listOf("organizations/org1/payeClaimReports/r1"), sink.sets.map { it.first })
        generate()
        advanceUntilIdle()
        assertEquals("seen: a new report", "organizations/org1/payeClaimReports/r2", sink.sets.last().first)
    }

    /** Approve on Ann's claims, Back while it waits, and it fails: Bob's page opened and closed meanwhile takes none of it along. */
    @Test
    fun aFailedApproveIsStillToldAfterAnotherListOpenedAndClosed() = runTest {
        val sink = Sink().apply { held = mutableListOf() }
        val ann = claimsController(Engine(answers()), sink)
        val lists = mapOf("ann" to ann, "bob" to claimsController(Engine(answers()), Sink()))
        val shown = ShownPages()
        fun closed(vararg open: String) = lists.startAgain(shown.closed(open.toSet()))

        shown.add("visit 1", "ann")
        ann.decide(claims, "i1", "approved")
        advanceUntilIdle()
        ann.approve(claims)
        runCurrent()
        closed()
        assertTrue(ann.ui.value.busy)
        sink.held!!.single()(IllegalStateException("No"))
        advanceUntilIdle()
        val told = ann.ui.value
        assertFalse(told.busy)
        assertNotNull(told.notice)
        assertEquals("the ticks are there to try again", mapOf("i1" to "approved"), told.decisions)

        shown.add("visit 2", "bob")
        closed()
        assertEquals(told, ann.ui.value)
        // Bob's page gives way to Ann's in one step: hers is open now, and has not closed.
        shown.add("visit 3", "bob")
        shown.add("visit 4", "ann")
        closed("visit 4")
        assertEquals(told, ann.ui.value)
        closed()
        assertEquals(ClaimsUi(), ann.ui.value)
    }

    /** A save that was still running when its page closed: once saved, the ticks left there go too; not saved, they stay to try again. */
    @Test
    fun ticksNotSentGoOnceTheSaveOfAClosedPageHasComeThrough() = runTest {
        for (online in listOf(true, false)) {
            val c = claimsController(Engine(answers()), Sink(), online = online)
            c.decide(claims, "i1", "approved")
            advanceUntilIdle()
            c.generate(claims, "priceWork", "2026-12-01", "2026-12-24", words)
            c.askDelete("i1")
            c.startAgain()
            assertEquals("the question goes at once, the ticks wait", null to setOf("i1"), c.ui.value.let { it.confirmDelete to it.decisions.keys })
            advanceUntilIdle()
            assertFalse(c.ui.value.busy)
            assertNotNull("what came of it is told", c.ui.value.notice)
            assertEquals("saved: $online", if (online) emptySet<String>() else setOf("i1"), c.ui.value.decisions.keys)
        }
    }

    /** `payeClaimReportNotice`'s words; with no answer for them either, Android's own line. */
    @Test
    fun aReportThatCannotBeDrawnSaysSoAndSharesNothing() = runTest {
        val said = answers(mapOf("payeClaimReportNotice" to { a -> s("made ${a[0].jsonObject["pdfMade"]!!.jsonPrimitive.content}, ${a[0].jsonObject["delivery"]!!.jsonPrimitive.content}") }))
        val worded = claimsController(Engine(said), Sink())
        worded.generate(claims, "priceWork", "2026-12-01", "2026-12-24", words)
        advanceUntilIdle()
        assertEquals(ClaimNotice.Text("made false, shared"), worded.ui.value.notice)
        assertNull(worded.ui.value.share)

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
        val c = claimsController(Engine(answers()), Sink(), ClaimPdfMaker { _, name, _ -> named = name; ClaimPdf(file) })
        c.generate(claims, "priceWork", "2026-12-01", "2026-12-24", words)
        advanceUntilIdle()
        assertEquals(SharedFile(file, "application/pdf"), c.ui.value.share)
        assertEquals("Pat Paye", named)
    }

    /** A saved report tapped again: only its own row is being made; evidence the PDF only lists is said beside the share sheet. */
    @Test
    fun aSavedReportsRowIsMarkedWhileItIsMadeAndEvidenceNotDrawnIsSaid() = runTest {
        val file = File.createTempFile("report", ".pdf").apply { deleteOnExit() }
        val gate = CompletableDeferred<Unit>()
        val said = answers(mapOf("payeClaimReportNotice" to { a -> s("ready, ${a[0].jsonObject["notDrawn"]!!.jsonPrimitive.content} listed") }))
        val c = claimsController(Engine(said), Sink(), ClaimPdfMaker { _, _, _ -> gate.await(); ClaimPdf(file, notDrawn = 2) })
        c.share(ClaimReportRow("r7", "1 Dec – 24 Dec · £10.00", 1, "saving…", obj("id" to s("r7")), null), words)
        advanceUntilIdle()
        assertEquals("r7" to true, c.ui.value.sharing to c.ui.value.busy)
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf(null, false, ClaimNotice.Text("ready, 2 listed"), SharedFile(file, "application/pdf")), c.ui.value.let { listOf(it.sharing, it.busy, it.notice, it.share) })
    }

    /** The rulebook's messages go on the card of the form they are about, as on the iPhone; any other under the whole form. */
    @Test
    fun theWordsKnowWhichCardAMessageBelongsOn() = runTest {
        val asked = mutableSetOf<String>()
        val rulebook = object : RulebookEngine by Engine(emptyMap()) {
            override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = RuleAnswer.Value(
                when (function.also(asked::add)) {
                    "JOB_MANAGER_LEVEL_LABELS" -> obj("admin" to s("Admin"))
                    "claimEvidenceHeadingText" -> s("heading for ${args[0].jsonObject["kind"]!!.jsonPrimitive.content}")
                    else -> s(function)
                },
            )
            override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args, false) }
        }
        val read = ClaimWords.load(rulebook, "expense")!!
        assertEquals("heading for expense", read.formEvidenceHeading)
        assertEquals("the empty page's sentence is the rulebook's, per kind", "EXPENSES_EMPTY_MESSAGE" to "PRICE_WORK_EMPTY_MESSAGE", read.emptyMessage to ClaimWords.load(rulebook, "priceWork")!!.emptyMessage)
        assertEquals(
            listOf(ClaimCard.DETAILS, ClaimCard.DETAILS, ClaimCard.DATES, ClaimCard.APPROVER, ClaimCard.AMOUNT, ClaimCard.AMOUNT, ClaimCard.EVIDENCE, null),
            listOf(
                "PAYE_CLAIM_TITLE_MESSAGE", "PRICE_WORK_JOB_NUMBER_REQUIRED_MESSAGE", "PRICE_WORK_DATES_MESSAGE", "PRICE_WORK_APPROVER_REQUIRED_MESSAGE",
                "PAYE_CLAIM_AMOUNT_MESSAGE", "TYPED_MONEY_UNCLEAR_MESSAGE", "EXPENSE_EVIDENCE_REQUIRED_MESSAGE", "anything else",
            ).map(read::cardOf),
        )
        // Fails without the fix: Expenses asked for a "Generate report" label the rulebook does not have, and never got its words.
        assertNotNull(ClaimWords.load(rulebook, "priceWork"))
        val packed = Json.parseToJsonElement(File("../core/rulebook/src/main/assets/canonical/canonical-manifest.json").readText())
            .jsonObject["exports"]!!.jsonArray.map { it.jsonPrimitive.content }.toSet()
        assertEquals("every name is one the packed rulebook has", emptySet<String>(), asked - packed)
    }

    @Test
    fun theFormOffersTheRulebooksApproversAndChecksTheDraft() = runTest {
        val engine = Engine(answers())
        val form = ClaimFormController(PayeClaimFormWork(engine, editor(engine, Sink()), session, "priceWork", claims), this, asPicked, photoName, NOT_CHECKED, SendTurn(this))
        form.open(null)
        advanceUntilIdle()
        val ui = form.ui.value!!
        assertEquals(listOf(Approver("m1", "Man Ager", "manager")), ui.approvers)
        assertEquals("2026-12-11", ui.fields.from)
        assertEquals("day 2026-12-11", ui.fromText)
        assertEquals("Enter a name.", ui.draftError)
        assertNull("not shown until something is typed", ui.shownError)
        assertEquals(listOf("GBP", "£", 60), listOf(ui.currency, ui.currencySymbol, ui.jobNumberMax))
        form.edit { it.copy(title = "Tiling") }
        advanceUntilIdle()
        assertNull(form.ui.value!!.draftError)
        assertTrue(form.ui.value!!.canSave)
    }

    @Test
    fun aFileTheRulebookRefusesIsNotAddedAndItsWordsShow() = runTest {
        val engine = Engine(answers())
        val form = ClaimFormController(PayeClaimFormWork(engine, editor(engine, Sink()), session, "expense", claims), this, asPicked, photoName, NOT_CHECKED, SendTurn(this))
        form.open(null)
        advanceUntilIdle()
        val file = File.createTempFile("note", ".txt").apply { deleteOnExit(); writeText("hello") }
        form.addEvidence { PendingClaimEvidence(UploadSource(file, "note.txt", "text/plain", false), "note.txt", "file") }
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

    private val asPicked: suspend (UploadSource, String) -> PreparedEvidence = { source, _ -> PreparedEvidence.Ready(source, redrawn = false) }
    private val photoName: (Int) -> String = { "Photo $it" }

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
    fun aPhotoThatCannotBeRedrawnIsRefusedDeletedAndNeverUploaded() = runTest {
        val engine = Engine(allowedAs("image/jpeg"))
        val asked = mutableListOf<Pair<File, String>>()
        val form = ClaimFormController(PayeClaimFormWork(engine, editor(engine, Sink()), session, "expense", claims), this, { source, type -> asked += source.file to type; PreparedEvidence.Refused(PHOTO_UNREADABLE) }, photoName, NOT_CHECKED, SendTurn(this))
        form.open(null)
        advanceUntilIdle()
        val file = pick(".jpg")
        form.addEvidence { PendingClaimEvidence(UploadSource(file, "camera.jpg", null, true), "Photo 1", "photo") }
        advanceUntilIdle()
        // Asked with the type the rulebook read from the bytes.
        assertEquals(listOf(file to "image/jpeg"), asked)
        assertEquals(PHOTO_UNREADABLE, form.ui.value!!.evidenceError)
        assertTrue(form.ui.value!!.pending.isEmpty())
        // The pick is deleted off the main thread.
        kotlinx.coroutines.withContext(Dispatchers.Default) { kotlinx.coroutines.withTimeout(5_000) { while (file.exists()) kotlinx.coroutines.delay(10) } }
        assertTrue(!file.exists())
    }

    /** A photo from the camera or library keeps its name; one picked from Files is named as a photo too, as iOS. */
    @Test
    fun aRedrawnPhotoIsKeptInPlaceOfThePickAndNamedAsAPhoto() = runTest {
        for ((type, label, kind) in listOf(Triple("image/jpeg", "Photo 1", "photo"), Triple("image/heic", "site.heic", "file"))) {
            val engine = Engine(allowedAs(type))
            val picked = pick(".img")
            val drawn = UploadSource(pick(".jpg"), "site.jpg", "image/jpeg", true)
            val form = ClaimFormController(PayeClaimFormWork(engine, editor(engine, Sink()), session, "expense", claims), this, { _, _ -> PreparedEvidence.Ready(drawn, redrawn = true) }, photoName, NOT_CHECKED, SendTurn(this))
            form.open(null)
            advanceUntilIdle()
            form.addEvidence { PendingClaimEvidence(UploadSource(picked, "site.img", type, kind == "photo"), label, kind) }
            advanceUntilIdle()
            assertNull(form.ui.value!!.evidenceError)
            assertEquals(listOf(PendingClaimEvidence(drawn, "Photo 1", "photo")), form.ui.value!!.pending)
            // The file as it was picked, with its location, is gone.
            kotlinx.coroutines.withContext(Dispatchers.Default) { kotlinx.coroutines.withTimeout(5_000) { while (picked.exists()) kotlinx.coroutines.delay(10) } }
            assertTrue(drawn.file.exists())
        }
    }

    /** No rulebook answer while a photo is redrawn: kept as picked for Try again, which redraws it. */
    @Test
    fun aPhotoWithNoRulesIsHeldForTryAgain() = runTest {
        val engine = Engine(allowedAs("image/jpeg"))
        var rules = false
        val form = ClaimFormController(PayeClaimFormWork(engine, editor(engine, Sink()), session, "expense", claims), this, { source, _ -> if (rules) PreparedEvidence.Ready(source, redrawn = false) else PreparedEvidence.RulesUnavailable }, photoName, NOT_CHECKED, SendTurn(this))
        form.open(null)
        advanceUntilIdle()
        form.addEvidence { PendingClaimEvidence(UploadSource(pick(".jpg"), "camera.jpg", null, true), "Photo 1", "photo") }
        advanceUntilIdle()
        assertTrue(form.ui.value!!.pending.isEmpty())
        rules = true
        form.ui.value!!.evidenceRetry!!()
        advanceUntilIdle()
        assertEquals(1, form.ui.value!!.pending.size)
        assertNull(form.ui.value!!.evidenceRetry)
    }

    @Test
    fun aSiteAuditCopyIsNotRedrawn() = runTest {
        val engine = Engine(allowedAs("application/pdf"))
        var asked = false
        val form = ClaimFormController(PayeClaimFormWork(engine, editor(engine, Sink()), session, "expense", claims), this, { _, _ -> asked = true; PreparedEvidence.Refused(PHOTO_UNREADABLE) }, photoName, NOT_CHECKED, SendTurn(this))
        form.open(null)
        advanceUntilIdle()
        val copy = pick(".pdf")
        form.addEvidence { PendingClaimEvidence(UploadSource(copy, copy.name, "application/pdf", false), "Audit", "personalSiteAudit", obj("id" to s("a1"))) }
        advanceUntilIdle()
        assertTrue(!asked)
        assertEquals(1, form.ui.value!!.pending.size)
    }

    @Test
    fun aPickedFileOverTheCapIsRefusedBeforeItIsCopied() = runTest {
        val engine = Engine(answers())
        val form = ClaimFormController(PayeClaimFormWork(engine, editor(engine, Sink()), session, "expense", claims), this, asPicked, photoName, NOT_CHECKED, SendTurn(this))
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
     * #179 review (A): a photo taken just before Save. While it is still being checked and cleaned, Save is off and a
     * Save tap does nothing, so the save can't go with the evidence from before the photo; once it is in, Save is on.
     */
    @Test
    fun saveStaysOffWhileAPickIsStillBeingChecked() = runTest {
        val engine = Engine(allowedAs("image/jpeg"))
        val cleaned = CompletableDeferred<Unit>()
        val form = ClaimFormController(PayeClaimFormWork(engine, editor(engine, Sink()), session, "priceWork", claims), this, { source, _ -> cleaned.await(); PreparedEvidence.Ready(source, redrawn = false) }, photoName, NOT_CHECKED, SendTurn(this))
        readyPriceWork(form)
        form.addEvidence { PendingClaimEvidence(UploadSource(pick(".jpg"), "camera.jpg", null, true), "Photo 1", "photo") }
        advanceUntilIdle()
        assertTrue("Save is off while the photo is checked", !form.ui.value!!.canSave)
        form.save()
        advanceUntilIdle()
        assertNull("a Save tap now starts nothing", form.ui.value!!.saving)
        assertNull(form.ui.value!!.notice)
        cleaned.complete(Unit)
        advanceUntilIdle()
        assertEquals(1, form.ui.value!!.pending.size)
        assertTrue("Save is back once the photo is in", form.ui.value!!.canSave)
    }

    /** The screen's part (moving the camera's file, copying a picked one, drawing an audit copy) keeps Save off too. */
    @Test
    fun saveStaysOffWhileTheScreenPreparesAPick() = runTest {
        val engine = Engine(answers())
        val form = ClaimFormController(PayeClaimFormWork(engine, editor(engine, Sink()), session, "priceWork", claims), this, asPicked, photoName, NOT_CHECKED, SendTurn(this))
        readyPriceWork(form)
        val copied = CompletableDeferred<Unit>()
        form.addEvidence { copied.await(); null }
        advanceUntilIdle()
        assertTrue("Save is off while the pick is copied", !form.ui.value!!.canSave)
        copied.complete(Unit)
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
        val form = ClaimFormController(PayeClaimFormWork(engine, editor(engine, Sink()), session, "expense", claims), this, asPicked, photoName, NOT_CHECKED, SendTurn(this))
        form.open(null)
        advanceUntilIdle()
        val file = pick(".pdf")
        form.addEvidence { PendingClaimEvidence(UploadSource(file, "receipt.pdf", "application/pdf", false), "receipt.pdf", "file") }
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
        val form = ClaimFormController(PayeClaimFormWork(engine, editor(engine, Sink()), session, "expense", claims), this, asPicked, photoName, NOT_CHECKED, SendTurn(this))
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
        val form = ClaimFormController(PayeClaimFormWork(engine, editor(engine, Sink()), session, "expense", claims), this, asPicked, photoName, NOT_CHECKED, SendTurn(this))
        form.open(null)
        advanceUntilIdle()
        form.close()
        val file = pick(".pdf")
        form.addEvidence { pdfPick(file) }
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
        val form = ClaimFormController(PayeClaimFormWork(engine, editor(engine, Sink()), session, "expense", claims), this, { source, _ -> cleaned.await(); PreparedEvidence.Ready(source, redrawn = false) }, photoName, NOT_CHECKED, SendTurn(this))
        form.open(null)
        advanceUntilIdle()
        val file = pick(".pdf")
        form.addEvidence { pdfPick(file) }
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
        val form = ClaimFormController(PayeClaimFormWork(engine, editor(engine, Sink()), session, "priceWork", claims), this, { source, _ -> cleaned.await(); PreparedEvidence.Ready(source, redrawn = false) }, photoName, NOT_CHECKED, SendTurn(this))
        val earlier = CompletableDeferred<Unit>()
        form.addEvidence { earlier.await(); null }
        advanceUntilIdle()
        readyPriceWork(form)
        form.addEvidence { PendingClaimEvidence(UploadSource(pick(".jpg"), "camera.jpg", null, true), "Photo 1", "photo") }
        advanceUntilIdle()
        assertEquals(1, form.ui.value!!.addingEvidence)
        earlier.complete(Unit)
        advanceUntilIdle()
        assertEquals("the photo is still on its way", 1, form.ui.value!!.addingEvidence)
        assertTrue(!form.ui.value!!.canSave)
        cleaned.complete(Unit)
        advanceUntilIdle()
        assertEquals(0, form.ui.value!!.addingEvidence)
    }

    /**
     * The camera's photo is moved by the form, not by the page, which Android makes again when the phone is turned: it was lost
     * then, and Save went without it. Closed meanwhile, it is not the next form's, and nothing is said of it there.
     */
    @Test
    fun aPhotoStillBeingMovedIsTheFormsWhenItComes() = runTest {
        val engine = Engine(allowedAs("image/jpeg"))
        val form = ClaimFormController(PayeClaimFormWork(engine, editor(engine, Sink()), session, "priceWork", claims), this, asPicked, photoName, NOT_CHECKED, SendTurn(this))
        readyPriceWork(form)
        fun photo(file: File) = PendingClaimEvidence(UploadSource(file, "camera.jpg", null, true), "Photo 1", "photo")
        val moved = CompletableDeferred<File>()
        form.addEvidence { photo(moved.await()) }
        advanceUntilIdle()
        assertTrue("Save would leave the photo out", !form.ui.value!!.canSave)
        moved.complete(pick(".jpg"))
        advanceUntilIdle()
        assertEquals(1, form.ui.value!!.pending.size)
        assertTrue(form.ui.value!!.canSave)

        form.addEvidence { refused -> refused("unreadable"); null }
        advanceUntilIdle()
        assertEquals("unreadable", form.ui.value!!.evidenceError)
        assertTrue(form.ui.value!!.canSave)

        val late = CompletableDeferred<File>()
        val none = CompletableDeferred<Unit>()
        form.addEvidence { photo(late.await()) }
        form.addEvidence { refused -> none.await(); refused("unreadable"); null }
        advanceUntilIdle()
        form.close()
        readyPriceWork(form)
        val file = pick(".jpg")
        late.complete(file)
        none.complete(Unit)
        advanceUntilIdle()
        assertTrue(form.ui.value!!.pending.isEmpty())
        assertEquals(null, form.ui.value!!.evidenceError)
        assertTrue(form.ui.value!!.canSave)
        awaitDeleted(file)
    }

    /** "Stop waiting" (known issue #1131): Save is there again without the photo, which is deleted when it comes after all. */
    @Test
    fun aPhotoOnItsWayCanBeLetGo() = runTest {
        val engine = Engine(allowedAs("image/jpeg"))
        val form = ClaimFormController(PayeClaimFormWork(engine, editor(engine, Sink()), session, "priceWork", claims), this, asPicked, photoName, NOT_CHECKED, SendTurn(this))
        readyPriceWork(form)
        val late = CompletableDeferred<File>()
        val none = CompletableDeferred<Unit>()
        form.addEvidence { PendingClaimEvidence(UploadSource(late.await(), "camera.jpg", null, true), "Photo 1", "photo") }
        form.addEvidence { refused -> none.await(); refused("unreadable"); null }
        advanceUntilIdle()
        assertTrue(!form.ui.value!!.canSave)
        form.stopWaiting()
        assertTrue(form.ui.value!!.canSave)
        val file = pick(".jpg")
        late.complete(file)
        none.complete(Unit)
        advanceUntilIdle()
        assertTrue(form.ui.value!!.pending.isEmpty())
        assertEquals(null, form.ui.value!!.evidenceError)
        assertEquals(0, form.ui.value!!.addingEvidence)
        awaitDeleted(file)
    }

    /** The count goes back down when the screen's work throws or is cancelled, so Save never stays off for good. */
    @Test
    fun theCountGoesBackWhenTheScreensWorkFailsOrIsCancelled() = runTest {
        val engine = Engine(answers())
        val failed = mutableListOf<Throwable>()
        val app = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob() + CoroutineExceptionHandler { _, e -> failed += e })
        val form = ClaimFormController(PayeClaimFormWork(engine, editor(engine, Sink()), session, "priceWork", claims), app, asPicked, photoName, NOT_CHECKED, SendTurn(app))
        readyPriceWork(form)
        form.addEvidence { throw java.io.IOException("copy failed") }
        advanceUntilIdle()
        assertEquals("copy failed", failed.single().message)
        assertEquals(0, form.ui.value!!.addingEvidence)
        assertTrue(form.ui.value!!.canSave)
        val copying = CompletableDeferred<PendingClaimEvidence?>()
        form.addEvidence { copying.await() }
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
        val form = ClaimFormController(PayeClaimFormWork(engine, editor(engine, Sink()), session, "expense", claims), this, asPicked, photoName, NOT_CHECKED, SendTurn(this))
        form.open(null)
        advanceUntilIdle()
        val file = pick(".pdf")
        form.addEvidence { pdfPick(file) }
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
        val form = ClaimFormController(PayeClaimFormWork(engine, editor(engine, Sink()), session, "expense", claims), this, { source, _ -> cleaned.await(); PreparedEvidence.Ready(source, redrawn = false) }, photoName, NOT_CHECKED, SendTurn(this))
        form.open(null)
        advanceUntilIdle()
        val file = pick(".pdf")
        form.addEvidence { pdfPick(file) }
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
        val form = ClaimFormController(PayeClaimFormWork(engine, editor(engine, Sink(), store), session, "priceWork", claims), this, asPicked, photoName, NOT_CHECKED, SendTurn(this))
        form.open(item)
        advanceUntilIdle()
        form.addEvidence { pdfPick() }
        advanceUntilIdle()
        val picked = form.ui.value!!.pending.single()
        assertTrue("ready to save", form.ui.value!!.canSave)
        // `runCurrent` while the upload is held: a minute of nothing going up ends it (known issue #1549).
        form.save()
        runCurrent()
        assertTrue("held mid-upload", form.ui.value!!.saving != null)

        assertTrue("Add evidence works while saving, as iOS", form.ui.value!!.canAddEvidence)
        val late = pick(".pdf")
        form.addEvidence { pdfPick(late) }
        runCurrent()
        assertEquals("the pick joins the form", 2, form.ui.value!!.pending.size)
        form.edit { it.copy(title = "Tiling, day 2") }
        form.removeKept(keptReceipt)
        form.removePending(picked)
        runCurrent()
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
        // follow-up of the late answer runs in backgroundScope; the form's follows it here until the server has answered.
        val said = mutableListOf<LateReason>()
        val form = ClaimFormController(PayeClaimFormWork(engine, editor(engine, sink, afterwards = backgroundScope), session, "priceWork", claims), this, asPicked, photoName, NOT_CHECKED, SendTurn(this)) { said += it }
        form.open(null)
        advanceUntilIdle()
        form.edit { it.copy(title = "Tiling") }
        advanceUntilIdle()
        form.save()
        advanceUntilIdle()
        assertTrue("waiting for the server", form.ui.value!!.notice is ClaimNotice.WaitingForServer)
        form.addEvidence { pdfPick() }
        advanceUntilIdle()
        assertTrue("still waiting", form.ui.value!!.notice is ClaimNotice.WaitingForServer)
        assertTrue(!form.mayCopy("receipt.pdf", "application/pdf", 2_000))
        assertTrue("still waiting", form.ui.value!!.notice is ClaimNotice.WaitingForServer)
        assertTrue("Save stays off", !form.ui.value!!.canSave)
        assertTrue(form.ui.value!!.pending.isEmpty())
        // Known issue #1341: refused once the form is closed, the app says it, as its page's model may have gone too.
        form.close()
        sink.lastAnswer!!(IllegalStateException("Missing or insufficient permissions."))
        runCurrent()
        assertEquals(listOf<LateReason>(LateReason.Words("Missing or insufficient permissions.", "Tiling")), said)
        assertNull("and not on the next form", form.ui.value)
    }

    /** Known issue #1341: an approval waits for the server, the person's access changes and the page's model goes; the refusal comes after. */
    @Test
    fun anApprovalRefusedOnceItsModelHasGoneIsSaidOverTheApp() = runTest {
        for ((refusal, words) in listOf<Pair<Throwable?, List<LateReason>>>(
            IllegalStateException("Missing or insufficient permissions.") to listOf(LateReason.Words("Missing or insufficient permissions.", "Sam Lee")),
            null to emptyList(),
        )) {
            val engine = Engine(answers())
            val sink = Sink().apply { held = mutableListOf() }
            val model = CoroutineScope(coroutineContext + Job())
            val said = mutableListOf<LateReason>()
            val sams = claims.copy(subject = obj("id" to s("u2"), "firstName" to s("Sam"), "surname" to s("Lee")))
            val c = ClaimsController(engine, editor(engine, sink), session, model, { _, _, _ -> null }) { said += it }
            c.decide(sams, "i1", "approved")
            advanceUntilIdle()
            c.approve(sams)
            advanceTimeBy(20_000)
            assertTrue("waiting for the server", c.ui.value.notice is ClaimNotice.WaitingForServer)
            model.cancel()
            sink.held!!.single()(refusal)
            runCurrent()
            assertEquals(words, said)
        }
    }

    /** Android closed the app behind the camera or a file picker: the page gives the form back what was typed and picked. */
    @Test
    fun aFormComesBackAsItWasLeftWhenAndroidClosedTheApp() = runTest {
        val engine = Engine(editAnswers())
        val store = Store().apply { gate = CompletableDeferred() }
        val work = PayeClaimFormWork(engine, editor(engine, Sink(), store), session, "priceWork", claims)
        val first = ClaimFormController(work, this, asPicked, photoName, NOT_CHECKED, SendTurn(this))
        assertNull("closed: nothing to keep", first.filled())
        first.open(item)
        advanceUntilIdle()
        first.edit { it.copy(title = "Tiling, day 2", amount = "12") }
        first.removeKept(keptReceipt)
        val here = pdfPick()
        val gone = pdfPick()
        first.addEvidence { here }
        advanceUntilIdle()
        first.addEvidence { gone }
        advanceUntilIdle()
        val filled = first.filled()!!
        gone.source.file.delete()

        val again = ClaimFormController(work, this, asPicked, photoName, NOT_CHECKED, SendTurn(this))
        assertTrue(again.reopen(filled))
        advanceUntilIdle()
        val ui = again.ui.value!!
        assertEquals(item, ui.editing)
        assertEquals("Tiling, day 2" to "12", ui.fields.title to ui.fields.amount)
        assertEquals("the receipt taken off stays off", emptyList<JsonObject>(), ui.kept)
        assertEquals("a pick gone from the phone is left out", listOf(here), ui.pending)
        assertEquals("and the form says so", 1, ui.picksGone)
        assertTrue(ui.canSave)

        // Closed again before it was picked again: it still says so. The receipt picked again ends it.
        val third = ClaimFormController(work, this, asPicked, photoName, NOT_CHECKED, SendTurn(this))
        assertTrue(third.reopen(again.filled()!!))
        advanceUntilIdle()
        assertEquals(1, third.ui.value!!.picksGone)
        // The photo whose camera Android closed the app behind arrives: it is not the one that is gone.
        third.addEvidence { pdfPick() }
        advanceUntilIdle()
        assertEquals(1, third.ui.value!!.pending.size - ui.pending.size)
        assertEquals("the receipt that is gone is still missing", 1, third.ui.value!!.picksGone)
        third.pickerOpened()
        val behindThePicker = third.filled()!!
        third.addEvidence { pdfPick() }
        advanceUntilIdle()
        assertEquals(0, third.ui.value!!.picksGone)

        // Android closed the app behind that picker too, as a phone short of memory does each time: what it brings still counts.
        val fourth = ClaimFormController(work, this, asPicked, photoName, NOT_CHECKED, SendTurn(this))
        assertTrue(fourth.reopen(behindThePicker))
        advanceUntilIdle()
        assertEquals(1, fourth.ui.value!!.picksGone)
        fourth.addEvidence { pdfPick() }
        advanceUntilIdle()
        assertEquals(0, fourth.ui.value!!.picksGone)
        // The next picker opens with nothing missing. A receipt that goes behind it is not replaced by what it brings.
        fourth.pickerOpened()
        val behindTheNext = fourth.filled()!!
        fourth.ui.value!!.pending.last().source.file.delete()
        val fifth = ClaimFormController(work, this, asPicked, photoName, NOT_CHECKED, SendTurn(this))
        assertTrue(fifth.reopen(behindTheNext))
        advanceUntilIdle()
        fifth.addEvidence { pdfPick() }
        advanceUntilIdle()
        assertEquals(1, fifth.ui.value!!.picksGone)

        // Still open (the phone was only turned): what was typed since stays.
        again.edit { it.copy(title = "Tiling, day 3") }
        assertTrue(again.reopen(filled))
        advanceUntilIdle()
        assertEquals("Tiling, day 3", again.ui.value!!.fields.title)

        // While it is being saved nothing is kept: a form brought back then could save the same thing twice.
        again.save()
        runCurrent()
        assertTrue("held mid-upload", again.ui.value!!.saving != null)
        assertNull(again.filled())
        // The save's fields have no canned answer: it was not saved, so the form is kept again.
        store.gate!!.complete(Unit)
        advanceUntilIdle()
        assertNotNull(again.filled())
        assertTrue("what an older app kept is not guessed at", !ClaimFormController(work, this, asPicked, photoName, NOT_CHECKED, SendTurn(this)).reopen("{}"))
    }

    /** A form brought back when the rulebook has no approvers or evidence limit: Try again asks again and loses nothing. */
    @Test
    fun tryAgainOnAFormBroughtBackKeepsWhatWasTypedAndPicked() = runTest {
        val canned = editAnswers()
        val engine = Engine(canned)
        val work = PayeClaimFormWork(engine, editor(engine, Sink()), session, "priceWork", claims)
        val first = ClaimFormController(work, this, asPicked, photoName, NOT_CHECKED, SendTurn(this))
        first.open(item)
        advanceUntilIdle()
        first.edit { it.copy(title = "Tiling, day 2") }
        first.removeKept(keptReceipt)
        val here = pdfPick()
        val gone = pdfPick()
        first.addEvidence { here }
        advanceUntilIdle()
        first.addEvidence { gone }
        advanceUntilIdle()
        val filled = first.filled()!!
        gone.source.file.delete()

        val limit = canned.remove("PAYE_CLAIM_EVIDENCE_MAX")!!
        val again = ClaimFormController(work, this, asPicked, photoName, NOT_CHECKED, SendTurn(this))
        assertTrue(again.reopen(filled))
        advanceUntilIdle()
        assertTrue("only Try again is on the page", !again.ui.value!!.answered)
        assertTrue("and Add / Save in the bar is off", !again.ui.value!!.canSave)
        again.startAgain()
        advanceUntilIdle()
        assertTrue("still no answer", !again.ui.value!!.answered)
        assertNotNull("closed again meanwhile: still kept", again.filled())

        canned["PAYE_CLAIM_EVIDENCE_MAX"] = limit
        again.startAgain()
        advanceUntilIdle()
        val ui = again.ui.value!!
        assertTrue(ui.answered && ui.canSave)
        assertEquals("Tiling, day 2", ui.fields.title)
        assertEquals(emptyList<JsonObject>(), ui.kept)
        assertEquals(listOf(here), ui.pending)
        assertEquals(1, ui.picksGone)
        assertTrue("its file is still there", here.source.file.exists())
    }

    /** An item opened to edit whose stored values had no answer: Try again reads them, and until then nothing is kept. */
    @Test
    fun tryAgainOnAnEditThatCouldNotBeReadTakesItsStoredValues() = runTest {
        val canned = editAnswers()
        val stored = canned.remove("payeClaimEditDraft")!!
        val engine = Engine(canned)
        val form = ClaimFormController(PayeClaimFormWork(engine, editor(engine, Sink()), session, "priceWork", claims), this, asPicked, photoName, NOT_CHECKED, SendTurn(this))
        form.open(item)
        advanceUntilIdle()
        assertTrue(!form.ui.value!!.answered)
        assertNull("empty fields are never kept as if they were typed", form.filled())
        canned["payeClaimEditDraft"] = stored
        form.startAgain()
        advanceUntilIdle()
        val ui = form.ui.value!!
        assertEquals("Tiling" to "10", ui.fields.title to ui.fields.amount)
        assertEquals("its receipt stays on it", listOf(keptReceipt), ui.kept)
        assertNotNull(form.filled())
    }

    /** A claim's id is made in the save: a tap on Add while the form is closing would add the same claim again. */
    @Test
    fun aTapAfterTheClaimIsSavedAddsNothingMore() = runTest {
        val canned = HashMap(answers()).apply {
            put("PRICE_WORK_ITEMS_COLLECTION") { _ -> s("priceWorkItems") }
            put("priceWorkWriteFields") { _ -> obj("userId" to s("u2"), "title" to s("Tiling")) }
        }
        val engine = Engine(canned)
        val sink = Sink()
        val form = ClaimFormController(PayeClaimFormWork(engine, editor(engine, sink, afterwards = backgroundScope), session, "priceWork", claims), this, asPicked, photoName, NOT_CHECKED, SendTurn(this))
        form.open(null)
        advanceUntilIdle()
        form.edit { it.copy(title = "Tiling") }
        advanceUntilIdle()
        form.save()
        advanceUntilIdle()
        assertTrue("saved", form.ui.value!!.done)
        form.save()
        advanceUntilIdle()
        assertEquals(1, sink.sets.size)
    }

    /** What a new price work line with one PDF on it asks of the rulebook. */
    private fun addAnswers() = HashMap(allowedAs("application/pdf")).apply {
        put("PRICE_WORK_ITEMS_COLLECTION") { _ -> s("priceWorkItems") }
        put("uploadFileExtension") { _ -> s("pdf") }
        put("payeClaimEvidencePath") { _ -> s("organizations/org1/payeClaims/u2/new.pdf") }
        put("payeClaimEvidenceWriteFields") { a -> a[0] }
        put("priceWorkWriteFields") { _ -> obj("userId" to s("u2"), "title" to s("Tiling")) }
    }

    /**
     * Known issue #1695: the person's access changes while the claim's file goes up. The save goes on to its end, a refusal is said once
     * over the app with the claim's name, and the picked file is there until the upload is done with it, then gone.
     */
    @Test
    fun aClaimBeingSavedGoesOnWhenItsModelGoes() = runTest {
        val no = LateReason.Words("Missing or insufficient permissions.", "Tiling")
        // The answer within the first wait (1 second here), or after it.
        for (waited in listOf(false, true)) for (refused in listOf(true, false)) {
            val case = "waited $waited, refused $refused"
            val sink = Sink().apply { answerAtOnce = false }
            val store = Store().apply { gate = CompletableDeferred() }
            val engine = Engine(addAnswers())
            val model = CoroutineScope(coroutineContext + Job())
            val said = mutableListOf<LateReason>()
            val form = ClaimFormController(
                PayeClaimFormWork(engine, editor(engine, sink, store, afterwards = backgroundScope), session, "priceWork", claims), model, asPicked, photoName, NOT_CHECKED,
                sends = SendTurn(PageSends(MutableStateFlow("u1"), "u1", UnconfinedTestDispatcher(testScheduler))),
            ) { said += it }
            form.open(null)
            advanceUntilIdle()
            form.edit { it.copy(title = "Tiling") }
            val picked = pick(".pdf")
            form.addEvidence { pdfPick(picked) }
            advanceUntilIdle()
            form.save()
            runCurrent()
            model.cancel()
            runCurrent()
            assertTrue("$case: the upload still needs it", picked.exists())
            store.gate!!.complete(Unit)
            runCurrent()
            assertEquals("$case: written once", 1, sink.sets.size)
            if (waited) advanceTimeBy(2_000)
            sink.lastAnswer!!(if (refused) IllegalStateException("Missing or insufficient permissions.") else null)
            runCurrent()
            assertEquals(case, listOf(if (refused) no else LateReason.Warning(R.string.variation_saved_title, "Tiling")), said)
            assertFalse("$case: its copy goes with it", picked.exists())
            assertEquals("$case: nothing is written twice", 1, sink.sets.size)
        }
    }

    /** Signing out, or somebody else signed in, stops it as before: nothing is written or said, and its file goes. Cancel stops it too. */
    @Test
    fun aClaimBeingSavedStopsWhenItsPersonSignsOutOrCancels() = runTest {
        for (how in listOf("signs out", "signs out, its model gone first", "cancels")) {
            val sink = Sink()
            val store = Store().apply { gate = CompletableDeferred() }
            val engine = Engine(addAnswers())
            val model = CoroutineScope(coroutineContext + Job())
            val uid = MutableStateFlow<String?>("u1")
            val said = mutableListOf<LateReason>()
            val form = ClaimFormController(
                PayeClaimFormWork(engine, editor(engine, sink, store, afterwards = backgroundScope), session, "priceWork", claims), model, asPicked, photoName, NOT_CHECKED,
                sends = SendTurn(PageSends(uid, "u1", UnconfinedTestDispatcher(testScheduler))),
            ) { said += it }
            form.open(null)
            advanceUntilIdle()
            form.edit { it.copy(title = "Tiling") }
            val picked = pick(".pdf")
            form.addEvidence { pdfPick(picked) }
            advanceUntilIdle()
            form.save()
            runCurrent()
            if (how == "cancels") form.close() else {
                if (how != "signs out") model.cancel()
                uid.value = "u2"
                model.cancel()
            }
            runCurrent()
            store.gate!!.complete(Unit)
            runCurrent()
            assertEquals(how, 0, sink.sets.size)
            assertEquals(how, emptyList<LateReason>(), said)
            awaitDeleted(picked)
            model.cancel()
        }
    }

    /**
     * The page opened again by itself while the first claim's file still goes up: its form waits, so the same claim is not added twice.
     * Saved, it closes; not saved, it is there to fill in. Failed before: the new form was open and empty, and a second claim was written.
     */
    @Test
    fun theFormOpenedAgainWaitsForTheClaimStillGoingUp() = runTest {
        for (refused in listOf(false, true)) {
            val sink = Sink().apply { answerAtOnce = false }
            val store = Store().apply { gate = CompletableDeferred() }
            val engine = Engine(addAnswers())
            val sends = PageSends(MutableStateFlow("u1"), "u1", UnconfinedTestDispatcher(testScheduler))
            fun form(model: CoroutineScope): ClaimFormController {
                val work = PayeClaimFormWork(engine, editor(engine, sink, store, afterwards = backgroundScope), session, "priceWork", claims)
                return ClaimFormController(work, model, asPicked, photoName, NOT_CHECKED, sends.turn(session, work.sendKind))
            }
            suspend fun ClaimFormController.fill() {
                edit { it.copy(title = "Tiling") }
                addEvidence { pdfPick(pick(".pdf")) }
                runCurrent()
                save()
                runCurrent()
            }
            val before = CoroutineScope(coroutineContext + Job())
            val first = form(before)
            first.open(null)
            runCurrent()
            first.fill()
            before.cancel()
            runCurrent()
            val now = CoroutineScope(coroutineContext + Job())
            val again = form(now)
            again.open(null)
            runCurrent()
            assertTrue(again.ui.value!!.waitsForEarlier)
            again.fill()
            store.gate!!.complete(Unit)
            runCurrent()
            assertEquals("refused $refused: the same claim once", 1, sink.sets.size)
            assertTrue("until the server has answered", again.ui.value!!.waitsForEarlier)
            sink.lastAnswer!!(if (refused) IllegalStateException("No") else null)
            runCurrent()
            assertEquals("refused $refused", !refused, again.ui.value!!.done)
            assertFalse(again.ui.value!!.waitsForEarlier)
            again.save()
            runCurrent()
            assertEquals("only one that was not saved is saved again", if (refused) 2 else 1, sink.sets.size)
            now.cancel()
        }
    }

    /** Known issue #1695: a signature that went with a timesheet's entry is said with it, its page having gone. */
    @Test
    fun whatThereIsToReadAboutASavedEntryIsSaidOnceItsPageHasGone() = runTest {
        for (gone in listOf(true, false)) {
            val answer = CompletableDeferred<ClaimOutcome>()
            val paye = PayeClaimFormWork(Engine(addAnswers()), editor(Engine(addAnswers()), Sink()), session, "priceWork", claims)
            val work = object : ClaimFormWork by paye {
                override val savedNote = "Your signature was removed."
                override suspend fun save(ui: ClaimFormUi, latest: () -> ClaimFormUi, onUpload: (done: Int, total: Int) -> Unit) = answer.await()
            }
            val model = CoroutineScope(coroutineContext + Job())
            val said = mutableListOf<LateReason>()
            val form = ClaimFormController(work, model, asPicked, photoName, NOT_CHECKED, SendTurn(PageSends(MutableStateFlow("u1"), "u1", UnconfinedTestDispatcher(testScheduler)))) { said += it }
            form.open(null)
            advanceUntilIdle()
            form.edit { it.copy(title = "Tiling") }
            advanceUntilIdle()
            form.save()
            if (gone) model.cancel()
            answer.complete(ClaimOutcome.Saved)
            runCurrent()
            assertEquals("the open page shows it itself", if (gone) listOf(LateReason.Warning(R.string.variation_saved_title, "Tiling\nYour signature was removed.")) else emptyList(), said)
            model.cancel()
        }
    }

    /**
     * The first claim is sent and the server has not answered: the form opened again says so as the first one did. One whose form the
     * person had closed is not waited for: the next form is for another claim. Failed before: that form closed itself as saved.
     */
    @Test
    fun theFormOpenedAgainSaysWhatTheServerIsWaitedForUnlessThePersonHadClosedIt() = runTest {
        for (closed in listOf(false, true)) {
            val sink = Sink().apply { answerAtOnce = false }
            val engine = Engine(addAnswers())
            val sends = PageSends(MutableStateFlow("u1"), "u1", UnconfinedTestDispatcher(testScheduler))
            fun form(model: CoroutineScope): ClaimFormController {
                val work = PayeClaimFormWork(engine, editor(engine, sink, afterwards = backgroundScope), session, "priceWork", claims)
                return ClaimFormController(work, model, asPicked, photoName, NOT_CHECKED, sends.turn(session, work.sendKind))
            }
            val before = CoroutineScope(coroutineContext + Job())
            val first = form(before)
            first.open(null)
            runCurrent()
            first.edit { it.copy(title = "Tiling") }
            runCurrent()
            first.save()
            advanceTimeBy(20_000)
            assertTrue(first.ui.value!!.waitingForServer)
            if (closed) first.close()
            before.cancel()
            runCurrent()
            val now = CoroutineScope(coroutineContext + Job())
            val again = form(now)
            again.open(null)
            runCurrent()
            assertEquals("closed $closed", !closed, again.ui.value!!.waitsForEarlier)
            assertEquals("closed $closed", if (closed) null else ServerWaitState.WAITING, again.ui.value!!.earlierWait)
            advanceTimeBy(90_000)
            assertEquals("closed $closed", if (closed) null else ServerWaitState.NOT_CONFIRMED, again.ui.value!!.earlierWait)
            sink.lastAnswer!!(null)
            runCurrent()
            assertEquals("closed $closed", !closed, again.ui.value!!.done)
            assertEquals(null, again.ui.value!!.earlierWait)
            now.cancel()
        }
    }
}
