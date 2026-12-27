package us.projectplanner.android.ui.materials

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.WholesalerContactInput
import us.projectplanner.android.data.WholesalerEditing
import us.projectplanner.android.data.WholesalerInput
import us.projectplanner.android.data.WholesalerOpened
import us.projectplanner.android.data.WholesalerSave
import us.projectplanner.android.ui.components.ServerWaitState
import us.projectplanner.android.ui.components.followServerAnswer
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.feedback.FeedbackOutcomes
import us.projectplanner.android.ui.files.FilledFor
import us.projectplanner.android.ui.files.asFilled
import us.projectplanner.android.ui.files.readFilled

/** The editor sheet (iOS `WholesalerEditorSheet`): Add Wholesaler, or Edit Wholesaler for [editingId]. */
data class WholesalerEditorUi(
    val editingId: String?,
    val input: WholesalerInput,
    /** A save or delete is on its way: Save and Delete are greyed out. */
    val busy: Boolean = false,
    /** Offline: the rulebook's `OFFLINE_ONLINE_ONLY_MESSAGE`, shown under the bar; Save and Delete are greyed out. */
    val blocked: String? = null,
    /** No rulebook answer for whether a save may be made now: "Couldn't load the rules — try again" with Try again. */
    val rulesUnavailable: Boolean = false,
    /** Saved on this phone, waiting for the server (known issue #128): the sheet stays, Save greyed out, Cancel closes it. */
    val serverWait: ServerWaitState? = null,
    /**
     * The firm's stored contacts exactly as stored (Edit), the rows Save passes to `wholesalerFields`, for its form
     * check; null for a new firm or while they load.
     */
    val storedContacts: JsonElement? = null,
    /** [storedContacts] are in (always for a new firm): the form check waits for them. */
    val storedReady: Boolean = true,
    /** The input `wholesalerFields` last answered for; Save waits until it is [input]. */
    val checked: WholesalerInput? = null,
    /** `wholesalerFields`' words for [checked] when it may not be saved yet; null when it may. */
    val formError: String? = null,
    /** No rulebook answer for the form check: "Couldn't load the rules — try again" with Try again. */
    val formUnavailable: Boolean = false,
    /** The firm as this sheet opened it (Edit), never changed while the sheet is open: a save is judged against it. Null for a new firm. */
    val opened: WholesalerOpened? = null,
    /** A delete is on its way: Cancel waits for it (a save's never does). */
    val deleting: Boolean = false,
    /** What the sheet says while it has no contact (`WHOLESALER_CONTACT_REQUIRED_MESSAGE`); null until it answers. */
    val needContact: String? = null,
    /** No rulebook answer for [needContact]: "Couldn't load the rules — try again" with Try again. */
    val needContactUnavailable: Boolean = false,
    /** The contact the last Save was refused for; its row says why ([refusedWords]). */
    val refused: RefusedContact? = null,
) {
    /** Why Save was refused for [contact], while it still reads as it did then; null: its row says nothing. */
    fun refusedWords(contact: WholesalerContactInput): String? =
        refused?.takeIf { it.contact == contact.copy(isPrimary = it.contact.isPrimary) }?.words

    /** iOS `canSave` (`wholesalerFields`' form check, 1.128.0) with nothing on its way. */
    val saveEnabled: Boolean get() =
        checked == input && formError == null && !formUnavailable && !busy && blocked == null && !rulesUnavailable && serverWait == null
}

/** A contact as typed when Save was refused for it, and the rulebook's words. */
data class RefusedContact(val contact: WholesalerContactInput, val words: String)

/** What the wholesaler pages tell the person after a write. */
sealed interface WholesalerAlert {
    /** "Could not save wholesaler" with the reason. [firm]: its name once its sheet has closed, else null. */
    data class SaveFailed(val message: String, val firm: String? = null) : WholesalerAlert

    /** "Could not delete wholesaler" with the reason. */
    data class DeleteFailed(val message: String) : WholesalerAlert

    /** "Could not save wholesaler" with `wholesalerFields`' words ("Add at least one contact with name and email."). */
    data class Incomplete(val message: String) : WholesalerAlert

    /**
     * No rulebook answer: "Couldn't load the rules — try again". Try again repeats the action; [retry] null (the sheet
     * that asked has closed, nothing to repeat) shows the words with OK only.
     */
    data class RulesUnavailable(val retry: (() -> Unit)?) : WholesalerAlert
}

/**
 * The wholesaler editor sheet and its Delete (iOS `WholesalerEditorSheet`). It keeps what is typed and passes it to
 * [WholesalerEditing]; which contact is primary after a remove, the stored fields and online only are the rulebook's,
 * asked there. "Make primary" and the new firm's first contact being primary are the person's choice and iOS's
 * starting form (`loadInitial`), not rules.
 *
 * Unlike iOS, whose save failure only plays the refusal sound, the sheet stays open and an alert says why (as the
 * catalogue editor, known issue #165).
 */
class WholesalerEditorController(
    private val editing: WholesalerEditing,
    private val scope: CoroutineScope,
    private val session: Session,
    /** The firm whose page this is; null on the list. */
    record: String? = null,
) {
    private val _editor = MutableStateFlow<WholesalerEditorUi?>(null)
    /** Non-null while the editor sheet is open. */
    val editor: StateFlow<WholesalerEditorUi?> = _editor

    private val _alert = MutableStateFlow<WholesalerAlert?>(null)
    val alert: StateFlow<WholesalerAlert?> = _alert

    /** The wholesaler last saved or deleted: what an alert that does not name it is about. */
    private var changing: String? = null

    /** What was not saved or deleted, for the app to say once the page has closed ([us.projectplanner.android.ui.nav.SaysWhatFailed]). */
    val failed: Flow<LateReason?> = _alert.map { alert ->
        when (alert) {
            is WholesalerAlert.SaveFailed -> LateReason.Words(alert.message, alert.firm ?: changing)
            is WholesalerAlert.DeleteFailed -> LateReason.Words(alert.message, changing)
            is WholesalerAlert.Incomplete -> LateReason.Words(alert.message, changing)
            is WholesalerAlert.RulesUnavailable -> LateReason.NoRules(changing)
            null -> null
        }
    }

    private val _confirmDelete = MutableStateFlow(false)
    /** iOS "Delete Wholesaler" alert (Cancel / Delete) is showing. */
    val confirmDelete: StateFlow<Boolean> = _confirmDelete

    private val _deleted = MutableStateFlow(false)
    /** The firm was deleted: the detail page closes. A state, so the controller never holds the screen. */
    val deleted: StateFlow<Boolean> = _deleted

    /** Counts sheets opened and closed, so a late server answer is shown only on the sheet that saved (known issue #128). */
    private var sheet = 0
    private var watching: Job? = null
    private var checking: Job? = null
    private var loading: Job? = null

    /** "+": an empty Add Wholesaler sheet with one empty contact, primary (iOS `loadInitial`). */
    fun openNew() = open(null, WholesalerInput(contacts = listOf(WholesalerContactInput(editing.newContactId(), isPrimary = true))))

    /**
     * Detail › Edit: the sheet filled with the firm as the rulebook read it (iOS `loadInitial` for `.edit`), from the
     * reader's own row ([WholesalerUi.row]), never the page's display values, so an untouched field is not rewritten.
     */
    fun openEdit(w: WholesalerUi) {
        val row = w.row ?: return
        open(w.id, wholesalerInput(row))
    }

    /** [input] is what the fields show, [opened] what a save is judged against and [stored] its [WholesalerEditorUi.storedContacts], when they were read before. */
    private fun open(id: String?, input: WholesalerInput, opened: WholesalerOpened? = id?.let { WholesalerOpened(it, input) }, stored: JsonElement? = null) {
        sheet++
        _editor.value = WholesalerEditorUi(id, input, storedContacts = stored, storedReady = id == null || stored != null, opened = opened)
        watching?.cancel()
        // Whether a save may be made now, asked again when the connection changes.
        watching = scope.launch {
            launch { askNeedContact() }
            editing.connection.collectLatest { refreshBlocked() }
        }
        if (id == null || stored != null) recheck() else loadStored(id)
    }

    private val filledFor = FilledFor.of(session, record)

    /** The sheet as the page keeps it for when Android closes the app, with the firm as the sheet opened it. */
    @Serializable
    private data class Filled(val of: FilledFor, val id: String?, val input: WholesalerInput, val opened: WholesalerOpened?, val stored: JsonElement?)

    /** The open sheet for `KeepFilledForm`; null while none is, and while it is being saved or deleted. */
    fun filled(): String? = _editor.value?.takeUnless { it.busy || it.serverWait != null }
        ?.let { Filled(filledFor, it.editingId, it.input, it.opened, it.storedContacts).asFilled() }

    /** [filled] back after Android closed the app; a sheet already open stays. */
    fun reopen(filled: String) {
        val before = readFilled<Filled>(filled)?.takeIf { it.of == filledFor } ?: return
        if (_editor.value == null) open(before.id, before.input, before.opened, before.stored)
    }

    /**
     * Edit: the stored contacts exactly as stored, the same rows Save gives `wholesalerFields`, so Save is on only when
     * the save would be accepted. Not read: "Couldn't load the rules — try again", whose Try again reads them again.
     */
    private fun loadStored(id: String) {
        val mine = sheet
        loading?.cancel()
        loading = scope.launch {
            val stored = editing.storedContacts(session, id)
            if (sheet != mine) return@launch
            if (stored == null) {
                _editor.update { it?.copy(formUnavailable = true) }
                return@launch
            }
            _editor.update { it?.copy(storedContacts = stored, storedReady = true) }
            recheck()
        }
    }

    /** Asks `wholesalerFields` whether what is typed may be saved (iOS `canSave`); only the latest answer counts. */
    private fun recheck() {
        val ui = _editor.value ?: return
        if (!ui.storedReady) return
        val input = ui.input
        val mine = sheet
        checking?.cancel()
        checking = scope.launch {
            val answer = editing.formCheck(ui.opened, input, ui.storedContacts)
            if (sheet != mine) return@launch
            _editor.update {
                if (it == null || it.input != input) it
                else it.copy(
                    checked = input,
                    formError = (answer as? WholesalerSave.Incomplete)?.message,
                    formUnavailable = answer == WholesalerSave.RulesUnavailable,
                )
            }
        }
    }

    private suspend fun askNeedContact() {
        val words = editing.contactRequiredMessage()
        _editor.update { it?.copy(needContact = words, needContactUnavailable = words == null) }
    }

    private suspend fun refreshBlocked() {
        val blocked = editing.blocked()
        _editor.update {
            it?.copy(
                blocked = (blocked as? WholesalerSave.OnlineOnly)?.message,
                rulesUnavailable = blocked == WholesalerSave.RulesUnavailable,
            )
        }
    }

    /** Try again on the sheet's "Couldn't load the rules — try again". */
    fun retryBlocked() {
        scope.launch { refreshBlocked() }
        val ui = _editor.value ?: return
        if (ui.needContactUnavailable) scope.launch { askNeedContact() }
        if (!ui.storedReady && ui.editingId != null) loadStored(ui.editingId) else recheck()
    }

    /** A firm field changed (name, trade, address, account number). The contacts are changed below. */
    fun change(input: WholesalerInput) {
        _editor.update { it?.copy(input = it.input.copy(name = input.name, trade = input.trade, address = input.address, accountNumber = input.accountNumber)) }
        recheck()
    }

    /** A contact's name, email or mobile changed. */
    fun changeContact(contact: WholesalerContactInput) = updateContacts { list -> list.map { if (it.id == contact.id) contact else it } }

    /** "Add contact": a new empty contact, not primary (iOS `addContact`; a firm always has one by then). */
    fun addContact() = updateContacts { it + WholesalerContactInput(editing.newContactId(), isPrimary = it.isEmpty()) }

    /** "Make primary": this contact only (iOS `setPrimary`). */
    fun makePrimary(id: String) = updateContacts { list -> list.map { it.copy(isPrimary = it.id == id) } }

    /**
     * "Remove" (offered only while there is more than one contact, as iOS). When the primary contact goes, the rulebook
     * picks the new one (`parseWholesalerDocument`: the first), as iOS `ensurePrimary` does.
     */
    fun removeContact(id: String) {
        val ui = _editor.value ?: return
        if (ui.input.contacts.size <= 1) return
        val left = ui.input.contacts.filterNot { it.id == id }
        _editor.value = ui.copy(input = ui.input.copy(contacts = left))
        recheck()
        if (left.any { it.isPrimary }) return
        val mine = sheet
        scope.launch {
            val primary = editing.primaryContactId(left) ?: return@launch
            if (sheet == mine) makePrimary(primary)
        }
    }

    private fun updateContacts(change: (List<WholesalerContactInput>) -> List<WholesalerContactInput>) {
        _editor.update { it?.copy(input = it.input.copy(contacts = change(it.input.contacts))) }
        recheck()
    }

    /**
     * Cancel and back: closes the sheet, also while a save is on its way, which carries on (iOS's Cancel is never greyed
     * out; owner decision 17 Nov: a save never sticks on "Saving…"). A late refusal still says so. A delete is waited for.
     */
    fun cancel() {
        if (_editor.value?.deleting == true) return
        close()
    }

    private fun close() {
        sheet++
        watching?.cancel()
        watching = null
        checking?.cancel()
        checking = null
        loading?.cancel()
        loading = null
        _editor.value = null
    }

    /**
     * Save (greyed out until there is a name and a complete contact, as iOS). Refused for one contact, the sheet keeps
     * everything and that contact's row says why.
     */
    fun save() {
        val ui = _editor.value ?: return
        if (!ui.saveEnabled) return
        _editor.value = ui.copy(busy = true, refused = null)
        val mine = sheet
        scope.launch {
            // Once started, the save finishes even if the sheet and its page close (Cancel, then Back) meanwhile.
            val result = withContext(NonCancellable) { editing.save(session, ui.opened, ui.input) }
            val refused = (result as? WholesalerSave.Incomplete)?.let { no ->
                ui.input.contacts.firstOrNull { it.id == no.contactId }?.let { RefusedContact(it, no.message) }
            }
            if (sheet == mine) _editor.update { it?.copy(busy = false, refused = refused) }
            showSave(result, mine, ui.input.name)
        }
    }

    /** [mine] is the sheet that saved [firm]: a late answer changes only that sheet, never one opened since. */
    private suspend fun showSave(result: WholesalerSave, mine: Int, firm: String) {
        changing = firm
        Feedback.saved(FeedbackOutcomes.wholesaler(result))
        when (result) {
            is WholesalerSave.WaitingForServer -> {
                // Owner decision 17 Nov: stay on the sheet with the amber note, red after about 90 s.
                if (sheet == mine) _editor.update { it?.copy(serverWait = ServerWaitState.WAITING) }
                val late = followServerAnswer(result.confirmation) {
                    if (sheet == mine) _editor.update { it?.copy(serverWait = ServerWaitState.NOT_CONFIRMED) }
                }
                val stillOpen = sheet == mine && _editor.value != null
                if (stillOpen) {
                    _editor.update { it?.copy(serverWait = null) }
                    showSave(late, mine, firm)
                } else if (late !is WholesalerSave.Saved && late !is WholesalerSave.NothingToSave && late !is WholesalerSave.PendingSync) {
                    // A late refusal for a sheet closed meanwhile still says so (as the catalogue editor).
                    changing = firm
                    Feedback.saved(FeedbackOutcomes.wholesaler(late))
                    _alert.value = when (late) {
                        is WholesalerSave.Failed -> WholesalerAlert.SaveFailed(late.message, firm)
                        is WholesalerSave.OnlineOnly -> WholesalerAlert.SaveFailed(late.message, firm)
                        is WholesalerSave.Incomplete -> WholesalerAlert.SaveFailed(late.message, firm)
                        // The sheet is closed, so there is nothing to repeat: the words with OK only.
                        else -> WholesalerAlert.RulesUnavailable(retry = null)
                    }
                }
            }
            WholesalerSave.Saved, WholesalerSave.NothingToSave, WholesalerSave.PendingSync -> if (sheet == mine) close()
            // Try again only on the sheet that saved: closed, there is nothing to repeat.
            WholesalerSave.RulesUnavailable -> _alert.value = WholesalerAlert.RulesUnavailable(retry = if (sheet == mine) ::save else null)
            is WholesalerSave.Incomplete ->
                _alert.value = if (sheet == mine) WholesalerAlert.Incomplete(result.message) else WholesalerAlert.SaveFailed(result.message, firm)
            is WholesalerSave.OnlineOnly -> _alert.value = WholesalerAlert.SaveFailed(result.message, firm.takeIf { sheet != mine })
            is WholesalerSave.Failed -> _alert.value = WholesalerAlert.SaveFailed(result.message, firm.takeIf { sheet != mine })
        }
    }

    /** "Delete Wholesaler": asks first (iOS alert "Are you sure you want to delete …? This cannot be undone."). */
    fun askDelete() {
        val ui = _editor.value ?: return
        if (ui.editingId == null || ui.busy || ui.blocked != null || ui.rulesUnavailable) return
        _confirmDelete.value = true
    }

    fun cancelDelete() {
        _confirmDelete.value = false
    }

    /** "Delete": deletes the firm; once deleted the sheet closes and [deleted] turns true. */
    fun delete() {
        _confirmDelete.value = false
        val ui = _editor.value ?: return
        val id = ui.editingId ?: return
        if (ui.busy) return
        _editor.value = ui.copy(busy = true, deleting = true)
        scope.launch {
            // Once started, the delete finishes even if the page goes meanwhile.
            val result = withContext(NonCancellable) { editing.delete(session, id) }
            changing = ui.opened?.input?.name ?: ui.input.name
            _editor.update { it?.copy(busy = false, deleting = false) }
            Feedback.saved(FeedbackOutcomes.wholesaler(result))
            when (result) {
                WholesalerSave.Saved, WholesalerSave.NothingToSave, WholesalerSave.PendingSync, is WholesalerSave.WaitingForServer -> {
                    close()
                    _deleted.value = true
                }
                WholesalerSave.RulesUnavailable -> _alert.value = WholesalerAlert.RulesUnavailable(::delete)
                is WholesalerSave.Incomplete -> Unit // a delete never answers this
                is WholesalerSave.OnlineOnly -> _alert.value = WholesalerAlert.DeleteFailed(result.message)
                is WholesalerSave.Failed -> _alert.value = WholesalerAlert.DeleteFailed(result.message)
            }
        }
    }

    fun dismissAlert() {
        _alert.value = null
    }

    /** Try again on "Couldn't load the rules — try again": closes the alert and repeats the action. */
    fun retryAlert() {
        val alert = _alert.value as? WholesalerAlert.RulesUnavailable ?: return
        _alert.value = null
        alert.retry?.invoke()
    }
}

/**
 * The editor's fields for a firm as the rulebook read it: [row] is `parseWholesalerDocument`'s own row (not the page's
 * display values), passed through as it is, as iOS fills the sheet from its model. No field is tidied here.
 */
fun wholesalerInput(row: JsonObject): WholesalerInput = WholesalerInput(
    name = row.string("name"),
    trade = row.string("trade"),
    address = row.string("address"),
    accountNumber = row.string("accountNumber"),
    contacts = (row["contacts"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.map { c ->
        WholesalerContactInput(
            id = c.string("id"),
            name = c.string("name"),
            email = c.string("email"),
            phone = c.string("phone"),
            isPrimary = (c["isPrimary"] as? JsonPrimitive)?.takeUnless { it.isString }?.content == "true",
        )
    },
)

/** The reader's text for [key] as it is, or "" when it gave none (null or missing). */
private fun JsonObject.string(key: String): String = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
