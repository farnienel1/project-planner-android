package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * `orgMembershipWriteFields`' answer: a change of `users/{uid}/orgMemberships/{orgId}`. [create]: there is none yet, and
 * [fields] is the whole document but its `organizationId`; else a partial update with dotted keys. [remove]: the keys the
 * same update deletes. [serverTimeFields]: the fields that take the server's time.
 */
data class OrgMembershipWrite(val create: Boolean, val fields: JsonObject, val remove: List<String>, val serverTimeFields: List<String>)

/**
 * `orgMembershipWriteFields({ organizationId, stored, next, writer: 'admin', now })` (RULEBOOK §14): what an admin of
 * [organizationId] writes on somebody's membership of it. [stored] is the membership as it is stored, null when there is
 * none; [next] any of `role`, `permissions` and `accountActive`. `Answered(null)`: nothing to write. Null: no answer. Web:
 * `membershipToggles` (`userStore.ts`).
 */
suspend fun RulebookEngine.adminMembershipWrite(organizationId: String, stored: JsonObject?, next: JsonObject): Answered<OrgMembershipWrite>? {
    val answer = call("orgMembershipWriteFields", JsonArray(listOf(JsonObject(mapOf(
        "organizationId" to JsonPrimitive(organizationId),
        "stored" to (stored ?: JsonNull),
        "next" to next,
        "writer" to JsonPrimitive("admin"),
        "now" to JsonPrimitive(NOW),
    ))))).valueOrNull() ?: return null
    if (answer is JsonNull) return Answered(null)
    val write = answer as? JsonObject ?: return null
    val create = when (write["mode"].asText()) { "create" -> true; "update" -> false; else -> return null }
    val fields = write["fields"] as? JsonObject ?: return null
    val times = fields.filterValues { (it as? JsonPrimitive)?.content == NOW }.keys
    return Answered(OrgMembershipWrite(create, JsonObject(fields - times), write["remove"].asTexts() ?: return null, times.toList()))
}

/**
 * What a change of [changed] (toggle → on) writes on the membership [stored] of somebody whose own company is another one, with
 * [shown] every toggle as the page shows them after it (RULEBOOK §14, web `membershipToggles`). One that is not there is made
 * whole, at [level] and [active]. One with a role that names a level and no toggle of its own has those of its level only while
 * it has none, so it gets every one. `Answered(null)`: nothing to write. Null: no answer.
 */
suspend fun RulebookEngine.membershipTogglesWrite(
    organizationId: String, stored: JsonObject?, changed: Map<String, JsonElement>, shown: Map<String, JsonElement>, level: String, active: Boolean,
): Answered<OrgMembershipWrite>? {
    if (stored == null) {
        return adminMembershipWrite(organizationId, null, JsonObject(mapOf(
            "role" to JsonPrimitive(level), "permissions" to JsonObject(shown), "accountActive" to JsonPrimitive(active),
        )))
    }
    val whole = holdsNoToggle(organizationId, stored) ?: return null
    val every = whole && (roleNamesALevel(organizationId, stored) ?: return null)
    return adminMembershipWrite(organizationId, stored, JsonObject(mapOf("permissions" to JsonObject(if (every) shown else changed))))
}

/**
 * Whether [membership] holds no toggle at all, by the rulebook's own reader: told every toggle is on, and then that every one
 * is off, `orgMembershipWriteFields` writes all of them both times, and has none beside the map to delete.
 */
private suspend fun RulebookEngine.holdsNoToggle(organizationId: String, membership: JsonObject): Boolean? {
    val keys = constant("ORG_MEMBERSHIP_PERMISSION_KEYS").valueOrNull().asTexts()?.ifEmpty { null } ?: return null
    for (on in listOf(true, false)) {
        val write = (adminMembershipWrite(organizationId, membership, JsonObject(mapOf("permissions" to JsonObject(keys.associateWith { JsonPrimitive(on) })))) ?: return null).value
        if (write == null || write.remove.any(keys::contains) || keys.any { "permissions.$it" !in write.fields }) return false
    }
    return true
}

/** Whether the role of [membership] names a level: then `organizationLevelFor` gives the same one whatever its toggles say. */
private suspend fun RulebookEngine.roleNamesALevel(organizationId: String, membership: JsonObject): Boolean? {
    val levels = listOf("adminAccess", "operativeMode").map { toggle ->
        val asked = JsonObject(mapOf("role" to (membership["role"] ?: JsonNull), "permissions" to JsonObject(mapOf(toggle to JsonPrimitive(true)))))
        val answer = call("organizationLevelFor", JsonArray(listOf(JsonObject(mapOf(
            "organizationId" to JsonPrimitive(organizationId), "userId" to JsonPrimitive(""), "membership" to asked,
        ))))).valueOrNull() as? JsonObject
        answer?.get("level").asText() ?: return null
    }
    return levels.distinct().size == 1
}

private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.asTexts(): List<String>? = (this as? JsonArray)?.map { it.asText() ?: return null }

/** Stands for the server's time in what the rulebook is given; the fields that come back with it are left to the server. */
private const val NOW = "\u0000pp-now"
