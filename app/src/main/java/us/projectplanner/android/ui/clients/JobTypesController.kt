package us.projectplanner.android.ui.clients

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import us.projectplanner.android.R
import us.projectplanner.android.data.JobTypeSave
import us.projectplanner.android.data.JobTypesEditing
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.Live
import us.projectplanner.android.data.Session
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.feedback.FeedbackOutcomes

/** Why a job type was not added or removed, worded by the screen. */
sealed interface JobTypeProblem {
    /**
     * The name is stored already in other letters ("cat a" for "CAT A"): `jobTypeNameRefusal` lets it through, and
     * `jobTypesChangeWriteFields` then had nothing to add. A name as shown is refused by the rulebook's own words ([Message]).
     */
    data object AlreadyThere : JobTypeProblem
    data object RulesUnavailable : JobTypeProblem
    /** [said]: the same where no title says what was not done. */
    data class Message(val text: String, val said: String = text) : JobTypeProblem

    /** Not deleted, a standard job type or one a job still has: the rulebook's own [title] and [text] (`jobTypeDeleteRefusal`). */
    data class Stays(val title: String, val text: String) : JobTypeProblem
}

/** The job type [name] was not added, told once its form had closed. */
data class JobTypeNotAdded(val name: String, val problem: JobTypeProblem)

/** Job types' own controls: "Add Job Type", its form and a row's Delete. */
data class JobTypesEditUi(
    /** `OFFLINE_ONLINE_ONLY_MESSAGE` while offline: adding and removing are greyed out. */
    val blocked: String? = null,
    /** No rulebook answer for whether the list may be changed now. */
    val rulesUnavailable: Boolean = false,
    /** What is typed in "Add New Job Type"; null while it is closed. */
    val adding: String? = null,
    val addProblem: JobTypeProblem? = null,
    /** The name "Delete?" is being asked about; null while nothing is asked. */
    val removing: String? = null,
    val removeProblem: JobTypeProblem? = null,
    /** Why a name was not added once its form had closed (Done during the save): an alert over the list. */
    val lateAddProblem: JobTypeNotAdded? = null,
    val busy: Boolean = false,
) {
    val canChange: Boolean get() = !busy && blocked == null && !rulesUnavailable

    /** iOS: greyed out without a name. */
    val canAdd: Boolean get() = canChange && !adding.isNullOrBlank()
}

/**
 * Adding and removing job types (iOS `AddJobTypeView`, `JobTypesManagementView.deleteJobType`) through [JobTypesEditing].
 * [shown]: the names the page shows at that moment (iOS `projectStore.jobTypes`); null while it has no list. [jobs]: the
 * company's jobs as they are now ([us.projectplanner.android.data.WorkCatalogueData.jobsNow]), asked when a name is deleted.
 */
class JobTypesController(
    private val editing: JobTypesEditing,
    private val scope: CoroutineScope,
    private val session: Session,
    private val shown: () -> List<String>?,
    private val jobs: suspend () -> Live?,
) {
    private val _ui = MutableStateFlow(JobTypesEditUi())
    val ui: StateFlow<JobTypesEditUi> = _ui

    /** What was not added or taken off, for the app to say once the page has closed ([us.projectplanner.android.ui.nav.SaysWhatFailed]). */
    val failed: Flow<LateReason?> = _ui.map { ui ->
        ui.lateAddProblem?.let { late(it.problem, it.name) } ?: (ui.removeProblem ?: ui.addProblem)?.let { late(it, null) }
    }

    private fun late(problem: JobTypeProblem, name: String?): LateReason = when (problem) {
        JobTypeProblem.AlreadyThere -> LateReason.Own(R.string.job_type_exists, name)
        JobTypeProblem.RulesUnavailable -> LateReason.NoRules(name)
        is JobTypeProblem.Message -> LateReason.Words(problem.said, name)
        is JobTypeProblem.Stays -> LateReason.Words("${problem.title}. ${problem.text}")
    }

    /** [failed] is said over the app instead. */
    fun failedTold() = _ui.update { it.copy(lateAddProblem = null, removeProblem = null, addProblem = null) }

    init {
        scope.launch { editing.connection.collectLatest { refreshBlocked() } }
    }

    private suspend fun refreshBlocked() {
        val blocked = editing.blocked()
        _ui.update { it.copy(blocked = (blocked as? JobTypeSave.OnlineOnly)?.message, rulesUnavailable = blocked == JobTypeSave.RulesUnavailable) }
    }

    fun retryBlocked() {
        scope.launch { refreshBlocked() }
    }

    fun openAdd() = _ui.update { if (it.canChange) it.copy(adding = "", addProblem = null) else it }

    fun type(name: String) = _ui.update { if (it.adding == null) it else it.copy(adding = name, addProblem = null) }

    /**
     * iOS "Done" and back: the form closes, also while a name is being added, which carries on (iOS's Done is never greyed
     * out). A late refusal still says so ([JobTypesEditUi.lateAddProblem]).
     */
    fun closeAdd() = _ui.update { it.copy(adding = null, addProblem = null) }

    fun add() {
        val ui = _ui.value
        val name = ui.adding ?: return
        if (!ui.canAdd) return
        _ui.value = ui.copy(busy = true, addProblem = null)
        scope.launch {
            // Without the list there is nothing to check the name against: "try again", never a save that was not checked.
            // Once started, the save finishes even if the form and its page close meanwhile.
            val result = withContext(NonCancellable) { shown()?.let { editing.add(session, name, it) } ?: JobTypeSave.RulesUnavailable }
            Feedback.saved(FeedbackOutcomes.jobType(result, adding = true))
            val problem = problem(result, JobTypeProblem.AlreadyThere)
            // No other form opens while this one is being saved ([JobTypesEditUi.canChange]), so a closed form is this one's.
            _ui.update {
                if (it.adding == null) it.copy(busy = false, lateAddProblem = problem?.let { why -> JobTypeNotAdded(name.trim(), why) })
                else it.copy(busy = false, adding = if (problem == null) null else it.adding, addProblem = problem)
            }
        }
    }

    /** A row's Delete asks first, as the website's `JobTypesScreen`; the iPhone's swipe deletes at once. */
    fun askRemove(name: String) = _ui.update { if (it.canChange) it.copy(removing = name) else it }

    fun cancelRemove() = _ui.update { it.copy(removing = null) }

    /** "Delete" in the question. A name that would only come back is not deleted, and the page says why (point 132). */
    fun remove(name: String) {
        if (!_ui.value.canChange) return
        _ui.update { it.copy(busy = true, removing = null, removeProblem = null) }
        scope.launch {
            // As [add]: once started it goes on to its end, also when another company or a changed access takes the page.
            val result = withContext(NonCancellable) { editing.remove(session, name, jobs()) }
            Feedback.saved(FeedbackOutcomes.jobType(result, adding = false))
            // Nothing to write: somebody else took it off meanwhile.
            _ui.update { it.copy(busy = false, removeProblem = problem(result, null)) }
        }
    }

    fun dismissRemoveProblem() = _ui.update { it.copy(removeProblem = null) }

    fun dismissLateAddProblem() = _ui.update { it.copy(lateAddProblem = null) }

    private fun problem(result: JobTypeSave, nothing: JobTypeProblem?): JobTypeProblem? = when (result) {
        JobTypeSave.Saved -> null
        JobTypeSave.NothingToSave -> nothing
        JobTypeSave.RulesUnavailable -> JobTypeProblem.RulesUnavailable
        is JobTypeSave.OnlineOnly -> JobTypeProblem.Message(result.message)
        is JobTypeSave.Failed -> JobTypeProblem.Message(result.message, result.said)
        is JobTypeSave.Stays -> JobTypeProblem.Stays(result.title, result.message)
    }
}
