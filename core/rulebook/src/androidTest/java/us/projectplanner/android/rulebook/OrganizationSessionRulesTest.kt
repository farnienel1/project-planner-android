package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/** Opening another company (OrganizationSessionRules.kt, RULEBOOK §36, P46): the wrappers against the real packed rulebook. */
@RunWith(AndroidJUnit4::class)
class OrganizationSessionRulesTest {
    private val engine get() = TestEngine.engine

    private fun obj(vararg pairs: Pair<String, Any>) = JsonObject(pairs.associate { (k, v) ->
        k to when (v) {
            is JsonObject -> v
            is Boolean -> JsonPrimitive(v)
            else -> JsonPrimitive(v.toString())
        }
    })

    private val visitor = obj("organizationId" to "home", "isActive" to true)

    @Test fun aMembershipGivesTheLevelTogglesAndActiveHere() = runTest {
        // The cross-platform contract's "membership" case.
        val p = answered(engine.organizationSessionProfile(
            organizationId = "other",
            userId = "u",
            user = visitor,
            membership = obj("role" to "manager", "permissions" to obj("manager" to true), "accountActive" to false),
            membersRole = null,
            creatorUserId = null,
            lineManagerRecord = null,
        ))
        assertEquals(false, p.home)
        assertEquals("manager", p.level)
        assertEquals(false, p.isActive)
        assertEquals("membership", p.source)
        assertEquals(JsonPrimitive(true), p.permissions["manager"])
        assertEquals(JsonPrimitive(false), p.permissions["adminAccess"])
        assertEquals(JsonPrimitive(true), p.permissions["dailyOverview"])
        assertEquals(emptyList<String>(), p.assignedManagerUserIds)
        assertNull(p.assignedManagerUserId)
    }

    @Test fun theMembersMapAloneGivesTogglesByLevel() = runTest {
        // The contract's "members map only" case: a role the rulebook does not know reads as operative.
        val p = answered(engine.organizationSessionProfile("other", "u", obj("organizationId" to "home"), null, "member", null, null))
        assertEquals("operative", p.level)
        assertEquals("members", p.source)
        assertEquals(true, p.isActive)
        assertEquals(JsonPrimitive(true), p.permissions["operativeMode"])
        assertEquals(JsonPrimitive(false), p.permissions["wholesalersOrderHistory"])
    }

    @Test fun theCreatorIsAnAdminThere() = runTest {
        val p = answered(engine.organizationSessionProfile("other", "u", visitor, null, null, "u", null))
        assertEquals("admin", p.level)
        assertEquals(true, p.isSuperAdmin)
        assertEquals("creator", p.source)
    }

    @Test fun theHomeCompanyIsTheUsersDocuments() = runTest {
        val p = answered(engine.organizationSessionProfile("home", "u", obj("organizationId" to "home", "role" to "admin"), null, null, null, null))
        assertEquals(true, p.home)
        assertEquals("users", p.source)
        assertEquals("admin", p.level)
        // A toggle never stored reads as its default.
        assertEquals(JsonPrimitive(true), p.permissions["dailyOverview"])
    }

    @Test fun theLineManagerHereIsThisCompanysRecord() = runTest {
        val record = JsonObject(mapOf(
            "assignedManagerUserIds" to JsonArray(listOf(JsonPrimitive("boss"))),
        ))
        val p = answered(engine.organizationSessionProfile("other", "u", visitor, null, "manager", null, record))
        assertEquals(listOf("boss"), p.assignedManagerUserIds)
    }

    @Test fun theLineManagerRecordPath() = runTest {
        assertEquals(Answered("organizations/orgB/memberLineManagers/u1"), engine.memberLineManagerPathAnswer("orgB", "u1"))
        assertEquals(Answered<String>(null), engine.memberLineManagerPathAnswer("org/B", "u1"))
    }

    private fun <T : Any> answered(value: T?): T = requireNotNull(value) { "the rulebook did not answer" }
}
