package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// The search over a job's RAMS and Other H&S documents (parity A54; RULEBOOK §24, P748, 1.172.0).
// Web lib/canonical/healthSafetyDocumentSearch.ts. Which documents match is the rulebook's; Kotlin only passes inputs.

/** Which of a job's two document lists is searched. */
enum class HealthSafetySearchKind(val value: String) { RAMS("rams"), OTHER("other") }

/** One list's words in `HEALTH_SAFETY_DOCUMENT_SEARCH_COPY`: the box's hint, and what is said when nothing matches. */
data class HealthSafetySearchWords(val placeholder: String, val emptyTitle: String, val emptyMessage: String)

/** `HEALTH_SAFETY_DOCUMENT_SEARCH_COPY[kind]`. Null without an answer. */
suspend fun RulebookEngine.healthSafetyDocumentSearchWords(kind: HealthSafetySearchKind): HealthSafetySearchWords? {
    val words = (constant("HEALTH_SAFETY_DOCUMENT_SEARCH_COPY").valueOrNull() as? JsonObject)?.get(kind.value) as? JsonObject ?: return null
    fun word(key: String) = (words[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
    return HealthSafetySearchWords(
        placeholder = word("placeholder") ?: return null,
        emptyTitle = word("emptyTitle") ?: return null,
        emptyMessage = word("emptyMessage") ?: return null,
    )
}

/**
 * `healthSafetyDocumentSearch({ kind, documents, search })`: the ids of the [documents] (`{ id, title, trade, status or
 * category, fileName }`) that match [search], in the list's order. Null without an answer. iOS:
 * `ProjectHealthSafetyView.filteredRamsDocuments` / `filteredOtherDocuments`.
 */
suspend fun RulebookEngine.healthSafetyDocumentSearch(kind: HealthSafetySearchKind, documents: List<JsonObject>, search: String): List<String>? {
    val input = JsonObject(mapOf(
        "kind" to JsonPrimitive(kind.value),
        "documents" to JsonArray(documents),
        "search" to JsonPrimitive(search),
    ))
    val ids = call("healthSafetyDocumentSearch", JsonArray(listOf(input))).valueOrNull() as? JsonArray ?: return null
    return ids.map { (it as? JsonPrimitive)?.takeIf { id -> id.isString }?.content ?: return null }
}
