package us.projectplanner.android.ui.materials

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckBox
import androidx.compose.material.icons.rounded.CheckBoxOutlineBlank
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import us.projectplanner.android.ui.components.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import us.projectplanner.android.R
import us.projectplanner.android.data.MaterialEmailSending
import us.projectplanner.android.data.MaterialSendList
import us.projectplanner.android.data.MaterialSendListData
import us.projectplanner.android.data.MaterialSendResult
import us.projectplanner.android.data.ReadState
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.WholesalerEditor
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.applock.LocalAppLockCovering
import us.projectplanner.android.ui.components.DarkStatusBarIconsWhile
import us.projectplanner.android.ui.components.LettersTile
import us.projectplanner.android.ui.components.LoadingRow
import us.projectplanner.android.ui.components.IconTile
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPSegment
import us.projectplanner.android.ui.components.PPSegmentedControl
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.PPSwitch
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.components.RowDivider
import us.projectplanner.android.ui.components.spokenAsTicked
import us.projectplanner.android.ui.components.spokenHint
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.theme.PPFamily
import us.projectplanner.android.ui.theme.PPFont
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.ui.nav.SaysWhatFailed

// MARK: - Send list (WhatsApp part)

/** One line of "Materials in this send"; [statusLabel] is what [status] is called (`MATERIAL_STATUS_LABELS`). */
data class SendListLineUi(val id: String, val name: String, val quantity: String, val status: String, val statusLabel: String, val sentAt: String?)

/** iOS `MaterialsSendListSheet`'s project card and wholesalers, for the WhatsApp part. */
data class SendListUi(
    val jobNumber: String,
    val siteName: String,
    /** The address as the page shows it ([MaterialSendList.siteAddressShown]); what is sent has the stored one. */
    val siteAddress: String,
    val lines: List<SendListLineUi>,
    val wholesalers: List<WholesalerUi>,
    /** The rulebook's cut-off time ("16:00") for "Cut-off 16:00"; null shows no label (iOS `cutOffLabel`). */
    val cutOff: String? = null,
)

internal fun sendListUi(list: MaterialSendList, timeZone: String): SendListUi = SendListUi(
    jobNumber = list.jobNumber,
    siteName = list.siteName,
    siteAddress = list.siteAddressShown,
    lines = list.lines.map { row ->
        SendListLineUi(
            id = row.text("id").orEmpty(),
            name = row.text("material").orEmpty(),
            quantity = row.text("quantityText").orEmpty(),
            status = row.text("status").orEmpty(),
            statusLabel = list.statusLabels[row.text("status")].orEmpty(),
            sentAt = MaterialsFormat.number(row, "lastSentAtMs")?.let { MaterialsFormat.moment(it, timeZone) }?.ifEmpty { null },
        )
    },
    wholesalers = list.wholesalers.map(::wholesaler),
    cutOff = list.cutOff,
)

/**
 * The Send list opened from a job's Materials day (iOS `AdminManagerMaterialsView` paper plane): the day's lines and the
 * wholesaler contacts to tick, one-off email rows, Quote and Order (the `sendEmail` function's `material_request`,
 * through [MaterialEmailSending]) and "Send via WhatsApp".
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class MaterialSendListViewModel @Inject constructor(private val emailSending: MaterialEmailSending, private val wholesalers: WholesalerEditor) : ViewModel(), SaysWhatFailed {
    /** The phone's connection: Quote and Order are online only. */
    val online: StateFlow<Boolean> = emailSending.connection

    /** The job and Materials day the page was opened on (the send record's job and day). */
    private var target: Pair<String, String>? = null

    private val data = MutableStateFlow<Pair<MaterialSendListData, String>?>(null)
    private val _controller = MutableStateFlow<MaterialSendListController?>(null)
    val controller: StateFlow<MaterialSendListController?> = _controller

    /** Said over the app when it comes once this page has closed ([SaysWhatFailed]): the send goes on after Back. */
    override val failed: Flow<LateReason?> get() = _controller.flatMapLatest { it?.failed ?: flowOf(null) }
    override val unread: Flow<LateReason?> get() = _controller.flatMapLatest { it?.unread ?: flowOf(null) }

    override fun failedTold() {
        _controller.value?.failedTold()
    }

    /** The list as read (for the controller's actions and its ticks), and the page's state. */
    internal val list: StateFlow<ReadState<MaterialSendList>> = data
        .flatMapLatest { it?.first?.state ?: flowOf(ReadState.Loading) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ReadState.Loading)

    val ui: StateFlow<PageState<SendListUi>> = list
        .map { state ->
            when (state) {
                ReadState.Loading -> PageState.Loading
                ReadState.RulesUnavailable -> PageState.RulesUnavailable
                is ReadState.Ready -> PageState.Ready(sendListUi(state.value, data.value?.second.orEmpty()), offline = state.failedSources > 0)
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PageState.Loading)

    /** [ticked]: the only lines ticked at first; null: every line. */
    fun open(session: Session, shared: SessionDataViewModel, jobId: String, dayKey: String, kind: String? = null, ticked: Set<String>? = null) {
        if (data.value != null) return
        val name = session.user.text("displayName")?.trim().orEmpty()
        target = jobId to dayKey
        _controller.value = MaterialSendListController(
            shared.engine, viewModelScope, WhatsAppSender(session.organizationName, name, session.timeZone), emailSending, session, wholesalers, ticked = ticked,
        )
        data.value = MaterialSendListData(shared.engine, shared.organization(session), shared.listener, session, jobId, dayKey, viewModelScope, kind = kind) to session.timeZone
    }

    /** "Try again" on "Couldn't load the rules — try again". */
    fun retry() {
        data.value?.first?.retry()
    }

    /** Quote or Order (iOS `beginSend`). */
    fun beginSend(type: MaterialRequestType) {
        val ready = list.value as? ReadState.Ready ?: return
        val (jobId, dayKey) = target ?: return
        _controller.value?.beginSend(type, ready.value, jobId, dayKey)
    }

    fun beginWhatsApp() {
        val ready = list.value as? ReadState.Ready ?: return
        _controller.value?.beginWhatsApp(ready.value)
    }
}

@Composable
fun MaterialSendListScreen(session: Session, shared: SessionDataViewModel, viewModel: MaterialSendListViewModel, jobId: String, dayKey: String, onBack: () -> Unit, kind: String? = null, ticked: Set<String>? = null) {
    LaunchedEffect(session, jobId, dayKey) { viewModel.open(session, shared, jobId, dayKey, kind, ticked) }
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val controller by viewModel.controller.collectAsState()
    val c = controller ?: return
    // Ticks its lines (the drafts alone from "Draft ready to send") until the server's list is here or the person changes a tick.
    LaunchedEffect(c) { viewModel.list.collect { state -> (state as? ReadState.Ready)?.let { c.listReady(it.value) } } }
    val selection by c.selection.collectAsState()
    val needsRecipient by c.needsRecipient.collectAsState()
    val email by c.email.collectAsState()
    val delivery by c.delivery.collectAsState()
    val online by viewModel.online.collectAsStateWithLifecycle()
    val whatsApp by c.whatsApp.collectAsState()
    val mobileAlert by c.mobileAlert.collectAsState()
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val clipLabel = stringResource(R.string.materials_whatsapp_title)
    val open = whatsApp
    if (open != null) {
        BackHandler(onBack = c::closeWhatsApp)
        MaterialsWhatsAppContent(
            open,
            onBack = c::closeWhatsApp,
            onType = c::setType,
            onRecipient = c::selectRecipient,
            onPhone = c::setPhone,
            onRetry = c::retry,
            onCopy = { message ->
                scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(clipLabel, message))) }
                c.copied()
            },
            onOpen = { c.linkToOpen()?.let { link -> c.openResult(openWhatsAppLink(context, link)) } },
            onSaveMobile = c::saveMobile,
        )
    }
    PageUnderSheet(covered = open != null) {
        MaterialSendListContent(
            ui, selection, needsRecipient,
            onBack = onBack,
            onRetry = viewModel::retry,
            onToggleLine = c::toggleLine,
            onToggleContact = c::toggleContact,
            onWhatsApp = viewModel::beginWhatsApp,
            onDismissNeedsRecipient = c::dismissNeedsRecipient,
            email = email,
            actions = SendEmailActions(
                onName = c::setOneOffName,
                onEmail = c::setOneOffEmail,
                onAdd = c::addOneOff,
                onRemove = c::removeOneOff,
                onPlainText = c::setPlainText,
                onQuote = { viewModel.beginSend(MaterialRequestType.Quote) },
                onOrder = { viewModel.beginSend(MaterialRequestType.Order) },
                onDismissError = c::dismissSendError,
                onDone = onBack,
                onRetryRules = c::loadEmailRules,
                onDeliveryDay = c::setDeliveryDay,
                onDeliveryTime = c::setDeliveryTime,
                onRetryDelivery = c::retryDelivery,
                onDismissOneWholesaler = c::dismissOneWholesaler,
                onReviewToggle = c::toggleReviewLine,
                onReviewCancel = c::cancelReview,
                onReviewContinue = c::continueReview,
            ),
            online = online,
            delivery = delivery,
        )
    }
    mobileAlert?.let { WholesalerAlertDialog(it, onDismiss = c::dismissMobileAlert, onRetry = c::dismissMobileAlert) }
}

/**
 * Opens the rulebook's wa.me link (`materialWhatsAppRows`'s `url`, which names the contact's number and carries the
 * message) the way iOS `UIApplication.open` does: in WhatsApp when it is installed (WhatsApp, then WhatsApp Business),
 * otherwise whatever opens the link (a browser, which hands it to WhatsApp). False when nothing can open it. Plumbing only.
 */
internal fun openWhatsAppLink(context: Context, link: String): Boolean {
    val uri = Uri.parse(link)
    for (pkg in listOf("com.whatsapp", "com.whatsapp.w4b", null)) {
        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            if (pkg != null) setPackage(pkg)
            if (context !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(intent)
            return true
        } catch (e: ActivityNotFoundException) {
            // Not installed (or nothing opens links): try the next.
        }
    }
    return false
}

/** The Send list's email callbacks (tests pass the ones they press). */
internal data class SendEmailActions(
    val onName: (String) -> Unit = {},
    val onEmail: (String) -> Unit = {},
    val onAdd: () -> Unit = {},
    val onRemove: (String) -> Unit = {},
    val onPlainText: (Boolean) -> Unit = {},
    val onQuote: () -> Unit = {},
    val onOrder: () -> Unit = {},
    val onDismissError: () -> Unit = {},
    val onDone: () -> Unit = {},
    val onRetryRules: () -> Unit = {},
    /** The required delivery editor (shown only with Order): a day picked, a time picked (minutes after midnight), Try again. */
    val onDeliveryDay: (String) -> Unit = {},
    val onDeliveryTime: (Int) -> Unit = {},
    val onRetryDelivery: () -> Unit = {},
    /** "Multiple wholesalers" OK; "Review materials" red × / +, Cancel and Continue. */
    val onDismissOneWholesaler: () -> Unit = {},
    val onReviewToggle: (String) -> Unit = {},
    val onReviewCancel: () -> Unit = {},
    val onReviewContinue: () -> Unit = {},
)

/** The Send list for one state, with no live data (tests). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MaterialSendListContent(
    ui: PageState<SendListUi>,
    selection: SendListSelection,
    needsRecipient: Boolean,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onToggleLine: (String) -> Unit,
    onToggleContact: (String) -> Unit,
    onWhatsApp: () -> Unit,
    onDismissNeedsRecipient: () -> Unit,
    email: SendEmailUi = SendEmailUi(),
    actions: SendEmailActions = SendEmailActions(),
    online: Boolean = true,
    delivery: DeliveryUi = DeliveryUi(),
    /** The phone's keyboard is open (tests pass their own). */
    keyboardOpen: Boolean = WindowInsets.isImeVisible,
) {
    val sent = email.sent
    if (sent != null) {
        // iOS: the success state fills the sheet in place of the form, so it cannot be sent twice.
        BackHandler(onBack = actions.onDone)
        MaterialsSendConfirmationContent(sent, actions.onDone)
        return
    }
    var linesOpen by rememberSaveable { mutableStateOf(false) }
    var expanded by rememberSaveable { mutableStateOf(setOf<String>()) }
    var typing by remember { mutableStateOf(false) }
    BoxWithConstraints(Modifier.fillMaxSize().background(PPInk.Page)) {
        val footerMax = maxHeight * 0.55f
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f)) {
                PPPage(plainBar = true, title = stringResource(R.string.materials_send_list), tag = "materialsSendList", onBack = onBack, inlineTitle = true) {
                    if (ui is PageState.RulesUnavailable) item {
                        // As `stateItems`, with Try again: a missing answer (the default delivery) is asked again.
                        Column(Modifier.padding(24.dp)) {
                            Text(stringResource(R.string.engine_failed), modifier = Modifier.testTag("materialsSendList.rulesUnavailable"))
                            Spacer(Modifier.height(8.dp))
                            Button(onClick = onRetry, modifier = Modifier.testTag("materialsSendList.retry")) { Text(stringResource(R.string.try_again)) }
                        }
                    } else stateItems(ui, "materialsSendList") { list ->
                        item { Spacer(Modifier.height(12.dp)) }
                        item { ProjectCard(list, selection, linesOpen, onToggleOpen = { linesOpen = !linesOpen }, onToggleLine = onToggleLine) }
                        // iOS puts the required delivery under the project card, on every Send list (used on orders only).
                        item {
                            MaterialDeliveryEditor(delivery, onDay = actions.onDeliveryDay, onTime = actions.onDeliveryTime, onRetry = actions.onRetryDelivery)
                        }
                        item {
                            Text(
                                stringResource(R.string.materials_send_wholesalers, selection.contactIds.size),
                                style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = PPInk.Ink2,
                                modifier = Modifier.padding(start = 20.dp, end = 16.dp, top = 16.dp, bottom = 4.dp).testTag("materialsSendList.wholesalersTitle"),
                            )
                        }
                        if (list.wholesalers.isNotEmpty()) item {
                            PPCard(radius = 20.dp, tag = "materialsSendList.wholesalers") {
                                list.wholesalers.forEachIndexed { index, w ->
                                    val open = w.id in expanded
                                    WholesalerGroup(w, open, selection.contactIds, onToggle = { expanded = if (open) expanded - w.id else expanded + w.id }, onToggleContact = onToggleContact)
                                    if (index < list.wholesalers.lastIndex) RowDivider(0.dp)
                                }
                            }
                        }
                        item { OneOffSection(email, actions, onTyping = { typing = it }) }
                    }
                }
            }
            val list = (ui as? PageState.Ready)?.value
            // iOS: the bar steps aside while a one-off field is being typed in, so the keyboard and the field share the screen.
            // Closing Android's keyboard (Back) leaves the cursor in the field, so the keyboard is asked too: without it the
            // bar stayed away and nothing could be sent.
            if (list != null && !(typing && keyboardOpen)) {
                SendFooter(list, selection, email, actions, online, onWhatsApp, Modifier.heightIn(max = footerMax))
            }
        }
    }
    // The rest opens on an answer, so it waits for the app lock.
    if (LocalAppLockCovering.current) return
    if (needsRecipient) {
        AlertDialog(
            onDismissRequest = onDismissNeedsRecipient,
            title = { Text(stringResource(R.string.materials_send_could_not_send)) },
            text = { Text(stringResource(R.string.materials_send_need_recipient), modifier = Modifier.testTag("materialsSendList.needRecipient")) },
            confirmButton = {
                TextButton(onClick = onDismissNeedsRecipient, modifier = Modifier.testTag("materialsSendList.sendErrorOk")) {
                    Text(stringResource(R.string.materials_send_ok))
                }
            },
        )
    }
    email.oneWholesaler?.let { alert ->
        // iOS "Multiple wholesalers": the rulebook's title and message (`materialOrderWholesalerCheck`).
        AlertDialog(
            onDismissRequest = actions.onDismissOneWholesaler,
            title = { Text(alert.title, modifier = Modifier.testTag("materialsSendList.oneWholesalerTitle")) },
            text = { Text(alert.message, modifier = Modifier.testTag("materialsSendList.oneWholesaler")) },
            confirmButton = {
                TextButton(onClick = actions.onDismissOneWholesaler, modifier = Modifier.testTag("materialsSendList.ok")) {
                    Text(stringResource(R.string.materials_send_ok))
                }
            },
        )
    }
    email.review?.let { review ->
        ResendReviewSheet(review, onToggle = actions.onReviewToggle, onCancel = actions.onReviewCancel, onContinue = actions.onReviewContinue)
    }
    email.error?.let { error ->
        AlertDialog(
            onDismissRequest = actions.onDismissError,
            title = { Text(stringResource(R.string.materials_send_could_not_send)) },
            text = { Text(sendErrorText(error), modifier = Modifier.testTag("materialsSendList.sendError")) },
            confirmButton = {
                TextButton(onClick = actions.onDismissError, modifier = Modifier.testTag("materialsSendList.sendErrorOk")) {
                    Text(stringResource(R.string.materials_send_ok))
                }
            },
        )
    }
}

/** Why a press did not send, in iOS's words (`MaterialRequestEmailError`, `MaterialSendUnconfirmedError`) or the rulebook's. */
@Composable
internal fun sendErrorText(error: MaterialSendResult): String = when (error) {
    is MaterialSendResult.Refused -> error.message
    is MaterialSendResult.OnlineOnly -> error.message
    is MaterialSendResult.EmailRefused -> stringResource(R.string.materials_email_not_sent, error.reason)
    // Without the rulebook's words the app still says it may have gone: never "try again" alone, which could send it twice.
    is MaterialSendResult.Unconfirmed -> error.message ?: stringResource(R.string.materials_email_unconfirmed)
    MaterialSendResult.StillSending -> stringResource(R.string.materials_email_still_sending)
    MaterialSendResult.NotSignedIn -> stringResource(R.string.materials_email_not_signed_in)
    MaterialSendResult.NotConfigured -> stringResource(R.string.materials_email_not_configured)
    MaterialSendResult.RulesUnavailable -> stringResource(R.string.engine_failed)
    is MaterialSendResult.Sent -> ""
}

/** iOS `oneOffSection`: "ONE-OFF EMAIL · not saved to wholesalers", the added rows, the name and email fields, Add. */
@Composable
private fun OneOffSection(email: SendEmailUi, actions: SendEmailActions, onTyping: (Boolean) -> Unit) {
    val focus = LocalFocusManager.current
    var nameFocused by remember { mutableStateOf(false) }
    var emailFocused by remember { mutableStateOf(false) }
    LaunchedEffect(nameFocused, emailFocused) { onTyping(nameFocused || emailFocused) }
    Column(Modifier.fillMaxWidth().padding(top = 16.dp)) {
        Text(
            stringResource(R.string.materials_email_one_off_title),
            style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = PPInk.Ink2,
            modifier = Modifier.padding(start = 20.dp, end = 16.dp, bottom = 4.dp).testTag("materialsSendList.oneOffTitle"),
        )
        email.added.forEach { row ->
            PPCard(tag = "materialsSendList.oneOff.${row.id}", radius = 14.dp) {
                Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(row.name.ifEmpty { stringResource(R.string.materials_email_no_name) }, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = PPInk.Ink)
                        Text(row.email, fontSize = 11.sp, color = PPInk.Ink2)
                    }
                    val remove = stringResource(R.string.materials_email_remove, row.email)
                    Box(
                        Modifier.size(40.dp).clip(CircleShape).clickable(role = Role.Button) { actions.onRemove(row.id) }
                            .semantics { contentDescription = remove }.testTag("materialsSendList.oneOff.${row.id}.remove"),
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Rounded.Close, contentDescription = null, tint = PPInk.Ink2, modifier = Modifier.size(18.dp)) }
                }
            }
        }
        PPCard(tag = "materialsSendList.oneOffForm", radius = 14.dp) {
            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = email.name,
                    onValueChange = actions.onName,
                    enabled = !email.sending,
                    singleLine = true,
                    placeholder = { Text(stringResource(R.string.materials_email_name_hint)) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next, capitalization = KeyboardCapitalization.Sentences),
                    modifier = Modifier.fillMaxWidth().onFocusChanged { nameFocused = it.isFocused }.spokenHint(stringResource(R.string.materials_email_name_hint), email.name).testTag("materialsSendList.nameForEmailGreeting"),
                )
                OutlinedTextField(
                    value = email.email,
                    onValueChange = actions.onEmail,
                    enabled = !email.sending,
                    singleLine = true,
                    placeholder = { Text(stringResource(R.string.materials_email_email_hint)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Done, capitalization = KeyboardCapitalization.None),
                    keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
                    modifier = Modifier.fillMaxWidth().onFocusChanged { emailFocused = it.isFocused }.spokenHint(stringResource(R.string.materials_email_email_hint), email.email).testTag("materialsSendList.email"),
                )
                email.needsName?.let {
                    // An email without a name is not sent until it has one, in the rulebook's words.
                    Text(
                        it, fontSize = 11.sp, color = PPInk.AmberText,
                        modifier = Modifier.fillMaxWidth().testTag("materialsSendList.oneOffNeedsName"),
                    )
                }
                email.tooMany?.let {
                    Text(
                        it, fontSize = 11.sp, color = PPInk.Ink2,
                        modifier = Modifier.fillMaxWidth().testTag("materialsSendList.oneOffMax"),
                    )
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = actions.onAdd, enabled = email.pending != null && !email.sending, modifier = Modifier.testTag("materialsSendList.add")) {
                        Text(stringResource(R.string.materials_email_add))
                    }
                }
            }
        }
    }
}

/**
 * iOS `footerBar`: "Send Material List in Plain Text", "N items · N recipients" with the cut-off, Quote and Order (online
 * only, for people `canSendMaterialOrders` allows), and "Send via WhatsApp" with its note. Scrolls inside itself when the
 * phone's text is large, so the list above keeps room.
 */
@Composable
private fun SendFooter(
    list: SendListUi,
    selection: SendListSelection,
    email: SendEmailUi,
    actions: SendEmailActions,
    online: Boolean,
    onWhatsApp: () -> Unit,
    modifier: Modifier,
) {
    val items = list.lines.count { it.id in selection.lineIds }
    val recipients = selection.contactIds.size + email.oneOffs.size
    val mayPress = items > 0 && recipients > 0 && !email.sending && email.maySend == true && (email.offlineAllowed == true || online)
    Column(
        modifier.fillMaxWidth().background(PPInk.Card).navigationBarsPadding().verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp).testTag("materialsSendList.footer"),
        verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().toggleable(value = email.plainText, role = Role.Switch, onValueChange = actions.onPlainText)
                .testTag("materialsSendList.sendMaterialListInPlainText"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.materials_email_plain_text), fontSize = 13.sp, fontWeight = FontWeight.Medium, color = PPInk.Ink)
                Text(
                    stringResource(if (email.plainText) R.string.materials_email_plain_on else R.string.materials_email_plain_off),
                    fontSize = 11.sp, color = PPInk.Ink2, modifier = Modifier.testTag("materialsSendList.plainTextNote"),
                )
            }
            Spacer(Modifier.width(8.dp))
            PPSwitch(checked = email.plainText, onCheckedChange = null)
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.materials_email_counts, itemsText(items), recipientsText(recipients)), fontSize = 11.sp, color = PPInk.Ink2,
                modifier = Modifier.weight(1f).testTag("materialsSendList.counts"),
            )
            list.cutOff?.let {
                Text(
                    stringResource(R.string.materials_email_cut_off, it), fontSize = 11.sp, fontWeight = FontWeight.Medium, color = MaterialsTheme.PrimaryText,
                    modifier = Modifier.testTag("materialsSendList.cutOff"),
                )
            }
        }
        if (email.rulesUnavailable) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.engine_failed), fontSize = 12.sp, color = PPInk.Ink, modifier = Modifier.weight(1f).testTag("materialsSendList.emailRulesUnavailable"))
                TextButton(onClick = actions.onRetryRules, modifier = Modifier.testTag("materialsSendList.emailRetry")) { Text(stringResource(R.string.try_again)) }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = actions.onQuote,
                enabled = mayPress,
                shape = CircleShape,
                modifier = Modifier.weight(1f).testTag("materialsSendList.quote"),
            ) {
                Icon(Icons.Rounded.Description, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                SendLabel(R.string.materials_email_quote, email, MaterialRequestType.Quote)
            }
            Button(
                onClick = actions.onOrder,
                enabled = mayPress,
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(containerColor = PPInk.GreenFill, contentColor = Color.White),
                modifier = Modifier.weight(1f).testTag("materialsSendList.order"),
            ) {
                Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                SendLabel(R.string.materials_email_order, email, MaterialRequestType.Order)
            }
        }
        // Why neither can be pressed, in the rulebook's words (the iPhone only greys them).
        (email.refused ?: email.onlineOnly.takeIf { !online } ?: email.noRecipient.takeIf { recipients == 0 })?.let {
            Text(it, fontSize = 12.sp, color = PPInk.Ink2, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().testTag("materialsSendList.emailHeld"))
        }
        OutlinedButton(
            onClick = onWhatsApp,
            enabled = items > 0 && !email.sending,
            shape = CircleShape,
            modifier = Modifier.fillMaxWidth().testTag("materialsSendList.whatsApp"),
        ) {
            Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = null, tint = MaterialsTheme.Success, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.materials_send_whatsapp), color = MaterialsTheme.SuccessText, fontWeight = FontWeight.SemiBold)
        }
        Text(
            stringResource(R.string.materials_send_whatsapp_note),
            fontSize = 11.sp, color = PPInk.Ink2, textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().testTag("materialsSendList.whatsAppNote"),
        )
    }
}

/** [label], or "Sending…" on the button that was pressed until its answer is there: a try can take a minute. */
@Composable
private fun SendLabel(label: Int, email: SendEmailUi, type: MaterialRequestType) = Text(
    stringResource(if (email.sending && email.pressed == type) R.string.materials_email_sending else label), fontWeight = FontWeight.SemiBold,
)

@Composable
private fun itemsText(count: Int) =
    if (count == 1) stringResource(R.string.materials_email_items_one) else stringResource(R.string.materials_email_items_many, count)

@Composable
private fun recipientsText(count: Int) =
    if (count == 1) stringResource(R.string.materials_email_recipients_one) else stringResource(R.string.materials_email_recipients_many, count)

/** iOS `MaterialsSendConfirmationView` for a send that went ("Quote sent" / "Order placed", "Sent to … · …", Done). */
@Composable
internal fun MaterialsSendConfirmationContent(sent: SendConfirmation, onDone: () -> Unit) {
    val recipients = recipientsText(sent.recipientCount)
    val items = itemsText(sent.itemCount)
    DarkStatusBarIconsWhile(true)
    Column(
        Modifier.fillMaxSize().background(PPInk.Page).statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState())
            .padding(24.dp).testTag("materialsSendConfirmation.page"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Spacer(Modifier.height(48.dp))
        IconTile(Icons.Rounded.Check, PPFamily.Sites, size = 58.dp, lifted = true)
        Spacer(Modifier.height(16.dp))
        Text(
            stringResource(sent.type.sentTitle),
            style = MaterialTheme.typography.headlineSmall, fontFamily = PPFont.Rounded, fontWeight = FontWeight.Bold, color = PPInk.Ink,
            textAlign = TextAlign.Center, modifier = Modifier.testTag("materialsSendConfirmation.headline"),
        )
        Spacer(Modifier.height(16.dp))
        Text(
            stringResource(R.string.materials_email_sent_detail, recipients, items),
            style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, textAlign = TextAlign.Center,
            modifier = Modifier.testTag("materialsSendConfirmation.detail"),
        )
        // Web's words (owner decision 3 Nov): "Not sent to …: …". The email function gives no reason, so web's own is shown.
        if (sent.refused.isNotEmpty()) {
            SentButText(
                stringResource(R.string.materials_email_refused, sent.refused.joinToString(", "), stringResource(R.string.materials_email_refused_reason)),
                "materialsSendConfirmation.refused",
            )
        }
        if (!sent.recorded) SentButText(stringResource(R.string.materials_email_not_recorded), "materialsSendConfirmation.notRecorded")
        Spacer(Modifier.height(28.dp))
        Button(
            onClick = onDone,
            shape = CircleShape,
            colors = ButtonDefaults.buttonColors(containerColor = PPInk.GreenFill, contentColor = Color.White),
            modifier = Modifier.testTag("materialsSendConfirmation.done"),
        ) { Text(stringResource(R.string.materials_email_done)) }
    }
}

/** What did not go with a send that went, under "Sent to …". */
@Composable
private fun SentButText(text: String, tag: String) {
    Spacer(Modifier.height(12.dp))
    Text(
        text, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.RedText, textAlign = TextAlign.Center,
        modifier = Modifier.testTag(tag),
    )
}

@Composable
private fun ProjectCard(list: SendListUi, selection: SendListSelection, linesOpen: Boolean, onToggleOpen: () -> Unit, onToggleLine: (String) -> Unit) {
    PPCard(radius = 20.dp, tag = "materialsSendList.project") {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(list.jobNumber, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = MaterialsTheme.PrimaryText, modifier = Modifier.testTag("materialsSendList.jobNumber"))
                Spacer(Modifier.width(6.dp))
                Text(list.siteName, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = PPInk.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                val count = list.lines.count { it.id in selection.lineIds }
                Text(
                    pluralStringResource(R.plurals.materials_send_items, count, count),
                    fontSize = 10.sp, fontWeight = FontWeight.Medium, color = MaterialsTheme.SuccessText,
                    modifier = Modifier.clip(CircleShape).background(PPInk.GreenTint).padding(horizontal = 7.dp, vertical = 2.dp).testTag("materialsSendList.count"),
                )
            }
            if (list.siteAddress.isNotBlank()) {
                Text(list.siteAddress, fontSize = 10.sp, color = PPInk.Ink2, modifier = Modifier.testTag("materialsSendList.address"))
            }
            if (list.lines.isNotEmpty()) {
                Row(
                    Modifier.fillMaxWidth().padding(top = 6.dp).clickable(role = Role.Button, onClick = onToggleOpen).testTag("materialsSendList.materialsInThisSend"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(R.string.materials_send_in_this_send), fontSize = 10.sp, fontWeight = FontWeight.Medium, color = PPInk.Ink2, modifier = Modifier.weight(1f))
                    Icon(if (linesOpen) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown, contentDescription = null, tint = PPInk.Ink3, modifier = Modifier.size(16.dp))
                }
            }
            if (linesOpen) {
                Column(
                    Modifier.fillMaxWidth().padding(top = 6.dp).clip(RoundedCornerShape(10.dp)).background(MaterialsTheme.Well).padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    list.lines.forEach { line ->
                        val selected = line.id in selection.lineIds
                        Row(
                            Modifier.fillMaxWidth().alpha(if (selected) 1f else 0.6f)
                                .spokenAsTicked(selected).clickable(role = Role.Checkbox) { onToggleLine(line.id) }.testTag("materialsSendList.line.${line.id}"),
                            verticalAlignment = Alignment.Top,
                        ) {
                            CheckMark(selected, "materialsSendList.line.${line.id}.check")
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                Text(line.name, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = if (selected) PPInk.Ink else PPInk.Ink2)
                                Text(line.quantity, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = MaterialsTheme.PrimaryText)
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    StatusPill(line.status, line.statusLabel, "materialsSendList.line.${line.id}.status")
                                    line.sentAt?.let {
                                        Spacer(Modifier.width(6.dp))
                                        Text(it, fontSize = 10.sp, color = PPInk.Ink2)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CheckMark(selected: Boolean, tag: String) {
    Icon(
        if (selected) Icons.Rounded.CheckBox else Icons.Rounded.CheckBoxOutlineBlank,
        contentDescription = null,
        tint = if (selected) MaterialsTheme.Primary else PPInk.Ink3,
        modifier = Modifier.size(20.dp).testTag(tag),
    )
}

@Composable
private fun WholesalerGroup(w: WholesalerUi, open: Boolean, ticked: Set<String>, onToggle: () -> Unit, onToggleContact: (String) -> Unit) {
    val selectedHere = w.contacts.count { it.id in ticked }
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onToggle).padding(horizontal = 12.dp, vertical = 11.dp).testTag("materialsSendList.wholesaler.${w.id}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LettersTile(w.name.take(2).uppercase(), 30.dp, 10.dp, RoundedCornerShape(9.dp), PPFamily.Plan.gradient, weight = FontWeight.Medium)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(w.name, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = PPInk.Ink)
            Text(
                if (w.contacts.size == 1) stringResource(R.string.wholesalers_contacts_one) else stringResource(R.string.wholesalers_contacts_many, w.contacts.size),
                fontSize = 10.sp, color = PPInk.Ink2,
            )
        }
        if (selectedHere > 0) {
            Text(
                stringResource(R.string.materials_send_group_selected, selectedHere), fontSize = 10.sp, fontWeight = FontWeight.Medium, color = MaterialsTheme.PrimaryText,
                modifier = Modifier.padding(end = 6.dp).testTag("materialsSendList.wholesaler.${w.id}.selected"),
            )
        }
        Icon(if (open) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown, contentDescription = null, tint = PPInk.Ink3, modifier = Modifier.size(18.dp))
    }
    if (open) {
        w.contacts.forEach { contact ->
            val selected = contact.id in ticked
            Row(
                Modifier.fillMaxWidth().spokenAsTicked(selected).clickable(role = Role.Checkbox) { onToggleContact(contact.id) }
                    .padding(start = 56.dp, end = 12.dp, top = 9.dp, bottom = 9.dp).testTag("materialsSendList.contact.${contact.id}"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(contact.name, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = PPInk.Ink)
                    Text(contact.email, fontSize = 10.sp, color = PPInk.Ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                CheckMark(selected, "materialsSendList.contact.${contact.id}.check")
            }
        }
    }
}

// MARK: - WhatsApp message (iOS MaterialsWhatsAppSheet)

/** The WhatsApp message page for one state (tests). Every sentence of the message is the rulebook's. */
@Composable
internal fun MaterialsWhatsAppContent(
    ui: WhatsAppUi,
    onBack: () -> Unit,
    onType: (WhatsAppType) -> Unit,
    onRecipient: (String) -> Unit,
    onPhone: (String) -> Unit,
    onRetry: () -> Unit,
    onCopy: (String) -> Unit,
    onOpen: () -> Unit,
    onSaveMobile: () -> Unit = {},
) {
    val ready = (ui.row as? WhatsAppRowState.Ready)?.row
    PPPage(plainBar = true, title = stringResource(R.string.materials_whatsapp_title), tag = "materialsWhatsApp", onBack = onBack, inlineTitle = true) {
        item { Spacer(Modifier.height(14.dp)) }
        item { TypeSwitch(ui.type, onType) }
        item { RecipientCard(ui, onRecipient, onPhone, onSaveMobile) }
        item {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                when (val row = ui.row) {
                    WhatsAppRowState.Loading -> LoadingRow("materialsWhatsApp")
                    WhatsAppRowState.NoAnswer -> {
                        Text(stringResource(R.string.engine_failed), color = PPInk.Ink, modifier = Modifier.testTag("materialsWhatsApp.rulesUnavailable"))
                        Spacer(Modifier.height(8.dp))
                        Button(onClick = onRetry, modifier = Modifier.testTag("materialsWhatsApp.retry")) { Text(stringResource(R.string.try_again)) }
                    }
                    is WhatsAppRowState.Ready -> {
                        val reason = row.row.reason
                        val digits = row.row.digits
                        if (!row.row.ok && reason != null) {
                            Text(reason, fontSize = 12.sp, color = PPInk.RedText, modifier = Modifier.testTag("materialsWhatsApp.reason"))
                        } else if (digits != null) {
                            Text(stringResource(R.string.materials_whatsapp_opens_chat, digits), fontSize = 11.sp, color = PPInk.Ink2, modifier = Modifier.testTag("materialsWhatsApp.number"))
                        }
                        Spacer(Modifier.height(8.dp))
                        SelectionContainer {
                            Text(
                                row.row.message, fontSize = 13.sp, fontFamily = FontFamily.Monospace, color = PPInk.Ink,
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(PPInk.Card).padding(14.dp).testTag("materialsWhatsApp.message"),
                            )
                        }
                    }
                }
            }
        }
        ui.hint?.let { hint ->
            item {
                Text(
                    when (hint) {
                        WhatsAppHint.Copied -> stringResource(R.string.materials_whatsapp_copied)
                        WhatsAppHint.Opened -> stringResource(R.string.materials_whatsapp_opened)
                        WhatsAppHint.OpenFailed -> stringResource(R.string.materials_whatsapp_open_failed)
                        is WhatsAppHint.Reason -> hint.text
                        WhatsAppHint.MobileSaved -> stringResource(R.string.materials_whatsapp_mobile_saved)
                        WhatsAppHint.RulesUnavailable -> stringResource(R.string.engine_failed)
                    },
                    fontSize = 12.sp, color = PPInk.Ink2,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp).testTag("materialsWhatsApp.hint"),
                )
            }
        }
        item {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { ready?.let { onCopy(it.message) } },
                    enabled = ready != null,
                    shape = CircleShape,
                    modifier = Modifier.weight(1f).testTag("materialsWhatsApp.copy"),
                ) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.materials_whatsapp_copy))
                }
                Button(
                    onClick = onOpen,
                    enabled = ready?.ok == true,
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = PPInk.GreenFill, contentColor = Color.White),
                    modifier = Modifier.weight(1f).testTag("materialsWhatsApp.open"),
                ) {
                    Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.materials_whatsapp_open))
                }
            }
        }
    }
}

/** iOS segmented "Order" / "Quote": the shared iPhone segmented control ([PPSegmentedControl]). */
@Composable
private fun TypeSwitch(type: WhatsAppType, onType: (WhatsAppType) -> Unit) {
    val choices = listOf(WhatsAppType.Order to R.string.materials_whatsapp_order, WhatsAppType.Quote to R.string.materials_whatsapp_quote)
    PPSegmentedControl(
        segments = choices.map { (value, _) -> PPSegment("materialsWhatsApp.type.${value.script}") },
        selectedIndex = choices.indexOfFirst { it.first == type },
        onSelect = { i -> onType(choices[i].first) },
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth().testTag("materialsWhatsApp.type"),
    ) { i, selected ->
        Text(stringResource(choices[i].second), fontSize = 13.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal, color = PPInk.Ink)
    }
}

@Composable
private fun RecipientCard(ui: WhatsAppUi, onRecipient: (String) -> Unit, onPhone: (String) -> Unit, onSaveMobile: () -> Unit) {
    PPCard(radius = 20.dp, tag = "materialsWhatsApp.recipient") {
        Column(Modifier.padding(14.dp)) {
            val active = ui.recipient
            if (ui.recipients.size > 1) {
                var menu by rememberSaveable { mutableStateOf(false) }
                Box {
                    Row(
                        Modifier.fillMaxWidth().clickable(role = Role.Button) { menu = true }.padding(vertical = 4.dp).testTag("materialsWhatsApp.contact"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(stringResource(R.string.materials_whatsapp_contact), fontSize = 14.sp, color = PPInk.Ink)
                        // The room that is left: a long name goes on to a second line and leaves "Contact" and the arrow whole.
                        Text(
                            active?.let { contactLabel(it.name, it.wholesalerName) }.orEmpty(), fontSize = 14.sp, color = MaterialsTheme.PrimaryText, textAlign = TextAlign.End,
                            modifier = Modifier.weight(1f).padding(start = 8.dp).testTag("materialsWhatsApp.contact.value"),
                        )
                        Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = null, tint = MaterialsTheme.Primary, modifier = Modifier.size(18.dp))
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        ui.recipients.forEach { r ->
                            DropdownMenuItem(
                                text = { Text(contactLabel(r.name, r.wholesalerName)) },
                                onClick = { menu = false; onRecipient(r.id) },
                                modifier = Modifier.testTag("materialsWhatsApp.contact.${r.id}"),
                            )
                        }
                    }
                }
            } else if (active != null) {
                Text(active.name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, modifier = Modifier.testTag("materialsWhatsApp.name"))
                active.wholesalerName?.takeIf { it.isNotEmpty() }?.let {
                    Text(it, fontSize = 12.sp, color = PPInk.Ink2, modifier = Modifier.testTag("materialsWhatsApp.firm"))
                }
            }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = ui.phone,
                onValueChange = onPhone,
                singleLine = true,
                placeholder = { Text(stringResource(R.string.materials_whatsapp_mobile)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                modifier = Modifier.fillMaxWidth().spokenHint(stringResource(R.string.materials_whatsapp_mobile), ui.phone).testTag("materialsWhatsApp.mobile"),
            )
            if (ui.offersSaveMobile) {
                TextButton(onClick = onSaveMobile, enabled = !ui.savingMobile, modifier = Modifier.testTag("materialsWhatsApp.saveMobile")) {
                    Text(stringResource(if (ui.savingMobile) R.string.materials_whatsapp_saving_mobile else R.string.materials_whatsapp_save_mobile), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

/** iOS picker row: "Sam · TEST-Supplies", or the name alone for a contact with no wholesaler. */
@Composable
private fun contactLabel(name: String, firm: String?): String =
    if (firm != null) stringResource(R.string.materials_whatsapp_contact_firm, name, firm) else name
