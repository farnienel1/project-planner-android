package us.projectplanner.android.ui.site

import android.os.Parcel
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.SaverScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import us.projectplanner.android.data.HsSignatureView
import us.projectplanner.android.data.HsSignerView
import us.projectplanner.android.data.HsTalkPdf
import us.projectplanner.android.data.IssueRemoveOutcome
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SignaturePictureRead
import us.projectplanner.android.data.ToolboxSignOutcome
import us.projectplanner.android.rulebook.HealthSafetyHubStats
import us.projectplanner.android.rulebook.HealthSafetySignatureImageSpec
import us.projectplanner.android.rulebook.ToolboxPickerGroup
import us.projectplanner.android.rulebook.ToolboxPickerTalk
import us.projectplanner.android.rulebook.ToolboxSignerCopy
import us.projectplanner.android.rulebook.ToolboxTakeBackCopy
import us.projectplanner.android.rulebook.ToolboxTalkPicker
import us.projectplanner.android.rulebook.ToolboxTalkRowFacts
import us.projectplanner.android.ui.OnPhone
import us.projectplanner.android.ui.SmallPhoneSize
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.feedback.AndroidHaptics
import us.projectplanner.android.ui.setContentWithoutKeyboard
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.textOf
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.HealthSafetyPage
import us.projectplanner.android.data.HsIssueView
import us.projectplanner.android.data.HsOtherView
import us.projectplanner.android.data.HsRamsView
import us.projectplanner.android.data.HsScheduledTalk
import us.projectplanner.android.data.HsScheduledTalks
import us.projectplanner.android.data.HsTalkWeek
import us.projectplanner.android.data.HsYourTalks
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.data.SiteJob
import us.projectplanner.android.data.ToolboxRemindOutcome
import us.projectplanner.android.ui.components.PageState
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import org.junit.Before
import us.projectplanner.android.ui.assertFamilyTile
import us.projectplanner.android.ui.keepKeyboardDown
import us.projectplanner.android.ui.offline.WithSignal
import us.projectplanner.android.ui.theme.PPFamily

@RunWith(AndroidJUnit4::class)
class HealthSafetyContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Before fun noKeyboard() = rule.keepKeyboardDown()

    private val page = HealthSafetyPage(
        job = SiteJob("p1", "projects", "P1", "High Street"),
        operativeMode = false,
        issues = listOf(HsIssueView("I1", "Ladders", "T1", null, false, "2026-12-07", null, "7 Dec 2026", null, "complete", 2)),
        rams = listOf(HsRamsView("R1", "Roof RAMS", "Roofing", "2", "Active", 1796115600000, "1 Dec 2026", null, "https://files.test/rams.pdf", active = true)),
        others = listOf(HsOtherView("O1", "COSHH", null, "site_wide", null, null, null, null, categoryText = "Site Wide")),
        signerCopy = ToolboxSignerCopy("Open to sign", "View signed", "Assigned to me", "Sign now"),
    )

    /** iOS `PPIconTile(symbol: "shield.lefthalf.filled", family: .sites, size: 40)` (ProjectHealthSafetyView.swift:934). */
    @Test fun theShieldIsAtTheTop() {
        rule.setContent { HealthSafetyContent(PageState.Ready(page), "projects", "tracking", onTab = {}, onBack = {}, onOpenFile = {}) }
        rule.assertFamilyTile("healthSafety.headingIcon", PPFamily.Sites, 40.dp)
    }

    @Test fun trackingShowsTheRulebooksStatus() {
        rule.setContent { HealthSafetyContent(PageState.Ready(page), "projects", "tracking", onTab = {}, onBack = {}, onOpenFile = {}) }
        rule.onNodeWithText("High Street").assertIsDisplayed()
        rule.onNodeWithText("P1 · PROJECT").assertIsDisplayed()
        rule.onNodeWithTag("healthSafety.issue.I1").assertIsDisplayed()
        rule.onNodeWithText("W/C 7 Dec 2026").assertIsDisplayed()
        rule.onNodeWithText("Signed").assertIsDisplayed()
    }

    @Test fun ramsOpenTheirSafeFile() {
        val opened = mutableListOf<String>()
        rule.setContent { HealthSafetyContent(PageState.Ready(page), "projects", "rams", onTab = {}, onBack = {}, onOpenFile = { opened += "${it.ref}|${it.title}|${it.noun}" }) }
        rule.onNodeWithText("Roofing · v2").assertIsDisplayed()
        rule.onNodeWithText("Uploaded 1 Dec 2026").assertIsDisplayed()
        rule.onNodeWithTag("healthSafety.rams.R1.view", useUnmergedTree = true).performClick()
        // iOS `HSDocumentPreviewItem(title: doc.title, remoteURL:, noun: "RAMS")` (parity A24).
        assertEquals(listOf("https://files.test/rams.pdf|Roof RAMS|RAMS"), opened)
    }

    @Test fun otherDocumentsWithNoFile() {
        rule.setContent { HealthSafetyContent(PageState.Ready(page), "projects", "other", onTab = {}, onBack = {}, onOpenFile = {}) }
        rule.onNodeWithText("General · Site Wide").assertIsDisplayed()
        rule.onNodeWithTag("healthSafety.other.O1.noFile", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test fun operativesHaveNoTrackingTab() {
        val picked = mutableListOf<String>()
        rule.setContent { HealthSafetyContent(PageState.Ready(page.copy(operativeMode = true, yourTalks = yourTalks(emptyList(), emptyList()))), "smallWorks", "tracking", onTab = { picked += it }, onBack = {}, onOpenFile = {}) }
        rule.onNodeWithTag("healthSafety.tab.tracking").assertDoesNotExist()
        // iOS `HSOperativeTab`: Toolbox first, and this person is not a signer of anything here.
        rule.onNodeWithTag("healthSafety.toolbox.empty").assertIsDisplayed()
        rule.onNodeWithText("No talks this week").assertIsDisplayed()
        rule.onNodeWithText("P1 · SMALL WORK").assertIsDisplayed()
        rule.onNodeWithTag("healthSafety.tab.other").performClick()
        assertEquals(listOf("other"), picked)
    }

    /** `healthSafetySignatureImageSpec`'s answer. */
    private val drawnAs = HealthSafetySignatureImageSpec(maxWidth = 280, maxHeight = 90, levels = 4, maxBase64Length = 6000)
    private val onPad = IntSize(1000, 500)
    private val takeBack = ToolboxTakeBackCopy(
        remove = "Remove it", cancelTalk = "Cancel Toolbox Talk", removeQuestion = "Remove this toolbox talk?", removeText = "This cannot be undone.", keep = "Keep",
    )

    private val mineAwaiting = HsSignatureView("S1", "u1", signed = false, signedAtMs = null, signedText = null, imageBase64 = null, pendingSync = false)
    private val mineSigned = HsSignatureView("S2", "u1", signed = true, signedAtMs = 1796115600000, signedText = "1 Dec 2026", imageBase64 = null, pendingSync = true)

    /** An operative who is a signer of two issues: one still to sign, one signed (still waiting for the server). */
    private val operativePage = page.copy(
        operativeMode = true,
        issues = listOf(
            page.issues.first().copy(id = "I1", title = "Ladders", status = "awaiting", purpose = "Use ladders safely", keyPoints = listOf("Three points of contact"), mine = mineAwaiting),
            page.issues.first().copy(id = "I2", title = "Roof RAMS", rams = true, reference = "R1", trade = "Roofing", weekDayKey = null, weekText = null, sentText = "1 Dec 2026", fileUrl = "https://files.test/rams.pdf", fileParentId = "R1", mine = mineSigned),
            page.issues.first().copy(id = "I3", title = "Not mine"),
        ),
        pendingMine = 1,
        signerName = "Sam Site",
        signedOfflineLabel = "Signed — will sync when online",
        yourTalks = yourTalks(first = listOf("I1", "I2")),
    )

    private fun yourTalks(first: List<String>, weeks: List<HsTalkWeek> = listOf(HsTalkWeek("2026-12-07", "7 Dec 2026", first))) = HsYourTalks(
        "Your talks", "No talks this week", "When a toolbox talk is issued to you, it will show here to preview, download and sign.",
        weeks, weeks.firstOrNull()?.dayKey, first,
    )

    /** iOS `operativeToolboxList`: a chip a week, the newest first, and an unsigned talk whose week is over is Overdue. */
    @Test fun aWeekChipShowsThatWeeksTalks() {
        val signing = mutableListOf<String>()
        val late = operativePage.issues[0].copy(id = "I4", title = "Hot works", mine = mineAwaiting.copy(id = "S4", overdueText = "Overdue"))
        val weeks = listOf(HsTalkWeek("2026-12-07", "7 Dec 2026", listOf("I1")), HsTalkWeek("2026-11-30", "30 Nov 2026", listOf("I4")))
        rule.setContent {
            HealthSafetyContent(
                PageState.Ready(operativePage.copy(issues = operativePage.issues + late, pendingMine = 2, yourTalks = yourTalks(listOf("I1"), weeks))), "projects", null,
                onTab = {}, onBack = {}, onOpenFile = {}, onSign = { signing += it.id },
            )
        }
        rule.onNodeWithTag("healthSafety.week.2026-12-07").assertIsSelected()
        rule.onNodeWithTag("healthSafety.mine.I1").assertIsDisplayed()
        rule.onNodeWithTag("healthSafety.mine.I4").assertDoesNotExist()
        rule.onNodeWithText("30 Nov 2026").performClick()
        rule.onNodeWithTag("healthSafety.week.2026-11-30").assertIsSelected()
        rule.onNodeWithTag("healthSafety.mine.I1").assertDoesNotExist()
        rule.textOf("healthSafety.mine.I4.status").assertTextEquals("Overdue")
        rule.onNodeWithTag("healthSafety.page").performScrollToNode(hasTestTag("healthSafety.mine.I4"))
        rule.onNodeWithTag("healthSafety.mine.I4.openToSign", useUnmergedTree = true).performClick()
        assertEquals(listOf("I4"), signing)
    }

    @Test fun noTalksToSignSaysSo() {
        rule.setContent { HealthSafetyContent(PageState.Ready(operativePage.copy(issues = emptyList(), pendingMine = 0, yourTalks = yourTalks(emptyList(), emptyList()))), "projects", null, onTab = {}, onBack = {}, onOpenFile = {}) }
        rule.onNodeWithTag("healthSafety.weeks").assertDoesNotExist()
        rule.onNodeWithTag("healthSafety.toSign").assertDoesNotExist()
        rule.onNodeWithText("No talks this week").assertIsDisplayed()
    }

    @Test fun theWeekChipsStayUsableUnderEachCondition() {
        val late = operativePage.issues[0].copy(mine = mineAwaiting.copy(overdueText = "Overdue"))
        val weeks = listOf(HsTalkWeek("2026-12-07", "7 Dec 2026", listOf("I1")), HsTalkWeek("2026-11-30", "30 Nov 2026", emptyList()))
        rule.showUnderEachCondition(content = {
            HealthSafetyContent(PageState.Ready(operativePage.copy(issues = listOf(late), yourTalks = yourTalks(listOf("I1"), weeks))), "projects", null, onTab = {}, onBack = {}, onOpenFile = {})
        }) { _ ->
            rule.onNodeWithTag("healthSafety.page").performScrollToNode(hasTestTag("healthSafety.weeks"))
            rule.onNodeWithTag("healthSafety.week.2026-12-07").assertUsable()
            rule.textOf("healthSafety.week.2026-12-07").assertTextNotCut()
            rule.onNodeWithTag("healthSafety.page").performScrollToNode(hasTestTag("healthSafety.mine.I1"))
            rule.onNodeWithTag("healthSafety.mine.I1").assertUsable()
            rule.textOf("healthSafety.mine.I1.status").assertTextNotCut()
        }
    }

    @Test fun aTalkWhoseWeekIsOverIsOverdueOnTracking() {
        rule.setContent {
            HealthSafetyContent(PageState.Ready(page.copy(issues = listOf(tracked.copy(overdueText = "Overdue")))), "projects", "tracking", onTab = {}, onBack = {}, onOpenFile = {})
        }
        rule.textOf("healthSafety.issue.I1.status").assertTextEquals("Overdue")
        rule.onNodeWithText("Awaiting").assertDoesNotExist()
    }

    @Test fun operativesSeeTheirTalksToSignFirst() {
        val signing = mutableListOf<String>()
        val viewing = mutableListOf<String>()
        rule.setContent {
            HealthSafetyContent(
                PageState.Ready(operativePage), "projects", null, onTab = {}, onBack = {}, onOpenFile = {},
                onSign = { signing += it.id }, onViewSigned = { viewing += it.id },
            )
        }
        rule.onNodeWithText("Toolbox (1)").assertIsDisplayed()
        rule.onNodeWithText("1 toolbox talk to sign").assertIsDisplayed()
        rule.onNodeWithText("YOUR TALKS").assertIsDisplayed()
        rule.onNodeWithTag("healthSafety.mine.I3").assertDoesNotExist()
        rule.onNodeWithTag("healthSafety.mine.I1.status", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("Awaiting").assertIsDisplayed()
        rule.onNodeWithTag("healthSafety.mine.I1.openToSign", useUnmergedTree = true).performClick()
        rule.onNodeWithText("Sent 1 Dec 2026").assertIsDisplayed()
        rule.onNodeWithTag("healthSafety.mine.I2.viewSigned", useUnmergedTree = true).performClick()
        assertEquals(listOf("I1"), signing)
        assertEquals(listOf("I2"), viewing)
    }

    @Test fun theToolboxListStaysUsableUnderEachCondition() {
        rule.showUnderEachCondition(content = {
            HealthSafetyContent(PageState.Ready(operativePage), "projects", null, onTab = {}, onBack = {}, onOpenFile = {})
        }) { _ ->
            rule.onNodeWithTag("healthSafety.tab.toolbox").assertUsable()
            rule.textOf("healthSafety.tab.toolbox").assertTextNotCut()
            // The list only draws what is on screen: on the small, large-text phone these start below it.
            rule.onNodeWithTag("healthSafety.page").performScrollToNode(hasTestTag("healthSafety.toSign"))
            rule.onNodeWithTag("healthSafety.toSign").assertUsable()
            rule.onNodeWithTag("healthSafety.page").performScrollToNode(hasTestTag("healthSafety.mine.I1"))
            rule.onNodeWithTag("healthSafety.mine.I1").assertUsable()
            rule.onNodeWithTag("healthSafety.mine.I1.openToSign", useUnmergedTree = true).assertUsable()
        }
    }

    /** The sign page's node tagged [tag], scrolled to in its list (it may not be composed until then). */
    private fun reach(tag: String): SemanticsNodeInteraction {
        rule.onNodeWithTag("hsSignTalk.page").performScrollToNode(hasTestTag(tag))
        return rule.onNodeWithTag(tag)
    }

    /** Health & Safety's row tagged [tag], scrolled to. */
    private fun reachRow(tag: String): SemanticsNodeInteraction {
        rule.onNodeWithTag("healthSafety.page").performScrollToNode(hasTestTag(tag))
        return rule.onNodeWithTag(tag)
    }

    /** An admin (not in operative mode) who is a signer of four issues: three show until "See all". */
    private val managerPage = operativePage.copy(
        operativeMode = false,
        issues = listOf(
            operativePage.issues[0].copy(signatureCount = 3, signedCount = 1),
            operativePage.issues[1].copy(signatureCount = 2, signedCount = 2),
            operativePage.issues[0].copy(id = "I4", title = "Hot works", mine = mineAwaiting.copy(id = "S4")),
            operativePage.issues[0].copy(id = "I5", title = "Manual handling", mine = mineAwaiting.copy(id = "S5")),
            operativePage.issues[2],
        ),
        stats = HealthSafetyHubStats(talksIssued = 5, ramsDocuments = 1, signatureCount = 5, signedCount = 3, awaitingSignatures = 4),
    )

    @Test fun anAdminSignsTalksAssignedToThemFromTracking() {
        val signing = mutableListOf<String>()
        val viewing = mutableListOf<String>()
        rule.setContent {
            HealthSafetyContent(
                PageState.Ready(managerPage), "projects", "tracking", onTab = {}, onBack = {}, onOpenFile = {},
                onSign = { signing += it.id }, onViewSigned = { viewing += it.id },
            )
        }
        rule.onNodeWithText("Tracking (4)").assertIsDisplayed()
        rule.onNodeWithText("All sent RAMS & talks").assertIsDisplayed()
        rule.onNodeWithTag("healthSafety.tracking.hero.percent", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("60%").assertIsDisplayed()
        rule.onNodeWithText("3/5").assertIsDisplayed()
        // The operative "N toolbox talks to sign" card is not on the manager tabs (iOS `managerTracking`).
        rule.onNodeWithTag("healthSafety.toSign").assertDoesNotExist()
        rule.onNodeWithTag("healthSafety.page").performScrollToNode(hasTestTag("healthSafety.assigned.header"))
        rule.onNodeWithText("ASSIGNED TO ME").assertIsDisplayed()
        rule.onNodeWithTag("healthSafety.page").performScrollToNode(hasTestTag("healthSafety.assigned.I1"))
        rule.onNodeWithText("1 of 3 operatives signed").assertIsDisplayed()
        rule.onNodeWithTag("healthSafety.assigned.I1.openToSign", useUnmergedTree = true).assertIsDisplayed()
        rule.onNode(hasText("Sign now") and hasAnyAncestor(hasTestTag("healthSafety.assigned.I1")), useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("healthSafety.assigned.I1.openToSign", useUnmergedTree = true).performClick()
        rule.onNodeWithTag("healthSafety.page").performScrollToNode(hasTestTag("healthSafety.assigned.I2"))
        rule.onNodeWithTag("healthSafety.assigned.I2.viewSigned", useUnmergedTree = true).performClick()
        assertEquals(listOf("I1"), signing)
        assertEquals(listOf("I2"), viewing)
        // Three until "See all"; "Not mine" is never in the list.
        rule.onNodeWithTag("healthSafety.assigned.I5").assertDoesNotExist()
        rule.onNodeWithTag("healthSafety.assigned.I3").assertDoesNotExist()
        rule.onNodeWithTag("healthSafety.page").performScrollToNode(hasTestTag("healthSafety.assigned.header"))
        rule.onNodeWithTag("healthSafety.assigned.header.trailing", useUnmergedTree = true).performClick()
        rule.onNodeWithTag("healthSafety.page").performScrollToNode(hasTestTag("healthSafety.assigned.I5"))
        rule.onNodeWithTag("healthSafety.assigned.I5").assertIsDisplayed()
        // The list is lazy: with five cards open the header can be scrolled out of the composition, so go back to it.
        rule.onNodeWithTag("healthSafety.page").performScrollToNode(hasTestTag("healthSafety.assigned.header"))
        rule.onNodeWithText("Show less ›").assertIsDisplayed()
    }

    @Test fun theAssignedListStaysUsableUnderEachCondition() {
        rule.showUnderEachCondition(content = {
            HealthSafetyContent(PageState.Ready(managerPage), "projects", "tracking", onTab = {}, onBack = {}, onOpenFile = {})
        }) { _ ->
            rule.onNodeWithTag("healthSafety.tab.tracking").assertUsable()
            rule.textOf("healthSafety.tab.tracking").assertTextNotCut()
            // The page's bar is the list's first item; at the largest text on a small phone it can fill the screen, so the
            // hero below it is not composed until the list is scrolled to it.
            rule.onNodeWithTag("healthSafety.page").performScrollToNode(hasTestTag("healthSafety.tracking.hero"))
            rule.onNodeWithTag("healthSafety.tracking.hero").assertUsable()
            rule.textOf("healthSafety.tracking.hero.count").assertTextNotCut()
            rule.onNodeWithTag("healthSafety.page").performScrollToNode(hasTestTag("healthSafety.assigned.header"))
            rule.onNodeWithTag("healthSafety.assigned.header.trailing", useUnmergedTree = true).assertUsable()
            rule.onNodeWithTag("healthSafety.page").performScrollToNode(hasTestTag("healthSafety.assigned.I1"))
            rule.onNodeWithTag("healthSafety.assigned.I1").assertUsable()
            rule.onNodeWithTag("healthSafety.assigned.I1.openToSign", useUnmergedTree = true).assertUsable()
            rule.textOf("healthSafety.assigned.I1.progress").assertTextNotCut()
        }
    }

    private val tracked = page.issues.first().copy(
        status = "awaiting",
        signatureCount = 3,
        signedCount = 1,
        signers = listOf(
            HsSignerView("u1", "Sam Site", "Electrician", signed = true, signedText = "1 Dec 2026"),
            HsSignerView("u2", "Jo Bloggs", "Plumber", signed = false, signedText = null),
            HsSignerView("u3", "Ana Lee", "—", signed = false, signedText = null),
        ),
    )

    @Test fun anIssuedTalkOpensItsSignOffTracking() {
        val opened = mutableListOf<String>()
        rule.setContent {
            HealthSafetyContent(PageState.Ready(page.copy(issues = listOf(tracked))), "projects", "tracking", onTab = {}, onBack = {}, onOpenFile = {}, onTrack = { opened += it.id })
        }
        rule.onNodeWithTag("healthSafety.page").performScrollToNode(hasTestTag("healthSafety.issue.I1"))
        rule.onNodeWithText("1 of 3 operatives signed").assertIsDisplayed()
        rule.onNodeWithTag("healthSafety.issue.I1.open", useUnmergedTree = true).performClick()
        rule.onNodeWithTag("healthSafety.issue.I1").performClick()
        assertEquals(listOf("I1", "I1"), opened)
    }

    @Test fun theTrackingPageListsSignedAndAwaiting() {
        rule.setContent { TrackIssueContent(tracked, onClose = {}) }
        rule.onNodeWithText("Sign-off tracking").assertExists()
        rule.onNodeWithText("Ladders").assertExists()
        rule.onNodeWithText("33%").assertExists()
        rule.onNodeWithText("Sam Site").assertExists()
        rule.onNodeWithText("Signed 1 Dec 2026").assertExists()
        rule.onNodeWithTag("hsTrackIssue.awaiting.detail", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("Jo Bloggs").assertExists()
        rule.onNodeWithText("Plumber").assertExists()
        rule.onAllNodesWithText("Pending").assertCountEquals(2)
    }

    /** A signer's name beside the tick and beside Pending: they go under it where one of its words would be split. */
    @Test fun aSignersLongNameIsWholeUnderEachCondition() {
        val long = tracked.copy(signers = tracked.signers.take(2).map { it.copy(name = "Christopher Harrington") })
        rule.showUnderEachCondition(content = { TrackIssueContent(long, onClose = {}) }) { _ ->
            for (row in listOf("hsTrackIssue.signedList.0", "hsTrackIssue.awaitingList.0")) {
                rule.onNodeWithTag("hsTrackIssue.page").performScrollToNode(hasTestTag(row))
                rule.onNodeWithTag("$row.name", useUnmergedTree = true).assertUsable().assertTextNotCut()
            }
            rule.onNodeWithTag("hsTrackIssue.awaitingList.0.pending", useUnmergedTree = true).assertUsable().assertTextNotCut()
        }
    }

    /** Rulebook 1.198.0 (§39): asked first, in the rulebook's words. */
    @Test fun removeIsInTheBarAndAsksFirst() {
        var removed = 0
        rule.setContent { TrackIssueContent(tracked, onClose = {}, onRemove = { removed++ }, words = takeBack) }
        rule.onNodeWithTag("hsTrackIssue.remove").assertIsDisplayed().performClick()
        rule.onNodeWithText("Remove this toolbox talk?").assertIsDisplayed()
        rule.onNodeWithText("This cannot be undone.").assertIsDisplayed()
        rule.onNodeWithText("Keep").performClick()
        rule.onNodeWithTag("hsTakeBack.title").assertDoesNotExist()
        assertEquals("kept", 0, removed)
        rule.onNodeWithTag("hsTrackIssue.remove").performClick()
        rule.onNodeWithText("Remove it").performClick()
        rule.onNodeWithTag("hsTakeBack.title").assertDoesNotExist()
        assertEquals(1, removed)
    }

    /** A talk somebody has signed stays; signed while the question is open, it is not asked any more. A RAMS has no rule: it goes at once. */
    @Test fun aSignedTalkHasNoRemoveAndARamsGoesAtOnce() {
        var removed = 0
        var issue by mutableStateOf(tracked)
        rule.setContent { TrackIssueContent(issue, onClose = {}, onRemove = { removed++ }, words = takeBack) }
        rule.onNodeWithTag("hsTrackIssue.remove").performClick()
        rule.runOnIdle { issue = tracked.copy(mayTakeBack = false) }
        rule.onNodeWithTag("hsTakeBack.title").assertDoesNotExist()
        rule.onNodeWithTag("hsTrackIssue.remove").assertDoesNotExist()
        rule.runOnIdle { issue = tracked.copy(id = "I9", rams = true) }
        rule.onNodeWithTag("hsTrackIssue.remove").performClick()
        rule.onNodeWithTag("hsTakeBack.title").assertDoesNotExist()
        assertEquals(1, removed)
    }

    @Test fun aTrackedTalkCanBeSentToMorePeople() {
        var sent = 0
        rule.setContent { TrackIssueContent(tracked, onClose = {}, onSendFurther = { sent++ }) }
        rule.onNodeWithTag("hsTrackIssue.page").performScrollToNode(hasTestTag("hsTrackIssue.sendFurther"))
        rule.onNodeWithText("Send to further operatives").assertIsDisplayed()
        rule.onNodeWithTag("hsTrackIssue.sendFurther").performClick()
        assertEquals(1, sent)
    }

    @Test fun thePeopleStillToSignCanBeReminded() {
        var reminded = 0
        var sending by mutableStateOf(false)
        rule.setContent { TrackIssueContent(tracked, onClose = {}, reminding = sending, onRemind = { reminded++; sending = true }) }
        rule.onNodeWithTag("hsTrackIssue.page").performScrollToNode(hasTestTag("hsTrackIssue.remind"))
        rule.onNodeWithText("Remind pending").assertIsDisplayed()
        rule.onNodeWithText("Notify people who have not signed yet").assertIsDisplayed()
        rule.onNodeWithTag("hsTrackIssue.remind").performClick()
        // A second press while it is being sent does nothing.
        rule.onNodeWithText("Sending…").assertIsDisplayed()
        rule.onNodeWithTag("hsTrackIssue.remind").performClick()
        assertEquals(1, reminded)
    }

    @Test fun everyReminderOutcomeIsSaid() {
        val told = mapOf(
            ToolboxRemindOutcome.Sent(2) to "Toolbox Reminder Sent.",
            ToolboxRemindOutcome.Sent(3, notTold = 1) to "Toolbox Reminder Sent.\n\n1 person could not be notified. They still see the talk to sign in the app.",
            ToolboxRemindOutcome.Sent(2, notTold = 2) to "The reminder was not sent. Try again.",
            ToolboxRemindOutcome.NobodyPending to "No pending recipients to remind.",
            ToolboxRemindOutcome.Gone to "This talk is no longer on the job, so nobody was reminded.",
            ToolboxRemindOutcome.Offline("Connect to the internet to change this") to "Connect to the internet to change this",
            ToolboxRemindOutcome.RulesUnavailable to "Couldn't load the rules — try again",
            ToolboxRemindOutcome.Failed("") to "The reminder was not sent. Try again.",
            ToolboxRemindOutcome.Failed("Check your connection and try again.") to "The reminder was not sent. Check your connection and try again.",
        )
        var shown by mutableStateOf<ToolboxRemindOutcome>(ToolboxRemindOutcome.NobodyPending)
        rule.setContent { RemindOutcomeAlert(shown, onClose = {}) }
        told.forEach { (outcome, words) ->
            shown = outcome
            rule.waitForIdle()
            rule.onNodeWithTag("healthSafety.remindOutcome", useUnmergedTree = true).assertTextEquals(words)
        }
    }

    @Test fun aRemovalThatWasNotSavedIsSaid() {
        rule.setContent { RemoveOutcomeAlert(IssueRemoveOutcome.Failed("Check your connection and try again."), onClose = {}) }
        rule.onNodeWithText("Your change was not saved. Check your connection and try again.").assertExists()
    }

    /** The rulebook's own sentence is said alone: nothing before it, and no "Try again". */
    @Test fun theRulebooksOwnWordsAreSaidAlone() {
        val words = "Somebody has signed this talk, so it stays."
        var shown by mutableStateOf(0)
        rule.setContent {
            when (shown) {
                0 -> RemoveOutcomeAlert(IssueRemoveOutcome.Refused(words), onClose = {})
                1 -> SignOutcomeAlert(ToolboxSignOutcome.PageFull(words), onClose = {})
                else -> RemindOutcomeAlert(ToolboxRemindOutcome.PageFull(words), onClose = {})
            }
        }
        for ((index, tag) in listOf("removeOutcome", "signOutcome", "remindOutcome").withIndex()) {
            rule.runOnIdle { shown = index }
            rule.onNodeWithTag("healthSafety.$tag", useUnmergedTree = true).assertTextEquals(words)
        }
    }

    @Test fun aRemovalThatRemovedNothingIsSaid() {
        rule.setContent { RemoveOutcomeAlert(IssueRemoveOutcome.NothingToRemove, onClose = {}) }
        rule.onNodeWithText("Your change was not saved. Try again.").assertExists()
    }

    @Test fun noSignaturesYet() {
        rule.setContent { TrackIssueContent(tracked.copy(signers = tracked.signers.map { it.copy(signed = false, signedText = null) }, signedCount = 0), onClose = {}) }
        rule.onNodeWithText("No signatures yet.").assertExists()
    }

    @Test fun theTrackingPageStaysUsableUnderEachCondition() {
        rule.showUnderEachCondition(content = { TrackIssueContent(tracked, onClose = {}) }) { _ ->
            rule.onNodeWithTag("hsTrackIssue.remove").assertUsable()
            rule.textOf("hsTrackIssue.remove").assertTextNotCut()
            rule.onNodeWithTag("hsTrackIssue.hero").assertUsable()
            rule.onNodeWithTag("hsTrackIssue.page").performScrollToNode(hasTestTag("hsTrackIssue.signedList"))
            rule.onNodeWithTag("hsTrackIssue.signedList").assertUsable()
            rule.textOf("hsTrackIssue.signedList.0.detail").assertTextNotCut()
            rule.onNodeWithTag("hsTrackIssue.page").performScrollToNode(hasTestTag("hsTrackIssue.awaitingList"))
            rule.onNodeWithTag("hsTrackIssue.awaitingList.0.pending", useUnmergedTree = true).assertUsable()
            rule.onNodeWithTag("hsTrackIssue.page").performScrollToNode(hasTestTag("hsTrackIssue.sendFurther"))
            rule.onNodeWithTag("hsTrackIssue.sendFurther").assertUsable()
            rule.assertTextsNotCut("hsTrackIssue.sendFurther")
            rule.onNodeWithTag("hsTrackIssue.page").performScrollToNode(hasTestTag("hsTrackIssue.remind"))
            rule.onNodeWithTag("hsTrackIssue.remind").assertUsable()
            rule.assertTextsNotCut("hsTrackIssue.remind")
        }
    }

    @Test fun managersStartOnTheHub() {
        val tabs = mutableListOf<String>()
        val signing = mutableListOf<String>()
        val tracking = mutableListOf<String>()
        rule.setContent {
            HealthSafetyContent(
                PageState.Ready(managerPage), "smallWorks", null, onTab = { tabs += it }, onBack = {}, onOpenFile = {},
                onSign = { signing += it.id }, onTrack = { tracking += it.id },
            )
        }
        rule.onNodeWithTag("healthSafety.hub.access").assertIsDisplayed()
        rule.onNodeWithText("Manager access").assertIsDisplayed()
        rule.onNodeWithText("MY TOOLBOX TALKS").assertIsDisplayed()
        rule.onNodeWithTag("healthSafety.page").performScrollToNode(hasTestTag("healthSafety.hubMine.I1"))
        rule.onNodeWithTag("healthSafety.hubMine.I1.openToSign", useUnmergedTree = true).performClick()
        rule.onNodeWithTag("healthSafety.hubMine.I1.details", useUnmergedTree = true).performClick()
        rule.onNodeWithTag("healthSafety.hubMine.I5").assertDoesNotExist()
        assertEquals(listOf("I1"), signing)
        assertEquals(listOf("I1"), tracking)
        rule.onNodeWithTag("healthSafety.page").performScrollToNode(hasTestTag("healthSafety.hub.stats"))
        rule.onNodeWithText("THIS SMALL WORK").assertIsDisplayed()
        rule.onNodeWithTag("healthSafety.hub.stat.issued.value", useUnmergedTree = true).assertTextEquals("5")
        rule.onNodeWithTag("healthSafety.hub.stat.awaiting.value", useUnmergedTree = true).assertTextEquals("4")
        rule.onNodeWithTag("healthSafety.hub.stat.rams.value", useUnmergedTree = true).assertTextEquals("1")
        rule.onNodeWithTag("healthSafety.hub.stat.rams").performClick()
        rule.onNodeWithTag("healthSafety.page").performScrollToNode(hasTestTag("healthSafety.hub.mine.header"))
        rule.onNodeWithTag("healthSafety.hub.mine.header.trailing", useUnmergedTree = true).performClick()
        assertEquals(listOf("rams", "tracking"), tabs)
    }

    /**
     * iOS keeps separate flags: the hub's "See all" opens Tracking (whose own list stays at three) and shows every talk
     * on the hub when the person comes back.
     */
    @Test fun theHubsSeeAllDoesNotOpenTrackingsList() {
        var tab by mutableStateOf<String?>("hub")
        rule.setContent {
            HealthSafetyContent(PageState.Ready(managerPage), "projects", tab, onTab = { tab = it }, onBack = {}, onOpenFile = {})
        }
        rule.onNodeWithTag("healthSafety.page").performScrollToNode(hasTestTag("healthSafety.hub.mine.header"))
        rule.onNodeWithTag("healthSafety.hub.mine.header.trailing", useUnmergedTree = true).performClick()
        rule.waitForIdle()
        assertEquals("tracking", tab)
        rule.onNodeWithTag("healthSafety.page").performScrollToNode(hasTestTag("healthSafety.assigned.header"))
        rule.onNodeWithText("See all ›").assertIsDisplayed()
        rule.onNodeWithTag("healthSafety.assigned.I5").assertDoesNotExist()
        rule.runOnIdle { tab = "hub" }
        rule.onNodeWithTag("healthSafety.page").performScrollToNode(hasTestTag("healthSafety.hubMine.I5"))
        rule.onNodeWithTag("healthSafety.hubMine.I5").assertIsDisplayed()
    }

    /** Known issue #370 (5): iOS's section titles are small capitals. */
    @Test fun theSectionTitlesAreSmallCapitals() {
        var tab by mutableStateOf<String?>("tracking")
        rule.setContent { HealthSafetyContent(PageState.Ready(page), "projects", tab, onTab = { tab = it }, onBack = {}, onOpenFile = {}) }
        rule.onNodeWithText("ISSUED TALKS").assertIsDisplayed()
        rule.runOnIdle { tab = "rams" }
        rule.onNode(hasText("RAMS") and hasAnyAncestor(hasTestTag("healthSafety.rams.title"))).assertIsDisplayed()
        rule.runOnIdle { tab = "other" }
        rule.onNodeWithText("OTHER H&S DOCUMENTS").assertIsDisplayed()
    }

    /** Known issue #127: iOS's `HSHaptic.tap()` on a button and `select()` on a tab, once each. */
    @Test fun buttonsAndTabsTick() {
        val ticks = mutableListOf<Int>()
        rule.setContent {
            CompositionLocalProvider(LocalHsTick provides { ticks += it }) {
                HealthSafetyContent(PageState.Ready(page), "projects", "tracking", onTab = {}, onBack = {}, onOpenFile = {})
            }
        }
        rule.onNodeWithTag("healthSafety.tab.rams").performClick()
        assertEquals(listOf(AndroidHaptics.SELECT), ticks)
        rule.onNodeWithTag("healthSafety.issue.I1").performClick()
        rule.onNodeWithTag("healthSafety.issue.I1.open", useUnmergedTree = true).performClick()
        assertEquals(listOf(AndroidHaptics.SELECT, AndroidHaptics.TAP, AndroidHaptics.TAP), ticks)
    }

    // MARK: The Library tab

    private val ladders = ToolboxPickerTalk("TBT-GEN-001", "TBT-GEN-001", "Ladders", "TBT-GEN-001 · library · General")
    private val hotWorks = ToolboxPickerTalk("up-1", "", "Hot works on the roof", "uploaded · General")
    private val picker = ToolboxTalkPicker(
        "2 talks", listOf("All", "General", "Electrical"), listOf(ToolboxPickerGroup("General", listOf(ladders, hotWorks))), "Search toolbox talks", "No talks match this search.",
    )
    private var browse by mutableStateOf(ToolboxBrowse())
    private val issuedFromLibrary = mutableListOf<String>()

    @Composable
    private fun Library(list: ToolboxTalkPicker = picker, incomplete: Boolean = false, facts: Map<String, ToolboxTalkRowFacts> = emptyMap()) = HealthSafetyContent(
        PageState.Ready(managerPage), "projects", "library", onTab = {}, onBack = {}, onOpenFile = {},
        library = HsLibraryTab(PageState.Ready(ToolboxLibraryPage(list.copy(facts = facts), incomplete)), browse, onBrowse = { browse = it(browse) }, onIssue = { issuedFromLibrary += it.id }),
    )

    /** iOS `managerLibrary`: search, a chip a trade, the talks under their headings, each opening its page or issued from its row. */
    @Test fun managersReadAndIssueTalksFromTheLibrary() {
        rule.setContentWithoutKeyboard { Library() }
        rule.onNodeWithTag("healthSafety.tab.library").assertIsDisplayed().assertIsSelected()
        rule.onNodeWithTag("healthSafety.tab.hub").assertIsNotSelected()
        rule.onNodeWithTag("healthSafety.library.count").assertTextEquals("2 talks")
        rule.onNodeWithTag("healthSafety.library.trade.Electrical").performClick()
        assertEquals("Electrical", browse.trade)
        rule.onNodeWithTag("healthSafety.library.search").performTextInput("lad")
        assertEquals("lad", browse.search)
        reachRow("healthSafety.library.talk.up-1").performClick()
        assertEquals("up-1", browse.openTalkId)
        rule.onNodeWithTag("healthSafety.library.issue.up-1", useUnmergedTree = true).performClick()
        assertEquals(listOf("up-1"), issuedFromLibrary)
    }

    private val rowFacts = mapOf(
        "TBT-GEN-001" to ToolboxTalkRowFacts("Use ladders safely", "General", "Approved", approved = true, uploaded = false),
        "up-1" to ToolboxTalkRowFacts("Our own rules for hot works", "Roofing", "Draft", approved = false, uploaded = true),
    )

    /** iOS `HSLibraryRow`: the purpose, the reference, the trade, "Approved" or "Draft" and "Your upload". */
    @Test fun aLibraryRowSaysWhatTheTalkIsFor() {
        rule.setContent { Library(facts = rowFacts) }
        fun words(id: String) = rule.onAllNodes(hasAnyAncestor(hasTestTag("healthSafety.library.talk.$id")), useUnmergedTree = true).fetchSemanticsNodes()
            .flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }.map { it.text }
        reachRow("healthSafety.library.talk.TBT-GEN-001")
        for (word in listOf("Ladders", "Use ladders safely", "Approved", "TBT-GEN-001", "General", "Issue")) assertTrue(word, words("TBT-GEN-001").contains(word))
        for (word in listOf("Your upload", "Draft")) assertFalse(word, words("TBT-GEN-001").contains(word))
        reachRow("healthSafety.library.talk.up-1")
        for (word in listOf("Hot works on the roof", "Our own rules for hot works", "Draft", "Roofing", "Your upload", "Issue")) assertTrue(word, words("up-1").contains(word))
        // An uploaded talk has no reference: its long id is not shown in its place.
        for (word in listOf("Approved", "up-1", "")) assertFalse(word, words("up-1").contains(word))
        rule.onNodeWithTag("healthSafety.library.talk.up-1").performClick()
        assertEquals("up-1", browse.openTalkId)
        rule.onNodeWithTag("healthSafety.library.issue.up-1", useUnmergedTree = true).performClick()
        assertEquals(listOf("up-1"), issuedFromLibrary)
    }

    @Test fun aLibraryRowStaysUsableUnderEachCondition() {
        rule.showUnderEachCondition(content = { Library(facts = rowFacts) }) { _ ->
            reachRow("healthSafety.library.talk.up-1").assertUsable()
            // The purpose is held to two lines, as on the iPhone; everything else is whole.
            rule.onNodeWithTag("healthSafety.library.issue.up-1", useUnmergedTree = true).assertUsable()
        }
    }

    /** iOS `selectedRamsDocument` / `selectedOtherDocument`: a tap on the row opens its page, with a file or without. */
    @Test fun aDocumentsRowOpensItsPage() {
        val opened = mutableListOf<String>()
        var tab by mutableStateOf("rams")
        rule.setContent { HealthSafetyContent(PageState.Ready(page), "projects", tab, onTab = {}, onBack = {}, onOpenFile = {}, onDocument = { opened += it }) }
        rule.onNodeWithTag("healthSafety.rams.R1").performClick()
        rule.runOnIdle { tab = "other" }
        rule.onNodeWithTag("healthSafety.other.O1").performClick()
        assertEquals(listOf("rams:R1", "other:O1"), opened)
    }

    @Test fun aLibraryWithNoMatchOrNotAllReadSaysSo() {
        rule.setContent { Library(picker.copy(countText = "0 talks", groups = emptyList()), incomplete = true) }
        reachRow("healthSafety.library.incomplete").assertIsDisplayed()
        reachRow("healthSafety.library.empty")
        rule.onNodeWithText("No talks match this search.").assertIsDisplayed()
    }

    @Test fun operativesHaveNoLibraryTab() {
        rule.setContent { HealthSafetyContent(PageState.Ready(operativePage), "projects", "library", onTab = {}, onBack = {}, onOpenFile = {}) }
        rule.onNodeWithTag("healthSafety.tab.library").assertDoesNotExist()
        rule.onNodeWithTag("healthSafety.library.search").assertDoesNotExist()
        rule.onNodeWithText("YOUR TALKS").assertIsDisplayed()
    }

    @Test fun theLibraryTabStaysUsableUnderEachCondition() {
        rule.showUnderEachCondition(content = { Library() }) { _ ->
            reachRow("healthSafety.library.search").assertUsable()
            for (button in listOf("healthSafety.library.blank", "healthSafety.library.upload")) {
                reachRow(button).assertUsable()
                rule.assertTextsNotCut(button)
            }
            reachRow("healthSafety.library.talk.up-1").assertUsable()
            rule.assertTextsNotCut("healthSafety.library.talk.up-1")
            rule.onNodeWithTag("healthSafety.library.issue.up-1", useUnmergedTree = true).assertUsable()
        }
    }

    /** The largest text at which the two buttons still stand side by side, on a small phone: "Download" is not broken. */
    @Test fun theLibrarysTwoButtonsKeepTheirWordsWholeSideBySide() {
        rule.setContent { OnPhone(1.3f, dark = false, size = SmallPhoneSize) { Library() } }
        for (button in listOf("healthSafety.library.blank", "healthSafety.library.upload")) {
            reachRow(button).assertUsable()
            rule.assertTextsNotCut(button)
        }
    }

    private val laddersPage = ToolboxTalkPage(ladders, "General", "Why ladders matter.", listOf("Check the feet", "Three points of contact"), uploaded = false, fileUrl = null, pdf = HsTalkPdf(JsonObject(emptyMap())))
    private val uploadedPage = ToolboxTalkPage(hotWorks, "Roofing", "Our own rules.", listOf("Not shown"), uploaded = true, fileUrl = "https://files.test/hot.pdf", pdf = HsTalkPdf(JsonObject(emptyMap())))

    /** iOS `HSToolboxTalkDetailView`: what a library talk says, and "Issue" from the page. */
    @Test fun aLibraryTalksPageIsReadAndIssued() {
        val issued = mutableListOf<ToolboxPickerTalk>()
        rule.setContent { LibraryTalkContent(PageState.Ready(laddersPage), onClose = {}, onIssue = { issued += it }, onOpenFile = {}, onReportFile = {}) }
        rule.onNodeWithText("Library · TBT-GEN-001").assertIsDisplayed()
        rule.onNodeWithText("Purpose").assertIsDisplayed()
        rule.onNodeWithText("Why ladders matter.").assertIsDisplayed()
        rule.onNodeWithTag("toolboxTalk.page").performScrollToNode(hasTestTag("toolboxTalk.keyPoints"))
        rule.onNodeWithText("Three points of contact").assertIsDisplayed()
        rule.onNodeWithTag("toolboxTalk.page").performScrollToNode(hasTestTag("toolboxTalk.issue"))
        rule.onNodeWithTag("toolboxTalk.issue").performClick()
        rule.onNodeWithTag("toolboxTalk.preview").assertDoesNotExist()
        assertEquals(listOf(ladders), issued)
    }

    /** iOS: an upload's file is the talk, so its key points are not drawn and the file can be opened or reported. */
    @Test fun anUploadedTalksPageOpensItsFile() {
        val opened = mutableListOf<String>()
        rule.setContent { LibraryTalkContent(PageState.Ready(uploadedPage), onClose = {}, onIssue = {}, onOpenFile = { opened += "${it.ref}|${it.title}|${it.noun}" }, onReportFile = {}) }
        rule.onNodeWithText("Your upload · up-1").assertIsDisplayed()
        rule.onNodeWithText("About this talk").assertIsDisplayed()
        rule.onNodeWithText("Not shown").assertDoesNotExist()
        rule.onNodeWithTag("toolboxTalk.page").performScrollToNode(hasTestTag("toolboxTalk.preview"))
        rule.onNodeWithTag("toolboxTalk.preview").performClick()
        assertEquals(listOf("https://files.test/hot.pdf|Hot works on the roof|toolbox talk"), opened)
    }

    @Test fun theTalksPageStaysUsableUnderEachCondition() {
        rule.showUnderEachCondition(content = { LibraryTalkContent(PageState.Ready(uploadedPage), onClose = {}, onIssue = {}, onOpenFile = {}, onReportFile = {}) }) { _ ->
            for (tag in listOf("toolboxTalk.header", "toolboxTalk.purpose", "toolboxTalk.issue", "toolboxTalk.preview")) {
                rule.onNodeWithTag("toolboxTalk.page").performScrollToNode(hasTestTag(tag))
                rule.onNodeWithTag(tag).assertUsable()
                rule.assertTextsNotCut(tag)
            }
        }
    }

    @Test fun aManagerWithNothingToSign() {
        var issuing = 0
        rule.setContent { HealthSafetyContent(PageState.Ready(page), "projects", "hub", onTab = {}, onBack = {}, onOpenFile = {}, onIssueTalk = { issuing++ }) }
        rule.onNodeWithTag("healthSafety.hub.mine.empty").assertIsDisplayed()
        rule.onNodeWithText("Nothing to sign").assertIsDisplayed()
        // iOS `HSEmptyState`: its symbol over the words.
        rule.onNodeWithTag("healthSafety.hub.mine.empty.icon", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("healthSafety.hub.mine.empty.action", useUnmergedTree = true).performClick()
        assertEquals(1, issuing)
    }

    /** iOS `managerHub`: the fourth tile and the two talk actions (the uploads: [HealthSafetyUploadContentTest]). */
    @Test fun theHubIssuesATalkAndOpensTheScheduledOnes() {
        val opened = mutableListOf<String>()
        val scheduled = HsScheduledTalks("Scheduled Toolbox Talks", "No scheduled toolbox talks.", listOf(HsScheduledTalk(page.issues.first(), "Ladders", "Scheduled for 17 Dec 2026, 08:00", "3 recipients")))
        rule.setContent {
            HealthSafetyContent(
                PageState.Ready(page.copy(scheduled = scheduled, stats = HealthSafetyHubStats(scheduledTalks = 1))), "projects", "hub", onTab = { opened += "tab $it" }, onBack = {}, onOpenFile = {},
                onIssueTalk = { opened += "issue" }, onScheduled = { opened += "scheduled" },
            )
        }
        reachRow("healthSafety.hub.stats")
        rule.onNodeWithTag("healthSafety.hub.stat.scheduled.value", useUnmergedTree = true).assertTextEquals("1")
        rule.onNodeWithTag("healthSafety.hub.stat.scheduled").performClick()
        rule.onNodeWithTag("healthSafety.page").performScrollToNode(hasTestTag("healthSafety.hub.issue"))
        rule.onNodeWithTag("healthSafety.hub.issue.chevron", useUnmergedTree = true).assertExists()
        reachRow("healthSafety.hub.issue").performClick()
        reachRow("healthSafety.hub.scheduled")
        rule.onNodeWithTag("healthSafety.hub.scheduled.badge", useUnmergedTree = true).assertTextEquals("1")
        rule.onNodeWithTag("healthSafety.hub.scheduled").performClick()
        assertEquals(listOf("scheduled", "issue", "scheduled"), opened)
    }

    @Test fun theHubStaysUsableUnderEachCondition() {
        rule.showUnderEachCondition(content = {
            HealthSafetyContent(PageState.Ready(managerPage), "projects", null, onTab = {}, onBack = {}, onOpenFile = {})
        }) { _ ->
            rule.onNodeWithTag("healthSafety.tab.hub").assertUsable()
            rule.textOf("healthSafety.tab.hub").assertTextNotCut()
            // The page's bar is the list's first item and can fill a small phone at the largest text: scroll to the card.
            rule.onNodeWithTag("healthSafety.page").performScrollToNode(hasTestTag("healthSafety.hub.access"))
            rule.onNodeWithTag("healthSafety.hub.access").assertUsable()
            rule.onNodeWithTag("healthSafety.page").performScrollToNode(hasTestTag("healthSafety.hub.stats"))
            rule.onNodeWithTag("healthSafety.hub.stat.awaiting").assertUsable()
            rule.assertTextsNotCut("healthSafety.hub.stat.awaiting")
            rule.onNodeWithTag("healthSafety.page").performScrollToNode(hasTestTag("healthSafety.hub.issue"))
            rule.onNodeWithTag("healthSafety.hub.issue").assertUsable()
            rule.assertTextsNotCut("healthSafety.hub.issue")
            rule.onNodeWithTag("healthSafety.page").performScrollToNode(hasTestTag("healthSafety.hub.scheduled"))
            rule.onNodeWithTag("healthSafety.hub.scheduled").assertUsable()
            rule.assertTextsNotCut("healthSafety.hub.scheduled")
        }
    }

    @Test fun theSignPageNeedsTheDeclarationAndASignature() {
        val submitted = mutableListOf<String>()
        rule.setContent {
            SignTalkDialog(operativePage.issues.first(), drawnAs, onOpenFile = {}, onReportFile = {}, onSubmit = { submitted += it }, onClose = {})
        }
        rule.onNodeWithText("Sign Toolbox Talk").assertExists()
        rule.onNodeWithText("Use ladders safely").assertExists()
        rule.onNodeWithText("Three points of contact").assertExists()
        // A library talk has no stored file to preview.
        rule.onNodeWithTag("hsSignTalk.preview").assertDoesNotExist()
        reach("hsSignTalk.submitSignature").assertIsNotEnabled()
        rule.onNodeWithText("Confirm you have read the talk and add your signature to submit.").assertExists()
        reach("hsSignTalk.readConfirmed").performClick()
        rule.onNodeWithText("Add your signature before submitting.").assertExists()
        reach("hsSignaturePad.canvas").performTouchInput { swipe(centerLeft, centerRight) }
        reach("hsSignTalk.submitSignature").assertIsEnabled().performClick()
        assertEquals(1, submitted.size)
        assertTrue("a base64 PNG", submitted.single().startsWith("iVBOR"))
        // Rulebook 1.198.0: small, the ink alone on a clear background, in four even steps, and Android reads it back.
        assertTrue("${submitted.single().length}", submitted.single().length <= drawnAs.maxBase64Length)
        val picture = ToolboxTalkPdf.signature(submitted.single())!!
        assertTrue("${picture.width}x${picture.height}", picture.width in 100..280 && picture.height in 1..90)
        val pixels = IntArray(picture.width * picture.height).also { picture.getPixels(it, 0, picture.width, 0, 0, picture.width, picture.height) }
        assertTrue("four even steps", pixels.map { it ushr 24 }.toSet().let { it.contains(255) && listOf(0, 85, 170, 255).containsAll(it) })
        assertEquals("the app's ink", setOf(0x16202E), pixels.filter { it ushr 24 == 255 }.map { it and 0xFFFFFF }.toSet())
    }

    /** A finger that runs off the bottom of the pad: that tail is never shown, and the signature stays its size. */
    @Test fun aTailOffThePadDoesNotMakeTheSignatureSmall() {
        val submitted = mutableListOf<String>()
        rule.setContent { SignTalkDialog(operativePage.issues.first(), drawnAs, onOpenFile = {}, onReportFile = {}, onSubmit = { submitted += it }, onClose = {}) }
        reach("hsSignTalk.readConfirmed").performClick()
        reach("hsSignaturePad.canvas").performTouchInput {
            down(centerLeft + Offset(20f, 0f))
            moveTo(centerRight - Offset(20f, 0f))
            moveTo(Offset(centerX, height * 12f))
            up()
        }
        reach("hsSignTalk.submitSignature").performClick()
        val picture = ToolboxTalkPdf.signature(submitted.single())!!
        assertTrue("${picture.width}x${picture.height}", picture.width > 100)
    }

    /** A signature drawn all over the pad still fits, by having fewer pixels. */
    @Test fun aBusySignatureFitsToo() {
        val strokes = List(12) { row -> List(120) { x -> Offset(x * 8f, (row * 37 + (x * 53) % 41).toFloat()) } }
        val busy = TalkSignature.encode(strokes, onPad, 2f, drawnAs)!!
        assertTrue("${busy.length}", busy.length <= drawnAs.maxBase64Length)
        val picture = ToolboxTalkPdf.signature(busy)!!
        assertTrue("${picture.width}x${picture.height}", picture.width in 1..280 && picture.height in 1..90)
        assertEquals("never made larger", 8, ToolboxTalkPdf.signature(TalkSignature.encode(listOf(listOf(Offset(5f, 5f), Offset(7f, 5f))), onPad, 2f, drawnAs)!!)!!.width)
    }

    /** Turning the phone makes the page again: the tick and the drawing stay, as on the iPhone, and never come back on another talk. */
    @Test fun theTickAndTheSignatureStayWhenThePhoneTurns() {
        val submitted = mutableListOf<String>()
        var issue = operativePage.issues.first()
        val tester = StateRestorationTester(rule)
        tester.setContent {
            SignTalkDialog(issue, drawnAs, onOpenFile = {}, onReportFile = {}, onSubmit = { submitted += it }, onClose = {})
        }
        reach("hsSignTalk.readConfirmed").performClick()
        reach("hsSignaturePad.canvas").performTouchInput { swipe(centerLeft, centerRight) }
        tester.emulateSavedInstanceStateRestore()
        reach("hsSignTalk.submitSignature").assertIsEnabled().performClick()
        assertTrue("a base64 PNG", submitted.single().startsWith("iVBOR"))

        // Another talk; then the first one sent again after they were taken off it.
        for (other in listOf(issue.copy(id = "another-talk"), issue.copy(mine = mineAwaiting.copy(id = "sent-again")))) {
            issue = other
            tester.emulateSavedInstanceStateRestore()
            reach("hsSignTalk.submitSignature").assertIsNotEnabled()
            rule.onNodeWithText("Confirm you have read the talk and add your signature to submit.").assertExists()
        }
    }

    /** Known issue #1221: "Nothing to sign", "No RAMS" and a row of noughts stood here for a job this phone had never opened, without a signal. */
    @Test fun healthAndSafetyThatWasNotReadIsNotNone() {
        var tab by mutableStateOf("hub")
        var ready by mutableStateOf(page.copy(issues = emptyList(), rams = emptyList(), others = emptyList()))
        rule.setContent { WithSignal(online = false) { HealthSafetyContent(PageState.Ready(ready, unread = NotRead.WAITING), "projects", tab, onTab = {}, onBack = {}, onOpenFile = {}) } }
        fun says(list: String) {
            rule.onNodeWithTag("healthSafety.page").performScrollToNode(hasTestTag("healthSafety.$list.notRead"))
            rule.onNodeWithTag("healthSafety.$list.empty").assertDoesNotExist()
        }
        says("hub.mine")
        rule.onNodeWithTag("healthSafety.page").performScrollToNode(hasTestTag("healthSafety.hub.stats"))
        for (stat in listOf("issued", "awaiting", "rams", "scheduled")) rule.onNodeWithTag("healthSafety.hub.stat.$stat.value", useUnmergedTree = true).assertTextEquals("–")
        for (list in listOf("tracking", "rams", "other")) {
            rule.runOnIdle { tab = list }
            says(list)
            rule.onNodeWithText("(0)", substring = true).assertDoesNotExist()
        }
        rule.runOnIdle { ready = ready.copy(operativeMode = true); tab = "toolbox" }
        says("toolbox")
    }

    /** The page closed: opened again for the same talk it starts empty, on a turned phone too. */
    @Test fun theSameTalkOpensEmptyAfterSubmit() {
        var open by mutableStateOf(true)
        val tester = StateRestorationTester(rule)
        tester.setContent {
            if (open) SignTalkDialog(operativePage.issues.first(), drawnAs, onOpenFile = {}, onReportFile = {}, onSubmit = { open = false }, onClose = {})
        }
        reach("hsSignTalk.readConfirmed").performClick()
        reach("hsSignaturePad.canvas").performTouchInput { swipe(centerLeft, centerRight) }
        tester.emulateSavedInstanceStateRestore()
        reach("hsSignTalk.submitSignature").performClick()
        rule.onNodeWithTag("hsSignTalk.page").assertDoesNotExist()
        rule.runOnIdle { open = true }
        reach("hsSignTalk.submitSignature").assertIsNotEnabled()
        tester.emulateSavedInstanceStateRestore()
        reach("hsSignTalk.submitSignature").assertIsNotEnabled()
        rule.onNodeWithText("Confirm you have read the talk and add your signature to submit.").assertExists()
    }

    /** Row 1765: the page closed on Submit, so a signature the server refused had to be drawn again. */
    @Test fun aRefusedSignatureKeepsThePageAndTheDrawing() {
        val answers = mutableListOf(CompletableDeferred<ToolboxSignOutcome>(), CompletableDeferred())
        val sent = mutableListOf<String>()
        var open by mutableStateOf(true)
        var refused by mutableStateOf<ToolboxSignOutcome?>(null)
        val signing = TalkSigning(CoroutineScope(Dispatchers.Main.immediate), { _, request -> sent += request.signatureImageBase64; answers[sent.size - 1].await() }) { refused = it }
        val session = Session("me", null, "o1", "TEST", "Europe/London", "operative", JsonObject(emptyMap()), JsonObject(emptyMap()))
        val talk = operativePage.issues.first()
        rule.setContent {
            if (open) SigningTalk(signing, talk, drawnAs, onOpenFile = {}, onReportFile = {}, onSubmit = { signing.submit(session, signRequest("p1", "projects", talk, it)!!) }, onClose = { open = false })
            refused?.let { SignOutcomeAlert(it, onClose = { refused = null }) }
        }
        reach("hsSignTalk.readConfirmed").performClick()
        reach("hsSignaturePad.canvas").performTouchInput { swipe(centerLeft, centerRight) }
        reach("hsSignTalk.submitSignature").performClick()
        rule.onNodeWithText("Saving…").assertExists()
        reach("hsSignTalk.submitSignature").assertIsNotEnabled()

        answers[0].complete(ToolboxSignOutcome.Failed("No access."))
        rule.onNodeWithTag("healthSafety.signOutcome.ok").assertIsDisplayed().performClick()
        reach("hsSignTalk.submitSignature").assertIsEnabled().performClick()
        assertEquals("the same drawing again", sent.first(), sent.last())
        assertEquals(2, sent.size)
        answers[1].complete(ToolboxSignOutcome.Saved)
        rule.waitForIdle()
        rule.onNodeWithTag("hsSignTalk.page").assertDoesNotExist()
        // Opened again for the same talk, it stays open.
        rule.runOnIdle { open = true }
        reach("hsSignTalk.submitSignature").assertIsNotEnabled()
    }

    /** As Android keeps it when it closes the app: written out and read again, which the restoration tester does not do. */
    @Test fun theSignatureComesBackFromAndroidsOwnCopy() {
        val pad = SignaturePadState().apply {
            start(Offset(1f, 2f))
            extend(Offset(3.5f, 4.25f))
            start(Offset(9f, 9f))
        }
        val saver = SignaturePadState.saver("talk 1")
        val scope = object : SaverScope {
            override fun canBeSaved(value: Any) = true
        }
        val parcel = Parcel.obtain()
        parcel.writeValue(with(saver) { scope.save(pad) })
        parcel.setDataPosition(0)
        @Suppress("UNCHECKED_CAST")
        val kept = parcel.readValue(javaClass.classLoader) as ArrayList<Any>
        parcel.recycle()
        assertEquals(pad.strokes.map { it.toList() }, saver.restore(kept)!!.strokes.map { it.toList() })
    }

    @Test fun clearEmptiesThePad() {
        rule.setContent {
            SignTalkDialog(operativePage.issues.first(), drawnAs, onOpenFile = {}, onReportFile = {}, onSubmit = {}, onClose = {})
        }
        reach("hsSignaturePad.clear").assertIsNotEnabled()
        reach("hsSignaturePad.canvas").performTouchInput { swipe(centerLeft, centerRight) }
        reach("hsSignaturePad.clear").assertIsEnabled().performClick()
        rule.onNodeWithText("Sign with your finger").assertExists()
    }

    /** Launch checklist 6.7: signing, at the largest text and in dark mode (parity A54). The page is a window of its own, so the test's small phone does not make it smaller. */
    @Test fun theSignPageStaysUsableUnderEachCondition() {
        rule.showUnderEachCondition(content = {
            SignTalkDialog(operativePage.issues.first(), drawnAs, onOpenFile = {}, onReportFile = {}, onSubmit = {}, onClose = {})
        }) { _ ->
            for (tag in listOf("hsSignTalk.header", "hsSignTalk.readConfirmed", "hsSignTalk.submitSignature")) {
                reach(tag).assertUsable()
                rule.assertTextsNotCut(tag)
            }
            reach("hsSignaturePad.canvas").assertUsable()
        }
    }

    @Test fun aRamsSignPageOffersItsFile() {
        val opened = mutableListOf<String>()
        rule.setContent {
            SignTalkDialog(operativePage.issues[1].copy(mine = mineAwaiting), drawnAs, onOpenFile = { opened += "${it.ref}|${it.noun}" }, onReportFile = {}, onSubmit = {}, onClose = {})
        }
        rule.onNodeWithText("I have read and understood this RAMS").assertExists()
        reach("hsSignTalk.preview").performClick()
        assertEquals(listOf("https://files.test/rams.pdf|RAMS"), opened)
    }

    @Test fun theSignedPageShowsItIsWaitingForTheServer() {
        rule.setContent {
            SignedTalkDialog(operativePage.issues[1], operativePage.signerName, operativePage.signedOfflineLabel, onClose = {})
        }
        rule.onNodeWithText("Signed Talk").assertExists()
        rule.onNodeWithText("Signed — will sync when online").assertExists()
        rule.onNodeWithText("Signed by Sam Site at 1 Dec 2026").assertExists()
    }

    /** Rulebook 1.198.0: a picture that is a document of its own loads, or says that it did not; one in the row shows as before. */
    @Test fun aSignatureKeptElsewhereLoadsOrSaysItDidNot() {
        val ink = TalkSignature.encode(listOf(listOf(Offset(0f, 0f), Offset(60f, 20f))), onPad, 2f, drawnAs)!!
        val answers = mutableMapOf<String, CompletableDeferred<SignaturePictureRead>>()
        var mine by mutableStateOf(mineSigned.copy(imageBase64 = ink))
        rule.setContent {
            CompositionLocalProvider(LocalSignaturePictures provides { path -> answers.getOrPut(path) { CompletableDeferred() }.await() }) {
                SignedTalkDialog(operativePage.issues[1].copy(mine = mine), "Sam Site", null, onClose = {})
            }
        }
        rule.onNodeWithTag("hsSignedTalk.image").assertExists()
        assertTrue("nothing is read for it", answers.isEmpty())
        for ((path, answer) in listOf("a" to SignaturePictureRead.Read(ink), "b" to SignaturePictureRead.Read(null), "c" to SignaturePictureRead.NotLoaded)) {
            rule.runOnIdle { mine = mineSigned.copy(imagePath = path) }
            rule.onNodeWithText("Loading signature…").assertExists()
            rule.onNodeWithText("Signed").assertExists()
            rule.runOnIdle { answers.getValue(path).complete(answer) }
            rule.onNodeWithText("Loading signature…").assertDoesNotExist()
            rule.onAllNodesWithTag("hsSignedTalk.image").assertCountEquals(if (path == "a") 1 else 0)
            rule.onAllNodesWithText("Signature not loaded. Tap to try again.").assertCountEquals(if (path == "c") 1 else 0)
        }
        // A tap reads it again, without closing the page.
        rule.runOnIdle { answers.clear() }
        rule.onNodeWithText("Signature not loaded. Tap to try again.").performClick()
        rule.onNodeWithText("Loading signature…").assertExists()
        rule.runOnIdle { answers.getValue("c").complete(SignaturePictureRead.Read(ink)) }
        rule.onNodeWithTag("hsSignedTalk.image").assertExists()
        rule.onNodeWithText("Signature not loaded. Tap to try again.").assertDoesNotExist()
    }

    @Test fun nothingSentYet() {
        var issuing = 0
        rule.setContent { HealthSafetyContent(PageState.Ready(page.copy(issues = emptyList())), "projects", "tracking", onTab = {}, onBack = {}, onOpenFile = {}, onIssueTalk = { issuing++ }) }
        rule.onNodeWithTag("healthSafety.tracking.empty").assertIsDisplayed()
        reachRow("healthSafety.tracking.empty")
        rule.onNodeWithText("Send RAMS or issue a toolbox talk so signatures can be tracked.", substring = true).assertExists()
        rule.onNodeWithTag("healthSafety.tracking.empty.action", useUnmergedTree = true).performClick()
        assertEquals(1, issuing)
    }

    /** The rulebook's reader does not dedupe ids: two rows with one id must not crash the list. */
    private val doubled = page.copy(
        issues = listOf(page.issues.first(), page.issues.first().copy(title = "Ladders again")),
        rams = listOf(page.rams.first(), page.rams.first()),
        others = listOf(page.others.first(), page.others.first()),
    )

    @Test fun duplicateIssueIdsDoNotCrash() {
        rule.setContent { HealthSafetyContent(PageState.Ready(doubled), "projects", "tracking", onTab = {}, onBack = {}, onOpenFile = {}) }
        rule.onNodeWithText("Ladders again").assertExists()
    }

    @Test fun duplicateRamsIdsDoNotCrash() {
        rule.setContent { HealthSafetyContent(PageState.Ready(doubled), "projects", "rams", onTab = {}, onBack = {}, onOpenFile = {}) }
        rule.onAllNodesWithText("Roof RAMS").assertCountEquals(2)
    }

    @Test fun duplicateOtherIdsDoNotCrash() {
        rule.setContent { HealthSafetyContent(PageState.Ready(doubled), "projects", "other", onTab = {}, onBack = {}, onOpenFile = {}) }
        rule.onAllNodesWithText("COSHH").assertCountEquals(2)
    }
}
