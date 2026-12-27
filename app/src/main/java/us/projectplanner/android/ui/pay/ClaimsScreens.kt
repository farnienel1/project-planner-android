package us.projectplanner.android.ui.pay

import android.content.ActivityNotFoundException
import android.net.Uri
import android.text.format.Formatter
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Notes
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.HowToReg
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Payments
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.ui.components.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.R
import us.projectplanner.android.data.ClaimReportRow
import us.projectplanner.android.data.ClaimRow
import us.projectplanner.android.data.PayeClaimActions
import us.projectplanner.android.data.PayeClaims
import us.projectplanner.android.data.PendingClaimEvidence
import us.projectplanner.android.data.PersonalAuditView
import us.projectplanner.android.data.SavedReports
import us.projectplanner.android.data.SiteState
import us.projectplanner.android.data.UploadSource
import us.projectplanner.android.rulebook.PayePagesCopy
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.applock.ShareOnceUnlocked
import us.projectplanner.android.ui.components.EmptyCard
import us.projectplanner.android.ui.components.IconTile
import us.projectplanner.android.ui.components.LocalPhoneOnline
import us.projectplanner.android.ui.components.NotReadCard
import us.projectplanner.android.ui.components.OvertimeTile
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.components.RulesUnavailableRow
import us.projectplanner.android.ui.components.FormWindow
import us.projectplanner.android.ui.components.SaidUnderThePage
import us.projectplanner.android.ui.components.ServerWaitNote
import us.projectplanner.android.ui.components.StatusPill
import us.projectplanner.android.ui.components.spokenAsChosen
import us.projectplanner.android.ui.components.spokenFor
import us.projectplanner.android.ui.components.stateItems
import us.projectplanner.android.ui.dates.OrganizationCalendar
import us.projectplanner.android.ui.dates.OrganizationDayPickerDialog
import us.projectplanner.android.ui.files.PreparingLine
import us.projectplanner.android.ui.files.copyPicked
import us.projectplanner.android.ui.files.pickedFacts
import us.projectplanner.android.ui.files.rememberFilledForm
import us.projectplanner.android.ui.files.rememberPhonePicker
import us.projectplanner.android.ui.nav.Page
import us.projectplanner.android.ui.pay.claims.Approver
import us.projectplanner.android.ui.pay.claims.ClaimCard
import us.projectplanner.android.ui.pay.claims.ClaimFormActions
import us.projectplanner.android.ui.pay.claims.ClaimFormController
import us.projectplanner.android.ui.pay.claims.ClaimFormUi
import us.projectplanner.android.ui.pay.claims.ClaimNotice
import us.projectplanner.android.ui.pay.claims.ClaimWords
import us.projectplanner.android.ui.pay.claims.ClaimsUi
import us.projectplanner.android.ui.site.BarPill
import us.projectplanner.android.ui.site.PersonalSiteAuditCreateDialog
import us.projectplanner.android.ui.theme.PPFamily
import us.projectplanner.android.ui.viewer.FileViewerDialog
import us.projectplanner.android.ui.viewer.FileViewerRequest
import us.projectplanner.android.ui.viewer.rememberFileViewerRequest
import us.projectplanner.android.ui.viewer.shareViewerFile

// A69 price work and expenses (iOS `PayeClaimsRangeView`, `PayeClaimDetailSheet`, `AddPayeClaimSheet`,
// `ClaimEvidenceEditor`, `PersonalSiteAuditPickerSheet`, `PayeClaimsPastPayrunsView`'s saved reports). Every rule and
// rule word is the rulebook's, through [ClaimsController] / [ClaimFormController]; these only draw them.

/** What the claim list can do. All no-ops by default (read only). */
data class ClaimActions(
    val onOpen: (String) -> Unit = {},
    val onDecide: (String, String) -> Unit = { _, _ -> },
    val onApprove: () -> Unit = {},
    val onAdd: () -> Unit = {},
    val onGenerate: () -> Unit = {},
    val onRetryWords: () -> Unit = {},
    /** Opens a file of a self-employed person's timesheet entry. */
    val onViewFile: (FileViewerRequest) -> Unit = {},
)

/** The rulebook's claim words for [kind], loaded once; [retry] asks again. */
@Composable
private fun rememberClaimWords(vm: PayViewModel, kind: String): Pair<PageState<ClaimWords>, () -> Unit> {
    var attempt by remember { mutableIntStateOf(0) }
    val words by produceState<PageState<ClaimWords>>(PageState.Loading, kind, attempt) {
        value = vm.claimWords(kind)?.let { PageState.Ready(it) } ?: PageState.RulesUnavailable
    }
    return words to { attempt += 1 }
}

/**
 * [now], or while the page is [loading] what it was before, for the same [key]. The page reads its lists again whenever the
 * people or the organisation document change: an open form stays, so a photo being added to it is not lost (known issue #632).
 */
@Composable
internal fun <T : Any> keptWhileLoading(key: String, loading: Boolean, now: T?): T? {
    val last = remember(key) { mutableListOf<T>() }
    if (!loading) {
        last.clear()
        now?.let(last::add)
    }
    return if (loading) last.firstOrNull() else now
}

/** The Price work / Expenses page of one person and range, with its sheets. */
@Composable
internal fun PayeClaimsRoute(vm: PayViewModel, page: Page, person: String, onBack: () -> Unit) {
    val kind = page.arg("kind") ?: "priceWork"
    val start = page.arg("start").orEmpty()
    val end = page.arg("end").orEmpty()
    val key = "claims|$person|$kind|$start|$end"
    val state by vm.state(key) { it.claims(person, kind, start, end) }.collectAsStateWithLifecycle()
    val controller = remember(key) { vm.claims(key) }
    vm.shows(page.visit, key)
    val ui by controller.ui.collectAsStateWithLifecycle()
    val (words, retryWords) = rememberClaimWords(vm, kind)
    val claims = (state as? PageState.Ready)?.value
    val ready = (words as? PageState.Ready)?.value
    var openId by rememberSaveable(key) { mutableStateOf<String?>(null) }
    // The form lives in the view model (by page), so it and a save in progress survive rotation and the camera.
    val form = keptWhileLoading(key, state == PageState.Loading, claims?.let { vm.claimForm(key, kind, it) })
    val online by controller.online.collectAsStateWithLifecycle()
    LaunchedEffect(online) {
        controller.refreshGates()
        form?.refreshGate()
    }
    // The ranges page's Add tile opens this page with the form open, once (iOS `openAdd`, `didOpenAdd`).
    var addOpened by rememberSaveable(key) { mutableStateOf(false) }
    val opensAdd = page.arg("add") != null && !addOpened && form != null && ready != null && claims?.writable == true
    LaunchedEffect(opensAdd) {
        if (opensAdd) {
            addOpened = true
            form?.open(null)
        }
    }
    // Android closed the app with the form open (behind the camera, say): it opens again as it was.
    val filled = rememberFilledForm(key) { form?.filled() }
    LaunchedEffect(form, claims?.writable) { if (form != null && claims?.writable == true) filled.take()?.let(form::reopen) }
    var viewing by rememberFileViewerRequest()
    // The review plan is made again whenever the claims change (iOS makes it on every draw).
    LaunchedEffect(claims) { claims?.let(controller::claimsChanged) }

    PayeClaimsContent(
        state, kind, onBack, words, ui,
        ClaimActions(
            onOpen = { openId = it },
            onDecide = { id, decision -> claims?.let { controller.decide(it, id, decision) } },
            onApprove = { claims?.let(controller::approve) },
            onAdd = { form?.open(null) },
            onGenerate = { if (claims != null && ready != null) controller.generate(claims, kind, start, end, ready) },
            onRetryWords = retryWords,
            onViewFile = { viewing = it },
        ),
    )
    viewing?.let { FileViewerDialog(it) { viewing = null } }
    ShareWhenReady(ui.share?.file, ui.share?.mimeType, controller::shared)
    val item = claims?.items?.firstOrNull { it.text("id") == openId }
    val row = claims?.rows?.firstOrNull { it.id == openId }
    if (claims != null && item != null && row != null && ready != null) {
        ClaimDetailDialog(
            row, item, ready, ui, kind != "expense",
            onEdit = {
                openId = null
                form?.open(item)
            },
            onAskDelete = { controller.askDelete(row.id) },
            onCancelDelete = controller::cancelDelete,
            onDelete = { controller.delete(claims, kind) { openId = null } },
            onClose = { openId = null },
        )
    }
    if (form != null && ready != null) ClaimFormRoute(vm, form, kind, ready, onClose = form::close)
}

@Composable
internal fun PayeClaimsContent(
    state: PageState<PayeClaims>,
    kind: String,
    onBack: () -> Unit,
    words: PageState<ClaimWords> = PageState.Loading,
    ui: ClaimsUi = ClaimsUi(),
    actions: ClaimActions = ClaimActions(),
) {
    val title = stringResource(if (kind == "expense") R.string.pay_expenses else R.string.pay_price_work_tile)
    val ready = (words as? PageState.Ready)?.value
    // Some items may be missing: said in the total's place. Without a signal the phone's own copy stands as it is, under "Last updated".
    val missing = (state as? PageState.Ready)?.value?.missing.takeUnless { it == NotRead.WAITING && !LocalPhoneOnline.current }
    PPPage(
        plainBar = true,
        title = title,
        tag = "pay.claims",
        onBack = onBack,
        subtitle = (state as? PageState.Ready)?.value?.let { "${it.personName} · ${it.rangeTitle}" },
    ) {
        val unread = (state as? PageState.Ready)?.unread ?: missing
        stateItems(state, "pay.claims", saysUnread = true) { claims ->
            val payFailed = claims.payFailed
            when {
                !claims.visible -> item { ClaimNote(stringResource(R.string.pay_claims_cannot_see, title.lowercase()), "pay.claims.cannotSee") }
                payFailed != null -> item { ClaimNote(payFailedText(payFailed, claims.personName), "pay.claims.payFailed") }
                !claims.paye -> {
                    claims.timesheets?.let { timesheetClaimItems(it, ready?.emptyMessage, ready?.legacyReceiptNote, missing, actions.onViewFile) }
                    // Only an empty page and the note on an old receipt need the words.
                    if (words == PageState.RulesUnavailable && claims.timesheets?.let { t -> !t.failed && (t.rows.isEmpty() || t.rows.any { it.receiptOnlyNoted }) } == true) {
                        item { RulesUnavailableRow("pay.claims.words", actions.onRetryWords) }
                    }
                }
                else -> {
                    claims.rows.forEach { row ->
                        item { ClaimRowCard(row, claims.reviewer && !ui.busy, ui.decisions[row.id], ui.outcomeLabels[row.id], actions) }
                    }
                    if (unread != null) {
                        item { NotReadCard(unread, "pay.claims") }
                    } else if (claims.rows.isEmpty()) {
                        ready?.let { item { EmptyCard(it.emptyMessage, "pay.claims.empty") } }
                    }
                    claims.total?.takeIf { claims.rows.isNotEmpty() && unread == null }?.let { item { ClaimNote(stringResource(R.string.pay_claims_total, it), "pay.claims.total", PPInk.Ink) } }
                    // Not while some were not read: there may be more of them.
                    claims.laterText?.takeIf { unread == null }?.let { item { ClaimNote(it, "pay.claims.later", PPInk.Ink2) } }
                    if (!claims.writable) {
                        item {
                            ClaimNote(
                                stringResource(if (claims.reviewer) R.string.pay_claims_adds_themselves_review else R.string.pay_claims_adds_themselves, claims.personName),
                                "pay.claims.help", PPInk.Ink2,
                            )
                        }
                    }
                    if (words == PageState.RulesUnavailable && (claims.writable || claims.reviewer || claims.rows.isEmpty())) {
                        item { RulesUnavailableRow("pay.claims.words", actions.onRetryWords) }
                    }
                    if (ready != null && claims.reviewer && claims.rows.isNotEmpty()) {
                        item {
                            Button(onClick = actions.onApprove, enabled = ui.canApprove && claims.missing == null, colors = greenButton(), modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).testTag("payeClaims.list.approve")) {
                                Text(ready.approveLabel)
                            }
                        }
                    }
                    if (ready != null && claims.writable) {
                        item {
                            OutlinedButton(onClick = actions.onAdd, enabled = !ui.busy && PayeClaimActions.SAVE !in ui.blocked, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).testTag("payeClaims.list.add")) {
                                Text(ready.addLabel)
                            }
                        }
                        item {
                            Button(onClick = actions.onGenerate, enabled = claims.reportReady && claims.missing == null && !ui.busy && PayeClaimActions.REPORT !in ui.blocked, colors = greenButton(), modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).testTag("payeClaims.list.generate")) {
                                Text(if (ui.busy) stringResource(R.string.pay_claims_making_report) else ready.generateLabel)
                            }
                        }
                    }
                    ui.offlineMessage?.takeIf { claims.writable || claims.reviewer }?.let { item { ClaimNote(it, "pay.claims.offline", PPInk.Ink2) } }
                    ui.notice?.let { notice -> item { NoticeRow(notice, "pay.claims.notice") } }
                }
            }
        }
    }
}

/** iOS's Approve and Generate report: green with white words, grey while there is nothing to do. */
@Composable
private fun greenButton() = ButtonDefaults.buttonColors(containerColor = PPInk.GreenFill, contentColor = Color.White)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ClaimRowCard(row: ClaimRow, review: Boolean, decision: String?, outcome: String?, actions: ClaimActions) {
    PPCard(modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp), tag = "pay.claims.row.${row.id}", onClick = { actions.onOpen(row.id) }) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(row.title, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, modifier = Modifier.weight(1f))
                Text(row.figure, fontWeight = FontWeight.Bold, color = PPInk.Ink, modifier = Modifier.testTag("pay.claims.row.${row.id}.figure"))
            }
            val subtitle = listOf(row.subtitle, row.evidenceText).filter(String::isNotBlank).joinToString(" · ")
            if (subtitle.isNotBlank()) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
            // Side by side as on the iPhone where there is room; else ✕ and ✓ go under the words, never squeezed out by them.
            FlowRow(
                Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                val (colour, tint) = when (row.reviewState) {
                    "approved" -> PPInk.Green to PPInk.GreenTint
                    "rejected" -> PPInk.Red to PPInk.RedTint
                    else -> PPInk.Amber to PPInk.AmberTint
                }
                StatusPill(row.reviewLabel, colour, tint, Modifier.testTag("pay.claims.row.${row.id}.state"))
                decision?.let {
                    Text(
                        stringResource(if (it == "approved") R.string.pay_claims_ticked else R.string.pay_claims_crossed),
                        style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.testTag("pay.claims.row.${row.id}.decision"),
                    )
                }
                outcome?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.AmberText, fontWeight = FontWeight.SemiBold) }
                if (review) {
                    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End) {
                        IconButton(onClick = { actions.onDecide(row.id, "rejected") }, modifier = Modifier.spokenAsChosen(decision == "rejected").testTag("pay.claims.row.${row.id}.reject")) {
                            Icon(Icons.Rounded.Close, contentDescription = spokenFor(stringResource(R.string.pay_claims_reject_item), row.title), tint = PPInk.Red)
                        }
                        IconButton(onClick = { actions.onDecide(row.id, "approved") }, modifier = Modifier.spokenAsChosen(decision == "approved").testTag("pay.claims.row.${row.id}.approve")) {
                            Icon(Icons.Rounded.Check, contentDescription = spokenFor(stringResource(R.string.pay_claims_approve_item), row.title), tint = PPInk.Green)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ClaimNote(text: String, tag: String, colour: Color = PPInk.Ink2) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = PPInk.textFor(colour), modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp).testTag(tag))
}

/** The picks a form came back without after Android closed the app (known issue #810). */
@Composable
internal fun PicksGone(count: Int, tag: String) {
    if (count > 0) ClaimNote(pluralStringResource(R.plurals.files_picked_gone, count, count), tag, PPInk.Red)
}

@Composable
private fun NoticeRow(notice: ClaimNotice, tag: String) {
    when (notice) {
        is ClaimNotice.Text -> ClaimNote(notice.message, tag, PPInk.Ink)
        ClaimNotice.Failed -> ClaimNote(stringResource(R.string.pay_claims_failed), tag, PPInk.Red)
        ClaimNotice.PdfFailed -> ClaimNote(stringResource(R.string.viewer_cannot_open), tag, PPInk.Red)
        is ClaimNotice.RulesUnavailable -> RulesUnavailableRow(tag, notice.retry)
        is ClaimNotice.WaitingForServer -> ServerWaitNote(notice.state, tag, Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
    }
}

/** Opens the share sheet once for [file] (a report PDF in the viewer folder), then reports it handed over. */
@Composable
private fun ShareWhenReady(file: File?, mimeType: String?, onShared: () -> Unit) {
    val context = LocalContext.current
    ShareOnceUnlocked(file) {
        if (mimeType != null) {
            shareViewerFile(context, it, mimeType)
            onShared()
        }
    }
}

// MARK: - Detail

@Composable
private fun ClaimDetailDialog(
    row: ClaimRow,
    item: JsonObject,
    words: ClaimWords,
    ui: ClaimsUi,
    priceWork: Boolean,
    onEdit: () -> Unit,
    onAskDelete: () -> Unit,
    onCancelDelete: () -> Unit,
    onDelete: () -> Unit,
    onClose: () -> Unit,
) {
    var viewing by rememberFileViewerRequest()
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        PPPage(
            systemBar = true, title = row.title, tag = "pay.claims.detail", onBack = onClose, subtitle = row.figure,
            // iOS's bar says "Price work" or "Expense"; the claim's own title is the first line of the content.
            systemBarTitle = stringResource(if (priceWork) R.string.pay_claims_detail_bar_price_work else R.string.pay_claims_detail_bar_expense),
        ) {
            item {
                PPCard(modifier = Modifier.padding(16.dp), tag = "pay.claims.detail.card") {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (row.subtitle.isNotBlank()) Text(row.subtitle, color = PPInk.Ink2)
                        item.text("details")?.takeIf(String::isNotBlank)?.let { Text(it, color = PPInk.Ink) }
                        StatusPill(row.reviewLabel, PPInk.Ink2, PPInk.Page)
                    }
                }
            }
            item { Text(words.evidenceHeading, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 20.dp)) }
            val evidence = (item["evidence"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
            if (evidence.isEmpty()) {
                item { ClaimNote(item.text("receiptName")?.takeIf(String::isNotBlank)?.let { words.legacyReceiptNote } ?: words.noEvidence, "pay.claims.detail.noEvidence") }
            }
            evidence.forEachIndexed { i, entry ->
                item {
                    EvidenceLine(evidenceName(entry), "pay.claims.detail.evidence.$i", icon = evidenceIcon(entry.text("kind"))) {
                        entry.text("path")?.let { viewing = evidenceRequest(it) }
                    }
                }
            }
            if (row.editable) {
                item {
                    Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        val offline = PayeClaimActions.SAVE in ui.blocked
                        OutlinedButton(onClick = onEdit, enabled = !ui.busy && !offline, modifier = Modifier.weight(1f).testTag("pay.claims.detail.edit")) { Text(words.editLabel) }
                        OutlinedButton(onClick = onAskDelete, enabled = !ui.busy && !offline, modifier = Modifier.weight(1f).testTag("pay.claims.detail.delete")) {
                            Text(if (ui.busy) stringResource(R.string.pay_claims_deleting) else words.deleteLabel, color = PPInk.RedText)
                        }
                    }
                }
            }
            if (row.editable) ui.blocked[PayeClaimActions.SAVE]?.let { item { ClaimNote(it, "pay.claims.detail.offline", PPInk.Ink2) } }
            ui.notice?.let { notice -> item { NoticeRow(notice, "pay.claims.detail.notice") } }
        }
    }
    if (ui.confirmDelete == row.id) {
        AlertDialog(
            onDismissRequest = onCancelDelete,
            text = { Text(words.deleteConfirm) },
            confirmButton = { TextButton(onClick = onDelete, modifier = Modifier.testTag("pay.claims.detail.deleteConfirm")) { Text(words.deleteLabel, color = PPInk.RedText) } },
            dismissButton = { TextButton(onClick = onCancelDelete) { Text(stringResource(R.string.pay_claims_keep_it)) } },
        )
    }
    viewing?.let { FileViewerDialog(it) { viewing = null } }
}

/** iOS's symbols: a photo, a checklist for a personal site audit, else a document. */
private fun evidenceIcon(kind: String?): ImageVector = when (kind) {
    "photo" -> Icons.Rounded.Image
    "personalSiteAudit" -> Icons.Rounded.Checklist
    else -> Icons.Rounded.Description
}

/** iOS `ClaimEvidenceEditor` and `PendingPayeClaimEvidence`: amber for a site audit, purple for a photo, blue for a file. */
private fun evidenceFamily(kind: String?): PPFamily = when (kind) {
    "photo" -> PPFamily.People
    "personalSiteAudit" -> PPFamily.Trade
    else -> PPFamily.Plan
}

/** What a picked piece of evidence is, under its name (iOS `PendingPayeClaimEvidence.typeText`). */
@Composable
private fun pendingEvidenceText(piece: PendingClaimEvidence): String {
    if (piece.kind == "personalSiteAudit") return stringResource(R.string.pay_claims_pending_audit)
    val context = LocalContext.current
    val size = remember(piece) { Formatter.formatShortFileSize(context, piece.source.file.length()) }
    return stringResource(if (piece.kind == "photo") R.string.pay_claims_pending_photo else R.string.pay_claims_pending_pdf, size)
}

@Composable
private fun EvidenceLine(name: String, tag: String, trailing: String? = null, icon: ImageVector = Icons.Rounded.Description, family: PPFamily? = null, onRemove: (() -> Unit)? = null, onOpen: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().let { if (onOpen != null) it.clickable(onClick = onOpen) else it }.padding(horizontal = 20.dp, vertical = 8.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // A file the picker gave no name shows no name line, as compliance does (the stored name comes from
        // `payeClaimEvidenceWriteFields`); the icon then says "File" so the row is never silent.
        val spoken = if (name.isBlank()) stringResource(R.string.task_file) else null
        // On the form a 34-point tile, as iOS `ClaimEvidenceEditor` rows (ClaimEvidenceEditor.swift:223–227).
        if (family != null) Box(Modifier.semantics { spoken?.let { contentDescription = it } }) { IconTile(icon, family, size = 34.dp) }
        else Icon(icon, contentDescription = spoken, tint = PPInk.Ink3)
        Column(Modifier.weight(1f).padding(start = 10.dp)) {
            if (name.isNotBlank()) Text(name, color = PPInk.Ink)
            trailing?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2) }
        }
        onRemove?.let {
            TextButton(onClick = it, modifier = Modifier.testTag("$tag.remove")) { Text(stringResource(R.string.pay_claims_remove), color = PPInk.RedText) }
        }
    }
}

// MARK: - Add / Edit

@Composable
internal fun ClaimFormRoute(
    vm: PayViewModel, form: ClaimFormController, kind: String, words: ClaimWords, onClose: () -> Unit,
    /** Set for a timesheet's price work or expense; null for a PAYE claim. */
    timesheet: OwnEntryFormLook? = null,
) {
    val ui by form.ui.collectAsStateWithLifecycle()
    val current = ui ?: return
    LaunchedEffect(current.done) { if (current.done) onClose() }
    var pickingAudit by rememberSaveable { mutableStateOf(false) }
    var viewing by rememberFileViewerRequest()
    val copyFailed = stringResource(R.string.pay_claims_audit_copy_failed)
    ClaimFormDialog(current, kind, words, form, vm::claimFolder, onClose, onPickAudit = { pickingAudit = true }, onOpen = { viewing = it }, timesheet = timesheet)
    if (pickingAudit) {
        AuditPickerDialog(vm, words, onClose = { pickingAudit = false }) { audit ->
            pickingAudit = false
            form.pickerOpened()
            // The audit's frozen copy is made now (iOS makes it on Add) and checked like any other file.
            // Save waits while the copy is drawn and checked (#179 review).
            form.addEvidence { refused ->
                val file = vm.auditCopy().make(audit.audit)
                if (file == null) refused(copyFailed)
                file?.let { PendingClaimEvidence(UploadSource(it, it.name, "application/pdf", photo = false), audit.title, "personalSiteAudit", audit.audit) }
            }
        }
    }
    viewing?.let { FileViewerDialog(it) { viewing = null } }
}

/**
 * One approver in the claim form (iOS `Picker("Approved by (required)")`): one radio button named by the approver's
 * line, so TalkBack reads "<name> (<level>), Radio button, selected", and the whole row is the tap target, 48 dp at
 * least. Before, the radio button had no name and the row was a second, role-less tap target.
 */
@Composable
internal fun ClaimApproverRow(label: String, selected: Boolean, tag: String, enabled: Boolean = true, onPick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onPick)
            .padding(horizontal = 12.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null, enabled = enabled)
        Text(label)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ClaimFormDialog(
    ui: ClaimFormUi,
    kind: String,
    words: ClaimWords,
    form: ClaimFormActions,
    claimFolder: () -> File,
    onClose: () -> Unit,
    onPickAudit: () -> Unit,
    onOpen: (FileViewerRequest) -> Unit,
    timesheet: OwnEntryFormLook? = null,
) {
    val priceWork = kind == "priceWork"
    val context = LocalContext.current
    // What is copied outlives this page, so it never holds on to it.
    val app = context.applicationContext
    val unreadable = stringResource(R.string.pay_claims_file_unreadable)
    val noCamera = stringResource(R.string.pay_claims_no_camera)
    // The camera's file is kept across the activity being recreated while the camera is open.
    var cameraPath by rememberSaveable { mutableStateOf<String?>(null) }
    val photoNumber = ui.evidenceCount + 1
    val photoName = stringResource(R.string.pay_claims_photo_name, photoNumber)

    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
        val shot = cameraPath?.let(::File)
        cameraPath = null
        if (shot == null) return@rememberLauncherForActivityResult
        if (!taken) {
            shot.delete()
            return@rememberLauncherForActivityResult
        }
        // Save waits from here until the photo is in (#179 review: a photo taken just before Save was lost).
        form.addEvidence { refused ->
            // Out of the viewer's swept folder into the claim picks' own (the form redraws it once checked).
            val file = withContext(Dispatchers.IO) {
                if (shot.length() <= 0) null
                else File(claimFolder(), shot.name).takeIf { shot.renameTo(it) || runCatching { shot.copyTo(it, overwrite = true); shot.delete() }.isSuccess }
            }
            if (file == null) refused(unreadable)
            // A camera photo is JPEG: its name gives `uploadFileExtension` "jpg"; the bytes are checked by `uploadAllowed`.
            file?.let { PendingClaimEvidence(UploadSource(it, "${it.nameWithoutExtension}.jpg", null, photo = true), photoName, "photo") }
        }
    }
    fun adopt(uri: Uri?, photo: Boolean) {
        uri ?: return
        // Save waits from here until the pick is in (#179 review), the copy included.
        form.addEvidence { refused ->
            val picked = pickedFacts(app, uri)
            if (picked == null) {
                refused(unreadable)
                return@addEvidence null
            }
            // The picker's size first: a file over the cap is refused before it is copied.
            if (picked.size != null && !form.mayCopy(picked.name, picked.type, picked.size)) return@addEvidence null
            // The form redraws a photo once the rulebook has read its type.
            // A file the picker gives no name keeps an empty name: `payeClaimEvidenceWriteFields` then names it.
            val copied = copyPicked(app, uri, claimFolder, "claim", picked.name)
            if (copied == null) refused(unreadable)
            copied?.let {
                PendingClaimEvidence(
                    UploadSource(it, picked.name, picked.type, photo),
                    if (photo) photoName else picked.name,
                    if (photo) "photo" else "file",
                )
            }
        }
    }
    val photos = rememberPhonePicker(ActivityResultContracts.PickVisualMedia()) { adopt(it, photo = true) }
    val files = rememberPhonePicker(ActivityResultContracts.OpenDocument()) { adopt(it, photo = false) }

    val title = when {
        timesheet != null -> timesheet.title
        ui.editing != null -> stringResource(if (priceWork) R.string.pay_claims_edit_price_work else R.string.pay_claims_edit_expense)
        else -> words.addLabel
    }
    // Back and Cancel close the form; during a PAYE claim's save that cancels the upload (the editor deletes what it uploaded).
    // A timesheet entry's save, once sent, goes on without the form and may take the signature off, so there is no way out
    // while it runs (iOS `TimesheetMoneyEntrySheet`: no back button, Cancel `.disabled(saving != nil)`).
    val mayLeave = timesheet == null || ui.saving == null
    FormWindow({ if (mayLeave) onClose() }) {
        // iOS says a save that did not go through at the end of the form. Under it here: in sight from the Add / Save in the bar too.
        SaidUnderThePage(ui.notice?.let { { NoticeRow(it, "pay.claims.form.notice") } }) {
            // iOS `AddPayeClaimSheet`'s toolbar: Cancel, the title, and Add / Save, on exactly when the button at the bottom is.
            val bar = timesheet == null
            PPPage(
                plainBar = true, title = title, tag = "pay.claims.form", onBack = onClose.takeIf { mayLeave && !bar },
                leading = if (bar) ({ BarPill(stringResource(R.string.pay_claims_cancel), "pay.claims.form.cancel", onClick = onClose) }) else null,
                actions = {
                    if (bar) BarPill(stringResource(if (ui.editing != null) R.string.pay_claims_save else R.string.pay_claims_add), "pay.claims.form.saveTop", ui.canSave, onClick = form::save)
                },
            ) {
                if (ui.approvers == null || ui.evidenceMax == null) {
                    // Asked again with what was typed and picked still there: a form brought back must not lose it here.
                    item { RulesUnavailableRow("pay.claims.form", form::startAgain) }
                    return@PPPage
                }
                // The one this page was left with is still on its way: the form comes, or closes, once it is over.
                if (ui.waitsForEarlier) {
                    val wait = ui.earlierWait
                    item {
                        if (wait != null) NoticeRow(ClaimNotice.WaitingForServer(wait), "pay.claims.form.waits")
                        else ClaimNote(stringResource(if (ui.editing != null || timesheet != null) R.string.pay_claims_saving else R.string.pay_claims_adding), "pay.claims.form.waits", PPInk.Ink2)
                    }
                    return@PPPage
                }
                // Said before anything is typed, and again beside Save. The row is always there: one that comes and goes with the
                // signal takes the keyboard from the field being typed in.
                item { ui.offlineMessage?.let { ClaimNote(it, "pay.claims.form.offlineTop", PPInk.Ink2) } }
                // The Add / Save in the bar is in sight before anything below is: a receipt that is gone is said here first.
                if (bar && ui.picksGone > 0) item { PicksGone(ui.picksGone, "pay.claims.form.goneTop") }
                if (timesheet != null) ownEntryFields(ui, priceWork, words, form) else claimFields(ui, ui.approvers, priceWork, words, form)
                item { FormCard(words.formEvidenceHeading, Icons.Rounded.AttachFile, PPFamily.Trade, "pay.claims.form.card.evidence") {
                    ui.kept.forEachIndexed { i, entry ->
                        val audit = entry.text("kind") == "personalSiteAudit"
                        EvidenceLine(
                            entry.text("name").orEmpty(), "pay.claims.form.kept.$i",
                            trailing = stringResource(if (audit) R.string.pay_claims_audit_copy_saved else R.string.pay_claims_saved_tap),
                            icon = evidenceIcon(entry.text("kind")), family = evidenceFamily(entry.text("kind")),
                            // Always, as iOS's `ClaimEvidenceEditor` rows (`ClaimEvidenceEditor.swift:51–54`; owner 14 Dec).
                            onRemove = { form.removeKept(entry) },
                            onOpen = { entry.text("path")?.let { onOpen(evidenceRequest(it)) } },
                        )
                    }
                    ui.pending.forEachIndexed { i, piece ->
                        EvidenceLine(
                            piece.label, "pay.claims.form.pending.$i",
                            trailing = pendingEvidenceText(piece),
                            icon = evidenceIcon(piece.kind), family = evidenceFamily(piece.kind),
                            // Always, as iOS (`ClaimEvidenceEditor.swift:55–59`; owner 14 Dec).
                            onRemove = { form.removePending(piece) },
                        )
                    }
                    if (ui.evidenceCount == 0) ClaimNote(words.noEvidence, "pay.claims.form.noEvidence", PPInk.Ink2)
                    if (ui.evidenceMax != null && ui.evidenceCount >= ui.evidenceMax) ClaimNote(words.evidenceLimit, "pay.claims.form.limit", PPInk.Ink2)
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = {
                                // The camera writes into the viewer folder (its FileProvider); the photo is moved out once taken.
                                val file = File(File(context.cacheDir, "viewer").apply { mkdirs() }, "claim-photo-${UUID.randomUUID()}.jpg")
                                cameraPath = file.path
                                form.pickerOpened()
                                try {
                                    camera.launch(FileProvider.getUriForFile(context, "${context.packageName}.viewerfiles", file))
                                } catch (e: ActivityNotFoundException) {
                                    cameraPath = null
                                    form.evidenceRefused(noCamera)
                                }
                            }, enabled = ui.canAddEvidence, modifier = Modifier.weight(1f).testTag("pay.claims.form.takePhoto")) { Text(words.takePhoto) }
                            OutlinedButton(onClick = { form.pickerOpened(); photos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, enabled = ui.canAddEvidence, modifier = Modifier.weight(1f).testTag("pay.claims.form.choosePhoto")) { Text(words.choosePhoto) }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = onPickAudit, enabled = ui.canAddEvidence, modifier = Modifier.weight(1f).testTag("pay.claims.form.addSiteAudit")) { Text(words.addSiteAudit) }
                            OutlinedButton(onClick = { form.pickerOpened(); files.launch(arrayOf("application/pdf", "image/*")) }, enabled = ui.canAddEvidence, modifier = Modifier.weight(1f).testTag("pay.claims.form.addFile")) { Text(words.addFile) }
                        }
                    }
                    if (ui.addingEvidence > 0) PreparingLine("pay.claims.form.coming", start = 16.dp, form::stopWaiting)
                    // iOS's card: the fields, the note, then what is wrong.
                    ClaimNote(words.evidenceHelp, "pay.claims.form.evidenceHelp", PPInk.Ink2)
                    if (timesheet != null) FieldError(ui.check.errors.evidence?.takeIf { ui.started }, "pay.claims.form.evidence.missing")
                    ui.evidenceError?.let { ClaimNote(it, "pay.claims.form.evidenceError", PPInk.Red) }
                    PicksGone(ui.picksGone, "pay.claims.form.evidence.gone")
                    // As iOS: a file that could not be added comes before the rulebook's own words about the evidence.
                    if (timesheet == null && ui.evidenceError == null) CardError(ui, words, ClaimCard.EVIDENCE)
                    // An evidence check with no rulebook answer stays on the Evidence card, never the form's notice (#179 review);
                    // Try again works while saving or waiting too, as Add evidence (iOS never turns it off).
                    ui.evidenceRetry?.let { retry ->
                        RulesUnavailableRow("pay.claims.form.evidence", retry)
                    }
                } }
                if (ui.reviewed && timesheet == null) item { ClaimNote(words.editReviewNote, "pay.claims.form.editNote", PPInk.Ink2) }
                // A timesheet's entry says what is missing under each field instead.
                if (timesheet == null) item { CardError(ui, words, null) }
                if (ui.draftUnavailable) item { RulesUnavailableRow("pay.claims.form.check", onRetry = { form.edit { it } }) }
                ui.offlineMessage?.let { item { ClaimNote(it, "pay.claims.form.offline", PPInk.Ink2) } }
                // Beside Save too: the Evidence card can be out of sight there.
                if (ui.picksGone > 0) item { PicksGone(ui.picksGone, "pay.claims.form.gone") }
                item {
                    Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (!bar) OutlinedButton(onClick = onClose, enabled = mayLeave, modifier = Modifier.weight(1f).testTag("pay.claims.form.cancel")) {
                            Text(stringResource(R.string.pay_claims_cancel))
                        }
                        Button(onClick = form::save, enabled = ui.canSave, modifier = Modifier.weight(1f).testTag("pay.claims.form.save")) {
                            val saving = ui.saving
                            Text(
                                when {
                                    saving != null && saving.first < saving.second -> stringResource(R.string.pay_claims_uploading, saving.first + 1, saving.second)
                                    saving != null -> stringResource(if (ui.editing != null || timesheet != null) R.string.pay_claims_saving else R.string.pay_claims_adding)
                                    ui.editing != null -> timesheet?.saveChanges ?: words.saveChangesLabel
                                    timesheet != null -> stringResource(if (priceWork) R.string.pay_entry_save_price_work else R.string.pay_entry_save_expense)
                                    else -> words.addLabel
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

/** A PAYE claim's own fields (iOS `AddPayeClaimSheet`): details, days, the approver and the amount. */
private fun LazyListScope.claimFields(ui: ClaimFormUi, approvers: List<Approver>, priceWork: Boolean, words: ClaimWords, form: ClaimFormActions) {
    item { FormCard(stringResource(R.string.pay_claims_details), Icons.AutoMirrored.Rounded.Notes, PPFamily.Plan, "pay.claims.form.card.details") {
        FormField(stringResource(if (priceWork) R.string.pay_claims_price_work_name else R.string.pay_claims_expense_name), ui.fields.title, "pay.claims.form.title") { v -> form.edit { it.copy(title = v) } }
        FormField(stringResource(R.string.pay_claims_description), ui.fields.details, "pay.claims.form.details", singleLine = false, hint = stringResource(R.string.pay_claims_optional)) { v -> form.edit { it.copy(details = v) } }
        FormField(if (priceWork) stringResource(R.string.pay_entry_job_number_required) else words.jobNumberLabel, ui.fields.jobNumber, "pay.claims.form.jobNumber", hint = stringResource(if (priceWork) R.string.pay_claims_required else R.string.pay_claims_optional)) { v ->
            form.edit { it.copy(jobNumber = ui.jobNumberMax?.let(v::take) ?: v) }
        }
        CardError(ui, words, ClaimCard.DETAILS)
    } }
    item { FormCard(stringResource(if (priceWork) R.string.pay_claims_dates else R.string.pay_claims_date), Icons.Rounded.CalendarMonth, PPFamily.Plan, "pay.claims.form.card.dates") {
        DayField(if (priceWork) stringResource(R.string.pay_claims_from) else stringResource(R.string.pay_claims_date), ui.fields.from, ui.fromText, "pay.claims.form.from") { day ->
            form.edit { if (priceWork) it.copy(from = day, to = if (it.to < day) day else it.to) else it.copy(from = day, to = day) }
        }
        // iOS `DatePicker("To", selection: $to, in: from...)` (PayeClaimsViews.swift:1041): only days from "From" on.
        if (priceWork) {
            DayField(stringResource(R.string.pay_claims_to), ui.fields.to, ui.toText, "pay.claims.form.to", firstKey = ui.fields.from.takeIf { OrganizationCalendar.yearMonthOf(it) != null }) { day ->
                form.edit { it.copy(to = day) }
            }
        }
        CardError(ui, words, ClaimCard.DATES)
    } }
    if (priceWork) item {
        FormCard(stringResource(R.string.pay_claims_approved_by), Icons.Rounded.HowToReg, PPFamily.People, "pay.claims.form.card.approver") {
            ClaimNote(stringResource(R.string.pay_claims_approved_by_required), "pay.claims.form.approverLabel", PPInk.Ink2)
            if (approvers.isEmpty()) ClaimNote(stringResource(R.string.pay_claims_choose_approver), "pay.claims.form.noApprovers", PPInk.Ink2)
            approvers.forEach { approver ->
                ClaimApproverRow(
                    stringResource(R.string.pay_claims_approver_row, approver.name, words.levelLabels[approver.level] ?: approver.level),
                    selected = ui.fields.approver == approver.id,
                    // Usable while saving or waiting for the server, as iOS's approver `Picker`, which is never
                    // disabled (`PayeClaimsViews.swift:1061–1070`; owner decision 14 Dec, match the iPhone).
                    tag = "pay.claims.form.approver.${approver.id}",
                ) { form.edit { it.copy(approver = approver.id) } }
            }
            // iOS's card puts its note under its fields (`PayeClaimFormCard.note`).
            ClaimNote(words.approverNote, "pay.claims.form.approverNote", PPInk.Ink2)
            CardError(ui, words, ClaimCard.APPROVER)
        }
    }
    item { FormCard(words.amountLabel, Icons.Rounded.Payments, PPFamily.Sites, "pay.claims.form.card.amount") {
        val label = if (ui.currency.isEmpty()) words.amountLabel else stringResource(R.string.pay_claims_amount_in, words.amountLabel, ui.currency)
        FormField(label, ui.fields.amount, "pay.claims.form.amount", number = true, symbol = ui.currencySymbol, hint = stringResource(R.string.pay_claims_amount_hint)) { v -> form.edit { it.copy(amount = v) } }
        CardError(ui, words, ClaimCard.AMOUNT)
    } }
}

/** The rulebook's message about what is still missing, on the [card] it is about; null: under the whole form (iOS `PayeClaimFormSection`). */
@Composable
private fun CardError(ui: ClaimFormUi, words: ClaimWords, card: ClaimCard?) {
    val message = ui.shownError ?: return
    if (words.cardOf(message) == card) ClaimNote(message, "pay.claims.form.error", PPInk.Red)
}

/**
 * iOS `PayeClaimFormCard` (PayeClaimFormComponents.swift:16–72): a white card with a 26-point tile and the title in
 * `.subheadline` bold over its fields. With no [title], a timesheet entry's plain `moneyCard`.
 */
@Composable
internal fun FormCard(title: String? = null, icon: ImageVector? = null, family: PPFamily = PPFamily.Plan, tag: String? = null, content: @Composable ColumnScope.() -> Unit) {
    PPCard(tag = tag, radius = if (title == null) 16.dp else 18.dp) {
        Spacer(Modifier.height(10.dp))
        title?.let {
            Row(
                Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                icon?.let { IconTile(it, family, size = 26.dp) }
                Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = PPInk.Ink, modifier = Modifier.semantics { heading() })
            }
        }
        content()
        Spacer(Modifier.height(10.dp))
    }
}

/** A box of the form. iOS `TextField`: its keyboard starts a sentence with a capital, or each word ([capitals]). */
@Composable
internal fun FormField(label: String, value: String, tag: String, singleLine: Boolean = true, number: Boolean = false, symbol: String = "", hint: String = "", capitals: KeyboardCapitalization = KeyboardCapitalization.Sentences, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        // iOS's grey words in an empty field; Material shows them once the field is tapped and its label has moved up.
        placeholder = if (hint.isEmpty()) null else ({ Text(hint) }),
        // Always there, as iOS's currency sign beside the amount; the label already says the currency to TalkBack.
        leadingIcon = if (symbol.isEmpty()) null else ({ Text(symbol, fontWeight = FontWeight.SemiBold, color = PPInk.Ink2, modifier = Modifier.clearAndSetSemantics {}) }),
        singleLine = singleLine,
        keyboardOptions = if (number) KeyboardOptions(keyboardType = KeyboardType.Decimal) else KeyboardOptions(capitalization = capitals),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).testTag(tag),
    )
}

/** A day (`YYYY-MM-DD`) picked on the calendar; UTC midnights only, never the phone's zone (as `WeeklyReportScreen`). */
@Composable
internal fun DayField(label: String, dayKey: String, shown: String, tag: String, firstKey: String? = null, onPicked: (String) -> Unit) {
    // Turned with the calendar open: it stays open, as every other calendar in the app.
    var open by rememberSaveable { mutableStateOf(false) }
    // iOS `DatePicker(label, selection:)`: one control, the whole row, that TalkBack reads with its label and day
    // ("From, Tue 1 Dec, Button") and that opens the calendar. Before, the row was a tap target with no role.
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) { open = true }
            .padding(horizontal = 20.dp, vertical = 10.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = PPInk.Ink2, modifier = Modifier.weight(1f))
        Text(shown.ifBlank { dayKey }, color = PPInk.Ink, fontWeight = FontWeight.SemiBold)
    }
    if (open) {
        // The organisation's calendar (known issue #135): today is the organisation's, never the phone's.
        OrganizationDayPickerDialog(
            initialKey = dayKey,
            okText = stringResource(R.string.pay_claims_ok),
            cancelText = stringResource(R.string.pay_claims_cancel),
            onDismiss = { open = false },
            onPicked = { key ->
                onPicked(key)
                open = false
            },
            firstKey = firstKey,
            okTag = "$tag.ok",
            tag = "$tag.calendar",
        )
    }
}

// MARK: - Personal site audit picker (only audits that already exist: owner Q36)

@Composable
private fun AuditPickerDialog(vm: PayViewModel, words: ClaimWords, onClose: () -> Unit, onPick: (PersonalAuditView) -> Unit) {
    val state by remember { vm.personalAudits() }.collectAsStateWithLifecycle(SiteState.Loading)
    var creating by rememberSaveable { mutableStateOf(false) }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        PPPage(systemBar = true, title = stringResource(R.string.pay_claims_choose_audit), tag = "pay.claims.audits", onBack = onClose) {
            item { ClaimNote(words.siteAuditNote, "pay.claims.audits.note", PPInk.Ink2) }
            when (val s = state) {
                SiteState.Loading -> item { ClaimNote(stringResource(R.string.loading), "pay.claims.audits.loading", PPInk.Ink2) }
                SiteState.RulesUnavailable -> item { RulesUnavailableRow("pay.claims.audits") }
                is SiteState.Ready -> {
                    // Wave 7 slice 1 (Q36): "Create Personal Site Audit" here too; once saved it is in this list to pick.
                    if (s.value.createLabel.isNotBlank() && vm.auditCreateContext() != null) item {
                        Button(
                            onClick = { creating = true },
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).testTag("pay.claims.audits.create"),
                        ) { Text(s.value.createLabel) }
                    }
                    val unread = s.unread
                    if (unread != null) item { NotReadCard(unread, "pay.claims.audits") }
                    else if (s.value.audits.isEmpty()) item { EmptyCard(stringResource(R.string.pay_claims_no_audits), "pay.claims.audits.empty") }
                    s.value.audits.forEach { audit ->
                        item {
                            PPCard(modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp), tag = "pay.claims.audits.${audit.id}", onClick = { onPick(audit) }) {
                                Column(Modifier.padding(14.dp)) {
                                    Text(audit.title, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                                    Text(audit.dayText, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
                                }
                            }
                        }
                    }
                }
            }
        }
        if (creating) {
            vm.auditCreateContext()?.let { (session, engine) ->
                PersonalSiteAuditCreateDialog(session, engine, onClose = { creating = false })
            }
        }
    }
}

// MARK: - Saved reports (on Past PAYE payruns)

/**
 * The saved reports of one kind under the person's Past PAYE payruns (iOS `PayeClaimsPastPayrunsView` "SAVED REPORTS");
 * a tap draws the PDF and shares it. When they could not be read: `PAYE_PAGES_COPY.savedReportsFailed`.
 */
@Composable
internal fun rememberClaimReportItems(vm: PayViewModel, person: String, kind: String): (LazyListScope.(PayePagesCopy) -> Unit) {
    val key = "$SAVED_CLAIM_REPORTS$person|$kind"
    val state by vm.state(key) { it.claimReports(person, kind) }.collectAsStateWithLifecycle()
    val controller = remember(key) { vm.claims(key) }
    val ui by controller.ui.collectAsStateWithLifecycle()
    val (words, retry) = rememberClaimWords(vm, kind)
    ShareWhenReady(ui.share?.file, ui.share?.mimeType, controller::shared)
    val activity = LocalActivity.current
    // Something else was opened, not the phone turned: as the overtime reports ([rememberOvertimeReportItems]).
    DisposableEffect(controller) { onDispose { if (activity?.isChangingConfigurations != true) controller.stopSharing() } }
    val ready = (words as? PageState.Ready)?.value
    return { copy -> claimReportItems(state, copy, words == PageState.RulesUnavailable, ui, retry) { row -> ready?.let { controller.share(row, it) } } }
}

/** What [rememberClaimReportItems] draws. Separate so the page tests can draw it from a made-up state. */
internal fun LazyListScope.claimReportItems(
    state: PageState<SavedReports<ClaimReportRow>>,
    copy: PayePagesCopy,
    wordsMissing: Boolean,
    ui: ClaimsUi,
    onRetry: () -> Unit,
    onShare: (ClaimReportRow) -> Unit,
) {
    val saved = (state as? PageState.Ready)?.value
    val rows = saved?.items.orEmpty()
    if (state == PageState.RulesUnavailable || (rows.isNotEmpty() && wordsMissing)) item { RulesUnavailableRow("pay.past.reports", onRetry) }
    if (saved?.failed == true) item { ClaimNote(copy.savedReportsFailed, "pay.past.reports.failed") }
    if (rows.isNotEmpty() && !wordsMissing) {
        item { Text(stringResource(R.string.pay_claims_saved_reports), style = MaterialTheme.typography.labelMedium, color = PPInk.Ink2, modifier = Modifier.padding(start = 20.dp, top = 12.dp)) }
        items(rows.size) { i ->
            val row = rows[i]
            OvertimeTile(
                row.title, "pay.past.reports.${row.id}", { onShare(row) }, enabled = !ui.busy,
                subtitle = if (ui.sharing == row.id) stringResource(R.string.pay_claims_making_pdf) else stringResource(R.string.pay_claims_saved_report_line, row.itemCount, row.generated),
            )
        }
    }
    ui.notice?.let { item { NoticeRow(it, "pay.past.reports.notice") } }
}
