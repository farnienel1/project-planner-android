package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The offline queue's retry timer waits (rulebook 1.147.0, P150; RULEBOOK §2) against the real packed rulebook:
 * `offlineRetryDelaySeconds(pass)` and `OFFLINE_RETRY_DELAYS_SECONDS`. Expected values are node's answers.
 */
@RunWith(AndroidJUnit4::class)
class OfflineRetryRulesTest {
    private val engine get() = TestEngine.engine

    @Test fun oneTwoFiveThenTenMinutesForEveryLaterPass() = runTest {
        assertEquals(listOf(60.0, 120.0, 300.0, 600.0, 600.0, 600.0, 600.0), (0..6).map { engine.offlineRetryDelaySeconds(it) })
        assertEquals("a pass before the first is the first", 60.0, engine.offlineRetryDelaySeconds(-1))
    }

    @Test fun theWaitsAreTheRulebooksList() = runTest {
        val list = (engine.constant("OFFLINE_RETRY_DELAYS_SECONDS").valueOrNull() as JsonArray).map { it.jsonPrimitive.double }
        assertEquals(listOf(60.0, 120.0, 300.0, 600.0), list)
        assertEquals(list, list.indices.map { engine.offlineRetryDelaySeconds(it) })
    }
}
