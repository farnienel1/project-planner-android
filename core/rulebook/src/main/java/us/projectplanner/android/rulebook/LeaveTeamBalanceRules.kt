package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/*
 * The rules behind one person's leave balance, asked for a whole Team at once (Annual leave → Team, parity A62): the same
 * calls as [annualLeaveBalance] and the others make for one person, sent in as few trips as the engine takes. Every
 * answer comes back in the order asked; null when any had none, so a list is never shorter than what was asked.
 */

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

/** [canViewAnnualLeaveAdjustments] for each of [subjects]. iOS: `CanonicalBusinessEngine.canViewAnnualLeaveAdjustments`. */
suspend fun RulebookEngine.canViewAnnualLeaveAdjustmentsEach(viewer: JsonObject, subjects: List<JsonObject>, roster: List<JsonObject>): List<Boolean>? {
    if (subjects.isEmpty()) return emptyList()
    val rosterJson = JsonArray(roster)
    return batchInTrips(subjects.map { RuleCall("canViewAnnualLeaveAdjustments", args(viewer, it, rosterJson)) }, TripSize.carrying(viewer, rosterJson))
        .map { (it.valueOrNull() as? JsonPrimitive)?.takeUnless { v -> v.isString }?.booleanOrNull ?: return null }
}

/** [personPayProfileIds] for each of [people]: whose `payProfiles` document may hold their pay, in the order they are tried. */
suspend fun RulebookEngine.personPayProfileIdsEach(people: List<JsonObject>): List<List<String>>? {
    if (people.isEmpty()) return emptyList()
    return batchInTrips(people.map { RuleCall("personPayProfileIds", args(it)) }).map { answer ->
        (answer.valueOrNull() as? JsonArray)?.map { it.asText() ?: return null } ?: return null
    }
}

/** [leaveOperativeRowIdForAccount] for each of [accounts] (`{ id, email }`): the id of their `operatives` row, or null in its place for none. */
suspend fun RulebookEngine.leaveOperativeRowIdsForAccounts(accounts: List<JsonObject>, operatives: List<JsonObject>): List<String?>? {
    if (accounts.isEmpty()) return emptyList()
    val rows = JsonArray(operatives)
    return batchInTrips(accounts.map { RuleCall("leaveOperativeRowIdForAccount", args(JsonObject(mapOf("account" to it, "operatives" to rows)))) }, TripSize.carrying(rows))
        .map { answer ->
            when (val value = answer.valueOrNull()) {
                null -> return null
                JsonNull -> null
                else -> value.asText() ?: return null
            }
        }
}

/** [annualLeaveEmploymentInput] for each of [inputs]; `JsonNull` in its place when the pay record is unreadable. */
suspend fun RulebookEngine.annualLeaveEmploymentInputs(inputs: List<JsonObject>): List<JsonElement>? {
    if (inputs.isEmpty()) return emptyList()
    return batchInTrips(inputs.map { RuleCall("annualLeaveEmploymentInput", args(it)) }).map { answer ->
        when (val value = answer.valueOrNull()) {
            JsonNull -> JsonNull
            is JsonObject -> value
            else -> return null
        }
    }
}

/** [annualLeaveBankHolidayRange] for each of [inputs]. */
suspend fun RulebookEngine.annualLeaveBankHolidayRanges(inputs: List<JsonObject>): List<JsonObject>? {
    if (inputs.isEmpty()) return emptyList()
    return batchInTrips(inputs.map { RuleCall("annualLeaveBankHolidayRange", args(it)) }).map { it.valueOrNull() as? JsonObject ?: return null }
}

/** [annualLeaveBalance] for each of [inputs]. iOS: `CanonicalBusinessEngine.annualLeaveBalanceFull`, person by person. */
suspend fun RulebookEngine.annualLeaveBalances(inputs: List<JsonObject>): List<JsonObject>? {
    if (inputs.isEmpty()) return emptyList()
    return batchInTrips(inputs.map { RuleCall("annualLeaveBalance", args(it)) }).map { it.valueOrNull() as? JsonObject ?: return null }
}

/** [leaveAllowanceDaysText] for each of [days]: "3", "2.5". */
suspend fun RulebookEngine.leaveAllowanceDaysTexts(days: List<Double>): List<String>? {
    if (days.isEmpty()) return emptyList()
    return batchInTrips(days.map { RuleCall("leaveAllowanceDaysText", args(JsonPrimitive(it))) }).map { it.valueOrNull().asText() ?: return null }
}
