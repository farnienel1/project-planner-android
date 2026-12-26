package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The rulebook half of iOS `ReleaseReadinessTests` (parity A82): the forced update (§18 `appUpdateRequired`,
 * `PLATFORM_CONFIG_APP_PATH`) and the lapsed subscription (§19 `subscriptionAccess`, `SUBSCRIPTION_LAPSED_MESSAGE`).
 *
 * Since rulebook 1.129.0 (web P1) `platformConfig/app` takes `minimumAndroidBuild` (an Android versionCode), compared
 * exactly as iOS compares `minimumIosBuild`: an older build is blocked, an equal or newer one is not, and anything
 * missing or unreadable never blocks. iOS `ReleaseReadinessTests.testAnOlderBuildIsBlockedAndAnythingUnknownNeverBlocks`.
 */
@RunWith(AndroidJUnit4::class)
class ReleaseReadinessRulesTest {
    private val engine get() = TestEngine.engine

    private fun obj(vararg pairs: Pair<String, Any>) = JsonObject(pairs.associate { (k, v) ->
        k to when (v) {
            is Boolean -> JsonPrimitive(v)
            is Number -> JsonPrimitive(v)
            is JsonObject -> v
            else -> JsonPrimitive(v as String)
        }
    })

    /** The configs iOS's case table uses, plus a missing document and the web minimum. */
    private val configs: List<Pair<String, JsonObject?>> = listOf(
        "a missing document" to null,
        "an empty document" to obj(),
        "the iOS minimum set high" to obj("minimumIosBuild" to 999_999),
        "the iOS minimum as a string number" to obj("minimumIosBuild" to "999999"),
        "the iOS minimum not a number" to obj("minimumIosBuild" to "soon"),
        "the iOS minimum a bool" to obj("minimumIosBuild" to true),
        "the web minimum" to obj("minimumWebVersion" to "99.0.0"),
        "an unreadable Android minimum" to obj("minimumAndroidBuild" to "soon"),
        "a bool Android minimum" to obj("minimumAndroidBuild" to true),
    )

    /** iOS `testAnOlderBuildIsBlockedAndAnythingUnknownNeverBlocks`: the configs that never block an Android build. */
    @Test fun anUnknownOrOtherPlatformMinimumNeverBlocksAndroid() = runTest {
        for ((name, config) in configs) {
            for (build in listOf(1, 119, 120, 121, Int.MAX_VALUE)) {
                assertFalse("$name, build $build", engine.appUpdateRequired(build, config))
            }
        }
    }

    /** 1.185.0 `APP_UPDATE_REQUIRED_TITLE` / `APP_UPDATE_REQUIRED_MESSAGE` (P148). */
    @Test fun theUpdateScreensWordsAreTheRulebooks() = runTest {
        assertEquals(
            AppUpdateWords("Update required", "This version of Project Planner is no longer supported. Update the app to keep using it."),
            engine.appUpdateRequiredWords(),
        )
    }

    /** 1.185.0 `APP_CHECK_HEADER` on `APP_CHECK_PHONE_ROUTES` (P149). */
    @Test fun theAppCheckHeaderIsForThePhonesOwnRequests() = runTest {
        assertEquals("X-Firebase-AppCheck", engine.appCheckPhoneHeader("sendEmail"))
        assertEquals("X-Firebase-AppCheck", engine.appCheckPhoneHeader("/api/account/delete"))
        assertEquals(null, engine.appCheckPhoneHeader("/api/account"))
    }

    /**
     * The wrapper answers false when the engine has no answer too, so the false above could hide a broken call.
     * Here the rulebook itself answers false (a value, not "no answer") for Android, with the same input the wrapper
     * builds; and the same function blocks an older iPhone build, so the call itself works.
     */
    @Test fun theFalseIsTheRulebooksOwnAnswer() = runTest {
        fun running(platform: String, build: Int) =
            JsonObject(mapOf("platform" to JsonPrimitive(platform), "runningBuild" to JsonPrimitive(build)))
        val config = obj("minimumIosBuild" to 120)
        assertEquals(
            RuleAnswer.Value(JsonPrimitive(false)),
            engine.call("appUpdateRequired", JsonArray(listOf(running("android", 1), config))),
        )
        assertEquals(
            RuleAnswer.Value(JsonPrimitive(false)),
            engine.call("appUpdateRequired", JsonArray(listOf(running("android", 1), JsonNull))),
        )
        assertEquals(
            RuleAnswer.Value(JsonPrimitive(true)),
            engine.call("appUpdateRequired", JsonArray(listOf(running("ios", 119), config))),
        )
    }

    /**
     * iOS `testAnOlderBuildIsBlockedAndAnythingUnknownNeverBlocks`, the blocking half (rulebook 1.129.0, P1): a build
     * below `minimumAndroidBuild` is blocked, the same build or a newer one is not, a string number counts as the
     * number, and the iOS minimum never blocks Android.
     */
    @Test fun anOlderAndroidBuildIsBlocked() = runTest {
        for (minimum in listOf<Any>(120, "120")) {
            val config = obj("minimumAndroidBuild" to minimum)
            assertTrue("build 1, minimum $minimum", engine.appUpdateRequired(1, config))
            assertTrue("build 119, minimum $minimum", engine.appUpdateRequired(119, config))
            assertFalse("build 120, minimum $minimum", engine.appUpdateRequired(120, config))
            assertFalse("build 121, minimum $minimum", engine.appUpdateRequired(121, config))
        }
        assertFalse(
            "the iOS minimum is not Android's",
            engine.appUpdateRequired(1, obj("minimumIosBuild" to 120, "minimumAndroidBuild" to 1)),
        )
        assertTrue(
            "Android's minimum is read beside the iOS one",
            engine.appUpdateRequired(119, obj("minimumIosBuild" to 1, "minimumAndroidBuild" to 120)),
        )
    }

    /** iOS `ForcedUpdateGate.documentPath`. */
    @Test fun theForcedUpdateDocumentIsPlatformConfigApp() = runTest {
        assertEquals("platformConfig/app", engine.platformConfigAppPath())
    }

    /** iOS `testNoPriceRenewalOrWebLinkIsShown`: the lapsed words are the rulebook's, with no price or link. */
    @Test fun theLapsedMessageHasNoPriceOrWebLink() = runTest {
        val message = answered(engine.subscriptionLapsedMessage())
        for (banned in listOf("http", "web")) {
            assertFalse("\"$banned\" in: $message", message.lowercase().contains(banned))
        }
        assertFalse("£ in: $message", message.contains("£"))
    }

    /**
     * `subscriptionAccess` (§19): a lapsed organisation closes for staff and for admins alike; Android shows both the
     * same `SUBSCRIPTION_LAPSED_MESSAGE` and never the web-only admin billing note (iOS `SubscriptionLapsedCopy.detail`
     * is nil for everyone). The platform owner and a live or missing subscription stay open.
     */
    @Test fun aLapsedSubscriptionClosesForStaffAndAdmins() = runTest {
        val now = 1_765_000_000_000L
        val lapsed = obj("status" to "canceled")
        assertEquals("blocked", engine.subscriptionAccess(lapsed, viewerIsAdmin = false, viewerIsPlatformOwner = false, nowMs = now))
        assertEquals("adminBillingOnly", engine.subscriptionAccess(lapsed, viewerIsAdmin = true, viewerIsPlatformOwner = false, nowMs = now))
        assertEquals("open", engine.subscriptionAccess(lapsed, viewerIsAdmin = false, viewerIsPlatformOwner = true, nowMs = now))
        assertEquals("open", engine.subscriptionAccess(obj("status" to "active"), viewerIsAdmin = false, viewerIsPlatformOwner = false, nowMs = now))
        assertEquals("open", engine.subscriptionAccess(null, viewerIsAdmin = false, viewerIsPlatformOwner = false, nowMs = now))
    }

    private fun <T : Any> answered(value: T?): T {
        assertNotNull("the rulebook gave no answer", value)
        return value!!
    }
}
