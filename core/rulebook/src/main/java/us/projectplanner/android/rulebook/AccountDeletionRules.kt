package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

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
