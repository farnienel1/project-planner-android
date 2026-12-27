package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.shareIn
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.canCreateJob
import us.projectplanner.android.rulebook.flag
import us.projectplanner.android.rulebook.jobHiddenFromPeople
import us.projectplanner.android.rulebook.listedRosterUsers
import us.projectplanner.android.rulebook.personIdSets
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.userRosterSegments

/** One operative account on a job's View page. */
data class VisibilityPerson(
    val id: String,
    /** `parseUserDocument`'s `displayName`, or the email when there is none (as iOS). */
    val name: String,
    val email: String,
    /** `userRosterSegment`: `active`, `inactive` or `pending`. */
    val segment: String,
    /** The job is not hidden from them (`jobHiddenFromPerson`, 1.132.0 P31). */
    val canSee: Boolean,
    /** Every id they go by, own id first (`personIdSet` over the roster): what a tick passes to `hiddenOperativeIdsAfterToggle`. */
    val ids: List<String> = listOf(id),
)

/** A job's View page. */
data class JobVisibilityPage(
    val job: SiteJob,
    /** False when the organisation's jobs hold no job with this id and kind: the page says it was not found. */
    val found: Boolean,
    /** `canCreateJob(viewer, kind)` (iOS `canManageWorkCatalogue`): the tile's gate. */
    val allowed: Boolean,
    /** The organisation's operative-mode accounts, by name. */
    val people: List<VisibilityPerson>,
    /** The job as `parseJobDocument` read it, for a tick's save ([JobEditor.setOperativeSees]); null when not found. */
    val row: JsonObject? = null,
)

/**
 * A job's "View" page (iOS `ProjectVisibilitySettingsView`): the organisation's operative-mode accounts
 * (`parseUserDocument`'s `permissions.operativeMode`, as iOS `permissions.operativeMode`) that `listedRosterUsers`
 * lists, each with its `userRosterSegment` for the All / Active / Inactive / Pending filter and whether the job's
 * hide list hides the job from any id they go by (`personIdSet`, then `jobHiddenFromPerson`, 1.132.0 P31, as iOS
 * `ProjectDetailView.isHidden` and web `ProjectVisibilityPage`).
 *
 * A tick is saved by [JobEditor.setOperativeSees]. With the organisation's claimed emails ([claimedEmailsOf], iOS
 * `userStore.organizationUserEmailClaims`) the rulebook leaves out what is left of an invite that was taken back.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class JobVisibilityData(
    private val engine: RulebookEngine,
    private val org: OrganizationData,
    private val jobId: String,
    private val kind: String,
    scope: CoroutineScope,
    claimedEmails: Flow<List<String>?> = flowOf(null),
) {
    /** Just this job out of the organisation's jobs, so another job's change doesn't rerun the page. */
    private val thisJob: Flow<JobSlice> = org.jobs.map { jobs ->
        when (jobs) {
            is Live.RulesUnavailable -> JobSlice.RulesUnavailable
            !is Live.Rows -> JobSlice.Loading
            else -> {
                val ofKind = jobs.jobsOfKind(kind)
                JobSlice.Rows(
                    job = ofKind.firstOrNull { it.text("id") == jobId },
                    siteJob = SiteJob.find(ofKind, jobId, kind),
                    failedSources = jobs.failedSources,
                    missing = jobs.missingNotRead(),
                )
            }
        }
    }.distinctUntilChanged()

    private sealed interface JobSlice {
        data object Loading : JobSlice
        data object RulesUnavailable : JobSlice
        data class Rows(val job: JsonObject?, val siteJob: SiteJob, val failedSources: Int, val missing: NotRead?) : JobSlice
    }

    val page: Flow<SiteState<JobVisibilityPage>> = combine(org.viewer, thisJob, org.users, claimedEmails.distinctUntilChanged(), ::Inputs)
        .mapLatest { build(it.viewer, it.job, it.users, it.claimedEmails) }
        .startedAgain(org.asked) { it == SiteState.RulesUnavailable }
        .distinctUntilChanged()
        .shareIn(scope, SharingStarted.WhileSubscribed(5_000), 1)

    private data class Inputs(val viewer: ViewerState, val job: JobSlice, val users: Live?, val claimedEmails: List<String>?)

    private suspend fun build(viewer: ViewerState, slice: JobSlice, users: Live?, claimedEmails: List<String>?): SiteState<JobVisibilityPage> {
        val no = SiteState.RulesUnavailable
        if (viewer is ViewerState.RulesUnavailable || slice is JobSlice.RulesUnavailable || users is Live.RulesUnavailable) return no
        if (viewer !is ViewerState.Ready || slice !is JobSlice.Rows || users !is Live.Rows) return SiteState.Loading
        val job = slice.job
        val siteJob = slice.siteJob
        val allowed = engine.canCreateJob(viewer.viewer.viewer, kind) ?: return no
        val offline = slice.failedSources > 0 || users.failedSources > 0
        if (!allowed || job == null) return SiteState.Ready(JobVisibilityPage(siteJob, found = job != null, allowed, emptyList()), offline, missing = slice.missing)
        val operatives = users.items.filter { (it["permissions"] as? JsonObject)?.flag("operativeMode") == true }
        val listed = engine.listedRosterUsers(operatives, claimedEmails) ?: return no
        val segments = engine.userRosterSegments(listed) ?: return no
        val ids = listed.map { it.text("id").orEmpty() }
        // iOS `personIds(user)`: the id, then the same-email and former ids; here the rulebook's `personIdSet` over the whole roster.
        val personIds = engine.personIdSets(listed, users.items) ?: return no
        // As stored, even when not a list: the rulebook answers for a value Android does not understand (none: "Couldn't load").
        val hidden = engine.jobHiddenFromPeople(job["hiddenOperativeUserIds"] ?: JsonArray(emptyList()), personIds) ?: return no
        val people = listed.mapIndexed { i, row ->
            val email = row.text("email").orEmpty()
            VisibilityPerson(
                id = ids[i],
                name = row.text("displayName")?.trim()?.takeIf { it.isNotEmpty() } ?: email,
                email = email,
                segment = segments[i],
                canSee = !hidden[i],
                ids = personIds[i],
            )
        }.sortedBy { it.name } // Display order only, as iOS sorts by name.
        // Nobody to hide it from is said only once the server has given the people: this phone may hold a few of them.
        val missing = users.missingNotRead()
        return SiteState.Ready(JobVisibilityPage(siteJob, found = true, allowed = true, people, row = job), offline, unread = missing.takeIf { people.isEmpty() }, missing = missing)
    }
}

/**
 * The organisation's claimed emails (`organizations/{org}/userEmails` document ids), as iOS
 * `UserStore.organizationUserEmailClaims`. Null when the read failed, or while only the phone's saved
 * copy is in, which can be empty or part of the list: `listedRosterUsers` then keeps an emailed invite.
 */
fun claimedEmailsOf(listener: PlannedListener, organizationId: String): Flow<List<String>?> =
    listener.listen(organizationId, listOf(PlannedQuery.All("userEmails"))).map { it.claimedEmails() }

/** [claimedEmailsOf] for one answer: waits while only the phone's saved copy is in. Null when the read failed. */
suspend fun claimedEmailsOnce(listener: PlannedListener, organizationId: String): List<String>? =
    listener.listen(organizationId, listOf(PlannedQuery.All("userEmails"))).first { it.failedSources > 0 || it.serverAnswered }.claimedEmails()

internal fun PlannedRows.claimedEmails(): List<String>? = if (failedSources > 0 || !serverAnswered) null else documents.map { it.id }.sorted()
