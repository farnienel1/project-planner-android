package us.projectplanner.android.ui.pay

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Receipt
import us.projectplanner.android.ui.components.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.R
import us.projectplanner.android.data.LateExtraRow
import us.projectplanner.android.data.OwnEntryRef
import us.projectplanner.android.data.OwnEntryWords
import us.projectplanner.android.data.OwnSheetEntries
import us.projectplanner.android.data.SheetDetail
import us.projectplanner.android.data.SheetEntry
import us.projectplanner.android.data.TimesheetEntryKinds
import us.projectplanner.android.rulebook.TimesheetEntryListTitles
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.components.GroupTitle
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.RowDivider
import us.projectplanner.android.ui.theme.ppDynamic
import us.projectplanner.android.ui.viewer.FileViewerRequest

/**
 * Changing the person's own price work and expenses (parity A65; iOS `MyTimesheetView`). Who may, the questions' words and
 * every amount are the rulebook's ([OwnSheetEntries]); these parts only ask and draw.
 */
internal data class OwnEntriesActions(
    val ui: OwnEntriesUi = OwnEntriesUi(),
    /** Add: the kind, and whether it is a late extra. */
    val onAdd: (OwnSheetEntries, String, Boolean) -> Unit = { _, _, _ -> },
    val onEdit: (OwnSheetEntries, OwnEntryRef) -> Unit = { _, _ -> },
    /** Delete, once confirmed. */
    val onDelete: (OwnSheetEntries, OwnEntryRef) -> Unit = { _, _ -> },
)

/** What is running for the sheet [documentId] and the last answer's words. */
data class OwnEntriesUi(
    val documentId: String? = null,
    val busy: Boolean = false,
    val message: String? = null,
    /** A form Android closed the app over ([OwnEntryForm.filled]) that is not open again yet: kept until it is, or is given up. */
    val waiting: String? = null,
    /** A form Android closed the app over was not opened again, as its entry has left the sheet: the rulebook's words, until they are read. */
    val gone: String? = null,
    /**
     * A saved change took off a signature this phone had not shown: the rulebook's words, among the sheet's notices until the
     * person signs again (iOS `signatureRemovedNotice`). Kept over the sheet's next changes ([next]).
     */
    val signatureRemoved: String? = null,
) {
    /** Nothing running and nothing said on [sheetId] but what stays said: where its next change starts from. */
    fun next(sheetId: String?): OwnEntriesUi = OwnEntriesUi(sheetId, signatureRemoved = signatureRemoved.takeIf { sheetId == documentId })

    /** A change is saved. [removed]: what to say of a signature it took off; [warned]: the person knew they had signed, so an older notice is over. */
    fun saved(sheetId: String, removed: String?, warned: Boolean): OwnEntriesUi =
        next(sheetId).let { it.copy(signatureRemoved = removed ?: it.signatureRemoved.takeUnless { warned }) }

    fun forSheet(sheetId: String): OwnEntriesUi = if (documentId == sheetId) this else OwnEntriesUi()

    /** The words of the form asked for came ([answered]) or not: a form being brought back then waits for Try again, any other is tapped again. */
    fun afterWords(answered: Boolean, noAnswer: String): OwnEntriesUi = when {
        answered -> next(documentId)
        waiting != null -> copy(busy = false)
        else -> next(documentId).copy(message = noAnswer)
    }
}

/** The question on the screen before a change: what was pressed. */
internal sealed interface EntryAsk {
    data class Add(val kind: String, val late: Boolean) : EntryAsk
    data class Edit(val entry: OwnEntryRef) : EntryAsk
    data class Delete(val entry: OwnEntryRef) : EntryAsk

    companion object {
        /** The question kept while Android draws the page anew (the phone turned). */
        val Saver = listSaver<EntryAsk?, Any>(
            save = { ask ->
                when (ask) {
                    is Add -> listOf("add", ask.kind, ask.late)
                    is Edit -> listOf("edit", ask.entry.kind, ask.entry.late, ask.entry.id)
                    is Delete -> listOf("delete", ask.entry.kind, ask.entry.late, ask.entry.id)
                    null -> emptyList()
                }
            },
            restore = { kept ->
                val kind = kept[1] as String
                val late = kept[2] as Boolean
                when (kept[0]) {
                    "add" -> Add(kind, late)
                    "edit" -> Edit(OwnEntryRef(kind, kept[3] as String, late))
                    else -> Delete(OwnEntryRef(kind, kept[3] as String, late))
                }
            },
        )
    }
}

/**
 * The question for [ask], if the rulebook has one: a late extra is confirmed (`TIMESHEET_LATE_EXTRA_ADD_CONFIRM_MESSAGE`), a
 * change that takes a signature off is warned about (`timesheetEntryChangeWarning`), a delete is always confirmed
 * (`TIMESHEET_ENTRY_DELETE_CONFIRM_MESSAGE`, then the warning). Without a question the change starts at once.
 */
@Composable
internal fun OwnEntryQuestion(entries: OwnSheetEntries, ask: EntryAsk, actions: OwnEntriesActions, onClose: () -> Unit) {
    fun go() {
        when (ask) {
            is EntryAsk.Add -> actions.onAdd(entries, ask.kind, ask.late)
            is EntryAsk.Edit -> actions.onEdit(entries, ask.entry)
            is EntryAsk.Delete -> actions.onDelete(entries, ask.entry)
        }
        onClose()
    }
    // A late extra never takes a signature off.
    val warning = entries.changeWarning
    val title: String
    val text: String
    val confirm: String
    val cancel: String
    when {
        ask is EntryAsk.Delete -> {
            title = entries.words.delete
            text = listOfNotNull(entries.words.deleteConfirm, warning.takeIf { !ask.entry.late }).joinToString("\n\n")
            confirm = entries.words.delete
            cancel = stringResource(R.string.pay_claims_cancel)
        }
        ask is EntryAsk.Add && ask.late -> {
            title = stringResource(R.string.pay_entry_late_title)
            text = entries.words.lateConfirm
            confirm = stringResource(R.string.pay_entry_continue)
            cancel = stringResource(R.string.pay_claims_cancel)
        }
        warning != null && (ask as? EntryAsk.Edit)?.entry?.late != true -> {
            title = stringResource(R.string.pay_entry_resign_title)
            text = warning
            confirm = stringResource(if (ask is EntryAsk.Add) R.string.pay_entry_resign_add else R.string.pay_entry_resign_accept)
            cancel = stringResource(R.string.pay_entry_resign_decline)
        }
        else -> {
            LaunchedEffect(ask) { go() }
            return
        }
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = { Text(text, modifier = Modifier.testTag("pay.sheet.entries.question")) },
        confirmButton = {
            TextButton(onClick = ::go, modifier = Modifier.testTag("pay.sheet.entries.confirm")) {
                Text(confirm, color = if (ask is EntryAsk.Delete) PPInk.RedText else Color.Unspecified)
            }
        },
        dismissButton = { TextButton(onClick = onClose, modifier = Modifier.testTag("pay.sheet.entries.cancel")) { Text(cancel) } },
    )
}

/**
 * The person's own price work and expenses on their timesheet (parity A65; iOS `MyTimesheetView`, InvoicingView.swift:3457–3540).
 * Once the line manager signed, a row they changed shows their decision and the new amount under the old one. While the
 * rulebook lets them, each row has Edit and Delete ([onAsk]).
 */
internal fun LazyListScope.ownEntries(
    sheet: SheetDetail, titles: TimesheetEntryListTitles, busy: Boolean = false, onOpen: (FileViewerRequest) -> Unit = {}, onAsk: (EntryAsk) -> Unit = {},
) {
    val entries = sheet.ownEntries
    fun card(title: String, rows: List<SheetEntry>, kind: String, tag: String) = ownEntriesCard(title, rows, tag) { entry, rowTag ->
        val ref = OwnEntryRef(kind, entry.id)
        OwnEntryRow(
            entry, sheet.managerSigned, sheet.decisionsApply, rowTag,
            files = { entries?.let { EvidenceLinks(it, ref, rowTag, onOpen) } },
            buttons = { if (entries?.mayEdit == true) EntryButtons(entries.words, ref, busy, rowTag, onAsk) },
        )
    }
    card(titles.priceWork, sheet.priceWork, TimesheetEntryKinds.PRICE_WORK, "pay.sheet.priceWork")
    card(titles.expenses, sheet.expenses, TimesheetEntryKinds.EXPENSE, "pay.sheet.expenses")
}

/** iOS shows a card only when it has an entry. */
private fun LazyListScope.ownEntriesCard(title: String, entries: List<SheetEntry>, tag: String, row: @Composable (SheetEntry, String) -> Unit) {
    if (entries.isEmpty()) return
    item { GroupTitle(title) }
    item {
        PPCard(radius = 16.dp, tag = tag) {
            entries.forEachIndexed { i, entry ->
                if (i > 0) RowDivider()
                row(entry, "$tag.${entry.id}")
            }
        }
    }
}

/**
 * "Added after sign-off" and "Add to this timesheet" (iOS InvoicingView.swift:3538–3588): each late extra with where it
 * stands, then the two tiles, greyed with the rulebook's reason while nothing may be added, and the last save's words.
 */
internal fun LazyListScope.ownEntriesAdding(entries: OwnSheetEntries, ui: OwnEntriesUi, onOpen: (FileViewerRequest) -> Unit, onAsk: (EntryAsk) -> Unit) {
    if (entries.late.isNotEmpty()) {
        item { GroupTitle(stringResource(R.string.pay_entry_late_title)) }
        item {
            PPCard(radius = 16.dp, tag = "pay.sheet.late") {
                entries.late.forEachIndexed { i, row ->
                    if (i > 0) RowDivider()
                    LateExtraLine(row, entries, ui.busy, onOpen, onAsk)
                }
            }
        }
    }
    item { GroupTitle(stringResource(R.string.pay_entry_add_heading)) }
    if (!entries.mayAdd && entries.mayAddLate) item { ClaimNote(entries.words.lateConfirm, "pay.sheet.entries.lateNote") }
    entries.lockedMessage?.let { item { ClaimNote(it, "pay.sheet.entries.locked", PPInk.AmberText) } }
    item {
        val open = entries.mayAdd || entries.mayAddLate
        fun add(kind: String) = onAsk(EntryAsk.Add(kind, late = !entries.mayAdd))
        val tiles: @Composable (Modifier) -> Unit = { modifier ->
            AddTile(
                stringResource(R.string.pay_price_work), stringResource(R.string.pay_entry_price_work_hint), Icons.Rounded.Bolt,
                ppDynamic(Color(0xFF544AB7), Color(0xFFA9A2F0)), open && !ui.busy, open, "pay.sheet.entries.addPriceWork", modifier,
            ) { add(TimesheetEntryKinds.PRICE_WORK) }
            AddTile(
                stringResource(R.string.pay_expenses), stringResource(R.string.pay_entry_expenses_hint), Icons.Rounded.Receipt,
                ppDynamic(Color(0xFFB45309), Color(0xFFF0A35B)), open && !ui.busy, open, "pay.sheet.entries.addExpense", modifier,
            ) { add(TimesheetEntryKinds.EXPENSE) }
        }
        val around = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)
        if (LocalDensity.current.fontScale > 1.3f) {
            Column(around, verticalArrangement = Arrangement.spacedBy(10.dp)) { tiles(Modifier.fillMaxWidth()) }
        } else {
            // Beside each other and equally high, as iOS's two tiles.
            Row(around.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) { tiles(Modifier.weight(1f)) }
        }
    }
    ui.message?.let { item { ClaimNote(it, "pay.sheet.entries.message", PPInk.RedText) } }
}

@Composable
private fun AddTile(
    title: String, hint: String, icon: ImageVector, tint: Color, enabled: Boolean, open: Boolean, tag: String, modifier: Modifier, onClick: () -> Unit,
) {
    Column(
        modifier.fillMaxHeight().heightIn(min = 48.dp).alpha(if (open) 1f else 0.5f).clip(RoundedCornerShape(14.dp)).background(PPInk.Card)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(14.dp).testTag(tag),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(icon, contentDescription = null, tint = tint)
        Text(title, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
        Text(hint, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
    }
}

/** Each file of an entry, opened in the app, or the words for an older expense that kept only a name (iOS `ClaimEvidenceLinks`). */
@Composable
private fun EvidenceLinks(entries: OwnSheetEntries, entry: OwnEntryRef, tag: String, onOpen: (FileViewerRequest) -> Unit) {
    val start = entries.starts[entry] ?: return
    EvidenceLinks(start.evidence, entries.words.legacyReceipt.takeIf { !start.input.receiptName.isNullOrEmpty() }, tag, onOpen)
}

@Composable
internal fun EvidenceLinks(files: List<JsonObject>, legacyReceipt: String?, tag: String, onOpen: (FileViewerRequest) -> Unit) {
    files.forEachIndexed { i, file ->
        val path = file.text("path") ?: return@forEachIndexed
        val name = file.text("name").orEmpty()
        Row(
            Modifier.heightIn(min = 48.dp).clickable(role = Role.Button) { onOpen(evidenceRequest(path)) }.testTag("$tag.file.$i"),
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.AttachFile, contentDescription = if (name.isBlank()) stringResource(R.string.task_file) else null, tint = PPInk.BlueText)
            Text(
                if (file.text("kind") == "personalSiteAudit") stringResource(R.string.pay_entry_audit_copy, name) else name,
                style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, color = PPInk.BlueText,
            )
        }
    }
    if (files.isEmpty() && legacyReceipt != null) {
        Text(legacyReceipt, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.testTag("$tag.legacyReceipt"))
    }
}

/** Edit and Delete under one entry (iOS `entryActions`); under each other when large text leaves no room beside. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EntryButtons(words: OwnEntryWords, entry: OwnEntryRef, busy: Boolean, tag: String, onAsk: (EntryAsk) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        TextButton(onClick = { onAsk(EntryAsk.Edit(entry)) }, enabled = !busy, modifier = Modifier.testTag("$tag.edit")) { Text(words.edit) }
        TextButton(onClick = { onAsk(EntryAsk.Delete(entry)) }, enabled = !busy, modifier = Modifier.testTag("$tag.delete")) { Text(words.delete, color = PPInk.RedText) }
    }
}

/** One late extra (iOS `lateExtraOwnerRow`): it pays only once approved, so its amount is grey until then. */
@Composable
private fun LateExtraLine(row: LateExtraRow, entries: OwnSheetEntries, busy: Boolean, onOpen: (FileViewerRequest) -> Unit, onAsk: (EntryAsk) -> Unit) {
    val tag = "pay.sheet.late.${row.ref.id}"
    val approved = row.state == "approved"
    Row(Modifier.fillMaxWidth().padding(14.dp).testTag(tag), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(row.title, fontWeight = FontWeight.SemiBold, color = PPInk.Ink, textDecoration = if (row.state == "declined") TextDecoration.LineThrough else null)
            val kind = stringResource(
                if (row.ref.kind == TimesheetEntryKinds.PRICE_WORK) R.string.pay_entry_late_price_work else R.string.pay_entry_late_expense,
                row.jobNumber.ifBlank { "—" },
            )
            listOf(kind, row.evidenceCount).filter(String::isNotBlank).forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2) }
            // A later row with the same id is not the entry these files belong to.
            if (row.actionable) EvidenceLinks(entries, row.ref, tag, onOpen)
            row.label?.let {
                Text(
                    it, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold,
                    color = if (approved) PPInk.GreenText else PPInk.AmberText, modifier = Modifier.testTag("$tag.label"),
                )
            }
            if (entries.mayAddLate && row.actionable) EntryButtons(entries.words, row.ref, busy, tag, onAsk)
        }
        val was = row.amountWas
        if (was != null) AdjustedAmount(row.amount, was, row.decision, "$tag.amount")
        else Text(row.amount, fontWeight = FontWeight.SemiBold, color = if (approved) PPInk.Ink else PPInk.Ink2, modifier = Modifier.testTag("$tag.amount"))
    }
}

@Composable
private fun OwnEntryRow(
    entry: SheetEntry, managerSigned: Boolean, decisionsApply: Boolean, tag: String, files: @Composable () -> Unit, buttons: @Composable () -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(14.dp).testTag(tag), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                entry.title, fontWeight = FontWeight.SemiBold, color = PPInk.Ink,
                textDecoration = if (decisionsApply && entry.decision == "declined") TextDecoration.LineThrough else null,
            )
            listOf(entry.details, entry.dayKey?.let(PayFormat::day).orEmpty(), entry.evidenceCount).filter(String::isNotBlank).forEach {
                Text(it, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2)
            }
            files()
            val waiting = entry.declinedWaiting
            when {
                waiting != null -> Text(
                    waiting, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, color = PPInk.AmberText,
                    modifier = Modifier.testTag("$tag.waiting"),
                )
                // Web's chip: never for one not decided; "Approved" (also an entry nobody looked at) only once they signed.
                decisionsApply && entry.decision != "pending" && (managerSigned || entry.decision != "approved") -> DecisionLabel(entry.decision)
            }
            buttons()
        }
        val was = entry.shownAmountWas
        when {
            entry.shownAmount == null -> Unit
            was != null -> AdjustedAmount(entry.shownAmount.orEmpty(), was, entry.decision, "$tag.amount")
            else -> Text(entry.shownAmount.orEmpty(), fontWeight = FontWeight.Bold, color = PPInk.Ink, modifier = Modifier.testTag("$tag.amount"))
        }
    }
}
