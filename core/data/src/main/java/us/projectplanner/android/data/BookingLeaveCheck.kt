package us.projectplanner.android.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.rulebook.BookingLeaveConflict
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.bookingAlreadyBookedLabel
import us.projectplanner.android.rulebook.bookingConflictsHeading
import us.projectplanner.android.rulebook.bookingLeaveConflicts
import us.projectplanner.android.rulebook.bookingLeavePerson
import us.projectplanner.android.rulebook.leaveCheckPersonForBooking
import us.projectplanner.android.rulebook.parseBookings
import us.projectplanner.android.rulebook.parseManagerSiteBookings
import us.projectplanner.android.rulebook.rosterPeople
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.timesheetChangeDayLabel

/**
 * What the leave check reads, as the screen's live listeners last gave it: the organisation's leave records as
 * `parseHolidayDocuments` returned them (iOS `HolidayStore.bookings`), the `users` rows (`parseUserDocument`, the
 * roster) and the `operatives` rows (`parseOperativeDocument`).
 */
data class LeavePeople(
    val leave: List<JsonObject>,
    val users: List<JsonObject>,
    val operatives: List<JsonObject>,
)

/** One purple row on "Check these days" (iOS `BookingConflictItem.leave`). */
data class LeaveClashRow(
    /** `personKey|dayKey|annual_leave` (iOS / web `conflictRowKey`). */
    val id: String,
    val personName: String,
    /** "Wed 9 Dec" (`timesheetChangeDayLabel`). */
    val dayLabel: String,
    /** `ANNUAL_LEAVE_BOOKED_LABEL` / `ANNUAL_LEAVE_REQUESTED_LABEL`. */
    val label: String,
    /** `FULL DAY`, `AM` or `PM`, as the rulebook gave it. */
    val leaveSlot: String,
    /** Pending leave is shown softer. */
    val pending: Boolean,
)

/** What the leave check came to for one save. */
sealed interface LeaveCheck {
    /** Nothing to ask: save. */
    data object Clear : LeaveCheck

    /** Ask first ("Check these days"): [heading] is `BOOKING_CONFLICTS_HEADING`. */
    data class Ask(val heading: String, val rows: List<LeaveClashRow>, val bookedLabel: String) : LeaveCheck

    /** The engine had no answer: nothing is saved ("Couldn't load the rules — try again"). */
    data object RulesUnavailable : LeaveCheck
}

/**
 * The leave clash check before an edited booking is saved (RULEBOOK 1.16.0 §5, §9; known issue #56). iOS:
 * `BookingLeaveConflictItems.items(for:personName:holidays:operatives:users:policy:)` (labour) and
 * `items(for:personName:holidays:users:policy:)` (manager schedule) in `BookingConflictRowsView.swift`, with
 * `BookingLeaveConflictInputs.conflicts` (`Rulebook+BookingLeaveConflicts.swift`); web `leaveConflictsForBooking` /
 * `leaveCheckPersonForBookingId`.
 *
 * Inputs only. The booking's person is read with its document reader (`parseBookingDocument.operativeId`,
 * `parseManagerSiteBookingDocument.userId`) and resolved by the rulebook's `leaveCheckPersonForBooking` (1.133.0, P76;
 * web `leaveCheckPersonForBookingId`, iOS `BookingLeaveConflictInputs.person(operativeId:…)` / `person(user:…)`), with a
 * manager's own users id and email kept. The leave records go in as the reader returned them, with the
 * roster, the day's working hours and the slot and times the booking will have; `bookingLeaveConflicts` decides every
 * row. The roster is the `rosterPeople` rows (iOS `RulebookPeople.roster`, web `rulebookRoster`). Subcontractor
 * bookings are not checked (iOS runs no leave gate on a firm's booking).
 */
class BookingLeaveCheck(private val engine: RulebookEngine) {
    /**
     * @param booking the booking as stored (its person).
     * @param personName the name the editor showed (iOS passes the sheet's `personName`).
     * @param dayKey the booking's organisation day.
     * @param timeSlot the slot the booking will have after the save; [workStartTime] / [workEndTime] likewise (null
     *   when it will store none).
     * @param policy the working hours in effect on [dayKey] (`dailyOverviewSettings.payrollPolicy`), as Edit booking holds them.
     * @param timeZone the organisation's IANA zone (`organizationTimeZone`), never the phone's.
     */
    suspend fun check(
        booking: EditableBooking,
        personName: String,
        dayKey: String,
        timeSlot: String?,
        workStartTime: String?,
        workEndTime: String?,
        policy: JsonElement,
        people: LeavePeople,
        timeZone: String,
    ): LeaveCheck {
        // A firm's booking is never checked; nothing is asked of the engine for it.
        if (booking.collection != BookingCollection.LABOUR && booking.collection != BookingCollection.MANAGER_SCHEDULE) {
            return LeaveCheck.Clear
        }
        // The roster as iOS `RulebookPeople.roster` / web `rulebookRoster` pass it: `rosterPeople` rows, with
        // `sameEmailUserIds`.
        val roster = engine.rosterPeople(people.users)?.people ?: return LeaveCheck.RulesUnavailable
        val person = person(booking, roster, people, timeZone) ?: return LeaveCheck.RulesUnavailable
        val input = JsonObject(mapOf(
            "people" to JsonArray(listOf(person)),
            "dayKeys" to JsonArray(listOf(JsonPrimitive(dayKey))),
            "holidays" to JsonArray(people.leave),
            "timeZone" to JsonPrimitive(timeZone),
            "roster" to JsonArray(roster),
            "day" to policy,
            "timeSlot" to text(timeSlot),
            "workStartTime" to text(workStartTime),
            "workEndTime" to text(workEndTime),
        ))
        val conflicts = engine.bookingLeaveConflicts(input) ?: return LeaveCheck.RulesUnavailable
        if (conflicts.isEmpty()) return LeaveCheck.Clear
        val heading = engine.bookingConflictsHeading() ?: return LeaveCheck.RulesUnavailable
        // The legend's "Already booked" (`BOOKING_ALREADY_BOOKED_LABEL`, 1.125.0 P186).
        val bookedLabel = engine.bookingAlreadyBookedLabel() ?: return LeaveCheck.RulesUnavailable
        val labels = HashMap<String, String>()
        val rows = conflicts.map { row ->
            val label = labels[row.dayKey] ?: (engine.timesheetChangeDayLabel(row.dayKey) ?: return LeaveCheck.RulesUnavailable)
                .also { labels[row.dayKey] = it }
            clashRow(row, personName, label)
        }
        return LeaveCheck.Ask(heading, rows, bookedLabel)
    }

    /**
     * The `people` entry for the booked person, or null when the engine had no answer (or the stored person could
     * not be read).
     */
    private suspend fun person(booking: EditableBooking, roster: List<JsonObject>, people: LeavePeople, timeZone: String): JsonObject? {
        val docs = listOf(StoredDocument(booking.id, booking.stored))
        return when (booking.collection) {
            BookingCollection.LABOUR -> {
                val stored = engine.parseBookings(docs, timeZone)?.firstOrNull()?.text("operativeId") ?: return null
                // 1.133.0 (P76): the person is `leaveCheckPersonForBooking` (iOS `BookingLeaveConflictInputs.person
                // (operativeId:…)` lays the same answer over its Swift-built person): a row linked to an account counts
                // as that person, so leave filed under either finds the booking.
                val ruled = engine.leaveCheckPersonForBooking(stored, leaveCheckPersonInput(roster, people.operatives)) ?: return null
                bookingLeavePerson(stored, ruled.userId, ruled.operativeIds, ruled.email)
            }
            BookingCollection.MANAGER_SCHEDULE -> {
                val userId = engine.parseManagerSiteBookings(docs, timeZone)?.firstOrNull()?.text("userId") ?: return null
                // iOS `BookingLeaveConflictInputs.person(user:…)` (1.133.0, P76, review of #370): the users row's id and
                // email, with `leaveCheckPersonForBooking`'s ids laid over (rows linked to this account) and its
                // account when it names one.
                val user = people.users.firstOrNull { it.text("id") == userId }
                val ruled = engine.leaveCheckPersonForBooking(userId, leaveCheckPersonInput(roster, people.operatives)) ?: return null
                bookingLeavePerson(userId, ruled.userId ?: userId, ruled.operativeIds, user?.text("email") ?: ruled.email)
            }
            else -> null
        }
    }

    companion object {
        private fun text(value: String?): JsonElement = value?.let(::JsonPrimitive) ?: JsonNull

        /** iOS `BookingConflictItem.leave`: the row as the rulebook answered it, under the editor's name for the person. */
        fun clashRow(row: BookingLeaveConflict, personName: String, dayLabel: String) = LeaveClashRow(
            id = "${row.personId}|${row.dayKey}|$ANNUAL_LEAVE_KIND",
            personName = personName,
            dayLabel = dayLabel,
            label = row.label,
            leaveSlot = row.leaveSlot,
            pending = row.isPending,
        )

        /** The rulebook's `kind` for a leave row (`bookingLeaveConflicts`), as iOS keys the row. */
        const val ANNUAL_LEAVE_KIND = "annual_leave"
    }
}
