package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.BatchWrite
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.LookBy
import us.projectplanner.android.data.write.NewRecordSave
import us.projectplanner.android.data.write.NewRecordSaver
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.TransactionResult
import us.projectplanner.android.data.write.TransactionWriter
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.data.write.afterwardsScope
import us.projectplanner.android.data.write.storedAfterAll
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.NewRecordOutcome
import us.projectplanner.android.rulebook.OfflineRefusalDecision
import us.projectplanner.android.rulebook.OvertimeEarlyWarning
import us.projectplanner.android.rulebook.OvertimeOfflineAction
import us.projectplanner.android.rulebook.OvertimeReadState
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.bookingHoursChangedNotice
import us.projectplanner.android.rulebook.bookingHoursChangedRecipients
import us.projectplanner.android.rulebook.bookingTombstonePath
import us.projectplanner.android.rulebook.claimReportNotSavedMessage
import us.projectplanner.android.rulebook.claimReportUnknownMessage
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.jobManagerIds
import us.projectplanner.android.rulebook.notificationCreateFields
import us.projectplanner.android.rulebook.notificationRelatedId
import us.projectplanner.android.rulebook.offlineDeleteRefusalDecision
import us.projectplanner.android.rulebook.overtimeBookingChangedMeanwhileMessage
import us.projectplanner.android.rulebook.overtimeBookingsAreTheirs
import us.projectplanner.android.rulebook.overtimeDeciderIsLineManager
import us.projectplanner.android.rulebook.overtimeDirectWrites
import us.projectplanner.android.rulebook.overtimeGenerateReady
import us.projectplanner.android.rulebook.overtimeLinesStale
import us.projectplanner.android.rulebook.overtimeNoticeType
import us.projectplanner.android.rulebook.overtimeReportEarlyWarning
import us.projectplanner.android.rulebook.overtimeReportSnapshot
import us.projectplanner.android.rulebook.overtimeRequestRecipients
import us.projectplanner.android.rulebook.overtimeRequestSubmittedMessage
import us.projectplanner.android.rulebook.overtimeRequestTitle
import us.projectplanner.android.rulebook.overtimeRequestWithdrawWriteFields
import us.projectplanner.android.rulebook.overtimeRequestWriteFields
import us.projectplanner.android.rulebook.overtimeRequestsSuperseded
import us.projectplanner.android.rulebook.overtimeReturnWrites
import us.projectplanner.android.rulebook.overtimeReturnedMessage
import us.projectplanner.android.rulebook.overtimeReturnedRecipients
import us.projectplanner.android.rulebook.overtimeSubmitLines
import us.projectplanner.android.rulebook.parseBookings
import us.projectplanner.android.rulebook.parseManagerSiteBookings
import us.projectplanner.android.rulebook.parseOvertimeReports
import us.projectplanner.android.rulebook.parseOvertimeRequests
import us.projectplanner.android.rulebook.personSignatureName
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import java.time.Instant
import java.util.UUID

/** What one overtime write came to. The screen words each one; the words it shows are the rulebook's where it has them. */
sealed interface OvertimeWriteResult {
    /** Written. [message] is the rulebook's (the Return's "Returned 2 lines."), or null. */
    data class Saved(val message: String? = null, val documentId: String? = null) : OvertimeWriteResult

    /** Firestore holds it and sends it when it can. */
    data object PendingSync : OvertimeWriteResult

    /** Offline: the action is online only (`OFFLINE_ONLINE_ONLY_MESSAGE`). Nothing was written. */
    data class OnlineOnly(val message: String) : OvertimeWriteResult

    /** The rulebook said there is nothing to write, or refused it, with its [message]. Nothing was written. */
    data class Refused(val message: String) : OvertimeWriteResult

    /** Not this viewer's to write (the screen never offers it). Nothing was written. */
    data object NotAllowed : OvertimeWriteResult

    /** No rulebook answer: "Couldn't load the rules — try again". Nothing was written. */
    data object RulesUnavailable : OvertimeWriteResult

    /** The server refused it or it could not be sent. */
    data class Failed(val message: String, val code: String? = null) : OvertimeWriteResult

    /** It is not known yet whether the report was saved: [message] is `CLAIM_REPORT_UNKNOWN_MESSAGE`. */
    data class Unknown(val message: String) : OvertimeWriteResult
}

/**
 * PAYE overtime writes (wave 5 slice 3, parity A68; RULEBOOK §4.5, §25, §13). The twin of iOS
 * `OvertimeLinesView`'s actions (`Views/Overtime/OvertimeViews.swift`) with `FirebaseBackend+Overtime.swift` and
 * the two notices of `NotificationService` (`notifyOvertimeRequestSubmitted`, `notifyOvertimeReturned`). Every decision, figure, word,
 * recipient and document is the rulebook's; this class reads what it names, passes it in and writes what it answers:
 *
 * - **Send for approval** ([send], the person, online only `overtime.send`): `overtimeSubmitLines` → the request lines;
 *   `overtimeRequestWriteFields` → the new `overtimeRequests/{id}` (+ server `createdAt`, Q28) and, in the SAME batch,
 *   `overtimeRequestWithdrawWriteFields` (+ server `withdrawnAt`) for each pending request `overtimeRequestsSuperseded`
 *   names. Then, once the server has it, `overtime_request_submitted` to `overtimeRequestRecipients`, words
 *   `overtimeRequestSubmittedMessage`: also when it answers after the wait. Refused by then, [late] hears it.
 * - **Withdraw** ([withdraw], the person, `overtime.withdraw`): `overtimeRequestWithdrawWriteFields` + server `withdrawnAt`.
 * - **Return overtime** ([returnRequest], the line manager or an admin, `overtime.decide`): each line's booking is
 *   read first and one this viewer may not read is left out (`offlineDeleteRefusalDecision` of the read's error); then
 *   ONE transaction re-reads the request and the bookings and writes everything `overtimeReturnWrites` answers:
 *   booking updates, booking deletes each with its tombstone (`bookingTombstonePath`, server `deletedAt`, no metadata),
 *   the reviews (server `reviewedAt`) and the request (server `decidedAt`). The rules read the request with
 *   `getAfter`, so the request and the bookings must be one commit. Then `overtime_request_reviewed` to
 *   `overtimeReturnedRecipients`, words `overtimeReturnedMessage` (`overtimeDeciderIsLineManager`).
 * - **Generate overtime report** ([generateReport], the person, `overtime.report`): `overtimeReportSnapshot` + server
 *   `generatedAt` as a new `overtimeReports/{id}`; the PDF is drawn from `overtimeReportRows`.
 *
 * Names: the two notices' `requesterName` and `deciderName` are `rosterPersonName`, else the email; the report's
 * `userName` is `personSignatureName` (P79 (a)).
 *
 * - **A direct ✓ ✕ ⚙** ([direct], a person `canEditOwnBookingOvertime` answers `direct` for): `overtimeDirectWrites` in ONE
 *   transaction (the booking's change, or its delete with the tombstone, and the review), then
 *   `booking_hours_changed_by_owner` to `bookingHoursChangedRecipients`, words `bookingHoursChangedNotice`.
 */
class OvertimeActions(
    private val engine: RulebookEngine,
    private val session: Session,
    private val writer: FirestoreWriter,
    /** Saves the reports. The app's one: these actions are made anew for each page. */
    private val records: NewRecordSaver,
    private val gate: OfflineGate,
    private val online: StateFlow<Boolean>,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    /** Inbox row ids: iOS `AppNotification.id.uuidString` (upper case). */
    private val newNoticeId: () -> String = { UUID.randomUUID().toString().uppercase() },
    /** "Booking cancelled" for each booking a Return deleted (RULEBOOK §13 1.138.0, §25). */
    private val cancelled: BookingCancelledNotices = BookingCancelledNotices.None,
    /** The saved reports as the server has them, read again before one is made. */
    private val savedReports: SavedOvertimeReads = SavedOvertimeReads.None,
    /** Why a request that was said to wait for the server was refused after all: the app says it ([LateRefusals.refusedFor]). */
    private val late: (LateReason) -> Unit = {},
    /** The same when nobody can say whether the server has it: the request's title. */
    private val lateUnconfirmed: (about: String) -> Unit = {},
    /** The account signed in now; null: not checked. */
    private val signedInUid: (() -> String?)? = null,
    /** Outlives the page: a late answer is followed here. */
    private val afterwards: CoroutineScope = afterwardsScope(),
) {
    private val zone = session.timeZone
    private val orgId = session.organizationId

    // MARK: - Online only

    /** `offlineAvailability(actionId)` with the connection now ([OvertimeOfflineAction]). */
    suspend fun gate(actionId: String): ActionGate = gate.gate(actionId, online.value)

    private suspend fun blocked(actionId: String): OvertimeWriteResult? = when (val g = gate(actionId)) {
        ActionGate.Enabled -> null
        is ActionGate.Disabled -> OvertimeWriteResult.OnlineOnly(g.message)
        ActionGate.RulesUnavailable -> OvertimeWriteResult.RulesUnavailable
    }

    // MARK: - Send for approval

    /**
     * Send for approval with the person's [choices] (`{ bookingId: choice }`, iOS `choices`): the lines whose mode is
     * `request` go to `overtimeSubmitLines`; nothing is written when it gives none ([OvertimeWriteResult.Refused] with
     * [fallback], `overtimeSubmitReady`'s message). iOS: `OvertimeLinesView.sendForApproval` → `sendOvertimeRequest`.
     */
    suspend fun send(page: OvertimePage, choices: JsonObject, fallback: String?): OvertimeWriteResult {
        if (!page.mine || !page.visible) return OvertimeWriteResult.NotAllowed
        blocked(OvertimeOfflineAction.SEND)?.let { return it }
        val noLines = engine.textConstant("OVERTIME_NO_LINES_MESSAGE") ?: return OvertimeWriteResult.RulesUnavailable
        val requestLines = page.lines.filter { it.mode == OvertimeWork.REQUEST }.map { it.line }
        val built = engine.overtimeSubmitLines(JsonObject(mapOf(
            "lines" to JsonArray(requestLines),
            "choices" to choices,
            "bookings" to JsonArray(page.bookings),
            "organization" to page.organization,
            "timeZone" to JsonPrimitive(zone),
            "personIds" to JsonArray(page.personIds.map(::JsonPrimitive)),
        ))) ?: return OvertimeWriteResult.RulesUnavailable
        val lines = (built["lines"] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: return OvertimeWriteResult.RulesUnavailable
        if (lines.isEmpty()) return OvertimeWriteResult.Refused(fallback ?: noLines)
        val fields = engine.overtimeRequestWriteFields(JsonObject(mapOf(
            "userId" to JsonPrimitive(session.uid),
            "rangeStart" to JsonPrimitive(page.rangeStart),
            "rangeEnd" to JsonPrimitive(page.rangeEnd),
            "lines" to JsonArray(lines),
            "personIds" to JsonArray(page.personIds.map(::JsonPrimitive)),
            "bookings" to JsonArray(page.bookings),
        ))) ?: return OvertimeWriteResult.RulesUnavailable
        val create = fields.value ?: return OvertimeWriteResult.Refused(noLines)
        val sentIds = lines.mapNotNull { it.text("bookingId") }
        val superseded = engine.overtimeRequestsSuperseded(page.requests, session.uid, sentIds) ?: return OvertimeWriteResult.RulesUnavailable
        val ops = ArrayList<BatchWrite>()
        for (id in superseded) {
            val request = page.requests.firstOrNull { it.text("id").equals(id, ignoreCase = true) } ?: continue
            val withdraw = engine.overtimeRequestWithdrawWriteFields(request) ?: return OvertimeWriteResult.RulesUnavailable
            val set = withdraw.value ?: continue
            ops += BatchWrite.UpdateDocument(path(REQUESTS, request.text("id") ?: id), RulebookWrite(set), withMetadata = true, serverTimeFields = listOf(WITHDRAWN_AT))
        }
        val requestId = newId()
        ops += BatchWrite.SetDocument(path(REQUESTS, requestId), create, withMetadata = true, serverTimeFields = listOf(CREATED_AT))
        val result = writer.batch(ops, session.uid, SyncWriteTrigger.USER_ACTION, onSettledAfterTimeout = { error -> afterwards.launch { answeredLate(page, requestId, create, error) } })
        val outcome = outcome(result, requestId)
        if (outcome is OvertimeWriteResult.Saved) notifySubmitted(page, requestId)
        return outcome
    }

    /** The server's answer to a request that was "Pending sync": the managers hear of one it has, the person of one it refused. */
    private suspend fun answeredLate(page: OvertimePage, requestId: String, create: JsonObject, error: Throwable?) {
        val stored = writer.storedAfterAll(engine, error, path(REQUESTS, requestId), create, LookBy("userId", session.uid))
        if (stored == true) {
            // A notice is written by whoever is signed in: not by somebody else.
            if (signedInUid == null || signedInUid.invoke() == session.uid) notifySubmitted(page, requestId)
            return
        }
        val about = engine.overtimeRequestTitle(page.rangeStart, page.rangeEnd) ?: page.rangeTitle
        if (stored == null) return lateUnconfirmed(about)
        late(when (val refused = writer.outcomeOf(error ?: return)) {
            is WriteResult.Refused -> LateReason.Words(refused.message, about)
            is WriteResult.Failed -> LateReason.Words(refused.message, about)
            else -> LateReason.NoRules(about)
        })
    }

    // MARK: - Withdraw

    /** The person withdraws their pending [requestId] (iOS `withdrawOvertimeRequest`). */
    suspend fun withdraw(page: OvertimePage, requestId: String): OvertimeWriteResult {
        if (!page.mine) return OvertimeWriteResult.NotAllowed
        blocked(OvertimeOfflineAction.WITHDRAW)?.let { return it }
        val request = page.requests.firstOrNull { it.text("id").equals(requestId, ignoreCase = true) } ?: return OvertimeWriteResult.NotAllowed
        val fields = engine.overtimeRequestWithdrawWriteFields(request) ?: return OvertimeWriteResult.RulesUnavailable
        val set = fields.value ?: return OvertimeWriteResult.Saved()
        return outcome(writer.update(
            path(REQUESTS, request.text("id") ?: requestId), RulebookWrite(set), session.uid, SyncWriteTrigger.USER_ACTION,
            withMetadata = true, serverTimeFields = listOf(WITHDRAWN_AT),
        ), null)
    }

    // MARK: - Return overtime

    /**
     * Return overtime for the pending [requestId] with the decider's [decisions] (`{ bookingId: decision }` from
     * `overtimeChoiceDecision`). iOS: `returnOvertimeRequest` → `runOvertimeReturn`, then `notifyOvertimeReturned`.
     * When only the answer of the save got lost Firestore runs the transaction again over it: a request that is as this press
     * left it is returned, and the notices go out.
     */
    suspend fun returnRequest(page: OvertimePage, requestId: String, decisions: JsonObject): OvertimeWriteResult {
        if (page.mine || !page.canDecide) return OvertimeWriteResult.NotAllowed
        blocked(OvertimeOfflineAction.DECIDE)?.let { return it }
        val notPending = engine.textConstant("OVERTIME_REQUEST_NOT_PENDING_MESSAGE") ?: return OvertimeWriteResult.RulesUnavailable
        val before = page.requests.firstOrNull { it.text("id").equals(requestId, ignoreCase = true) } ?: return OvertimeWriteResult.Refused(notPending)
        val id = before.text("id") ?: requestId
        // Bookings this decider may not read are left out (iOS reads each first; never inside the transaction).
        val unreadable = ArrayList<String>()
        for (line in lines(before)) {
            val bookingId = line.text("bookingId") ?: continue
            val bookingPath = path(line.text("collection") ?: continue, bookingId)
            when (val read = writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) { read(bookingPath); Unit }) {
                is TransactionResult.Committed -> Unit
                TransactionResult.RulesUnavailable -> return OvertimeWriteResult.RulesUnavailable
                TransactionResult.NotAllowed -> return OvertimeWriteResult.NotAllowed
                is TransactionResult.Failed -> when (engine.offlineDeleteRefusalDecision(read.code)) {
                    null -> return OvertimeWriteResult.RulesUnavailable
                    OfflineRefusalDecision.REFUSE_PERMISSION -> unreadable += bookingId
                    else -> return OvertimeWriteResult.Failed(engine.failureWords(NotSaved.CLAIM, read), read.code)
                }
            }
        }
        val requestPath = path(REQUESTS, id)
        // What an earlier run of this press wrote to the request, and its answer: Firestore runs it again when that answer was lost.
        var sent: Pair<JsonObject, ReturnAnswer.Returned>? = null
        val result = writer.transaction<ReturnAnswer>(session.uid, SyncWriteTrigger.USER_ACTION) {
            val stored = read(requestPath) ?: return@transaction ReturnAnswer.Refused(notPending)
            // Asked before the bookings are read: one that this Return deleted may no longer be read.
            sent?.let { (fields, returned) -> if (OWN_RETURN.all { stored[it] == fields[it] }) return@transaction returned }
            val request = engine.parseOvertimeRequests(listOf(StoredDocument(id, stored)))?.firstOrNull() ?: noAnswer()
            val live = LinkedHashMap<String, JsonElement>()
            // The stored copies, for the "Booking cancelled" notice of each booking the Return deletes.
            val storedCopies = LinkedHashMap<String, JsonObject>()
            for (line in lines(request)) {
                val bookingId = line.text("bookingId") ?: continue
                if (bookingId in unreadable) continue
                val collection = line.text("collection") ?: continue
                val data = read(path(collection, bookingId)) ?: continue
                storedCopies[bookingId] = data
                // No rulebook answer ends the transaction (nothing written); only a booking the readers drop is left out.
                live[bookingId] = liveBooking(page, collection, bookingId, data) ?: continue
            }
            val plan = engine.overtimeReturnWrites(JsonObject(mapOf(
                "request" to request,
                "decisions" to decisions,
                "bookings" to JsonObject(live),
                "organization" to page.organization,
                "timeZone" to JsonPrimitive(zone),
                "deciderId" to JsonPrimitive(session.uid),
                "requesterIds" to JsonArray(page.personIds.map(::JsonPrimitive)),
                "unreadableBookingIds" to JsonArray(unreadable.map(::JsonPrimitive)),
            ))) ?: noAnswer()
            if ((plan["ok"] as? JsonPrimitive)?.content != "true") return@transaction ReturnAnswer.Refused(plan.text("message") ?: notPending)
            for (write in objects(plan["bookingWrites"])) {
                val set = write["set"] as? JsonObject ?: JsonObject(emptyMap())
                val target = path(write.text("collection") ?: noAnswer(), write.text("bookingId") ?: noAnswer())
                update(target, RulebookWrite(set, texts(write["remove"])), withMetadata = true)
            }
            // The booking and its tombstone (naming the request) in the same transaction; the tombstone carries only its
            // own fields and the server `deletedAt`.
            val deleted = ArrayList<EditableBooking>()
            for (gone in objects(plan["bookingDeletes"])) {
                val bookingId = gone.text("bookingId") ?: noAnswer()
                val tombstone = gone["tombstone"] as? JsonObject ?: noAnswer()
                val tombstonePath = engine.bookingTombstonePath(orgId, bookingId)?.value ?: noAnswer()
                val collection = gone.text("collection") ?: noAnswer()
                delete(path(collection, bookingId))
                create(tombstonePath, tombstone, withMetadata = false, serverTimeFields = listOf(DELETED_AT))
                storedCopies[bookingId]?.let { deleted += EditableBooking(collection, bookingId, it) }
            }
            for (review in objects(plan["reviewWrites"])) {
                set(path(REVIEWS, review.text("docId") ?: noAnswer()), review["fields"] as? JsonObject ?: noAnswer(), withMetadata = true, serverTimeFields = listOf(REVIEWED_AT))
            }
            val fields = plan["requestFields"] as? JsonObject ?: noAnswer()
            update(requestPath, RulebookWrite(fields), withMetadata = true, serverTimeFields = listOf(DECIDED_AT))
            ReturnAnswer.Returned(plan.text("message").orEmpty(), request.text("userId").orEmpty(), request.text("rangeStart").orEmpty(), deleted).also { sent = fields to it }
        }
        return when (result) {
            is TransactionResult.Committed -> when (val answer = result.value) {
                is ReturnAnswer.Refused -> OvertimeWriteResult.Refused(answer.message)
                is ReturnAnswer.Returned -> {
                    val requesterId = answer.requesterId.ifEmpty { before.text("userId").orEmpty() }
                    val told = notifyReturned(
                        page,
                        requesterId,
                        id,
                        answer.rangeStart.ifEmpty { before.text("rangeStart").orEmpty() },
                    )
                    // RULEBOOK §13 / §25: a Return's deletes tell the booker and the job's managers, but not anyone the
                    // Return already told, nor the person whose request was returned (`alreadyNotifiedUserIds`).
                    val already = (listOf(requesterId) + told).filter { it.isNotBlank() }.distinct()
                    for (booking in answer.deleted) {
                        cancelled.bookingCancelled(
                            CancelledBooking(orgId, session.uid, booking.collection, booking.id, booking.stored, zone, alreadyNotifiedUserIds = already),
                        )
                    }
                    OvertimeWriteResult.Saved(answer.message.ifEmpty { null })
                }
            }
            TransactionResult.RulesUnavailable -> OvertimeWriteResult.RulesUnavailable
            TransactionResult.NotAllowed -> OvertimeWriteResult.NotAllowed
            is TransactionResult.Failed -> OvertimeWriteResult.Failed(engine.failureWords(NotSaved.CLAIM, result), result.code)
        }
    }

    // MARK: - A direct change

    /**
     * One ✓ ✕ ⚙ on the person's own [item] at once (iOS `applyDirectOvertime`, web `lib/overtime/overtimeData.ts`):
     * [decision] is `{ action: 'approve' | 'strike' }` or `{ action: 'edit', start, end, multiplier }`. The booking is read
     * again in the same transaction. One that is gone, may no longer be read, belongs to somebody else (`overtimeBookingIsTheirs`) or is
     * no longer the one on screen (`overtimeLineIsStale`) is left as it is: `OVERTIME_BOOKING_CHANGED_MEANWHILE_MESSAGE`. When the
     * answer of the save itself got lost Firestore runs this again over it: a booking that is as this press left it, with this
     * press's review beside it, is saved. The notices go out once the server has the change.
     * [OvertimeWriteResult.NotAllowed]: the rulebook does not allow it on this booking.
     */
    suspend fun direct(page: OvertimePage, item: OvertimeLineItem, decision: JsonObject): OvertimeWriteResult {
        val booking = item.booking
        if (!page.mine || !page.visible || item.mode != OvertimeWork.DIRECT || booking == null) return OvertimeWriteResult.NotAllowed
        // The same write as a decision (the booking and its review), so the same online-only action.
        blocked(OvertimeOfflineAction.DECIDE)?.let { return it }
        val rules = OvertimeWriteResult.RulesUnavailable
        val changed = engine.overtimeBookingChangedMeanwhileMessage() ?: return rules
        val plan = (engine.overtimeDirectWrites(booking, decision, session.uid, page.organization, zone) ?: return rules).value
            ?: return OvertimeWriteResult.NotAllowed
        val collection = item.line.text("collection") ?: return rules
        val bookingId = booking.text("id") ?: return rules
        val removed = plan["bookingDelete"] as? JsonObject
        val review = plan["reviewWrite"] as? JsonObject ?: return rules
        val reviewFields = review["fields"] as? JsonObject ?: return rules
        val reviewPath = path(REVIEWS, review.text("docId") ?: return rules)
        val tombstonePath = if (removed == null) null else engine.bookingTombstonePath(orgId, bookingId)?.value ?: return rules
        // What an earlier run of this press wrote over: Firestore runs the transaction again when its answer was lost.
        var before: JsonObject? = null
        val result = writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) {
            // The rules refuse somebody who may not see every booking one that is gone, or is theirs no more.
            suspend fun mine(path: String) = readUnless(path) { code -> (engine.offlineDeleteRefusalDecision(code) ?: noAnswer()) == OfflineRefusalDecision.REFUSE_PERMISSION }
            val stored = mine(path(collection, bookingId))
            val live = stored?.let { liveBooking(page, collection, bookingId, it) }
            // Given to somebody else with the same hours, it is not the booking on screen either.
            val theirs = live == null || (engine.overtimeBookingsAreTheirs(listOf(live), page.personIds) ?: noAnswer()).single()
            val (stale, notAsLeft) = engine.overtimeLinesStale(
                listOf(item.line.text("fingerprint").orEmpty() to live, reviewFields.text("fingerprint").orEmpty() to live),
            ) ?: noAnswer()
            if (stored == null || !theirs || stale) {
                val asLeft = theirs && if (removed != null) stored == null else !notAsLeft
                // This press's own save left its review as well; a change somebody else made did not.
                val ours = before != null && asLeft && mine(reviewPath).let { saved -> saved != null && OWN_REVIEW.all { saved.text(it) == reviewFields.text(it) } }
                return@transaction if (ours) DirectAnswer.Done(before.takeIf { removed != null }) else DirectAnswer.Refused(changed)
            }
            before = stored
            (plan["bookingWrite"] as? JsonObject)?.let { write ->
                update(path(collection, bookingId), RulebookWrite(write["set"] as? JsonObject ?: JsonObject(emptyMap()), texts(write["remove"])), withMetadata = true)
            }
            if (removed != null && tombstonePath != null) {
                delete(path(collection, bookingId))
                create(tombstonePath, removed["tombstone"] as? JsonObject ?: noAnswer(), withMetadata = false, serverTimeFields = listOf(DELETED_AT))
            }
            set(reviewPath, reviewFields, withMetadata = true, serverTimeFields = listOf(REVIEWED_AT))
            DirectAnswer.Done(stored.takeIf { removed != null })
        }
        return when (result) {
            is TransactionResult.Committed -> when (val answer = result.value) {
                is DirectAnswer.Refused -> OvertimeWriteResult.Refused(answer.message)
                is DirectAnswer.Done -> {
                    val told = if ((plan["hoursChanged"] as? JsonPrimitive)?.content == "true") notifyHoursChanged(page, booking, answer.removed != null) else emptyList()
                    // RULEBOOK §13: whoever booked it is told too, but not twice (`alreadyNotifiedUserIds`).
                    answer.removed?.let {
                        cancelled.bookingCancelled(CancelledBooking(orgId, session.uid, collection, bookingId, it, zone, alreadyNotifiedUserIds = told))
                    }
                    OvertimeWriteResult.Saved()
                }
            }
            TransactionResult.RulesUnavailable -> rules
            TransactionResult.NotAllowed -> OvertimeWriteResult.NotAllowed
            is TransactionResult.Failed -> OvertimeWriteResult.Failed(engine.failureWords(NotSaved.CLAIM, result), result.code)
        }
    }

    private sealed interface DirectAnswer {
        /** [removed]: the stored booking, when it was deleted. */
        data class Done(val removed: JsonObject?) : DirectAnswer
        data class Refused(val message: String) : DirectAnswer
    }

    private sealed interface ReturnAnswer {
        data class Returned(
            val message: String,
            val requesterId: String,
            val rangeStart: String,
            val deleted: List<EditableBooking> = emptyList(),
        ) : ReturnAnswer
        data class Refused(val message: String) : ReturnAnswer
    }

    // MARK: - Generate overtime report

    /**
     * The question before a report whose range is still running is made, on the organisation's day now (`overtimeReportEarlyWarning`);
     * [Answered.value] null when there is nothing to ask. Null: no rulebook answer, so nothing may be saved.
     */
    suspend fun earlyWarning(page: OvertimePage): Answered<OvertimeEarlyWarning>? {
        val today = engine.dayKeyInOrganizationZone(Instant.ofEpochMilli(nowMs()).toString(), zone) ?: return null
        return engine.overtimeReportEarlyWarning(page.rangeEnd, today)
    }

    /** What Generate saved: the write's outcome and, when saved, the rows of the new report's PDF. */
    data class GeneratedReport(val result: OvertimeWriteResult, val rows: JsonObject?)

    /**
     * Generate overtime report: the saved copy (`overtimeReportSnapshot` + server `generatedAt`), and its
     * `overtimeReportRows` for the PDF (generated "now" until the server time is read back), checked as the page's own list
     * ([RulebookEngine.savedReportChecks]). iOS: `generateReport` →
     * `saveOvertimeReport`, then `OvertimeReportPDF.makeFile`. As [PayeClaimEditor.saveReport], one document for the same
     * lines and dates until its answer was seen; [onScreen] is false once the page it was asked on has closed.
     *
     * The saved reports are read again from the server first ([savedReports]) and `overtimeGenerateReady` is asked with them: another
     * phone may have made this range's report since the page was read. [choices]: the person's marks not sent yet.
     */
    suspend fun generateReport(page: OvertimePage, choices: JsonObject = JsonObject(emptyMap()), onScreen: () -> Boolean = { true }): GeneratedReport {
        if (!page.mine || !page.visible) return GeneratedReport(OvertimeWriteResult.NotAllowed, null)
        blocked(OvertimeOfflineAction.REPORT)?.let { return GeneratedReport(it, null) }
        val userName = engine.personSignatureName(page.person) ?: return GeneratedReport(OvertimeWriteResult.RulesUnavailable, null)
        val snapshot = engine.overtimeReportSnapshot(JsonObject(mapOf(
            "userId" to JsonPrimitive(session.uid),
            "userName" to JsonPrimitive(userName),
            "companyName" to JsonPrimitive(page.organization.text("name") ?: session.organizationName),
            "rangeStart" to JsonPrimitive(page.rangeStart),
            "rangeEnd" to JsonPrimitive(page.rangeEnd),
            "lines" to JsonArray(page.lines.map { it.line }),
            "generatedBy" to JsonPrimitive(session.uid),
        ))) ?: return GeneratedReport(OvertimeWriteResult.RulesUnavailable, null)
        val mine = records.unseenOwnReport("organizations/$orgId/$REPORTS", snapshot, session.uid)
        notReadyNow(page, choices, mine)?.let { return GeneratedReport(it, null) }
        val answer = when (val saved = records.saveOwnReport("organizations/$orgId/$REPORTS", snapshot, session.uid)) {
            NewRecordSave.RulesUnavailable -> return GeneratedReport(OvertimeWriteResult.RulesUnavailable, null)
            NewRecordSave.NotAllowed -> return GeneratedReport(OvertimeWriteResult.NotAllowed, null)
            is NewRecordSave.Answer -> saved
        }
        if (!answer.saved) {
            val said = if (answer.outcome == NewRecordOutcome.NOT_SAVED) {
                engine.claimReportNotSavedMessage()?.let { OvertimeWriteResult.Failed(it) }
            } else {
                engine.claimReportUnknownMessage()?.let(OvertimeWriteResult::Unknown)
            }
            return GeneratedReport(said ?: OvertimeWriteResult.RulesUnavailable, null)
        }
        val readBack = engine.parseOvertimeReports(listOf(StoredDocument(answer.id, snapshot)))?.firstOrNull()
        val rows = readBack?.let { report ->
            engine.savedReportChecks(listOf(report), page.evidence, zone)?.firstOrNull()
                ?.let { check -> engine.checkedReportRows(StoredReport(report, null), check, page.evidence, zone, nowMs()) }
        }
        if (onScreen()) answer.seen()
        return GeneratedReport(OvertimeWriteResult.Saved(documentId = answer.id), rows)
    }

    /** What stops a report of [page] with the saved reports as the server has them now; null: nothing. */
    private suspend fun notReadyNow(page: OvertimePage, choices: JsonObject, mine: String?): OvertimeWriteResult? {
        val rules = OvertimeWriteResult.RulesUnavailable
        val stored = savedReports.reports(orgId, session.uid)
        val reports = stored?.let { engine.parseOvertimeReports(it) ?: return rules }.orEmpty()
            .filter { it.text("rangeStart") == page.rangeStart && it.text("rangeEnd") == page.rangeEnd && it.text("id") != mine }
        val ready = engine.overtimeGenerateReady(
            page.lines.map { it.line }, page.hasLineManager, choices, reports, if (stored == null) OvertimeReadState.Failed else OvertimeReadState.Read,
        ) ?: return rules
        if ((ready["ready"] as? JsonPrimitive)?.content == "true") return null
        return ready.text("message")?.let(OvertimeWriteResult::Refused) ?: rules
    }

    // MARK: - Notices (§13)

    /** `overtime_request_submitted` to `overtimeRequestRecipients` (iOS `notifyOvertimeRequestSubmitted`). Best effort. */
    private suspend fun notifySubmitted(page: OvertimePage, requestId: String) {
        val recipients = engine.overtimeRequestRecipients(page.person, page.roster) ?: return
        val notice = engine.overtimeRequestSubmittedMessage(overtimePersonName(engine, page.person), page.rangeStart, page.rangeEnd) ?: return
        val type = engine.overtimeNoticeType("OVERTIME_REQUEST_SUBMITTED_TYPE") ?: return
        for (userId in recipients) {
            saveNotice(type, notice, userId, requestId, deepLinkUserId = page.personId, dayKey = page.rangeStart)
        }
    }

    /**
     * `overtime_request_reviewed` to `overtimeReturnedRecipients` (iOS `notifyOvertimeReturned`). Best effort. Returns
     * the recipients it wrote to (empty when the rulebook gave no notice).
     */
    private suspend fun notifyReturned(page: OvertimePage, requesterId: String, requestId: String, rangeStart: String): List<String> {
        val recipients = engine.overtimeReturnedRecipients(requesterId, session.user, page.roster) ?: return emptyList()
        val requester = page.roster.firstOrNull { it.text("id").equals(requesterId, ignoreCase = true) }
        val isLineManager = requester?.let { engine.overtimeDeciderIsLineManager(session.user, it, page.roster) ?: return emptyList() } ?: false
        val notice = engine.overtimeReturnedMessage(overtimePersonName(engine, session.user), isLineManager) ?: return emptyList()
        val type = engine.overtimeNoticeType("OVERTIME_REQUEST_REVIEWED_TYPE") ?: return emptyList()
        for (userId in recipients) {
            saveNotice(type, notice, userId, requestId, deepLinkUserId = null, dayKey = rangeStart.ifEmpty { null })
        }
        return recipients
    }

    /**
     * One inbox row (`notificationCreateFields`, a new random id as iOS): the server time where the rulebook puts it
     * (`serverTimestamp` given as a token and written as Firestore's server time), no write metadata (the rules allow
     * none). A failure is not the action's: the write stands, as iOS's `try?`.
     */
    private suspend fun saveNotice(type: String, notice: JsonObject, userId: String, requestId: String, deepLinkUserId: String?, dayKey: String?) {
        val related = engine.notificationRelatedId(type, JsonObject(mapOf("overtimeRequestId" to JsonPrimitive(requestId)))) ?: return
        saveRow(type, notice, userId, related.value, deepLinkUserId, dayKey)
    }

    private suspend fun saveRow(type: String, notice: JsonObject, userId: String, relatedId: String?, deepLinkUserId: String?, dayKey: String?) {
        val input = LinkedHashMap<String, JsonElement>()
        input["organizationId"] = JsonPrimitive(orgId)
        input["type"] = JsonPrimitive(type)
        input["title"] = notice["title"] ?: return
        input["message"] = notice["message"] ?: return
        input["userId"] = JsonPrimitive(userId)
        input["actorUserId"] = JsonPrimitive(session.uid)
        input["relatedId"] = relatedId?.let(::JsonPrimitive) ?: JsonNull
        deepLinkUserId?.let { input["deepLinkUserId"] = JsonPrimitive(it) }
        dayKey?.let { input["dayKey"] = JsonPrimitive(it) }
        input["createdAt"] = JsonPrimitive(DailyOverviewInput.iso(nowMs()))
        input["serverTimestamp"] = JsonPrimitive(SERVER_TIME_TOKEN)
        val fields = engine.notificationCreateFields(JsonObject(input), null)?.value ?: return
        val serverTime = fields.filterValues { (it as? JsonPrimitive)?.content == SERVER_TIME_TOKEN }.keys.toList()
        val set = JsonObject(fields.filterKeys { it !in serverTime })
        writer.create(path(NOTIFICATIONS, newNoticeId()), set, session.uid, SyncWriteTrigger.USER_ACTION, withMetadata = false, serverTimeFields = serverTime)
    }

    /** `booking_hours_changed_by_owner` to `bookingHoursChangedRecipients` (iOS `notifyBookingHoursChangedByOwner`). Best effort; who was told. */
    private suspend fun notifyHoursChanged(page: OvertimePage, booking: JsonObject, removed: Boolean): List<String> {
        val job = booking.text("jobId")?.let { id -> page.jobs.firstOrNull { it.text("id").equals(id, ignoreCase = true) } }
        val managers = if (job == null) emptyList() else engine.jobManagerIds(job) ?: return emptyList()
        val recipients = engine.bookingHoursChangedRecipients(page.person, managers, page.roster) ?: return emptyList()
        val notice = engine.bookingHoursChangedNotice(page.person, booking, removed) ?: return emptyList()
        for (userId in recipients) {
            saveRow(notice.text("type") ?: return emptyList(), notice, userId, notice.text("relatedId"), deepLinkUserId = null, dayKey = notice.text("dayKey"))
        }
        return recipients
    }

    // MARK: - Helpers

    /**
     * The stored booking as the overtime rules read it, with its job's name from the page. Null: the reader drops it.
     * No rulebook answer ends the transaction with nothing written.
     */
    private suspend fun TransactionWriter.liveBooking(page: OvertimePage, collection: String, bookingId: String, stored: JsonObject): JsonObject? {
        val jobs = page.bookings.map { b ->
            JsonObject(mapOf("id" to (b["jobId"] ?: JsonNull), "jobNumber" to (b["jobNumber"] ?: JsonNull), "siteName" to (b["jobName"] ?: JsonNull)))
        }
        val docs = listOf(StoredDocument(bookingId, stored))
        val parsed = (if (collection == MANAGER_SITE_BOOKINGS) engine.parseManagerSiteBookings(docs, zone)?.let { emptyList<JsonObject>() to it }
            else engine.parseBookings(docs, zone)?.let { it to emptyList() }) ?: noAnswer()
        return (overtimeBookingInputs(engine, parsed.first, parsed.second, jobs, zone) ?: noAnswer()).firstOrNull()
    }

    private suspend fun outcome(result: WriteResult, documentId: String?): OvertimeWriteResult = when (result) {
        WriteResult.Saved, WriteResult.NothingToWrite -> OvertimeWriteResult.Saved(documentId = documentId)
        WriteResult.PendingSync -> OvertimeWriteResult.PendingSync
        WriteResult.RulesUnavailable -> OvertimeWriteResult.RulesUnavailable
        WriteResult.NotAllowed -> OvertimeWriteResult.NotAllowed
        is WriteResult.Refused -> OvertimeWriteResult.Failed(result.message)
        is WriteResult.Failed -> OvertimeWriteResult.Failed(engine.failureWords(NotSaved.CLAIM, result), result.code)
    }

    private fun path(collection: String, id: String) = "organizations/$orgId/$collection/$id"

    private fun lines(request: JsonObject): List<JsonObject> = objects(request["lines"])

    private fun objects(value: JsonElement?): List<JsonObject> = (value as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()

    private fun texts(value: JsonElement?): List<String> =
        (value as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content } ?: emptyList()

    companion object {
        private const val REQUESTS = "overtimeRequests"
        private const val REVIEWS = "overtimeReviews"
        private const val REPORTS = "overtimeReports"
        private const val NOTIFICATIONS = "notifications"
        private const val MANAGER_SITE_BOOKINGS = "managerSiteBookings"
        private const val CREATED_AT = "createdAt"
        private const val WITHDRAWN_AT = "withdrawnAt"
        private const val DECIDED_AT = "decidedAt"
        private const val REVIEWED_AT = "reviewedAt"
        private const val DELETED_AT = "deletedAt"
        /** What tells this press's own review from one another change left. */
        private val OWN_REVIEW = listOf("fingerprint", "decision")
        /**
         * What tells this press's own Return from another made meanwhile: by somebody else, or by the same line manager on a
         * second device with another decision on a line (web `returnOvertimeRequest`, 1.203.0).
         */
        private val OWN_RETURN = listOf("status", "decidedBy", "decisions")
        /** Stands for the server time in `notificationCreateFields`' answer (its `serverTimestamp` input). */
        private const val SERVER_TIME_TOKEN = "__overtimeNoticeServerTime__"
    }
}
