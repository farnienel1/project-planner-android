package us.projectplanner.android.data.write

import kotlinx.coroutines.CompletableDeferred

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
    /** Waits for the server's late answer and returns the save's final outcome (files are already dealt with). */
    suspend fun outcome(): T = answer()

    companion object {
        /**
         * When the amber note turns red, counted from Save (owner decision 17 Nov: "turned red … after about 90 s").
         * A web decision, not in the rulebook yet: proposed for `lib/canonical` with [FirestoreWriter.SERVER_ANSWER_LIMIT_MILLIS].
         */
        const val NOT_CONFIRMED_AFTER_MILLIS = 90_000L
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
