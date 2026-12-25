package us.projectplanner.android.rulebook

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

/*
 * Deadlines (RULEBOOK §23 "How a deadline reads", §1 document readers). iOS: `Rulebook+DeadlineDisplay.swift`,
 * `Rulebook+OperationsDocuments.swift` and `FirebaseBackend.deadlines(fromDocument:)`. Kotlin decides nothing.
 */

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.asStrings(): List<String>? =
    (this as? JsonArray)?.map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: return null }

private fun JsonElement?.asInt(): Int? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull?.toInt()

/** `deadlinesDocumentId(projectId, isSmallWorks)`: `deadlines_{projects|smallWorks}_{KEY}` under `settings`. */
suspend fun RulebookEngine.deadlinesDocumentId(projectId: String, isSmallWorks: Boolean): String? =
    call("deadlinesDocumentId", args(JsonPrimitive(projectId), JsonPrimitive(isSmallWorks)), memo = true).valueOrNull().asText()

/** `DEADLINE_ASSIGNMENTS_DOCUMENT_ID`: the `settings` document naming who is assigned on each job's deadlines. */
suspend fun RulebookEngine.deadlineAssignmentsDocumentId(): String? =
    (constant("DEADLINE_ASSIGNMENTS_DOCUMENT_ID").valueOrNull() as? JsonPrimitive)?.takeIf { it.isString }?.content

/**
 * `parseDeadlineDocument(id, data, { projectId, timeZone })`: `{ items, … }`, items ordered by due day. A missing
 * document is read as `{}` (no deadlines). iOS: `FirebaseBackend.deadlines(fromDocument:data:projectKey:)`.
 */
suspend fun RulebookEngine.parseDeadlineDocument(documentId: String, data: JsonObject?, projectId: String, timeZone: String): JsonObject? =
    call(
        "parseDeadlineDocument",
        args(JsonPrimitive(documentId), data ?: JsonObject(emptyMap()), JsonObject(mapOf("projectId" to JsonPrimitive(projectId), "timeZone" to JsonPrimitive(timeZone)))),
    ).valueOrNull() as? JsonObject

/**
 * A read deadline (`parseDeadlineItem`) in the shape `deadlineDisplay` reads, as iOS `RulebookDeadlineDisplayInput`:
 * `due`, `start`, `completedAt` from the reader's `…Ms`, and [createdAt] as `deadlineCreatedAt(history)` gives it
 * (1.148.0, P26: ISO-8601 UTC, null with no "created" entry), the start of a deadline's pace line when it has no start.
 */
fun deadlineRuleRow(item: JsonObject, createdAt: String? = null): JsonObject = JsonObject(mapOf(
    "status" to (item["status"] ?: JsonNull),
    "progress" to (item["progress"] ?: JsonPrimitive(0)),
    "due" to (item["dueMs"] ?: JsonNull),
    "start" to (item["startMs"] ?: JsonNull),
    "createdAt" to (createdAt?.let(::JsonPrimitive) ?: JsonNull),
    "completedAt" to (item["completedAtMs"] ?: JsonNull),
    "title" to (item["title"] ?: JsonPrimitive("")),
))

/**
 * `canManageDeadlines(user)` (1.166.0, P630): may this person add and change a job's deadlines? [user] is the signed-in
 * person's users document. Null: no answer. iOS has no wrapper yet: `ProjectDeadlinesView` asks `!isOperativeMode()`.
 */
suspend fun RulebookEngine.canManageDeadlines(user: JsonObject): Boolean? =
    (call("canManageDeadlines", args(user)).valueOrNull() as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

/**
 * `scopedDeadlines({ deadlines, viewer, roster })` (1.148.0, P21): the deadlines this viewer sees, as given and in
 * order. An operative sees those assigned to them under any id they go by (`personIdSet`); admins, managers and a
 * viewer not known yet see every one. [roster] is every users document of the organisation. Null without an answer.
 * iOS: `DLStore.scopedItems` in Swift at iOS main cd9b924 (the hand-off moves it to this export).
 */
suspend fun RulebookEngine.scopedDeadlines(deadlines: List<JsonObject>, viewer: JsonObject?, roster: List<JsonObject>): List<JsonObject>? {
    val answer = call("scopedDeadlines", args(JsonObject(mapOf(
        "deadlines" to JsonArray(deadlines),
        "viewer" to (viewer ?: JsonNull),
        "roster" to JsonArray(roster),
    )))).valueOrNull() as? JsonArray ?: return null
    return answer.map { it as? JsonObject ?: return null }
}

/**
 * `deadlineCreatedAt(history)` (1.148.0, P26): when the deadline was added, from its "created" history entry, as
 * ISO-8601 UTC (`Maybe(null)` when it has none or its time can't be read; null: no answer). Passed to `deadlineDisplay`
 * as `createdAt`. iOS:
 * `DLModels.createdAt` in Swift at iOS main cd9b924.
 */
suspend fun RulebookEngine.deadlineCreatedAt(history: JsonElement?): Maybe<String>? =
    when (val v = (call("deadlineCreatedAt", args(history ?: JsonNull)) as? RuleAnswer.Value)?.json) {
        null -> null
        JsonNull -> Maybe(null)
        is JsonPrimitive -> if (v.isString) Maybe(v.content) else null
        else -> null
    }

/**
 * [deadlineCreatedAt] for each item's `history` (as `parseDeadlineDocument` reads it), in trips ([batchInTrips]), in
 * order. Null when any answer is missing.
 */
suspend fun RulebookEngine.deadlineCreatedAts(items: List<JsonObject>): List<String?>? {
    if (items.isEmpty()) return emptyList()
    return batchInTrips(items.map { RuleCall("deadlineCreatedAt", args(it["history"] ?: JsonNull)) }).map { answer ->
        when (val v = (answer as? RuleAnswer.Value)?.json ?: return null) {
            JsonNull -> null
            is JsonPrimitive -> if (v.isString) v.content else return null
            else -> return null
        }
    }
}

/**
 * `deadlineDisplay(item, nowMs, timeZone)` for many deadlines in trips of [READ_EACH_PER_TRIP] ([batchInTrips]), in
 * order. Null when any answer is missing. iOS: `CanonicalBusinessEngine.deadlineDisplay`.
 */
suspend fun RulebookEngine.deadlineDisplays(items: List<JsonObject>, nowMs: Long, timeZone: String, createdAts: List<String?> = emptyList()): List<JsonObject>? {
    if (items.isEmpty()) return emptyList()
    return batchInTrips(items.mapIndexed { i, it -> RuleCall("deadlineDisplay", args(deadlineRuleRow(it, createdAts.getOrNull(i)), JsonPrimitive(nowMs.toDouble()), JsonPrimitive(timeZone))) })
        .map { it.valueOrNull() as? JsonObject ?: return null }
}

/** `deadlineTabCounts(items, nowMs, timeZone)`: a count per `DEADLINE_TABS` key. iOS: `CanonicalBusinessEngine.deadlineTabCounts`. */
suspend fun RulebookEngine.deadlineTabCounts(items: List<JsonObject>, nowMs: Long, timeZone: String, createdAts: List<String?> = emptyList()): Map<String, Int>? {
    val row = call("deadlineTabCounts", args(JsonArray(items.mapIndexed { i, it -> deadlineRuleRow(it, createdAts.getOrNull(i)) }), JsonPrimitive(nowMs.toDouble()), JsonPrimitive(timeZone)))
        .valueOrNull() as? JsonObject ?: return null
    return row.mapValues { (_, v) -> v.asInt() ?: return null }
}

/** `deadlineSummaryLine(items, nowMs, timeZone)`: "2 of 3 complete · 1 on time · Next: …". */
suspend fun RulebookEngine.deadlineSummaryLine(items: List<JsonObject>, nowMs: Long, timeZone: String, createdAts: List<String?> = emptyList()): String? =
    call("deadlineSummaryLine", args(JsonArray(items.mapIndexed { i, it -> deadlineRuleRow(it, createdAts.getOrNull(i)) }), JsonPrimitive(nowMs.toDouble()), JsonPrimitive(timeZone)))
        .valueOrNull().asText()

/** `deadlineDayText(dayKey, withYear)`: "Fri 27 Nov" (or with the year). */
suspend fun RulebookEngine.deadlineDayText(dayKey: String, withYear: Boolean = false): String? =
    call("deadlineDayText", args(JsonPrimitive(dayKey), JsonPrimitive(withYear)), memo = true).valueOrNull().asText()

/** `deadlineShortDayText(dayKey)`: "27 Nov"; "" for none. iOS: `DLFormat.day` (Swift's own). */
suspend fun RulebookEngine.deadlineShortDayText(dayKey: String): String? =
    call("deadlineShortDayText", args(JsonPrimitive(dayKey)), memo = true).valueOrNull().asText()

/**
 * `deadlineMovedNote(fromDue, toDue, timeZone)`: "Moved 1 day from 27 Nov" / "Brought forward 2 days from 27 Nov"; ""
 * when the two days are the same or either is missing. Both dues are instants (epoch ms, as iOS passes them); the
 * rulebook turns each into the organisation-zone day key of [timeZone] (`dueDayKey`). iOS:
 * `CanonicalBusinessEngine.deadlineMovedNote(from:to:timeZone:)` (`Rulebook+DeadlineDisplay.swift`). No answer: null.
 */
suspend fun RulebookEngine.deadlineMovedNote(fromMs: Long?, toMs: Long?, timeZone: String): String? =
    call("deadlineMovedNote", deadlineMovedNoteArgs(msOrNull(fromMs), msOrNull(toMs), timeZone)).valueOrNull().asText()

/**
 * The moved note of each read deadline (`parseDeadlineItem`), in order, in trips of [READ_EACH_PER_TRIP] ([batchInTrips]): [deadlineMovedNote] of the item's
 * `originalDueMs` to its `dueMs`, as iOS `DLDeadline.movedNote` (`DLModels.swift`). "" for one that never moved.
 * Null when any answer is missing.
 */
suspend fun RulebookEngine.deadlineMovedNotes(items: List<JsonObject>, timeZone: String): List<String>? {
    if (items.isEmpty()) return emptyList()
    return batchInTrips(items.map { RuleCall("deadlineMovedNote", deadlineMovedNoteArgs(it, timeZone)) })
        .map { it.valueOrNull().asText() ?: return null }
}

/**
 * `deadlineStatusLabel(status)` of each read deadline (`parseDeadlineItem`), in order: its stored status in words ("In
 * progress"), never the worked-out one ([deadlineDisplays]). In trips ([batchInTrips]). Null when any answer is missing.
 * iOS: `DLStatus.label` in Swift (`DLModels.swift`); web: the badge on a deadline's page.
 */
suspend fun RulebookEngine.deadlineStatusLabels(items: List<JsonObject>): List<String>? {
    if (items.isEmpty()) return emptyList()
    return batchInTrips(items.map { RuleCall("deadlineStatusLabel", args(it["status"] ?: JsonNull)) }).map { it.valueOrNull().asText() ?: return null }
}

/** One line of a deadline's history: what happened, and who and when. [type] is the stored entry's, for its symbol only. */
data class DeadlineHistoryLine(val id: String, val text: String, val stamp: String, val type: String)

/**
 * `deadlineHistoryLines(item, timeZone)` (RULEBOOK 1.169.0 §23, P634) of each read deadline (`parseDeadlineItem`), in the
 * stored order, on the organisation's clock ([timeZone]). In trips ([batchInTrips]). Null when any answer is missing.
 * iOS: `DLChange.line` and `DLHistoryRow` in Swift.
 */
suspend fun RulebookEngine.deadlineHistoryLines(items: List<JsonObject>, timeZone: String): List<List<DeadlineHistoryLine>>? {
    if (items.isEmpty()) return emptyList()
    return batchInTrips(items.map { RuleCall("deadlineHistoryLines", args(it, JsonPrimitive(timeZone))) }).mapIndexed { i, answer ->
        val entries = (items[i]["history"] as? JsonArray).orEmpty()
        (answer.valueOrNull() as? JsonArray ?: return null).mapIndexed { n, line ->
            val row = line as? JsonObject ?: return null
            DeadlineHistoryLine(
                id = row["id"].asText() ?: return null, text = row["text"].asText() ?: return null, stamp = row["stamp"].asText() ?: return null,
                type = (entries.getOrNull(n) as? JsonObject)?.get("type").asText().orEmpty(),
            )
        }
    }
}

/**
 * The deadlines that wait on one, in words: "2 deadlines depend on this" over a line each, and what Reschedule says under
 * them. All empty when none does.
 */
@Serializable
data class DeadlineDependants(
    val heading: String = "", val rows: List<String> = emptyList(), val note: String = "",
    /** The deadline each of [rows] is about, by its id as given. */
    val ids: List<String> = emptyList(),
)

/**
 * `deadlineDependants(items, id, timeZone)` (RULEBOOK 1.169.0 §23, P634) for each of [ids], over [items], every read
 * deadline of the job. Only what the rule reads is sent, and only of the deadlines that wait on something: the others are
 * never among the answer. In trips ([batchInTrips]). Null when any answer is missing. iOS: `DLStore.dependents(of:)`.
 */
suspend fun RulebookEngine.deadlineDependants(items: List<JsonObject>, ids: List<String>, timeZone: String): List<DeadlineDependants>? {
    if (ids.isEmpty()) return emptyList()
    val waiting = JsonArray(items.filterNot { (it["dependsOn"] as? JsonArray).isNullOrEmpty() }.map { item ->
        JsonObject(listOf("id", "title", "dueMs", "dependsOn").associateWith { item[it] ?: JsonNull })
    })
    return batchInTrips(ids.map { RuleCall("deadlineDependants", args(waiting, JsonPrimitive(it), JsonPrimitive(timeZone))) }).map { answer ->
        val row = answer.valueOrNull() as? JsonObject ?: return null
        val rows = row["rows"] as? JsonArray ?: return null
        DeadlineDependants(
            heading = row["heading"].asText() ?: return null,
            rows = rows.map { (it as? JsonObject)?.get("text").asText() ?: return null },
            note = row["note"].asText() ?: return null,
            ids = rows.map { (it as? JsonObject)?.get("id").asText() ?: return null },
        )
    }
}

private fun msOrNull(ms: Long?): JsonElement = ms?.let { JsonPrimitive(it.toDouble()) } ?: JsonNull

private fun deadlineMovedNoteArgs(from: JsonElement, to: JsonElement, timeZone: String) = args(from, to, JsonPrimitive(timeZone))

/**
 * The arguments of `deadlineMovedNote` for a read deadline: the reader's `originalDueMs` (null when it was never
 * rescheduled) and `dueMs`, each passed as read, and the organisation's zone. Nothing is decided here.
 */
internal fun deadlineMovedNoteArgs(item: JsonObject, timeZone: String): JsonArray =
    deadlineMovedNoteArgs(item["originalDueMs"] ?: JsonNull, item["dueMs"] ?: JsonNull, timeZone)

/**
 * `deadlineAssignedProjectIds(data, personIds, jobIds)`: the stored ids of the jobs whose deadlines name this person, among
 * [jobIds]. Null [jobIds]: no job is loaded yet, and the answer is the document's own keys (the job ids in capitals), as web
 * `deadlineStore.loadAssignedProjectIds` asks for the job reads.
 * iOS: `FirebaseBackend.loadDeadlineAssignedProjectIds` (operatives only, for their job list).
 */
suspend fun RulebookEngine.deadlineAssignedProjectIds(data: JsonObject?, personIds: List<String>, jobIds: List<String>?): List<String>? =
    call(
        "deadlineAssignedProjectIds",
        args(
            data ?: JsonObject(emptyMap()), JsonArray(personIds.map(::JsonPrimitive)),
            jobIds?.let { ids -> JsonArray(ids.map(::JsonPrimitive)) } ?: JsonNull,
        ),
    ).valueOrNull().asStrings()
