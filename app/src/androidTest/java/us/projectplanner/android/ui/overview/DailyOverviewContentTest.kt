package us.projectplanner.android.ui.overview

import androidx.activity.ComponentActivity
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

@RunWith(AndroidJUnit4::class)
class DailyOverviewContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val person = PersonRow("b1", "Ollie Op", "OO", "07:30–16:00", "8h", "labour")

    private fun view(isToday: Boolean = true, leave: List<LeaveRow>? = emptyList(), offline: Boolean = false) = OverviewView(
        dayKey = "2026-12-08", dayLabel = "Tuesday, 8 December 2026", isToday = isToday, labourHours = 16.0,
        standardHours = 15.5, standardLabel = "Standard hrs", standardHint = null, overtimeText = "0.5h",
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
        rule.onNodeWithTag("dailyOverview.dayLabel").assertIsDisplayed()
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

    @Test fun noRulesSaysSoAndGuessesNothing() {
        show(OverviewUi.RulesUnavailable)
        rule.onNodeWithText("Couldn't load the rules — try again").assertIsDisplayed()
        rule.onNodeWithTag("dailyOverview.hours").assertDoesNotExist()
    }
}
