package us.projectplanner.android.data.offline

import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.doubleOrNull
import us.projectplanner.android.data.BookingCancelledNotices
import us.projectplanner.android.data.CancelledBooking
import us.projectplanner.android.data.ChangedBooking
import us.projectplanner.android.data.DailyOverviewInput
import us.projectplanner.android.data.OvertimeReopenNotices
import us.projectplanner.android.data.bookingPermissionRef
import us.projectplanner.android.data.jobOfBooking
import us.projectplanner.android.data.jobWithId
import us.projectplanner.android.data.write.CreateDocumentFields
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.TransactionResult
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.rulebook.BookingRef
import us.projectplanner.android.rulebook.CreateDocument
import us.projectplanner.android.rulebook.KeptBefore
import us.projectplanner.android.rulebook.KeptChangeDecision
import us.projectplanner.android.rulebook.OfflineDeleteDecision
import us.projectplanner.android.rulebook.OfflineOrganizationReadDecision
import us.projectplanner.android.rulebook.OfflineRefusalDecision
import us.projectplanner.android.rulebook.OfflineReplaceDecision
import us.projectplanner.android.rulebook.OfflineReplaceResult
import us.projectplanner.android.rulebook.OfflineSyncResultKind
import us.projectplanner.android.rulebook.OfflineSyncResultReason
import us.projectplanner.android.rulebook.QueuedBookingDelete
import us.projectplanner.android.rulebook.QueuedReplaceTarget
import us.projectplanner.android.rulebook.ReplaceLiveTarget
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.ServerCopyState
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.bookingJobId
import us.projectplanner.android.rulebook.bookingJobLabel
import us.projectplanner.android.rulebook.bookingReplaceWrites
import us.projectplanner.android.rulebook.bookingReplayRefusedIsFinal
import us.projectplanner.android.rulebook.bookingTombstonePath
import us.projectplanner.android.rulebook.bookingTombstoneWriteFields
import us.projectplanner.android.rulebook.canDeleteBooking
import us.projectplanner.android.rulebook.clashJobPlaceLabel
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.keptChangeDecision
import us.projectplanner.android.rulebook.normalizeDocumentId
import us.projectplanner.android.rulebook.offlineBookingRefusedReason
import us.projectplanner.android.rulebook.offlineDeleteRefusalDecision
import us.projectplanner.android.rulebook.offlineDeleteReplayDecision
import us.projectplanner.android.rulebook.offlineLookIsFinal
import us.projectplanner.android.rulebook.offlineReplaceOrganizationReadDecision
import us.projectplanner.android.rulebook.offlineReplaceRefusalDecision
import us.projectplanner.android.rulebook.offlineReplaceReplayDecision
import us.projectplanner.android.rulebook.offlineSyncResultRows
import us.projectplanner.android.rulebook.parseBookings
import us.projectplanner.android.rulebook.parseHolidays
import us.projectplanner.android.rulebook.parseManagerSiteBookings
import us.projectplanner.android.rulebook.replayRefusedIsFinal
import us.projectplanner.android.rulebook.secondBookingPlaceLabel
import us.projectplanner.android.rulebook.textConstant

/**
 * Replays queued booking and leave changes (RULEBOOK §2). The twin of the booking half of iOS
 * `OfflineSyncCoordinator` (`execute`, `replayDelete`, `replayReplace`, `recordEditRefused`) with
 * `FirebaseBackend+OfflineDelete.swift` and `+OfflineReplace.swift`. Every decision is the rulebook's:
 *
 * - an edit is a partial update; a refusal is final only when `bookingReplayRefusedIsFinal` says so, and is then a "Not
 *   synced" row (`edit`). `offlineDeleteRefusalDecision` reads the code: not-found → `missing`, and the person reads
 *   `BOOKING_REPLAY_REFUSED_MESSAGE`; permission-denied → its real reason, as a new booking's below;
 * - a create the server refuses for good is a row there too (`create`, 1.198.0 P953), with the reason of
 *   `offlineBookingRefusedReason`, and the person reads that reason ([refusedForAReason]);
 * - a create (and a leave request) goes through [FirestoreWriter.createDocument] with the create builder's answer as
 *   it was queued (its `timestampFields` as Timestamps, RULEBOOK §1 "Create documents"). A manager schedule booking's
 *   create is written the same way since 1.124.0 (web P52, `managerSiteBookingCreateDocument`). An edit whose
 *   fields carry a date-like field as an instant ([FirestoreWriter.editWaitsOnP51]) waits, kept and not counted as a
 *   try (known issue #49, open for edits);
 * - a delete reads the live booking and its tombstone in one transaction and asks `offlineDeleteReplayDecision`; only
 *   `apply` writes (the delete and its tombstone, `bookingTombstoneWriteFields` + server `deletedAt`). A server
 *   refusal is `offlineDeleteRefusalDecision`'s;
 * - a Replace reads the new booking, every replaced booking and their tombstones in one transaction and asks
 *   `offlineReplaceReplayDecision`; `apply` / `createOnly` write the create and the deletes it lists
 *   (`bookingReplaceWrites`). A refusal is `offlineReplaceRefusalDecision`'s: decide once more, a second
 *   permission-denied is final.
 *
 * A delete's `mayDelete` is `canDeleteBooking` for the signed-in person on the live booking and its job (known issue
 * #50), as iOS `FirebaseBackend.offlineDeleteAllowed` (`JobAccessContext.bookingRemoveAction == "delete"`, the same
 * rulebook answer): null, so the security rules decide, when this phone cannot judge it (another organisation's or
 * account's item, no viewer yet, the job not loaded, or no rulebook answer). A Replace passes it for each booking it
 * removes, as iOS `replaceBookingOffline` does; `mayCreate` is not passed (iOS passes none: the security rules decide).
 * The zone a fingerprint is compared in is the one it was taken in, kept with the queued item.
 *
 * A create whose reply was lost (the server stored it, then the app was closed before the item left the queue) is never
 * written a second time: a booking asks `offlineReplaceReplayDecision` with nothing to replace (its new booking "already
 * exists or is tombstoned" → `alreadyApplied`, "never re-created"), and a leave request that is already stored is left as
 * it is. A second whole-document write would put back what somebody changed, or approved, since.
 *
 * @param context the session open now ([ReplaySessionContext]); null judges nothing (the security rules decide).
 */
internal class BookingReplay(
    private val writer: FirestoreWriter,
    private val engine: RulebookEngine,
    private val results: OfflineSyncResultStore?,
    private val now: () -> Long,
    private val context: ReplaySessionContext? = null,
    /** "Booking cancelled" for a booking the replay deleted, with the copy it read (RULEBOOK §13 1.138.0). */
    private val cancelled: BookingCancelledNotices = BookingCancelledNotices.None,
    /** The overtime reopen notice for a booking the replay changed or deleted (RULEBOOK §25). */
    private val reopened: OvertimeReopenNotices = OvertimeReopenNotices.None,
    /** The sync list's title of a change that is no booking. */
    private val titleOf: (OutboxEntry) -> String? = { null },
) {
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * A queued create or edit. [late] hears a write Firestore held past its wait (see [FirestoreWriter.update]). [handOver]
     * hears true right before Firestore gets it ([OutboxStore.handedOver]), and false when it is not with it after all.
     */
    suspend fun save(entry: OutboxEntry, payload: BookingSavePayload, late: (Throwable?) -> Unit, handOver: suspend (Boolean) -> Unit): ReplayOutcome {
        val path = bookingPath(entry, payload.collection, payload.documentId)
        // An edit carrying a date-like field as an instant has the create's P51 hazard (a number in `date` drops the
        // booking out of every `date >=` listener): it waits like a create, nothing written (known issue #49).
        if (!payload.isCreate && writer.editWaitsOnP51(path, payload.set)) {
            return ReplayOutcome.Retry(WAITS_FOR_UPDATE, countsAsAttempt = false)
        }
        val document = if (payload.isCreate) payload.createDocument() else null
        if (payload.isCreate) {
            unsendableCreate(path, document)?.let { return it }
            createdAlready(entry, payload, path)?.let { return it }
        }
        handOver(true)
        val result = if (document != null) {
            writer.createDocument(
                path = path,
                document = document,
                uid = entry.userId,
                trigger = SyncWriteTrigger.OFFLINE_REPLAY,
                onSettledAfterTimeout = late,
            )
        } else {
            writer.update(
                path = path,
                write = RulebookWrite(payload.set, payload.remove),
                uid = entry.userId,
                trigger = SyncWriteTrigger.OFFLINE_REPLAY,
                withMetadata = true,
                serverTimeFields = payload.serverTimeFields,
                onSettledAfterTimeout = late,
            )
        }
        if (!withFirestore(entry, payload, result)) handOver(false)
        // The edit reached the server now; one Firestore holds is told when the server confirms it ([confirmed]).
        if (result == WriteResult.Saved) confirmed(entry, payload)
        return saveOutcome(entry, payload, path, result)
    }

    /**
     * Whether Firestore has, or had, the save after [result]. Not an edit the server failed: it holds the booking as it was
     * before it. One that was not given to it now still is with it when an earlier pass was cut off after doing so.
     */
    private fun withFirestore(entry: OutboxEntry, payload: BookingSavePayload, result: WriteResult): Boolean = when (result) {
        WriteResult.Saved, WriteResult.NothingToWrite, WriteResult.PendingSync -> true
        WriteResult.RulesUnavailable, WriteResult.NotAllowed -> entry.handedOver
        is WriteResult.Refused, is WriteResult.Failed -> payload.isCreate
    }

    /**
     * What a queued booking create comes to without writing it, or null when it is to be written: the new booking and its
     * tombstone read in one transaction, and `offlineReplaceReplayDecision` asked with no booking to replace
     * (`alreadyApplied` → [ReplayOutcome.Sent], `createOnly` → written). A read the security rules refuse cannot tell: the
     * create is then sent and they decide it, as before.
     */
    private suspend fun createdAlready(entry: OutboxEntry, payload: BookingSavePayload, path: String): ReplayOutcome? {
        val tombstone = engine.bookingTombstonePath(entry.organizationId, payload.documentId) ?: return ReplayOutcome.NoRules
        val tombstoneAt = tombstone.value ?: return ReplayOutcome.Retry(OutboxReplayer.UNREADABLE, countsAsAttempt = true)
        val result = writer.transaction(entry.userId, SyncWriteTrigger.OFFLINE_REPLAY) {
            val exists = read(path) != null
            val tombstoned = read(tombstoneAt) != null
            engine.offlineReplaceReplayDecision(
                booking = BookingRef(payload.collection, payload.documentId),
                queuedReplaced = emptyList(),
                newBookingDeleted = false,
                newBookingExists = exists,
                newBookingTombstoned = tombstoned,
                replaced = emptyList(),
                mayCreate = null,
                timeZone = payload.timeZone,
            ) ?: noAnswer()
        }
        return when (result) {
            is TransactionResult.Committed -> when (result.value.decision) {
                OfflineReplaceDecision.ALREADY_APPLIED -> ReplayOutcome.Sent
                OfflineReplaceDecision.CREATE_ONLY, OfflineReplaceDecision.APPLY -> null
                else -> ReplayOutcome.Retry(OutboxReplayer.UNKNOWN_OPERATION, countsAsAttempt = false)
            }
            else -> unreadCreate(result)
        }
    }

    /** What a create's check comes to when it could not be read: null when the security rules refused the read. */
    private suspend fun unreadCreate(result: TransactionResult<*>): ReplayOutcome? = when (result) {
        TransactionResult.RulesUnavailable -> ReplayOutcome.NoRules
        TransactionResult.NotAllowed -> ReplayOutcome.Retry(OutboxReplayer.NOT_ALLOWED, countsAsAttempt = false)
        is TransactionResult.Failed -> when (engine.offlineDeleteRefusalDecision(result.code)) {
            null -> ReplayOutcome.NoRules
            OfflineRefusalDecision.REFUSE_PERMISSION, OfflineRefusalDecision.ALREADY_GONE -> null
            // Never written blind: the next pass looks again.
            else -> ReplayOutcome.Retry(result.message, countsAsAttempt = true)
        }
        is TransactionResult.Committed -> null
    }

    /**
     * Whether the server holds the document at [path]: true or false once read, null when that is not known: it could not
     * be asked within [limitMillis], or the security rules refused the read (a refusal never says a document is not there).
     * For a leave request taken back after a pass had started to send it. Not
     * there is read twice, once every write this phone handed to Firestore has landed: a create still on its way would
     * land after the first read.
     */
    suspend fun stored(path: String, uid: String, limitMillis: Long): Boolean? = withTimeoutOrNull(limitMillis) {
        when (storedNow(path, uid)) {
            true -> true
            null -> null
            false -> if (writer.awaitPendingWrites(limitMillis)) storedNow(path, uid) else null
        }
    }

    private suspend fun storedNow(path: String, uid: String): Boolean? =
        when (val result = writer.transaction(uid, SyncWriteTrigger.USER_ACTION) { read(path) != null }) {
            is TransactionResult.Committed -> result.value
            else -> null
        }

    /**
     * The server confirmed a queued save, at once or late: an edit tells the person whose overtime line it reopened,
     * judged from the copy queued with it (iOS `OfflineSyncCoordinator`, `payload.previousBooking`) to the booking as the
     * edit leaves it. A create reopens nothing, and an entry queued without its copy cannot be judged.
     */
    fun confirmed(entry: OutboxEntry, payload: BookingSavePayload) {
        if (payload.isCreate) return
        val previous = payload.previous ?: return
        changed(entry, payload.collection, payload.documentId, previous, payload.landed(), payload.timeZone)
    }

    /**
     * What a save's [result] comes to, for the immediate answer and for a late one (a write Firestore held past its
     * wait, then failed: [OutboxReplayer] reads it here so a final refusal is recorded for "Not synced" either way).
     */
    suspend fun saveOutcome(entry: OutboxEntry, payload: BookingSavePayload, result: WriteResult): ReplayOutcome =
        saveOutcome(entry, payload, bookingPath(entry, payload.collection, payload.documentId), result)

    private suspend fun saveOutcome(entry: OutboxEntry, payload: BookingSavePayload, path: String, result: WriteResult): ReplayOutcome {
        return when (result) {
            WriteResult.Saved, WriteResult.NothingToWrite, WriteResult.PendingSync -> ReplayOutcome.Sent
            WriteResult.RulesUnavailable -> ReplayOutcome.NoRules
            // A create the guard holds back (or a trigger the rulebook no longer allows): kept, not a try.
            WriteResult.NotAllowed -> ReplayOutcome.Retry(
                if (payload.isCreate && !writer.createDocumentAllowed(path)) WAITS_FOR_UPDATE else OutboxReplayer.NOT_ALLOWED,
                countsAsAttempt = false,
            )
            // The writer read a not-found on an edit as gone (`editOfMissingDocumentIsRefused`).
            is WriteResult.Refused -> refusedSave(entry, payload, "not-found")
            is WriteResult.Failed -> when (engine.bookingReplayRefusedIsFinal(result.code, isCreate = payload.isCreate)) {
                null -> ReplayOutcome.NoRules
                true -> refusedSave(entry, payload, result.code)
                false -> ReplayOutcome.Retry(result.message, countsAsAttempt = true)
            }
        }
    }

    private suspend fun refusedSave(entry: OutboxEntry, payload: BookingSavePayload, code: String?): ReplayOutcome {
        if (payload.isCreate) return refusedForAReason(entry, payload, OfflineSyncResultKind.CREATE)
        // iOS `recordEditRefused`: the rulebook's reading of the code.
        val decision = engine.offlineDeleteRefusalDecision(code) ?: return ReplayOutcome.NoRules
        // The server refuses an edit of a deleted booking and one they may no longer make alike: which it was is looked up.
        if (decision == OfflineRefusalDecision.REFUSE_PERMISSION) return refusedForAReason(entry, payload, OfflineSyncResultKind.EDIT)
        val message = engine.textConstant("BOOKING_REPLAY_REFUSED_MESSAGE") ?: return ReplayOutcome.NoRules
        if (decision == OfflineRefusalDecision.ALREADY_GONE) {
            record(entry, OfflineSyncResultKind.EDIT, OfflineSyncResultReason.MISSING, attempted = payload.summary, timeZone = payload.timeZone)
        }
        return ReplayOutcome.Refused(message)
    }

    /**
     * A new booking, or an edit ([kind]), the server refused for good (1.198.0, P953; RULEBOOK §2): a "Not synced" row with the
     * reason of `offlineBookingRefusedReason`, from the company's own document (`offlineReplaceOrganizationReadDecision`: refused
     * or gone, they are no longer in it) and the booking's tombstone, both read from the server and in the booking's own company,
     * whichever is open. The alert says that row's own reason, never that the booking was deleted when it was not; an edit of
     * a deleted one says `BOOKING_REPLAY_REFUSED_MESSAGE`.
     */
    private suspend fun refusedForAReason(entry: OutboxEntry, payload: BookingSavePayload, kind: String): ReplayOutcome {
        val tombstoneAt = engine.bookingTombstonePath(entry.organizationId, payload.documentId) ?: return ReplayOutcome.NoRules
        val company = onServer("organizations/${entry.organizationId}")
        val code = PERMISSION_DENIED.takeIf { company == ServerCopyState.REFUSED }
        val read = engine.offlineReplaceOrganizationReadDecision(code, company.there()) ?: return ReplayOutcome.NoRules
        val member = if (read == OfflineOrganizationReadDecision.REFUSE_PERMISSION) false else company.there()
        val tombstoned = tombstoneAt.value?.let { onServer(it).there() }
        val reason = engine.offlineBookingRefusedReason(member, tombstoned) ?: return ReplayOutcome.NoRules
        val refused = result(entry, kind, reason, attempted = payload.summary, timeZone = payload.timeZone)
        val alert = if (kind == OfflineSyncResultKind.EDIT && reason == OfflineSyncResultReason.MISSING) engine.textConstant("BOOKING_REPLAY_REFUSED_MESSAGE")
        else engine.offlineSyncResultRows(listOf(refused.ruleInput()), payload.timeZone, entry.organizationId)?.firstOrNull()?.detail
        if (alert == null) return ReplayOutcome.NoRules
        // Not kept for the page (no space left, say): it stays queued and is told once it can be, as [moved] does.
        if (!keep(refused)) return ReplayOutcome.Retry(OutboxReplayer.COULD_NOT_SEND, countsAsAttempt = false)
        return ReplayOutcome.Refused(alert)
    }

    private suspend fun onServer(path: String): ServerCopyState =
        withTimeoutOrNull(FirestoreWriter.SERVER_ANSWER_LIMIT_MILLIS) { writer.serverCopy(path).state } ?: ServerCopyState.UNREACHED

    /** Whether the document is there; null when the server did not say (refused, unreached). */
    private fun ServerCopyState.there(): Boolean? = when (this) {
        ServerCopyState.FOUND -> true
        ServerCopyState.MISSING -> false
        ServerCopyState.REFUSED, ServerCopyState.UNREACHED -> null
    }

    /** "Booking cancelled" and the overtime reopen notice for a booking this replay deleted; returns at once. */
    private fun told(entry: OutboxEntry, collection: String, bookingId: String, stored: JsonObject, timeZone: String) {
        cancelled.bookingCancelled(
            CancelledBooking(entry.organizationId, entry.userId, collection, bookingId, stored, timeZone, SyncWriteTrigger.OFFLINE_REPLAY),
        )
        changed(entry, collection, bookingId, stored, null, timeZone)
    }

    /** The overtime reopen notice of one booking this replay changed ([OvertimeReopenNotices]); returns at once. */
    private fun changed(entry: OutboxEntry, collection: String, bookingId: String, before: JsonObject, after: JsonObject?, timeZone: String) {
        reopened.bookingChanged(
            ChangedBooking(
                entry.organizationId, entry.userId, collection, bookingId, before, after, timeZone,
                changeId = entry.id, trigger = SyncWriteTrigger.OFFLINE_REPLAY,
            ),
        )
    }

    /** Firestore did not say in time, in this pass, that its own writes have landed ([lookedUp]): not waited for again in it. */
    @Volatile private var waitRanOut = false

    /** A pass begins. */
    fun newPass() {
        waitRanOut = false
    }

    /**
     * What [look] comes to on the server. It is told whether every write this phone had given to Firestore had landed before
     * it began, and answers null when one of those could still change what it saw (`offlineLookIsFinal`, RULEBOOK §2): a booking
     * that is not there, or is not as it was, may be waiting for this phone's own. Then they are waited for, and it looks once more. The wait
     * is at most one a pass; not landed by then, the change is tried again at the next pass and no try is counted.
     */
    private suspend fun lookedUp(look: suspend (landed: Boolean) -> ReplayOutcome?): ReplayOutcome {
        val own = writer.pendingWritesLanded()
        look(own.isCompleted && own.await())?.let { return it }
        if (!waitRanOut || own.isCompleted) {
            if (withTimeoutOrNull(FirestoreWriter.SERVER_ANSWER_LIMIT_MILLIS) { own.await() } == true) {
                look(true)?.let { return it }
            } else {
                waitRanOut = true
            }
        }
        return ReplayOutcome.Retry(OutboxReplayer.COULD_NOT_SEND, countsAsAttempt = false)
    }

    /** A queued delete with its tombstone. */
    suspend fun delete(entry: OutboxEntry, payload: BookingDeletePayload): ReplayOutcome = lookedUp { landed -> delete(entry, payload, landed) }

    private suspend fun delete(entry: OutboxEntry, payload: BookingDeletePayload, landed: Boolean): ReplayOutcome? {
        val path = bookingPath(entry, payload.collection, payload.documentId)
        val tombstonePath = engine.bookingTombstonePath(entry.organizationId, payload.documentId) ?: return ReplayOutcome.NoRules
        val tombstone = engine.bookingTombstoneWriteFields(payload.documentId, payload.collection, entry.userId)
            ?: return ReplayOutcome.NoRules
        val tombstoneAt = tombstonePath.value
        val tombstoneFields = tombstone.value
        // The rulebook can't build them (an unusable id): this item can never be sent. It waits for Discard.
        if (tombstoneAt == null || tombstoneFields == null) return ReplayOutcome.Retry(OutboxReplayer.UNREADABLE, countsAsAttempt = true)
        val queued = QueuedBookingDelete(payload.documentId, payload.collection, payload.fingerprint, createdOffline = false)

        // Who is asking, read once before the transaction (iOS reads `JobAccessContext` as it stands).
        val access = context?.current(entry.organizationId, entry.userId)?.bookingAccess()
        var live: JsonObject? = null
        val result = writer.transaction(entry.userId, SyncWriteTrigger.OFFLINE_REPLAY) {
            val liveNow = read(path)
            val tombstoned = read(tombstoneAt) != null
            live = liveNow
            val mayDelete = mayDelete(access, payload.collection, payload.documentId, liveNow, payload.timeZone)
            val decision = engine.offlineDeleteReplayDecision(queued, liveNow, tombstoned, mayDelete = mayDelete, timeZone = payload.timeZone)
                ?: noAnswer()
            // Nothing is written on a look that may be too early ([lookedUp]).
            val final = engine.offlineLookIsFinal(decision, missingWithoutTombstone = liveNow == null && !tombstoned, ownWritesLanded = landed) ?: noAnswer()
            if (!final) return@transaction null
            if (decision == OfflineDeleteDecision.APPLY) {
                delete(path)
                create(tombstoneAt, tombstoneFields, withMetadata = false, serverTimeFields = listOf(TOMBSTONE_DELETED_AT))
            }
            decision
        }
        return when (result) {
            is TransactionResult.Committed -> when (result.value) {
                null -> null
                OfflineDeleteDecision.APPLY -> {
                    // Deleted now, by this phone: the booker and the job's managers are told. Already gone: nobody.
                    live?.let { told(entry, payload.collection, payload.documentId, it, payload.timeZone) }
                    ReplayOutcome.Sent
                }
                OfflineDeleteDecision.ALREADY_GONE, OfflineDeleteDecision.DROP_LOCAL -> ReplayOutcome.Sent
                OfflineDeleteDecision.REFUSE_CHANGED -> {
                    val message = engine.textConstant("OFFLINE_DELETE_CHANGED_MESSAGE") ?: return ReplayOutcome.NoRules
                    val change = live?.let {
                        changedSummary(entry, payload.collection, payload.documentId, payload.stored, payload.summary, it, payload.timeZone)
                    }
                    record(
                        entry, OfflineSyncResultKind.DELETE, OfflineSyncResultReason.CHANGED,
                        attempted = change?.shown ?: payload.summary, live = change?.live, liveRead = true, timeZone = payload.timeZone,
                    )
                    ReplayOutcome.Refused(message)
                }
                OfflineDeleteDecision.REFUSE_PERMISSION -> refusedDelete(entry, payload)
                // A word this build does not know: never removed on a guess.
                else -> ReplayOutcome.Retry(OutboxReplayer.UNKNOWN_OPERATION, countsAsAttempt = false)
            }
            TransactionResult.RulesUnavailable -> ReplayOutcome.NoRules
            TransactionResult.NotAllowed -> ReplayOutcome.Retry(OutboxReplayer.NOT_ALLOWED, countsAsAttempt = false)
            is TransactionResult.Failed -> when (engine.offlineDeleteRefusalDecision(result.code)) {
                null -> ReplayOutcome.NoRules
                OfflineRefusalDecision.ALREADY_GONE -> ReplayOutcome.Sent
                // RULEBOOK §2: refused only after a fresh read shows the booking still there. A fresh read that fails
                // is read as still there, as iOS `replayDelete` does (`stillLive == false` is the only way out): the
                // rulebook's refusePermission stands and the Not synced row is recorded.
                OfflineRefusalDecision.REFUSE_PERMISSION -> when (stillLive(path, tombstoneAt, entry.userId)) {
                    false -> ReplayOutcome.Sent
                    true, null -> refusedDelete(entry, payload)
                }
                else -> ReplayOutcome.Retry(result.message, countsAsAttempt = true)
            }
        }
    }

    /**
     * `canDeleteBooking(viewer, booking, job, managers)` for the live booking as its document reader reads it, or null
     * when this phone cannot judge (iOS `offlineDeleteAllowed`): no [access] (another organisation or account, or the
     * lists not loaded), no live copy, a document the reader rejects, no rulebook answer, or a job the booking names
     * (`bookingJobId`) that is not loaded; or a job stored as a project and as a small work when the booking does not say
     * which (no `jobCollection`), where the security rules take the managers of either (`callerManagesJobAt`). Never a
     * guess: null leaves the decision to the security rules.
     */
    internal suspend fun mayDelete(
        access: ReplayBookingAccess?,
        collection: String,
        documentId: String,
        live: JsonObject?,
        timeZone: String,
    ): Boolean? {
        if (access == null || live == null) return null
        val docs = listOf(StoredDocument(documentId, live))
        val row = (if (collection == BookingCollection.MANAGER_SCHEDULE) engine.parseManagerSiteBookings(docs, timeZone)
        else engine.parseBookings(docs, timeZone))?.firstOrNull() ?: return null
        val ref = bookingPermissionRef(collection, row)
        val jobId = engine.bookingJobId(ref) ?: return null
        val job = jobId.value?.takeIf { it.isNotBlank() }?.let { id ->
            // As stored: the manager bookings' reader fills `jobCollection` in from `locationType`, the security rules do not.
            if (live.text("jobCollection") == null && (engine.jobWithId(access.twinSmallWorks, id) ?: return null).value != null) return null
            (engine.jobOfBooking(live, id, access.jobs, access.twinSmallWorks) ?: return null).value ?: return null
        }
        return engine.canDeleteBooking(access.viewer, ref, job, access.managers)
    }

    private suspend fun refusedDelete(entry: OutboxEntry, payload: BookingDeletePayload): ReplayOutcome {
        val message = engine.textConstant("OFFLINE_DELETE_REFUSED_MESSAGE") ?: return ReplayOutcome.NoRules
        record(entry, OfflineSyncResultKind.DELETE, OfflineSyncResultReason.PERMISSION, attempted = payload.summary, timeZone = payload.timeZone)
        return ReplayOutcome.Refused(message)
    }

    /**
     * After a permission-denied: true when the booking is still there and not tombstoned, false when it is gone (the
     * delete already happened), null when it could not be read. A read-only transaction (iOS reads from the server).
     */
    private suspend fun stillLive(path: String, tombstonePath: String, uid: String): Boolean? {
        val answer = writer.transaction(uid, SyncWriteTrigger.OFFLINE_REPLAY) { read(path) != null && read(tombstonePath) == null }
        return when (answer) {
            is TransactionResult.Committed -> answer.value
            else -> null
        }
    }

    /** A queued Replace, as one transaction. */
    suspend fun replace(entry: OutboxEntry, payload: BookingReplacePayload): ReplayOutcome = lookedUp { landed -> replace(entry, payload, landed) }

    private suspend fun replace(entry: OutboxEntry, payload: BookingReplacePayload, landed: Boolean): ReplayOutcome? {
        val newBooking = payload.booking
        val newRef = BookingRef(newBooking.collection, newBooking.documentId)
        val newTombstone = engine.bookingTombstonePath(entry.organizationId, newBooking.documentId) ?: return ReplayOutcome.NoRules
        val newTombstoneAt = newTombstone.value ?: return ReplayOutcome.Retry(OutboxReplayer.UNREADABLE, countsAsAttempt = true)
        // Rows created offline are never sent; the rule still sees them in `queued`.
        val sendable = payload.replaced.filterNot { it.createdOffline }
        val plan = if (sendable.isEmpty()) null else {
            val answer = engine.bookingReplaceWrites(
                organizationId = entry.organizationId,
                booking = newRef,
                replaced = sendable.map { BookingRef(it.collection, it.documentId) },
                deletedBy = entry.userId,
            ) ?: return ReplayOutcome.NoRules
            // No plan is not a refusal: nothing is written and the item stays queued (iOS review of #293).
            answer.value ?: return ReplayOutcome.Retry(OutboxReplayer.UNREADABLE, countsAsAttempt = true)
        }
        val newPath = plan?.bookingPath ?: bookingPath(entry, newBooking.collection, newBooking.documentId)
        val queued = payload.replaced.map { QueuedReplaceTarget(it.collection, it.documentId, it.fingerprint, it.createdOffline) }

        // The new booking's create, checked before any transaction (see [unsendableCreate]): held for an update, or
        // unwritable as queued. Only a decision that creates it is affected; the others still apply.
        val newDocument = newBooking.createDocument()
        val newCreateHeld = unsendableCreate(newPath, newDocument)
        var unwritable = false

        // Who is asking, read once before the transaction, as [delete] does.
        val access = context?.current(entry.organizationId, entry.userId)?.bookingAccess()

        for (attempt in 1..2) {
            var reads: List<ReplaceLiveTarget> = emptyList()
            val result = writer.transaction(entry.userId, SyncWriteTrigger.OFFLINE_REPLAY) {
                val exists = read(newPath) != null
                val tombstoned = read(newTombstoneAt) != null
                val rows = plan?.deletes.orEmpty().map { d ->
                    val live = read(d.path)
                    ReplaceLiveTarget(
                        d.collection, d.bookingId, live, read(d.tombstonePath) != null,
                        mayDelete = mayDelete(access, d.collection, d.bookingId, live, newBooking.timeZone),
                    )
                }
                reads = rows
                val decision = engine.offlineReplaceReplayDecision(
                    booking = newRef,
                    queuedReplaced = queued,
                    newBookingDeleted = false,
                    newBookingExists = exists,
                    newBookingTombstoned = tombstoned,
                    replaced = rows,
                    mayCreate = null,
                    timeZone = newBooking.timeZone,
                ) ?: noAnswer()
                // Nothing is written on a look that may be too early ([lookedUp]).
                val missing = rows.any { it.live == null && !it.tombstoned }
                val final = engine.offlineLookIsFinal(decision.decision, missingWithoutTombstone = missing, ownWritesLanded = landed) ?: noAnswer()
                if (!final) return@transaction null
                if (decision.decision == OfflineReplaceDecision.APPLY || decision.decision == OfflineReplaceDecision.CREATE_ONLY) {
                    // A whole new document (never a merge, RULEBOOK 1.20.2) as the create builder gave it (RULEBOOK §1
                    // "Create documents"), each in its own builder's collection (CreateDocumentFields.BUILDER_COLLECTIONS).
                    when {
                        newCreateHeld == null -> createDocument(newPath, newDocument!!)
                        newCreateHeld is ReplayOutcome.Retry && newCreateHeld.countsAsAttempt -> { unwritable = true; noAnswer() }
                        else -> notAllowed()
                    }
                    val deleting = decision.deletes
                    plan?.deletes.orEmpty().filter { d -> deleting.any { it.collection == d.collection && it.bookingId.equals(d.bookingId, ignoreCase = true) } }
                        .forEach { d ->
                            delete(d.path)
                            create(d.tombstonePath, d.tombstone, withMetadata = false, serverTimeFields = listOf(TOMBSTONE_DELETED_AT))
                        }
                }
                decision
            }
            when (result) {
                is TransactionResult.Committed -> {
                    val decided = result.value ?: return null
                    if (decided.decision == OfflineReplaceDecision.APPLY || decided.decision == OfflineReplaceDecision.CREATE_ONLY) {
                        // Each booking this Replace deleted, as the transaction read it (one already gone is not listed).
                        for (d in decided.deletes) {
                            val read = reads.firstOrNull { it.collection == d.collection && it.bookingId.equals(d.bookingId, ignoreCase = true) }
                            read?.live?.let { told(entry, read.collection, read.bookingId, it, newBooking.timeZone) }
                        }
                    }
                    return replaceDecided(entry, payload, decided, reads)
                }
                // An unwritable new booking is a failed try (never the whole pass stopped); otherwise no rulebook answer.
                TransactionResult.RulesUnavailable -> return if (unwritable) newCreateHeld!! else ReplayOutcome.NoRules
                // A create the guard holds back: kept, not a try. A trigger the rulebook refused (`syncWriteAllowed`
                // false) is not "waits for an update": it reads as every other such refusal does.
                TransactionResult.NotAllowed -> return ReplayOutcome.Retry(
                    if (!writer.createDocumentAllowed(newPath)) WAITS_FOR_UPDATE else OutboxReplayer.NOT_ALLOWED,
                    countsAsAttempt = false,
                )
                is TransactionResult.Failed -> {
                    val refusal = engine.offlineReplaceRefusalDecision(result.code) ?: return ReplayOutcome.NoRules
                    val readAgain = refusal == OfflineRefusalDecision.ALREADY_GONE || refusal == OfflineRefusalDecision.REFUSE_PERMISSION
                    // Read again and decide once more; a second permission-denied is final, a second not-found retries.
                    if (readAgain && attempt < 2) continue
                    if (refusal == OfflineRefusalDecision.REFUSE_PERMISSION) {
                        val message = engine.textConstant("OFFLINE_REPLACE_REFUSED_MESSAGE") ?: return ReplayOutcome.NoRules
                        recordReplace(entry, payload, OfflineSyncResultReason.PERMISSION, live = null, liveRead = false)
                        return ReplayOutcome.Refused(message)
                    }
                    return ReplayOutcome.Retry(result.message, countsAsAttempt = true)
                }
            }
        }
        // Not reached: the second attempt always returns.
        return ReplayOutcome.Retry(OutboxReplayer.COULD_NOT_SEND, countsAsAttempt = true)
    }

    private suspend fun replaceDecided(
        entry: OutboxEntry,
        payload: BookingReplacePayload,
        result: OfflineReplaceResult,
        reads: List<ReplaceLiveTarget>,
    ): ReplayOutcome = when (result.decision) {
        OfflineReplaceDecision.APPLY, OfflineReplaceDecision.CREATE_ONLY, OfflineReplaceDecision.ALREADY_APPLIED -> ReplayOutcome.Sent
        // Nothing was sent; the replaced bookings' taken changes go back in the queue.
        OfflineReplaceDecision.DROP_LOCAL -> ReplayOutcome.Dropped
        OfflineReplaceDecision.REFUSE_PERMISSION -> {
            val message = result.message ?: engine.textConstant("OFFLINE_REPLACE_REFUSED_MESSAGE") ?: return ReplayOutcome.NoRules
            recordReplace(entry, payload, OfflineSyncResultReason.PERMISSION, live = null, liveRead = false)
            ReplayOutcome.Refused(message)
        }
        OfflineReplaceDecision.REFUSE_CHANGED -> {
            val message = result.message ?: engine.textConstant("OFFLINE_REPLACE_CHANGED_MESSAGE") ?: return ReplayOutcome.NoRules
            // What changed, from the first changed replaced booking as the transaction read it (iOS reads it again).
            val changed = result.targets.firstOrNull { it.outcome == OfflineReplaceDecision.REFUSE_CHANGED }
            val read = changed?.let { c -> reads.firstOrNull { it.collection == c.collection && it.bookingId.equals(c.bookingId, ignoreCase = true) } }
            val row = read?.let { r -> payload.replaced.firstOrNull { it.collection == r.collection && it.documentId.equals(r.bookingId, ignoreCase = true) } }
            val liveCopy = read?.live?.let {
                changedSummary(entry, read.collection, read.bookingId, row?.stored, row?.summary, it, payload.booking.timeZone).live
            }
            recordReplace(entry, payload, OfflineSyncResultReason.CHANGED, live = liveCopy, liveRead = read != null)
            ReplayOutcome.Refused(message)
        }
        else -> ReplayOutcome.Retry(OutboxReplayer.UNKNOWN_OPERATION, countsAsAttempt = false)
    }

    /**
     * What happens to a queued create before it is sent, or null when it may be sent:
     * - a path the [us.projectplanner.android.data.write.CreateGuard] holds back (none in the app's own guard since
     *   1.124.0, web P52): kept, not a try ([WAITS_FOR_UPDATE]);
     * - an entry queued without its create builder (an older one, the known issue #49 shape: numbers in its date fields
     *   and no `timestampFields`), or a document [CreateDocumentFields.problem] refuses (another builder's collection, an
     *   id mismatch, a Timestamp field that is not a number): never written, and a failed try, so it stops at
     *   [OutboxReplayer.MAX_ATTEMPTS] and waits for Retry or Discard in the sync list instead of holding up the pass or
     *   being retried for ever.
     */
    private fun unsendableCreate(path: String, document: CreateDocument?): ReplayOutcome? {
        if (!writer.createDocumentAllowed(path)) return ReplayOutcome.Retry(WAITS_FOR_UPDATE, countsAsAttempt = false)
        if (document == null || CreateDocumentFields.problem(document, path) != null) {
            return ReplayOutcome.Retry(OutboxReplayer.UNREADABLE, countsAsAttempt = true)
        }
        return null
    }

    /**
     * A queued new document (a leave request): written whole as its create builder gave it ([FirestoreWriter.createDocument]).
     * [confirmed] runs when the server confirmed it within the wait ([WriteResult.Saved]); a write Firestore holds past
     * the wait is heard through [late].
     */
    suspend fun create(
        entry: OutboxEntry,
        payload: DocumentCreatePayload,
        late: (Throwable?) -> Unit,
        confirmed: (() -> Unit)? = null,
    ): ReplayOutcome {
        val document = payload.createDocument()
        unsendableCreate(payload.documentPath, document)?.let { return it }
        val seen = writer.transaction(entry.userId, SyncWriteTrigger.OFFLINE_REPLAY) { read(payload.documentPath) != null }
        if (seen is TransactionResult.Committed) {
            // Stored by an earlier try whose reply was lost: confirmed, and never written over (it may be approved by now).
            if (seen.value) {
                confirmed?.invoke()
                return ReplayOutcome.Sent
            }
        } else unreadCreate(seen)?.let { return it }
        return when (val result = writer.createDocument(
            path = payload.documentPath,
            document = document!!,
            uid = entry.userId,
            trigger = SyncWriteTrigger.OFFLINE_REPLAY,
            onSettledAfterTimeout = late,
        )) {
            WriteResult.Saved -> { confirmed?.invoke(); ReplayOutcome.Sent }
            WriteResult.NothingToWrite, WriteResult.PendingSync -> ReplayOutcome.Sent
            WriteResult.RulesUnavailable -> ReplayOutcome.NoRules
            WriteResult.NotAllowed -> ReplayOutcome.Retry(
                if (!writer.createDocumentAllowed(payload.documentPath)) WAITS_FOR_UPDATE else OutboxReplayer.NOT_ALLOWED,
                countsAsAttempt = false,
            )
            is WriteResult.Refused -> ReplayOutcome.Refused(result.message)
            is WriteResult.Failed -> when (engine.replayRefusedIsFinal(result.code, isCreate = true)) {
                null -> ReplayOutcome.NoRules
                true -> ReplayOutcome.Refused(null)
                false -> ReplayOutcome.Retry(result.message, countsAsAttempt = true)
            }
        }
    }

    /** A booking somebody else changed, for "Not synced": as this phone showed it, and as the server has it now. */
    private class ChangedSummary(val shown: SyncSummaryBooking?, val live: SyncSummaryBooking)

    /**
     * [live] beside what the person saw ([stored], and [shown] as their screen worded it). Both places are worded the same
     * way ([placeLabel]) to tell whether it moved; one that did not keeps the screen's own words, so the rule says "now at"
     * only after a move (iOS words both with `OfflineSyncSummary.jobLabel`). Without [stored] (an entry queued before it
     * was kept) the place is left out.
     */
    private suspend fun changedSummary(
        entry: OutboxEntry,
        collection: String,
        documentId: String,
        stored: JsonObject?,
        shown: SyncSummaryBooking?,
        live: JsonObject,
        timeZone: String,
    ): ChangedSummary {
        val jobs = jobs(entry)
        val now = summary(collection, documentId, live, timeZone, jobs)
        if (stored == null) return ChangedSummary(shown, now.copy(place = null))
        val was = summary(collection, documentId, stored, timeZone, jobs)
        val seen = shown ?: was
        return ChangedSummary(seen, if (now.place == was.place) now.copy(place = seen.place) else now)
    }

    /** The open session's jobs, or null when this phone cannot tell them ([ReplaySessionContext]). */
    private suspend fun jobs(entry: OutboxEntry): List<JsonObject>? =
        context?.current(entry.organizationId, entry.userId)?.bookingAccess()?.jobs

    /**
     * Where a booking is, in the rulebook's words: its job (`clashJobPlaceLabel`; one these lists do not have is
     * `bookingJobLabel`'s "Deleted job", as iOS `OfflineSyncSummary.jobLabel`), else its place (`secondBookingPlaceLabel`:
     * Office, Working From Home…). Null when this phone cannot tell: no lists, no job named or no rulebook answer.
     */
    private suspend fun placeLabel(collection: String, row: JsonObject, jobs: List<JsonObject>?): String? {
        val jobId = (engine.bookingJobId(bookingPermissionRef(collection, row)) ?: return null).value?.takeIf { it.isNotBlank() }
        if (jobId == null) return if (collection == BookingCollection.MANAGER_SCHEDULE) engine.secondBookingPlaceLabel(row, emptyList()) else null
        val key = engine.normalizeDocumentId(jobId)
        if (jobs == null || key == null) return null
        val job = jobs.firstOrNull { job -> job.text("id")?.let { engine.normalizeDocumentId(it) } == key }
        return if (job == null) engine.bookingJobLabel(null) else engine.clashJobPlaceLabel(job)
    }

    /**
     * A stored booking as "Not synced" shows it: its day, times and slot as the rulebook's booking readers read them
     * (`parseBookingDocument` / `parseManagerSiteBookingDocument`, the day by `dayKeyInOrganizationZone`) and its place
     * ([placeLabel]). A document the reader rejects gives an empty summary, which the rule words "Changed on another device".
     */
    private suspend fun summary(collection: String, documentId: String, stored: JsonObject, timeZone: String, jobs: List<JsonObject>?): SyncSummaryBooking {
        val docs = listOf(StoredDocument(documentId, stored))
        val parsed = if (collection == BookingCollection.MANAGER_SCHEDULE) engine.parseManagerSiteBookings(docs, timeZone)
        else engine.parseBookings(docs, timeZone)
        val row = parsed?.firstOrNull() ?: return SyncSummaryBooking()
        val dateMs = (row["dateMs"] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull?.toLong()
        return SyncSummaryBooking(
            dayKey = dateMs?.let { engine.dayKeyInOrganizationZone(DailyOverviewInput.iso(it), timeZone) },
            startTime = row.text("workStartTime"),
            endTime = row.text("workEndTime"),
            timeSlot = row.text("timeSlot"),
            place = placeLabel(collection, row, jobs),
        )
    }

    private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private suspend fun recordReplace(
        entry: OutboxEntry,
        payload: BookingReplacePayload,
        reason: String,
        live: SyncSummaryBooking?,
        liveRead: Boolean,
    ): Boolean {
        val jobs = jobs(entry)
        return record(
            entry, OfflineSyncResultKind.REPLACE, reason,
            attempted = payload.booking.summary,
            replaced = payload.replaced.mapNotNull { row ->
                row.summary ?: row.stored?.let { summary(row.collection, row.documentId, it, payload.booking.timeZone, jobs) }
            },
            live = live,
            liveRead = liveRead,
            timeZone = payload.booking.timeZone,
        )
    }

    /**
     * Any queued change on the "Not synced" page with [reason]: one that is not sent any more (`waitingChangesPlan` `notSent`),
     * or one somebody else's change overtook (`keptChangeDecision`). False when it could not be kept there: it is then never
     * taken out of the queue, so nothing is lost without a word.
     */
    suspend fun notSynced(entry: OutboxEntry, reason: String): Boolean = when (entry.operation) {
        OutboxOperation.BOOKING_REPLACE -> payload<BookingReplacePayload>(entry).let { replace ->
            if (replace == null) record(entry, OfflineSyncResultKind.REPLACE, reason, attempted = null)
            else recordReplace(entry, replace, reason, live = null, liveRead = false)
        }
        OutboxOperation.BOOKING_DELETE -> payload<BookingDeletePayload>(entry).let { delete ->
            record(entry, OfflineSyncResultKind.DELETE, reason, attempted = delete?.summary, timeZone = delete?.timeZone)
        }
        OutboxOperation.BOOKING_SAVE -> payload<BookingSavePayload>(entry).let { save ->
            val kind = if (save?.isCreate == true) OfflineSyncResultKind.CREATE else OfflineSyncResultKind.EDIT
            record(entry, kind, reason, attempted = save?.summary, timeZone = save?.timeZone)
        }
        else -> record(entry, OfflineSyncResultKind.EDIT, reason, attempted = titled(entry))
    }

    /**
     * A change that is no booking, as "Not synced" names it: the sync list's own title for it where a booking has its place,
     * and a leave request's first day. Never what was typed. Null (no title): the rulebook says "a booking".
     */
    private suspend fun titled(entry: OutboxEntry): SyncSummaryBooking? =
        titleOf(entry)?.let { SyncSummaryBooking(dayKey = leaveStart(entry), place = it) }

    /** A queued leave request's first day in the organisation's zone, which only the open company gives. */
    private suspend fun leaveStart(entry: OutboxEntry): String? {
        if (entry.operation != OutboxOperation.LEAVE_CREATE) return null
        val request = payload<DocumentCreatePayload>(entry) ?: return null
        val zone = context?.current(entry.organizationId, entry.userId)?.session?.timeZone ?: return null
        return engine.parseHolidays(listOf(StoredDocument(request.documentId, request.set)), zone)?.firstOrNull()?.text("startDayKey")
    }

    private inline fun <reified T> payload(entry: OutboxEntry): T? =
        runCatching { json.decodeFromJsonElement<T>(entry.payload) }.getOrNull()

    /**
     * Whether a change kept through a sign-out may still be sent (`keptChangeDecision`, 1.190.0, point 46): null when it may,
     * else what it comes to. The server's copy is read first, with a booking's tombstone. Unlike a change that was never put
     * aside, it is not sent when that read is refused, except a new record's (a missing document's read may be refused). A
     * queued delete or Replace has its own checks, and typed tax numbers are checked where they are written. [recordPath]: where
     * the change goes instead of its own document, when the open company keeps the detail itself (1.195.0).
     */
    suspend fun keptCheck(entry: OutboxEntry, recordPath: String? = null): ReplayOutcome? {
        val path: String
        val tombstonePath: String?
        val before: (JsonObject) -> KeptBefore
        val write: RulebookWrite
        when (entry.operation) {
            OutboxOperation.BOOKING_SAVE -> {
                val save = payload<BookingSavePayload>(entry) ?: return null
                val tombstone = engine.bookingTombstonePath(entry.organizationId, save.documentId) ?: return ReplayOutcome.NoRules
                path = bookingPath(entry, save.collection, save.documentId)
                tombstonePath = tombstone.value
                write = RulebookWrite(save.set, save.remove)
                before = { if (save.isCreate) KeptBefore.NewRecord else save.previous?.let { KeptBefore.Known(write.before(it)) } ?: KeptBefore.Unknown }
            }
            OutboxOperation.LEAVE_CREATE -> {
                val create = payload<DocumentCreatePayload>(entry) ?: return null
                path = create.documentPath
                tombstonePath = null
                write = RulebookWrite(create.set)
                before = { KeptBefore.NewRecord }
            }
            OutboxOperation.PARTIAL_UPDATE -> {
                val change = payload<PartialUpdatePayload>(entry)?.takeUnless { it.taxNumbersOnly } ?: return null
                path = recordPath ?: change.documentPath
                tombstonePath = null
                write = RulebookWrite(change.set, change.remove)
                before = { change.before?.let { KeptBefore.Known(it) } ?: KeptBefore.Unknown }
            }
            else -> return null
        }
        val read = writer.transaction(entry.userId, SyncWriteTrigger.OFFLINE_REPLAY) {
            read(path) to (tombstonePath?.let { read(it) } != null)
        }
        val known = before(JsonObject(emptyMap()))
        if (read !is TransactionResult.Committed) return unreadKept(entry, read, isCreate = known == KeptBefore.NewRecord)
        // A document written with merge may not be there yet: that is the same as one with none of these fields.
        val mayBeMissing = recordPath != null || entry.operation == OutboxOperation.PARTIAL_UPDATE && payload<PartialUpdatePayload>(entry)?.mergesDocument == true
        val live = read.value.first ?: if (mayBeMissing) JsonObject(emptyMap()) else null
        val shown = live?.let { if (known == KeptBefore.NewRecord) it else write.before(it) }
        return when (engine.keptChangeDecision(known, write.after(), shown, tombstoned = read.value.second) ?: return ReplayOutcome.NoRules) {
            KeptChangeDecision.SEND -> null
            // A new record that is there already is told and left alone by its own replay ([createdAlready], [create]).
            KeptChangeDecision.ALREADY_SAVED -> if (known == KeptBefore.NewRecord) null else ReplayOutcome.Sent
            KeptChangeDecision.REFUSE_CHANGED -> overtaken(entry, KeptChangeDecision.REFUSE_CHANGED)
            KeptChangeDecision.GONE -> overtaken(entry, KeptChangeDecision.GONE)
        }
    }

    /** `refuseChanged` and `gone` write nothing and go on the "Not synced" page. */
    suspend fun overtaken(entry: OutboxEntry, decision: KeptChangeDecision): ReplayOutcome =
        moved(entry, if (decision == KeptChangeDecision.GONE) OfflineSyncResultReason.MISSING else OfflineSyncResultReason.CHANGED)

    private suspend fun moved(entry: OutboxEntry, reason: String): ReplayOutcome =
        if (notSynced(entry, reason)) ReplayOutcome.NotSynced else ReplayOutcome.Retry(OutboxReplayer.COULD_NOT_SEND, countsAsAttempt = false)

    private suspend fun unreadKept(entry: OutboxEntry, read: TransactionResult<*>, isCreate: Boolean): ReplayOutcome? = when (read) {
        TransactionResult.RulesUnavailable -> ReplayOutcome.NoRules
        TransactionResult.NotAllowed -> ReplayOutcome.Retry(OutboxReplayer.NOT_ALLOWED, countsAsAttempt = false)
        is TransactionResult.Failed -> when (engine.offlineDeleteRefusalDecision(read.code)) {
            null -> ReplayOutcome.NoRules
            OfflineRefusalDecision.ALREADY_GONE -> if (isCreate) null else overtaken(entry, KeptChangeDecision.GONE)
            OfflineRefusalDecision.REFUSE_PERMISSION -> if (isCreate) null else moved(entry, OfflineSyncResultReason.PERMISSION)
            else -> ReplayOutcome.Retry(read.message, countsAsAttempt = true)
        }
        is TransactionResult.Committed -> null
    }

    private suspend fun record(
        entry: OutboxEntry,
        kind: String,
        reason: String,
        attempted: SyncSummaryBooking?,
        replaced: List<SyncSummaryBooking> = emptyList(),
        live: SyncSummaryBooking? = null,
        liveRead: Boolean = false,
        timeZone: String? = null,
    ): Boolean = keep(result(entry, kind, reason, attempted, replaced, live, liveRead, timeZone))

    /** One refused change of [entry]'s own company, in that company's [timeZone] where the change carries it. */
    private fun result(
        entry: OutboxEntry,
        kind: String,
        reason: String,
        attempted: SyncSummaryBooking?,
        replaced: List<SyncSummaryBooking> = emptyList(),
        live: SyncSummaryBooking? = null,
        liveRead: Boolean = false,
        timeZone: String? = null,
    ) = OfflineSyncResultRecord(
        id = entry.id,
        organizationId = entry.organizationId,
        userId = entry.userId,
        kind = kind,
        reason = reason,
        attempted = attempted,
        replaced = replaced,
        live = live,
        liveRead = liveRead,
        atMs = now(),
        timeZone = timeZone,
    )

    /** Keeps [record] for the page; false when it could not be stored. */
    private suspend fun keep(record: OfflineSyncResultRecord): Boolean {
        val store = results ?: return true
        return runCatching { store.record(record) }.isSuccess
    }

    private fun bookingPath(entry: OutboxEntry, collection: String, documentId: String) =
        "organizations/${entry.organizationId}/$collection/$documentId"

    companion object {
        /** The tombstone's server-time field (RULEBOOK §2: "the app adds the server `deletedAt`"; `BOOKING_TOMBSTONE_FIELDS`). */
        const val TOMBSTONE_DELETED_AT = "deletedAt"

        /** The code of a read the security rules refused ([ServerCopyState.REFUSED]). */
        private const val PERMISSION_DENIED = "permission-denied"

        /** Kotlin-side text (proposal P38): a change kept until the app can write it (an edit carrying an instant, or a create a guard holds back). */
        const val WAITS_FOR_UPDATE = "This change will be sent after an app update."
    }
}
