package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The wrappers of FailureReasonRules.kt against the real packed rulebook: the contract's samples, and Android's spellings. */
@RunWith(AndroidJUnit4::class)
class FailureReasonRulesTest {
    private val engine get() = TestEngine.engine

    private fun ruleCalls(function: String): List<JsonObject> =
        TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray
            .map { it.jsonObject }
            .filter { it.getValue("function").jsonPrimitive.content == function }
            .also { assertTrue("$function has samples", it.size >= 5) }

    private val JsonElement.words: String? get() = jsonPrimitive.contentOrNull

    @Test fun theReasonsAreTheContracts() = runTest {
        for (c in ruleCalls("serverErrorReason")) {
            assertEquals(c.getValue("name").words, Answered(c.getValue("expected").words), engine.serverErrorReason(c.getValue("input").words))
        }
    }

    @Test fun theSentencesAreTheContracts() = runTest {
        for (c in ruleCalls("failureMessage")) {
            val (sentence, reason) = c.getValue("args").jsonArray
            assertEquals(c.getValue("name").words, c.getValue("expected").words, engine.failureMessage(sentence.words!!, reason.words))
        }
    }

    /** The codes as `firebaseErrorCode` (core/data) gives them; "no reason" is an answer, not the lack of one. */
    @Test fun androidsCodes() = runTest {
        val reasons = mapOf(
            "permission-denied" to "The server refused it.",
            "storage/unauthorized" to "The server refused it.",
            "unavailable" to "Check your connection and try again.",
            "deadline-exceeded" to "Check your connection and try again.",
            "storage/retry-limit-exceeded" to "Check your connection and try again.",
            "network-request-failed" to "Check your connection and try again.",
            "storage/unauthenticated" to "Sign in again, then try once more.",
            "ERROR_WRONG_PASSWORD" to "The password is not right.",
            "ERROR_INVALID_CREDENTIAL" to "The password is not right.",
            "too-many-requests" to "Too many tries. Wait a few minutes, then try again.",
            "ERROR_USER_DISABLED" to "This login is switched off.",
            "failed-precondition" to null,
            "ERROR_EMAIL_ALREADY_IN_USE" to null,
            null to null,
        )
        for ((code, reason) in reasons) assertEquals("$code", Answered(reason), engine.serverErrorReason(code))
    }

    /** The sentences the app itself gives, with "try again" said once. */
    @Test fun theAppsOwnSentences() = runTest {
        assertEquals("Couldn't change your password. The password is not right.", engine.failureMessage("Couldn't change your password. Try again.", "The password is not right."))
        assertEquals("Couldn't send the reset link. Check your connection and try again.", engine.failureMessage("Couldn't send the reset link. Try again.", "Check your connection and try again."))
        assertEquals("Sign in failed. Too many tries. Wait a few minutes, then try again.", engine.failureMessage("Sign in failed.", "Too many tries. Wait a few minutes, then try again."))
        assertEquals("Couldn't change your sign-in email. Try again.", engine.failureMessage("Couldn't change your sign-in email. Try again.", null))
    }
}
