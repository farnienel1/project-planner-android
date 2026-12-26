package us.projectplanner.android.data

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.LeaveDaysCheck
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.addUserLeaveDaysCheck
import us.projectplanner.android.rulebook.parseAnnualLeaveDefaults
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.validateLeaveYearMonths

/**
 * A person's own leave figures as `parseUserDocument` read them, with the organisation's defaults where they store none
 * (iOS `AppUser.annualLeaveDaysPerYear` and the three beside it, `employmentStartDate`).
 */
data class LeaveEntitlement(
    val daysPerYear: Double,
    val startMonth: Int,
    val endMonth: Int,
    val carriesOver: Boolean,
    /** The day they started (`YYYY-MM-DD`), or null. */
    val startDayKey: String?,
) {
    companion object {
        /** Null when the reader gave no figure: there is nothing to edit then. */
        fun of(person: JsonObject): LeaveEntitlement? {
            fun value(name: String) = (person[name] as? JsonPrimitive)?.takeUnless { it.isString }
            return LeaveEntitlement(
                daysPerYear = value("annualLeaveDaysPerYear")?.doubleOrNull ?: return null,
                startMonth = value("annualLeaveYearStartMonth")?.intOrNull ?: return null,
                endMonth = value("annualLeaveYearEndMonth")?.intOrNull ?: return null,
                carriesOver = value("annualLeaveCarriesOver")?.booleanOrNull == true,
                startDayKey = person.text("employmentStartDayKey")?.trim()?.ifEmpty { null },
            )
        }
    }
}

/**
 * What Edit user changed of [LeaveEntitlement] (iOS `AnnualLeaveEntitlementDraft.editedFields(since:)`): a null field was
 * not touched and is neither checked nor written, so a stored 0 nobody touched never stops a save.
 */
data class LeaveEntitlementChange(
    /** Days per year as typed. */
    val daysText: String? = null,
    val startMonth: Int? = null,
    val endMonth: Int? = null,
    val carriesOver: Boolean? = null,
    /** The start date picked, or `Answered(null)` when it was cleared. */
    val startDay: Answered<String>? = null,
) {
    val any: Boolean get() = this != LeaveEntitlementChange()
}

/** The `users/{uid}` fields a [LeaveEntitlementChange] writes, or the sentence that refuses it. */
internal sealed interface LeaveEntitlementFields {
    data class Fields(val next: Map<String, JsonElement>) : LeaveEntitlementFields
    data class Refused(val message: String) : LeaveEntitlementFields
}

/**
 * The checks and fields of [change] over the figures loaded ([current]), as iOS `EditUserView.saveChanges`: days read and
 * checked by `addUserLeaveDaysCheck` (1.188.0, point 136: a comma as a point; 0 to 365; blank or words are the company's
 * days, from its stored [companyDefaults]), months checked by
 * `validateLeaveYearMonths` only when this save changes them. Only what changed is a field, so a figure shown from the
 * organisation's defaults is never written (what `annualLeavePendingOmitFields` guards where the whole record is sent).
 * The start date is stored as its day, or removed when cleared. Null: no rulebook answer.
 */
internal suspend fun leaveEntitlementFields(
    engine: RulebookEngine,
    current: LeaveEntitlement,
    change: LeaveEntitlementChange,
    companyDefaults: JsonObject?,
): LeaveEntitlementFields? {
    val next = LinkedHashMap<String, JsonElement>()
    if (change.startMonth != null || change.endMonth != null) {
        val error = engine.validateLeaveYearMonths(change.startMonth ?: current.startMonth, change.endMonth ?: current.endMonth) ?: return null
        error.value?.let { return LeaveEntitlementFields.Refused(it) }
        change.startMonth?.let { next[LEAVE_START_MONTH] = JsonPrimitive(it) }
        change.endMonth?.let { next[LEAVE_END_MONTH] = JsonPrimitive(it) }
    }
    change.daysText?.let { typed ->
        val company = (engine.parseAnnualLeaveDefaults(companyDefaults)?.get("daysPerYear") as? JsonPrimitive)?.doubleOrNull ?: return null
        when (val check = engine.addUserLeaveDaysCheck(typed, company) ?: return null) {
            is LeaveDaysCheck.Refused -> return LeaveEntitlementFields.Refused(check.message)
            is LeaveDaysCheck.Days -> next[LEAVE_DAYS] = JsonPrimitive(check.days)
        }
    }
    change.carriesOver?.let { next[LEAVE_CARRIES_OVER] = JsonPrimitive(it) }
    change.startDay?.let { next[EMPLOYMENT_START] = it.value?.let(::JsonPrimitive) ?: JsonNull }
    return LeaveEntitlementFields.Fields(next)
}

private const val LEAVE_DAYS = "annualLeaveDaysPerYear"
private const val LEAVE_START_MONTH = "annualLeaveYearStartMonth"
private const val LEAVE_END_MONTH = "annualLeaveYearEndMonth"
private const val LEAVE_CARRIES_OVER = "annualLeaveCarriesOver"
private const val EMPLOYMENT_START = "employmentStartDate"
