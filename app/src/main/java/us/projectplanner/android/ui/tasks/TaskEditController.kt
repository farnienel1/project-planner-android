package us.projectplanner.android.ui.tasks

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.DailyOverviewInput
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.TaskBoardState
import us.projectplanner.android.data.TaskDraft
import us.projectplanner.android.data.TaskDraftItem
import us.projectplanner.android.data.TaskEditing
import us.projectplanner.android.data.TaskProof
import us.projectplanner.android.data.TaskSave
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.TaskCompleteStep
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.jobTaskLimitError
import us.projectplanner.android.rulebook.NewTaskAssignees
import us.projectplanner.android.rulebook.newTaskAssignees
import us.projectplanner.android.rulebook.taskAccess
import us.projectplanner.android.rulebook.taskActionLabels
import us.projectplanner.android.rulebook.taskActions
import us.projectplanner.android.rulebook.staffTradeLabels
import us.projectplanner.android.rulebook.taskAssigneeCandidates
import us.projectplanner.android.rulebook.taskAssigneeDisplay
import us.projectplanner.android.rulebook.taskCompleteStep
import us.projectplanner.android.rulebook.taskCopy
import us.projectplanner.android.rulebook.taskCopyGroup
import us.projectplanner.android.rulebook.taskDefaultPriority
import us.projectplanner.android.rulebook.taskEditStatusOptions
import us.projectplanner.android.rulebook.taskFieldLimits
import us.projectplanner.android.rulebook.taskItemsTicked
import us.projectplanner.android.rulebook.taskPersonOf
import us.projectplanner.android.rulebook.taskPriorityFilterChoices
import us.projectplanner.android.rulebook.taskShortDateText
import us.projectplanner.android.rulebook.taskToggleChecklistItem
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.feedback.FeedbackOutcomes
import us.projectplanner.android.ui.files.asFilled
import us.projectplanner.android.ui.files.readFilled
import java.util.UUID

/**
 * One person the assignee picker offers: the stored `managers` / `operatives` row id, the name to show, and the email and
 * trade (`staffTradeLabel`; empty for none) its search and Trade filter look at.
 */
data class PersonChoice(val id: String, val name: String, val email: String = "", val trade: String = "")

/**
 * The people the picker shows for what was typed and the trade picked, as iOS `TaskPeoplePickerSheet` (name, email or trade;
 * a display filter of the people offered, not a rule), A to Z by name. Whoever is [picked] always stays, so they can be
 * taken off.
 */
internal fun List<PersonChoice>.shownFor(search: String, trade: String?, picked: List<String>): List<PersonChoice> =
    filter { person -> person.matches(search, trade) || picked.any { it.equals(person.id, ignoreCase = true) } }
        .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })

internal fun PersonChoice.matches(search: String, trade: String?): Boolean {
    val needle = search.trim()
    return (trade == null || this.trade == trade) &&
        (needle.isEmpty() || listOf(name, email, this.trade).any { it.contains(needle, ignoreCase = true) })
}

/** The line under a name, "trade · email" (iOS `managerRow` / `operativeRow`): tells two people with one name apart. */
internal fun PersonChoice.detail(): String = listOf(trade, email).filter { it.isNotEmpty() }.joinToString(" · ")

/** The Trade filter's choices: each trade of the people offered, once, in alphabetical order (iOS `tradeChoices`). */
internal fun tradeChoices(people: List<PersonChoice>): List<String> = people.map { it.trade }.filter { it.isNotEmpty() }.distinct().sorted()

/** `staffTradeLabel`'s answer for somebody with no trade. */
private const val NO_TRADE = "\u2014"

/**
 * The New task / Edit task page (iOS `AddProjectTaskView` / `EditProjectTaskView`; RULEBOOK §34 "Form"). Every word
 * is `TASK_COPY.form` ([copy]); the people are `taskAssigneeCandidates`, the priorities `TASK_PRIORITY_OPTIONS`, the
 * statuses `TASK_EDIT_STATUS_OPTIONS`, the limits `TASK_FIELD_LIMITS`.
 */
data class TaskFormUi(
    val editingId: String?,
    val draft: TaskDraft,
    /** The draft as the page opened it: Cancel asks "Discard changes?" only when something changed. */
    val opened: TaskDraft,
    /** "P-104 High Street": the job the task is on (locked, as iOS opens the form from the job); null when it is not there. */
    val jobLine: String?,
    val managers: List<PersonChoice>,
    val operatives: List<PersonChoice>,
    /** `TASK_PRIORITY_OPTIONS` token → `taskPriorityLabel`. */
    val priorities: List<Pair<String, String>>,
    /** Edit only: `TASK_EDIT_STATUS_OPTIONS`; empty on New task. */
    val statuses: List<String>,
    /** `TASK_FIELD_LIMITS` (`titleMax`, `descriptionMax`, `checklistMaxItems`, `itemMax`). */
    val limits: Map<String, Int>,
    val copy: Map<String, String>,
    /** `taskShortDateText` of the due day picked; null until one is picked. */
    val dueText: String? = null,
    /** `taskFormErrors` after a Save, by field key. */
    val errors: Map<String, String> = emptyMap(),
    /** How many times a Save of this form was refused for [errors]: the page goes to what is missing once for each. */
    val refusals: Int = 0,
    val busy: Boolean = false,
    val confirmDiscard: Boolean = false,
    /** Edit only: the task as this page opened it. The save writes only what differs from it (`taskEditFields`). */
    val task: JsonObject? = null,
    /** Edit only: `TASK_COPY.detail.delete`, where `taskAccess(role).canDelete`; null: no "Delete task" (iOS `canDeleteTask`). */
    val deleteLabel: String? = null,
    /** Edit only: the lines whose box is ticked, `taskItemTicked` for each with [ticks]. */
    val ticked: Set<String> = emptySet(),
    /** New task only: the server had answered for the managers and the operatives when these were put here ([TaskBoardState.Ready.listsLoaded]). */
    val peopleRead: Boolean = false,
    /** The collection of the job it is on, where it is known: a project and a small work may share an id. */
    val kind: String? = null,
    /** [TaskBoardState.Ready.personKeys]: a manager may have a row on both lists, and an older task another row of theirs. */
    val personKeys: Map<String, String> = emptyMap(),
) {
    val changed: Boolean get() = draft != opened

    /** Everybody on the task, by [personKeys]. */
    private val onTask: Set<String> = (draft.managerIds + draft.operativeIds).mapTo(HashSet()) { personKeys.taskPersonOf(it) }

    /** Whether [person] is on the task, under whichever of their rows (`isTaskPersonSelected`; iOS `TaskPeopleRulebook.isSelected`). */
    internal fun isOn(person: PersonChoice): Boolean = personKeys.taskPersonOf(person.id) in onTask

    /** A new task whose people lists may still change ([TaskEditController.peopleCame]). */
    val waitsForPeople: Boolean get() = editingId == null && !peopleRead

    /** The person has not changed who is ticked. */
    internal val ticksAsOpened: Boolean get() = draft.managerIds == opened.managerIds && draft.operativeIds == opened.operativeIds

    /** The ticked lines' ids: this person's, else as the task was opened. */
    val ticks: List<String> get() = draft.ticks ?: task?.let { TaskEditController.ticksOf(it) }.orEmpty()
}

/** The complete step (iOS `TaskCompletionPopupView`; RULEBOOK §34 "Complete"): ticks, notes, Save progress, Complete task. */
data class TaskCompleteUi(
    val taskId: String,
    val isAssignee: Boolean,
    val items: List<TaskDraftItem>,
    val ticks: List<String>,
    val notes: String,
    /** `taskCompleteStep` for the ticks shown. */
    val step: TaskCompleteStep,
    val copy: Map<String, String>,
    /** `TASK_FIELD_LIMITS.completionNotesMax`; null when the rulebook names none. */
    val notesMax: Int?,
    val busy: Boolean = false,
    /** The task as this step opened it. The save writes only what differs from it (`taskEditFields`). */
    val task: JsonObject? = null,
    /** The lines shown ticked: `taskItemTicked` for each with [ticks]. */
    val ticked: Set<String> = emptySet(),
)

/** The task page's buttons (iOS `CompletedTaskDetailView` toolbar and action bar). */
data class TaskActionsUi(
    /** `taskActions(status).available` the person may use (`taskAccess.canAct`), each with `TASK_ACTION_LABELS`. */
    val actions: List<Pair<String, String>>,
    /** `taskActions(status).primary`. */
    val primary: String?,
    val canEdit: Boolean,
    val canDelete: Boolean,
    val isAssignee: Boolean,
    /** `TASK_COPY.detail.edit` and `.delete`. */
    val editLabel: String,
    val deleteLabel: String,
    /** Offline: the rulebook's online-only words; every button is greyed out. */
    val blocked: String?,
)

/**
 * The button on a task's card on the Tasks hub (iOS `MyTasksRedesignTaskCard.primaryAction`): `taskActions(status).primary`
 * and its `TASK_ACTION_LABELS` word. [isAssignee] goes with the write, as on the task's own page.
 */
data class TaskCardAction(val action: String, val label: String, val isAssignee: Boolean)

/** What the hub's cards show of a Start or Reopen, by task id: on its way (iOS `actionBusy`), and why it was refused (`actionError`). */
data class TaskCardWrites(val saving: Set<String> = emptySet(), val refused: Map<String, String> = emptyMap())

/** What a task write tells the person when it did not go through. */
sealed interface TaskAlert {
    /** [title]: the task it is about, when its page was left while it was saved. */
    data class Failed(val message: String, val title: String? = null) : TaskAlert

    /**
     * No rulebook answer: "Couldn't load the rules — try again", Try again repeats the action. [broughtBack]: a form kept
     * while Android closed the app waits behind it (#810), so its other button is "Cancel", which gives the form up.
     */
    data class RulesUnavailable(val retry: () -> Unit, val broughtBack: Boolean = false) : TaskAlert

    /** The form came back after Android closed the app without [count] of the files picked before: they are gone from the phone (#810). */
    data class FilesGone(val count: Int) : TaskAlert
}

/** iOS `confirmationDialog`: "Delete {title}?" with `TASK_COPY.delete` words. */
data class TaskDeleteConfirm(val taskId: String, val title: String, val body: String, val confirm: String, val cancel: String)

/**
 * The task writes on screen (parity A42): New task, Edit task, Start / Complete / Reopen, Save progress and Delete. It
 * holds what is typed and passes it to [TaskEditing]; who may, what is valid, what is stored and every word are the
 * rulebook's (`taskAccess`, `taskFormErrors`, `taskFields` / `taskWriteFields`, `taskCompleteStep`, `TASK_COPY`).
 * The page stays open until the write has answered, so a refusal keeps what was typed. It can be left while it saves, as
 * the iPhone's sheets: the save carries on, and the page underneath says what became of it.
 */
class TaskEditController(
    private val engine: RulebookEngine,
    private val editing: TaskEditing,
    private val scope: CoroutineScope,
    private val session: Session,
    private val newId: () -> String = { UUID.randomUUID().toString().uppercase() },
    /** The phone's clock (UTC ms); only ever turned into a day by the rulebook, in the organisation's zone. */
    private val nowMs: () -> Long = System::currentTimeMillis,
    /**
     * Every task of the organisation as the session's tasks listener holds it now ([TaskBoardState.Ready.allTasks]),
     * read when Create task is pressed, as iOS `ProjectTaskStore.addTask` counts its live store. Null: no board yet,
     * so the tasks held when New task opened are counted.
     */
    private val latestTasks: () -> List<JsonObject>? = { null },
    /** Null: no files here (tests of the rest of the page). */
    attaching: TaskAttaching? = null,
    /** The collection of the job whose Tasks page this is, `projects` or `smallWorks`, for its line on the form; null on a task's page. */
    private val jobKind: String? = null,
    /** Runs a save, its files first, to its end: one that outlives the page ([pageGone]). */
    private val sendScope: CoroutineScope = scope,
) {
    private val _form = MutableStateFlow<TaskFormUi?>(null)
    val form: StateFlow<TaskFormUi?> = _form

    private val _complete = MutableStateFlow<TaskCompleteUi?>(null)
    val complete: StateFlow<TaskCompleteUi?> = _complete

    private val _alert = MutableStateFlow<TaskAlert?>(null)
    val alert: StateFlow<TaskAlert?> = _alert

    /** The files of the page that is open: the form's attachments, or the complete step's proof of work. */
    val files: TaskFilesController? = attaching?.let { TaskFilesController(engine, it, scope, session, sendScope) { alert -> _alert.value = alert } }

    /** The save of the page that is open: leaving while its files go up stops it. */
    private var saving: Job? = null

    /** One press of Save. */
    private class SaveRun {
        /** The task itself is being saved: nothing stops it any more. */
        var sent = false
        /** The page was left meanwhile: its files wait here for the answer ([TaskFilesController.leave]). */
        var left: ((saved: Boolean) -> Unit)? = null
    }

    /** The page is gone for good ([pageGone]): nobody presses Save again. */
    private val gone = MutableStateFlow(false)

    /** The [SaveRun] of [saving]. */
    private var current = SaveRun()

    private val _deleteConfirm = MutableStateFlow<TaskDeleteConfirm?>(null)
    val deleteConfirm: StateFlow<TaskDeleteConfirm?> = _deleteConfirm

    /** `TASK_COPY.toasts` after a write went through; [consumeToast] once shown. */
    private val _toast = MutableStateFlow<String?>(null)
    val toast: StateFlow<String?> = _toast

    /** The task was deleted: its page closes. */
    private val _deleted = MutableStateFlow(false)
    val deleted: StateFlow<Boolean> = _deleted

    /** A Start / Reopen / Delete is on its way. */
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy

    private val _cardWrites = MutableStateFlow(TaskCardWrites())
    /** The Start / Reopen taps of the hub's cards ([actOnCard]). */
    val cardWrites: StateFlow<TaskCardWrites> = _cardWrites

    /** The titles of the tasks whose cards were acted on, for [failed] to name one. */
    private val cardTitles = HashMap<String, String>()

    /** What the page says of a change that was not saved: the alert, else a card's line ([us.projectplanner.android.ui.nav.SaysWhatFailed]). */
    val failed: Flow<LateReason?> = combine(_alert, _cardWrites) { alert, cards ->
        when (alert) {
            is TaskAlert.Failed -> LateReason.Words(alert.message, alert.title)
            is TaskAlert.RulesUnavailable -> LateReason.NoRules()
            is TaskAlert.FilesGone -> null
            null -> cards.refused.entries.firstOrNull()?.let { (id, words) -> LateReason.Words(words, cardTitles[id]) }
        }
    }

    /** [failed] is said over the app instead. */
    fun failedTold() {
        dismissAlert()
        _cardWrites.update { it.copy(refused = emptyMap()) }
    }

    // MARK: - When Android closes the app

    /** The open form or complete step as the person left it, with its files. */
    @Serializable
    private data class Filled(val form: FilledTask?, val step: FilledStep?, val files: TaskFilesController.Filled?)

    @Serializable
    private data class FilledTask(val editingId: String?, val draft: TaskDraft, val opened: TaskDraft, val task: JsonObject? = null, val kind: String? = null)

    @Serializable
    private data class FilledStep(val ticks: List<String>, val notes: String, val taskId: String? = null, val task: JsonObject? = null)

    /**
     * What [reopen] was given, until that form or step is open or is given up (Cancel on "Couldn't load the rules", or its page
     * has closed): Android may close the app again while it waits (#810).
     */
    private var waiting: String? = null

    /** What waits goes with the files picked for it, as an open form's do. Nothing is waiting: nothing happens. */
    private fun giveUpWaiting() {
        val filled = waiting ?: return
        waiting = null
        if ((_alert.value as? TaskAlert.RulesUnavailable)?.broughtBack == true) _alert.value = null
        readFilled<Filled>(filled)?.files?.let { files?.forget(it) }
    }

    /** The form or step being brought back ([before]) was given up while the rulebook was asked: it does not open any more. */
    private fun givenUp(before: Filled?): Boolean = before != null && waiting == null

    /** What the page keeps for when Android closes the app: the open form or step, else the one [waiting]. Null: neither, or it is being saved. */
    fun filled(): String? {
        waiting?.let { return it }
        val form = _form.value?.takeIf { !it.busy }?.let { FilledTask(it.editingId, it.draft, it.opened, it.task, it.kind) }
        val step = _complete.value?.takeIf { !it.busy }?.let { FilledStep(it.ticks, it.notes, it.taskId, it.task) }
        return if (form == null && step == null) null else Filled(form, step, files?.filled()).asFilled()
    }

    /** Opens New task ([task] null), or the form or complete step of [task], again as [filled] left it. One already open stays. */
    fun reopen(board: TaskBoardState.Ready, task: JsonObject?, filled: String) {
        if (_form.value != null || _complete.value != null) return
        val before = readFilled<Filled>(filled) ?: return
        val id = task?.text("id")
        val form = before.form
        when {
            form != null && form.editingId == id -> {
                waiting = filled
                if (id == null) limitTasks = board.allTasks
                scope.launch { open(board, id, form.draft, form.draft.locationId, task, before, kind = form.kind ?: jobKind) }
            }
            before.step != null && task != null -> {
                waiting = filled
                openStep(task, id in board.mineIds, before)
            }
        }
    }

    // MARK: - New / Edit

    /**
     * "New task" on a job's Tasks page: the job locked, the rulebook's default priority, To Do, and due today — RULEBOOK
     * 1.91.0 decision C ("A new task's due date still starts as today"), iOS `AddProjectTaskView` `dueDate = Date()`.
     * Today is `dayKeyInOrganizationZone(now, organisation zone)`, never the phone's zone. Whoever makes it is on it from the
     * start (`newTaskAssignees`, P767; iOS "Myself"), and can take themselves off. [kind]: the job's collection where the page
     * is not one job's (the Tasks page).
     */
    fun openNew(board: TaskBoardState.Ready, jobId: String, kind: String? = jobKind) {
        scope.launch {
            val retry = { openNew(board, jobId, kind) }
            val priority = engine.taskDefaultPriority() ?: return@launch rulesUnavailable(retry = retry)
            val today = engine.dayKeyInOrganizationZone(DailyOverviewInput.iso(nowMs()), session.timeZone) ?: return@launch rulesUnavailable(retry = retry)
            val maker = engine.newTaskAssignees(makerEmail(), board.managerRows, board.operativeRows) ?: return@launch rulesUnavailable(retry = retry)
            val draft = TaskDraft(locationId = jobId, managerIds = maker.managerIds, operativeIds = maker.operativeIds, priority = priority, dueDayKey = today)
            limitTasks = board.allTasks
            open(board, null, draft, jobId, kind = kind)
        }
    }

    /**
     * The people lists as [board] has them now, into a New task that opened before they were all read (first use on a weak signal;
     * managers and operatives come one after the other): the form offers them, and whoever makes the task is on it
     * (`newTaskAssignees`), as when they were there from the start. What was typed stays, and so does who is ticked once the
     * person has changed that.
     */
    suspend fun peopleCame(board: TaskBoardState.Ready) {
        peopleBoard = board
        val open = _form.value?.takeIf { it.waitsForPeople } ?: return
        val read = board.listsLoaded
        val maker = engine.newTaskAssignees(makerEmail(), board.managerRows, board.operativeRows)
        val found = maker?.let { people(board, if (open.ticksAsOpened) open.draft.withMaker(it, read) else open.draft) }
        if (maker == null || found == null) {
            // Nobody to offer and no answer: said, not left as an empty list. With somebody there the next board asks again.
            if (open.managers.isEmpty() && open.operatives.isEmpty()) rulesUnavailable { scope.launch { peopleCame(peopleBoard ?: board) } }
            return
        }
        _form.update { ui ->
            if (ui == null || !ui.waitsForPeople || ui.busy) return@update ui
            ui.copy(
                draft = if (ui.ticksAsOpened) ui.draft.withMaker(maker, read) else ui.draft,
                opened = if (ui.ticksAsOpened) ui.opened.withMaker(maker, read) else ui.opened,
                managers = found.first,
                operatives = found.second,
                peopleRead = read,
                personKeys = board.personKeys,
            )
        }
    }

    /** The newest board [peopleCame] was given: what its Try again asks about. */
    private var peopleBoard: TaskBoardState.Ready? = null

    /** Nobody named while the lists are still coming: who is on it stays. Once they are all [read], the rulebook's answer is the answer. */
    private fun TaskDraft.withMaker(maker: NewTaskAssignees, read: Boolean): TaskDraft =
        if (!read && maker.managerIds.isEmpty() && maker.operativeIds.isEmpty()) this else copy(managerIds = maker.managerIds, operativeIds = maker.operativeIds)

    /** The email of the person's own document first, as elsewhere. */
    private fun makerEmail(): String? = session.user.text("email")?.ifBlank { null } ?: session.email

    /** Every task of the organisation when New task opened: counted only when [latestTasks] has none. */
    private var limitTasks: List<JsonObject> = emptyList()

    /** "Edit" on a task's page: the form filled with the task as the rulebook's reader gave it. */
    fun openEdit(board: TaskBoardState.Ready, task: JsonObject) {
        val id = task.text("id") ?: return
        val draft = draftOf(task)
        scope.launch { open(board, id, draft, draft.locationId, task) }
    }

    private suspend fun open(board: TaskBoardState.Ready, id: String?, draft: TaskDraft, jobId: String, task: JsonObject? = null, before: Filled? = null, kind: String? = jobKind) {
        val retry = {
            if (before != null) reopen(board, task, before.asFilled())
            else if (id == null) openNew(board, jobId, kind)
            else board.visible.firstOrNull { it.text("id") == id }?.let { openEdit(board, it) } ?: Unit
        }
        val broughtBack = before != null
        val copy = engine.taskCopyGroup("form") ?: return rulesUnavailable(broughtBack, retry)
        // Every word the page shows must be in `TASK_COPY.form`: one missing is no answer, never a blank label.
        if ((FORM_KEYS + if (id == null) NEW_KEYS else EDIT_KEYS).any { it !in copy }) return rulesUnavailable(broughtBack, retry)
        val people = people(board, draft) ?: return rulesUnavailable(broughtBack, retry)
        val priorities = engine.taskPriorityFilterChoices() ?: return rulesUnavailable(broughtBack, retry)
        val statuses = if (id == null) emptyList() else engine.taskEditStatusOptions() ?: return rulesUnavailable(broughtBack, retry)
        val limits = engine.taskFieldLimits() ?: return rulesUnavailable(broughtBack, retry)
        val dueText = draft.dueDayKey?.let { engine.taskShortDateText(it) ?: return rulesUnavailable(broughtBack, retry) }
        val deleteLabel = if (id == null || board.access["canDelete"] != true) null else engine.taskCopyGroup("detail")?.get("delete") ?: return rulesUnavailable(broughtBack, retry)
        // Android closed the app: what this person changed is still judged against the task as the page first opened it.
        val openedTask = before?.form?.task ?: task
        val ticked = if (id == null) emptySet() else tickedIn(draft.items, draft.ticks ?: openedTask?.let { ticksOf(it) }.orEmpty()) ?: return rulesUnavailable(broughtBack, retry)
        if (files?.open(id ?: before?.files?.taskId ?: newId(), jobId, openedTask, proof = false, before = before?.files, givenUp = { givenUp(before) }) == false) return rulesUnavailable(broughtBack, retry)
        if (givenUp(before)) return
        waiting = null
        _form.value = TaskFormUi(
            editingId = id,
            draft = draft,
            opened = before?.form?.opened ?: draft,
            jobLine = jobLine(board.job(jobId, kind)),
            managers = people.first,
            operatives = people.second,
            priorities = priorities,
            statuses = statuses,
            limits = limits,
            copy = copy,
            dueText = dueText,
            task = openedTask,
            deleteLabel = deleteLabel,
            ticked = ticked,
            // One brought back is asked about once more: it may have waited when Android closed the app.
            peopleRead = before == null && board.listsLoaded,
            kind = kind,
            personKeys = board.personKeys,
        )
    }

    /** The ids of [items] whose box is ticked with [ticks]: `taskItemTicked` for each. Null: no answer. */
    private suspend fun tickedIn(items: List<TaskDraftItem>, ticks: List<String>): Set<String>? {
        val ids = items.map { it.id }
        val answers = engine.taskItemsTicked(JsonObject(mapOf("completedItemIds" to JsonArray(ticks.map(::JsonPrimitive)))), ids) ?: return null
        return ids.filterIndexed { at, _ -> answers[at] }.toSet()
    }

    /**
     * The picker's people: `taskAssigneeCandidates` plus anyone already on the task, named by `taskAssigneeDisplay`, with their trade
     * (`staffTradeLabel`). Everybody once (`taskPersonKeys`, §21): somebody on both lists stands under Managers, and a row the task
     * holds is shown by itself only when its person is not in the list already (iOS `TaskPeopleRulebook.pickerPeople`, `extras`).
     */
    private suspend fun people(board: TaskBoardState.Ready, draft: TaskDraft): Pair<List<PersonChoice>, List<PersonChoice>>? {
        val candidates = engine.taskAssigneeCandidates(board.managerRows, board.operativeRows, board.roster) ?: return null
        val shown = HashSet<String>()
        fun List<String>.notShownYet() = filter { shown.add(board.personKeys.taskPersonOf(it)) }
        val offeredManagers = candidates.managerIds.notShownYet()
        val offeredOperatives = candidates.operativeIds.notShownYet()
        val managerIds = offeredManagers + draft.managerIds.notShownYet()
        val operativeIds = offeredOperatives + draft.operativeIds.notShownYet()
        suspend fun choices(rows: List<JsonObject>, ids: List<String>): List<PersonChoice>? {
            val byId = rows.associateBy { it.text("id")?.lowercase() }
            val people = ids.map { byId[it.lowercase()] }
            val names = engine.taskAssigneeDisplay(people) ?: return null
            val trades = engine.staffTradeLabels(people.map { it ?: JsonObject(emptyMap()) }) ?: return null
            return ids.mapIndexed { i, id ->
                PersonChoice(id, names[i].first, people[i]?.text("email").orEmpty().trim(), trades[i].takeUnless { it == NO_TRADE }.orEmpty())
            }
        }
        val managers = choices(board.managerRows, managerIds) ?: return null
        val operatives = choices(board.operativeRows, operativeIds) ?: return null
        return managers to operatives
    }

    /**
     * What the person types or picks on the form. Nothing while it is being saved: the save has the form as it was when Save was
     * pressed, its files may take minutes to go up, and the page closes once it is saved.
     */
    private fun edit(work: (TaskFormUi) -> TaskFormUi) = _form.update { ui -> if (ui == null || ui.busy) ui else work(ui) }

    fun change(draft: TaskDraft) = edit { it.copy(draft = draft) }

    /**
     * A manager or operative tapped in the picker: on when off, off when on, as `toggleTaskPerson` (§21; iOS `TaskPeopleRulebook.toggle`).
     * Off takes every row of theirs off the task; on adds the row that was tapped.
     */
    fun togglePerson(manager: Boolean, id: String) = edit { ui ->
        val d = ui.draft
        val person = ui.personKeys.taskPersonOf(id)
        fun List<String>.others() = filterNot { ui.personKeys.taskPersonOf(it) == person }
        val without = d.copy(managerIds = d.managerIds.others(), operativeIds = d.operativeIds.others())
        ui.copy(
            draft = when {
                without != d -> without
                manager -> d.copy(managerIds = d.managerIds + id)
                else -> d.copy(operativeIds = d.operativeIds + id)
            },
        )
    }

    /** "Add checklist item": an empty line with its own id, up to `checklistMaxItems`. */
    fun addItem() = edit { ui ->
        val max = ui.limits["checklistMaxItems"]
        if (max != null && ui.draft.items.size >= max) ui else ui.copy(draft = ui.draft.copy(items = ui.draft.items + TaskDraftItem(newId(), "")))
    }

    fun changeItem(id: String, title: String) = edit { ui ->
        val max = ui.limits["itemMax"]
        val text = if (max != null) title.take(max) else title
        ui.copy(draft = ui.draft.copy(items = ui.draft.items.map { if (it.id == id) it.copy(title = text) else it }))
    }

    fun removeItem(id: String) = edit { ui -> ui.copy(draft = ui.draft.copy(items = ui.draft.items.filterNot { it.id == id })) }

    /** One tap on a line's box at a time ([toggleFormTick], [toggleTick]), so two quick taps both count. A save waits for it ([ticksIn]). */
    private val ticking = Mutex()

    /** How many taps on a box had no answer (each said so). */
    private var missedTicks = 0

    /**
     * Waits for the boxes tapped before Save was pressed (ticked in [sendScope], so none is missing when the page goes
     * meanwhile). False: one of them had no answer since [missed], so nothing is saved without it.
     */
    private suspend fun ticksIn(missed: Int): Boolean {
        ticking.withLock {}
        return missedTicks == missed
    }

    /** Edit: a checklist line's box tapped (web `TaskForm`): `taskToggleChecklistItem`. The save keeps the ticks of the lines still there. */
    fun toggleFormTick(itemId: String) {
        val editingId = _form.value?.takeIf { !it.busy }?.editingId ?: return
        sendScope.launch {
            ticking.withLock {
                // Tapped before Save, so it counts though the save is waiting for it: the box itself is off while it saves.
                val ui = _form.value?.takeIf { it.editingId == editingId } ?: return@launch
                val ticks = engine.taskToggleChecklistItem(ui.ticks, itemId)
                val ticked = ticks?.let { tickedIn(ui.draft.items, it) }
                if (ticks == null || ticked == null) {
                    missedTicks++
                    return@launch rulesUnavailable { toggleFormTick(itemId) }
                }
                _form.update { if (it?.editingId == editingId) it.copy(draft = it.draft.copy(ticks = ticks), ticked = ticked) else it }
            }
        }
    }

    /** The day picked in the organisation calendar (`YYYY-MM-DD`). */
    fun pickDue(dayKey: String) {
        edit { it.copy(draft = it.draft.copy(dueDayKey = dayKey)) }
        scope.launch {
            val text = engine.taskShortDateText(dayKey)
            _form.update { ui -> if (ui?.draft?.dueDayKey == dayKey) ui.copy(dueText = text ?: dayKey) else ui }
        }
    }

    /** Something the page is not closed over without a question: what Cancel asks about, and a form still being brought back ([waiting]). */
    val unsaved: Boolean get() = waiting != null || changed

    /** Something typed, ticked or attached; not once the task itself is being sent. */
    private val changed: Boolean get() = _form.value.let { it != null && !current.sent && (it.changed || files?.changed == true) }

    /** Cancel: "Discard changes?" when something changed, else closes; closes at once while the task is being saved ([leaveSaving]). */
    fun cancelForm() {
        val ui = _form.value ?: return
        if (leaveSaving()) return
        if (changed) _form.value = ui.copy(confirmDiscard = true)
        else {
            saving?.cancel()
            closeForm(saved = false)
        }
    }

    /**
     * Cancel or back while the task itself is being saved (iOS `EditProjectTaskView`, `TaskCompletionPopupView`: Cancel is
     * never off, and the save is a `Task` that outlives the sheet): the page closes and the save carries on ([afterLeaving]).
     * False: nothing is being saved.
     */
    private fun leaveSaving(): Boolean {
        if (!current.sent) return false
        current.left = files?.leave() ?: { _ -> }
        current = SaveRun()
        saving = null
        _form.value = null
        _complete.value = null
        cancelDelete()
        return true
    }

    /** One left save's answer at a time ([afterLeaving]). */
    private val saying = Mutex()

    /**
     * The answer of a save of [title] whose page was left: its files stay or are taken back at once. What became of it is said
     * by the page underneath, with the task's name, once no form or step is open and no alert is showing: until then the
     * words would read as another task's.
     */
    private suspend fun afterLeaving(settle: (saved: Boolean) -> Unit, result: TaskSave, key: String, title: String) {
        val saved = when (result) {
            TaskSave.Saved, is TaskSave.SavedWith, TaskSave.PendingSync, TaskSave.NothingToSave -> true
            else -> false
        }
        settle(saved || result.maybeSaved)
        val words = if (saved) toastText(result, key) else null
        val refusal = if (saved) null else {
            // There is no page left to tick a line or try again on: "The task wasn't saved."
            val said = alertFor(result) {}.takeUnless { result is TaskSave.NotReady }
            ((said as? TaskAlert.Failed)?.message ?: engine.taskCopy("errors", "saveFailed"))?.let { TaskAlert.Failed(it, title) } ?: said ?: TaskAlert.RulesUnavailable(retry = {})
        }
        saying.withLock {
            while (!gone.value && (_form.value != null || _complete.value != null || _alert.value != null)) {
                combine(_form, _complete, _alert, gone) { form, step, alert, gone -> gone || (form == null && step == null && alert == null) }.first { it }
            }
            Feedback.saved(FeedbackOutcomes.task(result))
            if (refusal != null) _alert.value = refusal
            if (words != null) _toast.value = "$title · $words"
        }
    }

    /** "Discard": files on their way are stopped and what went up is taken back. Not once the task itself is being saved. */
    fun discard() {
        if (current.sent) return keepEditing()
        saving?.cancel()
        closeForm(saved = false)
    }

    /**
     * The page has closed: what is open on it or still waiting to open ([waiting]) goes, as the iPhone's sheets do, and what a
     * card said (its `actionError`). A form or a "Complete task" being sent stays until its answer has come.
     */
    fun pageClosed() {
        giveUpWaiting()
        _cardWrites.update { it.copy(refused = emptyMap()) }
        val sending = files?.uploading == true
        if (_form.value?.busy == false && !sending) discard()
        if (_complete.value?.busy == false && !sending) closeComplete()
        cancelDelete()
    }

    /**
     * The page is gone, perhaps because another of the person's companies opened: a save on its way goes on to its end, its files
     * first, in the company it was started in (iOS `AddProjectTaskView`, `TaskCompletionPopupView`: a `Task` that carries on;
     * known issue #1392). Nobody is there to try again, so files of one that did not go through are taken back.
     */
    fun pageGone() {
        gone.value = true
    }

    private fun closeForm(saved: Boolean) {
        _form.value = null
        cancelDelete()
        files?.close(saved)
    }

    fun keepEditing() = _form.update { it?.copy(confirmDiscard = false) }

    /** "Create task" / "Save changes". */
    fun saveForm() {
        val pressed = _form.value ?: return
        if (pressed.busy || files?.busy == true) return
        _form.value = pressed.copy(busy = true, errors = emptyMap())
        val run = SaveRun()
        current = run
        val missed = missedTicks
        saving = sendScope.launch {
            saveOnce(run, missed)
            // Not saved, or it would have closed: what went up is taken back, unless the task may have it ([TaskFilesController.keepSent]).
            if (gone.value && current === run && _form.value != null) closeForm(saved = false)
        }
    }

    private suspend fun saveOnce(run: SaveRun, missed: Int) {
        if (!ticksIn(missed)) {
            _form.update { it?.copy(busy = false) }
            return
        }
        val ui = _form.value ?: return
        // RULEBOOK §34 (P209): a job holding `JOB_TASK_LIMIT` tasks refuses the next new one, in the rulebook's
        // words, before anything is written. An edit is never refused.
        if (ui.editingId == null) {
            val limit = engine.jobTaskLimitError(ui.draft.locationId, latestTasks() ?: limitTasks)
            if (limit == null) {
                _form.update { it?.copy(busy = false) }
                return rulesUnavailable(retry = ::saveForm)
            }
            limit.value?.let { message ->
                _form.update { it?.copy(busy = false) }
                _alert.value = TaskAlert.Failed(message)
                return
            }
        }
        val draft = attached(ui)
        if (draft == null) {
            _form.update { it?.copy(busy = false) }
            return
        }
        run.sent = true
        val result = if (ui.task == null) editing.create(session, draft) else editing.update(session, ui.task, draft)
        run.sent = false
        run.left?.let { return afterLeaving(it, result, if (ui.editingId == null) "created" else "saved", ui.task?.text("title") ?: draft.title.trim()) }
        if (result.maybeSaved) files?.keepSent()
        _form.update { it?.copy(busy = false) }
        Feedback.saved(FeedbackOutcomes.task(result))
        when (result) {
            TaskSave.Saved, is TaskSave.SavedWith, TaskSave.PendingSync, TaskSave.NothingToSave -> {
                closeForm(saved = true)
                toast(result, if (ui.editingId == null) "created" else "saved")
            }
            is TaskSave.Invalid -> refuse(result.errors)
            else -> show(result, ::saveForm)
        }
    }

    /** Save was refused for [errors] (`taskFormErrors`): each stands under its field. The same ones again count again. */
    private fun refuse(errors: Map<String, String>) = _form.update { ui -> ui?.let { it.copy(errors = errors, refusals = it.refusals + 1) } }

    /**
     * [ui]'s draft with its files up and on it (web `TaskForm`: checked first, then sent, then saved once). Null: it can't
     * be saved, and why has been said.
     */
    private suspend fun attached(ui: TaskFormUi): TaskDraft? {
        val files = files?.takeIf { it.changed } ?: return ui.draft
        when (val refused = editing.formRefusal(session, ui.draft, creating = ui.editingId == null)) {
            null -> Unit
            is TaskSave.Invalid -> { refuse(refused.errors); return null }
            else -> { show(refused, ::saveForm); return null }
        }
        if (!files.sendAll()) return null
        return ui.draft.copy(id = files.taskId.takeIf { ui.editingId == null }, attachments = files.attachments())
    }

    // MARK: - Start / Reopen

    /** Start or Reopen (`TASK_ACTION_LABELS`) of [task], as its page shows it: one tap, one write. Complete opens [openComplete]. */
    fun act(task: JsonObject, action: String, isAssignee: Boolean) {
        if (_busy.value) return
        _busy.value = true
        scope.launch {
            val result = editing.act(session, task, action, isAssignee)
            _busy.value = false
            Feedback.saved(FeedbackOutcomes.task(result))
            when (result) {
                TaskSave.Saved, is TaskSave.SavedWith, TaskSave.PendingSync, TaskSave.NothingToSave -> toast(result, if (action == "reopen") "reopened" else "started")
                else -> show(result) { act(task, action, isAssignee) }
            }
        }
    }

    /**
     * The button on [task]'s card (iOS `runPrimaryAction`): Complete opens [openComplete]; Start and Reopen are the same
     * write as [act], with "Saving…" on that card only and a refusal under its button. With no rulebook answer, the alert
     * with Try again.
     */
    fun actOnCard(task: JsonObject, offered: TaskCardAction) {
        val taskId = task.text("id") ?: return
        val (action, _, isAssignee) = offered
        if (action == "complete") return openComplete(task, isAssignee)
        if (taskId in _cardWrites.value.saving) return
        cardTitles[taskId] = task.text("title").orEmpty()
        _cardWrites.update { TaskCardWrites(it.saving + taskId, it.refused - taskId) }
        scope.launch {
            val result = editing.act(session, task, action, isAssignee)
            _cardWrites.update { it.copy(saving = it.saving - taskId) }
            Feedback.saved(FeedbackOutcomes.task(result))
            when (result) {
                TaskSave.Saved, is TaskSave.SavedWith, TaskSave.PendingSync, TaskSave.NothingToSave -> toast(result, if (action == "reopen") "reopened" else "started")
                else -> when (val said = alertFor(result) { actOnCard(task, offered) }) {
                    is TaskAlert.Failed -> _cardWrites.update { it.copy(refused = it.refused + (taskId to said.message)) }
                    else -> _alert.value = said
                }
            }
        }
    }

    // MARK: - Complete

    /** "Complete": the complete step with the checklist as ticked so far and the notes as stored. */
    fun openComplete(task: JsonObject, isAssignee: Boolean) = openStep(task, isAssignee, before = null)

    private fun openStep(current: JsonObject, isAssignee: Boolean, before: Filled?) {
        val id = current.text("id") ?: return
        val task = before?.step?.task ?: current // As [open]: the task as the step first opened it.
        val items = itemsOf(task)
        val ticks = before?.step?.ticks ?: strings(task, "completedItemIds")
        scope.launch {
            val retry = { openStep(current, isAssignee, before) }
            val broughtBack = before != null
            val words = engine.taskCopyGroup("complete") ?: return@launch rulesUnavailable(broughtBack, retry)
            if (COMPLETE_KEYS.any { it !in words }) return@launch rulesUnavailable(broughtBack, retry)
            // The help under the checklist is New task's own, as on the iPhone.
            val helper = engine.taskCopyGroup("form")?.get(CHECKLIST_HELPER) ?: return@launch rulesUnavailable(broughtBack, retry)
            val copy = words + (CHECKLIST_HELPER to helper)
            val step = engine.taskCompleteStep(items.map(::itemRow), ticks) ?: return@launch rulesUnavailable(broughtBack, retry)
            val ticked = tickedIn(items, ticks) ?: return@launch rulesUnavailable(broughtBack, retry)
            val limits = engine.taskFieldLimits() ?: return@launch rulesUnavailable(broughtBack, retry)
            if (files?.open(id, "", task, proof = true, before = before?.files, givenUp = { givenUp(before) }) == false) return@launch rulesUnavailable(broughtBack, retry)
            if (givenUp(before)) return@launch
            waiting = null
            _complete.value = TaskCompleteUi(id, isAssignee, items, ticks, before?.step?.notes ?: task.text("completionNotes").orEmpty(), step, copy, limits["completionNotesMax"], task = task, ticked = ticked)
        }
    }

    /** A checklist line tapped: `taskToggleChecklistItem`, then `taskCompleteStep` again. */
    fun toggleTick(itemId: String) {
        val taskId = _complete.value?.takeIf { !it.busy }?.taskId ?: return
        sendScope.launch {
            ticking.withLock {
                val ui = _complete.value?.takeIf { it.taskId == taskId } ?: return@launch
                val ticks = engine.taskToggleChecklistItem(ui.ticks, itemId)
                val step = ticks?.let { engine.taskCompleteStep(ui.items.map(::itemRow), it) }
                val ticked = ticks?.let { tickedIn(ui.items, it) }
                if (ticks == null || step == null || ticked == null) {
                    missedTicks++
                    return@launch rulesUnavailable { toggleTick(itemId) }
                }
                _complete.update { if (it?.taskId == taskId) it.copy(ticks = ticks, ticked = ticked, step = step) else it }
            }
        }
    }

    /** "Notes"; not while the step is being saved ([edit]). */
    fun changeNotes(text: String) = _complete.update { ui -> if (ui == null || ui.busy) ui else ui.copy(notes = ui.notesMax?.let { text.take(it) } ?: text) }

    /** Cancel or back on the complete step; while the task is being saved, as [cancelForm]. */
    fun closeComplete() {
        if (leaveSaving()) return
        saving?.cancel()
        _complete.value = null
        files?.close(saved = false)
    }

    /** "Complete task" (enabled only when `taskCompleteStep.completeEnabled`). */
    fun completeTask() = finish(completing = true)

    /** "Save progress": the ticks and notes, the status unchanged. */
    fun saveProgress() = finish(completing = false)

    private fun finish(completing: Boolean) {
        val pressed = _complete.value ?: return
        val opened = pressed.task ?: return
        if (pressed.busy || files?.busy == true) return
        _complete.value = pressed.copy(busy = true)
        val run = SaveRun()
        current = run
        val missed = missedTicks
        saving = sendScope.launch {
            finishOnce(run, missed, opened, completing)
            // As [saveForm]'s.
            if (gone.value && current === run && _complete.value != null) closeComplete()
        }
    }

    private suspend fun finishOnce(run: SaveRun, missed: Int, opened: JsonObject, completing: Boolean) {
        if (!ticksIn(missed)) {
            _complete.update { it?.copy(busy = false) }
            return
        }
        val ui = _complete.value ?: return
        // The proof first: the task is written once, after every file is up (web `TaskComplete`).
        if (files?.changed == true) {
            val stop = editing.blocked()
            if (stop != null) show(stop) { finish(completing) }
            if (stop != null || !files.sendAll()) {
                _complete.update { it?.copy(busy = false) }
                return
            }
        }
        val proof = files?.proof() ?: TaskProof()
        run.sent = true
        val result = if (completing) editing.complete(session, opened, ui.ticks, ui.notes, ui.isAssignee, proof)
        else editing.saveProgress(session, opened, ui.ticks, ui.notes, ui.isAssignee, proof)
        run.sent = false
        run.left?.let { return afterLeaving(it, result, if (completing) "completed" else "progressSaved", opened.text("title").orEmpty()) }
        if (result.maybeSaved) files?.keepSent()
        _complete.update { it?.copy(busy = false) }
        Feedback.saved(FeedbackOutcomes.task(result))
        when (result) {
            TaskSave.Saved, is TaskSave.SavedWith, TaskSave.PendingSync, TaskSave.NothingToSave -> {
                _complete.value = null
                files?.close(saved = true)
                toast(result, if (completing) "completed" else "progressSaved")
            }
            is TaskSave.NotReady -> {
                result.task?.let { showLines(it, result.stored) }
                _alert.value = result.hint?.let { TaskAlert.Failed(it) } ?: return rulesUnavailable { finish(completing) }
            }
            else -> show(result) { finish(completing) }
        }
    }

    /**
     * The checklist of [task], as it would have been stored: with a line a colleague added since the step opened, or one they
     * unticked, so it can be ticked (iOS and web show the live lines). The next save is judged against the lines and ticks as
     * they are [stored] now, so ticking a line they unticked is this person's change; all else against the task as the step
     * opened it.
     */
    private suspend fun showLines(task: JsonObject, stored: JsonObject?) {
        val items = itemsOf(task)
        val ticks = strings(task, "completedItemIds")
        val step = engine.taskCompleteStep(items.map(::itemRow), ticks) ?: return
        val ticked = tickedIn(items, ticks) ?: return
        _complete.update { ui -> ui?.copy(items = items, ticks = ticks, ticked = ticked, step = step, task = ui.task?.let { if (stored == null) it else JsonObject(it + stored) }) }
    }

    // MARK: - Delete

    /** The question on its way ([askDelete]). */
    private var asking: Job? = null

    /** "Delete task": asks first, in `TASK_COPY.delete` words. A form or page closed meanwhile takes the question with it ([cancelDelete]). */
    fun askDelete(taskId: String, title: String) {
        asking?.cancel()
        asking = scope.launch {
            val heading = engine.taskCopy("delete", "title", mapOf("title" to title)) ?: return@launch rulesUnavailable { askDelete(taskId, title) }
            val body = engine.taskCopy("delete", "body") ?: return@launch rulesUnavailable { askDelete(taskId, title) }
            val confirm = engine.taskCopy("delete", "confirm") ?: return@launch rulesUnavailable { askDelete(taskId, title) }
            val cancel = engine.taskCopy("form", "cancel") ?: return@launch rulesUnavailable { askDelete(taskId, title) }
            _deleteConfirm.value = TaskDeleteConfirm(taskId, heading, body, confirm, cancel)
        }
    }

    fun cancelDelete() {
        asking?.cancel()
        _deleteConfirm.value = null
    }

    fun delete(taskId: String) {
        _deleteConfirm.value = null
        if (_busy.value) return
        _busy.value = true
        scope.launch {
            val result = editing.delete(session, taskId)
            _busy.value = false
            Feedback.saved(FeedbackOutcomes.task(result))
            when (result) {
                TaskSave.Saved, TaskSave.PendingSync, TaskSave.NothingToSave -> {
                    // "Delete task" on Edit: the form goes with its task.
                    if (_form.value?.editingId == taskId) closeForm(saved = false)
                    toast("deleted")
                    _deleted.value = true
                }
                else -> show(result) { delete(taskId) }
            }
        }
    }

    // MARK: - Alerts and toasts

    /** OK, or Cancel where a form brought back waits behind it: that gives the form up. */
    fun dismissAlert() {
        if ((_alert.value as? TaskAlert.RulesUnavailable)?.broughtBack == true) giveUpWaiting()
        _alert.value = null
    }

    fun retryAlert() {
        val alert = _alert.value as? TaskAlert.RulesUnavailable ?: return
        _alert.value = null
        alert.retry()
    }

    fun consumeToast() {
        _toast.value = null
    }

    /** What [result] says once the page has closed: the rulebook's own message in place of "Changes saved", else `TASK_COPY.toasts` [key]. */
    private suspend fun toast(result: TaskSave, key: String) {
        if (result != TaskSave.NothingToSave) _toast.value = toastText(result, key)
    }

    private suspend fun toastText(result: TaskSave, key: String): String? = when (result) {
        TaskSave.NothingToSave -> null
        is TaskSave.SavedWith -> result.message
        else -> engine.taskCopy("toasts", key)
    }

    private suspend fun toast(key: String) {
        _toast.value = engine.taskCopy("toasts", key)
    }

    private suspend fun show(result: TaskSave, retry: () -> Unit) {
        _alert.value = alertFor(result, retry)
    }

    private suspend fun alertFor(result: TaskSave, retry: () -> Unit): TaskAlert? = when (result) {
        is TaskSave.Failed -> TaskAlert.Failed(result.message)
        is TaskSave.OnlineOnly -> TaskAlert.Failed(result.message)
        is TaskSave.NotReady -> result.hint?.let { TaskAlert.Failed(it) } ?: TaskAlert.RulesUnavailable(retry)
        // RULEBOOK §34: a refused person reads `TASK_COPY.errors.noAccess`.
        TaskSave.NotAllowed -> engine.taskCopy("errors", "noAccess")?.let { TaskAlert.Failed(it) } ?: TaskAlert.RulesUnavailable(retry)
        TaskSave.RulesUnavailable, TaskSave.RulesUnavailableMaybeSaved -> TaskAlert.RulesUnavailable(retry)
        is TaskSave.Invalid -> TaskAlert.Failed(result.errors.values.joinToString("\n"))
        TaskSave.Saved, is TaskSave.SavedWith, TaskSave.PendingSync, TaskSave.NothingToSave -> null
    }

    private fun rulesUnavailable(broughtBack: Boolean = false, retry: () -> Unit) {
        if (broughtBack && waiting == null) return // Given up meanwhile: nothing waits behind the box.
        _alert.value = TaskAlert.RulesUnavailable(retry, broughtBack)
    }

    companion object {
        /** The `TASK_COPY.form` words both forms show (`TaskFormContent`). */
        internal val FORM_KEYS = listOf(
            "cancel", "titleLabel", "titlePlaceholder", "descriptionLabel", "descriptionPlaceholder", "locationLabel", "assigneesLabel",
            "dueDateLabel", "priorityLabel", "checklistLabel", "unsavedTitle", "unsavedBody", "discard", "keepEditing",
        )
        /** New task only. */
        internal val NEW_KEYS = listOf("titleNew", "create", CHECKLIST_HELPER)
        /** Edit task only. */
        internal val EDIT_KEYS = listOf("titleEdit", "save", "checklistEditHelper", "statusLabel", "statusCompletedHint")
        /** `TASK_COPY.form`'s help under a checklist: "Assignees tick every item before they can complete the task." */
        internal const val CHECKLIST_HELPER = "checklistHelper"
        /** The `TASK_COPY.complete` words the complete step shows (`TaskCompleteContent`). */
        internal val COMPLETE_KEYS = listOf("title", "notesLabel", "notesPlaceholder", "saveProgress", "confirm")

        /** The form's fields for a read task (`parseTaskDocument` row), as iOS `EditProjectTaskView` fills them. */
        fun draftOf(task: JsonObject): TaskDraft = TaskDraft(
            title = task.text("title").orEmpty(),
            details = task.text("details").orEmpty(),
            locationId = task.text("projectId").orEmpty(),
            managerIds = ids(task, "assignedManagerIds", "assignedManagerId"),
            operativeIds = ids(task, "assignedOperativeIds", "assignedOperativeId"),
            dueDayKey = task.text("dueDayKey")?.takeIf { it.isNotBlank() },
            priority = task.text("priority").orEmpty(),
            items = itemsOf(task),
            status = task.text("status").orEmpty(),
            ticks = ticksOf(task),
        )

        internal fun ticksOf(task: JsonObject): List<String> = strings(task, "completedItemIds")

        /** The many-ids list, with the single id first when the list lacks it (iOS reads both). */
        private fun ids(task: JsonObject, many: String, one: String): List<String> {
            val list = strings(task, many)
            val single = task.text(one)?.takeIf { it.isNotBlank() }
            return if (single == null || list.any { it.equals(single, ignoreCase = true) }) list else listOf(single) + list
        }

        internal fun itemsOf(task: JsonObject): List<TaskDraftItem> = (task["items"] as? JsonArray)?.mapNotNull { raw ->
            val item = raw as? JsonObject ?: return@mapNotNull null
            val id = item.text("id") ?: return@mapNotNull null
            TaskDraftItem(id, item.text("title").orEmpty(), item.text("description").orEmpty())
        } ?: emptyList()

        private fun strings(task: JsonObject, name: String): List<String> =
            (task[name] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content } ?: emptyList()

        private fun itemRow(item: TaskDraftItem) = JsonObject(mapOf("id" to JsonPrimitive(item.id), "title" to JsonPrimitive(item.title)))

        internal fun jobLine(job: JsonObject?): String? =
            job?.let { listOfNotNull(it.text("jobNumber"), it.text("siteName")).filter(String::isNotBlank).joinToString(" ") }?.ifBlank { null }

        /** The id of the task whose form or complete step [filled] holds; null for New task, or when it cannot be read. */
        fun taskIdIn(filled: String): String? = readFilled<Filled>(filled)?.let { it.form?.editingId ?: it.step?.taskId }

        /**
         * The button on each of [tasks]' cards, by task id: `taskActions(status).primary` with its `TASK_ACTION_LABELS` word,
         * where `taskAccess(role, { isAssignee }).canAct` (iOS `MyTasksRedesignTaskCard.canAct` and `primaryAction`); a task
         * the person may not act on is left out. Null: no rulebook answer.
         */
        suspend fun cardActionsFor(engine: RulebookEngine, board: TaskBoardState.Ready, tasks: List<JsonObject>): Map<String, TaskCardAction>? {
            if (tasks.isEmpty()) return emptyMap()
            val labels = engine.taskActionLabels() ?: return null
            val mayAct = mutableMapOf<Boolean, Boolean>()
            val primary = mutableMapOf<String, String>()
            val offered = mutableMapOf<String, TaskCardAction>()
            for (task in tasks) {
                val id = task.text("id") ?: continue
                val isAssignee = id in board.mineIds
                val may = mayAct.getOrPut(isAssignee) { (engine.taskAccess(board.role, isAssignee) ?: return null)["canAct"] == true }
                if (!may) continue
                val action = primary.getOrPut(task.text("status").orEmpty()) { (engine.taskActions(task.text("status").orEmpty()) ?: return null).primary }
                offered[id] = TaskCardAction(action, labels[action] ?: return null, isAssignee)
            }
            return offered
        }

        /**
         * The task page's buttons for [task]: `taskActions(status)` limited by `taskAccess(role, { isAssignee })`, with
         * `TASK_ACTION_LABELS` and `TASK_COPY.detail` words; [blocked] greys them out offline. Null: no rulebook answer.
         */
        suspend fun actionsFor(engine: RulebookEngine, board: TaskBoardState.Ready, task: JsonObject, blocked: String?): TaskActionsUi? {
            val id = task.text("id") ?: return null
            val isAssignee = id in board.mineIds
            val access = engine.taskAccess(board.role, isAssignee) ?: return null
            val acts = engine.taskActions(task.text("status").orEmpty()) ?: return null
            val labels = engine.taskActionLabels() ?: return null
            val detail = engine.taskCopyGroup("detail") ?: return null
            val canAct = access["canAct"] == true
            return TaskActionsUi(
                actions = if (canAct) acts.available.map { it to (labels[it] ?: return null) } else emptyList(),
                primary = acts.primary.takeIf { canAct },
                canEdit = access["canEdit"] == true,
                canDelete = access["canDelete"] == true,
                isAssignee = isAssignee,
                editLabel = detail["edit"] ?: return null,
                deleteLabel = detail["delete"] ?: return null,
                blocked = blocked,
            )
        }
    }
}
