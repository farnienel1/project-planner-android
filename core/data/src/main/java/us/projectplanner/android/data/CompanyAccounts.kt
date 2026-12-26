package us.projectplanner.android.data

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.rulebook.AccountsOnEmail
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.memberNameFor
import us.projectplanner.android.rulebook.memberNamePath
import us.projectplanner.android.rulebook.otherAccountsOnEmail
import us.projectplanner.android.rulebook.parseFormerUserIds
import us.projectplanner.android.rulebook.parseMemberNames
import us.projectplanner.android.rulebook.parseUserEmailClaim
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.userEmailClaimPath

/** What [companyAccounts] read. */
internal sealed interface CompanyAccounts {
    data class Read(val onEmail: AccountsOnEmail) : CompanyAccounts

    /** A part of it could not be read: nobody may be taken as being on the email, or not. */
    data object Unread : CompanyAccounts
}

/**
 * Every account of the company and whose its claim on [address] is, read from the server now (RULEBOOK §11, 1.186.0; web
 * `readCompanyAccounts`): the accounts that name the company, its members and creator who name another one, and the account the
 * claim names when it has the address. One the security rules hide is kept by its id alone, and counts as on [address] when the
 * claim names it. When somebody besides [personId] is on it, everybody on it also gets the company's own name for them.
 * [address]: in small letters, not blank. Null: no rulebook answer.
 *
 * Read only once everything this phone wrote has reached the server: Firestore lays what waits in its queue over every read, so
 * somebody whose delete is not sent yet, from before a restart too, reads as gone and may not be. Not after
 * [QUEUE_WAIT_MILLIS]: [CompanyAccounts.Unread]. So no caller may have a write of its own on the way.
 */
internal suspend fun companyAccounts(
    engine: RulebookEngine, writer: FirestoreWriter, reads: UserDeleteReads, organizationId: String, address: String, personId: String,
): CompanyAccounts? = coroutineScope {
    if (!writer.awaitPendingWrites(QUEUE_WAIT_MILLIS)) return@coroutineScope CompanyAccounts.Unread
    val claimPath = engine.userEmailClaimPath(organizationId, address) ?: return@coroutineScope null
    val claimRead = async { claimPath.value?.let { reads.document(it) } ?: ServerRead.Found(null) }
    val listRead = async { reads.query(USERS, listOf("organizationId" to organizationId)) }
    val companyRead = async { reads.document("$ORGANIZATIONS/$organizationId") }
    val claimed = claimRead.await() as? ServerRead.Found ?: return@coroutineScope CompanyAccounts.Unread
    val listed = listRead.await() as? ServerRead.Found ?: return@coroutineScope CompanyAccounts.Unread
    val company = companyRead.await() as? ServerRead.Found ?: return@coroutineScope CompanyAccounts.Unread
    val claimUserId = (engine.parseUserEmailClaim(claimed.value) ?: return@coroutineScope null).value

    val accounts = listed.value.mapTo(mutableListOf()) { account(engine, it.id, it.data) ?: return@coroutineScope null }
    val known = listed.value.map { it.id }.toSet()
    val members = (company.value?.get("members") as? JsonObject)?.keys.orEmpty() + listOfNotNull(company.value?.text("creatorUserId"))
    for ((id, read) in members.filter { it !in known && isDocumentId(it) }.map { id -> async { id to reads.document("$USERS/$id") } }.awaitAll()) {
        when {
            read is ServerRead.Found -> read.value?.let { accounts += account(engine, id, it) ?: return@coroutineScope null }
            (read as ServerRead.Failed).refused -> accounts += JsonObject(mapOf("id" to JsonPrimitive(id)))
            else -> return@coroutineScope CompanyAccounts.Unread
        }
    }

    if (claimUserId != null && isDocumentId(claimUserId)) {
        val at = accounts.indexOfFirst { it.text("id").equals(claimUserId, ignoreCase = true) }
        if (at >= 0) {
            if (EMAIL !in accounts[at]) accounts[at] = JsonObject(accounts[at] + (EMAIL to JsonPrimitive(address)))
        } else when (val read = reads.document("$USERS/$claimUserId")) {
            is ServerRead.Found -> read.value?.let { data ->
                val named = account(engine, claimUserId, data) ?: return@coroutineScope null
                accounts += engine.otherAccountsOnEmail("", address, listOf(named)) ?: return@coroutineScope null
            }
            // Nobody of this company, or the list would have them.
            is ServerRead.Failed -> if (!read.refused) return@coroutineScope CompanyAccounts.Unread
        }
    }

    val others = engine.otherAccountsOnEmail(personId, address, accounts) ?: return@coroutineScope null
    if (others.isEmpty()) return@coroutineScope CompanyAccounts.Read(AccountsOnEmail(accounts, claimUserId))
    val sharing = engine.otherAccountsOnEmail("", address, accounts) ?: return@coroutineScope null
    val ids = sharing.flatMap { listOf(it["id"]) + (it[FORMER_IDS] as? List<*>).orEmpty() }.mapNotNull { (it as? JsonPrimitive)?.content }.filter(::isDocumentId).distinct()
    val entries = ids.map { id ->
        val path = engine.memberNamePath(organizationId, id) ?: return@coroutineScope null
        async { id to reads.document(path) }
    }.awaitAll().mapNotNull { (id, read) ->
        when {
            read is ServerRead.Found -> read.value?.let { StoredDocument(id, it) }
            (read as ServerRead.Failed).refused -> null
            else -> return@coroutineScope CompanyAccounts.Unread
        }
    }
    val names = engine.parseMemberNames(entries) ?: return@coroutineScope null
    val sharingIds = sharing.map { it["id"] }.toSet()
    CompanyAccounts.Read(AccountsOnEmail(
        accounts.map { one ->
            if (one["id"] !in sharingIds) one
            else JsonObject(one + ("companyName" to ((engine.memberNameFor(one, names) ?: return@coroutineScope null).value ?: JsonNull)))
        },
        claimUserId,
    ))
}

/** A `CompanyAccount` of the users document [data]. Null: no rulebook answer. */
private suspend fun account(engine: RulebookEngine, id: String, data: JsonObject): JsonObject? = JsonObject(
    mapOf(EMAIL to JsonPrimitive("")) + storedTexts(data, listOf(EMAIL) + NAME_FIELDS) + mapOf(
        "id" to JsonPrimitive(id),
        FORMER_IDS to (engine.parseFormerUserIds(data) ?: return null),
        PASSWORD_SET to passwordSetOf(data),
    ),
)

/** Whether they have signed in, as stored: null, so "they have" (`newEmailRefusal`), for anything but yes or no. */
internal fun passwordSetOf(data: JsonObject): JsonPrimitive =
    (data[PASSWORD_SET] as? JsonPrimitive)?.takeIf { !it.isString && it.booleanOrNull != null } ?: JsonNull

/** The [fields] of [data] that hold text, as stored. */
internal fun storedTexts(data: JsonObject, fields: List<String>): Map<String, JsonPrimitive> =
    fields.mapNotNull { key -> (data[key] as? JsonPrimitive)?.takeIf { it.isString }?.let { key to it } }.toMap()

/** The name fields of a users document or an Operatives or Managers row (`StoredPersonName`). */
internal val NAME_FIELDS = listOf("firstName", "surname", "lastName", "name", "displayName")

/** Names one document of a collection. */
private fun isDocumentId(id: String) = id.isNotBlank() && '/' !in id

/** How long [companyAccounts] waits for this phone's own writes. */
private const val QUEUE_WAIT_MILLIS = 5_000L

private const val USERS = "users"
private const val ORGANIZATIONS = "organizations"
private const val EMAIL = "email"
private const val FORMER_IDS = "formerUserIds"
private const val PASSWORD_SET = "passwordSet"
