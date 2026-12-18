package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Opening another company (OrganizationSessionRules.kt, RULEBOOK §14, P46, P264, P265): the wrappers against the real
 * packed rulebook.
 */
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

    // organizationSessionUser (1.130.0, 1.130.1)

    private val homeAdmin = obj(
        "organizationId" to "home", "role" to "admin", "isSuperAdmin" to true, "displayName" to "Alice Home",
        "employmentType" to "paye", "dayRate" to "200", "annualLeaveDaysPerYear" to "28", "timesheetsEnabled" to true,
        "notificationPreferences" to obj("bookings" to false),
    )

    @Test fun theHomeCompanysDocumentIsAsStored() = runTest {
        val a = answered(engine.organizationSessionUser("home", "u", homeAdmin, null, null, null, null))
        assertEquals(true, a.profile.home)
        assertEquals(homeAdmin, a.user)
    }

    @Test fun anotherCompanysDocumentHasItsLevelAndNoHomeOnlyFields() = runTest {
        val a = answered(engine.organizationSessionUser(
            organizationId = "other",
            userId = "u",
            user = homeAdmin,
            membership = obj("role" to "manager", "permissions" to obj("manager" to true)),
            membersRole = null,
            creatorUserId = null,
            lineManagerRecord = null,
        ))
        assertEquals(false, a.profile.home)
        assertEquals("manager", a.profile.level)
        assertEquals(JsonPrimitive("other"), a.user["organizationId"])
        assertEquals(JsonPrimitive("home"), a.user["homeOrganizationId"])
        assertEquals(JsonPrimitive("manager"), a.user["role"])
        assertEquals(JsonPrimitive(false), a.user["adminAccess"])
        assertEquals(JsonPrimitive(false), a.user["isSuperAdmin"])
        // HOME_COMPANY_ONLY_USER_FIELDS are gone; the person's own name and notification preferences stay.
        for (key in listOf("employmentType", "dayRate", "annualLeaveDaysPerYear", "timesheetsEnabled")) assertNull(key, a.user[key])
        assertEquals(JsonPrimitive("Alice Home"), a.user["displayName"])
        assertEquals(obj("bookings" to false), a.user["notificationPreferences"])
        // The rest of the app reads the same level from it.
        assertEquals("manager", engine.permissionLevelOf(a.user))
    }

    @Test fun theCreatorIsTheSuperAdminThere() = runTest {
        val a = answered(engine.organizationSessionUser("other", "u", visitor, null, null, "u", null))
        assertEquals("creator", a.profile.source)
        assertEquals(JsonPrimitive("admin"), a.user["role"])
        assertEquals(JsonPrimitive(true), a.user["isSuperAdmin"])
        assertEquals(JsonPrimitive(true), a.user["organizationSuperAdmin"])
    }

    @Test fun aMembershipsSuperAdminFlagDoesNotCount() = runTest {
        val a = answered(engine.organizationSessionUser(
            "other", "u", visitor, obj("role" to "admin", "isSuperAdmin" to true), null, null, null,
        ))
        assertEquals("admin", a.profile.level)
        assertEquals(JsonPrimitive("admin"), a.user["role"])
        assertEquals(JsonPrimitive(false), a.user["isSuperAdmin"])
        assertEquals(JsonPrimitive(false), a.user["organizationSuperAdmin"])
    }

    // organizationOpenDecision (1.130.0, 1.130.1)

    @Test fun theHomeCompanyOpensFromTheUsersDocument() = runTest {
        val d = answered(engine.organizationOpenDecision("home", "u", visitor, "failed", null, null, null))
        assertEquals("open", d.decision)
        assertEquals("users", d.source)
    }

    @Test fun aCachedMembershipOpensStale() = runTest {
        val d = answered(engine.organizationOpenDecision("other", "u", visitor, "cached", obj("role" to "manager"), null, null))
        assertEquals("open", d.decision)
        assertEquals("membership", d.source)
        assertTrue(d.stale)
    }

    @Test fun theCreatorOpensAsCreator() = runTest {
        val d = answered(engine.organizationOpenDecision("other", "u", visitor, "loaded", null, null, "u"))
        assertEquals("open", d.decision)
        assertEquals("creator", d.source)
    }

    @Test fun aMembersEntryOpensWhenTheMembershipReadFailed() = runTest {
        val d = answered(engine.organizationOpenDecision("other", "u", visitor, "failed", null, "manager", null))
        assertEquals("open", d.decision)
        assertEquals("members", d.source)
    }

    @Test fun nothingAndAFailedReadIsRefusedNeverTheHomeRights() = runTest {
        val d = answered(engine.organizationOpenDecision("other", "u", visitor, "failed", null, null, null))
        assertEquals("refuse", d.decision)
        assertEquals("Couldn't load your account in this company. Check the connection and try again.", d.message)
        assertEquals((engine.constant("ORGANIZATION_OPEN_REFUSED_MESSAGE") as RuleAnswer.Value).json, JsonPrimitive(d.message!!))
    }

    @Test fun nothingAndAnAnsweredReadIsNotAMember() = runTest {
        val d = answered(engine.organizationOpenDecision("other", "u", visitor, "loaded", null, null, null))
        assertEquals("refuse", d.decision)
        assertEquals("You're not a member of this company.", d.message)
    }

    @Test fun nothingYetWhileTheReadIsPendingWaits() = runTest {
        assertEquals("wait", answered(engine.organizationOpenDecision("other", "u", visitor, "pending", null, null, null)).decision)
    }

    private fun <T : Any> answered(value: T?): T = requireNotNull(value) { "the rulebook did not answer" }
}
