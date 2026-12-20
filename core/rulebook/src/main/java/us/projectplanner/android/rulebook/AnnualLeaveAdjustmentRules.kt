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

// Rulebook 1.131.0 (Android P280, P281; RULEBOOK §4.4 "Manual adjustments", §13). iOS twins: none yet (iOS hand-off
// v1.131.0); iOS still has these words and steps in Swift (`AnnualLeaveAdjustmentForm`,
// `OperativeAnnualLeaveCalendarView.saveAdjustment`, `NotificationService.notifyAnnualLeaveAdjusted`).

/**
 * `ANNUAL_LEAVE_ADJUSTMENT_COPY`: the form's words, as given — `heading`, `addDays`, `takeOffDays`, `reasonLabel`,
 * `save`, `saving`, `failed`, `successTitle`.
 */
data class AnnualLeaveAdjustmentCopy(
    val heading: String,
    val addDays: String,
    val takeOffDays: String,
    val reasonLabel: String,
    val save: String,
    val saving: String,
    val failed: String,
    val successTitle: String,
)

/** `ANNUAL_LEAVE_ADJUSTMENT_COPY`. Null without an answer, or when any word is missing. */
suspend fun RulebookEngine.annualLeaveAdjustmentCopy(): AnnualLeaveAdjustmentCopy? {
    val o = constant("ANNUAL_LEAVE_ADJUSTMENT_COPY").valueOrNull() as? JsonObject ?: return null
    return AnnualLeaveAdjustmentCopy(
        heading = o["heading"].textOf() ?: return null,
        addDays = o["addDays"].textOf() ?: return null,
        takeOffDays = o["takeOffDays"].textOf() ?: return null,
        reasonLabel = o["reasonLabel"].textOf() ?: return null,
        save = o["save"].textOf() ?: return null,
        saving = o["saving"].textOf() ?: return null,
        failed = o["failed"].textOf() ?: return null,
        successTitle = o["successTitle"].textOf() ?: return null,
    )
}

/** `annualLeaveAdjustmentTitle(personName)`: "Adjust Jo's leave" (the heading without a name). Null without an answer. */
suspend fun RulebookEngine.annualLeaveAdjustmentTitle(personName: String?): String? =
    call("annualLeaveAdjustmentTitle", args(personName?.let(::JsonPrimitive) ?: JsonNull)).valueOrNull().textOf()

/** `annualLeaveAdjustmentSuccessMessage(personName)`: "Annual leave adjusted for Jo.". Null without an answer. */
suspend fun RulebookEngine.annualLeaveAdjustmentSuccessMessage(personName: String?): String? =
    call("annualLeaveAdjustmentSuccessMessage", args(personName?.let(::JsonPrimitive) ?: JsonNull)).valueOrNull().textOf()

/** The stepper's half-day steps: `ANNUAL_LEAVE_ADJUSTMENT_STEP_DAYS`, `_MIN_DAYS` and `_MAX_DAYS`, as given. */
data class AnnualLeaveAdjustmentSteps(val step: Double, val min: Double, val max: Double)

/** The three step constants in one trip. Null without an answer. */
suspend fun RulebookEngine.annualLeaveAdjustmentSteps(): AnnualLeaveAdjustmentSteps? {
    val names = listOf("ANNUAL_LEAVE_ADJUSTMENT_STEP_DAYS", "ANNUAL_LEAVE_ADJUSTMENT_MIN_DAYS", "ANNUAL_LEAVE_ADJUSTMENT_MAX_DAYS")
    val answers = batch(names.map { RuleCall(it, JsonArray(emptyList()), constant = true) })
    val values = answers.map { (it.valueOrNull() as? JsonPrimitive)?.takeUnless { p -> p.isString }?.content?.toDoubleOrNull() ?: return null }
    return AnnualLeaveAdjustmentSteps(step = values[0], min = values[1], max = values[2])
}

/**
 * `annualLeaveAdjustmentPreview`'s answer: [after] the days left after the adjustment (to the half day), [belowZero]
 * and [text] ("Remaining becomes 23.5 days.", "Remaining becomes −1 day — below zero.").
 */
data class AnnualLeaveAdjustmentPreview(val after: Double, val belowZero: Boolean, val text: String)

/**
 * `annualLeaveAdjustmentPreview({ remaining, days })`. `Answered(null)`: the rulebook gave no line (a figure missing).
 * Null without an answer.
 */
suspend fun RulebookEngine.annualLeaveAdjustmentPreview(remaining: Double, days: Double): Answered<AnnualLeaveAdjustmentPreview>? =
    when (val v = call("annualLeaveAdjustmentPreview", args(JsonObject(mapOf(
        "remaining" to JsonPrimitive(remaining),
        "days" to JsonPrimitive(days),
    )))).valueOrNull()) {
        null -> null
        JsonNull -> Answered(null)
        is JsonObject -> {
            val after = (v["after"] as? JsonPrimitive)?.takeUnless { it.isString }?.content?.toDoubleOrNull() ?: return null
            val belowZero = (v["belowZero"] as? JsonPrimitive)?.takeUnless { it.isString }?.content?.toBooleanStrictOrNull() ?: return null
            Answered(AnnualLeaveAdjustmentPreview(after, belowZero, v["text"].textOf() ?: return null))
        }
        else -> null
    }

/**
 * `annualLeaveAdjustedNotices({ adjustmentId, personId, days, reason, personName, actorName, organizationId, actorUserId,
 * actorEmail, roster })`: every admin's inbox row whole (`companyActivityNoticeRows`: id from
 * `annualLeaveAdjusted|{adjustmentId}|{recipient}`, words, type, `relatedId` the person, the reason as `detail`), never
 * the actor. Each row is a `notificationCreateDocument` input. Null without an answer.
 */
suspend fun RulebookEngine.annualLeaveAdjustedNotices(
    adjustmentId: String,
    personId: String,
    days: Double,
    reason: String,
    personName: String,
    actorName: String,
    organizationId: String,
    actorUserId: String,
    actorEmail: String?,
    roster: List<JsonObject>,
): List<JsonObject>? =
    (call("annualLeaveAdjustedNotices", args(JsonObject(mapOf(
        "adjustmentId" to JsonPrimitive(adjustmentId),
        "personId" to JsonPrimitive(personId),
        "days" to JsonPrimitive(days),
        "reason" to JsonPrimitive(reason),
        "personName" to JsonPrimitive(personName),
        "actorName" to JsonPrimitive(actorName),
        "organizationId" to JsonPrimitive(organizationId),
        "actorUserId" to JsonPrimitive(actorUserId),
        "actorEmail" to (actorEmail?.let(::JsonPrimitive) ?: JsonNull),
        "roster" to JsonArray(roster),
    )))).valueOrNull() as? JsonArray)?.map { it as? JsonObject ?: return null }
