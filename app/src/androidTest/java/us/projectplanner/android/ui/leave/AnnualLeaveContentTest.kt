package us.projectplanner.android.ui.leave

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.math.abs
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.data.LeaveBalance
import us.projectplanner.android.data.LeaveDayColours
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.ui.PhoneCondition
import us.projectplanner.android.ui.assertStandsOutInDark
import us.projectplanner.android.ui.assertTextMatchesIosLimit
import us.projectplanner.android.ui.assertTextNotCut
import us.projectplanner.android.ui.assertTextsMatchIosLimit
import us.projectplanner.android.ui.assertTextsNotCut
import us.projectplanner.android.ui.assertUsable
import us.projectplanner.android.ui.components.LocalAskAgain
import us.projectplanner.android.ui.keepKeyboardDown
import us.projectplanner.android.ui.offline.WithSignal
import us.projectplanner.android.ui.setContentWithoutKeyboard
import us.projectplanner.android.ui.showUnderEachCondition
import us.projectplanner.android.ui.textOf
import us.projectplanner.android.ui.theme.PPFont

@RunWith(AndroidJUnit4::class)
class AnnualLeaveContentTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Before fun noKeyboard() = rule.keepKeyboardDown()

    private val days = (1..31).map { d ->
        val key = "2026-12-%02d".format(d)
        LeaveDayCell(
            key, d, if (d == 11) "approvedFull" else if (d == 18) "pendingHalf" else "none", isToday = d == 8, isWeekend = d % 7 in setOf(5, 6),
            colours = LeaveDayColours(if (d == 11) "approvedFull" else if (d == 18) "pending" else if (d % 7 in setOf(5, 6)) "weekend" else "none", "selected"),
        )
    }
    /** Rows, headings and sentences as `leavePhoneLists` gives them (rulebook 1.176.0). */
    private val mine = LeaveListRow("h1", "Fri 11 Dec – Tue 15 Dec · 3 days", "Full day", "approved", "Approved", "green")
    private val asked = LeaveListRow("h2", "Fri 18 Dec · AM", "AM", "pending", "Pending approval", "amber")
    private val declined = LeaveListRow("h3", "Mon 21 Dec", "Full day", "rejected", "Rejected", "red", note = "Manager note: Too many off that week")
    private val cancelling = LeaveListRow("h4", "Wed 30 Dec · PM", "PM", "cancelling", "Cancellation requested", "green", waiting = "Cancellation pending manager approval")
    private val upcomingWords = LeaveListWords("Upcoming leave", "", "Approved and pending leave from today onwards will show here, grouped by the days you booked.")
    private val requestsWords = LeaveListWords("Your requests", "These are waiting on your line manager, including cancellations.", "Nothing is waiting on a decision. New requests and cancellation requests will appear here.")
    private val waiting = LeaveRow("h2", "Ollie Op", "Fri 18 Dec · AM · 0.5 days", cancellation = false, alsoOff = "Also off: Bob Fox")

    private val ollie = TeamPersonRow("ollie", "Ollie Op", "Electrician", TeamRowBalance("12.5", hasAllowance = true, allowance = "25", over = false))

    /** `teamLeaveHero`'s words, as node printed them for these counts (rulebook 1.164.0). */
    private val teamHeroUi = TeamHeroUi(
        "TEAM · Jan 2026 – Dec 2026", "2", "Away today", 0.5f, "3 soon",
        listOf(TeamTile("requestsWaiting", "Requests waiting", "1"), TeamTile("people", "People", "4"), TeamTile("daysBooked", "Days booked", "18.5")),
    )

    private fun ready(page: LeavePage = LeavePage.Mine, teamVisible: Boolean = true, people: List<TeamPersonRow> = listOf(ollie)) = LeaveUi.Ready(
        page = page, teamVisible = teamVisible, waitingCount = 1, monthTitle = "December 2026", leadingBlanks = 1, days = days,
        teamHero = teamHeroUi, upcoming = listOf(mine, asked), requests = listOf(asked, declined), waiting = listOf(waiting),
        upcomingWords = upcomingWords, requestsWords = requestsWords,
        team = TeamListUi(trades = listOf("Electrician", "Plumber"), people = people, teamIsEmpty = people.isEmpty()),
        teamEmptyMessage = "Nobody reports to you yet. People you line-manage appear here.",
        teamMonthTitle = "December 2026", teamLeadingBlanks = 1,
        teamDays = (1..31).map { d ->
            val key = "2026-12-%02d".format(d)
            when (d) {
                11 -> TeamDayCell(key, d, "Fri 11 Dec", listOf(TeamOff("Ollie Op", "Full day", false)), isToday = false, colour = "teamOne")
                14 -> TeamDayCell(key, d, "Mon 14 Dec", listOf(TeamOff("Ollie Op", "Full day", false), TeamOff("Bob Fox", "AM", true)), isToday = false, colour = "teamManyPending", spokenDate = "14 December 2026")
                25 -> TeamDayCell(key, d, "Fri 25 Dec", emptyList(), isToday = false, colour = "bankHoliday", bankHoliday = "Christmas Day")
                26 -> TeamDayCell(key, d, "Sat 26 Dec", emptyList(), isToday = false, colour = "weekend")
                else -> TeamDayCell(key, d, "$d Dec", emptyList(), isToday = d == 8, colour = "none")
            }
        },
        offline = false,
    )

    private val pages = mutableListOf<LeavePage>()
    private val months = mutableListOf<Int>()
    private val opened = mutableListOf<String>()

    private fun show(ui: LeaveUi) = rule.setContent { AnnualLeaveContent(ui, onPage = { pages += it }, onMonth = { months += it }, onPerson = { opened += it }) }

    private fun scrollTo(tag: String) = rule.onNodeWithTag("leave.screen").performScrollToNode(hasTestTag(tag))

    @Test fun myLeaveShowsTheCalendarAndUpcomingLeave() {
        show(ready())
        rule.onNodeWithText("Annual leave").assertIsDisplayed()
        rule.onNodeWithText("December 2026").assertIsDisplayed()
        rule.onNodeWithTag("leave.day.2026-12-11").assertIsDisplayed()
        // iOS `calendarGrid`: three-letter weekdays, Monday first.
        listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun").forEach { rule.onNodeWithText(it).assertIsDisplayed() }
        rule.onNodeWithTag("leave.screen").performScrollToNode(hasText("Upcoming leave"))
        rule.onNodeWithText("Upcoming leave").assertIsDisplayed()
        scrollTo("leave.upcoming.h1")
        rule.onNodeWithTag("leave.upcoming.h1.title").assertTextEquals("Fri 11 Dec – Tue 15 Dec · 3 days")
        rule.onNodeWithTag("leave.upcoming.h1.slot").assertTextEquals("Full day")
        rule.onNodeWithTag("leave.upcoming.h1.status").assertTextEquals("Approved")
    }

    /** iOS `HolidayView`'s toolbar (`leave.back`): Back over the title, on My leave and on Team, while loading too. */
    @Test fun backGoesHome() {
        var ui by mutableStateOf<LeaveUi>(LeaveUi.Loading)
        var backs = 0
        rule.showUnderEachCondition(content = { AnnualLeaveContent(ui, onPage = {}, onMonth = {}, onBack = { backs++ }) }) {
            listOf(LeaveUi.Loading, ready(), ready(LeavePage.Team)).forEach { shown ->
                ui = shown
                rule.waitForIdle()
                rule.onNodeWithTag("leave.back").assertIsDisplayed().assertContentDescriptionEquals("Back")
                assertTrue("over the title", rule.onNodeWithTag("leave.back").getUnclippedBoundsInRoot().bottom <= rule.onNodeWithTag("leave.title").getUnclippedBoundsInRoot().top)
                val before = backs
                rule.onNodeWithTag("leave.back").performClick()
                assertEquals(before + 1, backs)
            }
        }
    }

    /** Known issue #1163 (1), iOS `leave.retry`: Retry stands under the wheel while the leave first loads, on both tabs' page. */
    @Test fun retryStandsUnderTheFirstLoad() {
        var retries = 0
        rule.showUnderEachCondition(content = { AnnualLeaveContent(LeaveUi.Loading, onPage = {}, onMonth = {}, onRetry = { retries++ }) }) {
            val before = retries
            rule.onNodeWithTag("leave.retry").assertUsable().performClick()
            rule.assertTextsNotCut("leave.retry")
            assertEquals(before + 1, retries)
        }
    }

    /** Parity A61, iOS `ownRequestsSection`: what waits and what was declined, in the rulebook's words, with no buttons. */
    @Test fun yourRequestsShowsWhatWaitsAndWhatWasDeclined() {
        show(ready())
        rule.onNodeWithTag("leave.screen").performScrollToNode(hasText("Your requests"))
        rule.onNodeWithText("Your requests").assertIsDisplayed()
        scrollTo("leave.requests.note")
        rule.onNodeWithText("These are waiting on your line manager, including cancellations.").assertIsDisplayed()
        scrollTo("leave.request.h2")
        rule.onNodeWithTag("leave.request.h2.title").assertTextEquals("Fri 18 Dec · AM")
        rule.onNodeWithTag("leave.request.h2.slot").assertTextEquals("AM")
        rule.onNodeWithTag("leave.request.h2.status").assertTextEquals("Pending approval")
        scrollTo("leave.request.h3")
        rule.onNodeWithTag("leave.request.h3.status").assertTextEquals("Rejected")
        // Approved leave with nothing asked is not a request.
        rule.onNodeWithTag("leave.request.h1").assertDoesNotExist()
    }

    /** iOS `HolidayRowView`: leave whose cancellation is waiting says so, and offers no button. */
    @Test fun leaveWaitingToBeCancelledSaysWhoItWaitsFor() {
        show(ready().copy(upcoming = listOf(cancelling), requests = listOf(cancelling)))
        scrollTo("leave.upcoming.h4")
        rule.onNodeWithTag("leave.upcoming.h4.status").assertTextEquals("Cancellation requested")
        rule.onNodeWithTag("leave.upcoming.h4.cancellationWaiting").assertTextEquals("Cancellation pending manager approval")
        rule.onNodeWithTag("leave.upcoming.h4.requestCancellation").assertDoesNotExist()
        scrollTo("leave.request.h4")
        rule.onNodeWithTag("leave.request.h4.cancellationWaiting").assertIsDisplayed()
        // No manager's note without one from the rulebook.
        rule.onNodeWithTag("leave.request.h4.note").assertDoesNotExist()
    }

    @Test fun noLeaveShowsTheIphonesSentences() {
        show(ready().copy(upcoming = emptyList(), requests = emptyList()))
        scrollTo("leave.upcoming.empty")
        rule.onNodeWithText("Approved and pending leave from today onwards will show here, grouped by the days you booked.").assertIsDisplayed()
        scrollTo("leave.requests.empty")
        rule.onNodeWithText("Nothing is waiting on a decision. New requests and cancellation requests will appear here.").assertIsDisplayed()
    }

    /** Parity A61: iOS `HolidayRowView`'s note (1.133.0 P159: `leaveDecisionNoteText`, "Manager note: …") under the status. */
    @Test fun myRecordShowsTheDecisionNote() {
        show(ready())
        scrollTo("leave.request.h3.note")
        rule.onNodeWithTag("leave.request.h3.note").assertTextEquals("Manager note: Too many off that week")
    }

    @Test fun noNoteShowsNothing() {
        show(ready())
        scrollTo("leave.upcoming.h1")
        rule.onNodeWithTag("leave.upcoming.h1.note").assertDoesNotExist()
    }

    @Test fun theMonthButtonsMoveTheMonth() {
        show(ready())
        rule.onNodeWithTag("leave.month.next").performClick()
        rule.onNodeWithTag("leave.month.previous").performClick()
        assertEquals(listOf(1, -1), months)
    }

    @Test fun theTeamTabShowsTheWaitingCount() {
        show(ready())
        rule.onNodeWithTag("leave.page.team.badge", useUnmergedTree = true).assertTextEquals("1")
        rule.onNodeWithTag("leave.page.team").performClick()
        assertEquals(listOf(LeavePage.Team), pages)
    }

    @Test fun noTeamTabWhenTheRulebookHidesIt() {
        show(ready(teamVisible = false))
        rule.onNodeWithTag("leave.page.team").assertDoesNotExist()
    }

    @Test fun theTeamPageListsWaitingRequestsAndPeople() {
        show(ready(page = LeavePage.Team))
        rule.onNodeWithText("Waiting for you").assertIsDisplayed()
        rule.onNodeWithTag("leave.waiting.h2").assertIsDisplayed()
        // iOS `teamRequestCard`: the dates, slot and day count in the soft box, then who else is off; no status word.
        rule.onNodeWithTag("leave.waiting.h2.dates", useUnmergedTree = true).assertTextEquals("Fri 18 Dec · AM · 0.5 days")
        rule.onNodeWithTag("leave.waiting.h2.alsoOff", useUnmergedTree = true).assertTextEquals("Also off: Bob Fox")
        rule.onNodeWithTag("leave.waiting.h2.cancellation", useUnmergedTree = true).assertDoesNotExist()
        scrollTo("leave.person.ollie")
        rule.onNodeWithTag("leave.person.ollie").assertIsDisplayed()
    }

    @Test fun withNobodyElseOffThereIsNoLine() {
        show(ready(page = LeavePage.Team).copy(waiting = listOf(waiting.copy(alsoOff = null))))
        rule.onNodeWithTag("leave.waiting.h2.dates", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("leave.waiting.h2.alsoOff", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun aCancellationRequestIsTaggedAsOne() {
        show(ready(page = LeavePage.Team).copy(waiting = listOf(waiting.copy(cancellation = true))))
        rule.onNodeWithTag("leave.waiting.h2.cancellation", useUnmergedTree = true).assertTextEquals("Cancellation")
    }

    /** A63: tapping a person on "Your team" opens their leave calendar. */
    @Test fun tappingATeamPersonOpensTheirCalendar() {
        show(ready(page = LeavePage.Team))
        scrollTo("leave.person.ollie")
        rule.onNodeWithTag("leave.person.ollie").performClick()
        assertEquals(listOf("ollie"), opened)
    }

    /**
     * #214 follow-up: a team person row ends in iOS's small `chevron.right` (`.footnote.weight(.semibold)`, `.tertiary`,
     * HolidayView.swift:1129–1131), about 8 × 13 at normal text, not Material's 24 dp arrow; at least 22 from the name
     * (`HStack(spacing: 11)` either side of `Spacer(minLength: 0)`), inside the row's right edge.
     */
    @Test fun aTeamPersonRowEndsInTheIphoneChevron() {
        show(ready(page = LeavePage.Team))
        scrollTo("leave.person.ollie")
        val chevron = rule.onNodeWithTag("leave.person.ollie.chevron", useUnmergedTree = true).assertIsDisplayed().getUnclippedBoundsInRoot()
        val name = rule.onNodeWithTag("leave.person.ollie.name", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val row = rule.onNodeWithTag("leave.person.ollie").getUnclippedBoundsInRoot()
        assertTrue("chevron ${chevron.width} wide", chevron.width in 7.5.dp..8.5.dp)
        assertTrue("chevron ${chevron.height} high", chevron.height in 12.5.dp..13.5.dp)
        assertTrue("gap ${chevron.left - name.right}", chevron.left - name.right >= 21.5.dp)
        assertTrue("chevron past the row", chevron.right <= row.right)
    }

    /** iOS `teamSummaryDay`: a day tapped again closes, and one left open is gone on the next visit of the tab (known issue #1163). */
    @Test fun aDayTappedOnTheTeamCalendarIsNotOpenOnTheNextVisit() {
        val open = TeamDayPick()
        rule.showUnderEachCondition(content = { AnnualLeaveContent(ready(page = LeavePage.Team), onPage = {}, onMonth = {}, teamDay = open) }) {
            repeat(2) { again ->
                scrollTo("leave.teamDay.2026-12-11")
                rule.onNodeWithTag("leave.teamDay.2026-12-11").performClick()
                scrollTo("leave.teamDaySummary")
                rule.onNodeWithTag("leave.teamDaySummary").assertIsDisplayed()
                if (again == 0) {
                    scrollTo("leave.teamDay.2026-12-11")
                    rule.onNodeWithTag("leave.teamDay.2026-12-11").performClick()
                } else open.close()
                rule.waitForIdle()
                rule.onNodeWithTag("leave.teamDaySummary").assertDoesNotExist()
            }
        }
    }

    @Test fun theTeamHeroAndCalendarShowWhoIsOff() {
        show(ready(page = LeavePage.Team))
        rule.onNodeWithTag("leave.awayToday").assertTextEquals("2")
        rule.onNodeWithTag("leave.teamHero.soon", useUnmergedTree = true).assertTextEquals("3 soon")
        rule.onNodeWithText("TEAM · Jan 2026 – Dec 2026").assertIsDisplayed()
        scrollTo("leave.teamCalendar")
        rule.onNodeWithTag("leave.teamDay.2026-12-11").performClick()
        scrollTo("leave.teamDaySummary")
        rule.onNodeWithTag("leave.teamDaySummary").assertIsDisplayed()
        rule.onNodeWithText("Fri 11 Dec").assertExists()
        rule.onNodeWithText("Full day").assertExists()
    }

    /** iOS `AnnualLeaveDayFace`: a day is 44 tall with corners of 13, and 3 from the next, across and down. */
    @Test fun aTeamDayIsTheIPhonesSize() {
        show(ready(page = LeavePage.Team))
        scrollTo("leave.teamDay.2026-12-16")
        fun day(key: String) = rule.onNodeWithTag("leave.teamDay.2026-12-$key").getUnclippedBoundsInRoot()
        assertEquals(44f, (day("15").bottom - day("15").top).value, 0.6f)
        assertEquals(3f, (day("16").left - day("15").right).value, 0.6f)
        assertEquals(3f, (day("15").top - day("08").bottom).value, 0.6f)
    }

    /** The colour is the one the rulebook gave the day (`leaveCalendarDayColour`), and the legend names every one. */
    @Test fun aTeamDayIsDrawnInTheRulebooksColour() {
        show(ready(page = LeavePage.Team))
        scrollTo("leave.teamCalendar")
        val expected = mapOf("2026-12-11" to LeavePalette.ApprovedFill, "2026-12-14" to LeavePalette.ManyAway, "2026-12-25" to LeavePalette.VioletTint, "2026-12-26" to LeavePalette.Weekend, "2026-12-29" to LeavePalette.Card)
        for ((day, colour) in expected) {
            scrollTo("leave.teamDay.$day")
            val px = rule.onNodeWithTag("leave.teamDay.$day").captureToImage().toPixelMap()
            // Above the day's number, inside its edge: the fill alone.
            val got = px[px.width / 2, px.height / 10]
            val off = maxOf(abs(colour.red - got.red), abs(colour.green - got.green), abs(colour.blue - got.blue))
            assertTrue("$day is $got, not $colour", off <= 6f / 255f)
        }
        scrollTo("leave.teamDay.2026-12-25")
        rule.onNodeWithTag("leave.teamDay.2026-12-25.bankHoliday", useUnmergedTree = true).assertExists()
        scrollTo("leave.team.legend")
        listOf("Approved", "Half day", "Pending", "Bank holiday", "Weekend", "Two or more on leave").forEach { word ->
            rule.onNode(hasText(word) and hasAnyAncestor(hasTestTag("leave.team.legend")), useUnmergedTree = true).assertExists()
        }
    }

    /** iOS `teamDayLabel`: who is off, else a weekend or a bank holiday by name, and which day is open. It read "14 OO BF". */
    @Test fun talkBackSaysWhoIsOffOnATeamDay() {
        show(ready(page = LeavePage.Team))
        scrollTo("leave.teamDay.2026-12-26")
        fun day(key: String) = rule.onNodeWithTag("leave.teamDay.2026-12-$key")
        day("14").assertContentDescriptionEquals("14 December 2026, Ollie Op, Bob Fox (pending) on leave")
        day("25").assertContentDescriptionEquals("Fri 25 Dec, Christmas Day, bank holiday")
        day("26").assertContentDescriptionEquals("Sat 26 Dec, weekend")
        day("08").assertContentDescriptionEquals("8 Dec")
        scrollTo("leave.teamDay.2026-12-14")
        day("14").assertIsNotSelected().performClick().assertIsSelected()
    }

    @Test fun anEmptyTeamShowsTheRulebooksMessage() {
        show(ready(page = LeavePage.Team, people = emptyList()))
        scrollTo("leave.people.empty")
        rule.onNodeWithText("Nobody reports to you yet. People you line-manage appear here.").assertIsDisplayed()
    }

    @Test fun noRulesSaysSo() {
        show(LeaveUi.RulesUnavailable)
        rule.onNodeWithText("Couldn't load the rules — try again").assertIsDisplayed()
    }

    // MARK: Bank holidays and the balance (known issues #9 and #15)

    private val hero = BalanceHero(
        yearLabel = "Jan 2026 – Dec 2026", hasAllowance = true, headline = "19.5", over = false, taken = "5", pending = "0.5",
        allowance = "25", carried = null, adjusted = null, notes = emptyList(),
    )

    @Test fun myLeaveShowsTheBalance() {
        show(ready().copy(balance = BalanceUi.Shown(hero)))
        rule.onNodeWithTag("leave.balance").assertIsDisplayed()
        rule.onNodeWithTag("leave.balance.headline").assertTextEquals("19.5")
        rule.onNodeWithText("days left").assertIsDisplayed()
        rule.onNodeWithText("Jan 2026 – Dec 2026").assertIsDisplayed()
        rule.onNodeWithTag("leave.balance.allowance").assertIsDisplayed()
        rule.onNodeWithTag("leave.balance.ring").assertIsDisplayed().assertContentDescriptionEquals("5 days taken")
    }

    /** iOS `tile("Allowance", summary.entitlementDays)`: there in a year with adjustments too, with them in it (P676). */
    @Test fun anAdjustedBalanceShowsTheWholeAllowance() {
        show(ready().copy(balance = BalanceUi.Shown(hero.copy(allowance = "27", adjusted = "+2 days"))))
        rule.onNode(hasText("27") and hasAnyAncestor(hasTestTag("leave.balance.allowance")), useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("Includes +2 days adjusted this leave year").assertIsDisplayed()
    }

    /** iOS `HolidayView` → `AnnualLeaveAdjustmentsCard(showAuthor: false)`: the person sees amount, reason and day, no author. */
    @Test fun myAdjustmentsCardHasNoAuthor() {
        val card = AdjustmentsCardUi("Adjustments this leave year", null, listOf(AdjustmentRowUi("adj-1", "Long service", "+2 days", takesOff = false, caption = "1 Sept 2026")))
        show(ready().copy(balance = BalanceUi.Shown(hero.copy(allowance = "27", adjusted = "+2 days"), card)))
        scrollTo("leave.adjustment.adj-1")
        rule.onNodeWithText("Adjustments this leave year").assertIsDisplayed()
        rule.onNodeWithTag("leave.adjustment.adj-1").assertTextContains("Long service").assertTextContains("1 Sept 2026").assertTextContains("+2 days")
        rule.onNodeWithText("1 Sept 2026 · by", substring = true).assertDoesNotExist()
    }

    @Test fun withoutTheBankHolidaysTheBalanceIsANotice() {
        show(ready().copy(balance = BalanceUi.HolidaysMissing, holidaysMissing = true))
        rule.onNodeWithTag("leave.balance").assertDoesNotExist()
        rule.onNodeWithTag("leave.balance.holidaysMissing").assertIsDisplayed()
        rule.onNodeWithTag("leave.holidaysMissing").assertIsDisplayed()
        rule.onNodeWithTag("leave.day.2026-12-11").assertIsDisplayed()
    }

    /** Review fix: the balance waits on its own; the calendar and the leave already show. */
    @Test fun aWaitingBalanceNeverHoldsThePage() {
        show(ready().copy(balance = BalanceUi.Loading))
        rule.onNodeWithTag("leave.balance.loading").assertIsDisplayed()
        rule.onNodeWithTag("leave.balance").assertDoesNotExist()
        rule.onNodeWithTag("leave.day.2026-12-11").assertIsDisplayed()
    }

    /** Review fix: a figure missing from the rulebook's answer is never shown as 0. */
    @Test fun aMissingFigureIsCouldntLoadTheRules() {
        val answer = JsonObject(mapOf(
            "hasAllowance" to JsonPrimitive(true), "startDayKey" to JsonPrimitive("2026-01-01"), "endDayKey" to JsonPrimitive("2026-12-31"),
            "shownTaken" to JsonPrimitive(5), "shownPending" to JsonPrimitive(0.5), "adjustmentDays" to JsonPrimitive(0),
            "carriedForward" to JsonPrimitive(0), "allowanceBeforeAdjustments" to JsonPrimitive(25), "allowance" to JsonPrimitive(25),
        ))
        val notes = JsonObject(emptyMap())
        val words = mapOf("remaining" to "19.5", "shownTaken" to "5", "shownPending" to "0.5", "carriedForward" to "0", "allowance" to "25")
        assertEquals(BalanceUi.RulesUnavailable, AnnualLeaveViewModel.balance(LeaveBalance.Shown(answer, notes, null, dayWords = words)))
        val complete = AnnualLeaveViewModel.balance(LeaveBalance.Shown(JsonObject(answer + ("remaining" to JsonPrimitive(19.5))), notes, null, dayWords = words))
        assertEquals("19.5", (complete as BalanceUi.Shown).hero.headline)
        show(ready().copy(balance = BalanceUi.RulesUnavailable))
        rule.onNodeWithTag("leave.balance.rulesUnavailable").assertIsDisplayed()
        rule.onNodeWithText("Couldn't load the rules — try again").assertIsDisplayed()
    }

    @Test fun aBankHolidayIsMarkedOnTheCalendar() {
        val withHoliday = days.map { if (it.dayKey == "2026-12-25") it.copy(bankHoliday = "Christmas Day", colours = LeaveDayColours("bankHoliday", "selected")) else it }
        show(ready().copy(days = withHoliday))
        scrollTo("leave.day.2026-12-25")
        rule.onNodeWithTag("leave.day.2026-12-25.bankHoliday", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("leave.day.2026-12-24.bankHoliday", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithText("Bank holiday").assertIsDisplayed()
    }

    /**
     * Launch checklist 6.7: My leave at the largest text, in dark mode, on a small phone and all together: the title,
     * the My leave / Team tabs, the month arrows, every legend entry, weekday and day of the month, and each row of
     * "Upcoming leave" and "Your requests" (drawn whole, no word split) can be reached.
     */
    @Test fun myLeaveStaysUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        rule.showUnderEachCondition(content = {
            AnnualLeaveContent(ready().copy(balance = BalanceUi.Shown(hero.copy(allowance = "27", adjusted = "+2 days", ring = 0.22f))), onPage = { pages += it }, onMonth = { months += it }, onPerson = { opened += it })
        }) { condition ->
            rule.onNodeWithTag("leave.title").assertUsable().assertTextNotCut()
            rule.onNodeWithTag("leave.balance.headline").assertUsable().assertTextNotCut()
            rule.onNodeWithTag("leave.balance.ring").assertIsDisplayed()
            rule.onNodeWithTag("leave.page.mine").assertUsable()
            rule.textOf("leave.page.mine").assertTextNotCut()
            rule.onNodeWithTag("leave.page.team").assertUsable().performClick()
            rule.assertTextsNotCut("leave.page.team")
            scrollTo("leave.month.next")
            rule.onNodeWithTag("leave.month.previous").assertUsable().performClick()
            rule.onNodeWithTag("leave.month.next").assertUsable().performClick()
            rule.onNodeWithTag("leave.month.title").assertUsable().assertTextNotCut()
            scrollTo("leave.legend")
            listOf("Approved", "Pending", "Bank holiday", "Weekend").forEach { label ->
                rule.onNode(hasText(label) and hasAnyAncestor(hasTestTag("leave.legend"))).assertUsable().assertTextNotCut()
            }
            listOf("2026-12-01", "2026-12-11", "2026-12-28", "2026-12-31").forEach { day ->
                scrollTo("leave.day.$day")
                rule.onNodeWithTag("leave.day.$day").assertUsable()
                rule.assertTextsNotCut("leave.day.$day")
            }
            if (condition.dark) rule.textOf("leave.day.2026-12-01").assertStandsOutInDark()
            scrollTo("leave.day.2026-12-01")
            rule.assertTextsNotCut("leave.weekday")
            listOf("leave.upcoming.h1", "leave.upcoming.h2", "leave.requests.note", "leave.request.h2", "leave.request.h3").forEach { tag ->
                scrollTo(tag)
                rule.onNodeWithTag(tag).assertUsable()
                rule.assertTextsNotCut(tag)
            }
            if (condition.dark) rule.textOf("leave.request.h3.status").assertStandsOutInDark()
        }
        val times = PhoneCondition.entries.size
        assertEquals(List(times) { LeavePage.Team }, pages)
        assertEquals(List(times) { listOf(-1, 1) }.flatten(), months)
    }

    /** iOS `HolidayView`'s card while the leave could not be read: over both pages, in place of "Last updated". */
    @Test fun leaveThatCouldNotBeReadSaysSoAndOffersRetry() {
        var retries = 0
        rule.showUnderEachCondition(content = {
            AnnualLeaveContent(ready().copy(offline = true, leaveFailed = true), onPage = { pages += it }, onMonth = { months += it }, onRetry = { retries++ })
        }) { condition ->
            for ((tag, words) in listOf("title" to "Some annual leave data could not be synced.", "note" to "Annual leave could not be read. What is shown may be out of date.")) {
                rule.onNodeWithTag("leave.syncFailed.$tag").assertTextEquals(words).assertTextNotCut()
                if (condition.dark) rule.textOf("leave.syncFailed.$tag").assertStandsOutInDark()
            }
            rule.onNodeWithTag("leave.lastUpdated").assertDoesNotExist()
            val before = retries
            rule.onNodeWithTag("leave.retry2").assertUsable().performClick()
            assertEquals(before + 1, retries)
        }
    }

    /** Another list that could not be read keeps "Last updated"; the leave itself is there. */
    @Test fun anotherListThatCouldNotBeReadKeepsLastUpdated() {
        show(ready().copy(offline = true))
        rule.onNodeWithTag("leave.lastUpdated").assertIsDisplayed()
        rule.onNodeWithTag("leave.syncFailed").assertDoesNotExist()
    }

    /**
     * Launch checklist 6.7: the Team page at the largest text, in dark mode, on a small phone and all together: the
     * team hero, a request waiting, the team calendar (month arrows, weekdays, days, a day's summary and the legend)
     * and a person on the team, each drawn whole and reachable, the arrows and the person pressable.
     */
    @Test fun teamLeaveStaysUsableAtTheLargestTextInDarkModeAndOnASmallPhone() {
        val teamMonths = mutableListOf<Int>()
        rule.showUnderEachCondition(content = {
            AnnualLeaveContent(ready(page = LeavePage.Team), onPage = { pages += it }, onMonth = { months += it }, onTeamMonth = { teamMonths += it }, onPerson = { opened += it })
        }) { condition ->
            rule.onNodeWithTag("leave.title").assertUsable().assertTextNotCut()
            rule.assertTextsNotCut("leave.page.team")
            scrollTo("leave.teamHero")
            rule.onNodeWithTag("leave.teamHero").assertUsable()
            // Tile names: two lines, shrinking to 70 %, then "…", as iOS `teamHeroTile` (HolidayView.swift:743–744).
            rule.assertTextsMatchIosLimit("leave.teamHero.label", lines = 2, ellipsis = true, iosBreaksLongWords = true)
            val others = rule.onAllNodes(
                hasAnyAncestor(hasTestTag("leave.teamHero")) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Text) and !hasTestTag("leave.teamHero.label"),
                useUnmergedTree = true,
            )
            repeat(others.fetchSemanticsNodes().size) { others[it].assertTextNotCut() }
            scrollTo("leave.waiting.h2")
            rule.onNodeWithTag("leave.waiting.h2").assertUsable()
            // The name: iOS `Text(name)`, no line limit, no scale (HolidayView.swift:791).
            rule.onNodeWithTag("leave.waiting.h2.name", useUnmergedTree = true).assertTextMatchesIosLimit(lines = Int.MAX_VALUE, ellipsis = false, iosBreaksLongWords = true)
            rule.assertTextsNotCut("leave.waiting.h2", except = hasTestTag("leave.waiting.h2.name"))
            if (condition.dark) rule.onNode(hasText("Ollie Op") and hasAnyAncestor(hasTestTag("leave.waiting.h2")), useUnmergedTree = true).assertStandsOutInDark()
            scrollTo("leave.teamMonth.next")
            rule.onNodeWithTag("leave.teamMonth.previous").assertUsable().performClick()
            rule.onNodeWithTag("leave.teamMonth.next").assertUsable().performClick()
            rule.onNodeWithTag("leave.teamMonth.title").assertUsable().assertTextNotCut()
            listOf("2026-12-01", "2026-12-11", "2026-12-31").forEach { day ->
                scrollTo("leave.teamDay.$day")
                rule.onNodeWithTag("leave.teamDay.$day").assertUsable()
                // The initials: one line, shrinking to 60 %, then "…" (AnnualLeaveDashboardUI.swift:273–277).
                rule.onAllNodes(hasTestTag("leave.teamDay.initials") and hasAnyAncestor(hasTestTag("leave.teamDay.$day")), useUnmergedTree = true).let { initials ->
                    repeat(initials.fetchSemanticsNodes().size) { initials[it].assertTextMatchesIosLimit(lines = 1, ellipsis = true) }
                }
                rule.assertTextsNotCut("leave.teamDay.$day", except = hasTestTag("leave.teamDay.initials"))
            }
            rule.onNodeWithTag("leave.teamDay.2026-12-11").performClick()
            scrollTo("leave.teamDaySummary")
            rule.onNodeWithTag("leave.teamDaySummary").assertUsable()
            // iOS `teamDaySummary`: the day, names, slots and pills with no line limit and no scale (HolidayView.swift:937–960).
            rule.assertTextsMatchIosLimit("leave.teamDaySummary", lines = Int.MAX_VALUE, ellipsis = false, iosBreaksLongWords = true)
            // iOS team weekday names: no line limit, no scale (HolidayView.swift:907–910).
            rule.assertTextsMatchIosLimit("leave.teamWeekday", lines = Int.MAX_VALUE, ellipsis = false, iosBreaksLongWords = true)
            rule.assertTextsNotCut(
                "leave.teamCalendar",
                except = hasTestTag("leave.teamDay.initials") or hasTestTag("leave.teamWeekday") or hasAnyAncestor(hasTestTag("leave.teamDaySummary")),
            )
            scrollTo("leave.person.ollie")
            rule.onNodeWithTag("leave.person.ollie").assertUsable().performClick()
            // iOS `teamPersonRow` (HolidayView.swift:1096–1104): the initials in a fixed 38 pt circle and the name, neither
            // with a line limit or a scale; in the circle a cut ends in "…".
            rule.onNodeWithTag("leave.person.ollie.initials", useUnmergedTree = true).assertTextMatchesIosLimit(lines = Int.MAX_VALUE, ellipsis = true, iosBreaksLongWords = true)
            rule.onNodeWithTag("leave.person.ollie.name", useUnmergedTree = true).assertTextMatchesIosLimit(lines = Int.MAX_VALUE, ellipsis = false, iosBreaksLongWords = true)
            // The iPhone's chevron, drawn whole beside the name at every size and seen on the dark card.
            rule.onNodeWithTag("leave.person.ollie.chevron", useUnmergedTree = true).assertUsable()
            if (condition.dark) rule.onNodeWithTag("leave.person.ollie.chevron", useUnmergedTree = true).assertStandsOutInDark()
        }
        val times = PhoneCondition.entries.size
        assertEquals(List(times) { listOf(-1, 1) }.flatten(), teamMonths)
        assertEquals(List(times) { "ollie" }, opened)
    }

    /**
     * iOS `HolidayView`'s section headings are `.title3` rounded, bold (HolidayView.swift:756/875/1041/1406/1438): drawn in
     * Nunito ([PPFont.Rounded]), bold. Typography only, no rule.
     */
    @Test fun theSectionHeadingsAreRoundedAsOnTheIphone() {
        show(ready())
        heading("Calendar")
        for (title in listOf("Upcoming leave", "Your requests")) {
            rule.onNodeWithTag("leave.screen").performScrollToNode(hasText(title, substring = false))
            heading(title)
        }
    }

    @Test fun theTeamSectionHeadingsAreRoundedAsOnTheIphone() {
        show(ready(page = LeavePage.Team))
        for (title in listOf("Waiting for you", "Who is off, and when", "Your team")) {
            rule.onNodeWithTag("leave.screen").performScrollToNode(hasText(title, substring = false))
            heading(title)
        }
    }

    private fun heading(text: String) {
        val node = rule.onNode(hasText(text, substring = false), useUnmergedTree = true).fetchSemanticsNode()
        val layouts = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action!!(layouts)
        val style = layouts.single().layoutInput.style
        assertEquals("\"$text\" is rounded", PPFont.Rounded, style.fontFamily)
        assertEquals("\"$text\" is bold", FontWeight.Bold, style.fontWeight)
    }

    private val listCalls = mutableListOf<String>()
    private val listActions = TeamListActions(onSearch = { listCalls += "search $it" }, onSort = { listCalls += "sort $it" }, onTrade = { listCalls += "trade $it" })

    private fun showTeam(ui: LeaveUi) = rule.setContentWithoutKeyboard { AnnualLeaveContent(ui, onPage = {}, onMonth = {}, teamList = listActions) }

    /** iOS `teamHero`'s third tile, and a dash while somebody's balance is not in. */
    @Test fun daysBookedShowsOnceEverybodysBalanceIsIn() {
        var ui by mutableStateOf(ready(page = LeavePage.Team))
        rule.setContent { AnnualLeaveContent(ui, onPage = {}, onMonth = {}) }
        rule.onNodeWithTag("leave.teamHero.daysBooked", useUnmergedTree = true).assertTextEquals("18.5")
        rule.onNodeWithTag("leave.teamHero.people", useUnmergedTree = true).assertTextEquals("4")
        ui = ui.copy(teamHero = teamHeroUi.copy(tiles = teamHeroUi.tiles.map { if (it.key == "daysBooked") it.copy(value = null) else it }))
        rule.onNodeWithTag("leave.teamHero.daysBooked", useUnmergedTree = true).assertTextEquals("–").assertContentDescriptionEquals("Not known yet")
    }

    /** iOS `teamPersonRow`: the trade under the name, then days left out of the allowance, or the days taken without one. */
    @Test fun aTeamPersonShowsTheirTradeAndBalance() {
        val people = listOf(
            ollie,
            TeamPersonRow("bob", "Bob Fox", "General", TeamRowBalance("3", hasAllowance = false, allowance = null, over = false)),
            TeamPersonRow("amy", "Amy Ash", "Plumber", TeamRowBalance("-2", hasAllowance = true, allowance = "26", over = true)),
            TeamPersonRow("cat", "Cat Coe", "Plumber"),
        )
        showTeam(ready(page = LeavePage.Team, people = people))
        fun text(tag: String, value: String) {
            scrollTo("leave.person.${tag.substringBefore('.')}")
            rule.onNodeWithTag("leave.person.$tag", useUnmergedTree = true).assertTextEquals(value)
        }
        text("ollie.trade", "Electrician")
        text("ollie.balance", "12.5")
        text("ollie.balanceNote", "of 25 left")
        text("bob.balance", "3")
        text("bob.balanceNote", "Days taken this leave year")
        text("amy.balance", "-2")
        text("amy.balanceNote", "of 26 left")
        scrollTo("leave.person.cat")
        rule.onNodeWithTag("leave.person.cat.balance", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun searchSortAndTradeAreAskedFor() {
        showTeam(ready(page = LeavePage.Team))
        scrollTo("leave.searchNameOrTrade")
        rule.onNodeWithTag("leave.searchNameOrTrade").performTextInput("ele")
        rule.onNodeWithTag("leave.sortBy").assertTextEquals("First name").performClick()
        rule.onNodeWithTag("leave.sortBy.surname").performClick()
        rule.onNodeWithTag("leave.trade").assertTextEquals("All trades").performClick()
        rule.onNodeWithTag("leave.trade.Plumber").performClick()
        rule.onNodeWithTag("leave.trade").performClick()
        rule.onNodeWithTag("leave.trade.all").performClick()
        assertEquals(listOf("search ele", "sort surname", "trade Plumber", "trade null"), listCalls)
    }

    /** Known issue #1162: the tab keeps its page's saved state, but its list starts again at each visit; the box must not still say the last search. */
    @Test fun theSearchBoxStartsAgainWithTheList() {
        var ui by mutableStateOf(ready(page = LeavePage.Team))
        val search = TeamListActions(onSearch = { ui = ui.copy(team = ui.team.copy(query = ui.team.query.copy(search = it))) })
        val tester = StateRestorationTester(rule)
        tester.setContentWithoutKeyboard { AnnualLeaveContent(ui, onPage = {}, onMonth = {}, teamList = search) }
        scrollTo("leave.searchNameOrTrade")
        rule.onNodeWithTag("leave.searchNameOrTrade").performTextInput("ele")
        rule.onNodeWithTag("leave.searchNameOrTrade").assertTextContains("ele")
        ui = ready(page = LeavePage.Team)
        tester.emulateSavedInstanceStateRestore()
        scrollTo("leave.searchNameOrTrade")
        rule.onNodeWithText("ele").assertDoesNotExist()
    }

    @Test fun nobodyMatchingSaysHowToSeeTheTeam() {
        val ui = ready(page = LeavePage.Team)
        showTeam(ui.copy(team = ui.team.copy(people = emptyList(), teamIsEmpty = false)))
        scrollTo("leave.people.empty")
        rule.onNodeWithText("No one on the team matches those filters. Clear the trade or search to see your team.").assertIsDisplayed()
    }

    @Test fun theListAndTheBalancesSayWhenTheRulesDidNotLoad() {
        val ui = ready(page = LeavePage.Team)
        showTeam(ui.copy(team = ui.team.copy(people = emptyList(), rulesUnavailable = true, balancesUnavailable = true)))
        scrollTo("leave.people.rulesUnavailable")
        rule.onNodeWithTag("leave.people.rulesUnavailable").assertIsDisplayed()
        rule.onNodeWithTag("leave.people.balancesUnavailable").assertExists()
        rule.onNodeWithTag("leave.people.empty").assertDoesNotExist()
    }

    /** iOS `teamRequestCard`: the trade under the name, "Remaining after" between the dates and "Also off". */
    @Test fun aWaitingRequestShowsTheTradeAndWhatIsLeftAfterIt() {
        showTeam(ready(page = LeavePage.Team).copy(waiting = listOf(waiting.copy(trade = "Electrician", remainingAfter = "Remaining after: 12 of 25"))))
        rule.onNodeWithTag("leave.waiting.h2.trade", useUnmergedTree = true).assertTextEquals("Electrician")
        rule.onNodeWithTag("leave.waiting.h2.remainingAfter", useUnmergedTree = true).assertTextEquals("Remaining after: 12 of 25")
    }

    @Test fun theTeamListIsUsableUnderEachCondition() {
        rule.showUnderEachCondition(content = { AnnualLeaveContent(ready(page = LeavePage.Team), onPage = {}, onMonth = {}, teamList = listActions) }) {
            listOf("leave.searchNameOrTrade", "leave.sortBy", "leave.trade", "leave.person.ollie").forEach { tag ->
                scrollTo(tag)
                rule.onNodeWithTag(tag).assertUsable()
            }
        }
    }

    /** Known issue #792: the team's list and its balances each have a Try again. */
    @Test fun theTeamsListAndBalancesHaveATryAgain() {
        var asks = 0
        val ui = ready(page = LeavePage.Team)
        rule.setContent {
            CompositionLocalProvider(LocalAskAgain provides { asks++ }) {
                AnnualLeaveContent(ui.copy(team = ui.team.copy(people = emptyList(), rulesUnavailable = true, balancesUnavailable = true)), onPage = {}, onMonth = {}, teamList = listActions)
            }
        }
        for (tag in listOf("leave.people.balances.retry", "leave.people.retry")) {
            scrollTo(tag)
            rule.onNodeWithTag(tag).performClick()
        }
        assertEquals(2, asks)
    }

    /** Known issue #1227: leave this phone had never read was "nothing upcoming" and nobody away. */
    @Test fun leaveThatWasNotReadIsNotNoLeave() {
        var ui by mutableStateOf(ready().copy(leaveUnread = NotRead.WAITING, upcoming = emptyList(), requests = emptyList(), waiting = emptyList(), waitingCount = 0))
        rule.setContent { WithSignal(online = false) { AnnualLeaveContent(ui, onPage = {}, onMonth = {}) } }
        scrollTo("leave.notRead")
        rule.onNodeWithTag("leave.notRead").assertIsDisplayed()
        rule.onNodeWithTag("leave.upcoming.empty").assertDoesNotExist()
        rule.onNodeWithTag("leave.requests.empty").assertDoesNotExist()
        rule.onNodeWithText(upcomingWords.title).assertDoesNotExist()
        rule.runOnIdle { ui = ui.copy(page = LeavePage.Team) }
        rule.onNodeWithTag("leave.notRead").assertIsDisplayed()
        rule.onNodeWithTag("leave.awayToday").assertDoesNotExist()
        rule.onNodeWithTag("leave.teamCalendar").assertDoesNotExist()
        rule.onNodeWithTag("leave.waiting.empty").assertDoesNotExist()
        scrollTo("leave.person.ollie")
        rule.onNodeWithTag("leave.person.ollie").assertExists()
    }
}
