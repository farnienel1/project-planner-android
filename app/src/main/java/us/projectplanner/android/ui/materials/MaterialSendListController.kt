package us.projectplanner.android.ui.materials

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.data.MaterialSendList
import us.projectplanner.android.rulebook.MaterialWhatsAppInput
import us.projectplanner.android.rulebook.MaterialWhatsAppRecipient
import us.projectplanner.android.rulebook.MaterialWhatsAppRow
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.materialOrderIncludesDeliveryRequired
import us.projectplanner.android.rulebook.materialWhatsAppLine
import us.projectplanner.android.rulebook.materialWhatsAppRows
import us.projectplanner.android.rulebook.text

/** The WhatsApp sheet's Order / Quote switch; [script] is the rulebook's `requestType`. iOS `MaterialOrderRequest.RequestType`. */
enum class WhatsAppType(val script: String) { Order("order"), Quote("quote") }

/** The rulebook's row for the chosen contact: asking, no answer ("Couldn't load the rules — try again"), or answered. */
sealed interface WhatsAppRowState {
    data object Loading : WhatsAppRowState
    data object NoAnswer : WhatsAppRowState
    data class Ready(val row: MaterialWhatsAppRow) : WhatsAppRowState
}

/** The line under the buttons (iOS `hint`); the screen words the fixed ones, [Reason] is the rulebook's own sentence. */
sealed interface WhatsAppHint {
    data object Copied : WhatsAppHint
    data object Opened : WhatsAppHint
    data object OpenFailed : WhatsAppHint
    data class Reason(val text: String) : WhatsAppHint
}

/** iOS `MaterialsWhatsAppSheet`'s state. */
data class WhatsAppUi(
    val type: WhatsAppType,
    val recipients: List<MaterialWhatsAppRecipient>,
    val recipientId: String,
    /** The "Mobile (for WhatsApp)" field: the contact's stored mobile until edited. Never saved (no write in this slice). */
    val phone: String,
    val row: WhatsAppRowState,
    val hint: WhatsAppHint?,
) {
    val recipient: MaterialWhatsAppRecipient? get() = recipients.firstOrNull { it.id == recipientId } ?: recipients.firstOrNull()
}

/**
 * The Send list's choices (iOS `selectedMaterialIds`, `selectedContactIds`). [touched]: the person has changed a line's
 * tick; until then every line shown is ticked, also lines the server adds after the page opened.
 */
data class SendListSelection(val lineIds: Set<String> = emptySet(), val contactIds: Set<String> = emptySet(), val touched: Boolean = false)

/** Who sends: the organisation's name, the person's name (`displayName` as `parseUserDocument` reads it) and the zone. */
data class WhatsAppSender(val organisationName: String, val userName: String, val timeZone: String)

/**
 * The Send list's WhatsApp part (iOS `MaterialsSendListSheet.beginWhatsApp` / `whatsAppRecipients` and
 * `MaterialsWhatsAppSheet`), read only: which lines and contacts are ticked, and the message for the chosen contact. The
 * message, number, link and refusal reason are the rulebook's (`materialWhatsAppRows`, whether a delivery goes in is
 * `materialOrderIncludesDeliveryRequired`); this class only keeps the choices and asks again when one changes. It writes
 * nothing: no send record, no status, no contact (iOS "Save mobile to this contact" is not built, known issue #65).
 */
class MaterialSendListController(private val engine: RulebookEngine, private val scope: CoroutineScope, private val sender: WhatsAppSender) {
    private val _selection = MutableStateFlow(SendListSelection())
    val selection: StateFlow<SendListSelection> = _selection

    private val _whatsApp = MutableStateFlow<WhatsAppUi?>(null)
    /** Non-null while the WhatsApp message page is open. */
    val whatsApp: StateFlow<WhatsAppUi?> = _whatsApp

    private val _needsRecipient = MutableStateFlow(false)
    /** iOS's "Could not send" alert: Send via WhatsApp with no contact ticked. */
    val needsRecipient: StateFlow<Boolean> = _needsRecipient

    /** The list and the ticked lines the open page was started with (iOS passes them into the sheet). */
    private var opened: Pair<MaterialSendList, List<JsonObject>>? = null
    private var asking: Job? = null

    /**
     * Every line shown is ticked (iOS `.task`: `selectedMaterialIds = all` when the sheet opens), each time the list
     * changes, until the person changes a line's tick; after that their choice is kept.
     */
    fun listReady(list: MaterialSendList) {
        _selection.update { s -> if (s.touched) s else s.copy(lineIds = list.lines.mapNotNull { it.text("id") }.toSet()) }
    }

    fun toggleLine(id: String) = _selection.update { s -> s.copy(lineIds = if (id in s.lineIds) s.lineIds - id else s.lineIds + id, touched = true) }

    fun toggleContact(id: String) = _selection.update { s -> s.copy(contactIds = if (id in s.contactIds) s.contactIds - id else s.contactIds + id) }

    /** The ticked lines in the list's order (iOS `materials.filter { selectedMaterialIds.contains($0.id) }`). */
    fun selectedLines(list: MaterialSendList): List<JsonObject> = list.lines.filter { it.text("id") in _selection.value.lineIds }

    /**
     * The ticked wholesaler contacts, wholesaler by wholesaler in the list's order (iOS `whatsAppRecipients`, web
     * `buildRecipientSnapshots`). One-off recipients are not on Android yet (known issue #65).
     */
    fun recipients(list: MaterialSendList): List<MaterialWhatsAppRecipient> {
        val ticked = _selection.value.contactIds
        return list.wholesalers.flatMap { wholesaler ->
            (wholesaler["contacts"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
                .filter { it.text("id") in ticked }
                .map { c -> MaterialWhatsAppRecipient(c.text("id").orEmpty(), c.text("name").orEmpty(), wholesaler.text("name"), c.text("phone").orEmpty()) }
        }
    }

    /** iOS `beginWhatsApp`: nothing with no line ticked; the alert with no contact; otherwise the page for the first contact. */
    fun beginWhatsApp(list: MaterialSendList) {
        val lines = selectedLines(list)
        if (lines.isEmpty()) return
        val recipients = recipients(list)
        if (recipients.isEmpty()) {
            _needsRecipient.value = true
            return
        }
        opened = list to lines
        val first = recipients.first()
        _whatsApp.value = WhatsAppUi(WhatsAppType.Order, recipients, first.id, first.phone, WhatsAppRowState.Loading, hint = null)
        ask()
    }

    fun dismissNeedsRecipient() {
        _needsRecipient.value = false
    }

    fun closeWhatsApp() {
        asking?.cancel()
        _whatsApp.value = null
        opened = null
    }

    fun setType(type: WhatsAppType) {
        _whatsApp.update { it?.copy(type = type) }
        ask()
    }

    /** Another contact: its stored mobile, and the hint cleared (iOS `onChange(of: recipientId)`). */
    fun selectRecipient(id: String) {
        _whatsApp.update { ui -> ui?.copy(recipientId = id, phone = ui.recipients.firstOrNull { it.id == id }?.phone.orEmpty(), hint = null) }
        ask()
    }

    /** The mobile typed (iOS `onChange(of: phone)` clears the hint). */
    fun setPhone(phone: String) {
        _whatsApp.update { it?.copy(phone = phone, hint = null) }
        ask()
    }

    fun retry() = ask()

    /** "Copy message": the screen put the rulebook's message on the clipboard. */
    fun copied() = _whatsApp.update { it?.copy(hint = WhatsAppHint.Copied) }

    /**
     * "Open WhatsApp": the rulebook's link when the row is ok; otherwise null and the rulebook's reason as the hint (iOS
     * `openWhatsApp`).
     */
    fun linkToOpen(): String? {
        val ui = _whatsApp.value ?: return null
        val row = (ui.row as? WhatsAppRowState.Ready)?.row ?: return null
        if (row.ok && row.url != null) return row.url
        _whatsApp.value = ui.copy(hint = row.reason?.let(WhatsAppHint::Reason))
        return null
    }

    /** What the phone did with the link. */
    fun openResult(opened: Boolean) = _whatsApp.update { it?.copy(hint = if (opened) WhatsAppHint.Opened else WhatsAppHint.OpenFailed) }

    /**
     * Asks the rulebook for the chosen contact's row with the typed mobile (iOS `row`); a newer question replaces it.
     * The last answered row stays on screen while the next is worked out (no flicker per keystroke); Loading shows only
     * before the first answer or after no answer.
     */
    private fun ask() {
        val ui = _whatsApp.value ?: return
        val (list, lines) = opened ?: return
        val recipient = ui.recipient?.copy(phone = ui.phone) ?: return
        asking?.cancel()
        _whatsApp.update { if (it != null && it.row !is WhatsAppRowState.Ready) it.copy(row = WhatsAppRowState.Loading) else it }
        asking = scope.launch {
            val withDelivery = engine.materialOrderIncludesDeliveryRequired(ui.type.script)
            val rows = withDelivery?.let {
                engine.materialWhatsAppRows(
                    MaterialWhatsAppInput(
                        requestType = ui.type.script,
                        organisationName = sender.organisationName,
                        requestingUserName = sender.userName,
                        jobNumber = list.jobNumber,
                        projectName = list.siteName,
                        projectAddress = list.siteAddress,
                        deliveryAt = if (it) list.deliveryAt else null,
                        countryCode = list.countryCode,
                        timeZone = sender.timeZone,
                        materials = lines.map(::materialWhatsAppLine),
                        recipients = listOf(recipient),
                    ),
                )
            }
            val row = rows?.firstOrNull()
            _whatsApp.update { current ->
                if (current == null || current.recipientId != ui.recipientId || current.phone != ui.phone || current.type != ui.type) current
                else current.copy(row = row?.let(WhatsAppRowState::Ready) ?: WhatsAppRowState.NoAnswer)
            }
        }
    }
}
