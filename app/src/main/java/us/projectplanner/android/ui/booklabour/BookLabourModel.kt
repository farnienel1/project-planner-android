package us.projectplanner.android.ui.booklabour

import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import us.projectplanner.android.data.BookLabourCandidate
import us.projectplanner.android.data.BookLabourData
import us.projectplanner.android.data.BookLabourDraftSet
import us.projectplanner.android.data.BookLabourLeaveCover
import us.projectplanner.android.data.BookLabourLocation
import us.projectplanner.android.data.BookLabourPlace
import us.projectplanner.android.data.BookLabourPlaceSearch
import us.projectplanner.android.data.BookLabourSnapshot
import us.projectplanner.android.data.BookLabourSource
import us.projectplanner.android.data.BookLabourState
import us.projectplanner.android.data.BookingSaveExisting
import us.projectplanner.android.data.BookingSaveInput
import us.projectplanner.android.data.BookingSaveOutcome
import us.projectplanner.android.data.BookingSaveReport
import us.projectplanner.android.data.BookingSaving
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.ManagedJob
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.data.SavedHere
import us.projectplanner.android.data.ScheduleHoursChoice
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.holding
import us.projectplanner.android.data.lateReason
import us.projectplanner.android.data.secondBookingPromptInput
import us.projectplanner.android.rulebook.BookLabourDraft
import us.projectplanner.android.rulebook.BookLabourQuickSlot
import us.projectplanner.android.rulebook.BookingConflictAnswer
import us.projectplanner.android.rulebook.BookingSaveOutcomeText
import us.projectplanner.android.rulebook.BookingSavePlan
import us.projectplanner.android.rulebook.MultiPersonBookingBlock
import us.projectplanner.android.rulebook.OfflineAvailability
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.PersonDayHoursLine
import us.projectplanner.android.rulebook.bookingAlreadyBookedLabel
import us.projectplanner.android.rulebook.bookingHoursBreakdownDays
import us.projectplanner.android.rulebook.bookingWheelTimes
import us.projectplanner.android.rulebook.customHoursBreakWarning
import us.projectplanner.android.rulebook.customHoursTimesError
import us.projectplanner.android.rulebook.bookingConflictsHeading
import us.projectplanner.android.rulebook.bookingReplaceChosenText
import us.projectplanner.android.rulebook.bookingReplaceHelp
import us.projectplanner.android.rulebook.bookingReplaceLabel
import us.projectplanner.android.rulebook.bookingSaveOutcome
import us.projectplanner.android.rulebook.constantStrings
import us.projectplanner.android.rulebook.multiPersonAlreadyBookedRemoveLabel
import us.projectplanner.android.rulebook.namedSlotKind
import us.projectplanner.android.rulebook.offlineAvailability
import us.projectplanner.android.rulebook.secondBookingAddLabel
import us.projectplanner.android.rulebook.secondBookingCancelLabel
import us.projectplanner.android.rulebook.secondBookingPrompt
import us.projectplanner.android.rulebook.selfBookingSearchPlaceholder
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.weekendWeekdayMixMessage
import us.projectplanner.android.ui.booking.BookingEditorController
import us.projectplanner.android.ui.booking.Breakdown
import us.projectplanner.android.ui.booking.breakdownOf
import us.projectplanner.android.ui.booking.TimeField
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.feedback.FeedbackDecision
import us.projectplanner.android.ui.feedback.FeedbackEvent
import us.projectplanner.android.ui.schedulewizard.ScheduleBookingModel
import us.projectplanner.android.ui.schedulewizard.WizardBlock
import us.projectplanner.android.ui.schedulewizard.WizardConflictRow
import us.projectplanner.android.ui.schedulewizard.WizardHoursSheet
import us.projectplanner.android.ui.schedulewizard.WizardHoursSheetInput
import us.projectplanner.android.ui.schedulewizard.WizardSlot
import us.projectplanner.android.ui.schedulewizard.WizardSlotUi
import us.projectplanner.android.ui.schedulewizard.planRows

/** Where Book labour is (iOS `BookLabourFlowView.Phase`); the custom-hours phases are the Hours sheet over [Slot]. */
sealed interface BookLabourStep {
    /** Step 1: who to book. */
    data object People : BookLabourStep

    /** Step 2: "Book to" Other / Projects / Small works. */
    data object Destination : BookLabourStep

    /** The organisation's places that are not jobs (`enabledScheduleLocations`). */
    data object Other : BookLabourStep

    /** The bookable projects or small works. */
    data class Jobs(val smallWorks: Boolean) : BookLabourStep

    /** "Select slot" for [place]; Back returns to [back]. */
    data class Slot(val place: BookLabourPlace, val back: BookLabourStep) : BookLabourStep

    /**
     * One operative booked onto a job: the clock page (iOS `pickSlotOperative`, "Single operative keeps the
     * daily-overview clock UI"), its hours from `bookLabourOperativeDraft` (P215). Back returns to [back].
     */
    data class Clock(val place: BookLabourPlace, val back: BookLabourStep) : BookLabourStep
}

/**
 * The clock page (iOS `pickSlotOperativeView`): the job, the quick buttons, Start and End, "No break on this booking",
 * the Existing / New / Total booked lines and the shortfall, all from `bookLabourOperativeDraft`.
 */
data class BookLabourClockUi(
    val jobNumber: String,
    val siteName: String,
    val quickSlots: List<BookLabourQuickSlot>,
    /** The times as the draft gives them ("HH:mm"), and where the quarter-hour wheels stand (`bookingWheelTimes`). */
    val start: String,
    val end: String,
    val startMinutes: Int,
    val endMinutes: Int,
    /** The End wheel has 24:00 at its end (`midnightFinish`): the page opened on a 24:00 finish, or the finish is 24:00 now. */
    val midnightFinish: Boolean = false,
    val openField: TimeField?,
    val showBreakToggle: Boolean,
    val breakRemoved: Boolean,
    val lines: List<PersonDayHoursLine>,
    /** "How the hours add up" for the new booking (`bookingHoursBreakdownDays`); null when the rulebook gives none. */
    val breakdown: Breakdown?,
    /** The shortfall's "label: value" line ("Short of a full Tuesday (07:30–16:00): 1.5h"), null when nothing is short. */
    val shortfall: String?,
    /** `customHoursTimesError` has nothing against the times. */
    val saveEnabled: Boolean,
)

/** What step 1 shows (iOS `pickPersonView`). */
enum class BookLabourList {
    /** "Everyone is booked". */
    EMPTY,
    LIST,
}

/** Why Other is off on "Book to" (iOS's two notes). */
enum class OtherNote { NO_LOCATIONS, NOT_ALLOWED }

/** One person on step 1, or in the party card. */
data class BookLabourPersonUi(
    val userId: String,
    val name: String,
    /** The rulebook's chips (`personRoleChips`: "Operative", or "Manager" / "Admin", else "User"). */
    val roleChips: List<String>,
    val trade: String?,
    /** Booked onto jobs through `bookings` (the blue operative avatar); else purple. */
    val labour: Boolean,
    val leaveCover: BookLabourLeaveCover?,
    val ticked: Boolean,
)

/** One bookable job on the Projects / Small works list; [client] only in Book yourself in (iOS `ManagerSelfBookingJobListView`). */
data class BookLabourJobUi(val id: String, val jobNumber: String, val siteName: String, val locality: String?, val client: String? = null)

/**
 * Book yourself in's "My projects and small works" row (iOS `ManagerSelfBookingLocationPickerSheet.BookingTarget`): the
 * job's "C1 One" and its client's name, when it has one.
 */
data class BookYourselfJobUi(val id: String, val title: String, val client: String?, val smallWorks: Boolean)

/** "Check these days" for the party's rows (the plan's words), while it is open. */
data class BookLabourCheckUi(
    val rows: List<WizardConflictRow>,
    val canBook: Boolean,
    val heading: String,
    val replaceLabel: String,
    val replaceHelp: String,
    val replaceChosenText: String,
    val replaceEnabled: Boolean,
    /** The orange legend's words (`BOOKING_ALREADY_BOOKED_LABEL`). */
    val bookedLegend: String,
)

/**
 * Book yourself in's "Another booking this day" (iOS `MyScheduleView` `secondBookingDialog`, RULEBOOK 1.137.0 P370): the
 * rulebook's `secondBookingPrompt` title and message, and its `SECOND_BOOKING_ADD_LABEL` / `SECOND_BOOKING_CANCEL_LABEL`.
 */
data class SecondBookingAskUi(val title: String, val message: String, val addLabel: String, val cancelLabel: String)

/** A one-off alert over Book labour (iOS "Could not book" and the save's outcome). */
sealed interface BookLabourAlert {
    /** "No operative profile is linked to this user." ([one]) or "…to one of the selected users.". */
    data class NoOperative(val one: Boolean) : BookLabourAlert

    /** "Names: message": someone in the party is already booked that day (`multiPersonBookingBlocks`). */
    data class Blocked(val names: List<String>, val message: String) : BookLabourAlert

    /** "Couldn't check who is already booked — try again." */
    data object BlocksUnavailable : BookLabourAlert

    /** The day's bookings are still downloading: nothing is planned on what is not there yet. */
    data object StillLoading : BookLabourAlert

    /** The save's outcome alert (iOS `errorBanner`; the shared outcome words). */
    data class Outcome(val report: BookingSaveReport) : BookLabourAlert

    /** No rulebook answer: "Couldn't load the rules — try again". */
    data object RulesUnavailable : BookLabourAlert

    /** The days mix weekdays and weekend days: "Choose days" with `WEEKEND_WEEKDAY_MIX_MESSAGE` (nothing saved). */
    data class DaysRefused(val message: String) : BookLabourAlert
}

sealed interface BookLabourUi {
    data object Loading : BookLabourUi
    data object RulesUnavailable : BookLabourUi

    /** "You can't open scheduling" (iOS `JobSchedulingAccessCopy`). */
    data object NotAllowed : BookLabourUi

    /**
     * The viewer's warning scope cannot list unbooked labour (`warningScopeListsUnbookedLabour`): "You can't see
     * unbooked labour for the whole company" (iOS `BookLabourCopy`, web `bookLabourListPhase` `noAccess`).
     */
    data object NoAccess : BookLabourUi

    data class Ready(
        /** "Wednesday 16 Dec" (`englishDayKeyText`). */
        val dayLine: String,
        val step: BookLabourStep,
        val list: BookLabourList,
        val people: List<BookLabourPersonUi>,
        val coverCount: Int,
        val multiSelect: Boolean,
        val selectedCount: Int,
        val allSelected: Boolean,
        /** Who of the ticked people is already booked; null: no answer ("Couldn't check…"). */
        val continueBlocks: List<WizardBlock>?,
        val removeLabel: String,
        val continueEnabled: Boolean,
        val party: List<BookLabourPersonUi>,
        val otherEnabled: Boolean,
        val otherNote: OtherNote?,
        val locations: List<BookLabourLocation>,
        val jobs: List<BookLabourJobUi>,
        /** How many jobs the list has before the search ("No live projects" at 0). */
        val jobsTotal: Int,
        val search: String,
        /** The named slots offered on the day (`allowedTimeSlotsOnDay`, Custom apart: it is always its own button). */
        val slots: List<WizardSlotUi>,
        val placeTitle: String?,
        val weekendNotes: List<String>,
        val saving: Boolean,
        val offline: Boolean,
        /** My Schedule's "Book yourself in" (iOS `ManagerSelfBookingLocationPickerSheet`), not Book labour. */
        val selfBooking: Boolean = false,
        /** Book yourself in: the bookable jobs the viewer manages, projects first (`isJobManager`), that the search keeps. */
        val managedJobs: List<BookYourselfJobUi> = emptyList(),
        /** Book yourself in's search on its first page (`selfBookingPlaceSearch`): what is typed, and the empty box's words. */
        val placeSearch: String = "",
        val placeSearchPlaceholder: String = "",
        /** The rulebook's words where [managedJobs] would be, when it is empty. */
        val ownJobsMessage: String? = null,
        /** Book yourself in: how many projects and small works the search keeps ("2 active"). */
        val projectsCountText: String = "",
        val smallWorksCountText: String = "",
        /** The clock page, on [BookLabourStep.Clock]. */
        val clock: BookLabourClockUi? = null,
        /** Book yourself in's hours page, on [BookLabourStep.Slot]. */
        val hours: BookYourselfHoursUi? = null,
        /** [list] is [BookLabourList.EMPTY] and the people were not read: not "Everyone is booked". */
        val unread: NotRead? = null,
        /** [jobsTotal] is 0 because the jobs were not read: not "No live projects". */
        val jobsUnread: NotRead? = null,
    ) : BookLabourUi
}

/**
 * Book labour (slice S7; iOS `BookLabourFlowView`, web `BookLabourFlowScreen`): the day's unbooked people, where to book
 * them, the slot or custom hours, the save plan's rows and the save. Every answer is the rulebook's, through
 * [BookLabourSource] and [BookingSaving] (`bookingSavePlan`, `multiPersonBookingBlocks`, `bookingCreateDocument` /
 * `managerSiteBookingCreateDocument`, `bookingPersonIdForWrite`, `offlineAvailability`). With no answer the screen says
 * "Couldn't load the rules — try again"; nothing is saved on a guess. Dates are organisation day keys.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BookLabourModel(
    private val engine: RulebookEngine,
    private val source: BookLabourSource,
    private val saver: BookingSaving,
    private val session: Session,
    private val online: StateFlow<Boolean>,
    private val scope: CoroutineScope,
    /**
     * My Schedule's "Book yourself in" (iOS `ManagerSelfBookingLocationPickerSheet`): the source lists only the viewer,
     * who is the party from the start; the page opens on where to book (company locations, the viewer's own jobs, then
     * every bookable project or small work), and Back there closes it.
     */
    private val selfBooking: Boolean = false,
    /** Something was not saved and the person has left the page (it was opened again since): the app-wide "Change not saved". */
    private val refusedAfterLeaving: (LateReason) -> Unit = {},
    /** Whether this visit's page is still open ([us.projectplanner.android.ui.nav.OpenPages]): Back closes it, and the save goes on. */
    private val pageOpen: () -> Boolean = { true },
    /** The page's Try again ([us.projectplanner.android.data.PlannedListener.retryAsks]), for the Hours sheet. */
    private val asked: Flow<Unit>? = null,
    /** The screen closes ([booked]: a booking was saved). */
    private val onClose: (booked: Boolean) -> Unit = {},
) {
    private data class Draft(
        val step: BookLabourStep = BookLabourStep.People,
        val multiSelect: Boolean = false,
        val selected: List<String> = emptyList(),
        /**
         * The people picked, as they were listed when picked (iOS keeps the `BookLabourCandidate` in its phase): a booking
         * that reaches the phone's own listener takes them off the list, never out of the page they are being booked on.
         */
        val party: List<BookLabourCandidate> = emptyList(),
        val search: String = "",
        /** Book yourself in's first page: what is typed in its own box. */
        val placeSearch: String = "",
        /** Book yourself in's job list, as opened: the jobs that box found, until something is typed on the list itself. */
        val jobsAsFound: Boolean = false,
        val saving: Boolean = false,
        /** The clock page's hours once changed (`bookLabourOperativeDraft`'s `draft`); null: as the rulebook opens them. */
        val clock: BookLabourDraftSet? = null,
        val clockField: TimeField? = null,
        /** Book yourself in's hours page once changed; null: as it opens ([BookYourselfHours]). */
        val own: BookYourselfSet? = null,
        /** The rulebook's refusal of the last Save there; gone with the next change. */
        val ownError: String? = null,
        /** Who this page has saved before somebody was refused: the next press books only the rest (RULEBOOK §37, 1.199.0). */
        val savedHere: SavedHere? = null,
    )

    /** A save waiting on its rows' decisions ("Check these days"). */
    private data class Pending(
        /** Who it is for: the page can be on somebody else by the time it is asked about or booked. */
        val party: List<BookLabourCandidate>,
        val place: BookLabourPlace,
        val hours: ScheduleHoursChoice,
        val decisions: Map<String, BookingConflictAnswer> = emptyMap(),
        /** What the rulebook said of it last; null once a row is answered: asked again. */
        val planned: PlannedOn? = null,
        /** This save's unpaid-break prompt already played `warningShown` ([WizardHoursSheet.warnedThisSave], [confirmBreak]). */
        val warned: Boolean = false,
    ) {
        fun isFor(people: List<BookLabourCandidate>) = party.mapTo(HashSet()) { it.userId } == people.mapTo(HashSet()) { it.userId }
    }

    /** A plan and the bookings it was made on: the list asks again once they have changed. */
    private class PlannedOn(val snapshot: BookLabourSnapshot, val existing: List<BookingSaveExisting>, val plan: BookingSavePlan)

    /** What a plan was asked about, and the bookings it was read from: read again before it is saved when they have changed since. */
    private class Planned(val snapshot: BookLabourSnapshot, val input: BookingSaveInput)

    private val draft = MutableStateFlow(Draft(step = if (selfBooking) BookLabourStep.Destination else BookLabourStep.People))
    private val pending = MutableStateFlow<Pending?>(null)
    private val _ui = MutableStateFlow<BookLabourUi>(BookLabourUi.Loading)
    private val _check = MutableStateFlow<BookLabourCheckUi?>(null)
    private val _alert = MutableStateFlow<BookLabourAlert?>(null)
    private val _sheet = MutableStateFlow<WizardHoursSheet?>(null)
    private val _second = MutableStateFlow<SecondBookingAskUi?>(null)

    /** The save waiting on "Another booking this day" (its input and plan). */
    @Volatile private var secondHeld: Pair<Planned, Pending>? = null
    private val alerts = ArrayDeque<BookLabourAlert>()

    /** The booking last asked about, with its answers: they stay for the next press of the same one (RULEBOOK §37), until Cancel. */
    @Volatile private var lastAsked: Pending? = null

    val ui: StateFlow<BookLabourUi> = _ui.asStateFlow()
    val check: StateFlow<BookLabourCheckUi?> = _check.asStateFlow()
    val alert: StateFlow<BookLabourAlert?> = _alert.asStateFlow()

    /** The Hours sheet while it is open (iOS `pickCustomManager`). */
    val sheet: StateFlow<WizardHoursSheet?> = _sheet.asStateFlow()

    /** Book yourself in's "Another booking this day" while it is open (iOS `secondBookingDialog`). */
    val secondBooking: StateFlow<SecondBookingAskUi?> = _second.asStateFlow()

    private val _breakAsk = MutableStateFlow<String?>(null)

    /** The clock page's "Unpaid break" confirm (`customHoursBreakWarning`'s words) while it is open. */
    val breakAsk: StateFlow<String?> = _breakAsk.asStateFlow()

    private val own = BookYourselfHours(engine, source, session.timeZone, ::customWord)
    private val _ownAsk = MutableStateFlow<BookYourselfBreakAsk?>(null)

    /** Book yourself in's unpaid-break question (`customHoursBreakWarning`) while it is open. */
    val hoursAsk: StateFlow<BookYourselfBreakAsk?> = _ownAsk.asStateFlow()

    /** Book yourself in's hours as last shown (what a change starts from, and what Save books before any change). */
    @Volatile private var ownShown: BookYourselfSet? = null

    /** The clock page's hours as last shown (what Save books). */
    @Volatile private var clockShown: BookLabourDraft? = null

    /** The day's bookings, people and jobs as last read. */
    private val stored = MutableStateFlow<BookLabourSnapshot?>(null)
    private val snapshot: BookLabourSnapshot? get() = stored.value
    private var started: Job? = null
    private var booked = false

    /** The save is over and the page is closing (at once, or from its message's OK): a tap before it has gone books nothing more. */
    @Volatile private var finished = false

    fun start() {
        if (started != null) return
        started = combine(source.state(), draft, online) { state, d, on -> Triple(state, d, on) }
            .mapLatest { (state, d, _) -> present(state, d) }
            .onEach { _ui.value = it }
            .launchIn(scope)
        // The bookings too: one that comes in while the list is open is on it at once, as on the other booking pages.
        combine(pending, stored, online) { p, snap, on -> Triple(p, snap, on) }
            .mapLatest { (p, snap, on) -> if (p == null || snap == null) null else presentCheck(p, snap, on) }
            .onEach { _check.value = it }
            .launchIn(scope)
    }

    private fun personUi(c: BookLabourCandidate, ticked: Boolean) =
        BookLabourPersonUi(c.userId, c.name, c.roleChips, c.trade, c.labour, c.leaveCover, ticked)

    /** The place lines asked for so far of the jobs of one list, by their ids. A list read anew starts again. */
    private class Places(val of: List<JsonObject>) {
        val byId = HashMap<String, String>()
    }

    @Volatile private var places = Places(emptyList())

    /**
     * The place line of each of [shown], jobs of the list [all], by its id: those not known yet are asked for all at once, so a letter of the
     * search asks for none again (known issue #1720). A job with no answer has none and is asked about again the next time.
     */
    private suspend fun placesOf(all: List<JsonObject>, shown: List<JsonObject>): Map<String, String> {
        val known = places.takeIf { it.of === all } ?: Places(all).also { places = it }
        val asked = shown.mapNotNull { job -> job.text("id")?.takeIf { it !in known.byId }?.let { it to job } }
        if (asked.isNotEmpty()) asked.zip(source.localities(asked.map { it.second })) { (id, _), line -> if (line != null) known.byId[id] = line }
        return known.byId
    }

    private suspend fun present(state: BookLabourState, d: Draft): BookLabourUi {
        val snap = when (state) {
            BookLabourState.Loading -> return BookLabourUi.Loading
            BookLabourState.RulesUnavailable -> return BookLabourUi.RulesUnavailable
            BookLabourState.NotAllowed -> return BookLabourUi.NotAllowed
            BookLabourState.NoAccess -> return BookLabourUi.NoAccess
            is BookLabourState.Ready -> state.snapshot
        }
        stored.value = snap
        val unavailable = BookLabourUi.RulesUnavailable
        val candidates = snap.candidates
        val ids = candidates.map { it.userId }
        val selected = d.selected.filter { it in ids }
        val people = candidates.map { personUi(it, it.userId in selected) }
        val party = partyOf(snap, d)
        val list = if (candidates.isEmpty()) BookLabourList.EMPTY else BookLabourList.LIST
        val removeLabel = engine.multiPersonAlreadyBookedRemoveLabel() ?: return unavailable
        // RULEBOOK §5 (iOS `personContinueBar`): with more than one ticked, who is already booked that day.
        val ticked = candidates.filter { it.userId in selected }
        val continueBlocks = if (!d.multiSelect || ticked.size < 2) emptyList() else source.blocks(snap, ticked)?.let { blocksUi(it) }
        val step = d.step
        var otherAllowed = false
        if (step != BookLabourStep.People && party.isNotEmpty()) {
            otherAllowed = source.otherAllowed(snap, party.map { it.userId }) ?: return unavailable
        }
        val otherEnabled = otherAllowed && snap.locations.isNotEmpty()
        val otherNote = when {
            otherAllowed && snap.locations.isEmpty() -> OtherNote.NO_LOCATIONS
            !otherAllowed -> OtherNote.NOT_ALLOWED
            else -> null
        }
        var jobs = emptyList<BookLabourJobUi>()
        var jobsTotal = 0
        if (step is BookLabourStep.Jobs) {
            val all = if (step.smallWorks) snap.smallWorks else snap.projects
            jobsTotal = all.size
            val shown = when {
                // What the first page's "2 active" counted (iOS opens `filteredProjects`); the list's own search looks at more.
                d.jobsAsFound -> (source.placeSearch(snap, otherAllowed, d.placeSearch) ?: return unavailable).let { if (step.smallWorks) it.smallWorks else it.projects }
                d.search.isBlank() -> all
                else -> source.search(all, d.search.trim()) ?: return unavailable
            }
            val places = if (selfBooking) emptyMap() else placesOf(all, shown)
            jobs = shown.map { job ->
                BookLabourJobUi(
                    id = job.text("id") ?: return unavailable,
                    jobNumber = job.text("jobNumber").orEmpty(),
                    siteName = job.text("siteName").orEmpty(),
                    locality = places[job.text("id")]?.ifBlank { null },
                    client = if (selfBooking) clientName(job) else null,
                )
            }
        }
        var managedJobs = emptyList<BookYourselfJobUi>()
        var found: BookLabourPlaceSearch? = null
        var placeholder = ""
        if (selfBooking && step == BookLabourStep.Destination) {
            val kept = source.placeSearch(snap, otherAllowed, d.placeSearch) ?: return unavailable
            found = kept
            placeholder = engine.selfBookingSearchPlaceholder() ?: return unavailable
            // iOS `managedTargets`: "C1 One" and the client's name as the job stores them.
            managedJobs = listOf(false to kept.ownProjects, true to kept.ownSmallWorks).flatMap { (small, list) ->
                list.map { job ->
                    BookYourselfJobUi(
                        id = job.text("id") ?: return unavailable,
                        title = jobTitle(job),
                        client = clientName(job),
                        smallWorks = small,
                    )
                }
            }
        }
        var slots = emptyList<WizardSlotUi>()
        var notes = emptyList<String>()
        var hours: BookYourselfHoursUi? = null
        if (step is BookLabourStep.Slot && selfBooking) {
            notes = source.weekendNotes(snap) ?: return unavailable
            val page = own.page(snap, d.own, d.clockField, d.ownError) ?: return unavailable
            ownShown = page.set
            hours = page.ui
        } else if (step is BookLabourStep.Slot) {
            val offered = source.slots(snap) ?: return unavailable
            // iOS `managerSlotOffered`: FULL DAY / AM / PM as the day offers them; Custom is always its own button.
            slots = offered.filter { it != WizardSlot.CUSTOM }.map { WizardSlotUi(it, enabled = true) }
            notes = source.weekendNotes(snap) ?: return unavailable
        }
        var clock: BookLabourClockUi? = null
        if (step is BookLabourStep.Clock) {
            val person = party.singleOrNull() ?: return unavailable
            notes = source.weekendNotes(snap) ?: return unavailable
            clock = clockUi(snap, step.place, person, d) ?: return unavailable
        }
        return BookLabourUi.Ready(
            dayLine = snap.dayLine,
            step = step,
            list = list,
            people = people,
            coverCount = candidates.count { it.leaveCover != null },
            multiSelect = d.multiSelect,
            selectedCount = selected.size,
            allSelected = ids.isNotEmpty() && ids.all { it in selected },
            continueBlocks = continueBlocks,
            removeLabel = removeLabel,
            continueEnabled = selected.isNotEmpty() && continueBlocks?.isEmpty() == true,
            party = party.map { personUi(it, false) },
            otherEnabled = otherEnabled,
            otherNote = otherNote,
            locations = found?.locations ?: if (otherAllowed) snap.locations else emptyList(),
            jobs = jobs,
            jobsTotal = jobsTotal,
            search = d.search,
            slots = slots,
            placeTitle = (step as? BookLabourStep.Slot)?.place?.title ?: (step as? BookLabourStep.Clock)?.place?.title,
            weekendNotes = notes,
            saving = d.saving,
            offline = snap.failedSources > 0,
            unread = snap.peopleUnread.takeIf { candidates.isEmpty() },
            jobsUnread = snap.jobsUnread,
            selfBooking = selfBooking,
            managedJobs = managedJobs,
            placeSearch = d.placeSearch,
            placeSearchPlaceholder = placeholder,
            ownJobsMessage = found?.ownJobsMessage,
            projectsCountText = found?.projectsCountText.orEmpty(),
            smallWorksCountText = found?.smallWorksCountText.orEmpty(),
            clock = clock,
            hours = hours,
        )
    }

    /** The clock page for [person] at [place] (`bookLabourOperativeDraft`, `customHoursTimesError`, `bookingWheelTimes`). */
    private suspend fun clockUi(snap: BookLabourSnapshot, place: BookLabourPlace, person: BookLabourCandidate, d: Draft): BookLabourClockUi? {
        val draft = source.operativeDraft(snap, person, d.clock) ?: return null
        val error = engine.customHoursTimesError(draft.start, draft.end) ?: return null
        val wheels = engine.bookingWheelTimes(draft.start, draft.end) ?: return null
        val policy = snap.settings["payrollPolicyState"] ?: JsonNull
        val breakdown = engine.bookingHoursBreakdownDays(policy, listOf(snap.dayKey), draft.choice, session.timeZone) ?: return null
        val shortfall = draft.hours.shortfall?.let { s ->
            val label = s.text("label") ?: return null
            val value = s.text("value") ?: return null
            "$label: $value"
        }
        // The finish the page opens on: 24:00 can be picked again after another one, as in Edit booking.
        val key = clockKey(person, place)
        if (clockShown == null && wheels.midnightFinish) midnightOpenings += key
        // Only a draft the page can show is kept for the quick buttons and the first change.
        clockShown = draft
        return BookLabourClockUi(
            jobNumber = place.job?.text("jobNumber").orEmpty(),
            siteName = place.job?.text("siteName").orEmpty(),
            quickSlots = draft.quickSlots,
            start = draft.start,
            end = draft.end,
            startMinutes = BookingEditorController.minutesOf(wheels.start) ?: return null,
            endMinutes = BookingEditorController.finishMinutes(wheels) ?: return null,
            midnightFinish = wheels.midnightFinish || key in midnightOpenings,
            openField = d.clockField,
            showBreakToggle = draft.showBreakToggle,
            breakRemoved = draft.isBreakRemoved,
            lines = draft.hours.lines,
            breakdown = breakdownOf((breakdown.value?.get("groups") as? JsonArray)?.firstOrNull()),
            shortfall = shortfall,
            saveEnabled = error.value == null,
        )
    }

    private fun blocksUi(blocks: List<MultiPersonBookingBlock>): List<WizardBlock> =
        blocks.map { WizardBlock(it.personKey, it.name, emptyList(), it.message) }

    private fun partyOf(snap: BookLabourSnapshot, d: Draft): List<BookLabourCandidate> =
        // Book yourself in: the source's one person (the viewer) is always the party.
        if (selfBooking) snap.candidates.take(1) else d.party

    /** Who [p] is for, whoever the page has moved on to since. */
    private fun partyOf(snap: BookLabourSnapshot, p: Pending): List<BookLabourCandidate> =
        if (selfBooking) snap.candidates.take(1) else p.party

    // MARK: - Step 1

    /** A row tapped: with multi-select on it is ticked or unticked; else that person is booked (iOS `beginBooking`). */
    fun tapPerson(userId: String) {
        val d = draft.value
        if (d.multiSelect) {
            draft.update { it.copy(selected = if (userId in it.selected) it.selected - userId else it.selected + userId) }
        } else {
            begin(listOf(userId))
        }
    }

    /** "Multi-select" / "Multi-select on": turning it off clears the ticks. */
    fun toggleMultiSelect() = draft.update { it.copy(multiSelect = !it.multiSelect, selected = if (it.multiSelect) emptyList() else it.selected) }

    /** "Select all" ticks exactly the listed people; with everyone ticked it reads "Clear" and clears. */
    fun selectAll() {
        val ready = _ui.value as? BookLabourUi.Ready ?: return
        draft.update { it.copy(selected = if (ready.allSelected) emptyList() else ready.people.map(BookLabourPersonUi::userId)) }
    }

    /** A block's remove: that person is unticked. */
    fun untick(userId: String) = draft.update { it.copy(selected = it.selected - userId) }

    /** "Continue · N" (enabled only when nobody ticked is already booked and the check answered). */
    fun continueWithSelected() {
        val ready = _ui.value as? BookLabourUi.Ready ?: return
        if (!ready.continueEnabled) return
        begin(ready.people.filter { it.ticked }.map { it.userId })
    }

    private fun begin(userIds: List<String>) {
        val snap = snapshot ?: return
        val picked = userIds.mapNotNull { id -> snap.candidates.firstOrNull { it.userId == id } }
        if (picked.isEmpty()) return
        draft.update { it.copy(party = picked, step = BookLabourStep.Destination, search = "") }
    }

    // MARK: - Where

    fun openOther() {
        val ready = _ui.value as? BookLabourUi.Ready ?: return
        if (!ready.otherEnabled) return
        draft.update { it.copy(step = BookLabourStep.Other) }
    }

    fun openJobs(smallWorks: Boolean) {
        if ((draft.value.step as? BookLabourStep.Jobs)?.smallWorks == smallWorks) return
        // Book yourself in opens on what its first page found, with the same words in the list's own box.
        draft.update { it.copy(step = BookLabourStep.Jobs(smallWorks), search = it.placeSearch, jobsAsFound = selfBooking) }
    }

    fun search(text: String) = draft.update { it.copy(search = text, jobsAsFound = false) }

    /** Book yourself in: typed in the first page's box. */
    fun placeSearch(text: String) = draft.update { it.copy(placeSearch = text) }

    /** A place on Other picked. */
    fun pickLocation(id: String) {
        val snap = snapshot ?: return
        val location = snap.locations.firstOrNull { it.id == id } ?: return
        // Book yourself in lists the places on its first page, so Back from the slot returns there.
        val back = if (selfBooking) BookLabourStep.Destination else BookLabourStep.Other
        toSlot(BookLabourPlace(location.locationType, location.title, customLocationName = location.customLocationName), back)
    }

    /** Book yourself in: one of "My projects and small works" picked (iOS `managedTargets`' rows). */
    fun pickManagedJob(id: String, smallWorks: Boolean) {
        val snap = snapshot ?: return
        if (!selfBooking || draft.value.step != BookLabourStep.Destination || !managed(snap, id, smallWorks)) return
        val job = (if (smallWorks) snap.smallWorks else snap.projects).firstOrNull { it.text("id") == id } ?: return
        toSlot(jobPlace(job, smallWorks), BookLabourStep.Destination)
    }

    private fun managed(snap: BookLabourSnapshot, id: String, smallWorks: Boolean): Boolean =
        ManagedJob(if (smallWorks) SMALL_WORKS else PROJECTS, id) in snap.managedJobs

    private fun jobTitle(job: JsonObject): String =
        listOf(job.text("jobNumber").orEmpty(), job.text("siteName").orEmpty()).filter(String::isNotBlank).joinToString(" ")

    /** iOS `BookingTarget.subtitle`: the client's name as the job stores it; none when it is empty. */
    private fun clientName(job: JsonObject): String? = (job["client"] as? JsonObject)?.text("name")?.ifBlank { null }

    private fun jobPlace(job: JsonObject, smallWorks: Boolean) = BookLabourPlace(
        locationType = if (smallWorks) SMALL_WORK_LOCATION else PROJECT_LOCATION,
        title = jobTitle(job),
        job = job,
        jobCollection = if (smallWorks) SMALL_WORKS else PROJECTS,
    )

    /**
     * A job picked: refused when someone booked onto jobs through `bookings` has no catalogue row to book under (iOS
     * "No operative profile is linked to …").
     */
    fun pickJob(id: String) {
        val snap = snapshot ?: return
        val step = draft.value.step as? BookLabourStep.Jobs ?: return
        val job = (if (step.smallWorks) snap.smallWorks else snap.projects).firstOrNull { it.text("id") == id } ?: return
        val party = partyOf(snap, draft.value)
        if (party.any { it.labour && it.labourPersonId == null }) return post(BookLabourAlert.NoOperative(one = party.size == 1))
        val place = jobPlace(job, step.smallWorks)
        val one = party.singleOrNull()
        if (one == null || !one.labour) return toSlot(place, step)
        // iOS: "Single operative keeps the daily-overview clock UI"; a "Half-day unbooked" person opens straight on the
        // custom hours of their gap (`pickCustomOperative`), whose Back is the clock page.
        clockShown = null
        val kept = clockSets[clockKey(one, place)]
        draft.update { it.copy(step = BookLabourStep.Clock(place, step), search = "", clock = kept, clockField = null) }
        val start = one.leaveCover?.start
        val end = one.leaveCover?.end
        if (start == null || end == null) return
        // iOS `pickCustomOperative` opens on the job's draft: the hours kept for it, else the gap.
        if (kept != null) openHours(kept.start to kept.end, kept.breakRemoved, kept.rate) else openHours(start to end)
    }

    // MARK: - The clock page (one operative on a job)

    /** A quick button ("Full day"): its times, the break as set. */
    fun clockQuick(key: String) {
        val slot = clockShown?.quickSlots?.firstOrNull { it.key == key } ?: return
        setClock { it.copy(start = slot.start, end = slot.end) }
    }

    /** Start or End tapped: its wheel opens (again: it closes). */
    fun clockField(field: TimeField) = draft.update { it.copy(clockField = if (it.clockField == field) null else field) }

    fun clockStart(minutes: Int) = setClock { it.copy(start = BookingEditorController.clock(minutes)) }

    fun clockEnd(minutes: Int) = setClock { it.copy(end = BookingEditorController.clock(minutes)) }

    /** "No break on this booking". */
    fun clockBreak(removed: Boolean) = setClock { it.copy(breakRemoved = removed) }

    /**
     * One change on the hours as last set (not as last drawn: a tap before the page has redrawn keeps the one before it).
     * Before any change, the hours the rulebook opened the page on.
     */
    private fun setClock(change: (BookLabourDraftSet) -> BookLabourDraftSet) {
        draft.update { d ->
            if (d.step !is BookLabourStep.Clock) return@update d
            val base = d.clock ?: clockShown?.let { BookLabourDraftSet(it.start, it.end, it.isBreakRemoved, rateOf(it)) } ?: return@update d
            d.copy(clock = change(base))
        }
    }

    private fun rateOf(draft: BookLabourDraft): Double? =
        (draft.choice["otMultiplierOverride"] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull

    /**
     * "Save booking": the hours shown, after the rulebook's "Unpaid break" confirm when they cover the break with it on
     * (`customHoursBreakWarning`, iOS `confirmingBreakWarning`).
     */
    fun clockSave() {
        val d = draft.value
        val step = d.step as? BookLabourStep.Clock ?: return
        if (d.saving || clockSaving) return
        val snap = snapshot ?: return
        val person = partyOf(snap, d).singleOrNull() ?: return
        clockSaving = true
        scope.launch {
            try { saveClock(snap, step, person, d.clock) } finally { clockSaving = false }
        }
    }

    /** The clock page's hours set per person and job while the page is open (iOS `operativeDrafts`). */
    private val clockSets = HashMap<String, BookLabourDraftSet>()

    /** The person and job whose clock page opened on a 24:00 finish ([clockUi]), also once other hours are kept for them. */
    private val midnightOpenings: MutableSet<String> = ConcurrentHashMap.newKeySet()

    private fun clockKey(person: BookLabourCandidate, place: BookLabourPlace) = person.userId + "|" + place.job?.text("id")

    /** Set while Save booking asks the rulebook again, so a second tap books nothing more. */
    @Volatile private var clockSaving = false

    /** The hours as last set, asked of the rulebook again (`bookLabourOperativeDraft`, `customHoursTimesError`), then booked. */
    private suspend fun saveClock(snap: BookLabourSnapshot, step: BookLabourStep.Clock, person: BookLabourCandidate, set: BookLabourDraftSet?) {
        val unavailable = { post(BookLabourAlert.RulesUnavailable) }
        val shown = source.operativeDraft(snap, person, set) ?: return unavailable()
        val refused = engine.customHoursTimesError(shown.start, shown.end) ?: return unavailable()
        // Refused times are never booked; the page shows Save booking off once it has redrawn.
        if (refused.value != null) return
        val choice = clockChoice(shown) ?: return unavailable()
        // The day's own working hours, as the Hours sheet takes them.
        val policy = snap.daySettings[snap.dayKey]?.get("payrollPolicy") as? JsonObject ?: return unavailable()
        val warning = engine.customHoursBreakWarning(policy, snap.dayKey, shown.choice, session.timeZone) ?: return unavailable()
        val message = warning.value
        if (message != null) {
            clockHeld = step.place to choice
            _breakAsk.value = message
            // Feedback guide §4 `warningShown`: the unpaid-break warning stops this save (iOS `confirmingBreakWarning`).
            Feedback.play(FeedbackEvent.WARNING_SHOWN)
        } else {
            book(step.place, choice)
        }
    }

    @Volatile private var clockHeld: Pair<BookLabourPlace, ScheduleHoursChoice>? = null

    /** "Save anyway" on "Unpaid break". */
    fun confirmBreak() {
        val held = clockHeld ?: return
        clockHeld = null
        _breakAsk.value = null
        // Its prompt already played `warningShown`: "Check these days" of the same save stays silent.
        book(held.first, held.second, warned = true)
    }

    /** "Go back" on "Unpaid break": nothing is saved. */
    fun cancelBreak() {
        clockHeld = null
        _breakAsk.value = null
    }

    /** "Advanced editor": the Hours sheet on the clock page's hours (iOS `pickCustomOperative`). */
    fun clockAdvanced() {
        val d = draft.value
        if (d.step !is BookLabourStep.Clock) return
        val set = d.clock ?: clockShown?.let { BookLabourDraftSet(it.start, it.end, it.isBreakRemoved, rateOf(it)) } ?: return
        openHours(set.start to set.end, set.breakRemoved, set.rate)
    }

    /** The draft's booking as the rulebook gives it (`choice`: the custom slot word, the times, the break and the rate). */
    private fun clockChoice(shown: BookLabourDraft): ScheduleHoursChoice? {
        val c = shown.choice
        val rate = rateOf(shown)
        val removed = (c["isBreakRemoved"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: return null
        return ScheduleHoursChoice(c.text("timeSlot") ?: return null, c.text("workStartTime") ?: return null, c.text("workEndTime") ?: return null, breakRemoved = removed, rate = rate)
    }

    /**
     * To "Select slot" for [place]. A party all listed for "Half-day unbooked" with one shared gap goes straight to custom
     * hours on that gap (iOS `partyLeaveCoverGap`, the rulebook's `leaveCoverBookingWindow`); cancelling them shows the slots.
     */
    private fun toSlot(place: BookLabourPlace, back: BookLabourStep) {
        val snap = snapshot ?: return
        // Book yourself in's hours page opens afresh for each place (iOS makes a new `ManagerSelfBookingEntryView`).
        ownShown = null
        // Back from it, a job list is as it was left there, as iOS's.
        draft.update { it.copy(step = BookLabourStep.Slot(place, back), search = if (selfBooking) it.search else "", clockField = null, own = null, ownError = null) }
        if (selfBooking) return
        val covers = partyOf(snap, draft.value).map { it.leaveCover }
        val first = covers.firstOrNull()
        val start = first?.start
        val end = first?.end
        if (start != null && end != null && covers.all { it?.start == start && it.end == end }) openHours(start to end)
    }

    /** Back (iOS `goBack`); at step 1 the screen closes. */
    fun back() {
        if (_sheet.value != null) return _sheet.value!!.cancel()
        when (val step = draft.value.step) {
            BookLabourStep.People -> onClose(booked)
            BookLabourStep.Destination ->
                if (selfBooking) onClose(booked) else draft.update { it.copy(step = BookLabourStep.People, party = emptyList()) }
            BookLabourStep.Other, is BookLabourStep.Jobs -> draft.update { it.copy(step = BookLabourStep.Destination, search = "") }
            is BookLabourStep.Slot -> draft.update { it.copy(step = step.back) }
            is BookLabourStep.Clock -> {
                // The hours set are kept for this person and job, as iOS keeps a draft per job (`operativeDraft(for:)`).
                val d = draft.value
                val one = snapshot?.let { partyOf(it, d).singleOrNull() }
                if (one != null && d.clock != null) clockSets[clockKey(one, step.place)] = d.clock
                draft.update { it.copy(step = step.back, clock = null, clockField = null) }
            }
        }
    }

    // MARK: - Hours

    /** A named slot ("FULL DAY", "AM", "PM") tapped: the party is booked for it. */
    fun pickSlot(slot: String) {
        val step = draft.value.step as? BookLabourStep.Slot ?: return
        val ready = _ui.value as? BookLabourUi.Ready ?: return
        if (ready.slots.none { it.value == slot && it.enabled }) return
        book(step.place, ScheduleHoursChoice(slot), namedSlot = slot)
    }

    /** "Custom": the Hours sheet (iOS `pickCustomManager`), opening on the day's custom hours prefill. */
    fun openCustom() = openHours(null)

    private fun openHours(gap: Pair<String, String>?, breakRemoved: Boolean = false, rate: Double? = null) {
        if (_sheet.value != null || draft.value.saving) return
        val snap = snapshot ?: return
        val place = when (val step = draft.value.step) {
            is BookLabourStep.Slot -> step.place
            is BookLabourStep.Clock -> step.place
            else -> return
        }
        scope.launch {
            val fail = { post(BookLabourAlert.RulesUnavailable) }
            val word = customWord() ?: return@launch fail()
            val notes = source.weekendNotes(snap) ?: return@launch fail()
            val opening = source.prefill(snap) ?: return@launch fail()
            // Every day booked (Book yourself in's "Book more than one day"), each with its own working hours.
            val policies = snap.dayKeys.associateWith { day -> snap.daySettings[day]?.get("payrollPolicy") as? JsonObject ?: return@launch fail() }
            val party = partyOf(snap, draft.value)
            val input = WizardHoursSheetInput(
                dayKeys = snap.dayKeys,
                policies = policies,
                policyState = snap.settings["payrollPolicyState"] ?: JsonNull,
                organization = snap.organization,
                weekendNotes = notes,
                customWord = word,
                opening = opening,
                initial = gap?.let { ScheduleHoursChoice(word, it.first, it.second, breakRemoved = breakRemoved, rate = rate) },
                personName = party.singleOrNull()?.name,
            )
            _sheet.value = WizardHoursSheet(engine, session.timeZone, scope, input, asked) { chosen ->
                val warned = _sheet.value?.warnedThisSave == true
                _sheet.value = null
                if (chosen != null) book(place, chosen, warned = warned)
            }
        }
    }

    // MARK: - Book yourself in's hours page (iOS `ManagerSelfBookingEntryView`)

    /** "FULL DAY", "AM" or "PM": the slot, with its own times (iOS `presetButton`). */
    fun hoursSlot(slot: String) {
        val preset = (_ui.value as? BookLabourUi.Ready)?.hours?.presets?.firstOrNull { it.slot == slot } ?: return
        setHours(closesWheel = true) { it.copy(slot = slot, start = preset.start, end = preset.end) }
    }

    /** Start or End tapped: its wheel opens (again: it closes). */
    fun hoursField(field: TimeField) = clockField(field)

    /** The Start wheel moved: custom hours now, as iOS. */
    fun hoursStart(minutes: Int) = setHours { it.copy(slot = null, start = BookingEditorController.clock(minutes)) }

    /** The End wheel moved: custom hours now, as iOS. */
    fun hoursEnd(minutes: Int) = setHours { it.copy(slot = null, end = BookingEditorController.clock(minutes)) }

    /** A rate on "Overtime rate" (iOS `BookingCreateOvertimeRateField`). */
    fun hoursRate(rate: Double) {
        val snap = snapshot ?: return
        scope.launch {
            val kept = own.rateKept(snap, rate) ?: return@launch post(BookLabourAlert.RulesUnavailable)
            setHours { it.copy(rate = kept.value) }
        }
    }

    /** One change on the hours as last set (not as last drawn), or, before any, on the hours the page opened with. */
    private fun setHours(closesWheel: Boolean = false, change: (BookYourselfSet) -> BookYourselfSet) {
        draft.update { d ->
            if (!selfBooking || d.step !is BookLabourStep.Slot || d.saving) return@update d
            val shown = ownShown
            val base = d.own ?: shown ?: return@update d
            d.copy(
                own = change(base).copy(midnight = base.midnight || shown?.midnight == true),
                ownError = null,
                clockField = if (closesWheel) null else d.clockField,
            )
        }
    }

    /** Set while Save booking asks the rulebook, so a second tap books nothing more. */
    @Volatile private var ownSaving = false

    /**
     * "Save booking" (iOS `validateAndSave`): a named slot is booked as it is; custom hours once `customHoursBookingFields`
     * takes them (else its words show on the page) and the unpaid-break question, when the rulebook asks it, is answered.
     */
    fun hoursSave() {
        val d = draft.value
        val step = d.step as? BookLabourStep.Slot ?: return
        val snap = snapshot ?: return
        val set = d.own ?: ownShown ?: return
        if (!selfBooking || d.saving || ownSaving || _ownAsk.value != null) return
        ownSaving = true
        scope.launch {
            try {
                when (val answer = own.save(snap, set)) {
                    BookYourselfSave.RulesUnavailable -> post(BookLabourAlert.RulesUnavailable)
                    is BookYourselfSave.Refused -> draft.update { if (it.step == step) it.copy(ownError = answer.message) else it }
                    is BookYourselfSave.Ask -> {
                        ownHeld = step.place to answer.hours
                        _ownAsk.value = answer.ask
                        // Feedback guide §4 `warningShown`: the unpaid-break warning stops this save.
                        Feedback.play(FeedbackEvent.WARNING_SHOWN)
                    }
                    is BookYourselfSave.Book -> book(step.place, answer.hours, namedSlot = answer.namedSlot)
                }
            } finally {
                ownSaving = false
            }
        }
    }

    @Volatile private var ownHeld: Pair<BookLabourPlace, ScheduleHoursChoice>? = null

    private fun takeHeld(): Pair<BookLabourPlace, ScheduleHoursChoice>? {
        val held = ownHeld
        ownHeld = null
        _ownAsk.value = null
        return held
    }

    /** "Keep the break": booked as asked. The question already played `warningShown`. */
    fun hoursKeepBreak() {
        takeHeld()?.let { (place, hours) -> book(place, hours, warned = true) }
    }

    /** "Pay the full day": booked with the unpaid break off. */
    fun hoursPayFullDay() {
        takeHeld()?.let { (place, hours) -> book(place, hours.copy(breakRemoved = true), warned = true) }
    }

    /** "Go back and change the hours": nothing is saved. */
    fun hoursGoBack() {
        takeHeld()
    }

    private var customWordCache: String? = null

    /** The `BOOKING_TIME_SLOTS` word custom hours are stored as (`namedSlotKind` "CUSTOM"). Null: no answer. */
    private suspend fun customWord(): String? {
        customWordCache?.let { return it }
        val words = engine.constantStrings(BOOKING_TIME_SLOTS) ?: return null
        for (word in words) if (engine.namedSlotKind(word) == CUSTOM_KIND) return word.also { customWordCache = it }
        return null
    }

    // MARK: - Save

    /**
     * The party booked at [place] for [hours] (iOS `savePartyBookings`): the multi-person check again (a booking may have
     * arrived since Continue), then the save plan; rows to decide open "Check these days", else it saves.
     */
    private fun book(place: BookLabourPlace, hours: ScheduleHoursChoice, namedSlot: String? = null, warned: Boolean = false) {
        val tapped = draft.value
        if (tapped.saving || finished) return
        if (partyOf(snapshot ?: return, tapped).isEmpty()) return
        draft.update { it.copy(saving = true) }
        launchSave {
            val stop = { alert: BookLabourAlert -> draft.update { it.copy(saving = false) }; if (pageOpen()) post(alert) else refusedAfterLeaving(LateReason.Booking) }
            // Another page's save may still be writing: the bookings are read once they hold what it kept, so none is made twice.
            val snap = storedHolding(saver.waitForEarlierSaves(session)) ?: return@launchSave stop(BookLabourAlert.RulesUnavailable)
            val party = partyOf(snap, tapped)
            if (party.isEmpty()) return@launchSave stop(BookLabourAlert.RulesUnavailable)
            // With some of them saved here already, the plan below asks the same of everybody, but for whom this page has saved.
            if (party.size > 1 && tapped.savedHere == null) {
                val blocks = source.blocks(snap, party) ?: return@launchSave stop(BookLabourAlert.BlocksUnavailable)
                if (blocks.isNotEmpty()) return@launchSave stop(BookLabourAlert.Blocked(blocks.map { it.name }, blocks.first().message))
            }
            // RULEBOOK §4.3: one request never mixes weekdays and weekend days (`bookingDaysMixWeekdayAndWeekend`), and a
            // named slot must be offered on every day booked (`allowedTimeSlotsOnDay` for each). Asked again here, on the
            // days as saved, whatever the page showed.
            when (source.daysMixed(snap)) {
                null -> return@launchSave stop(BookLabourAlert.RulesUnavailable)
                true -> return@launchSave stop(engine.weekendWeekdayMixMessage()?.let { BookLabourAlert.DaysRefused(it) } ?: BookLabourAlert.RulesUnavailable)
                false -> Unit
            }
            if (namedSlot != null) {
                val offered = source.slots(snap) ?: return@launchSave stop(BookLabourAlert.RulesUnavailable)
                // Not offered on some day although the days do not mix: the rulebook gives no words for that, so the
                // screen says it could not get the rules rather than guess (nothing is saved).
                if (namedSlot !in offered) return@launchSave stop(BookLabourAlert.RulesUnavailable)
            }
            when (source.covered(snap)) {
                null -> return@launchSave stop(BookLabourAlert.RulesUnavailable)
                false -> return@launchSave stop(BookLabourAlert.StillLoading)
                true -> Unit
            }
            // What was answered for this same booking (the same people too) before it was refused stays; an answer that no longer
            // holds is asked again.
            val answered = lastAsked?.takeIf { it.place == place && it.hours == hours && it.isFor(party) }?.decisions.orEmpty()
            val input = inputOf(snap, party, place, hours, answered) ?: return@launchSave stop(BookLabourAlert.RulesUnavailable)
            val plan = saver.plan(input, session.timeZone) ?: return@launchSave stop(BookLabourAlert.RulesUnavailable)
            if (plan.blocks.isNotEmpty()) return@launchSave stop(BookLabourAlert.Blocked(plan.blocks.map { it.name }, plan.blocks.first().message))
            val asked = Pending(party, place, hours, answered, PlannedOn(snap, input.existing, plan), warned)
            // Book yourself in on one day that already holds one of the viewer's manager schedule bookings: asked first
            // (iOS `runBookingFlow`; the rulebook's `secondBookingPrompt` decides, and says no when the plan already
            // shows the day as an orange row or an exact repeat). Before the leave rows, as iOS asks before its leave gate.
            if (selfBooking) {
                val promptInput = input.secondBookingPromptInput(snap.jobs)
                if (promptInput != null) {
                    val prompt = engine.secondBookingPrompt(promptInput) ?: return@launchSave stop(BookLabourAlert.RulesUnavailable)
                    val asking = prompt.value
                    if (asking?.ask == true) {
                        val add = engine.secondBookingAddLabel() ?: return@launchSave stop(BookLabourAlert.RulesUnavailable)
                        val cancel = engine.secondBookingCancelLabel() ?: return@launchSave stop(BookLabourAlert.RulesUnavailable)
                        draft.update { it.copy(saving = false) }
                        // Nobody sees the question: nothing is saved, and the app says so.
                        if (!pageOpen()) return@launchSave refusedAfterLeaving(LateReason.Booking)
                        secondHeld = Planned(snap, input) to asked
                        _second.value = SecondBookingAskUi(asking.title, asking.message, add, cancel)
                        return@launchSave
                    }
                }
            }
            proceed(Planned(snap, input), asked)
        }
    }

    /**
     * A Save's work before it writes. The page left and opened again meanwhile ends it: nothing is saved then (this visit's
     * bookings are no longer kept up to date), and the app says so.
     */
    private fun launchSave(work: suspend CoroutineScope.() -> Unit) {
        scope.launch {
            try {
                work()
            } catch (stopped: CancellationException) {
                if (!isActive) refusedAfterLeaving(LateReason.Booking)
                throw stopped
            }
        }
    }

    /** What [party] is planned and saved from, told who this page has saved already. Null: no answer. */
    private suspend fun inputOf(
        snap: BookLabourSnapshot, party: List<BookLabourCandidate>, place: BookLabourPlace, hours: ScheduleHoursChoice, decisions: Map<String, BookingConflictAnswer>,
    ): BookingSaveInput? = source.input(snap, session, party, place, hours, decisions, saver)?.copy(savedHere = draft.value.savedHere)

    /** The newest bookings, once they hold what the saves before have just kept ([kept]). */
    private suspend fun storedHolding(kept: Set<String>): BookLabourSnapshot? = stored.holding(kept) { listOf(it.labour, it.schedule) }

    /** Rows to decide open "Check these days"; with none, it saves. */
    private suspend fun proceed(planned: Planned, asked: Pending) {
        if (asked.planned?.plan?.unresolvedRequestIds?.isNotEmpty() == true) {
            draft.update { it.copy(saving = false) }
            if (!pageOpen()) return refusedAfterLeaving(LateReason.Booking)
            pending.value = asked
            // Feedback guide §4 `warningShown` (iOS `BookingConflictGate.runChoices`): the list stops this save, one
            // haptic a save.
            if (!asked.warned) Feedback.play(FeedbackEvent.WARNING_SHOWN)
            return
        }
        draft.update { it.copy(saving = true) }
        save(asked, planned)
    }

    /** "Add booking" on "Another booking this day": the booking goes on as planned (iOS `onConfirm: commit`). */
    fun confirmSecondBooking() {
        val held = secondHeld ?: return
        if (draft.value.saving) return
        secondHeld = null
        _second.value = null
        launchSave { proceed(held.first, held.second) }
    }

    /** "Cancel" on "Another booking this day": nothing is saved; the slots stay. */
    fun cancelSecondBooking() {
        secondHeld = null
        _second.value = null
    }

    /** The list for [p] on the bookings [snap] holds. The one before it stays up while the rulebook is asked. */
    private suspend fun presentCheck(p: Pending, snap: BookLabourSnapshot, on: Boolean): BookLabourCheckUi? {
        val planned = p.planned?.takeIf { it.snapshot === snap } ?: run {
            // Being downloaded again: the list waits, with Book off.
            if (source.covered(snap) == false) return _check.value?.copy(canBook = false)
            val input = inputOf(snap, partyOf(snap, p), p.place, p.hours, p.decisions)
            input?.let { saver.plan(it, session.timeZone) }?.let { PlannedOn(snap, input.existing, it) }
        } ?: return closeCheck(p, BookLabourAlert.RulesUnavailable)
        val plan = planned.plan
        // Somebody of several is booked that day by now: the list has no row for it, so it is said as Save says it.
        if (plan.blocks.isNotEmpty()) return closeCheck(p, BookLabourAlert.Blocked(plan.blocks.map { it.name }, plan.blocks.first().message))
        // A colleague has made this very booking by now: nothing to ask and nothing to book, so it is said as Save says it.
        if (plan.rows.isEmpty() && !plan.canBook) return closeCheck(p, nothingLeft(plan))
        // Whoever is booked by now has left the list of the unbooked, never this one.
        val names = (snap.candidates + partyOf(snap, p)).associate { it.userId to it.name }
        // The working hours the orange row's times are read in (as Schedule booking passes them to `bookingClashRowText`).
        val policyState = ScheduleBookingModel.workingHours(snap.settings)
        val rows = policyState?.let { planRows(engine, plan, names, planned.existing, snap.jobs, it) } ?: return closeCheck(p, BookLabourAlert.RulesUnavailable)
        return BookLabourCheckUi(
            rows = rows,
            canBook = plan.canBook && plan.unresolvedRequestIds.isEmpty() && plan.blocks.isEmpty(),
            heading = engine.bookingConflictsHeading() ?: return null,
            replaceLabel = engine.bookingReplaceLabel() ?: return null,
            replaceHelp = engine.bookingReplaceHelp() ?: return null,
            replaceChosenText = engine.bookingReplaceChosenText() ?: return null,
            replaceEnabled = on || engine.offlineAvailability(REPLACE_ACTION) == OfflineAvailability.ALLOWED_OFFLINE,
            bookedLegend = engine.bookingAlreadyBookedLabel() ?: return null,
        )
    }

    /** "Check these days" closes with [why]; its answers stay for the next press. Nothing when it is no longer the list asked about. */
    private fun closeCheck(p: Pending, why: BookLabourAlert): BookLabourCheckUi? {
        if (pending.compareAndSet(p, null)) {
            lastAsked = p
            if ((why as? BookLabourAlert.Outcome)?.report?.outcome?.clearsSelection == true) booked = true
            post(why)
        }
        return null
    }

    /** What a save of [plan], which books nothing, comes to: the rulebook's `bookingSaveOutcome`, as [BookingSaver] asks it. Nothing is written. */
    private suspend fun nothingLeft(plan: BookingSavePlan): BookLabourAlert {
        val text = engine.bookingSaveOutcome(emptyList(), plan.everyClashingDayDropped)?.value ?: return BookLabourAlert.RulesUnavailable
        return BookLabourAlert.Outcome(BookingSaveReport(BookingSaveOutcome.Finished(text)))
    }

    /**
     * ✓, ✕ or Replace on a row of "Check these days", with the bookings it showed. Kept at once, so a tap on another row adds to
     * it; the plan is then asked again ([presentCheck]) and says what holds.
     */
    fun decide(requestId: String, answer: BookingConflictAnswer) =
        pending.update { p -> p?.copy(decisions = p.decisions + (requestId to answer), planned = null) }

    /** "Book" on "Check these days": the people it lists, also when the page is on somebody else once an earlier save has ended. */
    fun bookChecked() {
        val p = pending.value ?: return
        if (_check.value?.canBook != true || draft.value.saving) return
        draft.update { it.copy(saving = true) }
        pending.value = null
        launchSave { save(p) }
    }

    /** Cancel on "Check these days": nothing is saved; the slots stay. */
    fun cancelCheck() {
        pending.value = null
        lastAsked = null
    }

    /** Saves [p]; [planned]: what its plan was asked about, saved as it is when the bookings are still those. */
    private suspend fun save(p: Pending, planned: Planned? = null) {
        val page = currentCoroutineContext()
        lastAsked = p
        var saved: BookingSaveInput? = null
        var savedOn: BookLabourSnapshot? = null
        // Opened again before its turn, so nothing was saved: no answer of the rulebook's was missing.
        var left = false
        // Once started, the per-day writes finish even if the page closes (Back) meanwhile: never half a save.
        val report = withContext(NonCancellable) {
            saver.save(session) { kept ->
                // Left before its turn, or while its list was waited for: nothing is saved on bookings no longer kept up to date.
                left = !page.isActive
                if (left) return@save null
                val snap = storedHolding(kept)
                left = !page.isActive
                if (left) return@save null
                val input = when {
                    snap == null -> null
                    planned != null && planned.snapshot === snap -> planned.input
                    else -> inputOf(snap, partyOf(snap, p), p.place, p.hours, p.decisions)
                }
                saved = input
                savedOn = snap
                input
            }
        }
        Feedback.play(FeedbackDecision.bookingSave(report))
        // Back meanwhile: what was not saved is said over the app, with the reason. A page opened since is another visit's, so it
        // is left alone (it does not close).
        if (!(page.isActive && pageOpen())) {
            (if (left) LateReason.Booking else report.lateReason(engine))?.let(refusedAfterLeaving)
            return
        }
        val input = saved ?: run {
            draft.update { it.copy(saving = false) }
            return post(BookLabourAlert.RulesUnavailable)
        }
        val outcome = report.outcome
        // Set before Save works again, so no tap falls between the two.
        val closesNow = outcome.closesScreen && outcome.kind == BookingSaveOutcomeText.CONFIRMED
        if (closesNow) finished = true
        draft.update { it.copy(saving = false, savedHere = report.savedHere ?: it.savedHere) }
        if (outcome is BookingSaveOutcome.NotReady) {
            // The plan changed under the booker: its rows show again (nothing written).
            pending.value = p.copy(planned = savedOn?.let { PlannedOn(it, input.existing, outcome.plan) })
            return
        }
        if (outcome.clearsSelection || report.savedHere != null) booked = true
        // The rulebook's outcome (`bookingSaveOutcome`, owner ruling 16 Dec: the rulebook before the iPhone): only a
        // confirmed save closes at once (no "Booking Confirmed" message, as iOS Book labour). Every other kind (Pending
        // sync, a refusal, nothing to save) shows its words first; OK closes the screen when `closesScreen` says so: not with
        // anybody refused, and the next press then books the rest (RULEBOOK §37, 1.200.0).
        if (closesNow) return onClose(true)
        post(BookLabourAlert.Outcome(report))
    }

    /** The current alert was dismissed ([closes]: an outcome's OK closes the screen). */
    fun alertDone(closes: Boolean = false) {
        val done = _alert.value
        _alert.value = alerts.removeFirstOrNull()
        if (_alert.value != null) return
        if (done is BookLabourAlert.Outcome && closes) finish(booked)
    }

    /** Closes the page after a save's message: from here on Save books nothing more, however long the page takes to go. */
    private fun finish(booked: Boolean) {
        finished = true
        onClose(booked)
    }

    private fun post(alert: BookLabourAlert) {
        if (_alert.value == null) _alert.value = alert else alerts.addLast(alert)
    }

    companion object {
        private const val REPLACE_ACTION = "booking.replace"
        private const val BOOKING_TIME_SLOTS = "BOOKING_TIME_SLOTS"
        private const val CUSTOM_KIND = "CUSTOM"
        private const val PROJECTS = "projects"
        private const val SMALL_WORKS = "smallWorks"

        /** `ManagerLocationType` values for a job. */
        private const val PROJECT_LOCATION = "project"
        private const val SMALL_WORK_LOCATION = "small_work"

        /** The request id of [userId] on [dayKey] ([BookLabourData.requestId]). */
        fun requestId(userId: String, dayKey: String) = BookLabourData.requestId(userId, dayKey)
    }
}
