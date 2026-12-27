package us.projectplanner.android.ui.overview

import androidx.compose.ui.Modifier
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertTextContains
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.data.offline.QueuedBookingChange
import us.projectplanner.android.ui.booking.BookingEditRouting
import us.projectplanner.android.ui.PhoneCondition
import us.projectplanner.android.ui.offline.WithSignal
import us.projectplanner.android.ui.showAtNormalTextOn
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.assertTextMatchesIosLimit
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.textOf
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.booking.PendingChangeUi
import us.projectplanner.android.ui.offline.assertSaysLastUpdatedOffline
import androidx.compose.ui.unit.sp
import us.projectplanner.android.ui.assertTextSize
import us.projectplanner.android.ui.theme.ProjectPlannerTheme

@RunWith(AndroidJUnit4::class)
class DailyOverviewContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val person = PersonRow("b1", "Ollie Op", "OO", "07:30–16:00", "8h", "labour", personKey = "P1", tone = "standard")

    private fun view(isToday: Boolean = true, leave: List<LeaveRow>? = emptyList(), offline: Boolean = false) = OverviewView(
        dayKey = "2026-12-08", dayLabel = "Tuesday, 8 December 2026", isToday = isToday, labourHoursText = "16",
        standardHoursText = "15.5", standardLabel = "Standard hrs", standardHint = null, overtimeText = null, overtimeHoursText = "0.5",
        peopleCount = 2, jobsCount = 1, bookedPeopleCount = 2, unbookedCount = 1, unbookedNames = listOf("Una Booked"),
        officeCount = 0, wfhCount = 0, onSiteCount = 2, leaveCover = emptyList(), leave = leave, otherGroups = emptyList(),
        siteSurvey = emptyList(), jobs = listOf(JobCard("job-1", "job-1", "J100", "High St", false, "16h booked", listOf(person))),
        empty = false, fromCache = false, offline = offline, halfDayUnbookedTitle = "Half-day unbooked",
        legend = listOf("Standard", "Std + OT", "OT only", "Ann. leave", "Half day"),
        initials = mapOf("Una Booked" to "UB", "Bea Bee" to "BB", "Ann Leave" to "AL"),
    )

    private var backs = 0
    private var nexts = 0
    private var closes = 0

    private fun show(ui: OverviewUi) = rule.setContent {
        DailyOverviewContent(ui, onClose = { closes++ }, onBack = { backs++ }, onNext = { nexts++ })
    }

    /**
     * Not synced's "Open day" by somebody who may not see Daily Overview: the page closes, once, where it said it was loading for
     * ever. While it is not known yet, and for whoever may see it, the page stays.
     */
    @Test fun whoeverMayNotSeeItHasThePageClosed() {
        var canOpen by mutableStateOf<Boolean?>(null)
        rule.setContent {
            DailyOverviewGate(canOpen, onClose = { closes++ }) { DailyOverviewContent(OverviewUi.Loading, onClose = {}, onBack = {}, onNext = {}) }
        }
        rule.onNodeWithTag("dailyOverview").assertExists()
        rule.runOnIdle { canOpen = true }
        rule.onNodeWithTag("dailyOverview").assertExists()
        rule.runOnIdle { assertEquals(0, closes); canOpen = false }
        rule.onNodeWithTag("dailyOverview").assertDoesNotExist()
        rule.runOnIdle { assertEquals(1, closes) }
    }

    /** iOS starts the day's name at `.title2`, 22 (DailyOverviewView.swift:315–320), and makes it smaller only when it does not fit. */
    @Test fun theDaysNameStartsAtTheIphonesSize() {
        rule.setContent { ProjectPlannerTheme { DailyOverviewContent(OverviewUi.Ready(view().copy(dayLabel = "Tue 8")), onClose = {}, onBack = {}, onNext = {}) } }
        rule.assertTextSize("dailyOverview.dayLabel", 22.sp)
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
        rule.onNodeWithText("J100").assertIsDisplayed()
        rule.onNodeWithText("High St").assertIsDisplayed()
        rule.onNodeWithText("1 person · 16h booked").assertIsDisplayed()
        rule.onNodeWithText("Ollie Op").assertIsDisplayed()
        rule.onNodeWithText("8h").assertIsDisplayed()
        rule.onNodeWithTag("dailyOverview.row.b1.type", useUnmergedTree = true).assertTextEquals("Standard")
        rule.onNodeWithTag("dailyOverview.annualLeave").assertDoesNotExist()
    }

    /** RULEBOOK §6: while a booking list is still coming the unbooked figure is "…", and what has come shows. */
    @Test fun theUnbookedFigureWaitsForTheBookings() {
        show(OverviewUi.Ready(view().copy(unbookedKnown = false, unbookedCount = 0, unbookedNames = emptyList())))
        rule.onNodeWithTag("dailyOverview.bookedUnbooked").assertTextEquals("2 booked · … unbooked")
        rule.onNodeWithTag("dailyOverview.unbooked").assertDoesNotExist()
        rule.onNodeWithText("Ollie Op").performScrollTo().assertIsDisplayed()
    }

    /** iOS `overtimeStatText`: the rulebook's sum, else its clock hours; the hint shows on a set-window weekend day. */
    @Test fun theOvertimeAndWeekendWindowFigures() {
        var shown by mutableStateOf(view())
        rule.setContent { DailyOverviewContent(OverviewUi.Ready(shown), onClose = {}, onBack = {}, onNext = {}) }
        rule.onNodeWithText("0.5h OT").assertIsDisplayed()
        rule.onNodeWithTag("dailyOverview.standardHint", useUnmergedTree = true).assertDoesNotExist()
        rule.runOnIdle { shown = view().copy(overtimeText = "4.5h OT × 1.5 = 6.75h", standardLabel = "Weekend window hrs", standardHint = "07:30–13:00 counts as a full day") }
        rule.onNodeWithText("4.5h OT × 1.5 = 6.75h").assertIsDisplayed()
        rule.onNodeWithText("07:30–13:00 counts as a full day").assertIsDisplayed()
    }

    /** iOS `otherScheduleRevampSection`: one card, each place under its own header, and how many different people. */
    @Test fun otherPlacesShareACardAndCountEachPersonOnce() {
        val office = PersonRow("m1", "Mia Man", "MM", "AM 07:30–11:45", "4h", "manager", personKey = "P2", tone = "halfDay")
        val home = PersonRow("m2", "Mia Man", "MM", "17:00–19:00", "2h", "manager", personKey = "P2", tone = "otOnly", overtimeColour = true)
        show(OverviewUi.Ready(view().copy(otherGroups = listOf(PlaceGroup("office", "Office", listOf(office)), PlaceGroup("working_from_home", "Working from home", listOf(home))))))
        rule.onNodeWithTag("dailyOverview.other").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("1 person").assertExists()
        rule.onAllNodesWithText("Managers / admins").assertCountEquals(2)
        rule.onNodeWithTag("dailyOverview.row.m1.type", useUnmergedTree = true).assertTextEquals("Half day")
        rule.onNodeWithTag("dailyOverview.row.m2.type", useUnmergedTree = true).assertTextEquals("OT only")
        rule.onNodeWithTag("dailyOverview.row.m1").assertHasNoClickAction()
    }

    @Test fun aDayWithNothingSaysNoBookings() {
        show(OverviewUi.Ready(view().copy(jobs = emptyList(), unbookedNames = emptyList(), unbookedCount = 0, empty = true)))
        rule.onNodeWithTag("dailyOverview.empty").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("No bookings").assertIsDisplayed()
    }

    /** One of the booking lists could not be read: "No bookings" would be a guess. */
    @Test fun aDayWhoseBookingsWereNotReadNeverSaysNoBookings() {
        show(OverviewUi.Ready(view().copy(jobs = emptyList(), unbookedNames = emptyList(), unbookedCount = 0, empty = true, bookingsUnread = NotRead.FAILED)))
        rule.onNodeWithTag("dailyOverview.bookings.notRead").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("dailyOverview.empty").assertDoesNotExist()
    }

    /** Row 1784: the firms' bookings could not be read. Said under the day's bookings, and in place of "No bookings". */
    @Test fun aDayWhoseFirmsBookingsWereNotReadSaysSo() {
        var shown by mutableStateOf(view().copy(subcontractorBookingsUnread = NotRead.FAILED))
        var online by mutableStateOf(true)
        rule.setContent { WithSignal(online) { Column(Modifier.verticalScroll(rememberScrollState())) { OverviewBody(shown) } } }
        rule.onNodeWithText("Sub contractor bookings").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("dailyOverview.subcontractorBookings.notRead").performScrollTo().assertIsDisplayed()
        shown = shown.copy(jobs = emptyList(), unbookedNames = emptyList(), unbookedCount = 0, empty = true)
        rule.waitForIdle()
        rule.onNodeWithTag("dailyOverview.subcontractorBookings.notRead").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("dailyOverview.empty").assertDoesNotExist()
        // None here and no answer yet: a company that books no firms would read it on every day without a signal.
        for ((unread, signal) in listOf(NotRead.WAITING to false, NotRead.WAITING to true, null to true)) {
            shown = shown.copy(subcontractorBookingsUnread = unread)
            online = signal
            rule.waitForIdle()
            rule.onNodeWithText("Sub contractor bookings").assertDoesNotExist()
            rule.onNodeWithTag("dailyOverview.empty").performScrollTo().assertIsDisplayed()
        }
    }

    @Test fun theDayPickerAndCloseCallBack() {
        show(OverviewUi.Ready(view(isToday = false)))
        rule.onNodeWithTag("dailyOverview.back").performClick()
        rule.onNodeWithTag("dailyOverview.chevronRight").performClick()
        rule.onNodeWithTag("dailyOverview.close").performClick()
        assertEquals(listOf(1, 1, 1), listOf(backs, nexts, closes))
    }

    /** Known issue #677 (4): the iPhone has the arrows and "View by date" only. */
    @Test fun noDayHasATodayButton() {
        show(OverviewUi.Ready(view(isToday = false)))
        rule.onNodeWithTag("dailyOverview.today").assertDoesNotExist()
        rule.onNodeWithTag("dailyOverview.viewByDate").assertIsDisplayed()
    }

    @Test fun leaveThatCouldNotBeWorkedOutSaysSo() {
        show(OverviewUi.Ready(view(leave = null)))
        rule.onNodeWithTag("dailyOverview.leaveUnavailable").performScrollTo().assertIsDisplayed()
            .assertTextEquals("Annual leave for this day could not be worked out. Try again shortly.")
    }

    @Test fun leaveRowsShowTheSlot() {
        show(OverviewUi.Ready(view(leave = listOf(LeaveRow("h1", "Ann Leave", "AM 07:30–11:45"), LeaveRow("h2", "Unknown person", "Full day")))))
        rule.onNodeWithText("Ann Leave").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Annual leave · AM 07:30–11:45").assertIsDisplayed()
        rule.onNodeWithText("Unknown person").assertIsDisplayed()
    }

    @Test fun offlineShowsLastUpdated() {
        show(OverviewUi.Ready(view(offline = true)))
        rule.onNodeWithTag("dailyOverview.lastUpdated").assertIsDisplayed()
    }

    /** Known issue #970, as iOS: without a connection the day says when its rows are from, complete or not. */
    @Test fun offlineSaysWhenTheRowsAreFrom() = rule.assertSaysLastUpdatedOffline("dailyOverview.lastUpdated") {
        DailyOverviewContent(OverviewUi.Ready(view()), onClose = {}, onBack = {}, onNext = {})
    }

    /** Q149, as the website and the iPhone: with bank holidays that could not be loaded the page works, and says nothing of it. */
    @Test fun missingBankHolidaysLeaveThePageUsable() {
        show(OverviewUi.Ready(view().copy(holidaysMissing = true)))
        rule.onNodeWithText("Bank holidays could not be loaded", substring = true).assertDoesNotExist()
        rule.onNodeWithTag("dailyOverview.chevronRight").performClick()
        assertEquals(1, nexts)
        rule.onNodeWithTag("dailyOverview.unbooked").performScrollTo().assertIsDisplayed()
    }

    // MARK: - Edit booking (wave 3 slice 3C1)

    private val edits = mutableListOf<String>()
    private var noticesShown = 0

    private fun showEditable(ui: OverviewUi, notice: BookingEditRouting.Outcome? = null, about: String? = null) = rule.setContent {
        DailyOverviewContent(
            ui, onClose = {}, onBack = {}, onNext = {},
            onEditRow = { edits += it }, notice = notice?.let { BookingEditRouting.Notice(1, it, about) },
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

    /**
     * Owner decision 14 Dec (Q23, match the iPhone): a save, a delete or a refusal plays its sound and haptic only, as
     * iOS (`DailyOverviewView.swift:1290–1293`, :1076–1079, `Feedback.play`); no message is shown, and the notice is
     * cleared. The clock is driven by hand so a snackbar would be read while showing.
     */
    @Test fun aSaveDeleteOrRefusalShowsNoMessage() {
        rule.mainClock.autoAdvance = false
        var outcome by mutableStateOf<BookingEditRouting.Outcome?>(null)
        var id = 0L
        rule.setContent {
            DailyOverviewContent(
                OverviewUi.Ready(view()), onClose = {}, onBack = {}, onNext = {},
                onEditRow = { edits += it }, notice = outcome?.let { BookingEditRouting.Notice(id, it) },
                onNoticeShown = { noticesShown++ },
            )
        }
        val silent = listOf(
            BookingEditRouting.MessageKind.SAVED to "Booking saved",
            BookingEditRouting.MessageKind.PENDING_SYNC to "Saved on this phone. Pending sync — it will sync when the connection recovers.",
            BookingEditRouting.MessageKind.DELETED to "Booking deleted",
            BookingEditRouting.MessageKind.TEXT to "Ask the office.",
            BookingEditRouting.MessageKind.NOT_SAVED to "This change couldn't be saved.",
        )
        silent.forEachIndexed { index, (kind, words) ->
            rule.runOnIdle { id = index + 1L; outcome = BookingEditRouting.Outcome.Message(kind, words.takeIf { kind == BookingEditRouting.MessageKind.TEXT }) }
            rule.mainClock.advanceTimeBy(1_000)
            rule.onAllNodesWithText(words).assertCountEquals(0)
        }
        assertEquals(silent.size, noticesShown)
    }

    /** With no rulebook answer the screen still says so (AGENTS.md rule 3; iOS plays the refusal only: owner question). */
    @Test fun noRulesIsStillTheRulesMessage() {
        rule.mainClock.autoAdvance = false
        showEditable(OverviewUi.Ready(view()), BookingEditRouting.Outcome.Message(BookingEditRouting.MessageKind.RULES_UNAVAILABLE))
        rule.mainClock.advanceTimeBy(1_000)
        rule.onNodeWithText("Couldn't load the rules — try again").assertIsDisplayed()
    }

    @Test fun aRefusedDeleteIsTheBookingNotDeletedAlert() {
        showEditable(OverviewUi.Ready(view()), BookingEditRouting.Outcome.NotDeleted(null), about = "Sam Lee, Wed 9 Dec")
        rule.onNodeWithText("Booking not deleted").assertIsDisplayed()
        rule.onNodeWithText("Sam Lee, Wed 9 Dec\nThis booking could not be deleted.").assertIsDisplayed()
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

    /** Known issue #53: under the mark, that the booking will be deleted; no words of a change, no line. */
    @Test fun aRowWithAQueuedDeleteSaysItWillBeDeleted() {
        val ui = OverviewUi.Ready(view().copy(pendingRowIds = setOf("b1"), pendingLabel = "Pending sync", pendingChanges = mapOf("b1" to PendingChangeUi(QueuedBookingChange.Kind.DELETE))))
        rule.showUnderEachCondition(content = {
            DailyOverviewContent(ui, onClose = {}, onBack = {}, onNext = {})
        }) { condition ->
            rule.onNodeWithTag("dailyOverview.row.b1").performScrollTo()
            val words = rule.onNodeWithTag("dailyOverview.row.b1.pendingSync.change", useUnmergedTree = true)
            words.assertTextEquals("Will be deleted").assertTextNotCut()
            if (condition.dark) words.assertStandsOutInDark()
        }
    }

    /** The same on every card a person is on: a manager's row in Other and in Site survey, and a job's. */
    @Test fun aQueuedChangeShowsOnEveryCard() {
        fun manager(id: String, name: String) = PersonRow(id, name, "MM", "07:30–16:00", "8h", "manager", personKey = id, tone = "standard")
        val change = PendingChangeUi(QueuedBookingChange.Kind.EDIT, "Tue 8 Dec · 09:00–17:00")
        show(OverviewUi.Ready(view().copy(
            otherGroups = listOf(PlaceGroup("office", "Office", listOf(manager("m1", "Mia Man")))),
            siteSurvey = listOf(manager("m2", "Max Mo")),
            pendingRowIds = setOf("m1", "m2", "b1"), pendingLabel = "Pending sync",
            pendingChanges = mapOf("m1" to change, "m2" to change, "b1" to change),
        )))
        for (row in listOf("m1", "m2", "b1")) {
            rule.onNodeWithTag("dailyOverview.row.$row").performScrollTo()
            rule.onNodeWithTag("dailyOverview.row.$row.pendingSync", useUnmergedTree = true).assertIsDisplayed()
            rule.onNodeWithTag("dailyOverview.row.$row.pendingSync.change", useUnmergedTree = true)
                .assertTextContains("Tue 8 Dec · 09:00–17:00", substring = true)
        }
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

    /** The iPhone's header always names the day it is on: here it was blank until the day was in, and with no rules. */
    @Test fun theDayIsNamedWhileItLoadsAndWithNoRules() {
        var ui by mutableStateOf<OverviewUi>(OverviewUi.Loading)
        rule.setContent { DailyOverviewContent(ui, onClose = {}, onBack = {}, onNext = {}, dayKey = "2026-12-08") }
        for (state in listOf(OverviewUi.Loading, OverviewUi.RulesUnavailable)) {
            rule.runOnIdle { ui = state }
            rule.onNodeWithTag("dailyOverview.dayLabel", useUnmergedTree = true).assertTextEquals("Tuesday, 8 December 2026")
        }
        // Once the day is in, the name is the rulebook's.
        rule.runOnIdle { ui = OverviewUi.Ready(view().copy(dayLabel = "The rulebook's day")) }
        rule.onNodeWithTag("dailyOverview.dayLabel", useUnmergedTree = true).assertTextEquals("The rulebook's day")
    }

    private fun bookLabourView(canBookLabour: Boolean) = view(isToday = false).copy(
        leaveCover = listOf(LeaveCoverRow("lc-1", "Bea Bee", "AM annual leave", "Not booked: 13:00–16:00")),
        canBookLabour = canBookLabour,
    )

    /** S7: "Book labour" on the Unbooked labour and Half-day unbooked cards opens Book labour on the day shown. */
    @Test fun bookLabourShowsWhenTheViewModelAllowsIt() {
        val opened = mutableListOf<String>()
        rule.setContent {
            DailyOverviewContent(
                OverviewUi.Ready(bookLabourView(canBookLabour = true)),
                onClose = {}, onBack = {}, onNext = {}, onBookLabour = { opened += it },
            )
        }
        rule.onNodeWithText("Half-day unbooked").assertExists()
        rule.onNodeWithTag("dailyOverview.bookLabour").performScrollTo().assertUsable().performClick()
        rule.onNodeWithTag("dailyOverview.leaveCover.bookLabour").performScrollTo().assertUsable().performClick()
        assertEquals(listOf("2026-12-08", "2026-12-08"), opened)
    }

    /** No `canScheduleOperatives`, a job-scoped viewer or no answer (known issue #144): no capsule on either card. */
    @Test fun bookLabourIsHiddenWithoutIt() {
        show(OverviewUi.Ready(bookLabourView(canBookLabour = false)))
        rule.onNodeWithTag("dailyOverview.unbooked").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("dailyOverview.bookLabour").assertDoesNotExist()
        rule.onNodeWithTag("dailyOverview.leaveCover.bookLabour").assertDoesNotExist()
    }

    @Test fun bookLabourStaysUsableUnderEachCondition() {
        rule.showUnderEachCondition(content = {
            DailyOverviewContent(
                OverviewUi.Ready(bookLabourView(canBookLabour = true)),
                onClose = {}, onBack = {}, onNext = {},
            )
        }) { _ ->
            rule.onNodeWithTag("dailyOverview.bookLabour").assertUsable()
            rule.textOf("dailyOverview.bookLabour").assertTextNotCut()
            rule.onNodeWithTag("dailyOverview.leaveCover.bookLabour").assertUsable()
            rule.textOf("dailyOverview.leaveCover.bookLabour").assertTextNotCut()
        }
    }

    /** A person's name beside their hours and Type chip: they go under it where one of its words would be split. */
    @Test fun aLongNameIsWholeUnderEachCondition() {
        val long = PersonRow("m1", "Christopher Harrington", "CH", "07:30–16:00", "8h", "manager", personKey = "P2", tone = "standard")
        rule.showUnderEachCondition(content = {
            DailyOverviewContent(
                OverviewUi.Ready(view().copy(otherGroups = listOf(PlaceGroup("office", "Office", listOf(long))), editableRowIds = setOf("m1"))),
                onClose = {}, onToday = {}, onBack = {}, onNext = {},
            )
        }) { _ ->
            rule.onNodeWithTag("dailyOverview.row.m1").assertUsable()
            for (words in listOf("name", "type")) rule.onNodeWithTag("dailyOverview.row.m1.$words", useUnmergedTree = true).assertUsable().assertTextNotCut()
        }
    }

    /** The day shrinks to fit its line, as on the iPhone: a long one was cut off on a 412 dp phone. */
    @Test fun aLongDayIsWholeAtNormalText() {
        rule.showAtNormalTextOn(content = {
            DailyOverviewContent(OverviewUi.Ready(view(isToday = false).copy(dayKey = "2026-12-09", dayLabel = "Wednesday, 9 December 2026")), onClose = {}, onBack = {}, onNext = {})
        }) { rule.onNodeWithTag("dailyOverview.dayLabel", useUnmergedTree = true).assertTextEquals("Wednesday, 9 December 2026").assertTextNotCut() }
    }

    /**
     * Launch checklist 6.7: at the largest text, in dark mode, on a small phone and all together, the top buttons
     * (Done, Today, previous and next day) can be seen and pressed, and the figures, the Other card and a job's people
     * with their type chips can be scrolled to, no word or number cut or split.
     */
    @Test fun staysUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        rule.showUnderEachCondition(content = {
            DailyOverviewContent(
                OverviewUi.Ready(view(isToday = false).copy(
                    overtimeText = "4.5h OT × 1.5 = 6.75h", standardLabel = "Weekend window hrs", standardHint = "07:30–13:00 counts as a full day",
                    otherGroups = listOf(PlaceGroup("office", "Office", listOf(
                        PersonRow("m1", "Mia Man", "MM", "AM 07:30–11:45", "4h", "manager", personKey = "P2", tone = "halfDay"),
                        PersonRow("m2", "Max Mo", "MM", "17:00–19:00", "2h", "manager", personKey = "P3", tone = "otOnly", overtimeColour = true),
                    ))),
                )),
                onClose = { closes++ }, onBack = { backs++ }, onNext = { nexts++ },
            )
        }) { condition ->
            rule.onNodeWithTag("dailyOverview.close").assertUsable().performClick()
            rule.assertTextsNotCut("dailyOverview.close")
            rule.assertTextsNotCut("dailyOverview.title")
            rule.onNodeWithTag("dailyOverview.viewByDate").assertUsable()
            rule.textOf("dailyOverview.viewByDate").assertTextNotCut()
            rule.onNodeWithTag("dailyOverview.back").assertUsable().performClick()
            rule.onNodeWithTag("dailyOverview.chevronRight").assertUsable().performClick()
            // iOS `lineLimit(1)`, `minimumScaleFactor(0.7)`, then "…" (DailyOverviewView.swift:366–367).
            rule.onNodeWithTag("dailyOverview.dayLabel", useUnmergedTree = true).assertUsable().assertTextMatchesIosLimit(lines = 1, ellipsis = true)
            rule.onNodeWithTag("dailyOverview.hours").assertUsable().assertTextNotCut()
            for (figure in listOf("dailyOverview.standard", "dailyOverview.overtime", "dailyOverview.jobsActive")) {
                rule.onNodeWithTag(figure).assertUsable()
                rule.assertTextsNotCut(figure)
            }
            rule.onNodeWithTag("dailyOverview.other").assertUsable()
            for (row in listOf("m1", "m2", "b1")) {
                rule.onNodeWithTag("dailyOverview.row.$row.type", useUnmergedTree = true).assertUsable().assertTextNotCut()
                if (condition.dark) rule.onNodeWithTag("dailyOverview.row.$row.type", useUnmergedTree = true).assertStandsOutInDark()
            }
            rule.onNodeWithTag("dailyOverview.job.job-1").assertUsable()
            rule.onNodeWithText("Ollie Op").assertUsable()
            if (condition.dark) rule.onNodeWithText("Ollie Op", useUnmergedTree = true).assertStandsOutInDark()
        }
        val times = PhoneCondition.entries.size
        assertEquals(listOf(times, times, times), listOf(closes, backs, nexts))
    }
}
