package us.projectplanner.android.ui.schedule

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.GridCell
import us.projectplanner.android.data.GridRow

/**
 * On the job's Scheduling grid, a person's leave day with no booking opens Schedule booking only when `canWriteBooking`
 * allows a new labour booking on the job (iOS `openSchedulingBooking`: an `.annualLeave` tile skips Quick Add and asks
 * `ScheduleGridTapGate.scheduleDay(subcontractor: false)` → `showingScheduleOperative`). The permission and the leave
 * mark are the rulebook's (`canWriteBooking`, `jobScheduleLeaveMarks`); this checks the tiles follow them and nothing else.
 */
class LeaveDayTileTest {
    private val leave = JsonObject(mapOf("label" to JsonPrimitive("AL")))
    private val booked = JsonObject(mapOf("tone" to JsonPrimitive("standard"), "headline" to JsonPrimitive("8h")))

    private val person = GridRow(
        key = "op:1",
        name = "Ann Ay",
        unresolved = false,
        cells = listOf(GridCell(MON, null, null), GridCell(TUE, booked, leave), GridCell(WED, null, leave)),
    )

    @Test fun onlyTheLeaveDayWithNoBookingOpensWhenBookingIsAllowed() {
        val tiles = JobSchedulingViewModel.row(person, bookLeave = true).tiles
        // Monday is empty (Quick Add's, not on here); Tuesday's tile is a booking this viewer may not edit.
        assertEquals(listOf(WED), tiles.filter { it.opens }.map { it.dayKey })
        assertTrue(tiles.none { it.quickAdd })
    }

    @Test fun theLeaveDayStaysShutWhenBookingIsNotAllowed() {
        assertTrue(JobSchedulingViewModel.row(person).tiles.none { it.opens })
    }

    @Test fun theRuleIsNoBookingLeaveAndPermission() {
        assertTrue(GridEditRouting.opensScheduleBooking(noBooking = true, onLeave = true, mayBookPeople = true))
        assertFalse(GridEditRouting.opensScheduleBooking(noBooking = false, onLeave = true, mayBookPeople = true))
        assertFalse(GridEditRouting.opensScheduleBooking(noBooking = true, onLeave = false, mayBookPeople = true))
        assertFalse(GridEditRouting.opensScheduleBooking(noBooking = true, onLeave = true, mayBookPeople = false))
    }

    private companion object {
        const val MON = "2026-12-14"
        const val TUE = "2026-12-15"
        const val WED = "2026-12-16"
    }
}
