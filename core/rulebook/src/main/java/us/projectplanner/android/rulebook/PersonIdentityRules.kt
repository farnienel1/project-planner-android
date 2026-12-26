package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// A changed name, email or mobile number on Edit user (parity A56; RULEBOOK §11, 1.182.0, P776). Web
// lib/canonical/personIdentity.ts. The iPhone's twin is still its own code (`UserStore.updateUserIdentityProfile`).

private fun JsonElement?.piText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.piTexts(): List<String>? = (this as? JsonArray)?.map { it.piText() ?: return null }

/** One more document of a [PersonIdentityPlan]. */
sealed interface PersonIdentityWrite {
    val path: String

    /**
     * [fields] on the document at [path]: only those of a document that is there ([whole] false), or the whole document.
     * [timestampFields] hold the `nowMs` the rule was given, for the app to write as a Timestamp; [serverTimestampFields]
     * are not in [fields] and take the server's time.
     */
    data class Fields(
        override val path: String,
        val whole: Boolean,
        val fields: JsonObject,
        val timestampFields: List<String>,
        val serverTimestampFields: List<String>,
    ) : PersonIdentityWrite

    data class Delete(override val path: String) : PersonIdentityWrite
}

/** What `personIdentityWrites` answered. */
sealed interface PersonIdentityPlan {
    /** The words to show; nothing is written. */
    data class Refused(val message: String) : PersonIdentityPlan

    /** [account]: the `{ set, remove }` of `users/{id}`, both empty when it is left as it is; [writes]: every other document, in the same batch. */
    data class Writes(val account: JsonObject, val writes: List<PersonIdentityWrite>) : PersonIdentityPlan
}

/**
 * `newEmailRefusal(input)` (1.186.0, P776): why the address in `next` may not become the person's: empty, not an address,
 * somebody else's in this company, or who has it could not be read. `Answered(null)`: it may, or it is the one they have.
 * [input] is `{ person, before, next, sameEmailAccounts, emailClaimUserId, emailUnread }`, as for [personIdentityWrites], which
 * asks it itself. Null without an answer.
 */
suspend fun RulebookEngine.newEmailRefusal(input: JsonObject): Answered<String>? =
    when (val refusal = call("newEmailRefusal", JsonArray(listOf(input))).valueOrNull()) {
        JsonNull -> Answered(null)
        else -> refusal.piText()?.let { Answered(it) }
    }

/**
 * `personIdentityWrites(input)`, without its second argument, so with the answers in force (`PERSON_IDENTITY_RULE`). [input]
 * is `{ organizationId, person: { id, formerUserIds, ghost, accountName }, homeOrganizationId, openedHomeOrganizationId, opened,
 * next, writer: { userId, isAdmin, managesOperative, platform }, sameEmailAccounts, emailClaimUserId, emailUnread, staffRows,
 * nowMs }`: the accounts and rows are those on the address the person has after the save, never those on the old one, with
 * their names and links, so that somebody else on it keeps their own (1.186.0). Null without an answer, or when a write has a
 * shape this app does not know.
 */
suspend fun RulebookEngine.personIdentityWrites(input: JsonObject): PersonIdentityPlan? {
    val plan = call("personIdentityWrites", JsonArray(listOf(input))).valueOrNull() as? JsonObject ?: return null
    when (val refusal = plan["refusal"]) {
        JsonNull -> Unit
        else -> return PersonIdentityPlan.Refused(refusal.piText() ?: return null)
    }
    val account = plan["account"] as? JsonObject ?: return null
    if (account["set"] !is JsonObject || account["remove"].piTexts() == null) return null
    val writes = plan["writes"] as? JsonArray ?: return null
    return PersonIdentityPlan.Writes(
        account,
        writes.map { raw ->
            val write = raw as? JsonObject ?: return null
            val path = write["path"].piText()?.takeIf { it.isNotBlank() } ?: return null
            when (val op = write["op"].piText()) {
                "delete" -> PersonIdentityWrite.Delete(path)
                "update", "set" -> PersonIdentityWrite.Fields(
                    path, whole = op == "set",
                    fields = write["fields"] as? JsonObject ?: return null,
                    timestampFields = write["timestampFields"].piTexts() ?: return null,
                    serverTimestampFields = write["serverTimestampFields"].piTexts() ?: return null,
                )
                else -> return null
            }
        },
    )
}
