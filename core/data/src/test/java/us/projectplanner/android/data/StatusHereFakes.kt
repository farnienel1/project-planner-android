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
private fun company(value: JsonElement?) = (value as? JsonPrimitive)?.takeIf { it.isString }?.content?.ifBlank { null }
private fun same(a: String?, b: String?) = a != null && a.equals(b, ignoreCase = true)

/** Whether the account of this person names another company than the open one [open]. */
private fun JsonObject.away(open: JsonElement?): Boolean {
    val home = company(this["homeOrganizationId"]) ?: company(this["organizationId"])
    return home != null && company(open) != null && home != company(open)
}

/**
 * `ownStaffRows`: an entry is a person's by its link or the claim on its email, whichever company they are given with (1.192.0);
 * else by its id, or an email nobody else here has. The ones that are on first, then the most cards, the newest and the lowest id.
 */
private fun ownRows(ask: JsonObject): List<JsonObject> {
    val user = ask.getValue("user").jsonObject
    val id = user.text("id")
    val account = user.getValue("data").jsonObject
    val email = account.text("email")
    val shared = (ask["users"] as? JsonArray).orEmpty().map { it.jsonObject }.any { other ->
        val data = other.getValue("data").jsonObject
        !same(other.text("id"), id) && same(data.text("email"), email) && company(data["organizationId"]) == company(ask["organizationId"]) && !data.isOff("isActive")
    }
    fun mine(row: JsonObject): Boolean {
        val data = row.getValue("data").jsonObject
        val rowEmail = data.text("email")
        val link = data.text("linkedUserId") ?: data.text("userId") ?: data.text("uid")
        val claim = rowEmail?.let { (ask["emailClaims"] as? JsonObject)?.text(it) }?.ifBlank { null }
        return when {
            listOfNotNull(link, claim).any { !same(it, id) } -> false
            link != null || claim != null -> true
            same(row.text("id"), id) -> rowEmail == null || same(rowEmail, email)
            else -> same(rowEmail, email) && !shared
        }
    }
    fun data(row: JsonObject) = row.getValue("data").jsonObject
    return ask.getValue("rows").jsonArray.map { it.jsonObject }.filter(::mine).sortedWith(
        compareBy<JsonObject> { data(it).isOff("isActive") }.thenByDescending { (data(it)["qualifications"] as? JsonArray)?.size ?: 0 }
            .thenByDescending { data(it).text("updatedAt").orEmpty() }.thenBy { it.text("id").orEmpty().lowercase() },
    )
}

/** `staffRowsActiveWrites`: off, every entry of theirs that is on, noted; on, those noted, or without a note one of each list. */
private fun turned(ask: JsonObject): JsonObject {
    fun key(row: JsonObject) = "${row.text("collection")}/${row.text("id")}"
    fun plan(rows: List<JsonObject>, on: Boolean, note: List<JsonObject> = emptyList(), remove: Boolean = false) = JsonObject(mapOf(
        "entries" to JsonArray(rows.map { JsonObject(mapOf("collection" to it.getValue("collection"), "id" to it.getValue("id"), "isActive" to JsonPrimitive(on))) }),
        "membership" to JsonObject(mapOf(
            "set" to JsonObject(if (note.isEmpty()) emptyMap() else mapOf("entriesTurnedOff" to JsonArray(note.map { JsonPrimitive(key(it)) }))),
            "remove" to JsonArray(if (remove) listOf(JsonPrimitive("entriesTurnedOff")) else emptyList()),
        )),
    ))
    val turnOn = ask["isActive"] == JsonPrimitive(true)
    if (!JsonObject(mapOf("organizationId" to (ask["homeOrganizationId"] ?: JsonNull))).away(ask["organizationId"])) return plan(emptyList(), turnOn)
    val own = ownRows(ask)
    val (off, on) = own.partition { it["data"].isOff("isActive") }
    val note = ((ask["membership"] as? JsonObject)?.get("entriesTurnedOff") as? JsonArray)?.map { (it as JsonPrimitive).content }
    val noted = own.filter { note != null && key(it) in note }
    if (!turnOn) return plan(on, on = false, note = if (ask["membership"] is JsonObject && on.isNotEmpty()) own.filter { it in on || it in noted } else emptyList())
    if (noted.isNotEmpty()) return plan(noted.filter { it in off }, on = true, remove = true)
    val lists = if (on.isEmpty()) listOf("managers", "operatives") else if (ask.text("level") == "operative") listOf("operatives") else emptyList()
    return plan(lists.mapNotNull { list -> own.firstOrNull { it.text("collection") == list } }.filter { it in off }, on = true, remove = note != null)
}

/** `documentOrganizationId` of what the tests store: an id, or a path to the company; null for nothing readable. */
internal val cannedDocumentOrganizationId: Pair<String, (JsonArray) -> JsonElement> = "documentOrganizationId" to { a ->
    company(a[0])?.trim()?.substringAfterLast('/')?.let(::JsonPrimitive) ?: JsonNull
}

/**
 * What the rules on the level and the status in a second company answer (RULEBOOK §11, 1.191.0), for what the tests have.
 * [StatusHereFakesTest] holds them against every sample of the contract; the real ones answer on the emulator
 * (`OrganizationRosterRulesTest`, `LinkedRosterRowRulesTest`). With them this company's own details of a person ([cannedMemberDetails]).
 */
internal val cannedStatusHere: Map<String, (JsonArray) -> JsonElement> = mapOf<String, (JsonArray) -> JsonElement>(
    "isActiveHere" to { a ->
        val ask = a[0].jsonObject
        val person = ask.getValue("person").jsonObject
        val rows = (ask["staffRows"] as? JsonArray).orEmpty()
        JsonPrimitive(when {
            !person.away(ask["organizationId"]) -> !person.isOff("isActive")
            ask["membership"] is JsonObject -> !ask["membership"].isOff("accountActive")
            else -> rows.isEmpty() || rows.any { !it.isOff("isActive") }
        })
    },
    "isSuperAdminHere" to { a ->
        val ask = a[0].jsonObject
        val person = ask.getValue("person").jsonObject
        val creator = ask.text("creatorUserId")
        JsonPrimitive(if (creator != null && creator == person.text("id")) true else (creator == null || !person.away(ask["organizationId"])) && person["isSuperAdmin"] == JsonPrimitive(true))
    },
    "parseUserEmailClaim" to { a -> (a.single() as? JsonObject)?.get("userId") ?: JsonNull },
    "ownStaffRows" to { a -> JsonArray(ownRows(a[0].jsonObject)) },
    "staffRowsActiveWrites" to { a -> turned(a[0].jsonObject) },
    cannedDocumentOrganizationId,
) + cannedMemberDetails
