package us.projectplanner.android.ui.site

import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Draw
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PersonAdd
import us.projectplanner.android.data.HsScheduledTalk
import us.projectplanner.android.ui.components.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import us.projectplanner.android.R
import us.projectplanner.android.data.HsIssueView
import us.projectplanner.android.data.HsSignerView
import us.projectplanner.android.data.IssueRemoveOutcome
import us.projectplanner.android.data.Live
import us.projectplanner.android.data.ToolboxRemindOutcome
import us.projectplanner.android.rulebook.ToolboxTakeBackCopy
import us.projectplanner.android.ui.applock.LocalAppLockCovering
import us.projectplanner.android.ui.components.BesideOrUnder
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import java.util.Locale

/*
 * Sign-off tracking for one issued talk or RAMS (parity A54). iOS: `ProjectHealthSafetyView.swift` `HSTrackIssueView`
 * (:2816) with `HSSignOffHero`, `HSOperativeRow` and `HSRowGroup` (`HSComponents.swift`). The rows are the rulebook
 * reader's signatures of the issue ([HsIssueView.signers]); names and trades are the rulebook's.
 */

/**
 * iOS `HSTrackIssueView`: the hero with the talk's title and its signed / total, "Signed" (each with "Signed {day}") or
 * "No signatures yet.", then "Awaiting" with a Pending badge on each, and **Remove** in the bar ([onRemove], which closes the
 * page). A toolbox talk is asked about first in the rulebook's words ([words], `TOOLBOX_TAKE_BACK_COPY`) and one somebody has
 * signed has no Remove ([HsIssueView.mayTakeBack]); the iPhone asks nothing and removes both. A RAMS goes at once, as on the
 * iPhone: the rulebook has no words or rule for one. Under "Actions", **Send to further operatives** ([onSendFurther], which
 * closes this page and opens the people list, as iOS) and **Remind pending** ([onRemind]: the page stays open, as iOS;
 * [reminding] while one is being sent), after **View signed toolbox talk** ([onViewSigned]; null for RAMS, whose row does
 * nothing on the iPhone). A talk still waiting for its time has its own page ([ScheduledTalkContent]).
 */
@Composable
internal fun TrackIssueDialog(
    issue: HsIssueView,
    onClose: () -> Unit,
    onRemove: () -> Unit,
    onSendFurther: () -> Unit,
    reminding: Boolean = false,
    onRemind: () -> Unit = {},
    onViewSigned: (() -> Unit)? = null,
    words: ToolboxTakeBackCopy,
) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        TrackIssueContent(issue, onClose, onRemove, onSendFurther, reminding, onRemind, onViewSigned, words)
    }
}

/** The tracking page's content (tests drive this). */
@Composable
internal fun TrackIssueContent(
    issue: HsIssueView,
    onClose: () -> Unit,
    onRemove: () -> Unit = {},
    onSendFurther: () -> Unit = {},
    reminding: Boolean = false,
    onRemind: () -> Unit = {},
    onViewSigned: (() -> Unit)? = null,
    words: ToolboxTakeBackCopy = ToolboxTakeBackCopy(),
) {
    val (signed, awaiting) = signerGroups(issue)
    var asking by rememberSaveable(issue.id) { mutableStateOf(false) }
    PPPage(
        title = stringResource(R.string.hs_track_title),
        tag = "hsTrackIssue",
        onBack = onClose,
        inlineTitle = true,
        plainBar = true,
        actions = {
            // iOS `ToolbarItem(placement: .navigationBarTrailing) { Button("Remove", role: .destructive) }`.
            if (issue.mayTakeBack) TextButton(onClick = { if (issue.rams) onRemove() else asking = true }, modifier = Modifier.testTag("hsTrackIssue.remove")) {
                Text(stringResource(R.string.hs_remove), fontWeight = FontWeight.SemiBold, color = RemoveRed)
            }
        },
    ) {
        item { SignOffHero(issue.title.ifBlank { stringResource(R.string.hs_rams) }, signed.size, issue.signers.size, "hsTrackIssue.hero") }
        item {
            HsSectionHeader(
                stringResource(R.string.hs_status_signed),
                tag = "hsTrackIssue.signed",
                detail = signed.size.takeIf { it > 0 }?.toString(),
            )
        }
        if (signed.isEmpty()) {
            item {
                PPCard(radius = HS.CardRadius, tag = "hsTrackIssue.noSignatures") {
                    Text(
                        stringResource(R.string.hs_no_signatures),
                        style = MaterialTheme.typography.bodyMedium,
                        color = PPInk.Ink2,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
        } else {
            item { SignerGroup(signed, "hsTrackIssue.signedList") }
        }
        if (awaiting.isNotEmpty()) {
            item { HsSectionHeader(stringResource(R.string.hs_status_awaiting), tag = "hsTrackIssue.awaiting", detail = awaiting.size.toString()) }
            item { SignerGroup(awaiting, "hsTrackIssue.awaitingList") }
        }
        item { HsSectionHeader(stringResource(R.string.tbi_actions), tag = "hsTrackIssue.actions") }
        onViewSigned?.let { view ->
            item {
                HsActionRow(
                    if (issue.customTalk) Icons.Rounded.Draw else Icons.Rounded.Description, HS.Blue, HS.BlueBg, stringResource(R.string.hsp_view_signed),
                    stringResource(if (issue.customTalk) R.string.hsp_view_signed_custom_detail else R.string.hsp_view_signed_detail),
                    tag = "hsTrackIssue.viewSigned", onClick = view,
                )
            }
        }
        item {
            HsActionRow(
                Icons.Rounded.PersonAdd, HS.Teal, HS.GreenBg, stringResource(R.string.tbi_send_further), stringResource(R.string.tbi_send_further_detail),
                tag = "hsTrackIssue.sendFurther", onClick = onSendFurther,
            )
        }
        item {
            HsActionRow(
                Icons.Rounded.NotificationsActive, HS.Amber, HS.AmberBg, stringResource(R.string.tbs_remind),
                stringResource(if (reminding) R.string.tbi_sending else R.string.tbs_remind_detail),
                tag = "hsTrackIssue.remind", onClick = { if (!reminding) onRemind() },
            )
        }
    }
    // Somebody signed it while the question was open: it is not asked any more.
    if (asking && issue.mayTakeBack) TakeBackQuestion(words.removeQuestion, words.removeText, words.remove, words.keep, onConfirm = {
        asking = false
        onRemove()
    }, onKeep = { asking = false })
}

/** The rulebook's question before a talk is taken back, or a person taken off it (`TOOLBOX_TAKE_BACK_COPY`). */
@Composable
private fun TakeBackQuestion(title: String, text: String, confirm: String, keep: String, onConfirm: () -> Unit, onKeep: () -> Unit) = AlertDialog(
    onDismissRequest = onKeep,
    title = { Text(title, modifier = Modifier.testTag("hsTakeBack.title")) },
    text = { Text(text, modifier = Modifier.testTag("hsTakeBack.text")) },
    confirmButton = { TextButton(onClick = onConfirm, modifier = Modifier.testTag("hsTakeBack.confirm")) { Text(confirm, color = PPInk.RedText) } },
    dismissButton = { TextButton(onClick = onKeep, modifier = Modifier.testTag("hsTakeBack.keep")) { Text(keep) } },
)

/**
 * iOS `HSScheduledTalkDetailView`: the page of a talk waiting for its time. "Summary" (its title, purpose and when it goes
 * out), "Recipients" (a red cross takes a person off, [onTakeOff]; [takingOff] are those whose cross was pressed),
 * "Add Recipients", which opens the app's one list of people ([onAddRecipients]), and **Cancel Toolbox Talk**
 * ([onCancelTalk]). The cross and the cancel are asked about first in the rulebook's words ([words]); the iPhone asks nothing.
 * Nobody is asked to sign it yet, so it has no progress and no reminder.
 */
@Composable
internal fun ScheduledTalkDialog(
    talk: HsScheduledTalk, onClose: () -> Unit, onCancelTalk: () -> Unit, onAddRecipients: () -> Unit, onTakeOff: (HsSignerView) -> Unit, takingOff: Set<String>,
    words: ToolboxTakeBackCopy,
) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        ScheduledTalkContent(talk, onClose, onCancelTalk, onAddRecipients, onTakeOff, takingOff, words)
    }
}

@Composable
internal fun ScheduledTalkContent(
    talk: HsScheduledTalk,
    onClose: () -> Unit,
    onCancelTalk: () -> Unit = {},
    onAddRecipients: () -> Unit = {},
    onTakeOff: (HsSignerView) -> Unit = {},
    takingOff: Set<String> = emptySet(),
    words: ToolboxTakeBackCopy = ToolboxTakeBackCopy(),
) {
    var cancelling by rememberSaveable(talk.issue.id) { mutableStateOf(false) }
    var leaving by rememberSaveable(talk.issue.id) { mutableStateOf<String?>(null) }
    PPPage(title = stringResource(R.string.hs_scheduled_talk), tag = "hsScheduledTalk", onBack = onClose, inlineTitle = true, plainBar = true) {
        item { HsSectionHeader(stringResource(R.string.hs_summary), "hsScheduledTalk.summary.title") }
        item {
            PPCard(radius = HS.CardRadius, tag = "hsScheduledTalk.summary") {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(talk.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
                    Text(talk.issue.purpose.ifBlank { stringResource(R.string.hs_no_summary) }, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
                    Text(talk.whenText, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, modifier = Modifier.testTag("hsScheduledTalk.when"))
                }
            }
        }
        val people = talk.issue.signers.filter { it.userId in talk.issue.recipientUserIds }
        item { HsSectionHeader(stringResource(R.string.hs_scheduled_recipients), "hsScheduledTalk.recipients.title") }
        if (people.isNotEmpty()) item { SignerGroup(people, "hsScheduledTalk.recipients", { leaving = it.userId }, takingOff) }
        item {
            HsActionRow(
                Icons.Rounded.PersonAdd, HS.Teal, HS.GreenBg, stringResource(R.string.hs_add_recipients), stringResource(R.string.tbi_send_further_detail),
                tag = "hsScheduledTalk.add", onClick = onAddRecipients,
            )
        }
        item { HsSectionHeader(stringResource(R.string.tbi_actions), "hsScheduledTalk.actions") }
        item {
            PPCard(radius = HS.CardRadius, tag = "hsScheduledTalk.cancel", onClick = hsTap { cancelling = true }) {
                Text(
                    stringResource(R.string.hs_cancel_talk), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = PPInk.RedText,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                )
            }
        }
    }
    if (cancelling) TakeBackQuestion(words.cancelQuestion, words.cancelText, words.cancelTalk, words.keep, onConfirm = {
        cancelling = false
        onCancelTalk()
    }, onKeep = { cancelling = false })
    talk.issue.signers.firstOrNull { it.userId == leaving }?.let { person ->
        TakeBackQuestion(words.personQuestion, "${person.name} ${words.personText}", words.remove, words.keep, onConfirm = {
            leaving = null
            onTakeOff(person)
        }, onKeep = { leaving = null })
    }
}

/** iOS `HSTrackIssueView.signed` / `pending`: the issue's signers split by the reader's status, in the reader's order. */
internal fun signerGroups(issue: HsIssueView): Pair<List<HsSignerView>, List<HsSignerView>> = issue.signers.partition { it.signed }

/** iOS `HSRowGroup` of `HSOperativeRow`s: one card, the rows divided by a hairline. */
@Composable
private fun SignerGroup(
    signers: List<HsSignerView>,
    tag: String,
    /** What a person's red cross does; null for no crosses. */
    takeOff: ((HsSignerView) -> Unit)? = null,
    takingOff: Set<String> = emptySet(),
) {
    PPCard(radius = HS.CardRadius, tag = tag) {
        signers.forEachIndexed { index, signer ->
            SignerRow(signer, "$tag.$index", takeOff?.let { off -> { off(signer) } }, taking = signer.userId in takingOff)
            if (index < signers.size - 1) {
                Box(Modifier.padding(start = 66.dp).fillMaxWidth().height(1.dp).background(PPInk.SlateTint))
            }
        }
    }
}

/**
 * iOS `HSOperativeRow`: initials, the name, "Signed {day}, {time}" (signed) or the trade (awaiting), and a green tick or a
 * Pending badge; with [onTakeOff] the red cross instead of the badge (greyed while [taking]).
 */
@Composable
private fun SignerRow(signer: HsSignerView, tag: String, onTakeOff: (() -> Unit)? = null, taking: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp).testTag(tag), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(40.dp).clip(CircleShape).background(PPInk.SlateTint), contentAlignment = Alignment.Center) {
            Text(initials(signer.name), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = PPInk.Ink2)
        }
        Spacer(Modifier.width(12.dp))
        // The tick, cross or badge ends the row as on the iPhone; it goes under the words where one of them would be split.
        BesideOrUnder(6.dp, Modifier.weight(1f), atEdge = true) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(signer.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, maxLines = 2, modifier = Modifier.testTag("$tag.name"))
                val detail = if (signer.signed) signer.signedText?.let { stringResource(R.string.hs_signed_on, it) } else null
                (detail ?: signer.trade).takeIf { it.isNotEmpty() }?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.testTag("$tag.detail"))
                }
            }
            if (signer.signed) {
                Icon(Icons.Rounded.CheckCircle, contentDescription = stringResource(R.string.hs_status_signed), tint = HS.Green, modifier = Modifier.size(22.dp))
            } else if (onTakeOff != null) {
                IconButton(onClick = onTakeOff, enabled = !taking, modifier = Modifier.testTag("$tag.takeOff")) {
                    Icon(Icons.Rounded.Cancel, contentDescription = stringResource(R.string.hsu_take_off, signer.name), tint = if (taking) PPInk.Ink3 else PPInk.Red)
                }
            } else {
                SitePill(stringResource(R.string.hs_pending), HS.Amber, HS.AmberBg, tag = "$tag.pending")
            }
        }
    }
}

/**
 * iOS's alert for a removal that was not saved (`vm.errorMessage`), with the reason in the place of "Try again.", or
 * "Couldn't load the rules — try again". Nothing removed (another phone took it off first, and this page does not show it
 * yet) says "Your change was not saved. Try again." rather than nothing. A refusal in the rulebook's
 * words is said alone. Saved shows nothing.
 */
@Composable
internal fun RemoveOutcomeAlert(outcome: IssueRemoveOutcome, onClose: () -> Unit) {
    if (LocalAppLockCovering.current) return
    val message = when (outcome) {
        IssueRemoveOutcome.RulesUnavailable -> stringResource(R.string.engine_failed)
        is IssueRemoveOutcome.Failed -> outcome.message.trim().takeIf { it.isNotEmpty() }?.let { stringResource(R.string.hs_change_failed, it) }
            ?: stringResource(R.string.hs_change_not_saved)
        IssueRemoveOutcome.NothingToRemove -> stringResource(R.string.hs_change_not_saved)
        is IssueRemoveOutcome.Refused -> outcome.message
        IssueRemoveOutcome.Saved -> return
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.hs_title)) },
        text = { Text(message, modifier = Modifier.testTag("healthSafety.removeOutcome")) },
        confirmButton = { TextButton(onClick = onClose, modifier = Modifier.testTag("healthSafety.removeOutcome.ok")) { Text(stringResource(android.R.string.ok)) } },
    )
}

/**
 * iOS's "Health & Safety" alert after "Remind pending": "Toolbox Reminder Sent." or "No pending recipients to remind."
 * (the iPhone's words), or why nobody was reminded. People whose notification could not be written are said too; when
 * that is everybody, no reminder went out and it says so.
 */
@Composable
internal fun RemindOutcomeAlert(outcome: ToolboxRemindOutcome, onClose: () -> Unit) {
    if (LocalAppLockCovering.current) return
    val message = when (outcome) {
        is ToolboxRemindOutcome.Sent -> when (outcome.notTold) {
            0 -> stringResource(R.string.tbs_reminder_sent)
            outcome.people -> stringResource(R.string.tbs_not_sent)
            else -> stringResource(R.string.tbs_reminder_sent) + "\n\n" + pluralStringResource(R.plurals.tbs_not_told, outcome.notTold, outcome.notTold)
        }
        ToolboxRemindOutcome.NobodyPending -> stringResource(R.string.tbs_nobody_pending)
        ToolboxRemindOutcome.Gone -> stringResource(R.string.tbs_remind_gone)
        is ToolboxRemindOutcome.Offline -> outcome.message
        is ToolboxRemindOutcome.PageFull -> outcome.message
        ToolboxRemindOutcome.RulesUnavailable -> stringResource(R.string.engine_failed)
        is ToolboxRemindOutcome.Failed -> outcome.message.trim().takeIf { it.isNotEmpty() }?.let { stringResource(R.string.tbs_not_sent_reason, it) }
            ?: stringResource(R.string.tbs_not_sent)
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.hs_title)) },
        text = { Text(message, modifier = Modifier.testTag("healthSafety.remindOutcome")) },
        confirmButton = { TextButton(onClick = onClose, modifier = Modifier.testTag("healthSafety.remindOutcome.ok")) { Text(stringResource(android.R.string.ok)) } },
    )
}

/** iOS's destructive red on the navy bar (`.destructive`), lightened so it reads at 4.5:1 on navy in both modes. */
private val RemoveRed = Color(0xFFFF8A80)

/** iOS `HSOperativeRow.initials`: the first letter of the first two words, upper case. Display only. */
internal fun initials(name: String): String =
    name.split(' ').filter { it.isNotEmpty() }.take(2).mapNotNull { it.firstOrNull()?.toString() }.joinToString("").uppercase(Locale.UK)

/**
 * The removal outcome the page words in [RemoveOutcomeAlert]; null when there is nothing to say (Saved: the live page
 * shows the issue gone). Nothing removed is worded too: until this page hears that another phone took it off, the issue
 * stays listed, and a silent no-op would look like the tap did nothing.
 */
internal fun removeOutcomeToWord(outcome: IssueRemoveOutcome): IssueRemoveOutcome? =
    if (outcome == IssueRemoveOutcome.Saved) null else outcome

/**
 * The company's people for "Remind pending". Somebody whose account is at home in another company is read after the first
 * list ([Live.Rows.moreToCome]), and the rulebook writes no notice to a person who is not on the list it is given: they are
 * waited for, for [waitMs] at most.
 */
internal suspend fun Flow<Live>.forReminder(waitMs: Long = 5_000): Live =
    withTimeoutOrNull(waitMs) { first { it !is Live.Rows || !it.moreToCome } } ?: first()
