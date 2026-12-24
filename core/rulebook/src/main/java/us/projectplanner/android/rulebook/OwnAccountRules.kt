package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

// The person's own account writes (wave 3 slice 1: parity A18 My Profile, A19 My notifications, A21 Change password;
// RULEBOOK §1, §2, §12, §13, §14). Each wrapper names the iOS wrapper it mirrors. Kotlin only passes inputs and returns
// answers: which fields change, what a field may hold and whether a password is long enough are the rulebook's. A null
// return means the engine had no answer: nothing is written and the screen says "Couldn't load the rules — try again".

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

// MARK: - My Profile (A18)

/**
 * `userProfileWriteFields(before, next)` → `{ set, remove }` (RULEBOOK §1 "Partial writes only"): the fields of
 * `users/{uid}` that differ between the stored document [before] and [next] (a `null` in [next] removes a field only
 * when [before] has one; the name, pay, employment and line-manager groups are written together; `createdAt` and
 * `organizationId` never). iOS: `FirebaseBackend.patchUserIdentity` → `CanonicalBusinessEngine.peopleDocumentWrite(
 * "userProfileWriteFields", …)`. Null: no answer.
 */
suspend fun RulebookEngine.userProfileWriteFields(before: JsonObject, next: JsonObject): JsonObject? =
    call("userProfileWriteFields", args(before, next)).valueOrNull() as? JsonObject

/** What `sensitiveProfileWriteFields` said. */
sealed interface SensitiveProfileWrite {
    /** `{ utrNumber, vatNumber, updatedByUserId }`: the whole `taxIds` document (blank clears a value). */
    data class Fields(val fields: JsonObject) : SensitiveProfileWrite

    /** Refused with the rulebook's reason code: `too_long` (over `SENSITIVE_VALUE_MAX`) or `missing_user`. */
    data class Refused(val error: String) : SensitiveProfileWrite
}

/**
 * `sensitiveProfileWriteFields({ utrNumber, vatNumber, updatedByUserId })` (RULEBOOK §12): the fields of
 * `users/{uid}/private/taxIds`, trimmed, or a refusal. Its answer is `taxIdsDocumentFields`'s when it is not refused
 * (RULEBOOK §1 "Create shapes": "its only fields, written whole"). iOS: `CanonicalBusinessEngine.sensitiveProfileWriteFields`
 * (`UserStore.updateUserBillingProfile`). Null: no answer.
 */
suspend fun RulebookEngine.sensitiveProfileWriteFields(utrNumber: String, vatNumber: String, updatedByUserId: String): SensitiveProfileWrite? {
    val answer = call(
        "sensitiveProfileWriteFields",
        args(JsonObject(mapOf(
            "utrNumber" to JsonPrimitive(utrNumber),
            "vatNumber" to JsonPrimitive(vatNumber),
            "updatedByUserId" to JsonPrimitive(updatedByUserId),
        ))),
    ).valueOrNull() as? JsonObject ?: return null
    val ok = (answer["ok"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: return null
    if (!ok) return SensitiveProfileWrite.Refused(answer["error"].asText().orEmpty())
    return (answer["fields"] as? JsonObject)?.let { SensitiveProfileWrite.Fields(it) }
}

/**
 * `SENSITIVE_VALUE_MAX` (20): the longest VAT or UTR number. iOS: `CanonicalBusinessEngine.sensitiveValueMax`
 * (`SensitiveFieldEditor` cuts typing at it). Null: no answer.
 */
suspend fun RulebookEngine.sensitiveValueMax(): Int? =
    (constant("SENSITIVE_VALUE_MAX").valueOrNull() as? JsonPrimitive)?.takeUnless { it.isString }?.content?.toDoubleOrNull()?.toInt()

/**
 * `SENSITIVE_PROFILE_FIELDS` (`utrNumber`, `vatNumber`): the fields that live only in `users/{uid}/private/taxIds`, so a
 * copy an older app left on `users/{uid}` is removed. iOS: no wrapper (`FirebaseBackend.saveSensitiveProfile` names the
 * two in Swift). Null: no answer.
 */
suspend fun RulebookEngine.sensitiveProfileFields(): List<String>? =
    constantStrings("SENSITIVE_PROFILE_FIELDS")?.takeIf { it.isNotEmpty() }

// MARK: - My notifications (A19)

/**
 * `userNotificationPreferenceFieldPatch(changed)` → `{ "notificationPreferences.<key>": bool }` for the known keys in
 * [changed] only (RULEBOOK §13: dotted partial update, never the whole map). iOS:
 * `CanonicalBusinessEngine.userNotificationPreferenceFieldPatch` (`AppSettingsStore.updateNotifications`). Null: no answer.
 */
suspend fun RulebookEngine.userNotificationPreferenceFieldPatch(changed: Map<String, Boolean>): JsonObject? =
    call(
        "userNotificationPreferenceFieldPatch",
        args(JsonObject(changed.mapValues { JsonPrimitive(it.value) })),
    ).valueOrNull() as? JsonObject

// MARK: - Change password (A21)

/**
 * `passwordPolicyError(password, { email })` (RULEBOOK §14): `Answered(null)` when the new password is long enough,
 * `Answered("Password must be at least N characters.")` when not (8; the platform owner's developer account 10,
 * `passwordMinLength({ email })`). iOS: `CanonicalBusinessEngine.passwordPolicyError(_:email:)` (`ChangePasswordView`).
 * Null: no answer, so the password is never let through unchecked. Never memoised: the password stays out of the cache.
 */
suspend fun RulebookEngine.passwordPolicyError(password: String, email: String?): Answered<String>? =
    when (val answer = call(
        "passwordPolicyError",
        args(JsonPrimitive(password), JsonObject(mapOf("email" to JsonPrimitive(email ?: "")))),
    ).valueOrNull()) {
        null -> null
        JsonNull -> Answered(null)
        else -> answer.asText()?.let { Answered(it) }
    }
