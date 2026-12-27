package us.projectplanner.android.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal
import us.projectplanner.android.data.write.SinkOp
import us.projectplanner.android.data.write.WriteSink
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

/**
 * Saving a catalogue CSV (parity A50) against canned rulebook answers. `material-catalogue-upload-canned.json` was
 * produced by running the packed `canonical-business.js` 1.128.0 with node: each entry of `calls` is a function, the exact
 * arguments Android must pass and the rulebook's answer. The fake engine answers only a call whose arguments match
 * exactly, so these tests also prove the input Android builds (`materialCatalogueImportPlan({ rows, stored, loaded,
 * newIds, createdByUserId, createdByName, unreadRows })`) is the one the rulebook was asked in node. Nothing here decides what is
 * written: the tests check the upload writes what the answer says, in that order, and nothing when it must not.
 */
class MaterialCatalogueUploadTest {
    private val canned: JsonObject =
        Json.parseToJsonElement(javaClass.getResource("/material-catalogue-upload-canned.json")!!.readText()).jsonObject
    private val refs = canned["refs"]!!.jsonObject
    private val parsed = canned["calls"]!!.jsonArray.map { it.jsonObject }
        .first { it["function"]!!.jsonPrimitive.content == "parseMaterialCatalogueCsv" }["answer"]!!.jsonObject
    private val rows = parsed["rows"]!!.jsonArray.map { it.jsonObject }

    private class Canned(private val calls: List<JsonObject>, private val silent: Set<String> = emptySet()) : RulebookEngine {
        val asked = mutableListOf<String>()
        val missed = mutableListOf<String>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = answer(function, args)
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { answer(it.function, it.args) }
        private fun answer(function: String, args: JsonArray): RuleAnswer {
            asked += function
            if (function in silent) return RuleAnswer.NoAnswer("silent: $function")
            val hit = calls.firstOrNull { it["function"]!!.jsonPrimitive.content == function && it["args"] == args }
            if (hit == null) {
                missed += "$function $args"
                return RuleAnswer.NoAnswer("not canned: $function $args")
            }
            return RuleAnswer.Value(hit["answer"]!!)
        }
    }

    private class Reads(var answer: CatalogueRead) : CatalogueServerReads {
        val asked = mutableListOf<String>()
        override suspend fun readAll(organizationId: String): CatalogueRead {
            asked += organizationId
            return answer
        }
    }

    private fun engine(silent: Set<String> = emptySet()) = Canned(canned["calls"]!!.jsonArray.map { it.jsonObject }, silent)

    private fun plain(value: JsonElement): Any? = when (value) {
        JsonNull -> null
        is JsonPrimitive -> if (value.isString) value.content else value.booleanOrNull ?: value.longOrNull ?: value.content.toDouble()
        is JsonObject -> value.mapValues { plain(it.value) }
        is JsonArray -> value.map { plain(it) }
    }

    /** The server's catalogue as Firestore gives it (`A1`, `keep`, `old`). */
    @Suppress("UNCHECKED_CAST")
    private val serverDocs: List<Pair<String, Map<String, Any?>>> = refs["storedDocs"]!!.jsonArray.map { pair ->
        val (id, data) = pair.jsonArray
        id.jsonPrimitive.content to plain(data) as Map<String, Any?>
    }

    private val adminDocument = Json.parseToJsonElement("""{"permissions":{"adminAccess":true}}""").jsonObject
    private val managerDocument =
        Json.parseToJsonElement("""{"permissions":{"managerAccess":true},"permissionLevel":"manager"}""").jsonObject

    private fun session(userDocument: JsonObject = adminDocument) = Session(
        uid = "u1",
        email = null,
        organizationId = "org1",
        organizationName = "Test organisation",
        timeZone = "Europe/London",
        permissionLevel = "admin",
        user = JsonObject(emptyMap()),
        userDocument = userDocument,
    )

    private fun upload(
        engine: Canned,
        sink: WriteSink = FakeSink(),
        reads: Reads = Reads(CatalogueRead.Found(serverDocs)),
        online: Boolean = true,
    ): MaterialCatalogueUpload {
        val writer = FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000)
        val editor = MaterialCatalogueEditor(engine, writer, NoReader, MutableStateFlow(online))
        var n = 0
        return MaterialCatalogueUpload(engine, writer, editor, reads, newId = { "n${++n}" })
    }

    private object NoReader : DocumentReader {
        override suspend fun serverThenCache(path: String): DocumentRead = error("not read")
        override suspend fun serverOnly(path: String): DocumentRead = error("not read")
    }

    private val base = "organizations/org1/materialCatalogue/"
    private val metadata = mapOf("updatedBy" to "u1", "updatedFrom" to "android", "updatedAt" to "SERVER_TIME")

    @Suppress("UNCHECKED_CAST")
    private fun planSet(index: Int) =
        plain(refs["plan"]!!.jsonObject["write"]!!.jsonArray[index].jsonObject["set"]!!) as Map<String, Any?>

    @Test fun anAdminsUploadWritesTheRulebooksAnswerWritesFirstThenDeletes() = runTest {
        val engine = engine()
        val sink = FakeSink()
        val reads = Reads(CatalogueRead.Found(serverDocs))
        val progress = mutableListOf<CatalogueUploadProgress>()
        val result = upload(engine, sink, reads).save(session(), rows, unreadRows = 0, duplicatesSkipped = 1, CatalogueUploadMode.Update) { progress += it }

        assertEquals(engine.missed.toString(), CatalogueUploadOutcome.Done(CatalogueUploadCounts(added = 2, updated = 1, removed = 1, duplicatesSkipped = 1)), result)
        assertEquals(listOf("org1"), reads.asked)
        val ops = sink.batches.single()
        assertEquals(
            listOf(
                // A1: stored as A1, named a1 in the file: the rulebook's plan matched them; only the change.
                SinkOp.UpdateDoc(base + "A1", planSet(0) + metadata),
                // New rows: the rulebook's fields whole, with the server's createdAt.
                SinkOp.SetDoc(base + "n1", planSet(1) + mapOf("createdAt" to "SERVER_TIME") + metadata, merge = false),
                SinkOp.SetDoc(base + "n2", planSet(2) + mapOf("createdAt" to "SERVER_TIME") + metadata, merge = false),
                // Missing from the file: deleted last.
                SinkOp.DeleteDoc(base + "old"),
            ),
            ops,
        )
        // "keep" is in the file unchanged: not written.
        assertFalse(ops.any { it.path.endsWith("/keep") })
        assertEquals(
            listOf(
                CatalogueUploadProgress(CatalogueUploadPhase.Preparing, 0, 1),
                CatalogueUploadProgress(CatalogueUploadPhase.Saving, 0, 4),
                CatalogueUploadProgress(CatalogueUploadPhase.Saving, 4, 4),
            ),
            progress,
        )
    }

    @Test fun replaceWritesTheSameAndSaysUploadingFirst() = runTest {
        val sink = FakeSink()
        val progress = mutableListOf<CatalogueUploadProgress>()
        val result = upload(engine(), sink).save(session(), rows, 0, 1, CatalogueUploadMode.Replace) { progress += it }
        assertEquals(CatalogueUploadOutcome.Done(CatalogueUploadCounts(2, 1, 1, 1)), result)
        assertEquals(4, sink.batches.single().size)
        assertEquals(CatalogueUploadPhase.Uploading, progress[1].phase)
        assertEquals(CatalogueUploadProgress(CatalogueUploadPhase.Saving, 4, 4), progress.last())
    }

    @Test fun anEmptyServerCatalogueAddsEveryRowAndDeletesNothing() = runTest {
        val sink = FakeSink()
        val result = upload(engine(), sink, Reads(CatalogueRead.Found(emptyList()))).save(session(), rows, 0, 1, CatalogueUploadMode.Replace) {}
        assertEquals(CatalogueUploadOutcome.Done(CatalogueUploadCounts(added = 4, updated = 0, removed = 0, duplicatesSkipped = 1)), result)
        assertTrue(sink.batches.single().all { it is SinkOp.SetDoc })
    }

    @Test fun aCopyFromThisPhoneIsNeverUsedAndNothingIsWritten() = runTest {
        val engine = engine()
        val sink = FakeSink()
        val result = upload(engine, sink, Reads(CatalogueRead.FromCache)).save(session(), rows, 0, 1, CatalogueUploadMode.Replace) {}
        // Asked with `loaded: false`, the rulebook's plan refuses with its own sentence.
        assertEquals(engine.missed.toString(), CatalogueUploadOutcome.NothingWritten(NOT_LOADED), result)
        assertTrue(sink.batches.isEmpty())
    }

    @Test fun aServerReadThatFailsWritesNothing() = runTest {
        val sink = FakeSink()
        val result = upload(engine(), sink, Reads(CatalogueRead.Failed(IllegalStateException("Failed to get documents from server."))))
            .save(session(), rows, 0, 1, CatalogueUploadMode.Update) {}
        assertEquals(CatalogueUploadOutcome.NothingWritten(NOT_LOADED), result)
        assertTrue(sink.batches.isEmpty())
    }

    @Test fun aManagerIsRefusedBeforeAnyRead() = runTest {
        val reads = Reads(CatalogueRead.Found(serverDocs))
        val sink = FakeSink()
        val result = upload(engine(), sink, reads).save(session(managerDocument), rows, 0, 1, CatalogueUploadMode.Replace) {}
        assertEquals(CatalogueUploadOutcome.NotAllowed("you no longer have permission"), result)
        assertTrue(reads.asked.isEmpty())
        assertTrue(sink.batches.isEmpty())
    }

    @Test fun offlineItIsOnlineOnly() = runTest {
        val reads = Reads(CatalogueRead.Found(serverDocs))
        val result = upload(engine(), reads = reads, online = false).save(session(), rows, 0, 1, CatalogueUploadMode.Update) {}
        assertEquals(CatalogueUploadOutcome.OnlineOnly("Connect to the internet to change this"), result)
        assertTrue(reads.asked.isEmpty())
    }

    @Test fun withoutTheRulebooksAnswerNothingIsWritten() = runTest {
        for (silent in listOf("materialCatalogueImportPlan", "canManageMaterialCatalogue", "rosterPersonName", "writeMetadataFields")) {
            val sink = FakeSink()
            val result = upload(engine(setOf(silent)), sink).save(session(), rows, 0, 1, CatalogueUploadMode.Replace) {}
            if (silent == "writeMetadataFields") {
                // Asked by the writer before the first batch: nothing was written, and the screen says so.
                assertEquals(silent, CatalogueUploadOutcome.Stopped(0, 4, null, CatalogueStopReason.RulesUnavailable), result)
            } else {
                assertEquals(silent, CatalogueUploadOutcome.RulesUnavailable, result)
            }
            assertTrue(silent, sink.batches.isEmpty())
        }
    }

    @Test fun aRefusedBatchStopsTheRunAndSaysHowManyWereWritten() = runTest {
        val sink = FakeSink().apply { answerAtOnce = Result.failure(Refusal("permission-denied")) }
        val result = upload(engine(), sink).save(session(), rows, 0, 1, CatalogueUploadMode.Replace) {}
        val stopped = result as CatalogueUploadOutcome.Stopped
        assertEquals(0, stopped.written)
        assertEquals(4, stopped.total)
        assertEquals("The server refused it.", stopped.message)
    }

    @Test fun anUpdateOfAnItemDeletedMeanwhileIsTheRulebooksRefusal() = runTest {
        val sink = FakeSink().apply { answerAtOnce = Result.failure(Refusal("not-found")) }
        val result = upload(engine(), sink).save(session(), rows, 0, 1, CatalogueUploadMode.Update) {}
        assertEquals(CatalogueUploadOutcome.Stopped(0, 4, "This was deleted on another device."), result)
    }

    @Test fun withARefusedRowNothingIsRemoved() = runTest {
        val engine = engine()
        val sink = FakeSink()
        val result = upload(engine, sink).save(session(), rows, unreadRows = 1, duplicatesSkipped = 1, CatalogueUploadMode.Replace) {}
        assertEquals(engine.missed.toString(), CatalogueUploadOutcome.Done(CatalogueUploadCounts(added = 2, updated = 1, removed = 0, duplicatesSkipped = 1)), result)
        assertTrue(sink.batches.single().none { it is SinkOp.DeleteDoc })
    }

    // MARK: - More than one batch (material-catalogue-upload-big-canned.json: 550 new, 10 changed, 50 removed)

    private val big: JsonObject =
        Json.parseToJsonElement(javaClass.getResource("/material-catalogue-upload-big-canned.json")!!.readText()).jsonObject
    private val bigRows = big["refs"]!!.jsonObject["rows"]!!.jsonArray.map { it.jsonObject }

    @Suppress("UNCHECKED_CAST")
    private val bigServerDocs: List<Pair<String, Map<String, Any?>>> = big["refs"]!!.jsonObject["storedDocs"]!!.jsonArray.map { pair ->
        val (id, data) = pair.jsonArray
        id.jsonPrimitive.content to plain(data) as Map<String, Any?>
    }

    private fun bigEngine() = Canned((canned["calls"]!!.jsonArray + big["calls"]!!.jsonArray).map { it.jsonObject })

    @Test fun acrossBatchesEveryCreateAndUpdateGoesBeforeEveryDelete() = runTest {
        val engine = bigEngine()
        val sink = FakeSink()
        val result = upload(engine, sink, Reads(CatalogueRead.Found(bigServerDocs))).save(session(), bigRows, 0, 0, CatalogueUploadMode.Update) {}
        assertEquals(engine.missed.toString(), CatalogueUploadOutcome.Done(CatalogueUploadCounts(added = 550, updated = 10, removed = 50, duplicatesSkipped = 0)), result)
        assertEquals(listOf(500, 110), sink.batches.map { it.size })
        val all = sink.batches.flatten()
        val lastWrite = all.indexOfLast { it !is SinkOp.DeleteDoc }
        val firstDelete = all.indexOfFirst { it is SinkOp.DeleteDoc }
        assertEquals(559, lastWrite)
        assertEquals(560, firstDelete)
        assertTrue("the first batch is writes only", sink.batches[0].none { it is SinkOp.DeleteDoc })
        assertEquals((10 until 60).map { "${base}s" + it.toString().padStart(2, '0') }.toSet(), all.filterIsInstance<SinkOp.DeleteDoc>().map { it.path }.toSet())
    }

    @Test fun aBatchTheServerDoesNotConfirmStopsTheRunBeforeAnyDelete() = runTest {
        val sink = FakeSink().apply { answerAtOnce = null } // the server never answers the first batch
        val result = upload(bigEngine(), sink, Reads(CatalogueRead.Found(bigServerDocs))).save(session(), bigRows, 0, 0, CatalogueUploadMode.Replace) {}
        assertEquals(CatalogueUploadOutcome.Stopped(0, 610, null, CatalogueStopReason.NotConfirmed), result)
        // Only the first batch (writes) was handed over; the second, with every delete, was never sent.
        assertEquals(1, sink.batches.size)
        assertTrue(sink.batches.flatten().none { it is SinkOp.DeleteDoc })
    }

    @Test fun aRunStoppedBetweenBatchesHasDeletedNothing() = runTest {
        val sink = FakeSink()
        // The second batch (the last 60 writes and every delete) is refused.
        sink.onUpdate = { if (sink.batches.size == 1) sink.answerAtOnce = Result.failure(Refusal("permission-denied")) }
        val result = upload(bigEngine(), sink, Reads(CatalogueRead.Found(bigServerDocs))).save(session(), bigRows, 0, 0, CatalogueUploadMode.Replace) {}
        assertEquals(CatalogueUploadOutcome.Stopped(500, 610, "The server refused it."), result)
        // Only the first batch went: writes, no delete. The stored items are all still there.
        assertTrue(sink.batches[0].none { it is SinkOp.DeleteDoc })
        assertEquals(500, sink.batches[0].size)
    }

    // MARK: - The app's runner

    @Test fun theRunnerRunsOneUploadAtATimeAndKeepsTheResult() = runTest {
        val gate = CompletableDeferred<Unit>()
        var calls = 0
        val fake = CatalogueUploading { _, _, _, _, mode, onProgress ->
            calls++
            onProgress(CatalogueUploadProgress(CatalogueUploadPhase.Saving, 2, 4))
            gate.await()
            CatalogueUploadOutcome.Done(CatalogueUploadCounts(1, 0, 0, 0)).also { assertEquals(CatalogueUploadMode.Replace, mode) }
        }
        val runner = CatalogueUploadRunner(fake, backgroundScope)
        assertTrue(runner.start(session(), rows, 0, 0, CatalogueUploadMode.Replace))
        // A double tap while it runs starts nothing.
        assertFalse(runner.start(session(), rows, 0, 0, CatalogueUploadMode.Replace))
        runCurrent()
        assertEquals(
            CatalogueUploadRunner.Run.Running("org1", "u1", CatalogueUploadMode.Replace, CatalogueUploadProgress(CatalogueUploadPhase.Saving, 2, 4)),
            runner.run.value,
        )
        runner.dismiss() // a running upload is never forgotten
        assertTrue(runner.run.value is CatalogueUploadRunner.Run.Running)
        gate.complete(Unit)
        runCurrent()
        assertEquals(1, calls)
        assertEquals(
            CatalogueUploadRunner.Run.Finished("org1", "u1", CatalogueUploadMode.Replace, CatalogueUploadOutcome.Done(CatalogueUploadCounts(1, 0, 0, 0))),
            runner.run.value,
        )
        runner.dismiss()
        assertEquals(null, runner.run.value)
    }

    /** An upload that throws: its own words are for developers, so the page says "Please try again.". */
    @Test
    fun aRunThatThrowsSaysNothingOfTheErrorsOwn() = runTest {
        val fake = CatalogueUploading { _, _, _, _, _, onProgress ->
            onProgress(CatalogueUploadProgress(CatalogueUploadPhase.Saving, 2, 4))
            throw IllegalStateException("null cannot be cast to non-null type kotlin.String")
        }
        val runner = CatalogueUploadRunner(fake, backgroundScope)
        assertTrue(runner.start(session(), rows, 0, 0, CatalogueUploadMode.Replace))
        runCurrent()
        assertEquals(
            CatalogueUploadRunner.Run.Finished("org1", "u1", CatalogueUploadMode.Replace, CatalogueUploadOutcome.Stopped(2, 4, message = null)),
            runner.run.value,
        )
    }

    private companion object {
        /** `MATERIAL_CATALOGUE_IMPORT_NOT_LOADED_MESSAGE` (1.127.0). */
        const val NOT_LOADED = "Your catalogue could not be read, so nothing was changed. Check your connection and try again."
    }
}
