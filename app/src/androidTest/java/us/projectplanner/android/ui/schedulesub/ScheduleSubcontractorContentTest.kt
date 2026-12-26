package us.projectplanner.android.ui.schedulesub

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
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
import androidx.compose.ui.unit.dp
import us.projectplanner.android.ui.assertFamilyTile
import us.projectplanner.android.ui.components.LocalAskAgain
import us.projectplanner.android.ui.theme.PPFamily
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.rulebook.ScheduleQuickSelectOption
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.booking.TimeField
import us.projectplanner.android.ui.dates.PickerDay
import us.projectplanner.android.ui.dates.PickerMonth
import us.projectplanner.android.ui.dates.PickerWeekday
import us.projectplanner.android.ui.offline.WithSignal
import us.projectplanner.android.ui.schedulewizard.QuickChips
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.textOf

/**
 * Schedule subcontractor's screen (slice S8; iOS ScheduleSubcontractorView), hosted with hand-made content standing in
 * for the rulebook's answers (1.124.0 pack: the quick-select labels, day labels, slots, online-only words). Checked
 * under every phone condition: large text, dark mode, a small phone.
 */
@RunWith(AndroidJUnit4::class)
class ScheduleSubcontractorContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun on(tag: String): SemanticsNodeInteraction {
        rule.onNodeWithTag("scheduleSubcontractor.page").performScrollToNode(hasTestTag(tag))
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

    private val acme = SubFirmUi("F1", "Acme Roofing", "Roofer", "AR", 1, selected = false)
    private val volt = SubFirmUi("F2", "Volt Electrical Services Limited", "Electrician", "VE", 3, selected = false)

    private fun ready(
        firms: List<SubFirmUi> = listOf(acme, volt),
        firmName: String? = null,
        days: List<SubDayUi> = emptyList(),
        blocked: SubBlocked? = SubBlocked.NoFirm,
        noFirms: Boolean = false,
        chips: QuickChips = QuickChips.READY,
        summary: SubSlotSummary = SubSlotSummary.NONE,
        general: Boolean = true,
        people: List<SubPersonUi> = emptyList(),
    ) = ScheduleSubcontractorUi.Ready(
        jobNumber = "C1",
        siteName = "One Riverside Walk",
        clientName = "Bloggs Developments",
        address = "1 Riverside Walk, Leeds",
        smallWorks = false,
        search = "",
        trades = listOf("Electrician", "Roofer"),
        trade = null,
        noFirms = noFirms,
        firms = firms,
        firmName = firmName,
        general = general,
        people = people,
        todayKey = "2026-12-14",
        month = december,
        selectedDays = days.map { it.dayKey },
        quickOptions = quick,
        quickActive = null,
        quickChips = chips,
        days = days,
        slotSummary = summary,
        blocked = blocked,
        saving = blocked == SubBlocked.Saving,
        offline = false,
    )

    private val monday = SubDayUi("2026-12-14", "Mon 14 Dec", listOf("FULL DAY", "CUSTOM"), "FULL DAY")
    private val saturday = SubDayUi("2026-12-19", "Sat 19 Dec", listOf("CUSTOM"), "CUSTOM")

    @Test fun nothingChosenAsksForAFirm() {
        val tapped = mutableListOf<String>()
        rule.setContent { ScheduleSubcontractorContent(ready(), ScheduleSubcontractorActions(onFirm = { tapped += it }, onTrade = { tapped += "trade:$it" })) }
        rule.onNodeWithTag("scheduleSubcontractor.jobNumber").assertTextEquals("C1")
        on("scheduleSubcontractor.searchSubContractors").assertExists()
        on("scheduleSubcontractor.row.F1").assertUsable().performClick()
        on("scheduleSubcontractor.trade.all").assertUsable()
        rule.onNodeWithTag("scheduleSubcontractor.general").assertDoesNotExist()
        rule.onNodeWithTag("scheduleSubcontractor.booking").assertIsNotEnabled().assertTextEquals("Choose a subcontractor to confirm")
        // No day yet: the chip names no slot.
        rule.onNodeWithTag("scheduleSubcontractor.summary").assertTextEquals("No sub contractor selected")
        assertEquals(listOf("F1"), tapped)
    }

    /** iOS `PPJobHeaderBlock` (PPBookingComponents.swift:651–658): a green building, or an amber hammer for small works. */
    @Test fun theJobAtTheTopHasItsIcon() {
        var job by mutableStateOf(ready())
        rule.setContent { ScheduleSubcontractorContent(job, ScheduleSubcontractorActions()) }
        rule.assertFamilyTile("scheduleSubcontractor.jobHeader", PPFamily.Sites, 44.dp)
        rule.runOnIdle { job = ready().copy(smallWorks = true) }
        rule.assertFamilyTile("scheduleSubcontractor.jobHeader", PPFamily.Trade, 44.dp)
    }

    /** Known issue #1410: "No sub contractors available. Add one first." was said of a list this phone never read. */
    @Test fun firmsThatWereNotReadAreNotNone() {
        val ui = ready(firms = emptyList(), noFirms = true).copy(firmsUnread = NotRead.WAITING)
        rule.setContent { WithSignal(online = false) { ScheduleSubcontractorContent(ui, ScheduleSubcontractorActions()) } }
        on("scheduleSubcontractor.notRead").assertExists()
        rule.onNodeWithTag("scheduleSubcontractor.none").assertDoesNotExist()
    }

    @Test fun noFirmsSaysAddOneFirst() {
        rule.setContent { ScheduleSubcontractorContent(ready(firms = emptyList(), noFirms = true), ScheduleSubcontractorActions()) }
        on("scheduleSubcontractor.none").assertExists()
        rule.onNodeWithText("No sub contractors available. Add one first.").assertExists()
    }

    @Test fun aFirmChosenShowsGeneralAttendanceAndTheDays() {
        val tapped = mutableListOf<String>()
        rule.setContent {
            ScheduleSubcontractorContent(
                ready(firms = listOf(acme.copy(selected = true), volt), firmName = "Acme Roofing", days = listOf(monday), blocked = null, summary = SubSlotSummary.FULL_DAY),
                ScheduleSubcontractorActions(
                    onSlot = { day, slot -> tapped += "$day:$slot" },
                    onRemoveDay = { tapped += "remove:$it" },
                    onDay = { tapped += "day:$it" },
                    onConfirm = { tapped += "confirm" },
                ),
            )
        }
        // Firm-wide until the booker turns it off: nobody to tick yet.
        on("scheduleSubcontractor.general").assertIsOn().assertIsEnabled()
        rule.onNodeWithTag("scheduleSubcontractor.row.c1.checkmarkSquareFill").assertDoesNotExist()
        rule.onNodeWithText("Acme Roofing (General)").assertExists()
        on("scheduleSubcontractor.date.2026-12-14.slot.FULL_DAY").assertUsable().assertIsSelected()
        on("scheduleSubcontractor.date.2026-12-14.slot.CUSTOM").assertUsable().performClick()
        on("scheduleSubcontractor.date.2026-12-14.clear").assertUsable().performClick()
        on("scheduleSubcontractor.day.2026-12-15").assertUsable().performClick()
        rule.onNodeWithTag("scheduleSubcontractor.dayCount").assertTextEquals("1 day")
        rule.onNodeWithTag("scheduleSubcontractor.booking").assertIsEnabled().assertTextEquals("Confirm booking").performClick()
        assertEquals(listOf("2026-12-14:CUSTOM", "remove:2026-12-14", "day:2026-12-15", "confirm"), tapped)
    }

    private val steeles = listOf(
        SubPersonUi("c1", "Sam Steele", "Installer", picked = true),
        SubPersonUi("c2", "Annabelle Steele-Henderson", "Fire alarms", picked = false),
    )

    @Test fun generalOffShowsTheFirmsPeopleToTick() {
        val tapped = mutableListOf<String>()
        rule.setContent {
            ScheduleSubcontractorContent(
                ready(firmName = "Acme Roofing", days = listOf(monday), blocked = null, general = false, people = steeles),
                ScheduleSubcontractorActions(onGeneral = { tapped += "general:$it" }, onPerson = { tapped += it }),
            )
        }
        on("scheduleSubcontractor.general").assertUsable().assertIsOff().performClick()
        on("scheduleSubcontractor.row.c1.checkmarkSquareFill").assertUsable().assertIsOn().performClick()
        on("scheduleSubcontractor.row.c2.checkmarkSquareFill").assertUsable().assertIsOff().performClick()
        rule.onNodeWithText("Fire alarms", useUnmergedTree = true).assertExists()
        assertEquals(listOf("general:true", "c1", "c2"), tapped)
    }

    @Test fun whileSavingNothingCanBeTicked() {
        val tapped = mutableListOf<String>()
        rule.setContent {
            ScheduleSubcontractorContent(
                ready(firmName = "Acme Roofing", days = listOf(monday), blocked = SubBlocked.Saving, general = false, people = steeles),
                ScheduleSubcontractorActions(onGeneral = { tapped += "general" }, onPerson = { tapped += it }),
            )
        }
        on("scheduleSubcontractor.general").assertIsNotEnabled()
        on("scheduleSubcontractor.row.c1.checkmarkSquareFill").assertIsNotEnabled()
        assertEquals(emptyList<String>(), tapped)
    }

    @Test fun aWeekendDayOffersCustomOnly() {
        rule.setContent {
            ScheduleSubcontractorContent(
                ready(firmName = "Acme Roofing", days = listOf(saturday), blocked = null, summary = SubSlotSummary.CUSTOM),
                ScheduleSubcontractorActions(),
            )
        }
        on("scheduleSubcontractor.date.2026-12-19.slot.CUSTOM").assertIsSelected()
        rule.onNodeWithTag("scheduleSubcontractor.date.2026-12-19.slot.FULL_DAY").assertDoesNotExist()
        rule.onNodeWithTag("scheduleSubcontractor.summary").assertTextEquals("Acme Roofing · Custom hours")
    }

    /** A Custom day's start and finish (P220): a tile opens its wheel, a wheel row gives the new time, 24:00 only when offered. */
    @Test fun aCustomDaysTimesAreSetOnBookLaboursTilesAndWheels() {
        val told = mutableListOf<String>()
        var times by mutableStateOf(SubDayTimesUi("08:00", "13:00", 8 * 60, 13 * 60))
        val day = "2026-12-19"
        rule.setContent {
            ScheduleSubcontractorContent(
                ready(firmName = "Acme Roofing", days = listOf(monday, saturday.copy(times = times)), blocked = times.error?.let(SubBlocked::Times), summary = SubSlotSummary.MIXED),
                ScheduleSubcontractorActions(
                    onTimeField = { key, field -> told += "$key $field" }, onStart = { key, m -> told += "$key start $m" }, onEnd = { key, m -> told += "$key end $m" },
                ),
            )
        }
        rule.onNodeWithTag("scheduleSubcontractor.date.2026-12-14.start").assertDoesNotExist()
        on("scheduleSubcontractor.date.$day.start").assertUsable().assertTextContains("08:00").performClick()
        on("scheduleSubcontractor.date.$day.end").assertUsable().assertTextContains("13:00").performClick()
        assertEquals(listOf("$day START", "$day END"), told)
        told.clear()
        times = times.copy(openField = TimeField.START)
        on("bookingEditor.$day.start.minute.45").assertUsable().performClick()
        rule.onNodeWithTag("bookingEditor.$day.start.hour.24").assertDoesNotExist()
        times = times.copy(openField = TimeField.END, midnightFinish = true)
        on("bookingEditor.$day.end.hour.12").assertUsable().performClick()
        on("bookingEditor.$day.end.hour.24").assertUsable().performClick()
        assertEquals(listOf("$day start ${8 * 60 + 45}", "$day end ${12 * 60}", "$day end ${24 * 60}"), told)
        times = times.copy(openField = null, end = "07:00", endMinutes = 7 * 60, error = "Choose an end time after the start time.")
        on("scheduleSubcontractor.date.$day.timesError").assertTextEquals("Choose an end time after the start time.")
        rule.onNodeWithTag("scheduleSubcontractor.booking").assertIsNotEnabled().assertTextEquals("Choose an end time after the start time.")
    }

    @Test fun offlineConfirmIsGreyedWithTheRulebooksWords() {
        rule.setContent {
            ScheduleSubcontractorContent(
                ready(firmName = "Acme Roofing", days = listOf(monday), blocked = SubBlocked.OnlineOnly("Connect to the internet to change this")),
                ScheduleSubcontractorActions(),
            )
        }
        rule.onNodeWithTag("scheduleSubcontractor.booking").assertIsNotEnabled().assertTextEquals("Connect to the internet to change this")
    }

    @Test fun noDatesSaysSo() {
        rule.setContent { ScheduleSubcontractorContent(ready(firmName = "Acme Roofing", blocked = SubBlocked.NoDates), ScheduleSubcontractorActions()) }
        rule.onNodeWithTag("scheduleSubcontractor.booking").assertIsNotEnabled().assertTextEquals("Choose dates to confirm")
    }

    @Test fun theQuickChipsWaitForTheBankHolidays() {
        val tapped = mutableListOf<Int>()
        rule.setContent { ScheduleSubcontractorContent(ready(chips = QuickChips.LOADING), ScheduleSubcontractorActions(onQuick = { tapped += it })) }
        on("scheduleSubcontractor.quickWaiting").assertUsable()
        on("scheduleSubcontractor.quick.next3").performClick()
        assertEquals(emptyList<Int>(), tapped)
    }

    @Test fun theQuickChipsPickDaysOnceReady() {
        val tapped = mutableListOf<Int>()
        rule.setContent { ScheduleSubcontractorContent(ready(), ScheduleSubcontractorActions(onQuick = { tapped += it })) }
        on("scheduleSubcontractor.quick.next5").assertUsable().performClick()
        assertEquals(listOf(5), tapped)
    }

    @Test fun theRulesMissingSaySo() {
        rule.setContent { ScheduleSubcontractorContent(ScheduleSubcontractorUi.RulesUnavailable, ScheduleSubcontractorActions()) }
        rule.onNodeWithText("Couldn't load the rules — try again", substring = true).assertExists()
        rule.onNodeWithTag("scheduleSubcontractor.booking").assertDoesNotExist()
    }

    @Test fun underEachCondition() {
        rule.showUnderEachCondition(content = {
            ScheduleSubcontractorContent(
                ready(firms = listOf(acme, volt.copy(selected = true)), firmName = volt.name, days = listOf(monday, saturday.copy(dayKey = "2026-12-15", label = "Tue 15 Dec", times = SubDayTimesUi("07:30", "16:00", 7 * 60 + 30, 16 * 60))), blocked = null, summary = SubSlotSummary.MIXED, general = false, people = steeles),
                ScheduleSubcontractorActions(),
            )
        }) { condition ->
            on("scheduleSubcontractor.row.F2").assertUsable()
            on("scheduleSubcontractor.general").assertUsable()
            on("scheduleSubcontractor.row.c1.checkmarkSquareFill").assertUsable()
            on("scheduleSubcontractor.row.c2.checkmarkSquareFill").assertUsable()
            rule.assertTextsNotCut("scheduleSubcontractor.attending")
            on("scheduleSubcontractor.day.2026-12-14").assertUsable()
            on("scheduleSubcontractor.date.2026-12-14.slot.CUSTOM").assertUsable()
            on("scheduleSubcontractor.date.2026-12-15.clear").assertUsable()
            on("scheduleSubcontractor.date.2026-12-15.start").assertUsable()
            on("scheduleSubcontractor.date.2026-12-15.end").assertUsable()
            rule.onNodeWithTag("scheduleSubcontractor.booking").assertUsable()
            rule.assertTextsNotCut("scheduleSubcontractor.page")
            rule.assertTextsNotCut("scheduleSubcontractor.footer")
            if (condition.dark) rule.textOf("scheduleSubcontractor.summary").assertStandsOutInDark()
        }
    }

    /** Known issue #792: a month with no answer has a Try again. */
    @Test fun aMonthWithNoAnswerHasATryAgain() {
        var asks = 0
        rule.setContent { CompositionLocalProvider(LocalAskAgain provides { asks++ }) { ScheduleSubcontractorContent(ready().copy(month = null), ScheduleSubcontractorActions()) } }
        on("scheduleSubcontractor.calendar.retry").performClick()
        assertEquals(1, asks)
    }

    /** The list answers a moment after each letter: until then what was typed stays. */
    @Test fun lettersTypedBeforeTheFirmsAnswerAreKept() {
        val heard = mutableListOf<String>()
        rule.setContent { ScheduleSubcontractorContent(ready(), ScheduleSubcontractorActions(onSearch = { heard += it })) }
        on("scheduleSubcontractor.searchSubContractors").performTextInput("Vo")
        on("scheduleSubcontractor.searchSubContractors").performTextInput("lt")
        rule.waitForIdle()
        assertEquals("Volt", heard.last())
    }

    /** 1.192.0: a save nobody knows about yet is only the rulebook's sentence, with no "Success" and no "not saved" over it. */
    @Test fun aSaveNotKnownYetSaysOnlyThat() {
        val words = "It is not known yet whether this booking was saved. Check your connection, then confirm it again: the same booking is never made twice."
        var done = 0
        rule.showUnderEachCondition(content = { SubAlertHost(SubAlert.NotKnown(words)) { done++ } }) { _ ->
            rule.onNodeWithText(words).assertIsDisplayed()
            val texts = rule.onAllNodes(hasAnyAncestor(hasTestTag("scheduleSubcontractor.alert")) and hasText("", substring = true), useUnmergedTree = true)
            assertEquals("the sentence and OK, no title", 2, texts.fetchSemanticsNodes().size)
        }
        rule.onNodeWithTag("scheduleSubcontractor.ok").assertUsable().performClick()
        assertEquals(1, done)
    }
}
