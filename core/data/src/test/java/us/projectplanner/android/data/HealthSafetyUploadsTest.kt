package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal
import us.projectplanner.android.data.write.cannedWriteRules
import java.io.File
import java.io.IOException

/**
 * Putting a RAMS, another H&S document or the company's own talk on a job (parity A54) with a stand-in engine: the file
 * goes to the rulebook's path and its link into the row; one transaction adds only that row, and every row already
 * stored goes back as it was read; a row that is not saved has its file deleted again; an answer that never came is
 * looked up, never guessed. The canned answers copy web lib/canonical recordsDocuments.ts and jobFilePaths.ts for these
 * inputs, and healthSafetyUploads.ts (P709); the real ones: core/rulebook `HealthSafetyUploadRulesTest`; the real security rules:
 * `HealthSafetyUploadRulesEmulatorTest`.
 */
class HealthSafetyUploadsTest {
    private class FakeStore : ObjectStore {
        val puts = mutableListOf<String>()
        val deletes = mutableListOf<String>()
        var hang = false
        var fail = false
        override suspend fun put(path: String, file: File, contentType: String) {
            puts += path
            if (hang) awaitCancellation()
            if (fail) throw IOException("no signal")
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
    private fun JsonObject.str(key: String) = (this[key] as JsonPrimitive).content

    private var contentType = "application/pdf"
    private var deleteAllowed = true
    /** The rows the write builder was given, one list per run. */
    private val sent = mutableListOf<JsonObject>()

    /** What the row builders were given, one a run. */
    private val built = mutableListOf<JsonObject>()

    /** A row builder as the pack: null for an id that is stored, else [fields] without what was not given. */
    private fun newRow(a: JsonArray, vararg instants: String, fields: (JsonObject) -> List<Pair<String, Any?>>): JsonElement {
        val input = a[0].jsonObject
        built += input
        if (input.getValue("stored").jsonArray.any { it.jsonObject["id"]?.jsonPrimitive?.content?.lowercase() == input.str("id").lowercase() }) return JsonNull
        val row = obj("id" to input["id"], "title" to input["title"], *fields(input).filter { it.second != null }.toTypedArray())
        return obj("row" to row, "timestampFields" to instants.filter { it in row })
    }

    private fun answers(): Map<String, (JsonArray) -> JsonElement> = cannedWriteRules + cannedTakeBack + mapOf<String, (JsonArray) -> JsonElement>(
        "offlineAvailability" to { _ -> JsonPrimitive("onlineOnly") },
        "OFFLINE_ONLINE_ONLY_MESSAGE" to { _ -> JsonPrimitive("Connect to the internet to change this") },
        "healthSafetyDocumentIds" to { _ -> element(listOf("healthSafety_projects_P1", "healthSafety_P1")) },
        "normalizeDocumentId" to { a -> JsonPrimitive(a[0].jsonPrimitive.content.trim().lowercase()) },
        "organizationDayStartMs" to { a -> JsonPrimitive(if (a[0].jsonPrimitive.content == "2027-01-04") 1_798_934_400_000 else 0) },
        "UPLOAD_HEAD_BYTES" to { _ -> JsonPrimitive(4) },
        "UPLOAD_PDF_CONTENT_TYPE" to { _ -> JsonPrimitive("application/pdf") },
        "uploadAllowed" to { a ->
            if (a[0].jsonObject["sizeBytes"]?.jsonPrimitive?.content == "0") obj("allowed" to false, "reason" to "empty", "message" to "This file is empty.")
            else obj("allowed" to true, "contentType" to contentType)
        },
        "uploadFileExtension" to { _ -> JsonPrimitive("pdf") },
        "healthSafetyFileStoragePath" to { a ->
            val input = a[0].jsonObject
            JsonPrimitive("organizations/${input.str("organizationId")}/healthSafety/${input.str("jobId")}/${input.str("category")}/${input.str("uid")}_${input.str("nowMs")}.pdf")
        },
        // As the pack for these inputs: the five lists only, each changed one whole.
        "healthSafetyDocumentWriteFields" to { a ->
            sent += a[1].jsonObject
            obj("set" to a[1].jsonObject, "remove" to listOf<Any>())
        },
        // As web healthSafetyUploads.ts for these inputs: one "Roof RAMS" of version 3 is the highest a test stores.
        "newRamsDocument" to { a ->
            newRow(a, "uploadedAt", "reviewDate") {
                val versions = it.getValue("stored").jsonArray.mapNotNull { row -> (row.jsonObject["version"] as? JsonPrimitive)?.content?.toInt() }
                listOf(
                    "trade" to it["trade"], "version" to (versions.maxOrNull() ?: 0) + 1, "status" to "Active", "uploadedAt" to it["nowMs"], "reviewDate" to it["reviewDateMs"],
                    "fileURL" to it["fileURL"], "fileName" to it["fileName"],
                )
            }
        },
        "newOtherHealthSafetyDocument" to { a ->
            newRow(a, "uploadedAt") {
                listOf(
                    "trade" to it["trade"], "category" to if (it["siteWide"] == JsonPrimitive(true)) "site_wide" else "Trade", "uploadedAt" to it["nowMs"],
                    "fileURL" to it["fileURL"], "fileName" to it["fileName"], "issuableToClient" to it["issuableToClient"],
                )
            }
        },
        "newCompanyToolboxTalk" to { a ->
            newRow(a, "updatedAt") {
                listOf(
                    "category" to it["category"], "isGeneral" to it["general"], "trades" to it["trades"], "purpose" to it["purpose"], "keyPoints" to emptyList<Any>(),
                    "source" to "uploaded", "ownerOrganizationId" to it["ownerOrganizationId"], "status" to "approved", "version" to 1, "updatedAt" to it["nowMs"], "fileURL" to it["fileURL"],
                )
            }
        },
        "mergeHealthSafetyRowCopies" to { a -> JsonArray(listOf(a[0], a[1]).flatMap { it.jsonArray }) },
        "taskViewerRole" to { _ -> obj("isAdmin" to false, "isManager" to true) },
        "fileDeletePermission" to { _ -> obj("allowed" to deleteAllowed) },
    )

    private val session = Session("u1", "pat@example.test", "org1", "Acme", "Europe/London", "manager", obj("id" to "u1"), obj("role" to "manager"))
    private val path = "organizations/org1/settings/healthSafety_projects_P1"
    private val olderPath = "organizations/org1/settings/healthSafety_P1"
    private val ramsFile = "organizations/org1/healthSafety/P1/rams/u1_5000.pdf"
    private val link = "https://files.example.test/one"
    private val rams = HsNewDocument.Rams("NEW", "Roof RAMS", "Roofing", "2027-01-04")

    private val sink = FakeSink()
    private val store = FakeStore()
    private val reader = FakeReader(DocumentRead.Missing)
    private var links: suspend (String) -> String = { link }
    private val online = MutableStateFlow(true)

    private fun uploads(answers: Map<String, (JsonArray) -> JsonElement> = answers()): HealthSafetyUploads {
        val engine = CannedEngine(answers)
        return HealthSafetyUploads(
            engine, FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000), reader, StorageUploader(engine, store, Dispatchers.Unconfined),
            FileLinks { links(it) }, OfflineGate(engine), online, nowMs = { 5_000L },
        )
    }

    private fun pdf(bytes: ByteArray = "%PDF-1.4".toByteArray()): UploadSource {
        val file = File.createTempFile("doc", ".pdf").apply { deleteOnExit(); writeBytes(bytes) }
        return UploadSource(file, "Roof.pdf", "application/pdf", photo = false)
    }

    private suspend fun save(document: HsNewDocument = rams, file: UploadSource? = pdf(), with: HealthSafetyUploads = uploads()) =
        with.save(session, "P1", false, document, file)

    @Suppress("UNCHECKED_CAST")
    private fun rows(fields: Map<String, Any?>, name: String) = fields[name] as List<Map<String, Any?>>

    @Test fun aRamsGoesToTheRulebooksPathThenFirstInTheListWithEveryOtherRowAsItWas() = runTest {
        val at = obj("seconds" to 1_796_115_600, "nanoseconds" to 7_000_000)
        sink.docs[path] = obj(
            "ramsDocuments" to listOf(obj("id" to "R1", "title" to "Old", "uploadedAt" to at, "webOnly" to true), obj("title" to "Without an id")),
            "talks" to listOf(obj("id" to "T1")),
        )
        assertEquals(HsUploadOutcome.Saved, save())
        assertEquals(listOf(ramsFile), store.puts)
        val (written, fields) = sink.committedUpdates.single()
        assertEquals(path, written)
        assertEquals(setOf("ramsDocuments", "updatedBy", "updatedFrom", "updatedAt"), fields.keys)
        assertEquals("android", fields["updatedFrom"])
        assertEquals(
            listOf(
                mapOf(
                    "id" to "NEW", "title" to "Roof RAMS", "trade" to "Roofing", "version" to 1L, "status" to "Active", "reviewDate" to "TIMESTAMP(1798934400000)",
                    "uploadedAt" to "TIMESTAMP(5000)", "fileURL" to link, "fileName" to "Roof.pdf",
                ),
                mapOf("id" to "R1", "title" to "Old", "uploadedAt" to "TIMESTAMP(1796115600007)", "webOnly" to true),
                mapOf("title" to "Without an id"),
            ),
            rows(fields, "ramsDocuments"),
        )
        assertTrue(store.deletes.isEmpty())
    }

    /** P710: an upload saves the document only; nobody is asked to sign it. */
    @Test fun aRamsWithoutAFileSavesOnlyItsRow() = runTest {
        sink.docs[path] = obj("ramsDocuments" to listOf<Any>())
        assertEquals(HsUploadOutcome.Saved, save(rams.copy(trade = "General"), file = null))
        assertTrue(store.puts.isEmpty())
        val fields = sink.committedUpdates.single().second
        assertEquals(setOf("id", "title", "trade", "version", "status", "reviewDate", "uploadedAt"), rows(fields, "ramsDocuments").single().keys)
        assertEquals(setOf("ramsDocuments", "updatedBy", "updatedFrom", "updatedAt"), fields.keys)
    }

    /** P709: the version counts on from the job's stored RAMS, those of its older document among them; only the shared one is written. */
    @Test fun theVersionCountsOnFromBothStoredCopies() = runTest {
        sink.docs[path] = obj("ramsDocuments" to listOf(obj("id" to "R1", "title" to "Roof RAMS", "version" to 1, "fileURL" to "https://files.example.test/first")))
        sink.docs[olderPath] = obj("ramsDocuments" to listOf(obj("id" to "R2", "title" to "Roof RAMS", "version" to 3)))
        assertEquals(HsUploadOutcome.Saved, save(file = null))
        assertEquals(
            "only what the version is worked out from",
            element(listOf(obj("id" to "R1", "title" to "Roof RAMS", "version" to 1), obj("id" to "R2", "title" to "Roof RAMS", "version" to 3))), built.single()["stored"],
        )
        val (written, fields) = sink.committedUpdates.single()
        assertEquals(path, written)
        assertEquals(listOf("NEW" to 4, "R1" to 1), rows(fields, "ramsDocuments").map { it["id"] to (it["version"] as Number).toInt() })
    }

    @Test fun theFirstDocumentOfAJobMakesItsDocument() = runTest {
        val other = HsNewDocument.Other("O1", "Safe Isolation", null, "site_wide", issuableToClient = false)
        assertEquals(HsUploadOutcome.Saved, save(other, file = null))
        val (written, fields) = sink.committedMerges.single()
        assertEquals(path, written)
        assertEquals(
            mapOf("id" to "O1", "title" to "Safe Isolation", "category" to "site_wide", "issuableToClient" to false, "uploadedAt" to "TIMESTAMP(5000)"),
            rows(fields, "otherDocuments").single(),
        )
        assertEquals("u1", fields["updatedBy"])
    }

    @Test fun aTalkIsTheCompanysOwnWithItsPdf() = runTest {
        sink.docs[path] = obj("talks" to listOf(obj("id" to "T1", "title" to "Ladders")))
        assertEquals(HsUploadOutcome.Saved, save(HsNewDocument.Talk("T2", "Site rules", "Roofing", "Roofing", "What to know")))
        assertEquals(listOf("organizations/org1/healthSafety/P1/talks/u1_5000.pdf"), store.puts)
        val talks = rows(sink.committedUpdates.single().second, "talks")
        assertEquals(listOf("T2", "T1"), talks.map { it["id"] })
        assertEquals(
            mapOf(
                "id" to "T2", "title" to "Site rules", "category" to "Roofing", "isGeneral" to false, "trades" to listOf("Roofing"), "purpose" to "What to know",
                "keyPoints" to emptyList<Any>(), "status" to "approved", "version" to 1L, "source" to "uploaded", "ownerOrganizationId" to "org1", "updatedAt" to "TIMESTAMP(5000)", "fileURL" to link,
            ),
            talks.first(),
        )
    }

    @Test fun aGeneralTalkHasNoTrades() = runTest {
        assertEquals(HsUploadOutcome.Saved, save(HsNewDocument.Talk("T2", "Site rules", "General", null, "What to know")))
        val talk = rows(sink.committedMerges.single().second, "talks").single()
        assertEquals("General" to emptyList<Any>(), talk["category"] to talk["trades"])
    }

    @Test fun aTalkWithoutAPdfIsNeverSent() = runTest {
        val talk = HsNewDocument.Talk("T2", "Site rules", "General", null, "What to know")
        assertEquals(HsUploadOutcome.PdfNeeded, save(talk, file = null))
        contentType = "image/jpeg"
        assertEquals(HsUploadOutcome.PdfNeeded, save(talk))
        assertEquals(emptyList<String>() to 0, store.puts to sink.transactionRuns)
    }

    @Test fun offlineNothingIsSentAndTheRulebookSaysWhy() = runTest {
        online.value = false
        assertEquals(HsUploadOutcome.Offline("Connect to the internet to change this"), save())
        assertEquals(emptyList<String>() to 0, store.puts to sink.transactionRuns)
    }

    @Test fun aRefusedFileIsWordedAndNothingIsWritten() = runTest {
        assertEquals(HsUploadOutcome.Refused("This file is empty."), save(file = pdf(ByteArray(0))))
        assertEquals(emptyList<String>() to 0, store.puts to sink.transactionRuns)
    }

    @Test fun aFailedUploadIsDeletedAgainAndNothingIsWritten() = runTest {
        store.fail = true
        assertEquals(HsUploadOutcome.UploadFailed, save())
        assertEquals(listOf(ramsFile) to 0, store.deletes to sink.transactionRuns)
    }

    @Test fun theLinkIsAskedForThreeTimesThenTheFileIsDeleted() = runTest {
        var asked = 0
        links = { asked++; throw IOException("no signal") }
        assertEquals(HsUploadOutcome.LinkFailed, save())
        assertEquals(listOf(3, listOf(ramsFile), 0), listOf(asked, store.deletes, sink.transactionRuns))
        links = { asked++; if (asked < 6) throw IOException("no signal") else link }
        assertEquals("the third answer is used", HsUploadOutcome.Saved, save())
    }

    /** Known issue #1748: the signal drops once the file is up; Storage itself would go on trying for minutes, each of the three times. */
    @Test fun aLinkThatNeverComesIsGivenUp() = runTest {
        var asked = 0
        links = { asked++; awaitCancellation() }
        // Beside the test: the save cannot be stopped by then, so a link without a limit would hold the test up for ever.
        val saving = backgroundScope.async { save() }
        testScheduler.advanceTimeBy(45_000)
        assertFalse("three times 15 seconds", saving.isCompleted)
        testScheduler.runCurrent()
        assertTrue("and no longer", saving.isCompleted)
        assertEquals(HsUploadOutcome.LinkFailed, saving.await())
        assertEquals(listOf(3, listOf(ramsFile), 0), listOf(asked, store.deletes, sink.transactionRuns))
    }

    @Test fun cancellingTheUploadDeletesWhatLanded() = runTest {
        store.hang = true
        val job = launch { save() }
        while (store.puts.isEmpty()) yield()
        job.cancelAndJoin()
        assertEquals(listOf(ramsFile) to 0, store.deletes to sink.transactionRuns)
    }

    /** Known issue #1549: on a dead signal it ends after a minute with nothing sent, and leaves no file behind. */
    @Test fun aFileThatStandsStillIsGivenUp() = runTest {
        store.hang = true
        assertEquals(HsUploadOutcome.UploadFailed, withTimeoutOrNull(10 * 60_000L) { save() })
        assertEquals("a minute after it stood still", 60_000L, testScheduler.currentTime)
        assertEquals(listOf(ramsFile) to 0, store.deletes to sink.transactionRuns)
    }

    @Test fun cancellingBeforeTheRowIsSentStillStopsIt() = runTest {
        lateinit var job: Job
        links = { job.cancel(); link }
        job = launch(start = CoroutineStart.LAZY) { save() }
        job.start()
        job.join()
        assertEquals(listOf(ramsFile) to 0, store.deletes to sink.transactionRuns)
    }

    @Test fun aRefusedRowDeletesItsFileAndSaysWhy() = runTest {
        sink.transactionErrors += Refusal("permission-denied")
        assertEquals(HsUploadOutcome.Failed("The server refused it."), save())
        assertEquals(listOf(ramsFile), store.deletes)
    }

    /** RULEBOOK §1 (1.198.0): the rulebook's words, never Firestore's, and the file goes. */
    @Test fun aFullPageIsSaidInTheRulebooksWords() = runTest {
        sink.transactionErrors += Refusal("invalid-argument", OVER_THE_LIMIT)
        assertEquals(HsUploadOutcome.Refused("PAGE FULL"), save())
        assertEquals(listOf(ramsFile), store.deletes)
    }

    @Test fun aFileThatMayNotBeDeletedIsKept() = runTest {
        deleteAllowed = false
        sink.transactionErrors += Refusal("permission-denied")
        save()
        assertTrue(store.deletes.isEmpty())
    }

    @Test fun aLostAnswerThatFirestoreRetriesAddsNothingTwice() = runTest {
        sink.docs[path] = obj("ramsDocuments" to listOf<Any>())
        // The fake stores a transaction's update as text, so the document is put back as the server would hold it.
        sink.lostReplies += null
        sink.beforeTransaction = { run -> if (run == 2) sink.docs[path] = obj("ramsDocuments" to listOf(obj("id" to "new", "fileURL" to link))) }
        assertEquals(HsUploadOutcome.Saved, save())
        assertEquals(2 to 1, sink.transactionRuns to sink.committedUpdates.size)
        assertTrue("the saved row's file is never deleted", store.deletes.isEmpty())
    }

    @Test fun pressingSaveAgainOnARowThatIsThereChangesNothingAndDeletesTheSecondFile() = runTest {
        sink.docs[path] = obj("ramsDocuments" to listOf(obj("id" to "NEW", "title" to "Roof RAMS, renamed since", "fileURL" to "https://files.example.test/first")))
        assertEquals(HsUploadOutcome.AlreadySaved, save())
        assertTrue(sink.committedUpdates.isEmpty())
        assertEquals(listOf(ramsFile), store.deletes)
    }

    @Test fun whenNoAnswerCameTheStoredListIsRead() = runTest {
        fun timeOut() { sink.transactionErrors += Refusal("deadline-exceeded") }
        timeOut()
        reader.answer = DocumentRead.Found(mapOf("ramsDocuments" to listOf(mapOf("id" to "new", "fileURL" to link))), fromCache = false)
        assertEquals("it is there", HsUploadOutcome.Saved, save())
        assertTrue(store.deletes.isEmpty())
        timeOut()
        reader.answer = DocumentRead.Found(mapOf("ramsDocuments" to listOf(mapOf("id" to "new", "fileURL" to "https://files.example.test/first"))), fromCache = false)
        assertEquals("an earlier press's file is on it", HsUploadOutcome.AlreadySaved, save())
        assertEquals("only the file this press sent goes", listOf(ramsFile), store.deletes)
        store.deletes.clear()
        timeOut()
        reader.answer = DocumentRead.Failed(IOException("no signal"))
        assertEquals("nobody knows: the file is kept", HsUploadOutcome.Unconfirmed, save())
        assertTrue(store.deletes.isEmpty())
        timeOut()
        reader.answer = DocumentRead.Missing
        assertEquals("it is not there", HsUploadOutcome.Failed("Check your connection and try again."), save())
        assertEquals(listOf(ramsFile), store.deletes)
    }

    @Test fun withoutAnAnswerFromTheRulesNothingIsWritten() = runTest {
        for (silent in listOf("healthSafetyDocumentIds", "organizationDayStartMs", "offlineAvailability", "healthSafetyFileStoragePath")) {
            assertEquals(silent, HsUploadOutcome.RulesUnavailable, save(with = uploads(answers() - silent)))
        }
        assertEquals("nothing sent", emptyList<String>() to 0, store.puts to sink.transactionRuns)
        for (silent in listOf("healthSafetyDocumentWriteFields", "newRamsDocument")) {
            store.deletes.clear()
            assertEquals(silent, HsUploadOutcome.RulesUnavailable, save(with = uploads(answers() - silent)))
            assertEquals("the sent file is deleted again", listOf(ramsFile), store.deletes)
        }
        assertTrue(sink.committedMerges.isEmpty())
    }

    /** Two documents that start in one millisecond are two files. */
    @Test fun twoFilesOfOneMillisecondAreTwoFiles() = runTest {
        sink.docs[path] = obj("ramsDocuments" to listOf<Any>())
        val both = uploads()
        save(with = both)
        save(rams.copy(id = "NEW2"), with = both)
        assertEquals(listOf(ramsFile, ramsFile.replace("_5000", "_5001")), store.puts)
    }
}
