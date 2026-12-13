package us.projectplanner.android.data

import android.os.Handler
import android.os.Looper
import com.google.firebase.auth.AuthResult
import com.google.firebase.auth.FirebaseAuth
import com.google.android.gms.tasks.Task
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import kotlin.coroutines.resume

/**
 * Signing a different user into a Firebase app the test keeps using (known issue #131), for the emulator rules tests.
 *
 * Firestore files a write under the user it has when the write is queued, and settles it only while that user is still
 * signed in (Firestore SDK `SyncEngine.addUserCallback` / `notifyUser`). Firebase Auth tells Firestore of a new user a
 * moment after the sign-in's task completes (its token listeners run on the main thread). A write made in that moment
 * is queued under the previous user, and once Firestore switches it never completes: `set(...).await()` waits until the
 * runner's 5-minute limit (`DataParityEmulatorTest` in #168, `SubcontractorDocumentsEmulatorTest` on #171).
 *
 * [signIn] returns only once Auth has told its token listeners of the new user and that main-thread pass has finished,
 * so Firestore has queued the switch ahead of any write the test makes next. Each step has its own time limit, which
 * names the step. A class that signs in once per app before using Firestore (`WriterRulesRig`, `DataParityEmulatorTest`)
 * does not need this.
 */
internal object EmulatorSignIn {
    const val STEP_MS = 30_000L

    /** [block] within [limitMs]; past it the test fails naming [what], rather than waiting for the runner's limit. */
    suspend fun <T> step(what: String, limitMs: Long = STEP_MS, block: suspend () -> T): T = try {
        withTimeout(limitMs) { block() }
    } catch (e: TimeoutCancellationException) {
        throw AssertionError("Stuck for $limitMs ms: $what", e)
    }

    /** Signs the current user out, then [uid] in with [signIn], and waits as the object comment says. */
    suspend fun signIn(auth: FirebaseAuth, uid: String, signIn: (FirebaseAuth) -> Task<AuthResult>) {
        auth.signOut()
        val heard = CompletableDeferred<Unit>()
        val listener = FirebaseAuth.IdTokenListener { if (it.currentUser?.uid == uid) heard.complete(Unit) }
        auth.addIdTokenListener(listener)
        try {
            step("signing $uid in") { signIn(auth).await() }
            step("Auth telling its listeners that $uid signed in") { heard.await() }
        } finally {
            auth.removeIdTokenListener(listener)
        }
        // Auth tells all its token listeners, Firestore's among them, in one pass on the main thread: let it finish.
        step("the main thread finishing Auth's pass") {
            suspendCancellableCoroutine { done -> Handler(Looper.getMainLooper()).post { done.resume(Unit) } }
        }
    }
}
