package us.projectplanner.android.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.offline.DocumentCreatePayload
import us.projectplanner.android.data.offline.OutboxEntry
import us.projectplanner.android.data.offline.OutboxOperation
import us.projectplanner.android.data.offline.OutboxStore
import us.projectplanner.android.data.write.CreateDocumentFields
import us.projectplanner.android.data.write.CreateFields
import us.projectplanner.android.data.write.BatchWrite
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.rulebook.CreateDocument
import us.projectplanner.android.rulebook.CreateDocumentAnswer
import us.projectplanner.android.rulebook.LeavePick
import us.projectplanner.android.rulebook.MemberDetailsRead
import us.projectplanner.android.rulebook.OfflineAvailability
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.canSelfBookAnnualLeave
import us.projectplanner.android.rulebook.holidayRequestCreateDocument
import us.projectplanner.android.rulebook.holidayRequestRanges
import us.projectplanner.android.rulebook.lateRefusalMessage
import us.projectplanner.android.rulebook.leaveDaysText
import us.projectplanner.android.rulebook.leavePicksAfter
import us.projectplanner.android.rulebook.leavePicksSummary
import us.projectplanner.android.rulebook.leaveRequesterName
import us.projectplanner.android.rulebook.leaveRecordDayKeys
import us.projectplanner.android.rulebook.leaveRecordsForAccount
import us.projectplanner.android.rulebook.leaveRequestCheck
import us.projectplanner.android.rulebook.leaveSubmitLabel
import us.projectplanner.android.rulebook.lineManagerRequiredError
import us.projectplanner.android.rulebook.offlineAvailability
import us.projectplanner.android.rulebook.offlineOnlineOnlyMessage
import us.projectplanner.android.rulebook.text
import java.util.UUID

/**
 * The signed-in person's own leave records, as Annual leave and the offline replay read them: `leaveRecordsForAccount`
 * over the organisation's leave with the account as `OrganizationData` builds it for the booking download (iOS
 * `myBookings(account:operatives:)`) and the catalogue's `{ id, email }` rows. Plumbing: every decision is the rulebook's.
 */
object OwnLeave {
    /** The account `leaveRecordsForAccount` takes: own id, email, former ids and the ids the read plan names. */
    fun account(session: Session, read: ReadViewer): JsonObject = JsonObject(mapOf(
        "id" to JsonPrimitive(session.uid),
        "email" to (read.email?.let(::JsonPrimitive) ?: JsonNull),
        "formerIds" to (session.user["formerUserIds"] ?: JsonArray(emptyList())),
        "aliasIds" to ((read.viewer["ids"] as? JsonArray) ?: JsonArray(emptyList())),
    ))

    /** `{ id, email }` of every catalogue `operatives` row, as `leaveRecordsForAccount` takes them. */
    fun operativeRows(operatives: List<JsonObject>): List<JsonObject> = operatives.map { row ->
        JsonObject(mapOf("id" to (row["id"] ?: JsonNull), "email" to (row["email"] ?: JsonNull)))
    }

    /** The person's records among [leave]; null when the engine had no answer. */
    suspend fun records(engine: RulebookEngine, session: Session, read: ReadViewer, operatives: List<JsonObject>, leave: List<JsonObject>): List<JsonObject>? =
        engine.leaveRecordsForAccount(leave, account(session, read), operativeRows(operatives))
}

/**
 * What Book time off needs to judge and save the person's own picks (iOS `HolidayView` `submitHoliday`), every part the
 * rulebook's:
 *
 * @property person the signed-in person as `parseUserDocument` read them; [roster] the organisation's users.
 * @property records the person's leave records (`leaveRecordsForAccount`), with requests still queued on this phone.
 * @property balance `annualLeaveBalance`'s input without `onDayKey` and `bookings` (the person's allowance, the leave
 *   year, the employment type, the region's bank holidays as `nonWorkingDayKeys` and the adjustments), as
 *   `leaveRequestCheck` takes it; null while the balance is still loading (the check then has only the zone: it refuses a
 *   day already taken but cannot warn about the allowance, and "Remaining after" is not shown).
 * @property selfBooks `canSelfBookAnnualLeave`: saved approved, straight onto the allowance; else a pending request.
 * @property submitLabel `leaveSubmitLabel` ("Submit" / "Submit request").
 * @property noLineManagerNotice `lineManagerRequiredError` said something while this is a request (iOS
 *   `showsNoLineManagerNotice`: "Your requests go to the company admins until a line manager is set.").
 * @property requesterName the name the approvers' notice shows: `leaveRequesterName` (1.125.0, P189 a: the person's
 *   Operatives list name, an active row first, else their account's name, else their email, else "Someone").
 */
data class LeaveRequestBasis(
    val organizationId: String,
    val uid: String,
    val timeZone: String,
    val todayKey: String,
    val person: JsonObject,
    val roster: List<JsonObject>,
    val records: List<JsonObject>,
    val nonWorkingDayKeys: List<String>,
    val balance: JsonObject?,
    val selfBooks: Boolean,
    val submitLabel: String,
    val noLineManagerNotice: Boolean,
    val requesterName: String?,
    /**
     * The person's leave was not read ([NotRead]), so `leaveRequestCheck` cannot say whether a day is already taken. A request
     * is then not sent; one made without a signal waits, and is checked against the server's records before it goes
     * (RULEBOOK §9 "Checking a leave request"; [us.projectplanner.android.data.offline.OutboxReplayer]).
     */
    val leaveUnread: NotRead? = null,
    /** What a longer day on one of the person's own half days is checked with ([OwnLeaveChanger.changeSlot]). */
    val slotCheck: SlotCheckBasis = if (balance == null) SlotCheckBasis.Loading else SlotCheckBasis.Known(balance),
) {
    /** What `leaveRequestCheck` is given as `balance`: the whole input when it has loaded, else the zone and days off. */
    val checkBalance: JsonObject
        get() = balance ?: JsonObject(mapOf(
            "timeZone" to JsonPrimitive(timeZone),
            "nonWorkingDayKeys" to JsonArray(nonWorkingDayKeys.map(::JsonPrimitive)),
        ))

    companion object {
        /**
         * The basis from the rulebook's answers; null when the engine had no answer. [balanceBase] is
         * [LeaveBalanceInputs.base] (null while the pay record is unknown), [adjustments] the person's adjustment rows
         * (null while loading, or when they could not be read). As iOS, the bank holidays that did load are enough: "Remaining
         * after" and the allowance warning still show when some could not be had. [slotCheck]: null for the balance itself.
         */
        suspend fun of(
            engine: RulebookEngine,
            session: Session,
            todayKey: String,
            person: JsonObject,
            roster: List<JsonObject>,
            operatives: List<JsonObject>,
            records: List<JsonObject>,
            nonWorkingDayKeys: List<String>,
            balanceBase: Map<String, JsonElement>?,
            adjustments: List<JsonObject>?,
            leaveUnread: NotRead? = null,
            slotCheck: SlotCheckBasis? = null,
        ): LeaveRequestBasis? {
            val requesterName = engine.leaveRequesterName(person, operatives, roster) ?: return null
            val selfBooks = engine.canSelfBookAnnualLeave(person, roster) ?: return null
            val label = engine.leaveSubmitLabel(person, roster) ?: return null
            val lineManager = engine.lineManagerRequiredError(person, roster) ?: return null
            val balance = if (leaveUnread == null) leaveCheckBalance(balanceBase, adjustments, nonWorkingDayKeys) else null
            return LeaveRequestBasis(
                organizationId = session.organizationId,
                uid = session.uid,
                timeZone = session.timeZone,
                todayKey = todayKey,
                person = person,
                roster = roster,
                records = records,
                nonWorkingDayKeys = nonWorkingDayKeys,
                balance = balance,
                selfBooks = selfBooks,
                submitLabel = label,
                noLineManagerNotice = !selfBooks && lineManager.value != null,
                requesterName = requesterName,
                leaveUnread = leaveUnread,
                slotCheck = slotCheck ?: balance?.let(SlotCheckBasis::Known) ?: SlotCheckBasis.Loading,
            )
        }
    }
}

/** `leaveRequestCheck`'s and `leaveSlotIncreaseCheck`'s `balance`: [base] with the bank holidays and [adjustments]; null while either is not known. */
internal fun leaveCheckBalance(base: Map<String, JsonElement>?, adjustments: List<JsonObject>?, nonWorkingDayKeys: List<String>): JsonObject? =
    if (base == null || adjustments == null) null else JsonObject(base - "onDayKey" + mapOf(
        "nonWorkingDayKeys" to JsonArray(nonWorkingDayKeys.map(::JsonPrimitive)),
        "adjustments" to JsonArray(adjustments.map { JsonObject(mapOf("days" to (it["days"] ?: JsonNull), "yearKey" to (it["yearKey"] ?: JsonNull))) }),
    ))

/**
 * What `leaveSlotIncreaseCheck` is given for the person's own half day (web `PersonalLeave` "Save change", iOS `HolidayView`
 * `leaveFiguresWaitMessage`): it waits while a figure is on its way, however long that takes, never for one that the server
 * refused or whose read failed.
 */
sealed interface SlotCheckBasis {
    /** The leave, the pay record, the leave settings or the adjustments are still on their way. */
    data object Loading : SlotCheckBasis

    /** The rulebook did not answer for one of them: nothing is saved. */
    data object RulesUnavailable : SlotCheckBasis

    /**
     * What this company keeps of somebody whose own company is another one, their leave settings in it, was refused or its read
     * failed: the website and the iPhone ask nothing of the rulebook then, since without them it would answer for the usual 25 days.
     */
    data object SettingsNotRead : SlotCheckBasis

    /** [balance]: as [LeaveRequestBasis.balance], with the adjustments that are known where they could not all be read. */
    data class Known(val balance: JsonObject) : SlotCheckBasis
}

/**
 * [SlotCheckBasis] from what was read. [details]: the person's details in a company that is not their own (null: on their
 * account). [base]: [LeaveBalanceInputs.base] with those details ([OwnDetailsRead.toCheck]); null while it is not known. A pay
 * record or adjustments that only took long are still loading, though the page has stopped waiting for them.
 */
internal fun slotCheckBasis(
    details: OwnDetailsRead?, leaveUnread: NotRead?, pay: LeavePayRecord, base: Map<String, JsonElement>?, adjustments: LeaveAdjustments?, nonWorkingDayKeys: List<String>,
): SlotCheckBasis {
    val rows = adjustments as? LeaveAdjustments.Rows
    return when {
        details?.noRules == true -> SlotCheckBasis.RulesUnavailable
        details?.toCheck?.read == MemberDetailsRead.Failed -> SlotCheckBasis.SettingsNotRead
        leaveUnread == NotRead.WAITING || (pay as? LeavePayRecord.On)?.timedOut == true || rows?.timedOut == true -> SlotCheckBasis.Loading
        else -> leaveCheckBalance(base, rows?.rows, nonWorkingDayKeys)?.let(SlotCheckBasis::Known) ?: SlotCheckBasis.Loading
    }
}

/**
 * The picks' summary under the chips (iOS `HolidayView.submitButton`; rulebook `leavePicksSummary`, 1.125.0 P199):
 * [total] the days picked ("1.5"), [oneDay] for "day" / "days", [remainingAfter] the days left after the picks (`leavePicksAfter`,
 * by the leave year the days are in; null without an allowance or while the balance loads), [over] when the picks are more than the days left, and
 * `leaveRequestCheck`'s [warning] (P56: the allowance warning, sending is still allowed). A day already taken is said only after Submit
 * ([LeaveRequester.submit]'s [LeaveRequestResult.Refused]), as iOS.
 */
data class LeaveSelectionPreview(
    val total: String,
    val oneDay: Boolean,
    val remainingAfter: String?,
    val over: Boolean,
    val warning: String?,
)

/** What saving the person's picks did ([LeaveRequester.submit]). */
sealed interface LeaveRequestResult {
    /**
     * Saved: [pendingSync] when any part waits for the server (held by Firestore past its wait, or queued offline: iOS
     * `isPendingSync`); [selfBooked] approved straight onto the allowance (iOS "Annual leave booked for …").
     */
    data class Sent(val selfBooked: Boolean, val pendingSync: Boolean) : LeaveRequestResult

    /** The rulebook refused it ([message] its words, for example `LEAVE_REQUEST_DAY_TAKEN_MESSAGE`); nothing new was written. */
    data class Refused(val message: String) : LeaveRequestResult

    /** Offline and the rulebook says this is online only (`OFFLINE_ONLINE_ONLY_MESSAGE`); nothing was written. */
    data class OnlineOnly(val message: String) : LeaveRequestResult

    /** No rulebook answer: "Couldn't load the rules — try again". */
    data object RulesUnavailable : LeaveRequestResult

    /** The person's leave was not read, so the days could not be checked ([LeaveRequestBasis.leaveUnread]); nothing was written. */
    data object LeaveNotRead : LeaveRequestResult

    /** The server refused it or it could not be sent; [message] is for the error alert (null: the app's fallback). */
    data class Failed(val message: String?) : LeaveRequestResult

    /**
     * The picks made more than one document, queued offline one by one, and a later one could not be queued: the earlier
     * ones were (with a signal they go in one batch, all or none). [savedDayKeys] are the picks now saved or queued (`leaveRecordDayKeys` of each saved document;
     * empty when the engine had no answer), [problem] what stopped the rest.
     */
    data class PartlySent(
        val selfBooked: Boolean,
        val pendingSync: Boolean,
        val savedDayKeys: Set<String>,
        val problem: LeaveRequestResult,
    ) : LeaveRequestResult
}

/**
 * Book time off: the person's own leave (RULEBOOK §9 self-booking, §2 offline; iOS `HolidayView.submitHoliday` and
 * `HolidayStore.createRequests` / `queueCreate`). Kotlin decides nothing:
 *
 * - `leaveRequestCheck(picks, records, balance)` refuses a day that already has leave (iOS `hasExistingHoliday`);
 * - `holidayRequestRanges(picks, zone)` joins the picks into one document per range, each `holidayRequestCreateDocument`
 *   (pending, or approved by the person when `canSelfBookAnnualLeave`);
 * - online, they are written together with [FirestoreWriter.batch] (all or none, as web's one batch) and wait at most
 *   [FirestoreWriter.SERVER_ANSWER_LIMIT_MILLIS]; a slow server leaves them to Firestore (Pending sync);
 * - offline, it is queued as a [OutboxOperation.LEAVE_CREATE] only when `offlineAvailability('annual_leave.request')`
 *   allows it, after `CreateDocumentFields.problem` found nothing wrong with it; the replay checks it again
 *   ([us.projectplanner.android.data.offline.OutboxReplayer]);
 * - a pending request tells its approvers ([BookingLeaveNotices.leaveRequested]) now, or once the server confirms it.
 *   The notice is handed over before a late confirmation can reach [BookingLeaveNotices.settled], so a request held by
 *   Firestore never confirms before its notice is held.
 *
 * Writes go to the open organisation only ([LeaveRequestBasis.organizationId]).
 */
class LeaveRequester(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val outbox: OutboxStore,
    private val online: StateFlow<Boolean>,
    private val notices: LeaveRequestNotices,
    /** Where a late confirmation is passed on; it outlives the screen. */
    private val scope: CoroutineScope,
    private val now: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString().uppercase() },
) {
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }

    /** The summary of [picks] ([LeaveSelectionPreview]); null when the engine had no answer. */
    suspend fun preview(basis: LeaveRequestBasis, picks: List<LeavePick>): LeaveSelectionPreview? = leaveSelectionPreview(engine, basis, picks)

    /** The days of [picks] in the rulebook's words, a morning or an afternoon as half a day: "0.5 days", "1 day" (`leavePicksSummary`, `leaveDaysText`). Null: no answer. */
    suspend fun daysText(picks: List<LeavePick>): String? = engine.leavePicksSummary(picks, null)?.totalText?.toDoubleOrNull()?.let { engine.leaveDaysText(it) }

    /** Saves [picks] for the signed-in person ([LeaveRequestBasis.uid]). */
    suspend fun submit(basis: LeaveRequestBasis, picks: List<LeavePick>): LeaveRequestResult {
        if (picks.isEmpty()) return LeaveRequestResult.RulesUnavailable
        if (basis.leaveUnread != null && online.value) return LeaveRequestResult.LeaveNotRead
        val check = engine.leaveRequestCheck(picks, basis.records, basis.checkBalance) ?: return LeaveRequestResult.RulesUnavailable
        check.refusal?.let { return LeaveRequestResult.Refused(it) }
        val ranges = engine.holidayRequestRanges(picks, basis.timeZone) ?: return LeaveRequestResult.RulesUnavailable
        if (ranges.isEmpty()) return LeaveRequestResult.RulesUnavailable
        val org = basis.organizationId.trim()
        if (org.isEmpty() || '/' in org) return LeaveRequestResult.RulesUnavailable

        // Every document is made before anything is written, so a builder that has no answer writes nothing.
        val documents = ranges.map { range ->
            val id = newId()
            val input = JsonObject(mapOf(
                "id" to JsonPrimitive(id),
                "organizationId" to JsonPrimitive(org),
                "userId" to JsonPrimitive(basis.uid),
                "operativeId" to JsonNull,
                "startDayKey" to JsonPrimitive(range.startDayKey),
                "endDayKey" to JsonPrimitive(range.endDayKey),
                "timeSlot" to JsonPrimitive(range.timeSlot),
                "status" to JsonPrimitive(if (basis.selfBooks) STATUS_APPROVED else STATUS_PENDING),
                "approvedByUserId" to (if (basis.selfBooks) JsonPrimitive(basis.uid) else JsonNull),
                "timeZone" to JsonPrimitive(basis.timeZone),
            ))
            when (val answer = engine.holidayRequestCreateDocument(input)) {
                is CreateDocumentAnswer.Ok -> Planned(answer.document, "organizations/$org/$HOLIDAY_BOOKINGS/${answer.document.documentId}", range.startDayKey, range.endDayKey)
                is CreateDocumentAnswer.Refused, null -> return LeaveRequestResult.RulesUnavailable
            }
        }
        return if (online.value) sendNow(basis, documents) else queue(basis, documents)
    }

    private data class Planned(val document: CreateDocument, val path: String, val startDayKey: String, val endDayKey: String)

    /** The approvers' notice for one saved document (iOS `leaveNotice(for:requesterUserId:requesterName:)`). */
    private fun notice(basis: LeaveRequestBasis, planned: Planned) = DeferredLeaveNotice(
        holidayId = planned.document.documentId,
        organizationId = basis.organizationId.trim(),
        actorUid = basis.uid,
        requesterUserId = basis.uid,
        assignedManagerUserId = basis.person.text("assignedManagerUserId"),
        requesterName = basis.requesterName,
        startDayKey = planned.startDayKey,
        endDayKey = planned.endDayKey,
    )

    /** Every range of the request in one batch (web `holidayStore.createRequests`): all of it is saved or none, never half a request. */
    private suspend fun sendNow(basis: LeaveRequestBasis, documents: List<Planned>): LeaveRequestResult {
        val org = basis.organizationId.trim()
        // A late answer waits until every notice has been handed over (held or sent), so it can always release them.
        val handedOver = CompletableDeferred<Unit>()
        val result = try {
            val result = writeOrFailed {
                writer.batch(
                    ops = documents.map { BatchWrite.CreateDocument(it.path, it.document) },
                    uid = basis.uid,
                    trigger = SyncWriteTrigger.USER_ACTION,
                    wait = FirestoreWriter.SERVER_ANSWER_LIMIT_MILLIS,
                    onSettledAfterTimeout = { error ->
                        scope.launch {
                            handedOver.await()
                            for (planned in documents) notices.settled(planned.document.documentId, org, confirmed = error == null)
                        }
                    },
                )
            }
            if (!basis.selfBooks && (result == WriteResult.Saved || result == WriteResult.PendingSync)) {
                for (planned in documents) tellApprovers(notice(basis, planned), pendingSync = result == WriteResult.PendingSync)
            }
            result
        } finally {
            handedOver.complete(Unit)
        }
        return when (result) {
            WriteResult.Saved, WriteResult.NothingToWrite -> LeaveRequestResult.Sent(basis.selfBooks, pendingSync = false)
            WriteResult.PendingSync -> LeaveRequestResult.Sent(basis.selfBooks, pendingSync = true)
            is WriteResult.Refused -> LeaveRequestResult.Refused(result.message)
            WriteResult.RulesUnavailable, WriteResult.NotAllowed -> LeaveRequestResult.RulesUnavailable
            is WriteResult.Failed -> LeaveRequestResult.Failed(engine.failureWords(NotSaved.LEAVE_BOOK, result))
        }
    }

    private suspend fun queue(basis: LeaveRequestBasis, documents: List<Planned>): LeaveRequestResult {
        val availability = engine.offlineAvailability(QUEUE_ACTION) ?: return LeaveRequestResult.RulesUnavailable
        if (availability != OfflineAvailability.ALLOWED_OFFLINE) return onlineOnly()
        // A document the writer would never write is not queued (plan 1.123.0 #203 L3): it would only fail later.
        for (planned in documents) {
            when (CreateDocumentFields.problem(planned.document, planned.path)) {
                null -> Unit
                CreateFields.NoAnswer -> return LeaveRequestResult.RulesUnavailable
                else -> return LeaveRequestResult.Failed(null)
            }
        }
        val saved = mutableListOf<Planned>()
        for (planned in documents) {
            val id = planned.document.documentId
            val org = basis.organizationId.trim()
            // Checked above ([CreateDocumentFields.problem]), so never null here; a null is a failed save all the same.
            val payload = DocumentCreatePayload.of(planned.path, planned.document)
                ?: return stopped(basis, saved, pendingSync = true, LeaveRequestResult.Failed(null))
            // Held before the entry exists, so its replay always finds the notice to release (iOS
            // `notifyHolidayRequestSubmittedWhenSynced(pendingSync: true)` after `queueCreate`, which can't replay meanwhile).
            // A phone that cannot hold it does not keep the request either: sent later, nobody would be told of it.
            if (!basis.selfBooks && !tellApprovers(notice(basis, planned), pendingSync = true)) {
                return stopped(basis, saved, pendingSync = true, notKept())
            }
            val entry = OutboxEntry(
                id = newId(),
                actionId = QUEUE_ACTION,
                operation = OutboxOperation.LEAVE_CREATE,
                organizationId = org,
                userId = basis.uid,
                entityId = id,
                payload = json.encodeToJsonElement(DocumentCreatePayload.serializer(), payload) as JsonObject,
                createdAtMs = now(),
            )
            val queued = outbox.enqueue(entry)
            if (queued != OutboxStore.EnqueueResult.Queued) {
                // Nothing will be sent, so nobody is told.
                notices.settled(id, org, confirmed = false)
                val problem = when (queued) {
                    OutboxStore.EnqueueResult.NotKept -> notKept()
                    OutboxStore.EnqueueResult.OnlineOnly -> onlineOnly()
                    else -> LeaveRequestResult.RulesUnavailable
                }
                return stopped(basis, saved, pendingSync = true, problem)
            }
            saved += planned
        }
        return LeaveRequestResult.Sent(basis.selfBooks, pendingSync = true)
    }

    /** A write that threw (not a cancellation) is a failed save, as one that answered [WriteResult.Failed]. */
    private suspend fun writeOrFailed(write: suspend () -> WriteResult): WriteResult = try {
        write()
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        engine.writeThrew(e)
    }

    /** [problem] when nothing was saved yet, else [LeaveRequestResult.PartlySent] naming the picks that were. */
    private suspend fun stopped(basis: LeaveRequestBasis, saved: List<Planned>, pendingSync: Boolean, problem: LeaveRequestResult): LeaveRequestResult {
        if (saved.isEmpty()) return problem
        val dayKeys = mutableSetOf<String>()
        for (planned in saved) {
            val record = JsonObject(mapOf(
                "startDayKey" to JsonPrimitive(planned.startDayKey),
                "endDayKey" to JsonPrimitive(planned.endDayKey),
            ))
            dayKeys += engine.leaveRecordDayKeys(record, basis.timeZone, emptyList()) ?: return LeaveRequestResult.PartlySent(basis.selfBooks, pendingSync, emptySet(), problem)
        }
        return LeaveRequestResult.PartlySent(basis.selfBooks, pendingSync, dayKeys, problem)
    }

    /**
     * Notices are best effort: one that fails never undoes a save already made (iOS `try?`), and is not retried. False when it
     * failed, for a request that is not queued yet ([queue]).
     */
    private suspend fun tellApprovers(notice: DeferredLeaveNotice, pendingSync: Boolean): Boolean = try {
        notices.leaveRequested(notice, pendingSync)
        true
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        false
    }

    /** The phone could not keep it (no space left, say): the rulebook's words for a change not saved (`LATE_REFUSAL_MESSAGE`). */
    private suspend fun notKept(): LeaveRequestResult =
        engine.lateRefusalMessage()?.let { LeaveRequestResult.Failed(it) } ?: LeaveRequestResult.RulesUnavailable

    private suspend fun onlineOnly(): LeaveRequestResult =
        engine.offlineOnlineOnlyMessage()?.let { LeaveRequestResult.OnlineOnly(it) } ?: LeaveRequestResult.RulesUnavailable

    companion object {
        /** The rulebook's action id for a person's own leave request (`offlineAvailability`, RULEBOOK §2). */
        const val QUEUE_ACTION = "annual_leave.request"
        private const val HOLIDAY_BOOKINGS = "holidayBookings"
        private const val STATUS_PENDING = "pending"
        private const val STATUS_APPROVED = "approved"
    }
}

/**
 * [LeaveSelectionPreview] for [picks]: `leavePicksSummary` for the days picked ("1.5 days"), `leavePicksAfter` (1.201.0) for
 * "Remaining after" and its red, by the leave year the days are in, and `leaveRequestCheck` for the warning, both with the
 * same records and balance. Without an allowance, or while the balance loads, no figure after the picks is shown. Null
 * when the engine had no answer.
 */
suspend fun leaveSelectionPreview(engine: RulebookEngine, basis: LeaveRequestBasis, picks: List<LeavePick>): LeaveSelectionPreview? {
    val check = engine.leaveRequestCheck(picks, basis.records, basis.checkBalance) ?: return null
    val after = basis.balance?.let { engine.leavePicksAfter(picks, basis.records, it, basis.todayKey) ?: return null }?.takeIf { it.hasAllowance }
    val summary = engine.leavePicksSummary(picks, remaining = null) ?: return null
    return LeaveSelectionPreview(summary.totalText, summary.oneDay, after?.text, after?.over == true, check.warning)
}
