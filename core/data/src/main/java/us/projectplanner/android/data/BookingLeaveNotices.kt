package us.projectplanner.android.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.offline.OutboxEntry
import us.projectplanner.android.data.offline.OutboxFile
import us.projectplanner.android.data.offline.OutboxFollowUps
import us.projectplanner.android.data.offline.OutboxOperation
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.rulebook.CreateDocumentAnswer
import us.projectplanner.android.rulebook.NoticeText
import us.projectplanner.android.rulebook.NotificationStored
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.annualLeaveAdjustedNotices
import us.projectplanner.android.rulebook.annualLeaveAdjustmentAuthorName
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.BookedDays
import us.projectplanner.android.rulebook.bookingBookedByText
import us.projectplanner.android.rulebook.bookingCreatedNoticeType
import us.projectplanner.android.rulebook.bookingCreatedNotices
import us.projectplanner.android.rulebook.holidayRequestNotice
import us.projectplanner.android.rulebook.holidayRequestRecipients
import us.projectplanner.android.rulebook.holidayRequestSubmittedType
import us.projectplanner.android.rulebook.jobCreatedNotices
import us.projectplanner.android.rulebook.notificationCreateDocument
import us.projectplanner.android.rulebook.personIdSet
import us.projectplanner.android.rulebook.text

/**
 * One booked id in one save: the id the bookings are filed under, the organisation days booked under it, and the ids those
 * bookings are STORED under ([bookingIds]), which tell a second booking on the same day and job from a repeat (P954).
 */
data class BookedPerson(val bookedPersonId: String, val dayKeys: List<String>, val bookingIds: List<String>)

/**
 * One booking save's "You've Been Booked" notices ([BookingLeaveNotices.bookingCreated]).
 *
 * @property organizationId the organisation the bookings were saved in (the notices are written there).
 * @property actorUid the signed-in account that booked (the rows' `actorUserId`, and the writer's uid).
 * @property booker the booker as `parseUserDocument` reads them (`bookingCreatedRecipients`' actor, `bookingBookedByText`).
 * @property roster the organisation's people (parsed users), [catalogue] its operatives rows.
 * @property job `{ id, jobNumber, siteName }`: the stored job id and its words; null for no job.
 * @property jobCatalogue `projects` or `smallWorks` (the row's `catalogue`), or null.
 * @property people everyone booked in the save.
 * @property place `{ locationType, customLocationName }` of a manager's booking that is on no job (1.188.0, point 66); else null.
 */
data class BookingNoticeSave(
    val organizationId: String,
    val actorUid: String,
    val booker: JsonObject,
    val roster: List<JsonObject>,
    val catalogue: List<JsonObject>?,
    val job: JsonObject?,
    val jobCatalogue: String?,
    val people: List<BookedPerson>,
    val place: JsonObject? = null,
)

/**
 * One `holiday_request_submitted` notice: a leave request, or a request to cancel approved leave, made by
 * [requester]. iOS `DeferredLeaveNotice` (Core/DeferredLeaveNotices.swift), with the organisation's day keys in place of
 * iOS's dates (RULEBOOK §1: days are day keys in the organisation zone).
 *
 * @property holidayId the leave record's stored document id: the queued entry's `entityId`, the row's `relatedId`.
 * @property organizationId the organisation the request was saved in; the notice is written there, also when another
 *   organisation is open by the time it is sent (as iOS).
 * @property actorUid the account that asked (the rows' `actorUserId`, the writer's uid).
 * @property requesterUserId the requester's account id. Only the id is kept on the phone: the person is read from
 *   the organisation's roster when the notice is sent (iOS `holidayRequestTargets`), never from a stored copy.
 * @property assignedManagerUserId the requester's stored line manager id, sent only when the roster has no row for
 *   them (iOS `DeferredLeaveNotice.assignedManagerUserId`, the same fallback).
 * @property requesterName the name the notice shows (`leaveRequesterName`, 1.125.0 P189 a, worked out by the caller).
 * @property startDayKey the first day, [endDayKey] the last (`YYYY-MM-DD`, organisation days).
 * @property cancellationRequestedAtMs a request to cancel's own stored `cancellationRequestedAt`, so asking again is a new
 *   notice (1.188.0, point 80). Null for a leave request, and for one this phone kept before.
 */
@Serializable
data class DeferredLeaveNotice(
    val holidayId: String,
    val organizationId: String,
    val actorUid: String,
    val requesterUserId: String,
    val assignedManagerUserId: String? = null,
    val requesterName: String?,
    val startDayKey: String,
    val endDayKey: String?,
    val cancellation: Boolean = false,
    val cancellationRequestedAtMs: Long? = null,
) {
    /** iOS `matches`: the same record (without case) in the same organisation. */
    fun matches(entityId: String, organizationId: String): Boolean =
        holidayId.trim().equals(entityId.trim(), ignoreCase = true) && this.organizationId.trim() == organizationId.trim()
}

/**
 * The leave notices waiting for their request to reach the server, kept on the phone across launches (iOS
 * `DeferredLeaveNoticeQueue`, `UserDefaults` "deferred_leave_notices_v1"). [file] is an [OutboxFile]
 * ([us.projectplanner.android.data.offline.AtomicOutboxFile] on the phone, in memory in tests), read and written on [io].
 * The list here is always what the file holds: it changes once the file is written, never before.
 */
class DeferredLeaveNoticeQueue(private val file: OutboxFile, private val io: CoroutineDispatcher = Dispatchers.IO) {
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(DeferredLeaveNotice.serializer())
    private val lock = Mutex()
    private var loaded: List<DeferredLeaveNotice>? = null

    /** Every waiting notice, oldest first. */
    suspend fun all(): List<DeferredLeaveNotice> = lock.withLock { load() }

    /**
     * Holds [notice], replacing one for the same record, organisation and kind (iOS `enqueue`). Throws when the phone could not
     * keep it (no space left, say): nothing is held then.
     */
    suspend fun enqueue(notice: DeferredLeaveNotice) = lock.withLock {
        save(load().filterNot { it.matches(notice.holidayId, notice.organizationId) && it.cancellation == notice.cancellation } + notice)
    }

    /**
     * The notices [entityId] in [organizationId] releases, removed from the queue (iOS `take`). While the file cannot be written
     * they are released all the same and stay in it: sent twice they are one row (its id is the rulebook's), kept back they
     * would never be told.
     */
    suspend fun take(entityId: String, organizationId: String): List<DeferredLeaveNotice> = lock.withLock {
        val list = load()
        val released = list.filter { it.matches(entityId, organizationId) }
        if (released.isNotEmpty()) {
            try {
                save(list - released.toSet())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Still held, as the file says.
            }
        }
        released
    }

    /** [actorUid] chose to sign out: their queued requests went, so nothing held for them will be released. */
    suspend fun clear(actorUid: String) = lock.withLock {
        val list = load()
        val left = list.filterNot { it.actorUid.trim() == actorUid.trim() }
        if (left.size < list.size) save(left)
    }

    private suspend fun load(): List<DeferredLeaveNotice> = loaded ?: withContext(io) {
        val text = file.read()
        if (text.isNullOrBlank()) emptyList() else try {
            json.decodeFromString(serializer, text)
        } catch (e: Exception) {
            file.keepAside(text)
            emptyList()
        }
    }.also { loaded = it }

    /** The file first, then the list. A page that closes meanwhile never parts the two. */
    private suspend fun save(list: List<DeferredLeaveNotice>) = withContext(NonCancellable) {
        val text = json.encodeToString(serializer, list)
        withContext(io) { file.write(text) }
        loaded = list
    }
}

/**
 * Where a leave request hands its approvers' notice ([BookingLeaveNotices]; a fake in tests): told now, or held until
 * the request settles ([settled]).
 */
interface LeaveRequestNotices {
    suspend fun leaveRequested(notice: DeferredLeaveNotice, pendingSync: Boolean): NoticeReport

    fun settled(entityId: String, organizationId: String, confirmed: Boolean)
}

/**
 * Where a booking save hands its "You've Been Booked" notices ([BookingLeaveNotices.bookingCreated]; a fake in tests).
 * [BookingSaver] calls it once per save, with every kept booking grouped per person, and once for each Replace the server
 * confirmed only after the save had ended.
 */
fun interface BookingCreatedNotices {
    suspend fun bookingCreated(save: BookingNoticeSave): NoticeReport
}

/** An organisation's people for the recipient rules (parsed users), or null when they could not be read. */
fun interface NoticeRosterSource {
    suspend fun roster(organizationId: String): List<JsonObject>?
}

/** What sending one save's notices did. Notices are best effort: nothing here undoes or holds back the save. */
data class NoticeReport(
    /** Rows written (or held by Firestore to send). */
    val written: Int = 0,
    /** Rows whose id was already stored: left alone, their read state kept (`notificationCreateDocument` refused `already_stored`). */
    val alreadyStored: Int = 0,
    /** Rows the writer did not write (refused, failed, or not an inbox row). */
    val notWritten: Int = 0,
    /**
     * Of [notWritten], the rows this account was refused both ways: it may not read the stored row, nor write there. The
     * security rules answer a row that is stored for somebody else and one they do not accept alike, so such a row may be
     * there already.
     */
    val unreadable: Int = 0,
    /** The rulebook had no answer, so at least one notice was not even worded: nothing was guessed. */
    val rulesUnavailable: Boolean = false,
    /** Held until the request reaches the server ([BookingLeaveNotices.leaveRequested] while Pending sync). */
    val held: Boolean = false,
) {
    operator fun plus(other: NoticeReport) = NoticeReport(
        written + other.written,
        alreadyStored + other.alreadyStored,
        notWritten + other.notWritten,
        unreadable + other.unreadable,
        rulesUnavailable || other.rulesUnavailable,
        held || other.held,
    )
}

/**
 * The notices a booking save and a leave request send (S2; RULEBOOK §13 "Booking and leave request notice words",
 * 1.123.0, owner decisions 14 Dec P53 / P55; §2 for requests made offline). The twin of iOS
 * `NotificationService.notifyBookedUsers`, `notifyHolidayRequestSubmitted` and `Core/DeferredLeaveNotices.swift`, with
 * `FirebaseBackend.saveNotification`. Every decision is the rulebook's:
 *
 * - **Who, words, row id, `dayKey`, `relatedId`**: `bookingCreatedNotices` (1.125.0, P191: one row per person per
 *   save whichever ids were booked, never the booker, every day listed, "Sam Lee booked you for C123 Station Rd on
 *   14 Dec 2026, 15 Dec 2026.") with `bookedBy` = `bookingBookedByText(booker)` (P53) and the type
 *   `BOOKING_CREATED_NOTICE_TYPE` (P192); `holidayRequestRecipients(requester, roster)` (nobody when the leave saves
 *   approved) and `holidayRequestNotice`.
 * - **The row**: `notificationCreateDocument(input, stored)` (1.125.0, P190), `createdAt` the server time, no write
 *   metadata. `stored` is what the read found: `exists` is refused (its read state kept), `missing` and `unreadable`
 *   are written (owner decision 16 Dec).
 * - **When**: a leave request still Pending sync holds its notices ([DeferredLeaveNoticeQueue]) until the server confirms
 *   it — a queued entry through [settled] ([OutboxFollowUps]), a write Firestore held past its wait through [settled]
 *   with the record id — and a refused or discarded request tells nobody (iOS `notifyHolidayRequestSubmittedWhenSynced`).
 *   Booking notices go as soon as Save is pressed, offline too (RULEBOOK §13, owner decision 16 Dec).
 * - **Annual leave adjusted** (§4.4, §13): every row `annualLeaveAdjustedNotices` gives (1.131.0, P281: each admin but
 *   the actor, the reason only as the inbox row's `detail`, never pushed, `relatedId` the person), sent once the
 *   adjustment is saved ([annualLeaveAdjusted]).
 * - **New Project / New Small Works** (§13, 1.128.0 P223): every row `jobCreatedNotices` gives (each admin but the
 *   creator), sent once the new job is saved ([jobCreated]).
 *
 * Each row is one whole-document create ([FirestoreWriter.createDocument], a plain set at the rulebook's id).
 */
class BookingLeaveNotices(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val reader: DocumentReader,
    private val rosters: NoticeRosterSource,
    private val queue: DeferredLeaveNoticeQueue,
    /** Where held notices are released and the queue is cleared; it outlives any screen. */
    private val scope: CoroutineScope,
    /**
     * The account signed in now, or null. A notice held by a write Firestore kept past its wait is sent only while
     * the account that asked is still signed in ([settled]); queued entries are checked by the replayer itself.
     */
    private val signedInUid: () -> String?,
) : OutboxFollowUps, LeaveRequestNotices, BookingCreatedNotices, AnnualLeaveAdjustedNotices, CompanyActivityNotices, JobCreatedNotices,
    NoticeRowWriter {

    // MARK: - Bookings

    /**
     * "You've Been Booked" for everyone [save] booked: `bookingCreatedNotices` (1.125.0, P191) gives every row of the
     * save — one per person whichever ids their bookings are filed under, never the booker (booking yourself tells
     * nobody), each listing all their days — with `bookedBy` = `bookingBookedByText(booker)` (P53) and the stored type
     * `BOOKING_CREATED_NOTICE_TYPE` (P192). Sent as soon as Save is pressed, offline too (owner decision 16 Dec).
     */
    override suspend fun bookingCreated(save: BookingNoticeSave): NoticeReport {
        if (save.people.isEmpty()) return NoticeReport()
        val bookedBy = engine.bookingBookedByText(save.booker) ?: return NoticeReport(rulesUnavailable = true)
        val type = engine.bookingCreatedNoticeType() ?: return NoticeReport(rulesUnavailable = true)
        val rows = engine.bookingCreatedNotices(
            booked = save.people.map { BookedDays(it.bookedPersonId, it.dayKeys, it.bookingIds) },
            booker = save.booker,
            roster = save.roster,
            operatives = save.catalogue,
            bookedBy = bookedBy,
            job = save.job,
            place = save.place,
        ) ?: return NoticeReport(rulesUnavailable = true)
        var report = NoticeReport()
        for (row in rows) {
            report += write(save.organizationId, save.actorUid, type, row.notice, row.recipientUserId, save.jobCatalogue, SyncWriteTrigger.USER_ACTION)
        }
        return report
    }

    // MARK: - Leave requests

    /**
     * A leave request (or cancellation request) was saved: its approvers are told now, or, while the request is
     * [pendingSync] (queued offline, or held by Firestore past its wait), once the server confirms it ([settled]).
     * iOS `notifyHolidayRequestSubmittedWhenSynced`.
     */
    override suspend fun leaveRequested(notice: DeferredLeaveNotice, pendingSync: Boolean): NoticeReport {
        if (pendingSync) {
            queue.enqueue(notice)
            return NoticeReport(held = true)
        }
        return send(notice, SyncWriteTrigger.USER_ACTION)
    }

    /**
     * The leave record [entityId] in [organizationId] settled: its held notices are sent when [confirmed], dropped when
     * not (iOS `entryFinished` and `LeaveWriteAck.settled`). Returns at once; the work runs in [scope], where nothing that
     * fails (a full phone, say) may reach the app.
     *
     * A notice is sent only while the account that asked ([DeferredLeaveNotice.actorUid]) is the one signed in
     * ([signedInUid]): a write that settles after a sign-out or an account switch tells nobody, as a queued entry that
     * settles late (`OutboxReplayer.late`).
     */
    override fun settled(entityId: String, organizationId: String, confirmed: Boolean) {
        scope.launch {
            val released = try {
                queue.take(entityId, organizationId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The file could not be read: what it holds stays in it.
                return@launch
            }
            if (!confirmed) return@launch
            for (notice in released) {
                try {
                    if (signedInUid()?.trim()?.takeIf { it.isNotEmpty() } != notice.actorUid.trim()) continue
                    send(notice, SyncWriteTrigger.OFFLINE_REPLAY)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Best effort, as iOS: a notice that fails is not retried.
                }
            }
        }
    }

    /** A queued leave request settled ([OutboxFollowUps]). Other queued changes hold no notices. */
    override fun settled(entry: OutboxEntry, confirmed: Boolean) {
        if (entry.operation != OutboxOperation.LEAVE_CREATE) return
        settled(entry.entityId, entry.organizationId, confirmed)
    }

    /** Awaited by the sign-out ([OutboxFollowUps.forgotten]), so the next account's held notices are never wiped. */
    override suspend fun forgotten(userId: String) {
        queue.clear(userId)
    }

    /**
     * `holidayRequestRecipients` over the request's own organisation's roster ([rosters]), then one
     * `holidayRequestNotice` row each (iOS `sendDeferredLeaveNotice` → `notifyHolidayRequestSubmitted`). No roster:
     * nothing is written (iOS: "roster … did not load; no request notice written").
     */
    private suspend fun send(notice: DeferredLeaveNotice, trigger: String): NoticeReport {
        val roster = rosters.roster(notice.organizationId) ?: return NoticeReport(notWritten = 1)
        val type = engine.holidayRequestSubmittedType() ?: return NoticeReport(rulesUnavailable = true)
        val requester = requester(notice, roster) ?: return NoticeReport(rulesUnavailable = true)
        val recipients = engine.holidayRequestRecipients(requester, roster) ?: return NoticeReport(rulesUnavailable = true)
        var report = NoticeReport()
        for (approver in recipients) {
            val answer = engine.holidayRequestNotice(
                approverUserId = approver,
                holidayId = notice.holidayId,
                requesterName = notice.requesterName,
                startDayKey = notice.startDayKey,
                endDayKey = notice.endDayKey,
                cancellation = notice.cancellation,
                cancellationRequestedAtMs = notice.cancellationRequestedAtMs,
            )
            val text = answer?.value
            report += when {
                answer == null -> NoticeReport(rulesUnavailable = true)
                text == null -> NoticeReport(notWritten = 1)
                else -> write(notice.organizationId, notice.actorUid, type, text, approver, null, trigger)
            }
        }
        return report
    }

    /**
     * The requester as `holidayRequestRecipients` takes them, read now (iOS `holidayRequestTargets`,
     * NotificationService.swift :2324–2349): their row on [roster] — the row whose id is theirs exactly, else the one
     * whose id is among the ids the rulebook says they go by (`personIdSet`: own, former and same-email ids) — else
     * `{ id }` with the stored
     * `assignedManagerUserId` (iOS `requesterPayload(nil, fallbackUserId:)` plus the legacy manager id). Null without
     * an answer.
     */
    private suspend fun requester(notice: DeferredLeaveNotice, roster: List<JsonObject>): JsonObject? {
        val id = notice.requesterUserId.trim()
        val bare = JsonObject(mapOf("id" to JsonPrimitive(id)))
        // Their own row first (iOS `users.first { $0.id == requesterId }`), so a same-email or former id's row never
        // stands in for it.
        roster.firstOrNull { it.text("id")?.trim() == id }?.let { return it }
        val ids = engine.personIdSet(bare, JsonArray(roster))?.map { it.lowercase() }?.toSet() ?: return null
        roster.firstOrNull { row -> row.text("id")?.trim()?.lowercase()?.let { it in ids } == true }?.let { return it }
        val manager = notice.assignedManagerUserId?.trim().orEmpty()
        return if (manager.isEmpty()) bare else JsonObject(bare + ("assignedManagerUserId" to JsonPrimitive(manager)))
    }

    // MARK: - Annual leave adjusted

    /**
     * "Annual leave adjusted" to every admin but the person who made it (iOS `notifyAnnualLeaveAdjusted` →
     * `saveCompanyActivityNotice`): `annualLeaveAdjustedNotices` (rulebook 1.131.0, P281) over the organisation's roster
     * ([rosters]) gives every row whole — who (`companyActivityRecipients`, never the actor), the words, the type,
     * `relatedId` the person (tapping opens their leave page), the reason only as the inbox row's `detail` (never pushed)
     * and the row id (`notificationDocumentId` of `annualLeaveAdjusted|{adjustment id}|{recipient}`, so a retry never
     * writes two). No roster: nothing is written (as a leave request's notice).
     */
    override suspend fun annualLeaveAdjusted(notice: AnnualLeaveAdjustedNotice): NoticeReport {
        val roster = rosters.roster(notice.organizationId) ?: return NoticeReport(notWritten = 1)
        val rows = engine.annualLeaveAdjustedNotices(
            adjustmentId = notice.adjustmentId,
            personId = notice.personUserId,
            days = notice.days,
            reason = notice.reason,
            personName = notice.personName,
            actorName = notice.actorName,
            organizationId = notice.organizationId,
            actorUserId = notice.actorUid,
            actorEmail = notice.actor.text("email"),
            roster = roster,
        ) ?: return NoticeReport(rulesUnavailable = true)
        var report = NoticeReport()
        for (row in rows) report += writeRow(notice.organizationId, notice.actorUid, row, SyncWriteTrigger.USER_ACTION)
        return report
    }

    // MARK: - Company activity

    /**
     * Rows the rulebook has already worded and addressed — `operativeCreatedNotices` (1.128.0, P231: "Operative added"
     * to the admins, never the adder; iOS `notifyOperativeInvited` → `saveCompanyActivityNotice`) and a leave decision's
     * `holidayDecisionNotice` (1.131.0, P274; [LeaveDecider], iOS `notifyHolidayRequestDecisionToUser`).
     * Each row is a `notificationCreateDocument` input with its id, words, recipient and `relatedId`; a row missing any
     * of them is not written. Sent at once (adding a person is online only).
     */
    override suspend fun companyActivity(rows: List<JsonObject>, actorUid: String): NoticeReport {
        var report = NoticeReport()
        for (row in rows) {
            val id = row.text("id")
            val organizationId = row.text("organizationId")
            val type = row.text("type")
            val title = row.text("title")
            val message = row.text("message")
            val userId = row.text("userId")
            if (id == null || organizationId == null || type == null || title == null || message == null || userId == null) {
                report += NoticeReport(notWritten = 1)
                continue
            }
            report += write(
                organizationId, actorUid, type, NoticeText(id, title, message, null, row.text("relatedId")),
                userId, row.text("catalogue"), SyncWriteTrigger.USER_ACTION,
            )
        }
        return report
    }

    // MARK: - New job

    /**
     * "New Project" / "New Small Works" to every active admin but the creator (iOS `ProjectStore.addProject` /
     * `addSmallWorks` → `NotificationService.notifyProjectCreated` / `notifySmallWorksCreated` →
     * `saveCompanyActivityNotice`): `jobCreatedNotices` (1.128.0, P223) over the organisation's roster ([rosters]) gives
     * every row whole — who, words, type, row id (`notificationDocumentId` of `projectCreated|{job id}|{recipient}`),
     * `relatedId` and `catalogue`. The creator is named as the adjustment notice names its actor
     * (`annualLeaveAdjustmentAuthorName` on the roster: first name and surname, else email, else "Someone"; iOS
     * `creatorDisplayNameForNotifications`, the account's name else email; web proposal P287). No roster: nothing is
     * written.
     */
    override suspend fun jobCreated(notice: JobCreatedNotice): NoticeReport {
        val roster = rosters.roster(notice.organizationId) ?: return NoticeReport(notWritten = 1)
        val actorName = engine.annualLeaveAdjustmentAuthorName(JsonObject(mapOf("createdBy" to JsonPrimitive(notice.actorUid))), roster)
            ?: return NoticeReport(rulesUnavailable = true)
        val job = JsonObject(mapOf(
            "id" to JsonPrimitive(notice.jobId),
            "jobNumber" to JsonPrimitive(notice.jobNumber),
            "siteName" to JsonPrimitive(notice.siteName),
        ))
        val context = JsonObject(mapOf(
            "collection" to JsonPrimitive(notice.collection),
            "actorName" to JsonPrimitive(actorName),
            "organizationId" to JsonPrimitive(notice.organizationId),
            "actorUserId" to JsonPrimitive(notice.actorUid),
            "actorEmail" to JsonPrimitive(notice.actorEmail),
            "roster" to JsonArray(roster),
        ))
        val rows = engine.jobCreatedNotices(job, context) ?: return NoticeReport(rulesUnavailable = true)
        var report = NoticeReport()
        for (row in rows) report += writeRow(notice.organizationId, notice.actorUid, row, SyncWriteTrigger.USER_ACTION)
        return report
    }

    // MARK: - Rows given whole

    /**
     * Rows a rulebook builder gave whole (`bookingCancelledNotices`, [BookingCancelledNotifier]): each [inputs] row is a
     * `notificationCreateDocument` input with its id, written in [organizationId] as [writeRow] describes.
     */
    override suspend fun rows(organizationId: String, actorUid: String, inputs: List<JsonObject>, trigger: String): NoticeReport {
        var report = NoticeReport()
        for (input in inputs) report += writeRow(organizationId, actorUid, input, trigger)
        return report
    }

    // MARK: - One row

    /**
     * One inbox row at the rulebook's id (iOS `FirebaseBackend.saveNotification`): the stored copy is read first and
     * `notificationCreateDocument` (1.125.0, P190) is told what was found — `exists` is refused (`already_stored`: a row
     * is never rewritten, its read state kept), `missing` and `unreadable` (the read failed; owner decision 16 Dec) are
     * written whole ([FirestoreWriter.createDocument]), `createdAt` the server time, no write metadata.
     */
    private suspend fun write(
        organizationId: String,
        actorUid: String,
        type: String,
        notice: NoticeText,
        userId: String,
        catalogue: String?,
        trigger: String,
        /** The inbox-only line under the message (`detail`, never pushed); null for none. */
        detail: String? = null,
    ): NoticeReport {
        val org = organizationId.trim()
        val input = LinkedHashMap<String, JsonElement>()
        input["id"] = JsonPrimitive(notice.id)
        input["organizationId"] = JsonPrimitive(org)
        input["type"] = JsonPrimitive(type)
        input["title"] = JsonPrimitive(notice.title)
        input["message"] = JsonPrimitive(notice.message)
        input["userId"] = JsonPrimitive(userId)
        input["actorUserId"] = JsonPrimitive(actorUid)
        input["relatedId"] = notice.relatedId?.let(::JsonPrimitive) ?: JsonNull
        notice.dayKey?.let { input["dayKey"] = JsonPrimitive(it) }
        catalogue?.let { input["catalogue"] = JsonPrimitive(it) }
        detail?.let { input["detail"] = JsonPrimitive(it) }
        return writeRow(org, actorUid, JsonObject(input), trigger)
    }

    /**
     * One inbox row whose `notificationCreateDocument` input is [input] as given (its `id` is the row id), written in
     * [organizationId] as [write] describes.
     */
    private suspend fun writeRow(organizationId: String, actorUid: String, input: JsonObject, trigger: String): NoticeReport {
        val org = organizationId.trim()
        val id = input.text("id").orEmpty()
        if (org.isEmpty() || '/' in org || '/' in id || id.isBlank()) return NoticeReport(notWritten = 1)
        val path = "organizations/$org/$NOTIFICATIONS/$id"
        // The rules refuse this read to everybody but the person told and the admins. This phone's own copy then still says
        // that it wrote the row before.
        val stored = when (reader.serverThenCacheEvenRefused(path)) {
            is DocumentRead.Found -> NotificationStored.EXISTS
            DocumentRead.Missing -> NotificationStored.MISSING
            is DocumentRead.Failed -> NotificationStored.UNREADABLE
        }
        val document = when (val answer = engine.notificationCreateDocument(input, stored)) {
            null -> return NoticeReport(rulesUnavailable = true)
            is CreateDocumentAnswer.Refused ->
                return if (ALREADY_STORED in answer.errors) NoticeReport(alreadyStored = 1) else NoticeReport(notWritten = 1)
            is CreateDocumentAnswer.Ok -> answer.document
        }
        return when (val result = writer.createDocument(path, document, actorUid, trigger)) {
            WriteResult.Saved, WriteResult.PendingSync -> NoticeReport(written = 1)
            WriteResult.RulesUnavailable -> NoticeReport(rulesUnavailable = true)
            else -> {
                val refused = stored == NotificationStored.UNREADABLE && (result as? WriteResult.Failed)?.code == PERMISSION_DENIED
                NoticeReport(notWritten = 1, unreadable = if (refused) 1 else 0)
            }
        }
    }

    companion object {
        private const val NOTIFICATIONS = "notifications"
        /** `notificationCreateDocument`'s refusal for a row already stored. */
        private const val ALREADY_STORED = "already_stored"

        private const val PERMISSION_DENIED = "permission-denied"
    }
}
