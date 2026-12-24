package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull

// A line manager reviewing and signing off somebody's timesheet (parity A67, RULEBOOK §8, §13; web `lib/canonical`
// `timesheetPeriod.ts`, `timesheetReviewBookingWrites.ts`, `timesheetLateExtras.ts`, `timesheetManagerChanges.ts`,
// `timesheetBookingChanges.ts`, `notificationRecipients.ts`). Kotlin only passes inputs and returns answers; null means
// the engine had no answer.

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun options(vararg pairs: Pair<String, JsonElement>) = JsonObject(mapOf(*pairs))

private fun JsonElement?.flagAnswer(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

private fun JsonElement?.numberAnswer(): Double? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull

private fun JsonElement?.textAnswer(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private suspend fun RulebookEngine.each(function: String, rows: List<JsonArray>, perTrip: Int = READ_EACH_PER_TRIP): List<JsonElement>? {
    if (rows.isEmpty()) return emptyList()
    val answers = batchInTrips(rows.map { RuleCall(function, it) }, perTrip)
    if (answers.size != rows.size) return null
    return answers.map { (it as? RuleAnswer.Value)?.json ?: return null }
}

// MARK: - The signature

/**
 * `timesheetSignOffWriteFields({ role: 'manager', signedAtMs, signedByName, signedByUserId, signatureImageBase64 })`'s `set`:
 * the line manager's signature as the sheet holds it (`managerSignedAt` in epoch ms, their name, id and picture, and
 * `approvedAt` / `approvedByName`). It goes on the sheet given to [timesheetSavePlan]. iOS:
 * `CanonicalBusinessEngine.timesheetSignOffWriteFields` (the review page's sign sheet).
 */
suspend fun RulebookEngine.timesheetManagerSignOffFields(
    signedAtMs: Long, signedByName: String, signedByUserId: String, signatureImageBase64: String,
): JsonObject? =
    (call(
        "timesheetSignOffWriteFields",
        args(options(
            "role" to JsonPrimitive("manager"),
            "signedAtMs" to JsonPrimitive(signedAtMs),
            "signedByName" to JsonPrimitive(signedByName),
            "signedByUserId" to JsonPrimitive(signedByUserId),
            "signatureImageBase64" to JsonPrimitive(signatureImageBase64),
        )),
    ).valueOrNull() as? JsonObject)?.get("set") as? JsonObject

/** `timesheetLineManagerSigned(sheet)`: a line manager's signature is on the sheet. iOS: `managerHasSigned`. */
suspend fun RulebookEngine.timesheetLineManagerSigned(sheet: JsonObject): Boolean? =
    call("timesheetLineManagerSigned", args(sheet)).valueOrNull().flagAnswer()

// MARK: - The labour lines

/** `timesheetLabourLineReviewActions({ sheet, line })`: which of ✓ (as it is), ✕ (remove the booking) and ⚙ (change it) a line has. */
data class TimesheetLabourLineActions(val approve: Boolean, val removeBooking: Boolean, val editBooking: Boolean)

/**
 * `timesheetLabourLineReviewActions({ sheet, line })` for each of [lines] (`timesheetPayrollLines`' own): none on an exported
 * sheet, a PAYE day or leave. Whether the viewer reviews this person is not in it. iOS:
 * `CanonicalBusinessEngine.timesheetLabourLineReviewActions` (`Rulebook+TimesheetReviewBooking.swift`).
 */
suspend fun RulebookEngine.timesheetLabourLineReviewActions(sheet: JsonObject, lines: List<JsonObject>): List<TimesheetLabourLineActions>? =
    each("timesheetLabourLineReviewActions", lines.map { args(options("sheet" to sheet, "line" to it)) }, tripSizeCarrying(sheet))?.map {
        val row = it as? JsonObject ?: return null
        TimesheetLabourLineActions(
            approve = row["approve"].flagAnswer() ?: return null,
            removeBooking = row["removeBooking"].flagAnswer() ?: return null,
            editBooking = row["editBooking"].flagAnswer() ?: return null,
        )
    }

/** One line's own amount, what its decision pays (`timesheetEntryEffectiveAmount`) and that decision ('' for none). */
data class ReviewedAmount(val amount: Double, val paid: Double, val decision: String)

/** What a reviewed line shows: its amount, and the old one struck through beside it ([was], or null). */
data class ReviewedAmountShown(val amount: Double, val was: Double?)

/**
 * `timesheetLineAmountShown({ amount, paidAmount, decision, decisionsApply })` for each of [lines]: a declined line shows 0
 * and an edited one its new amount, each with the old one beside it. iOS: `TimesheetAdjustedAmountText`.
 */
suspend fun RulebookEngine.reviewedLineAmounts(lines: List<ReviewedAmount>, decisionsApply: Boolean): List<ReviewedAmountShown>? =
    each("timesheetLineAmountShown", lines.map {
        args(options(
            "amount" to JsonPrimitive(it.amount),
            "paidAmount" to JsonPrimitive(it.paid),
            "decision" to JsonPrimitive(it.decision),
            "decisionsApply" to JsonPrimitive(decisionsApply),
        ))
    })?.map {
        val row = it as? JsonObject ?: return null
        ReviewedAmountShown(row["amount"].numberAnswer() ?: return null, row["was"].numberAnswer())
    }

/** `formatTimesheetHours(hours)`: "8", "37.50". iOS: `CanonicalBusinessEngine.formatTimesheetHours`. */
suspend fun RulebookEngine.formatTimesheetHours(hours: Double): String? =
    call("formatTimesheetHours", args(JsonPrimitive(hours)), memo = true).valueOrNull().textAnswer()

// MARK: - Late extras (added after sign-off)

/**
 * `timesheetLateExtraReviewable({ state }, { exported })`: whether a reviewer may decide this late extra: never an ignored
 * one, never on an exported sheet. iOS: `CanonicalBusinessEngine.timesheetLateExtraReviewable`
 * (`Rulebook+TimesheetLateExtras.swift`).
 */
suspend fun RulebookEngine.timesheetLateExtraReviewable(state: String, exported: Boolean): Boolean? =
    call("timesheetLateExtraReviewable", args(options("state" to JsonPrimitive(state)), options("exported" to JsonPrimitive(exported))), memo = true)
        .valueOrNull().flagAnswer()

/**
 * `timesheetLateExtraLabel({ state, reason })`: where one late extra stands, in words; a null [Answered.value]: nothing to say.
 * iOS: `CanonicalBusinessEngine.timesheetLateExtraLabel(state:reason:)`.
 */
suspend fun RulebookEngine.reviewedLateExtraLabel(state: String, reason: String?): Answered<String>? =
    when (val answer = call(
        "timesheetLateExtraLabel",
        args(options("state" to JsonPrimitive(state), "reason" to (reason?.let(::JsonPrimitive) ?: JsonNull))),
    ).valueOrNull()) {
        JsonNull -> Answered(null)
        is JsonPrimitive -> if (answer.isString) Answered(answer.content) else null
        else -> null
    }

/**
 * `timesheetLateExtrasSummary(sheet, { exportedAtStored })`'s `pending`: how many late extras wait for a decision. [sheet] is
 * the stored sheet. iOS: `CanonicalBusinessEngine.timesheetLateExtrasSummary(…).pending`.
 */
suspend fun RulebookEngine.timesheetLateExtrasPending(sheet: JsonObject, documentId: String, exportedAtStored: Boolean): Int? =
    ((call(
        "timesheetLateExtrasSummary",
        args(sheet, options("exportedAtStored" to JsonPrimitive(exportedAtStored), "sheetDocId" to JsonPrimitive(documentId))),
    ).valueOrNull() as? JsonObject)?.get("pending") as? JsonPrimitive)?.intOrNull

/**
 * `timesheetSnapshotMoneyRowsCurrent(sheet, rows, { exportedAtStored, sheetDocId })`: the signed copy's money [rows] as they
 * count now (a late extra's row only while it is still approved at that amount). iOS: the same name
 * (`TimesheetLateExtrasSupport.draftWithCurrentLateRows`).
 */
suspend fun RulebookEngine.timesheetSnapshotMoneyRowsCurrent(sheet: JsonObject, rows: JsonArray, documentId: String, exportedAtStored: Boolean): JsonArray? =
    call(
        "timesheetSnapshotMoneyRowsCurrent",
        args(sheet, rows, options("exportedAtStored" to JsonPrimitive(exportedAtStored), "sheetDocId" to JsonPrimitive(documentId))),
    ).valueOrNull() as? JsonArray

// MARK: - The notice to the person

/**
 * `timesheetSignedRecipients(subject, signer, roster)`: who is told a timesheet was signed off (the person, unless they are
 * the signer). iOS: `CanonicalBusinessEngine.timesheetSignedRecipients` (`Rulebook+NotificationRecipients.swift`).
 */
suspend fun RulebookEngine.timesheetSignedRecipients(subject: JsonObject, signer: JsonObject, roster: List<JsonObject>): List<String>? =
    (call("timesheetSignedRecipients", args(subject, signer, JsonArray(roster))).valueOrNull() as? JsonArray)
        ?.map { it.textAnswer() ?: return null }

/** A notice's words. */
data class NoticeWords(val title: String, val message: String)

/**
 * `timesheetSignedNoticeText({ signedByName, changedByReviewer, payChanged })`. iOS:
 * `CanonicalBusinessEngine.timesheetSignedNoticeText`.
 */
suspend fun RulebookEngine.timesheetSignedNoticeText(signedByName: String, changedByReviewer: Boolean, payChanged: Boolean): NoticeWords? {
    val row = call(
        "timesheetSignedNoticeText",
        args(options(
            "signedByName" to JsonPrimitive(signedByName),
            "changedByReviewer" to JsonPrimitive(changedByReviewer),
            "payChanged" to JsonPrimitive(payChanged),
        )),
    ).valueOrNull() as? JsonObject ?: return null
    return NoticeWords(row["title"].textAnswer() ?: return null, row["message"].textAnswer() ?: return null)
}

/**
 * `timesheetSheetChangedByReviewer(sheet)`: the reviewer changed bookings from this sheet's review under the person's
 * current signature. [sheet] is `timesheetLoadedSheet`'s. iOS: `CanonicalBusinessEngine.timesheetSheetChangedByReviewer`.
 */
suspend fun RulebookEngine.timesheetSheetChangedByReviewer(sheet: JsonObject): Boolean? =
    call("timesheetSheetChangedByReviewer", args(sheet)).valueOrNull().flagAnswer()

/** The rulebook constant with the type of the "signed off" notice (`timesheet_signed_by_manager`). */
const val TIMESHEET_SIGNED_NOTICE_TYPE = "TIMESHEET_SIGNED_NOTICE_TYPE"

/**
 * `timesheetNotificationDedupeKey({ type, subjectId, periodStartDayKey, timeZone, revision, signedAtMs })`: the key a signed
 * notice's row id is made from (`notificationDocumentId`), one per signature. A null [Answered.value]: no such notice. iOS:
 * `NotificationService.notifyTimesheetSignedByManager` (its own key builder).
 */
suspend fun RulebookEngine.timesheetSignedNoticeKey(
    type: String, subjectId: String, periodStartDayKey: String, timeZone: String, revision: Int, signedAtMs: Long,
): Answered<String>? =
    when (val answer = call(
        "timesheetNotificationDedupeKey",
        args(options(
            "type" to JsonPrimitive(type),
            "subjectId" to JsonPrimitive(subjectId),
            "periodStartDayKey" to JsonPrimitive(periodStartDayKey),
            "timeZone" to JsonPrimitive(timeZone),
            "revision" to JsonPrimitive(revision),
            "signedAtMs" to JsonPrimitive(signedAtMs),
        )),
    ).valueOrNull()) {
        JsonNull -> Answered(null)
        is JsonPrimitive -> if (answer.isString) Answered(answer.content) else null
        else -> null
    }
