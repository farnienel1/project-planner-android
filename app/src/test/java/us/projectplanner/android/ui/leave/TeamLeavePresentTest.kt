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
import us.projectplanner.android.rulebook.LeavePersonRows
import us.projectplanner.android.rulebook.LeaveRowStatusAnswer
import us.projectplanner.android.rulebook.TeamLeaveSoon

/** The Team page (parity A62) from [us.projectplanner.android.data.AnnualLeaveData]'s answer: every word, count and colour the rulebook's (1.144.0, P20). */
class TeamLeavePresentTest {
    private fun obj(vararg pairs: Pair<String, String>) = JsonObject(pairs.associate { it.first to JsonPrimitive(it.second) })

    private val pending = LeaveRowStatusAnswer("pending", "Awaiting approval", "amber")

    /** iOS `teamRequestCard`: the days, a half day's slot, the day count; a full day names no slot. */
    @Test fun aWaitingCardIsTheRulebooksWords() {
        val days = LeaveRecordWords("Mon 7 Dec – Fri 11 Dec", "5 days", "Full day", pending)
        assertEquals(
            LeaveRow("h1", "Ollie Op", "Mon 7 Dec – Fri 11 Dec · 5 days", cancellation = false, alsoOff = "Also off: Bob Fox"),
            AnnualLeaveViewModel.row(obj("id" to "h1", "timeSlot" to "FULL DAY"), "Ollie Op", days, "Also off: Bob Fox"),
        )
        val morning = AnnualLeaveViewModel.row(obj("id" to "h2", "timeSlot" to "AM"), null, LeaveRecordWords("Fri 18 Dec", "0.5 days", "AM", pending), "")
        assertEquals("Fri 18 Dec · AM · 0.5 days", morning.dates)
        // Nobody else off: no line at all, never an empty one.
        assertNull(morning.alsoOff)
    }

    /** The tag follows the rulebook's `leaveRowStatus`, not the record's own flag. */
    @Test fun aCancellationIsWhatTheRulebookCallsOne() {
        val cancelling = LeaveRecordWords("Wed 30 Dec", "0.5 days", "PM", LeaveRowStatusAnswer("cancelling", "Cancellation pending", "amber"))
        assertEquals(true, AnnualLeaveViewModel.row(obj("id" to "h4", "timeSlot" to "PM"), null, cancelling, "").cancellation)
        val flagged = JsonObject(obj("id" to "h5") + ("cancellationRequested" to JsonPrimitive(true)))
        assertEquals(false, AnnualLeaveViewModel.row(flagged, null, LeaveRecordWords("Wed 30 Dec", "1 day", "Full day", pending), "").cancellation)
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
            lists = LeavePersonRows(emptyList(), emptyList(), emptyList(), emptyList()), dayColours = emptyMap(),
        )
        assertEquals(
            listOf(
                TeamDayCell("2026-12-08", 8, "Tue 8 Dec", emptyList(), isToday = true, colour = "none"),
                TeamDayCell(
                    "2026-12-11", 11, "Fri 11 Dec", listOf(TeamOff("Ollie Op", "Full day", pending = false), TeamOff("Bob Fox", "PM", pending = true)),
                    isToday = false, colour = "teamManyPending",
                ),
            ),
            AnnualLeaveViewModel.teamCells(state),
        )
    }
}
