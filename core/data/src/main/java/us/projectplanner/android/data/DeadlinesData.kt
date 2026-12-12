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
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.deadlineDayText
import us.projectplanner.android.rulebook.deadlineDisplays
import us.projectplanner.android.rulebook.deadlineMovedNotes
import us.projectplanner.android.rulebook.deadlineSummaryLine
import us.projectplanner.android.rulebook.deadlineTabCounts
import us.projectplanner.android.rulebook.deadlinesDocumentId
import us.projectplanner.android.rulebook.keyLabelList
import us.projectplanner.android.rulebook.liveCollection
import us.projectplanner.android.rulebook.parseDeadlineDocument
import us.projectplanner.android.rulebook.safeExternalUrls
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
    /** An operative's deadlines: iOS filters them in Swift and the rulebook has no rule yet (known issue). */
    data object NotForOperativesYet : DeadlinesState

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
 * People in operative mode get "Couldn't load the rules": iOS shows them only the deadlines assigned to them, and it
 * picks those in Swift (`DLStore.scopedItems`); the rulebook has no rule for it yet (proposal). Showing every deadline
 * would show them more than iOS does.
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

    val state: Flow<DeadlinesState> = combine(org.viewer, org.jobs, document, midnight) { viewer, jobs, doc, now -> Inputs(viewer, jobs, doc, now) }
        .mapLatest { build(it) }
        .distinctUntilChanged()
        .shareIn(scope, SharingStarted.WhileSubscribed(5_000), 1)

    private data class Inputs(val viewer: ViewerState, val jobs: Live?, val doc: Pair<String, PlannedRows>?, val now: Long)

    private suspend fun build(input: Inputs): DeadlinesState {
        val (viewer, jobs, doc, now) = input
        val no = DeadlinesState.RulesUnavailable
        if (viewer is ViewerState.RulesUnavailable || jobs is Live.RulesUnavailable || doc == null) return no
        if (viewer !is ViewerState.Ready || jobs !is Live.Rows) return DeadlinesState.Loading
        // Known issue: iOS filters an operative's deadlines in Swift; the rulebook has no rule for it yet.
        if (operativeMode(viewer.viewer.viewer)) return DeadlinesState.NotForOperativesYet
        val job = jobs.items.firstOrNull { it.text("id") == jobId && it.text("collection") == collection } ?: return DeadlinesState.NotFound
        val (documentId, rows) = doc
        val zone = session.timeZone
        val parsed = engine.parseDeadlineDocument(documentId, rows.documents.firstOrNull()?.data, jobId, zone) ?: return no
        val items = (parsed["items"] as? kotlinx.serialization.json.JsonArray)?.map { it as? JsonObject ?: return no } ?: return no
        val displays = engine.deadlineDisplays(items, now, zone) ?: return no
        val counts = engine.deadlineTabCounts(items, now, zone) ?: return no
        val summary = engine.deadlineSummaryLine(items, now, zone) ?: return no
        val moved = engine.deadlineMovedNotes(items, zone) ?: return no
        val tabs = engine.keyLabelList("DEADLINE_TABS") ?: return no
        val groups = engine.keyLabelList("DEADLINE_GROUPS") ?: return no
        // The attached files (iOS `DLDeadlineDetailScreen.attachmentCard`), checked as H&S documents are (RULEBOOK §24).
        val fileRefs = items.map { it.text("fileURL") }
        val safe = engine.safeExternalUrls(fileRefs) ?: return no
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
            fromCache = rows.fromCache || jobs.fromCache,
            failedSources = rows.failedSources + jobs.failedSources,
        )
    }
}
