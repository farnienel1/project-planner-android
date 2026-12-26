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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import us.projectplanner.android.R
import us.projectplanner.android.data.EarlierVersion
import us.projectplanner.android.data.OwnSheetAdjustments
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
import us.projectplanner.android.ui.components.RulesUnavailableRow
import us.projectplanner.android.ui.theme.PPSystem

/**
 * The cards above "This period" on the person's own sheet, in iOS `MyTimesheetView`'s order: whose turn it is, what
 * changed since they signed, the notices, the earlier versions, then what their line manager changed: the bookings, and
 * the price work and expenses. Every word but the small headings is the rulebook's ([us.projectplanner.android.data.OwnSheetCards]).
 * [signatureRemoved]: [OwnEntriesUi.signatureRemoved].
 */
internal fun LazyListScope.ownSheetTopCards(sheet: SheetDetail, correct: SheetCorrectionActions = SheetCorrectionActions(), document: OwnDocumentActions = OwnDocumentActions(), signatureRemoved: String? = null, onAddLate: (kind: String) -> Unit = {}) {
    val cards = sheet.cards
    val status = cards?.status
    // iOS `personNotices`: the last of them, until the person has signed again.
    val removed = signatureRemoved?.takeUnless { sheet.operativeSigned }?.let { SheetNotice("signatureRemoved", it) }
    timesheetTopCard(status, cards?.changes, (sheet.labour as? SheetLabour.Ready)?.notices.orEmpty() + listOfNotNull(removed)) {
        if (status?.generatePrompt != null) StatusGenerateButton(sheet.ownDocument, document)
        cards?.correction?.let { OwnCorrectionEntry(it, correct, onAddLate) }
    }
    if (cards == null) return
    if (cards.rulesUnavailable) item {
        PPCard(radius = 14.dp, tag = "pay.sheet.cards.failed") { RulesUnavailableRow("pay.sheet.cards", modifier = Modifier.padding(14.dp), color = PPInk.RedText) }
    }
    if (cards.earlier.isNotEmpty()) item { EarlierVersionsCard(cards.earlierTitle, cards.earlier, sheet.timeZone) }
    cards.byManager?.let { changes -> item { SheetChangesCard(changes, "pay.sheet.changedByManager") } }
    cards.adjustments?.let { adjustments -> item { AdjustmentsCard(adjustments) } }
}

/** iOS `timesheetCardEmbedded`: this part is inside [timesheetTopCard], whose one card is around them all. */
internal val LocalInTopCard = staticCompositionLocalOf { false }

/** iOS `TimesheetCardChrome`: a part of a timesheet's top as a card of its own, or bare inside [timesheetTopCard]. */
@Composable
internal fun SheetPartCard(tag: String, radius: Dp, content: @Composable ColumnScope.() -> Unit) {
    if (LocalInTopCard.current) Column(Modifier.fillMaxWidth().testTag(tag), content = content) else PPCard(tag = tag, radius = radius, content = content)
}

/**
 * iOS `TimesheetTopCard` (RULEBOOK 1.90.0): whose turn it is with its buttons ([below]), what changed and every notice are one
 * card. Until it is known whose turn it is, each stands in a card of its own.
 */
internal fun LazyListScope.timesheetTopCard(status: OwnSheetStatus?, changes: SheetChanges?, notices: List<SheetNotice>, below: @Composable () -> Unit) {
    if (status == null) {
        changes?.let { item { SheetChangesCard(it, "pay.sheet.changes") } }
        if (notices.isNotEmpty()) item { SheetNoticesCard(notices) }
        return
    }
    item {
        PPCard(radius = 14.dp, tag = "pay.sheet.topCard") {
            CompositionLocalProvider(LocalInTopCard provides true) {
                OwnStatusCard(status, below)
                changes?.let {
                    RowDivider(0.dp)
                    SheetChangesCard(it, "pay.sheet.changes")
                }
                if (notices.isNotEmpty()) {
                    RowDivider(0.dp)
                    SheetNoticesCard(notices)
                }
            }
        }
    }
}

/** iOS `TimesheetNextStepCard`: a coloured dot, "Your turn" / "Waiting" / "Done" (or the prompt to generate), the rulebook's one line, then [below], with a bar of the dot's colour down the left edge of it all. */
@Composable
internal fun OwnStatusCard(status: OwnSheetStatus, below: @Composable () -> Unit = {}) {
    val (dot, kicker) = when (status.tone) {
        "action" -> PPSystem.Blue to R.string.own_status_action
        "done" -> PPSystem.Green to R.string.own_status_done
        else -> PPSystem.Orange to R.string.own_status_waiting
    }
    SheetPartCard(radius = 12.dp, tag = "pay.sheet.statusCard") {
        Column(Modifier.fillMaxWidth().drawBehind { drawRect(dot, size = Size(4.dp.toPx(), size.height)) }) {
            Row(Modifier.fillMaxWidth().padding(12.dp).semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.padding(top = 5.dp).size(10.dp).clip(CircleShape).background(dot))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text((status.generatePrompt ?: stringResource(kicker)).uppercase(), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = PPInk.Ink2, modifier = Modifier.testTag("pay.sheet.statusCard.kicker"))
                    Text(status.text, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, modifier = Modifier.testTag("pay.sheet.statusCard.text"))
                }
            }
            below()
        }
    }
}

/** iOS `TimesheetManagerAdjustmentSummaryCard`: a blue card with each entry the line manager declined or changed. */
@Composable
internal fun AdjustmentsCard(adjustments: OwnSheetAdjustments) {
    // The largest text leaves no room beside the decision: the entry then goes under it.
    val stacked = LocalDensity.current.fontScale > 1.3f
    PPCard(radius = 14.dp, tag = "pay.sheet.adjustments") {
        Column(Modifier.fillMaxWidth().background(PPInk.BlueTint).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.VerifiedUser, contentDescription = null, tint = PPInk.Blue, modifier = Modifier.size(20.dp))
                Text(adjustments.heading, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, modifier = Modifier.testTag("pay.sheet.adjustments.heading"))
            }
            Text(adjustments.summary, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.testTag("pay.sheet.adjustments.summary"))
            adjustments.rows.forEachIndexed { i, row ->
                // On the card's own colour, not the iPhone's faint red or blue: that would be too little contrast on this blue in dark mode.
                val decision = @Composable { Box(Modifier.clip(CircleShape).background(PPInk.Card).padding(horizontal = 8.dp, vertical = 3.dp)) { DecisionLabel(row.decision) } }
                val entry = @Composable { modifier: Modifier ->
                    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(row.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                        row.detail?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2) }
                    }
                }
                val line = Modifier.fillMaxWidth().testTag("pay.sheet.adjustments.row.$i").semantics(mergeDescendants = true) {}
                if (stacked) Column(line, verticalArrangement = Arrangement.spacedBy(4.dp)) { decision(); entry(Modifier) }
                else Row(line, horizontalArrangement = Arrangement.spacedBy(8.dp)) { decision(); entry(Modifier.weight(1f)) }
            }
        }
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

/** iOS `paymentSummary`, web `PaymentRunsBox`: every payment run with when it is paid out, then the organisation's note to everyone. */
@Composable
internal fun SheetPayRunsCard(runs: SheetPayRuns) {
    PPCard(radius = 12.dp, tag = "pay.sheet.payRuns") {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.own_pay_runs), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
            if (runs.runs == null) RulesUnavailableRow("pay.sheet.payRuns", modifier = Modifier, color = PPInk.RedText, style = MaterialTheme.typography.bodyMedium, wordsTag = "pay.sheet.payRuns.noRules")
            runs.runs?.forEachIndexed { i, run ->
                val days = run.days
                val words = if (days != null) stringResource(R.string.own_pay_runs_days, days.first, days.second) else stringResource(R.string.own_pay_runs_week, run.week.orEmpty())
                Text(words, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink, modifier = Modifier.testTag("pay.sheet.payRuns.run.$i"))
                val payout = run.payoutDay?.let { stringResource(R.string.own_pay_runs_payout_day, it) } ?: run.payoutWeekday?.let { stringResource(R.string.own_pay_runs_payout_weekday, it) }
                payout?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink, modifier = Modifier.testTag("pay.sheet.payRuns.payout.$i")) }
            }
            runs.note?.let { note ->
                RowDivider(0.dp)
                Text(stringResource(R.string.own_pay_runs_note), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                Text(note, style = MaterialTheme.typography.bodyMedium, color = PPInk.Ink2, modifier = Modifier.testTag("pay.sheet.payRuns.note"))
            }
        }
    }
}
