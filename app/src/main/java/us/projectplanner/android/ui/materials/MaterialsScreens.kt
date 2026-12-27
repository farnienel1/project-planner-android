package us.projectplanner.android.ui.materials

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.remember
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.Category
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import us.projectplanner.android.ui.booking.RevampColors
import us.projectplanner.android.ui.components.IosLineLimitShrink
import us.projectplanner.android.ui.components.NavyStat
import us.projectplanner.android.ui.components.NavyStats
import us.projectplanner.android.ui.components.OverviewTitle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import us.projectplanner.android.R
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.data.Session
import us.projectplanner.android.rulebook.MaterialCatalogueCounts
import us.projectplanner.android.ui.components.EmptyCard
import us.projectplanner.android.ui.components.IconTile
import us.projectplanner.android.ui.components.InfoRow
import us.projectplanner.android.ui.components.IosHStack
import us.projectplanner.android.ui.components.NotReadCard
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.PageRefresh
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.components.RowDivider
import us.projectplanner.android.ui.components.RulesUnavailableRow
import us.projectplanner.android.ui.components.SectionTitle
import us.projectplanner.android.ui.components.TitleTileIcon
import us.projectplanner.android.ui.components.WholeWordsAutoSize
import us.projectplanner.android.ui.components.figure
import us.projectplanner.android.ui.components.iosSpacer
import us.projectplanner.android.ui.components.ppNavyBackdrop
import us.projectplanner.android.ui.components.record
import us.projectplanner.android.ui.components.spokenAsChosen
import us.projectplanner.android.ui.components.spokenHint
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.components.rememberTypedText
import us.projectplanner.android.ui.files.KeepFilledForm
import us.projectplanner.android.ui.offline.ConnectionRefreshViewModel
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.theme.PPFont
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.PPFamily
import us.projectplanner.android.ui.theme.ppDynamic

/** iOS `MaterialsOrderingTheme`, light and dark (Settings → Appearance). */
internal object MaterialsTheme {
    val Primary: Color get() = PPColor.Brand

    /** [Primary] as small text: the same in light mode; in dark mode lighter, as [PPInk.BlueText] (on [PrimaryTint] [Primary] is 4.44:1). */
    val PrimaryText: Color get() = ppDynamic(PPColor.BrandLight, PPInk.BlueText)
    val PrimaryTint: Color get() = ppDynamic(Color(0xFFE3F2FE), Color(0xFF1C2C3F))
    val Success: Color get() = PPInk.Green

    /** [Success] as small text ([Success] is 3.0:1 on a white card, 2.7:1 on its own tint). */
    val SuccessText: Color get() = PPInk.GreenText
    val Well: Color get() = PPInk.SlateTint

    /** iOS `MaterialsOrderingTheme.muted` (`ProjectWorksRevampColors.muted`). */
    val Muted: Color get() = RevampColors.Muted
}

// MARK: - A job's materials

@Composable
fun JobMaterialsScreen(
    session: Session,
    shared: SessionDataViewModel,
    viewModel: JobMaterialsViewModel,
    jobId: String,
    onBack: () -> Unit,
    onHistory: () -> Unit,
    onSend: (String) -> Unit,
    /** "Draft ready to send": the Send list of that day with only those lines ticked. */
    onSendDraft: (day: String, lineIds: List<String>) -> Unit,
    /** The job's collection, `projects` or `smallWorks` (a job stored in both under one id). */
    kind: String? = null,
    refresher: ConnectionRefreshViewModel = hiltViewModel(key = "materials.refresh.$jobId"),
) {
    LaunchedEffect(session, jobId) { viewModel.open(session, shared, jobId, kind) }
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    // iOS `MaterialsView` `.refreshable` (:63, `loadMaterials(isInitial: false)`): the materials are a live listener
    // here and are kept (known issue #85), so a pull sends what is waiting (online only, as the other lists, Q145) and
    // then reads the held lines again through the rulebook. A pull that sends nothing keeps the page as it is.
    val refreshing by refresher.refreshing.collectAsStateWithLifecycle()
    val controller by viewModel.controller.collectAsState()
    val c = controller ?: return
    MaterialLineEditorHost(c) {
        JobMaterialsContent(
            ui, onBack = onBack, onWeek = viewModel::moveWeek, onDay = viewModel::select, onHistory = onHistory, onSend = onSend,
            onSendDraft = { day, lineIds ->
                viewModel.show(day)
                onSendDraft(day, lineIds)
            },
            refresh = PageRefresh(refreshing) { refresher.refresh(viewModel::refresh) },
            onAdd = c::openNew, onEdit = c::openEdit, onDelete = c::delete,
        )
    }
}

/** [page], and Add material or Edit material over it while one is open, with their alerts. What is typed stays when Android closes the app. */
@Composable
internal fun MaterialLineEditorHost(c: MaterialLineEditorController, page: @Composable () -> Unit) {
    KeepFilledForm(now = c::filled, reopen = c::reopen)
    val editor by c.editor.collectAsState()
    val alert by c.alert.collectAsState()
    val open = editor
    if (open != null) {
        // iOS presents Add material / Edit material as a sheet over the page; here a page over it, as the catalogue editor.
        BackHandler(onBack = c::cancel)
        MaterialLineEditorContent(
            open, onCancel = c::cancel, onSave = c::save, onSearch = c::search, onPick = c::pick, onUseCustom = c::useAsCustom,
            onClearMatch = c::clearMatch, onToggleDetails = c::toggleDetails, onChange = c::change, onUnit = c::selectUnit,
            onMeasure = c::selectMeasure, onDay = c::pickDay, onRetryUnits = c::retryUnits,
        )
    }
    PageUnderSheet(covered = open != null, page)
    alert?.let { MaterialLineAlertDialog(it, onDismiss = c::dismissAlert, onRetry = c::retryAlert, onAddAnyway = c::addAnyway) }
}

/**
 * A page whose sheet is a page over it here: under the iPhone's sheet the page stays as it was left, so after Cancel or
 * Save [page] comes back where it was scrolled to, with what was open still open.
 */
@Composable
internal fun PageUnderSheet(covered: Boolean, page: @Composable () -> Unit) {
    val place = rememberSaveableStateHolder()
    if (!covered) place.SaveableStateProvider("page", page)
}

/**
 * The page for one state, with no live data (tests). [onSend] opens the selected day's Send list (iOS
 * `AdminManagerMaterialsView` paper plane: staff outside operative mode, greyed out on a day with no lines), and
 * [onSendDraft], "Draft ready to send", goes to [JobMaterialsUi.draftDay] with its drafts ticked. [onAdd] is iOS's "Add" on the day's header (both
 * panels) and "Add material" on an empty day (staff outside operative mode); [onEdit] a line's card and [onDelete] its
 * long-press Delete, on the lines this person may change ([MaterialLineUi.mayManage]: in operative mode only their own).
 * Null leaves each out (tests).
 */
@Composable
internal fun JobMaterialsContent(
    ui: PageState<JobMaterialsUi>,
    onBack: () -> Unit,
    onWeek: (Int) -> Unit,
    onDay: (Int) -> Unit,
    onHistory: () -> Unit,
    onSend: (String) -> Unit = {},
    onSendDraft: (day: String, lineIds: List<String>) -> Unit = { _, _ -> },
    /** iOS `.refreshable`: pull to refresh on the whole page; null (tests) leaves the page without it. */
    refresh: PageRefresh? = null,
    onAdd: ((String) -> Unit)? = null,
    onEdit: ((MaterialLineOpened) -> Unit)? = null,
    onDelete: ((id: String, name: String) -> Unit)? = null,
) {
    val ready = (ui as? PageState.Ready)?.value
    PPPage(
        title = stringResource(R.string.materials_title),
        tag = "materials",
        onBack = onBack,
        refresh = refresh,
        header = { if (ready != null) WeekHeader(ready, (ui as? PageState.Ready)?.unread, onWeek, onDay) },
    ) {
        val unread = (ui as? PageState.Ready)?.unread
        stateItems(ui, "materials", saysUnread = true) { m ->
            item {
                val sendLabel = stringResource(R.string.materials_send_list)
                // iOS `HStack(spacing: 8)` (MaterialsProjectListUI.swift:247–262): the day title, `Spacer(minLength: 4)`,
                // Quote/Order History, sharing the width as `HStack` does ([IosHStack]).
                IosHStack(Modifier.fillMaxWidth().padding(start = 18.dp, end = 16.dp, top = 18.dp, bottom = 10.dp), spacing = 8.dp) {
                    // iOS (MaterialsProjectListUI.swift:248–252): the day title on one line (`lineLimit(1)`), shrinking to 80 %
                    // (`minimumScaleFactor(0.8)`), then "…".
                    val titleSize = MaterialTheme.typography.titleMedium.fontSize
                    Text(
                        if (unread == null) pluralStringResource(R.plurals.materials_day_title, m.lines.size, m.selectedDayMonth, m.lines.size) else m.selectedDayMonth,
                        style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = PPInk.Ink,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        autoSize = WholeWordsAutoSize(titleSize, minScale = 0.8f, lines = 1, stopAtFloor = true),
                        modifier = Modifier.testTag("materials.dayTitle"),
                    )
                    Spacer(Modifier.iosSpacer().widthIn(min = 4.dp))
                    if (m.canViewHistory) {
                        // iOS "Quote/Order History" (AdminManagerMaterialsView.swift:124–131, MaterialsProjectListUI.swift:
                        // 254–261): `.footnote.weight(.semibold)` (13 pt), `.buttonStyle(.bordered)` in a capsule tinted
                        // `MaterialsOrderingTheme.muted`: the muted grey at 15 % behind the words. The words are Ink2 in
                        // light mode, as muted (#666D7A) is about 4:1 on that capsule (under 4.5:1, known issue #23); in dark mode
                        // muted itself (6.1:1).
                        Text(
                            stringResource(R.string.materials_history_button),
                            style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp, lineHeight = 18.sp, letterSpacing = 0.sp), fontWeight = FontWeight.SemiBold, color = ppDynamic(PPInk.Ink2, MaterialsTheme.Muted),
                            modifier = Modifier.clip(CircleShape).background(MaterialsTheme.Muted.copy(alpha = 0.15f)).clickable(role = Role.Button, onClick = onHistory)
                                .padding(horizontal = 12.dp, vertical = 7.dp).testTag("materials.history"),
                        )
                    }
                    val day = m.days.firstOrNull { it.selected }?.dayKey
                    // iOS "Add" (AdminManagerMaterialsView.swift:133–140, MaterialsProjectListUI.swift:263–270), both panels.
                    if (onAdd != null && day != null) AddLineButton { onAdd(day) }
                    if (!m.operativeMode && day != null) {
                        val enabled = m.lines.isNotEmpty()
                        Box(
                            Modifier.size(34.dp).clip(CircleShape).background(MaterialsTheme.Well)
                                .clickable(enabled = enabled, role = Role.Button) { onSend(day) }
                                .semantics { contentDescription = sendLabel }.testTag("materials.send"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.AutoMirrored.Rounded.Send, contentDescription = null,
                                tint = if (enabled) MaterialsTheme.Success else PPInk.Ink3.copy(alpha = 0.5f), modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }
            if (unread != null) {
                item { NotReadCard(unread, "materials", list = R.string.list_materials) }
            } else if (m.lines.isEmpty()) {
                item {
                    if (m.operativeMode) {
                        Text(
                            stringResource(R.string.materials_empty_operative),
                            style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 40.dp).testTag("materials.empty"),
                        )
                    } else {
                        PPCard(tag = "materials.empty") {
                            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                IconTile(Icons.Rounded.Inventory2, PPFamily.Trade, size = 58.dp, lifted = true)
                                Spacer(Modifier.height(14.dp))
                                // iOS: `.title3` rounded bold (AdminManagerMaterialsView.swift:201–203).
                                Text(stringResource(R.string.materials_empty_admin_title, m.selectedMedium), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, color = PPInk.Ink, textAlign = TextAlign.Center)
                                Spacer(Modifier.height(6.dp))
                                Text(stringResource(R.string.materials_empty_admin_detail), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, textAlign = TextAlign.Center)
                                val day = m.days.firstOrNull { it.selected }?.dayKey
                                if (onAdd != null && day != null) {
                                    // iOS "Add material" (`Label("Add material", systemImage: "plus")`, `.ppProminentCapsule()`, :207–212).
                                    Spacer(Modifier.height(18.dp))
                                    Button(
                                        onClick = { onAdd(day) },
                                        shape = CircleShape,
                                        colors = ButtonDefaults.buttonColors(containerColor = PPInk.BrandFill, contentColor = Color.White),
                                        modifier = Modifier.testTag("materials.addMaterial"),
                                    ) {
                                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text(stringResource(R.string.materials_add_material), fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                items(m.lines, key = { it.id }) { line -> MaterialLineCard(line, onEdit, onDelete) }
            }
            // Lines with no day at all are in no week: under "No date" below the day (RULEBOOK §28; web `ProjectMaterialsSection`).
            if (m.noDateLines.isNotEmpty()) {
                item { SectionTitle(m.noDateText, Modifier.testTag("materials.noDate")) }
                items(m.noDateLines, key = { it.id }) { line -> MaterialLineCard(line, onEdit, onDelete) }
            }
            m.draftDay?.let { day -> item { DraftSendBanner(m.cutOff) { onSendDraft(day, m.draftLineIds) } } }
        }
    }
}

/** iOS `MaterialsDraftSendBanner`: "Draft ready to send" over "Cut-off 16:00 today" on a navy card, under the day's lines. */
@Composable
private fun DraftSendBanner(cutOff: String?, onClick: () -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 8.dp, bottom = 24.dp).clip(shape).ppNavyBackdrop()
            .clickable(role = Role.Button, onClick = onClick).padding(14.dp).testTag("materials.draftBanner"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconTile(Icons.AutoMirrored.Rounded.Send, PPFamily.Plan, size = 30.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.materials_draft_ready), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = Color.White)
            if (cutOff != null) {
                Text(
                    stringResource(R.string.materials_draft_cut_off, cutOff), style = MaterialTheme.typography.bodySmall, color = PPColor.OnGlowSecondary,
                    modifier = Modifier.testTag("materials.draftBanner.cutOff"),
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = Color.White.copy(alpha = 0.6f))
    }
}

@Composable
private fun WeekHeader(m: JobMaterialsUi, unread: NotRead?, onWeek: (Int) -> Unit, onDay: (Int) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            NavyCircle(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, stringResource(R.string.materials_week_previous), "materials.week.previous") { onWeek(-1) }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                // iOS: `.headline` rounded bold (MaterialsProjectListUI.swift:23–25).
                // One line, shrinking to 80 % (`lineLimit(1)`, `minimumScaleFactor(0.8)`, :26–27), then "…".
                Text(
                    m.weekTitle, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, color = Color.White,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    autoSize = IosLineLimitShrink(MaterialTheme.typography.titleMedium.fontSize, minScale = 0.8f),
                    modifier = Modifier.testTag("materials.week.title"),
                )
                if (unread == null) Text(pluralStringResource(R.plurals.materials_week_items, m.weekCount, m.weekCount), style = MaterialTheme.typography.bodySmall, color = PPColor.OnNavySecondary, modifier = Modifier.testTag("materials.week.count"))
            }
            NavyCircle(Icons.AutoMirrored.Rounded.KeyboardArrowRight, stringResource(R.string.materials_week_next), "materials.week.next") { onWeek(1) }
        }
        Spacer(Modifier.height(14.dp))
        val hasLines = stringResource(R.string.materials_day_has_lines)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            m.days.forEachIndexed { index, day ->
                val shape = RoundedCornerShape(12.dp)
                Box(
                    Modifier.weight(1f).clip(shape)
                        .background(if (day.selected) Color.White else if (day.hasLines) PPColor.OnNavyFill else Color.Transparent)
                        .then(if (day.selected) Modifier else Modifier.border(0.5.dp, PPColor.OnNavyStroke, shape))
                        .spokenAsChosen(day.selected).clickable(role = Role.Tab) { onDay(index) }
                        .testTag("materials.day.${day.dayKey}"),
                ) {
                    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        val ink = if (day.selected) PPColor.Navy else if (day.hasLines) Color.White else PPColor.OnNavySecondary
                        Text(day.weekday, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = ink)
                        // iOS: the day number `.headline` rounded bold, monospaced digits (MaterialsProjectListUI.swift:67–70).
                        Text(day.day, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, color = ink)
                    }
                    if (day.hasLines && !day.selected) {
                        Box(Modifier.align(Alignment.TopEnd).offset(x = (-4).dp, y = 4.dp).size(6.dp).clip(CircleShape).background(PPColor.WarningAmber).semantics { contentDescription = hasLines }.testTag("materials.day.${day.dayKey}.dot"))
                    }
                }
            }
        }
    }
}

@Composable
private fun NavyCircle(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, tag: String, onClick: () -> Unit) {
    Box(
        Modifier.size(36.dp).clip(CircleShape).background(PPColor.OnNavyFill).clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label }.testTag(tag),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, contentDescription = null, tint = Color.White) }
}

/** [line] with what this person may do to it: only a line they may change ([MaterialLineUi.mayManage]) opens or is deleted. */
@Composable
private fun MaterialLineCard(line: MaterialLineUi, onEdit: ((MaterialLineOpened) -> Unit)?, onDelete: ((id: String, name: String) -> Unit)?) {
    val opened = line.opened
    LineCard(
        line,
        onEdit = if (line.mayManage && onEdit != null && opened != null) { { onEdit(opened) } } else null,
        onDelete = if (line.mayManage && onDelete != null) { { onDelete(line.id, line.name) } } else null,
    )
}

/**
 * iOS `MaterialsLineCard`: a tap opens Edit material ([onEdit]) and a long press offers Delete ([onDelete], iOS
 * `.contextMenu`, no question first). Without them the card is read only.
 */
@Composable
private fun LineCard(line: MaterialLineUi, onEdit: (() -> Unit)?, onDelete: (() -> Unit)?) {
    var menu by remember { mutableStateOf(false) }
    val deleteLabel = stringResource(R.string.materials_delete)
    Box {
        PPCard(
            radius = 20.dp,
            modifier = when {
                onDelete != null -> Modifier.combinedClickable(
                    role = Role.Button,
                    onLongClickLabel = deleteLabel,
                    onLongClick = { menu = true },
                    onClick = onEdit ?: {},
                )
                onEdit != null -> Modifier.clickable(role = Role.Button, onClick = onEdit)
                else -> Modifier
            },
            tag = "materials.line.${line.id}",
        ) {
            Row(Modifier.padding(14.dp), verticalAlignment = Alignment.Top) {
                IconTile(Icons.Rounded.Inventory2, PPFamily.Trade)
                Spacer(Modifier.width(13.dp))
                Column(Modifier.weight(1f)) {
                    // iOS `HStack(alignment: .top)` (MaterialsProjectListUI.swift:120–134): name and brand line,
                    // `Spacer(minLength: 8)`, the quantity badge, sharing the width as `HStack` does ([IosHStack]). With
                    // SwiftUI's default spacing nothing is added beside a `Spacer` (its own 8 is the gap), so the stack's
                    // spacing here is 0, not 8: the gap is 8 at least, not 24.
                    IosHStack(spacing = 0.dp, verticalAlignment = Alignment.Top) {
                        Column {
                            Text(line.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                            subtitle(line)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.testTag("materials.line.${line.id}.subtitle")) }
                        }
                        Spacer(Modifier.iosSpacer().widthIn(min = 8.dp))
                        Text(
                            line.quantity,
                            style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink,
                            modifier = Modifier.clip(CircleShape).background(MaterialsTheme.PrimaryTint).padding(horizontal = 8.dp, vertical = 5.dp).testTag("materials.line.${line.id}.quantity"),
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    // iOS `HStack(spacing: 6)` (MaterialsProjectListUI.swift:135–141): the status pill and the meta, sharing the width.
                    IosHStack(spacing = 6.dp) {
                        StatusPill(line.status, line.statusLabel, "materials.line.${line.id}.status")
                        val meta = if (line.status == "draft") stringResource(R.string.materials_not_yet_sent)
                        else listOfNotNull(line.who.ifEmpty { null }, line.sent?.let { sentText(it) }).joinToString(" · ")
                        // iOS `MaterialsLineCard` meta (MaterialsProjectListUI.swift:135–138): one line, then "…".
                        Text(meta, style = MaterialTheme.typography.labelMedium, color = PPInk.Ink2, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("materials.line.${line.id}.meta"))
                    }
                }
            }
        }
        if (onDelete != null) {
            // iOS `.contextMenu { Button(role: .destructive) { … } label: { Label("Delete", systemImage: "trash") } }`.
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(
                    text = { Text(deleteLabel, color = PPInk.RedText) },
                    leadingIcon = { Icon(Icons.Rounded.Delete, contentDescription = null, tint = PPInk.RedText) },
                    onClick = { menu = false; onDelete() },
                    modifier = Modifier.testTag("materials.line.${line.id}.delete"),
                )
            }
        }
    }
}

/** The words for [SentAgo]; the day and the day count are the rulebook's. */
@Composable
internal fun sentText(sent: SentAgo): String = when (sent) {
    is SentAgo.Minutes -> if (sent.count == 0) stringResource(R.string.materials_sent_now) else stringResource(R.string.materials_sent_minutes, sent.count)
    is SentAgo.Hours -> stringResource(R.string.materials_sent_hours, sent.count)
    SentAgo.Yesterday -> stringResource(R.string.materials_sent_yesterday)
    is SentAgo.Days -> stringResource(R.string.materials_sent_days, sent.count)
    is SentAgo.On -> sent.date
}

/** iOS `MaterialItem.subtitleLine`: brand · code · Size: x · category, else a link note, else "Custom item". */
@Composable
private fun subtitle(line: MaterialLineUi): String? {
    val parts = listOfNotNull(
        line.brand.ifEmpty { null },
        line.code.ifEmpty { null },
        line.size.ifEmpty { null }?.let { stringResource(R.string.materials_size, it) },
        line.category.ifEmpty { null },
    )
    return when {
        parts.isNotEmpty() -> parts.joinToString(" · ")
        line.hasLink -> stringResource(R.string.materials_product_link)
        !line.fromCatalogue -> stringResource(R.string.materials_custom_item)
        else -> null
    }
}

/**
 * iOS `MaterialsStatusPill`: the status's name ([label], the rulebook's) in upper case; draft muted on well, quote white
 * on primary, order white on success. The quote and order fills are the deep fills ([PPInk.BrandFill], [PPInk.GreenFill]) so the white words read at 4.5:1
 * (iOS's green was 3.0:1 light / 2.1 dark, its dark brand 3.2; known issue #23).
 */
@Composable
internal fun StatusPill(status: String, label: String, tag: String) {
    val (fg, bg) = when (status) {
        "sentForQuote" -> Color.White to PPInk.BrandFill
        "ordered" -> Color.White to PPInk.GreenFill
        else -> PPInk.Ink2 to MaterialsTheme.Well
    }
    Text(
        label.uppercase(), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = fg,
        modifier = Modifier.clip(CircleShape).background(bg).padding(horizontal = 8.dp, vertical = 4.dp).testTag(tag),
    )
}

// MARK: - Quote & order history

@Composable
fun JobMaterialHistoryScreen(session: Session, shared: SessionDataViewModel, viewModel: JobMaterialHistoryViewModel, jobId: String, onBack: () -> Unit) {
    LaunchedEffect(session, jobId) { viewModel.open(session, shared, jobId) }
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    JobMaterialHistoryContent(ui, onBack)
}

@Composable
internal fun JobMaterialHistoryContent(ui: PageState<MaterialHistoryUi>, onBack: () -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(setOf<String>()) }
    PPPage(
        title = stringResource(R.string.materials_history_title),
        tag = "materialsHistory",
        onBack = onBack,
        subtitle = stringResource(R.string.materials_history_subtitle),
    ) {
        // The read failed and nothing is held, so it is not known that nothing was sent (iOS `loadErrorMessage`).
        if (ui is PageState.Ready && ui.offline && ui.value.allowed && ui.value.sends.isEmpty()) {
            item {
                HistoryNotice(
                    Icons.Rounded.Warning, PPFamily.Alert, stringResource(R.string.materials_history_failed_title), stringResource(R.string.materials_history_failed_detail),
                    "materialsHistory.failed", 20.dp, 20.dp,
                )
            }
            return@PPPage
        }
        stateItems(ui, "materialsHistory") { history ->
            val sends = history.sends
            if (!history.allowed) {
                item { EmptyCard(stringResource(R.string.materials_history_not_available), "materialsHistory.notAvailable") }
            } else if (sends.isEmpty()) {
                item {
                    HistoryNotice(
                        Icons.Rounded.History, PPFamily.Plan, stringResource(R.string.materials_history_empty_title), stringResource(R.string.materials_history_empty_detail),
                        "materialsHistory.empty", 16.dp, 28.dp,
                    )
                }
            } else {
                item { Spacer(Modifier.height(12.dp)) }
                items(sends, key = { it.id }) { send ->
                    val open = send.id in expanded
                    SendCard(send, open) { expanded = if (open) expanded - send.id else expanded + send.id }
                }
            }
        }
    }
}

/** iOS `MaterialsOrderHistorySheet`'s card with nothing to list (MaterialsProjectListUI.swift:436–467): the big lifted icon over a rounded bold title and its detail. */
@Composable
private fun HistoryNotice(icon: ImageVector, family: PPFamily, title: String, detail: String, tag: String, horizontal: Dp, vertical: Dp) {
    PPCard(tag = tag) {
        Column(Modifier.fillMaxWidth().padding(horizontal = horizontal, vertical = vertical), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            IconTile(icon, family, size = 58.dp, lifted = true)
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, color = PPInk.Ink, textAlign = TextAlign.Center)
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun SendCard(send: MaterialSendUi, open: Boolean, onToggle: () -> Unit) {
    val family = if (send.isQuote) PPFamily.Plan else PPFamily.Sites
    PPCard(radius = 20.dp, tag = "materialsHistory.send.${send.id}") {
        Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onToggle).padding(14.dp).testTag("materialsHistory.send.${send.id}.toggle"), verticalAlignment = Alignment.Top) {
            IconTile(if (send.isQuote) Icons.Rounded.Description else Icons.Rounded.Inventory2, family)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(if (send.isQuote) R.string.materials_history_quote else R.string.materials_history_order),
                        fontSize = 11.sp, fontWeight = FontWeight.Bold, color = if (send.isQuote) PPInk.BlueText else PPInk.GreenText,
                        modifier = Modifier.clip(CircleShape).background(family.top.copy(alpha = 0.16f)).padding(horizontal = 8.dp, vertical = 3.dp).testTag("materialsHistory.send.${send.id}.kind"),
                    )
                    Spacer(Modifier.weight(1f))
                    Text(send.sentAt, style = MaterialTheme.typography.labelMedium, color = PPInk.Ink2)
                }
                Spacer(Modifier.height(4.dp))
                val count = if (send.itemCount == 1) stringResource(R.string.materials_history_one_item) else stringResource(R.string.materials_history_items, send.itemCount)
                Text(stringResource(R.string.materials_history_sent_by, count, send.sentBy), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                Text(recipients(send.recipients), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, maxLines = if (open) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("materialsHistory.send.${send.id}.to"))
                if (send.delivery.isNotEmpty()) {
                    Text(stringResource(R.string.wholesaler_required_delivery, send.delivery), fontSize = 12.sp, fontWeight = FontWeight.Medium, color = PPInk.Ink, modifier = Modifier.testTag("materialsHistory.send.${send.id}.required"))
                }
                if (!open && send.lines.isNotEmpty()) {
                    Text(send.lines.joinToString(" · ") { it.name }, fontSize = 12.sp, color = PPInk.Ink, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("materialsHistory.send.${send.id}.names"))
                }
            }
            Icon(if (open) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown, contentDescription = null, tint = PPInk.Ink3)
        }
        if (open) {
            Column(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp)) {
                Text(stringResource(R.string.materials_history_sent_to), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink2)
                send.recipients.forEach { r ->
                    Column(Modifier.padding(top = 6.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialsTheme.Well).padding(10.dp)) {
                        Text(r.name, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                        Text(r.email, fontSize = 12.sp, color = PPInk.Ink2)
                        r.firm?.let { Text(it, fontSize = 11.sp, color = MaterialsTheme.PrimaryText) }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    stringResource(if (send.isQuote) R.string.materials_history_on_quote else R.string.materials_history_on_order),
                    style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink2,
                )
                send.lines.forEachIndexed { i, line ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp).testTag("materialsHistory.send.${send.id}.line.$i"), verticalAlignment = Alignment.CenterVertically) {
                        Text(line.name, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = PPInk.Ink, modifier = Modifier.weight(1f))
                        Text(line.text, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = MaterialsTheme.PrimaryText)
                    }
                }
            }
        }
    }
}

/** iOS `recipientSummary`: "To: A (Firm), B +N more", or "No recipients recorded". */
@Composable
private fun recipients(list: List<RecipientUi>): String {
    val names = list.map { r -> if (r.firm != null) "${r.name} (${r.firm})" else r.name }
    return when {
        names.isEmpty() -> stringResource(R.string.materials_history_no_recipients)
        names.size <= 2 -> stringResource(R.string.materials_history_to, names.joinToString(", "))
        else -> stringResource(R.string.materials_history_to_more, names.take(2).joinToString(", "), names.size - 2)
    }
}

// MARK: - Material catalogue

@Composable
fun MaterialCatalogueScreen(
    session: Session,
    shared: SessionDataViewModel,
    viewModel: MaterialCatalogueViewModel,
    onBack: () -> Unit,
    onItem: (String) -> Unit,
    onUploadDownload: () -> Unit,
) {
    LaunchedEffect(session) { viewModel.open(session, shared) }
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val query by viewModel.query.collectAsStateWithLifecycle()
    val loaded by viewModel.loaded.collectAsStateWithLifecycle()
    val manage by viewModel.manage.collectAsStateWithLifecycle()
    val controller by viewModel.controller.collectAsState()
    val c = controller ?: return
    CatalogueEditorHost(c, onAddAnyway = c::addAnyway) {
        MaterialCatalogueContent(
            ui, query, onBack = onBack, onSearch = viewModel::search, onItem = onItem,
            manage = manage, loaded = loaded, onUploadDownload = onUploadDownload, onAdd = c::openNew, onRetryManage = viewModel::retryManage,
        )
    }
}

/** [page], and Add item or Edit item over it while one is open, with their alerts. What is typed stays when Android closes the app. */
@Composable
internal fun CatalogueEditorHost(c: CatalogueEditorController, onAddAnyway: () -> Unit = {}, page: @Composable () -> Unit) {
    KeepFilledForm(now = c::filled, reopen = c::reopen)
    val editor by c.editor.collectAsState()
    val alert by c.alert.collectAsState()
    val open = editor
    if (open != null) {
        BackHandler(onBack = c::cancel)
        CatalogueEditorContent(open, onCancel = c::cancel, onSave = c::save, onChange = c::change, onUnit = c::selectUnit, onMeasure = c::selectMeasure, onRetryUnits = c::retryUnits)
    }
    PageUnderSheet(covered = open != null, page)
    alert?.let { CatalogueAlertDialog(it, onDismiss = c::dismissAlert, onRetry = c::retryAlert, onAddAnyway = onAddAnyway) }
}

/**
 * iOS `MaterialCatalogueRootView`. People `canManageMaterialCatalogue` allows (admins) also get "Upload / Download" and
 * "Add item" ([CatalogueActions]); everyone else sees the catalogue read only, as before.
 */
@Composable
internal fun MaterialCatalogueContent(
    ui: PageState<CatalogueUi>,
    query: String,
    onBack: () -> Unit,
    onSearch: (String) -> Unit,
    onItem: (String) -> Unit,
    manage: CatalogueManage = CatalogueManage.ReadOnly,
    /** The catalogue as the server holds it is here; "Add item" is off without it. */
    loaded: Boolean = false,
    onUploadDownload: () -> Unit = {},
    onAdd: () -> Unit = {},
    onRetryManage: () -> Unit = {},
) {
    var expanded by rememberSaveable { mutableStateOf(setOf<String>()) }
    val ready = (ui as? PageState.Ready)?.value
    PPPage(
        title = stringResource(R.string.catalogue_title),
        tag = "catalogue",
        onBack = onBack,
        header = {
            if (ready != null) {
                val unread = (ui as? PageState.Ready)?.unread
                // iOS `heroCard` (MaterialsCatalogueFlow.swift:259–283).
                OverviewTitle(
                    stringResource(R.string.catalogue_eyebrow), figure("${ready.total}", unread), pluralStringResource(R.plurals.catalogue_items, ready.total), "catalogue", Modifier.padding(top = 12.dp),
                    tile = TitleTileIcon(Icons.Rounded.Inventory2, PPFamily.Trade, 36.dp),
                )
                if (unread == null) ready.counts?.let { CatalogueFigures(it.value) }
            }
        },
    ) {
        item { CatalogueActions(manage, loaded, onUploadDownload, onAdd, onRetryManage) }
        item { SearchField(query, stringResource(R.string.catalogue_search), "catalogue.search", onChange = onSearch) }
        if (ui is PageState.Ready && ui.offline && ui.value.total == 0) {
            item { EmptyCatalogue(failed = true) }
            return@PPPage
        }
        // Never read on this phone and no signal: the card in place of "No catalogue items yet".
        stateItems(ui, "catalogue") { c ->
            val matches = c.matches
            when {
                matches != null && matches.isEmpty() -> item {
                    Text(stringResource(R.string.catalogue_no_match), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = PPInk.Ink2, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp).testTag("catalogue.noMatch"))
                }
                matches != null -> {
                    item { Text(pluralStringResource(R.plurals.catalogue_matches, matches.size, matches.size), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = PPInk.Ink2, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp).testTag("catalogue.matches")) }
                    items(matches, key = { "m.${it.id}" }) { row -> CatalogueRow(row) { onItem(row.id) } }
                }
                c.total == 0 -> item { EmptyCatalogue(failed = false) }
                else -> c.groups.forEach { group ->
                    val open = group.category in expanded
                    item(key = "g.${group.category}") {
                        Row(
                            Modifier.fillMaxWidth().clickable(role = Role.Button) { expanded = if (open) expanded - group.category else expanded + group.category }
                                .padding(horizontal = 20.dp, vertical = 10.dp).testTag("catalogue.group.${group.category}"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconTile(Icons.Rounded.Category, PPFamily.Trade)
                            Spacer(Modifier.width(13.dp))
                            Text(group.category.uppercase(), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, modifier = Modifier.weight(1f))
                            Text(
                                if (group.rows.size == 1) stringResource(R.string.catalogue_one_item) else stringResource(R.string.catalogue_n_items, group.rows.size),
                                style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2,
                            )
                            Icon(if (open) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown, contentDescription = null, tint = PPInk.Ink3)
                        }
                    }
                    if (open) items(group.rows, key = { "i.${it.id}" }) { row -> CatalogueRow(row) { onItem(row.id) } }
                }
            }
        }
    }
}

/** iOS `emptyCatalogue`; [failed]: the read failed and nothing is held, so it is not known that the catalogue is empty (iOS `store.errorMessage`). */
@Composable
private fun EmptyCatalogue(failed: Boolean) {
    PPCard(tag = if (failed) "catalogue.failed" else "catalogue.empty") {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            IconTile(Icons.Rounded.Inventory2, PPFamily.Trade, size = 58.dp, lifted = true)
            Spacer(Modifier.height(12.dp))
            // iOS: `.title3` rounded bold (MaterialsCatalogueFlow.swift:383–385).
            Text(stringResource(if (failed) R.string.catalogue_failed_title else R.string.catalogue_empty_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, fontFamily = PPFont.Rounded, color = PPInk.Ink, textAlign = TextAlign.Center)
            Spacer(Modifier.height(6.dp))
            Text(stringResource(if (failed) R.string.catalogue_failed_detail else R.string.catalogue_empty_detail), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, textAlign = TextAlign.Center)
        }
    }
}

/** "Brands", "Categories" and "Added today" of the whole catalogue, whatever is searched; [counts] null: the rules had no answer. */
@Composable
private fun CatalogueFigures(counts: MaterialCatalogueCounts?) {
    if (counts == null) {
        RulesUnavailableRow("catalogue.stats", modifier = Modifier.padding(top = 16.dp), onNavy = true, style = MaterialTheme.typography.bodyMedium)
        return
    }
    NavyStats(
        listOf(
            NavyStat("${counts.brands}", stringResource(R.string.catalogue_brands), "catalogue.stat.brands"),
            NavyStat("${counts.categories}", stringResource(R.string.catalogue_categories), "catalogue.stat.categories"),
            NavyStat("${counts.addedToday}", stringResource(R.string.catalogue_added_today), "catalogue.stat.addedToday"),
        ),
        Modifier.padding(top = 16.dp),
    )
}

/** A search box; with a [clearLabel] it has a clear button while there is text (iOS `HSSearchField`). */
@Composable
internal fun SearchField(
    value: String,
    placeholder: String,
    tag: String,
    clearLabel: String? = null,
    /** iOS `.textInputAutocapitalization(.never)` and `.autocorrectionDisabled()`, on the searches that have them. */
    asTyped: Boolean = false,
    /** iOS `HSSearchField`'s keyboard: its key says Search (`.submitLabel(.search)`) and closes it, and nothing is corrected. */
    searchKey: Boolean = false,
    onChange: (String) -> Unit,
) {
    val focus = LocalFocusManager.current
    val typed = rememberTypedText(value)
    val change = { text: String ->
        typed.type(text)
        onChange(text)
    }
    OutlinedTextField(
        value = typed.text,
        onValueChange = change,
        placeholder = { Text(placeholder) },
        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = PPInk.Ink3) },
        trailingIcon = clearLabel?.takeIf { typed.text.isNotEmpty() }?.let { label ->
            { IconButton(onClick = { change("") }, modifier = Modifier.testTag("$tag.clear")) { Icon(Icons.Rounded.Cancel, contentDescription = label, tint = PPInk.Ink3) } }
        },
        singleLine = true,
        keyboardOptions = when {
            searchKey -> KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search)
            asTyped -> KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false)
            else -> KeyboardOptions.Default
        },
        keyboardActions = if (searchKey) KeyboardActions(onSearch = { focus.clearFocus() }) else KeyboardActions.Default,
        shape = RoundedCornerShape(14.dp),
        colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = PPInk.Card, unfocusedContainerColor = PPInk.Card, unfocusedBorderColor = PPInk.Line),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp).spokenHint(placeholder, typed.text).testTag(tag),
    )
}

/** "Drum · 50m in one", or the unit's label alone (iOS `materialCatalogueUnitSummary`). */
@Composable
private fun unitSummary(row: CatalogueRowUi): String =
    if (row.content.isEmpty()) row.unitLabel else stringResource(R.string.catalogue_unit_in_one, row.unitLabel, row.content)

@Composable
private fun CatalogueRow(row: CatalogueRowUi, onClick: () -> Unit) {
    PPCard(radius = 20.dp, tag = "catalogue.row.${row.id}", onClick = onClick) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.Top) {
            IconTile(Icons.Rounded.Inventory2, PPFamily.Trade)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(row.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                Text(row.brand, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.testTag("catalogue.row.${row.id}.brand"))
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    row.code?.let { Chip(it, MaterialsTheme.Primary, MaterialsTheme.PrimaryTint, mono = true) }
                    Chip(unitSummary(row), PPInk.Ink2, MaterialsTheme.Well, tag = "catalogue.row.${row.id}.unit")
                    if (row.size.isNotEmpty()) Chip(stringResource(R.string.materials_size, row.size), PPInk.Ink2, MaterialsTheme.Well)
                }
            }
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = PPInk.Ink3)
        }
    }
}

@Composable
private fun Chip(text: String, fg: Color, bg: Color, mono: Boolean = false, tag: String? = null) {
    Text(
        text, fontSize = 10.sp, fontWeight = FontWeight.Medium, color = PPInk.textFor(fg), fontFamily = if (mono) FontFamily.Monospace else null,
        modifier = Modifier.clip(RoundedCornerShape(3.dp)).background(bg).padding(horizontal = 6.dp, vertical = 1.dp).then(if (tag != null) Modifier.testTag(tag) else Modifier),
    )
}

@Composable
fun CatalogueItemScreen(session: Session, shared: SessionDataViewModel, viewModel: CatalogueItemViewModel, id: String, onBack: () -> Unit) {
    LaunchedEffect(session, id) { viewModel.open(session, shared, id) }
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val manage by viewModel.manage.collectAsStateWithLifecycle()
    val controller by viewModel.controller.collectAsState()
    val c = controller ?: return
    val confirmRemove by c.confirmRemove.collectAsState()
    val removing by c.removing.collectAsState()
    val removed by c.removed.collectAsState()
    // Removed: the detail page closes (iOS `selectedItem = nil`).
    LaunchedEffect(removed) { if (removed) onBack() }
    CatalogueEditorHost(c) {
        CatalogueItemContent(
            ui, onBack,
            manage = manage,
            removing = removing,
            onEdit = { row -> c.openEdit(row.id, row.input) },
            onRemove = c::askRemove,
            onRetryManage = viewModel::retryManage,
        )
        if (confirmRemove) CatalogueRemoveConfirm(onRemove = { c.remove(id) }, onCancel = c::cancelRemove)
    }
}

/**
 * iOS `MaterialCatalogueDetailView`. For people `canManageMaterialCatalogue` allows: "Edit" in the bar and "Remove from
 * catalogue" below (both greyed out offline, with the rulebook's `OFFLINE_ONLINE_ONLY_MESSAGE`).
 */
@Composable
internal fun CatalogueItemContent(
    ui: PageState<CatalogueRowUi?>,
    onBack: () -> Unit,
    manage: CatalogueManage = CatalogueManage.ReadOnly,
    removing: Boolean = false,
    onEdit: (CatalogueRowUi) -> Unit = {},
    onRemove: () -> Unit = {},
    onRetryManage: () -> Unit = {},
) {
    val shown = (ui as? PageState.Ready)?.value
    val allowed = manage as? CatalogueManage.Allowed
    PPPage(
        plainBar = true,
        title = stringResource(R.string.catalogue_item_title),
        tag = "catalogueItem",
        onBack = onBack,
        actions = {
            if (allowed != null && shown != null) {
                TextButton(onClick = { onEdit(shown) }, enabled = allowed.blocked == null && !removing, modifier = Modifier.testTag("catalogueItem.edit")) {
                    Text(stringResource(R.string.catalogue_edit), color = if (allowed.blocked == null) Color.White else PPColor.OnNavySecondary, fontWeight = FontWeight.SemiBold)
                }
            }
        },
    ) {
        stateItems(ui.record { it != null }, "catalogueItem") { row ->
            if (row == null) {
                item { EmptyCard(stringResource(R.string.catalogue_item_gone), "catalogueItem.gone") }
                return@stateItems
            }
            item { Spacer(Modifier.height(12.dp)) }
            item {
                PPCard(radius = 20.dp, tag = "catalogueItem.head") {
                    Column(Modifier.padding(14.dp)) {
                        Text(row.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = PPInk.Ink)
                        Text(row.brand, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2)
                        row.code?.let { Text(stringResource(R.string.catalogue_code, it), fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = MaterialsTheme.PrimaryText) }
                    }
                }
            }
            item {
                PPCard {
                    InfoRow(stringResource(R.string.catalogue_order_unit), unitSummary(row), "catalogueItem.unit")
                    RowDivider(14.dp)
                    InfoRow(stringResource(R.string.catalogue_size), row.size.ifEmpty { "—" }, "catalogueItem.size")
                    RowDivider(14.dp)
                    InfoRow(stringResource(R.string.catalogue_category), row.category.ifEmpty { "—" }, "catalogueItem.category")
                    if (row.added != null) {
                        RowDivider(14.dp)
                        InfoRow(stringResource(R.string.catalogue_added), stringResource(R.string.catalogue_added_value, row.added, row.addedBy), "catalogueItem.added")
                    }
                }
            }
            when (manage) {
                is CatalogueManage.Allowed -> item { CatalogueRemoveButton(manage.blocked, removing, onRemove) }
                CatalogueManage.RulesUnavailable -> item { RulesRetry("catalogueItem.actions", onRetryManage) }
                CatalogueManage.Loading, CatalogueManage.ReadOnly -> Unit
            }
        }
    }
}
