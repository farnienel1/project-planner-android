package us.projectplanner.android.ui.dates

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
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

    /** A calendar that goes with the day underneath reads its month again first, as when it was opened. */
    private fun waitForChosenDay(day: Int) = rule.waitUntil(20_000) {
        rule.onAllNodes(decemberDay(day) and isSelected()).fetchSemanticsNodes().size == 1
    }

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

    // MARK: - Closing as Material's dialogs do: a tap beside the card, and Back

    private fun showChooseADay() {
        rule.setContent { WithOrgCalendar(calendar) { ChooseDayDialog("2026-12-08", onPicked = { events += "picked:$it" }, onDismiss = { events += "dismiss" }) } }
        rule.waitForDayGrid("December 2026")
    }

    private fun showCalendarWithOk() {
        rule.setContent {
            WithOrgCalendar(calendar) {
                OrganizationDayPickerDialog(
                    initialKey = "2026-12-08",
                    okText = "OK",
                    cancelText = "Cancel",
                    onDismiss = { events += "dismiss" },
                    onPicked = { events += "picked:$it" },
                    okTag = "dialog.ok",
                    cancelTag = "dialog.cancel",
                    tag = "dialog",
                )
            }
        }
        rule.waitForDayGrid("December 2026")
    }

    @Test fun chooseADayClosesOnATapBesideItsCardButNotOnTheCard() {
        showChooseADay()
        rule.tapOnDialogCard("schedule.chooseDay.calendar.dayGrid")
        assertTrue("a tap on the card closed it: $events", events.isEmpty())
        rule.tapBesideDialogCard("schedule.chooseDay.calendar")
        assertEquals(listOf("dismiss"), events)
    }

    @Test fun chooseADayClosesOnBack() {
        showChooseADay()
        rule.pressBackInDialog()
        assertEquals(listOf("dismiss"), events)
    }

    @Test fun theCalendarWithOkClosesOnATapBesideItsCardButNotOnTheCard() {
        showCalendarWithOk()
        rule.tapOnDialogCard("dialog.dayGrid")
        assertTrue("a tap on the card closed it: $events", events.isEmpty())
        rule.tapBesideDialogCard("dialog")
        assertEquals(listOf("dismiss"), events)
    }

    @Test fun theCalendarWithOkClosesOnBack() {
        showCalendarWithOk()
        rule.pressBackInDialog()
        assertEquals(listOf("dismiss"), events)
    }

    /** TalkBack names each dialog as a pane, as Material's dialogs do: Choose a day by its title, the other "Calendar". */
    @Test fun chooseADayIsAPaneCalledChooseADay() {
        showChooseADay()
        rule.onNode(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "Choose a day")).assertExists()
    }

    @Test fun theCalendarWithOkIsAPaneCalledCalendar() {
        showCalendarWithOk()
        rule.onNode(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "Calendar")).assertExists()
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

    /** Left open over midnight: the day shown underneath moves on, and the calendar with it, to its month. */
    @Test fun dateOverviewsCalendarFollowsTheDayShownUnderneath() {
        var day by mutableStateOf("2026-12-31")
        val bounds = DayPickerBounds("2026-12-31", "2025-12-31", "2027-12-31")
        rule.setContent { WithOrgCalendar(calendar) { DateOverviewCalendar(bounds, onPicked = { events += "picked:$it" }, dayKey = day) } }
        rule.waitForDayGrid("December 2026")
        rule.onNode(decemberDay(31) and isSelected()).assertExists()
        rule.runOnIdle { day = "2027-01-01" }
        rule.waitForDayGrid("January 2027")
        rule.onNodeWithTag("dateOverview.calendar.day.2027-01-01").assertIsSelected()
        assertEquals("moved on by itself, not picked", emptyList<String>(), events)
    }

    /** Two days tapped quickly: the first one's late answer does not take the calendar back to it. */
    @Test fun dateOverviewsCalendarStaysOnTheDayTappedLast() {
        var day by mutableStateOf("2026-12-12")
        val bounds = DayPickerBounds("2026-12-12", "2025-12-12", "2027-12-12")
        rule.setContent { WithOrgCalendar(calendar) { DateOverviewCalendar(bounds, onPicked = {}, dayKey = day) } }
        rule.waitForDayGrid("December 2026")
        rule.onNode(decemberDay(15)).performClick()
        rule.onNode(decemberDay(17)).performClick()
        listOf("2026-12-15", "2026-12-17").forEach { answer ->
            rule.runOnIdle { day = answer }
            rule.waitForIdle()
            rule.onNode(decemberDay(17) and isSelected()).assertExists()
        }
        // Answered: from here on a day that moves on by itself is followed again.
        rule.runOnIdle { day = "2026-12-18" }
        waitForChosenDay(18)
    }

    /** A tap the rulebook never answered holds nothing up: the day that moves on by itself is still followed. */
    @Test fun dateOverviewsCalendarFollowsTheDayAlsoAfterATapWithoutAnAnswer() {
        var day by mutableStateOf("2026-12-12")
        val bounds = DayPickerBounds("2026-12-12", "2025-12-12", "2027-12-12")
        rule.setContent { WithOrgCalendar(calendar) { DateOverviewCalendar(bounds, onPicked = {}, dayKey = day) } }
        rule.waitForDayGrid("December 2026")
        rule.onNode(decemberDay(15)).performClick()
        waitForChosenDay(15)
        rule.runOnIdle { day = "2026-12-13" }
        waitForChosenDay(13)
    }

    /** A picker that comes back after Android closed the app shows the page's day, not the one tapped last. */
    @Test fun chooseADayBroughtBackShowsThePagesDay() {
        val restoration = StateRestorationTester(rule)
        restoration.setContent { WithOrgCalendar(calendar) { ChooseDayCard("2026-12-09", onPicked = {}, onDismiss = {}) } }
        rule.waitForDayGrid("December 2026")
        rule.onNode(decemberDay(8)).performClick()
        waitForChosenDay(8)
        restoration.emulateSavedInstanceStateRestore()
        waitForChosenDay(9)
    }

    /** My Schedule's page moved on to the new day under the open picker: yesterday can be tapped again. */
    @Test fun chooseADayFollowsThePagesDay() {
        var day by mutableStateOf("2026-12-08")
        rule.setContent { WithOrgCalendar(calendar) { ChooseDayDialog(day, onPicked = { events += "picked:$it" }, onDismiss = { events += "dismiss" }) } }
        rule.waitForDayGrid("December 2026")
        rule.runOnIdle { day = "2026-12-09" }
        rule.waitForIdle()
        rule.onNode(decemberDay(9) and isSelected()).assertExists()
        rule.onNode(decemberDay(8)).performClick()
        rule.waitForIdle()
        assertEquals(listOf("picked:${PickedDay.utcMillis("2026-12-08")}", "dismiss"), events)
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
