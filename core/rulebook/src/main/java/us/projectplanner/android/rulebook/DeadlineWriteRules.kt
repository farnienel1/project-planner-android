package us.projectplanner.android.rulebook

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/*
 * Changing a job's deadlines (RULEBOOK §23, 1.157.0: P241, P242; web lib/canonical/deadlineWrites.ts and taskNotices.ts).
 * Each change takes the deadline as `parseDeadlineItem` read it and gives it changed, with its history lines, or the
 * words of a refusal; `deadlineListSavePlan` then lays it on the job's stored list. The iPhone builds these in Swift at
 * iOS main cd9b924 (`DLModels`, `DLScreens`, `ProjectDeadlinesView`); the 1.157.0 hand-off moves it to these exports.
 * Kotlin passes inputs and returns answers; null means no answer ("Couldn't load the rules — try again").
 */

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun str(value: String?): JsonElement = value?.let(::JsonPrimitive) ?: JsonNull

/**
 * Who makes a change, when, and the ids of the history lines it may add (`DeadlineChangeBy`; a form save uses up to
 * three). [author] is `personSignatureName` of the person signed in.
 */
data class DeadlineChangeBy(val author: String, val atMs: Long, val newIds: List<String>) {
    internal fun json() = JsonObject(mapOf(
        "author" to JsonPrimitive(author),
        "atMs" to JsonPrimitive(atMs),
        "newIds" to JsonArray(newIds.map(::JsonPrimitive)),
    ))
}

/** A change the rulebook made, or the words of its refusal (`DeadlineChangeResult`). */
sealed interface DeadlineChange {
    /** The deadline changed, as `parseDeadlineItem` gives one. */
    data class Changed(val item: JsonObject) : DeadlineChange
    data class Refused(val message: String) : DeadlineChange
}

private fun RuleAnswer.deadlineChange(): DeadlineChange? {
    val row = valueOrNull() as? JsonObject ?: return null
    return when ((row["ok"] as? JsonPrimitive)?.booleanOrNull) {
        true -> (row["item"] as? JsonObject)?.let(DeadlineChange::Changed)
        false -> row["message"].asText()?.let(DeadlineChange::Refused)
        null -> null
    }
}

/** A deadline as this phone holds it: [item] is `parseDeadlineItem` of the stored row [raw]. */
@Serializable
data class DeadlineCopy(val item: JsonObject, val raw: JsonElement)

/**
 * `parseDeadlineItem(raw, { projectId, timeZone })` for each row of a stored `items` list, in stored order (never
 * sorted), in trips, each beside the row it was read from. A row the rulebook reads as no deadline (no id) or fails on
 * ([RuleAnswer.NoAnswer.threw]) is left out. A save is planned on the stored list itself, so it keeps a row with no id;
 * with one the reader fails on, [deadlineListSavePlan] reads that row too and has no answer, so nothing is saved (P786).
 * Null when any answer is missing, or it fails on some and reads none ([restWasRead]). iOS: `FirebaseBackend.deadlines(fromDocument:)`.
 */
suspend fun RulebookEngine.parseDeadlineItems(raws: List<JsonElement>, projectId: String, timeZone: String): List<DeadlineCopy>? {
    if (raws.isEmpty()) return emptyList()
    val options = JsonObject(mapOf("projectId" to JsonPrimitive(projectId), "timeZone" to JsonPrimitive(timeZone)))
    val answers = batchInTrips(raws.map { RuleCall("parseDeadlineItem", args(it, options)) })
    if (!answers.restWasRead("parseDeadlineItem")) return null
    return answers.zip(raws).mapNotNull { (answer, raw) ->
        if (answer.threw) return@mapNotNull null
        when (val value = (answer as? RuleAnswer.Value)?.json) {
            null -> return null
            JsonNull -> null
            is JsonObject -> DeadlineCopy(value, raw)
            else -> return null
        }
    }
}

/**
 * `deadlineFormSave({ existing, form, context, by, timeZone })`: the New / Edit deadline form as a deadline with its
 * history, or why it can't be saved. [existing] is the deadline as the form was opened on it, null for a new one;
 * [form] is `{ title, locations, trade, detail, dueDayKey, startDayKey, isCritical, reminder, assignees, siteAudit }`;
 * [context] `{ id, projectId, contextKind, userId }`. A due day before the start day is refused (the rulebook's default).
 * `dueDayKey` null or "" keeps a stored deadline without a due date as it is (1.187.0); a new one needs a due date.
 */
suspend fun RulebookEngine.deadlineFormSave(existing: JsonObject?, form: JsonObject, context: JsonObject, by: DeadlineChangeBy, timeZone: String): DeadlineChange? =
    call("deadlineFormSave", args(JsonObject(mapOf(
        "existing" to (existing ?: JsonNull),
        "form" to form,
        "context" to context,
        "by" to by.json(),
        "timeZone" to JsonPrimitive(timeZone),
    )))).deadlineChange()

/**
 * `deadlineFormValues(item, { nowMs, timeZone })` (1.169.0, P636): what the New / Edit form opens with: `{ title, detail,
 * locations, trade, start, due, people, critical, reminder, auditId }`, [item] null for a new one. `start` and `due` are
 * day keys; `start` null: the start date is off; `due` '': none yet.
 */
suspend fun RulebookEngine.deadlineFormValues(item: JsonObject?, nowMs: Long, timeZone: String): JsonObject? =
    call("deadlineFormValues", args(item ?: JsonNull, JsonObject(mapOf("nowMs" to JsonPrimitive(nowMs), "timeZone" to JsonPrimitive(timeZone))))).valueOrNull() as? JsonObject

/** The open form over a newer copy: [form] as `deadlineFormValues`, the names of the fields [both] changed, and what the form says. */
data class DeadlineFormOver(val form: JsonObject, val both: List<String>, val message: String)

/**
 * `deadlineFormOverNewer({ opened, typed, newer, pickedFileName, pickedFileURL, timeZone })` (1.169.0, P636): what was
 * [typed] laid over the deadline as somebody else left it. [opened] is the deadline as the form was opened on it (null: a
 * new one), [typed] the form as `deadlineFormValues` gives one, [newer] null when the deadline was deleted: it can't be
 * saved then. The next save is made on [newer]. Web `lib/deadlines/editForm.ts`; the iPhone keeps nothing yet.
 *
 * [pickedFileName] (1.179.0, P793): the file picked on the form, null for none (left out of the call, which is the same);
 * then "file" is in [DeadlineFormOver.both] when somebody else has attached another one. [pickedFileURL]: the `fileURL` it
 * is stored under, once this form has uploaded it, so an earlier save of the form itself is not taken for theirs.
 */
suspend fun RulebookEngine.deadlineFormOverNewer(
    opened: JsonObject?, typed: JsonObject, newer: JsonObject?, timeZone: String, pickedFileName: String? = null, pickedFileURL: String? = null,
): DeadlineFormOver? {
    val answer = call("deadlineFormOverNewer", args(JsonObject(buildMap {
        put("opened", opened ?: JsonNull)
        put("typed", typed)
        put("newer", newer ?: JsonNull)
        put("timeZone", JsonPrimitive(timeZone))
        pickedFileName?.let { put("pickedFileName", JsonPrimitive(it)) }
        pickedFileURL?.let { put("pickedFileURL", JsonPrimitive(it)) }
    }))).valueOrNull() as? JsonObject ?: return null
    return DeadlineFormOver(
        form = answer["form"] as? JsonObject ?: return null,
        both = (answer["both"] as? JsonArray ?: return null).map { it.asText() ?: return null },
        message = answer["message"].asText() ?: return null,
    )
}

/** `deadlineRescheduled(item, { dueDayKey, reason, note }, by, timeZone)`: moved to another day, with its reason kept. */
suspend fun RulebookEngine.deadlineRescheduled(item: JsonObject, dueDayKey: String?, reason: String?, note: String?, by: DeadlineChangeBy, timeZone: String): DeadlineChange? =
    call("deadlineRescheduled", args(
        item,
        JsonObject(mapOf("dueDayKey" to str(dueDayKey), "reason" to str(reason), "note" to str(note))),
        by.json(),
        JsonPrimitive(timeZone),
    )).deadlineChange()

/** `deadlineProgressed(item, percent, by)`: the progress set, 0–100. */
suspend fun RulebookEngine.deadlineProgressed(item: JsonObject, percent: Int, by: DeadlineChangeBy): JsonObject? =
    call("deadlineProgressed", args(item, JsonPrimitive(percent), by.json())).valueOrNull() as? JsonObject

/** `deadlineCompleted(item, by)`: marked complete now. */
suspend fun RulebookEngine.deadlineCompleted(item: JsonObject, by: DeadlineChangeBy): JsonObject? =
    call("deadlineCompleted", args(item, by.json())).valueOrNull() as? JsonObject

/** `deadlineReopened(item, by)`: a completed deadline open again, at the progress it had. */
suspend fun RulebookEngine.deadlineReopened(item: JsonObject, by: DeadlineChangeBy): JsonObject? =
    call("deadlineReopened", args(item, by.json())).valueOrNull() as? JsonObject

/**
 * `deadlineListSavePlan(input)`: what one save writes: `{ changed, rows, notApplied, message, set, serverTimeFields,
 * assignments }`. [stored] is the document's `items` as stored now, [base] the changed deadlines as they were opened
 * (empty for a new one), [next] as they are now, both as `parseDeadlineItem` gives them, and [loaded] the stored rows
 * they were read from, when this phone kept them. A deadline somebody else changed or deleted meanwhile is not written
 * over: `message` says which.
 */
suspend fun RulebookEngine.deadlineListSavePlan(
    projectId: String,
    stored: JsonArray,
    base: List<JsonObject>,
    next: List<JsonObject>,
    loaded: List<JsonElement>? = null,
): JsonObject? =
    call("deadlineListSavePlan", args(JsonObject(mapOf(
        "projectId" to JsonPrimitive(projectId),
        "stored" to stored,
        "base" to JsonArray(base),
        "next" to JsonArray(next),
    ) + (loaded?.let { mapOf("loaded" to JsonArray(it)) } ?: emptyMap())))).valueOrNull() as? JsonObject

/**
 * `deadlineAssignedNotices(input)`: "Deadline assigned" for each person newly put on a deadline: `{ id, title, message,
 * dayKey, relatedId, recipientUserId }`. [previousAssigneeIds] are the people as the form was opened, [actor] and
 * [roster] `users` rows. Who is told is `deadlineAssignedRecipients` (never the person themselves, nor a ghost).
 */
suspend fun RulebookEngine.deadlineAssignedNotices(
    deadline: JsonObject,
    previousAssigneeIds: List<String>,
    projectName: String,
    createdBy: String,
    actor: JsonObject,
    roster: List<JsonObject>,
): List<JsonObject>? =
    (call("deadlineAssignedNotices", args(JsonObject(mapOf(
        "deadline" to deadline,
        "previousAssigneeIds" to JsonArray(previousAssigneeIds.map(::JsonPrimitive)),
        "projectName" to JsonPrimitive(projectName),
        "createdBy" to JsonPrimitive(createdBy),
        "actor" to actor,
        "roster" to JsonArray(roster),
    )))).valueOrNull() as? JsonArray)?.map { it as? JsonObject ?: return null }

/** `DEADLINE_RESCHEDULE_REASONS`: the reasons a due date can be moved for, in order. */
suspend fun RulebookEngine.deadlineRescheduleReasons(): List<String>? = constantStrings("DEADLINE_RESCHEDULE_REASONS")

/** `deadlineRescheduleReasonError(reason, note)`: what is missing from the reason (`Maybe(null)`: nothing). */
suspend fun RulebookEngine.deadlineRescheduleReasonError(reason: String?, note: String?): Maybe<String>? =
    when (val value = (call("deadlineRescheduleReasonError", args(str(reason), str(note))) as? RuleAnswer.Value)?.json) {
        null -> null
        JsonNull -> Maybe(null)
        else -> value.asText()?.let { Maybe(it) }
    }

/** `DEADLINE_REOPEN_LABEL`: "Reopen". */
suspend fun RulebookEngine.deadlineReopenLabel(): String? = textConstant("DEADLINE_REOPEN_LABEL")
