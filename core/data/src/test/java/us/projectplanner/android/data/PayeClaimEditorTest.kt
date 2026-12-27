package us.projectplanner.android.data

import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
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
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.LookBy
import us.projectplanner.android.data.write.NewRecordSaver
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal
import us.projectplanner.android.data.write.afterwardsScope
import us.projectplanner.android.data.write.cannedUploadStalled
import us.projectplanner.android.data.write.cannedWriteRules
import us.projectplanner.android.rulebook.ServerCopy
import us.projectplanner.android.rulebook.ServerCopyState

/**
 * The claim editor's plumbing (parity A69) against hand-canned rulebook answers: it gates every action with
 * `offlineAvailability`, uploads evidence before the write and puts the entries `payeClaimEvidenceWriteFields` gives
 * into the draft, writes the builders' answers with server `createdAt` / `reviewedAt` / `generatedAt` and write
 * metadata, writes nothing when the rulebook refuses, and deletes uploaded evidence (only what
 * `payeClaimEvidenceToDelete` gives) when a save fails. The real answers are tested on the emulator
 * (`PayeClaimRulesTest`), the real security rules by `PayeClaimRulesEmulatorTest`.
 */
class PayeClaimEditorTest {
    private class FakeStore : ObjectStore {
        val puts = mutableListOf<String>()
        val deletes = mutableListOf<String>()
        /** The 1-based put that fails (Storage refused it). */
        var failPut: Int? = null
        /** True: a put never finishes (until cancelled). */
        var hang = false
        /** Held puts wait here (a slow upload). */
        var hold: CompletableDeferred<Unit>? = null
        /** Completed when a put is waiting on [hold]. */
        val holding = CompletableDeferred<Unit>()
        /** The 1-based put that lands in Storage but whose success answer is lost to a Cancel at the same moment. */
        var landsAsCancelled: Int? = null
        override suspend fun put(path: String, file: File, contentType: String) {
            if (failPut == puts.size + 1) throw storageRefused()
            if (landsAsCancelled == puts.size + 1) {
                puts += path
                throw kotlinx.coroutines.CancellationException("Cancel landed as the upload finished")
            }
            hold?.takeIf { puts.isNotEmpty() }?.let {
                holding.complete(Unit)
                it.await()
            }
            puts += path
            if (hang) awaitCancellation()
        }
        /** Runs after each delete (someone signing in between two files). */
        var onDelete: (() -> Unit)? = null
        override suspend fun delete(path: String) {
            deletes += path
            onDelete?.invoke()
        }
    }

    private class FakeReader(var answer: DocumentRead) : DocumentReader {
        val asked = mutableListOf<String>()
        /** Runs as the claim is read again (a slow read, or someone signing in meanwhile). */
        var onRead: (suspend () -> Unit)? = null
        /** What the phone's own copy says of a document the server refuses ([answer] refused); null: the reader takes none. */
        var copyWhenRefused: DocumentRead? = null
        override suspend fun serverThenCache(path: String): DocumentRead { onRead?.invoke(); return answer }
        override suspend fun serverThenCacheEvenRefused(path: String): DocumentRead { onRead?.invoke(); return copyWhenRefused ?: answer }
        override suspend fun serverOnly(path: String): DocumentRead { asked += path; return answer }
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

    private val session = Session("u1", "pat@example.test", "org1", "Acme", "Europe/London", "operative", obj("id" to "u1"), obj())
    private var validation: String? = null
    private var pathCounter = 0

    private fun answers(online: String = "onlineOnly"): Map<String, (JsonArray) -> JsonElement> = cannedWriteRules + cannedUploadStalled + mapOf<String, (JsonArray) -> JsonElement>(
        "offlineAvailability" to { _ -> JsonPrimitive(online) },
        "OFFLINE_ONLINE_ONLY_MESSAGE" to { _ -> JsonPrimitive("Connect to the internet to change this") },
        "PRICE_WORK_ITEMS_COLLECTION" to { _ -> JsonPrimitive("priceWorkItems") },
        "EXPENSE_ITEMS_COLLECTION" to { _ -> JsonPrimitive("expenseItems") },
        "PAYE_CLAIM_REVIEWS_COLLECTION" to { _ -> JsonPrimitive("payeClaimReviews") },
        "PAYE_CLAIM_REPORTS_COLLECTION" to { _ -> JsonPrimitive("payeClaimReports") },
        // Upload checks: everything allowed as JPEG.
        "UPLOAD_HEAD_BYTES" to { _ -> JsonPrimitive(4) },
        "detectUploadContentType" to { _ -> JsonPrimitive("image/jpeg") },
        "uploadAllowed" to { a ->
            if (a[0].jsonObject["sizeBytes"]?.jsonPrimitive?.content == "0") obj("allowed" to false, "reason" to "empty", "message" to "This file is empty.")
            else obj("allowed" to true, "contentType" to "image/jpeg")
        },
        "uploadFileExtension" to { _ -> JsonPrimitive("jpg") },
        "payeClaimEvidencePath" to { a -> JsonPrimitive("organizations/org1/payeClaims/u1/u1_${++pathCounter}.jpg") },
        "payeClaimEvidenceWriteFields" to { a -> a[0] },
        "expenseValidationError" to { _ -> validation?.let(::JsonPrimitive) ?: JsonNull },
        "priceWorkValidationError" to { _ -> validation?.let(::JsonPrimitive) ?: JsonNull },
        "expenseWriteFields" to { a -> obj("userId" to a[0].jsonObject["userId"], "evidence" to a[0].jsonObject["draft"]!!.jsonObject["evidence"]) },
        "priceWorkWriteFields" to { a -> obj("userId" to a[0].jsonObject["userId"], "approvedByUserId" to "m1") },
        "expenseUpdateWriteFields" to { _ -> obj("set" to obj("amount" to 12), "remove" to listOf<String>()) },
        "claimEvidenceRemoved" to { a -> JsonArray(a[0].jsonArray.filter { it !in a[1].jsonArray }) },
        "payeClaimEvidenceToDelete" to { a -> JsonArray(a[0].jsonArray.map { it.jsonObject["path"]!! }) },
        "canWritePayeClaim" to { a -> JsonPrimitive(a[0].jsonPrimitive.content == a[1].jsonObject["userId"]!!.jsonPrimitive.content) },
        "payeClaimReportSnapshot" to { a -> obj("userId" to a[0].jsonObject["userId"], "userName" to a[0].jsonObject["userName"], "companyName" to a[0].jsonObject["companyName"], "generatedBy" to "u1") },
        "CLAIM_REPORT_NOT_SAVED_MESSAGE" to { _ -> JsonPrimitive("not saved") },
        "CLAIM_REPORT_UNKNOWN_MESSAGE" to { _ -> JsonPrimitive("not known") },
        "parseOrganizationName" to { a -> a[0].jsonObject["name"] ?: JsonNull },
        "parsePayeClaimReportDocument" to { a -> obj("id" to a[0], "userName" to a[1].jsonObject["userName"]) },
        // timesheetNotices.ts `personSignatureName`: first name and surname, else the email.
        "personSignatureName" to { a ->
            fun field(name: String) = (a[0].jsonObject[name] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
            JsonPrimitive("${field("firstName")} ${field("surname")}".trim().ifEmpty { field("email") })
        },
        // The claim as read again: its stored evidence, as the packed reader keeps it.
        "parseExpenseDocument" to { a -> obj("id" to a[0], "evidence" to (a[1].jsonObject["evidence"] ?: JsonArray(emptyList()))) },
    )

    private class Rig(val editor: PayeClaimEditor, val sink: FakeSink, val store: FakeStore, val reader: FakeReader)

    private fun rig(
        online: Boolean = true,
        availability: String = "onlineOnly",
        afterwards: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
        io: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.IO,
        signedInUid: (() -> String?)? = null,
    ): Rig {
        val engine = CannedEngine(answers(availability))
        val sink = FakeSink()
        val store = FakeStore()
        val reader = FakeReader(DocumentRead.Found(mapOf("userName" to "Pat"), fromCache = false))
        val editor = PayeClaimEditor(
            engine, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), records(engine, sink), reader, StorageUploader(engine, store, io),
            us.projectplanner.android.data.offline.OfflineGate(engine), MutableStateFlow(online), nowMs = { 1_000L }, newId = { "new1" },
            afterwards = afterwards, signedInUid = signedInUid,
        )
        return Rig(editor, sink, store, reader)
    }

    private fun records(engine: CannedEngine, sink: FakeSink): NewRecordSaver {
        var id = 0
        return NewRecordSaver(engine, FirestoreWriter(engine, sink, PendingWrites()), CoroutineScope(Dispatchers.Unconfined), newId = { "new${++id}" })
    }

    private fun photo(): PendingClaimEvidence {
        val file = File.createTempFile("photo", ".jpg").apply { deleteOnExit(); writeBytes(byteArrayOf(-1, -40, -1, -32)) }
        return PendingClaimEvidence(UploadSource(file, "camera.jpg", null, photo = false), "Photo 1", "photo")
    }

    private val draft = obj("title" to "Train", "date" to "2026-12-01", "amount" to "12")

    @Test
    fun offlineEveryActionIsRefusedWithTheRulebooksWordsAndNothingIsWritten() = runTest {
        val r = rig(online = false)
        val expected = ClaimOutcome.Offline("Connect to the internet to change this")
        assertEquals(expected, r.editor.save(session, "expense", null, draft, emptyList(), listOf(photo()), obj(), emptyList(), "GBP"))
        assertEquals(expected, r.editor.approve(session, obj("writes" to listOf<Any>(), "message" to "Nothing was approved.")))
        assertEquals(ClaimReportOutcome.NotSaved(expected), r.editor.saveReport(session, "expense", obj("id" to "u1"), "GBP", "2026-11-25", "2026-12-24", emptyList()))
        assertTrue(r.sink.written.isEmpty())
        assertTrue(r.store.puts.isEmpty())
    }

    @Test
    fun anExpenseUploadsItsEvidenceThenCreatesTheDocumentWithServerCreatedAt() = runTest {
        val r = rig()
        val outcome = r.editor.save(session, "expense", null, draft, emptyList(), listOf(photo()), obj(), emptyList(), "GBP")
        assertEquals(ClaimOutcome.Saved, outcome)
        assertEquals(listOf("organizations/org1/payeClaims/u1/u1_1.jpg"), r.store.puts)
        val (path, fields) = r.sink.sets.single()
        assertEquals("organizations/org1/expenseItems/new1", path)
        assertEquals("SERVER_TIME", fields["createdAt"])
        assertEquals("u1", fields["updatedBy"])
        // The entry `payeClaimEvidenceWriteFields` gave is in the document.
        assertTrue(fields["evidence"].toString().contains("u1_1.jpg"))
        assertTrue(r.store.deletes.isEmpty())
    }

    /**
     * As iOS `AddPayeClaimSheet.submit` (`PayeClaimsViews.swift:1137–1150`): the draft and kept evidence are read once the
     * uploads are done, so a change made during the upload is saved; the picks uploaded are those given at Save.
     */
    @Test
    fun theDraftAndKeptEvidenceAreReadAfterTheUploads() = runTest {
        val r = rig()
        val atSave = obj("path" to "organizations/org1/payeClaims/u1/kept_at_save.jpg", "name" to "Old", "kind" to "photo")
        val later = obj("path" to "organizations/org1/payeClaims/u1/kept_later.jpg", "name" to "Kept", "kind" to "photo")
        var putsWhenAsked = -1
        val outcome = r.editor.save(
            session, "expense", null, draft, listOf(atSave), listOf(photo()), obj(), emptyList(), "GBP",
            afterUploads = { putsWhenAsked = r.store.puts.size; draft to listOf(later) },
        )
        assertEquals(ClaimOutcome.Saved, outcome)
        assertEquals("asked after the upload", 1, putsWhenAsked)
        val evidence = r.sink.sets.single().second["evidence"].toString()
        assertTrue(evidence, evidence.contains("kept_later.jpg") && evidence.contains("u1_1.jpg"))
        assertTrue(evidence, !evidence.contains("kept_at_save.jpg"))
    }

    @Test
    fun aRefusedDraftWritesNothingAndDeletesWhatItUploaded() = runTest {
        validation = "Add at least one piece of evidence."
        val r = rig()
        val outcome = r.editor.save(session, "expense", null, draft, emptyList(), listOf(photo()), obj(), emptyList(), "GBP")
        assertEquals(ClaimOutcome.Refused("Add at least one piece of evidence."), outcome)
        assertTrue(r.sink.written.isEmpty())
        assertEquals(r.store.puts, r.store.deletes)
    }

    /** Known issue #1549: given up after a minute with nothing sent; what may be there is deleted, not waited for. */
    @Test
    fun aReceiptThatStandsStillIsGivenUp() = runTest {
        val r = rig(io = Dispatchers.Unconfined, afterwards = backgroundScope)
        r.store.hang = true
        val outcome = withTimeoutOrNull(10 * 60_000L) {
            r.editor.save(session, "expense", null, draft, emptyList(), listOf(photo()), obj(), emptyList(), "GBP")
        }
        assertEquals(ClaimOutcome.Failed("Photo 1 stopped uploading. Check your connection and retry."), outcome)
        assertEquals("a minute after it stood still", 60_000L, testScheduler.currentTime)
        assertTrue(r.sink.written.isEmpty())
        runCurrent()
        assertEquals(listOf("organizations/org1/payeClaims/u1/u1_1.jpg"), r.store.deletes)
    }

    @Test
    fun aServerRefusalDeletesWhatItUploaded() = runTest {
        val r = rig()
        r.sink.answerAtOnce = Result.failure(Refusal("permission-denied"))
        val outcome = r.editor.save(session, "priceWork", null, draft, emptyList(), listOf(photo()), obj(), emptyList(), "GBP")
        assertTrue(outcome is ClaimOutcome.Failed)
        assertEquals(listOf("organizations/org1/payeClaims/u1/u1_1.jpg"), r.store.deletes)
    }

    /**
     * Known issue #128: no answer in 15 s is "waiting for the server" and the evidence the held claim names is kept; a
     * late refusal deletes what this save uploaded, a late confirmation of an edit deletes what the edit removed.
     */
    @Test
    fun aServerThatDoesNotAnswerKeepsTheEvidenceUntilItsLateAnswer() = runTest {
        val r = rig(afterwards = backgroundScope, io = Dispatchers.Unconfined)
        r.sink.answerAtOnce = null
        val created = r.editor.save(session, "expense", null, draft, emptyList(), listOf(photo()), obj(), emptyList(), "GBP")
        val waiting = created as ClaimOutcome.WaitingForServer
        assertEquals(listOf("organizations/org1/payeClaims/u1/u1_1.jpg"), r.store.puts)
        assertTrue(r.store.deletes.isEmpty())
        r.sink.finish!!(Refusal("permission-denied"))
        assertTrue(waiting.confirmation.outcome() is ClaimOutcome.Failed)
        runCurrent()
        assertEquals(listOf("organizations/org1/payeClaims/u1/u1_1.jpg"), r.store.deletes)

        val e = rig(afterwards = backgroundScope, io = Dispatchers.Unconfined)
        e.sink.answerAtOnce = null
        val old = obj("path" to "organizations/org1/payeClaims/u1/u1_9.jpg", "name" to "Photo 1", "kind" to "photo")
        val item = obj("id" to "e1", "userId" to "u1", "evidence" to listOf(old))
        val edited = e.editor.save(session, "expense", item, draft, emptyList(), listOf(photo()), obj(), emptyList(), "GBP")
        assertTrue(e.store.deletes.isEmpty())
        e.sink.finish!!(null)
        assertEquals(ClaimOutcome.Saved, (edited as ClaimOutcome.WaitingForServer).confirmation.outcome())
        runCurrent()
        assertEquals(listOf("organizations/org1/payeClaims/u1/u1_9.jpg"), e.store.deletes)
    }

    /**
     * Known issue #128: the form closed (the save cancelled) after the claim was sent but before the server answered.
     * The upload is kept while Firestore holds the claim; the late refusal, followed app-wide, deletes it.
     */
    @Test
    fun aFormClosedBeforeTheServerAnswersStillDeletesTheUploadOnALateRefusal() = runTest {
        val r = rig(afterwards = backgroundScope, io = Dispatchers.Unconfined)
        r.sink.answerAtOnce = null
        val save = async { r.editor.save(session, "expense", null, draft, emptyList(), listOf(photo()), obj(), emptyList(), "GBP") }
        runCurrent()
        assertEquals(1, r.sink.sets.size)
        save.cancel()
        runCurrent()
        assertTrue("cancelled within the 15 s", save.isCancelled)
        assertTrue("kept while Firestore holds the claim", r.store.deletes.isEmpty())
        r.sink.finish!!(Refusal("permission-denied"))
        runCurrent()
        assertEquals(listOf("organizations/org1/payeClaims/u1/u1_1.jpg"), r.store.deletes)
    }

    /**
     * Known issue #128: edit A waits for the server; a later edit made from this phone's copy (which showed A's upload)
     * names that upload. A's late refusal reads the claim again and deletes only what the claim does not name now.
     */
    @Test
    fun aLateRefusedEditDeletesOnlyUploadsTheClaimNoLongerNames() = runTest {
        val old = obj("path" to "organizations/org1/payeClaims/u1/u1_9.jpg", "name" to "Photo 1", "kind" to "photo")
        val item = obj("id" to "e1", "userId" to "u1", "evidence" to listOf(old))
        for (named in listOf(true, false)) {
            pathCounter = 0
            val r = rig(afterwards = backgroundScope, io = Dispatchers.Unconfined)
            r.sink.answerAtOnce = null
            val upload = "organizations/org1/payeClaims/u1/u1_1.jpg"
            val stored = if (named) listOf(mapOf("path" to upload), mapOf("path" to "organizations/org1/payeClaims/u1/u1_9.jpg")) else listOf(mapOf("path" to "organizations/org1/payeClaims/u1/u1_9.jpg"))
            r.reader.answer = DocumentRead.Found(mapOf("userId" to "u1", "evidence" to stored), fromCache = true)
            val edited = r.editor.save(session, "expense", item, draft, emptyList(), listOf(photo()), obj(), emptyList(), "GBP")
            assertEquals(listOf(upload), r.store.puts)
            r.sink.finish!!(Refusal("permission-denied"))
            assertTrue((edited as ClaimOutcome.WaitingForServer).confirmation.outcome() is ClaimOutcome.Failed)
            runCurrent()
            assertEquals("named=$named", if (named) emptyList() else listOf(upload), r.store.deletes)
        }
    }

    /**
     * The claim was deleted while its edit waited: the server refuses the edit and the read of the claim too, and the photo
     * sent up for the edit still goes. Refused with no copy to ask, nothing is known of the claim and the photo is kept.
     */
    @Test
    fun aLateRefusedEditOfAClaimThatIsGoneDeletesItsUpload() = runTest {
        val upload = "organizations/org1/payeClaims/u1/u1_1.jpg"
        val item = obj("id" to "e1", "userId" to "u1", "evidence" to listOf(obj("path" to "organizations/org1/payeClaims/u1/u1_9.jpg")))
        for ((copy, deleted) in listOf(DocumentRead.Missing to listOf(upload), null to emptyList())) {
            pathCounter = 0
            val r = rig(afterwards = backgroundScope, io = Dispatchers.Unconfined)
            r.sink.answerAtOnce = null
            r.reader.answer = DocumentRead.Failed(Refusal("permission-denied"), refused = true)
            r.reader.copyWhenRefused = copy
            val edited = r.editor.save(session, "expense", item, draft, emptyList(), listOf(photo()), obj(), emptyList(), "GBP")
            assertEquals(listOf(upload), r.store.puts)
            r.sink.finish!!(Refusal("permission-denied"))
            assertTrue((edited as ClaimOutcome.WaitingForServer).confirmation.outcome() is ClaimOutcome.Failed)
            runCurrent()
            assertEquals("copy=$copy", deleted, r.store.deletes)
        }
    }

    /**
     * Known issue #128: the late refusal reaches the page before the re-read that decides the files (it can take
     * seconds); the files are dealt with after it.
     */
    @Test
    fun aLateRefusalReachesThePageBeforeTheFilesAreDealtWith() = runTest {
        val old = obj("path" to "organizations/org1/payeClaims/u1/u1_9.jpg", "name" to "Photo 1", "kind" to "photo")
        val item = obj("id" to "e1", "userId" to "u1", "evidence" to listOf(old))
        val r = rig(afterwards = backgroundScope, io = Dispatchers.Unconfined)
        r.sink.answerAtOnce = null
        val slowRead = CompletableDeferred<Unit>()
        r.reader.onRead = { slowRead.await() }
        r.reader.answer = DocumentRead.Found(mapOf("userId" to "u1", "evidence" to listOf(mapOf("path" to "organizations/org1/payeClaims/u1/u1_9.jpg"))), fromCache = true)
        val edited = r.editor.save(session, "expense", item, draft, emptyList(), listOf(photo()), obj(), emptyList(), "GBP")
        r.sink.finish!!(Refusal("permission-denied"))
        val late = withTimeout(60_000) { (edited as ClaimOutcome.WaitingForServer).confirmation.outcome() }
        assertTrue(late is ClaimOutcome.Failed)
        assertTrue("the re-read has not answered yet", r.store.deletes.isEmpty())
        slowRead.complete(Unit)
        runCurrent()
        assertEquals(listOf("organizations/org1/payeClaims/u1/u1_1.jpg"), r.store.deletes)
    }

    /** Known issue #128: someone else signs in while the claim is read again: nothing is deleted (it would run as them). */
    @Test
    fun aLateCleanUpChecksWhoIsSignedInAgainJustBeforeDeleting() = runTest {
        val old = obj("path" to "organizations/org1/payeClaims/u1/u1_9.jpg", "name" to "Photo 1", "kind" to "photo")
        val item = obj("id" to "e1", "userId" to "u1", "evidence" to listOf(old))
        var signedIn: String? = "u1"
        val r = rig(afterwards = backgroundScope, io = Dispatchers.Unconfined, signedInUid = { signedIn })
        r.sink.answerAtOnce = null
        r.reader.onRead = { signedIn = "u2" }
        r.reader.answer = DocumentRead.Found(mapOf("userId" to "u1", "evidence" to listOf(mapOf("path" to "organizations/org1/payeClaims/u1/u1_9.jpg"))), fromCache = true)
        val edited = r.editor.save(session, "expense", item, draft, emptyList(), listOf(photo()), obj(), emptyList(), "GBP")
        r.sink.finish!!(Refusal("permission-denied"))
        assertTrue((edited as ClaimOutcome.WaitingForServer).confirmation.outcome() is ClaimOutcome.Failed)
        runCurrent()
        // The clean-up ran (it read the claim again, which is when the other person signed in), so "nothing deleted" is
        // the check's doing, not a clean-up that never started.
        assertEquals("the clean-up read the claim again", "u2", signedIn)
        assertTrue(r.store.deletes.isEmpty())
    }

    /** Known issue #128 (#172 review L2): who is signed in is checked before each file, not once for them all. */
    @Test
    fun someoneSigningInBetweenTwoFilesKeepsTheSecond() = runTest {
        var signedIn: String? = "u1"
        val r = rig(afterwards = backgroundScope, io = Dispatchers.Unconfined, signedInUid = { signedIn })
        r.store.onDelete = { signedIn = "u2" }
        r.sink.answerAtOnce = null
        val created = r.editor.save(session, "expense", null, draft, emptyList(), listOf(photo(), photo()), obj(), emptyList(), "GBP")
        assertEquals(2, r.store.puts.size)
        r.sink.finish!!(Refusal("permission-denied"))
        assertTrue((created as ClaimOutcome.WaitingForServer).confirmation.outcome() is ClaimOutcome.Failed)
        runCurrent()
        assertEquals(listOf(r.store.puts.first()), r.store.deletes)
    }

    /**
     * #172 review L1: a late clean-up that throws after its form has gone is caught by the app-wide scope
     * ([us.projectplanner.android.data.write.afterwardsScope], which the editor uses by default and DataModule passes
     * with a log). A coroutine whose context has a handler gives the error to that handler and never to the thread's
     * uncaught-exception handler, which would end the app; so the error arriving at `onError` is the check. No sleep and
     * no JVM-wide handler swap: the test waits for `onError` itself. Without the handler in the scope, `onError` is
     * never called and the wait times out.
     */
    @Test
    fun aLateCleanUpThatThrowsNeverReachesTheUncaughtExceptionHandler() = runTest {
        val caught = CompletableDeferred<Throwable>()
        val engine = CannedEngine(answers())
        val sink = FakeSink().apply { answerAtOnce = null }
        val reader = FakeReader(DocumentRead.Found(mapOf("userId" to "u1"), fromCache = false))
        reader.onRead = { throw IllegalStateException("a surprise in the clean-up") }
        val editor = PayeClaimEditor(
            engine, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), records(engine, sink), reader,
            StorageUploader(engine, FakeStore(), Dispatchers.Unconfined),
            us.projectplanner.android.data.offline.OfflineGate(engine), MutableStateFlow(true), nowMs = { 1_000L }, newId = { "new1" },
            afterwards = afterwardsScope(onError = { caught.complete(it) }),
        )
        val old = obj("path" to "organizations/org1/payeClaims/u1/u1_9.jpg", "name" to "Photo 1", "kind" to "photo")
        val item = obj("id" to "e1", "userId" to "u1", "evidence" to listOf(old))
        val edited = editor.save(session, "expense", item, draft, emptyList(), listOf(photo()), obj(), emptyList(), "GBP")
        sink.finish!!(Refusal("permission-denied"))
        val error = withContext(Dispatchers.Default) {
            withTimeout(10_000) {
                assertTrue((edited as ClaimOutcome.WaitingForServer).confirmation.outcome() is ClaimOutcome.Failed)
                caught.await()
            }
        }
        assertTrue("caught: $error", error is IllegalStateException && error.message == "a surprise in the clean-up")
    }

    @Test
    fun anEditWritesOnlyTheChangedFieldsAndDeletesTheEvidenceItRemoved() = runTest {
        val r = rig()
        val old = obj("path" to "organizations/org1/payeClaims/u1/u1_9.jpg", "name" to "Photo 1", "kind" to "photo")
        val item = obj("id" to "e1", "userId" to "u1", "evidence" to listOf(old))
        val outcome = r.editor.save(session, "expense", item, draft, emptyList(), listOf(photo()), obj(), emptyList(), "GBP")
        assertEquals(ClaimOutcome.Saved, outcome)
        val (path, fields) = r.sink.written.single()
        assertEquals("organizations/org1/expenseItems/e1", path)
        assertEquals(12L, (fields["amount"] as Number).toLong())
        assertNull(fields["createdAt"])
        assertEquals(listOf("organizations/org1/payeClaims/u1/u1_9.jpg"), r.store.deletes)
    }

    @Test
    fun deleteRemovesTheDocumentThenItsEvidenceBestEffort() = runTest {
        val r = rig()
        val ev = obj("path" to "organizations/org1/payeClaims/u1/u1_9.jpg")
        assertEquals(ClaimOutcome.Saved, r.editor.delete(session, "expense", obj("id" to "e1", "userId" to "u1", "evidence" to listOf(ev))))
        assertEquals(listOf("organizations/org1/expenseItems/e1" to null), r.sink.committed.single())
        assertEquals(listOf("organizations/org1/payeClaims/u1/u1_9.jpg"), r.store.deletes)
        // Someone else's item: nothing deleted.
        val other = rig()
        assertEquals("never \"could not be saved\"", ClaimOutcome.Failed("Could not delete it. Try again."), other.editor.delete(session, "expense", obj("id" to "e2", "userId" to "u2")))
        assertTrue(other.sink.committed.isEmpty())
        val refused = rig().apply { sink.transactionErrors.addLast(Refusal("permission-denied")) }
        assertEquals(ClaimOutcome.Failed("Could not delete it. The server refused it."), refused.editor.delete(session, "expense", obj("id" to "e1", "userId" to "u1")))
    }

    @Test
    fun approveWritesEveryReviewInOneBatchWithServerReviewedAt() = runTest {
        val r = rig()
        val plan = obj(
            "writes" to listOf(obj("docId" to "priceWork_i1", "fields" to obj("itemId" to "i1", "decision" to "approved", "reviewedBy" to "u1"))),
            "message" to "Approved 1 of 1.",
        )
        assertEquals(ClaimOutcome.SavedWithMessage("Approved 1 of 1."), r.editor.approve(session, plan))
        val op = r.sink.batches.single().single()
        assertEquals("organizations/org1/payeClaimReviews/priceWork_i1", op.path)
        val fields = (op as us.projectplanner.android.data.write.SinkOp.SetDoc).fields
        assertEquals("SERVER_TIME", fields["reviewedAt"])
        assertEquals("u1", fields["updatedBy"])
    }

    @Test
    fun theReportIsSavedWithServerGeneratedAtAndReadBackFromTheServer() = runTest {
        val r = rig()
        val subject = obj("id" to "u1", "firstName" to "", "surname" to "", "email" to "pat@example.test")
        val outcome = r.editor.saveReport(session, "expense", subject, "GBP", "2026-11-25", "2026-12-24", emptyList())
        val (path, fields) = r.sink.sets.single()
        assertEquals("organizations/org1/payeClaimReports/new1", path)
        assertEquals("SERVER_TIME", fields["generatedAt"])
        // A person with no name is named by their email (`personSignatureName`, P79 (a)).
        assertEquals("pat@example.test", fields["userName"])
        assertEquals(listOf(path), r.reader.asked)
        assertEquals("new1", ((outcome as ClaimReportOutcome.Saved).report["id"] as JsonPrimitive).content)
    }

    private suspend fun Rig.report(end: String = "2026-12-24", onScreen: Boolean = true) =
        editor.saveReport(session, "expense", obj("id" to "u1", "email" to "pat@example.test"), "GBP", "2026-11-25", end, emptyList(), onScreen = { onScreen })

    private fun Rig.ids() = sink.sets.map { it.first.substringAfterLast('/') }

    /** RULEBOOK §1 "A save whose answer was lost": refused is "not saved" only when the server says it is not there. */
    @Test
    fun aRefusedReportIsWhatTheServerSaysItIs() = runTest {
        val r = rig()
        r.sink.answerAtOnce = Result.failure(Refusal("permission-denied"))
        assertEquals(ClaimReportOutcome.NotSaved(ClaimOutcome.Refused("not saved")), r.report())
        assertEquals("looked for by whose report it is", LookBy("userId", "u1"), r.sink.looked.single().second)
        assertTrue("nothing to read back", r.reader.asked.none { "payeClaimReports" in it })
        r.sink.serverSays = ServerCopy(ServerCopyState.UNREACHED)
        assertEquals(ClaimReportOutcome.Unknown("not known"), r.report())
        r.sink.serverSays = ServerCopy(ServerCopyState.FOUND, obj("userId" to "u1", "userName" to "pat@example.test", "companyName" to r.sink.sets.last().second["companyName"], "generatedBy" to "u1"))
        assertTrue(r.report() is ClaimReportOutcome.Saved)
        assertEquals("the refused one keeps nothing, the unknown one is the same document", listOf("new1", "new2", "new2"), r.ids())
    }

    /** The page closed before the answer: the next Generate of the same report gets it and saves no second one. */
    @Test
    fun aLateReportGoesToTheNextGenerateOfTheSameReport() = runTest {
        val r = rig()
        r.sink.answerAtOnce = null
        assertEquals(ClaimReportOutcome.Unknown("not known"), r.report())
        r.sink.finish!!(null)
        r.sink.answerAtOnce = Result.success(Unit)
        assertEquals("new1", ((r.report() as ClaimReportOutcome.Saved).report["id"] as JsonPrimitive).content)
        assertEquals(listOf("new1"), r.ids())
        // Seen: made again, it is a new report. Not seen, because the page had closed: the same one again.
        r.report(onScreen = false)
        r.report()
        assertEquals(listOf("new1", "new2"), r.ids())
    }

    /** The saved report is a frozen copy: it names the company as its record does now, not as the session opened with. */
    @Test
    fun theReportNamesTheCompanyFromItsRecordElseTheSession() = runTest {
        suspend fun company(read: DocumentRead): Any? {
            val r = rig()
            r.reader.answer = read
            r.editor.saveReport(session, "expense", obj("id" to "u1", "email" to "pat@example.test"), "GBP", "2026-11-25", "2026-12-24", emptyList())
            return r.sink.sets.single().second["companyName"]
        }
        assertEquals("Acme Renamed", company(DocumentRead.Found(mapOf("name" to "Acme Renamed"), fromCache = false)))
        assertEquals("Acme", company(DocumentRead.Failed(IllegalStateException("offline"))))
    }

    @Test
    fun aReportThatCannotBeReadBackStaysSaved() = runTest {
        val r = rig()
        r.reader.answer = DocumentRead.Failed(IllegalStateException("offline"))
        val outcome = r.editor.saveReport(session, "priceWork", obj("id" to "u1", "firstName" to "Pat", "surname" to "Paye"), "GBP", "2026-11-25", "2026-12-24", emptyList())
        assertEquals(ClaimReportOutcome.SavedNotReadBack, outcome)
        assertEquals("Pat Paye", r.sink.sets.single().second["userName"])
    }

    @Test
    fun anUploadThatFailsPartwayDeletesTheFilesAlreadyUploadedAndWritesNothing() = runTest {
        val r = rig()
        r.store.failPut = 2
        val outcome = r.editor.save(session, "expense", null, draft, emptyList(), listOf(photo(), photo(), photo()), obj(), emptyList(), "GBP")
        assertEquals(ClaimOutcome.Failed("This could not be saved. The server refused it."), outcome)
        assertEquals(listOf("organizations/org1/payeClaims/u1/u1_1.jpg"), r.store.puts)
        // The failed upload's path was recorded before it started, so it is tried too (that delete is harmless).
        assertEquals(listOf("organizations/org1/payeClaims/u1/u1_1.jpg", "organizations/org1/payeClaims/u1/u1_2.jpg"), r.store.deletes)
        assertTrue(r.sink.written.isEmpty())
    }

    @Test
    fun anUploadThatLandsAsCancelArrivesIsStillDeleted() = runTest {
        val r = rig()
        r.store.landsAsCancelled = 2
        val save = async { r.editor.save(session, "expense", null, draft, emptyList(), listOf(photo(), photo(), photo()), obj(), emptyList(), "GBP") }
        save.join()
        assertTrue(save.isCancelled)
        // Both objects are in Storage although only the first upload answered: both are deleted, nothing is written.
        assertEquals(listOf("organizations/org1/payeClaims/u1/u1_1.jpg", "organizations/org1/payeClaims/u1/u1_2.jpg"), r.store.puts)
        assertEquals(r.store.puts, r.store.deletes)
        assertTrue(r.sink.written.isEmpty())
    }

    @Test
    fun cancellingASaveMidUploadDeletesWhatItUploadedAndWritesNothing() = runTest {
        // All of it on the test's own clock. Waited for in real time, that clock could run on past the minute a file may stand still
        // (`UPLOAD_STALL_MS`) before Cancel: the save had then ended by itself, and its deletes were left to the app's scope.
        val r = rig(io = Dispatchers.Unconfined)
        r.store.hold = CompletableDeferred()
        val save = async { r.editor.save(session, "expense", null, draft, emptyList(), listOf(photo(), photo()), obj(), emptyList(), "GBP") }
        withTimeout(5_000) { r.store.holding.await() }
        // The first photo is in Storage; the second is still uploading when the person presses Cancel.
        assertEquals(1, r.store.puts.size)
        save.cancel()
        save.join()
        assertTrue("Cancel ended it, not the wait for a file that stands still", save.isCancelled)
        // The first upload and the cancelled second one (its path was recorded before it started) are both deleted.
        assertEquals(r.store.puts + "organizations/org1/payeClaims/u1/u1_2.jpg", r.store.deletes)
        assertTrue(r.sink.written.isEmpty())
    }

    @Test
    fun aPickedFileThatIsGoneIsRefusedNotUploaded() = runTest {
        val r = rig()
        val gone = photo().let { it.copy(source = it.source.copy(file = File(it.source.file.path + ".gone"))) }
        val outcome = r.editor.save(session, "expense", null, draft, emptyList(), listOf(gone), obj(), emptyList(), "GBP")
        // `uploadAllowed`'s own words for a file with no bytes.
        assertEquals(ClaimOutcome.Refused("This file is empty."), outcome)
        assertTrue(r.store.puts.isEmpty())
        assertTrue(r.sink.written.isEmpty())
    }
}
