package us.projectplanner.android.ui.notifications

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.R
import us.projectplanner.android.data.DocumentRead
import us.projectplanner.android.data.DocumentReader
import us.projectplanner.android.data.FirestoreJson
import us.projectplanner.android.data.JobTile
import us.projectplanner.android.data.Live
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.everyJobNamed
import us.projectplanner.android.di.ForPages
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.HealthSafetyJobDocuments
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.healthSafetyDocumentIds
import us.projectplanner.android.rulebook.healthSafetyIssueJob
import us.projectplanner.android.rulebook.parseVariationDocuments
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.nav.LocalNavigator
import us.projectplanner.android.ui.nav.Navigator
import us.projectplanner.android.ui.nav.Page
import us.projectplanner.android.ui.nav.Routes
import us.projectplanner.android.ui.schedule.askUntilAnswered
import us.projectplanner.android.ui.session.SessionDataViewModel
import javax.inject.Inject

/** What looking for a notice's job came to. */
internal sealed interface NoticeJob {
    /** [kind]: `projects` or `smallWorks`. */
    data class Found(val id: String, val kind: String) : NoticeJob

    /** No job this person can open: the job list ([kind]'s), as iOS `openVariations` with no job. */
    data class None(val kind: String?) : NoticeJob

    /** "Couldn't load the rules — try again". */
    data object RulesUnavailable : NoticeJob
}

/**
 * Finds a notice's job as iOS does (`NotificationDeepLink.openVariations` / `openJob`, `ContentView`
 * `openWorkCatalogueDetail`): a variation names its job through its own stored document (`variations/{id}`, else the
 * `settings/variationItem_{id}` copy, read by the rulebook's `parseVariationDocument`), and the jobs this person can open
 * say which collection it is in. Navigation only: who may open the job and its sections stays the job page's.
 */
internal class NoticeJobFinder(
    private val engine: RulebookEngine,
    private val reader: DocumentReader,
    /** The jobs this person's reads returned; null without a rulebook answer. */
    private val jobs: suspend () -> List<JsonObject>?,
) {
    /**
     * [kind]: the collection the notice names, or null. [talk]: a toolbox talk notice, whose id is the talk's when it was
     * written before RULEBOOK 1.79.0. [variations]: a notice that opens Variations.
     *
     * A job stored in both collections has two rows: the one the variation (`parentType`) or the notice names, as iOS
     * `openVariations` / `openJob`. With neither, a variation notice opens the small work (`ContentView`
     * `openWorkCatalogueDetail`: `smallWorks.contains`) and any other the project (`openJob`: `isSmallWorks` false).
     */
    suspend fun find(
        organizationId: String, jobId: String?, variationId: String?, kind: String?, talk: Boolean = false, variations: Boolean = variationId != null,
    ): NoticeJob {
        val parent = if (jobId != null) null else variationId?.takeIf { '/' !in it }?.let { (parentOf(organizationId, it) ?: return NoticeJob.RulesUnavailable).value }
        val id = jobId ?: parent?.id ?: return NoticeJob.None(kind)
        val named = parent?.collection ?: kind
        val rows = jobs() ?: return NoticeJob.RulesUnavailable
        val same = rows.filter { it.text("id").equals(id, ignoreCase = true) }
        if (same.isEmpty()) return if (talk) jobOfTalk(organizationId, id, rows, kind) else NoticeJob.None(named)
        val wanted = named ?: if (variations) SMALL_WORKS else PROJECTS
        val row = same.firstOrNull { it.text("collection") == wanted } ?: same.first()
        val collection = row.text("collection") ?: return NoticeJob.None(named)
        return NoticeJob.Found(row.text("id") ?: id, collection)
    }

    /**
     * The job whose health & safety documents hold the talk [issueId] (`healthSafetyIssueJob`), looked for as iOS
     * `FirebaseBackend.toolboxNoticeJob`: ten jobs at a time, each ten's documents read together, 300 jobs at most.
     */
    private suspend fun jobOfTalk(organizationId: String, issueId: String, rows: List<JsonObject>, kind: String?): NoticeJob {
        for (batch in rows.take(MOST_JOBS).chunked(JOBS_AT_ONCE)) {
            val candidates = batch.mapNotNull { row ->
                val job = row.text("id") ?: return@mapNotNull null
                val collection = row.text("collection") ?: return@mapNotNull null
                val shared = engine.healthSafetyDocumentIds(job, isSmallWorks = collection == "smallWorks") ?: return NoticeJob.RulesUnavailable
                Triple(job, collection, shared.map { "settings/$it" } + "$collection/$job/healthSafety/data")
            }
            val read = coroutineScope {
                candidates.map { (job, collection, paths) ->
                    async { HealthSafetyJobDocuments(job, collection, paths.map { async { issuesOf("organizations/$organizationId/$it") } }.awaitAll()) }
                }.awaitAll()
            }
            val found = (engine.healthSafetyIssueJob(issueId, read) ?: return NoticeJob.RulesUnavailable).value ?: continue
            return NoticeJob.Found(found.jobId, found.collection)
        }
        return NoticeJob.None(kind)
    }

    /** One stored health & safety document, only its talks (the rest is not asked about); null when it can't be read. */
    private suspend fun issuesOf(path: String): JsonObject? =
        (reader.serverThenCache(path) as? DocumentRead.Found)?.let { read -> JsonObject(FirestoreJson.document(read.data).filterKeys { it == "issues" }) }

    /** The job stored on a variation: its id, and its collection when the reader gives one (`parentType`). */
    private class Parent(val id: String, val collection: String?)

    /** The job stored on the variation; none when no copy of it names one (or none can be read), null without a rulebook answer. */
    private suspend fun parentOf(organizationId: String, variationId: String): Answered<Parent>? {
        for (path in listOf("variations/$variationId", "settings/variationItem_$variationId")) {
            val read = reader.serverThenCache("organizations/$organizationId/$path") as? DocumentRead.Found ?: continue
            val rows = engine.parseVariationDocuments(listOf(StoredDocument(variationId, FirestoreJson.document(read.data)))) ?: return null
            val row = rows.firstOrNull() ?: continue
            val id = row.text("parentId")?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            return Answered(Parent(id, row.text("parentType")?.let { if (it == SMALL_WORK_PARENT) SMALL_WORKS else PROJECTS }))
        }
        return Answered(null)
    }

    private companion object {
        const val JOBS_AT_ONCE = 10
        const val MOST_JOBS = 300
        const val PROJECTS = "projects"
        const val SMALL_WORKS = "smallWorks"
        const val SMALL_WORK_PARENT = "smallWork"
    }
}

/**
 * [find], asked until the rulebook answers: [onMiss] says "Couldn't load the rules — try again" meanwhile, and its Try again
 * ([asked], `PlannedListener.retryAsks`) asks at once.
 */
internal suspend fun untilAnswered(onMiss: () -> Unit, asked: Flow<Unit>?, find: suspend () -> NoticeJob): NoticeJob =
    askUntilAnswered(onMiss, asked) { find().takeUnless { it == NoticeJob.RulesUnavailable } }

/**
 * Every job of this list, once the rulebook has answered for it: [onMiss] says when it has not, and the list is waited for here,
 * which asks again itself on Try again. Asked for anew it would first give its last "no answer" once more.
 */
internal suspend fun Flow<Live?>.jobsOnceAnswered(onMiss: () -> Unit): List<JsonObject> =
    everyJobNamed().onEach { if (it is Live.RulesUnavailable) onMiss() }.filterIsInstance<Live.Rows>().first().everyJob

@HiltViewModel
class NoticeJobViewModel @Inject constructor(@param:ForPages private val engine: RulebookEngine, private val reader: DocumentReader) : ViewModel() {
    private val result = MutableStateFlow<NoticeJob?>(null)
    internal val found: StateFlow<NoticeJob?> = result.asStateFlow()
    private var asking: Job? = null

    fun open(page: Page, session: Session, shared: SessionDataViewModel) {
        if (asking != null) return
        val org = shared.organization(session)
        val noRules = { result.value = NoticeJob.RulesUnavailable }
        val finder = NoticeJobFinder(engine, reader) { org.jobs.jobsOnceAnswered(noRules) }
        val section = page.arg("section")
        asking = viewModelScope.launch {
            result.value = untilAnswered(noRules, asked = shared.listener.retryAsks) {
                finder.find(
                    session.organizationId, page.arg("id"), page.arg("variation"), page.arg("kind"),
                    talk = section == JobTile.HealthSafety.name, variations = section == JobTile.Variations.name,
                )
            }
        }
    }
}

/**
 * The moment between a notice and its job (`Routes.NOTICE_JOB`): "Opening…", then the job's page in its place with the
 * notice's section on top, or the job list when there is no such job.
 */
@Composable
internal fun NoticeJobPage(page: Page, session: Session, shared: SessionDataViewModel, viewModel: NoticeJobViewModel) {
    val nav = LocalNavigator.current
    LaunchedEffect(session) { viewModel.open(page, session, shared) }
    val found by viewModel.found.collectAsStateWithLifecycle()
    LaunchedEffect(found) { nav.openFoundJob(found, page.arg("section")) }
    NoticeJobContent(rulesUnavailable = found == NoticeJob.RulesUnavailable, onBack = nav::back)
}

/**
 * What was [found] in the place of the "Opening…" page on top, which closes either way: over an unsaved draft the job list asks
 * "Discard unsaved changes?" first, and "Keep editing" must leave the draft's page there, not one that waits for nothing.
 */
internal fun Navigator.openFoundJob(found: NoticeJob?, section: String?) {
    when (found) {
        is NoticeJob.Found -> {
            back()
            open(Routes.JOB, "id" to found.id, "kind" to found.kind, "section" to section)
        }
        is NoticeJob.None -> {
            back()
            showTab(if (found.kind == "smallWorks") "SmallWorks" else "Projects")
        }
        NoticeJob.RulesUnavailable, null -> Unit
    }
}

@Composable
internal fun NoticeJobContent(rulesUnavailable: Boolean, onBack: () -> Unit) {
    PPPage(title = stringResource(R.string.notice_job_title), tag = "noticeJob", onBack = onBack, inlineTitle = true) {
        stateItems<Unit>(if (rulesUnavailable) PageState.RulesUnavailable else PageState.Loading, "noticeJob") { }
    }
}
