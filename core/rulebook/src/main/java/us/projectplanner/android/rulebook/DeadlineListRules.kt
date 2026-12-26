package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/*
 * A job's deadline list as every app draws it (RULEBOOK §23, 1.164.0: the tabs, summary, filters, sections, order, cards,
 * timeline and empty words; web lib/canonical/deadlineList.ts). The iPhone still works these out in Swift at iOS main
 * cd9b924 (`DLStore`, `DLDeadlinesScreen`, `DLDeadlineCard`). Kotlin passes inputs and draws the answer.
 */

/** What the person has chosen on the list. Everything here is a value the rulebook offered (or what they typed). */
data class DeadlineListChoices(
    val tab: String? = null,
    val search: String = "",
    val trade: String? = null,
    val location: String? = null,
    val responsible: String? = null,
    val criticalOnly: Boolean = false,
    val grouping: String? = null,
    val sort: String? = null,
)

/** The words and choices the list screen draws around `deadlineList`'s answer. */
data class DeadlineListWords(
    /** `DEADLINE_LIST_COPY`. */
    val copy: Map<String, String>,
    /** `DEADLINE_GROUPINGS` and `DEADLINE_SORTS`: key to label, in order; the first is the one the list opens with. */
    val groupings: List<Pair<String, String>>,
    val sorts: List<Pair<String, String>>,
    /** `DEADLINE_NO_FILTERS`: the filters as they open and as Clear filters leaves them. */
    val noFilters: DeadlineListChoices,
)

/**
 * `deadlineList(input)`: `{ tabs, summary, tradeOptions, tradeValue, locationOptions, responsibleOptions, responsibleValue,
 * filtersActive, groups, timeline, empty }`. `tradeOptions` has each trade once whatever its capitals and `tradeValue` is the
 * chosen one as it is spelled there (1.187.0). [items] are the deadlines this person sees (`scopedDeadlines`) in any
 * order, never sorted here: the list puts them in its own. [canManage]: whether they may add and change them. Null: no answer.
 */
suspend fun RulebookEngine.deadlineList(
    items: List<JsonObject>,
    choices: DeadlineListChoices,
    canManage: Boolean,
    contextKind: String,
    roster: List<JsonObject>,
    nowMs: Long,
    timeZone: String,
): JsonObject? =
    call("deadlineList", JsonArray(listOf(JsonObject(mapOf(
        "items" to JsonArray(items),
        "tab" to str(choices.tab),
        "search" to JsonPrimitive(choices.search),
        "trade" to str(choices.trade),
        "location" to str(choices.location),
        "responsible" to str(choices.responsible),
        "criticalOnly" to JsonPrimitive(choices.criticalOnly),
        "grouping" to str(choices.grouping),
        "sort" to str(choices.sort),
        "canManage" to JsonPrimitive(canManage),
        "contextKind" to JsonPrimitive(contextKind),
        "roster" to JsonArray(roster),
        "nowMs" to JsonPrimitive(nowMs),
        "timeZone" to JsonPrimitive(timeZone),
    ))))).valueOrNull() as? JsonObject

/**
 * `deadlineFormTrades(current)` (1.187.0): the trades the New / Edit deadline form offers: "General", then the trades staff
 * are given; [current], the deadline's own, first when it is spelled like none of them, so saving something else never
 * changes it. Null for a new one. iOS: a list of its own in Swift (`DLScreens`). Null: no answer.
 */
suspend fun RulebookEngine.deadlineFormTrades(current: String?): List<String>? =
    (call("deadlineFormTrades", JsonArray(listOf(str(current)))).valueOrNull() as? JsonArray)?.map { it.asText() ?: return null }?.takeIf { it.isNotEmpty() }

/** The list screen's words and choices in one trip. Null when any is missing. */
suspend fun RulebookEngine.deadlineListWords(): DeadlineListWords? {
    val none = JsonArray(emptyList())
    val (copy, none1) = batch(listOf(RuleCall("DEADLINE_LIST_COPY", none, constant = true), RuleCall("DEADLINE_NO_FILTERS", none, constant = true)))
    val words = (copy.valueOrNull() as? JsonObject)?.mapValues { (_, v) -> v.asText() ?: return null } ?: return null
    val off = none1.valueOrNull() as? JsonObject ?: return null
    return DeadlineListWords(
        copy = words,
        groupings = keyLabelList("DEADLINE_GROUPINGS")?.takeIf { it.isNotEmpty() } ?: return null,
        sorts = keyLabelList("DEADLINE_SORTS")?.takeIf { it.isNotEmpty() } ?: return null,
        noFilters = DeadlineListChoices(
            search = off["search"].asText() ?: return null,
            trade = off["trade"].asText() ?: return null,
            location = off["location"].asText() ?: return null,
            responsible = off["responsible"].asText() ?: return null,
            criticalOnly = (off["criticalOnly"] as? JsonPrimitive)?.booleanOrNull ?: return null,
        ),
    )
}

private fun str(value: String?): JsonElement = value?.let(::JsonPrimitive) ?: JsonNull

private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content
