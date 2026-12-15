package us.projectplanner.android.ui.schedulewizard

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.ScheduleDayHours
import us.projectplanner.android.data.SchedulablePerson
import us.projectplanner.android.rulebook.BookingConflictDecision
import us.projectplanner.android.rulebook.ScheduleQuickSelectOption
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.booking.CheckDaysUi
import us.projectplanner.android.ui.dates.PickerDay
import us.projectplanner.android.ui.dates.PickerMonth
import us.projectplanner.android.ui.dates.PickerWeekday
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.textOf

/**
 * The Schedule booking wizard's screens (S5; iOS ScheduleOperativeView, SelectOperativesView), hosted with hand-made
 * content standing in for the rulebook's answers (1.124.0 pack: the quick-select labels, day labels, hours words).
 * Each is checked under every phone condition: large text, dark mode, a small phone.
 */
@RunWith(AndroidJUnit4::class)
class ScheduleBookingContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    /** The node tagged [tag] on its page's list, scrolled to first (the list composes only what is near the screen). */
    private fun on(tag: String): SemanticsNodeInteraction {
        rule.onNodeWithTag(tag.substringBefore('.') + ".page").performScrollToNode(hasTestTag(tag))
        return rule.onNodeWithTag(tag)
    }

    private val weekdays = listOf("MON" to "Monday", "TUE" to "Tuesday", "WED" to "Wednesday", "THU" to "Thursday", "FRI" to "Friday", "SAT" to "Saturday", "SUN" to "Sunday")
        .map { (short, name) -> PickerWeekday(short, name) }

    /** December 2026: the 1st is a Tuesday. */
    private val december = PickerMonth(
        year = 2026,
        firstKey = "2026-12-01",
        lastKey = "2026-12-31",
        title = "December 2026",
        weekdays = weekdays,
        weeks = (0 until 5).map { w ->
            (0 until 7).map { d ->
                val n = w * 7 + d
                if (n < 1 || n > 31) null else PickerDay("2026-12-%02d".format(n), n.toString(), "Day $n December 2026")
            }
        },
        previousMonthKey = "2026-11-30",
        nextMonthKey = "2027-01-01",
    )

    private val quick = listOf(
        ScheduleQuickSelectOption("today", 1, "Today"),
        ScheduleQuickSelectOption("next3", 3, "Next 3 working days"),
        ScheduleQuickSelectOption("next5", 5, "Next 5 working days"),
    )

    private val clashRow = WizardConflictRow(
        requestId = "ann@x.test|2026-12-14",
        personKey = "ann@x.test",
        personName = "Ann Ay",
        dayLabel = "Mon 14 Dec",
        clashLines = listOf("08:00–12:00" to "C2 Two"),
        leave = null,
        replaceOffered = true,
        resolved = false,
    )

    private val ann = SchedulablePerson("ann@x.test", "OP-1", listOf("OP-1"), "Ann Ay", "ann@x.test", "Operative", "Joiner", onJob = true)
    private val max = SchedulablePerson("max@x.test", "U-2", listOf("U-2"), "Max Mo", "max@x.test", "Manager", null, onJob = false)

    private fun ready(
        days: List<String> = emptyList(),
        people: List<WizardPersonUi> = emptyList(),
        blocked: ConfirmBlocked? = ConfirmBlocked.NO_DATES,
        decisions: Map<String, String> = emptyMap(),
        chips: QuickChips = QuickChips.READY,
    ) = ScheduleBookingUi.Ready(
        jobNumber = "C1",
        siteName = "One Riverside Walk",
        address = "1 Riverside Walk, Leeds",
        smallWorks = false,
        todayKey = "2026-12-14",
        month = december,
        selectedDays = days,
        quickOptions = quick,
        quickActive = null,
        quickChips = chips,
        selectedDaysText = when (days.size) {
            0 -> null
            1 -> "Mon 14 Dec"
            else -> "Mon 14 Dec, Tue 15 Dec"
        },
        range = when (days.size) {
            0 -> null
            1 -> WizardRange("Mon 14 Dec", "Mon 14 Dec", 1, true)
            else -> WizardRange("Mon 14 Dec", "Tue 15 Dec", 2, true)
        },
        slots = listOf(WizardSlotUi(WizardSlot.FULL_DAY, true), WizardSlotUi(WizardSlot.CUSTOM, false)),
        slot = WizardSlot.FULL_DAY,
        weekendNotes = emptyList(),
        firstDay = days.firstOrNull()?.let { ScheduleDayHours(it, 8.0, "8 hours", "07:30", "16:30", "30m unpaid break") },
        perDay = if (days.isEmpty()) null else "8",
        people = people,
        blocks = emptyList(),
        removeLabel = "Remove",
        planUnavailable = false,
        heading = "Some selected days clash. Tick to confirm, or ✕ to drop that day.",
        replaceLabel = "Replace",
        replaceHelp = "Replace the existing booking with this one",
        replaceChosenText = "replaces the existing booking",
        replaceEnabled = true,
        decisions = decisions,
        unacknowledged = blocked == ConfirmBlocked.ACKNOWLEDGE,
        shifts = people.sumOf { it.effectiveDays },
        totalText = if (people.isEmpty()) null else "${people.sumOf { it.effectiveDays } * 8} hours",
        totalHours = if (people.isEmpty()) null else "${people.sumOf { it.effectiveDays } * 8}",
        blocked = blocked,
        saving = false,
        offline = false,
    )

    private val annRow = WizardPersonUi("ann@x.test", "Ann Ay", "Operative", 2, "16", listOf(clashRow))
    private val maxRow = WizardPersonUi("max@x.test", "Max Mo", "Manager", 2, "16", emptyList())

    @Test fun anEmptyWizardAsksForDatesFirst() {
        val tapped = mutableListOf<String>()
        rule.setContent { ScheduleBookingContent(ready(), ScheduleBookingActions(onDay = { tapped += it }, onQuick = { tapped += "quick$it" })) }
        rule.onNodeWithText("December 2026").assertExists()
        on("scheduleOperative.addPeopleEmpty").assertUsable().assertIsNotEnabled()
        rule.onNodeWithText("Select dates first.").assertExists()
        rule.onNodeWithTag("scheduleOperative.checkmark").assertIsNotEnabled()
        rule.onNodeWithTag("scheduleOperative.checkmark").assertTextEquals("Choose dates to confirm")
        rule.onNodeWithTag("scheduleOperative.missing").assertTextEquals("No dates yet")
        on("scheduleOperative.day.2026-12-14").assertUsable().performClick()
        on("scheduleOperative.quick.next3").assertUsable().performClick()
        assertEquals(listOf("2026-12-14", "quick3"), tapped)
    }

    @Test fun theQuickChipsWaitForTheBankHolidays() {
        val tapped = mutableListOf<String>()
        rule.setContent { ScheduleBookingContent(ready(chips = QuickChips.LOADING), ScheduleBookingActions(onQuick = { tapped += "quick$it" })) }
        on("scheduleOperative.quickWaiting").assertUsable().assertTextEquals("Loading bank holidays…")
        on("scheduleOperative.quick.next3").performClick()
        assertEquals(emptyList<String>(), tapped)
    }

    @Test fun confirmSaysWhyItWaits() {
        rule.setContent { ScheduleBookingContent(ready(days = listOf("2026-12-14"), people = listOf(maxRow), blocked = ConfirmBlocked.LOADING), ScheduleBookingActions()) }
        rule.onNodeWithTag("scheduleOperative.checkmark").assertIsNotEnabled().assertTextEquals("Loading bookings…")
    }

    @Test fun customHoursAreShownButOffWithTheNote() {
        rule.setContent { ScheduleBookingContent(ready(days = listOf("2026-12-14")), ScheduleBookingActions()) }
        on("scheduleOperative.slot.FULL_DAY").assertUsable().assertIsSelected()
        on("scheduleOperative.slot.CUSTOM").assertIsNotEnabled()
        on("scheduleOperative.customNotBuilt").assertUsable()
        on("scheduleOperative.hoursLine").assertUsable().assertTextEquals("8 hours · 30m unpaid break")
    }

    @Test fun aClashIsAcknowledgedOnThePersonsRow() {
        val decided = mutableListOf<Pair<String, String>>()
        val removed = mutableListOf<String>()
        rule.setContent {
            ScheduleBookingContent(
                ready(days = listOf("2026-12-14", "2026-12-15"), people = listOf(annRow, maxRow), blocked = ConfirmBlocked.ACKNOWLEDGE),
                ScheduleBookingActions(onDecide = { id, d -> decided += id to d }, onRemove = { removed += it }),
            )
        }
        rule.onNodeWithTag("scheduleOperative.checkmark").assertIsNotEnabled().assertTextEquals("Acknowledge each clash to confirm")
        rule.onNodeWithTag("scheduleOperative.acknowledgeNotice").assertUsable()
        on("scheduleOperative.row.ann@x.test").let { rule.onNodeWithTag("scheduleOperative.row.ann@x.test.triangle", useUnmergedTree = true) }.assertExists()
        on("scheduleOperative.row.ann@x.test.expand").assertUsable().performClick()
        rule.onNodeWithTag("checkDays.row.${clashRow.requestId}.replace", useUnmergedTree = true).assertUsable().performClick()
        on("scheduleOperative.row.max@x.test.close").assertUsable().performClick()
        assertEquals(listOf(clashRow.requestId to BookingConflictDecision.REPLACE), decided)
        assertEquals(listOf("max@x.test"), removed)
    }

    @Test fun readyToConfirmNamesTheShifts() {
        var confirmed = 0
        rule.setContent {
            ScheduleBookingContent(
                ready(days = listOf("2026-12-14", "2026-12-15"), people = listOf(maxRow), blocked = null),
                ScheduleBookingActions(onConfirm = { confirmed++ }),
            )
        }
        rule.onNodeWithText("Confirm 2 shifts").assertExists()
        rule.onNodeWithText("Mon 14 Dec – Tue 15 Dec").assertExists()
        rule.onNodeWithTag("scheduleOperative.checkmark").assertIsEnabled().performClick()
        assertEquals(1, confirmed)
    }

    @Test fun theWizardUnderEachCondition() {
        rule.showUnderEachCondition(content = {
            ScheduleBookingContent(
                ready(days = listOf("2026-12-14", "2026-12-15"), people = listOf(annRow, maxRow), blocked = ConfirmBlocked.ACKNOWLEDGE),
                ScheduleBookingActions(),
            )
        }) { condition ->
            on("scheduleOperative.day.2026-12-14").assertUsable()
            on("scheduleOperative.quick.next5").assertUsable()
            on("scheduleOperative.slot.FULL_DAY").assertUsable()
            on("scheduleOperative.hoursLine").assertUsable()
            on("scheduleOperative.row.ann@x.test.close").assertUsable()
            rule.onNodeWithTag("scheduleOperative.checkmark").assertUsable()
            rule.assertTextsNotCut("scheduleOperative.page")
            rule.assertTextsNotCut("scheduleOperative.bottomBar")
            if (condition.dark) {
                on("scheduleOperative.hoursLine").let { rule.textOf("scheduleOperative.hoursLine") }.assertStandsOutInDark()
                on("scheduleOperative.customNotBuilt").let { rule.textOf("scheduleOperative.customNotBuilt") }.assertStandsOutInDark()
                rule.textOf("scheduleOperative.missing").assertStandsOutInDark()
            }
        }
    }

    @Test fun anEmptyWizardUnderEachCondition() {
        rule.showUnderEachCondition(content = { ScheduleBookingContent(ready(), ScheduleBookingActions()) }) { condition ->
            on("scheduleOperative.addPeopleEmpty").assertUsable()
            rule.assertTextsNotCut("scheduleOperative.page")
            rule.assertTextsNotCut("scheduleOperative.bottomBar")
            if (condition.dark) rule.textOf("scheduleOperative.missing").assertStandsOutInDark()
        }
    }

    // MARK: - Select people

    private fun picker(selectedAnn: Boolean, rows: Boolean = true, canSave: Boolean = !selectedAnn) = PickerUi(
        search = "",
        filter = PeopleFilter.ALL,
        loading = false,
        rows = if (!rows) emptyList() else listOf(
            PickerPersonUi(ann, selectedAnn, if (selectedAnn) listOf(clashRow) else emptyList(), emptyList()),
            PickerPersonUi(max, false, emptyList(), listOf("Tue 15 Dec")),
        ),
        blocks = emptyList(),
        planUnavailable = false,
        canSave = canSave,
    )

    private val check = CheckDaysUi(
        heading = "Some selected days clash. Tick to confirm, or ✕ to drop that day.",
        rows = emptyList(),
        decisions = emptyMap(),
        canBook = false,
        replaceEnabled = true,
        replaceLabel = "Replace",
        replaceHelp = "Replace the existing booking with this one",
        replaceChosenText = "replaces the existing booking",
    )

    @Test fun selectPeopleTicksAndShowsTheClash() {
        val toggled = mutableListOf<String>()
        var saved = 0
        rule.setContent {
            SelectPeopleContent(
                picker(selectedAnn = true), check, "Remove",
                onBack = {}, onSave = { saved++ }, onSearch = {}, onFilter = {},
                onToggle = { toggled += it }, onRemove = {}, onDecide = { _, _ -> },
            )
        }
        rule.onNodeWithText("Select people").assertExists()
        on("selectOperatives.save").assertIsNotEnabled()
        on("selectOperatives.row.ann@x.test").let { rule.onNodeWithTag("selectOperatives.row.ann@x.test.triangle", useUnmergedTree = true) }.assertExists()
        rule.onNodeWithText("Dropped from booking: Tue 15 Dec").assertExists()
        on("selectOperatives.row.max@x.test.toggle").assertUsable().performClick()
        on("selectOperatives.row.ann@x.test").let { rule.onNodeWithTag("selectOperatives.row.ann@x.test.expand", useUnmergedTree = true) }.assertUsable().performClick()
        rule.onNodeWithTag("checkDays.row.${clashRow.requestId}.confirm", useUnmergedTree = true).assertUsable()
        assertEquals(listOf("max@x.test"), toggled)
        assertEquals(0, saved)
    }

    @Test fun selectPeopleUnderEachCondition() {
        rule.showUnderEachCondition(content = {
            SelectPeopleContent(
                picker(selectedAnn = true), check, "Remove",
                onBack = {}, onSave = {}, onSearch = {}, onFilter = {}, onToggle = {}, onRemove = {}, onDecide = { _, _ -> },
            )
        }) { condition ->
            on("selectOperatives.search").assertUsable()
            on("selectOperatives.filter.ANNUAL_LEAVE").assertUsable()
            on("selectOperatives.row.ann@x.test.toggle").assertUsable()
            on("selectOperatives.row.max@x.test.toggle").assertUsable()
            rule.assertTextsNotCut("selectOperatives.page")
            if (condition.dark) on("selectOperatives.row.max@x.test").let { rule.textOf("selectOperatives.row.max@x.test") }.assertStandsOutInDark()
        }
    }

    @Test fun noMatchingPeopleUnderEachCondition() {
        rule.showUnderEachCondition(content = {
            SelectPeopleContent(
                picker(selectedAnn = false, rows = false), check, "Remove",
                onBack = {}, onSave = {}, onSearch = {}, onFilter = {}, onToggle = {}, onRemove = {}, onDecide = { _, _ -> },
            )
        }) { condition ->
            on("selectOperatives.empty").assertUsable()
            rule.onNodeWithText("No matching people").assertExists()
            rule.assertTextsNotCut("selectOperatives.page")
            if (condition.dark) on("selectOperatives.empty").let { rule.textOf("selectOperatives.empty") }.assertStandsOutInDark()
        }
    }
}
