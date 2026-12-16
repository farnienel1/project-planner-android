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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.CheckBox
import androidx.compose.material.icons.rounded.CheckBoxOutlineBlank
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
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
import us.projectplanner.android.data.MaterialSendList
import us.projectplanner.android.data.MaterialSendListData
import us.projectplanner.android.data.ReadState
import us.projectplanner.android.data.Session
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.components.LoadingRow
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.components.RowDivider
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.theme.PPFamily
import javax.inject.Inject

// MARK: - Send list (WhatsApp part)

/** One line of "Materials in this send". */
data class SendListLineUi(val id: String, val name: String, val quantity: String, val status: String, val sentAt: String?)

/** iOS `MaterialsSendListSheet`'s project card and wholesalers, for the WhatsApp part. */
data class SendListUi(
    val jobNumber: String,
    val siteName: String,
    val siteAddress: String,
    val lines: List<SendListLineUi>,
    val wholesalers: List<WholesalerUi>,
)

internal fun sendListUi(list: MaterialSendList, timeZone: String): SendListUi = SendListUi(
    jobNumber = list.jobNumber,
    siteName = list.siteName,
    siteAddress = list.siteAddress,
    lines = list.lines.map { row ->
        SendListLineUi(
            id = row.text("id").orEmpty(),
            name = row.text("material").orEmpty(),
            quantity = row.text("quantityText").orEmpty(),
            status = row.text("status").orEmpty(),
            sentAt = MaterialsFormat.number(row, "lastSentAtMs")?.let { MaterialsFormat.moment(it, timeZone) }?.ifEmpty { null },
        )
    },
    wholesalers = list.wholesalers.map(::wholesaler),
)

/**
 * The Send list opened from a job's Materials day (iOS `AdminManagerMaterialsView` paper plane), read only: the day's
 * lines and the wholesaler contacts to tick, and "Send via WhatsApp". Quote and Order (emails) are slice 7b.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class MaterialSendListViewModel @Inject constructor() : ViewModel() {
    private val data = MutableStateFlow<Pair<MaterialSendListData, String>?>(null)
    private val _controller = MutableStateFlow<MaterialSendListController?>(null)
    val controller: StateFlow<MaterialSendListController?> = _controller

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

    fun open(session: Session, shared: SessionDataViewModel, jobId: String, dayKey: String) {
        if (data.value != null) return
        val name = session.user.text("displayName")?.trim().orEmpty()
        _controller.value = MaterialSendListController(shared.engine, viewModelScope, WhatsAppSender(session.organizationName, name, session.timeZone))
        data.value = MaterialSendListData(shared.engine, shared.organization(session), shared.listener, session, jobId, dayKey, viewModelScope) to session.timeZone
    }

    /** "Try again" on "Couldn't load the rules — try again". */
    fun retry() {
        data.value?.first?.retry()
    }

    fun beginWhatsApp() {
        val ready = list.value as? ReadState.Ready ?: return
        _controller.value?.beginWhatsApp(ready.value)
    }
}

@Composable
fun MaterialSendListScreen(session: Session, shared: SessionDataViewModel, viewModel: MaterialSendListViewModel, jobId: String, dayKey: String, onBack: () -> Unit) {
    LaunchedEffect(session, jobId, dayKey) { viewModel.open(session, shared, jobId, dayKey) }
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val controller by viewModel.controller.collectAsState()
    val c = controller ?: return
    // Each list the page shows ticks its lines until the person changes a tick (iOS ticks the lines on open).
    LaunchedEffect(c) { viewModel.list.collect { state -> (state as? ReadState.Ready)?.let { c.listReady(it.value) } } }
    val selection by c.selection.collectAsState()
    val needsRecipient by c.needsRecipient.collectAsState()
    val whatsApp by c.whatsApp.collectAsState()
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
        )
        return
    }
    MaterialSendListContent(
        ui, selection, needsRecipient,
        onBack = onBack,
        onRetry = viewModel::retry,
        onToggleLine = c::toggleLine,
        onToggleContact = c::toggleContact,
        onWhatsApp = viewModel::beginWhatsApp,
        onDismissNeedsRecipient = c::dismissNeedsRecipient,
    )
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

/** The Send list for one state, with no live data (tests). */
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
) {
    var linesOpen by rememberSaveable { mutableStateOf(false) }
    var expanded by rememberSaveable { mutableStateOf(setOf<String>()) }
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
            item {
                Text(
                    stringResource(R.string.materials_send_wholesalers, selection.contactIds.size),
                    style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = PPInk.Ink2,
                    modifier = Modifier.padding(start = 20.dp, end = 16.dp, top = 16.dp, bottom = 4.dp).testTag("materialsSendList.wholesalersTitle"),
                )
            }
            if (list.wholesalers.isNotEmpty()) item {
                PPCard(tag = "materialsSendList.wholesalers") {
                    list.wholesalers.forEachIndexed { index, w ->
                        val open = w.id in expanded
                        WholesalerGroup(w, open, selection.contactIds, onToggle = { expanded = if (open) expanded - w.id else expanded + w.id }, onToggleContact = onToggleContact)
                        if (index < list.wholesalers.lastIndex) RowDivider(0.dp)
                    }
                }
            }
            item {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    OutlinedButton(
                        onClick = onWhatsApp,
                        enabled = selection.lineIds.any { id -> list.lines.any { it.id == id } },
                        shape = CircleShape,
                        modifier = Modifier.fillMaxWidth().testTag("materialsSendList.whatsApp"),
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = null, tint = MaterialsTheme.Success, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.materials_send_whatsapp), color = MaterialsTheme.Success, fontWeight = FontWeight.SemiBold)
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        stringResource(R.string.materials_send_whatsapp_note),
                        fontSize = 11.sp, color = PPInk.Ink2, textAlign = TextAlign.Center,
                        modifier = Modifier.testTag("materialsSendList.whatsAppNote"),
                    )
                }
            }
        }
    }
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
}

@Composable
private fun ProjectCard(list: SendListUi, selection: SendListSelection, linesOpen: Boolean, onToggleOpen: () -> Unit, onToggleLine: (String) -> Unit) {
    PPCard(tag = "materialsSendList.project") {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(list.jobNumber, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = MaterialsTheme.Primary, modifier = Modifier.testTag("materialsSendList.jobNumber"))
                Spacer(Modifier.width(6.dp))
                Text(list.siteName, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = PPInk.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                val count = list.lines.count { it.id in selection.lineIds }
                Text(
                    stringResource(R.string.materials_send_items, count),
                    fontSize = 10.sp, fontWeight = FontWeight.Medium, color = MaterialsTheme.Success,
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
                                .clickable(role = Role.Checkbox) { onToggleLine(line.id) }.testTag("materialsSendList.line.${line.id}"),
                            verticalAlignment = Alignment.Top,
                        ) {
                            CheckMark(selected, "materialsSendList.line.${line.id}.check")
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                Text(line.name, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = if (selected) PPInk.Ink else PPInk.Ink2)
                                Text(line.quantity, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = MaterialsTheme.Primary)
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    StatusPill(line.status, "materialsSendList.line.${line.id}.status")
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
        Text(
            w.name.take(2).uppercase(), fontSize = 10.sp, fontWeight = FontWeight.Medium, color = Color.White, textAlign = TextAlign.Center,
            modifier = Modifier.size(30.dp).clip(RoundedCornerShape(9.dp)).background(PPFamily.Plan.gradient).padding(top = 8.dp),
        )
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
                stringResource(R.string.materials_send_group_selected, selectedHere), fontSize = 10.sp, fontWeight = FontWeight.Medium, color = MaterialsTheme.Primary,
                modifier = Modifier.padding(end = 6.dp).testTag("materialsSendList.wholesaler.${w.id}.selected"),
            )
        }
        Icon(if (open) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown, contentDescription = null, tint = PPInk.Ink3, modifier = Modifier.size(18.dp))
    }
    if (open) {
        w.contacts.forEach { contact ->
            val selected = contact.id in ticked
            Row(
                Modifier.fillMaxWidth().clickable(role = Role.Checkbox) { onToggleContact(contact.id) }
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
) {
    val ready = (ui.row as? WhatsAppRowState.Ready)?.row
    PPPage(plainBar = true, title = stringResource(R.string.materials_whatsapp_title), tag = "materialsWhatsApp", onBack = onBack, inlineTitle = true) {
        item { Spacer(Modifier.height(14.dp)) }
        item { TypeSwitch(ui.type, onType) }
        item { RecipientCard(ui, onRecipient, onPhone) }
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
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(PPInk.Card).padding(14.dp).testTag("materialsWhatsApp.message"),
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

/** iOS segmented "Order" / "Quote". */
@Composable
private fun TypeSwitch(type: WhatsAppType, onType: (WhatsAppType) -> Unit) {
    Row(
        Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth().clip(RoundedCornerShape(9.dp)).background(MaterialsTheme.Well).padding(2.dp)
            .testTag("materialsWhatsApp.type"),
    ) {
        listOf(WhatsAppType.Order to R.string.materials_whatsapp_order, WhatsAppType.Quote to R.string.materials_whatsapp_quote).forEach { (value, label) ->
            val selected = value == type
            Box(
                Modifier.weight(1f).clip(RoundedCornerShape(7.dp)).background(if (selected) PPInk.Card else Color.Transparent)
                    .clickable(role = Role.Tab) { onType(value) }.padding(vertical = 7.dp).testTag("materialsWhatsApp.type.${value.script}"),
                contentAlignment = Alignment.Center,
            ) {
                Text(stringResource(label), fontSize = 13.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal, color = PPInk.Ink)
            }
        }
    }
}

@Composable
private fun RecipientCard(ui: WhatsAppUi, onRecipient: (String) -> Unit, onPhone: (String) -> Unit) {
    PPCard(tag = "materialsWhatsApp.recipient") {
        Column(Modifier.padding(14.dp)) {
            val active = ui.recipient
            if (ui.recipients.size > 1) {
                var menu by rememberSaveable { mutableStateOf(false) }
                Box {
                    Row(
                        Modifier.fillMaxWidth().clickable(role = Role.Button) { menu = true }.padding(vertical = 4.dp).testTag("materialsWhatsApp.contact"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(stringResource(R.string.materials_whatsapp_contact), fontSize = 14.sp, color = PPInk.Ink, modifier = Modifier.weight(1f))
                        Text(active?.let { contactLabel(it.name, it.wholesalerName) }.orEmpty(), fontSize = 14.sp, color = MaterialsTheme.Primary, modifier = Modifier.testTag("materialsWhatsApp.contact.value"))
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
                modifier = Modifier.fillMaxWidth().testTag("materialsWhatsApp.mobile"),
            )
        }
    }
}

/** iOS picker row: "Sam · TEST-Supplies", or the name alone for a contact with no wholesaler. */
@Composable
private fun contactLabel(name: String, firm: String?): String =
    if (firm != null) stringResource(R.string.materials_whatsapp_contact_firm, name, firm) else name
