package us.projectplanner.android.ui.dates

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.ui.overview.DailyOverviewContent
import us.projectplanner.android.ui.overview.DateOverviewContent
import us.projectplanner.android.ui.overview.JobCard
import us.projectplanner.android.ui.overview.LeaveCoverRow
import us.projectplanner.android.ui.overview.OverviewUi
import us.projectplanner.android.ui.overview.OverviewView
import us.projectplanner.android.ui.schedule.MyScheduleContent
import us.projectplanner.android.ui.schedule.MyScheduleUi
import us.projectplanner.android.ui.schedule.ScheduleDayUi

/**
 * The day pickers (iOS `MyScheduleView` "Choose a day", `DailyOverviewView` "View by date" / Date Overview and the job
 * card's "Open project →"), with no live data. A picked day reaches the view model as the picker's UTC-midnight millis.
 */
@RunWith(AndroidJUnit4::class)
class DayPickersContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    /** A calendar day cell for [day] of December (English, either "December 15, 2026" or "15 December 2026"). */
    private fun decemberDay(day: Int) = SemanticsMatcher("December $day") { node ->
        val words = node.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }.orEmpty() +
            " " + node.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ").orEmpty()
        words.contains("December") && Regex("\\b$day\\b").containsMatchIn(words)
    }

    // MARK: My Schedule

    /** The organisation's calendar on the app's engine (London, 12 December 2026). */
    private val calendar = OrgCalendarForTests.calendar()

    private val week = listOf("2026-12-07", "2026-12-08", "2026-12-09", "2026-12-10", "2026-12-11", "2026-12-12", "2026-12-13")

    private fun schedule(operative: Boolean = false) = MyScheduleUi.Ready(
        operative, "2026-12-08", "2026-12-08", "2026-12-07", "2026-12-13",
        week.map { ScheduleDayUi(it, it == "2026-12-08", null, false, emptyList(), emptyList()) }, offline = false, noBookings = "No bookings".takeIf { operative },
    )

    @Test fun theCaptionOpensChooseADayAndAPickClosesIt() {
        val picked = mutableListOf<Long>()
        rule.setContent {
            WithOrgCalendar(calendar) {
                MyScheduleContent(schedule(), onClose = {}, onShift = {}, onSelect = {}, onOpenWarnings = {}, onPickDay = { picked += it })
            }
        }
        rule.onNodeWithText("Today · Tap to pick a day", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("schedule.pickDay").performClick()
        rule.waitForDayGrid("December 2026")
        rule.onNodeWithText("Choose a day", useUnmergedTree = true).assertIsDisplayed()
        rule.onNode(decemberDay(15)).performClick()
        rule.waitForIdle()
        assertEquals(listOf(PickedDay.utcMillis("2026-12-15")), picked)
        rule.onNodeWithTag("schedule.chooseDay").assertDoesNotExist()
    }

    @Test fun doneClosesChooseADayWithoutAPick() {
        val picked = mutableListOf<Long>()
        rule.setContent {
            MyScheduleContent(schedule(), onClose = {}, onShift = {}, onSelect = {}, onOpenWarnings = {}, onPickDay = { picked += it })
        }
        rule.onNodeWithTag("schedule.pickDay").performClick()
        rule.onNodeWithTag("schedule.chooseDay.done").performClick()
        rule.onNodeWithTag("schedule.chooseDay").assertDoesNotExist()
        assertTrue(picked.isEmpty())
    }

    @Test fun theOperativeWeekHasNoDayPicker() {
        rule.setContent { MyScheduleContent(schedule(operative = true), onClose = {}, onShift = {}, onSelect = {}, onOpenWarnings = {}) }
        rule.onNodeWithTag("schedule.pickDay").assertDoesNotExist()
    }

    // MARK: Daily Overview

    private fun overview(isToday: Boolean = true, collections: Map<String, String> = mapOf("job-1" to "projects", "sw-2" to "smallWorks")) = OverviewView(
        dayKey = "2026-12-08", dayLabel = "Tuesday, 8 December 2026", isToday = isToday, labourHoursText = "0",
        standardHoursText = "0", standardLabel = "Standard hrs", standardHint = null, overtimeText = null, overtimeHoursText = "0",
        peopleCount = 0, jobsCount = 3, bookedPeopleCount = 0, unbookedCount = 0, unbookedNames = emptyList(),
        officeCount = 0, wfhCount = 0, onSiteCount = 0, leaveCover = emptyList(), leave = emptyList(), otherGroups = emptyList(),
        siteSurvey = emptyList(),
        jobs = listOf(
            JobCard("job-1", "job-1", "J100", "High St", false, "8h booked", emptyList()),
            JobCard("sw-2", "sw-2", "S2", "Mill Ln", true, "4h booked", emptyList()),
            JobCard("unknown", null, "Unknown job", "", false, "2h booked", emptyList()),
        ),
        empty = false, fromCache = false, offline = false, jobCollections = collections,
    )

    @Test fun viewByDateAndTheCaptionOpenDateOverview() {
        var opened = 0
        rule.setContent {
            DailyOverviewContent(OverviewUi.Ready(overview()), onClose = {}, onBack = {}, onNext = {}, onViewByDate = { opened++ })
        }
        rule.onNodeWithText("TODAY · TAP TO CHANGE", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("dailyOverview.viewByDate").performClick()
        rule.onNodeWithTag("dailyOverview.calendar").performClick()
        assertEquals(2, opened)
    }

    @Test fun anotherDaysCaptionSaysTapToChange() {
        rule.setContent { DailyOverviewContent(OverviewUi.Ready(overview(isToday = false)), onClose = {}, onBack = {}, onNext = {}) }
        rule.onNodeWithText("TAP TO CHANGE", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test fun aLoadedJobsCardOpensItsPage() {
        val opened = mutableListOf<Pair<String, String>>()
        rule.setContent {
            DailyOverviewContent(OverviewUi.Ready(overview()), onClose = {}, onBack = {}, onNext = {}, onOpenJob = { id, kind -> opened += id to kind })
        }
        rule.onNodeWithTag("dailyOverview.job.job-1.open").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Open project", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("dailyOverview.job.job-1.open").performClick()
        rule.onNodeWithTag("dailyOverview.job.sw-2.open").performScrollTo()
        rule.onNodeWithText("Open small works", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("dailyOverview.job.sw-2.open").performClick()
        assertEquals(listOf("job-1" to "projects", "sw-2" to "smallWorks"), opened)
        // An "Unknown job" card (no loaded job) has no footer, as iOS.
        rule.onNodeWithTag("dailyOverview.job.unknown.open").assertDoesNotExist()
    }

    @Test fun aJobThatIsNotLoadedHasNoFooter() {
        rule.setContent { DailyOverviewContent(OverviewUi.Ready(overview(collections = emptyMap())), onClose = {}, onBack = {}, onNext = {}) }
        rule.onNodeWithTag("dailyOverview.job.job-1.open").assertDoesNotExist()
    }

    // MARK: Date Overview

    /**
     * The iPhone's Date Overview is its Daily overview for the day picked, "Book labour" included
     * (`DailyOverviewView(displayDate:)`, `canBookLabour`); here neither card had it.
     */
    @Test fun dateOverviewBooksLabourOnTheDayPicked() {
        val booked = mutableListOf<String>()
        val day = overview(isToday = false).copy(
            unbookedCount = 1, unbookedNames = listOf("Una Booked"), canBookLabour = true,
            leaveCover = listOf(LeaveCoverRow("lc-1", "Bea Bee", "AM annual leave", "Not booked: 13:00–16:00")),
        )
        var ui by mutableStateOf<OverviewUi>(OverviewUi.Ready(day))
        rule.setContent {
            WithOrgCalendar(calendar) {
                DateOverviewContent(
                    DayPickerBounds("2026-12-12", "2025-12-12", "2027-12-12"), ui, onPick = {}, onDone = {},
                    onBookLabour = { booked += it }, dayKey = "2026-12-08",
                )
            }
        }
        // The month comes from the rulebook, off the main thread, and is lower than the space kept for it: what stands under the
        // calendar moves up as it arrives, and a tap in that moment missed the button.
        rule.waitUntil(20_000) { rule.onAllNodesWithTag("dateOverview.calendar.loading").fetchSemanticsNodes().isEmpty() }
        rule.onNodeWithTag("dailyOverview.bookLabour").performScrollTo().performClick()
        rule.runOnIdle { assertEquals("the Unbooked labour card's button", listOf("2026-12-08"), booked) }
        rule.onNodeWithTag("dailyOverview.leaveCover.bookLabour").performScrollTo().performClick()
        rule.runOnIdle { assertEquals("and the Half-day unbooked card's", listOf("2026-12-08", "2026-12-08"), booked) }
        // `canScheduleOperatives` says no, or gives no answer: no button.
        rule.runOnIdle { ui = OverviewUi.Ready(day.copy(canBookLabour = false)) }
        rule.onNodeWithTag("dailyOverview.bookLabour").assertDoesNotExist()
        // The day picked is named while its bookings load.
        rule.runOnIdle { ui = OverviewUi.Loading }
        rule.onNodeWithTag("dateOverview.dayLabel").assertTextEquals("Tuesday, 8 December 2026")
    }

    @Test fun dateOverviewOffersOnlyTheRulebooksDaysAndStaysOpen() {
        val picked = mutableListOf<Long>()
        var done = 0
        // Narrow ends, so days outside them are in the month shown.
        val bounds = DayPickerBounds("2026-12-12", "2026-12-10", "2026-12-14")
        rule.setContent {
            WithOrgCalendar(calendar) {
                DateOverviewContent(bounds, OverviewUi.Ready(overview(isToday = false)), onPick = { picked += it }, onDone = { done++ })
            }
        }
        rule.waitForDayGrid("December 2026")
        rule.onNodeWithText("Date Overview").assertIsDisplayed()
        rule.onNodeWithText("Select date").assertIsDisplayed()
        rule.onNode(decemberDay(20)).assertIsNotEnabled()
        rule.onNode(decemberDay(9)).assertIsNotEnabled()
        rule.onNode(decemberDay(13)).assertIsEnabled().performClick()
        rule.waitForIdle()
        assertEquals(listOf(PickedDay.utcMillis("2026-12-13")), picked)
        // The calendar stays open under the title (iOS: the picked day shows underneath).
        rule.onNodeWithTag("dateOverview.picker").assertIsDisplayed()
        rule.onNodeWithText("DAILY OVERVIEW").assertIsDisplayed()
        rule.onNodeWithTag("dateOverview.done").performClick()
        assertEquals(1, done)
    }
}
