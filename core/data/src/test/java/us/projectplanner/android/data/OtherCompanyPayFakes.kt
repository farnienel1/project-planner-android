package us.projectplanner.android.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

private fun JsonElement?.filled(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.lowercase()?.ifEmpty { null }

/** Another company's person, as `ownCompanyIsAnother` has it: their account names one, and it is not the open one. */
private fun elsewhere(args: JsonArray): Boolean = args[0].jsonObject.let { ask -> ask["homeOrganizationId"].filled().let { it != null && it != ask["organizationId"].filled() } }

/**
 * What the rules on pay in a second company answer (RULEBOOK §8, 1.189.0), as the samples of the contract have it;
 * `OtherCompanyPayRulesTest` asks the real ones. The lines stand as they are: a test of what was signed gives its own answer.
 */
internal val otherCompanyAnswers: Array<Pair<String, (JsonArray) -> JsonElement>> = arrayOf(
    "ownCompanyIsAnother" to { a -> JsonPrimitive(elsewhere(a)) },
    "payKeptInCompanyProfile" to { a -> JsonPrimitive(a[0].jsonObject["privatePay"] == JsonPrimitive(true) || elsewhere(a)) },
    "employmentTypeNotChosen" to { a -> JsonPrimitive(elsewhere(a) && a[0].jsonObject["employmentType"].filled() == null) },
    "timesheetLinesAsSigned" to { a -> a[0].jsonObject.getValue("lines") },
    "timesheetRateMissingNote" to { a ->
        val days = a[0].jsonArray.map { it.jsonObject }.filter { it["rateMissing"] == JsonPrimitive(true) }.map { it["dayKey"] }.distinct().size
        if (days == 0) JsonNull else JsonPrimitive("Rate not set for $days day${if (days == 1) ", so the total does not include it." else "s, so the total does not include them."}")
    },
    "timesheetHoursRateLine" to { a -> JsonPrimitive(if (a[0].jsonObject["rateMissing"] == JsonPrimitive(true)) "1.00 day · Rate not set" else "1.00 day") },
    "EMPLOYMENT_TYPE_NOT_SET_LABEL" to { JsonPrimitive("Not set") },
    "PAY_NOT_READ_MESSAGE" to { JsonPrimitive("This person's pay here could not be read. Check your connection and try again.") },
)
