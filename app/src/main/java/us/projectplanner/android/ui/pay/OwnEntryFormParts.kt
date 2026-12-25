package us.projectplanner.android.ui.pay

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Tag
import us.projectplanner.android.ui.components.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.io.File
import kotlinx.serialization.Serializable
import us.projectplanner.android.R
import us.projectplanner.android.data.OwnEntryRef
import us.projectplanner.android.data.OwnSheetEntries
import us.projectplanner.android.data.SheetDetail
import us.projectplanner.android.data.TimesheetEntryKinds
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.ui.applock.LocalAppLockCovering
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPSwitch
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.files.asFilled
import us.projectplanner.android.ui.files.readFilled
import us.projectplanner.android.ui.files.rememberFilledForm
import us.projectplanner.android.ui.pay.claims.ClaimFormActions
import us.projectplanner.android.ui.pay.claims.ClaimFormController
import us.projectplanner.android.ui.pay.claims.ClaimFormUi
import us.projectplanner.android.ui.pay.claims.ClaimWords

/** The open Add / Edit form of the [entry] of the person's own timesheet [documentId]; [isNew]: Add. */
class OwnEntryForm(val documentId: String, val entry: OwnEntryRef, val isNew: Boolean, val form: ClaimFormController, val words: ClaimWords, val look: OwnEntryFormLook) {
    val kind: String get() = entry.kind

    @Serializable
    private data class Filled(val kind: String, val id: String, val late: Boolean, val isNew: Boolean, val form: String)

    /** The entry and its form ([ClaimFormController.filled]), as the page keeps them for when Android closes the app. */
    fun filled(): String? = form.filled()?.let { Filled(entry.kind, entry.id, entry.late, isNew, it).asFilled() }

    /** What [filled] kept. */
    class Before(val entry: OwnEntryRef, val isNew: Boolean, val form: String) {
        /** The picked files it kept ([ClaimFormController.picksIn]). */
        val picks: List<File> get() = ClaimFormController.picksIn(form)
    }

    companion object {
        fun before(filled: String): Before? = readFilled<Filled>(filled)?.let { Before(OwnEntryRef(it.kind, it.id, it.late), it.isNew, it.form) }
    }
}

/** What the claim form says differently on a timesheet (iOS `TimesheetMoneyEntrySheet`): its title and its save button. */
data class OwnEntryFormLook(val title: String, val saveChanges: String) {
    companion object {
        /** `TIMESHEET_ENTRY_EDIT_…_TITLE`, `PRICE_WORK_ADD_LABEL` / `EXPENSE_ADD_LABEL`, `TIMESHEET_ENTRY_SAVE_CHANGES_LABEL`. Null: no answer. */
        suspend fun load(engine: RulebookEngine, kind: String, editing: Boolean): OwnEntryFormLook? {
            val priceWork = kind == TimesheetEntryKinds.PRICE_WORK
            val title = engine.textConstant(
                when {
                    editing && priceWork -> "TIMESHEET_ENTRY_EDIT_PRICE_WORK_TITLE"
                    editing -> "TIMESHEET_ENTRY_EDIT_EXPENSE_TITLE"
                    priceWork -> "PRICE_WORK_ADD_LABEL"
                    else -> "EXPENSE_ADD_LABEL"
                },
            )
            return OwnEntryFormLook(title ?: return null, engine.textConstant("TIMESHEET_ENTRY_SAVE_CHANGES_LABEL") ?: return null)
        }
    }
}

/**
 * What the person may change on the sheet, once it is read. A sheet nobody could read ([SheetDetail.unread]) has no entries to look
 * in: a form brought back would find its entry gone and be dropped, so it waits until the sheet is read.
 */
internal fun PageState<SheetDetail>.entriesRead(): OwnSheetEntries? = (this as? PageState.Ready)?.value?.takeUnless { it.unread }?.ownEntries

/** Android closed the app with the form open (behind the camera, say): [reopen] has it, once, as soon as [sheet]'s entries are read ([entriesRead]). */
@Composable
internal fun KeptEntryForm(documentId: String, sheet: PageState<SheetDetail>, now: () -> String?, reopen: (OwnSheetEntries, String) -> Unit) {
    val entries = sheet.entriesRead()
    val filled = rememberFilledForm(documentId, now = now)
    LaunchedEffect(entries != null) { if (entries != null) filled.take()?.let { reopen(entries, it) } }
}

/** The open form over the sheet [documentId], if there is one. [sheet]: that sheet as its page has it. */
@Composable
internal fun OwnEntryFormRoute(vm: PayViewModel, documentId: String, sheet: PageState<SheetDetail>) {
    val open by vm.entryForm.collectAsStateWithLifecycle()
    val entry = open?.takeIf { it.documentId == documentId }
    val opening by vm.ownEntries.collectAsStateWithLifecycle()
    val waiting = opening.forSheet(documentId).waiting
    KeptEntryForm(documentId, sheet, now = { entry?.filled() ?: waiting }, reopen = vm::reopenEntry)
    val entries = sheet.entriesRead()
    if (waiting != null && entries != null && !opening.busy) EntryFormWaiting(onRetry = { vm.reopenEntry(entries, waiting) }, onDismiss = vm::dropWaitingEntry)
    opening.forSheet(documentId).gone?.let { EntryFormGone(it, onDismiss = vm::entryGoneRead) }
    if (entry == null) return
    val online by vm.online.collectAsStateWithLifecycle()
    LaunchedEffect(online, entry) { entry.form.refreshGate() }
    ClaimFormRoute(vm, entry.form, entry.kind, entry.words, onClose = vm::closeEntryForm, timesheet = entry.look)
}

/** The form brought back has no words yet (no rulebook answer): what was typed waits for Try again, as a task's does (known issue #810). */
@Composable
internal fun EntryFormWaiting(onRetry: () -> Unit, onDismiss: () -> Unit) {
    if (LocalAppLockCovering.current) return
    AlertDialog(
        // Only Cancel gives up what was typed, never a tap beside it or Back.
        onDismissRequest = {},
        text = { Text(stringResource(R.string.engine_failed), modifier = Modifier.testTag("pay.entry.reopen.rulesUnavailable")) },
        confirmButton = { TextButton(onClick = onRetry, modifier = Modifier.testTag("pay.entry.reopen.retry")) { Text(stringResource(R.string.try_again)) } },
        dismissButton = { TextButton(onClick = onDismiss, modifier = Modifier.testTag("pay.entry.reopen.cancel")) { Text(stringResource(R.string.pay_claims_cancel)) } },
    )
}

/** The form was not brought back, as its entry has left the sheet: [words] are the rulebook's (`timesheetEntryGoneMessage`). */
@Composable
internal fun EntryFormGone(words: String, onDismiss: () -> Unit) {
    if (LocalAppLockCovering.current) return
    AlertDialog(
        onDismissRequest = onDismiss,
        text = { Text(words, modifier = Modifier.testTag("pay.entry.reopen.gone")) },
        confirmButton = { TextButton(onClick = onDismiss, modifier = Modifier.testTag("pay.entry.reopen.gone.ok")) { Text(stringResource(R.string.ok)) } },
    )
}

/**
 * The fields of a timesheet's price work or expense, in the iPhone's order: what it is, who agreed it, when. The words
 * under a field are `timesheetEntryDraft`'s, shown once the person has typed a name or an amount (iOS does so for the job
 * number and only greys Save for the rest).
 */
internal fun LazyListScope.ownEntryFields(ui: ClaimFormUi, priceWork: Boolean, words: ClaimWords, form: ClaimFormActions) {
    val errors = ui.check.errors
    fun shown(error: String?) = error?.takeIf { ui.started }
    item { FormCard {
        FormField(stringResource(if (priceWork) R.string.pay_claims_price_work_name else R.string.pay_claims_expense_name), ui.fields.title, "pay.claims.form.title") { v -> form.edit { it.copy(title = v) } }
        FormField(stringResource(R.string.pay_claims_description), ui.fields.details, "pay.claims.form.details", singleLine = false) { v -> form.edit { it.copy(details = v) } }
        FormField(if (priceWork) stringResource(R.string.pay_entry_job_number_required) else words.jobNumberLabel, ui.fields.jobNumber, "pay.claims.form.jobNumber") { v -> form.edit { it.copy(jobNumber = v) } }
        Suggestions(ui.check.jobNumbers, Icons.Rounded.Tag, "pay.claims.form.jobNumber.suggestion") { v -> form.edit { it.copy(jobNumber = v) } }
        FieldError(shown(errors.jobNumber), "pay.claims.form.jobNumber.error")
        FormField(words.amountLabel, ui.fields.amount, "pay.claims.form.amount", number = true) { v -> form.edit { it.copy(amount = v) } }
        FieldError(shown(errors.amount), "pay.claims.form.amount.error")
    } }
    if (priceWork) {
        item { FormCard {
            FormField(stringResource(R.string.pay_entry_agreed_manager), ui.fields.agreedManager, "pay.claims.form.agreedManager", capitals = KeyboardCapitalization.Words) { v -> form.edit { it.copy(agreedManager = v) } }
            Suggestions(ui.check.managers, Icons.Rounded.Person, "pay.claims.form.agreedManager.suggestion") { v -> form.edit { it.copy(agreedManager = v) } }
        } }
    }
    item { FormCard {
        DayField(stringResource(if (priceWork) R.string.pay_entry_start_date else R.string.pay_claims_date), ui.fields.from, ui.fromText, "pay.claims.form.from") { day -> form.edit { it.copy(from = day) } }
        FieldError(shown(errors.date), "pay.claims.form.from.error")
        if (priceWork) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    // iOS starts the end date's calendar on the start day.
                    .toggleable(ui.fields.hasEnd, role = Role.Switch) { on -> form.edit { it.copy(hasEnd = on, to = if (on) it.to.ifBlank { it.from } else it.to) } }
                    .padding(horizontal = 20.dp, vertical = 4.dp).testTag("pay.claims.form.addEndDate"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.pay_entry_add_end_date), color = PPInk.Ink, modifier = Modifier.weight(1f))
                PPSwitch(checked = ui.fields.hasEnd, onCheckedChange = null)
            }
            if (ui.fields.hasEnd) {
                DayField(stringResource(R.string.pay_entry_end_date), ui.fields.to, ui.toText, "pay.claims.form.to") { day -> form.edit { it.copy(to = day) } }
                FieldError(shown(errors.endDate), "pay.claims.form.to.error")
            }
        }
    } }
}

@Composable
internal fun FieldError(text: String?, tag: String) {
    if (text != null) ClaimNote(text, tag, PPInk.Red)
}

/** What the rulebook offers for the field above: one press fills it in. */
@Composable
private fun Suggestions(values: List<String>, icon: ImageVector, tag: String, onPick: (String) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        values.forEachIndexed { i, value ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) { onPick(value) }
                    .padding(horizontal = 24.dp, vertical = 6.dp).testTag("$tag.$i"),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(icon, contentDescription = null, tint = PPInk.BlueText)
                Text(value, color = PPInk.Ink)
            }
        }
    }
}
