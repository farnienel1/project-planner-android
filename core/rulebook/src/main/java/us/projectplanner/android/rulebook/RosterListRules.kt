package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * `rosterListKind(row)` (RULEBOOK §11): the one people list an account is on: `admins`, `managers` or `operatives`. iOS:
 * `CanonicalBusinessEngine.rosterListKind` (`AppUser.rosterListKind`), which the job's scheduling grid reads for a
 * person's role pill (`ScheduleWeekAccountRole.from(account:)`).
 */
suspend fun RulebookEngine.rosterListKind(user: JsonObject): String? =
    (call("rosterListKind", JsonArray(listOf(user))).valueOrNull() as? JsonPrimitive)?.takeIf { it.isString }?.content
