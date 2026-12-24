package us.projectplanner.android.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import us.projectplanner.android.data.offline.ReplayBookingAccess
import us.projectplanner.android.data.offline.ReplaySessionContext
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.bookingCancelledNotices
import us.projectplanner.android.rulebook.bookingJobId
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.normalizeDocumentId
import us.projectplanner.android.rulebook.parseBookings
import us.projectplanner.android.rulebook.parseJobs
import us.projectplanner.android.rulebook.parseManagerSiteBookings
import us.projectplanner.android.rulebook.text

/**
 * A live booking the server has just deleted, as it was stored before the delete.
 *
 * @property organizationId the organisation it was deleted in (the notices are written there).
 * @property actorUid the signed-in account whose delete it was (the rows' `actorUserId`).
 * @property collection `bookings` or `managerSiteBookings` (anything else tells nobody).
 * @property stored the stored document as rulebook JSON: the transaction's read, else the copy the screen held.
 * @property timeZone the organisation's IANA zone, never the phone's.
 * @property trigger [SyncWriteTrigger.USER_ACTION] for a delete made now, [SyncWriteTrigger.OFFLINE_REPLAY] for a
 *   queued one.
 * @property alreadyNotifiedUserIds users another notice of this same delete already told (`alreadyNotifiedUserIds`).
 */
data class CancelledBooking(
    val organizationId: String,
    val actorUid: String,
    val collection: String,
    val bookingId: String,
    val stored: JsonObject,
    val timeZone: String,
    val trigger: String = SyncWriteTrigger.USER_ACTION,
    val alreadyNotifiedUserIds: List<String> = emptyList(),
)

/**
 * "Booking cancelled" for a booking whose delete the server confirmed (RULEBOOK §13 1.138.0 / 1.138.1). Called only by
 * the device whose delete it was, once the server confirmed it: a delete made now ([BookingEditor.delete]), a Replace
 * ([BookingSaver]), or a queued delete or Replace when its replay is applied. A refused or already-gone delete calls
 * nothing. Returns at once and never holds up or fails the delete.
 */
fun interface BookingCancelledNotices {
    fun bookingCancelled(removed: CancelledBooking)

    companion object {
        val None = BookingCancelledNotices { }
    }
}

/** Writes notice rows ([BookingLeaveNotices.rows]): each a `notificationCreateDocument` input, created once. */
fun interface NoticeRowWriter {
    suspend fun rows(organizationId: String, actorUid: String, inputs: List<JsonObject>, trigger: String): NoticeReport
}

/**
 * [BookingCancelledNotices] through the rulebook (web `lib/notifications/bookingCancelledNotices.ts`
 * `notifyBookingCancelled`; iOS has none yet). Every decision is `bookingCancelledNotices`: who is told, the words, the
 * row id, `dayKey`, `relatedId` and `catalogue`, and when nothing is sent. Kotlin gathers its inputs:
 *
 * - **The booking**: the stored document through its collection's reader (`parseBookingDocument` /
 *   `parseManagerSiteBookingDocument`), as `CancelledBooking` names its fields: `personId` the stored `operativeId`
 *   (labour) or `userId` (manager schedule), `dayKey` its `dateMs` in the organisation zone (`dayKeyInOrganizationZone`).
 * - **The job**: `bookingJobId` of the booking; the open session's loaded job when it is there, else read once from
 *   `projects` / `smallWorks` (the booking's `jobCollection` when it names one) through `parseJobDocument`. A job that
 *   cannot be read is passed as `{ id, collection }`, as web does (the rulebook then has no managers to tell).
 * - **The people**: every users document of the organisation ([NoticeRosterSource], 1.138.1: not one per email); the
 *   Operatives and managers lists the open session holds, loaded now if the screen had not loaded them (the session's
 *   lists start when asked; a slow one is asked for twice). For a delete of another organisation or account than the open session's (a replay after
 *   a switch) only the users are read; the other lists are passed empty, as web never loads them for a company that is
 *   no longer open.
 * - **The actor**: the open session's user, else `{ id }` (the rulebook finds the rest in the roster).
 * - **Today**: `dayKeyInOrganizationZone(now)`.
 *
 * Rows are written through [rows] (`notificationCreateDocument`, the server's `createdAt`, created once: a retry never
 * writes a second row). Best effort: no answer, no roster or a failed write writes nothing more and changes nothing.
 */
class BookingCancelledNotifier(
    private val engine: RulebookEngine,
    private val context: ReplaySessionContext,
    private val rosters: NoticeRosterSource,
    private val reader: DocumentReader,
    private val rows: NoticeRowWriter,
    private val scope: CoroutineScope,
    private val now: () -> Long = System::currentTimeMillis,
) : BookingCancelledNotices {

    override fun bookingCancelled(removed: CancelledBooking) {
        scope.launch {
            try {
                send(removed)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Best effort, as web: the booking is deleted; its notice is not retried.
            }
        }
    }

    /** The rows for [removed], written; what was written. */
    suspend fun send(removed: CancelledBooking): NoticeReport {
        val org = removed.organizationId.trim()
        val id = removed.bookingId.trim()
        if (org.isEmpty() || '/' in org || id.isEmpty() || '/' in id) return NoticeReport()
        val docs = listOf(StoredDocument(id, removed.stored))
        val row = when (removed.collection) {
            BookingCollection.LABOUR -> engine.parseBookings(docs, removed.timeZone)
            BookingCollection.MANAGER_SCHEDULE -> engine.parseManagerSiteBookings(docs, removed.timeZone)
            // A subcontractor booking (or any other) is never told about (RULEBOOK §13 "Never").
            else -> return NoticeReport()
        }?.singleOrNull() ?: return NoticeReport(rulesUnavailable = true)
        val booking = cancelledBooking(removed.collection, id, row, removed.timeZone) ?: return NoticeReport(rulesUnavailable = true)

        // Nothing is sent while no roster is loaded (RULEBOOK §13).
        val roster = rosters.roster(org) ?: return NoticeReport(notWritten = 1)
        val reads = context.current(org, removed.actorUid)
        // A list still loading is asked for once more (10 s in all, as web's `LISTS_WAIT_MS`): without it a booker or a job
        // manager stored under an Operatives or managers row is not found. Still unread, the people already known are told,
        // as web: an unread list never tells the wrong person, and telling nobody would miss them all.
        val access = reads?.let { it.bookingAccess() ?: it.bookingAccess() }
        val operatives = reads?.let { it.operatives() ?: it.operatives() }.orEmpty()
        val managers = access?.managers.orEmpty()
        val jobId = engine.bookingJobId(bookingPermissionRef(removed.collection, row)) ?: return NoticeReport(rulesUnavailable = true)
        val job = jobId.value?.trim()?.takeIf { it.isNotEmpty() }?.let { jobOf(org, it, row, access, removed.timeZone) ?: return NoticeReport(rulesUnavailable = true) }
        val actor = reads?.session?.user ?: JsonObject(mapOf("id" to JsonPrimitive(removed.actorUid)))
        val today = engine.dayKeyInOrganizationZone(DailyOverviewInput.iso(now()), removed.timeZone) ?: return NoticeReport(rulesUnavailable = true)

        val notices = engine.bookingCancelledNotices(
            booking = booking,
            job = job,
            actor = actor,
            roster = roster,
            operatives = operatives,
            managers = managers,
            todayDayKey = today,
            alreadyNotifiedUserIds = removed.alreadyNotifiedUserIds,
        ) ?: return NoticeReport(rulesUnavailable = true)
        if (notices.isEmpty()) return NoticeReport()
        val inputs = notices.map { notice ->
            val input = LinkedHashMap<String, JsonElement>()
            input["id"] = JsonPrimitive(notice.id)
            input["organizationId"] = JsonPrimitive(org)
            input["type"] = JsonPrimitive(notice.type)
            input["title"] = JsonPrimitive(notice.title)
            input["message"] = JsonPrimitive(notice.message)
            input["userId"] = JsonPrimitive(notice.recipientUserId)
            input["actorUserId"] = JsonPrimitive(removed.actorUid)
            input["relatedId"] = notice.relatedId?.let(::JsonPrimitive) ?: JsonNull
            notice.dayKey?.let { input["dayKey"] = JsonPrimitive(it) }
            notice.catalogue?.let { input["catalogue"] = JsonPrimitive(it) }
            JsonObject(input)
        }
        return rows.rows(org, removed.actorUid, inputs, removed.trigger)
    }

    /**
     * The rulebook's `CancelledBooking` from the reader's [row]: its fields as the type names them. Null when its day
     * has no answer (no `dateMs`, or the rulebook gave none).
     */
    private suspend fun cancelledBooking(collection: String, id: String, row: JsonObject, zone: String): JsonObject? {
        val ms = (row["dateMs"] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull?.toLong() ?: return null
        val dayKey = engine.dayKeyInOrganizationZone(DailyOverviewInput.iso(ms), zone) ?: return null
        val out = LinkedHashMap<String, JsonElement>()
        out["id"] = JsonPrimitive(id)
        out["collection"] = JsonPrimitive(collection)
        out["dayKey"] = JsonPrimitive(dayKey)
        val fields = if (collection == BookingCollection.MANAGER_SCHEDULE) {
            out["personId"] = row["userId"] ?: JsonNull
            listOf("bookedByUserId", "locationType", "customLocationName")
        } else {
            out["personId"] = row["operativeId"] ?: JsonNull
            listOf("status", "bookedBy", "bookedByUserId")
        }
        for (field in fields) out[field] = row[field] ?: JsonNull
        return JsonObject(out)
    }

    /**
     * The booking's job: the loaded one with the same id (`normalizeDocumentId`), else the stored document read once,
     * else `{ id, collection }`. A job stored in both collections is the one the booking names (iOS
     * `NotificationService.cancelledBookingJob`: a small work's booking looks in Small works first). Null only without a
     * rulebook answer.
     */
    private suspend fun jobOf(org: String, jobId: String, row: JsonObject, access: ReplayBookingAccess?, zone: String): JsonObject? {
        val named = row.text("jobCollection")?.takeIf { it == PROJECTS || it == SMALL_WORKS }
        val loaded = if (named == SMALL_WORKS) access?.twinSmallWorks.orEmpty() + access?.jobs.orEmpty() else access?.jobs.orEmpty()
        val key = engine.normalizeDocumentId(jobId) ?: return null
        for (job in loaded) {
            val other = job.text("id")?.takeIf { it.isNotBlank() } ?: continue
            if ((engine.normalizeDocumentId(other) ?: return null) == key) return job
        }
        if ('/' !in jobId) {
            for (collection in named?.let(::listOf) ?: listOf(PROJECTS, SMALL_WORKS)) {
                val found = reader.serverThenCache("organizations/$org/$collection/$jobId") as? DocumentRead.Found ?: continue
                val parsed = engine.parseJobs(listOf(StoredDocument(jobId, FirestoreJson.document(found.data))), collection, zone) ?: return null
                parsed.singleOrNull()?.let { return it }
            }
        }
        return JsonObject(mapOf("id" to JsonPrimitive(jobId), "collection" to (named?.let(::JsonPrimitive) ?: JsonNull)))
    }

    private companion object {
        const val PROJECTS = "projects"
        const val SMALL_WORKS = "smallWorks"
    }
}

/**
 * The online Replace's follow-up ([BookingSaver]): "Booking cancelled" for each booking the committed Replace deleted,
 * with the copy its transaction read from the server ([BookingSaveExisting.stored] is replaced by that read before this
 * is called), as every other delete path passes it. Rows with no server copy tell nobody.
 */
fun BookingCancelledNotices.replaceFollowUps(): BookingReplaceFollowUps = BookingReplaceFollowUps { session, replaced ->
    for (row in replaced) {
        val stored = row.stored ?: continue
        bookingCancelled(CancelledBooking(session.organizationId, session.uid, row.collection, row.id, stored, session.timeZone))
    }
}
