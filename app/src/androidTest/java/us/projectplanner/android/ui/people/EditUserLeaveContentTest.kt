package us.projectplanner.android.ui.people

import androidx.activity.ComponentActivity
import androidx.compose.material3.Surface
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.keepKeyboardDown
import us.projectplanner.android.ui.setContentWithoutKeyboard
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.textOf

/** The leave entitlement editor on Edit user (parity A64): what shows, what a tap hands over, and the phone conditions. */
@RunWith(AndroidJUnit4::class)
class EditUserLeaveContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Before fun noKeyboard() = rule.keepKeyboardDown()

    private val ui = LeaveEntitlementUi("25", 1, 12, carriesOver = false, yearError = null, startDate = StartDateUi("2026-05-11", "11 May 2026"))
    private val calls = mutableListOf<String>()
    private val actions = object : EditUserActions by NoEditUserActions {
        override fun setLeaveDays(text: String) { calls += "days $text" }
        override fun setLeaveStartMonth(month: Int) { calls += "start $month" }
        override fun setLeaveEndMonth(month: Int) { calls += "end $month" }
        override fun setLeaveCarriesOver(on: Boolean) { calls += "carry $on" }
        override fun setStartDateToday() { calls += "today" }
        override fun setStartDate(dayKey: String?) { calls += "date $dayKey" }
    }

    @androidx.compose.runtime.Composable
    private fun Card(ui: LeaveEntitlementUi, remaining: LeaveRemaining = LeaveRemaining.Days("21.5 days"), enabled: Boolean = true) = Surface(color = PPInk.Card) {
        Column(Modifier.verticalScroll(rememberScrollState())) { LeaveEntitlementFields(ui, remaining, enabled, actions, "editUser") }
    }

    @Test fun everyControlHandsOverWhatWasPicked() {
        rule.setContentWithoutKeyboard { Card(ui) }
        rule.onNodeWithTag("editUser.leaveDays").assertTextContains("25").performTextClearance()
        rule.onNodeWithTag("editUser.leaveDays").performTextInput("28")
        rule.onNodeWithTag("editUser.leaveStart").assertTextContains("Jan").performClick()
        rule.onNodeWithTag("editUser.leaveStart.4").performClick()
        rule.onNodeWithTag("editUser.leaveEnd").assertTextContains("Dec").performClick()
        rule.onNodeWithTag("editUser.leaveEnd.3").performClick()
        rule.onNodeWithTag("editUser.leaveCarryOver").performScrollTo().assertIsOff().performClick()
        rule.onNodeWithTag("editUser.remainingLeave").performScrollTo().assertTextContains("21.5 days")
        rule.onNodeWithTag("editUser.startDate.clear").performScrollTo().performClick()
        assertEquals(listOf("days ", "days 28", "start 4", "end 3", "carry true", "date null"), calls)
    }

    /** TalkBack says the days after the label, as they stand while they are typed; an empty box is its label alone. */
    @Test fun theDaysAreSaidWithTheirLabel() {
        rule.setContentWithoutKeyboard { Card(ui) }
        val days = rule.onNodeWithTag("editUser.leaveDays").assertContentDescriptionEquals("Days per year, 25")
        days.performTextReplacement("28")
        days.assertContentDescriptionEquals("Days per year, 28")
        days.performTextClearance()
        days.assertContentDescriptionEquals("Days per year")
    }

    /** A save empties the draft: the box follows the stored figure again, so somebody else's later change shows. */
    @Test fun afterASaveTheBoxFollowsTheStoredFigure() {
        var shown by mutableStateOf(ui)
        var saving by mutableStateOf(false)
        rule.setContentWithoutKeyboard { Card(shown, enabled = !saving) }
        rule.onNodeWithTag("editUser.leaveDays").performTextReplacement("28")
        shown = ui.copy(daysText = "28")
        rule.waitForIdle()
        rule.onNodeWithTag("editUser.leaveDays").assertTextContains("28")
        saving = true
        rule.waitForIdle()
        saving = false
        rule.waitForIdle()
        shown = ui.copy(daysText = "30")
        rule.onNodeWithTag("editUser.leaveDays").assertTextContains("30")
    }

    /** Known issue #1561: 25 stored, "25.5" typed, and the page says a key late that "25" is no change. Failed before: the box lost the ".". */
    @Test fun theDaysTypedBackKeepTheNextKey() {
        var shown by mutableStateOf(ui)
        rule.setContentWithoutKeyboard { Card(shown) }
        val days = rule.onNodeWithTag("editUser.leaveDays")
        days.performTextReplacement("2")
        shown = ui.copy(daysText = "2")
        rule.waitForIdle()
        days.performTextReplacement("25")
        days.performTextReplacement("25.")
        shown = ui
        rule.waitForIdle()
        days.assertTextContains("25.")
    }

    @Test fun theStartDateIsPickedOnTheCalendar() {
        rule.setContent { Card(ui) }
        rule.onNodeWithTag("editUser.startDate").performScrollTo().assertTextContains("11 May 2026").performClick()
        rule.onNodeWithTag("editUser.startDate.ok").performClick()
        assertEquals(listOf("date 2026-05-11"), calls)
        rule.onAllNodesWithTag("editUser.startDate.ok").assertCountEquals(0)
    }

    @Test fun withNoneSetTheOrganisationsTodayIsOffered() {
        rule.setContent { Card(ui.copy(startDate = StartDateUi(null, ""))) }
        rule.onNodeWithTag("editUser.startDate.set").performScrollTo().performClick()
        assertEquals(listOf("today"), calls)
        rule.onNodeWithText("The day this person started.", substring = true).performScrollTo()
    }

    @Test fun aManagerSeesNoStartDateAndAPersonOffTheirTeamNoRemainingLine() {
        rule.setContent { Card(ui.copy(startDate = null), LeaveRemaining.None) }
        rule.onAllNodesWithText("Start date").assertCountEquals(0)
        rule.onAllNodesWithText("Remaining this leave year").assertCountEquals(0)
        rule.onNodeWithTag("editUser.leaveDays").assertUsable()
    }

    @Test fun theEditorStaysUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        val notAYear = "The leave year must be 12 months: it ends the month before it starts."
        rule.showUnderEachCondition(content = { Card(ui.copy(yearError = notAYear)) }) { condition ->
            for (tag in listOf("editUser.leaveDays", "editUser.leaveStart", "editUser.leaveEnd", "editUser.leaveCarryOver", "editUser.startDate", "editUser.startDate.clear")) {
                rule.onNodeWithTag(tag).performScrollTo().assertUsable()
            }
            for (tag in listOf("editUser.leaveYearError", "editUser.remainingLeave")) {
                rule.onNodeWithTag(tag).performScrollTo()
                rule.textOf(tag).assertTextNotCut()
                if (condition.dark) rule.textOf(tag).assertStandsOutInDark()
            }
        }
    }
}
