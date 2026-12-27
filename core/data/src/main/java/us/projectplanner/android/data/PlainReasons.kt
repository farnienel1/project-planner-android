package us.projectplanner.android.data

import com.google.firebase.FirebaseNetworkException
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.storage.StorageException
import us.projectplanner.android.data.write.FailedWrite
import us.projectplanner.android.data.write.ServerReason
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.failureMessage
import us.projectplanner.android.rulebook.serverErrorReason
import java.io.IOException
import java.util.concurrent.TimeoutException

/*
 * What a person reads when Firebase fails a read, a save, an upload or a sign-in step (RULEBOOK §36, web
 * `lib/errors/plainError.ts`): the app's own sentence and the rulebook's reason, never Firebase's words. The one place that
 * tells which code an exception carries; what a code means is only ever the rulebook's (`serverErrorReason`).
 */

/**
 * The code [error] carries, or the first of its causes that carries one, for `serverErrorReason`; null when none does. The app
 * has no callable Cloud Functions, so `FirebaseFunctionsException` is not among them.
 */
fun firebaseErrorCode(error: Throwable?): String? = generateSequence(error) { it.cause }.take(CAUSES).firstNotNullOfOrNull(::codeOf)

private fun codeOf(error: Throwable): String? = when (error) {
    is FirebaseFirestoreException -> firestoreErrorCode(error)
    is StorageException -> storageErrorCode(error.errorCode, error.cause)
    is FirebaseAuthException -> error.errorCode
    is FirebaseNetworkException -> "network-request-failed"
    is FirebaseTooManyRequestsException -> "too-many-requests"
    // A read this app stopped waiting for ([FirestoreDocumentReader], [FirestoreCatalogueReads]).
    is TimeoutException -> "deadline-exceeded"
    else -> null
}

/** `NOT_FOUND` → `not-found`, the code text web and the rulebook use. */
fun firestoreErrorCode(error: FirebaseFirestoreException): String = error.code.name.lowercase().replace('_', '-')

/** Web's name for Storage's number. An [IOException] behind a number that says nothing is a dropped connection ([StorageFileLinks]). */
internal fun storageErrorCode(code: Int, cause: Throwable? = null): String? = when (code) {
    StorageException.ERROR_NOT_AUTHORIZED -> "storage/unauthorized"
    StorageException.ERROR_NOT_AUTHENTICATED -> "storage/unauthenticated"
    StorageException.ERROR_RETRY_LIMIT_EXCEEDED -> "storage/retry-limit-exceeded"
    StorageException.ERROR_UNKNOWN -> if (cause is IOException) "storage/retry-limit-exceeded" else null
    else -> null
}

/** Why [error] came, in the rulebook's words; null when a person can do nothing with it, or the engine had no answer. */
suspend fun RulebookEngine.failureReason(error: Throwable?): String? = serverErrorReason(firebaseErrorCode(error))?.value

/** [failureReason] where words are always said: without a reason, "Please try again.". */
internal suspend fun RulebookEngine.failureReasonOrRetry(error: Throwable?): String = failureReason(error) ?: PLEASE_TRY_AGAIN

/** The screen's own [sentence] with [reason] after it, put together by the rulebook; [sentence] alone without a reason or an answer. */
internal suspend fun RulebookEngine.failureSentence(sentence: String, reason: String?): String =
    if (reason == null) sentence else failureMessage(sentence, reason) ?: sentence

/**
 * What a page says of a save that failed: its own [sentence] ([NotSaved]) with the server's reason after it, or alone without
 * one. A message that is a whole sentence already (the rulebook's, a body's `fail`) stays as it is.
 */
internal suspend fun RulebookEngine.failureWords(sentence: String, failed: FailedWrite): String =
    failed.server?.let { failureSentence(sentence, it.text) } ?: failed.message

/** The same of a wholesaler not saved, on a page with no title that says so. */
suspend fun RulebookEngine.failureWords(sentence: String, failed: WholesalerSave.Failed): String =
    failed.server?.let { failureSentence(sentence, it.text) } ?: failed.message

/** A write that threw before it was sent, as the writer gives a refused one. */
internal suspend fun RulebookEngine.writeThrew(error: Exception): WriteResult.Failed {
    val reason = failureReason(error)
    return WriteResult.Failed(reason ?: PLEASE_TRY_AGAIN).also { it.server = ServerReason(reason) }
}

/** What the phone's log keeps of a failure: its class and [code]. Never its own words, which can name an address or a document. */
internal fun refusedLine(what: String, error: Throwable, code: String? = firebaseErrorCode(error)): String =
    "$what refused: ${error.javaClass.simpleName} ${code ?: "no code"}"

internal const val PLEASE_TRY_AGAIN = "Please try again."

/** How far down the causes of an exception are looked through. */
private const val CAUSES = 5
