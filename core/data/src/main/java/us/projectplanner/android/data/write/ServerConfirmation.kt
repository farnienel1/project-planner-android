package us.projectplanner.android.data.write

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.rulebook.NewRecordOutcome
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.newRecordSaveOutcome

/**
 * A save the server did not answer within [FirestoreWriter.SERVER_ANSWER_LIMIT_MILLIS] (known issue #128). Firestore
 * holds the write on this phone and sends it when it can; the page stays open with the amber "saved on this phone,
 * waiting for the server" note, red after [NOT_CONFIRMED_AFTER_MILLIS], and [outcome] gives the save's final answer once
 * the server sends it: its saved result, or its refusal (Save comes back). Owner decisions 17 Nov "A save never sticks on
 * Saving…" and 23 Nov (issue 16); iOS `OperativeQualificationsEditorView` (`BoundedWait.TimedOut` shown as saved and
 * waiting, `waitingForServerMessage`).
 *
 * [outcome] may never return: Firestore answers a write only while the user it was queued under is signed in, so after
 * an account switch the note stays red until the page is closed.
 */
class ServerConfirmation<out T>(private val answer: suspend () -> T) {
    private val lock = Mutex()
    private var known: Result<@UnsafeVariance T>? = null

    /**
     * Waits for the server's late answer and returns the save's final outcome (files are already dealt with). The
     * answer is worked out once and kept: a second call returns the same outcome without running it again.
     */
    suspend fun outcome(): T = lock.withLock {
        known?.let { return@withLock it.getOrThrow() }
        answer().also { known = Result.success(it) }
    }

    companion object {
        /**
         * When the amber note turns red, counted from when the write was sent (owner decision 17 Nov: "turned red … after
         * about 90 s"): the [FirestoreWriter.SERVER_ANSWER_LIMIT_MILLIS] wait, then the rest.
         * A web decision, not in the rulebook yet: proposed for `lib/canonical` with [FirestoreWriter.SERVER_ANSWER_LIMIT_MILLIS].
         */
        const val NOT_CONFIRMED_AFTER_MILLIS = 90_000L

        /**
         * Runs [answer] at once in [scope] (an app-wide scope), so what it does with files happens even when the page
         * that saved is closed or cleared before the server answers; [outcome] then waits for its result.
         */
        fun <T> following(scope: CoroutineScope, answer: suspend () -> T): ServerConfirmation<T> {
            val running = scope.async { answer() }
            return ServerConfirmation { running.await() }
        }
    }
}

/** The late outcome of one write, fed by [FirestoreWriter]'s `onSettledAfterTimeout` ([onSettled]). */
class LateServerAnswer {
    private val done = CompletableDeferred<Throwable?>()

    /** Pass as `onSettledAfterTimeout`: null when the server confirmed, else its refusal. */
    val onSettled: (Throwable?) -> Unit = { done.complete(it) }

    /** Waits until the server answers the held write. */
    suspend fun await(): Throwable? = done.await()
}

/**
 * Whether a held batch is on the server, as told by its new document of [fields] at [path] (its writes are applied together or
 * not at all). [error] null: confirmed. Refused, it is looked for ([by]): Firestore sends a write again when its answer was lost,
 * and the second one can be refused although the first was stored (RULEBOOK §1, `newRecordSaveOutcome`). Null: nobody can say (it
 * could not be looked for, or the rulebook gave no answer), which is never told as a refusal.
 */
suspend fun FirestoreWriter.storedAfterAll(engine: RulebookEngine, error: Throwable?, path: String, fields: JsonObject, by: LookBy? = null): Boolean? {
    if (error == null) return true
    return when (engine.newRecordSaveOutcome(fields, serverCopy(path, by))) {
        NewRecordOutcome.SAVED, NewRecordOutcome.OTHER_SAVED -> true
        NewRecordOutcome.NOT_SAVED -> false
        NewRecordOutcome.UNKNOWN, null -> null
    }
}

/**
 * The app-wide scope that follows a held save after its page has gone (known issue #128): a late answer's file
 * clean-up runs here. A surprise exception in one clean-up is handed to [onError] (the app logs it) and ends only that
 * clean-up; without the handler it would reach the thread's uncaught-exception handler and end the app.
 */
fun afterwardsScope(onError: (Throwable) -> Unit = {}): CoroutineScope =
    CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, error -> onError(error) })
