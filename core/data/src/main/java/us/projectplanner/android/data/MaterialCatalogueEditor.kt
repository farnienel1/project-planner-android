package us.projectplanner.android.data

import java.util.UUID
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.LateServerAnswer
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.ServerConfirmation
import us.projectplanner.android.data.write.TransactionResult
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.rulebook.OfflineAvailability
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.canManageMaterialCatalogue
import us.projectplanner.android.rulebook.materialCatalogueDuplicate
import us.projectplanner.android.rulebook.materialCatalogueDuplicateMessage
import us.projectplanner.android.rulebook.materialCatalogueItemFields
import us.projectplanner.android.rulebook.materialCatalogueItemWriteFields
import us.projectplanner.android.rulebook.materialCatalogueQuantityFields
import us.projectplanner.android.rulebook.materialContentError
import us.projectplanner.android.rulebook.offlineAvailability
import us.projectplanner.android.rulebook.offlineOnlineOnlyMessage
import us.projectplanner.android.rulebook.rosterPersonName
import us.projectplanner.android.rulebook.taskViewerRole
import us.projectplanner.android.rulebook.textConstant

/**
 * A catalogue item as the editor sheet holds it (iOS `MaterialCatalogueEditorSheet`'s fields), as typed. Nothing here is
 * checked or tidied beyond the text-field trim iOS does; the rulebook builds the stored fields
 * (`materialCatalogueItemFields`).
 *
 * @param orderUnit one of `MATERIAL_ORDER_UNITS`.
 * @param contentAmount "What's in one" as typed (blank: nothing in one).
 * @param contentMeasure the measure picked, one of the unit's `MATERIAL_ORDER_UNIT_DETAILS[unit].measures`; null when
 *   the unit has none.
 */
@Serializable
data class CatalogueItemInput(
    val name: String = "",
    val category: String = "",
    val brand: String = "",
    val productCode: String = "",
    val orderUnit: String = "Each",
    val contentAmount: String = "",
    val contentMeasure: String? = null,
    val size: String = "",
) {
    /** The order unit and what is in one, as typed: [MaterialCatalogueEditor] checks them only when these changed. */
    internal val quantity: Triple<String, String, String?> get() = Triple(orderUnit, contentAmount.trim(), contentMeasure)

    /** The `MaterialCatalogueItemInput` the rulebook takes, with the iOS text-field trim. */
    internal fun json(id: String, creator: Pair<String, String>?): JsonObject {
        val fields = linkedMapOf(
            "id" to JsonPrimitive(id),
            "name" to JsonPrimitive(name.trim()),
            "brand" to JsonPrimitive(brand.trim()),
            "productCode" to JsonPrimitive(productCode.trim()),
            "orderUnit" to JsonPrimitive(orderUnit),
            "contentAmount" to (contentAmount.trim().takeIf(String::isNotEmpty)?.let(::JsonPrimitive) ?: JsonNull),
            "contentMeasure" to (contentMeasure?.let(::JsonPrimitive) ?: JsonNull),
            "size" to JsonPrimitive(size.trim()),
            "category" to JsonPrimitive(category.trim()),
        )
        if (creator != null) {
            fields["createdByUserId"] = JsonPrimitive(creator.first)
            fields["createdByName"] = JsonPrimitive(creator.second)
        }
        return JsonObject(fields)
    }
}

/** What one catalogue save or remove came to. The screen words each one; none of them is a guess. */
sealed interface CatalogueSave {
    /** The server confirmed it. */
    data object Saved : CatalogueSave

    /** Nothing had changed, so nothing was written (RULEBOOK §1 "Never re-save what you didn't change"). */
    data object NothingToSave : CatalogueSave

    /** The server did not confirm in time; Firestore holds the write and sends it ("Pending sync"). */
    data object PendingSync : CatalogueSave

    /** Offline: the rulebook says this is online only. [message] is `OFFLINE_ONLINE_ONLY_MESSAGE`. Nothing was written. */
    data class OnlineOnly(val message: String) : CatalogueSave

    /** The rulebook refused what was typed ([message]: `materialContentError`'s sentence). Nothing was written. */
    data class Invalid(val message: String) : CatalogueSave

    /**
     * The catalogue already has this material (`materialCatalogueDuplicate`). [message] is
     * `materialCatalogueDuplicateMessage`, the question to ask before saving a second one. Nothing was written.
     */
    data class Duplicate(val message: String) : CatalogueSave

    /** `canManageMaterialCatalogue` says no for this person. Nothing was written. */
    data object NotAllowed : CatalogueSave

    /** No rulebook answer: "Couldn't load the rules — try again". Nothing was written. */
    data object RulesUnavailable : CatalogueSave

    /** The server refused it or it could not be sent; [message] is in the rulebook's words (deleted elsewhere). */
    data class Failed(val message: String) : CatalogueSave

    /**
     * The server did not answer within `FirestoreWriter.SERVER_ANSWER_LIMIT_MILLIS` (known issue #128): saved on this
     * phone, waiting for the server; the sheet stays. [confirmation] gives [Saved] or [Failed] when it answers.
     */
    data class WaitingForServer(val confirmation: ServerConfirmation<CatalogueSave>) : CatalogueSave
}

/** The catalogue screens' view of [MaterialCatalogueEditor], so their controllers are tested with a fake. */
interface CatalogueEditing {
    /** The phone's connection: [CatalogueEditing.blocked] is asked again when it changes. */
    val connection: StateFlow<Boolean>
    suspend fun mayManage(session: Session): Boolean?
    suspend fun blocked(): CatalogueSave?

    /**
     * [catalogue] is the catalogue as the server holds it ([fromServer]), or null when it did not load: nothing is added
     * then. [addAnyway]: the person has answered [CatalogueSave.Duplicate]'s question with "Add anyway".
     */
    suspend fun create(session: Session, input: CatalogueItemInput, catalogue: List<JsonObject>?, addAnyway: Boolean = false): CatalogueSave
    suspend fun update(session: Session, id: String, input: CatalogueItemInput, opened: CatalogueItemInput): CatalogueSave
    suspend fun delete(session: Session, id: String): CatalogueSave
}

/**
 * The material catalogue editor's writes (parity A50; iOS `MaterialCatalogStore.save` / `.delete` →
 * `FirebaseBackend.saveMaterialCatalogueItem` / `deleteMaterialCatalogueItem`): New item, Edit item and "Remove from
 * catalogue", each one document `organizations/{orgId}/materialCatalogue/{id}`.
 *
 * - **Who**: `canManageMaterialCatalogue(taskViewerRole(users/{uid}))` (RULEBOOK §16: admins and super admins outside
 *   operative mode; web `firestore.rules` `materialCatalogue`: `orgAdminEither`). Asked before every write; never a
 *   Kotlin role check.
 * - **Offline**: `offlineAvailability('catalogue.save')`. The rulebook has no catalogue id yet, so it answers
 *   `onlineOnly` (its answer for an unknown id); 1.128.0 took P71 without it, so P295 asks again. iOS does not gate
 *   the catalogue in Swift (its server read fails offline), so Android is online only, as the wave 4 plan says.
 * - **New item**: `materialCatalogueItemFields` (with `createdByUserId` / `createdByName`), then
 *   `materialCatalogueItemWriteFields(null, fields).set` written whole on a new id ([FirestoreWriter.create], waiting for
 *   the server as iOS awaits `setData`) with
 *   `writeMetadataFields(uid, 'android')`, the server `updatedAt` and the server `createdAt` (iOS writes the phone's
 *   time: known issue #68; the rules ask nothing of it).
 * - **Edit**: `materialCatalogueItemWriteFields(as opened, typed)`: only what this person changed. It is never compared
 *   with the item as stored now, or what a colleague saved meanwhile would be put back (RULEBOOK §1 "Two people edit one
 *   document"). A changed quantity is the exception ([changes]). A partial update with the write metadata, once the server
 *   is known to have the item ([DocumentReader.serverOnly]). A missing document is refused with the rulebook's
 *   `EDIT_OF_MISSING_DOCUMENT_MESSAGE`, never re-created (iOS `RecordWritePlan.refuseDeletedElsewhere`).
 * - **What's in one** is checked with `materialContentError` only when the unit or what is in one changed (iOS
 *   `attemptSave`). A catalogue item has no quantity, so `materialQuantityError` is not asked (iOS neither).
 * - **Remove**: one delete. The writer has no plain delete, so it is a transaction holding only that delete (iOS
 *   `DocumentReference.delete()`): it commits or fails, never half done.
 * - **Duplicates**: a new item is saved only against the catalogue as the server holds it. One that did not load (still
 *   loading, this phone's copy, a failed read) refuses with `MATERIAL_CATALOGUE_IMPORT_NOT_LOADED_MESSAGE`; one that has
 *   this name and product code asks first (`materialCatalogueDuplicate`, RULEBOOK §28; iOS
 *   `MaterialCatalogDuplicateDetection`, in Swift).
 *
 * @param online the phone's connection ([us.projectplanner.android.data.offline.Connectivity.isOnline]).
 */
class MaterialCatalogueEditor(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val reader: DocumentReader,
    private val online: StateFlow<Boolean>,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) : CatalogueEditing {
    override val connection: StateFlow<Boolean> get() = online

    /** `canManageMaterialCatalogue` for the signed-in person: whether the catalogue offers Add, Edit, Remove and Upload. Null without an answer. */
    override suspend fun mayManage(session: Session): Boolean? {
        val role = engine.taskViewerRole(session.userDocument) ?: return null
        return engine.canManageMaterialCatalogue(role)
    }

    /**
     * Null when a change may be made now; otherwise why not: [CatalogueSave.OnlineOnly] offline (the rulebook's words),
     * [CatalogueSave.RulesUnavailable] without an answer. The screen greys its buttons out with this.
     */
    override suspend fun blocked(): CatalogueSave? {
        val availability = engine.offlineAvailability(OFFLINE_ACTION) ?: return CatalogueSave.RulesUnavailable
        if (availability == OfflineAvailability.ALLOWED_OFFLINE || online.value) return null
        return CatalogueSave.OnlineOnly(engine.offlineOnlineOnlyMessage() ?: return CatalogueSave.RulesUnavailable)
    }

    /** New item (iOS `MaterialCatalogStore.save(item, mode: .create)`). */
    override suspend fun create(session: Session, input: CatalogueItemInput, catalogue: List<JsonObject>?, addAnyway: Boolean): CatalogueSave {
        gate(session)?.let { return it }
        if (catalogue == null) return CatalogueSave.Failed(engine.textConstant(NOT_LOADED_MESSAGE) ?: return CatalogueSave.RulesUnavailable)
        invalid(input, opened = null)?.let { return it }
        if (!addAnyway) {
            val name = input.name.trim()
            val code = input.productCode.trim()
            val duplicate = engine.materialCatalogueDuplicate(name, code, catalogue) ?: return CatalogueSave.RulesUnavailable
            if (duplicate.value != null) {
                return CatalogueSave.Duplicate(engine.materialCatalogueDuplicateMessage(name, code) ?: return CatalogueSave.RulesUnavailable)
            }
        }
        val id = newId()
        val creator = session.uid to (creatorName(session) ?: return CatalogueSave.RulesUnavailable)
        val fields = engine.materialCatalogueItemFields(input.json(id, creator)) ?: return CatalogueSave.RulesUnavailable
        val write = RulebookWrite.fromAnswer(engine.materialCatalogueItemWriteFields(null, fields))
            ?: return CatalogueSave.RulesUnavailable
        val late = LateServerAnswer()
        return outcome(
            writer.create(
                path = path(session, id),
                fields = write.set,
                uid = session.uid,
                trigger = SyncWriteTrigger.USER_ACTION,
                withMetadata = true,
                serverTimeFields = listOf(CREATED_AT),
                // iOS awaits `setData`: the answer is the server's, never "Pending sync" (online only anyway); here for at
                // most 15 s, then the sheet waits for the server's late answer (known issue #128).
                wait = null,
                onSettledAfterTimeout = late.onSettled,
            ),
            late, isCreate = true,
        )
    }

    /**
     * Edit item (iOS `MaterialCatalogStore.save(item, mode: .update)`). [opened] is the item as the sheet opened it: only
     * what differs from it is written, and "What's in one" is checked only when the unit or what is in one does.
     */
    override suspend fun update(session: Session, id: String, input: CatalogueItemInput, opened: CatalogueItemInput): CatalogueSave {
        gate(session)?.let { return it }
        invalid(input, opened)?.let { return it }
        val path = path(session, id)
        // The item must still be there. iOS reads the server copy only: this phone's could be out of date.
        val stored = when (val read = reader.serverOnly(path)) {
            is DocumentRead.Found -> {
                if (read.fromCache) return CatalogueSave.Failed(RETRY_MESSAGE)
                FirestoreJson.document(read.data)
            }
            DocumentRead.Missing -> {
                val message = engine.textConstant(MISSING_MESSAGE) ?: return CatalogueSave.RulesUnavailable
                return CatalogueSave.Failed(message)
            }
            is DocumentRead.Failed -> return CatalogueSave.Failed(engine.failureReasonOrRetry(read.error))
        }
        val asOpened = engine.materialCatalogueItemFields(opened.json(id, creator = null)) ?: return CatalogueSave.RulesUnavailable
        val fields = engine.materialCatalogueItemFields(input.json(id, creator = null)) ?: return CatalogueSave.RulesUnavailable
        val write = changes(asOpened, stored, fields) ?: return CatalogueSave.RulesUnavailable
        val late = LateServerAnswer()
        return outcome(
            // iOS awaits `updateData`: the answer is the server's, never "Pending sync"; at most 15 s here (#128).
            writer.update(
                path = path, write = write, uid = session.uid, trigger = SyncWriteTrigger.USER_ACTION, withMetadata = true, wait = null,
                onSettledAfterTimeout = late.onSettled,
            ),
            late, isCreate = false,
        )
    }

    /**
     * What this person changed. The quantity is one thing in several fields (`MATERIAL_CATALOGUE_QUANTITY_WRITE_GROUP`): when it
     * changed it is theirs as a whole, so it is compared with the quantity [stored] now, and a length a colleague gave the item
     * meanwhile goes with it instead of standing beside the new unit ("Box, 100 m"). Null without an answer.
     */
    private suspend fun changes(opened: JsonObject, stored: JsonObject, typed: JsonObject): RulebookWrite? {
        val write = RulebookWrite.fromAnswer(engine.materialCatalogueItemWriteFields(opened, typed)) ?: return null
        val quantity = engine.materialCatalogueQuantityFields() ?: return null
        if ((write.set.keys + write.remove).none { it in quantity }) return write
        return RulebookWrite.fromAnswer(engine.materialCatalogueItemWriteFields(JsonObject(opened - quantity + stored.filterKeys { it in quantity }), typed))
    }

    /** "Remove from catalogue" (iOS `MaterialCatalogStore.delete`). */
    override suspend fun delete(session: Session, id: String): CatalogueSave {
        gate(session)?.let { return it }
        val path = path(session, id)
        return when (val result = writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) { delete(path) }) {
            is TransactionResult.Committed -> CatalogueSave.Saved
            TransactionResult.RulesUnavailable -> CatalogueSave.RulesUnavailable
            TransactionResult.NotAllowed -> CatalogueSave.NotAllowed
            is TransactionResult.Failed -> CatalogueSave.Failed(result.message)
        }
    }

    /** Who may, then whether it may be done now. */
    private suspend fun gate(session: Session): CatalogueSave? {
        when (mayManage(session)) {
            null -> return CatalogueSave.RulesUnavailable
            false -> return CatalogueSave.NotAllowed
            true -> Unit
        }
        return blocked()
    }

    private suspend fun invalid(input: CatalogueItemInput, opened: CatalogueItemInput?): CatalogueSave? {
        if (opened != null && opened.quantity == input.quantity) return null
        val error = engine.materialContentError(input.contentAmount.trim(), input.contentMeasure, input.orderUnit)
            ?: return CatalogueSave.RulesUnavailable
        return error.value?.let { CatalogueSave.Invalid(it) }
    }

    /** A save that asked for the server's answer: Pending sync means the 15 s ran out, so it waits for the late answer. */
    private fun outcome(result: WriteResult, late: LateServerAnswer, isCreate: Boolean): CatalogueSave =
        if (result != WriteResult.PendingSync) outcome(result)
        else CatalogueSave.WaitingForServer(ServerConfirmation { late.await()?.let { outcome(writer.outcomeOf(it, isCreate)) } ?: CatalogueSave.Saved })

    private fun outcome(result: WriteResult): CatalogueSave = when (result) {
        WriteResult.Saved -> CatalogueSave.Saved
        WriteResult.NothingToWrite -> CatalogueSave.NothingToSave
        WriteResult.PendingSync -> CatalogueSave.PendingSync
        WriteResult.RulesUnavailable -> CatalogueSave.RulesUnavailable
        WriteResult.NotAllowed -> CatalogueSave.NotAllowed
        is WriteResult.Refused -> CatalogueSave.Failed(result.message)
        is WriteResult.Failed -> CatalogueSave.Failed(result.message)
    }

    companion object {
        /**
         * The offline id asked about. Not in the rulebook's `OFFLINE_ACTIONS` yet (proposal P295 names it), so the
         * rulebook answers `onlineOnly`, its answer for any id it does not list.
         */
        const val OFFLINE_ACTION = "catalogue.save"
        private const val CREATED_AT = "createdAt"
        private const val MISSING_MESSAGE = "EDIT_OF_MISSING_DOCUMENT_MESSAGE"
        /** The rulebook's words for a catalogue that could not be read, as the CSV upload shows them. */
        private const val NOT_LOADED_MESSAGE = "MATERIAL_CATALOGUE_IMPORT_NOT_LOADED_MESSAGE"
        /** The writer's own fallback words when Firestore gives none ([FirestoreWriter]). */
        private const val RETRY_MESSAGE = "Please try again."

        fun path(session: Session, id: String) = "organizations/${session.organizationId}/materialCatalogue/$id"

    }

    /**
     * Who made a new item (`createdByName`). iOS: `userStore.currentUser?.fullName ?? email ?? "Admin"`, where `fullName`
     * is "first surname", or the email when both are blank (Swift, `AppUser.fullName`). Android asks the rulebook's
     * `rosterPersonName(users/{uid})` ("first surname", else the stored `name` / `displayName`), then the email, then
     * "Admin". They differ only for a person with no first name or surname but a stored `name` (known issue #68 (13),
     * proposal P82 (c)). Null without a rulebook answer.
     */
    internal suspend fun creatorName(session: Session): String? {
        val name = engine.rosterPersonName(session.userDocument)?.trim() ?: return null
        return name.ifEmpty { null } ?: session.email?.trim()?.ifEmpty { null } ?: "Admin"
    }
}
