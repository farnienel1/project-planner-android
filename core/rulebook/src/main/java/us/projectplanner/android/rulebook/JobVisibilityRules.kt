package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

// A job's "View" page: which operatives the job is hidden from, and the list a tick saves (RULEBOOK §17, §21; 1.33.0 the
// operatives' hide list `hiddenOperativeUserIds`; 1.132.0 `jobHiddenFromPerson`, `hiddenOperativeIdsAfterToggle`).
// iOS: `ProjectVisibilitySettingsView` (`ProjectDetailView.swift`) through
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
 * `jobHiddenFromPerson(hiddenOperativeUserIds, personIds)` (1.132.0, P31) for many people, in trips of
 * [READ_EACH_PER_TRIP]: whether [hidden] (the job's `hiddenOperativeUserIds`, as stored, passed untouched even when not a
 * list) hides the job from each person,
 * given every id that person goes by ([people], own id first). Ids are matched as `visibleJobs` matches them (no case,
 * no `user:` prefix). True: hidden. iOS: `CanonicalBusinessEngine.jobHiddenFromPerson` (`ProjectDetailView.isHidden`),
 * one person at a time. Null when any had no answer.
 */
suspend fun RulebookEngine.jobHiddenFromPeople(hidden: JsonElement, people: List<List<String>>): List<Boolean>? {
    if (people.isEmpty()) return emptyList()
    return batchInTrips(people.map { ids -> RuleCall("jobHiddenFromPerson", args(hidden, JsonArray(ids.map(::JsonPrimitive)))) })
        .map { (it.valueOrNull() as? JsonPrimitive)?.takeUnless { p -> p.isString }?.booleanOrNull ?: return null }
}

/**
 * `hiddenOperativeIdsAfterToggle(hiddenOperativeUserIds, personIds, hide)` (1.132.0, P31): the hide list a tick on a
 * job's View page saves. [hide] false takes out every entry that is the person (any of [personIds], matched as
 * `visibleJobs` matches them); true adds their first id, unless they are already hidden. Every other entry is kept as
 * stored. [hidden] is passed untouched even when it is not a list: the rulebook answers, Kotlin never swaps it for an
 * empty list. iOS: `CanonicalBusinessEngine.hiddenOperativeIdsAfterToggle` (`ProjectDetailView.toggleVisibility`). Null
 * without an answer.
 */
suspend fun RulebookEngine.hiddenOperativeIdsAfterToggle(hidden: JsonElement, personIds: List<String>, hide: Boolean): List<String>? {
    val answer = call("hiddenOperativeIdsAfterToggle", args(hidden, JsonArray(personIds.map(::JsonPrimitive)), JsonPrimitive(hide))).valueOrNull()
    return (answer as? JsonArray)?.map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: return null }
}
