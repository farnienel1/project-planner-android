package us.projectplanner.android.ui.schedule

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.rulebook.BookingConflictAnswer
import us.projectplanner.android.rulebook.PersonDayHoursLine
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextsDrawnAt
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.booking.Breakdown
import us.projectplanner.android.ui.booking.BreakdownRow
import us.projectplanner.android.ui.components.LocalAskAgain
import us.projectplanner.android.ui.keepKeyboardDown
import us.projectplanner.android.ui.schedulewizard.WizardConflictRow
import us.projectplanner.android.ui.setContentWithoutKeyboard
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.textOf

/**
 * Quick Add's sheet (slice S6; iOS ScheduleQuickAddSheet.swift), hosted with the rulebook's answers for Wednesday 16 Dec
 * and Saturday 19 Dec 2026 under the default working hours (taken with node from the packed 1.128.0 script:
 * `personDayHours`, `customHoursTimesError`, `bookingHoursBreakdownDays`). Each state is checked under every phone
 * condition: large text, dark mode, a small phone.
 */
@RunWith(AndroidJUnit4::class)
class QuickAddContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Before fun noKeyboard() = rule.keepKeyboardDown()

    private val custom = QuickAddChip("CUSTOM", QuickAddController.CUSTOM, null, enabled = true)

    private fun lines(existing: String, new: String, total: String) = listOf(
        PersonDayHoursLine("existing", "Existing booked", existing),
        PersonDayHoursLine("new", "New booking", new),
        PersonDayHoursLine("total", "Total booked", total),
    )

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
        lines = lines("0h", "8h", "8h"),
        showNotes = true,
        canSave = true,
    )

    private val times = listOf(QuickAddTime(450, "07:30"), QuickAddTime(660, "11:00"), QuickAddTime(780, "13:00"))

    /** Saturday: Custom only, 07:30–11:00, with the shortfall and a booking already that day to decide. */
    private val saturday = QuickAddUi.Ready(
        dateText = "Saturday 19 Dec",
        firstRow = emptyList(),
        secondRow = listOf(custom),
        selected = "CUSTOM",
        weekendNotes = listOf("Saturday is paid on the hours you enter: 07:30–13:00 counts as 8h, hours outside it at 2×. Change it in Working hours."),
        custom = true,
        times = times,
        start = times[0],
        end = times[1],
        lines = lines("0h", "5.09h", "5.09h"),
        shortfall = "Short of a full Saturday (07:30–13:00)" to "1.5h",
        showNotes = false,
        check = QuickAddCheck(
            rows = listOf(WizardConflictRow("p1|2026-12-19", "p1", "Ann Ay", "Sat 19 Dec", "Already booked · 08:00–12:00 · C2 Two", null, replaceOffered = true, resolved = false, clashBookingIds = listOf("B-9"))),
            heading = "Some selected days clash. Tick to confirm, or ✕ to drop that day.",
            replaceLabel = "Replace",
            replaceHelp = "Replace the existing booking with this one",
            replaceChosenText = "replaces the existing booking",
            replaceEnabled = true,
            bookedLegend = "Already booked",
        ),
        canSave = true,
    )

    /** Custom with the finish before the start: `customHoursTimesError`'s words, nothing to book. */
    private val backwards = saturday.copy(
        start = times[2],
        end = times[0],
        check = null,
        shortfall = null,
        lines = lines("0h", "0h", "0h"),
        message = QuickAddMessage.Text("Choose an end time after the start time."),
        canSave = false,
    )

    @Test fun aWeekdayShowsTheIphonesWordsAndSaves() {
        val picks = mutableListOf<String>()
        val notes = mutableListOf<String>()
        var saved = 0
        var cancelled = 0
        // The Notes field is controlled, as in the app: what is typed goes back into the state the sheet draws. Without
        // that the field still holds "" after typing, and Compose may report that "" again (a flaky extra entry).
        var ui by mutableStateOf(weekday)
        val actions = QuickAddActions(
            onSelect = { picks += it },
            onNotes = { notes += it; ui = ui.copy(notes = it) },
            onSave = { saved++ },
            onCancel = { cancelled++ },
        )
        rule.setContentWithoutKeyboard { QuickAddContent(ui, actions) }
        rule.onNodeWithText("Quick Add").assertIsDisplayed()
        rule.onNodeWithText("Wednesday 16 Dec").assertIsDisplayed()
        rule.onNodeWithText("SLOT").assertIsDisplayed()
        rule.onNodeWithText("Full day").assertIsDisplayed()
        rule.onNodeWithText("07:30–16:00").assertIsDisplayed()
        rule.onNodeWithText("Set times").assertIsDisplayed()
        rule.onNodeWithText("HOURS BREAKDOWN").assertIsDisplayed()
        rule.onNodeWithTag("scheduleQuickAdd.fullDay").assertIsSelected().performClick()
        rule.onNodeWithTag("scheduleQuickAdd.custom").assertIsEnabled().performClick()
        // The rulebook's spoken rows (iOS reads `accessibilityLabel` in place of the texts).
        rule.onNodeWithTag("booking.hoursBreakdownRow.total")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("Total paid hours, 8 hours")))
        // `personDayHours`' lines.
        rule.onNodeWithText("Existing booked").assertExists()
        rule.onNodeWithTag("scheduleQuickAdd.line.total").assertExists()
        rule.onNodeWithTag("scheduleQuickAdd.notes").performScrollTo().performTextInput("Bring ladder")
        rule.onNodeWithTag("scheduleQuickAdd.save").performScrollTo().assertIsEnabled().performClick()
        rule.onNodeWithTag("scheduleQuickAdd.cancel").performClick()
        assertEquals(listOf("FULL DAY", "CUSTOM"), picks)
        assertEquals(listOf("Bring ladder"), notes)
        assertEquals(1, saved)
        assertEquals(1, cancelled)
    }

    @Test fun aSaturdayShowsCustomTimesTheShortfallAndTheRowToDecide() {
        val decided = mutableListOf<Pair<String, BookingConflictAnswer>>()
        rule.setContent { QuickAddContent(saturday, QuickAddActions(onDecide = { id, d -> decided += id to d })) }
        rule.onNodeWithText("Saturday 19 Dec").assertIsDisplayed()
        rule.onNodeWithTag("scheduleQuickAdd.custom").assertIsSelected()
        rule.onNodeWithTag("booking.weekendNote").assertIsDisplayed()
        rule.onNodeWithText("START").assertIsDisplayed()
        rule.onNodeWithTag("scheduleQuickAdd.start").assertIsDisplayed()
        rule.onNodeWithTag("scheduleQuickAdd.end").assertIsDisplayed()
        rule.onNodeWithTag("booking.shortfall").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("scheduleQuickAdd.notes").assertDoesNotExist()
        rule.onNodeWithTag("scheduleQuickAdd.conflicts").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Already booked · 08:00–12:00 · C2 Two").assertExists()
        rule.onNodeWithTag("checkDays.row.p1|2026-12-19.confirm").performScrollTo().performClick()
        assertEquals(listOf("p1|2026-12-19" to BookingConflictAnswer("confirm", listOf("B-9"))), decided)
    }

    @Test fun aTimeIsPickedFromTheMenu() {
        val starts = mutableListOf<Int>()
        rule.setContent { QuickAddContent(saturday, QuickAddActions(onStart = { starts += it })) }
        rule.onNodeWithTag("scheduleQuickAdd.start").performClick()
        rule.onNodeWithTag("scheduleQuickAdd.start.780").performClick()
        assertEquals(listOf(780), starts)
    }

    @Test fun aFinishBeforeTheStartSaysSoAndSaveIsOff() {
        rule.setContent { QuickAddContent(backwards, QuickAddActions()) }
        rule.onNodeWithTag("scheduleQuickAdd.message").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Choose an end time after the start time.").assertExists()
        rule.onNodeWithTag("scheduleQuickAdd.save").assertIsNotEnabled()
    }

    @Test fun noRulesSaysSo() {
        rule.setContent { QuickAddContent(QuickAddUi.RulesUnavailable, QuickAddActions()) }
        rule.onNodeWithText("Couldn't load the rules — try again").assertIsDisplayed()
    }

    /** No answer for what the booking clashes with: Save is off, so the words have a Try again of their own. A save that got none keeps Save for that. */
    @Test fun aSaveThatWaitsForTheRulesHasATryAgain() {
        val noRules = weekday.copy(message = QuickAddMessage.RulesUnavailable)
        var ui by mutableStateOf(noRules.copy(canSave = false, planUnavailable = true))
        var asks = 0
        rule.setContent { CompositionLocalProvider(LocalAskAgain provides { asks++ }) { QuickAddContent(ui, QuickAddActions()) } }
        rule.onNodeWithTag("scheduleQuickAdd.save").performScrollTo().assertIsNotEnabled()
        rule.onNodeWithText("Couldn't load the rules — try again").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("scheduleQuickAdd.retry").performScrollTo().assertIsEnabled().performClick()
        assertEquals(1, asks)
        ui = noRules
        rule.waitForIdle()
        rule.onNodeWithTag("scheduleQuickAdd.message").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("scheduleQuickAdd.retry").assertDoesNotExist()
        rule.onNodeWithTag("scheduleQuickAdd.save").performScrollTo().assertIsEnabled()
    }

    @Test fun savingSaysSo() {
        rule.setContent { QuickAddContent(weekday.copy(saving = true, canSave = false), QuickAddActions()) }
        rule.onNodeWithText("Saving…").assertExists()
        rule.onNodeWithTag("scheduleQuickAdd.save").assertIsNotEnabled()
    }

    /** The sheet is worked out again after each letter and answers later: until then what was typed stays, and is what is kept. */
    @Test fun lettersTypedBeforeTheSheetAnswersAreKept() {
        val notes = mutableListOf<String>()
        rule.setContentWithoutKeyboard { QuickAddContent(weekday, QuickAddActions(onNotes = { notes += it })) }
        rule.onNodeWithTag("scheduleQuickAdd.notes").performScrollTo().performTextInput("Bring ")
        rule.onNodeWithTag("scheduleQuickAdd.notes").performTextInput("ladder")
        rule.waitForIdle()
        assertEquals("Bring ladder", notes.last())
        rule.onNodeWithText("Bring ladder").assertExists()
    }

    /** Save is off while the day's bookings are still coming, and says why. */
    @Test fun saveSaysTheBookingsAreStillComing() {
        rule.setContent { QuickAddContent(weekday.copy(loadingBookings = true, canSave = false), QuickAddActions()) }
        rule.onNodeWithTag("scheduleQuickAdd.save").performScrollTo().assertIsNotEnabled()
        rule.onNodeWithText("Loading bookings…").assertIsDisplayed()
    }

    /** 96 quarter hours: the list opens at the time chosen now, not at 00:00, and the next quarter hour can be tapped. */
    @Test fun aTimeListOpensAtTheChosenTime() {
        val day = (0 until 96).map { QuickAddTime(it * 15, "%02d:%02d".format(java.util.Locale.ROOT, it / 4, it % 4 * 15)) }
        val picked = mutableListOf<Int>()
        rule.setContent { QuickAddContent(saturday.copy(times = day, end = day[66]), QuickAddActions(onEnd = { picked += it })) }
        rule.onNodeWithTag("scheduleQuickAdd.end").performClick()
        rule.onNodeWithTag("scheduleQuickAdd.end.990").assertIsDisplayed()
        rule.onNodeWithTag("scheduleQuickAdd.end.1005").performClick()
        assertEquals(listOf(1005), picked)
    }

    @Test fun aWeekdayUnderEachCondition() {
        rule.showUnderEachCondition(content = { QuickAddContent(weekday, QuickAddActions()) }) { condition ->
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
                for (tag in listOf("scheduleQuickAdd.date", "scheduleQuickAdd.fullDay", "scheduleQuickAdd.line.existing", "scheduleQuickAdd.line.new")) {
                    rule.onNodeWithTag(tag).performScrollTo()
                    rule.textOf(tag).assertStandsOutInDark()
                }
            }
        }
    }

    @Test fun aSaturdayUnderEachCondition() {
        rule.showUnderEachCondition(content = { QuickAddContent(saturday, QuickAddActions()) }) { condition ->
            rule.onNodeWithTag("scheduleQuickAdd.custom").assertUsable()
            rule.onNodeWithTag("scheduleQuickAdd.start").assertUsable()
            rule.onNodeWithTag("scheduleQuickAdd.end").assertUsable()
            rule.onNodeWithTag("booking.weekendNote").assertUsable()
            rule.assertTextsNotCut("scheduleQuickAdd")
            if (condition.dark) {
                for (tag in listOf("booking.weekendNote", "booking.shortfall")) {
                    rule.onNodeWithTag(tag).performScrollTo()
                    rule.textOf(tag).assertStandsOutInDark()
                }
            }
        }
    }

    @Test fun anErrorUnderEachCondition() {
        rule.showUnderEachCondition(content = { QuickAddContent(backwards, QuickAddActions()) }) { condition ->
            rule.assertTextsNotCut("scheduleQuickAdd")
            if (condition.dark) {
                rule.onNodeWithTag("scheduleQuickAdd.message").performScrollTo()
                rule.textOf("scheduleQuickAdd.message").assertStandsOutInDark()
            }
        }
    }
}
