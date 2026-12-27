package us.projectplanner.android.data

import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.shareIn
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.VariationHourShortcut
import us.projectplanner.android.rulebook.canSeeVariationCosts
import us.projectplanner.android.rulebook.canSeeVariations
import us.projectplanner.android.rulebook.canViewRemovedEvidence
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.flag
import us.projectplanner.android.rulebook.formatMoneyEach
import us.projectplanner.android.rulebook.mergeVariationSources
import us.projectplanner.android.rulebook.openVariationCount
import us.projectplanner.android.rulebook.parseVariationDocuments
import us.projectplanner.android.rulebook.parseVariationLogDocument
import us.projectplanner.android.rulebook.parseVariationTrackerDocument
import us.projectplanner.android.rulebook.payrollTimePolicyTimeline
import us.projectplanner.android.rulebook.removedEvidenceHeading
import us.projectplanner.android.rulebook.resolveOrganizationCurrency
import us.projectplanner.android.rulebook.safeExternalUrls
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.variationDateTextEach
import us.projectplanner.android.rulebook.variationHourShortcuts
import us.projectplanner.android.rulebook.variationHoursTextEach
import us.projectplanner.android.rulebook.variationLabourTextEach
import us.projectplanner.android.rulebook.variationLineTotalEach
import us.projectplanner.android.rulebook.variationListTotals
import us.projectplanner.android.rulebook.variationNewLabourHours
import us.projectplanner.android.rulebook.variationParentIdForms
import us.projectplanner.android.rulebook.variationParentName
import us.projectplanner.android.rulebook.variationPreviousNumbersEach
import us.projectplanner.android.rulebook.variationTotalsEach
import us.projectplanner.android.rulebook.variationTrackerOrder

/** A labour line: trade and the rulebook's "2 × 4h = 8h" (`variationLabourText`). */
data class VariationLabour(val trade: String, val text: String)

/** A material line: name and the quantity as stored ("3", "1-"), as the iPhone shows it. */
data class VariationMaterial(val name: String, val quantity: String)

/**
 * A custom or subcontractor line: its `variationLineTotal` and "q × cost" (just the cost when the stored quantity is
 * missing or zero, as `variationLineTotal` counts it as 1), in the organisation's money (`formatMoney`).
 */
data class VariationCost(val title: String, val detail: String, val subcontractor: Boolean, val total: String, val each: String)

/**
 * An evidence file. [url] is `safeExternalUrl`'s answer: null when the link may not be opened. [storagePath] is the
 * stored `storagePath` as `parseVariationDocument` reads it, the reference "Report this file" sends (iOS
 * `FileReportTarget(fileRef: item.storagePath)`); [uploadedByUid] who added it ("" when not stored).
 */
data class VariationFile(val id: String, val name: String, val pdf: Boolean, val url: String?, val storagePath: String = "", val uploadedByUid: String = "")

/** A removed evidence file (`parseVariationDocument(...).removedEvidence`); [removedBy] is the roster name or the stored id. */
data class VariationRemovedFile(val name: String, val path: String, val removedBy: String, val removedAtMs: Long?)

/** One status change (`statusHistory`) after the variation was raised. */
data class VariationStatusStep(val status: String, val byName: String, val atMs: Long?)

/** One variation, read by `parseVariationDocument` and shown with the rulebook's totals and texts. */
data class VariationView(
    val id: String,
    val voNumber: String,
    val fromTracker: Boolean,
    /** `open`, `submitted` or `closed` (`normalizeVariationStatus` inside the reader). */
    val status: String,
    val heading: String,
    val description: String,
    /** `variationPreviousNumbers`. */
    val previousNumbers: List<String>,
    /** `variationTotals.labourHours` as the rulebook writes hours (`variationHoursText`): "8", "7.25". */
    val hours: String,
    val materialsCount: Int,
    val evidenceCount: Int,
    /** `variationTotals.costTotal` in money; null unless costs may be seen and the variation has cost lines. */
    val cost: String?,
    val raisedBy: String,
    /** `variationDateText(createdAt)`: "1 Dec 2026" in the organisation zone. */
    val raisedOn: String,
    val createdAtMs: Long?,
    val labour: List<VariationLabour>,
    val materials: List<VariationMaterial>,
    val costLines: List<VariationCost>,
    val evidence: List<VariationFile>,
    /** `removedEvidenceHeading`, only for people who may see removed files (`canViewRemovedEvidence`) when there are any. */
    val removedHeading: String?,
    val removed: List<VariationRemovedFile>,
    val statusHistory: List<VariationStatusStep>,
    /** `numberHistory` as from → to. */
    val numberHistory: List<Pair<String, String>>,
)

/** A job's Variations page. */
data class VariationsPage(
    val job: SiteJob,
    /** `canSeeVariations(role)`: staff outside operative mode. The iPhone hides the tile otherwise. */
    val allowed: Boolean,
    /** The tracker is on (`parseVariationTrackerDocument.enabled`). */
    val trackerEnabled: Boolean,
    /** The variations not removed, in the tracker's order (`variationTrackerOrder`), or newest first with the tracker off. */
    val variations: List<VariationView>,
    /** `openVariationCount(rows)`: the "Open" figure. */
    val openCount: Int,
    /** `variationListTotals.labourHours`, written the same way. */
    val hours: String,
    /** `variationListTotals.costTotal` in money; null unless costs may be seen and any cost line exists. */
    val cost: String?,
    /**
     * Every variation of the job as `mergeVariationSources` gave it, removed ones included: the input of the Excel export
     * (`variationExportRows` leaves removed ones out), as iOS passes `store.variations.map(\.rulebookInput)`.
     */
    val exportRows: List<JsonObject> = emptyList(),
    /** `canSeeVariationCosts(role)`: the export's `includeCost` (iOS `VariationsListView.canSeeCosts`). */
    val canSeeCosts: Boolean = false,
    /** `resolveOrganizationCurrency(organization)`: the export's currency (iOS `OrganizationRulebookContext.currencyCode`). */
    val currency: String = "",
    /** The Tracker page, while the tracker is on ([trackerEnabled]); null otherwise. */
    val tracker: VariationTracker? = null,
    /** `parseVariationTrackerDocument`'s `prefix` and `padding`: how the next number is written (iOS `VariationStore.tracker`). */
    val numberPrefix: String = "",
    val numberPadding: Int = 0,
    /** `variationNewLabourHours`: the hours a new labour line starts with, today's "Full day"; 0 or null leaves the box empty. */
    val fullDayHours: Double? = null,
    /** `variationHourShortcuts`: the buttons under the labour form's "Hours each", in the rule's order; empty while no paid day is known. */
    val hourShortcuts: List<VariationHourShortcut> = emptyList(),
    /**
     * The job's name as a new variation stores it (`parentName`): the rulebook's `variationParentName`, never put together
     * here. Null while the job's own row is not loaded: its number and site name are not known, so nothing can be added.
     */
    val jobStoredName: String? = null,
    /**
     * The job's tracker document was not read: [trackerEnabled], [numberPrefix] and [numberPadding] are then nobody's answer,
     * so nothing is numbered or added, and it is said (web `VARIATION_TRACKER_NOT_LOADED`). Null: read, or kept on this phone.
     */
    val trackerUnread: NotRead? = null,
)

/**
 * One job's variations (RULEBOOK §22), read as iOS `VariationStore` reads them: the `variations` collection for the job,
 * the job's `settings/variations_{id}` copy and the `settings` item copies, merged by `mergeVariationSources`, plus the
 * job's tracker document. Read only. iOS: `observeVariations`, `observeVariationTracker`, `VariationsListView`,
 * `VariationDetailView`. Like iOS, the variations and their copies are read under the job's old id form too
 * (`variationParentIdForms`); the job's copy document and tracker only under its own id.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class VariationsData(
    private val engine: RulebookEngine,
    private val org: OrganizationData,
    private val listener: PlannedListener,
    private val session: Session,
    private val jobId: String,
    private val kind: String,
    scope: CoroutineScope,
    /**
     * Build the Tracker page too ([VariationsPage.tracker]): only the Tracker screen asks, so the list and the detail
     * never wait for the `managers` list it needs.
     */
    private val withTracker: Boolean = false,
) {
    /**
     * `canSeeVariations(role)` from the viewer first: null while the viewer loads, [SiteState.RulesUnavailable] when the
     * engine has no answer. Nothing else of this job's variations is listened to until it says yes.
     */
    private val access: Flow<Access> = org.viewer
        .mapLatest { viewer ->
            when (viewer) {
                is ViewerState.RulesUnavailable -> Access.RulesUnavailable
                !is ViewerState.Ready -> Access.Loading
                else -> {
                    val role = viewer.viewer.viewer["role"] as? JsonObject
                    when (role?.let { engine.canSeeVariations(it) }) {
                        null -> Access.RulesUnavailable
                        true -> Access.Allowed
                        false -> Access.Denied
                    }
                }
            }
        }
        .startedAgain(listener.retryAsks) { it == Access.RulesUnavailable }
        .distinctUntilChanged()

    val page: Flow<SiteState<VariationsPage>> = access
        .flatMapLatest { gate ->
            when (gate) {
                Access.Loading -> flowOf(SiteState.Loading)
                Access.RulesUnavailable -> flowOf(SiteState.RulesUnavailable)
                // Not allowed: only the job header, no variations read, and never the offline line.
                Access.Denied -> org.jobs.map { jobs ->
                    when (jobs) {
                        is Live.RulesUnavailable -> SiteState.RulesUnavailable
                        !is Live.Rows -> SiteState.Loading
                        else -> SiteState.Ready(
                            VariationsPage(SiteJob.find(jobs.jobsKindFirst(kind), jobId, kind), allowed = false, trackerEnabled = false, variations = emptyList(), openCount = 0, hours = "", cost = null),
                            offline = false,
                        )
                    }
                }
                // One stored under the job's old id form has a number too: unseen, it would be given out again.
                Access.Allowed -> untilAnswered { engine.variationParentIdForms(jobId) }.flatMapLatest { forms ->
                    if (forms == null) flowOf(SiteState.RulesUnavailable) else combine(
                        listOf(
                            org.viewer, org.jobs, org.users,
                            listener.listenOrganization(session.organizationId),
                            listener.listen(session.organizationId, listOf(PlannedQuery.Where("variations", "parentId", "in", forms))),
                            listener.listenDocument(siteDocumentPath(session.organizationId, "settings", "variations_$jobId")),
                            // The security rules may refuse this list to a manager. The variations and the job's log have
                            // the same rows, so, as on the iPhone and the website, the page goes on without it.
                            listener.listenUnlessRefused(session.organizationId, PlannedQuery.Where("settings", "recordType", "==", listOf("variationItem"))),
                            listener.listenDocument(siteDocumentPath(session.organizationId, "variationTrackers", jobId)),
                            if (withTracker) org.managers else flowOf(null),
                        ),
                    ) { it.toList() }.mapLatest { build(it, forms) }
                }
            }
        }
        .startedAgain(listener.retryAsks) { it == SiteState.RulesUnavailable }
        .distinctUntilChanged()
        .shareIn(scope, SharingStarted.WhileSubscribed(5_000), 1)

    private enum class Access { Loading, RulesUnavailable, Allowed, Denied }

    /** [forms]: the ids this job's variations may be stored under (`variationParentIdForms`). */
    private suspend fun build(values: List<Any?>, forms: List<String>): SiteState<VariationsPage> {
        val viewer = values[0] as ViewerState
        val jobs = values[1] as Live?
        val users = values[2] as Live
        val sources = values.subList(3, 8).map { it as PlannedRows }
        val managers = values[8] as Live?
        if (viewer is ViewerState.RulesUnavailable || jobs is Live.RulesUnavailable || users is Live.RulesUnavailable) return SiteState.RulesUnavailable
        if (viewer !is ViewerState.Ready || jobs !is Live.Rows) return SiteState.Loading
        users as Live.Rows
        val (organizationRows, collectionRows, fallbackRows, itemRows, trackerRows) = sources
        var offline = sources.any { it.failedSources > 0 } || jobs.failedSources > 0
        val job = SiteJob.find(jobs.jobsKindFirst(kind), jobId, kind)
        val jobStoredName = SiteJob.row(jobs.jobsKindFirst(kind), jobId)?.let { engine.variationParentName(job.jobNumber, job.siteName) ?: return SiteState.RulesUnavailable }
        val role = viewer.viewer.viewer["role"] as? JsonObject ?: return SiteState.RulesUnavailable

        val fromCollection = engine.parseVariationDocuments(collectionRows.documents) ?: return SiteState.RulesUnavailable
        val fromFallback = engine.parseVariationLogDocument(jobId, fallbackRows.documents.firstOrNull()?.data) ?: return SiteState.RulesUnavailable
        // iOS reads every `settings` document with `recordType == variationItem` and keeps this job's; the id is the
        // stored `id`, else the document id without its `variationItem_` prefix (`observeVariations`).
        val items = itemRows.documents.filter { it.data.text("parentId") in forms }.map { doc ->
            StoredDocument(doc.data.text("id")?.takeIf { it.isNotEmpty() } ?: doc.id.removePrefix("variationItem_"), doc.data)
        }
        val fromItems = engine.parseVariationDocuments(items) ?: return SiteState.RulesUnavailable
        val merged = engine.mergeVariationSources(fromCollection, fromFallback, fromItems) ?: return SiteState.RulesUnavailable
        val trackerRow = engine.parseVariationTrackerDocument(jobId, trackerRows.documents.firstOrNull()?.data) ?: return SiteState.RulesUnavailable
        val trackerOn = trackerRow.flag("enabled") ?: return SiteState.RulesUnavailable

        // `variationTrackerOrder` leaves removed variations out and gives the tracker's order. With the tracker off the
        // iPhone lists the same variations newest first (a display order; iOS `VariationStore.visibleVariations`).
        val order = engine.variationTrackerOrder(merged) ?: return SiteState.RulesUnavailable
        val byId = merged.associateBy { it.text("id").orEmpty() }
        val inOrder = order.mapNotNull { byId[it] }
        val live = if (trackerOn) inOrder else inOrder.sortedByDescending { it.siteLong("createdAtMs") ?: Long.MIN_VALUE }

        val canSeeCosts = engine.canSeeVariationCosts(role) ?: return SiteState.RulesUnavailable
        val canViewRemoved = engine.canViewRemovedEvidence(role) ?: return SiteState.RulesUnavailable
        val currency = engine.resolveOrganizationCurrency(organizationRows.documents.firstOrNull()?.data) ?: return SiteState.RulesUnavailable
        val openCount = engine.openVariationCount(live) ?: return SiteState.RulesUnavailable
        val listTotals = engine.variationListTotals(live) ?: return SiteState.RulesUnavailable
        val totals = engine.variationTotalsEach(live) ?: return SiteState.RulesUnavailable
        val previous = engine.variationPreviousNumbersEach(live) ?: return SiteState.RulesUnavailable
        val raisedOn = engine.variationDateTextEach(live.map { it.siteNumber("createdAtMs") }, session.timeZone) ?: return SiteState.RulesUnavailable

        val labourLines = live.map { it.siteRows("labour") }
        val labourTexts = engine.variationLabourTextEach(labourLines.flatten()) ?: return SiteState.RulesUnavailable
        val costRows = live.map { it.siteRows("customLines") + it.siteRows("subcontractorLines") }
        val lineTotals = engine.variationLineTotalEach(costRows.flatten()) ?: return SiteState.RulesUnavailable
        val evidenceRows = live.map { it.siteRows("evidence") }
        val urls = engine.safeExternalUrls(evidenceRows.flatten().map { it.text("downloadURL") }) ?: return SiteState.RulesUnavailable

        // Every amount the page shows, written once by `formatMoney` in the organisation's currency.
        val amounts = buildList {
            add(listTotals.siteNumber("costTotal") ?: 0.0)
            totals.forEach { add(it.siteNumber("costTotal") ?: 0.0) }
            addAll(lineTotals)
            costRows.flatten().forEach { add(it.siteNumber("cost") ?: 0.0) }
        }.distinct()
        val money = amounts.zip(engine.formatMoneyEach(amounts, currency) ?: return SiteState.RulesUnavailable).toMap()
        // Every hours figure, written by the rulebook: a quarter hour stays a quarter.
        val worked = engine.variationHoursTextEach((totals + listTotals).map { it.siteNumber("labourHours") ?: 0.0 }) ?: return SiteState.RulesUnavailable
        fun hasCostLines(t: JsonObject) = (t.siteNumber("customCount") ?: 0.0) + (t.siteNumber("subcontractorCount") ?: 0.0) > 0

        val names = users.items.associate { (it.text("id") ?: "").lowercase() to (it.text("displayName")?.takeIf { n -> n.isNotBlank() } ?: it.text("email").orEmpty()) }
        var labourAt = 0
        var costAt = 0
        var fileAt = 0
        val views = live.mapIndexed { index, row ->
            val t = totals[index]
            val labour = labourLines[index].map { line -> VariationLabour(line.text("trade").orEmpty(), labourTexts[labourAt++]) }
            val custom = row.siteRows("customLines")
            val costs = costRows[index].mapIndexed { i, line ->
                val total = lineTotals[costAt++]
                val subcontractor = i >= custom.size
                val quote = line.text("quoteNumber").orEmpty()
                VariationCost(
                    title = line.text("name").orEmpty(),
                    detail = if (!subcontractor) line.text("description").orEmpty() else if (quote.isEmpty()) "Subcontractor" else "Subcontractor · Quote $quote",
                    subcontractor = subcontractor,
                    total = money.getValue(total),
                    each = eachText(line.siteNumber("quantity"), money.getValue(line.siteNumber("cost") ?: 0.0)),
                )
            }
            val evidence = evidenceRows[index].map { file ->
                VariationFile(file.text("id").orEmpty(), file.text("fileName").orEmpty(), file.text("contentType").orEmpty().contains("pdf"), urls[fileAt++], file.text("storagePath").orEmpty(), file.text("uploadedByUid").orEmpty())
            }
            val removed = row.siteRows("removedEvidence").map { entry ->
                val by = entry.text("removedBy").orEmpty()
                VariationRemovedFile(
                    name = entry.text("name").orEmpty(),
                    path = entry.text("path").orEmpty(),
                    removedBy = names[by.lowercase()]?.takeIf { it.isNotBlank() } ?: by.ifEmpty { engine.textConstant("UNKNOWN_PERSON_LABEL") ?: return SiteState.RulesUnavailable },
                    removedAtMs = entry.siteLong("removedAtMs"),
                )
            }
            VariationView(
                id = row.text("id").orEmpty(),
                voNumber = row.text("voNumber").orEmpty(),
                fromTracker = row.text("origin") == "tracker",
                status = row.text("status").orEmpty(),
                heading = row.text("heading").orEmpty(),
                description = row.text("description").orEmpty(),
                previousNumbers = previous[index],
                hours = worked[index],
                materialsCount = (t.siteNumber("materialsCount") ?: 0.0).toInt(),
                evidenceCount = (t.siteNumber("evidenceCount") ?: 0.0).toInt(),
                cost = if (canSeeCosts && hasCostLines(t)) money.getValue(t.siteNumber("costTotal") ?: 0.0) else null,
                raisedBy = row.text("createdByName").orEmpty(),
                raisedOn = raisedOn[index],
                createdAtMs = row.siteLong("createdAtMs"),
                labour = labour,
                materials = row.siteRows("materials").map { VariationMaterial(it.text("name").orEmpty(), it.text("quantity").orEmpty()) },
                costLines = if (canSeeCosts) costs else emptyList(),
                evidence = evidence,
                removedHeading = if (canViewRemoved && removed.isNotEmpty()) engine.removedEvidenceHeading(removed.size) ?: return SiteState.RulesUnavailable else null,
                removed = if (canViewRemoved) removed else emptyList(),
                statusHistory = row.siteRows("statusHistory").map { VariationStatusStep(it.text("status").orEmpty(), it.text("byName").orEmpty(), it.siteLong("atMs")) },
                numberHistory = row.siteRows("numberHistory").map { it.text("from").orEmpty() to it.text("to").orEmpty() },
            )
        }
        // The managers list is waited for only when the Tracker page is asked for and the tracker is on. The rulebook reads "no document"
        // as a tracker that is on with the usual numbers, so without a read of it nobody knows that: after a failed one there is no
        // tracker to show (as the website, whose tracker stays unknown), and until it has come nothing can be moved or renumbered.
        val trackerUnread = trackerRows.notRead()
        val tracker = if (withTracker && trackerOn && trackerUnread != NotRead.FAILED) {
            if (managers is Live.RulesUnavailable) return SiteState.RulesUnavailable
            if (managers !is Live.Rows) return SiteState.Loading
            if (managers.failedSources > 0) offline = true
            VariationTrackerBuilder(engine, session.timeZone).build(jobId, kind, viewer.viewer.viewer, role, jobs, managers.items, merged, live, trackerRow, listTotals)
                ?.let { if (trackerUnread == null) it else it.copy(base = null) }
                ?: return SiteState.RulesUnavailable
        } else null
        val today = engine.dayKeyInOrganizationZone(Instant.now().toString(), session.timeZone) ?: return SiteState.RulesUnavailable
        val policy = workingHours(organizationRows.documents.firstOrNull()?.data, today)
        val shortcuts = engine.variationHourShortcuts(policy, today) ?: return SiteState.RulesUnavailable
        return SiteState.Ready(
            VariationsPage(
                job = job,
                allowed = true,
                trackerEnabled = trackerOn,
                variations = views,
                openCount = openCount,
                hours = worked.last(),
                cost = if (canSeeCosts && hasCostLines(listTotals)) money.getValue(listTotals.siteNumber("costTotal") ?: 0.0) else null,
                exportRows = merged,
                canSeeCosts = canSeeCosts,
                currency = currency,
                tracker = tracker,
                numberPrefix = trackerRow.text("prefix") ?: return SiteState.RulesUnavailable,
                numberPadding = trackerRow.siteNumber("padding")?.toInt() ?: return SiteState.RulesUnavailable,
                fullDayHours = engine.variationNewLabourHours(shortcuts) ?: return SiteState.RulesUnavailable,
                hourShortcuts = shortcuts,
                jobStoredName = jobStoredName,
                trackerUnread = trackerUnread,
            ),
            offline,
            unread = if (views.isEmpty()) notReadAmong(collectionRows, fallbackRows, itemRows) else null,
            missing = missingNotReadAmong(collectionRows, fallbackRows, itemRows),
        )
    }

    /**
     * The working hours in effect on [today], the organisation's day (`payrollTimePolicyTimeline(...).current`), as iOS
     * `VariationEditorSheet.hourPresets` reads them. Null while they are not known: the hours are typed, never a made-up day.
     */
    private suspend fun workingHours(organization: JsonObject?, today: String): JsonObject? =
        organization?.let { engine.payrollTimePolicyTimeline(it, today, session.timeZone) }?.get("current") as? JsonObject

}

/**
 * The "q × cost" line under a cost line: the reader's quantity (it already counts a missing or zero quantity as 1, as
 * `variationLineTotal` does) and the rulebook's money text. The no-quantity branch is only a guard.
 */
internal fun eachText(quantity: Double?, cost: String): String =
    if (quantity == null || quantity == 0.0) cost else "${sitePlainNumber(quantity)} × $cost"

/** The rows of a list field of a reader's answer. */
internal fun JsonObject.siteRows(name: String): List<JsonObject> = (this[name] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()

/** A number field of a reader's answer. */
internal fun JsonObject.siteNumber(name: String): Double? = (this[name] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull

/** A milliseconds field of a reader's answer. */
internal fun JsonObject.siteLong(name: String): Long? = siteNumber(name)?.toLong()

/** A quantity as the iPhone writes it (`%g`): "2", "1.5". Display only. */
internal fun sitePlainNumber(value: Double): String =
    if (value == Math.rint(value) && kotlin.math.abs(value) < 1e15) value.toLong().toString() else value.toString()
