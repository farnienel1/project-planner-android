package us.projectplanner.android.ui.dates

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.TimeZone
import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.ui.SmallPhoneLargeFont

/**
 * The app's own day picker (known issue #135, option (c)): the month drawn from the rulebook's days on the app's real
 * engine. Today's mark and TalkBack's "Today" sit on the organisation's today, whatever the phone's zone; the picker
 * opens on the day picked or the organisation's month, pages month by month and through the month chooser, keeps to
 * its range, and can still be used at twice the font size. iOS: the graphical `DatePicker` with
 * `.environment(\.timeZone, OrganizationRulebookContext.timeZone)`.
 */
@RunWith(AndroidJUnit4::class)
class OrganizationDayPickerTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val picks = mutableListOf<String>()

    private fun day(key: String, tag: String = "dayPicker") = rule.onNodeWithTag("$tag.day.$key")

    private fun saysToday(yes: Boolean) = SemanticsMatcher("says Today: $yes") { node ->
        (node.config.getOrNull(SemanticsProperties.ContentDescription)?.any { it.startsWith("Today") } == true) == yes
    }

    private fun show(
        calendar: OrganizationCalendar?,
        selected: String? = null,
        firstKey: String? = null,
        lastKey: String? = null,
    ) {
        rule.setContent {
            var marked by remember { mutableStateOf(selected) }
            val picker: @Composable () -> Unit = {
                OrganizationDayPicker(marked, onPick = { picks += it; marked = it }, firstKey = firstKey, lastKey = lastKey)
            }
            if (calendar == null) picker() else WithOrgCalendar(calendar, picker)
        }
    }

    /** Runs [block] with the phone (the app process's default zone) set to [zone]. */
    private fun inPhoneZone(zone: String, block: () -> Unit) {
        val before = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone(zone))
        try {
            block()
        } finally {
            TimeZone.setDefault(before)
        }
    }

    @Test fun todayIsTheOrganisationsNotThePhones() {
        // 23:30 UTC on 12 December is already the 13th in Auckland; a phone in Pago Pago (UTC−11) is still on the 12th.
        val calendar = OrgCalendarForTests.calendar(nowIso = "2026-12-12T23:30:00Z", zone = "Pacific/Auckland")
        inPhoneZone("Pacific/Pago_Pago") {
            show(calendar)
            rule.waitForDayGrid("December 2026")
            day("2026-12-13").assert(saysToday(true)).assert(hasContentDescription("Today, Sunday, 13 December 2026"))
            day("2026-12-12").assert(saysToday(false))
            // TalkBack says "Today" for one day only.
            rule.onAllNodes(saysToday(true)).assertCountEquals(1)
        }
    }

    @Test fun aLondonOrganisationsTodayInAPhoneAheadOfIt() {
        // The same moment is the 12th in London; a phone in Kiritimati (UTC+14) is already on the 13th.
        val calendar = OrgCalendarForTests.calendar(nowIso = "2026-12-12T23:30:00Z", zone = "Europe/London")
        inPhoneZone("Pacific/Kiritimati") {
            show(calendar)
            rule.waitForDayGrid("December 2026")
            day("2026-12-12").assert(saysToday(true))
            day("2026-12-13").assert(saysToday(false))
            rule.onAllNodes(saysToday(true)).assertCountEquals(1)
        }
    }

    @Test fun itOpensOnThePickedDaysMonth() {
        show(OrgCalendarForTests.calendar(), selected = "2027-03-05")
        rule.waitForDayGrid("March 2027")
        day("2027-03-05").assertIsSelected()
        // Today is in another month: no day here says "Today".
        rule.onAllNodes(saysToday(true)).assertCountEquals(0)
    }

    @Test fun withNoDayItOpensOnTheOrganisationsMonth() {
        show(OrgCalendarForTests.calendar(), selected = "")
        rule.waitForDayGrid("December 2026")
        day("2026-12-12").assert(saysToday(true)).assertIsNotSelected()
    }

    @Test fun aTapPicksTheDayAndMarksIt() {
        show(OrgCalendarForTests.calendar(), selected = "2026-12-08")
        rule.waitForDayGrid("December 2026")
        day("2026-12-08").assertIsSelected()
        day("2026-12-15").assertIsNotSelected().assertHeightIsAtLeast(44.dp).performClick()
        rule.waitForIdle()
        assertEquals(listOf("2026-12-15"), picks)
        day("2026-12-15").assertIsSelected()
        day("2026-12-08").assertIsNotSelected()
    }

    @Test fun theWeekStartsOnMondayAndEachDayIsNamedForTalkBack() {
        show(OrgCalendarForTests.calendar())
        rule.waitForDayGrid("December 2026")
        rule.onNodeWithText("MON").assert(hasContentDescription("Monday"))
        rule.onNodeWithText("SUN").assert(hasContentDescription("Sunday"))
        day("2026-12-01").assert(hasContentDescription("Tuesday, 1 December 2026"))
        // Monday 30 November is a blank cell, as on iOS.
        day("2026-11-30").assertDoesNotExist()
    }

    @Test fun theArrowsPageMonthByMonth() {
        show(OrgCalendarForTests.calendar(), selected = "2026-12-08")
        rule.waitForDayGrid("December 2026")
        rule.onNodeWithTag("dayPicker.next").assert(hasContentDescription("Next month")).performClick()
        rule.waitForDayGrid("January 2027")
        day("2027-01-31").assertIsDisplayed()
        rule.onNodeWithTag("dayPicker.previous").assert(hasContentDescription("Previous month")).performClick()
        rule.waitForDayGrid("December 2026")
        rule.onNodeWithTag("dayPicker.previous").performClick()
        rule.waitForDayGrid("November 2026")
        day("2026-11-30").assertIsDisplayed()
        // Paging is not a pick.
        assertTrue(picks.isEmpty())
    }

    @Test fun onlyTheRangesDaysCanBePickedAndTheArrowsStopAtIt() {
        show(OrgCalendarForTests.calendar(), selected = "2026-12-12", firstKey = "2026-12-10", lastKey = "2027-01-05")
        rule.waitForDayGrid("December 2026")
        day("2026-12-09").assertIsNotEnabled()
        day("2026-12-10").assertIsEnabled()
        rule.onNodeWithTag("dayPicker.previous").assertIsNotEnabled()
        rule.onNodeWithTag("dayPicker.next").assertIsEnabled().performClick()
        rule.waitForDayGrid("January 2027")
        day("2027-01-05").assertIsEnabled()
        day("2027-01-06").assertIsNotEnabled().performClick()
        rule.onNodeWithTag("dayPicker.next").assertIsNotEnabled()
        rule.waitForIdle()
        assertTrue(picks.isEmpty())
    }

    @Test fun theTitleOpensTheMonthChooser() {
        show(OrgCalendarForTests.calendar(), selected = "2026-12-08")
        rule.waitForDayGrid("December 2026")
        rule.onNodeWithTag("dayPicker.title").performClick()
        rule.waitUntil(20_000) { rule.onAllNodesWithTag("dayPicker.months.2026-09-01").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("dayPicker.months.2026-12-01").assertIsSelected()
        rule.onNodeWithTag("dayPicker.months.nextYear").performClick()
        rule.waitUntil(20_000) { rule.onAllNodesWithTag("dayPicker.months.2027-03-01").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("dayPicker.months.2027-03-01").assert(hasContentDescription("March 2027")).performClick()
        rule.waitForDayGrid("March 2027")
        day("2027-03-31").assertIsDisplayed()
        assertTrue(picks.isEmpty())
    }

    /** The app's engine, whose answer for a month's short name is held back until [gate] opens, or missing while [silent]. */
    private class LateMonthNames(private val rules: RulebookEngine) : RulebookEngine by rules {
        @Volatile var gate: CompletableDeferred<Unit>? = null
        @Volatile var silent = false
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
            if (function == "englishDayKeyText" && args.lastOrNull() == JsonPrimitive("dayShortMonthYear")) {
                gate?.await()
                if (silent) return RuleAnswer.NoAnswer("no month names")
            }
            return rules.call(function, args, memo)
        }
    }

    private fun showChooser(rules: RulebookEngine) {
        show(OrganizationCalendar(rules, "Europe/London") { OrgCalendarForTests.NOON_12_DEC }, selected = "2026-12-08")
        rule.waitForDayGrid("December 2026")
        rule.onNodeWithTag("dayPicker.title").performClick()
    }

    private fun waitForTag(tag: String) = rule.waitUntil(20_000) { rule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }

    /** A month tapped right after the year arrow would be the last year's: none is there until the new year's are answered. */
    @Test fun noMonthOfTheLastYearStandsUnderTheNext() {
        val rules = LateMonthNames(OrgCalendarForTests.engine)
        showChooser(rules)
        waitForTag("dayPicker.months.2026-09-01")
        val gate = CompletableDeferred<Unit>().also { rules.gate = it }
        rule.onNodeWithTag("dayPicker.months.nextYear").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("dayPicker.months.year").assertTextEquals("2027")
        rule.onNodeWithTag("dayPicker.months.2026-09-01").assertDoesNotExist()
        gate.complete(Unit)
        waitForTag("dayPicker.months.2027-09-01")
    }

    @Test fun aChooserWithNoMonthsSaysSoAndCanBeAskedAgain() {
        val rules = LateMonthNames(OrgCalendarForTests.engine).apply { silent = true }
        showChooser(rules)
        waitForTag("dayPicker.months.retry")
        rule.onNodeWithText("Couldn't load the rules — try again").assertIsDisplayed()
        rules.silent = false
        rule.onNodeWithTag("dayPicker.months.retry").performClick()
        waitForTag("dayPicker.months.2026-09-01")
    }

    @Test fun theMonthChooserKeepsToTheRange() {
        show(OrgCalendarForTests.calendar(), selected = "2026-12-12", firstKey = "2026-12-10", lastKey = "2027-01-05")
        rule.waitForDayGrid("December 2026")
        rule.onNodeWithTag("dayPicker.title").performClick()
        rule.waitUntil(20_000) { rule.onAllNodesWithTag("dayPicker.months.2026-09-01").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("dayPicker.months.2026-11-01").assertIsNotEnabled()
        rule.onNodeWithTag("dayPicker.months.2026-12-01").assertIsEnabled()
        rule.onNodeWithTag("dayPicker.months.previousYear").assertIsNotEnabled()
        rule.onNodeWithTag("dayPicker.months.nextYear").assertIsEnabled()
    }

    @Test fun withNoRulesItSaysSoAndNeverGuesses() {
        show(calendar = null)
        rule.onNodeWithText("Couldn't load the rules — try again").assertIsDisplayed()
        rule.onNodeWithTag("dayPicker.retry").assertIsDisplayed()
        rule.onAllNodes(isDayGrid, useUnmergedTree = true).assertCountEquals(0)
    }

    @Test fun atTwiceTheFontSizeEveryDayCanStillBeReachedAndPicked() {
        val calendar = OrgCalendarForTests.calendar()
        rule.setContent {
            SmallPhoneLargeFont {
                WithOrgCalendar(calendar) { OrganizationDayPicker("2026-12-08", onPick = { picks += it }) }
            }
        }
        rule.waitForDayGrid("December 2026")
        day("2026-12-01").assertIsDisplayed()
        day("2026-12-31").assertIsDisplayed().performClick()
        rule.onNodeWithTag("dayPicker.next").assertIsDisplayed()
        rule.waitForIdle()
        assertEquals(listOf("2026-12-31"), picks)
    }
}
