package us.projectplanner.android.ui.site

import us.projectplanner.android.data.NotRead
import androidx.activity.ComponentActivity
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.SiteJob
import us.projectplanner.android.data.VariationJob
import us.projectplanner.android.data.VariationTracker
import us.projectplanner.android.data.VariationTrackerBase
import us.projectplanner.android.data.VariationTrackerLabels
import us.projectplanner.android.data.VariationTrackerRow
import us.projectplanner.android.data.VariationsPage
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.ui.OnPhone
import us.projectplanner.android.ui.PhoneCondition
import us.projectplanner.android.ui.SmallPhoneSize
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextMatchesIosLimit
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.keepKeyboardDown
import us.projectplanner.android.ui.setContentWithoutKeyboard
import us.projectplanner.android.ui.showUnderEachCondition

/** The variation Tracker page (A52, iOS `VariationTrackerView`): the rows, ↑ ↓, drag, Change number, Reopen and Unlock order. */
@RunWith(AndroidJUnit4::class)
class VariationTrackerContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Before fun noKeyboard() = rule.keepKeyboardDown()

    private val pinnedText = "VO-001 is submitted and locked. Submitted and closed variations keep their numbers. They cannot be moved. To move it, reopen it: change its status back to Open."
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
        count = 3, hours = "7.5", materials = 2, evidence = 1,
        lockedMessage = lockedMessage, unlockLabel = "Unlock order", numberNote = note,
        base = VariationTrackerBase(VariationJob("p1", "projects", "P1 · High Street"), emptyList(), JsonObject(emptyMap()), managesJob = true),
        labels = VariationTrackerLabels("Reopen", "Change number", "Use it again"),
    )

    /** The order can be changed: v2, v3 and v5 are open, v1 and v4 keep their places. */
    private val movable = tracker.copy(
        orderLocked = false, lockedByName = "", lockedOn = "",
        rows = listOf(
            tracker.rows[0], tracker.rows[1],
            VariationTrackerRow("v3", "VO-003", pinned = false, status = "open", heading = "Paint the hall", pinnedText = null),
            tracker.rows[2],
            VariationTrackerRow("v5", "VO-005", pinned = false, status = "open", heading = "Handrail to the rear stair and the landing", pinnedText = null),
        ),
    )

    private fun page(t: VariationTracker? = tracker) = PageState.Ready(
        VariationsPage(
            job = SiteJob("p1", "projects", "P1", "High Street"), allowed = true, trackerEnabled = true,
            variations = emptyList(), openCount = 1, hours = "7.5", cost = null, tracker = t,
        ),
    )

    private val dragWords = "Drag an open variation to change the order. The numbers follow; Submitted and Closed keep theirs."

    private val unlocks = mutableListOf<Unit>()
    private val pinned = mutableListOf<Pair<String, Boolean>>()
    private val moved = mutableListOf<Pair<String, Int>>()
    private val dropped = mutableListOf<Pair<String, Int>>()
    private val numbers = mutableListOf<String>()
    private val reopened = mutableListOf<String>()
    private var dismissed = 0

    private fun content(
        state: PageState<VariationsPage> = page(),
        gate: ActionGate? = ActionGate.Enabled,
        busy: Boolean = false,
        message: TrackerMessage? = null,
        moving: List<VariationTrackerRow>? = null,
    ) = @androidx.compose.runtime.Composable {
        VariationTrackerContent(
            state, gate, busy, message,
            onBack = {}, moving = moving,
            calls = VariationTrackerCalls(
                onUnlock = { unlocks += Unit }, onPinned = { row, mayReopen -> pinned += row.id to mayReopen }, onDismiss = { dismissed++ }, onReopen = { reopened += it.id },
                onMoveBy = { id, by -> moved += id to by }, onMoveTo = { id, place -> dropped += id to place }, onNumber = { numbers += it.id },
            ),
        )
    }

    /** Row 1783: not read is not "The tracker is off for this job." */
    @Test fun aTrackerThatWasNotReadIsNotOff() {
        var state by mutableStateOf(page(null).let { it.copy(value = it.value.copy(trackerUnread = NotRead.FAILED)) })
        rule.setContent { content(state)() }
        rule.onNodeWithTag("variationTracker.notRead").assertIsDisplayed()
        rule.onNodeWithTag("variationTracker.off").assertDoesNotExist()
        state = page(null)
        rule.waitForIdle()
        rule.onNodeWithTag("variationTracker.off").assertIsDisplayed()
    }

    /** Row 1783: while the settings have not come the rows stand, and the page says why none can be moved. */
    @Test fun aTrackerStillWaitedForSaysSoAndMovesNothing() {
        var state by mutableStateOf(page(movable))
        rule.setContent { content(state)() }
        rule.onNodeWithTag("variationTracker.info").assertTextEquals(dragWords)
        val arrows = rule.onAllNodes(hasContentDescription("Move ", substring = true) and isEnabled())
        assertTrue("the open rows can be moved once it is read", arrows.fetchSemanticsNodes().isNotEmpty())
        state = page(movable.copy(base = null)).let { it.copy(value = it.value.copy(trackerUnread = NotRead.WAITING), offline = true) }
        rule.waitForIdle()
        rule.onNodeWithTag("variationTracker.loading").assertExists()
        rule.onNodeWithTag("variationTracker.info").assertDoesNotExist()
        rule.onNodeWithTag("variationTracker.rows").assertExists()
        arrows.assertCountEquals(0)
    }

    /** Row 1783: Change number was open while the settings are read again: Save waits, it does not do nothing. */
    @Test fun saveOfANewNumberWaitsForTheTrackersSettings() {
        var canSave by mutableStateOf(false)
        var saved = 0
        rule.setContent { VariationNumberBody(NumberChangeUi(tracker.rows[1], "VO-9"), tracker.labels, {}, {}, { saved++ }, canSave) }
        rule.onNodeWithTag("variationNumberChange.save").assertIsNotEnabled()
        rule.onNodeWithTag("variationNumberChange.field").performClick().performImeAction()
        assertEquals("the keyboard's Done", 0, saved)
        canSave = true
        rule.waitForIdle()
        rule.onNodeWithTag("variationNumberChange.field").performImeAction()
        assertEquals("the keyboard's Done", 1, saved)
        rule.onNodeWithTag("variationNumberChange.save").assertIsEnabled().performClick()
        assertEquals(2, saved)
    }

    /** Row 1783: "Use it again" waits for the settings too. */
    @Test fun useItAgainWaitsForTheTrackersSettings() {
        rule.setContent { VariationReuseDialog("Use VO-009 again for this variation?", movable.labels, onUse = {}, onKeep = {}, canUse = false) }
        rule.onNodeWithTag("variationNumberChange.useAgain").assertIsNotEnabled()
        rule.onNodeWithTag("variationNumberChange.keep").assertIsEnabled()
    }

    @Test fun theTrackerShowsTheRulebooksOrderNumbersAndLock() {
        rule.setContent(content())
        rule.onNodeWithText("P1 · High Street", substring = true, ignoreCase = true).assertExists()
        rule.onNodeWithText("7.5 hrs · 2 materials · 1 evidence").assertExists()
        rule.onNodeWithText(dragWords).assertExists()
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
        val readOnly = movable.copy(canReorder = false, base = null, orderLocked = true, rows = tracker.rows.map { it.copy(pinnedText = null) })
        rule.setContent(content(page(readOnly)))
        rule.onNodeWithText("Admins and this job's managers change the order of the variations.").assertExists()
        rule.onNodeWithTag("variationTracker.numberNote").assertDoesNotExist()
        rule.onNodeWithTag("variationTracker.locked").assertExists()
        rule.onNodeWithTag("variationTracker.unlockOrder").assertDoesNotExist()
        rule.onNodeWithTag("variationTracker.row.v1").performClick()
        rule.onNodeWithTag("variationTracker.row.v2").performClick()
        assertTrue(pinned.isEmpty() && numbers.isEmpty())
        rule.onNodeWithTag("variationTracker.up.v3").assertDoesNotExist()
    }

    @Test fun oneMaterialIsNotOneMaterials() {
        rule.setContent(content(state = page(movable.copy(hours = "2.25", materials = 1))))
        rule.onNodeWithText("2.25 hrs · 1 material · 1 evidence").assertExists()
    }

    /** iOS's three lines before a row that can be dragged, and its `%g` hours. */
    @Test fun onlyARowThatCanMoveHasTheHandle() {
        rule.setContent(content(state = page(movable.copy(hours = "2.25"))))
        rule.onNodeWithText("2.25 hrs · 2 materials · 1 evidence").assertExists()
        rule.onNodeWithTag("variationTracker.page").performScrollToNode(hasTestTag("variationTracker.row.v2"))
        rule.onNodeWithTag("variationTracker.handle.v2", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("variationTracker.handle.v1", useUnmergedTree = true).assertDoesNotExist()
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
        // The order is locked here: the words alone, and no open row takes a new number.
        assertEquals(listOf("v1" to false), pinned)
        assertTrue(numbers.isEmpty())
        rule.onNodeWithTag("variationTracker.up.v2").assertDoesNotExist()
    }

    /** Lazy items below the screen are composed before they are placed: scroll the list to each one first. */
    private fun reach(tag: String): SemanticsNodeInteraction {
        rule.onNodeWithTag("variationTracker.page").performScrollToNode(hasTestTag(tag))
        return rule.onNodeWithTag(tag).performScrollTo()
    }

    @Test fun theArrowsMoveOnlyOpenVariations() {
        rule.setContent(content(page(movable)))
        rule.onNodeWithTag("variationTracker.tapNote").assertExists()
        reach("variationTracker.up.v2").assertIsNotEnabled()
        reach("variationTracker.down.v5").assertIsNotEnabled()
        for (pinned in listOf("v1", "v4")) rule.onNodeWithTag("variationTracker.up.$pinned").assertDoesNotExist()
        rule.onNodeWithContentDescription("Move VO-003 up").performScrollTo().performClick()
        rule.onNodeWithContentDescription("Move VO-003 down").performScrollTo().performClick()
        assertEquals(listOf("v3" to -1, "v3" to 1), moved)
        assertTrue("the row itself was not tapped", numbers.isEmpty())
    }

    @Test fun aLongPressAndDragDropsAnOpenVariationAmongTheOpenOnes() {
        rule.setContent(content(page(movable)))
        reach("variationTracker.row.v5")
        val from = rule.onNodeWithTag("variationTracker.row.v5").fetchSemanticsNode().boundsInRoot
        val to = rule.onNodeWithTag("variationTracker.row.v3").fetchSemanticsNode().boundsInRoot
        rule.onNodeWithTag("variationTracker.row.v5").performTouchInput {
            down(Offset(from.width / 4, from.height / 2))
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            moveBy(Offset(0f, -10f))
            moveBy(Offset(0f, to.center.y - from.center.y - 5f))
            up()
        }
        // Above v3 and below v2, past the closed one in between.
        assertEquals(listOf("v5" to 1), dropped)
        assertTrue("a drag is not a tap", numbers.isEmpty())
    }

    @Test fun aDragOnALongTrackerCountsTheRowsBelowTheScreenAsBelow() {
        val many = (1..30).map { VariationTrackerRow("n$it", "VO-0" + "$it".padStart(2, '0'), pinned = false, status = "open", heading = "Work $it", pinnedText = null) }
        rule.setContent(content(page(movable.copy(rows = many, count = 30))))
        reach("variationTracker.row.n3")
        val height = rule.onNodeWithTag("variationTracker.row.n1").fetchSemanticsNode().size.height
        rule.onNodeWithTag("variationTracker.row.n3").performTouchInput {
            down(Offset(width / 4f, height / 2f))
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            moveBy(Offset(0f, -10f))
            moveBy(Offset(0f, -1.25f * height))
            up()
        }
        assertEquals(listOf("n3" to 1), dropped)
    }

    /** A long press that stays still near the edge offers Change number and scrolls nothing; one that scrolled is a drag, also with the finger back where it went down. */
    @Test fun aDragThatScrolledIsNeverTakenForAHold() {
        val many = (1..30).map { VariationTrackerRow("n$it", "VO-0" + "$it".padStart(2, '0'), pinned = false, status = "open", heading = "Work $it", pinnedText = null) }
        rule.setContent(content(page(movable.copy(rows = many, count = 30))))
        reach("variationTracker.row.n3")
        val page = rule.onNodeWithTag("variationTracker.page").fetchSemanticsNode().boundsInRoot
        fun top(id: String) = rule.onNodeWithTag("variationTracker.row.$id").fetchSemanticsNode().positionInRoot.y
        val low = many.map { it.id }.last { id -> rule.onNodeWithTag("variationTracker.row.$id").fetchSemanticsNode().let { it.positionInRoot.y + it.size.height <= page.bottom } }
        val before = top("n3")
        // From the row's middle to just above the bottom.
        val down = rule.onNodeWithTag("variationTracker.row.$low").fetchSemanticsNode().let { page.bottom - 4f - it.positionInRoot.y - it.size.height / 2f }
        fun press(nudge: Float) {
            rule.onNodeWithTag("variationTracker.row.$low").performTouchInput {
                down(Offset(width / 4f, height / 2f))
                advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
                moveBy(Offset(0f, 1f))
                if (nudge > 0f) moveBy(Offset(0f, nudge))
            }
        }
        press(nudge = 0f)
        assertEquals("a finger that stays still scrolls nothing", before, top("n3"), 1f)
        rule.onNodeWithTag("variationTracker.row.$low").performTouchInput { up() }
        rule.onNodeWithTag("variationTracker.changeNumber.$low").performClick()
        assertTrue(dropped.isEmpty())
        rule.mainClock.autoAdvance = false
        press(nudge = down)
        // The page hears of the drag first, then the clock runs.
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(1_500)
        assertTrue("it scrolled", top("n3") < before - down)
        rule.onNodeWithTag("variationTracker.row.$low").performTouchInput {
            moveBy(Offset(0f, -down))
            up()
        }
        rule.mainClock.advanceTimeBy(500)
        rule.mainClock.autoAdvance = true
        rule.onNodeWithTag("variationTracker.changeNumber.$low").assertDoesNotExist()
        assertEquals(low, dropped.single().first)
        assertTrue("further down than it was", dropped.single().second > many.indexOfFirst { it.id == low })
    }

    /** Known issue #1103: held near the bottom the list scrolls on, and the row can be dropped on a place that was not on the screen; back up the same way. */
    @Test fun aRowHeldNearTheEdgeScrollsTheList() {
        val many = (1..30).map { VariationTrackerRow("n$it", "VO-0" + "$it".padStart(2, '0'), pinned = false, status = "open", heading = "Work $it", pinnedText = null) }
        rule.setContent(content(page(movable.copy(rows = many, count = 30))))
        reach("variationTracker.row.n3")
        fun hold(id: String, toBottom: Boolean) {
            val row = rule.onNodeWithTag("variationTracker.row.$id").fetchSemanticsNode().boundsInRoot
            val page = rule.onNodeWithTag("variationTracker.page").fetchSemanticsNode().boundsInRoot
            rule.mainClock.autoAdvance = false
            rule.onNodeWithTag("variationTracker.row.$id").performTouchInput {
                down(Offset(width / 4f, height / 2f))
                advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
                moveBy(Offset(0f, if (toBottom) 10f else -10f))
                moveBy(Offset(0f, (if (toBottom) page.bottom - 4f else page.top + 4f) - row.center.y))
            }
            rule.mainClock.advanceTimeBy(15_000)
            rule.mainClock.autoAdvance = true
        }
        hold("n3", toBottom = true)
        rule.onNodeWithTag("variationTracker.row.n30").assertIsDisplayed()
        rule.onNodeWithTag("variationTracker.row.n3").performTouchInput { up() }
        assertEquals("to the end, past what was in sight", listOf("n3" to 29), dropped)
        hold("n29", toBottom = false)
        rule.onNodeWithTag("variationTracker.row.n1").assertIsDisplayed()
        rule.onNodeWithTag("variationTracker.row.n29").performTouchInput { up() }
        assertEquals("and to the start", "n29" to 0, dropped.last())
    }

    /** Known issue #901 (1), iOS `.contextMenu`: a long press offers Change number; a tap does nothing on an open row. */
    @Test fun aLongPressOffersChangeNumber() {
        rule.setContent(content(page(movable)))
        reach("variationTracker.row.v3").performTouchInput { click(Offset(width / 4f, height / 2f)) }
        rule.onNodeWithTag("variationTracker.changeNumber.v3").assertDoesNotExist()
        assertTrue(numbers.isEmpty())
        reach("variationTracker.row.v3").performTouchInput { longClick(Offset(width / 4f, height / 2f)) }
        rule.onNodeWithTag("variationTracker.changeNumber.v3").assertTextEquals("Change number").performClick()
        rule.onNodeWithTag("variationTracker.changeNumber.v3").assertDoesNotExist()
        assertTrue("nothing was dropped", dropped.isEmpty())
        reach("variationTracker.row.v1").performClick()
        assertEquals(listOf("v3"), numbers)
        assertEquals("Reopen may be offered", listOf("v1" to true), pinned)
    }

    /** iOS's row: the number, the heading and the status beside each other; under each other where the text or the phone needs it. */
    @Test fun aRowIsOneLineOnAnOrdinaryPhone() {
        var small by mutableStateOf(false)
        rule.setContent { OnPhone(1f, dark = false, size = if (small) SmallPhoneSize else DpSize(411.dp, 800.dp), content(page(movable))) }
        fun middle(part: String) = rule.onNodeWithTag("variationTracker.$part.v5", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        reach("variationTracker.row.v5")
        assertEquals(middle("number").center.y, middle("heading").center.y, 3f)
        assertTrue(middle("heading").right <= middle("status").left)
        rule.onNodeWithTag("variationTracker.heading.v5", useUnmergedTree = true).assertTextMatchesIosLimit(lines = 1, ellipsis = true)
        small = true
        reach("variationTracker.row.v5")
        assertTrue(middle("heading").top >= middle("number").bottom)
    }

    @Test fun whileAChangeSavesItsOrderShowsAndNothingElseStarts() {
        val moving = listOf(movable.rows[0], movable.rows[2].copy(number = "VO-002"), movable.rows[1].copy(number = "VO-003"), movable.rows[3], movable.rows[4])
        rule.setContent(content(page(movable), busy = true, moving = moving))
        reach("variationTracker.up.v2").assertIsNotEnabled()
        rule.onNodeWithTag("variationTracker.number.v3", useUnmergedTree = true).assertTextEquals("VO-002")
        rule.onNodeWithTag("variationTracker.number.v2", useUnmergedTree = true).assertTextEquals("VO-003")
        reach("variationTracker.row.v3").performTouchInput { click(Offset(width / 4f, height / 2f)) }
        assertTrue(numbers.isEmpty())
    }

    @Test fun offlineNothingMoves() {
        rule.setContent(content(page(movable), gate = ActionGate.Disabled("Connect to the internet to change this")))
        rule.onNodeWithText("Connect to the internet to change this").assertExists()
        rule.onNodeWithTag("variationTracker.up.v3").assertDoesNotExist()
        rule.onNodeWithTag("variationTracker.tapNote").assertDoesNotExist()
        reach("variationTracker.row.v1").performClick()
        assertEquals(listOf("v1" to false), pinned)
    }

    @Test fun reopenIsBesideThePinnedWords() {
        rule.setContent(content(page(movable), message = TrackerMessage(pinnedText, TrackerMessage.Tone.Locked, reopen = movable.rows[0])))
        reach("variationTracker.message.reopen").assertIsEnabled().performClick()
        assertEquals(listOf("v1"), reopened)
    }

    @Test fun aMessageWithoutARowToReopenHasNoReopen() {
        rule.setContent(content(page(movable), message = TrackerMessage("Order saved. No numbers changed.", TrackerMessage.Tone.Ok)))
        rule.onNodeWithTag("variationTracker.message.reopen").assertDoesNotExist()
    }

    // MARK: - Change number

    private val saves = mutableListOf<Boolean>()
    private var typed = ""

    @OptIn(ExperimentalMaterial3Api::class)
    private fun number(ui: NumberChangeUi) = @androidx.compose.runtime.Composable {
        // As in the sheet, whose window a screen test cannot draw into.
        Surface(color = BottomSheetDefaults.ContainerColor) {
            VariationNumberBody(ui, movable.labels, onType = { typed = it }, onCancel = { dismissed++ }, onSave = { saves += it })
        }
    }

    @Test fun theNumberIsTypedOverAndSaved() {
        rule.setContentWithoutKeyboard(number(NumberChangeUi(movable.rows[1], typed = "VO-002")))
        rule.onNodeWithTag("variationNumberChange.title").assertTextEquals("Change number")
        rule.onNodeWithTag("variationNumberChange.field").performTextReplacement("9")
        assertEquals("9", typed)
        rule.onNodeWithTag("variationNumberChange.error").assertDoesNotExist()
        rule.onNodeWithTag("variationNumberChange.save").performClick()
        rule.onNodeWithTag("variationNumberChange.cancel").performClick()
        assertEquals(listOf(false) to 1, saves to dismissed)
    }

    /** TalkBack says the number in the box after what the box is for. */
    @Test fun theNumberIsSaidWithItsLabel() {
        rule.setContent(number(NumberChangeUi(movable.rows[1], typed = "VO-002")))
        rule.onNodeWithTag("variationNumberChange.field").assertContentDescriptionEquals("Change number, VO-002")
    }

    @Test fun whileTheNumberSavesTheSheetWaits() {
        rule.setContent(number(NumberChangeUi(movable.rows[1], typed = "9", saving = true)))
        for (control in listOf("field", "save", "cancel")) rule.onNodeWithTag("variationNumberChange.$control").assertIsNotEnabled()
    }

    @Test fun usingANumberAgainIsAQuestion() {
        var kept = 0
        rule.setContent { VariationReuseDialog("Use VO-009 again for this variation?", movable.labels, onUse = { saves += true }, onKeep = { kept++ }) }
        rule.onNodeWithText("Use VO-009 again for this variation?").assertIsDisplayed()
        rule.onNodeWithText("Use it again").performClick()
        rule.onNodeWithTag("variationNumberChange.keep").performClick()
        assertEquals(listOf(true) to 1, saves to kept)
    }

    @Test fun changeNumberIsUsableUnderEachCondition() {
        val refused = TrackerMessage("VO-001 is already used on this job. Pick another number.", TrackerMessage.Tone.Warn)
        rule.showUnderEachCondition(content = number(NumberChangeUi(movable.rows[1], typed = "1", error = refused))) { _ ->
            for (tag in listOf("title", "error")) rule.onNodeWithTag("variationNumberChange.$tag").performScrollTo().assertUsable().assertTextNotCut()
            for (tag in listOf("cancel", "save", "field")) rule.onNodeWithTag("variationNumberChange.$tag").performScrollTo().assertUsable()
        }
    }

    @Test fun movingIsUsableUnderEachCondition() {
        rule.showUnderEachCondition(content = content(page(movable), message = TrackerMessage(pinnedText, TrackerMessage.Tone.Locked, reopen = movable.rows[0]))) { _ ->
            reach("variationTracker.tapNote").assertUsable().assertTextNotCut()
            reach("variationTracker.message.reopen").assertUsable()
            movable.rows.forEach { row ->
                reach("variationTracker.row.${row.id}").assertUsable()
                rule.onNodeWithTag("variationTracker.number.${row.id}", useUnmergedTree = true).assertTextNotCut()
                if (!row.pinned) for (arrow in listOf("up", "down")) reach("variationTracker.$arrow.${row.id}").assertUsable()
            }
        }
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
        rule.setContent(content(page(tracker.copy(jobLoaded = false, canReorder = false, base = null))))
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
