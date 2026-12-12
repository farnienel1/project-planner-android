package us.projectplanner.android.ui.leave

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.data.GridCell
import us.projectplanner.android.data.GridRow
import us.projectplanner.android.data.PersonLeaveState
import us.projectplanner.android.ui.components.PageState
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

    @Test fun myLeaveCellsAreShadedFromTheRulebooksDays() {
        val cells = AnnualLeaveViewModel.dayCells(december, "2026-12-08", weekendDayKeys = canned)
        assertEquals(canned, cells.filter { it.isWeekend }.map { it.dayKey }.toSet())
        // No answer given: nothing is shaded, never a guess.
        assertEquals(emptyList<String>(), AnnualLeaveViewModel.dayCells(december, "2026-12-08").filter { it.isWeekend }.map { it.dayKey })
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
        )
        val page = (PersonLeaveViewModel.present(state) as PageState.Ready).value as PersonLeavePage.Shown
        assertEquals(canned, page.days.filter { it.isWeekend }.map { it.dayKey }.toSet())
    }

    @Test fun jobGridTilesAreShadedFromTheRulebooksDays() {
        val week = listOf("2026-12-07", "2026-12-08", "2026-12-09", "2026-12-10", "2026-12-11", "2026-12-12", "2026-12-13")
        val row = GridRow("p:ollie", "Ollie Op", unresolved = false, cells = week.map { GridCell(it, null, null) })
        val tiles = JobSchedulingViewModel.row(row, weekend = canned).tiles
        assertEquals(listOf("2026-12-09", "2026-12-12"), tiles.filter { it.weekend }.map { it.dayKey })
        assertEquals(emptyList<String>(), JobSchedulingViewModel.row(row).tiles.filter { it.weekend }.map { it.dayKey })
    }
}
