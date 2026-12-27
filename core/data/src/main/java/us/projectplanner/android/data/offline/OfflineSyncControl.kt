package us.projectplanner.android.data.offline

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import us.projectplanner.android.rulebook.OfflineSyncResultRow

/**
 * What else this phone still has to send for the signed-in person, outside the queue: their submitted site audits (iOS
 * `SiteAuditOfflineStore`, which its banner, "Sync now", retry timer and sign-out question count beside `OfflineOutboxStore`).
 */
interface AlsoWaiting {
    val waiting: StateFlow<Int>

    /** How many [userId] has on this phone, in every organisation: what stays for them when the app signs them out. */
    suspend fun waitingFor(userId: String): Int = waiting.value

    /** Tries each of them again; returns once each has been tried. */
    suspend fun sendAll()

    companion object {
        val None = object : AlsoWaiting {
            override val waiting = MutableStateFlow(0)
            override suspend fun sendAll() = Unit
        }
    }
}

/**
 * What the screens may do with the queue (parity A16, A81): the sync list's Retry now, Retry and Discard, the refusal
 * the person is told once, and the sign-out that first tries to send what is waiting (iOS `OfflineSyncQueueSheet`,
 * `SignOutConfirmation`). Passes run in [scope], which outlives any screen, so closing a screen never cuts a pass.
 *
 * Nothing is sent while [online] is false (iOS `refreshConnectionAndSync` syncs only when online): a send offline
 * would only hand the change to Firestore's own queue, out of the sync list and the sign-out warning.
 *
 * Bookings (wave 3): Undo delete / Undo replace in the sync list, and the refused changes kept for "Not synced"
 * ([results], RULEBOOK §2 1.86.0).
 */
class OfflineSyncControl(
    private val store: OutboxStore,
    private val replayer: OutboxReplayer,
    private val online: StateFlow<Boolean>,
    private val scope: CoroutineScope,
    private val finishSyncMillis: Long = FINISH_SYNC_TIMEOUT_MILLIS,
    private val results: OfflineSyncResultStore? = null,
    /** What else only a chosen sign-out removes from this phone: the person's site audit drafts (RULEBOOK §29). */
    private val alsoClear: suspend () -> Unit = {},
    private val others: AlsoWaiting = AlsoWaiting.None,
) {
    init {
        // The saved queue is read at once (iOS `OfflineOutboxStore.init`), so the banner, the sync list and the
        // sign-out warning count it from the first screen, offline too. "Not synced" is read the same way.
        scope.launch { safely { store.load() } }
        results?.let { r -> scope.launch { safely { r.load() } } }
    }

    /** Every "Not synced" record on this phone (every account's; [notSyncedRows] shows the signed-in one's). */
    val notSynced: StateFlow<List<OfflineSyncResultRecord>> = results?.records ?: MutableStateFlow(emptyList())

    /** The red "Not synced" banner shows (notifications were off when changes were refused). */
    val showsNotSyncedBanner: StateFlow<Boolean> = results?.showsBanner ?: MutableStateFlow(false)

    /** The signed-in account's records ([userId]), as the sync list counts them. */
    fun visibleNotSynced(records: List<OfflineSyncResultRecord>, userId: String?): List<OfflineSyncResultRecord> =
        results?.visible(records, userId).orEmpty()

    /** The "Not synced" rows from the rulebook (`offlineSyncResultRows`); null without its answer. */
    suspend fun notSyncedRows(records: List<OfflineSyncResultRecord>, userId: String?, timeZone: String, openOrganizationId: String): List<OfflineSyncResultRow>? =
        results?.rows(records, userId, timeZone, openOrganizationId) ?: emptyList<OfflineSyncResultRow>().takeIf { results == null }

    /** "Got it" on a "Not synced" row. */
    fun dismissNotSynced(id: String) {
        val r = results ?: return
        scope.launch { safely { r.dismiss(id) } }
    }

    /** "Not synced" was opened: the banner has done its job. */
    fun notSyncedSeen() {
        val r = results ?: return
        scope.launch { safely { r.markSeen() } }
    }

    /** "Undo delete" / "Undo replace" in the sync list (RULEBOOK §2). Not while a pass sends. */
    fun undo(entryId: String) {
        if (replayer.syncing.value) return
        scope.launch { safely { replayer.undo(entryId) } }
    }

    /** The signed-in person's queued changes, oldest first; one kept for somebody else is never here ([OutboxStore.entries]). */
    val entries: StateFlow<List<OutboxEntry>> = store.entries

    /** The person's submitted site audits not saved yet. */
    val siteAuditsWaiting: StateFlow<Int> = others.waiting

    /** Everything a sign-out would discard (iOS `PendingSyncCount.current`). */
    val waitingCount: Flow<Int> = combine(entries, others.waiting) { queued, audits -> queued.size + audits }

    val syncing: StateFlow<Boolean> = replayer.syncing

    val refused: StateFlow<List<RefusedReplay>> = replayer.refused

    /** True when [entry] stopped trying on its own and waits for Retry or Discard. */
    fun reachedAttemptLimit(entry: OutboxEntry): Boolean = entry.attemptCount >= OutboxReplayer.MAX_ATTEMPTS

    /** "Retry now" in the sync list (iOS `refreshConnectionAndSync(userRetry:)`): only online. */
    fun retryNow(userId: String?) {
        if (!online.value) return
        scope.launch { safely { replayer.replay(userId) } }
        scope.launch { safely { others.sendAll() } }
    }

    /**
     * Home's ↻ Refresh and pull to refresh (iOS `SmartCacheService.refreshConnectionAndSync()`, without `userRetry`):
     * while [online], one pass over the queue, and the call returns once no pass is sending (a pass already running is
     * waited for, as iOS `performSync` is single-flight), never longer than [finishSyncMillis] (a slow send carries on in
     * the background). The wait is on the whole pass ([OutboxReplayer.passRunning]), not only its sends. Offline nothing
     * is sent and it returns at once. The pass runs in [scope], so a screen that closes mid-pass never cuts it. Returns
     * true when a pass ran.
     *
     * The connection is [online] as the phone's default-network callback last said ([Connectivity]); it is not read
     * again here (iOS re-reads `currentPath`), so a snapshot taken mid-handover never overrules a later callback.
     */
    suspend fun refreshConnectionAndSync(userId: String?): Boolean {
        if (!online.value) return false
        // Photos can take minutes, so the page never waits for them.
        scope.launch { safely { others.sendAll() } }
        withTimeoutOrNull(finishSyncMillis) {
            scope.launch { safely { replayer.replay(userId) } }.join()
            replayer.passRunning.first { !it }
        }
        return true
    }

    /** "Retry" on a change that stopped trying: it starts its tries again; [OutboxSync] sends it once online. */
    fun retry(entryId: String) {
        scope.launch { safely { replayer.retry(entryId) } }
    }

    /** "Discard": the change leaves the queue unsent. */
    fun discard(entryId: String) {
        scope.launch { safely { replayer.discard(entryId) } }
    }

    /** The person has seen these refusals. */
    fun acknowledge(entryIds: Set<String>) = replayer.acknowledge(entryIds)

    /**
     * "Sync now" before signing out: sends what is waiting, waiting at most [finishSyncMillis] (a slow send carries
     * on in the background). Offline nothing is sent. Returns how many changes are still waiting. The wait is on the whole
     * pass, as [refreshConnectionAndSync]'s: one that began by itself when the signal came back may still be at its checks.
     */
    suspend fun syncBeforeSignOut(userId: String?): Int {
        safely { store.load() }
        if (online.value) {
            withTimeoutOrNull(finishSyncMillis) {
                val audits = scope.launch { safely { others.sendAll() } }
                scope.launch { safely { replayer.replay(userId) } }.join()
                replayer.passRunning.first { !it }
                audits.join()
            }
        }
        return store.entries.value.size + others.waiting.value
    }

    /** "Sign out anyway": lets a pass that is running now finish first, never waiting longer than the limit. */
    suspend fun waitUntilIdle() {
        withTimeoutOrNull(finishSyncMillis) { replayer.passRunning.first { !it } }
    }

    /**
     * At sign-out. [chosen]: the person's own queued changes and site audit drafts go (they were asked), nobody else's. One the
     * app makes by itself keeps them all for when that person is back (RULEBOOK §2 "Signed out by the app", §29 "Sign-out and
     * old copies"), unseen by anybody else. Returns how many are kept for them.
     */
    suspend fun clearOnSignOut(chosen: Boolean = true): Int {
        if (chosen) {
            safely { alsoClear() }
            safely { replayer.signedOutByPerson() }
            return 0
        }
        val person = replayer.signedInNow
        var kept = 0
        safely { kept += others.waitingFor(person) }
        safely { kept += replayer.keepForLater() }
        return kept
    }

    private suspend fun safely(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The queue file couldn't be read or saved; the next pass or sign-out tries again.
        }
    }

    companion object {
        /** iOS `SignOutConfirmationModifier.finishSyncTimeoutSeconds` (12 s). A Swift constant (proposal P37). */
        const val FINISH_SYNC_TIMEOUT_MILLIS = 12_000L
    }
}
