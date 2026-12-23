package us.projectplanner.android.ui.schedule

import us.projectplanner.android.data.GridRow
import us.projectplanner.android.rulebook.BookingCollection

/**
 * One booking on the job page's day list (iOS `ProjectDetailView` `schedulingManagerBookingRow`,
 * `schedulingOperativeBookingRow`, `schedulingSubcontractorBookingRow`). Every word and figure is the rulebook's, as the
 * grid already has it: [start] / [end] and [hours] (`ScheduleSources.price`: the times and `bookingHoursLabel`; a firm's
 * booking `subcontractorScheduleCell`'s headline), [tone] (`scheduleDayCell` / `subcontractorScheduleCell` of the booking
 * alone).
 */
data class JobDayRowUi(
    /** [GridEditRouting.key]: the collection and the booking id. */
    val key: String,
    /** The grid row the booking is on (a person's `scheduleRowPerson` key, or `sub:{firm id}`). */
    val rowKey: String,
    val name: String,
    val collection: String,
    val start: String?,
    val end: String?,
    val hours: String,
    val tone: String?,
    /** The booking still has a change on this phone the server has not confirmed (iOS `PendingSyncIndicator`). */
    val pending: Boolean,
    /** `canWriteBooking` lets this person open it ([GridEditRouting], iOS `schedulingTapAction(...) == .edit`). */
    val opens: Boolean,
    /** A firm's booking: the people it names, under the firm's name (iOS `operativeNames`; `resolveSubcontractorBookingPeople`). */
    val people: List<String> = emptyList(),
)

/** One day card of the day list (iOS `schedulingDayCard`). */
data class JobDayUi(val dayKey: String, val today: Boolean, val rows: List<JobDayRowUi>)

/**
 * The job page's day list from the grid the rulebook already built (A29). Layout only: it puts each tile's bookings
 * under their day, in iOS's card order (manager schedule rows, then labour, then subcontractors) and, within each, in
 * the grid's row order. It decides nothing: no count, no total, no group (those need web's export first: proposal
 * P157, known issue #92).
 */
object JobDayList {
    private fun section(collection: String) = when (collection) {
        BookingCollection.MANAGER_SCHEDULE -> 0
        BookingCollection.LABOUR -> 1
        else -> 2
    }

    /**
     * The week's day cards. [pending] says whether a booking (collection, id) still has a change on this phone; firms'
     * bookings are never asked (iOS shows no mark on them).
     */
    fun days(
        dayKeys: List<String>,
        todayKey: String,
        people: List<GridRow>,
        subcontractors: List<GridRow>,
        editable: Set<String>,
        pending: (collection: String, id: String) -> Boolean,
    ): List<JobDayUi> = dayKeys.map { day ->
        val rows = (people + subcontractors).flatMap { row ->
            row.cells.filter { it.dayKey == day }.flatMap { cell ->
                cell.bookings.map { b ->
                    val key = GridEditRouting.key(b.booking.collection, b.booking.id)
                    JobDayRowUi(
                        key = key,
                        rowKey = row.key,
                        name = row.name,
                        collection = b.booking.collection,
                        start = b.start,
                        end = b.end,
                        hours = b.hours,
                        tone = b.tone,
                        pending = b.booking.collection != BookingCollection.SUBCONTRACTOR && pending(b.booking.collection, b.booking.id),
                        opens = key in editable,
                        people = b.people,
                    )
                }
            }
        }
        // A stable sort: the grid's row order (and each tile's order) stays within a section.
        JobDayUi(day, day == todayKey, rows.sortedBy { section(it.collection) })
    }

    /** The days open when the week is first shown: today, when it is in the week (iOS `ensureTodaySchedulingDayExpanded`). */
    fun initiallyOpen(dayKeys: List<String>, todayKey: String): List<String> = if (todayKey in dayKeys) listOf(todayKey) else emptyList()

    /**
     * Whether the open days start again for [loaded], the week now shown: only when a week has loaded and it is not the
     * week the open days belong to ([openWeek]). A reload (the page passing through Loading) keeps them; another week
     * starts again with today (iOS keeps them across weeks: known issue #92).
     */
    fun startsAgain(openWeek: String?, loaded: String?): Boolean = loaded != null && loaded != openWeek

    /** [open] with [dayKey] opened or closed (iOS `toggleSchedulingDayExpanded`). */
    fun toggle(open: List<String>, dayKey: String): List<String> = if (dayKey in open) open - dayKey else open + dayKey
}
