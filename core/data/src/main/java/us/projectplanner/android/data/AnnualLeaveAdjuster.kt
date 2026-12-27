package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import us.projectplanner.android.data.write.LookBy
import us.projectplanner.android.data.write.NewRecord
import us.projectplanner.android.data.write.NewRecordSave
import us.projectplanner.android.data.write.NewRecordSaver
import us.projectplanner.android.rulebook.AnnualLeaveAdjustmentCopy
import us.projectplanner.android.rulebook.AnnualLeaveAdjustmentSteps
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.NewRecordOutcome
import us.projectplanner.android.rulebook.OfflineAvailability
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.annualLeaveAdjustmentCreateFields
import us.projectplanner.android.rulebook.annualLeaveAdjustmentCopy
import us.projectplanner.android.rulebook.annualLeaveAdjustmentLabel
import us.projectplanner.android.rulebook.annualLeaveAdjustmentPreview
import us.projectplanner.android.rulebook.annualLeaveAdjustmentSaveMessage
import us.projectplanner.android.rulebook.annualLeaveAdjustmentSteps
import us.projectplanner.android.rulebook.annualLeaveAdjustmentSuccessMessage
import us.projectplanner.android.rulebook.annualLeaveAdjustmentTitle
import us.projectplanner.android.rulebook.annualLeaveAdjustmentValidationError
import us.projectplanner.android.rulebook.annualLeaveAdjustmentsCollection
import us.projectplanner.android.rulebook.annualLeaveBalance
import us.projectplanner.android.rulebook.leaveNoteHint
import us.projectplanner.android.rulebook.offlineAvailability
import us.projectplanner.android.rulebook.offlineOnlineOnlyMessage
import us.projectplanner.android.rulebook.parseAnnualLeaveAdjustments
import us.projectplanner.android.rulebook.text

/**
 * What the adjustment form on a Team person's leave page needs (iOS `AnnualLeaveAdjustmentForm` on
 * `OperativeAnnualLeaveCalendarView`), every part the rulebook's. Present only when `canAdjustAnnualLeave(viewer,
 * person, roster)` allows the viewer and the balance has a paid allowance (iOS `canAdjustLeave && summary.hasAllowance`).
 *
 * @property subjectUserId the person's users id (an account: a catalogue person with no account has no form, as iOS).
 * @property yearKey the leave year shown (`annualLeaveBalance(...).yearKey`): the only year offered (`allowedYearKeys`).
 * @property actor the signed-in person as `parseUserDocument` read them (`annualLeaveAdjustedRecipients`' actor).
 * @property actorName who made it, as the adjustments card names them (`annualLeaveAdjustmentAuthorName` on the roster).
 * @property note `ANNUAL_LEAVE_ADJUSTMENT_NOTE`, shown above the form.
 * @property balanceInput the whole `annualLeaveBalance` input the hero was counted with (base, bookings, bank holidays,
 *   adjustments), so "Remaining becomes" is the same rule with one more adjustment ([AnnualLeaveAdjuster.preview]).
 */
data class LeaveAdjustBasis(
    val organizationId: String,
    val uid: String,
    val subjectUserId: String,
    val yearKey: String,
    val actor: JsonObject,
    val actorName: String,
    val note: String,
    val balanceInput: JsonObject,
)

/**
 * The form's live line: [label] `annualLeaveAdjustmentLabel` ("+2 days") and `annualLeaveAdjustmentPreview`'s [text]
 * ("Remaining becomes 23.5 days.", "… — below zero.") with its [belowZero] flag (rulebook 1.131.0, P281).
 */
data class LeaveAdjustPreview(val label: String, val text: String, val belowZero: Boolean)

/**
 * The form's words and steps (rulebook 1.131.0, P281): `ANNUAL_LEAVE_ADJUSTMENT_COPY`, [title]
 * `annualLeaveAdjustmentTitle(personName)` ("Adjust Jo's leave") and the stepper's `ANNUAL_LEAVE_ADJUSTMENT_STEP_DAYS` /
 * `_MIN_DAYS` / `_MAX_DAYS`.
 */
data class LeaveAdjustWords(
    val copy: AnnualLeaveAdjustmentCopy, val title: String, val steps: AnnualLeaveAdjustmentSteps,
    /** `LEAVE_NOTE_HINT`, under the reason (1.192.0). */
    val noteHint: String,
)

/** What saving an adjustment did ([AnnualLeaveAdjuster.save]). */
sealed interface LeaveAdjustResult {
    /**
     * What the server says became of the adjustment (`newRecordSaveOutcome`; RULEBOOK §1 "A save whose answer was lost",
     * 1.186.0). [AnnualLeaveAdjuster.message] has the words. [storedDays]: the days it has. [kept]: this press added
     * nothing, it got the late answer to an earlier one. [successMessage]: `annualLeaveAdjustmentSuccessMessage(personName)`
     * ("Annual leave adjusted for Jo.") for what this press saved (null with no answer).
     */
    data class Answer(
        val outcome: NewRecordOutcome,
        val storedDays: JsonElement? = null,
        val kept: Boolean = false,
        val successMessage: String? = null,
    ) : LeaveAdjustResult {
        internal var onSeen: () -> Unit = {}

        val saved: Boolean get() = outcome == NewRecordOutcome.SAVED || outcome == NewRecordOutcome.OTHER_SAVED

        /** Somebody saw it. Until then the next press for the same person and year gets this answer and adds nothing. */
        fun seen() = onSeen()
    }

    /** `annualLeaveAdjustmentValidationError`'s words; nothing was written. */
    data class Refused(val message: String) : LeaveAdjustResult

    /** `annualLeaveAdjustmentCreateFields` refused the input (iOS "That adjustment could not be saved."). */
    data object NotSaved : LeaveAdjustResult

    /** Offline and the rulebook says this is online only (`OFFLINE_ONLINE_ONLY_MESSAGE`); nothing was written. */
    data class OnlineOnly(val message: String) : LeaveAdjustResult

    /** No rulebook answer: "Couldn't load the rules — try again". */
    data object RulesUnavailable : LeaveAdjustResult

    /** It could not be sent; [message] its words (null: the app's fallback). */
    data class Failed(val message: String?) : LeaveAdjustResult
}

/** Where a saved adjustment hands its admins' notice ([BookingLeaveNotices]; a fake in tests). */
fun interface AnnualLeaveAdjustedNotices {
    suspend fun annualLeaveAdjusted(notice: AnnualLeaveAdjustedNotice): NoticeReport
}

/**
 * One `annual_leave_adjusted` notice (iOS `NotificationService.notifyAnnualLeaveAdjusted`).
 *
 * @property adjustmentId the new adjustment's document id (the rows' de-dupe key, as iOS `annualLeaveAdjusted|{id}`).
 * @property personUserId the person whose leave changed (the row's `relatedId`: tapping opens their leave page).
 */
data class AnnualLeaveAdjustedNotice(
    val organizationId: String,
    val actorUid: String,
    val actor: JsonObject,
    val adjustmentId: String,
    val personUserId: String,
    val personName: String,
    val actorName: String,
    val days: Double,
    val reason: String,
)

/**
 * The manager's annual leave adjustment (parity A63; RULEBOOK §4.4 "Manual adjustments"; iOS
 * `OperativeAnnualLeaveCalendarView.saveAdjustment` → `FirebaseBackend.addAnnualLeaveAdjustment` →
 * `NotificationService.notifyAnnualLeaveAdjusted`). Kotlin decides nothing:
 *
 * - `annualLeaveAdjustmentValidationError` checks the amount and reason; `annualLeaveAdjustmentCreateFields` builds the
 *   stored fields for the leave year shown only (`allowedYearKeys`), never for the writer themself;
 * - whether it may be made offline is `offlineAvailability(`[ACTION]`)` (online only, `OFFLINE_ACTIONS` since 1.131.0);
 * - the form's words, title, steps, "Remaining becomes" line and success message are the rulebook's ([words],
 *   [preview], `annualLeaveAdjustmentSuccessMessage`; 1.131.0, P281);
 * - it is a new document `organizations/{orgId}/{ANNUAL_LEAVE_ADJUSTMENTS_COLLECTION}/{id}`, written whole
 *   (a create, never an update or delete), `createdAt` the server time (RULEBOOK §4.4) and
 *   `writeMetadataFields(uid, 'android')`, through [NewRecordSaver]: one document for one person's leave year until the
 *   answer was seen, so the days are never added twice when an answer is lost;
 * - once the server has it, every admin is told of the days it has ([AnnualLeaveAdjustedNotices]), once, best effort.
 */
class AnnualLeaveAdjuster(
    private val engine: RulebookEngine,
    private val records: NewRecordSaver,
    private val online: StateFlow<Boolean>,
    private val notices: AnnualLeaveAdjustedNotices,
    /** Where a late confirmation's notice is sent; it outlives the screen. */
    private val scope: CoroutineScope,
    /**
     * The server said after the wait that it was not saved, and the form is closed: the app-wide "Change not saved" alert
     * under the person's name ([LateBookingRefusals.refused]), as [BookingSaver] and [SubcontractorBookingSaver] report theirs.
     */
    private val lateRefusal: (LateLeave) -> Unit = {},
) {
    /** `offlineAvailability(ACTION)`: true when the form may save now. Null without an answer. */
    suspend fun maySaveNow(): Boolean? = mayWrite(online.value)

    /**
     * [maySaveNow] as the connection changes (iOS disables the form offline: `isOnline: smartCache.isOnline`), and asked
     * again as the engine's state changes, so a form that once had no answer recovers when the engine becomes ready.
     */
    val maySave: Flow<Boolean?> = combine(online, engine.state) { isOnline, _ -> isOnline }.map { mayWrite(it) }.distinctUntilChanged()

    /** `OFFLINE_ONLINE_ONLY_MESSAGE`, shown under the disabled control. Null without an answer. */
    suspend fun onlineOnlyMessage(): String? = engine.offlineOnlineOnlyMessage()

    private suspend fun mayWrite(isOnline: Boolean): Boolean? {
        val availability = engine.offlineAvailability(ACTION) ?: return null
        return availability == OfflineAvailability.ALLOWED_OFFLINE || isOnline
    }

    /** The form's words for [personName] ([LeaveAdjustWords]). Null when the engine had no answer. */
    suspend fun words(personName: String): LeaveAdjustWords? {
        val copy = engine.annualLeaveAdjustmentCopy() ?: return null
        val title = engine.annualLeaveAdjustmentTitle(personName) ?: return null
        val steps = engine.annualLeaveAdjustmentSteps() ?: return null
        return LeaveAdjustWords(copy, title, steps, engine.leaveNoteHint() ?: return null)
    }

    /**
     * "+2 days" and "Remaining becomes …" for [days] (signed): `annualLeaveAdjustmentPreview({ remaining, days })` with
     * `remaining` the hero's figure (`annualLeaveBalance` over [LeaveAdjustBasis.balanceInput], the input the hero was
     * counted with). Null when the engine had no answer (or gave no line).
     */
    suspend fun preview(basis: LeaveAdjustBasis, days: Double): LeaveAdjustPreview? {
        val label = engine.annualLeaveAdjustmentLabel(JsonPrimitive(days)) ?: return null
        val answer = engine.annualLeaveBalance(basis.balanceInput) ?: return null
        val remaining = (answer["remaining"] as? JsonPrimitive)?.takeUnless { it.isString }?.content?.toDoubleOrNull() ?: return null
        val line = engine.annualLeaveAdjustmentPreview(remaining, days)?.value ?: return null
        return LeaveAdjustPreview(label, line.text, line.belowZero)
    }

    /**
     * What the form says to [answer] (`annualLeaveAdjustmentSaveMessage`): [Answered.value] null when it is plainly saved
     * ([LeaveAdjustResult.Answer.successMessage] then). [typedSince]: the form holds something else by now, and stays open.
     */
    suspend fun message(answer: LeaveAdjustResult.Answer, typedSince: Boolean): Answered<String>? =
        engine.annualLeaveAdjustmentSaveMessage(answer.outcome, answer.storedDays, answer.kept, typedSince)

    /**
     * Saves [days] (signed) with [reason] for [basis]'s person; [personName] is the name the admins' notice shows.
     * [onLater] hears an answer that came after the wait and says whether the form showed it.
     */
    suspend fun save(
        basis: LeaveAdjustBasis,
        personName: String,
        days: Double,
        reason: String,
        onLater: suspend (LeaveAdjustResult.Answer) -> Boolean = { false },
    ): LeaveAdjustResult {
        val problem = engine.annualLeaveAdjustmentValidationError(days, reason) ?: return LeaveAdjustResult.RulesUnavailable
        problem.value?.let { return LeaveAdjustResult.Refused(it) }
        when (maySaveNow()) {
            null -> return LeaveAdjustResult.RulesUnavailable
            false -> return LeaveAdjustResult.OnlineOnly(engine.offlineOnlineOnlyMessage() ?: return LeaveAdjustResult.RulesUnavailable)
            true -> Unit
        }
        val fields = engine.annualLeaveAdjustmentCreateFields(
            userId = basis.subjectUserId,
            days = days,
            reason = reason,
            yearKey = basis.yearKey,
            createdBy = basis.uid,
            // The page's current leave year is the only year offered (iOS review r306 #6).
            allowedYearKeys = listOf(basis.yearKey),
        ) ?: return LeaveAdjustResult.RulesUnavailable
        val set = fields.value ?: return LeaveAdjustResult.NotSaved
        val collection = engine.annualLeaveAdjustmentsCollection() ?: return LeaveAdjustResult.RulesUnavailable
        val org = basis.organizationId.trim()
        if (org.isEmpty() || '/' in org || '/' in collection) return LeaveAdjustResult.RulesUnavailable
        val record = NewRecord(
            form = "${basis.subjectUserId}|${basis.yearKey}",
            folder = "organizations/$org/$collection",
            fields = set,
            uid = basis.uid,
            withMetadata = true,
            serverTimeFields = listOf(CREATED_AT),
            lookBy = LookBy("userId", basis.subjectUserId),
        )
        val answer = records.save(record) { saved ->
            // The days and reason the server has: an earlier press's, when that was the one saved.
            val stored = saved.stored?.let { engine.parseAnnualLeaveAdjustments(listOf(StoredDocument(saved.id, it))) }?.firstOrNull()
            tell(
                AnnualLeaveAdjustedNotice(
                    organizationId = org,
                    actorUid = basis.uid,
                    actor = basis.actor,
                    adjustmentId = saved.id,
                    personUserId = basis.subjectUserId,
                    personName = personName,
                    actorName = basis.actorName,
                    days = (stored?.get("days") as? JsonPrimitive)?.doubleOrNull ?: days,
                    reason = stored?.text("reason") ?: reason,
                ),
            )
        }
        if (answer !is NewRecordSave.Answer) return LeaveAdjustResult.RulesUnavailable
        if (answer.outcome == NewRecordOutcome.UNKNOWN) {
            scope.launch {
                val late = answer.later() ?: return@launch
                if (!onLater(result(late, personName)) && late.outcome == NewRecordOutcome.NOT_SAVED) lateRefusal(LateLeave(basis.uid, org, personName))
            }
        }
        return result(answer, personName)
    }

    private suspend fun result(answer: NewRecordSave.Answer, personName: String): LeaveAdjustResult.Answer =
        LeaveAdjustResult.Answer(
            outcome = answer.outcome,
            storedDays = answer.stored?.get("days"),
            kept = answer.kept,
            successMessage = if (answer.outcome == NewRecordOutcome.SAVED && !answer.kept) engine.annualLeaveAdjustmentSuccessMessage(personName) else null,
        ).also { it.onSeen = answer::seen }

    /** Notices are best effort: one that fails never undoes the save (iOS `await notifyAnnualLeaveAdjusted`, no throw). */
    private suspend fun tell(notice: AnnualLeaveAdjustedNotice) {
        try {
            notices.annualLeaveAdjusted(notice)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            // As iOS: the adjustment is saved; its notice is not retried.
        }
    }

    companion object {
        /** The rulebook action id asked of `offlineAvailability` (`OFFLINE_ACTIONS`, online only since 1.131.0, P280). */
        const val ACTION = "annual_leave.adjust"

        /** RULEBOOK §4.4: "`createdAt` the server time" (iOS `FieldValue.serverTimestamp()`). */
        private const val CREATED_AT = "createdAt"
    }
}

/** The `annualLeaveBalance` input the hero is counted with: [base] plus the person's bookings, bank holidays and adjustments. */
internal fun leaveBalanceInput(base: Map<String, JsonElement>, records: List<JsonObject>, nonWorking: List<String>, adjustments: List<JsonObject>): JsonObject {
    val bookings = records.map { record ->
        JsonObject(listOf("startDayKey", "endDayKey", "timeSlot", "status").mapNotNull { key -> record[key]?.let { key to it } }.toMap())
    }
    val adjustmentRows = adjustments.map {
        JsonObject(mapOf("days" to (it["days"] ?: JsonNull), "yearKey" to (it["yearKey"] ?: JsonNull)))
    }
    return JsonObject(base + mapOf(
        "bookings" to JsonArray(bookings),
        "nonWorkingDayKeys" to JsonArray(nonWorking.map(::JsonPrimitive)),
        "adjustments" to JsonArray(adjustmentRows),
    ))
}
