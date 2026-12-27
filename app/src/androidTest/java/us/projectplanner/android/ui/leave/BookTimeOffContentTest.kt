package us.projectplanner.android.ui.leave

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.components.LocalAskAgain
import us.projectplanner.android.ui.showUnderEachCondition
import kotlin.math.abs
import us.projectplanner.android.data.LeaveDayColours
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.ui.offline.WithSignal

/**
 * Book time off on My leave (S3; iOS `HolidayView` :637–651, `submitButton`, the tooltip sheet, toast and error alert):
 * the words, order and states with canned answers. The answers themselves are the rulebook's (core/data
 * LeaveRequesterTest, core/rulebook LeaveRequestRulesTest).
 */
@RunWith(AndroidJUnit4::class)
class BookTimeOffContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val days = (1..31).map { d ->
        val key = "2026-12-%02d".format(d)
        LeaveDayCell(
            key, d, if (d == 11) "approvedFull" else "none", isToday = d == 8, isWeekend = d in setOf(5, 6, 12, 13, 19, 20, 26, 27),
            bankHoliday = if (d == 25) "Christmas Day" else null, isLocked = d == 11, isSelected = d == 14 || d == 15,
            spokenDate = "$d December 2026", selectedSlot = when (d) { 14 -> "FULL DAY"; 15 -> "AM"; else -> null },
            colours = LeaveDayColours(when (d) { 25 -> "bankHoliday"; 11 -> "approvedFull"; in setOf(5, 6, 12, 13, 19, 20, 26, 27) -> "weekend"; else -> "none" }, "selected"),
        )
    }

    private val shown = BookPreviewUi.Shown(total = "1.5", oneDay = false, remainingAfter = "-0.5", over = true, warning = null)

    private fun book(
        selfBooks: Boolean = false,
        chips: List<LeavePickChip> = listOf(LeavePickChip("2026-12-14", "Mon 14 Dec", "FULL DAY"), LeavePickChip("2026-12-15", "Tue 15 Dec", "AM")),
        preview: BookPreviewUi = shown,
        saving: Boolean = false,
        noLineManagerNotice: Boolean = false,
    ) = BookTimeOffUi(selfBooks, if (selfBooks) "Submit" else "Submit request", noLineManagerNotice, chips, preview, saving)

    private fun ready(book: BookTimeOffUi? = book()) = LeaveUi.Ready(
        page = LeavePage.Mine, teamVisible = false, waitingCount = 0, monthTitle = "December 2026", leadingBlanks = 1, days = days,
        teamHero = null, upcoming = emptyList(), requests = emptyList(), waiting = emptyList(), team = TeamListUi(),
        teamEmptyMessage = "", teamMonthTitle = "December 2026", teamLeadingBlanks = 1, teamDays = emptyList(),
        offline = false, book = book,
    )

    private val tapped = mutableListOf<String>()
    private val slots = mutableListOf<Pair<String, String>>()
    private val removed = mutableListOf<String>()
    private var submits = 0
    private val actions = BookActions(
        onDay = { tapped += it.dayKey },
        onSlot = { day, slot -> slots += day to slot },
        onRemove = { removed += it },
        onSubmit = { submits++ },
    )

    private fun show(ui: LeaveUi, tooltip: DayTooltip? = null, message: BookMessage? = null) =
        rule.setContent { AnnualLeaveContent(ui, onPage = {}, onMonth = {}, book = actions, tooltip = tooltip, message = message) }

    private fun scrollTo(tag: String) = rule.onNodeWithTag("leave.screen").performScrollToNode(hasTestTag(tag))

    @Test fun aRequestShowsTheIPhonesWordsInItsOrder() {
        show(ready(book(noLineManagerNotice = true)))
        scrollTo("leave.book")
        rule.onNodeWithText("Book time off").assertIsDisplayed()
        rule.onNodeWithText("Tap the days you want. Each day can be a full day, morning, or afternoon. Your line manager approves the request.").assertIsDisplayed()
        rule.onNodeWithText("Your requests go to the company admins until a line manager is set.").assertIsDisplayed()
        // The header comes before the month, the month before the chips and Submit.
        val header = rule.onNodeWithTag("leave.book").fetchSemanticsNode().boundsInRoot.top
        val month = rule.onNodeWithTag("leave.month.title").fetchSemanticsNode().boundsInRoot.top
        assert(header < month)
        scrollTo("leave.paperplaneFill")
        rule.onNodeWithText("Mon 14 Dec").assertIsDisplayed()
        rule.onNodeWithText("1.5 days").assertIsDisplayed()
        rule.onNodeWithText("Remaining after").assertIsDisplayed()
        rule.onNodeWithTag("leave.book.remainingAfter").assertIsDisplayed()
        rule.onNodeWithText("Submit request").assertIsDisplayed()
    }

    @Test fun selfBookingSaysItBooksStraightOntoTheAllowance() {
        show(ready(book(selfBooks = true)))
        scrollTo("leave.book")
        rule.onNodeWithText("Tap the days you want. Each day can be a full day, morning, or afternoon. These book straight onto your allowance.").assertIsDisplayed()
        rule.onNodeWithTag("leave.noLineManagerNotice").assertDoesNotExist()
        scrollTo("leave.paperplaneFill")
        rule.onNodeWithText("Submit").assertIsDisplayed()
    }

    @Test fun theAllowanceWarningIsTheRulebooksWords() {
        val warning = "In Jan 2026 – Dec 2026 you have 0 days of annual leave left (after booked and pending), but this selection needs 2 days. You can still send it, and your line manager can allow it."
        show(ready(book(preview = shown.copy(warning = warning))))
        scrollTo("leave.book.warning")
        rule.onNodeWithText(warning).assertIsDisplayed()
    }

    /** iOS: a day already taken is said only by the "Error" alert after Submit, never in the summary before it. */
    @Test fun aRefusalIsOnlyTheAlertAfterSubmit() {
        val refusal = "One or more selected days already have an annual leave booking or request."
        show(ready(book()), message = BookMessage.Error(refusal))
        rule.onNodeWithTag("leave.book.error").assertIsDisplayed()
        rule.onNodeWithText(refusal).assertIsDisplayed()
        rule.onNodeWithTag("leave.book.refusal").assertDoesNotExist()
    }

    @Test fun withoutTheRulesTheSummarySaysSo() {
        show(ready(book(preview = BookPreviewUi.Unavailable)))
        scrollTo("leave.book.rulesUnavailable")
        rule.onNodeWithText("Couldn't load the rules — try again").assertIsDisplayed()
    }

    @Test fun withoutTheBookingRulesTheRestOfThePageStillShows() {
        show(ready(book = null).copy(bookUnavailable = true))
        rule.onNodeWithText("Calendar").assertIsDisplayed()
        scrollTo("leave.book.unavailable")
        rule.onNodeWithText("Couldn't load the rules — try again").assertIsDisplayed()
        rule.onNodeWithTag("leave.book.submit").assertDoesNotExist()
    }

    @Test fun nothingPickedLeavesSubmitGrey() {
        show(ready(book(chips = emptyList(), preview = BookPreviewUi.None)))
        scrollTo("leave.paperplaneFill")
        rule.onNodeWithTag("leave.paperplaneFill").assertIsNotEnabled()
        rule.onNodeWithTag("leave.book.total").assertDoesNotExist()
    }

    @Test fun whileSavingTheButtonSpinsAndCannotBePressedAgain() {
        show(ready(book(saving = true)))
        scrollTo("leave.paperplaneFill")
        rule.onNodeWithTag("leave.book.saving", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("leave.paperplaneFill").assertIsNotEnabled()
    }

    @Test fun theControlsCallTheirActions() {
        show(ready())
        scrollTo("leave.day.2026-12-16")
        rule.onNodeWithTag("leave.day.2026-12-16").performClick()
        scrollTo("leave.book.chip.2026-12-15")
        rule.onNodeWithTag("leave.book.chip.2026-12-15.pm", useUnmergedTree = true).performClick()
        rule.onNodeWithTag("leave.book.chip.2026-12-14.remove", useUnmergedTree = true).performClick()
        scrollTo("leave.paperplaneFill")
        rule.onNodeWithTag("leave.paperplaneFill").performClick()
        assertEquals(listOf("2026-12-16"), tapped)
        assertEquals(listOf("2026-12-15" to "PM"), slots)
        assertEquals(listOf("2026-12-14"), removed)
        assertEquals(1, submits)
    }

    @Test fun theTooltipSheetsSayWhyADayCannotBeBooked() {
        show(ready(), tooltip = DayTooltip.BankHoliday("Christmas Day"))
        rule.onNodeWithTag("leave.tooltip.title").assertTextEquals("Christmas Day")
        rule.onNodeWithText("Christmas Day is a bank holiday. It cannot be booked as annual leave and it is not taken out of your allowance.").assertIsDisplayed()
        rule.onNodeWithTag("leave.close").assertIsDisplayed()
    }

    @Test fun theWeekendAndAlreadyBookedSheets() {
        var tooltip: DayTooltip? by mutableStateOf(DayTooltip.Weekend)
        rule.setContent { AnnualLeaveContent(ready(), onPage = {}, onMonth = {}, book = actions, tooltip = tooltip) }
        rule.onNodeWithTag("leave.tooltip.title").assertTextEquals("Weekend")
        rule.onNodeWithText("Weekends cannot be booked as annual leave.").assertIsDisplayed()
        rule.runOnIdle { tooltip = DayTooltip.AlreadyBooked }
        rule.onNodeWithTag("leave.tooltip.title").assertTextEquals("Already booked")
        rule.onNodeWithText("This day already has annual leave on it.").assertIsDisplayed()
    }

    /** 1.198.0 (P956): tapping an approved half day the person may not change says so; one they may opens its editor. */
    @Test fun aHalfDayThatMayNotBeChangedSaysAlreadyBooked() {
        fun half(id: String) = JsonObject(mapOf("kind" to JsonPrimitive("approvedHalf"), "recordId" to JsonPrimitive(id), "isLocked" to JsonPrimitive(false)))
        val colours = LeaveDayColours("approvedHalf", "selected")
        val cells = AnnualLeaveViewModel.dayCells(
            mapOf("2026-12-21" to half("H1"), "2026-12-22" to half("H2")), "2026-12-08",
            mapOf("2026-12-21" to colours, "2026-12-22" to colours), fixedSlotRecordIds = setOf("H1"),
        ).associateBy { it.dayKey }
        var tooltip: DayTooltip? by mutableStateOf(null)
        val edited = mutableListOf<String?>()
        rule.setContent {
            AnnualLeaveContent(
                ready().copy(days = days.map { cells[it.dayKey] ?: it }), onPage = {}, onMonth = {}, tooltip = tooltip,
                book = actions.copy(onDay = { cell -> tooltip = AnnualLeaveViewModel.tap(cell); edited += AnnualLeaveViewModel.editsTheSlot(cell) }),
            )
        }
        scrollTo("leave.day.2026-12-22")
        rule.onNodeWithTag("leave.day.2026-12-22").performClick()
        rule.onNodeWithTag("leave.tooltip.title").assertDoesNotExist()
        rule.onNodeWithTag("leave.day.2026-12-21").performClick()
        rule.onNodeWithTag("leave.tooltip.title").assertTextEquals("Already booked")
        assertEquals(listOf("H2", null), edited)
    }

    @Test fun aSaveShowsTheIPhonesToast() {
        show(ready(), message = BookMessage.Done(selfBooked = false, days = "0.5 days"))
        rule.onNodeWithText("Annual leave request submitted for 0.5 days.").assertIsDisplayed()
    }

    @Test fun aSelfBookingShowsItsToast() {
        show(ready(), message = BookMessage.Done(selfBooked = true, days = "1 day"))
        rule.onNodeWithText("Annual leave booked for 1 day.").assertIsDisplayed()
    }

    @Test fun anErrorIsAnAlert() {
        show(ready(), message = BookMessage.Error("Connect to the internet to change this"))
        rule.onNodeWithText("Error").assertIsDisplayed()
        rule.onNodeWithText("Connect to the internet to change this").assertIsDisplayed()
        rule.onNodeWithTag("leave.ok").assertIsDisplayed()
    }

    @Test fun anErrorWithoutTheRulesSaysSo() {
        show(ready(), message = BookMessage.Error(null))
        rule.onNodeWithText("Couldn't load the rules — try again").assertIsDisplayed()
    }

    /** TalkBack reads a picked day as iOS `dayAccessibilityLabel`: "14 December 2026, selected, Full day". */
    @Test fun aPickedDayIsReadAsTheIPhoneReadsIt() {
        show(ready())
        rule.onNodeWithTag("leave.day.2026-12-14").assertContentDescriptionEquals("14 December 2026, selected, Full day")
        rule.onNodeWithTag("leave.day.2026-12-15").assertContentDescriptionEquals("15 December 2026, selected, AM")
    }

    /**
     * TalkBack reads a day that is not picked as iOS `dayAccessibilityLabel` (HolidayView.swift:1713-1733): its block
     * reason, else its `leaveDayKind`, else just the date. Never the day key or the raw kind ("2026-12-12 none").
     */
    @Test fun aDayNotPickedIsReadAsTheIPhoneReadsIt() {
        val kinds = mapOf(17 to "approvedHalf", 18 to "pendingFull", 21 to "pendingHalf")
        show(ready().copy(days = days.map { cell -> kinds[cell.day]?.let { cell.copy(kind = it) } ?: cell }))
        val expected = mapOf(
            "2026-12-12" to "12 December 2026, weekend, not bookable",
            "2026-12-25" to "25 December 2026, Christmas Day, bank holiday, not bookable",
            "2026-12-11" to "11 December 2026, approved full day",
            "2026-12-17" to "17 December 2026, approved half day",
            "2026-12-18" to "18 December 2026, pending",
            "2026-12-21" to "21 December 2026, pending",
            "2026-12-16" to "16 December 2026",
        )
        expected.forEach { (key, label) ->
            scrollTo("leave.day.$key")
            rule.onNodeWithTag("leave.day.$key").assertContentDescriptionEquals(label)
        }
    }

    /**
     * iOS's gradients (owner ruling 16 Dec, match the iPhone; AnnualLeaveDashboardUI.swift): an approved half day is split
     * along the diagonal, top left to bottom right (green top left, its tint bottom right), not top and bottom; a pending
     * half day is the amber tint all over, as any pending day (`faceVisual`); the legend has iOS's "Half day" swatch.
     */
    @Test fun halfDaysAndTheLegendDrawTheIphoneGradients() {
        val kinds = mapOf(17 to ("approvedHalf" to "approvedHalf"), 21 to ("pendingHalf" to "pending"))
        show(ready().copy(days = days.map { cell -> kinds[cell.day]?.let { (kind, colour) -> cell.copy(kind = kind, isSelected = false, colours = LeaveDayColours(colour, "selected")) } ?: cell }))
        scrollTo("leave.day.2026-12-17")
        val half = rule.onNodeWithTag("leave.day.2026-12-17").captureToImage().toPixelMap()
        fun at(px: PixelMap, x: Float, y: Float): Color = px[(px.width * x).toInt(), (px.height * y).toInt()]
        // Left and a little low: green under iOS's diagonal (it would be the tint under a top / bottom split).
        assertNear("approved half day, left", LeavePalette.ApprovedHalfFill, at(half, 0.15f, 0.6f))
        // Right and a little high: the tint under the diagonal (it would be green under a top / bottom split).
        assertNear("approved half day, right", LeavePalette.ApprovedTint, at(half, 0.85f, 0.4f))
        scrollTo("leave.day.2026-12-21")
        val pending = rule.onNodeWithTag("leave.day.2026-12-21").captureToImage().toPixelMap()
        assertNear("pending half day, top", LeavePalette.AmberTint, at(pending, 0.5f, 0.2f))
        assertNear("pending half day, bottom", LeavePalette.AmberTint, at(pending, 0.5f, 0.85f))
        scrollTo("leave.legend.halfDay")
        rule.onNodeWithTag("leave.legend.halfDay").assertIsDisplayed()
        rule.onNodeWithText("Half day").assertIsDisplayed()
    }

    /**
     * A day is drawn in the colour the rulebook gave it (`leaveCalendarDayColour`, 1.144.0 P20), not one worked out from
     * the day: a bank holiday with leave on it is a bank holiday (the rulebook's order, and iOS's), and a picked day is
     * blue. Before, Kotlin put the leave first.
     */
    @Test fun aDayIsDrawnInTheRulebooksColour() {
        val leaveOnABankHoliday = days.map { if (it.day == 25) it.copy(kind = "approvedFull") else it }
        show(ready().copy(days = leaveOnABankHoliday))
        val expected = mapOf(25 to LeavePalette.VioletTint, 11 to LeavePalette.ApprovedFill, 12 to LeavePalette.Weekend, 14 to LeavePalette.SelectedFill, 16 to LeavePalette.Card)
        for ((day, colour) in expected) {
            val tag = "leave.day.2026-12-%02d".format(day)
            scrollTo(tag)
            val px = rule.onNodeWithTag(tag).captureToImage().toPixelMap()
            assertNear("day $day", colour, px[(px.width * 0.2f).toInt(), (px.height * 0.5f).toInt()])
        }
        scrollTo("leave.day.2026-12-25")
        rule.onNodeWithTag("leave.day.2026-12-25.bankHoliday", useUnmergedTree = true).assertExists()
    }

    private fun assertNear(what: String, expected: Color, actual: Color) {
        val off = maxOf(abs(expected.red - actual.red), abs(expected.green - actual.green), abs(expected.blue - actual.blue))
        assertTrue("$what is $actual, not $expected", off <= 6f / 255f)
    }

    @Test fun aRequestStillQueuedSaysPendingSync() {
        show(ready().copy(requests = listOf(LeaveListRow("h9", "Thu 17 Dec · AM", "AM", "pending", "Pending approval", "amber", pendingSync = "Pending sync"))))
        scrollTo("leave.request.h9")
        rule.onNodeWithTag("leave.request.h9.pendingSync").assertIsDisplayed()
        rule.onNodeWithText("Pending sync").assertIsDisplayed()
    }

    /** Launch checklist 6.7: the whole section at 320 dp, in dark mode and at 2× text, nothing cut. */
    @Test fun bookTimeOffStaysWholeAtTheLargestTextInDarkModeAndOnASmallPhone() {
        val warning = "In Jan 2026 – Dec 2026 you have 0 days of annual leave left (after booked and pending), but this selection needs 2 days. You can still send it, and your line manager can allow it."
        rule.showUnderEachCondition(content = {
            AnnualLeaveContent(ready(book(noLineManagerNotice = true, preview = shown.copy(warning = warning))), onPage = {}, onMonth = {}, book = actions)
        }) { _ ->
            scrollTo("leave.book")
            rule.onNodeWithTag("leave.book.title").assertUsable().assertTextNotCut()
            rule.assertTextsNotCut("leave.book")
            listOf("leave.book.chip.2026-12-14", "leave.book.chip.2026-12-15", "leave.book.total", "leave.book.warning").forEach { tag ->
                scrollTo(tag)
                rule.onNodeWithTag(tag).assertUsable()
                rule.assertTextsNotCut(tag)
            }
            scrollTo("leave.paperplaneFill")
            rule.onNodeWithTag("leave.paperplaneFill").assertUsable()
            rule.assertTextsNotCut("leave.paperplaneFill")
            scrollTo("leave.day.2026-12-14")
            rule.onNodeWithTag("leave.day.2026-12-14").assertUsable()
            rule.assertTextsNotCut("leave.day.2026-12-14")
        }
    }

    /** Known issue #792: the summary's words have a Try again under them. */
    @Test fun aSummaryWithNoRulesAnswerHasATryAgain() {
        var asks = 0
        rule.setContent {
            CompositionLocalProvider(LocalAskAgain provides { asks++ }) {
                AnnualLeaveContent(ready(book(preview = BookPreviewUi.Unavailable)), onPage = {}, onMonth = {}, book = actions, tooltip = null, message = null)
            }
        }
        scrollTo("leave.book.retry")
        rule.onNodeWithTag("leave.book.retry").performClick()
        assertEquals(1, asks)
    }

    /**
     * Known issue #1227: days cannot be checked against leave that was not read. With a signal nothing can be sent until it is
     * here; without one the request waits and is checked before it is sent.
     */
    @Test fun daysThatCannotBeCheckedAreNotSentWithASignal() {
        var online by mutableStateOf(true)
        rule.setContent { WithSignal(online) { AnnualLeaveContent(ready(book().copy(leaveUnread = NotRead.WAITING)).copy(leaveUnread = NotRead.WAITING), onPage = {}, onMonth = {}, book = actions) } }
        scrollTo("leave.paperplaneFill")
        rule.onNodeWithTag("leave.book.notRead").assertTextEquals("Your annual leave hasn't loaded yet, so these days can't be checked. Try again when it has.")
        rule.onNodeWithTag("leave.paperplaneFill").assertIsNotEnabled()
        rule.runOnIdle { online = false }
        scrollTo("leave.paperplaneFill")
        rule.onNodeWithTag("leave.book.notRead").assertTextEquals("Your annual leave hasn't loaded on this phone. These days are checked against it before your request is sent.")
        rule.onNodeWithTag("leave.paperplaneFill").performClick()
        rule.runOnIdle { assertEquals(1, submits) }
    }
    /**
     * 1.201.0, point 7: picks of two leave years name each year. All of it is read, no word split, also at the largest text on
     * a small phone, and the days picked beside it (or above it) as well.
     */
    @Test fun twoLeaveYearsWrapWholeUnderEachCondition() {
        val both = shown.copy(total = "2", remainingAfter = "0.5 in Jan 2026 – Dec 2026, 23 in Jan 2027 – Dec 2027", over = false)
        rule.showUnderEachCondition(content = { AnnualLeaveContent(ready(book(preview = both)), onPage = {}, onMonth = {}, book = actions) }) {
            scrollTo("leave.book.total")
            rule.onNodeWithTag("leave.book.total", useUnmergedTree = true).assertUsable()
            rule.onNodeWithTag("leave.book.remainingAfter", useUnmergedTree = true).assertTextEquals(both.remainingAfter!!)
            rule.assertTextsNotCut("leave.book.total")
            // Neither lies over the other.
            val days = rule.onNodeWithTag("leave.book.totalDays", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            val after = rule.onNodeWithTag("leave.book.remainingAfter", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            assertTrue("$days and $after", days.right <= after.left || days.bottom <= after.top)
        }
    }

    /** One leave year: the figure stands at the card's far end, beside the days picked, as before. */
    @Test fun oneLeaveYearStaysBesideTheDaysPicked() {
        show(ready())
        scrollTo("leave.book.total")
        val card = rule.onNodeWithTag("leave.book.total", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val days = rule.onNodeWithTag("leave.book.totalDays", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val after = rule.onNodeWithTag("leave.book.remainingAfter", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertTrue("$days, $after in $card", days.right <= after.left && after.right > card.center.x)
    }
}
