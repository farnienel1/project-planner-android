package us.projectplanner.android.ui.filereport

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.json.JsonObject
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.FetchMode
import us.projectplanner.android.data.FetchOutcome
import us.projectplanner.android.data.FileReportForm
import us.projectplanner.android.data.FileReportOutcome
import us.projectplanner.android.data.FileReportReason
import us.projectplanner.android.data.FileReportPeople
import us.projectplanner.android.data.FileReportTarget
import us.projectplanner.android.data.FileReports
import us.projectplanner.android.data.HealthSafetyPage
import us.projectplanner.android.data.HsRamsView
import us.projectplanner.android.data.SiteAuditItemView
import us.projectplanner.android.data.SiteAuditView
import us.projectplanner.android.data.SiteAuditsPage
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.StoredLink
import us.projectplanner.android.data.SiteJob
import us.projectplanner.android.data.VariationFile
import us.projectplanner.android.data.VariationView
import us.projectplanner.android.data.VariationsPage
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.rulebook.DeadlineListChoices
import us.projectplanner.android.ui.PhoneCondition
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.deadlines.DeadlineCardUi
import us.projectplanner.android.ui.deadlines.DeadlineFiltersUi
import us.projectplanner.android.ui.deadlines.DeadlineListUi
import us.projectplanner.android.ui.deadlines.DeadlineTimelineUi
import us.projectplanner.android.ui.deadlines.DeadlineDetailContent
import us.projectplanner.android.ui.deadlines.DeadlinesUi
import us.projectplanner.android.ui.keepKeyboardDown
import us.projectplanner.android.ui.setContentWithoutKeyboard
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.textOf
import us.projectplanner.android.ui.site.HealthSafetyContent
import us.projectplanner.android.ui.site.SiteAuditDetailContent
import us.projectplanner.android.ui.site.VariationDetailContent
import us.projectplanner.android.ui.tasks.TaskCardUi
import us.projectplanner.android.ui.tasks.TaskDetailContent
import us.projectplanner.android.ui.tasks.TaskDetailUi
import us.projectplanner.android.ui.viewer.AndroidFileInspector
import us.projectplanner.android.ui.viewer.FileViewerController
import us.projectplanner.android.ui.viewer.FileViewerScreen
import us.projectplanner.android.ui.viewer.rememberFileViewerRequest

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

    @Before fun noKeyboard() = rule.keepKeyboardDown()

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
        notSentMessage = "The report could not be sent. Try again.",
        unknownMessage = "It is not known whether your report was sent. You can send it again: the same report is never made twice.",
    )

    private class FakeReports(
        private val label: String?,
        private val form: FileReportForm?,
        /** When given, each send waits for it (the server has not answered yet). */
        private val hold: CompletableDeferred<Unit>? = null,
    ) : FileReports {
        override val online = MutableStateFlow(true)
        val sent = mutableListOf<String>()
        override suspend fun linkLabel(target: FileReportTarget, people: FileReportPeople?): String? = label
        override suspend fun form(): FileReportForm? = form
        override suspend fun sendGate(online: Boolean): ActionGate =
            if (online) ActionGate.Enabled else ActionGate.Disabled("Connect to the internet to change this")
        override suspend fun send(organizationId: String, uid: String, target: FileReportTarget, reason: String, details: String): FileReportOutcome {
            sent += "${target.surface}|${target.parentId}|$reason|$details"
            hold?.await()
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

    /** Launch checklist 6.7: the bar's title and buttons never run into each other, and each reason can be reached. */
    @Test fun staysUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        val pressed = mutableListOf<String>()
        rule.showUnderEachCondition(content = {
            FileReportContent(
                formPhase(reason = "wrong_file"),
                FileReportActions(onCancel = { pressed += "cancel" }, onSend = { pressed += "send" }, onChoose = { pressed += it }),
            )
        }) { condition ->
            fun bounds(tag: String) = rule.onNodeWithTag(tag).getUnclippedBoundsInRoot()
            listOf("cancel", "title", "send").forEach {
                rule.onNodeWithTag("fileReport.$it").assertUsable()
                rule.textOf("fileReport.$it").assertTextNotCut()
            }
            val title = bounds("fileReport.title")
            assertTrue("Cancel runs into the title", bounds("fileReport.cancel").right <= title.left)
            assertTrue("Send report runs into the title", title.right <= bounds("fileReport.send").left)
            if (condition.dark) rule.textOf("fileReport.title").assertStandsOutInDark()
            rule.onNodeWithTag("fileReport.reason.other").assertUsable().performClick()
            rule.onNodeWithTag("fileReport.send").performClick()
            rule.onNodeWithTag("fileReport.cancel").performClick()
        }
        assertEquals(PhoneCondition.entries.flatMap { listOf("other", "send", "cancel") }, pressed)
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

    /** RULEBOOK §1 (1.186.0): nobody can tell whether it was sent. Said as that, and the same report may be sent again. */
    @Test fun aReportNobodyCanTellAboutSaysSoAndMayBeSentAgain() {
        var sent = 0
        rule.setContent { FileReportContent(formPhase(reason = "other").copy(unknown = true), FileReportActions(onSend = { sent++ })) }
        rule.onNodeWithTag("fileReport.unknown").assertTextEquals("It is not known whether your report was sent. You can send it again: the same report is never made twice.")
        rule.onNodeWithTag("fileReport.failed").assertDoesNotExist()
        rule.onNodeWithTag("fileReport.cancel").assertIsEnabled()
        rule.onNodeWithTag("fileReport.send").assertIsEnabled().performClick()
        assertEquals(1, sent)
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
        rule.setContentWithoutKeyboard {
            val scope = rememberCoroutineScope()
            val controller = remember { FileReportController(target, "org1", "u1", reports, scope) }
            LaunchedEffect(Unit) { controller.start() }
            val phase by controller.phase.collectAsState()
            val done by controller.closed.collectAsState()
            LaunchedEffect(done) { if (done) closed++ }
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

    @Test fun aRotationWhileSendingKeepsTheReportAndSendsItOnce() {
        val hold = CompletableDeferred<Unit>()
        val reports = FakeReports(label, form, hold)
        var closed = 0
        val target = FileReportTarget("task_attachment", "t-late", "https://files.test/spec.pdf", "spec.pdf")
        val session = Session("u1", null, "org1", "Test Org", "Europe/London", "operative", JsonObject(emptyMap()), JsonObject(emptyMap()))
        val restore = StateRestorationTester(rule)
        restore.setContent {
            // As a screen does: the sheet is open until it closes itself (kept across the rebuild like `reporting`).
            var open by rememberSaveable { mutableStateOf(true) }
            if (open) FileReportDialog(target, session, reports, onClose = { closed++; open = false })
        }
        rule.onNodeWithTag("fileReport.reason.wrong_file").performClick()
        rule.onNodeWithTag("fileReport.send").performClick()
        rule.onNodeWithText("Sending…").assertIsDisplayed()
        // The screen is rebuilt as on a rotation: the same report is still on its way, nothing is sent again.
        restore.emulateSavedInstanceStateRestore()
        rule.onNodeWithText("Sending…").assertIsDisplayed()
        rule.onNodeWithTag("fileReport.send").performClick()
        assertEquals(1, reports.sent.size)
        hold.complete(Unit)
        rule.onNodeWithTag("fileReport.sentCopy").assertIsDisplayed()
        restore.emulateSavedInstanceStateRestore()
        rule.onNodeWithTag("fileReport.sentCopy").assertIsDisplayed()
        rule.waitUntil(5_000) { closed == 1 }
        rule.onNodeWithTag("fileReport").assertDoesNotExist()
        assertEquals(1, closed)
        assertEquals(1, reports.sent.size)
    }

    /** Known issue #66 (7): turning the phone keeps the reason and the details, as on the iPhone. */
    @Test fun aRotationKeepsTheReasonAndTheDetails() {
        val reports = FakeReports(label, form)
        val target = FileReportTarget("task_attachment", "t-late", "https://files.test/spec.pdf", "spec.pdf")
        val session = Session("u1", null, "org1", "Test Org", "Europe/London", "operative", JsonObject(emptyMap()), JsonObject(emptyMap()))
        val restore = StateRestorationTester(rule)
        restore.setContentWithoutKeyboard { FileReportDialog(target, session, reports, onClose = {}) }
        rule.onNodeWithTag("fileReport.reason.wrong_file").performClick()
        rule.onNodeWithTag("fileReport.details").performTextInput("Not this job")
        restore.emulateSavedInstanceStateRestore()
        rule.onNodeWithTag("fileReport.reason.wrong_file.tick", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("fileReport.details").assertTextContains("Not this job")
    }

    // MARK: where the link shows

    private val card = TaskCardUi(
        id = "t-late", title = "Fix fuse board", details = "Board in the riser", statusLabel = "To do", statusTone = "grey",
        priorityLabel = "High", priorityTone = "amber", dueLabel = "7 days overdue", dueSecondary = "1 Dec 2026", dueTone = "red",
        overdue = true, checklistDone = 1, checklistTotal = 2, jobLine = "P-104 High Street", jobIsSmallWorks = false,
        managers = listOf("Mo Manager"), operatives = listOf("Al Op"), createdBy = "Bo Boss",
    )
    private val task = TaskDetailUi.Ready(
        card = card, createdDay = null, removedNote = null, checklist = emptyList(), photos = 1, hasFile = true, fileName = "spec.pdf",
        completedBy = null, completedAt = null, completionNotes = null, completionPhotos = emptyList(), completionFiles = emptyList(), offline = false,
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
            rams = listOf(HsRamsView("R1", "Roof RAMS", "Roofing", "2", "live", null, null, "roof.pdf", "https://files.test/rams.pdf", active = true)),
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
            items = listOf(SiteAuditItemView("i1", "Crack", "Hall", "", "Fill it", "https://files.test/crack.jpg", photoRef = "gs://bucket/organizations/org1/siteAudits/crack.jpg")),
        )
        rule.setContent {
            CompositionLocalProvider(LocalFileReports provides FakeReports(label, form)) {
                SiteAuditDetailContent(PageState.Ready(SiteAuditsPage(SiteJob("p1", "projects", "P1", "High Street"), listOf(audit))), "a1", onBack = {}, onOpenPhoto = {}, onReportFile = { reported += it })
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("siteAuditDetail.page").performScrollToNode(hasTestTag("siteAuditDetail.item.i1.photo"))
        rule.onNodeWithTag("siteAuditDetail.item.i1.photo", useUnmergedTree = true).performTouchInput { longClick() }
        rule.onNodeWithTag("siteAuditDetail.item.i1.report").performClick()
        // The stored reference as written (iOS passes the raw imageURL), not the safe link the photo opens.
        assertEquals(listOf(FileReportTarget("site_audit", "a1", "gs://bucket/organizations/org1/siteAudits/crack.jpg", "")), reported)
    }

    /** iOS opens the photo in a sheet of its own with "…" (SiteAuditView.swift:2297–2326); Android opened the web browser. */
    @Test fun aSiteAuditPhotoOpensInTheAppAndItsMenuOffersTheReport() {
        val reported = mutableListOf<FileReportTarget>()
        val asked = mutableListOf<Pair<String, FetchMode>>()
        val audit = SiteAuditView(
            id = "a1", type = "Snags", customTitle = "", jobNumber = "P1", jobName = "High Street", authorName = "Bo Boss",
            dayKey = "2026-12-07", dayText = "7 Dec 2026", createdAtMs = 1796634000000,
            items = listOf(SiteAuditItemView("i1", "Crack", "Hall", "", "Fill it", "https://files.test/crack.jpg", photoRef = "https://files.test/crack.jpg?as=stored")),
        )
        rule.setContent {
            var viewing by rememberFileViewerRequest()
            CompositionLocalProvider(LocalFileReports provides FakeReports(label, form)) {
                SiteAuditDetailContent(PageState.Ready(SiteAuditsPage(SiteJob("p1", "projects", "P1", "High Street"), listOf(audit))), "a1", onBack = {}, onOpenPhoto = { viewing = it })
                viewing?.let { request ->
                    val scope = rememberCoroutineScope()
                    // Offline: the viewer's own words and Try again, as for its other files.
                    val controller = remember { FileViewerController(request, scope, { ref, mode -> asked += ref to mode; FetchOutcome.Unreachable }, AndroidFileInspector) }
                    FileViewerScreen(controller, onClose = { viewing = null }, onReport = { reported += it })
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("siteAuditDetail.page").performScrollToNode(hasTestTag("siteAuditDetail.item.i1.photo"))
        rule.onNodeWithTag("siteAuditDetail.item.i1.photo", useUnmergedTree = true).performClick()
        // The viewer looks at the file on a thread of its own, which the rule does not wait for.
        rule.waitUntil(5_000) { rule.onAllNodes(hasTestTag("fileViewer.failed")).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("This file can't be opened. Check your connection and try again.").assertIsDisplayed()
        rule.onNodeWithTag("fileViewer.more").performClick()
        rule.onNodeWithTag("fileViewer.more.report").performClick()
        assertEquals(listOf("https://files.test/crack.jpg" to FetchMode.Attachment), asked)
        assertEquals(listOf(FileReportTarget("site_audit", "a1", "https://files.test/crack.jpg?as=stored", "")), reported)
        rule.onNodeWithTag("fileViewer.close").performClick()
        rule.onNodeWithTag("fileViewer").assertDoesNotExist()
    }

    @Test fun aLongPressOnVariationEvidenceOffersTheReport() {
        val reported = mutableListOf<FileReportTarget>()
        val opened = mutableListOf<String>()
        val variation = VariationView(
            id = "v1", voNumber = "VO-001", fromTracker = false, status = "open", heading = "Extra socket", description = "",
            previousNumbers = emptyList(), hours = "0", materialsCount = 0, evidenceCount = 1, cost = "£0.00",
            raisedBy = "Bo Boss", raisedOn = "1 Dec 2026", createdAtMs = 1796115600000,
            labour = emptyList(), materials = emptyList(), costLines = emptyList(),
            evidence = listOf(VariationFile("e1", "photo.jpg", false, "https://files.test/photo.jpg", storagePath = "organizations/org1/variations/v1/photo.jpg")),
            removedHeading = null, removed = emptyList(), statusHistory = emptyList(), numberHistory = emptyList(),
        )
        val page = VariationsPage(
            job = SiteJob("p1", "projects", "P1", "High Street"), allowed = true, trackerEnabled = true,
            variations = listOf(variation), openCount = 1, hours = "0", cost = "£0.00",
        )
        rule.setContent {
            CompositionLocalProvider(LocalFileReports provides FakeReports(label, form)) {
                VariationDetailContent(PageState.Ready(page), "v1", "Europe/London", onBack = {}, onOpenFile = { opened += it.id }, onReportFile = { reported += it })
            }
        }
        rule.onNodeWithTag("variation.page").performScrollToNode(hasTestTag("variation.evidence.e1"))
        rule.waitForIdle()
        rule.onNodeWithTag("variation.evidence.e1", useUnmergedTree = true).performTouchInput { longClick() }
        rule.onNodeWithTag("variation.evidence.e1.report").performClick()
        assertEquals(listOf(FileReportTarget("variation_evidence", "v1", "organizations/org1/variations/v1/photo.jpg", "photo.jpg")), reported)
        assertTrue(opened.isEmpty())
    }

    @Test fun aLongPressOnCompletionProofOffersTheReport() {
        val reported = mutableListOf<FileReportTarget>()
        val proof = task.copy(
            photos = 0, hasFile = false, fileName = null, fileUrl = null, imageUrls = emptyList(), completedBy = "Al Op",
            completionPhotos = listOf(StoredLink("https://files.test/proof.jpg", "https://files.test/proof.jpg")),
            completionFiles = listOf(StoredLink("https://files.test/cert.pdf", "https://files.test/cert.pdf")),
        )
        rule.setContent {
            CompositionLocalProvider(LocalFileReports provides FakeReports(label, form)) {
                TaskDetailContent(proof, onBack = {}, onReportFile = { reported += it })
            }
        }
        rule.onNodeWithTag("task.page").performScrollToNode(hasTestTag("task.completion"))
        rule.waitForIdle()
        rule.onNodeWithTag("task.completion.image.1", useUnmergedTree = true).performTouchInput { longClick() }
        rule.onNodeWithTag("task.completion.image.1.report").performClick()
        rule.onNodeWithTag("task.completion.file.1", useUnmergedTree = true).performTouchInput { longClick() }
        rule.onNodeWithTag("task.completion.file.1.report").performClick()
        // iOS `completionReportTarget(url)`: surface "task_attachment", the task's id, the stored link, no file name.
        assertEquals(
            listOf(
                FileReportTarget("task_attachment", "t-late", "https://files.test/proof.jpg", ""),
                FileReportTarget("task_attachment", "t-late", "https://files.test/cert.pdf", ""),
            ),
            reported,
        )
    }

    @Test fun aLongPressOnADeadlineFileOffersTheReport() {
        val reported = mutableListOf<FileReportTarget>()
        val card = DeadlineCardUi(
            id = "d1", title = "1st fix", statusLabel = "Behind pace", tone = "amber", group = "thisWeek", dueText = "Due in 2 days", pill = "2d",
            progressPercent = 20, paceText = null, dueDay = "Thu 10 Dec 2026", startDay = "", movedNote = "", critical = false,
            location = null, trade = null, responsible = emptyList(), company = null, reminderDays = null, scope = null,
            fileRef = "organizations/org1/deadlines/drawings.pdf", fileLink = "organizations/org1/deadlines/drawings.pdf", fileName = "drawings.pdf",
        )
        val ui = DeadlinesUi.Ready(
            subtitle = "", words = emptyMap(), all = listOf(card), reopenLabel = "", canManage = false, offline = false,
            list = DeadlineListUi(
                summary = "", tabs = emptyList(), groups = emptyList(), empty = null, timeline = DeadlineTimelineUi(42, 0f, emptyList(), emptyList(), null),
                filters = DeadlineFiltersUi(DeadlineListChoices(), DeadlineListChoices(), emptyList(), "", emptyList(), emptyList(), "", emptyList(), emptyList(), active = false),
            ),
        )
        rule.setContent {
            CompositionLocalProvider(LocalFileReports provides FakeReports(label, form)) {
                DeadlineDetailContent(ui, "d1", onBack = {}, onReportFile = { reported += it })
            }
        }
        rule.onNodeWithTag("deadline.page").performScrollToNode(hasTestTag("deadline.attached"))
        rule.waitForIdle()
        rule.onNodeWithTag("deadline.file").performTouchInput { longClick() }
        rule.onNodeWithText(label).assertIsDisplayed()
        rule.onNodeWithTag("deadline.file.report").performClick()
        // iOS `FileReportTarget(surface: "deadline", parentId: live.id, fileRef: live.fileURL ?? "", fileName: live.fileName ?? "")`.
        assertEquals(listOf(FileReportTarget("deadline", "d1", "organizations/org1/deadlines/drawings.pdf", "drawings.pdf")), reported)
    }
}
