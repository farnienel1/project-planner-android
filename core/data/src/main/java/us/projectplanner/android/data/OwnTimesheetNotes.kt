package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** The "Note to manager" of the person's own sheet (iOS `MyTimesheetView`; not on a self-signed sheet, RULEBOOK §8). */
data class OwnNote(
    val request: OwnEntriesRequest,
    /** The note as stored now. */
    val stored: String,
    /** False on an exported sheet and on a line manager's draft revision: the security rules take no note there. */
    val open: Boolean,
)

/** A note typed here that the server does not have yet. [known]: every text this phone read or sent for it. */
data class NoteDraft(val text: String, val known: Set<String>)

/** The unsaved notes on this phone, so one outlives the page, a lost connection and the app being closed. */
interface NoteDrafts {
    fun put(key: String, draft: NoteDraft)
    fun get(key: String): NoteDraft?
    fun remove(key: String)
    fun clear()
}

/** Saves a note ([OwnTimesheetEntriesSaver.saveNote]), online only. */
interface NoteSaver {
    val online: StateFlow<Boolean>
    suspend fun saveNote(session: Session, request: OwnEntriesRequest, text: String, known: Set<String>): OwnNoteOutcome
}

/** What the page shows for the note while this phone holds a text of its own for it. */
data class NoteUi(
    val text: String,
    /** The server has it: the page's own copy follows in a moment. */
    val saved: Boolean = false,
    /** Why the last save did not go through. */
    val problem: OwnEntryOutcome? = null,
    /** What another device made of the note meanwhile: the person chooses which one stays. */
    val other: String? = null,
)

/**
 * Keeps the "Note to manager" while it is typed (parity A65). iOS saves at each letter; here one save follows each pause in
 * typing ([pauseMs]), through [OwnTimesheetEntriesSaver.saveNote]. Each letter goes to [drafts] first, and the timer and the save
 * run in [scope] (the app's), so leaving the page loses nothing. What could not be saved stays on this phone and is sent
 * when the connection is back while the app runs, with "Try again", or when the sheet is opened again.
 */
class OwnTimesheetNotes(
    private val saver: NoteSaver,
    private val drafts: NoteDrafts,
    private val scope: CoroutineScope,
    private val pauseMs: Long = 1_500,
) {
    private class Note(val session: Session, val request: OwnEntriesRequest) {
        @Volatile var draft: NoteDraft? = null
        @Volatile var timer: Job? = null
    }

    private val notes = HashMap<String, Note>()
    /** The last text saved from here for each note, and those before it: the page's copy may still be one of them. */
    private val sent = HashMap<String, Set<String>>()
    private val saving = Mutex()
    private val states = MutableStateFlow<Map<String, NoteUi>>(emptyMap())

    /** By [key]. */
    val shown: StateFlow<Map<String, NoteUi>> = states.asStateFlow()

    init {
        scope.launch {
            saver.online.collect { online -> if (online) waiting().forEach { save(it) } }
        }
    }

    /** The page shows [note]: a text this phone still holds for it is sent now. */
    fun opened(session: Session, note: OwnNote) {
        val key = key(session, note.request)
        synchronized(notes) {
            val held = note(key, session, note.request)
            val ui = states.value[key]
            val draft = held.draft
            if (draft == null) {
                // Saved here, and the page has it (or something newer): its own copy is shown again.
                if (ui != null && (note.stored == ui.text || note.stored !in sent[key].orEmpty())) forget(key)
                return
            }
            if (ui == null) show(key, NoteUi(draft.text))
            // Still typing: the pause sends it.
            if (!note.open || held.timer?.isActive == true) return
        }
        scope.launch { save(key) }
    }

    /** The person typed: the note is [text] now, over the [seen] one. */
    fun typed(session: Session, request: OwnEntriesRequest, seen: String, text: String) {
        val key = key(session, request)
        synchronized(notes) {
            val note = note(key, session, request)
            // Over an unsaved text the page may show another device's note by now: that one is not known, it is asked about.
            val draft = NoteDraft(text, note.draft?.known ?: sent[key] ?: setOf(seen))
            note.draft = draft
            drafts.put(key, draft)
            // The question which note stays is answered with the buttons, not by the next letter.
            states.update { it + (key to NoteUi(text, other = it[key]?.other)) }
            restart(key, note)
        }
    }

    /** "Keep mine": the other device's note is known now, so this one may take its place. */
    fun keepMine(session: Session, request: OwnEntriesRequest) {
        val key = key(session, request)
        synchronized(notes) {
            val note = notes[key] ?: return
            val draft = note.draft ?: return
            val other = states.value[key]?.other ?: return
            note.draft = draft.copy(known = draft.known + other).also { drafts.put(key, it) }
            states.update { it + (key to NoteUi(draft.text)) }
        }
        scope.launch { save(key) }
    }

    /** "Try again" after a save that did not go through. */
    fun retry(session: Session, request: OwnEntriesRequest) {
        val key = key(session, request)
        synchronized(notes) {
            val draft = notes[key]?.draft ?: return
            states.update { it + (key to NoteUi(draft.text, other = it[key]?.other)) }
        }
        scope.launch { save(key) }
    }

    /** The text typed here goes; the page shows the stored note again. */
    fun dropMine(session: Session, request: OwnEntriesRequest) {
        val key = key(session, request)
        synchronized(notes) {
            notes[key]?.let { it.timer?.cancel(); it.draft = null }
            forget(key)
            drafts.remove(key)
        }
    }

    /** Signed out: nothing one person typed stays for the next. */
    fun clear() {
        synchronized(notes) {
            notes.values.forEach { it.timer?.cancel(); it.draft = null }
            notes.clear()
            sent.clear()
            states.value = emptyMap()
            drafts.clear()
        }
    }

    private fun note(key: String, session: Session, request: OwnEntriesRequest): Note =
        notes.getOrPut(key) { Note(session, request).also { it.draft = drafts.get(key) } }

    private fun forget(key: String) {
        states.update { it - key }
        sent.remove(key)
    }

    private fun waiting(): List<String> = synchronized(notes) { notes.filterValues { it.draft != null }.keys.toList() }

    private fun show(key: String, ui: NoteUi) = states.update { it + (key to ui) }

    private fun restart(key: String, note: Note) {
        note.timer?.cancel()
        // Only the wait is cancelled by the next letter, never a save under way.
        note.timer = scope.launch {
            delay(pauseMs)
            scope.launch { save(key) }
        }
    }

    private suspend fun save(key: String): Unit = saving.withLock {
        val (note, draft) = synchronized(notes) { notes[key]?.let { note -> note.draft?.let { note to it } } } ?: return
        if (states.value[key]?.other != null) return
        val outcome = saver.saveNote(note.session, note.request, draft.text, draft.known)
        synchronized(notes) {
            // Dropped, or signed out, while it was sent.
            val now = notes[key]?.takeIf { it === note }?.draft ?: return
            val typedOn = now.text != draft.text
            when (outcome) {
                OwnNoteOutcome.Saved -> {
                    sent[key] = draft.known + draft.text
                    if (typedOn) {
                        note.draft = now.copy(known = now.known + draft.text).also { drafts.put(key, it) }
                    } else {
                        note.draft = null
                        drafts.remove(key)
                        show(key, NoteUi(draft.text, saved = true))
                    }
                }
                is OwnNoteOutcome.ChangedElsewhere -> show(key, NoteUi(now.text, other = outcome.note))
                is OwnNoteOutcome.NotSaved -> {
                    // It may have arrived all the same: then the stored note is this one, not another device's.
                    if (outcome.outcome == OwnEntryOutcome.Unconfirmed) note.draft = now.copy(known = now.known + draft.text).also { drafts.put(key, it) }
                    show(key, NoteUi(now.text, problem = outcome.outcome))
                }
            }
        }
    }

    companion object {
        fun key(session: Session, request: OwnEntriesRequest): String = "${session.uid}/${session.organizationId}/${request.documentId}"

        /**
         * [clear]s each time the account of [uid] goes. At app start "nobody" may only mean that the sign-in has not been
         * read yet, so the unsaved notes stay for the person they are kept for.
         */
        suspend fun clearWithTheAccount(uid: Flow<String?>, clear: () -> Unit) {
            var signedIn: String? = null
            uid.distinctUntilChanged().collect { now ->
                if (signedIn != null) clear()
                signedIn = now
            }
        }
    }
}
