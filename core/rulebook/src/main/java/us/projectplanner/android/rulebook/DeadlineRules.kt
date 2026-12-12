package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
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
 * `due`, `start`, `completedAt` from the reader's `…Ms`. `createdAt` is not sent: iOS takes it from the "created"
 * history entry in Swift (proposal, see the report), so a deadline with no start has no pace line here yet.
 */
fun deadlineRuleRow(item: JsonObject): JsonObject = JsonObject(mapOf(
    "status" to (item["status"] ?: JsonNull),
    "progress" to (item["progress"] ?: JsonPrimitive(0)),
    "due" to (item["dueMs"] ?: JsonNull),
    "start" to (item["startMs"] ?: JsonNull),
    "createdAt" to JsonNull,
    "completedAt" to (item["completedAtMs"] ?: JsonNull),
    "title" to (item["title"] ?: JsonPrimitive("")),
))

/**
 * `deadlineDisplay(item, nowMs, timeZone)` for many deadlines in trips of [READ_EACH_PER_TRIP] ([batchInTrips]), in
 * order. Null when any answer is missing. iOS: `CanonicalBusinessEngine.deadlineDisplay`.
 */
suspend fun RulebookEngine.deadlineDisplays(items: List<JsonObject>, nowMs: Long, timeZone: String): List<JsonObject>? {
    if (items.isEmpty()) return emptyList()
    return batchInTrips(items.map { RuleCall("deadlineDisplay", args(deadlineRuleRow(it), JsonPrimitive(nowMs.toDouble()), JsonPrimitive(timeZone))) })
        .map { it.valueOrNull() as? JsonObject ?: return null }
}

/** `deadlineTabCounts(items, nowMs, timeZone)`: a count per `DEADLINE_TABS` key. iOS: `CanonicalBusinessEngine.deadlineTabCounts`. */
suspend fun RulebookEngine.deadlineTabCounts(items: List<JsonObject>, nowMs: Long, timeZone: String): Map<String, Int>? {
    val row = call("deadlineTabCounts", args(JsonArray(items.map(::deadlineRuleRow)), JsonPrimitive(nowMs.toDouble()), JsonPrimitive(timeZone)))
        .valueOrNull() as? JsonObject ?: return null
    return row.mapValues { (_, v) -> v.asInt() ?: return null }
}

/** `deadlineSummaryLine(items, nowMs, timeZone)`: "2 of 3 complete · 1 on time · Next: …". */
suspend fun RulebookEngine.deadlineSummaryLine(items: List<JsonObject>, nowMs: Long, timeZone: String): String? =
    call("deadlineSummaryLine", args(JsonArray(items.map(::deadlineRuleRow)), JsonPrimitive(nowMs.toDouble()), JsonPrimitive(timeZone)))
        .valueOrNull().asText()

/** `deadlineDayText(dayKey, withYear)`: "Fri 27 Nov" (or with the year). */
suspend fun RulebookEngine.deadlineDayText(dayKey: String, withYear: Boolean = false): String? =
    call("deadlineDayText", args(JsonPrimitive(dayKey), JsonPrimitive(withYear)), memo = true).valueOrNull().asText()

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

private fun msOrNull(ms: Long?): JsonElement = ms?.let { JsonPrimitive(it.toDouble()) } ?: JsonNull

private fun deadlineMovedNoteArgs(from: JsonElement, to: JsonElement, timeZone: String) = args(from, to, JsonPrimitive(timeZone))

/**
 * The arguments of `deadlineMovedNote` for a read deadline: the reader's `originalDueMs` (null when it was never
 * rescheduled) and `dueMs`, each passed as read, and the organisation's zone. Nothing is decided here.
 */
internal fun deadlineMovedNoteArgs(item: JsonObject, timeZone: String): JsonArray =
    deadlineMovedNoteArgs(item["originalDueMs"] ?: JsonNull, item["dueMs"] ?: JsonNull, timeZone)

/**
 * `deadlineAssignedProjectIds(data, personIds, jobIds)`: the stored ids of the jobs whose deadlines name this person.
 * iOS: `FirebaseBackend.loadDeadlineAssignedProjectIds` (operatives only, for their job list).
 */
suspend fun RulebookEngine.deadlineAssignedProjectIds(data: JsonObject?, personIds: List<String>, jobIds: List<String>): List<String>? =
    call(
        "deadlineAssignedProjectIds",
        args(data ?: JsonObject(emptyMap()), JsonArray(personIds.map(::JsonPrimitive)), JsonArray(jobIds.map(::JsonPrimitive))),
    ).valueOrNull().asStrings()
