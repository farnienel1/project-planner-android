package us.projectplanner.android.ui.leave

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.ui.PhoneCondition
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextMatchesIosLimit
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.components.LocalAskAgain
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.textOf
import us.projectplanner.android.data.LeaveDayColours
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.ui.offline.WithSignal

/** A Team person's leave calendar (A63) and the Annual leave report (A64), read only, from plain UI state. */
@RunWith(AndroidJUnit4::class)
class PersonLeaveContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val days = (1..31).map { d ->
        val key = "2026-12-%02d".format(d)
        LeaveDayCell(
            key, d, if (d == 11) "approvedFull" else if (d == 18) "pendingHalf" else "none", isToday = d == 8, isWeekend = d % 7 in setOf(5, 6),
            colours = LeaveDayColours(if (d == 11) "approvedFull" else if (d == 18) "pending" else if (d % 7 in setOf(5, 6)) "weekend" else "none", "selected"),
        )
    }

    private fun person(canOpenReport: Boolean = true, records: List<LeaveListRow> = listOf(LeaveListRow("h1", "11 Dec 2026 – 15 Dec 2026", "Full day · 3 days", "approved", "Approved", "green"))) =
        PageState.Ready(
            PersonLeavePage.Shown(
                "ollie", "Ollie Op", "Operative · ollie@example.test", canOpenReport, "December 2026", 1, days,
                booked = LeaveListUi("Booked annual leave", "No booked annual leave.", if (records.isEmpty()) emptyList() else listOf(coming)),
                pending = LeaveListUi("Pending requests", "No pending requests.", if (records.isEmpty()) emptyList() else listOf(asked)),
                upcoming = LeaveListUi("Upcoming booked annual leave", "No upcoming approved leave for this person.", if (records.isEmpty()) emptyList() else listOf(coming)),
                records = records, trade = "Electrician",
            ),
        )

    /** `leavePersonPageLists`' rows for these records (the iPhone's status words). */
    private val coming = LeaveListRow("h1", "Fri 11 Dec – Tue 15 Dec · 3 days", "Full day", "approved", "Approved", "green")
    private val asked = LeaveListRow("h2", "Fri 18 Dec · AM", "AM", "pending", "Pending approval", "amber")

    private val months = mutableListOf<Int>()
    private val reports = mutableListOf<String>()
    private val years = mutableListOf<String>()

    private fun show(ui: PageState<PersonLeavePage>) =
        rule.setContent { PersonLeaveContent(ui, onBack = {}, onMonth = { months += it }, onReport = { reports += it }) }

    private fun showReport(ui: PageState<LeaveReportPage>) = rule.setContent { LeaveReportContent(ui, onBack = {}, onYear = { years += it }) }

    // MARK: The balance hero (A63, iOS `AnnualLeaveBalanceHero` with "Awaiting approval")

    private fun withBalance(balance: BalanceUi?) = PageState.Ready(person().value.copy(balance = balance))

    private val hero = BalanceHero(
        yearLabel = "Jan 2026 – Dec 2026", hasAllowance = true, headline = "23.5", over = false, taken = "3", pending = "0.5",
        allowance = "27", carried = null, adjusted = "+2 days", notes = listOf("Pro rata: the allowance counts only from part of this leave year."),
    )

    @Test fun thePersonsBalanceHero() {
        show(withBalance(BalanceUi.Shown(hero)))
        rule.onNodeWithTag("personLeave.balance").assertIsDisplayed()
        rule.onNodeWithTag("personLeave.balance.year").assertIsDisplayed()
        rule.onNodeWithText("23.5").assertIsDisplayed()
        rule.onNodeWithText("days left").assertIsDisplayed()
        // The person page's caption, as iOS `pendingCaption: "Awaiting approval"` (My leave says "Yours awaiting").
        // (the leave row further down says "Awaiting approval" too, so only the balance card is asked).
        rule.onNode(hasText("Awaiting approval") and hasAnyAncestor(hasTestTag("personLeave.balance")), useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("Yours awaiting").assertDoesNotExist()
        // The Allowance tile has this year's adjustments in it, as iOS `entitlementDays` (P676), and the line says so.
        rule.onNode(hasText("27") and hasAnyAncestor(hasTestTag("personLeave.balance.allowance")), useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("Includes +2 days adjusted this leave year").assertIsDisplayed()
        rule.onNodeWithText("Pro rata: the allowance counts only from part of this leave year.").assertIsDisplayed()
        // The hero sits above the calendar, as iOS, with the booked and pending lists between them.
        rule.onNodeWithTag("personLeave.page").performScrollToNode(hasTestTag("personLeave.day.2026-12-11"))
        rule.onNodeWithTag("personLeave.day.2026-12-11").assertExists()
    }

    /** iOS `AnnualLeaveAdjustmentsCard(showAuthor: true)`: under the hero, each row with its day and who made it. */
    @Test fun theAdjustmentsCardUnderTheHero() {
        // The rulebook's answer as `annualLeaveAdjustmentsCard` gives it ("No reason given", "Saving…" are its words).
        val card = AdjustmentsCardUi(
            title = "Adjustments this leave year",
            notCountedNote = null,
            rows = listOf(
                AdjustmentRowUi("adj-1", "Long service", "+2 days", takesOff = false, caption = "24 Nov 2025 · by Ada Admin"),
                AdjustmentRowUi("adj-2", "No reason given", "−0.5 day", takesOff = true, caption = "Saving… · by Someone"),
            ),
        )
        show(withBalance(BalanceUi.Shown(hero, card)))
        rule.onNodeWithTag("personLeave.page").performScrollToNode(hasTestTag("personLeave.adjustment.adj-2"))
        rule.onNodeWithTag("personLeave.adjustments").assertIsDisplayed()
        rule.onNodeWithText("Adjustments this leave year").assertIsDisplayed()
        rule.onNodeWithTag("personLeave.adjustments.notCounted").assertDoesNotExist()
        rule.onNodeWithTag("personLeave.adjustment.adj-1").assertTextContains("Long service").assertTextContains("24 Nov 2025 · by Ada Admin").assertTextContains("+2 days")
        // No reason: the rule's "No reason given"; no creation time: "Saving…".
        rule.onNodeWithTag("personLeave.adjustment.adj-2").assertTextContains("No reason given").assertTextContains("Saving… · by Someone").assertTextContains("−0.5 day")
    }

    /** No paid allowance: the rows stay, with iOS's "not counted" line. No card when there is nothing to list. */
    @Test fun theAdjustmentsCardWithoutAnAllowanceAndWithoutRows() {
        val card = AdjustmentsCardUi("Adjustments this leave year", "Kept, but not counted while there is no paid allowance.", listOf(AdjustmentRowUi("adj-1", "Long service", "+2 days", false, "24 Nov 2025 · by Ada Admin")))
        var current by androidx.compose.runtime.mutableStateOf<BalanceUi?>(BalanceUi.Shown(hero.copy(hasAllowance = false, adjusted = null), card))
        rule.setContent { PersonLeaveContent(withBalance(current), onBack = {}, onMonth = {}, onReport = {}) }
        rule.onNodeWithTag("personLeave.page").performScrollToNode(hasTestTag("personLeave.adjustments"))
        rule.onNodeWithText("Kept, but not counted while there is no paid allowance.").assertIsDisplayed()
        current = BalanceUi.Shown(hero)
        rule.waitForIdle()
        rule.onNodeWithTag("personLeave.adjustments").assertDoesNotExist()
    }

    @Test fun noAllowanceShowsDaysTaken() {
        show(withBalance(BalanceUi.Shown(hero.copy(hasAllowance = false, headline = "3", adjusted = null, notes = listOf("No paid allowance this leave year. The count resets at the end of the company leave year.")))))
        rule.onNodeWithText("Days taken this leave year").assertIsDisplayed()
        rule.onNodeWithText("No paid allowance this leave year. The count resets at the end of the company leave year.").assertIsDisplayed()
    }

    /** `MEMBER_DETAILS_NOT_LOADED_MESSAGE`. */
    private val detailsNotLoaded = "This person's details here could not be loaded. Check your connection and try again."

    @Test fun theReportHasNoDaysWithoutTheirSettingsHere() {
        showReport(PageState.Ready(LeaveReportPage.DetailsNotRead(detailsNotLoaded)))
        rule.onNodeWithText(detailsNotLoaded).assertIsDisplayed()
        rule.onNodeWithTag("leaveReport.total").assertDoesNotExist()
    }

    /** Why no balance: each reason in the person page's words; no answer from the engine says "Couldn't load the rules". */
    @Test fun whyThereIsNoBalance() {
        val cases = listOf(
            BalanceUi.RulesUnavailable to ("personLeave.balance.rulesUnavailable" to "Couldn't load the rules — try again"),
            BalanceUi.AdjustmentsFailed to ("personLeave.balance.adjustmentsFailed" to "Could not load the leave adjustments, so the balance is not shown. Try again."),
            BalanceUi.HolidaysMissing to ("personLeave.balance.holidaysMissing" to "Bank holidays could not be loaded, so the balance is not shown. Check your connection and try again."),
            // Of somebody whose own company is another one: their leave settings here were not read (1.195.0).
            BalanceUi.DetailsNotRead(detailsNotLoaded) to ("personLeave.balance.detailsNotRead" to detailsNotLoaded),
        )
        var current by androidx.compose.runtime.mutableStateOf<BalanceUi?>(cases.first().first)
        rule.setContent { PersonLeaveContent(withBalance(current), onBack = {}, onMonth = {}, onReport = {}) }
        for ((balance, expected) in cases) {
            current = balance
            rule.waitForIdle()
            rule.onNodeWithTag(expected.first).assertIsDisplayed()
            rule.onNodeWithText(expected.second).assertIsDisplayed()
            rule.onNodeWithTag("personLeave.balance").assertDoesNotExist()
        }
    }

    @Test fun theBalanceLoadsWithoutHoldingThePage() {
        show(withBalance(BalanceUi.Loading))
        rule.onNodeWithTag("personLeave.balance.loading").assertIsDisplayed()
        rule.onNodeWithText("December 2026").assertIsDisplayed()
    }

    @Test fun thePersonsCalendarAndRecords() {
        show(person())
        // iOS: the name in the bar (OperativeAnnualLeaveViews.swift:729) and again as the page's title (:1097).
        rule.onNodeWithTag("personLeave.title").assertIsDisplayed().assertTextEquals("Ollie Op")
        rule.onNodeWithTag("personLeave.heading").assertIsDisplayed().assertTextEquals("Ollie Op")
        rule.onNodeWithText("Operative · ollie@example.test").assertIsDisplayed()
        rule.onNodeWithText("Electrician").assertIsDisplayed()
        rule.onNodeWithText("December 2026").assertIsDisplayed()
        rule.onNodeWithTag("personLeave.day.2026-12-11").assertExists()
        rule.onNodeWithTag("personLeave.page").performScrollToNode(hasTestTag("personLeave.record.h1"))
        rule.onNodeWithTag("personLeave.record.h1.title").assertTextEquals("11 Dec 2026 – 15 Dec 2026")
        rule.onNodeWithTag("personLeave.record.h1.slot").assertTextEquals("Full day · 3 days")
        rule.onNodeWithTag("personLeave.record.h1.status").assertTextEquals("Approved")
    }

    /** iOS `bookedLeaveCard` and `pendingLeaveCard` above the calendar and the upcoming list under it, in the rulebook's words. */
    @Test fun thePersonsPendingAndUpcomingLeave() {
        show(person())
        rule.onNodeWithTag("personLeave.page").performScrollToNode(hasText("Booked annual leave"))
        rule.onNodeWithText("Booked annual leave").assertIsDisplayed()
        scrollTo("personLeave.booked.h1")
        rule.onNodeWithTag("personLeave.booked.h1.title").assertTextEquals("Fri 11 Dec – Tue 15 Dec · 3 days")
        rule.onNodeWithTag("personLeave.booked.h1.remove").assertDoesNotExist()
        rule.onNodeWithTag("personLeave.page").performScrollToNode(hasText("Pending requests"))
        rule.onNodeWithText("Pending requests").assertIsDisplayed()
        scrollTo("personLeave.request.h2")
        rule.onNodeWithTag("personLeave.request.h2.title").assertTextEquals("Fri 18 Dec · AM")
        rule.onNodeWithTag("personLeave.request.h2.slot").assertTextEquals("AM")
        // Known issue #483: a plain line, as the iPhone's; the list's title says it is waiting.
        rule.onNodeWithTag("personLeave.request.h2.status").assertDoesNotExist()
        rule.onNodeWithTag("personLeave.booked.h1.status").assertDoesNotExist()
        rule.onNodeWithTag("personLeave.page").performScrollToNode(hasText("Upcoming booked annual leave"))
        rule.onNodeWithText("Upcoming booked annual leave").assertIsDisplayed()
        scrollTo("personLeave.upcoming.h1")
        rule.onNodeWithTag("personLeave.upcoming.h1.title").assertTextEquals("Fri 11 Dec – Tue 15 Dec · 3 days")
    }

    /** iOS `leaveListCard`: a cancellation waiting is told by its status word; the line for the person who asked is My leave's. */
    @Test fun aWaitingCancellationHasNoLineForThePersonWhoAsked() {
        val waiting = LeaveListRow("h3", "Wed 30 Dec", "PM", "cancelling", "Cancellation requested", "green")
        show(PageState.Ready(person().value.let { it.copy(booked = it.booked.copy(rows = listOf(waiting))) }))
        scrollTo("personLeave.booked.h3")
        rule.onNodeWithTag("personLeave.booked.h3.status").assertTextEquals("Cancellation requested")
        rule.onNodeWithTag("personLeave.booked.h3.cancellationWaiting").assertDoesNotExist()
    }

    @Test fun nothingPendingOrUpcomingSaysSo() {
        show(person(records = emptyList()))
        scrollTo("personLeave.requests.empty")
        rule.onNodeWithText("No pending requests.").assertIsDisplayed()
        scrollTo("personLeave.booked.empty")
        rule.onNodeWithText("No booked annual leave.").assertIsDisplayed()
        scrollTo("personLeave.upcoming.empty")
        rule.onNodeWithText("No upcoming approved leave for this person.").assertIsDisplayed()
    }

    @Test fun theMonthButtonsMoveTheMonth() {
        show(person())
        rule.onNodeWithTag("personLeave.month.next").performClick()
        rule.onNodeWithTag("personLeave.month.previous").performClick()
        assertEquals(listOf(1, -1), months)
    }

    @Test fun anAccountOpensTheReport() {
        show(person())
        rule.onNodeWithTag("personLeave.page").performScrollToNode(hasTestTag("personLeave.report"))
        rule.onNodeWithTag("personLeave.report").performClick()
        assertEquals(listOf("ollie"), reports)
    }

    @Test fun aCatalogueOperativeHasNoReport() {
        show(person(canOpenReport = false, records = emptyList()))
        rule.onNodeWithTag("personLeave.page").performScrollToNode(hasTestTag("personLeave.records.empty"))
        rule.onNodeWithTag("personLeave.report").assertDoesNotExist()
    }

    /** Known issue #95: the region's bank holidays are marked; when some could not be loaded the page works without them and says nothing. */
    @Test fun theBankHolidaysOnThePersonsCalendar() {
        // The day's colour is the rulebook's (`leaveCalendarDayColour`, "bankHoliday"), and the violet dot goes with it.
        val withHoliday = days.map { if (it.dayKey == "2026-12-25") it.copy(bankHoliday = "Christmas Day", colours = LeaveDayColours("bankHoliday", "selected")) else it }
        val shown = person().value
        show(PageState.Ready(shown.copy(days = withHoliday)))
        rule.onNodeWithTag("personLeave.page").performScrollToNode(hasTestTag("personLeave.day.2026-12-25"))
        rule.onNodeWithTag("personLeave.day.2026-12-25.bankHoliday", useUnmergedTree = true).assertExists()
    }

    /** Q149, as the website and the iPhone: the page works, and says nothing between the calendar and the lists. */
    @Test fun missingBankHolidaysOnThePersonsCalendarLeaveThePageUsable() {
        val shown = person().value
        show(PageState.Ready(shown.copy(holidaysMissing = true)))
        for (tag in listOf("personLeave.day.2026-12-25", "personLeave.upcoming.h1", "personLeave.record.h1")) {
            rule.onNodeWithTag("personLeave.page").performScrollToNode(hasTestTag(tag))
            rule.onNodeWithText("Bank holidays could not be loaded", substring = true).assertDoesNotExist()
        }
        rule.onNodeWithTag("personLeave.page").performScrollToNode(hasTestTag("personLeave.report"))
        rule.onNodeWithTag("personLeave.report").performClick()
        assertEquals(1, reports.size)
    }

    @Test fun someoneOffTheTeamIsNotShown() {
        show(PageState.Ready(PersonLeavePage.NotOnTeam))
        rule.onNodeWithTag("personLeave.notOnTeam").assertIsDisplayed()
        rule.onNodeWithTag("personLeave.calendar").assertDoesNotExist()
    }

    @Test fun noRulesSaysSo() {
        show(PageState.RulesUnavailable)
        rule.onNodeWithText("Couldn't load the rules — try again").assertIsDisplayed()
    }

    // MARK: Annual leave report

    private val y2026 = ReportYear("2026-01-01", "2026")
    private val y2025 = ReportYear("2025-01-01", "2025")

    private fun report(rows: List<ReportRow> = listOf(ReportRow("h1", "11 Dec 2026 – 15 Dec 2026", "3 days")), total: String = "3 days") =
        PageState.Ready(LeaveReportPage.Shown("Ollie Op", "ollie@example.test", listOf(y2026, y2025), y2026, total, rows))

    @Test fun theReportShowsTheYearsTotalAndRows() {
        showReport(report())
        // iOS: the page's name in the bar, then the person and their email over the years.
        rule.onNodeWithTag("leaveReport.title").assertTextEquals("Annual leave report")
        rule.onNodeWithTag("leaveReport.heading").assertTextEquals("Ollie Op")
        rule.onNodeWithTag("leaveReport.headingNote").assertTextEquals("ollie@example.test")
        rule.onNodeWithTag("leaveReport.year.2026").assertIsDisplayed()
        rule.onNodeWithText("3 days approved in 2026").assertIsDisplayed()
        rule.onNodeWithTag("leaveReport.row.h1").assertIsDisplayed()
        rule.onNodeWithText("11 Dec 2026 – 15 Dec 2026").assertIsDisplayed()
    }

    @Test fun aYearPillChoosesTheYear() {
        showReport(report())
        rule.onNodeWithTag("leaveReport.year.2025").performClick()
        assertEquals(listOf("2025-01-01"), years)
    }

    @Test fun anEmptyYearSaysSo() {
        showReport(report(rows = emptyList(), total = "0 days"))
        rule.onNodeWithText("0 days approved in 2026").assertIsDisplayed()
        rule.onNodeWithText("No approved annual leave for 2026.").assertIsDisplayed()
    }

    @Test fun halfAndOneDay() {
        showReport(report(rows = listOf(ReportRow("h2", "2 Jun 2025 – 2 Jun 2025", "1 day")), total = "1.5 days"))
        rule.onNodeWithText("1.5 days approved in 2026").assertIsDisplayed()
        rule.onNodeWithText("1 day").assertIsDisplayed()
    }

    /** Known issue #1410: a report of leave this phone had never read said "0 days approved in 2026". */
    @Test fun aReportOfLeaveThatWasNotReadIsNotNone() {
        rule.setContent { WithSignal(online = false) { LeaveReportContent(report(rows = emptyList(), total = "0 days").copy(unread = NotRead.WAITING), onBack = {}, onYear = {}) } }
        rule.onNodeWithTag("leaveReport.notRead").assertIsDisplayed()
        rule.onNodeWithTag("leaveReport.total").assertDoesNotExist()
        rule.onNodeWithTag("leaveReport.empty").assertDoesNotExist()
    }

    /** Known issue #1410: with the people not read the report called the person "not on your team". */
    @Test fun aReportOfAPersonWhoWasNotReadDoesNotSayTheyAreNotOnTheTeam() {
        rule.setContent { WithSignal(online = false) { LeaveReportContent(PageState.RecordUnread(NotRead.WAITING), onBack = {}, onYear = {}) } }
        rule.onNodeWithTag("leaveReport.notRead").assertIsDisplayed()
        rule.onNodeWithTag("leaveReport.notOnTeam").assertDoesNotExist()
    }

    /** Q149, as the website and the iPhone: the report counts without them and says nothing of it. */
    @Test fun missingBankHolidaysOnTheReportStillGiveTheTotal() {
        showReport(PageState.Ready(report().value.copy(holidaysMissing = true)))
        rule.onNodeWithText("Bank holidays could not be loaded", substring = true).assertDoesNotExist()
        rule.onNodeWithText("3 days approved in 2026").assertIsDisplayed()
    }

    /** Launch checklist 6.7: the report on every phone. */
    @Test fun theReportStaysUsableOnEveryPhone() {
        rule.showUnderEachCondition(content = { LeaveReportContent(report(), onBack = {}, onYear = { years += it }) }) { condition ->
            rule.onNodeWithTag("leaveReport.back").assertUsable()
            rule.onNodeWithTag("leaveReport.heading").assertUsable().assertTextNotCut()
            rule.onNodeWithTag("leaveReport.headingNote").assertTextNotCut()
            rule.onNodeWithTag("leaveReport.year.2025").assertUsable().assertTextNotCut().performClick()
            listOf("leaveReport.summary", "leaveReport.row.h1").forEach { tag ->
                rule.onNodeWithTag("leaveReport.page").performScrollToNode(hasTestTag(tag))
                rule.onNodeWithTag(tag).assertUsable()
                rule.assertTextsNotCut(tag)
            }
            if (condition.dark) rule.onNodeWithTag("leaveReport.total", useUnmergedTree = true).assertStandsOutInDark()
        }
        assertEquals(List(PhoneCondition.entries.size) { "2025-01-01" }, years)
    }

    @Test fun theReportIsOnlyForTheTeam() {
        showReport(PageState.Ready(LeaveReportPage.NotOnTeam))
        rule.onNodeWithTag("leaveReport.notOnTeam").assertIsDisplayed()
    }

    /**
     * Launch checklist 6.7: a Team person's leave page at the largest text, in dark mode, on a small phone and all
     * together: the title and Back, the balance hero and its tiles, the month arrows, the legend, days of the month, a
     * record and the report row, each drawn whole and reachable, the buttons pressable.
     */
    @Test fun aPersonsLeaveStaysUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        rule.showUnderEachCondition(content = {
            PersonLeaveContent(withBalance(BalanceUi.Shown(hero)), onBack = {}, onMonth = { months += it }, onReport = { reports += it })
        }) { condition ->
            rule.onNodeWithTag("personLeave.back").assertUsable()
            rule.onNodeWithTag("personLeave.title").assertUsable().assertTextNotCut()
            listOf("personLeave.balance.year", "personLeave.balance.headline", "personLeave.balance.taken", "personLeave.balance.pending", "personLeave.balance.allowance").forEach { tag ->
                scrollTo(tag)
                rule.onNodeWithTag(tag).assertUsable()
                // A tile's name: two lines, shrinking to 70 %, then "…", as iOS `AnnualLeaveBalanceHero.tile`
                // (AnnualLeaveDashboardUI.swift:450–451). A word still wider than the tile at 70 % breaks across the two
                // lines, as on iOS. Every other text in full.
                rule.onAllNodesWithTag("$tag.label", useUnmergedTree = true).let { labels ->
                    repeat(labels.fetchSemanticsNodes().size) { labels[it].assertTextMatchesIosLimit(lines = 2, ellipsis = true, iosBreaksLongWords = true) }
                }
                assertOthersNotCut(tag)
            }
            assertOthersNotCut("personLeave.balance")
            scrollTo("personLeave.month.next")
            rule.onNodeWithTag("personLeave.month.previous").assertUsable().performClick()
            rule.onNodeWithTag("personLeave.month.next").assertUsable().performClick()
            rule.onNodeWithTag("personLeave.month.title").assertUsable().assertTextNotCut()
            scrollTo("leave.legend")
            rule.assertTextsNotCut("leave.legend")
            listOf("2026-12-01", "2026-12-11", "2026-12-31").forEach { day ->
                scrollTo("personLeave.day.$day")
                rule.onNodeWithTag("personLeave.day.$day").assertUsable()
                rule.assertTextsNotCut("personLeave.day.$day")
            }
            if (condition.dark) rule.textOf("personLeave.day.2026-12-01").assertStandsOutInDark()
            listOf("personLeave.request.h2", "personLeave.upcoming.h1", "personLeave.record.h1").forEach { tag ->
                scrollTo(tag)
                rule.onNodeWithTag(tag).assertUsable()
                rule.assertTextsNotCut(tag)
            }
            scrollTo("personLeave.report")
            rule.onNodeWithTag("personLeave.report").assertUsable().performClick()
            rule.assertTextsNotCut("personLeave.report")
        }
        val times = PhoneCondition.entries.size
        assertEquals(List(times) { listOf(-1, 1) }.flatten(), months)
        assertEquals(List(times) { "ollie" }, reports)
    }

    private fun scrollTo(tag: String) = rule.onNodeWithTag("personLeave.page").performScrollToNode(hasTestTag(tag))

    /** Every text under [tag] in full, apart from the balance tiles' names (checked against iOS's limit above). */
    private fun assertOthersNotCut(tag: String) {
        val notATileName = SemanticsMatcher("not a tile's name") { it.config.getOrNull(SemanticsProperties.TestTag)?.endsWith(".label") != true }
        val texts = rule.onAllNodes(
            (hasTestTag(tag) or hasAnyAncestor(hasTestTag(tag))) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Text) and notATileName,
            useUnmergedTree = true,
        )
        repeat(texts.fetchSemanticsNodes().size) { texts[it].assertTextNotCut() }
    }

    // MARK: The adjustment form (A63, iOS `AnnualLeaveAdjustmentForm`)

    private fun withForm(form: AdjustFormUi) = PageState.Ready(person().value.copy(balance = BalanceUi.Shown(hero), adjust = form))

    /** The rulebook's words (`ANNUAL_LEAVE_ADJUSTMENT_COPY`, `annualLeaveAdjustmentTitle`; P281), as the view model passes them. */
    private val form = AdjustFormUi(
        personName = "Ollie Op", note = "Adds or takes off days for this leave year only.", title = "Adjust Ollie Op's leave",
        copy = us.projectplanner.android.rulebook.AnnualLeaveAdjustmentCopy(
            "Adjust leave for this year", "Add days", "Take off days", "Reason (required)", "Save adjustment", "Saving\u2026",
            "That adjustment could not be saved.", "Success",
        ),
        noteHint = "Please don't write medical details here.",
    )

    @Test fun theClosedFormOpensAndIsOffOffline() {
        val opened = mutableListOf<Unit>()
        var ui by androidx.compose.runtime.mutableStateOf(withForm(form))
        rule.setContent {
            PersonLeaveContent(ui, onBack = {}, onMonth = {}, onReport = {}, adjust = AdjustActions(onOpen = { opened += Unit }))
        }
        rule.onNodeWithText("Adjust leave for this year").assertIsDisplayed().performClick()
        assertEquals(1, opened.size)
        // Offline the rulebook says online only: the button is off, with its words under it (iOS `onlineOnlyMessage`).
        ui = withForm(form.copy(maySave = false, onlineOnlyMessage = "Connect to the internet to change this"))
        rule.onNodeWithTag("personLeave.adjust.open").assertIsNotEnabled()
        rule.onNodeWithText("Connect to the internet to change this").assertIsDisplayed()
    }

    @Test fun theOpenFormShowsTheRulebooksWordsAndSaves() {
        val saved = mutableListOf<Unit>()
        val steps = mutableListOf<Int>()
        rule.setContent {
            PersonLeaveContent(
                withForm(form.copy(open = true, label = "+1 day", remaining = "Remaining becomes \u22120.5 days \u2014 below zero.", belowZero = true, error = "Add a reason for this change.")),
                onBack = {}, onMonth = {}, onReport = {},
                adjust = AdjustActions(onSave = { saved += Unit }, onStep = { steps += it }),
                adjustReason = "Long service",
            )
        }
        rule.onNodeWithText("Adjust Ollie Op's leave").assertIsDisplayed()
        rule.onNodeWithText("Adds or takes off days for this leave year only.").assertIsDisplayed()
        rule.onNodeWithText("+1 day").assertIsDisplayed()
        // The rest of the form may sit below the fold on a small screen: scroll to Save first (review L8).
        rule.onNodeWithTag("personLeave.page").performScrollToNode(hasTestTag("personLeave.adjust.save"))
        rule.onNodeWithTag("personLeave.adjust.reason").assertTextContains("Long service")
        rule.onNodeWithTag("personLeave.adjust.reason.hint", useUnmergedTree = true).assertTextEquals("Please don't write medical details here.")
        rule.onNodeWithText("Remaining becomes \u22120.5 days \u2014 below zero.").assertIsDisplayed()
        rule.onNodeWithText("Add a reason for this change.").assertIsDisplayed()
        rule.onNodeWithTag("personLeave.adjust.plus").performClick()
        assertEquals(listOf(1), steps)
        rule.onNodeWithTag("personLeave.adjust.save").performClick()
        assertEquals(1, saved.size)
    }

    @Test fun aSaveSaysSuccessAsIos() {
        rule.setContent {
            PersonLeaveContent(withForm(form), onBack = {}, onMonth = {}, onReport = {}, adjustDone = AdjustDone.Adjusted("Success", "Annual leave adjusted for Ollie Op."))
        }
        rule.onNodeWithText("Success").assertIsDisplayed()
        rule.onNodeWithText("Annual leave adjusted for Ollie Op.").assertIsDisplayed()
    }

    /** RULEBOOK §1 (1.186.0): an earlier try was the one saved. The rulebook's words, not "Success", until it is closed. */
    @Test fun anEarlierTryThatWasSavedSaysSoInPlaceOfSuccess() {
        var shown = 0
        val words = "Your earlier try was saved (+2 days). Nothing was added now. To add more, make a new adjustment."
        rule.setContent {
            PersonLeaveContent(withForm(form), onBack = {}, onMonth = {}, onReport = {}, adjustDone = AdjustDone.EarlierSaved(words), onAdjustDoneShown = { shown++ })
        }
        rule.onNodeWithText(words).assertIsDisplayed()
        rule.onAllNodesWithText("Success").assertCountEquals(0)
        assertEquals(0, shown)
        rule.onNodeWithText("OK").performClick()
        assertEquals(1, shown)
    }

    /** Not known yet whether it was saved: said in the open form, which may be saved again. */
    @Test fun anAnswerThatIsNotKnownYetIsSaidInTheFormWhichStaysUsable() {
        var saved = 0
        val words = "It is not known yet whether this adjustment was saved. Check your connection, then press Save adjustment again: it is never added twice."
        rule.setContent {
            PersonLeaveContent(
                withForm(form.copy(open = true, label = "+1 day", remaining = "Remaining becomes 21 days.", told = words)),
                onBack = {}, onMonth = {}, onReport = {}, adjust = AdjustActions(onSave = { saved++ }), adjustReason = "Long service",
            )
        }
        rule.onNodeWithTag("personLeave.page").performScrollToNode(hasTestTag("personLeave.adjust.save"))
        rule.onNodeWithTag("personLeave.adjust.told").assertTextContains(words)
        rule.onNodeWithTag("personLeave.adjust.save").assertIsEnabled().performClick()
        assertEquals(1, saved)
    }

    /** Review M2: no answer for the preview or for whether it may be saved says "Couldn't load the rules — try again". */
    @Test fun aMissingAnswerSaysTheRulesFailed() {
        var ui by androidx.compose.runtime.mutableStateOf(withForm(form.copy(maySave = null, availabilityMissing = true)))
        rule.setContent { PersonLeaveContent(ui, onBack = {}, onMonth = {}, onReport = {}) }
        rule.onNodeWithTag("personLeave.adjust.open").assertIsNotEnabled()
        rule.onNodeWithTag("personLeave.adjust.rulesMissing").assertTextContains("Couldn't load the rules — try again")
        ui = withForm(form.copy(open = true, previewMissing = true))
        rule.onNodeWithTag("personLeave.page").performScrollToNode(hasTestTag("personLeave.adjust.save"))
        rule.onNodeWithTag("personLeave.adjust.previewMissing").assertTextContains("Couldn't load the rules — try again")
        rule.onNodeWithTag("personLeave.adjust.label").assertTextEquals("")
    }

    /** P281: without the rulebook's words the form has no button, and says the rules could not be loaded. */
    @Test fun withoutTheRulebooksWordsThereIsNoButton() {
        rule.setContent { PersonLeaveContent(withForm(form.copy(copy = null, title = null, wordsMissing = true)), onBack = {}, onMonth = {}, onReport = {}) }
        rule.onNodeWithTag("personLeave.adjust.open").assertDoesNotExist()
        rule.onNodeWithTag("personLeave.adjust.rulesMissing").assertTextContains("Couldn't load the rules — try again")
    }

    /** Known issue #792: the adjustment form's words have a Try again under them, closed and open. */
    @Test fun theAdjustmentFormHasATryAgain() {
        var asks = 0
        var ui by androidx.compose.runtime.mutableStateOf(withForm(form.copy(maySave = null, availabilityMissing = true)))
        rule.setContent { CompositionLocalProvider(LocalAskAgain provides { asks++ }) { PersonLeaveContent(ui, onBack = {}, onMonth = {}, onReport = {}) } }
        scrollTo("personLeave.adjust.retry")
        rule.onNodeWithTag("personLeave.adjust.retry").performClick()
        ui = withForm(form.copy(open = true, previewMissing = true))
        scrollTo("personLeave.adjust.save")
        rule.onNodeWithTag("personLeave.adjust.preview.retry").performClick()
        assertEquals(2, asks)
    }

    /** Known issue #1227: a person's leave this phone had never read was "none", with the whole allowance left. */
    @Test fun aPersonsLeaveThatWasNotReadIsNotNone() {
        rule.setContent { WithSignal(online = false) { PersonLeaveContent(person().copy(unread = NotRead.WAITING), onBack = {}, onMonth = {}, onReport = {}) } }
        rule.onNodeWithTag("personLeave.notRead").assertIsDisplayed()
        rule.onNodeWithTag("personLeave.balance").assertDoesNotExist()
        rule.onNodeWithTag("personLeave.month.title").assertDoesNotExist()
    }
}
