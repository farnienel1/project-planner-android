package us.projectplanner.android.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.AccountDeletionAnswer
import us.projectplanner.android.rulebook.AccountDeletionPath
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.accountDeleteWithCompanyMessage
import us.projectplanner.android.rulebook.accountDeletionMessages
import us.projectplanner.android.rulebook.accountDeletionOutcome
import us.projectplanner.android.rulebook.accountDeletionPath
import us.projectplanner.android.rulebook.accountHandoverRequiredMessage
import us.projectplanner.android.rulebook.organizationDeleteConfirmation
import us.projectplanner.android.rulebook.organizationDeleteConfirmationError
import us.projectplanner.android.rulebook.ownCompanyIsAnother
import us.projectplanner.android.rulebook.text

/** An organisation deleted with the account; its name must be typed (iOS `AccountDeletionClient.CompanyToDelete`). */
data class CompanyToDelete(val orgId: String, val orgName: String)

/** What the page shows before anything is typed (iOS `DeleteMyAccountView.loadDeletionPath`). */
sealed interface DeletionStart {
    /** Only the account is deleted: DELETE and the current password. */
    data object Delete : DeletionStart

    /**
     * `handover_required`: [message] in red and no Delete button. [change]: who may take over, as "Change Super Admin" offers
     * it on Edit user; null where it does not (a second company: their own record is the other one's).
     */
    data class Handover(val message: String, val change: SuperAdminChange? = null) : DeletionStart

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

    /** The server says hand over super admin first, of [organizationId], called [organizationName]: [message] in red, the Delete button goes. */
    data class Handover(val message: String, val organizationId: String? = null, val organizationName: String? = null) : DeletionOutcome

    /** The server names organisations deleted with the account whose name is missing: ask for each one. */
    data class CompanyNamesNeeded(val message: String, val companies: List<CompanyToDelete>) : DeletionOutcome

    /**
     * No rulebook answer: "Couldn't load the rules — try again". Before the POST nothing was sent; after it the
     * server's answer could not be read (`accountDeletionOutcome` had no answer).
     */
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

    /**
     * After an unclear answer: whether Firebase says the signed-in login no longer exists (iOS `sessionAfterFailedDelete`:
     * reload the user, then a fresh token). False when Firebase still has it, or could not say.
     */
    suspend fun loginIsGone(): Boolean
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
 * The answer is read by the rulebook's `accountDeletionOutcome` (RULEBOOK §36, P48; iOS decides the same in Swift,
 * `AccountDeletionClient.interpret`): deleted, an error sentence, hand over super admin first, or the companies whose
 * names must be typed. The sentences Android shows itself are the rulebook's `ACCOUNT_DELETION_*_MESSAGE` constants.
 * After an answer the rule marks `ambiguous`, or none at all, the login may already be gone: the rule's own note says
 * the app then checks whether the account still exists and, if it is gone, treats it as deleted (iOS
 * `promoteIfAuthIsGone`). [AccountDeletionBackend.loginIsGone] asks Firebase; it decides nothing else.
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
            AccountDeletionPath.HANDOVER_REQUIRED -> handover(uid, viewerDocument, roster, organizationId, organization) ?: DeletionStart.RulesUnavailable
            AccountDeletionPath.DELETE_WITH_COMPANY ->
                engine.accountDeleteWithCompanyMessage()?.let { DeletionStart.WithCompany(it, CompanyToDelete(organizationId, organizationName)) }
                    ?: DeletionStart.RulesUnavailable
        }
    }

    /**
     * The sentence and who may take over, with Edit user's own list and checks ([superAdminOffer]), and the members who can be
     * made an administrator by the same press (web `DeleteAccountDialog`). Null: no answer.
     */
    private suspend fun handover(
        uid: String, viewerDocument: JsonObject, roster: List<JsonObject>, organizationId: String, organization: JsonObject?,
    ): DeletionStart.Handover? {
        val message = engine.accountHandoverRequiredMessage() ?: return null
        val me = JsonObject(viewerDocument + ("id" to JsonPrimitive(uid)))
        if (engine.ownCompanyIsAnother(organizationId, homeOrganizationOf(me)) ?: return null) return DeletionStart.Handover(message)
        val offer = superAdminOffer(engine, me, me, organization?.text("creatorUserId"), roster, organizationId, withMembers = true) ?: return null
        return DeletionStart.Handover(message, offer.change)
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
        val says = engine.accountDeletionMessages() ?: return DeletionOutcome.RulesUnavailable
        // Each company deleted with the account: its name typed exactly (iOS checks these first).
        for (company in companies) {
            val error = engine.organizationDeleteConfirmationError(company.orgName, typedNames[company.orgId].orEmpty(), word)
                ?: return DeletionOutcome.RulesUnavailable
            error.value?.let { return DeletionOutcome.Refused(it) }
        }
        // iOS `preflight`: the word exactly, and a password that is not blank.
        if (typedConfirmation != word || password.isBlank()) return DeletionOutcome.Refused(says.confirm)

        when (val check = backend.checkPassword(password)) {
            DeletionPasswordCheck.WrongPassword -> return DeletionOutcome.Refused(says.passwordRejected)
            DeletionPasswordCheck.SignInAgain -> return DeletionOutcome.Refused(says.signInAgain)
            DeletionPasswordCheck.Unavailable -> return DeletionOutcome.Refused(says.generic)
            // iOS `userMismatch`: the person who pressed and the token's person must be the same.
            is DeletionPasswordCheck.Accepted -> if (check.uid != uid) return DeletionOutcome.Refused(says.generic)
        }

        val token = try {
            backend.idToken()?.trim()?.ifEmpty { null } ?: return DeletionOutcome.Refused(says.signInAgain)
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            throw e
        } catch (_: Exception) {
            return DeletionOutcome.Refused(says.generic)
        }

        val names = typedNames.filterKeys { id -> companies.any { it.orgId == id } }
        val body = JsonObject(buildMap {
            put("confirmation", JsonPrimitive(word))
            put("password", JsonPrimitive(password))
            if (names.isNotEmpty()) put("companyNames", JsonObject(names.mapValues { JsonPrimitive(it.value) }))
        }).toString()

        return when (val answer = backend.post(token, body)) {
            DeletionHttpAnswer.TimedOut -> deletedIfTheLoginIsGone(says.timeout)
            DeletionHttpAnswer.Failed -> deletedIfTheLoginIsGone(says.generic)
            is DeletionHttpAnswer.Response -> read(answer.status, answer.body)
        }
    }

    /**
     * The web route's answer, as the rulebook's `accountDeletionOutcome` reads it. Android checked the password with
     * Firebase and attached the ID token before every POST (`passwordConfirmedLocally`, `bearerTokenAttached`: true, as
     * iOS passes them after its own reauthentication). A body that is not JSON goes as JSON `null` (the rule reads `{}`).
     */
    internal suspend fun read(status: Int, body: String): DeletionOutcome {
        val payload = runCatching { Json.parseToJsonElement(body) }.getOrNull() ?: JsonNull
        return when (val answer = engine.accountDeletionOutcome(status, payload, passwordConfirmedLocally = true, bearerTokenAttached = true)) {
            null -> DeletionOutcome.RulesUnavailable
            AccountDeletionAnswer.Deleted -> DeletionOutcome.Deleted
            is AccountDeletionAnswer.Error -> if (answer.ambiguous) deletedIfTheLoginIsGone(answer.message) else DeletionOutcome.Refused(answer.message)
            is AccountDeletionAnswer.HandoverRequired -> DeletionOutcome.Handover(answer.message, answer.organizationId, answer.organizationName)
            is AccountDeletionAnswer.CompanyNamesRequired ->
                DeletionOutcome.CompanyNamesNeeded(answer.message, answer.organizations.map { CompanyToDelete(it.organizationId, it.organizationName) })
        }
    }

    /** An unclear answer: deleted when Firebase no longer has the login, else [message] stays on the page. */
    private suspend fun deletedIfTheLoginIsGone(message: String): DeletionOutcome =
        if (backend.loginIsGone()) DeletionOutcome.Deleted else DeletionOutcome.Refused(message)

    companion object {
        /** The offline action id. Not listed in `OFFLINE_ACTIONS`, so the rulebook answers online only (proposal P77). */
        const val ACTION = "account.delete"
    }
}
