package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

// Delete my account (parity A22; RULEBOOK §11 "Delete my account", §20 company deletion; rulebook 1.15.0). Each wrapper
// names the iOS wrapper it mirrors (`Core/Rulebook+OrganizationDeletion.swift`). Kotlin only passes inputs and returns
// answers: who must hand over super admin first, who deletes the company with the account, and whether a typed company
// name matches are the rulebook's. A null return means the engine had no answer: the page says "Couldn't load the rules
// — try again" and nothing is sent. The server (web `POST /api/account/delete`) decides again for every organisation.

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

/** What `accountDeletionPath` says "Delete my account" does for one organisation (§11). */
enum class AccountDeletionPath(val wire: String) {
    /** Only the account is deleted. */
    DELETE("delete"),

    /** The person is the organisation's super admin and other active members are listed: hand over super admin first. */
    HANDOVER_REQUIRED("handover_required"),

    /** The super admin is the only active member: the organisation is deleted with the account (its name typed). */
    DELETE_WITH_COMPANY("delete_with_company"),
    ;

    companion object {
        fun of(wire: String?): AccountDeletionPath? = entries.firstOrNull { it.wire == wire }
    }
}

/**
 * `accountDeletionPath(viewer, roster, org)` (§11). [viewer] is the person as `parseUserDocument` reads them, with
 * `id` and `organizationId`; [roster] the organisation's users as `parseUserDocument` reads them; [org] is
 * `{ id, creatorUserId, deletion }`. iOS: `CanonicalBusinessEngine.accountDeletionPath(viewer:roster:org:)`
 * (`DeleteMyAccountView.loadDeletionPath`). Null: no answer (iOS falls back to `delete`; Android says the rules could
 * not load, AGENTS.md rule 3).
 */
suspend fun RulebookEngine.accountDeletionPath(viewer: JsonObject, roster: List<JsonObject>, org: JsonObject): AccountDeletionPath? =
    AccountDeletionPath.of(call("accountDeletionPath", args(viewer, JsonArray(roster), org)).valueOrNull().asText())

/**
 * `organizationDeleteConfirmationError({ organizationName, typedName, typedConfirmation })` (§20): `Answered(null)`
 * when the company name (without case or surrounding spaces) and `DELETE` both match, else `Answered(message)` ("Type
 * the company name exactly as it is shown." / "Type DELETE to confirm."). iOS:
 * `CanonicalBusinessEngine.organizationDeleteConfirmationError(organizationName:typedName:typedConfirmation:)`. Null: no
 * answer.
 */
suspend fun RulebookEngine.organizationDeleteConfirmationError(
    organizationName: String,
    typedName: String,
    typedConfirmation: String,
): Answered<String>? {
    val input = JsonObject(mapOf(
        "organizationName" to JsonPrimitive(organizationName),
        "typedName" to JsonPrimitive(typedName),
        "typedConfirmation" to JsonPrimitive(typedConfirmation),
    ))
    return when (val answer = call("organizationDeleteConfirmationError", args(input)).valueOrNull()) {
        null -> null
        JsonNull -> Answered(null)
        else -> answer.asText()?.let { Answered(it) }
    }
}

/**
 * `ORGANIZATION_DELETE_CONFIRMATION` ("DELETE"): the word typed to delete an organisation, and an account (web route
 * `ACCOUNT_DELETE_CONFIRMATION` is the same word). iOS hard-codes it as `AccountDeletionClient.requiredConfirmation`;
 * Android reads the rulebook's. Null: no answer.
 */
suspend fun RulebookEngine.organizationDeleteConfirmation(): String? =
    constant("ORGANIZATION_DELETE_CONFIRMATION").valueOrNull().asText()

/** `ACCOUNT_HANDOVER_REQUIRED_MESSAGE`. iOS: `CanonicalBusinessEngine.accountHandoverRequiredMessage`. Null: no answer. */
suspend fun RulebookEngine.accountHandoverRequiredMessage(): String? =
    constant("ACCOUNT_HANDOVER_REQUIRED_MESSAGE").valueOrNull().asText()

/** `ACCOUNT_DELETE_WITH_COMPANY_MESSAGE`. iOS: `CanonicalBusinessEngine.accountDeleteWithCompanyMessage`. Null: no answer. */
suspend fun RulebookEngine.accountDeleteWithCompanyMessage(): String? =
    constant("ACCOUNT_DELETE_WITH_COMPANY_MESSAGE").valueOrNull().asText()

/** One organisation the server names in `accountDeletionOutcome`'s `companyNamesRequired` answer. */
data class AccountDeletionOrganization(val organizationId: String, val organizationName: String)

/** What `accountDeletionOutcome` says one answer of web `POST /api/account/delete` means (§36, P48). */
sealed interface AccountDeletionAnswer {
    /** `{ kind: "deleted" }`: the server deleted the login. */
    data object Deleted : AccountDeletionAnswer

    /**
     * `{ kind: "error", message, ambiguous }`: show [message]. [ambiguous] is true where the account may already be gone
     * (iOS then probes Firebase, `promoteIfAuthIsGone`; Android does not, known issue #62).
     */
    data class Error(val message: String, val ambiguous: Boolean) : AccountDeletionAnswer

    /** `{ kind: "handoverRequired", message, organizationId, organizationName }`: hand over super admin first. */
    data class HandoverRequired(val message: String, val organizationId: String?, val organizationName: String?) : AccountDeletionAnswer

    /** `{ kind: "companyNamesRequired", message, organizations }`: type each company's name. */
    data class CompanyNamesRequired(val message: String, val organizations: List<AccountDeletionOrganization>) : AccountDeletionAnswer
}

/**
 * `accountDeletionOutcome({ status, body, passwordConfirmedLocally, bearerTokenAttached })` (RULEBOOK §36 "Delete my
 * account", P48): the meaning of web `POST /api/account/delete`'s answer — the HTTP [status] and its JSON [body] (any
 * JSON; JSON `null` when the answer was not JSON, which the rule reads as `{}`). [passwordConfirmedLocally]: Firebase
 * accepted the password just before the call; [bearerTokenAttached]: the request carried the ID token. iOS: no wrapper
 * yet; `AccountDeletionClient.interpret(statusCode:body:passwordConfirmedLocally:bearerTokenAttached:)` decides the
 * same in Swift (iOS 9ca3b11). Null: no answer, or an answer of a shape this wrapper does not know.
 */
suspend fun RulebookEngine.accountDeletionOutcome(
    status: Int,
    body: JsonElement,
    passwordConfirmedLocally: Boolean,
    bearerTokenAttached: Boolean,
): AccountDeletionAnswer? {
    val input = JsonObject(mapOf(
        "status" to JsonPrimitive(status),
        "body" to body,
        "passwordConfirmedLocally" to JsonPrimitive(passwordConfirmedLocally),
        "bearerTokenAttached" to JsonPrimitive(bearerTokenAttached),
    ))
    val answer = call("accountDeletionOutcome", args(input)).valueOrNull() as? JsonObject ?: return null
    val message = answer["message"].asText()
    return when (answer["kind"].asText()) {
        "deleted" -> AccountDeletionAnswer.Deleted
        "error" -> AccountDeletionAnswer.Error(
            message ?: return null,
            (answer["ambiguous"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: return null,
        )
        "handoverRequired" -> AccountDeletionAnswer.HandoverRequired(
            message ?: return null,
            answer["organizationId"].asText(),
            answer["organizationName"].asText(),
        )
        "companyNamesRequired" -> AccountDeletionAnswer.CompanyNamesRequired(
            message ?: return null,
            (answer["organizations"] as? JsonArray ?: return null).map { row ->
                val o = row as? JsonObject ?: return null
                AccountDeletionOrganization(o["organizationId"].asText() ?: return null, o["organizationName"].asText() ?: return null)
            },
        )
        else -> null
    }
}

/** The client sentences of Delete my account, the rulebook's `ACCOUNT_DELETION_*_MESSAGE` constants (§36, P48). */
data class AccountDeletionMessages(
    /** `ACCOUNT_DELETION_CONFIRM_MESSAGE`: "Type DELETE and enter your current password." */
    val confirm: String,
    /** `ACCOUNT_DELETION_PASSWORD_REJECTED_MESSAGE`: "That password was not accepted." */
    val passwordRejected: String,
    /** `ACCOUNT_DELETION_SIGN_IN_AGAIN_MESSAGE`: "You need to sign in again." */
    val signInAgain: String,
    /** `ACCOUNT_DELETION_GENERIC_MESSAGE`: "The account could not be deleted." */
    val generic: String,
    /** `ACCOUNT_DELETION_TIMEOUT_MESSAGE`: "The delete timed out. Try again." */
    val timeout: String,
)

/**
 * The `ACCOUNT_DELETION_*_MESSAGE` constants Android shows before or instead of a server answer, read in one trip. iOS
 * hard-codes the same sentences in `AccountDeletionClient` (`confirmationRejectedMessage`, `passwordNotAcceptedMessage`,
 * `signInAgainMessage`, `genericFailureMessage`, `timedOutMessage`). Null: any of them has no answer.
 */
suspend fun RulebookEngine.accountDeletionMessages(): AccountDeletionMessages? {
    val names = listOf(
        "ACCOUNT_DELETION_CONFIRM_MESSAGE",
        "ACCOUNT_DELETION_PASSWORD_REJECTED_MESSAGE",
        "ACCOUNT_DELETION_SIGN_IN_AGAIN_MESSAGE",
        "ACCOUNT_DELETION_GENERIC_MESSAGE",
        "ACCOUNT_DELETION_TIMEOUT_MESSAGE",
    )
    val texts = batch(names.map { RuleCall(it, JsonArray(emptyList()), constant = true) })
        .map { it.valueOrNull().asText() ?: return null }
    if (texts.size != names.size) return null
    return AccountDeletionMessages(texts[0], texts[1], texts[2], texts[3], texts[4])
}
