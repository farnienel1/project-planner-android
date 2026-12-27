package us.projectplanner.android.ui.materials

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.R
import us.projectplanner.android.data.CatalogueRead
import us.projectplanner.android.data.CatalogueUploadCounts
import us.projectplanner.android.data.CatalogueUploadMode
import us.projectplanner.android.data.CatalogueUploadOutcome
import us.projectplanner.android.data.CatalogueUploadPhase
import us.projectplanner.android.data.CatalogueUploadProgress
import us.projectplanner.android.data.CatalogueUploadRunner
import us.projectplanner.android.data.CatalogueUploading
import us.projectplanner.android.data.DocumentRead
import us.projectplanner.android.data.DocumentReader
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.MaterialCatalogueCsv
import us.projectplanner.android.data.MaterialCatalogueEditor
import us.projectplanner.android.data.MaterialCatalogueUpload
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.SinkOp
import us.projectplanner.android.data.write.TransactionScope
import us.projectplanner.android.data.write.WriteSink
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.feedback.FeedbackEvent
import us.projectplanner.android.ui.feedback.FeedbackHaptic
import us.projectplanner.android.ui.feedback.FeedbackPlaying
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

/**
 * The catalogue CSV page (parity A50): download, the picked file's checks, and saving an upload through the app's
 * [CatalogueUploadRunner], against canned rulebook answers (`material-catalogue-canned.json` and
 * `material-catalogue-upload-canned.json`, produced with node from the packed `canonical-business.js`; the upload's 1.128.0). The
 * run's own rules are tested in core:data (`MaterialCatalogueUploadTest`); here, what the page does with them: progress,
 * a run stopped part way, no rulebook answer, the refusal of a copy that is not the server's, a double tap and a turn of
 * the phone.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CatalogueCsvControllerTest {
    private fun load(name: String): JsonObject = Json.parseToJsonElement(javaClass.getResource(name)!!.readText()).jsonObject
    private val canned = load("/material-catalogue-canned.json")
    private val uploadCanned = load("/material-catalogue-upload-canned.json")
    private val refs = canned["refs"]!!.jsonObject
    private val cleanText = uploadCanned["refs"]!!.jsonObject["text"]!!.jsonPrimitive.content

    private class Canned(private val calls: List<JsonObject>, private val silent: Set<String> = emptySet()) : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = answer(function, args)
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { answer(it.function, it.args) }
        private fun answer(function: String, args: JsonArray): RuleAnswer {
            if (function in silent) return RuleAnswer.NoAnswer("silent: $function")
            val hit = calls.firstOrNull { it["function"]!!.jsonPrimitive.content == function && it["args"] == args }
                ?: return RuleAnswer.NoAnswer("not canned: $function $args")
            return RuleAnswer.Value(hit["answer"]!!)
        }
    }

    private fun engine(silent: Set<String> = emptySet()) =
        Canned((canned["calls"]!!.jsonArray + uploadCanned["calls"]!!.jsonArray).map { it.jsonObject }, silent)

    private class Source(private val fileName: String?, private val bytes: ByteArray?) : CsvSource {
        var limit: Long? = null
        /** The thread the name was read on: the picker's name comes from the content resolver, so never the test's. */
        var nameThread: String? = null
        override val name: String?
            get() {
                nameThread = Thread.currentThread().name
                return fileName
            }
        override fun read(limit: Long, moreCame: () -> Unit): ByteArray {
            this.limit = limit
            return bytes ?: throw IOException("gone")
        }
    }

    /** Records each written file; [error] fails the write. Answers a made-up content link. */
    private class Files : CsvFiles {
        val written = mutableListOf<Pair<String, String>>()
        var error: Exception? = null
        override fun write(fileName: String, text: String): String {
            error?.let { throw it }
            written += fileName to text
            return "content://test.cataloguefiles/catalogue/$fileName"
        }
    }

    /** An upload whose answers the test scripts: each call is recorded, sends [progress], waits for [gate], answers [outcomes]. */
    private class FakeUpload : CatalogueUploading {
        val calls = mutableListOf<Triple<Int, Int, CatalogueUploadMode>>()
        /** Each call's `unreadRows` (the refused rows the rulebook is told about). */
        val unread = mutableListOf<Int>()
        val outcomes = ArrayDeque<CatalogueUploadOutcome>()
        var progress: List<CatalogueUploadProgress> = emptyList()
        var gate: CompletableDeferred<Unit>? = null
        override suspend fun save(
            session: Session,
            rows: List<JsonObject>,
            unreadRows: Int,
            duplicatesSkipped: Int,
            mode: CatalogueUploadMode,
            onProgress: (CatalogueUploadProgress) -> Unit,
        ): CatalogueUploadOutcome {
            calls += Triple(rows.size, duplicatesSkipped, mode)
            unread += unreadRows
            progress.forEach(onProgress)
            gate?.await()
            return outcomes.removeFirstOrNull() ?: CatalogueUploadOutcome.Done(CatalogueUploadCounts(rows.size, 0, 0, duplicatesSkipped))
        }
    }

    private val session = Session(
        uid = "u1",
        email = null,
        organizationId = "org1",
        organizationName = "Test organisation",
        timeZone = "Europe/London",
        permissionLevel = "admin",
        user = JsonObject(emptyMap()),
        userDocument = Json.parseToJsonElement("""{"permissions":{"adminAccess":true}}""").jsonObject,
    )

    private val items = listOf(refs["zebra"]!!.jsonObject, refs["apple"]!!.jsonObject)

    private fun TestScope.controller(
        silent: Set<String> = emptySet(),
        io: CoroutineDispatcher = StandardTestDispatcher(testScheduler),
        files: CsvFiles = Files(),
        items: List<JsonObject>? = this@CatalogueCsvControllerTest.items,
        runner: CatalogueUploadRunner = CatalogueUploadRunner(FakeUpload(), backgroundScope),
        signedIn: Session? = session,
        replaceShown: Boolean = true,
    ) = CatalogueCsvController(
        MaterialCatalogueCsv(engine(silent)), this, io, files, runner,
        session = { signedIn }, items = { items }, replaceShown = replaceShown,
    )

    /** The events sent to the screen, collected as they come. */
    private fun TestScope.shared(c: CatalogueCsvController): MutableList<CsvShared> {
        val out = mutableListOf<CsvShared>()
        backgroundScope.launch { c.share.collect { out += it } }
        return out
    }

    /** Lets the read and the app-scoped run go as far as they can. */
    private fun TestScope.settle() {
        advanceUntilIdle()
        runCurrent()
    }

    @Test fun aDownloadWarnsFirstThenSharesTheFile() = runTest {
        val io = StandardTestDispatcher(testScheduler)
        val files = Files()
        val c = controller(io = io, files = files)
        val events = shared(c)
        c.askDownload(CsvDownload.Catalogue)
        assertEquals(CsvAlert.DownloadWarning(CsvDownload.Catalogue), c.alert.value)
        c.download(CsvDownload.Catalogue)
        assertNull(c.alert.value)
        assertTrue(c.busy.value)
        advanceUntilIdle()
        runCurrent() // the screen's collector runs in the background scope
        val (name, text) = files.written.single()
        assertEquals("material_catalogue.csv", name)
        assertTrue(text.contains("\na1,apple box,"))
        assertEquals(listOf(CsvShared(name, "content://test.cataloguefiles/catalogue/material_catalogue.csv")), events)
        assertFalse(c.busy.value)

        c.download(CsvDownload.Template)
        advanceUntilIdle()
        runCurrent()
        assertEquals("material_catalogue_upload_template.csv", files.written[1].first)
        assertEquals(1, files.written[1].second.count { it == '\n' })
        assertEquals(2, events.size)
    }

    @Test fun aCatalogueStillLoadingIsNotDownloaded() = runTest {
        val files = Files()
        val c = controller(files = files, items = null)
        c.download(CsvDownload.Catalogue)
        advanceUntilIdle()
        assertTrue(files.written.isEmpty())
        assertNull(c.alert.value)
    }

    @Test fun aDownloadWaitsForAScreenToShareIt() = runTest {
        // Sent while no screen is collecting (rotation, back stack): the next screen gets it, once.
        val c = controller()
        c.download(CsvDownload.Template)
        advanceUntilIdle()
        val events = shared(c)
        runCurrent()
        assertEquals(1, events.size)
    }

    @Test fun aShareThatFailsIsSaidInTheAppsWords() = runTest {
        val files = Files().apply { error = IOException("/data/user/0/csv: open failed: ENOSPC (No space left on device)") }
        val c = controller(files = files)
        val events = shared(c)
        c.download(CsvDownload.Template)
        advanceUntilIdle()
        assertEquals(CsvAlert.NotMade, c.alert.value)
        assertTrue(events.isEmpty())
        assertFalse(c.busy.value)
    }

    @Test fun withoutTheRulesTheDownloadTriesAgain() = runTest {
        val c = controller(silent = setOf("materialCatalogueCsvExport"))
        c.download(CsvDownload.Catalogue)
        advanceUntilIdle()
        assertTrue(c.alert.value is CsvAlert.RulesUnavailable)
    }

    // MARK: - Upload

    @Test fun aCleanFileIsSavedAtOnceWithItsDuplicatesCounted() = runTest {
        val fake = FakeUpload()
        val c = controller(runner = CatalogueUploadRunner(fake, backgroundScope))
        c.chooseUpdate()
        val source = Source("catalogue.csv", cleanText.toByteArray(Charsets.UTF_8))
        c.picked(source)
        settle()
        assertEquals(2_097_153L, source.limit)
        assertTrue("name read in the IO block", source.nameThread != null)
        // The rulebook's rows (4) and its duplicateRows (1), for an Update.
        assertEquals(listOf(Triple(4, 1, CatalogueUploadMode.Update)), fake.calls)
        assertNull(c.alert.value)
        assertEquals(
            CatalogueUploadRunner.Run.Finished("org1", "u1", CatalogueUploadMode.Update, CatalogueUploadOutcome.Done(CatalogueUploadCounts(4, 0, 0, 1))),
            c.upload.value,
        )
        c.closeResult()
        assertNull(c.upload.value)
    }

    /** iOS `importRows`: `Feedback.saved(true)` when the upload is done, `saved(false)` when it stopped; once each. */
    @Test fun anUploadThatEndsPlaysItsFeedback() = runTest {
        val played = mutableListOf<Any>()
        val before = Feedback.player
        Feedback.player = object : FeedbackPlaying {
            override fun play(event: FeedbackEvent) { played += event }
            override fun playHaptic(haptic: FeedbackHaptic) { played += haptic }
            override fun soundsEnabled() = true
        }
        try {
            val fake = FakeUpload()
            val c = controller(runner = CatalogueUploadRunner(fake, backgroundScope))
            c.chooseUpdate()
            c.picked(Source("catalogue.csv", cleanText.toByteArray(Charsets.UTF_8)))
            settle()
            assertEquals(listOf<Any>(FeedbackHaptic.SUCCESS), played)
            c.closeResult()
            fake.outcomes += CatalogueUploadOutcome.Stopped(0, 4, null)
            c.chooseUpdate()
            c.picked(Source("catalogue.csv", cleanText.toByteArray(Charsets.UTF_8)))
            settle()
            assertEquals(listOf<Any>(FeedbackHaptic.SUCCESS, FeedbackEvent.ACTION_REFUSED), played)
        } finally {
            Feedback.player = before
        }
    }

    @Test fun replaceAsksFirstThenSavesThePickedFileAsAReplace() = runTest {
        val fake = FakeUpload()
        val c = controller(runner = CatalogueUploadRunner(fake, backgroundScope))
        c.askReplace()
        assertEquals(CsvAlert.ReplaceConfirm, c.alert.value)
        c.dismissAlert() // Cancel: nothing happens
        assertEquals(CatalogueUploadMode.Update, c.mode)
        c.askReplace()
        c.confirmReplace()
        assertNull(c.alert.value)
        assertEquals(CatalogueUploadMode.Replace, c.mode)
        c.picked(Source("catalogue.csv", cleanText.toByteArray(Charsets.UTF_8)))
        settle()
        assertEquals(listOf(Triple(4, 1, CatalogueUploadMode.Replace)), fake.calls)
        // Step 2 afterwards is an Update again.
        c.chooseUpdate()
        assertEquals(CatalogueUploadMode.Update, c.mode)
    }

    @Test fun refusedRowsAreShownFirstAndTheOthersImportedOnlyWhenAsked() = runTest {
        val fake = FakeUpload()
        val c = controller(runner = CatalogueUploadRunner(fake, backgroundScope))
        val good = refs["good"]!!.jsonPrimitive.content.toByteArray(Charsets.UTF_8)
        c.picked(Source("catalogue.csv", good))
        settle()
        assertEquals(
            CsvAlert.RowErrors(listOf("Row 5: Order unit \"Crate\" is not one of Each, Box, Pack, Drum, Reel, Coil, Pallet, Length, Metre."), importable = 2),
            c.alert.value,
        )
        assertTrue("nothing saved before the answer", fake.calls.isEmpty())
        c.cancelRowErrors()
        settle()
        assertTrue(fake.calls.isEmpty())

        c.picked(Source("catalogue.csv", good))
        settle()
        c.importOtherRows()
        settle()
        assertEquals(listOf(Triple(2, 1, CatalogueUploadMode.Update)), fake.calls)
        // The rulebook is told a row was refused, so it removes nothing.
        assertEquals(listOf(1), fake.unread)
    }

    /** Known issue #815: a question left open goes with its page; what a step said stays until it is read. */
    @Test fun oncePageClosesItsQuestionGoes() = runTest {
        val fake = FakeUpload()
        val c = controller(runner = CatalogueUploadRunner(fake, backgroundScope))
        c.askReplace()
        c.dropQuestion()
        assertNull(c.alert.value)
        c.picked(Source("catalogue.csv", refs["good"]!!.jsonPrimitive.content.toByteArray(Charsets.UTF_8)))
        settle()
        assertTrue(c.alert.value is CsvAlert.RowErrors)
        c.dropQuestion()
        assertNull(c.alert.value)
        c.importOtherRows()
        settle()
        assertTrue("the rows of a question that is gone are not saved", fake.calls.isEmpty())
        c.picked(Source("catalogue.csv", null))
        settle()
        val said = c.alert.value
        assertTrue(said != null)
        c.dropQuestion()
        assertEquals(said, c.alert.value)
    }

    @Test fun withReplaceSwitchedOffStep3DoesNothing() = runTest {
        val fake = FakeUpload()
        val c = controller(runner = CatalogueUploadRunner(fake, backgroundScope), replaceShown = false)
        c.askReplace()
        assertNull(c.alert.value)
        c.confirmReplace()
        assertEquals(CatalogueUploadMode.Update, c.mode)
        c.picked(Source("catalogue.csv", cleanText.toByteArray(Charsets.UTF_8)))
        settle()
        assertEquals(listOf(Triple(4, 1, CatalogueUploadMode.Update)), fake.calls)
    }

    @Test fun anUploadWithoutASessionSaysItDidNotStart() = runTest {
        val fake = FakeUpload()
        val c = controller(runner = CatalogueUploadRunner(fake, backgroundScope), signedIn = null)
        c.picked(Source("catalogue.csv", cleanText.toByteArray(Charsets.UTF_8)))
        settle()
        assertEquals(CsvAlert.NotStarted(NotStartedReason.NoSession), c.alert.value)
        assertTrue(fake.calls.isEmpty())
    }

    @Test fun anUploadRefusedByTheRunnerSaysAnotherIsRunning() = runTest {
        val fake = FakeUpload().apply { gate = CompletableDeferred() }
        val runner = CatalogueUploadRunner(fake, backgroundScope)
        val c = controller(runner = runner)
        c.picked(Source("catalogue.csv", refs["good"]!!.jsonPrimitive.content.toByteArray(Charsets.UTF_8)))
        settle()
        assertTrue(c.alert.value is CsvAlert.RowErrors)
        // Another upload (another page of the app) starts while the alert is up.
        assertTrue(runner.start(session, emptyList(), 0, 0, CatalogueUploadMode.Update))
        settle()
        c.importOtherRows()
        settle()
        assertEquals(CsvAlert.NotStarted(NotStartedReason.AlreadyRunning), c.alert.value)
        fake.gate!!.complete(Unit)
        settle()
        assertEquals(1, fake.calls.size)
    }

    @Test fun progressIsShownAndARunStoppedPartWaySaysHowFarItGot() = runTest {
        val fake = FakeUpload().apply {
            progress = listOf(
                CatalogueUploadProgress(CatalogueUploadPhase.Preparing, 0, 1),
                CatalogueUploadProgress(CatalogueUploadPhase.Uploading, 0, 1_201),
                CatalogueUploadProgress(CatalogueUploadPhase.Saving, 500, 1_201),
            )
            gate = CompletableDeferred()
            outcomes += CatalogueUploadOutcome.Stopped(500, 1_201, "Missing or insufficient permissions.")
        }
        val c = controller(runner = CatalogueUploadRunner(fake, backgroundScope))
        c.askReplace()
        c.confirmReplace()
        c.picked(Source("catalogue.csv", cleanText.toByteArray(Charsets.UTF_8)))
        settle()
        assertEquals(
            CatalogueUploadRunner.Run.Running("org1", "u1", CatalogueUploadMode.Replace, CatalogueUploadProgress(CatalogueUploadPhase.Saving, 500, 1_201)),
            c.upload.value,
        )
        assertTrue(c.running())
        fake.gate!!.complete(Unit)
        settle()
        assertEquals(
            CatalogueUploadRunner.Run.Finished("org1", "u1", CatalogueUploadMode.Replace, CatalogueUploadOutcome.Stopped(500, 1_201, "Missing or insufficient permissions.")),
            c.upload.value,
        )
        assertFalse(c.running())
    }

    @Test fun withoutTheRulesTheUploadTriesAgainWithTheSameRows() = runTest {
        val fake = FakeUpload().apply { outcomes += CatalogueUploadOutcome.RulesUnavailable }
        val c = controller(runner = CatalogueUploadRunner(fake, backgroundScope))
        c.picked(Source("catalogue.csv", cleanText.toByteArray(Charsets.UTF_8)))
        settle()
        assertEquals(CatalogueUploadOutcome.RulesUnavailable, (c.upload.value as CatalogueUploadRunner.Run.Finished).outcome)
        c.retryUpload()
        settle()
        assertEquals(listOf(Triple(4, 1, CatalogueUploadMode.Update), Triple(4, 1, CatalogueUploadMode.Update)), fake.calls)
        assertTrue((c.upload.value as CatalogueUploadRunner.Run.Finished).outcome is CatalogueUploadOutcome.Done)
    }

    @Test fun withoutTheRulesThePickedFileTriesAgain() = runTest {
        val fake = FakeUpload()
        val c = controller(silent = setOf("parseMaterialCatalogueCsv"), runner = CatalogueUploadRunner(fake, backgroundScope))
        c.picked(Source("catalogue.csv", cleanText.toByteArray(Charsets.UTF_8)))
        settle()
        assertTrue(c.alert.value is CsvAlert.RulesUnavailable)
        c.retryAlert()
        settle()
        assertTrue(c.alert.value is CsvAlert.RulesUnavailable)
        assertTrue(fake.calls.isEmpty())
    }

    @Test fun aDoubleTapStartsOneUploadAndTheButtonsWaitWhileItRuns() = runTest {
        val fake = FakeUpload().apply { gate = CompletableDeferred() }
        val runner = CatalogueUploadRunner(fake, backgroundScope)
        val c = controller(runner = runner)
        val bytes = cleanText.toByteArray(Charsets.UTF_8)
        c.picked(Source("catalogue.csv", bytes))
        settle()
        assertTrue(c.running())
        c.picked(Source("catalogue.csv", bytes))
        c.askReplace()
        c.askDownload(CsvDownload.Template)
        settle()
        assertNull(c.alert.value)
        assertFalse(runner.start(session, emptyList(), 0, 0, CatalogueUploadMode.Update))
        fake.gate!!.complete(Unit)
        settle()
        assertEquals(1, fake.calls.size)
    }

    @Test fun aTurnOfThePhoneKeepsTheRunningUpload() = runTest {
        val fake = FakeUpload().apply {
            progress = listOf(CatalogueUploadProgress(CatalogueUploadPhase.Saving, 100, 400))
            gate = CompletableDeferred()
        }
        val runner = CatalogueUploadRunner(fake, backgroundScope)
        controller(runner = runner).picked(Source("catalogue.csv", cleanText.toByteArray(Charsets.UTF_8)))
        settle()
        // The page's view model is gone; a new one sees the same run, which carried on.
        val again = controller(runner = runner)
        assertEquals(CatalogueUploadProgress(CatalogueUploadPhase.Saving, 100, 400), (again.upload.value as CatalogueUploadRunner.Run.Running).progress)
        fake.gate!!.complete(Unit)
        settle()
        assertTrue((again.upload.value as CatalogueUploadRunner.Run.Finished).outcome is CatalogueUploadOutcome.Done)
    }

    // MARK: - Upload, with the real upload: the copy on this phone is refused

    /** A sink that records batches and answers at once; no other write is expected. */
    private class Sink : WriteSink {
        val batches = mutableListOf<List<SinkOp>>()
        override val serverTimestamp: Any = "SERVER_TIME"
        override val deleteField: Any = "DELETE"
        override fun timestamp(epochMs: Long): Any = "TIMESTAMP($epochMs)"
        override fun update(path: String, fields: Map<String, Any?>, onComplete: (Throwable?) -> Unit) = error("no update")
        override fun set(path: String, fields: Map<String, Any?>, merge: Boolean, onComplete: (Throwable?) -> Unit) = error("no set")
        override fun runTransaction(body: (TransactionScope) -> Unit, onComplete: (Throwable?) -> Unit) = error("no transaction")
        override fun commitBatch(ops: List<SinkOp>, onComplete: (Throwable?) -> Unit) {
            batches += ops
            onComplete(null)
        }
        override fun errorCode(error: Throwable): String? = null
    }

    private object NoReader : DocumentReader {
        override suspend fun serverThenCache(path: String): DocumentRead = error("not read")
        override suspend fun serverOnly(path: String): DocumentRead = error("not read")
    }

    private fun TestScope.realRunner(read: CatalogueRead, sink: Sink): CatalogueUploadRunner {
        val engine = engine()
        val writer = FirestoreWriter(engine, sink, PendingWrites(), waitMillis = 1_000)
        val editor = MaterialCatalogueEditor(engine, writer, NoReader, MutableStateFlow(true))
        var n = 0
        return CatalogueUploadRunner(MaterialCatalogueUpload(engine, writer, editor, { read }, newId = { "n${++n}" }), backgroundScope)
    }

    @Test fun aReplaceBuiltOnThisPhonesCopyIsRefusedAndNothingIsWritten() = runTest {
        val sink = Sink()
        val c = controller(runner = realRunner(CatalogueRead.FromCache, sink))
        c.askReplace()
        c.confirmReplace()
        c.picked(Source("catalogue.csv", cleanText.toByteArray(Charsets.UTF_8)))
        settle()
        assertEquals(
            CatalogueUploadRunner.Run.Finished("org1", "u1", CatalogueUploadMode.Replace, CatalogueUploadOutcome.NothingWritten(
                "Your catalogue could not be read, so nothing was changed. Check your connection and try again.",
            )),
            c.upload.value,
        )
        assertTrue(sink.batches.isEmpty())
    }

    @Test fun aReplaceOnAnEmptyServerCatalogueAddsEveryRow() = runTest {
        val sink = Sink()
        val c = controller(runner = realRunner(CatalogueRead.Found(emptyList()), sink))
        c.askReplace()
        c.confirmReplace()
        c.picked(Source("catalogue.csv", cleanText.toByteArray(Charsets.UTF_8)))
        settle()
        assertEquals(
            CatalogueUploadOutcome.Done(CatalogueUploadCounts(added = 4, updated = 0, removed = 0, duplicatesSkipped = 1)),
            (c.upload.value as CatalogueUploadRunner.Run.Finished).outcome,
        )
        assertEquals(4, sink.batches.single().size)
    }

    @Test fun aRefusedFileShowsTheRulebooksWords() = runTest {
        val c = controller()
        c.picked(Source("catalogue.xlsx", ByteArray(5)))
        advanceUntilIdle()
        assertEquals(
            CsvAlert.ImportError("Choose a .csv file. Excel (.xlsx) and Numbers files cannot be read — save as CSV first."),
            c.alert.value,
        )
    }

    @Test fun anEmptyOrUnreadableFileSaysSo() = runTest {
        val c = controller()
        c.picked(Source("empty.csv", refs["empty"]!!.jsonPrimitive.content.toByteArray(Charsets.UTF_8)))
        advanceUntilIdle()
        assertEquals(CsvAlert.NoRows, c.alert.value)
        c.dismissAlert()
        c.picked(Source("gone.csv", null))
        advanceUntilIdle()
        assertEquals(CsvAlert.CannotRead, c.alert.value)
    }

    /** Known issue #1872: a cloud drive that never answers left every button of the page grey until sign-out. */
    @Test fun aFileThatNeverComesIsGivenUpAndTheButtonsAreBack() = runTest {
        val phone = Executors.newSingleThreadExecutor()
        val never = CountDownLatch(1)
        try {
            val c = controller(io = phone.asCoroutineDispatcher())
            c.picked(object : CsvSource {
                override val name = "catalogue.csv"
                override fun read(limit: Long, moreCame: () -> Unit): ByteArray {
                    never.await()
                    throw IOException("told to stop")
                }
            })
            advanceUntilIdle()
            assertFalse(c.busy.value)
            assertEquals(CsvAlert.CannotRead, c.alert.value)
        } finally {
            never.countDown()
            phone.shutdown()
        }
    }

    /** Known issue #1341: what the page says of an upload that did not go through, for the app to say when the page has closed. */
    @Test fun anUploadThatDidNotGoThroughIsSaidInThePagesWords() {
        fun said(outcome: CatalogueUploadOutcome) = outcome.lateReason("Catalogue CSV") { id, args -> "$id" + args.joinToString("") { " $it" } }
        assertNull(said(CatalogueUploadOutcome.Done(CatalogueUploadCounts(1, 0, 0, 0))))
        assertEquals(
            "part of it was saved, so not \"Change not saved\"",
            LateReason.Warning(R.string.catalogue_csv_import_error, "Missing or insufficient permissions.\n\n${R.string.catalogue_csv_stopped_detail} 500 1201 701"),
            said(CatalogueUploadOutcome.Stopped(500, 1_201, "Missing or insufficient permissions.")),
        )
        assertEquals(LateReason.Warning(R.string.catalogue_csv_import_error, "Nothing was changed."), said(CatalogueUploadOutcome.NothingWritten("Nothing was changed.")))
        assertEquals(LateReason.NoRules("Catalogue CSV"), said(CatalogueUploadOutcome.RulesUnavailable))
    }

    /** Another admin of the same company signs in on this phone: the first one's upload is not told, or shown, to them. */
    @Test fun anUploadIsToldOnlyToWhoStartedIt() = runTest {
        val refused = CatalogueUploadOutcome.NothingWritten("Nothing was changed.")
        val runner = CatalogueUploadRunner({ _, _, _, _, _, _ -> refused }, backgroundScope)
        assertTrue(runner.start(session, emptyList(), 0, 0, CatalogueUploadMode.Update))
        settle()
        val here = MutableStateFlow<Session?>(session)
        val told = outcomeFor(here, runner.run)
        assertEquals(refused, told.first())
        here.value = session.copy(uid = "u2")
        assertNull("another account", told.first())
        here.value = session.copy(organizationId = "org2")
        assertNull("another company", told.first())
        here.value = null
        assertNull(told.first())
    }
}
