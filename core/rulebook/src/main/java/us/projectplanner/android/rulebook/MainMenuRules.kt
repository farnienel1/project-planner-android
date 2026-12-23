package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// The More sheet's row details (RULEBOOK §35, 1.137.0, P381; web `lib/canonical/mainMenuRows.ts`). iOS: the counts and
// words of `MainMenuCatalog.subtitle(for:…)` and `toolBadge(for:…)` (MainMenuCatalog.swift :409–514), shown as the grey
// detail on the right of `MainMenuMoreSheet.moreRow`. Kotlin only passes the lists the app already holds and shows the
// answer.

/**
 * The inputs of `mainMenuRowDetails`, as the session holds them: [clients] (`parseClientDocument` rows), [jobs]
 * (`parseJobs` rows of both collections), [operatives] and [managers] (`parseOperatives` / `parseManagers` rows),
 * [qualifications] (each operatives row as iOS `Operative.rulebookQualificationRow`: `id`, `isActive`, `email`, `name`,
 * `expiries`), [viewer] (the `JobAccessViewer`, null before it is known), [referenceIso] (now, ISO-8601 UTC) and
 * [timeZone] (the organisation's IANA zone, never the phone's).
 */
data class MainMenuDetailsInput(
    val clients: List<JsonObject>,
    val jobs: List<JsonObject>,
    val operatives: List<JsonObject>,
    val managers: List<JsonObject>,
    val qualifications: List<JsonObject>,
    val viewer: JsonObject?,
    val referenceIso: String,
    val timeZone: String,
) {
    fun json(): JsonObject = JsonObject(mapOf(
        "clients" to JsonArray(clients),
        "jobs" to JsonArray(jobs),
        "people" to JsonObject(mapOf("operatives" to JsonArray(operatives), "managers" to JsonArray(managers))),
        "qualifications" to JsonArray(qualifications),
        "viewer" to (viewer ?: JsonNull),
        "referenceIso" to JsonPrimitive(referenceIso),
        "timeZone" to JsonPrimitive(timeZone),
    ))
}

/**
 * `mainMenuRowDetails(input)`: the detail of each row id of `MAIN_MENU_DETAIL_ROW_IDS` ("N on file", "N in progress",
 * "N open", "N team members", "N active", "N expiring"); a row the rulebook gives no detail (null, e.g. no qualification
 * expiring) is left out of the map. Null when the engine has no answer, or a value is neither text nor null.
 */
suspend fun RulebookEngine.mainMenuRowDetails(input: MainMenuDetailsInput): Map<String, String>? {
    val answer = call("mainMenuRowDetails", JsonArray(listOf<JsonElement>(input.json()))).valueOrNull() as? JsonObject ?: return null
    val out = LinkedHashMap<String, String>()
    for ((key, value) in answer) {
        when {
            value is JsonNull -> Unit
            value is JsonPrimitive && value.isString -> out[key] = value.content
            else -> return null
        }
    }
    return out
}

/** `MAIN_MENU_DETAIL_ROW_IDS`: the More sheet rows that can carry a detail, in the iPhone's order. */
suspend fun RulebookEngine.mainMenuDetailRowIds(): List<String>? =
    (constant("MAIN_MENU_DETAIL_ROW_IDS").valueOrNull() as? JsonArray)
        ?.map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: return null }

// The menu's words (RULEBOOK §35, 1.133.0, P155; web `lib/canonical/menuLabels.ts`): one set on every platform, never a
// company's stored labels. iOS: `Rulebook+MenuLabels.swift` (`menuItemLabels`, `navigationPageLabels`).

/** `MENU_ITEM_LABELS`: a menu row's words by the web menu id (`dashboard_clients`, …, `site_audit`). iOS: `menuItemLabels`. */
suspend fun RulebookEngine.menuItemLabels(): Map<String, String>? = labels("MENU_ITEM_LABELS")

/** `NAVIGATION_PAGE_LABELS`: a main page's words by its `NAVIGATION_PAGE_KEYS` key. iOS: `navigationPageLabels`. */
suspend fun RulebookEngine.navigationPageLabels(): Map<String, String>? = labels("NAVIGATION_PAGE_LABELS")

/** A constant map of words; null when the engine has none, or a value is not text. */
private suspend fun RulebookEngine.labels(name: String): Map<String, String>? =
    (constant(name).valueOrNull() as? JsonObject)
        ?.mapValues { (_, words) -> (words as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null }
