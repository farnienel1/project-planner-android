package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/*
 * "Booking cancelled" (RULEBOOK §13, 1.138.0 owner request 22 Dec; 1.138.1 review of #581). Web
 * lib/canonical/bookingCancelledNotice.ts: `bookingCancelledNotices`, `BOOKING_CANCELLED_NOTICE_TYPE`,
 * `BOOKING_CANCELLED_NOTICE_TITLE`. Who is told (the booker and the job's managers, never the person who deleted it),
 * the words, the row id (`notificationDocumentId` of `bookingCancelled|{BOOKING ID}|{recipient}`), `dayKey`,
 * `relatedId` (the job id, none off a job) and `catalogue`, and when nothing is sent (a day before today in the
 * organisation zone, a status that does not occupy the day, no roster) are all the rulebook's. Kotlin passes the inputs
 * and reads the rows.
 *
 * iOS twin: none at iOS 2fd7027 (no `booking_cancelled` in any Swift file; RULEBOOK §13 table: "iOS: write it after a
 * confirmed delete, offline replays included").
 */

/** One "Booking cancelled" row (`bookingCancelledNotices`), for `notificationCreateDocument`. */
data class BookingCancelledRow(
    val recipientUserId: String,
    val id: String,
    val type: String,
    val title: String,
    val message: String,
    val dayKey: String?,
    val relatedId: String?,
    val catalogue: String?,
)

/**
 * `bookingCancelledNotices({ booking, job, actor, roster, operatives, managers, todayDayKey, alreadyNotifiedUserIds })`.
 *
 * @param booking the booking as it was (`CancelledBooking`: `id`, `collection`, `personId`, `dayKey`, `status`,
 *   `bookedBy`, `bookedByUserId`, `locationType`, `customLocationName`).
 * @param job its project or small works (the job reader's row with `collection`), or null off a job.
 * @param roster every users document of the organisation (1.138.1), as `parseUserDocument` reads them.
 * @return the rows (empty: nobody is told); null without an answer, or when a row does not read.
 */
suspend fun RulebookEngine.bookingCancelledNotices(
    booking: JsonObject,
    job: JsonObject?,
    actor: JsonObject?,
    roster: List<JsonObject>,
    operatives: List<JsonObject>,
    managers: List<JsonObject>,
    todayDayKey: String,
    alreadyNotifiedUserIds: List<String> = emptyList(),
): List<BookingCancelledRow>? {
    val input = JsonObject(mapOf(
        "booking" to booking,
        "job" to (job ?: JsonNull),
        "actor" to (actor ?: JsonNull),
        "roster" to JsonArray(roster),
        "operatives" to JsonArray(operatives),
        "managers" to JsonArray(managers),
        "todayDayKey" to JsonPrimitive(todayDayKey),
        "alreadyNotifiedUserIds" to JsonArray(alreadyNotifiedUserIds.map(::JsonPrimitive)),
    ))
    val answer = call("bookingCancelledNotices", JsonArray(listOf(input))).valueOrNull() as? JsonArray ?: return null
    return answer.map { readCancelledRow(it) ?: return null }
}

private fun JsonElement?.textOrNull(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun readCancelledRow(element: JsonElement): BookingCancelledRow? {
    val row = element as? JsonObject ?: return null
    return BookingCancelledRow(
        recipientUserId = row["recipientUserId"].textOrNull()?.takeIf { it.isNotBlank() } ?: return null,
        id = row["id"].textOrNull()?.takeIf { it.isNotBlank() } ?: return null,
        type = row["type"].textOrNull() ?: return null,
        title = row["title"].textOrNull() ?: return null,
        message = row["message"].textOrNull() ?: return null,
        dayKey = row["dayKey"].textOrNull(),
        relatedId = row["relatedId"].textOrNull(),
        catalogue = row["catalogue"].textOrNull(),
    )
}
