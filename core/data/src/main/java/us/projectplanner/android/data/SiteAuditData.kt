package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.dayKeyTextEach
import us.projectplanner.android.rulebook.flag
import us.projectplanner.android.rulebook.normalizeDocumentIds
import us.projectplanner.android.rulebook.parseCompanyDetails
import us.projectplanner.android.rulebook.parsePersonalSiteAudits
import us.projectplanner.android.rulebook.parseSiteAudits
import us.projectplanner.android.rulebook.personalSiteAuditCreateLabel
import us.projectplanner.android.rulebook.personalSiteAuditPrivateNote
import us.projectplanner.android.rulebook.personalSiteAuditSectionLabel
import us.projectplanner.android.rulebook.personalSiteAuditTitles
import us.projectplanner.android.rulebook.personalSiteAuditsCollection
import us.projectplanner.android.rulebook.personalSiteAuditsFor
import us.projectplanner.android.rulebook.safeExternalUrls
import us.projectplanner.android.rulebook.text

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
)

/**
 * A job's Site audits page. [reportJob] is the job as `siteAuditReportInput` reads it (`clientName`, `addressLine1`,
 * `addressLine2`, `townCity`, `postcode`; iOS `SiteAuditPDFBuilder.job(for:)`), null when this person's lists do not hold
 * the job (iOS passes no job then either).
 */
data class SiteAuditsPage(val job: SiteJob, val audits: List<SiteAuditView>, val reportJob: JsonObject? = null)

/**
 * An item of a personal site audit. [takenText] is the organisation's day of [takenAtMs] (`dayKeyInOrganizationZone`
 * then `taskDateText`: "11 Dec 2026"), blank for none.
 *
 * Its photo (the stored `imagePath`, a private Storage file) as [openableStoredFileRefs] answers it, exactly what
 * [StoredFileFetcher.fetch] will open: [photoRef] is the reference to fetch (a link `safeExternalUrl` accepts, or a path
 * `fileReportStoragePath` and `storedFileKind` name), null for none or refused. [photoRefused] is true when the item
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
 * job, `parseSiteAuditDocument`), newest first as `loadSiteAudits` sorts them. Read only.
 *
 * Which audits an operative sees (visible to operatives, or their own: iOS `siteAuditsForCurrentUser`) is Swift only, with
 * no rulebook function. Android does not guess it: in operative mode the page shows "Couldn't load the rules — try again"
 * until the rule is in the rulebook (web proposal). The job is asked for under every spelling of its id ([jobSiteAudits]).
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
) {
    val page: Flow<SiteState<SiteAuditsPage>> = combine(org.viewer, org.jobs, jobSiteAudits(engine, listener, session, jobId)) { viewer, jobs, rows -> Triple(viewer, jobs, rows) }
        .mapLatest { (viewer, jobs, rows) -> build(viewer, jobs, rows) }
        .distinctUntilChanged()
        .shareIn(scope, SharingStarted.WhileSubscribed(5_000), 1)

    private suspend fun build(viewer: ViewerState, jobs: Live?, rows: Live): SiteState<SiteAuditsPage> {
        if (viewer is ViewerState.RulesUnavailable || jobs is Live.RulesUnavailable || rows is Live.RulesUnavailable) return SiteState.RulesUnavailable
        if (viewer !is ViewerState.Ready || jobs !is Live.Rows || rows !is Live.Rows) return SiteState.Loading
        val role = viewer.viewer.viewer["role"] as? JsonObject ?: return SiteState.RulesUnavailable
        if (role.flag("isOperativeMode") != false) return SiteState.RulesUnavailable
        val views = siteAuditViews(engine, rows.items) ?: return SiteState.RulesUnavailable
        val job = (engine.jobWithId(jobs.items, jobId) ?: return SiteState.RulesUnavailable).value
        return SiteState.Ready(
            SiteAuditsPage(
                SiteJob(jobId, kind, job?.text("jobNumber").orEmpty(), job?.text("siteName").orEmpty()),
                views.sortedByDescending { it.createdAtMs ?: Long.MIN_VALUE },
                siteAuditReportJob(job),
            ),
            offline = rows.failedSources > 0 || jobs.failedSources > 0,
        )
    }
}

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
internal suspend fun RulebookEngine.jobWithId(jobs: List<JsonObject>, id: String): Answered<JsonObject>? {
    jobs.firstOrNull { it.text("id") == id }?.let { return Answered(it) }
    val keys = normalizeDocumentIds(jobs.map { it.text("id").orEmpty() } + id) ?: return null
    return Answered(jobs.getOrNull(keys.dropLast(1).indexOf(keys.last())))
}

/** The audits with each item's photo link checked by `safeExternalUrl`. Null when the engine had no answer. */
internal suspend fun siteAuditViews(engine: RulebookEngine, parsed: List<JsonObject>): List<SiteAuditView>? {
    val items = parsed.map { it.siteRows("items") }
    val urls = engine.safeExternalUrls(items.flatten().map { it.text("imageURL") }) ?: return null
    val days = engine.dayKeyTextEach(parsed.map { it.text("dayKey").orEmpty() }) ?: return null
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
                    photoUrl = urls[at++],
                    photoRef = item.text("imageURL").orEmpty(),
                )
            },
            audit = audit,
        )
    }
}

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
    val rows = withTimeoutOrNull(timeoutMs) {
        listener.listenOrganization(organizationId).first { it.documents.isNotEmpty() || !it.fromCache }
    } ?: return Answered(null)
    val document = rows.documents.firstOrNull()?.data ?: return Answered(null)
    val details = engine.parseCompanyDetails(document) ?: return null
    return Answered(details.text("companyLogoURL")?.trim()?.ifEmpty { null })
}

/**
 * The signed-in person's personal site audits (owner only): `personalSiteAudits` where `ownerUserId` is them, read by
 * `parsePersonalSiteAuditDocument` and kept and ordered by `personalSiteAuditsFor`. iOS: `listenPersonalSiteAudits`,
 * `PersonalSiteAuditsView`. Each photo's stored path is checked by [openableStoredFileRefs] (`safeExternalUrl`,
 * `fileReportStoragePath`, `storedFileKind`); the page fetches it as the shared PDF does (known issue #78 (8)). New audits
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
        val safe = engine.safeExternalUrlsOfPresent(paths) ?: return SiteState.RulesUnavailable
        val photos = engine.openableStoredFileRefs(paths, safe) ?: return SiteState.RulesUnavailable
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
        return SiteState.Ready(PersonalAuditsPage(label, note, views, create), offline = rows.failedSources > 0)
    }
}
