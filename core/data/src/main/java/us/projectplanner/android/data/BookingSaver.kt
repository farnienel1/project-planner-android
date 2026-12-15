package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.encodeToJsonElement
import us.projectplanner.android.data.offline.BookingEnqueueResult
import us.projectplanner.android.data.offline.BookingReplacePayload
import us.projectplanner.android.data.offline.BookingSavePayload
import us.projectplanner.android.data.offline.OutboxEntry
import us.projectplanner.android.data.offline.OutboxOperation
import us.projectplanner.android.data.offline.OutboxStore
import us.projectplanner.android.data.offline.ReplacedBookingPayload
import us.projectplanner.android.data.offline.SyncSummaryBooking
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.TransactionResult
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.data.offline.BookingReplay
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.rulebook.BookingRef
import us.projectplanner.android.rulebook.BookingSavePlan
import us.projectplanner.android.rulebook.CreateDocument
import us.projectplanner.android.rulebook.CreateDocumentAnswer
import us.projectplanner.android.rulebook.OfflineAvailability
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.bookingCreateDocument
import us.projectplanner.android.rulebook.bookingDeleteFingerprint
import us.projectplanner.android.rulebook.bookingReplaceWrites
import us.projectplanner.android.rulebook.bookingSavePlan
import us.projectplanner.android.rulebook.bookingWriteTimings
import us.projectplanner.android.rulebook.bookingWriteWaitSeconds
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.managerSiteBookingCreateDocument
import us.projectplanner.android.rulebook.offlineAvailability
import us.projectplanner.android.rulebook.offlineOnlineOnlyMessage
import us.projectplanner.android.rulebook.organizationDayStartMs
import us.projectplanner.android.rulebook.parseBookings
import us.projectplanner.android.rulebook.parseManagerSiteBookings
import us.projectplanner.android.rulebook.writeTimedOutMessage
import java.util.UUID

/**
 * One person on one organisation day of a booking save (`BookingSaveRequest` of `bookingSavePlan`).
 *
 * @property requestId the screen's id for this (person, day); the plan returns it unchanged.
 * @property collection [BookingCollection.LABOUR] (`bookings`) or [BookingCollection.MANAGER_SCHEDULE]
 *   (`managerSiteBookings`): which create builder writes it.
 * @property personId the id the booking is filed under (labour `operativeId`, manager `userId`).
 * @property personIds every id the person goes by (`personIdSet`); [personId] is always counted.
 * @property personName the name a "remove them" block shows.
 * @property dayKey the organisation-zone day (`YYYY-MM-DD`).
 * @property locationType manager schedule bookings only (`project`, `small_work`, `office`, `custom`, …).
 * @property locationId the job id (labour `projectId`, manager `locationId`).
 * @property otMultiplierOverride the stored rate the screen already decided (`overtimeMultiplierCreateFields`), or null.
 *   Not part of the plan's request (P185): passed to the create builder only.
 * @property notes a labour booking's notes, or null.
 * @property jobCollection `projects` or `smallWorks` when [locationId] names a job.
 * @property summary the booking as "Not synced" shows it, if a queued save is refused.
 */
data class BookingSaveRequest(
    val requestId: String,
    val collection: String,
    val personId: String,
    val personIds: List<String> = emptyList(),
    val personName: String? = null,
    val dayKey: String,
    val timeSlot: String,
    val workStartTime: String? = null,
    val workEndTime: String? = null,
    val isBreakRemoved: Boolean = false,
    val locationType: String? = null,
    val locationId: String? = null,
    val customLocationName: String? = null,
    val otMultiplierOverride: Double? = null,
    val notes: String? = null,
    val jobCollection: String? = null,
    val summary: SyncSummaryBooking? = null,
) {
    /** The plan's request: only the fields `bookingSavePlan` reads. */
    internal fun planJson(): JsonObject = obj(
        "requestId" to JsonPrimitive(requestId),
        "personId" to JsonPrimitive(personId),
        "personIds" to kotlinx.serialization.json.JsonArray(personIds.map(::JsonPrimitive)),
        "personName" to personName?.let(::JsonPrimitive),
        "dayKey" to JsonPrimitive(dayKey),
        "timeSlot" to JsonPrimitive(timeSlot),
        "workStartTime" to workStartTime?.let(::JsonPrimitive),
        "workEndTime" to workEndTime?.let(::JsonPrimitive),
        "isBreakRemoved" to JsonPrimitive(isBreakRemoved),
        "locationType" to locationType?.let(::JsonPrimitive),
        "locationId" to locationId?.let(::JsonPrimitive),
        "customLocationName" to customLocationName?.let(::JsonPrimitive),
    )
}

/**
 * A stored booking of the people around the requested days (`BookingSaveExisting`), the day before and after
 * included (overnight bookings). Read from the stored document with [BookingSaver.existing].
 *
 * @property mayDelete `canDeleteBooking` for the booker on this booking (Replace is withheld when any clashing booking
 *   may not be deleted).
 * @property stored the document as stored (rulebook JSON), for an offline Replace's `bookingDeleteFingerprint`.
 */
data class BookingSaveExisting(
    val id: String,
    val collection: String,
    val personId: String,
    val dayKey: String,
    val timeSlot: String? = null,
    val workStartTime: String? = null,
    val workEndTime: String? = null,
    val isBreakRemoved: Boolean? = null,
    val status: String? = null,
    val locationType: String? = null,
    val locationId: String? = null,
    val customLocationName: String? = null,
    val mayDelete: Boolean = false,
    val stored: JsonObject? = null,
) {
    internal fun planJson(): JsonObject = obj(
        "id" to JsonPrimitive(id),
        "collection" to JsonPrimitive(collection),
        "personId" to JsonPrimitive(personId),
        "dayKey" to JsonPrimitive(dayKey),
        "timeSlot" to timeSlot?.let(::JsonPrimitive),
        "workStartTime" to workStartTime?.let(::JsonPrimitive),
        "workEndTime" to workEndTime?.let(::JsonPrimitive),
        "isBreakRemoved" to isBreakRemoved?.let(::JsonPrimitive),
        "status" to status?.let(::JsonPrimitive),
        "locationType" to locationType?.let(::JsonPrimitive),
        "locationId" to locationId?.let(::JsonPrimitive),
        "customLocationName" to customLocationName?.let(::JsonPrimitive),
        "mayDelete" to JsonPrimitive(mayDelete),
    )
}

/**
 * Who is told about the labour bookings a save keeps ([BookingLeaveNotices.bookingCreated]): the roster, the operatives
 * catalogue and the job's words. Null in [BookingSaveInput.notices] for a save that tells nobody (iOS sends no notice
 * for a manager schedule booking).
 */
data class BookingSaveNoticeContext(
    val roster: List<JsonObject>,
    val catalogue: List<JsonObject>?,
    val job: JsonObject?,
    val jobCatalogue: String?,
)

/**
 * Everything one booking save is planned from (`bookingSavePlan`'s input, without the new group id the saver makes).
 *
 * @property decisions the booker's choice per row, keyed by `requestId` (one of
 *   [us.projectplanner.android.rulebook.BookingConflictDecision]).
 * @property booker the booker as `parseUserDocument` reads them (`bookingBookedByText`; the notices' actor).
 * @property holidays leave rows (`parseHolidayDocument` / `labourHolidayInput`), [roster] the organisation's people.
 * @property day the working-hours state (`StandardDayInput` / `PayrollTimePolicyState`), or null.
 * @property editingGroupId / [keptGroupCount] when a group is being edited: its stored id and how many of its
 *   bookings are kept.
 */
data class BookingSaveInput(
    val requests: List<BookingSaveRequest>,
    val existing: List<BookingSaveExisting> = emptyList(),
    val decisions: Map<String, String> = emptyMap(),
    val booker: JsonObject,
    val holidays: List<JsonObject> = emptyList(),
    val roster: List<JsonObject> = emptyList(),
    val day: JsonObject? = null,
    val editingGroupId: String? = null,
    val keptGroupCount: Int = 0,
    val notices: BookingSaveNoticeContext? = null,
)

/** What one request of a save came to (iOS `BookingSaveResult`). */
sealed interface BookingRequestResult {
    /** The server confirmed it. */
    data object Saved : BookingRequestResult

    /**
     * Kept on this phone: queued offline, or a write the server did not confirm in time. [message] is the rulebook's
     * `WRITE_TIMED_OUT_MESSAGE` for a timed-out write; null for a queued one (the screen's pending-sync text).
     */
    data class Pending(val message: String?) : BookingRequestResult

    /** Not saved. [message] is the rulebook's or the server's; null with [rulesUnavailable] when the rulebook did not answer. */
    data class NotSaved(val message: String?, val rulesUnavailable: Boolean = false) : BookingRequestResult
}

/** The whole save's outcome (iOS `ScheduleBookingSaveOutcome`); the screen words it (P187). */
sealed interface BookingSaveOutcome {
    /** Every booking confirmed by the server: the "Booking Confirmed" sheet. */
    data object Confirmed : BookingSaveOutcome

    /** Every booking kept, at least one Pending sync. [message] null: the screen's pending-sync text. */
    data class PendingSync(val message: String?) : BookingSaveOutcome

    /** Some kept, some not. [message] the first refusal's; null for the screen's "could not be saved" text. */
    data class SavedWithProblem(val message: String?, val rulesUnavailable: Boolean = false) : BookingSaveOutcome

    /** Nothing kept. The screen keeps the choices so the booker can try again. */
    data class NotSaved(val message: String?, val rulesUnavailable: Boolean = false) : BookingSaveOutcome

    /**
     * Nothing to write: every request repeats an existing booking, or [everyDayDropped] (every clashing day was ✕'d
     * and nothing else was asked for).
     */
    data class NothingToSave(val everyDayDropped: Boolean) : BookingSaveOutcome

    /** The plan cannot book yet: a row has no decision or someone is blocked ([plan] says which). Nothing written. */
    data class NotReady(val plan: BookingSavePlan) : BookingSaveOutcome

    /** Offline and the rulebook keeps this save online only. [message] is `OFFLINE_ONLINE_ONLY_MESSAGE`. */
    data class OnlineOnly(val message: String) : BookingSaveOutcome

    /** No rulebook answer before anything was written: "Couldn't load the rules — try again". */
    data object RulesUnavailable : BookingSaveOutcome

    /** Whether the screen's choices are cleared (iOS `clearsSelection`): kept only when nothing saved or nothing ran. */
    val clearsSelection: Boolean
        get() = when (this) {
            Confirmed, is PendingSync, is SavedWithProblem, is NothingToSave -> true
            is NotSaved, is NotReady, is OnlineOnly, RulesUnavailable -> false
        }

    /** Whether closing the outcome closes the screen (iOS `closesScreen`). */
    val closesScreen: Boolean get() = clearsSelection

    companion object {
        /**
         * iOS `ScheduleBookingSaveOutcome.decide(results:)`: none → nothing to save; nothing kept → not saved with the
         * first refusal; a refusal → saved with a problem; a pending one → Pending sync; else confirmed.
         */
        fun decide(results: List<BookingRequestResult>): BookingSaveOutcome {
            if (results.isEmpty()) return NothingToSave(everyDayDropped = false)
            val refusal = results.filterIsInstance<BookingRequestResult.NotSaved>().firstOrNull()
            val pending = results.filterIsInstance<BookingRequestResult.Pending>().firstOrNull()
            val kept = results.count { it !is BookingRequestResult.NotSaved }
            val message = refusal?.message?.trim()?.ifEmpty { null }
            val noRules = refusal != null && message == null && results.any { it is BookingRequestResult.NotSaved && it.rulesUnavailable }
            return when {
                kept == 0 -> NotSaved(message, noRules)
                refusal != null -> SavedWithProblem(message, noRules)
                pending != null -> PendingSync(pending.message?.trim()?.ifEmpty { null })
                else -> Confirmed
            }
        }
    }
}

/** A save's outcome, each request's own result, and the "You've Been Booked" notices sent after it (null: none). */
data class BookingSaveReport(
    val outcome: BookingSaveOutcome,
    val results: Map<String, BookingRequestResult> = emptyMap(),
    val notices: Job? = null,
)

/**
 * Saves a booking request (S4; RULEBOOK §5 "The booking save plan", 1.123.0, and §2 "Offline Replace"). The data layer
 * the booking screens call (Schedule wizard, Book labour, Daily Overview, My Schedule: slice S5); no screen here.
 *
 * Every decision is the rulebook's; this class passes inputs and carries out the answer:
 *
 * - **The plan**: `bookingSavePlan` ([plan]) gives the "Check these days" rows, the people to remove, what to create,
 *   what repeats an existing booking (skipped), the dropped days, the Replace entries, `bookedBy` and `bookingGroupId`.
 *   Nothing is written until the plan says `canBook`.
 * - **Creates**: each `create` request built whole by `bookingCreateDocument` (labour) or
 *   `managerSiteBookingCreateDocument` (manager schedule, 1.124.0, P52), its day as `organizationDayStartMs` in the
 *   organisation zone, a new upper-case id, `createdAtMs` now; every document is built before anything is written.
 *   Online through [FirestoreWriter.createDocument] (write metadata as the builder says), each wait from
 *   `bookingWriteWaitSeconds` with `WRITE_TIMINGS.bookingFirstWaitSeconds` (1.124.0, P37; iOS `BookingWriteSession`):
 *   the save shares one budget, and after one timeout every later wait is short.
 * - **Replace**: online, the new booking and each replaced booking's delete with its tombstone in one transaction
 *   (`bookingReplaceWrites`); in day order, and a booking already replaced on an earlier day is not replaced again (an
 *   overnight booking: iOS `alreadyReplaced`); a day whose bookings were all replaced already is a plain create.
 * - **Offline**: `offlineAvailability('booking.create')` (and `'booking.replace'` when the plan replaces) decide before
 *   anything is written; then each create is queued (`BookingSavePayload.create`, the outbox's `booking.create`) and
 *   each Replace as one item with each replaced booking's `bookingDeleteFingerprint`. Online, a Replace of a booking
 *   with a change still in the queue is queued too, so it never overtakes it.
 * - **Notices**: one "You've Been Booked" save per call for the labour bookings it kept (saved, Pending sync or
 *   queued), every kept day of a person in that person's one notice ([BookingCreatedNotices]); launched in [scope]
 *   after the outcome is known, as iOS sends them on their own task. A refused booking tells nobody.
 *
 * Dates go to the rulebook in the session's organisation zone ([Session.timeZone]), never the phone's.
 *
 * iOS: `ScheduleOperativeView.proceedWithBooking` (:1967–2156), `BookingStore.addBookingsReportingProblem`,
 * `BookingStore.addBookingReplacing`, `ScheduleBookingSaveOutcome`.
 */
class BookingSaver(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val outbox: OutboxStore,
    private val notices: BookingCreatedNotices,
    private val online: StateFlow<Boolean>,
    /** Where the notices run once the save has answered; it outlives the screen. */
    private val scope: CoroutineScope,
    private val now: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString().uppercase() },
) {
    private val json = Json { encodeDefaults = true }

    /** `bookingSavePlan` for [input] (the rows, blocks and Book button of "Check these days"). Null: no answer. */
    suspend fun plan(input: BookingSaveInput, timeZone: String, newGroupId: String? = null): BookingSavePlan? =
        engine.bookingSavePlan(planInput(input, timeZone, newGroupId))

    /**
     * A stored booking as the plan reads it, through its document reader (`parseBookingDocument` /
     * `parseManagerSiteBookingDocument`) and its day in the organisation zone. Null when the reader rejects it or the
     * rulebook did not answer.
     */
    suspend fun existing(collection: String, id: String, stored: JsonObject, mayDelete: Boolean, timeZone: String): BookingSaveExisting? {
        val docs = listOf(StoredDocument(id, stored))
        val row = when (collection) {
            BookingCollection.LABOUR -> engine.parseBookings(docs, timeZone)
            BookingCollection.MANAGER_SCHEDULE -> engine.parseManagerSiteBookings(docs, timeZone)
            else -> return null
        }?.firstOrNull() ?: return null
        val dateMs = row.number("dateMs")?.toLong() ?: return null
        val dayKey = engine.dayKeyInOrganizationZone(DailyOverviewInput.iso(dateMs), timeZone) ?: return null
        val labour = collection == BookingCollection.LABOUR
        return BookingSaveExisting(
            id = id,
            collection = collection,
            personId = row.text(if (labour) "operativeId" else "userId") ?: return null,
            dayKey = dayKey,
            timeSlot = row.text("timeSlot"),
            workStartTime = row.text("workStartTime"),
            workEndTime = row.text("workEndTime"),
            isBreakRemoved = (row["isBreakRemoved"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull,
            status = row.text("status"),
            locationType = row.text("locationType"),
            locationId = row.text(if (labour) "projectId" else "locationId"),
            customLocationName = row.text("customLocationName"),
            mayDelete = mayDelete,
            stored = stored,
        )
    }

    /** Saves [input] for [session] (see the class comment). */
    suspend fun save(session: Session, input: BookingSaveInput): BookingSaveReport {
        val startedAt = now()
        val zone = session.timeZone
        val plan = engine.bookingSavePlan(planInput(input, zone, newId())) ?: return BookingSaveReport(BookingSaveOutcome.RulesUnavailable)
        if (plan.unresolvedRequestIds.isNotEmpty() || plan.blocks.isNotEmpty()) return BookingSaveReport(BookingSaveOutcome.NotReady(plan))
        if (!plan.canBook) {
            val everyDayDropped = plan.droppedDays.isNotEmpty() && plan.skipSame.isEmpty()
            return BookingSaveReport(BookingSaveOutcome.NothingToSave(everyDayDropped))
        }
        val byId = input.requests.associateBy { it.requestId }
        val existingByRef = input.existing.associateBy { refKey(it.collection, it.id) }

        // Offline: whether the rulebook lets this save wait on the phone, decided before anything is written.
        val replaceAvailability = if (plan.replace.isEmpty()) null else engine.offlineAvailability(REPLACE_ACTION)
            ?: return BookingSaveReport(BookingSaveOutcome.RulesUnavailable)
        val createAvailability = engine.offlineAvailability(CREATE_ACTION) ?: return BookingSaveReport(BookingSaveOutcome.RulesUnavailable)
        val createQueueable = createAvailability == OfflineAvailability.ALLOWED_OFFLINE
        val replaceQueueable = replaceAvailability == null || replaceAvailability == OfflineAvailability.ALLOWED_OFFLINE
        if (!online.value && (!createQueueable || !replaceQueueable)) {
            val message = engine.offlineOnlineOnlyMessage() ?: return BookingSaveReport(BookingSaveOutcome.RulesUnavailable)
            return BookingSaveReport(BookingSaveOutcome.OnlineOnly(message))
        }

        // Every document is built before anything is written: a missing rule answer stops the save with nothing written.
        val createdAtMs = now()
        val documents = LinkedHashMap<String, Built>()
        val ordered = plan.createRequestIds + plan.replace.sortedBy { byId[it.requestId]?.dayKey.orEmpty() }.map { it.requestId }
        for (requestId in ordered) {
            val request = byId[requestId] ?: return BookingSaveReport(BookingSaveOutcome.RulesUnavailable)
            documents[requestId] = when (val built = build(session, request, plan, createdAtMs)) {
                is Build.Ready -> built.built
                Build.NoAnswer -> return BookingSaveReport(BookingSaveOutcome.RulesUnavailable)
                is Build.Refused -> Built(request, null, built.message)
            }
        }

        val timings = engine.bookingWriteTimings() ?: return BookingSaveReport(BookingSaveOutcome.RulesUnavailable)
        val wait = WaitBudget(timings.bookingFirstWaitSeconds, startedAt)
        val results = LinkedHashMap<String, BookingRequestResult>()

        // Replace first, in day order (iOS): a booking replaced on an earlier day is not replaced again.
        val alreadyReplaced = mutableSetOf<String>()
        val laterCreates = mutableListOf<String>()
        for (entry in plan.replace.sortedBy { byId[it.requestId]?.dayKey.orEmpty() }) {
            val built = documents.getValue(entry.requestId)
            val refs = entry.replaced.filter { refKey(it.collection, it.bookingId) !in alreadyReplaced }
            if (refs.isEmpty()) {
                laterCreates += entry.requestId
                continue
            }
            val result = if (built.document == null) {
                BookingRequestResult.NotSaved(built.refusal)
            } else {
                replace(session, built, refs, existingByRef, replaceQueueable)
            }
            results[entry.requestId] = result
            if (result !is BookingRequestResult.NotSaved) refs.forEach { alreadyReplaced += refKey(it.collection, it.bookingId) }
        }
        for (requestId in plan.createRequestIds + laterCreates) {
            val built = documents.getValue(requestId)
            results[requestId] = if (built.document == null) {
                BookingRequestResult.NotSaved(built.refusal)
            } else {
                create(session, built, wait, createQueueable)
            }
        }

        val outcome = BookingSaveOutcome.decide(results.values.toList())
        return BookingSaveReport(outcome, results, tellBooked(session, input, results, byId))
    }

    // MARK: - Build

    private class Built(val request: BookingSaveRequest, val document: CreateDocument?, val refusal: String? = null)

    private sealed interface Build {
        data class Ready(val built: Built) : Build
        data class Refused(val message: String?) : Build
        data object NoAnswer : Build
    }

    private suspend fun build(session: Session, request: BookingSaveRequest, plan: BookingSavePlan, createdAtMs: Long): Build {
        val dateMs = engine.organizationDayStartMs(request.dayKey, session.timeZone) ?: return Build.NoAnswer
        val id = newId()
        val answer = when (request.collection) {
            BookingCollection.LABOUR -> engine.bookingCreateDocument(obj(
                "id" to JsonPrimitive(id),
                "operativeId" to JsonPrimitive(request.personId),
                "projectId" to request.locationId?.let(::JsonPrimitive),
                "dateMs" to JsonPrimitive(dateMs),
                "timeSlot" to JsonPrimitive(request.timeSlot),
                "status" to JsonPrimitive(NEW_BOOKING_STATUS),
                "bookedBy" to JsonPrimitive(plan.bookedBy),
                "notes" to request.notes?.let(::JsonPrimitive),
                "workStartTime" to request.workStartTime?.let(::JsonPrimitive),
                "workEndTime" to request.workEndTime?.let(::JsonPrimitive),
                "isBreakRemoved" to JsonPrimitive(request.isBreakRemoved),
                "otMultiplierOverride" to request.otMultiplierOverride?.let(::JsonPrimitive),
                "bookingGroupId" to plan.bookingGroupId?.let(::JsonPrimitive),
                "jobCollection" to request.jobCollection?.let(::JsonPrimitive),
                "createdAtMs" to JsonPrimitive(createdAtMs),
            ))
            BookingCollection.MANAGER_SCHEDULE -> engine.managerSiteBookingCreateDocument(obj(
                "id" to JsonPrimitive(id),
                "organizationId" to JsonPrimitive(session.organizationId),
                "userId" to JsonPrimitive(request.personId),
                "dateMs" to JsonPrimitive(dateMs),
                "createdAtMs" to JsonPrimitive(createdAtMs),
                "timeSlot" to JsonPrimitive(request.timeSlot),
                "locationType" to request.locationType?.let(::JsonPrimitive),
                "locationId" to request.locationId?.let(::JsonPrimitive),
                "customLocationName" to request.customLocationName?.let(::JsonPrimitive),
                "workStartTime" to request.workStartTime?.let(::JsonPrimitive),
                "workEndTime" to request.workEndTime?.let(::JsonPrimitive),
                "isBreakRemoved" to JsonPrimitive(request.isBreakRemoved),
                "bookingGroupId" to plan.bookingGroupId?.let(::JsonPrimitive),
                "otMultiplierOverride" to request.otMultiplierOverride?.let(::JsonPrimitive),
                "jobCollection" to request.jobCollection?.let(::JsonPrimitive),
            ))
            // Not a collection the plan books (a subcontractor booking has its own form): never written.
            else -> return Build.Refused(null)
        } ?: return Build.NoAnswer
        return when (answer) {
            is CreateDocumentAnswer.Ok -> Build.Ready(Built(request, answer.document))
            // The builder's error ids are for the log, not the person: the screen's "could not be saved" text.
            is CreateDocumentAnswer.Refused -> Build.Refused(null)
        }
    }

    // MARK: - Create

    private suspend fun create(session: Session, built: Built, wait: WaitBudget, queueable: Boolean): BookingRequestResult {
        val document = built.document!!
        val collection = built.request.collection
        if (!online.value) return queueCreate(session, built, queueable)
        val seconds = wait.next(engine) ?: return BookingRequestResult.NotSaved(null, rulesUnavailable = true)
        val result = writer.createDocument(
            path = path(session, collection, document.documentId),
            document = document,
            uid = session.uid,
            trigger = SyncWriteTrigger.USER_ACTION,
            wait = (seconds * 1000).toLong(),
        )
        return when (result) {
            WriteResult.Saved, WriteResult.NothingToWrite -> BookingRequestResult.Saved
            WriteResult.PendingSync -> {
                wait.timedOut = true
                BookingRequestResult.Pending(engine.writeTimedOutMessage())
            }
            WriteResult.RulesUnavailable -> BookingRequestResult.NotSaved(null, rulesUnavailable = true)
            WriteResult.NotAllowed -> BookingRequestResult.NotSaved(null)
            is WriteResult.Refused -> BookingRequestResult.NotSaved(result.message)
            // The phone went offline meanwhile: queued, as BookingEditor does; otherwise the failure stands.
            is WriteResult.Failed ->
                if (!online.value && queueable) queueCreate(session, built, queueable) else BookingRequestResult.NotSaved(result.message)
        }
    }

    private suspend fun queueCreate(session: Session, built: Built, queueable: Boolean): BookingRequestResult {
        if (!queueable) return BookingRequestResult.NotSaved(engine.offlineOnlineOnlyMessage())
        val payload = BookingSavePayload.create(
            session.organizationId, built.request.collection, built.document!!, session.timeZone, built.request.summary,
        ) ?: return BookingRequestResult.NotSaved(null)
        val entry = entry(session, CREATE_ACTION, OutboxOperation.BOOKING_SAVE, payload.documentId, json.encodeToJsonElement(payload) as JsonObject)
        return enqueued(outbox.enqueueBookingSave(entry))
    }

    // MARK: - Replace

    private suspend fun replace(
        session: Session,
        built: Built,
        refs: List<BookingRef>,
        existing: Map<String, BookingSaveExisting>,
        queueable: Boolean,
    ): BookingRequestResult {
        val document = built.document!!
        val collection = built.request.collection
        val waiting = refs.any { outbox.hasUnsentBookingChange(session.uid, session.organizationId, it.collection, it.bookingId) }
        if (!online.value || waiting) return queueReplace(session, built, refs, existing, queueable)
        val plan = engine.bookingReplaceWrites(session.organizationId, BookingRef(collection, document.documentId), refs, session.uid)
            ?: return BookingRequestResult.NotSaved(null, rulesUnavailable = true)
        val writes = plan.value ?: return BookingRequestResult.NotSaved(null)
        val result = writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) {
            createDocument(writes.bookingPath, document)
            for (d in writes.deletes) {
                delete(d.path)
                create(d.tombstonePath, d.tombstone, withMetadata = false, serverTimeFields = listOf(BookingReplay.TOMBSTONE_DELETED_AT))
            }
        }
        return when (result) {
            is TransactionResult.Committed -> BookingRequestResult.Saved
            TransactionResult.RulesUnavailable -> BookingRequestResult.NotSaved(null, rulesUnavailable = true)
            TransactionResult.NotAllowed -> BookingRequestResult.NotSaved(null)
            is TransactionResult.Failed ->
                if (!online.value && queueable) queueReplace(session, built, refs, existing, queueable)
                else BookingRequestResult.NotSaved(result.message)
        }
    }

    private suspend fun queueReplace(
        session: Session,
        built: Built,
        refs: List<BookingRef>,
        existing: Map<String, BookingSaveExisting>,
        queueable: Boolean,
    ): BookingRequestResult {
        if (!queueable) return BookingRequestResult.NotSaved(engine.offlineOnlineOnlyMessage())
        val booking = BookingSavePayload.create(
            session.organizationId, built.request.collection, built.document!!, session.timeZone, built.request.summary,
        ) ?: return BookingRequestResult.NotSaved(null)
        val replaced = refs.map { ref ->
            // The fingerprint of the copy the booker saw (RULEBOOK §2): without the stored booking nothing is queued.
            val row = existing[refKey(ref.collection, ref.bookingId)]
            val stored = row?.stored ?: return BookingRequestResult.NotSaved(null)
            val withCollection = JsonObject(stored + ("collection" to JsonPrimitive(ref.collection)))
            val fingerprint = engine.bookingDeleteFingerprint(withCollection, session.timeZone)
                ?: return BookingRequestResult.NotSaved(null, rulesUnavailable = true)
            ReplacedBookingPayload(ref.collection, row.id, fingerprint)
        }
        val payload = BookingReplacePayload(booking, replaced)
        val entry = entry(session, REPLACE_ACTION, OutboxOperation.BOOKING_REPLACE, booking.documentId, json.encodeToJsonElement(payload) as JsonObject)
        return enqueued(outbox.enqueueBookingReplace(entry))
    }

    // MARK: - Notices

    /** iOS `notifyBookedUsers` after the save: every kept labour booking, its days grouped per person. */
    private fun tellBooked(
        session: Session,
        input: BookingSaveInput,
        results: Map<String, BookingRequestResult>,
        byId: Map<String, BookingSaveRequest>,
    ): Job? {
        val context = input.notices ?: return null
        val daysByPerson = LinkedHashMap<String, MutableList<String>>()
        for ((requestId, result) in results) {
            if (result is BookingRequestResult.NotSaved) continue
            val request = byId[requestId] ?: continue
            if (request.collection != BookingCollection.LABOUR) continue
            val days = daysByPerson.getOrPut(request.personId) { mutableListOf() }
            if (request.dayKey !in days) days += request.dayKey
        }
        if (daysByPerson.isEmpty()) return null
        val save = BookingNoticeSave(
            organizationId = session.organizationId,
            actorUid = session.uid,
            booker = input.booker,
            roster = context.roster,
            catalogue = context.catalogue,
            job = context.job,
            jobCatalogue = context.jobCatalogue,
            people = daysByPerson.map { (person, days) -> BookedPerson(person, days.sorted()) },
        )
        return scope.launch { notices.bookingCreated(save) }
    }

    // MARK: - Helpers

    /**
     * One save's waits (iOS `BookingWriteSession`): each wait is `bookingWriteWaitSeconds` of the first wait, the time
     * since Save was pressed, and whether a wait of this save has timed out.
     */
    private inner class WaitBudget(private val full: Double, private val startedAt: Long) {
        var timedOut = false

        suspend fun next(engine: RulebookEngine): Double? =
            engine.bookingWriteWaitSeconds(full, (now() - startedAt) / 1000.0, timedOut)
    }

    private fun planInput(input: BookingSaveInput, timeZone: String, newGroupId: String?): JsonObject = obj(
        "requests" to kotlinx.serialization.json.JsonArray(input.requests.map { it.planJson() }),
        "existing" to kotlinx.serialization.json.JsonArray(input.existing.map { it.planJson() }),
        "decisions" to JsonObject(input.decisions.mapValues { JsonPrimitive(it.value) }),
        "booker" to input.booker,
        "holidays" to kotlinx.serialization.json.JsonArray(input.holidays),
        "roster" to kotlinx.serialization.json.JsonArray(input.roster),
        "timeZone" to JsonPrimitive(timeZone),
        "day" to input.day,
        "editingGroupId" to input.editingGroupId?.let(::JsonPrimitive),
        "keptGroupCount" to JsonPrimitive(input.keptGroupCount),
        "newGroupId" to newGroupId?.let(::JsonPrimitive),
    )

    private fun path(session: Session, collection: String, id: String) = "organizations/${session.organizationId}/$collection/$id"

    private fun refKey(collection: String, id: String) = "$collection/${id.lowercase()}"

    private fun entry(session: Session, actionId: String, operation: String, documentId: String, payload: JsonObject) = OutboxEntry(
        id = UUID.randomUUID().toString(),
        actionId = actionId,
        operation = operation,
        organizationId = session.organizationId,
        userId = session.uid,
        entityId = documentId,
        payload = payload,
        createdAtMs = now(),
    )

    private suspend fun enqueued(result: BookingEnqueueResult): BookingRequestResult = when (result) {
        BookingEnqueueResult.Queued -> BookingRequestResult.Pending(null)
        BookingEnqueueResult.OnlineOnly -> BookingRequestResult.NotSaved(engine.offlineOnlineOnlyMessage())
        BookingEnqueueResult.RulesUnavailable -> BookingRequestResult.NotSaved(null, rulesUnavailable = true)
        // A Replace of a booking another queued Replace makes, a payload that did not read, or a create dropped: not kept.
        BookingEnqueueResult.Conflict, BookingEnqueueResult.Unreadable, BookingEnqueueResult.DroppedLocal -> BookingRequestResult.NotSaved(null)
    }

    companion object {
        /** RULEBOOK §2 `OFFLINE_ACTIONS` ids (names only; `offlineAvailability` decides). */
        const val CREATE_ACTION = "booking.create"
        const val REPLACE_ACTION = "booking.replace"

        /** A new booking's status (iOS `Booking.status` default `.confirmed`; web `bookingWriteFields` input). */
        private const val NEW_BOOKING_STATUS = "Confirmed"
    }
}

/** A JSON object of the non-null pairs. */
private fun obj(vararg pairs: Pair<String, JsonElement?>): JsonObject =
    JsonObject(pairs.mapNotNull { (k, v) -> if (v == null || v is JsonNull) null else k to v }.toMap())

private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonObject.number(key: String): Double? = (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
