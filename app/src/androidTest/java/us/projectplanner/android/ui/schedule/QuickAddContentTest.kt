package us.projectplanner.android.ui.schedule

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextsDrawnAt
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.booking.Breakdown
import us.projectplanner.android.ui.booking.BreakdownRow
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.textOf

/**
 * Quick Add's sheet (slice S6; iOS ScheduleQuickAddSheet.swift), hosted with the rulebook's 1.124.0 answers for
 * Wednesday 16 Dec and Saturday 19 Dec 2026 under the default working hours (QuickAddControllerTest checks those
 * answers against the pack). Each state is checked under every phone condition: large text, dark mode, a small phone.
 */
@RunWith(AndroidJUnit4::class)
class QuickAddContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val custom = QuickAddChip("CUSTOM", QuickAddController.CUSTOM, null, enabled = false)

    private val weekday = QuickAddUi.Ready(
        dateText = "Wednesday 16 Dec",
        firstRow = listOf(QuickAddChip("FULL DAY", QuickAddController.FULL_DAY, "07:30" to "16:00", enabled = true)),
        secondRow = listOf(custom),
        selected = "FULL DAY",
        weekendNotes = emptyList(),
        breakdown = Breakdown(
            headerDetail = "Wednesday, full day",
            rows = listOf(
                BreakdownRow("normal", "Normal hours", listOf("07:30–16:00, less 30 min break"), "8h", "Normal hours, 07:30 to 16:00, less 30 min break, 8 hours"),
                BreakdownRow("total", "Total paid hours", emptyList(), "8h", "Total paid hours, 8 hours"),
            ),
        ),
        customNotBuilt = false,
    )

    private val saturday = QuickAddUi.Ready(
        dateText = "Saturday 19 Dec",
        firstRow = emptyList(),
        secondRow = listOf(custom),
        selected = "CUSTOM",
        weekendNotes = listOf("Saturday is paid on the hours you enter: 07:30–13:00 counts as 8h, hours outside it at 2×. Change it in Working hours."),
        breakdown = null,
        customNotBuilt = true,
    )

    @Test fun aWeekdayShowsTheIphonesWordsAndSaveIsOff() {
        val picks = mutableListOf<String>()
        var cancelled = 0
        rule.setContent { QuickAddContent(weekday, onSelect = { picks += it }, onCancel = { cancelled++ }) }
        rule.onNodeWithText("Quick Add").assertIsDisplayed()
        rule.onNodeWithText("Wednesday 16 Dec").assertIsDisplayed()
        rule.onNodeWithText("SLOT").assertIsDisplayed()
        rule.onNodeWithText("Full day").assertIsDisplayed()
        rule.onNodeWithText("07:30–16:00").assertIsDisplayed()
        rule.onNodeWithText("Set times").assertIsDisplayed()
        rule.onNodeWithText("HOURS BREAKDOWN").assertIsDisplayed()
        rule.onNodeWithTag("scheduleQuickAdd.fullDay").assertIsSelected().performClick()
        rule.onNodeWithTag("scheduleQuickAdd.custom").assertIsNotEnabled()
        // The rulebook's spoken rows (iOS reads `accessibilityLabel` in place of the texts).
        rule.onNodeWithTag("booking.hoursBreakdownRow.total")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("Total paid hours, 8 hours")))
        rule.onNodeWithTag("scheduleQuickAdd.save").assertIsNotEnabled()
        rule.onNodeWithTag("scheduleQuickAdd.saveNotBuilt").assertExists()
        rule.onNodeWithTag("scheduleQuickAdd.cancel").performClick()
        assertEquals(listOf("FULL DAY"), picks)
        assertEquals(1, cancelled)
    }

    @Test fun aSaturdayShowsCustomOnlyWithItsNote() {
        rule.setContent { QuickAddContent(saturday, onSelect = {}, onCancel = {}) }
        rule.onNodeWithText("Saturday 19 Dec").assertIsDisplayed()
        rule.onNodeWithTag("scheduleQuickAdd.custom").assertIsSelected().assertIsNotEnabled()
        rule.onNodeWithTag("booking.weekendNote").assertIsDisplayed()
        rule.onNodeWithTag("scheduleQuickAdd.customNotBuilt").assertIsDisplayed()
        rule.onNodeWithTag("scheduleQuickAdd.breakdown").assertDoesNotExist()
    }

    @Test fun noRulesSaysSo() {
        rule.setContent { QuickAddContent(QuickAddUi.RulesUnavailable, onSelect = {}, onCancel = {}) }
        rule.onNodeWithText("Couldn't load the rules — try again").assertIsDisplayed()
    }

    @Test fun aWeekdayUnderEachCondition() {
        rule.showUnderEachCondition(content = { QuickAddContent(weekday, onSelect = {}, onCancel = {}) }) { condition ->
            rule.onNodeWithTag("scheduleQuickAdd.cancel").assertUsable()
            rule.onNodeWithTag("scheduleQuickAdd.fullDay").assertUsable()
            rule.onNodeWithTag("scheduleQuickAdd.save").assertUsable()
            rule.assertTextsNotCut("scheduleQuickAdd")
            // iOS `.font(.system(size:))`: the date (12), the chip titles (13) and Save (15) keep their size at any text size.
            rule.assertTextsDrawnAt("scheduleQuickAdd.date", 12.dp)
            rule.assertTextsDrawnAt("scheduleQuickAdd.save", 15.dp)
            if (condition.dark) {
                // The checks above scroll the page (large text makes it longer than the screen): bring each text on
                // screen before picturing it.
                for (tag in listOf("scheduleQuickAdd.date", "scheduleQuickAdd.fullDay", "scheduleQuickAdd.saveNotBuilt")) {
                    rule.onNodeWithTag(tag).performScrollTo()
                    rule.textOf(tag).assertStandsOutInDark()
                }
            }
        }
    }

    @Test fun aSaturdayUnderEachCondition() {
        rule.showUnderEachCondition(content = { QuickAddContent(saturday, onSelect = {}, onCancel = {}) }) { condition ->
            rule.onNodeWithTag("scheduleQuickAdd.custom").assertUsable()
            rule.onNodeWithTag("booking.weekendNote").assertUsable()
            rule.assertTextsNotCut("scheduleQuickAdd")
            if (condition.dark) {
                for (tag in listOf("booking.weekendNote", "scheduleQuickAdd.customNotBuilt")) {
                    rule.onNodeWithTag(tag).performScrollTo()
                    rule.textOf(tag).assertStandsOutInDark()
                }
            }
        }
    }
}
