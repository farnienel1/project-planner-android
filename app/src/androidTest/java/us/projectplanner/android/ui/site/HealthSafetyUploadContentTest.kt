package us.projectplanner.android.ui.site

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.HealthSafetyPage
import us.projectplanner.android.data.HsIssueView
import us.projectplanner.android.data.HsScheduledTalk
import us.projectplanner.android.data.HsSignatureView
import us.projectplanner.android.data.HsSignerView
import us.projectplanner.android.data.HsUploadOutcome
import us.projectplanner.android.data.SiteJob
import us.projectplanner.android.data.UploadSource
import us.projectplanner.android.rulebook.HealthSafetySignatureImageSpec
import us.projectplanner.android.rulebook.StaffTradeType
import us.projectplanner.android.rulebook.ToolboxTakeBackCopy
import us.projectplanner.android.rulebook.ToolboxTalkPicker
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.keepKeyboardDown
import us.projectplanner.android.ui.offline.WithSignal
import us.projectplanner.android.ui.offline.assertStandsOver
import us.projectplanner.android.ui.offline.assertTypingOutlastsTheSignal
import us.projectplanner.android.ui.setContentWithoutKeyboard
import us.projectplanner.android.ui.showUnderEachCondition
import java.io.File

/**
 * Uploading a RAMS, an H&S document and a company's own talk, taking one person off a scheduled talk, and reading a
 * library talk as a page (parity A54; iOS `HSRamsUploadSheet`, `HSOtherDocumentUploadSheet`, `HSUploadTalkSheet`,
 * `HSScheduledTalkDetailView`, `HSSignTalkView`): what the person taps. What is saved: `HealthSafetyUploadControllerTest`
 * and core/data `HealthSafetyUploadsTest`.
 */
@RunWith(AndroidJUnit4::class)
class HealthSafetyUploadContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Before fun noKeyboard() = rule.keepKeyboardDown()

    private val empty = HealthSafetyPage(SiteJob("p1", "projects", "P1", "High Street"), operativeMode = false, issues = emptyList(), rams = emptyList(), others = emptyList())

    private val answers = HsUploadPage(
        "PDF or photo, up to 10 MB", listOf(StaffTradeType("General", "General"), StaffTradeType("Roofing", "Roofing")), "2026-12-24", "24 Dec 2026",
        categories = listOf(StaffTradeType("trade", "Trade"), StaffTradeType("site_wide", "Site Wide")), issuableLabel = "Issuable to client",
    )

    private var form by mutableStateOf(HsUploadForm(HsUploadKind.Rams, "N1"))
    private val pressed = mutableListOf<String>()
    private val actions = object : HsUploadActions {
        override fun edit(change: (HsUploadForm) -> HsUploadForm) { form = change(form) }
        override fun pick() { pressed += "pick" }
        override fun stopWaiting() { pressed += "stop" }
        override fun save() { pressed += "save" }
        override fun close() { pressed += "close" }
    }

    @Composable private fun Page(saving: Boolean = false) = HsUploadContent(form, PageState.Ready(answers), saving, actions)

    private fun reach(tag: String) = rule.onNodeWithTag("hsUpload.page").performScrollToNode(hasTestTag(tag)).let { rule.onNodeWithTag(tag) }

    private val pdf = UploadSource(File("roof.pdf"), "Roof RAMS.pdf", "application/pdf", photo = false)

    @Test fun theHubOffersTheThreeUploadsInTheIPhonesOrder() {
        val opened = mutableListOf<HsUploadKind>()
        rule.setContent { HealthSafetyContent(PageState.Ready(empty), "projects", "hub", onTab = {}, onBack = {}, onOpenFile = {}, onUpload = { opened += it }) }
        for (kind in listOf("Talk", "Rams", "Other")) {
            rule.onNodeWithTag("healthSafety.page").performScrollToNode(hasTestTag("healthSafety.hub.upload$kind"))
            rule.onNodeWithTag("healthSafety.hub.upload$kind").performClick()
        }
        assertEquals(listOf(HsUploadKind.Talk, HsUploadKind.Rams, HsUploadKind.Other), opened)
    }

    @Test fun ramsAndOtherOfferTheirUploadAboveTheListAndInAnEmptyOne() {
        val opened = mutableListOf<HsUploadKind>()
        var tab by mutableStateOf("rams")
        rule.setContent { HealthSafetyContent(PageState.Ready(empty), "projects", tab, onTab = {}, onBack = {}, onOpenFile = {}, onUpload = { opened += it }) }
        for ((name, words) in listOf("rams" to "Upload RAMS", "other" to "Add document")) {
            rule.runOnIdle { tab = name }
            rule.onNodeWithTag("healthSafety.$name.upload").performClick()
            rule.onNodeWithTag("healthSafety.page").performScrollToNode(hasTestTag("healthSafety.$name.empty"))
            rule.onNodeWithTag("healthSafety.$name.empty.action", useUnmergedTree = true).assertTextEquals(words).performClick()
        }
        assertEquals(listOf(HsUploadKind.Rams, HsUploadKind.Rams, HsUploadKind.Other, HsUploadKind.Other), opened)
    }

    @Test fun theLibraryOffersUploadYourOwn() {
        var opened = 0
        val library = HsLibraryTab(PageState.Ready(ToolboxLibraryPage(ToolboxTalkPicker("0 talks", emptyList(), emptyList(), "Search talks", "No talks found"), incomplete = false)))
        rule.setContent {
            HealthSafetyContent(PageState.Ready(empty), "projects", "library", onTab = {}, onBack = {}, onOpenFile = {}, onUpload = { if (it == HsUploadKind.Talk) opened++ }, library = library)
        }
        // iOS `managerLibrary`: beside "Download blank template", the same height.
        val (blank, own) = listOf("blank", "upload").map { rule.onNodeWithTag("healthSafety.library.$it").getUnclippedBoundsInRoot() }
        assertEquals("on one line", blank.top.value, own.top.value, 0.6f)
        assertEquals("of one height", blank.bottom.value, own.bottom.value, 0.6f)
        assertTrue("the template first", blank.right < own.left)
        rule.onNodeWithTag("healthSafety.library.upload").performClick()
        assertEquals(1, opened)
    }

    @Test fun anOperativeUploadsNothing() {
        var tab by mutableStateOf("rams")
        rule.setContent { HealthSafetyContent(PageState.Ready(empty.copy(operativeMode = true)), "projects", tab, onTab = {}, onBack = {}, onOpenFile = {}) }
        for (name in listOf("rams", "other")) {
            rule.runOnIdle { tab = name }
            rule.onNodeWithTag("healthSafety.$name.empty").assertExists()
            rule.onNodeWithTag("healthSafety.$name.upload").assertDoesNotExist()
            rule.onNodeWithTag("healthSafety.$name.empty.action", useUnmergedTree = true).assertDoesNotExist()
        }
    }

    /** Uploading is online only (`offlineAvailability`): said at the top before a file is picked and again over Publish, which is off. */
    @Test fun withoutASignalItSaysSoAtTheTopAndSendsNothing() {
        form = form.copy(file = pdf, title = "Roof RAMS")
        var online by mutableStateOf(false)
        rule.setContent { WithSignal(online) { Page() } }
        rule.onNodeWithTag("hsUpload.offlineTop").assertUsable()
        reach("hsUpload.save").assertIsNotEnabled()
        rule.onNodeWithTag("hsUpload.offline").assertUsable()
        rule.assertStandsOver("hsUpload.offline", "hsUpload.save")
        rule.runOnIdle { online = true }
        reach("hsUpload.save").assertIsEnabled()
        rule.onNodeWithTag("hsUpload.offline").assertDoesNotExist()
        reach("hsUpload.name")
        rule.onNodeWithTag("hsUpload.offlineTop").assertDoesNotExist()
    }

    /** Failed before: the words at the top were a row that came and went, and the title below it was then a new field. */
    @Test fun theSignalGoingAndComingNeverTakesTheKeyboardFromTheTitle() {
        var online by mutableStateOf(true)
        rule.setContent { WithSignal(online) { Page() } }
        reach("hsUpload.name")
        rule.assertTypingOutlastsTheSignal("hsUpload.name") { online = it }
    }

    @Test fun aRamsIsPublishedWithItsTitleTradeAndFile() {
        rule.setContentWithoutKeyboard { Page() }
        rule.onNodeWithText("PDF or photo, up to 10 MB").assertExists()
        reach("hsUpload.pick").performClick()
        rule.runOnIdle { form = form.copy(file = pdf) }
        rule.onNodeWithText("Roof RAMS.pdf").assertExists()
        rule.onNodeWithText("Ready to publish").assertExists()
        reach("hsUpload.save").assertIsNotEnabled()
        reach("hsUpload.name").performTextInput("Roof RAMS")
        rule.onNodeWithContentDescription("Trade / area, Select trade (optional), change").assertExists()
        reach("hsUpload.trade").performClick()
        rule.onNodeWithTag("hsUpload.trade.none").assertIsDisplayed()
        rule.onNodeWithTag("hsUpload.trade.Roofing").performClick()
        rule.onNodeWithContentDescription("Trade / area, Roofing, change").assertExists()
        rule.onNodeWithContentDescription("Review date, 24 Dec 2026, change").assertExists()
        reach("hsUpload.save").assertIsEnabled().performClick()
        assertEquals(listOf("pick", "save"), pressed)
        assertEquals("Roof RAMS" to "Roofing", form.title to form.trade)
    }

    @Test fun anotherDocumentHasATypedTradeACategoryAndASwitch() {
        form = HsUploadForm(HsUploadKind.Other, "N1")
        rule.setContentWithoutKeyboard { Page() }
        reach("hsUpload.name").performTextInput("COSHH")
        reach("hsUpload.trade").performTextInput("Electrical")
        reach("hsUpload.category").performClick()
        rule.onNodeWithTag("hsUpload.category.site_wide").performClick()
        rule.onNodeWithContentDescription("Category, Site Wide, change").assertExists()
        reach("hsUpload.issuable").performClick().assertIsOff()
        reach("hsUpload.save").assertIsEnabled()
        assertEquals(HsUploadForm(HsUploadKind.Other, "N1", "COSHH", "Electrical", "site_wide", issuableToClient = false), form)
    }

    @Test fun aTalkNeedsAllFourAndSaysSo() {
        form = HsUploadForm(HsUploadKind.Talk, "N1")
        rule.setContentWithoutKeyboard { Page() }
        rule.onNodeWithText("PDF required — this is the file people will sign against").assertExists()
        reach("hsUpload.name").performTextInput("Site rules")
        reach("hsUpload.hint").assertTextEquals("Add the PDF, talk title, trade and a short description to enable Save.")
        reach("hsUpload.purpose").performTextInput("What to know")
        reach("hsUpload.save").assertIsNotEnabled()
        rule.runOnIdle { form = form.copy(file = pdf) }
        rule.onNodeWithContentDescription("Trade, General, change").assertExists()
        reach("hsUpload.save").assertIsEnabled().assertTextEquals("Save to library")
    }

    /** A file out of the cloud may take minutes, or never come: the page goes on without it, as every other form does. */
    @Test fun aFileThatDoesNotComeCanBeLeftOut() {
        form = form.copy(title = "Roof RAMS", reading = true)
        rule.setContent { Page() }
        rule.onNodeWithText("Reading the file…").assertExists()
        reach("hsUpload.save").assertIsNotEnabled()
        reach("hsUpload.reading.stop").assertTextEquals("Stop waiting").performClick()
        assertEquals(listOf("stop"), pressed)
        rule.runOnIdle { form = form.copy(reading = false) }
        rule.onNodeWithTag("hsUpload.reading.stop").assertDoesNotExist()
        reach("hsUpload.save").assertIsEnabled()
    }

    @Test fun aRefusedFileSaysWhyAndASaveOnItsWayCannotBePressedAgain() {
        var saving by mutableStateOf(false)
        form = form.copy(title = "Roof RAMS", problem = HsPickProblem.Refused("This file is too large."))
        rule.setContent { Page(saving) }
        reach("hsUpload.problem").assertTextEquals("This file is too large.")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        rule.runOnIdle { saving = true }
        reach("hsUpload.save").assertIsNotEnabled().assertTextEquals("Saving…")
        reach("hsUpload.pick").assertIsNotEnabled()
    }

    @Test fun withoutTheRulesThePageSaysSo() {
        rule.setContent { HsUploadContent(form, PageState.RulesUnavailable, false, actions) }
        rule.onNodeWithTag("hsUpload.rulesUnavailable").assertIsDisplayed()
        rule.onNodeWithTag("hsUpload.save").assertDoesNotExist()
    }

    @Test fun aSaveThatFailedIsWordedAsOnTheIPhone() {
        var shown by mutableStateOf<HsUploadOutcome>(HsUploadOutcome.UploadFailed)
        rule.setContent { HsUploadOutcomeAlert(HsUploadKind.Rams, shown) { pressed += "ok" } }
        fun says(outcome: HsUploadOutcome, words: String) {
            rule.runOnIdle { shown = outcome }
            rule.onNodeWithTag("hsUpload.outcome").assertTextEquals(words)
        }
        says(HsUploadOutcome.UploadFailed, "Couldn’t upload the RAMS file. Check your connection and try again.")
        says(HsUploadOutcome.LinkFailed, "The file uploaded but its link could not be created. Check your connection and try again.")
        says(HsUploadOutcome.Failed("Check your connection and try again."), "Your change was not saved. Check your connection and try again.")
        says(HsUploadOutcome.RulesUnavailable, "Couldn't load the rules — try again")
        rule.onNodeWithTag("hsUpload.outcome.ok").performClick()
        assertEquals(listOf("ok"), pressed)
    }

    @Test fun aSaveThatCancelCouldNotStopSaysItWasAdded() {
        rule.setContent { HsUploadOutcomeAlert(HsUploadKind.Rams, HsUploadOutcome.Saved, onClose = {}, closed = true) }
        rule.onNodeWithTag("hsUpload.outcome").assertTextEquals("This was already being saved when you cancelled, so it has been added.")
    }

    private val talk = HsIssueView(
        "I1", "Ladders", "TBT-GEN-001", "General", rams = false, weekDayKey = "2026-12-21", sentAtMs = null, weekText = "21 Dec 2026", sentText = null,
        status = "scheduled", recipients = 2, purpose = "Use ladders safely on every site.", keyPoints = listOf("Three points of contact", "One rung in four"),
        mine = HsSignatureView("S1", "u1", signed = false, signedAtMs = null, signedText = null, imageBase64 = null, pendingSync = false),
        signatureCount = 2,
        signers = listOf(HsSignerView("u1", "Sam Site", "Electrician", false, null), HsSignerView("u2", "Jo Bloggs", "Plumber", false, null)),
        recipientUserIds = listOf("u1", "u2"),
    )

    private val waiting get() = HsScheduledTalk(talk, "Ladders", "Scheduled for 21 Dec 2026, 08:00", "2 recipients")

    private val takeBack = ToolboxTakeBackCopy(
        remove = "Remove", cancelTalk = "Cancel it", cancelQuestion = "Cancel this toolbox talk?", cancelText = "It does not go out.",
        personQuestion = "Remove from this talk?", personText = "will not be asked to sign it.", keep = "Keep",
    )

    @Test fun aScheduledTalkLosesOnePersonAtATime() {
        val off = mutableListOf<String>()
        var taking by mutableStateOf(emptySet<String>())
        rule.setContent { ScheduledTalkContent(waiting, onClose = {}, onTakeOff = { off += it.userId; taking = taking + it.userId }, takingOff = taking, words = takeBack) }
        rule.onNodeWithTag("hsScheduledTalk.page").performScrollToNode(hasTestTag("hsScheduledTalk.recipients"))
        // Asked first, in the rulebook's words (1.198.0): Keep changes nothing.
        rule.onNodeWithContentDescription("Take Jo Bloggs off this talk").performClick()
        rule.onNodeWithText("Remove from this talk?").assertIsDisplayed()
        rule.onNodeWithText("Jo Bloggs will not be asked to sign it.").assertIsDisplayed()
        rule.onNodeWithText("Keep").performClick()
        assertEquals(emptyList<String>(), off)
        rule.onNodeWithContentDescription("Take Jo Bloggs off this talk").performClick()
        rule.onNodeWithText("Remove").performClick()
        rule.onNodeWithTag("hsTakeBack.title").assertDoesNotExist()
        rule.onNodeWithContentDescription("Take Jo Bloggs off this talk").assertIsNotEnabled()
        rule.onNodeWithContentDescription("Take Sam Site off this talk").assertIsEnabled()
        assertEquals(listOf("u2"), off)
    }

    /** Known issue #931 (2): a scheduled talk has iOS's own page (`HSScheduledTalkDetailView`), with Cancel Toolbox Talk on it. */
    @Test fun aScheduledTalkHasItsOwnPage() {
        val pressed = mutableListOf<String>()
        rule.setContent { ScheduledTalkContent(waiting, onClose = { pressed += "close" }, onCancelTalk = { pressed += "cancel" }, onAddRecipients = { pressed += "add" }, words = takeBack) }
        rule.onNodeWithText("Scheduled Talk").assertIsDisplayed()
        rule.onNodeWithText("Use ladders safely on every site.").assertIsDisplayed()
        rule.onNodeWithTag("hsScheduledTalk.when").assertTextEquals("Scheduled for 21 Dec 2026, 08:00")
        for (tag in listOf("hsScheduledTalk.add", "hsScheduledTalk.cancel")) {
            rule.onNodeWithTag("hsScheduledTalk.page").performScrollToNode(hasTestTag(tag))
            rule.onNodeWithTag(tag).performClick()
        }
        rule.onNodeWithText("Cancel this toolbox talk?").assertIsDisplayed()
        rule.onNodeWithTag("hsTakeBack.keep").performClick()
        assertEquals("kept", listOf("add"), pressed)
        rule.onNodeWithText("Cancel Toolbox Talk").assertIsDisplayed().performClick()
        rule.onNodeWithTag("hsTakeBack.confirm").assertTextEquals("Cancel it").performClick()
        rule.onNodeWithTag("hsTakeBack.title").assertDoesNotExist()
        assertEquals(listOf("add", "cancel"), pressed)
    }

    @Test fun aTalkThatHasGoneOutHasNoCross() {
        rule.setContent { TrackIssueContent(talk.copy(status = "awaiting"), onClose = {}) }
        rule.onNodeWithTag("hsTrackIssue.page").performScrollToNode(hasTestTag("hsTrackIssue.awaitingList"))
        rule.onNodeWithTag("hsTrackIssue.awaitingList.0.takeOff").assertDoesNotExist()
        rule.onNodeWithTag("hsTrackIssue.awaitingList.0.pending", useUnmergedTree = true).assertExists()
    }

    @Test fun aLibraryTalkIsReadAsAPageBeforeSigningIt() {
        rule.setContent { SignTalkDialog(talk, HealthSafetySignatureImageSpec(280, 90, 4, 6000), onOpenFile = {}, onReportFile = {}, onSubmit = {}, onClose = {}) }
        rule.onNodeWithTag("hsSignTalk.page").performScrollToNode(hasTestTag("hsSignTalk.previewTalk"))
        rule.onNodeWithTag("hsSignTalk.previewTalk").performClick()
        rule.onNodeWithTag("hsTalkPage.header").assertIsDisplayed()
        rule.onNodeWithText("TBT-GEN-001").assertExists()
        rule.onNodeWithTag("hsTalkPage.page").performScrollToNode(hasTestTag("hsTalkPage.keyPoints"))
        rule.onNodeWithTag("hsTalkPage.keyPoints").assertIsDisplayed()
    }

    @Test fun aTalkWithItsOwnFileOrNoTextHasNoPage() {
        assertEquals(true, hasTalkPage(talk))
        assertEquals(false, hasTalkPage(talk.copy(fileUrl = "https://files.test/talk.pdf")))
        assertEquals(false, hasTalkPage(talk.copy(customTalk = true)))
        assertEquals(false, hasTalkPage(talk.copy(rams = true)))
        assertEquals(false, hasTalkPage(talk.copy(purpose = "", keyPoints = emptyList())))
    }

    @Test fun theUploadPageStaysUsableUnderEachCondition() = eachKind(HsUploadKind.Rams, "hsUpload.reviewDate")
    @Test fun theDocumentPageStaysUsableUnderEachCondition() = eachKind(HsUploadKind.Other, "hsUpload.issuable")
    @Test fun theTalkUploadPageStaysUsableUnderEachCondition() = eachKind(HsUploadKind.Talk, "hsUpload.trade")

    private fun eachKind(kind: HsUploadKind, field: String) {
        form = HsUploadForm(kind, "N1", file = pdf)
        rule.showUnderEachCondition(content = { Page() }) { _ ->
            for (tag in listOf("hsUpload.pick", field, "hsUpload.hint", "hsUpload.save")) {
                reach(tag).assertUsable()
                rule.assertTextsNotCut(tag)
            }
        }
    }

    @Test fun theTalkPageAndTheCrossesStayUsableUnderEachCondition() {
        var tracking by mutableStateOf(false)
        rule.showUnderEachCondition(content = {
            if (tracking) ScheduledTalkContent(waiting, onClose = {}) else ToolboxTalkPageContent(talk, onClose = {})
        }) { _ ->
            rule.runOnIdle { tracking = false }
            for (tag in listOf("hsTalkPage.header", "hsTalkPage.purpose", "hsTalkPage.keyPoints")) {
                rule.onNodeWithTag("hsTalkPage.page").performScrollToNode(hasTestTag(tag))
                rule.onNodeWithTag(tag).assertUsable()
                rule.assertTextsNotCut(tag)
            }
            rule.runOnIdle { tracking = true }
            for (tag in listOf("hsScheduledTalk.summary", "hsScheduledTalk.recipients", "hsScheduledTalk.add", "hsScheduledTalk.cancel")) {
                rule.onNodeWithTag("hsScheduledTalk.page").performScrollToNode(hasTestTag(tag))
                rule.assertTextsNotCut(tag)
            }
            rule.onNodeWithTag("hsScheduledTalk.cancel").assertUsable()
            rule.onNodeWithTag("hsScheduledTalk.page").performScrollToNode(hasTestTag("hsScheduledTalk.recipients"))
            rule.onNodeWithTag("hsScheduledTalk.recipients.1.takeOff").assertUsable()
        }
    }
}
