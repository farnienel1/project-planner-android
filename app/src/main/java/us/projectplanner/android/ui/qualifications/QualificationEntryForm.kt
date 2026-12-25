package us.projectplanner.android.ui.qualifications

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import us.projectplanner.android.ui.components.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import us.projectplanner.android.R
import us.projectplanner.android.data.QualificationOutcome
import us.projectplanner.android.rulebook.QualificationNameCheck
import us.projectplanner.android.ui.applock.LocalAppLockCovering
import us.projectplanner.android.ui.components.PPCard
import us.projectplanner.android.ui.components.PPInk
import us.projectplanner.android.ui.components.PPPage
import us.projectplanner.android.ui.components.namedAlertTitle
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.theme.PPColor

/** "Add Qualification" ([entry] null) or "Edit Qualification" (iOS `AddQualificationView`, `EditOrganisationQualificationView`). */
data class LibraryEntryUi(
    val entry: LibraryRowUi? = null,
    val name: String = "",
    /** `qualificationNameCheck(...).canSave` of the name typed last. */
    val canSave: Boolean = false,
    val saving: Boolean = false,
    val deleting: Boolean = false,
    /** "Delete “…”?" is on the screen. */
    val asking: Boolean = false,
    val message: String? = null,
) {
    val busy: Boolean get() = saving || deleting
}

/** What the form can do; the screen tests pass their own. */
internal interface LibraryEntryActions {
    fun type(name: String) = Unit
    fun save() = Unit
    fun cancel() = Unit
    fun askDelete() = Unit
    fun cancelDelete() = Unit
    fun delete() = Unit
}

/** The entry called [name] was not saved or deleted, told once its form had closed. [title]: the rulebook's, else [LibraryEntryWords.rules] with no name after it. */
internal data class LibraryEntryProblem(val name: String, val message: String, val title: String)

/** The words the form says when a save or delete did not go through. */
internal class LibraryEntryWords(val rules: String, val tryAgain: String)

/** The form's state. What may be saved and what is written are the rulebook's ([nameCheck], [saveEntry]). */
internal class LibraryEntryController(
    private val scope: CoroutineScope,
    private val words: LibraryEntryWords,
    private val nameCheck: suspend (name: String, id: String?) -> QualificationNameCheck?,
    private val saveEntry: suspend (id: String?, name: String) -> QualificationOutcome,
    private val deleteEntry: suspend (id: String) -> QualificationOutcome,
    /** `LATE_REFUSAL_TITLE` ("Change not saved"); null without an answer. */
    private val refusalTitle: suspend () -> String?,
) : LibraryEntryActions {
    private val form = MutableStateFlow<LibraryEntryUi?>(null)
    val ui: StateFlow<LibraryEntryUi?> = form.asStateFlow()
    private var checking: Job? = null

    private val late = MutableStateFlow<LibraryEntryProblem?>(null)
    /** Which entry's save or delete did not go through once its form had closed, and why: an alert over the page. */
    val notSaved: StateFlow<LibraryEntryProblem?> = late.asStateFlow()

    /** Counts forms opened and closed, so a late answer changes only the form that asked. */
    private var opened = 0

    fun add() {
        opened++
        form.value = LibraryEntryUi()
    }

    fun edit(row: LibraryRowUi) {
        opened++
        form.value = LibraryEntryUi(entry = row, name = row.name)
    }

    /**
     * Cancel, back, or the page started again: the form closes, also while a save or delete is on its way, which carries on
     * (iOS's Cancel is never greyed out). A late refusal still says so ([notSaved]).
     */
    fun close() {
        opened++
        form.value = null
    }

    override fun cancel() = close()

    fun dismissNotSaved() {
        late.value = null
    }

    override fun type(name: String) {
        val now = form.value?.takeUnless { it.busy } ?: return
        form.value = now.copy(name = name, message = null)
        checking?.cancel()
        checking = scope.launch {
            val check = nameCheck(name, now.entry?.key)
            form.update { open ->
                if (open == null || open.name != name || open.entry != now.entry) open
                else open.copy(canSave = check?.canSave == true, message = if (check == null) words.rules else null)
            }
        }
    }

    override fun save() {
        val now = form.value?.takeIf { it.canSave && !it.busy } ?: return
        form.value = now.copy(saving = true, message = null)
        val mine = opened
        scope.launch {
            // Once started, the save finishes even if the form and its page close (Cancel, then Back) meanwhile.
            val outcome = withContext(NonCancellable) {
                // Asked again: Save may be pressed before the last letter's answer came.
                val check = nameCheck(now.name, now.entry?.key)
                when (check?.canSave) {
                    null -> QualificationOutcome.RulesUnavailable
                    false -> null
                    true -> saveEntry(now.entry?.key, now.name)
                }
            }
            if (outcome == null && opened == mine) form.value = now.copy(canSave = false)
            else finish(outcome ?: QualificationOutcome.Failed(null), mine, now.name)
        }
    }

    override fun askDelete() = form.update { it?.takeUnless(LibraryEntryUi::busy)?.copy(asking = true) ?: it }

    override fun cancelDelete() = form.update { it?.copy(asking = false) }

    override fun delete() {
        val now = form.value?.takeIf { it.asking && !it.busy } ?: return
        val entry = now.entry ?: return
        form.value = now.copy(asking = false, deleting = true, message = null)
        val mine = opened
        scope.launch { finish(withContext(NonCancellable) { deleteEntry(entry.key) }, mine, entry.name) }
    }

    /** Done: the form closes. Otherwise it stays, with why; closed meanwhile, why is said over the page, naming [name]. [mine]: the form that asked. */
    private suspend fun finish(outcome: QualificationOutcome, mine: Int, name: String) {
        val message = when (outcome) {
            QualificationOutcome.Saved, is QualificationOutcome.SavedExcept, is QualificationOutcome.Waiting -> null
            is QualificationOutcome.Offline -> outcome.message
            is QualificationOutcome.Refused -> outcome.message
            QualificationOutcome.RulesUnavailable -> words.rules
            is QualificationOutcome.Failed -> outcome.message ?: words.tryAgain
        }
        Feedback.saved(message == null)
        if (opened == mine) form.update { if (message == null) null else it?.copy(saving = false, deleting = false, message = message) }
        else if (message != null) {
            val title = refusalTitle()
            late.value = if (title == null) LibraryEntryProblem("", message, words.rules) else LibraryEntryProblem(name.trim(), message, title)
        }
    }
}

/** A save or delete that did not go through once its form had closed ([LibraryEntryController.notSaved]). */
@Composable
internal fun LibraryEntryNotSaved(problem: LibraryEntryProblem?, onDismiss: () -> Unit) {
    if (LocalAppLockCovering.current) return
    if (problem == null) return
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(namedAlertTitle(problem.title, problem.name)) },
        text = { Text(problem.message, modifier = Modifier.testTag("qualificationEntry.notSaved")) },
        confirmButton = { TextButton(onClick = onDismiss, modifier = Modifier.testTag("qualificationEntry.notSaved.ok")) { Text(stringResource(R.string.catalogue_ok)) } },
    )
}

/** The form over the page, as iOS's sheet. */
@Composable
internal fun LibraryEntryDialog(ui: LibraryEntryUi?, actions: LibraryEntryActions) {
    if (ui == null) return
    Dialog(onDismissRequest = actions::cancel, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        // Its own window: the room for the keyboard is made here, not by the shell.
        Box(Modifier.fillMaxSize().background(PPInk.Page).imePadding()) { LibraryEntryContent(ui, actions) }
    }
}

@Composable
internal fun LibraryEntryContent(ui: LibraryEntryUi, actions: LibraryEntryActions) {
    val tag = "qualificationEntry"
    val entry = ui.entry
    val canSave = ui.canSave && !ui.busy
    PPPage(
        title = stringResource(if (entry == null) R.string.qualifications_add_title else R.string.qualifications_edit_title),
        tag = tag, onBack = null, plainBar = true, inlineTitle = true, barStays = true,
        actions = {
            TextButton(onClick = actions::cancel, modifier = Modifier.testTag("$tag.cancel")) { Text(stringResource(R.string.qualifications_edit_cancel), color = Color.White) }
            TextButton(onClick = actions::save, enabled = canSave, modifier = Modifier.testTag("$tag.save")) {
                Text(
                    // iOS says "Saving…" on the edit form only.
                    stringResource(if (ui.saving && entry != null) R.string.qualifications_edit_saving else R.string.qualifications_edit_save),
                    color = if (canSave) Color.White else PPColor.OnNavySecondary, fontWeight = FontWeight.SemiBold,
                )
            }
        },
    ) {
        item { QualificationsNote(stringResource(if (entry == null) R.string.qualifications_add_section else R.string.qualifications_edit_section), "$tag.section") }
        item {
            PPCard(tag = "$tag.card") {
                Column(Modifier.fillMaxWidth().padding(14.dp)) {
                    OutlinedTextField(
                        value = ui.name, onValueChange = actions::type, enabled = !ui.busy, singleLine = true,
                        label = { Text(stringResource(if (entry == null) R.string.qualifications_add_name else R.string.qualifications_edit_name)) },
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                        modifier = Modifier.fillMaxWidth().testTag("$tag.name"),
                    )
                    val note = if (entry == null) stringResource(R.string.qualifications_add_note) else entry.detail
                    if (note != null) Text(note, style = MaterialTheme.typography.bodySmall, color = PPInk.Ink2, modifier = Modifier.padding(top = 8.dp).testTag("$tag.note"))
                }
            }
        }
        if (entry != null) {
            item {
                PPCard(tag = "$tag.deleteCard") {
                    TextButton(onClick = actions::askDelete, enabled = !ui.busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("$tag.delete")) {
                        Text(stringResource(R.string.qualifications_delete), color = if (ui.busy) PPInk.Ink2 else PPInk.RedText)
                    }
                }
            }
            item { QualificationsNote(stringResource(R.string.qualifications_delete_note), "$tag.deleteNote") }
        }
        ui.message?.let { item { QualificationsNote(it, "$tag.message", PPInk.RedText) } }
    }
    if (ui.asking && entry != null) {
        AlertDialog(
            onDismissRequest = actions::cancelDelete,
            modifier = Modifier.testTag("qualifications.delete"),
            title = { Text(stringResource(R.string.qualifications_delete_title, entry.name)) },
            text = { Text(stringResource(R.string.qualifications_delete_message)) },
            confirmButton = {
                TextButton(onClick = actions::delete, modifier = Modifier.testTag("qualifications.delete.confirm")) { Text(stringResource(R.string.qualifications_delete_confirm), color = PPInk.RedText) }
            },
            dismissButton = {
                TextButton(onClick = actions::cancelDelete, modifier = Modifier.testTag("qualifications.delete.cancel")) { Text(stringResource(R.string.qualifications_edit_cancel)) }
            },
        )
    }
}
