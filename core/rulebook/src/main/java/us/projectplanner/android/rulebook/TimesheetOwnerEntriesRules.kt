package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

// The person's own price work, expenses and late extras on their timesheet, and how a line manager's changes show on it
// (parity A65, RULEBOOK §8; web `lib/canonical/timesheetEntryDraft.ts` (P492), `timesheetOwnerSign.ts`,
// `timesheetEntryEvidence.ts`, `timesheetSnapshot.ts`, `timesheetLateExtras.ts`, `timesheetManagerChanges.ts` (P494)).
// Kotlin only passes inputs and returns answers; null means the engine had no answer.

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun options(vararg pairs: Pair<String, JsonElement>) = JsonObject(mapOf(*pairs))

private fun JsonElement?.asString(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.asNumber(): Double? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull

private fun JsonElement?.asFlag(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

private fun JsonElement?.strings(): List<String>? = (this as? JsonArray)?.map { it.asString() ?: return null }

private fun JsonElement?.optionalText(): Answered<String>? = when (this) {
    null -> null
    JsonNull -> Answered(null)
    else -> asString()?.let { Answered(it) }
}

// MARK: - What the person may do

/** Whether the person may change this part of their sheet; [message] says why not (null when the rule says nothing). */
data class TimesheetEntryPermission(val allowed: Boolean, val message: String?)

private fun JsonElement?.permission(): TimesheetEntryPermission? {
    val row = this as? JsonObject ?: return null
    val message = row["message"].optionalText() ?: return null
    return TimesheetEntryPermission(row["allowed"].asFlag() ?: return null, message.value)
}

private suspend fun RulebookEngine.entryPermission(function: String, sheet: JsonObject, options: JsonObject): TimesheetEntryPermission? =
    call(function, args(sheet, options)).valueOrNull().permission()

/**
 * `timesheetOwnerCanAddExtras(sheet, { selfSigned })`: whether the person may add price work or expenses to their own sheet
 * (not once their line manager signed it, never on a revision). [sheet] is [timesheetLoadedSheet]'s answer. iOS:
 * `CanonicalBusinessEngine.timesheetOwnerCanAddExtras`.
 */
suspend fun RulebookEngine.timesheetOwnerCanAddExtras(sheet: JsonObject, selfSigned: Boolean): TimesheetEntryPermission? =
    entryPermission("timesheetOwnerCanAddExtras", sheet, options("selfSigned" to JsonPrimitive(selfSigned)))

/**
 * `timesheetOwnerCanAddLateExtras(sheet, { selfSigned })`: whether the person may add, change or delete late extras (once
 * the line manager signed and until the sheet is exported). iOS: `CanonicalBusinessEngine.timesheetOwnerCanAddLateExtras`.
 */
suspend fun RulebookEngine.timesheetOwnerCanAddLateExtras(sheet: JsonObject, selfSigned: Boolean): TimesheetEntryPermission? =
    entryPermission("timesheetOwnerCanAddLateExtras", sheet, options("selfSigned" to JsonPrimitive(selfSigned)))

/**
 * `canEditTimesheetEntry(sheet, { viewerIsOwner, selfSigned })`: whether the viewer may edit or delete a price work or
 * expense entry: its owner only, while they may add one. iOS: `CanonicalBusinessEngine.canEditTimesheetEntry`.
 */
suspend fun RulebookEngine.canEditTimesheetEntry(sheet: JsonObject, viewerIsOwner: Boolean, selfSigned: Boolean): TimesheetEntryPermission? =
    entryPermission("canEditTimesheetEntry", sheet, options("viewerIsOwner" to JsonPrimitive(viewerIsOwner), "selfSigned" to JsonPrimitive(selfSigned)))

/**
 * `timesheetEntryChangeWarning(sheet, { selfSigned })`: the question before a change that takes a signature off the sheet; a
 * null value when the change takes none off. iOS: `MyTimesheetView.postSignWarningMessage` (its own words; no engine
 * wrapper yet).
 */
suspend fun RulebookEngine.timesheetEntryChangeWarning(sheet: JsonObject, selfSigned: Boolean): Answered<String>? =
    call("timesheetEntryChangeWarning", args(sheet, options("selfSigned" to JsonPrimitive(selfSigned)))).valueOrNull().optionalText()

// MARK: - The change

/** `timesheetOwnerEntriesNext`'s answer: the sheet after the change, and whether a signature went with it. */
data class TimesheetOwnerEntriesNext(val sheet: JsonObject, val signatureRemoved: Boolean)

/**
 * `timesheetOwnerEntriesNext({ before, sheet, selfSigned })` (owner decision 23 Dec): the sheet after the person changed its
 * price work or expenses. On a signed sheet their signature goes (a self-signed person: every signature). iOS:
 * `MyTimesheetView.applyEntryChangeSaving(clearingSignatures:)` (its own; no engine wrapper yet).
 */
suspend fun RulebookEngine.timesheetOwnerEntriesNext(before: JsonObject, sheet: JsonObject, selfSigned: Boolean): TimesheetOwnerEntriesNext? {
    val row = call(
        "timesheetOwnerEntriesNext",
        args(options("before" to before, "sheet" to sheet, "selfSigned" to JsonPrimitive(selfSigned))),
    ).valueOrNull() as? JsonObject ?: return null
    return TimesheetOwnerEntriesNext(row["sheet"] as? JsonObject ?: return null, row["signatureRemoved"].asFlag() ?: return null)
}

/** `timesheetEntryDraft`'s answer: the entry to store, or the messages that say what is missing. */
data class TimesheetEntryDraft(
    val entry: JsonObject?,
    /** The first thing missing, in the form's order; null when [entry] is there. */
    val error: String?,
    val jobNumberError: String?,
    val amountError: String?,
    val dateError: String?,
    val endDateError: String?,
    val evidenceError: String?,
)

/**
 * `timesheetEntryDraft(input)` (P492): the Add / Edit form as typed → the entry the sheet stores, or the words under each
 * field. [input] carries `kind`, `id`, `title`, `details`, `jobNumber`, `amount` (as typed), `dateKey`, `includeEndDate`,
 * `endDateKey`, `agreedManagerName`, `evidence`, `receiptName`, `lateExtra`, `timeZone`. iOS: `TimesheetMoneyEntrySheet.save`
 * (its own; `CanonicalBusinessEngine.priceWorkJobNumberError` for the job number).
 */
suspend fun RulebookEngine.timesheetEntryDraft(input: JsonObject): TimesheetEntryDraft? {
    val row = call("timesheetEntryDraft", args(input)).valueOrNull() as? JsonObject ?: return null
    val errors = row["errors"] as? JsonObject ?: return null
    val entry = when (val e = row["entry"]) {
        is JsonObject -> e
        JsonNull -> null
        else -> return null
    }
    val error = (row["error"].optionalText() ?: return null).value
    // An entry or a reason why not: anything else is no answer.
    if ((entry == null) == (error == null)) return null
    return TimesheetEntryDraft(
        entry = entry,
        error = error,
        jobNumberError = errors["jobNumber"].asString(),
        amountError = errors["amount"].asString(),
        dateError = errors["date"].asString(),
        endDateError = errors["endDate"].asString(),
        evidenceError = errors["evidence"].asString(),
    )
}

/**
 * `timesheetEntryEvidenceToDelete({ before, after, organizationId, viewerUserId, nowMs })`: after a save that removed entries
 * or evidence, the files Storage still lets the person delete; the rest is kept. [before] / [after] carry
 * `priceWorkEntries` and `expenseEntries`. iOS: `CanonicalBusinessEngine.timesheetEntryEvidenceToDelete`.
 */
suspend fun RulebookEngine.timesheetEntryEvidenceToDelete(
    before: JsonObject, after: JsonObject, organizationId: String, viewerUserId: String, nowMs: Long,
): List<String>? =
    call(
        "timesheetEntryEvidenceToDelete",
        args(options(
            "before" to before,
            "after" to after,
            "organizationId" to JsonPrimitive(organizationId),
            "viewerUserId" to JsonPrimitive(viewerUserId),
            "nowMs" to JsonPrimitive(nowMs),
        )),
    ).valueOrNull().strings()

// MARK: - Suggestions while typing

/**
 * `agreedManagerSuggestions(query, person, roster, { organizationId })`: names offered under "Manager who agreed this" (the
 * price work approvers whose name contains the text, at most 6). iOS: `CanonicalBusinessEngine.agreedManagerSuggestions`.
 */
suspend fun RulebookEngine.agreedManagerSuggestions(query: String, person: JsonObject, roster: List<JsonObject>, organizationId: String): List<String>? =
    call(
        "agreedManagerSuggestions",
        args(JsonPrimitive(query), person, JsonArray(roster), options("organizationId" to JsonPrimitive(organizationId))),
    ).valueOrNull().strings()

/**
 * `jobNumberSuggestions(jobs, query)`: the jobs (`{ jobNumber, siteName }`) offered while a job number is typed. iOS:
 * `TimesheetMoneyEntrySheet.jobSuggestions` (its own copy of the rule).
 */
suspend fun RulebookEngine.jobNumberSuggestions(jobs: List<JsonObject>, query: String): List<String>? =
    (call("jobNumberSuggestions", args(JsonArray(jobs), JsonPrimitive(query))).valueOrNull() as? JsonArray)
        ?.map { row -> (row as? JsonObject)?.get("jobNumber").asString()?.trim() ?: return null }

// MARK: - Late extras

/**
 * `timesheetLateExtraLabel({ state, reason })`: where a late extra stands ("Added after sign-off — approved"); a null value
 * when the rule gives no words. iOS: `CanonicalBusinessEngine.timesheetLateExtraLabel`.
 */
suspend fun RulebookEngine.timesheetLateExtraLabel(state: String, reason: String?): Answered<String>? =
    call(
        "timesheetLateExtraLabel",
        args(options("state" to JsonPrimitive(state), "reason" to (reason?.let(::JsonPrimitive) ?: JsonNull))),
    ).valueOrNull().optionalText()

/**
 * `timesheetLateExtraSignedAmount(sheet, id)`: the amount the signed copy still pays for a late extra changed since it was
 * approved; a null value when it is not on the signed copy. iOS: `CanonicalBusinessEngine.timesheetLateExtraSignedAmount`.
 */
suspend fun RulebookEngine.timesheetLateExtraSignedAmount(sheet: JsonObject, id: String): Answered<Double>? =
    when (val v = call("timesheetLateExtraSignedAmount", args(sheet, JsonPrimitive(id))).valueOrNull()) {
        null -> null
        JsonNull -> Answered(null)
        else -> v.asNumber()?.let { Answered(it) }
    }

// MARK: - The line manager's changes

/**
 * Whether the line manager's decisions count on a person's timesheet: [onLines] on its lines, their amounts and words,
 * [inTotals] in its total and invoice (`extrasMode` `decided`), which a revision always does.
 */
data class TimesheetDecisionsApply(val onLines: Boolean, val inTotals: Boolean)

/**
 * `timesheetDecisionsApply(sheet)` (1.171.0, P764) of the stored sheet: they count as soon as they are made, but not on a
 * sheet exported with neither a line manager's signature nor a signed copy. iOS has no wrapper yet: its pages count them once
 * the line manager signed (`MyTimesheetView`'s `managerHasSigned`) or while one reviews (`reviewTotals`). 1.190.0 (point 8):
 * with [viewerIsReviewer] the totals of a reviewer's page count them too; its lines ask without it.
 */
suspend fun RulebookEngine.timesheetDecisionsApply(sheet: JsonObject, viewerIsReviewer: Boolean = false): TimesheetDecisionsApply? {
    val asked = if (viewerIsReviewer) args(sheet, options("viewerIsReviewer" to JsonPrimitive(true))) else args(sheet)
    val apply = call("timesheetDecisionsApply", asked).valueOrNull() as? JsonObject ?: return null
    return TimesheetDecisionsApply(apply["onLines"].asFlag() ?: return null, apply["inTotals"].asFlag() ?: return null)
}

/** One line's amount as `timesheetLineAmountShown` gives it: [was] is the old amount, struck through, or null. */
data class TimesheetAmountShown(val amount: Double, val was: Double?)

/** What [timesheetLineAmountsShown] asks for one line: its own amount, what its decision pays, and the decision. */
data class TimesheetLineAmount(val amount: Double, val paidAmount: Double, val decision: String?)

/**
 * `timesheetLineAmountShown({ amount, paidAmount, decision, decisionsApply })` (P494) for many lines: a declined line shows 0
 * and an edited one its new amount, each with the old amount beside it. [decisionsApply]: [timesheetDecisionsApply]`.onLines`, or a review. iOS:
 * `TimesheetAdjustedAmountText` (its own copy of the rule). Null without an answer for any of them.
 */
suspend fun RulebookEngine.timesheetLineAmountsShown(lines: List<TimesheetLineAmount>, decisionsApply: Boolean): List<TimesheetAmountShown>? {
    if (lines.isEmpty()) return emptyList()
    val calls = lines.map { line ->
        RuleCall("timesheetLineAmountShown", args(options(
            "amount" to JsonPrimitive(line.amount),
            "paidAmount" to JsonPrimitive(line.paidAmount),
            "decision" to (line.decision?.let(::JsonPrimitive) ?: JsonNull),
            "decisionsApply" to JsonPrimitive(decisionsApply),
        )))
    }
    return batchInTrips(calls).map { answer ->
        val row = (answer as? RuleAnswer.Value ?: return null).json as? JsonObject ?: return null
        val was = when (val v = row["was"]) {
            JsonNull -> null
            else -> v.asNumber() ?: return null
        }
        TimesheetAmountShown(row["amount"].asNumber() ?: return null, was)
    }
}

/** `timesheetTotalsShown`'s answer: the totals, and the words and struck amount beside them. */
data class TimesheetTotalsShown(
    /** `timesheetTotals`' own answer. */
    val totals: JsonObject,
    val extrasLabel: String,
    val extras: Double,
    /** Whether the extras are listed at all: also when every one was declined, so 0 (1.188.0). */
    val extrasShown: Boolean,
    /** The extras as entered, when the line manager changed them. */
    val extrasWas: Double?,
    /** "Includes line manager adjustments", or null. */
    val note: String?,
)

/**
 * `timesheetTotalsShown(input)` (P494): [timesheetTotals]' input with `managerHasSigned`, answered with the totals and the
 * words beside them. iOS: `MyTimesheetView`'s totals over `CanonicalBusinessEngine.timesheetTotals`.
 */
suspend fun RulebookEngine.timesheetTotalsShown(input: JsonObject, managerHasSigned: Boolean): TimesheetTotalsShown? {
    val row = call("timesheetTotalsShown", args(JsonObject(input + ("managerHasSigned" to JsonPrimitive(managerHasSigned))))).valueOrNull() as? JsonObject ?: return null
    val was = when (val v = row["extrasWas"]) {
        JsonNull -> null
        else -> v.asNumber() ?: return null
    }
    return TimesheetTotalsShown(
        totals = row["totals"] as? JsonObject ?: return null,
        extrasLabel = row["extrasLabel"].asString() ?: return null,
        extras = row["extras"].asNumber() ?: return null,
        extrasShown = row["extrasShown"].asFlag() ?: return null,
        extrasWas = was,
        note = (row["note"].optionalText() ?: return null).value,
    )
}

/** The headings over the person's price work and expenses (`timesheetEntryListTitles`). */
data class TimesheetEntryListTitles(val priceWork: String, val expenses: String)

/** `timesheetEntryListTitles(managerHasSigned)` (P494). iOS: `MyTimesheetView`'s `sectionCard` titles. */
suspend fun RulebookEngine.timesheetEntryListTitles(managerHasSigned: Boolean): TimesheetEntryListTitles? {
    val row = call("timesheetEntryListTitles", args(JsonPrimitive(managerHasSigned)), memo = true).valueOrNull() as? JsonObject ?: return null
    return TimesheetEntryListTitles(row["priceWork"].asString() ?: return null, row["expenses"].asString() ?: return null)
}

// MARK: - "Line manager adjustments" (1.178.0, P759; web `timesheetManagerChanges.ts`, iOS `TimesheetManagerAdjustmentSummaryCard`)

/** An entry the line manager changed: [title] "Expense: Parking", [decision] `declined` or `edited`, [detail] an edited one's "£80.00 → £60.00". */
data class TimesheetEntryAdjustment(val title: String, val decision: String, val detail: String?)

/**
 * `timesheetEntryAdjustmentRows({ expenseEntries, priceWorkEntries, currency })`: the declined and edited entries, expenses first.
 * [entries] holds the two lists as `parseTimesheetEntries` reads them ([timesheetLoadedSheet] too), never the stored rows: the
 * stored decision is not always the one that counts. Not the line manager's changed days: those are not in the rule yet.
 */
suspend fun RulebookEngine.timesheetEntryAdjustmentRows(entries: JsonObject, currency: String): List<TimesheetEntryAdjustment>? {
    val answer = call("timesheetEntryAdjustmentRows", args(options(
        "expenseEntries" to (entries["expenseEntries"] ?: JsonNull),
        "priceWorkEntries" to (entries["priceWorkEntries"] ?: JsonNull),
        "currency" to JsonPrimitive(currency),
    ))).valueOrNull() as? JsonArray ?: return null
    return answer.map { raw ->
        val row = raw as? JsonObject ?: return null
        TimesheetEntryAdjustment(
            title = row["title"].asString() ?: return null,
            decision = row["decision"].asString() ?: return null,
            detail = (row["detail"].optionalText() ?: return null).value,
        )
    }
}

/** `timesheetAdjustmentsSummary(managerName)`: the sentence over them. [managerName] is the signature's own (`managerSignedByName`). */
suspend fun RulebookEngine.timesheetAdjustmentsSummary(managerName: String?): String? =
    call("timesheetAdjustmentsSummary", args(managerName?.let(::JsonPrimitive) ?: JsonNull)).valueOrNull().asString()
