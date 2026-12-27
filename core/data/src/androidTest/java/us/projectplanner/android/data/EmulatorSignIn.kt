package us.projectplanner.android.data

import android.os.Handler
import android.os.Looper
import com.google.firebase.FirebaseException
import com.google.firebase.auth.AuthResult
import com.google.firebase.auth.FirebaseAuth
import com.google.android.gms.tasks.Task
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

/**
 * Time limits and the user switch for the emulator rules tests (known issues #131 and its follow-up).
 *
 * Every wait on the emulators goes through [step] (a Firebase task, an editor or writer call) or [rest] (a seed or Auth
 * admin call over HTTP), so a stall fails within its limit, naming what it was waiting for, rather than at the runner's
 * 5-minute limit with no clue.
 *
 * Signing a different user into a Firebase app the test keeps using: Firestore files a write under the user it has when
 * the write is queued, and settles it only while that user is still signed in (Firestore SDK `SyncEngine.addUserCallback`
 * / `notifyUser`). Firebase Auth tells Firestore of a new user around when the sign-in's task completes (its token
 * listeners run on the main thread). A write made in that moment is queued under the previous user, and once Firestore
 * switches it never completes (`DataParityEmulatorTest` in #168, `SubcontractorDocumentsEmulatorTest` on #171).
 *
 * [signIn] returns only once Auth has told its token listeners of the new user and the main thread has then run once
 * more. [Likely] that covers Firestore's own listener: Auth is closed source, so that it tells all its token listeners
 * in one main-thread pass, or posts Firestore's call no later than ours, is read from its behaviour, not its code. A
 * class that signs in once per app before using Firestore (`WriterRulesRig`, `DataParityEmulatorTest`) does not need it.
 */
internal object EmulatorSignIn {
    const val STEP_MS = 30_000L

    /** [block] within [limitMs]; past it the test fails naming [what], rather than waiting for the runner's limit. */
    suspend fun <T> step(what: String, limitMs: Long = STEP_MS, block: suspend () -> T): T = try {
        withTimeout(limitMs) { block() }
    } catch (e: TimeoutCancellationException) {
        throw AssertionError("Stuck for $limitMs ms: $what", e)
    }

    /**
     * A blocking emulator REST call (seeding, Auth admin) to [url], with [limitMs] to connect and to read; past it the
     * test fails naming [what]. [step] cannot stop a blocking call, so the limit is the connection's own.
     */
    fun <T> rest(what: String, url: URL, limitMs: Long = STEP_MS, block: (HttpURLConnection) -> T): T {
        val connection = url.openConnection() as HttpURLConnection
        connection.connectTimeout = limitMs.toInt()
        connection.readTimeout = limitMs.toInt()
        return try {
            block(connection)
        } catch (e: SocketTimeoutException) {
            throw AssertionError("Stuck for $limitMs ms: $what", e)
        } finally {
            connection.disconnect()
        }
    }

    /**
     * [signIn], asked once more when nothing answered it: the Auth emulator closes a connection that has been idle for some
     * seconds, and a request sent on it at that moment ends in "unexpected end of stream". An answer, a refusal too, stands.
     */
    suspend fun answered(signIn: suspend () -> Task<AuthResult>): AuthResult = try {
        signIn().await()
    } catch (e: FirebaseException) {
        if ("unexpected end of stream" !in e.message.orEmpty()) throw e
        signIn().await()
    }

    /** Waits until the main thread has run everything posted to it before this call. */
    private suspend fun mainThreadPass() =
        suspendCancellableCoroutine<Unit> { done -> Handler(Looper.getMainLooper()).post { done.resume(Unit) } }

    /** Signs the current user out, then [uid] in with [signIn], and waits as the object comment says. */
    suspend fun signIn(auth: FirebaseAuth, uid: String, signIn: (FirebaseAuth) -> Task<AuthResult>) {
        auth.signOut()
        val heard = CompletableDeferred<Unit>()
        // Auth also calls a new listener once when it is added (posted to the main thread), and the listener reads
        // `currentUser` when it runs: calls before [signIn] is asked are ignored, so only the sign-in's own call counts.
        val asked = AtomicBoolean(false)
        val listener = FirebaseAuth.IdTokenListener { if (asked.get() && it.currentUser?.uid == uid) heard.complete(Unit) }
        auth.addIdTokenListener(listener)
        try {
            step("Auth's first call to a new listener") { mainThreadPass() }
            asked.set(true)
            step("signing $uid in") { answered { signIn(auth) } }
            step("Auth telling its listeners that $uid signed in") { heard.await() }
        } finally {
            auth.removeIdTokenListener(listener)
        }
        // [Likely] Auth tells all its token listeners, Firestore's among them, in one pass on the main thread: let it finish.
        step("the main thread finishing Auth's pass") { mainThreadPass() }
    }
}
