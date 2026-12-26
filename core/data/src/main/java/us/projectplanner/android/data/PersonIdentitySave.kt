package us.projectplanner.android.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.write.BatchWrite
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.rulebook.PersonIdentityPlan
import us.projectplanner.android.rulebook.PersonIdentityWrite
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.memberNameWriterManagesOperative
import us.projectplanner.android.rulebook.number
import us.projectplanner.android.rulebook.otherAccountsOnEmail
import us.projectplanner.android.rulebook.personIdentityWrites
import us.projectplanner.android.rulebook.text

/** What a changed name, email or mobile number on Edit user came to, before anything is written ([identitySave]). */
internal sealed interface IdentitySave {
    /** The rulebook's words: nothing is written. */
    data class Refused(val message: String) : IdentitySave

    /** Who else is on the address, or the company's Operatives and Managers rows, could not be read: nothing is written, never taken as there being none. */
    data object Unread : IdentitySave

    /** [account] the change of `users/{id}` (empty: left as it is), [ops] every other document, for the same batch. */
    data class Writes(val account: RulebookWrite, val ops: List<BatchWrite>) : IdentitySave
}

/**
 * The name, email and mobile number of [edit] through `personIdentityWrites` (RULEBOOK §11, 1.182.0, P776; web
 * `userStore.prepareSaveUser`): which documents take them and what refuses them. Read from the server first: who in the
 * company is on the address the person has after this save and whose its claim is ([companyAccounts]), and its Operatives and
 * Managers rows with their names and links, of which the rule takes the person's on that address (1.186.0). Never those on the
 * old one, which can be a colleague's. When who is on it could not be read the rule is told so and refuses a new address in its
 * own words. It would let a save go on that leaves the address as it was, with this person's name on the row of a colleague who
 * shares it, so that one stops here with nothing written ([IdentitySave.Unread]). Null: no rulebook answer.
 */
internal suspend fun identitySave(
    engine: RulebookEngine, writer: FirestoreWriter, reads: UserDeleteReads?, session: Session, edit: UserEdit, nowMs: Long,
): IdentitySave? {
    val server = reads ?: return IdentitySave.Unread
    val loaded = edit.loaded
    val person = loaded.person
    val id = loaded.stored.text("id").orEmpty()
    val org = session.organizationId
    val opened = IDENTITY_KEYS.associateWith { person.text(it).orEmpty() }
    val next = opened + listOfNotNull(
        edit.name?.let { "firstName" to it.firstName }, edit.name?.let { "surname" to it.surname },
        edit.email?.let { EMAIL to it }, edit.mobile?.let { "mobileNumber" to it },
    )
    val manages = engine.memberNameWriterManagesOperative(JsonObject(session.userDocument + ("id" to JsonPrimitive(session.uid))), loaded.stored) ?: return null

    val address = next.getValue(EMAIL).trim().lowercase()
    val onAddress = whoIsOn(engine, writer, server, org, address, id) ?: return null
    val rows = listOf("operatives", "managers").flatMap { collection ->
        when (val read = server.query("organizations/$org/$collection")) {
            is ServerRead.Failed -> return IdentitySave.Unread
            is ServerRead.Found -> read.value.map { row ->
                JsonObject(storedTexts(row.data, ROW_FIELDS) + mapOf("collection" to JsonPrimitive(collection), "id" to JsonPrimitive(row.id)))
            }
        }
    }

    val input = JsonObject(mapOf(
        "organizationId" to JsonPrimitive(org),
        "person" to JsonObject(mapOf(
            "id" to JsonPrimitive(id), "formerUserIds" to (person["formerUserIds"] ?: JsonNull), "ghost" to (person["ghost"] ?: JsonNull),
            // Their own name, where this company has one of its own for them.
            "accountName" to JsonObject(storedTexts(loaded.stored, NAME_FIELDS)),
        )),
        "homeOrganizationId" to (homeOrganizationOf(loaded.stored) ?: JsonNull),
        "opened" to JsonObject(opened.mapValues { JsonPrimitive(it.value) }),
        "next" to JsonObject(next.mapValues { JsonPrimitive(it.value) }),
        "writer" to JsonObject(mapOf(
            "userId" to JsonPrimitive(session.uid), "isAdmin" to JsonPrimitive(loaded.viewerIsAdmin),
            "managesOperative" to JsonPrimitive(manages), "platform" to JsonPrimitive("android"),
        )),
        "staffRows" to JsonArray(rows),
        "nowMs" to JsonPrimitive(nowMs),
    ) + onAddress)
    return when (val plan = engine.personIdentityWrites(input) ?: return null) {
        is PersonIdentityPlan.Refused -> IdentitySave.Refused(plan.message)
        is PersonIdentityPlan.Writes -> if (EMAIL_UNREAD in onAddress) IdentitySave.Unread else IdentitySave.Writes(
            RulebookWrite.fromAnswer(plan.account) ?: return null,
            plan.writes.map { identityOp(writer, it) ?: return null },
        )
    }
}

/**
 * What `personIdentityWrites` and `newEmailRefusal` are told of the others on [address] besides [personId]: `sameEmailAccounts`
 * and `emailClaimUserId`, or `emailUnread` when that could not be read. Null: no rulebook answer.
 */
internal suspend fun whoIsOn(
    engine: RulebookEngine, writer: FirestoreWriter, reads: UserDeleteReads, organizationId: String, address: String, personId: String,
): Map<String, JsonElement>? {
    if (address.isEmpty()) return mapOf("sameEmailAccounts" to JsonArray(emptyList()), "emailClaimUserId" to JsonNull)
    return when (val read = companyAccounts(engine, writer, reads, organizationId, address, personId) ?: return null) {
        CompanyAccounts.Unread -> mapOf("sameEmailAccounts" to JsonArray(emptyList()), EMAIL_UNREAD to JsonPrimitive(true))
        is CompanyAccounts.Read -> mapOf(
            "sameEmailAccounts" to JsonArray(engine.otherAccountsOnEmail(personId, address, read.onEmail.accounts) ?: return null),
            "emailClaimUserId" to (read.onEmail.emailClaimUserId?.let(::JsonPrimitive) ?: JsonNull),
        )
    }
}

/** One of the plan's other documents, with no write metadata but what the rule wrote itself. Null: a time that is none. */
private fun identityOp(writer: FirestoreWriter, write: PersonIdentityWrite): BatchWrite? = when (write) {
    is PersonIdentityWrite.Delete -> BatchWrite.DeleteDocument(write.path)
    is PersonIdentityWrite.Fields -> {
        val tokens = LinkedHashMap<String, Any?>()
        val times = write.timestampFields.associateWith { field ->
            val token = "$INSTANT_TOKEN$field"
            tokens[token] = writer.timestamp(write.fields.number(field)?.toLong() ?: return null)
            JsonPrimitive(token)
        }
        val fields = JsonObject(write.fields + times)
        if (write.whole) BatchWrite.SetDocument(write.path, fields, withMetadata = false, serverTimeFields = write.serverTimestampFields, tokens = tokens)
        else BatchWrite.UpdateDocument(write.path, RulebookWrite(fields), withMetadata = false, serverTimeFields = write.serverTimestampFields, tokens = tokens)
    }
}

private const val EMAIL = "email"
private const val EMAIL_UNREAD = "emailUnread"
/** What tells whose a row is: its email, its links and its name. */
private val ROW_FIELDS = listOf(EMAIL, "linkedUserId", "userId", "uid") + NAME_FIELDS
private val IDENTITY_KEYS = listOf("firstName", "surname", EMAIL, "mobileNumber")
private const val INSTANT_TOKEN = "\u0000pp-identity-instant:"
