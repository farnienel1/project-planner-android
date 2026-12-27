package us.projectplanner.android.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal
import us.projectplanner.android.data.write.TransactionScope
import us.projectplanner.android.data.write.WriteSink
import us.projectplanner.android.data.write.cannedUploadStalled
import us.projectplanner.android.data.write.cannedWriteRules
import us.projectplanner.android.rulebook.SubcontractorDocument
import java.io.File

/**
 * The sub contractor document editor's plumbing (parity A46, wave 6 slice 4a) against hand-canned rulebook answers: every
 * action is gated with `offlineAvailability`; an upload goes to `subcontractorDocumentStoragePath`, then ONE transaction
 * writes the builder's one field path with write metadata and the server's `updatedAt`; a full list, an `invalid`
 * answer or a deleted firm deletes the file again (when `fileDeletePermission` allows); a failed link deletes it only
 * when the server copy does not hold it; Remove deletes the file only when `fileDeletePermission` allows, else says
 * `FILE_KEPT_ON_REMOVE_COPY`. The real answers: `SubcontractorDocumentRulesTest`; the real security rules:
 * `SubcontractorDocumentsEmulatorTest`.
 */
class SubcontractorDocumentEditorTest {
    private class FakeStore : ObjectStore {
        val puts = mutableListOf<String>()
        val deletes = mutableListOf<String>()
        /** True: a put never finishes (until cancelled). */
        var hang = false
        override suspend fun put(path: String, file: File, contentType: String) {
            puts += path
            if (hang) awaitCancellation()
        }
        override suspend fun delete(path: String) { deletes += path }
    }

    private class FakeReader(var answer: DocumentRead) : DocumentReader {
        override suspend fun serverThenCache(path: String): DocumentRead = answer
        override suspend fun serverOnly(path: String): DocumentRead = answer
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

    private val session = Session("u1", "pat@example.test", "org1", "Acme", "Europe/London", "manager", obj("id" to "u1"), obj("role" to "manager"))
    private val firm = "organizations/org1/subcontractors/s1"
    private val newFile = "organizations/org1/subcontractors/s1/documents/u1_1000.pdf"

    /** What the canned add builder answers: `added`, `refused` or `invalid` (`alreadyLinked` when the stored firm says `linked`). */
    private var addOutcome = "added"
    private var expiryOutcome = "changed"
    private var deleteAllowed = true
    /** False: the add builder has no answer (a rulebook failure inside the transaction). */
    private var addAnswered = true
    private val builderInputs = mutableListOf<JsonObject>()
    /** The stored firm each run of the add builder was given. */
    private val storedInputs = mutableListOf<JsonObject>()

    /**
     * A sink whose next transaction meets contention, as Firestore's SDK does: the body runs once on the stored copy and
     * its writes are thrown away, [between] changes the stored firm (another device), then the body runs again and commits.
     */
    private class ContentionSink(val inner: FakeSink, val between: () -> Unit) : WriteSink by inner {
        var contended = false
        override fun runTransaction(body: (TransactionScope) -> Unit, onComplete: (Throwable?) -> Unit) {
            if (!contended) {
                contended = true
                body(object : TransactionScope {
                    override fun read(path: String): JsonObject? = inner.docs[path]
                    override fun set(path: String, fields: Map<String, Any?>) = Unit
                    override fun setMerge(path: String, fields: Map<String, Any?>) = Unit
                    override fun update(path: String, fields: Map<String, Any?>) = Unit
                    override fun delete(path: String) = Unit
                })
                between()
            }
            inner.runTransaction(body, onComplete)
        }
    }

    private fun answers(online: String = "onlineOnly"): Map<String, (JsonArray) -> JsonElement> = cannedWriteRules + cannedUploadStalled + mapOf<String, (JsonArray) -> JsonElement>(
        "offlineAvailability" to { _ -> JsonPrimitive(online) },
        "OFFLINE_ONLINE_ONLY_MESSAGE" to { _ -> JsonPrimitive("Connect to the internet to change this") },
        "SUBCONTRACTOR_DOCUMENTS_FULL_MESSAGE" to { _ -> JsonPrimitive("A subcontractor can hold up to 20 documents of each kind. Remove an old one first.") },
        "SUBCONTRACTOR_DOCUMENT_EXPIRY_INVALID_MESSAGE" to { _ -> JsonPrimitive("Enter the expiry date as a date, or leave it empty.") },
        "ORG_COMPLIANCE_MESSAGES" to { _ -> JsonObject(mapOf("missing" to JsonPrimitive("Removed elsewhere."))) },
        "FILE_KEPT_ON_REMOVE_COPY" to { _ -> JsonPrimitive("Removed from this list. The file itself is kept so an admin can restore it.") },
        "UPLOAD_HEAD_BYTES" to { _ -> JsonPrimitive(4) },
        "uploadAllowed" to { a ->
            if (a[0].jsonObject["sizeBytes"]?.jsonPrimitive?.content == "0") obj("allowed" to false, "reason" to "empty", "message" to "This file is empty.")
            else obj("allowed" to true, "contentType" to "application/pdf")
        },
        "uploadFileExtension" to { _ -> JsonPrimitive("pdf") },
        "subcontractorDocumentStoragePath" to { a ->
            val input = a[0].jsonObject
            JsonPrimitive("organizations/${input.str("organizationId")}/subcontractors/${input.str("subcontractorId")}/documents/${input.str("uid")}_${input.str("unixMs")}.${input.str("extension")}")
        },
        "subcontractorDocumentAddWriteFields" to { a ->
            builderInputs += a[1].jsonObject
            storedInputs += a[0].jsonObject
            val linked = (a[0].jsonObject["linked"] as? JsonPrimitive)?.content == "true"
            val outcome = if (linked) "alreadyLinked" else addOutcome
            if (outcome == "added") obj("set" to obj("fieldPath" to "documents.insurance", "value" to listOf(obj("id" to "old"), a[1].jsonObject["entry"])), "outcome" to "added")
            else obj("set" to null, "outcome" to outcome)
        },
        "subcontractorDocumentExpiryWriteFields" to { a ->
            builderInputs += a[1].jsonObject
            if (expiryOutcome == "changed") obj("set" to obj("fieldPath" to "documents.rams", "value" to listOf(obj("id" to "d1", "expiresOn" to a[1].jsonObject["expiresOn"]))), "outcome" to "changed")
            else obj("set" to null, "outcome" to expiryOutcome)
        },
        "subcontractorDocumentRemoveWriteFields" to { a ->
            if (a[1].jsonObject.str("entryId") == "d1") obj("set" to obj("fieldPath" to "documents.rams", "value" to listOf<Any>()), "removedPath" to "organizations/org1/subcontractors/s1/documents/u9_5.pdf")
            else obj("set" to null, "removedPath" to null)
        },
        "taskViewerRole" to { _ -> obj("isSuperAdmin" to false, "isAdmin" to false, "isManager" to true, "isOperativeMode" to false) },
        "fileDeletePermission" to { _ -> obj("allowed" to deleteAllowed) },
    )

    private fun JsonObject.str(key: String) = (this[key] as JsonPrimitive).content

    private class Rig(val editor: SubcontractorDocumentEditor, val sink: FakeSink, val store: FakeStore, val reader: FakeReader)

    private fun rig(online: Boolean = true, firmExists: Boolean = true, contention: ((FakeSink) -> Unit)? = null): Rig {
        val engine = CannedEngine(if (addAnswered) answers() else answers() - "subcontractorDocumentAddWriteFields")
        val sink = FakeSink()
        if (firmExists) sink.docs[firm] = obj("name" to "Acme")
        val store = FakeStore()
        val reader = FakeReader(DocumentRead.Found(mapOf("name" to "Acme"), fromCache = false))
        val writeSink: WriteSink = contention?.let { change -> ContentionSink(sink) { change(sink) } } ?: sink
        val editor = SubcontractorDocumentEditor(
            engine, FirestoreWriter(engine, writeSink, PendingWrites(), waitMillis = 1_000), reader, StorageUploader(engine, store, Dispatchers.Unconfined),
            OfflineGate(engine), MutableStateFlow(online), nowMs = { 1_000L },
        )
        return Rig(editor, sink, store, reader)
    }

    private fun pdf(bytes: ByteArray = "%PDF-1.4".toByteArray()): UploadSource {
        val file = File.createTempFile("doc", ".pdf").apply { deleteOnExit(); writeBytes(bytes) }
        return UploadSource(file, "Cover.pdf", "application/pdf", photo = false)
    }

    private val document = SubcontractorDocument("d1", "organizations/org1/subcontractors/s1/documents/u9_5.pdf", "Old.pdf", "application/pdf", 5, "u9", null)

    @Test
    fun offlineEveryActionIsRefusedWithTheRulebooksWordsAndNothingIsWritten() = runTest {
        val r = rig(online = false)
        val expected = DocumentOutcome.Offline("Connect to the internet to change this")
        assertEquals(expected, r.editor.upload(session, "s1", "insurance", pdf(), "Cover.pdf", null))
        assertEquals(expected, r.editor.setExpiry(session, "s1", "rams", "d1", "2027-01-01"))
        assertEquals(expected, r.editor.remove(session, "s1", "rams", document))
        assertTrue(r.store.puts.isEmpty())
        assertEquals(0, r.sink.transactionRuns)
    }

    @Test
    fun anUploadGoesToTheRulebooksPathThenOneTransactionLinksItWithServerUpdatedAt() = runTest {
        val r = rig()
        assertEquals(DocumentOutcome.Saved, r.editor.upload(session, "s1", "insurance", pdf(), "Cover.pdf", "2027-01-01"))
        assertEquals(listOf(newFile), r.store.puts)
        val entry = builderInputs.single()["entry"]!!.jsonObject
        assertEquals(newFile, entry.str("path"))
        assertEquals("Cover.pdf", entry.str("name"))
        assertEquals("application/pdf", entry.str("contentType"))
        assertEquals("1000", entry.str("uploadedAtMs"))
        assertEquals("u1", entry.str("uploadedBy"))
        assertEquals("2027-01-01", entry.str("expiresOn"))
        assertEquals("8", entry.str("sizeBytes"))
        val (path, fields) = r.sink.committedUpdates.single()
        assertEquals(firm, path)
        assertEquals(setOf("documents.insurance", "updatedBy", "updatedFrom", "updatedAt"), fields.keys)
        assertEquals("SERVER_TIME", fields["updatedAt"])
        assertEquals("android", fields["updatedFrom"])
        assertEquals(2, (fields["documents.insurance"] as List<*>).size)
        assertTrue(r.store.deletes.isEmpty())
    }

    @Test
    fun aFullListIsRefusedWithTheRulebooksWordsAndTheFileDeletedAgain() = runTest {
        addOutcome = "refused"
        val r = rig()
        assertEquals(
            DocumentOutcome.Refused("A subcontractor can hold up to 20 documents of each kind. Remove an old one first."),
            r.editor.upload(session, "s1", "insurance", pdf(), "Cover.pdf", null),
        )
        assertTrue(r.sink.committedUpdates.isEmpty())
        assertEquals(listOf(newFile), r.store.deletes)
    }

    @Test
    fun anInvalidAnswerWritesNothingAndDeletesTheFile() = runTest {
        addOutcome = "invalid"
        val r = rig()
        assertEquals(DocumentOutcome.NotSaved, r.editor.upload(session, "s1", "insurance", pdf(), "Cover.pdf", null))
        assertTrue(r.sink.committedUpdates.isEmpty())
        assertEquals(listOf(newFile), r.store.deletes)
    }

    @Test
    fun aFileTheUploaderMayNoLongerDeleteIsKept() = runTest {
        addOutcome = "refused"
        deleteAllowed = false
        val r = rig()
        r.editor.upload(session, "s1", "insurance", pdf(), "Cover.pdf", null)
        assertTrue(r.store.deletes.isEmpty())
    }

    @Test
    fun aFirmDeletedElsewhereIsNeverRecreatedAndTheFileIsDeleted() = runTest {
        val r = rig(firmExists = false)
        assertEquals(DocumentOutcome.Refused("This was deleted on another device."), r.editor.upload(session, "s1", "insurance", pdf(), "Cover.pdf", null))
        assertTrue(r.sink.committedUpdates.isEmpty())
        assertTrue(r.sink.committed.flatten().isEmpty())
        assertEquals(listOf(newFile), r.store.deletes)
    }

    @Test
    fun aFailedLinkDeletesTheFileOnlyWhenTheServerCopyDoesNotHoldIt() = runTest {
        val r = rig()
        r.sink.transactionErrors.addLast(Refusal("permission-denied"))
        val first = r.editor.upload(session, "s1", "insurance", pdf(), "Cover.pdf", null)
        assertEquals(DocumentOutcome.Failed("This document could not be saved. The server refused it."), first)
        assertEquals(listOf(newFile), r.store.deletes)

        val kept = rig()
        kept.sink.transactionErrors.addLast(Refusal("unavailable"))
        kept.reader.answer = DocumentRead.Found(mapOf("name" to "Acme", "linked" to true), fromCache = false)
        kept.editor.upload(session, "s1", "insurance", pdf(), "Cover.pdf", null)
        assertTrue("a file the server already links is kept", kept.store.deletes.isEmpty())

        val unread = rig()
        unread.sink.transactionErrors.addLast(Refusal("unavailable"))
        unread.reader.answer = DocumentRead.Failed(IllegalStateException("offline"))
        unread.editor.upload(session, "s1", "insurance", pdf(), "Cover.pdf", null)
        assertTrue("a failed re-read keeps the file", unread.store.deletes.isEmpty())
    }

    @Test
    fun aTransactionRerunOnContentionAsksTheBuilderAgainWithTheNewStoredCopy() = runTest {
        val r = rig(contention = { sink -> sink.docs[firm] = obj("name" to "Acme", "otherDevice" to "added a document") })
        assertEquals(DocumentOutcome.Saved, r.editor.upload(session, "s1", "insurance", pdf(), "Cover.pdf", null))
        assertEquals("the builder ran once per attempt", 2, storedInputs.size)
        assertEquals(null, storedInputs.first()["otherDevice"])
        assertEquals("added a document", storedInputs.last().str("otherDevice"))
        assertEquals("one write, from the second run", 1, r.sink.committedUpdates.size)
        assertEquals(listOf(newFile), r.store.puts)
        assertTrue(r.store.deletes.isEmpty())
    }

    @Test
    fun noRulebookAnswerInsideTheTransactionWritesNothingAndDeletesTheFile() = runTest {
        addAnswered = false
        val r = rig()
        assertEquals(DocumentOutcome.RulesUnavailable, r.editor.upload(session, "s1", "insurance", pdf(), "Cover.pdf", null))
        assertTrue(r.sink.committedUpdates.isEmpty())
        assertEquals(listOf(newFile), r.store.deletes)
    }

    @Test
    fun aCancelledUploadDeletesThePathItStartedAndRethrows() = runTest {
        val r = rig()
        r.store.hang = true
        val job = launch { r.editor.upload(session, "s1", "insurance", pdf(), "Cover.pdf", null) }
        while (r.store.puts.isEmpty()) yield()
        job.cancelAndJoin()
        assertTrue(job.isCancelled)
        assertEquals(listOf(newFile), r.store.deletes)
        assertEquals(0, r.sink.transactionRuns)
    }

    /** Known issue #1549: on a dead signal it ends after a minute with nothing sent, and leaves no file behind. */
    @Test
    fun aDocumentThatStandsStillIsGivenUp() = runTest {
        val r = rig()
        r.store.hang = true
        val outcome = withTimeoutOrNull(10 * 60_000L) { r.editor.upload(session, "s1", "insurance", pdf(), "Cover.pdf", null) }
        assertEquals(DocumentOutcome.Failed("Cover.pdf stopped uploading. Check your connection and retry.", named = true), outcome)
        assertEquals("a minute after it stood still", 60_000L, testScheduler.currentTime)
        assertEquals(listOf(newFile), r.store.deletes)
        assertEquals(0, r.sink.transactionRuns)
    }

    @Test
    fun aFileUploadAllowedRefusesIsNeitherUploadedNorLinked() = runTest {
        val r = rig()
        assertEquals(DocumentOutcome.Refused("This file is empty."), r.editor.upload(session, "s1", "insurance", pdf(ByteArray(0)), "Cover.pdf", null))
        assertTrue(r.store.puts.isEmpty())
        assertEquals(0, r.sink.transactionRuns)
    }

    @Test
    fun editExpiryWritesTheBuildersListAndWordsEachOutcome() = runTest {
        val r = rig()
        assertEquals(DocumentOutcome.Saved, r.editor.setExpiry(session, "s1", "rams", "d1", "2027-01-01"))
        val (path, fields) = r.sink.committedUpdates.single()
        assertEquals(firm, path)
        assertEquals(setOf("documents.rams", "updatedBy", "updatedFrom", "updatedAt"), fields.keys)
        assertEquals("2027-01-01", builderInputs.single().str("expiresOn"))

        expiryOutcome = "missing"
        assertEquals(DocumentOutcome.DocumentGone("Removed elsewhere."), rig().editor.setExpiry(session, "s1", "rams", "zz", null))
        expiryOutcome = "invalid"
        assertEquals(DocumentOutcome.Refused("Enter the expiry date as a date, or leave it empty."), rig().editor.setExpiry(session, "s1", "rams", "d1", "bad"))
        expiryOutcome = "unchanged"
        val same = rig()
        assertEquals(DocumentOutcome.Saved, same.editor.setExpiry(session, "s1", "rams", "d1", null))
        assertTrue(same.sink.committedUpdates.isEmpty())
    }

    @Test
    fun removeUnlinksThenDeletesTheFileOnlyWhenAllowed() = runTest {
        val r = rig()
        assertEquals(DocumentOutcome.Saved, r.editor.remove(session, "s1", "rams", document))
        assertEquals(setOf("documents.rams", "updatedBy", "updatedFrom", "updatedAt"), r.sink.committedUpdates.single().second.keys)
        assertEquals(listOf(document.path), r.store.deletes)

        deleteAllowed = false
        val kept = rig()
        assertEquals(
            DocumentOutcome.SavedFileKept("Removed from this list. The file itself is kept so an admin can restore it."),
            kept.editor.remove(session, "s1", "rams", document),
        )
        assertEquals(1, kept.sink.committedUpdates.size)
        assertTrue(kept.store.deletes.isEmpty())

        val gone = rig()
        assertEquals(DocumentOutcome.Saved, gone.editor.remove(session, "s1", "rams", document.copy(id = "zz")))
        assertTrue(gone.sink.committedUpdates.isEmpty())
        assertTrue(gone.store.deletes.isEmpty())
    }

    @Test
    fun aRefusedRemovalSaysTheDocumentWasNotRemovedAndWhy() = runTest {
        val r = rig().apply { sink.transactionErrors.addLast(Refusal("permission-denied")) }
        assertEquals(DocumentOutcome.Failed("The document could not be removed. The server refused it."), r.editor.remove(session, "s1", "rams", document))
        assertTrue(r.store.deletes.isEmpty())
    }

    /** Two uploads that start in one millisecond: two files, two entries, never the one in the other's place. */
    @Test
    fun twoDocumentsOfOneMillisecondAreTwoFiles() = runTest {
        val r = rig()
        repeat(2) { r.editor.upload(session, "s1", "insurance", pdf(), "Cover.pdf", null) }
        assertEquals(listOf(newFile, newFile.replace("_1000", "_1001")), r.store.puts)
        assertEquals(r.store.puts, builderInputs.map { it["entry"]!!.jsonObject.str("path") })
    }
}
