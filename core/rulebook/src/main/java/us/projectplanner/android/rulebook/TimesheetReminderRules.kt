package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull

/*
 * The reminder to submit a timesheet before the payment run's deadline (RULEBOOK §8 and §13; web
 * `lib/canonical/timesheetSubmission.ts`). Kotlin decides nothing: who takes part, when it is due, its words and its row id
 * are the answers. Null: the engine had no answer.
 */

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.yesNo(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

/** One reminder whose time has come (`TimesheetSubmissionNotice`). */
data class TimesheetSubmissionNotice(val paymentDayKey: String, val runIndex: Int, val title: String, val message: String)

/** `timesheetParticipant(person, day, timeZone)`: whether they have a timesheet that day. iOS: `AppUser.participatesInTimesheets(on:)`. */
suspend fun RulebookEngine.timesheetParticipant(person: JsonObject, atMs: Long, timeZone: String): Boolean? =
    call("timesheetParticipant", args(person, JsonPrimitive(atMs), JsonPrimitive(timeZone))).valueOrNull().yesNo()

/** `notificationShowsInInbox(preferences, type)`: a toggle stops the push, never the row. iOS: `CanonicalBusinessEngine.notificationShowsInInbox`. */
suspend fun RulebookEngine.notificationShowsInInbox(storedPreferences: JsonObject?, type: String): Boolean? {
    val preferences = parseUserNotificationPreferences(storedPreferences) ?: return null
    return call("notificationShowsInInbox", args(preferences, JsonPrimitive(type))).valueOrNull().yesNo()
}

/**
 * `dueTimesheetSubmissionNotices`: the reminders due at [referenceIso] (ISO-8601 UTC) for the organisation's payment runs,
 * [invoicing] being `parseInvoicing`'s answer. iOS: `CanonicalBusinessEngine.dueTimesheetSubmissionNotices(reference:invoicing:)`.
 */
suspend fun RulebookEngine.dueTimesheetSubmissionNotices(invoicing: JsonObject, referenceIso: String, timeZone: String): List<TimesheetSubmissionNotice>? {
    val input = JsonObject(invoicing + mapOf("referenceIso" to JsonPrimitive(referenceIso), "timeZone" to JsonPrimitive(timeZone)))
    val rows = call("dueTimesheetSubmissionNotices", args(input)).valueOrNull() as? JsonArray ?: return null
    return rows.map { row ->
        val notice = row as? JsonObject ?: return null
        TimesheetSubmissionNotice(
            paymentDayKey = notice.text("paymentDayKey") ?: return null,
            runIndex = (notice["runIndex"] as? JsonPrimitive)?.intOrNull ?: return null,
            title = notice.text("title") ?: return null,
            message = notice.text("message") ?: return null,
        )
    }
}

/**
 * The row id of [notice] for one person, the same on every app: `notificationDocumentId` of
 * `timesheetSubmissionNoticeDedupKey`. iOS: `syntheticNotificationId(from: timesheetSubmissionNoticeDedupKey(…))`.
 */
suspend fun RulebookEngine.timesheetSubmissionNoticeId(organizationId: String, notice: TimesheetSubmissionNotice, userId: String): String? {
    val input = JsonObject(mapOf(
        "organizationId" to JsonPrimitive(organizationId), "paymentDayKey" to JsonPrimitive(notice.paymentDayKey),
        "runIndex" to JsonPrimitive(notice.runIndex), "userId" to JsonPrimitive(userId),
    ))
    val key = (call("timesheetSubmissionNoticeDedupKey", args(input)).valueOrNull() as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
    return notificationDocumentId(key)
}
