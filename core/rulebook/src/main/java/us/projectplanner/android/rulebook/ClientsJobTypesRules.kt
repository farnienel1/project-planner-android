package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// Who may open Clients and Job types (RULEBOOK §35, 1.141.0, Android P36; web `lib/canonical/navigationPages.ts`). They
// are pages of the menu and + New, not of the tab bar, so they are not in `navigationPages`. iOS still has its own
// Swift gates (`MainMenuCatalog`: `!isOperativeMode()` for Clients, `hasAdminAccess()` for Job types); the rulebook says
// "as both apps already did". Kotlin only passes the person in and returns the answer.

private fun gateArgs(user: JsonObject?, profileLoading: Boolean) =
    JsonArray(listOf(user ?: JsonNull, JsonObject(mapOf("profileLoading" to JsonPrimitive(profileLoading)))))

private fun RuleAnswer.boolean(): Boolean? =
    (valueOrNull() as? JsonPrimitive)?.takeUnless { it.isString }?.content?.toBooleanStrictOrNull()

/**
 * `canOpenClients(user, { profileLoading })`: everyone above operative level, and not refused while the person is not
 * known yet ([user] null, or [profileLoading]). [user] is the users document as the menu passes it to `navigationPages`
 * (with `organizationSuperAdmin`). Null without an answer.
 */
suspend fun RulebookEngine.canOpenClients(user: JsonObject?, profileLoading: Boolean = false): Boolean? =
    call("canOpenClients", gateArgs(user, profileLoading)).boolean()

/**
 * `canOpenJobTypes(user, { profileLoading })`: admin level only, never before the person is known. Null without an
 * answer. (Who may write `settings/jobTypes` is the security rules', not this.)
 */
suspend fun RulebookEngine.canOpenJobTypes(user: JsonObject?, profileLoading: Boolean = false): Boolean? =
    call("canOpenJobTypes", gateArgs(user, profileLoading)).boolean()
