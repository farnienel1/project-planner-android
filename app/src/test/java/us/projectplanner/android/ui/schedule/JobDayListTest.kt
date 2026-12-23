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

/**
 * The job page's day list (A29; iOS `ProjectDetailView.schedulingDayCard`): layout of the grid's bookings only. Every
 * figure comes in from the grid (the rulebook's answers); the list adds no count, total or group.
 */
class JobDayListTest {
    private val days = listOf("2026-12-07", "2026-12-08", "2026-12-09")

    private fun booking(collection: String, id: String, hours: String = "8h", tone: String? = "standard", start: String? = "07:30", end: String? = "16:00") =
        GridBooking(EditableBooking(collection, id, JsonObject(emptyMap())), JsonObject(emptyMap()), start, end, hours, tone)

    private fun row(key: String, name: String, vararg onDays: Pair<String, List<GridBooking>>) =
        GridRow(key, name, unresolved = false, cells = days.map { d -> GridCell(d, null, null, onDays.firstOrNull { it.first == d }?.second.orEmpty()) })

    private val ann = row("ann", "Ann", "2026-12-08" to listOf(booking(BookingCollection.LABOUR, "l1"), booking(BookingCollection.MANAGER_SCHEDULE, "m1", tone = "split")))
    private val bob = row("bob", "Bob", "2026-12-08" to listOf(booking(BookingCollection.LABOUR, "l2", tone = "otOnly")))
    private val firm = row("sub:f1", "Steele Roofing", "2026-12-08" to listOf(booking(BookingCollection.SUBCONTRACTOR, "s1", hours = "07:30–16:00", tone = "standard", start = null, end = null)))

    private fun build(editable: Set<String> = emptySet(), pending: (String, String) -> Boolean = { _, _ -> false }) =
        JobDayList.days(days, "2026-12-08", listOf(ann, bob), listOf(firm), editable, pending)

    @Test fun everyDayOfTheWeekHasACardAndTodayIsMarked() {
        val out = build()
        assertEquals(days, out.map { it.dayKey })
        assertEquals(listOf(false, true, false), out.map { it.today })
        assertTrue(out[0].rows.isEmpty())
        assertTrue(out[2].rows.isEmpty())
    }

    @Test fun managersThenLabourThenFirmsInTheGridsRowOrder() {
        val rows = build()[1].rows
        assertEquals(
            listOf("managerSiteBookings/m1", "bookings/l1", "bookings/l2", "subcontractorBookings/s1"),
            rows.map { it.key },
        )
        assertEquals(listOf("Ann", "Ann", "Bob", "Steele Roofing"), rows.map { it.name })
        assertEquals(listOf("ann", "ann", "bob", "sub:f1"), rows.map { it.rowKey })
    }

    @Test fun theRowsCarryTheRulebooksWordsUnchanged() {
        val rows = build()[1].rows.associateBy { it.key }
        val bobRow = rows.getValue("bookings/l2")
        assertEquals("07:30", bobRow.start)
        assertEquals("16:00", bobRow.end)
        assertEquals("8h", bobRow.hours)
        assertEquals("otOnly", bobRow.tone)
        val firmRow = rows.getValue("subcontractorBookings/s1")
        assertEquals("07:30–16:00", firmRow.hours)
        assertEquals(null, firmRow.start)
    }

    /** Who from the firm is booked: the grid's own answer (`resolveSubcontractorBookingPeople`), untouched; nobody else has any. */
    @Test fun aFirmsRowCarriesThePeopleItsBookingNames() {
        val named = firm.copy(cells = firm.cells.map { c -> c.copy(bookings = c.bookings.map { it.copy(people = listOf("Sam Steele", "Ann Steele")) }) })
        val rows = JobDayList.days(days, "2026-12-08", listOf(ann, bob), listOf(named), emptySet()) { _, _ -> false }[1].rows
        assertEquals(listOf(emptyList(), emptyList(), emptyList(), listOf("Sam Steele", "Ann Steele")), rows.map { it.people })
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

    @Test fun theDayTitleIsTheOrganisationsCalendarDay() {
        assertEquals("Tue · 8 Dec", ScheduleFormat.listDay("2026-12-08"))
        assertEquals("junk", ScheduleFormat.listDay("junk"))
    }
}
