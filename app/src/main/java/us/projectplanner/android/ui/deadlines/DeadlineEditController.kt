package us.projectplanner.android.ui.deadlines

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import us.projectplanner.android.R
import us.projectplanner.android.data.AttachableAudit
import us.projectplanner.android.data.AttachableAudits
import us.projectplanner.android.data.AttachmentOutcome
import us.projectplanner.android.data.AttachmentPlace
import us.projectplanner.android.data.AttachmentUploads
import us.projectplanner.android.data.DailyOverviewInput
import us.projectplanner.android.data.DeadlineAudit
import us.projectplanner.android.data.DeadlineDraft
import us.projectplanner.android.data.DeadlineEditing
import us.projectplanner.android.data.DeadlineFile
import us.projectplanner.android.data.DeadlineFormChoices
import us.projectplanner.android.data.DeadlineJob
import us.projectplanner.android.data.DeadlinePerson
import us.projectplanner.android.data.DeadlineRow
import us.projectplanner.android.data.DeadlineSave
import us.projectplanner.android.data.DeadlinesState
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.StoredUpload
import us.projectplanner.android.data.UploadSource
import us.projectplanner.android.data.startedAgain
import us.projectplanner.android.rulebook.DeadlineCopy
import us.projectplanner.android.rulebook.DeadlineDependants
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.deadlineDayText
import us.projectplanner.android.rulebook.deadlineDisplays
import us.projectplanner.android.rulebook.deadlineFormKept
import us.projectplanner.android.rulebook.deadlineFormOverNewer
import us.projectplanner.android.rulebook.deadlineFormTrades
import us.projectplanner.android.rulebook.deadlineFormValues
import us.projectplanner.android.rulebook.deadlineMovedNote
import us.projectplanner.android.rulebook.deadlineRescheduleReasonError
import us.projectplanner.android.rulebook.deadlineRescheduleReasons
import us.projectplanner.android.rulebook.organizationDayStartMs
import us.projectplanner.android.rulebook.organizationWeek
import us.projectplanner.android.rulebook.organizationWeekStartDayKeyOf
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.feedback.FeedbackOutcomes
import us.projectplanner.android.ui.files.AttachmentIntake
import us.projectplanner.android.ui.files.ComingFiles
import us.projectplanner.android.ui.files.FilledFile
import us.projectplanner.android.ui.files.PickResult
import us.projectplanner.android.ui.files.PickedFile
import us.projectplanner.android.ui.files.asFilled
import us.projectplanner.android.ui.files.readFilled
import java.io.File
import java.util.UUID

/** The job's name on the Deadlines pages and in the notice: "site · job number". */
internal fun jobLine(job: JsonObject): String = listOfNotNull(job.text("siteName"), job.text("jobNumber")).filter(String::isNotBlank).joinToString(" · ")

/**
 * The floors the form offers as chips, in the order the iPhone and the website offer them. The rulebook has no list of
 * them yet (web proposal P633); anything else is typed under "Custom".
 */
internal val DEADLINE_FLOORS = listOf(
    "Ground Floor", "1st Floor", "2nd Floor", "3rd Floor", "4th Floor", "5th Floor", "6th Floor", "7th Floor", "8th Floor",
    "Roof", "Risers", "External", "Basement", "Multiple floors",
)

/** The form as typed and tapped. A day not chosen is null, never a stand-in day. */
@Serializable
data class DeadlineFormFields(
    val title: String = "",
    val detail: String = "",
    /** The floor chips picked, in the order they were picked. */
    val floors: List<String> = emptyList(),
    val customFloor: Boolean = false,
    val customFloors: String = "",
    val trade: String? = null,
    val hasStart: Boolean = false,
    val startDayKey: String? = null,
    val dueDayKey: String? = null,
    val people: List<String> = emptyList(),
    val critical: Boolean = false,
    val reminder: Boolean = false,
)

/** The form showing [values], as `deadlineFormValues` gives them: a floor with no chip of its own goes under "Custom". */
private fun deadlineFormFields(values: JsonObject): DeadlineFormFields {
    fun on(name: String) = (values[name] as? JsonPrimitive)?.booleanOrNull == true
    val floors = values.strings("locations")
    val custom = floors.filterNot { it in DEADLINE_FLOORS }
    return DeadlineFormFields(
        title = values.text("title").orEmpty(),
        detail = values.text("detail").orEmpty(),
        floors = floors.filter { it in DEADLINE_FLOORS },
        customFloor = custom.isNotEmpty(),
        customFloors = custom.joinToString(", "),
        trade = values.text("trade"),
        hasStart = values.text("start") != null,
        startDayKey = values.text("start"),
        dueDayKey = values.text("due")?.takeIf { it.isNotEmpty() },
        people = values.strings("people"),
        critical = on("critical"),
        reminder = on("reminder"),
    )
}

private fun JsonObject.strings(name: String): List<String> =
    (this[name] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content } ?: emptyList()

/** The New / Edit deadline page (iOS `DLEditDeadlineScreen`). */
data class DeadlineFormUi(
    /** Null: a new deadline. */
    val opened: DeadlineCopy?,
    /** The deadline's id; a new one's is made when the form opens and kept, so saving again after a lost answer never adds it twice. */
    val id: String,
    val job: DeadlineJob,
    val fields: DeadlineFormFields,
    val trades: List<String>,
    val people: List<DeadlinePerson>,
    /** The linked site audit: `deadlineSiteAuditTitle` is its title. */
    val siteAudit: DeadlineAudit?,
    val startText: String = "",
    val dueText: String = "",
    /** Why it can't be saved as it stands, in the rulebook's words; null: it can. */
    val hold: DeadlineSave? = null,
    /** What the form was last filled with (`deadlineFormValues`, or `deadlineFormOverNewer`'s form); null: nothing was. */
    val filled: JsonObject? = null,
    /** Somebody else has saved or deleted the deadline since, and what was typed is not over theirs: this copy is never saved, whatever is typed. */
    val overtaken: DeadlineSave? = null,
    /** `deadlineFormOverNewer`'s message, once what was typed was kept over somebody else's change; with [overtaken]: they deleted it. */
    val said: String? = null,
    val busy: Boolean = false,
    /** The file picked and not saved yet. */
    val picked: PickedFile? = null,
    /** [picked] once it is up. It stays up while a refused save is tried again, so it is never sent twice. */
    val stored: StoredUpload? = null,
    /** [picked] is going up: the form can still be closed, which stops it. */
    val uploading: Boolean = false,
) {
    /** The file the deadline will have, by name; null: none. */
    val fileName: String? get() = picked?.name ?: opened?.item?.text("fileName")?.takeIf { it.isNotBlank() }

    /** Stored without a due date: a day put in can be taken out again (iOS "Clear due date"). A new one always has a day. */
    val mayClearDue: Boolean get() = opened != null && opened.item.text("dueDayKey").isNullOrBlank()

    /** The people on this job (`deadlinePeopleForJob`), and whether every one of them is ticked. */
    private val live: List<String> get() = people.filter { it.isLive }.map { it.id }
    val allLive: Boolean get() = fields.people.containsAll(live)

    /** "Select all live users", or "Clear live" while they all are ticked (iOS `whoSection`): whoever else is ticked stays. */
    fun liveTapped(): DeadlineFormFields = fields.copy(people = if (allLive) fields.people - live.toSet() else (fields.people + live).distinct())

    /**
     * The floors as the form was filled with them while nobody has touched them: the chips and "Custom" would put them in
     * another order, and the first one is what older apps show. Else as picked and typed.
     */
    private val floors: List<String>
        get() {
            fun DeadlineFormFields.picked() = Triple(floors, customFloor, customFloors)
            if (filled != null && deadlineFormFields(filled).picked() == fields.picked()) return filled.strings("locations")
            return fields.floors + if (fields.customFloor) fields.customFloors.split(",") else emptyList()
        }

    /** What is saved. The floors go as typed: the rulebook trims them and drops repeats. */
    val draft: DeadlineDraft
        get() = DeadlineDraft(
            title = fields.title,
            detail = fields.detail,
            floors = floors,
            trade = fields.trade,
            dueDayKey = fields.dueDayKey,
            startDayKey = if (fields.hasStart) fields.startDayKey else null,
            critical = fields.critical,
            reminder = fields.reminder,
            // As stored, then as ticked: somebody kept is shown first and still saved where they were.
            people = fields.people.mapNotNull { id -> people.firstOrNull { it.id == id } },
            siteAudit = siteAudit,
            file = if (picked != null && stored != null) DeadlineFile(picked.name, stored.url) else null,
        )
}

/** What the form attaches with: the upload, a picked file's checks, and the job's site audits (null: none are offered). */
class DeadlineAttaching(val uploads: AttachmentUploads, val intake: AttachmentIntake, val audits: Flow<AttachableAudits>?)

/** The Reschedule page (iOS `DLRescheduleSheet`). */
data class DeadlineRescheduleUi(
    val opened: DeadlineCopy,
    val job: DeadlineJob,
    val title: String,
    /** The due day now, or the rulebook's "No due date". */
    val currentText: String,
    val currentDayKey: String?,
    val dayKey: String?,
    /** The Monday of that week in words; empty with no day (iOS `DLFormat.weekCommencing`). */
    val currentWeek: String = "",
    val dayText: String = "",
    val dayWeek: String = "",
    /** `deadlineMovedNote` from the day it has to the day picked; empty while they are the same or one is missing. */
    val movedNote: String = "",
    /** `deadlineDependants`: what waits on this one, said while the day picked is [later]. */
    val dependants: DeadlineDependants = DeadlineDependants(),
    /** `DEADLINE_RESCHEDULE_REASONS`. */
    val reasons: List<String>,
    val reason: String? = null,
    val note: String = "",
    /** `deadlineRescheduleReasonError`: this reason needs a note. */
    val noteRequired: Boolean = false,
    val hold: DeadlineSave? = null,
    /** Somebody else has saved the deadline since: this copy is never saved, whatever is picked, until the page is opened on theirs. */
    val overtaken: DeadlineSave? = null,
    val busy: Boolean = false,
) {
    /** Later than now: drawn red, earlier green. Colour only. */
    val later: Boolean get() = currentDayKey != null && dayKey != null && dayKey > currentDayKey
}

/** The deadline as stored now, when somebody else's change to it is why this one did not go through. */
private val DeadlineSave.newer: DeadlineCopy?
    get() = when (this) {
        is DeadlineSave.Refused -> newer
        is DeadlineSave.Unconfirmed -> newer
        else -> null
    }

/** Somebody else deleted it meanwhile. */
private val DeadlineSave.deleted: Boolean
    get() = when (this) {
        is DeadlineSave.Refused -> deleted
        is DeadlineSave.Unconfirmed -> deleted
        else -> false
    }

/** What a change says when it did not go through. */
sealed interface DeadlineAlert {
    /** In plain words. */
    data class Words(val message: String) : DeadlineAlert
    data object NotAllowed : DeadlineAlert
    data object NotSaved : DeadlineAlert

    /** The file did not go up, so the deadline was not saved. */
    data object FileNotAttached : DeadlineAlert

    /** Sent, but no answer came back: it may be saved already, and pressing again is safe. */
    data object NotConfirmed : DeadlineAlert

    /** The same, and somebody else has changed or deleted the deadline since: "Not confirmed — reload and check." */
    data object Overtaken : DeadlineAlert

    /** "Couldn't load the rules — try again"; [retry] null once the form that asked has closed, with nothing to repeat: OK only. */
    data class RulesUnavailable(val retry: (() -> Unit)?) : DeadlineAlert

    /** [why], told once its form or Reschedule had closed: the title names the [deadline] it is about. */
    data class Late(val deadline: String, val why: DeadlineAlert) : DeadlineAlert
}

/** Whether changes can be made now: [blocked] null when they can. */
data class DeadlineGate(val blocked: DeadlineSave?)

/**
 * The deadline changes on screen (parity A43): New deadline, Edit, Reschedule, Save progress, Mark complete and Reopen.
 * It holds what is typed and hands it to [DeadlineEditing]. What is valid, what is stored and the words are the
 * rulebook's; every page stays open until the server has answered, so a refusal keeps what was typed, unless the person
 * closes it first: the save then carries on, and a refusal still says so.
 */
class DeadlineEditController(
    private val engine: RulebookEngine,
    private val editing: DeadlineEditing,
    private val scope: CoroutineScope,
    private val session: Session,
    /** The job's deadlines as the page shows them now. */
    private val current: () -> DeadlinesState.Ready?,
    private val formChoices: suspend (DeadlinesState.Ready) -> DeadlineFormChoices?,
    private val newId: () -> String = { UUID.randomUUID().toString().uppercase() },
    /** The phone's clock (UTC ms); only ever turned into a day by the rulebook, in the organisation's zone. */
    private val nowMs: () -> Long = System::currentTimeMillis,
    /** Null: nothing can be attached here (tests of the rest of the form). */
    private val attaching: DeadlineAttaching? = null,
    /** Somebody pressed Try again ([us.projectplanner.android.data.PlannedListener.retryAsks]): what had no answer is asked again. */
    asked: Flow<Unit>? = null,
    /** Runs Save, its file first, to its end: one that outlives the page ([pageGone]). */
    private val sendScope: CoroutineScope = scope,
) {
    /** The job's site audits to attach, read while the choice is open; null: not offered. */
    val audits: StateFlow<AttachableAudits>? = attaching?.audits?.stateIn(scope, SharingStarted.WhileSubscribed(5_000), AttachableAudits.Loading)

    /** Links of files a save without an answer named: the deadline may have them, so they are never taken back. */
    private val perhapsSaved = mutableSetOf<String>()

    private val _form = MutableStateFlow<DeadlineFormUi?>(null)
    val form: StateFlow<DeadlineFormUi?> = _form

    private val _reschedule = MutableStateFlow<DeadlineRescheduleUi?>(null)
    val reschedule: StateFlow<DeadlineRescheduleUi?> = _reschedule

    private val _alert = MutableStateFlow<DeadlineAlert?>(null)
    val alert: StateFlow<DeadlineAlert?> = _alert

    /** The same for the app to say once the page has closed ([us.projectplanner.android.ui.nav.SaysWhatFailed]). */
    val failed: Flow<LateReason?> = _alert.map { it?.lateReason() }

    /** A Save progress, Mark complete or Reopen is on its way. */
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy

    /** Null until the rulebook has said whether changes can be made; asked again whenever the connection changes, and on a Try again while it had no answer. */
    val gate: StateFlow<DeadlineGate?> = editing.connection.map { DeadlineGate(editing.blocked(session)) }
        .startedAgain(asked) { it.blocked == DeadlineSave.RulesUnavailable }
        .stateIn(scope, SharingStarted.Eagerly, null)

    init {
        // What Save would say, under the open form's or Reschedule's button, while it had no answer.
        if (asked != null) scope.launch {
            asked.collect {
                _form.value?.takeIf { it.hold == DeadlineSave.RulesUnavailable }?.let { change(it.fields) }
                _reschedule.value?.takeIf { it.hold == DeadlineSave.RulesUnavailable }?.let { move -> check(move) }
            }
        }
    }

    private var checking: Job? = null
    private var saving: Job? = null

    /** A form on its way: it waits for the company's lists. A second tap meanwhile opens nothing, so it never replaces what is typed by then. */
    private var openingForm: Job? = null
    private val _opening = MutableStateFlow(false)
    val opening: StateFlow<Boolean> = _opening

    /** Counts forms and Reschedule pages closed, so a late answer changes only the page that saved. */
    private var formsClosed = 0

    /** The page is gone for good ([pageGone]): nobody presses Save again. */
    private var gone = false
    private var movesClosed = 0

    private fun job(state: DeadlinesState.Ready) =
        DeadlineJob(state.job.text("id").orEmpty(), smallWorks = state.job.text("collection") == "smallWorks", name = jobLine(state.job))

    private fun row(state: DeadlinesState.Ready, id: String): DeadlineRow? = state.rows.firstOrNull { it.item.text("id") == id }

    private fun rulesUnavailable(retry: () -> Unit) {
        _alert.value = DeadlineAlert.RulesUnavailable(retry)
    }

    // MARK: - New / Edit

    /** "Add deadline", as `deadlineFormValues` opens a new one: due and starting on the company's today, "General", the reminder on. */
    fun openNew() = openForm(::openNew) { state ->
        val choices = formChoices(state) ?: return@openForm rulesUnavailable(::openNew)
        val trades = engine.deadlineFormTrades(null) ?: return@openForm rulesUnavailable(::openNew)
        val values = engine.deadlineFormValues(null, nowMs(), session.timeZone) ?: return@openForm rulesUnavailable(::openNew)
        _form.value = checked(DeadlineFormUi(
            opened = null, id = newId(), job = job(state),
            fields = deadlineFormFields(values), filled = values,
            trades = trades, people = choices.people, siteAudit = null,
        )) ?: return@openForm rulesUnavailable(::openNew)
    }

    /** "Edit deadline": the form filled with the deadline as the rulebook read it. A due date it does not have is left unchosen. */
    fun openEdit(id: String): Unit = openForm({ openEdit(id) }) { state ->
        val copy = row(state, id)?.copy ?: return@openForm
        _form.value = filled(state, copy) ?: return@openForm rulesUnavailable { openEdit(id) }
    }

    /** The form, opened on [copy] of the deadline. Null: no answer. */
    private suspend fun filled(state: DeadlinesState.Ready, copy: DeadlineCopy): DeadlineFormUi? {
        val people = formChoices(state)?.people ?: return null
        val values = engine.deadlineFormValues(copy.item, nowMs(), session.timeZone) ?: return null
        return checked(DeadlineFormUi(
            opened = copy, id = copy.item.text("id").orEmpty(), job = job(state), fields = DeadlineFormFields(), trades = emptyList(), people = people, siteAudit = null,
        ).showing(values, copy) ?: return null)
    }

    /** The form showing [values] (`deadlineFormValues`), its next save made on [stored]. Null: no answer. */
    private suspend fun DeadlineFormUi.showing(values: JsonObject, stored: DeadlineCopy): DeadlineFormUi? {
        // The trades to pick from (`deadlineFormTrades`), the stored deadline's own among them however it is spelled.
        val offered = engine.deadlineFormTrades(stored.item.text("trade")) ?: return null
        val shown = deadlineFormFields(values)
        // Who and which audit is on it and not offered (they left, or it cannot be found) stays until it is taken off
        // (`deadlineFormKept`, 1.190.0, points 39 and 40), shown first.
        val kept = engine.deadlineFormKept(stored.item, people.map { it.id }, audits = emptyList()) ?: return null
        // An offered person's id as the deadline has it, whatever its letter case: ticked, and saved as it is stored.
        val onIt = shown.people + stored.item.strings("assigneeUserIds")
        val offeredPeople = people.map { person -> onIt.firstOrNull { it.equals(person.id, ignoreCase = true) }?.let { person.copy(id = it) } ?: person }
        val audit = values.text("auditId").orEmpty()
        return copy(
            opened = stored, filled = values,
            // The start day comes back when its switch is turned on again.
            fields = shown.copy(startDayKey = shown.startDayKey ?: fields.startDayKey),
            trades = offered,
            people = kept.people.map { DeadlinePerson(it.id, it.name, it.subtitle, it.isLive) } + offeredPeople,
            siteAudit = if (audit.isEmpty()) null else siteAudit?.takeIf { it.id == audit } ?: DeadlineAudit(audit, kept.auditTitle.takeIf { kept.auditId == audit }.orEmpty()),
        )
    }

    /**
     * Somebody else changed or deleted the deadline while the form was open ([result]): what was typed is kept over theirs
     * and the form says so in the rulebook's words (`deadlineFormOverNewer`); saving again is made on theirs. One deleted
     * can't be saved: what was typed stays to be copied. The picked file stays, up or not, and is named when they attached
     * another one, which saving again replaces (P793). No answer: nothing changes, that copy is never sent again, and it can
     * be asked again ([refreshForm]).
     */
    private suspend fun keepTyped(result: DeadlineSave) {
        val ui = _form.value ?: return
        val mine = formsClosed
        val newer = result.newer
        val over = engine.deadlineFormOverNewer(
            ui.opened?.item, ui.draft.values(), newer?.item, session.timeZone, pickedFileName = ui.picked?.name, pickedFileURL = ui.stored?.url,
        )
        val next = when {
            over == null -> null
            newer == null -> ui.copy(overtaken = result, said = over.message)
            else -> ui.showing(over.form, newer)?.let { checked(it.copy(overtaken = null, said = over.message)) }
        }
        // Closed while the rulebook was asked: that it was not saved is still said, with nothing to keep.
        if (formsClosed != mine) {
            dropFile(ui)
            return tellClosed(result, ui.fields.title)
        }
        if (over == null || next == null) {
            _form.update { it?.copy(busy = false, overtaken = result, said = null) }
            return rulesUnavailable(::refreshForm)
        }
        checking?.cancel()
        _form.value = next.copy(busy = false)
        _alert.value = DeadlineAlert.Words(over.message)
    }

    /** Asks again what [keepTyped] had no answer for. */
    fun refreshForm() {
        val ui = _form.value ?: return
        val result = ui.overtaken ?: return
        if (ui.busy || ui.said != null) return
        _form.value = ui.copy(busy = true)
        saving = scope.launch { keepTyped(result) }
    }

    /** [block] on the deadlines shown now, when changes can be made; else why not. */
    private fun open(retry: () -> Unit, block: suspend (DeadlinesState.Ready) -> Unit) {
        opened(retry, block)
    }

    private fun opened(retry: () -> Unit, block: suspend (DeadlinesState.Ready) -> Unit): Job? {
        val state = current() ?: return null
        return scope.launch {
            when (val blocked = editing.blocked(session)) {
                null -> block(state)
                else -> tell(blocked, retry)
            }
        }
    }

    /** [open] for a form: one at a time, and none over a form that is open. */
    private fun openForm(retry: () -> Unit, block: suspend (DeadlinesState.Ready) -> Unit) {
        if (_form.value != null || openingForm?.isActive == true) return
        val job = opened(retry, block) ?: return
        openingForm = job
        _opening.value = job.isActive
        job.invokeOnCompletion { if (openingForm === job) _opening.value = false }
    }

    /** Back while a form is on its way: it does not open any more. */
    fun stopOpening() {
        openingForm?.cancel()
    }

    /** [ui] with its days in words and what Save would say. Null: no answer. */
    private suspend fun checked(ui: DeadlineFormUi): DeadlineFormUi? {
        suspend fun day(key: String?): String? = if (key == null) "" else engine.deadlineDayText(key, withYear = true)
        return ui.copy(
            startText = day(ui.fields.startDayKey) ?: return null,
            dueText = day(ui.fields.dueDayKey) ?: return null,
            hold = editing.formRefusal(session, ui.job, ui.opened, ui.id, ui.draft),
        )
    }

    fun change(fields: DeadlineFormFields) {
        val before = _form.value ?: return
        if (before.busy) return
        _form.value = before.copy(fields = fields)
        checking?.cancel()
        checking = scope.launch {
            val answer = _form.value?.takeIf { it.fields == fields }?.let { checked(it) ?: it.copy(hold = DeadlineSave.RulesUnavailable) } ?: return@launch
            _form.update { if (it?.fields == fields) it.copy(startText = answer.startText, dueText = answer.dueText, hold = answer.hold) else it }
        }
    }

    /** The start switch: turned on with no start day it begins on today, as both other apps; the day stays when turned off. */
    fun toggleStart(on: Boolean) {
        val fields = _form.value?.fields ?: return
        if (!on || fields.startDayKey != null) return change(fields.copy(hasStart = on))
        withToday({ toggleStart(true) }) { today -> _form.value?.fields?.let { change(it.copy(hasStart = true, startDayKey = it.startDayKey ?: today)) } }
    }

    /** "No due date" tapped: the company's today, to change from there (iOS `duePicked`). */
    fun addDue() = withToday(::addDue) { today -> _form.value?.fields?.takeIf { it.dueDayKey == null }?.let { change(it.copy(dueDayKey = today)) } }

    /** "Clear due date", on one stored without ([DeadlineFormUi.mayClearDue]): what a save without a day means is the rulebook's. */
    fun clearDue() {
        val ui = _form.value ?: return
        if (ui.mayClearDue) change(ui.fields.copy(dueDayKey = null))
    }

    private fun withToday(again: () -> Unit, put: (String) -> Unit) {
        scope.launch { put(engine.dayKeyInOrganizationZone(DailyOverviewInput.iso(nowMs()), session.timeZone) ?: return@launch rulesUnavailable(again)) }
    }

    // MARK: - When Android closes the app (known issue #810)

    /** Somebody else's change or deletion that stopped a save. No [message]: that save was never answered. */
    @Serializable
    private data class KeptAnswer(val message: String?, val newer: DeadlineCopy?, val deleted: Boolean) {
        fun back(): DeadlineSave = if (message == null) DeadlineSave.Unconfirmed(newer, deleted) else DeadlineSave.Refused(message, newer, deleted)

        companion object {
            fun of(answer: DeadlineSave) = KeptAnswer((answer as? DeadlineSave.Refused)?.message, answer.newer, answer.deleted)
        }
    }

    /** [DeadlineFormUi] with the copy it was opened on, so a deadline somebody else changed since is still noticed; its file by where the copy is. */
    @Serializable
    private data class KeptForm(
        val id: String,
        val job: DeadlineJob,
        val fields: DeadlineFormFields,
        val opened: DeadlineCopy? = null,
        val trades: List<String> = emptyList(),
        val people: List<DeadlinePerson> = emptyList(),
        val siteAudit: DeadlineAudit? = null,
        val startText: String = "",
        val dueText: String = "",
        val filled: JsonObject? = null,
        val overtaken: KeptAnswer? = null,
        val said: String? = null,
        val picked: FilledFile? = null,
        val pickedType: String = "",
        val stored: StoredUpload? = null,
        /** A deadline may name [stored] already ([perhapsSaved]). */
        val perhapsSaved: Boolean = false,
    )

    @Serializable
    private data class KeptMove(
        val opened: DeadlineCopy,
        val job: DeadlineJob,
        val title: String,
        val currentText: String,
        val currentDayKey: String?,
        val dayKey: String?,
        val currentWeek: String,
        val dependants: DeadlineDependants,
        val reasons: List<String>,
        val reason: String?,
        val note: String,
        val overtaken: KeptAnswer?,
    )

    @Serializable
    private data class Kept(val form: KeptForm? = null, val move: KeptMove? = null)

    /** The open form or Reschedule, for `KeepFilledForm`; null while neither is open, and while it is saved. */
    fun kept(): String? {
        val form = _form.value?.takeIf { !it.busy }?.run {
            KeptForm(
                id, job, fields, opened, trades, people, siteAudit, startText, dueText, filled, overtaken?.let { KeptAnswer.of(it) }, said,
                picked?.let { FilledFile.of(it.source) }, picked?.contentType.orEmpty(), stored, stored?.url in perhapsSaved,
            )
        }
        val move = _reschedule.value?.takeIf { !it.busy }?.run {
            KeptMove(opened, job, title, currentText, currentDayKey, dayKey, currentWeek, dependants, reasons, reason, note, overtaken?.let { KeptAnswer.of(it) })
        }
        return if (form == null && move == null) null else Kept(form, move).asFilled()
    }

    /**
     * [kept] back after Android closed the app, its days in words and what Save would say asked again. [unreadable] is said
     * when the picked file's copy has gone from the phone. An open form or Reschedule stays.
     */
    fun bringBack(kept: String, unreadable: String? = null) {
        if (_form.value != null || _reschedule.value != null) return
        val before = readFilled<Kept>(kept) ?: return
        before.form?.run {
            // Once it is up only its name and link are needed; not up yet, a copy gone from the phone has to be picked again.
            val source = picked?.source() ?: picked?.takeIf { stored != null }?.let { UploadSource(File(it.path), it.name, it.type, it.photo) }
            if (perhapsSaved && stored != null) this@DeadlineEditController.perhapsSaved += stored.url
            _form.value = DeadlineFormUi(
                opened, id, job, fields, trades, people, siteAudit, startText, dueText, filled = filled, overtaken = overtaken?.back(), said = said,
                picked = source?.let { PickedFile(it, pickedType) }, stored = stored,
            )
            if (picked != null && source == null) unreadable?.let(::pickFailed)
            change(fields)
        }
        before.move?.run {
            val move = DeadlineRescheduleUi(
                opened, job, title, currentText, currentDayKey, dayKey, currentWeek, dependants = dependants, reasons = reasons, reason = reason, note = note,
                overtaken = overtaken?.back(),
            )
            _reschedule.value = move
            check(move)
        }
    }

    // MARK: - Attach

    private val _fileComing = MutableStateFlow(false)

    /** A file is on its way from the phone, or being checked: Save waits for it, or it would go without it. */
    val fileComing: StateFlow<Boolean> = _fileComing
    private val coming = ComingFiles(scope) { n -> _fileComing.value = n > 0 }

    /** Copies a picked file here, with the form: turning the phone does not lose it. The one picked last is kept, whichever comes last. */
    fun bringFile(work: suspend (wanted: () -> Boolean) -> Unit) = coming.bringInstead(work)

    /** "Stop waiting": the form goes on without the file on its way, with the one it had. */
    fun stopWaiting() = coming.stopWaiting()

    /** Whether a file with this name, type and size may be picked; when not, it says why. */
    suspend fun mayPick(name: String, type: String?, sizeBytes: Long): Boolean = when (val refused = attaching?.intake?.before(name, type, sizeBytes)) {
        null -> true
        else -> false.also { say(refused) {} }
    }

    /** A file or photo picked for the deadline, in place of the one picked before (iOS "File"). */
    fun pickFile(source: UploadSource) {
        val intake = attaching?.intake ?: return
        val form = _form.value?.id
        coming.bringInstead { wanted ->
            val result = intake.take(source)
            val now = _form.value?.takeIf { wanted() && it.id == form && !it.busy }
            when {
                now == null -> intake.drop(source, result)
                result is PickResult.Ready -> {
                    _form.value = now.copy(picked = result.file, stored = null)
                    dropFile(now)
                }
                else -> say(result) { pickFile(source) }
            }
        }
    }

    private fun say(result: PickResult, retry: () -> Unit) = when (result) {
        is PickResult.Ready -> Unit
        is PickResult.Refused -> pickFailed(result.message)
        PickResult.RulesUnavailable -> rulesUnavailable(retry)
    }

    /** [message]: the picked file could not be read. */
    fun pickFailed(message: String) {
        _alert.value = DeadlineAlert.Words(message)
    }

    /** A site audit chosen for the deadline, or none (iOS `DLSiteAuditAttachSheet`). */
    fun pickAudit(audit: AttachableAudit?) = _form.update { ui -> if (ui == null || ui.busy) ui else ui.copy(siteAudit = audit?.let { DeadlineAudit(it.id, it.title) }) }

    /** [ui]'s picked file is not wanted any more: the app's copy goes, and the uploaded one unless a deadline may name it. */
    private fun dropFile(ui: DeadlineFormUi) {
        val from = attaching ?: return
        ui.picked?.let { sendScope.launch { from.intake.drop(it.source) } }
        ui.stored?.takeIf { it.url !in perhapsSaved }?.let { from.uploads.takeBack(session, listOf(it)) }
    }

    /** [ui] with its picked file up. Null: it is not, and why has been said. */
    private suspend fun uploaded(ui: DeadlineFormUi): DeadlineFormUi? {
        if (ui.picked == null || ui.stored != null || attaching == null) return ui
        val mine = formsClosed
        val blocked = editing.blocked(session)
        // Closed before the file went: nothing is sent, as when it is closed while the file is going up.
        if (formsClosed != mine) {
            dropFile(ui)
            editing.settleUnconfirmed()
            return null
        }
        blocked?.let { tell(it, ::saveForm); return null }
        _form.update { it?.copy(uploading = true) }
        val outcome = attaching.uploads.upload(session, AttachmentPlace.Deadline(ui.job.id), ui.picked.source, STALL_MS)
        val stored = (outcome as? AttachmentOutcome.Stored)?.file
        _form.update { it?.copy(uploading = false, stored = stored) }
        when (outcome) {
            is AttachmentOutcome.Stored -> return ui.copy(stored = stored)
            is AttachmentOutcome.Refused -> _alert.value = DeadlineAlert.Words(outcome.message)
            AttachmentOutcome.RulesUnavailable -> rulesUnavailable(::saveForm)
            is AttachmentOutcome.Failed -> _alert.value = DeadlineAlert.FileNotAttached
        }
        return null
    }

    /** The page has closed: its sheets go with it, as the iPhone's do; one being saved, its file included, stays until its answer has come. */
    fun pageClosed() {
        stopOpening()
        if (_form.value?.busy == false) closeForm()
        if (_reschedule.value?.busy == false) closeReschedule()
    }

    /**
     * The page is gone, perhaps because another of the person's companies opened: a save on its way goes on to its end, its file
     * first, for the job it was opened on (iOS `commit`, a `Task` that carries on; known issue #1392).
     */
    fun pageGone() {
        gone = true
    }

    /**
     * The cross and back: closes the form. While its file is going up that is stopped, and nothing is saved. A save on its
     * way carries on (iOS's cross is never greyed out; owner decision 17 Nov: a save never sticks on "Saving…"), and says so
     * when it did not go through ([tellClosed]).
     */
    fun closeForm() {
        val ui = _form.value ?: return
        checking?.cancel()
        formsClosed++
        _form.value = null
        coming.formClosed()
        if (ui.busy && !ui.uploading) return
        // Only this form's own upload: one closed before it may still be saving.
        if (ui.uploading) saving?.cancel()
        dropFile(ui)
        // A save whose answer never came: nobody presses again now, so find out and tell whoever it put on the deadline.
        editing.settleUnconfirmed()
    }

    fun saveForm() {
        val ui = _form.value ?: return
        if (ui.busy || ui.overtaken != null || _fileComing.value) return
        _form.value = ui.copy(busy = true)
        val mine = formsClosed
        saving = sendScope.launch {
            // The file first (iOS `commit`): a deadline is never saved naming a file that is not up.
            val sent = uploaded(ui)
            if (sent == null) {
                if (formsClosed == mine) {
                    if (gone) dropFile(ui)
                    _form.update { it?.copy(busy = false) }
                }
                return@launch
            }
            val draft = sent.draft
            val result = if (ui.opened == null) editing.create(session, ui.job, ui.id, draft) else editing.edit(session, ui.job, ui.opened, draft)
            Feedback.saved(FeedbackOutcomes.deadline(result))
            if (result is DeadlineSave.Unconfirmed) draft.file?.let { perhapsSaved += it.url }
            if (formsClosed != mine || gone) {
                if (result is DeadlineSave.Saved || result == DeadlineSave.NothingToSave) draft.file?.let { perhapsSaved += it.url }
                dropFile(sent)
                tellClosed(result, ui.fields.title)
            } else if (result is DeadlineSave.Saved || result == DeadlineSave.NothingToSave) {
                draft.file?.let { perhapsSaved += it.url }
                _form.value?.let(::dropFile)
                _form.value = null
                coming.formClosed()
            } else if (result.newer != null || result.deleted) {
                keepTyped(result)
            } else {
                // The form as it is now: a day picked just before Save has been put in words meanwhile.
                _form.update { it?.copy(busy = false) }
                tell(result, ::saveForm)
            }
        }
    }

    // MARK: - Reschedule

    fun openReschedule(id: String): Unit = open({ openReschedule(id) }) { state ->
        val copy = row(state, id)?.copy ?: return@open
        _reschedule.value = moving(state, copy) ?: return@open rulesUnavailable { openReschedule(id) }
    }

    /** Reschedule, opened on [copy] of the deadline. Null: no answer. */
    private suspend fun moving(state: DeadlinesState.Ready, copy: DeadlineCopy): DeadlineRescheduleUi? {
        val key = copy.item.text("dueDayKey")?.takeIf { it.isNotBlank() }
        val now = if (key == null) engine.deadlineDisplays(listOf(copy.item), nowMs(), session.timeZone)?.single()?.text("dueText") else engine.deadlineDayText(key)
        return moved(DeadlineRescheduleUi(
            opened = copy, job = job(state), title = copy.item.text("title").orEmpty(), currentText = now ?: return null, currentDayKey = key, dayKey = key,
            currentWeek = week(key) ?: return null, reasons = engine.deadlineRescheduleReasons() ?: return null,
            dependants = row(state, copy.item.text("id").orEmpty())?.dependants ?: DeadlineDependants(),
        ))
    }

    /** Reschedule again on the deadline as stored now, after somebody else changed it. What was picked goes. */
    fun refreshReschedule() {
        val ui = _reschedule.value ?: return
        val newer = ui.overtaken?.newer ?: return
        open(::refreshReschedule) { state ->
            val next = moving(state, newer) ?: return@open rulesUnavailable(::refreshReschedule)
            _reschedule.update { if (it?.overtaken === ui.overtaken) next else it }
        }
    }

    /** The Monday of [dayKey]'s week in words (`organizationWeekDayKeys`); empty with no day. Null: no answer. */
    private suspend fun week(dayKey: String?): String? =
        if (dayKey == null) "" else engine.organizationWeek(dayKey, session.timeZone)?.let(::organizationWeekStartDayKeyOf)?.let { engine.deadlineDayText(it) }

    /** [ui] with the day picked in words, the moved note and what Confirm would say. Null: no answer. */
    private suspend fun moved(ui: DeadlineRescheduleUi): DeadlineRescheduleUi? {
        val zone = session.timeZone
        val day = ui.dayKey
        val from = (ui.opened.item["dueMs"] as? JsonPrimitive)?.doubleOrNull?.toLong()
        return ui.copy(
            dayText = if (day == null) "" else engine.deadlineDayText(day) ?: return null,
            dayWeek = week(day) ?: return null,
            movedNote = if (day == null || from == null) "" else engine.deadlineMovedNote(from, engine.organizationDayStartMs(day, zone) ?: return null, zone) ?: return null,
            noteRequired = ui.reason != null && (engine.deadlineRescheduleReasonError(ui.reason, "") ?: return null).value != null,
            hold = editing.rescheduleRefusal(session, ui.opened, day, ui.reason, ui.note),
        )
    }

    private fun changeReschedule(next: DeadlineRescheduleUi) {
        if (_reschedule.value?.busy != false) return
        _reschedule.value = next
        check(next)
    }

    /** Puts the day picked on [ui] in words, with the moved note and what Confirm would say, while the page still shows [ui]. */
    private fun check(ui: DeadlineRescheduleUi) {
        checking?.cancel()
        checking = scope.launch {
            val answer = moved(ui) ?: ui.copy(hold = DeadlineSave.RulesUnavailable)
            _reschedule.update { if (it == ui) answer else it }
        }
    }

    fun pickDay(dayKey: String) = _reschedule.value?.let { changeReschedule(it.copy(dayKey = dayKey)) } ?: Unit

    /** A reason tapped: chosen, or let go of when it was. */
    fun pickReason(reason: String) = _reschedule.value?.let { changeReschedule(it.copy(reason = if (it.reason == reason) null else reason)) } ?: Unit

    fun changeNote(note: String) = _reschedule.value?.let { changeReschedule(it.copy(note = note)) } ?: Unit

    /** The cross and back: also while the new date is being saved, which carries on, as [closeForm]. */
    fun closeReschedule() {
        if (_reschedule.value == null) return
        checking?.cancel()
        movesClosed++
        _reschedule.value = null
    }

    fun confirmReschedule() {
        val ui = _reschedule.value ?: return
        if (ui.busy || ui.overtaken != null) return
        checking?.cancel()
        _reschedule.value = ui.copy(busy = true)
        val mine = movesClosed
        scope.launch {
            val result = editing.reschedule(session, ui.job, ui.opened, ui.dayKey, ui.reason, ui.note)
            Feedback.saved(FeedbackOutcomes.deadline(result))
            if (movesClosed != mine) {
                tellClosed(result, ui.title)
            } else if (result is DeadlineSave.Saved || result == DeadlineSave.NothingToSave) {
                _reschedule.value = null
            } else {
                _reschedule.update { it?.copy(busy = false, overtaken = result.takeIf { it.newer != null }) }
                // Confirm stopped the check of a day picked just before it.
                _reschedule.value?.let(::check)
                tell(result, ::confirmReschedule)
            }
        }
    }

    // MARK: - Progress, Mark complete, Reopen

    fun progress(id: String, percent: Int): Unit = press(id, { progress(id, percent) }) { job, copy -> editing.progress(session, job, copy, percent) }
    fun complete(id: String): Unit = press(id, { complete(id) }) { job, copy -> editing.complete(session, job, copy) }
    fun reopen(id: String): Unit = press(id, { reopen(id) }) { job, copy -> editing.reopen(session, job, copy) }

    private fun press(id: String, retry: () -> Unit, save: suspend (DeadlineJob, DeadlineCopy) -> DeadlineSave) {
        val state = current() ?: return
        val copy = row(state, id)?.copy ?: return
        if (_busy.value) return
        _busy.value = true
        scope.launch {
            val result = try {
                save(job(state), copy)
            } finally {
                _busy.value = false
            }
            Feedback.saved(FeedbackOutcomes.deadline(result))
            tell(result, retry)
        }
    }

    // MARK: - What went wrong

    private fun tell(result: DeadlineSave, retry: () -> Unit) {
        _alert.value = alertFor(result, retry) ?: return
    }

    /** What [result] says; null when it went through. */
    private fun alertFor(result: DeadlineSave, retry: (() -> Unit)?): DeadlineAlert? = when (result) {
        is DeadlineSave.Saved, DeadlineSave.NothingToSave -> null
        is DeadlineSave.OnlineOnly -> DeadlineAlert.Words(result.message)
        is DeadlineSave.Refused -> DeadlineAlert.Words(result.message)
        DeadlineSave.NotAllowed -> DeadlineAlert.NotAllowed
        is DeadlineSave.Failed -> DeadlineAlert.NotSaved
        is DeadlineSave.Unconfirmed -> if (result.newer == null && !result.deleted) DeadlineAlert.NotConfirmed else DeadlineAlert.Overtaken
        DeadlineSave.RulesUnavailable -> DeadlineAlert.RulesUnavailable(retry)
    }

    /**
     * A save answered once its page had closed. What did not go through still says so, naming the [deadline] as it was typed:
     * by then the person may be on another. There is nothing to repeat. One never
     * confirmed says to reload and check: a new form is another deadline, so "try again" could add it twice. Nobody presses
     * again now, so it, and any press before it, is looked up as [closeForm] does.
     */
    private fun tellClosed(result: DeadlineSave, deadline: String) {
        editing.settleUnconfirmed()
        val why = if (result is DeadlineSave.Unconfirmed) DeadlineAlert.Overtaken else alertFor(result, retry = null) ?: return
        _alert.value = DeadlineAlert.Late(deadline.trim(), why)
    }

    fun dismissAlert() {
        _alert.value = null
    }

    fun retryAlert() {
        val alert = _alert.value
        _alert.value = null
        (alert as? DeadlineAlert.RulesUnavailable)?.retry?.invoke()
    }

    private companion object {
        /** An upload that sends nothing for a minute is given up, as the iPhone's (`putStallWatched`). */
        const val STALL_MS = 60_000L
    }
}

/** [this] as the app says it when no page is left, in the page's own words (`deadlineAlertText`). */
private fun DeadlineAlert.lateReason(about: String? = null): LateReason = when (this) {
    is DeadlineAlert.Words -> LateReason.Words(message, about)
    DeadlineAlert.NotAllowed -> LateReason.Own(R.string.deadline_not_allowed, about)
    DeadlineAlert.NotSaved -> LateReason.Own(R.string.deadline_not_saved, about)
    DeadlineAlert.FileNotAttached -> LateReason.Own(R.string.deadline_file_not_attached, about)
    DeadlineAlert.NotConfirmed -> LateReason.Own(R.string.deadline_not_confirmed, about)
    DeadlineAlert.Overtaken -> LateReason.Own(R.string.server_wait_not_confirmed, about)
    is DeadlineAlert.RulesUnavailable -> LateReason.NoRules(about)
    is DeadlineAlert.Late -> why.lateReason(deadline)
}
