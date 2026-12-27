package us.projectplanner.android.data

import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.LateServerAnswer
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.ServerConfirmation
import us.projectplanner.android.data.write.ServerReason
import us.projectplanner.android.data.write.StoredRows
import us.projectplanner.android.data.write.TransactionResult
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.rulebook.OfflineAvailability
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.WholesalerEditContext
import us.projectplanner.android.rulebook.WholesalerFieldsAnswer
import us.projectplanner.android.rulebook.canManageWholesalers
import us.projectplanner.android.rulebook.offlineAvailability
import us.projectplanner.android.rulebook.offlineOnlineOnlyMessage
import us.projectplanner.android.rulebook.parseWholesaler
import us.projectplanner.android.rulebook.taskViewerRole
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.wholesalerFields
import us.projectplanner.android.rulebook.wholesalerWriteFields
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/**
 * One contact as the editor holds it (iOS `WholesalerContact` in `WholesalerEditorSheet`), as typed. Which contacts are
 * saved, the primary and the stored id and `createdAt` are `wholesalerFields`' answer (1.128.0, P68 a), never decided
 * here.
 *
 * @param id the reader's id (stored case, or the one it derived) for a contact read from the firm, a new id for one
 *   added here.
 */
@Serializable
data class WholesalerContactInput(
    val id: String,
    val name: String = "",
    val email: String = "",
    val phone: String = "",
    val isPrimary: Boolean = false,
)

/** The firm as the editor holds it (iOS `WholesalerEditorSheet`'s fields), as typed. */
@Serializable
data class WholesalerInput(
    val name: String = "",
    val trade: String = "",
    val address: String = "",
    val accountNumber: String = "",
    val contacts: List<WholesalerContactInput> = emptyList(),
)

/**
 * The firm being edited as the editor opened it: its document id and [input], the fields the sheet started with. A save
 * is judged against it, never against the stored copy (RULEBOOK §1 "Two people edit one document").
 */
@Serializable
data class WholesalerOpened(val id: String, val input: WholesalerInput)

/** What one wholesaler save or delete came to. The screen words each one; none of them is a guess. */
sealed interface WholesalerSave {
    /** The server confirmed it. */
    data object Saved : WholesalerSave

    /**
     * `wholesalerFields` refused it (no name, or no contact with a name and an email): nothing was written. [message] is
     * the rulebook's words. [contactId]: the contact they are about, one with something typed in it that the save would
     * have left out beside the complete ones; null when they are about the firm.
     */
    data class Incomplete(val message: String, val contactId: String? = null) : WholesalerSave

    /** Nothing had changed, so nothing was written (RULEBOOK §1 "Never re-save what you didn't change"). */
    data object NothingToSave : WholesalerSave

    /** The server did not confirm in time; Firestore holds the write and sends it. */
    data object PendingSync : WholesalerSave

    /** Offline: the rulebook says this is online only. [message] is `OFFLINE_ONLINE_ONLY_MESSAGE`. Nothing was written. */
    data class OnlineOnly(val message: String) : WholesalerSave

    /** No rulebook answer: "Couldn't load the rules — try again". Nothing was written. */
    data object RulesUnavailable : WholesalerSave

    /**
     * The server refused it or it could not be sent; [message] is in the rulebook's words (deleted elsewhere). [server]: it is
     * only why, so where no title says what was not saved that comes first ([failureWords]).
     */
    data class Failed(val message: String, val server: ServerReason? = null) : WholesalerSave

    /**
     * The server did not answer within `FirestoreWriter.SERVER_ANSWER_LIMIT_MILLIS` (known issue #128): saved on this
     * phone, waiting for the server; the sheet stays. [confirmation] gives [Saved] or [Failed] when it answers.
     */
    data class WaitingForServer(val confirmation: ServerConfirmation<WholesalerSave>) : WholesalerSave
}

/** The wholesaler screens' view of [WholesalerEditor], so their controller is tested with a fake. */
interface WholesalerEditing {
    /** The phone's connection: [blocked] is asked again when it changes. */
    val connection: StateFlow<Boolean>
    /** `canManageWholesalers` for the signed-in person: whether "+", Add wholesaler, Edit and Delete show. Null without an answer. */
    suspend fun mayManage(session: Session): Boolean?
    suspend fun blocked(): WholesalerSave?
    /**
     * The stored `contacts` of firm [id] exactly as stored (the server copy, else this phone's), for [formCheck]: the
     * same rows [save] passes to `wholesalerFields`, so the sheet and the save ask the same question. [JsonNull] when
     * the firm or its contacts are not stored; null when the document could not be read.
     */
    suspend fun storedContacts(session: Session, id: String): JsonElement?
    /**
     * Whether Save may be pressed for what is typed (`wholesalerFields`' form check, iOS `canSave`): null when it may,
     * [WholesalerSave.Incomplete] with the rulebook's words when not, [WholesalerSave.RulesUnavailable] without an
     * answer. [storedContacts] are [WholesalerEditing.storedContacts]' rows for the firm being edited, [opened] (both
     * null for a new one).
     */
    suspend fun formCheck(opened: WholesalerOpened?, input: WholesalerInput, storedContacts: JsonElement?): WholesalerSave?
    /** `WHOLESALER_CONTACT_REQUIRED_MESSAGE`: what the sheet says while it has no contact; null without an answer. */
    suspend fun contactRequiredMessage(): String?
    /** A new contact's id (iOS `WholesalerContact()`'s `UUID()`). */
    fun newContactId(): String
    /** [opened] null: Add Wholesaler; otherwise Edit Wholesaler of that firm, as the editor opened it. */
    suspend fun save(session: Session, opened: WholesalerOpened?, input: WholesalerInput): WholesalerSave
    suspend fun delete(session: Session, id: String): WholesalerSave
    /** The contact the rulebook makes primary for [contacts] (`parseWholesalerDocument`); null without an answer or contacts. */
    suspend fun primaryContactId(contacts: List<WholesalerContactInput>): String?
}

/**
 * The wholesaler editor's writes (parity A51; iOS `WholesalerEditorSheet.save` / `deleteWholesaler` →
 * `FirebaseBackend.saveWholesaler` / `deleteWholesaler`): Add Wholesaler, Edit Wholesaler and Delete Wholesaler, each
 * one document `organizations/{orgId}/wholesalers/{id}`.
 *
 * - **Who**: `canManageWholesalers(taskViewerRole(users/{uid}))` (1.128.0, P256: admins, and managers outside
 *   operative mode, as web `firestore.rules` `isOrgManagerOrAdmin`). Asked before every write and by the screens before
 *   showing "+", Add wholesaler, Edit and Delete; never a Kotlin role check. iOS asks nothing yet (known issue #165).
 * - **Offline**: `offlineAvailability('wholesalers.save')` / `('wholesalers.delete')`: both listed online only in
 *   1.128.0 (P71, P255); iOS reads the server copy first (`writeOperationsDocument`), so it cannot save offline either.
 * - **The fields**: `wholesalerFields(typed, stored contacts as stored, { nowIso })` (1.128.0, P68 a): the form check
 *   (its words when refused), which contacts are kept, the primary, each contact's stored id and `createdAt` (now for a
 *   new one) and the fields another app wrote on a stored contact. An edit also gives the firm as the editor opened it,
 *   its id and the stored primary contact (1.174.0, RULEBOOK §1 "Two people edit one document"): only the boxes this
 *   person changed are written, so what a colleague saved meanwhile stays. `id` is the document's id, as iOS writes it.
 *   Then `wholesalerWriteFields(stored, next)`: only what changed, the contacts with the primary together.
 * - **No contact is lost without a word**: `wholesalerFields` drops a contact without a name or an email beside complete
 *   ones, so the save asks it about each typed contact alone and is refused, naming the contact, when one would go (web
 *   `wholesalerContactRefusal`, 1.203.0). A row left wholly empty is dropped.
 * - **New firm**: `wholesalerWriteFields(null, next).set` written whole on a new id ([FirestoreWriter.create]) with
 *   `writeMetadataFields(uid, 'android')`, the server `updatedAt` and the server `createdAt` (iOS writes the phone's time).
 * - **Edit**: one transaction, as the website: the stored document read, the rulebook asked, then a partial update with
 *   the write metadata, so nothing a colleague saves in between is written over. No answer writes nothing. A missing
 *   document is refused with the rulebook's `EDIT_OF_MISSING_DOCUMENT_MESSAGE`, never re-created (RULEBOOK 1.9.0, web
 *   `missing: 'refuse'`; iOS re-creates it: known issue #165).
 * - **A contact's `createdAt`** is a Firestore Timestamp, as iOS writes it: a stored contact keeps its stored one, a new
 *   contact gets this phone's time (iOS `WholesalerContact.createdAt = Date()`). Any other Timestamp stored on a contact
 *   is written back as one ([StoredRows]).
 * - **Delete**: one delete in a transaction holding only it (iOS `DocumentReference.delete()`).
 *
 * @param online the phone's connection ([us.projectplanner.android.data.offline.Connectivity.isOnline]).
 * @param nowMs the instant a new contact is added (epoch milliseconds; no zone is involved).
 */
class WholesalerEditor(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val reader: DocumentReader,
    private val online: StateFlow<Boolean>,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    private val nowMs: () -> Long = System::currentTimeMillis,
) : WholesalerEditing {
    override val connection: StateFlow<Boolean> get() = online

    override fun newContactId(): String = newId()

    override suspend fun contactRequiredMessage(): String? = engine.textConstant("WHOLESALER_CONTACT_REQUIRED_MESSAGE")

    override suspend fun mayManage(session: Session): Boolean? {
        val role = engine.taskViewerRole(session.userDocument) ?: return null
        return engine.canManageWholesalers(role)
    }

    override suspend fun storedContacts(session: Session, id: String): JsonElement? =
        when (val read = reader.serverThenCache(path(session, id))) {
            is DocumentRead.Found -> FirestoreJson.document(read.data)[CONTACTS] ?: JsonNull
            DocumentRead.Missing -> JsonNull
            is DocumentRead.Failed -> null
        }

    override suspend fun formCheck(opened: WholesalerOpened?, input: WholesalerInput, storedContacts: JsonElement?): WholesalerSave? {
        // The primary contact says nothing about whether it may be saved, so the check does not read it.
        val answer = fields(opened, input, storedContacts, storedPrimaryContactId = null) ?: return WholesalerSave.RulesUnavailable
        return answer.error?.let { WholesalerSave.Incomplete(it) }
    }

    private suspend fun fields(
        opened: WholesalerOpened?, input: WholesalerInput, storedContacts: JsonElement?, storedPrimaryContactId: JsonElement?,
    ): WholesalerFieldsAnswer? = engine.wholesalerFields(
        input.json(), storedContacts, DailyOverviewInput.iso(nowMs()),
        opened?.let { WholesalerEditContext(it.id, it.input.json(), storedPrimaryContactId) },
    )

    /** The sheet as typed (or as opened): nothing trimmed, dropped or picked here (`wholesalerFields` does it). */
    private fun WholesalerInput.json() = JsonObject(mapOf(
        "name" to JsonPrimitive(name),
        "trade" to JsonPrimitive(trade),
        "address" to JsonPrimitive(address),
        "accountNumber" to JsonPrimitive(accountNumber),
        "contacts" to JsonArray(contacts.map { c ->
            JsonObject(mapOf(
                "id" to JsonPrimitive(c.id), "name" to JsonPrimitive(c.name), "email" to JsonPrimitive(c.email),
                "phone" to JsonPrimitive(c.phone), "isPrimary" to JsonPrimitive(c.isPrimary),
            ))
        }),
    ))

    /** Who may, then whether it may be done now. */
    private suspend fun gate(session: Session, action: String): WholesalerSave? {
        when (mayManage(session)) {
            null -> return WholesalerSave.RulesUnavailable
            // Said no between opening and saving: the rulebook's "you no longer have permission" words.
            false -> return WholesalerSave.Failed(engine.textConstant(PERMISSION_MESSAGE) ?: return WholesalerSave.RulesUnavailable)
            true -> Unit
        }
        return blocked(action)
    }

    /** Null when a save may be made now; otherwise why not ([WholesalerSave.OnlineOnly] offline, or no answer). */
    override suspend fun blocked(): WholesalerSave? = blocked(SAVE_ACTION)

    private suspend fun blocked(action: String): WholesalerSave? {
        val availability = engine.offlineAvailability(action) ?: return WholesalerSave.RulesUnavailable
        if (availability == OfflineAvailability.ALLOWED_OFFLINE || online.value) return null
        return WholesalerSave.OnlineOnly(engine.offlineOnlineOnlyMessage() ?: return WholesalerSave.RulesUnavailable)
    }

    override suspend fun primaryContactId(contacts: List<WholesalerContactInput>): String? {
        val draft = JsonObject(mapOf(
            "name" to JsonPrimitive(DRAFT_NAME),
            "contacts" to JsonArray(contacts.map { c ->
                JsonObject(mapOf(
                    "id" to JsonPrimitive(c.id), "name" to JsonPrimitive(c.name), "email" to JsonPrimitive(c.email),
                    "isPrimary" to JsonPrimitive(c.isPrimary),
                ))
            }),
        ))
        return (engine.parseWholesaler(DRAFT_ID, draft)?.get(PRIMARY_CONTACT) as? JsonPrimitive)?.takeIf { it.isString }?.content
    }

    override suspend fun save(session: Session, opened: WholesalerOpened?, input: WholesalerInput): WholesalerSave {
        gate(session, SAVE_ACTION)?.let { return it }
        return if (opened == null) add(session, input) else edit(session, opened, input)
    }

    /** What `wholesalerFields` and `wholesalerWriteFields` make of a save: the write, or why it is refused. */
    private class Built(val write: RulebookWrite? = null, val tokens: Map<String, Any?> = emptyMap(), val refused: WholesalerSave.Incomplete? = null)

    /** Something is typed in it: the row is not one left empty. */
    private val WholesalerContactInput.typedIn: Boolean get() = name.isNotBlank() || email.isNotBlank() || phone.isNotBlank()

    /**
     * The write of [input] on [stored] (null: a new firm), each contact's time a Firestore Timestamp made by [timestamp],
     * a stored one exactly as it was. Null without a rulebook answer.
     */
    private suspend fun build(
        docId: String, opened: WholesalerOpened?, input: WholesalerInput, stored: JsonObject?, timestamp: (seconds: Long, nanoseconds: Int) -> Any,
    ): Built? {
        // The stored contacts exactly as stored, so a field another app wrote on one is kept (RULEBOOK §28).
        val answer = fields(opened, input, stored?.get(CONTACTS), stored?.get(PRIMARY_CONTACT)) ?: return null
        answer.error?.let { return Built(refused = WholesalerSave.Incomplete(it)) }
        for (contact in input.contacts.filter { it.typedIn }) {
            val alone = fields(opened, input.copy(contacts = listOf(contact)), stored?.get(CONTACTS), stored?.get(PRIMARY_CONTACT)) ?: return null
            alone.error?.let { return Built(refused = WholesalerSave.Incomplete(it, contact.id)) }
        }
        val fields = answer.fields ?: return null
        val contacts = storedTimes(fields[CONTACTS], answer.contactTimestampFields) ?: return null
        val next = JsonObject(fields + mapOf("id" to JsonPrimitive(docId), CONTACTS to contacts))
        val write = RulebookWrite.fromAnswer(engine.wholesalerWriteFields(stored, next)) ?: return null
        val (set, tokens) = StoredRows.tokenized(write.set, timestamp)
        return Built(RulebookWrite(set as? JsonObject ?: return null, write.remove), tokens)
    }

    private suspend fun add(session: Session, input: WholesalerInput): WholesalerSave {
        val docId = newId()
        val built = build(docId, null, input, null) { seconds, nanos -> writer.timestamp(seconds * 1_000 + nanos / 1_000_000) }
            ?: return WholesalerSave.RulesUnavailable
        built.refused?.let { return it }
        val write = built.write ?: return WholesalerSave.RulesUnavailable
        val late = LateServerAnswer()
        // iOS awaits `setData`: the answer is the server's, at most 15 s here, then the sheet waits (#128).
        val result = writer.create(
            path = path(session, docId), fields = write.set, uid = session.uid, trigger = SyncWriteTrigger.USER_ACTION, withMetadata = true,
            serverTimeFields = listOf(CREATED_AT), tokens = built.tokens, wait = null, onSettledAfterTimeout = late.onSettled,
        )
        if (result != WriteResult.PendingSync) return outcome(result)
        return WholesalerSave.WaitingForServer(ServerConfirmation { late.await()?.let { outcome(writer.outcomeOf(it, true)) } ?: WholesalerSave.Saved })
    }

    private suspend fun edit(session: Session, opened: WholesalerOpened, input: WholesalerInput): WholesalerSave {
        val path = path(session, opened.id)
        // Firestore may run the body again after a commit whose answer was lost: nothing is left to write then, and it is saved.
        val wrote = AtomicBoolean(false)
        val result = writer.transaction<WholesalerSave>(session.uid, SyncWriteTrigger.USER_ACTION) {
            val stored = read(path) ?: return@transaction WholesalerSave.Failed(engine.textConstant(MISSING_MESSAGE) ?: noAnswer())
            val built = build(opened.id, opened, input, stored) { seconds, nanos -> timestamp(seconds, nanos) } ?: noAnswer()
            built.refused?.let { return@transaction it }
            val write = built.write ?: noAnswer()
            if (!write.isEmpty) wrote.set(true)
            update(path, write, withMetadata = true, tokens = built.tokens)
            if (wrote.get()) WholesalerSave.Saved else WholesalerSave.NothingToSave
        }
        return when (result) {
            is TransactionResult.Committed -> result.value
            TransactionResult.RulesUnavailable, TransactionResult.NotAllowed -> WholesalerSave.RulesUnavailable
            is TransactionResult.Failed -> WholesalerSave.Failed(result.message, result.server)
        }
    }

    override suspend fun delete(session: Session, id: String): WholesalerSave {
        gate(session, DELETE_ACTION)?.let { return it }
        val path = path(session, id)
        return when (val result = writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) { delete(path) }) {
            is TransactionResult.Committed -> WholesalerSave.Saved
            TransactionResult.RulesUnavailable, TransactionResult.NotAllowed -> WholesalerSave.RulesUnavailable
            is TransactionResult.Failed -> WholesalerSave.Failed(result.message, result.server)
        }
    }

    /**
     * `wholesalerFields`' contacts with each number in a field it names in `contactTimestampFields` (epoch milliseconds) in
     * the stored Timestamp shape `{ seconds, nanoseconds }` ([storedTime]), so `wholesalerWriteFields` compares them with
     * the stored ones as moments and [StoredRows] writes them as Timestamps. Any other value, and any row that is not a
     * contact, came back as it is stored (a contact a colleague added meanwhile) and stays so, as the website keeps it.
     * Plain conversion, no rule. Null when the contacts are not a list.
     */
    private fun storedTimes(contacts: JsonElement?, timestampFields: List<String>): JsonArray? {
        val rows = contacts as? JsonArray ?: return null
        return JsonArray(rows.map { row ->
            val contact = row as? JsonObject ?: return@map row
            JsonObject(contact.mapValues { (key, value) ->
                val ms = if (key in timestampFields) (value as? JsonPrimitive)?.takeUnless { it.isString }?.let { it.longOrNull ?: it.content.toDoubleOrNull()?.toLong() } else null
                if (ms == null) value else storedTime(ms)
            })
        })
    }

    /** [ms] in the stored shape [FirestoreJson] reads a Timestamp as, so a new contact's time is converted like a stored one. */
    private fun storedTime(ms: Long) = JsonObject(mapOf(
        "seconds" to JsonPrimitive(Math.floorDiv(ms, 1_000L)),
        "nanoseconds" to JsonPrimitive(Math.floorMod(ms, 1_000L) * 1_000_000L),
    ))

    private fun outcome(result: WriteResult): WholesalerSave = when (result) {
        WriteResult.Saved -> WholesalerSave.Saved
        WriteResult.NothingToWrite -> WholesalerSave.NothingToSave
        WriteResult.PendingSync -> WholesalerSave.PendingSync
        WriteResult.RulesUnavailable, WriteResult.NotAllowed -> WholesalerSave.RulesUnavailable
        is WriteResult.Refused -> WholesalerSave.Failed(result.message)
        is WriteResult.Failed -> WholesalerSave.Failed(result.message, result.server)
    }

    companion object {
        /** Online only in the rulebook's `OFFLINE_ACTIONS` (1.128.0, P71, P255). */
        const val SAVE_ACTION = "wholesalers.save"
        const val DELETE_ACTION = "wholesalers.delete"
        private const val CONTACTS = "contacts"
        private const val PRIMARY_CONTACT = "primaryContactId"
        private const val CREATED_AT = "createdAt"
        private const val MISSING_MESSAGE = "EDIT_OF_MISSING_DOCUMENT_MESSAGE"
        private const val PERMISSION_MESSAGE = "OFFLINE_SYNC_RESULT_DETAIL_PERMISSION"
        /** The draft the reader is asked about for the primary contact only (a document id and a name it needs). */
        private const val DRAFT_ID = "draft"
        private const val DRAFT_NAME = "draft"

        fun path(session: Session, id: String) = "organizations/${session.organizationId}/wholesalers/$id"
    }
}
