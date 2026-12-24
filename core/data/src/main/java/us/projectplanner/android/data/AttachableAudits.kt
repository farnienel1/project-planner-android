package us.projectplanner.android.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.dayKeyTextEach
import us.projectplanner.android.rulebook.deadlineSiteAuditTitles
import us.projectplanner.android.rulebook.parseSiteAudits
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
    data object RulesUnavailable : AttachableAudits
    data class Ready(val audits: List<AttachableAudit>) : AttachableAudits
}

/**
 * The site audits of job [jobId], live, newest first: iOS `loadSiteAudits(projectId:)` → `WorkAccess.siteAuditRef`. For the
 * people who may change deadlines and tasks, who see every audit of the job (RULEBOOK §29).
 */
fun attachableAudits(engine: RulebookEngine, listener: PlannedListener, session: Session, jobId: String): Flow<AttachableAudits> =
    listener.listen(session.organizationId, listOf(PlannedQuery.Where("siteAudits", "projectId", "==", listOf(jobId)))).map { rows ->
        val audits = if (rows.documents.isEmpty() && !rows.serverAnswered) null else engine.attachable(rows.documents, session.timeZone) ?: return@map AttachableAudits.RulesUnavailable
        if (audits == null) AttachableAudits.Loading else AttachableAudits.Ready(audits)
    }.distinctUntilChanged()

private suspend fun RulebookEngine.attachable(documents: List<StoredDocument>, timeZone: String): List<AttachableAudit>? {
    val audits = (parseSiteAudits(documents, timeZone) ?: return null).sortedByDescending { it.siteLong("createdAtMs") ?: Long.MIN_VALUE }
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
