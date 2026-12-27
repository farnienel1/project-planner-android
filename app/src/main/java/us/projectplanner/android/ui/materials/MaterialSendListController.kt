package us.projectplanner.android.ui.materials

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.R
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.MaterialEmailSending
import us.projectplanner.android.data.MaterialSendInput
import us.projectplanner.android.data.MaterialSendList
import us.projectplanner.android.data.MaterialSendRecipient
import us.projectplanner.android.data.MaterialSendResult
import us.projectplanner.android.data.NotSaved
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.WholesalerEditing
import us.projectplanner.android.data.WholesalerOpened
import us.projectplanner.android.data.WholesalerSave
import us.projectplanner.android.data.failureWords
import us.projectplanner.android.rulebook.MaterialWhatsAppInput
import us.projectplanner.android.rulebook.MaterialWhatsAppRecipient
import us.projectplanner.android.rulebook.MaterialWhatsAppRow
import us.projectplanner.android.rulebook.ResendLine
import us.projectplanner.android.rulebook.ResendReviewCopy
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.clockMinutesFromDeliveryInstant
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.englishDayKeyText
import us.projectplanner.android.rulebook.formatClockMinutes
import us.projectplanner.android.rulebook.formatMaterialDeliveryRequired
import us.projectplanner.android.rulebook.materialDeliveryInstant
import us.projectplanner.android.rulebook.materialOneOffNeedsNameMessage
import us.projectplanner.android.rulebook.materialOneOffRecipient
import us.projectplanner.android.rulebook.materialOneOffRecipientsWith
import us.projectplanner.android.rulebook.materialOrderIncludesDeliveryRequired
import us.projectplanner.android.rulebook.materialOrderNoRecipientMessage
import us.projectplanner.android.rulebook.materialOrderOneWholesalerTitle
import us.projectplanner.android.rulebook.materialOrderSendRefusedMessage
import us.projectplanner.android.rulebook.materialOrderWholesalerCheck
import us.projectplanner.android.rulebook.materialResendReviewCopy
import us.projectplanner.android.rulebook.materialWhatsAppLine
import us.projectplanner.android.rulebook.materialWhatsAppRows
import us.projectplanner.android.rulebook.offlineOnlineOnlyMessage
import us.projectplanner.android.rulebook.partitionMaterialsForResend
import us.projectplanner.android.rulebook.personSignatureName
import us.projectplanner.android.rulebook.resendHeadline
import us.projectplanner.android.rulebook.resendSubheadline
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.feedback.FeedbackOutcomes
import us.projectplanner.android.ui.feedback.materialEmail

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

    /** iOS "Mobile number saved to this contact." */
    data object MobileSaved : WhatsAppHint

    /** Save mobile without a rulebook answer: "Couldn't load the rules — try again". */
    data object RulesUnavailable : WhatsAppHint
}

/** iOS `MaterialsWhatsAppSheet`'s state. */
data class WhatsAppUi(
    val type: WhatsAppType,
    val recipients: List<MaterialWhatsAppRecipient>,
    val recipientId: String,
    /** The "Mobile (for WhatsApp)" field: the contact's stored mobile until edited; "Save mobile to this contact" stores it. */
    val phone: String,
    val row: WhatsAppRowState,
    val hint: WhatsAppHint?,
    /** `canManageWholesalers`: whether this person may change a wholesaler's contact. */
    val mayManageContacts: Boolean = false,
    /** iOS `isSavingPhone`: "Saving…". */
    val savingMobile: Boolean = false,
) {
    val recipient: MaterialWhatsAppRecipient? get() = recipients.firstOrNull { it.id == recipientId } ?: recipients.firstOrNull()

    /** iOS: "Save mobile to this contact" shows for a wholesaler's contact while the mobile typed is not the stored one. */
    val offersSaveMobile: Boolean
        get() {
            val contact = recipient ?: return false
            return mayManageContacts && contact.wholesalerName != null && phone.isNotBlank() && phone.trim() != contact.phone.trim()
        }
}

/**
 * The Send list's choices (iOS `selectedMaterialIds`, `selectedContactIds`). [touched]: the person has changed a line's
 * tick; [whole]: the ticks were set on the server's list. From either on they are the person's: a line that comes later is
 * shown without a tick. Until then (the phone's own copy, which may miss lines) every line shown is ticked.
 */
data class SendListSelection(
    val lineIds: Set<String> = emptySet(), val contactIds: Set<String> = emptySet(), val touched: Boolean = false, val whole: Boolean = false,
)

/** The lines "Draft ready to send" ticks, as the Send list's page address carries them (no document id has a "/"); none is none, not every line. */
internal fun materialLinesArg(lineIds: List<String>): String = lineIds.joinToString("/")
internal fun materialLinesOf(arg: String): Set<String> = arg.split("/").filter(String::isNotEmpty).toSet()

/** Who sends: the organisation's name, the person's name (`displayName` as `parseUserDocument` reads it) and the zone. */
data class WhatsAppSender(val organisationName: String, val userName: String, val timeZone: String)

/** One "ONE-OFF EMAIL · not saved to wholesalers" row (iOS `MaterialsSendListSheet.OneOffRecipient`). */
data class OneOffRecipient(val id: String, val name: String, val email: String)

/** The Quote / Order buttons' request type; [script] is the rulebook's and the function's `requestType`. */
enum class MaterialRequestType(val script: String) {
    Quote("quote"), Order("order");

    /** "Quote sent" / "Order placed": the email went. */
    val sentTitle: Int get() = if (this == Quote) R.string.materials_email_quote_sent else R.string.materials_email_order_placed
}

/** A send that could not be recorded, as the app says it once its page has gone: under "Order placed" or "Quote sent", as web's pop-up, and the [job]'s name. */
internal fun notRecorded(type: MaterialRequestType, job: String?): LateReason = LateReason.Warning(type.sentTitle, job.orEmpty(), R.string.materials_email_not_recorded)

/**
 * iOS `MaterialRequiredDeliveryEditor`: the required delivery ([at], ISO-8601 UTC) and the rulebook's reading of it in the
 * organisation's zone: [dayKey] (`dayKeyInOrganizationZone`), [minutes] (`clockMinutesFromDeliveryInstant`), the picker
 * buttons' [dayText] (`englishDayKeyText`, `dayShortMonthYear`) and [timeText] (`formatClockMinutes`), and the line
 * under them, [label] (`formatMaterialDeliveryRequired`). Null fields are not answered yet. [failed]: the rulebook gave no
 * answer for the last change or reading: "Couldn't load the rules — try again", and the delivery stays [at].
 */
data class DeliveryUi(
    val at: String? = null,
    val dayKey: String? = null,
    val minutes: Int? = null,
    val dayText: String? = null,
    val timeText: String? = null,
    val label: String? = null,
    val failed: Boolean = false,
) {
    /** Every reading answered: the editor shows the pickers and the line. */
    val ready: Boolean get() = at != null && dayKey != null && minutes != null && dayText != null && timeText != null && label != null
}

/** iOS's "Multiple wholesalers" alert: `MATERIAL_ORDER_ONE_WHOLESALER_TITLE` and `materialOrderWholesalerCheck`'s message. */
data class OneWholesalerAlert(val title: String, val message: String)

/** One line of the "Review materials" sheet (iOS `materialRow`): the line reader's name, `quantityText` and what its status is called (`MATERIAL_STATUS_LABELS`). */
data class ReviewLine(val id: String, val name: String, val quantity: String, val statusLabel: String)

/**
 * iOS `MaterialsResendIncludeExcludeSheet` ("Review materials"): the lines `partitionMaterialsForResend` put in each
 * section, `resendHeadline` / `resendSubheadline` and `MATERIAL_RESEND_REVIEW_COPY`. [excluded]: the previously sent
 * lines the red × left out. New lines always go.
 */
data class ResendReviewUi(
    val type: MaterialRequestType,
    val headline: String,
    val subheadline: String,
    val copy: ResendReviewCopy,
    val alreadyQuoted: List<ReviewLine>,
    val alreadyOrdered: List<ReviewLine>,
    val fresh: List<ReviewLine>,
    val excluded: Set<String> = emptySet(),
) {
    /** iOS `selectedMaterialIds`: the previously sent lines not left out, then the new ones. Continue needs one. */
    val chosen: List<String>
        get() = (alreadyQuoted + alreadyOrdered).map { it.id }.filterNot { it in excluded } + fresh.map { it.id }
}

/**
 * iOS `MaterialsSendConfirmationView` (sent; a queued send does not exist on Android: the email is online only).
 * [refused]: the addresses the email service refused, named on the page as web's `MaterialsSendListSheet` names them.
 * Not [recorded]: the server refused the record of it or a line's new status ([MaterialSendResult.Sent.recorded]).
 */
data class SendConfirmation(
    val type: MaterialRequestType, val itemCount: Int, val recipientCount: Int, val refused: List<String> = emptyList(), val recorded: Boolean = true,
)

/**
 * The Send list's email part (iOS `MaterialsSendListSheet`'s one-off rows, plain-text switch, Quote and Order).
 * [maySend]: `canSendMaterialOrders`, null until (or without) an answer; [offlineAllowed]: `offlineAvailability`.
 */
data class SendEmailUi(
    val added: List<OneOffRecipient> = emptyList(),
    /**
     * The one-off rows a send goes to: [added] with the typed one in, without pressing Add (iOS
     * `effectiveOneOffRecipients`, `materialOneOffRecipientsWith`); one with the address of an added row replaces it.
     */
    val oneOffs: List<OneOffRecipient> = added,
    val name: String = "",
    val email: String = "",
    val plainText: Boolean = false,
    /** The typed name and email when they may be sent to (`materialOneOffRecipient`): Add is on, and a send takes them without Add. */
    val pending: OneOffRecipient? = null,
    /** `MATERIAL_ONE_OFF_NEEDS_NAME_MESSAGE` when an email is typed without a name (`materialOneOffNeedsName`): not sent. */
    val needsName: String? = null,
    /** `materialOneOffRecipientsWith`'s words when the typed address is one too many: neither added nor sent. */
    val tooMany: String? = null,
    val maySend: Boolean? = null,
    val offlineAllowed: Boolean? = null,
    /** Why Quote and Order are off for this person (`MATERIAL_ORDER_SEND_REFUSED_MESSAGE`); null while they may send. */
    val refused: String? = null,
    /** Why they are off without a connection (`OFFLINE_ONLINE_ONLY_MESSAGE`); null when they work offline. */
    val onlineOnly: String? = null,
    /** Why they are off while nobody is chosen (`MATERIAL_ORDER_NO_RECIPIENT_MESSAGE`); the screen shows it only then. */
    val noRecipient: String? = null,
    /** The rulebook did not answer one of the above: "Couldn't load the rules — try again" (Try again asks again). */
    val rulesUnavailable: Boolean = false,
    val sending: Boolean = false,
    /** Which button is sending ("Sending…" on it); null while neither is. */
    val pressed: MaterialRequestType? = null,
    /** The job the last press was for, as the page calls it. */
    val job: String? = null,
    /** Why the last press did not send (iOS "Could not send" alert); the screen words it. */
    val error: MaterialSendResult? = null,
    val sent: SendConfirmation? = null,
    /** iOS "Multiple wholesalers": an Order to contacts of two wholesalers (`materialOrderWholesalerCheck`). */
    val oneWholesaler: OneWholesalerAlert? = null,
    /** iOS "Review materials": open while the person chooses which previously sent lines go again. */
    val review: ResendReviewUi? = null,
) {
    companion object {
        const val PENDING_ID = "pending"
    }
}

/**
 * The Send list's WhatsApp part (iOS `MaterialsSendListSheet.beginWhatsApp` / `whatsAppRecipients` and
 * `MaterialsWhatsAppSheet`): which lines and contacts are ticked, and the message for the chosen contact. The
 * message, number, link and refusal reason are the rulebook's (`materialWhatsAppRows`, whether a delivery goes in is
 * `materialOrderIncludesDeliveryRequired`); this class only keeps the choices and asks again when one changes. It
 * writes one thing: "Save mobile to this contact" ([saveMobile]), through the wholesaler editor's own save.
 *
 * The email part (iOS one-off rows, "Send Material List in Plain Text", Quote and Order, "Multiple wholesalers", "Review
 * materials") keeps the typed rows and the switch, asks the rulebook's checks in iOS's order and hands the press to
 * [MaterialEmailSending], which sends ([beginSend]).
 */
class MaterialSendListController(
    private val engine: RulebookEngine,
    private val scope: CoroutineScope,
    private val sender: WhatsAppSender,
    /** The email part (Quote / Order); null leaves it off (tests of the WhatsApp part). */
    private val emailSending: MaterialEmailSending? = null,
    private val session: Session? = null,
    /** The wholesaler editor's writes, for "Save mobile to this contact"; null leaves it off (tests). */
    private val wholesalers: WholesalerEditing? = null,
    private val newId: () -> String = { java.util.UUID.randomUUID().toString() },
    /** The only lines ticked when the list opens ("Draft ready to send": `materialDraftSend` `lineIds`); null: every line. */
    private val ticked: Set<String>? = null,
) {
    private val _selection = MutableStateFlow(SendListSelection())
    val selection: StateFlow<SendListSelection> = _selection

    private val _email = MutableStateFlow(SendEmailUi())
    /** The email part's state (iOS one-off rows, plain text, Quote / Order, "Could not send", the sent page). */
    val email: StateFlow<SendEmailUi> = _email

    init {
        loadEmailRules()
    }

    /** Asks the rulebook who may send, the one-off maximum and whether it works offline (again after Try again). */
    fun loadEmailRules() {
        val sending = emailSending ?: return
        val s = session ?: return
        scope.launch {
            val may = sending.maySend(s)
            val offline = sending.offlineAllowed()
            val refused = if (may == false) engine.materialOrderSendRefusedMessage() else null
            val onlineOnly = if (offline == false) engine.offlineOnlineOnlyMessage() else null
            val noRecipient = engine.materialOrderNoRecipientMessage()
            _email.update {
                it.copy(
                    maySend = may, offlineAllowed = offline, refused = refused, onlineOnly = onlineOnly, noRecipient = noRecipient,
                    rulesUnavailable = may == null || offline == null,
                )
            }
            readTyped()
        }
    }

    /**
     * The email is on its way. Nothing is typed or picked meanwhile: it goes as it was when Quote or Order was pressed, and the
     * list closes once it is sent.
     */
    private val held: Boolean get() = _email.value.sending

    fun setOneOffName(value: String) {
        if (held) return
        _email.update { it.copy(name = value) }
        readTyped()
    }

    fun setOneOffEmail(value: String) {
        if (held) return
        _email.update { it.copy(email = value) }
        readTyped()
    }

    /** The rulebook's reading of the typed name and email beside the added rows. */
    private data class Typed(val pending: OneOffRecipient?, val needsName: String?, val rows: List<OneOffRecipient>, val tooMany: String?)

    /**
     * `materialOneOffRecipient` / `materialOneOffNeedsName` for what is typed, then `materialOneOffRecipientsWith` with
     * the added rows (iOS `pendingOneOff`, `effectiveOneOffRecipients`). Null without an answer; nothing typed asks nothing.
     */
    private suspend fun typed(ui: SendEmailUi, id: String = SendEmailUi.PENDING_ID): Typed? {
        if (ui.name.isBlank() && ui.email.isBlank()) return Typed(null, null, ui.added, null)
        val read = engine.materialOneOffRecipient(ui.name, ui.email) ?: return null
        val needsName = if (read.needsName) engine.materialOneOffNeedsNameMessage() ?: return null else null
        val (name, email) = read.recipient ?: return Typed(null, needsName, ui.added, null)
        val pending = OneOffRecipient(id, name, email)
        val answer = engine.materialOneOffRecipientsWith(ui.added.map(::oneOffJson), oneOffJson(pending), savedContactEmails(), session?.email) ?: return null
        val rows = answer.rows.map { OneOffRecipient(it.text("id").orEmpty(), it.text("name").orEmpty(), it.text("email").orEmpty()) }
        return Typed(pending, needsName, rows, answer.message)
    }

    private fun oneOffJson(row: OneOffRecipient) =
        JsonObject(mapOf("id" to JsonPrimitive(row.id), "name" to JsonPrimitive(row.name), "email" to JsonPrimitive(row.email)))

    private var typing: Job? = null

    private fun readTyped() {
        typing?.cancel()
        typing = scope.launch {
            val ui = _email.value
            val read = typed(ui)
            _email.update { now ->
                when {
                    now.name != ui.name || now.email != ui.email || now.added != ui.added -> now
                    read == null -> now.copy(rulesUnavailable = true)
                    else -> now.copy(pending = read.pending, needsName = read.needsName, oneOffs = read.rows, tooMany = read.tooMany)
                }
            }
        }
    }

    /** Every saved wholesaler contact's email: such an address takes none of the three one-off places. */
    private fun savedContactEmails(): List<String> = latest?.wholesalers.orEmpty().flatMap { wholesaler ->
        (wholesaler["contacts"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.text("email") }
    }

    /** "Add": the typed row joins the list, in place of one with its address, and the fields clear; a fourth is refused in the rulebook's words. */
    fun addOneOff() {
        if (held) return
        val ui = _email.value
        scope.launch {
            val read = typed(ui, newId())
            _email.update { now ->
                when {
                    now.name != ui.name || now.email != ui.email || now.added != ui.added -> now
                    read == null -> now.copy(rulesUnavailable = true)
                    read.pending == null || read.tooMany != null -> now.copy(needsName = read.needsName, tooMany = read.tooMany)
                    else -> now.copy(added = read.rows, oneOffs = read.rows, name = "", email = "", pending = null, needsName = null, tooMany = null)
                }
            }
        }
    }

    fun removeOneOff(id: String) {
        if (held) return
        _email.update { ui -> ui.copy(added = ui.added.filterNot { it.id == id }, oneOffs = ui.oneOffs.filterNot { it.id == id }) }
        readTyped()
    }

    fun setPlainText(on: Boolean) = _email.update { if (it.sending) it else it.copy(plainText = on) }

    fun dismissSendError() = _email.update { it.copy(error = null) }

    /** iOS `recipientCount`: the ticked contacts and the one-off rows. */
    fun recipientCount(): Int = _selection.value.contactIds.size + _email.value.oneOffs.size

    fun dismissOneWholesaler() = _email.update { it.copy(oneWholesaler = null) }

    /** iOS `beginSend`'s steps once the rulebook answered; [pending] is the press the review sheet holds. */
    private var pending: MaterialSendInput? = null

    /**
     * Quote or Order (iOS `beginSend` → `queueSend` → `proceedSend`), in iOS's order: who may send, online only and the
     * recipient check ([MaterialEmailSending.check]); then one wholesaler per order (`materialOrderWholesalerCheck`, the
     * "Multiple wholesalers" alert); then the resend review (`partitionMaterialsForResend`: the "Review materials" sheet
     * when it says so, otherwise every ticked line goes straight away). The delivery, the email and the writes are
     * [MaterialEmailSending.send]'s. Any missing answer is "Couldn't load the rules — try again" and nothing is sent.
     */
    fun beginSend(type: MaterialRequestType, list: MaterialSendList, jobId: String, dayKey: String) {
        val sending = emailSending ?: return
        val s = session ?: return
        val ui = _email.value
        val lines = selectedLines(list)
        if (lines.isEmpty() || recipientCount() == 0 || ui.sending || ui.sent != null || ui.review != null) return
        val contactIds = _selection.value.contactIds
        val tickedWholesalers = list.wholesalers.filter { wholesaler ->
            (wholesaler["contacts"] as? JsonArray).orEmpty().any { (it as? JsonObject)?.text("id") in contactIds }
        }
        val contacts = list.wholesalers.flatMap { wholesaler ->
            (wholesaler["contacts"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
                .filter { it.text("id") in contactIds }
                .map { c -> MaterialSendRecipient(c.text("name").orEmpty(), c.text("email").orEmpty(), wholesaler.text("name")) }
        }
        val ticked = MaterialSendInput(
            requestType = type.script,
            jobId = jobId,
            jobNumber = list.jobNumber,
            siteName = list.siteName,
            siteAddress = list.siteAddress,
            dayKey = dayKey,
            lines = lines,
            recipients = contacts,
            savedContactEmails = savedContactEmails(),
            sendAsPlainText = ui.plainText,
            deliveryAt = deliveryAt(list),
        )
        _email.update { it.copy(sending = true, pressed = type, job = list.siteName.trim().ifEmpty { list.jobNumber }, error = null) }
        val picking = deliveryWork?.takeIf { it.isActive }
        scope.launch {
            // A day or time picked just before the press: the email waits for the rulebook's answer, and never carries the one before.
            picking?.join()
            if (picking != null && picking === pickedDelivery && _delivery.value.failed) return@launch stop(MaterialSendResult.RulesUnavailable)
            // A typed address goes too, without Add; one too many is said and nothing is sent (RULEBOOK §28).
            val typed = typed(ui) ?: return@launch stop(MaterialSendResult.RulesUnavailable)
            typed.tooMany?.let { return@launch stop(MaterialSendResult.Refused(it)) }
            val input = ticked.copy(recipients = ticked.recipients + typed.rows.map { MaterialSendRecipient(it.name, it.email, null) }, deliveryAt = deliveryAt(list))
            val refused = sending.check(s, input)
            if (refused != null) return@launch stop(refused)
            // The rulebook ignores blank ids, so a ticked wholesaler the reader gave no id cannot be counted: two of them
            // would pass as one. Nothing is guessed: no id is no answer.
            val wholesalerIds = tickedWholesalers.map { it.text("id")?.takeIf(String::isNotBlank) ?: return@launch stop(MaterialSendResult.RulesUnavailable) }
            val wholesalerCheck = engine.materialOrderWholesalerCheck(type.script, wholesalerIds)
                ?: return@launch stop(MaterialSendResult.RulesUnavailable)
            if (!wholesalerCheck.ok) {
                val title = engine.materialOrderOneWholesalerTitle() ?: return@launch stop(MaterialSendResult.RulesUnavailable)
                _email.update { it.copy(sending = false, oneWholesaler = OneWholesalerAlert(title, wholesalerCheck.message.orEmpty())) }
                return@launch
            }
            val partition = engine.partitionMaterialsForResend(
                lines.mapNotNull { line -> line.text("id")?.let { ResendLine(it, line.text("status")) } }, type.script,
            ) ?: return@launch stop(MaterialSendResult.RulesUnavailable)
            if (!partition.needsDialog) return@launch send(type, sending, s, input)
            val headline = engine.resendHeadline(partition.alreadyQuoted.size, partition.alreadyOrdered.size)
            val subheadline = engine.resendSubheadline(type.script)
            val copy = engine.materialResendReviewCopy()
            if (headline == null || subheadline == null || copy == null) return@launch stop(MaterialSendResult.RulesUnavailable)
            val byId = lines.associateBy { it.text("id") }
            fun rows(ids: List<String>) = ids.mapNotNull { id ->
                byId[id]?.let { ReviewLine(id, it.text("material").orEmpty(), it.text("quantityText").orEmpty(), list.statusLabels[it.text("status")].orEmpty()) }
            }
            pending = input
            _email.update {
                it.copy(
                    sending = false,
                    review = ResendReviewUi(type, headline, subheadline, copy, rows(partition.alreadyQuoted), rows(partition.alreadyOrdered), rows(partition.fresh)),
                )
            }
        }
    }

    /** The red × (or + to put it back) on a previously sent line of "Review materials". */
    fun toggleReviewLine(id: String) = _email.update { ui ->
        val review = ui.review ?: return@update ui
        ui.copy(review = review.copy(excluded = if (id in review.excluded) review.excluded - id else review.excluded + id))
    }

    /** "Cancel" on "Review materials": nothing is sent. */
    fun cancelReview() {
        pending = null
        _email.update { it.copy(review = null) }
    }

    /** "Continue" on "Review materials" (iOS `queueSend`): the chosen lines, in the list's order; nothing when none. */
    fun continueReview() {
        val sending = emailSending ?: return
        val s = session ?: return
        val review = _email.value.review ?: return
        val input = pending ?: return
        val chosen = review.chosen.toSet()
        if (chosen.isEmpty()) return
        pending = null
        _email.update { it.copy(review = null, sending = true, pressed = review.type, error = null) }
        scope.launch { send(review.type, sending, s, input.copy(lines = input.lines.filter { it.text("id") in chosen })) }
    }

    /**
     * Why the last press sent nothing, or may not have ([us.projectplanner.android.ui.nav.SaysWhatFailed]): the page's own words
     * under the job's name. A question nobody is left to answer sends nothing either. Before it a mobile not saved
     * ([mobileAlert]), after it one said under the message page's button, which the list can close over.
     */
    val failed: Flow<LateReason?> get() = combine(_email, _mobileAlert, _whatsApp, mobileHint) { ui, mobile, page, hinted ->
        mobile?.let(::mobileNotSaved) ?: notSent(ui) ?: hinted?.takeIf { page?.hint == it.first }?.let { mobileNotSaved(it.second) }
    }

    /**
     * What of [failed] waits for its OK ([us.projectplanner.android.ui.nav.SaysWhatFailed.unread]): a mobile not saved
     * ([mobileAlert]), then an email that did not go ("Could not send").
     */
    val unread: Flow<LateReason?> get() = combine(_email, _mobileAlert) { ui, mobile -> mobile?.let(::mobileNotSaved) ?: ui.error?.lateReason(ui.job) }

    private fun notSent(ui: SendEmailUi): LateReason? = when {
        ui.error != null -> ui.error.lateReason(ui.job)
        ui.oneWholesaler != null -> LateReason.Words(ui.oneWholesaler.message, ui.job)
        ui.review != null -> LateReason.Own(R.string.materials_email_review_left, ui.job)
        // It went, but not to everybody: only the closed page's confirmation would have named them.
        ui.sent?.refused?.isNotEmpty() == true -> LateReason.Own(R.string.materials_email_refused_late, ui.job, ui.sent.refused.joinToString(", "))
        ui.sent?.recorded == false -> notRecorded(ui.sent.type, ui.job)
        else -> null
    }

    private fun mobileNotSaved(alert: WholesalerAlert): LateReason =
        if (alert is WholesalerAlert.SaveFailed) LateReason.Words(alert.message, alert.firm) else LateReason.NoRules()

    /** [failed] was said over the app: the first of what it holds, in its order. */
    fun failedTold() {
        if (_mobileAlert.value != null) return dismissMobileAlert()
        if (notSent(_email.value) == null) return _whatsApp.update { it?.copy(hint = null) }
        dismissSendError()
        dismissOneWholesaler()
        cancelReview()
        // Two things to say of one send are said one after the other.
        _email.update { ui -> ui.copy(sent = ui.sent?.takeIf { !it.recorded && it.refused.isNotEmpty() }?.copy(refused = emptyList())) }
    }

    private fun stop(result: MaterialSendResult) = _email.update { it.copy(sending = false, error = result) }

    private suspend fun send(type: MaterialRequestType, sending: MaterialEmailSending, s: Session, input: MaterialSendInput) {
        val result = sending.send(s, input)
        Feedback.saved(FeedbackOutcomes.materialEmail(result))
        _email.update {
            if (result is MaterialSendResult.Sent) it.copy(sending = false, sent = SendConfirmation(type, result.itemCount, result.recipientCount, result.refused, result.recorded))
            else it.copy(sending = false, error = result)
        }
    }

    private val _whatsApp = MutableStateFlow<WhatsAppUi?>(null)
    /** Non-null while the WhatsApp message page is open. */
    val whatsApp: StateFlow<WhatsAppUi?> = _whatsApp

    private val _needsRecipient = MutableStateFlow(false)
    /** iOS's "Could not send" alert: Send via WhatsApp with no contact ticked. */
    val needsRecipient: StateFlow<Boolean> = _needsRecipient

    /** The list as last read ([listReady]). */
    private var latest: MaterialSendList? = null

    /** The list and the ticked lines the open page was started with (iOS passes them into the sheet). */
    private var opened: Pair<MaterialSendList, List<JsonObject>>? = null
    private var asking: Job? = null

    /**
     * Every line shown is ticked (iOS `.task`: `selectedMaterialIds = all` when the sheet opens), or only those of [ticked],
     * once: on the first list the server has answered ([MaterialSendList.linesRead]), and on the phone's own copy before it. After
     * that, or once the person changes a tick, no tick changes by itself: a line a colleague adds waits for the person's own.
     */
    fun listReady(list: MaterialSendList) {
        latest = list
        _selection.update { s ->
            if (s.touched || s.whole) s
            else s.copy(lineIds = list.lines.mapNotNull { it.text("id") }.filter { ticked == null || it in ticked }.toSet(), whole = list.linesRead)
        }
        if (_delivery.value.at == null) readDelivery(list.deliveryAt)
    }

    // MARK: - The required delivery (iOS `MaterialRequiredDeliveryEditor`)

    private val _delivery = MutableStateFlow(DeliveryUi())
    /** The required delivery editor's state; starts on the list's default (`defaultMaterialDeliveryRequiredAt`). */
    val delivery: StateFlow<DeliveryUi> = _delivery
    private var deliveryWork: Job? = null
    /** The last [deliveryWork] that is a day or time the person picked, not a reading of the delivery there is. */
    private var pickedDelivery: Job? = null

    /** The delivery a send uses (iOS `requiredDeliveryAt`): the editor's, else the list's default. */
    fun deliveryAt(list: MaterialSendList): String = _delivery.value.at ?: list.deliveryAt

    /** A day picked (iOS `dayBinding`): that day at the kept time, `materialDeliveryInstant(dayKey, minutes, zone)`. */
    fun setDeliveryDay(dayKey: String) {
        val minutes = _delivery.value.minutes ?: return
        moveDelivery { engine.materialDeliveryInstant(dayKey, minutes, sender.timeZone) }
    }

    /** A time picked (iOS `timeBinding`): the kept day at that time of day, `materialDeliveryInstant(dayKey, minutes, zone)`. */
    fun setDeliveryTime(minutes: Int) {
        val dayKey = _delivery.value.dayKey ?: return
        moveDelivery { engine.materialDeliveryInstant(dayKey, minutes, sender.timeZone) }
    }

    /** "Try again" under the editor: reads the kept delivery again. */
    fun retryDelivery() {
        if (held) return
        readDelivery(_delivery.value.at ?: return)
    }

    private fun moveDelivery(next: suspend () -> String?) {
        if (held) return
        deliveryWork?.cancel()
        deliveryWork = scope.launch {
            val at = next()
            if (at == null) _delivery.update { it.copy(failed = true) } else read(at)
        }
        pickedDelivery = deliveryWork
    }

    private fun readDelivery(at: String) {
        deliveryWork?.cancel()
        deliveryWork = scope.launch { read(at) }
    }

    /** The rulebook's reading of [at]; the delivery becomes [at] only once every reading answered (iOS keeps the old one). */
    private suspend fun read(at: String) {
        val zone = sender.timeZone
        val dayKey = engine.dayKeyInOrganizationZone(at, zone)
        val minutes = engine.clockMinutesFromDeliveryInstant(at, zone)
        val dayText = dayKey?.let { engine.englishDayKeyText(it, DELIVERY_DAY_STYLE) }?.takeIf { it.isNotEmpty() }
        val timeText = minutes?.let { engine.formatClockMinutes(it) }
        val label = engine.formatMaterialDeliveryRequired(at, zone)
        val read = DeliveryUi(at, dayKey, minutes, dayText, timeText, label)
        _delivery.update { current ->
            when {
                read.ready -> read
                // The first reading of the default: keep it as the delivery (a send still uses it), with the failure.
                current.at == null -> read.copy(failed = true)
                else -> current.copy(failed = true)
            }
        }
    }

    fun toggleLine(id: String) = _selection.update { s -> if (held) s else s.copy(lineIds = if (id in s.lineIds) s.lineIds - id else s.lineIds + id, touched = true) }

    fun toggleContact(id: String) = _selection.update { s -> if (held) s else s.copy(contactIds = if (id in s.contactIds) s.contactIds - id else s.contactIds + id) }

    /** The ticked lines in the list's order (iOS `materials.filter { selectedMaterialIds.contains($0.id) }`). */
    fun selectedLines(list: MaterialSendList): List<JsonObject> = list.lines.filter { it.text("id") in _selection.value.lineIds }

    /**
     * The ticked wholesaler contacts, wholesaler by wholesaler in the list's order, then the one-off rows with no mobile
     * (iOS `whatsAppRecipients`, web `buildRecipientSnapshots`).
     */
    fun recipients(list: MaterialSendList): List<MaterialWhatsAppRecipient> {
        val ticked = _selection.value.contactIds
        val contacts = list.wholesalers.flatMap { wholesaler ->
            (wholesaler["contacts"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
                .filter { it.text("id") in ticked }
                .map { c -> MaterialWhatsAppRecipient(c.text("id").orEmpty(), c.text("name").orEmpty(), wholesaler.text("name"), c.text("phone").orEmpty()) }
        }
        return contacts + _email.value.oneOffs.map { MaterialWhatsAppRecipient(it.id, it.name, null, "") }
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
        askWhoMayManageContacts()
    }

    // MARK: - "Save mobile to this contact" (iOS `MaterialsWhatsAppSheet.saveMobileToContact`)

    private val _mobileAlert = MutableStateFlow<WholesalerAlert?>(null)

    /** Why a mobile was not saved, when the message page that asked has closed or shows another contact by then. */
    val mobileAlert: StateFlow<WholesalerAlert?> = _mobileAlert

    /** The hint a mobile not saved left on the message page, and the same with the firm's name; over once the page has another hint. */
    private val mobileHint = MutableStateFlow<Pair<WhatsAppHint, WholesalerAlert>?>(null)

    fun dismissMobileAlert() {
        _mobileAlert.value = null
    }

    private fun askWhoMayManageContacts() {
        val editing = wholesalers ?: return
        val s = session ?: return
        scope.launch {
            val may = editing.mayManage(s) == true
            _whatsApp.update { it?.copy(mayManageContacts = may) }
        }
    }

    /**
     * Stores the typed mobile on the chosen contact: the wholesaler editor's save of the firm as last read with that one
     * phone changed (`wholesalerFields` → `wholesalerWriteFields`, only what changed), as iOS `saveWholesaler`. The firm as
     * last read is what the save is judged against, so only that phone is laid over what is stored. A server that is slow
     * to answer keeps "Saving…" until it does; Back meanwhile stops nothing, and a refusal is then said in [mobileAlert], or
     * over the app when the list has closed too ([failed]).
     */
    fun saveMobile() {
        val editing = wholesalers ?: return
        val s = session ?: return
        val ui = _whatsApp.value ?: return
        val contact = ui.recipient ?: return
        if (!ui.offersSaveMobile || ui.savingMobile) return
        val firm = latest?.wholesalers.orEmpty().firstOrNull { wholesaler ->
            (wholesaler["contacts"] as? JsonArray).orEmpty().any { (it as? JsonObject)?.text("id") == contact.id }
        } ?: return
        val firmId = firm.text("id")?.takeIf(String::isNotBlank) ?: return
        val mobile = ui.phone.trim()
        val read = wholesalerInput(firm)
        val input = read.copy(contacts = read.contacts.map { if (it.id == contact.id) it.copy(phone = mobile) else it })
        _whatsApp.update { it?.copy(savingMobile = true, hint = null) }
        scope.launch {
            // Once started it goes on to its end, also when another company or a changed access takes the page.
            val result = withContext(NonCancellable) {
                val first = editing.save(s, WholesalerOpened(firmId, read), input)
                (first as? WholesalerSave.WaitingForServer)?.confirmation?.outcome() ?: first
            }
            Feedback.saved(FeedbackOutcomes.wholesaler(result))
            val hint = when (result) {
                WholesalerSave.Saved, WholesalerSave.NothingToSave, WholesalerSave.PendingSync, is WholesalerSave.WaitingForServer -> WhatsAppHint.MobileSaved
                is WholesalerSave.Failed -> WhatsAppHint.Reason(withContext(NonCancellable) { engine.failureWords(NotSaved.CONTACT_MOBILE, result) })
                is WholesalerSave.OnlineOnly -> WhatsAppHint.Reason(result.message)
                is WholesalerSave.Incomplete -> WhatsAppHint.Reason(result.message)
                WholesalerSave.RulesUnavailable -> WhatsAppHint.RulesUnavailable
            }
            val refused = when (hint) {
                is WhatsAppHint.Reason -> WholesalerAlert.SaveFailed(hint.text, contact.wholesalerName)
                WhatsAppHint.RulesUnavailable -> WholesalerAlert.RulesUnavailable(retry = null)
                else -> null
            }
            if (isActive && _whatsApp.value?.recipientId == contact.id) mobileHint.value = refused?.let { hint to it }
            else if (refused != null) _mobileAlert.value = refused
            _whatsApp.update { now ->
                val saved = hint == WhatsAppHint.MobileSaved
                now?.copy(
                    savingMobile = false,
                    recipients = if (saved) now.recipients.map { if (it.id == contact.id) it.copy(phone = mobile) else it } else now.recipients,
                    hint = if (now.recipientId == contact.id) hint else now.hint,
                )
            }
        }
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
            // Who signs the message (`personSignatureName`, P79 (a)): first name and surname, else the email.
            val signer = if (session == null) sender.userName else engine.personSignatureName(session.user)
            val rows = if (withDelivery == null || signer == null) null else {
                engine.materialWhatsAppRows(
                    MaterialWhatsAppInput(
                        requestType = ui.type.script,
                        organisationName = sender.organisationName,
                        requestingUserName = signer,
                        jobNumber = list.jobNumber,
                        projectName = list.siteName,
                        projectAddress = list.siteAddress,
                        deliveryAt = if (withDelivery) deliveryAt(list) else null,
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

/** The rulebook's day style on the delivery editor's day button ("11 Dec 2026", as iOS's compact date picker). */
private const val DELIVERY_DAY_STYLE = "dayShortMonthYear"

/** The words of the page's "Could not send" ([sendErrorText]) for the app's own late message, under [job]. */
private fun MaterialSendResult.lateReason(job: String?): LateReason? = when (this) {
    is MaterialSendResult.Refused -> LateReason.Words(message, job)
    is MaterialSendResult.OnlineOnly -> LateReason.Words(message, job)
    is MaterialSendResult.EmailRefused -> LateReason.Own(R.string.materials_email_not_sent, job, reason)
    // The page's words say that Send again is safe. That holds for the same email only, and the list opened anew starts with other ticks.
    is MaterialSendResult.Unconfirmed, MaterialSendResult.StillSending -> LateReason.Own(R.string.materials_email_unconfirmed_late, job)
    MaterialSendResult.NotSignedIn -> LateReason.Own(R.string.materials_email_not_signed_in, job)
    MaterialSendResult.NotConfigured -> LateReason.Own(R.string.materials_email_not_configured, job)
    MaterialSendResult.RulesUnavailable -> LateReason.NoRules(job)
    is MaterialSendResult.Sent -> null
}
