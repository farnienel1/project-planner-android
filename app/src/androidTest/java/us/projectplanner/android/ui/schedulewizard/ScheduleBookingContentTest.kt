package us.projectplanner.android.ui.schedulewizard

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import us.projectplanner.android.ui.assertFamilyTile
import us.projectplanner.android.ui.components.LocalAskAgain
import us.projectplanner.android.ui.theme.PPFamily
import us.projectplanner.android.ui.booking.Timeline
import us.projectplanner.android.ui.booking.Segment
import us.projectplanner.android.ui.booking.BreakdownRow
import us.projectplanner.android.ui.booking.Breakdown
import us.projectplanner.android.rulebook.StaffTradeType
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.data.ScheduleDayHours
import us.projectplanner.android.data.SchedulablePerson
import us.projectplanner.android.rulebook.BookingConflictAnswer
import us.projectplanner.android.rulebook.BookingConflictDecision
import us.projectplanner.android.rulebook.ScheduleQuickSelectOption
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.booking.CheckDaysUi
import us.projectplanner.android.ui.dates.PickerDay
import us.projectplanner.android.ui.dates.PickerMonth
import us.projectplanner.android.ui.dates.PickerWeekday
import us.projectplanner.android.ui.materials.PageUnderSheet
import us.projectplanner.android.ui.offline.WithSignal
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.textOf
import androidx.compose.ui.unit.sp
import us.projectplanner.android.ui.assertTextSize
import us.projectplanner.android.ui.theme.ProjectPlannerTheme
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasAnyAncestor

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
        clashDetail = "Already booked · 08:00–12:00 · C2 Two",
        leave = null,
        replaceOffered = true,
        resolved = false,
        clashBookingIds = listOf("B-9"),
    )

    private val ann = SchedulablePerson("ann@x.test", "OP-1", listOf("OP-1"), "Ann Ay", "ann@x.test", "Operative", "Joiner", onJob = true)
    private val max = SchedulablePerson("max@x.test", "U-2", listOf("U-2"), "Max Mo", "max@x.test", "Manager", null, onJob = false)

    private fun ready(
        days: List<String> = emptyList(),
        people: List<WizardPersonUi> = emptyList(),
        blocked: ConfirmBlocked? = ConfirmBlocked.NO_DATES,
        chips: QuickChips = QuickChips.READY,
        slot: String = WizardSlot.FULL_DAY,
        customTimes: Pair<String, String>? = null,
        mixed: Boolean = false,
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
        slots = listOf(WizardSlotUi(WizardSlot.FULL_DAY, true), WizardSlotUi(WizardSlot.CUSTOM, true)),
        slot = slot,
        customTimes = customTimes,
        mixed = mixed,
        weekendNotes = emptyList(),
        firstDay = days.firstOrNull()?.takeIf { blocked != ConfirmBlocked.NO_HOURS }?.let {
            customTimes?.let { (start, end) -> ScheduleDayHours(it, 9.0, "9 hours", start, end, "30m unpaid break") }
                ?: ScheduleDayHours(it, 8.0, "8 hours", "07:30", "16:30", "30m unpaid break")
        },
        perDay = if (days.isEmpty() || mixed) null else "8",
        perDayText = when {
            days.isEmpty() -> "–"
            mixed -> "Mixed / custom"
            else -> "8"
        },
        bookedLegend = "Already booked",
        people = people,
        blocks = emptyList(),
        removeLabel = "Remove",
        planUnavailable = false,
        heading = "Some selected days clash. Tick to confirm, or ✕ to drop that day.",
        replaceLabel = "Replace",
        replaceHelp = "Replace the existing booking with this one",
        replaceChosenText = "replaces the existing booking",
        replaceEnabled = true,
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
    private val annOwn = annRow.copy(hours = "18", rows = emptyList(), hoursLine = "Varies by day · tap to edit")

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

    @Test fun customAndTheHoursTilesOpenTheHoursForEveryone() {
        val tapped = mutableListOf<String>()
        rule.setContent {
            ScheduleBookingContent(
                ready(days = listOf("2026-12-14")),
                ScheduleBookingActions(onSlot = { tapped += it }, onHours = { tapped += "hours" }),
            )
        }
        on("scheduleOperative.slot.FULL_DAY").assertUsable().assertIsSelected()
        on("scheduleOperative.slot.CUSTOM").assertUsable().assertIsEnabled().performClick()
        on("scheduleOperative.startTile").assertUsable().performClick()
        on("scheduleOperative.endTile").assertUsable().performClick()
        on("scheduleOperative.hoursLine").assertUsable().assertTextEquals("8 hours · 30m unpaid break")
        assertEquals(listOf(WizardSlot.CUSTOM, "hours", "hours"), tapped)
    }

    /** The green line carries the rulebook's "9h on site" (`bookingOnSiteHours`, P211) between the hours and the break. */
    @Test fun theHoursLineShowsTheTimeOnSite() {
        rule.setContent { ScheduleBookingContent(ready(days = listOf("2026-12-14")).copy(firstDayOnSite = "9h on site"), ScheduleBookingActions()) }
        on("scheduleOperative.hoursLine").assertUsable().assertTextEquals("8 hours · 9h on site · 30m unpaid break")
    }

    @Test fun customHoursShowTheirTimes() {
        rule.setContent {
            ScheduleBookingContent(
                ready(days = listOf("2026-12-14"), people = listOf(maxRow), blocked = null, slot = WizardSlot.CUSTOM, customTimes = "06:00" to "15:30"),
                ScheduleBookingActions(),
            )
        }
        on("scheduleOperative.slot.CUSTOM").assertIsSelected()
        rule.onNodeWithTag("scheduleOperative.startTile").assertExists()
        rule.onNodeWithText("06:00").assertExists()
        rule.onNodeWithText("15:30").assertExists()
        rule.onNodeWithText("06:00\u2060–\u206015:30").assertExists()
    }

    /** Web's words, on Confirm: the job was made inactive. Nothing else is asked for, and it is whole at the largest text. */
    @Test fun aJobThatMayNotBeBookedSaysSo() {
        rule.showUnderEachCondition(content = {
            ScheduleBookingContent(ready(days = listOf("2026-12-14"), people = listOf(maxRow), blocked = ConfirmBlocked.NOT_BOOKABLE), ScheduleBookingActions())
        }) { _ ->
            rule.onNodeWithTag("scheduleOperative.checkmark").assertIsNotEnabled().assertTextEquals("This job can't be booked: it is inactive, or you don't manage it.")
            rule.onNodeWithTag("scheduleOperative.missing").assertDoesNotExist()
            rule.assertTextsNotCut("scheduleOperative.checkmark")
        }
    }

    @Test fun customNotSetYetSaysSo() {
        rule.setContent {
            ScheduleBookingContent(
                ready(days = listOf("2026-12-14"), people = listOf(maxRow), blocked = ConfirmBlocked.NO_HOURS, slot = WizardSlot.CUSTOM),
                ScheduleBookingActions(),
            )
        }
        on("scheduleOperative.setHours").assertUsable().assertTextEquals("Tap Custom to set the hours.")
        rule.onNodeWithTag("scheduleOperative.checkmark").assertIsNotEnabled().assertTextEquals("Set the hours to confirm")
    }

    @Test fun aPersonsRowOpensTheirOwnHoursAndMixedHoursAreFlagged() {
        val opened = mutableListOf<String>()
        rule.setContent {
            ScheduleBookingContent(
                ready(days = listOf("2026-12-14", "2026-12-15"), people = listOf(annOwn, maxRow), blocked = null, mixed = true),
                ScheduleBookingActions(onPersonHours = { opened += it }),
            )
        }
        // The role, then the rulebook's hours line (`bookingPersonHoursText`, P210; iOS `operativeHoursSubtitle`).
        on("scheduleOperative.row.ann@x.test").let { rule.onNodeWithTag("scheduleOperative.row.ann@x.test.line", useUnmergedTree = true) }
            .assertTextEquals("Operative · Varies by day · tap to edit")
        // No line from the rulebook: the role alone.
        on("scheduleOperative.row.max@x.test").let { rule.onNodeWithTag("scheduleOperative.row.max@x.test.line", useUnmergedTree = true) }
            .assertTextEquals("Manager")
        on("scheduleOperative.row.ann@x.test.hours").assertUsable().performClick()
        rule.onNodeWithTag("scheduleOperative.someCustom").assertUsable()
            .assertTextEquals("Some people have custom hours — tap a name above to review.")
        assertEquals(listOf("ann@x.test"), opened)
    }

    @Test fun mixedHoursUnderEachCondition() {
        rule.showUnderEachCondition(content = {
            ScheduleBookingContent(
                ready(days = listOf("2026-12-14", "2026-12-15"), people = listOf(annOwn, maxRow), blocked = null, slot = WizardSlot.CUSTOM, customTimes = "06:00" to "15:30", mixed = true),
                ScheduleBookingActions(),
            )
        }) { condition ->
            on("scheduleOperative.startTile").assertUsable()
            on("scheduleOperative.endTile").assertUsable()
            on("scheduleOperative.row.ann@x.test.hours").assertUsable()
            rule.onNodeWithTag("scheduleOperative.someCustom").assertUsable()
            rule.assertTextsNotCut("scheduleOperative.page")
            rule.assertTextsNotCut("scheduleOperative.bottomBar")
            if (condition.dark) rule.textOf("scheduleOperative.someCustom").assertStandsOutInDark()
        }
    }

    @Test fun aClashIsAcknowledgedOnThePersonsRow() {
        val decided = mutableListOf<Pair<String, BookingConflictAnswer>>()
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
        // The days to answer are open already: Confirm waits for them.
        on("scheduleOperative.row.ann@x.test.expand").assertUsable()
        rule.onNodeWithTag("checkDays.row.${clashRow.requestId}.replace", useUnmergedTree = true).assertUsable().performClick()
        on("scheduleOperative.row.max@x.test.close").assertUsable().performClick()
        assertEquals(listOf(clashRow.requestId to BookingConflictAnswer(BookingConflictDecision.REPLACE, listOf("B-9"))), decided)
        assertEquals(listOf("max@x.test"), removed)
    }

    /** iOS `reconcileMainConflictExpansion`: folded by hand, a person's days open again only for something new to answer. */
    @Test fun aPersonsDaysOpenAgainOnlyForANewClash() {
        fun page(vararg rows: WizardConflictRow) =
            ready(days = listOf("2026-12-14", "2026-12-15"), people = listOf(annRow.copy(rows = rows.toList())), blocked = ConfirmBlocked.ACKNOWLEDGE)
        var ui by mutableStateOf(page(clashRow))
        rule.setContent { ScheduleBookingContent(ui, ScheduleBookingActions()) }
        fun days() = rule.onNodeWithTag("checkDays.row.${clashRow.requestId}", useUnmergedTree = true)
        on("scheduleOperative.row.ann@x.test.expand").performClick()
        days().assertDoesNotExist()
        rule.runOnIdle { ui = page(clashRow.copy(resolved = true, decision = BookingConflictDecision.CONFIRM)) }
        rule.waitForIdle()
        days().assertDoesNotExist()
        // New days or hours clear the answer, or another booking has come in since: it is to be given again.
        rule.runOnIdle { ui = page(clashRow) }
        rule.waitForIdle()
        days().assertExists()
        rule.onNodeWithTag("checkDays.row.${clashRow.requestId}.confirm", useUnmergedTree = true).assertIsNotSelected()
    }

    /** Select people is a sheet over the page on the iPhone: the page is where it was when it closes. */
    @Test fun thePageComesBackWhereItWasAfterSelectPeople() {
        var picking by mutableStateOf(false)
        rule.setContent {
            Box(Modifier.height(500.dp)) {
                PageUnderSheet(covered = picking) {
                    ScheduleBookingContent(ready(days = listOf("2026-12-14", "2026-12-15"), people = listOf(annRow, maxRow), blocked = ConfirmBlocked.ACKNOWLEDGE), ScheduleBookingActions())
                }
            }
        }
        on("scheduleOperative.row.max@x.test").assertIsDisplayed()
        rule.runOnIdle { picking = true }
        rule.onNodeWithTag("scheduleOperative.page").assertDoesNotExist()
        rule.runOnIdle { picking = false }
        rule.waitForIdle()
        rule.onNodeWithTag("scheduleOperative.row.max@x.test").assertIsDisplayed()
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
                rule.textOf("scheduleOperative.missing").assertStandsOutInDark()
            }
        }
    }

    /** iOS `PPJobHeaderBlock` (PPBookingComponents.swift:651–658): a green building, or an amber hammer for small works. */
    @Test fun theJobAtTheTopHasItsIcon() {
        var job by mutableStateOf(ready())
        rule.setContent { ScheduleBookingContent(job, ScheduleBookingActions()) }
        rule.assertFamilyTile("scheduleOperative.jobHeader", PPFamily.Sites, 44.dp)
        rule.onNodeWithTag("scheduleOperative.jobNumber").assertTextEquals("C1")
        rule.runOnIdle { job = ready().copy(smallWorks = true) }
        rule.assertFamilyTile("scheduleOperative.jobHeader", PPFamily.Trade, 44.dp)
    }

    /** iOS `peopleSection` with nobody chosen: a purple people icon, 36, over the words (ScheduleOperativeView.swift:1246–1258). */
    @Test fun nobodyChosenHasThePeopleIcon() {
        rule.setContent { ScheduleBookingContent(ready(), ScheduleBookingActions()) }
        on("scheduleOperative.emptyPeople")
        rule.assertFamilyTile("scheduleOperative.emptyPeople", PPFamily.People, 36.dp)
    }

    /** iOS `scheduleBookingHeader`: the client and type under the job, then the three steps, or the booking at a glance. */
    @Test fun theHeaderNamesTheClientThenTheStepsThenTheGlance() {
        var job by mutableStateOf(ready().copy(jobDetail = "Acme · CAT A"))
        rule.setContent { ProjectPlannerTheme { ScheduleBookingContent(job, ScheduleBookingActions()) } }
        rule.onNodeWithTag("scheduleOperative.jobDetail").assertTextEquals("Acme · CAT A")
        listOf("Dates", "Hours", "Operatives").forEach { rule.onNode(hasText(it) and hasAnyAncestor(hasTestTag("scheduleOperative.steps")), useUnmergedTree = true).assertExists() }
        rule.runOnIdle { job = ready(days = listOf("2026-12-14"), people = listOf(annRow)) }
        rule.onNodeWithTag("scheduleOperative.steps").assertDoesNotExist()
        rule.assertTextSize("scheduleOperative.glance", 22.sp)
        rule.onNodeWithTag("scheduleOperative.stat.days.value", useUnmergedTree = true).assertTextEquals("1")
    }

    @Test fun anEmptyWizardUnderEachCondition() {
        rule.showUnderEachCondition(content = { ScheduleBookingContent(ready(), ScheduleBookingActions()) }) { condition ->
            on("scheduleOperative.addPeopleEmpty").assertUsable()
            rule.assertTextsNotCut("scheduleOperative.page")
            rule.assertTextsNotCut("scheduleOperative.bottomBar")
            if (condition.dark) rule.textOf("scheduleOperative.missing").assertStandsOutInDark()
        }
    }

    // MARK: - Folded steps, the whole calendar and the first day's drawing

    @Test fun aStepFoldsIntoItsSummaryAndOpensAgain() {
        rule.setContent { ScheduleBookingContent(ready(days = listOf("2026-12-14", "2026-12-15")), ScheduleBookingActions()) }
        on("scheduleOperative.step1.done").assertUsable().performClick()
        on("scheduleOperative.step1.summary").assertUsable()
        rule.onNodeWithText("Dates · 2 days").assertExists()
        rule.onNodeWithTag("scheduleOperative.calendar").assertDoesNotExist()
        on("scheduleOperative.step2.done").assertUsable().performClick()
        rule.onNodeWithText("Hours · Full day").assertExists()
        rule.onNodeWithText("07:30 – 16:30 · 8 hours").assertExists()
        rule.onNodeWithTag("scheduleOperative.step1.edit").assertUsable().performClick()
        on("scheduleOperative.calendar").assertExists()
        rule.onNodeWithTag("scheduleOperative.step1.summary").assertDoesNotExist()
    }

    /** iOS `isStepCollapsed`: with dates and people chosen every step is open, and there is no Done. */
    @Test fun nothingFoldsOnceThereArePeople() {
        rule.setContent { ScheduleBookingContent(ready(days = listOf("2026-12-14"), people = listOf(maxRow), blocked = null), ScheduleBookingActions()) }
        on("scheduleOperative.calendar").assertExists()
        rule.onNodeWithTag("scheduleOperative.step1.done").assertDoesNotExist()
        rule.onNodeWithTag("scheduleOperative.step2.done").assertDoesNotExist()
    }

    @Test fun theNextMonthsDaysCanBePicked() {
        val tapped = mutableListOf<String>()
        val whole = december.copy(allDays = december.weeks.mapIndexed { w, week ->
            week.mapIndexed { d, day -> day ?: (w * 7 + d - 31).takeIf { it > 0 }?.let { PickerDay("2027-01-%02d".format(it), "$it", "Day $it January 2027") } }
        })
        rule.setContent { ScheduleBookingContent(ready().copy(month = whole), ScheduleBookingActions(onDay = { tapped += it })) }
        on("scheduleOperative.day.2027-01-02").assertUsable().performClick()
        assertEquals(listOf("2027-01-02"), tapped)
    }

    @Test fun theFirstDayIsDrawnAndOvertimeIsNamed() {
        val timeline = Timeline(listOf(Segment(450, 960, false), Segment(960, 1080, true)), 720, 750)
        val long = ScheduleDayHours("2026-12-14", 11.0, "11 hours", "07:30", "18:00", "30m unpaid break", overtimeText = "2h × 1.5 = 3h")
        rule.setContent { ScheduleBookingContent(ready(days = listOf("2026-12-14")).copy(firstDay = long, timeline = timeline), ScheduleBookingActions()) }
        on("scheduleOperative.timeline").assertExists()
        on("scheduleOperative.hoursLine").assertTextEquals("11 hours · 30m unpaid break · OT 2h × 1.5 = 3h")
    }

    @Test fun aWeekendShowsHowTheHoursAddUp() {
        val card = Breakdown("Saturday 07:30–13:00", listOf(BreakdownRow("total", "Total paid hours", emptyList(), "8h")))
        rule.setContent { ScheduleBookingContent(ready(days = listOf("2026-12-19")).copy(breakdowns = listOf(card)), ScheduleBookingActions()) }
        rule.onNodeWithTag("scheduleOperative.page").performScrollToNode(hasTestTag("booking.hoursBreakdownCard"))
        rule.onNodeWithTag("booking.hoursBreakdownCard").assertExists()
        rule.onNodeWithTag("scheduleOperative.hoursLine").assertDoesNotExist()
    }

    @Test fun foldedStepsUnderEachCondition() {
        rule.showUnderEachCondition(content = { ScheduleBookingContent(ready(days = listOf("2026-12-14", "2026-12-15")), ScheduleBookingActions()) }) { condition ->
            on("scheduleOperative.step1.done").assertUsable().performClick()
            on("scheduleOperative.step2.done").assertUsable().performClick()
            on("scheduleOperative.step2.edit").assertUsable()
            rule.assertTextsNotCut("scheduleOperative.step1.summary")
            rule.assertTextsNotCut("scheduleOperative.step2.summary")
            if (condition.dark) {
                on("scheduleOperative.step1.summary").assertUsable()
                rule.textOf("scheduleOperative.step1.summary").assertStandsOutInDark()
            }
            on("scheduleOperative.step1.edit").performClick()
            on("scheduleOperative.step2.edit").performClick()
        }
    }

    // MARK: - Select people

    @Test fun selectPeopleByTrade() {
        val picked = mutableListOf<String>()
        val trades = listOf(StaffTradeType("Electrician", "Electrician"), StaffTradeType("Joiner", "Joiner"))
        rule.setContent {
            SelectPeopleContent(
                picker(selectedAnn = false).copy(trades = trades, trade = "Joiner"), check, "Remove",
                onBack = {}, onSave = {}, onSearch = {}, onFilter = {}, onToggle = {}, onRemove = {}, onDecide = { _, _ -> }, onTrade = { picked += it },
            )
        }
        on("selectOperatives.trade").assertUsable().performClick()
        rule.onNodeWithTag("selectOperatives.trade.Electrician").performClick()
        on("selectOperatives.trade").performClick()
        rule.onNodeWithTag("selectOperatives.trade.all").performClick()
        assertEquals(listOf("Electrician", ""), picked)
    }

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
        canBook = false,
        replaceEnabled = true,
        replaceLabel = "Replace",
        replaceHelp = "Replace the existing booking with this one",
        replaceChosenText = "replaces the existing booking",
        bookedLegend = "Already booked",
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
        rule.onNodeWithTag("selectOperatives.save").assertIsNotEnabled()
        on("selectOperatives.row.ann@x.test").let { rule.onNodeWithTag("selectOperatives.row.ann@x.test.triangle", useUnmergedTree = true) }.assertExists()
        rule.onNodeWithText("Dropped from booking: Tue 15 Dec").assertExists()
        on("selectOperatives.row.max@x.test.toggle").assertUsable().performClick()
        // Ticked already, with a day to answer: open when the page opens.
        on("selectOperatives.row.ann@x.test").let { rule.onNodeWithTag("selectOperatives.row.ann@x.test.expand", useUnmergedTree = true) }.assertUsable()
        rule.onNodeWithTag("checkDays.row.${clashRow.requestId}.confirm", useUnmergedTree = true).assertUsable()
        assertEquals(listOf("max@x.test"), toggled)
        assertEquals(0, saved)
    }

    /** iOS `toggleSelection`: Save waits for an answer to each clash, so whoever is ticked with one opens at once. */
    @Test fun whoeverIsTickedWithAClashOpensAtOnce() {
        fun people(ticked: Boolean) = picker(selectedAnn = ticked).let { p -> p.copy(rows = p.rows.map { if (it.person.key == ann.key) it.copy(rows = listOf(clashRow)) else it }) }
        var ui by mutableStateOf(people(ticked = false))
        rule.setContent {
            SelectPeopleContent(
                ui, check, "Remove",
                onBack = {}, onSave = {}, onSearch = {}, onFilter = {}, onToggle = { ui = people(ticked = !ui.rows.first().selected) }, onRemove = {}, onDecide = { _, _ -> },
            )
        }
        fun days() = rule.onNodeWithTag("checkDays.row.${clashRow.requestId}", useUnmergedTree = true)
        days().assertDoesNotExist()
        on("selectOperatives.row.ann@x.test.toggle").performClick()
        days().assertExists()
        on("selectOperatives.row.ann@x.test.toggle").performClick()
        days().assertDoesNotExist()
    }

    /** Ticked already, but the bookings are still downloading when the page opens: their days open as soon as they are here, once. */
    @Test fun whoeverIsTickedAlreadyOpensOnceTheBookingsAreHere() {
        fun people(loading: Boolean) = picker(selectedAnn = true).let { p ->
            p.copy(loading = loading, rows = p.rows.map { if (it.person.key == ann.key) it.copy(rows = if (loading) emptyList() else listOf(clashRow)) else it })
        }
        var ui by mutableStateOf(people(loading = true))
        rule.setContent {
            SelectPeopleContent(
                ui, check, "Remove",
                onBack = {}, onSave = {}, onSearch = {}, onFilter = {}, onToggle = {}, onRemove = {}, onDecide = { _, _ -> },
            )
        }
        fun days() = rule.onNodeWithTag("checkDays.row.${clashRow.requestId}", useUnmergedTree = true)
        days().assertDoesNotExist()
        rule.runOnIdle { ui = people(loading = false) }
        days().assertExists()
        // Folded by hand: another download does not open them again.
        on("selectOperatives.row.ann@x.test").let { rule.onNodeWithTag("selectOperatives.row.ann@x.test.expand", useUnmergedTree = true) }.performClick()
        days().assertDoesNotExist()
        rule.runOnIdle { ui = people(loading = true) }
        rule.runOnIdle { ui = people(loading = false) }
        days().assertDoesNotExist()
    }

    /** A name typed in the search while the bookings download leaves out who is ticked: their days open once the list is whole again. */
    @Test fun whoeverIsTickedAlreadyOpensAfterASearchTypedMeanwhile() {
        val whole = picker(selectedAnn = true)
        val searched = whole.copy(search = "max", rows = whole.rows.filter { it.person.key == max.key })
        var ui by mutableStateOf(whole.copy(loading = true, rows = whole.rows.map { it.copy(rows = emptyList()) }))
        rule.setContent {
            SelectPeopleContent(
                ui, check, "Remove",
                onBack = {}, onSave = {}, onSearch = {}, onFilter = {}, onToggle = {}, onRemove = {}, onDecide = { _, _ -> },
            )
        }
        fun days() = rule.onNodeWithTag("checkDays.row.${clashRow.requestId}", useUnmergedTree = true)
        rule.runOnIdle { ui = searched.copy(loading = true) }
        rule.runOnIdle { ui = searched }
        rule.waitForIdle()
        days().assertDoesNotExist()
        rule.runOnIdle { ui = whole }
        days().assertExists()
    }

    /** The iPhone's bar stays: somebody ticked at the end of a long list, and Save is still there. */
    @Test fun saveStaysInSightDownTheListOfPeople() {
        var saved = 0
        rule.setContent {
            Box(Modifier.height(300.dp)) {
                SelectPeopleContent(
                    picker(selectedAnn = true, canSave = true), check, "Remove",
                    onBack = {}, onSave = { saved++ }, onSearch = {}, onFilter = {}, onToggle = {}, onRemove = {}, onDecide = { _, _ -> },
                )
            }
        }
        on("selectOperatives.row.max@x.test.toggle").assertIsDisplayed()
        rule.onNodeWithTag("selectOperatives.save").assertIsDisplayed().performClick()
        assertEquals(1, saved)
    }

    @Test fun selectPeopleUnderEachCondition() {
        rule.showUnderEachCondition(content = {
            SelectPeopleContent(
                picker(selectedAnn = true).copy(trades = listOf(StaffTradeType("Commissioning Engineer", "Commissioning Engineer")), trade = "Commissioning Engineer"), check, "Remove",
                onBack = {}, onSave = {}, onSearch = {}, onFilter = {}, onToggle = {}, onRemove = {}, onDecide = { _, _ -> },
            )
        }) { condition ->
            on("selectOperatives.search").assertUsable()
            on("selectOperatives.trade").assertUsable()
            on("selectOperatives.filter.ANNUAL_LEAVE").assertUsable()
            on("selectOperatives.row.ann@x.test.toggle").assertUsable()
            on("selectOperatives.row.max@x.test.toggle").assertUsable()
            rule.assertTextsNotCut("selectOperatives.page")
            if (condition.dark) on("selectOperatives.row.max@x.test").let { rule.textOf("selectOperatives.row.max@x.test") }.assertStandsOutInDark()
        }
    }

    /** Known issue #1410. */
    @Test fun peopleThatWereNotReadAreNotNoMatchingPeople() {
        rule.setContent {
            WithSignal(online = false) {
                SelectPeopleContent(
                    picker(selectedAnn = false, rows = false).copy(unread = NotRead.WAITING), check, "Remove",
                    onBack = {}, onSave = {}, onSearch = {}, onFilter = {}, onToggle = {}, onRemove = {}, onDecide = { _, _ -> },
                )
            }
        }
        on("selectOperatives.notRead").assertExists()
        rule.onNodeWithTag("selectOperatives.empty").assertDoesNotExist()
    }

    @Test fun noMatchingPeopleUnderEachCondition() {
        rule.showUnderEachCondition(content = {
            SelectPeopleContent(
                picker(selectedAnn = false, rows = false), check, "Remove",
                onBack = {}, onSave = {}, onSearch = {}, onFilter = {}, onToggle = {}, onRemove = {}, onDecide = { _, _ -> },
            )
        }) { condition ->
            on("selectOperatives.empty").assertUsable()
            rule.onNodeWithTag("selectOperatives.empty.icon", useUnmergedTree = true).assertExists()
            rule.onNodeWithText("No matching people").assertExists()
            rule.assertTextsNotCut("selectOperatives.page")
            if (condition.dark) on("selectOperatives.empty").let { rule.textOf("selectOperatives.empty") }.assertStandsOutInDark()
        }
    }

    /** Known issue #792: a month with no answer has a Try again. */
    @Test fun aMonthWithNoAnswerHasATryAgain() {
        var asks = 0
        rule.setContent { CompositionLocalProvider(LocalAskAgain provides { asks++ }) { ScheduleBookingContent(ready().copy(month = null), ScheduleBookingActions()) } }
        on("scheduleOperative.calendar.retry").performClick()
        assertEquals(1, asks)
    }

    /** The list answers a moment after each letter: until then what was typed stays. */
    @Test fun lettersTypedBeforeThePeopleAnswerAreKept() {
        val heard = mutableListOf<String>()
        rule.setContent {
            SelectPeopleContent(
                picker(selectedAnn = false), check, "Remove",
                onBack = {}, onSave = {}, onSearch = { heard += it }, onFilter = {}, onToggle = {}, onRemove = {}, onDecide = { _, _ -> },
            )
        }
        on("selectOperatives.search").performTextInput("An")
        on("selectOperatives.search").performTextInput("n")
        rule.waitForIdle()
        assertEquals("Ann", heard.last())
    }
}
