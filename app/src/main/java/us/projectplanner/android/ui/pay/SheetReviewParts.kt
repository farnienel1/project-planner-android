package us.projectplanner.android.ui.pay

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.clickable
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.R
import us.projectplanner.android.data.EntryButtons
import us.projectplanner.android.data.ManagerCorrection
import us.projectplanner.android.data.ManagerSignOff
import us.projectplanner.android.data.SheetDetail
import us.projectplanner.android.data.SheetEntry
import us.projectplanner.android.data.TimesheetEntryDecisions
import us.projectplanner.android.data.savingOn
import us.projectplanner.android.data.sheetMark
import us.projectplanner.android.data.shownReadAtMs
import us.projectplanner.android.data.shownToReviewer
import us.projectplanner.android.rulebook.TimesheetCorrection
import us.projectplanner.android.ui.components.GroupTitle
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.RowDivider
import us.projectplanner.android.ui.components.spokenWhenItAppears
import us.projectplanner.android.ui.viewer.FileViewerRequest

/**
 * Review Timesheet (parity A67), the reviewer's view of someone's sheet: iOS `OperativeTimesheetReviewView`
 * (`InvoicingView.swift` :7040–7960). Every decision on screen is the rulebook's ([SheetDetail.review]); the page only
 * draws it and passes ✓ / ✕ to [onDecide] and ⚙ (a new amount, `timesheetReviewAmountEdit`) to [onEditAmount].
 *
 * With the pay run's bookings and pay read ([SheetDetail.manager]) the page is [managerReviewItems]: the labour lines, late
 * extras and the sign-off too. These parts are what it shares with a page without them (no pay shown, or nothing read).
 */
internal data class SheetReviewActions(
    val ui: SheetReviewUi = SheetReviewUi(),
    /** The entry whose ⚙ box is open ([SheetReviewUi.key]), or null. */
    val editing: String? = null,
    val onEditing: (String?) -> Unit = {},
    /**
     * Save in the ⚙ box: the sheet, its saves made on the one the box opened with ([SheetDetail.savingOn]), the entry and the text
     * typed. The box closes ([SheetReviewUi.closed]) once it is saved, or when the sheet changed since the box opened.
     */
    val onEditAmount: (SheetDetail, SheetEntry, String) -> Unit = { _, _, _ -> },
    /** Opens an entry's file ([SheetContent] shows it in the app). */
    val onOpenFile: (FileViewerRequest) -> Unit = {},
    /** ✓ / ✕ (last, so a trailing lambda stays the decision). */
    val onDecide: (SheetEntry, String) -> Unit = { _, _ -> },
)

/** iOS's two review cards, expenses first then price work, each only when it has rows (`reviewExpensesCard`). */
internal fun LazyListScope.reviewEntries(sheet: SheetDetail, actions: SheetReviewActions) {
    val expensesDecided = sheet.expenses.any { sheet.buttons(it) == EntryButtons.DECIDE }
    val priceWorkDecided = sheet.priceWork.any { sheet.buttons(it) == EntryButtons.DECIDE }
    // A sign-off's words stand over its own button while it is there ([managerReviewItems]).
    actions.ui.message?.takeUnless { actions.ui.entryKey == SIGN_KEY && sheet.manager?.signOff is ManagerSignOff.Open }?.let { message ->
        item { Text(message, color = PPInk.RedText, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp).spokenWhenItAppears().testTag("pay.review.message")) }
    }
    if (sheet.expenses.isNotEmpty()) {
        item { GroupTitle(stringResource(if (expensesDecided) R.string.pay_review_expenses_required else R.string.pay_expenses)) }
        item {
            PPCard(radius = 14.dp, tag = "pay.review.expenses") {
                sheet.expenses.forEachIndexed { i, entry ->
                    if (i > 0) RowDivider()
                    val base = stringResource(R.string.pay_review_expense_subtitle, PayFormat.day(entry.dayKey), entry.jobNumber)
                    ReviewRow(entry, withEvidence(base, entry), sheet.buttons(entry), actions, "pay.review.expenses")
                }
            }
        }
    }
    if (sheet.priceWork.isNotEmpty()) {
        item { GroupTitle(stringResource(if (priceWorkDecided) R.string.pay_review_price_work_required else R.string.pay_price_work_tile)) }
        item {
            PPCard(radius = 14.dp, tag = "pay.review.priceWork") {
                sheet.priceWork.forEachIndexed { i, entry ->
                    if (i > 0) RowDivider()
                    val base = stringResource(R.string.pay_review_agreed_with, entry.agreedManagerName, PayFormat.day(entry.dayKey), entry.jobNumber)
                    ReviewRow(entry, withEvidence(base, entry), sheet.buttons(entry), actions, "pay.review.priceWork")
                }
            }
        }
    }
    if (sheet.review?.heldForBookingCheck == true) item {
        Text(
            stringResource(R.string.pay_review_held_for_booking_check), style = MaterialTheme.typography.bodyMedium, color = PPInk.AmberText,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp).testTag("pay.review.heldForBookingCheck"),
        )
    }
}

/**
 * iOS `TimesheetManagerAmountEditSheet`, opened by ⚙ while the reviewer may decide. Drawn by the page outside its list,
 * so scrolling never closes it. It keeps the entry it opened with, and saves over that sheet, whatever the page loads while
 * they type: an amount the person changed meanwhile is never decided on unseen (`timesheetSavePlan`, RULEBOOK §8 1.171.0).
 * [held] ([heldWords]): [sheet] is the one shown before, and it or its bookings are being read again; nothing is saved until then.
 */
@Composable
internal fun ReviewAmountEdit(sheet: SheetDetail, actions: SheetReviewActions, held: String? = null) {
    val editing = actions.editing ?: return
    val now = (sheet.expenses + sheet.priceWork).firstOrNull { SheetReviewUi.key(it) == editing && sheet.buttons(it) != EntryButtons.NONE } ?: return
    OpenedOn(editing, sheet.shownToReviewer, sheet.shownReadAtMs, now, onChanged = { actions.onEditing(null) }) { shown, entry ->
        AmountEditSheet(
            entry = entry,
            currencySymbol = sheet.currencySymbol,
            // iOS keeps the box open on a refusal: its words show in the box.
            message = actions.ui.message?.takeIf { actions.ui.entryKey == editing },
            saving = actions.ui.busy == editing,
            held = held,
            onCancel = { actions.onEditing(null) },
            onSave = { text -> actions.onEditAmount(sheet.savingOn(shown), entry, text) },
        )
    }
}

/**
 * What is open on Review Timesheet: the entry whose ⚙ box is ([SheetReviewUi.key]; null: none), whether the Sign Off page is,
 * and the sign-off Make changes was pressed on (null: not making changes; a new sign-off ends it, [making]).
 */
internal data class ReviewOpen(val editing: MutableState<String?>, val signOpen: MutableState<Boolean>, val makingOn: MutableState<String?>)

/**
 * [ReviewOpen] of the sheet [doc]. A save that closes what it was pressed in ([SheetReviewUi.closed]) closes it on the screen
 * that shows it then, also when the phone was turned while it was being saved, as [rememberSignPageOpen].
 */
@Composable
internal fun rememberReviewOpen(doc: String, ui: SheetReviewUi): ReviewOpen {
    val editing = rememberSaveable(doc) { mutableStateOf<String?>(null) }
    val signOpen = rememberSaveable(doc) { mutableStateOf(false) }
    val makingOn = rememberSaveable(doc) { mutableStateOf<String?>(null) }
    LaunchedEffect(doc, ui.closed) {
        if (ui.closed == SIGN_KEY) signOpen.value = false
        if (ui.closed == CANCEL_KEY) makingOn.value = null
        if (ui.closed == editing.value) editing.value = null
    }
    return ReviewOpen(editing, signOpen, makingOn)
}

/**
 * The box or page [name], drawn with what it opened with: the [sheet] its save is made on, and the [entry] it is about,
 * whatever the page loads while it is open. The sheet is too big to keep with the page's saved state, so after a rotation, or
 * when Android brings the app back, it is known by its mark: while the page still shows that same sheet the box carries on
 * with what was typed; if it changed meanwhile the box closes ([onChanged]), so nothing is saved over figures nobody saw.
 * [readAtMs]: when the sheet was read ([sheetMark]).
 */
@Composable
internal fun <S : JsonObject?, T> OpenedOn(name: String, sheet: S, readAtMs: Long?, entry: T, onChanged: () -> Unit, content: @Composable (sheet: S, entry: T) -> Unit) {
    key(name) {
        val mark = rememberSaveable { sheetMark(sheet, readAtMs) }
        val opened = remember { if (mark == sheetMark(sheet, readAtMs)) sheet to entry else null }
        if (opened == null) {
            LaunchedEffect(Unit) { onChanged() }
        } else {
            // By its mark too: what was typed in a box that closed this way is not typed into the next one.
            key(mark) { content(opened.first, opened.second) }
        }
    }
}

/** iOS `extraSubtitle`: "… · 2 pieces of evidence" (`claimEvidenceCountText`, nothing added for none). */
internal fun withEvidence(base: String, entry: SheetEntry): String = if (entry.evidenceCount.isEmpty()) base else "$base · ${entry.evidenceCount}"

/**
 * iOS `managerExtraRow`: title, subtitle, the decision label, the amount and, while the reviewer may decide, the action
 * bar. A declined row is drawn at 55 %. The amount follows iOS: while deciding, a declined amount is struck through in
 * grey and an edited one shows the original struck and the revised amount in blue; otherwise the amount it pays
 * ([SheetEntry.decidedAmount], `timesheetEntryEffectiveAmount`). One its person changed after it was declined pays nothing
 * until it is decided again: it says so, struck through, with neither ✓ nor ✕ chosen (web, RULEBOOK §8 1.167.0). While making
 * changes to a signed-off sheet there is no ✓. Its files open from under it (iOS `ClaimEvidenceLinks`).
 */
@Composable
internal fun ReviewRow(entry: SheetEntry, subtitle: String, buttons: EntryButtons, actions: SheetReviewActions, tag: String) {
    val waiting = entry.declinedWaiting
    val declined = entry.decision == TimesheetEntryDecisions.DECLINED
    val edited = entry.decision == "edited"
    Column(Modifier.fillMaxWidth().alpha(if (declined) 0.55f else 1f).padding(14.dp).testTag("$tag.${entry.id}"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                // iOS `managerExtraRow` :8254–8258: title and subtitle only, both struck through when declined.
                val strike = if (declined) TextDecoration.LineThrough else null
                Text(entry.title, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, textDecoration = strike)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, textDecoration = strike, modifier = Modifier.testTag("$tag.${entry.id}.subtitle"))
                // While deciding, the action bar shows the decision (iOS has no label there).
                if (waiting != null) Text(
                    waiting, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = PPInk.AmberText,
                    modifier = Modifier.padding(top = 4.dp).clip(RoundedCornerShape(12.dp)).background(PPInk.AmberTint).padding(horizontal = 8.dp, vertical = 3.dp).testTag("$tag.${entry.id}.waiting"),
                ) else if (buttons == EntryButtons.NONE) ReviewDecisionLabel(entry.decision, "$tag.${entry.id}.decision")
            }
            Column(horizontalAlignment = Alignment.End, modifier = Modifier.padding(start = 8.dp)) {
                val amount = entry.amount
                val decided = entry.decidedAmount
                when {
                    amount == null -> Unit
                    edited && decided != null && decided != amount -> {
                        Text(amount, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, textDecoration = TextDecoration.LineThrough, modifier = Modifier.testTag("$tag.${entry.id}.original"))
                        Text(decided, fontWeight = FontWeight.Bold, color = PPInk.BlueText, modifier = Modifier.testTag("$tag.${entry.id}.amount"))
                    }
                    declined || waiting != null -> Text(amount, fontWeight = FontWeight.Bold, color = PPInk.Ink2, textDecoration = TextDecoration.LineThrough, modifier = Modifier.testTag("$tag.${entry.id}.amount"))
                    else -> Text(decided ?: amount, fontWeight = FontWeight.Bold, color = PPInk.Ink, modifier = Modifier.testTag("$tag.${entry.id}.amount"))
                }
            }
        }
        EvidenceLinks(entry.evidence, entry.legacyReceipt, "$tag.${entry.id}", actions.onOpenFile)
        if (buttons != EntryButtons.NONE) {
            val busy = actions.ui.busy != null
            val saving = actions.ui.busy == SheetReviewUi.key(entry)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                // iOS `TimesheetManagerReviewActionBar`: ✓ is selected for approved, pending (read as approved) and
                // edited (`isReviewApproved`); ✕ for declined; the other one is greyed.
                val approvedLike = !declined && waiting == null
                if (buttons == EntryButtons.DECIDE) ActionButton(
                    Icons.Rounded.Check, PPInk.Green, selected = approvedLike, inactive = declined, enabled = !busy,
                    label = stringResource(R.string.pay_review_approve, entry.title), tag = "$tag.${entry.id}.approve",
                ) { actions.onDecide(entry, TimesheetEntryDecisions.APPROVED) }
                ActionButton(
                    Icons.Rounded.Close, PPInk.Red, selected = declined, inactive = approvedLike, enabled = !busy,
                    label = stringResource(R.string.pay_review_decline, entry.title), tag = "$tag.${entry.id}.decline",
                ) { actions.onDecide(entry, TimesheetEntryDecisions.DECLINED) }
                // ⚙ opens the amount box (iOS: blue on a light blue square; always there, `canEdit: true`). A line stored
                // without an amount reads as 0 and opens at 0.00, as on iOS. Only while the rulebook hides this person's
                // pay from the reviewer (`canViewPersonPay`, which iOS doesn't ask here) is there no ⚙: its box would
                // show the hidden amount (known issue #797).
                if (entry.editAmount != null) ActionButton(
                    Icons.Rounded.Settings, PPInk.Blue, selected = false, inactive = false, enabled = !busy,
                    label = stringResource(R.string.pay_review_edit, entry.title), tag = "$tag.${entry.id}.edit",
                ) { actions.onEditing(SheetReviewUi.key(entry)) }
                if (saving) Text(stringResource(R.string.pay_review_saving), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.testTag("$tag.${entry.id}.saving"))
            }
        }
    }
}

/**
 * iOS `TimesheetManagerReviewActionBar` button: 34 × 34, corners 9. Selected: filled in its colour, white symbol.
 * Inactive (the other choice is selected): grey square, grey symbol. Otherwise its colour at 14 % with a 25 % edge.
 */
@Composable
internal fun ActionButton(
    icon: ImageVector, colour: Color, selected: Boolean, inactive: Boolean, enabled: Boolean, label: String, tag: String, onClick: () -> Unit,
) {
    val background = when {
        selected -> colour
        inactive -> PPInk.SlateTint
        else -> colour.copy(alpha = 0.14f)
    }
    val tint = when {
        selected -> Color.White
        inactive -> PPInk.Ink3
        else -> colour
    }
    val edge = when {
        selected -> Color.Transparent
        inactive -> PPInk.Line
        else -> colour.copy(alpha = 0.25f)
    }
    Box(
        Modifier
            .size(34.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(background)
            .border(1.dp, edge, RoundedCornerShape(9.dp))
            .alpha(if (enabled) 1f else 0.6f)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label; this.selected = selected; role = Role.Button }
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
    }
}

/** iOS `TimesheetManagerDecision.label` / `tint`: Awaiting review (orange, also pending), Approved (green), Declined (red), Edited (blue). */
@Composable
private fun ReviewDecisionLabel(decision: String, tag: String) {
    val (text, colour) = when (decision) {
        "approved" -> stringResource(R.string.pay_decision_approved) to PPInk.GreenText
        "declined" -> stringResource(R.string.pay_decision_declined) to PPInk.RedText
        "edited" -> stringResource(R.string.pay_decision_edited) to PPInk.BlueText
        else -> stringResource(R.string.pay_decision_awaiting) to PPInk.AmberText
    }
    Text(text, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = colour, modifier = Modifier.testTag(tag))
}

/**
 * iOS "Signatures" card on Review Timesheet: each stored signature over its green line with the day and time, or "Operative
 * has not signed this week yet." (orange) and the dashed "Manager signature" box. A self-signed person's sheet has no line
 * manager's part, as on the iPhone and web.
 */
internal fun LazyListScope.reviewSignatures(sheet: SheetDetail) {
    item { GroupTitle(stringResource(R.string.pay_signatures)) }
    item {
        PPCard(radius = 14.dp, tag = "pay.review.signatures") {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (sheet.operativeSigned) {
                    SignatureImage(sheet.operativeSignatureBase64, stringResource(R.string.pay_review_operative_signature_image), "pay.review.operativeSignature")
                    Text(
                        stringResource(R.string.pay_review_operative_line, sheet.operativeSignedBy.ifBlank { stringResource(R.string.pay_operative_fallback) }, signedAt(sheet.operativeSignedAtMs, sheet.operativeSignedDayKey, sheet.timeZone)),
                        color = PPInk.GreenText, modifier = Modifier.testTag("pay.review.operativeSigned"),
                    )
                } else {
                    Text(stringResource(R.string.pay_operative_not_signed), color = PPInk.AmberText, modifier = Modifier.testTag("pay.review.notSigned"))
                }
                val counterSigned = sheet.review?.who?.subjectSelfSigned != true
                if (counterSigned && sheet.managerSigned) {
                    SignatureImage(sheet.managerSignatureBase64, stringResource(R.string.pay_review_manager_signature), "pay.review.managerSignature")
                    Text(
                        stringResource(R.string.pay_review_manager_line, sheet.managerSignedBy.ifBlank { stringResource(R.string.pay_line_manager_fallback) }, signedAt(sheet.managerSignedAtMs, sheet.managerSignedDayKey, sheet.timeZone)),
                        color = PPInk.GreenText, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("pay.review.managerSigned"),
                    )
                } else if (counterSigned) {
                    val edge = PPInk.Ink2
                    Box(
                        Modifier.fillMaxWidth().heightIn(min = 82.dp).drawBehind {
                            val dash = 5.dp.toPx()
                            drawRoundRect(edge, cornerRadius = CornerRadius(10.dp.toPx()), style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(dash, dash))))
                        }.testTag("pay.review.managerSignatureBox"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(stringResource(R.string.pay_review_manager_signature), fontFamily = FontFamily.Serif, fontStyle = FontStyle.Italic, color = PPInk.Ink2, style = MaterialTheme.typography.titleLarge)
                    }
                }
            }
        }
    }
}

/** When it was signed in the organisation's zone, as the iPhone and web say it; the day alone when only that is known. */
private fun signedAt(ms: Double?, dayKey: String?, timeZone: String): String = PayFormat.stamp(ms, timeZone, null).ifEmpty { PayFormat.day(dayKey) }

/** A stored signature (base64 PNG as `parseTimesheetStatusFields` gives it); nothing when there is none or it will not decode. */
@Composable
internal fun SignatureImage(base64: String, label: String, tag: String) {
    val bitmap: ImageBitmap? = remember(base64) {
        if (base64.isEmpty()) null
        else runCatching {
            val bytes = Base64.decode(base64.substringAfter("base64,"), Base64.DEFAULT)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
        }.getOrNull()
    }
    if (bitmap != null) {
        Image(
            bitmap, contentDescription = label, contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxWidth().heightIn(max = 90.dp).clip(RoundedCornerShape(8.dp)).background(Color.White).testTag(tag),
        )
    }
}

/**
 * iOS's sign-off section. Signed off: "Signed off" and its note (the exported wording once exported). Not yet: the
 * orange line while any entry still waits for a decision (iOS `extrasPendingReview`, the rulebook's
 * `managerDecision` "pending"), then why it cannot be signed here. Only a sheet without [SheetDetail.manager] gets that
 * far (its labour is not read); the others end with [managerReviewItems]'s "Sign off & finalise". While [correction] says
 * what may still be changed (Make changes, or why an old sheet cannot be), the note is not there, as on the iPhone and web.
 */
internal fun LazyListScope.reviewSignOff(sheet: SheetDetail, correction: ManagerCorrection? = null) {
    val exported = sheet.bucket == "exported"
    val said = correction != null && (correction.action == TimesheetCorrection.MAKE_CHANGES || correction.action == null && !exported)
    if (sheet.managerSigned || exported) {
        item {
            // iOS: a green band with corners of 12 and the note under it on the page, no card (InvoicingView.swift:7824–7842).
            Column(Modifier.padding(horizontal = 16.dp, vertical = 5.dp).fillMaxWidth().testTag("pay.review.signedOff"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(PPInk.GreenTint).padding(14.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = PPInk.GreenText, modifier = Modifier.size(20.dp))
                    Text(stringResource(R.string.pay_review_signed_off), style = MaterialTheme.typography.bodyLarge, color = PPInk.GreenText)
                }
                if (!said) Text(
                    stringResource(if (exported) R.string.pay_review_exported_note else R.string.pay_review_signed_off_note),
                    style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Normal, color = PPInk.Ink2, modifier = Modifier.testTag("pay.review.signedOffNote"),
                )
            }
        }
        return
    }
    val pending = (sheet.expenses + sheet.priceWork).any { it.decision == "pending" }
    item {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (pending) Text(stringResource(R.string.pay_review_pending_lines), color = PPInk.AmberText, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("pay.review.pending"))
            Text(stringResource(R.string.pay_review_sign_off_not_ready), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.testTag("pay.review.signOffNotReady"))
        }
    }
}
