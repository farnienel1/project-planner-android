package us.projectplanner.android.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import us.projectplanner.android.data.write.cannedWriteRules
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.text

/** The company's accounts and rows as the server gives them for a changed name, email or mobile ([identitySave]). */
internal class AddressReads(
    private val users: List<StoredDocument> = emptyList(),
    private val operatives: List<StoredDocument> = emptyList(),
    private val managers: List<StoredDocument> = emptyList(),
    /** The collections that cannot be read. */
    private val failing: Set<String> = emptySet(),
) : UserDeleteReads {
    /** Each read: the collection and what its documents must equal. */
    val asked = mutableListOf<Pair<String, List<Pair<String, String>>>>()

    override suspend fun document(path: String): ServerRead<JsonObject?> = error("no document is read: $path")

    override suspend fun query(collectionPath: String, equals: List<Pair<String, String>>, inField: String?, inValues: List<String>, limit: Long?): ServerRead<List<StoredDocument>> {
        asked += collectionPath to equals
        val name = collectionPath.substringAfterLast('/')
        if (name in failing) return ServerRead.Failed("unavailable", "offline")
        val rows = when (name) {
            "users" -> users
            "operatives" -> operatives
            "managers" -> managers
            else -> error("not read: $collectionPath")
        }
        return ServerRead.Found(rows.filter { row -> equals.all { (key, value) -> row.data.text(key) == value } })
    }
}

/**
 * `personIdentityWrites` as the contract's samples have it (rulebook 1.182.0, `PERSON_IDENTITY_RULE`): the address' claim,
 * the names on the other accounts and rows on it, and this company's own name. [homeCompany] is asked as the rule asks
 * itself. The real rule answers every sample on the emulator (`PersonIdentityRulesTest`).
 */
internal fun cannedPersonIdentityWrites(
    homeCompany: (JsonArray) -> JsonElement = cannedWriteRules.getValue("homeCompanyEditRefusal"),
): (JsonArray) -> JsonElement = { args ->
    // One argument: the website's answers are never overruled here.
    val input = args.single().jsonObject
    fun JsonObject.typed(key: String) = text(key).orEmpty().trim()
    fun JsonObject.address() = typed("email").lowercase()
    fun names(person: JsonObject): Map<String, JsonElement> {
        val (first, surname) = person.typed("firstName") to person.typed("surname")
        val whole = JsonPrimitive("$first $surname".trim())
        return mapOf("firstName" to JsonPrimitive(first), "surname" to JsonPrimitive(surname), "lastName" to JsonPrimitive(surname), "name" to whole, "displayName" to whole)
    }
    fun account(person: JsonObject): Map<String, JsonElement> =
        names(person) + mapOf("email" to JsonPrimitive(person.address()), "mobileNumber" to (person.typed("mobileNumber").ifEmpty { null }?.let(::JsonPrimitive) ?: JsonNull))

    val org = input.text("organizationId")!!
    val opened = input.getValue("opened").jsonObject
    val next = input.getValue("next").jsonObject
    val writer = input.getValue("writer").jsonObject
    val id = input.getValue("person").jsonObject.text("id")!!
    val atHome = input["homeOrganizationId"] == input["organizationId"]
    val changed = account(next).filter { (key, value) -> account(opened)[key] != value && (atHome || key !in names(next)) }
    val refusal = if (changed.isEmpty()) JsonNull else homeCompany(JsonArray(listOf(JsonObject(mapOf(
        "organizationId" to JsonPrimitive(org), "homeOrganizationId" to input.getValue("homeOrganizationId"), "changedFields" to JsonArray(changed.keys.map(::JsonPrimitive)),
        "firstName" to JsonPrimitive(next.typed("firstName")), "isSelf" to JsonPrimitive(writer.text("userId") == id),
    )))))

    val none = JsonArray(emptyList())
    val now = input.getValue("nowMs")
    fun update(path: String) = JsonObject(mapOf(
        "op" to JsonPrimitive("update"), "path" to JsonPrimitive(path), "fields" to JsonObject(names(next) + ("updatedAt" to now)),
        "timestampFields" to JsonArray(listOf(JsonPrimitive("updatedAt"))), "serverTimestampFields" to none,
    ))
    val writes = buildList {
        val address = next.address()
        if (address.isNotEmpty()) {
            add(JsonObject(mapOf(
                "op" to JsonPrimitive("set"), "path" to JsonPrimitive("organizations/$org/userEmails/$address"), "fields" to JsonObject(mapOf("userId" to JsonPrimitive(id))),
                "timestampFields" to none, "serverTimestampFields" to none,
            )))
            for (row in input.getValue("sameEmailAccounts").jsonArray.map { it.jsonObject }) {
                val waiting = writer["isAdmin"] != JsonPrimitive(true) && row["passwordSet"] != JsonPrimitive(true)
                if (row.text("id") != id && !waiting && row.address() == address) add(update("users/${row.text("id")}"))
            }
            for (row in input.getValue("staffRows").jsonArray.map { it.jsonObject }) {
                if (row.address() == address) add(update("organizations/$org/${row.text("collection")}/${row.text("id")}"))
            }
        }
        if (listOf("firstName", "surname").any { opened.typed(it) != next.typed(it) }) {
            add(JsonObject(mapOf(
                "op" to JsonPrimitive("set"), "path" to JsonPrimitive("organizations/$org/memberNames/$id"),
                "fields" to JsonObject(mapOf(
                    "firstName" to JsonPrimitive(next.typed("firstName")), "surname" to JsonPrimitive(next.typed("surname")),
                    "updatedBy" to writer.getValue("userId"), "updatedFrom" to writer.getValue("platform"),
                )),
                "timestampFields" to none, "serverTimestampFields" to JsonArray(listOf(JsonPrimitive("updatedAt"))),
            )))
        }
    }
    val refused = refusal != JsonNull
    JsonObject(mapOf(
        "refusal" to refusal,
        "account" to JsonObject(mapOf(
            "set" to JsonObject(if (refused) emptyMap() else changed.filterValues { it != JsonNull }),
            "remove" to JsonArray(if (refused) emptyList() else changed.filterValues { it == JsonNull }.keys.map(::JsonPrimitive)),
        )),
        "writes" to if (refused) none else JsonArray(writes),
    ))
}

/** What a changed name, email or mobile asks the rulebook, for a person who is no operative of the writer's. */
internal val cannedIdentityRules: Map<String, (JsonArray) -> JsonElement> = mapOf(
    "memberNameWriterManagesOperative" to { _ -> JsonPrimitive(false) },
    "personIdentityWrites" to cannedPersonIdentityWrites(),
)
