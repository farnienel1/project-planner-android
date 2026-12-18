package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/*
 * Adding a manual annual-leave adjustment (RULEBOOK §4.4 "Manual adjustments", 1.40.0, owner decisions 11 Nov H28–H35;
 * §13 `annual_leave_adjusted`). Web lib/canonical/annualLeaveAdjustments.ts. iOS twins: the `CanonicalBusinessEngine`
 * wrappers of the same names in `Rulebook+AnnualLeaveTeam.swift`, used by `AnnualLeaveAdjustmentForm`
 * (AnnualLeaveAdjustmentViews.swift), `FirebaseBackend.addAnnualLeaveAdjustment` and
 * `NotificationService.notifyAnnualLeaveAdjusted`.
 *
 * Kotlin passes the inputs and reads the answers. A null return means the engine had no answer: nothing is shown or
 * written on a guess. Unlike iOS, no wrapper falls back to its own words or to `false` without an answer.
 */

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun JsonElement?.textOf(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

/**
 * `canAdjustAnnualLeave(viewer, subject, roster)`: an admin (not in operative mode), or one of [subject]'s line
 * managers; never the subject themself, admins included. [viewer] and [subject] are users rows as the reader gave them,
 * [roster] the organisation's users. Null without an answer. iOS: `CanonicalBusinessEngine.canAdjustAnnualLeave`.
 */
suspend fun RulebookEngine.canAdjustAnnualLeave(viewer: JsonObject, subject: JsonObject, roster: List<JsonObject>): Boolean? =
    (call("canAdjustAnnualLeave", args(viewer, subject, JsonArray(roster))).valueOrNull() as? JsonPrimitive)
        ?.takeUnless { it.isString }?.content?.toBooleanStrictOrNull()

/**
 * `annualLeaveAdjustmentValidationError({ days, reason })`: [Answered.value] null when it may be saved, else the
 * rulebook's message (half-day steps, not 0, at most 365 either way, a reason of 1–200 characters). Null without an
 * answer. iOS: `CanonicalBusinessEngine.annualLeaveAdjustmentValidationError`.
 */
suspend fun RulebookEngine.annualLeaveAdjustmentValidationError(days: Double, reason: String): Answered<String>? =
    when (val v = call("annualLeaveAdjustmentValidationError", args(JsonObject(mapOf(
        "days" to JsonPrimitive(days),
        "reason" to JsonPrimitive(reason),
    )))).valueOrNull()) {
        null -> null
        JsonNull -> Answered(null)
        else -> v.textOf()?.let { Answered(it) }
    }

/**
 * `annualLeaveAdjustmentCreateFields({ userId, days, reason, yearKey, createdBy, allowedYearKeys })`: the stored fields
 * of a new `annualLeaveAdjustments/{id}` document (`{ userId, days, reason, yearKey, createdBy }`; the app adds
 * `createdAt` as the server time and the write metadata). [Answered.value] null when the rulebook refuses the input (a
 * year not in [allowedYearKeys], the writer adjusting themself, a refused amount or reason). Null without an answer.
 * iOS: `CanonicalBusinessEngine.annualLeaveAdjustmentCreateFields`.
 */
suspend fun RulebookEngine.annualLeaveAdjustmentCreateFields(
    userId: String,
    days: Double,
    reason: String,
    yearKey: String,
    createdBy: String,
    allowedYearKeys: List<String>,
): Answered<JsonObject>? =
    when (val v = call("annualLeaveAdjustmentCreateFields", args(JsonObject(mapOf(
        "userId" to JsonPrimitive(userId),
        "days" to JsonPrimitive(days),
        "reason" to JsonPrimitive(reason),
        "yearKey" to JsonPrimitive(yearKey),
        "createdBy" to JsonPrimitive(createdBy),
        "allowedYearKeys" to JsonArray(allowedYearKeys.map(::JsonPrimitive)),
    )))).valueOrNull()) {
        null -> null
        JsonNull -> Answered(null)
        else -> (v as? JsonObject)?.let { Answered(it) }
    }

/**
 * `annualLeaveAdjustedRecipients(actor, roster)` (= `companyActivityRecipients`): every active admin outside operative
 * mode, never [actor]. Null without an answer. iOS: `NotificationService.saveCompanyActivityNotice` calls
 * `CanonicalBusinessEngine.companyActivityRecipients`, the same rule.
 */
suspend fun RulebookEngine.annualLeaveAdjustedRecipients(actor: JsonObject, roster: List<JsonObject>): List<String>? =
    (call("annualLeaveAdjustedRecipients", args(actor, JsonArray(roster))).valueOrNull() as? JsonArray)
        ?.map { it.textOf() ?: return null }

/**
 * `annualLeaveAdjustedNoticeText`'s answer: the inbox [title] and [message] (pushed; no reason in them, review r306 #10)
 * and the reason as the row's inbox-only [detail] ("Reason: …"), null when there is none.
 */
data class AnnualLeaveAdjustedText(val title: String, val message: String, val detail: String?)

/**
 * `annualLeaveAdjustedNoticeText({ personName, actorName, days, reason })`: "Lee Manager adjusted Sam Lee's annual leave
 * by +2 days this leave year." Null without an answer. iOS: `CanonicalBusinessEngine.annualLeaveAdjustedNoticeText`.
 */
suspend fun RulebookEngine.annualLeaveAdjustedNoticeText(personName: String, actorName: String, days: Double, reason: String): AnnualLeaveAdjustedText? {
    val o = call("annualLeaveAdjustedNoticeText", args(JsonObject(mapOf(
        "personName" to JsonPrimitive(personName),
        "actorName" to JsonPrimitive(actorName),
        "days" to JsonPrimitive(days),
        "reason" to JsonPrimitive(reason),
    )))).valueOrNull() as? JsonObject ?: return null
    val detail = when (val d = o["detail"]) {
        null, JsonNull -> null
        else -> d.textOf() ?: return null
    }
    return AnnualLeaveAdjustedText(o["title"].textOf() ?: return null, o["message"].textOf() ?: return null, detail)
}

/**
 * `ANNUAL_LEAVE_ADJUSTMENT_NOTE`: what an adjustment does, shown above the form. iOS:
 * `CanonicalBusinessEngine.annualLeaveAdjustmentNote`.
 */
suspend fun RulebookEngine.annualLeaveAdjustmentNote(): String? = textConstant("ANNUAL_LEAVE_ADJUSTMENT_NOTE")

/** `ANNUAL_LEAVE_ADJUSTED_NOTICE_TYPE` (`annual_leave_adjusted`). iOS: the Swift enum `.annualLeaveAdjusted`. */
suspend fun RulebookEngine.annualLeaveAdjustedNoticeType(): String? = textConstant("ANNUAL_LEAVE_ADJUSTED_NOTICE_TYPE")

/**
 * `ANNUAL_LEAVE_ADJUSTMENTS_COLLECTION` (`annualLeaveAdjustments`). iOS:
 * `CanonicalBusinessEngine.annualLeaveAdjustmentsCollection`.
 */
suspend fun RulebookEngine.annualLeaveAdjustmentsCollection(): String? = textConstant("ANNUAL_LEAVE_ADJUSTMENTS_COLLECTION")
