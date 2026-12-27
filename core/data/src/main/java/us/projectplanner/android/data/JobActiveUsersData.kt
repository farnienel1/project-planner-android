package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.mapLatest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.JobActiveUsers
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.canViewJobActiveUsers
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.jobActiveUsers
import us.projectplanner.android.rulebook.rosterPeople
import us.projectplanner.android.rulebook.text

/** A job's Active users page. */
data class JobActiveUsersPage(
    val job: SiteJob,
    /** False when the organisation's jobs hold no job with this id and kind. */
    val found: Boolean,
    /** `canViewJobActiveUsers`: the tile's gate, asked again here. */
    val allowed: Boolean,
    /** `jobActiveUsers` over the whole booking history; null when not [found] or not [allowed]. */
    val users: JobActiveUsers?,
    /**
     * The server has answered for every booking list. False while only this phone's copy has (offline): people may be
     * missing, so an empty list is never "No booking history".
     */
    val complete: Boolean,
)

/** What the page is worked out from, one moment of [OrganizationData]'s lists; null: not loaded yet. */
data class JobActiveUsersInputs(
    val jobs: Live?,
    val managers: Live?,
    val users: Live?,
    val operatives: Live?,
    val subcontractors: Live?,
    val bookings: Live?,
    val managerBookings: Live?,
    val subcontractorBookings: Live?,
    val organizationDocument: Live?,
    val now: Long,
    /** [OrganizationData.downloadStartUnanswered]: the full archive could not be asked for. */
    val downloadUnanswered: Boolean,
    /** [OrganizationData.formerPeople]: deleted people keep their name on old bookings; null: no rulebook answer. */
    val formerPeople: List<JsonObject>? = emptyList(),
)

/** The signed-in person as `canViewJobActiveUsers` reads them: their stored users document with its id. */
internal fun Session.activeUsersViewer() = JsonObject(userDocument + ("id" to JsonPrimitive(uid)))

/**
 * Everyone booked on a job, with their days and hours (iOS `ProjectActiveOperativesView`), read only. Who is on it,
 * their one row, days, hours and order are `jobActiveUsers`; who may see it `canViewJobActiveUsers` (1.144.0, P32).
 *
 * It is a history page, so it asks for the full booking archive (RULEBOOK §1;
 * [OrganizationData.needWholeBookingHistory]) and stays loading until that download has started, never showing the
 * people of the shorter one as if they were all.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class JobActiveUsersData internal constructor(
    private val engine: RulebookEngine,
    private val session: Session,
    private val zone: String,
    private val jobId: String,
    private val kind: String,
    /** The organisation's working-hours settings on a day ([ScheduleSources.settings]). */
    private val settings: suspend (JsonObject, List<String>, Long) -> Map<String, JsonObject>?,
    private val needWholeHistory: () -> Unit,
    inputs: Flow<JobActiveUsersInputs>,
    /** Somebody pressed Try again ([PlannedListener.retryAsks]). */
    asked: Flow<Unit>? = null,
) {
    constructor(engine: RulebookEngine, sources: ScheduleSources, jobId: String, kind: String) : this(
        engine, sources.session, sources.zone, jobId, kind, sources::settings, sources.org::needWholeBookingHistory, inputs(sources), sources.org.asked,
    )

    /** The full archive is asked for once per opened page, and only for someone who may see it. */
    private var historyAsked = false

    val page: Flow<SiteState<JobActiveUsersPage>> = inputs.mapLatest(::build).startedAgain(asked) { it == SiteState.RulesUnavailable }.distinctUntilChanged()

    private suspend fun build(input: JobActiveUsersInputs): SiteState<JobActiveUsersPage> {
        val no = SiteState.RulesUnavailable
        val jobs = input.jobs
        val managers = input.managers
        // The gate reads the person's other ids from the users rows.
        val users = input.users
        if (jobs is Live.RulesUnavailable || managers is Live.RulesUnavailable || users is Live.RulesUnavailable) return no
        if (jobs !is Live.Rows || managers !is Live.Rows || users !is Live.Rows) return SiteState.Loading
        val ofKind = jobs.jobsOfKind(kind)
        val siteJob = SiteJob.find(ofKind, jobId, kind)
        fun without(found: Boolean, offline: Boolean) =
            SiteState.Ready(JobActiveUsersPage(siteJob, found = found, allowed = false, users = null, complete = true), offline, missing = jobs.missingNotRead())
        val job = SiteJob.row(ofKind, jobId) ?: return without(found = false, offline = jobs.failedSources > 0)
        val allowed = engine.canViewJobActiveUsers(session.activeUsersViewer(), job, managers.items, users.items) ?: return no
        if (!allowed) return without(found = true, offline = managers.failedSources + users.failedSources > 0)
        if (!historyAsked) {
            historyAsked = true
            needWholeHistory()
        }

        val lists = listOf(input.operatives, input.subcontractors, input.bookings, input.managerBookings, input.subcontractorBookings, input.organizationDocument)
        if (lists.any { it is Live.RulesUnavailable }) return no
        if (lists.any { it == null }) return SiteState.Loading
        val rows = lists.map { it as Live.Rows }
        val (operatives, subcontractors) = rows
        val bookings = rows.subList(2, 5)
        if (bookings.any { it.window != DownloadStart.From(null) }) return if (input.downloadUnanswered) no else SiteState.Loading
        val orgDoc = rows[5]
        val orgData = orgDoc.items.firstOrNull()
            ?: return if (ScheduleSources.organizationDocumentMissing(orgDoc)) no else SiteState.Loading

        // Any day's settings carry the whole working-hours state, which the rule reads per booking day (§4.3).
        val today = engine.dayKeyInOrganizationZone(DailyOverviewInput.iso(input.now), zone) ?: return no
        val day = settings(orgData, listOf(today), input.now)?.get(today) ?: return no
        val policyState = day["payrollPolicyState"]?.takeUnless { it is JsonNull } ?: day["payrollPolicy"] ?: JsonNull
        val roster = engine.rosterPeople(users.items)?.people ?: return no
        val answer = engine.jobActiveUsers(
            jobId = jobId,
            bookings = bookings[0].items,
            managerSiteBookings = bookings[1].items,
            subcontractorBookings = bookings[2].items,
            users = roster,
            operatives = operatives.items,
            managers = managers.items,
            subcontractors = subcontractors.items,
            policyState = policyState,
            timeZone = zone,
            formerPeople = input.formerPeople ?: return no,
        ) ?: return no
        val complete = rows.sumOf { it.failedSources } + users.failedSources + managers.failedSources + jobs.failedSources == 0 && bookings.none { it.fromCache }
        return SiteState.Ready(JobActiveUsersPage(siteJob, found = true, allowed = true, users = answer, complete = complete), offline = !complete)
    }

    private companion object {
        fun inputs(sources: ScheduleSources): Flow<JobActiveUsersInputs> {
            val org = sources.org
            val lists = combine(
                listOf(
                    org.jobs, org.managers, org.users, org.operatives, org.subcontractors, org.bookings, org.managerBookings,
                    org.subcontractorBookings, sources.organizationDocument,
                ),
            ) { it.toList() }
            return combine(lists, sources.midnight, org.downloadStartUnanswered, org.formerPeople) { live, now, unanswered, former ->
                JobActiveUsersInputs(live[0], live[1], live[2], live[3], live[4], live[5], live[6], live[7], live[8], now, unanswered, former)
            }
        }
    }
}
