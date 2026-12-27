package us.projectplanner.android.ui.qualifications

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import us.projectplanner.android.R
import us.projectplanner.android.data.DailyOverviewInput
import us.projectplanner.android.data.FileReportPeople
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.MyQualifications
import us.projectplanner.android.data.MyQualificationsData
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.data.PlannedListener
import us.projectplanner.android.data.QUALIFICATIONS_LIBRARY_ACTION
import us.projectplanner.android.data.QUALIFICATIONS_SAVE_ACTION
import us.projectplanner.android.data.QUALIFICATION_CERTIFICATE_UPLOAD_KIND
import us.projectplanner.android.data.QualificationDraftRow
import us.projectplanner.android.data.QualificationLibraryData
import us.projectplanner.android.data.QualificationOutcome
import us.projectplanner.android.data.QualificationsDraft
import us.projectplanner.android.data.QualificationsEditor
import us.projectplanner.android.data.ReadState
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.UploadCheckResult
import us.projectplanner.android.data.UploadSource
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.qualificationsFiltered
import us.projectplanner.android.data.startedAgain
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.canManageOrganisationQualifications
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.uploadAllowedHint
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.files.asFilled
import us.projectplanner.android.ui.files.copyPicked
import us.projectplanner.android.ui.files.pickedFacts
import us.projectplanner.android.ui.files.whileWanted
import us.projectplanner.android.ui.files.readFilled
import us.projectplanner.android.ui.nav.SaysWhatFailed
import us.projectplanner.android.ui.nav.StartsAgain
import us.projectplanner.android.ui.orgsettings.PhoneLogoRedraw
import us.projectplanner.android.ui.session.SessionDataViewModel
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject

/** The person's qualifications as the form shows them, and where their unsaved presses stand. */
data class QualificationsForm(
    val rows: List<QualificationDraftRow>,
    val hasChanges: Boolean = false,
    val saving: Boolean = false,
    /** The save goes on, but the server has been slow to answer: the page says so and nothing can be pressed twice. */
    val waiting: Boolean = false,
    /** The company has no library entries at all, so there is nothing to add. */
    val libraryEmpty: Boolean = false,
    /** `canManageOrganisationQualifications`: with an empty library this person is told where to fill it, not whom to ask. */
    val keepsLibrary: Boolean = false,
    /** `uploadAllowedHint` for a certificate. */
    val hint: String? = null,
    val gate: ActionGate = ActionGate.Enabled,
    /** The red line above the list: what the last Save or picked file came to. */
    val problem: String? = null,
    /** How many Saves and picked files were refused: the same words after another one are said anew. */
    val refusals: Int = 0,
    /** What is typed in "Filter list" (iOS `qualificationSearchText`): [rows] holds only what it finds. */
    val filter: String = "",
    /** The `operatives` row these are kept on: the parent of a reported certificate. */
    val operativeId: String = "",
    /** Whose certificates these are and who looks at them (sign-in ids): one's own is not one's own to report. */
    val certificatePeople: FileReportPeople? = null,
    /** The qualifications whose picked certificate is still being copied and checked: Save waits, so it is not left behind. */
    val preparing: Set<String> = emptySet(),
    /** None of theirs is known and the list they are kept in was not read: [rows] are only what was added here. */
    val unread: NotRead? = null,
) {
    /** iOS `canEditAssignments`: not while it saves, and only when the rulebook lets a change be made now. */
    val canEdit: Boolean get() = !saving && gate == ActionGate.Enabled
    val canSave: Boolean get() = canEdit && hasChanges && preparing.isEmpty()
}

sealed interface QualificationsFormUi {
    /** No row to keep them on, with the rulebook's words why. [loading]: the list of rows is not here yet. */
    data class NotLinked(val message: String, val loading: Boolean = false) : QualificationsFormUi
    data class Listed(val form: QualificationsForm) : QualificationsFormUi
}

/** The picker: the library less what the person already has, and what was picked this time. [keeper]: its "Add", a new library entry. */
data class QualificationPickerUi(val library: PageState<LibraryUi>, val picked: Set<String>, val query: String, val keeper: LibraryKeeperUi = LibraryKeeperUi())

/**
 * One person's qualifications and the changes to them (iOS `OperativeQualificationsEditorView`): My Qualifications, or,
 * from Edit user, someone else's. What the person pressed is a [QualificationsDraft] over the live row; [QualificationsEditor]
 * saves it. A certificate is copied into the app's cache, checked, and a photo is redrawn, before it is offered ([prepareCertificate]).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class QualificationsEditorViewModel @Inject constructor(
    private val editor: QualificationsEditor,
    @ApplicationContext private val context: Context,
) : ViewModel(), StartsAgain, SaysWhatFailed {
    private val mine = MutableStateFlow<Flow<ReadState<MyQualifications>>?>(null)
    private val library = MutableStateFlow<QualificationLibraryData?>(null)
    private var engine: RulebookEngine? = null
    private var session: Session? = null
    private var certificatePeople: FileReportPeople? = null

    private val stored: StateFlow<ReadState<MyQualifications>> = mine.flatMapLatest { it ?: flowOf(ReadState.Loading) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ReadState.Loading)

    private data class Working(
        val draft: QualificationsDraft = QualificationsDraft(),
        val saving: Boolean = false,
        val waiting: Boolean = false,
        val problem: String? = null,
        val refusals: Int = 0,
        val hint: String? = null,
        val gate: ActionGate = ActionGate.Enabled,
        val keeper: LibraryKeeperUi = LibraryKeeperUi(),
        /** The certificates still being made ready, by qualification: the number of the file picked last for each. */
        val preparing: Map<String, Int> = emptyMap(),
    )

    private val working = MutableStateFlow(Working())
    private val search = MutableStateFlow("" to null as String?)

    /** "Filter list" (iOS `qualificationSearchText`): it narrows what the form shows, never what is saved. */
    private val listFilter = MutableStateFlow("")

    /** Set once a save is all done: the page from Edit user closes (iOS). */
    private val mutableSaved = MutableStateFlow(0)
    val saved: StateFlow<Int> = mutableSaved.asStateFlow()

    /** The picker's library, as the library page's own: whoever keeps it fills it from here too. */
    private val starter = StarterLibrary(viewModelScope) { editor.fillStarterLibrary(session ?: return@StarterLibrary, library.value?.serverIds ?: return@StarterLibrary) }

    private val everything = library.filterNotNull().flatMapLatest { it.state("", null) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ReadState.Loading)

    val ui: StateFlow<PageState<QualificationsFormUi>> = combine(stored, working, everything, listFilter, starter.filling) { state, now, templates, filter, filling ->
        when (state) {
            ReadState.Loading -> PageState.Loading
            ReadState.RulesUnavailable -> PageState.RulesUnavailable
            is ReadState.Ready -> PageState.Ready(
                when (val value = state.value) {
                    is MyQualifications.NotLinked -> QualificationsFormUi.NotLinked(value.message, value.loading)
                    is MyQualifications.Listed -> QualificationsFormUi.Listed(
                        QualificationsForm(
                            engine?.qualificationsFiltered(now.draft.rows(value.items), filter) ?: return@combine PageState.RulesUnavailable,
                            now.draft.hasChanges, now.saving, now.waiting,
                            libraryEmpty = !filling && libraryEmpty(templates),
                            keepsLibrary = now.keeper.allowed, hint = now.hint, gate = now.gate, problem = now.problem, refusals = now.refusals,
                            filter = filter, operativeId = value.operativeId, certificatePeople = certificatePeople, preparing = now.preparing.keys,
                            unread = state.unread,
                        ),
                    )
                },
                offline = state.failedSources > 0,
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PageState.Loading)

    /** What the person had when the picker opened: iOS leaves those out of it. */
    private val held = MutableStateFlow<Set<String>>(emptySet())
    private val shown = library.filterNotNull().let { source ->
        combine(source, search, held) { data, (query, section), had -> data.state(query, section, had) }.flatMapLatest { it }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ReadState.Loading)

    val picker: StateFlow<QualificationPickerUi> = combine(shown, working, search, starter.filling) { state, now, (query, _), filling ->
        QualificationPickerUi(libraryPage(state, query, filling), now.draft.changes.added.map { it.id }.toSet(), query, now.keeper)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), QualificationPickerUi(PageState.Loading, emptySet(), ""))

    /** [personId] null: the signed-in person. */
    fun open(session: Session, shared: SessionDataViewModel, personId: String? = null) {
        open(session, shared.engine, shared.listener, personId) { MyQualificationsData(shared.engine, shared.organization(session), session, personId ?: session.uid, editor.online).state }
    }

    /** [open] over the person's qualifications as [qualifications] gives them: asked for once, when the page first opens. */
    internal fun open(session: Session, engine: RulebookEngine, listener: PlannedListener, personId: String?, qualifications: () -> Flow<ReadState<MyQualifications>>) {
        starter.opened()
        if (mine.value != null) return
        this.session = session
        this.engine = engine
        certificatePeople = FileReportPeople(session.uid, ownerUserId = personId ?: session.uid)
        mine.value = qualifications()
        library.value = QualificationLibraryData(engine, listener, session, viewModelScope)
        viewModelScope.launch {
            val hint = engine.uploadAllowedHint(QUALIFICATION_CERTIFICATE_UPLOAD_KIND)
            working.update { it.copy(hint = hint) }
        }
        val asked = listener.retryAsks
        viewModelScope.launch {
            flow { emit(engine.canManageOrganisationQualifications(session.userDocument)) }.startedAgain(asked) { it == null }.collectLatest { keeps ->
                starter.answered(keeps)
                when (keeps) {
                    true -> editor.gates(QUALIFICATIONS_LIBRARY_ACTION, asked).collect { gate -> val keeper = libraryKeeper(gate, context.getString(R.string.engine_failed)); working.update { it.copy(keeper = keeper) } }
                    null -> working.update { it.copy(keeper = LibraryKeeperUi(message = context.getString(R.string.engine_failed))) }
                    false -> working.update { it.copy(keeper = LibraryKeeperUi()) }
                }
            }
        }
        viewModelScope.launch { editor.gates(QUALIFICATIONS_SAVE_ACTION, asked).collect { gate -> working.update { it.copy(gate = gate) } } }
        viewModelScope.launch(Dispatchers.IO) {
            // Copies a crash or a killed process left behind.
            val cutoff = System.currentTimeMillis() - PICK_COPY_MAX_AGE_MS
            pickFolder().listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.delete() }
        }
    }

    /** What is typed in "Filter list". */
    fun filterList(text: String) {
        listFilter.value = text
    }

    // MARK: - The form

    /** [keepProblem]: nobody pressed anything, so what was said of another file stays. */
    private fun change(keepProblem: Boolean = false, edit: (QualificationsDraft) -> QualificationsDraft) {
        var dropped = emptyList<UploadSource>()
        working.update { now ->
            if (now.saving) return
            val next = edit(now.draft)
            dropped = now.draft.pending.values - next.pending.values.toSet()
            now.copy(draft = next, problem = if (keepProblem) now.problem else null)
        }
        dropped.forEach { it.file.delete() }
    }

    private fun storedRow(id: String) = ((stored.value as? ReadState.Ready)?.value as? MyQualifications.Listed)?.items?.firstOrNull { it.row.text("id") == id }

    fun remove(id: String) {
        letGo(id)
        change { it.remove(id) }
    }

    /** A file still being made ready for [id] is wanted no longer: Save stops waiting for it, and it is dropped when it comes. */
    private fun letGo(id: String) = working.update { it.copy(preparing = it.preparing - id) }

    /** Expiry date "Yes": today on the organisation's calendar (`dayKeyInOrganizationZone`), as iOS. */
    fun setExpires(id: String, on: Boolean) {
        if (!on) return setExpiryDay(id, null)
        viewModelScope.launch {
            val zone = session?.timeZone ?: return@launch
            val today = engine?.dayKeyInOrganizationZone(DailyOverviewInput.iso(System.currentTimeMillis()), zone)
            if (today == null) refuse(context.getString(R.string.engine_failed)) else setExpiryDay(id, today)
        }
    }

    fun setExpiryDay(id: String, day: String?) = change { it.setExpiry(id, day, storedRow(id)?.expiryDayKey) }

    fun removeCertificate(id: String) {
        letGo(id)
        change { it.removeCertificate(id, stored = !storedRow(id)?.row?.text("certificateUrl").isNullOrBlank()) }
    }

    /** The form as saved again; a file still being made ready is dropped with the rest. */
    fun cancel() {
        working.update { it.copy(preparing = emptyMap()) }
        change { QualificationsDraft() }
    }

    /** Presses that leaving asks about first; not while they are being saved, which goes on. */
    val unsaved: Boolean get() = working.value.let { !it.saving && it.draft.hasChanges }

    /**
     * What is pressed and picked and not saved, for `KeepFilledForm`; null while there is nothing, and while it is saved.
     * Only the presses: the stored row is read again, so what changed on it meanwhile shows and is not written over.
     */
    fun filled(): String? = working.value.takeIf { unsaved }?.let { FilledQualifications.of(it.draft).asFilled() }

    /** [filled] back after Android closed the app; a certificate whose copy has gone from the phone is said to be missing. */
    fun reopen(filled: String) {
        val before = readFilled<FilledQualifications>(filled) ?: return
        val gone = when (before.gone) {
            FilledQualifications.Gone.Photo -> context.getString(R.string.qualifications_edit_unreadable)
            FilledQualifications.Gone.File -> context.getString(R.string.qualifications_edit_file_unreadable)
            null -> null
        }
        working.update { if (it.saving || it.draft.hasChanges) it else it.copy(draft = before.back(), problem = gone) }
    }

    /**
     * iOS `OperativeQualificationsEditorView`: what was ticked and typed, `qualificationSearchText` and the picker's search
     * are the view's own. Changes being saved stay until their answer, and are shown again if some of them did not go.
     */
    override fun startAgain() {
        cancel()
        listFilter.value = ""
        search.value = "" to null
        entry.close()
        starter.closed()
    }

    /** The number of the file picked last. */
    private var picks = 0

    /**
     * A file picked for [id]: copied, a photo redrawn, checked with `uploadAllowed`, then offered with Save. It takes the
     * place of one still being copied for [id], which may never come (a cloud drive that stops answering).
     */
    fun attach(id: String, uri: Uri) {
        val pick = ++picks
        working.update { it.copy(preparing = it.preparing + (id to pick), problem = null) }
        viewModelScope.launch {
            val wanted = { working.value.preparing[id] == pick }
            makeReady(id, uri, wanted)
            if (wanted()) letGo(id)
        }
    }

    /** [wanted]: whether the form still waits for this file; if not it is dropped at once ([whileWanted]), and nothing is said of it. */
    private suspend fun makeReady(id: String, uri: Uri, wanted: () -> Boolean) {
        val facts = whileWanted(wanted) { pickedFacts(context, uri) }
        val name = facts?.name.orEmpty()
        val early = facts?.size?.let { size -> editor.checkBeforeCopy(name, facts.type, size) }
        if (!wanted()) return
        when (early) {
            is UploadCheckResult.Refused -> return refuse(early.message)
            UploadCheckResult.RulesUnavailable -> return refuse(context.getString(R.string.engine_failed))
            null, is UploadCheckResult.Allowed -> Unit
        }
        val copy = whileWanted(wanted) { copyPicked(context, uri, ::pickFolder, "certificate", name) }
        if (copy == null) {
            if (wanted()) refuse(context.getString(R.string.qualifications_edit_file_unreadable))
            return
        }
        val picked = UploadSource(copy, name, facts?.type, photo = false)
        val prepared = prepareCertificate(picked, editor::photoCheck, redraw, editor::tooLarge, editor::check)
        if (!wanted()) {
            if (prepared is CertificatePick.Ready) prepared.source.file.delete()
            return
        }
        when (val ready = prepared) {
            is CertificatePick.Ready -> change(keepProblem = true) { it.attach(id, ready.source) }
            is CertificatePick.Refused -> refuse(ready.message)
            CertificatePick.Unreadable -> refuse(context.getString(R.string.qualifications_edit_unreadable))
            CertificatePick.RulesUnavailable -> refuse(context.getString(R.string.engine_failed))
        }
    }

    private fun refuse(words: String) = working.update { it.copy(problem = words, refusals = it.refusals + 1) }

    /** Save, in iOS's order: the list and dates, then each certificate. A file that fails stays for the next Save. */
    fun save() {
        val session = session ?: return
        val before = stored.value
        val listed = (before as? ReadState.Ready)?.value as? MyQualifications.Listed ?: return
        val row = listed.operativeId
        val start = working.value
        if (start.saving || !start.draft.hasChanges || start.preparing.isNotEmpty()) return
        working.value = start.copy(saving = true, problem = null)
        viewModelScope.launch {
            val names = start.draft.rows(listed.items).associate { it.id to it.name }
            /** What is left to say of [outcome]: "$1 has been taken off on another device…" for what could not be saved. */
            fun takenOff(outcome: QualificationOutcome.SavedExcept) =
                context.getString(R.string.qualifications_edit_taken_off, outcome.ids.map { names[it] ?: it }.sorted().joinToString(", "))
            var problem: String? = null
            var skipped: String? = null
            val changes = start.draft.changes
            if (!changes.isEmpty) {
                val outcome = answered(editor.save(session, row, changes, listed.newRowFor))
                problem = words(outcome)?.let { context.getString(R.string.qualifications_edit_failed, it) }
                if (outcome is QualificationOutcome.SavedExcept) skipped = takenOff(outcome)
                if (problem == null) {
                    // The page keeps showing the presses until the saved row arrives, so nothing flashes back.
                    withTimeoutOrNull(SHOW_SAVED_WAIT_MS) { stored.first { it != before } }
                    working.update { it.copy(draft = it.draft.saved()) }
                }
            }
            if (problem == null) for ((id, source) in start.draft.pending) {
                val outcome = answered(editor.uploadCertificate(session, row, id, source))
                val failed = words(outcome)
                if (outcome is QualificationOutcome.SavedExcept) skipped = takenOff(outcome)
                if (failed == null) {
                    working.update { it.copy(draft = it.draft.uploaded(id)) }
                    source.file.delete()
                } else problem = context.getString(R.string.qualifications_edit_upload_failed, failed)
            }
            val left = listOfNotNull(problem, skipped).joinToString("\n").ifEmpty { null }
            Feedback.saved(left == null)
            working.update { it.copy(saving = false, problem = left, refusals = if (left == null) it.refusals else it.refusals + 1) }
            if (left == null) mutableSaved.update { it + 1 }
        }
    }

    /** [outcome], or, when the server is slow, what it ends as: until then the page says it is waiting and stays shut. */
    private suspend fun answered(outcome: QualificationOutcome): QualificationOutcome {
        if (outcome !is QualificationOutcome.Waiting) return outcome
        working.update { it.copy(waiting = true) }
        return try {
            outcome.answer.outcome()
        } finally {
            working.update { it.copy(waiting = false) }
        }
    }

    private fun words(outcome: QualificationOutcome): String? = when (outcome) {
        QualificationOutcome.Saved, is QualificationOutcome.SavedExcept, is QualificationOutcome.Waiting -> null
        is QualificationOutcome.Offline -> outcome.message
        is QualificationOutcome.Refused -> outcome.message
        QualificationOutcome.RulesUnavailable -> context.getString(R.string.engine_failed)
        is QualificationOutcome.Failed -> outcome.message ?: context.getString(R.string.qualifications_edit_try_again)
    }

    // MARK: - The picker

    /** The picker's "Add" (iOS `showingAddOrganisationType`): the library's own form. A new entry is listed, not picked. */
    internal val entry = libraryEntryController(viewModelScope, editor, context, session = { session }, library = { library.value })

    /** Said over the app when it comes once this page has closed ([SaysWhatFailed]). */
    override val failed: Flow<LateReason?>
        get() = combine(working, entry.notSaved) { now, late -> now.problem?.let { LateReason.Words(it) } ?: late?.let { LateReason.Words(it.message, it.name) } }

    override fun failedTold() {
        working.update { it.copy(problem = null) }
        entry.dismissNotSaved()
    }

    fun openPicker() {
        held.value = ((stored.value as? ReadState.Ready)?.value as? MyQualifications.Listed)
            ?.let { working.value.draft.rows(it.items).map { row -> row.id }.toSet() }.orEmpty()
        search.value = "" to null
    }

    fun search(text: String) = search.update { text to it.second }

    fun choose(section: String) = search.update { it.first to section }

    fun toggle(id: String) {
        val record = (everything.value as? ReadState.Ready)?.value?.rows?.firstOrNull { it.id == id } ?: return
        letGo(id)
        change { it.toggle(record) }
    }

    private val redraw = PhoneLogoRedraw(::pickFolder, shrinkPng = false)

    private fun pickFolder(): File = File(context.cacheDir, "qualification-certificates").apply { mkdirs() }

    override fun onCleared() {
        // Not saved: the copies go. A save still running owns its files (the sweep takes what it leaves).
        val now = working.value
        if (!now.saving) now.draft.pending.values.forEach { it.file.delete() }
    }

    internal companion object {
        /** How long a leftover picked copy is kept (housekeeping for the app's cache, not a rule). */
        private const val PICK_COPY_MAX_AGE_MS = 24L * 60 * 60 * 1000
        private const val SHOW_SAVED_WAIT_MS = 3_000L
        private val dayFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.UK)

        fun dayText(key: String): String = runCatching { LocalDate.parse(key).format(dayFormat) }.getOrDefault(key)
    }
}
