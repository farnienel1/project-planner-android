package us.projectplanner.android.ui.schedule

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.offline.QueuedBookingChange
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.booking.BookingEditRouting
import us.projectplanner.android.ui.booking.PendingChangeUi
import us.projectplanner.android.ui.showUnderEachCondition

/**
 * My Schedule's manager-view row actions (wave 3 slice 3 part C3; iOS `MyScheduleBookingStripeRow`): the title and
 * "Edit" open Edit booking, the trash deletes at once, operative-mode rows stay read only, and a save or delete plays
 * its sound with no message (owner decision 14 Dec, Q22 and Q23: match the iPhone).
 */
@RunWith(AndroidJUnit4::class)
class MyScheduleEditContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val week = listOf("2026-12-07", "2026-12-08", "2026-12-09", "2026-12-10", "2026-12-11", "2026-12-12", "2026-12-13")
    private val labour = ScheduleBookingUi("b1", "labour", "C1 One", "07:30", "16:00", "8h", null, null, canEdit = true, canDelete = true)
    private val office = ScheduleBookingUi("m1", "office", "Office", "08:00", "16:30", "8h", null, null, canEdit = true, canDelete = false)
    private val locked = ScheduleBookingUi("m2", "custom", "Yard", "08:00", "12:00", "4h", null, null)

    private fun ready(operative: Boolean) = MyScheduleUi.Ready(
        operative = operative,
        selectedKey = "2026-12-08",
        todayKey = "2026-12-08",
        weekStartKey = "2026-12-07",
        weekEndKey = "2026-12-13",
        days = week.map { key ->
            ScheduleDayUi(
                dayKey = key,
                isToday = key == "2026-12-08",
                leaveSlot = null,
                leavePending = false,
                attendance = if (key == "2026-12-08") listOf(office, locked) else emptyList(),
                onSite = if (key == "2026-12-08") listOf(labour) else emptyList(),
            )
        },
        offline = false, noBookings = "No bookings".takeIf { operative },
    )

    private val edited = mutableListOf<String>()
    private val deleted = mutableListOf<String>()
    private val shown = mutableListOf<Long>()

    private fun show(ui: MyScheduleUi, notice: BookingEditRouting.Notice? = null) = rule.setContent {
        MyScheduleContent(
            ui,
            onClose = {},
            onShift = {},
            onSelect = {},
            onOpenWarnings = {},
            onEdit = { edited += it.id },
            onDelete = { deleted += it.id },
            notice = notice,
            onNoticeShown = { shown += it },
        )
    }

    private fun scrollTo(tag: String) = rule.onNodeWithTag("schedule.page").performScrollToNode(hasTestTag(tag))

    @Test fun theTitleAndEditOpenTheEditor() {
        show(ready(operative = false))
        rule.onNodeWithTag("schedule.booking.m1.edit", useUnmergedTree = true).performClick()
        rule.onNodeWithTag("schedule.booking.m1.open", useUnmergedTree = true).performClick()
        scrollTo("schedule.booking.b1")
        rule.onNodeWithTag("schedule.booking.b1.edit", useUnmergedTree = true).performClick()
        assertEquals(listOf("m1", "m1", "b1"), edited)
    }

    @Test fun onlyWhatTheRulebookAllowsIsShown() {
        show(ready(operative = false))
        // m1: `canWriteBooking` yes, `bookingRemoveAction` none: Edit, no trash. m2: neither.
        rule.onNodeWithTag("schedule.booking.m1.delete", useUnmergedTree = true).assertDoesNotExist()
        scrollTo("schedule.booking.m2")
        rule.onNodeWithTag("schedule.booking.m2.edit", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithTag("schedule.booking.m2.open", useUnmergedTree = true).assertDoesNotExist()
    }

    /**
     * Owner decision 14 Dec (Q22, match the iPhone): the row's trash deletes at once, with no question first, as iOS
     * (`MyScheduleView.swift:333–343` the trash, :1926–1931 and :1965–1970 its actions).
     */
    @Test fun theTrashDeletesAtOnce() {
        show(ready(operative = false))
        scrollTo("schedule.booking.b1")
        rule.onNodeWithTag("schedule.booking.b1.delete", useUnmergedTree = true).performClick()
        rule.waitForIdle()
        assertEquals(listOf("b1"), deleted)
        rule.onAllNodesWithText("Delete this booking?").assertCountEquals(0)
        rule.onAllNodes(hasTestTag("schedule.delete.sheet")).assertCountEquals(0)
    }

    @Test fun operativeRowsStayReadOnly() {
        show(ready(operative = true))
        scrollTo("schedule.booking.b1")
        rule.onNodeWithTag("schedule.booking.b1.edit", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithTag("schedule.booking.b1.delete", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithTag("schedule.booking.b1.open", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun aRefusedLabourDeleteIsAnAlert() {
        show(ready(operative = false), BookingEditRouting.Notice(7, BookingEditRouting.Outcome.NotDeleted(null), about = "Sam Lee, Wed 9 Dec"))
        rule.onNodeWithText("Booking not deleted").assertIsDisplayed()
        rule.onNodeWithText("Sam Lee, Wed 9 Dec\nThis booking could not be deleted.").assertIsDisplayed()
        rule.onNodeWithTag("schedule.noticeOK").performClick()
        assertEquals(listOf(7L), shown)
    }

    /**
     * Owner decision 14 Dec (Q23, match the iPhone): a delete plays its sound and haptic only (`MyScheduleView.swift:1929`,
     * `Feedback.play`); no message, and the notice is cleared. The clock is driven by hand so a snackbar would be read.
     */
    @Test fun aDeleteShowsNoMessage() {
        rule.mainClock.autoAdvance = false
        show(ready(operative = false), BookingEditRouting.Notice(3, BookingEditRouting.Outcome.Message(BookingEditRouting.MessageKind.DELETED)))
        rule.mainClock.advanceTimeBy(1_000)
        rule.onAllNodesWithText("Booking deleted").assertCountEquals(0)
        assertEquals(listOf(3L), shown)
    }

    /** Known issue #57: a delete on a day of a signed timesheet is iOS's "Booking deleted" alert with the rulebook's warning. */
    @Test fun aDeleteOnASignedTimesheetIsTheBookingDeletedAlert() {
        val warning = "This day is on a signed timesheet. If it has not been exported, it goes back to the person to review " +
            "and sign again. An exported timesheet does not change."
        show(ready(operative = false), BookingEditRouting.Notice(4, BookingEditRouting.Outcome.DeletedWithWarning(warning)))
        rule.onNodeWithText("Booking deleted").assertIsDisplayed()
        rule.onNodeWithText(warning).assertIsDisplayed()
        rule.onNodeWithTag("schedule.noticeOK").performClick()
        assertEquals(listOf(4L), shown)
    }

    /** A row whose booking has a change in the queue shows the rulebook's "Pending sync" (iOS `PendingSyncIndicator`). */
    private fun pending(operative: Boolean): MyScheduleUi.Ready {
        val base = ready(operative)
        return base.copy(
            pendingLabel = "Pending sync",
            days = base.days.map { d -> d.copy(onSite = d.onSite.map { it.copy(pendingSync = true) }) },
        )
    }

    @Test fun aRowWithAQueuedChangeShowsPendingSync() {
        show(pending(operative = false))
        rule.onNodeWithTag("schedule.booking.m1.pendingSync", useUnmergedTree = true).assertDoesNotExist()
        scrollTo("schedule.booking.b1")
        rule.onNodeWithTag("schedule.booking.b1.pendingSync", useUnmergedTree = true).assertIsDisplayed()
    }

    /** Operative-mode rows show it too (iOS passes `pendingSyncEntityId` there as well). */
    @Test fun anOperativeRowWithAQueuedChangeShowsPendingSync() {
        show(pending(operative = true))
        scrollTo("schedule.booking.b1")
        rule.onNodeWithTag("schedule.booking.b1.pendingSync", useUnmergedTree = true).assertIsDisplayed()
    }

    /** Known issue #53: a booking a queued Replace takes away says what replaces it, under each phone condition. */
    @Test fun aRowWithAQueuedChangeSaysWhatWillHappen() {
        val base = pending(operative = false)
        val ui = base.copy(days = base.days.map { d ->
            d.copy(onSite = d.onSite.map { it.copy(pendingChange = PendingChangeUi(QueuedBookingChange.Kind.REPLACE, "Tue 8 Dec · C2 Two · 07:30–16:00")) })
        })
        rule.showUnderEachCondition(content = {
            MyScheduleContent(ui, onClose = {}, onShift = {}, onSelect = {}, onOpenWarnings = {})
        }) { _ ->
            scrollTo("schedule.booking.b1")
            rule.onNodeWithTag("schedule.booking.b1.pendingSync.change", useUnmergedTree = true)
                .assertTextEquals("Replaced by: Tue 8 Dec · C2 Two · 07:30–16:00").assertTextNotCut()
        }
    }

    // MARK: - "+ Add booking" (iOS `dashedAddBookingButton`, Book yourself in)

    private val added = mutableListOf<String>()

    private fun showAdding(ui: MyScheduleUi) = rule.setContent {
        MyScheduleContent(ui, onClose = {}, onShift = {}, onSelect = {}, onOpenWarnings = {}, onAddBooking = { added += it })
    }

    @Test fun addBookingOpensBookYourselfOnTheDayShown() {
        showAdding(ready(operative = false))
        scrollTo("schedule.addBooking")
        rule.onNodeWithTag("schedule.addBooking").assertUsable().performClick()
        scrollTo("schedule.addBookingHint")
        rule.onNodeWithText("Tap + Add booking to choose company locations, projects, or small works.").assertIsDisplayed()
        assertEquals(listOf("2026-12-08"), added)
    }

    @Test fun theOperativeWeekHasNoAddBooking() {
        showAdding(ready(operative = true))
        rule.onNodeWithTag("schedule.addBooking").assertDoesNotExist()
        rule.onNodeWithTag("schedule.addBookingHint").assertDoesNotExist()
    }

    @Test fun addBookingUnderEachCondition() {
        rule.showUnderEachCondition(content = {
            MyScheduleContent(ready(operative = false), onClose = {}, onShift = {}, onSelect = {}, onOpenWarnings = {})
        }) { _ ->
            scrollTo("schedule.addBooking")
            rule.onNodeWithTag("schedule.addBooking").assertUsable()
            rule.assertTextsNotCut("schedule.addBooking")
            scrollTo("schedule.addBookingHint")
            rule.assertTextsNotCut("schedule.addBookingHint")
        }
    }

    // MARK: - "Book more than one day" (iOS `managerNavyHeader`'s pills, `selectedDates`)

    private var toggles = 0
    private var clears = 0
    private var messagesDone = 0

    private fun showMulti(ui: MyScheduleUi, message: String? = null) = rule.setContent {
        MyScheduleContent(
            ui, onClose = {}, onShift = {}, onSelect = {}, onOpenWarnings = {},
            onAddBooking = { added += it },
            onToggleMultiDay = { toggles++ },
            onClearDays = { clears++ },
            daysMessage = message,
            onDaysMessageDone = { messagesDone++ },
        )
    }

    @Test fun theManagerViewOffersBookMoreThanOneDay() {
        showMulti(ready(operative = false))
        rule.onNodeWithText("Book more than one day").assertIsDisplayed()
        rule.onNodeWithTag("schedule.clearDays").assertDoesNotExist()
        rule.onNodeWithTag("schedule.multiDay").assertUsable().performClick()
        assertEquals(1, toggles)
    }

    @Test fun withDaysPickedAddBookingBooksThemAll() {
        showMulti(ready(operative = false).copy(multiDays = listOf("2026-12-08", "2026-12-10")))
        rule.onNodeWithText("Booking 2 days").assertIsDisplayed()
        rule.onNodeWithTag("schedule.clearDays").assertUsable().performClick()
        assertEquals(1, clears)
        scrollTo("schedule.addBooking")
        rule.onNodeWithTag("schedule.addBooking").performClick()
        assertEquals(listOf("2026-12-08", "2026-12-10"), added)
    }

    /** iOS: "Booking \(max(selectedDates.count, 1)) days"; with none picked "+ Add booking" books the day shown. */
    @Test fun afterClearItReadsOneDayAndBooksTheDayShown() {
        showMulti(ready(operative = false).copy(multiDays = emptyList()))
        rule.onNodeWithText("Booking 1 day").assertIsDisplayed()
        scrollTo("schedule.addBooking")
        rule.onNodeWithTag("schedule.addBooking").performClick()
        assertEquals(listOf("2026-12-08"), added)
    }

    @Test fun theOperativeWeekHasNoMultiDayPills() {
        showMulti(ready(operative = true))
        rule.onNodeWithTag("schedule.multiDay").assertDoesNotExist()
    }

    @Test fun aMixOfWeekdaysAndWeekendShowsChooseDays() {
        showMulti(ready(operative = false).copy(multiDays = listOf("2026-12-08")), message = "Weekends cannot be booked alongside Weekdays.")
        rule.onNodeWithText("Choose days").assertIsDisplayed()
        rule.onNodeWithText("Weekends cannot be booked alongside Weekdays.").assertIsDisplayed()
        rule.onNodeWithTag("schedule.daysMessage.ok").performClick()
        assertEquals(1, messagesDone)
    }

    @Test fun multiDayPillsUnderEachCondition() {
        rule.showUnderEachCondition(content = {
            MyScheduleContent(
                ready(operative = false).copy(multiDays = listOf("2026-12-08", "2026-12-10")),
                onClose = {}, onShift = {}, onSelect = {}, onOpenWarnings = {},
            )
        }) { _ ->
            rule.onNodeWithTag("schedule.multiDay").assertUsable()
            rule.onNodeWithTag("schedule.clearDays").assertUsable()
            rule.assertTextsNotCut("schedule.multiDay")
            rule.assertTextsNotCut("schedule.clearDays")
        }
    }
}
