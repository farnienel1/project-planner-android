package us.projectplanner.android.ui.schedule

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.GridCell
import us.projectplanner.android.data.GridRow

/**
 * Which grid tiles open Quick Add (slice S6; iOS `openSchedulingBooking`): an empty tile (no booking, no leave mark) on
 * a resolved person's row, only once the screen has the day's spoken words (given only when `canWriteBooking` allows a
 * labour booking on the job). Plumbing only: every answer here is already the rulebook's.
 */
class GridQuickAddTileTest {
    private val leave = JsonObject(mapOf("label" to JsonPrimitive("AL")))
    private val booked = JsonObject(mapOf("tone" to JsonPrimitive("standard"), "headline" to JsonPrimitive("8h")))

    private fun row(unresolved: Boolean = false) = GridRow(
        key = "op:1",
        name = "Ann Ay",
        unresolved = unresolved,
        cells = listOf(GridCell(MON, null, null), GridCell(TUE, booked, null), GridCell(WED, null, leave)),
    )

    private val spoken = mapOf(MON to "14 Dec 2026", TUE to "15 Dec 2026", WED to "16 Dec 2026")

    @Test
    fun onlyTheEmptyTileOpensQuickAdd() {
        val tiles = JobSchedulingViewModel.row(row(), spoken = spoken).tiles
        assertEquals(listOf(true, false, false), tiles.map { it.quickAdd })
        assertEquals("14 Dec 2026", tiles.first().spokenDay)
    }

    @Test
    fun anUnresolvedRowHasNoQuickAdd() {
        assertTrue(JobSchedulingViewModel.row(row(unresolved = true), spoken = spoken).tiles.none { it.quickAdd })
        assertFalse(JobSchedulingViewModel.quickAddRow(row(unresolved = true), listOf(row(unresolved = true))))
    }

    @Test
    fun withoutTheSpokenDaysNoTileOpensQuickAdd() {
        val tiles = JobSchedulingViewModel.row(row()).tiles
        assertTrue(tiles.none { it.quickAdd })
        assertNull(tiles.first().spokenDay)
    }

    @Test
    fun aFirmsRowIsNotAPersonsRow() {
        val firm = GridRow("sub:F1", "Acme Ltd", unresolved = false, cells = listOf(GridCell(MON, null, null)))
        assertFalse(JobSchedulingViewModel.quickAddRow(firm, listOf(row())))
        assertTrue(JobSchedulingViewModel.quickAddRow(row(), listOf(row())))
    }

    @Test
    fun anEmptyTileHasNoBookingAndNoLeave() {
        assertTrue(JobSchedulingViewModel.emptyTile(GridCell(MON, null, null)))
        assertFalse(JobSchedulingViewModel.emptyTile(GridCell(TUE, booked, null)))
        assertFalse(JobSchedulingViewModel.emptyTile(GridCell(WED, null, leave)))
    }

    private companion object {
        const val MON = "2026-12-14"
        const val TUE = "2026-12-15"
        const val WED = "2026-12-16"
    }
}
