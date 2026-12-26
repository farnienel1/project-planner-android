package us.projectplanner.android.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import us.projectplanner.android.rulebook.text

private fun JsonElement?.isOff(key: String) = (this as? JsonObject)?.get(key) == JsonPrimitive(false)
private fun JsonObject.away(company: JsonElement?) = text("organizationId").let { it != null && it != (company as? JsonPrimitive)?.content }

/** An entry is a person's when its `userId` says so, or, with none on it, by its email. */
private fun ownRows(ask: JsonObject): List<JsonObject> {
    val user = ask.getValue("user").jsonObject
    return ask.getValue("rows").jsonArray.map { it.jsonObject }.filter { row ->
        val data = row.getValue("data").jsonObject
        val owner = data.text("userId") ?: (ask["emailClaims"] as? JsonObject)?.text(data.text("email").orEmpty())
        if (owner != null) owner == user.text("id") else data.text("email") != null && data.text("email") == user.getValue("data").jsonObject.text("email")
    }
}

/**
 * What the rules on the level and the status in a second company answer (RULEBOOK §11, 1.191.0), for what the tests have. The real
 * ones answer on the emulator (`OrganizationRosterRulesTest`, `LinkedRosterRowRulesTest`).
 */
internal val cannedStatusHere: Map<String, (JsonArray) -> JsonElement> = mapOf(
    "isActiveHere" to { a ->
        val ask = a[0].jsonObject
        val person = ask.getValue("person").jsonObject
        val rows = ask.getValue("staffRows").jsonArray
        JsonPrimitive(when {
            !person.away(ask["organizationId"]) -> !person.isOff("isActive")
            ask["membership"] is JsonObject -> !ask["membership"].isOff("accountActive")
            else -> rows.isEmpty() || rows.any { !it.isOff("isActive") }
        })
    },
    "isSuperAdminHere" to { a ->
        val ask = a[0].jsonObject
        val person = ask.getValue("person").jsonObject
        val creator = ask["creatorUserId"].takeIf { it != JsonNull }
        JsonPrimitive(if (creator != null && creator == person["id"]) true else (creator == null || !person.away(ask["organizationId"])) && person["isSuperAdmin"] == JsonPrimitive(true))
    },
    "parseUserEmailClaim" to { a -> (a.single() as? JsonObject)?.get("userId") ?: JsonNull },
    "ownStaffRows" to { a -> JsonArray(ownRows(a[0].jsonObject)) },
    "staffRowsActiveWrites" to { a ->
        val ask = a[0].jsonObject
        fun key(row: JsonObject) = "${row.text("collection")}/${row.text("id")}"
        val own = ownRows(ask)
        val noted = ((ask["membership"] as? JsonObject)?.get("entriesTurnedOff") as? JsonArray).orEmpty().map { (it as JsonPrimitive).content }
        val turnOn = ask["isActive"] == JsonPrimitive(true)
        val turned = own.filter { row -> row["data"].isOff("isActive") == turnOn && (!turnOn || noted.isEmpty() || key(row) in noted) }
        JsonObject(mapOf(
            "entries" to JsonArray(turned.map { JsonObject(mapOf("collection" to it.getValue("collection"), "id" to it.getValue("id"), "isActive" to JsonPrimitive(turnOn))) }),
            "membership" to JsonObject(mapOf(
                "set" to JsonObject(if (turnOn || turned.isEmpty() || ask["membership"] !is JsonObject) emptyMap() else mapOf("entriesTurnedOff" to JsonArray(turned.map { JsonPrimitive(key(it)) }))),
                "remove" to JsonArray(if (turnOn && noted.isNotEmpty()) listOf(JsonPrimitive("entriesTurnedOff")) else emptyList()),
            )),
        ))
    },
)
