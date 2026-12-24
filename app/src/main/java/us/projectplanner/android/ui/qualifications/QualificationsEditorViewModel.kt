package us.projectplanner.android.ui.qualifications

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import us.projectplanner.android.R
import us.projectplanner.android.data.DailyOverviewInput
import us.projectplanner.android.data.MyQualifications
import us.projectplanner.android.data.MyQualificationsData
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
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.uploadAllowedHint
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.files.copyPicked
import us.projectplanner.android.ui.files.pickedFacts
import us.projectplanner.android.ui.pay.claims.LocationStrip
import us.projectplanner.android.ui.pay.claims.stripPhotoLocation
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
    /** The company has no library entries at all, so there is nothing to add. */
    val libraryEmpty: Boolean = false,
    /** `uploadAllowedHint` for a certificate. */
    val hint: String? = null,
    val gate: ActionGate = ActionGate.Enabled,
    /** The red line above the list: what the last Save or picked file came to. */
    val problem: String? = null,
) {
    /** iOS `canEditAssignments`: not while it saves, and only when the rulebook lets a change be made now. */
    val canEdit: Boolean get() = !saving && gate == ActionGate.Enabled
    val canSave: Boolean get() = canEdit && hasChanges
}

sealed interface QualificationsFormUi {
    data object NotLinked : QualificationsFormUi
    data class Listed(val form: QualificationsForm) : QualificationsFormUi
}

/** The picker: the library less what the person already has, and what was picked this time. */
data class QualificationPickerUi(val library: PageState<LibraryUi>, val picked: Set<String>, val query: String)

/**
 * One person's qualifications and the changes to them (iOS `OperativeQualificationsEditorView`): My Qualifications, or,
 * from Edit user, someone else's. What the person pressed is a [QualificationsDraft] over the live row; [QualificationsEditor]
 * saves it. A certificate is copied into the app's cache, checked, and has its location taken out before it is offered.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class QualificationsEditorViewModel @Inject constructor(
    private val editor: QualificationsEditor,
    @ApplicationContext private val context: Context,
) : ViewModel() {
    private val mine = MutableStateFlow<MyQualificationsData?>(null)
    private val library = MutableStateFlow<QualificationLibraryData?>(null)
    private var engine: RulebookEngine? = null
    private var session: Session? = null

    private val stored: StateFlow<ReadState<MyQualifications>> = mine.flatMapLatest { it?.state ?: flowOf(ReadState.Loading) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ReadState.Loading)

    private data class Working(
        val draft: QualificationsDraft = QualificationsDraft(),
        val saving: Boolean = false,
        val problem: String? = null,
        val hint: String? = null,
        val gate: ActionGate = ActionGate.Enabled,
    )

    private val working = MutableStateFlow(Working())
    private val search = MutableStateFlow("" to null as String?)

    /** Set once a save is all done: the page from Edit user closes (iOS). */
    private val mutableSaved = MutableStateFlow(0)
    val saved: StateFlow<Int> = mutableSaved.asStateFlow()

    private val everything = library.filterNotNull().flatMapLatest { it.state("", null) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ReadState.Loading)

    val ui: StateFlow<PageState<QualificationsFormUi>> = combine(stored, working, everything) { state, now, templates ->
        when (state) {
            ReadState.Loading -> PageState.Loading
            ReadState.RulesUnavailable -> PageState.RulesUnavailable
            is ReadState.Ready -> PageState.Ready(
                when (val value = state.value) {
                    MyQualifications.NotLinked -> QualificationsFormUi.NotLinked
                    is MyQualifications.Listed -> QualificationsFormUi.Listed(
                        QualificationsForm(
                            now.draft.rows(value.items), now.draft.hasChanges, now.saving,
                            libraryEmpty = (templates as? ReadState.Ready)?.let { it.value.total == 0 && it.failedSources == 0 && !it.fromCache } == true,
                            hint = now.hint, gate = now.gate, problem = now.problem,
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

    val picker: StateFlow<QualificationPickerUi> = combine(shown, working, search) { state, now, (query, _) ->
        QualificationPickerUi(libraryPage(state, query), now.draft.changes.added.map { it.id }.toSet(), query)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), QualificationPickerUi(PageState.Loading, emptySet(), ""))

    /** [personId] null: the signed-in person. */
    fun open(session: Session, shared: SessionDataViewModel, personId: String? = null) {
        if (mine.value != null) return
        this.session = session
        engine = shared.engine
        mine.value = MyQualificationsData(shared.engine, shared.organization(session), session, personId ?: session.uid)
        library.value = QualificationLibraryData(shared.engine, shared.listener, session, viewModelScope)
        viewModelScope.launch {
            val hint = shared.engine.uploadAllowedHint(QUALIFICATION_CERTIFICATE_UPLOAD_KIND)
            working.update { it.copy(hint = hint) }
        }
        viewModelScope.launch { editor.online.collect { val gate = editor.gate(QUALIFICATIONS_SAVE_ACTION); working.update { it.copy(gate = gate) } } }
        viewModelScope.launch(Dispatchers.IO) {
            // Copies a crash or a killed process left behind.
            val cutoff = System.currentTimeMillis() - PICK_COPY_MAX_AGE_MS
            pickFolder().listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.delete() }
        }
    }

    // MARK: - The form

    private fun change(edit: (QualificationsDraft) -> QualificationsDraft) {
        var dropped = emptyList<UploadSource>()
        working.update { now ->
            if (now.saving) return
            val next = edit(now.draft)
            dropped = now.draft.pending.values - next.pending.values.toSet()
            now.copy(draft = next, problem = null)
        }
        dropped.forEach { it.file.delete() }
    }

    private fun storedRow(id: String) = ((stored.value as? ReadState.Ready)?.value as? MyQualifications.Listed)?.items?.firstOrNull { it.row.text("id") == id }

    fun remove(id: String) = change { it.remove(id) }

    /** Expiry date "Yes": today on the organisation's calendar (`dayKeyInOrganizationZone`), as iOS. */
    fun setExpires(id: String, on: Boolean) {
        if (!on) return setExpiryDay(id, null)
        viewModelScope.launch {
            val zone = session?.timeZone ?: return@launch
            val today = engine?.dayKeyInOrganizationZone(DailyOverviewInput.iso(System.currentTimeMillis()), zone)
            if (today == null) working.update { it.copy(problem = context.getString(R.string.engine_failed)) } else setExpiryDay(id, today)
        }
    }

    fun setExpiryDay(id: String, day: String?) = change { it.setExpiry(id, day, storedRow(id)?.expiryDayKey) }

    fun removeCertificate(id: String) = change { it.removeCertificate(id, stored = !storedRow(id)?.row?.text("certificateUrl").isNullOrBlank()) }

    fun cancel() = change { QualificationsDraft() }

    /** A file picked for [id]: checked with `uploadAllowed`, copied, its location taken out, then offered with Save. */
    fun attach(id: String, uri: Uri) {
        viewModelScope.launch {
            val facts = pickedFacts(context, uri)
            val name = facts?.name.orEmpty()
            facts?.size?.let { size -> editor.checkBeforeCopy(name, facts.type, size) }?.let { return@launch refuse(it) }
            val copy = copyPicked(context, uri, ::pickFolder, "certificate", name) ?: File(pickFolder(), "certificate-unread")
            val source = UploadSource(copy, name, facts?.type, photo = false)
            val checked = editor.check(source)
            if (checked !is UploadCheckResult.Allowed) {
                copy.delete()
                return@launch refuse(checked)
            }
            if (withContext(Dispatchers.IO) { stripPhotoLocation(copy, checked.contentType) } == LocationStrip.Failed) {
                copy.delete()
                working.update { it.copy(problem = context.getString(R.string.qualifications_edit_location)) }
                return@launch
            }
            change { it.attach(id, source) }
        }
    }

    private fun refuse(result: UploadCheckResult) {
        val words = (result as? UploadCheckResult.Refused)?.message ?: context.getString(R.string.engine_failed)
        working.update { it.copy(problem = words) }
    }

    /** Save, in iOS's order: the list and dates, then each certificate. A file that fails stays for the next Save. */
    fun save() {
        val session = session ?: return
        val before = stored.value
        val row = ((before as? ReadState.Ready)?.value as? MyQualifications.Listed)?.operativeId ?: return
        val start = working.value
        if (start.saving || !start.draft.hasChanges) return
        working.value = start.copy(saving = true, problem = null)
        viewModelScope.launch {
            var problem: String? = null
            val changes = start.draft.changes
            if (!changes.isEmpty) {
                val outcome = editor.save(session, row, changes)
                problem = words(outcome)?.let { context.getString(R.string.qualifications_edit_failed, it) }
                if (problem == null) {
                    // The page keeps showing the presses until the saved row arrives, so nothing flashes back.
                    withTimeoutOrNull(SHOW_SAVED_WAIT_MS) { stored.first { it != before } }
                    working.update { it.copy(draft = it.draft.saved()) }
                }
            }
            if (problem == null) for ((id, source) in start.draft.pending) {
                val failed = words(editor.uploadCertificate(session, row, id, source))
                if (failed == null) {
                    working.update { it.copy(draft = it.draft.uploaded(id)) }
                    source.file.delete()
                } else problem = context.getString(R.string.qualifications_edit_upload_failed, failed)
            }
            Feedback.saved(problem == null)
            working.update { it.copy(saving = false, problem = problem) }
            if (problem == null) mutableSaved.update { it + 1 }
        }
    }

    private fun words(outcome: QualificationOutcome): String? = when (outcome) {
        QualificationOutcome.Saved -> null
        is QualificationOutcome.Offline -> outcome.message
        is QualificationOutcome.Refused -> outcome.message
        QualificationOutcome.RulesUnavailable -> context.getString(R.string.engine_failed)
        is QualificationOutcome.Failed -> outcome.message ?: context.getString(R.string.qualifications_edit_try_again)
    }

    // MARK: - The picker

    fun openPicker() {
        held.value = ((stored.value as? ReadState.Ready)?.value as? MyQualifications.Listed)
            ?.let { working.value.draft.rows(it.items).map { row -> row.id }.toSet() }.orEmpty()
        search.value = "" to null
    }

    fun search(text: String) = search.update { text to it.second }

    fun choose(section: String) = search.update { it.first to section }

    fun toggle(id: String) {
        val record = (everything.value as? ReadState.Ready)?.value?.rows?.firstOrNull { it.id == id } ?: return
        change { it.toggle(record) }
    }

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
