package us.projectplanner.android.ui.schedule

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.ui.AppEnded
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.rulebook.BookingSaveOutcomeText
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.ui.booking.BookingEditRouting
import us.projectplanner.android.ui.booking.BookingEditRouting.MessageKind

/** The job grid's Edit booking parts for hand-made states: tile taps, the chooser and the save alerts. */
@RunWith(AndroidJUnit4::class)
class JobGridEditContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val week = listOf("2026-12-07", "2026-12-08", "2026-12-09", "2026-12-10", "2026-12-11", "2026-12-12", "2026-12-13")

    private fun tile(day: String, headline: String?, opens: Boolean = false) =
        GridTileUi(day, if (headline == null) null else "standard", headline, null, null, null, null, false, bookings = if (headline == null) emptyList() else listOf("bookings/$day"), opens = opens)

    private fun grid() = JobSchedulingUi.Ready(
        jobNumber = "C1", siteName = "One", todayKey = "2026-12-08", weekStartKey = "2026-12-07", dayKeys = week,
        people = listOf(
            GridRowUi("ollie", "Ollie Op", false, week.map {
                when (it) {
                    "2026-12-08" -> tile(it, "8h", opens = true)
                    "2026-12-09" -> tile(it, "4h", opens = false)
                    else -> tile(it, null)
                }
            }),
        ),
        subcontractors = emptyList(),
        legend = listOf("Standard"),
        offline = false,
    )

    private val hasClick = SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)

    @Test fun aTileTheRulebookLetsYouEditOpensIt() {
        val taps = mutableListOf<String>()
        rule.setContent { JobSchedulingContent(grid(), onClose = {}, onShift = {}, onTile = { row, day -> taps += "$row/$day" }) }
        rule.onNodeWithTag("jobgrid.row.ollie.2026-12-08").assert(hasClick).performClick()
        // Not editable, and empty with no Quick Add: no tap at all.
        rule.onNodeWithTag("jobgrid.row.ollie.2026-12-09").assert(!hasClick)
        rule.onNodeWithTag("jobgrid.row.ollie.2026-12-10").assert(!hasClick)
        assertEquals(listOf("ollie/2026-12-08"), taps)
    }

    @Test fun anEmptyTileQuickAddMayOpenIsAButtonReadAsOnTheIphone() {
        val taps = mutableListOf<String>()
        val ready = grid().let { g ->
            g.copy(people = g.people.map { row ->
                row.copy(tiles = row.tiles.map { t -> if (t.dayKey == "2026-12-10") t.copy(quickAdd = true, emptyLabel = "Ollie Op, Thursday 10 December, not booked. Quick add a booking.") else t })
            })
        }
        rule.setContent { JobSchedulingContent(ready, onClose = {}, onShift = {}, onTile = { row, day -> taps += "$row/$day" }) }
        // The rulebook's `scheduleEmptyDayLabel` (1.127.0, P203; iOS `SchedulingV2BookingCell`).
        rule.onNodeWithTag("jobgrid.row.ollie.2026-12-10").assert(hasClick)
            .assert(SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription, listOf("Ollie Op, Thursday 10 December, not booked. Quick add a booking.")))
            .performClick()
        rule.onNodeWithTag("jobgrid.row.ollie.2026-12-11").assert(!hasClick)
        assertEquals(listOf("ollie/2026-12-10"), taps)
    }

    /** A leave day with no booking (iOS `.annualLeave`) on Ollie's row, opening Schedule booking when [opens]. */
    private fun withLeave(opens: Boolean) = grid().let { g ->
        g.copy(people = g.people.map { row ->
            row.copy(tiles = row.tiles.map { t -> if (t.dayKey == "2026-12-11") t.copy(leave = "AL", opens = opens) else t })
        })
    }

    @Test fun aLeaveDayOpensScheduleBookingWhenBookingIsAllowed() {
        val taps = mutableListOf<String>()
        rule.setContent { JobSchedulingContent(withLeave(opens = true), onClose = {}, onShift = {}, onTile = { row, day -> taps += "$row/$day" }) }
        rule.onNodeWithTag("jobgrid.row.ollie.2026-12-11").assert(hasClick).performClick()
        assertEquals(listOf("ollie/2026-12-11"), taps)
    }

    /** TalkBack reads the leave tile in words, not "AL", and says whose day it is first (iOS `accessibilityText`). */
    @Test fun aLeaveDayIsReadInWords() {
        rule.setContent { JobSchedulingContent(withLeave(opens = true), onClose = {}, onShift = {}) }
        rule.onNodeWithTag("jobgrid.row.ollie.2026-12-11")
            .assert(SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription, listOf("Ollie Op, 11 Dec 2026, Annual Leave")))
    }

    @Test fun aLeaveDayIsNoButtonWhenBookingIsNotAllowed() {
        rule.setContent { JobSchedulingContent(withLeave(opens = false), onClose = {}, onShift = {}) }
        rule.onNodeWithTag("jobgrid.row.ollie.2026-12-11").assert(!hasClick)
    }

    /** Schedule booking and Schedule subcontractor open once for a tap, and never by themselves after Android ended the app. */
    @Test fun aTapOpensItsPageOnceAndNotAgainAfterAndroidEndedTheApp() {
        var opened = 0
        val app = AppEnded<Long>(rule) { taps -> OpensOncePerTap(taps ?: 0L) { opened++ } }
        app.open(1L)
        rule.runOnIdle { assertEquals(1, opened) }
        // The page gets its own count back, and the view model counts from nought.
        app.end()
        rule.runOnIdle { assertEquals("nobody tapped", 1, opened) }
        app.open(1L)
        rule.runOnIdle { assertEquals("the next tap", 2, opened) }
    }

    @Test fun aLeaveDayUnderEachCondition() {
        rule.showUnderEachCondition(content = { JobSchedulingContent(withLeave(opens = true), onClose = {}, onShift = {}) }) { _ ->
            // At the largest text on a small phone the person's row starts below the fold: scroll the page to it.
            rule.onNodeWithTag("jobgrid.page").performScrollToNode(hasTestTag("jobgrid.row.ollie.2026-12-11"))
            rule.onNodeWithTag("jobgrid.row.ollie.2026-12-11").assertIsDisplayed().assert(hasClick)
        }
    }

    private val chooser = GridChooserUi(
        rowKey = "ollie",
        dayKey = "2026-12-08",
        title = "Ollie Op",
        headline = "16h · 2 bookings",
        choices = listOf(
            GridChoiceUi("bookings/b1", BookingCollection.LABOUR, "07:30", "16:00", "8h", editable = true),
            GridChoiceUi("managerSiteBookings/m1", BookingCollection.MANAGER_SCHEDULE, "16:00", "20:00", "4h", editable = false),
        ),
    )

    @Test fun theChooserListsEveryBookingAndOpensThePick() {
        val picks = mutableListOf<String>()
        var cancelled = 0
        rule.setContent { GridChooserContent(chooser, "C1 One", onPick = { picks += it }, onCancel = { cancelled++ }) }
        rule.onNodeWithText("Ollie Op").assertIsDisplayed()
        rule.onNodeWithText("Tuesday, 8 Dec").assertIsDisplayed()
        rule.onNodeWithText("16h · 2 bookings").assertIsDisplayed()
        rule.onNodeWithText("07:30–16:00 · 8h").assertIsDisplayed()
        rule.onNodeWithText("Labour · C1 One").assertIsDisplayed()
        rule.onNodeWithText("Manager schedule · C1 One").assertIsDisplayed()
        rule.onNodeWithText("Pick the booking to open.").assertIsDisplayed()
        rule.onNodeWithTag("jobgrid.chooser.bookings/b1").performClick()
        rule.onNodeWithTag("jobgrid.chooser.managerSiteBookings/m1").assert(!hasClick)
        rule.onNodeWithTag("jobgrid.chooser.cancel").performClick()
        assertEquals(listOf("bookings/b1"), picks)
        assertEquals(1, cancelled)
    }

    private fun notice(outcome: GridEditRouting.Outcome, shown: MutableList<Long>, words: BookingSaveOutcomeText? = null, about: String? = null) = rule.setContent {
        GridNoticeHost(GridEditRouting.Notice(7, outcome, words, about = about), onShownId = { shown += it })
    }

    /** `bookingSaveOutcome` with `edit: true` as the packed 1.125.0 script answers it (taken with node). */
    private fun words(kind: String, title: String, message: String, closes: Boolean = true) =
        BookingSaveOutcomeText(kind, title, message, clearsSelection = closes, closesScreen = closes)

    @Test fun aSaveShowsBookingSaved() {
        val shown = mutableListOf<Long>()
        notice(GridEditRouting.Outcome.Saved, shown, words(BookingSaveOutcomeText.CONFIRMED, "Booking saved", "Booking saved."))
        rule.onNodeWithText("Booking saved").assertIsDisplayed()
        rule.onNodeWithText("Booking saved.").assertIsDisplayed()
        rule.onNodeWithTag("jobgrid.noticeOK").performClick()
        assertEquals(listOf(7L), shown)
    }

    @Test fun aQueuedSaveShowsPendingSync() {
        val pending = "Saved on this phone. Pending sync — the server has not confirmed it yet."
        notice(GridEditRouting.Outcome.PendingSync, mutableListOf(), words(BookingSaveOutcomeText.PENDING_SYNC, "Booking saved — Pending sync", pending))
        rule.onNodeWithText("Booking saved — Pending sync").assertIsDisplayed()
        rule.onNodeWithText(pending).assertIsDisplayed()
    }

    @Test fun aRefusalShowsBookingNotSavedWithItsText() {
        notice(
            GridEditRouting.Outcome.NotSaved(BookingEditRouting.Outcome.Message(MessageKind.TEXT, "Missing or insufficient permissions.")),
            mutableListOf(),
            words(BookingSaveOutcomeText.NOT_SAVED, "Booking not saved", "Missing or insufficient permissions.", closes = false),
        )
        rule.onNodeWithText("Booking not saved").assertIsDisplayed()
        rule.onNodeWithText("Missing or insufficient permissions.").assertIsDisplayed()
    }

    @Test fun aRefusalWithNoTextUsesTheRulebooksWords() {
        notice(
            GridEditRouting.Outcome.NotSaved(BookingEditRouting.Outcome.Message(MessageKind.NOT_SAVED)),
            mutableListOf(),
            words(BookingSaveOutcomeText.NOT_SAVED, "Booking not saved", "This booking could not be saved.", closes = false),
        )
        rule.onNodeWithText("This booking could not be saved.").assertIsDisplayed()
    }

    /** No `bookingSaveOutcome` answer: "Couldn't load the rules — try again", no alert. */
    @Test fun aSaveWithNoRulebookWordsSaysSo() {
        notice(GridEditRouting.Outcome.Saved, mutableListOf())
        rule.onNodeWithText("Couldn't load the rules — try again").assertIsDisplayed()
        rule.onAllNodesWithText("Booking saved").assertCountEquals(0)
    }

    @Test fun aRefusedDeleteIsBookingNotDeleted() {
        notice(GridEditRouting.Outcome.Deleted(BookingEditRouting.Outcome.NotDeleted("Connect to the internet to change this")), mutableListOf(), about = "Sam Lee, Wed 9 Dec")
        rule.onNodeWithText("Booking not deleted").assertIsDisplayed()
        rule.onNodeWithText("Sam Lee, Wed 9 Dec\nConnect to the internet to change this").assertIsDisplayed()
    }

    /**
     * Owner decision 14 Dec (Q23, match the iPhone): a delete that went ahead, was queued or was refused with no alert of
     * iOS's own plays its sound only (`ProjectDetailView.swift:2000`, :2168–2169, `Feedback.play`): no message.
     */
    @Test fun aDeleteShowsNoMessage() {
        rule.mainClock.autoAdvance = false
        val shown = mutableListOf<Long>()
        notice(GridEditRouting.Outcome.Deleted(BookingEditRouting.Outcome.Message(MessageKind.DELETED)), shown)
        rule.mainClock.advanceTimeBy(1_000)
        rule.onAllNodesWithText("Booking deleted").assertCountEquals(0)
        assertEquals(listOf(7L), shown)
    }

    /** Edit booking could not open (no rulebook answer): the rules message alone, no "Booking not saved" title. */
    /** Known issue #57: a delete on a day of a signed timesheet is iOS's "Booking deleted" alert with the rulebook's warning. */
    @Test fun aDeleteOnASignedTimesheetIsTheBookingDeletedAlert() {
        val shown = mutableListOf<Long>()
        val warning = "This day is on a signed timesheet. If it has not been exported, it goes back to the person to review " +
            "and sign again. An exported timesheet does not change."
        notice(GridEditRouting.Outcome.Deleted(BookingEditRouting.Outcome.DeletedWithWarning(warning)), shown)
        rule.onNodeWithText("Booking deleted").assertIsDisplayed()
        rule.onNodeWithTag("jobgrid.noticeText").assertIsDisplayed()
        rule.onNodeWithText(warning).assertIsDisplayed()
        rule.onNodeWithTag("jobgrid.noticeOK").performClick()
        assertEquals(listOf(7L), shown)
    }

    @Test fun noRulesIsTheRulesMessageWithNoSaveTitle() {
        rule.mainClock.autoAdvance = false
        notice(GridEditRouting.Outcome.RulesUnavailable, mutableListOf())
        rule.mainClock.advanceTimeBy(1_000)
        rule.onNodeWithText("Couldn't load the rules — try again").assertIsDisplayed()
        rule.onAllNodesWithText("Booking not saved").assertCountEquals(0)
    }
}
