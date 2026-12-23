package us.projectplanner.android.ui.schedule

import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.EditableBooking
import us.projectplanner.android.data.GridBooking
import us.projectplanner.android.data.GridCell
import us.projectplanner.android.data.GridRow
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.rulebook.JobScheduleDay
import us.projectplanner.android.rulebook.JobScheduleDayGroup
import us.projectplanner.android.rulebook.JobScheduleDayRow

/**
 * The job page's day list (A29, P157): the rulebook's days (`jobScheduleDayList`) with the grid's names, the pending mark
 * and the tap on each row. The order, counts, overtime and groups are never worked out again here.
 */
class JobDayListTest {
    private val days = listOf("2026-12-07", "2026-12-08", "2026-12-09")

    private fun booking(collection: String, id: String) =
        GridBooking(EditableBooking(collection, id, JsonObject(emptyMap())), JsonObject(emptyMap()), "07:30", "16:00", "8h")

    private fun row(key: String, name: String, vararg onDays: Pair<String, List<GridBooking>>) =
        GridRow(key, name, unresolved = false, cells = days.map { d -> GridCell(d, null, null, onDays.firstOrNull { it.first == d }?.second.orEmpty()) },
            listed = onDays.flatMap { it.second }.map { it.booking.collection to it.booking.id }.toSet())

    private val ann = row("ann", "Ann", "2026-12-08" to listOf(booking(BookingCollection.LABOUR, "l1"), booking(BookingCollection.MANAGER_SCHEDULE, "m1")))
    private val bob = row("bob", "Bob", "2026-12-08" to listOf(booking(BookingCollection.LABOUR, "l2")))
    private val firm = row("sub:f1", "Steele Roofing", "2026-12-08" to listOf(booking(BookingCollection.SUBCONTRACTOR, "s1")))

    private fun ruled(collection: String, id: String, times: String = "07:30–16:00", hours: String? = "8h", overtime: Boolean = false, group: JobScheduleDayGroup? = null, starts: Boolean = false) =
        JobScheduleDayRow(collection, id, times, hours, overtime, group, starts)

    private val group = JobScheduleDayGroup("G-1", "Group booking · 2 people")

    /** The rulebook puts Bob before Ann in the group: the grid's order (Ann first) must not win. */
    private val list = listOf(
        JobScheduleDay("2026-12-07", "Mon · 7 Dec", isToday = false, countText = "No bookings", overtimeText = null, rows = emptyList()),
        JobScheduleDay(
            "2026-12-08", "Tue · 8 Dec · Today", isToday = true, countText = "4 booked", overtimeText = "+2h OT (x1.5)",
            rows = listOf(
                ruled(BookingCollection.MANAGER_SCHEDULE, "m1"),
                ruled(BookingCollection.LABOUR, "l2", "07:30–18:00 · no break", "11h (8h + 2h × 1.5)", overtime = true, group = group, starts = true),
                ruled(BookingCollection.LABOUR, "l1", group = group),
                ruled(BookingCollection.SUBCONTRACTOR, "s1", hours = null),
            ),
        ),
        JobScheduleDay("2026-12-09", "Wed · 9 Dec", isToday = false, countText = "No bookings", overtimeText = null, rows = emptyList()),
    )

    private fun build(grid: List<GridRow> = listOf(ann, bob, firm), editable: Set<String> = emptySet(), pending: (String, String) -> Boolean = { _, _ -> false }) =
        JobDayList.days(list, grid, editable, pending)

    @Test fun theDaysAreTheRulebooksWordForWord() {
        val out = build()
        assertEquals(days, out.map { it.dayKey })
        assertEquals(listOf(false, true, false), out.map { it.today })
        assertEquals(listOf("Mon · 7 Dec", "Tue · 8 Dec · Today", "Wed · 9 Dec"), out.map { it.title })
        assertEquals(listOf("No bookings", "4 booked", "No bookings"), out.map { it.countText })
        assertEquals(listOf(null, "+2h OT (x1.5)", null), out.map { it.overtimeText })
        assertTrue(out[0].rows.isEmpty())
    }

    @Test fun theRowsKeepTheRulebooksOrderWithTheGridsNames() {
        val rows = build()[1].rows
        assertEquals(listOf("managerSiteBookings/m1", "bookings/l2", "bookings/l1", "subcontractorBookings/s1"), rows.map { it.key })
        assertEquals(listOf("Ann", "Bob", "Ann", "Steele Roofing"), rows.map { it.name })
        assertEquals(listOf("ann", "bob", "ann", "sub:f1"), rows.map { it.rowKey })
    }

    /** "4 booked" stands over four rows, also when no tile can open one of them. */
    @Test fun aBookingNoTileOpensIsStillARow() {
        val closed = bob.copy(cells = bob.cells.map { it.copy(bookings = emptyList()) })
        val rows = build(listOf(ann, closed, firm), editable = setOf("bookings/l1"))[1].rows
        assertEquals(listOf("Ann", "Bob", "Ann", "Steele Roofing"), rows.map { it.name })
        assertFalse(rows[1].opens)
    }

    @Test fun theRowsCarryTheRulebooksWordsUnchanged() {
        val rows = build()[1].rows.associateBy { it.key }
        val bobRow = rows.getValue("bookings/l2")
        assertEquals("07:30–18:00 · no break", bobRow.times)
        assertEquals("11h (8h + 2h × 1.5)", bobRow.hours)
        assertTrue(bobRow.overtime)
        // A firm has no hours; overtime is never marked on one.
        assertEquals(null, rows.getValue("subcontractorBookings/s1").hours)
        assertFalse(rows.getValue("subcontractorBookings/s1").overtime)
    }

    @Test fun theGroupsHeaderIsOnItsFirstRowOnly() {
        assertEquals(listOf(null, "Group booking · 2 people", null, null), build()[1].rows.map { it.groupHeader })
    }

    /** Every booking of a group leaves it when its edit is saved; a booking in no group, or on another day, does not. */
    @Test fun whichBookingsStandInAGroup() {
        assertTrue(JobDayList.inGroup(list, "2026-12-08", "bookings/l2"))
        assertTrue(JobDayList.inGroup(list, "2026-12-08", "bookings/l1"))
        assertFalse(JobDayList.inGroup(list, "2026-12-08", "managerSiteBookings/m1"))
        assertFalse(JobDayList.inGroup(list, "2026-12-07", "bookings/l1"))
        assertFalse(JobDayList.inGroup(emptyList(), "2026-12-08", "bookings/l1"))
    }

    /** Who from the firm is booked: the grid's own answer (`resolveSubcontractorBookingPeople`), untouched; nobody else has any. */
    @Test fun aFirmsRowCarriesThePeopleItsBookingNames() {
        val named = firm.copy(cells = firm.cells.map { c -> c.copy(bookings = c.bookings.map { it.copy(people = listOf("Sam Steele", "Ann Steele")) }) })
        assertEquals(listOf(emptyList(), emptyList(), emptyList(), listOf("Sam Steele", "Ann Steele")), build(listOf(ann, bob, named))[1].rows.map { it.people })
    }

    @Test fun aRowOpensOnlyWhenTheRulebookLetsYouEditIt() {
        val rows = build(editable = setOf("bookings/l1")).flatMap { it.rows }.associateBy { it.key }
        assertTrue(rows.getValue("bookings/l1").opens)
        assertFalse(rows.getValue("bookings/l2").opens)
        assertFalse(rows.getValue("managerSiteBookings/m1").opens)
    }

    @Test fun pendingIsAskedForLabourAndManagerBookingsButNeverAFirms() {
        val asked = mutableListOf<Pair<String, String>>()
        val rows = build(pending = { c, id -> asked += c to id; true }).flatMap { it.rows }.associateBy { it.key }
        assertTrue(rows.getValue("bookings/l1").pending)
        assertTrue(rows.getValue("managerSiteBookings/m1").pending)
        assertFalse(rows.getValue("subcontractorBookings/s1").pending)
        assertFalse(asked.any { it.first == BookingCollection.SUBCONTRACTOR })
    }

    @Test fun todayStartsOpenAndADayToggles() {
        assertEquals(listOf("2026-12-08"), JobDayList.initiallyOpen(days, "2026-12-08"))
        assertEquals(emptyList<String>(), JobDayList.initiallyOpen(days, "2026-12-14"))
        val opened = JobDayList.toggle(listOf("2026-12-08"), "2026-12-07")
        assertEquals(listOf("2026-12-08", "2026-12-07"), opened)
        assertEquals(listOf("2026-12-07"), JobDayList.toggle(opened, "2026-12-08"))
    }

    @Test fun theOpenDaysStartAgainOnlyForANewWeek() {
        assertTrue(JobDayList.startsAgain(null, "2026-12-07"))
        // A reload of the same week (through Loading) keeps them.
        assertFalse(JobDayList.startsAgain("2026-12-07", null))
        assertFalse(JobDayList.startsAgain("2026-12-07", "2026-12-07"))
        assertTrue(JobDayList.startsAgain("2026-12-07", "2026-12-14"))
    }
}
