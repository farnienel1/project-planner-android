package us.projectplanner.android.ui.schedule

import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.data.GridCell
import us.projectplanner.android.data.GridRow

/**
 * Slice S8: on the job's Scheduling grid, a firm's empty day opens Schedule subcontractor only when `canWriteBooking`
 * allowed a new firm booking on the job (iOS `openSchedulingBooking` → `scheduleDay(subcontractor: true)`). The
 * permission itself is the rulebook's; this checks the tiles follow it and nothing else.
 */
class BookSubTileTest {
    private val week = listOf("2026-12-14", "2026-12-15", "2026-12-16")
    private val firm = GridRow("s:F1", "Acme Roofing", unresolved = false, cells = week.map { GridCell(it, null, null) })

    @Test fun emptyDaysOpenWhenTheRulebookAllowsBooking() {
        val tiles = JobSchedulingViewModel.row(firm, bookEmpty = true).tiles
        assertEquals(week, tiles.filter { it.opens }.map { it.dayKey })
    }

    @Test fun emptyDaysStayShutWhenItDoesNot() {
        val tiles = JobSchedulingViewModel.row(firm).tiles
        assertEquals(emptyList<String>(), tiles.filter { it.opens }.map { it.dayKey })
    }
}
