package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.MapPoint
import us.projectplanner.android.rulebook.PostcodeAnswer
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SiteMapPlacement
import us.projectplanner.android.rulebook.SiteMapSite
import us.projectplanner.android.rulebook.canEditJobEach
import us.projectplanner.android.rulebook.companyMapCentre
import us.projectplanner.android.rulebook.deadlineDayText
import us.projectplanner.android.rulebook.formatOverviewHoursEach
import us.projectplanner.android.rulebook.formatSiteAddressEach
import us.projectplanner.android.rulebook.jobManagerDisplayName
import us.projectplanner.android.rulebook.jobManagerRoster
import us.projectplanner.android.rulebook.parseCompanyDetails
import us.projectplanner.android.rulebook.siteMapJobShownEach
import us.projectplanner.android.rulebook.siteMapLeavePeople
import us.projectplanner.android.rulebook.siteMapPins
import us.projectplanner.android.rulebook.siteMapPlacementEach
import us.projectplanner.android.rulebook.siteMapPlacementUnplacedEach
import us.projectplanner.android.rulebook.siteMapPostcodeEach
import us.projectplanner.android.rulebook.siteMapUnplacedReasonEach
import us.projectplanner.android.rulebook.siteMapUnplacedText
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant

/**
 * What the site map's lists call a job with no site name (iOS `OrgSitesMapView`, web `useSiteMapJobs`), so its place in
 * them goes by it. The same words as the app's `site_map_untitled`, which `SiteMapContentTest` checks.
 */
const val UNTITLED_SITE = "Untitled site"

/** One job the site map shows on a day, with the info card's rows. */
data class SiteMapJobView(
    val id: String,
    /** `projects` or `smallWorks` (the reader's `collection`): blue or red. */
    val kind: String,
    val jobNumber: String,
    val siteName: String,
    val client: String,
    /** Where its pin goes (`siteMapPlacement`); null while its postcode is looked up, or when it has no place. */
    val point: MapPoint?,
    /** `siteMapPins.peopleCount`: people on site that day, each once. To be shown only once [SiteMapPage.bookingsKnown]. */
    val peopleOnSite: Int,
)

/** A job that is not on the map (iOS "Jobs without an address"). */
data class SiteMapUnplacedJob(
    val id: String,
    val kind: String,
    val jobNumber: String,
    val siteName: String,
    /** `formatSiteAddress`; empty when there is none. */
    val address: String,
    /** `siteMapUnplacedReason`. */
    val reason: String,
    /** The postcode lookup could not be reached: "Retry" instead of "Set pin". */
    val lookupFailed: Boolean,
    /** `canEditJob`: may set its pin. */
    val canSetPin: Boolean,
)

/** The site map for one organisation day. */
data class SiteMapPage(
    val dayKey: String,
    /** `deadlineDayText(dayKey, withYear = true)`: "Fri 11 Dec 2026", the day label. */
    val dayText: String,
    /** The jobs shown on the day (`siteMapJobShown`), placed or not, by the name shown (web `useSiteMapJobs`), as [unplaced]. */
    val jobs: List<SiteMapJobView>,
    val unplaced: List<SiteMapUnplacedJob> = emptyList(),
    /** `siteMapUnplacedText`: "2 jobs could not be placed on the map."; null when every job is. */
    val unplacedText: String? = null,
    /** A postcode is still being looked up. */
    val locating: Boolean = false,
    /** The office's pin (`parseCompanyDetails`), where the map opens; null when none is saved. */
    val office: MapPoint? = null,
    /** Without an [office] pin: the capital of the company's country (`companyMapCentre`), where the map opens instead. */
    val capital: MapPoint? = null,
    /** How much of the day's bookings has arrived, by My Schedule's own check ([bookingsArrived]). */
    val bookings: WeekBookings = WeekBookings.Loading,
) {
    /** The day's figures may be shown. Until then "0" on site would only mean "not downloaded yet". */
    val bookingsKnown: Boolean get() = bookings == WeekBookings.Arrived || bookings == WeekBookings.MayBeMissing

    /**
     * [day]'s figures may be shown: they are this day's, and from bookings that have arrived as this page's have. Daily
     * Overview works them out on its own, so for a moment they can still be those of the rows before (a "0" that means
     * "not downloaded yet"). Once the wait is over ([WeekBookings.MayBeMissing]) they are what the phone has.
     */
    fun mayShow(day: SiteMapJobDay): Boolean =
        bookingsKnown && day.dayKey == dayKey && (day.bookings == WeekBookings.Arrived || bookings == WeekBookings.MayBeMissing)
}

/**
 * The site map for an organisation day (RULEBOOK §21), as iOS `OrgSitesMapView`: the people on each live job
 * (`siteMapPins`), the jobs shown (`siteMapJobShown`), where each goes (`siteMapPlacement`: the saved pin, "lat, lng" text
 * in the address, else its postcode, asked of [lookup]) and the ones that could not be placed. Read only.
 *
 * The caller asks [OrganizationData]'s `neededDayKeys` for the day and the day before it. The jobs show as they come;
 * [SiteMapPage.bookings] says whether the day's bookings have arrived, as My Schedule's week does: while the phone is
 * [online] it waits [WarningsData.WAIT_FOR_SERVER_MS] at most, then shows what the phone has ("Last updated").
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SiteMapData(
    private val engine: RulebookEngine,
    private val org: OrganizationData,
    listener: PlannedListener,
    private val session: Session,
    dayKey: Flow<String?>,
    includeCompleted: Flow<Boolean>,
    private val lookup: PostcodeLookup,
    private val scope: CoroutineScope,
    online: Flow<Boolean>,
) {
    private class Built(val state: SiteState<SiteMapPage>, val pending: List<String>) {
        val unanswered: Boolean
            get() = state is SiteState.RulesUnavailable || (state as? SiteState.Ready)?.value?.bookings == WeekBookings.RulesUnavailable
    }

    private val built: Flow<SiteState<SiteMapPage>> = combine(
        listOf(
            dayKey, org.viewer, org.jobs, org.bookings, org.managerBookings, org.users, org.operatives, org.managers,
            includeCompleted, officePlace(engine, listener, session), lookup.known, org.downloadStartUnanswered,
        ),
    ) { it.toList() }
        // "Try again" ([PlannedListener.retryAsks]) puts a day the rulebook had no answer for to it again.
        .mapLatestAgain(listener.retryAsks, { it.unanswered }) { build(it) }
        .onEach { built -> if (built.pending.isNotEmpty()) scope.launch { lookup.ask(built.pending) } }
        .map { it.state }
        .distinctUntilChanged()

    /** The day once its bookings have been waited for long enough; null before. "Try again" waits anew, as another day does. */
    private val waitedFor: Flow<String?> = combine(dayKey.distinctUntilChanged(), listener.askRounds()) { day, round -> day to round }
        .flatMapLatest { (day, _) ->
            flow {
                emit(null)
                delay(WarningsData.WAIT_FOR_SERVER_MS)
                emit(day)
            }
        }

    val page: Flow<SiteState<SiteMapPage>> = combine(built, online.distinctUntilChanged(), waitedFor) { state, isOnline, waited ->
        val ready = state as? SiteState.Ready
        val page = ready?.value
        if (page != null && page.bookings == WeekBookings.Loading && (!isOnline || waited == page.dayKey)) {
            ready.copy(value = page.copy(bookings = WeekBookings.MayBeMissing), offline = true)
        } else {
            state
        }
    }
        .distinctUntilChanged()
        .shareIn(scope, SharingStarted.WhileSubscribed(5_000), 1)

    /** The job as the map read it last, for a pin set from the unplaced list ([JobEditor.setPin]). */
    @Volatile private var rows: List<JsonObject> = emptyList()

    fun job(id: String, kind: String): JsonObject? = rows.firstOrNull { it.text("id") == id && it.text("collection") == kind }

    private suspend fun build(values: List<Any?>): Built {
        val no = Built(SiteState.RulesUnavailable, emptyList())
        val day = values[0] as String?
        val viewer = values[1] as ViewerState
        val lists = values.subList(2, 8).map { it as Live? }
        if (viewer is ViewerState.RulesUnavailable || lists.any { it is Live.RulesUnavailable }) return no
        if (day == null || viewer !is ViewerState.Ready || lists.any { it == null }) return Built(SiteState.Loading, emptyList())
        val live = lists.map { it as Live.Rows }
        val (jobs, bookings, managerBookings, users, operatives) = live
        val managers = live[5]
        rows = jobs.items
        @Suppress("UNCHECKED_CAST")
        val known = values[10] as Map<String, PostcodeAnswer>

        val input = JsonObject(mapOf(
            "jobs" to JsonArray(jobs.items),
            "bookings" to JsonArray(bookings.items.map(DailyOverviewInput::withIsoDate)),
            "managerSiteBookings" to JsonArray(managerBookings.items.map(DailyOverviewInput::withIsoDate)),
            "dayKey" to JsonPrimitive(day),
            "timeZone" to JsonPrimitive(session.timeZone),
            "people" to JsonArray(users.items + (operatives.items + managers.items).map(::idEmail)),
        ))
        val byId = jobs.items.associateBy { it.text("id").orEmpty() }
        val pins = (engine.siteMapPins(input) ?: return no).mapNotNull { pin -> byId[pin.text("jobId").orEmpty()]?.let { it to pin } }
        val booked = pins.map { (job, pin) -> job to ((pin.siteNumber("bookingCount") ?: 0.0) > 0 || (pin.siteNumber("peopleCount") ?: 0.0) > 0) }
        val show = engine.siteMapJobShownEach(booked, values[8] as Boolean, day, session.timeZone) ?: return no
        val shown = pins.filterIndexed { n, _ -> show[n] }

        val postcodes = engine.siteMapPostcodeEach(shown.map { it.first }) ?: return no
        val placements = engine.siteMapPlacementEach(
            shown.mapIndexed { n, (job, _) -> SiteMapSite(job, postcodes[n].value, postcodes[n].value?.let(known::get)) },
        ) ?: return no
        val pending = placements.filter { it.kind == "pending" }.mapNotNull { it.postcode }.distinct()

        val out = engine.siteMapPlacementUnplacedEach(placements) ?: return no
        val left = shown.indices.filter { out[it] }
        val unplaced = unplaced(left.map { shown[it].first to placements[it] }, viewer.viewer.viewer, managers.items) ?: return no
        val failed = unplaced.count { it.lookupFailed }
        val text = engine.siteMapUnplacedText(unplaced.size - failed, failed) ?: return no

        val page = SiteMapPage(
            dayKey = day,
            dayText = engine.deadlineDayText(day, withYear = true) ?: return no,
            jobs = shown.mapIndexed { n, (job, pin) ->
                SiteMapJobView(
                    id = job.text("id").orEmpty(),
                    kind = job.text("collection").orEmpty(),
                    jobNumber = job.text("jobNumber").orEmpty(),
                    siteName = job.text("siteName").orEmpty(),
                    client = (job["client"] as? JsonObject)?.text("name").orEmpty(),
                    point = placements[n].point,
                    peopleOnSite = (pin.siteNumber("peopleCount") ?: 0.0).toInt(),
                )
            }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.siteName.ifEmpty { UNTITLED_SITE } }),
            unplaced = unplaced.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.siteName.ifEmpty { UNTITLED_SITE } }),
            unplacedText = text.value,
            locating = pending.isNotEmpty(),
            office = (values[9] as OfficePlace?)?.takeIf { it.saved }?.point,
            capital = (values[9] as OfficePlace?)?.takeUnless { it.saved }?.point,
            bookings = bookingsArrived(engine, listOf(bookings, managerBookings), listOf(day), values[11] as Boolean, session.timeZone),
        )
        val unread = if (page.jobs.isEmpty()) jobs.missingNotRead() else null
        return Built(SiteState.Ready(page, offline = live.any { it.failedSources > 0 }, unread = unread), pending)
    }

    private suspend fun unplaced(jobs: List<Pair<JsonObject, SiteMapPlacement>>, who: JsonObject, managers: List<JsonObject>): List<SiteMapUnplacedJob>? {
        val reasons = engine.siteMapUnplacedReasonEach(jobs.map { it.second }) ?: return null
        val catalogue = managers.map(::idEmail)
        // Every job in one go, not two questions to the rules for each job (known issue #1421).
        val addresses = engine.formatSiteAddressEach(jobs.map { it.first }) ?: return null
        val editable = engine.canEditJobEach(who, jobs.map { (job, _) -> job to job.text("collection").orEmpty() }, catalogue) ?: return null
        return jobs.mapIndexed { n, (job, placement) ->
            val kind = job.text("collection").orEmpty()
            SiteMapUnplacedJob(
                id = job.text("id").orEmpty(),
                kind = kind,
                jobNumber = job.text("jobNumber").orEmpty(),
                siteName = job.text("siteName").orEmpty(),
                address = addresses[n],
                reason = reasons[n],
                lookupFailed = placement.kind == "lookupFailed",
                canSetPin = editable[n],
            )
        }
    }

    private fun idEmail(row: JsonObject) = JsonObject(mapOf("id" to (row["id"] ?: JsonNull), "email" to (row["email"] ?: JsonNull)))
}

/** Where a map opens: the office's [saved] pin, else the capital of the company's country. */
data class OfficePlace(val point: MapPoint, val saved: Boolean)

/**
 * The organisation's saved office pin (`parseCompanyDetails`' `defaultLatitude` / `defaultLongitude`), live: where a map
 * opens. When none is saved, or the rulebook does not take it as a pin (`siteMapPlacement` kind `stored`: never 0, 0), the
 * capital of the company's country (`companyMapCentre`; iOS `OrgSitesMapView.resolveDefaultCenter`). Null before the
 * organisation has come, or without an answer.
 */
@OptIn(ExperimentalCoroutinesApi::class)
fun officePlace(engine: RulebookEngine, listener: PlannedListener, session: Session): Flow<OfficePlace?> =
    listener.listenOrganization(session.organizationId)
        .map { rows -> rows.documents.firstOrNull()?.data }
        .distinctUntilChanged()
        .mapLatestAgain<JsonObject?, OfficePlace?>(listener.retryAsks, { it == null }) { document ->
            val details = document?.let { engine.parseCompanyDetails(it) }
            details?.let {
                engine.siteMapStoredPin(it["defaultLatitude"], it["defaultLongitude"])?.let { pin -> OfficePlace(pin, saved = true) }
                    ?: engine.companyMapCentre(null, it.text("countryCode").orEmpty())?.let { centre ->
                        OfficePlace(MapPoint(centre.siteNumber("latitude") ?: return@let null, centre.siteNumber("longitude") ?: return@let null), saved = false)
                    }
            }
        }
        .distinctUntilChanged()

/** The point at [latitude], [longitude] when the rulebook takes it as a stored pin (`siteMapPlacement` kind `stored`), else null. */
internal suspend fun RulebookEngine.siteMapStoredPin(latitude: JsonElement?, longitude: JsonElement?): MapPoint? {
    val site = JsonObject(mapOf("latitude" to (latitude ?: JsonNull), "longitude" to (longitude ?: JsonNull)))
    return siteMapPlacementEach(listOf(SiteMapSite(site, null, null)))?.single()?.takeIf { it.kind == "stored" }?.point
}

/**
 * Where one [job] goes on its Location page's small map, by the site map's own rule (`siteMapPlacement`), live. Null
 * without a job or a place. A postcode still to be looked up is asked of [lookup] in [scope]; one that could not be
 * reached is asked for again when the page opens and when the phone is back online ([online]).
 */
@OptIn(ExperimentalCoroutinesApi::class)
fun jobPlace(engine: RulebookEngine, lookup: PostcodeLookup, job: Flow<JsonObject?>, online: Flow<Boolean>, scope: CoroutineScope): Flow<MapPoint?> {
    val place = combine(job.distinctUntilChanged(), lookup.known) { row, known -> row to known }
        .mapLatest { (row, known) ->
            if (row == null) return@mapLatest null
            val postcode = engine.siteMapPostcodeEach(listOf(row))?.single()?.value
            val placement = engine.siteMapPlacementEach(listOf(SiteMapSite(row, postcode, postcode?.let(known::get))))?.single()
            if (placement?.kind == "pending" && postcode != null) scope.launch { lookup.ask(listOf(postcode)) }
            placement?.point
        }
    return merge(place, flow { lookup.retryWheneverOnline(online) }).distinctUntilChanged()
}

/** Someone booked on the job that day: their name and times, as Daily Overview's job card writes them. */
data class SiteMapPerson(val name: String, val times: String)

/** The info card's figures for one job on one day. */
data class SiteMapJobDay(
    val jobId: String,
    val dayKey: String,
    /** `jobManagerDisplayName`; empty hides the row. */
    val manager: String,
    /** Paid hours on the job that day (`dailyOverviewDay`'s job card), as `formatOverviewHours` writes them. */
    val hours: String,
    /** Clock hours at an overtime rate. */
    val overtimeHours: String,
    /** The rate, when the job has one rate that day. */
    val overtimeRate: String?,
    /** Everyone in the company on approved leave that day (`siteMapLeaveSummary`); one with no name known reads `UNKNOWN_PERSON_LABEL`. */
    val onLeave: List<String>,
    val people: List<SiteMapPerson>,
    /** How much of the day's bookings the figures were worked out from ([bookingsArrived]). */
    val bookings: WeekBookings = WeekBookings.Arrived,
)

/**
 * The info card's figures for [job] from the day's Daily Overview ([day], the same rules as that screen), as web
 * `siteMapJobSummary`: a job nobody is booked on reads 0. Null when an answer is missing.
 */
suspend fun RulebookEngine.siteMapJobDay(day: DailyOverviewState.Ready, job: JsonObject, managers: List<JsonObject>, session: Session): SiteMapJobDay? {
    val id = job.text("id") ?: return null
    val card = (day.day["jobCards"] as? JsonArray ?: return null).mapNotNull { it as? JsonObject }.firstOrNull { it.text("jobId") == id }
    val overtime = card?.siteNumber("overtimeClockHours") ?: 0.0
    val rate = card?.siteNumber("overtimeMultiplier")?.takeIf { overtime > 0 }
    val texts = formatOverviewHoursEach(listOf(card?.siteNumber("bookedHours") ?: 0.0, overtime) + listOfNotNull(rate)) ?: return null
    val leave = siteMapLeavePeople(JsonObject(mapOf(
        "records" to JsonArray(day.holidays),
        "dayKey" to JsonPrimitive(day.dayKey),
        "timeZone" to JsonPrimitive(session.timeZone),
        "nonWorkingDayKeys" to JsonArray(day.bankHolidayDayKeys.map(::JsonPrimitive)),
        "roster" to JsonArray(day.users.map { user -> JsonObject(user + ("name" to (user["displayName"] ?: JsonNull))) }),
        "operatives" to JsonArray(day.operatives),
    ))) ?: return null
    val names = leave.map { it.text("name") ?: textConstant("UNKNOWN_PERSON_LABEL") ?: return null }
    val bookings = bookingsArrived(this, day.bookingReads, listOf(day.dayKey), downloadUnanswered = false, session.timeZone)
    if (bookings == WeekBookings.RulesUnavailable) return null
    return SiteMapJobDay(
        jobId = id,
        dayKey = day.dayKey,
        manager = jobManagerDisplayName(job, jobManagerRoster(managers, day.users, session.organizationId)) ?: return null,
        hours = texts[0],
        overtimeHours = texts[1],
        overtimeRate = texts.getOrNull(2),
        onLeave = names,
        people = (card?.get("people") as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
            .map { SiteMapPerson(it.text("name").orEmpty(), it.text("subtitle").orEmpty()) },
        bookings = bookings,
    )
}
