package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

// Somebody in two companies is paid by each of them what that company says (RULEBOOK §8, 1.189.0): this company's pay for
// somebody whose own company is another one is on its own pay profile, whatever `privatePay` is, and never on their account.
// Web `lib/canonical/payProfile.ts` and `payRate.ts`. The iPhone has no wrappers yet (its hand-off v1.189.0, steps 3 to 8).

private suspend fun RulebookEngine.ask(function: String, vararg input: Pair<String, JsonElement?>): Boolean? =
    (call(function, JsonArray(listOf(JsonObject(input.associate { (key, value) -> key to (value ?: JsonNull) })))).valueOrNull() as? JsonPrimitive)
        ?.takeUnless { it.isString }?.booleanOrNull

/**
 * `payKeptInCompanyProfile({ organizationId, homeOrganizationId, privatePay })`: whether this company keeps the person's pay
 * on its own `payProfiles/{id}`. Its answer goes in the place of [privatePay] wherever one person's pay is read or saved
 * (`payEditorStartingValues`, `homeCompanyEditRefusal`, `sharedDocumentPayWrite`). Null: no answer.
 */
suspend fun RulebookEngine.payKeptInCompanyProfile(organizationId: String, homeOrganizationId: JsonElement?, privatePay: Boolean): Boolean? =
    ask("payKeptInCompanyProfile", "organizationId" to JsonPrimitive(organizationId), "homeOrganizationId" to homeOrganizationId, "privatePay" to JsonPrimitive(privatePay))

/**
 * `employmentTypeNotChosen({ organizationId, homeOrganizationId, employmentType })`: nobody has chosen a type for this person
 * in this company, which is shown as [employmentTypeNotSetLabel]. [employmentType] as stored, null for none, and only once
 * this company's pay for them has been read. Null: no answer.
 */
suspend fun RulebookEngine.employmentTypeNotChosen(organizationId: String, homeOrganizationId: JsonElement?, employmentType: String?): Boolean? =
    ask("employmentTypeNotChosen", "organizationId" to JsonPrimitive(organizationId), "homeOrganizationId" to homeOrganizationId, "employmentType" to employmentType?.let(::JsonPrimitive))

/** `EMPLOYMENT_TYPE_NOT_SET_LABEL`, "Not set". */
suspend fun RulebookEngine.employmentTypeNotSetLabel(): String? = textConstant("EMPLOYMENT_TYPE_NOT_SET_LABEL")

/** `TIMESHEET_RATE_NOT_SET_TEXT`, "Rate not set": this company has no rate for somebody. */
suspend fun RulebookEngine.rateNotSetText(): String? = textConstant("TIMESHEET_RATE_NOT_SET_TEXT")

/** `PAY_NOT_READ_MESSAGE`: this company's pay for somebody of another company could not be read, so none of it is edited. */
suspend fun RulebookEngine.payNotReadMessage(): String? = textConstant("PAY_NOT_READ_MESSAGE")
