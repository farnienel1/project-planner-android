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
    /** The collections, and the paths of documents, that cannot be read. */
    private val failing: Set<String> = emptySet(),
    /** The documents there are, by path: the company, a claim, a person of another company, a name of the company's own. */
    private val documents: Map<String, JsonObject> = emptyMap(),
    /** The documents the security rules will not show. */
    private val refused: Set<String> = emptySet(),
    /** The company's email claims (`userEmails`), as stored. */
    private val claims: List<StoredDocument> = emptyList(),
) : UserDeleteReads {
    /** Each read: the collection and what its documents must equal. */
    val asked = mutableListOf<Pair<String, List<Pair<String, String>>>>()
    val opened = mutableListOf<String>()

    override suspend fun document(path: String): ServerRead<JsonObject?> {
        opened += path
        if (path in failing) return ServerRead.Failed("unavailable", "offline")
        if (path in refused) return ServerRead.Failed("permission-denied", "not allowed")
        return ServerRead.Found(documents[path])
    }

    override suspend fun query(collectionPath: String, equals: List<Pair<String, String>>, inField: String?, inValues: List<String>, limit: Long?): ServerRead<List<StoredDocument>> {
        asked += collectionPath to equals
        val name = collectionPath.substringAfterLast('/')
        if (name in failing) return ServerRead.Failed("unavailable", "offline")
        val rows = when (name) {
            "users" -> users
            "operatives" -> operatives
            "managers" -> managers
            "userEmails" -> claims
            else -> error("not read: $collectionPath")
        }
        return ServerRead.Found(rows.filter { row -> equals.all { (key, value) -> row.data.text(key) == value } })
    }
}

private fun texts(value: JsonElement?): List<String> = (value as? JsonArray).orEmpty().map { (it as JsonPrimitive).content }
private fun JsonObject.address() = text("email").orEmpty().trim().lowercase()

/**
 * Who has an email in the company (1.186.0): web `sameEmailAccounts.ts`, `memberNames.ts`, `userProfile.ts` and
 * `inviteEmailClaim.ts` for what the tests have. The real rules answer on the emulator (`SameEmailRulesTest`).
 */
internal val cannedAccountRules: Map<String, (JsonArray) -> JsonElement> = mapOf(
    "userEmailClaimPath" to { a -> texts(a).let { (org, email) -> if (email.isEmpty()) JsonNull else JsonPrimitive("organizations/$org/userEmails/$email") } },
    "parseUserEmailClaim" to { a -> (a.single() as? JsonObject)?.get("userId") ?: JsonNull },
    "parseFormerUserIds" to { a -> a.single().jsonObject["formerUserIds"] ?: JsonArray(emptyList()) },
    "otherAccountsOnEmail" to { a ->
        val input = a.single().jsonObject
        val person = input.getValue("person").jsonObject.text("id")
        JsonArray(input.getValue("accounts").jsonArray.filter { it.jsonObject.address() == input.address() && it.jsonObject.text("id") != person })
    },
    "memberNamePath" to { a -> texts(a).let { (org, id) -> JsonPrimitive("organizations/$org/memberNames/$id") } },
    "parseMemberNameDocuments" to { a -> JsonObject(a.single().jsonArray.associate { it.jsonObject.text("id")!!.lowercase() to it.jsonObject.getValue("data") }) },
    "memberNameFor" to { a ->
        val person = a[0].jsonObject
        (listOf(person.text("id")!!) + texts(person["formerUserIds"])).firstNotNullOfOrNull { a[1].jsonObject[it.lowercase()] } ?: JsonNull
    },
)

/** `newEmailRefusal` as the contract's samples have it: a new address that is none, somebody's who has signed in, or not checked. */
internal val cannedNewEmailRefusal: (JsonArray) -> JsonElement = { args ->
    val input = args.single().jsonObject
    val person = input.getValue("person").jsonObject
    val email = input.getValue("next").jsonObject.address()
    val taken = input.getValue("sameEmailAccounts").jsonArray.map { it.jsonObject }.any {
        val theirs = it.text("id") in texts(person["formerUserIds"]) || person.text("id") in texts(it["formerUserIds"])
        val waiting = it["passwordSet"] == JsonPrimitive(false) && input["emailClaimUserId"] == JsonNull
        !theirs && !waiting
    }
    when {
        email == input.getValue("before").jsonObject.address() -> JsonNull
        email.isEmpty() -> JsonPrimitive("Email cannot be empty.")
        taken -> JsonPrimitive("A user with email $email already exists in this organisation.")
        input["emailUnread"] == JsonPrimitive(true) -> JsonPrimitive(EMAIL_UNREAD)
        else -> JsonNull
    }
}
internal const val EMAIL_UNREAD = "Nothing was saved: the new email could not be checked. Check your connection and try again."

/**
 * `personIdentityWrites` as the contract's samples have it (rulebook 1.188.0, `PERSON_IDENTITY_RULE`): what refuses the
 * address, its claim, the names on the other accounts and rows on it, and this company's own name. [homeCompany] is asked as
 * the rule asks itself. The real rule answers every sample on the emulator (`PersonIdentityRulesTest`).
 */
internal fun cannedPersonIdentityWrites(
    homeCompany: (JsonArray) -> JsonElement = cannedWriteRules.getValue("homeCompanyEditRefusal"),
): (JsonArray) -> JsonElement = { args ->
    // One argument: the answers in force are never overruled here.
    val input = args.single().jsonObject
    fun JsonObject.typed(key: String) = text(key).orEmpty().trim()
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
    val email = cannedNewEmailRefusal(JsonArray(listOf(JsonObject(input + ("before" to opened)))))
    val refusal = if (email != JsonNull || changed.isEmpty()) email else homeCompany(JsonArray(listOf(JsonObject(mapOf(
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
            val claimed = input["emailClaimUserId"]
            val anothers = input.getValue("sameEmailAccounts").jsonArray.any { it.jsonObject["id"] == claimed }
            if (input["emailUnread"] != JsonPrimitive(true) && !anothers) add(JsonObject(mapOf(
                "op" to JsonPrimitive("set"), "path" to JsonPrimitive("organizations/$org/userEmails/$address"), "fields" to JsonObject(mapOf("userId" to JsonPrimitive(id))),
                "timestampFields" to none, "serverTimestampFields" to none,
            )))
            for (row in input.getValue("sameEmailAccounts").jsonArray.map { it.jsonObject }) {
                val waiting = writer["isAdmin"] != JsonPrimitive(true) && row["passwordSet"] != JsonPrimitive(true)
                if (row.text("id") != id && !waiting && row.address() == address) add(update("users/${row.text("id")}"))
            }
            for (row in input.getValue("staffRows").jsonArray.map { it.jsonObject }) {
                // 1.188.0: with who is on the address unread, only a row with an id or the full name of this person.
                val names = listOf(opened, next).map { "${it.typed("firstName")} ${it.typed("surname")}" }
                val theirs = input["emailUnread"] != JsonPrimitive(true) ||
                    listOf("id", "linkedUserId", "userId", "uid").any { row.text(it) == id } || "${row.typed("firstName")} ${row.typed("surname")}" in names
                if (theirs && row.address() == address) add(update("organizations/$org/${row.text("collection")}/${row.text("id")}"))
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
internal val cannedIdentityRules: Map<String, (JsonArray) -> JsonElement> = cannedAccountRules + mapOf(
    "memberNameWriterManagesOperative" to { _ -> JsonPrimitive(false) },
    "personIdentityWrites" to cannedPersonIdentityWrites(),
)
