package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.dayKeyTextEach
import us.projectplanner.android.rulebook.flag
import us.projectplanner.android.rulebook.healthSafetyDocumentIds
import us.projectplanner.android.rulebook.healthSafetyIssueStatuses
import us.projectplanner.android.rulebook.mergeHealthSafetyRowCopies
import us.projectplanner.android.rulebook.parseHealthSafetyDocument
import us.projectplanner.android.rulebook.safeExternalUrls
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.variationDateTextEach

/**
 * An issued toolbox talk or sent RAMS. [status] is `healthSafetyIssueStatus`: `complete`, `awaiting` or `scheduled`.
 * [title] is the RAMS title, else the job's stored talk title, else the talk id (the iPhone's bundled library titles are
 * Swift only). [weekDayKey] is set for a talk ("W/C …"), [sentAtMs] for RAMS ("Sent …"). [weekText] is
 * `taskDateText(weekDayKey)`, [sentText] is `variationDateText(sentAtMs)` (organisation zone).
 */
data class HsIssueView(
    val id: String,
    val title: String,
    val reference: String?,
    val trade: String?,
    val rams: Boolean,
    val weekDayKey: String?,
    val sentAtMs: Long?,
    val weekText: String?,
    val sentText: String?,
    val status: String,
    val recipients: Int,
)

/**
 * A RAMS document. [url] is the file reference a viewer may open (`openableStoredFileRefs`: the `safeExternalUrl` link, or
 * a `gs://` / Storage path the rulebook names; null: "No file"). [uploadedText] is `variationDateText`
 * of [uploadedAtMs] in the organisation zone (null when there is no upload moment).
 */
data class HsRamsView(val id: String, val title: String, val trade: String, val version: String, val status: String, val uploadedAtMs: Long?, val uploadedText: String?, val fileName: String?, val url: String?)

/** Another H&S document (safe isolation, COSHH, permits…). [uploadedText] as on [HsRamsView]. */
data class HsOtherView(val id: String, val title: String, val trade: String?, val category: String, val uploadedAtMs: Long?, val uploadedText: String?, val fileName: String?, val url: String?)

/** A job's Health & Safety page. */
data class HealthSafetyPage(
    val job: SiteJob,
    /** `taskViewerRole(...).isOperativeMode`: the iPhone's operative tabs instead of the manager's. */
    val operativeMode: Boolean,
    val issues: List<HsIssueView>,
    val rams: List<HsRamsView>,
    val others: List<HsOtherView>,
)

/**
 * A job's health & safety records (RULEBOOK §13), read as iOS `loadHealthSafetyData` reads them: the job's `settings`
 * documents named by `healthSafetyDocumentIds` (shared copy first), merged as `FirebaseBackend.mergedHealthSafetyDocuments`
 * merges them (`mergeHealthSafetyRowCopies` per list; signatures added together; signature records, first copy wins), then
 * `parseHealthSafetyDocument`. Live, read only. Nothing is seeded or saved (iOS saves the bundled library to an empty job).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HealthSafetyData(
    private val engine: RulebookEngine,
    private val org: OrganizationData,
    listener: PlannedListener,
    private val session: Session,
    private val jobId: String,
    private val kind: String,
    scope: CoroutineScope,
) {
    private sealed interface Docs {
        data object NoAnswer : Docs
        data class Rows(val documents: List<JsonObject>, val failed: Boolean) : Docs
    }

    private val docs: Flow<Docs> = flow { emit(engine.healthSafetyDocumentIds(jobId, kind == "smallWorks")) }
        .flatMapLatest { ids ->
            if (ids.isNullOrEmpty()) flowOf(Docs.NoAnswer)
            else combine(ids.map { listener.listenDocument(siteDocumentPath(session.organizationId, "settings", it)) }) { all ->
                Docs.Rows(all.flatMap { rows -> rows.documents.map { it.data } }, all.any { it.failedSources > 0 })
            }
        }

    val page: Flow<SiteState<HealthSafetyPage>> = combine(org.viewer, org.jobs, docs) { viewer, jobs, docs -> Triple(viewer, jobs, docs) }
        .mapLatest { (viewer, jobs, docs) -> build(viewer, jobs, docs) }
        .distinctUntilChanged()
        .shareIn(scope, SharingStarted.WhileSubscribed(5_000), 1)

    private suspend fun build(viewer: ViewerState, jobs: Live?, docs: Docs): SiteState<HealthSafetyPage> {
        if (viewer is ViewerState.RulesUnavailable || jobs is Live.RulesUnavailable || docs is Docs.NoAnswer) return SiteState.RulesUnavailable
        if (viewer !is ViewerState.Ready || jobs !is Live.Rows) return SiteState.Loading
        docs as Docs.Rows
        val role = viewer.viewer.viewer["role"] as? JsonObject ?: return SiteState.RulesUnavailable
        val operativeMode = role.flag("isOperativeMode") ?: return SiteState.RulesUnavailable
        val merged = merge(docs.documents) ?: return SiteState.RulesUnavailable
        val parsed = engine.parseHealthSafetyDocument(merged, jobId, session.timeZone) ?: return SiteState.RulesUnavailable

        val talks = parsed.siteRows("talks")
        val issues = parsed.siteRows("issues")
        val signatures = parsed.siteRows("signatures")
        val ramsRows = parsed.siteRows("ramsDocuments")
        val otherRows = parsed.siteRows("otherDocuments")
        val statuses = engine.healthSafetyIssueStatuses(issues, signatures) ?: return SiteState.RulesUnavailable
        val fileRefs = (ramsRows + otherRows).map { it.text("fileURL") }
        val safeUrls = engine.safeExternalUrls(fileRefs) ?: return SiteState.RulesUnavailable
        val urls = engine.openableStoredFileRefs(fileRefs, safeUrls) ?: return SiteState.RulesUnavailable

        // Day texts from the rulebook: `taskDateText` for the week's day key, `variationDateText` for moments.
        val weekKeys = issues.map { if (it.text("ramsDocumentId") == null) it.text("weekCommencingDayKey") else null }
        val weekTexts = engine.dayKeyTextEach(weekKeys.map { it.orEmpty() }) ?: return SiteState.RulesUnavailable
        val moments = issues.map { it.siteNumber("issuedAtMs") } + (ramsRows + otherRows).map { it.siteNumber("uploadedAtMs") }
        val momentTexts = engine.variationDateTextEach(moments, session.timeZone) ?: return SiteState.RulesUnavailable

        val ramsById = ramsRows.associateBy { it.text("id").orEmpty() }
        val talkById = talks.associateBy { it.text("id").orEmpty() }
        val issueViews = issues.mapIndexed { index, issue ->
            val ramsId = issue.text("ramsDocumentId")
            val rams = ramsId?.let { ramsById[it] }
            val talkId = issue.text("talkId").orEmpty()
            val talk = talkById[talkId]
            HsIssueView(
                id = issue.text("id").orEmpty(),
                title = rams?.text("title") ?: talk?.text("title")?.takeIf { it.isNotBlank() } ?: talkId,
                reference = talk?.text("id") ?: ramsId,
                trade = rams?.text("trade"),
                rams = ramsId != null,
                weekDayKey = if (ramsId == null) issue.text("weekCommencingDayKey") else null,
                sentAtMs = if (ramsId != null) issue.siteLong("issuedAtMs") else null,
                weekText = if (weekKeys[index] != null) weekTexts[index].ifEmpty { null } else null,
                sentText = if (ramsId != null) momentTexts[index].ifEmpty { null } else null,
                status = statuses[index],
                recipients = (issue["recipientUserIds"] as? JsonArray)?.size ?: 0,
            )
        }
        val ramsViews = ramsRows.mapIndexed { index, row ->
            HsRamsView(
                id = row.text("id").orEmpty(),
                title = row.text("title").orEmpty(),
                trade = row.text("trade").orEmpty(),
                version = sitePlainNumber(row.siteNumber("version") ?: 1.0),
                status = row.text("status").orEmpty(),
                uploadedAtMs = row.siteLong("uploadedAtMs"),
                uploadedText = momentTexts[issues.size + index].ifEmpty { null },
                fileName = row.text("fileName"),
                url = urls[index],
            )
        }
        val otherViews = otherRows.mapIndexed { index, row ->
            HsOtherView(
                id = row.text("id").orEmpty(),
                title = row.text("title").orEmpty(),
                trade = row.text("trade"),
                category = row.text("category").orEmpty(),
                uploadedAtMs = row.siteLong("uploadedAtMs"),
                uploadedText = momentTexts[issues.size + ramsRows.size + index].ifEmpty { null },
                fileName = row.text("fileName"),
                url = urls[ramsRows.size + index],
            )
        }
        return SiteState.Ready(
            HealthSafetyPage(SiteJob.find(jobs.items, jobId, kind), operativeMode, issueViews, ramsViews, otherViews),
            offline = docs.failed || jobs.failedSources > 0,
        )
    }

    /**
     * iOS `mergedHealthSafetyDocuments`: the first copy, each later copy's rows joined in by `mergeHealthSafetyRowCopies`,
     * signatures added together, signature records kept from the first copy that has them. Null when the engine had no
     * answer (iOS keeps the first copy's rows then; Android shows "Couldn't load the rules").
     */
    private suspend fun merge(documents: List<JsonObject>): JsonObject? {
        var merged = documents.firstOrNull() ?: return JsonObject(emptyMap())
        for (other in documents.drop(1)) {
            val next = merged.toMutableMap()
            for (field in listOf("talks", "issues", "ramsDocuments", "otherDocuments")) {
                next[field] = engine.mergeHealthSafetyRowCopies(objectsOf(merged[field]), objectsOf(other[field])) ?: return null
            }
            next["signatures"] = JsonArray(listOfArray(merged["signatures"]) + listOfArray(other["signatures"]))
            val records = (merged["signatureRecords"] as? JsonObject).orEmpty().toMutableMap()
            (other["signatureRecords"] as? JsonObject).orEmpty().forEach { (key, value) -> if (key !in records) records[key] = value }
            next["signatureRecords"] = JsonObject(records)
            merged = JsonObject(next)
        }
        return merged
    }

    private fun objectsOf(value: kotlinx.serialization.json.JsonElement?) = JsonArray((value as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty())

    private fun listOfArray(value: kotlinx.serialization.json.JsonElement?) = (value as? JsonArray)?.toList().orEmpty()
}
