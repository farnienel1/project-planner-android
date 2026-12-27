package us.projectplanner.android.ui.schedule

import androidx.compose.ui.unit.DpSize
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.ui.offline.WithSignal
import us.projectplanner.android.ui.offline.assertSaysLastUpdatedOffline
import us.projectplanner.android.ui.OnPhone
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.SemanticsActions
import org.junit.Assert.assertTrue
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.test.hasNoClickAction
import androidx.compose.ui.test.hasText
import us.projectplanner.android.ui.components.LocalAskAgain
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.assertCornerRadius
import us.projectplanner.android.ui.assertLiftedTile
import us.projectplanner.android.ui.assertFamilyTile
import us.projectplanner.android.ui.theme.PPFamily
import us.projectplanner.android.ui.theme.PPFont
import us.projectplanner.android.ui.textOf
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.ui.PhoneCondition
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertTextsNotCut

@RunWith(AndroidJUnit4::class)
class ScheduleContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val week = listOf("2026-12-07", "2026-12-08", "2026-12-09", "2026-12-10", "2026-12-11", "2026-12-12", "2026-12-13")
    private val marker = ClashMarkerUi(false, "Booking clash", "Ollie Op is booked in 2 places on Tuesday.", "Open Warnings")
    private val b1 = ScheduleBookingUi("b1", "project", "C1 One", "07:30", "16:00", "8h", "1.5h × 1.5", marker)
    private val m1 = ScheduleBookingUi("m1", "office", "Office", "08:00", "16:30", "8h", null, null)

    private fun days() = week.map { key ->
        ScheduleDayUi(
            dayKey = key,
            isToday = key == "2026-12-08",
            leaveSlot = if (key == "2026-12-11") "Full day" else null,
            leavePending = false,
            attendance = if (key == "2026-12-08") listOf(m1) else emptyList(),
            onSite = if (key == "2026-12-08") listOf(b1) else emptyList(),
        )
    }

    /** [multi]: "Book more than one day" on with these days picked (the strip shows only then, as iOS). */
    private fun ready(operative: Boolean, selected: String = "2026-12-08", multi: List<String>? = null) =
        MyScheduleUi.Ready(operative, selected, "2026-12-08", "2026-12-07", "2026-12-13", days(), offline = false, multiDays = multi, noBookings = "No bookings".takeIf { operative })

    private val shifts = mutableListOf<Int>()
    private val picked = mutableListOf<String>()
    private var warningsOpened = 0

    private fun show(ui: MyScheduleUi) = rule.setContent {
        MyScheduleContent(ui, onClose = {}, onShift = { shifts += it }, onSelect = { picked += it }, onOpenWarnings = { warningsOpened++ })
    }

    /** Known issue #970, as iOS: without a connection the page says when its rows are from, complete or not. */
    @Test fun offlineSaysWhenTheRowsAreFrom() = rule.assertSaysLastUpdatedOffline("schedule.lastUpdated") {
        MyScheduleContent(ready(operative = false), onClose = {}, onShift = {}, onSelect = {}, onOpenWarnings = {})
    }

    @Test fun theManagerViewShowsTheDaysBookings() {
        show(ready(operative = false))
        rule.onNodeWithText("My Schedule").assertIsDisplayed()
        rule.onNodeWithTag("schedule.day", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("schedule.booking.m1").assertIsDisplayed()
        rule.onNodeWithText("08:00 – 16:30 · 8h").assertIsDisplayed()
        rule.onNodeWithTag("schedule.page").performScrollToNode(hasTestTag("schedule.booking.b1"))
        rule.onNodeWithTag("schedule.booking.b1.ot").assertIsDisplayed()
    }

    /** iOS `MyScheduleView.swift:1811–1813`: the day strip only while "Book more than one day" is on. */
    @Test fun theStripShowsOnlyWhileBookingMoreThanOneDay() {
        show(ready(operative = false))
        rule.onNodeWithTag("schedule.strip").assertDoesNotExist()
        rule.onNodeWithTag("schedule.multiDay").assertIsDisplayed()
    }

    @Test fun theArrowsAndTheStripMoveTheDay() {
        show(ready(operative = false, multi = emptyList()))
        rule.onNodeWithTag("schedule.next").performClick()
        rule.onNodeWithTag("schedule.previous").performClick()
        rule.onNodeWithTag("schedule.strip.2026-12-10").performClick()
        assertEquals(listOf(1, -1), shifts)
        assertEquals(listOf("2026-12-10"), picked)
    }

    /**
     * iOS draws each week-strip day number in the rounded design at title2 (22), semibold, bold on the chosen day, with
     * monospaced digits (`MyScheduleView.swift:1676–1679`). Android draws it in Nunito, the owner's 14 Dec stand-in for
     * SF Rounded, at 22 sp, with the same weights. The weekday above it keeps the app's normal font, as iOS's (:1673).
     */
    @Test fun theStripsDayNumbersAreInTheRoundedFontAsIos() {
        show(ready(operative = false, multi = emptyList()))
        week.forEach { key ->
            val number = key.takeLast(2).trimStart('0')
            val layout = textLayoutIn("schedule.strip.$key", number)
            assertEquals("$key: Nunito, as iOS's rounded design", PPFont.Rounded, layout.layoutInput.style.fontFamily)
            assertEquals("$key: title2's 22", 22.sp, layout.layoutInput.style.fontSize)
            val weight = if (key == "2026-12-08") FontWeight.Bold else FontWeight.SemiBold
            assertEquals("$key: semibold, bold when chosen", weight, layout.layoutInput.style.fontWeight)
            val weekday = textLayoutIn("schedule.strip.$key", ScheduleFormat.weekday(key))
            assertTrue("$key: the weekday keeps the normal font", weekday.layoutInput.style.fontFamily != PPFont.Rounded)
        }
    }

    private fun textLayoutIn(tag: String, text: String): TextLayoutResult {
        val node = rule.onNode(hasAnyAncestor(hasTestTag(tag)) and hasText(text, substring = false), useUnmergedTree = true).fetchSemanticsNode()
        val layouts = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action!!(layouts)
        return layouts.single()
    }

    @Test fun anEmptyDaySaysSo() {
        show(ready(operative = false, selected = "2026-12-09"))
        rule.onNodeWithText("No bookings for this day.").assertIsDisplayed()
    }

    /** Known issue #1678: bookings nobody had read were "No bookings", on a manager's day and in an operative's week. */
    @Test fun bookingsThatWereNotReadAreNotNone() {
        var ui by mutableStateOf(ready(operative = false, selected = "2026-12-09").copy(bookingsUnread = NotRead.WAITING))
        rule.setContent { WithSignal(online = false) { MyScheduleContent(ui, onClose = {}, onShift = {}, onSelect = {}, onOpenWarnings = {}) } }
        val page = rule.onNodeWithTag("schedule.page")
        page.performScrollToNode(hasTestTag("schedule.notRead"))
        rule.onNodeWithTag("schedule.empty").assertDoesNotExist()
        rule.runOnIdle { ui = ready(operative = true).copy(bookingsUnread = NotRead.FAILED) }
        page.performScrollToNode(hasTestTag("schedule.unread.2026-12-07"))
        rule.onNodeWithTag("schedule.unread.2026-12-07").assertTextEquals("Could not load this list")
        rule.onNodeWithTag("schedule.none.2026-12-07").assertDoesNotExist()
        // The days with a booking stand.
        page.performScrollToNode(hasTestTag("schedule.booking.m1"))
    }

    /** An empty day of the operative week says the rulebook's words; without them, that the rules could not be loaded, with Try again. */
    @Test fun theOperativeWeeksEmptyDaySaysTheRulebooksWords() {
        var asks = 0
        var ui by mutableStateOf(ready(operative = true).copy(noBookings = "Nothing booked"))
        rule.setContent {
            CompositionLocalProvider(LocalAskAgain provides { asks++ }) {
                MyScheduleContent(ui, onClose = {}, onShift = {}, onSelect = {}, onOpenWarnings = {})
            }
        }
        val page = rule.onNodeWithTag("schedule.page")
        page.performScrollToNode(hasTestTag("schedule.none.2026-12-07"))
        rule.onNodeWithTag("schedule.none.2026-12-07").assertTextEquals("Nothing booked")

        rule.runOnIdle { ui = ui.copy(noBookings = null) }
        page.performScrollToNode(hasTestTag("schedule.none.2026-12-07.retry"))
        rule.onNodeWithTag("schedule.none.2026-12-07.rulesUnavailable").assertTextEquals("Couldn't load the rules — try again")
        rule.onNodeWithTag("schedule.none.2026-12-07.retry").performClick()
        assertEquals(1, asks)
        // The days with a booking stand.
        page.performScrollToNode(hasTestTag("schedule.booking.m1"))
        rule.onNodeWithTag("schedule.booking.m1").assertIsDisplayed()
    }

    /** iOS `.accessibilityLabel(marker.title)`: an approved clash is not read out as one still to settle. */
    @Test fun theClashMarkerIsReadOutByItsOwnTitle() {
        var shown by mutableStateOf(marker)
        rule.setContent { BookingRow(b1.copy(marker = shown), onMarker = {}) }
        rule.onNodeWithTag("schedule.booking.b1.marker").assertContentDescriptionEquals("Booking clash")
        rule.runOnIdle { shown = marker.copy(approved = true, title = "Clash approved") }
        rule.onNodeWithTag("schedule.booking.b1.marker").assertContentDescriptionEquals("Clash approved")
    }

    @Test fun theClashMarkerOpensWarnings() {
        show(ready(operative = false))
        rule.onNodeWithTag("schedule.page").performScrollToNode(hasTestTag("schedule.booking.b1"))
        rule.onNodeWithTag("schedule.booking.b1.marker").performClick()
        rule.onNodeWithText("Ollie Op is booked in 2 places on Tuesday.").assertIsDisplayed()
        rule.onNodeWithTag("schedule.marker.action").performClick()
        assertEquals(1, warningsOpened)
    }

    @Test fun theOperativeWeekListsEveryDay() {
        show(ready(operative = true))
        rule.onNodeWithTag("schedule.weekRange").assertIsDisplayed()
        rule.onNodeWithText("This week").assertIsDisplayed()
        rule.onNodeWithTag("schedule.nextWeek").performClick()
        assertEquals(listOf(7), shifts)
        rule.onNodeWithTag("schedule.page").performScrollToNode(hasTestTag("schedule.leave.2026-12-11"))
        // A full day: the words alone, as iOS `dayRow`.
        rule.onNodeWithText("Annual Leave").assertIsDisplayed()
        rule.onNodeWithText("Annual Leave - Full day").assertDoesNotExist()
    }

    private fun bookingPart(part: String) = rule.onNodeWithTag("schedule.booking.b1.$part", useUnmergedTree = true).fetchSemanticsNode()

    /** iOS `MyScheduleBookingStripeRow`: the "OT …" label ends the row, after the clash marker, when the place has room for its words. */
    @Test fun theOvertimeLabelEndsTheRow() {
        rule.setContent {
            OnPhone(fontScale = 1f, dark = false, size = DpSize(411.dp, 800.dp)) {
                MyScheduleContent(ready(operative = false), onClose = {}, onShift = {}, onSelect = {}, onOpenWarnings = {})
            }
        }
        rule.onNodeWithTag("schedule.page").performScrollToNode(hasTestTag("schedule.booking.b1"))
        // Where each is laid out, seen or not (`boundsInRoot` is cut to the screen).
        bookingPart("marker").let { assertTrue("after the clash marker", bookingPart("ot").positionInRoot.x >= it.positionInRoot.x + it.size.width) }
        rule.textOf("schedule.booking.b1.ot").assertTextNotCut()
    }

    /** The rulebook's longest overtime words on an ordinary phone: beside the place, over more lines, and the place keeps half the row. */
    @Test fun aLongOvertimeLabelLeavesThePlaceHalfTheRow() = thePlaceKeepsHalfTheRow(fontScale = 1f)

    /** And at larger text, while the place's words still fit beside it. */
    @Test fun aLongOvertimeLabelLeavesThePlaceHalfTheRowAtLargerText() = thePlaceKeepsHalfTheRow(fontScale = 1.3f)

    private fun thePlaceKeepsHalfTheRow(fontScale: Float) {
        val ui = ready(operative = false).let { r ->
            r.copy(days = r.days.map { d -> d.copy(onSite = d.onSite.map { it.copy(title = "1234 Sarah James Electrical", overtime = "6.5h × 2 − 0.5h break = 12.5h", marker = null) }) })
        }
        rule.setContent {
            OnPhone(fontScale = fontScale, dark = false, size = DpSize(411.dp, 800.dp)) {
                MyScheduleContent(ui, onClose = {}, onShift = {}, onSelect = {}, onOpenWarnings = {})
            }
        }
        rule.onNodeWithTag("schedule.page").performScrollToNode(hasTestTag("schedule.booking.b1"))
        val label = bookingPart("ot")
        assertTrue("beside the place, not under it", label.positionInRoot.y < bookingPart("subtitle").positionInRoot.y)
        val start = bookingPart("title").positionInRoot.x
        val row = label.positionInRoot.x + label.size.width - start
        val place = label.positionInRoot.x - start
        assertTrue("the place has $place px of $row", place >= row / 2)
        for (part in listOf("title", "subtitle", "ot")) rule.textOf("schedule.booking.b1.$part").assertTextNotCut()
    }

    /** The rulebook's longest overtime words never squeeze the place: at the largest text on a small phone they go under it, and no word is split. */
    @Test fun aLongOvertimeLabelNeverSplitsThePlacesWords() {
        val ui = ready(operative = false).let { r ->
            r.copy(days = r.days.map { d -> d.copy(onSite = d.onSite.map { it.copy(title = "1234 Sarah James Electrical", overtime = "6.5h × 2 − 0.5h break = 12.5h") }) })
        }
        rule.showUnderEachCondition(content = {
            MyScheduleContent(ui, onClose = {}, onShift = {}, onSelect = {}, onOpenWarnings = {})
        }) { condition ->
            rule.onNodeWithTag("schedule.page").performScrollToNode(hasTestTag("schedule.booking.b1"))
            if (condition.small && condition.fontScale > 1f) bookingPart("subtitle").let { assertTrue("under the times", bookingPart("ot").positionInRoot.y >= it.positionInRoot.y + it.size.height) }
            for (part in listOf("title", "subtitle", "ot")) rule.textOf("schedule.booking.b1.$part").assertTextNotCut()
        }
    }

    private val note = "Bring keys. Gate 2 is locked until 08:00, ring Pat at the office first and sign in at the cabin before you go up. The lift is out of order."

    private fun withNote(operative: Boolean) = ready(operative).let { r -> r.copy(days = r.days.map { d -> d.copy(onSite = d.onSite.map { it.copy(note = note) }) }) }

    /** Known issue #1602: the note is one more grey line under the times, on the day and in the week; none, no line. */
    @Test fun theBookingsNoteStandsOnItsRowInBothViews() {
        var ui by mutableStateOf(withNote(operative = false))
        rule.setContent { MyScheduleContent(ui, onClose = {}, onShift = {}, onSelect = {}, onOpenWarnings = {}) }
        for (operative in listOf(false, true)) {
            rule.runOnIdle { ui = withNote(operative) }
            rule.onNodeWithTag("schedule.page").performScrollToNode(hasTestTag("schedule.booking.b1"))
            val line = bookingPart("note")
            assertTrue("under the times", line.positionInRoot.y >= bookingPart("subtitle").let { it.positionInRoot.y + it.size.height })
            // One stop for TalkBack, the note last, and nothing on it to press.
            rule.onNode(hasText(note) and hasText("C1 One") and hasText("07:30 – 16:00 · 8h")).assertExists().assert(hasNoClickAction())
            rule.onNodeWithTag("schedule.booking.m1.note", useUnmergedTree = true).assertDoesNotExist()
            rule.runOnIdle { ui = ready(operative) }
            rule.onNodeWithTag("schedule.booking.b1.note", useUnmergedTree = true).assertDoesNotExist()
        }
    }

    @Test fun aLongNoteIsWholeOnTheDayUnderEveryCondition() = aLongNoteIsWhole(operative = false)

    @Test fun aLongNoteIsWholeInTheWeekUnderEveryCondition() = aLongNoteIsWhole(operative = true)

    private fun aLongNoteIsWhole(operative: Boolean) {
        rule.showUnderEachCondition(content = { MyScheduleContent(withNote(operative), onClose = {}, onShift = {}, onSelect = {}, onOpenWarnings = {}) }) { _ ->
            rule.onNodeWithTag("schedule.page").performScrollToNode(hasTestTag("schedule.booking.b1"))
            rule.onNodeWithTag("schedule.booking.b1.note", useUnmergedTree = true).assertUsable()
            for (part in listOf("title", "subtitle", "note", "ot")) rule.textOf("schedule.booking.b1.$part").assertTextNotCut()
        }
    }

    /** RULEBOOK §9 `leaveHalfDayLabel`: a half day with nothing booked says which half and its hours; only a full day is "Annual Leave" alone. */
    @Test fun aHalfDayOfLeaveSaysWhichHalf() {
        fun week(slot: String, half: Boolean, pending: Boolean) = ready(operative = true).let { r ->
            r.copy(days = r.days.map { if (it.dayKey == "2026-12-11") it.copy(leaveSlot = slot, leaveHalf = half, leavePending = pending) else it })
        }
        var ui by mutableStateOf(week("AM 07:30–11:45", half = true, pending = false))
        rule.setContent { MyScheduleContent(ui, onClose = {}, onShift = {}, onSelect = {}, onOpenWarnings = {}) }
        rule.onNodeWithTag("schedule.page").performScrollToNode(hasTestTag("schedule.leave.2026-12-11"))
        rule.textOf("schedule.leave.2026-12-11").assertTextEquals("Annual Leave - AM 07:30–11:45")
        rule.runOnIdle { ui = week("PM 11:45–16:00", half = true, pending = true) }
        rule.textOf("schedule.leave.2026-12-11").assertTextEquals("Pending Annual Leave - PM 11:45–16:00")
        rule.runOnIdle { ui = week("Full day", half = false, pending = true) }
        rule.textOf("schedule.leave.2026-12-11").assertTextEquals("Pending Annual Leave")
    }

    /** A morning and an afternoon booked apart: the operative week names both, not the first alone. */
    @Test fun twoHalfDaysOnOneDayAreBothNamedInTheOperativeWeek() {
        val ui = ready(operative = true).let { r ->
            r.copy(days = r.days.map {
                if (it.dayKey == "2026-12-11") it.copy(leaveSlot = "PM 11:45–16:00", leaveHalf = true, leavePending = true, moreLeave = listOf(LeaveUi("AM 07:30–11:45", pending = false, half = true))) else it
            })
        }
        rule.showUnderEachCondition(content = { MyScheduleContent(ui, onClose = {}, onShift = {}, onSelect = {}, onOpenWarnings = {}) }) { _ ->
            rule.onNodeWithTag("schedule.page").performScrollToNode(hasTestTag("schedule.leave.2026-12-11"))
            rule.onNodeWithText("Pending Annual Leave - PM 11:45–16:00").assertExists()
            rule.onNodeWithText("Annual Leave - AM 07:30–11:45").assertExists()
            rule.assertTextsNotCut("schedule.leave.2026-12-11")
        }
    }

    /** iOS `ForEach(holidayBookings)`: two leave bookings on one day are two rows, each opening Annual leave. */
    @Test fun twoLeaveBookingsOnOneDayAreTwoRows() {
        var opened = 0
        val ui = ready(operative = false, selected = "2026-12-11").let { r ->
            r.copy(days = r.days.map { if (it.dayKey == "2026-12-11") it.copy(leaveSlot = "AM 07:30–11:45", moreLeave = listOf(LeaveUi("PM 11:45–16:00", pending = true))) else it })
        }
        rule.setContent { MyScheduleContent(ui, onClose = {}, onShift = {}, onSelect = {}, onOpenWarnings = {}, onOpenLeave = { opened++ }) }
        rule.onNodeWithTag("schedule.page").performScrollToNode(hasTestTag("schedule.leave.2026-12-11"))
        rule.onNodeWithText("AM 07:30–11:45", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("PM 11:45–16:00", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("schedule.leave.2026-12-11.open.2").performScrollTo().performClick()
        assertEquals(1, opened)
    }

    /** iOS `.fixedSize(vertical: true)`: a long place is shown whole, not cut to one line. */
    @Test fun aLongPlaceIsShownWholeOnItsRow() {
        val ui = ready(operative = false)
        val long = "C-2026-000123-EXT Riverside Walk Apartments, Block C, second floor and the plant room"
        rule.showUnderEachCondition(content = {
            MyScheduleContent(ui.copy(days = ui.days.map { d -> d.copy(attendance = d.attendance.map { it.copy(title = long) }) }), onClose = {}, onShift = {}, onSelect = {}, onOpenWarnings = {})
        }) { _ ->
            rule.onNodeWithTag("schedule.page").performScrollToNode(hasTestTag("schedule.booking.m1"))
            rule.textOf("schedule.booking.m1.title").assertTextNotCut()
        }
    }

    /** iOS posts `openHoliday`: the manager view's leave row opens Annual leave. */
    @Test fun theManagerViewsLeaveRowOpensAnnualLeave() {
        var opened = 0
        rule.setContent { MyScheduleContent(ready(operative = false, selected = "2026-12-11"), onClose = {}, onShift = {}, onSelect = {}, onOpenWarnings = {}, onOpenLeave = { opened++ }) }
        rule.onNodeWithTag("schedule.page").performScrollToNode(hasTestTag("schedule.leave.2026-12-11.open"))
        rule.onNodeWithTag("schedule.leave.2026-12-11.open").performClick()
        assertEquals(1, opened)
    }

    @Test fun nobodyElseSeesALockedTile() {
        show(MyScheduleUi.Locked)
        rule.onNodeWithTag("schedule.locked").assertIsDisplayed()
        // iOS `MyScheduleView.swift:769`: the big grey lock over the words.
        rule.assertLiftedTile("schedule.locked", PPFamily.System, on = PPInk.Card)
    }

    @Test fun theLockedPageUnderEachCondition() {
        rule.showUnderEachCondition(content = { MyScheduleContent(MyScheduleUi.Locked, onClose = {}, onShift = {}, onSelect = {}, onOpenWarnings = {}) }) {
            rule.assertTextsNotCut("schedule.locked")
        }
    }

    /** iOS `MyScheduleClashMarkerViews.swift:62–67`: the window's tile is red, and grey once the clash is approved. */
    @Test fun theClashWindowsTileIsRedAndGreyOnceApproved() {
        var approved by mutableStateOf(false)
        val clash = { ScheduleBookingUi("b1", "project", "C1 One", "07:30", "16:00", "8h", null, marker.copy(approved = approved)) }
        rule.setContent {
            val page = ready(operative = false)
            MyScheduleContent(page.copy(days = page.days.map { d -> if (d.isToday) d.copy(onSite = listOf(clash())) else d }), onClose = {}, onShift = {}, onSelect = {}, onOpenWarnings = {})
        }
        listOf(PPFamily.Alert, PPFamily.System).forEach { family ->
            rule.runOnIdle { approved = family == PPFamily.System }
            rule.onNodeWithTag("schedule.page").performScrollToNode(hasTestTag("schedule.booking.b1"))
            rule.onNodeWithTag("schedule.booking.b1.marker").performClick()
            rule.assertFamilyTile("schedule.marker.icon", family, 44.dp)
            rule.onNodeWithTag("schedule.marker.close").performClick()
        }
    }

    @Test fun noRulesSaysSo() {
        show(MyScheduleUi.RulesUnavailable)
        rule.onNodeWithTag("schedule.rulesUnavailable").assertIsDisplayed()
    }

    /** Q149, as the website and the iPhone: with bank holidays that could not be loaded the page works, and says nothing of it. */
    @Test fun missingBankHolidaysLeaveThePageUsable() {
        var ui by mutableStateOf<MyScheduleUi>(ready(operative = false).copy(holidaysMissing = true))
        rule.setContent { MyScheduleContent(ui, onClose = {}, onShift = { shifts += it }, onSelect = { picked += it }, onOpenWarnings = {}) }
        rule.onNodeWithTag("schedule.booking.m1").assertIsDisplayed()
        rule.onNodeWithText("Bank holidays could not be loaded", substring = true).assertDoesNotExist()
        rule.onNodeWithTag("schedule.next").performClick()
        assertEquals(listOf(1), shifts)
        ui = ready(operative = true).copy(holidaysMissing = true)
        rule.waitForIdle()
        rule.onNodeWithTag("schedule.weekRange").assertIsDisplayed()
        rule.onNodeWithText("Bank holidays could not be loaded", substring = true).assertDoesNotExist()
        rule.onNodeWithTag("schedule.nextWeek").performClick()
        assertEquals(listOf(1, 7), shifts)
        rule.onNodeWithTag("schedule.page").performScrollToNode(hasTestTag("schedule.leave.2026-12-11"))
        rule.onNodeWithTag("schedule.leave.2026-12-11").assertIsDisplayed()
    }

    private fun tile(day: String, tone: String?, headline: String?) = GridTileUi(day, tone, headline, null, null, null, null, false)

    private fun grid() = JobSchedulingUi.Ready(
        jobNumber = "C1", siteName = "One", todayKey = "2026-12-08", weekStartKey = "2026-12-07", dayKeys = week,
        people = listOf(GridRowUi("ollie", "Ollie Op", false, week.map { if (it == "2026-12-08") tile(it, "standard", "8h") else tile(it, null, null) })),
        subcontractors = emptyList(),
        legend = listOf("Standard", "Std + OT", "OT only", "Ann. leave", "Half day"),
        offline = false,
    )

    @Test fun theJobGridShowsTheWeek() {
        val moved = mutableListOf<Int>()
        rule.setContent { JobSchedulingContent(grid(), onClose = {}, onShift = { moved += it }) }
        rule.onNodeWithTag("jobgrid.jobNumber", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("jobgrid.siteName", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("jobgrid.row.ollie").assertIsDisplayed()
        rule.onNodeWithText("8h").assertIsDisplayed()
        rule.onNodeWithTag("jobgrid.nextWeek").performClick()
        assertEquals(listOf(1), moved)
        rule.onNodeWithTag("jobgrid.page").performScrollToNode(hasTestTag("jobgrid.legend"))
        rule.onNodeWithText("Std + OT").assertIsDisplayed()
        // iOS `SchedulingV2Legend`: each word has a square in the colour of the tiles it stands for.
        for (tone in listOf("standard", "split", "otOnly", "leave", "halfDay", "requested")) rule.onNodeWithTag("jobgrid.legend.$tone").assertExists()
    }

    /** Q149, as the website and the iPhone: with bank holidays that could not be loaded the job's page works, and says nothing of it. */
    @Test fun missingBankHolidaysLeaveTheJobGridUsable() {
        val moved = mutableListOf<Int>()
        rule.setContent { JobSchedulingContent(grid().copy(holidaysMissing = true), onClose = {}, onShift = { moved += it }) }
        rule.onNodeWithTag("jobgrid.row.ollie").assertIsDisplayed()
        rule.onNodeWithTag("jobgrid.nextWeek").performClick()
        assertEquals(listOf(1), moved)
        // The page builds its rows as they are scrolled to: looked for down the whole of it, not only among those in view.
        rule.onNodeWithTag("jobgrid.page").performScrollToNode(hasTestTag("jobgrid.legend"))
        assertThrows(AssertionError::class.java) {
            rule.onNodeWithTag("jobgrid.page").performScrollToNode(hasText("Bank holidays could not be loaded", substring = true))
        }
    }

    private fun fullGrid() = grid().let { g ->
        g.copy(
            people = g.people.map { it.copy(role = GridRole.Operative) } +
                GridRowUi("mo", "Mo Manager", false, week.map { if (it == "2026-12-08") tile(it, "standard", "8h") else tile(it, null, null).copy(leave = "AL") }, GridRole.Manager),
            subcontractors = listOf(GridRowUi("sub:1", "Sparks Ltd", false, week.map { tile(it, if (it == "2026-12-09") "standard" else null, null) }, GridRole.Subcontractor)),
            clientLine = "Acme · Leeds LS1 4AB", typeLabel = "CAT A", weekendDays = setOf("2026-12-12", "2026-12-13"),
        )
    }

    /** iOS `schedulingNavyHeader`, `schedulingGridHeader` and `schedulingSectionLabel`: the job, the figures, the day counts, the roles. */
    @Test fun theJobGridNamesTheJobAndCountsItsPeople() {
        rule.setContent { JobSchedulingContent(fullGrid(), onClose = {}, onShift = {}) }
        rule.onNodeWithText("ACME · LEEDS LS1 4AB").assertIsDisplayed()
        rule.onNodeWithText("CAT A").assertIsDisplayed()
        rule.onNodeWithText("7 Dec 2026", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("jobgrid.page").performScrollToNode(hasTestTag("jobgrid.day.2026-12-08"))
        // Leave alone is not a booking: Mo counts on Tuesday only.
        rule.onNodeWithTag("jobgrid.day.2026-12-08").assertContentDescriptionEquals("Tuesday, 8 December 2026, 2 booked, today")
        rule.onNodeWithTag("jobgrid.day.2026-12-09").assertContentDescriptionEquals("Wednesday, 9 December 2026, 1 booked")
        rule.onNodeWithText("2 people").assertExists()
        rule.onNodeWithTag("jobgrid.page").performScrollToNode(hasTestTag("jobgrid.row.mo"))
        rule.onNodeWithTag("jobgrid.row.mo.role", useUnmergedTree = true).assertTextEquals("Mgr")
        rule.onNodeWithTag("jobgrid.page").performScrollToNode(hasTestTag("jobgrid.row.sub:1"))
        rule.onNodeWithTag("jobgrid.row.sub:1.role", useUnmergedTree = true).assertTextEquals("Sub")
    }

    @Test fun theJobGridUnderEachCondition() {
        rule.showUnderEachCondition(content = { JobSchedulingContent(fullGrid(), onClose = {}, onShift = {}) }) { condition ->
            for (tag in listOf("jobgrid.client", "jobgrid.type", "jobgrid.week", "jobgrid.stat.people")) {
                rule.onNodeWithTag("jobgrid.page", useUnmergedTree = true).performScrollToNode(hasTestTag(tag))
                rule.assertTextsNotCut(tag)
            }
            rule.onNodeWithTag("jobgrid.page").performScrollToNode(hasTestTag("jobgrid.row.mo"))
            rule.assertTextsNotCut("jobgrid.row.mo.role")
            rule.onNodeWithTag("jobgrid.page").performScrollToNode(hasTestTag("jobgrid.row.sub:1"))
            rule.assertTextsNotCut("jobgrid.row.sub:1.role")
            if (condition.dark) rule.onNodeWithText("Sparks Ltd", useUnmergedTree = true).assertStandsOutInDark()
        }
    }

    /** iOS `schedulingWeekOverviewSection`: one card of 18 round the days, everybody booked and the firms, none for each. */
    @Test fun theJobGridIsOneCardRoundEverybody() {
        var ui by mutableStateOf(grid())
        var online by mutableStateOf(true)
        rule.setContent { WithSignal(online) { JobSchedulingContent(ui, onClose = {}, onShift = {}) } }
        rule.assertCornerRadius("jobgrid.grid", 18.dp)
        ui = fullGrid()
        rule.waitForIdle()
        for (tag in listOf("jobgrid.day.2026-12-08", "jobgrid.row.ollie", "jobgrid.row.mo", "jobgrid.row.sub:1")) {
            rule.onNodeWithTag("jobgrid.page").performScrollToNode(hasTestTag(tag))
            rule.onNode(hasTestTag(tag) and hasAnyAncestor(hasTestTag("jobgrid.grid"))).assertExists()
        }
        ui = grid().copy(people = emptyList())
        rule.waitForIdle()
        rule.onNodeWithTag("jobgrid.page").performScrollToNode(hasTestTag("jobgrid.empty"))
        rule.onNode(hasTestTag("jobgrid.empty") and hasAnyAncestor(hasTestTag("jobgrid.grid"))).assertTextEquals("No operatives or managers booked this week")
        ui = grid().copy(people = emptyList(), peopleUnread = NotRead.FAILED)
        rule.waitForIdle()
        rule.onNode(hasTestTag("jobgrid.empty") and hasAnyAncestor(hasTestTag("jobgrid.grid"))).assertTextEquals("Could not load this list")
        // Row 1784: the firms' bookings on their own.
        rule.onNodeWithTag("jobgrid.subcontractors.unread").assertDoesNotExist()
        ui = grid().copy(people = emptyList(), subcontractors = emptyList(), subcontractorsUnread = NotRead.FAILED)
        rule.waitForIdle()
        rule.onNode(hasTestTag("jobgrid.empty") and hasAnyAncestor(hasTestTag("jobgrid.grid"))).assertTextEquals("No operatives or managers booked this week")
        rule.onNodeWithTag("jobgrid.page").performScrollToNode(hasTestTag("jobgrid.subcontractors.unread"))
        rule.onNode(hasTestTag("jobgrid.subcontractors.unread") and hasAnyAncestor(hasTestTag("jobgrid.grid"))).assertTextEquals("Could not load this list")
        // None here and no answer yet: a company that books no firms would read it on every week without a signal.
        ui = grid().copy(subcontractors = emptyList(), subcontractorsUnread = NotRead.WAITING)
        for (signal in listOf(true, false)) {
            online = signal
            rule.waitForIdle()
            rule.onNodeWithTag("jobgrid.subcontractors.unread").assertDoesNotExist()
        }
    }

    /** Known issue #797: a booking this person may not make has no card, where iOS fades it with no word of why. */
    @Test fun theJobGridOffersOnlyTheBookingsThisPersonMayMake() {
        val pressed = mutableListOf<String>()
        var ui by mutableStateOf(grid())
        rule.setContent { JobSchedulingContent(ui, onClose = {}, onShift = {}, onBookPeople = { pressed += "people" }, onBookSub = { pressed += "sub" }) }
        rule.onNodeWithTag("projectDetail.person2Fill").assertDoesNotExist()
        rule.onNodeWithTag("projectDetail.building2Fill").assertDoesNotExist()
        ui = grid().copy(mayBookPeople = true)
        rule.waitForIdle()
        rule.onNodeWithTag("projectDetail.person2Fill").assertIsDisplayed().performClick()
        rule.onNodeWithTag("projectDetail.building2Fill").assertDoesNotExist()
        rule.assertLiftedTile("projectDetail.person2Fill", PPFamily.Plan, 38.dp, on = PPInk.Card)
        ui = grid().copy(mayBookSub = true)
        rule.waitForIdle()
        rule.onNodeWithTag("projectDetail.person2Fill").assertDoesNotExist()
        rule.onNodeWithTag("projectDetail.building2Fill").assertIsDisplayed().performClick()
        assertEquals(listOf("people", "sub"), pressed)
        rule.onNodeWithTag("jobgrid.bookingRulesUnavailable").assertDoesNotExist()
    }

    /** With no rulebook answer about who may book, the page says so where the cards would be (they used to vanish without a word). */
    @Test fun theJobGridSaysWhenItCouldNotAskWhoMayBook() {
        var ui by mutableStateOf(grid().copy(bookingUnanswered = true))
        rule.setContent { JobSchedulingContent(ui, onClose = {}, onShift = {}) }
        rule.onNodeWithTag("jobgrid.bookingRulesUnavailable").assertIsDisplayed().assertTextEquals("Couldn't load the rules — try again")
        rule.onNodeWithTag("projectDetail.person2Fill").assertDoesNotExist()
        rule.onNodeWithTag("projectDetail.building2Fill").assertDoesNotExist()
        // One answered, the other not: its card and the sentence.
        ui = grid().copy(mayBookPeople = true, bookingUnanswered = true)
        rule.waitForIdle()
        rule.onNodeWithTag("projectDetail.person2Fill").assertIsDisplayed()
        rule.onNodeWithTag("jobgrid.bookingRulesUnavailable").assertIsDisplayed()
    }

    /** An inactive job takes no new people (RULEBOOK §21 `bookableJobs`): the page says so where "Book people" would be; "Book a sub" stays. */
    @Test fun theJobGridSaysWhenTheJobMayNotBeBooked() {
        rule.showUnderEachCondition(content = {
            JobSchedulingContent(grid().copy(mayBookSub = true, notBookable = true), onClose = {}, onShift = {})
        }) { _ ->
            rule.onNodeWithTag("jobgrid.page").performScrollToNode(hasTestTag("jobgrid.notBookable"))
            rule.onNodeWithTag("jobgrid.notBookable").assertUsable().assertTextEquals("This job can't be booked: it is inactive, or you don't manage it.")
            rule.assertTextsNotCut("jobgrid.notBookable")
            rule.onNodeWithTag("projectDetail.person2Fill").assertDoesNotExist()
            rule.onNodeWithTag("projectDetail.building2Fill").assertExists()
        }
        // What is booked still shows.
        rule.onNodeWithTag("jobgrid.page").performScrollToNode(hasTestTag("jobgrid.row.ollie"))
    }

    @Test fun theJobGridIsForSchedulers() {
        rule.setContent { JobSchedulingContent(JobSchedulingUi.Locked, onClose = {}, onShift = {}) }
        rule.onNodeWithText("You can't open scheduling").assertIsDisplayed()
    }

    /** The notice has no card, as iOS's `ContentUnavailableView`: whole and readable on the page itself. */
    @Test fun theJobGridsNoticeUnderEachCondition() {
        rule.showUnderEachCondition(content = { JobSchedulingContent(JobSchedulingUi.Locked, onClose = {}, onShift = {}) }) { condition ->
            for (tag in listOf("jobgrid.locked.title", "jobgrid.locked.detail")) {
                rule.onNodeWithTag("jobgrid.page").performScrollToNode(hasTestTag(tag))
                rule.onNodeWithTag(tag).assertUsable()
                rule.assertTextsNotCut(tag)
                if (condition.dark) rule.textOf(tag).assertStandsOutInDark()
            }
        }
    }

    /**
     * Launch checklist 6.7: My Schedule's manager view at the largest text, in dark mode, on a small phone and all
     * together: the day arrows and every day of the week strip can be seen and pressed, each tile iOS's fixed 48 × 64
     * with its weekday and date not cut by a limit, and the day's bookings can be scrolled to.
     */
    @Test fun staysUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        rule.showUnderEachCondition(content = {
            MyScheduleContent(ready(operative = false, multi = emptyList()), onClose = {}, onShift = { shifts += it }, onSelect = { picked += it }, onOpenWarnings = { warningsOpened++ })
        }) { condition ->
            rule.onNodeWithTag("schedule.title").assertUsable().assertTextNotCut()
            rule.onNodeWithTag("schedule.previous").assertUsable().performClick()
            rule.onNodeWithTag("schedule.next").assertUsable().performClick()
            // The clip: the strip is exactly the tiles' 64 tall, so nothing taller is drawn outside it.
            rule.onNodeWithTag("schedule.strip").assertHeightIsEqualTo(64.dp)
            // iOS runs the strip edge to edge under the header's 16 gutter (:1651–1663); its first tile starts 16 in.
            // Measured first, at the strip's start: `assertUsable` below scrolls each tile into reach, which on the 320 dp
            // phone scrolls the strip (iOS's `ScrollView` has no scroll to the chosen day either, :1651–1663).
            // (Positions and sizes as laid out: bounds in root would be clipped to the header's padded content.)
            val page = rule.onNodeWithTag("schedule.page").fetchSemanticsNode()
            val strip = rule.onNodeWithTag("schedule.strip").fetchSemanticsNode()
            val tile = rule.onNodeWithTag("schedule.strip.${week[0]}").fetchSemanticsNode()
            with(rule.density) {
                assertEquals("the strip starts at the screen's edge", 0f, (strip.positionInRoot.x - page.positionInRoot.x).toDp().value, 0.75f)
                assertEquals("the strip is as wide as the screen", page.size.width.toDp().value, strip.size.width.toDp().value, 0.75f)
                assertEquals("the first tile starts 16 in", 16f, (tile.positionInRoot.x - page.positionInRoot.x).toDp().value, 0.75f)
            }
            week.forEach { key ->
                // iOS `dayButton`: a fixed 48 × 64 tile at every text size (`MyScheduleView.swift:1695`) in a sideways
                // `ScrollView` (:1652), so none is squeezed or grown to fit.
                rule.onNodeWithTag("schedule.strip.$key").assertUsable().assertWidthIsEqualTo(48.dp).assertHeightIsEqualTo(64.dp)
                // Its texts have no line limit or minimumScaleFactor on iOS (:1673–1680): no "…" and no shrinking. At
                // large text they are taller than the tile, and what does not fit is CLIPPED, as iOS's `ScrollView`
                // clips: this checks that iOS behaviour, not that the words are whole.
                assertNoLineLimitAsOnIos("schedule.strip.$key")
            }
            // iOS `HStack(spacing: 8)` (:1653): 8 between tiles.
            // As laid out (the strip may be scrolled by now, and bounds in root are clipped to it).
            val first = rule.onNodeWithTag("schedule.strip.${week[0]}").fetchSemanticsNode()
            val second = rule.onNodeWithTag("schedule.strip.${week[1]}").fetchSemanticsNode()
            assertEquals("the gap between tiles", 8f, with(rule.density) { (second.positionInRoot.x - first.positionInRoot.x - first.size.width).toDp() }.value, 0.75f)
            rule.onNodeWithTag("schedule.strip.${week.last()}").performScrollTo().performClick()
            rule.onNodeWithTag("schedule.page").performScrollToNode(hasTestTag("schedule.booking.m1"))
            rule.onNodeWithTag("schedule.booking.m1").assertUsable()
            if (condition.dark) rule.textOf("schedule.booking.m1").assertStandsOutInDark()
            rule.onNodeWithTag("schedule.page").performScrollToNode(hasTestTag("schedule.booking.b1"))
            rule.onNodeWithTag("schedule.booking.b1").assertUsable()
        }
        val times = PhoneCondition.entries.size
        assertEquals(List(times) { listOf(-1, 1) }.flatten(), shifts)
        assertEquals(List(times) { week.last() }, picked)
    }

    /**
     * iOS sets no `lineLimit` on the week strip's texts (`MyScheduleView.swift:1673–1680`): Android's have no line
     * limit and no "…" either (`maxLines` unlimited, overflow clipped by the tile, not ellipsized).
     */
    private fun assertNoLineLimitAsOnIos(tag: String) {
        val texts = rule.onAllNodes(
            (hasTestTag(tag) or hasAnyAncestor(hasTestTag(tag))) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Text),
            useUnmergedTree = true,
        )
        val count = texts.fetchSemanticsNodes().size
        assertTrue("no text in $tag", count > 0)
        repeat(count) { i ->
            val layouts = mutableListOf<TextLayoutResult>()
            texts[i].fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(layouts)
            layouts.forEach { layout ->
                assertEquals("${layout.layoutInput.text}: no line limit, as iOS", Int.MAX_VALUE, layout.layoutInput.maxLines)
                assertEquals("${layout.layoutInput.text}: no \"…\", as iOS", TextOverflow.Clip, layout.layoutInput.overflow)
            }
        }
    }
}
