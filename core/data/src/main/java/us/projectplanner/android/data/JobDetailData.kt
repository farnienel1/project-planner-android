package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.shareIn
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.canCreateJob
import us.projectplanner.android.rulebook.canEditJob
import us.projectplanner.android.rulebook.canScheduleOperatives
import us.projectplanner.android.rulebook.canOpenSiteAudit
import us.projectplanner.android.rulebook.canSeeVariations
import us.projectplanner.android.rulebook.canViewJobActiveUsers
import us.projectplanner.android.rulebook.effectivePermissions
import us.projectplanner.android.rulebook.flag
import us.projectplanner.android.rulebook.jobManagerDisplayNames
import us.projectplanner.android.rulebook.jobManagerRoster
import us.projectplanner.android.rulebook.jobTileBadges
import us.projectplanner.android.rulebook.jobTypeDisplayName
import us.projectplanner.android.rulebook.jobWorkStatus
import us.projectplanner.android.rulebook.openMapsForProject
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.tidyUkPostcodesInText
import us.projectplanner.android.rulebook.worksCardDeadline
import us.projectplanner.android.rulebook.worksCardProgress

/** A Manage tile on a job's page, in the iPhone's order (`ProjectDetailView.DetailTile`). */
enum class JobTile { Scheduling, Visibility, Tasks, Materials, HealthSafety, Deadlines, SiteAudit, Variations, ActiveUsers }

/** A job's page. */
sealed interface JobDetailState {
    data object Loading : JobDetailState
    data object RulesUnavailable : JobDetailState

    /** The job is not among the jobs this person's reads returned (iOS "Project unavailable"). */
    data object NotFound : JobDetailState

    /** Not among the rows this phone has, and nobody can say that it is not there ([missingNotRead]). */
    data class Unread(val why: NotRead) : JobDetailState

    data class Ready(
        /** The job as `parseJobDocument` read it. */
        val job: JsonObject,
        /** `projects` or `smallWorks`. */
        val collection: String,
        /** `jobWorkStatus`. */
        val status: String,
        /** `jobTypeDisplayName`; null on small works (the iPhone shows no type pill there). */
        val typeLabel: String?,
        /** The tiles this person gets, in order. */
        val tiles: List<JobTile>,
        /** `jobTileBadges`: `tentativeBookings`, `openTasks`, `activeUsers`. A 0 of a list that was not read is left out ([NotRead]). */
        val badges: Map<String, Int>,
        /** `jobManagerDisplayNames(job, roster)`: the job's current managers, in order (the Details "Manager" row). */
        val managerNames: List<String>,
        /** `worksCardProgress`: the hero's bar and "% Complete", 0–100. */
        val progress: Int,
        /** `worksCardDeadline`: `kind` (`remaining`, `completed`, `inactive`, `none`), `days` and `label`, the hero's days stat. */
        val deadline: JsonObject,
        val operativeMode: Boolean,
        /** `canEditJob(viewer, job, kind, managers)`: the bar's Edit button (iOS `canEditCurrentWorkItem`, A40). */
        val canEdit: Boolean = false,
        /**
         * `openMapsForProject(job)`: the link the Location page's Maps buttons open (the pin when the job uses one,
         * else the address searched); null when there is nothing the rule can map, and the buttons are hidden.
         */
        val mapsUrl: String? = null,
        /** The stored `siteAddress` as shown (`tidyUkPostcodesInText`, iOS `displaySiteAddress`); null when blank. */
        val siteAddress: String? = null,
        val fromCache: Boolean,
        val failedSources: Int,
    ) : JobDetailState
}

/**
 * A project or small work's page (iOS `ProjectDetailView`), read only. Status, type, the tiles each person gets and
 * their badges are the rulebook's (`jobWorkStatus`, `jobTypeDisplayName`, `canScheduleOperatives`, `canCreateJob`,
 * `canSeeVariations`, `canViewJobActiveUsers`, `effectivePermissions`, `jobTileBadges`).
 *
 * The hero's bar, "% Complete" and days stat are the job card's (`worksCardProgress`, `worksCardDeadline`, P19 in
 * 1.122.2), and the Manager row is `jobManagerDisplayNames`. iOS has no wrapper for these yet (P19 Part B hand-off): it
 * still works them out in Swift (`WorksListProgress`, `heroDaysLeftStat`, `managerDisplayName`; known issue #45).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class JobDetailData(
    private val engine: RulebookEngine,
    private val org: OrganizationData,
    private val tasks: TasksData,
    private val session: Session,
    private val jobId: String,
    private val collection: String,
    scope: CoroutineScope,
    nowMs: () -> Long = System::currentTimeMillis,
    /** The phone's connection: online, a job that is not here yet is loading until the server has answered ([missing]). */
    online: Flow<Boolean> = flowOf(false),
) {
    /** False, then true once the server has had [WarningsData.WAIT_FOR_SERVER_MS] to answer, as My schedule waits. */
    private val waited: Flow<Boolean> = flow {
        emit(false)
        delay(WarningsData.WAIT_FOR_SERVER_MS)
        emit(true)
    }

    private val midnight: Flow<Long> = organizationMidnights(engine, session.timeZone, nowMs)
        .shareIn(scope, SharingStarted.WhileSubscribed(5_000), 1)

    val state: Flow<JobDetailState> = combine(
        listOf(
            org.viewer, org.jobs, org.users, org.operatives, org.managers, org.bookings, org.managerBookings, org.subcontractorBookings, tasks.board, midnight, org.formerPeople,
            online.distinctUntilChanged(), waited,
        ),
    ) { it.toList() }
        .mapLatest { build(it) }
        .startedAgain(org.asked) { it == JobDetailState.RulesUnavailable }
        .distinctUntilChanged()
        .shareIn(scope, SharingStarted.WhileSubscribed(5_000), 1)

    private suspend fun build(values: List<Any?>): JobDetailState {
        val viewer = values[0] as ViewerState
        val lists = values.subList(1, 8).map { it as Live? }
        val board = values[8] as TaskBoardState
        val now = DailyOverviewInput.iso(values[9] as Long)
        @Suppress("UNCHECKED_CAST")
        val formerPeople = values[10] as List<JsonObject>? ?: return JobDetailState.RulesUnavailable
        if (viewer is ViewerState.RulesUnavailable || lists.any { it is Live.RulesUnavailable } || board is TaskBoardState.RulesUnavailable) {
            return JobDetailState.RulesUnavailable
        }
        if (viewer !is ViewerState.Ready || lists.any { it == null } || board !is TaskBoardState.Ready) return JobDetailState.Loading
        val rows = lists.map { it as Live.Rows }
        val (jobs, users, operatives, managers, bookings) = rows
        val managerBookings = rows[5]
        val subcontractorBookings = rows[6]
        val no = JobDetailState.RulesUnavailable
        val job = jobs.jobsOfKind(collection).firstOrNull { it.text("id") == jobId }
            ?: return missing(jobs, online = values[11] as Boolean, waited = values[12] as Boolean)
        val who = viewer.viewer.viewer
        val role = who["role"] as? JsonObject ?: return no
        val operative = operativeMode(who)

        val status = engine.jobWorkStatus(job, now, session.timeZone) ?: return no
        val type = if (collection == "smallWorks") null else engine.jobTypeDisplayName(job, collection) ?: return no

        fun idEmail(row: JsonObject) = JsonObject(mapOf("id" to (row["id"] ?: JsonNull), "email" to (row["email"] ?: JsonNull)))
        val tiles = if (operative) {
            val permissions = engine.effectivePermissions(session.userDocument) ?: return no
            listOfNotNull(
                JobTile.Tasks,
                JobTile.Materials.takeIf { permissions.flag("materials") == true },
                JobTile.HealthSafety,
                JobTile.Deadlines,
                JobTile.SiteAudit.takeIf { engine.canOpenSiteAudit(session.userDocument) ?: return no },
            )
        } else {
            listOfNotNull(
                JobTile.Scheduling.takeIf { engine.canScheduleOperatives(session.userDocument) ?: return no },
                JobTile.Visibility.takeIf { engine.canCreateJob(who, collection) ?: return no },
                JobTile.Tasks,
                JobTile.Materials,
                JobTile.HealthSafety,
                JobTile.Deadlines,
                JobTile.SiteAudit,
                JobTile.Variations.takeIf { engine.canSeeVariations(role) ?: return no },
                JobTile.ActiveUsers.takeIf {
                    engine.canViewJobActiveUsers(session.activeUsersViewer(), job, managers.items.map(::idEmail), users.items) ?: return no
                },
            )
        }

        val badges = engine.jobTileBadges(JsonObject(mapOf(
            "jobId" to JsonPrimitive(jobId),
            "bookings" to JsonArray(bookings.items),
            "managerSiteBookings" to JsonArray(managerBookings.items),
            "subcontractorBookings" to JsonArray(subcontractorBookings.items),
            // RULEBOOK §34: the Tasks badge counts the tasks this viewer may see (`visibleTasksForViewer`).
            "tasks" to JsonArray(board.visible),
            "people" to JsonArray(users.items + operatives.items.map(::idEmail) + managers.items.map(::idEmail)),
            // 1.160.0: one deleted person's ids count once, as on the job's Active users list.
            "formerPeople" to JsonArray(formerPeople),
        ))) ?: return no
        val bookingsUnread = listOf(bookings, managerBookings, subcontractorBookings).any { it.notRead() != null }

        // The same roster the job cards name managers from (`WorksListData`): the managers catalogue and every users row.
        val managerNames = engine.jobManagerDisplayNames(job, jobManagerRoster(managers.items, users.items, session.organizationId)) ?: return no
        val progress = engine.worksCardProgress(job, now, session.timeZone) ?: return no
        val deadline = engine.worksCardDeadline(job, now, session.timeZone) ?: return no
        // No answer hides Edit only; the page itself does not need it.
        val canEdit = engine.canEditJob(who, job, collection, managers.items.map(::idEmail)) == true
        // P49 (the website's rule): the pin when the job uses one, else a mappable address; no link hides the buttons.
        // No answer hides the buttons only (as Edit above): the page itself does not need it.
        val mapsUrl = engine.openMapsForProject(job)?.value
        // The address as iOS shows it: every UK postcode in it "SW1X 9HR" (`displaySiteAddress`).
        val siteAddress = job.text("siteAddress")?.trim()?.takeIf { it.isNotEmpty() }?.let { engine.tidyUkPostcodesInText(it) ?: return no }

        return JobDetailState.Ready(
            job = job,
            collection = collection,
            status = status,
            typeLabel = type,
            tiles = tiles,
            badges = knownBadges(badges, tasksUnread = board.tasksUnread != null, bookingsUnread = bookingsUnread),
            managerNames = managerNames,
            progress = progress,
            deadline = deadline,
            operativeMode = operative,
            canEdit = canEdit,
            mapsUrl = mapsUrl,
            siteAddress = siteAddress,
            fromCache = rows.any { it.fromCache } || board.fromCache,
            failedSources = rows.sumOf { it.failedSources } + board.failedSources,
        )
    }

    internal companion object {
        /** [badges] without a 0 that only says that its list was not read ([NotRead]): the tile and the hero then show no number. */
        fun knownBadges(badges: Map<String, Int>, tasksUnread: Boolean, bookingsUnread: Boolean): Map<String, Int> =
            badges.filterNot { (key, count) -> count == 0 && if (key == "openTasks") tasksUnread else bookingsUnread }

        /**
         * The job is not among [jobs]: "not found" only when the server answered without it, and when it can't still be on its way. The page is loading instead while a
         * list that names an operative's jobs, or a job it names, has said nothing at all (a failed read and this phone's copy
         * count as an answer), as the job's other pages, and, [online], while the server has not answered for all of [jobs]:
         * that for [WarningsData.WAIT_FOR_SERVER_MS] at most ([waited] after it), and then not read.
         */
        fun missing(jobs: Live.Rows, online: Boolean, waited: Boolean): JobDetailState =
            if (jobs.moreToCome || !waited && online && jobs.fromCache) JobDetailState.Loading
            else jobs.missingNotRead()?.let { JobDetailState.Unread(it.after(waited)) } ?: JobDetailState.NotFound
    }
}
