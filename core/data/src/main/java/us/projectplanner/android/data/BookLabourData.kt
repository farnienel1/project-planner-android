package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.offline.SyncSummaryBooking
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.rulebook.MultiPersonBookingBlock
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SchedulablePersonRow
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.allowedTimeSlotsOnDay
import us.projectplanner.android.rulebook.bookableJobs
import us.projectplanner.android.rulebook.bookingDaysMixWeekdayAndWeekend
import us.projectplanner.android.rulebook.bookingBookedByText
import us.projectplanner.android.rulebook.canBookOtherLocationsFor
import us.projectplanner.android.rulebook.canScheduleOperatives
import us.projectplanner.android.rulebook.customHoursPrefillForDays
import us.projectplanner.android.rulebook.enabledScheduleLocations
import us.projectplanner.android.rulebook.englishDayKeyText
import us.projectplanner.android.rulebook.isJobManager
import us.projectplanner.android.rulebook.leaveCoverBookingWindow
import us.projectplanner.android.rulebook.multiPersonBookingBlocks
import us.projectplanner.android.rulebook.projectLocalityText
import us.projectplanner.android.rulebook.schedulablePeople
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.timesheetChangeDayLabel
import us.projectplanner.android.rulebook.warningScopeFor
import us.projectplanner.android.rulebook.weekendBookingNotes
import us.projectplanner.android.rulebook.worksListMembership
import us.projectplanner.android.rulebook.worksListSearch

/**
 * One person Book labour offers (iOS `BookLabourCandidate`).
 *
 * @property userId the person's `users` account: the list's key and, for a manager schedule booking, the person booked.
 * @property name the rulebook row's `personName`.
 * @property role `schedulablePeople`' `badge` ("Admin", "Manager", "Operative"): the row's chip.
 * @property trade `schedulablePeople`' `trade`; null when it is "—" (iOS `tradeDisplayString` shows nothing then).
 * @property labour `schedulablePeople`' `kind` is "operative": booked onto a job through `bookings` (iOS
 *   `usesOperativeProjectBookings`); else through `managerSiteBookings`.
 * @property labourPersonId for labour, `schedulablePeople`' `id` (their Operatives row, else their account); else null
 *   ("No operative profile is linked to this user."). `bookingPersonIdForWrite` files it at save.
 * @property personIds every id their bookings may be stored under (`schedulablePeople`' `bookingIds`).
 * @property leaveCover set when the person is listed for "Half-day unbooked".
 */
data class BookLabourCandidate(
    val userId: String,
    val name: String,
    val role: String,
    val trade: String?,
    val labour: Boolean,
    val labourPersonId: String?,
    val personIds: List<String>,
    val leaveCover: BookLabourLeaveCover? = null,
)

/**
 * A "Half-day unbooked" listing: the rulebook row's `message` and the custom hours to open on
 * (`leaveCoverBookingWindow`; null times when it gave none).
 */
data class BookLabourLeaveCover(val message: String, val start: String?, val end: String?)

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

/** Everything Book labour reads for one day (Book yourself in: for its days), as last loaded. */
data class BookLabourSnapshot(
    /** The day, or the first of [dayKeys]. */
    val dayKey: String,
    /**
     * `englishDayKeyText(dayKey, "weekdayDayShortMonth")`: "Wednesday 16 Dec" (iOS `bookFlowDayLine`). For several days
     * (Book yourself in's "Book more than one day"), each day's `timesheetChangeDayLabel` ("Wed 16 Dec"), comma-separated.
     */
    val dayLine: String,
    val now: Long,
    val organization: JsonObject,
    /** `dailyOverviewSettings` for the day: `payrollPolicy` and `payrollPolicyState`. */
    val settings: JsonObject,
    val candidates: List<BookLabourCandidate>,
    /**
     * `dailyOverviewDay`'s `unbookedNames` ("Name (missing 8h)"): the people with nothing booked. The rulebook gives their
     * names only, not who they are, so Android cannot book them from this list yet (web proposal P214, known issue #144).
     */
    val unlisted: List<String>,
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
     * Book yourself in only: the ids of the bookable jobs the viewer manages (`isJobManager(viewer, job, managers)`), for
     * "My projects and small works" (iOS `myManagedProjects` / `myManagedSmallWorks`). Empty for Book labour.
     */
    val managedJobIds: Set<String> = emptySet(),
    /** Every day booked, sorted: [dayKey] alone, or Book yourself in's days ("Book more than one day"). */
    val dayKeys: List<String> = listOf(dayKey),
    /** `dailyOverviewSettings` of each of [dayKeys] (each day priced under its own working hours). */
    val daySettings: Map<String, JsonObject> = mapOf(dayKey to settings),
)

sealed interface BookLabourState {
    data object Loading : BookLabourState
    data object RulesUnavailable : BookLabourState

    /** `canScheduleOperatives` is false: Book labour is for admins and managers (iOS `canOpenJobScheduling` gate). */
    data object NotAllowed : BookLabourState

    /**
     * The viewer's warning scope is job-scoped (`warningScopeFor` kind "jobs"). Whether such a scope lists unbooked labour
     * is iOS Swift (`warningScopeListsUnbookedLabour`) with no rulebook export (web proposal P214), so Android leaves Book
     * labour off for them: the page says it arrives later (known issue #144).
     */
    data object NotBuilt : BookLabourState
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

    /** The bookings are downloaded back to the day and the day before (`bookingLoadStart`); null with no answer. */
    suspend fun covered(snapshot: BookLabourSnapshot): Boolean?

    /** `multiPersonBookingBlocks` for [people] on the day (empty for one person). */
    suspend fun blocks(snapshot: BookLabourSnapshot, people: List<BookLabourCandidate>): List<MultiPersonBookingBlock>?

    /** `worksListSearch(jobs, query)`. */
    suspend fun search(jobs: List<JsonObject>, query: String): List<JsonObject>?

    /** `projectLocalityText(job)`. */
    suspend fun locality(job: JsonObject): String?

    /** The save plan's input: [people] booked at [place] for [hours] on the day, with [decisions]. Null: no answer. */
    suspend fun input(
        snapshot: BookLabourSnapshot,
        session: Session,
        people: List<BookLabourCandidate>,
        place: BookLabourPlace,
        hours: ScheduleHoursChoice,
        decisions: Map<String, String>,
        saver: BookingSaving,
    ): BookingSaveInput?
}

/**
 * Book labour's data for one organisation day (slice S7; iOS `BookLabourFlowView` with its stores). Every rule is the
 * rulebook's:
 *
 * - **who may open it**: `canScheduleOperatives` (iOS `canOpenJobScheduling`).
 * - **who is listed**: the day's "Half-day unbooked" rows of `dailyOverviewDay` (`leaveCoverRows`, the same rule as
 *   iOS `leaveCoverRowsOnDay`), each matched to its `schedulablePeople` person (1.125.0, P193) by the ids the row names
 *   (`userId`, `personKey`, `operativeId`) among the person's `bookingIds` (`normalizeDocumentId`). The people with
 *   nothing booked are only
 *   named by the rulebook (`unbookedNames`), not identified, so they are [BookLabourSnapshot.unlisted] until web packs
 *   them (proposal P214). iOS builds both lists in Swift (`WarningsComputation.unbookedLabourRowsOnDay`, P166).
 * - **how each is booked**: `schedulablePeople`' `kind`, `id` and `bookingIds`, as Schedule booking books them.
 * - **who may see the list**: `warningScopeFor`; a job-scoped viewer gets [BookLabourState.NotBuilt] ([bookLabourJobScoped]).
 * - **where**: `enabledScheduleLocations` (organisation `settings.myScheduleOptions`), `canBookOtherLocationsFor`,
 *   `worksListMembership` + `bookableJobs`, `worksListSearch`, `projectLocalityText`.
 * - **the day**: `englishDayKeyText`, `dailyOverviewSettings`, `allowedTimeSlotsOnDay`, `weekendBookingNotes`,
 *   `customHoursPrefillForDays`, `leaveCoverBookingWindow`; the save plan's context as Schedule booking builds it
 *   ([bookingPlanContext]).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BookLabourData(
    private val engine: RulebookEngine,
    private val sources: ScheduleSources,
    private val overview: DailyOverviewData,
    private val dayKey: String,
    private val storedUsers: Flow<List<StoredDocument>> =
        sources.listener.listenUsers(sources.session.organizationId).map { it.documents }.distinctUntilChanged(),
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
) : BookLabourSource {
    private val days: List<String> = if (selfBooking) (bookDayKeys + dayKey).distinct().sorted() else listOf(dayKey)
    private val org = sources.org
    private val zone get() = sources.zone

    override fun state(): Flow<BookLabourState> {
        val inputs: List<Flow<Any?>> = listOf(
            overview.day(dayKey), org.viewer, org.bookings, org.managerBookings, storedUsers, org.downloadStartUnanswered,
            org.operatives, sources.midnight,
        )
        return combine(inputs) { it.toList() }
            .mapLatest { build(it) }
            .distinctUntilChanged()
    }

    @Suppress("UNCHECKED_CAST")
    private suspend fun build(values: List<Any?>): BookLabourState {
        val unavailable = BookLabourState.RulesUnavailable
        val day = when (val d = values[0] as DailyOverviewState) {
            DailyOverviewState.Loading -> return BookLabourState.Loading
            DailyOverviewState.RulesUnavailable -> return unavailable
            is DailyOverviewState.Ready -> d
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
        // The job-scope gate is about listing other people's unbooked labour (P214); booking yourself lists nobody else.
        if (!selfBooking && (bookLabourJobScoped(engine, read, day) ?: return unavailable)) return BookLabourState.NotBuilt
        val organization = day.organization ?: return BookLabourState.Loading
        val daySettings = sources.settings(organization, days, now) ?: return unavailable
        val settings = daySettings[dayKey] ?: return unavailable
        if (days.any { it !in daySettings }) return unavailable
        val dayLine = if (days.size == 1) {
            engine.englishDayKeyText(dayKey, DAY_LINE) ?: return unavailable
        } else {
            days.map { engine.timesheetChangeDayLabel(it) ?: return unavailable }.joinToString(", ")
        }

        val candidates = (if (selfBooking) self(read, stored, operatives.stored) else candidates(day, settings, stored, operatives.stored))
            ?: return unavailable
        val unlisted = if (selfBooking) emptyList() else {
            (day.day["unbookedNames"] as? JsonArray)?.map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: return unavailable }
                ?: return unavailable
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
        val projects = engine.bookableJobs(engine.worksListMembership(day.jobs, PROJECTS) ?: return unavailable, viewer, context) ?: return unavailable
        val smallWorks = engine.bookableJobs(engine.worksListMembership(day.jobs, SMALL_WORKS) ?: return unavailable, viewer, context) ?: return unavailable
        val managedJobIds = if (!selfBooking) emptySet() else {
            // `isJobManager` reads `managers` rows as `{ id, email }` (as the variation tracker passes them).
            val catalogue = day.managers.map { JsonObject(mapOf("id" to (it["id"] ?: JsonNull), "email" to (it["email"] ?: JsonNull))) }
            val ids = LinkedHashSet<String>()
            for (job in projects + smallWorks) {
                val id = job.text("id") ?: continue
                if (engine.isJobManager(viewer, job, catalogue) ?: return unavailable) ids += id
            }
            ids
        }
        return BookLabourState.Ready(BookLabourSnapshot(
            dayKey = dayKey,
            dayLine = dayLine,
            now = now,
            organization = organization,
            settings = settings,
            candidates = candidates,
            unlisted = unlisted,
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
            managedJobIds = managedJobIds,
            dayKeys = days,
            daySettings = days.associateWith { daySettings.getValue(it) },
        ))
    }

    /**
     * Book yourself in: the viewer as the one person (iOS `runBookingFlow`'s `uid`). They are filed under their account
     * (`userId`) as a manager schedule booking, and their bookings are found under every id `bookingIdsForAccount` gives
     * (RULEBOOK §10, [ReadViewer.ownBookingIds]). The name is their `schedulablePeople` row's, else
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
                role = person?.badge.orEmpty(),
                trade = null,
                labour = false,
                labourPersonId = null,
                personIds = (read.ownBookingIds + uid).distinct(),
            ),
        )
    }

    /**
     * The "Half-day unbooked" rows of the day as people to book (iOS `buildCandidates`' second loop), in the order
     * `dailyOverviewDay` gives them. Who each row is comes from the rulebook's `schedulablePeople` (1.125.0, P193) over
     * the stored `users` and `operatives` documents: the person whose `bookingIds` hold the row's `userId`, `personKey`
     * or `operativeId` (`normalizeDocumentId`). Their `kind`, `id`, `bookingIds`, `badge` and `trade` are used as given;
     * a person with no account (`userId`) cannot be booked from here (iOS skips them too). Null: no answer.
     */
    private suspend fun candidates(
        day: DailyOverviewState.Ready,
        settings: JsonObject,
        storedUsers: List<StoredDocument>,
        storedOperatives: List<StoredDocument>,
    ): List<BookLabourCandidate>? {
        val rows = (day.day["leaveCoverRows"] as? JsonArray)?.map { it as? JsonObject ?: return null } ?: return null
        if (rows.isEmpty()) return emptyList()
        fun withIds(list: List<StoredDocument>) = list.map { JsonObject(it.data + ("id" to JsonPrimitive(it.id))) }
        val people = engine.schedulablePeople(withIds(storedOperatives), withIds(storedUsers), null, emptyList()) ?: return null
        val policy: JsonElement = settings["payrollPolicyState"]?.takeUnless { it is JsonNull } ?: settings["payrollPolicy"] ?: JsonNull
        val out = ArrayList<BookLabourCandidate>()
        val seen = HashSet<String>()
        for (row in rows) {
            val ids = listOfNotNull(row.text("userId"), row.text("personKey"), row.text("operativeId")).filter(String::isNotBlank)
            var person: SchedulablePersonRow? = null
            search@ for (candidate in people) {
                for (id in ids) for (known in candidate.bookingIds) {
                    if (sources.sameId(known, id) ?: return null) { person = candidate; break@search }
                }
            }
            person ?: continue
            val userId = person.userId ?: continue
            if (!seen.add(person.id)) continue
            val labour = person.kind == OPERATIVE_KIND
            val window = (engine.leaveCoverBookingWindow(row, policy) ?: return null).value
            out += BookLabourCandidate(
                userId = userId,
                name = row.text("personName").orEmpty(),
                role = person.badge,
                // "—" is `staffTradeLabel`'s word for no trade: the row shows nothing then (iOS `tradeDisplayString`).
                trade = person.trade.takeUnless { it == NO_TRADE || it.isBlank() },
                labour = labour,
                labourPersonId = person.id.takeIf { labour },
                personIds = person.bookingIds,
                leaveCover = BookLabourLeaveCover(row.text("message").orEmpty(), window?.text("start"), window?.text("end")),
            )
        }
        return out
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
        bookingsCover(engine, listOf(snapshot.labour.window, snapshot.schedule.window), snapshot.dayKeys, snapshot.downloadUnanswered, zone)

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

    override suspend fun locality(job: JsonObject): String? = engine.projectLocalityText(job)

    override suspend fun input(
        snapshot: BookLabourSnapshot,
        session: Session,
        people: List<BookLabourCandidate>,
        place: BookLabourPlace,
        hours: ScheduleHoursChoice,
        decisions: Map<String, String>,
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
            snapshot.managers, snapshot.users, snapshot.operatives, snapshot.storedUsers, snapshot.storedOperatives,
        ) ?: return null
        return BookingSaveInput(
            requests = requests,
            existing = context.existing,
            decisions = decisions,
            booker = session.user,
            holidays = snapshot.leave,
            roster = context.roster,
            day = snapshot.settings["payrollPolicyState"] as? JsonObject,
            notices = place.job?.let { BookingSaveNoticeContext(snapshot.users, snapshot.operatives, it, place.jobCollection) },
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
        /** `staffTradeLabel`'s answer for no trade. */
        private const val NO_TRADE = "—"
        private const val OPERATIVE_KIND = "operative"
        private const val PROJECTS = "projects"
        private const val SMALL_WORKS = "smallWorks"

        /** A booking reader row as `multiPersonBookingBlocks` takes it (`{ id, personId, dayKey, status }`). */
        private fun existingRow(row: JsonObject, personField: String) = JsonObject(mapOf(
            "id" to (row["id"] ?: JsonNull),
            "personId" to (row[personField] ?: JsonNull),
            "dayKey" to (row["dayKey"] ?: JsonNull),
            "status" to (row["status"] ?: JsonNull),
        ))
    }
}

/**
 * Whether the viewer's warning scope is job-scoped (`warningScopeFor`'s `kind` is "jobs"). Book labour is left off for
 * them (the capsule hidden, the page "arrives later"): whether a job scope lists unbooked labour is iOS Swift
 * (`warningScopeListsUnbookedLabour`) with no export yet (web proposal P214, known issue #144). Null: no answer.
 */
suspend fun bookLabourJobScoped(engine: RulebookEngine, read: ReadViewer, day: DailyOverviewState.Ready): Boolean? {
    val people = engine.bookingPersonInput(day.users, day.operatives) ?: return null
    val scope = engine.warningScopeFor(scopeInputFor(read, day.users, people, day.jobs, day.managers)) ?: return null
    return scope.text("kind") == "jobs"
}

/** [bookLabourJobScoped] with the viewer the day was built for; null with no answer or no viewer. */
suspend fun bookLabourJobScoped(engine: RulebookEngine, day: DailyOverviewState.Ready): Boolean? =
    bookLabourJobScoped(engine, day.read ?: return null, day)
