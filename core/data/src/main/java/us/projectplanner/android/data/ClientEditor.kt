package us.projectplanner.android.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.LateServerAnswer
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.ServerConfirmation
import us.projectplanner.android.data.write.TransactionResult
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.rulebook.CreateDocumentAnswer
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.canDeleteClient
import us.projectplanner.android.rulebook.canOpenClients
import us.projectplanner.android.rulebook.clientCreateDocument
import us.projectplanner.android.rulebook.clientCreatedNotices
import us.projectplanner.android.rulebook.clientEditFields
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import java.util.UUID

/** The boxes of New Client and Edit Client (iOS `CreateClientView` / `EditClientView`), as typed. */
@Serializable
data class ClientInput(val name: String = "", val email: String = "", val phone: String = "", val address: String = "") {
    internal fun json() = JsonObject(mapOf(
        "name" to JsonPrimitive(name), "email" to JsonPrimitive(email), "phone" to JsonPrimitive(phone), "address" to JsonPrimitive(address),
    ))
}

/** What one client save or delete came to. The screen words each one; none of them is a guess. */
sealed interface ClientSave {
    /** The server confirmed it. [id]: the client. */
    data class Saved(val id: String) : ClientSave

    /** Nothing had changed (`clientEditFields`' `changed` false), so nothing was written. */
    data object NothingToSave : ClientSave

    /** Offline: the rulebook says this is online only. [message] is `OFFLINE_ONLINE_ONLY_MESSAGE`. Nothing was written. */
    data class OnlineOnly(val message: String) : ClientSave

    /** No rulebook answer: "Couldn't load the rules — try again". Nothing was written. */
    data object RulesUnavailable : ClientSave

    /** Refused, or it could not be sent; [message] is the rulebook's (no permission, deleted elsewhere) or Firestore's. */
    data class Failed(val message: String) : ClientSave

    /** The server did not answer in time (known issue #128): saved on this phone, waiting. [confirmation]: its late answer. */
    data class WaitingForServer(val confirmation: ServerConfirmation<ClientSave>) : ClientSave
}

/** The client screens' view of [ClientEditor], so their controller is tested with a fake. */
interface ClientEditing {
    /** The phone's connection: [blocked] is asked again when it changes. */
    val connection: StateFlow<Boolean>

    /** Null when a client may be saved now; else why not ([ClientSave.OnlineOnly] or [ClientSave.RulesUnavailable]). */
    suspend fun blocked(): ClientSave?

    /** The id of a client about to be added, made as New Client opens: a second try writes the same client. */
    fun newClientId(): String

    /** New Client. [user]: the signed-in person as `canOpenClients` takes them. */
    suspend fun create(session: Session, user: JsonObject, id: String, input: ClientInput): ClientSave

    /** Edit Client. [opened]: the client's row as the form was filled from it, never one read since. */
    suspend fun edit(session: Session, user: JsonObject, opened: JsonObject, input: ClientInput): ClientSave

    suspend fun delete(session: Session, user: JsonObject, id: String): ClientSave
}

/**
 * New Client, Edit Client and Delete Client (parity A45, RULEBOOK §1, §13, §21, §35, 1.158.0 P561 to P568; iOS
 * `ProjectStore.addClient` / `updateClient` / `deleteClient`), each one document `organizations/{orgId}/clients/{id}`.
 * Online only (`offlineAvailability('clients.save' / 'clients.delete')`).
 *
 * - **Who**: whoever `canOpenClients` lets in adds and edits; `canDeleteClient` (admin level) deletes. The server also
 *   wants the person's home company for a delete, so its refusal keeps the client and is shown as a refusal.
 * - **New**: `clientCreateDocument` written whole, then "New Client Created" to the admins ([ClientCreatedNotices]) once
 *   the server has the client, a late answer included.
 * - **Edit**: `clientEditFields(as opened, typed)`: only what this person changed, as a partial update. An update never
 *   creates a document, so a client deleted meanwhile is refused with `EDIT_OF_MISSING_DOCUMENT_MESSAGE`.
 * - **Delete**: one delete, nothing else. The client's jobs keep the name they were stored with.
 */
class ClientEditor(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val gate: OfflineGate,
    private val online: StateFlow<Boolean>,
    private val notices: ClientCreatedNotices = ClientCreatedNotices.None,
    /** `NEW_DOCUMENT_ID_FORM`: an upper-case UUID, which `clientCreateDocument` checks. */
    private val newId: () -> String = { UUID.randomUUID().toString().uppercase() },
    private val nowMs: () -> Long = System::currentTimeMillis,
) : ClientEditing {
    override val connection: StateFlow<Boolean> get() = online

    override fun newClientId(): String = newId()

    override suspend fun blocked(): ClientSave? = offline(SAVE_ACTION)

    private suspend fun offline(action: String): ClientSave? = when (val answer = gate.gate(action, online.value)) {
        ActionGate.Enabled -> null
        is ActionGate.Disabled -> ClientSave.OnlineOnly(answer.message)
        ActionGate.RulesUnavailable -> ClientSave.RulesUnavailable
    }

    /** [may] first (null: no answer), then whether it can be done offline. */
    private suspend fun stop(may: Boolean?, action: String): ClientSave? = when (may) {
        null -> ClientSave.RulesUnavailable
        false -> noPermission()
        true -> offline(action)
    }

    private suspend fun noPermission(): ClientSave = engine.textConstant(PERMISSION_MESSAGE)?.let(ClientSave::Failed) ?: ClientSave.RulesUnavailable

    override suspend fun create(session: Session, user: JsonObject, id: String, input: ClientInput): ClientSave {
        stop(engine.canOpenClients(user), SAVE_ACTION)?.let { return it }
        val document = when (val answer = engine.clientCreateDocument(input.json(), id, session.organizationId, nowMs())) {
            // Create Client is greyed out without a name, so a refusal is nothing the person can put right.
            null, is CreateDocumentAnswer.Refused -> return ClientSave.RulesUnavailable
            is CreateDocumentAnswer.Ok -> answer.document
        }
        val name = document.set.text("name").orEmpty()
        fun tell() = notices.created(session, document.documentId, name)
        val late = LateServerAnswer()
        val result = writer.createDocument(
            path(session, document.documentId), document, session.uid, SyncWriteTrigger.USER_ACTION, wait = null,
            onSettledAfterTimeout = { error -> late.onSettled(error); if (error == null) tell() },
        )
        if (result == WriteResult.Saved) tell()
        return outcome(document.documentId, result, late, isCreate = true)
    }

    override suspend fun edit(session: Session, user: JsonObject, opened: JsonObject, input: ClientInput): ClientSave {
        stop(engine.canOpenClients(user), SAVE_ACTION)?.let { return it }
        val id = opened.text("id") ?: return ClientSave.RulesUnavailable
        val write = engine.clientEditFields(opened, input.json()) ?: return ClientSave.RulesUnavailable
        if (!write.changed) return ClientSave.NothingToSave
        val late = LateServerAnswer()
        val result = writer.update(
            path(session, id), RulebookWrite(write.set, write.remove), session.uid, SyncWriteTrigger.USER_ACTION,
            withMetadata = true, serverTimeFields = write.serverTimeFields, wait = null, onSettledAfterTimeout = late.onSettled,
        )
        return outcome(id, result, late, isCreate = false)
    }

    override suspend fun delete(session: Session, user: JsonObject, id: String): ClientSave {
        stop(engine.canDeleteClient(user), DELETE_ACTION)?.let { return it }
        val path = path(session, id)
        return when (val result = writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) { delete(path) }) {
            is TransactionResult.Committed -> ClientSave.Saved(id)
            TransactionResult.RulesUnavailable, TransactionResult.NotAllowed -> ClientSave.RulesUnavailable
            is TransactionResult.Failed -> failed(result.message, result.code)
        }
    }

    private suspend fun failed(message: String, code: String?): ClientSave =
        if (code == PERMISSION_DENIED) noPermission() else ClientSave.Failed(message)

    private suspend fun outcome(id: String, result: WriteResult, late: LateServerAnswer, isCreate: Boolean): ClientSave = when (result) {
        WriteResult.Saved -> ClientSave.Saved(id)
        WriteResult.NothingToWrite -> ClientSave.NothingToSave
        WriteResult.PendingSync -> ClientSave.WaitingForServer(ServerConfirmation {
            late.await()?.let { outcome(id, writer.outcomeOf(it, isCreate), late, isCreate) } ?: ClientSave.Saved(id)
        })
        WriteResult.RulesUnavailable, WriteResult.NotAllowed -> ClientSave.RulesUnavailable
        is WriteResult.Refused -> ClientSave.Failed(result.message)
        is WriteResult.Failed -> failed(result.message, result.code)
    }

    companion object {
        /** `OFFLINE_ACTIONS` (1.158.0, P567). */
        const val SAVE_ACTION = "clients.save"
        const val DELETE_ACTION = "clients.delete"
        private const val PERMISSION_MESSAGE = "OFFLINE_SYNC_RESULT_DETAIL_PERMISSION"
        private const val PERMISSION_DENIED = "permission-denied"

        fun path(session: Session, id: String) = "organizations/${session.organizationId}/clients/$id"
    }
}

/** The admins hear of a new client once it is saved. Returns at once and never holds up or fails the save. */
fun interface ClientCreatedNotices {
    fun created(session: Session, clientId: String, name: String)

    companion object {
        val None = ClientCreatedNotices { _, _, _ -> }
    }
}

/**
 * [ClientCreatedNotices] through the rulebook (P564; iOS `NotificationService.notifyClientCreated`): `clientCreatedNotices`
 * gives every row whole (the admins, never the person who added it) and the notice writer every other notice uses
 * ([NoticeRowWriter]) writes each under its own id, so one sent again is the same notice. Best effort, as both other apps:
 * the client stands, and [log] says what did not go (counts and the reason, no names).
 */
class ClientCreatedNotifier(
    private val engine: RulebookEngine,
    private val rosters: NoticeRosterSource,
    private val rows: NoticeRowWriter,
    private val scope: CoroutineScope,
    private val log: (String) -> Unit = {},
) : ClientCreatedNotices {
    override fun created(session: Session, clientId: String, name: String) {
        scope.launch {
            try {
                val sent = send(session, clientId, name)
                if (sent.rulesUnavailable) log("client_created: no rulebook answer; not sent")
                if (sent.notWritten > 0) log("client_created: ${sent.notWritten} not written")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log("client_created: not sent (${e.javaClass.simpleName})")
            }
        }
    }

    suspend fun send(session: Session, clientId: String, name: String): NoticeReport {
        val roster = rosters.roster(session.organizationId) ?: return NoticeReport(notWritten = 1)
        val person = signedInPerson(session)
        val actor = if (person.text("email") != null) person else JsonObject(person + ("email" to (session.email?.let(::JsonPrimitive) ?: JsonNull)))
        val notices = engine.clientCreatedNotices(clientId, name, session.organizationId, actor, roster) ?: return NoticeReport(rulesUnavailable = true)
        return rows.rows(session.organizationId, session.uid, notices, SyncWriteTrigger.USER_ACTION)
    }
}
