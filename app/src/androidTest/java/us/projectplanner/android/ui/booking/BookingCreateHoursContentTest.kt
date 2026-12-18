package us.projectplanner.android.ui.booking

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.textOf

/**
 * The Schedule booking wizard's Hours sheet (iOS `OperativeCustomHoursSheet`): the hours editor with a create heading,
 * for everyone ("Hours", "Applies to all selected operatives and dates") or for one person ("Edit booking", "<name> ·
 * tap hours below, then save"), the "At a glance" figure per day, and a breakdown per group of days. Every figure
 * stands in for a rulebook answer; the composable only shows them.
 */
@RunWith(AndroidJUnit4::class)
class BookingCreateHoursContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val presses = mutableListOf<String>()

    private val actions = BookingEditorActions(
        onCancel = { presses += "cancel" },
        onSave = { presses += "save" },
        onToggleField = { presses += "field:$it" },
        onBreak = { presses += "break:$it" },
        onRate = { presses += "rate:$it" },
    )

    private val everyone = BookingEditorUi(
        personName = "",
        initials = "",
        subtitle = "",
        canDelete = false,
        create = CreateHeading(null),
        perDay = true,
        startText = "07:00",
        endText = "17:00",
        startMinutes = 420,
        endMinutes = 1020,
        glance = Glance(
            primary = "9.75 hours",
            onSiteHours = null,
            tiles = listOf(Tile("8", "Standard", null, false), Tile("1.5", "Overtime", "×1.5 → 2.25h", true)),
        ),
        dayBreakLabel = "30 min unpaid break 12:00–12:30",
        timeline = Timeline(listOf(Segment(420, 450, true), Segment(450, 960, false), Segment(960, 1020, true)), 720, 750),
        legendShowsBreak = true,
        breakCard = BreakCard(on = true, caption = "30 min deducted", removedNote = false),
        rateCard = RateCard(listOf(RateChip(1.0, "1", "1.5", false), RateChip(null, "1.5", "2.25", true), RateChip(2.0, "2", "3", false))),
        breakdown = Breakdown("Mon 14 Dec – Fri 18 Dec", listOf(BreakdownRow("standard", "Standard", listOf("07:30–16:00"), "8h"), BreakdownRow("total", "Total", emptyList(), "9.75h"))),
        moreBreakdowns = listOf(Breakdown("Sat 19 Dec", listOf(BreakdownRow("overtime", "Overtime", listOf("07:00–17:00"), "9.5h"), BreakdownRow("total", "Total", emptyList(), "19h")))),
        saveLabel = "Save · 9.75 hours",
    )

    private val onePerson = everyone.copy(create = CreateHeading("Ann Ay"), perDay = false, moreBreakdowns = emptyList())

    @Test fun everyonesHoursSayTheyApplyToEveryoneAndPerDay() {
        rule.setContent { BookingHoursEditorContent(everyone, actions) }
        rule.onNodeWithTag("bookingEditor.title").assertTextEquals("Hours")
        rule.onNodeWithTag("bookingEditor.subtitle").assertTextEquals("Applies to all selected operatives and dates")
        rule.onNodeWithTag("bookingEditor.person").assertDoesNotExist()
        rule.onNodeWithText("AT A GLANCE").assertExists()
        rule.onNodeWithTag("bookingEditor.total").assertTextEquals("9.75 hours per day")
        rule.onAllNodesWithTag("bookingEditor.breakdown").assertCountEquals(2)
        rule.onNodeWithText("Sat 19 Dec").assertUsable()
        rule.onNodeWithTag("bookingEditor.delete").assertDoesNotExist()
        rule.onNodeWithText("Save · 9.75 hours").assertUsable().performClick()
        assertEquals(listOf("save"), presses)
    }

    @Test fun onePersonsHoursNameThem() {
        rule.setContent { BookingHoursEditorContent(onePerson, actions) }
        rule.onNodeWithTag("bookingEditor.title").assertTextEquals("Edit booking")
        rule.onNodeWithTag("bookingEditor.subtitle").assertTextEquals("Ann Ay · tap hours below, then save")
        rule.onNodeWithTag("bookingEditor.total").assertTextEquals("9.75 hours")
        rule.onAllNodesWithTag("bookingEditor.breakdown").assertCountEquals(1)
    }

    @Test fun withNoBreakMinutesFromTheRulesKeepTheBreakHasNoDetailLine() {
        val warning = BreakWarning(
            message = "You are booking custom hours that cover the unpaid lunch break. Turn off Unpaid break to make sure they are paid for this time.",
            deductedMinutes = null,
            keepHours = "8.75",
            payHours = "9.25",
        )
        rule.setContent { BreakWarningContent(everyone, warning, actions) }
        rule.onNodeWithTag("bookingEditor.keepBreak").assertUsable()
        rule.onNodeWithText("mins deducted, as set", substring = true).assertDoesNotExist()
        rule.onNodeWithText("8.75h").assertUsable()
        rule.onNodeWithText("9.25h").assertUsable()
    }

    @Test fun theHoursSheetUnderEachCondition() {
        rule.showUnderEachCondition(content = { BookingHoursEditorContent(everyone, actions) }) { condition ->
            // The header first (the page opens at the top), dark checks included, then down to the cards.
            rule.onNodeWithTag("bookingEditor.cancel").assertUsable()
            rule.onNodeWithTag("bookingEditor.subtitle").assertUsable()
            rule.assertTextsNotCut("bookingEditor.subtitle")
            if (condition.dark) rule.textOf("bookingEditor.subtitle").assertStandsOutInDark()
            rule.onNodeWithTag("bookingEditor.total").assertUsable()
            rule.assertTextsNotCut("bookingEditor.glance")
            if (condition.dark) rule.textOf("bookingEditor.total").assertStandsOutInDark()
            rule.onNodeWithTag("bookingEditor.breakSwitch").assertUsable()
            rule.onNodeWithTag("bookingEditor.rateCard").assertUsable()
        }
    }
}
