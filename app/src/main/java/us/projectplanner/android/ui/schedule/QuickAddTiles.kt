package us.projectplanner.android.ui.schedule

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.GridCell
import us.projectplanner.android.data.GridRow
import us.projectplanner.android.data.ScheduleBookingSnapshot
import us.projectplanner.android.data.ScheduleQuickAddSource
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.scheduleEmptyDayLabels

/**
 * Which empty grid tiles open Quick Add, and what TalkBack says on an empty tile (slice S6; iOS
 * `ProjectDetailView.openSchedulingBooking` with `ScheduleGridTapGate`, and `SchedulingV2BookingCell`). Every answer is
 * the rulebook's; with no answer no tile opens and no label is read.
 */
internal object QuickAddTiles {
    /** The row's ids `scheduleQuickAddTarget` looks the person up by: their account, Operatives row and manager ids. */
    fun rowIds(row: GridRow): List<String> = listOfNotNull(row.accountId, row.operativeId, row.managerId).distinct()

    /**
     * The person rows whose empty tiles open Quick Add: `scheduleQuickAddTarget` (1.127.0, P201) books the row's person
     * in a collection `canWriteBooking` lets this viewer write on this job ([mayWrite], by collection: `bookings` or
     * `managerSiteBookings`). An unresolved row (no person) never opens. Empty with no answer.
     */
    suspend fun people(source: ScheduleQuickAddSource, snapshot: ScheduleBookingSnapshot, rows: List<GridRow>, mayWrite: Map<String, Boolean>): Set<String> {
        val resolved = rows.filter { !it.unresolved }.associate { it.key to rowIds(it) }.filterValues { it.isNotEmpty() }
        if (resolved.isEmpty() || mayWrite.values.none { it }) return emptySet()
        val collections = source.collections(snapshot, resolved) ?: return emptySet()
        return collections.filter { (_, collection) -> mayWrite[collection] == true }.keys
    }

    /**
     * `scheduleEmptyDayLabel` (1.127.0, P203) for every empty tile of the resolved person [rows] (iOS
     * `SchedulingV2BookingCell`): "Pat Lee, Wednesday 16 December, not booked", with ". Quick add a booking." on a tile
     * that opens Quick Add ([quickAdd]). Keyed by row key, then day. Empty with no answer (no label is read).
     */
    suspend fun labels(engine: RulebookEngine, rows: List<GridRow>, quickAdd: Set<String>): Map<String, Map<String, String>> {
        val tiles = rows.filter { !it.unresolved }.flatMap { row -> row.cells.filter { emptyTile(it) }.map { row to it.dayKey } }
        val answers = engine.scheduleEmptyDayLabels(tiles.map { (row, day) ->
            JsonObject(mapOf(
                "personName" to JsonPrimitive(row.name),
                "dayKey" to JsonPrimitive(day),
                "canQuickAdd" to JsonPrimitive(row.key in quickAdd),
            ))
        }) ?: return emptyMap()
        val out = LinkedHashMap<String, MutableMap<String, String>>()
        tiles.forEachIndexed { i, (row, day) -> out.getOrPut(row.key) { LinkedHashMap() }[day] = answers[i] }
        return out
    }

    /**
     * A tap opens Quick Add: nothing else is open, the row is one [people] allows, and the tile is empty.
     */
    fun opens(somethingOpen: Boolean, people: Set<String>, row: GridRow, cell: GridCell): Boolean =
        !somethingOpen && row.key in people && emptyTile(cell)

    /** iOS `SchedulingV2CellKind.empty`: a tile with no booking and no leave mark (both as the rulebook gave them). */
    fun emptyTile(cell: GridCell): Boolean = cell.bookings.isEmpty() && cell.cell == null && cell.leave == null

    /** The collections a quick add can be written to, for `canWriteBooking`. */
    val COLLECTIONS = listOf(BookingCollection.LABOUR, BookingCollection.MANAGER_SCHEDULE)
}
