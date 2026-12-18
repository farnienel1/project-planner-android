package us.projectplanner.android.ui.dates

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.ui.PhoneCondition
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.overview.OverviewCard
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.textOf

/**
 * The day pickers (known issue #135) under each [PhoneCondition]: twice the text, dark mode and a 320 × 568 dp phone,
 * alone and together. Every day of the month (two-digit days included), the weekday header, the month title, the
 * month chooser and the dialogs' buttons can be reached, lie wholly across the phone's width, and are drawn whole.
 *
 * The dialogs' cards ([OrganizationDayPickerCard], [ChooseDayCard]) are laid out in the page here, so the 320 dp width
 * reaches them: a dialog opens in a window of its own, as wide as the test phone's real screen, which the forced size
 * does not narrow (see `LargeFontDialogsTest`). The dialogs themselves are checked too, at the test phone's width.
 */
@RunWith(AndroidJUnit4::class)
class DayPickerPhoneConditionsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    /** Saturday 12 December 2026 in London: built on the test's thread, as the engine needs. */
    private val calendar = OrgCalendarForTests.calendar()

    /** Two-digit days in every column of December 2026 (Monday 14 … Sunday 27, and the last day, Thursday 31). */
    private val twoDigitDays = (14..27).map { "2026-12-$it" } + "2026-12-31"

    /** The node lies wholly across its window's width (its root's): nothing of it is past the phone's edge. */
    private fun SemanticsNodeInteraction.assertWithinWidth(what: String): SemanticsNodeInteraction {
        val node = fetchSemanticsNode()
        var root = node
        while (root.parent != null) root = root.parent!!
        val inner = node.boundsInWindow
        val outer = root.boundsInWindow
        assertTrue(
            "$what runs past the phone's width: ${inner.left}–${inner.right} px in ${outer.left}–${outer.right} px",
            inner.left >= outer.left - 1f && inner.right <= outer.right + 1f,
        )
        return this
    }

    /**
     * The picked day (the 8th) and the organisation's today (Saturday 12 December in London) stand out from the card in
     * dark mode: the picked day's number on its tinted circle, today's number in the accent.
     */
    private fun checkMarksInDark(tag: String, condition: PhoneCondition) {
        if (!condition.dark) return
        rule.textOf("$tag.day.2026-12-08").assertStandsOutInDark()
        rule.textOf("$tag.day.2026-12-12").assertStandsOutInDark()
    }

    private fun checkCalendar(tag: String) {
        rule.waitForDayGrid("December 2026")
        rule.onNodeWithTag("$tag.title").assertUsable().assertWithinWidth("the month title")
        rule.assertTextsNotCut("$tag.title")
        rule.onNodeWithTag("$tag.next").assertUsable().assertWithinWidth("the next month arrow")
        (twoDigitDays + "2026-12-01").forEach { key ->
            rule.onNodeWithTag("$tag.day.$key").assertUsable().assertWithinWidth("day $key")
            rule.assertTextsNotCut("$tag.day.$key")
        }
        // Every text in the grid: the weekday header and all 31 numbers.
        rule.assertTextsNotCut("$tag.dayGrid")
    }

    private fun checkMonthChooser(tag: String) {
        rule.onNodeWithTag("$tag.title").performClick()
        rule.waitUntil(20_000) { rule.onAllNodes(hasTestTag("$tag.months.2026-09-01")).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("$tag.months.2026-09-01").assertUsable().assertWithinWidth("September")
        rule.onNodeWithTag("$tag.months.nextYear").assertUsable().assertWithinWidth("the next year arrow")
        rule.assertTextsNotCut("$tag.months")
    }

    private fun checkButton(tag: String, what: String) {
        rule.onNodeWithTag(tag).assertUsable().assertWithinWidth(what)
        rule.assertTextsNotCut(tag)
    }

    @Test fun theDialogsCalendarOkAndCancelFitEachPhone() = rule.showUnderEachCondition(
        content = {
            WithOrgCalendar(calendar) {
                var marked by remember { mutableStateOf<String?>("2026-12-08") }
                OrganizationDayPickerCard(
                    markedKey = marked,
                    onMark = { marked = it },
                    okText = "OK",
                    cancelText = "Cancel",
                    onOk = {},
                    onCancel = {},
                    okTag = "dp.ok",
                    cancelTag = "dp.cancel",
                    tag = "dp",
                )
            }
        },
    ) { condition ->
        checkCalendar("dp")
        checkMarksInDark("dp", condition)
        checkButton("dp.ok", "OK")
        checkButton("dp.cancel", "Cancel")
        checkMonthChooser("dp")
        checkButton("dp.ok", "OK")
    }

    @Test fun chooseADaysCalendarAndDoneFitEachPhone() = rule.showUnderEachCondition(
        content = { WithOrgCalendar(calendar) { ChooseDayCard("2026-12-08", onPicked = {}, onDismiss = {}) } },
    ) { condition ->
        checkCalendar("schedule.chooseDay.calendar")
        checkMarksInDark("schedule.chooseDay.calendar", condition)
        rule.assertTextsNotCut("schedule.chooseDay")
        checkButton("schedule.chooseDay.done", "Done")
    }

    @Test fun theCalendarOnAPageFitsEachPhone() = rule.showUnderEachCondition(
        content = {
            WithOrgCalendar(calendar) {
                // As Date Overview hosts it: the screen's own card (`OverviewCard`, DailyOverviewScreen.kt, on the page's
                // surface colour with 22 dp corners) in a scrolling column, so dark mode is checked on the card the app
                // draws behind it.
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    OverviewCard(Modifier.padding(horizontal = 16.dp).padding(top = 12.dp)) {
                        OrganizationDayPicker(selectedKey = "2026-12-08", onPick = {}, tag = "page")
                    }
                }
            }
        },
    ) { condition ->
        checkCalendar("page")
        checkMarksInDark("page", condition)
        checkMonthChooser("page")
    }

    @Test fun theDialogItselfCanBeUsedInEachCondition() = rule.showUnderEachCondition(
        content = {
            WithOrgCalendar(calendar) {
                OrganizationDayPickerDialog(
                    initialKey = "2026-12-08",
                    okText = "OK",
                    cancelText = "Cancel",
                    onDismiss = {},
                    onPicked = {},
                    okTag = "dialog.ok",
                    cancelTag = "dialog.cancel",
                    tag = "dialog",
                )
            }
        },
    ) { condition ->
        checkCalendar("dialog")
        checkMarksInDark("dialog", condition)
        checkButton("dialog.ok", "OK")
        checkButton("dialog.cancel", "Cancel")
    }
}
