package us.projectplanner.android.ui.subcontractors

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SubcontractorFirmEditing
import us.projectplanner.android.data.SubcontractorFirmInput
import us.projectplanner.android.data.SubcontractorFirmSave
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SubcontractorContactForm
import us.projectplanner.android.rulebook.subcontractorContactNameParts
import us.projectplanner.android.rulebook.subcontractorContactPositions
import us.projectplanner.android.rulebook.subcontractorDefaultPosition
import us.projectplanner.android.rulebook.subcontractorTrades
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.components.ServerWaitState
import us.projectplanner.android.ui.components.followServerAnswer
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.feedback.FeedbackOutcomes
import us.projectplanner.android.ui.files.FilledFor
import us.projectplanner.android.ui.files.asFilled
import us.projectplanner.android.ui.files.readFilled

/**
 * The firm sheet (iOS `SubcontractorFirmEditorView`). [opened]: the firm's reader row as opened, null for a new one.
 * [company]: the organisation's id, whose trades on this phone are suggested too.
 */
data class FirmEditorUi(
    val opened: JsonObject?,
    val input: SubcontractorFirmInput,
    val trades: List<String> = emptyList(),
    val ready: Boolean = false,
    val company: String = "",
)

/**
 * The operative sheet (iOS `SubcontractorOperativeEditorSheet`). [suggestions]: `SUBCONTRACTOR_CONTACT_POSITIONS`, then
 * the company's trades. [firm]: the firm's reader row to save at once (its own page); null inside the firm sheet.
 * [company] as [FirmEditorUi.company].
 */
data class OperativeEditorUi(
    val firm: JsonObject?,
    val firmName: String,
    val editing: Boolean,
    val form: SubcontractorContactForm,
    val positions: List<String>,
    val trades: List<String>,
    val ready: Boolean = false,
    val company: String = "",
) {
    val suggestions: List<String> get() = (positions + trades).distinct()
}

/** What applies to whichever sheet is open: a save on its way, offline, no rulebook answer, waiting for the server. */
data class FirmSaveState(
    val busy: Boolean = false,
    val blocked: String? = null,
    val rulesUnavailable: Boolean = false,
    val serverWait: ServerWaitState? = null,
) {
    val open: Boolean get() = !busy && blocked == null && !rulesUnavailable && serverWait == null
}

/** iOS "Not saved": [message] is the server's or the rulebook's words, null for "Couldn't load the rules — try again"; [person] names the operative. */
data class FirmNotSaved(val message: String?, val person: String? = null)

/**
 * The firm and operative editors' sheets (parity A46; iOS `SubcontractorsView` "+", `SubcontractorFirmDetailView`'s
 * pencil, Add and an operative's row). It keeps what is typed; whether it may be saved, what an operative and the firm
 * come to, and what is written are [SubcontractorFirmEditing]'s, asked of the rulebook. A sheet stays open until the save
 * is answered, so a refusal keeps what was typed (iOS closes the operative's sheet first), unless Cancel closes it first:
 * the save then carries on, and a refusal still says so.
 */
class SubcontractorFirmEditorController(
    private val engine: RulebookEngine,
    private val editing: SubcontractorFirmEditing,
    private val scope: CoroutineScope,
    private val session: Session,
    /** The firm whose page this is; null on the list. */
    record: String? = null,
    /** Keeps the company's stored trades on this phone, under its id, for the boxes that suggest them. */
    private val keepTrades: (company: String, trades: List<String>) -> Unit = { _, _ -> },
) {
    private val _firm = MutableStateFlow<FirmEditorUi?>(null)
    val firm: StateFlow<FirmEditorUi?> = _firm

    private val _operative = MutableStateFlow<OperativeEditorUi?>(null)
    val operative: StateFlow<OperativeEditorUi?> = _operative

    private val _save = MutableStateFlow(FirmSaveState())
    val save: StateFlow<FirmSaveState> = _save

    private val _notSaved = MutableStateFlow<FirmNotSaved?>(null)
    val notSaved: StateFlow<FirmNotSaved?> = _notSaved

    private val _failed = MutableStateFlow<LateReason?>(null)

    /**
     * What was not saved, for the app to say once the page has closed ([us.projectplanner.android.ui.nav.SaysWhatFailed]):
     * [notSaved], under the operative or the firm. Not a sheet that could not open: it changes nothing.
     */
    val failed: StateFlow<LateReason?> = _failed

    /** Counts sheets opened and closed, so a late answer changes only the sheet that saved. */
    private var sheet = 0
    private var watching: Job? = null
    private var checking: Job? = null
    /** The rulebook did not say whether a save may be made now, or whether the sheet is ready; either shows "Couldn't load the rules". */
    private var blockedUnanswered = false
    private var readyUnanswered = false
    /** The company's firms as last read, for the trades the boxes suggest. */
    var firms: List<JsonObject> = emptyList()

    /** The page is opened: the company's stored trades are read, for a colleague's to be suggested too (iOS `SubcontractorsView.task`). */
    fun pageOpened() {
        scope.launch { editing.companyTrades(session)?.let { keepTrades(session.organizationId, it) } }
    }

    /** "+": New sub contractor. */
    fun openNew() = openFirm(null)

    /** The pencil: Edit sub contractor, filled from the reader's own row. */
    fun openFirm(row: JsonObject?) {
        start()
        _operative.value = null
        _firm.value = FirmEditorUi(row, row?.let(::firmInput) ?: SubcontractorFirmInput(), company = session.organizationId)
        checkFirm()
        suggestTrades()
    }

    private fun suggestTrades() {
        scope.launch {
            val trades = engine.subcontractorTrades(firms) ?: return@launch
            _firm.update { it?.copy(trades = trades) }
        }
    }

    private val filledFor = FilledFor.of(session, record)

    /** The open sheets as the page keeps them for when Android closes the app: an operative's may stand over the firm's. */
    @Serializable
    private data class Filled(val of: FilledFor, val firm: FilledFirm?, val operative: FilledOperative?)

    /** [opened]: the firm as the sheet opened it, which a save is judged against. */
    @Serializable
    private data class FilledFirm(val opened: JsonObject?, val input: SubcontractorFirmInput, val trades: List<String>)

    @Serializable
    private data class FilledOperative(
        val firm: JsonObject?, val firmName: String, val editing: Boolean, val form: SubcontractorContactForm, val positions: List<String>, val trades: List<String>,
    )

    /** The open sheets for `KeepFilledForm`; null while none is, and while a save is on its way or waiting for the server. */
    fun filled(): String? {
        val firm = _firm.value?.let { FilledFirm(it.opened, it.input, it.trades) }
        val operative = _operative.value?.let { FilledOperative(it.firm, it.firmName, it.editing, it.form, it.positions, it.trades) }
        if (firm == null && operative == null || _save.value.busy || _save.value.serverWait != null) return null
        return Filled(filledFor, firm, operative).asFilled()
    }

    /** [filled] back after Android closed the app; a sheet already open stays. */
    fun reopen(filled: String) {
        val before = readFilled<Filled>(filled)?.takeIf { it.of == filledFor } ?: return
        if (_firm.value != null || _operative.value != null) return
        start()
        _firm.value = before.firm?.let { FirmEditorUi(it.opened, it.input, it.trades, company = session.organizationId) }
        _operative.value = before.operative?.let { OperativeEditorUi(it.firm, it.firmName, it.editing, it.form, it.positions, it.trades, company = session.organizationId) }
        checkFirm()
        checkOperative()
        if (before.firm?.trades?.isEmpty() == true) suggestTrades()
    }

    fun change(input: SubcontractorFirmInput) {
        _firm.update { it?.copy(input = input.copy(contacts = it.input.contacts)) }
        checkFirm()
    }

    /** The ✕ on an operative in the firm sheet: off the list, saved with the firm. */
    fun removeContact(id: String) = _firm.update { ui -> ui?.copy(input = ui.input.copy(contacts = ui.input.contacts.filterNot { it.text("id") == id })) }

    private fun checkFirm() {
        checking?.cancel()
        checking = scope.launch {
            val input = _firm.value?.input ?: return@launch
            val ready = editing.firmReady(input)
            _firm.update { if (it == null || it.input.name != input.name || it.input.trade != input.trade) it else it.copy(ready = ready == true) }
            readyUnanswered = ready == null
            showRules()
        }
    }

    /** "Add operative" in the firm sheet ([row] null), or "Add" on the firm's page ([row]: the firm). */
    fun openNewOperative(row: JsonObject?) = openOperative(row, null)

    /** An operative's row on the firm's page: Edit operative. */
    fun openOperative(row: JsonObject?, contact: JsonObject?) {
        if (_firm.value == null) start()
        scope.launch {
            val positions = engine.subcontractorContactPositions()
            val default = engine.subcontractorDefaultPosition()
            val trades = engine.subcontractorTrades(firms)
            val names = if (contact == null) "" to "" else engine.subcontractorContactNameParts(contact.text("name").orEmpty())
            if (positions == null || default == null || trades == null || names == null) {
                _notSaved.value = FirmNotSaved(null)
                return@launch
            }
            _operative.value = OperativeEditorUi(
                firm = row, firmName = row?.text("name") ?: _firm.value?.input?.name.orEmpty(), editing = contact != null,
                form = SubcontractorContactForm(
                    id = contact?.text("id") ?: editing.newContactId(), firstName = names.first, lastName = names.second,
                    email = contact?.text("email").orEmpty(), contactNumber = contact?.text("contactNumber").orEmpty(),
                    position = contact?.text("position") ?: default, tradeType = contact?.text("tradeType").orEmpty(),
                    createdAtMs = contact?.get("createdAtMs"),
                ),
                positions = positions, trades = trades, company = session.organizationId,
            )
            checkOperative()
        }
    }

    fun changeOperative(form: SubcontractorContactForm) {
        _operative.update { it?.copy(form = form) }
        checkOperative()
    }

    /** A suggestion: the trade, and the position too when it is one of the rulebook's positions (iOS `applyTradeSelection`). */
    fun pickTrade(suggestion: String) = _operative.update { ui ->
        ui?.copy(form = ui.form.copy(tradeType = suggestion, position = if (suggestion in ui.positions) suggestion else ui.form.position))
    }

    private fun checkOperative() {
        scope.launch {
            val form = _operative.value?.form ?: return@launch
            val ready = editing.contactReady(form)
            _operative.update { if (it == null || it.form.firstName != form.firstName || it.form.lastName != form.lastName) it else it.copy(ready = ready == true) }
            readyUnanswered = ready == null
            showRules()
        }
    }

    /** The operative sheet's Save: into the firm sheet's list, or on the firm's page saved with the firm. */
    fun saveOperative() {
        val ui = _operative.value ?: return
        if (!ui.ready || _save.value.busy) return
        val row = ui.firm
        if (row != null && !_save.value.open) return
        val mine = sheet
        val person = "${ui.form.firstName.trim()} ${ui.form.lastName.trim()}"
        if (row != null) _save.update { it.copy(busy = true) }
        scope.launch {
            val before = if (row != null) firmInput(row).contacts else _firm.value?.input?.contacts.orEmpty()
            // Once started, the save finishes even if the sheet and its page close (Cancel, then Back) meanwhile.
            val (contacts, saved) = withContext(NonCancellable) {
                val rows = editing.contactsWith(before, ui.form)
                rows to if (row != null && rows != null) editing.save(session, row, firmInput(row).copy(contacts = rows)) else null
            }
            when {
                contacts == null -> {
                    if (sheet == mine) _save.update { it.copy(busy = false) }
                    notSaved(null, null, person)
                }
                saved != null -> show(saved, mine, person, person)
                // Into the firm sheet it was opened from, never one opened since.
                sheet == mine -> {
                    _firm.update { it?.copy(input = it.input.copy(contacts = contacts)) }
                    _operative.value = null
                }
            }
        }
    }

    /** The firm sheet's Save. */
    fun saveFirm() {
        val ui = _firm.value ?: return
        if (!ui.ready || !_save.value.open) return
        val mine = sheet
        _save.update { it.copy(busy = true) }
        scope.launch { show(withContext(NonCancellable) { editing.save(session, ui.opened, ui.input) }, mine, null, ui.input.name) }
    }

    /** The page's alert ([person]: whom it names), and what the app says of [about] when the page has closed. */
    private fun notSaved(message: String?, person: String?, about: String) {
        _notSaved.value = FirmNotSaved(message, person)
        _failed.value = message?.let { LateReason.Words(it, about) } ?: LateReason.NoRules(about)
    }

    private suspend fun show(result: SubcontractorFirmSave, mine: Int, person: String?, about: String) {
        val here = sheet == mine
        if (here) _save.update { it.copy(busy = false) }
        Feedback.saved(FeedbackOutcomes.subcontractorFirm(result))
        when (result) {
            SubcontractorFirmSave.Saved, SubcontractorFirmSave.NothingToSave, SubcontractorFirmSave.PendingSync -> if (here) close()
            is SubcontractorFirmSave.WaitingForServer -> {
                if (here) _save.update { it.copy(serverWait = ServerWaitState.WAITING) }
                val late = followServerAnswer(result.confirmation) { if (sheet == mine) _save.update { it.copy(serverWait = ServerWaitState.NOT_CONFIRMED) } }
                if (sheet == mine) _save.update { it.copy(serverWait = null) }
                show(late, mine, person, about)
            }
            SubcontractorFirmSave.RulesUnavailable -> notSaved(null, null, about)
            is SubcontractorFirmSave.OnlineOnly -> notSaved(result.message, person, about)
            is SubcontractorFirmSave.Failed -> notSaved(result.message, person, about)
        }
    }

    /**
     * Cancel and back on the open sheet: the operative's first (back to the firm sheet when it came from there). Also while
     * a save is on its way, which carries on (iOS's Cancel is never greyed out; owner decision 17 Nov: a save never sticks
     * on "Saving…").
     */
    fun cancel() {
        if (_operative.value != null && _firm.value != null) _operative.value = null else close()
    }

    private fun start() {
        sheet++
        blockedUnanswered = false
        readyUnanswered = false
        _save.value = FirmSaveState()
        watching?.cancel()
        watching = scope.launch { editing.connection.collectLatest { refreshBlocked() } }
    }

    private suspend fun refreshBlocked() {
        val blocked = editing.blocked()
        blockedUnanswered = blocked == SubcontractorFirmSave.RulesUnavailable
        _save.update { it.copy(blocked = (blocked as? SubcontractorFirmSave.OnlineOnly)?.message) }
        showRules()
    }

    private fun showRules() = _save.update { it.copy(rulesUnavailable = blockedUnanswered || readyUnanswered) }

    /** Try again on a sheet's "Couldn't load the rules — try again". */
    fun retry() {
        scope.launch {
            refreshBlocked()
            if (_firm.value != null) checkFirm()
            if (_operative.value != null) checkOperative()
        }
    }

    private fun close() {
        sheet++
        watching?.cancel()
        watching = null
        checking?.cancel()
        checking = null
        _firm.value = null
        _operative.value = null
        _save.value = FirmSaveState()
    }

    fun dismissNotSaved() {
        _notSaved.value = null
        _failed.value = null
    }
}

/** The firm sheet's fields for a firm as the rulebook read it (`parseSubcontractorDocument`), nothing tidied (iOS `onAppear`). */
internal fun firmInput(row: JsonObject) = SubcontractorFirmInput(
    name = row.text("name").orEmpty(),
    trade = row.text("subcontractorType").orEmpty(),
    website = row.text("website").orEmpty(),
    address = row.text("address").orEmpty(),
    contacts = (row["contacts"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject },
)
