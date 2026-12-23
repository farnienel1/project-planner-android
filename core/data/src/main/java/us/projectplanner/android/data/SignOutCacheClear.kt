package us.projectplanner.android.data

import com.google.firebase.firestore.FirebaseFirestore
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.cancellation.CancellationException

/**
 * Whether Firestore's copy of documents on this phone is to be cleared at the app's next start. Kept on the phone
 * (not in memory), so it survives the restart that follows a sign-out and a process the system ended first.
 */
interface CacheClearMarker {
    fun requested(): Boolean

    /** Saved before this returns: the process may end straight after. */
    fun request()

    fun done()
}

/**
 * After a sign-out, Firestore's on-phone cache goes, so the next account on this phone never reads the previous
 * person's cached documents (owner's request of 23 Dec 2026). A device step, not a shared rule (RULEBOOK §1: device
 * storage is a cache; §15: platform-specific). iOS does not clear its Firestore cache on sign-out (known issue).
 *
 * Firestore can only clear its cache while it is not running, and this app holds one Firestore for its whole life, so
 * the sign-out marks it ([request]) and the app restarts; [FirestoreCacheClearAtStart] clears it at that start, before
 * Firestore is first used.
 *
 * Nothing unsent is lost: the cache also holds the writes the server has not confirmed yet, which Firestore sends only
 * while that same account is signed in. So the cache is marked only when [writesSent] says every write of the account
 * signing out has reached the server; otherwise it is kept, and those writes still go when that person signs back in.
 */
class SignOutCacheClear(
    private val marker: CacheClearMarker,
    /** With the account still signed in: true when Firestore holds no write the server has not confirmed. */
    private val writesSent: suspend () -> Boolean,
) {
    /** Before Firebase Auth signs out. False when a write is still waiting, or when that couldn't be told. */
    suspend fun mayClear(): Boolean = try {
        writesSent()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        false
    }

    /** Just before Firebase Auth signs out, when [mayClear] said so. */
    fun request() = marker.request()

    /** A sign-out has asked for the cache to go and the app has not restarted since. */
    val requested: Boolean get() = marker.requested()

    companion object {
        /**
         * How long sign-out waits to learn whether every write has reached the server, after the push-token clean-up
         * has already had its own wait (`WRITE_TIMINGS.signOutCleanupSeconds`). Firestore answers at once when nothing
         * is waiting; a write still waiting after the clean-up's wait means the phone is offline, and the cache is kept.
         */
        const val WRITES_SENT_LIMIT_MILLIS = 1_000L
    }
}

/** At the app's start, before anything uses Firestore: clears its cache when a sign-out asked for it. */
object FirestoreCacheClearAtStart {
    /** Firestore only deletes its files on the phone; this is a bound in case it never answers. */
    const val LIMIT_MILLIS = 3_000L

    /**
     * Returns true when the cache was cleared. [firestore] is asked for only when a sign-out marked the cache, and must
     * not have been used yet in this process. When the clear
     * fails or does not finish in [limitMillis], the marker stays and the next start tries again.
     */
    fun runIfRequested(marker: CacheClearMarker, limitMillis: Long = LIMIT_MILLIS, firestore: () -> FirebaseFirestore): Boolean {
        if (!marker.requested()) return false
        val cleared = AtomicBoolean(false)
        val finished = CountDownLatch(1)
        try {
            // Answered on Firestore's own thread, so a caller on the main thread can wait for it here.
            firestore().clearPersistence().addOnCompleteListener({ it.run() }) { task ->
                cleared.set(task.isSuccessful)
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
}
