package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.canCreateJob
import us.projectplanner.android.rulebook.defaultWorksListTab
import us.projectplanner.android.rulebook.hasMyWorksList
import us.projectplanner.android.rulebook.WorksCard
import us.projectplanner.android.rulebook.WorksListAnswerCache
import us.projectplanner.android.rulebook.jobManagerRoster
import us.projectplanner.android.rulebook.myWorksEmptyActionLabel
import us.projectplanner.android.rulebook.myWorksEmptyTitle
import us.projectplanner.android.rulebook.myWorksIds
import us.projectplanner.android.rulebook.myWorksPickerRows
import us.projectplanner.android.rulebook.myWorksList
import us.projectplanner.android.rulebook.myWorksPicksPath
import us.projectplanner.android.rulebook.myWorksTabLabel
import us.projectplanner.android.rulebook.parseMyWorksPicks
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.tidyUkPostcodesInTexts
import us.projectplanner.android.rulebook.visibleJobs
import us.projectplanner.android.rulebook.worksCards
import us.projectplanner.android.rulebook.WorksListUnmatchedWords
import us.projectplanner.android.rulebook.worksListMembership
import us.projectplanner.android.rulebook.worksListUnmatchedOperative
import us.projectplanner.android.rulebook.worksListUnmatchedWords
import us.projectplanner.android.rulebook.worksTabs

/** A Projects or Small works list. */
sealed interface WorksListState {
    /**
     * The viewer, the jobs or (for an operative) the bookings have not answered yet, or a job they name has not been read:
     * the list is unknown, not empty and not short. A list that was whole stays instead while one more job is read.
     */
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
         * `jobTypeDisplay`, `jobManagerDisplayName` (known issue #12), asked only for the cards whose inputs changed (#13).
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
        /** The jobs were not read and the phone holds none ([NotRead]): "no projects" and every count of 0 would be a guess. */
        val unread: NotRead? = null,
        /** The ⚙ My list picker's inputs; null without a My list or while the saved list is not known (Save waits). */
        val picker: MyWorksPicker? = null,
        /** `canCreateJob(viewer, kind)`: the header's "+" (iOS `canCreateProject` / `canCreateSmallWorks`, A40). */
        val canCreate: Boolean = false,
        /**
         * `worksListUnmatchedOperative` said yes (an operative with no `operatives` row of theirs, while the organisation
         * holds jobs of this kind): its words for the empty list (iOS `isUnmatchedOperativeWithJobs`, 1.137.0 P330).
         * Null: not unmatched.
         */
        val unmatched: WorksListUnmatchedWords? = null,
        /** Each card's `siteAddress` as shown (`tidyUkPostcodesInText`, iOS `displaySiteAddress`), by job id; none for a blank one. */
        val addresses: Map<String, String> = emptyMap(),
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
    /** [rows] has nothing in it because the jobs were not read (known issue 1410). */
    val unread: NotRead? = null,
)

/** The picker's chips, in iOS order (`MyWorksPickerFilter.chips`). */
val PICKER_TABS: List<String> = listOf("all", "active", "upcoming", "completed")

/**
 * The open organisation's Projects (`kind` = `projects`) or Small works (`smallWorks`) list (RULEBOOK §17, §21). iOS:
 * `WorksListScreenCache` through `CanonicalBusinessEngine.worksListMembership`, `visibleJobs`, `worksTabCounts`,
 * `myWorksList`. Kotlin decides nothing: which jobs, which tab, which status and the My list are the rulebook's, and so
 * is every card's ring, days chip, type chip and manager line (`worksCards`, RULEBOOK §21 1.122.0).
 *
 * The visibility context holds the organisation's tasks (the session's [OrganizationData.tasks]) and, for an operative, the jobs whose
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
    /** The organisation's tasks as `parseTaskDocument` read them: the session's one listener (known issue #18). */
    taskSource: Flow<Live?> = org.tasks,
    /**
     * The My list fields queued on this phone offline and not yet sent ([OwnAccountWriter.queuedMyWorksPicks]); shown
     * over the stored document until they are sent, as iOS shows a save Firestore holds on the phone.
     */
    queuedPicks: Flow<JsonObject?> = flowOf(null),
) {
    internal val tasks: Flow<Live?> = taskSource

    /** An operative's deadline jobs (`deadlineAssignedProjectIds`); none for anyone else, as iOS. */
    private val deadlineJobs: Flow<Live?> = operativeDeadlineJobIds(engine, listener, session, org.viewer, org.jobs)
        .shareIn(scope, SharingStarted.WhileSubscribed(5_000), 1)

    /**
     * The person's saved My lists (`myWorksPicksPath`), live, only for people with a My list (`hasMyWorksList`; iOS
     * listens to nothing otherwise). `fromCache` stays false once the server has answered, even if a later read fails
     * (iOS `confirmedByServer`). No My list: an empty answer. No rulebook answer: `Live.RulesUnavailable`.
     */
    private val picks: Flow<Live?> = org.viewer
        .mapLatestAgain(listener.retryAsks, { it == PicksNeed.NoAnswer }) { viewer ->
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
                    var path = engine.myWorksPicksPath(session.organizationId, session.uid)
                    while (path.isNullOrBlank()) {
                        emit(Live.RulesUnavailable)
                        if (!listener.awaitAsk()) return@flow
                        path = engine.myWorksPicksPath(session.organizationId, session.uid)
                    }
                    var served = false
                    val stored = listener.listenDocument(path).map { rows ->
                        if (!rows.fromCache) served = true
                        Live.Rows(rows.documents.map { it.data }, fromCache = !served, failedSources = rows.failedSources)
                    }
                    emitAll(combine(stored, queuedPicks) { live, queued -> live.withQueuedPicks(queued) })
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

    /**
     * The list's card and tab answers, kept by the exact arguments they were asked with, so a list update asks only for
     * the cards and tabs whose inputs changed (known issue #13; iOS `WorksListScreenCache`). It lives with this session's
     * list and starts empty for another organisation.
     */
    private val answers = WorksListAnswerCache()

    /** The last list's stored addresses with `tidyUkPostcodesInText`'s answer to each: an update asks for new ones only. */
    private var tidied: Map<String, String> = emptyMap()

    /** Each of [jobs]' address as shown, by job id; null without an answer. */
    private suspend fun addressesOf(jobs: List<JsonObject>): Map<String, String>? {
        val stored = jobs.mapNotNull { job ->
            val address = job.text("siteAddress")?.trim()?.ifEmpty { null } ?: return@mapNotNull null
            job.text("id").orEmpty() to address
        }.toMap()
        val wanted = stored.values.toSet()
        val unasked = wanted.filter { it !in tidied }
        val answered = engine.tidyUkPostcodesInTexts(unasked) ?: return null
        tidied = (tidied + unasked.zip(answered)).filterKeys { it in wanted }
        return stored.mapValues { tidied.getValue(it.value) }
    }

    /**
     * The last list with every job on it, and the viewer it was built for: it stays while one more job is read. Never for
     * a viewer who has changed since: they may see fewer jobs now.
     */
    private var whole: Pair<JsonObject, WorksListState.Ready>? = null

    /** The full archive is asked for once, and only for somebody whose bookings name their jobs. */
    private var historyAsked = false

    val list: Flow<WorksListState> = combine(
        listOf(org.viewer, org.jobs, org.managers, org.operatives, org.bookings, org.managerBookings, picks, tasks, deadlineJobs, rosterUsers, midnight, picksWaited, org.downloadStartUnanswered),
    ) { it.toList() }
        .mapLatestAgain(listener.retryAsks, { it == WorksListState.RulesUnavailable }) { build(it) }
        .distinctUntilChanged()
        .shareIn(scope, SharingStarted.WhileSubscribed(5_000), 1)

    private suspend fun build(values: List<Any?>): WorksListState {
        val viewer = values[0] as ViewerState
        val lists = values.subList(1, 10).map { it as Live? }
        val now = DailyOverviewInput.iso(values[10] as Long)
        val waited = values[11] as Boolean
        val downloadUnanswered = values[12] as Boolean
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
        val stands = whole?.takeIf { it.first == who }?.second
        // An operative's jobs are those of their bookings, and `visibleJobs` has no first day: a job they last worked on before
        // the download starts is theirs too, so every booking of theirs is read, as on the web. Until that download has started
        // the list is not whole. Staff list every job: nothing more is asked for them.
        if (jobs.window != null) {
            if (!historyAsked) {
                historyAsked = true
                org.needWholeBookingHistory()
            }
            if (listOf(jobs, bookings, managerBookings).any { it.window != DownloadStart.From(null) }) {
                return stands ?: if (downloadUnanswered) WorksListState.RulesUnavailable else WorksListState.Loading
            }
        }
        // An operative's jobs are read one document at a time: a list without some of them would say "All 1" and grow.
        if (jobs.moreToCome) return stands ?: WorksListState.Loading

        val context = JsonObject(mapOf(
            "managers" to JsonArray(managers.items),
            "operatives" to JsonArray(operatives.items),
            "bookings" to JsonArray(bookings.items),
            "managerSiteBookings" to JsonArray(managerBookings.items),
            "tasks" to JsonArray(taskRows.items),
            "deadlineJobIds" to JsonArray(deadlineJobIds),
        ))
        val members = engine.worksListMembership(jobs.everyJob, kind) ?: return WorksListState.RulesUnavailable
        val visible = engine.visibleJobs(members, who, context) ?: return WorksListState.RulesUnavailable
        answers.openOrganization(session.organizationId)
        val listTabs = engine.worksTabs(visible, now, zone, answers) ?: return WorksListState.RulesUnavailable
        val counts = listTabs.counts
        val tabs = listTabs.tabs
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
            engine.myWorksList(jobs.everyJob, parsed, who, context, kind) ?: return WorksListState.RulesUnavailable
        }
        val picker = parsed?.let {
            val pickerRows = engine.myWorksPickerRows(jobs.everyJob, it, who, context, kind) ?: return WorksListState.RulesUnavailable
            // iOS `MyWorksPickerFilter`: the sheet's chips count and filter its own rows (`worksTabCounts`, `worksInTab`).
            val pickerJobs = pickerRows.mapNotNull { row -> row["job"] as? JsonObject }
            val pickerTabs = engine.worksTabs(pickerJobs, now, zone, answers) ?: return WorksListState.RulesUnavailable
            val pickerCounts = pickerTabs.counts
            MyWorksPicker(
                rows = pickerRows,
                storedIds = engine.myWorksIds(it, jobs.everyJob, who, context, kind) ?: return WorksListState.RulesUnavailable,
                startsFromPrefill = picksDoc.fromCache && picksDoc.items.isEmpty(),
                counts = PICKER_TABS.associateWith { key ->
                    (pickerCounts[key] as? JsonPrimitive)?.content?.toDoubleOrNull()?.toInt() ?: return WorksListState.RulesUnavailable
                },
                tabIds = PICKER_TABS.filter { tab -> tab != "all" }.associateWith { tab ->
                    val inTab = pickerTabs.tabs[tab] ?: return WorksListState.RulesUnavailable
                    inTab.mapNotNull { job -> (job["id"] as? JsonPrimitive)?.content?.lowercase() }.toSet()
                },
                unread = jobs.copy(items = pickerJobs).notRead(),
            )
        }
        // Every card the list can show (the tabs are parts of `visible`; the My list may hold others), in one batch.
        val carded = (visible + mine.orEmpty()).distinctBy { (it["id"] as? JsonPrimitive)?.content.orEmpty() }
        val roster = jobManagerRoster(managers.items, users.items, session.organizationId)
        val cards = engine.worksCards(carded, now, zone, roster, answers)
            ?.let { list -> carded.map { (it["id"] as? JsonPrimitive)?.content.orEmpty() }.zip(list).toMap() }
            ?: return WorksListState.RulesUnavailable
        val addresses = addressesOf(carded) ?: return WorksListState.RulesUnavailable
        // No answer hides the "+" only; the list itself does not need it.
        val canCreate = engine.canCreateJob(who, kind) == true
        // RULEBOOK 1.137.0 (P330): an operative no `operatives` row matches, while jobs of this kind exist (every
        // document of the kind: `worksListMembership`'s count).
        val unmatched = when (engine.worksListUnmatchedOperative(who, operatives.items, members.size)) {
            null -> return WorksListState.RulesUnavailable
            true -> engine.worksListUnmatchedWords() ?: return WorksListState.RulesUnavailable
            false -> null
        }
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
            // Of this kind only: the other collection's jobs do not say that there are none here.
            unread = jobs.copy(items = members).notRead(),
            picker = picker,
            canCreate = canCreate,
            unmatched = unmatched,
            addresses = addresses,
        ).also { whole = who to it }
    }
}

/**
 * The stored My list document with the fields queued offline set over it, as Firestore's own set-merge puts them on
 * the phone's copy (a field the queue names replaces the stored one; the rest are kept). No queued fields: unchanged.
 * Plumbing only: which jobs the list holds is still `parseMyWorksPicks` and `myWorksList`'s answer.
 */
internal fun Live.Rows.withQueuedPicks(queued: JsonObject?): Live.Rows {
    if (queued.isNullOrEmpty()) return this
    val stored = items.firstOrNull() ?: JsonObject(emptyMap())
    return copy(items = listOf(JsonObject(stored + queued)))
}

private sealed interface PicksNeed {
    data object Waiting : PicksNeed
    data object NoAnswer : PicksNeed
    data class Of(val hasList: Boolean) : PicksNeed
}
