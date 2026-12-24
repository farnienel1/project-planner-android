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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.R
import us.projectplanner.android.data.DocumentRead
import us.projectplanner.android.data.DocumentReader
import us.projectplanner.android.data.FirestoreJson
import us.projectplanner.android.data.Live
import us.projectplanner.android.data.Session
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.parseVariationDocuments
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.nav.LocalNavigator
import us.projectplanner.android.ui.nav.Page
import us.projectplanner.android.ui.nav.Routes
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
    suspend fun find(organizationId: String, jobId: String?, variationId: String?, kind: String?): NoticeJob {
        val id = jobId ?: variationId?.takeIf { '/' !in it }?.let { variation ->
            when (val parent = parentOf(organizationId, variation)) {
                null -> return NoticeJob.RulesUnavailable
                "" -> return NoticeJob.None(kind)
                else -> parent
            }
        } ?: return NoticeJob.None(kind)
        val rows = jobs() ?: return NoticeJob.RulesUnavailable
        val row = rows.firstOrNull { it.text("id").equals(id, ignoreCase = true) } ?: return NoticeJob.None(kind)
        val collection = row.text("collection") ?: return NoticeJob.None(kind)
        return NoticeJob.Found(row.text("id") ?: id, collection)
    }

    /** The job id stored on the variation; "" when no copy of it names one (or none can be read), null without a rulebook answer. */
    private suspend fun parentOf(organizationId: String, variationId: String): String? {
        for (path in listOf("variations/$variationId", "settings/variationItem_$variationId")) {
            val read = reader.serverThenCache("organizations/$organizationId/$path") as? DocumentRead.Found ?: continue
            val rows = engine.parseVariationDocuments(listOf(StoredDocument(variationId, FirestoreJson.document(read.data)))) ?: return null
            rows.firstOrNull()?.text("parentId")?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        }
        return ""
    }
}

@HiltViewModel
class NoticeJobViewModel @Inject constructor(private val engine: RulebookEngine, private val reader: DocumentReader) : ViewModel() {
    private val result = MutableStateFlow<NoticeJob?>(null)
    internal val found: StateFlow<NoticeJob?> = result.asStateFlow()
    private var asking: Job? = null

    fun open(page: Page, session: Session, shared: SessionDataViewModel) {
        if (asking != null) return
        val org = shared.organization(session)
        val finder = NoticeJobFinder(engine, reader) { (org.jobs.filterNotNull().first() as? Live.Rows)?.items }
        asking = viewModelScope.launch { result.value = finder.find(session.organizationId, page.arg("id"), page.arg("variation"), page.arg("kind")) }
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
    LaunchedEffect(found) {
        when (val job = found) {
            is NoticeJob.Found -> {
                nav.back()
                nav.open(Routes.JOB, "id" to job.id, "kind" to job.kind, "section" to page.arg("section"))
            }
            is NoticeJob.None -> nav.showTab(if (job.kind == "smallWorks") "SmallWorks" else "Projects")
            NoticeJob.RulesUnavailable, null -> Unit
        }
    }
    NoticeJobContent(rulesUnavailable = found == NoticeJob.RulesUnavailable, onBack = nav::back)
}

@Composable
internal fun NoticeJobContent(rulesUnavailable: Boolean, onBack: () -> Unit) {
    PPPage(title = stringResource(R.string.notice_job_title), tag = "noticeJob", onBack = onBack, inlineTitle = true) {
        stateItems<Unit>(if (rulesUnavailable) PageState.RulesUnavailable else PageState.Loading, "noticeJob") { }
    }
}
