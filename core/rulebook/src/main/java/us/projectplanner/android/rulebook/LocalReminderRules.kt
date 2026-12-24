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

/**
 * `materialDeliveryInstant(dayKey, clockMinutes, timeZone)` for each day, in trips: the moment the organisation's clock
 * reads [clockMinutes] on it, ISO-8601 UTC, right on a clock-change day. Used for the cut-off reminder's moments, because the
 * plan gives a clock time and days, and no export gives the moments (web proposal P680). iOS lets the phone repeat the
 * clock time itself (`UNCalendarNotificationTrigger` in the organisation's zone).
 */
suspend fun RulebookEngine.organizationClockInstants(dayKeys: List<String>, clockMinutes: Int, timeZone: String): List<String>? =
    batchInTrips(dayKeys.map { RuleCall("materialDeliveryInstant", args(JsonPrimitive(it), JsonPrimitive(clockMinutes), JsonPrimitive(timeZone))) })
        .map { it.valueOrNull().asText() ?: return null }

/**
 * For each moment (ISO-8601 UTC), when its organisation day ends: `dayKeyInOrganizationZone`, `addCalendarDayKeys` by one
 * and `organizationDayStartMs`, the organisation's next midnight, never the phone's. A reminder about that day alone is not
 * shown after it (web proposal P681 asks for this moment in the plans). iOS sets none and leaves a missed one to the phone.
 */
suspend fun RulebookEngine.organizationDayEnds(moments: List<String>, timeZone: String): List<Long>? {
    val days = batchInTrips(moments.map { RuleCall("dayKeyInOrganizationZone", args(JsonPrimitive(it), JsonPrimitive(timeZone))) })
        .map { it.valueOrNull().asText() ?: return null }
    val next = addCalendarDayKeysEach(days.map { it to 1 }) ?: return null
    return batchInTrips(next.map { RuleCall("organizationDayStartMs", args(JsonPrimitive(it), JsonPrimitive(timeZone))) })
        .map { it.valueOrNull().asNumber()?.toLong() ?: return null }
}

/** One of `qualificationExpiryReminders`: [key] is one per qualification, window and audience. */
data class QualificationReminder(val key: String, val title: String, val body: String, val fireAtMs: Long)

/**
 * `qualificationExpiryReminders({ viewer, people, operatives, nowMs, timeZone })`: 3 months, 1 month, 1 week and 1 day
 * before each expiry; an operative's own, everyone else those of the people they line-manage. Ones already due are left out.
 * iOS: `NotificationService.qualificationReminderSchedule`.
 */
suspend fun RulebookEngine.qualificationExpiryReminders(
    viewer: JsonObject,
    people: List<JsonObject>,
    operatives: List<JsonObject>,
    nowMs: Long,
    timeZone: String,
): List<QualificationReminder>? {
    val rows = call("qualificationExpiryReminders", args(JsonObject(mapOf(
        "viewer" to viewer,
        "people" to JsonArray(people),
        "operatives" to JsonArray(operatives),
        "nowMs" to JsonPrimitive(nowMs),
        "timeZone" to JsonPrimitive(timeZone),
    )))).valueOrNull() as? JsonArray ?: return null
    return rows.map { element ->
        val row = element as? JsonObject ?: return null
        QualificationReminder(
            key = row["key"].asText() ?: return null,
            title = row["title"].asText() ?: return null,
            body = row["body"].asText() ?: return null,
            fireAtMs = row["fireAtMs"].asNumber()?.toLong() ?: return null,
        )
    }
}

/** One of `deadlineReminderNotices`: [type] is `deadline_reminder` or `deadline_due`. */
data class DeadlineReminderNotice(val type: String, val title: String, val message: String, val fireAtMs: Long)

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
