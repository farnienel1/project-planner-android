package us.projectplanner.android.ui.dates

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.Instant
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import us.projectplanner.android.data.AccountLoad
import us.projectplanner.android.data.InboxRow
import us.projectplanner.android.ui.notifications.NotificationsInboxContent
import us.projectplanner.android.ui.schedule.MyScheduleContent
import us.projectplanner.android.ui.schedule.MyScheduleUi
import us.projectplanner.android.ui.schedule.ScheduleDayUi

/**
 * Launch checklist 6.6 on screen: the phone set to another time zone still shows the organisation's days. Each test
 * runs with the app process's default zone (what `java.time` and Material read as the phone's zone) set far from the
 * UK organisation's Europe/London, and puts it back afterwards. The screens get their days from the rulebook
 * (`dayKeyInOrganizationZone`, `organizationTimeZone`), so here they are handed the organisation's days and moments half
 * an hour either side of London's midnight.
 *
 * What would really fail on a phone-zone bug: the inbox times (a moment formatted in the phone's zone), the selected
 * day in Choose a day and Date Overview (the picker's UTC midnight read in the phone's zone), and the picked day read
 * back in Pago Pago (UTC−11 moves a UTC midnight to the day before; Kiritimati keeps it). My Schedule's title and
 * "Today" are handed the organisation's day keys, so that test guards formatting only.
 *
 * iOS: every screen formats in `OrganizationRulebookContext.timeZone` / `.calendar`, pickers included
 * (`.environment(\.timeZone, OrganizationRulebookContext.timeZone)`).
 */
abstract class PhoneZoneScreens(private val phoneZone: String) {
    private val zoneRule = object : ExternalResource() {
        private var before: TimeZone? = null
        override fun before() {
            before = TimeZone.getDefault()
            TimeZone.setDefault(TimeZone.getTimeZone(phoneZone))
        }
        override fun after() {
            before?.let(TimeZone::setDefault)
        }
    }
    private val compose = createAndroidComposeRule<ComponentActivity>()

    /** The zone is set before the activity starts and put back after it closes. */
    @get:Rule val rules: TestRule = RuleChain.outerRule(zoneRule).around(compose)

    private val london = "Europe/London"

    private val week = listOf("2026-12-07", "2026-12-08", "2026-12-09", "2026-12-10", "2026-12-11", "2026-12-12", "2026-12-13")

    /** A calendar day cell for [day] of December (English, either "December 11, 2026" or "11 December 2026"). */
    private fun decemberDay(day: Int) = SemanticsMatcher("December $day") { node ->
        val words = node.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }.orEmpty() +
            " " + node.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ").orEmpty()
        words.contains("December") && Regex("\\b$day\\b").containsMatchIn(words)
    }

    @Test fun thePhoneReallyIsInAnotherZone() {
        assertEquals(phoneZone, TimeZone.getDefault().id)
    }

    @Test fun theInboxShowsEachMomentInTheOrganisationsZone() {
        fun row(id: String, iso: String) = InboxRow(
            id = id, type = "booked_onto_job", title = "Booked $id", message = "On site", detail = null,
            createdAtMs = Instant.parse(iso).toEpochMilli(), isRead = false, destination = null,
        )
        val rows = listOf(row("late", "2026-12-11T23:30:00Z"), row("early", "2026-12-12T00:30:00Z"))
        compose.setContent { NotificationsInboxContent(AccountLoad.Ready(rows), london, onBack = {}, onOpen = {}) }
        // 23:30 London on the 11th is the 12th in Kiritimati; 00:30 London on the 12th is the 11th in Pago Pago.
        compose.onNodeWithText("11 Dec 2026, 23:30", substring = true, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("12 Dec 2026, 00:30", substring = true, useUnmergedTree = true).assertIsDisplayed()
    }

    @Test fun myScheduleShowsTheOrganisationsToday() {
        // The view model's today is the rulebook's `dayKeyInOrganizationZone(now, Europe/London)`: Friday the 11th.
        val ui = MyScheduleUi.Ready(
            operative = false, selectedKey = "2026-12-11", todayKey = "2026-12-11", weekStartKey = week.first(), weekEndKey = week.last(),
            days = week.map { ScheduleDayUi(it, it == "2026-12-11", null, false, emptyList(), emptyList()) }, offline = false,
        )
        compose.setContent { MyScheduleContent(ui, onClose = {}, onShift = {}, onSelect = {}, onOpenWarnings = {}) }
        compose.onNodeWithTag("schedule.day", useUnmergedTree = true).assertTextEquals("Friday, 11 Dec")
        compose.onNodeWithText("Today · Tap to pick a day", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test fun chooseADayOpensOnTheOrganisationsDay() {
        val ui = MyScheduleUi.Ready(
            operative = false, selectedKey = "2026-12-11", todayKey = "2026-12-11", weekStartKey = week.first(), weekEndKey = week.last(),
            days = week.map { ScheduleDayUi(it, it == "2026-12-11", null, false, emptyList(), emptyList()) }, offline = false,
        )
        val picked = mutableListOf<Long>()
        compose.setContent { MyScheduleContent(ui, onClose = {}, onShift = {}, onSelect = {}, onOpenWarnings = {}, onPickDay = { picked += it }) }
        compose.onNodeWithTag("schedule.pickDay").performClick()
        // The picker holds the day as its UTC midnight: the 11th stays selected whatever the phone's zone.
        compose.onNode(decemberDay(11) and isSelected()).assertIsDisplayed()
        compose.onNode(decemberDay(14)).performClick()
        compose.waitForIdle()
        assertEquals(listOf("2026-12-14"), picked.map(PickedDay::dayKey))
    }

    @Test fun dateOverviewsCalendarOpensOnTheOrganisationsToday() {
        // `PickedDay.dateOverviewBounds`: the rulebook's today for London and a year either side.
        val bounds = DayPickerBounds("2026-12-11", "2025-12-11", "2027-12-11")
        val picked = mutableListOf<Long>()
        compose.setContent { DateOverviewCalendar(bounds, onPicked = { picked += it }) }
        compose.onNode(decemberDay(11) and isSelected()).assertIsDisplayed()
        compose.onNode(decemberDay(12)).performClick()
        compose.waitForIdle()
        assertEquals(listOf("2026-12-12"), picked.map(PickedDay::dayKey))
    }
}

/** The phone at UTC+14: London's late evening is already tomorrow here. */
@RunWith(AndroidJUnit4::class)
class PhoneInKiritimatiScreensTest : PhoneZoneScreens("Pacific/Kiritimati")

/** The phone at UTC−11: London's small hours are still yesterday here. */
@RunWith(AndroidJUnit4::class)
class PhoneInPagoPagoScreensTest : PhoneZoneScreens("Pacific/Pago_Pago")
