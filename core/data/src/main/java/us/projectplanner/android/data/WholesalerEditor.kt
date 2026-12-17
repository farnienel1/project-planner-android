package us.projectplanner.android.data

import kotlinx.coroutines.flow.StateFlow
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
import us.projectplanner.android.data.write.TransactionResult
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.rulebook.OfflineAvailability
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.mergeStoredRows
import us.projectplanner.android.rulebook.offlineAvailability
import us.projectplanner.android.rulebook.offlineOnlineOnlyMessage
import us.projectplanner.android.rulebook.parseWholesaler
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.wholesalerWriteFields
import java.util.UUID

/**
 * One contact as the editor holds it (iOS `WholesalerContact` in `WholesalerEditorSheet`), as typed.
 *
 * @param id the reader's id (stored case, or the one it derived) for a contact read from the firm, a new id for one
 *   added here.
 * @param idStored the reader's `idStored`: the stored row has this id, so `mergeStoredRows` lays the contact over it and
 *   its stored `createdAt` and any field another app wrote on it are kept.
 * @param createdAtMs the reader's `createdAtMs` for a contact read from the firm; null for one added here (stamped now).
 */
data class WholesalerContactInput(
    val id: String,
    val name: String = "",
    val email: String = "",
    val phone: String = "",
    val isPrimary: Boolean = false,
    val idStored: Boolean = false,
    val createdAtMs: Long? = null,
) {
    /**
     * Named and with an email: the contacts iOS and web save (`WholesalerEditorSheet.save`, web `WholesalerEditor.submit`
     * filter the others out). A form check both apps make on their screens with no rulebook export yet (web proposal
     * P68(a) `wholesalerFields`), so the editor is switched off until P68 ships (`WholesalerEditFlags.ENABLED`).
     */
    val complete: Boolean get() = name.isNotBlank() && email.isNotBlank()
}

/** The firm as the editor holds it (iOS `WholesalerEditorSheet`'s fields), as typed. */
data class WholesalerInput(
    val name: String = "",
    val trade: String = "",
    val address: String = "",
    val accountNumber: String = "",
    val contacts: List<WholesalerContactInput> = emptyList(),
) {
    /**
     * Save may be pressed: a name and at least one complete contact (iOS `canSave`, web `canSave`; "Add at least one
     * contact with name and email."). The same form check as [WholesalerContactInput.complete] (web proposal P68(a)).
     */
    val canSave: Boolean get() = name.isNotBlank() && contacts.any { it.complete }
}

/** What one wholesaler save or delete came to. The screen words each one; none of them is a guess. */
sealed interface WholesalerSave {
    /** The server confirmed it. */
    data object Saved : WholesalerSave

    /** No name, or no contact with a name and an email: nothing was written. The screen words it. */
    data object Incomplete : WholesalerSave

    /** Nothing had changed, so nothing was written (RULEBOOK §1 "Never re-save what you didn't change"). */
    data object NothingToSave : WholesalerSave

    /** The server did not confirm in time; Firestore holds the write and sends it. */
    data object PendingSync : WholesalerSave

    /** Offline: the rulebook says this is online only. [message] is `OFFLINE_ONLINE_ONLY_MESSAGE`. Nothing was written. */
    data class OnlineOnly(val message: String) : WholesalerSave

    /** No rulebook answer: "Couldn't load the rules — try again". Nothing was written. */
    data object RulesUnavailable : WholesalerSave

    /** The server refused it or it could not be sent; [message] is Firestore's or the rulebook's (deleted elsewhere). */
    data class Failed(val message: String) : WholesalerSave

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
    suspend fun blocked(): WholesalerSave?
    /** A new contact's id (iOS `WholesalerContact()`'s `UUID()`). */
    fun newContactId(): String
    /** [id] null: Add Wholesaler; otherwise Edit Wholesaler of that stored firm. */
    suspend fun save(session: Session, id: String?, input: WholesalerInput): WholesalerSave
    suspend fun delete(session: Session, id: String): WholesalerSave
    /** The contact the rulebook makes primary for [contacts] (`parseWholesalerDocument`); null without an answer or contacts. */
    suspend fun primaryContactId(contacts: List<WholesalerContactInput>): String?
}

/**
 * The wholesaler editor's writes (parity A51; iOS `WholesalerEditorSheet.save` / `deleteWholesaler` →
 * `FirebaseBackend.saveWholesaler` / `deleteWholesaler`): Add Wholesaler, Edit Wholesaler and Delete Wholesaler, each
 * one document `organizations/{orgId}/wholesalers/{id}`.
 *
 * - **Who**: no rulebook check, as iOS (whoever reaches the Wholesalers page sees "+" and Edit); web `firestore.rules`
 *   allows the write to managers and admins (`isOrgManagerOrAdmin`) and Firestore's refusal is shown as it comes.
 * - **Offline**: `offlineAvailability('wholesalers.save')` / `('wholesalers.delete')`. The rulebook lists neither, so it
 *   answers `onlineOnly` (its answer for an unknown id); iOS reads the server copy first (`writeOperationsDocument`), so
 *   it cannot save offline either. Web proposal P71 lists `wholesalers.save`; P255 adds `wholesalers.delete`.
 * - **Which contacts**: the complete ones ([WholesalerContactInput.complete], as iOS and web; P68(a)).
 * - **Switched off** until web proposal P68(a) ships `wholesalerFields` (the form check, which contacts, the primary,
 *   the stored rows): no screen reaches this while `WholesalerEditFlags.ENABLED` is false (known issue #165).
 * - **Primary**: `parseWholesalerDocument` over what was typed decides it (the contact flagged, else the first), as
 *   iOS `ensurePrimary` does; each contact's `isPrimary` and `primaryContactId` are the reader's answer.
 * - **The fields**: as iOS `wholesalerPayload`: `id`, `name` trimmed, `trade` / `address` / `accountNumber` trimmed or
 *   null when blank, `contacts` (`id`, `name`, `email`, `isPrimary`, `phone` trimmed or '' when cleared, `createdAt`)
 *   laid over the stored rows with `mergeStoredRows`, `primaryContactId`. Then `wholesalerWriteFields(stored, next)`:
 *   only what changed, the contacts with the primary together.
 * - **New firm**: `wholesalerWriteFields(null, next).set` written whole on a new id ([FirestoreWriter.create]) with
 *   `writeMetadataFields(uid, 'android')`, the server `updatedAt` and the server `createdAt` (iOS writes the phone's time).
 * - **Edit**: the stored document read from the server only (iOS `getDocument(source: .server)`), then a partial update
 *   with the write metadata. A missing document is refused with the rulebook's `EDIT_OF_MISSING_DOCUMENT_MESSAGE`,
 *   never re-created (RULEBOOK 1.9.0, web `missing: 'refuse'`; iOS re-creates it: known issue #165).
 * - **A contact's `createdAt`** is a Firestore Timestamp, as iOS writes it: a stored contact keeps its stored one, a new
 *   contact gets this phone's time (iOS `WholesalerContact.createdAt = Date()`).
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
        return (engine.parseWholesaler(DRAFT_ID, draft)?.get("primaryContactId") as? JsonPrimitive)?.takeIf { it.isString }?.content
    }

    override suspend fun save(session: Session, id: String?, input: WholesalerInput): WholesalerSave {
        blocked(SAVE_ACTION)?.let { return it }
        if (!input.canSave) return WholesalerSave.Incomplete
        val creating = id == null
        val docId = id ?: newId()
        val path = path(session, docId)
        val stored: JsonObject? = if (creating) null else when (val read = reader.serverOnly(path)) {
            is DocumentRead.Found -> {
                if (read.fromCache) return WholesalerSave.Failed(RETRY_MESSAGE)
                FirestoreJson.document(read.data)
            }
            DocumentRead.Missing -> return WholesalerSave.Failed(engine.textConstant(MISSING_MESSAGE) ?: return WholesalerSave.RulesUnavailable)
            is DocumentRead.Failed -> return WholesalerSave.Failed(read.error.localizedMessage?.ifBlank { null } ?: RETRY_MESSAGE)
        }

        val contacts = input.contacts.filter { it.complete }
        val primary = primaryContactId(contacts) ?: return WholesalerSave.RulesUnavailable
        val now = nowMs()
        val rows = contacts.map { c ->
            JsonObject(mapOf(
                "id" to JsonPrimitive(c.id),
                "name" to JsonPrimitive(c.name),
                "email" to JsonPrimitive(c.email),
                // A contact stored with this id keeps its stored time (null keeps it in `mergeStoredRows`); one stored
                // without an id gets the time the reader read (iOS `Timestamp(date: contact.createdAt)`); a new one now.
                "createdAt" to if (c.idStored) JsonNull else storedTime(c.createdAtMs ?: now),
                "isPrimary" to JsonPrimitive(c.id == primary),
                // iOS: a cleared mobile is written '' (a null would keep the stored one through `mergeStoredRows`).
                "phone" to JsonPrimitive(c.phone.trim()),
            ))
        }
        val merged = engine.mergeStoredRows(stored?.get("contacts"), rows) ?: return WholesalerSave.RulesUnavailable
        val next = JsonObject(mapOf(
            "id" to JsonPrimitive(docId),
            "name" to JsonPrimitive(input.name.trim()),
            "contacts" to JsonArray(merged),
            "primaryContactId" to JsonPrimitive(primary),
            "address" to blankToNull(input.address),
            "trade" to blankToNull(input.trade),
            "accountNumber" to blankToNull(input.accountNumber),
        ))
        val write = RulebookWrite.fromAnswer(engine.wholesalerWriteFields(stored, next)) ?: return WholesalerSave.RulesUnavailable
        val (set, tokens) = contactTimestamps(write.set) ?: return WholesalerSave.RulesUnavailable
        val late = LateServerAnswer()
        // iOS awaits `setData` / `updateData`: the answer is the server's, at most 15 s here, then the sheet waits (#128).
        val result = if (creating) {
            writer.create(
                path = path, fields = set, uid = session.uid, trigger = SyncWriteTrigger.USER_ACTION, withMetadata = true,
                serverTimeFields = listOf(CREATED_AT), tokens = tokens, wait = null, onSettledAfterTimeout = late.onSettled,
            )
        } else {
            writer.update(
                path = path, write = RulebookWrite(set, write.remove), uid = session.uid, trigger = SyncWriteTrigger.USER_ACTION,
                withMetadata = true, tokens = tokens, wait = null, onSettledAfterTimeout = late.onSettled,
            )
        }
        return outcome(result, late, creating)
    }

    override suspend fun delete(session: Session, id: String): WholesalerSave {
        blocked(DELETE_ACTION)?.let { return it }
        val path = path(session, id)
        return when (val result = writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) { delete(path) }) {
            is TransactionResult.Committed -> WholesalerSave.Saved
            TransactionResult.RulesUnavailable, TransactionResult.NotAllowed -> WholesalerSave.RulesUnavailable
            is TransactionResult.Failed -> WholesalerSave.Failed(result.message)
        }
    }

    /**
     * The contacts' `createdAt` in [set] as Firestore Timestamps: the rulebook's answer carries each as the stored
     * `{ seconds, nanoseconds }` (a stored contact's, read by [FirestoreJson]) or as the one made by [storedTime] (a new
     * contact's), which are swapped for tokens that the writer turns into Timestamps. Plain conversion, no rule: iOS
     * writes `Timestamp(date: contact.createdAt)`. Null when a contact's `createdAt` is a map without `seconds` (never
     * written as a guess).
     */
    private fun contactTimestamps(set: JsonObject): Pair<JsonObject, Map<String, Any?>>? {
        val contacts = set[CONTACTS] as? JsonArray ?: return set to emptyMap()
        val tokens = LinkedHashMap<String, Any?>()
        val rows = contacts.mapIndexed { index, row ->
            val contact = row as? JsonObject ?: return null
            // Missing, null or a stored number or text: written back exactly as stored.
            val value = contact[CREATED_AT] as? JsonObject ?: return@mapIndexed contact
            val ms = epochMs(value) ?: return null
            val token = "__wholesaler_contact_${index}_createdAt__"
            tokens[token] = writer.timestamp(ms)
            JsonObject(contact + (CREATED_AT to JsonPrimitive(token)))
        }
        return JsonObject(set + (CONTACTS to JsonArray(rows))) to tokens
    }

    private fun epochMs(time: JsonObject): Long? {
        val seconds = (time["seconds"] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull ?: return null
        val nanos = (time["nanoseconds"] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull ?: 0L
        return seconds * 1_000 + nanos / 1_000_000
    }

    /** [ms] in the stored shape [FirestoreJson] reads a Timestamp as, so a new contact's time is converted like a stored one. */
    private fun storedTime(ms: Long) = JsonObject(mapOf(
        "seconds" to JsonPrimitive(Math.floorDiv(ms, 1_000L)),
        "nanoseconds" to JsonPrimitive(Math.floorMod(ms, 1_000L) * 1_000_000L),
    ))

    private fun blankToNull(value: String): JsonElement = value.trim().takeIf(String::isNotEmpty)?.let(::JsonPrimitive) ?: JsonNull

    private fun outcome(result: WriteResult, late: LateServerAnswer, isCreate: Boolean): WholesalerSave =
        if (result != WriteResult.PendingSync) outcome(result)
        else WholesalerSave.WaitingForServer(ServerConfirmation { late.await()?.let { outcome(writer.outcomeOf(it, isCreate)) } ?: WholesalerSave.Saved })

    private fun outcome(result: WriteResult): WholesalerSave = when (result) {
        WriteResult.Saved -> WholesalerSave.Saved
        WriteResult.NothingToWrite -> WholesalerSave.NothingToSave
        WriteResult.PendingSync -> WholesalerSave.PendingSync
        WriteResult.RulesUnavailable, WriteResult.NotAllowed -> WholesalerSave.RulesUnavailable
        is WriteResult.Refused -> WholesalerSave.Failed(result.message)
        is WriteResult.Failed -> WholesalerSave.Failed(result.message)
    }

    companion object {
        /** Not in the rulebook's `OFFLINE_ACTIONS` yet (web proposals P71, P255), so the rulebook answers `onlineOnly`. */
        const val SAVE_ACTION = "wholesalers.save"
        const val DELETE_ACTION = "wholesalers.delete"
        private const val CONTACTS = "contacts"
        private const val CREATED_AT = "createdAt"
        private const val MISSING_MESSAGE = "EDIT_OF_MISSING_DOCUMENT_MESSAGE"
        /** The writer's own fallback words when Firestore gives none ([FirestoreWriter]). */
        private const val RETRY_MESSAGE = "Please try again."
        /** The draft the reader is asked about for the primary contact only (a document id and a name it needs). */
        private const val DRAFT_ID = "draft"
        private const val DRAFT_NAME = "draft"

        fun path(session: Session, id: String) = "organizations/${session.organizationId}/wholesalers/$id"
    }
}
