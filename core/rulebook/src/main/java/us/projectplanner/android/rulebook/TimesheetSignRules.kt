package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

// Signing your own timesheet (parity A65, RULEBOOK §8; web `lib/canonical/timesheetOwnerSign.ts` (P490, P491, P493),
// `timesheetLoadedSheet.ts`, `timesheetPayrollLines.ts`, `timesheetReviewerChanges.ts`, `timesheetRevisionDraft.ts`,
// `timesheetNotices.ts`). Kotlin only passes inputs and returns answers; null means the engine had no answer.

private fun args(vararg values: JsonElement) = JsonArray(values.toList())

private fun options(vararg pairs: Pair<String, JsonElement>) = JsonObject(mapOf(*pairs))

private fun JsonElement?.textList(): List<String>? =
    (this as? JsonArray)?.map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: return null }

private fun JsonObject.flagOrNull(name: String): Boolean? = (this[name] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

// MARK: - The sheet

/**
 * `timesheetLoadedSheet(data, { documentId, timeZone, ownerUserIds, nowMs })`: a stored timesheet document as every app
 * holds it once read, its instants as ISO text. [data] is `{}` when nothing is stored yet: the answer is then the empty
 * sheet a first signature goes on. [nowMs] is only what a missing date reads as. iOS: `TimesheetDraft(from:)` (its own
 * reader; no engine wrapper yet).
 */
suspend fun RulebookEngine.timesheetLoadedSheet(
    data: JsonObject,
    documentId: String,
    timeZone: String,
    ownerUserIds: List<String>,
    nowMs: Long,
): JsonObject? =
    call(
        "timesheetLoadedSheet",
        args(data, options(
            "documentId" to JsonPrimitive(documentId),
            "timeZone" to JsonPrimitive(timeZone),
            "ownerUserIds" to JsonArray(ownerUserIds.map(::JsonPrimitive)),
            "nowMs" to JsonPrimitive(nowMs),
        )),
    ).valueOrNull() as? JsonObject

/**
 * `timesheetSignaturesFrozen(sheet)`: the sheet is exported, read as the security rules' freeze reads it: an export time that an
 * older web build left within a minute of the invoice is not an export. [sheet]: a [timesheetLoadedSheet], or the stored one.
 * `exportedAtStored` says only that something is stored there. iOS: no wrapper yet.
 */
suspend fun RulebookEngine.timesheetSignaturesFrozen(sheet: JsonObject): Boolean? =
    (call("timesheetSignaturesFrozen", args(sheet)).valueOrNull() as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

/** `timesheetSheetIsRevision(sheet)`: a revision (REV N) is priced `decided` for everyone (§8). iOS: `MyTimesheetView.isRevision`. */
suspend fun RulebookEngine.timesheetSheetIsRevision(sheet: JsonObject): Boolean? =
    (call("timesheetSheetIsRevision", args(sheet)).valueOrNull() as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

/** `timesheetPersonSigned(sheet)`: the person's signature is on the sheet. iOS: `draft.operativeSignedAt != nil`. */
suspend fun RulebookEngine.timesheetPersonSigned(sheet: JsonObject): Boolean? =
    (call("timesheetPersonSigned", args(sheet)).valueOrNull() as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

// MARK: - Who may sign now

/** `signedTimesheetActions(change)`, with what signing reads of it. */
data class SignedTimesheetActions(
    /** The signed bookings changed and the sheet waits for the person: "Review and sign again". */
    val personMaySignAgain: Boolean,
    val lineManagerMayCounterSign: Boolean,
    val mayExport: Boolean,
    val mayGenerateInvoice: Boolean,
    /** The next completing signature builds the signed copy afresh from the live bookings. */
    val rebuildSnapshot: Boolean,
)

/**
 * `signedTimesheetActions(change)`, where [change] is `signedTimesheetChangeForPeriod`'s answer ([JsonNull] for a sheet
 * nobody signed). iOS: `CanonicalBusinessEngine.signedTimesheetActions`.
 */
suspend fun RulebookEngine.signedTimesheetActions(change: JsonElement): SignedTimesheetActions? {
    val row = call("signedTimesheetActions", args(change)).valueOrNull() as? JsonObject ?: return null
    return SignedTimesheetActions(
        personMaySignAgain = row.flagOrNull("personMaySignAgain") ?: return null,
        lineManagerMayCounterSign = row.flagOrNull("lineManagerMayCounterSign") ?: return null,
        mayExport = row.flagOrNull("mayExport") ?: return null,
        mayGenerateInvoice = row.flagOrNull("mayGenerateInvoice") ?: return null,
        rebuildSnapshot = row.flagOrNull("rebuildSnapshot") ?: return null,
    )
}

/**
 * `timesheetRevisionDraftState({ sheet, viewerIsReviewer: false, viewerIsSubject: true })`'s `personMaySign`: false while a
 * line manager's revision is still a draft; the screen then says [TIMESHEET_REVISION_DRAFT_REFUSED] and offers no signing.
 * iOS: `CanonicalBusinessEngine.timesheetRevisionDraftState` (`personDraftState.personMaySign`).
 */
suspend fun RulebookEngine.timesheetPersonMaySign(sheet: JsonObject): Boolean? =
    (call(
        "timesheetRevisionDraftState",
        args(options("sheet" to sheet, "viewerIsReviewer" to JsonPrimitive(false), "viewerIsSubject" to JsonPrimitive(true))),
    ).valueOrNull() as? JsonObject)?.flagOrNull("personMaySign")

/** The rulebook constant shown, and the refusal given, while [timesheetPersonMaySign] is false. */
const val TIMESHEET_REVISION_DRAFT_REFUSED = "TIMESHEET_REVISION_DRAFT_REFUSED_MESSAGE"

/**
 * `timesheetReviewerChangesForPerson({ sheet, liveBookings, jobs, roster, timeZone })`: "Changed by your line manager"
 * (`heading`, `summary`, `rows`, `collapsedCount`, `showAllLabel`), no rows when nothing was changed. [sheet] is the
 * loaded sheet, [liveBookings] [timesheetBookingDocuments], [roster] `{ id, firstName, surname }` rows. iOS:
 * `CanonicalBusinessEngine.timesheetReviewerChangesForPerson`.
 */
suspend fun RulebookEngine.timesheetReviewerChangesForPerson(
    sheet: JsonObject,
    liveBookings: JsonArray,
    jobs: List<JsonObject>,
    roster: List<JsonObject>,
    timeZone: String,
): JsonObject? =
    call(
        "timesheetReviewerChangesForPerson",
        args(options(
            "sheet" to sheet,
            "liveBookings" to liveBookings,
            "jobs" to JsonArray(jobs),
            "roster" to JsonArray(roster),
            "timeZone" to JsonPrimitive(timeZone),
        )),
    ).valueOrNull() as? JsonObject

// MARK: - What the signature puts on the sheet

/**
 * `timesheetSignedLiveLines(lines)`: `timesheetPayrollLines`' lines as the signed-bookings record reads them. iOS:
 * `SignedTimesheetChangeInputs.liveLines`.
 */
suspend fun RulebookEngine.timesheetSignedLiveLines(lines: JsonArray): JsonArray? =
    call("timesheetSignedLiveLines", args(lines)).valueOrNull() as? JsonArray

/**
 * `timesheetBookingDocuments(bookings, managerSiteBookings, timeZone)`: the period's stored bookings as that record reads
 * them. The rows are the ones given to `timesheetPayrollLines`. iOS: `SignedTimesheetChangeInputs.bookingDocuments`.
 */
suspend fun RulebookEngine.timesheetBookingDocuments(bookings: JsonArray, managerSiteBookings: JsonArray, timeZone: String): JsonArray? =
    call("timesheetBookingDocuments", args(bookings, managerSiteBookings, JsonPrimitive(timeZone))).valueOrNull() as? JsonArray

/**
 * `signedTimesheetBookingRecord(liveLines, liveBookings)`: the bookings a signature stands for, with their pay. Taken when
 * the sheet is opened to be signed, it is `timesheetSavePlan`'s `bookingsShown` (1.167.0). [liveLines] is
 * [timesheetSignedLiveLines], [liveBookings] [timesheetBookingDocuments]. iOS: `SignedTimesheetChanges.stampSignedBookings`.
 */
suspend fun RulebookEngine.signedTimesheetBookingRecord(liveLines: JsonArray, liveBookings: JsonArray): JsonArray? =
    call("signedTimesheetBookingRecord", args(liveLines, liveBookings)).valueOrNull() as? JsonArray

/** `timesheetSavePlan`'s refusal of a signature under figures the person was not shown (1.167.0, P601). */
const val TIMESHEET_SIGN_CHANGED = "TIMESHEET_SIGN_CHANGED_MESSAGE"

/**
 * `timesheetOwnerSignNext(input)` (P490): the sheet the person's signature saves, for [timesheetSavePlan]'s `next` — their
 * name, picture and signing time, the bookings they signed, and a self-signed person's old line manager signature off.
 * iOS: `CanonicalBusinessEngine.timesheetSignOffWriteFields`, `SignedTimesheetChanges.stampSignedBookings` and
 * `TimesheetApprovalPolicy.applySelfApprovalIfNoLineManager` (`MyTimesheetView.markTimesheetSigned`).
 */
suspend fun RulebookEngine.timesheetOwnerSignNext(
    sheet: JsonObject,
    signedAtMs: Long,
    signedByName: String,
    signatureImageBase64: String,
    liveLines: JsonArray,
    liveBookings: JsonArray,
    selfSigned: Boolean,
): JsonObject? =
    call(
        "timesheetOwnerSignNext",
        args(options(
            "sheet" to sheet,
            "signedAtMs" to JsonPrimitive(signedAtMs),
            "signedByName" to JsonPrimitive(signedByName),
            "signatureImageBase64" to JsonPrimitive(signatureImageBase64),
            "liveLines" to liveLines,
            "liveBookings" to liveBookings,
            "selfSigned" to JsonPrimitive(selfSigned),
        )),
    ).valueOrNull() as? JsonObject

/**
 * `timesheetSelfApproved(sheet, { selfSigned })` (P490): the sheet as it is read by everybody: once somebody whose own signature
 * completes it has signed, a line manager's signature left from when they had one is not on it. Anyone else's sheet, and one they
 * have not signed, is given back as it is. Web asks it of the sheet it has loaded (`TimesheetPeriodPage`); iOS:
 * `TimesheetApprovalPolicy.applySelfApprovalIfNoLineManager`. Only to show: a save is compared with what is stored.
 */
suspend fun RulebookEngine.timesheetSelfApproved(sheet: JsonObject, selfSigned: Boolean): JsonObject? =
    call("timesheetSelfApproved", args(sheet, options("selfSigned" to JsonPrimitive(selfSigned)))).valueOrNull() as? JsonObject

/** What a save does with the signed copy (`timesheetSnapshotStep`). */
data class TimesheetSnapshotStep(val collectLines: Boolean, val rebuildSnapshot: Boolean, val refreshSignedMoney: Boolean)

/** The signature a save puts on the sheet (`timesheetSnapshotStep`'s `action`). */
object TimesheetSnapshotActions {
    const val OWNER_SIGN = "ownerSign"
    const val COUNTER_SIGN = "counterSign"

    /** No signature: a reviewer's decision saved on the sheet. */
    const val SAVE = "save"
}

/**
 * `timesheetSnapshotStep({ sheet, action, bookingsReopened, selfSigned })` (P491): whether this save builds the signed copy,
 * and from what. [bookingsReopened] is [SignedTimesheetActions.rebuildSnapshot]. iOS: `MyTimesheetView.saveToCloud`
 * (`rebuildSnapshot`, `refreshSignedMoney`).
 */
suspend fun RulebookEngine.timesheetSnapshotStep(sheet: JsonObject, action: String, bookingsReopened: Boolean, selfSigned: Boolean): TimesheetSnapshotStep? {
    val row = call(
        "timesheetSnapshotStep",
        args(options(
            "sheet" to sheet,
            "action" to JsonPrimitive(action),
            "bookingsReopened" to JsonPrimitive(bookingsReopened),
            "selfSigned" to JsonPrimitive(selfSigned),
        )),
    ).valueOrNull() as? JsonObject ?: return null
    return TimesheetSnapshotStep(
        collectLines = row.flagOrNull("collectLines") ?: return null,
        rebuildSnapshot = row.flagOrNull("rebuildSnapshot") ?: return null,
        refreshSignedMoney = row.flagOrNull("refreshSignedMoney") ?: return null,
    )
}

/**
 * `timesheetSignedSnapshot(input)` (1.136.0): the signed copy (`weeklyReportOverride`) of a fully signed sheet:
 * `{ override, timestampFields, unchanged, signedCopy }`, or [JsonNull] when the sheet is not fully signed (the save then
 * clears a stored copy). Kotlin null: no answer, nothing is saved. [input] carries `sheet`, `lines`, `approver`, `person`,
 * `approvedAtMs`, `selfSigned`, `policyState`, `timeZone`, `exportedAtStored`, `rebuildSnapshot`, `refreshSignedMoney`.
 * iOS: `TimesheetWeeklyReportOverrideBuilder.applyIfFullyApproved`.
 */
suspend fun RulebookEngine.timesheetSignedSnapshot(input: JsonObject): JsonElement? =
    when (val answer = call("timesheetSignedSnapshot", args(input)).valueOrNull()) {
        is JsonObject, JsonNull -> answer
        else -> null
    }

// MARK: - The "submitted" notice

/**
 * `timesheetSubmittedRecipients(subject, roster)`: who is told a timesheet needs their signature — the person's active line
 * managers, else the admins; nobody when the person signs for themselves, and never the person. iOS:
 * `CanonicalBusinessEngine.timesheetSubmittedRecipients`.
 */
suspend fun RulebookEngine.timesheetSubmittedRecipients(subject: JsonObject, roster: List<JsonObject>): List<String>? =
    call("timesheetSubmittedRecipients", args(subject, JsonArray(roster))).valueOrNull().textList()

/**
 * `timesheetSubmittedNotice({ subject, recipientId, periodStartDayKey, timeZone, revision, signedAtMs })`: the inbox row
 * `{ id, type, title, message, userId, deepLinkUserId, deepLinkWeekStartMs }`. [subject] is the person's users row (`id`, name,
 * `email`: the rule names them). The id is one per signature and recipient, so a retry is the same row. A null
 * [Answered.value]: the rule gives no notice. iOS:
 * `TimesheetSignatureNotices.pendingNoticeId` and `NotificationService.notifyTimesheetSubmitted`.
 */
suspend fun RulebookEngine.timesheetSubmittedNotice(
    subject: JsonObject,
    recipientId: String,
    periodStartDayKey: String,
    timeZone: String,
    revision: Int,
    signedAtMs: Long,
): Answered<JsonObject>? =
    when (val answer = call(
        "timesheetSubmittedNotice",
        args(options(
            "subject" to subject,
            "recipientId" to JsonPrimitive(recipientId),
            "periodStartDayKey" to JsonPrimitive(periodStartDayKey),
            "timeZone" to JsonPrimitive(timeZone),
            "revision" to JsonPrimitive(revision),
            "signedAtMs" to JsonPrimitive(signedAtMs),
        )),
    ).valueOrNull()) {
        is JsonObject -> Answered(answer)
        JsonNull -> Answered(null)
        else -> null
    }
