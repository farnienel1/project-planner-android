package us.projectplanner.android.ui.schedule

import us.projectplanner.android.data.GridRow
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.rulebook.JobScheduleDay
import us.projectplanner.android.ui.booking.PendingChangeUi

/**
 * One booking on the job page's day list (iOS `ProjectDetailView` `schedulingManagerBookingRow`,
 * `schedulingOperativeBookingRow`, `schedulingSubcontractorBookingRow`). [times], [hours], [overtime] and the group are
 * `jobScheduleDayList`'s; the name and the firm's people are the grid's row for the same booking.
 */
data class JobDayRowUi(
    /** [GridEditRouting.key]: the collection and the booking id. */
    val key: String,
    /** The grid row the booking is on (a person's `scheduleRowPerson` key, or `sub:{firm id}`). */
    val rowKey: String,
    val name: String,
    val collection: String,
    /** "07:30–16:00 · no break", "FULL DAY"; a firm's start to finish only. */
    val times: String,
    /** "11h (8h + 2h × 1.5)"; null for a firm. */
    val hours: String?,
    val overtime: Boolean,
    /** The booking still has a change on this phone the server has not confirmed (iOS `PendingSyncIndicator`). */
    val pending: Boolean,
    /** What that change will do (known issue #53); null shows the mark alone. */
    val change: PendingChangeUi? = null,
    /** `canWriteBooking` lets this person open it ([GridEditRouting], iOS `schedulingTapAction(...) == .edit`). */
    val opens: Boolean,
    /** A firm's booking: the people it names, under the firm's name (iOS `operativeNames`; `resolveSubcontractorBookingPeople`). */
    val people: List<String> = emptyList(),
    /** "Group booking · 3 people", on the first row of labour bookings made together; null on every other row. */
    val groupHeader: String? = null,
)

/** One day card of the day list (iOS `schedulingDayCard`): every word on its header is `jobScheduleDayList`'s. */
data class JobDayUi(
    val dayKey: String,
    val today: Boolean,
    /** "Tue · 8 Dec · Today". */
    val title: String,
    /** "3 booked", or "No bookings". */
    val countText: String,
    /** "+2.5h OT (x1.5)"; null with none. */
    val overtimeText: String?,
    val rows: List<JobDayRowUi>,
)

/**
 * The job page's day list (A29, P157). The days, their order, counts, overtime and groups are the rulebook's
 * `jobScheduleDayList` ([us.projectplanner.android.data.JobScheduleState.Ready.dayList]); this only puts the grid's names,
 * the pending mark and the tap on each row, by booking id.
 */
object JobDayList {
    /**
     * The week's day cards. [pending] says whether a booking (collection, id) still has a change on this phone; firms'
     * bookings are never asked (iOS shows no mark on them).
     */
    fun days(
        list: List<JobScheduleDay>,
        grid: List<GridRow>,
        editable: Set<String>,
        pending: (collection: String, id: String) -> Boolean,
    ): List<JobDayUi> {
        val rowOf = grid.flatMap { row -> row.listed.map { (collection, id) -> GridEditRouting.key(collection, id) to row } }.toMap()
        val onTile = grid.flatMap { row -> row.cells.flatMap { it.bookings } }.associateBy { GridEditRouting.key(it.booking.collection, it.booking.id) }
        return list.map { day ->
            JobDayUi(
                dayKey = day.dayKey,
                today = day.isToday,
                title = day.title,
                countText = day.countText,
                overtimeText = day.overtimeText,
                rows = day.rows.map { r ->
                    val key = GridEditRouting.key(r.collection, r.bookingId)
                    // Every booking the rulebook counts is a row, also one no tile opens: "3 booked" never stands over two.
                    val row = rowOf[key]
                    JobDayRowUi(
                        key = key,
                        rowKey = row?.key.orEmpty(),
                        name = row?.name.orEmpty(),
                        collection = r.collection,
                        times = r.timesText,
                        hours = r.hoursText,
                        overtime = r.hasOvertime,
                        pending = r.collection != BookingCollection.SUBCONTRACTOR && pending(r.collection, r.bookingId),
                        opens = key in editable,
                        people = onTile[key]?.people.orEmpty(),
                        groupHeader = r.group?.headerText.takeIf { r.startsGroup },
                    )
                },
            )
        }
    }

    /** Whether the booking [key] ([GridEditRouting.key]) stands in a group on [dayKey]: its saved edit then leaves the group. */
    fun inGroup(list: List<JobScheduleDay>, dayKey: String, key: String): Boolean =
        list.firstOrNull { it.dayKey == dayKey }?.rows?.any { it.group != null && GridEditRouting.key(it.collection, it.bookingId) == key } == true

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
