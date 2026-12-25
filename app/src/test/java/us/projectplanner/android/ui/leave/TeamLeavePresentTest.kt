package us.projectplanner.android.ui.leave

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.data.AnnualLeaveState
import us.projectplanner.android.data.HolidayStatus
import us.projectplanner.android.data.LeaveBalance
import us.projectplanner.android.data.LeaveRecordWords
import us.projectplanner.android.data.TeamDayEntry
import us.projectplanner.android.data.TeamFigures
import us.projectplanner.android.data.TeamHeroCounts
import us.projectplanner.android.data.TeamLeaveBasis
import us.projectplanner.android.data.TeamListPerson
import us.projectplanner.android.data.TeamListQuery
import us.projectplanner.android.data.TeamListing
import us.projectplanner.android.data.TeamPersonBalance
import us.projectplanner.android.rulebook.LeavePhoneList
import us.projectplanner.android.rulebook.LeavePhoneLists
import us.projectplanner.android.rulebook.LeaveRowStatusAnswer
import us.projectplanner.android.rulebook.LeaveTeamRow
import us.projectplanner.android.rulebook.TeamLeaveHero
import us.projectplanner.android.rulebook.TeamLeaveSoon
import us.projectplanner.android.rulebook.TeamLeaveTile

/** The Team page (parity A62) from [us.projectplanner.android.data.AnnualLeaveData]'s answer: every word, count and colour the rulebook's (1.144.0, P20). */
class TeamLeavePresentTest {
    private fun obj(vararg pairs: Pair<String, String>) = JsonObject(pairs.associate { it.first to JsonPrimitive(it.second) })

    private val pending = LeaveRowStatusAnswer("pending", "Awaiting approval", "amber")

    /** iOS `teamRequestCard`: the days, a half day's slot, the day count; a full day names no slot. */
    @Test fun aWaitingCardIsTheRulebooksWords() {
        val days = LeaveRecordWords("Mon 7 Dec – Fri 11 Dec", "5 days", "Full day", pending, 5.0)
        assertEquals(
            LeaveRow("h1", "Ollie Op", "Mon 7 Dec – Fri 11 Dec · 5 days", cancellation = false, alsoOff = "Also off: Bob Fox"),
            AnnualLeaveViewModel.row(obj("id" to "h1", "timeSlot" to "FULL DAY"), "Ollie Op", days, "Also off: Bob Fox"),
        )
        val morning = AnnualLeaveViewModel.row(obj("id" to "h2", "timeSlot" to "AM"), null, LeaveRecordWords("Fri 18 Dec", "0.5 days", "AM", pending, 0.5), "")
        assertEquals("Fri 18 Dec · AM · 0.5 days", morning.dates)
        // Nobody else off: no line at all, never an empty one.
        assertNull(morning.alsoOff)
    }

    /** The tag follows the rulebook's `leaveRowStatus`, not the record's own flag. */
    @Test fun aCancellationIsWhatTheRulebookCallsOne() {
        val cancelling = LeaveRecordWords("Wed 30 Dec", "0.5 days", "PM", LeaveRowStatusAnswer("cancelling", "Cancellation pending", "amber"), 0.5)
        assertEquals(true, AnnualLeaveViewModel.row(obj("id" to "h4", "timeSlot" to "PM"), null, cancelling, "").cancellation)
        val flagged = JsonObject(obj("id" to "h5") + ("cancellationRequested" to JsonPrimitive(true)))
        assertEquals(false, AnnualLeaveViewModel.row(flagged, null, LeaveRecordWords("Wed 30 Dec", "1 day", "Full day", pending, 1.0), "").cancellation)
    }

    @Test fun theTeamCalendarKeepsTheRulebooksColoursAndWords() {
        val ollie = obj("id" to "ollie", "displayName" to "Ollie Op")
        val bob = obj("id" to "op-bob", "name" to "Bob Fox")
        val state = AnnualLeaveState.Ready(
            todayKey = "2026-12-08", yearStartKey = "2026-01-01", yearEndKey = "2026-12-31", mine = emptyList(), monthKey = "2026-12", dayKinds = emptyMap(),
            teamVisible = true, teamPeople = listOf(ollie, bob), waiting = emptyList(), teamEmptyMessage = "", teamMonthKey = "2026-12",
            teamDays = mapOf(
                "2026-12-08" to emptyList(),
                "2026-12-11" to listOf(TeamDayEntry(ollie, "approvedFull", "FULL DAY"), TeamDayEntry(bob, "pendingHalf", "PM")),
            ),
            teamDayColours = mapOf("2026-12-08" to "none", "2026-12-11" to "teamManyPending"),
            teamDayTitles = mapOf("2026-12-08" to "Tue 8 Dec", "2026-12-11" to "Fri 11 Dec"),
            teamSoon = TeamLeaveSoon(emptyList(), listOf("ollie"), 0, 1, "1 soon"), yearLabel = "Jan 2026 – Dec 2026", waitingWords = emptyMap(), alsoOff = emptyMap(),
            users = emptyList(), balance = LeaveBalance.Loading, bankHolidays = emptyMap(), bankHolidayStatus = HolidayStatus.Loaded, fromCache = false, failedSources = 0,
            lists = LeavePhoneLists(LeavePhoneList("", "", "", emptyList()), LeavePhoneList("", "", "", emptyList())), dayColours = emptyMap(),
            teamSpokenDays = mapOf("2026-12-11" to "11 December 2026"),
        )
        assertEquals(
            listOf(
                TeamDayCell("2026-12-08", 8, "Tue 8 Dec", emptyList(), isToday = true, colour = "none"),
                TeamDayCell(
                    "2026-12-11", 11, "Fri 11 Dec", listOf(TeamOff("Ollie Op", "Full day", pending = false), TeamOff("Bob Fox", "PM", pending = true)),
                    isToday = false, colour = "teamManyPending", spokenDate = "11 December 2026",
                ),
            ),
            AnnualLeaveViewModel.teamCells(state),
        )
    }

    private val zoe = TeamListPerson("zoe", LeaveTeamRow("Zoe Adams", "Operative · No email", "Plumber", "Zoe", "Adams"))
    private val ann = TeamListPerson("ann", LeaveTeamRow("Ann Lee", "Operative · No email", "Electrician", "Ann", "Lee"))
    private val counts = TeamHeroCounts(awayToday = 1, soon = 2, waiting = 1, people = 2, yearLabel = "Jan 2026 – Dec 2026")

    private fun hero(booked: String) = TeamLeaveHero(
        "TEAM · Jan 2026 – Dec 2026", "1", "Away today", 0.5, "2 soon",
        listOf(TeamLeaveTile("requestsWaiting", "Requests waiting", "1"), TeamLeaveTile("people", "People", "2"), TeamLeaveTile("daysBooked", "Days booked", booked)),
    )

    private val basis = TeamLeaveBasis(
        viewer = obj("id" to "mia"), people = listOf(zoe, ann), users = emptyList(), defaults = obj(), todayKey = "2026-12-08",
        records = mapOf("ann" to listOf(obj("id" to "h1"))), waiting = emptyMap(), hero = hero("0"), heroCounts = counts,
    )
    private val annsBalance = TeamPersonBalance(hasAllowance = true, remaining = 12.5, taken = 10.5, allowance = 25.0, figureText = "12.5", allowanceText = "25")

    private fun figures(known: Boolean = true) =
        TeamFigures.Ready(hero("10.5"), daysBookedKnown = known, balances = mapOf("ann" to annsBalance), missing = !known, remainingAfter = emptyMap())

    /** The people and their order are `annualLeaveTeamFilter`'s; the balance is matched up by id, and nobody gets a made-up one. */
    @Test fun theListIsTheRulebooksOrderWithEachPersonsBalance() {
        val ui = AnnualLeaveViewModel.teamList(basis, AnnualLeaveViewModel.TeamPart(TeamListQuery(), TeamListing(listOf("ann", "zoe"), listOf("Electrician", "Plumber")), figures()))
        assertEquals(
            listOf(TeamPersonRow("ann", "Ann Lee", "Electrician", TeamRowBalance("12.5", hasAllowance = true, allowance = "25", over = false)), TeamPersonRow("zoe", "Zoe Adams", "Plumber")),
            ui.people,
        )
        assertEquals(listOf("Electrician", "Plumber"), ui.trades)
        assertEquals(false, ui.teamIsEmpty)
        assertEquals(false, ui.balancesMissing)
    }

    /** Before the rulebook answers there is no list; without an answer the page says so and never shows "nobody matches". */
    @Test fun anUnansweredListIsNotAnEmptyOne() {
        assertNull(AnnualLeaveViewModel.teamList(basis, AnnualLeaveViewModel.TeamPart(TeamListQuery(), null, TeamFigures.Loading)).people)
        val refused = AnnualLeaveViewModel.teamList(basis, AnnualLeaveViewModel.TeamPart(TeamListQuery(), AnnualLeaveViewModel.NO_LISTING, TeamFigures.RulesUnavailable))
        assertEquals(true, refused.rulesUnavailable)
        assertEquals(true, refused.balancesUnavailable)
    }

    /** Known issue #1227: leave that was not read has the page's own card, not the words of a balance that failed. */
    @Test fun balancesWithoutTheLeaveAreNotSaidTwice() {
        fun missing(read: Boolean) = AnnualLeaveViewModel.teamList(
            basis.copy(leaveRead = read), AnnualLeaveViewModel.TeamPart(TeamListQuery(), TeamListing(listOf("ann"), emptyList()), figures(known = false)),
        ).balancesMissing
        assertEquals(true, missing(read = true))
        assertEquals(false, missing(read = false))
    }

    /** "Days booked" waits for everybody: too low a total is never shown. */
    @Test fun daysBookedIsOnlyShownWhenEverybodysIsIn() {
        fun booked(figures: TeamFigures) = AnnualLeaveViewModel.teamHero(basis, figures)!!.tiles.last()
        assertEquals(TeamTile("daysBooked", "Days booked", "10.5"), booked(figures()))
        assertEquals(TeamTile("daysBooked", "Days booked", null), booked(figures(known = false)))
        assertEquals(TeamTile("daysBooked", "Days booked", null), booked(TeamFigures.Loading))
        val hero = AnnualLeaveViewModel.teamHero(basis, TeamFigures.Loading)!!
        assertEquals(listOf("1", "2"), hero.tiles.take(2).map { it.value })
        assertEquals(0.5f, hero.ring)
        assertNull(AnnualLeaveViewModel.teamHero(null, TeamFigures.Loading))
    }

    @Test fun aRequestIsThePersonsWhoseRecordsHoldIt() {
        assertEquals(ann, basis.personOf("h1"))
        assertNull(basis.personOf("h9"))
    }
}
