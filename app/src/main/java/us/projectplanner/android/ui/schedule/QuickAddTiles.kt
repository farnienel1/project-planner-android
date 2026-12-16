package us.projectplanner.android.ui.schedule

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.data.GridCell
import us.projectplanner.android.data.GridRow
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.canWriteBooking
import us.projectplanner.android.rulebook.isBookablePeople
import us.projectplanner.android.rulebook.labourBookingKinds
import us.projectplanner.android.rulebook.taskViewerRoles
import us.projectplanner.android.rulebook.text

/**
 * Which empty grid tiles open Quick Add (slice S6; iOS `ProjectDetailView.openSchedulingBooking` with
 * `ScheduleWeekGrid.saveTarget` and `ScheduleGridTapGate`). Every answer is the rulebook's; with no answer no tile opens.
 */
internal object QuickAddTiles {
    /** `canWriteBooking` for a labour booking on this job (iOS `ScheduleGridTapGate`, `.booking("bookings")`). */
    suspend fun mayBookLabour(engine: RulebookEngine, viewer: JsonObject?, job: JsonObject, managers: List<JsonObject>, jobId: String): Boolean {
        viewer ?: return false
        val booking = JsonObject(mapOf("collection" to JsonPrimitive(BookingCollection.LABOUR), "projectId" to JsonPrimitive(jobId)))
        return engine.canWriteBooking(viewer, booking, job, managers) == true
    }

    /**
     * The person rows whose empty tiles open Quick Add: a row `scheduleRowPerson` resolved whose person
     * `isBookablePerson` allows (iOS `saveTarget`: nobody pending, inactive or deleted). A row with an account opens when
     * `labourBookingKind` (from `taskViewerRole`, as the S5 people list asks it) calls it "operative"; a manager or admin
     * row stays closed, because where their quick add is saved (`managerSiteBookings`, which location type) has no rule
     * yet (web proposal P201). A catalogue row with no account is a row of the Operatives list and is asked
     * `isBookablePerson` on that row. Null when the rulebook gave no answer.
     */
    suspend fun people(engine: RulebookEngine, rows: List<GridRow>, users: List<JsonObject>, operatives: List<JsonObject>): Set<String>? {
        val resolved = rows.filter { !it.unresolved }
        val accounts = resolved.mapNotNull { row ->
            val id = row.accountId ?: return@mapNotNull null
            users.firstOrNull { it.text("id") == id }?.let { row to it }
        }
        val catalogue = resolved.filter { it.accountId == null }.mapNotNull { row ->
            val id = row.operativeId ?: return@mapNotNull null
            operatives.firstOrNull { it.text("id") == id }?.let { row to it }
        }
        val accountBookable = engine.isBookablePeople(accounts.map { it.second }) ?: return null
        val roles = engine.taskViewerRoles(accounts.map { it.second }) ?: return null
        val kinds = engine.labourBookingKinds(
            roles.mapIndexed { i, role -> JsonObject(role + ("isActive" to JsonPrimitive(accountBookable[i]))) },
        ) ?: return null
        val catalogueBookable = engine.isBookablePeople(catalogue.map { it.second }) ?: return null
        return accounts.indices.filter { accountBookable[it] && kinds[it] == OPERATIVE }.map { accounts[it].first.key }.toSet() +
            catalogue.indices.filter { catalogueBookable[it] }.map { catalogue[it].first.key }
    }

    /**
     * A tap opens Quick Add: nothing else is open, the viewer may book labour here, the row is one [people] allows,
     * and the tile is empty.
     */
    fun opens(somethingOpen: Boolean, mayBook: Boolean, people: Set<String>, row: GridRow, cell: GridCell): Boolean =
        !somethingOpen && mayBook && row.key in people && emptyTile(cell)

    /** iOS `SchedulingV2CellKind.empty`: a tile with no booking and no leave mark (both as the rulebook gave them). */
    fun emptyTile(cell: GridCell): Boolean = cell.bookings.isEmpty() && cell.cell == null && cell.leave == null

    /** `labourBookingKind`'s word for a person booked in `bookings`. */
    private const val OPERATIVE = "operative"
}
