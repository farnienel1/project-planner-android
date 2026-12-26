package us.projectplanner.android.rulebook

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// Who may open Clients and Job types (RULEBOOK §35, 1.141.0, Android P36; web `lib/canonical/navigationPages.ts`). They
// are pages of the menu and + New, not of the tab bar, so they are not in `navigationPages`. iOS still has its own
// Swift gates (`MainMenuCatalog`: `!isOperativeMode()` for Clients, `hasAdminAccess()` for Job types); the rulebook says
// "as both apps already did". Kotlin only passes the person in and returns the answer.
//
// What the two pages list and write (1.158.0, P561 to P568; web `lib/canonical/clients.ts`, `operationsDocuments.ts`).
// iOS has no wrapper for these yet: its twins are Swift, `ProjectStore.addClient` / `updateClient` / `deleteClient` /
// `addJobType` / `removeJobType`, `ClientsView`, `ClientDetailsView.clientProjects` and `notifyClientCreated`.
// Why a typed job type may not be added is 1.175.0 (P655); its Swift twin is `AddJobTypeView.addJobType`.

private fun gateArgs(user: JsonObject?, profileLoading: Boolean) =
    JsonArray(listOf(user ?: JsonNull, JsonObject(mapOf("profileLoading" to JsonPrimitive(profileLoading)))))

private fun RuleAnswer.boolean(): Boolean? =
    (valueOrNull() as? JsonPrimitive)?.takeUnless { it.isString }?.content?.toBooleanStrictOrNull()

/**
 * `canOpenClients(user, { profileLoading })`: everyone above operative level, and not refused while the person is not
 * known yet ([user] null, or [profileLoading]). [user] is the users document as the menu passes it to `navigationPages`
 * (with `organizationSuperAdmin`). Null without an answer.
 */
suspend fun RulebookEngine.canOpenClients(user: JsonObject?, profileLoading: Boolean = false): Boolean? =
    call("canOpenClients", gateArgs(user, profileLoading)).boolean()

/**
 * `canOpenJobTypes(user, { profileLoading })`: admin level only, never before the person is known. Null without an
 * answer. (Who may write `settings/jobTypes` is the security rules', not this.)
 */
suspend fun RulebookEngine.canOpenJobTypes(user: JsonObject?, profileLoading: Boolean = false): Boolean? =
    call("canOpenJobTypes", gateArgs(user, profileLoading)).boolean()

/**
 * `canDeleteClient(user)` (1.158.0, P565): the Delete client button and the delete itself: admin level, never before the
 * person is known. The server also needs this to be the person's home company, so it can still refuse. [user] as in
 * [canOpenClients]. Null without an answer. iOS has no gate: `EditClientView` offers Delete to whoever opens it.
 */
suspend fun RulebookEngine.canDeleteClient(user: JsonObject?): Boolean? =
    call("canDeleteClient", JsonArray(listOf(user ?: JsonNull))).boolean()

/** `clientsListOrder(clients)` (P568): the Clients list and every list a client is picked from. [parseClients] rows. */
suspend fun RulebookEngine.clientsListOrder(clients: List<JsonObject>): List<JsonObject>? =
    call("clientsListOrder", JsonArray(listOf(JsonArray(clients)))).valueOrNull().rows()

/**
 * `clientJobs(client, jobs, viewer, context)` (P561): the projects, then the small works, on a client's page: theirs by
 * client id, and only the ones this viewer sees in the job lists. [jobs] are `parseJobDocument` rows with `collection`,
 * [viewer] and [context] as `visibleJobs` takes them. iOS does not call it: `ClientDetailsView.clientProjects` filters in
 * Swift, over the once-each list, so it shows a job stored in both collections once (known issue #842).
 */
suspend fun RulebookEngine.clientJobs(client: JsonObject, jobs: List<JsonObject>, viewer: JsonObject, context: JsonObject): List<JsonObject>? =
    call("clientJobs", JsonArray(listOf(client, JsonArray(jobs), viewer, context))).valueOrNull().rows()

/**
 * `clientCreateDocument(form, { id, organizationId, createdAtMs })` (P562): a new `clients/{id}` in the
 * create-document form. [form] holds the boxes the screen has (`name`, `email`, `phone`, `address`); [id] is a new
 * document id ([isNewDocumentIdForm]). Refused with `missing_name` and the like. iOS: `ProjectStore.addClient`.
 */
suspend fun RulebookEngine.clientCreateDocument(form: JsonObject, id: String, organizationId: String, createdAtMs: Long): CreateDocumentAnswer? =
    readCreateDocumentAnswer(
        CreateDocumentBuilder.CLIENT,
        call(CreateDocumentBuilder.CLIENT, JsonArray(listOf(form, JsonObject(mapOf(
            "id" to JsonPrimitive(id), "organizationId" to JsonPrimitive(organizationId), "createdAtMs" to JsonPrimitive(createdAtMs),
        ))))).valueOrNull(),
    )

/** What an edited client writes ([clientEditFields]). [changed] false: nothing changed, write nothing. */
data class ClientEditFields(val set: JsonObject, val remove: List<String>, val serverTimeFields: List<String>, val changed: Boolean)

/**
 * `clientEditFields(opened, form)` (P563): only what this person changed. [opened] is the client the boxes were
 * filled from when the form opened, never the client as it is when Save is pressed. iOS: `ProjectStore.updateClient`.
 */
suspend fun RulebookEngine.clientEditFields(opened: JsonObject, form: JsonObject): ClientEditFields? {
    val answer = call("clientEditFields", JsonArray(listOf(opened, form))).valueOrNull() as? JsonObject ?: return null
    return ClientEditFields(
        set = answer["set"] as? JsonObject ?: return null,
        remove = answer["remove"].names() ?: return null,
        serverTimeFields = answer["serverTimeFields"].names() ?: return null,
        changed = (answer["changed"] as? JsonPrimitive)?.takeUnless { it.isString }?.content?.toBooleanStrictOrNull() ?: return null,
    )
}

/**
 * `clientCreatedNotices({ id, name }, { organizationId, actor, roster })` (P564): "New Client Created" to the admins,
 * whole inbox rows, never one for [actor] (their `users` row with `id`). [roster]: `users` rows. iOS:
 * `NotificationService.notifyClientCreated`.
 */
suspend fun RulebookEngine.clientCreatedNotices(id: String, name: String, organizationId: String, actor: JsonObject, roster: List<JsonObject>): List<JsonObject>? =
    call("clientCreatedNotices", JsonArray(listOf(
        JsonObject(mapOf("id" to JsonPrimitive(id), "name" to JsonPrimitive(name))),
        JsonObject(mapOf("organizationId" to JsonPrimitive(organizationId), "actor" to actor, "roster" to JsonArray(roster))),
    ))).valueOrNull().rows()

/**
 * `jobTypesRecoveredFromJobs(documents)` (P566): the job type names still on the organisation's jobs, for
 * [mergeJobTypeCatalogues]. [documents] are the stored `projects` and `smallWorks` documents, never the readers' rows,
 * which drop the older fields. iOS: `ProjectStore.jobTypesRecoveredFromWorks`.
 */
suspend fun RulebookEngine.jobTypesRecoveredFromJobs(documents: List<StoredDocument>): List<String>? =
    call("jobTypesRecoveredFromJobs", JsonArray(listOf(JsonArray(documents.map {
        JsonObject(mapOf("id" to JsonPrimitive(it.id), "data" to it.data))
    })))).valueOrNull().names()

/**
 * `jobTypeNameRefusal(typed, shown)` (1.175.0, P655): why a typed job type may not be added, or `Answered(null)` when it
 * may. [shown]: the names the page shows ([mergeJobTypeCatalogues]: stored, on a job, or a default), so one that is only a
 * default is refused too. The same name in other letters ("cat a") is not refused here: [jobTypesChangeWriteFields] then
 * has nothing to write when it is stored already. iOS has no wrapper yet: `AddJobTypeView.addJobType` has the same two
 * checks and words in Swift.
 */
suspend fun RulebookEngine.jobTypeNameRefusal(typed: String, shown: List<String>): Answered<String>? {
    val answer = call("jobTypeNameRefusal", JsonArray(listOf(JsonPrimitive(typed), JsonArray(shown.map(::JsonPrimitive))))).valueOrNull() ?: return null
    if (answer is JsonNull) return Answered(null)
    return (answer as? JsonPrimitive)?.takeIf { it.isString }?.content?.let { Answered(it) }
}

/** `jobTypeDeleteRefusal`'s answer: why a job type stays, as the alert's [title] and [message]. */
data class JobTypeStays(val title: String, val message: String)

/**
 * `jobTypeDeleteRefusal(name, onJobs)` (1.197.0, point 132): why a job type is not deleted, a standard one or one a job still
 * has, or `Answered(null)` when it can be. [onJobs]: [jobTypesRecoveredFromJobs] of the jobs as they are now. iOS:
 * `jobTypeStays` (`Rulebook+OperationsDocuments.swift`).
 */
suspend fun RulebookEngine.jobTypeDeleteRefusal(name: String, onJobs: List<String>): Answered<JobTypeStays>? {
    val answer = call("jobTypeDeleteRefusal", JsonArray(listOf(JsonPrimitive(name), JsonArray(onJobs.map(::JsonPrimitive))))).valueOrNull() ?: return null
    if (answer is JsonNull) return Answered(null)
    val stays = answer as? JsonObject ?: return null
    return Answered(JobTypeStays(stays.text("title") ?: return null, stays.text("message") ?: return null))
}

/** What a job type save writes: [Change] to `settings/jobTypes`, or [Nothing] when the stored list stays as it is. */
sealed interface JobTypesWrite {
    data object Nothing : JobTypesWrite
    data class Change(val set: JsonObject) : JobTypesWrite
}

/**
 * `jobTypesChangeWriteFields(stored, { add, remove })` (1.10.0, P567): the stored names ([parseJobTypesDocument]) with
 * [add] in and [remove] out, `jobTypes` alone. Names only found on jobs are never saved unless somebody adds one. iOS:
 * `ProjectStore.addJobType` / `removeJobType`. Null without an answer.
 */
suspend fun RulebookEngine.jobTypesChangeWriteFields(stored: List<String>, add: List<String> = emptyList(), remove: List<String> = emptyList()): JobTypesWrite? {
    fun list(names: List<String>) = JsonArray(names.map(::JsonPrimitive))
    val change = JsonObject(mapOf("add" to list(add), "remove" to list(remove)))
    val answer = (call("jobTypesChangeWriteFields", JsonArray(listOf(list(stored), change))) as? RuleAnswer.Value ?: return null).json
    if (answer is JsonNull) return JobTypesWrite.Nothing
    return JobTypesWrite.Change((answer as? JsonObject)?.get("set") as? JsonObject ?: return null)
}

private fun JsonElement?.rows(): List<JsonObject>? = (this as? JsonArray)?.map { it as? JsonObject ?: return null }

private fun JsonElement?.names(): List<String>? = (this as? JsonArray)?.map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: return null }
