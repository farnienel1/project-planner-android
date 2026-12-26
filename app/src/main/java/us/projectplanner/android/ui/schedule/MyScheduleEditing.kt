package us.projectplanner.android.ui.schedule

import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.data.BookingAccess
import us.projectplanner.android.data.EditableBooking
import us.projectplanner.android.data.offline.SyncSummaryBooking
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.booking.BookingEditOptions
import us.projectplanner.android.ui.booking.BookingEditTarget

/**
 * How My Schedule's manager view opens Edit booking (wave 3 slice 3 part C3), with no rulebook call (JVM-tested). Every
 * value comes in from the rulebook or the stored booking; this only places it as iOS `MyScheduleView` does:
 *
 * - "Project / small works" (labour) rows: subtitle `"{jobNumber} {siteName}"` or "Project booking" (the row's place, no
 *   date), the overtime rate allowed, no PAYE note (iOS `operativeBookingEditTarget` sheet,
 *   MyScheduleView.swift:1201–1250).
 * - "Bookings" (manager schedule) rows: subtitle `"EEE d MMM · {locationName}"` (the day from the rulebook's
 *   `timesheetChangeDayLabel`, an organisation day key, never the phone's zone), no rate (iOS
 *   `managerBookingEditTarget` sheet, MyScheduleView.swift:1153–1200).
 *
 * Both show the day's slot chips, as the website's My Schedule; the iPhone has the wheels alone there.
 *
 * Operative-mode rows stay read only (iOS shows no actions there).
 */
internal object MyScheduleEditing {
    /** iOS's header name when the booking's person is not found (`MyScheduleView`, both sheets). */
    const val BOOKING = "Booking"

    /** The subtitle under the header name: the place for labour, "Wed 9 Dec · Office" for a manager schedule booking. */
    fun subtitle(labour: Boolean, dayLabel: String?, place: String): String =
        if (labour || dayLabel.isNullOrEmpty()) place else "$dayLabel · $place"

    /** iOS `PlannerUIInitials.from(name)`: two words' first letters, else a single word's first two. Display only. */
    fun initials(name: String): String {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return "?"
        val parts = trimmed.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (parts.size >= 2) return parts.take(2).joinToString("") { it.first().uppercase() }
        return trimmed.take(2).uppercase()
    }

    /** The editor's target for a row: the options iOS's My Schedule sheets pass. */
    fun target(
        booking: EditableBooking,
        access: BookingAccess,
        dayKey: String,
        personName: String?,
        place: String,
        dayLabel: String?,
        policy: JsonObject,
        organization: JsonObject,
        canDelete: Boolean,
    ): BookingEditTarget {
        val labour = booking.collection == BookingCollection.LABOUR
        val name = personName?.trim()?.ifEmpty { null } ?: BOOKING
        return BookingEditTarget(
            booking = booking,
            access = access,
            dayKey = dayKey,
            personName = name,
            initials = initials(name),
            subtitle = subtitle(labour, dayLabel, place),
            place = place,
            policy = policy,
            organization = organization,
            canDelete = canDelete,
            // The slot chips as the website's My Schedule (RULEBOOK §4.3, 1.160.0; the iPhone shows the wheels alone here), no
            // PAYE note; the overtime rate on labour rows only.
            options = BookingEditOptions(showsRate = labour),
            dayLabel = dayLabel.orEmpty(),
        )
    }

    /** The "Not synced" summary of a booking being deleted, from its stored fields. */
    fun deleteSummary(booking: EditableBooking, dayKey: String, place: String): SyncSummaryBooking {
        val stored = booking.stored
        return SyncSummaryBooking(
            dayKey = dayKey,
            place = place,
            startTime = stored.text("workStartTime"),
            endTime = stored.text("workEndTime"),
            timeSlot = stored.text("timeSlot"),
        )
    }
}
