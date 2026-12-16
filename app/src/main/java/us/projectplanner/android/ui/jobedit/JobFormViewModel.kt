package us.projectplanner.android.ui.jobedit

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import us.projectplanner.android.data.FormManager
import us.projectplanner.android.data.JobEditor
import us.projectplanner.android.data.JobFormContext
import us.projectplanner.android.data.JobFormData
import us.projectplanner.android.data.JobFormInput
import us.projectplanner.android.data.JobFormState
import us.projectplanner.android.data.JobSaveOutcome
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.WorkCatalogueData
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.rulebook.JobManagerCandidate
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.calendarDaysBetween
import us.projectplanner.android.rulebook.postcodeInputValue
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.session.SessionDataViewModel
import javax.inject.Inject

/** One client in the Client menu (a `parseClientDocument` row's id and name). */
data class ClientOption(val id: String, val name: String)

/** One row of the managers pick sheet: [key] is what a tick holds (the candidate's id, else the stored id). */
data class ManagerPickRow(val key: String, val name: String, val email: String, val note: String?)

/** Why a save did not go through, worded by the screen. */
sealed interface JobFormError {
    data object NoClient : JobFormError
    data class Message(val text: String) : JobFormError
    data object EndBeforeStart : JobFormError
    data object RulesUnavailable : JobFormError
    data class Failed(val message: String?) : JobFormError
}

/** What the job form shows. Display only: every decision is the rulebook's ([JobFormData], [JobEditor]). */
sealed interface JobFormUi {
    data object Loading : JobFormUi
    data object RulesUnavailable : JobFormUi
    data object NotFound : JobFormUi
    data object NotAllowed : JobFormUi
    data class Ready(
        val creating: Boolean,
        val smallWorks: Boolean,
        val input: JobFormInput,
        val clients: List<ClientOption>,
        /** The chosen client's name; the stored name when an edit keeps a client no longer listed. */
        val clientName: String?,
        val jobTypes: List<String>,
        /** `canChangeJobManagers`: the editor, else the read-only list with the iPhone's note. */
        val canChangeManagers: Boolean,
        val pickRows: List<ManagerPickRow>,
        /** No `jobManagerCandidates` row at all: the pick sheet shows [noCandidatesMessage]. */
        val hasNoCandidates: Boolean,
        val noCandidatesMessage: String,
        /** Create: how many of the iPhone's 7 required fields are filled (form presentation, proposal P222). */
        val requiredFilled: Int,
        /** `calendarDaysBetween(start, end)`; null while it is asked. */
        val durationDays: Int?,
        /** The opened job had a map pin, or the form holds one (the Edit "Map pin" card). */
        val pin: Pair<Double, Double>?,
        val canSave: Boolean,
        val busy: Boolean,
        /** `OFFLINE_ONLINE_ONLY_MESSAGE` while offline (the save is online only until P225); null online. */
        val offlineMessage: String?,
        val error: JobFormError?,
    ) : JobFormUi {
        val requiredTotal: Int get() = REQUIRED_TOTAL
    }

    companion object {
        /** iOS `requiredFieldTotal`. */
        const val REQUIRED_TOTAL = 7
    }
}

/**
 * Create project, Create small works and Edit job (iOS `CreateProjectView`, `CreateSmallWorksView`, `EditProjectView`
 * with `ProjectAssignedManagersEditor`). The form holds what the person typed; the rulebook decides who may open and
 * save it, the managers offered, the postcode as typed and saved, the duration and the write ([JobEditor]).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class JobFormViewModel @Inject constructor(private val editor: JobEditor) : ViewModel() {
    private var engine: RulebookEngine? = null
    private var session: Session? = null
    private val state = MutableStateFlow<JobFormState>(JobFormState.Loading)
    private val input = MutableStateFlow<JobFormInput?>(null)
    private var baseline: JobFormInput? = null

    /** The context as the form opened: its job is what a save diffs against ([JobFormContext.refreshedFrom]). */
    private var opened: JobFormContext? = null
    private var backup: JobFormInput? = null
    private val busy = MutableStateFlow(false)
    private val error = MutableStateFlow<JobFormError?>(null)
    private val _closed = MutableStateFlow(false)

    /** True once a save went through: the screen closes. */
    val closed: StateFlow<Boolean> = _closed.asStateFlow()

    private val duration: StateFlow<Int?> = input.filterNotNull()
        .map { it.startDayKey to it.endDayKey }
        .distinctUntilChanged()
        .mapLatest { (start, end) -> engine?.calendarDaysBetween(start, end) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val creating = MutableStateFlow(true)

    private val offline: StateFlow<String?> = creating
        .flatMapLatest { create -> editor.online.mapLatest { (editor.gate(create) as? ActionGate.Disabled)?.message } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val ui: StateFlow<JobFormUi> = combine(
        listOf(state, input, duration, offline, busy, error),
    ) { it.toList() }
        .map { values ->
            @Suppress("UNCHECKED_CAST")
            present(
                values[0] as JobFormState, values[1] as JobFormInput?, values[2] as Int?, values[3] as String?,
                values[4] as Boolean, values[5] as JobFormError?, baseline,
            )
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), JobFormUi.Loading)

    fun open(session: Session, shared: SessionDataViewModel, jobId: String?, kind: String) {
        if (this.session != null) return
        this.session = session
        engine = shared.engine
        creating.value = jobId == null
        val org = shared.organization(session)
        val catalogue = WorkCatalogueData(shared.engine, org, shared.listener, session, viewModelScope)
        val data = JobFormData(shared.engine, org, catalogue, session, kind, jobId, viewModelScope)
        viewModelScope.launch {
            data.state.collect { next ->
                if (next is JobFormState.Ready && input.value == null) {
                    val start = initialInput(shared.engine, next.context) ?: run { state.value = JobFormState.RulesUnavailable; return@collect }
                    opened = next.context
                    baseline = start
                    input.value = start
                }
                // A newer copy of the job (changed on another device) refreshes only the permissions and lookups: the
                // form and its save stay on the job as opened.
                val shown = opened?.let { first -> (next as? JobFormState.Ready)?.let { JobFormState.Ready(first.refreshedFrom(it.context)) } } ?: next
                // After a save the job may leave this person's list: the screen is closing, so a late "not found" is not shown.
                if (!(_closed.value && shown !is JobFormState.Ready)) state.value = shown
            }
        }
    }

    fun edit(change: (JobFormInput) -> JobFormInput) {
        input.update { it?.let(change) }
        error.value = null
    }

    /** iOS `UKPostcodeText.inputValue`: the rulebook's `postcodeInputValue` of what was typed. */
    fun postcode(text: String) {
        edit { it.copy(postcode = text) }
        val engine = engine ?: return
        viewModelScope.launch {
            val shown = engine.postcodeInputValue(text) ?: return@launch
            input.update { current -> if (current != null && current.postcode == text) current.copy(postcode = shown) else current }
        }
    }

    /** Edit's Address / Map pin switch (iOS `applyMutualExclusion`). */
    fun locationMode(pin: Boolean) {
        val current = input.value ?: return
        if (current.usesPin == pin) return
        val (next, kept) = switchLocation(current, pin, backup)
        backup = kept
        edit { next }
    }

    /** Done on the managers pick sheet (iOS `applyingPicks`). */
    fun applyPicks(ticked: Set<String>) {
        val ready = state.value as? JobFormState.Ready ?: return
        edit { it.copy(managers = applyingPicks(it.managers, ready.context.candidates, ticked)) }
    }

    fun removeManager(manager: FormManager) = edit { it.copy(managers = it.managers.filterNot { m -> m.id == manager.id }) }

    fun save() {
        val session = session ?: return
        val ready = state.value as? JobFormState.Ready ?: return
        val form = input.value ?: return
        if (busy.value) return
        busy.value = true
        error.value = null
        viewModelScope.launch {
            val outcome = editor.save(session, ready.context, form)
            busy.value = false
            when (outcome) {
                // Firestore holds a queued save and sends it when it can; the job's page shows it at once (as iOS closes).
                JobSaveOutcome.Saved, JobSaveOutcome.NothingChanged, is JobSaveOutcome.PendingSync -> _closed.value = true
                JobSaveOutcome.NoClient -> error.value = JobFormError.NoClient
                is JobSaveOutcome.ManagerRequired -> error.value = JobFormError.Message(outcome.message)
                JobSaveOutcome.EndBeforeStart -> error.value = JobFormError.EndBeforeStart
                is JobSaveOutcome.Offline -> error.value = JobFormError.Message(outcome.message)
                JobSaveOutcome.RulesUnavailable -> error.value = JobFormError.RulesUnavailable
                is JobSaveOutcome.Refused -> error.value = JobFormError.Message(outcome.message)
                is JobSaveOutcome.Failed -> error.value = JobFormError.Failed(outcome.message)
            }
        }
    }

    companion object {
        private fun number(job: JsonObject, name: String): Double? = (job[name] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull

        /**
         * The form as it opens. A new job: today to the iPhone's default end (`addCalendarDayKeys` +30 for a project,
         * +7 for small works), and on small works the first client chosen (iOS `CreateSmallWorksView.onAppear`). An
         * edit: the job's stored values, the postcode as `formatPostcodeForDisplay` shows it.
         */
        internal suspend fun initialInput(engine: RulebookEngine, context: JobFormContext): JobFormInput? {
            val job = context.job
            if (job == null) {
                val end = JobEditor.defaultEnd(engine, context.today, context.collection) ?: return null
                return JobFormInput(
                    startDayKey = context.today,
                    endDayKey = end,
                    clientId = if (context.collection == "smallWorks") context.clients.firstOrNull()?.text("id") else null,
                )
            }
            val usesPin = (job["usesMapPinForLocation"] as? JsonPrimitive)?.content == "true"
            return JobFormInput(
                jobNumber = job.text("jobNumber").orEmpty(),
                siteName = job.text("siteName").orEmpty(),
                addressLine1 = job.text("addressLine1").orEmpty(),
                addressLine2 = job.text("addressLine2").orEmpty(),
                townCity = job.text("townCity").orEmpty(),
                postcode = context.openedPostcode,
                usesPin = usesPin,
                latitude = number(job, "latitude"),
                longitude = number(job, "longitude"),
                startDayKey = job.text("startDayKey").orEmpty(),
                endDayKey = job.text("endDayKey").orEmpty(),
                clientId = (job["client"] as? JsonObject)?.text("id"),
                jobType = context.openedType,
                description = job.text("description").orEmpty(),
                managers = context.assigned,
            )
        }

        /**
         * iOS `requiredFilledCount` (form presentation until web has a job form check, proposal P222): reference, site
         * name, the three address fields (all three when a pin is set), client and at least one manager.
         */
        internal fun requiredFilled(input: JobFormInput): Int {
            var n = 0
            if (input.jobNumber.isNotBlank()) n++
            if (input.siteName.isNotBlank()) n++
            if (input.latitude != null && input.longitude != null) {
                n += 3
            } else {
                if (input.addressLine1.isNotBlank()) n++
                if (input.townCity.isNotBlank()) n++
                if (input.postcode.isNotBlank()) n++
            }
            if (input.clientId != null) n++
            if (input.managers.isNotEmpty()) n++
            return n
        }

        /** iOS `EditProjectView.isFormValid`. */
        internal fun editValid(input: JobFormInput): Boolean {
            if (input.jobNumber.isEmpty() || input.siteName.isEmpty() || input.clientId == null) return false
            if (input.usesPin) return input.latitude != null && input.longitude != null
            return input.addressLine1.isNotEmpty() && input.townCity.isNotEmpty() && input.postcode.isNotEmpty()
        }

        /**
         * iOS `applyMutualExclusion`: to Address clears the pin and, when no pin was set, brings back the address the
         * person had; to Map pin keeps the typed address aside and clears it. Returns the form and the address kept.
         */
        internal fun switchLocation(current: JobFormInput, pin: Boolean, backup: JobFormInput?): Pair<JobFormInput, JobFormInput?> {
            return if (!pin) {
                val hadPin = current.latitude != null && current.longitude != null
                val cleared = current.copy(usesPin = false, latitude = null, longitude = null)
                val restored = if (!hadPin && backup != null) {
                    cleared.copy(addressLine1 = backup.addressLine1, addressLine2 = backup.addressLine2, townCity = backup.townCity, postcode = backup.postcode)
                } else cleared
                restored to backup
            } else {
                current.copy(usesPin = true, addressLine1 = "", addressLine2 = "", townCity = "", postcode = "") to current
            }
        }

        /** The key a tick holds for a manager on the form. */
        internal fun key(manager: FormManager) = manager.candidateId ?: manager.id

        /** iOS `pickerRows`: the managers on the form first, then the candidates not on it. Each person once. */
        internal fun pickerRows(selected: List<FormManager>, candidates: List<JobManagerCandidate>): List<ManagerPickRow> {
            val rows = selected.map { ManagerPickRow(key(it), it.name, it.email, it.note) } +
                candidates.map { ManagerPickRow(it.id, it.name, it.email, null) }
            return rows.distinctBy { it.key }
        }

        /** iOS `applyingPicks`: the kept ones in place, then the newly ticked candidates in list order. */
        internal fun applyingPicks(selected: List<FormManager>, candidates: List<JobManagerCandidate>, ticked: Set<String>): List<FormManager> {
            val kept = selected.filter { key(it) in ticked }
            val keptKeys = kept.map(::key).toSet()
            val added = candidates.filter { it.id in ticked && it.id !in keptKeys }
                .distinctBy { it.id }
                .map { FormManager(id = it.id, candidateId = it.id, name = it.name, email = it.email, note = null) }
            return kept + added
        }

        internal fun present(
            state: JobFormState,
            input: JobFormInput?,
            durationDays: Int?,
            offlineMessage: String?,
            busy: Boolean,
            error: JobFormError?,
            baseline: JobFormInput?,
        ): JobFormUi = when (state) {
            JobFormState.Loading -> JobFormUi.Loading
            JobFormState.RulesUnavailable -> JobFormUi.RulesUnavailable
            JobFormState.NotFound -> JobFormUi.NotFound
            JobFormState.NotAllowed -> JobFormUi.NotAllowed
            is JobFormState.Ready -> if (input == null) JobFormUi.Loading else {
                val context = state.context
                val creating = context.job == null
                val clients = context.clients.mapNotNull { row -> row.text("id")?.let { ClientOption(it, row.text("name").orEmpty()) } }
                val storedClient = context.job?.get("client") as? JsonObject
                val clientName = clients.firstOrNull { it.id == input.clientId }?.name
                    ?: storedClient?.takeIf { input.clientId != null && it.text("id") == input.clientId }?.text("name")
                val filled = requiredFilled(input)
                val valid = if (creating) {
                    filled == JobFormUi.REQUIRED_TOTAL && (durationDays ?: -1) >= 0
                } else {
                    editValid(input) && input != baseline
                }
                JobFormUi.Ready(
                    creating = creating,
                    smallWorks = context.collection == "smallWorks",
                    input = input,
                    clients = clients,
                    clientName = clientName,
                    jobTypes = context.jobTypes,
                    canChangeManagers = context.canChangeManagers,
                    pickRows = pickerRows(input.managers, context.candidates),
                    hasNoCandidates = context.candidates.isEmpty(),
                    noCandidatesMessage = context.noCandidatesMessage,
                    requiredFilled = filled,
                    durationDays = durationDays,
                    pin = input.latitude?.let { lat -> input.longitude?.let { lng -> lat to lng } },
                    canSave = valid && !busy && offlineMessage == null,
                    busy = busy,
                    offlineMessage = offlineMessage,
                    error = error,
                )
            }
        }
    }
}
