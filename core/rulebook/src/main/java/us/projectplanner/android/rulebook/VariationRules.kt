package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

// Variations (RULEBOOK §22; web `lib/canonical/variations.ts`, `operationsDocuments.ts`). iOS: the
// `CanonicalBusinessEngine` wrappers of the same names (`Rulebook+Variations.swift`, `Rulebook+OperationsDocuments.swift`,
// `VariationStore`). Kotlin only passes inputs and returns answers.

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.objects(): List<JsonObject>? = (this as? JsonArray)?.map { it as? JsonObject ?: return null }

private fun JsonElement?.textOrNull(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.boolOrNull(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

private fun JsonElement?.numberOrNull(): Double? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull

/** Many calls of one function, in order, in trips of [READ_EACH_PER_TRIP] ([batchInTrips]); null when any answer is missing. */
private suspend fun RulebookEngine.each(function: String, calls: List<JsonArray>): List<JsonElement>? {
    if (calls.isEmpty()) return emptyList()
    val answers = batchInTrips(calls.map { RuleCall(function, it) })
    if (answers.size != calls.size) return null
    return answers.map { it.valueOrNull() ?: return null }
}

/** `parseVariationDocument(id, data)` over many documents (a rejected one is left out). iOS: `parseVariationDocument`. */
suspend fun RulebookEngine.parseVariationDocuments(documents: List<StoredDocument>): List<JsonObject>? =
    readEach("parseVariationDocument", documents)

/** `parseVariationLogDocument(parentId, data)`: the variations of a job's `settings/variations_{id}` copy. iOS: same name. */
suspend fun RulebookEngine.parseVariationLogDocument(parentId: String, data: JsonObject?): List<JsonObject>? =
    call("parseVariationLogDocument", args(JsonPrimitive(parentId), data ?: JsonNull)).valueOrNull().objects()

/**
 * `mergeVariationSources(collection, fallback, itemDocs)`: one row per variation id, the newest copy. iOS:
 * `mergeVariationSources` (`FirebaseBackend+Variations.swift`).
 */
suspend fun RulebookEngine.mergeVariationSources(collection: List<JsonObject>, fallback: List<JsonObject>, itemDocs: List<JsonObject>): List<JsonObject>? =
    call("mergeVariationSources", args(JsonArray(collection), JsonArray(fallback), JsonArray(itemDocs))).valueOrNull().objects()

/** `parseVariationTrackerDocument(parentId, data)`: the job's tracker (on unless stored off). iOS: same name. */
suspend fun RulebookEngine.parseVariationTrackerDocument(parentId: String, data: JsonObject?): JsonObject? =
    call("parseVariationTrackerDocument", args(JsonPrimitive(parentId), data ?: JsonNull)).valueOrNull() as? JsonObject

/** `variationTrackerOrder(rows)`: the ids of the variations not removed, in the tracker's order. iOS: same name. */
suspend fun RulebookEngine.variationTrackerOrder(rows: List<JsonObject>): List<String>? =
    (call("variationTrackerOrder", args(JsonArray(rows))).valueOrNull() as? JsonArray)?.map { it.textOrNull() ?: return null }

/** `variationListTotals(rows)`: `{ count, labourHours, costTotal, customCount, subcontractorCount, … }`. iOS: same name. */
suspend fun RulebookEngine.variationListTotals(rows: List<JsonObject>): JsonObject? =
    call("variationListTotals", args(JsonArray(rows))).valueOrNull() as? JsonObject

/** `openVariationCount(rows)`: not deleted and status `open`. iOS: `CanonicalBusinessEngine.openVariationCount`. */
suspend fun RulebookEngine.openVariationCount(rows: List<JsonObject>): Int? =
    call("openVariationCount", args(JsonArray(rows))).valueOrNull().numberOrNull()?.toInt()

/** `variationTotals(row)` for many rows in trips of [READ_EACH_PER_TRIP]. iOS: `variationTotals`. */
suspend fun RulebookEngine.variationTotalsEach(rows: List<JsonObject>): List<JsonObject>? =
    each("variationTotals", rows.map { args(it) })?.map { it as? JsonObject ?: return null }

/** `variationPreviousNumbers(row)` for many rows ("was VO-003"). iOS: `variationPreviousNumbers`. */
suspend fun RulebookEngine.variationPreviousNumbersEach(rows: List<JsonObject>): List<List<String>>? =
    each("variationPreviousNumbers", rows.map { args(it) })?.map { list -> (list as? JsonArray)?.map { it.textOrNull() ?: return null } ?: return null }

/** `variationDateText(ms, timeZone)` for many moments ("1 Dec 2026", organisation zone). iOS: `variationDateText`. */
suspend fun RulebookEngine.variationDateTextEach(moments: List<Double?>, timeZone: String): List<String>? =
    each("variationDateText", moments.map { args(it?.let(::JsonPrimitive) ?: JsonNull, JsonPrimitive(timeZone)) })?.map { it.textOrNull() ?: return null }

/** `variationLabourText(line)` for many labour lines ("2 × 4h = 8h"). iOS: `variationLabourText`. */
suspend fun RulebookEngine.variationLabourTextEach(lines: List<JsonObject>): List<String>? =
    each("variationLabourText", lines.map { args(it) })?.map { it.textOrNull() ?: return null }

/** `variationLineTotal(line)` for many custom / subcontractor lines. iOS: `variationLineTotal`. */
suspend fun RulebookEngine.variationLineTotalEach(lines: List<JsonObject>): List<Double>? =
    each("variationLineTotal", lines.map { args(it) })?.map { it.numberOrNull() ?: return null }

// `canSeeVariations(role)` lives in JobDetailRules.kt (the job page's Variations tile uses the same wrapper).

/** `canSeeVariationCosts(role)`. iOS: same name. */
suspend fun RulebookEngine.canSeeVariationCosts(role: JsonObject): Boolean? =
    call("canSeeVariationCosts", args(role)).valueOrNull().boolOrNull()

/** `canViewRemovedEvidence(role)`: admins and super admins outside operative mode. iOS: same name. */
suspend fun RulebookEngine.canViewRemovedEvidence(role: JsonObject): Boolean? =
    call("canViewRemovedEvidence", args(role)).valueOrNull().boolOrNull()

/** `removedEvidenceHeading(count)`: "Removed evidence (n)". iOS: same name. */
suspend fun RulebookEngine.removedEvidenceHeading(count: Int): String? =
    call("removedEvidenceHeading", args(JsonPrimitive(count)), memo = true).valueOrNull().textOrNull()

/**
 * `formatMoney(amount, currencyCode, { decimals: 2 })` for many amounts. iOS: `OrgMoney.format`. Named for this page so
 * it does not clash with another page's single `formatMoney` wrapper; both call the same rulebook function.
 */
suspend fun RulebookEngine.formatMoneyEach(amounts: List<Double>, currencyCode: String): List<String>? =
    each("formatMoney", amounts.map { args(JsonPrimitive(it), JsonPrimitive(currencyCode), JsonObject(mapOf("decimals" to JsonPrimitive(2)))) })
        ?.map { it.textOrNull() ?: return null }

/**
 * `safeExternalUrl(url)` for many links: the https link a file may be opened with, or null (refused or blank). iOS:
 * `CanonicalBusinessEngine.safeExternalURL`. Null for the whole list when the engine had no answer.
 */
suspend fun RulebookEngine.safeExternalUrls(urls: List<String?>): List<String?>? {
    if (urls.isEmpty()) return emptyList()
    return batchInTrips(urls.map { RuleCall("safeExternalUrl", args(it?.let(::JsonPrimitive) ?: JsonNull)) })
        .map { answer -> (answer as? RuleAnswer.Value ?: return null).json.textOrNull() }
}

// MARK: - Workbook (RULEBOOK §22; iOS `Rulebook+Variations.swift` "Workbook", `VariationWorkbookBuilder.swift`)

/** One cell of the variations workbook: a number, a text or empty. iOS: `RulebookVariationExportCell`. */
sealed interface VariationExportCell {
    data class Number(val value: Double) : VariationExportCell
    data class Text(val value: String) : VariationExportCell
    data object Empty : VariationExportCell

    companion object {
        /** As iOS reads a cell: a JSON number is a number, a non-empty string is text, anything else (null, "", true) is empty. */
        fun of(value: JsonElement?): VariationExportCell {
            val primitive = value as? JsonPrimitive ?: return Empty
            if (primitive is JsonNull) return Empty
            if (primitive.isString) return if (primitive.content.isEmpty()) Empty else Text(primitive.content)
            if (primitive.booleanOrNull != null) return Empty
            return primitive.doubleOrNull?.let(::Number) ?: Empty
        }
    }
}

/** A workbook column: the rulebook's key and heading (`VARIATION_EXPORT_SUMMARY_COLUMNS` / `VARIATION_EXPORT_LINE_COLUMNS`). */
data class VariationExportColumn(val key: String, val label: String)

/**
 * `variationExportRows(...)`: the columns and the rows of both sheets, keyed by column key, with `VARIATION_EXPORT_COST_KEYS`
 * (the money columns). iOS: `RulebookVariationExport`.
 */
data class VariationExport(
    val currency: String,
    val includeCost: Boolean,
    val summaryColumns: List<VariationExportColumn>,
    val lineColumns: List<VariationExportColumn>,
    val summaryRows: List<Map<String, VariationExportCell>>,
    val summaryTotals: Map<String, VariationExportCell>,
    val lineRows: List<Map<String, VariationExportCell>>,
    /** `VARIATION_EXPORT_COST_KEYS`: drawn in the currency, and left out when [includeCost] is false. */
    val costKeys: Set<String>,
)

/**
 * `variationExportRows(variations, { timeZone, currency, includeCost })` with `VARIATION_EXPORT_COST_KEYS`, in one trip.
 * [variations] are the rows as the readers give them (removed ones are left out by the rule). Null when the engine had
 * no answer for either, or the answer is not the expected shape. iOS: `CanonicalBusinessEngine.variationExportRows`.
 */
suspend fun RulebookEngine.variationExportRows(variations: List<JsonObject>, timeZone: String, currency: String, includeCost: Boolean): VariationExport? {
    val options = JsonObject(mapOf("timeZone" to JsonPrimitive(timeZone), "currency" to JsonPrimitive(currency), "includeCost" to JsonPrimitive(includeCost)))
    val answers = batch(
        listOf(
            RuleCall("variationExportRows", args(JsonArray(variations), options)),
            RuleCall("VARIATION_EXPORT_COST_KEYS", JsonArray(emptyList()), constant = true),
        ),
    )
    val result = answers[0].valueOrNull() as? JsonObject ?: return null
    val costKeys = (answers[1].valueOrNull() as? JsonArray)?.map { it.textOrNull() ?: return null } ?: return null
    fun columns(name: String): List<VariationExportColumn>? = result[name].objects()?.map { row ->
        val key = row["key"].textOrNull() ?: return null
        VariationExportColumn(key, row["label"].textOrNull() ?: key)
    }
    fun cells(row: JsonObject): Map<String, VariationExportCell> = row.mapValues { (_, value) -> VariationExportCell.of(value) }
    return VariationExport(
        currency = result["currency"].textOrNull() ?: currency,
        includeCost = result["includeCost"].boolOrNull() ?: includeCost,
        summaryColumns = columns("summaryColumns") ?: return null,
        lineColumns = columns("lineColumns") ?: return null,
        summaryRows = result["summaryRows"].objects()?.map(::cells) ?: return null,
        summaryTotals = (result["summaryTotals"] as? JsonObject)?.let(::cells) ?: return null,
        lineRows = result["lineRows"].objects()?.map(::cells) ?: return null,
        costKeys = costKeys.toSet(),
    )
}

/** `variationExportFileName(jobNumber)`: "{job number}-variations.xlsx". iOS: `CanonicalBusinessEngine.variationExportFileName`. */
suspend fun RulebookEngine.variationExportFileName(jobNumber: String): String? =
    call("variationExportFileName", args(JsonPrimitive(jobNumber)), memo = true).valueOrNull().textOrNull()

/** `currencySymbol(currencyCode)`: "£" for GBP. iOS: `OrgMoney.symbol(currencyCode:)` (`RulebookFoundation.swift`). */
suspend fun RulebookEngine.currencySymbol(currencyCode: String): String? =
    call("currencySymbol", args(JsonPrimitive(currencyCode)), memo = true).valueOrNull().textOrNull()

// MARK: - Tracker (RULEBOOK §22 "Tracker order and numbers"; iOS `VariationTrackerView`, `Rulebook+Variations.swift`)

/**
 * `isJobManager(viewer, job, managers)`: the viewer is one of the job's managers (any of their ids, or a `managers` row on
 * their email). [managers] are `{ id, email }` rows of the `managers` catalogue. iOS: `CanonicalBusinessEngine.isJobManager`.
 */
suspend fun RulebookEngine.isJobManager(viewer: JsonObject, job: JsonObject, managers: List<JsonObject>): Boolean? =
    call("isJobManager", args(viewer, job, JsonArray(managers))).valueOrNull().boolOrNull()

/**
 * `canRenumberVariations(role, { managesJob })`: who changes the tracker's order and unlocks it (admins and super admins;
 * a manager of this job; never in operative mode). iOS: `CanonicalBusinessEngine.canRenumberVariations`
 * (`UserStore.canRenumberVariations(on:)`).
 */
suspend fun RulebookEngine.canRenumberVariations(role: JsonObject, managesJob: Boolean): Boolean? =
    call("canRenumberVariations", args(role, JsonObject(mapOf("managesJob" to JsonPrimitive(managesJob))))).valueOrNull().boolOrNull()

/** One row of `variationRenumberPlan`: the tracker's place ([sequence]) and number ([to]) of a variation. iOS: `RulebookVariationPlanRow`. */
data class VariationPlanRow(val id: String, val from: String, val to: String, val changed: Boolean, val pinned: Boolean, val sequence: Int)

/** `variationRenumberPlan`'s answer: every live row in its place, those that change, and why the order is refused (null: it is not). */
data class VariationRenumberPlan(val rows: List<VariationPlanRow>, val changes: List<VariationPlanRow>, val refused: String?)

/**
 * `variationRenumberPlan({ rows, order, prefix, padding, orderLocked })`: the tracker's rows and numbers for a new
 * [order] of the Open variations (empty: the stored order), pinned (Submitted and Closed) rows in their places. [rows]
 * are every stored variation as [variationRenumberInput] gives them, removed ones included (their numbers stay reserved).
 * The preview while an order is not saved and the save itself use this same plan. iOS:
 * `CanonicalBusinessEngine.variationRenumberPlan` (`VariationTrackerView.planRows`) and `variationRenumberPlanChanges`
 * (`FirebaseBackend.applyVariationOrder`).
 */
suspend fun RulebookEngine.variationRenumberPlan(
    rows: List<JsonObject>,
    prefix: String?,
    padding: Int?,
    orderLocked: Boolean,
    order: List<String> = emptyList(),
): VariationRenumberPlan? {
    val input = JsonObject(
        mapOf(
            "rows" to JsonArray(rows),
            "order" to JsonArray(order.map(::JsonPrimitive)),
            "prefix" to (prefix?.let(::JsonPrimitive) ?: JsonNull),
            "padding" to (padding?.let(::JsonPrimitive) ?: JsonNull),
            "orderLocked" to JsonPrimitive(orderLocked),
        ),
    )
    val plan = call("variationRenumberPlan", args(input)).valueOrNull() as? JsonObject ?: return null
    fun rowsOf(name: String): List<VariationPlanRow>? = plan[name].objects()?.map { row ->
        VariationPlanRow(
            id = row["id"].textOrNull() ?: return null,
            from = row["from"].textOrNull() ?: return null,
            to = row["to"].textOrNull() ?: return null,
            changed = row["changed"].boolOrNull() ?: return null,
            pinned = row["pinned"].boolOrNull() ?: return null,
            sequence = row["sequence"].numberOrNull()?.toInt() ?: return null,
        )
    }
    return VariationRenumberPlan(rowsOf("rows") ?: return null, rowsOf("changes") ?: return null, plan["refused"].textOrNull()?.takeIf { it.isNotEmpty() })
}

/**
 * `variationPinnedMoveText(row, { mayReopen })` for many rows: "VO-003 is submitted and locked. Submitted and closed
 * variations keep their numbers. They cannot be moved." then the reopen help: with [mayReopen] true how to reopen it
 * (`VARIATION_REOPEN_TO_MOVE_TEXT`), false who can (`VARIATION_REOPEN_ASK_TEXT`). iOS:
 * `CanonicalBusinessEngine.variationPinnedMoveText` (`VariationTrackerView.showPinned`, `mayReopen: canEditVariation`).
 */
suspend fun RulebookEngine.variationPinnedMoveTextEach(rows: List<JsonObject>, mayReopen: Boolean): List<String>? =
    each("variationPinnedMoveText", rows.map { args(it, JsonObject(mapOf("mayReopen" to JsonPrimitive(mayReopen)))) })
        ?.map { it.textOrNull() ?: return null }

/**
 * `variationTrackerWriteFields(stored, { kind: 'unlockOrder' })`: the `{ set, remove }` that clears the tracker's order
 * lock, read from the stored tracker document [stored]. [Answered.value] null: nothing to write (no tracker document,
 * or not locked). Null: no answer. iOS: `CanonicalBusinessEngine.variationTrackerUnlockOrderFields`
 * (`FirebaseBackend.runVariationTrackerUnlock`).
 */
suspend fun RulebookEngine.variationTrackerUnlockOrderFields(stored: JsonObject?): Answered<JsonObject>? {
    val action = JsonObject(mapOf("kind" to JsonPrimitive("unlockOrder")))
    return when (val answer = call("variationTrackerWriteFields", args(stored ?: JsonNull, action)).valueOrNull()) {
        null -> null
        JsonNull -> Answered(null)
        else -> (answer as? JsonObject)?.let { Answered(it) }
    }
}

/** The tracker's words (iOS `CanonicalBusinessEngine` constants of the same names, `Rulebook+Variations.swift`). */
object VariationTrackerText {
    const val ORDER_LOCKED_MESSAGE = "VARIATION_ORDER_LOCKED_MESSAGE"
    const val UNLOCK_ORDER_BUTTON_LABEL = "VARIATION_UNLOCK_ORDER_BUTTON_LABEL"
    const val ORDER_UNLOCKED_MESSAGE = "VARIATION_ORDER_UNLOCKED_MESSAGE"
    const val NUMBER_NOTE = "VARIATION_TRACKER_NUMBER_NOTE"
}
