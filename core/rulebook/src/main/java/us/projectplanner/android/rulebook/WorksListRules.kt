package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// Projects and Small works lists (RULEBOOK §17, §21; web `lib/canonical/worksLists.ts`). iOS: `CanonicalBusinessEngine`
// wrappers of the same names (`WorksListScreenCache`). Kotlin only passes inputs and returns answers.

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.objects(): List<JsonObject>? = (this as? JsonArray)?.map { it as? JsonObject ?: return null }

private fun JsonElement?.string(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

/**
 * `workDocuments(projects, smallWorks)`: the rows of both collections, each id once (compared without case), projects
 * first. A job stored in both under one id (older builds did that) is the project; a placeholder is no job. The rows come
 * back as they were passed: only their ids and job numbers are sent, as iOS `ProjectWorksMerge.uniqueWorks` does. Two
 * empty lists are not asked about. Null without an answer. iOS: `CanonicalBusinessEngine.workDocuments`.
 */
suspend fun RulebookEngine.workDocuments(projects: List<JsonObject>, smallWorks: List<JsonObject>): List<JsonObject>? {
    if (projects.isEmpty() && smallWorks.isEmpty()) return emptyList()
    fun sent(rows: List<JsonObject>) =
        JsonArray(rows.map { JsonObject(mapOf("id" to (it["id"] ?: JsonNull), "jobNumber" to (it["jobNumber"] ?: JsonNull))) })
    val kept = call("workDocuments", args(sent(projects), sent(smallWorks))).valueOrNull().objects() ?: return null
    val byId = HashMap<JsonElement, JsonObject>()
    for (row in projects + smallWorks) row["id"]?.let { byId.putIfAbsent(it, row) }
    return kept.map { byId[it["id"] ?: return null] ?: return null }
}

/** `worksListMembership(jobs, kind)`: the documents of [kind] (`projects` / `smallWorks`) a list holds, once by id. */
suspend fun RulebookEngine.worksListMembership(jobs: List<JsonObject>, kind: String): List<JsonObject>? =
    call("worksListMembership", args(JsonArray(jobs), JsonPrimitive(kind))).valueOrNull().objects()

/** `visibleJobs(jobs, viewer, context)`: the jobs this viewer sees, in order. */
suspend fun RulebookEngine.visibleJobs(jobs: List<JsonObject>, viewer: JsonObject, context: JsonObject): List<JsonObject>? =
    call("visibleJobs", args(JsonArray(jobs), viewer, context)).valueOrNull().objects()

/**
 * `operativeJobIds(viewer, context)`: the stored ids of the jobs an operative is on through their own bookings, the tasks
 * assigned to them and [context]'s `deadlineJobIds`, each once without case (RULEBOOK §21). [context] is [visibleJobs]'s.
 * These are the ids their `jobQueryPlan` reads (P26). iOS: `CanonicalBusinessEngine.operativeJobIds`.
 */
suspend fun RulebookEngine.operativeJobIds(viewer: JsonObject, context: JsonObject): List<String>? =
    call("operativeJobIds", args(viewer, context)).valueOrNull().strings()

/** `worksTabCounts(jobs, now, timeZone)`: `{ all, active, upcoming, completed }`. */
suspend fun RulebookEngine.worksTabCounts(jobs: List<JsonObject>, nowIso: String, timeZone: String): JsonObject? =
    call("worksTabCounts", args(JsonArray(jobs), JsonPrimitive(nowIso), JsonPrimitive(timeZone))).valueOrNull() as? JsonObject

/** `worksInTab(jobs, tab, now, timeZone)`: the jobs under `active`, `upcoming`, `completed` or `all`, in order. */
suspend fun RulebookEngine.worksInTab(jobs: List<JsonObject>, tab: String, nowIso: String, timeZone: String): List<JsonObject>? =
    call("worksInTab", args(JsonArray(jobs), JsonPrimitive(tab), JsonPrimitive(nowIso), JsonPrimitive(timeZone))).valueOrNull().objects()

/** `jobWorkStatus(job, now, timeZone)`: `active`, `upcoming`, `completed` or `inactive` on the organisation day. */
suspend fun RulebookEngine.jobWorkStatus(job: JsonObject, nowIso: String, timeZone: String): String? =
    call("jobWorkStatus", args(job, JsonPrimitive(nowIso), JsonPrimitive(timeZone))).valueOrNull().string()

/** `defaultWorksListTab(viewer)`: `mine` for people with My Projects / My Small works (`hasMyWorksList`), else `active`. */
suspend fun RulebookEngine.defaultWorksListTab(viewer: JsonObject): String? =
    call("defaultWorksListTab", args(viewer)).valueOrNull().string()

/** `myWorksTabLabel(kind)`: "My Projects" / "My Small works". */
suspend fun RulebookEngine.myWorksTabLabel(kind: String): String? =
    call("myWorksTabLabel", args(JsonPrimitive(kind)), memo = true).valueOrNull().string()

/** `myWorksEmptyTitle(kind)`: "No projects in your list yet" / "No small works in your list yet". */
suspend fun RulebookEngine.myWorksEmptyTitle(kind: String): String? =
    call("myWorksEmptyTitle", args(JsonPrimitive(kind)), memo = true).valueOrNull().string()

/**
 * `myWorksEmptyActionLabel(kind)`: "Choose projects" / "Choose small works", the empty My list's button that opens the
 * ⚙ picker. iOS: `CanonicalBusinessEngine.myWorksEmptyActionLabel` (`ProjectsView` / `SmallWorksView.myListEmptyState`).
 */
suspend fun RulebookEngine.myWorksEmptyActionLabel(kind: String): String? =
    call("myWorksEmptyActionLabel", args(JsonPrimitive(kind)), memo = true).valueOrNull().string()

/** `myWorksPicksPath(organizationId, uid)`: where the person's My lists are stored. */
suspend fun RulebookEngine.myWorksPicksPath(organizationId: String, uid: String): String? =
    call("myWorksPicksPath", args(JsonPrimitive(organizationId), JsonPrimitive(uid))).valueOrNull().string()

/** `parseMyWorksPicks(data)`: `{ projects, smallWorks }`, each a saved id list or null (never saved). */
suspend fun RulebookEngine.parseMyWorksPicks(data: JsonObject?): JsonObject? =
    call("parseMyWorksPicks", args(data ?: JsonNull)).valueOrNull() as? JsonObject

/** `myWorksList(jobs, picks, viewer, context, kind)`: the person's My list, in list order. */
suspend fun RulebookEngine.myWorksList(jobs: List<JsonObject>, picks: JsonObject, viewer: JsonObject, context: JsonObject, kind: String): List<JsonObject>? =
    call("myWorksList", args(JsonArray(jobs), picks, viewer, context, JsonPrimitive(kind))).valueOrNull().objects()

/** `hasMyWorksList(viewer)`: admins, super admins and managers outside operative mode get My Projects / My Small works. */
suspend fun RulebookEngine.hasMyWorksList(viewer: JsonObject): Boolean? =
    (call("hasMyWorksList", args(viewer)).valueOrNull() as? JsonPrimitive)?.takeUnless { it.isString }?.content?.toBooleanStrictOrNull()

// MARK: - The ⚙ My list picker (A38, RULEBOOK §21; iOS `MyWorksPickerSheet`, `FirebaseBackend+WorksListPicks.swift`)

private fun JsonElement?.strings(): List<String>? =
    (this as? JsonArray)?.map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: return null }

/**
 * `myWorksIds(picks, jobs, viewer, context, kind)`: the whole stored list of [kind] (ids of hidden or deleted jobs
 * included, they stay stored), or the pre-fill when it was never saved. The ⚙'s ticks start from it. iOS:
 * `CanonicalBusinessEngine.myWorksIds` (`ProjectsView.myWorksPickerStoredIds`).
 */
suspend fun RulebookEngine.myWorksIds(picks: JsonObject, jobs: List<JsonObject>, viewer: JsonObject, context: JsonObject, kind: String): List<String>? =
    call("myWorksIds", args(picks, JsonArray(jobs), viewer, context, JsonPrimitive(kind))).valueOrNull().strings()

/**
 * `myWorksPickerRows(jobs, picks, viewer, context, kind)`: every job of [kind] the person sees, `{ job, picked }`, in
 * list order. iOS: `CanonicalBusinessEngine.myWorksPickerRows`.
 */
suspend fun RulebookEngine.myWorksPickerRows(jobs: List<JsonObject>, picks: JsonObject, viewer: JsonObject, context: JsonObject, kind: String): List<JsonObject>? =
    call("myWorksPickerRows", args(JsonArray(jobs), picks, viewer, context, JsonPrimitive(kind))).valueOrNull().objects()

/**
 * `myWorksPicksAfterToggle(current, jobId, picked)`: the list after one tick (ids without case, at most
 * `MY_WORKS_PICKS_MAX`). iOS: `CanonicalBusinessEngine.myWorksPicksAfterToggle` (`MyWorksPickerGate.ids`).
 */
suspend fun RulebookEngine.myWorksPicksAfterToggle(current: List<String>, jobId: String, picked: Boolean): List<String>? =
    call(
        "myWorksPicksAfterToggle",
        args(JsonArray(current.map(::JsonPrimitive)), JsonPrimitive(jobId), JsonPrimitive(picked)),
        memo = true,
    ).valueOrNull().strings()

/**
 * `myWorksPicksWriteFields(kind, ids, updatedAt)` → `{ projects | smallWorks, updatedAt }`: the fields of one kind's
 * save, set-merged into `worksListPicks/{uid}`. `updatedAt` is passed as null here and written as the server time by the
 * caller, as iOS sets it to `FieldValue.serverTimestamp()` after the call (the rules ask `updatedAt == request.time`).
 * iOS: `CanonicalBusinessEngine.myWorksPicksWriteFields` (`FirebaseBackend.myWorksPicksWrite`).
 */
suspend fun RulebookEngine.myWorksPicksWriteFields(kind: String, ids: List<String>): JsonObject? =
    call(
        "myWorksPicksWriteFields",
        args(JsonPrimitive(kind), JsonArray(ids.map(::JsonPrimitive)), JsonNull),
    ).valueOrNull() as? JsonObject

// MARK: - An operative not matched to a row (RULEBOOK 1.137.0, P330; iOS `ProjectsView` / `SmallWorksView`
// `isUnmatchedOperativeWithJobs`, decided in Swift there)

/**
 * The words of the "not matched" empty list: `WORKS_LIST_UNMATCHED_OPERATIVE_TITLE` ("Jobs couldn’t be matched to
 * you"), `WORKS_LIST_UNMATCHED_OPERATIVE_MESSAGE` and `WORKS_LIST_RETRY_LABEL` ("Retry").
 */
data class WorksListUnmatchedWords(val title: String, val message: String, val retryLabel: String)

/**
 * `worksListUnmatchedOperative({ viewer, operatives, jobCount })`: the viewer is in operative mode, the organisation
 * holds a job of the list's kind ([jobCount], every document of the kind) and no `operatives` row is theirs by the §21
 * match (email or one of their ids; placeholder rows never count). Null: no answer. iOS: none (Swift
 * `isUnmatchedOperativeWithJobs`, which matched by email only).
 */
suspend fun RulebookEngine.worksListUnmatchedOperative(viewer: JsonObject, operatives: List<JsonObject>, jobCount: Int): Boolean? {
    val input = JsonObject(mapOf("viewer" to viewer, "operatives" to JsonArray(operatives), "jobCount" to JsonPrimitive(jobCount)))
    return (call("worksListUnmatchedOperative", args(input)).valueOrNull() as? JsonPrimitive)?.takeUnless { it.isString }?.content?.toBooleanStrictOrNull()
}

/** [WorksListUnmatchedWords] from the rulebook's three constants. Null: no answer. */
suspend fun RulebookEngine.worksListUnmatchedWords(): WorksListUnmatchedWords? = WorksListUnmatchedWords(
    title = constant("WORKS_LIST_UNMATCHED_OPERATIVE_TITLE").valueOrNull().string() ?: return null,
    message = constant("WORKS_LIST_UNMATCHED_OPERATIVE_MESSAGE").valueOrNull().string() ?: return null,
    retryLabel = constant("WORKS_LIST_RETRY_LABEL").valueOrNull().string() ?: return null,
)
