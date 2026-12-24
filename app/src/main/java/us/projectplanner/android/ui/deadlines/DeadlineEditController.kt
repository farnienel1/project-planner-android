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
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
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
import us.projectplanner.android.data.DeadlinesData
import us.projectplanner.android.data.DeadlinesState
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.StoredUpload
import us.projectplanner.android.data.UploadSource
import us.projectplanner.android.rulebook.DeadlineCopy
import us.projectplanner.android.rulebook.DeadlineDependants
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
import us.projectplanner.android.ui.files.AttachmentIntake
import us.projectplanner.android.ui.files.PickResult
import us.projectplanner.android.ui.files.PickedFile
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
)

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
    /** Somebody else has saved the deadline since: this copy is never saved, whatever is typed, until the form is opened on theirs. */
    val overtaken: DeadlineSave? = null,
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

    /** What is saved. The floors go as typed: the rulebook trims them and drops repeats. */
    val draft: DeadlineDraft
        get() = DeadlineDraft(
            title = fields.title,
            detail = fields.detail,
            floors = fields.floors + if (fields.customFloor) fields.customFloors.split(",") else emptyList(),
            trade = fields.trade,
            dueDayKey = fields.dueDayKey,
            startDayKey = if (fields.hasStart) fields.startDayKey else null,
            critical = fields.critical,
            reminder = fields.reminder,
            people = people.filter { it.id in fields.people },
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
    /** As [DeadlineFormUi.overtaken]. */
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

/** What a change says when it did not go through. */
sealed interface DeadlineAlert {
    /** The rulebook's or Firestore's own words. */
    data class Words(val message: String) : DeadlineAlert
    data object NotAllowed : DeadlineAlert
    data object NotSaved : DeadlineAlert

    /** The file did not go up, so the deadline was not saved. */
    data object FileNotAttached : DeadlineAlert

    /** Sent, but no answer came back: it may be saved already, and pressing again is safe. */
    data object NotConfirmed : DeadlineAlert

    /** The same, and somebody else has changed the deadline since: "Not confirmed — reload and check." */
    data object Overtaken : DeadlineAlert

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
    /** Null: nothing can be attached here (tests of the rest of the form). */
    private val attaching: DeadlineAttaching? = null,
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

    /** A Save progress, Mark complete or Reopen is on its way. */
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy

    /** Null until the rulebook has said whether changes can be made; asked again whenever the connection changes. */
    val gate: StateFlow<DeadlineGate?> = editing.connection.map { DeadlineGate(editing.blocked(session)) }.stateIn(scope, SharingStarted.Eagerly, null)

    private var checking: Job? = null
    private var saving: Job? = null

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
        _form.value = checked(DeadlineFormUi(
            opened = null, id = newId(), job = job(state),
            fields = DeadlineFormFields(trade = choices.trades.firstOrNull(), hasStart = true, startDayKey = today, dueDayKey = today, reminder = true),
            trades = choices.trades, people = choices.people, siteAudit = null,
        )) ?: return@open rulesUnavailable(::openNew)
    }

    /** "Edit deadline": the form filled with the deadline as the rulebook read it. A due date it does not have is left unchosen. */
    fun openEdit(id: String): Unit = open({ openEdit(id) }) { state ->
        val copy = row(state, id)?.copy ?: return@open
        _form.value = filled(state, copy) ?: return@open rulesUnavailable { openEdit(id) }
    }

    /** The form again on the deadline as stored now, after somebody else changed it. What was typed goes: nothing is merged (P636). */
    fun refreshForm() {
        val ui = _form.value ?: return
        val newer = ui.overtaken?.newer ?: return
        open(::refreshForm) { state ->
            val next = filled(state, newer) ?: return@open rulesUnavailable(::refreshForm)
            _form.update { if (it?.overtaken === ui.overtaken) next else it }
            dropFile(ui)
        }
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

    /** The form, opened on [copy] of the deadline. Null: no answer. */
    private suspend fun filled(state: DeadlinesState.Ready, copy: DeadlineCopy): DeadlineFormUi? {
        val (trades, people) = formChoices(state) ?: return null
        val fields = fields(copy)
        val names = copy.item.strings("assignees")
        // Somebody already on it who is no longer offered (they left, or are filed under an older id) stays, under the name stored with it.
        val kept = copy.item.strings("assigneeUserIds").mapIndexedNotNull { at, id -> if (people.any { it.id == id }) null else DeadlinePerson(id, names.getOrNull(at).orEmpty()) }
        return checked(DeadlineFormUi(
            opened = copy, id = copy.item.text("id").orEmpty(), job = job(state), fields = fields,
            trades = (trades + listOfNotNull(fields.trade)).distinct(),
            people = people + kept,
            siteAudit = copy.item.text("siteAuditId")?.let { DeadlineAudit(it, copy.item.text("siteAuditTitle").orEmpty()) },
        ))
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

    // MARK: - Attach

    /** Whether a file with this name, type and size may be picked; when not, it says why. */
    suspend fun mayPick(name: String, type: String?, sizeBytes: Long): Boolean = when (val refused = attaching?.intake?.before(name, type, sizeBytes)) {
        null -> true
        else -> false.also { say(refused) {} }
    }

    /** A file or photo picked for the deadline, in place of the one picked before (iOS "File"). */
    fun pickFile(source: UploadSource) {
        val intake = attaching?.intake ?: return
        val form = _form.value?.id
        scope.launch {
            val result = intake.take(source)
            val now = _form.value?.takeIf { it.id == form && !it.busy }
            when {
                now == null -> intake.drop(source)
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
        ui.picked?.let { scope.launch { from.intake.drop(it.source) } }
        ui.stored?.takeIf { it.url !in perhapsSaved }?.let { from.uploads.takeBack(session, listOf(it)) }
    }

    /** [ui] with its picked file up. Null: it is not, and why has been said. */
    private suspend fun uploaded(ui: DeadlineFormUi): DeadlineFormUi? {
        if (ui.picked == null || ui.stored != null || attaching == null) return ui
        editing.blocked(session)?.let { tell(it, ::saveForm); return null }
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
        if (_form.value?.busy == false) closeForm()
        closeReschedule()
    }

    /** Closes the form; while its file is going up that is stopped, and nothing is saved. */
    fun closeForm() {
        val ui = _form.value ?: return
        if (ui.busy && !ui.uploading) return
        saving?.cancel()
        checking?.cancel()
        _form.value = null
        dropFile(ui)
        // A save whose answer never came: nobody presses again now, so find out and tell whoever it put on the deadline.
        editing.settleUnconfirmed()
    }

    fun saveForm() {
        val ui = _form.value ?: return
        if (ui.busy || ui.overtaken != null) return
        _form.value = ui.copy(busy = true)
        saving = scope.launch {
            // The file first (iOS `commit`): a deadline is never saved naming a file that is not up.
            val draft = uploaded(ui)?.draft
            if (draft == null) {
                _form.update { it?.copy(busy = false) }
                return@launch
            }
            val result = if (ui.opened == null) editing.create(session, ui.job, ui.id, draft) else editing.edit(session, ui.job, ui.opened, draft)
            Feedback.saved(FeedbackOutcomes.deadline(result))
            if (result is DeadlineSave.Unconfirmed) draft.file?.let { perhapsSaved += it.url }
            if (result is DeadlineSave.Saved || result == DeadlineSave.NothingToSave) {
                draft.file?.let { perhapsSaved += it.url }
                _form.value?.let(::dropFile)
                _form.value = null
            } else {
                // The form as it is now: a day picked just before Save has been put in words meanwhile.
                _form.update { it?.copy(busy = false, overtaken = result.takeIf { it.newer != null }) }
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

    fun closeReschedule() {
        if (_reschedule.value?.busy == true) return
        checking?.cancel()
        _reschedule.value = null
    }

    fun confirmReschedule() {
        val ui = _reschedule.value ?: return
        if (ui.busy || ui.overtaken != null) return
        checking?.cancel()
        _reschedule.value = ui.copy(busy = true)
        scope.launch {
            val result = editing.reschedule(session, ui.job, ui.opened, ui.dayKey, ui.reason, ui.note)
            Feedback.saved(FeedbackOutcomes.deadline(result))
            if (result is DeadlineSave.Saved || result == DeadlineSave.NothingToSave) {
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
        _alert.value = when (result) {
            is DeadlineSave.Saved, DeadlineSave.NothingToSave -> return
            is DeadlineSave.OnlineOnly -> DeadlineAlert.Words(result.message)
            is DeadlineSave.Refused -> DeadlineAlert.Words(result.message)
            DeadlineSave.NotAllowed -> DeadlineAlert.NotAllowed
            is DeadlineSave.Failed -> DeadlineAlert.NotSaved
            is DeadlineSave.Unconfirmed -> if (result.newer == null) DeadlineAlert.NotConfirmed else DeadlineAlert.Overtaken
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

    private companion object {
        /** An upload that sends nothing for a minute is given up, as the iPhone's (`putStallWatched`). */
        const val STALL_MS = 60_000L
    }
}
