package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

/*
 * A job's page (RULEBOOK §21, §2, §22). iOS: `ProjectDetailView` through `CanonicalBusinessEngine.jobTileBadges`,
 * `canScheduleOperatives`, `canCreateJob` (`canManageWorkCatalogue`), `canSeeVariations` and `jobTypeDisplayName`.
 */

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.asBool(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

/** `jobTileBadges(input)`: `{ tentativeBookings, openTasks, activeUsers }`. iOS: `CanonicalBusinessEngine.jobTileBadges`. */
suspend fun RulebookEngine.jobTileBadges(input: JsonObject): Map<String, Int>? {
    val row = call("jobTileBadges", args(input)).valueOrNull() as? JsonObject ?: return null
    return listOf("tentativeBookings", "openTasks", "activeUsers").associateWith { key ->
        (row[key] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull?.toInt() ?: return null
    }
}

/** `canScheduleOperatives(user)`: the Scheduling tile. [user] is the raw users document. iOS: `UserStore.canOpenJobScheduling`. */
suspend fun RulebookEngine.canScheduleOperatives(user: JsonObject): Boolean? =
    call("canScheduleOperatives", args(user)).valueOrNull().asBool()

/** `canCreateJob(viewer, kind)`: the View tile. iOS: `UserStore.canManageWorkCatalogue` → `canCreateJob`. */
suspend fun RulebookEngine.canCreateJob(viewer: JsonObject, kind: String): Boolean? =
    call("canCreateJob", args(viewer, JsonPrimitive(kind))).valueOrNull().asBool()

/** `canSeeVariations(role)`: the Variations tile. iOS: `WorkAccess.canAccessVariations`. */
suspend fun RulebookEngine.canSeeVariations(role: JsonObject): Boolean? =
    call("canSeeVariations", args(role)).valueOrNull().asBool()

/** `jobTypeDisplayName(job, collection)`: the job-type pill. */
suspend fun RulebookEngine.jobTypeDisplayName(job: JsonObject, collection: String): String? =
    (call("jobTypeDisplayName", args(job, JsonPrimitive(collection))).valueOrNull() as? JsonPrimitive)?.takeIf { it.isString }?.content
