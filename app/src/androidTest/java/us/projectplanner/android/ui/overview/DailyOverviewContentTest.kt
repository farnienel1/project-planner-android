package us.projectplanner.android.ui.overview

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.ui.booking.BookingEditRouting
import us.projectplanner.android.ui.PhoneCondition
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.textOf
import us.projectplanner.android.ui.assertTextNotCut

@RunWith(AndroidJUnit4::class)
class DailyOverviewContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val person = PersonRow("b1", "Ollie Op", "OO", "07:30–16:00", "8h", "labour")

    private fun view(isToday: Boolean = true, leave: List<LeaveRow>? = emptyList(), offline: Boolean = false) = OverviewView(
        dayKey = "2026-12-08", dayLabel = "Tuesday, 8 December 2026", isToday = isToday, labourHoursText = "16",
        standardHoursText = "15.5", standardLabel = "Standard hrs", standardHint = null, overtimeText = "0.5h",
        peopleCount = 2, jobsCount = 1, bookedPeopleCount = 2, unbookedCount = 1, unbookedNames = listOf("Una Booked"),
        officeCount = 0, wfhCount = 0, onSiteCount = 2, leaveCover = emptyList(), leave = leave, otherGroups = emptyList(),
        siteSurvey = emptyList(), jobs = listOf(JobCard("job-1", "job-1", "J100", "High St", false, "16h booked", listOf(person))),
        empty = false, fromCache = false, offline = offline,
    )

    private var backs = 0
    private var nexts = 0
    private var todays = 0
    private var closes = 0

    private fun show(ui: OverviewUi) = rule.setContent {
        DailyOverviewContent(ui, onClose = { closes++ }, onToday = { todays++ }, onBack = { backs++ }, onNext = { nexts++ })
    }

    @Test fun theDayShowsTheRulebooksFiguresAndRows() {
        show(OverviewUi.Ready(view()))
        rule.onNodeWithTag("dailyOverview.dayLabel", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("Tuesday, 8 December 2026").assertIsDisplayed()
        rule.onNodeWithText("16h").assertIsDisplayed()
        rule.onNodeWithText("1 unbooked").assertIsDisplayed()
        rule.onNodeWithText("Standard hrs").assertIsDisplayed()
        rule.onNodeWithTag("dailyOverview.unbooked").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Una Booked").assertIsDisplayed()
        rule.onNodeWithTag("dailyOverview.job.job-1").performScrollTo()
        rule.onNodeWithText("J100 · High St").assertIsDisplayed()
        rule.onNodeWithText("Ollie Op").assertIsDisplayed()
        rule.onNodeWithText("8h").assertIsDisplayed()
    }

    @Test fun theDayPickerAndCloseCallBack() {
        show(OverviewUi.Ready(view(isToday = false)))
        rule.onNodeWithTag("dailyOverview.back").performClick()
        rule.onNodeWithTag("dailyOverview.chevronRight").performClick()
        rule.onNodeWithTag("dailyOverview.today").performClick()
        rule.onNodeWithTag("dailyOverview.close").performClick()
        assertEquals(listOf(1, 1, 1, 1), listOf(backs, nexts, todays, closes))
    }

    @Test fun todayHasNoTodayButton() {
        show(OverviewUi.Ready(view(isToday = true)))
        rule.onNodeWithTag("dailyOverview.today").assertDoesNotExist()
    }

    @Test fun leaveThatCouldNotBeWorkedOutSaysSo() {
        show(OverviewUi.Ready(view(leave = null)))
        rule.onNodeWithTag("dailyOverview.leaveUnavailable").performScrollTo().assertIsDisplayed()
    }

    @Test fun leaveRowsShowTheSlot() {
        show(OverviewUi.Ready(view(leave = listOf(LeaveRow("h1", "Ann Leave", "AM 07:30–11:45"), LeaveRow("h2", null, "Full day")))))
        rule.onNodeWithText("Ann Leave").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("On annual leave · AM 07:30–11:45").assertIsDisplayed()
        rule.onNodeWithText("Unknown person").assertIsDisplayed()
    }

    @Test fun offlineShowsLastUpdated() {
        show(OverviewUi.Ready(view(offline = true)))
        rule.onNodeWithTag("dailyOverview.lastUpdated").assertIsDisplayed()
    }

    /** Known issue #9: when the bank holidays could not be loaded the day still shows, with a notice. */
    @Test fun missingBankHolidaysSaySo() {
        show(OverviewUi.Ready(view().copy(holidaysMissing = true)))
        rule.onNodeWithTag("dailyOverview.holidaysMissing").performScrollTo().assertIsDisplayed()
    }

    @Test fun loadedBankHolidaysShowNoNotice() {
        show(OverviewUi.Ready(view()))
        rule.onNodeWithTag("dailyOverview.holidaysMissing").assertDoesNotExist()
    }

    // MARK: - Edit booking (wave 3 slice 3C1)

    private val edits = mutableListOf<String>()
    private var noticesShown = 0

    private fun showEditable(ui: OverviewUi, notice: BookingEditRouting.Outcome? = null) = rule.setContent {
        DailyOverviewContent(
            ui, onClose = {}, onToday = {}, onBack = {}, onNext = {},
            onEditRow = { edits += it }, notice = notice?.let { BookingEditRouting.Notice(1, it) },
            onNoticeShown = { id -> assertEquals(1L, id); noticesShown++ },
        )
    }

    @Test fun aRowTheRulebookLetsYouEditOpensEditBooking() {
        showEditable(OverviewUi.Ready(view().copy(editableRowIds = setOf("b1"))))
        rule.onNodeWithTag("dailyOverview.row.b1").performScrollTo().performClick()
        assertEquals(listOf("b1"), edits)
    }

    @Test fun aRowTheRulebookDoesNotLetYouEditIsReadOnly() {
        showEditable(OverviewUi.Ready(view()))
        rule.onNodeWithTag("dailyOverview.row.b1").performScrollTo().assertHasNoClickAction()
    }

    /** The snackbar stays up for its short duration; the clock is driven by hand so it is read while showing. */
    @Test fun aSavedBookingShowsAMessage() {
        rule.mainClock.autoAdvance = false
        showEditable(OverviewUi.Ready(view()), BookingEditRouting.Outcome.Message(BookingEditRouting.MessageKind.SAVED))
        rule.mainClock.advanceTimeBy(1_000)
        rule.onNodeWithText("Booking saved").assertIsDisplayed()
    }

    @Test fun aRefusalsOwnTextIsTheMessage() {
        rule.mainClock.autoAdvance = false
        showEditable(OverviewUi.Ready(view()), BookingEditRouting.Outcome.Message(BookingEditRouting.MessageKind.TEXT, "Ask the office."))
        rule.mainClock.advanceTimeBy(1_000)
        rule.onNodeWithText("Ask the office.").assertIsDisplayed()
    }

    @Test fun aRefusedDeleteIsTheBookingNotDeletedAlert() {
        showEditable(OverviewUi.Ready(view()), BookingEditRouting.Outcome.NotDeleted(null))
        rule.onNodeWithText("Booking not deleted").assertIsDisplayed()
        rule.onNodeWithText("This booking could not be deleted.").assertIsDisplayed()
        rule.onNodeWithTag("dailyOverview.noticeOK").performClick()
        assertEquals(1, noticesShown)
    }

    /** Known issue #57: a delete on a day of a signed timesheet is iOS's "Booking deleted" alert with the rulebook's warning. */
    @Test fun aDeleteOnASignedTimesheetIsTheBookingDeletedAlert() {
        val warning = "This day is on a signed timesheet. If it has not been exported, it goes back to the person to review " +
            "and sign again. An exported timesheet does not change."
        showEditable(OverviewUi.Ready(view()), BookingEditRouting.Outcome.DeletedWithWarning(warning))
        rule.onNodeWithText("Booking deleted").assertIsDisplayed()
        rule.onNodeWithText(warning).assertIsDisplayed()
        rule.onNodeWithTag("dailyOverview.noticeOK").performClick()
        assertEquals(1, noticesShown)
    }

    /** A row whose booking still has a change on this phone shows the rulebook's "Pending sync" (iOS `PendingSyncIndicator`). */
    @Test fun aRowWithAQueuedChangeShowsPendingSync() {
        showEditable(OverviewUi.Ready(view().copy(editableRowIds = setOf("b1"), pendingRowIds = setOf("b1"), pendingLabel = "Pending sync")))
        rule.onNodeWithTag("dailyOverview.row.b1").performScrollTo()
        rule.onNodeWithTag("dailyOverview.row.b1.pendingSync", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("Pending sync", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test fun noQueuedChangeOrNoLabelShowsNoMark() {
        showEditable(OverviewUi.Ready(view().copy(pendingRowIds = setOf("b1"), pendingLabel = null)))
        rule.onNodeWithTag("dailyOverview.row.b1").performScrollTo()
        rule.onNodeWithTag("dailyOverview.row.b1.pendingSync", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun noRulesSaysSoAndGuessesNothing() {
        show(OverviewUi.RulesUnavailable)
        rule.onNodeWithText("Couldn't load the rules — try again").assertIsDisplayed()
        rule.onNodeWithTag("dailyOverview.hours").assertDoesNotExist()
    }

    /**
     * Launch checklist 6.7: at the largest text, in dark mode, on a small phone and all together, the top buttons
     * (close, Today, previous and next day) can be seen and pressed, and the figures and a job's people can be
     * scrolled to.
     */
    @Test fun staysUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        rule.showUnderEachCondition(content = {
            DailyOverviewContent(
                OverviewUi.Ready(view(isToday = false)),
                onClose = { closes++ }, onToday = { todays++ }, onBack = { backs++ }, onNext = { nexts++ },
            )
        }) { condition ->
            rule.onNodeWithTag("dailyOverview.close").assertUsable().performClick()
            rule.onNodeWithTag("dailyOverview.today").assertUsable().performClick()
            rule.textOf("dailyOverview.today").assertTextNotCut()
            rule.onNodeWithTag("dailyOverview.viewByDate").assertUsable()
            rule.textOf("dailyOverview.viewByDate").assertTextNotCut()
            rule.onNodeWithTag("dailyOverview.back").assertUsable().performClick()
            rule.onNodeWithTag("dailyOverview.chevronRight").assertUsable().performClick()
            rule.onNodeWithTag("dailyOverview.dayLabel", useUnmergedTree = true).assertUsable()
            if (condition.dark) rule.onNodeWithTag("dailyOverview.dayLabel", useUnmergedTree = true).assertStandsOutInDark()
            rule.onNodeWithTag("dailyOverview.hours").assertUsable().assertTextNotCut()
            rule.onNodeWithText("Standard hrs").assertUsable()
            rule.onNodeWithTag("dailyOverview.job.job-1").assertUsable()
            rule.onNodeWithText("Ollie Op").assertUsable()
            if (condition.dark) rule.onNodeWithText("Ollie Op").assertStandsOutInDark()
        }
        val times = PhoneCondition.entries.size
        assertEquals(listOf(times, times, times, times), listOf(closes, todays, backs, nexts))
    }
}
