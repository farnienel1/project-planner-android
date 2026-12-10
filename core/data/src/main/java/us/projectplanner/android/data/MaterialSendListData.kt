package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.shareIn
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.defaultMaterialDeliveryRequiredAt
import us.projectplanner.android.rulebook.parseCompanyDetails
import us.projectplanner.android.rulebook.parseMaterialLines
import us.projectplanner.android.rulebook.parseWholesalers
import us.projectplanner.android.rulebook.text

/**
 * What the materials Send list needs for its WhatsApp message (iOS `MaterialsSendListSheet` opened from
 * `AdminManagerMaterialsView`'s paper plane, parity A49), read only.
 */
data class MaterialSendList(
    /** The job as `parseJobDocument` read it; empty when this person's lists do not hold it. */
    val jobNumber: String,
    val siteName: String,
    val siteAddress: String,
    /** The selected day's lines (`parseMaterialLineDocument`, `dayKey` = the day), newest added first, as iOS `dayMaterials`. */
    val lines: List<JsonObject>,
    /** The organisation's wholesalers (`parseWholesalerDocument`), A to Z, as iOS `loadWholesalers`. */
    val wholesalers: List<JsonObject>,
    /** `parseCompanyDetails(organisation).countryCode`; null when none is stored (the rulebook then reads GB). */
    val countryCode: String?,
    /** `defaultMaterialDeliveryRequiredAt(now, zone)`: the delivery a new list starts with (iOS `fillDefaultIfEmpty`). */
    val deliveryAt: String,
)

/**
 * A job's Send list for one organisation day [dayKey]: the job (from the session's `jobQueryPlan` jobs), the job's
 * `materials` (where `projectId in jobIdQueryValues`, as the Materials page reads them), the organisation's
 * `wholesalers` and its document (for the country). Every document goes through a rulebook reader; the default delivery
 * is the rulebook's, worked out once when the list is first ready (iOS sets it once, on appear). Writes nothing.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MaterialSendListData(
    private val engine: RulebookEngine,
    org: OrganizationData,
    listener: PlannedListener,
    private val session: Session,
    private val jobId: String,
    private val dayKey: String,
    scope: CoroutineScope,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    private val sharing = SharingStarted.WhileSubscribed(5_000)

    private val lines: Flow<Live> = listener.readRows(session.organizationId, jobQueries(engine, "materials", jobId)) {
        engine.parseMaterialLines(it, session.timeZone)
    }.shareIn(scope, sharing, 1)

    private val wholesalers: Flow<Live> = listener.readRows(session.organizationId, flowOf(listOf(PlannedQuery.All("wholesalers")))) {
        engine.parseWholesalers(it)
    }.shareIn(scope, sharing, 1)

    private val organizationDocument: Flow<Live> = listener.listenOrganization(session.organizationId)
        .distinctUntilChanged()
        .map { rows -> Live.Rows(rows.documents.map { it.data }, rows.fromCache, rows.failedSources) }

    @Volatile private var deliveryAt: String? = null

    val state: Flow<ReadState<MaterialSendList>> = combine(org.jobs, lines, wholesalers, organizationDocument) { jobs, lines, wholesalers, orgDoc ->
        Sources(jobs, lines, wholesalers, orgDoc)
    }.mapLatest { sources ->
        val delivery = deliveryAt ?: engine.defaultMaterialDeliveryRequiredAt(DailyOverviewInput.iso(nowMs()), session.timeZone)
            ?.also { deliveryAt = it }
            ?: return@mapLatest ReadState.RulesUnavailable
        assemble(engine, sources, jobId, dayKey, delivery)
    }.distinctUntilChanged()

    /** The four live sources; null [jobs] is still loading. */
    internal data class Sources(val jobs: Live?, val lines: Live, val wholesalers: Live, val organizationDocument: Live)

    companion object {
        /**
         * The list from its sources: loading until each has answered, "Couldn't load the rules — try again" when a reader
         * or the company parser had no answer or the organisation document is gone. Display order only (newest line first,
         * wholesalers A to Z); nothing is decided here.
         */
        internal suspend fun assemble(engine: RulebookEngine, s: Sources, jobId: String, dayKey: String, deliveryAt: String): ReadState<MaterialSendList> {
            val unavailable = ReadState.RulesUnavailable
            val jobs = s.jobs
            if (jobs is Live.RulesUnavailable || s.lines is Live.RulesUnavailable || s.wholesalers is Live.RulesUnavailable ||
                s.organizationDocument is Live.RulesUnavailable
            ) return unavailable
            if (jobs !is Live.Rows) return ReadState.Loading
            val lines = s.lines as Live.Rows
            val wholesalers = s.wholesalers as Live.Rows
            val orgDoc = s.organizationDocument as Live.Rows
            val organization = orgDoc.items.firstOrNull()
                ?: return if (orgDoc.failedSources > 0 || !orgDoc.fromCache) unavailable else ReadState.Loading
            val details = engine.parseCompanyDetails(organization) ?: return unavailable
            val job = jobs.items.firstOrNull { it.text("id") == jobId }
            val day = lines.items.filter { it.text("dayKey") == dayKey }
                .sortedByDescending { (it["addedAtMs"] as? JsonPrimitive)?.content?.toDoubleOrNull() ?: 0.0 }
            return ReadState.Ready(
                MaterialSendList(
                    jobNumber = job?.text("jobNumber").orEmpty(),
                    siteName = job?.text("siteName").orEmpty(),
                    siteAddress = job?.text("siteAddress").orEmpty(),
                    lines = day,
                    wholesalers = wholesalers.items.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.text("name").orEmpty() }),
                    countryCode = details.text("countryCode")?.ifBlank { null },
                    deliveryAt = deliveryAt,
                ),
                fromCache = jobs.fromCache || lines.fromCache || wholesalers.fromCache,
                failedSources = jobs.failedSources + lines.failedSources + wholesalers.failedSources + orgDoc.failedSources,
            )
        }
    }
}
