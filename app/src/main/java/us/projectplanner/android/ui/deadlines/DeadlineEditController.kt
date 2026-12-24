package us.projectplanner.android.ui.deadlines

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import us.projectplanner.android.data.DailyOverviewInput
import us.projectplanner.android.data.DeadlineAudit
import us.projectplanner.android.data.DeadlineDraft
import us.projectplanner.android.data.DeadlineEditing
import us.projectplanner.android.data.DeadlineFormChoices
import us.projectplanner.android.data.DeadlineJob
import us.projectplanner.android.data.DeadlinePerson
import us.projectplanner.android.data.DeadlineRow
import us.projectplanner.android.data.DeadlineSave
import us.projectplanner.android.data.DeadlinesData
import us.projectplanner.android.data.DeadlinesState
import us.projectplanner.android.data.Session
import us.projectplanner.android.rulebook.DeadlineCopy
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.deadlineDayText
import us.projectplanner.android.rulebook.deadlineDisplays
import us.projectplanner.android.rulebook.deadlineMovedNote
import us.projectplanner.android.rulebook.deadlineRescheduleReasonError
import us.projectplanner.android.rulebook.deadlineRescheduleReasons
import us.projectplanner.android.rulebook.organizationDayStartMs
import us.projectplanner.android.rulebook.organizationWeek
import us.projectplanner.android.rulebook.organizationWeekStartDayKeyOf
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.feedback.FeedbackOutcomes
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
) {
    /** The chips, then what is typed under Custom, as typed: the rulebook trims them and drops repeats. */
    val allFloors: List<String> get() = floors + if (customFloor) customFloors.split(",") else emptyList()
}

/** What can differ between what was typed and a newer copy of the deadline (web `editForm.ts` `FIELD_NAMES`). */
enum class DeadlineField { Title, Details, Floors, Trade, Start, Due, People, Critical, Reminder }

/**
 * What was typed over a newer copy of the deadline, as the website's form (`deadlineFormOverNewer`): a field left as it
 * was when the form opened ([before]) takes the newer value ([theirs]), one that was changed stays as typed. The names are
 * the fields both changed, to different values. Nothing is saved by it; the next Save goes through the rulebook as any
 * other (web proposal P636 asks for this as one shared function). [before] null: a new deadline, all of it typed.
 */
internal fun DeadlineFormFields.over(before: DeadlineFormFields?, theirs: DeadlineFormFields): Pair<DeadlineFormFields, List<DeadlineField>> {
    var next = this
    val both = mutableListOf<DeadlineField>()
    fun <T> field(name: DeadlineField, value: (DeadlineFormFields) -> T, take: (DeadlineFormFields) -> DeadlineFormFields) {
        val typed = value(this)
        val now = value(theirs)
        if (before != null && typed == value(before)) next = take(next)
        else if (typed != now && (before == null || value(before) != now)) both += name
    }
    field(DeadlineField.Title, { it.title }) { it.copy(title = theirs.title) }
    field(DeadlineField.Details, { it.detail }) { it.copy(detail = theirs.detail) }
    field(DeadlineField.Floors, { it.allFloors.map(String::trim) }) { it.copy(floors = theirs.floors, customFloor = theirs.customFloor, customFloors = theirs.customFloors) }
    field(DeadlineField.Trade, { it.trade }) { it.copy(trade = theirs.trade) }
    field(DeadlineField.Start, { if (it.hasStart) it.startDayKey else null }) { it.copy(hasStart = theirs.hasStart, startDayKey = theirs.startDayKey) }
    field(DeadlineField.Due, { it.dueDayKey }) { it.copy(dueDayKey = theirs.dueDayKey) }
    field(DeadlineField.People, { it.people.toSet() }) { it.copy(people = theirs.people) }
    field(DeadlineField.Critical, { it.critical }) { it.copy(critical = theirs.critical) }
    field(DeadlineField.Reminder, { it.reminder }) { it.copy(reminder = theirs.reminder) }
    return next to both
}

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
    /** The linked site audit, saved back as it is (attaching one is not offered yet: known issue #604). */
    val siteAudit: DeadlineAudit?,
    val startText: String = "",
    val dueText: String = "",
    /** Why it can't be saved as it stands, in the rulebook's words; null: it can. */
    val hold: DeadlineSave? = null,
    val busy: Boolean = false,
) {
    /** What is saved. */
    val draft: DeadlineDraft
        get() = DeadlineDraft(
            title = fields.title,
            detail = fields.detail,
            floors = fields.allFloors,
            trade = fields.trade,
            dueDayKey = fields.dueDayKey,
            startDayKey = if (fields.hasStart) fields.startDayKey else null,
            critical = fields.critical,
            reminder = fields.reminder,
            people = people.filter { it.id in fields.people },
            siteAudit = siteAudit,
        )
}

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
    /** `DEADLINE_RESCHEDULE_REASONS`. */
    val reasons: List<String>,
    val reason: String? = null,
    val note: String = "",
    /** `deadlineRescheduleReasonError`: this reason needs a note. */
    val noteRequired: Boolean = false,
    val hold: DeadlineSave? = null,
    val busy: Boolean = false,
) {
    /** Later than now: drawn red, earlier green. Colour only. */
    val later: Boolean get() = currentDayKey != null && dayKey != null && dayKey > currentDayKey
}

/** What a change says when it did not go through. */
sealed interface DeadlineAlert {
    /** The rulebook's or Firestore's own words. */
    data class Words(val message: String) : DeadlineAlert
    data object NotAllowed : DeadlineAlert
    data object NotSaved : DeadlineAlert

    /** Sent, but no answer came back: it may be saved already, and pressing again is safe. */
    data object NotConfirmed : DeadlineAlert

    /**
     * Somebody else changed the deadline meanwhile, and the form now shows theirs with what was typed kept. [both]: the
     * fields each changed to something else, where saving again replaces theirs. [unconfirmed]: an earlier try may be saved.
     */
    data class Newer(val both: List<DeadlineField>, val unconfirmed: Boolean) : DeadlineAlert

    /** "Couldn't load the rules — try again". */
    data class RulesUnavailable(val retry: () -> Unit) : DeadlineAlert
}

/** Whether changes can be made now: [blocked] null when they can. */
data class DeadlineGate(val blocked: DeadlineSave?)

/**
 * The deadline changes on screen (parity A43): New deadline, Edit, Reschedule, Save progress, Mark complete and Reopen.
 * It holds what is typed and hands it to [DeadlineEditing]. What is valid, what is stored and the words are the
 * rulebook's; every page stays open until the server has answered, so a refusal keeps what was typed.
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
) {
    private val _form = MutableStateFlow<DeadlineFormUi?>(null)
    val form: StateFlow<DeadlineFormUi?> = _form

    private val _reschedule = MutableStateFlow<DeadlineRescheduleUi?>(null)
    val reschedule: StateFlow<DeadlineRescheduleUi?> = _reschedule

    private val _alert = MutableStateFlow<DeadlineAlert?>(null)
    val alert: StateFlow<DeadlineAlert?> = _alert

    /** A Save progress, Mark complete or Reopen is on its way. */
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy

    /** Null until the rulebook has said whether changes can be made; asked again whenever the connection changes. */
    val gate: StateFlow<DeadlineGate?> = editing.connection.map { DeadlineGate(editing.blocked(session)) }.stateIn(scope, SharingStarted.Eagerly, null)

    private var checking: Job? = null

    private fun job(state: DeadlinesState.Ready) =
        DeadlineJob(state.job.text("id").orEmpty(), smallWorks = state.job.text("collection") == "smallWorks", name = jobLine(state.job))

    private fun row(state: DeadlinesState.Ready, id: String): DeadlineRow? = state.rows.firstOrNull { it.item.text("id") == id }

    private fun rulesUnavailable(retry: () -> Unit) {
        _alert.value = DeadlineAlert.RulesUnavailable(retry)
    }

    // MARK: - New / Edit

    /** "Add deadline": due and starting today, the first trade, the reminder on, as both other apps open it. */
    fun openNew() = open(::openNew) { state ->
        val choices = formChoices(state) ?: return@open rulesUnavailable(::openNew)
        val today = engine.dayKeyInOrganizationZone(DailyOverviewInput.iso(nowMs()), session.timeZone) ?: return@open rulesUnavailable(::openNew)
        show(::openNew, DeadlineFormUi(
            opened = null, id = newId(), job = job(state),
            fields = DeadlineFormFields(trade = choices.trades.firstOrNull(), hasStart = true, startDayKey = today, dueDayKey = today, reminder = true),
            trades = choices.trades, people = choices.people, siteAudit = null,
        ))
    }

    /** "Edit deadline": the form filled with the deadline as the rulebook read it. A due date it does not have is left unchosen. */
    fun openEdit(id: String): Unit = open({ openEdit(id) }) { state ->
        val copy = row(state, id)?.copy ?: return@open
        val choices = formChoices(state) ?: return@open rulesUnavailable { openEdit(id) }
        show({ openEdit(id) }, filled(copy, id, job(state), choices.trades, choices.people))
    }

    /** The form as [copy] fills it. */
    private fun fields(copy: DeadlineCopy): DeadlineFormFields {
        val item = copy.item
        val floors = item.strings("locations").ifEmpty { listOfNotNull(item.text("location")) }
        val custom = floors.filterNot { it in DEADLINE_FLOORS }
        return DeadlineFormFields(
            title = item.text("title").orEmpty(),
            detail = item.text("detail").orEmpty(),
            floors = floors.filter { it in DEADLINE_FLOORS },
            customFloor = custom.isNotEmpty(),
            customFloors = custom.joinToString(", "),
            trade = item.text("trade")?.takeIf { it.isNotBlank() } ?: DeadlinesData.GENERAL_TRADE,
            hasStart = item.text("startDayKey") != null,
            startDayKey = item.text("startDayKey"),
            dueDayKey = item.text("dueDayKey"),
            people = item.strings("assigneeUserIds"),
            critical = (item["isCritical"] as? JsonPrimitive)?.booleanOrNull == true,
            reminder = (item["reminderDaysBefore"] ?: JsonNull) != JsonNull,
        )
    }

    /** The form over [copy], opened with it unless [fields] says otherwise. */
    private fun filled(copy: DeadlineCopy, id: String, job: DeadlineJob, trades: List<String>, people: List<DeadlinePerson>, fields: DeadlineFormFields = fields(copy)): DeadlineFormUi {
        val names = copy.item.strings("assignees")
        // Somebody already on it who is no longer offered (they left, or are filed under an older id) stays, under the name stored with it.
        val kept = copy.item.strings("assigneeUserIds").mapIndexedNotNull { at, id -> if (people.any { it.id == id }) null else DeadlinePerson(id, names.getOrNull(at).orEmpty()) }
        return DeadlineFormUi(
            opened = copy, id = id, job = job, fields = fields,
            trades = (trades + listOfNotNull(fields.trade)).distinct(),
            people = people + kept,
            siteAudit = copy.item.text("siteAuditId")?.let { DeadlineAudit(it, copy.item.text("siteAuditTitle").orEmpty()) },
        )
    }

    /** [ui] moved on to the [newer] copy with what was typed kept, so that saving again is made on it; and what both changed. Null: no answer. */
    private suspend fun rebased(ui: DeadlineFormUi, newer: DeadlineCopy): Pair<DeadlineFormUi, List<DeadlineField>>? {
        val (fields, both) = ui.fields.over(ui.opened?.let(::fields), fields(newer))
        return checked(filled(newer, ui.id, ui.job, ui.trades, ui.people, fields))?.let { it to both }
    }

    /** [block] on the deadlines shown now, when changes can be made; else why not. */
    private fun open(retry: () -> Unit, block: suspend (DeadlinesState.Ready) -> Unit) {
        val state = current() ?: return
        scope.launch {
            when (val blocked = editing.blocked(session)) {
                null -> block(state)
                else -> tell(blocked, retry)
            }
        }
    }

    private suspend fun show(retry: () -> Unit, ui: DeadlineFormUi) {
        _form.value = checked(ui) ?: return rulesUnavailable(retry)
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
        scope.launch {
            val today = engine.dayKeyInOrganizationZone(DailyOverviewInput.iso(nowMs()), session.timeZone) ?: return@launch rulesUnavailable { toggleStart(true) }
            _form.value?.fields?.let { change(it.copy(hasStart = true, startDayKey = it.startDayKey ?: today)) }
        }
    }

    fun closeForm() {
        if (_form.value?.busy == true) return
        checking?.cancel()
        _form.value = null
        // A save whose answer never came: nobody presses again now, so find out and tell whoever it put on the deadline.
        editing.settleUnconfirmed()
    }

    fun saveForm() {
        val ui = _form.value ?: return
        if (ui.busy) return
        _form.value = ui.copy(busy = true)
        scope.launch {
            val result = if (ui.opened == null) editing.create(session, ui.job, ui.id, ui.draft) else editing.edit(session, ui.job, ui.opened, ui.draft)
            Feedback.saved(FeedbackOutcomes.deadline(result))
            if (result is DeadlineSave.Saved || result == DeadlineSave.NothingToSave) {
                _form.value = null
            } else {
                val moved = newer(result)?.let { rebased(ui, it) }
                _form.value = moved?.first ?: ui.copy(busy = false)
                if (moved == null) tell(result, ::saveForm) else _alert.value = DeadlineAlert.Newer(moved.second, unconfirmed = result is DeadlineSave.Unconfirmed)
            }
        }
    }

    // MARK: - Reschedule

    fun openReschedule(id: String): Unit = open({ openReschedule(id) }) { state ->
        val row = row(state, id) ?: return@open
        val again = { openReschedule(id) }
        val reasons = engine.deadlineRescheduleReasons() ?: return@open rulesUnavailable(again)
        val ui = DeadlineRescheduleUi(opened = row.copy, job = job(state), title = "", currentText = "", currentDayKey = null, dayKey = null, reasons = reasons)
        _reschedule.value = over(ui, row.copy) ?: return@open rulesUnavailable(again)
    }

    /** [ui] over [copy] of the deadline: its title and day now, with a day already picked, the reason and the note kept. Null: no answer. */
    private suspend fun over(ui: DeadlineRescheduleUi, copy: DeadlineCopy): DeadlineRescheduleUi? {
        val key = copy.item.text("dueDayKey")?.takeIf { it.isNotBlank() }
        val now = if (key == null) engine.deadlineDisplays(listOf(copy.item), nowMs(), session.timeZone)?.single()?.text("dueText") else engine.deadlineDayText(key)
        return moved(ui.copy(
            opened = copy, title = copy.item.text("title").orEmpty(), currentText = now ?: return null, currentDayKey = key, currentWeek = week(key) ?: return null,
            dayKey = if (ui.dayKey == ui.currentDayKey) key else ui.dayKey, busy = false,
        ))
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
        checking?.cancel()
        checking = scope.launch {
            val answer = moved(next) ?: next.copy(hold = DeadlineSave.RulesUnavailable)
            _reschedule.update { if (it == next) answer else it }
        }
    }

    fun pickDay(dayKey: String) = _reschedule.value?.let { changeReschedule(it.copy(dayKey = dayKey)) } ?: Unit

    /** A reason tapped: chosen, or let go of when it was. */
    fun pickReason(reason: String) = _reschedule.value?.let { changeReschedule(it.copy(reason = if (it.reason == reason) null else reason)) } ?: Unit

    fun changeNote(note: String) = _reschedule.value?.let { changeReschedule(it.copy(note = note)) } ?: Unit

    fun closeReschedule() {
        if (_reschedule.value?.busy == true) return
        checking?.cancel()
        _reschedule.value = null
    }

    fun confirmReschedule() {
        val ui = _reschedule.value ?: return
        if (ui.busy) return
        checking?.cancel()
        _reschedule.value = ui.copy(busy = true)
        scope.launch {
            val result = editing.reschedule(session, ui.job, ui.opened, ui.dayKey, ui.reason, ui.note)
            Feedback.saved(FeedbackOutcomes.deadline(result))
            if (result is DeadlineSave.Saved || result == DeadlineSave.NothingToSave) {
                _reschedule.value = null
            } else {
                _reschedule.value = newer(result)?.let { over(ui, it) } ?: ui.copy(busy = false)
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

    /** The deadline as somebody else has changed it, when that is why it did not go through. */
    private fun newer(result: DeadlineSave): DeadlineCopy? = when (result) {
        is DeadlineSave.Refused -> result.newer
        is DeadlineSave.Unconfirmed -> result.newer
        else -> null
    }

    private fun tell(result: DeadlineSave, retry: () -> Unit) {
        _alert.value = when (result) {
            is DeadlineSave.Saved, DeadlineSave.NothingToSave -> return
            is DeadlineSave.OnlineOnly -> DeadlineAlert.Words(result.message)
            is DeadlineSave.Refused -> DeadlineAlert.Words(result.message)
            DeadlineSave.NotAllowed -> DeadlineAlert.NotAllowed
            is DeadlineSave.Failed -> DeadlineAlert.NotSaved
            is DeadlineSave.Unconfirmed -> DeadlineAlert.NotConfirmed
            DeadlineSave.RulesUnavailable -> DeadlineAlert.RulesUnavailable(retry)
        }
    }

    fun dismissAlert() {
        _alert.value = null
    }

    fun retryAlert() {
        val alert = _alert.value
        _alert.value = null
        (alert as? DeadlineAlert.RulesUnavailable)?.retry?.invoke()
    }

    private fun JsonObject.strings(name: String): List<String> =
        (this[name] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content } ?: emptyList()
}
