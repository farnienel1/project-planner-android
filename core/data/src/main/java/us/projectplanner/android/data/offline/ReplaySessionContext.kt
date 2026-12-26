package us.projectplanner.android.data.offline

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.data.AccountLoad
import us.projectplanner.android.data.LinkedRowInputs
import us.projectplanner.android.data.Live
import us.projectplanner.android.data.MyProfile
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.ViewerState
import us.projectplanner.android.data.everyJobNamed
import us.projectplanner.android.rulebook.text

/**
 * Who is asking, for a queued booking delete's `canDeleteBooking` at replay (known issue #50): the read plans'
 * `JobAccessViewer`, the loaded jobs as their reader gives them, and the managers list rows. iOS: `JobAccessContext`
 * (`readViewer`, `jobFieldsById`, `managers`), read by `FirebaseBackend.offlineDeleteAllowed`.
 */
data class ReplayBookingAccess(
    val viewer: JsonObject,
    val jobs: List<JsonObject>,
    val managers: List<JsonObject>,
    /** The small works whose id one of the [jobs] has too (`Live.Rows.twinSmallWorks`), for a notice about one of them. */
    val twinSmallWorks: List<JsonObject> = emptyList(),
    /** A read behind the [jobs] failed (`Live.Rows.failedSources`): one that is not among them may still be stored. */
    val jobsFailed: Boolean = false,
) {
    /**
     * [jobs] to look one job up in by its id, when the booking, variation or material names the job's [collection]
     * (`jobCollection`, as web's `firestore.rules` `callerManagesJobIn`): a small work whose id a project has too comes
     * before that project. Null or `projects`: the project.
     */
    fun jobsFor(collection: String?): List<JsonObject> = if (collection == "smallWorks") twinSmallWorks + jobs else jobs

    /** The ids of the loaded jobs of one [collection], `projects` or `smallWorks`; an id stored in both is in both lists. */
    fun jobIds(collection: String): List<String> = (jobs + twinSmallWorks).filter { it.text("collection") == collection }.mapNotNull { it.text("id") }
}

/**
 * What a replay pass may read of the session that is open now, the way iOS's replay reads its in-memory stores
 * (`JobAccessContext`, `UserStore`, `OperativeStore`). Each answer is null when this phone cannot judge it (still
 * loading past the wait, or the rulebook had no answer): the caller then does what iOS does without it.
 */
interface OpenSessionReads {
    val session: Session

    /** The viewer, jobs and managers (iOS `JobAccessContext`), or null. */
    suspend fun bookingAccess(): ReplayBookingAccess?

    /** My Profile's linked Operatives row inputs ([AccountData.profile]'s `linkedRow`), or null. */
    suspend fun linkedRowInputs(): LinkedRowInputs?

    /**
     * The signed-in person's own leave records as the open session reads them ([us.projectplanner.android.data.OwnLeave],
     * `leaveRecordsForAccount`), for a queued leave request's check before it is sent; null when this phone cannot judge.
     */
    suspend fun ownLeaveRecords(): List<JsonObject>? = null

    /** The organisation's users as the open session reads them (`parseUserDocument`), for the notices; or null. */
    suspend fun roster(): List<JsonObject>? = null

    /** The Operatives list as the open session reads it (`parseOperativeDocument`), for the notices; or null. */
    suspend fun operatives(): List<JsonObject>? = null
}

/**
 * The session open on this phone, for the replay ([OutboxReplayer]). The app registers it when a session's data is
 * made and removes it when the session ends (`SessionDataViewModel`). A queued item of another organisation or
 * account never reads this one's data (iOS `offlineDeleteAllowed`: `sameOrganization` only).
 */
class ReplaySessionContext {
    @Volatile private var open: OpenSessionReads? = null
    private val organization = MutableStateFlow<String?>(null)

    /** [openOrganizationId], each time it changes: a company that opens is a reason to send what waits for it. */
    val openOrganization: StateFlow<String?> = organization.asStateFlow()

    /** The session open now, or null. */
    val session: Session? get() = open?.session

    fun opened(reads: OpenSessionReads) {
        open = reads
        organization.value = reads.session.organizationId
    }

    /** Only the session that registered [reads] is removed (a newer one stays). */
    fun closed(reads: OpenSessionReads) {
        if (open !== reads) return
        open = null
        organization.value = null
    }

    /**
     * The organisation open now, or null when no session is open (iOS `resolvedOrganizationIdForOfflineWrites`): a
     * booking save checks it before each write, so a company switched mid-save writes nothing ([BookingSaver]).
     */
    fun openOrganizationId(): String? = open?.session?.organizationId

    /**
     * The open session when it is [organizationId] for [userId], or null. Organisation ids compare trimmed and without
     * case, as iOS `normalizedOrganizationId`; the account exactly (trimmed), as the replay's own account check.
     */
    fun current(organizationId: String, userId: String): OpenSessionReads? {
        val reads = open ?: return null
        val org = organizationId.trim()
        if (org.isEmpty() || !reads.session.organizationId.trim().equals(org, ignoreCase = true)) return null
        if (reads.session.uid.trim() != userId.trim()) return null
        return reads
    }
}

/**
 * [OpenSessionReads] over the session's live lists (`OrganizationData.viewer`, `jobs`, `managers`, and
 * `AccountData.profile`). Waits at most [waitMillis] for a list that is still loading (Kotlin plumbing, as
 * `ComplianceData.OFFLINE_WAIT_MS`); a list the rulebook could not read answers null, never a guess.
 *
 * @param profile made on first use: the profile's listeners run only while a replay reads it.
 */
class SessionListsReplayReads(
    override val session: Session,
    private val viewer: Flow<ViewerState>,
    private val jobs: Flow<Live?>,
    private val managers: Flow<Live>,
    profile: () -> Flow<AccountLoad<MyProfile>>,
    private val waitMillis: Long = WAIT_MILLIS,
    /** The organisation's users list (`OrganizationData.wholeRoster`), or null when not given. */
    private val users: Flow<Live>? = null,
    /** The person's own leave records ([us.projectplanner.android.data.OwnLeave]); null when not given or no answer. */
    private val ownLeave: (suspend () -> List<JsonObject>?)? = null,
    /** The organisation's Operatives list (`OrganizationData.operatives`), or null when not given. */
    private val operatives: Flow<Live>? = null,
) : OpenSessionReads {
    private val profileFlow by lazy(profile)

    override suspend fun bookingAccess(): ReplayBookingAccess? = waited {
        val ready = viewer.first { it !is ViewerState.Loading } as? ViewerState.Ready ?: return@waited null
        // Every job named, not only an operative's booked ones: a change is never judged without the job it is on.
        val jobRows = jobs.everyJobNamed().first() as? Live.Rows ?: return@waited null
        val managerRows = managers.first() as? Live.Rows ?: return@waited null
        ReplayBookingAccess(ready.viewer.viewer, jobRows.items, managerRows.items, jobRows.twinSmallWorks, jobsFailed = jobRows.failedSources > 0)
    }

    override suspend fun linkedRowInputs(): LinkedRowInputs? = waited {
        (profileFlow.first { it !is AccountLoad.Loading } as? AccountLoad.Ready)?.value?.linkedRow
    }

    override suspend fun ownLeaveRecords(): List<JsonObject>? = ownLeave?.let { read -> waited { read() } }

    override suspend fun roster(): List<JsonObject>? = users?.let { list -> waited { (list.first() as? Live.Rows)?.items } }

    override suspend fun operatives(): List<JsonObject>? = operatives?.let { list -> waited { (list.first() as? Live.Rows)?.items } }

    private suspend fun <T> waited(block: suspend () -> T?): T? = try {
        withTimeoutOrNull(waitMillis) { block() }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // A list that failed to read: this phone cannot judge, as when it is not loaded.
        null
    }

    companion object {
        /** How long a replay waits for a list still loading (Kotlin plumbing, as `ComplianceData.OFFLINE_WAIT_MS`). */
        const val WAIT_MILLIS = 5_000L
    }
}
