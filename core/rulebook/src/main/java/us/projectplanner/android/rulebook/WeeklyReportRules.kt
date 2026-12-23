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
 * Not called by a screen yet: the report's timesheet inputs (`timesheetWeeks`, `timesheetSheets`) have no rulebook
 * function (P542), and `weeklyReportGenerateCheck` needs the figures worked out before any section shows. Drawing the
 * PDF and writing the workbook stay in each app (web docs/CANONICAL_ARCHITECTURE.md, 1.143.0): Android draws them from
 * these sections and the Excel rows.
 *
 * iOS twin: none at iOS main cd9b924 (rulebook 1.138.1). iOS builds its report in Swift (`WeeklyReportView.buildExportSections`,
 * `WeeklyReportExportBuilder`).
 */

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.textOf(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.boolOf(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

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
