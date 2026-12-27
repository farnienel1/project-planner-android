package us.projectplanner.android.data

import com.google.firebase.FirebaseNetworkException
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code
import com.google.firebase.storage.StorageException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.cannedReasons
import java.io.IOException
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeoutException
import kotlin.time.Duration.Companion.seconds

/** RULEBOOK §36 "Why something failed, in plain words": which code an exception carries, and what is said of it. Never Firebase's own words. */
class PlainReasonsTest {
    private val engine = CannedEngine(cannedReasons)
    private val silent = CannedEngine(emptyMap())

    private fun firestore(code: Code) = FirebaseFirestoreException("PERMISSION_DENIED: Missing or insufficient permissions.", code)

    private fun auth(code: String) = FirebaseAuthException(code, "The supplied auth credential is incorrect, malformed or has expired. [ $code ]")

    @Test fun theCodeOfEachFirebaseException() {
        val codes = listOf(
            firestore(Code.PERMISSION_DENIED) to "permission-denied",
            firestore(Code.DEADLINE_EXCEEDED) to "deadline-exceeded",
            StorageException.fromExceptionAndHttpCode(null, 403) to "storage/unauthorized",
            StorageException.fromExceptionAndHttpCode(null, 401) to "storage/unauthenticated",
            FileLinkUnreachable(StorageException.fromExceptionAndHttpCode(IOException("reset"), 0)) to "storage/retry-limit-exceeded",
            StorageException.fromExceptionAndHttpCode(null, 404) to null,
            auth("ERROR_WRONG_PASSWORD") to "ERROR_WRONG_PASSWORD",
            FirebaseNetworkException("A network error (such as timeout) has occurred.") to "network-request-failed",
            FirebaseTooManyRequestsException("We have blocked all requests from this device.") to "too-many-requests",
            ExecutionException(firestore(Code.UNAVAILABLE)) to "unavailable",
            TimeoutException("took longer than 8s") to "deadline-exceeded",
            IOException("No space left on device") to null,
            null to null,
        )
        for ((error, code) in codes) assertEquals("$error", code, firebaseErrorCode(error))
    }

    @Test fun storagesNumbers() {
        assertEquals("storage/unauthorized", storageErrorCode(StorageException.ERROR_NOT_AUTHORIZED, IOException("closed")))
        assertEquals("storage/retry-limit-exceeded", storageErrorCode(StorageException.ERROR_RETRY_LIMIT_EXCEEDED))
        assertNull(storageErrorCode(StorageException.ERROR_UNKNOWN))
        assertNull("the file is gone, whatever ended the call", storageErrorCode(StorageException.ERROR_OBJECT_NOT_FOUND, IOException("closed")))
    }

    @Test fun aReadThatFailedSaysWhyInPlainWords() = runTest {
        assertEquals(ServerRead.Failed("permission-denied", "The server refused it."), readInTime(engine, 5.seconds) { throw firestore(Code.PERMISSION_DENIED) })
        assertEquals(ServerRead.Failed("internal", "Please try again."), readInTime(engine, 5.seconds) { throw firestore(Code.INTERNAL) })
        assertEquals(ServerRead.Failed(null, "Please try again."), readInTime(engine, 5.seconds) { throw IllegalStateException("null cannot be cast") })
        assertEquals("no rulebook answer", ServerRead.Failed("unavailable", "Please try again."), readInTime(silent, 5.seconds) { throw firestore(Code.UNAVAILABLE) })
    }

    @Test fun signInAndPasswordSayTheReasonAfterTheirOwnSentence() = runTest {
        suspend fun said(error: Exception, fallback: String) = AuthRepository.presentedMessage(engine, error, fallback)
        assertEquals("Sign in failed. The password is not right.", said(auth("ERROR_WRONG_PASSWORD"), AuthRepository.SIGN_IN_FAILED))
        assertEquals("Sign in failed. Too many tries. Wait a few minutes, then try again.", said(FirebaseTooManyRequestsException("We have blocked all requests."), AuthRepository.SIGN_IN_FAILED))
        assertEquals("as iOS", AuthRepository.ACCOUNT_DOES_NOT_EXIST, said(auth("ERROR_INVALID_CREDENTIAL"), AuthRepository.SIGN_IN_FAILED))
        assertEquals("Couldn't change your password. The password is not right.", said(auth("ERROR_INVALID_CREDENTIAL"), AuthRepository.CHANGE_PASSWORD_FAILED))
        assertEquals("Couldn't send the reset link. Too many tries. Wait a few minutes, then try again.", said(FirebaseTooManyRequestsException("Blocked."), AuthRepository.RESET_FAILED))
        for (fallback in listOf(AuthRepository.SIGN_IN_FAILED, AuthRepository.CHANGE_PASSWORD_FAILED, AuthRepository.RESET_FAILED)) {
            assertEquals("no reason", fallback, said(auth("ERROR_INVALID_EMAIL"), fallback))
            assertEquals("no rulebook answer", fallback, AuthRepository.presentedMessage(silent, auth("ERROR_WRONG_PASSWORD"), fallback))
        }
    }

    /** Too weak a password, or an address that is none, fails each time: never "Try again". */
    @Test fun whatFailsEachTimeIsNotToBeTriedAgain() = runTest {
        assertEquals("Couldn't change your password.", AuthRepository.presentedMessage(engine, auth("ERROR_WEAK_PASSWORD"), AuthRepository.CHANGE_PASSWORD_FAILED))
        assertEquals("Couldn't send the reset link.", AuthRepository.presentedMessage(engine, auth("ERROR_INVALID_EMAIL"), AuthRepository.RESET_FAILED))
    }

    /** The phone's log: which error and its code. Its own words can name an address or a document. */
    @Test fun theLogHasTheClassAndTheCodeAlone() {
        assertEquals("sign-in refused: FirebaseAuthException ERROR_WRONG_PASSWORD", refusedLine("sign-in", auth("ERROR_WRONG_PASSWORD")))
        assertEquals("write refused: FirebaseFirestoreException permission-denied", refusedLine("write", firestore(Code.PERMISSION_DENIED)))
        assertEquals("write refused: IllegalStateException no code", refusedLine("write", IllegalStateException("users/pat@x.test")))
    }

    @Test fun anotherSignInAddress() = runTest {
        suspend fun said(error: Exception) = AuthRepository.newEmailMessage(engine, error)
        assertEquals(AuthRepository.NEW_EMAIL_SIGN_IN_AGAIN, said(auth("ERROR_REQUIRES_RECENT_LOGIN")))
        assertEquals(AuthRepository.SESSION_EXPIRED, said(auth("ERROR_USER_TOKEN_EXPIRED")))
        for (code in listOf("ERROR_EMAIL_ALREADY_IN_USE", "ERROR_INVALID_EMAIL")) assertEquals("the rulebook has no reason for it, and trying again fails too", "Couldn't change your sign-in email.", said(auth(code)))
        assertEquals("Couldn't change your sign-in email. This login is switched off.", said(auth("ERROR_USER_DISABLED")))
    }
}
