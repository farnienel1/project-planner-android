package us.projectplanner.android.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.rulebook.BookingWriteTimings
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
import us.projectplanner.android.rulebook.parseSubcontractorBookings
import us.projectplanner.android.rulebook.subcontractorBookingCreateDocument
import us.projectplanner.android.rulebook.subcontractorBookingPeopleWriteFields
import us.projectplanner.android.rulebook.subcontractorBookingSavePlan
import us.projectplanner.android.rulebook.subcontractorBookingUnknownMessage
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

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
    /** The server has not said whether a day was saved: the rulebook's words for it. The same press again is the same booking. */
    val notKnown: String? = null,
    /** The days known not to be saved, as [BookingSaveReport.notSaved]. */
    val notSaved: List<AskedBooking> = emptyList(),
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
 * - **Once only** (RULEBOOK §37, 1.192.0): each day's id is made once for the press and kept until the server has said what
 *   became of it. The bookings of those days are read from the server ([SubcontractorBookingReads]) and
 *   `subcontractorBookingSavePlan` says which to write, which an earlier press saved, and which repeat another booking
 *   exactly (left out; when all do, its message and nothing is written). No answer: `SUBCONTRACTOR_BOOKING_UNKNOWN_MESSAGE`
 *   ([SubcontractorSaveReport.notKnown]). The ids are kept in memory, as on the website: after the app was closed the same
 *   days are exact repeats of what was saved.
 * - **The write**: [FirestoreWriter.createDocument] (Timestamps, server time and write metadata as the builder says),
 *   each wait `bookingWriteWaitSeconds` of `WRITE_TIMINGS.bookingFirstWaitSeconds` (iOS `BookingWriteSession`). Days not
 *   answered by then are waited for together, `WRITE_TIMINGS.ackSeconds` in all, before anything is called not known (web).
 * - **The outcome**: the rulebook's `bookingSaveOutcome` (RULEBOOK §37, 1.125.0 P187/P188; [bookingSaveOutcomeOf]) over
 *   the days' results, as Schedule booking: with several days each under the firm and its day ([bookingSaveLabels], 1.200.0).
 *   A save stopped before writing (no viewer, not allowed, the builder refused) is one refusal with no words of its own, so
 *   the rulebook's "could not be saved" message (iOS `Feedback.play(results:)`).
 *
 * Dates go to the rulebook in the session's organisation zone ([Session.timeZone]), never the phone's.
 */
class SubcontractorBookingSaver(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val online: StateFlow<Boolean>,
    private val reads: SubcontractorBookingReads,
    private val gate: OfflineGate = OfflineGate(engine),
    private val now: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString().uppercase() },
    /**
     * Told when a write the server had not answered in time is refused afterwards (iOS
     * `SDKPendingWrites.lateRefusalNotification`, the app-wide "Change not saved" alert), as [BookingSaver] does: with the firm's
     * name and the day.
     */
    private val lateRefusal: (session: Session, firmName: String?, dayKey: String) -> Unit = { _, _, _ -> },
    /** The account signed in now, as [BookingSaver]'s: a save stops before its next day when another is. Null: not checked. */
    private val signedInUid: (() -> String?)? = null,
) : SubcontractorBookingSaving {
    /** Held for the whole of a save, as [BookingSaver]'s: a page left while it saves, and the next save, never run together. */
    private val oneSave = Mutex()

    /**
     * A picked day of a press whose answer is not known yet, or came after the press: its booking's [id], and what the server
     * said to its write once one was sent. A press and the server's late answer meet here, so both take it by its lock.
     */
    private class OpenDay(val id: String) {
        /** Done once the server has answered; null before anything was sent. */
        @Volatile var answer: CompletableDeferred<Unit>? = null
        @Volatile var saved = false
        @Volatile var refused = false

        /** A press is looking at this day, and says what the server answers. */
        @Volatile var watched = false

        /** What the server said in the end. True: nobody is there to say a refusal. */
        fun settled(error: Throwable?, onRefused: () -> Unit): Boolean = synchronized(this) {
            saved = error == null
            refused = error != null
            if (refused) onRefused()
            answer?.complete(Unit)
            refused && !watched
        }

        /** The press is done with this day: what it says of it. */
        fun left(unknown: String): BookingRequestResult = synchronized(this) {
            watched = false
            when {
                saved -> BookingRequestResult.Saved
                refused -> BookingRequestResult.NotSaved(null)
                else -> BookingRequestResult.Pending(unknown)
            }
        }
    }

    /** By who, company and everything the booking holds. A late refusal takes its day out: nothing is kept of it. */
    private val openDays = ConcurrentHashMap<String, OpenDay>()

    /** One picked day of a press as it was picked, so the same day at the next press. */
    private data class PickedDay(
        val uid: String, val organizationId: String, val firmId: String, val jobId: String?, val contactIds: List<String>, val day: SubcontractorBookingDay,
    )

    private fun picked(session: Session, request: SubcontractorBookingRequest, day: SubcontractorBookingDay) =
        PickedDay(session.uid, session.organizationId, request.firmId, request.job.text("id"), request.contactIds, day)

    /**
     * The days saved by a press that another of its days was not (yet) saved in: its page is still open for the rest (RULEBOOK §37),
     * so when that is refused again the outcome names these as saved. Forgotten once a press of them leaves nothing over. Words only:
     * what is written is `subcontractorBookingSavePlan`'s. Used only inside [oneSave].
     */
    private val savedBefore = HashSet<PickedDay>()

    /** The days of [request] that an earlier press saved; none when all of them were, as nothing is left over then. */
    private fun savedBefore(session: Session, request: SubcontractorBookingRequest): List<SubcontractorBookingDay> =
        request.days.filter { picked(session, request, it) in savedBefore }.takeIf { it.size < request.days.size }.orEmpty()

    /** [before]: an earlier press saved it ([savedBefore]). */
    private class PressDay(
        val key: String, val dayKey: String, val dateMs: Long, val booking: JsonObject, var open: OpenDay, val firmName: String?,
        val picked: PickedDay, val before: Boolean,
    )

    override suspend fun save(session: Session, request: SubcontractorBookingRequest): SubcontractorSaveReport =
        oneSave.withLock {
            val report = saveNow(session, request)
            report.copy(accountChanged = accountChanged(session), notSaved = report.notSaved.ifEmpty { onlyDayOf(request, report) })
        }

    /** It ended before any day was written, and one was asked for. */
    private fun onlyDayOf(request: SubcontractorBookingRequest, report: SubcontractorSaveReport): List<AskedBooking> =
        if (report.keptDays.isNotEmpty() || report.notKnown != null) emptyList()
        else listOfNotNull(request.days.singleOrNull()).map { AskedBooking(request.firm?.text("name"), it.dayKey) }

    private fun accountChanged(session: Session): Boolean = signedInUid != null && signedInUid.invoke() != session.uid

    private suspend fun saveNow(session: Session, request: SubcontractorBookingRequest): SubcontractorSaveReport {
        val noRules = SubcontractorSaveReport(BookingSaveOutcome.RulesUnavailable)
        if (request.days.isEmpty()) return SubcontractorSaveReport(outcome(emptyList()))
        when (val g = gate.gate(CREATE_ACTION, online.value)) {
            ActionGate.Enabled -> Unit
            is ActionGate.Disabled -> return nothingSaved(session, request, g.message)
            ActionGate.RulesUnavailable -> return noRules
        }
        val jobId = request.job.text("id") ?: return noRules
        val viewer = request.viewer ?: return nothingSaved(session, request)
        val asked = JsonObject(mapOf(
            "collection" to JsonPrimitive(BookingCollection.SUBCONTRACTOR),
            "projectId" to JsonPrimitive(jobId),
        ))
        val allowed = engine.canWriteBooking(viewer, asked, request.job, request.managers) ?: return noRules
        if (!allowed) return nothingSaved(session, request)
        val bookedBy = engine.bookingBookedByText(session.user) ?: return noRules
        val timings = engine.bookingWriteTimings() ?: return noRules
        val people = engine.subcontractorBookingPeopleWriteFields(request.contactIds, request.firm) ?: return noRules

        val unknown = engine.subcontractorBookingUnknownMessage() ?: return noRules
        val before = savedBefore(session, request)
        val press = ArrayList<PressDay>()
        for (day in request.days.sortedBy { it.dayKey }) {
            val dateMs = engine.organizationDayStartMs(day.dayKey, session.timeZone) ?: return noRules
            // No break choice or rate: the iPhone's firm booking has none, and web shows "No unpaid break" but its save drops it (#147).
            val hours = day.times?.let {
                when (val fields = engine.customHoursBookingFields(it.start, it.end, isBreakRemoved = false, chosenMultiplier = null, organizationMultiplier = null) ?: return noRules) {
                    is CustomHoursFields.Ok -> fields.fields
                    is CustomHoursFields.Refused -> return nothingSaved(session, request, fields.message)
                }
            }
            val booking = JsonObject(buildMap {
                put("subcontractorId", JsonPrimitive(request.firmId))
                put("projectId", JsonPrimitive(jobId))
                put("dateMs", JsonPrimitive(dateMs))
                put("timeSlot", JsonPrimitive(day.timeSlot))
                put("isBreakRemoved", JsonPrimitive(false))
                hours?.let(::putAll)
                put("bookedBy", JsonPrimitive(bookedBy))
                putAll(people)
                put("jobCollection", JsonPrimitive(request.jobCollection))
            })
            val key = "${session.uid}|${session.organizationId}|$booking"
            press += PressDay(key, day.dayKey, dateMs, booking, openDays[key] ?: OpenDay(newId()), request.firm?.text("name"), picked(session, request, day), day in before)
        }
        press.forEach { it.open.watched = true }
        try {
            return savePress(session, request, press, unknown, timings, noRules)
        } finally {
            press.forEach { it.open.watched = false }
        }
    }

    /** A press refused as a whole, before anything was written, in the words of [message]: what an earlier one saved is still said to be. */
    private suspend fun nothingSaved(session: Session, request: SubcontractorBookingRequest, message: String? = null): SubcontractorSaveReport {
        fun SubcontractorBookingDay.asked() = AskedBooking(request.firm?.text("name"), dayKey)
        val before = savedBefore(session, request).sortedBy { it.dayKey }
        val labels = if (before.isEmpty()) emptyMap() else engine.bookingSaveLabels(request.days.map { it.asked() })
        return SubcontractorSaveReport(outcome(before.map { BookingRequestResult.Saved } + BookingRequestResult.NotSaved(message), before.map { labels[it.asked()] }))
    }

    private suspend fun savePress(
        session: Session, request: SubcontractorBookingRequest, press: List<PressDay>, unknown: String, timings: BookingWriteTimings, noRules: SubcontractorSaveReport,
    ): SubcontractorSaveReport {
        // What the server has on those days. A day either side: a booking stored at another zone's midnight still counts on its own day.
        val sent = press.filter { it.open.answer != null }
        val saved = sent.filter { it.open.saved }
        val stored = when (val read = reads.between(session.organizationId, press.minOf { it.dateMs } - DAY_MS, press.maxOf { it.dateMs } + 2 * DAY_MS, sent.map { it.open.id })) {
            is ServerRead.Found -> read.value
            is ServerRead.Failed -> {
                // Nothing is sent now: a booking needs a connection. What an earlier press sent is as far as is known.
                val notSent = BookingRequestResult.NotSaved(if (read.refused) null else engine.textConstant("OFFLINE_ONLINE_ONLY_MESSAGE") ?: return noRules)
                val (before, rest) = press.partition { it.before }
                return report(rest.map { day -> day to if (day in sent && !day.open.refused) leave(day, unknown) else notSent }, unknown, left = before)
            }
        }
        val there = stored.map { it.document.id }.toSet()
        val onItsWay = stored.filter { it.onItsWay }.map { it.document.id }.toSet()
        // Saved after an earlier press and gone from the server since, so deleted: this one is another booking.
        val gone = saved.filter { it.open.id !in there }
        gone.forEach { day ->
            openDays.remove(day.key, day.open)
            day.open = OpenDay(newId()).also { it.watched = true }
        }
        // Sent, and the look says nothing certain of it (not shown, or only this phone's own copy): what the server answers to the
        // write says it, also when that came during the look. It is never sent a second time, unless it was refused.
        val waiting = (sent - gone.toSet()).filter { it.open.id in onItsWay || (it.open.id !in there && !it.open.refused) }

        // Every document is built before anything is written: a missing answer stops the save with nothing written.
        val createdAtMs = now()
        val documents = HashMap<PressDay, CreateDocument>()
        val asked = press.map { day ->
            val input = JsonObject(day.booking + mapOf("id" to JsonPrimitive(day.open.id), "createdAtMs" to JsonPrimitive(createdAtMs)))
            when (val answer = engine.subcontractorBookingCreateDocument(input) ?: return noRules) {
                is CreateDocumentAnswer.Ok -> documents[day] = answer.document
                // The builder's error ids are for the log, not the person: nothing is written.
                is CreateDocumentAnswer.Refused -> return nothingSaved(session, request)
            }
            JsonObject(input + ("dayKey" to JsonPrimitive(day.dayKey)))
        }
        val existing = engine.parseSubcontractorBookings(stored.map { it.document }, session.timeZone) ?: return noRules
        val unseen = waiting.filter { it.open.id !in there }.map { JsonObject(mapOf("id" to JsonPrimitive(it.open.id))) }
        val plan = engine.subcontractorBookingSavePlan(asked, existing + unseen) ?: return noRules
        plan.message?.let { repeat ->
            press.forEach { openDays.remove(it.key, it.open) }
            return SubcontractorSaveReport(outcome(listOf(BookingRequestResult.NotSaved(repeat))))
        }

        val startedAt = now()
        var timedOut = false
        val results = LinkedHashMap<PressDay, BookingRequestResult?>()
        for (day in press) {
            val open = day.open
            if (open.id in plan.skipSame) {
                openDays.remove(day.key, open)
                continue
            }
            results[day] = when {
                day in waiting -> null
                // Saved by an earlier press, whatever became of it since.
                open.id in plan.alreadySaved -> BookingRequestResult.Saved.also { openDays.remove(day.key, open) }
                // The account that asked for it is no longer the one signed in: nothing more is written in its name.
                accountChanged(session) -> BookingRequestResult.NotSaved(null)
                else -> when (val seconds = engine.bookingWriteWaitSeconds(timings.bookingFirstWaitSeconds, (now() - startedAt) / 1000.0, timedOut)) {
                    null -> BookingRequestResult.NotSaved(null, rulesUnavailable = true)
                    else -> write(session, day, documents.getValue(day), (seconds * 1000).toLong()).also { if (it == null) timedOut = true }
                }
            }
        }
        // Not answered in its own wait, or sent by an earlier press: all of them together, for as long as a save may wait.
        val late = results.filterValues { it == null }.keys
        withTimeoutOrNull((timings.ackSeconds * 1000).toLong() - (now() - startedAt)) { late.forEach { it.open.answer?.await() } }
        return report(results.map { (day, result) -> day to (result ?: leave(day, unknown)) }, unknown, left = press.filter { it.open.id in plan.skipSame })
    }

    /** What is known of a day that was sent. Not kept any longer once the press says it. */
    private fun leave(day: PressDay, unknown: String): BookingRequestResult =
        day.open.left(unknown).also { if (it !is BookingRequestResult.Pending) openDays.remove(day.key, day.open) }

    /** [left]: days that repeat a booking that is there, so they are booked too; with a refusal, those of an earlier press are named as saved. */
    private suspend fun report(results: List<Pair<PressDay, BookingRequestResult>>, unknown: String, left: List<PressDay> = emptyList()): SubcontractorSaveReport {
        fun PressDay.asked() = AskedBooking(firmName, dayKey)
        val labels = engine.bookingSaveLabels((results.map { it.first } + left).map { it.asked() })
        // Beside a refused day the outcome names the days that are saved: one without an answer is not said to be, but gives the
        // rulebook's words for it, and `partialSaveMessage` then does not call it not saved either.
        val refused = results.any { it.second is BookingRequestResult.NotSaved }
        val before = if (refused) left.filter { it.before }.map { it to BookingRequestResult.Saved } else emptyList()
        val said = (before + results.map { (day, result) -> day to if (refused && result is BookingRequestResult.Pending) BookingRequestResult.NotSaved(unknown) else result })
            .sortedBy { (day, _) -> day.dayKey }
        savedBefore -= results.mapTo(HashSet()) { it.first.picked }
        val (saved, open) = results.partition { it.second == BookingRequestResult.Saved }
        if (open.isNotEmpty()) savedBefore += saved.map { it.first.picked } else savedBefore -= left.mapTo(HashSet()) { it.picked }
        return SubcontractorSaveReport(
            outcome(said.map { it.second }, said.map { (day, _) -> labels[day.asked()] }),
            (results.filter { it.second !is BookingRequestResult.NotSaved }.map { it.first.dayKey } + left.map { it.dayKey }).sorted(),
            notKnown = unknown.takeIf { results.any { it.second is BookingRequestResult.Pending } },
            notSaved = results.filter { it.second is BookingRequestResult.NotSaved }.map { (day, _) -> day.asked().let { it.copy(label = labels[it]) } },
        )
    }

    /** Writes [day]. Null: no answer in time, and the day stays open. */
    private suspend fun write(session: Session, day: PressDay, document: CreateDocument, waitMillis: Long): BookingRequestResult? {
        val open = day.open
        open.answer = CompletableDeferred()
        open.refused = false
        val written = writer.createDocument(
            path = "organizations/${session.organizationId}/${BookingCollection.SUBCONTRACTOR}/${open.id}",
            document = document,
            uid = session.uid,
            trigger = SyncWriteTrigger.USER_ACTION,
            wait = waitMillis,
            onSettledAfterTimeout = { error ->
                if (open.settled(error, onRefused = { openDays.remove(day.key, open) })) lateRefusal(session, day.firmName, day.dayKey)
            },
        )
        return when (written) {
            WriteResult.PendingSync -> synchronized(open) {
                if (!open.refused) openDays[day.key] = open
                null
            }
            WriteResult.Saved, WriteResult.NothingToWrite -> BookingRequestResult.Saved
            WriteResult.RulesUnavailable -> BookingRequestResult.NotSaved(null, rulesUnavailable = true)
            is WriteResult.Refused -> BookingRequestResult.NotSaved(written.message)
            is WriteResult.Failed -> BookingRequestResult.NotSaved(written.message)
            else -> BookingRequestResult.NotSaved(null)
        }
    }

    /** `bookingSaveOutcome` for [results]; a firm booking has no plan, so no clashing day was dropped. */
    private suspend fun outcome(results: List<BookingRequestResult>, labels: List<String?> = emptyList()): BookingSaveOutcome =
        bookingSaveOutcomeOf(engine, results, everyClashingDayDropped = false, labels)

    companion object {
        /** The rulebook's offline action for a new firm booking (`OFFLINE_ACTIONS`: `onlineOnly` in 1.125.0). */
        const val CREATE_ACTION = "booking.create_subcontractor"
        private const val DAY_MS = 86_400_000L
    }
}
