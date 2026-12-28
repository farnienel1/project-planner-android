package us.projectplanner.android.data.offline

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import us.projectplanner.android.data.BookingCancelledNotices
import us.projectplanner.android.data.LinkedRowCopier
import us.projectplanner.android.data.OvertimeReopenNotices
import us.projectplanner.android.data.OwnAccountWriter
import us.projectplanner.android.data.TaxIdsChange
import us.projectplanner.android.data.TaxIdsSave
import us.projectplanner.android.data.homeOrganizationOf
import us.projectplanner.android.data.memberDetailsSplit
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.rulebook.KeptBefore
import us.projectplanner.android.rulebook.LeavePick
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.ServerCopyState
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.WaitingChangesMoment
import us.projectplanner.android.rulebook.detailsKeptHere
import us.projectplanner.android.rulebook.leaveRecordDayKeys
import us.projectplanner.android.rulebook.leaveRequestCheck
import us.projectplanner.android.rulebook.memberDetailsPath
import us.projectplanner.android.rulebook.parseHolidays
import us.projectplanner.android.rulebook.replayRefusedIsFinal
import us.projectplanner.android.rulebook.sensitiveProfileDocPath
import us.projectplanner.android.rulebook.text

/** What sending one queued entry came to. */
internal sealed interface ReplayOutcome {
    /** Sent, or resolved with nothing to send (the rulebook said it is already done): it leaves the queue. */
    data object Sent : ReplayOutcome

    /** Refused for good: it leaves the queue unsent (a Replace's taken changes go back) and the person is told. */
    data class Refused(val message: String?) : ReplayOutcome

    /**
     * Left unsent with nothing to tell (`offlineReplaceReplayDecision` `dropLocal`): it leaves the queue and a
     * Replace's taken changes go back.
     */
    data object Dropped : ReplayOutcome

    /**
     * Not sent and on the "Not synced" page already ([BookingReplay.notSynced]): it leaves the queue, and that page (with its
     * notification) is where the person hears of it.
     */
    data object NotSynced : ReplayOutcome

    data class Retry(val message: String, val countsAsAttempt: Boolean) : ReplayOutcome
    data object NoRules : ReplayOutcome
}

/** A queued change the server refused for good. Shown once to the person (slice 4: sync list and Not synced). */
data class RefusedReplay(val entry: OutboxEntry, val message: String?, val atMs: Long)

/**
 * What one pass did. [waiting] counts entries left for another account, stopped at the try limit, or that a full phone could
 * not mark as handed over.
 */
data class ReplayReport(val synced: Int, val failed: Int, val refused: Int, val waiting: Int = 0)

/**
 * Follow-ups that wait for a queued change to settle (iOS `.offlineOutboxEntrySynced` / `.offlineOutboxEntryRefused`,
 * Core/OfflineSyncCoordinator.swift): the leave approver notices held for a request made offline
 * ([us.projectplanner.android.data.BookingLeaveNotices], iOS `DeferredLeaveNoticeQueue`).
 */
interface OutboxFollowUps {
    /**
     * [entry] settled: [confirmed] true once the server confirmed it (at once, or later for a write Firestore held), false
     * when it left the queue unsent (refused, or discarded from the sync list). Never called while it is still queued.
     */
    fun settled(entry: OutboxEntry, confirmed: Boolean)

    /**
     * [userId] chose to sign out: their queued changes went, so nothing held for them will ever settle. What is held for
     * anybody else stays. Awaited by [OutboxReplayer.signedOutByPerson], so it has finished before the next account signs in.
     */
    suspend fun forgotten(userId: String) {}

    companion object {
        /** No follow-ups. */
        val None: OutboxFollowUps = object : OutboxFollowUps {
            override fun settled(entry: OutboxEntry, confirmed: Boolean) = Unit
        }
    }
}

/** What taking back a leave request that may still be queued came to ([QueuedLeave.takeBack]). */
enum class QueuedLeaveAnswer {
    /** Not in this phone's queue: the stored copy is the one to delete. */
    NOT_QUEUED,

    /** Out of the queue, and the server does not hold it: nothing is left to delete. */
    TAKEN_BACK,

    /** Out of the queue, but the server holds it: the stored copy is still to be deleted. */
    STORED,

    /**
     * Being sent, whether the server holds it is not known (offline, no answer, the read refused), or the phone could not take it
     * out of the queue: nothing changed.
     */
    CANNOT_TELL,
}

/** The queue's own leave requests, for [us.projectplanner.android.data.OwnLeaveChanger.removeOwn]. */
fun interface QueuedLeave {
    suspend fun takeBack(organizationId: String, userId: String, documentId: String, documentPath: String): QueuedLeaveAnswer

    companion object {
        /** No queue. */
        val None = QueuedLeave { _, _, _, _ -> QueuedLeaveAnswer.NOT_QUEUED }
    }
}

/**
 * Sends the queue when the connection returns (parity A81). The twin of iOS `OfflineSyncCoordinator.processOutbox`:
 *
 * - nobody signed in: nothing is sent;
 * - an entry queued by another account is never written as this one, and never shown to this one: it stays queued
 *   for its own account (iOS `mayReplay`; what to do with it is proposal P38);
 * - an entry that failed [MAX_ATTEMPTS] times waits for Retry or Discard in the sync list;
 * - each entry is claimed while it is sent, and the entry sent is the queue's current one, so a change that joined
 *   it before the claim is sent with it and nothing joins it after;
 * - a write Firestore now holds (Pending sync) leaves the queue: Firestore sends it, never a second copy. If the
 *   server later fails it, the rulebook reads that refusal as it reads an immediate one;
 * - a refusal is final only when the rulebook says so (`replayRefusedIsFinal`, `EDIT_OF_MISSING_DOCUMENT_MESSAGE`
 *   through [FirestoreWriter]); anything else stays queued and is tried again;
 * - with no rulebook answer the pass stops and nothing counts as an attempt;
 * - an unexpected error on one entry counts as a failed try for that entry; it never stops the app.
 *
 * - booking and leave items replay through the rulebook's decisions ([BookingReplay]); a refused one is recorded for
 *   "Not synced" ([OfflineSyncResultStore]) and, after the pass, the person is told once by a local notification
 *   ([SyncResultNotifier]) or the banner (RULEBOOK §2 "Not synced" summary).
 *
 * @param lateScope where a late outcome of a write Firestore held is read (it outlives the pass).
 * @param results where refused booking changes are kept for "Not synced"; null records none (tests of other items).
 * @param notifier shows the local notification after a pass that recorded new refusals.
 * @param context the session open now, for a queued booking delete's `canDeleteBooking` (known issue #50) and the
 *   linked Operatives row copy below; null judges nothing and copies nothing.
 * @param rowCopier once a queued `profile.own_fields` change of the person's own mobile number is sent (confirmed now,
 *   or later by Firestore), copies the number onto their own Operatives row (known issue #47), as iOS
 *   `UserStore.saveOwnProfileThenCopy` copies after the awaited profile write, even a late one.
 * @param followUps told when a queued leave request settles ([OutboxFollowUps]): confirmed by the server (a write
 *   Firestore held is told when it confirms), refused, or discarded.
 * @param cancelled told of each booking a queued delete or Replace deleted, with the copy the replay read.
 * @param waiting what of the queue may be sent, kept or removed as people sign in and out (RULEBOOK §2 "Signed out by the
 *   app", 1.190.0, point 46). Null (tests of one account in one company): every change of the signed-in account is sent.
 * @param reopened told of each booking a queued edit changed (a write Firestore held is told when the server confirms
 *   it) and each one a queued delete or Replace deleted, for the overtime reopen notice.
 */
class OutboxReplayer(
    private val store: OutboxStore,
    private val writer: FirestoreWriter,
    private val engine: RulebookEngine,
    private val lateScope: CoroutineScope,
    private val results: OfflineSyncResultStore? = null,
    private val notifier: SyncResultNotifier = SyncResultNotifier { _, _ -> false },
    private val context: ReplaySessionContext? = null,
    private val rowCopier: LinkedRowCopier? = null,
    private val followUps: OutboxFollowUps = OutboxFollowUps.None,
    /** "Booking cancelled" for each booking a queued delete or Replace removed when its replay is applied (RULEBOOK §13). */
    private val cancelled: BookingCancelledNotices = BookingCancelledNotices.None,
    /** The overtime reopen notice for each booking a replay changed or deleted (RULEBOOK §25). */
    private val reopened: OvertimeReopenNotices = OvertimeReopenNotices.None,
    /** How long taking back a leave request waits for a pass that is sending it now ([takeBack]). */
    private val takeBackWaitMillis: Long = FirestoreWriter.DEFAULT_WAIT_MILLIS,
    private val waiting: WaitingChanges? = null,
    /** What the sync list calls a change that is no booking ("Annual leave request"), for "Not synced"; null when it has no title. */
    private val titleOf: (OutboxEntry) -> String? = { null },
    // Last, so tests can pass the clock as a trailing lambda.
    private val now: () -> Long = System::currentTimeMillis,
) : QueuedLeave {
    private val json = Json { ignoreUnknownKeys = true }
    private val bookings = BookingReplay(writer, engine, results, now, context, cancelled, reopened, titleOf)
    private val taxIdsSave = TaxIdsSave(engine, writer, lateScope)
    private val pass = Mutex()
    @Volatile private var again = false
    /** Whether the pass [again] asks for counts its failures as tries (false only when every asker was the retry timer). */
    @Volatile private var againCounts = false
    @Volatile private var latestUid = ""
    private val refusedState = MutableStateFlow<List<RefusedReplay>>(emptyList())

    /** The account last said to be signed in ([signedIn]); empty when nobody is. */
    val signedInNow: String get() = latestUid

    private val syncingState = MutableStateFlow(false)

    /** True while a pass is sending queued changes (iOS `isSyncing`: the banner's "Syncing…" row). */
    val syncing: StateFlow<Boolean> = syncingState.asStateFlow()

    private val runningState = MutableStateFlow(false)

    /**
     * True from the start of a pass to its end, including the moments between two sends when [syncing] is false. Home's
     * refresh waits on this so its spinner lasts the whole pass.
     */
    val passRunning: StateFlow<Boolean> = runningState.asStateFlow()

    /** Refused changes not yet shown to the person. */
    val refused: StateFlow<List<RefusedReplay>> = refusedState.asStateFlow()

    /** The person has seen these. */
    fun acknowledge(entryIds: Set<String>) = refusedState.update { list -> list.filterNot { it.entry.id in entryIds } }

    /**
     * The account now signed in (null when nobody is). A running pass checks it before each entry, so after a
     * sign-out nothing more is sent for the old account.
     */
    fun signedIn(userId: String?) {
        latestUid = userId?.trim().orEmpty()
        store.showOnly(latestUid)
    }

    /**
     * The person chose to sign out: what `waitingChangesPlan` removes goes (their own changes, in every company; they were
     * told how many), and nobody else's is touched. Without an answer nothing is removed, and theirs are put aside as at any
     * other sign-out. A write still on its way for them is not reported later ([lateFailure]); it is put back, for them, only
     * when they left while the server was being asked why it was refused.
     */
    suspend fun signedOutByPerson() {
        val person = latestUid
        nobodyIsHere()
        if (person.isEmpty()) return
        store.load()
        val plan = waiting?.plan(WaitingChangesMoment.SIGNED_OUT_BY_PERSON, store.everyEntry.value, person)
        if (plan == null) {
            store.putAside(null, now())
            return
        }
        store.removeAll(plan.remove)
        // Awaited, not launched: a new account's held notices are never wiped by the old account's sign-out.
        tell { followUps.forgotten(person) }
    }

    /**
     * [previous] is signed out without having chosen it (a locked company, an expired session, somebody else in their place):
     * every change that is not [signedInNow]'s stays on this phone for the person who made it (`waitingChangesPlan` at
     * `signedOutByApp`), and nobody else sees or sends it. Also asked when the app opens, for a session that ended while it
     * was closed. Returns how many of [previous]'s are kept.
     */
    suspend fun putAside(previous: String?, signedInNow: String?): Int {
        val person = previous?.trim().orEmpty()
        if (person.isNotEmpty()) nobodyIsHere()
        store.load()
        store.putAside(signedInNow, now())
        val plan = if (person.isEmpty()) null else waiting?.plan(WaitingChangesMoment.SIGNED_OUT_BY_APP, store.everyEntry.value, person)
        if (plan != null) store.removeAll(plan.remove)
        return store.everyEntry.value.count { person.isNotEmpty() && it.userId.trim() == person }
    }

    /** [putAside] for the person signed in now, whom the app is about to sign out. Returns how many of their changes are kept. */
    suspend fun keepForLater(): Int = putAside(latestUid, null)

    /** A pass that is running stops before its next change, and nothing refused is shown to the next account. */
    private fun nobodyIsHere() {
        latestUid = ""
        refusedState.update { emptyList() }
    }

    /**
     * Discard from the sync list: the entry leaves the queue unsent, as a refused replay does (§2). A Replace's taken
     * changes go back in the queue (iOS `postDropped` → `postReplaceUndone`).
     */
    suspend fun discard(entryId: String) {
        val entry = store.entries.value.firstOrNull { it.id == entryId }
        store.removeAndRestore(entryId)
        if (entry != null) tell { followUps.settled(entry, confirmed = false) }
    }

    /**
     * The person removes their own leave [documentId] while its request may still be in the queue (known issue #382): a
     * request that never left the phone is taken out of the queue, its approvers' held notices dropped, and nothing is
     * sent. One a pass is sending right now is waited for ([takeBackWaitMillis] at most). One the server may hold (a pass
     * had started to send it) is looked up first: stored → it leaves the queue and the caller deletes the stored copy; not
     * stored → taken out; not known (offline, no answer, the read refused) → [QueuedLeaveAnswer.CANNOT_TELL], still queued.
     */
    override suspend fun takeBack(organizationId: String, userId: String, documentId: String, documentPath: String): QueuedLeaveAnswer {
        if (!store.awaitLeaveNotInFlight(userId, organizationId, documentId, takeBackWaitMillis)) return QueuedLeaveAnswer.CANNOT_TELL
        when (val first = store.takeOutLeave(userId, organizationId, documentId)) {
            OutboxStore.TakenLeave.NotQueued -> return QueuedLeaveAnswer.NOT_QUEUED
            OutboxStore.TakenLeave.BeingSent, OutboxStore.TakenLeave.NotTakenOut -> return QueuedLeaveAnswer.CANNOT_TELL
            is OutboxStore.TakenLeave.TakenOut -> return takenBack(first.entry)
            is OutboxStore.TakenLeave.MaybeStored -> Unit
        }
        val stored = bookings.stored(documentPath, userId, takeBackWaitMillis) ?: return QueuedLeaveAnswer.CANNOT_TELL
        return when (val taken = store.takeOutLeave(userId, organizationId, documentId, evenIfHandedOver = true)) {
            // Sent while it was looked up: the stored copy is the one to delete.
            OutboxStore.TakenLeave.NotQueued -> QueuedLeaveAnswer.NOT_QUEUED
            OutboxStore.TakenLeave.BeingSent, OutboxStore.TakenLeave.NotTakenOut, is OutboxStore.TakenLeave.MaybeStored -> QueuedLeaveAnswer.CANNOT_TELL
            is OutboxStore.TakenLeave.TakenOut -> if (stored) {
                tell { followUps.settled(taken.entry, confirmed = false) }
                QueuedLeaveAnswer.STORED
            } else takenBack(taken.entry)
        }
    }

    private fun takenBack(entry: OutboxEntry): QueuedLeaveAnswer {
        tell { followUps.settled(entry, confirmed = false) }
        return QueuedLeaveAnswer.TAKEN_BACK
    }

    /** Undo delete / Undo replace from the sync list (RULEBOOK §2). False when it can't be undone now. */
    suspend fun undo(entryId: String): Boolean = store.undo(entryId)

    /** Retry from the sync list. */
    suspend fun retry(entryId: String) = store.resetAttempts(entryId)

    /**
     * One pass over the queue for [signedInUserId]. If a pass is already running, it runs once more when it ends, for
     * the newest account given (so a change queued meanwhile is not left waiting), and this call returns at once with
     * nothing done.
     *
     * @param countsAsAttempt false for a pass of the retry timer ([OutboxRetryTimer]; iOS `performSync(countsAsAttempt:
     *   false)`): a change it fails to send is marked failed without using up one of its [MAX_ATTEMPTS] tries. A rerun
     *   asked for by any other trigger meanwhile counts.
     */
    suspend fun replay(signedInUserId: String?, countsAsAttempt: Boolean = true): ReplayReport {
        // The newest call's account is the one a rerun uses: a pass never sends for someone who has signed out.
        latestUid = signedInUserId?.trim().orEmpty()
        var total = ReplayReport(0, 0, 0)
        if (countsAsAttempt) againCounts = true
        again = true
        var held = false
        try {
            // Checked again after unlocking: a call that came in just as the last pass ended is not lost.
            while (again) {
                if (!pass.tryLock()) return total
                held = true
                runningState.value = true
                try {
                    while (again) {
                        val counts = againCounts
                        againCounts = false
                        again = false
                        val r = run(latestUid, counts)
                        total = ReplayReport(total.synced + r.synced, total.failed + r.failed, total.refused + r.refused, r.waiting)
                    }
                } finally {
                    pass.unlock()
                }
            }
        } finally {
            // Also when a pass throws (the queue file couldn't be saved): "Syncing…" and the refresh spinner never stay on.
            if (held) {
                syncingState.value = false
                if (!pass.isLocked) runningState.value = false
            }
        }
        // RULEBOOK §2 "Not synced": one local notification (or the banner) for what this pass could not save.
        if (total.refused > 0) announceRefusals()
        return total
    }

    /** One local notification (or the banner) for refusals recorded and not yet announced. */
    private suspend fun announceRefusals() {
        val r = results ?: return
        try {
            r.announceNew(latestUid.ifEmpty { null }, notifier)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The results file couldn't be saved; the records are still shown from memory.
        }
    }

    private suspend fun run(uid: String, countsAsAttempt: Boolean): ReplayReport {
        var synced = 0
        var failed = 0
        var refused = 0
        var waiting = 0
        if (uid.isEmpty()) return ReplayReport(0, 0, 0)
        bookings.newPass()
        store.load()
        val sendable = when (val may = maySend(uid)) {
            MaySend.Everything -> null
            // No answer (or signed out meanwhile): nothing is sent, and everything stays.
            MaySend.NoRules -> return ReplayReport(0, 0, 0, store.everyEntry.value.size)
            is MaySend.These -> {
                refused += may.notSent
                may.ids
            }
        }
        // The entries left unsent in this pass (held for an app update, retried, or at the try limit), by the documents they
        // write: a later entry of the same one waits too, so an edit never overtakes its own create or Replace (iOS sends the
        // queue in order).
        val held = mutableMapOf<String, MutableList<OutboxEntry>>()
        fun hold(entry: OutboxEntry) = documentKeys(entry).forEach { held.getOrPut(it) { mutableListOf() } += entry }
        for (queued in store.everyEntry.value) {
            // Not this person's, or for a company that is not open: it waits, and nothing of the same document overtakes it.
            if (sendable != null && queued.id !in sendable) {
                if (queued.userId.trim() == uid) hold(queued)
                waiting++
                continue
            }
            val entry = store.claim(queued.id)
            if (entry == null) {
                // Still queued: a leave request the phone could not mark as handed over ([OutboxStore.claim]) waits for the next pass.
                if (store.everyEntry.value.any { it.id == queued.id }) {
                    hold(queued)
                    waiting++
                }
                continue
            }
            try {
                // latestUid, not uid: someone who signs out mid-pass has nothing more sent.
                if (entry.userId.trim() != uid || uid != latestUid || entry.attemptCount >= MAX_ATTEMPTS) {
                    if (entry.userId.trim() == uid) hold(entry)
                    waiting++
                    continue
                }
                // Asking may take a look at the server: somebody can have signed out meanwhile.
                if (waitsBehind(entry, documentKeys(entry).flatMap { held[it].orEmpty() }) || uid != latestUid) {
                    waiting++
                    continue
                }
                // "Syncing…" only while something is really being sent.
                syncingState.value = true
                val answer = try {
                    keptOrSent(entry)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    ReplayOutcome.Retry(COULD_NOT_SEND, countsAsAttempt = true)
                }
                // Refused while they were being signed out (the server no longer knew them): it is kept for them, not lost.
                val outcome = if (uid != latestUid && (answer is ReplayOutcome.Refused || answer == ReplayOutcome.NotSynced)) {
                    results?.dismiss(entry.id)
                    ReplayOutcome.Retry(COULD_NOT_SEND, countsAsAttempt = false)
                } else answer
                when (outcome) {
                    ReplayOutcome.Sent -> { store.remove(entry.id); synced++ }
                    is ReplayOutcome.Refused -> {
                        store.removeAndRestore(entry.id, settled = true)
                        refuse(entry, outcome.message)
                        tell { followUps.settled(entry, confirmed = false) }
                        refused++
                    }
                    ReplayOutcome.NotSynced -> {
                        leaveUnsent(entry)
                        refused++
                    }
                    ReplayOutcome.Dropped -> { store.removeAndRestore(entry.id, settled = true); synced++ }
                    is ReplayOutcome.Retry -> {
                        store.markFailed(entry.id, outcome.message, outcome.countsAsAttempt && countsAsAttempt)
                        hold(entry)
                        failed++
                    }
                    ReplayOutcome.NoRules -> return ReplayReport(synced, failed, refused, waiting)
                }
            } finally {
                store.release(entry.id)
            }
        }
        return ReplayReport(synced, failed, refused, waiting)
    }

    private suspend fun leaveUnsent(entry: OutboxEntry) {
        store.removeAndRestore(entry.id, settled = true, withEdits = false)
        tell { followUps.settled(entry, confirmed = false) }
    }

    /** What of the queue one pass may send. */
    private sealed interface MaySend {
        /** No [waiting]: the signed-in account's own, whatever the company. */
        data object Everything : MaySend
        data object NoRules : MaySend

        /** [ids]; [notSent] went to "Not synced" instead. */
        data class These(val ids: Set<String>, val notSent: Int) : MaySend
    }

    /**
     * `waitingChangesPlan` at `signedIn` for [uid] (RULEBOOK §2 "Signed out by the app"): what may be sent now, and what waited
     * too long or is for a company they left goes to "Not synced". One that could not be kept there stays in the queue, unsent.
     */
    private suspend fun maySend(uid: String): MaySend {
        val waiting = waiting ?: return MaySend.Everything
        if (store.everyEntry.value.none { it.userId.trim() == uid }) return MaySend.These(emptySet(), 0)
        var moved = 0
        while (true) {
            val plan = waiting.plan(WaitingChangesMoment.SIGNED_IN, store.everyEntry.value, uid) ?: return MaySend.NoRules
            if (uid != latestUid) return MaySend.NoRules
            var some = false
            for (row in plan.notSent) {
                val entry = store.claim(row.id) ?: continue
                try {
                    if (entry.userId.trim() == uid && bookings.notSynced(entry, row.reason)) {
                        // A Replace puts back the changes it had taken in: they are asked about next.
                        leaveUnsent(entry)
                        moved++
                        some = true
                    }
                } finally {
                    store.release(entry.id)
                }
            }
            if (some) continue
            store.nobodyIsWaitedFor(plan.send)
            return MaySend.These(plan.send.toSet(), moved)
        }
    }

    /** A change that was kept through a sign-out is sent only when `keptChangeDecision` still lets it. */
    private suspend fun keptOrSent(entry: OutboxEntry): ReplayOutcome {
        if (!entry.kept) return send(entry)
        val own = if (entry.operation == OutboxOperation.PARTIAL_UPDATE) decodedOrNull<PartialUpdatePayload>(entry)?.takeIf { ownMobileNumber(entry, it) != null } else null
        val recordPath = when (val place = own?.let { ownPlace(entry) }) {
            is OwnPlace.Stopped -> return place.outcome
            is OwnPlace.Record -> (engine.memberDetailsPath(entry.organizationId, entry.userId.trim()) ?: return ReplayOutcome.NoRules).value
            OwnPlace.Account, null -> null
        }
        return bookings.keptCheck(entry, recordPath) ?: send(entry)
    }

    /** Where the person's own mobile number goes in the company it was typed in, by the company their account names now. */
    private sealed interface OwnPlace {
        data object Account : OwnPlace

        /** That company keeps it on its own record of them (`detailsKeptHere`, 1.195.0); [home]: the company the account names. */
        class Record(val home: JsonElement?) : OwnPlace

        /** Not known now: the change stays in the queue. */
        class Stopped(val outcome: ReplayOutcome) : OwnPlace
    }

    private suspend fun ownPlace(entry: OutboxEntry): OwnPlace {
        val account = writer.serverCopy("users/${entry.userId.trim()}")
        if (account.state == ServerCopyState.REFUSED || account.state == ServerCopyState.UNREACHED) {
            return OwnPlace.Stopped(ReplayOutcome.Retry(COULD_NOT_SEND, countsAsAttempt = true))
        }
        val home = account.fields?.let(::homeOrganizationOf)
        val kept = engine.detailsKeptHere(entry.organizationId, home) ?: return OwnPlace.Stopped(ReplayOutcome.NoRules)
        return if (kept) OwnPlace.Record(home) else OwnPlace.Account
    }

    /**
     * Whether [entry] waits for [earlier], the unsent ones queued for a document of its own. Not where only one of the two ends
     * up there: their own number goes on the record of a company that keeps its own of them ([ownRecord]), so one waiting for
     * its company to be open again holds back no other company's.
     */
    private suspend fun waitsBehind(entry: OutboxEntry, earlier: List<OutboxEntry>): Boolean {
        if (earlier.isEmpty()) return false
        val record = ownRecord(entry)
        return earlier.any { ownRecord(it) == record }
    }

    /**
     * The company on whose own record of the person [entry] ends up: it is their number, and nothing else, typed in a company
     * that keeps its own ([ownPlace]). Null for every other one, and while that is not known.
     */
    private suspend fun ownRecord(entry: OutboxEntry): String? {
        val payload = (if (entry.operation == OutboxOperation.PARTIAL_UPDATE) decodedOrNull<PartialUpdatePayload>(entry) else null) ?: return null
        if (ownMobileNumber(entry, payload) == null || (payload.set.keys + payload.remove).any { it != MOBILE_NUMBER }) return null
        return entry.organizationId.trim().takeIf { ownPlace(entry) is OwnPlace.Record }
    }

    /**
     * The documents [entry] writes, lower case (booking ids are compared without case, as iOS does): its `entityId`,
     * a booking save's or delete's document id, and a Replace's new booking id.
     */
    private fun documentKeys(entry: OutboxEntry): Set<String> {
        val keys = mutableSetOf(entry.entityId.trim().lowercase())
        val documentId = when (entry.operation) {
            OutboxOperation.BOOKING_SAVE -> decodedOrNull<BookingSavePayload>(entry)?.documentId
            OutboxOperation.BOOKING_DELETE -> decodedOrNull<BookingDeletePayload>(entry)?.documentId
            OutboxOperation.BOOKING_REPLACE -> decodedOrNull<BookingReplacePayload>(entry)?.booking?.documentId
            else -> null
        }
        documentId?.let { keys += it.trim().lowercase() }
        return keys - ""
    }

    private inline fun <reified T> decodedOrNull(entry: OutboxEntry): T? =
        runCatching { json.decodeFromJsonElement<T>(entry.payload) }.getOrNull()

    private suspend fun send(entry: OutboxEntry): ReplayOutcome = when (entry.operation) {
        OutboxOperation.PARTIAL_UPDATE -> decoded<PartialUpdatePayload>(entry) { sendPartial(entry, it) }
        OutboxOperation.BOOKING_SAVE -> decoded<BookingSavePayload>(entry) { bookings.save(entry, it, late(entry, it.isCreate) { bookings.confirmed(entry, it) }) { store.handedOver(entry.id, it) } }
        OutboxOperation.BOOKING_DELETE -> decoded<BookingDeletePayload>(entry) { bookings.delete(entry, it) }
        OutboxOperation.BOOKING_REPLACE -> decoded<BookingReplacePayload>(entry) { bookings.replace(entry, it) }
        OutboxOperation.LEAVE_CREATE -> decoded<DocumentCreatePayload>(entry) {
            // Checked again before it is sent: a day that has leave by now is refused, never written twice.
            leaveRecheck(entry, it)?.let { refused -> return@decoded refused }
            // The approver notices held for it go once the server confirms it, now or later (iOS `DeferredLeaveNoticeQueue`).
            val confirmed = { tell { followUps.settled(entry, confirmed = true) } }
            bookings.create(entry, it, late(entry, isCreate = true) { confirmed() }, confirmed = confirmed)
        }
        // Written by a newer build: kept for it, never guessed at.
        else -> ReplayOutcome.Retry(UNKNOWN_OPERATION, countsAsAttempt = false)
    }

    /**
     * A queued leave request checked again before it is sent (plan 1.123.0 S3): its own days (`parseHolidayDocument`, then
     * `leaveRecordDayKeys` in the organisation's zone) against the person's leave as the open session reads it now,
     * without the request itself (`leaveRequestCheck`). A refusal ends it unsent ([ReplayOutcome.Refused], its held
     * notices dropped); no answer stops the pass ([ReplayOutcome.NoRules]). Null sends it: no open session of its
     * organisation and account, or that session's leave could not be read, so this phone cannot judge (iOS sends it
     * unchecked).
     */
    private suspend fun leaveRecheck(entry: OutboxEntry, payload: DocumentCreatePayload): ReplayOutcome? {
        val reads = context?.current(entry.organizationId, entry.userId) ?: return null
        val records = reads.ownLeaveRecords() ?: return null
        val zone = reads.session.timeZone
        val parsed = engine.parseHolidays(listOf(StoredDocument(payload.documentId, payload.set)), zone) ?: return ReplayOutcome.NoRules
        // A document the reader rejects is sent as queued: the writer's own checks answer for it.
        val record = parsed.singleOrNull() ?: return null
        val slot = record.text("timeSlot") ?: return null
        val days = engine.leaveRecordDayKeys(record, zone, emptyList()) ?: return ReplayOutcome.NoRules
        val picks = days.map { LeavePick(it, slot) }
        val others = records.filter { !(it.text("id")?.trim().equals(payload.documentId.trim(), ignoreCase = true)) }
        val balance = JsonObject(mapOf("timeZone" to JsonPrimitive(zone), "nonWorkingDayKeys" to JsonArray(emptyList())))
        val check = engine.leaveRequestCheck(picks, others, balance) ?: return ReplayOutcome.NoRules
        return check.refusal?.let { ReplayOutcome.Refused(it) }
    }

    /** [entry]'s payload as [T], sent with [send]; an unreadable payload counts as a failed try. */
    private suspend inline fun <reified T> decoded(entry: OutboxEntry, send: (T) -> ReplayOutcome): ReplayOutcome {
        val payload = runCatching { json.decodeFromJsonElement<T>(entry.payload) }.getOrNull()
            ?: return ReplayOutcome.Retry(UNREADABLE, countsAsAttempt = true)
        return send(payload)
    }

    /**
     * Hears a write Firestore held past its wait: a later failure is read as an immediate one ([lateFailure]); a later
     * confirmation runs [confirmed], if any, only while the account that queued it is still the one signed in (as
     * [lateFailure]): after a sign-out or an account switch nothing is done for the old account.
     */
    private fun late(entry: OutboxEntry, isCreate: Boolean, confirmed: (suspend () -> Unit)? = null): (Throwable?) -> Unit =
        { error ->
            if (error != null) lateScope.launch { lateFailure(entry, error, isCreate) }
            else if (confirmed != null) lateScope.launch { if (entry.userId.trim() == latestUid) confirmed() }
        }

    /**
     * The typed VAT or UTR number over the stored ones, in one transaction ([TaxIdsSave.change], 1.190.0, point 43); the old
     * copies on `users/{uid}` go after it. A refusal is read as a create's: the document may not be there yet.
     */
    private suspend fun sendTaxNumbers(entry: OutboxEntry, payload: PartialUpdatePayload): ReplayOutcome {
        val uid = entry.userId.trim()
        val change = taxIdsSave.change(
            uid, payload.documentPath, payload.set.text("vatNumber"), payload.set.text("utrNumber"), uid, SyncWriteTrigger.OFFLINE_REPLAY,
            kept = if (entry.kept) payload.before?.let { KeptBefore.Known(it) } ?: KeptBefore.Unknown else null,
            stillHere = { uid == latestUid },
        )
        return when (change) {
            TaxIdsChange.Saved -> ReplayOutcome.Sent
            is TaxIdsChange.Refused -> ReplayOutcome.Refused(null)
            is TaxIdsChange.Overtaken -> bookings.overtaken(entry, change.decision)
            TaxIdsChange.RulesUnavailable -> ReplayOutcome.NoRules
            TaxIdsChange.NotAllowed -> ReplayOutcome.Retry(NOT_ALLOWED, countsAsAttempt = false)
            is TaxIdsChange.Failed -> outcomeOf(WriteResult.Failed(change.message, change.code), isCreate = true)
        }
    }

    private suspend fun sendPartial(entry: OutboxEntry, payload: PartialUpdatePayload): ReplayOutcome {
        if (payload.taxNumbersOnly) return sendTaxNumbers(entry, payload)
        // A whole document or a set-merge never edits a missing document: its refusal is read as a create's.
        val merges = payload.replacesDocument || payload.mergesDocument
        // The person's own mobile number: once the server has it, the copy onto their own Operatives row (#47).
        val mobile = ownMobileNumber(entry, payload)
        // In a company that is not their own it is split as it is sent, by the company their account names now (1.195.0).
        val split = when (val place = mobile?.let { ownPlace(entry) }) {
            is OwnPlace.Stopped -> return place.outcome
            is OwnPlace.Record -> {
                val uid = entry.userId.trim()
                memberDetailsSplit(
                    engine, writer, entry.organizationId, place.home, uid, payload.set, payload.remove, payload.serverTimeFields, writerUserId = uid, writerIsAdmin = false,
                ) ?: return ReplayOutcome.NoRules
            }
            OwnPlace.Account, null -> null
        }
        if (split != null && split.refused.isNotEmpty()) return ReplayOutcome.Refused(null)
        // The record is made when it is not there; the account is not.
        val isCreate = merges || split?.account?.isEmpty == true
        val had = payload.before?.text(MOBILE_NUMBER)
        // The person's own VAT / UTR document: once the server has it, the old copies on `users/{uid}` go (#718).
        val taxIds = isOwnTaxIds(entry, payload)
        val late = late(entry, isCreate, when {
            mobile != null -> { { copyOwnMobile(entry, mobile, had) } }
            taxIds -> { { removeOldTaxIds(entry) } }
            else -> null
        })
        val result = if (split != null) {
            writer.batch(split.ops(entry.userId.trim()), entry.userId, SyncWriteTrigger.OFFLINE_REPLAY, onSettledAfterTimeout = late)
        } else if (payload.mergesDocument) {
            // The ⚙ My list (`myWorksPicksWriteFields`), as iOS `writeMyWorksPicks` writes it: `setData(merge: true)`.
            writer.setMerge(
                path = payload.documentPath,
                fields = payload.set,
                uid = entry.userId,
                trigger = SyncWriteTrigger.OFFLINE_REPLAY,
                withMetadata = payload.withMetadata,
                serverTimeFields = payload.serverTimeFields,
                onSettledAfterTimeout = late,
            )
        } else if (payload.replacesDocument) {
            // The whole document (`taxIdsDocumentFields`), as iOS replays `replacesDocument` with a set.
            writer.setDocument(
                path = payload.documentPath,
                fields = payload.set,
                uid = entry.userId,
                trigger = SyncWriteTrigger.OFFLINE_REPLAY,
                withMetadata = payload.withMetadata,
                serverTimeFields = payload.serverTimeFields,
                onSettledAfterTimeout = late,
            )
        } else {
            writer.update(
                path = payload.documentPath,
                write = RulebookWrite(payload.set, payload.remove),
                uid = entry.userId,
                trigger = SyncWriteTrigger.OFFLINE_REPLAY,
                withMetadata = payload.withMetadata,
                serverTimeFields = payload.serverTimeFields,
                onSettledAfterTimeout = late,
            )
        }
        if (mobile != null && result == WriteResult.Saved) copyOwnMobile(entry, mobile, had)
        if (taxIds && result == WriteResult.Saved) removeOldTaxIds(entry)
        return outcomeOf(result, isCreate)
    }

    /** True when [payload] is the person's own whole VAT / UTR document (`sensitiveProfileDocPath`), queued by My Profile. */
    private suspend fun isOwnTaxIds(entry: OutboxEntry, payload: PartialUpdatePayload): Boolean =
        entry.actionId == OwnAccountWriter.PROFILE_ACTION && payload.replacesDocument &&
            payload.documentPath == engine.sensitiveProfileDocPath(entry.userId.trim())

    /**
     * The old VAT and UTR off the person's `users/{uid}` ([TaxIdsSave.removeOldCopies]), after their private document was
     * sent, so the order offline is the order online. It is not queued itself: a failure leaves the old copies for the
     * next save, and never puts the sent change back.
     */
    private suspend fun removeOldTaxIds(entry: OutboxEntry) {
        if (entry.userId.trim() != latestUid) return
        tell { taxIdsSave.removeOldCopies(entry.userId.trim(), entry.userId.trim(), SyncWriteTrigger.OFFLINE_REPLAY) }
    }

    /**
     * The mobile number a queued change of the person's own `users/{uid}` sends (`mobileNumber` in its `set`, "" when
     * it removes it), or null when it is not one (another action, document or field). Plumbing: what was queued, not a rule.
     */
    private fun ownMobileNumber(entry: OutboxEntry, payload: PartialUpdatePayload): String? {
        if (entry.actionId != OwnAccountWriter.PROFILE_ACTION || payload.replacesDocument || payload.mergesDocument) return null
        if (payload.documentPath.trim() != "users/${entry.userId.trim()}") return null
        return when (val value = payload.set[MOBILE_NUMBER]) {
            null -> if (MOBILE_NUMBER in payload.remove) "" else null
            is JsonNull -> ""
            is JsonPrimitive -> value.content.trim()
            else -> null
        }
    }

    /**
     * iOS `UserStore.copyProfileToLinkedOperativeRow` after `saveOwnProfileThenCopy`'s write: the copy through
     * [LinkedRowCopier] (`linkedRosterRowFor`, `linkedRosterRowProfileFields`, one partial update with
     * `writeMetadataFields`) with the open session's live lists, as My Profile copies online. Only for the account and
     * organisation that queued it, and only while that session is open (iOS copies with the stores it holds); the
     * profile change has already left the queue, and a copy that fails or has no answer never puts it back.
     */
    private suspend fun copyOwnMobile(entry: OutboxEntry, mobile: String, previousMobile: String?) {
        val copier = rowCopier ?: return
        if (entry.userId.trim() != latestUid) return
        try {
            val reads = context?.current(entry.organizationId, entry.userId) ?: return
            val inputs = reads.linkedRowInputs() ?: return
            copier.copyOwnMobile(reads.session, inputs, mobile, trigger = SyncWriteTrigger.OFFLINE_REPLAY, previousMobile = previousMobile)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The copy never undoes or holds back the profile change (iOS: "Saved. Updating your Operatives record failed").
        }
    }

    private suspend fun outcomeOf(result: WriteResult, isCreate: Boolean): ReplayOutcome = when (result) {
        WriteResult.Saved, WriteResult.NothingToWrite, WriteResult.PendingSync -> ReplayOutcome.Sent
        is WriteResult.Refused -> ReplayOutcome.Refused(result.message)
        WriteResult.RulesUnavailable -> ReplayOutcome.NoRules
        // The rulebook no longer lets a replay write: kept, not an attempt (a rulebook change, not the server).
        WriteResult.NotAllowed -> ReplayOutcome.Retry(NOT_ALLOWED, countsAsAttempt = false)
        is WriteResult.Failed -> when (engine.replayRefusedIsFinal(result.code, isCreate = isCreate)) {
            null -> ReplayOutcome.NoRules
            // Firestore's own error text is not for the person: the alert says the app's fallback instead.
            true -> ReplayOutcome.Refused(null)
            false -> ReplayOutcome.Retry(result.message, countsAsAttempt = true)
        }
    }

    /** The server failed a write Firestore had held (it had left the queue as Pending sync). */
    private suspend fun lateFailure(sent: OutboxEntry, error: Throwable, isCreate: Boolean) {
        // Signed out (or another account) since it was sent: nothing is reported to, or queued for, the next account.
        if (sent.userId.trim() != latestUid) return
        // Answered now: nothing of a booking's edit is with Firestore any more.
        val entry = if (isBookingSave(sent) && !isCreate) sent.copy(handedOver = false) else sent
        val outcome = try {
            val written = writer.outcomeOf(error, isCreate)
            // A booking save is read as its immediate answer is (BookingReplay): a final refusal is
            // `bookingReplayRefusedIsFinal`'s and an edit's is recorded for "Not synced".
            val save = if (entry.operation == OutboxOperation.BOOKING_SAVE) decodedOrNull<BookingSavePayload>(entry) else null
            if (save != null) bookings.saveOutcome(entry, save, written) else outcomeOf(written, isCreate)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ReplayOutcome.NoRules
        }
        // Signed out (or another account) while the server was asked why: as in a pass ([run]), what it answered is not theirs.
        // Nothing is reported to the next account, and the change waits for the person who made it.
        if (entry.userId.trim() != latestUid) {
            runCatching { results?.dismiss(entry.id) }
            runCatching {
                store.putBack(entry)
                store.putAside(latestUid, now())
            }
            return
        }
        when (outcome) {
            is ReplayOutcome.Refused -> {
                store.removeAndRestore(entry.id, settled = true)
                store.dropEditsOf(entry)
                refuse(entry, outcome.message)
                tell { followUps.settled(entry, confirmed = false) }
                // Outside a pass: the person is told now, as after a pass.
                if (isBookingSave(entry)) announceRefusals()
            }
            is ReplayOutcome.Retry -> runCatching {
                store.putBack(entry.copy(attemptCount = entry.attemptCount + if (outcome.countsAsAttempt) 1 else 0, lastError = outcome.message))
            }
            // Never lose the change: without a rulebook answer it goes back in the queue, not counted.
            else -> runCatching { store.putBack(entry) }
        }
    }

    private fun isBookingSave(entry: OutboxEntry) = entry.operation == OutboxOperation.BOOKING_SAVE

    /** Runs a follow-up; its failure is never the queue's (the change itself is already settled). */
    private inline fun tell(block: () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // A follow-up that fails is lost, as iOS's notification observers' are.
        }
    }

    private fun refuse(entry: OutboxEntry, message: String?) {
        refusedState.update { it + RefusedReplay(entry, message, now()) }
    }

    companion object {
        /** iOS `OfflineSyncCoordinator.maxAttempts` (5). A Swift constant, not a rulebook one (proposal P37). */
        const val MAX_ATTEMPTS = 5

        // Kotlin-side texts for failures iOS words in Swift (proposal P38).
        internal const val UNREADABLE = "This change could not be read on this phone."
        internal const val UNKNOWN_OPERATION = "This change was saved by a newer version of the app."
        internal const val NOT_ALLOWED = "This change can't be sent right now."
        internal const val COULD_NOT_SEND = "This change couldn't be sent."

        private const val MOBILE_NUMBER = "mobileNumber"
    }
}
