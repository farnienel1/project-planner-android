package us.projectplanner.android.ui.deadlines

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transform
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import us.projectplanner.android.data.AttachmentPlace
import us.projectplanner.android.data.AttachmentUploader
import us.projectplanner.android.data.DeadlineEditor
import us.projectplanner.android.data.DeadlineLinks
import us.projectplanner.android.data.DeadlineReminderWriting
import us.projectplanner.android.data.DeadlinesPage
import us.projectplanner.android.data.DeadlineRow
import us.projectplanner.android.data.DeadlinesData
import us.projectplanner.android.data.DeadlinesState
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.attachableAudits
import us.projectplanner.android.data.startedAgain
import us.projectplanner.android.rulebook.DeadlineHistoryLine
import us.projectplanner.android.rulebook.DeadlineListChoices
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.files.AttachmentIntake
import us.projectplanner.android.ui.nav.SaysWhatFailed
import us.projectplanner.android.ui.nav.StartsAgain
import us.projectplanner.android.ui.session.PageSends
import us.projectplanner.android.ui.session.SessionDataViewModel
import javax.inject.Inject
import javax.inject.Provider

/** One deadline as its own page shows it, copied from `parseDeadlineItem` and `deadlineDisplay`. Display only. */
data class DeadlineCardUi(
    val id: String,
    val title: String,
    /** `deadlineDisplay`: `statusLabel`, `tone`, `group`, `dueText`, `pill`, `progressPercent`, `paceText`. */
    val statusLabel: String,
    val tone: String,
    val group: String,
    val dueText: String,
    val pill: String,
    val progressPercent: Int,
    val paceText: String?,
    /** `deadlineDayText(due, withYear)`. */
    val dueDay: String,
    val startDay: String,
    /** `deadlineMovedNote`: "Moved 1 day from 27 Nov"; empty when it never moved (iOS `DLDeadline.movedNote`). */
    val movedNote: String,
    val critical: Boolean,
    val location: String?,
    val trade: String?,
    val responsible: List<String>,
    val company: String?,
    val reminderDays: Int?,
    val scope: String?,
    /** `deadlineDisplay.expectedPercent`: where the bar's "should be here" mark goes. */
    val expectedPercent: Int? = null,
    val done: Boolean = false,
    /**
     * The attached file (iOS `attachmentCard`), from `parseDeadlineDocument`: [fileRef] is the stored `fileURL` as written
     * (for "Report a problem with this file"), [fileLink] what the viewer may open (`openableStoredFileRefs`; null: no
     * link), [fileName] the stored name. [hasFile] is true when either the link or the name is set, as iOS shows the row.
     */
    val fileRef: String? = null,
    val fileLink: String? = null,
    val fileName: String? = null,
    /** The linked site audit's id and stored title (`siteAuditId`, `siteAuditTitle`). */
    val siteAuditId: String? = null,
    val siteAuditTitle: String? = null,
    /** `deadlineHistoryLines`, newest first. */
    val history: List<DeadlineHistoryLine> = emptyList(),
    /** "Knock-on effects": the deadlines this one waits on, and the ones that wait on it. */
    val links: DeadlineLinks = DeadlineLinks(),
    /** The stored `status` ("inProgress"), for the badge's symbol and colour, and its words (`deadlineStatusLabel`). */
    val storedStatus: String = "",
    val storedStatusLabel: String = "",
) {
    val hasFile: Boolean get() = fileRef != null || fileName != null
    val hasAttachment: Boolean get() = hasFile || siteAuditId != null

    companion object {
        private fun JsonObject.int(name: String) = (this[name] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull?.toInt()
        private fun JsonObject.strings(name: String) = (this[name] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content } ?: emptyList()

        fun from(row: DeadlineRow): DeadlineCardUi {
            val item = row.item
            val view = row.display
            val floors = item.strings("locations").ifEmpty { listOfNotNull(item.text("location")) }
            return DeadlineCardUi(
                id = item.text("id").orEmpty(),
                title = item.text("title").orEmpty(),
                statusLabel = view.text("statusLabel").orEmpty(),
                tone = view.text("tone").orEmpty(),
                group = view.text("group").orEmpty(),
                dueText = view.text("dueText").orEmpty(),
                pill = view.text("pill").orEmpty(),
                progressPercent = view.int("progressPercent") ?: 0,
                paceText = view.text("paceText"),
                dueDay = row.dueDay,
                startDay = row.startDay,
                movedNote = row.movedNote,
                critical = (item["isCritical"] as? JsonPrimitive)?.booleanOrNull == true,
                location = floors.joinToString(", ").ifBlank { null },
                trade = item.text("trade")?.takeIf { it.isNotBlank() },
                responsible = item.strings("assignees"),
                company = item.text("company")?.takeIf { it.isNotBlank() },
                reminderDays = item.int("reminderDaysBefore"),
                scope = item.text("detail")?.takeIf { it.isNotBlank() },
                expectedPercent = view.int("expectedPercent"),
                done = view.text("group") == "completed",
                fileRef = item.text("fileURL")?.takeIf { it.isNotEmpty() },
                fileLink = row.fileLink,
                fileName = item.text("fileName")?.takeIf { it.isNotEmpty() },
                siteAuditId = item.text("siteAuditId")?.takeIf { it.isNotEmpty() },
                siteAuditTitle = item.text("siteAuditTitle")?.takeIf { it.isNotEmpty() },
                history = row.history,
                links = row.links,
                storedStatus = item.text("status").orEmpty(),
                storedStatusLabel = row.storedStatusLabel,
            )
        }
    }
}

/** A job's Deadlines (iOS `DLDeadlinesScreen`). */
sealed interface DeadlinesUi {
    data object Loading : DeadlinesUi
    data object RulesUnavailable : DeadlinesUi
    data object NotFound : DeadlinesUi
    /** It could not be read, so nobody can say that it is not there. */
    data class Unread(val why: NotRead) : DeadlinesUi
    data class Ready(
        /** "name · ref" under the title. */
        val subtitle: String,
        /** `deadlineList`: the tabs, filters, sections, order, timeline and empty words. */
        val list: DeadlineListUi,
        /** `DEADLINE_LIST_COPY`. */
        val words: Map<String, String>,
        /** Every deadline this person sees, for the detail page. */
        val all: List<DeadlineCardUi>,
        /** `DEADLINE_REOPEN_LABEL`. */
        val reopenLabel: String,
        /** This person may add and change deadlines. */
        val canManage: Boolean,
        val offline: Boolean,
        /** The job over the list, as the iPhone's header names it: its number, its site and whether it is a small work. */
        val jobNumber: String = "",
        val jobName: String = "",
        val smallWorks: Boolean = false,
        /** The job's deadlines were not read ([NotRead]). */
        val unread: NotRead? = null,
        /** A deadline that is not among [all] was not read: never "not found". */
        val missing: NotRead? = null,
    ) : DeadlinesUi
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class DeadlinesViewModel @Inject constructor(
    private val editors: Provider<DeadlineEditor>,
    private val uploaders: Provider<AttachmentUploader>,
    private val reminderRows: DeadlineReminderWriting,
    @ApplicationContext private val app: Provider<Context>,
    private val sends: Provider<PageSends>,
) : ViewModel(), StartsAgain, SaysWhatFailed {
    private val data = MutableStateFlow<DeadlinesPage?>(null)
    private var latest: DeadlinesState.Ready? = null
    private var session: Session? = null
    private var editor: DeadlineEditor? = null

    /** Each "Try again" of the page ([us.projectplanner.android.data.PlannedListener.retryAsks]), once it is open. */
    private var asked: Flow<Unit>? = null

    /** Makes the form's controller, once the rulebook says this person may change deadlines (`canManageDeadlines`). */
    private var makeController: (() -> DeadlineEditController)? = null

    /** Null: as the list opens (`DEADLINE_NO_FILTERS`, the first tab, grouping and sort). */
    private val choices = MutableStateFlow<DeadlineListChoices?>(null)

    private val _controller = MutableStateFlow<DeadlineEditController?>(null)
    val controller: StateFlow<DeadlineEditController?> = _controller

    /** Said over the app when it comes once this page has closed ([SaysWhatFailed]). */
    override val failed: Flow<LateReason?> get() = _controller.flatMapLatest { it?.failed ?: flowOf(null) }

    override fun failedTold() {
        _controller.value?.dismissAlert()
    }

    val ui: StateFlow<DeadlinesUi> = data
        .flatMapLatest { source ->
            if (source == null) flowOf(DeadlinesUi.Loading)
            else merge(
                combine(source.state.onEach(::shown), choices) { state, chosen -> state to chosen }
                    .mapLatest { (state, chosen) -> present(state, chosen, source::list) }
                    // The deadlines can be there and only `deadlineList` without an answer: Try again asks it again.
                    .startedAgain(asked) { it == DeadlinesUi.RulesUnavailable },
                source.reminderLines(::jobLine).transform { job -> session?.let { reminderRows.write(it, job) } },
            )
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DeadlinesUi.Loading)

    fun open(session: Session, shared: SessionDataViewModel, jobId: String, kind: String) {
        if (data.value != null) return
        val (editor, uploads, context) = Triple(editors.get(), uploaders.get(), app.get())
        this.editor = editor
        val source = DeadlinesData(shared.engine, shared.organization(session), shared.listener, session, jobId, kind, viewModelScope)
        show(session, source, shared.listener.retryAsks) {
            DeadlineEditController(
                shared.engine, editor, viewModelScope, session, current = { latest }, formChoices = source::formChoices,
                attaching = DeadlineAttaching(
                    uploads, AttachmentIntake.forApp(context, uploads, AttachmentPlace.Deadline(jobId).kind),
                    audits = attachableAudits(shared.engine, shared.listener, session, shared.organization(session).viewer, jobId),
                ),
                asked = shared.listener.retryAsks,
                sendScope = sends.get(),
            )
        }
    }

    /** The page on [source]; [controller] is made once this person may change deadlines. Apart from [open] so a test can call it. */
    internal fun show(session: Session, source: DeadlinesPage, asked: Flow<Unit>? = null, controller: () -> DeadlineEditController) {
        this.session = session
        this.asked = asked
        makeController = controller
        data.value = source
    }

    private fun shown(state: DeadlinesState) {
        latest = state as? DeadlinesState.Ready
        if (latest?.canManage == true && _controller.value == null) _controller.value = makeController?.invoke()
    }

    /** What the person chose: a tab, a filter, the search, the grouping or the order. */
    fun choose(next: DeadlineListChoices) {
        choices.value = next
    }

    /** iOS `ProjectDeadlinesView`: the tab, filters, search, grouping, order (`DLStore`) and the sheets are the view's own. */
    override fun startAgain() {
        choices.value = null
        _controller.value?.pageClosed()
    }

    /** The page was left, perhaps with its form open: a change whose answer never came is looked up, as nobody will press again. */
    override fun onCleared() {
        _controller.value?.pageGone()
        editor?.settleUnconfirmed()
    }

    companion object {
        internal suspend fun present(
            state: DeadlinesState,
            chosen: DeadlineListChoices?,
            ask: suspend (DeadlinesState.Ready, DeadlineListChoices) -> JsonObject?,
        ): DeadlinesUi = when (state) {
            DeadlinesState.Loading -> DeadlinesUi.Loading
            DeadlinesState.RulesUnavailable -> DeadlinesUi.RulesUnavailable
            DeadlinesState.NotFound -> DeadlinesUi.NotFound
            is DeadlinesState.Unread -> DeadlinesUi.Unread(state.why)
            is DeadlinesState.Ready -> {
                val choices = chosen ?: state.words.noFilters
                val list = ask(state, choices)?.let { DeadlineListUi.from(it, choices, state.words) }
                if (list == null) DeadlinesUi.RulesUnavailable else DeadlinesUi.Ready(
                    subtitle = jobLine(state.job),
                    list = list,
                    words = state.words.copy,
                    all = state.rows.map(DeadlineCardUi::from),
                    reopenLabel = state.reopenLabel,
                    canManage = state.canManage,
                    offline = state.failedSources > 0,
                    jobNumber = state.job.text("jobNumber").orEmpty(),
                    jobName = state.job.text("siteName").orEmpty(),
                    smallWorks = state.job.text("collection") == "smallWorks",
                    unread = state.unread,
                    missing = state.missing,
                )
            }
        }
    }
}
