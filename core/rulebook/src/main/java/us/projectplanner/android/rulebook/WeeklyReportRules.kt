package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull

/*
 * The Weekly report's figures, sections and words (RULEBOOK §7, 1.143.0, Android launch P236). Web
 * lib/canonical/weeklyReportData.ts (`weeklyReportOrganization`, `weeklyReportFigures`), weeklyReportSections.ts
 * (`weeklyReportSections`, `weeklyReportPeriodText`, `weeklyReportGeneratedLabel`, `weeklyReportFileName`,
 * `weeklyReportGenerateCheck`) and weeklyReportFeed.ts (`weeklyReportFeedKeepsSignedWeek`, `weeklyReportFeedWeeks`).
 * Every figure, section, column, row, tone, empty line and message is the script's; Kotlin builds the inputs and reads
 * the answer back. A null return means the engine had no answer: the screen says "Couldn't load the rules — try again".
 *
 * The reads and inputs that come before the figures are the script's too (1.150.0, P542; web weeklyReportTimesheets.ts
 * and weeklyReportSections.ts): `weeklyReportTimesheetReads` (whose sheets to read, under which ids), `reportReadsCheck`
 * (no report from an incomplete read), `weeklyReportTimesheetInputs` (each person's signed or worked-out timesheet) and,
 * since 1.205.0, `weeklyReportWorkbookSheets` (the Excel file's sheets; web weeklyReportWorkbook.ts). Drawing the PDF and
 * writing the workbook stay in each app: Android draws them from these sections and sheets.
 *
 * iOS twin: none at iOS main cd9b924 (rulebook 1.138.1). iOS builds its report in Swift (`WeeklyReportView.buildExportSections`,
 * `WeeklyReportExportBuilder`).
 */

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.textOf(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.boolOf(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

private fun JsonElement?.numberOf(): Double? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull

/** One section of the report (`weeklyReportSections`), drawn as given, in the order given. */
data class WeeklyReportSection(
    val key: String,
    val title: String,
    val columns: List<String>,
    val rows: List<List<String>>,
    /** Rows drawn bold (`totalRows`). */
    val totalRows: Set<Int>,
    /** A tone per row (`total`, …), or none. */
    val tones: List<String?>,
    /** The section's words when it has no rows (`empty`). */
    val empty: String?,
    /** A line under the section (`note`). */
    val note: String?,
    /** Relative column widths for the PDF (`weights`), or none. */
    val weights: List<Double>? = null,
) {
    internal companion object {
        fun of(value: JsonElement?): WeeklyReportSection? {
            val row = value as? JsonObject ?: return null
            val columns = (row["columns"] as? JsonArray)?.map { it.textOf() ?: return null } ?: return null
            val rows = (row["rows"] as? JsonArray)?.map { cells ->
                (cells as? JsonArray)?.map { it.textOf() ?: return null } ?: return null
            } ?: return null
            // `totalRows` is always given (web `WeeklyReportSection`): a section without it is no answer, never "no totals".
            val totals = (row["totalRows"] as? JsonArray)?.map { (it as? JsonPrimitive)?.intOrNull ?: return null }?.toSet() ?: return null
            val weights = when (val w = row["weights"]) {
                null, JsonNull -> null
                is JsonArray -> w.map { (it as? JsonPrimitive)?.takeUnless { p -> p.isString }?.doubleOrNull ?: return null }
                else -> return null
            }
            return WeeklyReportSection(
                key = row["key"].textOf() ?: return null,
                title = row["title"].textOf() ?: return null,
                columns = columns,
                rows = rows,
                totalRows = totals,
                tones = (row["tones"] as? JsonArray)?.map { it.textOf() } ?: emptyList(),
                empty = row["empty"].textOf(),
                note = row["note"].textOf(),
                weights = weights,
            )
        }
    }
}

/** `weeklyReportGenerateCheck`: whether Generate Report may run, and if not why (`reason`) and what to say (`message`). */
data class WeeklyReportGenerateCheck(val ready: Boolean, val reason: String?, val message: String?)

/**
 * `weeklyReportOrganization(storedDocument, nowMs)`: the report's settings from `organizations/{orgId}` (name,
 * currency, the working-hours state brought up to today, warning detection, invoicing).
 */
suspend fun RulebookEngine.weeklyReportOrganization(document: JsonObject, nowMs: Long): JsonObject? =
    call("weeklyReportOrganization", args(document, JsonPrimitive(nowMs))).valueOrNull() as? JsonObject

/** `weeklyReportFigures(input)`: every figure of the report (`WeeklyReportInput` in, `WeeklyReportFigures` out). */
suspend fun RulebookEngine.weeklyReportFigures(input: JsonObject): JsonObject? =
    call("weeklyReportFigures", args(input)).valueOrNull() as? JsonObject

/** `weeklyReportSections(figures)`: the report's sections, in order. */
suspend fun RulebookEngine.weeklyReportSections(figures: JsonObject): List<WeeklyReportSection>? =
    (call("weeklyReportSections", args(figures)).valueOrNull() as? JsonArray)?.map { WeeklyReportSection.of(it) ?: return null }

/** `weeklyReportPeriodText({ startDayKey, endDayKey })`: "1 – 15 December 2026". */
suspend fun RulebookEngine.weeklyReportPeriodText(startDayKey: String, endDayKey: String): String? =
    call(
        "weeklyReportPeriodText",
        args(JsonObject(mapOf("startDayKey" to JsonPrimitive(startDayKey), "endDayKey" to JsonPrimitive(endDayKey)))),
        memo = true,
    ).valueOrNull().textOf()

/** `weeklyReportGeneratedLabel({ atMs, timeZone })`: "16 Nov 2026 at 09:05" in the organisation's zone. */
suspend fun RulebookEngine.weeklyReportGeneratedLabel(atMs: Long, timeZone: String): String? =
    call(
        "weeklyReportGeneratedLabel",
        args(JsonObject(mapOf("atMs" to JsonPrimitive(atMs), "timeZone" to JsonPrimitive(timeZone)))),
    ).valueOrNull().textOf()

/** `weeklyReportFileName({ periodStartDayKey, extension })`: "WeeklyReport-20261116.pdf". */
suspend fun RulebookEngine.weeklyReportFileName(periodStartDayKey: String, extension: String): String? =
    call(
        "weeklyReportFileName",
        args(JsonObject(mapOf("periodStartDayKey" to JsonPrimitive(periodStartDayKey), "extension" to JsonPrimitive(extension)))),
    ).valueOrNull().textOf()

/**
 * `weeklyReportGenerateCheck({ viewer, periodChosen, organizationPayStatus, bankHolidaysLoaded, buildFailed, people })`:
 * the gates in the rulebook's order. `message` is null while the app only waits.
 */
suspend fun RulebookEngine.weeklyReportGenerateCheck(input: JsonObject): WeeklyReportGenerateCheck? {
    val row = call("weeklyReportGenerateCheck", args(input)).valueOrNull() as? JsonObject ?: return null
    return WeeklyReportGenerateCheck(row["ready"].boolOf() ?: return null, row["reason"].textOf(), row["message"].textOf())
}

/** `weeklyReportFeedKeepsSignedWeek({ revision, exported, change })`: whether a signed sheet's figures stay in the report. */
suspend fun RulebookEngine.weeklyReportFeedKeepsSignedWeek(revision: Int, exported: Boolean, change: JsonObject?): Boolean? {
    val input = JsonObject(mapOf("revision" to JsonPrimitive(revision), "exported" to JsonPrimitive(exported), "change" to (change ?: JsonNull)))
    return call("weeklyReportFeedKeepsSignedWeek", args(input)).valueOrNull().boolOf()
}

/** `weeklyReportFeedWeeks({ weeks, users, timeZone })`: the approved weeks in order, one person's merged. */
suspend fun RulebookEngine.weeklyReportFeedWeeks(weeks: List<JsonObject>, users: List<JsonObject>, timeZone: String): List<JsonObject>? {
    val input = JsonObject(mapOf("weeks" to JsonArray(weeks), "users" to JsonArray(users), "timeZone" to JsonPrimitive(timeZone)))
    return (call("weeklyReportFeedWeeks", args(input)).valueOrNull() as? JsonArray)?.map { it as? JsonObject ?: return null }
}

/** A pay run or range: its first and last day (organisation-zone day keys, inclusive). */
data class DayKeyRange(val startDayKey: String, val endDayKey: String)

/**
 * `payRunsOverlapping({ range, invoicing, timeZone, storedRuns })`: the pay runs that touch the range, oldest first. The first
 * may start before the range: the bookings from its first day on are what a signed sheet is checked against. [storedRuns]
 * (1.201.0): the runs of one person's stored sheets, for that person's runs; without them the organisation's.
 */
suspend fun RulebookEngine.payRunsOverlapping(
    range: DayKeyRange, invoicing: JsonObject, timeZone: String, storedRuns: List<DayKeyRange> = emptyList(),
): List<DayKeyRange>? {
    val input = JsonObject(mapOf(
        "range" to runJson(range),
        "invoicing" to invoicing,
        "timeZone" to JsonPrimitive(timeZone),
        "storedRuns" to runsJson(storedRuns),
    ))
    return (call("payRunsOverlapping", args(input)).valueOrNull() as? JsonArray)?.map { value ->
        dayKeyRangeOf(value) ?: return null
    }
}

/**
 * `paymentRunHoldingDay({ dayKey, invoicing, timeZone, storedRuns })` (1.204.0, §4.5): the pay run a timesheet of [dayKey] is
 * on, the current one for today. After the payment runs were changed it begins on the first day no ended run holds, which
 * the setting alone does not know. [storedRuns]: the runs of one person's stored sheets, for that person's run. iOS:
 * `CanonicalBusinessEngine.paymentRunHoldingDay`.
 */
suspend fun RulebookEngine.paymentRunHoldingDay(
    dayKey: String, invoicing: JsonObject, timeZone: String, storedRuns: List<DayKeyRange> = emptyList(),
): DayKeyRange? = dayKeyRangeOf(
    call("paymentRunHoldingDay", args(JsonObject(mapOf(
        "dayKey" to JsonPrimitive(dayKey), "invoicing" to invoicing, "timeZone" to JsonPrimitive(timeZone), "storedRuns" to runsJson(storedRuns),
    )))).valueOrNull(),
)

private fun runJson(run: DayKeyRange) = JsonObject(mapOf("startDayKey" to JsonPrimitive(run.startDayKey), "endDayKey" to JsonPrimitive(run.endDayKey)))
private fun runsJson(runs: List<DayKeyRange>) = JsonArray(runs.map(::runJson))

private fun dayKeyRangeOf(value: JsonElement?): DayKeyRange? = (value as? JsonObject)?.let { run ->
    DayKeyRange(run["startDayKey"].textOf() ?: return null, run["endDayKey"].textOf() ?: return null)
}

/** One person's timesheet read (`weeklyReportTimesheetReads`): the ids their sheets are kept under, and how many to read. */
data class WeeklyReportTimesheetRead(val personId: String, val userIds: List<String>, val limit: Int)

/**
 * `weeklyReportTimesheetReads({ users, range, invoicing, timeZone })`: whose sheets the report needs for the period, and
 * under which `userId`s of `organizations/{orgId}/settings`. An empty list is an answer: nobody's sheets are needed.
 */
suspend fun RulebookEngine.weeklyReportTimesheetReads(input: JsonObject): List<WeeklyReportTimesheetRead>? =
    (call("weeklyReportTimesheetReads", args(input)).valueOrNull() as? JsonArray)?.map { value ->
        val row = value as? JsonObject ?: return null
        WeeklyReportTimesheetRead(
            personId = row["personId"].textOf() ?: return null,
            userIds = (row["userIds"] as? JsonArray)?.map { it.textOf() ?: return null } ?: return null,
            limit = (row["limit"] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull ?: return null,
        )
    }

/** `weeklyReportTimesheetInputs`: the figures' `timesheetWeeks` and `timesheetSheets`, passed on as they are. */
data class WeeklyReportTimesheetInputs(val weeks: List<JsonObject>, val sheets: List<JsonObject>)

/**
 * `weeklyReportTimesheetInputs({ users, operatives, storedSheets, bookings, managerSiteBookings, jobs, payRateHistory,
 * policyState, invoicing, range, timeZone, bookingsCoverFromDayKey, nowMs })`. The weeks come back merged and in order:
 * never merged again. Null (the script threw: a person's lines could not be worked out) stops the report.
 */
suspend fun RulebookEngine.weeklyReportTimesheetInputs(input: JsonObject): WeeklyReportTimesheetInputs? {
    val row = call("weeklyReportTimesheetInputs", args(input)).valueOrNull() as? JsonObject ?: return null
    fun rows(name: String): List<JsonObject>? = (row[name] as? JsonArray)?.map { it as? JsonObject ?: return null }
    return WeeklyReportTimesheetInputs(rows("weeks") ?: return null, rows("sheets") ?: return null)
}

/** `reportReadsCheck`: whether every read the report needs answered; when not, no report and [message] with Retry. */
data class ReportReadsCheck(val ready: Boolean, val failedNames: List<String>, val message: String?)

/**
 * `reportReadsCheck({ bookingsFailed, leaveFailed, bankHolidaysFailed, payRateHistoryFailed, clashApprovalsFailed,
 * payrunRecordsFailed, settingsFailed, operativesFailed, subcontractorsFailed, payFailedNames, timesheetsFailedNames })`:
 * the Weekly report and the Payrun Snapshot are built only from complete reads. A read that answered "nothing" did not
 * fail. [bookingsFailed] (1.166.0): the bookings or jobs are only this phone's own copy. [payFailedNames] (1.176.0):
 * `weeklyReportUnreadNames`. [settingsFailed], [operativesFailed], [subcontractorsFailed] (1.186.0): the company settings,
 * the operatives list and the sub contractor names. iOS: `ReportReads.check` (`Core/ReportReads.swift`, as its hand-offs
 * v1.176.0 and v1.186.0 name it).
 */
suspend fun RulebookEngine.reportReadsCheck(
    timesheetsFailedNames: List<String> = emptyList(),
    payRateHistoryFailed: Boolean = false,
    clashApprovalsFailed: Boolean = false,
    payrunRecordsFailed: Boolean = false,
    bookingsFailed: Boolean = false,
    leaveFailed: Boolean = false,
    bankHolidaysFailed: Boolean = false,
    payFailedNames: List<String> = emptyList(),
    settingsFailed: Boolean = false,
    operativesFailed: Boolean = false,
    subcontractorsFailed: Boolean = false,
): ReportReadsCheck? {
    val input = JsonObject(mapOf(
        "timesheetsFailedNames" to JsonArray(timesheetsFailedNames.map(::JsonPrimitive)),
        "payRateHistoryFailed" to JsonPrimitive(payRateHistoryFailed),
        "clashApprovalsFailed" to JsonPrimitive(clashApprovalsFailed),
        "payrunRecordsFailed" to JsonPrimitive(payrunRecordsFailed),
        "bookingsFailed" to JsonPrimitive(bookingsFailed),
        "leaveFailed" to JsonPrimitive(leaveFailed),
        "bankHolidaysFailed" to JsonPrimitive(bankHolidaysFailed),
        "payFailedNames" to JsonArray(payFailedNames.map(::JsonPrimitive)),
        "settingsFailed" to JsonPrimitive(settingsFailed),
        "operativesFailed" to JsonPrimitive(operativesFailed),
        "subcontractorsFailed" to JsonPrimitive(subcontractorsFailed),
    ))
    val row = call("reportReadsCheck", args(input)).valueOrNull() as? JsonObject ?: return null
    val ready = row["ready"].boolOf() ?: return null
    val message = row["message"].textOf()
    if (!ready && message == null) return null
    return ReportReadsCheck(ready, (row["failedNames"] as? JsonArray)?.map { it.textOf() ?: return null } ?: return null, message)
}

/**
 * `weeklyReportUnreadNames(input)` (§7, 1.176.0): the people of the company who could not be read, have something in the
 * period, and may be had by asking again. They go to [reportReadsCheck] as `payFailedNames`. Null: no answer. iOS has no
 * wrapper yet (its hand-off v1.176.0), nor for [weeklyReportUnreadNotice].
 *
 * @param input `{ unread, users, operatives, formerPeople, memberNames, bookings, managerSiteBookings, leave, range,
 *   timeZone }` (web `WeeklyReportUnreadInput`), `unread` as `{ id, refused, timesheets, timesheetsRefused }`.
 */
suspend fun RulebookEngine.weeklyReportUnreadNames(input: JsonObject): List<String>? =
    (call("weeklyReportUnreadNames", args(input)).valueOrNull() as? JsonArray)?.map { it.textOf() ?: return null }

/**
 * `weeklyReportUnreadNotice(input)` (§7, 1.176.0), over the same [input]: the line about the people the server refuses, for
 * the page and for `weeklyReportFigures`' `unreadNotice`, or `Answered(null)` when there is nobody to name. Null: no answer.
 */
suspend fun RulebookEngine.weeklyReportUnreadNotice(input: JsonObject): Answered<String>? =
    when (val answer = call("weeklyReportUnreadNotice", args(input)).valueOrNull()) {
        null -> null
        JsonNull -> Answered(null)
        else -> answer.textOf()?.let { Answered(it) }
    }

/**
 * `reportPayCheck({ organizationStatus: "failed", people: [] })` (1.143.0, P93): why a page built from pay shows nothing,
 * when the organisation's pay profiles, one read for everybody, could not be had. iOS: `PrivatePayOverlayReadiness.reportGate`.
 */
suspend fun RulebookEngine.reportPayFailedMessage(): String? {
    val input = JsonObject(mapOf("organizationStatus" to JsonPrimitive("failed"), "people" to JsonArray(emptyList())))
    return (call("reportPayCheck", args(input)).valueOrNull() as? JsonObject)?.get("message").textOf()
}

/** One sheet of the Excel file (`weeklyReportWorkbookSheets`): its name, its columns' [widths] in characters and its rows. */
data class WeeklyReportWorkbookSheet(val name: String, val widths: List<Double>, val rows: List<WeeklyReportWorkbookRow>)

/** One row of a sheet: how it is drawn, and its cells in order (none: an empty row). */
data class WeeklyReportWorkbookRow(val style: WeeklyReportWorkbookStyle, val cells: List<WeeklyReportWorkbookCell>)

/** How a row is drawn. [Heading]: a table's title; [Columns]: its column names; [Check]: what a person's timesheet says. */
enum class WeeklyReportWorkbookStyle(internal val word: String) {
    Brand("brand"), Title("title"), Meta("meta"), Heading("heading"), Columns("columns"), Row("row"), Total("total"),
    Check("check"), GrandTotal("grandTotal"), Empty("empty"), Note("note"), Blank("blank"),
}

/** One cell of the Excel file: words, or a number Excel can add up. */
sealed interface WeeklyReportWorkbookCell {
    /** [tone]: with the numbers on the right, or a timesheet line that agrees with the report or not. [wrap]: too long for its row. */
    data class Text(val text: String, val tone: Tone? = null, val wrap: Boolean = false) : WeeklyReportWorkbookCell

    data class Number(val value: Double, val format: Format) : WeeklyReportWorkbookCell

    enum class Tone(internal val word: String) { Right("right"), Good("good"), Warn("warn") }
    enum class Format(internal val word: String) { Money("money"), Hours("hours"), Days("days") }
}

/**
 * `weeklyReportWorkbookSheets({ figures, periodText, generatedText })` (1.205.0, §7): the whole Excel file, every order, total
 * and word in it. [figures] is what [weeklyReportSections] gets. Null also when something in it is not known here: a cell
 * is never left out. iOS: `CanonicalBusinessEngine.weeklyReportWorkbookSheets`.
 */
suspend fun RulebookEngine.weeklyReportWorkbookSheets(figures: JsonObject, periodText: String, generatedText: String): List<WeeklyReportWorkbookSheet>? {
    val input = JsonObject(mapOf("figures" to figures, "periodText" to JsonPrimitive(periodText), "generatedText" to JsonPrimitive(generatedText)))
    return (call("weeklyReportWorkbookSheets", args(input)).valueOrNull() as? JsonArray)?.let(::weeklyReportWorkbookSheetsOf)
}

/** The sheets in the rule's own answer; null when one has a style, tone, format or value this app does not know. */
fun weeklyReportWorkbookSheetsOf(answer: JsonArray): List<WeeklyReportWorkbookSheet>? = answer.map { value ->
    val sheet = value as? JsonObject ?: return null
    WeeklyReportWorkbookSheet(
        name = sheet["name"].textOf() ?: return null,
        widths = (sheet["widths"] as? JsonArray)?.map { it.numberOf() ?: return null } ?: return null,
        rows = (sheet["rows"] as? JsonArray)?.map { row ->
            val style = (row as? JsonObject)?.get("style").textOf()
            WeeklyReportWorkbookRow(
                WeeklyReportWorkbookStyle.entries.firstOrNull { it.word == style } ?: return null,
                ((row as JsonObject)["cells"] as? JsonArray)?.map { workbookCellOf(it) ?: return null } ?: return null,
            )
        } ?: return null,
    )
}

private fun workbookCellOf(value: JsonElement): WeeklyReportWorkbookCell? {
    val cell = value as? JsonObject ?: return value.textOf()?.let { WeeklyReportWorkbookCell.Text(it) }
    if ("value" in cell) {
        val format = cell["format"].textOf()
        return WeeklyReportWorkbookCell.Number(cell["value"].numberOf() ?: return null, WeeklyReportWorkbookCell.Format.entries.firstOrNull { it.word == format } ?: return null)
    }
    val tone = cell["tone"]?.let { word -> WeeklyReportWorkbookCell.Tone.entries.firstOrNull { it.word == word.textOf() } ?: return null }
    return WeeklyReportWorkbookCell.Text(cell["text"].textOf() ?: return null, tone, wrap = cell["wrap"].boolOf() == true)
}

/** `weeklyReportWorkbookMoneyFormat(currencyCode)`: Excel's number format of a money cell, `"£"#,##0.00`. */
suspend fun RulebookEngine.weeklyReportWorkbookMoneyFormat(currencyCode: String): String? =
    call("weeklyReportWorkbookMoneyFormat", args(JsonPrimitive(currencyCode))).valueOrNull().textOf()

/** `weeklyReportPersonName(user, operative)`: how the report names someone (its own fallback words included). */
suspend fun RulebookEngine.weeklyReportPersonName(user: JsonObject?, operative: JsonObject?): String? =
    call("weeklyReportPersonName", args(user ?: JsonNull, operative ?: JsonNull)).valueOrNull().textOf()

/** The report's fixed words (the script's constants), each shown as it is. */
enum class WeeklyReportWords(internal val constant: String) {
    /** The figures could not be worked out. */
    BuildFailed("WEEKLY_REPORT_BUILD_FAILED_MESSAGE"),

    /** Something the report needs could not be read or worked out. */
    GenerateFailed("WEEKLY_REPORT_GENERATE_FAILED_MESSAGE"),
    ExcelFailed("WEEKLY_REPORT_EXCEL_FAILED_MESSAGE"),
    PdfFailed("WEEKLY_REPORT_PDF_FAILED_MESSAGE"),

    // The heading of both files.
    Brand("WEEKLY_REPORT_BRAND"),
    Title("WEEKLY_REPORT_TITLE"),
    PeriodLabel("WEEKLY_REPORT_PERIOD_LABEL"),
    InvoicingPeriodLabel("WEEKLY_REPORT_INVOICING_PERIOD_LABEL"),
    GeneratedLabel("WEEKLY_REPORT_GENERATED_LABEL"),
}

/** One of [WeeklyReportWords] in the rulebook's words. */
suspend fun RulebookEngine.weeklyReportWords(words: WeeklyReportWords): String? = textConstant(words.constant)

/**
 * The pay profile that counts for each person (P495, §8), in [people] order: `personPayProfileIds(person)`, then
 * `personPayProfile(person, profiles)` over the profiles stored under those ids; null for someone with none. [people]
 * carry `id` and `formerUserIds`; [bySubject] are `parsePayProfileDocument` answers by `subjectId`. Null when the engine
 * had no answer.
 */
suspend fun RulebookEngine.personPayProfiles(people: List<JsonObject>, bySubject: Map<String, JsonObject>): List<JsonObject?>? {
    val ids = batchInTrips(people.map { RuleCall("personPayProfileIds", args(it)) })
        .map { answer -> (answer.valueOrNull() as? JsonArray)?.map { it.textOf() ?: return null } ?: return null }
    return batchInTrips(people.mapIndexed { i, person -> RuleCall("personPayProfile", args(person, JsonArray(ids[i].mapNotNull { bySubject[it] }))) })
        .map { answer ->
            when (val value = answer.valueOrNull()) {
                null -> return null
                JsonNull -> null
                else -> value as? JsonObject ?: return null
            }
        }
}

/** `parseFormerPersonDocument(id, data)` for every `deletedPeople` document (§11, 1.59.0). */
suspend fun RulebookEngine.parseFormerPeople(documents: List<StoredDocument>): List<JsonObject>? =
    readEach("parseFormerPersonDocument", documents)
