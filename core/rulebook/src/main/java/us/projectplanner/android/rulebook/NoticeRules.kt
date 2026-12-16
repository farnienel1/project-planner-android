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
 * `bookingCreatedNotice`, `holidayRequestNotice`, `bookingNoticeJobText`, the three titles), notificationRecipients.ts
 * (`bookingCreatedRecipients`, `holidayRequestRecipients`), bookingSavePlan.ts (`bookingBookedByText`) and
 * writeRules.ts (`builderWritesMetadata`).
 *
 * The words, dates ("11 Dec 2026", the organisation's day keys), row id, `dayKey` and `relatedId` are the rulebook's;
 * Kotlin passes the inputs and reads the answer. Since 1.125.0 the row is `notificationCreateDocument`
 * (CreateDocumentRules.kt, P190) and one save's rows are `bookingCreatedNotices` (P191 / P192).
 *
 * iOS twins: `CanonicalBusinessEngine.bookingCreatedRecipients` and `holidayRequestRecipients`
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
 * `bookingCreatedNotice({ recipientUserId, bookedPersonId, bookedBy, job, dayKeys })`: one "You've Been Booked" row for
 * one recipient of one save, every booked day in the message (owner decision 14 Dec, P55). [job] is
 * `{ id, jobNumber, siteName }` (the stored job id), [dayKeys] the organisation days booked for that person.
 * [Answered.value] null when there is no recipient; null without an answer. iOS: no twin yet (Swift `notifyBookedUsers`).
 */
suspend fun RulebookEngine.bookingCreatedNotice(
    recipientUserId: String,
    bookedPersonId: String,
    bookedBy: String,
    job: JsonObject?,
    dayKeys: List<String>,
): Answered<NoticeText>? = noticeAnswer(
    call(
        "bookingCreatedNotice",
        args(JsonObject(mapOf(
            "recipientUserId" to JsonPrimitive(recipientUserId),
            "bookedPersonId" to JsonPrimitive(bookedPersonId),
            "bookedBy" to JsonPrimitive(bookedBy),
            "job" to (job ?: JsonNull),
            "dayKeys" to JsonArray(dayKeys.map(::JsonPrimitive)),
        ))),
        memo = true,
    ),
)

/**
 * `holidayRequestNotice({ approverUserId, holidayId, requesterName, startDayKey, endDayKey, cancellation })`: one annual
 * leave request (or cancellation request) row for one approver. [Answered.value] null when there is no approver or
 * record id; null without an answer. iOS: no twin yet (Swift `notifyHolidayRequestSubmitted`).
 */
suspend fun RulebookEngine.holidayRequestNotice(
    approverUserId: String,
    holidayId: String,
    requesterName: String?,
    startDayKey: String,
    endDayKey: String?,
    cancellation: Boolean,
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
 * `bookingCreatedRecipients(bookedIds, booker, roster, catalogue)`: the accounts to tell, one per person, never the
 * booker. [bookedIds] are the ids the bookings are filed under (operatives rows, uids, former or same-email ids);
 * [catalogue] the operatives rows that resolve a catalogue id to its account. Null without an answer.
 * iOS: `CanonicalBusinessEngine.bookingCreatedRecipients`.
 */
suspend fun RulebookEngine.bookingCreatedRecipients(
    bookedIds: List<String>,
    booker: JsonElement,
    roster: List<JsonObject>,
    catalogue: List<JsonObject>?,
): List<String>? {
    val list = mutableListOf<JsonElement>(JsonArray(bookedIds.map(::JsonPrimitive)), booker, JsonArray(roster))
    if (catalogue != null) list.add(JsonArray(catalogue))
    return call("bookingCreatedRecipients", JsonArray(list)).valueOrNull().texts()
}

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
 * `bookingCreatedNotices({ booked, booker, roster, operatives, bookedBy, job })` (1.125.0, Android P191 / P192): every
 * "You've Been Booked" row of ONE save — one per person, whichever ids their bookings are filed under, never the booker,
 * each listing all their days. [booked] is `[{ personId, dayKeys }]` (the ids the bookings are filed under),
 * [operatives] the operatives rows, [job] `{ id, jobNumber, siteName }` or null. Empty with no roster. Null without an
 * answer. iOS twin: not yet (iOS hand-off v1.125.0; `NotificationService.notifyBookedUsers` until it syncs).
 */
suspend fun RulebookEngine.bookingCreatedNotices(
    booked: List<Pair<String, List<String>>>,
    booker: JsonObject,
    roster: List<JsonObject>,
    operatives: List<JsonObject>?,
    bookedBy: String,
    job: JsonObject?,
): List<BookingCreatedNoticeRow>? {
    val input = JsonObject(mapOf(
        "booked" to JsonArray(booked.map { (id, days) ->
            JsonObject(mapOf("personId" to JsonPrimitive(id), "dayKeys" to JsonArray(days.map(::JsonPrimitive))))
        }),
        "booker" to booker,
        "roster" to JsonArray(roster),
        "operatives" to (operatives?.let(::JsonArray) ?: JsonNull),
        "bookedBy" to JsonPrimitive(bookedBy),
        "job" to (job ?: JsonNull),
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
