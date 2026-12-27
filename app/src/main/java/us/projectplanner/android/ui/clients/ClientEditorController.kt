package us.projectplanner.android.ui.clients

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.data.ClientEditing
import us.projectplanner.android.data.ClientInput
import us.projectplanner.android.data.ClientSave
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.Session
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.components.ServerWaitState
import us.projectplanner.android.ui.components.followServerAnswer
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.feedback.FeedbackOutcomes
import us.projectplanner.android.ui.files.FilledFor
import us.projectplanner.android.ui.files.asFilled
import us.projectplanner.android.ui.files.readFilled

/** New Client ([opened] null) or Edit Client while it is open. */
data class ClientEditorUi(
    val id: String,
    /** The client's row the boxes were filled from: what the save compares with. */
    val opened: JsonObject?,
    val input: ClientInput,
    val busy: Boolean = false,
    /** `OFFLINE_ONLINE_ONLY_MESSAGE` while offline; the save and Delete are greyed out. */
    val blocked: String? = null,
    val rulesUnavailable: Boolean = false,
    val serverWait: ServerWaitState? = null,
) {
    /** Nothing on its way and nothing in the way. */
    val free: Boolean get() = !busy && blocked == null && !rulesUnavailable && serverWait == null

    /** iOS `isFormValid`: a name; `clientCreateDocument` refuses a client without one too. */
    val saveEnabled: Boolean get() = free && input.name.isNotBlank()
}

/** What the client forms tell the person after a write. */
sealed interface ClientAlert {
    /** iOS "Client Created"; its OK closes the form. */
    data class Created(val name: String) : ClientAlert
    /** [client] names them once their form has closed, here and below. */
    data class NotSaved(val message: String, val client: String? = null) : ClientAlert
    data class NotDeleted(val message: String, val client: String? = null) : ClientAlert

    /** "Couldn't load the rules — try again"; [retry] null when the form that asked has closed. */
    data class RulesUnavailable(val retry: (() -> Unit)?, val client: String? = null) : ClientAlert
}

/**
 * New Client, Edit Client and Delete Client (iOS `CreateClientView`, `EditClientView`): keeps what is typed and hands it
 * to [ClientEditing]. Unlike the iPhone, which closes and says nothing when a save fails, the form stays with the reason.
 *
 * @param user the signed-in person as `canOpenClients` takes them, asked at each save; null without a rulebook answer.
 * @param onCreated the new client's id, once saved while its form is still open (iOS `CreateClientView.onCreated`).
 * @param record the client whose page this is, or the job whose form; null on a list and on a new job.
 */
class ClientEditorController(
    private val editing: ClientEditing,
    private val scope: CoroutineScope,
    private val session: Session,
    private val user: suspend () -> JsonObject?,
    private val onCreated: (String) -> Unit = {},
    record: String? = null,
) {
    /** `OFFLINE_ONLINE_ONLY_MESSAGE` while the phone knows it is offline: New, Create Client and Edit on the pages are grey too (iOS `canSave`). */
    @OptIn(ExperimentalCoroutinesApi::class)
    val offline: Flow<String?> = editing.connection.mapLatest { (editing.blocked() as? ClientSave.OnlineOnly)?.message }

    private val _editor = MutableStateFlow<ClientEditorUi?>(null)
    val editor: StateFlow<ClientEditorUi?> = _editor

    private val _alert = MutableStateFlow<ClientAlert?>(null)
    val alert: StateFlow<ClientAlert?> = _alert

    /** What was not saved or deleted, for the app to say once the page has closed ([us.projectplanner.android.ui.nav.SaysWhatFailed]). */
    val failed: Flow<LateReason?> = _alert.map { alert ->
        when (alert) {
            is ClientAlert.NotSaved -> LateReason.Words(alert.message, alert.client)
            is ClientAlert.NotDeleted -> LateReason.Words(alert.message, alert.client)
            is ClientAlert.RulesUnavailable -> LateReason.NoRules(alert.client)
            is ClientAlert.Created, null -> null
        }
    }

    /** [failed] is said over the app instead. */
    fun failedTold() {
        if (_alert.value !is ClientAlert.Created) _alert.value = null
    }

    private val _confirmDelete = MutableStateFlow(false)
    val confirmDelete: StateFlow<Boolean> = _confirmDelete

    private val _deleted = MutableStateFlow(false)
    /** The client was deleted: their page closes. */
    val deleted: StateFlow<Boolean> = _deleted

    /** Counts forms opened and closed, so a late server answer is shown only on the form that saved. */
    private var form = 0
    private var watching: Job? = null

    fun openNew() = open(ClientEditorUi(editing.newClientId(), null, ClientInput()))

    /** [row]: the client as `parseClientDocument` gave it. */
    fun openEdit(row: JsonObject) {
        val id = row.text("id") ?: return
        open(ClientEditorUi(id, row, ClientInput(
            name = row.text("name").orEmpty(), email = row.text("email").orEmpty(),
            phone = row.text("phone").orEmpty(), address = row.text("address").orEmpty(),
        )))
    }

    private fun open(ui: ClientEditorUi) {
        form++
        _editor.value = ui
        watching?.cancel()
        watching = scope.launch { editing.connection.collectLatest { refreshBlocked() } }
    }

    private val filledFor = FilledFor.of(session, record)

    /** The form as the page keeps it for when Android closes the app. [opened] is what a save compares with, whatever is saved meanwhile. */
    @Serializable
    private data class Filled(val of: FilledFor, val id: String, val opened: JsonObject?, val input: ClientInput)

    /** The open form for `KeepFilledForm`; null while none is, while it is being saved, and once "Client Created" says it was. */
    fun filled(): String? = _editor.value?.takeUnless { it.busy || it.serverWait != null || _alert.value is ClientAlert.Created }
        ?.let { Filled(filledFor, it.id, it.opened, it.input).asFilled() }

    /** [filled] back after Android closed the app; a form already open stays. */
    fun reopen(filled: String) {
        val before = readFilled<Filled>(filled)?.takeIf { it.of == filledFor } ?: return
        if (_editor.value == null) open(ClientEditorUi(before.id, before.opened, before.input))
    }

    private suspend fun refreshBlocked() {
        val blocked = editing.blocked()
        _editor.update { it?.copy(blocked = (blocked as? ClientSave.OnlineOnly)?.message, rulesUnavailable = blocked == ClientSave.RulesUnavailable) }
    }

    fun retryBlocked() {
        scope.launch { refreshBlocked() }
    }

    fun change(input: ClientInput) = _editor.update { it?.copy(input = input) }

    /**
     * Cancel and back: closes the form, also while a save or delete is on its way, which carries on (iOS's Cancel is never
     * greyed out; owner decision 17 Nov: a save never sticks on "Saving…"). A late refusal still says so.
     */
    fun cancel() = close()

    private fun close() {
        form++
        watching?.cancel()
        _editor.value = null
        _confirmDelete.value = false
    }

    fun save() {
        val ui = _editor.value ?: return
        if (!ui.saveEnabled) return
        run(::save, failed = ClientAlert::NotSaved) { person ->
            if (ui.opened == null) editing.create(session, person, ui.id, ui.input) else editing.edit(session, person, ui.opened, ui.input)
        }
    }

    fun askDelete() {
        val ui = _editor.value ?: return
        if (ui.opened != null && ui.free) _confirmDelete.value = true
    }

    fun cancelDelete() {
        _confirmDelete.value = false
    }

    fun delete() {
        _confirmDelete.value = false
        val ui = _editor.value ?: return
        if (ui.opened == null || !ui.free) return
        run(::delete, failed = ClientAlert::NotDeleted, deleting = true) { person -> editing.delete(session, person, ui.id) }
    }

    /** One write from the open form. [again] repeats it from "Couldn't load the rules — try again". */
    private fun run(again: () -> Unit, failed: (String, String?) -> ClientAlert, deleting: Boolean = false, write: suspend (JsonObject) -> ClientSave) {
        val mine = form
        // Who a late alert is about: a delete's is the stored name, whatever was typed.
        val client = _editor.value?.let { if (deleting) it.opened?.text("name") else it.input.name }?.trim()
        _editor.update { it?.copy(busy = true) }
        scope.launch {
            // Once started, the write finishes even if the form and its page close (Cancel, then Back) meanwhile.
            val first = withContext(NonCancellable) { user()?.let { write(it) } ?: ClientSave.RulesUnavailable }
            Feedback.saved(FeedbackOutcomes.client(first))
            if (form == mine) _editor.update { it?.copy(busy = false) }
            var result = first
            if (first is ClientSave.WaitingForServer) {
                // Owner decision 17 Nov: stay on the form with the amber note, red after about 90 s.
                if (form == mine) _editor.update { it?.copy(serverWait = ServerWaitState.WAITING) }
                result = followServerAnswer(first.confirmation) {
                    if (form == mine) _editor.update { it?.copy(serverWait = ServerWaitState.NOT_CONFIRMED) }
                }
                if (form == mine) _editor.update { it?.copy(serverWait = null) }
                Feedback.saved(FeedbackOutcomes.client(result))
            }
            // A page gone with the person's access has no form to stand over: the client is named, as for a closed one.
            val open = form == mine && isActive
            show(result, open, again, { failed(it, client.takeUnless { open }) }, client, deleting)
        }
    }

    private fun show(result: ClientSave, open: Boolean, again: () -> Unit, failed: (String) -> ClientAlert, client: String?, deleting: Boolean) {
        when (result) {
            is ClientSave.Saved -> if (deleting) {
                if (open) close()
                _deleted.value = true
            } else if (open) {
                val ui = _editor.value
                if (ui?.opened == null) {
                    onCreated(result.id)
                    _alert.value = ClientAlert.Created(ui?.input?.name.orEmpty().trim())
                } else close()
            }
            ClientSave.NothingToSave -> if (open) close()
            // A refusal for a form closed meanwhile still says so, and whose it was.
            is ClientSave.OnlineOnly -> _alert.value = failed(result.message)
            is ClientSave.Failed -> _alert.value = failed(result.message)
            ClientSave.RulesUnavailable -> _alert.value = if (open) ClientAlert.RulesUnavailable(again) else ClientAlert.RulesUnavailable(retry = null, client)
            is ClientSave.WaitingForServer -> Unit // followed already
        }
    }

    fun dismissAlert() {
        val created = _alert.value is ClientAlert.Created
        _alert.value = null
        if (created) close()
    }

    fun retryAlert() {
        val retry = (_alert.value as? ClientAlert.RulesUnavailable)?.retry
        _alert.value = null
        retry?.invoke()
    }
}
