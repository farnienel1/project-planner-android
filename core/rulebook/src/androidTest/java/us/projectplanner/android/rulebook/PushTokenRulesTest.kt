package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * This device's push token (PushTokenRules.kt, RULEBOOK §13 and P41, rulebook 1.124.0) from the real rulebook. The
 * cases copy iOS `LaunchStartupPolicyTests` / `PushTokenDeviceMemoryTests` / `Rulebook1170Tests`.
 */
@RunWith(AndroidJUnit4::class)
class PushTokenRulesTest {
    private val engine get() = TestEngine.engine

    private fun list(vararg tokens: String) = JsonArray(tokens.map(::JsonPrimitive))

    @Test fun thisDevicesTokenGoesFirstAndTheReplacedOneIsDropped() = runTest {
        assertEquals(listOf("new", "a", "b"), engine.nextStoredPushTokens(list("a", "old", "b", "a"), "new", listOf("old")))
    }

    @Test fun anUnchangedListComesBackTheSame() = runTest {
        assertEquals(listOf("t1", "t2"), engine.nextStoredPushTokens(list("t1", "t2"), "t1", emptyList()))
    }

    @Test fun theListKeepsAtMostTheLimit() = runTest {
        val limit = engine.pushTokenStoredLimit()
        assertEquals(8, limit)
        val stored = list(*Array(12) { "t$it" })
        val next = engine.nextStoredPushTokens(stored, "mine", emptyList())!!
        assertEquals(limit, next.size)
        assertEquals("mine", next.first())
        assertEquals((0 until 7).map { "t$it" }, next.drop(1))
    }

    @Test fun aBlankTokenIsNotStored() = runTest {
        assertEquals(listOf("a"), engine.nextStoredPushTokens(list("a"), "  ", emptyList()))
    }

    @Test fun aNewTokenReplacesTheOneThisDeviceWroteBefore() = runTest {
        assertEquals(listOf("old"), engine.pushTokensReplacedBy("new", "old"))
        assertEquals(emptyList<String>(), engine.pushTokensReplacedBy("same", "same"))
        assertEquals(emptyList<String>(), engine.pushTokensReplacedBy("new", null))
    }

    @Test fun signOutRemovesTheCurrentAndThePreviousToken() = runTest {
        assertEquals(listOf("now", "before"), engine.pushTokensToRemoveOnSignOut("now", "before"))
        assertEquals(listOf("now"), engine.pushTokensToRemoveOnSignOut(" now ", "now"))
        assertEquals(listOf("now"), engine.pushTokensToRemoveOnSignOut("now", null))
    }

    /** A push shown while the app is open: the type is one that is pushed, and its toggle is on. */
    @Test fun aPushIsAllowedByItsTypeAndTheToggle() = runTest {
        val on = engine.parseUserNotificationPreferences(null)!!
        assertEquals(true, engine.devicePushAllowed(on, "booked_onto_job"))
        val off = engine.parseUserNotificationPreferences(JsonObject(mapOf("bookedOntoJob" to JsonPrimitive(false))))!!
        assertEquals(false, engine.devicePushAllowed(off, "booked_onto_job"))
        assertEquals("the test notice has no toggle", true, engine.devicePushAllowed(off, engine.pushTestNoticeType()!!))
        assertEquals("a type kept on the phone is never pushed", false, engine.devicePushAllowed(on, "deadline_due"))
    }

    @Test fun aUuidShapedIdIsAPlaceholderAndAnAuthUidIsNot() = runTest {
        assertEquals(true, engine.isPushTokenPlaceholderUserId("3F2504E0-4F89-11D3-9A0C-0305E82C3301"))
        assertEquals(false, engine.isPushTokenPlaceholderUserId("aBcD1234efGH5678ijKL9012mnOP"))
    }

    @Test fun aStoredListOrALegacyStringReadsAsTokens() = runTest {
        assertEquals(listOf("a", "b"), engine.pushTokenList(list("a", " b ", "a", "")))
        assertEquals(listOf("legacy"), engine.pushTokenList(JsonPrimitive("legacy")))
        assertEquals(emptyList<String>(), engine.pushTokenList(JsonNull))
    }

    @Test fun signOutWaitsFiveSecondsForTheCleanUp() = runTest {
        assertEquals(5.0, engine.signOutCleanupSeconds())
    }

    @Test fun theTestNotificationGoesToTheSignedInUserOnly() = runTest {
        // RULEBOOK §13 "Push test": `push_test`, to the signed-in user only (iOS `pushTestRecipients(actor:)`).
        assertEquals("push_test", engine.pushTestNoticeType())
        assertEquals("Test notification", engine.pushTestNoticeTitle())
        assertEquals("If you can read this on your phone, notifications are working.", engine.pushTestNoticeMessage())
        assertEquals(listOf("U1"), engine.pushTestRecipients("U1"))
        assertEquals(listOf("U1"), engine.pushTestRecipients(" U1 "))
        assertEquals(emptyList<String>(), engine.pushTestRecipients(null))
        assertEquals(emptyList<String>(), engine.pushTestRecipients(""))
    }

    @Test fun theTestNotificationIsOnlineOnly() = runTest {
        // Not in OFFLINE_ACTIONS, so the rulebook answers online only (PushTestSender.OFFLINE_ACTION).
        assertEquals(OfflineAvailability.ONLINE_ONLY, engine.offlineAvailability("notifications.push_test"))
    }
}
