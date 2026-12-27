package us.projectplanner.android.ui.jobedit

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import us.projectplanner.android.R
import us.projectplanner.android.data.ClientEditing
import us.projectplanner.android.data.FormManager
import us.projectplanner.android.data.JobEditor
import us.projectplanner.android.data.JobFormContext
import us.projectplanner.android.data.JobFormData
import us.projectplanner.android.data.JobFormInput
import us.projectplanner.android.data.JobFormState
import us.projectplanner.android.data.JobSaveOutcome
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.NotRead
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.WorkCatalogueData
import us.projectplanner.android.data.officePlace
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.startedAgain
import us.projectplanner.android.rulebook.JobFormProgress
import us.projectplanner.android.rulebook.JobManagerCandidate
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.calendarDaysBetween
import us.projectplanner.android.rulebook.jobDurationText
import us.projectplanner.android.rulebook.jobFormDefaultEndDay
import us.projectplanner.android.rulebook.MapPoint
import us.projectplanner.android.rulebook.postcodeInputValue
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.ui.clients.ClientEditorController
import us.projectplanner.android.ui.clients.signedInSubject
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.feedback.FeedbackOutcomes
import us.projectplanner.android.ui.feedback.job
import us.projectplanner.android.ui.files.FilledFor
import us.projectplanner.android.ui.files.asFilled
import us.projectplanner.android.ui.files.readFilled
import us.projectplanner.android.ui.nav.SaysWhatFailed
import us.projectplanner.android.ui.session.SessionDataViewModel
import javax.inject.Inject

/** One client in the Client menu (a `parseClientDocument` row's id and name). */
data class ClientOption(val id: String, val name: String)

/** One row of the managers pick sheet: [key] is what a tick holds (the candidate's id, else the stored id). */
data class ManagerPickRow(val key: String, val name: String, val email: String, val note: String?)

/** Why a save did not go through, worded by the screen. */
sealed interface JobFormError {
    /** The rulebook's words (the form check's `firstError`, the online-only message, a refusal). */
    data class Message(val text: String) : JobFormError
    data object RulesUnavailable : JobFormError
    data class Failed(val message: String?) : JobFormError
}

/** Why the last save was refused, until something is changed or saved again, and how many were: the same reason twice is two. */
internal data class JobFormRefusals(val error: JobFormError? = null, val count: Int = 0) {
    fun cleared() = copy(error = null)

    fun after(outcome: JobSaveOutcome): JobFormRefusals = when (outcome) {
        // Firestore holds a queued save and sends it when it can; the job's page shows it at once (as iOS closes).
        JobSaveOutcome.Saved, JobSaveOutcome.NothingChanged, is JobSaveOutcome.PendingSync -> this // [JobFormSaving] closed the form
        is JobSaveOutcome.Incomplete -> refused(JobFormError.Message(outcome.message))
        is JobSaveOutcome.Offline -> refused(JobFormError.Message(outcome.message))
        JobSaveOutcome.RulesUnavailable -> refused(JobFormError.RulesUnavailable)
        is JobSaveOutcome.Refused -> refused(JobFormError.Message(outcome.message))
        is JobSaveOutcome.Failed -> refused(JobFormError.Failed(outcome.message))
    }

    private fun refused(error: JobFormError) = JobFormRefusals(error, count + 1)
}

/** `jobFormRequiredProgress` of the form as it stands: still asked, no answer, or the answer. */
sealed interface RequiredCheck {
    data object Asking : RequiredCheck
    data object NoAnswer : RequiredCheck
    data class Answer(val progress: JobFormProgress) : RequiredCheck
}

/** What the job form shows. Display only: every decision is the rulebook's ([JobFormData], [JobEditor]). */
sealed interface JobFormUi {
    data object Loading : JobFormUi
    data object RulesUnavailable : JobFormUi
    data object NotFound : JobFormUi
    /** It could not be read, so nobody can say that it is not there. */
    data class Unread(val why: NotRead) : JobFormUi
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
        /** [hasNoCandidates] because the people were not read: the pick sheet says so instead. */
        val candidatesUnread: NotRead? = null,
        /** The menu's list was not read: it says so above what it does have. */
        val clientsUnread: NotRead? = null,
        val jobTypesUnread: NotRead? = null,
        /** `jobFormRequiredProgress`: how many of [requiredTotal] required fields are filled (0 of 0 while asked). */
        val requiredFilled: Int,
        val requiredTotal: Int,
        /** `jobFormRequiredProgress`'s `firstError`: the one message while the form is not complete; null when it is. */
        val requiredMessage: String?,
        /** The form check had no answer: "Couldn't load the rules — try again", and Save stays greyed. */
        val rulesUnanswered: Boolean,
        /** Create: `calendarDaysBetween(start, end)`; null while it is asked. */
        val durationDays: Int?,
        /** Edit: `jobDurationText(start, end)` ("2 months, 3 days"); '' when there is nothing to show. */
        val durationText: String,
        /** The opened job had a map pin, or the form holds one (the Edit "Map pin" card). */
        val pin: Pair<Double, Double>?,
        val canSave: Boolean,
        val busy: Boolean,
        /** `OFFLINE_ONLINE_ONLY_MESSAGE` while offline (`OFFLINE_ACTIONS`: `works.create` / `works.edit` online only, P225); null online. */
        val offlineMessage: String?,
        val error: JobFormError?,
        /** How many saves were refused ([JobFormRefusals.count]): the page goes to [error] at each. */
        val refusals: Int = 0,
    ) : JobFormUi
}

/**
 * The form's Save: one at a time, and none once a save closed the form. A new job's id is made in the save, so a tap while
 * the page is still going would make a second job.
 */
internal class JobFormSaving {
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _closed = MutableStateFlow(false)

    /** True once a save went through. */
    val closed: StateFlow<Boolean> = _closed.asStateFlow()

    /** Runs [save]; null when it was not run. */
    suspend fun once(save: suspend () -> JobSaveOutcome): JobSaveOutcome? {
        if (_closed.value || !_busy.compareAndSet(expect = false, update = true)) return null
        try {
            val outcome = save()
            // Closed before Save works again, so no tap falls between the two.
            if (outcome == JobSaveOutcome.Saved || outcome == JobSaveOutcome.NothingChanged || outcome is JobSaveOutcome.PendingSync) _closed.value = true
            return outcome
        } finally {
            _busy.value = false
        }
    }
}

/**
 * Create project, Create small works and Edit job (iOS `CreateProjectView`, `CreateSmallWorksView`, `EditProjectView`
 * with `ProjectAssignedManagersEditor`). The form holds what the person typed; the rulebook decides who may open and
 * save it, the managers offered, the postcode as typed and saved, the duration and the write ([JobEditor]).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class JobFormViewModel @Inject constructor(private val editor: JobEditor, private val clients: ClientEditing) : ViewModel(), SaysWhatFailed {
    private var engine: RulebookEngine? = null

    /** Whose form it is, set by [open] (and by the tests, which open nothing). */
    internal var session: Session? = null
    private val state = MutableStateFlow<JobFormState>(JobFormState.Loading)
    private val input = MutableStateFlow<JobFormInput?>(null)
    private var baseline: JobFormInput? = null

    /** The context as the form opened: its job is what a save diffs against ([JobFormContext.refreshedFrom]). */
    private var opened: JobFormContext? = null
    private var backup: JobFormInput? = null

    /** What the page gave back ([reopen]), until the form opens. */
    private var kept: String? = null

    /** The client made over a form that is still on its way ([clientMade]): chosen on it once it is there. */
    private var madeClient: String? = null
    private val saving = JobFormSaving()
    private val refusals = MutableStateFlow(JobFormRefusals())
    private val _clientEditor = MutableStateFlow<ClientEditorController?>(null)

    /** "Create client…": New Client over the form, once the form is open. */
    val clientEditor: StateFlow<ClientEditorController?> = _clientEditor.asStateFlow()

    /** Said over the app when it comes once this form has closed ([SaysWhatFailed]), under the job's name as typed. */
    override val failed: Flow<LateReason?>
        get() = combine(refusals, _clientEditor.flatMapLatest { it?.failed ?: flowOf(null) }) { refused, client ->
            val job = input.value?.siteName
            when (val error = refused.error) {
                null -> client
                is JobFormError.Message -> LateReason.Words(error.text, job)
                JobFormError.RulesUnavailable -> LateReason.NoRules(job)
                is JobFormError.Failed -> {
                    val smallWorks = (state.value as? JobFormState.Ready)?.context?.collection == "smallWorks"
                    LateReason.Own(if (smallWorks) R.string.job_form_error_failed_small_works else R.string.job_form_error_failed_project, job, error.message.orEmpty())
                }
            }
        }

    override fun failedTold() {
        refusals.update { it.cleared() }
        _clientEditor.value?.failedTold()
    }

    /** True once a save went through: the screen closes. */
    val closed: StateFlow<Boolean> = saving.closed

    private val officeSource = MutableStateFlow<Flow<MapPoint?>>(flowOf(null))

    /** The office's pin (`parseCompanyDetails`), else the country's capital: where "Set pin on map" opens for a job without one. */
    val office: StateFlow<MapPoint?> = officeSource.flatMapLatest { it }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val duration: StateFlow<Int?> = input.filterNotNull()
        .map { it.startDayKey to it.endDayKey }
        .distinctUntilChanged()
        .mapLatest { (start, end) -> engine?.calendarDaysBetween(start, end) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val durationText: StateFlow<String> = input.filterNotNull()
        .map { it.startDayKey to it.endDayKey }
        .distinctUntilChanged()
        .mapLatest { (start, end) -> engine?.jobDurationText(start, end).orEmpty() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, "")

    /** Try again ([us.projectplanner.android.data.PlannedListener.retryAsks]), once the form is open. */
    private val retryAsks = MutableStateFlow<Flow<Unit>?>(null)

    /** `jobFormRequiredProgress` of the form as it stands, asked again on every change, and on a Try again while it had no answer. */
    private val required: StateFlow<RequiredCheck> = combine(state, input) { s, form -> (s as? JobFormState.Ready)?.context to form }
        .mapLatest<_, RequiredCheck> { (context, form) ->
            if (context == null || form == null) RequiredCheck.Asking
            else editor.progress(context, form)?.let { RequiredCheck.Answer(it) } ?: RequiredCheck.NoAnswer
        }
        .startedAgain(retryAsks.flatMapLatest { it ?: emptyFlow() }) { it == RequiredCheck.NoAnswer }
        .stateIn(viewModelScope, SharingStarted.Eagerly, RequiredCheck.Asking)

    private val creating = MutableStateFlow(true)

    private val offline: StateFlow<String?> = creating
        .flatMapLatest { create -> editor.online.mapLatest { (editor.gate(create) as? ActionGate.Disabled)?.message } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val ui: StateFlow<JobFormUi> = combine(
        listOf(state, input, duration, durationText, required, offline, saving.busy, refusals),
    ) { it.toList() }
        .map { values ->
            @Suppress("UNCHECKED_CAST")
            present(
                values[0] as JobFormState, values[1] as JobFormInput?, values[2] as Int?, values[3] as String,
                values[4] as RequiredCheck, values[5] as String?, values[6] as Boolean, values[7] as JobFormRefusals, baseline,
            )
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), JobFormUi.Loading)

    /** [pageOpen]: false once the form has closed; from then the organisation's lists are not read for it, but a save goes on to its end. */
    fun open(session: Session, shared: SessionDataViewModel, jobId: String?, kind: String, pageOpen: Flow<Boolean> = flowOf(true)) {
        if (this.session != null) return
        this.session = session
        engine = shared.engine
        creating.value = jobId == null
        officeSource.value = officePlace(shared.engine, shared.listener, session).map { it?.point }
        _clientEditor.value = ClientEditorController(
            clients, viewModelScope, session,
            user = { signedInSubject(shared.engine, shared.listener, session) },
            // iOS chooses the new client on a new job only (`CreateProjectView`, `CreateSmallWorksView`; not `EditProjectView`).
            onCreated = { id -> if (jobId == null) clientMade(id) },
            record = jobId,
        )
        val org = shared.organization(session)
        val catalogue = WorkCatalogueData(shared.engine, org, shared.listener, session, viewModelScope)
        val data = JobFormData(shared.engine, org, catalogue, session, kind, jobId, viewModelScope)
        readWhile(pageOpen, data.state, shared.engine, asked = org.asked)
    }

    /** Reads [states] for as long as [pageOpen] is true; a New client left open on a form that closed goes with it. */
    internal fun readWhile(pageOpen: Flow<Boolean>, states: Flow<JobFormState>, engine: RulebookEngine, asked: Flow<Unit>? = null) {
        retryAsks.value = asked
        viewModelScope.launch {
            pageOpen.collectLatest { open -> if (open) read(states, engine, asked) else _clientEditor.value?.cancel() }
        }
    }

    /** Fills the form from [states] and keeps its permissions and lookups up to date; ends only when it is stopped. */
    private suspend fun read(states: Flow<JobFormState>, engine: RulebookEngine, asked: Flow<Unit>?) {
        fun starts(next: JobFormState) = next is JobFormState.Ready && input.value == null
        // What the form opens with has no answer: Try again asks for it again, as for the rest of the page ([startedAgain]).
        val started = states.map { next -> next to if (next is JobFormState.Ready && starts(next)) initialInput(engine, next.context) else null }
            .startedAgain(asked) { (next, start) -> starts(next) && start == null }
        started.collect { (next, start) ->
            if (next is JobFormState.Ready && input.value == null) {
                if (start == null) { state.value = JobFormState.RulesUnavailable; return@collect }
                // Somebody else's, or another company's, is dropped.
                val before = readFilled<Filled>(kept)?.takeIf { it.of == session?.let(FilledFor::of) }
                kept = null
                opened = before?.openedOver(next.context) ?: next.context
                baseline = before?.baseline ?: start
                backup = before?.backup
                val form = before?.input ?: start
                input.value = madeClient?.let { form.copy(clientId = it) } ?: form
                madeClient = null
            }
            // A newer copy of the job (changed on another device) refreshes only the permissions and lookups: the
            // form and its save stay on the job as opened.
            val shown = opened?.let { first -> (next as? JobFormState.Ready)?.let { JobFormState.Ready(first.refreshedFrom(it.context)) } } ?: next
            // After a save the job may leave this person's list: the screen is closing, so a late "not found" is not shown.
            if (!(saving.closed.value && shown !is JobFormState.Ready)) state.value = shown
        }
    }

    /**
     * The form as the page keeps it for when Android closes the app behind another one, an edit with the job it was opened on:
     * what somebody else changed meanwhile is dealt with as in a form left open ([JobFormContext.refreshedFrom]).
     */
    @Serializable
    private data class Filled(
        val of: FilledFor, val input: JobFormInput, val baseline: JobFormInput?, val backup: JobFormInput?,
        val job: JsonObject?, val assigned: List<FormManager>, val openedType: String, val openedPostcode: String,
    ) {
        fun openedOver(now: JobFormContext) = now.copy(job = job, assigned = assigned, openedType = openedType, openedPostcode = openedPostcode)
    }

    /** What the page keeps; null for a form nobody has changed, while it is being saved and once it is. */
    fun filled(): String? {
        val form = input.value ?: return keptWithClient()
        if (saving.busy.value || saving.closed.value || form == baseline) return null
        val of = FilledFor.of(session ?: return null)
        val first = opened ?: return null
        return Filled(of, form, baseline, backup, first.job, first.assigned, first.openedType, first.openedPostcode).asFilled()
    }

    /** [kept] with [madeClient] on it, for an app closed a second time before the form is there. */
    private fun keptWithClient(): String? {
        val client = madeClient ?: return kept
        return readFilled<Filled>(kept)?.let { it.copy(input = it.input.copy(clientId = client)).asFilled() } ?: kept
    }

    /** [filled] back. A form that is open stays: the phone was only turned. */
    fun reopen(filled: String) {
        if (input.value == null) kept = filled
    }

    /**
     * "Client Created" over a new job's form: the client is chosen on it. New client can be back before the form is, when Android
     * closed the app over both; it is then chosen as soon as the form is there.
     */
    internal fun clientMade(id: String) {
        if (input.value == null) madeClient = id else edit { it.copy(clientId = id) }
    }

    /** Nothing while it is being saved: the page closes with what was on it when Save was pressed, and this would be lost. */
    fun edit(change: (JobFormInput) -> JobFormInput) {
        if (saving.busy.value) return
        input.update { it?.let(change) }
        refusals.update { it.cleared() }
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
        if (current.usesPin == pin || saving.busy.value) return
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
        viewModelScope.launch {
            val outcome = saving.once { refusals.update { it.cleared() }; editor.save(session, ready.context, form) } ?: return@launch
            Feedback.saved(FeedbackOutcomes.job(outcome))
            refusals.update { it.after(outcome) }
        }
    }

    companion object {
        private fun number(job: JsonObject, name: String): Double? = (job[name] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull

        /**
         * The form as it opens. A new job: the organisation's today to `jobFormDefaultEndDay` (30 days on for a
         * project, 7 for small works), and on small works the first client chosen (iOS `CreateSmallWorksView.onAppear`).
         * An edit: the job's stored values, the postcode as `formatPostcodeForDisplay` shows it.
         */
        internal suspend fun initialInput(engine: RulebookEngine, context: JobFormContext): JobFormInput? {
            val job = context.job
            if (job == null) {
                val end = engine.jobFormDefaultEndDay(context.today, context.collection)?.takeIf { it.isNotEmpty() } ?: return null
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
            durationText: String,
            required: RequiredCheck,
            offlineMessage: String?,
            busy: Boolean,
            refusals: JobFormRefusals,
            baseline: JobFormInput?,
        ): JobFormUi = when (state) {
            JobFormState.Loading -> JobFormUi.Loading
            JobFormState.RulesUnavailable -> JobFormUi.RulesUnavailable
            JobFormState.NotFound -> JobFormUi.NotFound
            is JobFormState.Unread -> JobFormUi.Unread(state.why)
            JobFormState.NotAllowed -> JobFormUi.NotAllowed
            is JobFormState.Ready -> if (input == null) JobFormUi.Loading else {
                val context = state.context
                val creating = context.job == null
                val clients = context.clients.mapNotNull { row -> row.text("id")?.let { ClientOption(it, row.text("name").orEmpty()) } }
                val storedClient = context.job?.get("client") as? JsonObject
                val clientName = clients.firstOrNull { it.id == input.clientId }?.name
                    ?: storedClient?.takeIf { input.clientId != null && it.text("id") == input.clientId }?.text("name")
                val progress = (required as? RequiredCheck.Answer)?.progress
                // Every check is `jobFormRequiredProgress`'s (`complete`); an edit also needs a change to save.
                val complete = progress?.complete == true
                val valid = if (creating) complete else complete && input != baseline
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
                    candidatesUnread = context.candidatesUnread,
                    clientsUnread = context.clientsUnread,
                    jobTypesUnread = context.jobTypesUnread,
                    requiredFilled = progress?.filled ?: 0,
                    requiredTotal = progress?.total ?: 0,
                    requiredMessage = progress?.firstError,
                    rulesUnanswered = required is RequiredCheck.NoAnswer,
                    durationDays = durationDays,
                    durationText = durationText,
                    pin = input.latitude?.let { lat -> input.longitude?.let { lng -> lat to lng } },
                    canSave = valid && !busy && offlineMessage == null,
                    busy = busy,
                    offlineMessage = offlineMessage,
                    error = refusals.error,
                    refusals = refusals.count,
                )
            }
        }
    }
}
