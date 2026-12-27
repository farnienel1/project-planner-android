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

/**
 * `variationParentIdForms(jobId)` (§1 "Job keys"): the job ids a variation may be stored under, the job's own first, then
 * the capital form older iPhone builds wrote (a derived one for an id that is not a UUID). iOS: `variationParentIdForms`
 * (`FirebaseBackend+Variations.swift`). Never empty: null when there is no answer.
 */
suspend fun RulebookEngine.variationParentIdForms(jobId: String): List<String>? =
    (call("variationParentIdForms", args(JsonPrimitive(jobId)), memo = true).valueOrNull() as? JsonArray)
        ?.map { it.textOrNull() ?: return null }?.takeIf { it.isNotEmpty() }

/**
 * `parseVariationDocument(id, data)` over many documents (a rejected one is left out). iOS: `parseVariationDocument`.
 * Null when it fails on one ([readEach]): the list's totals (hours, cost), the Excel file and a new number are made from
 * every variation stored.
 */
suspend fun RulebookEngine.parseVariationDocuments(documents: List<StoredDocument>): List<JsonObject>? =
    readEach("parseVariationDocument", documents)

/** `parseVariationLogDocument(parentId, data)`: the variations of a job's `settings/variations_{id}` copy. iOS: same name. */
suspend fun RulebookEngine.parseVariationLogDocument(parentId: String, data: JsonObject?): List<JsonObject>? =
    call("parseVariationLogDocument", args(JsonPrimitive(parentId), data ?: JsonNull)).valueOrNull().objects()

/**
 * `variationLogItems(parentId, data)`: the entries of a job's `settings/variations_{id}` log as stored, each with its id
 * (the stored one, else the rulebook's, never random). iOS: same name (`FirebaseBackend+Variations.swift`).
 */
suspend fun RulebookEngine.variationLogItems(parentId: String, data: JsonObject?): List<StoredDocument>? =
    call("variationLogItems", args(JsonPrimitive(parentId), data ?: JsonNull)).valueOrNull().objects()
        ?.map { StoredDocument(it["id"].textOrNull() ?: return null, it["row"] as? JsonObject ?: return null) }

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

/**
 * The words around the rows of the variations workbook: `variationWorkbookText` with the two sheets' names and the logo's
 * label from `VARIATION_WORKBOOK_TEXT`. [header] is label then value, in order.
 */
data class VariationWorkbookText(
    val summarySheet: String,
    val linesSheet: String,
    val logo: String,
    val summaryTitle: String,
    val header: List<Pair<String, String>>,
    /** "Totals (4)". */
    val totalsLabel: String,
    val linesTitle: String,
    val linesSubtitle: String,
)

/**
 * `variationWorkbookText({ companyName, jobNumber, jobName, generatedAtMs, generatedBy, timeZone, count })`: "Generated"
 * is the day and time in the organisation's zone. [count] is `summaryTotals.count`. Null when any part is missing. iOS
 * `VariationWorkbookBuilder` (Swift).
 */
suspend fun RulebookEngine.variationWorkbookText(
    companyName: String, jobNumber: String, jobName: String, generatedAtMs: Long, generatedBy: String, timeZone: String, count: Double,
): VariationWorkbookText? {
    val fixed = constant("VARIATION_WORKBOOK_TEXT").valueOrNull() as? JsonObject ?: return null
    val input = JsonObject(
        mapOf(
            "companyName" to JsonPrimitive(companyName), "jobNumber" to JsonPrimitive(jobNumber), "jobName" to JsonPrimitive(jobName),
            "generatedAtMs" to JsonPrimitive(generatedAtMs), "generatedBy" to JsonPrimitive(generatedBy), "timeZone" to JsonPrimitive(timeZone),
            "count" to JsonPrimitive(count),
        ),
    )
    val text = call("variationWorkbookText", args(input)).valueOrNull() as? JsonObject ?: return null
    return VariationWorkbookText(
        fixed.text("summarySheet") ?: return null, fixed.text("linesSheet") ?: return null, fixed.text("logo") ?: return null,
        text.text("summaryTitle") ?: return null,
        (text["header"] as? JsonArray)?.map { line -> (line as? JsonObject)?.let { (it.text("label") ?: return null) to (it.text("value") ?: return null) } ?: return null } ?: return null,
        text.text("totalsLabel") ?: return null, text.text("linesTitle") ?: return null, text.text("linesSubtitle") ?: return null,
    )
}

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

/** [isJobManager] for each of [jobs], in order, in trips sized by the managers each call carries; null when any had no answer. */
suspend fun RulebookEngine.isJobManagerEach(viewer: JsonObject, jobs: List<JsonObject>, managers: List<JsonObject>): List<Boolean>? {
    val all = JsonArray(managers)
    return batchInTrips(jobs.map { RuleCall("isJobManager", args(viewer, it, all)) }, TripSize.carrying(all)).map { it.valueOrNull().boolOrNull() ?: return null }
}

/**
 * `canRenumberVariations(role, { managesJob })`: who changes the tracker's order and unlocks it (admins and super admins;
 * a manager of this job; never in operative mode). iOS: `CanonicalBusinessEngine.canRenumberVariations`
 * (`UserStore.canRenumberVariations(on:)`).
 */
suspend fun RulebookEngine.canRenumberVariations(role: JsonObject, managesJob: Boolean): Boolean? =
    call("canRenumberVariations", args(role, JsonObject(mapOf("managesJob" to JsonPrimitive(managesJob))))).valueOrNull().boolOrNull()

/** One row of `variationRenumberPlan`: the tracker's place ([sequence]) and number ([to]) of a variation. iOS: `RulebookVariationPlanRow`. */
data class VariationPlanRow(val id: String, val from: String, val to: String, val changed: Boolean, val pinned: Boolean, val sequence: Int)

/**
 * `variationRenumberPlan`'s answer: every variation not removed ([rows]), the ones whose number or place changes
 * ([changes]), and why nothing may be renumbered ([refused]: a pinned one would move, or the tracker's order is locked,
 * which is said even when no new order was given). Only a save reads [refused]; a page shows the [rows].
 */
data class VariationRenumberPlan(val rows: List<VariationPlanRow>, val changes: List<VariationPlanRow>, val refused: String?)

/**
 * `variationRenumberPlan({ rows, order, prefix, padding, orderLocked })`: the tracker's rows with their numbers, pinned
 * (Submitted and Closed) rows in their places and the open ones in [order]; with no [order], the stored one. [rows] are
 * every stored variation, removed ones included (their numbers stay reserved). iOS:
 * `CanonicalBusinessEngine.variationRenumberPlan` (`VariationTrackerView.planRows`), `variationRenumberPlanChanges` (the save).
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
    return VariationRenumberPlan(planRows(plan["rows"]) ?: return null, planRows(plan["changes"]) ?: return null, plan["refused"].textOrNull())
}

private fun planRows(answer: JsonElement?): List<VariationPlanRow>? = answer.objects()?.map { row ->
    VariationPlanRow(
        id = row["id"].textOrNull() ?: return null,
        from = row["from"].textOrNull() ?: return null,
        to = row["to"].textOrNull() ?: return null,
        changed = row["changed"].boolOrNull() ?: return null,
        pinned = row["pinned"].boolOrNull() ?: return null,
        sequence = row["sequence"].numberOrNull()?.toInt() ?: return null,
    )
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
 * `variationRenumberConflict(base, live)`: the variations changed between the ones the screen showed ([base]) and the
 * stored ones ([live]). iOS: same name.
 */
suspend fun RulebookEngine.variationRenumberConflict(base: List<JsonObject>, live: List<JsonObject>): Boolean? =
    call("variationRenumberConflict", args(JsonArray(base), JsonArray(live))).valueOrNull().boolOrNull()

/**
 * `variationStaleNumberLocks(rows)`: the ids of Open variations that still store `voNumberLocked: true`; each is cleared
 * on its own before a number changes, because the security rules read the stored lock. iOS: same name.
 */
suspend fun RulebookEngine.variationStaleNumberLocks(rows: List<JsonObject>): List<String>? =
    (call("variationStaleNumberLocks", args(JsonArray(rows))).valueOrNull() as? JsonArray)?.map { it.textOrNull() ?: return null }

/**
 * `variationRenumberMissingRefusal(changes, storedIds)`: why a new order is refused when one it changes has no
 * `variations/{id}` document; [Answered.value] null when they all have one. iOS: same name.
 */
suspend fun RulebookEngine.variationRenumberMissingRefusal(changes: List<VariationPlanRow>, storedIds: List<String>): Answered<String>? {
    val rows = changes.map { JsonObject(mapOf("id" to JsonPrimitive(it.id), "from" to JsonPrimitive(it.from))) }
    return when (val answer = call("variationRenumberMissingRefusal", args(JsonArray(rows), JsonArray(storedIds.map(::JsonPrimitive)))).valueOrNull()) {
        null -> null
        JsonNull -> Answered(null)
        else -> answer.textOrNull()?.let { Answered(it) }
    }
}

/**
 * `variationRenumberWriteFields({ stored, to, sequence, at, byUid })`: the `set` that gives a stored variation its new
 * number and place, with one `numberHistory` entry. [at] is written as given. [Answered.value] null: nothing changes.
 * iOS: same name.
 */
suspend fun RulebookEngine.variationRenumberWriteFields(stored: JsonObject, to: String, sequence: Int, at: JsonElement, byUid: String): Answered<JsonObject>? {
    val input = JsonObject(mapOf("stored" to stored, "to" to JsonPrimitive(to), "sequence" to JsonPrimitive(sequence), "at" to at, "byUid" to JsonPrimitive(byUid)))
    return when (val answer = call("variationRenumberWriteFields", args(input)).valueOrNull()) {
        null -> null
        JsonNull -> Answered(null)
        else -> ((answer as? JsonObject)?.get("set") as? JsonObject)?.let { Answered(it) }
    }
}

/** `variationRenumberSavedMessage(changed, copiesFailed)`: "Saved: VO-004 → VO-003, …", or that no number changed. iOS: same name. */
suspend fun RulebookEngine.variationRenumberSavedMessage(changed: List<Pair<String, String>>, copiesFailed: Boolean): String? {
    val rows = changed.map { (from, to) -> JsonObject(mapOf("from" to JsonPrimitive(from), "to" to JsonPrimitive(to))) }
    return call("variationRenumberSavedMessage", args(JsonArray(rows), JsonPrimitive(copiesFailed))).valueOrNull().textOrNull()
}

/** `variationRenumberFailedMessage(reason)`: "Nothing was renumbered: {reason}". iOS: same name. */
suspend fun RulebookEngine.variationRenumberFailedMessage(reason: String): String? =
    call("variationRenumberFailedMessage", args(JsonPrimitive(reason))).valueOrNull().textOrNull()

/** `variationReopenedMessage(voNumber)`: after Reopen on a pinned variation. iOS: same name. */
suspend fun RulebookEngine.variationReopenedMessage(voNumber: String): String? =
    call("variationReopenedMessage", args(JsonPrimitive(voNumber))).valueOrNull().textOrNull()

/** `variationNumberChangeChoice`'s answer. iOS: `RulebookVariationNumberChange`. */
sealed interface VariationNumberChange {
    /** [number] is what will be written; [question] must be answered yes first, null when there is none. */
    data class Allowed(val number: String, val question: String?) : VariationNumberChange
    data class Refused(val message: String) : VariationNumberChange
}

/**
 * `variationNumberChangeChoice({ typed, variationId, variations, tracker, role, managesJob })`: whether [typed] may be
 * the number of an open variation. It reads the typed number itself (`normalizeVariationNumberInput`) and asks
 * `canRenumberVariations`. [variations] are every variation of the job, removed ones included. iOS: same name.
 */
suspend fun RulebookEngine.variationNumberChangeChoice(
    typed: String,
    variationId: String,
    variations: List<JsonObject>,
    prefix: String,
    padding: Int,
    orderLocked: Boolean,
    role: JsonObject,
    managesJob: Boolean,
): VariationNumberChange? {
    val input = JsonObject(
        mapOf(
            "typed" to JsonPrimitive(typed),
            "variationId" to JsonPrimitive(variationId),
            "variations" to JsonArray(variations),
            "tracker" to JsonObject(mapOf("prefix" to JsonPrimitive(prefix), "padding" to JsonPrimitive(padding), "orderLocked" to JsonPrimitive(orderLocked))),
            "role" to role,
            "managesJob" to JsonPrimitive(managesJob),
        ),
    )
    val answer = call("variationNumberChangeChoice", args(input)).valueOrNull() as? JsonObject ?: return null
    return when (answer["ok"].boolOrNull()) {
        true -> VariationNumberChange.Allowed(answer["number"].textOrNull() ?: return null, answer["needsConfirm"].textOrNull()?.ifEmpty { null })
        false -> VariationNumberChange.Refused(answer["message"].textOrNull() ?: return null)
        null -> null
    }
}

/** `variationNumberChangeWriteFields`' answer: [set] on the variation; [clearStaleLockFirst] a stored number lock is cleared on its own first. */
data class VariationNumberWrite(val set: JsonObject, val clearStaleLockFirst: Boolean)

/**
 * `variationNumberChangeWriteFields({ stored, variationId, variations, tracker, number, at, byUid, platform })`: the number,
 * its history, the place it belongs and the stamps. [at] is written as given. [Answered.value] null: Submitted, Closed or
 * unchanged. iOS: same name.
 */
suspend fun RulebookEngine.variationNumberChangeWriteFields(
    stored: JsonObject,
    variationId: String,
    context: VariationNumberChangeContext,
    number: String,
    at: JsonElement,
    byUid: String,
): Answered<VariationNumberWrite>? {
    val input = JsonObject(
        mapOf(
            "stored" to stored,
            "variationId" to JsonPrimitive(variationId),
            "variations" to JsonArray(context.variations),
            "tracker" to context.tracker,
            "number" to JsonPrimitive(number),
            "at" to at,
            "byUid" to JsonPrimitive(byUid),
            "platform" to JsonPrimitive("android"),
        ),
    )
    return when (val answer = call("variationNumberChangeWriteFields", args(input)).valueOrNull()) {
        null -> null
        JsonNull -> Answered(null)
        is JsonObject -> Answered(VariationNumberWrite(answer["set"] as? JsonObject ?: return null, answer["clearStaleLockFirst"].boolOrNull() ?: return null))
        else -> null
    }
}

/**
 * `variationNumberChangeTrackerWriteFields(stored, { parentId, parentType, actorUid, at })`: the tracker's write in the same
 * transaction as a number change, always: `{ set, remove, create }`, [Answered.value]'s `create` true for a job with no
 * tracker document. iOS: same name.
 */
suspend fun RulebookEngine.variationNumberChangeTrackerWriteFields(stored: JsonObject?, parentId: String, parentType: String, actorUid: String, at: JsonElement): JsonObject? {
    val input = JsonObject(mapOf("parentId" to JsonPrimitive(parentId), "parentType" to JsonPrimitive(parentType), "actorUid" to JsonPrimitive(actorUid), "at" to at))
    return call("variationNumberChangeTrackerWriteFields", args(stored ?: JsonNull, input)).valueOrNull() as? JsonObject
}

/**
 * `variationTrackerWriteFields(stored, { kind: 'renumbered' })`: the tracker's stamp of a new order (its version goes up).
 * iOS: `CanonicalBusinessEngine.variationTrackerRenumberedFields`.
 */
suspend fun RulebookEngine.variationTrackerRenumberedFields(stored: JsonObject): Answered<JsonObject>? = trackerAction(stored, "renumbered")

/**
 * `variationTrackerWriteFields(stored, { kind: 'unlockOrder' })`: the `{ set, remove }` that clears the tracker's order
 * lock, read from the stored tracker document [stored]. [Answered.value] null: nothing to write (no tracker document,
 * or not locked). Null: no answer. iOS: `CanonicalBusinessEngine.variationTrackerUnlockOrderFields`
 * (`FirebaseBackend.runVariationTrackerUnlock`).
 */
suspend fun RulebookEngine.variationTrackerUnlockOrderFields(stored: JsonObject?): Answered<JsonObject>? = trackerAction(stored, "unlockOrder")

private suspend fun RulebookEngine.trackerAction(stored: JsonObject?, kind: String): Answered<JsonObject>? {
    val action = JsonObject(mapOf("kind" to JsonPrimitive(kind)))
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
    const val STALE_MESSAGE = "VARIATION_RENUMBER_STALE_MESSAGE"
    const val PINNED_MESSAGE = "VARIATION_PINNED_MESSAGE"
    const val REOPEN_BUTTON_LABEL = "VARIATION_REOPEN_BUTTON_LABEL"
    const val CHANGE_NUMBER_BUTTON_LABEL = "VARIATION_NUMBER_CHANGE_BUTTON_LABEL"
    const val USE_AGAIN_BUTTON_LABEL = "VARIATION_NUMBER_REUSE_CONFIRM_BUTTON_LABEL"
    const val NUMBER_NOT_FOUND_MESSAGE = "VARIATION_NUMBER_CHANGE_NOT_FOUND_MESSAGE"

    /** A save went through, but not into every settings copy ([variationRenumberSavedMessage] adds it to its own words). */
    const val COPIES_FAILED_TEXT = "VARIATION_RENUMBER_COPIES_FAILED_TEXT"
}
