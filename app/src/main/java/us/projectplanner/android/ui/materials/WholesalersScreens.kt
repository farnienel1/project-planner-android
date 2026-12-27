package us.projectplanner.android.ui.materials

import android.content.ClipData
import android.content.ClipDescription
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PersistableBundle
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Apartment
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.Inventory
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.text.style.TextOverflow
import us.projectplanner.android.R
import us.projectplanner.android.data.Session
import us.projectplanner.android.ui.clients.ClosesWhenLocked
import us.projectplanner.android.ui.components.EmptyCard
import us.projectplanner.android.ui.components.GroupTitle
import us.projectplanner.android.ui.components.IconTile
import us.projectplanner.android.ui.components.LettersTile
import us.projectplanner.android.ui.components.MenuRow
import us.projectplanner.android.ui.components.NavyEyebrow
import us.projectplanner.android.ui.components.NavyPageTitle
import us.projectplanner.android.ui.components.NavyStat
import us.projectplanner.android.ui.components.NavyStats
import us.projectplanner.android.ui.components.NotReadCard
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.components.RowDivider
import us.projectplanner.android.ui.components.noMatchTitle
import us.projectplanner.android.ui.components.openOrSay
import us.projectplanner.android.ui.components.record
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.files.KeepFilledForm
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.theme.PPFont
import us.projectplanner.android.ui.theme.ppDynamic
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.PPFamily

/**
 * iOS `WholesalersTheme`, light and dark (Settings → Appearance). iOS's fixed `tradeInk` (#B45309: 4.4:1 on the light
 * amber tint, 2.6:1 on the dark one) is not used: the trade capsule's text is [PPInk.AmberText] (known issue #23).
 */
private object WholesalersColors {
    val AmberTint: Color get() = ppDynamic(Color(0xFFFDEEDB), Color(0xFF3D2E17))
    val GreenTint: Color get() = ppDynamic(Color(0xFFE1F7ED), Color(0xFF17382A))
    val BlueTint: Color get() = ppDynamic(Color(0xFFE6F0FC), Color(0xFF1C2C3F))
}

/** iOS `WholesalerFormatting.monogram`: the first letters of the first two words, else the first two letters. */
internal fun monogram(name: String): String {
    val trimmed = name.trim()
    if (trimmed.isEmpty()) return "?"
    val words = trimmed.split(" ").filter { it.isNotEmpty() }
    return if (words.size >= 2) "${words[0].first()}${words[1].first()}".uppercase() else trimmed.take(2).uppercase()
}

@Composable
private fun Monogram(name: String, size: Dp, rounded: Boolean = false) {
    // The list row's is `.heavy` in the system font (WholesalersRevampViews.swift:259–260); the detail hero's is 20 rounded
    // bold (:430–431).
    Text(
        monogram(name), color = Color.White, fontWeight = if (rounded) FontWeight.Bold else FontWeight.Black, fontFamily = if (rounded) PPFont.Rounded else null,
        fontSize = (size.value * 0.37f).sp, textAlign = TextAlign.Center,
        modifier = Modifier.size(size).clip(RoundedCornerShape(size * 0.29f)).background(PPFamily.People.gradient).padding(top = size * 0.22f),
    )
}

@Composable
private fun PrimaryTag() {
    Text(
        stringResource(R.string.wholesalers_primary), fontSize = 9.5.sp, fontWeight = FontWeight.Black, color = PPInk.GreenText,
        modifier = Modifier.clip(RoundedCornerShape(5.dp)).background(WholesalersColors.GreenTint).padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

@Composable
private fun contactsText(count: Int) =
    if (count == 1) stringResource(R.string.wholesalers_contacts_one) else stringResource(R.string.wholesalers_contacts_many, count)

// MARK: - List

@Composable
fun WholesalersScreen(session: Session, shared: SessionDataViewModel, viewModel: WholesalersViewModel, onBack: () -> Unit, onWholesaler: (String) -> Unit) {
    LaunchedEffect(session) { viewModel.open(session, shared) }
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val manage by viewModel.manage.collectAsStateWithLifecycle()
    val query by viewModel.query.collectAsStateWithLifecycle()
    val totals by viewModel.totals.collectAsStateWithLifecycle()
    val controller by viewModel.controller.collectAsState()
    val locked by viewModel.locked.collectAsStateWithLifecycle()
    ClosesWhenLocked(locked, onBack)
    val c = controller ?: return
    // "+" and "Add wholesaler" only for whom `canManageWholesalers` allows ([WholesalerEditFlags] switches the editor off).
    PageUnderSheet(covered = wholesalerEditorHost(c)) {
        WholesalersContent(
            ui, onBack, onWholesaler,
            onAdd = if (WholesalerEditFlags.ENABLED && manage == WholesalerManage.Allowed) c::openNew else null,
            onRetryManage = if (WholesalerEditFlags.ENABLED && manage == WholesalerManage.RulesUnavailable) viewModel::retryManage else null,
            query = query, onSearch = viewModel::search, totals = totals,
        )
    }
}

/**
 * The editor sheet while it is open (true), else nothing (false), and the controller's alerts either way. Shared by the
 * list ("+") and the detail page (Edit).
 */
@Composable
internal fun wholesalerEditorHost(c: WholesalerEditorController): Boolean {
    KeepFilledForm(now = c::filled, reopen = c::reopen)
    val editor by c.editor.collectAsState()
    val alert by c.alert.collectAsState()
    val confirmDelete by c.confirmDelete.collectAsState()
    val open = editor
    if (open != null) {
        BackHandler(onBack = c::cancel)
        WholesalerEditorContent(
            open, onCancel = c::cancel, onSave = c::save, onChange = c::change, onContact = c::changeContact, onAddContact = c::addContact,
            onMakePrimary = c::makePrimary, onRemoveContact = c::removeContact, onDelete = c::askDelete, onRetry = c::retryBlocked,
        )
        if (confirmDelete) WholesalerDeleteConfirm(open.input.name, onDelete = c::delete, onCancel = c::cancelDelete)
    }
    alert?.let { WholesalerAlertDialog(it, onDismiss = c::dismissAlert, onRetry = c::retryAlert) }
    return open != null
}

/**
 * "+" and the "Add wholesaler" row open Add Wholesaler ([onAdd]; null leaves both out). [onRetryManage] non-null: no
 * rulebook answer for who may, so "Couldn't load the rules — try again" stands where the row would be. The search is
 * `wholesalerList` ([ui] holds what it found); [totals] counts every wholesaler, whatever is searched for.
 */
@Composable
internal fun WholesalersContent(
    ui: PageState<List<WholesalerUi>>,
    onBack: () -> Unit,
    onWholesaler: (String) -> Unit,
    onAdd: (() -> Unit)? = null,
    onRetryManage: (() -> Unit)? = null,
    query: String = "",
    onSearch: (String) -> Unit = {},
    totals: WholesalerTotals? = (ui as? PageState.Ready)?.takeIf { it.unread == null }?.value?.let { list -> WholesalerTotals(list.size, list.sumOf { it.contacts.size }) },
) {
    PPPage(
        title = stringResource(R.string.wholesalers_title),
        tag = "wholesalers",
        onBack = onBack,
        actions = { onAdd?.let { WholesalerAddAction(it) } },
        header = {
            if (totals != null) {
                // iOS `heroCard` (WholesalersRevampViews.swift:180–199): the line in capitals beside its icon, then the figures.
                Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    NavyEyebrow(stringResource(R.string.wholesalers_eyebrow), Modifier.weight(1f))
                    Box(Modifier.testTag("wholesalers.headingIcon")) { IconTile(Icons.Rounded.Apartment, PPFamily.People, size = 36.dp) }
                }
                val contacts = totals.contacts
                NavyStats(
                    listOf(
                        NavyStat("${totals.wholesalers}", stringResource(if (totals.wholesalers == 1) R.string.wholesalers_one else R.string.wholesalers_many), "wholesalers.count"),
                        NavyStat("$contacts", stringResource(if (contacts == 1) R.string.wholesalers_contact_one else R.string.wholesalers_contact_many), "wholesalers.contacts"),
                    ),
                    Modifier.padding(top = 16.dp),
                )
            }
        },
    ) {
        val unread = (ui as? PageState.Ready)?.unread
        stateItems(ui, "wholesalers", saysUnread = true) { rows ->
            item { Spacer(Modifier.height(12.dp)) }
            // iOS `addWholesalerButton`: "Add wholesaler" above the search and the list.
            if (onAdd != null) item {
                PPCard(tag = "wholesalers.addCard") {
                    MenuRow(stringResource(R.string.wholesaler_add), Icons.Rounded.Add, "wholesalers.addRow", onAdd, family = PPFamily.People, titleWeight = FontWeight.Normal)
                }
            }
            if (onRetryManage != null) item { RulesRetry("wholesalers.actions", onRetryManage) }
            item { SearchField(query, stringResource(R.string.wholesalers_search), "wholesalers.search", asTyped = true, onChange = onSearch) }
            if (unread != null) {
                item { NotReadCard(unread, "wholesalers", list = R.string.list_wholesalers) }
            } else if (rows.isEmpty()) {
                // iOS `emptyState` (`ListNotRead`): the same card, whether there are none or the search hides them.
                val hidden = (totals?.wholesalers ?: 0) > 0
                item {
                    PPCard(tag = if (hidden) "wholesalers.noMatch" else "wholesalers.empty") {
                        Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            IconTile(Icons.Rounded.Apartment, PPFamily.People, size = 58.dp, lifted = true)
                            Spacer(Modifier.height(14.dp))
                            Text(if (hidden) noMatchTitle(R.string.list_wholesalers) else stringResource(R.string.wholesalers_empty_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, color = PPInk.Ink, textAlign = TextAlign.Center)
                            Spacer(Modifier.height(6.dp))
                            Text(stringResource(if (hidden) R.string.list_search_none_message else R.string.wholesalers_empty_detail), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, textAlign = TextAlign.Center)
                            // iOS: the brand capsule "+ Add Wholesaler".
                            if (onAdd != null) {
                                Spacer(Modifier.height(14.dp))
                                Text(
                                    stringResource(R.string.wholesalers_empty_add), fontWeight = FontWeight.SemiBold, color = Color.White, textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth().clip(CircleShape).background(PPInk.BrandFill).clickable(role = Role.Button, onClick = onAdd)
                                        .padding(vertical = 14.dp).testTag("wholesalers.empty.add"),
                                )
                            }
                        }
                    }
                }
            } else {
                items(rows, key = { it.id }) { w -> WholesalerCard(w) { onWholesaler(w.id) } }
            }
        }
    }
}

@Composable
private fun WholesalerCard(w: WholesalerUi, onClick: () -> Unit) {
    PPCard(tag = "wholesalers.row.${w.id}", onClick = onClick) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.Top) {
            Monogram(w.name, 48.dp)
            Spacer(Modifier.width(13.dp))
            Column(Modifier.weight(1f)) {
                Text(w.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                Spacer(Modifier.height(4.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                    w.trade?.let {
                        Text(it, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = PPInk.AmberText, modifier = Modifier.clip(CircleShape).background(WholesalersColors.AmberTint).padding(horizontal = 10.dp, vertical = 3.dp))
                    }
                    if (w.city.isNotEmpty()) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.testTag("wholesalers.row.${w.id}.city")) {
                            Icon(Icons.Rounded.Place, contentDescription = null, tint = PPInk.Ink2, modifier = Modifier.size(13.dp))
                            Spacer(Modifier.width(3.dp))
                            Text(w.city, fontSize = 11.5.sp, color = PPInk.Ink2)
                        }
                    }
                    Text(contactsText(w.contacts.size), fontSize = 11.5.sp, color = PPInk.Ink2, modifier = Modifier.testTag("wholesalers.row.${w.id}.contacts"))
                }
            }
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = PPInk.Ink3)
        }
        if (w.contacts.isNotEmpty()) {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
                w.contacts.take(2).forEach { c ->
                    Row(
                        Modifier.padding(bottom = 8.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(PPInk.SlateTint).padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LettersTile(c.name.take(1).uppercase(), 30.dp, 11.dp, CircleShape, SolidColor(PPFamily.People.top))
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(c.name, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = PPInk.Ink, modifier = Modifier.weight(1f, fill = false))
                                if (c.primary) { Spacer(Modifier.width(6.dp)); PrimaryTag() }
                            }
                            Text(c.email.ifEmpty { stringResource(R.string.wholesalers_no_email) }, fontSize = 11.5.sp, color = PPInk.Ink2, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("wholesalers.row.${w.id}.email.${c.id}"))
                        }
                    }
                }
                if (w.contacts.size > 2) {
                    Text(pluralStringResource(R.plurals.wholesalers_more_contacts, w.contacts.size - 2, w.contacts.size - 2), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = PPColor.Brand, modifier = Modifier.padding(horizontal = 4.dp).testTag("wholesalers.row.${w.id}.more"))
                }
            }
        }
    }
}

// MARK: - Detail

@Composable
fun WholesalerScreen(session: Session, shared: SessionDataViewModel, viewModel: WholesalerViewModel, id: String, onBack: () -> Unit) {
    LaunchedEffect(session, id) { viewModel.open(session, shared, id) }
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val manage by viewModel.manage.collectAsStateWithLifecycle()
    val activity by viewModel.activity.collectAsStateWithLifecycle()
    var showHistory by rememberSaveable { mutableStateOf(false) }
    val controller by viewModel.controller.collectAsState()
    val c = controller ?: return
    val deleted by c.deleted.collectAsState()
    // Deleted from its editor: back to the list (iOS closes the sheet and the list no longer holds the firm).
    LaunchedEffect(deleted) { if (deleted) onBack() }
    val editing = wholesalerEditorHost(c)
    val w = (ui as? PageState.Ready)?.value
    val sent = (activity as? WholesalerActivityUi.Shown)?.takeIf { showHistory && !editing }
    if (w != null && sent != null) {
        val history by viewModel.history.collectAsStateWithLifecycle()
        val today by viewModel.today.collectAsStateWithLifecycle()
        BackHandler { showHistory = false }
        WholesalerHistoryContent(w.name, sent, history, today, onClose = { showHistory = false }, onFilter = viewModel::filterHistory)
    }
    PageUnderSheet(covered = editing || (w != null && sent != null)) {
        // Edit (and the sheet's Delete) only for whom `canManageWholesalers` allows.
        val enabled = WholesalerEditFlags.ENABLED
        WholesalerContent(
            ui, onBack,
            onEdit = w?.takeIf { enabled && manage == WholesalerManage.Allowed }?.let { row -> { c.openEdit(row) } },
            onRetryManage = if (enabled && w != null && manage == WholesalerManage.RulesUnavailable) viewModel::retryManage else null,
            activity = activity,
            onHistory = { viewModel.openHistory(); showHistory = true },
            onRetryActivity = viewModel::retryActivity,
        )
    }
}

/**
 * iOS `WholesalerDetailView`: Edit in the bar ([onEdit]; null leaves it out) opens Edit Wholesaler. [onRetryManage]
 * non-null: no rulebook answer for who may edit, so "Couldn't load the rules — try again" shows above the contacts.
 * [activity]: Total orders, Last order, "Recent activity" and the "Quote & order history" row ([onHistory]), for whom the
 * rulebook lets see them.
 */
@Composable
internal fun WholesalerContent(
    ui: PageState<WholesalerUi?>,
    onBack: () -> Unit,
    onEdit: (() -> Unit)? = null,
    onRetryManage: (() -> Unit)? = null,
    activity: WholesalerActivityUi = WholesalerActivityUi.Hidden,
    onHistory: () -> Unit = {},
    onRetryActivity: () -> Unit = {},
) {
    val w = (ui as? PageState.Ready)?.value
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    PPPage(
        title = stringResource(R.string.wholesaler_title),
        tag = "wholesaler",
        onBack = onBack,
        actions = { onEdit?.let { WholesalerEditAction(it) } },
        header = {
            if (w != null) {
                Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Monogram(w.name, 54.dp, rounded = true)
                    Spacer(Modifier.width(13.dp))
                    // iOS `PPNavyPageTitle(title: wholesaler.name, subtitle: subtitleLine)`: "Electrical · Leeds", else "Wholesaler".
                    val subtitle = listOfNotNull(w.trade, w.city.ifEmpty { null }).joinToString(" · ")
                    NavyPageTitle(w.name, "wholesaler", subtitle = subtitle.ifEmpty { stringResource(R.string.wholesaler_title) })
                }
                val sent = activity as? WholesalerActivityUi.Shown
                // iOS `statTile` (WholesalersRevampViews.swift:469–485). "—" until the server's sends are read, or without a
                // rulebook answer (the page then says so).
                val hidden = activity == WholesalerActivityUi.Hidden
                NavyStats(
                    listOfNotNull(
                        if (hidden) null else NavyStat(sent?.totalOrders?.toString() ?: "—", stringResource(R.string.wholesaler_total_orders), "wholesaler.totalOrders"),
                        NavyStat("${w.contacts.size}", stringResource(R.string.wholesalers_contact_many), "wholesaler.contacts"),
                        if (hidden) null else NavyStat(sent?.lastOrder?.let { sentText(it) } ?: "—", stringResource(R.string.wholesaler_last_order), "wholesaler.lastOrder"),
                    ),
                    Modifier.padding(top = 16.dp), compact = true, shrinkTo = 0.55f,
                )
            }
        },
    ) {
        stateItems(ui.record { it != null }, "wholesaler") { row ->
            if (row == null) {
                item { EmptyCard(stringResource(R.string.wholesaler_gone), "wholesaler.gone") }
                return@stateItems
            }
            if (onRetryManage != null) item { RulesRetry("wholesaler.actions", onRetryManage) }
            when (activity) {
                is WholesalerActivityUi.Shown -> item { Column(Modifier.padding(top = 12.dp)) { WholesalerHistoryRow(onHistory) } }
                WholesalerActivityUi.RulesUnavailable -> item { RulesRetry("wholesaler.activity", onRetryActivity) }
                WholesalerActivityUi.Loading, WholesalerActivityUi.Hidden -> Unit
            }
            item { GroupTitle(stringResource(R.string.wholesaler_contacts_header, row.contacts.size)) }
            item {
                PPCard(tag = "wholesaler.contactList") {
                    if (row.contacts.isEmpty()) {
                        Text(stringResource(R.string.wholesaler_no_contacts), fontSize = 13.sp, color = PPInk.Ink2, modifier = Modifier.padding(16.dp))
                    }
                    row.contacts.forEachIndexed { i, c ->
                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 13.dp).testTag("wholesaler.contact.${c.id}"), verticalAlignment = Alignment.CenterVertically) {
                            val family = PPFamily.entries[i % PPFamily.entries.size]
                            LettersTile(c.name.take(1).uppercase(), 38.dp, 13.dp, CircleShape, family.gradient)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(c.name, fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = PPInk.Ink, modifier = Modifier.weight(1f, fill = false))
                                    if (c.primary) { Spacer(Modifier.width(6.dp)); PrimaryTag() }
                                }
                                Text(c.email.ifEmpty { stringResource(R.string.wholesalers_no_email) }, fontSize = 11.5.sp, color = PPInk.Ink2)
                            }
                            run {
                                val mails = c.email.isNotEmpty()
                                val label = stringResource(R.string.wholesaler_email, c.name)
                                // Opens the phone's mail app (iOS `mailto:`); nothing is written or sent by this app. The address is
                                // one URI part, never joined into a string. The rulebook has no address check to gate this on
                                // (no `looksLikeEmail` export; known issue P27), so it is on for any stored address, as before.
                                Icon(
                                    Icons.Rounded.Email, contentDescription = null, tint = if (mails) PPColor.Brand else PPInk.Ink3,
                                    // Greyed out for a contact with no email (iOS `.disabled`).
                                    modifier = Modifier.size(32.dp).clip(CircleShape).background(if (mails) PPColor.Brand.copy(alpha = 0.12f) else PPInk.SlateTint)
                                        .clickable(enabled = mails, role = Role.Button) {
                                            openOrSay(context, R.string.open_no_mail) { context.startActivity(Intent(Intent.ACTION_SENDTO, Uri.fromParts("mailto", c.email, null))) }
                                        }
                                        .semantics { contentDescription = label }.padding(7.dp).testTag("wholesaler.contact.${c.id}.email"),
                                )
                            }
                        }
                        if (i < row.contacts.lastIndex) RowDivider(66.dp)
                    }
                }
            }
            if (row.address != null || row.accountNumber != null) {
                item { GroupTitle(stringResource(R.string.wholesaler_details)) }
                item {
                    PPCard(tag = "wholesaler.details") {
                        row.address?.let { address ->
                            Row(Modifier.padding(horizontal = 16.dp, vertical = 13.dp).testTag("wholesaler.address"), verticalAlignment = Alignment.Top) {
                                IconTile(Icons.Rounded.Place, PPFamily.Sites)
                                Spacer(Modifier.width(12.dp))
                                Column {
                                    Text(stringResource(R.string.wholesaler_address), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
                                    Text(address, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                                }
                            }
                        }
                        row.accountNumber?.let { account ->
                            if (row.address != null) RowDivider(62.dp)
                            Row(Modifier.padding(horizontal = 16.dp, vertical = 13.dp).testTag("wholesaler.account"), verticalAlignment = Alignment.Top) {
                                IconTile(Icons.Rounded.Inventory, PPFamily.System)
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(stringResource(R.string.wholesaler_account_number), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
                                    Text(account, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                                }
                                val copy = stringResource(R.string.wholesaler_copy)
                                Icon(
                                    Icons.Rounded.ContentCopy, contentDescription = null, tint = PPInk.Ink3,
                                    modifier = Modifier.size(32.dp).clip(CircleShape).clickable(role = Role.Button) {
                                        scope.launch { clipboard.setClipEntry(ClipEntry(sensitiveClip(copy, account))) }
                                    }.semantics { contentDescription = copy }.padding(6.dp).testTag("wholesaler.account.copy"),
                                )
                            }
                        }
                    }
                }
            }
            val recent = (activity as? WholesalerActivityUi.Shown)?.recent.orEmpty()
            if (recent.isNotEmpty()) {
                item { GroupTitle(stringResource(R.string.wholesaler_recent)) }
                item { WholesalerRecentCard(recent) }
            }
        }
    }
}

/**
 * A plain-text clip marked sensitive, so the system's copy preview hides it (an account number). API 33+ reads
 * [ClipDescription.EXTRA_IS_SENSITIVE]; older releases read the same key by its literal name.
 */
internal fun sensitiveClip(label: String, text: String): ClipData = ClipData.newPlainText(label, text).apply {
    description.extras = PersistableBundle().apply {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
        else putBoolean("android.content.extra.IS_SENSITIVE", true)
    }
}
