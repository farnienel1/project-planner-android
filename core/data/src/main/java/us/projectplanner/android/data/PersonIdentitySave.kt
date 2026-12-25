package us.projectplanner.android.data

import kotlinx.serialization.json.JsonArray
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
import us.projectplanner.android.rulebook.personIdentityWrites
import us.projectplanner.android.rulebook.text

/** What a changed name, email or mobile number on Edit user came to, before anything is written ([identitySave]). */
internal sealed interface IdentitySave {
    /** The rulebook's words: nothing is written. */
    data class Refused(val message: String) : IdentitySave

    /** The accounts or rows on the address could not be read: nothing is written, never taken as there being none. */
    data object Unread : IdentitySave

    /** [account] the change of `users/{id}` (empty: left as it is), [ops] every other document, for the same batch. */
    data class Writes(val account: RulebookWrite, val ops: List<BatchWrite>) : IdentitySave
}

/**
 * The name, email and mobile number of [edit] through `personIdentityWrites` (RULEBOOK §11, 1.182.0, P776; web
 * `userStore.prepareSaveUser`): which documents take them and what refuses them. Read from the server first: the company's
 * accounts on the address the person has after this save, and its Operatives and Managers rows, of which the rule takes
 * those on that address. Never those on the old one, which can be a colleague's. Null: no rulebook answer.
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
    val accounts = if (address.isEmpty()) emptyList() else when (val read = server.query("users", listOf("organizationId" to org, EMAIL to address))) {
        is ServerRead.Failed -> return IdentitySave.Unread
        is ServerRead.Found -> read.value.filter { it.id != id }.map { account ->
            JsonObject(mapOf("id" to JsonPrimitive(account.id), EMAIL to (account.data[EMAIL] ?: JsonNull), "passwordSet" to (account.data["passwordSet"] ?: JsonNull)))
        }
    }
    val rows = listOf("operatives", "managers").flatMap { collection ->
        when (val read = server.query("organizations/$org/$collection")) {
            is ServerRead.Failed -> return IdentitySave.Unread
            is ServerRead.Found -> read.value.map { row ->
                JsonObject(mapOf("collection" to JsonPrimitive(collection), "id" to JsonPrimitive(row.id), EMAIL to (row.data[EMAIL] ?: JsonNull)))
            }
        }
    }

    val input = JsonObject(mapOf(
        "organizationId" to JsonPrimitive(org),
        "person" to JsonObject(mapOf(
            "id" to JsonPrimitive(id), "formerUserIds" to (person["formerUserIds"] ?: JsonNull), "ghost" to (person["ghost"] ?: JsonNull),
        )),
        "homeOrganizationId" to (homeOrganizationOf(loaded.stored) ?: JsonNull),
        "opened" to JsonObject(opened.mapValues { JsonPrimitive(it.value) }),
        "next" to JsonObject(next.mapValues { JsonPrimitive(it.value) }),
        "writer" to JsonObject(mapOf(
            "userId" to JsonPrimitive(session.uid), "isAdmin" to JsonPrimitive(loaded.viewerIsAdmin),
            "managesOperative" to JsonPrimitive(manages), "platform" to JsonPrimitive("android"),
        )),
        "sameEmailAccounts" to JsonArray(accounts),
        "staffRows" to JsonArray(rows),
        "nowMs" to JsonPrimitive(nowMs),
    ))
    return when (val plan = engine.personIdentityWrites(input) ?: return null) {
        is PersonIdentityPlan.Refused -> IdentitySave.Refused(plan.message)
        is PersonIdentityPlan.Writes -> IdentitySave.Writes(
            RulebookWrite.fromAnswer(plan.account) ?: return null,
            plan.writes.map { identityOp(writer, it) ?: return null },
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
private val IDENTITY_KEYS = listOf("firstName", "surname", EMAIL, "mobileNumber")
private const val INSTANT_TOKEN = "\u0000pp-identity-instant:"
