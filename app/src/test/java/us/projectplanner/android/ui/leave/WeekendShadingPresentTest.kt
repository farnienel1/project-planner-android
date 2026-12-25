package us.projectplanner.android.ui.leave

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.data.LeaveDayColours
import us.projectplanner.android.data.AnnualLeaveState
import us.projectplanner.android.data.GridCell
import us.projectplanner.android.data.GridRow
import us.projectplanner.android.data.HolidayStatus
import us.projectplanner.android.data.LeaveBalance
import us.projectplanner.android.data.PersonLeaveState
import us.projectplanner.android.data.TeamDayEntry
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.rulebook.LeavePageList
import us.projectplanner.android.rulebook.LeavePersonPageLists
import us.projectplanner.android.rulebook.LeavePhoneList
import us.projectplanner.android.rulebook.LeavePhoneLists
import us.projectplanner.android.rulebook.TeamLeaveSoon
import us.projectplanner.android.ui.schedule.JobSchedulingViewModel

/**
 * Known issue #116: the leave calendars and the job grid shade exactly the days the rulebook's `isWeekendDayKey` named
 * (the data layer's `weekendDayKeys`). The sets here are canned and deliberately odd (a Wednesday, no Sunday), so a
 * Saturday / Sunday worked out in Kotlin would fail.
 */
class WeekendShadingPresentTest {
    private fun obj(vararg pairs: Pair<String, String>) = JsonObject(pairs.associate { it.first to JsonPrimitive(it.second) })

    private val december = (1..31).associate { d -> "2026-12-%02d".format(d) to obj("kind" to "none") }
    private val canned = setOf("2026-12-09", "2026-12-12")

    /** The colours `leaveCalendarDayColour` gave for [canned]: the shading is this answer (1.144.0, P20). */
    private val colours = december.keys.associateWith { LeaveDayColours(if (it in canned) "weekend" else "none", "selected") }

    private val noLists = LeavePhoneLists(LeavePhoneList("", "", "", emptyList()), LeavePhoneList("", "", "", emptyList()))

    @Test fun myLeaveCellsAreShadedFromTheRulebooksDays() {
        val cells = AnnualLeaveViewModel.dayCells(december, "2026-12-08", colours, weekendDayKeys = canned)
        assertEquals(canned, cells.filter { it.isWeekend }.map { it.dayKey }.toSet())
        assertEquals(canned, cells.filter { it.colour == "weekend" }.map { it.dayKey }.toSet())
        // A picked day takes the rulebook's colour for a picked day.
        assertEquals("selected", cells.first { it.dayKey == "2026-12-09" }.copy(isSelected = true).colour)
        // No weekend days given: none is named one, never a guess.
        assertEquals(emptyList<String>(), AnnualLeaveViewModel.dayCells(december, "2026-12-08", colours).filter { it.isWeekend }.map { it.dayKey })
    }

    @Test fun teamMonthCellsAreShadedFromTheRulebooksDays() {
        val state = AnnualLeaveState.Ready(
            todayKey = "2026-12-08",
            yearStartKey = "2026-01-01",
            yearEndKey = "2026-12-31",
            mine = emptyList(),
            monthKey = "2026-12",
            dayKinds = december,
            teamVisible = true,
            teamPeople = emptyList(),
            waiting = emptyList(),
            teamEmptyMessage = "",
            teamMonthKey = "2026-12",
            teamDays = december.keys.associateWith { emptyList<TeamDayEntry>() },
            users = emptyList(),
            balance = LeaveBalance.Loading,
            bankHolidays = emptyMap(),
            bankHolidayStatus = HolidayStatus.Loaded,
            fromCache = false,
            failedSources = 0,
            weekendDayKeys = canned,
            lists = noLists,
            dayColours = colours,
            teamDayColours = colours.mapValues { it.value.plain },
            teamDayTitles = december.keys.associateWith { it },
            teamSoon = TeamLeaveSoon(emptyList(), emptyList(), 0, 0, "0 soon"),
            yearLabel = "",
            waitingWords = emptyMap(),
            alsoOff = emptyMap(),
        )
        assertEquals(canned, AnnualLeaveViewModel.teamCells(state).filter { it.colour == "weekend" }.map { it.dayKey }.toSet())
        // The colour is the rulebook's answer for the day, not the weekend days read beside it.
        val none = state.copy(teamDayColours = december.keys.associateWith { "none" })
        assertEquals(emptyList<String>(), AnnualLeaveViewModel.teamCells(none).filter { it.colour == "weekend" }.map { it.dayKey })
    }

    @Test fun aTeamPersonsCellsAreShadedFromTheRulebooksDays() {
        val state = PersonLeaveState.Ready(
            person = obj("id" to "ollie", "displayName" to "Ollie Op"),
            canOpenReport = false,
            todayKey = "2026-12-08",
            monthKey = "2026-12",
            dayKinds = december,
            records = emptyList(),
            fromCache = false,
            failedSources = 0,
            weekendDayKeys = canned,
            dayColours = colours,
            lists = LeavePageList("", "", emptyList()).let { LeavePersonPageLists(it, it, it) },
            recordWords = emptyMap(),
        )
        val page = (PersonLeaveViewModel.present(state) as PageState.Ready).value as PersonLeavePage.Shown
        assertEquals(canned, page.days.filter { it.isWeekend }.map { it.dayKey }.toSet())
        assertEquals(canned, page.days.filter { it.colour == "weekend" }.map { it.dayKey }.toSet())
    }

    @Test fun jobGridTilesAreShadedFromTheRulebooksDays() {
        val week = listOf("2026-12-07", "2026-12-08", "2026-12-09", "2026-12-10", "2026-12-11", "2026-12-12", "2026-12-13")
        val row = GridRow("p:ollie", "Ollie Op", unresolved = false, cells = week.map { GridCell(it, null, null) })
        val tiles = JobSchedulingViewModel.row(row, weekend = canned).tiles
        assertEquals(listOf("2026-12-09", "2026-12-12"), tiles.filter { it.weekend }.map { it.dayKey })
        assertEquals(emptyList<String>(), JobSchedulingViewModel.row(row).tiles.filter { it.weekend }.map { it.dayKey })
    }
}
