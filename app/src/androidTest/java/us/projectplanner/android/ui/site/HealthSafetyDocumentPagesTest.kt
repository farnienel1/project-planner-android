package us.projectplanner.android.ui.site

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.FileReportForm
import us.projectplanner.android.data.FileReportOutcome
import us.projectplanner.android.data.FileReportPeople
import us.projectplanner.android.data.FileReportTarget
import us.projectplanner.android.data.FileReports
import us.projectplanner.android.data.HealthSafetyPage
import us.projectplanner.android.data.HsOtherView
import us.projectplanner.android.data.HsRamsView
import us.projectplanner.android.data.HsTalkPdf
import us.projectplanner.android.data.SiteJob
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.rulebook.ToolboxPickerTalk
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.filereport.LocalFileReports
import us.projectplanner.android.ui.showUnderEachCondition

/** A RAMS or H&S document's own page (parity A54): iOS `HSRamsDocumentDetailView` and `HSOtherDocumentDetailView`. */
@RunWith(AndroidJUnit4::class)
class HealthSafetyDocumentPagesTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val rams = HsRamsView(
        "R1", "Roof RAMS", "Roofing", "2", "Active", 1_000, "1 Dec 2026", "roof.pdf", "https://files.test/rams.pdf",
        uploadedTimeText = "1 Dec 2026, 09:00", reviewText = "1 Dec 2027", active = true,
    )
    private val other = HsOtherView("O1", "COSHH", null, "site_wide", 1_000, "1 Dec 2026", null, null, uploadedTimeText = "1 Dec 2026, 09:00", categoryText = "Site Wide", issuableLabel = "Issuable to client", issuableToClient = true)
    private val done = mutableListOf<String>()
    private val actions = HsDocumentActions(
        onClose = { done += "close" }, onOpen = { done += "open ${it.ref} ${it.title} ${it.noun}" }, onShare = { done += "share ${it.file.ref} ${it.file.noun} ${it.name}" },
        onReport = { done += "report ${it.surface} ${it.parentId} ${it.fileRef} ${it.fileName}" },
    )

    private val signing = HsDocumentActions(signLabel = "Send for signatures")

    private class Reports(private val label: String?) : FileReports {
        override val online = MutableStateFlow(true)
        override suspend fun linkLabel(target: FileReportTarget, people: FileReportPeople?): String? = label
        override suspend fun form(): FileReportForm? = null
        override suspend fun sendGate(online: Boolean): ActionGate = ActionGate.Enabled
        override suspend fun send(organizationId: String, uid: String, target: FileReportTarget, reason: String, details: String): FileReportOutcome = error("not sent here")
    }

    @Composable private fun Reporting(label: String? = "Report a problem with this file", content: @Composable () -> Unit) =
        CompositionLocalProvider(LocalFileReports provides Reports(label), content = content)

    private fun reach(tag: String) = rule.onNodeWithTag("hsDocument.page").performScrollToNode(hasTestTag(tag)).let { rule.onNodeWithTag(tag) }

    private fun says(vararg pairs: Pair<String, String>) = pairs.forEach { (label, value) ->
        reach("hsDocument.details")
        rule.onNodeWithText(label).assertExists()
        rule.onNodeWithText(value).assertExists()
    }

    @Test fun aRamsPageHasItsDetailsAndItsFile() {
        rule.setContent { Reporting { RamsDocumentContent(rams, actions) } }
        rule.onNodeWithText("RAMS").assertIsDisplayed()
        rule.onNodeWithText("Roof RAMS").assertIsDisplayed()
        rule.onNodeWithTag("hsDocument.status", useUnmergedTree = true).assertIsDisplayed()
        // One line reads as "TRADE / AREA, Roofing", in the iPhone's order.
        for (line in listOf("TRADE / AREA" to "Roofing", "VERSION" to "v2", "UPLOADED" to "1 Dec 2026, 09:00", "REVIEW DATE" to "1 Dec 2027")) says(line)
        rule.onNodeWithText("STATUS").assertExists()
        rule.onNodeWithText("FILE").assertExists()
        reach("hsDocument.preview").performClick()
        reach("hsDocument.share").performClick()
        assertEquals(listOf("open https://files.test/rams.pdf Roof RAMS RAMS", "share https://files.test/rams.pdf RAMS roof.pdf"), done)
    }

    /** `ramsDocumentStatus(...).active`: green, else amber (iOS `HSBadge` tone). Fails without the fix: it was green whatever the rules said. */
    @Test fun aRamsThatIsNotInUseHasAnAmberStatus() {
        var doc by mutableStateOf(rams)
        rule.setContent { Reporting { RamsDocumentContent(doc, actions) } }
        fun edge() = rule.onNodeWithTag("hsDocument.status", useUnmergedTree = true).captureToImage().toPixelMap().let { it[0, 0] }
        assertEquals(HS.GreenBg.toArgb(), edge().toArgb())
        doc = rams.copy(status = "Superseded", active = false)
        rule.waitForIdle()
        assertEquals(HS.AmberBg.toArgb(), edge().toArgb())
    }

    /** iOS: a document whose record holds no file name is shared as "RAMS.pdf" or "HS-Document.pdf". */
    @Test fun aFileWithNoNameIsSharedUnderTheIPhonesOwn() {
        var isRams by mutableStateOf(true)
        rule.setContent {
            Reporting { if (isRams) RamsDocumentContent(rams.copy(fileName = null), actions) else OtherDocumentContent(other.copy(url = "gs://bucket/coshh"), actions) }
        }
        rule.onNodeWithText("RAMS document").assertIsDisplayed()
        reach("hsDocument.share").performClick()
        rule.runOnIdle { isRams = false }
        reach("hsDocument.share").performClick()
        assertEquals(listOf("share https://files.test/rams.pdf RAMS RAMS.pdf", "share gs://bucket/coshh document HS-Document.pdf"), done)
    }

    /** iOS: a long press on "Preview RAMS" and the "…" menu both offer "Report a problem with this file". */
    @Test fun theFileIsReportedFromTheMenuOrALongPress() {
        rule.setContent { Reporting { RamsDocumentContent(rams, actions) } }
        rule.waitForIdle()
        rule.onNodeWithTag("hsDocument.more").performClick()
        rule.onNodeWithTag("hsDocument.more.report").performClick()
        reach("hsDocument.preview").performTouchInput { longClick() }
        rule.onNodeWithTag("hsDocument.preview.report").performClick()
        assertEquals(List(2) { "report health_safety R1 https://files.test/rams.pdf roof.pdf" }, done)
    }

    /** iOS `HSToolboxTalkDetailView`: the same "…" on the page of a talk the company uploaded; a library talk has no file to report. */
    @Test fun anUploadedTalksFileIsReportedFromTheMenu() {
        val talk = ToolboxTalkPage(ToolboxPickerTalk("up-1", "", "Hot works", "uploaded · General"), "Roofing", "Our own rules.", emptyList(), uploaded = true, fileUrl = "https://files.test/hot.pdf", pdf = HsTalkPdf(JsonObject(emptyMap())))
        var shown by mutableStateOf(talk)
        rule.setContent { Reporting { LibraryTalkContent(PageState.Ready(shown), onClose = {}, onIssue = {}, onOpenFile = {}, onReportFile = actions.onReport) } }
        rule.waitForIdle()
        rule.onNodeWithTag("toolboxTalk.more").performClick()
        rule.onNodeWithTag("toolboxTalk.more.report").performClick()
        assertEquals(listOf("report health_safety up-1 https://files.test/hot.pdf "), done)
        shown = talk.copy(uploaded = false, fileUrl = null)
        rule.waitForIdle()
        rule.onNodeWithTag("toolboxTalk.more").assertDoesNotExist()
    }

    @Test fun withoutTheRulebooksWordsNothingIsReported() {
        rule.setContent { Reporting(label = null) { RamsDocumentContent(rams, actions) } }
        rule.waitForIdle()
        rule.onNodeWithTag("hsDocument.more").assertDoesNotExist()
    }

    @Test fun anotherDocumentWithNoFileSaysSo() {
        rule.setContent { Reporting { OtherDocumentContent(other, actions) } }
        rule.onNodeWithText("COSHH").assertIsDisplayed()
        // The bar's title, and the line under the name when no file is attached.
        assertEquals(2, rule.onAllNodes(androidx.compose.ui.test.hasText("H&S document"), useUnmergedTree = true).fetchSemanticsNodes().size)
        says("TRADE" to "General", "CATEGORY" to "Site Wide", "UPLOADED" to "1 Dec 2026, 09:00", "ISSUABLE TO CLIENT" to "Yes")
        rule.onNodeWithText("FILE").assertDoesNotExist()
        reach("hsDocument.noFile").assertIsDisplayed()
        rule.onNodeWithText("This document has details but no uploaded file to preview.").assertExists()
        for (gone in listOf("preview", "share", "more", "status")) rule.onNodeWithTag("hsDocument.$gone", useUnmergedTree = true).assertDoesNotExist()
    }

    /** iOS "Send for signatures", also on a RAMS with no file; only for whoever may send a talk, and never without the rulebook's word for it. */
    @Test fun aRamsIsSentForSignaturesByWhoeverMaySendATalk() {
        val page = HealthSafetyPage(SiteJob("p1", "projects", "P1", "High Street"), operativeMode = false, issues = emptyList(), rams = listOf(rams.copy(url = null)), others = listOf(other))
        var shown by mutableStateOf(page)
        var key by mutableStateOf("rams:R1")
        var label by mutableStateOf<String?>("Send for signatures")
        rule.setContent { Reporting { HsDocumentDialog(shown, key, HsDocumentActions(signLabel = label, onSign = { done += "sign ${it.id}" })) } }
        reach("hsDocument.sign").performClick()
        assertEquals(listOf("sign R1"), done)
        rule.runOnIdle { label = null }
        rule.onNodeWithTag("hsDocument.sign").assertDoesNotExist()
        rule.runOnIdle { label = "Send for signatures"; shown = page.copy(operativeMode = true) }
        rule.onNodeWithTag("hsDocument.sign").assertDoesNotExist()
        rule.runOnIdle { shown = page; key = "other:O1" }
        rule.onNodeWithTag("hsDocument.sign").assertDoesNotExist()
    }

    /** The page shows the live page's copy, and goes when the document does. */
    @Test fun theOpenDocumentIsTheLivePages() {
        val page = HealthSafetyPage(SiteJob("p1", "projects", "P1", "High Street"), operativeMode = true, issues = emptyList(), rams = listOf(rams), others = listOf(other))
        var shown by mutableStateOf(page)
        rule.setContent { Reporting { HsDocumentDialog(shown, "rams:R1", actions) } }
        rule.onNodeWithText("Roof RAMS").assertIsDisplayed()
        rule.runOnIdle { shown = page.copy(rams = listOf(rams.copy(title = "Roof RAMS, revised"))) }
        rule.onNodeWithText("Roof RAMS, revised").assertIsDisplayed()
        rule.runOnIdle { shown = page.copy(rams = emptyList()) }
        rule.onNodeWithTag("hsDocument.page").assertDoesNotExist()
    }

    @Test fun theDocumentPageStaysUsableUnderEachCondition() = rule.showUnderEachCondition(content = { Reporting { RamsDocumentContent(rams, signing, maySend = true) } }) { _ ->
        for (tag in listOf("hsDocument.header", "hsDocument.details")) {
            reach(tag)
            rule.assertTextsNotCut(tag)
        }
        reach("hsDocument.preview").assertUsable()
        reach("hsDocument.share").assertUsable()
        reach("hsDocument.sign").assertUsable()
        rule.assertTextsNotCut("hsDocument.sign")
        // The bar scrolls with the page, as on every page: back to the top for its "…".
        reach("hsDocument.more").assertUsable()
    }
}
