package us.projectplanner.android.ui.deadlines

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Assignment
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.EventBusy
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import us.projectplanner.android.R
import us.projectplanner.android.data.FileReportTarget
import us.projectplanner.android.data.Session
import us.projectplanner.android.ui.components.RowDivider
import us.projectplanner.android.ui.filereport.FileReportDialog
import us.projectplanner.android.ui.filereport.FileReportMenu
import us.projectplanner.android.ui.filereport.FileReportMenuState
import us.projectplanner.android.ui.filereport.LocalFileReports
import us.projectplanner.android.ui.filereport.rememberFileReportMenu
import us.projectplanner.android.ui.filereport.rememberFileReportTarget
import us.projectplanner.android.ui.filereport.rememberFileReports
import us.projectplanner.android.ui.filereport.reportableClickable
import us.projectplanner.android.ui.viewer.FileViewerDialog
import us.projectplanner.android.ui.viewer.FileViewerRequest
import us.projectplanner.android.ui.viewer.rememberFileViewerRequest
import us.projectplanner.android.ui.components.EmptyCard
import us.projectplanner.android.ui.components.GroupTitle
import us.projectplanner.android.ui.components.HeaderChip
import us.projectplanner.android.ui.components.InfoRow
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.components.StripeCard
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.session.SessionDataViewModel

/** `deadlineDisplay.tone` as colours: red, amber, primary (brand), green, grey. Display only. */
private fun toneColour(tone: String): Pair<Color, Color> = when (tone) {
    "red" -> PPInk.Red to PPInk.RedTint
    "amber" -> PPInk.Amber to PPInk.AmberTint
    "green" -> PPInk.Green to PPInk.GreenTint
    "primary" -> PPColor.Brand to PPInk.BlueTint
    else -> PPInk.Slate to PPInk.SlateTint
}

private fun DeadlinesUi.pageState(): PageState<DeadlinesUi.Ready> = when (this) {
    DeadlinesUi.Loading -> PageState.Loading
    DeadlinesUi.RulesUnavailable, DeadlinesUi.NotFound, DeadlinesUi.NotForOperativesYet -> PageState.RulesUnavailable
    is DeadlinesUi.Ready -> PageState.Ready(this, offline)
}

@Composable
fun DeadlinesScreen(
    session: Session,
    shared: SessionDataViewModel,
    viewModel: DeadlinesViewModel,
    jobId: String,
    kind: String,
    onBack: () -> Unit,
    onOpen: (String) -> Unit,
) {
    LaunchedEffect(session, jobId, kind) { viewModel.open(session, shared, jobId, kind) }
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    DeadlinesContent(ui, onBack, viewModel::choose, onOpen)
}

@Composable
internal fun DeadlinesContent(ui: DeadlinesUi, onBack: () -> Unit, onTab: (String) -> Unit, onOpen: (String) -> Unit) {
    val ready = ui as? DeadlinesUi.Ready
    PPPage(
        title = stringResource(R.string.deadlines_title),
        tag = "deadlines",
        onBack = onBack,
        subtitle = ready?.subtitle?.takeIf { it.isNotBlank() },
        header = {
            if (ready != null) {
                Text(ready.summary, style = MaterialTheme.typography.bodySmall, color = PPColor.OnNavyCaption, modifier = Modifier.padding(top = 8.dp).testTag("deadlines.summary"))
                Row(Modifier.padding(top = 12.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ready.tabs.forEach { (key, label, count) ->
                        HeaderChip(stringResource(R.string.job_tasks_pill_count, label, count), ready.tab == key, "deadlines.tab.$key") { onTab(key) }
                    }
                }
            }
        },
    ) {
        if (ui == DeadlinesUi.NotFound || ui == DeadlinesUi.NotForOperativesYet) {
            val text = if (ui == DeadlinesUi.NotFound) R.string.deadlines_job_not_found else R.string.deadlines_operative_not_yet
            item { EmptyCard(stringResource(text), "deadlines.notShown") }
            return@PPPage
        }
        stateItems(ui.pageState(), "deadlines") { list ->
            if (list.groups.isEmpty()) {
                item {
                    val title = when (list.tab) {
                        "all" -> R.string.deadlines_empty_all
                        "overdue" -> R.string.deadlines_empty_overdue
                        "behindPace" -> R.string.deadlines_empty_behind
                        "thisWeek" -> R.string.deadlines_empty_week
                        "completed" -> R.string.deadlines_empty_completed
                        else -> R.string.deadlines_empty_all
                    }
                    val body = when {
                        list.tab != "all" -> R.string.deadlines_empty_other_body
                        list.smallWorks -> R.string.deadlines_empty_all_body_small_work
                        else -> R.string.deadlines_empty_all_body_project
                    }
                    PPCard(tag = "deadlines.empty", modifier = Modifier.padding(top = 12.dp)) {
                        Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(stringResource(title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, textAlign = TextAlign.Center)
                            Text(stringResource(body), style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp))
                        }
                    }
                }
            } else {
                list.groups.forEach { (label, cards) ->
                    item(key = "group.$label") { GroupTitle(label) }
                    items(cards, key = { it.id }) { card -> DeadlineCard(card) { onOpen(card.id) } }
                }
            }
        }
    }
}

@Composable
private fun DeadlineCard(card: DeadlineCardUi, onClick: () -> Unit) {
    val (ink, tint) = toneColour(card.tone)
    StripeCard(ink, tag = "deadlines.row.${card.id}", onClick = onClick) {
        // iOS `DLDeadlineCard` row 1: the moved chip (`DLMetaChip`, slate) when `movedNote` is not empty.
        if (card.movedNote.isNotEmpty()) {
            Row(
                Modifier.padding(bottom = 6.dp).clip(RoundedCornerShape(8.dp)).background(PPInk.SlateTint).padding(horizontal = 8.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.EventBusy, contentDescription = null, tint = PPInk.Slate, modifier = Modifier.size(13.dp))
                Spacer(Modifier.width(4.dp))
                Text(
                    card.movedNote,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = PPInk.Ink2,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("deadlines.row.${card.id}.moved"),
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(card.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = PPInk.Ink, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            Text(card.pill, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.ExtraBold, color = PPInk.textFor(ink), modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(tint).padding(horizontal = 8.dp, vertical = 3.dp))
        }
        Text(
            listOf(card.dueText, card.dueDay).filter(String::isNotBlank).joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold,
            color = PPInk.textFor(ink),
            modifier = Modifier.padding(top = 4.dp).testTag("deadlines.row.${card.id}.due"),
        )
        listOfNotNull(card.location, card.trade).joinToString(" · ").takeIf { it.isNotBlank() }?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
        }
        ProgressBar(card.progressPercent, ink, Modifier.padding(top = 10.dp))
        Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(card.statusLabel, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = PPInk.textFor(ink), modifier = Modifier.testTag("deadlines.row.${card.id}.status"))
            Spacer(Modifier.weight(1f))
            Text(stringResource(R.string.deadline_progress, card.progressPercent), style = MaterialTheme.typography.labelMedium, color = PPInk.Ink2)
        }
        if (card.critical) Text(stringResource(R.string.deadline_critical), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = PPInk.RedText, modifier = Modifier.padding(top = 4.dp))
    }
}

@Composable
private fun ProgressBar(percent: Int, colour: Color, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(PPInk.Line)) {
        Box(Modifier.fillMaxWidth(percent.coerceIn(0, 100) / 100f).height(6.dp).clip(CircleShape).background(colour))
    }
}

// MARK: - One deadline (iOS detail sheet), read only

@Composable
fun DeadlineDetailScreen(
    session: Session,
    shared: SessionDataViewModel,
    viewModel: DeadlinesViewModel,
    jobId: String,
    kind: String,
    deadlineId: String,
    onBack: () -> Unit,
    onOpenAudit: (auditId: String) -> Unit = {},
) {
    LaunchedEffect(session, jobId, kind) { viewModel.open(session, shared, jobId, kind) }
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    // iOS `attachmentCard`: the file opens in `InAppRemoteDocumentViewer` (noun "file"), with
    // `.fileReportContextMenu(FileReportTarget(surface: "deadline", …))` on its row (parity A24, A43).
    var viewing by rememberFileViewerRequest()
    val reports = rememberFileReports()
    var reporting by rememberFileReportTarget()
    CompositionLocalProvider(LocalFileReports provides reports) {
        DeadlineDetailContent(ui, deadlineId, onBack, onOpenFile = { viewing = it }, onReportFile = { reporting = it }, onOpenAudit = onOpenAudit)
    }
    viewing?.let { FileViewerDialog(it, onClose = { viewing = null }) }
    reporting?.let { FileReportDialog(it, session, reports, onClose = { reporting = null }) }
}

@Composable
internal fun DeadlineDetailContent(
    ui: DeadlinesUi,
    deadlineId: String,
    onBack: () -> Unit,
    onOpenFile: (FileViewerRequest) -> Unit = {},
    onReportFile: (FileReportTarget) -> Unit = {},
    onOpenAudit: (auditId: String) -> Unit = {},
) {
    val card = (ui as? DeadlinesUi.Ready)?.all?.firstOrNull { it.id == deadlineId }
    PPPage(
        title = card?.title ?: stringResource(R.string.deadline_title),
        tag = "deadline",
        onBack = onBack,
        subtitle = card?.let { listOf(it.dueText, it.dueDay).filter(String::isNotBlank).joinToString(" · ") },
        header = {
            // iOS `DLDetailHero`: the moved note under the due line when `movedNote` is not empty.
            card?.movedNote?.takeIf { it.isNotEmpty() }?.let { moved ->
                Text(moved, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = PPColor.OnNavyCaption, modifier = Modifier.padding(top = 6.dp).testTag("deadline.moved"))
            }
        },
    ) {
        stateItems(ui.pageState(), "deadline") {
            if (card == null) {
                item { EmptyCard(stringResource(R.string.deadline_not_found), "deadline.notFound") }
                return@stateItems
            }
            val (ink, tint) = toneColour(card.tone)
            item { GroupTitle(stringResource(R.string.deadline_progress_caps)) }
            item {
                PPCard(tag = "deadline.progress") {
                    Column(Modifier.padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.deadline_progress, card.progressPercent), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.ExtraBold, color = PPInk.Ink)
                            Spacer(Modifier.weight(1f))
                            Text(card.statusLabel, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = PPInk.textFor(ink), modifier = Modifier.clip(CircleShape).background(tint).padding(horizontal = 10.dp, vertical = 4.dp).testTag("deadline.status"))
                        }
                        ProgressBar(card.progressPercent, ink, Modifier.padding(top = 10.dp))
                        card.paceText?.let { pace ->
                            Text(
                                stringResource(R.string.deadline_pace, card.statusLabel, pace),
                                style = MaterialTheme.typography.bodySmall,
                                color = PPInk.Ink2,
                                modifier = Modifier.padding(top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(11.dp)).background(PPInk.AmberTint).padding(11.dp).testTag("deadline.pace"),
                            )
                        }
                    }
                }
            }
            item {
                PPCard(tag = "deadline.fields") {
                    InfoRow(stringResource(R.string.deadline_due), card.dueDay.ifBlank { null }, tag = "deadline.due")
                    if (card.startDay.isNotBlank()) InfoRow(stringResource(R.string.deadline_starts), card.startDay)
                    InfoRow(stringResource(R.string.deadline_location), card.location ?: stringResource(R.string.deadline_not_set), tag = "deadline.location")
                    InfoRow(stringResource(R.string.deadline_trade), card.trade ?: stringResource(R.string.deadline_not_set), tag = "deadline.trade")
                    InfoRow(
                        stringResource(R.string.deadline_responsible),
                        if (card.responsible.isEmpty()) stringResource(R.string.deadline_unassigned)
                        else card.responsible.joinToString(", ") + (card.company?.let { " · $it" } ?: ""),
                        tag = "deadline.responsible",
                    )
                    InfoRow(
                        stringResource(R.string.deadline_reminder),
                        card.reminderDays?.let { stringResource(R.string.deadline_reminder_days, it) } ?: stringResource(R.string.deadline_none),
                        tag = "deadline.reminder",
                    )
                }
            }
            if (card.hasAttachment) {
                item { GroupTitle(stringResource(R.string.deadline_attached_caps)) }
                item { AttachedCard(card, onOpenFile, onReportFile, onOpenAudit) }
            }
            card.scope?.let { scope ->
                item { GroupTitle(stringResource(R.string.deadline_scope)) }
                item { EmptyCard(scope, "deadline.scope") }
            }
        }
    }
}

/**
 * iOS `DLDeadlineDetailScreen.attachmentCard` ("Attached"): the file row ("File", the stored name or "Attached file") and
 * the site audit row ("Site audit", the stored title or "Attached site audit", with a chevron). The file opens in the
 * document viewer only when the rulebook gave a link ([DeadlineCardUi.fileLink]); a long press offers "Report a problem
 * with this file" on surface `deadline` when the rulebook allows it. The audit row opens that audit's page.
 */
@Composable
private fun AttachedCard(
    card: DeadlineCardUi,
    onOpenFile: (FileViewerRequest) -> Unit,
    onReportFile: (FileReportTarget) -> Unit,
    onOpenAudit: (String) -> Unit,
) {
    PPCard(tag = "deadline.attached") {
        if (card.hasFile) {
            // iOS `FileReportTarget(surface: "deadline", parentId: live.id, fileRef: live.fileURL ?? "", fileName: live.fileName ?? "")`.
            val report = FileReportTarget(DEADLINE_SURFACE, card.id, card.fileRef.orEmpty(), card.fileName.orEmpty())
            val menu = rememberFileReportMenu(report)
            val title = card.fileName ?: card.title
            val noun = stringResource(R.string.deadline_file_noun)
            Box {
                AttachedRow(
                    Icons.Rounded.Description, PPInk.Blue, stringResource(R.string.deadline_file),
                    card.fileName ?: stringResource(R.string.deadline_attached_file),
                    chevron = false, tag = "deadline.file", menu = menu,
                    onClick = card.fileLink?.let { link -> { onOpenFile(FileViewerRequest(link, title, noun)) } },
                )
                FileReportMenu(menu, "deadline.file", onReportFile)
            }
        }
        if (card.hasFile && card.siteAuditId != null) RowDivider(start = 50.dp)
        card.siteAuditId?.let { auditId ->
            AttachedRow(
                Icons.AutoMirrored.Rounded.Assignment, PPColor.Brand, stringResource(R.string.deadline_site_audit),
                card.siteAuditTitle ?: stringResource(R.string.deadline_attached_site_audit),
                chevron = true, tag = "deadline.siteAudit", menu = null,
                onClick = { onOpenAudit(auditId) },
            )
        }
    }
}

/** One row of the Attached card (iOS `DLFieldRow`): icon, label, value, and a chevron on a row that opens a page. */
@Composable
private fun AttachedRow(
    icon: ImageVector,
    tint: Color,
    label: String,
    value: String,
    chevron: Boolean,
    tag: String,
    menu: FileReportMenuState?,
    onClick: (() -> Unit)?,
) {
    val tap = when {
        menu != null -> Modifier.reportableClickable(menu, onClick)
        onClick != null -> Modifier.clickable(role = Role.Button, onClick = onClick)
        else -> Modifier
    }
    Row(tap.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp).testTag(tag), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = PPInk.Ink2)
            Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("$tag.value"))
        }
        if (chevron) Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = PPInk.Slate, modifier = Modifier.size(18.dp))
    }
}

/** iOS `FileReportTarget(surface: "deadline", …)`: the rulebook's `FILE_REPORT_SURFACES` code for a deadline's file. */
private const val DEADLINE_SURFACE = "deadline"

/** The menu's Deadlines row opens no job: iOS has deadlines only inside a job. */
@Composable
fun DeadlinesNoJob(onBack: () -> Unit) {
    PPPage(title = stringResource(R.string.deadlines_title), tag = "deadlines", onBack = onBack) {
        item { EmptyCard(stringResource(R.string.deadlines_pick_job), "deadlines.pickJob") }
        item { Spacer(Modifier.height(1.dp)) }
    }
}
