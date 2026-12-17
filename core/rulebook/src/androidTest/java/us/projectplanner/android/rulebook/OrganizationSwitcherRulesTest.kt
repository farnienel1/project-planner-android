package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

/** The company switcher (OrganizationSwitcherRules.kt, RULEBOOK §36 P47) against the real packed rulebook. */
@RunWith(AndroidJUnit4::class)
class OrganizationSwitcherRulesTest {
    private val engine get() = TestEngine.engine

    private fun obj(vararg pairs: Pair<String, Any>): JsonObject = JsonObject(pairs.associate { (k, v) ->
        k to when (v) {
            is JsonObject -> v
            is Boolean -> JsonPrimitive(v)
            else -> JsonPrimitive(v.toString())
        }
    })

    @Test fun theOpenCompanyFirstThenByNameWithRolesAndNotes() = runTest {
        // The cross-platform contract's "three companies" sample.
        val rows = engine.organizationSwitcherRows(
            userId = "u",
            openOrganizationId = "b",
            organizations = listOf(
                SwitcherOrganization("a", obj("name" to "Alpha", "members" to obj("u" to "admin")), null),
                SwitcherOrganization("b", obj("name" to "Beta"), obj("role" to "manager")),
                SwitcherOrganization("c", obj("name" to "aardvark", "billing" to obj("status" to "canceled", "accessOpen" to false)), null),
            ),
            nowMs = 1_765_600_000_000L,
        )
        assertNotNull(rows)
        assertEquals(listOf("b", "c", "a"), rows!!.map { it.organizationId })
        assertEquals(listOf("Beta", "aardvark", "Alpha"), rows.map { it.name })
        assertEquals(listOf("Manager", "Member", "Admin"), rows.map { it.role })
        assertEquals(listOf(true, false, false), rows.map { it.current })
        assertEquals(listOf(true, false, true), rows.map { it.subscriptionHasAccess })
        assertEquals(listOf(true, false, true), rows.map { it.canEnter })
        assertEquals(listOf(null, "subscription is not active", null), rows.map { it.note })
    }

    @Test fun aBlockedTrialIsLockedAndCannotBeEntered() = runTest {
        val rows = engine.organizationSwitcherRows(
            userId = "u",
            openOrganizationId = null,
            organizations = listOf(
                SwitcherOrganization("t", obj("name" to "Trial Co", "isTrial" to true), null),
                SwitcherOrganization("x", obj("name" to "Xed", "subscriptionStatus" to "trial", "trialAccessBlocked" to true, "creatorUserId" to "u"), null),
                SwitcherOrganization("y", null, null),
            ),
            nowMs = 1_765_600_000_000L,
        )!!
        val byId = rows.associateBy { it.organizationId }
        assertEquals(true, byId.getValue("t").isTrial)
        assertEquals(false, byId.getValue("t").trialAccessBlocked)
        assertEquals(true, byId.getValue("t").canEnter)
        assertEquals(true, byId.getValue("x").isTrial)
        assertEquals(true, byId.getValue("x").trialAccessBlocked)
        assertEquals(false, byId.getValue("x").canEnter)
        assertEquals("the creator is an admin", "Admin", byId.getValue("x").role)
        // Only the id known: the rulebook's fallback name and role, open.
        assertEquals("Organisation", byId.getValue("y").name)
        assertEquals("Member", byId.getValue("y").role)
        assertEquals(true, byId.getValue("y").canEnter)
    }

    @Test fun theWordsAreTheIphones() = runTest {
        val text = engine.organizationSwitcherText()!!
        assertEquals("Trial", text.trialPill)
        assertEquals("Locked", text.lockedPill)
        assertEquals("Active", text.current)
        assertEquals("subscription is not active", text.subscriptionInactive)
        assertEquals("Work across teams", text.title)
        assertEquals("Loading organisations…", text.loading)
    }
}
