package us.projectplanner.android.data

import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.offline.ReplaySessionContext
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.normalizeEmploymentType
import us.projectplanner.android.rulebook.notificationDocumentId
import us.projectplanner.android.rulebook.notificationRecipientAccountId
import us.projectplanner.android.rulebook.overlayPayProfile
import us.projectplanner.android.rulebook.overtimeReopenedNotifications
import us.projectplanner.android.rulebook.overtimeReopenedRecipients
import us.projectplanner.android.rulebook.parseBookings
import us.projectplanner.android.rulebook.parseManagerSiteBookings
import us.projectplanner.android.rulebook.parseOvertimeRequests
import us.projectplanner.android.rulebook.parseOvertimeReviews
import us.projectplanner.android.rulebook.parsePayProfileDocument
import us.projectplanner.android.rulebook.payProfilePath
import us.projectplanner.android.rulebook.securitySwitchOn
import us.projectplanner.android.rulebook.text
import java.util.UUID
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * A booking this phone changed or deleted, once the server confirmed it.
 *
 * @property organizationId the organisation it was written to.
 * @property actorUid the signed-in account whose change it was (the rows' `actorUserId`).
 * @property collection `bookings` or `managerSiteBookings` (anything else has no overtime line).
 * @property before the stored booking before the change, as rulebook JSON; [after] as the write leaves it, null when it
 *   was deleted.
 * @property timeZone the organisation's IANA zone, never the phone's.
 * @property changeId one id per change: a queued change's entry id, so a replay that runs twice never writes a second row.
 * @property trigger [SyncWriteTrigger.USER_ACTION] for a change made now, [SyncWriteTrigger.OFFLINE_REPLAY] for a queued one.
 */
data class ChangedBooking(
    val organizationId: String,
    val actorUid: String,
    val collection: String,
    val bookingId: String,
    val before: JsonObject,
    val after: JsonObject?,
    val timeZone: String,
    val changeId: String = UUID.randomUUID().toString(),
    val trigger: String = SyncWriteTrigger.USER_ACTION,
)

/**
 * The overtime reopen notice (RULEBOOK §25): told of every labour or manager schedule booking this phone changed, deleted
 * or replaced, once the server confirmed it (iOS `OvertimeReopenNotice.labour` / `managerSite`). A queued change is told
 * when its replay is applied, a write Firestore held past its wait when the server confirms it, and a refused one
 * never. Returns at once and never holds up or fails the booking write.
 */
fun interface OvertimeReopenNotices {
    fun bookingChanged(change: ChangedBooking)

    companion object {
        val None = OvertimeReopenNotices { }
    }
}

/** One person's stored overtime reviews and requests. */
data class OvertimeRecords(val reviews: List<StoredDocument>, val requests: List<StoredDocument>)

/** Reads [OvertimeRecords] once. Null when they could not be read: only admins, the person and their line manager may. */
fun interface OvertimeRecordsSource {
    suspend fun records(organizationId: String, userId: String): OvertimeRecords?
}

/**
 * [OvertimeRecordsSource] on Firestore: `overtimeReviews` and `overtimeRequests` where `userId ==` the person (iOS
 * `FirebaseBackend.readOvertimeRecords`; both or neither). Read only.
 */
class FirestoreOvertimeRecords(
    private val db: FirebaseFirestore,
    private val limit: Duration = 8.seconds,
) : OvertimeRecordsSource {
    override suspend fun records(organizationId: String, userId: String): OvertimeRecords? = try {
        withTimeoutOrNull(limit) {
            coroutineScope {
                val reviews = async { rows(organizationId, "overtimeReviews", userId) }
                val requests = async { rows(organizationId, "overtimeRequests", userId) }
                OvertimeRecords(reviews.await(), requests.await())
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    private suspend fun rows(organizationId: String, collection: String, userId: String): List<StoredDocument> =
        db.collection("organizations/$organizationId/$collection").whereEqualTo("userId", userId).get().await()
            .documents.map { StoredDocument(it.id, FirestoreJson.document(it.data.orEmpty())) }
}

/**
 * [OvertimeReopenNotices] through the rulebook (iOS `NotificationService.notifyOvertimeLineReopened`, web
 * `lib/overtime/overtimeReopenNotice.ts`). Every decision is `overtimeReopenedNotifications` (1.146.0, P72): whether the
 * change reopened the line, who is told (the person; their line managers too once the line had been returned; never the
 * person who made the change), the type, words, deep link, related id and day. Kotlin gathers its inputs:
 *
 * - **Only the open company.** A change written to another organisation or account than the open session's (a replay
 *   after a switch) is skipped, as iOS `noticeMayBeSent`: the jobs, people and records below are the open company's.
 * - **The booking, before and after**: the stored copies through their document reader and [overtimeBookingInputs], as
 *   the Overtime page builds them, with the job number and name of the loaded job.
 * - **The person's account**: `notificationRecipientAccountId`. While `privatePay` is on their pay profile is laid over
 *   their row (`overlayPayProfile`), since the notice is for PAYE people only and the pay type is stored there; a profile
 *   this viewer may not read leaves the row as it is.
 * - **Their overtime records** ([records]), read only when somebody could be told at all (`overtimeReopenedRecipients`),
 *   and passed as null when this viewer may not read them: the rule then takes any overtime change as reopened.
 *
 * Rows are written by the app's notice writer ([rows], `notificationCreateDocument`, `createdAt` the server time) at a row
 * id made from the change ([ChangedBooking.changeId]), the booking and the recipient, and created once. Best effort: no
 * answer, no roster or a failed write changes nothing.
 */
class OvertimeReopenNotifier(
    private val engine: RulebookEngine,
    private val context: ReplaySessionContext,
    private val rosters: NoticeRosterSource,
    private val reader: DocumentReader,
    private val records: OvertimeRecordsSource,
    private val rows: NoticeRowWriter,
    private val scope: CoroutineScope,
) : OvertimeReopenNotices {

    override fun bookingChanged(change: ChangedBooking) {
        scope.launch {
            try {
                send(change)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Best effort, as iOS and web: the booking is saved; its notice is not retried.
            }
        }
    }

    /** The rows for [change], written; what was written. */
    suspend fun send(change: ChangedBooking): NoticeReport {
        val org = change.organizationId.trim()
        val id = change.bookingId.trim()
        if (org.isEmpty() || '/' in org || id.isEmpty() || '/' in id) return NoticeReport()
        // A subcontractor booking has no overtime line.
        if (change.collection != BookingCollection.LABOUR && change.collection != BookingCollection.MANAGER_SCHEDULE) return NoticeReport()
        val reads = context.current(org, change.actorUid) ?: return NoticeReport()

        val jobs = reads.bookingAccess()?.jobs.orEmpty()
        val before = booking(change, id, change.before, jobs) ?: return NoticeReport(rulesUnavailable = true)
        val after = change.after?.let { booking(change, id, it, jobs) ?: return NoticeReport(rulesUnavailable = true) }
        val bookedId = before.text("personId")?.takeIf { it.isNotBlank() } ?: return NoticeReport()

        // Nothing is sent while the people, the organisation (its hours and overtime rules) or the Operatives list (whose
        // rows say whose booking it is) cannot be read.
        val roster = rosters.roster(org) ?: return NoticeReport(notWritten = 1)
        val organization = (reader.serverThenCache("organizations/$org") as? DocumentRead.Found)?.let { FirestoreJson.document(it.data) }
            ?: return NoticeReport(notWritten = 1)
        val operatives = reads.operatives() ?: return NoticeReport(notWritten = 1)

        val account = engine.notificationRecipientAccountId(bookedId, roster, operatives) ?: return NoticeReport(rulesUnavailable = true)
        val accountId = account.value ?: return NoticeReport()
        val people = withPay(org, accountId, roster) ?: return NoticeReport(rulesUnavailable = true)
        // Everyone who could hear of it, a returned line's line managers included; nobody saves two reads.
        val could = engine.overtimeReopenedRecipients(bookedId, JsonPrimitive(change.actorUid), people, operatives, returned = true)
            ?: return NoticeReport(rulesUnavailable = true)
        if (could.isEmpty()) return NoticeReport()

        val stored = records.records(org, accountId)
        val reviews = stored?.let { engine.parseOvertimeReviews(it.reviews) ?: return NoticeReport(rulesUnavailable = true) }
        val requests = stored?.let { engine.parseOvertimeRequests(it.requests) ?: return NoticeReport(rulesUnavailable = true) }
        val notices = engine.overtimeReopenedNotifications(
            organizationId = org,
            before = before,
            after = after,
            organization = organization,
            timeZone = change.timeZone,
            roster = people,
            operatives = operatives,
            users = people,
            actorUserId = change.actorUid,
            reviews = reviews,
            requests = requests,
        ) ?: return NoticeReport(rulesUnavailable = true)
        if (notices.isEmpty()) return NoticeReport()
        val inputs = notices.map { notice ->
            val userId = notice.text("userId").orEmpty()
            val rowId = engine.notificationDocumentId("overtimeReopened|${change.changeId}|$id|$userId")
                ?: return NoticeReport(rulesUnavailable = true)
            JsonObject(notice + ("id" to JsonPrimitive(rowId)))
        }
        return rows.rows(org, change.actorUid, inputs, change.trigger)
    }

    /** The rulebook's `OvertimeBookingInput` of a stored copy. Null without an answer, or when the reader rejects it. */
    private suspend fun booking(change: ChangedBooking, id: String, stored: JsonObject, jobs: List<JsonObject>): JsonObject? {
        val docs = listOf(StoredDocument(id, stored))
        val manager = change.collection == BookingCollection.MANAGER_SCHEDULE
        val read = (if (manager) engine.parseManagerSiteBookings(docs, change.timeZone) else engine.parseBookings(docs, change.timeZone)) ?: return null
        val labour = if (manager) emptyList() else read
        val site = if (manager) read else emptyList()
        return overtimeBookingInputs(engine, labour, site, jobs, change.timeZone)?.singleOrNull()
    }

    /**
     * [roster] with [accountId]'s pay type from their pay profile (their own id, else a former id) while `privatePay` is
     * on. The roster as it is when the switch is off, or no profile is stored or readable. Null without an answer.
     */
    private suspend fun withPay(org: String, accountId: String, roster: List<JsonObject>): List<JsonObject>? {
        val config = (reader.serverThenCache(PLATFORM_CONFIG) as? DocumentRead.Found)?.let { FirestoreJson.document(it.data) }
        if (!(engine.securitySwitchOn(config, org, "privatePay") ?: return null)) return roster
        val person = roster.firstOrNull { it.text("id") == accountId } ?: return roster
        val former = (person["formerUserIds"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }.orEmpty()
        for (subject in listOf(accountId) + former) {
            val path = engine.payProfilePath(org, subject) ?: return null
            val found = reader.serverThenCache(path) as? DocumentRead.Found ?: continue
            val profile = engine.parsePayProfileDocument(subject, FirestoreJson.document(found.data)) ?: return null
            val laid = engine.overlayPayProfile(JsonObject(mapOf("employmentType" to (person["employmentType"] ?: JsonNull))), profile) ?: return null
            val type = engine.normalizeEmploymentType(laid.text("employmentType")) ?: return null
            return roster.map { if (it.text("id") == accountId) JsonObject(it + ("employmentType" to JsonPrimitive(type))) else it }
        }
        return roster
    }

    private companion object {
        const val PLATFORM_CONFIG = "platformConfig/app"
    }
}

/**
 * The online Replace's follow-up ([BookingSaver]; iOS `BookingReplaceNotices.reopenOvertime`): each booking the committed
 * Replace deleted, with the copy its transaction read from the server. Rows with no server copy tell nobody.
 */
fun OvertimeReopenNotices.replaceFollowUps(): BookingReplaceFollowUps = BookingReplaceFollowUps { session, replaced ->
    for (row in replaced) {
        val stored = row.stored ?: continue
        bookingChanged(ChangedBooking(session.organizationId, session.uid, row.collection, row.id, stored, null, session.timeZone))
    }
}

/** Both follow-ups of one Replace, this one first. */
fun BookingReplaceFollowUps.and(other: BookingReplaceFollowUps): BookingReplaceFollowUps {
    val first = this
    return BookingReplaceFollowUps { session, deleted ->
        first.replaced(session, deleted)
        other.replaced(session, deleted)
    }
}
