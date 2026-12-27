package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.offline.SyncSummaryBooking
import us.projectplanner.android.rulebook.BookLabourDraft
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.rulebook.BookingConflictAnswer
import us.projectplanner.android.rulebook.addCalendarDayKeys
import us.projectplanner.android.rulebook.MultiPersonBookingBlock
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SchedulablePersonRow
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.allowedTimeSlotsOnDay
import us.projectplanner.android.rulebook.bookLabourCandidates
import us.projectplanner.android.rulebook.bookLabourOperativeDraft
import us.projectplanner.android.rulebook.bookableJobs
import us.projectplanner.android.rulebook.bookingDaysMixWeekdayAndWeekend
import us.projectplanner.android.rulebook.bookingBookedByText
import us.projectplanner.android.rulebook.canBookOtherLocationsFor
import us.projectplanner.android.rulebook.canScheduleOperatives
import us.projectplanner.android.rulebook.customHoursPrefillForDays
import us.projectplanner.android.rulebook.enabledScheduleLocations
import us.projectplanner.android.rulebook.englishDayKeyText
import us.projectplanner.android.rulebook.isJobManagerEach
import us.projectplanner.android.rulebook.multiPersonBookingBlocks
import us.projectplanner.android.rulebook.projectLocalityTexts
import us.projectplanner.android.rulebook.rosterPeople
import us.projectplanner.android.rulebook.schedulablePeople
import us.projectplanner.android.rulebook.selfBookingPlaceSearch
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.timesheetChangeDayLabel
import us.projectplanner.android.rulebook.warningScopeFor
import us.projectplanner.android.rulebook.warningScopeListsUnbookedLabour
import us.projectplanner.android.rulebook.weekendBookingNotes
import us.projectplanner.android.rulebook.worksListMembership
import us.projectplanner.android.rulebook.worksListSearch

/**
 * One person Book labour offers (iOS `BookLabourCandidate`).
 *
 * @property userId the person's `users` account: the list's key and, for a manager schedule booking, the person booked.
 * @property name `bookLabourCandidates`' `displayName`.
 * @property roleChips `bookLabourCandidates`' `roleChips` (`personRoleChips`: "Operative", else "Manager" / "Admin", else
 *   "User").
 * @property trade `bookLabourCandidates`' `tradeDisplay`; null with none.
 * @property labour `bookLabourCandidates`' `bookedAs` is "operative": booked onto a job through `bookings` (iOS
 *   `usesOperativeProjectBookings`); else through `managerSiteBookings`.
 * @property labourPersonId for labour, `bookLabourCandidates`' `bookingOperativeId` (their Operatives row, else their
 *   account); else null. `bookingPersonIdForWrite` files it at save.
 * @property personIds every id their bookings may be stored under (`schedulablePeople`' `bookingIds` of their account,
 *   with the account and the booking id).
 * @property leaveCover set when the person is listed for "Half-day unbooked".
 */
data class BookLabourCandidate(
    val userId: String,
    val name: String,
    val roleChips: List<String>,
    val trade: String?,
    val labour: Boolean,
    val labourPersonId: String?,
    val personIds: List<String>,
    val leaveCover: BookLabourLeaveCover? = null,
)

/**
 * A "Half-day unbooked" listing: the rulebook row's [line] ("AM annual leave · book the PM 11:45–16:00") and the custom
 * hours to open on (`bookLabourCandidates`' `leaveCover.hours`; null times when it gave none).
 */
data class BookLabourLeaveCover(val line: String, val start: String?, val end: String?)

/** A place that is not a job (`enabledScheduleLocations`): Office, Working from home, Site survey, a custom item. */
data class BookLabourLocation(val id: String, val title: String, val locationType: String, val customLocationName: String?)

/** Where the party is booked: a job ([job] with its collection) or a place from [BookLabourLocation]. */
data class BookLabourPlace(
    /** `project`, `small_work`, `office`, `working_from_home`, `site_survey` or `custom` (`ManagerLocationType`). */
    val locationType: String,
    /** "C1 One", "Office", the custom item's name: the request's place words ("Not synced"). */
    val title: String,
    val job: JsonObject? = null,
    /** `projects` or `smallWorks` for a job. */
    val jobCollection: String? = null,
    val customLocationName: String? = null,
)

/** What the search on Book yourself in's first page keeps (`selfBookingPlaceSearch`): the page's own rows, in its order. */
data class BookLabourPlaceSearch(
    val locations: List<BookLabourLocation>,
    /** The viewer's own of [projects] and [smallWorks]. */
    val ownProjects: List<JsonObject>,
    val ownSmallWorks: List<JsonObject>,
    /** The rulebook's words with none of the viewer's own jobs left; null while there is one. */
    val ownJobsMessage: String?,
    val projects: List<JsonObject>,
    val smallWorks: List<JsonObject>,
    /** "2 active". */
    val projectsCountText: String,
    val smallWorksCountText: String,
)

/** A job the viewer manages: its [collection] (`projects` or `smallWorks`) and [id]; one id can be a job in each. */
data class ManagedJob(val collection: String, val id: String)

/** Everything Book labour reads for one day (Book yourself in: for its days), as last loaded. */
data class BookLabourSnapshot(
    /** The day, or the first of [dayKeys]. */
    val dayKey: String,
    /**
     * `englishDayKeyText(dayKey, "weekdayDayShortMonth")`: "Wednesday 16 Dec" (iOS `bookFlowDayLine`); Book yourself in
     * says "16 Dec 2026" (`dayShortMonthYear`). For several days
     * (Book yourself in's "Book more than one day"), each day's `timesheetChangeDayLabel` ("Wed 16 Dec"), comma-separated.
     */
    val dayLine: String,
    val now: Long,
    val organization: JsonObject,
    /** `dailyOverviewSettings` for the day: `payrollPolicy` and `payrollPolicyState`. */
    val settings: JsonObject,
    val candidates: List<BookLabourCandidate>,
    val locations: List<BookLabourLocation>,
    /** `bookableJobs` of each list (`worksListMembership` `projects` / `smallWorks`), in the rulebook's order. */
    val projects: List<JsonObject>,
    val smallWorks: List<JsonObject>,
    val viewer: JsonObject,
    val users: List<JsonObject>,
    val operatives: List<JsonObject>,
    val managers: List<JsonObject>,
    val jobs: List<JsonObject>,
    val labour: Live.Rows,
    val schedule: Live.Rows,
    val leave: List<JsonObject>,
    val storedUsers: List<StoredDocument>,
    val storedOperatives: List<StoredDocument>,
    val downloadUnanswered: Boolean = false,
    val fromCache: Boolean = false,
    val failedSources: Int = 0,
    /**
     * Book yourself in only: the bookable jobs the viewer manages (`isJobManager(viewer, job, managers)`), for "My projects
     * and small works" (iOS `myManagedProjects` / `myManagedSmallWorks`, a list for each). Empty for Book labour.
     */
    val managedJobs: Set<ManagedJob> = emptySet(),
    /** Every day booked, sorted: [dayKey] alone, or Book yourself in's days ("Book more than one day"). */
    val dayKeys: List<String> = listOf(dayKey),
    /** `dailyOverviewSettings` of each of [dayKeys] (each day priced under its own working hours). */
    val daySettings: Map<String, JsonObject> = mapOf(dayKey to settings),
    /** The small works whose id one of the [jobs] has too ([Live.Rows.twinSmallWorks]), for a booking on one of them ([jobOfBooking]). */
    val twinSmallWorks: List<JsonObject> = emptyList(),
    /** Nobody to book, and the people list was not read ([NotRead]). */
    val peopleUnread: NotRead? = null,
    /** No [jobs] at all, and they were not read. */
    val jobsUnread: NotRead? = null,
    /** The server has not said yet what is booked on the days asked for ([BookingsWait]): somebody without a clash here may have one. */
    val awaitingServer: Boolean = false,
)

sealed interface BookLabourState {
    data object Loading : BookLabourState
    data object RulesUnavailable : BookLabourState

    /** `canScheduleOperatives` is false: Book labour is for admins and managers (iOS `canOpenJobScheduling` gate). */
    data object NotAllowed : BookLabourState

    /**
     * The viewer's warning scope cannot list unbooked labour (`warningScopeListsUnbookedLabour` false: a job scope that
     * does not read every booking): "You can't see unbooked labour for the whole company", never "Everyone is booked"
     * (web `bookLabourListPhase` `noAccess`).
     */
    data object NoAccess : BookLabourState
    data class Ready(val snapshot: BookLabourSnapshot) : BookLabourState
}

/** What Book labour reads and asks (a fake in its tests). [BookLabourData] is the app's. */
interface BookLabourSource {
    fun state(): Flow<BookLabourState>

    /** `canBookOtherLocationsFor(viewer, userIds)`. */
    suspend fun otherAllowed(snapshot: BookLabourSnapshot, userIds: List<String>): Boolean?

    /**
     * The named slots offered ("FULL DAY", "AM", "PM", "CUSTOM"): those `allowedTimeSlotsOnDay` offers on every one of
     * the days (Book yourself in's several days), in the first day's order. Null: no answer for some day.
     */
    suspend fun slots(snapshot: BookLabourSnapshot): List<String>?

    /** `bookingDaysMixWeekdayAndWeekend(dayKeys)`: the days mix weekdays and weekend days. Null: no answer. */
    suspend fun daysMixed(snapshot: BookLabourSnapshot): Boolean?

    /** `weekendBookingNotes` for the days (empty on weekdays). */
    suspend fun weekendNotes(snapshot: BookLabourSnapshot): List<String>?

    /** `customHoursPrefillForDays(dayKeys)`: the custom hours the Hours sheet opens on. */
    suspend fun prefill(snapshot: BookLabourSnapshot): Pair<String, String>?

    /** The bookings are downloaded back to the day and the day before (`bookingLoadStart`), and the server has answered them ([BookLabourSnapshot.awaitingServer]); null with no answer. */
    suspend fun covered(snapshot: BookLabourSnapshot): Boolean?

    /** `multiPersonBookingBlocks` for [people] on the day (empty for one person). */
    suspend fun blocks(snapshot: BookLabourSnapshot, people: List<BookLabourCandidate>): List<MultiPersonBookingBlock>?

    /** `worksListSearch(jobs, query)`. */
    suspend fun search(jobs: List<JsonObject>, query: String): List<JsonObject>?

    /**
     * Book yourself in's first page with [query] typed (`selfBookingPlaceSearch`): the company's places (only with [places],
     * for somebody who may book them), the viewer's own jobs and every bookable one. Null: no answer.
     */
    suspend fun placeSearch(snapshot: BookLabourSnapshot, places: Boolean, query: String): BookLabourPlaceSearch?

    /**
     * `bookLabourOperativeDraft` for one operative booked onto a job (the clock page, P215): the hours it opens on (the
     * "Half-day unbooked" gap, else after their bookings that day), or [set] once they changed them; the quick buttons,
     * the break toggle and the Existing / New / Total booked lines. Null: no answer.
     */
    suspend fun operativeDraft(snapshot: BookLabourSnapshot, person: BookLabourCandidate, set: BookLabourDraftSet?): BookLabourDraft?

    /** `projectLocalityText(job)` of each of [jobs], in order and all at once: null for one that had no answer, the others keep theirs. */
    suspend fun localities(jobs: List<JsonObject>): List<String?>

    /** The save plan's input: [people] booked at [place] for [hours] on the day, with [decisions]. Null: no answer. */
    suspend fun input(
        snapshot: BookLabourSnapshot,
        session: Session,
        people: List<BookLabourCandidate>,
        place: BookLabourPlace,
        hours: ScheduleHoursChoice,
        decisions: Map<String, BookingConflictAnswer>,
        saver: BookingSaving,
    ): BookingSaveInput?
}

/** The hours set on the clock page (`bookLabourOperativeDraft`'s `draft`): "HH:mm" times, the break and the rate. */
data class BookLabourDraftSet(val start: String, val end: String, val breakRemoved: Boolean, val rate: Double? = null) {
    fun json() = JsonObject(mapOf(
        "start" to JsonPrimitive(start),
        "end" to JsonPrimitive(end),
        "isBreakRemoved" to JsonPrimitive(breakRemoved),
        "otMultiplierOverride" to (rate?.let(::JsonPrimitive) ?: JsonNull),
    ))
}

/**
 * Book labour's data for one organisation day (slice S7; iOS `BookLabourFlowView` with its stores). Every rule is the
 * rulebook's:
 *
 * - **who may open it**: `canScheduleOperatives` (iOS `canOpenJobScheduling`).
 * - **who is listed, in what order, and how each is booked**: `bookLabourCandidates` (1.146.0, P214 / P216): the people
 *   with nothing booked and the "Half-day unbooked" rows, each as their bookable account, with their chips, trade,
 *   `bookedAs` and `bookingOperativeId`, in the viewer's warning scope. Every id their bookings may be under is their
 *   account's `schedulablePeople` `bookingIds` (P193). iOS builds the list in Swift (`buildCandidates`).
 * - **who may see the list**: `warningScopeFor` and `warningScopeListsUnbookedLabour`; a scope that cannot list unbooked
 *   labour gets [BookLabourState.NoAccess].
 * - **one operative on a job**: `bookLabourOperativeDraft` (P215), the clock page's hours.
 * - **where**: `enabledScheduleLocations` (organisation `settings.myScheduleOptions`), `canBookOtherLocationsFor`,
 *   `worksListMembership` + `bookableJobs`, `worksListSearch`, `projectLocalityText`.
 * - **the day**: `englishDayKeyText`, `dailyOverviewSettings`, `allowedTimeSlotsOnDay`, `weekendBookingNotes`,
 *   `customHoursPrefillForDays`; the save plan's context as Schedule booking builds it
 *   ([bookingPlanContext]).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BookLabourData(
    private val engine: RulebookEngine,
    private val sources: ScheduleSources,
    private val overview: DailyOverviewData,
    private val dayKey: String,
    private val storedUsers: Flow<List<StoredDocument>> =
        sources.org.storedRoster.map { it.rows.documents }.distinctUntilChanged(),
    /**
     * My Schedule's "Book yourself in" (iOS `ManagerSelfBookingLocationPickerSheet`): the viewer is the only person, always
     * booked as a manager schedule booking (`managerSiteBookings`, as iOS `runBookingFlow` writes for every place), the
     * jobs are `bookableJobs` for a manager site booking (RULEBOOK §21: "a manager site booking for My Schedule"), and
     * nobody else is listed. The same gate as Book labour (`canScheduleOperatives`, the manager view of My Schedule).
     */
    private val selfBooking: Boolean = false,
    /**
     * Book yourself in's days (iOS `daysToBook`: the days picked with "Book more than one day", else the day shown),
     * sorted, [dayKey] the first. One request per day, each priced under that day's working hours, as Schedule booking
     * books several days. Book labour books [dayKey] alone.
     */
    private val bookDayKeys: List<String> = listOf(dayKey),
    /** The people a warning named, under any of their ids: listed first (iOS `BookLabourFlowView(focusedUserIds:)`). */
    private val focusedUserIds: List<String> = emptyList(),
) : BookLabourSource {
    private val days: List<String> = if (selfBooking) (bookDayKeys + dayKey).distinct().sorted() else listOf(dayKey)
    private val org = sources.org
    private val zone get() = sources.zone

    override fun state(): Flow<BookLabourState> {
        val inputs: List<Flow<Any?>> = listOf(
            overview.day(dayKey), org.viewer, sources.bookings, sources.managerBookings, storedUsers, org.downloadStartUnanswered,
            org.operatives, sources.midnight, sources.stillAwaited,
        )
        return combine(inputs) { it.toList() }
            .mapLatest { build(it) }
            .startedAgain(org.asked) { it == BookLabourState.RulesUnavailable }
            .distinctUntilChanged()
    }

    @Suppress("UNCHECKED_CAST")
    private suspend fun build(values: List<Any?>): BookLabourState {
        val unavailable = BookLabourState.RulesUnavailable
        val day = when (val d = values[0] as DailyOverviewState) {
            DailyOverviewState.Loading -> return BookLabourState.Loading
            DailyOverviewState.RulesUnavailable -> return unavailable
            // Who still needs booking is asked of both booking lists: it waits for them (`dailyOverviewMayPublish`).
            is DailyOverviewState.Ready -> if (d.mayPublish) d else return BookLabourState.Loading
        }
        val read = when (val v = values[1] as ViewerState) {
            ViewerState.Loading -> return BookLabourState.Loading
            ViewerState.RulesUnavailable -> return unavailable
            is ViewerState.Ready -> v.viewer
        }
        val lists = listOf(values[2] as Live?, values[3] as Live?, values[6] as Live?)
        if (lists.any { it is Live.RulesUnavailable }) return unavailable
        val (labour, schedule, operatives) = ScheduleSources.ready(*lists.toTypedArray()) ?: return BookLabourState.Loading
        // RULEBOOK §2 `canScheduleOperatives`: an operative never gets into Book labour, whatever way in.
        if (!(engine.canScheduleOperatives(sources.session.userDocument) ?: return unavailable)) return BookLabourState.NotAllowed
        val stored = values[4] as List<StoredDocument>
        val downloadUnanswered = values[5] as Boolean
        val now = values[7] as Long
        val organization = day.organization ?: return BookLabourState.Loading
        val daySettings = sources.settings(organization, days, now) ?: return unavailable
        val settings = daySettings[dayKey] ?: return unavailable
        if (days.any { it !in daySettings }) return unavailable
        val dayLine = if (days.size == 1) {
            engine.englishDayKeyText(dayKey, if (selfBooking) SELF_DAY_LINE else DAY_LINE) ?: return unavailable
        } else {
            days.map { engine.timesheetChangeDayLabel(it) ?: return unavailable }.joinToString(", ")
        }

        val candidates = if (selfBooking) self(read, stored, operatives.stored) ?: return unavailable else {
            // Who may see the list is the scope's (P214); booking yourself lists nobody else.
            when (val listed = candidates(day, settings, read, labour, schedule, stored, operatives.stored)) {
                null -> return unavailable
                Listed.NoAccess -> return BookLabourState.NoAccess
                is Listed.People -> listed.people
            }
        }

        val options = (organization["settings"] as? JsonObject)?.get("myScheduleOptions") as? JsonObject
        val locations = engine.enabledScheduleLocations(options)?.map { row ->
            BookLabourLocation(
                id = row.text("id") ?: return unavailable,
                title = row.text("title") ?: return unavailable,
                locationType = row.text("locationType") ?: return unavailable,
                customLocationName = row.text("customLocationName"),
            )
        } ?: return unavailable

        val context = JsonObject(mapOf(
            "managers" to JsonArray(day.managers),
            "operatives" to JsonArray(day.operatives),
            "bookings" to JsonArray(labour.items),
            "managerSiteBookings" to JsonArray(schedule.items),
            "tasks" to JsonArray(emptyList()),
            "deadlineJobIds" to JsonArray(emptyList()),
            "bookingCollection" to JsonPrimitive(if (selfBooking) BookingCollection.MANAGER_SCHEDULE else BookingCollection.LABOUR),
        ))
        val viewer = read.viewer
        val projects = engine.bookableJobs(engine.worksListMembership(day.everyJob, PROJECTS) ?: return unavailable, viewer, context) ?: return unavailable
        val smallWorks = engine.bookableJobs(engine.worksListMembership(day.everyJob, SMALL_WORKS) ?: return unavailable, viewer, context) ?: return unavailable
        val managedJobs = if (!selfBooking) emptySet() else {
            // `isJobManager` reads `managers` rows as `{ id, email }` (as the variation tracker passes them).
            val catalogue = day.managers.map { JsonObject(mapOf("id" to (it["id"] ?: JsonNull), "email" to (it["email"] ?: JsonNull))) }
            // Every job in one go, not a question to the rules for each job (known issue #1421).
            val jobs = listOf(PROJECTS to projects, SMALL_WORKS to smallWorks)
                .flatMap { (collection, list) -> list.mapNotNull { job -> job.text("id")?.let { ManagedJob(collection, it) to job } } }
            val manages = engine.isJobManagerEach(viewer, jobs.map { it.second }, catalogue) ?: return unavailable
            jobs.filterIndexed { n, _ -> manages[n] }.mapTo(LinkedHashSet()) { it.first }
        }
        return BookLabourState.Ready(BookLabourSnapshot(
            dayKey = dayKey,
            dayLine = dayLine,
            now = now,
            organization = organization,
            settings = settings,
            candidates = candidates,
            locations = locations,
            projects = projects,
            smallWorks = smallWorks,
            viewer = viewer,
            users = day.users,
            operatives = day.operatives,
            managers = day.managers,
            jobs = day.jobs,
            labour = labour,
            schedule = schedule,
            leave = day.holidays,
            storedUsers = stored,
            storedOperatives = operatives.stored,
            downloadUnanswered = downloadUnanswered,
            fromCache = day.fromCache || labour.fromCache || schedule.fromCache,
            failedSources = day.failedSources + labour.failedSources + schedule.failedSources,
            managedJobs = managedJobs,
            dayKeys = days,
            daySettings = days.associateWith { daySettings.getValue(it) },
            twinSmallWorks = day.twinSmallWorks,
            peopleUnread = day.usersUnread,
            jobsUnread = day.jobsUnread,
            awaitingServer = (values[8] as BookingsWait).awaits(labour, schedule),
        ))
    }

    /**
     * Book yourself in: the viewer as the one person (iOS `runBookingFlow`'s `uid`). They are filed under their account
     * (`userId`) as a manager schedule booking, and their bookings are found under every id `bookingIdsForAccount` gives
     * (RULEBOOK §10, [ReadViewer.allOwnBookingIds]). The name is their `schedulablePeople` row's, else
     * `bookingBookedByText` (the name a booking stores for its booker). Null: no answer.
     */
    private suspend fun self(read: ReadViewer, storedUsers: List<StoredDocument>, storedOperatives: List<StoredDocument>): List<BookLabourCandidate>? {
        val uid = sources.session.uid
        fun withIds(list: List<StoredDocument>) = list.map { JsonObject(it.data + ("id" to JsonPrimitive(it.id))) }
        val people = engine.schedulablePeople(withIds(storedOperatives), withIds(storedUsers), null, emptyList()) ?: return null
        var person: SchedulablePersonRow? = null
        for (candidate in people) {
            if (sources.sameId(candidate.userId, uid) ?: return null) { person = candidate; break }
        }
        val name = person?.name ?: engine.bookingBookedByText(sources.session.user) ?: return null
        return listOf(
            BookLabourCandidate(
                userId = uid,
                name = name,
                // Book yourself in shows no chips (its first page is where to book).
                roleChips = emptyList(),
                trade = null,
                labour = false,
                labourPersonId = null,
                personIds = (read.allOwnBookingIds + uid).distinct(),
            ),
        )
    }

    /** Book labour's list: the people, or that the viewer's scope cannot list unbooked labour. */
    private sealed interface Listed {
        data object NoAccess : Listed
        data class People(val people: List<BookLabourCandidate>) : Listed
    }

    /**
     * The day's people to book (`bookLabourCandidates`, 1.146.0 P214 / P216), in the rulebook's order, within the
     * viewer's warning scope (`warningScopeFor`, as Warnings passes it). A scope that cannot list unbooked labour
     * (`warningScopeListsUnbookedLabour`) lists nobody: [Listed.NoAccess], as web's `bookLabourListPhase` (in 1.146.0 to
     * 1.148.0 no one who passes `canScheduleOperatives` gets such a scope; known issue #502). Every id a person's bookings may be under is their
     * account's `schedulablePeople` `bookingIds` (P193) with the account and the booking id the row gives. Null: no answer.
     */
    private suspend fun candidates(
        day: DailyOverviewState.Ready,
        settings: JsonObject,
        read: ReadViewer,
        labour: Live.Rows,
        schedule: Live.Rows,
        storedUsers: List<StoredDocument>,
        storedOperatives: List<StoredDocument>,
    ): Listed? {
        val roster = engine.bookingPersonInput(day.users, day.operatives) ?: return null
        val scope = engine.warningScopeFor(scopeInputFor(read, day.users, roster, day.jobs, day.managers)) ?: return null
        if (!(engine.warningScopeListsUnbookedLabour(scope) ?: return null)) return Listed.NoAccess
        val aliases = (engine.rosterPeople(day.users) ?: return null).userIdAliases ?: return null
        val rows = engine.bookLabourCandidates(JsonObject(mapOf(
            "dayKey" to JsonPrimitive(dayKey),
            "timeZone" to JsonPrimitive(zone),
            "users" to JsonArray(day.users),
            "operatives" to JsonArray(day.operatives),
            "bookings" to JsonArray(labour.items.map(DailyOverviewInput::withIsoDate)),
            "managerSiteBookings" to JsonArray(schedule.items.map(DailyOverviewInput::withIsoDate)),
            "holidays" to JsonArray(day.holidays),
            // `dailyOverviewSettings` reads the organisation's warning settings (`warningDetection`) for the day.
            "warningDetection" to JsonObject(mapOf(
                "includeWeekendsForUnbookedLabour" to (settings["includeWeekendsForUnbookedLabour"] ?: JsonNull),
                "excludedUserIdsFromUnbookedWarnings" to (settings["excludedUserIdsFromUnbookedWarnings"] ?: JsonArray(emptyList())),
                "weekendCoverage" to (settings["weekendCoverage"] ?: JsonNull),
            )),
            "payrollPolicy" to (settings["payrollPolicy"] ?: JsonNull),
            "payrollPolicyState" to (settings["payrollPolicyState"] ?: JsonNull),
            "scope" to scope,
            "userIdAliases" to aliases,
            "projects" to JsonArray(day.jobs),
            "focusedUserIds" to JsonArray(focusedUserIds.map(::JsonPrimitive)),
            "bankHolidayDayKeys" to JsonArray(day.bankHolidayDayKeys.map(::JsonPrimitive)),
        ))) ?: return null
        if (rows.isEmpty()) return Listed.People(emptyList())
        fun withIds(list: List<StoredDocument>) = list.map { JsonObject(it.data + ("id" to JsonPrimitive(it.id))) }
        val people = engine.schedulablePeople(withIds(storedOperatives), withIds(storedUsers), null, emptyList()) ?: return null
        return Listed.People(rows.map { row ->
            val labourRow = row.bookedAs == OPERATIVE_KIND
            // The `schedulablePeople` row holding the rulebook's account id among its ids (two logins on one email are one
            // row there, under either account), taken as given.
            val ids = people.firstOrNull { row.userId in it.bookingIds }?.bookingIds.orEmpty()
            BookLabourCandidate(
                userId = row.userId,
                name = row.displayName,
                roleChips = row.roleChips,
                trade = row.tradeDisplay,
                labour = labourRow,
                labourPersonId = row.bookingOperativeId.takeIf { labourRow },
                personIds = (ids + row.userId + row.bookingOperativeId).distinct(),
                leaveCover = row.leaveCover?.let { BookLabourLeaveCover(it.line, it.start, it.end) },
            )
        })
    }

    override suspend fun otherAllowed(snapshot: BookLabourSnapshot, userIds: List<String>): Boolean? =
        engine.canBookOtherLocationsFor(snapshot.viewer, userIds)

    override suspend fun slots(snapshot: BookLabourSnapshot): List<String>? {
        // Each day's own answer; a slot is offered only when every day's answer offers it.
        val perDay = snapshot.dayKeys.map { engine.allowedTimeSlotsOnDay(it, zone) ?: return null }
        return perDay.first().filter { slot -> perDay.all { slot in it } }
    }

    override suspend fun daysMixed(snapshot: BookLabourSnapshot): Boolean? =
        engine.bookingDaysMixWeekdayAndWeekend(snapshot.dayKeys, zone)

    /** Under the first day's working-hours state, as Schedule booking asks it for several days. */
    override suspend fun weekendNotes(snapshot: BookLabourSnapshot): List<String>? =
        engine.weekendBookingNotes(snapshot.settings["payrollPolicyState"] ?: JsonNull, snapshot.dayKeys, zone)

    override suspend fun prefill(snapshot: BookLabourSnapshot): Pair<String, String>? {
        val prefill = engine.customHoursPrefillForDays(snapshot.settings["payrollPolicyState"] ?: JsonNull, snapshot.dayKeys, zone)?.value ?: return null
        return (prefill.text("start") ?: return null) to (prefill.text("end") ?: return null)
    }

    override suspend fun covered(snapshot: BookLabourSnapshot): Boolean? =
        bookingsCover(engine, listOf(snapshot.labour.window, snapshot.schedule.window), snapshot.dayKeys, snapshot.downloadUnanswered, zone)?.let { it && !snapshot.awaitingServer }

    override suspend fun blocks(snapshot: BookLabourSnapshot, people: List<BookLabourCandidate>): List<MultiPersonBookingBlock>? {
        if (people.size < 2) return emptyList()
        val rows = sources.onDays(snapshot.labour.items, snapshot.dayKey, snapshot.dayKey) ?: return null
        val managerRows = sources.onDays(snapshot.schedule.items, snapshot.dayKey, snapshot.dayKey) ?: return null
        return engine.multiPersonBookingBlocks(JsonObject(mapOf(
            "people" to JsonArray(people.map { p ->
                JsonObject(mapOf(
                    "personKey" to JsonPrimitive(p.userId),
                    "name" to JsonPrimitive(p.name),
                    "ids" to JsonArray((p.personIds + p.userId).distinct().map(::JsonPrimitive)),
                ))
            }),
            "dayKeys" to JsonArray(listOf(JsonPrimitive(snapshot.dayKey))),
            "bookings" to JsonArray(rows.map { existingRow(it, "operativeId") } + managerRows.map { existingRow(it, "userId") }),
        )))
    }

    override suspend fun search(jobs: List<JsonObject>, query: String): List<JsonObject>? = engine.worksListSearch(jobs, query)

    override suspend fun placeSearch(snapshot: BookLabourSnapshot, places: Boolean, query: String): BookLabourPlaceSearch? {
        fun mine(collection: String, jobs: List<JsonObject>) = jobs.filter { ManagedJob(collection, it.text("id").orEmpty()) in snapshot.managedJobs }
        // Only what the rule reads goes to the engine at each letter; its rows come back as the ones stored, by their id.
        fun titles(jobs: List<JsonObject>) = jobs.map { job -> JsonObject(JOB_TITLE_FIELDS.associateWith { job[it] ?: JsonNull }) }
        fun stored(jobs: List<JsonObject>, kept: List<JsonObject>): List<JsonObject>? {
            val byId = jobs.associateBy { it.text("id") }
            return kept.map { byId[it.text("id")] ?: return null }
        }
        val locations = if (places) snapshot.locations else emptyList()
        // A project and a small work can have one id, so each list keeps to itself.
        val ownProjects = mine(PROJECTS, snapshot.projects)
        val ownSmallWorks = mine(SMALL_WORKS, snapshot.smallWorks)
        val kept = engine.selfBookingPlaceSearch(
            locations = locations.map { JsonObject(mapOf("id" to JsonPrimitive(it.id), "title" to JsonPrimitive(it.title))) },
            ownProjects = titles(ownProjects),
            ownSmallWorks = titles(ownSmallWorks),
            projects = titles(snapshot.projects),
            smallWorks = titles(snapshot.smallWorks),
            query = query,
        ) ?: return null
        val placeById = locations.associateBy { it.id }
        return BookLabourPlaceSearch(
            locations = kept.locations.map { placeById[it.text("id")] ?: return null },
            ownProjects = stored(ownProjects, kept.ownProjects) ?: return null,
            ownSmallWorks = stored(ownSmallWorks, kept.ownSmallWorks) ?: return null,
            ownJobsMessage = kept.ownJobsMessage,
            projects = stored(snapshot.projects, kept.projects) ?: return null,
            smallWorks = stored(snapshot.smallWorks, kept.smallWorks) ?: return null,
            projectsCountText = kept.projectsCountText,
            smallWorksCountText = kept.smallWorksCountText,
        )
    }

    override suspend fun operativeDraft(snapshot: BookLabourSnapshot, person: BookLabourCandidate, set: BookLabourDraftSet?): BookLabourDraft? {
        // The day and the day before: a night shift that runs past midnight counts (the rulebook decides).
        val before = engine.addCalendarDayKeys(snapshot.dayKey, -1) ?: return null
        val bookings = ArrayList<JsonObject>()
        for ((live, personField) in listOf(snapshot.labour to "operativeId", snapshot.schedule to "userId")) {
            for (row in sources.onDays(live.items, before, snapshot.dayKey) ?: return null) {
                bookings += ScheduleQuickAddData.dayRow(row, personField, row.text("dayKey") ?: return null)
            }
        }
        val gap = person.leaveCover?.let { cover ->
            val start = cover.start ?: return@let null
            val end = cover.end ?: return@let null
            JsonObject(mapOf("start" to JsonPrimitive(start), "end" to JsonPrimitive(end)))
        }
        return engine.bookLabourOperativeDraft(JsonObject(mapOf(
            "dayKey" to JsonPrimitive(snapshot.dayKey),
            "personIds" to JsonArray((person.personIds + listOfNotNull(person.labourPersonId, person.userId)).distinct().map(::JsonPrimitive)),
            "bookings" to JsonArray(bookings),
            "leaveCoverHours" to (gap ?: JsonNull),
            "draft" to (set?.json() ?: JsonNull),
            "policy" to quickAddWorkingHours(snapshot.settings),
            "timeZone" to JsonPrimitive(zone),
        )))
    }

    override suspend fun localities(jobs: List<JsonObject>): List<String?> = engine.projectLocalityTexts(jobs)

    override suspend fun input(
        snapshot: BookLabourSnapshot,
        session: Session,
        people: List<BookLabourCandidate>,
        place: BookLabourPlace,
        hours: ScheduleHoursChoice,
        decisions: Map<String, BookingConflictAnswer>,
        saver: BookingSaving,
    ): BookingSaveInput? {
        if (people.isEmpty()) return null
        // Never a plan on bookings that do not reach the day yet (the screen waits for [covered] first).
        if (covered(snapshot) != true) return null
        // One request never mixes weekdays and weekend days (RULEBOOK §4.3): no plan unless the rulebook says they do not.
        if (daysMixed(snapshot) != false) return null
        val jobId = place.job?.text("id")
        // One request per person and day (Book yourself in's several days), each day priced under its own working hours.
        val requests = snapshot.dayKeys.flatMap { day ->
            val policy = snapshot.daySettings[day]?.get("payrollPolicy") ?: return null
            val priced = sources.price(hours.json(), day, policy) ?: return null
            val rate = hours.rate?.let { (engine.storedCreateRate(snapshot.organization, it, day, zone) ?: return null).value }
            people.map { person -> request(person, place, hours, day, jobId, rate, priced) ?: return null }
        }
        val ids = requests.flatMap { it.personIds + it.personId }.distinct()
        val context = bookingPlanContext(
            engine, sources, saver, session, snapshot.dayKeys, ids, snapshot.labour, snapshot.schedule, snapshot.viewer, snapshot.jobs,
            snapshot.twinSmallWorks, snapshot.managers, snapshot.users, snapshot.operatives, snapshot.storedUsers, snapshot.storedOperatives,
        ) ?: return null
        return BookingSaveInput(
            requests = requests,
            existing = context.existing,
            decisions = decisions,
            booker = session.user,
            holidays = snapshot.leave,
            roster = context.roster,
            day = snapshot.settings["payrollPolicyState"] as? JsonObject,
            notices = BookingSaveNoticeContext(snapshot.users, snapshot.operatives, place.job, place.jobCollection),
            personContext = context.personContext,
            people = context.people,
        )
    }

    /** [person]'s request on [day]. Null: a labour person with no catalogue row (the screen refuses that first). */
    private fun request(
        person: BookLabourCandidate,
        place: BookLabourPlace,
        hours: ScheduleHoursChoice,
        day: String,
        jobId: String?,
        rate: Double?,
        priced: PricedBooking,
    ): BookingSaveRequest? {
        val labour = person.labour && place.job != null
        return BookingSaveRequest(
            requestId = requestId(person.userId, day),
            collection = if (labour) BookingCollection.LABOUR else BookingCollection.MANAGER_SCHEDULE,
            personId = if (labour) person.labourPersonId ?: return null else person.userId,
            personIds = (person.personIds + person.userId).distinct(),
            personName = person.name,
            dayKey = day,
            timeSlot = hours.timeSlot,
            workStartTime = hours.start,
            workEndTime = hours.end,
            isBreakRemoved = hours.breakRemoved,
            locationType = if (labour) null else place.locationType,
            locationId = jobId,
            customLocationName = place.customLocationName,
            otMultiplierOverride = rate,
            jobCollection = place.jobCollection,
            summary = SyncSummaryBooking(day, place.title, priced.start, priced.end, hours.timeSlot),
        )
    }

    companion object {
        /** The request id of the person [userId] on [dayKey]: the plan returns it unchanged. */
        fun requestId(userId: String, dayKey: String) = "$userId|$dayKey"

        private const val DAY_LINE = "weekdayDayShortMonth"

        /** "16 Dec 2026": Book yourself in's day (iOS `ManagerSelfBookingLocationPickerSheet`, `.abbreviated`). */
        private const val SELF_DAY_LINE = "dayShortMonthYear"
        private const val OPERATIVE_KIND = "operative"
        private const val PROJECTS = "projects"
        private const val SMALL_WORKS = "smallWorks"

        /** What `selfBookingPlaceSearch` reads of a job, and the id its answer is matched by. */
        private val JOB_TITLE_FIELDS = listOf("id", "jobNumber", "siteName")

        /** A booking reader row as `multiPersonBookingBlocks` takes it (`{ id, personId, dayKey, status }`). */
        private fun existingRow(row: JsonObject, personField: String) = JsonObject(mapOf(
            "id" to (row["id"] ?: JsonNull),
            "personId" to (row[personField] ?: JsonNull),
            "dayKey" to (row["dayKey"] ?: JsonNull),
            "status" to (row["status"] ?: JsonNull),
        ))
    }
}
