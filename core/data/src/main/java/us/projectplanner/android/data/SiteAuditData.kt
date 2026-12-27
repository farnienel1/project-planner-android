package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SiteAuditListStats
import us.projectplanner.android.rulebook.WorksListAnswerCache
import us.projectplanner.android.rulebook.calendarDaysBetween
import us.projectplanner.android.rulebook.canEditSiteAudits
import us.projectplanner.android.rulebook.canOpenSiteAudit
import us.projectplanner.android.rulebook.dayKeyTextEach
import us.projectplanner.android.rulebook.dayKeysInOrganizationZone
import us.projectplanner.android.rulebook.flag
import us.projectplanner.android.rulebook.nameInitials
import us.projectplanner.android.rulebook.parseCompanyDetails
import us.projectplanner.android.rulebook.parsePersonalSiteAudits
import us.projectplanner.android.rulebook.normalizeDocumentIds
import us.projectplanner.android.rulebook.parseSiteAudits
import us.projectplanner.android.rulebook.personalSiteAuditCreateLabel
import us.projectplanner.android.rulebook.personalSiteAuditPrivateNote
import us.projectplanner.android.rulebook.personalSiteAuditSectionLabel
import us.projectplanner.android.rulebook.personalSiteAuditTitles
import us.projectplanner.android.rulebook.personalSiteAuditsCollection
import us.projectplanner.android.rulebook.personalSiteAuditsFor
import us.projectplanner.android.rulebook.safeExternalUrls
import us.projectplanner.android.rulebook.siteAuditAuthoredJobIds
import us.projectplanner.android.rulebook.siteAuditItemTakenMsEach
import us.projectplanner.android.rulebook.siteAuditListOrder
import us.projectplanner.android.rulebook.siteAuditListStats
import us.projectplanner.android.rulebook.siteAuditReferenceCodes
import us.projectplanner.android.rulebook.siteAuditTypeChips
import us.projectplanner.android.rulebook.siteAuditsVisibleToViewer
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.worksListMembership
import us.projectplanner.android.rulebook.worksTabs

/**
 * One item of a site audit. [photoUrl] is `safeExternalUrl` of the stored image link (null: none, or refused);
 * [photoRef] is the stored `imageURL` as written, for "Report a problem with this file" (`fileReportStoragePath`
 * decides, as iOS passes the raw `imageURL`).
 */
data class SiteAuditItemView(
    val id: String,
    val title: String,
    val location: String,
    val assignee: String,
    val comments: String,
    val photoUrl: String?,
    val photoRef: String = "",
    val annotations: String = "",
    /** When the photo was taken (`siteAuditItemTakenMs`, [personalAuditTakenTexts]): "11 Dec 2026, 14:05"; blank for none. */
    val takenText: String = "",
)

/** A submitted site audit (`parseSiteAuditDocument`). */
data class SiteAuditView(
    val id: String,
    /** The stored type text ("Pre-Start", "General", "Variations", "Snags"). */
    val type: String,
    val customTitle: String,
    val jobNumber: String,
    val jobName: String,
    val authorName: String,
    /** The audit's organisation day (`dayKey`). */
    val dayKey: String?,
    /** `taskDateText(dayKey)`: "11 Dec 2026". */
    val dayText: String,
    val createdAtMs: Long?,
    val items: List<SiteAuditItemView>,
    /** The audit as `parseSiteAuditDocument` read it: the report PDF is made from it (`siteAuditReportInput`). */
    val audit: JsonObject = JsonObject(emptyMap()),
    /** The type it is counted and shown under (`siteAuditTypeChip`): one of the four. */
    val chip: String = type,
    /** `siteAuditReferenceCode`: "SA-J1042-1796000000", as its report prints it. */
    val reference: String = "",
    /** This person may change it (`canEditSiteAudit`). */
    val mayChange: Boolean = false,
)

/**
 * A job's Site audits page. [reportJob] is the job as `siteAuditReportInput` reads it (`clientName`, `addressLine1`,
 * `addressLine2`, `townCity`, `postcode`; iOS `SiteAuditPDFBuilder.job(for:)`), null when this person's lists do not hold
 * the job (iOS passes no job then either).
 */
data class SiteAuditsPage(
    val job: SiteJob,
    val audits: List<SiteAuditView>,
    val reportJob: JsonObject? = null,
    /** `siteAuditListStats` of [audits]: the figures and the type chips above the list. */
    val stats: SiteAuditListStats? = null,
    /** When the audit made last was submitted ([SiteAuditListStats.last] says by whom), as [SentMoment] counts the days. */
    val lastSubmitted: SentMoment? = null,
)

/**
 * An item of a personal site audit. [takenText] is [takenAtMs] in the organisation's zone ([personalAuditTakenTexts]:
 * "11 Dec 2026, 14:05"), blank for none.
 *
 * Its photo (the stored `imagePath`, a private Storage file) as [openableStoredFileRefs] answers it, exactly what
 * [StoredFileFetcher.fetch] will open: [photoRef] is the reference to fetch (a link, or a path read through
 * Storage, as `storedFileTarget` answers), null for none or refused. [photoRefused] is true when the item
 * has a stored path the rulebook refuses: the page says the photo could not be read and nothing is downloaded.
 */
data class PersonalAuditItemView(
    val id: String,
    val title: String,
    val location: String,
    val comments: String,
    val assignee: String,
    val takenAtMs: Long?,
    val takenText: String = "",
    val photoRef: String? = null,
    val photoRefused: Boolean = false,
)

/** A personal site audit (`parsePersonalSiteAuditDocument`), titled by `personalSiteAuditTitle`. */
data class PersonalAuditView(
    val id: String,
    val title: String,
    val type: String,
    val jobNumber: String,
    val jobName: String,
    val customTitle: String,
    val dayKey: String,
    /** `taskDateText(date)`: "11 Dec 2026". */
    val dayText: String,
    val authorName: String,
    val items: List<PersonalAuditItemView>,
    /** The audit as `parsePersonalSiteAuditDocument` read it: a claim's frozen copy is made from it (parity A69). */
    val audit: JsonObject = JsonObject(emptyMap()),
)

/**
 * The person's own site audits, with the rulebook's section label, privacy note and [createLabel]
 * (`PERSONAL_SITE_AUDIT_CREATE_LABEL`, "Create Personal Site Audit").
 */
data class PersonalAuditsPage(val label: String, val note: String, val audits: List<PersonalAuditView>, val createLabel: String = "")

/**
 * A job's submitted site audits, read as iOS `SiteAuditProjectHubView` reads them (`siteAudits` where `projectId` is the
 * job, `parseSiteAuditDocument`), in `siteAuditListOrder`'s order. Which of them this person sees is
 * `siteAuditsVisibleToViewer` with every id they go by (iOS `siteAuditsForCurrentUser`): an operative the ones marked
 * visible to operatives and their own. The job is asked for under every spelling of its id ([jobSiteAudits]).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SiteAuditData(
    private val engine: RulebookEngine,
    private val org: OrganizationData,
    listener: PlannedListener,
    private val session: Session,
    private val jobId: String,
    private val kind: String,
    scope: CoroutineScope,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    val page: Flow<SiteState<SiteAuditsPage>> = combine(org.viewer, org.jobs, jobSiteAudits(engine, listener, session, jobId)) { viewer, jobs, rows -> Triple(viewer, jobs, rows) }
        .mapLatest { (viewer, jobs, rows) -> build(viewer, jobs, rows) }
        .startedAgain(org.asked) { it == SiteState.RulesUnavailable }
        .distinctUntilChanged()
        .shareIn(scope, SharingStarted.WhileSubscribed(5_000), 1)

    internal suspend fun build(viewer: ViewerState, jobs: Live?, rows: Live): SiteState<SiteAuditsPage> {
        if (viewer is ViewerState.RulesUnavailable || jobs is Live.RulesUnavailable || rows is Live.RulesUnavailable) return SiteState.RulesUnavailable
        if (viewer !is ViewerState.Ready || jobs !is Live.Rows || rows !is Live.Rows) return SiteState.Loading
        val operative = viewer.operativeMode() ?: return SiteState.RulesUnavailable
        val theirs = engine.siteAuditsVisibleToViewer(rows.items, operative, viewer.personIds()) ?: return SiteState.RulesUnavailable
        val visible = engine.siteAuditListOrder(theirs, session.timeZone) ?: return SiteState.RulesUnavailable
        val job = (engine.jobWithId(jobs.jobsKindFirst(kind), jobId) ?: return SiteState.RulesUnavailable).value
        val mayChange = engine.mayChangeSiteAudits(session, visible) ?: return SiteState.RulesUnavailable
        val views = siteAuditViews(engine, visible, session.timeZone)?.mapIndexed { at, view -> view.copy(mayChange = mayChange[at]) } ?: return SiteState.RulesUnavailable
        val stats = engine.siteAuditListStats(visible) ?: return SiteState.RulesUnavailable
        val lastSubmitted = stats.last?.createdAtMs?.let { submitted(it) ?: return SiteState.RulesUnavailable }
        return SiteState.Ready(
            SiteAuditsPage(
                SiteJob(jobId, kind, job?.text("jobNumber").orEmpty(), job?.text("siteName").orEmpty()),
                views,
                siteAuditReportJob(job),
                stats,
                lastSubmitted,
            ),
            offline = rows.failedSources > 0 || jobs.failedSources > 0,
            unread = rows.notRead(),
            missing = rows.missingNotRead(),
        )
    }

    /** The organisation's day of [atMs] (`dayKeysInOrganizationZone`) and how many days before its today that was (`calendarDaysBetween`). */
    private suspend fun submitted(atMs: Long): SentMoment? {
        val (day, today) = engine.dayKeysInOrganizationZone(listOf(atMs, nowMs()).map(DailyOverviewInput::iso), session.timeZone) ?: return null
        return SentMoment(atMs, day, engine.calendarDaysBetween(day, today) ?: return null)
    }
}

/** Whether [session]'s person may change each of [audits], as they are stored or as the reader gives them (`canEditSiteAudit`). */
internal suspend fun RulebookEngine.mayChangeSiteAudits(session: Session, audits: List<JsonObject>): List<Boolean>? = canEditSiteAudits(
    audits.map { it["createdByUserId"] }, session.userDocument, session.uid, session.user["formerUserIds"], JsonPrimitive(session.organizationId), homeOrganizationOf(session.userDocument),
)

/**
 * A job's `siteAudits`, live, each through `parseSiteAuditDocument`: `projectId in jobIdQueryValues([jobId])`, because an
 * older iPhone build stored the job's id in capitals (iOS `JobKeys.queryValues(for:)`; web compares without case). Asked
 * with the id as stored alone, a job's older audits were missing.
 */
internal fun jobSiteAudits(engine: RulebookEngine, listener: PlannedListener, session: Session, jobId: String): Flow<Live> =
    listener.readRows(session.organizationId, jobQueries(engine, "siteAudits", jobId)) { engine.parseSiteAudits(it, session.timeZone) }

/**
 * The job with [id] among [jobs], whichever case it is written in (`normalizeDocumentId`); [Answered.value] null when the
 * list does not hold it. Null without an answer.
 */
suspend fun RulebookEngine.jobWithId(jobs: List<JsonObject>, id: String): Answered<JsonObject>? = jobsWithIds(jobs, listOf(id))?.let { Answered(it.single()) }

/**
 * [jobWithId] for each of [ids], in order; null in the place of one the list does not hold. The jobs' own ids are asked for once, and only for an id
 * no job has letter for letter. Null as a whole without an answer.
 */
private suspend fun RulebookEngine.jobsWithIds(jobs: List<JsonObject>, ids: List<String>): List<JsonObject?>? {
    if (jobs.isEmpty() || ids.isEmpty()) return ids.map { null }
    // One id written as its job writes it: found by going through the list, with nothing made for the others.
    ids.singleOrNull()?.let { id -> jobs.firstOrNull { it.text("id") == id } }?.let { return listOf(it) }
    val written = HashMap<String, JsonObject>()
    for (job in jobs) job.text("id")?.let { written.putIfAbsent(it, job) }
    val others = ids.filter { it !in written }.distinct()
    if (others.isNotEmpty()) {
        val keys = normalizeDocumentIds(jobs.map { it.text("id").orEmpty() } + others) ?: return null
        val byKey = HashMap<String, JsonObject>()
        jobs.forEachIndexed { at, job -> byKey.putIfAbsent(keys[at], job) }
        others.forEachIndexed { at, id -> byKey[keys[jobs.size + at]]?.let { written[id] = it } }
    }
    return ids.map { written[it] }
}

/**
 * The job the stored booking [booking] is on, for who may change it: the one with [jobId] (`bookingJobId`; ids compared
 * as the rulebook does, [jobWithId]) among [jobs], after [twinSmallWorks] (the small works whose id a project has too,
 * `Live.Rows.twinSmallWorks`) when the booking says it is a small work's (`jobCollection`, as web's `firestore.rules`
 * `callerManagesJobIn`). [Answered.value] null when it is not loaded; null without an answer.
 */
suspend fun RulebookEngine.jobOfBooking(booking: JsonObject, jobId: String, jobs: List<JsonObject>, twinSmallWorks: List<JsonObject>): Answered<JsonObject>? =
    jobsOfBookings(listOf(booking to jobId), jobs, twinSmallWorks)?.let { Answered(it.single()) }

/**
 * [jobOfBooking] for each of [bookings] (a stored booking and its job's id), in order, the jobs' ids asked for once. Null in the
 * place of one whose job is not loaded; null as a whole without an answer.
 */
suspend fun RulebookEngine.jobsOfBookings(bookings: List<Pair<JsonObject, String>>, jobs: List<JsonObject>, twinSmallWorks: List<JsonObject>): List<JsonObject?>? {
    val small = bookings.filter { (booking, _) -> booking.text("jobCollection") == "smallWorks" }.map { it.second }.distinct()
    val twins = small.zip(jobsWithIds(twinSmallWorks, small) ?: return null).toMap()
    val found = bookings.map { (booking, id) -> if (booking.text("jobCollection") == "smallWorks") twins[id] else null }
    val rest = bookings.filterIndexed { at, _ -> found[at] == null }.map { it.second }.distinct()
    val others = rest.zip(jobsWithIds(jobs, rest) ?: return null).toMap()
    return bookings.mapIndexed { at, (_, id) -> found[at] ?: others[id] }
}

/** Operative mode as the session's role has it (`taskViewerRole`); null when it does not say. */
private fun ViewerState.Ready.operativeMode(): Boolean? = (viewer.viewer["role"] as? JsonObject)?.flag("isOperativeMode")

/** Every id this person goes by (`personIdSet`). */
private fun ViewerState.Ready.personIds(): List<String> =
    (viewer.viewer["ids"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { id -> id.isString }?.content }.orEmpty()

/** The audits with each item's photo link checked by `safeExternalUrl`. Null when the engine had no answer. */
internal suspend fun siteAuditViews(engine: RulebookEngine, parsed: List<JsonObject>, timeZone: String): List<SiteAuditView>? {
    val items = parsed.map { it.siteRows("items") }
    val urls = engine.safeExternalUrls(items.flatten().map { it.text("imageURL") }) ?: return null
    val days = engine.dayKeyTextEach(parsed.map { it.text("dayKey").orEmpty() }) ?: return null
    val takenAt = engine.siteAuditItemTakenMsEach(items.flatten()) ?: return null
    val taken = personalAuditTakenTexts(engine, takenAt, timeZone) ?: return null
    val chips = engine.siteAuditTypeChips(parsed.map { it.text("type").orEmpty() }) ?: return null
    val references = engine.siteAuditReferenceCodes(parsed) ?: return null
    var at = 0
    return parsed.mapIndexed { index, audit ->
        SiteAuditView(
            id = audit.text("id").orEmpty(),
            type = audit.text("type").orEmpty(),
            customTitle = audit.text("customTitle").orEmpty(),
            jobNumber = audit.text("projectJobNumber").orEmpty(),
            jobName = audit.text("projectName").orEmpty(),
            authorName = audit.text("authorName").orEmpty(),
            dayKey = audit.text("dayKey"),
            dayText = days[index],
            createdAtMs = audit.siteLong("createdAtMs"),
            items = items[index].map { item ->
                SiteAuditItemView(
                    id = item.text("id").orEmpty(),
                    title = item.text("title").orEmpty(),
                    location = item.text("location").orEmpty(),
                    assignee = item.text("assignee").orEmpty(),
                    comments = item.text("comments").orEmpty(),
                    photoUrl = urls[at],
                    photoRef = item.text("imageURL").orEmpty(),
                    annotations = item.text("annotations").orEmpty(),
                    takenText = taken[at],
                ).also { at++ }
            },
            audit = audit,
            chip = chips[index],
            reference = references[index],
        )
    }
}

/**
 * The jobs of one [kind] (`projects` / `smallWorks`) for the Site audit hub.
 *
 * - [create]: the jobs a new audit may be made on: the ones this person sees (`visibleJobs` through [WorksListData]), when
 *   `canOpenSiteAudit` lets them add audits at all; else none (iOS `visibleProjectsForPicker`, web `siteAuditJobChoice`).
 * - [browse]: the jobs whose audits they may look at. For an operative also the jobs of the audits they wrote
 *   (`siteAuditAuthoredJobIds`; iOS `extraIdsForCurrentUser`), as far as the jobs' own list holds them.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SiteAuditJobsData(
    private val engine: RulebookEngine,
    private val org: OrganizationData,
    private val listener: PlannedListener,
    private val session: Session,
    private val kind: String,
    scope: CoroutineScope,
    works: Flow<WorksListState> = WorksListData(engine, org, listener, session, kind, scope).list,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    private val list = works.shareIn(scope, SharingStarted.WhileSubscribed(5_000), replay = 1)
    private val answers = WorksListAnswerCache()

    val create: Flow<SiteState<SiteAuditJobChoice>> = list.mapLatest { state ->
        when (state) {
            WorksListState.Loading -> SiteState.Loading
            WorksListState.RulesUnavailable -> SiteState.RulesUnavailable
            is WorksListState.Ready -> when (engine.canOpenSiteAudit(session.userDocument)) {
                null -> SiteState.RulesUnavailable
                false -> SiteState.Ready(SiteAuditJobChoice(), offline = false)
                true -> SiteState.Ready(
                    SiteAuditJobChoice(
                        allowed = true,
                        jobs = state.jobs(),
                        tabs = state.tabs.ids(),
                        reportJobs = state.visible.mapNotNull { row -> siteAuditReportJob(row)?.let { row.text("id").orEmpty() to it } }.toMap(),
                    ),
                    offline = state.failedSources > 0,
                    unread = state.unread,
                )
            }
        }
    }.startedAgain(listener.retryAsks) { it == SiteState.RulesUnavailable }.distinctUntilChanged()

    // Who they are, not how they read: a security switch arriving starts nothing again (as [WorksListData] compares).
    val browse: Flow<SiteState<SiteAuditBrowse>> = org.viewer.distinctUntilChangedBy { (it as? ViewerState.Ready)?.viewer?.viewer ?: it }.flatMapLatest { viewer ->
        when (viewer) {
            ViewerState.Loading -> flowOf(SiteState.Loading)
            ViewerState.RulesUnavailable -> flowOf(SiteState.RulesUnavailable)
            is ViewerState.Ready -> when (viewer.operativeMode()) {
                null -> flowOf(SiteState.RulesUnavailable)
                false -> list.map { state ->
                    when (state) {
                        WorksListState.Loading -> SiteState.Loading
                        WorksListState.RulesUnavailable -> SiteState.RulesUnavailable
                        is WorksListState.Ready -> SiteState.Ready(
                            SiteAuditBrowse(state.jobs(), state.counts, state.tabs.ids(), operative = false),
                            offline = state.failedSources > 0,
                            unread = state.unread,
                        )
                    }
                }
                // Until their own jobs are read: never the list of who they were (staff made an operative, other ids).
                true -> withTheirOwn(viewer.personIds()).onStart { emit(SiteState.Loading) }
            }
        }
    }.startedAgain(listener.retryAsks) { it == SiteState.RulesUnavailable }.distinctUntilChanged()

    private fun withTheirOwn(ids: List<String>): Flow<SiteState<SiteAuditBrowse>> {
        val written = listener.listen(session.organizationId, ids.chunked(IDS_IN_ONE_QUERY).map { PlannedQuery.Where("siteAudits", "createdByUserId", "in", it) })
        // Only once every job named has been read: a list half read would leave out jobs that [list] still holds.
        return combine(list, org.jobs.everyJobNamed(), written) { seen, jobs, written -> Triple(seen, jobs, written) }.mapLatest { (seen, jobs, written) ->
            if (seen is WorksListState.RulesUnavailable || jobs is Live.RulesUnavailable) return@mapLatest SiteState.RulesUnavailable
            if (seen !is WorksListState.Ready || jobs !is Live.Rows) return@mapLatest SiteState.Loading
            val members = engine.worksListMembership(jobs.everyJob, kind) ?: return@mapLatest SiteState.RulesUnavailable
            val audits = engine.parseSiteAudits(written.documents, session.timeZone) ?: return@mapLatest SiteState.RulesUnavailable
            val authored = engine.siteAuditAuthoredJobIds(audits, ids) ?: return@mapLatest SiteState.RulesUnavailable
            // An audit may name its job in the other case (see [jobSiteAudits]).
            val keys = engine.normalizeDocumentIds(members.map { it.text("id").orEmpty() }) ?: return@mapLatest SiteState.RulesUnavailable
            val shown = engine.normalizeDocumentIds(seen.visible.mapNotNull { it.text("id") } + authored)?.toSet() ?: return@mapLatest SiteState.RulesUnavailable
            val theirs = members.filterIndexed { index, _ -> keys[index] in shown }
            // The figures and the filters count the jobs of their audits too (iOS `mergedWorksForSiteAudit`).
            val tabs = engine.worksTabs(theirs, DailyOverviewInput.iso(nowMs()), session.timeZone, answers) ?: return@mapLatest SiteState.RulesUnavailable
            val counts = PICKER_TABS.associateWith { key ->
                (tabs.counts[key] as? JsonPrimitive)?.content?.toDoubleOrNull()?.toInt() ?: return@mapLatest SiteState.RulesUnavailable
            }
            // Not only [list]'s jobs: those of the audits they wrote too.
            val addresses = engine.addressesAsShown(theirs, "siteAddress") ?: return@mapLatest SiteState.RulesUnavailable
            SiteState.Ready(SiteAuditBrowse(theirs.zip(addresses, ::job), counts, tabs.tabs.ids(), operative = true), offline = seen.failedSources > 0 || written.failedSources > 0, unread = if (theirs.isEmpty()) seen.unread else null)
        }
    }

    private fun Map<String, List<JsonObject>>.ids(): Map<String, Set<String>> = mapValues { (_, jobs) -> jobs.mapNotNull { it.text("id") }.toSet() }

    private fun WorksListState.Ready.jobs(): List<SiteAuditJob> = visible.map { row -> job(row, addresses[row.text("id").orEmpty()]) }

    /** [address]: its `siteAddress` as shown (`tidyUkPostcodesInText`; iOS `displaySiteAddress` on both lists' cards); null for a blank one. */
    private fun job(row: JsonObject, address: String?) = SiteAuditJob(
        id = row.text("id").orEmpty(), kind = kind, jobNumber = row.text("jobNumber").orEmpty(), siteName = row.text("siteName").orEmpty(), address = address,
    )

    private companion object {
        /** Firestore takes at least this many values in one `in`. */
        const val IDS_IN_ONE_QUERY = 10
    }
}

/**
 * The hub's Projects / Small works list: every job whose audits this person may look at, `worksTabCounts` of them ([counts]:
 * `all`, `active`, `upcoming`, `completed`) and `worksInTab`'s ids for each tab but All ([tabs]). [operative]: they see the
 * jobs they are booked on and those of the audits they wrote, which the empty list says.
 */
data class SiteAuditBrowse(val jobs: List<SiteAuditJob> = emptyList(), val counts: Map<String, Int> = emptyMap(), val tabs: Map<String, Set<String>> = emptyMap(), val operative: Boolean = false)

/**
 * The jobs a new audit may be made on. Not [allowed]: this person may not add site audits. [tabs] is the job list's
 * `worksInTab` for `active`, `upcoming` and `completed` (the picker's chips; All is [jobs]). [reportJobs] is each job as
 * `siteAuditReportInput` reads it ([siteAuditReportJob]), by its id: the client and address on the audit's PDF.
 */
data class SiteAuditJobChoice(
    val allowed: Boolean = false,
    val jobs: List<SiteAuditJob> = emptyList(),
    val tabs: Map<String, Set<String>> = emptyMap(),
    val reportJobs: Map<String, JsonObject> = emptyMap(),
)

/** The job with [id] among those an audit may be made on, whichever case the id is written in; null when it is not one of them. */
suspend fun RulebookEngine.siteAuditJob(choice: SiteAuditJobChoice, id: String): SiteAuditJob? {
    choice.jobs.firstOrNull { it.id == id }?.let { return it }
    val keys = normalizeDocumentIds(choice.jobs.map { it.id } + id) ?: return null
    return choice.jobs.getOrNull(keys.dropLast(1).indexOf(keys.last()))
}

/** A job the Site audit hub lists or a new audit is made on. */
data class SiteAuditJob(val id: String, val kind: String, val jobNumber: String, val siteName: String, val address: String? = null)

/**
 * The job as `siteAuditReportInput` reads it, from the job as `parseJobDocument` read it: its client's name and its
 * address lines, renamed only (iOS `SiteAuditPDFBuilder.job(for:)`). The rulebook joins the address
 * (`siteAuditReportSiteAddress`). Null for no job.
 */
internal fun siteAuditReportJob(job: JsonObject?): JsonObject? {
    job ?: return null
    val client = job["client"] as? JsonObject
    return JsonObject(
        mapOf(
            "clientName" to (client?.get("name") ?: JsonNull),
            "addressLine1" to (job["addressLine1"] ?: JsonNull),
            "addressLine2" to (job["addressLine2"] ?: JsonNull),
            "townCity" to (job["townCity"] ?: JsonNull),
            "postcode" to (job["postcode"] ?: JsonNull),
        ),
    )
}

/**
 * The organisation's `companyLogoURL` as `parseCompanyDetails` reads it, for the site audit report's logo (iOS
 * `CompanyLogoLoader.logo(urlString: currentOrganization?.companyLogoURL)`). `.value` null when there is none or the
 * organisation document did not arrive within [timeoutMs] (the report then has the initials badge, §29); null when the
 * engine had no answer.
 */
suspend fun organizationLogoUrl(engine: RulebookEngine, listener: PlannedListener, organizationId: String, timeoutMs: Long): Answered<String>? {
    val details = organizationDetails(engine, listener, organizationId, timeoutMs) ?: return null
    return Answered(details.value?.text("companyLogoURL")?.trim()?.ifEmpty { null })
}

/**
 * The company's mark on a site audit's preview (iOS `OrganizationDocumentAbbreviation.display`), as Organisation settings has
 * it: the saved `documentAbbreviation` as `parseCompanyDetails` reads it; with none, or when the organisation document did
 * not arrive within [timeoutMs], `nameInitials` of its [name]. Null when the engine had no answer.
 */
suspend fun organizationInitials(engine: RulebookEngine, listener: PlannedListener, organizationId: String, name: String, timeoutMs: Long): String? {
    val details = organizationDetails(engine, listener, organizationId, timeoutMs) ?: return null
    return details.value?.text("documentAbbreviation")?.trim()?.ifEmpty { null } ?: engine.nameInitials(listOf(name))?.get(name)
}

/** The organisation document through `parseCompanyDetails`; `.value` null when it did not arrive within [timeoutMs]. */
private suspend fun organizationDetails(engine: RulebookEngine, listener: PlannedListener, organizationId: String, timeoutMs: Long): Answered<JsonObject>? {
    val rows = withTimeoutOrNull(timeoutMs) {
        listener.listenOrganization(organizationId).first { it.documents.isNotEmpty() || !it.fromCache }
    } ?: return Answered(null)
    val document = rows.documents.firstOrNull()?.data ?: return Answered(null)
    return Answered(engine.parseCompanyDetails(document) ?: return null)
}

/**
 * The signed-in person's personal site audits (owner only): `personalSiteAudits` where `ownerUserId` is them, read by
 * `parsePersonalSiteAuditDocument` and kept and ordered by `personalSiteAuditsFor`. iOS: `listenPersonalSiteAudits`,
 * `PersonalSiteAuditsView`. Each photo's stored path is checked by [openableStoredFileRefs]
 * (`storedFileTarget`); the page fetches it as the shared PDF does (known issue #78 (8)). New audits
 * are made by [PersonalSiteAuditEditor].
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PersonalSiteAuditData(
    private val engine: RulebookEngine,
    listener: PlannedListener,
    private val session: Session,
    scope: CoroutineScope,
) {
    val page: Flow<SiteState<PersonalAuditsPage>> = flow {
        val collection = engine.personalSiteAuditsCollection()
        val label = engine.personalSiteAuditSectionLabel()
        val note = engine.personalSiteAuditPrivateNote()
        val create = engine.personalSiteAuditCreateLabel()
        if (collection.isNullOrBlank() || label == null || note == null || create == null) {
            emit(SiteState.RulesUnavailable)
            return@flow
        }
        listener.listen(session.organizationId, listOf(PlannedQuery.Where(collection, "ownerUserId", "==", listOf(session.uid)))).collect { rows ->
            emit(build(rows, label, note, create))
        }
    }
        .startedAgain(listener.retryAsks) { it == SiteState.RulesUnavailable }
        .distinctUntilChanged()
        .shareIn(scope, SharingStarted.WhileSubscribed(5_000), 1)

    private suspend fun build(rows: PlannedRows, label: String, note: String, create: String): SiteState<PersonalAuditsPage> {
        val parsed = engine.parsePersonalSiteAudits(rows.documents, session.timeZone) ?: return SiteState.RulesUnavailable
        val mine = engine.personalSiteAuditsFor(parsed, session.uid) ?: return SiteState.RulesUnavailable
        val titles = engine.personalSiteAuditTitles(mine) ?: return SiteState.RulesUnavailable
        val days = engine.dayKeyTextEach(mine.map { it.text("date").orEmpty() }) ?: return SiteState.RulesUnavailable
        val rowsOf = mine.map { it.siteRows("items") }
        val taken = personalAuditTakenTexts(engine, rowsOf.flatten().map { it.siteLong("takenAtMs") }, session.timeZone)
            ?: return SiteState.RulesUnavailable
        val paths = rowsOf.flatten().map { it.text("imagePath")?.trim()?.ifEmpty { null } }
        val photos = engine.openableStoredFileRefs(paths) ?: return SiteState.RulesUnavailable
        var at = 0
        val views = mine.mapIndexed { index, audit ->
            PersonalAuditView(
                id = audit.text("id").orEmpty(),
                title = titles[index],
                type = audit.text("type").orEmpty(),
                jobNumber = audit.text("jobNumber").orEmpty(),
                jobName = audit.text("jobName").orEmpty(),
                customTitle = audit.text("customTitle").orEmpty(),
                dayKey = audit.text("date").orEmpty(),
                dayText = days[index],
                authorName = audit.text("authorName").orEmpty(),
                items = rowsOf[index].map { item ->
                    PersonalAuditItemView(
                        id = item.text("id").orEmpty(),
                        title = item.text("title").orEmpty(),
                        location = item.text("location").orEmpty(),
                        comments = item.text("comments").orEmpty(),
                        assignee = item.text("assignee").orEmpty(),
                        takenAtMs = item.siteLong("takenAtMs"),
                        takenText = taken[at],
                        photoRef = photos[at],
                        photoRefused = paths[at] != null && photos[at] == null,
                    ).also { at++ }
                },
                audit = audit,
            )
        }
        return SiteState.Ready(PersonalAuditsPage(label, note, views, create), offline = rows.failedSources > 0, unread = rows.notRead(), missing = rows.missingNotRead())
    }
}
