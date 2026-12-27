package us.projectplanner.android.data

import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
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
import us.projectplanner.android.rulebook.canManageMaterialLines
import us.projectplanner.android.rulebook.flag
import us.projectplanner.android.rulebook.materialCatalogueDuplicate
import us.projectplanner.android.rulebook.materialCatalogueDuplicateMessage
import us.projectplanner.android.rulebook.materialCatalogueItemFromLine
import us.projectplanner.android.rulebook.materialCatalogueItemWriteFields
import us.projectplanner.android.rulebook.materialContentError
import us.projectplanner.android.rulebook.materialLineFields
import us.projectplanner.android.rulebook.materialLineWriteFields
import us.projectplanner.android.rulebook.materialQuantityError
import us.projectplanner.android.rulebook.offlineAvailability
import us.projectplanner.android.rulebook.offlineOnlineOnlyMessage
import us.projectplanner.android.rulebook.rosterPersonName
import us.projectplanner.android.rulebook.taskViewerRole
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant

/**
 * A material line as Add material / Edit material holds it when Save is tapped (iOS `MaterialsAddWithCatalogueSheet`'s
 * resolved fields and `MaterialQuantityDraft`), as typed. Nothing here is checked or tidied beyond what iOS does to the
 * typed text; the rulebook builds the stored fields (`materialLineFields`).
 *
 * @param quantity the quantity as typed ("12.5"; a comma is read as a point, as iOS `MaterialQuantityDraft.parse`).
 * @param orderUnit one of `MATERIAL_ORDER_UNITS`.
 * @param contentAmount "What's in one" as typed (blank: nothing in one).
 * @param contentMeasure the measure picked, one of the unit's `MATERIAL_ORDER_UNIT_DETAILS[unit].measures`.
 * @param dayKey the day needed, `YYYY-MM-DD` in the organisation's zone; empty for a stored line that has none, which
 *   `materialLineFields` and `materialLineWriteFields` then save without a day (RULEBOOK §28).
 * @param status the line's workflow status as read (`draft` for a new line); a save never changes it.
 */
@Serializable
data class MaterialLineInput(
    val name: String,
    val dayKey: String,
    val quantity: String = "1",
    val orderUnit: String = "Each",
    val contentAmount: String = "",
    val contentMeasure: String? = null,
    val catalogueItemId: String? = null,
    val brand: String? = null,
    val productCode: String? = null,
    val category: String = "Other",
    val size: String? = null,
    val websiteURL: String? = null,
    val notes: String? = null,
    val status: String = "draft",
) {
    /** The typed quantity, or null when it is not a number (iOS `MaterialQuantityDraft.quantity`). */
    val quantityNumber: Double? get() = number(quantity)

    /**
     * What is in one as iOS `MaterialQuantityDraft.model` keeps it for the save: the amount and its measure only when a
     * number above 0 and a measure are there, else nothing in one. Whether the amount may be saved is
     * `materialContentError`'s answer, asked before ([MaterialLineEditor]).
     */
    private val content: Pair<Double, String>?
        get() {
            val amount = number(contentAmount)?.takeIf { it > 0 } ?: return null
            return amount to (contentMeasure ?: return null)
        }

    /** The quantity, unit and what is in one: [MaterialLineEditor] checks them only when these changed. */
    internal val quantityModel: Triple<Double?, String, Pair<Double, String>?> get() = Triple(quantityNumber, orderUnit, content)

    /** The `MaterialLineInput` the rulebook takes (iOS `FirebaseBackend.materialLinePayload`'s input). */
    internal fun json(id: String, projectId: String, people: Map<String, String?>): JsonObject {
        val fields = linkedMapOf<String, kotlinx.serialization.json.JsonElement>(
            "id" to JsonPrimitive(id),
            "projectId" to JsonPrimitive(projectId),
            "quantity" to (quantityNumber?.let(::jsonNumber) ?: JsonPrimitive(quantity)),
            "orderUnit" to JsonPrimitive(orderUnit),
            "contentAmount" to (content?.first?.let(::jsonNumber) ?: JsonNull),
            "contentMeasure" to (content?.second?.let(::JsonPrimitive) ?: JsonNull),
            "material" to JsonPrimitive(name),
            "dayKey" to JsonPrimitive(dayKey),
            "status" to JsonPrimitive(status),
            "catalogueItemId" to text(catalogueItemId),
            "brand" to text(brand),
            "productCode" to text(productCode),
            "category" to JsonPrimitive(category),
            "size" to text(size),
            "websiteURL" to text(websiteURL),
            "notes" to text(notes),
        )
        people.forEach { (key, value) -> fields[key] = text(value) }
        return JsonObject(fields)
    }

    companion object {
        /** The typed text as a number (a comma read as a point, as iOS `MaterialQuantityDraft.parse`), or null. */
        fun number(text: String): Double? = text.trim().replace(',', '.').takeIf(String::isNotEmpty)?.toDoubleOrNull()

        /** A whole number as a whole JSON number (as JavaScript writes it), else the decimal. */
        internal fun jsonNumber(value: Double): JsonPrimitive =
            if (value == Math.rint(value) && kotlin.math.abs(value) < 1e15) JsonPrimitive(value.toLong()) else JsonPrimitive(value)

        private fun text(value: String?): kotlinx.serialization.json.JsonElement = value?.let(::JsonPrimitive) ?: JsonNull
    }
}

/** What one material line save or delete came to. The screen words each one; none of them is a guess. */
sealed interface MaterialLineSave {
    /** The server confirmed it. */
    data object Saved : MaterialLineSave

    /** Nothing had changed, so nothing was written (RULEBOOK §1 "Never re-save what you didn't change"). */
    data object NothingToSave : MaterialLineSave

    /** The server did not confirm in time; Firestore holds the write and sends it. */
    data object PendingSync : MaterialLineSave

    /** Offline: the rulebook says this is online only. [message] is `OFFLINE_ONLINE_ONLY_MESSAGE`. Nothing was written. */
    data class OnlineOnly(val message: String) : MaterialLineSave

    /** The rulebook refused what was typed ([message]: `materialQuantityError` / `materialContentError`). Nothing written. */
    data class Invalid(val message: String) : MaterialLineSave

    /**
     * The catalogue already has this typed material (`materialCatalogueDuplicate`). [message] is
     * `materialCatalogueDuplicateMessage`, the question to ask before the line is saved. Nothing was written.
     */
    data class Duplicate(val message: String) : MaterialLineSave

    /** `canManageMaterialLine` or `syncWriteAllowed` said no. Nothing was written. */
    data object NotAllowed : MaterialLineSave

    /** No rulebook answer: "Couldn't load the rules — try again". Nothing was written. */
    data object RulesUnavailable : MaterialLineSave

    /** The server refused it or it could not be sent; [message] is in the rulebook's words (deleted elsewhere). */
    data class Failed(val message: String) : MaterialLineSave

    /**
     * The server did not answer within `FirestoreWriter.SERVER_ANSWER_LIMIT_MILLIS` (known issue #128): saved on this
     * phone, waiting for the server; the sheet stays. [confirmation] gives [Saved] or [Failed] when it answers.
     */
    data class WaitingForServer(val confirmation: ServerConfirmation<MaterialLineSave>) : MaterialLineSave
}

/** The materials page's view of [MaterialLineEditor], so its controller is tested with a fake. */
interface MaterialLineEditing {
    /** The phone's connection: [blocked] is asked again when it changes. */
    val connection: StateFlow<Boolean>

    /** Null when a line may be saved now, else why not ([MaterialLineSave.OnlineOnly], [MaterialLineSave.RulesUnavailable]). */
    suspend fun blocked(): MaterialLineSave?

    /** [kind]: the job's collection, `projects` or `smallWorks`, for whose managers are told (a job stored in both). */
    suspend fun create(session: Session, jobId: String, input: MaterialLineInput, kind: String? = null): MaterialLineSave

    /**
     * [create] with the catalogue beside it: a typed material the catalogue already has asks first
     * ([MaterialLineSave.Duplicate]) unless [addAnyway], and one it does not have joins it once the line is saved.
     * [catalogue] is the catalogue as the server holds it ([fromServer]), or null when it did not load: the line is
     * saved, nothing is asked and nothing is added to the catalogue.
     */
    suspend fun add(
        session: Session, jobId: String, input: MaterialLineInput, catalogue: List<JsonObject>?, addAnyway: Boolean = false, kind: String? = null,
    ): MaterialLineSave

    /** [opened] is the line as the sheet opened it; [openedEditor] its stored `editedBy` / `editedByUserId`; [catalogue] as [add]. */
    suspend fun update(
        session: Session,
        jobId: String,
        id: String,
        input: MaterialLineInput,
        opened: MaterialLineInput,
        openedEditor: Pair<String?, String?>,
        catalogue: List<JsonObject>? = null,
    ): MaterialLineSave
    suspend fun delete(session: Session, id: String): MaterialLineSave
}

/**
 * A job's material lines (parity A48; iOS `MaterialsAddWithCatalogueSheet.save` → `MaterialOfflineService.saveMaterial`
 * → `FirebaseBackend.saveMaterialItem`, and the line's Delete → `MaterialOfflineService.deleteMaterial` →
 * `deleteMaterialItem`), each one document `organizations/{orgId}/materials/{id}`.
 *
 * - **Offline**: `offlineAvailability('materials.save_line')` / `('materials.delete_line')`, iOS's own ids
 *   (`OfflinePolicy.saveMaterialLine` / `.deleteMaterialLine`). The rulebook does not list them, so it answers
 *   `onlineOnly`, as iOS says (RULEBOOK §2: "material lines are not in `OFFLINE_ACTIONS`"); nothing is queued.
 * - **Checks**: `materialQuantityError`, then `materialContentError`, only when the quantity, the unit or what is in one
 *   changed (iOS `MaterialQuantityDraft.validationError(comparedWith:)`; an older 2.5 boxes line still saves a notes
 *   change).
 * - **Add**: `materialLineFields` (with `addedBy` / `addedByUserId`), then `materialLineWriteFields(null, fields).set`
 *   written whole on a new id with `writeMetadataFields(uid, 'android')`, `date` as a Timestamp and the server time as
 *   `addedAt` (iOS writes the phone's time; the rules ask nothing of it), waiting for the server as iOS awaits `setData`.
 * - **Edit**: the stored document read from the server only (a missing one is refused with the rulebook's
 *   `EDIT_OF_MISSING_DOCUMENT_MESSAGE`, never re-created: iOS `RecordWritePlan.refuseDeletedElsewhere`), then
 *   `materialLineWriteFields(opened, next)` over `materialLineFields` of the line as opened and as saved (iOS diffs the
 *   opened copy, so only the person's own changes are sent), a partial update with the write metadata, `editedBy` /
 *   `editedByUserId` and the server time as `editedAt`.
 * - **Delete**: one delete in a transaction holding only it (iOS `DocumentReference.delete()`).
 * - **Notice** ([MaterialNotices]): the job's managers are told of a new line once the server has it, never of an edit.
 * - **Who** may edit a line: `canManageMaterialLine` (RULEBOOK §28, P340; iOS `materialCanBeManagedByCurrentUser`, in
 *   Swift) over the stored line. An operative editing an older line without `addedByUserId` claims it first: an update
 *   of that one field to their own id with no write metadata, waited for, then the edit. A delete needs no claim.
 * - **The catalogue** (RULEBOOK §28, P342): [add] asks before a typed material the catalogue already has
 *   (`materialCatalogueDuplicate`), and a saved line's typed material joins it (`materialCatalogueItemFromLine`; iOS
 *   `upsertMaterialCatalogueFromMaterial`) with its own order unit, for someone who keeps the catalogue, and only when
 *   the catalogue as the server holds it was there to check against.
 *
 * @param online the phone's connection ([us.projectplanner.android.data.offline.Connectivity.isOnline]).
 */
class MaterialLineEditor(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val reader: DocumentReader,
    private val online: StateFlow<Boolean>,
    private val notices: MaterialNotices = MaterialNotices.None,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val nowMs: () -> Long = System::currentTimeMillis,
) : MaterialLineEditing {
    override val connection: StateFlow<Boolean> get() = online

    override suspend fun blocked(): MaterialLineSave? = blocked(SAVE_ACTION)

    private suspend fun blocked(action: String): MaterialLineSave? {
        val availability = engine.offlineAvailability(action) ?: return MaterialLineSave.RulesUnavailable
        if (availability == OfflineAvailability.ALLOWED_OFFLINE || online.value) return null
        return MaterialLineSave.OnlineOnly(engine.offlineOnlineOnlyMessage() ?: return MaterialLineSave.RulesUnavailable)
    }

    /** Add material (iOS `saveMaterialItem` for a line that is not stored yet). */
    override suspend fun create(session: Session, jobId: String, input: MaterialLineInput, kind: String?): MaterialLineSave {
        blocked(SAVE_ACTION)?.let { return it }
        invalid(input, opened = null)?.let { return it }
        val id = newId()
        val adder = adderName(session) ?: return MaterialLineSave.RulesUnavailable
        val people = mapOf(ADDED_BY to adder, ADDED_BY_USER_ID to session.uid)
        val fields = engine.materialLineFields(input.json(id, jobId, people), session.timeZone) ?: return MaterialLineSave.RulesUnavailable
        val write = RulebookWrite.fromAnswer(engine.materialLineWriteFields(null, fields)) ?: return MaterialLineSave.RulesUnavailable
        val (set, tokens) = timestamps(write.set) ?: return MaterialLineSave.RulesUnavailable
        val late = LateServerAnswer()
        val tell = { notices.added(session, jobId, input.name, adder, kind) }
        val result = writer.create(
            path = path(session, id),
            fields = set,
            uid = session.uid,
            trigger = SyncWriteTrigger.USER_ACTION,
            withMetadata = true,
            serverTimeFields = listOf(ADDED_AT),
            tokens = tokens,
            // iOS awaits `setData`: the server's answer, for at most 15 s, then the late answer (known issue #128).
            wait = null,
            onSettledAfterTimeout = { error ->
                late.onSettled(error)
                if (error == null) tell()
            },
        )
        if (result == WriteResult.Saved) tell()
        return outcome(result, late, isCreate = true)
    }

    /** [create], asking about a duplicate first and adding a typed material to the catalogue after (iOS `save(force:)`). */
    override suspend fun add(
        session: Session, jobId: String, input: MaterialLineInput, catalogue: List<JsonObject>?, addAnyway: Boolean, kind: String?,
    ): MaterialLineSave {
        blocked(SAVE_ACTION)?.let { return it }
        if (!addAnyway) duplicate(input, catalogue)?.let { return it }
        return create(session, jobId, input, kind).whenSaved { joinCatalogue(session, jobId, input, catalogue) }
    }

    /** Edit material (iOS `saveMaterialItem(_:organizationId:opened:)` for a stored line). */
    override suspend fun update(
        session: Session,
        jobId: String,
        id: String,
        input: MaterialLineInput,
        opened: MaterialLineInput,
        openedEditor: Pair<String?, String?>,
        catalogue: List<JsonObject>?,
    ): MaterialLineSave {
        blocked(SAVE_ACTION)?.let { return it }
        invalid(input, opened)?.let { return it }
        val path = path(session, id)
        // iOS reads the server copy first: a line deleted on another device is refused, never re-created.
        val stored = when (val read = reader.serverOnly(path)) {
            is DocumentRead.Found -> if (read.fromCache) return MaterialLineSave.Failed(RETRY_MESSAGE) else FirestoreJson.document(read.data)
            DocumentRead.Missing -> {
                val message = engine.textConstant(MISSING_MESSAGE) ?: return MaterialLineSave.RulesUnavailable
                return MaterialLineSave.Failed(message)
            }
            is DocumentRead.Failed -> return MaterialLineSave.Failed(engine.failureReasonOrRetry(read.error))
        }
        when (engine.canManageMaterialLines(session.uid, session.userDocument, session.email, listOf(stored))?.single()) {
            null -> return MaterialLineSave.RulesUnavailable
            false -> return MaterialLineSave.NotAllowed
            true -> Unit
        }
        val editor = adderName(session) ?: return MaterialLineSave.RulesUnavailable
        val before = engine.materialLineFields(
            opened.json(id, jobId, mapOf(EDITED_BY to openedEditor.first, EDITED_BY_USER_ID to openedEditor.second)),
            session.timeZone,
        ) ?: return MaterialLineSave.RulesUnavailable
        val next = engine.materialLineFields(
            input.json(id, jobId, mapOf(EDITED_BY to editor, EDITED_BY_USER_ID to session.uid)),
            session.timeZone,
        ) ?: return MaterialLineSave.RulesUnavailable
        val write = RulebookWrite.fromAnswer(engine.materialLineWriteFields(before, next)) ?: return MaterialLineSave.RulesUnavailable
        val (set, tokens) = timestamps(write.set) ?: return MaterialLineSave.RulesUnavailable
        if (!write.isEmpty) claim(session, path, stored)?.let { return it }
        val late = LateServerAnswer()
        return outcome(
            // iOS awaits `updateData`: the server's answer, at most 15 s here (#128). `editedAt` only with a change.
            writer.update(
                path = path, write = RulebookWrite(set, write.remove), uid = session.uid, trigger = SyncWriteTrigger.USER_ACTION,
                withMetadata = true, tokens = tokens, serverTimeFields = listOf(EDITED_AT), wait = null,
                onSettledAfterTimeout = late.onSettled,
            ),
            late, isCreate = false,
        ).whenSaved { joinCatalogue(session, jobId, input, catalogue) }
    }

    /** Runs [work] once the server has the line: now, or when its late answer says so. */
    private fun MaterialLineSave.whenSaved(work: () -> Unit): MaterialLineSave = when (this) {
        MaterialLineSave.Saved -> also { work() }
        is MaterialLineSave.WaitingForServer ->
            MaterialLineSave.WaitingForServer(ServerConfirmation { confirmation.outcome().also { if (it == MaterialLineSave.Saved) work() } })
        else -> this
    }

    /**
     * An operative claims an older line before they edit it (RULEBOOK §28; iOS `saveMaterialItem`): one update of
     * `addedByUserId` to their own id, no other field and no write metadata, which the security rules accept only when
     * `addedBy` names them. Until it is stored the rules refuse the edit, so the edit waits for it. Null: nothing to
     * claim, or claimed; otherwise why the edit cannot be made.
     */
    private suspend fun claim(session: Session, path: String, stored: JsonObject): MaterialLineSave? {
        if (!stored.text(ADDED_BY_USER_ID).isNullOrBlank()) return null
        val role = engine.taskViewerRole(session.userDocument) ?: return MaterialLineSave.RulesUnavailable
        if (role.flag("isOperativeMode") != true) return null
        val own = RulebookWrite(JsonObject(mapOf(ADDED_BY_USER_ID to JsonPrimitive(session.uid))), emptyList())
        return when (val result = writer.update(path, own, session.uid, SyncWriteTrigger.USER_ACTION, withMetadata = false, wait = null)) {
            WriteResult.Saved, WriteResult.NothingToWrite -> null
            WriteResult.PendingSync -> MaterialLineSave.Failed(RETRY_MESSAGE)
            else -> outcome(result)
        }
    }

    /** The question before a typed line whose material the catalogue already has is added; none for a catalogue that did not load. */
    private suspend fun duplicate(input: MaterialLineInput, catalogue: List<JsonObject>?): MaterialLineSave? {
        if (catalogue == null || !input.catalogueItemId.isNullOrBlank()) return null
        val code = input.productCode.orEmpty()
        val duplicate = engine.materialCatalogueDuplicate(input.name, code, catalogue) ?: return MaterialLineSave.RulesUnavailable
        if (duplicate.value == null) return null
        return MaterialLineSave.Duplicate(engine.materialCatalogueDuplicateMessage(input.name, code) ?: return MaterialLineSave.RulesUnavailable)
    }

    /**
     * A typed line's material joins the catalogue when `materialCatalogueItemFromLine` says so. It is given
     * `materialLineFields`' answer for the line, so the order unit and what is in one are the line's own. Nothing without
     * the catalogue as the server holds it: the item could be there already. From [scope], so a closing page never cuts
     * it; best effort, as iOS: the line is saved either way.
     */
    private fun joinCatalogue(session: Session, jobId: String, input: MaterialLineInput, catalogue: List<JsonObject>?) {
        if (catalogue == null || !input.catalogueItemId.isNullOrBlank()) return
        scope.launch {
            try {
                val by = adderName(session) ?: return@launch
                val role = engine.taskViewerRole(session.userDocument) ?: return@launch
                val id = newId()
                val line = engine.materialLineFields(input.json(id, jobId, emptyMap()), session.timeZone) ?: return@launch
                val item = engine.materialCatalogueItemFromLine(line, catalogue, role, id, nowMs(), session.uid, by)?.value ?: return@launch
                val fields = JsonObject(item.set.filterKeys { it !in item.timestampFields })
                val write = RulebookWrite.fromAnswer(engine.materialCatalogueItemWriteFields(null, fields)) ?: return@launch
                writer.create(
                    path = MaterialCatalogueEditor.path(session, item.documentId), fields = write.set, uid = session.uid,
                    trigger = SyncWriteTrigger.USER_ACTION, withMetadata = true, serverTimeFields = item.timestampFields,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The line is saved; its material can be added to the catalogue by hand.
            }
        }
    }

    /**
     * A line's Delete (iOS `deleteMaterialItem`), asked of `canManageMaterialLine` on the line as stored, as an edit is.
     * A line somebody else already deleted is gone, which is what was asked for.
     */
    override suspend fun delete(session: Session, id: String): MaterialLineSave {
        blocked(DELETE_ACTION)?.let { return it }
        val path = path(session, id)
        val result = writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) {
            val stored = read(path) ?: return@transaction
            when (engine.canManageMaterialLines(session.uid, session.userDocument, session.email, listOf(stored))?.single()) {
                null -> noAnswer()
                false -> notAllowed()
                true -> delete(path)
            }
        }
        return when (result) {
            is TransactionResult.Committed -> MaterialLineSave.Saved
            TransactionResult.RulesUnavailable -> MaterialLineSave.RulesUnavailable
            TransactionResult.NotAllowed -> MaterialLineSave.NotAllowed
            is TransactionResult.Failed -> MaterialLineSave.Failed(result.message)
        }
    }

    /** `materialQuantityError`, then `materialContentError`, only when the quantity, unit or what is in one changed. */
    private suspend fun invalid(input: MaterialLineInput, opened: MaterialLineInput?): MaterialLineSave? {
        if (opened != null && opened.quantityModel == input.quantityModel) return null
        val typed = input.quantityNumber?.let(MaterialLineInput::jsonNumber) ?: JsonPrimitive(input.quantity)
        val quantityError = engine.materialQuantityError(typed, input.orderUnit) ?: return MaterialLineSave.RulesUnavailable
        quantityError.value?.let { return MaterialLineSave.Invalid(it) }
        val contentError = engine.materialContentError(input.contentAmount.trim(), input.contentMeasure, input.orderUnit)
            ?: return MaterialLineSave.RulesUnavailable
        return contentError.value?.let { MaterialLineSave.Invalid(it) }
    }

    /**
     * The builder's `date` (epoch milliseconds, `organizationDayStartMs`) as a Firestore Timestamp: swapped for a token
     * the writer turns into one, as iOS writes `Timestamp(ms:)`. A `null` date stays out of [RulebookWrite.set] (the
     * builder only gives one for a real day). Null when the value is not a whole number (never written as a guess).
     */
    private fun timestamps(set: JsonObject): Pair<JsonObject, Map<String, Any?>>? {
        val value = set[DATE] ?: return set to emptyMap()
        val ms = (value as? JsonPrimitive)?.takeUnless { it.isString }?.let { it.longOrNull ?: it.content.toDoubleOrNull()?.toLong() }
            ?: return null
        return JsonObject(set + (DATE to JsonPrimitive(DATE_TOKEN))) to mapOf(DATE_TOKEN to writer.timestamp(ms))
    }

    /** A save that asked for the server's answer: Pending sync means the 15 s ran out, so it waits for the late answer. */
    private fun outcome(result: WriteResult, late: LateServerAnswer, isCreate: Boolean): MaterialLineSave =
        if (result != WriteResult.PendingSync) outcome(result)
        else MaterialLineSave.WaitingForServer(ServerConfirmation { late.await()?.let { outcome(writer.outcomeOf(it, isCreate)) } ?: MaterialLineSave.Saved })

    private fun outcome(result: WriteResult): MaterialLineSave = when (result) {
        WriteResult.Saved -> MaterialLineSave.Saved
        WriteResult.NothingToWrite -> MaterialLineSave.NothingToSave
        WriteResult.PendingSync -> MaterialLineSave.PendingSync
        WriteResult.RulesUnavailable -> MaterialLineSave.RulesUnavailable
        WriteResult.NotAllowed -> MaterialLineSave.NotAllowed
        is WriteResult.Refused -> MaterialLineSave.Failed(result.message)
        is WriteResult.Failed -> MaterialLineSave.Failed(result.message)
    }

    /**
     * Who added or edited the line (`addedBy` / `editedBy`). iOS: `userStore.currentUser?.fullName ?? email ?? "Unknown"`,
     * where `fullName` is "first surname", or the email when both are blank (Swift, `AppUser.fullName`). Android asks the
     * rulebook's `rosterPersonName(users/{uid})`, then the email, then "Unknown", as the catalogue's creator (known issue
     * #240, proposal P82 (c)). Null without a rulebook answer.
     */
    internal suspend fun adderName(session: Session): String? {
        val name = engine.rosterPersonName(session.userDocument)?.trim() ?: return null
        return name.ifEmpty { null } ?: session.email?.trim()?.ifEmpty { null } ?: UNKNOWN
    }

    companion object {
        /** iOS `OfflinePolicy.saveMaterialLine` / `.deleteMaterialLine`; not in `OFFLINE_ACTIONS`, so online only. */
        const val SAVE_ACTION = "materials.save_line"
        const val DELETE_ACTION = "materials.delete_line"
        private const val ADDED_AT = "addedAt"
        private const val EDITED_AT = "editedAt"
        private const val ADDED_BY = "addedBy"
        private const val ADDED_BY_USER_ID = "addedByUserId"
        private const val EDITED_BY = "editedBy"
        private const val EDITED_BY_USER_ID = "editedByUserId"
        private const val DATE = "date"
        private const val DATE_TOKEN = "__material_line_date__"
        private const val UNKNOWN = "Unknown"
        private const val MISSING_MESSAGE = "EDIT_OF_MISSING_DOCUMENT_MESSAGE"
        /** The writer's own fallback words when Firestore gives none ([FirestoreWriter]). */
        private const val RETRY_MESSAGE = "Please try again."

        fun path(session: Session, id: String) = "organizations/${session.organizationId}/materials/$id"
    }
}
