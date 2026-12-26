package us.projectplanner.android.data

import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.rulebook.CreateDocument
import us.projectplanner.android.rulebook.CreateDocumentAnswer
import us.projectplanner.android.rulebook.CustomHoursFields
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.bookingBookedByText
import us.projectplanner.android.rulebook.bookingWriteTimings
import us.projectplanner.android.rulebook.bookingWriteWaitSeconds
import us.projectplanner.android.rulebook.canWriteBooking
import us.projectplanner.android.rulebook.customHoursBookingFields
import us.projectplanner.android.rulebook.organizationDayStartMs
import us.projectplanner.android.rulebook.subcontractorBookingCreateDocument
import us.projectplanner.android.rulebook.subcontractorBookingPeopleWriteFields
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.writeTimedOutMessage
import java.util.UUID

/** A Custom day's start and finish as shown ("HH:mm"); null for one that is not set. */
data class SubcontractorDayTimes(val start: String?, val end: String?)

/**
 * One day of a new firm booking, as the booker picked it: the organisation day key, the slot word the picker offered
 * (`allowedTimeSlotsOnDay`: `FULL DAY` or `CUSTOM`), and a Custom day's own start and finish (P220, owner decision 20
 * Dec, as web; iOS `ScheduleSubcontractorView` still saves none). Values only; the stored shape is
 * `subcontractorBookingCreateDocument`'s, with a Custom day's fields from `customHoursBookingFields`.
 */
data class SubcontractorBookingDay(val dayKey: String, val timeSlot: String, val times: SubcontractorDayTimes? = null)

/**
 * A new firm booking on one job (iOS `ScheduleSubcontractorView.save`): the firm's id as its reader gave it, the job's
 * reader row (`id` as stored is `projectId`), its collection, the days, and what `canWriteBooking` is asked about.
 */
data class SubcontractorBookingRequest(
    val firmId: String,
    val job: JsonObject,
    /** `projects` or `smallWorks`. */
    val jobCollection: String,
    val days: List<SubcontractorBookingDay>,
    /** The read plans' viewer; null while it loads (nothing is written). */
    val viewer: JsonObject?,
    val managers: List<JsonObject>,
    /** The firm's contacts ticked, as their ids are stored (iOS `selectedContactIds`); none: firm-wide ("General") attendance. */
    val contactIds: List<String> = emptyList(),
    /** The firm's reader row, for its contacts' names; null when it is not loaded. */
    val firm: JsonObject? = null,
)

/** What a save came to: the rulebook's outcome (as Schedule booking), and the days kept (saved or Pending sync). */
data class SubcontractorSaveReport(
    val outcome: BookingSaveOutcome,
    val keptDays: List<String> = emptyList(),
    /** The account that asked for the save is not the one signed in as it ends, as [BookingSaveReport.accountChanged]. */
    val accountChanged: Boolean = false,
)

/** What Schedule subcontractor asks of [SubcontractorBookingSaver] (a fake in the screen's tests). */
fun interface SubcontractorBookingSaving {
    suspend fun save(session: Session, request: SubcontractorBookingRequest): SubcontractorSaveReport
}

/**
 * Saves a new firm booking, one document per day (slice S8; iOS `ScheduleSubcontractorView.save` →
 * `SubcontractorStore.saveBooking` → `FirebaseBackend.saveSubcontractorBooking`). Every decision is the rulebook's:
 *
 * - **Online only**: `offlineAvailability('booking.create_subcontractor')` through [OfflineGate] (`onlineOnly` in
 *   1.125.0). Offline nothing is written: one refusal in `OFFLINE_ONLINE_ONLY_MESSAGE`'s words, worded by
 *   `bookingSaveOutcome` as any refused save (web proposal P188 asks for an offline rule).
 * - **Who may**: `canWriteBooking(viewer, { collection: 'subcontractorBookings', projectId }, job, managers)` (iOS
 *   `JobAccessContext.bookingWriteRefusal`); refused, nothing is written.
 * - **The document**: `subcontractorBookingCreateDocument` per day, its day as `organizationDayStartMs` in the
 *   organisation zone, a new upper-case id, `createdAtMs` now, `bookedBy` = `bookingBookedByText(booker)` (RULEBOOK
 *   §5, owner decision 14 Dec: the booker's name on every new booking; iOS still writes "Project Planner"), and the
 *   people as `subcontractorBookingPeopleWriteFields(contactIds, firm)` gives them (1.144.0, P75 and P218:
 *   `bookedContactIds` and `bookedOperativeNames`, both empty for firm-wide attendance), the same on every day. A
 *   Custom day's slot, times and break are `customHoursBookingFields`' (P196, P220); times it refuses are not saved, in
 *   its words. Every document is built before anything is written.
 * - **The write**: [FirestoreWriter.createDocument] (Timestamps, server time and write metadata as the builder says),
 *   each wait `bookingWriteWaitSeconds` of `WRITE_TIMINGS.bookingFirstWaitSeconds` (iOS `BookingWriteSession`).
 * - **The outcome**: the rulebook's `bookingSaveOutcome` (RULEBOOK §37, 1.125.0 P187/P188; [bookingSaveOutcomeOf]) over
 *   the days' results, as Schedule booking. A save stopped before writing (no viewer, not allowed, the builder refused)
 *   is one refusal with no words of its own, so the rulebook's "could not be saved" message (iOS `Feedback.play(results:)`).
 *
 * Dates go to the rulebook in the session's organisation zone ([Session.timeZone]), never the phone's.
 */
class SubcontractorBookingSaver(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val online: StateFlow<Boolean>,
    private val gate: OfflineGate = OfflineGate(engine),
    private val now: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString().uppercase() },
    /**
     * Told when a write the server had not answered in time is refused afterwards (iOS
     * `SDKPendingWrites.lateRefusalNotification`, the app-wide "Change not saved" alert), as [BookingSaver] does.
     */
    private val lateRefusal: () -> Unit = {},
    /** The account signed in now, as [BookingSaver]'s: a save stops before its next day when another is. Null: not checked. */
    private val signedInUid: (() -> String?)? = null,
) : SubcontractorBookingSaving {
    /** Held for the whole of a save, as [BookingSaver]'s: a page left while it saves, and the next save, never run together. */
    private val oneSave = Mutex()

    override suspend fun save(session: Session, request: SubcontractorBookingRequest): SubcontractorSaveReport =
        oneSave.withLock { saveNow(session, request).copy(accountChanged = accountChanged(session)) }

    private fun accountChanged(session: Session): Boolean = signedInUid != null && signedInUid.invoke() != session.uid

    private suspend fun saveNow(session: Session, request: SubcontractorBookingRequest): SubcontractorSaveReport {
        val startedAt = now()
        val noRules = SubcontractorSaveReport(BookingSaveOutcome.RulesUnavailable)
        val notSaved = SubcontractorSaveReport(outcome(listOf(BookingRequestResult.NotSaved(null))))
        if (request.days.isEmpty()) return SubcontractorSaveReport(outcome(emptyList()))
        when (val g = gate.gate(CREATE_ACTION, online.value)) {
            ActionGate.Enabled -> Unit
            is ActionGate.Disabled -> return SubcontractorSaveReport(outcome(listOf(BookingRequestResult.NotSaved(g.message))))
            ActionGate.RulesUnavailable -> return noRules
        }
        val jobId = request.job.text("id") ?: return noRules
        val viewer = request.viewer ?: return notSaved
        val asked = JsonObject(mapOf(
            "collection" to JsonPrimitive(BookingCollection.SUBCONTRACTOR),
            "projectId" to JsonPrimitive(jobId),
        ))
        val allowed = engine.canWriteBooking(viewer, asked, request.job, request.managers) ?: return noRules
        if (!allowed) return notSaved
        val bookedBy = engine.bookingBookedByText(session.user) ?: return noRules
        val timings = engine.bookingWriteTimings() ?: return noRules
        val people = engine.subcontractorBookingPeopleWriteFields(request.contactIds, request.firm) ?: return noRules

        // Every document is built before anything is written: a missing answer stops the save with nothing written.
        val createdAtMs = now()
        val built = ArrayList<Pair<String, CreateDocument>>()
        for (day in request.days.sortedBy { it.dayKey }) {
            val dateMs = engine.organizationDayStartMs(day.dayKey, session.timeZone) ?: return noRules
            // No break choice or rate: the iPhone's firm booking has none, and web shows "No unpaid break" but its save drops it (#147).
            val hours = day.times?.let {
                when (val fields = engine.customHoursBookingFields(it.start, it.end, isBreakRemoved = false, chosenMultiplier = null, organizationMultiplier = null) ?: return noRules) {
                    is CustomHoursFields.Ok -> fields.fields
                    is CustomHoursFields.Refused -> return SubcontractorSaveReport(outcome(listOf(BookingRequestResult.NotSaved(fields.message))))
                }
            }
            val input = JsonObject(buildMap {
                put("id", JsonPrimitive(newId()))
                put("subcontractorId", JsonPrimitive(request.firmId))
                put("projectId", JsonPrimitive(jobId))
                put("dateMs", JsonPrimitive(dateMs))
                put("timeSlot", JsonPrimitive(day.timeSlot))
                put("isBreakRemoved", JsonPrimitive(false))
                hours?.let(::putAll)
                put("bookedBy", JsonPrimitive(bookedBy))
                putAll(people)
                put("jobCollection", JsonPrimitive(request.jobCollection))
                put("createdAtMs", JsonPrimitive(createdAtMs))
            })
            when (val answer = engine.subcontractorBookingCreateDocument(input) ?: return noRules) {
                is CreateDocumentAnswer.Ok -> built += day.dayKey to answer.document
                // The builder's error ids are for the log, not the person: nothing is written.
                is CreateDocumentAnswer.Refused -> return notSaved
            }
        }

        var timedOut = false
        val results = ArrayList<Pair<String, BookingRequestResult>>()
        for ((dayKey, document) in built) {
            // The account that asked for it is no longer the one signed in: nothing more is written in its name.
            if (accountChanged(session)) {
                results += dayKey to BookingRequestResult.NotSaved(null)
                continue
            }
            val seconds = engine.bookingWriteWaitSeconds(timings.bookingFirstWaitSeconds, (now() - startedAt) / 1000.0, timedOut)
            val result = if (seconds == null) BookingRequestResult.NotSaved(null, rulesUnavailable = true) else {
                when (val written = writer.createDocument(
                    path = "organizations/${session.organizationId}/${BookingCollection.SUBCONTRACTOR}/${document.documentId}",
                    document = document,
                    uid = session.uid,
                    trigger = SyncWriteTrigger.USER_ACTION,
                    wait = (seconds * 1000).toLong(),
                    onSettledAfterTimeout = { error -> if (error != null) lateRefusal() },
                )) {
                    WriteResult.Saved, WriteResult.NothingToWrite -> BookingRequestResult.Saved
                    WriteResult.PendingSync -> {
                        timedOut = true
                        BookingRequestResult.Pending(engine.writeTimedOutMessage())
                    }
                    WriteResult.RulesUnavailable -> BookingRequestResult.NotSaved(null, rulesUnavailable = true)
                    WriteResult.NotAllowed -> BookingRequestResult.NotSaved(null)
                    is WriteResult.Refused -> BookingRequestResult.NotSaved(written.message)
                    is WriteResult.Failed -> BookingRequestResult.NotSaved(written.message)
                }
            }
            results += dayKey to result
        }
        return SubcontractorSaveReport(outcome(results.map { it.second }), results.filter { it.second !is BookingRequestResult.NotSaved }.map { it.first })
    }

    /** `bookingSaveOutcome` for [results]; a firm booking has no plan, so no clashing day was dropped. */
    private suspend fun outcome(results: List<BookingRequestResult>): BookingSaveOutcome =
        bookingSaveOutcomeOf(engine, results, everyClashingDayDropped = false)

    companion object {
        /** The rulebook's offline action for a new firm booking (`OFFLINE_ACTIONS`: `onlineOnly` in 1.125.0). */
        const val CREATE_ACTION = "booking.create_subcontractor"
    }
}
