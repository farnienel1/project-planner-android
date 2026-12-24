package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

// Payrun Snapshot (RULEBOOK 1.33.0 §7, 1.116.0 §7; web `lib/canonical/payrunSnapshot.ts`). iOS:
// `Rulebook+PayrunSnapshot.swift` (`CanonicalBusinessEngine.payrunSnapshotPeriods`, `payrunSnapshotCustomPeriod`,
// `payrunSnapshotRows`, `payrunSnapshotText`, `payrunSnapshotPeriodLabels`, `payrunSnapshotColumns`) and the claim and
// overtime report readers (`parsePayeClaimReportDocument`, `parseOvertimeReportDocument`). Every period, row, label,
// tone and link is the script's; Kotlin only builds the inputs and reads the answer back. A null return means the
// engine had no answer: the screen says "Couldn't load the rules — try again".

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.textOf(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.boolOf(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

/** `PayrunSnapshotPeriod`: `kind` `paye` | `paymentRun` | `custom`, organisation-zone day keys, and its label. */
data class PayrunPeriod(val kind: String, val start: String, val end: String, val label: String) {
    internal companion object {
        fun of(value: JsonElement?): PayrunPeriod? {
            val row = value as? JsonObject ?: return null
            return PayrunPeriod(
                row["kind"].textOf() ?: return null,
                row["start"].textOf() ?: return null,
                row["end"].textOf() ?: return null,
                row["label"].textOf() ?: return null,
            )
        }
    }
}

/** `payrunSnapshotPeriods`: the current PAYE payrun and payment run, each null with the rulebook's message while not set up. */
data class PayrunPeriods(val paye: PayrunPeriod?, val payeMessage: String?, val paymentRun: PayrunPeriod?, val paymentRunMessage: String?)

/**
 * `PayrunSnapshotLink`: the page a cell opens. [kind] `timesheet` | `overtime` | `expenses` | `priceWork`; [scope] `mine`
 * (the viewer's own page) or `users` (missing reads `users`, as iOS); [documentId] the stored sheet a Timesheet cell
 * reports (the pay run's latest version), null with none stored.
 */
data class PayrunLink(val kind: String, val scope: String, val personId: String, val start: String, val end: String, val documentId: String?) {
    val opensOwnPage: Boolean get() = scope == "mine"
}

/** `PayrunSnapshotCell`: [tone] `neutral` | `good` | `warn` | `blocked`; a red (`blocked`) cell has no link. */
data class PayrunCell(val state: String, val label: String, val tone: String, val link: PayrunLink?)

/** `PayrunSnapshotRow`: one person, as the script answers it. */
data class PayrunRow(
    val personId: String,
    val name: String,
    val level: String,
    val levelLabel: String,
    val employment: String,
    val employmentLabel: String,
    val employmentNote: String,
    val active: Boolean,
    val timesheet: PayrunCell,
    val overtime: PayrunCell,
    val expenses: PayrunCell,
    val priceWork: PayrunCell,
)

/**
 * The page's words, each an export of `payrunSnapshot.ts`: `PAYRUN_SNAPSHOT_LABEL`, `PAYRUN_SNAPSHOT_COLUMNS`,
 * `PAYRUN_SNAPSHOT_PERIOD_LABELS`, `PAYRUN_SNAPSHOT_EMPLOYMENT_NOTE`, `PAYRUN_SNAPSHOT_CUSTOM_INVALID_MESSAGE` and
 * `PAYRUN_SNAPSHOT_EMPTY_MESSAGE`. iOS: `payrunSnapshotText`, `payrunSnapshotColumns`, `payrunSnapshotPeriodLabels`.
 */
data class PayrunSnapshotTexts(
    val label: String,
    /** Name, User level, Employment type, Timesheet, Overtime, Expenses, Price work. */
    val columns: List<String>,
    /** `paye`, `paymentRun`, `custom`. */
    val periodLabels: Map<String, String>,
    val employmentNote: String,
    val customInvalidMessage: String,
    val emptyMessage: String,
)

/** The six exports above in one engine trip; null when any is missing. */
suspend fun RulebookEngine.payrunSnapshotTexts(): PayrunSnapshotTexts? {
    val names = listOf(
        "PAYRUN_SNAPSHOT_LABEL", "PAYRUN_SNAPSHOT_COLUMNS", "PAYRUN_SNAPSHOT_PERIOD_LABELS",
        "PAYRUN_SNAPSHOT_EMPLOYMENT_NOTE", "PAYRUN_SNAPSHOT_CUSTOM_INVALID_MESSAGE", "PAYRUN_SNAPSHOT_EMPTY_MESSAGE",
    )
    val values = batch(names.map { RuleCall(it, JsonArray(emptyList()), constant = true) }).map { it.valueOrNull() ?: return null }
    val columns = (values[1] as? JsonArray)?.map { it.textOf() ?: return null } ?: return null
    val labels = (values[2] as? JsonObject)?.mapValues { (_, v) -> v.textOf() ?: return null } ?: return null
    return PayrunSnapshotTexts(
        label = values[0].textOf() ?: return null,
        columns = columns,
        periodLabels = labels,
        employmentNote = values[3].textOf() ?: return null,
        customInvalidMessage = values[4].textOf() ?: return null,
        emptyMessage = values[5].textOf() ?: return null,
    )
}

/**
 * `payrunSnapshotPeriods({ organization, todayKey, timeZone })`: the current PAYE payrun and payment run. [timeZone] is
 * the organisation's IANA zone. iOS: `CanonicalBusinessEngine.payrunSnapshotPeriods(organization:todayKey:)`.
 */
suspend fun RulebookEngine.payrunSnapshotPeriods(organization: JsonObject, todayKey: String, timeZone: String): PayrunPeriods? {
    val input = JsonObject(mapOf("organization" to organization, "todayKey" to JsonPrimitive(todayKey), "timeZone" to JsonPrimitive(timeZone)))
    val row = call("payrunSnapshotPeriods", args(input)).valueOrNull() as? JsonObject ?: return null
    fun period(name: String): Answered<PayrunPeriod>? = when (val v = row[name]) {
        null, JsonNull -> Answered(null)
        else -> PayrunPeriod.of(v)?.let { Answered(it) }
    }
    fun message(name: String): Answered<String>? = when (val v = row[name]) {
        null, JsonNull -> Answered(null)
        else -> v.textOf()?.let { Answered(it) }
    }
    return PayrunPeriods(
        paye = (period("paye") ?: return null).value,
        payeMessage = (message("payeMessage") ?: return null).value,
        paymentRun = (period("paymentRun") ?: return null).value,
        paymentRunMessage = (message("paymentRunMessage") ?: return null).value,
    )
}

/**
 * `payrunSnapshotCustomPeriod(start, end)`: the two days (`YYYY-MM-DD`) in order with their label, or an answer of
 * null when they cannot be used. iOS: `CanonicalBusinessEngine.payrunSnapshotCustomPeriod(start:end:)`.
 */
suspend fun RulebookEngine.payrunSnapshotCustomPeriod(startDayKey: String, endDayKey: String): Answered<PayrunPeriod>? =
    when (val v = call("payrunSnapshotCustomPeriod", args(JsonPrimitive(startDayKey), JsonPrimitive(endDayKey))).valueOrNull()) {
        null -> null
        JsonNull -> Answered(null)
        else -> PayrunPeriod.of(v)?.let { Answered(it) }
    }

private fun link(value: JsonElement?): Answered<PayrunLink>? {
    if (value == null || value == JsonNull) return Answered(null)
    val row = value as? JsonObject ?: return null
    return Answered(
        PayrunLink(
            kind = row["kind"].textOf() ?: return null,
            // RULEBOOK 1.116.0: missing reads as `users` (a script before 1.116.0), as iOS `opensOwnPage`.
            scope = row["scope"].textOf() ?: "users",
            personId = row["personId"].textOf() ?: return null,
            start = row["start"].textOf() ?: return null,
            end = row["end"].textOf() ?: return null,
            documentId = row["documentId"].textOf()?.takeIf(String::isNotEmpty),
        ),
    )
}

private fun cell(value: JsonElement?): PayrunCell? {
    val row = value as? JsonObject ?: return null
    return PayrunCell(
        state = row["state"].textOf() ?: return null,
        label = row["label"].textOf() ?: return null,
        tone = row["tone"].textOf() ?: return null,
        link = (link(row["link"]) ?: return null).value,
    )
}

private fun row(value: JsonElement): PayrunRow? {
    val row = value as? JsonObject ?: return null
    val cells = row["cells"] as? JsonObject ?: return null
    return PayrunRow(
        personId = row["personId"].textOf() ?: return null,
        name = row["name"].textOf() ?: return null,
        level = row["level"].textOf() ?: return null,
        levelLabel = row["levelLabel"].textOf() ?: return null,
        employment = row["employment"].textOf() ?: return null,
        employmentLabel = row["employmentLabel"].textOf() ?: return null,
        employmentNote = row["employmentNote"].textOf() ?: return null,
        active = row["active"].boolOf() ?: return null,
        timesheet = cell(cells["timesheet"]) ?: return null,
        overtime = cell(cells["overtime"]) ?: return null,
        expenses = cell(cells["expenses"]) ?: return null,
        priceWork = cell(cells["priceWork"]) ?: return null,
    )
}

/**
 * `payrunSnapshotRows(input)`: one row per person for `input.period`, sorted by name. [input] carries what iOS passes
 * (`Rulebook+PayrunSnapshot.swift` :130–155): `roster`, `organization`, `period` `{ start, end }`, `timeZone`, `sheets`
 * ([payrunSnapshotBookingChanges]' sheets), `overtimeRequests`, `overtimeReviews`, `overtimeReports`, `payeClaimReports`,
 * `priceWork`, `expenses`, `bookings` (every loaded booking as an `OvertimeBookingInput`; without them the script reads
 * every saved overtime report as up to date), `operatives`, `viewer` (JSON null gives no links) and
 * `timesheetSubjectIds`. Null when the engine had no answer or a row was unreadable.
 * iOS: `CanonicalBusinessEngine.payrunSnapshotRows(roster:organization:period:inputs:bookings:operatives:viewer:timesheetSubjectIds:)`.
 */
suspend fun RulebookEngine.payrunSnapshotRows(input: JsonObject): List<PayrunRow>? {
    val rows = call("payrunSnapshotRows", args(input)).valueOrNull() as? JsonArray ?: return null
    return rows.map { row(it) ?: return null }
}

/**
 * `payrunSnapshotSheetRun({ sheet, invoicing, todayKey, timeZone })` for each of [sheets]: the pay run it covers, as the
 * booking changes read it. A sheet whose days cannot be read is answered with no run. Null when the engine had no answer.
 * iOS: `TimesheetPayrollPolicy.periodMatchingStoredStart` in `PayrunSnapshotView.recompute`.
 */
suspend fun RulebookEngine.payrunSnapshotSheetRuns(sheets: List<JsonObject>, invoicing: JsonObject, todayKey: String, timeZone: String): List<Answered<DayKeyRange>>? =
    batchInTrips(sheets.map { sheet ->
        RuleCall("payrunSnapshotSheetRun", args(JsonObject(mapOf(
            "sheet" to JsonObject(listOf("startDayKey", "endDayKey").associateWith { sheet[it] ?: JsonNull }),
            "invoicing" to invoicing, "todayKey" to JsonPrimitive(todayKey), "timeZone" to JsonPrimitive(timeZone),
        ))))
    }).map { answer ->
        when (val run = answer.valueOrNull()) {
            null -> return null
            JsonNull -> Answered(null)
            else -> {
                val days = run as? JsonObject ?: return null
                Answered(DayKeyRange(days["startDayKey"].textOf() ?: return null, days["endDayKey"].textOf() ?: return null))
            }
        }
    }

/** One sheet whose booking changes could not be read (`payrunSnapshotBookingChanges(...).unread`). */
data class PayrunUnreadSheet(val documentId: String, val message: String)

/**
 * `payrunSnapshotBookingChanges`'s answer: [sheets] for [payrunSnapshotRows], each signed one with its `bookingsChange`,
 * and the people ([unreadPersonIds], lower case) one of whose sheets could not be read.
 */
data class PayrunBookingChanges(val sheets: List<JsonObject>, val unreadPersonIds: List<String>, val unread: List<PayrunUnreadSheet>)

/**
 * `payrunSnapshotBookingChanges({ sheets, roster, bookings, managerSiteBookings, operatives, jobs, payRateHistory,
 * policyState, invoicing, todayKey, nowMs, timeZone, bookingsLoadedFrom })` (RULEBOOK 1.154.0 §7, P84): whether each
 * signed sheet's bookings changed since it was signed. Each sheet is `parsePayrunSnapshotSheet`'s answer plus the
 * document exactly as stored as `sheet`; `bookingsLoadedFrom` is `"all"`, the first day the loaded bookings hold, or null
 * while they are not loaded. Null when the engine had no answer. iOS: `PayrunSnapshotView.recompute` through
 * `SignedTimesheetChangeContext.change` (`signedTimesheetBookingChanges`, sheet by sheet).
 */
suspend fun RulebookEngine.payrunSnapshotBookingChanges(input: JsonObject): PayrunBookingChanges? {
    val row = call("payrunSnapshotBookingChanges", args(input)).valueOrNull() as? JsonObject ?: return null
    return PayrunBookingChanges(
        sheets = (row["sheets"] as? JsonArray)?.map { it as? JsonObject ?: return null } ?: return null,
        unreadPersonIds = (row["unreadPersonIds"] as? JsonArray)?.map { it.textOf() ?: return null } ?: return null,
        unread = (row["unread"] as? JsonArray)?.map { value ->
            val sheet = value as? JsonObject ?: return null
            PayrunUnreadSheet(sheet["documentId"].textOf() ?: return null, sheet["message"].textOf() ?: return null)
        } ?: return null,
    )
}

/**
 * `payrunSnapshotRowHasUnreadSheet({ personId, roster, unreadPersonIds })` for each of [personIds]: whether one of the
 * person's sheets, under any id they go by, could not be checked; their row then says `PAYRUN_SNAPSHOT_SHEET_UNREAD_NOTE`.
 * Null when the engine had no answer. The iPhone has no such note yet.
 */
suspend fun RulebookEngine.payrunSnapshotRowsWithUnreadSheet(personIds: List<String>, roster: JsonArray, unreadPersonIds: List<String>): List<Boolean>? {
    if (unreadPersonIds.isEmpty()) return personIds.map { false }
    val unread = JsonArray(unreadPersonIds.map(::JsonPrimitive))
    return batchInTrips(personIds.map { id ->
        RuleCall("payrunSnapshotRowHasUnreadSheet", args(JsonObject(mapOf("personId" to JsonPrimitive(id), "roster" to roster, "unreadPersonIds" to unread))))
    }).map { it.valueOrNull().boolOf() ?: return null }
}

/**
 * `parsePayeClaimReportDocument(id, data)` for every document. iOS:
 * `CanonicalBusinessEngine.parsePayeClaimReportDocument(docId:data:)` (`FirebaseBackend.loadPayrunSnapshotClaims`).
 */
suspend fun RulebookEngine.parsePayeClaimReports(documents: List<StoredDocument>): List<JsonObject>? =
    readEach("parsePayeClaimReportDocument", documents)

/**
 * `parsePayrunSnapshotSheet(docId, data, timeZone)` for every document: each `settings/timesheet_*` document as the
 * Snapshot reads it; anything else is left out. iOS: `FirebaseBackend.loadPayrunSnapshotSheetsWithDrafts`, which calls
 * `CanonicalBusinessEngine.parsePayrunSnapshotSheet(docId:data:)` per document.
 */
suspend fun RulebookEngine.parsePayrunSnapshotSheets(documents: List<StoredDocument>, timeZone: String): List<JsonObject>? =
    readEach("parsePayrunSnapshotSheet", documents, listOf(JsonPrimitive(timeZone)))

/**
 * `parsePayProfileDocument(id, data)` for every document: `{ subjectId, fields }`. iOS: the roster pay overlay
 * (`FirebaseBackend.overlayRosterPayIfPrivateResult`), through `CanonicalBusinessEngine.overlayPayProfile`.
 */
suspend fun RulebookEngine.parsePayProfiles(documents: List<StoredDocument>): List<JsonObject>? =
    readEach("parsePayProfileDocument", documents)

/**
 * `payProfileReadPlan(viewer, subjects, roster)`: `{ kind: 'all' }` or `{ kind: 'documents', ids }`, the pay profiles
 * the viewer may read. iOS: `CanonicalBusinessEngine.payProfileReadPlan` (`UserStore.schedulePrivatePayOverlay`).
 */
suspend fun RulebookEngine.payProfileReadPlan(viewer: JsonObject, subjects: List<JsonObject>, roster: List<JsonObject>): JsonObject? =
    call("payProfileReadPlan", args(viewer, JsonArray(subjects), JsonArray(roster))).valueOrNull() as? JsonObject
