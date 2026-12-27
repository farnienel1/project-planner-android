package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

/*
 * The reminders a phone sets on itself (RULEBOOK §13, `lib/canonical/localReminders.ts`, 1.157.0, P243). iOS main
 * cd9b924 still works these out in Swift (`MaterialCutOffReminderPlan`, `NotificationService.qualificationReminderSchedule`,
 * `DeadlineLocalNotifications` / `DeadlineNotificationCopy`); the exports are moved from there. Kotlin decides nothing:
 * who is reminded, when and in which words are the answers. Null: the engine had no answer.
 */

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.asNumber(): Double? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull

private fun JsonElement?.asYesNo(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

/** `materialCutOffReminderPlan`: the words, the organisation clock it repeats at and the days (1 = Monday … 7 = Sunday). */
data class MaterialCutOffReminder(val title: String, val body: String, val hour: Int, val minute: Int, val isoWeekdays: List<Int>)

/**
 * `materialCutOffReminderPlan({ user, materialCutOff })`: the daily reminder at the organisation's cut-off, or a null value
 * when this person gets none (an operative, the cut-off switched off, the settings not loaded). [user] is the signed-in
 * person as stored; [materialCutOff] is `settings.materialCutOff` as stored: null while the organisation's settings are not
 * loaded, `{}` when the loaded ones hold none (the rulebook's defaults then apply). iOS: `MaterialCutOffReminderPlan`.
 */
suspend fun RulebookEngine.materialCutOffReminderPlan(user: JsonObject, materialCutOff: JsonObject?): Maybe<MaterialCutOffReminder>? {
    val answer = call("materialCutOffReminderPlan", args(JsonObject(mapOf("user" to user, "materialCutOff" to (materialCutOff ?: JsonNull)))))
    return when (val plan = (answer as? RuleAnswer.Value)?.json) {
        is JsonNull -> Maybe(null)
        is JsonObject -> MaterialCutOffReminder(
            title = plan["title"].asText() ?: return null,
            body = plan["body"].asText() ?: return null,
            hour = plan["hour"].asNumber()?.toInt() ?: return null,
            minute = plan["minute"].asNumber()?.toInt() ?: return null,
            isoWeekdays = (plan["isoWeekdays"] as? JsonArray)?.map { it.asNumber()?.toInt() ?: return null } ?: return null,
        ).let { Maybe(it) }
        else -> null
    }
}

/** One of `materialCutOffReminderInstants`: shown from [fireAtMs] and never from [endsAtMs] on, the end of that day. */
data class ReminderMoment(val fireAtMs: Long, val endsAtMs: Long)

/**
 * `materialCutOffReminderInstants({ plan, nowMs, timeZone, count })` (1.170.0, P680): the plan's next [count] moments after
 * [nowMs] on the organisation's clock, in order. For a phone with no alarm that repeats on that clock; iOS lets the phone
 * repeat it (`UNCalendarNotificationTrigger` in the organisation's zone).
 */
suspend fun RulebookEngine.materialCutOffReminderInstants(
    hour: Int,
    minute: Int,
    isoWeekdays: List<Int>,
    nowMs: Long,
    timeZone: String,
    count: Int,
): List<ReminderMoment>? {
    val rows = call("materialCutOffReminderInstants", args(JsonObject(mapOf(
        "plan" to JsonObject(mapOf(
            "hour" to JsonPrimitive(hour), "minute" to JsonPrimitive(minute), "isoWeekdays" to JsonArray(isoWeekdays.map { JsonPrimitive(it) }),
        )),
        "nowMs" to JsonPrimitive(nowMs),
        "timeZone" to JsonPrimitive(timeZone),
        "count" to JsonPrimitive(count),
    )))).valueOrNull() as? JsonArray ?: return null
    return rows.map { element ->
        val row = element as? JsonObject ?: return null
        ReminderMoment(row["fireAtMs"].asNumber()?.toLong() ?: return null, row["endsAtMs"].asNumber()?.toLong() ?: return null)
    }
}

/**
 * One of `qualificationExpiryReminders`: [key] is one per qualification, window and audience. A missed one may show until
 * [endsAtMs] (1.170.0, P681): when its next reminder fires; the last one, the end of the expiry day.
 */
data class QualificationReminder(val key: String, val title: String, val body: String, val fireAtMs: Long, val endsAtMs: Long)

/**
 * `qualificationExpiryReminders({ viewer, people, operatives, nowMs, timeZone, emailClaims })`: 3 months, 1 month, 1 week and
 * 1 day before each expiry; an operative's own, everyone else those of the people they line-manage. Ones already due are left
 * out. [emailClaims] (1.200.0): whose each email is in this company, so an entry on the address it gave somebody counts too.
 * iOS: `NotificationService.qualificationReminderSchedule`.
 */
suspend fun RulebookEngine.qualificationExpiryReminders(
    viewer: JsonObject,
    people: List<JsonObject>,
    operatives: List<JsonObject>,
    nowMs: Long,
    timeZone: String,
    emailClaims: Map<String, String>? = null,
): List<QualificationReminder>? {
    val rows = call("qualificationExpiryReminders", args(JsonObject(listOfNotNull(
        "viewer" to viewer,
        "people" to JsonArray(people),
        "operatives" to JsonArray(operatives),
        "nowMs" to JsonPrimitive(nowMs),
        "timeZone" to JsonPrimitive(timeZone),
        emailClaims?.let { claims -> "emailClaims" to JsonObject(claims.mapValues { JsonPrimitive(it.value) }) },
    ).toMap()))).valueOrNull() as? JsonArray ?: return null
    return rows.map { element ->
        val row = element as? JsonObject ?: return null
        QualificationReminder(
            key = row["key"].asText() ?: return null,
            title = row["title"].asText() ?: return null,
            body = row["body"].asText() ?: return null,
            fireAtMs = row["fireAtMs"].asNumber()?.toLong() ?: return null,
            endsAtMs = row["endsAtMs"].asNumber()?.toLong() ?: return null,
        )
    }
}

/**
 * One of `deadlineReminderNotices`: [type] is `deadline_reminder` or `deadline_due`. A missed one may show until [endsAtMs]
 * (1.170.0, P681): the due morning's until that day ends, the reminder before it until the due morning's fires.
 */
data class DeadlineReminderNotice(val type: String, val title: String, val message: String, val fireAtMs: Long, val endsAtMs: Long)

/** A deadline as `parseDeadlineItem` reads it and its job's name, for [deadlineReminderNotices]. */
data class DeadlineOfJob(val deadline: JsonObject, val jobName: String)

/**
 * `deadlineReminderNotices({ deadline, jobName, timeZone })` for each deadline, in trips: the reminder and the due-morning
 * notice, none for a completed deadline or one with no due date. One already due is still in the answer; a phone alert is
 * only set for a later one. iOS: `DeadlineLocalNotifications.sync` with `DeadlineNotificationCopy`.
 */
suspend fun RulebookEngine.deadlineReminderNotices(deadlines: List<DeadlineOfJob>, timeZone: String): List<List<DeadlineReminderNotice>>? =
    batchInTrips(deadlines.map { (deadline, jobName) ->
        RuleCall("deadlineReminderNotices", args(JsonObject(mapOf(
            "deadline" to deadline, "jobName" to JsonPrimitive(jobName), "timeZone" to JsonPrimitive(timeZone),
        ))))
    }).map { answer ->
        (answer.valueOrNull() as? JsonArray ?: return null).map { element ->
            val notice = element as? JsonObject ?: return null
            DeadlineReminderNotice(
                type = notice["type"].asText() ?: return null,
                title = notice["title"].asText() ?: return null,
                message = notice["message"].asText() ?: return null,
                fireAtMs = notice["fireAtMs"].asNumber()?.toLong() ?: return null,
                endsAtMs = notice["endsAtMs"].asNumber()?.toLong() ?: return null,
            )
        }
    }

/**
 * `filterDeadlines(items, { responsible: "id:<personId>" }, nowMs, timeZone, roster)`: the deadlines [personId] is responsible
 * for, under any id they go by, whatever their level (`scopedDeadlines` leaves out other people's for an operative only).
 * iOS `DeadlineLocalNotifications.sync` keeps `item.assigneeUserIds.contains(currentUserId)`.
 */
suspend fun RulebookEngine.deadlinesResponsibleFor(
    deadlines: List<JsonObject>,
    personId: String,
    roster: List<JsonObject>,
    nowMs: Long,
    timeZone: String,
): List<JsonObject>? {
    if (deadlines.isEmpty()) return emptyList()
    val rows = call("filterDeadlines", args(
        JsonArray(deadlines), JsonObject(mapOf("responsible" to JsonPrimitive("id:$personId"))),
        JsonPrimitive(nowMs), JsonPrimitive(timeZone), JsonArray(roster),
    )).valueOrNull() as? JsonArray ?: return null
    return rows.map { it as? JsonObject ?: return null }
}

/**
 * `notificationPreferenceAllowsDelivery(parseUserNotificationPreferences(stored), type)`: whether this person's My
 * notifications lets a phone alert of [type] through. Types with no toggle are let through. iOS:
 * `NotificationService.deliveryAllowed`.
 */
suspend fun RulebookEngine.notificationAlertAllowed(storedPreferences: JsonObject?, type: String): Boolean? {
    val preferences = parseUserNotificationPreferences(storedPreferences) ?: return null
    return call("notificationPreferenceAllowsDelivery", args(preferences, JsonPrimitive(type))).valueOrNull().asYesNo()
}

/** `notificationDeliversDevicePush(type)`: whether the server pushes a notice of [type]; a phone never sets its own for one. */
suspend fun RulebookEngine.notificationDeliversDevicePush(type: String): Boolean? =
    call("notificationDeliversDevicePush", args(JsonPrimitive(type)), memo = true).valueOrNull().asYesNo()

/** Where an inbox row goes: its document [id] and [path] (`organizations/{orgId}/notifications/{id}`). */
data class NoticePlace(val id: String, val path: String)

/**
 * One of `deadlineReminderRowPlan`'s rows, as a new document to write at [path]. [ifTaken] (1.188.0): where the same fields go
 * when a row stands under that id already; null: then nothing more is needed.
 */
data class DeadlineReminderRow(val path: String, val document: CreateDocument, val ifTaken: NoticePlace? = null) {
    /** This row at [ifTaken]; null when there is none. */
    fun elsewhere(): DeadlineReminderRow? = ifTaken?.let { DeadlineReminderRow(it.path, document.copy(documentId = it.id)) }
}

/** What a job's reminder rows are worked out from beside each deadline (`DeadlineReminderRowInput`). */
data class DeadlineReminderBasis(
    val organizationId: String,
    /** "site · job number", or the one there is. */
    val jobName: String,
    val timeZone: String,
    val roster: List<JsonObject>,
    /** The `operatives` rows, for somebody put on a deadline under one of those ids. */
    val catalogue: List<JsonObject>,
) {
    internal fun input(deadline: JsonObject) = mapOf(
        "organizationId" to JsonPrimitive(organizationId), "deadline" to deadline, "jobName" to JsonPrimitive(jobName), "timeZone" to JsonPrimitive(timeZone),
        "roster" to JsonArray(roster), "catalogue" to JsonArray(catalogue),
    )
}

/**
 * `deadlineReminderRowPlan({ organizationId, deadline, jobName, timeZone, roster, catalogue, nowMs, previous, stored })`
 * (1.172.0, P679; 1.188.0, point 67) for each deadline, in trips: the inbox rows of its reminder and due morning, one per notice
 * and signed-in person on it, none for a day that is over at [nowMs]. Each is whole and written only where none is stored:
 * `createdAt` is the notice's own time, and it names nobody as its cause (`actorUserId`), so it takes neither the server's time
 * nor the write metadata. iOS: `NotificationService.syncDeadlineInboxNotifications`.
 *
 * After a save, for the one deadline saved: [previous], the deadline before it (null for a new one, and when the page is only
 * opened), and for an admin [stored], the rows that stand once [deadlineReminderRowsToDelete]'s are gone
 * ([parseNotifications]' rows).
 */
suspend fun RulebookEngine.deadlineReminderRowPlan(
    basis: DeadlineReminderBasis,
    deadlines: List<JsonObject>,
    nowMs: Long?,
    previous: JsonObject? = null,
    stored: List<JsonObject>? = null,
): List<DeadlineReminderRow>? = batchInTrips(deadlines.map { deadline ->
    RuleCall("deadlineReminderRowPlan", args(JsonObject(
        basis.input(deadline) + listOfNotNull(nowMs?.let { "nowMs" to JsonPrimitive(it) }, previous?.let { "previous" to it }, stored?.let { "stored" to JsonArray(it) }),
    )))
}).flatMap { answer ->
    (answer.valueOrNull() as? JsonArray ?: return null).map { element ->
        val row = element as? JsonObject ?: return null
        if (row["createOnly"].asYesNo() != true) return null
        DeadlineReminderRow(
            path = row["path"].asText() ?: return null,
            document = CreateDocument(
                builder = CreateDocumentBuilder.NOTIFICATION,
                documentId = row["id"].asText() ?: return null,
                set = row["set"] as? JsonObject ?: return null,
                timestampFields = (row["timestampFields"] as? JsonArray ?: return null).map { it.asText() ?: return null },
                serverTimeFields = emptyList(),
                withWriteMetadata = false,
            ),
            ifTaken = when (val place = row["ifTaken"]) {
                null, JsonNull -> null
                is JsonObject -> NoticePlace(place["id"].asText() ?: return null, place["path"].asText() ?: return null)
                else -> return null
            },
        )
    }
}

/**
 * `deadlineReminderRowsToDelete({ …, nowMs, stored })` (1.188.0, point 67), for an admin only (§16): the ids of the rows about
 * [deadline] that an admin's save takes back before the new ones are made. [stored]: every row whose `relatedId` is the deadline
 * ([stableManagerId]), as [parseNotifications] reads them. A row that was shown is never in it. Null without an answer.
 * iOS: no twin yet.
 */
suspend fun RulebookEngine.deadlineReminderRowsToDelete(
    basis: DeadlineReminderBasis,
    deadline: JsonObject,
    nowMs: Long,
    stored: List<JsonObject>,
): List<String>? = (call("deadlineReminderRowsToDelete", args(JsonObject(
    basis.input(deadline) + mapOf("nowMs" to JsonPrimitive(nowMs), "stored" to JsonArray(stored)),
))).valueOrNull() as? JsonArray)?.map { it.asText() ?: return null }

/** `stableManagerId(id)`: [id] as a notice about its record stores it (`relatedId`): a UUID in upper case, any other id its fixed UUID. */
suspend fun RulebookEngine.stableManagerId(id: String): String? = call("stableManagerId", args(JsonPrimitive(id)), memo = true).valueOrNull().asText()
