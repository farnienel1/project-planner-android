package us.projectplanner.android.ui.pay

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import us.projectplanner.android.R
import us.projectplanner.android.data.NoteUi
import us.projectplanner.android.data.OwnEntryOutcome
import us.projectplanner.android.data.OwnNote
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk

/** What the note card does ([us.projectplanner.android.data.OwnTimesheetNotes]). */
internal data class OwnNoteActions(
    /** The text this phone holds for the note; null: the stored one shows. */
    val ui: NoteUi? = null,
    /** The text held at this very moment, ahead of [ui]. */
    val held: () -> String? = { ui?.text },
    /** The page shows this note now. */
    val onShown: (OwnNote) -> Unit = {},
    val onTyped: (OwnNote, text: String) -> Unit = { _, _ -> },
    val onRetry: (OwnNote) -> Unit = {},
    val onKeepMine: (OwnNote) -> Unit = {},
    val onDropMine: (OwnNote) -> Unit = {},
) {
    /** A text the server does not have yet: signing waits for it, as on the iPhone every letter is saved before the signature. */
    val unsaved: Boolean get() = ui?.saved == false
}

/**
 * iOS "Note to manager" (`timesheets.textEditor`, InvoicingView.swift:3591–3609), on a sheet a line manager counter-signs. It saves
 * by itself; what could not be saved is said under it. On an exported sheet or a line manager's draft revision it is read only.
 */
@Composable
internal fun OwnNoteCard(note: OwnNote, actions: OwnNoteActions) {
    val ui = actions.ui
    LaunchedEffect(note) { actions.onShown(note) }
    if (!note.open && ui == null && note.stored.isBlank()) return
    var field by rememberSaveable(note.request.documentId, stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(actions.held() ?: note.stored)) }
    // Another text than the one in the box: stored on another device, kept from an earlier visit, or the other one chosen. The held
    // text is asked for afresh, so a letter typed a moment ago is never taken back.
    LaunchedEffect(note.stored, ui?.text) {
        val now = actions.held() ?: note.stored
        if (now != field.text) field = TextFieldValue(now, TextRange(now.length))
    }
    val label = stringResource(R.string.pay_note_to_manager)
    PPCard(tag = "pay.sheet.note") {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = PPInk.Ink)
            OutlinedTextField(
                value = field,
                onValueChange = { next ->
                    val changed = next.text != field.text
                    field = next
                    if (changed) actions.onTyped(note, next.text)
                },
                enabled = note.open,
                minLines = 3,
                shape = RoundedCornerShape(12.dp),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier.fillMaxWidth().heightIn(min = 74.dp).semantics { contentDescription = label }.testTag("pay.sheet.note.text"),
            )
            if (ui == null || ui.saved) return@Column
            val other = ui.other
            val problem = ui.problem
            when {
                // Exported, or with the line manager, before it could be saved: it cannot be any more.
                !note.open -> {
                    NoteLine(stringResource(R.string.own_note_closed), PPInk.RedText)
                    NoteButton(R.string.own_note_use_stored, "pay.sheet.note.useStored") { actions.onDropMine(note) }
                }
                other != null -> {
                    NoteLine(stringResource(R.string.own_note_other, other.ifBlank { stringResource(R.string.own_note_other_empty) }), PPInk.AmberText)
                    NoteButton(R.string.own_note_keep_mine, "pay.sheet.note.keepMine") { actions.onKeepMine(note) }
                    NoteButton(R.string.own_note_use_other, "pay.sheet.note.useOther") { actions.onDropMine(note) }
                }
                problem != null -> {
                    NoteLine(problemWords(problem), PPInk.RedText)
                    // Offline sends itself once the connection is back; what the rules refused is not asked for again.
                    if (problem !is OwnEntryOutcome.Offline && problem !is OwnEntryOutcome.Refused) NoteButton(R.string.try_again, "pay.sheet.note.retry") { actions.onRetry(note) }
                    if (problem is OwnEntryOutcome.Refused) NoteButton(R.string.own_note_use_stored, "pay.sheet.note.useStored") { actions.onDropMine(note) }
                }
                else -> NoteLine(stringResource(R.string.own_note_saving), PPInk.Ink2)
            }
        }
    }
}

@Composable
private fun problemWords(problem: OwnEntryOutcome): String = when (problem) {
    is OwnEntryOutcome.Offline -> stringResource(R.string.own_note_offline)
    OwnEntryOutcome.RulesUnavailable -> stringResource(R.string.engine_failed)
    is OwnEntryOutcome.Refused -> problem.message ?: stringResource(R.string.pay_claims_failed)
    is OwnEntryOutcome.Failed -> problem.message?.takeIf(String::isNotBlank) ?: stringResource(R.string.pay_claims_failed)
    OwnEntryOutcome.Unconfirmed -> stringResource(R.string.own_note_unconfirmed)
    OwnEntryOutcome.AlreadySaving, is OwnEntryOutcome.Saved -> stringResource(R.string.own_note_saving)
}

@Composable
private fun NoteLine(text: String, colour: Color) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = colour, modifier = Modifier.testTag("pay.sheet.note.state"))
}

@Composable
private fun NoteButton(words: Int, tag: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.heightIn(min = 48.dp).testTag(tag)) { Text(stringResource(words)) }
}

/** The note of the sheet on screen; nothing while there is none ([note] null). */
@Composable
internal fun rememberOwnNote(vm: PayViewModel, note: OwnNote?): OwnNoteActions {
    val shown by vm.notes.collectAsStateWithLifecycle()
    if (note == null) return OwnNoteActions()
    return OwnNoteActions(
        ui = vm.noteOf(note, shown),
        held = { vm.noteOf(note, vm.notes.value)?.text },
        onShown = vm::noteShown,
        onTyped = vm::noteTyped,
        onRetry = vm::noteRetry,
        onKeepMine = vm::noteKeepMine,
        onDropMine = vm::noteDropMine,
    )
}
