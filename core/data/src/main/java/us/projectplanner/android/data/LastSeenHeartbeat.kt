package us.projectplanner.android.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.TransactionResult

/**
 * Records `users/{uid}.lastSeenAt` for the signed-in person while the app is open, so "Last active" on the People
 * screens (web, iOS and Android, `parseUserDocument`'s `lastSeenAtMs`) shows when they last used Android too.
 * iOS: `UserStore.recordCurrentUserLastSeenIfDue` (called on every return to the foreground) and `ContentView`'s
 * `LastSeenHeartbeat` loop (every 15 minutes while the app stays in the foreground). Web: `recordLastSeenIfDue` in
 * `AppShell` (on mount, when the tab becomes visible, every 15 minutes while it is visible).
 *
 * - Each time someone is signed in with the app in the foreground and the rulebook running, it records once, then
 *   again every [intervalMs] while that stays so.
 * - A write is never made within [throttleMs] of the last attempt (iOS and web: 2 minutes, set before the write, so a
 *   failed write also waits). The throttle is per account: a different signed-in person starts afresh, so one
 *   account's beat never holds back the next account's first beat on the same phone.
 * - RULEBOOK §1: `lastSeenAt` is a field the device itself owns, the one kind of write a launch, a return to the
 *   foreground or a timer may make. It goes through [FirestoreWriter.deviceOwnedTransaction] (signed-in account only,
 *   write metadata added).
 * - A failure is ignored (iOS and web only log it): "Last active" is a hint, and the next beat tries again.
 *
 * Plumbing, not a business rule: the interval and throttle are how often this phone reports itself (engineering
 * parameters). They are Swift and TypeScript constants with no rulebook export, copied from iOS and web until web
 * proposal P390 packs them.
 *
 * @param write records `lastSeenAt` = [atMs] for [uid] ([recordLastSeen]).
 */
class LastSeenHeartbeat(
    private val write: suspend (uid: String, atMs: Long) -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
    private val throttleMs: Long = THROTTLE_MS,
    private val intervalMs: Long = INTERVAL_MS,
) {
    private val lock = Mutex()
    private var lastAttemptAtMs: Long? = null

    /** Whose beat [lastAttemptAtMs] was: a different uid clears it. */
    private var lastAttemptUid: String? = null

    /** Records `lastSeenAt` for [uid] unless the last attempt was less than [throttleMs] ago. Nobody signed in: nothing. */
    suspend fun recordIfDue(uid: String?) {
        val id = uid?.trim()?.takeIf { it.isNotEmpty() } ?: return
        val at = now()
        val due = lock.withLock {
            if (id != lastAttemptUid) lastAttemptAtMs = null
            val last = lastAttemptAtMs
            // A clock set back counts as due: never a heartbeat stuck behind a time in the future.
            if (last != null && at - last in 0 until throttleMs) {
                false
            } else {
                lastAttemptAtMs = at
                lastAttemptUid = id
                true
            }
        }
        if (!due) return
        try {
            write(id, at)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // As iOS and web: a failed heartbeat is only logged there; the next one tries again.
        }
    }

    /**
     * Beats while [signedInUserId] names someone, [foreground] is true and [rulesReady] is true: once at the start of
     * each such stretch (a launch, a sign-in, a return to the app), then every [intervalMs].
     */
    fun start(
        scope: CoroutineScope,
        signedInUserId: Flow<String?>,
        foreground: Flow<Boolean>,
        rulesReady: Flow<Boolean>,
    ): Job = scope.launch {
        combine(signedInUserId, foreground, rulesReady) { uid, open, ready ->
            uid?.trim()?.takeIf { it.isNotEmpty() && open && ready }
        }
            .distinctUntilChanged()
            .collectLatest { uid ->
                if (uid == null) return@collectLatest
                while (true) {
                    recordIfDue(uid)
                    delay(intervalMs)
                }
            }
    }

    companion object {
        /** iOS `LastSeenHeartbeat.intervalSeconds` (15 minutes) and web `LAST_SEEN_VISIBLE_INTERVAL_MS`. */
        const val INTERVAL_MS: Long = 15 * 60_000L

        /** iOS `recordCurrentUserLastSeenIfDue` (`< 120` seconds) and web `LAST_SEEN_THROTTLE_MS`. */
        const val THROTTLE_MS: Long = 2 * 60_000L

        /** The users document field (RULEBOOK §1 "the signed-in user's `lastSeenAt`"; `parseUserDocument` reads it). */
        const val LAST_SEEN_AT = "lastSeenAt"
    }
}

/**
 * Writes `users/{uid}.lastSeenAt` = [atMs] (an SDK Timestamp, as iOS `Timestamp(date: Date())` and web
 * `Timestamp.now()`) through the device-owned entry point, with the write metadata and the server `updatedAt`. iOS twin:
 * `FirebaseBackend.updateUserLastSeenAt` (a merge). A users document that is missing is left missing (true: written;
 * false: no document, nothing written): a heartbeat never makes a stub account document (the write layer's
 * edit-of-missing refusal, `editOfMissingDocumentIsRefused`, applied to this merge).
 */
suspend fun FirestoreWriter.recordLastSeen(uid: String, atMs: Long): TransactionResult<Boolean> =
    deviceOwnedTransaction(uid) {
        if (read() == null) return@deviceOwnedTransaction false
        setMerge(JsonObject(emptyMap()), timestampFields = mapOf(LastSeenHeartbeat.LAST_SEEN_AT to atMs))
        true
    }
