package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The Clients and Job types gates (ClientsJobTypesRules.kt, RULEBOOK §35, 1.141.0, Android P36) answer from the real
 * packed rulebook with the contract's own samples (`ruleCalls` "canOpenClients" / "canOpenJobTypes"). iOS still gates
 * with Swift (`MainMenuCatalog`: `!isOperativeMode()`, `hasAdminAccess()`).
 */
@RunWith(AndroidJUnit4::class)
class ClientsJobTypesRulesTest {
    private val engine get() = TestEngine.engine

    private fun samples(function: String): List<JsonObject> = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray
        .map { it.jsonObject }
        .filter { it["function"]?.jsonPrimitive?.content == function }

    @Test fun everyClientsSampleAnswersAsTheContract() = runTest {
        val all = samples("canOpenClients")
        assertTrue("the contract has samples", all.size >= 5)
        all.forEach { sample ->
            val name = sample.getValue("name").jsonPrimitive.content
            assertEquals(name, sample.getValue("expected").jsonPrimitive.content.toBooleanStrict(), engine.canOpenClients(sample["input"] as? JsonObject))
        }
    }

    @Test fun everyJobTypesSampleAnswersAsTheContract() = runTest {
        val all = samples("canOpenJobTypes")
        assertTrue("the contract has samples", all.size >= 5)
        all.forEach { sample ->
            val name = sample.getValue("name").jsonPrimitive.content
            assertEquals(name, sample.getValue("expected").jsonPrimitive.content.toBooleanStrict(), engine.canOpenJobTypes(sample["input"] as? JsonObject))
        }
    }

    private fun user(vararg fields: Pair<String, Any>) = JsonObject(fields.associate { (k, v) ->
        k to when (v) {
            is Boolean -> JsonPrimitive(v)
            is JsonObject -> v
            else -> JsonPrimitive(v.toString())
        }
    })

    @Test fun anOperativeIsLetIntoClientsOnlyWhileTheyAreNotKnownYet() = runTest {
        val operative = user("id" to "o1", "role" to "operative")
        assertEquals(false, engine.canOpenClients(operative))
        assertEquals(true, engine.canOpenClients(operative, profileLoading = true))
    }

    @Test fun jobTypesIsNeverOpenedBeforeThePersonIsKnown() = runTest {
        val admin = user("id" to "a1", "role" to "admin")
        assertEquals(true, engine.canOpenJobTypes(admin))
        assertEquals(false, engine.canOpenJobTypes(admin, profileLoading = true))
        assertEquals(false, engine.canOpenJobTypes(null, profileLoading = true))
    }

    @Test fun aManagerInOperativeModeHasNeitherPage() = runTest {
        val manager = user("id" to "m1", "role" to "manager", "permissions" to user("operativeMode" to true))
        assertEquals(false, engine.canOpenClients(manager))
        assertFalse(engine.canOpenJobTypes(manager)!!)
    }

    @Test fun aManagerWithAdminAccessHasBoth() = runTest {
        val manager = user("id" to "m2", "role" to "manager", "permissions" to user("adminAccess" to true))
        assertEquals(true, engine.canOpenClients(manager))
        assertEquals(true, engine.canOpenJobTypes(manager))
    }
}
