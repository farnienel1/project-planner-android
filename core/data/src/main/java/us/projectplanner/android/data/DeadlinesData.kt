package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.rulebook.DeadlineCopy
import us.projectplanner.android.rulebook.DeadlineDependants
import us.projectplanner.android.rulebook.DeadlineHistoryLine
import us.projectplanner.android.rulebook.DeadlineListChoices
import us.projectplanner.android.rulebook.DeadlineListWords
import us.projectplanner.android.rulebook.DeadlinePersonRow
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.deadlineCreatedAts
import us.projectplanner.android.rulebook.deadlineDayText
import us.projectplanner.android.rulebook.deadlineDependants
import us.projectplanner.android.rulebook.deadlineDisplays
import us.projectplanner.android.rulebook.deadlineHistoryLines
import us.projectplanner.android.rulebook.deadlineStatusLabels
import us.projectplanner.android.rulebook.deadlineList
import us.projectplanner.android.rulebook.deadlineListWords
import us.projectplanner.android.rulebook.deadlineMovedNotes
import us.projectplanner.android.rulebook.deadlinePeopleForJob
import us.projectplanner.android.rulebook.deadlineReopenLabel
import us.projectplanner.android.rulebook.deadlineShortDayText
import us.projectplanner.android.rulebook.deadlinesDocumentId
import us.projectplanner.android.rulebook.liveCollection
import us.projectplanner.android.rulebook.parseDeadlineItems
import us.projectplanner.android.rulebook.scopedDeadlines
import us.projectplanner.android.rulebook.staffTradeTypes
import us.projectplanner.android.rulebook.text

/** One deadline with its rulebook answers. */
data class DeadlineRow(
    /** The deadline as `parseDeadlineItem` read it, with the stored row it came from (what a change is made on). */
    val copy: DeadlineCopy,
    /** `deadlineDisplay`: status, label, tone, group, tabs, due text, pill, progress, pace. */
    val display: JsonObject,
    /** `deadlineDayText(dueDayKey, withYear = true)`; empty with no due day. */
    val dueDay: String,
    /** `deadlineDayText(startDayKey, withYear = true)`; empty with no start day. */
    val startDay: String,
    /**
     * `deadlineMovedNote(originalDueMs, dueMs, timeZone)`: "Moved 1 day from 27 Nov"; empty when it never moved (iOS
     * `DLDeadline.movedNote`). Both from the reader (`parseDeadlineItem`), never parsed here.
     */
    val movedNote: String,
    /**
     * The attached file's reference the document viewer may open (`openableStoredFileRefs`: a link, or a
     * reference that is read through Storage), null when there is no `fileURL` or the rulebook refuses it. The
     * stored `fileURL` itself stays in [item] (for "Report a problem with this file", as iOS passes it).
     */
    val fileLink: String? = null,
    /** `deadlineHistoryLines`: what happened to it, newest first as stored. */
    val history: List<DeadlineHistoryLine> = emptyList(),
    /** `deadlineDependants` over every deadline of the job, as the iPhone's store. */
    val dependants: DeadlineDependants = DeadlineDependants(),
    /** What this deadline itself waits on and what waits on it, of every deadline of the job ([deadlineLinks]). */
    val links: DeadlineLinks = DeadlineLinks(),
    /** `deadlineStatusLabel`: the stored status in words, for the badge on its page (never the worked-out one in [display]). */
    val storedStatusLabel: String = "",
) {
    val item: JsonObject get() = copy.item
}

/** A line under "Knock-on effects": another deadline of the job (iOS `DLDependencyRow`). */
data class DeadlineLink(
    val id: String,
    val title: String,
    /** `deadlineDisplay`'s `dueText`: "Due in 3 days", "No due date". */
    val dueText: String,
    /** `deadlineShortDayText` of the day it is due: "27 Nov". Null when it has none. */
    val dueDay: String? = null,
    /** This person sees that deadline on this job (`scopedDeadlines`), so the line opens it. */
    val opens: Boolean = false,
)

/** The deadlines a deadline waits on itself ([before]: "Must finish first") and the ones that wait on it ([after]). */
data class DeadlineLinks(val before: List<DeadlineLink> = emptyList(), val after: List<DeadlineLink> = emptyList())

/**
 * For each of [items], the ones this person sees, the deadlines among [every] (the whole job's, in its order) that it waits on
 * (iOS `DLStore.predecessors(of:)`, web `predecessors`) and that wait on it (`dependents(of:)`). Both are `deadlineDependants`
 * (RULEBOOK §23, P634): [dependants] is its answer for each of [items]; what a deadline waits on is the rule over that one
 * deadline, asked for each of the others: it has a row exactly where this one waits on that one. Null: no answer.
 */
internal suspend fun deadlineLinks(engine: RulebookEngine, items: List<JsonObject>, dependants: List<DeadlineDependants>, every: List<JsonObject>, nowMs: Long, timeZone: String): List<DeadlineLinks>? {
    val seen = items.map { it.text("id") }.toSet()
    suspend fun links(deadlines: List<JsonObject>): List<DeadlineLink>? {
        if (deadlines.isEmpty()) return emptyList()
        val displays = engine.deadlineDisplays(deadlines, nowMs, timeZone, engine.deadlineCreatedAts(deadlines) ?: return null) ?: return null
        return deadlines.mapIndexed { index, deadline ->
            val day = deadline.text("dueDayKey")?.takeIf { it.isNotBlank() }?.let { engine.deadlineShortDayText(it) ?: return null }
            DeadlineLink(deadline.text("id").orEmpty(), deadline.text("title").orEmpty(), displays[index].text("dueText").orEmpty(), day, opens = deadline.text("id") in seen)
        }
    }
    return items.mapIndexed { index, item ->
        // It waits on nothing (every deadline made in the apps today): nothing to ask.
        val before: List<JsonObject> = if ((item["dependsOn"] as? JsonArray).isNullOrEmpty()) emptyList() else {
            val waits = engine.deadlineDependants(listOf(item), every.map { it.text("id").orEmpty() }, timeZone) ?: return null
            every.filterIndexed { other, _ -> waits[other].rows.isNotEmpty() }
        }
        DeadlineLinks(links(before) ?: return null, links(every.filter { it.text("id") in dependants[index].ids }) ?: return null)
    }
}

/** A job's deadlines. */
sealed interface DeadlinesState {
    data object Loading : DeadlinesState
    data object RulesUnavailable : DeadlinesState
    data object NotFound : DeadlinesState

    data class Ready(
        val job: JsonObject,
        /** The deadlines this person sees (`scopedDeadlines`), in the order they are stored; `deadlineList` puts them in order. */
        val rows: List<DeadlineRow>,
        /** Every users document of the organisation, for `deadlineList` (one person filed under two ids is one choice). */
        val roster: List<JsonObject>,
        /** The moment the list is worked out at: the organisation's day it was read on. */
        val nowMs: Long,
        /** `DEADLINE_LIST_COPY`, `DEADLINE_GROUPINGS`, `DEADLINE_SORTS`, `DEADLINE_NO_FILTERS`. */
        val words: DeadlineListWords,
        /** `DEADLINE_REOPEN_LABEL`. */
        val reopenLabel: String,
        /** `canManageDeadlines`: this person may add and change deadlines. */
        val canManage: Boolean,
        val fromCache: Boolean,
        val failedSources: Int,
        /** Every deadline of the job as `parseDeadlineItem` read it, also those this person does not see: only for [reminderLines]. */
        val everyItem: List<JsonObject> = emptyList(),
        /** The job's deadlines were not read ([NotRead]): "No deadlines yet" and "0 of 0 complete" would be a guess. */
        val unread: NotRead? = null,
    ) : DeadlinesState
}

/** What a job's Deadlines page reads ([DeadlinesData]). */
interface DeadlinesPage {
    val state: Flow<DeadlinesState>
    fun reminderLines(jobName: (JsonObject) -> String): Flow<DeadlineReminderJob>
    suspend fun list(state: DeadlinesState.Ready, choices: DeadlineListChoices): JsonObject?
}

/**
 * What the job's reminder lines are made from. Only what the server has: null while the lists load, are this phone's own copy,
 * or could not be read. Every deadline of the job, whoever is looking.
 */
internal fun deadlineReminderJob(state: DeadlinesState, operatives: Live?, jobName: (JsonObject) -> String): DeadlineReminderJob? {
    if (state !is DeadlinesState.Ready || state.fromCache || state.failedSources > 0) return null
    val catalogue = (operatives as? Live.Rows)?.takeIf { it.serverAnswered && it.failedSources == 0 }?.items ?: return null
    return DeadlineReminderJob(jobName(state.job), state.everyItem, state.roster, catalogue)
}

/** What the New / Edit form offers: the trades and the people who can be put on a deadline. */
data class DeadlineFormChoices(val trades: List<String>, val people: List<DeadlinePerson>)

/**
 * A job's Deadlines (RULEBOOK §23). iOS: `ProjectDeadlinesView` / `DLDeadlinesScreen`. The document is the one the
 * rulebook names (`deadlinesDocumentId` under `settings`, the listen register's `deadlines` entry). Each row of its `items`
 * is read by `parseDeadlineItem` in stored order and never sorted here; [list] is `deadlineList` (1.164.0): the tabs,
 * summary, filters, sections, order, cards, timeline and empty words. A deadline with no due date stays without one.
 *
 * Who sees which deadline is `scopedDeadlines` (1.148.0, P21, known issue #17; iOS `DLStore.scopedItems`): an operative
 * only those assigned to them under any id they go by (`personIdSet` over the users roster), everyone else the whole
 * job's. The viewer is the session's users document with its id, so the level is this company's (as Add user passes
 * it). The detail page's words are `deadlineDisplay` / `deadlineDayText` / `deadlineMovedNote`, with `createdAt` from
 * `deadlineCreatedAt(history)` (P26, iOS `DLModels.createdAt`). Nothing is listed until the roster has loaded.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DeadlinesData(
    private val engine: RulebookEngine,
    private val org: OrganizationData,
    private val listener: PlannedListener,
    private val session: Session,
    private val jobId: String,
    private val collection: String,
    scope: CoroutineScope,
    nowMs: () -> Long = System::currentTimeMillis,
    /** How long opening the form waits for the lists its people come from; then it says so, with Try again. */
    private val listsWaitMs: Long = 8_000L,
) : DeadlinesPage {
    private val midnight: Flow<Long> = organizationMidnights(engine, session.timeZone, nowMs)
        .shareIn(scope, SharingStarted.WhileSubscribed(5_000), 1)

    /** The job's deadlines document, live, as `{ documentId, rows }`. Null id: the rulebook had no answer. */
    private val document: Flow<Pair<String, PlannedRows>?> = flow {
        val register = engine.liveCollection("deadlines")?.text("path")
        val id = engine.deadlinesDocumentId(jobId, collection == "smallWorks")
        if (register == null || !register.startsWith("organizations/{orgId}/settings/") || id.isNullOrBlank()) {
            emit(null)
            return@flow
        }
        emitAll(listener.listenDocument("organizations/${session.organizationId}/settings/$id").distinctUntilChanged().mapLatest { id to it })
    }.startedAgain(listener.retryAsks) { it == null }.shareIn(scope, SharingStarted.WhileSubscribed(5_000), 1)

    override val state: Flow<DeadlinesState> = combine(org.viewer, org.users, org.jobs, document, midnight) { viewer, users, jobs, doc, now -> Inputs(viewer, users, jobs, doc, now) }
        .mapLatest { build(it) }
        .startedAgain(org.asked) { it == DeadlinesState.RulesUnavailable }
        .distinctUntilChanged()
        .shareIn(scope, SharingStarted.WhileSubscribed(5_000), 1)

    private data class Inputs(val viewer: ViewerState, val users: Live?, val jobs: Live?, val doc: Pair<String, PlannedRows>?, val now: Long)

    private suspend fun build(input: Inputs): DeadlinesState {
        val (viewer, users, jobs, doc, now) = input
        val no = DeadlinesState.RulesUnavailable
        if (viewer is ViewerState.RulesUnavailable || users is Live.RulesUnavailable || jobs is Live.RulesUnavailable || doc == null) return no
        if (viewer !is ViewerState.Ready || users !is Live.Rows || jobs !is Live.Rows) return DeadlinesState.Loading
        val job = jobs.jobsOfKind(collection).firstOrNull { it.text("id") == jobId }
            ?: return if (jobs.moreToCome) DeadlinesState.Loading else DeadlinesState.NotFound
        val rows = doc.second
        val zone = session.timeZone
        val stored = rows.documents.firstOrNull()?.data?.get("items") as? JsonArray ?: JsonArray(emptyList())
        val read = engine.parseDeadlineItems(stored, jobId, zone) ?: return no
        val seen = engine.scopedDeadlines(read.map { it.item }, signedInPerson(session), users.items) ?: return no
        val copies = seen.map { item -> read.firstOrNull { it.item == item } ?: return no }
        val items = copies.map { it.item }
        val createdAts = engine.deadlineCreatedAts(items) ?: return no
        val displays = engine.deadlineDisplays(items, now, zone, createdAts) ?: return no
        val moved = engine.deadlineMovedNotes(items, zone) ?: return no
        val words = engine.deadlineListWords() ?: return no
        val reopen = engine.deadlineReopenLabel() ?: return no
        val canManage = mayManageDeadlines(engine, session) ?: return no
        // The attached files (iOS `DLDeadlineDetailScreen.attachmentCard`), checked as H&S documents are (RULEBOOK §24).
        val fileRefs = items.map { it.text("fileURL") }
        val fileLinks = engine.openableStoredFileRefs(fileRefs) ?: return no
        val histories = engine.deadlineHistoryLines(items, zone) ?: return no
        val statuses = engine.deadlineStatusLabels(items) ?: return no
        val dependants = engine.deadlineDependants(read.map { it.item }, items.map { it.text("id").orEmpty() }, zone) ?: return no
        val links = deadlineLinks(engine, items, dependants, read.map { it.item }, now, zone) ?: return no
        val deadlineRows = ArrayList<DeadlineRow>()
        for ((index, item) in items.withIndex()) {
            val display = displays[index]
            val due = item.text("dueDayKey")?.takeIf { it.isNotBlank() }?.let { engine.deadlineDayText(it, withYear = true) ?: return no } ?: ""
            val start = item.text("startDayKey")?.takeIf { it.isNotBlank() }?.let { engine.deadlineDayText(it, withYear = true) ?: return no } ?: ""
            deadlineRows += DeadlineRow(copies[index], display, due, start, moved[index], fileLinks.getOrNull(index), histories[index], dependants[index], links[index], statuses[index])
        }
        return DeadlinesState.Ready(
            job = job,
            rows = deadlineRows,
            roster = users.items,
            nowMs = now,
            words = words,
            reopenLabel = reopen,
            canManage = canManage,
            fromCache = rows.fromCache || jobs.fromCache || users.fromCache,
            failedSources = rows.failedSources + jobs.failedSources + users.failedSources,
            everyItem = read.map { it.item },
            unread = rows.notRead(),
        )
    }

    /** What the job's reminder lines are made from ([DeadlineReminderRows]), when it opens and after each change. */
    override fun reminderLines(jobName: (JsonObject) -> String): Flow<DeadlineReminderJob> =
        combine(state, org.operatives) { state, operatives -> deadlineReminderJob(state, operatives, jobName) }.filterNotNull().distinctUntilChanged()

    /** `deadlineList` for [state] with the person's [choices]. Null: no answer. */
    override suspend fun list(state: DeadlinesState.Ready, choices: DeadlineListChoices): JsonObject? = engine.deadlineList(
        items = state.rows.map { it.item },
        choices = choices,
        canManage = state.canManage,
        contextKind = deadlineContextKind(collection == "smallWorks"),
        roster = state.roster,
        nowMs = state.nowMs,
        timeZone = session.timeZone,
    )

    /**
     * What the form offers. Trades as the iPhone: "General", then the rulebook's trades (`STAFF_TRADE_TYPES`; the rulebook has no
     * list for a deadline yet, web proposal P633). People: `deadlinePeopleForJob` (1.181.0, P631, P632), those on this job first,
     * over what the phone holds of the company's bookings, as the iPhone. Null: no answer, or one of its lists has not come or
     * could not be read, which must never read as "nobody on this job".
     */
    suspend fun formChoices(state: DeadlinesState.Ready): DeadlineFormChoices? {
        val trades = engine.staffTradeTypes() ?: return null
        val people = jobPeople(state.roster) ?: return null
        return DeadlineFormChoices(
            trades = (listOf(GENERAL_TRADE) + trades.map { it.label }).distinct(),
            people = people.map { DeadlinePerson(it.id, it.name, it.subtitle, it.isLive) },
        )
    }

    private suspend fun jobPeople(users: List<JsonObject>): List<DeadlinePersonRow>? = coroutineScope {
        // Read beside the lists. No answer in time is a read that failed: null.
        val claimed = async { withTimeoutOrNull(listsWaitMs) { claimedEmailsOnce(listener, session.organizationId) } }
        val lists = withTimeoutOrNull(listsWaitMs) {
            combine(listOf<Flow<Live?>>(org.operatives, org.managers, org.bookings, org.managerBookings, org.tasks)) { it.toList() }
                .first { all -> all.any { it.cannotTell() } || all.all { it is Live.Rows && it.serverAnswered } }
        }
        if (lists == null || lists.any { it.cannotTell() }) {
            claimed.cancel()
            return@coroutineScope null
        }
        val (operatives, managers, bookings, managerBookings, tasks) = lists.map { (it as Live.Rows).items }
        engine.deadlinePeopleForJob(jobId, users, claimed.await(), operatives, managers, bookings, managerBookings, tasks)
    }

    /** No answer from the rules, or a list the server did not give: it cannot say who is not on the job. */
    private fun Live?.cannotTell(): Boolean = this is Live.RulesUnavailable || this is Live.Rows && failedSources > 0

    companion object {
        /** The trade a new deadline opens with, first in the iPhone's and the website's list. */
        const val GENERAL_TRADE = "General"
    }
}
