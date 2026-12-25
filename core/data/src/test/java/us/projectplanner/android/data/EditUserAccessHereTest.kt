package us.projectplanner.android.data

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.rulebook.EditUserAccess
import us.projectplanner.android.rulebook.EditUserSections

/**
 * Known issue #1350: a change to a person is offered only where the security rules take it ([editUserAccessHere]), from the
 * rulebook's `editUserAccess` and `operativesManagerWritesAccepted`. The real rules are asked on the emulator
 * (`PeopleFormRulesTest`, `HomeQuickActionRulesTest`, `PeopleDataTest`).
 */
class EditUserAccessHereTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject
    private val mia = json("""{"id":"m1","role":"manager","organizationId":"org2","homeOrganizationId":"org1"}""")
    private val ollie = json("""{"id":"o1","role":"operative","organizationId":"org2"}""")

    /** What the second rule was asked, in order. */
    private val asked = mutableListOf<JsonArray>()

    private fun rules(canEdit: Boolean, admin: Boolean, accepted: Boolean?): Map<String, (JsonArray) -> JsonElement> {
        val access = json("""{"canEdit":$canEdit,"targetIsSuperAdmin":false,"sections":{"lineManagers":$canEdit,"allowance":$canEdit,"sensitive":$admin,
            "permissions":$canEdit,"changeUserType":$admin,"activeAction":$canEdit,"adminMembershipWrite":$admin,"trade":$canEdit}}""")
        val rules = mapOf<String, (JsonArray) -> JsonElement>("editUserAccess" to { _ -> access })
        return if (accepted == null) rules else rules + mapOf<String, (JsonArray) -> JsonElement>(
            "operativesManagerWritesAccepted" to { args -> asked.add(args); JsonPrimitive(accepted) },
        )
    }

    private suspend fun access(canEdit: Boolean = true, admin: Boolean = false, accepted: Boolean?): EditUserAccess? =
        CannedEngine(rules(canEdit, admin, accepted)).editUserAccessHere(mia, ollie, "boss", "org2")

    @Test fun anOperativesManagerTheSecurityRulesRefuseChangesNothing() = runTest {
        assertEquals(EditUserAccess(canEdit = false, sections = EditUserSections.NONE, targetIsSuperAdmin = false), access(accepted = false))
        assertEquals(listOf(JsonArray(listOf(mia, json("""{"organizationId":"org2"}""")))), asked)
    }

    @Test fun oneTheyTakeKeepsWhatTheRulebookGave() = runTest {
        assertEquals(EditUserAccess(true, EditUserSections(true, true, false, true, false, true, false, trade = true), false), access(accepted = true))
        assertNull("no answer offers nothing", access(accepted = null))
    }

    /** An administrator writes as one, and whoever may edit nobody needs no second question. */
    @Test fun onlyAnOperativesManagerIsAskedAbout() = runTest {
        assertEquals(true, access(admin = true, accepted = false)?.canEdit)
        assertEquals(false, access(canEdit = false, accepted = true)?.canEdit)
        assertEquals(emptyList<JsonArray>(), asked)
    }
}
