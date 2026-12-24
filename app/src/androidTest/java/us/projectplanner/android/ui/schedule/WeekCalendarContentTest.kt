package us.projectplanner.android.ui.schedule

import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.core.content.IntentCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.ui.PhoneCondition
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.showUnderEachCondition
import java.io.File

/** "Add this week to Calendar" on My Schedule (parity A27), in the manager view and the operative week. */
@RunWith(AndroidJUnit4::class)
class WeekCalendarContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val label = "Add this week to Calendar"
    private val week = (21..27).map { "2026-12-$it" }
    private val booking = ScheduleBookingUi("b1", "project", "C1 One", "07:30", "16:00", "8h", null, null)

    private fun ready(operative: Boolean, button: String? = label) = MyScheduleUi.Ready(
        operative, "2026-12-24", "2026-12-24", week.first(), week.last(),
        week.map { ScheduleDayUi(it, it == "2026-12-24", null, false, emptyList(), listOf(booking)) },
        offline = false, calendarButton = button,
    )

    private var pressed = 0
    private var done = 0
    private var sharedAnyway = 0

    private val someMissing = "This week's bookings could not all be loaded, so some may be missing. Check your connection and try again."

    private fun show(ui: MyScheduleUi, notice: WeekCalendarNotice? = null) = rule.setContent {
        MyScheduleContent(ui, onClose = {}, onShift = {}, onSelect = {}, onOpenWarnings = {}, onAddToCalendar = { assertEquals(week.first(), it); pressed++ }, calendarNotice = notice, onCalendarNoticeDone = { done++ }, onCalendarShareAnyway = { sharedAnyway++ })
    }

    /** iOS `MyScheduleView.swift:1961`, :2205: the last thing on the manager view. */
    @Test fun theManagerViewEndsWithTheButton() {
        show(ready(operative = false))
        rule.onNodeWithTag("schedule.page").performScrollToNode(hasTestTag("schedule.addToCalendar"))
        rule.onNodeWithTag("schedule.addToCalendar").assertTextEquals(label).performClick()
        assertEquals(1, pressed)
    }

    /** iOS :3013, :3270: under the operative's week, there without scrolling. */
    @Test fun theOperativeWeekKeepsTheButtonInView() {
        show(ready(operative = true))
        rule.onNodeWithTag("schedule.addToCalendar").assertIsDisplayed().assertTextEquals(label).performClick()
        rule.onNodeWithTag("schedule.page").performScrollToNode(hasTestTag("schedule.dayBlock.2026-12-27"))
        rule.onNodeWithTag("schedule.addToCalendar").assertIsDisplayed().performClick()
        assertEquals(2, pressed)
    }

    @Test fun withoutTheRulebooksWordsThePageSaysSo() {
        show(ready(operative = true, button = null))
        rule.onNodeWithTag("schedule.addToCalendar").assertDoesNotExist()
        rule.onNodeWithTag("schedule.addToCalendar.unavailable").assertTextEquals("Couldn't load the rules — try again")
    }

    @Test fun thereIsNoButtonWhileThePageLoadsOrIsLocked() {
        var ui by mutableStateOf<MyScheduleUi>(ready(operative = true))
        rule.setContent { MyScheduleContent(ui, onClose = {}, onShift = {}, onSelect = {}, onOpenWarnings = {}) }
        rule.onNodeWithTag("schedule.addToCalendar").assertIsDisplayed()
        for (without in listOf(MyScheduleUi.Loading, MyScheduleUi.Locked, MyScheduleUi.RulesUnavailable)) {
            ui = without
            rule.waitForIdle()
            rule.onNodeWithTag("schedule.addToCalendar").assertDoesNotExist()
            rule.onNodeWithTag("schedule.addToCalendar.unavailable").assertDoesNotExist()
        }
    }

    /** While the week's bookings are still being downloaded: greyed, in the words Schedule booking uses, on both views. */
    @Test fun whileTheBookingsLoadTheButtonWaitsAndSaysSo() {
        var ui by mutableStateOf<MyScheduleUi>(ready(operative = true).copy(bookingsLoading = true))
        rule.setContent { MyScheduleContent(ui, onClose = {}, onShift = {}, onSelect = {}, onOpenWarnings = {}, onAddToCalendar = { pressed++ }) }
        for (operative in listOf(true, false)) {
            ui = ready(operative).copy(bookingsLoading = true)
            rule.waitForIdle()
            if (!operative) rule.onNodeWithTag("schedule.page").performScrollToNode(hasTestTag("schedule.addToCalendar"))
            rule.onNodeWithTag("schedule.addToCalendar").assertIsDisplayed().assertTextEquals("Loading bookings…").assertIsNotEnabled().performClick()
        }
        assertEquals(0, pressed)
        ui = ready(operative = false)
        rule.waitForIdle()
        rule.onNodeWithTag("schedule.page").performScrollToNode(hasTestTag("schedule.addToCalendar"))
        rule.onNodeWithTag("schedule.addToCalendar").assertTextEquals(label).performClick()
        assertEquals(1, pressed)
    }

    @Test fun theWaitingButtonReadsWellInEveryPhoneCondition() {
        rule.showUnderEachCondition(content = {
            MyScheduleContent(ready(operative = true).copy(bookingsLoading = true), onClose = {}, onShift = {}, onSelect = {}, onOpenWarnings = {})
        }) {
            rule.onNodeWithTag("schedule.addToCalendar").assertIsDisplayed().assertTextNotCut()
        }
    }

    /** iOS's alert: "Calendar", the words, OK. */
    @Test fun anEmptyWeekSaysSoUntilOk() {
        show(ready(operative = true), WeekCalendarNotice.Message("No bookings this week to add."))
        rule.onNodeWithText("Calendar").assertIsDisplayed()
        rule.onNodeWithText("No bookings this week to add.").assertIsDisplayed()
        rule.onNodeWithTag("schedule.calendar.notice.ok").performClick()
        assertEquals(1, done)
    }

    /** Offline or after a failed read: before the share sheet, with a way back. */
    @Test fun someBookingsMayBeMissingIsSaidBeforeSharing() {
        show(ready(operative = true), WeekCalendarNotice.MayBeMissing(File("my-schedule-2026-12-21.ics")))
        rule.onNodeWithText(someMissing).assertIsDisplayed()
        rule.onNodeWithTag("schedule.calendar.notice.ok").assertDoesNotExist()
        rule.onNodeWithTag("schedule.calendar.notice.share").assertTextEquals("Share").performClick()
        assertEquals(1 to 0, sharedAnyway to done)
        rule.onNodeWithTag("schedule.calendar.notice.cancel").assertTextEquals("Cancel").performClick()
        assertEquals(1 to 1, sharedAnyway to done)
    }

    @Test fun withNothingToShareItIsNotCalledAnEmptyWeek() {
        show(ready(operative = true), WeekCalendarNotice.MayBeMissing(null, "1 booking was left out"))
        rule.onNodeWithText("$someMissing 1 booking was left out").assertIsDisplayed()
        rule.onNodeWithText("No bookings", substring = true).assertDoesNotExist()
        rule.onNodeWithTag("schedule.calendar.notice.share").assertDoesNotExist()
        rule.onNodeWithTag("schedule.calendar.notice.ok").performClick()
        assertEquals(1, done)
    }

    @Test fun someBookingsMayBeMissingReadsWellInEveryPhoneCondition() {
        rule.showUnderEachCondition(content = {
            MyScheduleContent(ready(operative = true), onClose = {}, onShift = {}, onSelect = {}, onOpenWarnings = {}, calendarNotice = WeekCalendarNotice.MayBeMissing(File("week.ics")))
        }) {
            rule.onNodeWithText(someMissing).assertIsDisplayed()
            rule.onNodeWithTag("schedule.calendar.notice.share").assertUsable().assertTextNotCut()
            rule.onNodeWithTag("schedule.calendar.notice.cancel").assertUsable().assertTextNotCut()
        }
    }

    @Test fun noRulesAnswerSaysSo() {
        show(ready(operative = false), WeekCalendarNotice.RulesUnavailable)
        rule.onNodeWithText("Couldn't load the rules — try again").assertIsDisplayed()
    }

    @Test fun aFileThatCouldNotBeMadeSaysSo() {
        show(ready(operative = false), WeekCalendarNotice.Failed)
        rule.onNodeWithText("The calendar file could not be made — try again.").assertIsDisplayed()
    }

    /** One share sheet: the file to send, and to open in a calendar app (many take a calendar file only that way). */
    @Test fun theShareSheetOffersSendingAndOpeningTheFile() {
        val uri = Uri.parse("content://us.projectplanner.android.viewerfiles/viewer/schedule-1/my-schedule-2026-12-21.ics")
        val chooser = calendarChooser(uri)
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        val send = IntentCompat.getParcelableExtra(chooser, Intent.EXTRA_INTENT, Intent::class.java)!!
        assertEquals(Intent.ACTION_SEND to "text/calendar", send.action to send.type)
        assertEquals(uri, IntentCompat.getParcelableExtra(send, Intent.EXTRA_STREAM, Uri::class.java))
        val open = IntentCompat.getParcelableArrayExtra(chooser, Intent.EXTRA_ALTERNATE_INTENTS, Intent::class.java)
        assertNotNull(open)
        val view = open!!.single() as Intent
        assertEquals(Triple(Intent.ACTION_VIEW, "text/calendar", uri), Triple(view.action, view.type, view.data))
        // Read only, and only for the app picked.
        for (intent in listOf(send, view)) assertTrue(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
    }

    @Test fun theOperativesButtonWorksInEveryPhoneCondition() {
        rule.showUnderEachCondition(content = {
            MyScheduleContent(ready(operative = true), onClose = {}, onShift = {}, onSelect = {}, onOpenWarnings = {}, onAddToCalendar = { assertEquals(week.first(), it); pressed++ })
        }) {
            rule.onNodeWithTag("schedule.addToCalendar").assertUsable().assertTextNotCut().performClick()
            // The days above it can still be scrolled to.
            rule.onNodeWithTag("schedule.page").performScrollToNode(hasTestTag("schedule.dayBlock.2026-12-27"))
        }
        assertEquals(PhoneCondition.entries.size, pressed)
    }

    @Test fun theManagersButtonWorksInEveryPhoneCondition() {
        rule.showUnderEachCondition(content = {
            MyScheduleContent(ready(operative = false), onClose = {}, onShift = {}, onSelect = {}, onOpenWarnings = {}, onAddToCalendar = { assertEquals(week.first(), it); pressed++ })
        }) {
            rule.onNodeWithTag("schedule.page").performScrollToNode(hasTestTag("schedule.addToCalendar"))
            rule.onNodeWithTag("schedule.addToCalendar").assertUsable().assertTextNotCut().performClick()
        }
        assertEquals(PhoneCondition.entries.size, pressed)
    }
}
