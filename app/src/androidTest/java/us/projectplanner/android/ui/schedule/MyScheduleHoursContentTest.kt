package us.projectplanner.android.ui.schedule

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.rulebook.ScheduleDayBreak
import us.projectplanner.android.rulebook.DayTotalHours
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.showUnderEachCondition

/** My Schedule's header figures and "Total hours" card (iOS `managerNavyHeader`, `operativeNavyHeader`, `MyScheduleTodaysHoursCard`). */
@RunWith(AndroidJUnit4::class)
class MyScheduleHoursContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val today = "2026-12-08"
    private val week = listOf("2026-12-07", today, "2026-12-09", "2026-12-10", "2026-12-11", "2026-12-12", "2026-12-13")
    private val labour = ScheduleBookingUi("b1", "labour", "C1 One", "07:30", "18:00", "11h", null, null)
    private val office = ScheduleBookingUi("m1", "office", "Office", "08:00", "16:30", "8h", null, null)
    private val hours = DayTotalHours("11", "07:30", "16:00", "8", "incl. 2h OT × 1.5 = 3h", ScheduleDayBreak("30", "12:00", "12:30", 720, 750))
    private val booked = ScheduleHoursUi(
        hours, listOf(ScheduleHoursPiece(450, 960, false), ScheduleHoursPiece(960, 1080, true)), hours.unpaidBreak, ScheduleHoursPiece(720, 750, false), leaveSlot = null,
    )

    private fun ready(operative: Boolean, card: ScheduleHoursUi = booked, leaveSlot: String? = null, pending: Boolean = false) = MyScheduleUi.Ready(
        operative = operative, selectedKey = today, todayKey = today, weekStartKey = week.first(), weekEndKey = week.last(),
        days = week.map { key ->
            val shown = key == today
            ScheduleDayUi(
                dayKey = key, isToday = shown,
                leaveSlot = if (shown) leaveSlot else if (key == "2026-12-11") "Full day" else null,
                leavePending = shown && pending,
                attendance = if (key == "2026-12-10") listOf(office) else emptyList(),
                onSite = if (shown) listOf(labour) else emptyList(),
                hours = if (shown) card else card.copy(hours = hours.copy(totalText = "0", overtimeText = null), pieces = emptyList(), unpaidBreak = null, breakPiece = null),
            )
        },
        offline = false, noBookings = "No bookings".takeIf { operative },
    )

    private fun show(ui: MyScheduleUi) = rule.setContent { MyScheduleContent(ui, onClose = {}, onShift = {}, onSelect = {}, onOpenWarnings = {}) }

    private fun scrollTo(tag: String) = rule.onNodeWithTag("schedule.page").performScrollToNode(hasTestTag(tag))

    @Test fun aManagersDayShowsItsFiguresAndHours() {
        show(ready(operative = false))
        rule.onNodeWithTag("schedule.stat.bookings").assertIsDisplayed()
        rule.onNodeWithText("Booking").assertIsDisplayed()
        rule.onNodeWithText("Total hrs").assertIsDisplayed()
        rule.onNodeWithText("2/7").assertIsDisplayed()
        rule.onNodeWithText("Days booked this week").assertIsDisplayed()
        scrollTo("schedule.hours.$today")
        rule.onNodeWithTag("schedule.hours.standard", useUnmergedTree = true).assertTextEquals("Standard 07:30–16:00 · 8 hrs")
        rule.onNodeWithTag("schedule.hours.total", useUnmergedTree = true).assertTextEquals("11")
        rule.onNodeWithTag("schedule.hours.onBar", useUnmergedTree = true).assertTextEquals("11h")
        rule.onNodeWithTag("schedule.hours.overtime", useUnmergedTree = true).assertTextEquals("incl. 2h OT × 1.5 = 3h")
        rule.onNodeWithTag("schedule.hours.break", useUnmergedTree = true).assertTextEquals("30-minute unpaid break (12:00–12:30)")
    }

    @Test fun anOwnWeekCountsDaysBookingsAndLeave() {
        show(ready(operative = true))
        rule.onNodeWithText("2/7").assertIsDisplayed()
        rule.onNodeWithText("Days booked").assertIsDisplayed()
        rule.onNodeWithText("Bookings").assertIsDisplayed()
        rule.onNodeWithText("Day on leave").assertIsDisplayed()
        scrollTo("schedule.hours.$today")
        rule.onNodeWithTag("schedule.hours.$today").assertIsDisplayed()
        // iOS :3189: a day with nothing booked has no hours card.
        rule.onNodeWithTag("schedule.hours.2026-12-09").assertDoesNotExist()
    }

    /** A day of two bookings with overtime: the rulebook's one [line] for the day under [total], and each booking's own pill. */
    private fun twoWithOvertime(total: String, line: String) =
        ready(operative = false, booked.copy(hours = hours.copy(totalText = total, overtimeText = line))).let { ui ->
            val rows = listOf(labour.copy(overtime = "2h × 1.5 = 3h"), labour.copy(id = "b2", overtime = "2h × 2 = 4h"))
            ui.copy(days = ui.days.map { if (it.dayKey == today) it.copy(onSite = rows) else it })
        }

    @Test fun aDayOfTwoOvertimeBookingsHasOneLineUnderItsTotal() {
        show(twoWithOvertime("7", "incl. 4h OT"))
        scrollTo("schedule.hours.$today")
        rule.onNodeWithTag("schedule.hours.total", useUnmergedTree = true).assertTextEquals("7")
        rule.onNodeWithTag("schedule.hours.overtime", useUnmergedTree = true).assertTextEquals("incl. 4h OT")
        for ((id, words) in listOf("b1" to "OT 2h × 1.5 = 3h", "b2" to "OT 2h × 2 = 4h")) {
            scrollTo("schedule.booking.$id")
            rule.onNodeWithTag("schedule.booking.$id.ot", useUnmergedTree = true).assertTextEquals(words)
        }
    }

    /** The longest line the rulebook gives: one rate, with a break worked in the overtime. */
    @Test fun aDayOfTwoOvertimeBookingsUnderEachCondition() {
        rule.showUnderEachCondition(content = {
            MyScheduleContent(twoWithOvertime("14.5", "incl. 7.5h OT × 2 − 0.5h break = 14.5h"), onClose = {}, onShift = {}, onSelect = {}, onOpenWarnings = {})
        }) { _ ->
            scrollTo("schedule.hours.$today")
            rule.assertTextsNotCut("schedule.hours.$today")
        }
    }

    @Test fun aFullDayOfLeaveFillsTheBar() {
        show(ready(operative = false, booked.copy(leaveSlot = "FULL DAY"), leaveSlot = "Full day"))
        scrollTo("schedule.hours.$today")
        rule.onNodeWithTag("schedule.hours.leave", useUnmergedTree = true).assertTextEquals("Annual Leave - Full day")
        rule.onNodeWithTag("schedule.hours.standard", useUnmergedTree = true).assertTextEquals("Standard 07:30–16:00")
        rule.onNodeWithTag("schedule.hours.total", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun aPendingAfternoonFillsTheSecondHalf() {
        show(ready(operative = false, booked.copy(leaveSlot = "PM"), leaveSlot = "PM 11:45–16:00", pending = true))
        scrollTo("schedule.hours.$today")
        rule.onNodeWithTag("schedule.hours.leave.PM", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("schedule.hours.leave.AM", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithTag("schedule.hours.leave", useUnmergedTree = true).assertTextEquals("Pending Annual Leave - PM 11:45–16:00")
    }

    @Test fun theHoursAndFiguresUnderEachCondition() {
        rule.showUnderEachCondition(content = {
            MyScheduleContent(ready(operative = false), onClose = {}, onShift = {}, onSelect = {}, onOpenWarnings = {})
        }) { _ ->
            for (stat in listOf("bookings", "hours", "days")) rule.assertTextsNotCut("schedule.stat.$stat")
            scrollTo("schedule.hours.$today")
            rule.assertTextsNotCut("schedule.hours.$today")
        }
    }

    @Test fun aHalfDayOfLeaveUnderEachCondition() {
        rule.showUnderEachCondition(content = {
            MyScheduleContent(
                ready(operative = true, booked.copy(leaveSlot = "AM"), leaveSlot = "AM 07:30–11:45", pending = true),
                onClose = {}, onShift = {}, onSelect = {}, onOpenWarnings = {},
            )
        }) { _ ->
            for (stat in listOf("bookings", "leave", "days")) rule.assertTextsNotCut("schedule.stat.$stat")
            scrollTo("schedule.hours.$today")
            rule.assertTextsNotCut("schedule.hours.$today")
        }
    }
}
