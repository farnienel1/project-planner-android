package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.shareIn
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.defaultMaterialDeliveryRequiredAt
import us.projectplanner.android.rulebook.formatMaterialCutOffClock
import us.projectplanner.android.rulebook.materialStatusLabels
import us.projectplanner.android.rulebook.parseCompanyDetails
import us.projectplanner.android.rulebook.parseMaterialLines
import us.projectplanner.android.rulebook.parseWholesalers
import us.projectplanner.android.rulebook.resolveMaterialCutOffClock
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.tidyUkPostcodesInText

/**
 * What the materials Send list needs for its WhatsApp message (iOS `MaterialsSendListSheet` opened from
 * `AdminManagerMaterialsView`'s paper plane, parity A49), read only.
 */
data class MaterialSendList(
    /**
     * The job as `parseJobDocument` read it; empty when this person's lists do not hold it (the message then has no job
     * number, site or address; iOS always has the job it was opened from, known issue #65 (9)).
     */
    val jobNumber: String,
    val siteName: String,
    /** As stored: the email, the send record and the WhatsApp message have it so (iOS `project.siteAddress`). */
    val siteAddress: String,
    /** The address on the page: every UK postcode in it as "SW1X 9HR" (`tidyUkPostcodesInText`, iOS `displaySiteAddress`). */
    val siteAddressShown: String,
    /**
     * The selected day's lines (`parseMaterialLineDocument`, `dayKey` = the day; the day it was added for a line stored
     * without one, P782) in the order the query and reader gave them, unsorted as iOS passes `materialsForSend`. The order
     * decides the message's line order and its item cut, so Kotlin does not choose one (web sorts by date, newest first:
     * known issue #65 (10), P79 (d)).
     */
    val lines: List<JsonObject>,
    /**
     * The organisation's wholesalers (`parseWholesalerDocument`) in the query's order, unsorted as iOS
     * `FirebaseBackend.loadWholesalers`: the order decides the first contact the message page opens on (P79 (d)).
     */
    val wholesalers: List<JsonObject>,
    /** `parseCompanyDetails(organisation).countryCode`; null when none is stored (the rulebook then reads GB). */
    val countryCode: String?,
    /** `defaultMaterialDeliveryRequiredAt(now, zone)`: the delivery a new list starts with (iOS `fillDefaultIfEmpty`). */
    val deliveryAt: String,
    /**
     * The organisation's material cut-off time, `formatMaterialCutOffClock(resolveMaterialCutOffClock(settings))`
     * ("16:00"), for the footer's "Cut-off 16:00" (iOS `cutOffLabel`). Null without an answer: iOS then shows no label.
     */
    val cutOff: String? = null,
    /** What each line's status is called, by status (`MATERIAL_STATUS_LABELS`). */
    val statusLabels: Map<String, String> = emptyMap(),
    /** [lines] are the server's; false: the phone's own copy, which the server may still add to. */
    val linesRead: Boolean = true,
)

/**
 * A job's Send list for one organisation day [dayKey]: the job (from the session's `jobQueryPlan` jobs), the job's
 * `materials` (where `projectId in jobRecordIds`, as the Materials page reads them), the organisation's
 * `wholesalers` and its document (for the country). Every document goes through a rulebook reader; the default delivery
 * is the rulebook's, worked out once when the list is first ready (iOS sets it once, on appear); with no answer the
 * page says "Couldn't load the rules — try again" and [retry] asks again. Writes nothing.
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
    /** The page's job's collection, `projects` or `smallWorks` (a job stored in both under one id); null when not known. */
    private val kind: String? = null,
) {
    private val sharing = SharingStarted.WhileSubscribed(5_000)

    private val lines: Flow<Live> = listener.readRows(session.organizationId, jobRecordQueries(engine, "materials", jobId)) {
        engine.parseMaterialLines(it, session.timeZone)
    }.shareIn(scope, sharing, 1)

    private val wholesalers: Flow<Live> = listener.readRows(session.organizationId, flowOf(listOf(PlannedQuery.All("wholesalers")))) {
        engine.parseWholesalers(it)
    }.shareIn(scope, sharing, 1)

    private val organizationDocument: Flow<Live> = listener.listenOrganization(session.organizationId)
        .distinctUntilChanged()
        .map { rows -> Live.Rows(rows.documents.map { it.data }, rows.fromCache, rows.failedSources) }

    @Volatile private var deliveryAt: String? = null

    /** Bumped by "Try again": the list is worked out again with the latest sources. */
    private val retries = MutableStateFlow(0)

    val state: Flow<ReadState<MaterialSendList>> = stateOf(
        combine(org.jobs, lines, wholesalers, organizationDocument) { jobs, lines, wholesalers, orgDoc -> Sources(jobs, lines, wholesalers, orgDoc) },
        retries,
        delivery = {
            deliveryAt ?: engine.defaultMaterialDeliveryRequiredAt(DailyOverviewInput.iso(nowMs()), session.timeZone)?.also { deliveryAt = it }
        },
    ) { sources, delivery -> assemble(engine, sources, jobId, dayKey, delivery, kind) }.startedAgain(org.asked) { it == ReadState.RulesUnavailable }

    /** "Try again" after "Couldn't load the rules — try again". */
    fun retry() {
        retries.value += 1
    }

    /** The four live sources; null [jobs] is still loading. */
    internal data class Sources(val jobs: Live?, val lines: Live, val wholesalers: Live, val organizationDocument: Live)

    companion object {
        /**
         * The list each time a source changes or [retries] ticks: the default delivery first ([delivery], null = no
         * answer, so RulesUnavailable until a retry gets one), then [assemble].
         */
        internal fun stateOf(
            sources: Flow<Sources>,
            retries: Flow<Int>,
            delivery: suspend () -> String?,
            assemble: suspend (Sources, String) -> ReadState<MaterialSendList>,
        ): Flow<ReadState<MaterialSendList>> = combine(sources, retries) { s, _ -> s }
            .mapLatest { s -> delivery()?.let { assemble(s, it) } ?: ReadState.RulesUnavailable }
            .distinctUntilChanged()

        /**
         * The list from its sources: loading until each has answered, "Couldn't load the rules — try again" when a reader
         * or the company parser had no answer or the organisation document is gone. Lines and wholesalers keep the
         * readers' order (iOS passes them unsorted); nothing is decided here.
         */
        internal suspend fun assemble(engine: RulebookEngine, s: Sources, jobId: String, dayKey: String, deliveryAt: String, kind: String? = null): ReadState<MaterialSendList> {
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
            val statusLabels = engine.materialStatusLabels() ?: return unavailable
            val job = jobs.jobsKindFirst(kind).firstOrNull { it.text("id") == jobId }
            val siteAddress = job?.text("siteAddress").orEmpty()
            val siteAddressShown = if (siteAddress.isBlank()) "" else engine.tidyUkPostcodesInText(siteAddress) ?: return unavailable
            val day = lines.items.filter { it.text("dayKey") == dayKey }
            val cutOff = engine.resolveMaterialCutOffClock(organization["settings"] as? JsonObject)?.let { engine.formatMaterialCutOffClock(it) }
            return ReadState.Ready(
                MaterialSendList(
                    jobNumber = job?.text("jobNumber").orEmpty(),
                    siteName = job?.text("siteName").orEmpty(),
                    siteAddress = siteAddress,
                    siteAddressShown = siteAddressShown,
                    lines = day,
                    wholesalers = wholesalers.items,
                    countryCode = details.text("countryCode")?.ifBlank { null },
                    deliveryAt = deliveryAt,
                    cutOff = cutOff,
                    statusLabels = statusLabels,
                    linesRead = lines.serverAnswered && lines.failedSources == 0,
                ),
                fromCache = jobs.fromCache || lines.fromCache || wholesalers.fromCache,
                failedSources = jobs.failedSources + lines.failedSources + wholesalers.failedSources + orgDoc.failedSources,
            )
        }
    }
}
