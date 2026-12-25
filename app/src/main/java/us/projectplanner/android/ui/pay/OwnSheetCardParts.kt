package us.projectplanner.android.ui.pay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import us.projectplanner.android.R
import us.projectplanner.android.data.EarlierVersion
import us.projectplanner.android.data.OwnSheetStatus
import us.projectplanner.android.data.SheetChanges
import us.projectplanner.android.data.SheetDetail
import us.projectplanner.android.data.SheetLabour
import us.projectplanner.android.data.SheetLeaveLine
import us.projectplanner.android.data.SheetNotice
import us.projectplanner.android.data.SheetPayRuns
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.RowDivider
import us.projectplanner.android.ui.theme.PPSystem

/**
 * The cards above "This period" on the person's own sheet, in iOS `MyTimesheetView`'s order: whose turn it is, what
 * changed since they signed, the notices, the earlier versions, then what their line manager changed. Every word but the
 * small headings is the rulebook's ([us.projectplanner.android.data.OwnSheetCards]).
 */
internal fun LazyListScope.ownSheetTopCards(sheet: SheetDetail, correct: SheetCorrectionActions = SheetCorrectionActions(), onAddLate: (kind: String) -> Unit = {}) {
    val cards = sheet.cards
    val notices = (sheet.labour as? SheetLabour.Ready)?.notices.orEmpty()
    timesheetTop(cards?.status, cards?.changes, notices) {
        cards?.correction?.let { OwnCorrectionEntry(it, correct, onAddLate) }
    }
    if (cards == null) return
    if (cards.rulesUnavailable) item {
        PPCard(radius = 14.dp, tag = "pay.sheet.cards.failed") { Text(stringResource(R.string.engine_failed), color = PPInk.RedText, modifier = Modifier.padding(14.dp)) }
    }
    if (cards.earlier.isNotEmpty()) item { EarlierVersionsCard(cards.earlierTitle, cards.earlier, sheet.timeZone) }
    cards.byManager?.let { changes -> item { SheetChangesCard(changes, "pay.sheet.changedByManager") } }
}

/**
 * The top of a timesheet, the person's own and the one under review. With a [status] it is one card of 14 (iOS
 * `TimesheetTopCard`): whose turn it is and its buttons ([below]), then, each under a line, what changed and the notices.
 * Without one the last two are cards of their own (14 and 12), as iOS draws them.
 */
internal fun LazyListScope.timesheetTop(status: OwnSheetStatus?, changes: SheetChanges?, notices: List<SheetNotice>, below: @Composable () -> Unit) {
    if (status != null) {
        item { TimesheetTopCard(status, changes, notices, below) }
        return
    }
    if (changes != null) item { SheetChangesCard(changes, "pay.sheet.changes") }
    if (notices.isNotEmpty()) item { SheetNoticesCard(notices) }
}

/** iOS `TimesheetTopCard`: its parts draw no card of their own (`timesheetCardEmbedded`), only a line between them. */
@Composable
internal fun TimesheetTopCard(status: OwnSheetStatus, changes: SheetChanges?, notices: List<SheetNotice>, below: @Composable () -> Unit = {}) {
    PPCard(radius = 14.dp, tag = "pay.sheet.topCard") {
        OwnStatusPart(status, below)
        if (changes != null) {
            RowDivider(0.dp)
            SheetChangesCard(changes, "pay.sheet.changes", embedded = true)
        }
        if (notices.isNotEmpty()) {
            RowDivider(0.dp)
            SheetNoticesCard(notices, embedded = true)
        }
    }
}

/** A part of a timesheet's top: a card of its own with corners of [radius], or, [embedded], only its place in [TimesheetTopCard]. */
@Composable
internal fun TimesheetPart(embedded: Boolean, radius: Dp, tag: String, content: @Composable ColumnScope.() -> Unit) {
    if (embedded) Column(Modifier.fillMaxWidth().testTag(tag), content = content)
    else PPCard(radius = radius, tag = tag, content = content)
}

/** iOS `TimesheetNextStepCard`: a coloured dot, "Your turn" / "Waiting" / "Done" (or the prompt to generate), the rulebook's one line, then [below]. */
@Composable
private fun OwnStatusPart(status: OwnSheetStatus, below: @Composable () -> Unit) {
    val (dot, kicker) = when (status.tone) {
        "action" -> PPSystem.Blue to R.string.own_status_action
        "done" -> PPSystem.Green to R.string.own_status_done
        else -> PPSystem.Orange to R.string.own_status_waiting
    }
    Column(Modifier.fillMaxWidth().testTag("pay.sheet.statusCard")) {
        Row(Modifier.fillMaxWidth().padding(14.dp).semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.padding(top = 5.dp).size(10.dp).clip(CircleShape).background(dot))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text((status.generatePrompt ?: stringResource(kicker)).uppercase(), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = PPInk.Ink2, modifier = Modifier.testTag("pay.sheet.statusCard.kicker"))
                Text(status.text, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, modifier = Modifier.testTag("pay.sheet.statusCard.text"))
                if (status.generatePrompt != null) {
                    Text(stringResource(R.string.own_status_elsewhere), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.testTag("pay.sheet.statusCard.elsewhere"))
                }
            }
        }
        below()
    }
}

/** iOS `TimesheetEarlierVersionsList`: each version before this one and when it was exported, read only. */
@Composable
internal fun EarlierVersionsCard(title: String, versions: List<EarlierVersion>, timeZone: String) {
    PPCard(radius = 12.dp, tag = "pay.sheet.earlier") {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink2)
            versions.forEach { version ->
                Column(Modifier.testTag("pay.sheet.earlier.${version.documentId}").semantics(mergeDescendants = true) {}) {
                    Text(version.label, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                    version.exportedAtMs?.let {
                        Text(stringResource(R.string.own_version_exported, PayFormat.stamp(it, timeZone, null)), style = MaterialTheme.typography.labelSmall, color = PPInk.Ink2)
                    }
                }
            }
        }
    }
}

/** iOS `TimesheetLeaveInfoRows`: a day of approved leave among the period's lines, with no hours and no pay. */
@Composable
internal fun SheetLeaveRows(leave: List<SheetLeaveLine>, divider: Boolean) {
    // The largest text leaves no room for "No hours or pay" beside the leave's name: it then goes under it.
    val stacked = LocalDensity.current.fontScale > 1.3f
    leave.forEachIndexed { i, line ->
        if (divider || i > 0) RowDivider()
        val words = @Composable { modifier: Modifier ->
            Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(PayFormat.day(line.dayKey), fontWeight = FontWeight.Bold, color = PPInk.Ink)
                Text(line.label, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, color = PPInk.BlueText)
            }
        }
        val none = @Composable { Text(stringResource(R.string.own_leave_no_pay), style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2) }
        val row = Modifier.fillMaxWidth().background(PPInk.BlueTint).testTag("pay.sheet.leave.${line.id}").semantics(mergeDescendants = true) {}.padding(horizontal = 14.dp, vertical = 10.dp)
        if (stacked) Column(row, verticalArrangement = Arrangement.spacedBy(2.dp)) { words(Modifier); none() }
        else Row(row, verticalAlignment = Alignment.CenterVertically) { words(Modifier.weight(1f).padding(end = 8.dp)); none() }
    }
}

/** Leave the server has not answered for: said, so a missing day off never looks like none. */
@Composable
internal fun SheetLeaveNotLoaded(divider: Boolean) {
    if (divider) RowDivider()
    Text(
        stringResource(R.string.own_leave_not_loaded), style = MaterialTheme.typography.bodySmall, color = PPInk.RedText,
        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp).testTag("pay.sheet.leave.notLoaded"),
    )
}

/**
 * iOS `paymentSummary`: the organisation's payment run and its note to everyone. The iPhone lists every run in Swift
 * wording; Android shows the rulebook's current run until the rulebook has those lines (P586, known issue #506).
 */
@Composable
internal fun SheetPayRunsCard(runs: SheetPayRuns) {
    PPCard(radius = 12.dp, tag = "pay.sheet.payRuns") {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.own_pay_runs), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
            Text(runs.label, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink, modifier = Modifier.testTag("pay.sheet.payRuns.run"))
            runs.note?.let { note ->
                RowDivider(0.dp)
                Text(stringResource(R.string.own_pay_runs_note), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                Text(note, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, modifier = Modifier.testTag("pay.sheet.payRuns.note"))
            }
        }
    }
}
