package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith

/**
 * RULEBOOK §1 "Anchored people" against the real packed rulebook: `rosterMembersForOrganization` with the case of web's
 * own test ("1.11.0 rosterMembersForOrganization: anchored people stay"), and what `organizationSessionUser` makes of
 * the documents read for them.
 */
@RunWith(AndroidJUnit4::class)
class OrganizationRosterRulesTest {
    private val engine get() = TestEngine.engine

    private fun obj(vararg pairs: Pair<String, Any>) = JsonObject(pairs.associate { (k, v) ->
        k to when (v) {
            is JsonObject -> v
            is Boolean -> JsonPrimitive(v)
            is Number -> JsonPrimitive(v)
            else -> JsonPrimitive(v.toString())
        }
    })

    private val users = listOf(
        obj("id" to "A", "email" to "a@x", "organizationId" to "ORG", "role" to "admin", "adminAccess" to true),
        obj("id" to "SA", "email" to "sa@x", "organizationId" to "OTHER", "role" to "manager", "manager" to true),
        obj("id" to "M2", "email" to "m2@x", "organizationId" to "organizations/OTHER", "role" to "admin", "adminAccess" to true),
        obj("id" to "STRANGER", "email" to "s@x", "organizationId" to "OTHER", "role" to "admin", "adminAccess" to true),
    )
    private val members = obj("A" to "admin", "SA" to "admin", "M2" to "manager", "GONE" to "manager", "DENIED" to "operative")

    @Test fun everyoneTheCompanyListsIsAnchoredAndAFailedReadIsStillUnread() = runTest {
        val anchors = engine.rosterAnchors("ORG", users, members, "SA", "A", missingIds = listOf("GONE"))!!
        assertEquals(listOf("A", "SA", "M2", "GONE", "DENIED"), anchors.anchoredIds)
        assertEquals(listOf("DENIED"), anchors.unreadIds)
    }

    @Test fun beforeAnyoneIsReadByIdTheOthersAreUnread() = runTest {
        val anchors = engine.rosterAnchors("ORG", users.take(1), members, "CREATOR", "A", missingIds = emptyList())!!
        assertEquals(listOf("SA", "M2", "GONE", "DENIED", "CREATOR"), anchors.unreadIds)
    }

    @Test fun aCompanyWithNoMembersMapHasOnlyItsCreator() = runTest {
        assertEquals(RosterAnchors(listOf("SA"), listOf("SA")), engine.rosterAnchors("ORG", users.take(1), null, "SA", "A", emptyList()))
        assertEquals(RosterAnchors(emptyList(), emptyList()), engine.rosterAnchors("ORG", emptyList(), null, null, "A", emptyList()))
    }

    /** Another company's admin, with that company's pay on their document, is this company's operative with none of it. */
    @Test fun anAnchoredPersonHasThisCompanysLevelAndNotTheOtherCompanysPay() = runTest {
        val stored = obj("organizationId" to "OTHER", "email" to "m2@x", "role" to "admin", "adminAccess" to true, "dayRate" to 999, "employmentType" to "paye")
        val here = engine.organizationSessionUser("ORG", "M2", stored, null, "operative", "SA", null)!!
        assertEquals("operative", here.profile.level)
        assertEquals(JsonPrimitive("ORG"), here.user["organizationId"])
        assertEquals("operative", engine.permissionLevelOf(here.user))
        assertFalse("dayRate" in here.user)
        assertFalse("employmentType" in here.user)
    }
}
