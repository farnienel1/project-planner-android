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

    @Test fun anotherSignInAddress() = runTest {
        suspend fun said(error: Exception) = AuthRepository.newEmailMessage(engine, error)
        assertEquals(AuthRepository.NEW_EMAIL_SIGN_IN_AGAIN, said(auth("ERROR_REQUIRES_RECENT_LOGIN")))
        assertEquals(AuthRepository.SESSION_EXPIRED, said(auth("ERROR_USER_TOKEN_EXPIRED")))
        assertEquals("the rulebook has no reason for it", AuthRepository.NEW_EMAIL_FAILED, said(auth("ERROR_EMAIL_ALREADY_IN_USE")))
        assertEquals("Couldn't change your sign-in email. This login is switched off.", said(auth("ERROR_USER_DISABLED")))
    }
}
