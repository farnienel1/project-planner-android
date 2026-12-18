package us.projectplanner.android.ui.site

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.SiteJob
import us.projectplanner.android.data.VariationTracker
import us.projectplanner.android.data.VariationTrackerRow
import us.projectplanner.android.data.VariationsPage
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.ui.PhoneCondition
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.showUnderEachCondition

/** The variation Tracker page (A52, iOS `VariationTrackerView`): its read side and Unlock order. */
@RunWith(AndroidJUnit4::class)
class VariationTrackerContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val pinnedText = "VO-001 is submitted and locked. Submitted and closed variations keep their numbers. They cannot be moved."
    private val lockedMessage = "The order is locked. Unlock it in the tracker to move or renumber variations."
    private val note = "New variations and drags never reuse a number, and the others do not close a gap. An admin or the job's manager can give an open variation any number no live variation has, and is asked first if another variation had that number before."

    private val tracker = VariationTracker(
        jobLoaded = true,
        canReorder = true,
        orderLocked = true,
        lockedByName = "Sam Site",
        lockedOn = "15 Nov 2026",
        rows = listOf(
            VariationTrackerRow("v1", "VO-001", pinned = true, status = "submitted", heading = "Extra socket", pinnedText = pinnedText),
            VariationTrackerRow("v2", "VO-002", pinned = false, status = "open", heading = "", pinnedText = null),
            VariationTrackerRow("v4", "VO-004", pinned = true, status = "closed", heading = "Skip", pinnedText = "VO-004 is closed and locked."),
        ),
        count = 3, hours = 7.5, materials = 2, evidence = 1,
        lockedMessage = lockedMessage, unlockLabel = "Unlock order", numberNote = note,
    )

    private fun page(t: VariationTracker? = tracker) = PageState.Ready(
        VariationsPage(
            job = SiteJob("p1", "projects", "P1", "High Street"), allowed = true, trackerEnabled = true,
            variations = emptyList(), openCount = 1, hours = 7.5, cost = null, tracker = t,
        ),
    )

    private val unlocks = mutableListOf<Unit>()
    private val pinned = mutableListOf<String>()
    private var dismissed = 0

    private fun content(
        state: PageState<VariationsPage> = page(),
        gate: ActionGate? = ActionGate.Enabled,
        busy: Boolean = false,
        message: TrackerMessage? = null,
    ) = @androidx.compose.runtime.Composable {
        VariationTrackerContent(
            state, gate, busy, message,
            onBack = {}, onUnlock = { unlocks += Unit }, onPinned = { pinned += it.id }, onDismiss = { dismissed++ },
        )
    }

    @Test fun theTrackerShowsTheRulebooksOrderNumbersAndLock() {
        rule.setContent(content())
        rule.onNodeWithText("P1 · High Street", substring = true, ignoreCase = true).assertExists()
        rule.onNodeWithText("7.5 hrs · 2 materials · 1 evidence").assertExists()
        rule.onNodeWithText("Read-only tracker. The order and numbering can be managed on the web app.").assertExists()
        rule.onNodeWithTag("variationTracker.numberNote").assertExists()
        rule.onNodeWithText("Locked by Sam Site · 15 Nov 2026. $lockedMessage").assertExists()
        rule.onNodeWithTag("variationTracker.number.v1", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("Untitled").assertExists()
        rule.onNodeWithTag("variationTracker.pin.v1", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("variationTracker.pin.v2", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun unlockOrderCallsTheWriteOnce() {
        rule.setContent(content())
        rule.onNodeWithTag("variationTracker.unlockOrder").assertIsEnabled().performClick()
        assertEquals(1, unlocks.size)
    }

    @Test fun offlineUnlockIsGreyedWithTheRulebooksWords() {
        rule.setContent(content(gate = ActionGate.Disabled("Connect to the internet to change this")))
        rule.onNodeWithText("Connect to the internet to change this").assertExists()
        rule.onNodeWithTag("variationTracker.unlockOrder").assertIsNotEnabled().performClick()
        assertTrue(unlocks.isEmpty())
    }

    @Test fun whileUnlockingTheButtonWaits() {
        rule.setContent(content(busy = true))
        rule.onNodeWithTag("variationTracker.unlockOrder").assertIsNotEnabled()
    }

    @Test fun withoutAGateAnswerUnlockIsNotOffered() {
        rule.setContent(content(gate = ActionGate.RulesUnavailable))
        rule.onNodeWithTag("variationTracker.unlockOrder").assertDoesNotExist()
    }

    @Test fun someoneWhoMayNotReorderSeesItReadOnly() {
        val readOnly = tracker.copy(canReorder = false, rows = tracker.rows.map { it.copy(pinnedText = null) })
        rule.setContent(content(page(readOnly)))
        rule.onNodeWithText("Admins and this job's managers change the order of the variations.").assertExists()
        rule.onNodeWithTag("variationTracker.numberNote").assertDoesNotExist()
        rule.onNodeWithTag("variationTracker.locked").assertExists()
        rule.onNodeWithTag("variationTracker.unlockOrder").assertDoesNotExist()
        rule.onNodeWithTag("variationTracker.row.v1").performClick()
        assertTrue(pinned.isEmpty())
    }

    @Test fun anUnlockedOrderHasNoLockLine() {
        rule.setContent(content(page(tracker.copy(orderLocked = false, lockedByName = "", lockedOn = ""))))
        rule.onNodeWithTag("variationTracker.locked").assertDoesNotExist()
        rule.onNodeWithTag("variationTracker.unlockOrder").assertDoesNotExist()
    }

    @Test fun tappingAPinnedRowAsksForItsWords() {
        rule.setContent(content())
        rule.onNodeWithTag("variationTracker.row.v1").performClick()
        rule.onNodeWithTag("variationTracker.row.v2").performClick()
        assertEquals(listOf("v1"), pinned)
    }

    @Test fun theBannerShowsTheMessageAndCloses() {
        rule.setContent(content(message = TrackerMessage("Order unlocked. You can drag open variations again.", TrackerMessage.Tone.Ok)))
        rule.onNodeWithText("Order unlocked. You can drag open variations again.").assertIsDisplayed()
        rule.onNodeWithContentDescription("Dismiss").performClick()
        assertEquals(1, dismissed)
    }

    @Test fun noRulesInTheBannerSaysSo() {
        rule.setContent(content(message = TrackerMessage(null, TrackerMessage.Tone.Warn)))
        rule.onNodeWithText("Couldn't load the rules — try again").assertExists()
    }

    @Test fun withoutTheJobTheTrackerSaysItIsReadOnly() {
        rule.setContent(content(page(tracker.copy(jobLoaded = false, canReorder = false))))
        rule.onNodeWithText("Read-only tracker. The order and numbering can be managed on the web app.").assertExists()
    }

    @Test fun aTrackerTurnedOffMeanwhileSaysSo() {
        rule.setContent(content(page(null)))
        rule.onNodeWithTag("variationTracker.off").assertIsDisplayed()
        rule.onNodeWithTag("variationTracker.notAllowed").assertDoesNotExist()
    }

    @Test fun anUnlockRefusedWithoutWordsSaysItWasNotDone() {
        rule.setContent(content(message = TrackerMessage(null, TrackerMessage.Tone.Warn, TrackerMessage.Fallback.NotSaved)))
        rule.onNodeWithText("The order was not unlocked. Try again.").assertExists()
    }

    @Test fun noRulesSaysSo() {
        rule.setContent(content(state = PageState.RulesUnavailable))
        rule.onNodeWithText("Couldn't load the rules — try again").assertIsDisplayed()
    }

    @Test fun theTrackerIsUsableUnderEachCondition() {
        rule.showUnderEachCondition(content = content(message = TrackerMessage(pinnedText, TrackerMessage.Tone.Locked))) { condition ->
            // Before any scroll, at normal size where the whole card is on screen: it stands out from the page in dark mode.
            if (condition == PhoneCondition.Dark) {
                rule.onNodeWithTag("variationTracker.infoCard").assertStandsOutInDark()
            }
            // Lazy items below the screen are composed before they are placed: scroll the list to each one first.
            fun reach(tag: String) = rule.onNodeWithTag("variationTracker.page").performScrollToNode(hasTestTag(tag))
            listOf("variationTracker.info", "variationTracker.numberNote", "variationTracker.locked", "variationTracker.message.text").forEach {
                reach(it)
                rule.onNodeWithTag(it).assertUsable().assertTextNotCut()
            }
            reach("variationTracker.unlockOrder")
            rule.onNodeWithTag("variationTracker.unlockOrder").assertUsable()
            reach("variationTracker.message.dismiss")
            rule.onNodeWithTag("variationTracker.message.dismiss").assertUsable()
            tracker.rows.forEach { row ->
                reach("variationTracker.row.${row.id}")
                rule.onNodeWithTag("variationTracker.row.${row.id}").assertUsable()
                rule.onNodeWithTag("variationTracker.number.${row.id}", useUnmergedTree = true).assertTextNotCut()
            }
        }
    }
}
