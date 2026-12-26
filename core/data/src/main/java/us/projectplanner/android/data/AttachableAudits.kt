package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.transformLatest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.dayKeyTextEach
import us.projectplanner.android.rulebook.deadlineSiteAuditTitles
import us.projectplanner.android.rulebook.flag
import us.projectplanner.android.rulebook.parseSiteAudits
import us.projectplanner.android.rulebook.siteAuditListOrder
import us.projectplanner.android.rulebook.siteAuditsVisibleToViewer
import us.projectplanner.android.rulebook.text

/** A site audit that can be put on a deadline or a task (iOS `DLSiteAuditRef`). */
data class AttachableAudit(
    val id: String,
    /** `deadlineSiteAuditTitle`: its own title, else its type. This is what is stored beside its id. */
    val title: String,
    val type: String,
    /** "P100 High Street", as the audit was made. */
    val jobLine: String,
    val author: String,
    val items: Int,
    val dayText: String,
)

/** A job's site audits to choose from. */
sealed interface AttachableAudits {
    data object Loading : AttachableAudits

    /** No answer from the server and none kept on this phone: never shown as "No site audits". They appear once it answers. */
    data object NotLoaded : AttachableAudits
    data object RulesUnavailable : AttachableAudits
    data class Ready(val audits: List<AttachableAudit>) : AttachableAudits
}

/**
 * The site audits of job [jobId] the signed-in person ([viewer]) may see, live, in the order of its Site audits page
 * (`siteAuditListOrder`): iOS `loadSiteAudits(projectId:)` → `WorkAccess.siteAuditRef`. Which those are is `siteAuditsVisibleToViewer`'s answer (RULEBOOK §29).
 */
@OptIn(ExperimentalCoroutinesApi::class)
fun attachableAudits(
    engine: RulebookEngine, listener: PlannedListener, session: Session, viewer: Flow<ViewerState>, jobId: String, offlineWaitMs: Long = ComplianceData.OFFLINE_WAIT_MS,
): Flow<AttachableAudits> =
    combine(
        // Every spelling of the job's id, as its Site audits page asks (`jobIdQueryValues`); no answer yet is null.
        jobQueries(engine, "siteAudits", jobId).flatMapLatest { queries -> if (queries == null) flowOf(null) else listener.listen(session.organizationId, queries) },
        viewer.distinctUntilChanged(), ::Pair,
    ).transformLatest { (rows, who) ->
        if (rows == null) emit(AttachableAudits.RulesUnavailable)
        else if (rows.notRead() != null) {
            // Offline with nothing kept, the listener only ever gives this. The server's answer cancels the wait.
            if (rows.failedSources == 0) {
                emit(AttachableAudits.Loading)
                delay(offlineWaitMs)
            }
            emit(AttachableAudits.NotLoaded)
        } else emit(
            when (who) {
                ViewerState.Loading -> AttachableAudits.Loading
                ViewerState.RulesUnavailable -> AttachableAudits.RulesUnavailable
                is ViewerState.Ready -> engine.attachable(rows.documents, session.timeZone, who.viewer.viewer)?.let { AttachableAudits.Ready(it) } ?: AttachableAudits.RulesUnavailable
            },
        )
    }.startedAgain(listener.retryAsks) { it == AttachableAudits.RulesUnavailable }.distinctUntilChanged()

/** [viewer] is [ReadViewer.viewer]: its `role` (`taskViewerRole`) and every id the person goes by. */
private suspend fun RulebookEngine.attachable(documents: List<StoredDocument>, timeZone: String, viewer: JsonObject): List<AttachableAudit>? {
    val operativeMode = (viewer["role"] as? JsonObject)?.flag("isOperativeMode") ?: return null
    val ids = (viewer["ids"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: return null
    val parsed = parseSiteAudits(documents, timeZone) ?: return null
    val audits = siteAuditListOrder(siteAuditsVisibleToViewer(parsed, operativeMode, ids) ?: return null, timeZone) ?: return null
    val titles = deadlineSiteAuditTitles(audits) ?: return null
    val days = dayKeyTextEach(audits.map { it.text("dayKey").orEmpty() }) ?: return null
    return audits.mapIndexed { at, audit ->
        AttachableAudit(
            id = audit.text("id").orEmpty(),
            title = titles[at],
            type = audit.text("type").orEmpty(),
            jobLine = listOfNotNull(audit.text("projectJobNumber"), audit.text("projectName")).filter { it.isNotBlank() }.joinToString(" "),
            author = audit.text("authorName").orEmpty(),
            items = audit.siteRows("items").size,
            dayText = days[at],
        )
    }
}
