package us.projectplanner.android.ui.filereport

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.FileReportForm
import us.projectplanner.android.data.FileReportOutcome
import us.projectplanner.android.data.FileReportReason
import us.projectplanner.android.data.FileReportPeople
import us.projectplanner.android.data.FileReportTarget
import us.projectplanner.android.data.FileReports
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.ServerConfirmation
import us.projectplanner.android.ui.components.ServerWaitState

/**
 * The report sheet's state (iOS `FileReportSheet`): choosing a reason, the details limit, one send at a time, the sent
 * message and the 1.5 s close, failures and "Couldn't load the rules". The rulebook and the write are faked here
 * ([FileReports]); their answers are tested in `FileReporterTest` (core:data). The form's words below are the rulebook's
 * own (rulebook 1.122.2, `lib/canonical/fileReports.ts`).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class FileReportControllerTest {
    private val form = FileReportForm(
        reasons = listOf(
            FileReportReason("copyright", "Copyright or someone else’s work"),
            FileReportReason("personal_data", "Personal information that should not be shared"),
            FileReportReason("offensive", "Offensive or inappropriate"),
            FileReportReason("wrong_file", "Wrong file or wrong job"),
            FileReportReason("other", "Something else"),
        ),
        detailsMax = 1000,
        sentCopy = "Thanks — an admin will review this.",
        pendingLabel = "Pending sync",
    )
    private val target = FileReportTarget("task_attachment", "task1", "organizations/org1/tasks/task1/files/quote.pdf", "quote.pdf")
    private val offlineMessage = "Connect to the internet to change this"

    private class FakeReports(var form: FileReportForm?, online: Boolean = true) : FileReports {
        override val online = MutableStateFlow(online)
        var gateAnswers = true
        val sent = mutableListOf<Triple<String, String, String>>()
        var outcome: FileReportOutcome = FileReportOutcome.Sent
        var hold: CompletableDeferred<Unit>? = null
        override suspend fun linkLabel(target: FileReportTarget, people: FileReportPeople?): String? = "Report a problem with this file"
        override suspend fun form(): FileReportForm? = form
        override suspend fun sendGate(online: Boolean): ActionGate = when {
            !gateAnswers -> ActionGate.RulesUnavailable
            online -> ActionGate.Enabled
            else -> ActionGate.Disabled("Connect to the internet to change this")
        }
        override suspend fun send(organizationId: String, uid: String, target: FileReportTarget, reason: String, details: String): FileReportOutcome {
            sent += Triple("$organizationId/$uid/${target.parentId}", reason, details)
            hold?.await()
            return outcome
        }
    }

    private class Closer { var closed = 0 }

    private fun TestScope.controller(reports: FakeReports, closer: Closer = Closer()) =
        FileReportController(target, "org1", "u1", reports, backgroundScope).also { c ->
            backgroundScope.launch { c.closed.collect { if (it) closer.closed++ } }
        }

    @Test fun startAgainAfterARotationKeepsWhatIsOnScreen() = runTest {
        val reports = FakeReports(form)
        val c = controller(reports)
        c.start()
        runCurrent()
        c.choose("other")
        c.editDetails("Blurry")
        c.start()
        runCurrent()
        assertEquals("other", c.form().reason)
        assertEquals("Blurry", c.form().details)
        assertTrue(c.form().gateKnown)
    }

    private fun FileReportController.form() = phase.value as FileReportPhase.Form

    @Test fun loadsTheRulebooksReasonsWithNothingChosen() = runTest {
        val c = controller(FakeReports(form))
        c.load()
        runCurrent()
        val shown = c.form()
        assertEquals(form, shown.form)
        assertNull(shown.reason)
        assertFalse("Send report waits for a reason", shown.canSend)
        c.choose("wrong_file")
        assertTrue(c.form().canSend)
    }

    @Test fun noRulebookAnswerSaysSoAndTryAgainLoads() = runTest {
        val reports = FakeReports(null)
        val c = controller(reports)
        c.load()
        runCurrent()
        assertEquals(FileReportPhase.RulesUnavailable, c.phase.value)
        reports.form = form
        c.load()
        runCurrent()
        assertEquals(form, c.form().form)
    }

    @Test fun aReasonTheRulebookDoesNotListIsIgnored() = runTest {
        val c = controller(FakeReports(form))
        c.load()
        runCurrent()
        c.choose("spam")
        assertNull(c.form().reason)
    }

    @Test fun detailsAreCutAtTheRulebooksLimit() = runTest {
        val c = controller(FakeReports(form.copy(detailsMax = 5)))
        c.load()
        runCurrent()
        c.editDetails("abcdefgh")
        assertEquals("abcde", c.form().details)
    }

    /**
     * Known issue #128 (owner decisions 17 and 23 Nov): a report the server has not answered in 15 s stays on the sheet,
     * locked, with the amber note; red at 90 s after Send; a late answer clears the note and shows as usual.
     */
    @Test fun aReportWaitingForTheServerSaysSoGoesRedThenShowsTheLateAnswer() = runTest {
        val reports = FakeReports(form)
        val closer = Closer()
        val c = controller(reports, closer)
        c.load()
        runCurrent()
        c.choose("wrong_file")
        val late = CompletableDeferred<FileReportOutcome>()
        reports.outcome = FileReportOutcome.WaitingForServer(ServerConfirmation { late.await() })
        c.send()
        runCurrent()
        assertEquals(ServerWaitState.WAITING, c.form().serverWait)
        assertFalse(c.form().sending)
        assertFalse("Send stays off while the server has not answered", c.form().canSend)
        advanceTimeBy(ServerConfirmation.NOT_CONFIRMED_AFTER_MILLIS - FirestoreWriter.SERVER_ANSWER_LIMIT_MILLIS - 1)
        runCurrent()
        assertEquals(ServerWaitState.WAITING, c.form().serverWait)
        advanceTimeBy(2)
        runCurrent()
        assertEquals(ServerWaitState.NOT_CONFIRMED, c.form().serverWait)
        late.complete(FileReportOutcome.Sent)
        runCurrent()
        assertEquals(FileReportPhase.Sent("Thanks — an admin will review this.", null), c.phase.value)
        advanceTimeBy(1_501)
        runCurrent()
        assertEquals(1, closer.closed)
    }

    @Test fun aLateRefusalClearsTheNoteAndLetsThePersonSendAgain() = runTest {
        val reports = FakeReports(form)
        val c = controller(reports)
        c.load()
        runCurrent()
        c.choose("wrong_file")
        val late = CompletableDeferred<FileReportOutcome>()
        reports.outcome = FileReportOutcome.WaitingForServer(ServerConfirmation { late.await() })
        c.send()
        runCurrent()
        assertEquals(ServerWaitState.WAITING, c.form().serverWait)
        late.complete(FileReportOutcome.NotSent("permission-denied"))
        runCurrent()
        assertNull(c.form().serverWait)
        assertTrue(c.form().failed)
        assertTrue(c.form().canSend)
    }

    @Test fun aSentReportShowsTheSentCopyAndClosesAfterOneAndAHalfSeconds() = runTest {
        val reports = FakeReports(form)
        val closer = Closer()
        val c = controller(reports, closer)
        c.load()
        runCurrent()
        c.choose("wrong_file")
        c.editDetails("Not this job")
        c.send()
        runCurrent()
        assertEquals(listOf(Triple("org1/u1/task1", "wrong_file", "Not this job")), reports.sent)
        assertEquals(FileReportPhase.Sent("Thanks — an admin will review this.", null), c.phase.value)
        advanceTimeBy(1_499)
        runCurrent()
        assertEquals(0, closer.closed)
        advanceTimeBy(2)
        runCurrent()
        assertEquals(1, closer.closed)
    }

    @Test fun aSecondPressWhileSendingSendsNothingMore() = runTest {
        val reports = FakeReports(form).apply { hold = CompletableDeferred() }
        val c = controller(reports)
        c.load()
        runCurrent()
        c.choose("offensive")
        c.send()
        runCurrent()
        assertTrue(c.form().sending)
        assertTrue(c.sending)
        c.send()
        c.choose("other")
        c.editDetails("changed")
        runCurrent()
        assertEquals("offensive", c.form().reason)
        assertEquals("", c.form().details)
        reports.hold!!.complete(Unit)
        runCurrent()
        assertEquals(1, reports.sent.size)
        c.send()
        runCurrent()
        assertEquals("nothing is sent once sent", 1, reports.sent.size)
    }

    @Test fun aReportFirestoreStillHoldsShowsPendingSync() = runTest {
        val reports = FakeReports(form).apply { outcome = FileReportOutcome.PendingSync }
        val c = controller(reports)
        c.load()
        runCurrent()
        c.choose("other")
        c.send()
        runCurrent()
        assertEquals(FileReportPhase.Sent("Thanks — an admin will review this.", "Pending sync"), c.phase.value)
    }

    @Test fun aReportNotSentSaysSoAndCanBeSentAgain() = runTest {
        val reports = FakeReports(form).apply { outcome = FileReportOutcome.NotSent("permission-denied") }
        val closer = Closer()
        val c = controller(reports, closer)
        c.load()
        runCurrent()
        c.choose("other")
        c.send()
        runCurrent()
        assertTrue(c.form().failed)
        assertFalse(c.form().sending)
        reports.outcome = FileReportOutcome.Sent
        c.send()
        runCurrent()
        assertTrue(c.phase.value is FileReportPhase.Sent)
        advanceTimeBy(FileReportController.CLOSE_DELAY_MILLIS + 1)
        runCurrent()
        assertEquals(1, closer.closed)
        assertEquals(2, reports.sent.size)
    }

    @Test fun offlineSendIsGreyedWithTheRulebooksMessageUntilOnline() = runTest {
        val reports = FakeReports(form, online = false)
        val c = controller(reports)
        c.load()
        runCurrent()
        c.choose("other")
        assertEquals(offlineMessage, c.form().offlineMessage)
        assertFalse(c.form().canSend)
        c.send()
        runCurrent()
        assertTrue(reports.sent.isEmpty())
        reports.online.value = true
        runCurrent()
        assertNull(c.form().offlineMessage)
        assertTrue(c.form().canSend)
    }

    @Test fun anOfflineAnswerAtSendKeepsTheChoice() = runTest {
        val reports = FakeReports(form).apply { outcome = FileReportOutcome.Offline("Connect to the internet to change this") }
        val c = controller(reports)
        c.load()
        runCurrent()
        c.choose("other")
        c.send()
        runCurrent()
        assertEquals(offlineMessage, c.form().offlineMessage)
        assertEquals("other", c.form().reason)
        assertFalse(c.form().sending)
    }

    @Test fun noRulebookAnswerAtSendSaysSoAndTryAgainKeepsTheChoice() = runTest {
        val reports = FakeReports(form).apply { outcome = FileReportOutcome.RulesUnavailable }
        val c = controller(reports)
        c.load()
        runCurrent()
        c.choose("copyright")
        c.editDetails("Mine")
        c.send()
        runCurrent()
        assertEquals(FileReportPhase.RulesUnavailable, c.phase.value)
        c.load()
        runCurrent()
        assertEquals("copyright", c.form().reason)
        assertEquals("Mine", c.form().details)
    }

    @Test fun noAnswerForTheConnectionCheckSaysCouldntLoadTheRules() = runTest {
        val reports = FakeReports(form).apply { gateAnswers = false }
        val c = controller(reports)
        c.load()
        runCurrent()
        assertEquals(FileReportPhase.RulesUnavailable, c.phase.value)
    }
}
