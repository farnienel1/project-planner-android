package us.projectplanner.android.ui.filereport

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.FileReportForm
import us.projectplanner.android.data.FileReportOutcome
import us.projectplanner.android.data.FileReportReason
import us.projectplanner.android.data.FileReportTarget
import us.projectplanner.android.data.FileReports
import us.projectplanner.android.data.HealthSafetyPage
import us.projectplanner.android.data.HsRamsView
import us.projectplanner.android.data.SiteAuditItemView
import us.projectplanner.android.data.SiteAuditView
import us.projectplanner.android.data.SiteAuditsPage
import us.projectplanner.android.data.SiteJob
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.site.HealthSafetyContent
import us.projectplanner.android.ui.site.SiteAuditDetailContent
import us.projectplanner.android.ui.tasks.TaskCardUi
import us.projectplanner.android.ui.tasks.TaskDetailContent
import us.projectplanner.android.ui.tasks.TaskDetailUi

/**
 * "Report this file" (parity A24 / D1, iOS `FileReportSheet` and `FileReportMenuButton`): the sheet's states and the long
 * press that offers it on a task's attachments, a RAMS row and a site audit photo. The rulebook and the write are faked
 * ([FileReports]); the words are the rulebook's own (1.122.2). The real rulebook answers are tested in
 * `FileReportRulesTest` (core:rulebook) and `FileReporterTest` (core:data, JVM); the write against web's rules in
 * `FileReportRulesEmulatorTest` (core:data, needs the Firebase emulators).
 */
@RunWith(AndroidJUnit4::class)
class FileReportContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val label = "Report a problem with this file"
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

    private class FakeReports(private val label: String?, private val form: FileReportForm?) : FileReports {
        override val online = MutableStateFlow(true)
        val sent = mutableListOf<String>()
        override suspend fun linkLabel(target: FileReportTarget): String? = label
        override suspend fun form(): FileReportForm? = form
        override suspend fun sendGate(online: Boolean): ActionGate =
            if (online) ActionGate.Enabled else ActionGate.Disabled("Connect to the internet to change this")
        override suspend fun send(organizationId: String, uid: String, target: FileReportTarget, reason: String, details: String): FileReportOutcome {
            sent += "${target.surface}|${target.parentId}|$reason|$details"
            return FileReportOutcome.Sent
        }
    }

    private fun formPhase(reason: String? = null, sending: Boolean = false, failed: Boolean = false, offline: String? = null) =
        FileReportPhase.Form(form, reason, "", sending, failed, offline, gateKnown = true)

    // MARK: the sheet

    @Test fun theFormShowsTheRulebooksReasonsAndWaitsForOne() {
        rule.setContent { FileReportContent(formPhase(), FileReportActions()) }
        rule.onNodeWithTag("fileReport.title").assertTextEquals("Report this file")
        rule.onNodeWithText("An admin in your company will review it.").assertIsDisplayed()
        rule.onNodeWithText("Wrong file or wrong job").assertIsDisplayed()
        rule.onNodeWithText("Something else").assertIsDisplayed()
        rule.onNodeWithText("Details (optional)").assertIsDisplayed()
        rule.onNodeWithTag("fileReport.send").assertIsNotEnabled()
        rule.onNodeWithText("Send report").assertIsDisplayed()
        rule.onNodeWithTag("fileReport.cancel").assertIsEnabled()
    }

    @Test fun aChosenReasonIsTickedAndSendIsOffered() {
        val pressed = mutableListOf<String>()
        rule.setContent { FileReportContent(formPhase(reason = "wrong_file"), FileReportActions(onSend = { pressed += "send" }, onChoose = { pressed += it })) }
        rule.onNodeWithTag("fileReport.reason.wrong_file").assertIsSelected()
        rule.onNodeWithTag("fileReport.reason.wrong_file.tick", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("fileReport.reason.other").performClick()
        rule.onNodeWithTag("fileReport.send").assertIsEnabled().performClick()
        assertEquals(listOf("other", "send"), pressed)
    }

    @Test fun whileSendingNothingCanBePressed() {
        rule.setContent { FileReportContent(formPhase(reason = "other", sending = true), FileReportActions()) }
        rule.onNodeWithText("Sending…").assertIsDisplayed()
        rule.onNodeWithTag("fileReport.send").assertIsNotEnabled()
        rule.onNodeWithTag("fileReport.cancel").assertIsNotEnabled()
    }

    @Test fun aReportNotSentSaysSo() {
        rule.setContent { FileReportContent(formPhase(reason = "other", failed = true), FileReportActions()) }
        rule.onNodeWithTag("fileReport.failed").assertTextEquals("The report could not be sent. Try again.")
    }

    @Test fun offlineSendIsGreyedWithTheRulebooksMessage() {
        rule.setContent { FileReportContent(formPhase(reason = "other", offline = "Connect to the internet to change this"), FileReportActions()) }
        rule.onNodeWithTag("fileReport.send").assertIsNotEnabled()
        rule.onNodeWithTag("fileReport.offline").assertTextEquals("Connect to the internet to change this")
    }

    @Test fun sentShowsTheRulebooksMessageAndNoButtons() {
        rule.setContent { FileReportContent(FileReportPhase.Sent(form.sentCopy, "Pending sync"), FileReportActions()) }
        rule.onNodeWithTag("fileReport.sentCopy").assertTextEquals("Thanks — an admin will review this.")
        rule.onNodeWithTag("fileReport.pending").assertTextEquals("Pending sync")
        rule.onNodeWithTag("fileReport.send").assertDoesNotExist()
        rule.onNodeWithTag("fileReport.cancel").assertDoesNotExist()
    }

    @Test fun noRulebookAnswerSaysSoWithTryAgain() {
        var retried = 0
        rule.setContent { FileReportContent(FileReportPhase.RulesUnavailable, FileReportActions(onRetry = { retried++ })) }
        rule.onNodeWithText("Couldn't load the rules — try again").assertIsDisplayed()
        rule.onNodeWithTag("fileReport.retry").performClick()
        assertEquals(1, retried)
    }

    @Test fun theWholeSheetSendsAndClosesAfterTheSentMessage() {
        val reports = FakeReports(label, form)
        var closed = 0
        val target = FileReportTarget("task_attachment", "t-late", "https://files.test/spec.pdf", "spec.pdf")
        rule.setContent {
            val scope = rememberCoroutineScope()
            val controller = remember { FileReportController(target, "org1", "u1", reports, scope, onClose = { closed++ }) }
            LaunchedEffect(Unit) { controller.load() }
            val phase by controller.phase.collectAsState()
            FileReportContent(phase, FileReportActions(onSend = controller::send, onChoose = controller::choose, onDetails = controller::editDetails))
        }
        rule.onNodeWithTag("fileReport.reason.wrong_file").performClick()
        rule.onNodeWithTag("fileReport.details").performTextInput("Not this job")
        rule.waitForIdle()
        // Hold the clock so the sent message can be seen before the sheet's 1.5 s close.
        rule.mainClock.autoAdvance = false
        rule.onNodeWithTag("fileReport.send").performClick()
        rule.mainClock.advanceTimeByFrame()
        rule.onNodeWithTag("fileReport.sentCopy").assertIsDisplayed()
        assertEquals(listOf("task_attachment|t-late|wrong_file|Not this job"), reports.sent)
        assertEquals(0, closed)
        rule.mainClock.advanceTimeBy(FileReportController.CLOSE_DELAY_MILLIS + 100)
        rule.waitUntil(3_000) { closed == 1 }
        rule.mainClock.autoAdvance = true
    }

    // MARK: where the link shows

    private val card = TaskCardUi(
        id = "t-late", title = "Fix fuse board", details = "Board in the riser", statusLabel = "To do", statusTone = "grey",
        priorityLabel = "High", priorityTone = "amber", dueLabel = "7 days overdue", dueSecondary = "1 Dec 2026", dueTone = "red",
        overdue = true, checklistDone = 1, checklistTotal = 2, jobLine = "P-104 · High Street", jobIsSmallWorks = false,
        managers = listOf("Mo Manager"), operatives = listOf("Al Op"), createdBy = "Bo Boss",
    )
    private val task = TaskDetailUi.Ready(
        card = card, createdDay = null, removedNote = null, checklist = emptyList(), photos = 1, hasFile = true, fileName = "spec.pdf",
        completedBy = null, completedDay = null, completionNotes = null, completionPhotos = 0, completionFiles = 0, offline = false,
        fileUrl = "https://files.test/spec.pdf", imageUrls = listOf("https://files.test/p1.jpg"),
    )

    @Test fun aLongPressOnATaskAttachmentOffersTheReport() {
        val reported = mutableListOf<FileReportTarget>()
        val opened = mutableListOf<String>()
        rule.setContent {
            CompositionLocalProvider(LocalFileReports provides FakeReports(label, form)) {
                TaskDetailContent(task, onBack = {}, onOpenAttachment = { url, _ -> opened += url }, onReportFile = { reported += it })
            }
        }
        rule.onNodeWithTag("task.page").performScrollToNode(hasTestTag("task.attachments"))
        rule.waitForIdle()
        rule.onNodeWithTag("task.attachment.file", useUnmergedTree = true).performTouchInput { longClick() }
        rule.onNodeWithText(label).assertIsDisplayed()
        rule.onNodeWithTag("task.attachment.file.report").performClick()
        assertEquals(listOf(FileReportTarget("task_attachment", "t-late", "https://files.test/spec.pdf", "spec.pdf")), reported)
        rule.onNodeWithTag("task.attachment.image.1", useUnmergedTree = true).performTouchInput { longClick() }
        rule.onNodeWithTag("task.attachment.image.1.report").performClick()
        // iOS passes no file name for an attached image.
        assertEquals(FileReportTarget("task_attachment", "t-late", "https://files.test/p1.jpg", ""), reported.last())
        // A tap still opens the viewer.
        rule.onNodeWithTag("task.attachment.file", useUnmergedTree = true).performClick()
        assertEquals(listOf("https://files.test/spec.pdf"), opened)
    }

    @Test fun noLinkWhenTheRulebookOffersNone() {
        val reported = mutableListOf<FileReportTarget>()
        rule.setContent {
            CompositionLocalProvider(LocalFileReports provides FakeReports(null, form)) {
                TaskDetailContent(task, onBack = {}, onReportFile = { reported += it })
            }
        }
        rule.onNodeWithTag("task.page").performScrollToNode(hasTestTag("task.attachments"))
        rule.waitForIdle()
        rule.onNodeWithTag("task.attachment.file", useUnmergedTree = true).performTouchInput { longClick() }
        rule.onNodeWithText(label).assertDoesNotExist()
        assertTrue(reported.isEmpty())
    }

    @Test fun aLongPressOnARamsViewOffersTheReport() {
        val reported = mutableListOf<FileReportTarget>()
        val page = HealthSafetyPage(
            job = SiteJob("p1", "projects", "P1", "High Street"),
            operativeMode = false,
            issues = emptyList(),
            rams = listOf(HsRamsView("R1", "Roof RAMS", "Roofing", "2", "live", null, null, "roof.pdf", "https://files.test/rams.pdf")),
            others = emptyList(),
        )
        rule.setContent {
            CompositionLocalProvider(LocalFileReports provides FakeReports(label, form)) {
                HealthSafetyContent(PageState.Ready(page), "projects", "rams", onTab = {}, onBack = {}, onOpenFile = {}, onReportFile = { reported += it })
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("healthSafety.rams.R1.view", useUnmergedTree = true).performTouchInput { longClick() }
        rule.onNodeWithTag("healthSafety.rams.R1.report").performClick()
        assertEquals(listOf(FileReportTarget("health_safety", "R1", "https://files.test/rams.pdf", "roof.pdf")), reported)
    }

    @Test fun aLongPressOnASiteAuditPhotoOffersTheReport() {
        val reported = mutableListOf<FileReportTarget>()
        val audit = SiteAuditView(
            id = "a1", type = "Snags", customTitle = "", jobNumber = "P1", jobName = "High Street", authorName = "Bo Boss",
            dayKey = "2026-12-07", dayText = "7 Dec 2026", createdAtMs = 1796634000000,
            items = listOf(SiteAuditItemView("i1", "Crack", "Hall", "", "Fill it", "https://files.test/crack.jpg")),
        )
        rule.setContent {
            CompositionLocalProvider(LocalFileReports provides FakeReports(label, form)) {
                SiteAuditDetailContent(PageState.Ready(SiteAuditsPage(SiteJob("p1", "projects", "P1", "High Street"), listOf(audit))), "a1", onBack = {}, onOpenPhoto = {}, onReportFile = { reported += it })
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("siteAuditDetail.item.i1.photo", useUnmergedTree = true).performTouchInput { longClick() }
        rule.onNodeWithTag("siteAuditDetail.item.i1.report").performClick()
        assertEquals(listOf(FileReportTarget("site_audit", "a1", "https://files.test/crack.jpg", "")), reported)
    }
}
