package us.projectplanner.android.ui.pay

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Cancel
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CheckCircleOutline
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Settings
import us.projectplanner.android.ui.components.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import us.projectplanner.android.R
import us.projectplanner.android.data.BookingChanges
import us.projectplanner.android.data.ManagerAction
import us.projectplanner.android.data.ManagerDraftRevision
import us.projectplanner.android.data.ManagerLabourLine
import us.projectplanner.android.data.ManagerLateExtra
import us.projectplanner.android.data.ManagerSheet
import us.projectplanner.android.data.ManagerSheetRequest
import us.projectplanner.android.data.ManagerSignOff
import us.projectplanner.android.data.ManagerTotals
import us.projectplanner.android.data.SheetDetail
import us.projectplanner.android.data.SheetEntry
import us.projectplanner.android.data.TimesheetEntryDecisions
import us.projectplanner.android.data.TimesheetEntryKinds
import us.projectplanner.android.rulebook.TimesheetAmountEditLists
import us.projectplanner.android.rulebook.TimesheetCorrection
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.applock.LocalAppLockCovering
import us.projectplanner.android.ui.components.GroupTitle
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.PageRefresh
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.components.ReasonOrRetry
import us.projectplanner.android.ui.components.RowDivider
import us.projectplanner.android.ui.components.RulesUnavailableRow
import us.projectplanner.android.ui.components.notReadLine
import us.projectplanner.android.ui.components.spokenWhenItAppears
import us.projectplanner.android.ui.site.SignaturePng
import us.projectplanner.android.ui.site.rememberSignaturePad

/** What the line manager's part of Review Timesheet asks for. */
internal data class ManagerReviewActions(
    /** The Sign Off page is open. */
    val signOpen: Boolean = false,
    val onSignOpen: (Boolean) -> Unit = {},
    /** The entry whose ⚙ box is open, as [SheetReviewActions.editing]; a late extra's is [lateKey]. */
    val editing: String? = null,
    val onEditing: (String?) -> Unit = {},
    /**
     * The sheet its save is made on, what is saving ([SheetReviewUi.busy]), and the action. The box or page it was pressed in
     * closes through [SheetReviewUi.closed].
     */
    val onSave: (ManagerSheetRequest, String, ManagerAction) -> Unit = { _, _, _ -> },
    /** ✕ on a labour line: what is asked or told about its booking. */
    val removal: BookingRemovalUi = BookingRemovalUi(),
    val onAskRemoval: (ManagerSheetRequest, ManagerLabourLine) -> Unit = { _, _ -> },
    val onRemove: () -> Unit = {},
    val onCloseRemoval: () -> Unit = {},
    /** ⚙ on a labour line. */
    val onEditHours: (ManagerSheetRequest, ManagerLabourLine) -> Unit = { _, _ -> },
    /** Make changes (the sign-off it was pressed on), or null: stop making them. */
    val onMakeChanges: (String?) -> Unit = {},
    /** Cancel changes, once agreed to. */
    val onCancelChanges: (ManagerSheetRequest) -> Unit = {},
    /** "Correct this timesheet" on an exported sheet: its next revision. */
    val onCreateRevision: (ManagerSheetRequest) -> Unit = {},
    /** "Save changes and send" on a draft revision. */
    val onSendRevision: (ManagerSheetRequest) -> Unit = {},
    /** "Cancel revision", once agreed to, and the version the draft corrects. */
    val onCancelRevision: (ManagerSheetRequest, String) -> Unit = { _, _ -> },
    /** "Cancel changes" ([CANCEL_KEY]) or "Cancel revision" ([REVISION_KEY]) was pressed: [ReviewQuestion] asks first. */
    val onAsk: (String) -> Unit = {},
)

/** What is saving, for a labour line, a late extra and the signature. */
internal fun lineKey(line: ManagerLabourLine) = lineKey(line.id)
internal fun lineKey(lineId: String) = "line:$lineId"
internal fun lateKey(entry: SheetEntry) = "late:${entry.id}"
internal const val SIGN_KEY = "sign"
internal const val CANCEL_KEY = "cancelChanges"
internal const val REVISION_KEY = "revision"
internal const val REBUILD_KEY = "rebuildSignedCopy"

/**
 * A signed copy frozen with no labour lines is saved built again once per visit to the sheet [doc] (web `rebuildTried`, iOS
 * `snapshotRebuildTried`): [rebuild] runs once [needed], as soon as the page is [idle], so never under an open box or save.
 */
@Composable
internal fun RebuildSignedCopyOnce(doc: String, needed: Boolean, idle: Boolean, rebuild: () -> Unit) {
    var tried by rememberSaveable(doc) { mutableStateOf(false) }
    val due = needed && idle && !tried
    LaunchedEffect(doc, due) {
        if (due) {
            tried = true
            rebuild()
        }
    }
}

/**
 * Review Timesheet once the pay run's bookings and pay are read (parity A67; iOS `OperativeTimesheetReviewView`,
 * InvoicingView.swift:7359–7860): the notes, the Breakdown card, the price work and expenses, what was added after
 * sign-off, the signatures and the sign-off. Every line, figure and what may be pressed is [ManagerSheet]'s.
 */
internal fun LazyListScope.managerReviewItems(
    sheet: SheetDetail, managed: ManagerSheet, review: SheetReviewActions, actions: ManagerReviewActions, refresh: PageRefresh? = null,
) {
    // iOS `reviewerCorrection`: "Correct this timesheet" is over the page until it is pressed; what is on then is at its end.
    val corrects = managed.correction != null && !managed.making
    val status = managed.cards?.status
    if (status == null) {
        managed.draft?.let { draft -> item { DraftRevisionCard(managed, draft, review.ui, actions) } }
        if (corrects) item { CorrectionCard(managed, review.ui, actions) }
    }
    timesheetTopCard(status, managed.cards?.changes, managed.notices) {
        managed.draft?.let { draft -> DraftRevisionCard(managed, draft, review.ui, actions) }
        if (corrects) CorrectionCard(managed, review.ui, actions)
    }
    managed.cards?.takeIf { it.earlier.isNotEmpty() }?.let { cards -> item { EarlierVersionsCard(cards.earlierTitle, cards.earlier, sheet.timeZone) } }
    item { GroupTitle(stringResource(R.string.pay_manager_breakdown)) }
    item { BreakdownCard(sheet, managed, review.ui, actions, refresh) }
    reviewEntries(sheet, review)
    if (managed.lateExtras.isNotEmpty()) {
        item { GroupTitle(stringResource(R.string.pay_manager_late_title)) }
        item { LateExtrasCard(managed, review, actions) }
    }
    reviewSignatures(sheet)
    when (val signOff = managed.signOff) {
        ManagerSignOff.None -> Unit
        ManagerSignOff.Done -> reviewSignOff(sheet, managed.correction)
        is ManagerSignOff.Open -> item {
            // What could not be read is said with Retry in the Breakdown card, as the iPhone says it in its top card. Before the
            // person has signed, the button stays grey whatever is read, so nothing is said to be awaited (iOS `operativeHasSigned`).
            SignOffPart(signOff, review.ui, actions, waiting = managed.wait?.message.takeIf { sheet.operativeSigned && sheetFailure(sheet) == null })
        }
    }
    if (managed.making && managed.correction != null || managed.cancelChanges != null) item(key = "making") { MakingChangesPart(managed, review.ui, actions) }
}

/**
 * "Correct this timesheet" on a signed-off sheet (iOS `TimesheetCorrectionEntryView`; web's status card): its button and what
 * it does, or only why nothing can be corrected here. [MakingChangesPart] takes over once it is pressed.
 */
@Composable
private fun CorrectionCard(managed: ManagerSheet, ui: SheetReviewUi, actions: ManagerReviewActions) {
    val correction = managed.correction ?: return
    SheetPartCard(radius = 14.dp, tag = "pay.manager.correct") {
        Column(Modifier.fillMaxWidth().padding(underStatus()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (correction.action == TimesheetCorrection.MAKE_CHANGES) {
                CorrectionButton(correction.label, enabled = ui.busy == null, tag = "pay.manager.correct.button") { actions.onMakeChanges(correction.signedOff) }
            } else if (correction.action == TimesheetCorrection.CREATE_REVISION) {
                CorrectionButton(correction.label, enabled = ui.busy == null, tag = "pay.manager.correct.button") { actions.onCreateRevision(managed.request) }
                if (ui.busy == REVISION_KEY) SavingText("pay.manager.correct.saving")
            } else Text(correction.label, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, modifier = Modifier.testTag("pay.manager.correct.label"))
            correction.help?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.testTag("pay.manager.correct.help")) }
        }
    }
}

/**
 * The end of the page, under "Signed off" or the sign-off button (iOS `reviewSignOffSection`): while making changes, what ⚙ and
 * ✕ do now and "Stop making changes"; then a red "Cancel changes" once something was changed, which asks first.
 */
@Composable
private fun MakingChangesPart(managed: ManagerSheet, ui: SheetReviewUi, actions: ManagerReviewActions) {
    val correction = managed.correction?.takeIf { managed.making }
    val cancel = managed.cancelChanges
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).testTag("pay.manager.making"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (correction != null) {
            Text(correction.activeNote, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Normal, color = PPInk.AmberText, modifier = Modifier.testTag("pay.manager.correct.active"))
            TextButton(onClick = { actions.onMakeChanges(null) }, enabled = ui.busy == null, modifier = Modifier.fillMaxWidth().testTag("pay.manager.correct.stop")) {
                Text(correction.stopLabel, style = MaterialTheme.typography.bodyLarge, color = if (ui.busy == null) PPInk.BlueText else PPInk.Ink2)
            }
        }
        if (cancel != null) {
            // iOS `cancelReviewerChangesButton`: red words on red at 10 %, corners of 12.
            TextButton(
                onClick = { actions.onAsk(CANCEL_KEY) }, enabled = ui.busy == null, shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.textButtonColors(containerColor = PPInk.RedTint, contentColor = PPInk.RedText, disabledContainerColor = PPInk.SlateTint, disabledContentColor = PPInk.Ink2),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("pay.manager.cancelChanges"),
            ) { Text(cancel.label, style = MaterialTheme.typography.bodyLarge) }
            if (ui.busy == CANCEL_KEY) SavingText("pay.manager.cancelChanges.saving")
        }
    }
}

/** The buttons under whose turn it is, whose own space is above them already. */
@Composable
private fun underStatus() = PaddingValues(start = 12.dp, end = 12.dp, bottom = 12.dp, top = if (LocalInTopCard.current) 0.dp else 12.dp)

/**
 * The question of the button pressed ([asking]: [CANCEL_KEY] or [REVISION_KEY]), over the page and not in its list, which draws
 * only what is in sight: the phone turned or the sheet read again took the question away, and scrolling back brought it up. While
 * the sheet is read again it stays with its answer waiting ([heldWords]); it closes when there is nothing left to cancel.
 */
@Composable
internal fun ReviewQuestion(state: PageState<SheetDetail>, asking: String?, ui: SheetReviewUi, actions: ManagerReviewActions, onClose: () -> Unit) {
    val held = state.heldWords()
    val managed = keptWhileLoading("pay.sheet.question", held != null, (state as? PageState.Ready)?.value)?.manager
    if (asking == null || LocalAppLockCovering.current) return
    val cancel = managed?.cancelChanges.takeIf { asking == CANCEL_KEY }
    val revision = managed?.draft.takeIf { asking == REVISION_KEY }
    val enabled = held == null && ui.busy == null
    if (managed != null && cancel != null) AskFirst(cancel.label, cancel.question, stringResource(R.string.pay_manager_keep_changes), "pay.manager.cancelChanges", held, enabled, onClose) {
        onClose()
        actions.onCancelChanges(managed.request)
    } else if (managed != null && revision != null) AskFirst(revision.draft.cancelLabel, revision.question, stringResource(R.string.pay_manager_keep_revision), "pay.manager.revision.cancel", held, enabled, onClose) {
        onClose()
        actions.onCancelRevision(managed.request, revision.previousId)
    } else if (held == null) LaunchedEffect(asking) { onClose() }
}

/** A red question before something is undone or deleted: [label] does it, once it may ([enabled]; [held]: why not yet), [keep] leaves it. */
@Composable
private fun AskFirst(label: String, question: String, keep: String, tag: String, held: String?, enabled: Boolean, onKeep: () -> Unit, onConfirm: () -> Unit) = AlertDialog(
    onDismissRequest = onKeep,
    title = { Text(label) },
    text = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(question)
            held?.let { ReasonOrRetry(it, "$tag.held", style = MaterialTheme.typography.bodyMedium) }
        }
    },
    confirmButton = {
        TextButton(onClick = onConfirm, enabled = enabled, modifier = Modifier.testTag("$tag.confirm")) { Text(label, color = if (enabled) PPInk.RedText else PPInk.Ink2) }
    },
    dismissButton = { TextButton(onClick = onKeep, modifier = Modifier.testTag("$tag.keep")) { Text(keep) } },
    modifier = Modifier.testTag("$tag.ask"),
)

/**
 * A revision this reviewer has not sent yet (iOS `TimesheetRevisionDraftButtons` in the status card): "Save changes and send"
 * is grey until something differs from the exported timesheet, "Cancel revision" asks first, and the line under them says
 * what to do.
 */
@Composable
private fun DraftRevisionCard(managed: ManagerSheet, revision: ManagerDraftRevision, ui: SheetReviewUi, actions: ManagerReviewActions) {
    val draft = revision.draft
    SheetPartCard(radius = 14.dp, tag = "pay.manager.revision") {
        Column(Modifier.fillMaxWidth().padding(underStatus()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { actions.onSendRevision(managed.request) }, enabled = draft.canSend && ui.busy == null, shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = PPInk.BlueFill, contentColor = Color.White),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("pay.manager.revision.send"),
            ) { Text(draft.sendLabel, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center) }
            CorrectionButton(draft.cancelLabel, enabled = ui.busy == null, tag = "pay.manager.revision.cancel", destructive = true) { actions.onAsk(REVISION_KEY) }
            if (ui.busy == REVISION_KEY) SavingText("pay.manager.revision.saving")
            Text(draft.help, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.testTag("pay.manager.revision.help"))
        }
    }
}

@Composable
private fun CorrectionButton(label: String, enabled: Boolean, tag: String, destructive: Boolean = false, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, enabled = enabled, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(tag)) {
        Text(label, fontWeight = FontWeight.SemiBold, color = if (!enabled) PPInk.Ink2 else if (destructive) PPInk.RedText else PPInk.BlueText)
    }
}

/** iOS `reviewBreakdownCard`: the labour lines, the approved leave among them, then the figures, then the note to the manager. */
@Composable
private fun BreakdownCard(sheet: SheetDetail, managed: ManagerSheet, ui: SheetReviewUi, actions: ManagerReviewActions, refresh: PageRefresh?) {
    PPCard(radius = 14.dp, tag = "pay.manager.breakdown") {
        if (managed.canReview) {
            Text(
                stringResource(R.string.pay_review_help), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2,
                modifier = Modifier.padding(14.dp).testTag("pay.review.help"),
            )
            RowDivider()
        }
        val wait = managed.wait
        val failure = sheetFailure(sheet)
        val leave = sheet.reviewLeave
        if (failure != null) SheetFailureBanner(failure.words(sheet), "pay.manager.waiting", refresh)
        else if (wait != null) Text(
            wait.message, color = PPInk.Ink2, modifier = Modifier.padding(14.dp).testTag("pay.manager.waiting"),
        ) else if (managed.lines.isEmpty() && leave?.lines.isNullOrEmpty()) Text(
            stringResource(R.string.pay_manager_no_bookings), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2,
            modifier = Modifier.padding(14.dp).testTag("pay.manager.noBookings"),
        )
        managed.lines.forEachIndexed { i, line ->
            if (i > 0) RowDivider()
            LabourLineRow(line, ui, actions, managed)
        }
        // iOS `TimesheetLeaveInfoRows` after the lines: no hours, no pay, nothing to press.
        if (leave != null && failure == null && wait == null) {
            SheetLeaveRows(leave.lines, divider = managed.lines.isNotEmpty())
            if (leave.notLoaded) SheetLeaveNotLoaded(divider = true)
            if (leave.rulesUnavailable) {
                RowDivider()
                RulesUnavailableRow(
                    "pay.manager.leave", modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp), color = PPInk.RedText,
                    style = MaterialTheme.typography.bodySmall, wordsTag = "pay.manager.leave.noRules",
                )
            }
        }
        managed.totals?.let { ManagerFigures(it, sheet) }
        sheet.managerNote?.let { note ->
            RowDivider()
            Column(Modifier.padding(14.dp).testTag("pay.sheet.note"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.pay_note_to_manager), fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                Text(note, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
            }
        }
    }
}

@Composable
private fun ManagerFigures(totals: ManagerTotals, sheet: SheetDetail) {
    RowDivider()
    Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        FigureRow(pluralStringResource(R.plurals.pay_manager_hours, totals.shiftCount, totals.shiftCount, totals.hours), totals.standardLabour, "pay.manager.hours")
        FigureRow(stringResource(R.string.pay_manager_overtime), totals.overtimeLabour, "pay.manager.overtime")
        FigureRow(stringResource(R.string.pay_manager_price_work, sheet.priceWork.size), totals.priceWork, "pay.manager.priceWork")
        FigureRow(stringResource(R.string.pay_manager_expenses, sheet.expenses.size), totals.expenses, "pay.manager.expenses")
        if (totals.latePending > 0) Text(
            stringResource(R.string.pay_manager_late_pending, totals.latePending), style = MaterialTheme.typography.bodySmall, color = PPInk.AmberText,
            modifier = Modifier.testTag("pay.manager.latePending"),
        )
    }
    RowDivider()
    TotalsRow(Modifier.padding(14.dp).testTag("pay.manager.total"), label = {
        Text(
            stringResource(if (sheet.managerSigned) R.string.pay_manager_approved_total else R.string.pay_total),
            style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = PPInk.Ink,
        )
    }) {
        Text(totals.total, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = PPInk.Ink)
    }
}

@Composable
private fun FigureRow(label: String, amount: String, tag: String) {
    TotalsRow(Modifier.testTag(tag), label = { Text(label, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink) }) {
        Text(amount, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
    }
}

/** Where a word may end on a line: after a space, a hyphen or a slash (the readability check's own rule). */
private val WORD_END = Regex("\\s+|(?<=[-/])")

/**
 * iOS `managerPayrollLineRow`: the day, the line's title and times, an overtime line's calculation, the overlap chip, the
 * amount (with the old one struck through beside it), and its buttons: ✓ while the sheet is open for review, ✕ (its booking:
 * [BookingRemovalDialog]) and ⚙ (its booking's hours) also while making changes and on a revision not signed yet. A declined
 * line is struck through at 55 %.
 */
@Composable
private fun LabourLineRow(line: ManagerLabourLine, ui: SheetReviewUi, actions: ManagerReviewActions, managed: ManagerSheet) {
    val tag = "pay.manager.line.${line.id}"
    val declined = line.decision == TimesheetEntryDecisions.DECLINED
    val removed = line.removed
    val struck = if (removed) TextDecoration.LineThrough else null
    val day = PayFormat.day(line.dayKey)
    val calculation = line.calculation
    val overlap = stringResource(R.string.pay_overlaps_booking)
    val dayStyle = LocalTextStyle.current.copy(fontWeight = FontWeight.SemiBold)
    val small = MaterialTheme.typography.bodySmall
    val chip = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold)
    val chipPadding = with(LocalDensity.current) { 16.dp.roundToPx() }
    val measurer = rememberTextMeasurer()
    // The amount goes under the words when the widest of them would not fit beside it: no word is split.
    val longestWord = remember(measurer, day, line, calculation, dayStyle, small, chip) {
        fun widest(text: String, style: TextStyle) = text.split(WORD_END).filter { it.isNotBlank() }
            .maxOfOrNull { measurer.measure(it, style, softWrap = false, maxLines = 1).size.width } ?: 0
        maxOf(widest(day, dayStyle), widest(line.title, small), maxOf(widest(line.times, small), widest(calculation, small)), if (line.overlapping) widest(overlap, chip) + chipPadding else 0)
    }
    Column(
        Modifier.fillMaxWidth().background(if (line.overlapping) PPInk.AmberTint else Color.Transparent).alpha(if (removed) 0.55f else 1f)
            .padding(horizontal = 14.dp, vertical = 10.dp).testTag(tag),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        AmountBesideOrUnder(Modifier.fillMaxWidth(), longestWord, main = {
            Column(Modifier.semantics { isTraversalGroup = true }.testTag("$tag.words"), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(day, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, textDecoration = struck)
                Text(line.title, style = small, color = PPInk.Ink, textDecoration = struck)
                if (line.times.isNotBlank()) Text(line.times, style = small, color = PPInk.Ink2, textDecoration = struck)
                if (calculation.isNotBlank()) Text(calculation, style = small, color = PPInk.Ink2, textDecoration = struck)
                if (line.overlapping) Text(
                    overlap, style = chip, color = PPInk.AmberText,
                    modifier = Modifier.clip(CircleShape).background(PPInk.AmberTint).padding(horizontal = 8.dp, vertical = 3.dp).testTag("$tag.overlap"),
                )
            }
        }) {
            Column(horizontalAlignment = Alignment.End) {
                line.amountWas?.let { Text(it, style = small, color = PPInk.Ink2, textDecoration = TextDecoration.LineThrough, modifier = Modifier.testTag("$tag.was")) }
                Text(line.amount, fontWeight = FontWeight.Bold, color = if (line.amountWas != null) PPInk.BlueText else PPInk.Ink, modifier = Modifier.testTag("$tag.amount"))
            }
        }
        val open = managed.changes == BookingChanges.OPEN
        if (line.canApprove || open && (line.canRemoveBooking || line.canEditBooking)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (line.canApprove) ActionButton(
                    Icons.Rounded.Check, PPInk.Green, selected = !declined, inactive = declined, enabled = ui.busy == null,
                    label = stringResource(R.string.pay_review_approve, "$day ${line.title}"), tag = "$tag.approve",
                ) { actions.onSave(managed.request, lineKey(line), ManagerAction.ApproveLine(line.id)) }
                if (open && line.canRemoveBooking) ActionButton(
                    Icons.Rounded.Close, PPInk.Red, selected = declined, inactive = line.canApprove && !declined, enabled = ui.busy == null,
                    label = stringResource(R.string.pay_manager_remove_booking, "$day ${line.title}"), tag = "$tag.remove",
                ) { actions.onAskRemoval(managed.request, line) }
                if (open && line.canEditBooking) ActionButton(
                    Icons.Rounded.Settings, PPInk.Blue, selected = false, inactive = false, enabled = ui.busy == null,
                    label = stringResource(R.string.pay_manager_edit_hours, "$day ${line.title}"), tag = "$tag.edit",
                ) { actions.onEditHours(managed.request, line) }
                if (ui.busy == lineKey(line)) SavingText("$tag.saving")
            }
        }
    }
}

@Composable
private fun SavingText(tag: String) {
    Text(stringResource(R.string.pay_review_saving), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.testTag(tag))
}

/** iOS `reviewLateExtrasCard`: price work and expenses the person added after sign-off, each decided and saved by itself. */
@Composable
private fun LateExtrasCard(managed: ManagerSheet, review: SheetReviewActions, actions: ManagerReviewActions) {
    PPCard(radius = 14.dp, tag = "pay.manager.late") {
        managed.lateExtrasNote?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.padding(14.dp).testTag("pay.manager.late.note"))
            RowDivider()
        }
        managed.lateExtras.forEachIndexed { i, late ->
            if (i > 0) RowDivider()
            LateExtraRow(late, i, managed, review, actions)
        }
    }
}

/** iOS `lateExtraReviewRow`: ✓ ✕ ⚙ with nothing chosen while it waits, or where it stands. */
@Composable
private fun LateExtraRow(late: ManagerLateExtra, index: Int, managed: ManagerSheet, review: SheetReviewActions, actions: ManagerReviewActions) {
    val entry = late.entry
    val ui = review.ui
    val tag = "pay.manager.late.$index"
    val declined = entry.decision == TimesheetEntryDecisions.DECLINED
    val approved = entry.decision == TimesheetEntryDecisions.APPROVED || entry.decision == "edited"
    val job = entry.jobNumber.ifBlank { stringResource(R.string.pay_manager_no_job) }
    val words = if (entry.kind == TimesheetEntryKinds.PRICE_WORK) {
        stringResource(R.string.pay_manager_late_price_work, entry.agreedManagerName, PayFormat.day(entry.dayKey), job)
    } else {
        stringResource(R.string.pay_manager_late_expense, PayFormat.day(entry.dayKey), job)
    }
    Column(Modifier.fillMaxWidth().padding(14.dp).testTag(tag), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Text(entry.title, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, textDecoration = if (declined) TextDecoration.LineThrough else null)
                Text(withEvidence(words, entry), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
                late.label?.let { Text(it, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = PPInk.AmberText, modifier = Modifier.testTag("$tag.label")) }
            }
            // iOS: an edited one at its new amount, a declined one's own amount struck through.
            Text(
                (if (entry.decision == "edited") entry.editAmountText else entry.amount).orEmpty(),
                fontWeight = FontWeight.SemiBold, color = PPInk.Ink, textDecoration = if (declined) TextDecoration.LineThrough else null,
                modifier = Modifier.padding(start = 8.dp).testTag("$tag.amount"),
            )
        }
        EvidenceLinks(entry.evidence, entry.legacyReceipt, tag, review.onOpenFile)
        if (late.reviewable) {
            val free = ui.busy == null
            fun decide(decision: String) =
                actions.onSave(managed.request, lateKey(entry), ManagerAction.Decide(TimesheetAmountEditLists.LATE_EXTRAS, entry.id, decision))
            // iOS: `checkmark.circle`, `xmark.circle` (filled once chosen) and `gearshape` in `.title3`, 14 apart, starting under
            // the words. Each is 20 in the middle of 34 to press.
            Row(Modifier.offset(x = (-7).dp), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                RoundMark(
                    if (approved) Icons.Rounded.CheckCircle else Icons.Rounded.CheckCircleOutline, PPInk.Green, selected = approved, enabled = free,
                    label = stringResource(R.string.pay_review_approve, entry.title), tag = "$tag.approve",
                ) { decide(TimesheetEntryDecisions.APPROVED) }
                RoundMark(
                    if (declined) Icons.Rounded.Cancel else Icons.Outlined.Cancel, PPInk.Red, selected = declined, enabled = free,
                    label = stringResource(R.string.pay_review_decline, entry.title), tag = "$tag.decline",
                ) { decide(TimesheetEntryDecisions.DECLINED) }
                RoundMark(
                    Icons.Outlined.Settings, PPInk.Ink2, selected = false, enabled = free,
                    label = stringResource(R.string.pay_review_edit, entry.title), tag = "$tag.edit",
                ) { actions.onEditing(lateKey(entry)) }
                if (ui.busy == lateKey(entry)) SavingText("$tag.saving")
            }
        }
    }
}

/** One of a late extra's ✓ ✕ ⚙ (iOS `lateExtraReviewRow`): a round icon without a box; its words are what TalkBack says. */
@Composable
private fun RoundMark(icon: ImageVector, colour: Color, selected: Boolean, enabled: Boolean, label: String, tag: String, onClick: () -> Unit) {
    Box(
        Modifier.size(34.dp).clip(CircleShape).alpha(if (enabled) 1f else 0.6f)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label; this.selected = selected }
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, contentDescription = null, tint = colour, modifier = Modifier.size(20.dp)) }
}

/**
 * iOS `reviewSignOffSection`: the orange line while something waits for a decision, then the green button, and under it what
 * is still being read while it is grey for that ([waiting]; iOS `operativeTimesheetReview.checkingBookings`).
 */
@Composable
private fun SignOffPart(signOff: ManagerSignOff.Open, ui: SheetReviewUi, actions: ManagerReviewActions, waiting: String?) {
    var askReview by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (signOff.decisionsPending) Text(
            stringResource(R.string.pay_review_pending_lines), color = PPInk.AmberText, style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.testTag("pay.review.pending"),
        )
        // The Sign Off page closes when the sheet changed since it opened: why is said here.
        ui.message?.takeIf { ui.entryKey == SIGN_KEY }?.let { message ->
            Text(message, color = PPInk.RedText, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.spokenWhenItAppears().testTag("pay.manager.signOff.message"))
        }
        GreenButton(
            stringResource(if (signOff.again) R.string.pay_manager_sign_again else R.string.pay_manager_sign_off),
            enabled = signOff.enabled && ui.busy == null, tag = "pay.manager.signOff",
        ) { if (signOff.decisionsPending) askReview = true else actions.onSignOpen(true) }
        if (waiting != null) Row(
            Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically,
        ) {
            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = PPInk.Ink2)
            // `fill = false`: beside the spinner in the middle, and on more lines at the largest text.
            Text(waiting, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.weight(1f, fill = false).testTag("pay.manager.signOff.waiting"))
        }
    }
    if (askReview) AlertDialog(
        onDismissRequest = { askReview = false },
        title = { Text(stringResource(R.string.pay_manager_review_required)) },
        text = { Text(stringResource(R.string.pay_manager_review_required_body)) },
        confirmButton = {
            TextButton(onClick = { askReview = false }, modifier = Modifier.testTag("pay.manager.reviewRequired.ok")) { Text(stringResource(R.string.pay_manager_ok)) }
        },
        modifier = Modifier.testTag("pay.manager.reviewRequired"),
    )
}

@Composable
private fun GreenButton(label: String, enabled: Boolean, tag: String, onClick: () -> Unit) {
    Button(
        onClick = onClick, enabled = enabled, shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.buttonColors(containerColor = PPInk.GreenFill, contentColor = Color.White),
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(tag),
    ) {
        Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(18.dp))
        Text(label, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 8.dp))
    }
}

/**
 * Why nothing may be saved on this sheet just now, for what is open over it: the sheet is being read, then its bookings and pay
 * ([ManagerSheet.wait]), or the rules gave no answer. Null: nothing stands in the way.
 */
@Composable
internal fun PageState<SheetDetail>.heldWords(): String? = when (this) {
    PageState.Loading -> stringResource(R.string.loading)
    PageState.RulesUnavailable -> stringResource(R.string.engine_failed)
    is PageState.RecordUnread -> notReadLine(why)
    is PageState.Ready -> value.manager?.wait?.message
}

/**
 * What opens over Review Timesheet: ⚙ on a late extra, and the Sign Off page. The Sign Off page keeps the drawing while the
 * signal is gone (it says why and waits); it goes when the sheet is signed off or may no longer be. When Android brings the app
 * back it waits until the sheet is read again. Both save over the sheet they opened with ([OpenedOn]), so nothing that changed
 * behind them is signed for unseen.
 */
@Composable
internal fun ManagerReviewSheets(state: PageState<SheetDetail>, ui: SheetReviewUi, actions: ManagerReviewActions) {
    val sheet = (state as? PageState.Ready)?.value
    val managed = sheet?.manager
    val held = state.heldWords()
    // The ⚙ box and the amount typed in it stay while the sheet and its bookings are read again, as [ReviewAmountEdit]'s.
    val boxed = keptWhileLoading("pay.sheet.late", held != null, sheet)
    val boxedFor = boxed?.manager
    boxedFor?.lateExtras?.firstOrNull { it.reviewable && lateKey(it.entry) == actions.editing }?.let { late ->
        val key = lateKey(late.entry)
        OpenedOn(key, boxedFor.request.shown, boxedFor.request.readAtMs, late.entry, onChanged = { actions.onEditing(null) }) { shown, entry ->
            AmountEditSheet(
                entry = entry,
                currencySymbol = boxed.currencySymbol,
                message = ui.message?.takeIf { ui.entryKey == key },
                saving = ui.busy == key,
                held = held,
                onCancel = { actions.onEditing(null) },
                onSave = { text ->
                    actions.onSave(boxedFor.request.copy(shown = shown), key, ManagerAction.Amount(TimesheetAmountEditLists.LATE_EXTRAS, entry.id, text))
                },
            )
        }
    }
    BookingRemovalDialog(actions)
    val last = remember { arrayOfNulls<ManagerSheet>(1) }
    val offered = (managed?.signOff as? ManagerSignOff.Open)?.let { it.enabled && !it.decisionsPending } == true
    if (offered) last[0] = managed else if (held == null) last[0] = null
    val shown = last[0]
    // Nothing is read yet: whether the page may stay is not known.
    if (!actions.signOpen || (shown == null && held != null)) return
    // Closed from in here too, so the mark kept over a restart goes with the page and is not held against the next one.
    OpenedOn(SIGN_KEY, shown?.request?.shown, shown?.request?.readAtMs, Unit, onChanged = { actions.onSignOpen(false) }) { signedFor, _ ->
        if (shown == null || signedFor == null) LaunchedEffect(Unit) { actions.onSignOpen(false) }
        else Dialog(onDismissRequest = { actions.onSignOpen(false) }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            ManagerSignContent(
                shown, ui, onBack = { actions.onSignOpen(false) }, held = held,
                onSign = { drawing -> actions.onSave(shown.request.copy(shown = signedFor), SIGN_KEY, ManagerAction.SignOff(drawing)) },
            )
        }
    }
}

/** iOS's two alerts of ✕ on a labour line: the rulebook's question, then "Timesheet review" with what came of it. */
@Composable
internal fun BookingRemovalDialog(actions: ManagerReviewActions) {
    if (LocalAppLockCovering.current) return
    val removal = actions.removal.removal
    if (removal != null) {
        val warning = removal.warning
        AlertDialog(
            onDismissRequest = actions.onCloseRemoval,
            title = { Text(warning.title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    (listOf(warning.summary, warning.message) + warning.notes).filter(String::isNotBlank).forEach { Text(it) }
                }
            },
            confirmButton = {
                TextButton(onClick = actions.onRemove, modifier = Modifier.testTag("pay.manager.removeBooking.confirm")) { Text(warning.confirmLabel, color = PPInk.RedText) }
            },
            dismissButton = {
                TextButton(onClick = actions.onCloseRemoval, modifier = Modifier.testTag("pay.manager.removeBooking.cancel")) { Text(warning.cancelLabel) }
            },
            modifier = Modifier.testTag("pay.manager.removeBooking"),
        )
        return
    }
    val notice = actions.removal.notice ?: return
    AlertDialog(
        onDismissRequest = actions.onCloseRemoval,
        title = { Text(stringResource(R.string.pay_manager_booking_notice)) },
        text = { Text(notice) },
        confirmButton = { TextButton(onClick = actions.onCloseRemoval, modifier = Modifier.testTag("pay.manager.bookingNotice.ok")) { Text(stringResource(R.string.pay_manager_ok)) } },
        modifier = Modifier.testTag("pay.manager.bookingNotice"),
    )
}

/**
 * iOS `TimesheetManagerSignSheet`: "Manager sign-off", who signs, the pad and "Sign off & finalise". The drawing belongs to
 * the total and the person's signature it was made under: when either moves it is cleared. Otherwise it stays when the phone
 * turns ([rememberSignaturePad]).
 */
@Composable
internal fun ManagerSignContent(managed: ManagerSheet, ui: SheetReviewUi, onBack: () -> Unit, onSign: (String) -> Unit, held: String? = null) {
    val pad = rememberSignaturePad(managed.request.documentId, managed.totals, managed.request.shown.text("operativeSignedAt"))
    val density = LocalDensity.current.density
    val saving = ui.busy == SIGN_KEY
    PPPage(title = stringResource(R.string.pay_manager_sign_title), tag = "pay.managerSign", onBack = onBack, systemBar = true) {
        item {
            // iOS: the heading and who signs straight on the page, only the pad on a card (`TimesheetSignaturePad`, corners of 12).
            Column(Modifier.padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 9.dp).testTag("pay.managerSign.words"), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(stringResource(R.string.pay_manager_sign_heading), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = PPInk.Ink)
                Text(
                    stringResource(R.string.pay_manager_sign_as, managed.signerName.ifBlank { stringResource(R.string.pay_line_manager_fallback) }),
                    style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.testTag("pay.managerSign.as"),
                )
            }
        }
        managed.rateNote?.let { note -> item { SignRateNote(note, "pay.managerSign.rateNote") } }
        item {
            PPCard(radius = 12.dp, tag = "pay.managerSign.card") {
                Column(Modifier.padding(12.dp)) { TimesheetSignaturePad(pad, label = stringResource(R.string.pay_review_manager_signature)) }
            }
        }
        ui.message?.takeIf { ui.entryKey == SIGN_KEY }?.let { message ->
            item { Text(message, color = PPInk.RedText, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp).spokenWhenItAppears().testTag("pay.managerSign.message")) }
        }
        held?.let { reason ->
            item { ReasonOrRetry(reason, "pay.managerSign.held", Modifier.padding(horizontal = 16.dp, vertical = 6.dp), style = MaterialTheme.typography.bodyMedium) }
        }
        item {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                GreenButton(
                    stringResource(if (saving) R.string.pay_review_saving else R.string.pay_manager_sign_off),
                    enabled = pad.hasDrawing && ui.busy == null && held == null, tag = "pay.managerSign.confirm",
                ) { SignaturePng.encodeAtScreenScale(pad.strokes, density)?.let(onSign) }
            }
        }
    }
}
