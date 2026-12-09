package us.projectplanner.android.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import us.projectplanner.android.rulebook.AccountDeletionPath
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.accountDeleteWithCompanyMessage
import us.projectplanner.android.rulebook.accountDeletionPath
import us.projectplanner.android.rulebook.accountHandoverRequiredMessage
import us.projectplanner.android.rulebook.organizationDeleteConfirmation
import us.projectplanner.android.rulebook.organizationDeleteConfirmationError

/** An organisation deleted with the account; its name must be typed (iOS `AccountDeletionClient.CompanyToDelete`). */
data class CompanyToDelete(val orgId: String, val orgName: String)

/** What the page shows before anything is typed (iOS `DeleteMyAccountView.loadDeletionPath`). */
sealed interface DeletionStart {
    /** Only the account is deleted: DELETE and the current password. */
    data object Delete : DeletionStart

    /** `handover_required`: [message] in red and no Delete button. */
    data class Handover(val message: String) : DeletionStart

    /** `delete_with_company`: [message] and a company-name field for [company]. */
    data class WithCompany(val message: String, val company: CompanyToDelete) : DeletionStart

    /** No rulebook answer: "Couldn't load the rules — try again" and no Delete button. */
    data object RulesUnavailable : DeletionStart
}

/** What one press of "Delete my account" came to (iOS `AccountDeletionClient.Result`). */
sealed interface DeletionOutcome {
    /** The server deleted the login. The caller clears this phone's queue and signs out (iOS `finishDeletedLogin`). */
    data object Deleted : DeletionOutcome

    /** Red text under the form; the person may change what they typed and press again. */
    data class Refused(val message: String) : DeletionOutcome

    /** The server says hand over super admin first: [message] in red, the Delete button goes. */
    data class Handover(val message: String) : DeletionOutcome

    /** The server names organisations deleted with the account whose name is missing: ask for each one. */
    data class CompanyNamesNeeded(val message: String, val companies: List<CompanyToDelete>) : DeletionOutcome

    /** No rulebook answer: "Couldn't load the rules — try again"; nothing was sent. */
    data object RulesUnavailable : DeletionOutcome
}

/** Firebase's answer to the password check (iOS `AccountDeletionClient.PasswordCheckError`). */
sealed interface DeletionPasswordCheck {
    /** Firebase accepted it for the user [uid]. */
    data class Accepted(val uid: String) : DeletionPasswordCheck

    data object WrongPassword : DeletionPasswordCheck

    /** No signed-in user, or a session Firebase no longer accepts. */
    data object SignInAgain : DeletionPasswordCheck

    /** It did not finish (no connection, or anything else); the session is still there. */
    data object Unavailable : DeletionPasswordCheck
}

/** The web route's HTTP answer, or why there was none. */
sealed interface DeletionHttpAnswer {
    data class Response(val status: Int, val body: String) : DeletionHttpAnswer

    data object TimedOut : DeletionHttpAnswer

    data object Failed : DeletionHttpAnswer
}

/** Firebase Auth and the web call, so the steps can be tested without either. */
interface AccountDeletionBackend {
    /** Reauthenticates the signed-in user with their Firebase email and [password] (iOS `reauthenticate`). */
    suspend fun checkPassword(password: String): DeletionPasswordCheck

    /** A fresh ID token of the signed-in user, or null when nobody is signed in. Throws when it can't be minted. */
    suspend fun idToken(): String?

    /** POSTs [body] (JSON) with the bearer [token] to web `/api/account/delete`. */
    suspend fun post(token: String, body: String): DeletionHttpAnswer
}

/**
 * Delete my account (parity A22, iOS `DeleteMyAccountView` + `AccountDeletionClient`). The page shows what the
 * rulebook's `accountDeletionPath` says for the open organisation ([start]); a press ([delete]) checks each company name
 * with `organizationDeleteConfirmationError`, the typed word against the rulebook's `ORGANIZATION_DELETE_CONFIRMATION`,
 * the password with Firebase (reauthenticate), and then calls the same web service iOS and web call:
 * `POST https://projectplanner.us/api/account/delete` with the Firebase ID token and `{ confirmation, password,
 * companyNames? }`. The server checks the password again, decides `accountDeletionPath` for every organisation the
 * account belongs to, and does every deletion and anonymising itself; Android writes nothing to Firestore.
 *
 * The answer is read as the web route (`app/api/account/delete/route.ts`) gives it: `{ ok: true }` is deleted; a 409
 * with `code` `handover_required` or `company_delete_required` (with `orgs`) asks for a handover or for company names;
 * anything else is refused with the server's own `error` sentence. iOS rewrites some of those sentences and probes
 * Firebase after an unclear answer in Swift (`AccountDeletionClient.interpret`, `promoteIfAuthIsGone`); Android does
 * not copy that logic (AGENTS.md rule 3; proposal P77, known issue #62).
 */
class AccountDeleter(
    private val engine: RulebookEngine,
    private val backend: AccountDeletionBackend,
) {
    /**
     * iOS `loadDeletionPath` for the open organisation: [viewer] is the person (`parseUserDocument`), [roster] the
     * organisation's users (`parseUserDocument`), [organization] the stored organisation document. The server decides
     * again.
     */
    suspend fun start(
        uid: String,
        viewer: JsonObject,
        viewerDocument: JsonObject,
        roster: List<JsonObject>,
        organizationId: String,
        organizationName: String,
        organization: JsonObject?,
    ): DeletionStart {
        val person = JsonObject(viewer + mapOf(
            "id" to JsonPrimitive(uid),
            // iOS sets the users document's own organisation id on the viewer (`viewer["organizationId"]`).
            "organizationId" to (viewerDocument["organizationId"] ?: viewer["organizationId"] ?: JsonPrimitive("")),
        ))
        val org = JsonObject(buildMap {
            put("id", JsonPrimitive(organizationId))
            organization?.get("creatorUserId")?.let { put("creatorUserId", it) }
            organization?.get("deletion")?.let { put("deletion", it) }
        })
        return when (engine.accountDeletionPath(person, roster, org)) {
            null -> DeletionStart.RulesUnavailable
            AccountDeletionPath.DELETE -> DeletionStart.Delete
            AccountDeletionPath.HANDOVER_REQUIRED ->
                engine.accountHandoverRequiredMessage()?.let { DeletionStart.Handover(it) } ?: DeletionStart.RulesUnavailable
            AccountDeletionPath.DELETE_WITH_COMPANY ->
                engine.accountDeleteWithCompanyMessage()?.let { DeletionStart.WithCompany(it, CompanyToDelete(organizationId, organizationName)) }
                    ?: DeletionStart.RulesUnavailable
        }
    }

    /**
     * One press of "Delete my account" (iOS `deleteAccount` → `AccountDeletionClient.perform`), for the signed-in
     * [uid]. [companies] are the organisations deleted with the account, [typedNames] what was typed for each (by id).
     */
    suspend fun delete(
        uid: String,
        typedConfirmation: String,
        password: String,
        companies: List<CompanyToDelete>,
        typedNames: Map<String, String>,
    ): DeletionOutcome {
        val word = engine.organizationDeleteConfirmation() ?: return DeletionOutcome.RulesUnavailable
        // Each company deleted with the account: its name typed exactly (iOS checks these first).
        for (company in companies) {
            val error = engine.organizationDeleteConfirmationError(company.orgName, typedNames[company.orgId].orEmpty(), word)
                ?: return DeletionOutcome.RulesUnavailable
            error.value?.let { return DeletionOutcome.Refused(it) }
        }
        // iOS `preflight`: the word exactly, and a password that is not blank.
        if (typedConfirmation != word || password.isBlank()) return DeletionOutcome.Refused(CONFIRMATION_REJECTED)

        when (val check = backend.checkPassword(password)) {
            DeletionPasswordCheck.WrongPassword -> return DeletionOutcome.Refused(PASSWORD_NOT_ACCEPTED)
            DeletionPasswordCheck.SignInAgain -> return DeletionOutcome.Refused(SIGN_IN_AGAIN)
            DeletionPasswordCheck.Unavailable -> return DeletionOutcome.Refused(GENERIC_FAILURE)
            // iOS `userMismatch`: the person who pressed and the token's person must be the same.
            is DeletionPasswordCheck.Accepted -> if (check.uid != uid) return DeletionOutcome.Refused(GENERIC_FAILURE)
        }

        val token = try {
            backend.idToken()?.trim()?.ifEmpty { null } ?: return DeletionOutcome.Refused(SIGN_IN_AGAIN)
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            throw e
        } catch (_: Exception) {
            return DeletionOutcome.Refused(GENERIC_FAILURE)
        }

        val names = typedNames.filterKeys { id -> companies.any { it.orgId == id } }
        val body = JsonObject(buildMap {
            put("confirmation", JsonPrimitive(word))
            put("password", JsonPrimitive(password))
            if (names.isNotEmpty()) put("companyNames", JsonObject(names.mapValues { JsonPrimitive(it.value) }))
        }).toString()

        return when (val answer = backend.post(token, body)) {
            DeletionHttpAnswer.TimedOut -> DeletionOutcome.Refused(TIMED_OUT)
            DeletionHttpAnswer.Failed -> DeletionOutcome.Refused(GENERIC_FAILURE)
            is DeletionHttpAnswer.Response -> read(answer.status, answer.body)
        }
    }

    /** The web route's answer (`route.ts`); a fallback sentence only when the server sent none. */
    internal suspend fun read(status: Int, body: String): DeletionOutcome {
        val payload = runCatching { Json.parseToJsonElement(body) as? JsonObject }.getOrNull()
        val error = payload?.get("error").text()?.trim()?.ifEmpty { null }
        if (status == 200 && (payload?.get("ok") as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull == true) {
            return DeletionOutcome.Deleted
        }
        if (status == 409) {
            when (payload?.get("code").text()) {
                HANDOVER_REQUIRED_CODE -> {
                    val message = error ?: engine.accountHandoverRequiredMessage() ?: return DeletionOutcome.RulesUnavailable
                    return DeletionOutcome.Handover(message)
                }
                COMPANY_DELETE_REQUIRED_CODE -> {
                    val message = error ?: engine.accountDeleteWithCompanyMessage() ?: return DeletionOutcome.RulesUnavailable
                    val orgs = (payload?.get("orgs") as? JsonArray).orEmpty().mapNotNull { row ->
                        val o = row as? JsonObject ?: return@mapNotNull null
                        val id = o["orgId"].text()?.ifEmpty { null } ?: return@mapNotNull null
                        CompanyToDelete(id, o["orgName"].text().orEmpty())
                    }
                    return DeletionOutcome.CompanyNamesNeeded(message, orgs)
                }
            }
        }
        return DeletionOutcome.Refused(error ?: GENERIC_FAILURE)
    }

    private fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

    companion object {
        /** The offline action id. Not listed in `OFFLINE_ACTIONS`, so the rulebook answers online only (proposal P77). */
        const val ACTION = "account.delete"

        /** Web route codes (`lib/account/accountDelete.ts`; not in the rulebook yet, proposal P77). */
        const val HANDOVER_REQUIRED_CODE = "handover_required"
        const val COMPANY_DELETE_REQUIRED_CODE = "company_delete_required"

        /** iOS `AccountDeletionClient.confirmationRejectedMessage`. */
        const val CONFIRMATION_REJECTED = "Type DELETE and enter your current password."

        /** iOS `AccountDeletionClient.passwordNotAcceptedMessage`. */
        const val PASSWORD_NOT_ACCEPTED = "That password was not accepted."

        /** iOS `AccountDeletionClient.signInAgainMessage`. */
        const val SIGN_IN_AGAIN = "You need to sign in again."

        /** iOS `AccountDeletionClient.genericFailureMessage`. */
        const val GENERIC_FAILURE = "The account could not be deleted."

        /** iOS `AccountDeletionClient.timedOutMessage`. */
        const val TIMED_OUT = "The delete timed out. Try again."
    }
}
