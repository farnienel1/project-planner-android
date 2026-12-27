package us.projectplanner.android.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.LateServerAnswer
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.ServerConfirmation
import us.projectplanner.android.data.write.TransactionResult
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.rulebook.OfflineAvailability
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SubcontractorContactForm
import us.projectplanner.android.rulebook.SubcontractorFirmFields
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.canManageSubcontractors
import us.projectplanner.android.rulebook.offlineAvailability
import us.projectplanner.android.rulebook.offlineOnlineOnlyMessage
import us.projectplanner.android.rulebook.parseTradeTypeInventory
import us.projectplanner.android.rulebook.subcontractorContactFields
import us.projectplanner.android.rulebook.subcontractorContactReady
import us.projectplanner.android.rulebook.subcontractorContactsWith
import us.projectplanner.android.rulebook.subcontractorFirmFields
import us.projectplanner.android.rulebook.subcontractorFirmReady
import us.projectplanner.android.rulebook.subcontractorWriteFields
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.tradeTypeInventoryWriteFields
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/** The firm as the editor holds it (iOS `SubcontractorFirmEditorView`'s fields), as typed; [contacts] are the reader's rows or `subcontractorContactFields`'. */
@Serializable
data class SubcontractorFirmInput(
    val name: String = "",
    val trade: String = "",
    val website: String = "",
    val address: String = "",
    val contacts: List<JsonObject> = emptyList(),
)

/** What one firm save came to. */
sealed interface SubcontractorFirmSave {
    /** The server confirmed it. */
    data object Saved : SubcontractorFirmSave

    /** Nothing had changed, so nothing was written. */
    data object NothingToSave : SubcontractorFirmSave

    /** Firestore holds the write and sends it. */
    data object PendingSync : SubcontractorFirmSave

    /** Offline: `OFFLINE_ONLINE_ONLY_MESSAGE`. Nothing was written. */
    data class OnlineOnly(val message: String) : SubcontractorFirmSave

    /** No rulebook answer: "Couldn't load the rules — try again". Nothing was written. */
    data object RulesUnavailable : SubcontractorFirmSave

    /** The server or the rulebook refused it; [message] says why. */
    data class Failed(val message: String) : SubcontractorFirmSave

    /** The server did not answer in time (known issue #128); [confirmation] gives its answer when it comes. */
    data class WaitingForServer(val confirmation: ServerConfirmation<SubcontractorFirmSave>) : SubcontractorFirmSave
}

/** The sub contractor pages' view of [SubcontractorFirmEditor], so their controller is tested with a fake. */
interface SubcontractorFirmEditing {
    /** The phone's connection: [blocked] is asked again when it changes. */
    val connection: StateFlow<Boolean>
    /** Null when a save may be made now; otherwise why not. */
    suspend fun blocked(): SubcontractorFirmSave?
    /** `subcontractorFirmReady`: a name and a trade. Null without an answer. */
    suspend fun firmReady(input: SubcontractorFirmInput): Boolean?
    /** `subcontractorContactReady`: a first and a last name. Null without an answer. */
    suspend fun contactReady(form: SubcontractorContactForm): Boolean?
    /** A new operative's id (iOS `UUID()`). */
    fun newContactId(): String
    /** [contacts] with the operative in [form] added or changed (`subcontractorContactFields`, `subcontractorContactsWith`); null without an answer or without both names. */
    suspend fun contactsWith(contacts: List<JsonObject>, form: SubcontractorContactForm): List<JsonObject>?
    /** [opened] null: a new firm; else the firm's reader row as the editor opened it, saved as [input]. */
    suspend fun save(session: Session, opened: JsonObject?, input: SubcontractorFirmInput): SubcontractorFirmSave
    /** The company's stored trade types (iOS `loadOrganizationTradeTypes`), a help with typing; null when they could not be read. */
    suspend fun companyTrades(session: Session): List<String>?
}

/**
 * The sub contractor firm editor's writes (parity A46; iOS `SubcontractorFirmEditorView.save`,
 * `SubcontractorFirmDetailView.appendOperative` / `upsertOperative` → `FirebaseBackend.saveSubcontractor`): a new firm,
 * and an edit of a firm or its operatives, each one document `organizations/{orgId}/subcontractors/{id}`.
 *
 * - **Who**: `canManageSubcontractors(users/{uid})`, asked before every write and by the screens before showing "+",
 *   Edit and Add (web `firestore.rules` lets any member of the organisation write a firm without its documents).
 * - **Offline**: `offlineAvailability('subcontractors.save')`: online only.
 * - **The fields**: `subcontractorFirmFields(firm, { nowMs, storedContacts, opened })`, then
 *   `subcontractorWriteFields(stored, next)`: only what changed. An edit is one transaction on the stored firm, whose
 *   `contacts` are passed as stored, with the firm as the editor opened it (1.174.0, RULEBOOK §1 "Two people edit one
 *   document"): the rulebook leaves out a name, trade, website or address this person did not change, and lays only the
 *   boxes they changed of an operative over the stored row, so what a colleague saved meanwhile stays. `documents` is
 *   never in the payload.
 * - **The company's trades**: once the server has the firm, its trade and its operatives' join
 *   `settings/tradeTypeInventory` through `tradeTypeInventoryWriteFields` (iOS `mergeOrganizationTradeTypes`), from
 *   [scope] and best effort: the firm is saved either way. [companyTrades] reads them (`parseTradeTypeInventory`).
 * - **Metadata**: `writeMetadataFields(uid, 'android')` with the server's `updatedAt`, and the server's `createdAt` on a
 *   new firm. The operatives' `createdAt` is a Firestore Timestamp, a stored one kept.
 * - A firm deleted elsewhere is refused with `EDIT_OF_MISSING_DOCUMENT_MESSAGE`, never made again.
 */
class SubcontractorFirmEditor(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val reader: DocumentReader,
    private val online: StateFlow<Boolean>,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) : SubcontractorFirmEditing {
    override val connection: StateFlow<Boolean> get() = online

    override fun newContactId(): String = newId()

    override suspend fun blocked(): SubcontractorFirmSave? {
        val availability = engine.offlineAvailability(SAVE_ACTION) ?: return SubcontractorFirmSave.RulesUnavailable
        if (availability == OfflineAvailability.ALLOWED_OFFLINE || online.value) return null
        return SubcontractorFirmSave.OnlineOnly(engine.offlineOnlineOnlyMessage() ?: return SubcontractorFirmSave.RulesUnavailable)
    }

    override suspend fun firmReady(input: SubcontractorFirmInput): Boolean? = engine.subcontractorFirmReady(input.name, input.trade)

    override suspend fun contactReady(form: SubcontractorContactForm): Boolean? = engine.subcontractorContactReady(form.firstName, form.lastName)

    override suspend fun contactsWith(contacts: List<JsonObject>, form: SubcontractorContactForm): List<JsonObject>? {
        val contact = engine.subcontractorContactFields(form, nowMs()) as? JsonObject ?: return null
        return engine.subcontractorContactsWith(contacts, contact)
    }

    override suspend fun save(session: Session, opened: JsonObject?, input: SubcontractorFirmInput): SubcontractorFirmSave {
        when (engine.canManageSubcontractors(session.userDocument)) {
            null -> return SubcontractorFirmSave.RulesUnavailable
            false -> return SubcontractorFirmSave.Failed(engine.textConstant(PERMISSION_MESSAGE) ?: return SubcontractorFirmSave.RulesUnavailable)
            true -> Unit
        }
        blocked()?.let { return it }
        if (opened == null) return add(session, input)
        val id = opened.text("id")?.takeIf(String::isNotBlank) ?: return SubcontractorFirmSave.Failed(RETRY_MESSAGE)
        return edit(session, id, opened, input)
    }

    override suspend fun companyTrades(session: Session): List<String>? =
        when (val read = reader.serverThenCache(tradesPath(session) ?: return null)) {
            is DocumentRead.Found -> engine.parseTradeTypeInventory(FirestoreJson.document(read.data))
            DocumentRead.Missing -> engine.parseTradeTypeInventory(null)
            is DocumentRead.Failed -> null
        }

    private suspend fun tradesPath(session: Session): String? =
        engine.textConstant(TRADES_DOCUMENT)?.let { "organizations/${session.organizationId}/settings/$it" }

    private suspend fun add(session: Session, input: SubcontractorFirmInput): SubcontractorFirmSave {
        val id = newId()
        val answer = engine.subcontractorFirmFields(input.json(id, null), nowMs(), null, null) ?: return SubcontractorFirmSave.RulesUnavailable
        // No name or trade: Save is off then (`subcontractorFirmReady`), so this is only ever a late press.
        val whole = answer.value ?: return SubcontractorFirmSave.NothingToSave
        val write = RulebookWrite.fromAnswer(engine.subcontractorWriteFields(null, whole.withoutTimes())) ?: return SubcontractorFirmSave.RulesUnavailable
        val (set, tokens) = contactTimes(write.set, whole.contactTimestampFields) { seconds, nanos -> writer.timestamp(seconds * 1_000 + nanos / 1_000_000) }
        val late = LateServerAnswer()
        val result = writer.create(
            path = path(session, id), fields = set, uid = session.uid, trigger = SyncWriteTrigger.USER_ACTION, withMetadata = true,
            serverTimeFields = listOf("createdAt"), tokens = tokens, wait = null, onSettledAfterTimeout = late.onSettled,
        )
        fun saved(outcome: SubcontractorFirmSave) = outcome.also { if (it == SubcontractorFirmSave.Saved) joinTrades(session, whole.fields) }
        if (result != WriteResult.PendingSync) return saved(outcome(result))
        return SubcontractorFirmSave.WaitingForServer(ServerConfirmation { saved(late.await()?.let { outcome(writer.outcomeOf(it, true)) } ?: SubcontractorFirmSave.Saved) })
    }

    /** What an edit's transaction came to: the firm as saved ([wrote] false: nothing had changed), or [gone]. */
    private class Edited(val fields: JsonObject? = null, val wrote: Boolean = false, val gone: Boolean = false)

    private suspend fun edit(session: Session, id: String, opened: JsonObject, input: SubcontractorFirmInput): SubcontractorFirmSave {
        val path = path(session, id)
        val now = nowMs()
        // Firestore may run the body again after a commit whose answer was lost: nothing is left to write then, and it is saved.
        val wrote = AtomicBoolean(false)
        val result = writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) {
            val stored = read(path) ?: return@transaction Edited(gone = true)
            val answer = engine.subcontractorFirmFields(input.json(id, opened["createdAtMs"]), now, stored[CONTACTS] as? JsonArray, opened) ?: noAnswer()
            val whole = answer.value ?: return@transaction Edited()
            val write = RulebookWrite.fromAnswer(engine.subcontractorWriteFields(stored, whole.withoutTimes())) ?: noAnswer()
            val (set, tokens) = contactTimes(write.set, whole.contactTimestampFields) { seconds, nanos -> timestamp(seconds, nanos) }
            if (!write.isEmpty) wrote.set(true)
            update(path, RulebookWrite(set, write.remove), withMetadata = true, tokens = tokens)
            // The firm as saved: the stored one with what this save changed.
            Edited(JsonObject(stored + whole.fields), wrote.get())
        }
        return when (result) {
            is TransactionResult.Committed -> when {
                result.value.gone -> SubcontractorFirmSave.Failed(engine.textConstant(MISSING_MESSAGE) ?: return SubcontractorFirmSave.RulesUnavailable)
                !result.value.wrote -> SubcontractorFirmSave.NothingToSave
                else -> SubcontractorFirmSave.Saved.also { result.value.fields?.let { joinTrades(session, it) } }
            }
            TransactionResult.RulesUnavailable, TransactionResult.NotAllowed -> SubcontractorFirmSave.RulesUnavailable
            is TransactionResult.Failed -> SubcontractorFirmSave.Failed(result.message)
        }
    }

    /** The firm as `subcontractorFirmFields` reads it. */
    private fun SubcontractorFirmInput.json(id: String, createdAtMs: JsonElement?) = JsonObject(mapOf(
        "id" to JsonPrimitive(id), "name" to JsonPrimitive(name), "subcontractorType" to JsonPrimitive(trade),
        "website" to JsonPrimitive(website), "address" to JsonPrimitive(address), CONTACTS to JsonArray(contacts),
        "createdAtMs" to (createdAtMs ?: JsonNull),
    ))

    /** The firm's own times are the server's (the write metadata and, on a new firm, `createdAt`). */
    private fun SubcontractorFirmFields.withoutTimes() = JsonObject(fields.filterKeys { it !in timestampFields })

    /**
     * The saved firm's trade and its operatives' (as saved) on the company's list of trade types: the stored list with
     * the new ones, written only when there is one. A failure is not said: the firm is saved.
     */
    private fun joinTrades(session: Session, fields: JsonObject) {
        val trades = (fields[CONTACTS] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.text("tradeType") } + listOfNotNull(fields.text("subcontractorType"))
        scope.launch {
            try {
                val path = tradesPath(session) ?: return@launch
                writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) {
                    val set = (engine.tradeTypeInventoryWriteFields(read(path), trades) ?: noAnswer()).value ?: return@transaction
                    setMerge(path, set, withMetadata = true)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The firm is saved; the trade is still suggested from the firm itself.
            }
        }
    }

    /**
     * The operatives in [set] with their times as Firestore Timestamps: a number in one of [timestampFields] (a new
     * operative's epoch milliseconds) and any stored Timestamp (read as `{ seconds, nanoseconds }`), each swapped for a
     * token the writer turns into a Timestamp, a stored one exactly as it was ([stored]). Plain conversion, no rule.
     */
    private fun contactTimes(set: JsonObject, timestampFields: List<String>, stored: (seconds: Long, nanoseconds: Int) -> Any): Pair<JsonObject, Map<String, Any?>> {
        val contacts = set[CONTACTS] as? JsonArray ?: return set to emptyMap()
        val tokens = LinkedHashMap<String, Any?>()
        val rows = contacts.mapIndexed { index, row ->
            val contact = row as? JsonObject ?: return@mapIndexed row
            JsonObject(contact.mapValues { (key, value) ->
                val time = storedTime(value)?.let { (seconds, nanos) -> stored(seconds, nanos) }
                    ?: if (key in timestampFields) (value as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull?.let(writer::timestamp) else null
                if (time == null) value else "__subcontractor_contact_${index}_${key}__".let { token -> tokens[token] = time; JsonPrimitive(token) }
            })
        }
        return JsonObject(set + (CONTACTS to JsonArray(rows))) to tokens
    }

    private fun storedTime(value: JsonElement): Pair<Long, Int>? {
        val time = (value as? JsonObject)?.takeIf { it.keys == setOf("seconds", "nanoseconds") } ?: return null
        val seconds = (time["seconds"] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull ?: return null
        val nanos = (time["nanoseconds"] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull ?: return null
        return seconds to nanos
    }

    private fun outcome(result: WriteResult): SubcontractorFirmSave = when (result) {
        WriteResult.Saved -> SubcontractorFirmSave.Saved
        WriteResult.NothingToWrite -> SubcontractorFirmSave.NothingToSave
        WriteResult.PendingSync -> SubcontractorFirmSave.PendingSync
        WriteResult.RulesUnavailable, WriteResult.NotAllowed -> SubcontractorFirmSave.RulesUnavailable
        is WriteResult.Refused -> SubcontractorFirmSave.Failed(result.message)
        is WriteResult.Failed -> SubcontractorFirmSave.Failed(result.message)
    }

    companion object {
        /** Online only in the rulebook's `OFFLINE_ACTIONS` (P113). */
        const val SAVE_ACTION = "subcontractors.save"
        private const val CONTACTS = "contacts"
        private const val TRADES_DOCUMENT = "TRADE_TYPE_INVENTORY_DOCUMENT_ID"
        private const val MISSING_MESSAGE = "EDIT_OF_MISSING_DOCUMENT_MESSAGE"
        private const val PERMISSION_MESSAGE = "OFFLINE_SYNC_RESULT_DETAIL_PERMISSION"
        private const val RETRY_MESSAGE = "Please try again."

        fun path(session: Session, id: String) = "organizations/${session.organizationId}/subcontractors/$id"
    }
}
