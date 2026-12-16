package us.projectplanner.android.data

import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.rulebook.CreateDocument
import us.projectplanner.android.rulebook.CreateDocumentAnswer
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.bookingBookedByText
import us.projectplanner.android.rulebook.bookingWriteTimings
import us.projectplanner.android.rulebook.bookingWriteWaitSeconds
import us.projectplanner.android.rulebook.canWriteBooking
import us.projectplanner.android.rulebook.organizationDayStartMs
import us.projectplanner.android.rulebook.subcontractorBookingCreateDocument
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.writeTimedOutMessage
import java.util.UUID

/**
 * One day of a new firm booking, as the booker picked it: the organisation day key, the slot word the picker offered
 * (`allowedTimeSlotsOnDay`: `FULL DAY` or `CUSTOM`) and, for custom hours, the times `customHoursPrefillForDays` gave
 * for that day (null when it gave none). Values only; the stored shape is `subcontractorBookingCreateDocument`'s.
 */
data class SubcontractorBookingDay(val dayKey: String, val timeSlot: String, val start: String? = null, val end: String? = null)

/**
 * A new firm booking on one job (iOS `ScheduleSubcontractorView.save`): the firm's id as its reader gave it, the job's
 * reader row (`id` as stored is `projectId`), its collection, the days, and what `canWriteBooking` is asked about.
 * Firm-wide ("General") attendance only: the people's names wait on web P75 (known issue #146).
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
)

/** What a save came to: the outcome as Schedule booking decides it, and the days kept (saved or Pending sync). */
data class SubcontractorSaveReport(val outcome: BookingSaveOutcome, val keptDays: List<String> = emptyList())

/** What Schedule subcontractor asks of [SubcontractorBookingSaver] (a fake in the screen's tests). */
fun interface SubcontractorBookingSaving {
    suspend fun save(session: Session, request: SubcontractorBookingRequest): SubcontractorSaveReport
}

/**
 * Saves a new firm booking, one document per day (slice S8; iOS `ScheduleSubcontractorView.save` →
 * `SubcontractorStore.saveBooking` → `FirebaseBackend.saveSubcontractorBooking`). Every decision is the rulebook's:
 *
 * - **Online only**: `offlineAvailability('booking.create_subcontractor')` through [OfflineGate] (unlisted in 1.124.0,
 *   so online only; named online only in 1.125.0). Offline nothing is written: [BookingSaveOutcome.OnlineOnly] with
 *   `OFFLINE_ONLINE_ONLY_MESSAGE` (web proposal P188 asks for an offline rule).
 * - **Who may**: `canWriteBooking(viewer, { collection: 'subcontractorBookings', projectId }, job, managers)` (iOS
 *   `JobAccessContext.bookingWriteRefusal`); refused, nothing is written.
 * - **The document**: `subcontractorBookingCreateDocument` per day, its day as `organizationDayStartMs` in the
 *   organisation zone, a new upper-case id, `createdAtMs` now, `bookedBy` = `bookingBookedByText(booker)` (RULEBOOK
 *   §5, owner decision 14 Dec: the booker's name on every new booking; iOS still writes "Project Planner"), empty
 *   `bookedContactIds` / `bookedOperativeNames` (firm-wide). Every document is built before anything is written.
 * - **The write**: [FirestoreWriter.createDocument] (Timestamps, server time and write metadata as the builder says),
 *   each wait `bookingWriteWaitSeconds` of `WRITE_TIMINGS.bookingFirstWaitSeconds` (iOS `BookingWriteSession`).
 * - **The outcome**: [BookingSaveOutcome.decide] over the days' results (iOS `Feedback.play(results:)`).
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
) : SubcontractorBookingSaving {

    override suspend fun save(session: Session, request: SubcontractorBookingRequest): SubcontractorSaveReport {
        val startedAt = now()
        val noRules = SubcontractorSaveReport(BookingSaveOutcome.RulesUnavailable)
        if (request.days.isEmpty()) return SubcontractorSaveReport(BookingSaveOutcome.NothingToSave(everyDayDropped = false))
        when (val g = gate.gate(CREATE_ACTION, online.value)) {
            ActionGate.Enabled -> Unit
            is ActionGate.Disabled -> return SubcontractorSaveReport(BookingSaveOutcome.OnlineOnly(g.message))
            ActionGate.RulesUnavailable -> return noRules
        }
        val jobId = request.job.text("id") ?: return noRules
        val viewer = request.viewer ?: return SubcontractorSaveReport(BookingSaveOutcome.NotSaved(null))
        val asked = JsonObject(mapOf(
            "collection" to JsonPrimitive(BookingCollection.SUBCONTRACTOR),
            "projectId" to JsonPrimitive(jobId),
        ))
        val allowed = engine.canWriteBooking(viewer, asked, request.job, request.managers) ?: return noRules
        if (!allowed) return SubcontractorSaveReport(BookingSaveOutcome.NotSaved(null))
        val bookedBy = engine.bookingBookedByText(session.user) ?: return noRules
        val timings = engine.bookingWriteTimings() ?: return noRules

        // Every document is built before anything is written: a missing answer stops the save with nothing written.
        val createdAtMs = now()
        val built = ArrayList<Pair<String, CreateDocument>>()
        for (day in request.days.sortedBy { it.dayKey }) {
            val dateMs = engine.organizationDayStartMs(day.dayKey, session.timeZone) ?: return noRules
            val input = JsonObject(buildMap {
                put("id", JsonPrimitive(newId()))
                put("subcontractorId", JsonPrimitive(request.firmId))
                put("projectId", JsonPrimitive(jobId))
                put("dateMs", JsonPrimitive(dateMs))
                put("timeSlot", JsonPrimitive(day.timeSlot))
                day.start?.let { put("workStartTime", JsonPrimitive(it)) }
                day.end?.let { put("workEndTime", JsonPrimitive(it)) }
                put("isBreakRemoved", JsonPrimitive(false))
                put("bookedBy", JsonPrimitive(bookedBy))
                put("bookedContactIds", JsonArray(emptyList()))
                put("bookedOperativeNames", JsonArray(emptyList()))
                put("jobCollection", JsonPrimitive(request.jobCollection))
                put("createdAtMs", JsonPrimitive(createdAtMs))
            })
            when (val answer = engine.subcontractorBookingCreateDocument(input) ?: return noRules) {
                is CreateDocumentAnswer.Ok -> built += day.dayKey to answer.document
                // The builder's error ids are for the log, not the person: nothing is written.
                is CreateDocumentAnswer.Refused -> return SubcontractorSaveReport(BookingSaveOutcome.NotSaved(null))
            }
        }

        var timedOut = false
        val results = ArrayList<Pair<String, BookingRequestResult>>()
        for ((dayKey, document) in built) {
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
        val outcome = BookingSaveOutcome.decide(results.map { it.second })
        return SubcontractorSaveReport(outcome, results.filter { it.second !is BookingRequestResult.NotSaved }.map { it.first })
    }

    companion object {
        /** The rulebook's offline action for a new firm booking (`OFFLINE_ACTIONS`, named in 1.125.0). */
        const val CREATE_ACTION = "booking.create_subcontractor"
    }
}
