package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.MaterialCatalogueCounts
import us.projectplanner.android.rulebook.MaterialTexts
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.WholesalerPlace
import us.projectplanner.android.rulebook.addCalendarDayKeys
import us.projectplanner.android.rulebook.calendarDaysBetween
import us.projectplanner.android.rulebook.canManageMaterialLines
import us.projectplanner.android.rulebook.canSendMaterialOrders
import us.projectplanner.android.rulebook.canViewMaterialOrderHistory
import us.projectplanner.android.rulebook.catalogueSearchRecords
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.dayKeysInOrganizationZone
import us.projectplanner.android.rulebook.flag
import us.projectplanner.android.rulebook.formatMaterialCutOffClock
import us.projectplanner.android.rulebook.jobIdQueryValues
import us.projectplanner.android.rulebook.jobRecordIds
import us.projectplanner.android.rulebook.materialCatalogueCounts
import us.projectplanner.android.rulebook.materialOrderUnitDetails
import us.projectplanner.android.rulebook.materialSendDeliveries
import us.projectplanner.android.rulebook.materialSendLineTexts
import us.projectplanner.android.rulebook.materialStatusLabels
import us.projectplanner.android.rulebook.materialTexts
import us.projectplanner.android.rulebook.materialsNearestDayWithLines
import us.projectplanner.android.rulebook.organizationWeek
import us.projectplanner.android.rulebook.organizationWeekDayKeysOf
import us.projectplanner.android.rulebook.parseMaterialCatalogue
import us.projectplanner.android.rulebook.parseMaterialLines
import us.projectplanner.android.rulebook.parseMaterialSendRecords
import us.projectplanner.android.rulebook.parseWholesalers
import us.projectplanner.android.rulebook.materialDraftSend
import us.projectplanner.android.rulebook.materialNoDateText
import us.projectplanner.android.rulebook.rankMaterialRecords
import us.projectplanner.android.rulebook.resolveMaterialCutOffClock
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.wholesalerList
import us.projectplanner.android.rulebook.wholesalerPlaces

/** A read-only page's data: waiting, no rules ("Couldn't load the rules — try again"), or ready. */
sealed interface ReadState<out T> {
    data object Loading : ReadState<Nothing>
    data object RulesUnavailable : ReadState<Nothing>
    /**
     * [unread]: the page's own list has nothing in it and was not read ([NotRead]); only on the pages that say so. [missing]: what
     * is not in [value] was not read ([missingNotRead]), so a page of one record never says that it is not there.
     */
    data class Ready<T>(
        val value: T, val fromCache: Boolean = false, val failedSources: Int = 0, val unread: NotRead? = null, val missing: NotRead? = null,
    ) : ReadState<T>
}

/**
 * One collection under the organisation, live, each document through a rulebook reader. A failed source still answers
 * (no rows, counted as failed and retried by [PlannedListener]), so a page never waits forever.
 *
 * With [retries] (a pull to refresh; only [JobMaterialsData] passes it), each time it emits the reader runs again over
 * the documents the listener holds; the listener itself is kept (a restarted one would start with nothing held, known
 * issue #85). Without it (null, every other caller) the listener's snapshots go straight to the reader, one parse per
 * snapshot, exactly as before pull to refresh: no `combine` in between, which could drop a snapshot that arrives while
 * the reader is still busy with the one before.
 */
internal fun PlannedListener.readRows(
    organizationId: String,
    queries: Flow<List<PlannedQuery>?>,
    retries: Flow<Int>? = null,
    parse: suspend (List<StoredDocument>) -> List<JsonObject>?,
): Flow<Live> = queries.distinctUntilChanged().flatMapLatest { planned ->
    if (planned == null) return@flatMapLatest flowOf(Live.RulesUnavailable)
    val snapshots = listen(organizationId, planned).distinctUntilChanged()
    val held = if (retries == null) snapshots else combine(snapshots, retries) { rows, _ -> rows }
    held.map { rows ->
        val items = parse(rows.documents) ?: return@map Live.RulesUnavailable
        Live.Rows(items, rows.fromCache, rows.failedSources, serverAnswered = rows.serverAnswered)
    }
}.startedAgain(retryAsks) { it is Live.RulesUnavailable }.distinctUntilChanged()

private fun <T> Live.Rows.ready(value: T) = ReadState.Ready(value, fromCache, failedSources)

/** `[collection] where projectId in jobIdQueryValues([jobId])` (iOS `JobKeys.queryValues(for:)`), as [untilAnswered]. */
internal fun jobQueries(engine: RulebookEngine, collection: String, jobId: String): Flow<List<PlannedQuery>?> = untilAnswered {
    engine.jobIdQueryValues(listOf(jobId))?.let { listOf(PlannedQuery.Where(collection, "projectId", "in", it)) }
}

/** [jobQueries] for a job's material lines and orders: `projectId in jobRecordIds(jobId)`, so what an older iPhone filed is listed too. */
internal fun jobRecordQueries(engine: RulebookEngine, collection: String, jobId: String): Flow<List<PlannedQuery>?> = untilAnswered {
    engine.jobRecordIds(jobId)?.let { listOf(PlannedQuery.Where(collection, "projectId", "in", it)) }
}

/**
 * The rulebook's answer once. While the engine has none it is null ("Couldn't load the rules — try again") and [ask] is
 * asked again after 1 s, 2 s … up to 30 s, as `DailyOverviewViewModel.open` does, so a restarting engine never leaves the
 * page stuck.
 */
internal fun <T : Any> untilAnswered(ask: suspend () -> T?): Flow<T?> = flow {
    var wait = 1_000L
    while (true) {
        val answer = ask()
        if (answer != null) {
            emit(answer)
            return@flow
        }
        emit(null)
        delay(wait)
        wait = (wait * 2).coerceAtMost(30_000)
    }
}

// MARK: - A job's materials (iOS `MaterialsView`, `OperativeMaterialsPanel`, `AdminManagerMaterialsView`)

/**
 * One material line (`parseMaterialLineDocument`) with its rulebook texts (`materialSizeText`, `materialBrandText`) and,
 * once sent, the organisation day it was last sent (`dayKeyInOrganizationZone` of `lastSentAtMs`) and how many calendar
 * days before the organisation's today that was (`calendarDaysBetween`). Never the phone's zone.
 */
data class MaterialLine(
    val row: JsonObject,
    val texts: MaterialTexts,
    val sentDayKey: String? = null,
    val sentDaysAgo: Int? = null,
    /** `canManageMaterialLine`: whether this person may edit or delete it. */
    val mayManage: Boolean = false,
)

/** A day of the materials page: its week, counted from the week of the organisation's today, and its place in it (0 = Monday). */
data class MaterialDayPlace(val weekOffset: Int, val dayIndex: Int)

data class JobMaterials(
    /** The organisation's today (`dayKeyInOrganizationZone`). */
    val todayKey: String,
    /** Monday to Sunday of the week shown (`organizationWeekDayKeys`). */
    val weekDays: List<String>,
    val selectedDay: String,
    /** Lines whose `dayKey` (the reader's organisation day; the day it was added for a line stored without one, P782) is in the week shown. */
    val weekCount: Int,
    /** The week's days that have lines (the day strip's amber dot). */
    val daysWithLines: Set<String>,
    /** The selected day's lines, newest added first (as iOS `dayMaterials`). */
    val dayLines: List<MaterialLine>,
    /**
     * The job's lines with no day at all (the reader's `dayKey` null: neither a day nor when it was added can be read), in the
     * list's order. They are on no day, today least of all, and are listed under [noDateText] below the day (RULEBOOK §28).
     */
    val noDateLines: List<MaterialLine> = emptyList(),
    /** "No date" (`MATERIAL_NO_DATE_TEXT`); empty while there is no such line. */
    val noDateText: String = "",
    /** `canViewMaterialOrderHistory(role)`. */
    val canViewHistory: Boolean,
    /** The viewer's role `isOperativeMode` (`taskViewerRole`): the operative panel, else the admin/manager panel. */
    val operativeMode: Boolean,
    /**
     * For whoever may send (`canSendMaterialOrders`), while a line of the job is a draft on any day (`materialDraftSend`,
     * 1.187.0): the day "Draft ready to send" goes to and whose Send list it opens, the nearest one with a draft; the day on
     * screen when the only drafts have no day. Null: no banner.
     */
    val draftDay: String? = null,
    /** The drafts of [draftDay], the only lines ticked in that Send list (`materialDraftSend` `lineIds`). */
    val draftLineIds: List<String> = emptyList(),
    /** The banner's "Cut-off 16:00 today" (`resolveMaterialCutOffClock`, `formatMaterialCutOffClock`); null leaves the line out, as iOS. */
    val cutOff: String? = null,
    /** What each line's status is called, by status (`MATERIAL_STATUS_LABELS`). */
    val statusLabels: Map<String, String> = emptyMap(),
)

/**
 * A job's materials, read only: `materials` where `projectId in jobRecordIds(jobId)` (iOS `observeMaterialItems`),
 * each line through `parseMaterialLineDocument`. The week is the organisation's (`organizationWeekDayKeys`), today is
 * `dayKeyInOrganizationZone`, never the phone's.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class JobMaterialsData(
    private val engine: RulebookEngine,
    private val org: OrganizationData,
    listener: PlannedListener,
    private val session: Session,
    jobId: String,
    scope: CoroutineScope,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    private val sharing = SharingStarted.WhileSubscribed(5_000)

    /** Bumped by [refresh]: the line reader and the page's rulebook questions run again over what is held. */
    private val retries = MutableStateFlow(0)

    private val lines: Flow<Live> = listener.readRows(
        session.organizationId,
        jobRecordQueries(engine, "materials", jobId),
        retries,
    ) { engine.parseMaterialLines(it, session.timeZone) }.shareIn(scope, sharing, 1)

    private val midnight: Flow<Long> = organizationMidnights(engine, session.timeZone, nowMs).shareIn(scope, sharing, 1)

    /** The organisation's material cut-off ("16:00"), null until its document is here (iOS `draftCutOffLabel`). */
    private val cutOff: Flow<String?> = listener.listenOrganization(session.organizationId)
        .map { rows -> rows.documents.firstOrNull()?.data }
        .distinctUntilChanged()
        .mapLatestAgain<JsonObject?, String?>(listener.retryAsks, { it == null }) { document ->
            document?.let { engine.resolveMaterialCutOffClock(it["settings"] as? JsonObject) }?.let { engine.formatMaterialCutOffClock(it) }
        }
        .onStart { emit(null) }
        .distinctUntilChanged()
        .shareIn(scope, sharing, 1)

    /** Texts for the lines, kept until the lines change (a week or day tap doesn't ask again). */
    @Volatile private var textsCache: Pair<List<JsonObject>, List<MaterialTexts>>? = null

    /**
     * The week [weekOffset] weeks from the organisation's today, with day [dayIndex] (0 = Monday) selected; with no
     * [dayIndex], today when it is in the week, else Monday.
     *
     * A pull can run [build] twice: once for [retries] here, and once more if the lines read again came out different.
     * [retries] stays in this `combine` on purpose. When the lines read again are the same, `readRows` drops them as
     * unchanged, and this is then the only thing that asks the page's rulebook questions again: that is what brings the
     * page back after one of them had no answer while the lines read fine. The second run only happens when the lines
     * really changed; `mapLatest` cancels the first if it is still running, and `distinctUntilChanged` keeps an
     * identical page from being shown twice.
     */
    fun state(weekOffset: Int, dayIndex: Int?): Flow<ReadState<JobMaterials>> =
        combine(org.viewer, lines, midnight, cutOff, retries) { viewer, lines, now, cutOff, _ -> Sources(viewer, lines, now, cutOff) }
            .mapLatest { build(it, weekOffset, dayIndex) }
            .startedAgain(org.asked) { it == ReadState.RulesUnavailable }
            .distinctUntilChanged()

    /**
     * Pull to refresh (iOS `MaterialsView` `.refreshable { await loadMaterials(isInitial: false) }`): the materials
     * listener is kept, as on the other lists (known issue #90 (1)), and `parseMaterialLineDocument` and the page's
     * rulebook questions run again over the lines it holds. Nothing new is decided here.
     */
    fun refresh() {
        retries.update { it + 1 }
    }

    /**
     * Every line of the job with its texts, for Add material's "Previously used" predictions (iOS
     * `MaterialsAddWithCatalogueSheet` reads `loadMaterialItems(projectId:)`, every line of the job). The same listener
     * and reader as the page; no answer is RulesUnavailable.
     */
    val allLines: Flow<ReadState<List<MaterialLine>>> = lines.mapLatest { live ->
        when (live) {
            Live.RulesUnavailable -> ReadState.RulesUnavailable
            is Live.Rows -> {
                val texts = textsCache?.takeIf { it.first == live.items }?.second
                    ?: (engine.materialTexts(live.items) ?: return@mapLatest ReadState.RulesUnavailable).also { textsCache = live.items to it }
                live.ready(live.items.zip(texts) { row, t -> MaterialLine(row, t) })
            }
        }
    }.startedAgain(org.asked) { it == ReadState.RulesUnavailable }.distinctUntilChanged()

    /**
     * Where the page goes from [selectedDayKey] (null: the organisation's today): the nearest day that has a line
     * (`materialsNearestDayWithLines`, RULEBOOK §28 "The day the list opens on"; iOS
     * `syncWeekSelectionToLoadedMaterialsIfNothingForCurrentDay`). Null to stay: that day has a line, no day has one, or
     * there is no rulebook answer.
     */
    suspend fun nearestDay(selectedDayKey: String?): MaterialDayPlace? {
        val held = lines.first { it is Live.RulesUnavailable || it is Live.Rows && (!it.fromCache || it.items.isNotEmpty()) } as? Live.Rows ?: return null
        val day = selectedDayKey ?: today() ?: return null
        val nearest = engine.materialsNearestDayWithLines(held.items.mapNotNull { it.text("dayKey") }, day)?.value ?: return null
        return if (nearest == day) null else place(nearest)
    }

    /** Where [dayKey] is on the page; null without a rulebook answer. */
    suspend fun place(dayKey: String): MaterialDayPlace? {
        val today = today() ?: return null
        val week = engine.organizationWeek(dayKey, session.timeZone)?.let(::organizationWeekDayKeysOf) ?: return null
        val index = week.indexOf(dayKey).takeIf { it >= 0 } ?: return null
        val monday = engine.organizationWeek(today, session.timeZone)?.let(::organizationWeekDayKeysOf)?.firstOrNull() ?: return null
        return MaterialDayPlace((engine.calendarDaysBetween(monday, week.first()) ?: return null) / 7, index)
    }

    private suspend fun today(): String? = engine.dayKeyInOrganizationZone(DailyOverviewInput.iso(nowMs()), session.timeZone)

    internal class Sources(val viewer: ViewerState, val lines: Live, val now: Long, val cutOff: String?)

    internal suspend fun build(sources: Sources, weekOffset: Int, dayIndex: Int?): ReadState<JobMaterials> {
        val unavailable = ReadState.RulesUnavailable
        val viewer = sources.viewer
        val lines = sources.lines
        if (viewer is ViewerState.RulesUnavailable || lines is Live.RulesUnavailable) return unavailable
        if (viewer !is ViewerState.Ready) return ReadState.Loading
        lines as Live.Rows
        val zone = session.timeZone
        val role = viewer.viewer.viewer["role"] as? JsonObject ?: return unavailable
        val today = engine.dayKeyInOrganizationZone(DailyOverviewInput.iso(sources.now), zone) ?: return unavailable
        val anchor = if (weekOffset == 0) today else engine.addCalendarDayKeys(today, weekOffset * 7) ?: return unavailable
        val week = engine.organizationWeek(anchor, zone)?.let(::organizationWeekDayKeysOf) ?: return unavailable
        val selected = dayIndex?.takeIf { it in week.indices }?.let(week::get) ?: today.takeIf { it in week } ?: week.first()
        val canViewHistory = engine.canViewMaterialOrderHistory(role) ?: return unavailable
        val texts = textsCache?.takeIf { it.first == lines.items }?.second
            ?: (engine.materialTexts(lines.items) ?: return unavailable).also { textsCache = lines.items to it }
        val all = lines.items.zip(texts) { row, t -> MaterialLine(row, t) }
        val inWeek = all.filter { it.row.text("dayKey") in week }
        val undated = all.filter { it.row.text("dayKey").isNullOrEmpty() }
        val noDateText = if (undated.isEmpty()) "" else engine.materialNoDateText() ?: return unavailable
        val onDay = inWeek.filter { it.row.text("dayKey") == selected }
            .sortedByDescending { (it.row["addedAtMs"] as? JsonPrimitive)?.content?.toDoubleOrNull() ?: 0.0 }
        val listed = (onDay + undated).map { line ->
            val sentMs = (line.row["lastSentAtMs"] as? JsonPrimitive)?.takeUnless { it.isString }?.content?.toDoubleOrNull()
                ?: return@map line
            val sentDay = engine.dayKeyInOrganizationZone(DailyOverviewInput.iso(sentMs.toLong()), zone) ?: return unavailable
            val daysAgo = engine.calendarDaysBetween(sentDay, today) ?: return unavailable
            line.copy(sentDayKey = sentDay, sentDaysAgo = daysAgo)
        }
        val mayManage = engine.canManageMaterialLines(session.uid, session.userDocument, session.email, listed.map { it.row }) ?: return unavailable
        val shown = listed.zip(mayManage) { line, may -> line.copy(mayManage = may) }
        val statusLabels = engine.materialStatusLabels() ?: return unavailable
        val operativeMode = role.flag("isOperativeMode") == true
        val maySend = engine.canSendMaterialOrders(role) ?: return unavailable
        val draft = engine.materialDraftSend(lines.items, selected) ?: return unavailable
        val draftDay = draft.dayKey.takeIf { maySend && draft.show }
        return lines.ready(
            JobMaterials(
                todayKey = today,
                weekDays = week,
                selectedDay = selected,
                weekCount = inWeek.size,
                daysWithLines = inWeek.mapNotNull { it.row.text("dayKey") }.toSet(),
                dayLines = shown.take(onDay.size),
                noDateLines = shown.drop(onDay.size),
                noDateText = noDateText,
                canViewHistory = canViewHistory,
                operativeMode = operativeMode,
                draftDay = draftDay,
                draftLineIds = if (draftDay == null) emptyList() else draft.lineIds,
                cutOff = sources.cutOff.takeIf { draftDay != null },
                statusLabels = statusLabels,
            ),
            // An empty day after a failed read is not "No materials for this day", whatever lines of other days are kept here.
        ).copy(unread = lines.notRead() ?: NotRead.FAILED.takeIf { onDay.isEmpty() && lines.failedSources > 0 })
    }
}

// MARK: - A job's quote & order history (iOS `MaterialsOrderHistorySheet`)

/**
 * One send (`parseMaterialSendRecordDocument`), its lines' `materialSendLineText`, in the record's line order, and an
 * order's delivery (`formatMaterialDeliveryRequired`: "Monday 14 December at 08:00", '' for none).
 */
data class MaterialSend(val record: JsonObject, val lineTexts: List<String>, val delivery: String = "")

sealed interface MaterialHistory {
    /** `canViewMaterialOrderHistory(role)` is false: nothing is read; the page says the history is not available. */
    data object NotAllowed : MaterialHistory

    /** The job's sends, newest first. */
    data class Sends(val sends: List<MaterialSend>) : MaterialHistory
}

/**
 * Every quote and order sent for a job, newest first: `materialSendRecords` where `projectId in jobRecordIds`
 * (iOS `listenMaterialSendRecords`), each through `parseMaterialSendRecordDocument`. Only listened to when the viewer's
 * role may see it (`canViewMaterialOrderHistory`, as iOS hides the history button); no answer is RulesUnavailable.
 *
 * Firestore answers from the phone first. Nothing kept there is not yet an answer (iOS asks the server only and shows
 * its spinner until then), so it stays [ReadState.Loading] until the server answers, the read is refused or
 * [offlineWaitMs] has passed: the page never says "Could not load history" while it is still loading (known issue #841).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class JobMaterialHistoryData(
    private val engine: RulebookEngine,
    viewer: Flow<ViewerState>,
    listener: PlannedListener,
    session: Session,
    jobId: String,
    /** How long nothing kept on this phone waits for the server's answer. */
    private val offlineWaitMs: Long = ComplianceData.OFFLINE_WAIT_MS,
) {
    private val sends: Flow<ReadState<MaterialHistory>> = listener.readRows(
        session.organizationId,
        jobRecordQueries(engine, "materialSendRecords", jobId),
    ) { engine.parseMaterialSendRecords(it, session.timeZone) }
        .transformLatest<Live, Live?> { live ->
            // Offline with nothing kept, the listener only ever gives this. The server's answer cancels the wait.
            if (live is Live.Rows && live.items.isEmpty() && live.fromCache && live.failedSources == 0) {
                emit(null)
                delay(offlineWaitMs)
            }
            emit(live)
        }
        .mapLatest { live ->
            when (live) {
                null -> ReadState.Loading
                Live.RulesUnavailable -> ReadState.RulesUnavailable
                is Live.Rows -> {
                    val records = live.items.sortedByDescending { (it["sentAtMs"] as? JsonPrimitive)?.content?.toDoubleOrNull() ?: 0.0 }
                    val deliveries = engine.materialSendDeliveries(records, session.timeZone) ?: return@mapLatest ReadState.RulesUnavailable
                    // Every order's lines in one go, not a question to the rules for each order (known issue #1421).
                    val lines = records.map { record -> (record["lines"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty() }
                    val texts = (engine.materialSendLineTexts(lines.flatten()) ?: return@mapLatest ReadState.RulesUnavailable).iterator()
                    val sends = records.indices.map { n -> MaterialSend(records[n], lines[n].map { texts.next() }, deliveries[n]) }
                    live.ready(MaterialHistory.Sends(sends))
                }
            }
        }

    /** Whether the viewer's role may see the history (`canViewMaterialOrderHistory`); no answer is RulesUnavailable. */
    private val allowed: Flow<ReadState<Boolean>> = viewer.mapLatest { state ->
        when (state) {
            ViewerState.Loading -> ReadState.Loading
            ViewerState.RulesUnavailable -> ReadState.RulesUnavailable
            is ViewerState.Ready -> {
                val role = state.viewer.viewer["role"] as? JsonObject
                role?.let { engine.canViewMaterialOrderHistory(it) }?.let { ReadState.Ready(it) } ?: ReadState.RulesUnavailable
            }
        }
    }.distinctUntilChanged()

    val state: Flow<ReadState<MaterialHistory>> = allowed.flatMapLatest { allowed ->
        when (allowed) {
            ReadState.Loading -> flowOf(ReadState.Loading)
            ReadState.RulesUnavailable -> flowOf(ReadState.RulesUnavailable)
            is ReadState.Ready -> if (allowed.value) sends else flowOf(ReadState.Ready(MaterialHistory.NotAllowed))
        }
    }.startedAgain(listener.retryAsks) { it == ReadState.RulesUnavailable }.distinctUntilChanged()
}

// MARK: - Material catalogue (iOS `MaterialCatalogueRootView`, `MaterialCatalogStore`)

/** One catalogue item (`parseMaterialCatalogueDocument`) with its texts and its order unit's label. */
data class CatalogueItem(
    val row: JsonObject,
    val texts: MaterialTexts,
    /** `MATERIAL_ORDER_UNIT_DETAILS[orderUnit].label`. */
    val unitLabel: String,
    /** The organisation day it was added (`dayKeyInOrganizationZone` of `createdAtMs`), if stored. */
    val addedDayKey: String?,
)

data class CatalogueGroup(val category: String, val items: List<CatalogueItem>)

data class MaterialCatalogue(
    val items: List<CatalogueItem>,
    /** With no search: the items by the reader's `category` ("Other" for none), A to Z. */
    val groups: List<CatalogueGroup>,
    /** With a search: `rankMaterialRecords` over `catalogueRecordFromItem`, best first. Null with no search. */
    val matches: List<CatalogueItem>?,
    /**
     * The header's Brands, Categories and Added today, of the whole catalogue whatever is searched. Null when the page did
     * not ask for them; [Answered] with null when the rules had no answer, which leaves the list as it is.
     */
    val counts: Answered<MaterialCatalogueCounts>? = null,
)

/**
 * The organisation's `materialCatalogue`, read only, each item through `parseMaterialCatalogueDocument`. [withCounts]: the
 * catalogue's own page, whose header has `materialCatalogueCounts`; counted again at the company's midnight.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MaterialCatalogueData(
    private val engine: RulebookEngine,
    private val listener: PlannedListener,
    private val session: Session,
    scope: CoroutineScope,
    withCounts: Boolean = false,
    nowMs: () -> Long = System::currentTimeMillis,
) {
    private class Loaded(val items: List<CatalogueItem>, val records: List<JsonObject>, val counts: Answered<MaterialCatalogueCounts>? = null)

    private val loaded: Flow<ReadState<Loaded>> = listener.readRows(
        session.organizationId,
        flowOf(listOf(PlannedQuery.All("materialCatalogue"))),
    ) { engine.parseMaterialCatalogue(it) }
        .mapLatest { live ->
            when (live) {
                Live.RulesUnavailable -> ReadState.RulesUnavailable
                is Live.Rows -> load(live.items)?.let { live.ready(it).copy(unread = live.notRead(), missing = live.missingNotRead()) } ?: ReadState.RulesUnavailable
            }
        }
        .startedAgain(listener.retryAsks) { it == ReadState.RulesUnavailable }
        .shareIn(scope, SharingStarted.WhileSubscribed(5_000), 1)

    /** [loaded] with the header's figures where the page has them: counted once per change of the catalogue or of the day, not per letter searched. */
    private val counted: Flow<ReadState<Loaded>> = if (!withCounts) {
        loaded
    } else {
        combine(loaded, organizationMidnights(engine, session.timeZone, nowMs)) { state, now -> state to now }
            .mapLatest { (state, now) ->
                when (state) {
                    ReadState.Loading -> ReadState.Loading
                    ReadState.RulesUnavailable -> ReadState.RulesUnavailable
                    is ReadState.Ready -> {
                        val counts = engine.materialCatalogueCounts(state.value.items.map { it.row }, now, session.timeZone)
                        ReadState.Ready(Loaded(state.value.items, state.value.records, Answered(counts)), state.fromCache, state.failedSources, state.unread, state.missing)
                    }
                }
            }
            .startedAgain(listener.retryAsks) { it is ReadState.Ready && it.value.counts?.value == null }
            .shareIn(scope, SharingStarted.WhileSubscribed(5_000), 1)
    }

    /** The catalogue's items as the rulebook reads them, for what is checked against it ([fromServer]). */
    val rows: Flow<ReadState<List<JsonObject>>> = loaded.map { state ->
        when (state) {
            ReadState.Loading -> ReadState.Loading
            ReadState.RulesUnavailable -> ReadState.RulesUnavailable
            is ReadState.Ready -> ReadState.Ready(state.value.items.map { it.row }, state.fromCache, state.failedSources)
        }
    }.distinctUntilChanged()

    private suspend fun load(rows: List<JsonObject>): Loaded? {
        // Display order: by name, as iOS `loadMaterialCatalogue` sorts (search order is the rulebook's ranking).
        val sorted = rows.catalogueByName()
        val texts = engine.materialTexts(sorted) ?: return null
        val units = engine.materialOrderUnitDetails() ?: return null
        val records = engine.catalogueSearchRecords(sorted) ?: return null
        // Every item's day in one go, each moment once: a list of thousands asked for them one at a time (known issue #1421).
        val added = sorted.map { row -> (row["createdAtMs"] as? JsonPrimitive)?.content?.toDoubleOrNull()?.let { DailyOverviewInput.iso(it.toLong()) } }
        val moments = added.filterNotNull().distinct()
        val days = moments.zip(engine.dayKeysInOrganizationZone(moments, session.timeZone) ?: return null).toMap()
        val items = sorted.mapIndexed { n, row ->
            val unit = row.text("orderUnit").orEmpty()
            val label = (units[unit] as? JsonObject)?.text("label") ?: unit
            CatalogueItem(row, texts[n], label, added[n]?.let { days.getValue(it) })
        }
        return Loaded(items, records)
    }

    /** The catalogue, searched for [query] when it is not blank. */
    fun state(query: String): Flow<ReadState<MaterialCatalogue>> = counted.mapLatest { state ->
        when (state) {
            ReadState.Loading -> ReadState.Loading
            ReadState.RulesUnavailable -> ReadState.RulesUnavailable
            is ReadState.Ready -> {
                val all = state.value.items
                val q = query.trim()
                val matches = if (q.isEmpty()) null else {
                    val hits = engine.rankMaterialRecords(q, state.value.records) ?: return@mapLatest ReadState.RulesUnavailable
                    hits.mapNotNull { all.getOrNull(it) }
                }
                val groups = all.groupBy { it.row.text("category").orEmpty() }.toSortedMap().map { (k, v) -> CatalogueGroup(k, v) }
                ReadState.Ready(MaterialCatalogue(all, groups, matches, state.value.counts), state.fromCache, state.failedSources, state.unread)
            }
        }
    }.startedAgain(listener.retryAsks) { it == ReadState.RulesUnavailable }.distinctUntilChanged()

    /** One item by id: Ready with null when it is not (or no longer) in the catalogue. */
    fun item(id: String): Flow<ReadState<CatalogueItem?>> = loaded.map { state ->
        when (state) {
            ReadState.Loading -> ReadState.Loading
            ReadState.RulesUnavailable -> ReadState.RulesUnavailable
            is ReadState.Ready -> ReadState.Ready(state.value.items.firstOrNull { it.row.text("id") == id }, state.fromCache, state.failedSources, missing = state.missing)
        }
    }.distinctUntilChanged()
}

// MARK: - Wholesalers (iOS `WholesalersListContent`, `WholesalerDetailView`)

/** One wholesaler (`parseWholesalerDocument`) with its town (`wholesalerCity`) and its address as shown (`tidyUkPostcodesInText`). */
data class WholesalerShown(val row: JsonObject, val place: WholesalerPlace)

/** The Wholesalers page: every wholesaler for the header's counts, and [matches] for the list. Both in `wholesalerList`'s order. */
data class WholesalerListed(val all: List<JsonObject>, val matches: List<WholesalerShown>)

/** The organisation's `wholesalers`, read only, each through `parseWholesalerDocument`, listed by `wholesalerList`. */
@OptIn(ExperimentalCoroutinesApi::class)
class WholesalersData(
    private val engine: RulebookEngine,
    listener: PlannedListener,
    session: Session,
    scope: CoroutineScope,
) {
    /** All wholesalers by name (`wholesalerList` with no search). */
    val list: Flow<ReadState<List<JsonObject>>> = listener.readRows(
        session.organizationId,
        flowOf(listOf(PlannedQuery.All("wholesalers"))),
    ) { engine.parseWholesalers(it) }
        .mapLatest { live ->
            when (live) {
                Live.RulesUnavailable -> ReadState.RulesUnavailable
                is Live.Rows -> engine.wholesalerList(live.items, "")?.let { live.ready(it).copy(unread = live.notRead(), missing = live.missingNotRead()) } ?: ReadState.RulesUnavailable
            }
        }
        .startedAgain(listener.retryAsks) { it == ReadState.RulesUnavailable }
        .distinctUntilChanged()
        .shareIn(scope, SharingStarted.WhileSubscribed(5_000), 1)

    /** The list searched for [query] (`wholesalerList`: name, trade, town or a contact), each with its town and address. */
    fun search(query: String): Flow<ReadState<WholesalerListed>> = list.mapLatest { state ->
        state.then { all ->
            val matches = if (query.isBlank()) all else engine.wholesalerList(all, query) ?: return@then null
            shown(matches)?.let { WholesalerListed(all, it) }
        }
    }.distinctUntilChanged()

    /** One wholesaler by id: Ready with null when it is not (or no longer) stored. */
    fun wholesaler(id: String): Flow<ReadState<JsonObject?>> = list.map { state ->
        when (state) {
            ReadState.Loading -> ReadState.Loading
            ReadState.RulesUnavailable -> ReadState.RulesUnavailable
            is ReadState.Ready -> ReadState.Ready(state.value.firstOrNull { it.text("id") == id }, state.fromCache, state.failedSources, missing = state.missing)
        }
    }.distinctUntilChanged()

    /** [wholesaler] with its town and address as shown. */
    fun shown(id: String): Flow<ReadState<WholesalerShown?>> = wholesaler(id).mapLatest { state ->
        when (state) {
            ReadState.Loading -> ReadState.Loading
            ReadState.RulesUnavailable -> ReadState.RulesUnavailable
            is ReadState.Ready -> {
                val row = state.value
                val shown = if (row == null) null else shown(listOf(row))?.single() ?: return@mapLatest ReadState.RulesUnavailable
                ReadState.Ready(shown, state.fromCache, state.failedSources, missing = state.missing)
            }
        }
    }.distinctUntilChanged()

    private suspend fun shown(rows: List<JsonObject>): List<WholesalerShown>? =
        engine.wholesalerPlaces(rows.map { it.text("address") })?.let { places -> rows.zip(places) { row, place -> WholesalerShown(row, place) } }
}

/**
 * The list as the server holds it, or null: still loading, this phone's copy, or a read that failed. Nothing is added to
 * a catalogue that did not load (RULEBOOK §28).
 */
fun <T> ReadState<List<T>>.fromServer(): List<T>? = (this as? ReadState.Ready)?.takeIf { !it.fromCache && it.failedSources == 0 }?.value

/** The ready value through [next] (null: no rulebook answer), with where it came from kept. */
internal inline fun <T, R : Any> ReadState<T>.then(next: (T) -> R?): ReadState<R> = when (this) {
    ReadState.Loading -> ReadState.Loading
    ReadState.RulesUnavailable -> ReadState.RulesUnavailable
    is ReadState.Ready -> next(value)?.let { ReadState.Ready(it, fromCache, failedSources, unread, missing) } ?: ReadState.RulesUnavailable
}
