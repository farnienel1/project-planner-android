package us.projectplanner.android.data

import com.google.firebase.firestore.FirebaseFirestore
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.cancellation.CancellationException

/**
 * Whether this phone's saved copies (Firestore's cache and the app's cache folder) are to be cleared at the app's next
 * start, and for whose sign-out. Kept on the phone (not in memory), so it survives the restart that follows a sign-out
 * and a process the system ended first.
 */
interface CacheClearMarker {
    /**
     * The uid whose sign-out asked for the clear; [SIGNED_OUT] once a start has seen nobody signed in (or signed that
     * person out); null when no clear is asked.
     */
    fun requested(): String?

    /** Saved before this returns: the process may end straight after. */
    fun request(uid: String)

    fun done()

    companion object {
        const val SIGNED_OUT = ""
    }
}

/**
 * After a sign-out, this phone's saved copies go, so the next account on this phone never reads the previous person's
 * cached documents or files (owner's request of 23 Dec 2026). A device step, not a shared rule (RULEBOOK §1: device
 * storage is a cache; §15: platform-specific). iOS does not clear its Firestore cache on sign-out (known issue).
 *
 * Firestore can only clear its cache while it is not running, and this app holds one Firestore for its whole life, so
 * the sign-out marks it with the uid signing out ([signOut]) and the app restarts ([restartIfMarked]);
 * [CacheClearAtStart] clears it at that start, before Firestore is first used.
 *
 * Nothing unsent is lost: the cache also holds the writes the server has not confirmed yet, which Firestore sends only
 * while that same account is signed in. So the cache is marked only when [writesSent] says every write of the account
 * signing out has reached the server; otherwise any earlier mark is removed and the cache is kept, and those writes
 * still go when that person signs back in. A mark never acts for another account ([signedIn], [CacheClearAtStart]).
 */
class SignOutCacheClear(
    private val marker: CacheClearMarker,
    /** With the account still signed in: true when Firestore holds no write the server has not confirmed. */
    private val writesSent: suspend () -> Boolean,
) {
    /**
     * Signs [uid] out with [authSignOut], marking the cache first when every write has reached the server (removing
     * any mark otherwise). Marked before Firebase Auth signs out, so the session's sign-out step always sees it.
     */
    suspend fun signOut(uid: String, authSignOut: () -> Unit) {
        if (mayClear()) marker.request(uid) else marker.done()
        authSignOut()
    }

    /** False when a write is still waiting, or when that couldn't be told. */
    private suspend fun mayClear(): Boolean = try {
        writesSent()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        false
    }

    /** The session's sign-out step, [uid] having just signed out: restarts only when that sign-out marked the cache. */
    fun restartIfMarked(uid: String, restart: () -> Unit) {
        if (marker.requested() == uid) restart()
    }

    /** [uid] is signed in: a mark left by anyone else is dropped, so it can never clear this person's unsent writes. */
    fun signedIn(uid: String) {
        val mark = marker.requested() ?: return
        if (mark != uid) marker.done()
    }

    companion object {
        /**
         * How long sign-out waits to learn whether every write has reached the server, after the push-token clean-up
         * has already had its own wait (`WRITE_TIMINGS.signOutCleanupSeconds`). Firestore answers at once when nothing
         * is waiting; a write still waiting after the clean-up's wait means the phone is offline, and the cache is kept.
         */
        const val WRITES_SENT_LIMIT_MILLIS = 1_000L
    }
}

/** At the app's start, before anything uses Firestore: clears this phone's saved copies when a sign-out asked for it. */
object CacheClearAtStart {
    /** Firestore only deletes its files on the phone; this is a bound in case it never answers. */
    const val LIMIT_MILLIS = 3_000L

    /**
     * Returns true when the cache was cleared. Firebase Auth may still show the person who signed out (it saves the
     * sign-out to the phone later, and the restart may end the process first), so with the mark's account signed in it
     * is signed out first ([signOut]); with anyone else signed in the mark is dropped and nothing is cleared, so that
     * account's unsent writes stay. Then [clearFiles] (the app's cache folder) and [clearFirestore] (on a Firestore not
     * used yet in this process). When that fails or does not finish in [limitMillis], the mark stays (for nobody
     * signed in) and the next start tries again.
     */
    fun runIfRequested(
        marker: CacheClearMarker,
        signedInUid: () -> String?,
        signOut: () -> Unit,
        clearFiles: () -> Unit,
        clearFirestore: (done: (Boolean) -> Unit) -> Unit,
        limitMillis: Long = LIMIT_MILLIS,
    ): Boolean {
        val mark = marker.requested() ?: return false
        try {
            val current = signedInUid()?.takeIf { it.isNotBlank() }
            if (current != null) {
                if (current != mark) {
                    marker.done()
                    return false
                }
                signOut()
            }
            // From here the mark acts only while nobody is signed in.
            if (mark != CacheClearMarker.SIGNED_OUT) marker.request(CacheClearMarker.SIGNED_OUT)
            clearFiles()
        } catch (e: Exception) {
            return false
        }
        val cleared = AtomicBoolean(false)
        val finished = CountDownLatch(1)
        try {
            clearFirestore { ok ->
                cleared.set(ok)
                finished.countDown()
            }
        } catch (e: Exception) {
            return false
        }
        finished.await(limitMillis, TimeUnit.MILLISECONDS)
        if (!cleared.get()) return false
        marker.done()
        return true
    }

    /** [runIfRequested]'s Firestore step: answered on Firestore's own thread, so the main thread may wait for it. */
    fun firestoreClear(firestore: () -> FirebaseFirestore): (done: (Boolean) -> Unit) -> Unit = { done ->
        firestore().clearPersistence().addOnCompleteListener({ it.run() }) { task -> done(task.isSuccessful) }
    }
}
