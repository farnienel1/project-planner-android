package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.shareIn
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.rulebook.JobManagerCandidate
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.addCalendarDayKeys
import us.projectplanner.android.rulebook.calendarDaysBetween
import us.projectplanner.android.rulebook.canChangeJobManagers
import us.projectplanner.android.rulebook.canCreateJob
import us.projectplanner.android.rulebook.canEditJob
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.formatPostcodeForDisplay
import us.projectplanner.android.rulebook.formatPostcodeForSave
import us.projectplanner.android.rulebook.formatSiteAddress
import us.projectplanner.android.rulebook.jobManagerAssignmentsOnRoster
import us.projectplanner.android.rulebook.jobManagerCandidates
import us.projectplanner.android.rulebook.jobManagerRequiredError
import us.projectplanner.android.rulebook.jobManagerRoster
import us.projectplanner.android.rulebook.jobManagerUserIds
import us.projectplanner.android.rulebook.jobTypeDisplayName
import us.projectplanner.android.rulebook.jobTypeStoredFields
import us.projectplanner.android.rulebook.jobWriteFields
import us.projectplanner.android.rulebook.jobWriteWithoutManagerList
import us.projectplanner.android.rulebook.offlinePendingSyncLabel
import us.projectplanner.android.rulebook.organizationDayStartMs
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import java.util.UUID

/**
 * The offline action ids of a job create and a job edit. The rulebook's `OFFLINE_ACTIONS` does not list them yet, so
 * `offlineAvailability` answers online only (an unknown id), and the save is greyed out offline with
 * `OFFLINE_ONLINE_ONLY_MESSAGE` (proposal P225, known issue #149).
 */
const val JOB_CREATE_ACTION = "works.create"
const val JOB_EDIT_ACTION = "works.edit"

/** A manager on the job form: a stored id kept as stored (edit) or a picked candidate's id (new). */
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

    /** `canCreateJob` / `canEditJob` said no: the screen is not offered (a stale link). */
    data object NotAllowed : JobFormState
    data class Ready(val context: JobFormContext) : JobFormState
}

/** What the person typed and picked. Day keys are organisation days (`YYYY-MM-DD`). */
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

    /** iOS "Please select a client" (Swift-only text, P222). Nothing written. */
    data object NoClient : JobSaveOutcome

    /** `jobManagerRequiredError`: a new job needs a manager. Nothing written. */
    data class ManagerRequired(val message: String) : JobSaveOutcome

    /** The end day is before the start day (`calendarDaysBetween` < 0). Nothing written. */
    data object EndBeforeStart : JobSaveOutcome

    /** Offline and the save is online only: [message] is `OFFLINE_ONLINE_ONLY_MESSAGE`. Nothing written. */
    data class Offline(val message: String) : JobSaveOutcome

    /** No rulebook answer: "Couldn't load the rules — try again". Nothing written. */
    data object RulesUnavailable : JobSaveOutcome

    /** The rulebook refused it (the job was deleted elsewhere: `EDIT_OF_MISSING_DOCUMENT_MESSAGE`). */
    data class Refused(val message: String) : JobSaveOutcome

    /** The server refused it or it could not be sent; [message] is Firestore's. */
    data class Failed(val message: String?) : JobSaveOutcome
}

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
        val job = jobId?.let { id -> jobs.items.firstOrNull { it.text("id") == id && it.text("collection") == collection } ?: return JobFormState.NotFound }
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
            ),
        )
    }

    companion object {
        internal fun idEmail(row: JsonObject) = JsonObject(mapOf("id" to (row["id"] ?: JsonNull), "email" to (row["email"] ?: JsonNull)))
    }
}

/**
 * Saves a new project or small works job, or an edit of one (iOS `ProjectStore.addProject` / `addSmallWorks` /
 * `updateProject` through `FirebaseBackend.saveJobDocument`). Every decision is the rulebook's:
 *
 * - a new job needs a manager: `jobManagerRequiredError`; its end day is checked with `calendarDaysBetween`;
 * - the picker's type is stored by `jobTypeStoredFields` (small works always `Small Works`); an edit that leaves the
 *   type as opened (`jobTypeDisplayName`) keeps the stored fields as they are;
 * - the postcode is stored by `formatPostcodeForSave`, the one-line `siteAddress` by `formatSiteAddress`;
 * - days are organisation-zone midnights (`organizationDayStartMs`, RULEBOOK §21 "dates are organisation-zone day keys"),
 *   written as Timestamps; an edit that leaves a day as opened keeps the stored instant;
 * - `managerUserIds` is `jobManagerUserIds(job, managers, accounts)`; someone who may not change the manager list
 *   (`canChangeJobManagers` false) sends none of it (`jobWriteWithoutManagerList`);
 * - the write is `jobWriteFields(before, next)` (before null for a create) plus `writeMetadataFields(uid, 'android')`
 *   through [FirestoreWriter]: a create is a whole new document at a new upper-case UUID (`NEW_DOCUMENT_ID_FORM`) with
 *   `createdAt` as the server time; an edit is a partial update of the fields that changed, diffed against the job as
 *   it was opened (iOS diffs `jobDocumentPayload(previous)`).
 *
 * The document shape (which fields a job holds, as iOS `jobDocumentPayload` and web `buildProjectFirestorePayload`) is
 * built here, which the rulebook does not yet allow: no screen reaches this until web adds `jobCreateDocument` /
 * `jobSaveFields` (proposal P222, known issue #149); the ways in are off (`JobEditFlags.ENABLED`). No company-activity notice is sent
 * (iOS `notifyProjectCreated`'s text is Swift-only: proposal P223).
 */
class JobEditor(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val gate: OfflineGate,
    val online: StateFlow<Boolean>,
    private val newId: () -> String = { UUID.randomUUID().toString().uppercase() },
) {
    /** Whether Save may be pressed now ([JOB_CREATE_ACTION] / [JOB_EDIT_ACTION], online only until P225). */
    suspend fun gate(creating: Boolean): ActionGate = gate.gate(if (creating) JOB_CREATE_ACTION else JOB_EDIT_ACTION, online.value)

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
        // The chosen client; an edit that keeps the job's own client keeps it as stored even when the client was since
        // deleted (iOS keeps `project.client`).
        val storedClient = context.job?.get("client") as? JsonObject
        val client = context.clients.firstOrNull { it.text("id") == input.clientId }
            ?: storedClient?.takeIf { input.clientId != null && it.text("id") == input.clientId }
            ?: return JobSaveOutcome.NoClient
        val managerIds = input.managers.map { it.id }
        if (creating) {
            when (val required = engine.jobManagerRequiredError(managerIds)) {
                null -> return JobSaveOutcome.RulesUnavailable
                else -> required.value?.let { return JobSaveOutcome.ManagerRequired(it) }
            }
        }
        // iOS checks the days on a create only (`CreateProjectView.createProject`); Edit saves the days as picked.
        if (creating) {
            val span = engine.calendarDaysBetween(input.startDayKey, input.endDayKey) ?: return JobSaveOutcome.RulesUnavailable
            if (span < 0) return JobSaveOutcome.EndBeforeStart
        }

        val zone = session.timeZone
        val opened = context.job
        val startMs = dayMs(opened, "startDayKey", "startMs", input.startDayKey, zone) ?: return JobSaveOutcome.RulesUnavailable
        val endMs = dayMs(opened, "endDayKey", "endMs", input.endDayKey, zone) ?: return JobSaveOutcome.RulesUnavailable
        val type = if (opened != null && input.jobType == context.openedType) {
            JsonObject(mapOf("jobType" to (opened["jobType"] ?: JsonNull), "customJobType" to (opened["customJobType"] ?: JsonNull)))
        } else {
            engine.jobTypeStoredFields(input.jobType, context.collection) ?: return JobSaveOutcome.RulesUnavailable
        }
        val postcode = engine.formatPostcodeForSave(input.postcode.trim()) ?: return JobSaveOutcome.RulesUnavailable
        // iOS trims the address lines on a create only (`CreateProjectView`); Edit saves them as typed (`editedJob`).
        val lines = if (creating) Lines(input.addressLine1.trim(), input.addressLine2.trim(), input.townCity.trim(), postcode)
        else Lines(input.addressLine1, input.addressLine2, input.townCity, postcode)
        val siteAddress = if (opened != null && lines == linesOf(opened)) opened.text("siteAddress").orEmpty() else {
            engine.formatSiteAddress(lines.json()) ?: return JobSaveOutcome.RulesUnavailable
        }
        // The manager fields are sent only when the list changed (a create always): an edit that leaves the managers as
        // opened does not rewrite `managerUserIds` from today's accounts. Someone who may not change managers sends none.
        val sendManagers = context.canChangeManagers && (creating || managerIds != context.assigned.map { it.id })
        val managerFields = if (sendManagers) {
            managerFields(managerIds, context.managerRows, context.userRows) ?: return JobSaveOutcome.RulesUnavailable
        } else emptyMap()

        val next = LinkedHashMap<String, JsonElement>()
        next["jobNumber"] = JsonPrimitive(input.jobNumber.trim())
        // iOS trims the site name on a create only (`CreateProjectView`); Edit saves it as typed (`editedJob`).
        next["siteName"] = JsonPrimitive(if (creating) input.siteName.trim() else input.siteName)
        lines.into(next)
        next["siteAddress"] = JsonPrimitive(siteAddress)
        next["client"] = clientMap(client)
        next[START] = JsonPrimitive(startMs)
        next[END] = JsonPrimitive(endMs)
        next["jobType"] = type["jobType"] ?: JsonNull
        next["customJobType"] = type["customJobType"] ?: JsonNull
        next.putAll(managerFields)
        // iOS: a blank description is stored as ''; any other is stored as typed.
        next["description"] = JsonPrimitive(input.description.takeUnless { it.isBlank() }.orEmpty())
        next["usesMapPinForLocation"] = JsonPrimitive(input.usesPin)
        // iOS `orDelete(job.latitude)` and web `buildProjectFirestorePayload` keep a stored point when the job is placed by
        // its address; only the Address / Map pin switch clears it (iOS `applyMutualExclusion`).
        next["latitude"] = input.latitude?.let(::JsonPrimitive) ?: JsonNull
        next["longitude"] = input.longitude?.let(::JsonPrimitive) ?: JsonNull

        val before = opened?.let { openedPayload(it) }
        if (creating) {
            next["isLive"] = JsonPrimitive(true)
            next["organizationId"] = JsonPrimitive(session.organizationId)
            next["hiddenOperativeUserIds"] = JsonArray(emptyList())
            // iOS: the primary manager's name in the legacy `manager` label (web `managerLegacy`), never "Custom".
            input.managers.firstOrNull()?.name?.trim()?.takeIf { it.isNotEmpty() }?.let { next["manager"] = JsonPrimitive(it) }
        }

        var nextFields = JsonObject(next)
        var beforeFields = before
        if (!sendManagers) {
            nextFields = engine.jobWriteWithoutManagerList(nextFields) ?: return JobSaveOutcome.RulesUnavailable
            beforeFields = beforeFields?.let { engine.jobWriteWithoutManagerList(it) ?: return JobSaveOutcome.RulesUnavailable }
        }
        val write = RulebookWrite.fromAnswer(engine.jobWriteFields(beforeFields, nextFields)) ?: return JobSaveOutcome.RulesUnavailable
        val (set, tokens) = withTimestamps(write.set, writer::timestamp)

        return if (creating) {
            val id = newId()
            val path = "organizations/${session.organizationId}/${context.collection}/$id"
            outcome(writer.create(path, set, session.uid, SyncWriteTrigger.USER_ACTION, withMetadata = true, serverTimeFields = listOf("createdAt"), tokens = tokens))
        } else {
            val id = opened!!.text("id") ?: return JobSaveOutcome.RulesUnavailable
            val path = "organizations/${session.organizationId}/${context.collection}/$id"
            val result = writer.update(path, RulebookWrite(set, write.remove), session.uid, SyncWriteTrigger.USER_ACTION, withMetadata = true, tokens = tokens)
            if (result == WriteResult.NothingToWrite) JobSaveOutcome.NothingChanged else outcome(result)
        }
    }

    /** The day's instant: the stored one when the day is as opened, else the organisation-zone midnight of [key]. */
    private suspend fun dayMs(opened: JsonObject?, keyField: String, msField: String, key: String, zone: String): Long? {
        if (opened != null && opened.text(keyField) == key) number(opened[msField])?.toLong()?.let { return it }
        return engine.organizationDayStartMs(key, zone)
    }

    /** `managerIds` / `managerId` / `managerUserIds` as a save writes them (null removes all three when none is left). */
    private suspend fun managerFields(ids: List<String>, managers: List<JsonObject>, users: List<JsonObject>): Map<String, JsonElement>? {
        if (ids.isEmpty()) return mapOf("managerIds" to JsonNull, "managerId" to JsonNull, "managerUserIds" to JsonNull)
        val job = JsonObject(mapOf("managerIds" to JsonArray(ids.map(::JsonPrimitive)), "managerId" to JsonPrimitive(ids.first())))
        val accounts = users.map { row ->
            JsonObject(mapOf("id" to (row["id"] ?: JsonNull), "email" to (row["email"] ?: JsonNull), "isActive" to (row["isActive"] ?: JsonNull)))
        }
        val userIds = engine.jobManagerUserIds(job, managers.map(JobFormData::idEmail), accounts) ?: return null
        return mapOf(
            "managerIds" to JsonArray(ids.map(::JsonPrimitive)),
            "managerId" to JsonPrimitive(ids.first()),
            "managerUserIds" to if (userIds.isEmpty()) JsonNull else JsonArray(userIds.map(::JsonPrimitive)),
        )
    }

    /** The job as opened, in the same shape as the save (iOS `jobDocumentPayload(previous)`), so only changes are written. */
    private fun openedPayload(job: JsonObject): JsonObject {
        val out = LinkedHashMap<String, JsonElement>()
        out["jobNumber"] = job["jobNumber"] ?: JsonPrimitive("")
        out["siteName"] = job["siteName"] ?: JsonPrimitive("")
        linesOf(job).into(out)
        out["siteAddress"] = job["siteAddress"] ?: JsonPrimitive("")
        out["client"] = clientMap(job["client"] as? JsonObject ?: JsonObject(emptyMap()))
        out[START] = job["startMs"] ?: JsonNull
        out[END] = job["endMs"] ?: JsonNull
        out["jobType"] = job["jobType"] ?: JsonNull
        out["customJobType"] = job["customJobType"] ?: JsonNull
        val ids = (job["managerIds"] as? JsonArray).orEmpty()
        out["managerIds"] = if (ids.isEmpty()) JsonNull else JsonArray(ids)
        out["managerId"] = job["managerId"] ?: JsonNull
        val userIds = (job["managerUserIds"] as? JsonArray).orEmpty()
        out["managerUserIds"] = if (userIds.isEmpty()) JsonNull else JsonArray(userIds)
        out["description"] = job["description"]?.takeUnless { it is JsonNull } ?: JsonPrimitive("")
        out["usesMapPinForLocation"] = job["usesMapPinForLocation"] ?: JsonPrimitive(false)
        out["latitude"] = job["latitude"] ?: JsonNull
        out["longitude"] = job["longitude"] ?: JsonNull
        return JsonObject(out)
    }

    /** The day fields of [set] swapped for tokens that become Firestore Timestamps (never a stored number). */
    private fun withTimestamps(set: JsonObject, timestamp: (Long) -> Any): Pair<JsonObject, Map<String, Any?>> {
        val tokens = LinkedHashMap<String, Any?>()
        val out = set.mapValues { (key, value) ->
            if (key != START && key != END) return@mapValues value
            val ms = (value as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull ?: return@mapValues value
            val token = "__job_${key}_${ms}__"
            tokens[token] = timestamp(ms)
            JsonPrimitive(token)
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

    private data class Lines(val line1: String, val line2: String, val town: String, val postcode: String) {
        fun json() = JsonObject(mapOf(
            "addressLine1" to JsonPrimitive(line1),
            "addressLine2" to JsonPrimitive(line2),
            "townCity" to JsonPrimitive(town),
            "postcode" to JsonPrimitive(postcode),
        ))

        fun into(out: MutableMap<String, JsonElement>) {
            out["addressLine1"] = JsonPrimitive(line1)
            out["addressLine2"] = JsonPrimitive(line2)
            out["townCity"] = JsonPrimitive(town)
            out["postcode"] = JsonPrimitive(postcode)
        }
    }

    private fun linesOf(job: JsonObject) = Lines(
        job.text("addressLine1").orEmpty(),
        job.text("addressLine2").orEmpty(),
        job.text("townCity").orEmpty(),
        job.text("postcode").orEmpty(),
    )

    companion object {
        private const val START = "startDate"
        private const val END = "endDate"

        private fun number(value: JsonElement?): Double? = (value as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull

        /** The job's `client` map as both apps store it: id, name, email and phone ('' when none). */
        internal fun clientMap(client: JsonObject) = JsonObject(mapOf(
            "id" to JsonPrimitive(client.text("id").orEmpty()),
            "name" to JsonPrimitive(client.text("name").orEmpty()),
            "email" to JsonPrimitive(client.text("email").orEmpty()),
            "phone" to JsonPrimitive(client.text("phone").orEmpty()),
        ))

        /** The default end day of a new job: iOS adds 30 days to a project's start and 7 to a small works job's. */
        suspend fun defaultEnd(engine: RulebookEngine, today: String, collection: String): String? =
            engine.addCalendarDayKeys(today, if (collection == "smallWorks") 7 else 30)
    }
}
