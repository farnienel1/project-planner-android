package us.projectplanner.android.ui.pay

import androidx.compose.runtime.key
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccessTime
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Warning
import us.projectplanner.android.ui.components.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import us.projectplanner.android.ui.components.ModalBottomSheet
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.R
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.data.OvertimeCardView
import us.projectplanner.android.data.OvertimeChoiceLook
import us.projectplanner.android.data.OvertimeLineView
import us.projectplanner.android.data.OvertimePage
import us.projectplanner.android.data.OvertimeWork
import us.projectplanner.android.data.PayLoad
import us.projectplanner.android.data.Session
import us.projectplanner.android.rulebook.OvertimeOfflineAction
import us.projectplanner.android.rulebook.OvertimeReportCheck
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.applock.ShareOnceUnlocked
import us.projectplanner.android.ui.components.EmptyCard
import us.projectplanner.android.ui.components.GroupTitle
import us.projectplanner.android.ui.components.IconTile
import us.projectplanner.android.ui.components.LoadingRow
import us.projectplanner.android.ui.components.LocalAskAgain
import us.projectplanner.android.ui.components.LocalAskingAgain
import us.projectplanner.android.ui.components.NotReadCard
import us.projectplanner.android.ui.components.OvertimeTile
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.RowDivider
import us.projectplanner.android.ui.components.StatusPill
import us.projectplanner.android.ui.components.spokenWhenItAppears
import us.projectplanner.android.ui.nav.Routes
import us.projectplanner.android.ui.nav.startsAgainAfter
import us.projectplanner.android.ui.session.SessionDataViewModel
import us.projectplanner.android.ui.theme.PPColor
import us.projectplanner.android.ui.theme.PPFamily
import us.projectplanner.android.ui.theme.PPFont
import java.util.Locale
import us.projectplanner.android.ui.components.SaidUnderThePage

/**
 * Overtime lines (wave 5 slice 3, parity A68): the twin of iOS `OvertimeLinesView` (`Views/Overtime/OvertimeViews.swift`).
 * The person marks ✓ ✕ ⚙ and sends for approval, withdraws, generates the report; a line manager or admin returns a
 * request; somebody who may change their own booking at once does so with the same ✓ ✕ ⚙ (`canEditOwnBookingOvertime`
 * `direct`). Every label, figure, state and button readiness is the rulebook's ([OvertimeController]).
 */
@Composable
fun OvertimeLinesPage(session: Session, shared: SessionDataViewModel, person: String, start: String, end: String, onBack: () -> Unit) {
    val vm: OvertimeViewModel = hiltViewModel(key = "overtime|$person|$start|$end")
    vm.startsAgainAfter(shared.openPages) {
        it.route == Routes.OVERTIME_LINES && (it.arg("person") ?: session.uid) == person && it.arg("start").orEmpty() == start && it.arg("end").orEmpty() == end
    }
    val controller = remember(session.uid, session.organizationId, person, start, end) { vm.open(session, shared, person, start, end) }
    val ui by controller.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { runCatching { OvertimeReportPdf.clean(context) } } }
    ShareOnceUnlocked(ui.share) { report ->
        val file = vm.reportPdf(report) ?: return@ShareOnceUnlocked controller.shareFailed()
        OvertimeReportPdf.share(context, file)
        controller.shared()
    }
    OvertimeWorkContent(ui, controller, onBack)
}

@Composable
internal fun OvertimeWorkContent(ui: OvertimeUi, c: OvertimePageActions, onBack: () -> Unit) {
    val ready = (ui.page as? PayLoad.Ready)?.value
    // A manager's ✓, ✕ and Return stand on each card, far from the end of the page where iOS says what came of them.
    SaidUnderThePage(ui.message?.takeIf { ready != null && !ready.mine && ready.visible }?.let { { MessageText(it, c) } }) { OvertimeWorkPage(ui, c, ready, onBack) }
    ui.confirm?.let { confirm ->
        val w = confirm.warning
        AlertDialog(
            onDismissRequest = c::dismissConfirm,
            title = { Text(w.text("title").orEmpty()) },
            text = { Text(listOfNotNull(w.text("summary"), w.text("body"), w.text("footnote")).filter(String::isNotBlank).joinToString("\n\n")) },
            dismissButton = { TextButton(onClick = c::dismissConfirm, modifier = Modifier.testTag("overtime.delete.back")) { Text(w.text("back").orEmpty()) } },
            confirmButton = {
                TextButton(onClick = c::confirmDelete, modifier = Modifier.testTag("overtime.delete.confirm")) { Text(w.text("confirm").orEmpty(), color = PPInk.RedText) }
            },
        )
    }
    ui.early?.let { early ->
        AlertDialog(
            onDismissRequest = c::dismissEarly,
            title = { Text(early.title) },
            text = { Text(early.message) },
            dismissButton = { TextButton(onClick = c::dismissEarly, modifier = Modifier.testTag("overtime.early.cancel")) { Text(early.cancel) } },
            confirmButton = {
                TextButton(
                    onClick = c::generateAnyway, enabled = ui.view?.generate?.ready == true && ui.enabled(OvertimeOfflineAction.REPORT),
                    modifier = Modifier.testTag("overtime.early.confirm"),
                ) { Text(early.confirm) }
            },
        )
    }
    ui.cog?.let { target -> OvertimeCogSheet(target, c) }
}

@Composable
private fun OvertimeWorkPage(ui: OvertimeUi, c: OvertimePageActions, ready: OvertimePage?, onBack: () -> Unit) {
    PPPage(
        plainBar = true,
        // iOS: "Overtime · 26 Nov – 25 Dec". Whose it is, under it, is Android's.
        title = ready?.let { stringResource(R.string.pay_overtime_of, it.rangeTitle) } ?: stringResource(R.string.pay_overtime),
        tag = "overtime.lines",
        onBack = onBack,
        subtitle = ready?.personName,
    ) {
        when (val page = ui.page) {
            PayLoad.Loading -> item { LoadingRow("overtime.lines") }
            PayLoad.RulesUnavailable -> rulesMissing(c)
            is PayLoad.Ready -> body(page.value, page.unread, ui, c)
        }
    }
}

private fun LazyListScope.rulesMissing(c: OvertimePageActions) {
    item {
        Column(Modifier.padding(24.dp).testTag("overtime.lines.rulesUnavailable")) {
            Text(stringResource(R.string.engine_failed))
            TextButton(onClick = c::retry, modifier = Modifier.testTag("overtime.lines.retry")) { Text(stringResource(R.string.try_again)) }
        }
    }
}

private fun LazyListScope.body(page: OvertimePage, unread: NotRead?, ui: OvertimeUi, c: OvertimePageActions) {
    if (page.payFailed) {
        item { Note(stringResource(R.string.pay_own_details_failed), "overtime.lines.payFailed") }
        return
    }
    if (page.visible && (ui.rulesMissing || ui.view == null || ui.labels == null)) {
        if (ui.rulesMissing) rulesMissing(c) else item { LoadingRow("overtime.lines") }
        return
    }
    if (!page.visible) {
        item { Note(stringResource(R.string.pay_person_not_visible), "overtime.lines.notVisible") }
        return
    }
    val view = ui.view ?: return
    val labels = ui.labels ?: return
    if (page.incomplete && unread == null) item { Note(stringResource(R.string.ot_incomplete), "overtime.lines.incomplete", PPInk.RedText) }
    ui.offlineMessage?.let { item { Note(it, "overtime.lines.offline", PPInk.Ink2) } }
    if (unread != null) item { NotReadCard(unread, "overtime.lines") }
    else if (page.lines.isEmpty()) item { EmptyCard(page.emptyMessage, "overtime.lines.empty") }
    items(view.lines.size) { i -> LineCard(view.lines[i], ui, c) }
    if (page.lines.isNotEmpty()) {
        item { Note(stringResource(R.string.pay_total_hours, page.totalLabel, page.totalText), "overtime.lines.total", PPInk.Ink) }
    }
    if (!page.mine) {
        items(view.cards.size) { i -> RequestCard(view.cards[i], page, ui, c, labels) }
    } else {
        view.submit?.let { submit ->
            item {
                Primary(labels.send, submit.ready && ui.enabled(OvertimeOfflineAction.SEND), "overtime.sendForApproval", c::send)
                if (!submit.ready && page.lines.isNotEmpty()) submit.message?.let { Note(it, "overtime.sendForApproval.note", PPInk.Ink2) }
            }
        }
        view.generate?.let { generate ->
            item {
                Primary(labels.generate, generate.ready && ui.enabled(OvertimeOfflineAction.REPORT), "overtime.generateReport", c::generate)
                // Without the rule's reason a list is still being read ([OvertimePage.stillReading]).
                if (!generate.ready && page.lines.isNotEmpty()) Note(generate.message ?: stringResource(R.string.loading), "overtime.generateReport.note", PPInk.Ink2)
                if (generate.retry) LocalAskAgain.current?.let { askAgain ->
                    val asking by LocalAskingAgain.current.collectAsStateWithLifecycle()
                    TextButton(onClick = askAgain, enabled = !asking, modifier = Modifier.padding(horizontal = 8.dp).testTag("overtime.generateReport.retry")) {
                        Text(stringResource(R.string.try_again))
                    }
                }
            }
        }
        items(page.pending.size) { i ->
            val card = page.pending[i]
            OutlinedButton(
                onClick = { c.withdraw(card.id) },
                enabled = ui.enabled(OvertimeOfflineAction.WITHDRAW),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth().testTag("overtime.withdraw.${card.id}"),
            ) { Text(stringResource(R.string.ot_withdraw, card.rangeTitle)) }
        }
    }
    if (page.mine) ui.message?.let { message -> item { MessageText(message, c) } }
    if (page.reports.isNotEmpty()) {
        item { GroupTitle(page.reportsTitle) }
        if (page.reports.any { it.check == OvertimeReportCheck.Unread }) item { Note(page.reportsUnchecked, "overtime.reports.unchecked") }
        items(page.reports.size) { i ->
            val report = page.reports[i]
            CheckedReportTile(
                stringResource(R.string.ot_report_hours, report.rows.text("totalValue").orEmpty()), listOf(report.generated), report.check,
                checking = page.reportChecking, outOfDate = labels.outOfDate, tag = "overtime.report.${report.id}", outOfDateTag = "overtime.report.outOfDate",
            ) { c.share(report.rows) }
        }
    }
}

/**
 * A saved overtime report as its [check] leaves it (`overtimeReportCheck`), here and on Past PAYE payruns: "Out of date" under the
 * tile, or the PDF waits with [checking] under it. A report that could not be checked looks as before: a sentence above the list says so.
 */
@Composable
internal fun CheckedReportTile(
    title: String, details: List<String>, check: OvertimeReportCheck, checking: String, outOfDate: String, tag: String, outOfDateTag: String, onShare: () -> Unit,
) {
    val waits = check == OvertimeReportCheck.Checking
    Column {
        OvertimeTile(
            title, tag, onShare, enabled = !waits,
            subtitle = (details + if (waits) checking else stringResource(R.string.ot_share_pdf)).filter(String::isNotBlank).joinToString(" · "),
        )
        // iOS `savedReports`: under the tile, from where its words start.
        if (check == OvertimeReportCheck.OutOfDate) StatusPill(
            outOfDate, PPInk.Amber, PPInk.AmberTint, Modifier.padding(start = 30.dp, end = 16.dp, bottom = 6.dp).testTag(outOfDateTag),
        )
    }
}

/** Overtime before and after the working day, a line each (`overtimePartLines`, `overtimeRequestPartLines`), struck as its figure is. */
@Composable
private fun PartLines(parts: List<String>, tag: String, struck: Boolean = false) {
    parts.forEachIndexed { i, part ->
        Text(
            part, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.testTag("$tag.$i"),
            textDecoration = if (struck) TextDecoration.LineThrough else null,
        )
    }
}

@Composable
private fun MessageText(message: OvertimeMessage, c: OvertimePageActions) {
    when (message) {
        is OvertimeMessage.Text -> Note(message.text, "overtime.message", PPInk.Ink)
        OvertimeMessage.Kind.Sent -> Note(stringResource(R.string.ot_sent), "overtime.message", PPInk.Ink)
        OvertimeMessage.Kind.ReportSaved -> Note(stringResource(R.string.ot_report_saved), "overtime.message", PPInk.Ink)
        OvertimeMessage.Kind.PendingSync -> Note(stringResource(R.string.ot_pending_sync), "overtime.message", PPInk.Ink)
        OvertimeMessage.Kind.NothingOutside -> Note(stringResource(R.string.ot_nothing_outside), "overtime.message", PPInk.Ink)
        OvertimeMessage.Kind.NotAllowed -> Note(stringResource(R.string.ot_not_allowed), "overtime.message", PPInk.Ink)
        OvertimeMessage.Kind.RulesUnavailable -> Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp).testTag("overtime.message.rulesUnavailable")) {
            Text(stringResource(R.string.engine_failed), color = PPInk.RedText, modifier = Modifier.spokenWhenItAppears())
            TextButton(onClick = c::retry) { Text(stringResource(R.string.try_again)) }
        }
    }
}

// MARK: - The person's line

@Composable
private fun LineCard(line: OvertimeLineView, ui: OvertimeUi, c: OvertimePageActions) {
    val item = line.item
    val l = item.line
    PPCard(tag = "overtime.line.${item.bookingId}") {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        l.text("title").orEmpty(),
                        fontWeight = FontWeight.SemiBold,
                        color = PPInk.Ink,
                        textDecoration = if (line.gone) TextDecoration.LineThrough else null,
                    )
                    Text(item.detail, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
                    PartLines(item.parts, "overtime.line.${item.bookingId}.part", line.struck)
                }
                Spacer(Modifier.width(8.dp))
                FigureStack(line.figure.ifEmpty { "0h" }, line.struck, line.replacement, "overtime.line.${item.bookingId}.figure")
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val state = l.text("state").orEmpty()
                    val (colour, tint) = stateColours(state)
                    StatusPill(l.text("stateLabel").orEmpty(), colour, tint, Modifier.testTag("overtime.line.${item.bookingId}.state"))
                    val sentLook = line.look
                    if (line.unsent && sentLook != null) {
                        Text(stringResource(R.string.ot_not_sent, sentLook.label), style = MaterialTheme.typography.labelSmall, color = PPInk.Ink2)
                    }
                }
                val look = line.look
                if (item.booking != null && look != null) {
                    DecisionButtons(
                        look = look,
                        enabled = if (item.mode == OvertimeWork.DIRECT) ui.enabled(OvertimeOfflineAction.DECIDE) else !line.locked && ui.enabled(OvertimeOfflineAction.SEND),
                        cross = stringResource(R.string.ot_cross_mine),
                        tick = stringResource(R.string.ot_tick_mine),
                        tag = "overtime.line.${item.bookingId}",
                        onCross = { c.cross(item) },
                        onTick = { c.tick(item) },
                        onCog = { c.openCog(item) },
                    )
                }
            }
        }
    }
}

/** The pill colour of a line state (as iOS / web `stateHue`): look only. */
private fun stateColours(state: String): Pair<Color, Color> = when (state) {
    "returnedApproved", "returnedChanged", "confirmed" -> PPInk.Green to PPInk.GreenTint
    "returnedDeclined", "deleted", "cancelled" -> PPInk.Red to PPInk.RedTint
    "needsReview", "reopened", "changedSinceRequest" -> PPInk.Amber to PPInk.AmberTint
    else -> PPInk.Blue to PPInk.BlueTint
}

@Composable
private fun FigureStack(current: String, struck: Boolean, replacement: String?, tag: String) {
    Column(horizontalAlignment = Alignment.End, modifier = Modifier.testTag(tag)) {
        Text(
            current,
            fontWeight = if (struck) FontWeight.Normal else FontWeight.Bold,
            color = if (struck) PPInk.Ink2 else PPInk.Ink,
            textDecoration = if (struck) TextDecoration.LineThrough else null,
        )
        replacement?.let { Text(it, fontWeight = FontWeight.Bold, color = PPInk.Ink) }
    }
}

/** ✕ ✓ ⚙ as circles drawn from the rulebook's look (`overtimeChoiceView`: "filled", "grey" or "idle"). iOS `OvertimeLineDecisionButtons`. */
@Composable
private fun DecisionButtons(
    look: OvertimeChoiceLook,
    enabled: Boolean,
    cross: String,
    tick: String,
    tag: String,
    onCross: () -> Unit,
    onTick: () -> Unit,
    onCog: () -> Unit,
) {
    Row {
        Mark(Icons.Rounded.Close, look.cross, PPColor.Danger, cross, enabled, "$tag.cross", onCross)
        // iOS `OvertimeLineDecisionStyle.tickGreen`: the deep green of the jobs family.
        Mark(Icons.Rounded.Check, look.tick, PPFamily.Sites.bottom, tick, enabled, "$tag.tick", onTick)
        Mark(Icons.Rounded.Settings, look.cog, PPColor.Brand, stringResource(R.string.ot_cog), enabled, "$tag.cog", onCog)
    }
}

private const val FILLED = "filled"
private const val GREY = "grey"

/**
 * One circle, 34 across on a 44 dp button: filled with a white symbol when it is the choice, outlined in its colour
 * while nothing is chosen, grey when another one is (still to be tapped). The whole circle fades while it cannot be used.
 */
@Composable
private fun Mark(icon: ImageVector, look: String, colour: Color, label: String, enabled: Boolean, tag: String, onClick: () -> Unit) {
    val filled = look == FILLED
    val (line, symbol) = when (look) {
        FILLED -> colour to Color.White
        GREY -> PPInk.Ink2.copy(alpha = 0.35f) to PPInk.Ink2.copy(alpha = 0.55f)
        else -> colour.copy(alpha = 0.85f) to colour
    }
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(44.dp).testTag(tag).semantics { contentDescription = label; if (filled) selected = true }) {
        Box(
            Modifier.size(34.dp).alpha(if (enabled) 1f else 0.4f).clip(CircleShape).background(if (filled) colour else Color.Transparent).border(1.5.dp, line, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = symbol, modifier = Modifier.size(18.dp))
        }
    }
}

// MARK: - A request to return

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RequestCard(card: OvertimeCardView, page: OvertimePage, ui: OvertimeUi, c: OvertimePageActions, labels: OvertimeLabels) {
    PPCard(tag = "overtime.request.${card.card.id}") {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(card.card.title, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
            card.lines.forEach { line ->
                val id = line.item.bookingId
                Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.testTag("overtime.review.$id")) {
                    Row(verticalAlignment = Alignment.Top) {
                        // iOS `describe` and `bookingNote`: one line that says the day, what is asked and why it is left out.
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(
                                listOfNotNull(line.dayLabel, line.item.text, line.note).joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall, color = PPInk.Ink, modifier = Modifier.testTag("overtime.review.$id.text"),
                            )
                            PartLines(line.item.parts, "overtime.review.$id.part")
                        }
                        Spacer(Modifier.width(8.dp))
                        val look = line.look
                        if (look != null && look.cog == FILLED && look.newFigure != null) {
                            FigureStack(look.oldFigure, true, look.newFigure, "overtime.review.$id.figure")
                        }
                    }
                    // Side by side as on the iPhone where there is room; else ✕ ✓ ⚙ go under the words, never squeezed out by them.
                    FlowRow(
                        Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        line.look?.takeIf { it.label.isNotEmpty() }?.let { look ->
                            val (colour, tint) = when {
                                look.cross == FILLED -> PPInk.Red to PPInk.RedTint
                                look.tick == FILLED -> PPInk.Green to PPInk.GreenTint
                                else -> PPInk.Amber to PPInk.AmberTint
                            }
                            StatusPill(look.label, colour, tint)
                        }
                        // A whole sentence: on corners of 12, a pill's round ends would cut into its lines.
                        line.staleLabel?.let {
                            Text(
                                it, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = PPInk.AmberText,
                                modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(PPInk.AmberTint).padding(horizontal = 11.dp, vertical = 5.dp).testTag("overtime.lineOutcome"),
                            )
                        }
                        val look = line.look
                        val booking = line.item.booking
                        if (page.canDecide && booking != null && line.item.theirs && look != null) {
                            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End) {
                                DecisionButtons(
                                    look = look,
                                    enabled = ui.enabled(OvertimeOfflineAction.DECIDE),
                                    cross = stringResource(R.string.ot_cross_decider),
                                    tick = stringResource(R.string.ot_tick_decider),
                                    tag = "overtime.review.$id",
                                    onCross = { c.decide(id, "cross") },
                                    onTick = { c.decide(id, "tick") },
                                    onCog = { c.openDeciderCog(booking, line.item.line) },
                                )
                            }
                        }
                    }
                }
            }
            if (page.canDecide) {
                if (!card.ready) card.message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2) }
                Button(
                    onClick = { c.returnRequest(card.card.id) },
                    enabled = card.ready && ui.enabled(OvertimeOfflineAction.DECIDE),
                    colors = ButtonDefaults.buttonColors(containerColor = PPInk.GreenFill, contentColor = Color.White),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("overtime.returnRequest"),
                ) { Text(labels.returnLabel, fontWeight = FontWeight.Bold) }
            } else {
                Text(stringResource(R.string.ot_waiting_decider), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
            }
        }
    }
}

// MARK: - The ⚙ sheet

/**
 * iOS `OvertimeCogSheet`: start and finish in quarter hours, the rate, and the rulebook's before / after. What is picked is kept
 * under its booking as it opened: when Android ends the app the view model's open ⚙ is gone and what the page kept is not, so the
 * next booking's sheet, or this one's changed by somebody else since, would open on it (known issue #1540).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OvertimeCogSheet(target: OvertimeCogTarget, c: OvertimePageActions) =
    key(target.bookingId, target.start.start, target.start.end, target.start.multiplier) {
    var start by rememberSaveable { mutableStateOf(target.start.start) }
    var end by rememberSaveable { mutableStateOf(target.start.end) }
    var multiplier by rememberSaveable { mutableStateOf(target.start.multiplier) }
    var preview by remember(target) { mutableStateOf<JsonObject?>(null) }
    LaunchedEffect(target, start, end, multiplier) { preview = c.preview(target, start, end, multiplier) }
    val error = preview?.text("error")
    val changed = preview?.get("changed")?.toString() == "true"
    val rates = remember(target) {
        listOfNotNull(target.start.bookingMultiplier, target.start.multiplier).fold(target.start.steps) { offered, stored ->
            if (offered.none { kotlin.math.abs(it - stored) < 0.0001 }) offered + stored else offered
        }
    }
    ModalBottomSheet(onDismissRequest = c::cancelCog, containerColor = PPInk.Page, modifier = Modifier.testTag("overtime.cog")) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = c::cancelCog, modifier = Modifier.testTag("overtime.cog.cancel")) { Text(stringResource(R.string.ot_cancel)) }
                Text(stringResource(R.string.ot_cog_title), fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                TextButton(
                    onClick = { c.saveCog(start, end, multiplier) },
                    enabled = preview != null && error == null && changed,
                    modifier = Modifier.testTag("overtime.cog.save"),
                ) { Text(stringResource(R.string.ot_save), fontWeight = FontWeight.Bold) }
            }
            if (target.day.isNotBlank()) CogBookingCard(target.day, target.job)
            GroupTitle(stringResource(R.string.ot_cog_hours_and_rate))
            PPCard(tag = "overtime.cog.values") {
                Picker(stringResource(R.string.ot_cog_start), start, clockChoices(target.start.start), { it }, "overtime.cog.start", Icons.Rounded.PlayArrow, PPFamily.Plan) { start = it }
                RowDivider()
                Picker(
                    stringResource(R.string.ot_cog_finish), end, clockChoices(target.start.end, target.start.midnightFinish), { it }, "overtime.cog.finish",
                    Icons.Rounded.Stop, PPFamily.Plan,
                ) { end = it }
                RowDivider()
                val customLabels = rates.associateWith { stringResource(R.string.ot_cog_custom, target.start.rateTexts[it].orEmpty()) }
                Picker(
                    stringResource(R.string.ot_cog_rate),
                    multiplier,
                    listOf<Double?>(null) + rates,
                    { rate -> if (rate == null) target.start.organizationLabel else customLabels[rate].orEmpty() },
                    "overtime.cog.rate",
                    Icons.Rounded.Bolt, PPFamily.Trade,
                ) { multiplier = it }
            }
            GroupTitle(stringResource(R.string.ot_cog_hours))
            CogHours(preview, changed, error)
        }
    }
}

/** The booking as a heading card: the day, then the job (iOS `bookingCard`). */
@Composable
private fun CogBookingCard(day: String, job: String) {
    PPCard(tag = "overtime.cog.booking") {
        Row(Modifier.fillMaxWidth().padding(14.dp).semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            IconTile(Icons.Rounded.AccessTime, PPFamily.Trade, size = 40.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(day, fontFamily = PPFont.Rounded, fontSize = 20.sp, lineHeight = 25.sp, fontWeight = FontWeight.Bold, color = PPInk.Ink)
                if (job.isNotBlank()) Text(job, style = MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp), color = PPInk.Ink2)
            }
        }
    }
}

/** The hours before and after: old struck through, new in bold; unchanged shows the hours now only (iOS `hoursBlock`). */
@Composable
private fun CogHours(preview: JsonObject?, changed: Boolean, error: String?) {
    PPCard(tag = "overtime.cog.hours") {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            error?.let {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Rounded.Warning, contentDescription = null, tint = PPInk.RedText, modifier = Modifier.size(16.dp))
                    Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.RedText, fontWeight = FontWeight.SemiBold, modifier = Modifier.spokenWhenItAppears().testTag("overtime.cog.error"))
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(stringResource(if (changed) R.string.ot_cog_before else R.string.ot_cog_now), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink2)
                Text(
                    preview?.text("beforeText").orEmpty(),
                    textDecoration = if (changed) TextDecoration.LineThrough else null,
                    color = if (changed) PPInk.Ink2 else PPInk.Ink,
                    modifier = Modifier.testTag("overtime.cog.before"),
                )
            }
            if (changed) {
                HorizontalDivider(color = PPInk.Line)
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(stringResource(R.string.ot_cog_after), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Blue)
                    Text(preview?.text("afterText").orEmpty(), fontWeight = FontWeight.Bold, color = PPInk.Ink, modifier = Modifier.testTag("overtime.cog.after"))
                }
            }
        }
    }
}

private val QUARTER_HOURS: List<String> = (0 until 96).map { String.format(Locale.UK, "%02d:%02d", it / 4, (it % 4) * 15) }

private const val MIDNIGHT = "24:00"

/**
 * Quarter hours 00:00–23:45, with the time the sheet opened at first when it is not one, also after another is picked (iOS
 * `clockChoices(including: opened.start)`). [offersMidnight]
 * (the rulebook's `midnightFinish`): 24:00 is the last choice instead, also after another time is picked.
 */
internal fun clockChoices(including: String, offersMidnight: Boolean = false): List<String> {
    val offered = if (offersMidnight) QUARTER_HOURS + MIDNIGHT else QUARTER_HOURS
    return if (including in offered) offered else listOf(including) + offered
}

/**
 * iOS `Picker(title, selection:)` in a form: one control, the whole row, that TalkBack reads with its title and value
 * ("Overtime rate, Organisation rate, Drop down list") and that opens the menu. The menu ticks the current choice, as
 * iOS's does. Before, only the value was a (role-less) button and it never said which picker it was.
 */
@Composable
private fun <T> Picker(title: String, value: T, options: List<T>, label: (T) -> String, tag: String, icon: ImageVector, family: PPFamily, onPick: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(role = Role.DropdownList) { open = true }.padding(horizontal = 14.dp, vertical = 4.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(13.dp),
    ) {
        IconTile(icon, family, size = 31.dp)
        Text(title, color = PPInk.Ink, modifier = Modifier.weight(1f))
        Column {
            Text(
                label(value),
                color = PPInk.Blue,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(8.dp).testTag("$tag.value"),
            )
            DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.testTag("$tag.menu")) {
                options.forEachIndexed { index, option ->
                    val chosen = option == value
                    DropdownMenuItem(
                        text = { Text(label(option)) },
                        trailingIcon = if (chosen) {
                            { Icon(Icons.Rounded.Check, contentDescription = null) }
                        } else {
                            null
                        },
                        onClick = {
                            open = false
                            onPick(option)
                        },
                        modifier = Modifier.semantics { selected = chosen }.testTag("$tag.option.$index"),
                    )
                }
            }
        }
    }
}

// MARK: - Bits

@Composable
private fun Primary(label: String, enabled: Boolean, tag: String, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        colors = ButtonDefaults.buttonColors(containerColor = PPInk.GreenFill, contentColor = Color.White),
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth().heightIn(min = 48.dp).testTag(tag),
    ) { Text(label, fontWeight = FontWeight.Bold) }
}

@Composable
private fun Note(text: String, tag: String, colour: Color = PPInk.Ink2) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = PPInk.textFor(colour), modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp).testTag(tag))
}
