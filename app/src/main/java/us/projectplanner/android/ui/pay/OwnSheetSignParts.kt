package us.projectplanner.android.ui.pay

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import us.projectplanner.android.R
import us.projectplanner.android.data.SheetChangeRow
import us.projectplanner.android.data.SheetChanges
import us.projectplanner.android.data.SheetDetail
import us.projectplanner.android.data.SheetLabour
import us.projectplanner.android.data.SheetSigning
import us.projectplanner.android.data.SignOffer
import us.projectplanner.android.data.SignOutcome
import us.projectplanner.android.data.SignPage
import us.projectplanner.android.ui.components.InfoRow
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.components.ReasonOrRetry
import us.projectplanner.android.ui.components.RowDivider
import us.projectplanner.android.ui.components.spokenWhenItAppears
import us.projectplanner.android.ui.site.SignaturePadState
import us.projectplanner.android.ui.site.SignaturePng
import us.projectplanner.android.ui.site.rememberSignaturePad
import us.projectplanner.android.ui.theme.ppDynamic

/**
 * Signing your own timesheet (parity A65; iOS `MyTimesheetView`'s sign area, InvoicingView.swift:3611–3725, and
 * `SignTimesheetView`, :9348–9470). Every state, figure and line manager's change is the rulebook's
 * ([us.projectplanner.android.data.OwnSheetSigning]); these parts only draw it and hand the drawing to the saver.
 */
internal data class SheetSignActions(
    val ui: SheetSignUi = SheetSignUi(),
    /** The Sign Timesheet page is open. */
    val open: Boolean = false,
    val onOpen: (Boolean) -> Unit = {},
    /** A save of the person's own on this sheet is under way: signing is not opened until it is answered. */
    val waiting: Boolean = false,
    /**
     * The confirm button: the page as it was when it opened ([SignPage.shown]) with the sheet's inputs as they are now
     * ([SignPage.request]), and the drawing (base64 PNG).
     */
    val onSign: (SignPage, String) -> Unit = { _, _ -> },
)

/**
 * The save in progress and the last refusal's words, for the sheet [documentId] only ([forSheet]). [untilSigned]: the
 * words ask whether the signature was saved, so they go once the sheet shows as signed. [closesPage]: that save closed
 * the Sign Timesheet page ([rememberSignPageOpen]); opening it again takes it back.
 */
data class SheetSignUi(
    val documentId: String? = null,
    val saving: Boolean = false,
    val message: String? = null,
    val untilSigned: Boolean = false,
    val closesPage: Boolean = false,
) {
    fun forSheet(sheetId: String): SheetSignUi = if (documentId == sheetId) this else SheetSignUi()

    /** The sheet [sheetId] is opened to be signed (again): the last refusal is answered, unless it asks whether it was saved. */
    fun opened(sheetId: String): SheetSignUi = if (documentId == sheetId && !saving && !untilSigned) SheetSignUi() else this
}

/**
 * Whether the Sign Timesheet page of the sheet [doc] is open. An answer that closes it ([SheetSignUi.closesPage]) closes
 * it on the screen that shows it then, also when the phone was turned while the signature was being saved.
 */
@Composable
internal fun rememberSignPageOpen(doc: String, ui: SheetSignUi): MutableState<Boolean> {
    val open = rememberSaveable(doc) { mutableStateOf(false) }
    LaunchedEffect(doc, ui.closesPage) { if (ui.closesPage) open.value = false }
    return open
}

/** What one press of the confirm button leaves on the screen: its words, and whether the Sign Timesheet page closes. */
internal data class SignAnswer(val ui: SheetSignUi) {
    val closesPage: Boolean get() = ui.closesPage

    companion object {
        /**
         * The page closes once the server has the signature, and when what they sign for changed since they opened it
         * ([SignOutcome.Changed]): the drawing goes with it. Any other refusal keeps the page and its drawing.
         */
        fun of(sheetId: String, outcome: SignOutcome, words: (Int) -> String): SignAnswer = SignAnswer(
            SheetSignUi(
                documentId = sheetId,
                message = when (outcome) {
                    SignOutcome.Signed, SignOutcome.AlreadySigning -> null
                    is SignOutcome.Offline -> outcome.message
                    SignOutcome.RulesUnavailable -> words(R.string.engine_failed)
                    is SignOutcome.NotLoaded -> outcome.message
                    is SignOutcome.Refused -> outcome.message
                    is SignOutcome.Changed -> outcome.message
                    SignOutcome.NotNow -> words(R.string.pay_sign_not_now)
                    is SignOutcome.Failed -> outcome.message
                    SignOutcome.Unconfirmed -> words(R.string.pay_sign_unconfirmed)
                },
                untilSigned = outcome == SignOutcome.Unconfirmed,
                closesPage = outcome == SignOutcome.Signed || outcome is SignOutcome.Changed,
            ),
        )
    }
}

/** The bottom of the person's own sheet: the note, then the button, the words that hold it, or the signatures. */
internal fun LazyListScope.ownSheetSigning(sheet: SheetDetail, signing: SheetSigning, actions: SheetSignActions) {
    item {
        SignWarning(stringResource(if (signing.counterSigned) R.string.pay_sign_note_counter_signed else R.string.pay_sign_note_self_signed), "pay.sheet.signNote")
    }
    actions.ui.message?.takeUnless { actions.ui.untilSigned && signing.offer == SignOffer.Signed }?.let { message ->
        item { Text(message, color = PPInk.RedText, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp).spokenWhenItAppears().testTag("pay.sheet.signMessage")) }
    }
    when (val offer = signing.offer) {
        is SignOffer.Held -> item {
            // The words over the sheet's Retry, when what holds the signature is that failed read.
            val failure = failureBehind(sheet, offer.message)?.words(sheet)
            Text(
                failure ?: offer.message, style = MaterialTheme.typography.bodyMedium, color = if (offer.failed || failure != null) PPInk.RedText else PPInk.Ink2,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp).testTag("pay.sheet.signHeld"),
            )
        }
        is SignOffer.Open -> item {
            Button(
                onClick = { actions.onOpen(true) },
                enabled = !actions.waiting,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = PPInk.BlueFill, contentColor = Color.White),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth().heightIn(min = 48.dp).testTag("pay.sheet.sign"),
            ) {
                Icon(Icons.Rounded.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
                Text(
                    offer.againLabel ?: stringResource(R.string.pay_sign_continue),
                    fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 8.dp),
                )
            }
        }
        SignOffer.Signed -> item {
            SignatureLine(
                sheet.operativeSignatureBase64, stringResource(R.string.pay_sign_your_signature),
                stringResource(
                    R.string.pay_signed_by, sheet.operativeSignedBy.ifBlank { stringResource(R.string.pay_operative_fallback) },
                    PayFormat.stamp(sheet.operativeSignedAtMs, sheet.timeZone, null),
                ),
                "pay.sheet.signedBy",
            )
        }
    }
    // iOS: a self-signed person's sheet shows no line manager, nor one whose signature the changed bookings undid.
    if (signing.counterSigned && sheet.managerSigned && (sheet.labour as? SheetLabour.Ready)?.reopened != true) item {
        SignatureLine(
            sheet.managerSignatureBase64, stringResource(R.string.pay_review_manager_signature),
            stringResource(
                R.string.pay_manager_signed, sheet.managerSignedBy.ifBlank { stringResource(R.string.pay_line_manager_fallback) },
                PayFormat.stamp(sheet.managerSignedAtMs, sheet.timeZone, null),
            ),
            "pay.sheet.managerSigned",
        )
    }
}

/** A stored signature over its green line (iOS: the image 88 high in a thin border, the words centred under it). */
@Composable
private fun SignatureLine(base64: String, label: String, words: String, tag: String) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SignatureImage(base64, label, "$tag.image")
        Text(
            words, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.GreenText,
            textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().testTag(tag),
        )
    }
}

/** iOS's note with the red triangle, on the "required" red tint. */
@Composable
private fun SignWarning(text: String, tag: String) = SignNote(text, tag, tint = PPInk.RedTint, mark = PPInk.Red, ink = PPInk.RedText)

/** Days without a rate, in the rulebook's words ([SignPage.rateNote]): amber, and read before signing. The signature goes ahead. */
@Composable
internal fun SignRateNote(text: String, tag: String) = SignNote(text, tag, tint = PPInk.AmberTint, mark = PPInk.Amber, ink = PPInk.AmberText)

@Composable
private fun SignNote(text: String, tag: String, tint: Color, mark: Color, ink: Color) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).clip(RoundedCornerShape(12.dp)).background(tint).padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(Icons.Rounded.Warning, contentDescription = null, tint = mark, modifier = Modifier.size(20.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = ink, modifier = Modifier.spokenWhenItAppears().testTag(tag))
    }
}

/** The Sign Timesheet page as the sheet last offered it. */
private class OfferedPage(val page: SignPage, val period: String, val counterSigned: Boolean)

/**
 * The Sign Timesheet page over the sheet, while it is open. It keeps the figures it opened with and the drawing made under
 * them, whatever the sheet behind it loads meanwhile (RULEBOOK §8 1.167.0: a person signs the figures they saw): the save
 * compares the two and refuses, with the message, when something changed. When the sheet cannot be signed for the moment
 * (the signal went, so its bookings or the whole sheet load again) the page stays too, with the reason and no confirm. It
 * goes once the sheet is signed or is no longer the person's to sign.
 */
@Composable
internal fun SignTimesheetSheet(state: PageState<SheetDetail>, actions: SheetSignActions) {
    val last = remember { arrayOfNulls<OfferedPage>(1) }
    val opened = remember { arrayOfNulls<OfferedPage>(1) }
    val sheet = (state as? PageState.Ready)?.value
    val offer = sheet?.signing?.offer
    if (sheet != null && offer is SignOffer.Open) {
        last[0] = OfferedPage(offer.page, PayFormat.compactRun(sheet.startDayKey, sheet.endDayKey), sheet.signing?.counterSigned == true)
    }
    val held = when {
        state == PageState.Loading -> stringResource(R.string.loading)
        state == PageState.RulesUnavailable -> stringResource(R.string.engine_failed)
        else -> (offer as? SignOffer.Held)?.message
    }
    if (held == null && offer !is SignOffer.Open) last[0] = null
    val now = last[0]
    if (now == null || !actions.open) {
        opened[0] = null
        return
    }
    val shown = opened[0] ?: now.also { opened[0] = it }
    Dialog(onDismissRequest = { actions.onOpen(false) }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        SignTimesheetContent(
            page = shown.page, period = shown.period, counterSigned = shown.counterSigned,
            ui = actions.ui, onBack = { actions.onOpen(false) }, onSign = { drawing -> actions.onSign(shown.page.copy(request = now.page.request), drawing) }, held = held,
        )
    }
}

/**
 * iOS `SignTimesheetView`: "You're approving" with the period, the figures and the navy total, the line manager's changes
 * when there are any, the signature, the statement and the confirm button. A drawing belongs to the figures it was made
 * under: given others, the page clears it ([SignTimesheetSheet] keeps the figures it opened with). Under the same ones it stays
 * when the phone turns ([rememberSignaturePad]), unless the sheet or a booking changed meanwhile, also under equal totals
 * ([SignPage.shown]): the page is then made from the new ones, and the save would no longer see that anything moved.
 * [held]: why it cannot be signed just now; the drawing stays and the confirm button waits.
 */
@Composable
internal fun SignTimesheetContent(
    page: SignPage, period: String, counterSigned: Boolean, ui: SheetSignUi, onBack: () -> Unit, onSign: (String) -> Unit, held: String? = null,
) {
    val pad = rememberSignaturePad(page.request.documentId, period, page.labour, page.priceWork, page.expenses, page.total, page.changes, page.shown)
    val density = LocalDensity.current.density
    PPPage(title = stringResource(R.string.pay_sign_title), tag = "pay.sign", onBack = onBack, systemBar = true) {
        item {
            PPCard(radius = 14.dp, tag = "pay.sign.approving") {
                Text(
                    stringResource(R.string.pay_sign_approving), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                    color = PPInk.Ink, modifier = Modifier.padding(14.dp),
                )
                RowDivider(14.dp)
                InfoRow(stringResource(R.string.pay_sign_period), period, "pay.sign.period")
                InfoRow(stringResource(R.string.pay_sign_hours), page.labour, "pay.sign.hours")
                InfoRow(stringResource(R.string.pay_sign_price_work), page.priceWork, "pay.sign.priceWork")
                InfoRow(stringResource(R.string.pay_expenses), page.expenses, "pay.sign.expenses")
                TotalsRow(
                    Modifier.padding(14.dp).clip(RoundedCornerShape(12.dp)).background(SignTotalNavy).padding(12.dp).testTag("pay.sign.total"),
                    label = { Text(stringResource(R.string.pay_sign_total), style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.75f)) },
                ) {
                    Text(page.total, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = Color.White)
                }
            }
        }
        page.rateNote?.let { note -> item { SignRateNote(note, "pay.sign.rateNote") } }
        page.changes?.let { changes -> item { SheetChangesCard(changes, "pay.sign.changes") } }
        item {
            PPCard(radius = 14.dp, tag = "pay.sign.signature") {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.pay_sign_your_signature), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                    Text(
                        stringResource(R.string.pay_sign_signing_as, page.signerName.ifBlank { stringResource(R.string.pay_operative_fallback) }),
                        style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.testTag("pay.sign.signingAs"),
                    )
                    TimesheetSignaturePad(pad)
                    Text(stringResource(R.string.pay_sign_above), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
                }
            }
        }
        item { SignWarning(stringResource(R.string.pay_sign_statement), "pay.sign.statement") }
        ui.message?.let { message ->
            item { Text(message, color = PPInk.RedText, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp).spokenWhenItAppears().testTag("pay.sign.message")) }
        }
        held?.let { reason ->
            item { ReasonOrRetry(reason, "pay.sign.held", Modifier.padding(horizontal = 20.dp, vertical = 6.dp), style = MaterialTheme.typography.bodyMedium) }
        }
        item {
            Button(
                onClick = { SignaturePng.encodeAtScreenScale(pad.strokes, density)?.let(onSign) },
                enabled = pad.hasDrawing && !ui.saving && held == null,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = PPInk.GreenFill, contentColor = Color.White),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp).fillMaxWidth().heightIn(min = 48.dp).testTag("pay.sign.confirm"),
            ) {
                Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                Text(
                    stringResource(
                        when {
                            ui.saving -> R.string.pay_review_saving
                            counterSigned -> R.string.pay_sign_confirm_counter_signed
                            else -> R.string.pay_sign_confirm_self_signed
                        },
                    ),
                    fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 8.dp),
                )
            }
        }
    }
}

/** iOS `Color(red: 0.055, green: 0.122, blue: 0.2)`, the total's bar in both modes. */
private val SignTotalNavy = Color(0xFF0E1F33)

/** iOS `TimesheetSignaturePad`: "Signature" and Clear over a dashed box 120 high. */
@Composable
internal fun TimesheetSignaturePad(state: SignaturePadState, label: String = stringResource(R.string.pay_sign_your_signature)) {
    val ink = ppDynamic(SignaturePng.INK, Color(0xFFF2F5F9))
    val edge = PPInk.Ink2.copy(alpha = 0.45f)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.pay_sign_signature), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Medium, color = PPInk.Ink2)
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { state.clear() }, enabled = state.hasDrawing, modifier = Modifier.testTag("pay.sign.clear")) {
                Text(stringResource(R.string.pay_sign_clear), fontWeight = FontWeight.SemiBold, color = if (state.hasDrawing) PPInk.BlueText else PPInk.Ink2)
            }
        }
        Box(
            Modifier.fillMaxWidth().height(120.dp).clip(RoundedCornerShape(10.dp)).background(PPInk.SlateTint)
                .pointerInput(state) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        down.consume()
                        state.start(down.position)
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            state.extend(change.position)
                            change.consume()
                        }
                    }
                }
                .testTag("pay.sign.pad")
                .clearAndSetSemantics { contentDescription = label },
        ) {
            Canvas(Modifier.fillMaxSize()) {
                // iOS: `StrokeStyle(lineWidth: 1.2, dash: [5])`.
                val line = 1.2.dp.toPx()
                val dash = 5.dp.toPx()
                drawRoundRect(
                    edge, Offset(line / 2, line / 2), Size(size.width - line, size.height - line), CornerRadius(10.dp.toPx()),
                    Stroke(line, pathEffect = PathEffect.dashPathEffect(floatArrayOf(dash, dash))),
                )
                val width = SignaturePng.STROKE_DP.dp.toPx()
                state.strokes.forEach { points -> drawInk(points, ink, width) }
            }
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawInk(points: List<Offset>, ink: Color, width: Float) {
    val first = points.firstOrNull() ?: return
    if (points.size == 1) {
        drawCircle(ink, radius = width / 2, center = first)
        return
    }
    val path = Path().apply {
        moveTo(first.x, first.y)
        points.drop(1).forEach { lineTo(it.x, it.y) }
    }
    drawPath(path, ink, style = Stroke(width = width, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

/** iOS `TimesheetChangesCard`: what the line manager changed, a few rows until "Show all (N)" is pressed. */
@Composable
internal fun SheetChangesCard(changes: SheetChanges, tag: String) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    SheetPartCard(radius = 14.dp, tag = tag) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(changes.heading, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = PPInk.Ink)
                if (changes.summary.isNotEmpty()) Text(changes.summary, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
            }
            Text(changes.rows.size.toString(), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = PPInk.Ink2, modifier = Modifier.padding(start = 8.dp))
        }
        (if (expanded) changes.rows else changes.rows.take(changes.collapsedCount)).forEachIndexed { i, row ->
            RowDivider(0.dp)
            SheetChangeLine(row, "$tag.row.$i")
        }
        changes.showAllLabel?.let { showAll ->
            RowDivider(0.dp)
            TextButton(onClick = { expanded = !expanded }, modifier = Modifier.testTag("$tag.showAll")) {
                Text(if (expanded) stringResource(R.string.pay_changes_show_fewer) else showAll, fontWeight = FontWeight.SemiBold, color = PPInk.BlueText)
            }
        }
    }
}

@Composable
private fun SheetChangeLine(row: SheetChangeRow, tag: String) {
    // The largest text leaves no room beside the booking's words: what changed then goes under them.
    val stacked = LocalDensity.current.fontScale > 1.3f
    val words = @Composable { modifier: Modifier ->
        Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (row.dayLabel.isNotEmpty()) Text(row.dayLabel, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
            Text(row.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
        }
    }
    val change = @Composable { modifier: Modifier ->
        val align = if (stacked) TextAlign.Start else TextAlign.End
        Column(modifier, horizontalAlignment = if (stacked) Alignment.Start else Alignment.End, verticalArrangement = Arrangement.spacedBy(3.dp)) {
            row.beforeText?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, textDecoration = TextDecoration.LineThrough, textAlign = align) }
            row.afterText?.let { Text(it, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = PPInk.Ink, textAlign = align) }
            val (colour, tint) = when (row.tone) {
                "green" -> PPInk.GreenText to PPInk.GreenTint
                "red" -> PPInk.RedText to PPInk.RedTint
                else -> PPInk.AmberText to PPInk.AmberTint
            }
            Text(
                row.chipLabel, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = colour,
                modifier = Modifier.clip(CircleShape).background(tint).padding(horizontal = 7.dp, vertical = 2.dp),
            )
        }
    }
    val line = Modifier.fillMaxWidth().testTag(tag).clearAndSetSemantics { contentDescription = row.accessibilityLabel }.padding(horizontal = 12.dp, vertical = 10.dp)
    if (stacked) {
        Column(line, verticalArrangement = Arrangement.spacedBy(6.dp)) { words(Modifier); change(Modifier) }
    } else {
        Row(line, verticalAlignment = Alignment.CenterVertically) { words(Modifier.weight(1f).padding(end = 10.dp)); change(Modifier) }
    }
}
