package us.projectplanner.android.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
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
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.NewRecordSaver
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal
import us.projectplanner.android.data.write.cannedWriteRules
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.ServerCopy
import us.projectplanner.android.rulebook.ServerCopyState

/**
 * "Report a problem with this file" (parity A24 / D1, iOS `FirebaseBackend.submitFileReport`) against canned rulebook
 * answers. `file-report-canned.json` holds the packed rulebook's answer for each exact call Android must make; the fake
 * engine answers only those (anything else is "no answer"), and `FileReportRulesTest` (core:rulebook, emulator) checks
 * the real engine gives the same. The writer is the real [FirestoreWriter] over a fake Firestore.
 */
class FileReporterTest {
    private val canned: JsonObject =
        Json.parseToJsonElement(javaClass.getResource("/file-report-canned.json")!!.readText()).jsonObject
    private val refs = canned["refs"]!!.jsonObject.mapValues { it.value.jsonPrimitive.content }
    private val calls = canned["calls"]!!.jsonArray.map { it.jsonObject }

    private inner class Canned(private val silent: Set<String> = emptySet()) : RulebookEngine {
        val asked = mutableListOf<String>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = answer(function, args)
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { answer(it.function, it.args) }
        private fun answer(function: String, args: JsonArray): RuleAnswer {
            asked += function
            if (function in silent) return RuleAnswer.NoAnswer("silent: $function")
            // Its answer depends on the server's copy: the writer tests' stand-in (LostAnswerRulesTest runs the real one).
            if (function == "newRecordSaveOutcome") return RuleAnswer.Value(cannedWriteRules.getValue(function)(args))
            val hit = calls.firstOrNull { it["function"]!!.jsonPrimitive.content == function && it["args"] == args }
                ?: return RuleAnswer.NoAnswer("not canned: $function $args")
            return RuleAnswer.Value(hit["answer"]!!)
        }
    }

    private class Setup(val engine: RulebookEngine, val sink: FakeSink, val online: MutableStateFlow<Boolean>, val reporter: FileReporter)

    private fun TestScope.setup(silent: Set<String> = emptySet(), online: Boolean = true, waitMillis: Long = 1_000): Setup {
        val engine = Canned(silent)
        val sink = FakeSink()
        val flow = MutableStateFlow(online)
        val writer = FirestoreWriter(engine, sink, PendingWrites(), waitMillis = waitMillis)
        var n = 0
        return Setup(engine, sink, flow, FileReporter(engine, NewRecordSaver(engine, writer, backgroundScope, newId = { "report-${++n}" }), OfflineGate(engine), flow))
    }

    private val taskFile get() = FileReportTarget("task_attachment", "task1", refs.getValue("taskFile"), "quote.pdf")

    // MARK: the link

    @Test fun aStorageFileOnAListedSurfaceGetsTheRulebooksLabel() = runTest {
        assertEquals("Report a problem with this file", setup().reporter.linkLabel(taskFile))
        assertEquals("Report a problem with this file", setup().reporter.linkLabel(FileReportTarget("site_audit", "a1", refs.getValue("taskImage"))))
    }

    @Test fun noLinkForALinkThatIsNotAStorageFile() = runTest {
        assertNull(setup().reporter.linkLabel(FileReportTarget("task_attachment", "task1", refs.getValue("external"))))
    }

    @Test fun noLinkForASurfaceTheRulebookDoesNotList() = runTest {
        assertNull(setup().reporter.linkLabel(FileReportTarget("timesheet", "t1", refs.getValue("taskFile"))))
    }

    @Test fun noLinkWithoutARulebookAnswer() = runTest {
        assertNull(setup(silent = setOf("FILE_REPORT_LINK_LABEL")).reporter.linkLabel(taskFile))
        assertNull(setup(silent = setOf("fileReportAllowed")).reporter.linkLabel(taskFile))
        assertNull(setup(silent = setOf("fileReportStoragePath")).reporter.linkLabel(taskFile))
    }

    /** Off evidence the person uploaded (P80); on their own certificate too since 1.187.0 (`fileReportAllowed`). */
    @Test fun noLinkForTheViewersOwnEvidenceButOnTheirOwnCertificate() = runTest {
        val reporter = setup().reporter
        val label = "Report a problem with this file"
        val evidence = taskFile.copy(surface = "variation_evidence")
        assertNull(reporter.linkLabel(evidence, FileReportPeople("u1", uploadedByUserId = "u1")))
        assertEquals(label, reporter.linkLabel(evidence, FileReportPeople("u1", uploadedByUserId = "u2")))
        assertEquals("nobody stored as the uploader", label, reporter.linkLabel(evidence, FileReportPeople("u1", uploadedByUserId = "")))
        val certificate = taskFile.copy(surface = "qualification_certificate")
        assertEquals("their own", label, reporter.linkLabel(certificate, FileReportPeople("u1", ownerUserId = "u1")))
        assertEquals(label, reporter.linkLabel(certificate, FileReportPeople("u1", ownerUserId = "u2")))
        assertNull("whose it is is not known", reporter.linkLabel(certificate))
    }

    // MARK: the sheet's words

    @Test fun theFormIsTheRulebooksReasonsLimitAndMessages() = runTest {
        val form = setup().reporter.form()!!
        assertEquals(listOf("copyright", "personal_data", "offensive", "wrong_file", "other"), form.reasons.map { it.code })
        assertEquals("Wrong file or wrong job", form.reasons[3].copy)
        assertEquals("Copyright or someone else’s work", form.reasons[0].copy)
        assertEquals(1000, form.detailsMax)
        assertEquals("Thanks — an admin will review this.", form.sentCopy)
        assertEquals("Pending sync", form.pendingLabel)
        assertEquals("The report could not be sent. Try again.", form.notSentMessage)
        assertEquals("It is not known whether your report was sent. You can send it again: the same report is never made twice.", form.unknownMessage)
    }

    @Test fun anyMissingAnswerMeansNoForm() = runTest {
        for (name in listOf("FILE_REPORT_REASONS", "fileReportReasonCopy", "FILE_REPORT_DETAILS_MAX", "FILE_REPORT_SENT_COPY", "OFFLINE_PENDING_SYNC_LABEL", "FILE_REPORT_NOT_SENT_MESSAGE", "FILE_REPORT_UNKNOWN_MESSAGE")) {
            assertNull(name, setup(silent = setOf(name)).reporter.form())
        }
    }

    @Test fun sendIsOnlineOnlyAsTheRulebookAnswersForTheUnlistedId() = runTest {
        val s = setup()
        assertEquals(ActionGate.Enabled, s.reporter.sendGate(true))
        assertEquals(ActionGate.Disabled("Connect to the internet to change this"), s.reporter.sendGate(false))
        assertEquals(ActionGate.RulesUnavailable, setup(silent = setOf("offlineAvailability")).reporter.sendGate(true))
    }

    // MARK: the write

    @Test fun oneCreateWithTheBuildersFieldsServerCreatedAtAndNoMetadata() = runTest {
        val s = setup()
        val outcome = s.reporter.send("org1", "u1", taskFile, "wrong_file", "  Not this job  ")
        assertEquals(FileReportOutcome.Sent, outcome)
        val (path, fields, merge) = s.sink.sets.single()
        assertEquals("organizations/org1/fileReports/report-1", path)
        assertFalse("a create is a plain set, never a merge", merge)
        assertEquals(
            setOf("organizationId", "storagePath", "surface", "parentId", "fileName", "reason", "details", "reportedByUserId", "status", "createdAt"),
            fields.keys,
        )
        assertEquals("org1", fields["organizationId"])
        assertEquals("organizations/org1/tasks/task1/files/quote.pdf", fields["storagePath"])
        assertEquals("task_attachment", fields["surface"])
        assertEquals("task1", fields["parentId"])
        assertEquals("quote.pdf", fields["fileName"])
        assertEquals("wrong_file", fields["reason"])
        assertEquals("Not this job", fields["details"])
        assertEquals("u1", fields["reportedByUserId"])
        assertEquals("open", fields["status"])
        assertEquals("SERVER_TIME", fields["createdAt"])
        assertFalse("no write metadata (web firestore.rules fileReports)", "writeMetadataFields" in (s.engine as Canned).asked)
    }

    @Test fun anImageWithNoNameTakesTheRulebooksName() = runTest {
        val s = setup()
        val target = FileReportTarget("task_attachment", "task1", refs.getValue("taskImage"))
        assertEquals(FileReportOutcome.Sent, s.reporter.send("org1", "u1", target, "personal_data", ""))
        assertEquals("photo1.jpg", s.sink.sets.single().second["fileName"])
    }

    @Test fun offlineNothingIsWritten() = runTest {
        val s = setup(online = false)
        assertEquals(FileReportOutcome.Offline("Connect to the internet to change this"), s.reporter.send("org1", "u1", taskFile, "wrong_file", ""))
        assertTrue(s.sink.written.isEmpty())
    }

    @Test fun aPathOutsideTheOrganisationIsTheRulebooksRefusal() = runTest {
        val s = setup()
        val target = FileReportTarget("task_attachment", "task9", refs.getValue("otherOrg"))
        assertEquals(FileReportOutcome.NotSent("bad_path"), s.reporter.send("org1", "u1", target, "other", ""))
        assertTrue(s.sink.written.isEmpty())
    }

    @Test fun aLinkThatIsNotAStorageFileIsNotSent() = runTest {
        val s = setup()
        val target = FileReportTarget("task_attachment", "task1", refs.getValue("external"))
        assertEquals(FileReportOutcome.NotSent(FileReporter.NOT_A_FILE), s.reporter.send("org1", "u1", target, "other", ""))
        assertTrue(s.sink.written.isEmpty())
    }

    private suspend fun Setup.send(details: String = "  Not this job  ") = reporter.send("org1", "u1", taskFile, "wrong_file", details)

    /** Refused, and the server says it is not there. Looked for by its id: these reports have no query a person may run. */
    @Test fun aServerRefusalOfAReportThatIsNotThereIsNotSent() = runTest {
        val s = setup()
        s.sink.answerAtOnce = Result.failure(Refusal("permission-denied"))
        assertEquals(FileReportOutcome.NotSent(null), s.send())
        assertEquals(listOf("organizations/org1/fileReports/report-1" to null), s.sink.looked)
    }

    /**
     * RULEBOOK §1 "A save whose answer was lost": only admins may read these reports, so for anybody else nobody can tell.
     * Sending the same report again is the same document.
     */
    @Test fun aRefusedReportNobodyMayReadIsNotKnownAndSentAgainAsTheSameDocument() = runTest {
        val s = setup()
        s.sink.answerAtOnce = Result.failure(Refusal("permission-denied"))
        s.sink.serverSays = ServerCopy(ServerCopyState.REFUSED)
        assertEquals(FileReportOutcome.Unknown, s.send())
        s.sink.answerAtOnce = Result.success(Unit)
        assertEquals(FileReportOutcome.Sent, s.send())
        assertEquals(listOf("report-1", "report-1"), s.sink.sets.map { it.first.substringAfterLast('/') })
        // Sent, and seen: the same words again are a new report.
        assertEquals(FileReportOutcome.Sent, s.send())
        assertEquals("report-2", s.sink.sets.last().first.substringAfterLast('/'))
    }

    @Test fun itWaitsForTheServerSoALateRefusalIsNotSent() = runTest {
        // The writer's own wait is short here; the report ignores it and waits for the server, as iOS's setData.
        val s = setup(waitMillis = 50)
        s.sink.answerAtOnce = null
        val sending = async { s.send() }
        advanceTimeBy(FirestoreWriter.SERVER_ANSWER_LIMIT_MILLIS - 1)
        runCurrent()
        assertFalse(sending.isCompleted)
        assertEquals(1, s.sink.sets.size)
        s.sink.finish!!(Refusal("permission-denied"))
        assertEquals(FileReportOutcome.NotSent(null), sending.await())
    }

    /** No answer in 15 s is "not known"; a late yes nobody saw is given to the next press, which writes nothing. */
    @Test fun aLateAnswerGoesToTheNextPressOfTheSameReport() = runTest {
        val s = setup(waitMillis = 50)
        s.sink.answerAtOnce = null
        assertEquals(FileReportOutcome.Unknown, s.send())
        assertEquals(FirestoreWriter.SERVER_ANSWER_LIMIT_MILLIS, testScheduler.currentTime)
        s.sink.finish!!(null)
        runCurrent()
        assertEquals(FileReportOutcome.Sent, s.send())
        assertEquals(1, s.sink.sets.size)
        // A late "not sent" keeps nothing: the next press is a new report.
        assertEquals(FileReportOutcome.Unknown, s.send())
        s.sink.finish!!(Refusal("permission-denied"))
        runCurrent()
        s.sink.answerAtOnce = Result.success(Unit)
        assertEquals(FileReportOutcome.Sent, s.send())
        assertEquals(listOf("report-1", "report-2", "report-3"), s.sink.sets.map { it.first.substringAfterLast('/') })
    }

    @Test fun aLateSaveIsSent() = runTest {
        val s = setup(waitMillis = 50)
        s.sink.answerAtOnce = null
        val sending = async { s.reporter.send("org1", "u1", taskFile, "wrong_file", "  Not this job  ") }
        advanceTimeBy(FirestoreWriter.SERVER_ANSWER_LIMIT_MILLIS - 1)
        runCurrent()
        s.sink.finish!!(null)
        assertEquals(FileReportOutcome.Sent, sending.await())
    }

    @Test fun noRulebookAnswerWritesNothing() = runTest {
        for (name in listOf("offlineAvailability", "fileReportStoragePath", "fileReportWriteFields", "fileReportCollectionPath", "syncWriteAllowed")) {
            val s = setup(silent = setOf(name))
            assertEquals(name, FileReportOutcome.RulesUnavailable, s.reporter.send("org1", "u1", taskFile, "wrong_file", "  Not this job  "))
            assertTrue(name, s.sink.written.isEmpty())
        }
    }
}
