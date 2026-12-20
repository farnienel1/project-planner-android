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
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.rulebook.AnnualLeaveAdjustmentCopy
import us.projectplanner.android.rulebook.AnnualLeaveAdjustmentSteps
import us.projectplanner.android.rulebook.OfflineAvailability
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.annualLeaveAdjustmentCreateFields
import us.projectplanner.android.rulebook.annualLeaveAdjustmentCopy
import us.projectplanner.android.rulebook.annualLeaveAdjustmentLabel
import us.projectplanner.android.rulebook.annualLeaveAdjustmentPreview
import us.projectplanner.android.rulebook.annualLeaveAdjustmentSteps
import us.projectplanner.android.rulebook.annualLeaveAdjustmentSuccessMessage
import us.projectplanner.android.rulebook.annualLeaveAdjustmentTitle
import us.projectplanner.android.rulebook.annualLeaveAdjustmentValidationError
import us.projectplanner.android.rulebook.annualLeaveAdjustmentsCollection
import us.projectplanner.android.rulebook.annualLeaveBalance
import us.projectplanner.android.rulebook.offlineAvailability
import us.projectplanner.android.rulebook.offlineOnlineOnlyMessage
import us.projectplanner.android.rulebook.pendingSyncMessage
import java.util.UUID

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
data class LeaveAdjustWords(val copy: AnnualLeaveAdjustmentCopy, val title: String, val steps: AnnualLeaveAdjustmentSteps)

/** What saving an adjustment did ([AnnualLeaveAdjuster.save]). */
sealed interface LeaveAdjustResult {
    /**
     * Written. [pendingSync]: Firestore holds it past its wait; the admins are told once the server confirms it, and a
     * late refusal raises the app's "Change not saved" alert ([LateRefusals]). [pendingMessage] is the rulebook's
     * `PENDING_SYNC_MESSAGE` for a held write (null with no answer, or when not held). [successMessage] is
     * `annualLeaveAdjustmentSuccessMessage(personName)` ("Annual leave adjusted for Jo.") once the server has it (null
     * with no answer, or when held).
     */
    data class Saved(val pendingSync: Boolean, val pendingMessage: String? = null, val successMessage: String? = null) : LeaveAdjustResult

    /** `annualLeaveAdjustmentValidationError`'s words; nothing was written. */
    data class Refused(val message: String) : LeaveAdjustResult

    /** `annualLeaveAdjustmentCreateFields` refused the input (iOS "That adjustment could not be saved."). */
    data object NotSaved : LeaveAdjustResult

    /** Offline and the rulebook says this is online only (`OFFLINE_ONLINE_ONLY_MESSAGE`); nothing was written. */
    data class OnlineOnly(val message: String) : LeaveAdjustResult

    /** No rulebook answer: "Couldn't load the rules — try again". */
    data object RulesUnavailable : LeaveAdjustResult

    /** The server refused it or it could not be sent; [message] its words (null: the app's fallback). */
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
 * - it is a new document `organizations/{orgId}/{ANNUAL_LEAVE_ADJUSTMENTS_COLLECTION}/{new id}`, written whole with
 *   [FirestoreWriter.create] (a create, never an update or delete), `createdAt` the server time (RULEBOOK §4.4) and
 *   `writeMetadataFields(uid, 'android')`. The rulebook has no create builder for it (`annualLeaveAdjustmentCreateFields`
 *   gives fields, not a `CreateDocument`), so [FirestoreWriter.createDocument] cannot take it; the plain create is the
 *   same path iOS's `setData` is;
 * - once the server has it, every admin is told ([AnnualLeaveAdjustedNotices]), best effort.
 */
class AnnualLeaveAdjuster(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val online: StateFlow<Boolean>,
    private val notices: AnnualLeaveAdjustedNotices,
    /** Where a late confirmation's notice is sent; it outlives the screen. */
    private val scope: CoroutineScope,
    private val newId: () -> String = { UUID.randomUUID().toString().uppercase() },
    /**
     * The server refused a write after its wait ran out (the form already said Pending sync): the app-wide "Change not
     * saved" alert ([LateRefusals.refused]), as [BookingSaver] and [SubcontractorBookingSaver] report theirs.
     */
    private val lateRefusal: () -> Unit = {},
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
        return LeaveAdjustWords(copy, title, steps)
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

    /** Saves [days] (signed) with [reason] for [basis]'s person; [personName] is the name the admins' notice shows. */
    suspend fun save(basis: LeaveAdjustBasis, personName: String, days: Double, reason: String): LeaveAdjustResult {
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
        val id = newId()
        val notice = AnnualLeaveAdjustedNotice(
            organizationId = org,
            actorUid = basis.uid,
            actor = basis.actor,
            adjustmentId = id,
            personUserId = basis.subjectUserId,
            personName = personName,
            actorName = basis.actorName,
            days = days,
            reason = reason,
        )
        val result = try {
            // iOS awaits `setData`: the server's answer, at most the writer's limit, then Pending sync (known issue #128).
            writer.create(
                path = "organizations/$org/$collection/$id",
                fields = set,
                uid = basis.uid,
                trigger = SyncWriteTrigger.USER_ACTION,
                withMetadata = true,
                serverTimeFields = listOf(CREATED_AT),
                wait = null,
                onSettledAfterTimeout = { error -> if (error == null) scope.launch { tell(notice) } else lateRefusal() },
            )
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            WriteResult.Failed(e.message ?: e.javaClass.simpleName)
        }
        return when (result) {
            WriteResult.Saved, WriteResult.NothingToWrite -> {
                tell(notice)
                LeaveAdjustResult.Saved(pendingSync = false, successMessage = engine.annualLeaveAdjustmentSuccessMessage(personName))
            }
            WriteResult.PendingSync -> LeaveAdjustResult.Saved(pendingSync = true, pendingMessage = engine.pendingSyncMessage())
            WriteResult.RulesUnavailable, WriteResult.NotAllowed -> LeaveAdjustResult.RulesUnavailable
            is WriteResult.Refused -> LeaveAdjustResult.Failed(result.message)
            is WriteResult.Failed -> LeaveAdjustResult.Failed(result.message)
        }
    }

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
