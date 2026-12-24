package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// ✕ on a labour line under review removes the BOOKING, or only its overtime, and records it on the sheet (parity A67,
// RULEBOOK §8 1.72.0, 1.74.0, 1.90.0, 1.96.0; web `lib/canonical/timesheetReviewBookingWrites.ts`,
// `timesheetBookingChanges.ts`, `timesheetReviewerSession.ts`; iOS `Rulebook+TimesheetReviewBooking.swift`). Kotlin only
// passes inputs and returns answers; null means the engine had no answer.

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun options(vararg pairs: Pair<String, JsonElement>) = JsonObject(mapOf(*pairs))

private fun JsonObject.words(name: String): String? = (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonObject.list(name: String): List<String>? = (this[name] as? JsonArray)?.map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: return null }

/** One stored booking, by the collection and document id the rulebook names it with. */
data class ReviewedBooking(val collection: String, val id: String)

/** `signedTimesheetLineBooking(line)`: the booking a labour line comes from, or none. iOS: `TimesheetPayrollLineBookingLookup`. */
suspend fun RulebookEngine.timesheetLineBooking(line: JsonObject): Answered<ReviewedBooking>? =
    when (val answer = call("signedTimesheetLineBooking", args(line)).valueOrNull()) {
        null -> null
        JsonNull -> Answered(null)
        else -> (answer as? JsonObject)?.let { Answered(ReviewedBooking(it.words("collection") ?: return null, it.words("bookingId") ?: return null)) }
    }

/** What a reviewer reads before a booking changes: the rulebook's title, words and buttons. */
data class ReviewBookingWarning(
    val title: String,
    /** The day, the job and the times. */
    val summary: String,
    val message: String,
    /** What else to know (all overtime, cannot be undone, only a manager of the job can book it again), in order. */
    val notes: List<String>,
    val confirmLabel: String,
    val cancelLabel: String,
)

/** `timesheetReviewOvertimeStrike`'s answer: what ✕ on an overtime line does to its booking. */
sealed interface OvertimeStrike {
    /** The standard hours stay: the booking's times change ([set], [remove]). */
    data class Trim(val set: JsonObject, val remove: List<String>, val warning: ReviewBookingWarning) : OvertimeStrike

    /** It has no standard hours: only the whole booking can go. */
    data object Delete : OvertimeStrike

    data class Refused(val message: String) : OvertimeStrike
}

/**
 * `timesheetReviewOvertimeStrike({ booking, organization, timeZone, summary })` over the [stored] booking read fresh, on its
 * organisation day [dayKey]. iOS: `CanonicalBusinessEngine.timesheetReviewOvertimeStrike`.
 */
suspend fun RulebookEngine.timesheetReviewOvertimeStrike(
    booking: ReviewedBooking, stored: JsonObject, dayKey: String, organization: JsonObject, timeZone: String, summary: String,
): OvertimeStrike? {
    val answer = call("timesheetReviewOvertimeStrike", args(options(
        "booking" to JsonObject(stored + mapOf("id" to JsonPrimitive(booking.id), "collection" to JsonPrimitive(booking.collection), "dayKey" to JsonPrimitive(dayKey))),
        "organization" to organization,
        "timeZone" to JsonPrimitive(timeZone),
        "summary" to JsonPrimitive(summary),
    ))).valueOrNull() as? JsonObject ?: return null
    return when (answer.words("kind")) {
        "trim" -> OvertimeStrike.Trim(answer["set"] as? JsonObject ?: return null, answer.list("remove") ?: return null, answer.warning(emptyList()) ?: return null)
        "delete" -> OvertimeStrike.Delete
        "refused" -> OvertimeStrike.Refused(answer.words("error") ?: return null)
        else -> null
    }
}

/**
 * `timesheetReviewDeleteBookingWarning({ summary, overtimeLine, viewerCanRebook })`: what the reviewer reads before the
 * booking is deleted. [viewerCanRebook] null (not known) adds no note about it. iOS:
 * `CanonicalBusinessEngine.timesheetReviewDeleteBookingWarning`.
 */
suspend fun RulebookEngine.timesheetReviewDeleteBookingWarning(summary: String, overtimeLine: Boolean, viewerCanRebook: Boolean?): ReviewBookingWarning? {
    val answer = call("timesheetReviewDeleteBookingWarning", args(options(
        "summary" to JsonPrimitive(summary),
        "overtimeLine" to JsonPrimitive(overtimeLine),
        "viewerCanRebook" to (viewerCanRebook?.let(::JsonPrimitive) ?: JsonNull),
    ))).valueOrNull() as? JsonObject ?: return null
    return answer.warning(listOfNotNull(answer.words("overtimeNote"), answer.words("undoNote") ?: return null, answer.words("rebookNote")))
}

private fun JsonObject.warning(notes: List<String>): ReviewBookingWarning? = ReviewBookingWarning(
    title = words("title") ?: return null,
    summary = words("summary") ?: return null,
    message = words("message") ?: return null,
    notes = notes,
    confirmLabel = words("confirmLabel") ?: return null,
    cancelLabel = words("cancelLabel") ?: return null,
)

/**
 * `timesheetReviewBookingDelete({ booking, deletedBy, platform: 'android' })`'s tombstone, written with the delete (the app
 * adds the server `deletedAt`). None for a booking it may not delete. iOS: `CanonicalBusinessEngine.timesheetReviewBookingDelete`.
 */
suspend fun RulebookEngine.timesheetReviewBookingTombstone(booking: ReviewedBooking, deletedBy: String): Answered<JsonObject>? =
    when (val answer = call("timesheetReviewBookingDelete", args(options(
        "booking" to options("id" to JsonPrimitive(booking.id), "collection" to JsonPrimitive(booking.collection)),
        "deletedBy" to JsonPrimitive(deletedBy),
        "platform" to JsonPrimitive("android"),
    ))).valueOrNull()) {
        null -> null
        JsonNull -> Answered(null)
        else -> Answered((answer as? JsonObject)?.get("tombstone") as? JsonObject ?: return null)
    }

/** The rate on the ⚙ box of an overtime line, as saved and as it opened, beside the organisation's that day. */
data class ReviewedOvertimeRate(val typed: Double, val opened: Double, val organization: Double)

/** `timesheetReviewBookingEditWrites`' answer: what the ⚙ changes on its booking. */
sealed interface ReviewBookingEdit {
    /** Both empty: the hours are as they were, and nothing is written. */
    data class Write(val set: JsonObject, val remove: List<String>) : ReviewBookingEdit

    data class Refused(val message: String) : ReviewBookingEdit
}

/**
 * `timesheetReviewBookingEditWrites({ booking, startTime, endTime, isBreakRemoved, overtimeRate, slotWindow, timeZone })` over
 * the [stored] booking. [slotWindow]: the times shown for a booking that stores none (a Full day). [rate]: only from an
 * overtime line. iOS: `CanonicalBusinessEngine.timesheetReviewBookingEditWrites`.
 */
suspend fun RulebookEngine.timesheetReviewBookingEditWrites(
    booking: ReviewedBooking, stored: JsonObject, start: String, end: String, breakRemoved: Boolean, rate: ReviewedOvertimeRate?,
    slotWindow: Pair<String, String>, timeZone: String,
): ReviewBookingEdit? {
    val answer = call("timesheetReviewBookingEditWrites", args(options(
        "booking" to JsonObject(stored + mapOf("id" to JsonPrimitive(booking.id), "collection" to JsonPrimitive(booking.collection))),
        "startTime" to JsonPrimitive(start),
        "endTime" to JsonPrimitive(end),
        "isBreakRemoved" to JsonPrimitive(breakRemoved),
        "overtimeRate" to (rate?.let {
            options("typed" to JsonPrimitive(it.typed), "opened" to JsonPrimitive(it.opened), "organizationMultiplier" to JsonPrimitive(it.organization))
        } ?: JsonNull),
        "slotWindow" to options("start" to JsonPrimitive(slotWindow.first), "end" to JsonPrimitive(slotWindow.second)),
        "timeZone" to JsonPrimitive(timeZone),
    ))).valueOrNull() as? JsonObject ?: return null
    return when (answer.flag("ok")) {
        true -> {
            val write = ReviewBookingEdit.Write(answer["set"] as? JsonObject ?: return null, answer.list("remove") ?: return null)
            // `changed` is the rulebook's own word for it: an answer whose parts disagree is no answer.
            write.takeIf { answer.flag("changed") == (it.set.isNotEmpty() || it.remove.isNotEmpty()) }
        }
        false -> ReviewBookingEdit.Refused(answer.words("error") ?: return null)
        null -> null
    }
}

/** A reviewer's booking change as its sheet records it: `reviewerBookingEdits.{key}` (the app adds the server `editedAt`). */
data class ReviewerBookingEdit(val key: String, val value: JsonObject)

/**
 * The record of a reviewer's booking change on [sheet] (the stored one), or none when the sheet cannot hold one:
 * `timesheetReviewBookingDocument` and `timesheetReviewBookingAfterEdit` (the booking as [set] / [remove] leave it; null
 * [set]: deleted), `timesheetReviewerEditBefore`, `timesheetReviewerBookingEditKey` for the record already stored, then
 * `timesheetReviewerBookingEditRecord`. Web `timesheetReviewBookingWrite.ts` `recordOf`; iOS `TimesheetReviewerEditRecorder.record`.
 */
suspend fun RulebookEngine.reviewerBookingEditRecord(
    sheet: JsonObject, booking: ReviewedBooking, stored: JsonObject, set: JsonObject?, remove: List<String>, editedBy: String, timeZone: String,
): Answered<ReviewerBookingEdit>? {
    val after: JsonElement = if (set == null) JsonNull else {
        val shape = call("timesheetReviewBookingDocument", args(options(
            "collection" to JsonPrimitive(booking.collection),
            "id" to JsonPrimitive(booking.id),
            "data" to stored,
            "timeZone" to JsonPrimitive(timeZone),
        ))).valueOrNull() ?: return null
        // A booking that does not read cannot be recorded (web and iOS record nothing).
        if (shape is JsonNull) return Answered(null)
        call("timesheetReviewBookingAfterEdit", args(shape, options("set" to set, "remove" to JsonArray(remove.map(::JsonPrimitive))))).valueOrNull() as? JsonObject ?: return null
    }
    val deleted = JsonPrimitive(set == null)
    val before = call("timesheetReviewerEditBefore", args(options("data" to stored, "deleted" to deleted))).valueOrNull() ?: return null
    val key = (call("timesheetReviewerBookingEditKey", args(JsonPrimitive(booking.collection), JsonPrimitive(booking.id))).valueOrNull() as? JsonPrimitive)?.content ?: return null
    val answer = call("timesheetReviewerBookingEditRecord", args(options(
        "sheet" to sheet,
        "booking" to options("collection" to JsonPrimitive(booking.collection), "bookingId" to JsonPrimitive(booking.id)),
        "after" to after,
        "deleted" to deleted,
        "editedBy" to JsonPrimitive(editedBy),
        "before" to before,
        "existing" to ((sheet[REVIEWER_BOOKING_EDITS] as? JsonObject)?.get(key) ?: JsonNull),
    ))).valueOrNull() ?: return null
    if (answer is JsonNull) return Answered(null)
    val row = answer as? JsonObject ?: return null
    return Answered(ReviewerBookingEdit(row.words("key") ?: return null, row["value"] as? JsonObject ?: return null))
}

/** `TIMESHEET_REVIEWER_BOOKING_EDITS_FIELD`'s value, the stored field ([RulebookEngine.reviewerBookingEditRecord]). */
const val REVIEWER_BOOKING_EDITS = "reviewerBookingEdits"

/** `payrollTimePolicyForDayFromState(state, dayKey)`: the working hours in effect that day. iOS: `PayrollTimePolicyCatalog.policy(for:organization:)`. */
suspend fun RulebookEngine.payrollTimePolicyForDay(policyState: JsonObject, dayKey: String): JsonObject? =
    call("payrollTimePolicyForDayFromState", args(policyState, JsonPrimitive(dayKey))).valueOrNull() as? JsonObject
