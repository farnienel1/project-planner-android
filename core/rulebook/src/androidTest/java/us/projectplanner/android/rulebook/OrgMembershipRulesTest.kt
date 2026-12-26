package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The toggles of somebody of another company, on their membership of this one (RULEBOOK §14, 1.195.0), by the real packed rulebook. */
@RunWith(AndroidJUnit4::class)
class OrgMembershipRulesTest {
    private val engine get() = TestEngine.engine
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject
    private val on = JsonPrimitive(true)
    private val off = JsonPrimitive(false)

    private suspend fun write(stored: JsonObject?, changed: Map<String, JsonElement>, shown: Map<String, JsonElement> = changed): OrgMembershipWrite? =
        engine.membershipTogglesWrite("org1", stored, changed, shown, level = "operative", active = true)!!.value

    @Test fun onlyTheChangedToggleIsWritten() = runTest {
        val stored = json("""{"role":"operative","permissions":{"operativeMode":true,"materials":false}}""")
        val change = write(stored, mapOf("materials" to on), mapOf("materials" to on, "siteAudit" to off))!!
        assertEquals(OrgMembershipWrite(create = false, fields = JsonObject(mapOf("permissions.materials" to on)), remove = emptyList(), serverTimeFields = listOf("updatedAt")), change)
        assertEquals("as it is already", null, write(stored, mapOf("materials" to off)))
    }

    /** One whose role alone says what they may do: with one toggle written its level's own would be gone, so every one goes with it. */
    @Test fun oneWithNoToggleGetsEveryOneAsShown() = runTest {
        val shown = mapOf("operativeMode" to on, "materials" to on, "siteAudit" to off)
        val change = write(json("""{"role":"operative"}"""), mapOf("materials" to on), shown)!!
        assertEquals(shown.mapKeys { "permissions.${it.key}" }, change.fields.toMap())
        // A role that names no level holds nothing of its own to lose.
        assertEquals(setOf("permissions.materials"), write(json("""{"role":"member"}"""), mapOf("materials" to on), shown)!!.fields.keys)
    }

    /** An old one with its toggles beside the map: they are moved in as they are. */
    @Test fun aToggleBesideTheMapIsMoved() = runTest {
        val change = write(json("""{"role":"operative","operativeMode":true,"siteAudit":true}"""), mapOf("materials" to on))!!
        assertEquals(setOf("permissions.materials", "permissions.operativeMode", "permissions.siteAudit"), change.fields.keys)
        assertEquals(setOf("operativeMode", "siteAudit"), change.remove.toSet())
    }

    @Test fun oneThatIsNotThereIsMadeWhole() = runTest {
        val made = write(null, mapOf("materials" to on), mapOf("operativeMode" to on, "materials" to on))!!
        assertTrue(made.create)
        assertEquals(listOf(JsonPrimitive("operative"), JsonPrimitive("active"), on, off), listOf("role", "status", "accountActive", "isSuperAdmin").map { made.fields[it] })
        assertEquals(engine.constant("ORG_MEMBERSHIP_PERMISSION_KEYS").valueOrNull().toString().count { it == ',' } + 1, made.fields.getValue("permissions").jsonObject.size)
        assertEquals(setOf("invitedAt", "acceptedAt", "updatedAt"), made.serverTimeFields.toSet())
    }
}
