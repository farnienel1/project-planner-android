package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// Which main pages a person gets (RULEBOOK §35, 1.119.0, P17; web `lib/canonical/navigationPages.ts`). iOS: the
// `CanonicalBusinessEngine.navigationPages` wrapper (`Rulebook+NavigationPages.swift`, web hand-off
// `docs/ios-handoff/p17-navigation-pages.md`) behind `UserStore.canViewOperatives` / `canViewManagers` /
// `canAccessWholesalers` / `canManageSubcontractors` / `canViewHelp`. Kotlin only passes inputs and returns answers.

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.strings(): List<String>? =
    (this as? JsonArray)?.map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: return null }

private fun options(profileLoading: Boolean) = JsonObject(mapOf("profileLoading" to JsonPrimitive(profileLoading)))

/**
 * `navigationPages(user, { profileLoading })`: the page keys this person gets, in `NAVIGATION_PAGE_KEYS` order.
 * [user] is the users document as stored (null before it is read).
 */
suspend fun RulebookEngine.navigationPages(user: JsonObject?, profileLoading: Boolean = false): List<String>? =
    call("navigationPages", args(user ?: JsonNull, options(profileLoading))).valueOrNull().strings()

/** `canOpenNavigationPage(user, page, { profileLoading })`: one page of [navigationPages]. */
suspend fun RulebookEngine.canOpenNavigationPage(user: JsonObject?, page: String, profileLoading: Boolean = false): Boolean? =
    (call("canOpenNavigationPage", args(user ?: JsonNull, JsonPrimitive(page), options(profileLoading))).valueOrNull() as? JsonPrimitive)
        ?.takeUnless { it.isString }?.content?.toBooleanStrictOrNull()

/** `NAVIGATION_PAGE_KEYS`: every page key, in the iPhone's order. */
suspend fun RulebookEngine.navigationPageKeys(): List<String>? = constant("NAVIGATION_PAGE_KEYS").valueOrNull().strings()
