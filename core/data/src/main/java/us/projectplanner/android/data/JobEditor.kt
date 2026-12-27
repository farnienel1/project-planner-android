package us.projectplanner.android.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.rulebook.CreateDocumentAnswer
import us.projectplanner.android.rulebook.JobFormProgress
import us.projectplanner.android.rulebook.JobManagerCandidate
import us.projectplanner.android.rulebook.JobSaveWrite
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.canChangeJobManagers
import us.projectplanner.android.rulebook.canCreateJob
import us.projectplanner.android.rulebook.canEditJob
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.formatPostcodeForDisplay
import us.projectplanner.android.rulebook.hiddenOperativeIdsAfterToggle
import us.projectplanner.android.rulebook.jobCreateDocument
import us.projectplanner.android.rulebook.jobFormRequiredProgress
import us.projectplanner.android.rulebook.jobManagerAssignmentsOnRoster
import us.projectplanner.android.rulebook.jobManagerCandidates
import us.projectplanner.android.rulebook.jobManagerRoster
import us.projectplanner.android.rulebook.jobSaveFields
import us.projectplanner.android.rulebook.jobTypeDisplayName
import us.projectplanner.android.rulebook.offlinePendingSyncLabel
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import java.util.UUID

/**
 * The offline action ids of a job create and a job edit. The rulebook's `OFFLINE_ACTIONS` lists both as `onlineOnly`
 * (1.128.0, P225, as the iPhone), so the save is greyed out offline with `OFFLINE_ONLINE_ONLY_MESSAGE`.
 */
const val JOB_CREATE_ACTION = "works.create"
const val JOB_EDIT_ACTION = "works.edit"

/** A manager on the job form: a stored id kept as stored (edit) or a picked candidate's id (new). */
@Serializable
data class FormManager(
    /** The id written to `managerIds`: the stored spelling for a manager already on the job, else the candidate's id. */
    val id: String,
    /** The `jobManagerCandidates` row's id when the person is a candidate now; null for a former or unknown manager. */
    val candidateId: String?,
    /** The person's name; '' when unknown (the row says "Assigned manager", as iOS). */
    val name: String,
    val email: String,
    /** `JOB_MANAGER_FORMER_NOTES[reason]` for a former manager (amber), else null. */
    val note: String?,
)

/** What the job form opens with (all the rulebook's answers; nothing decided here). */
data class JobFormContext(
    /** `projects` or `smallWorks`. */
    val collection: String,
    /** The job as `parseJobDocument` read it when editing; null for a new job. */
    val job: JsonObject?,
    /** `canChangeJobManagers(viewer, kind)`: the manager picker, else the read-only list. */
    val canChangeManagers: Boolean,
    /** `jobManagerCandidates(roster)`: who the picker lists. */
    val candidates: List<JobManagerCandidate>,
    /** The managers stored on the job (`jobManagerAssignmentsOnRoster`), in stored order; empty for a new job. */
    val assigned: List<FormManager>,
    /** The organisation's clients (`parseClientDocument` rows), in stored order. */
    val clients: List<JsonObject>,
    /** The job type catalogue (`parseJobTypesDocument` merged with `mergeJobTypeCatalogues`). */
    val jobTypes: List<String>,
    /** The organisation's today (`dayKeyInOrganizationZone`). */
    val today: String,
    /** The picker's type name of the job as opened (`jobTypeDisplayName`); '' for a new job. */
    val openedType: String,
    /** The stored postcode as the form opens with it (`formatPostcodeForDisplay`); '' for a new job. */
    val openedPostcode: String = "",
    /** `JOB_MANAGER_NO_CANDIDATES_MESSAGE`: the picker's empty text when the organisation has no candidate. */
    val noCandidatesMessage: String = "",
    /** The `managers` catalogue rows (`parseManagerDocument`), for `jobManagerUserIds` on save. */
    val managerRows: List<JsonObject> = emptyList(),
    /** The organisation's users documents (`parseUserDocument`), for `jobManagerUserIds` on save. */
    val userRows: List<JsonObject> = emptyList(),
    /** No [candidates] because the people list was not read ([NotRead]). */
    val candidatesUnread: NotRead? = null,
    /** [clients] is empty, or [jobTypes] is only the rulebook's own list, because the company's was not read. */
    val clientsUnread: NotRead? = null,
    val jobTypesUnread: NotRead? = null,
) {
    /**
     * This form as opened, with [latest]'s permissions and lookups (who may change managers, candidates, clients, job
     * types, today, the managers and users catalogues). The job, its stored managers, type and postcode stay as they
     * were opened, so a save diffs against what the person saw and never writes back a change made meanwhile on
     * another device (iOS diffs `jobDocumentPayload(previous)` of the job it opened).
     */
    fun refreshedFrom(latest: JobFormContext): JobFormContext =
        latest.copy(job = job, assigned = assigned, openedType = openedType, openedPostcode = openedPostcode)
}

/** The form open state. */
sealed interface JobFormState {
    data object Loading : JobFormState
    data object RulesUnavailable : JobFormState

    /** The job is not among this person's jobs (edited away or deleted on another device). */
    data object NotFound : JobFormState

    /** Not among the rows this phone has, and nobody can say that it is not there ([missingNotRead]). */
    data class Unread(val why: NotRead) : JobFormState

    /** `canCreateJob` / `canEditJob` said no: the screen is not offered (a stale link). */
    data object NotAllowed : JobFormState
    data class Ready(val context: JobFormContext) : JobFormState
}

/** What the person typed and picked. Day keys are organisation days (`YYYY-MM-DD`). */
@Serializable
data class JobFormInput(
    val jobNumber: String = "",
    val siteName: String = "",
    val addressLine1: String = "",
    val addressLine2: String = "",
    val townCity: String = "",
    val postcode: String = "",
    /** The job is placed by its map pin (`usesMapPinForLocation`) rather than its address. */
    val usesPin: Boolean = false,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val startDayKey: String = "",
    val endDayKey: String = "",
    /** The chosen client's id (a `parseClientDocument` row's `id`); null when none is chosen. */
    val clientId: String? = null,
    /** The picker's job type name; '' when none is chosen. */
    val jobType: String = "",
    val description: String = "",
    val managers: List<FormManager> = emptyList(),
)

/** What a save came to. The screen words each one. */
sealed interface JobSaveOutcome {
    /** The server confirmed it. */
    data object Saved : JobSaveOutcome

    /** Nothing had changed (an edit): nothing was written. */
    data object NothingChanged : JobSaveOutcome

    /** Firestore holds it until the server answers ("Pending sync"). */
    data class PendingSync(val label: String?) : JobSaveOutcome

    /**
     * The form is not complete: [message] is `jobFormRequiredProgress`'s `firstError` ("Please select a client",
     * "Please assign at least one manager", "Fill the 7 required fields to continue", "End date must be on or after
     * start date.", …). Nothing written.
     */
    data class Incomplete(val message: String) : JobSaveOutcome

    /** Offline and the save is online only: [message] is `OFFLINE_ONLINE_ONLY_MESSAGE`. Nothing written. */
    data class Offline(val message: String) : JobSaveOutcome

    /** No rulebook answer: "Couldn't load the rules — try again". Nothing written. */
    data object RulesUnavailable : JobSaveOutcome

    /** The rulebook refused it (the job was deleted elsewhere: `EDIT_OF_MISSING_DOCUMENT_MESSAGE`). */
    data class Refused(val message: String) : JobSaveOutcome

    /** The server refused it or it could not be sent; [message] is why in plain words. */
    data class Failed(val message: String?) : JobSaveOutcome
}

/** Where a new job hands its admins' "New Project" / "New Small Works" notice ([BookingLeaveNotices]; a fake in tests). */
fun interface JobCreatedNotices {
    suspend fun jobCreated(notice: JobCreatedNotice): NoticeReport
}

/**
 * One new job's notice (iOS `NotificationService.notifyProjectCreated` / `notifySmallWorksCreated`), worded and
 * addressed by `jobCreatedNotices`.
 *
 * @property jobNumber / [siteName] as the new document stores them (`jobCreateDocument`'s `set`).
 */
data class JobCreatedNotice(
    val organizationId: String,
    val actorUid: String,
    val actorEmail: String,
    val collection: String,
    val jobId: String,
    val jobNumber: String,
    val siteName: String,
)

/**
 * The context Create project, Create small works and Edit job open with (iOS `CreateProjectView`,
 * `CreateSmallWorksView`, `EditProjectView`): who may save and change managers (`canCreateJob`, `canEditJob`,
 * `canChangeJobManagers`), the picker's candidates (`jobManagerCandidates`) and the job's stored managers
 * (`jobManagerAssignmentsOnRoster`), the clients and job types, and the organisation's today. [jobId] null is a create.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class JobFormData(
    private val engine: RulebookEngine,
    private val org: OrganizationData,
    private val catalogue: WorkCatalogueData,
    private val session: Session,
    private val collection: String,
    private val jobId: String?,
    scope: CoroutineScope,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    val state: Flow<JobFormState> = combine(
        listOf(org.viewer, org.jobs, org.users, org.managers, catalogue.clientRows, catalogue.jobTypes),
    ) { it.toList() }
        .mapLatest { build(it) }
        .onStart { emit(JobFormState.Loading) }
        .startedAgain(org.asked) { it == JobFormState.RulesUnavailable }
        .distinctUntilChanged()
        .shareIn(scope, SharingStarted.WhileSubscribed(5_000), 1)

    private suspend fun build(values: List<Any?>): JobFormState {
        val viewer = values[0] as ViewerState
        val lists = values.subList(1, 5).map { it as Live? }
        val types = values[5] as CatalogueState<*>
        if (viewer is ViewerState.RulesUnavailable || lists.any { it is Live.RulesUnavailable } || types is CatalogueState.RulesUnavailable) {
            return JobFormState.RulesUnavailable
        }
        if (viewer !is ViewerState.Ready || lists.any { it == null } || types !is CatalogueState.Ready<*>) return JobFormState.Loading
        val (jobs, users, managers, clients) = lists.map { it as Live.Rows }
        val no = JobFormState.RulesUnavailable
        val who = viewer.viewer.viewer
        val catalogueRows = managers.items.map(::idEmail)
        val job = jobId?.let { id -> jobs.jobsOfKind(collection).firstOrNull { it.text("id") == id }
            ?: return jobs.missingNotRead()?.let { JobFormState.Unread(it) } ?: JobFormState.NotFound }
        val allowed = if (job == null) engine.canCreateJob(who, collection) else engine.canEditJob(who, job, collection, catalogueRows)
        if (allowed == null) return no
        if (!allowed) return JobFormState.NotAllowed
        val changeManagers = engine.canChangeJobManagers(who, collection) ?: return no
        val candidates = engine.jobManagerCandidates(users.items) ?: return no
        val assigned = job?.let {
            engine.jobManagerAssignmentsOnRoster(it, jobManagerRoster(managers.items, users.items, session.organizationId))?.map { row ->
                FormManager(
                    id = row.storedId,
                    candidateId = row.candidate?.id,
                    name = row.candidate?.name ?: row.name,
                    email = row.candidate?.email.orEmpty(),
                    note = row.note,
                )
            } ?: return no
        }.orEmpty()
        val today = engine.dayKeyInOrganizationZone(DailyOverviewInput.iso(nowMs()), session.timeZone) ?: return no
        val openedType = job?.let { engine.jobTypeDisplayName(it, collection) ?: return no }.orEmpty()
        val openedPostcode = job?.let { engine.formatPostcodeForDisplay(it.text("postcode").orEmpty()) ?: return no }.orEmpty()
        val noCandidates = engine.textConstant("JOB_MANAGER_NO_CANDIDATES_MESSAGE") ?: return no
        @Suppress("UNCHECKED_CAST")
        return JobFormState.Ready(
            JobFormContext(
                collection = collection,
                job = job,
                canChangeManagers = changeManagers,
                candidates = candidates,
                assigned = assigned,
                clients = clients.items,
                jobTypes = (types.value as List<String>),
                today = today,
                openedType = openedType,
                openedPostcode = openedPostcode,
                noCandidatesMessage = noCandidates,
                managerRows = managers.items,
                userRows = users.items,
                candidatesUnread = users.notRead(),
                clientsUnread = clients.notRead(),
                jobTypesUnread = types.unread,
            ),
        )
    }

    companion object {
        internal fun idEmail(row: JsonObject) = JsonObject(mapOf("id" to (row["id"] ?: JsonNull), "email" to (row["email"] ?: JsonNull)))
    }
}

/**
 * Saves a new project or small works job, or an edit of one (iOS `ProjectStore.addProject` / `addSmallWorks` /
 * `updateProject` through `FirebaseBackend.saveJobDocument`). Every decision is the rulebook's (1.128.0, web P222–P224,
 * RULEBOOK §21 "The job form and the job it saves"):
 *
 * - whether the form may be saved, and the one message when not: `jobFormRequiredProgress` (with `editing` on an edit);
 * - a new job: `jobCreateDocument` builds the whole document (trimmed text, postcode, `siteAddress`, `client`, the
 *   organisation's first instant of each day as a Timestamp, type, the legacy `manager` label, the three manager
 *   fields, `isLive`, `hiddenOperativeUserIds`, the pin only when there is one, `createdAt`), written whole at a new
 *   upper-case UUID by [FirestoreWriter.createDocument] with `writeMetadataFields(uid, 'android')` and the server
 *   `updatedAt`. Once saved, `jobCreatedNotices` tells every admin but the creator ([JobCreatedNotices], P223);
 * - an edit: `jobSaveFields` gives the partial update against the job as it was opened (iOS diffs
 *   `jobDocumentPayload(previous)`), never a newer copy; someone who may not change the managers
 *   (`canChangeJobManagers` false, `mayChangeManagers`) never writes them. Written by [FirestoreWriter.update] with the
 *   write metadata, its `timestampFields` as Timestamps.
 *
 * Online only: `OFFLINE_ACTIONS` lists `works.create` / `works.edit` as `onlineOnly` (1.128.0, P225, as the iPhone), so
 * offline the form says `OFFLINE_ONLINE_ONLY_MESSAGE`.
 *
 * A save the server has not answered after the writer's 15 seconds closes its form ([JobSaveOutcome.PendingSync]). When it is
 * refused after that, [lateRefused] says so over the app, as for a booking.
 */
class JobEditor(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val gate: OfflineGate,
    val online: StateFlow<Boolean>,
    private val notices: JobCreatedNotices,
    /** Where a notice held past the save's wait is sent once the server confirms the job, and a late refusal is read; it outlives any screen. */
    private val scope: CoroutineScope,
    /** A job save of this session refused after its form had closed ([LateRefusals.refusedFor], "Change not saved"). */
    private val lateRefused: (Session, LateReason) -> Unit = { _, _ -> },
    private val newId: () -> String = { UUID.randomUUID().toString().uppercase() },
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    /** Whether Save may be pressed now ([JOB_CREATE_ACTION] / [JOB_EDIT_ACTION], online only: `OFFLINE_ACTIONS`, P225). */
    suspend fun gate(creating: Boolean): ActionGate = gate.gate(if (creating) JOB_CREATE_ACTION else JOB_EDIT_ACTION, online.value)

    /**
     * `jobFormRequiredProgress` of what the form holds now (`editing` on an edit): the required count, the one message
     * and whether Save may be pressed. Null without an answer.
     */
    suspend fun progress(context: JobFormContext, input: JobFormInput): JobFormProgress? =
        engine.jobFormRequiredProgress(formInput(context, input, id = null), editing = context.job != null, collection = context.collection)

    /**
     * Writes [input]. [context] is the form as opened ([JobFormContext.refreshedFrom] the latest lookups): an edit is
     * diffed against its job, never against a newer copy.
     */
    suspend fun save(session: Session, context: JobFormContext, input: JobFormInput): JobSaveOutcome {
        val creating = context.job == null
        when (val g = gate(creating)) {
            ActionGate.Enabled -> Unit
            is ActionGate.Disabled -> return JobSaveOutcome.Offline(g.message)
            ActionGate.RulesUnavailable -> return JobSaveOutcome.RulesUnavailable
        }
        val progress = progress(context, input) ?: return JobSaveOutcome.RulesUnavailable
        if (!progress.complete) return JobSaveOutcome.Incomplete(progress.firstError ?: return JobSaveOutcome.RulesUnavailable)
        return if (creating) create(session, context, input) else edit(session, context, input)
    }

    private suspend fun create(session: Session, context: JobFormContext, input: JobFormInput): JobSaveOutcome {
        val buildContext = JsonObject(mapOf(
            "organizationId" to JsonPrimitive(session.organizationId),
            "collection" to JsonPrimitive(context.collection),
            "nowIso" to JsonPrimitive(DailyOverviewInput.iso(nowMs())),
            "timeZone" to JsonPrimitive(session.timeZone),
            "managers" to JsonArray(context.managerRows.map(JobFormData::idEmail)),
            "accounts" to JsonArray(accounts(context.userRows)),
        ))
        val document = when (val answer = engine.jobCreateDocument(formInput(context, input, newId()), buildContext)) {
            // The form check passed, so a refusal is nothing the person can put right: nothing is written on a guess.
            null, is CreateDocumentAnswer.Refused -> return JobSaveOutcome.RulesUnavailable
            is CreateDocumentAnswer.Ok -> answer.document
        }
        val notice = JobCreatedNotice(
            organizationId = session.organizationId,
            actorUid = session.uid,
            actorEmail = session.email.orEmpty(),
            collection = context.collection,
            jobId = document.documentId,
            jobNumber = document.set.text("jobNumber").orEmpty(),
            siteName = document.set.text("siteName").orEmpty(),
        )
        val path = "organizations/${session.organizationId}/${context.collection}/${document.documentId}"
        val result = writer.createDocument(
            path, document, session.uid, SyncWriteTrigger.USER_ACTION,
            // A job the server confirms after the wait still tells the admins (iOS notifies once `addProject` returns).
            onSettledAfterTimeout = { error -> if (error == null) scope.launch { tell(notice) } else refusedLate(session, notice.siteName, error, isCreate = true) },
        )
        if (result == WriteResult.Saved) tell(notice)
        return outcome(result)
    }

    private suspend fun edit(session: Session, context: JobFormContext, input: JobFormInput): JobSaveOutcome {
        val opened = context.job ?: return JobSaveOutcome.RulesUnavailable
        val id = opened.text("id") ?: return JobSaveOutcome.RulesUnavailable
        val saveContext = JsonObject(mapOf(
            "collection" to JsonPrimitive(context.collection),
            "timeZone" to JsonPrimitive(session.timeZone),
            "mayChangeManagers" to JsonPrimitive(context.canChangeManagers),
            "managers" to JsonArray(context.managerRows.map(JobFormData::idEmail)),
            "accounts" to JsonArray(accounts(context.userRows)),
        ))
        val write = engine.jobSaveFields(storedAsOpened(opened), formInput(context, input, id), saveContext)
            ?: return JobSaveOutcome.RulesUnavailable
        return writeEdit(session, context.collection, opened, id, write)
    }

    /**
     * A tick on a job's View page (iOS `ProjectDetailView.toggleVisibility` through `ProjectStore.updateProject`):
     * [sees] true shows [job] again to the operative who goes by [personIds] (own id first), false hides it from them.
     * [job] is the `parseJobDocument` row as the page shows it now (iOS diffs the project it holds when tapped).
     *
     * - The new hide list is `hiddenOperativeIdsAfterToggle(stored, personIds, hide)` (1.132.0, P31), as iOS and web:
     *   showing takes out every entry that is the person (any of their ids, without case or `user:`); hiding adds
     *   their first id unless they are already hidden. Every other entry is kept as stored.
     * - The partial update is `jobSaveFields` with only `hiddenOperativeUserIds` given and `mayChangeManagers` false,
     *   so nothing else on the job is written, with `writeMetadataFields(uid, 'android')` and the server `updatedAt`.
     *
     * Online only, as an edit of the job ([JOB_EDIT_ACTION], `OFFLINE_ACTIONS` `works.edit`, P225).
     */
    suspend fun setOperativeSees(session: Session, job: JsonObject, collection: String, personIds: List<String>, sees: Boolean): JobSaveOutcome {
        when (val g = gate(creating = false)) {
            ActionGate.Enabled -> Unit
            is ActionGate.Disabled -> return JobSaveOutcome.Offline(g.message)
            ActionGate.RulesUnavailable -> return JobSaveOutcome.RulesUnavailable
        }
        val id = job.text("id") ?: return JobSaveOutcome.RulesUnavailable
        // Passed untouched even when it is not a list, never swapped for []: a value Android does not understand is not
        // overwritten unless the rulebook answers for it.
        val stored = job["hiddenOperativeUserIds"] ?: JsonArray(emptyList())
        val list = engine.hiddenOperativeIdsAfterToggle(stored, personIds, hide = !sees) ?: return JobSaveOutcome.RulesUnavailable
        val saveContext = JsonObject(mapOf(
            "collection" to JsonPrimitive(collection),
            "timeZone" to JsonPrimitive(session.timeZone),
            "mayChangeManagers" to JsonPrimitive(false),
            "managers" to JsonArray(emptyList()),
            "accounts" to JsonArray(emptyList()),
        ))
        val input = JsonObject(mapOf("hiddenOperativeUserIds" to JsonArray(list.map(::JsonPrimitive))))
        val write = engine.jobSaveFields(storedAsOpened(job), input, saveContext) ?: return JobSaveOutcome.RulesUnavailable
        // As other sends: leaving the page while it is sent does not cancel the write half way.
        return withContext(NonCancellable) { writeEdit(session, collection, job, id, write) }
    }

    /**
     * A pin set by hand for a job the site map could not place (iOS `OrgSitesMapView` "Set pin", web `SetSitePinButton`).
     * [job] is the `parseJobDocument` row as the map read it; null when the map holds it no more (deleted while the pin
     * was being set): refused in the rulebook's words (`EDIT_OF_MISSING_DOCUMENT_MESSAGE`), as iOS `savePin`. The write is
     * `jobSaveFields` with only `useMapPin`, `latitude` and `longitude` given and `mayChangeManagers` false, so the
     * rulebook decides the pin's fields and nothing else on the job is written; plus `writeMetadataFields(uid, 'android')`
     * and the server `updatedAt`. A place the rulebook does not take as a pin (`siteMapPlacement`: 0, 0 or off the map) is
     * [JobSaveOutcome.NothingChanged].
     *
     * Online only, as an edit of the job ([JOB_EDIT_ACTION], P225).
     */
    suspend fun setPin(session: Session, job: JsonObject?, collection: String, latitude: Double, longitude: Double): JobSaveOutcome {
        when (val g = gate(creating = false)) {
            ActionGate.Enabled -> Unit
            is ActionGate.Disabled -> return JobSaveOutcome.Offline(g.message)
            ActionGate.RulesUnavailable -> return JobSaveOutcome.RulesUnavailable
        }
        val pin = engine.siteMapStoredPin(JsonPrimitive(latitude), JsonPrimitive(longitude)) ?: return JobSaveOutcome.NothingChanged
        if (job == null) return engine.textConstant("EDIT_OF_MISSING_DOCUMENT_MESSAGE")?.let { JobSaveOutcome.Refused(it) } ?: JobSaveOutcome.RulesUnavailable
        val id = job.text("id") ?: return JobSaveOutcome.RulesUnavailable
        val saveContext = JsonObject(mapOf(
            "collection" to JsonPrimitive(collection),
            "timeZone" to JsonPrimitive(session.timeZone),
            "mayChangeManagers" to JsonPrimitive(false),
            "managers" to JsonArray(emptyList()),
            "accounts" to JsonArray(emptyList()),
        ))
        val input = JsonObject(pin.json() + ("useMapPin" to JsonPrimitive(true)))
        val write = engine.jobSaveFields(storedAsOpened(job), input, saveContext) ?: return JobSaveOutcome.RulesUnavailable
        return withContext(NonCancellable) { writeEdit(session, collection, job, id, write) }
    }

    /** An edit's partial update ([JobSaveWrite]) to [job]'s `{collection}/{id}`, with the write metadata and its Timestamps. */
    private suspend fun writeEdit(session: Session, collection: String, job: JsonObject, id: String, write: JobSaveWrite): JobSaveOutcome {
        if (!write.changed) return JobSaveOutcome.NothingChanged
        val (set, tokens) = withTimestamps(write.set, write.timestampFields) ?: return JobSaveOutcome.RulesUnavailable
        val path = "organizations/${session.organizationId}/$collection/$id"
        val result = writer.update(
            path, RulebookWrite(set, write.remove), session.uid, SyncWriteTrigger.USER_ACTION, withMetadata = true,
            tokens = tokens, serverTimeFields = write.serverTimeFields,
            onSettledAfterTimeout = { error ->
                if (error != null) refusedLate(session, (write.set["siteName"] ?: job["siteName"]).let { (it as? JsonPrimitive)?.contentOrNull.orEmpty() }, error, isCreate = false)
            },
        )
        return if (result == WriteResult.NothingToWrite) JobSaveOutcome.NothingChanged else outcome(result)
    }

    /** The server refused a save after its form had closed: said over the app in the words the form would have shown, under the job's name ([about]). */
    private fun refusedLate(session: Session, about: String, error: Throwable, isCreate: Boolean) {
        scope.launch {
            val why = when (val result = writer.outcomeOf(error, isCreate)) {
                is WriteResult.Refused -> LateReason.Words(result.message, about)
                is WriteResult.Failed -> LateReason.Words(result.message, about)
                else -> LateReason.NoRules(about)
            }
            lateRefused(session, why)
        }
    }

    /** Notices are best effort: one that fails never undoes the save (iOS awaits `notifyProjectCreated`, no throw). */
    private suspend fun tell(notice: JobCreatedNotice) {
        try {
            notices.jobCreated(notice)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // As iOS: the job is saved; its notice is not retried.
        }
    }

    /** Each `timestampFields` field of [set] swapped for a token that becomes a Firestore Timestamp; null when one is not a number. */
    private fun withTimestamps(set: JsonObject, fields: List<String>): Pair<JsonObject, Map<String, Any?>>? {
        val tokens = LinkedHashMap<String, Any?>()
        val out = LinkedHashMap<String, JsonElement>(set)
        for (key in fields) {
            val ms = (set[key] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull ?: return null
            val token = "__job_${key}_${ms}__"
            tokens[token] = writer.timestamp(ms)
            out[key] = JsonPrimitive(token)
        }
        return JsonObject(out) to tokens
    }

    private suspend fun outcome(result: WriteResult): JobSaveOutcome = when (result) {
        WriteResult.Saved, WriteResult.NothingToWrite -> JobSaveOutcome.Saved
        WriteResult.PendingSync -> JobSaveOutcome.PendingSync(engine.offlinePendingSyncLabel())
        is WriteResult.Refused -> JobSaveOutcome.Refused(result.message)
        WriteResult.RulesUnavailable, WriteResult.NotAllowed -> JobSaveOutcome.RulesUnavailable
        is WriteResult.Failed -> JobSaveOutcome.Failed(result.message)
    }

    companion object {
        /**
         * The form as jobForm.ts's `JobFormInput` takes it: what the person typed and picked, passed as typed (the
         * rulebook trims and formats). [id] is the new job's id on a create, the job's own on an edit, null for the
         * required check. The client is the chosen row's `{ id, name, email, phone }`, or the job's stored client when
         * an edit keeps a client deleted since (iOS keeps `project.client`); null when none is chosen.
         */
        internal fun formInput(context: JobFormContext, input: JobFormInput, id: String?): JsonObject {
            val out = LinkedHashMap<String, JsonElement>()
            id?.let { out["id"] = JsonPrimitive(it) }
            out["jobNumber"] = JsonPrimitive(input.jobNumber)
            out["siteName"] = JsonPrimitive(input.siteName)
            out["addressLine1"] = JsonPrimitive(input.addressLine1)
            out["addressLine2"] = JsonPrimitive(input.addressLine2)
            out["townCity"] = JsonPrimitive(input.townCity)
            out["postcode"] = JsonPrimitive(input.postcode)
            out["client"] = chosenClient(context, input) ?: JsonNull
            out["startDay"] = JsonPrimitive(input.startDayKey)
            out["endDay"] = JsonPrimitive(input.endDayKey)
            out["jobTypeName"] = JsonPrimitive(input.jobType)
            out["managerIds"] = JsonArray(input.managers.map { JsonPrimitive(it.id) })
            out["primaryManagerName"] = JsonPrimitive(input.managers.firstOrNull()?.name.orEmpty())
            out["description"] = JsonPrimitive(input.description)
            out["useMapPin"] = JsonPrimitive(input.usesPin)
            out["latitude"] = input.latitude?.let(::JsonPrimitive) ?: JsonNull
            out["longitude"] = input.longitude?.let(::JsonPrimitive) ?: JsonNull
            return JsonObject(out)
        }

        private fun chosenClient(context: JobFormContext, input: JobFormInput): JsonObject? {
            val chosen = input.clientId ?: return null
            val row = context.clients.firstOrNull { it.text("id") == chosen }
                ?: (context.job?.get("client") as? JsonObject)?.takeIf { it.text("id") == chosen }
                ?: return null
            return JsonObject(listOf("id", "name", "email", "phone").associateWith { row[it] ?: JsonNull })
        }

        /**
         * The job as the editor opened it, for `jobSaveFields`' `stored`: the `parseJobDocument` row with its stored
         * instants under the document's own names (`startDate` / `endDate` from `startMs` / `endMs`) and the legacy
         * label (`manager` from `managerName`). Names only, no value changed (web proposal P286 asks `jobSaveFields` to
         * take the reader's row as it is).
         */
        internal fun storedAsOpened(job: JsonObject): JsonObject = JsonObject(
            job + mapOf(
                "startDate" to (job["startMs"] ?: JsonNull),
                "endDate" to (job["endMs"] ?: JsonNull),
                "manager" to (job["managerName"] ?: JsonNull),
            ),
        )

        /** The users documents as `jobManagerUserIds` reads them: `{ id, email, isActive }`. */
        private fun accounts(users: List<JsonObject>): List<JsonObject> = users.map { row ->
            JsonObject(mapOf("id" to (row["id"] ?: JsonNull), "email" to (row["email"] ?: JsonNull), "isActive" to (row["isActive"] ?: JsonNull)))
        }
    }
}
