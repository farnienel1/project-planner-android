package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// A job's "View" page, read only: which operatives the job is hidden from (RULEBOOK §17, §21; 1.33.0 the operatives'
// hide list `hiddenOperativeUserIds`). iOS: `ProjectVisibilitySettingsView` (`ProjectDetailView.swift`) through
// `GhostRulebook.listed` (`CanonicalBusinessEngine.listedRosterRowIds` → `listedRosterUsers`) and `GhostRulebook.segment`
// (`CanonicalBusinessEngine.rosterSegmentForRow` → `rosterSegment`). Kotlin only passes inputs and returns answers.

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.objects(): List<JsonObject>? = (this as? JsonArray)?.map { it as? JsonObject ?: return null }

/**
 * `listedRosterUsers(users, claimedEmails)`: the roster rows a list shows (an identifiable leftover invite is dropped).
 * [claimedEmails] null means the claimed emails are not known (iOS passes nil when its `userEmails` read failed).
 * iOS: `CanonicalBusinessEngine.listedRosterRowIds` (`GhostRulebook.listed`).
 */
suspend fun RulebookEngine.listedRosterUsers(users: List<JsonObject>, claimedEmails: List<String>?): List<JsonObject>? =
    call(
        "listedRosterUsers",
        args(JsonArray(users), claimedEmails?.let { list -> JsonArray(list.map(::JsonPrimitive)) } ?: JsonNull),
    ).valueOrNull().objects()

/**
 * `userRosterSegment(profile)` for many people, in trips of [READ_EACH_PER_TRIP]: `active`, `inactive` or `pending`. [profiles] are
 * `parseUserDocument` rows (they carry `email`, names, `passwordSet`, `isActive` and `ghost`, the fields iOS
 * `GhostRulebook.rosterProfileRow` passes). iOS: `CanonicalBusinessEngine.rosterSegmentForRow` (`GhostRulebook.segment`).
 */
suspend fun RulebookEngine.userRosterSegments(profiles: List<JsonObject>): List<String>? {
    if (profiles.isEmpty()) return emptyList()
    return batchInTrips(profiles.map { RuleCall("userRosterSegment", args(it)) })
        .map { (it.valueOrNull() as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: return null }
}

/**
 * Whether each operative account in [userIds] may see [job] when they are on it, through `visibleJobs` (the rule that
 * applies `hiddenOperativeUserIds`, ids matched as the rulebook matches them): the viewer is an operative-mode viewer
 * with that one id, and the job is theirs through `deadlineJobIds`, so only the hide list decides. iOS ticks
 * `!project.hiddenOperativeUserIds.contains(user.id)` in Swift; the rulebook exports no single "hidden from" check yet
 * (known issue #31, proposal P31), so Android asks the rule that hides the job. Only `id` and
 * `hiddenOperativeUserIds` are passed: the operative branch of `visibleJobs` reads nothing else.
 */
suspend fun RulebookEngine.jobVisibleToOperatives(job: JsonObject, userIds: List<String>): List<Boolean>? {
    if (userIds.isEmpty()) return emptyList()
    val jobId = job["id"] ?: return null
    // Only what the operative branch reads, so each of the many calls carries little.
    val slim = JsonObject(job.filterKeys { it == "id" || it == "hiddenOperativeUserIds" })
    // In trips of READ_EACH_PER_TRIP (known issue #125): one call per operative, each carrying only the slim job.
    return batchInTrips(userIds.map { id ->
        val viewer = JsonObject(mapOf(
            "role" to JsonObject(mapOf("isOperativeMode" to JsonPrimitive(true))),
            "ids" to JsonArray(listOf(JsonPrimitive(id))),
        ))
        RuleCall("visibleJobs", args(JsonArray(listOf(slim)), viewer, JsonObject(mapOf("deadlineJobIds" to JsonArray(listOf(jobId))))))
    }).map { (it.valueOrNull() as? JsonArray)?.isNotEmpty() ?: return null }
}

/**
 * [job]'s hide list (`hiddenOperativeUserIds`, as stored) without every entry that hides the job from [userId]: the
 * list a tick on the View page saves so the job shows again for that operative. Each entry is put alone to
 * `visibleJobs` (the rule that applies the list, ids matched as the rulebook matches them: case and a `user:` prefix
 * don't matter) with [userId] as an operative-mode viewer who has the job through `deadlineJobIds`; an entry that
 * leaves the job hidden is the one taken out, every other entry is kept exactly as stored. iOS removes
 * `user.id` from the set in Swift (exact id, `ProjectVisibilitySettingsView.toggleVisibility`); the rulebook has no
 * single "hidden from" check yet (known issue #31, proposal P31). Null without an answer.
 */
suspend fun RulebookEngine.hideListShowingJobTo(job: JsonObject, userId: String): List<String>? {
    val jobId = job["id"] ?: return null
    val stored = when (val list = job["hiddenOperativeUserIds"]) {
        null, JsonNull -> return emptyList()
        is JsonArray -> list.map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: return null }
        else -> return null
    }
    if (stored.isEmpty()) return emptyList()
    val viewer = JsonObject(mapOf(
        "role" to JsonObject(mapOf("isOperativeMode" to JsonPrimitive(true))),
        "ids" to JsonArray(listOf(JsonPrimitive(userId))),
    ))
    val context = JsonObject(mapOf("deadlineJobIds" to JsonArray(listOf(jobId))))
    val answers = batchInTrips(stored.map { entry ->
        val alone = JsonObject(mapOf("id" to jobId, "hiddenOperativeUserIds" to JsonArray(listOf(JsonPrimitive(entry)))))
        RuleCall("visibleJobs", args(JsonArray(listOf(alone)), viewer, context))
    })
    return stored.filterIndexed { i, _ -> (answers[i].valueOrNull() as? JsonArray)?.isNotEmpty() ?: return null }
}
