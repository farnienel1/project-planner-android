package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.rulebook.constant
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.valueOrNull

/**
 * RULEBOOK §1 against the real packed script. Mirrored from iOS `Rulebook190WriteDisciplineTests`
 * `testEveryListenCollectionHasAnIOSListener`.
 */
@RunWith(AndroidJUnit4::class)
class LiveListenerCoverageTest {
    private val engine = TestEngine.engine

    @Test fun everyCollectionAScreenMustListenToHasAListener() = runTest {
        val rows = engine.constant("LIVE_COLLECTIONS").valueOrNull()!!.jsonArray.map { it.jsonObject }
        assertTrue("the pack lists its collections", rows.size > 40)
        val listen = rows.filter { it.getValue("listen").jsonPrimitive.boolean }.mapNotNull { it.text("id") }.toSet()
        val covered = LiveListenerCoverage.listeners.keys + LiveListenerCoverage.notShown.keys
        assertEquals("no listener on Android", emptySet<String>(), listen - covered)
        assertEquals("not a collection to listen to", emptySet<String>(), covered - listen)
        assertEquals("shown and not shown", emptySet<String>(), LiveListenerCoverage.listeners.keys.intersect(LiveListenerCoverage.notShown.keys))
    }

    @Test fun theRulebookSaysWhichScreensMustListen() = runTest {
        suspend fun mustListen(id: String) = engine.call("screenMustListen", JsonArray(listOf(JsonPrimitive(id)))).valueOrNull()?.jsonPrimitive?.boolean
        LiveListenerCoverage.listeners.keys.forEach { assertEquals(it, true, mustListen(it)) }
        assertEquals("read by id on open", false, mustListen("payProfiles"))
        assertEquals("a collection the list does not name", true, mustListen("somethingNew"))
    }
}
