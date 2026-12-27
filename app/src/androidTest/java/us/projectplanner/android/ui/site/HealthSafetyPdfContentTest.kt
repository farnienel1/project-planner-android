package us.projectplanner.android.ui.site

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.HealthSafetyPage
import us.projectplanner.android.data.HsIssueView
import us.projectplanner.android.data.HsSignerView
import us.projectplanner.android.data.HsTalkPdf
import us.projectplanner.android.data.SiteJob
import us.projectplanner.android.rulebook.ToolboxPickerTalk
import us.projectplanner.android.rulebook.ToolboxTalkPicker
import us.projectplanner.android.ui.applock.LocalAppLockCovering
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.showUnderEachCondition
import java.io.File
import java.io.IOException

/**
 * Where a toolbox talk is had as a PDF (parity A54): the tracking page's "View signed toolbox talk", an uploaded talk's
 * signatures, a library talk's "Download", the blank template and the page read before signing. The PDF: [ToolboxTalkPdfTest].
 */
@RunWith(AndroidJUnit4::class)
class HealthSafetyPdfContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val asked = mutableListOf<Pair<ToolboxTalkDocument, String?>>()
    private val pdf = HsTalkPdf(JsonObject(mapOf("id" to JsonPrimitive("TBT-GEN-001"), "title" to JsonPrimitive("Ladders"))))
    private val sam = HsSignerView("u1", "Sam Site", "Electrician", true, "1 Dec 2026, 14:05", signedAtMs = 1_000)
    private val jo = HsSignerView("u2", "Jo Bloggs", "Plumber", false, null)
    private val talk = HsIssueView(
        "I1", "Ladders", "TBT-GEN-001", "General", false, "2026-12-21", null, "21 Dec 2026", null, "awaiting", 2, purpose = "Use ladders safely.",
        keyPoints = listOf("Three points of contact"), signers = listOf(sam, jo), talkPdf = pdf.copy(projectLabel = "C123"),
    )
    private val uploaded = talk.copy(id = "I2", title = "Hot works", customTalk = true)

    @Composable private fun Asking(content: @Composable () -> Unit) =
        CompositionLocalProvider(LocalTalkPdfs provides { document, title -> asked += document to title }, content = content)

    private fun press(page: String, tag: String) {
        rule.onNodeWithTag("$page.page").performScrollToNode(hasTestTag(tag))
        rule.onNodeWithTag(tag).assertIsDisplayed().performClick()
    }

    @Test fun theTrackingPageOpensTheSignedTalkFirstAmongItsActions() {
        var opened = 0
        rule.setContent { TrackIssueContent(talk, onClose = {}, onViewSigned = { opened++ }) }
        rule.onNodeWithTag("hsTrackIssue.page").performScrollToNode(hasTestTag("hsTrackIssue.viewSigned"))
        rule.onNodeWithText("Preview or download the signed talk PDF").assertExists()
        press("hsTrackIssue", "hsTrackIssue.viewSigned")
        assertEquals(1, opened)
        rule.onNodeWithTag("hsTrackIssue.page").performScrollToNode(hasTestTag("hsTrackIssue.signedList"))
        rule.onNodeWithText("Signed 1 Dec 2026, 14:05").assertExists()
    }

    @Test fun ramsHaveNoSignedTalkAndAnUploadedTalkOpensItsSignatures() {
        var shown by mutableIntStateOf(0)
        rule.setContent { TrackIssueContent(if (shown == 0) talk.copy(rams = true) else uploaded, onClose = {}, onViewSigned = if (shown == 0) null else ({})) }
        rule.onNodeWithTag("hsTrackIssue.page").performScrollToNode(hasTestTag("hsTrackIssue.sendFurther"))
        rule.onNodeWithTag("hsTrackIssue.viewSigned").assertDoesNotExist()
        rule.runOnIdle { shown = 1 }
        rule.onNodeWithTag("hsTrackIssue.page").performScrollToNode(hasTestTag("hsTrackIssue.viewSigned"))
        rule.onNodeWithText("Open the custom talk signature sheet").assertExists()
    }

    @Test fun anUploadedTalkShowsWhoSignedWithItsTwoButtons() {
        val pressed = mutableListOf<String>()
        rule.setContent { CustomSignedTalkContent(uploaded, onClose = {}, onPreview = { pressed += "preview" }, onShare = { pressed += "share" }) }
        for (text in listOf("Signed toolbox talk", "Custom talk", "Hot works", "W/C 21 Dec 2026", "Sam Site", "1 Dec 2026, 14:05")) rule.onNodeWithText(text).assertExists()
        press("hsCustomSigned", "hsCustomSigned.preview")
        press("hsCustomSigned", "hsCustomSigned.share")
        assertEquals(listOf("preview", "share"), pressed)
    }

    @Test fun anUploadedTalkSentToNobodySaysSo() {
        rule.setContent { CustomSignedTalkContent(uploaded.copy(signers = emptyList()), onClose = {}, onPreview = {}, onShare = {}) }
        rule.onNodeWithText("No signatures yet").assertExists()
        rule.onNodeWithText("Signatures will appear here once operatives sign this custom talk.").assertExists()
    }

    @Test fun aLibraryTalkIsDownloadedAndAnUploadedOneIsItsOwnFile() {
        val page = ToolboxTalkPage(ToolboxPickerTalk("TBT-GEN-001", "TBT-GEN-001", "Ladders", ""), "General", "Why", listOf("One"), uploaded = false, fileUrl = null, pdf = pdf)
        var shown by mutableIntStateOf(0)
        rule.setContent { Asking { LibraryTalkContent(PageState.Ready(if (shown == 0) page else page.copy(uploaded = true)), {}, {}, {}, {}) } }
        press("toolboxTalk", "toolboxTalk.download")
        assertEquals(listOf(ToolboxTalkDocument("Ladders", "TBT-GEN-001", "General", "Why", pdf) to null), asked)
        rule.runOnIdle { shown = 1 }
        rule.onNodeWithTag("toolboxTalk.download").assertDoesNotExist()
    }

    @Test fun theLibraryTabGivesTheBlankTemplate() {
        val page = HealthSafetyPage(SiteJob("p1", "projects", "P1", "High Street"), operativeMode = false, issues = emptyList(), rams = emptyList(), others = emptyList())
        val library = HsLibraryTab(PageState.Ready(ToolboxLibraryPage(ToolboxTalkPicker("0 talks", emptyList(), emptyList(), "Search talks", "No talks found"), incomplete = false)))
        rule.setContent { Asking { HealthSafetyContent(PageState.Ready(page), "projects", "library", onTab = {}, onBack = {}, onOpenFile = {}, library = library) } }
        press("healthSafety", "healthSafety.library.blank")
        assertEquals("TBT-BLANK" to "Draft", asked.single().first.let { it.reference to (it.pdf.talk["status"] as JsonPrimitive).content })
    }

    @Test fun theTalkReadBeforeSigningIsSharedAsAPdf() {
        rule.setContent { Asking { ToolboxTalkPageContent(talk, onClose = {}) } }
        press("hsTalkPage", "hsTalkPage.share")
        assertEquals("the talk alone, as the iPhone", ToolboxTalkDocument("Ladders", "TBT-GEN-001", "General", "Use ladders safely.", pdf) to null, asked.single())
    }

    @Test fun aPdfThatCouldNotBeMadeSaysSo() {
        val pdfs = ToolboxTalkPdfs(CoroutineScope(Dispatchers.Unconfined), { it }) { _, _ -> throw IOException("full") }
        rule.setContent { ToolboxTalkPdfOutcome(pdfs) }
        rule.runOnIdle { pdfs.make(ToolboxTalkDocument.of(talk)!!) }
        rule.onNodeWithText("The PDF could not be made. Try again.").assertExists()
        rule.onNodeWithTag("healthSafety.pdfOutcome.ok").performClick()
        rule.runOnIdle { assertNull(pdfs.state.value) }
    }

    /** Known issue #1842: from the press until the PDF is there the viewer's own page says so; it can be closed, and the PDF comes on it. */
    @Test fun aPdfBeingMadeHasTheViewersLoadingPage() {
        val file = File(rule.activity.cacheDir, "viewer/talk.pdf")
        var gate = CompletableDeferred<Unit>()
        val pdfs = ToolboxTalkPdfs(CoroutineScope(Dispatchers.Unconfined), { it }) { _, _ -> gate.await(); TalkPdfFile(file, 1) }
        rule.setContent { ToolboxTalkPdfOutcome(pdfs) }
        rule.runOnIdle { pdfs.make(ToolboxTalkDocument.of(talk)!!) }
        rule.onNodeWithTag("fileViewer.loading").assertIsDisplayed()
        rule.onNodeWithText("Loading document…").assertIsDisplayed()
        rule.onNodeWithTag("fileViewer.title").assertTextEquals("Ladders")
        rule.onNodeWithTag("fileViewer.done").performClick()
        rule.onNodeWithTag("fileViewer").assertDoesNotExist()
        rule.runOnIdle { assertNull(pdfs.state.value) }
        rule.runOnIdle { gate = CompletableDeferred(); pdfs.make(ToolboxTalkDocument.of(talk)!!, previewTitle = "Signatures") }
        rule.onNodeWithTag("fileViewer.loading").assertIsDisplayed()
        rule.runOnIdle { gate.complete(Unit) }
        rule.onNodeWithTag("fileViewer.loading").assertDoesNotExist()
        rule.onNodeWithTag("fileViewer.title").assertTextEquals("Signatures")
    }

    /** Made while the app lock covers the app, the viewer waits; open, it stays under the lock (sharing from it covers the app too). */
    @Test fun theViewerWaitsForTheUnlockAndThenStaysOpenUnderTheLock() {
        var covering by mutableStateOf(true)
        val file = File(rule.activity.cacheDir, "viewer/talk.pdf")
        val pdfs = ToolboxTalkPdfs(CoroutineScope(Dispatchers.Unconfined), { it }) { _, _ -> TalkPdfFile(file, 1) }
        rule.setContent { CompositionLocalProvider(LocalAppLockCovering provides covering) { ToolboxTalkPdfOutcome(pdfs) } }
        rule.runOnIdle { pdfs.make(ToolboxTalkDocument.of(talk)!!, previewTitle = "Ladders") }
        rule.onNodeWithTag("fileViewer").assertDoesNotExist()
        rule.runOnIdle { covering = false }
        rule.onNodeWithTag("fileViewer").assertIsDisplayed()
        rule.runOnIdle { covering = true }
        // Still open, under the lock's page colour.
        rule.onNodeWithTag("appLock.mainWindowCover").assertIsDisplayed()
        rule.onNodeWithTag("fileViewer").assertDoesNotExist()
        rule.runOnIdle { covering = false }
        rule.onNodeWithTag("fileViewer").assertIsDisplayed()
        rule.runOnIdle { covering = true }
        rule.runOnIdle { pdfs.done() }
        rule.onNodeWithTag("appLock.mainWindowCover").assertDoesNotExist()
        rule.runOnIdle { pdfs.make(ToolboxTalkDocument.of(talk)!!, previewTitle = "Ladders") }
        rule.onNodeWithTag("appLock.mainWindowCover").assertDoesNotExist()
        rule.onNodeWithTag("fileViewer").assertDoesNotExist()
    }

    @Test fun theSignaturesPageStaysUsableUnderEachCondition() = rule.showUnderEachCondition(content = { CustomSignedTalkContent(uploaded, {}, {}, {}) }) { _ ->
        for (tag in listOf("hsCustomSigned.header", "hsCustomSigned.person.0", "hsCustomSigned.preview", "hsCustomSigned.share")) {
            rule.onNodeWithTag("hsCustomSigned.page").performScrollToNode(hasTestTag(tag))
            rule.assertTextsNotCut(tag)
        }
        rule.onNodeWithTag("hsCustomSigned.share").assertUsable()
    }

    /** A signer's name beside Signed or Awaiting: the badge goes under it where one of its words would be split. */
    @Test fun aSignersLongNameIsWholeUnderEachCondition() {
        val long = uploaded.copy(signers = uploaded.signers.map { it.copy(name = "Christopher Harrington") })
        rule.showUnderEachCondition(content = { CustomSignedTalkContent(long, {}, {}, {}) }) { _ ->
            for (tag in listOf("hsCustomSigned.person.0", "hsCustomSigned.person.1")) {
                rule.onNodeWithTag("hsCustomSigned.page").performScrollToNode(hasTestTag(tag))
                rule.assertTextsNotCut(tag)
            }
        }
    }
}
