package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.shareIn
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.deadlineCreatedAts
import us.projectplanner.android.rulebook.deadlineDayText
import us.projectplanner.android.rulebook.deadlineDisplays
import us.projectplanner.android.rulebook.deadlineMovedNotes
import us.projectplanner.android.rulebook.deadlineSummaryLine
import us.projectplanner.android.rulebook.deadlineTabCounts
import us.projectplanner.android.rulebook.deadlinesDocumentId
import us.projectplanner.android.rulebook.keyLabelList
import us.projectplanner.android.rulebook.liveCollection
import us.projectplanner.android.rulebook.parseDeadlineDocument
import us.projectplanner.android.rulebook.scopedDeadlines
import us.projectplanner.android.rulebook.text

/** One deadline with its rulebook answers. */
data class DeadlineRow(
    /** The item as `parseDeadlineDocument` read it. */
    val item: JsonObject,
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
     * The attached file's reference the document viewer may open (`openableStoredFileRefs`: the `safeExternalUrl` link,
     * or a Storage object `storedFileKind` knows), null when there is no `fileURL` or the rulebook refuses it. The
     * stored `fileURL` itself stays in [item] (for "Report a problem with this file", as iOS passes it).
     */
    val fileLink: String? = null,
)

/** A job's deadlines. */
sealed interface DeadlinesState {
    data object Loading : DeadlinesState
    data object RulesUnavailable : DeadlinesState
    data object NotFound : DeadlinesState

    data class Ready(
        val job: JsonObject,
        /** In the reader's order (by due day). */
        val rows: List<DeadlineRow>,
        /** `deadlineTabCounts`. */
        val counts: Map<String, Int>,
        /** `DEADLINE_TABS` and `DEADLINE_GROUPS`, in order. */
        val tabs: List<Pair<String, String>>,
        val groups: List<Pair<String, String>>,
        /** `deadlineSummaryLine`. */
        val summary: String,
        val fromCache: Boolean,
        val failedSources: Int,
    ) : DeadlinesState
}

/**
 * A job's Deadlines (RULEBOOK §23), read only. iOS: `ProjectDeadlinesView` / `DLDeadlinesScreen`. The document is the
 * one the rulebook names (`deadlinesDocumentId` under `settings`, the listen register's `deadlines` entry), read by
 * `parseDeadlineDocument`; every status, tab, count, group and word is `deadlineDisplay` / `deadlineTabCounts` /
 * `deadlineSummaryLine` / `deadlineDayText` / `deadlineMovedNote`.
 *
 * Who sees which deadline is `scopedDeadlines` (1.148.0, P21, known issue #17; iOS `DLStore.scopedItems`): an operative
 * only those assigned to them under any id they go by (`personIdSet` over the users roster), everyone else the whole
 * job's. The viewer is the session's users document with its id, so the level is this company's (as Add user passes
 * it). The tab counts, summary and groups are worked out on that list, as iOS feeds them. Each deadline's `createdAt` is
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
) {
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
    }.shareIn(scope, SharingStarted.WhileSubscribed(5_000), 1)

    val state: Flow<DeadlinesState> = combine(org.viewer, org.users, org.jobs, document, midnight) { viewer, users, jobs, doc, now -> Inputs(viewer, users, jobs, doc, now) }
        .mapLatest { build(it) }
        .distinctUntilChanged()
        .shareIn(scope, SharingStarted.WhileSubscribed(5_000), 1)

    private data class Inputs(val viewer: ViewerState, val users: Live?, val jobs: Live?, val doc: Pair<String, PlannedRows>?, val now: Long)

    private suspend fun build(input: Inputs): DeadlinesState {
        val (viewer, users, jobs, doc, now) = input
        val no = DeadlinesState.RulesUnavailable
        if (viewer is ViewerState.RulesUnavailable || users is Live.RulesUnavailable || jobs is Live.RulesUnavailable || doc == null) return no
        if (viewer !is ViewerState.Ready || users !is Live.Rows || jobs !is Live.Rows) return DeadlinesState.Loading
        val job = jobs.items.firstOrNull { it.text("id") == jobId && it.text("collection") == collection } ?: return DeadlinesState.NotFound
        val (documentId, rows) = doc
        val zone = session.timeZone
        val parsed = engine.parseDeadlineDocument(documentId, rows.documents.firstOrNull()?.data, jobId, zone) ?: return no
        val read = (parsed["items"] as? kotlinx.serialization.json.JsonArray)?.map { it as? JsonObject ?: return no } ?: return no
        val me = JsonObject(session.userDocument + ("id" to JsonPrimitive(session.uid)))
        val items = engine.scopedDeadlines(read, me, users.items) ?: return no
        val createdAts = engine.deadlineCreatedAts(items) ?: return no
        val displays = engine.deadlineDisplays(items, now, zone, createdAts) ?: return no
        val counts = engine.deadlineTabCounts(items, now, zone, createdAts) ?: return no
        val summary = engine.deadlineSummaryLine(items, now, zone, createdAts) ?: return no
        val moved = engine.deadlineMovedNotes(items, zone) ?: return no
        val tabs = engine.keyLabelList("DEADLINE_TABS") ?: return no
        val groups = engine.keyLabelList("DEADLINE_GROUPS") ?: return no
        // The attached files (iOS `DLDeadlineDetailScreen.attachmentCard`), checked as H&S documents are (RULEBOOK §24).
        val fileRefs = items.map { it.text("fileURL") }
        val safe = engine.safeExternalUrlsOfPresent(fileRefs) ?: return no
        val fileLinks = engine.openableStoredFileRefs(fileRefs, safe) ?: return no
        val deadlineRows = ArrayList<DeadlineRow>()
        for ((index, item) in items.withIndex()) {
            val display = displays[index]
            val due = item.text("dueDayKey")?.takeIf { it.isNotBlank() }?.let { engine.deadlineDayText(it, withYear = true) ?: return no } ?: ""
            val start = item.text("startDayKey")?.takeIf { it.isNotBlank() }?.let { engine.deadlineDayText(it, withYear = true) ?: return no } ?: ""
            deadlineRows += DeadlineRow(item, display, due, start, moved[index], fileLinks.getOrNull(index))
        }
        return DeadlinesState.Ready(
            job = job,
            rows = deadlineRows,
            counts = counts,
            tabs = tabs,
            groups = groups,
            summary = summary,
            fromCache = rows.fromCache || jobs.fromCache || users.fromCache,
            failedSources = rows.failedSources + jobs.failedSources + users.failedSources,
        )
    }
}
