package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

// Pay in a second company is that company's own (RULEBOOK §7, §8, 1.189.0): somebody whose own company is another one, as
// their timesheet, the Payrun Snapshot and Overtime read them. iOS has no wrapper yet (web's hand-off v1.189.0, steps 2, 5, 7b, 8).

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private suspend fun RulebookEngine.flags(function: String, inputs: List<JsonObject>): List<Boolean>? {
    if (inputs.isEmpty()) return emptyList()
    val answers = batchInTrips(inputs.map { RuleCall(function, args(it)) })
    if (answers.size != inputs.size) return null
    return answers.map { (it.valueOrNull() as? JsonPrimitive)?.takeUnless { v -> v.isString }?.booleanOrNull ?: return null }
}

/**
 * `payKeptInCompanyProfile({ organizationId, homeOrganizationId, privatePay })` for each of [homeOrganizationIds], the companies
 * people's accounts name (as stored; null: none), in order: whether [organizationId] keeps their pay on its own pay profile
 * and rate history. Everybody's while [privatePay] is on, and always that of somebody whose own company is another one. Null:
 * no answer.
 */
suspend fun RulebookEngine.payKeptInCompanyProfiles(organizationId: String, homeOrganizationIds: List<JsonElement?>, privatePay: Boolean): List<Boolean>? =
    flags("payKeptInCompanyProfile", homeOrganizationIds.map { home ->
        JsonObject(mapOf("organizationId" to JsonPrimitive(organizationId), "homeOrganizationId" to (home ?: JsonNull), "privatePay" to JsonPrimitive(privatePay)))
    })

/** [payKeptInCompanyProfiles] of one person. */
suspend fun RulebookEngine.payKeptInCompanyProfile(organizationId: String, homeOrganizationId: JsonElement?, privatePay: Boolean): Boolean? =
    payKeptInCompanyProfiles(organizationId, listOf(homeOrganizationId), privatePay)?.single()

/**
 * `employmentTypeNotChosen({ organizationId, homeOrganizationId, employmentType })` for each `(homeOrganizationId, employment
 * type as stored for this company, null: none)`, in order: nobody chose one here, so it reads `EMPLOYMENT_TYPE_NOT_SET_LABEL`.
 * Only ever of somebody whose own company is another one. Null: no answer.
 */
suspend fun RulebookEngine.employmentTypesNotChosen(organizationId: String, people: List<Pair<JsonElement?, String?>>): List<Boolean>? =
    flags("employmentTypeNotChosen", people.map { (home, type) ->
        JsonObject(mapOf("organizationId" to JsonPrimitive(organizationId), "homeOrganizationId" to (home ?: JsonNull), "employmentType" to JsonPrimitive(type)))
    })

/**
 * `timesheetLinesAsSigned({ lines, sheet, change })`: [lines] (`timesheetPayrollLines`, asked with `otherCompanyPerson`) as the
 * page, its total, the counter-signature's stored copy, the PDF and the export take them: a day signed above 0 that no pay
 * of this company covers keeps the amount it was signed at. [change] is `signedTimesheetChangeForPeriod`'s answer, which is
 * itself asked with today's lines; null: nobody signed, or nothing is compared. Null: no answer.
 */
suspend fun RulebookEngine.timesheetLinesAsSigned(lines: JsonArray, sheet: JsonObject?, change: JsonObject?): JsonArray? =
    call("timesheetLinesAsSigned", args(JsonObject(mapOf("lines" to lines, "sheet" to (sheet ?: JsonNull), "change" to (change ?: JsonNull)))))
        .valueOrNull() as? JsonArray

/**
 * `timesheetRateMissingNote(lines)`: "Rate not set for 2 days, so the total does not include them.", read before anybody signs;
 * [Answered.value] null when every day has a rate. It never stops a signature. Null: no answer.
 */
suspend fun RulebookEngine.timesheetRateMissingNote(lines: JsonArray): Answered<String>? = when (val note = call("timesheetRateMissingNote", args(lines)).valueOrNull()) {
    null -> null
    JsonNull -> Answered(null)
    else -> (note as? JsonPrimitive)?.takeIf { it.isString }?.let { Answered(it.content) }
}

/**
 * `timesheetHoursRateLine(line, currency)` for each of [lines] (`timesheetPayrollLines`), in order: "1.00 day · Rate not set" on a
 * day without a rate here. Null: no answer.
 */
suspend fun RulebookEngine.timesheetHoursRateLines(lines: List<JsonObject>, currency: String): List<String>? {
    if (lines.isEmpty()) return emptyList()
    val answers = batchInTrips(lines.map { RuleCall("timesheetHoursRateLine", args(it, JsonPrimitive(currency))) })
    if (answers.size != lines.size) return null
    return answers.map { (it.valueOrNull() as? JsonPrimitive)?.takeIf { v -> v.isString }?.content ?: return null }
}
