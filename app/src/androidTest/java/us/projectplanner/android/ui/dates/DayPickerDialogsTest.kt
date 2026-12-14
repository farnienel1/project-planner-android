package us.projectplanner.android.ui.dates

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.ui.SmallPhoneLargeFont

/**
 * My Schedule's "Choose a day" dialog and Date Overview's calendar on their own (iOS `MyScheduleView` day sheet,
 * `HistoricDailyOverviewView`). `DayPickersContentTest` opens them from their pages; this covers the day they open on,
 * the order of pick and close, the rulebook's bounds, Done for TalkBack, and the calendar at large text.
 */
@RunWith(AndroidJUnit4::class)
class DayPickerDialogsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    /** A calendar day cell for [day] of December (English, either "December 15, 2026" or "15 December 2026"). */
    private fun decemberDay(day: Int) = SemanticsMatcher("December $day") { node ->
        val words = node.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }.orEmpty() +
            " " + node.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ").orEmpty()
        words.contains("December") && Regex("\\b$day\\b").containsMatchIn(words)
    }

    private val events = mutableListOf<String>()

    /** The organisation's calendar on the app's engine (London, 12 December 2026). */
    private val calendar = OrgCalendarForTests.calendar()

    @Test fun chooseADayOpensOnTheDayShownWithANamedDoneButton() {
        rule.setContent { WithOrgCalendar(calendar) { ChooseDayDialog("2026-12-08", onPicked = { events += "picked:$it" }, onDismiss = { events += "dismiss" }) } }
        rule.waitForDayGrid("December 2026")
        rule.onNodeWithTag("schedule.chooseDay").assertIsDisplayed()
        rule.onNodeWithText("Choose a day").assertIsDisplayed()
        rule.onNode(decemberDay(8) and isSelected()).assertExists()
        rule.onNodeWithTag("schedule.chooseDay.done")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .assertTextEquals("Done")
            .performClick()
        assertEquals(listOf("dismiss"), events)
    }

    @Test fun aPickReachesTheViewModelBeforeTheDialogCloses() {
        rule.setContent { WithOrgCalendar(calendar) { ChooseDayDialog("2026-12-08", onPicked = { events += "picked:$it" }, onDismiss = { events += "dismiss" }, tag = "other.chooseDay") } }
        rule.waitForDayGrid("December 2026")
        rule.onNodeWithTag("other.chooseDay").assertIsDisplayed()
        rule.onNode(decemberDay(15)).performClick()
        rule.waitForIdle()
        assertEquals(listOf("picked:${PickedDay.utcMillis("2026-12-15")}", "dismiss"), events)
    }

    @Test fun theDayAlreadyShownIsNotAPick() {
        rule.setContent { WithOrgCalendar(calendar) { ChooseDayDialog("2026-12-08", onPicked = { events += "picked:$it" }, onDismiss = { events += "dismiss" }) } }
        rule.waitForDayGrid("December 2026")
        rule.waitForIdle()
        assertTrue(events.isEmpty())
        // Tapping the day already shown is not a pick either (iOS `onDayPicked`: the selected day changed).
        rule.onNode(decemberDay(8) and isSelected()).performClick()
        rule.waitForIdle()
        assertTrue(events.isEmpty())
    }

    @Test fun dateOverviewsCalendarOpensOnTodayAndOffersOnlyTheRulebooksDays() {
        val bounds = DayPickerBounds("2026-12-12", "2026-12-10", "2026-12-14")
        rule.setContent { WithOrgCalendar(calendar) { DateOverviewCalendar(bounds, onPicked = { events += "picked:$it" }) } }
        rule.waitForDayGrid("December 2026")
        rule.onNode(decemberDay(12) and isSelected()).assertExists()
        rule.onNode(decemberDay(9)).assertIsNotEnabled()
        rule.onNode(decemberDay(15)).assertIsNotEnabled()
        rule.onNode(decemberDay(10)).assertIsEnabled().performClick()
        rule.waitForIdle()
        assertEquals(listOf("picked:${PickedDay.utcMillis("2026-12-10")}"), events)
    }

    @Test fun atTwiceTheFontSizeTheCalendarsDaysCanStillBeReachedAndPicked() {
        val bounds = DayPickerBounds("2026-12-12", "2026-12-10", "2026-12-14")
        rule.setContent { SmallPhoneLargeFont { WithOrgCalendar(calendar) { DateOverviewCalendar(bounds, onPicked = { events += "picked:$it" }) } } }
        rule.waitForDayGrid("December 2026")
        rule.onNode(decemberDay(10)).assertIsDisplayed()
        rule.onNode(decemberDay(14)).assertIsDisplayed().performClick()
        rule.waitForIdle()
        assertEquals(listOf("picked:${PickedDay.utcMillis("2026-12-14")}"), events)
    }
}
