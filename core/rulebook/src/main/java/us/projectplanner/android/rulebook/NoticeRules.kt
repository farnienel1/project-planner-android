package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/*
 * The "You've Been Booked" and annual leave request notices (RULEBOOK §13 "Booking and leave request notice words",
 * 1.123.0, Android P55; owner decisions 14 Dec). Web lib/canonical/bookingLeaveNotices.ts (`notificationDocumentId`,
 * `holidayRequestNotice`, `bookingNoticeJobText`, the three titles), notificationRecipients.ts
 * (`holidayRequestRecipients`), bookingSavePlan.ts (`bookingBookedByText`) and writeRules.ts (`builderWritesMetadata`).
 *
 * The words, dates ("11 Dec 2026", the organisation's day keys), row id, `dayKey` and `relatedId` are the rulebook's;
 * Kotlin passes the inputs and reads the answer. Since 1.125.0 the row is `notificationCreateDocument`
 * (CreateDocumentRules.kt, P190) and one save's rows are `bookingCreatedNotices` (P191 / P192), which gives the
 * recipients and the rows together, so the older one-row `bookingCreatedNotice` and `bookingCreatedRecipients` have no
 * wrapper here (#235 review L4).
 *
 * iOS twin: `CanonicalBusinessEngine.holidayRequestRecipients`
 * (Core/Rulebook+NotificationRecipients.swift). The rest has no iOS twin yet (iOS hand-off v1.123.0 / v1.124.0): iOS
 * words the notices in Swift (`NotificationService.notifyBookedUsers`, `notifyHolidayRequestSubmitted`) and derives the
 * same row id with `NotificationService.syntheticNotificationId(fromKey:)`.
 */

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun str(value: String?): JsonElement = value?.let(::JsonPrimitive) ?: JsonNull

private fun JsonElement?.textOf(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.texts(): List<String>? =
    (this as? JsonArray)?.map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: return null }

/** `HOLIDAY_REQUEST_SUBMITTED_TYPE` (`holiday_request_submitted`). iOS: no twin yet (the Swift enum `.holidayRequestSubmitted`). */
suspend fun RulebookEngine.holidayRequestSubmittedType(): String? = textConstant("HOLIDAY_REQUEST_SUBMITTED_TYPE")

/**
 * One notice row's words and keys as the rulebook answers them (`NoticeText` in bookingLeaveNotices.ts).
 *
 * @property id the row's document id (`notificationDocumentId` of the rulebook's de-dupe key, upper case).
 * @property dayKey the first booked day (`YYYY-MM-DD`), or null (leave notices carry none).
 * @property relatedId the job id (booking) or the leave record id (leave), or null.
 */
data class NoticeText(
    val id: String,
    val title: String,
    val message: String,
    val dayKey: String?,
    val relatedId: String?,
)

/**
 * Reads a `NoticeText` answer: null when it is not that shape (no answer is never a write). `JsonNull` is not read here;
 * the wrappers turn it into [Answered] with a null value.
 */
internal fun readNoticeText(answer: JsonElement?): NoticeText? {
    val obj = answer as? JsonObject ?: return null
    val id = obj["id"].textOf()?.takeIf { it.isNotBlank() } ?: return null
    val title = obj["title"].textOf() ?: return null
    val message = obj["message"].textOf() ?: return null
    fun optional(key: String): Pair<Boolean, String?> = when (val v = obj[key]) {
        null, JsonNull -> true to null
        else -> (v.textOf() != null) to v.textOf()
    }
    val (dayOk, dayKey) = optional("dayKey")
    val (relatedOk, relatedId) = optional("relatedId")
    if (!dayOk || !relatedOk) return null
    return NoticeText(id, title, message, dayKey, relatedId)
}

private fun noticeAnswer(answer: RuleAnswer): Answered<NoticeText>? = when (val v = answer.valueOrNull()) {
    null -> null
    JsonNull -> Answered(null)
    else -> readNoticeText(v)?.let { Answered(it) }
}

/**
 * `notificationDocumentId(dedupeKey)`: the row id of a de-dupe key (SHA-256 of the key, first 16 bytes, version 4 /
 * variant bits, upper case). Null without an answer. iOS: no twin yet (Swift `NotificationService.syntheticNotificationId`).
 */
suspend fun RulebookEngine.notificationDocumentId(dedupeKey: String): String? =
    call("notificationDocumentId", args(JsonPrimitive(dedupeKey)), memo = true).valueOrNull().textOf()

/**
 * `notificationRecipientAccountId(id, roster, catalogue)` (1.16.0, §13): the signed-in account a notice for [id] is
 * written to, whichever of the person's ids it is (an Operatives row, a former or same-email id), in stored case.
 * [Answered.value] null when it is nobody's account; null without an answer. iOS:
 * `CanonicalBusinessEngine.notificationRecipientAccountId`.
 */
suspend fun RulebookEngine.notificationRecipientAccountId(id: String, roster: List<JsonObject>, catalogue: List<JsonObject>): Answered<String>? =
    when (val answer = call("notificationRecipientAccountId", args(JsonPrimitive(id), JsonArray(roster), JsonArray(catalogue))).valueOrNull()) {
        null -> null
        JsonNull -> Answered(null)
        else -> answer.textOf()?.let { Answered(it) }
    }

/**
 * `bookingNoticeJobText({ jobNumber, siteName })`: "C123 Station Rd", else "a job". Null without an answer.
 * iOS: no twin yet (iOS wrote the site name only).
 */
suspend fun RulebookEngine.bookingNoticeJobText(jobNumber: String?, siteName: String?): String? =
    call(
        "bookingNoticeJobText",
        args(JsonObject(mapOf("jobNumber" to str(jobNumber), "siteName" to str(siteName)))),
        memo = true,
    ).valueOrNull().textOf()

/**
 * `holidayRequestNotice({ approverUserId, holidayId, requesterName, startDayKey, endDayKey, cancellation,
 * cancellationRequestedAtMs })`: one annual leave request (or cancellation request) row for one approver.
 * [cancellationRequestedAtMs] (1.188.0, point 80) is the request to cancel's own `cancellationRequestedAt`, so asking again
 * is a new notice. [Answered.value] null when there is no approver or record id; null without an answer. iOS: no twin yet
 * (Swift `notifyHolidayRequestSubmitted`).
 */
suspend fun RulebookEngine.holidayRequestNotice(
    approverUserId: String,
    holidayId: String,
    requesterName: String?,
    startDayKey: String,
    endDayKey: String?,
    cancellation: Boolean,
    cancellationRequestedAtMs: Long? = null,
): Answered<NoticeText>? = noticeAnswer(
    call(
        "holidayRequestNotice",
        args(JsonObject(mapOf(
            "approverUserId" to JsonPrimitive(approverUserId),
            "holidayId" to JsonPrimitive(holidayId),
            "requesterName" to str(requesterName),
            "startDayKey" to JsonPrimitive(startDayKey),
            "endDayKey" to str(endDayKey),
            "cancellation" to JsonPrimitive(cancellation),
            "cancellationRequestedAtMs" to (cancellationRequestedAtMs?.let(::JsonPrimitive) ?: JsonNull),
        ))),
        memo = true,
    ),
)

/** `BOOKING_CREATED_NOTICE_TITLE` ("You've Been Booked"). iOS: no twin yet (a Swift literal). */
suspend fun RulebookEngine.bookingCreatedNoticeTitle(): String? = textConstant("BOOKING_CREATED_NOTICE_TITLE")

/** `HOLIDAY_REQUEST_NOTICE_TITLE` ("Annual Leave Request"). iOS: no twin yet (a Swift literal). */
suspend fun RulebookEngine.holidayRequestNoticeTitle(): String? = textConstant("HOLIDAY_REQUEST_NOTICE_TITLE")

/** `HOLIDAY_CANCELLATION_NOTICE_TITLE` ("Annual Leave Cancellation"). iOS: no twin yet (a Swift literal). */
suspend fun RulebookEngine.holidayCancellationNoticeTitle(): String? = textConstant("HOLIDAY_CANCELLATION_NOTICE_TITLE")

/**
 * `holidayRequestRecipients(requester, roster)`: the leave approvers (`leaveApproverIds`) without the requester; empty
 * when the leave saves approved (`canSelfBookAnnualLeave`). Null without an answer.
 * iOS: `CanonicalBusinessEngine.holidayRequestRecipients`.
 */
suspend fun RulebookEngine.holidayRequestRecipients(requester: JsonElement, roster: List<JsonObject>): List<String>? =
    call("holidayRequestRecipients", args(requester, JsonArray(roster))).valueOrNull().texts()

/**
 * `bookingBookedByText(booker)`: what a new booking stores and its notice says as `bookedBy` — "First Surname", else the
 * email, else "Unknown User" (owner decision 14 Dec, P53). Null without an answer. iOS: no twin yet (iOS stores the
 * account id in Book labour and Quick add).
 */
suspend fun RulebookEngine.bookingBookedByText(booker: JsonObject): String? =
    call("bookingBookedByText", args(booker), memo = true).valueOrNull().textOf()

/**
 * `builderWritesMetadata(name)` (`WRITE_METADATA_BY_BUILDER`, 1.124.0, P40): whether a builder's write carries
 * `writeMetadataFields` — false for inbox rows (create and read marks), booking tombstones, `worksListPicks` and
 * `private/taxIds`. Null without an answer. iOS: no twin yet.
 */
suspend fun RulebookEngine.builderWritesMetadata(builder: String): Boolean? =
    (call("builderWritesMetadata", args(JsonPrimitive(builder)), memo = true).valueOrNull() as? JsonPrimitive)
        ?.takeUnless { it.isString }?.booleanOrNull

/** `BOOKING_CREATED_NOTICE_TYPE` (1.125.0, P192): the stored type of a "You've Been Booked" row. */
suspend fun RulebookEngine.bookingCreatedNoticeType(): String? = textConstant("BOOKING_CREATED_NOTICE_TYPE")

/** One row of [bookingCreatedNotices]: the row's words and keys, and the account it goes to. */
data class BookingCreatedNoticeRow(val recipientUserId: String, val notice: NoticeText)

/**
 * One booked id of a save for [bookingCreatedNotices]: the id the bookings are filed under, the days, and [bookingIds], the
 * ids those bookings are STORED under. Null: not known (a row of before 1.198.0), and the rule's key is without them.
 */
data class BookedDays(val personId: String, val dayKeys: List<String>, val bookingIds: List<String>?) {
    internal fun json(): JsonObject = JsonObject(buildMap {
        put("personId", JsonPrimitive(personId))
        put("dayKeys", JsonArray(dayKeys.map(::JsonPrimitive)))
        bookingIds?.let { ids -> put("bookingIds", JsonArray(ids.map(::JsonPrimitive))) }
    })
}

/**
 * `bookingCreatedNotices({ booked, booker, roster, operatives, bookedBy, job, place })` (1.125.0, Android P191 / P192): every
 * "You've Been Booked" row of ONE save — one per person, whichever ids their bookings are filed under, never the booker,
 * each listing all their days. [booked] is `[{ personId, dayKeys, bookingIds }]` (the ids the bookings are filed under; a
 * manager's booking, 1.188.0 point 66: its `userId`); with the stored `bookingIds` in the key (1.198.0, P954) a second
 * booking on the same day and job is a second notice. [operatives] the operatives rows, [job] `{ id, jobNumber, siteName }` or null,
 * [place] `{ locationType, customLocationName }` of a manager's booking, which names a place that is no job ("Office").
 * Empty with no roster. Null without an answer. iOS twin: not yet (iOS hand-off v1.125.0; `NotificationService.notifyBookedUsers` until it syncs).
 */
suspend fun RulebookEngine.bookingCreatedNotices(
    booked: List<BookedDays>,
    booker: JsonObject,
    roster: List<JsonObject>,
    operatives: List<JsonObject>?,
    bookedBy: String,
    job: JsonObject?,
    place: JsonObject? = null,
): List<BookingCreatedNoticeRow>? {
    val input = JsonObject(mapOf(
        "booked" to JsonArray(booked.map(BookedDays::json)),
        "booker" to booker,
        "roster" to JsonArray(roster),
        "operatives" to (operatives?.let(::JsonArray) ?: JsonNull),
        "bookedBy" to JsonPrimitive(bookedBy),
        "job" to (job ?: JsonNull),
        "place" to (place ?: JsonNull),
    ))
    val answer = call("bookingCreatedNotices", args(input)).valueOrNull() as? JsonArray ?: return null
    return answer.map { row ->
        val recipient = (row as? JsonObject)?.get("recipientUserId").textOf()?.takeIf { it.isNotBlank() } ?: return null
        BookingCreatedNoticeRow(recipient, readNoticeText(row) ?: return null)
    }
}

/**
 * `leaveRequesterName({ user, operatives, roster })` (1.125.0, Android P189 a; owner decision 16 Dec): the name in a
 * leave request notice — the person's Operatives row "First Last" (an active row first), else their account's name,
 * else their email, else "Someone". Null without an answer. iOS twin: not yet (iOS hand-off v1.125.0).
 */
suspend fun RulebookEngine.leaveRequesterName(user: JsonObject?, operatives: List<JsonObject>?, roster: List<JsonObject>?): String? =
    call(
        "leaveRequesterName",
        args(JsonObject(mapOf(
            "user" to (user ?: JsonNull),
            "operatives" to (operatives?.let(::JsonArray) ?: JsonNull),
            "roster" to (roster?.let(::JsonArray) ?: JsonNull),
        ))),
    ).valueOrNull().textOf()
