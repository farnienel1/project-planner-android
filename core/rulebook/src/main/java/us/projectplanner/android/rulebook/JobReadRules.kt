package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * `jobReadIds(viewer, context)` (RULEBOOK §17, 1.190.0; web `lib/canonical/worksLists.ts`): every job whose document this
 * person loads, for [jobQueryPlan]: the jobs of their own bookings whatever their status, of their own days as a manager,
 * and of the tasks and the deadlines that name them. Each id once and in a fixed order; none for staff, who read every job.
 * [context] is [visibleJobs]'s. Null: no answer. iOS: `CanonicalBusinessEngine.jobReadIds`.
 */
suspend fun RulebookEngine.jobReadIds(viewer: JsonObject, context: JsonObject): List<String>? =
    (call("jobReadIds", JsonArray(listOf(viewer, context))).valueOrNull() as? JsonArray)
        ?.map { (it as? JsonPrimitive)?.takeIf { id -> id.isString }?.content ?: return null }
