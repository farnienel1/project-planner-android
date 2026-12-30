package us.projectplanner.android.ui.deadlines

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.DeadlinePerson
import us.projectplanner.android.data.DeadlineSave
import us.projectplanner.android.rulebook.DeadlineListChoices
import us.projectplanner.android.ui.AppEnded
import us.projectplanner.android.ui.AskedKeyboard
import us.projectplanner.android.ui.OnPhone
import us.projectplanner.android.ui.SmallPhoneSize
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextMatchesIosLimit
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.dates.OrgCalendarForTests
import us.projectplanner.android.ui.dates.WithOrgCalendar
import us.projectplanner.android.ui.dates.assertCalendarFits
import us.projectplanner.android.ui.dates.waitForDayGrid
import us.projectplanner.android.ui.keepKeyboardDown
import us.projectplanner.android.ui.setContentWithoutKeyboard
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.stillAfter
import us.projectplanner.android.ui.tapOnceStillAfter
import us.projectplanner.android.ui.textOf
import kotlin.math.roundToInt

/** Changing deadlines on screen (parity A43): the list's tools, the page's buttons, the form, Reschedule and the alert. */
@RunWith(AndroidJUnit4::class)
class DeadlineChangeScreensTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Before fun noKeyboard() = rule.keepKeyboardDown()

    private val open = DeadlineCardUi(
        id = "d1", title = "1st fix", statusLabel = "Behind pace", tone = "amber", group = "thisWeek", dueText = "Due in 2 days", pill = "2d", progressPercent = 25, paceText = "25% · expected 95%",
        dueDay = "Thu 10 Dec 2026", startDay = "", movedNote = "", critical = true, location = null, trade = "Electrical", responsible = listOf("Al Op"), company = null, reminderDays = null, scope = null, expectedPercent = 95,
    )
    private val events = mutableListOf<String>()

    private fun actions(gate: DeadlineGate? = DeadlineGate(null), busy: Boolean = false) = DeadlineDetailActions(
        gate, busy, onEdit = { events += "edit" }, onReschedule = { events += "reschedule" }, onProgress = { events += "progress $it" }, onComplete = { events += "complete" }, onReopen = { events += "reopen" },
    )

    private fun page(card: DeadlineCardUi = open, canManage: Boolean = true) = DeadlineSample.ready(DeadlineSample.list(emptyList()), all = listOf(card), canManage = canManage)
    private val oneGroup = listOf(DeadlineSample.group("thisWeek", "This week", DeadlineSample.card))

    // MARK: - The list

    @Test fun onlyWhoMayChangeDeadlinesIsOfferedTo() {
        var manages by mutableStateOf(false)
        rule.setContent { DeadlinesContent(DeadlineSample.ready(DeadlineSample.list(oneGroup), canManage = manages), {}, {}, { events += "open $it" }, onAdd = { events += "add" }) }
        rule.onNodeWithTag("deadlines.row.d1").assertExists()
        rule.onNodeWithTag("deadlines.add").assertDoesNotExist()
        rule.onNodeWithTag("deadlines.row.d1.update", useUnmergedTree = true).assertDoesNotExist()
        manages = true
        rule.onNodeWithTag("deadlines.add").performClick()
        rule.onNodeWithTag("deadlines.page").performScrollToNode(hasTestTag("deadlines.row.d1"))
        rule.onNodeWithTag("deadlines.row.d1.update", useUnmergedTree = true).performClick()
        assertEquals(listOf("add", "open d1"), events)
    }

    @Test fun completedHidesAndShows() {
        val groups = oneGroup + DeadlineSample.group("completed", "Completed", DeadlineSample.finished, canCollapse = true)
        rule.setContent { DeadlinesContent(DeadlineSample.ready(DeadlineSample.list(groups)), {}, {}, {}) }
        rule.onNodeWithTag("deadlines.group.thisWeek.toggle").assertDoesNotExist()
        rule.onNodeWithTag("deadlines.page").performScrollToNode(hasTestTag("deadlines.row.d4"))
        rule.onNodeWithTag("deadlines.row.d4.due", useUnmergedTree = true).assertTextEquals("Met on time · Wed 9 Dec")
        rule.onNodeWithTag("deadlines.page").performScrollToNode(hasTestTag("deadlines.group.completed"))
        rule.onNodeWithText("Hide").performClick()
        rule.onNodeWithTag("deadlines.row.d4").assertDoesNotExist()
        rule.onNodeWithText("Show").performClick()
        rule.onNodeWithTag("deadlines.page").performScrollToNode(hasTestTag("deadlines.row.d4"))
        rule.onNodeWithTag("deadlines.row.d4").assertExists()
    }

    @Test fun searchGroupingAndTabsAskTheRulebookAgain() {
        val asked = mutableListOf<DeadlineListChoices>()
        rule.setContentWithoutKeyboard { DeadlinesContent(DeadlineSample.ready(DeadlineSample.list(oneGroup)), {}, { asked += it }, {}) }
        rule.onNodeWithTag("deadlines.search").performTextReplacement("roof")
        rule.onNodeWithTag("deadlines.tab.overdue").performClick()
        rule.onNodeWithTag("deadlines.grouping").performClick()
        rule.onNodeWithTag("deadlines.grouping.trade").performClick()
        assertEquals("roof", asked[0].search)
        assertEquals("what is typed goes with the tab", "roof" to "overdue", asked[1].search to asked[1].tab)
        assertEquals("trade", asked[2].grouping)
    }

    @Test fun theEmptyCardsButtonIsTheRulebooks() {
        var empty by mutableStateOf(DeadlineEmptyUi("No deadlines yet", "Add the key dates.", "add", "Add deadline"))
        val asked = mutableListOf<DeadlineListChoices>()
        val chosen = DeadlineSample.none.copy(tab = "overdue", trade = "Joinery")
        rule.setContent { DeadlinesContent(DeadlineSample.ready(DeadlineSample.list(emptyList(), empty, chosen, active = true), canManage = true), {}, { asked += it }, {}, onAdd = { events += "add" }) }
        rule.onNodeWithTag("deadlines.empty.action").performScrollTo().performClick()
        assertEquals(listOf("add"), events)
        empty = DeadlineEmptyUi("No deadlines match these filters", "Change or clear the filters to see more.", "clearFilters", "Clear filters")
        rule.onNodeWithText("Clear filters").performScrollTo().performClick()
        assertEquals(listOf(DeadlineSample.none.copy(tab = "overdue")), asked)
    }

    @Test fun theFilterSheetOffersWhatTheAnswerDoes() {
        val asked = mutableListOf<DeadlineListChoices>()
        var filters by mutableStateOf(DeadlineSample.list(oneGroup, active = true, choices = DeadlineSample.none.copy(trade = "Gone trade")).filters)
        rule.setContent { DeadlineFilterContent(filters, DeadlineSample.words, { asked += it }) { events += "done" } }
        // A choice no deadline has any more is still shown as chosen.
        rule.onNodeWithTag("deadlineFilter.trade.value", useUnmergedTree = true).assertTextEquals("Gone trade")
        rule.onNodeWithTag("deadlineFilter.trade").performClick()
        rule.onNodeWithTag("deadlineFilter.trade.option.Joinery").performClick()
        rule.onNodeWithTag("deadlineFilter.responsible").performScrollTo().performClick()
        rule.onNodeWithText("Al Op").performClick()
        rule.onNodeWithTag("deadlineFilter.criticalOnly").performScrollTo().performClick()
        rule.onNodeWithTag("deadlineFilter.sort.critical").performScrollTo().performClick()
        rule.onNodeWithTag("deadlineFilter.clear").performScrollTo().performClick()
        rule.onNodeWithTag("deadlineFilter.done").performClick()
        assertEquals("Joinery", asked[0].trade)
        assertEquals("u-al", asked[1].responsible)
        assertTrue(asked[2].criticalOnly)
        assertEquals("critical", asked[3].sort)
        assertEquals(DeadlineSample.none, asked[4])
        assertEquals(listOf("done"), events)
        filters = DeadlineSample.list(oneGroup).filters
        rule.onNodeWithTag("deadlineFilter.clear").assertDoesNotExist()
    }

    /** The trade in use is the one the list says it is, as it is spelled there, never a second one beside it. */
    @Test fun theTradeInUseIsTickedAsTheListSpellsIt() {
        val filters = DeadlineSample.list(oneGroup, active = true, choices = DeadlineSample.none.copy(trade = "joinery")).filters.copy(tradeValue = "Joinery")
        rule.setContent { DeadlineFilterContent(filters, DeadlineSample.words, {}) {} }
        rule.onNodeWithTag("deadlineFilter.trade.value", useUnmergedTree = true).assertTextEquals("Joinery")
        rule.onNodeWithTag("deadlineFilter.trade").performClick()
        rule.onNodeWithTag("deadlineFilter.trade.option.Joinery").assertExists()
        rule.onNodeWithTag("deadlineFilter.trade.option.joinery").assertDoesNotExist()
    }

    @Test fun theSixWeekViewListsOneOutsideItWithNoBar() {
        rule.setContent { DeadlinesContent(DeadlineSample.ready(DeadlineSample.list(oneGroup)), {}, {}, { events += "open $it" }) }
        rule.onNodeWithTag("deadlines.mode").performClick()
        rule.onNodeWithTag("deadlines.row.d1").assertDoesNotExist()
        rule.onNodeWithTag("deadlines.timeline.row.d1.bar", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("deadlines.timeline.row.d5.bar", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithTag("deadlines.timeline.row.d5.when", useUnmergedTree = true).assertTextEquals("Tue 1 Jun")
        rule.onNodeWithTag("deadlines.timeline.row.d5").performScrollTo().performClick()
        assertEquals(listOf("open d5"), events)
        rule.onNodeWithTag("deadlines.mode").performClick()
        rule.onNodeWithTag("deadlines.row.d1").assertExists()
    }

    // MARK: - One deadline's buttons

    @Test fun aManagerCanMoveProgressFinishAndEditIt() {
        rule.setContent { DeadlineDetailContent(page(), "d1", onBack = {}, actions = actions()) }
        rule.onNodeWithTag("deadline.saveProgress").assertDoesNotExist()
        rule.onNodeWithTag("deadline.page").performScrollToNode(hasTestTag("deadline.progress"))
        // TalkBack hears one choice of five, not five boxes to tick.
        rule.onNodeWithTag("deadline.progress.25").assertIsSelected()
        rule.onNodeWithTag("deadline.progress.75").performClick().assertIsSelected()
        rule.onNodeWithTag("deadline.progress.25").assertIsNotSelected()
        rule.onNodeWithTag("deadline.saveProgress").performScrollTo().performClick()
        rule.onNodeWithTag("deadline.reschedule").performClick()
        rule.onNodeWithTag("deadline.complete").performClick()
        rule.onNodeWithTag("deadline.edit").performClick()
        assertEquals(listOf("progress 75", "reschedule", "complete", "edit"), events)
    }

    /** Known issue #1545: somebody else moved it on while Android had the app ended: no step of the old progress is offered for saving. */
    @Test fun aDeadlineMovedOnMeanwhileOffersNothingToSave() {
        val app = AppEnded<DeadlineCardUi>(rule) { card -> DeadlineDetailContent(page(card ?: open.copy(progressPercent = 50)), "d1", onBack = {}, actions = actions()) }
        app.open(open)
        rule.onNodeWithTag("deadline.page").performScrollToNode(hasTestTag("deadline.progress"))
        rule.onNodeWithTag("deadline.progress.25").assertIsSelected()
        app.end()
        rule.onNodeWithTag("deadline.page").performScrollToNode(hasTestTag("deadline.progress"))
        rule.onNodeWithTag("deadline.progress.50").assertIsSelected()
        rule.onNodeWithTag("deadline.saveProgress").assertDoesNotExist()
    }

    /** iOS `DLProgressPicker`: five steps of one width on one line. */
    @Test fun theProgressStepsStandOnOneLine() {
        rule.setContent { DeadlineDetailContent(page(), "d1", onBack = {}, actions = actions()) }
        rule.onNodeWithTag("deadline.page").performScrollToNode(hasTestTag("deadline.progress"))
        val steps = listOf(0, 25, 50, 75, 100).map { rule.onNodeWithTag("deadline.progress.$it").getUnclippedBoundsInRoot() }
        steps.forEach {
            assertEquals("one line", steps[0].top.value, it.top.value, 0.6f)
            assertEquals("one width", steps[0].width.value, it.width.value, 1.1f)
        }
    }

    /** The largest text at which the steps and the two buttons still stand side by side, on a small phone: no word is broken or cut. */
    @Test fun theStepsAndButtonsKeepTheirWordsWholeSideBySide() {
        rule.setContent { OnPhone(1.3f, dark = false, size = SmallPhoneSize) { DeadlineDetailContent(page(), "d1", onBack = {}, actions = actions()) } }
        rule.assertTextsNotCut("deadline.actions")
        rule.onNodeWithTag("deadline.page").performScrollToNode(hasTestTag("deadline.progress"))
        rule.assertTextsNotCut("deadline.progress.picker")
    }

    @Test fun aFinishedOneCanBeReopenedOrMoved() {
        rule.setContent { DeadlineDetailContent(page(open.copy(done = true, group = "completed", progressPercent = 100, paceText = null)), "d1", onBack = {}, actions = actions()) }
        rule.onNodeWithTag("deadline.progress.picker").assertDoesNotExist()
        rule.onNodeWithTag("deadline.complete").assertDoesNotExist()
        rule.onNodeWithText("Reopen").performClick()
        rule.onNodeWithTag("deadline.reschedule").performClick()
        assertEquals(listOf("reopen", "reschedule"), events)
    }

    @Test fun somebodyWhoMayNotChangeItSeesNoButtons() {
        rule.setContent { DeadlineDetailContent(page(canManage = false), "d1", onBack = {}, actions = null) }
        rule.onNodeWithTag("deadline.progress").assertExists()
        listOf("deadline.edit", "deadline.actions", "deadline.progress.picker").forEach { rule.onNodeWithTag(it).assertDoesNotExist() }
    }

    @Test fun offlineTheButtonsAreGreyedOutWithTheReason() {
        var gate by mutableStateOf<DeadlineGate?>(DeadlineGate(DeadlineSave.OnlineOnly("You need to be online to do this.")))
        rule.setContent { DeadlineDetailContent(page(), "d1", onBack = {}, actions = actions(gate)) }
        rule.onNodeWithTag("deadline.actions.blocked").assertTextEquals("You need to be online to do this.")
        rule.onNodeWithTag("deadline.reschedule").assertIsNotEnabled()
        // iOS `HSGhostButton`: its amber edge stays, so it still looks like a button.
        val drawn = rule.onNodeWithTag("deadline.reschedule").captureToImage().toPixelMap()
        assertTrue("an amber edge", (0 until drawn.height / 3).any { y -> drawn[drawn.width / 2, y].let { it.red - it.blue > 0.06f } })
        rule.onNodeWithTag("deadline.complete").assertIsNotEnabled()
        rule.onNodeWithTag("deadline.edit").assertIsNotEnabled().performClick()
        gate = DeadlineGate(DeadlineSave.RulesUnavailable)
        rule.onNodeWithTag("deadline.actions.blocked").assertTextEquals("Couldn't load the rules — try again")
        gate = null
        rule.onNodeWithTag("deadline.complete").assertIsNotEnabled()
        gate = DeadlineGate(null)
        rule.onNodeWithTag("deadline.complete").assertIsEnabled()
        rule.onNodeWithTag("deadline.edit").assertIsEnabled()
        assertEquals(emptyList<String>(), events)
    }

    // MARK: - The form, Reschedule and the alert

    /** iOS `TextField`: the keyboard starts a sentence with a capital. */
    @Test fun theBoxesStartWithACapital() {
        val keyboard = AskedKeyboard()
        var moving by mutableStateOf(false)
        rule.setContent {
            keyboard.Watch { if (moving) DeadlineRescheduleContent(DeadlineSample.move(), {}, {}, {}, {}, {}, {}) else DeadlineFormContent(DeadlineSample.form(), {}, {}, {}, {}, {}) }
        }
        for (tag in listOf("deadlineForm.name", "deadlineForm.detail", "deadlineForm.customFloors")) {
            rule.onNodeWithTag("deadlineForm.page").performScrollToNode(hasTestTag(tag))
            keyboard.assertStartsWithACapital(rule, tag)
        }
        moving = true
        rule.onNodeWithTag("deadlineMove.page").performScrollToNode(hasTestTag("deadlineMove.detail"))
        keyboard.assertStartsWithACapital(rule, "deadlineMove.detail")
    }

    @Test fun theFormSaysWhatItWaitsForAndSaves() {
        var ui by mutableStateOf(DeadlineSample.form(hold = DeadlineSave.Refused("Choose a due date.")))
        rule.setContentWithoutKeyboard { DeadlineFormContent(ui, onClose = { events += "close" }, onChange = { ui = ui.copy(fields = it) }, onStart = { events += "start $it" }, onRefresh = {}, onSave = { events += "save" }) }
        rule.onNodeWithTag("deadlineForm.title").assertTextEquals("New deadline")
        rule.onNodeWithTag("deadlineForm.save.hold").assertTextEquals("Choose a due date.")
        rule.onNodeWithTag("deadlineForm.save").assertIsNotEnabled()
        rule.onNodeWithTag("deadlineForm.name").performTextReplacement("2nd fix")
        val body = rule.onNodeWithTag("deadlineForm.page")
        body.performScrollToNode(hasTestTag("deadlineForm.floors"))
        rule.onNodeWithTag("deadlineForm.floor.Roof").performScrollTo().performClick()
        rule.onNodeWithTag("deadlineForm.floor.Ground Floor").performScrollTo().performClick()
        body.performScrollToNode(hasTestTag("deadlineForm.hasStart"))
        rule.onNodeWithTag("deadlineForm.hasStart").performClick()
        body.performScrollToNode(hasTestTag("deadlineForm.person.u-bo"))
        rule.onNodeWithTag("deadlineForm.person.u-bo").performClick()
        body.performScrollToNode(hasTestTag("deadlineForm.critical"))
        rule.onNodeWithTag("deadlineForm.critical").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals("2nd fix" to listOf("Roof"), ui.fields.title to ui.fields.floors)
        assertEquals(listOf("u-al", "u-bo") to true, ui.fields.people to ui.fields.critical)
        ui = ui.copy(hold = null)
        rule.onNodeWithTag("deadlineForm.save.hold").assertDoesNotExist()
        rule.onNodeWithText("Add deadline").performClick()
        ui = ui.copy(busy = true)
        rule.onNodeWithTag("deadlineForm.save").assertIsNotEnabled()
        body.performScrollToNode(hasTestTag("deadlineForm.close"))
        rule.onNodeWithTag("deadlineForm.close").performClick()
        assertEquals("the cross works while it saves, as on iOS", listOf("start false", "save", "close"), events)
    }

    /** iOS `DLFieldRow` and `DLToggleRow` (known issue #862): a 36 square with the row's icon before the words of each row. */
    @Test fun everyRowOfTheFormHasItsIconSquare() {
        rule.setContent { DeadlineFormContent(DeadlineSample.form(), {}, {}, {}, {}, {}, onFile = {}, onAudit = {}) }
        listOf("hasStart", "start", "due", "trade", "file", "audit", "critical", "reminder").map { "deadlineForm.$it" }.forEach { tag ->
            rule.onNodeWithTag("deadlineForm.page").performScrollToNode(hasTestTag(tag))
            val row = rule.onNodeWithTag(tag).getUnclippedBoundsInRoot()
            val square = rule.onNodeWithTag("$tag.icon", useUnmergedTree = true).getUnclippedBoundsInRoot()
            assertEquals("$tag's square", 36f to 36f, square.width.value.roundToInt().toFloat() to square.height.value.roundToInt().toFloat())
            assertEquals("$tag's square starts", 14f, (square.left - row.left).value, 0.6f)
        }
    }

    /** iOS `DLFieldRow`: the small label over each value is in capitals. */
    @Test fun theLabelsOverTheValuesAreInCapitals() {
        rule.setContent { DeadlineFormContent(DeadlineSample.form(), {}, {}, {}, {}, {}, onFile = {}, onAudit = {}) }
        for ((tag, label) in listOf("start" to "STARTS", "due" to "DUE", "trade" to "TRADE", "file" to "FILE", "audit" to "SITE AUDIT")) {
            rule.onNodeWithTag("deadlineForm.page").performScrollToNode(hasTestTag("deadlineForm.$tag"))
            rule.onNodeWithTag("deadlineForm.$tag").assertTextContains(label)
        }
    }

    /** iOS `whereSection` (known issue #862): the floors stand on one line, and the last is reached by sliding it. */
    @Test fun theFloorsAreOneLineThatSlides() {
        var ui by mutableStateOf(DeadlineSample.form())
        rule.setContent { DeadlineFormContent(ui, onClose = {}, onChange = { ui = ui.copy(fields = it) }, onStart = {}, onRefresh = {}, onSave = {}) }
        rule.onNodeWithTag("deadlineForm.page").performScrollToNode(hasTestTag("deadlineForm.floors"))
        rule.onNodeWithTag("deadlineForm.floor.custom").assertIsDisplayed()
        val last = rule.onNodeWithTag("deadlineForm.floor.Multiple floors")
        last.assertIsNotDisplayed()
        assertEquals("one line", rule.onNodeWithTag("deadlineForm.floor.custom").getUnclippedBoundsInRoot().top, last.getUnclippedBoundsInRoot().top)
        last.performScrollTo().assertIsDisplayed().performClick()
        rule.waitForIdle()
        assertTrue("Multiple floors" in ui.fields.floors)
        last.assertIsOn()
    }

    /** The iPhone's words, now that this phone sends the reminders too (A77, known issue #630). */
    @Test fun remindMeSaysWhen() {
        rule.setContent { DeadlineFormContent(DeadlineSample.form(), {}, {}, {}, {}, {}) }
        rule.onNodeWithTag("deadlineForm.page").performScrollToNode(hasTestTag("deadlineForm.reminder"))
        rule.onNodeWithText("2 days before, and on the day").assertExists()
    }

    @Test fun anEditSaysSoAndADayNotThereIsLeftUnchosen() {
        val form = DeadlineSample.form(edit = true).let { it.copy(fields = it.fields.copy(dueDayKey = null), dueText = "") }
        rule.setContent { DeadlineFormContent(form, onClose = {}, onChange = {}, onStart = {}, onRefresh = {}, onSave = { events += "save" }) }
        rule.onNodeWithTag("deadlineForm.title").assertTextEquals("Edit deadline")
        // One stored without a day may stay without one (rulebook 1.187.0): Save is offered.
        rule.onNodeWithText("Save changes").assertIsDisplayed().performClick()
        assertEquals(listOf("save"), events)
        rule.onNodeWithTag("deadlineForm.page").performScrollToNode(hasTestTag("deadlineForm.due"))
        rule.onNodeWithTag("deadlineForm.due.value", useUnmergedTree = true).assertTextEquals("No due date")
    }

    /** iOS "No due date": a tap puts a day in, whose x takes it out again; one that has a day has no x. */
    @Test fun aDayIsPutInOnATapAndTakenOutWithItsCross() {
        val undated = DeadlineSample.form(edit = true).let { it.copy(fields = it.fields.copy(dueDayKey = null), dueText = "") }
        var ui by mutableStateOf(undated)
        rule.setContent {
            DeadlineFormContent(ui, {}, {}, {}, {}, {}, onAddDue = { events += "add"; ui = DeadlineSample.form(edit = true) }, onClearDue = { events += "clear"; ui = undated })
        }
        rule.onNodeWithTag("deadlineForm.page").performScrollToNode(hasTestTag("deadlineForm.due"))
        rule.onNodeWithTag("deadlineForm.due.clear").assertDoesNotExist()
        rule.onNodeWithTag("deadlineForm.due").performClick()
        rule.onNodeWithTag("deadlineForm.due.value", useUnmergedTree = true).assertTextEquals("Thu 10 Dec 2026")
        rule.onNodeWithContentDescription("Clear due date").assertUsable().performClick()
        rule.onNodeWithTag("deadlineForm.due.value", useUnmergedTree = true).assertTextEquals("No due date")
        assertEquals(listOf("add", "clear"), events)
        ui = DeadlineSample.form()
        rule.waitForIdle()
        rule.onNodeWithTag("deadlineForm.due.clear").assertDoesNotExist()
        // A day whose words the rules have not given yet is never an empty line.
        ui = DeadlineSample.form().copy(dueText = "")
        rule.onNodeWithTag("deadlineForm.due.value", useUnmergedTree = true).assertTextEquals("Choose a day")
    }

    /** `deadlineFormKept` (1.190.0, points 39 and 40): somebody the list no longer offers stays ticked, says why, and can be taken off. */
    @Test fun somebodyKeptOnAnEditedDeadlineSaysSo() {
        val gone = DeadlinePerson("u-gone", "Gil Gone", "Already on this deadline", isLive = false)
        var ui by mutableStateOf(DeadlineSample.form(edit = true).let { it.copy(people = listOf(gone) + it.people, fields = it.fields.copy(people = listOf("u-al", "u-gone"))) })
        rule.setContent { DeadlineFormContent(ui, onClose = {}, onChange = { ui = ui.copy(fields = it) }, onStart = {}, onRefresh = {}, onSave = {}) }
        rule.onNodeWithTag("deadlineForm.page").performScrollToNode(hasTestTag("deadlineForm.people"))
        rule.onNodeWithTag("deadlineForm.person.u-gone").performScrollTo().assertIsOn()
        rule.onNodeWithText("Already on this deadline", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("deadlineForm.person.u-gone").performClick()
        rule.waitForIdle()
        assertEquals(listOf("u-al"), ui.fields.people)
    }

    @Test fun rescheduleShowsThePreviewAndWaitsForAReason() {
        var ui by mutableStateOf(DeadlineSample.move(hold = DeadlineSave.Refused("Choose a reason for the new date.")))
        rule.setContent { DeadlineRescheduleContent(ui, { events += "close" }, { events += "day $it" }, { events += it }, { events += it }, {}, { events += "confirm" }) }
        rule.onNodeWithTag("deadlineMove.from", useUnmergedTree = true).assertTextEquals("Thu 10 Dec")
        rule.onNodeWithTag("deadlineMove.to", useUnmergedTree = true).assertTextEquals("Mon 14 Dec")
        rule.onNodeWithTag("deadlineMove.from.week", useUnmergedTree = true).assertTextEquals("W/C Mon 7 Dec")
        rule.onNodeWithTag("deadlineMove.to.week", useUnmergedTree = true).assertTextEquals("W/C Mon 14 Dec")
        rule.onNodeWithTag("deadlineMove.note").assertTextEquals("Moved 4 days from 10 Dec")
        rule.onNodeWithTag("deadlineMove.confirm.hold").assertTextEquals("Choose a reason for the new date.")
        rule.onNodeWithTag("deadlineMove.confirm").assertIsNotEnabled()
        rule.onNodeWithTag("deadlineMove.page").performScrollToNode(hasTestTag("deadlineMove.reason.Access"))
        rule.onNodeWithTag("deadlineMove.reason.Weather").assertIsOn()
        rule.onNodeWithTag("deadlineMove.reason.Access").performClick()
        ui = ui.copy(hold = null)
        rule.onNodeWithTag("deadlineMove.confirm").performClick()
        assertEquals(listOf("Access", "confirm"), events)
    }

    /** Known issue #930 (2): iOS has the calendar open on the page; a tap on a day is the day it moves to. */
    @Test fun rescheduleHasItsCalendarOnThePage() {
        rule.setContent { WithOrgCalendar(OrgCalendarForTests.calendar()) { DeadlineRescheduleContent(DeadlineSample.move(), {}, { events += "day $it" }, {}, {}, {}, {}) } }
        rule.onNodeWithTag("deadlineMove.page").performScrollToNode(hasTestTag("deadlineMove.calendar"))
        rule.waitForDayGrid("December 2026")
        rule.onNodeWithTag("deadlineMove.calendar.day.2026-12-17").performScrollTo().performClick()
        assertEquals(listOf("day 2026-12-17"), events)
    }

    /** iOS `impactWarning`: only while the day picked is later than the day it has. */
    @Test fun aLaterDaySaysWhatWaitsOnThisDeadline() {
        val shown = mutableStateOf(DeadlineSample.move(waiting = DeadlineSample.waiting))
        rule.setContent { DeadlineRescheduleContent(shown.value, {}, {}, {}, {}, {}, {}) }
        rule.onNodeWithTag("deadlineMove.page").performScrollToNode(hasTestTag("deadlineMove.waiting"))
        rule.onNodeWithText("2 deadlines depend on this").assertIsDisplayed()
        rule.onNodeWithText("· Second fix — currently due 27 Nov").assertIsDisplayed()
        rule.onNodeWithText("They are not moved automatically. Review them after saving.").assertIsDisplayed()
        shown.value = DeadlineSample.move(waiting = DeadlineSample.waiting).copy(dayKey = "2026-12-08")
        rule.onNodeWithTag("deadlineMove.waiting").assertDoesNotExist()
        shown.value = DeadlineSample.move()
        rule.onNodeWithTag("deadlineMove.waiting").assertDoesNotExist()
    }

    /** Told once its form had closed, over whatever is open by then: it says which deadline. */
    @Test fun aLateAlertNamesItsDeadline() {
        rule.setContent { DeadlineAlertDialog(DeadlineAlert.Late("1st fix", DeadlineAlert.RulesUnavailable(retry = null)), { events += "ok" }, { events += "retry" }) }
        rule.onNodeWithText("Deadlines: 1st fix").assertIsDisplayed()
        rule.onNodeWithTag("deadline.alert.message").assertTextEquals("Couldn't load the rules — try again")
        rule.onNodeWithTag("deadline.alert.retry").assertDoesNotExist()
        rule.onNodeWithTag("deadline.alert.ok").performClick()
        assertEquals(listOf("ok"), events)
    }

    @Test fun theAlertSaysWhyAndTriesAgain() {
        var alert by mutableStateOf<DeadlineAlert>(DeadlineAlert.Words("Not saved — changed or deleted on another device: 1st fix. Check it and try again."))
        rule.setContent { DeadlineAlertDialog(alert, { events += "ok" }, { events += "retry" }) }
        rule.onNodeWithTag("deadline.alert.message").assertTextEquals("Not saved — changed or deleted on another device: 1st fix. Check it and try again.")
        rule.onNodeWithTag("deadline.alert.ok").performClick()
        alert = DeadlineAlert.RulesUnavailable {}
        rule.onNodeWithTag("deadline.alert.message").assertTextEquals("Couldn't load the rules — try again")
        rule.onNodeWithTag("deadline.alert.retry").performClick()
        assertEquals(listOf("ok", "retry"), events)
        // The form that asked has closed, nothing to repeat: OK only.
        alert = DeadlineAlert.RulesUnavailable(retry = null)
        rule.onNodeWithTag("deadline.alert.message").assertTextEquals("Couldn't load the rules — try again")
        rule.onNodeWithTag("deadline.alert.retry").assertDoesNotExist()
        rule.onNodeWithTag("deadline.alert.ok").assertExists()
        // Not known is never worded as not saved.
        alert = DeadlineAlert.NotConfirmed
        rule.onNodeWithTag("deadline.alert.message").assertTextEquals("The connection dropped before this change was confirmed, so it may already be saved. Check the connection and try again: it won't be saved twice.")
    }

    // MARK: - Launch checklist 6.7 (`PhoneConditions.kt`)

    @Test fun theListsToolsStayUsableOnEveryPhone() {
        val groups = oneGroup + DeadlineSample.group("completed", "Completed", DeadlineSample.finished, canCollapse = true)
        rule.showUnderEachCondition(content = { DeadlinesContent(DeadlineSample.ready(DeadlineSample.list(groups, choices = DeadlineSample.none.copy(trade = "Joinery"), active = true), canManage = true), {}, {}, {}) }) { condition ->
            rule.onNodeWithTag("deadlines.add").assertUsable()
            rule.onNodeWithTag("deadlines.mode").assertUsable()
            val body = rule.onNodeWithTag("deadlines.page")
            listOf("deadlines.filter", "deadlines.grouping", "deadlines.group.thisWeek", "deadlines.row.d1", "deadlines.group.completed", "deadlines.row.d4").forEach { tag ->
                body.performScrollToNode(hasTestTag(tag))
                rule.onNodeWithTag(tag).assertUsable()
                rule.assertTextsNotCut(tag)
            }
            if (condition.dark) rule.textOf("deadlines.group.completed").assertStandsOutInDark()
        }
    }

    @Test fun theSixWeekViewStaysUsableOnEveryPhone() {
        rule.showUnderEachCondition(content = { DeadlineTimeline(DeadlineSample.timeline, DeadlineSample.words) {} }) {
            rule.onNodeWithTag("deadlines.timeline.row.d1").assertUsable()
            rule.onNodeWithTag("deadlines.timeline.row.d5").assertUsable()
            rule.assertTextsNotCut("deadlines.timeline")
            rule.onNodeWithTag("deadlines.timeline.note").assertTextNotCut()
        }
    }

    @Test fun theDetailsButtonsStayUsableOnEveryPhone() {
        rule.showUnderEachCondition(content = { DeadlineDetailContent(page(), "d1", onBack = {}, actions = actions(DeadlineGate(DeadlineSave.OnlineOnly("You need to be online to do this.")))) }) { condition ->
            rule.onNodeWithTag("deadline.edit").assertUsable()
            rule.onNodeWithTag("deadline.critical").assertTextEquals("CRITICAL PATH").assertTextNotCut()
            rule.onNodeWithTag("deadline.reschedule").assertIsDisplayed()
            rule.onNodeWithTag("deadline.complete").assertIsDisplayed()
            rule.assertTextsNotCut("deadline.actions")
            rule.onNodeWithTag("deadline.page").performScrollToNode(hasTestTag("deadline.progress"))
            rule.assertTextsNotCut("deadline.progress")
            if (condition.dark) rule.onNodeWithTag("deadline.actions.blocked").assertStandsOutInDark()
        }
    }

    /** Somebody else saved it meanwhile: the rulebook's sentence, Save refused, what was typed still there, and Refresh. */
    @Test fun anOvertakenPageIsRefusedAndOffersRefresh() {
        val changed = "Not saved — changed or deleted on another device: 1st fix. Check it and try again."
        var form by mutableStateOf<DeadlineFormUi?>(DeadlineSample.form(edit = true).copy(overtaken = DeadlineSave.Refused(changed)))
        var move by mutableStateOf(DeadlineSample.move().copy(overtaken = DeadlineSave.Refused(changed)))
        rule.setContent {
            form?.let { DeadlineFormContent(it, {}, {}, {}, { events += "refresh form" }, { events += "save" }) }
                ?: DeadlineRescheduleContent(move, {}, {}, {}, {}, { events += "refresh move" }, { events += "confirm" })
        }
        rule.onNodeWithTag("deadlineForm.save.hold").assertTextEquals(changed)
        rule.onNodeWithTag("deadlineForm.save").assertIsNotEnabled()
        rule.onNodeWithTag("deadlineForm.name").assertTextContains("1st fix")
        rule.onNodeWithTag("deadlineForm.save.refresh").assertTextEquals("Refresh").performClick()
        // Our own save may have gone in first: never "not saved".
        form = form!!.copy(overtaken = DeadlineSave.Unconfirmed(DeadlineSample.form(edit = true).opened))
        rule.onNodeWithTag("deadlineForm.save.hold").assertTextEquals("Not confirmed — reload and check.")
        // An ordinary refusal has nothing to refresh.
        form = DeadlineSample.form(hold = DeadlineSave.Refused("Choose a due date."))
        rule.onNodeWithTag("deadlineForm.save.refresh").assertDoesNotExist()
        form = null
        rule.onNodeWithTag("deadlineMove.confirm.hold").assertTextEquals(changed)
        rule.onNodeWithTag("deadlineMove.confirm").assertIsNotEnabled()
        rule.onNodeWithTag("deadlineMove.confirm.refresh").performClick()
        move = move.copy(overtaken = null)
        rule.onNodeWithTag("deadlineMove.confirm.refresh").assertDoesNotExist()
        rule.waitForIdle()
        assertEquals(listOf("refresh form", "refresh move"), events)
    }

    private val kept = "Not saved yet: somebody else changed this deadline while you had it open. The form now shows their changes and keeps yours. " +
        "You both changed: title, details, floors, trade, start date, due date. Yours is shown, and saving again replaces theirs. Check it, then save again."

    /** Known issue #601: what was typed was kept over somebody else's change. The form says so, and Save saves it. */
    @Test fun aFormKeptOverSomebodyElsesChangeSaysSoAndSaves() {
        var ui by mutableStateOf(DeadlineSample.form(edit = true).copy(said = kept))
        rule.setContentWithoutKeyboard { DeadlineFormContent(ui, onClose = { events += "close" }, onChange = { ui = ui.copy(fields = it) }, onStart = {}, onRefresh = { events += "refresh" }, onSave = { events += "save" }) }
        rule.onNodeWithTag("deadlineForm.said").assertTextEquals(kept)
        rule.onNodeWithTag("deadlineForm.save.hold").assertDoesNotExist()
        rule.onNodeWithTag("deadlineForm.save.refresh").assertDoesNotExist()
        rule.onNodeWithTag("deadlineForm.page").performScrollToNode(hasTestTag("deadlineForm.name"))
        rule.tapOnceStillAfter("deadlineForm.save") {
            rule.onNodeWithTag("deadlineForm.name").assertTextContains("1st fix").performTextReplacement("1st fix, block B")
        }
        assertEquals("1st fix, block B" to listOf("save"), ui.fields.title to events.toList())
        // Deleted: said at the button, which stays off, with nothing to ask again; what was typed can still be read and copied.
        val gone = "This deadline was deleted on another device, so your changes cannot be saved. Copy anything you need, then close this."
        ui = ui.copy(overtaken = DeadlineSave.Unconfirmed(deleted = true), said = gone)
        rule.onNodeWithTag("deadlineForm.save.hold").assertTextEquals(gone)
        rule.onNodeWithTag("deadlineForm.said").assertDoesNotExist()
        rule.onNodeWithTag("deadlineForm.save").assertIsNotEnabled()
        rule.onNodeWithTag("deadlineForm.save.refresh").assertDoesNotExist()
        rule.onNodeWithTag("deadlineForm.page").performScrollToNode(hasTestTag("deadlineForm.name"))
        rule.onNodeWithTag("deadlineForm.name").assertTextContains("1st fix, block B")
        rule.onNodeWithTag("deadlineForm.page").performScrollToNode(hasTestTag("deadlineForm.close"))
        rule.onNodeWithTag("deadlineForm.close").performClick()
        assertEquals(listOf("save", "close"), events)
    }

    /** The longest it is likely to say, on every phone: nothing cut, and Save still there. */
    @Test fun aFormKeptOverSomebodyElsesChangeStaysUsableOnEveryPhone() {
        rule.showUnderEachCondition(content = { DeadlineFormContent(DeadlineSample.form(edit = true).copy(said = kept), {}, {}, {}, {}, {}) }) { condition ->
            rule.onNodeWithTag("deadlineForm.page").performScrollToNode(hasTestTag("deadlineForm.said"))
            rule.assertTextsNotCut("deadlineForm.said")
            if (condition.dark) rule.textOf("deadlineForm.said").assertStandsOutInDark()
            rule.onNodeWithTag("deadlineForm.save").assertIsDisplayed()
        }
    }

    /** The same on every phone: nothing cut at the largest text. */
    @Test fun anOvertakenPageStaysUsableOnEveryPhone() {
        val changed = DeadlineSave.Refused("Not saved — changed or deleted on another device: 1st fix. Check it and try again.")
        rule.showUnderEachCondition(content = { DeadlineFormContent(DeadlineSample.form(edit = true).copy(overtaken = changed), {}, {}, {}, {}, {}) }) {
            rule.onNodeWithTag("deadlineForm.save.hold").assertUsable().assertTextNotCut()
            rule.assertTextsNotCut("deadlineForm.save.refresh")
            rule.onNodeWithTag("deadlineForm.save.refresh").assertIsDisplayed()
        }
    }

    /** The people on this job first, ticked and cleared in one tap, then everybody else: only they are searched (iOS `whoSection`). */
    @Test fun thePeopleOnThisJobStandFirst() {
        var ui by mutableStateOf(DeadlineSample.form())
        rule.setContentWithoutKeyboard { DeadlineFormContent(ui, onClose = {}, onChange = { ui = ui.copy(fields = it) }, onStart = {}, onRefresh = {}, onSave = {}) }
        val body = rule.onNodeWithTag("deadlineForm.page")
        body.performScrollToNode(hasTestTag("deadlineForm.live"))
        rule.onNodeWithTag("deadlineForm.live").assertTextEquals("Select all live users").performClick()
        assertEquals(listOf("u-al", "u-ann", "u-zed"), ui.fields.people)
        rule.onNodeWithTag("deadlineForm.live").assertTextEquals("Clear live")
        body.performScrollToNode(hasTestTag("deadlineForm.livePeople"))
        rule.onNodeWithTag("deadlineForm.livePeople.title").assertTextEquals("Booked or tasked on this job")
        rule.onNodeWithTag("deadlineForm.person.u-ann").assertTextEquals("Ann Lee", "On this job").performScrollTo().performClick()
        body.performScrollToNode(hasTestTag("deadlineForm.people"))
        rule.onNodeWithTag("deadlineForm.people.title").assertTextEquals("Add extra people")
        // The keyboard comes up a moment later and moves the page: "Clear live" below was tapped where it had been.
        rule.stillAfter("deadlineForm.page") { rule.onNodeWithTag("deadlineForm.searchPeople").performTextReplacement("no such name") }
        assertNowhereOnThePage("deadlineForm.people")
        body.performScrollToNode(hasTestTag("deadlineForm.person.u-zed"))
        rule.onNodeWithTag("deadlineForm.person.u-zed").assertExists()
        body.performScrollToNode(hasTestTag("deadlineForm.live"))
        rule.onNodeWithTag("deadlineForm.live").assertTextEquals("Select all live users").performClick()
        rule.onNodeWithTag("deadlineForm.live").performClick()
        rule.waitForIdle()
        assertEquals("the other one ticked stays", listOf("u-al"), ui.fields.people)
        // Nobody on this job: the search and everybody, with nothing to select in one tap.
        ui = DeadlineSample.form(live = emptyList())
        rule.waitForIdle()
        body.performScrollToNode(hasTestTag("deadlineForm.people.title"))
        listOf("deadlineForm.live", "deadlineForm.livePeople").forEach { assertNowhereOnThePage(it) }
    }

    /** A row is drawn as it comes into sight: that it is not there is known when the page was gone through to its end. */
    private fun assertNowhereOnThePage(tag: String) {
        assertThrows("$tag is on the page", AssertionError::class.java) { rule.onNodeWithTag("deadlineForm.page").performScrollToNode(hasTestTag(tag)) }
    }

    /** Two people of one name are told apart by the line under it, and either is found by it. */
    @Test fun twoPeopleOfOneNameAreToldApart() {
        var ui by mutableStateOf(DeadlineSample.form())
        rule.setContentWithoutKeyboard { DeadlineFormContent(ui, onClose = {}, onChange = { ui = ui.copy(fields = it) }, onStart = {}, onRefresh = {}, onSave = {}) }
        // Each row is drawn as it comes into sight, so the page goes to it first.
        fun show(tag: String) = rule.onNodeWithTag("deadlineForm.page").performScrollToNode(hasTestTag(tag))
        show("deadlineForm.person.u-al")
        rule.onNodeWithTag("deadlineForm.person.u-al").assertTextEquals("Al Op", "Electrician")
        show("deadlineForm.person.u-al2")
        rule.onNodeWithTag("deadlineForm.person.u-al2").assertTextEquals("Al Op", "al.op@example.test")
        show("deadlineForm.searchPeople")
        rule.onNodeWithTag("deadlineForm.searchPeople").performTextReplacement("al.op@")
        assertNowhereOnThePage("deadlineForm.person.u-al")
        show("deadlineForm.person.u-al2")
        rule.onNodeWithTag("deadlineForm.person.u-al2").performClick()
        show("deadlineForm.searchPeople")
        rule.onNodeWithTag("deadlineForm.searchPeople").performTextReplacement("brick")
        assertNowhereOnThePage("deadlineForm.person.u-al2")
        show("deadlineForm.person.u-bo")
        rule.onNodeWithTag("deadlineForm.person.u-bo").assertExists()
        rule.waitForIdle()
        assertEquals(listOf("u-al", "u-al2"), ui.fields.people)
    }

    @Test fun theFormStaysUsableOnEveryPhone() {
        val longEmail = hasText("al.op@example.test")
        val longName = hasText("Zed Featherstonehaugh")
        rule.showUnderEachCondition(content = { DeadlineFormContent(DeadlineSample.form(hold = DeadlineSave.Refused("The due date is before the start date.")), {}, {}, {}, {}, {}) }) { condition ->
            rule.onNodeWithTag("deadlineForm.close").assertUsable()
            rule.onNodeWithTag("deadlineForm.title").assertUsable().assertTextNotCut()
            rule.onNodeWithTag("deadlineForm.save").assertIsDisplayed()
            rule.onNodeWithTag("deadlineForm.save.hold").assertUsable().assertTextNotCut()
            val body = rule.onNodeWithTag("deadlineForm.page")
            // The iPhone's line under a name has no line limit (DLScreens.swift:1225), so an email wider than its place goes on on the next line.
            body.performScrollToNode(hasTestTag("deadlineForm.person.u-al2"))
            rule.onNode(longEmail, useUnmergedTree = true).assertTextMatchesIosLimit(Int.MAX_VALUE, ellipsis = false, iosBreaksLongWords = true)
            // So has the name itself: a surname wider than the phone at the largest text goes on on the next line, and none of it is lost.
            body.performScrollToNode(hasTestTag("deadlineForm.person.u-zed"))
            rule.onNode(longName, useUnmergedTree = true).assertTextMatchesIosLimit(Int.MAX_VALUE, ellipsis = false, iosBreaksLongWords = true)
            // The page first, then the line of floors sideways: a scroll moves only what is nearest around it.
            body.performScrollToNode(hasTestTag("deadlineForm.floors"))
            listOf("deadlineForm.floor.Multiple floors", "deadlineForm.hasStart", "deadlineForm.start", "deadlineForm.due", "deadlineForm.live", "deadlineForm.livePeople.title", "deadlineForm.livePeople", "deadlineForm.person.u-zed", "deadlineForm.people.title", "deadlineForm.people", "deadlineForm.person.u-bo", "deadlineForm.person.u-al2", "deadlineForm.trade", "deadlineForm.critical", "deadlineForm.reminder").forEach { tag ->
                body.performScrollToNode(hasTestTag(tag))
                rule.onNodeWithTag(tag).performScrollTo().assertIsDisplayed()
                rule.assertTextsNotCut(tag, except = longEmail or longName)
            }
            if (condition.dark) rule.textOf("deadlineForm.reminder").assertStandsOutInDark()
            body.performScrollToNode(hasTestTag("deadlineForm.live"))
            rule.onNodeWithTag("deadlineForm.live").assertUsable()
            if (condition.dark) rule.onNodeWithTag("deadlineForm.live").assertStandsOutInDark()
        }
    }

    @Test fun rescheduleStaysUsableOnEveryPhone() {
        rule.showUnderEachCondition(content = { DeadlineRescheduleContent(DeadlineSample.move(hold = DeadlineSave.Refused("Add a note to say why."), waiting = DeadlineSample.waiting), {}, {}, {}, {}, {}, {}) }) { condition ->
            rule.onNodeWithTag("deadlineMove.close").assertUsable()
            rule.onNodeWithTag("deadlineMove.confirm.hold").assertUsable().assertTextNotCut()
            val body = rule.onNodeWithTag("deadlineMove.page")
            body.performScrollToNode(hasTestTag("deadlineMove.day"))
            rule.assertTextsNotCut("deadlineMove.day")
            body.performScrollToNode(hasTestTag("deadlineMove.note"))
            rule.onNodeWithTag("deadlineMove.note").assertUsable().assertTextNotCut()
            if (condition.dark) rule.onNodeWithTag("deadlineMove.note").assertStandsOutInDark()
            body.performScrollToNode(hasTestTag("deadlineMove.waiting"))
            rule.assertTextsNotCut("deadlineMove.waiting")
            if (condition.dark) rule.textOf("deadlineMove.waiting").assertStandsOutInDark()
            body.performScrollToNode(hasTestTag("deadlineMove.reason.Other"))
            rule.assertTextsNotCut("deadlineMove.reason.Preceding trade")
        }
    }

    /** Known issue #930 (2): the calendar on the page itself, whole on every phone (the check above has no organisation, so none). */
    @Test fun reschedulesCalendarIsWholeOnEveryPhone() {
        val calendar = OrgCalendarForTests.calendar()
        rule.showUnderEachCondition(content = { WithOrgCalendar(calendar) { DeadlineRescheduleContent(DeadlineSample.move(), {}, {}, {}, {}, {}, {}) } }) { condition ->
            rule.onNodeWithTag("deadlineMove.page").performScrollToNode(hasTestTag("deadlineMove.calendar"))
            rule.assertCalendarFits("deadlineMove.calendar")
            rule.onNodeWithTag("deadlineMove.calendar.day.2026-12-12").assertUsable()
            if (condition.dark) rule.textOf("deadlineMove.calendar.day.2026-12-12").assertStandsOutInDark()
        }
    }

    @Test fun theFilterSheetStaysUsableOnEveryPhone() {
        rule.showUnderEachCondition(content = { DeadlineFilterContent(DeadlineSample.list(oneGroup, active = true).filters, DeadlineSample.words, {}) {} }) { condition ->
            rule.onNodeWithTag("deadlineFilter.done").assertUsable()
            listOf("deadlineFilter.trade", "deadlineFilter.location", "deadlineFilter.responsible", "deadlineFilter.criticalOnly", "deadlineFilter.sort.critical", "deadlineFilter.clear").forEach { tag ->
                rule.onNodeWithTag(tag).performScrollTo().assertUsable()
                rule.assertTextsNotCut(tag)
            }
            if (condition.dark) rule.textOf("deadlineFilter.sort.critical").assertStandsOutInDark()
        }
    }
}
