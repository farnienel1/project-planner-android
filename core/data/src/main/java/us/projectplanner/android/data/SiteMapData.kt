package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.shareIn
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.deadlineDayText
import us.projectplanner.android.rulebook.jobWorkStatus
import us.projectplanner.android.rulebook.organizationDayStartMs
import us.projectplanner.android.rulebook.siteMapPins
import us.projectplanner.android.rulebook.text

/** One job the site map holds on a day, with the info card's rows and the rulebook's day figures. */
data class SiteMapJobView(
    val id: String,
    /** `projects` or `smallWorks` (the reader's `collection`). */
    val kind: String,
    val jobNumber: String,
    val siteName: String,
    val client: String,
    val manager: String,
    /** The job's address lines as stored, for the "Jobs without an address" style rows. */
    val address: String,
    /** `siteMapPins.peopleCount`: people on site that day, each once. */
    val peopleOnSite: Int,
    /** `siteMapPins.bookingCount`. */
    val bookings: Int,
    /** `jobWorkStatus` on the day: `active`, `upcoming`, `completed` or `inactive`. */
    val status: String,
)

/** The site map's job list for one organisation day. */
data class SiteMapPage(
    val dayKey: String,
    /** `deadlineDayText(dayKey, withYear = true)`: "Fri 11 Dec 2026", the day label. */
    val dayText: String,
    val jobs: List<SiteMapJobView>,
)

/**
 * The site map's jobs for an organisation day (RULEBOOK §21, `siteMapPins`): every live job the session reads, with the
 * people and bookings on it that day, as iOS `OrgSitesMapView` builds its pins. Read only; no map, no lookups.
 *
 * Swift only, left out until the rulebook has them (web proposals): where a job is placed (`SiteMapPlacementRules`: the
 * stored pin, "lat, lng" text, then a postcode lookup), which jobs the map shows (`SiteMapPlacementRules.jobShown` with
 * "Show completed jobs"), and the info card's hours and overtime sums (`SiteMapJobDaySummary`).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SiteMapData(
    private val engine: RulebookEngine,
    private val org: OrganizationData,
    private val session: Session,
    dayKey: Flow<String?>,
    scope: CoroutineScope,
) {
    val page: Flow<SiteState<SiteMapPage>> = combine(
        listOf(dayKey, org.jobs, org.bookings, org.managerBookings, org.users, org.operatives, org.managers),
    ) { it.toList() }
        .mapLatest { build(it) }
        .distinctUntilChanged()
        .shareIn(scope, SharingStarted.WhileSubscribed(5_000), 1)

    private suspend fun build(values: List<Any?>): SiteState<SiteMapPage> {
        val day = values[0] as String?
        val lists = values.subList(1, 7).map { it as Live? }
        if (lists.any { it is Live.RulesUnavailable }) return SiteState.RulesUnavailable
        if (day == null || lists.any { it == null }) return SiteState.Loading
        val rows = lists.map { it as Live.Rows }
        val jobs = rows[0]
        val bookings = rows[1]
        val managerBookings = rows[2]
        val users = rows[3]
        val operatives = rows[4]
        val managers = rows[5]
        val people = users.items + (operatives.items + managers.items).map { row ->
            JsonObject(mapOf("id" to (row["id"] ?: JsonNull), "email" to (row["email"] ?: JsonNull)))
        }
        val input = JsonObject(mapOf(
            "jobs" to JsonArray(jobs.items),
            "bookings" to JsonArray(bookings.items.map(DailyOverviewInput::withIsoDate)),
            "managerSiteBookings" to JsonArray(managerBookings.items.map(DailyOverviewInput::withIsoDate)),
            "dayKey" to JsonPrimitive(day),
            "timeZone" to JsonPrimitive(session.timeZone),
            "people" to JsonArray(people),
        ))
        val pins = engine.siteMapPins(input) ?: return SiteState.RulesUnavailable
        val dayStart = engine.organizationDayStartMs(day, session.timeZone) ?: return SiteState.RulesUnavailable
        val byId = jobs.items.associateBy { it.text("id").orEmpty() }
        val views = pins.mapNotNull { pin ->
            val job = byId[pin.text("jobId").orEmpty()] ?: return@mapNotNull null
            val status = engine.jobWorkStatus(job, DailyOverviewInput.iso(dayStart), session.timeZone) ?: return SiteState.RulesUnavailable
            SiteMapJobView(
                id = job.text("id").orEmpty(),
                kind = job.text("collection").orEmpty(),
                jobNumber = job.text("jobNumber").orEmpty(),
                siteName = job.text("siteName").orEmpty(),
                client = (job["client"] as? JsonObject)?.text("name").orEmpty(),
                manager = job.text("managerName").orEmpty(),
                address = job.text("siteAddress")?.trim()?.takeIf(String::isNotEmpty)
                    ?: listOf(job.text("addressLine1"), job.text("townCity"), job.text("postcode"))
                        .mapNotNull { it?.trim()?.takeIf(String::isNotEmpty) }.joinToString(", "),
                peopleOnSite = (pin.siteNumber("peopleCount") ?: 0.0).toInt(),
                bookings = (pin.siteNumber("bookingCount") ?: 0.0).toInt(),
                status = status,
            )
        }
        val dayText = engine.deadlineDayText(day, withYear = true) ?: return SiteState.RulesUnavailable
        return SiteState.Ready(SiteMapPage(day, dayText, views), offline = rows.any { it.failedSources > 0 })
    }
}
