package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import us.projectplanner.android.data.offline.OutboxEntry
import us.projectplanner.android.data.offline.OutboxOperation
import us.projectplanner.android.data.offline.OutboxStore
import us.projectplanner.android.data.offline.PartialUpdatePayload
import us.projectplanner.android.data.offline.RefusedReplay
import us.projectplanner.android.data.offline.before
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SensitiveProfileWrite
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.detailsKeptHere
import us.projectplanner.android.rulebook.myWorksPicksPath
import us.projectplanner.android.rulebook.myWorksPicksWriteFields
import us.projectplanner.android.rulebook.offlineOnlineOnlyMessage
import us.projectplanner.android.rulebook.sensitiveProfileDocPath
import us.projectplanner.android.rulebook.sensitiveProfileChangeFields
import us.projectplanner.android.rulebook.userNotificationPreferenceFieldPatch
import us.projectplanner.android.rulebook.userProfileWriteFields
import java.util.UUID

/** What one own-account save came to. The screen words each one; none of them is a guess. */
sealed interface OwnSave {
    /** The server confirmed it. */
    data object Saved : OwnSave

    /** Nothing had changed: nothing was written (RULEBOOK §1). */
    data object NothingToSave : OwnSave

    /** Firestore holds it and sends it when it can: "Pending sync" (`OFFLINE_PENDING_SYNC_LABEL`). */
    data object PendingSync : OwnSave

    /** Offline: kept in the phone's queue (the sync list) and sent when the connection returns (RULEBOOK §2). */
    data object Queued : OwnSave

    /** Offline and the rulebook says this change is online only: nothing was written. [message] is the rulebook's. */
    data class OnlineOnly(val message: String) : OwnSave

    /** The rulebook refused the values; [code] is its reason (`too_long`, `missing_user`). Nothing was written. */
    data class Invalid(val code: String) : OwnSave

    /** No rulebook answer: "Couldn't load the rules — try again". Nothing was written. */
    data object RulesUnavailable : OwnSave

    /** The server refused it, or it could not be sent or kept to be sent. [message] is in the rulebook's words. */
    data class Failed(val message: String) : OwnSave

    /**
     * Online, the save joined a change already in the phone's queue, and the queue then let it go unsent (the server
     * refused it for good, or it was discarded from the sync list). The queue's own refusal says why
     * ([us.projectplanner.android.data.offline.OutboxReplayer.refused]).
     */
    data object NotSent : OwnSave
}

/**
 * The signed-in person's own account writes (wave 3 slice 1): My Profile's mobile number and billing details (A18), My
 * notifications' switches (A19) and the ⚙ My list (A38). Every field comes from a rulebook write builder; this class
 * only routes the answer: online through [FirestoreWriter], offline into the queue ([OutboxStore]) when the rulebook
 * allows the action offline (`offlineAvailability`, RULEBOOK §2), otherwise nothing.
 *
 * Only ever the signed-in person's own documents (`users/{uid}`, `users/{uid}/private/taxIds`,
 * `organizations/{orgId}/worksListPicks/{uid}`), with the session's own uid; who may edit them is the security rules'
 * (each person their own) and, for the billing details, `canViewSensitiveProfile`, which the page asks first.
 */
class OwnAccountWriter(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val outbox: OutboxStore,
    private val online: StateFlow<Boolean>,
    private val now: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    /**
     * How long an online My list that joined the queue waits for the queue to send it before it shows Pending sync:
     * iOS's write wait ([FirestoreWriter.DEFAULT_WAIT_MILLIS], `FirestoreWriteAck.defaultTimeoutSeconds`).
     */
    private val queueWaitMillis: Long = FirestoreWriter.DEFAULT_WAIT_MILLIS,
    /** Where billing details the server confirms late remove their old copies, and a late refusal gets its words; it outlives the page. */
    private val lateScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    /**
     * A change that was said to wait for the server was refused after all: its action id ([PROFILE_ACTION], [TOGGLES_ACTION],
     * [MY_LIST_ACTION]) and why, null without a rulebook answer. The app says it ([LateRefusals.refusedFor]).
     */
    private val lateRefused: (session: Session, actionId: String, why: String?) -> Unit = { _, _, _ -> },
) {
    private val taxIds = TaxIdsSave(engine, writer, lateScope)
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }

    /**
     * My Profile's mobile number (iOS `UserStore.updateOwnMobileNumber` → `FirebaseBackend.patchUserIdentity`): the
     * fields `userProfileWriteFields(stored, { mobileNumber })` names, as a partial update of `users/{uid}` with the
     * write metadata. A blank number clears it (`null`, removed only when one is stored). Allowed offline
     * (`profile.own_fields`).
     *
     * The copy onto the person's own Operatives row (iOS `UserStore.linkedRowCopy`, web `syncLinkedOperative`) is not
     * made yet. The rulebook has the functions (`linkedRosterRowFor`, `linkedRosterRowProfileFields`); what Android
     * lacks is Map arguments in the [RulebookEngine] bridge (iOS passes `emailClaims` as a JS Map), a read of the
     * `userEmails` claims, and wrappers for those two functions. Planned as a follow-up slice (known issue #47).
     *
     * @param storedUser the live `users/{uid}` document as stored (the builder's `before`).
     * @param queuedMobile the number this page queued offline and not yet in [storedUser], or null. When there is one,
     *   it is the builder's `before` and the new value is queued too (the queue merges it; the later value wins), so a
     *   number put back to the stored one is still written and the queued one is never replayed over it.
     * In a company that is not their own the number is that company's own of them (`detailsKeptHere`, 1.195.0): it goes on its
     * record (`memberDetailsWrites`, [memberDetailsSplit]; web `ownDetailsSave.ts`) and never on `users/{uid}`. A queued one is
     * split when it is sent ([us.projectplanner.android.data.offline.OutboxReplayer]).
     *
     * @param shownMobile the number the page showed as saved, "" for none: in such a company the builder's `before`, as
     *   [storedUser] is the account. Null: not known.
     * @param onConfirmedLater the answer was [OwnSave.PendingSync] and the server has confirmed the number since.
     */
    suspend fun saveMobileNumber(
        session: Session,
        storedUser: JsonObject,
        mobileNumber: String,
        queuedMobile: String? = null,
        shownMobile: String? = null,
        onConfirmedLater: () -> Unit = {},
    ): OwnSave {
        // Text-field tidying only, as iOS and web trim the field before saving.
        val next = mobileNumber.trim()
        val home = homeOrganizationOf(storedUser) ?: homeOrganizationOf(session.userDocument)
        val keptHere = engine.detailsKeptHere(session.organizationId, home) ?: return OwnSave.RulesUnavailable
        val stored = if (keptHere) JsonObject(listOfNotNull(shownMobile?.trim()?.ifEmpty { null }?.let { MOBILE_NUMBER to JsonPrimitive(it) }).toMap()) else storedUser
        val before = queuedMobile?.trim()?.let { queued ->
            JsonObject(if (queued.isEmpty()) stored - MOBILE_NUMBER else stored + (MOBILE_NUMBER to JsonPrimitive(queued)))
        } ?: stored
        val answer = engine.userProfileWriteFields(
            before,
            JsonObject(mapOf(MOBILE_NUMBER to if (next.isEmpty()) JsonNull else JsonPrimitive(next))),
        ) ?: return OwnSave.RulesUnavailable
        val write = RulebookWrite.fromAnswer(answer) ?: return OwnSave.RulesUnavailable
        if (write.isEmpty) return OwnSave.NothingToSave
        val had = if (keptHere && shownMobile == null && queuedMobile == null) null else write.before(before)
        val payload = PartialUpdatePayload(userPath(session), write.set, write.remove, withMetadata = true, before = had)
        if (queuedMobile != null) return queue(session, PROFILE_ACTION, payload)
        // One waiting for another company ends up in another document when either of the two keeps its own of them.
        val apart: suspend (OutboxEntry) -> Boolean = { waiting ->
            waiting.organizationId.trim() != session.organizationId.trim() && (keptHere || engine.detailsKeptHere(waiting.organizationId, home) == true)
        }
        if (!keptHere) return partial(session, PROFILE_ACTION, userPath(session), write, withMetadata = true, had, onConfirmedLater, apart)
        return throughQueue(session, PROFILE_ACTION, payload, apart) ?: onThisCompanysRecord(session, home, write, onConfirmedLater)
    }

    /** [write], of `users/{uid}`, in a company that is not the person's own ([memberDetailsSplit]). */
    private suspend fun onThisCompanysRecord(session: Session, home: JsonElement?, write: RulebookWrite, onConfirmedLater: () -> Unit): OwnSave {
        val split = memberDetailsSplit(
            engine, writer, session.organizationId, home, session.uid, write.set, write.remove, serverTimeFields = emptyList(),
            writerUserId = session.uid, writerIsAdmin = false,
        ) ?: return OwnSave.RulesUnavailable
        if (split.refused.isNotEmpty()) return OwnSave.Failed(NOT_SENT)
        return outcome(writer.batch(split.ops(session.uid), session.uid, SyncWriteTrigger.USER_ACTION, onSettledAfterTimeout = answeredLate(session, PROFILE_ACTION, onConfirmedLater)))
    }

    /**
     * My notifications' Save (iOS `AppSettingsStore.updateNotifications`): only the switches that changed, as
     * `userNotificationPreferenceFieldPatch(changed)` gives them (dotted `notificationPreferences.<key>`), a partial
     * update of `users/{uid}` with the write metadata. Allowed offline (`notifications.own_toggles`).
     *
     * @param storedUser the `users/{uid}` document the page showed, for a change kept through a sign-out; null: not known.
     */
    suspend fun saveNotificationToggles(session: Session, changed: Map<String, Boolean>, storedUser: JsonObject? = null): OwnSave {
        if (changed.isEmpty()) return OwnSave.NothingToSave
        val patch = engine.userNotificationPreferenceFieldPatch(changed) ?: return OwnSave.RulesUnavailable
        val write = RulebookWrite(patch)
        if (write.isEmpty) return OwnSave.NothingToSave
        return partial(session, TOGGLES_ACTION, userPath(session), write, withMetadata = true, before = storedUser?.let { write.before(it) })
    }

    /**
     * My Profile's billing details (iOS `UserStore.updateUserBillingProfile` / `queueOwnBillingProfile`):
     * `sensitiveProfileChangeFields` with only the number that was typed (1.190.0, point 43; null: not touched here, "":
     * taken off), over the stored document read in the same transaction ([TaxIdsSave.change]), so the other number stays as
     * somebody else left it. `updatedAt` is the server time and there is **no write metadata**: web
     * `firestore.rules` (`users/{uid}/private/taxIds`) allows only `utrNumber`, `vatNumber`, `updatedByUserId` and
     * `updatedAt`, and iOS and web write it so. Allowed offline (`profile.own_fields`): the typed number alone is queued and
     * the same transaction runs when it is sent; online too while an older one is still queued ([throughQueue]).
     * Once the server has it, and never before, the old copies on `users/{uid}` are removed ([TaxIdsSave]).
     *
     * @param shownVat what the page showed as stored ([shownUtr] too): what a change kept through a sign-out is compared with.
     */
    suspend fun saveBillingDetails(session: Session, vatNumber: String?, utrNumber: String?, shownVat: String? = null, shownUtr: String? = null): OwnSave {
        val path = engine.sensitiveProfileDocPath(session.uid) ?: return OwnSave.RulesUnavailable
        // Too long, say: told before anything is queued or sent. What is written is worked out over the stored numbers.
        when (val built = engine.sensitiveProfileChangeFields(null, null, utrNumber, vatNumber, session.uid)) {
            null -> return OwnSave.RulesUnavailable
            is SensitiveProfileWrite.Refused -> return OwnSave.Invalid(built.error)
            is SensitiveProfileWrite.Fields -> Unit
        }
        fun numbers(vat: String?, utr: String?) = JsonObject(listOfNotNull(vat?.let { "vatNumber" to JsonPrimitive(it) }, utr?.let { "utrNumber" to JsonPrimitive(it) }).toMap())
        val shown = numbers(shownVat.takeIf { vatNumber != null }, shownUtr.takeIf { utrNumber != null }).takeIf { it.isNotEmpty() }
        val typed = PartialUpdatePayload(
            path, numbers(vatNumber, utrNumber), withMetadata = false, replacesDocument = true, serverTimeFields = listOf(UPDATED_AT), taxNumbersOnly = true, before = shown,
        )
        return throughQueue(session, PROFILE_ACTION, typed)
            ?: when (val change = taxIds.change(session.uid, path, vatNumber, utrNumber, session.uid, SyncWriteTrigger.USER_ACTION)) {
                TaxIdsChange.Saved -> OwnSave.Saved
                is TaxIdsChange.Refused -> OwnSave.Invalid(change.error)
                TaxIdsChange.RulesUnavailable -> OwnSave.RulesUnavailable
                is TaxIdsChange.Failed -> OwnSave.Failed(change.message)
                // A trigger the rulebook refuses is a programming mistake, and only a kept change is overtaken; nothing was written.
                TaxIdsChange.NotAllowed, is TaxIdsChange.Overtaken -> OwnSave.Failed(NOT_SENT)
            }
    }

    /**
     * The ⚙ My list's Save (iOS `MyWorksPicksModel.save` → `FirebaseBackend.myWorksPicksWrite` / `writeMyWorksPicks`):
     * `myWorksPicksWriteFields(kind, ids)` set-merged into `myWorksPicksPath(orgId, uid)` with `updatedAt` as the server
     * time and **no write metadata** (`builderWritesMetadata('myWorksPicksWriteFields')` is false, RULEBOOK §36 P40; web
     * `firestore.rules` `worksListPicks/{uid}`: only `projects`, `smallWorks` and `updatedAt == request.time`).
     * Online, a slow server leaves it to Firestore's own queue (Pending sync), as iOS. Offline, it is queued as a
     * set-merge ([PartialUpdatePayload.mergesDocument]) when the rulebook allows `works.my_list` offline
     * (`offlineAvailability`, 1.124.0, P59), and replayed through [FirestoreWriter.setMerge]; otherwise
     * [OwnSave.OnlineOnly] with nothing written. The queue asks the rulebook, never this class.
     *
     * Online while an earlier My list of this document is still queued (retrying, behind other changes, or stopped at
     * the try limit), the save goes into the queue too, so the two are sent in the order they were made and the older
     * one never lands over the newer (iOS gets this from Firestore's queue, which keeps writes in order). It joins the
     * queued one when it can (the later list of a kind wins), else waits behind it. Plumbing, not a rule.
     *
     * The save then waits for the queue to send it, as iOS waits for Firestore's answer (`MyWorksPicksSaveOutcome.run`,
     * [queueWaitMillis]): sent → [OwnSave.Saved]; still waiting → [OwnSave.Queued] (Pending sync); left unsent →
     * [OwnSave.NotSent].
     *
     * @param onHandedOver called once, when Firestore or the phone's queue holds the list (iOS `MyWorksPicksModel.save`
     *   returning): the ⚙ picker closes here. Never called when nothing was handed over (no rulebook answer, online only
     *   while offline), so the picker can stay open and say so, as iOS's throwing `save` does.
     * @param storedIds the list as the picker had it stored, for a change kept through a sign-out (`keptChangeDecision`); null:
     *   not known.
     */
    suspend fun saveMyWorksPicks(
        session: Session, kind: String, ids: List<String>, storedIds: List<String>? = null, onHandedOver: () -> Unit = {},
    ): OwnSave {
        val path = engine.myWorksPicksPath(session.organizationId, session.uid) ?: return OwnSave.RulesUnavailable
        val fields = engine.myWorksPicksWriteFields(kind, ids) ?: return OwnSave.RulesUnavailable
        val serverTime = listOf(UPDATED_AT)
        val isOnline = online.value
        if (!isOnline || myListQueued(session, path)) {
            val (queued, id) = queueWithId(
                session, MY_LIST_ACTION,
                PartialUpdatePayload(
                    path, fields, withMetadata = false, serverTimeFields = serverTime, mergesDocument = true,
                    before = storedIds?.let { stored -> JsonObject(fields.mapValues { if (stored.isEmpty()) JsonNull else JsonArray(stored.map(::JsonPrimitive)) }) },
                ),
            )
            if (queued == OwnSave.Queued) onHandedOver()
            if (!isOnline) return queued
            if (queued == OwnSave.Queued && id != null) return sentOrWaiting(id)
            // Online, a rulebook that no longer allows it offline never stops an online save: it is written now.
            if (queued !is OwnSave.OnlineOnly) return queued
        }
        return outcome(
            writer.setMerge(
                path = path,
                fields = fields,
                uid = session.uid,
                trigger = SyncWriteTrigger.USER_ACTION,
                withMetadata = false,
                serverTimeFields = serverTime,
                onSettledAfterTimeout = answeredLate(session, MY_LIST_ACTION, isCreate = true),
                onSending = onHandedOver,
            ),
        )
    }

    /**
     * The My list fields this account queued offline for the open organisation and not yet sent, merged oldest first
     * (the later list of a kind wins), without the server-time fields; null when none is queued. The list shows them
     * over the stored document until they are sent, as iOS shows a save Firestore holds on the phone
     * (`MyWorksPicksModel.start` applies the written list at once). Plumbing: what was queued, decided by nothing here.
     */
    fun queuedMyWorksPicks(session: Session): Flow<JsonObject?> = flow {
        val path = engine.myWorksPicksPath(session.organizationId, session.uid)
        if (path.isNullOrBlank()) {
            emit(null)
            return@flow
        }
        emitAll(outbox.entries.map { entries -> queuedFields(entries, session, path) }.distinctUntilChanged())
    }

    private fun queuedFields(entries: List<OutboxEntry>, session: Session, path: String): JsonObject? {
        val fields = LinkedHashMap<String, JsonElement>()
        for (entry in entries) {
            val payload = myListPayload(entry, session, path) ?: continue
            payload.set.forEach { (key, value) -> if (key !in payload.serverTimeFields) fields[key] = value }
        }
        return fields.takeIf { it.isNotEmpty() }?.let(::JsonObject)
    }

    /** True when a My list of [path] for this account and organisation is in the queue (any state). */
    private suspend fun myListQueued(session: Session, path: String): Boolean {
        outbox.load()
        return outbox.entries.value.any { myListPayload(it, session, path) != null }
    }

    /** [entry]'s payload when it is a queued My list of [path] for [session]'s account and organisation, else null. */
    private fun myListPayload(entry: OutboxEntry, session: Session, path: String): PartialUpdatePayload? {
        if (entry.actionId != MY_LIST_ACTION || entry.operation != OutboxOperation.PARTIAL_UPDATE) return null
        if (entry.userId.trim() != session.uid.trim() || entry.organizationId.trim() != session.organizationId.trim()) return null
        val payload = runCatching { json.decodeFromJsonElement<PartialUpdatePayload>(entry.payload) }.getOrNull() ?: return null
        return payload.takeIf { it.documentPath == path && it.mergesDocument }
    }

    /**
     * The refused replays of this account's My list in the open organisation that name [kind] (`projects` or
     * `smallWorks`): the list says "Your list was not saved." for them, as iOS `MyWorksPicksModel.show(.refused)` does,
     * instead of the general refusal alert (iOS has none for My list). Plumbing only.
     */
    suspend fun refusedMyList(refused: List<RefusedReplay>, session: Session, kind: String): List<RefusedReplay> {
        val path = engine.myWorksPicksPath(session.organizationId, session.uid) ?: return emptyList()
        return refused.filter { r -> myListPayload(r.entry, session, path)?.set?.containsKey(kind) == true }
    }

    private suspend fun partial(
        session: Session,
        actionId: String,
        path: String,
        write: RulebookWrite,
        withMetadata: Boolean,
        before: JsonObject? = null,
        onConfirmedLater: () -> Unit = {},
        apart: suspend (OutboxEntry) -> Boolean = { false },
    ): OwnSave {
        throughQueue(session, actionId, PartialUpdatePayload(path, write.set, write.remove, withMetadata, before = before), apart)?.let { return it }
        return outcome(
            writer.update(
                path = path,
                write = write,
                uid = session.uid,
                trigger = SyncWriteTrigger.USER_ACTION,
                withMetadata = withMetadata,
                onSettledAfterTimeout = answeredLate(session, actionId, onConfirmedLater),
            ),
        )
    }

    /** The server's answer to a change of [actionId] whose wait had run out, or whose page was left: a refusal has no page to say it. */
    private fun answeredLate(session: Session, actionId: String, onConfirmed: () -> Unit = {}, isCreate: Boolean = false): (Throwable?) -> Unit = { error ->
        if (error == null) onConfirmed() else lateScope.launch {
            val why = when (val refused = writer.outcomeOf(error, isCreate)) {
                is WriteResult.Refused -> refused.message
                is WriteResult.Failed -> refused.message
                else -> null
            }
            lateRefused(session, actionId, why)
        }
    }

    /**
     * [payload] through the phone's queue when it must go that way, else null: the caller then writes it now. Offline it is
     * always queued. Online it is queued while an older change of the same document is still waiting there (retrying,
     * behind other changes, or stopped at the try limit): sent at once, the older one would land over it later (known
     * issue #735). It then waits for the queue to send it ([sentOrWaiting]), as My list's save does. Plumbing, not a rule.
     * [apart]: a waiting one that is queued for the same document and ends up in another.
     */
    private suspend fun throughQueue(
        session: Session, actionId: String, payload: PartialUpdatePayload, apart: suspend (OutboxEntry) -> Boolean = { false },
    ): OwnSave? {
        val isOnline = online.value
        if (isOnline && !olderIsQueued(session, actionId, payload, apart)) return null
        val (queued, id) = queueWithId(session, actionId, payload)
        return when {
            !isOnline -> queued
            queued == OwnSave.Queued && id != null -> sentOrWaiting(id)
            // Online, a rulebook that no longer allows it offline never stops an online save: it is written now.
            queued is OwnSave.OnlineOnly -> null
            else -> queued
        }
    }

    /** True while the queue holds a change of [payload]'s document, made the same way, by this account (any state), and not [apart]. */
    private suspend fun olderIsQueued(session: Session, actionId: String, payload: PartialUpdatePayload, apart: suspend (OutboxEntry) -> Boolean): Boolean {
        outbox.load()
        return outbox.entries.value.any { entry ->
            entry.actionId == actionId && entry.operation == OutboxOperation.PARTIAL_UPDATE && entry.userId.trim() == session.uid.trim() &&
                runCatching { json.decodeFromJsonElement<PartialUpdatePayload>(entry.payload) }.getOrNull()?.documentPath == payload.documentPath && !apart(entry)
        }
    }

    /**
     * An online save in the queue as [id]: waits up to [queueWaitMillis] for the queue to send it. Sent →
     * [OwnSave.Saved]; still queued → [OwnSave.Queued]; gone unsent (refused, discarded) → [OwnSave.NotSent].
     */
    private suspend fun sentOrWaiting(id: String): OwnSave {
        val left = withTimeoutOrNull(queueWaitMillis) { outbox.entries.first { list -> list.none { it.id == id } } } != null
        return when {
            !left -> OwnSave.Queued
            outbox.wasSent(id) -> OwnSave.Saved
            else -> OwnSave.NotSent
        }
    }

    private suspend fun queue(session: Session, actionId: String, payload: PartialUpdatePayload): OwnSave =
        queueWithId(session, actionId, payload).first

    /** [queue], with the id the change waits under ([OutboxStore.enqueueWithId]); null when nothing was queued. */
    private suspend fun queueWithId(session: Session, actionId: String, payload: PartialUpdatePayload): Pair<OwnSave, String?> {
        val entry = OutboxEntry(
            id = newId(),
            actionId = actionId,
            operation = OutboxOperation.PARTIAL_UPDATE,
            organizationId = session.organizationId,
            userId = session.uid,
            entityId = payload.documentPath,
            payload = json.encodeToJsonElement(payload) as JsonObject,
            createdAtMs = now(),
        )
        val (result, id) = outbox.enqueueWithId(entry)
        return when (result) {
            OutboxStore.EnqueueResult.Queued -> OwnSave.Queued to id
            OutboxStore.EnqueueResult.RulesUnavailable -> OwnSave.RulesUnavailable to null
            OutboxStore.EnqueueResult.OnlineOnly -> onlineOnly() to null
            // The phone could not keep it (no space left, say): not saved, and what was typed stays on the page.
            OutboxStore.EnqueueResult.NotKept -> OwnSave.Failed(NOT_SENT) to null
        }
    }

    /** Offline and online only: the rulebook's `OFFLINE_ONLINE_ONLY_MESSAGE`; nothing was written. */
    private suspend fun onlineOnly(): OwnSave =
        engine.offlineOnlineOnlyMessage()?.let { OwnSave.OnlineOnly(it) } ?: OwnSave.RulesUnavailable

    private fun outcome(result: WriteResult): OwnSave = when (result) {
        WriteResult.Saved -> OwnSave.Saved
        WriteResult.NothingToWrite -> OwnSave.NothingToSave
        WriteResult.PendingSync -> OwnSave.PendingSync
        WriteResult.RulesUnavailable -> OwnSave.RulesUnavailable
        is WriteResult.Refused -> OwnSave.Failed(result.message)
        is WriteResult.Failed -> OwnSave.Failed(result.message)
        // A trigger the rulebook refuses is a programming mistake; nothing was written.
        WriteResult.NotAllowed -> OwnSave.Failed(NOT_SENT)
    }

    private fun userPath(session: Session) = "users/${session.uid}"

    companion object {
        /** RULEBOOK §2 `OFFLINE_ACTIONS` ids (names only; whether each works offline is `offlineAvailability`'s answer). */
        const val PROFILE_ACTION = "profile.own_fields"
        const val TOGGLES_ACTION = "notifications.own_toggles"
        const val PASSWORD_ACTION = "account.password"

        /**
         * The My list Save (proposal P59). Allowed offline from rulebook 1.124.0 (owner decision, 9 Dec); the
         * rulebook's `offlineAvailability` answer decides, never this class.
         */
        const val MY_LIST_ACTION = "works.my_list"

        /** The server-time field iOS and web add to the tax ids and My list documents (the rules ask for it). */
        const val UPDATED_AT = "updatedAt"

        private const val MOBILE_NUMBER = "mobileNumber"

        private const val NOT_SENT = "This change couldn't be sent."
    }
}
