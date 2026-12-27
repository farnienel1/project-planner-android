package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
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
import us.projectplanner.android.data.offline.ReplayBookingAccess
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.rulebook.BookingConflictAnswer
import us.projectplanner.android.rulebook.BookingRef
import us.projectplanner.android.rulebook.BookingRefusalWords
import us.projectplanner.android.rulebook.BookingSaveOutcomeText
import us.projectplanner.android.rulebook.BookingSaveResultInput
import us.projectplanner.android.rulebook.BookingSaveResultStatus
import us.projectplanner.android.rulebook.BookingSavePlan
import us.projectplanner.android.rulebook.CreateDocument
import us.projectplanner.android.rulebook.CreateDocumentAnswer
import us.projectplanner.android.rulebook.OfflineAvailability
import us.projectplanner.android.rulebook.OfflineRefusalDecision
import us.projectplanner.android.rulebook.OnlineReplaceDecision
import us.projectplanner.android.rulebook.OnlineReplaceResult
import us.projectplanner.android.rulebook.OnlineReplaceTarget
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.bookingCreateDocument
import us.projectplanner.android.rulebook.bookingDeleteFingerprint
import us.projectplanner.android.rulebook.ReplaceSignedQuestion
import us.projectplanner.android.rulebook.bookingReplaceSignedTimesheetQuestion
import us.projectplanner.android.rulebook.bookingJobId
import us.projectplanner.android.rulebook.bookingPersonIdsForWrite
import us.projectplanner.android.rulebook.bookingRefusalWords
import us.projectplanner.android.rulebook.bookingReplaceWrites
import us.projectplanner.android.rulebook.bookingSaveOutcome
import us.projectplanner.android.rulebook.bookingSavePlan
import us.projectplanner.android.rulebook.bookingTombstonePath
import us.projectplanner.android.rulebook.bookingWriteTimings
import us.projectplanner.android.rulebook.bookingWriteWaitSeconds
import us.projectplanner.android.rulebook.canWriteBooking
import us.projectplanner.android.rulebook.dayKeysInOrganizationZone
import us.projectplanner.android.rulebook.isSameBookingRequest
import us.projectplanner.android.rulebook.isStaffAccount
import us.projectplanner.android.rulebook.managerSiteBookingCreateDocument
import us.projectplanner.android.rulebook.offlineAvailability
import us.projectplanner.android.rulebook.offlineOnlineOnlyMessage
import us.projectplanner.android.rulebook.offlineReplaceRefusalDecision
import us.projectplanner.android.rulebook.onlineReplaceDecision
import us.projectplanner.android.rulebook.onlineReplaceFailureMessage
import us.projectplanner.android.rulebook.organizationDayStartMs
import us.projectplanner.android.rulebook.parseBookingsInPlace
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.timesheetChangeDayLabel
import us.projectplanner.android.rulebook.writeTimedOutMessage
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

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
 *   In the plan's request since 1.125.0 (P185): a booking whose rate differs is not "already booked".
 * @property notes a labour booking's notes, or null (carried to the create by the plan, never compared).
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
        "otMultiplierOverride" to otMultiplierOverride?.let(::JsonPrimitive),
        "notes" to notes?.let(::JsonPrimitive),
    )
}

/**
 * A stored booking of the people around the requested days (`BookingSaveExisting`), the day before and after
 * included (overnight bookings). Read from the stored document with [BookingSaver.existing].
 *
 * @property mayDelete `canDeleteBooking` for the booker on this booking (Replace is withheld when any clashing booking
 *   may not be deleted).
 * @property stored the document as stored (rulebook JSON), for an offline Replace's `bookingDeleteFingerprint`.
 * @property otMultiplierOverride the rate the booking stored, or null (1.125.0, P185: compared with the request's).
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
    val otMultiplierOverride: Double? = null,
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
        "otMultiplierOverride" to otMultiplierOverride?.let(::JsonPrimitive),
    )
}

/**
 * Who is told about the bookings a save keeps ([BookingLeaveNotices.bookingCreated]), a manager's too (1.188.0, point 66):
 * the roster, the operatives catalogue and the job's words ([job] null: a manager's booking that is on no job). Null in
 * [BookingSaveInput.notices] for a save that tells nobody.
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
 * @property decisions the booker's answer per row, keyed by `requestId`, with the bookings it was given for.
 * @property booker the booker as `parseUserDocument` reads them (`bookingBookedByText`; the notices' actor).
 * @property holidays leave rows (`parseHolidayDocument` / `labourHolidayInput`), [roster] the organisation's people.
 * @property day the working-hours state (`StandardDayInput` / `PayrollTimePolicyState`), or null.
 * @property editingGroupId / [keptGroupCount] when a group is being edited: its stored id and how many of its
 *   bookings are kept.
 * @property notListed why a picked person is in no request (they left the people list): one refusal among the results, so
 *   the rulebook's outcome says it (iOS `ScheduleBookingSavePeople.noLongerListedMessage`). Null: everybody is in one.
 * @property savedHere what the page has saved itself before somebody was refused: not planned, asked about or booked again.
 */
data class BookingSaveInput(
    val requests: List<BookingSaveRequest>,
    val existing: List<BookingSaveExisting> = emptyList(),
    val decisions: Map<String, BookingConflictAnswer> = emptyMap(),
    val booker: JsonObject,
    val holidays: List<JsonObject> = emptyList(),
    val roster: List<JsonObject> = emptyList(),
    val day: JsonObject? = null,
    val editingGroupId: String? = null,
    val keptGroupCount: Int = 0,
    val notices: BookingSaveNoticeContext? = null,
    val personContext: JsonObject? = null,
    val people: BookingSavePeople? = null,
    val notListed: String? = null,
    val savedHere: SavedHere? = null,
)

/**
 * The `users` (`parseUserDocument`) and `operatives` (`parseOperativeDocument`) rows a Replace's signed-timesheet
 * question reads the replaced booking's person through ([SignedTimesheetSheets.sheets]), as the screen's live listeners
 * last gave them.
 */
data class BookingSavePeople(val users: List<JsonObject>, val operatives: List<JsonObject>)

/**
 * `secondBookingPrompt`'s input (RULEBOOK 1.137.0, P370) for a one-day save: the save's one request, the stored bookings
 * it plans against (the day before, the day and the day after; the rulebook drops labour bookings itself), its working
 * hours and the jobs the place labels are read from. Null when the save is not exactly one request (the question is
 * asked for one day only).
 */
fun BookingSaveInput.secondBookingPromptInput(places: List<JsonObject>, editingBookingId: String? = null): JsonObject? {
    val request = requests.singleOrNull() ?: return null
    return obj(
        "existing" to kotlinx.serialization.json.JsonArray(existing.map { it.planJson() }),
        "request" to request.planJson(),
        "day" to day,
        "places" to kotlinx.serialization.json.JsonArray(places),
        "editingBookingId" to editingBookingId?.let(::JsonPrimitive),
    )
}

/** A booking's person's timesheets as `bookingDeleteSignedTimesheetWarning` and `bookingReplaceSignedTimesheetQuestion` take them ([SignedTimesheetSheets]). */
fun interface BookedPersonSheets {
    suspend fun sheets(
        organizationId: String,
        booking: EditableBooking,
        users: List<JsonObject>,
        operatives: List<JsonObject>,
        timeZone: String,
    ): List<JsonObject>?
}

/**
 * What follows a Replace that removed bookings, once it has committed, also when it commits after its wait ran out
 * (iOS `BookingReplaceNotices.reopenOvertime`, called directly and from `onLateApply`). [replaced] are the bookings it
 * removed, each with the copy its transaction read (the one the booker was shown if it has none): the app sends
 * "Booking cancelled" and the overtime reopen notice for them ([replaceFollowUps]). The default does nothing.
 */
fun interface BookingReplaceFollowUps {
    suspend fun replaced(session: Session, replaced: List<BookingSaveExisting>)

    companion object {
        val None = BookingReplaceFollowUps { _, _ -> }
    }
}

/** What one request of a save came to (iOS `BookingSaveResult`). */
sealed interface BookingRequestResult {
    /** The server confirmed it. */
    data object Saved : BookingRequestResult

    /**
     * Kept on this phone: queued offline, or a write the server did not confirm in time. [message] is the rulebook's
     * `WRITE_TIMED_OUT_MESSAGE` for a timed-out write; null for a queued one (`bookingSaveOutcome` then says
     * `PENDING_SYNC_MESSAGE`, P188).
     */
    data class Pending(val message: String?) : BookingRequestResult

    /** Not saved. [message] is the rulebook's or the server's; null with [rulesUnavailable] when the rulebook did not answer. */
    data class NotSaved(val message: String?, val rulesUnavailable: Boolean = false) : BookingRequestResult
}

/**
 * The whole save's outcome. Once the save has run it is the rulebook's `bookingSaveOutcome` (RULEBOOK §37, 1.125.0,
 * P187: the kind, title, message, whether the choices clear and whether the screen closes), from each booking's own
 * result and the plan's `everyClashingDayDropped`. iOS: `ScheduleBookingSaveOutcome` until it syncs 1.125.0.
 */
sealed interface BookingSaveOutcome {
    /**
     * The save ran (or the plan had nothing to write): [text] is `bookingSaveOutcome`'s answer. [rulesUnavailable]:
     * nothing was kept, and no refusal had words of its own because the rulebook did not answer, so the screen says "Couldn't
     * load the rules — try again" for the message.
     */
    data class Finished(val text: BookingSaveOutcomeText, val rulesUnavailable: Boolean = false) : BookingSaveOutcome

    /** The plan cannot book yet: a row has no decision or someone is blocked ([plan] says which). Nothing written. */
    data class NotReady(val plan: BookingSavePlan) : BookingSaveOutcome

    /** No rulebook answer before anything was written: "Couldn't load the rules — try again". */
    data object RulesUnavailable : BookingSaveOutcome

    /**
     * The save ran but the rulebook gave no words for its outcome: the screen says "Couldn't load the rules — try
     * again" and keeps the choices (a second Confirm finds what was saved already booked, so nothing is booked twice).
     */
    data object Unworded : BookingSaveOutcome

    /** Whether the screen's choices are cleared: the rulebook's for a finished save; kept when nothing ran. */
    val clearsSelection: Boolean
        get() = (this as? Finished)?.text?.clearsSelection ?: false

    /** Whether closing the outcome closes the screen: the rulebook's for a finished save; never when nothing ran. */
    val closesScreen: Boolean
        get() = (this as? Finished)?.text?.closesScreen ?: false

    /** The rulebook's kind of a finished save (`BookingSaveOutcomeText.CONFIRMED` …), else null. */
    val kind: String?
        get() = (this as? Finished)?.text?.kind

    /**
     * Whether something asked for may not be saved: a refusal of all or part of it, a plan that could not book yet, or
     * no rulebook answer. A page the person has left cannot show it, so the app says "Change not saved" ([LateRefusals]).
     */
    val leavesSomethingUnsaved: Boolean
        get() = when (this) {
            is Finished -> text.kind == BookingSaveOutcomeText.NOT_SAVED || text.kind == BookingSaveOutcomeText.SAVED_WITH_PROBLEM
            is NotReady, RulesUnavailable, Unworded -> true
        }
}

/**
 * `bookingSaveOutcome` (1.125.0, P187) for [results], in the order they ran, with the plan's [everyClashingDayDropped]
 * (false where there is no plan, as for a firm booking): saved, queued (Pending sync, with the timed-out words when the
 * server did not answer) or refused with its own words, each under its own of [labels] ([bookingSaveLabels]; in the same order).
 * No words: [BookingSaveOutcome.Unworded] when something ran, else [BookingSaveOutcome.RulesUnavailable]. Used by [BookingSaver]
 * and [SubcontractorBookingSaver]; iOS `ScheduleBookingSaveOutcome.decide` until it syncs 1.125.0.
 */
internal suspend fun bookingSaveOutcomeOf(
    engine: RulebookEngine,
    results: Collection<BookingRequestResult>,
    everyClashingDayDropped: Boolean,
    labels: List<String?> = emptyList(),
): BookingSaveOutcome {
    val inputs = results.mapIndexed { at, r ->
        val label = labels.getOrNull(at)
        when (r) {
            BookingRequestResult.Saved -> BookingSaveResultInput(BookingSaveResultStatus.SAVED, label = label)
            is BookingRequestResult.Pending -> BookingSaveResultInput(BookingSaveResultStatus.QUEUED, r.message, label)
            is BookingRequestResult.NotSaved -> BookingSaveResultInput(BookingSaveResultStatus.REFUSED, r.message, label)
        }
    }
    val text = engine.bookingSaveOutcome(inputs, everyClashingDayDropped)?.value
        ?: return if (results.isEmpty()) BookingSaveOutcome.RulesUnavailable else BookingSaveOutcome.Unworded
    // Nothing was kept and no refusal has words of its own, because the rulebook did not answer: the screen says so rather than
    // a generic "could not be saved". Otherwise its words stay, as they say who was refused and who is saved.
    val refused = results.filterIsInstance<BookingRequestResult.NotSaved>()
    val noRules = refused.size == results.size && refused.all { it.message.isNullOrBlank() } && refused.any { it.rulesUnavailable }
    return BookingSaveOutcome.Finished(text, rulesUnavailable = noRules)
}

/**
 * `bookingSaveOutcome`'s `label` for each booking of one [press] (RULEBOOK §37, 1.200.0): whose it is as the screen names it, with
 * several days also the day ("Ann Admin — Mon 17 Nov", its words `timesheetChangeDayLabel`'s). None when the press is not for
 * [several]; none at all when the rulebook has no words for a day, as a name alone would say the wrong thing of that person.
 */
internal suspend fun RulebookEngine.bookingSaveLabels(press: List<AskedBooking>, several: Boolean = press.size > 1): Map<AskedBooking, String> {
    if (!several) return emptyMap()
    val days = press.map { it.dayKey }.distinct()
    val words = if (days.size < 2) emptyMap() else days.associateWith { timesheetChangeDayLabel(it) ?: return emptyMap() }
    return press.distinct()
        .associateWith { asked -> listOfNotNull(asked.who?.trim(), words[asked.dayKey]).filter { it.isNotEmpty() }.joinToString(" — ") }
        .filterValues { it.isNotEmpty() }
}

/** What a booking screen asks of [BookingSaver] (a fake in the screens' tests). */
interface BookingSaving {
    /** `bookingSavePlan` for [input]. Null: no answer. */
    suspend fun plan(input: BookingSaveInput, timeZone: String, newGroupId: String? = null): BookingSavePlan?

    /** A stored booking as the plan reads it. Null: no answer; a null value: the reader rejects it. */
    suspend fun existing(collection: String, id: String, stored: JsonObject, mayDelete: Boolean, timeZone: String): Answered<BookingSaveExisting>?

    /** [existing] for each of [bookings], in order. Null when any had no answer: never a list with a gap. */
    suspend fun existingEach(bookings: List<ExistingCandidate>, timeZone: String): List<Answered<BookingSaveExisting>>? =
        bookings.map { existing(it.collection, it.id, it.stored, it.mayDelete, timeZone) ?: return null }

    /**
     * Ends when the saves already on their way have written every booking of theirs. A page asks it before it reads the
     * stored bookings it saves on: what an earlier save has still to write is not among them yet, and would be booked twice.
     * Answers the ids of what they have just kept: the page's own list hears of a booking a moment after it is written, so the
     * page reads its list once it holds them ([holding]).
     */
    suspend fun waitForEarlierSaves(session: Session): Set<String> = emptySet()

    /**
     * Saves what [read] answers, once the saves before it have ended. [read] is asked inside this save's own turn, with the ids
     * the saves before have just kept, so no other save writes between its reading of the stored bookings and this save. It
     * must not ask for another save, nor [waitForEarlierSaves]. Null from it: nothing is saved ([BookingSaveOutcome.RulesUnavailable]).
     */
    suspend fun save(session: Session, read: suspend (kept: Set<String>) -> BookingSaveInput?): BookingSaveReport
}

/** Saves [input] as it is, once the saves before it have ended. */
suspend fun BookingSaving.save(session: Session, input: BookingSaveInput): BookingSaveReport = save(session) { input }

/** A save's outcome, each request's own result, and the "You've Been Booked" notices sent after it (null: none). */
data class BookingSaveReport(
    val outcome: BookingSaveOutcome,
    val results: Map<String, BookingRequestResult> = emptyMap(),
    val notices: Job? = null,
    /** The account that asked for the save is not the one signed in as it ends: nobody is there to tell. */
    val accountChanged: Boolean = false,
    /** What the page has saved itself so far, for its next press when somebody was refused. Null: nothing. */
    val savedHere: SavedHere? = null,
    /** The bookings known not to be saved, for the app to name them once the page has been left ([lateReason]). */
    val notSaved: List<AskedBooking> = emptyList(),
)

/** One booking a save was asked for: [who] (a person or a firm) and its day; [label]: as the save's outcome names it ([bookingSaveLabels]). */
data class AskedBooking(val who: String?, val dayKey: String, val label: String? = null)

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
 *   (`bookingReplaceWrites`), or nothing when `onlineReplaceDecision` refuses it (one of them was removed or changed on
 *   another device); in day order, and a booking already replaced on an earlier day is not replaced again (an overnight
 *   booking: iOS `alreadyReplaced`); a day whose bookings were all replaced already is a plain create.
 * - **Offline**: `offlineAvailability('booking.create')` (and `'booking.replace'` when the plan replaces) decide before
 *   anything is written; then each create is queued (`BookingSavePayload.create`, the outbox's `booking.create`) and
 *   each Replace as one item with each replaced booking's `bookingDeleteFingerprint`. Online, a Replace of a booking
 *   with a change still in the queue is queued too, so it never overtakes it.
 * - **Notices**: one "You've Been Booked" save per call for the bookings it kept (saved, Pending sync or
 *   queued), every kept day of a person in that person's one notice ([BookingCreatedNotices]); launched in [scope]
 *   after the outcome is known, as iOS sends them on their own task. A refused booking tells nobody.
 *
 * Dates go to the rulebook in the session's organisation zone ([Session.timeZone]), never the phone's.
 *
 * - **One save at a time** in the whole app: a page can be left, and another booking confirmed, while its save goes on.
 *   The next save waits for it and is told what it kept, and its page waits [KEPT_HEARD_WITHIN_MS] at most for its own list
 *   to hold that ([holding]), so its plan sees what the first has written (the iPhone puts all of a save's bookings in its
 *   store before the first wait, `BookingStore.swift` :611). A list slower than that can still miss the last ones.
 *
 * - **The rest** (RULEBOOK §37, 1.199.0): a page stays open after somebody was refused. What it has saved itself
 *   ([BookingSaveInput.savedHere]) is left out of the next plan and save while it is the same booking (`isSameBookingRequest`),
 *   with the booking made of it, which blocks nobody then ([rest]). A changed one is planned and asked about as any other. The
 *   press is still for everybody it names, so one person left over is asked about as one of several ([planned]).
 *
 * - **Words** (1.125.0): the outcome is `bookingSaveOutcome`, each result with whose booking it is ([bookingSaveLabels], 1.200.0), so
 *   its message names who was refused and who is saved; a refusal's words are the rulebook's
 *   (`BOOKING_REPLACE_*_MESSAGE`, `BOOKING_ORGANIZATION_CHANGED_MESSAGE`, `BOOKING_PERSON_UNRESOLVED_MESSAGE`), read
 *   before anything is written.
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
    /** Reads the replaced bookings' people's timesheets for the question before a Replace; null: nothing is asked. */
    private val signedSheets: BookedPersonSheets? = null,
    /** Asks the person ([ReplaceQuestions.ask]); true: replace anyway. */
    private val askReplace: suspend (ReplaceSignedQuestion) -> Boolean = { false },
    private val replaceFollowUps: BookingReplaceFollowUps = BookingReplaceFollowUps.None,
    /** The organisation open now (iOS `resolvedOrganizationIdForOfflineWrites`); null when not known. */
    private val openOrganizationId: () -> String? = { null },
    private val now: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString().uppercase() },
    /**
     * Told when a create the server had not answered in time is refused afterwards (iOS
     * `SDKPendingWrites.lateRefusalNotification`, the app-wide "Change not saved" alert: `LATE_REFUSAL_TITLE` /
     * `LATE_REFUSAL_MESSAGE`). The booking already showed as Pending sync; nothing else is undone here. Given whose booking it
     * is and its day ([LateBookingRefusals]).
     */
    private val lateRefusal: (session: Session, personName: String?, dayKey: String) -> Unit = { _, _, _ -> },
    /** The account signed in now: a save stops before its next booking when that is not the one it was made by. Null: not checked. */
    private val signedInUid: (() -> String?)? = null,
    /** Who may write what, as this phone's lists stand now: asked again when the server refuses a Replace. Null: cannot be asked. */
    private val accessNow: suspend (Session) -> ReplayBookingAccess? = { null },
) : BookingSaving {
    private val json = Json { encodeDefaults = true }

    /** Held for the whole of a save, so two saves never run together. */
    private val oneSave = Mutex()

    /** What the saves of the last [JUST_KEPT_MS] have kept: each booking's id, its organisation and when. Used only inside [oneSave]. */
    private val kept = LinkedHashMap<String, Pair<String, Long>>()

    /** Bookings the server refused after their wait ran out: they are not saved after all, so the next press books them ([rest]). */
    private val refusedLate = ConcurrentHashMap.newKeySet<String>()

    private fun justKept(session: Session): Set<String> {
        val at = now()
        kept.values.removeAll { (_, keptAt) -> at - keptAt !in 0..JUST_KEPT_MS }
        return kept.filterValues { (organizationId, _) -> organizationId == session.organizationId }.keys
    }

    override suspend fun waitForEarlierSaves(session: Session): Set<String> = oneSave.withLock { justKept(session) }

    /** `bookingSavePlan` for [input] (the rows, blocks and Book button of "Check these days"). Null: no answer. */
    override suspend fun plan(input: BookingSaveInput, timeZone: String, newGroupId: String?): BookingSavePlan? =
        planned(input, timeZone, newGroupId)?.plan

    /** What is left of a press ([rest]) and its [plan]; [done]: what its page has saved of it before. */
    private data class Planned(val input: BookingSaveInput, val plan: BookingSavePlan, val done: List<BookingSaveRequest>)

    /**
     * The [rest] of [asked], and its plan. Who is booked that day already is asked for everybody [asked] names, not for the rest
     * alone: `multiPersonBookingBlocks` leaves a press for one person be, and this is none (§5). Nothing is asked about whom the
     * page has saved, whatever else they have been booked for since (§37). Null: no answer.
     */
    private suspend fun planned(asked: BookingSaveInput, timeZone: String, newGroupId: String?): Planned? {
        val (input, done) = rest(asked) ?: return null
        val plan = engine.bookingSavePlan(planInput(input, timeZone, newGroupId), input.decisions) ?: return null
        if (done.isEmpty()) return Planned(input, plan, done)
        val everybody = engine.bookingSavePlan(planInput(asked.copy(existing = input.existing), timeZone, newGroupId), asked.decisions) ?: return null
        val blocks = everybody.blocks.mapNotNull { block ->
            val days = block.dayKeys.filter { day -> done.none { it.personId == block.personKey && it.dayKey == day } }
            block.copy(dayKeys = days).takeIf { days.isNotEmpty() }
        }
        return Planned(input, plan.copy(canBook = plan.canBook && blocks.isEmpty(), blocks = blocks), done)
    }

    /**
     * [input] without what its page has saved itself, and what that is: each request that is still the same booking, and the
     * booking made of it as long as it is stored as it was saved. The same people pressed again stay in their group (§5). Null: no
     * answer.
     */
    private suspend fun rest(input: BookingSaveInput): Pair<BookingSaveInput, List<BookingSaveRequest>>? {
        val here = input.savedHere ?: return input to emptyList()
        val saved = here.bookings
            .filter { it.documentId !in refusedLate && (it.queuedAs == null || !outbox.leftUnsent(it.queuedAs)) }
            .groupBy { it.request.requestId }
        val done = LinkedHashMap<String, SavedHere.Booking>()
        for (request in input.requests) for (booking in saved[request.requestId].orEmpty()) {
            if (engine.isSameBookingRequest(booking.request.planJson(), request.planJson()) ?: return null) done[request.requestId] = booking
        }
        if (done.isEmpty()) return input to emptyList()
        val made = done.values.associate { refKey(it.request.collection, it.documentId) to it.request }
        val group = here.groupId?.takeIf { input.askedFor() == here.people }
        return input.copy(
            requests = input.requests.filter { it.requestId !in done },
            // Moved or changed since by somebody else, it is a booking like any other (compared as the plan compares them).
            existing = input.existing.filterNot { row ->
                val request = made[refKey(row.collection, row.id)] ?: return@filterNot false
                engine.isSameBookingRequest(request.planJson(), row.copy(personId = request.personId).planJson()) ?: return null
            },
            editingGroupId = group ?: input.editingGroupId,
            keptGroupCount = if (group == null) input.keptGroupCount else done.size,
        ) to done.values.map { it.request }
    }

    /**
     * A stored booking as the plan reads it, through its document reader (`parseBookingDocument` /
     * `parseManagerSiteBookingDocument`) and its day in the organisation zone. Null when the rulebook did not answer
     * (the screen then says "Couldn't load the rules — try again"); a null value when the reader rejects the document
     * (it is not a booking the plan can read, so it is left out, as every list leaves it out).
     */
    override suspend fun existing(collection: String, id: String, stored: JsonObject, mayDelete: Boolean, timeZone: String): Answered<BookingSaveExisting>? =
        existingEach(listOf(ExistingCandidate(collection, id, stored, mayDelete)), timeZone)?.single()

    /** Every booking read and given its organisation day in one trip each, not one booking at a time (known issue #1720). */
    override suspend fun existingEach(bookings: List<ExistingCandidate>, timeZone: String): List<Answered<BookingSaveExisting>>? {
        val rows = HashMap<Int, JsonObject>()
        for (collection in listOf(BookingCollection.LABOUR, BookingCollection.MANAGER_SCHEDULE)) {
            val asked = bookings.indices.filter { bookings[it].collection == collection }
            val read = engine.parseBookingsInPlace(asked.map { StoredDocument(bookings[it].id, bookings[it].stored) }, manager = collection == BookingCollection.MANAGER_SCHEDULE, timeZone) ?: return null
            asked.forEachIndexed { n, at -> read[n]?.let { rows[at] = it } }
        }
        val dated = rows.keys.sorted().mapNotNull { at -> rows.getValue(at).number("dateMs")?.let { at to it.toLong() } }
        val days = engine.dayKeysInOrganizationZone(dated.map { (_, ms) -> DailyOverviewInput.iso(ms) }, timeZone) ?: return null
        val dayOf = dated.map { it.first }.zip(days).toMap()
        return bookings.mapIndexed { at, booking -> Answered(dayOf[at]?.let { existingOf(booking, rows.getValue(at), it) }) }
    }

    /** [booking] as the plan takes it, from the reader's [row] and its [dayKey]. Null (left out): it is nobody's. */
    private fun existingOf(booking: ExistingCandidate, row: JsonObject, dayKey: String): BookingSaveExisting? {
        val labour = booking.collection == BookingCollection.LABOUR
        return BookingSaveExisting(
            id = booking.id,
            collection = booking.collection,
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
            mayDelete = booking.mayDelete,
            stored = booking.stored,
            otMultiplierOverride = row.number("otMultiplierOverride"),
        )
    }

    /** Saves what [read] answers for [session] (see the class comment), once the saves before it have ended. */
    override suspend fun save(session: Session, read: suspend (kept: Set<String>) -> BookingSaveInput?): BookingSaveReport = oneSave.withLock {
        val input = read(justKept(session))
        val report = input?.let { saveNow(session, it) } ?: BookingSaveReport(BookingSaveOutcome.RulesUnavailable)
        val notSaved = input?.notSavedIn(report).orEmpty()
        val labels = if (notSaved.isEmpty()) emptyMap() else input?.labels().orEmpty()
        report.copy(accountChanged = accountChanged(session), notSaved = notSaved.map { it.copy(label = labels[it]) })
    }

    /** [bookingSaveLabels] for everybody the press names, also whom the page has saved before, and with somebody who left the list. */
    private suspend fun BookingSaveInput.labels(): Map<AskedBooking, String> =
        engine.bookingSaveLabels(requests.map { it.asked() }, several = requests.size > 1 || notListed != null)

    private fun BookingSaveRequest.asked() = AskedBooking(personName, dayKey)

    /**
     * The refused ones; when it ended before any was written, the one it was asked for (of several, some may be booked already,
     * and with somebody [BookingSaveInput.notListed] the words are about them).
     */
    private fun BookingSaveInput.notSavedIn(report: BookingSaveReport): List<AskedBooking> = when {
        report.results.isEmpty() -> listOfNotNull(requests.singleOrNull().takeIf { notListed == null })
        else -> requests.filter { report.results[it.requestId] is BookingRequestResult.NotSaved }
    }.map { it.asked() }

    private suspend fun saveNow(session: Session, asked: BookingSaveInput): BookingSaveReport {
        val zone = session.timeZone
        val press = planned(asked, zone, newId()) ?: return BookingSaveReport(BookingSaveOutcome.RulesUnavailable)
        val (input, plan) = press
        if (plan.unresolvedRequestIds.isNotEmpty() || plan.blocks.isNotEmpty()) return BookingSaveReport(BookingSaveOutcome.NotReady(plan))
        // Nothing to write (every request repeats a booking, or every clashing day was dropped): the rulebook words it.
        val notListed = listOfNotNull(input.notListed?.let { BookingRequestResult.NotSaved(it) })
        if (!plan.canBook) return BookingSaveReport(outcome(asked, press, others = notListed), savedHere = asked.savedHere)
        val words = engine.bookingRefusalWords() ?: return BookingSaveReport(BookingSaveOutcome.RulesUnavailable)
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
            // Nothing written: the one refusal is `OFFLINE_ONLINE_ONLY_MESSAGE`, worded as any refused save.
            return BookingSaveReport(outcome(asked, press, others = listOf(BookingRequestResult.NotSaved(message))))
        }

        // Asked before anything is written; "Cancel" saves nothing at all.
        val question = (signedQuestion(session, input, plan) ?: return BookingSaveReport(BookingSaveOutcome.RulesUnavailable)).value
        // The sheets are read from the server first: whoever is here by now is not asked about a booking that is not theirs.
        if (question != null) sessionLeft(session, words)?.let { return BookingSaveReport(outcome(asked, press, others = listOf(it))) }
        if (question != null && !askReplace(question)) {
            return BookingSaveReport(outcome(asked, press, others = listOf(BookingRequestResult.NotSaved(question.nothingSavedMessage))))
        }

        // The waits count from here, never the time the question was on screen.
        val startedAt = now()
        // Every document is built before anything is written: a missing rule answer stops the save with nothing written.
        val createdAtMs = now()
        val documents = LinkedHashMap<String, Built>()
        val ordered = plan.createRequestIds + plan.replace.sortedBy { byId[it.requestId]?.dayKey.orEmpty() }.map { it.requestId }
        val filed = filedPersonIds(ordered.mapNotNull { byId[it] }, input.personContext)
        for (requestId in ordered) {
            val request = byId[requestId] ?: return BookingSaveReport(BookingSaveOutcome.RulesUnavailable)
            documents[requestId] = when (val built = build(session, request, plan, createdAtMs, filed.getValue(requestId), words)) {
                is Build.Ready -> built.built
                Build.NoAnswer -> return BookingSaveReport(BookingSaveOutcome.RulesUnavailable)
                is Build.Refused -> Built(request, null, built.message)
            }
        }

        val timings = engine.bookingWriteTimings() ?: return BookingSaveReport(BookingSaveOutcome.RulesUnavailable)
        val run = SaveRun(WaitBudget(timings.bookingFirstWaitSeconds, startedAt), timings.ackSeconds, words) { late ->
            // As every late notice: only while the account that booked is the one signed in.
            if (!accountChanged(session)) tellBooked(session, input, mapOf(late.request.requestId to BookingRequestResult.Saved), byId, documents)
        }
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
            val result = when {
                built.document == null -> BookingRequestResult.NotSaved(built.refusal)
                else -> sessionLeft(session, words) ?: replace(session, built, refs, existingByRef, replaceQueueable, run)
            }
            results[entry.requestId] = result
            if (result !is BookingRequestResult.NotSaved) refs.forEach { alreadyReplaced += refKey(it.collection, it.bookingId) }
        }
        for (requestId in plan.createRequestIds + laterCreates) {
            val built = documents.getValue(requestId)
            results[requestId] = when {
                built.document == null -> BookingRequestResult.NotSaved(built.refusal)
                else -> sessionLeft(session, words) ?: create(session, built, run.wait, createQueueable)
            }
        }

        // For the next save's page: what its list should hold by the time it is read, and no longer what a Replace took away.
        val keptAt = now()
        for ((requestId, result) in results) {
            if (result !is BookingRequestResult.NotSaved) documents.getValue(requestId).document?.let { kept[it.documentId] = session.organizationId to keptAt }
        }
        kept.keys.removeAll { id -> BOOKING_COLLECTIONS.any { refKey(it, id) in alreadyReplaced } }

        val savedNow = results.filterValues { it !is BookingRequestResult.NotSaved }.keys
            .mapNotNull { id -> documents.getValue(id).let { built -> built.document?.let { SavedHere.Booking(built.request, it.documentId, built.queuedAs) } } }
        return BookingSaveReport(
            outcome(asked, press, results, notListed), results, tellBooked(session, input, results, byId, documents),
            savedHere = asked.savedHereWith(savedNow, plan.bookingGroupId),
        )
    }

    /**
     * `bookingSaveOutcome` for this [press] of [asked]: its own [results] by request, and [others] that are about nobody in
     * particular. With a refusal among them, also what the page had saved before, as saved: the words are then true of everybody
     * picked, and name the last one left over. Words only: nothing is counted, told or grouped by it.
     */
    private suspend fun outcome(
        asked: BookingSaveInput, press: Planned, results: Map<String, BookingRequestResult> = emptyMap(), others: List<BookingRequestResult> = emptyList(),
    ): BookingSaveOutcome {
        val refused = (results.values + others).any { it is BookingRequestResult.NotSaved }
        val before = if (refused) press.done.associate { it.requestId to BookingRequestResult.Saved } else emptyMap()
        val said = before + results
        val labels = if (said.isEmpty()) emptyMap() else asked.labels()
        val byId = asked.requests.associateBy { it.requestId }
        return bookingSaveOutcomeOf(engine, said.values + others, press.plan.everyClashingDayDropped, said.keys.map { labels[byId.getValue(it).asked()] })
    }

    // MARK: - Build

    private class Built(val request: BookingSaveRequest, val document: CreateDocument?, val refusal: String? = null) {
        /** The queued change it waits in, once it is kept on this phone ([SavedHere.Booking.queuedAs]). */
        var queuedAs: String? = null
    }

    private sealed interface Build {
        data class Ready(val built: Built) : Build
        data class Refused(val message: String?) : Build
        data object NoAnswer : Build
    }

    /** One save's shared state: its waits, the online Replace's bound, the refusals' words and who is told of a Replace saved [tellLate]. */
    private class SaveRun(val wait: WaitBudget, val ackSeconds: Double, val words: BookingRefusalWords, val tellLate: (Built) -> Unit)

    /**
     * The id each of [requests] is filed under, by its request id (RULEBOOK 1.101.0 §11, iOS `BookingPersonFiling.forCreate`): a labour booking's is
     * `bookingPersonIdForWrite` with the screen's [context], every person asked about once and all together; the request's own id when there is no
     * context or no answer, as iOS. A manager schedule booking keeps its user id.
     */
    private suspend fun filedPersonIds(requests: List<BookingSaveRequest>, context: JsonObject?): Map<String, String> {
        val asked = if (context == null) emptyList() else requests.filter { it.collection == BookingCollection.LABOUR && it.personId.isNotBlank() }.map { it.personId }.distinct()
        val filed = if (context == null) emptyMap() else asked.zip(engine.bookingPersonIdsForWrite(context, asked)).toMap()
        return requests.associate { request ->
            request.requestId to (filed[request.personId].takeIf { request.collection == BookingCollection.LABOUR }?.trim()?.takeIf { it.isNotEmpty() } ?: request.personId)
        }
    }

    private suspend fun build(
        session: Session,
        request: BookingSaveRequest,
        plan: BookingSavePlan,
        createdAtMs: Long,
        personId: String,
        words: BookingRefusalWords,
    ): Build {
        // `BOOKING_PERSON_UNRESOLVED_MESSAGE` (iOS `BookingPersonResolution.refusal`): no person to file it under,
        // nothing written or queued.
        if (personId.isBlank()) return Build.Refused(words.personUnresolved)
        val dateMs = engine.organizationDayStartMs(request.dayKey, session.timeZone) ?: return Build.NoAnswer
        val id = newId()
        val answer = when (request.collection) {
            BookingCollection.LABOUR -> engine.bookingCreateDocument(obj(
                "id" to JsonPrimitive(id),
                "operativeId" to JsonPrimitive(personId),
                "projectId" to request.locationId?.let(::JsonPrimitive),
                "dateMs" to JsonPrimitive(dateMs),
                "timeSlot" to JsonPrimitive(request.timeSlot),
                "status" to JsonPrimitive(NEW_BOOKING_STATUS),
                "bookedBy" to JsonPrimitive(plan.bookedBy),
                // RULEBOOK §1 1.138.0: the signed-in account that booked it, beside the name (the builder writes it).
                "bookedByUserId" to JsonPrimitive(session.uid),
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
                "userId" to JsonPrimitive(personId),
                "bookedByUserId" to JsonPrimitive(session.uid),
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

    /** The account that asked for the save is no longer the one signed in: nothing more is written or queued in its name. */
    private fun accountChanged(session: Session): Boolean = signedInUid != null && signedInUid.invoke() != session.uid

    /** Why nothing more is asked or written: the person signed out, or opened another company. Null: neither. */
    private fun sessionLeft(session: Session, words: BookingRefusalWords): BookingRequestResult? = when {
        accountChanged(session) -> BookingRequestResult.NotSaved(null)
        organizationChanged(session) -> BookingRequestResult.NotSaved(words.organizationChanged)
        else -> null
    }

    /** iOS `BookingStore.organizationChanged`: the save's organisation and the open one, trimmed, both known and different. */
    private fun organizationChanged(session: Session): Boolean {
        val open = openOrganizationId()?.trim().orEmpty()
        val captured = session.organizationId.trim()
        return open.isNotEmpty() && captured.isNotEmpty() && open != captured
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
            // A refusal heard after the wait ran out: the app-wide "Change not saved" alert (iOS `lateRefusal`).
            onSettledAfterTimeout = { error ->
                if (error != null) {
                    refusedLate += document.documentId
                    lateRefusal(session, built.request.personName, built.request.dayKey)
                }
            },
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
        return enqueued(outbox.enqueueBookingSave(entry)).also { built.queuedAs = entry.id }
    }

    // MARK: - Replace

    /** A replaced booking as the booker was shown it, with its `bookingDeleteFingerprint` (iOS `BookingReplaceTarget`). */
    private class Target(val row: BookingSaveExisting, val fingerprint: String)

    private sealed interface Targets {
        data class Ready(val targets: List<Target>) : Targets
        data class Stop(val result: BookingRequestResult) : Targets
    }

    /** iOS `BookingReplaceTarget.resolve`: each replaced booking from what the phone holds, with its fingerprint. */
    private suspend fun targets(session: Session, refs: List<BookingRef>, existing: Map<String, BookingSaveExisting>, words: BookingRefusalWords): Targets =
        Targets.Ready(refs.map { ref ->
            val row = existing[refKey(ref.collection, ref.bookingId)]
            val stored = row?.stored ?: return Targets.Stop(BookingRequestResult.NotSaved(words.replaceNotShown))
            val withCollection = JsonObject(stored + ("collection" to JsonPrimitive(ref.collection)))
            val fingerprint = engine.bookingDeleteFingerprint(withCollection, session.timeZone)
                ?: return Targets.Stop(BookingRequestResult.NotSaved(null, rulesUnavailable = true))
            Target(row, fingerprint)
        })

    private suspend fun replace(
        session: Session,
        built: Built,
        refs: List<BookingRef>,
        existing: Map<String, BookingSaveExisting>,
        queueable: Boolean,
        run: SaveRun,
    ): BookingRequestResult {
        val targets = when (val t = targets(session, refs, existing, run.words)) {
            is Targets.Ready -> t.targets
            is Targets.Stop -> return t.result
        }
        val waiting = refs.any { outbox.hasUnsentBookingChange(session.uid, session.organizationId, it.collection, it.bookingId) }
        if (!online.value || waiting) {
            return queueReplace(session, built, targets, queueable)
        }
        return replaceOnline(session, built, targets, run)
    }

    /**
     * The online Replace (web `runBookingReplaceTransaction`, iOS `FirebaseBackend.createBookingReplacing` /
     * `runReplaceTransaction`): one transaction that first reads the new booking, each replaced booking and their
     * tombstones, then does what `onlineReplaceDecision` (RULEBOOK §5 "Online", 1.168.0, P712) answers for the copies the
     * booker saw. `apply` creates the new booking and deletes every replaced one, each with its tombstone
     * (`bookingReplaceWrites`). `alreadySaved` writes nothing and finishes as saved: Firestore runs a transaction again
     * when its answer was lost, and the new booking is then there and the replaced ones gone. Anything else writes
     * nothing and gives the rule's words. (A Replace queued offline goes by its own rule, in [BookingReplay].)
     *
     * A server refusal is read by `offlineReplaceRefusalDecision`: not-found or permission-denied reads and decides once
     * more, as the queue does. It waits at most `WRITE_TIMINGS.ackSeconds` (iOS `FirestoreWriteAck.defaultTimeoutSeconds`);
     * a transaction is never queued, so one that has not answered by then is "not confirmed", and if it commits later
     * its follow-ups still run (iOS `onLateApply`) and the person booked is told then: the save itself told nobody, and saving
     * it again is a repeat, which tells nobody either.
     */
    private suspend fun replaceOnline(session: Session, built: Built, targets: List<Target>, run: SaveRun): BookingRequestResult {
        val document = built.document!!
        val newRef = BookingRef(built.request.collection, document.documentId)
        val answer = engine.bookingReplaceWrites(
            session.organizationId, newRef, targets.map { BookingRef(it.row.collection, it.row.id) }, session.uid,
        ) ?: return BookingRequestResult.NotSaved(null, rulesUnavailable = true)
        val words = run.words
        val writes = answer.value ?: return BookingRequestResult.NotSaved(words.replaceNotSaved)
        val newTombstone = (engine.bookingTombstonePath(session.organizationId, newRef.bookingId)
            ?: return BookingRequestResult.NotSaved(null, rulesUnavailable = true)).value
            ?: return BookingRequestResult.NotSaved(words.replaceNotSaved)
        val shown = targets.associate { refKey(it.row.collection, it.row.id) to it.fingerprint }
        val transaction = scope.async {
            // The bookings as the last run that wrote had read them: a run that finds them saved already reads none.
            var replaced: List<OnlineReplaceTarget>? = null
            var outcome: ReplaceOnline = ReplaceOnline.Done(TransactionResult.RulesUnavailable)
            for (attempt in 1..2) {
                val result = writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) {
                    val exists = read(writes.bookingPath) != null
                    val tombstoned = read(newTombstone) != null
                    val rows = writes.deletes.map { d ->
                        OnlineReplaceTarget(
                            d.collection, d.bookingId, shown[refKey(d.collection, d.bookingId)], read(d.path), read(d.tombstonePath) != null,
                        )
                    }
                    val decision = engine.onlineReplaceDecision(newRef, exists, tombstoned, rows, session.timeZone) ?: noAnswer()
                    if (decision.decision == OnlineReplaceDecision.APPLY) {
                        createDocument(writes.bookingPath, document)
                        writes.deletes.forEach { d ->
                            delete(d.path)
                            create(d.tombstonePath, d.tombstone, withMetadata = false, serverTimeFields = listOf(BookingReplay.TOMBSTONE_DELETED_AT))
                        }
                        replaced = rows
                    }
                    ReplaceCommit(decision, replaced.orEmpty())
                }
                if (result is TransactionResult.Failed) {
                    val refusal = engine.offlineReplaceRefusalDecision(result.code)
                    val readAgain = refusal == OfflineRefusalDecision.ALREADY_GONE || refusal == OfflineRefusalDecision.REFUSE_PERMISSION
                    if (readAgain && attempt < 2) continue
                    outcome = ReplaceOnline.Refused(refusal, result)
                    break
                }
                outcome = ReplaceOnline.Done(result)
                break
            }
            outcome
        }
        val result = withTimeoutOrNull((run.ackSeconds * 1000).toLong()) { transaction.await() }
        if (result == null) {
            scope.launch {
                val late = transaction.await()
                followUps(session, targets, late)
                if (late.saved() != null) run.tellLate(built)
            }
            return notReplaced(session, built, code = null)
        }
        followUps(session, targets, result)
        return when (result) {
            is ReplaceOnline.Done -> when (val r = result.result) {
                is TransactionResult.Committed ->
                    if (r.value.saved) BookingRequestResult.Saved
                    else BookingRequestResult.NotSaved(r.value.decision.message ?: words.replaceNotSaved)
                TransactionResult.RulesUnavailable -> BookingRequestResult.NotSaved(null, rulesUnavailable = true)
                TransactionResult.NotAllowed -> BookingRequestResult.NotSaved(null)
                is TransactionResult.Failed -> notReplaced(session, built, r.code)
            }
            // Read again and refused again: "refused" for permission-denied, "already gone" for not-found, else "not confirmed" (never queued).
            is ReplaceOnline.Refused ->
                if (result.refusal == null) BookingRequestResult.NotSaved(null, rulesUnavailable = true) else notReplaced(session, built, result.failure.code)
        }
    }

    /**
     * A Replace the server refused, or did not answer ([code] null), in the words of `onlineReplaceFailureMessage` (1.187.0). For a
     * refusal `canWriteBooking` is asked again for the booking being saved, with the jobs and managers as this phone holds them
     * now (web `mayStillWrite`): somebody who no longer manages the job is told that.
     */
    private suspend fun notReplaced(session: Session, built: Built, code: String?): BookingRequestResult {
        val refused = code != null && engine.offlineReplaceRefusalDecision(code) == OfflineRefusalDecision.REFUSE_PERMISSION
        val access = if (refused) accessNow(session) else null
        val mayWrite = access?.let { mayWrite(it, built.request.collection, built.document!!.set) }
        val changesBookings = if (mayWrite == null) null else engine.isStaffAccount(access.viewer["role"])
        // No answer to either: the plain refusal, as web's `replaceNotSavedMessage`.
        val message = engine.onlineReplaceFailureMessage(code, mayWrite.takeIf { changesBookings != null }, changesBookings)
        return BookingRequestResult.NotSaved(message, rulesUnavailable = message == null)
    }

    /** `canWriteBooking` for [booking] as it was to be stored; a job that is not on this phone (any more) is nobody's but an admin's. Null: no answer. */
    private suspend fun mayWrite(access: ReplayBookingAccess, collection: String, booking: JsonObject): Boolean? {
        val ref = bookingPermissionRef(collection, booking)
        val jobId = (engine.bookingJobId(ref) ?: return null).value?.takeIf { it.isNotBlank() }
        val job = jobId?.let { (engine.jobOfBooking(booking, it, access.jobs, access.twinSmallWorks) ?: return null).value }
        return engine.canWriteBooking(access.viewer, ref, job, access.managers)
    }

    /** What the online Replace's transaction (and its one retry) came to. */
    private sealed interface ReplaceOnline {
        data class Done(val result: TransactionResult<ReplaceCommit>) : ReplaceOnline
        data class Refused(val refusal: String?, val failure: TransactionResult.Failed) : ReplaceOnline
    }

    /** The Replace transaction's decision, and the replaced bookings as the run that wrote read them (the server's copies). */
    private data class ReplaceCommit(val decision: OnlineReplaceResult, val replaced: List<OnlineReplaceTarget>) {
        /** Saved by this run, or by an earlier one whose answer was lost. */
        val saved get() = decision.decision == OnlineReplaceDecision.APPLY || decision.decision == OnlineReplaceDecision.ALREADY_SAVED
    }

    /** What the server holds of a Replace that is saved; null for one that is not. */
    private fun ReplaceOnline.saved(): ReplaceCommit? =
        ((this as? ReplaceOnline.Done)?.result as? TransactionResult.Committed)?.value?.takeIf { it.saved }

    /**
     * After a saved Replace (now or late): the follow-ups for the bookings it deleted, each with the copy the transaction
     * read from the server (as every other delete path passes it), not the screen's. The screen's is used only when no run
     * here read one, so that a Replace found saved already still tells the people it touched.
     */
    private suspend fun followUps(session: Session, targets: List<Target>, outcome: ReplaceOnline) {
        val committed = outcome.saved() ?: return
        val live = committed.replaced.associate { refKey(it.collection, it.bookingId) to it.live }
        val deleted = targets.map { it.row.copy(stored = live[refKey(it.row.collection, it.row.id)] ?: it.row.stored) }
        scope.launch { replaceFollowUps.replaced(session, deleted) }
    }

    /**
     * `bookingReplaceSignedTimesheetQuestion` (1.190.0, point 4) for the bookings [plan] replaces, in day order: the first that is on one
     * of its person's signed or exported timesheets is asked about, once for the whole save (web `signedTimesheetQuestionForReplace`).
     * The same sheets as the delete's warning; none to be read asks nothing. Null: no rulebook answer.
     */
    private suspend fun signedQuestion(session: Session, input: BookingSaveInput, plan: BookingSavePlan): Answered<ReplaceSignedQuestion>? {
        val reads = signedSheets ?: return Answered(null)
        val people = input.people ?: return Answered(null)
        val held = input.existing.associateBy { refKey(it.collection, it.id) }
        val replaced = plan.replace.flatMap { it.replaced }.mapNotNull { held[refKey(it.collection, it.bookingId)] }.distinct().sortedBy { it.dayKey }
        for (row in replaced) {
            val stored = row.stored ?: continue
            val sheets = reads.sheets(session.organizationId, EditableBooking(row.collection, row.id, stored), people.users, people.operatives, session.timeZone) ?: return null
            if (sheets.isEmpty()) continue
            val asked = engine.bookingReplaceSignedTimesheetQuestion(listOf(row.dayKey), sheets) ?: return null
            if (asked.value != null) return asked
        }
        return Answered(null)
    }

    private suspend fun queueReplace(session: Session, built: Built, targets: List<Target>, queueable: Boolean): BookingRequestResult {
        if (!queueable) return BookingRequestResult.NotSaved(engine.offlineOnlineOnlyMessage())
        val booking = BookingSavePayload.create(
            session.organizationId, built.request.collection, built.document!!, session.timeZone, built.request.summary,
        ) ?: return BookingRequestResult.NotSaved(null)
        // The fingerprint of the copy the booker saw (RULEBOOK §2).
        val replaced = targets.map { ReplacedBookingPayload(it.row.collection, it.row.id, it.fingerprint, stored = it.row.stored) }
        val payload = BookingReplacePayload(booking, replaced)
        val entry = entry(session, REPLACE_ACTION, OutboxOperation.BOOKING_REPLACE, booking.documentId, json.encodeToJsonElement(payload) as JsonObject)
        return enqueued(outbox.enqueueBookingReplace(entry)).also { built.queuedAs = entry.id }
    }

    // MARK: - Notices

    /**
     * iOS `notifyBookedUsers` after the save: every kept booking, its days grouped per person. A save has one place: its job,
     * or the place of a manager's booking that is on none (web `managerBookingForNotice`). Each person's row names the ids
     * their bookings are stored under, so a second booking on the same day and job is told too (P954); a save queued offline
     * is stored under the same ids when it is sent, and a Replace the server confirmed late is told by its own.
     */
    private fun tellBooked(
        session: Session,
        input: BookingSaveInput,
        results: Map<String, BookingRequestResult>,
        byId: Map<String, BookingSaveRequest>,
        documents: Map<String, Built>,
    ): Job? {
        val context = input.notices ?: return null
        val daysByPerson = LinkedHashMap<String, MutableList<String>>()
        val idsByPerson = LinkedHashMap<String, MutableList<String>>()
        for ((requestId, result) in results) {
            if (result is BookingRequestResult.NotSaved) continue
            val request = byId[requestId] ?: continue
            val days = daysByPerson.getOrPut(request.personId) { mutableListOf() }
            if (request.dayKey !in days) days += request.dayKey
            documents[requestId]?.document?.let { idsByPerson.getOrPut(request.personId) { mutableListOf() } += it.documentId }
        }
        if (daysByPerson.isEmpty()) return null
        val place = if (context.job != null) null else input.requests.firstNotNullOfOrNull { request ->
            request.locationType?.let { obj("locationType" to JsonPrimitive(it), "customLocationName" to request.customLocationName?.let(::JsonPrimitive)) }
        }
        val save = BookingNoticeSave(
            organizationId = session.organizationId,
            actorUid = session.uid,
            booker = input.booker,
            roster = context.roster,
            catalogue = context.catalogue,
            job = context.job,
            jobCatalogue = context.jobCatalogue,
            people = daysByPerson.map { (person, days) -> BookedPerson(person, days.sorted(), idsByPerson[person].orEmpty()) },
            place = place,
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
        // Refused on the phone before anything is queued (RULEBOOK §2, 1.175.0, P60; iOS `enqueueReplaceBooking`).
        BookingEnqueueResult.Conflict -> refusedWith("OFFLINE_REPLACE_OF_UNSENT_REPLACE_MESSAGE")
        BookingEnqueueResult.BeingSent -> refusedWith("OFFLINE_REPLACE_WHILE_SENDING_MESSAGE")
        // A payload that did not read, a create dropped, or a phone that could not keep it (no space left, say): not kept.
        BookingEnqueueResult.Unreadable, BookingEnqueueResult.DroppedLocal, BookingEnqueueResult.NotKept -> BookingRequestResult.NotSaved(null)
    }

    /** Not saved, in the rulebook's words [constant]; without them, "Couldn't load the rules — try again". */
    private suspend fun refusedWith(constant: String): BookingRequestResult =
        engine.textConstant(constant)?.let { BookingRequestResult.NotSaved(it) } ?: BookingRequestResult.NotSaved(null, rulesUnavailable = true)

    companion object {
        /** RULEBOOK §2 `OFFLINE_ACTIONS` ids (names only; `offlineAvailability` decides). */
        const val CREATE_ACTION = "booking.create"
        const val REPLACE_ACTION = "booking.replace"

        /** How long a finished save's bookings are named to the next one: by then every page's list has long heard of them. */
        private const val JUST_KEPT_MS = 10_000L

        /** Where this saver writes. */
        private val BOOKING_COLLECTIONS = listOf(BookingCollection.LABOUR, BookingCollection.MANAGER_SCHEDULE)

        /** A new booking's status (iOS `Booking.status` default `.confirmed`; web `bookingWriteFields` input). */
        private const val NEW_BOOKING_STATUS = "Confirmed"
    }
}

/** A JSON object of the non-null pairs. */
private fun obj(vararg pairs: Pair<String, JsonElement?>): JsonObject =
    JsonObject(pairs.mapNotNull { (k, v) -> if (v == null || v is JsonNull) null else k to v }.toMap())

private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonObject.number(key: String): Double? = (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
