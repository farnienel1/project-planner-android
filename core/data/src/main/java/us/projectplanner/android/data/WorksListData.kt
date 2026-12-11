package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.shareIn
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.defaultWorksListTab
import us.projectplanner.android.rulebook.hasMyWorksList
import us.projectplanner.android.rulebook.WorksCard
import us.projectplanner.android.rulebook.jobManagerRoster
import us.projectplanner.android.rulebook.myWorksEmptyActionLabel
import us.projectplanner.android.rulebook.myWorksEmptyTitle
import us.projectplanner.android.rulebook.myWorksIds
import us.projectplanner.android.rulebook.myWorksPickerRows
import us.projectplanner.android.rulebook.myWorksList
import us.projectplanner.android.rulebook.myWorksPicksPath
import us.projectplanner.android.rulebook.myWorksTabLabel
import us.projectplanner.android.rulebook.parseMyWorksPicks
import us.projectplanner.android.rulebook.visibleJobs
import us.projectplanner.android.rulebook.worksInTab
import us.projectplanner.android.rulebook.worksCards
import us.projectplanner.android.rulebook.worksListMembership
import us.projectplanner.android.rulebook.worksTabCounts

/** A Projects or Small works list. */
sealed interface WorksListState {
    /** The viewer, the jobs or (for an operative) the bookings have not answered yet: the list is unknown, not empty. */
    data object Loading : WorksListState

    /** The engine had no answer: "Couldn't load the rules — try again". */
    data object RulesUnavailable : WorksListState

    data class Ready(
        /** `visibleJobs(worksListMembership(jobs, kind))`: every job this person sees, before any tab. */
        val visible: List<JsonObject>,
        /** `worksInTab` for `active`, `upcoming` and `completed` (`all` is [visible]). */
        val tabs: Map<String, List<JsonObject>>,
        /** `worksTabCounts`. */
        val counts: Map<String, Int>,
        /** Each visible job's `jobWorkStatus`, by id. */
        val statuses: Map<String, String>,
        /**
         * Each visible (and My list) job's card, by id: `jobWorkStatus`, `worksCardProgress`, `worksCardDeadline`,
         * `jobTypeDisplay`, `jobManagerDisplayName` (known issue #12), asked in one batch per list update.
         */
        val cards: Map<String, WorksCard>,
        /** `defaultWorksListTab`: `mine` when the person has My Projects / My Small works, else `active`. */
        val defaultTab: String,
        /** `hasMyWorksList`. */
        val hasMine: Boolean,
        /** `myWorksList`; null while the saved list has not come from the server (never shown as empty then). */
        val mine: List<JsonObject>?,
        val myTabLabel: String,
        val myEmptyTitle: String,
        /** `myWorksEmptyActionLabel`: the empty My list's button, which opens the ⚙ picker. */
        val myEmptyAction: String = "",
        /** `taskViewerRole`'s operative mode, as the viewer carries it: operatives don't see clients and managers. */
        val operativeMode: Boolean,
        val fromCache: Boolean,
        val failedSources: Int,
        /** The ⚙ My list picker's inputs; null without a My list or while the saved list is not known (Save waits). */
        val picker: MyWorksPicker? = null,
    ) : WorksListState
}

/**
 * What the ⚙ My list picker starts from (A38, RULEBOOK §21; iOS `MyWorksPickerSheet`'s `rows`, `storedIds`,
 * `startsFromPrefill`). All rulebook answers.
 */
data class MyWorksPicker(
    /** `myWorksPickerRows`: every job of the kind the person sees, `{ job, picked }`, in order. */
    val rows: List<JsonObject>,
    /** `myWorksIds`: the whole stored list (hidden and deleted jobs' ids kept), or the pre-fill when never saved. */
    val storedIds: List<String>,
    /** Known only because the wait for the server ran out: the ticks start from the pre-fill (iOS `prefillMessage`). */
    val startsFromPrefill: Boolean,
    /** `worksTabCounts` of the picker's jobs: `all`, `active`, `upcoming`, `completed` (the sheet's chips). */
    val counts: Map<String, Int> = emptyMap(),
    /**
     * `worksInTab` of the picker's jobs for `active`, `upcoming` and `completed`: their ids, lower-cased as iOS
     * `MyWorksPickerFilter.tabMembership` keeps them. `all` keeps every row.
     */
    val tabIds: Map<String, Set<String>> = emptyMap(),
)

/** The picker's chips, in iOS order (`MyWorksPickerFilter.chips`). */
val PICKER_TABS: List<String> = listOf("all", "active", "upcoming", "completed")

/**
 * The open organisation's Projects (`kind` = `projects`) or Small works (`smallWorks`) list (RULEBOOK §17, §21). iOS:
 * `WorksListScreenCache` through `CanonicalBusinessEngine.worksListMembership`, `visibleJobs`, `worksTabCounts`,
 * `myWorksList`. Kotlin decides nothing: which jobs, which tab, which status and the My list are the rulebook's, and so
 * is every card's ring, days chip, type chip and manager line (`worksCards`, RULEBOOK §21 1.122.0).
 *
 * The visibility context holds the organisation's tasks (`organizationTasks`) and, for an operative, the jobs whose
 * deadlines name them (`operativeDeadlineJobIds`), as iOS `WorksListContextBuilder` passes them (known issue #11).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class WorksListData(
    private val engine: RulebookEngine,
    private val org: OrganizationData,
    listener: PlannedListener,
    private val session: Session,
    private val kind: String,
    scope: CoroutineScope,
    nowMs: () -> Long = System::currentTimeMillis,
    /** How long the My list waits for the server before showing the pre-fill (iOS `serverWaitSeconds`). */
    picksWaitMs: Long = 5_000,
    /** The organisation's tasks as `parseTaskDocument` read them (a screen that already listens passes its own). */
    taskSource: Flow<Live?> = organizationTasks(engine, listener, session, org.parity),
) {
    private val tasks: Flow<Live?> = taskSource.shareIn(scope, SharingStarted.WhileSubscribed(5_000), 1)

    /** An operative's deadline jobs (`deadlineAssignedProjectIds`); none for anyone else, as iOS. */
    private val deadlineJobs: Flow<Live?> = operativeDeadlineJobIds(engine, listener, session, org.viewer, org.jobs)
        .shareIn(scope, SharingStarted.WhileSubscribed(5_000), 1)

    /**
     * The person's saved My lists (`myWorksPicksPath`), live, only for people with a My list (`hasMyWorksList`; iOS
     * listens to nothing otherwise). `fromCache` stays false once the server has answered, even if a later read fails
     * (iOS `confirmedByServer`). No My list: an empty answer. No rulebook answer: `Live.RulesUnavailable`.
     */
    private val picks: Flow<Live?> = org.viewer
        .mapLatest { viewer ->
            when (viewer) {
                is ViewerState.Ready -> engine.hasMyWorksList(viewer.viewer.viewer)?.let { PicksNeed.Of(it) } ?: PicksNeed.NoAnswer
                ViewerState.RulesUnavailable -> PicksNeed.NoAnswer
                ViewerState.Loading -> PicksNeed.Waiting
            }
        }
        .distinctUntilChanged()
        .flatMapLatest { need ->
            when (need) {
                PicksNeed.Waiting -> flowOf(null)
                PicksNeed.NoAnswer -> flowOf(Live.RulesUnavailable)
                is PicksNeed.Of -> if (!need.hasList) flowOf(Live.Rows(emptyList(), fromCache = false, failedSources = 0)) else flow {
                    val path = engine.myWorksPicksPath(session.organizationId, session.uid)
                    if (path.isNullOrBlank()) {
                        emit(Live.RulesUnavailable)
                        return@flow
                    }
                    var served = false
                    listener.listenDocument(path).collect { rows ->
                        if (!rows.fromCache) served = true
                        emit(Live.Rows(rows.documents.map { it.data }, fromCache = !served, failedSources = rows.failedSources))
                    }
                }
            }
        }
        .distinctUntilChanged()
        .shareIn(scope, SharingStarted.WhileSubscribed(5_000), 1)

    /** False, then true after [picksWaitMs]: the My list then shows the rulebook's pre-fill (iOS `serverWaitSeconds` = 5). */
    private val picksWaited: Flow<Boolean> = flow {
        emit(false)
        delay(picksWaitMs)
        emit(true)
    }.shareIn(scope, SharingStarted.WhileSubscribed(5_000), 1)

    private val midnight: Flow<Long> = organizationMidnights(engine, session.timeZone, nowMs)
        .shareIn(scope, SharingStarted.WhileSubscribed(5_000), 1)

    /**
     * The roster's people exactly as the manager names read them (`roster.users` is these rows, whole): a new list only
     * when that JSON or its server state changes. [OrganizationData.users] already drops re-reads that parse the same.
     */
    private val rosterUsers: Flow<Live?> = org.users.distinctUntilChanged()

    /** The last list's cards and the inputs they were asked with (jobs, now, roster), reused while those are equal. */
    @Volatile private var cardsCache: Pair<Triple<List<JsonObject>, String, JsonObject>, Map<String, WorksCard>>? = null

    /** `worksCards` for [jobs] by id, asked again only when the jobs, the moment or the roster JSON changed. */
    private suspend fun cardsFor(jobs: List<JsonObject>, now: String, zone: String, roster: JsonObject): Map<String, WorksCard>? {
        val key = Triple(jobs, now, roster)
        cardsCache?.takeIf { it.first == key }?.let { return it.second }
        val list = engine.worksCards(jobs, now, zone, roster) ?: return null
        val cards = jobs.map { (it["id"] as? JsonPrimitive)?.content.orEmpty() }.zip(list).toMap()
        cardsCache = key to cards
        return cards
    }

    val list: Flow<WorksListState> = combine(
        listOf(org.viewer, org.jobs, org.managers, org.operatives, org.bookings, org.managerBookings, picks, tasks, deadlineJobs, rosterUsers, midnight, picksWaited),
    ) { it.toList() }
        .mapLatest { build(it) }
        .distinctUntilChanged()
        .shareIn(scope, SharingStarted.WhileSubscribed(5_000), 1)

    private suspend fun build(values: List<Any?>): WorksListState {
        val viewer = values[0] as ViewerState
        val lists = values.subList(1, 10).map { it as Live? }
        val now = DailyOverviewInput.iso(values[10] as Long)
        val waited = values[11] as Boolean
        if (viewer is ViewerState.RulesUnavailable || lists.any { it is Live.RulesUnavailable }) return WorksListState.RulesUnavailable
        if (viewer !is ViewerState.Ready || lists.any { it == null }) return WorksListState.Loading
        val rows = lists.map { it as Live.Rows }
        val (jobs, managers, operatives, bookings, managerBookings) = rows
        val picksDoc = rows[5]
        val taskRows = rows[6]
        val deadlineJobIds = rows[7].items.mapNotNull { it["id"] }
        val users = rows[8]
        val who = viewer.viewer.viewer
        val zone = session.timeZone

        val context = JsonObject(mapOf(
            "managers" to JsonArray(managers.items),
            "operatives" to JsonArray(operatives.items),
            "bookings" to JsonArray(bookings.items),
            "managerSiteBookings" to JsonArray(managerBookings.items),
            "tasks" to JsonArray(taskRows.items),
            "deadlineJobIds" to JsonArray(deadlineJobIds),
        ))
        val members = engine.worksListMembership(jobs.items, kind) ?: return WorksListState.RulesUnavailable
        val visible = engine.visibleJobs(members, who, context) ?: return WorksListState.RulesUnavailable
        val counts = engine.worksTabCounts(visible, now, zone) ?: return WorksListState.RulesUnavailable
        val tabs = listOf("active", "upcoming", "completed").associateWith { tab ->
            engine.worksInTab(visible, tab, now, zone) ?: return WorksListState.RulesUnavailable
        }
        val defaultTab = engine.defaultWorksListTab(who) ?: return WorksListState.RulesUnavailable
        val hasMine = engine.hasMyWorksList(who) ?: return WorksListState.RulesUnavailable
        val label = engine.myWorksTabLabel(kind) ?: return WorksListState.RulesUnavailable
        val empty = engine.myWorksEmptyTitle(kind) ?: return WorksListState.RulesUnavailable
        val emptyAction = engine.myWorksEmptyActionLabel(kind) ?: return WorksListState.RulesUnavailable
        // Known once the server answered, a cached copy exists, or five seconds passed (iOS `pickerReady`): then a
        // missing document is "never saved" and the rulebook's pre-fill shows. Before that: unknown, never empty.
        val picksKnown = !picksDoc.fromCache || picksDoc.items.isNotEmpty() || waited
        val parsed = if (hasMine && picksKnown) {
            engine.parseMyWorksPicks(picksDoc.items.firstOrNull()) ?: return WorksListState.RulesUnavailable
        } else null
        val mine = if (!hasMine) emptyList() else if (parsed == null) null else {
            engine.myWorksList(jobs.items, parsed, who, context, kind) ?: return WorksListState.RulesUnavailable
        }
        val picker = parsed?.let {
            val pickerRows = engine.myWorksPickerRows(jobs.items, it, who, context, kind) ?: return WorksListState.RulesUnavailable
            // iOS `MyWorksPickerFilter`: the sheet's chips count and filter its own rows (`worksTabCounts`, `worksInTab`).
            val pickerJobs = pickerRows.mapNotNull { row -> row["job"] as? JsonObject }
            val pickerCounts = engine.worksTabCounts(pickerJobs, now, zone) ?: return WorksListState.RulesUnavailable
            MyWorksPicker(
                rows = pickerRows,
                storedIds = engine.myWorksIds(it, jobs.items, who, context, kind) ?: return WorksListState.RulesUnavailable,
                startsFromPrefill = picksDoc.fromCache && picksDoc.items.isEmpty(),
                counts = PICKER_TABS.associateWith { key ->
                    (pickerCounts[key] as? JsonPrimitive)?.content?.toDoubleOrNull()?.toInt() ?: return WorksListState.RulesUnavailable
                },
                tabIds = PICKER_TABS.filter { tab -> tab != "all" }.associateWith { tab ->
                    val inTab = engine.worksInTab(pickerJobs, tab, now, zone) ?: return WorksListState.RulesUnavailable
                    inTab.mapNotNull { job -> (job["id"] as? JsonPrimitive)?.content?.lowercase() }.toSet()
                },
            )
        }
        // Every card the list can show (the tabs are parts of `visible`; the My list may hold others), in one batch.
        val carded = (visible + mine.orEmpty()).distinctBy { (it["id"] as? JsonPrimitive)?.content.orEmpty() }
        val roster = jobManagerRoster(managers.items, users.items, session.organizationId)
        val cards = cardsFor(carded, now, zone, roster) ?: return WorksListState.RulesUnavailable
        val role = who["role"] as? JsonObject
        val operativeMode = (role?.get("isOperativeMode") as? JsonPrimitive)?.takeUnless { it.isString }?.content == "true"
        return WorksListState.Ready(
            visible = visible,
            tabs = tabs,
            counts = listOf("all", "active", "upcoming", "completed").associateWith { key ->
                (counts[key] as? JsonPrimitive)?.content?.toDoubleOrNull()?.toInt() ?: return WorksListState.RulesUnavailable
            },
            statuses = visible.associate { job ->
                val id = (job["id"] as? JsonPrimitive)?.content.orEmpty()
                id to (cards[id]?.status ?: return WorksListState.RulesUnavailable)
            },
            cards = cards,
            defaultTab = defaultTab,
            hasMine = hasMine,
            mine = mine,
            myTabLabel = label,
            myEmptyTitle = empty,
            myEmptyAction = emptyAction,
            operativeMode = operativeMode,
            fromCache = rows.any { it.fromCache },
            failedSources = rows.sumOf { it.failedSources },
            picker = picker,
        )
    }
}

private sealed interface PicksNeed {
    data object Waiting : PicksNeed
    data object NoAnswer : PicksNeed
    data class Of(val hasList: Boolean) : PicksNeed
}
