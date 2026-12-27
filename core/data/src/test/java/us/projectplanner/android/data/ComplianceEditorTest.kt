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
import kotlinx.serialization.json.jsonArray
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
import us.projectplanner.android.data.write.cannedUploadStalled
import us.projectplanner.android.data.write.cannedWriteRules
import us.projectplanner.android.rulebook.OrgComplianceDetails
import java.io.File

/**
 * The insurance & accreditations editor's plumbing (parity A47) against hand-canned rulebook answers: it gates every
 * save with `offlineAvailability`, checks the form before any upload, uploads to `orgComplianceStoragePath`, runs ONE
 * transaction that merge-sets exactly `orgComplianceMergePayload(set)` with write metadata and the server `updatedAt`,
 * and deletes a file only when it is nobody's (`orgCompliancePathLinked` on a server read). The real answers:
 * `OrgComplianceWriteRulesTest` (emulator); the real security rules: `OrgComplianceRulesEmulatorTest`.
 */
class ComplianceEditorTest {
    private class FakeStore : ObjectStore {
        val puts = mutableListOf<String>()
        val deletes = mutableListOf<String>()
        var failPut = false
        /** True: a put never finishes (until cancelled). */
        var hang = false
        override suspend fun put(path: String, file: File, contentType: String) {
            if (failPut) throw storageRefused()
            puts += path
            if (hang) awaitCancellation()
        }
        override suspend fun delete(path: String) { deletes += path }
    }

    private class FakeReader(var answer: DocumentRead) : DocumentReader {
        val asked = mutableListOf<String>()
        override suspend fun serverThenCache(path: String): DocumentRead = answer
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

    private val session = Session("u1", "admin@example.test", "org1", "Acme", "Europe/London", "admin", obj("id" to "u1"), obj())
    private val docPath = "organizations/org1/orgCompliance/documents"
    private val details = OrgComplianceDetails("public_liability", "PL 2026", "Aviva", "P-1", "10,000,000", "2027-03-31")
    /** The document as the form opened it: another title. */
    private val opened = details.copy(title = "PL 2025")

    // What the canned rulebook says; each test changes what it needs.
    private var validation: String? = null
    private var addOutcome = "added"
    private var addError: String? = null
    private var updateOutcome = "changed"
    private var updateError: String? = null
    private var replaceOutcome = "replaced"
    private var removeGone = false
    private var linked: Boolean? = false
    private val builderInputs = mutableListOf<Pair<String, JsonElement>>()

    private fun plan(section: String, value: JsonElement?, outcome: String?, error: String?, oldKey: String? = null, oldPath: String? = null): JsonObject {
        val map = mutableMapOf<String, JsonElement>(
            "set" to (value?.let { obj("section" to section, "value" to it) } ?: JsonNull),
            "error" to (error?.let(::JsonPrimitive) ?: JsonNull),
        )
        outcome?.let { map["outcome"] = JsonPrimitive(it) }
        oldKey?.let { map[it] = oldPath?.let(::JsonPrimitive) ?: JsonNull }
        return JsonObject(map)
    }

    private fun answers(availability: String): Map<String, (JsonArray) -> JsonElement> = cannedWriteRules + cannedUploadStalled + mapOf<String, (JsonArray) -> JsonElement>(
        "offlineAvailability" to { _ -> JsonPrimitive(availability) },
        "OFFLINE_ONLINE_ONLY_MESSAGE" to { _ -> JsonPrimitive("Connect to the internet to change this") },
        "orgComplianceTodayKey" to { _ -> JsonPrimitive("2026-12-11") },
        "orgComplianceDocumentPath" to { a -> JsonPrimitive("organizations/${a[0].jsonPrimitive.content}/orgCompliance/documents") },
        "orgComplianceDetailsError" to { _ -> validation?.let(::JsonPrimitive) ?: JsonNull },
        // Upload checks: a PDF.
        "UPLOAD_HEAD_BYTES" to { _ -> JsonPrimitive(4) },
        "detectUploadContentType" to { _ -> JsonPrimitive("application/pdf") },
        "uploadAllowed" to { a ->
            if (a[0].jsonObject["fileName"]?.jsonPrimitive?.content == "virus.exe") obj("allowed" to false, "reason" to "type_not_allowed", "message" to "Use a photo or a PDF.")
            else obj("allowed" to true, "contentType" to "application/pdf")
        },
        "uploadFileExtension" to { _ -> JsonPrimitive("pdf") },
        "orgComplianceStoragePath" to { a ->
            val i = a[0].jsonObject
            JsonPrimitive("organizations/${i["organizationId"]!!.jsonPrimitive.content}/compliance/${i["uid"]!!.jsonPrimitive.content}_${i["unixMs"]!!.jsonPrimitive.content}.${i["extension"]!!.jsonPrimitive.content}")
        },
        "orgComplianceFileName" to { a -> a[0] },
        "orgComplianceAddWriteFields" to { a ->
            builderInputs += "add" to a[1]
            val input = a[1].jsonObject
            val stored = (a[0] as? JsonObject)?.get("documents")?.jsonObject?.get("insurance")?.jsonArray.orEmpty()
            val section = input["section"]!!.jsonPrimitive.content
            if (addOutcome == "added") plan(section, JsonArray(stored + input["file"]!!), "added", null)
            else plan(section, null, addOutcome, addError)
        },
        "orgComplianceUpdateWriteFields" to { a ->
            builderInputs += "update" to a[1]
            val section = a[1].jsonObject["section"]!!.jsonPrimitive.content
            if (updateOutcome == "changed") plan(section, JsonArray(listOf(obj("id" to "e1", "title" to "New"))), "changed", null)
            else plan(section, null, updateOutcome, updateError)
        },
        "orgComplianceReplaceWriteFields" to { a ->
            builderInputs += "replace" to a[1]
            val input = a[1].jsonObject
            val section = input["section"]!!.jsonPrimitive.content
            if (replaceOutcome == "replaced") plan(section, JsonArray(listOf(input["file"]!!)), "replaced", null, "replacedPath", "organizations/org1/compliance/u9_1.pdf")
            else plan(section, null, replaceOutcome, "This document was removed on another device.", "replacedPath", null)
        },
        "orgComplianceRemoveWriteFields" to { a ->
            builderInputs += "remove" to a[1]
            val section = a[1].jsonObject["section"]!!.jsonPrimitive.content
            if (removeGone) plan(section, null, null, null, "removedPath", null)
            else plan(section, JsonArray(emptyList()), null, null, "removedPath", "organizations/org1/compliance/u9_1.pdf")
        },
        "orgComplianceMergePayload" to { a ->
            val set = a[0].jsonObject
            obj("documents" to obj(set["section"]!!.jsonPrimitive.content to set["value"]))
        },
        "orgCompliancePathLinked" to { _ -> linked?.let(::JsonPrimitive) ?: JsonNull },
    )

    private class Rig(val editor: ComplianceEditor, val sink: FakeSink, val store: FakeStore, val reader: FakeReader, val engine: CannedEngine)

    private fun rig(online: Boolean = true, availability: String = "onlineOnly"): Rig {
        val engine = CannedEngine(answers(availability))
        val sink = FakeSink()
        val store = FakeStore()
        val reader = FakeReader(DocumentRead.Found(mapOf("documents" to mapOf("insurance" to emptyList<Any>())), fromCache = false))
        val editor = ComplianceEditor(
            engine, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), reader, StorageUploader(engine, store, Dispatchers.Unconfined),
            OfflineGate(engine), MutableStateFlow(online), nowMs = { 5_000L },
        )
        return Rig(editor, sink, store, reader, engine)
    }

    private fun pdf(name: String = "PL certificate.pdf"): UploadSource {
        val file = File.createTempFile("pick", ".pdf").apply { deleteOnExit(); writeBytes("%PDF-1.7".toByteArray()) }
        return UploadSource(file, name, "application/pdf", photo = false)
    }

    private val newPath = "organizations/org1/compliance/u1_5000.pdf"

    /** Known issue #1549: on a dead signal it ends after a minute with nothing sent, and leaves no file behind. */
    @Test
    fun aDocumentThatStandsStillIsGivenUp() = runTest {
        val r = rig()
        r.store.hang = true
        val outcome = withTimeoutOrNull(10 * 60_000L) { r.editor.add(session, "insurance", details, pdf()) }
        assertEquals(ComplianceOutcome.Failed("PL certificate.pdf stopped uploading. Check your connection and retry."), outcome)
        assertEquals("a minute after it stood still", 60_000L, testScheduler.currentTime)
        assertEquals(listOf(newPath), r.store.deletes)
        assertEquals(0, r.sink.transactionRuns)
    }

    @Test
    fun offlineEverySaveIsRefusedWithTheRulebooksWordsAndNothingIsUploadedOrWritten() = runTest {
        val r = rig(online = false)
        val expected = ComplianceOutcome.Offline("Connect to the internet to change this")
        assertEquals(expected, r.editor.add(session, "insurance", details, pdf()))
        assertEquals(expected, r.editor.replace(session, "insurance", "e1", details, opened, pdf()))
        assertEquals(expected, r.editor.update(session, "insurance", "e1", details, opened))
        assertEquals(expected, r.editor.remove(session, "insurance", "e1"))
        assertTrue(r.store.puts.isEmpty())
        assertEquals(0, r.sink.transactionRuns)
    }

    @Test
    fun noOfflineAnswerIsRulesUnavailable() = runTest {
        val engine = CannedEngine(answers("onlineOnly") - "offlineAvailability")
        val editor = ComplianceEditor(
            engine, FirestoreWriter(engine, FakeSink(), PendingWrites()), FakeReader(DocumentRead.Missing),
            StorageUploader(engine, FakeStore()), OfflineGate(engine), MutableStateFlow(true),
        )
        assertEquals(ComplianceOutcome.RulesUnavailable, editor.remove(session, "insurance", "e1"))
    }

    @Test
    fun addUploadsToTheRulebooksPathThenMergeSetsExactlyTheMergePayloadWithMetadata() = runTest {
        val r = rig()
        assertEquals(ComplianceOutcome.Saved, r.editor.add(session, "insurance", details, pdf()))
        assertEquals(listOf(newPath), r.store.puts)
        assertEquals(1, r.sink.committedMerges.size)
        val (path, fields) = r.sink.committedMerges.single()
        assertEquals(docPath, path)
        assertEquals(setOf("documents", "updatedBy", "updatedFrom", "updatedAt"), fields.keys)
        assertEquals("u1", fields["updatedBy"])
        assertEquals("android", fields["updatedFrom"])
        assertEquals("SERVER_TIME", fields["updatedAt"])
        // The builder got the uploaded file as iOS passes it, the details as typed and today in the organisation's zone.
        val input = builderInputs.single { it.first == "add" }.second.jsonObject
        assertEquals("2026-12-11", input["todayKey"]!!.jsonPrimitive.content)
        assertEquals("10,000,000", input["details"]!!.jsonObject["coverAmount"]!!.jsonPrimitive.content)
        val file = input["file"]!!.jsonObject
        assertEquals(newPath, file["path"]!!.jsonPrimitive.content)
        assertEquals("PL certificate.pdf", file["fileName"]!!.jsonPrimitive.content)
        assertEquals("application/pdf", file["contentType"]!!.jsonPrimitive.content)
        assertEquals("5000", file["uploadedAtMs"]!!.jsonPrimitive.content)
        assertEquals("u1", file["uploadedBy"]!!.jsonPrimitive.content)
        // The stored list is the builder's (merged into the document, nothing else).
        val stored = r.sink.docs.getValue(docPath)["documents"]!!.jsonObject["insurance"]!!.jsonArray
        assertEquals(newPath, stored.single().jsonObject["path"]!!.jsonPrimitive.content)
        assertTrue(r.store.deletes.isEmpty())
    }

    @Test
    fun aSecondAddIsBuiltFromTheStoredDocumentSoBothAreKept() = runTest {
        val r = rig()
        r.sink.docs[docPath] = obj("documents" to obj("insurance" to listOf(obj("path" to "organizations/org1/compliance/other_1.pdf"))))
        assertEquals(ComplianceOutcome.Saved, r.editor.add(session, "insurance", details, pdf()))
        val stored = r.sink.docs.getValue(docPath)["documents"]!!.jsonObject["insurance"]!!.jsonArray
        assertEquals(listOf("organizations/org1/compliance/other_1.pdf", newPath), stored.map { it.jsonObject["path"]!!.jsonPrimitive.content })
    }

    @Test
    fun aFormProblemIsTheRulebooksWordsBeforeAnyUpload() = runTest {
        val r = rig()
        validation = "Enter a name."
        assertEquals(ComplianceOutcome.Refused("Enter a name."), r.editor.add(session, "insurance", details, pdf()))
        assertEquals(ComplianceOutcome.Refused("Enter a name."), r.editor.update(session, "insurance", "e1", details, opened))
        assertTrue(r.store.puts.isEmpty())
        assertEquals(0, r.sink.transactionRuns)
    }

    @Test
    fun aRefusedFileIsUploadAllowedsWordsAndNothingIsWritten() = runTest {
        val r = rig()
        assertEquals(ComplianceOutcome.Refused("Use a photo or a PDF."), r.editor.add(session, "insurance", details, pdf("virus.exe")))
        assertTrue(r.store.puts.isEmpty())
        assertEquals(0, r.sink.transactionRuns)
    }

    @Test
    fun aFullSectionWritesNothingAndDeletesTheNewFile() = runTest {
        val r = rig()
        addOutcome = "refused"
        addError = "A section can hold up to 50 documents. Remove an old one first."
        assertEquals(ComplianceOutcome.Refused("A section can hold up to 50 documents. Remove an old one first."), r.editor.add(session, "insurance", details, pdf()))
        assertTrue(r.sink.committedMerges.isEmpty())
        assertEquals(listOf(newPath), r.store.deletes)
    }

    @Test
    fun alreadyLinkedIsSavedAndTheFileKept() = runTest {
        val r = rig()
        addOutcome = "alreadyLinked"
        assertEquals(ComplianceOutcome.Saved, r.editor.add(session, "insurance", details, pdf()))
        assertTrue(r.sink.committedMerges.isEmpty())
        assertTrue(r.store.deletes.isEmpty())
    }

    @Test
    fun aRefusedTransactionDeletesTheNewFileOnlyWhenTheServerCopyDoesNotNameIt() = runTest {
        val r = rig()
        r.sink.transactionErrors.addLast(Refusal("permission-denied"))
        linked = false
        assertEquals(ComplianceOutcome.Failed("This document could not be saved. The server refused it."), r.editor.add(session, "insurance", details, pdf()))
        assertEquals(listOf(docPath), r.reader.asked)
        assertEquals(listOf(newPath), r.store.deletes)

        val kept = rig()
        kept.sink.transactionErrors.addLast(Refusal("unavailable"))
        linked = true // a lost answer: the first attempt committed
        kept.editor.add(session, "insurance", details, pdf())
        assertTrue(kept.store.deletes.isEmpty())

        val unread = rig()
        unread.sink.transactionErrors.addLast(Refusal("unavailable"))
        unread.reader.answer = DocumentRead.Failed(IllegalStateException("offline"))
        linked = false
        unread.editor.add(session, "insurance", details, pdf())
        assertTrue(unread.store.deletes.isEmpty())
    }

    @Test
    fun noBuilderAnswerIsRulesUnavailableAndNothingIsWritten() = runTest {
        val engine = CannedEngine(answers("onlineOnly") - "orgComplianceAddWriteFields")
        val store = FakeStore()
        val sink = FakeSink()
        val editor = ComplianceEditor(
            engine, FirestoreWriter(engine, sink, PendingWrites()), FakeReader(DocumentRead.Missing), StorageUploader(engine, store),
            OfflineGate(engine), MutableStateFlow(true), nowMs = { 5_000L },
        )
        linked = false
        assertEquals(ComplianceOutcome.RulesUnavailable, editor.add(session, "insurance", details, pdf()))
        assertTrue(sink.committedMerges.isEmpty())
        assertEquals(listOf(newPath), store.deletes)
    }

    @Test
    fun aFailedUploadWritesNothing() = runTest {
        val r = rig()
        r.store.failPut = true
        assertEquals(ComplianceOutcome.Failed("This document could not be saved. The server refused it."), r.editor.add(session, "insurance", details, pdf()))
        assertEquals(0, r.sink.transactionRuns)
        assertEquals("it may have landed all the same, its answer lost", listOf(newPath), r.store.deletes)
    }

    /** Known issue #1749: the form is closed, or another company opened, as the last of the file goes up. */
    @Test
    fun anUploadStoppedOnItsWayDeletesWhatLanded() = runTest {
        val r = rig()
        r.store.hang = true
        val job = launch { r.editor.replace(session, "insurance", "e1", details, opened, pdf()) }
        while (r.store.puts.isEmpty()) yield()
        job.cancelAndJoin()
        assertEquals(listOf(newPath) to 0, r.store.deletes to r.sink.transactionRuns)
    }

    @Test
    fun replaceWritesTheNewFileAndDeletesTheOldOneOnlyWhenNoEntryNamesIt() = runTest {
        val r = rig()
        linked = false
        assertEquals(ComplianceOutcome.Saved, r.editor.replace(session, "insurance", "e1", details, opened, pdf()))
        assertEquals("e1", builderInputs.single { it.first == "replace" }.second.jsonObject["entryId"]!!.jsonPrimitive.content)
        assertEquals(1, r.sink.committedMerges.size)
        assertEquals(listOf("organizations/org1/compliance/u9_1.pdf"), r.store.deletes)

        val still = rig()
        linked = true
        still.editor.replace(session, "insurance", "e1", details, opened, pdf())
        assertTrue(still.store.deletes.isEmpty())
    }

    @Test
    fun replacingADocumentRemovedElsewhereSaysSoAndDeletesTheNewFile() = runTest {
        val r = rig()
        replaceOutcome = "missing"
        assertEquals(ComplianceOutcome.Refused("This document was removed on another device."), r.editor.replace(session, "insurance", "e1", details, opened, pdf()))
        assertTrue(r.sink.committedMerges.isEmpty())
        assertEquals(listOf(newPath), r.store.deletes)
    }

    @Test
    fun editDetailsWritesTheBuildersListWithTheEditorAndItsTime() = runTest {
        val r = rig()
        assertEquals(ComplianceOutcome.Saved, r.editor.update(session, "insurance", "e1", details, opened))
        val input = builderInputs.single { it.first == "update" }.second.jsonObject
        assertEquals("5000", input["updatedAtMs"]!!.jsonPrimitive.content)
        assertEquals("u1", input["updatedBy"]!!.jsonPrimitive.content)
        assertEquals(docPath, r.sink.committedMerges.single().first)
        assertTrue(r.store.puts.isEmpty())
    }

    /** Known issue #1593: with the document as the form opened it, the rulebook saves only what this person changed (1.198.0). */
    @Test
    fun editAndReplaceSayHowTheFormOpenedTheDocument() = runTest {
        val r = rig()
        r.editor.update(session, "insurance", "e1", details, opened)
        r.editor.replace(session, "insurance", "e1", details, opened, pdf())
        val asOpened = obj("docType" to opened.docType, "title" to opened.title, "issuer" to opened.issuer, "reference" to opened.reference, "coverAmount" to opened.coverAmount, "expiresOn" to opened.expiresOn)
        for (change in listOf("update", "replace")) {
            val input = builderInputs.single { it.first == change }.second.jsonObject
            assertEquals(change, asOpened, input["opened"])
            assertEquals(change, details.title, input["details"]!!.jsonObject["title"]!!.jsonPrimitive.content)
        }
    }

    @Test
    fun editWithNothingChangedWritesNothingAndAMissingDocumentSaysSo() = runTest {
        val r = rig()
        updateOutcome = "unchanged"
        assertEquals(ComplianceOutcome.Saved, r.editor.update(session, "insurance", "e1", details, opened))
        assertTrue(r.sink.committedMerges.isEmpty())
        updateOutcome = "missing"
        updateError = "This document was removed on another device."
        assertEquals(ComplianceOutcome.Refused("This document was removed on another device."), r.editor.update(session, "insurance", "e1", details, opened))
    }

    @Test
    fun removeWritesTheShorterListThenDeletesTheFileWhenUnlinked() = runTest {
        val r = rig()
        linked = false
        assertEquals(ComplianceOutcome.Saved, r.editor.remove(session, "insurance", "e1"))
        val fields = r.sink.committedMerges.single().second
        assertEquals(mapOf("insurance" to emptyList<Any?>()), fields["documents"])
        assertEquals(listOf("organizations/org1/compliance/u9_1.pdf"), r.store.deletes)
    }

    @Test
    fun removingADocumentAlreadyGoneWritesNothingAndIsNotAnError() = runTest {
        val r = rig()
        removeGone = true
        assertEquals(ComplianceOutcome.Saved, r.editor.remove(session, "insurance", "e1"))
        assertTrue(r.sink.committedMerges.isEmpty())
        assertTrue(r.store.deletes.isEmpty())
    }

    @Test
    fun aRefusedRemovalSaysTheDocumentIsStillThereAndWhy() = runTest {
        val r = rig().apply { sink.transactionErrors.addLast(Refusal("permission-denied")) }
        assertEquals(ComplianceOutcome.Failed("The document could not be removed. The server refused it."), r.editor.remove(session, "insurance", "e1"))
        assertTrue(r.store.deletes.isEmpty())
    }

    @Test
    fun noLinkedAnswerKeepsTheFile() = runTest {
        val r = rig()
        linked = null
        r.editor.remove(session, "insurance", "e1")
        assertTrue(r.store.deletes.isEmpty())
    }
}
