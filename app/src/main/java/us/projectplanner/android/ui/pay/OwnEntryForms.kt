package us.projectplanner.android.ui.pay

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.data.OwnEntryRef
import us.projectplanner.android.data.OwnEntryStart
import us.projectplanner.android.data.OwnSheetEntries
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.timesheetEntryGoneMessage
import us.projectplanner.android.ui.pay.claims.ClaimFormController
import us.projectplanner.android.ui.pay.claims.ClaimFormWork
import us.projectplanner.android.ui.pay.claims.ClaimWords

/** Every word the form of one entry is drawn with. */
internal class EntryFormWords(val look: OwnEntryFormLook, val claim: ClaimWords) {
    companion object {
        /** Null: the rulebook has no answer for one of them. */
        suspend fun load(engine: RulebookEngine, kind: String, editing: Boolean): EntryFormWords? =
            EntryFormWords(OwnEntryFormLook.load(engine, kind, editing) ?: return null, ClaimWords.load(engine, kind) ?: return null)
    }
}

/**
 * The Add / Edit form over the person's own timesheet: opened, brought back after Android closed the app (known issue #810), or
 * given up. What was typed and picked goes only when the person gives it up, or when its entry has left the sheet and the
 * rulebook's words for that can be shown.
 */
internal class OwnEntryForms(
    private val scope: CoroutineScope,
    /** Null until a person is signed in. */
    private val engine: () -> RulebookEngine?,
    /** "Couldn't load the rules — try again". */
    private val noAnswer: () -> String,
    /** Asked before the words are read, so the form belongs to the person and organisation it was asked for in. Null: nobody is signed in. */
    private val work: (OwnSheetEntries, OwnEntryRef, OwnEntryStart?) -> ClaimFormWork?,
    private val controller: (ClaimFormWork) -> ClaimFormController,
    private val load: suspend (RulebookEngine, String, Boolean) -> EntryFormWords? = { rules, kind, editing -> EntryFormWords.load(rules, kind, editing) },
    /** Not the page's scope: it may be closing, and the files deleted here are people's documents. */
    private val files: CoroutineScope = CoroutineScope(Dispatchers.IO),
) {
    /** What is running on the sheet's entries, and what is said about them. */
    val entries = MutableStateFlow(OwnEntriesUi())

    /** The open form. */
    val form = MutableStateFlow<OwnEntryForm?>(null)

    /** Counts the visits of the sheet's page ([pageClosed]). */
    private var visits = 0

    /**
     * Opens the form that adds ([isNew]) or changes [entry]. Its words are read first: with no answer the sheet says so and no
     * form opens. [filled]: the form as it was left; with no answer, or nobody signed in yet, it waits ([OwnEntriesUi.waiting]) and
     * the sheet offers Try again.
     */
    fun open(sheet: OwnSheetEntries, entry: OwnEntryRef, isNew: Boolean, filled: String? = null) {
        val sheetId = sheet.request.documentId
        val held = form.value
        // One of another sheet, not saved once its page had closed ([pageClosed]), gives way to the one asked for now.
        if (entries.value.busy || held != null && (held.documentId == sheetId || held.saving)) return
        val rules = engine() ?: return keepWaiting(sheetId, filled)
        val start = if (isNew) null else sheet.starts[entry] ?: return entryGone(rules, sheetId, filled)
        val asked = work(sheet, entry, start) ?: return keepWaiting(sheetId, filled)
        entries.update { it.next(sheetId).copy(busy = true, waiting = filled) }
        val visit = visits
        scope.launch {
            val words = load(rules, entry.kind, !isNew)
            if (givenUp(filled)) return@launch
            // The page closed meanwhile: no form opens by itself over the next one.
            if (visit != visits) return@launch entries.update { OwnEntriesUi() }
            entries.update { it.afterWords(answered = words != null, noAnswer = noAnswer()) }
            if (words == null) return@launch
            val opened = controller(asked)
            if (filled == null || OwnEntryForm.before(filled)?.form?.let(opened::reopen) != true) opened.open(if (isNew) null else JsonObject(emptyMap()))
            close()
            form.value = OwnEntryForm(sheetId, entry, isNew, opened, words.claim, words.look)
        }
    }

    /** Closes the form; a save still uploading is cancelled and what it uploaded deleted ([ClaimFormController.close]). */
    fun close() {
        form.value?.form?.close()
        form.value = null
    }

    private val OwnEntryForm.saving: Boolean get() = form.ui.value?.saving != null

    /** Opens the form again as [filled] ([OwnEntryForm.filled]) left it, with the same entry, so saving it again replaces it. */
    fun reopen(sheet: OwnSheetEntries, filled: String) {
        val before = OwnEntryForm.before(filled) ?: return forget(filled)
        open(sheet, before.entry, before.isNew, filled)
    }

    /** Cancel on that Try again, or the page is left: what was typed goes, and the files picked for it. */
    fun giveUp() {
        entries.value.waiting?.let(::forget)
    }

    /**
     * The pages of the sheets [closed] have closed: [giveUp], and what the last change said was read there. What was said about
     * another sheet after its page had closed waits for that sheet, and so does a form that could not be saved by then, with what was
     * typed in it. One being saved stays until its answer has come.
     */
    fun pageClosed(closed: Set<String>) {
        visits++
        form.value?.let { if (it.documentId in closed && !it.saving) close() }
        if (entries.value.documentId !in closed) return
        giveUp()
        entries.update { if (it.busy) it else it.copy(message = null, signatureRemoved = null) }
    }

    /** The person has read that the entry is gone ([OwnEntriesUi.gone]). */
    fun goneRead() = entries.update { it.copy(gone = null) }

    /** Nobody is signed in yet: a form being brought back is kept for Try again; any other is asked for again. */
    private fun keepWaiting(sheetId: String, filled: String?) {
        if (filled != null) entries.update { it.next(sheetId).copy(waiting = filled) }
    }

    /** The form being brought back was given up while the rulebook was asked. */
    private fun givenUp(filled: String?): Boolean = filled != null && entries.value.waiting != filled

    private fun forget(filled: String) {
        entries.update { if (it.waiting == null) it else it.copy(busy = false, waiting = null) }
        val picks = OwnEntryForm.before(filled)?.picks.orEmpty()
        if (picks.isNotEmpty()) files.launch { picks.forEach { it.delete() } }
    }

    /**
     * The entry to change has left the sheet (deleted on another device), said in the rulebook's words
     * (`TIMESHEET_AMOUNT_EDIT_REFUSAL_MESSAGES.notFound`): in a box of its own when a form was brought back for it, as that form
     * goes with it. Without the words nothing goes: the form waits for Try again.
     */
    private fun entryGone(rules: RulebookEngine, sheetId: String, filled: String?) {
        entries.update { it.next(sheetId).copy(busy = true, waiting = filled) }
        scope.launch {
            val words = rules.timesheetEntryGoneMessage()
            if (givenUp(filled)) return@launch
            if (words != null && filled != null) forget(filled)
            entries.update {
                when {
                    words == null -> it.afterWords(answered = false, noAnswer = noAnswer())
                    filled == null -> it.next(sheetId).copy(message = words)
                    else -> it.next(sheetId).copy(gone = words)
                }
            }
        }
    }
}
