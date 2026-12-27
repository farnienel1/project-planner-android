package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

// Home quick actions (RULEBOOK 1.126.0 §38, P207; web `lib/canonical/homeQuickActions.ts`). Which tiles a person may
// have, the default order, what Customise offers and what a saved layout shows are the rulebook's. `homeQuickActionEligible`
// already asks the page rule (§35) and the gates `canOpenSiteAudit`, `canOpenQualificationsHub`, `canAddWork`,
// `canOpenTimesheets`, `canAddPeople` and `operativesManagerWritesAccepted` itself, so Android asks the tile functions
// only; the last one also for who may edit or delete a person, which is no tile. Icons, colours and where a tile opens stay in each app (§38). iOS twins: none yet (iOS 9ca3b11 predates 1.126.0:
// `HomeQuickActionRegistry.isEligible`, `defaultOrderedIds`, `allEligibleIds` and `HomeView.displayedQuickActionIds`
// decide in Swift). Kotlin only passes inputs and returns answers; null means the engine had no answer.

private fun qaArgs(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.qaText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.qaTexts(): List<String>? = (this as? JsonArray)?.map { it.qaText() ?: return null }

private fun JsonElement?.qaBool(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

/**
 * The options every tile function takes: `{ profileLoading, organizationId }`. [organizationId] is the organisation open
 * now (`operativesManagerWritesAccepted`: an Operatives manager adds people only in their home organisation).
 * `hasMyTimesheets` is not passed: `canOpenTimesheets` then reads the stored employment type, as the rulebook says for
 * a person with no level.
 */
fun homeQuickActionOptions(profileLoading: Boolean, organizationId: String?): JsonObject = JsonObject(buildMap {
    put("profileLoading", JsonPrimitive(profileLoading))
    if (!organizationId.isNullOrBlank()) put("organizationId", JsonPrimitive(organizationId))
})

/** One `HOME_QUICK_ACTION_TILES` row: the stored id, its words ("\n" breaks the line) and the key that renames it. */
data class HomeQuickActionTile(val id: String, val title: String, val labelKey: String?)

/**
 * `HOME_QUICK_ACTION_TILES`, in order. Null when the constant is missing or a row cannot be read. iOS: none yet
 * (`HomeQuickActionRegistry.meta(for:)` holds the words in Swift).
 */
suspend fun RulebookEngine.homeQuickActionTiles(): List<HomeQuickActionTile>? {
    val rows = constant("HOME_QUICK_ACTION_TILES").valueOrNull() as? JsonArray ?: return null
    return rows.map { raw ->
        val row = raw as? JsonObject ?: return null
        val key = row["labelKey"]
        HomeQuickActionTile(
            id = row["id"].qaText() ?: return null,
            title = row["title"].qaText() ?: return null,
            labelKey = if (key == null || key is JsonNull) null else key.qaText() ?: return null,
        )
    }
}

/**
 * `homeQuickActionTitle(id, user)` (1.188.0, point 83) for each of [ids]: the tile's words for this person ("\n" breaks the
 * line), so that somebody who may add operatives only reads "Add\noperative". An id that is no tile is left out. [user] as
 * [homeQuickActionEligible] takes it. Null: no answer. iOS has no wrapper yet (`HomeView.displayTitleForQuickAction`).
 */
suspend fun RulebookEngine.homeQuickActionTitles(ids: Collection<String>, user: JsonObject?): Map<String, String>? {
    val asked = ids.distinct()
    if (asked.isEmpty()) return emptyMap()
    val answers = batch(asked.map { RuleCall("homeQuickActionTitle", qaArgs(JsonPrimitive(it), user ?: JsonNull)) })
    return buildMap {
        asked.zip(answers).forEach { (id, answer) ->
            val title = answer.valueOrNull() ?: return null
            if (title !is JsonNull) put(id, title.qaText() ?: return null)
        }
    }
}

/** `HOME_QUICK_ACTIONS_BARRED`: ids that are never a tile. iOS: `HomeQuickActionID.barredFromHome` (Swift). */
suspend fun RulebookEngine.homeQuickActionsBarred(): List<String>? = constant("HOME_QUICK_ACTIONS_BARRED").valueOrNull().qaTexts()

/**
 * `homeQuickActionEligible(id, user, options)`: may this person have (and open) this tile. [user] is the users document
 * with `organizationSuperAdmin`, as `navigationPages` takes it. iOS: none yet (`HomeQuickActionRegistry.isEligible`).
 */
suspend fun RulebookEngine.homeQuickActionEligible(id: String, user: JsonObject?, options: JsonObject): Boolean? =
    call("homeQuickActionEligible", qaArgs(JsonPrimitive(id), user ?: JsonNull, options)).valueOrNull().qaBool()

/**
 * `operativesManagerWritesAccepted(user, { organizationId })`: whether the security rules take an Operatives manager's changes
 * to people: Manager and Operatives stored on the account itself, not only in its `permissions`, not in operative mode, and
 * the open company their own. [user] is the session's users document. Web asks it before it offers Edit profile, Delete or Add
 * (`operativesManagerWritesAllowed`); the iPhone does not yet. Null: no answer.
 */
suspend fun RulebookEngine.operativesManagerWritesAccepted(user: JsonObject, organizationId: String): Boolean? =
    call("operativesManagerWritesAccepted", qaArgs(user, JsonObject(mapOf("organizationId" to JsonPrimitive(organizationId))))).valueOrNull().qaBool()

/**
 * `visitingOperativesManagerAccess`'s answer (1.201.1, P968). [visiting]: the viewer is a manager with Operatives whose own
 * company is another one. [editsName] and [editsQualifications]: the two things of the person they may change here.
 */
data class VisitingManagerAccess(val visiting: Boolean, val editsName: Boolean, val editsQualifications: Boolean) {
    companion object {
        val NONE = VisitingManagerAccess(visiting = false, editsName = false, editsQualifications = false)
    }
}

/**
 * `visitingOperativesManagerAccess(viewer, person, { organizationId, creatorUserId })` (1.201.1, P968; RULEBOOK §11 "A manager with
 * Operatives whose own company is another one"). [viewer] and [person] are users documents with their `id`, the company their account
 * names as `homeOrganizationId` or `organizationId`, and the level, switches and `isSuperAdmin` they have in the open company
 * [organizationId]; [person] null asks only for `visiting`. iOS: `UserStore.isVisitingOperativesManager` and
 * `canEditNameAndQualifications` (`UserStore+VisitingOperativesManager.swift`; the wrapper comes with its next sync). Null: no answer.
 */
suspend fun RulebookEngine.visitingOperativesManagerAccess(viewer: JsonObject, person: JsonObject?, organizationId: String, creatorUserId: String?): VisitingManagerAccess? {
    val options = JsonObject(mapOf("organizationId" to JsonPrimitive(organizationId), "creatorUserId" to (creatorUserId?.let(::JsonPrimitive) ?: JsonNull)))
    val answer = call("visitingOperativesManagerAccess", qaArgs(viewer, person ?: JsonNull, options)).valueOrNull() as? JsonObject ?: return null
    return VisitingManagerAccess(
        visiting = answer["visiting"].qaBool() ?: return null,
        editsName = answer["editsName"].qaBool() ?: return null,
        editsQualifications = answer["editsQualifications"].qaBool() ?: return null,
    )
}

/** `homeQuickActionDefaults(user, options)`: the standard tiles in order. iOS: none yet (`defaultOrderedIds`). */
suspend fun RulebookEngine.homeQuickActionDefaults(user: JsonObject?, options: JsonObject): List<String>? =
    call("homeQuickActionDefaults", qaArgs(user ?: JsonNull, options)).valueOrNull().qaTexts()

/** `homeQuickActionChoices(user, options)`: every tile the person may have, sorted. iOS: none yet (`allEligibleIds`). */
suspend fun RulebookEngine.homeQuickActionChoices(user: JsonObject?, options: JsonObject): List<String>? =
    call("homeQuickActionChoices", qaArgs(user ?: JsonNull, options)).valueOrNull().qaTexts()

/**
 * `homeQuickActionLayout(saved, user, options)`: the tiles shown, from what this phone saved ([saved] null: nothing
 * saved): each saved id once while the person may have it, nothing left gives the defaults, and an operative's standard
 * tiles always show. iOS: none yet (`HomeView.displayedQuickActionIds` with `mergeOperativeHomeDefaultsIfNeeded`).
 */
suspend fun RulebookEngine.homeQuickActionLayout(saved: List<String>?, user: JsonObject?, options: JsonObject): List<String>? {
    val stored = saved?.let { ids -> JsonArray(ids.map(::JsonPrimitive)) } ?: JsonNull
    return call("homeQuickActionLayout", qaArgs(stored, user ?: JsonNull, options)).valueOrNull().qaTexts()
}

/**
 * `homeQuickActionRemovable(id, user, options)`: does Customise offer a remove for this tile (never for an operative's
 * standard tiles). iOS: none (iOS offers remove on every tile and puts an operative's back afterwards).
 */
suspend fun RulebookEngine.homeQuickActionRemovable(id: String, user: JsonObject?, options: JsonObject): Boolean? =
    call("homeQuickActionRemovable", qaArgs(JsonPrimitive(id), user ?: JsonNull, options)).valueOrNull().qaBool()

/**
 * `homeQuickActionOrderStorageKey(uid)` (1.141.0, P301): where the device keeps this person's tile order
 * (`homeQuickActionOrder.{uid}`; no signed-in account reads `anonymous`). iOS: none yet
 * (`LocalLayoutPreferences.quickActionOrderKey(userId:)`, the same string).
 */
suspend fun RulebookEngine.homeQuickActionOrderStorageKey(uid: String?): String? =
    call("homeQuickActionOrderStorageKey", qaArgs(uid?.let(::JsonPrimitive) ?: JsonNull)).valueOrNull().qaText()

/**
 * `homeQuickActionHintStorageKey(uid)` (1.141.0, P301): where the device notes that Customise's hint was shown
 * (`homeQuickActionCustomizeHint.{uid}`). iOS: none yet (`HomeView.quickActionCustomizeHintKey`, the same string).
 */
suspend fun RulebookEngine.homeQuickActionHintStorageKey(uid: String?): String? =
    call("homeQuickActionHintStorageKey", qaArgs(uid?.let(::JsonPrimitive) ?: JsonNull)).valueOrNull().qaText()
