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
 * a resolved person's row that [QuickAddTiles.people] allows, with the rulebook's `scheduleEmptyDayLabel` as what
 * TalkBack reads. Plumbing only: every answer here is already the rulebook's.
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

    private val labels = mapOf(MON to "Ann Ay, Monday 14 December, not booked. Quick add a booking.")

    @Test
    fun onlyTheEmptyTileOpensQuickAdd() {
        val tiles = JobSchedulingViewModel.row(row(), quickAdd = true, emptyLabels = labels).tiles
        assertEquals(listOf(true, false, false), tiles.map { it.quickAdd })
        assertEquals("Ann Ay, Monday 14 December, not booked. Quick add a booking.", tiles.first().emptyLabel)
        assertNull(tiles[1].emptyLabel)
    }

    @Test
    fun anUnresolvedRowHasNoQuickAdd() {
        assertTrue(JobSchedulingViewModel.row(row(unresolved = true), quickAdd = true).tiles.none { it.quickAdd })
    }

    @Test
    fun aRowQuickAddDoesNotBookOpensNoTile() {
        val tiles = JobSchedulingViewModel.row(row(), emptyLabels = labels).tiles
        assertTrue(tiles.none { it.quickAdd })
        // The label is still read: the rulebook words it without "Quick add" for such a row.
        assertEquals(labels[MON], tiles.first().emptyLabel)
    }

    @Test
    fun anEmptyTileHasNoBookingAndNoLeave() {
        assertTrue(QuickAddTiles.emptyTile(GridCell(MON, null, null)))
        assertFalse(QuickAddTiles.emptyTile(GridCell(TUE, booked, null)))
        assertFalse(QuickAddTiles.emptyTile(GridCell(WED, null, leave)))
    }

    private companion object {
        const val MON = "2026-12-14"
        const val TUE = "2026-12-15"
        const val WED = "2026-12-16"
    }
}
