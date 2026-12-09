package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Switch organisation (SessionRules.kt, RULEBOOK §14, §19): the wrappers against the real packed rulebook. */
@RunWith(AndroidJUnit4::class)
class OrganizationSwitchRulesTest {
    private val engine get() = TestEngine.engine

    @Test fun idsMatchWithoutCaseAndBlanksNeverMatch() = runTest {
        assertEquals(true, engine.organizationIdsMatch(" OrgA ", "orga"))
        assertEquals(false, engine.organizationIdsMatch("orgA", "orgB"))
        assertEquals(false, engine.organizationIdsMatch("", ""))
        assertEquals(false, engine.organizationIdsMatch(null, null))
    }

    @Test fun membershipIdsKeepEveryCompanyOnceInOrder() = runTest {
        assertEquals(
            listOf("orgB", "orgA", "orgC"),
            engine.sessionMembershipIds(
                discoveredIds = listOf("orgB", "ORGB"),
                previousIds = listOf("orgA"),
                rememberedOrganizationId = "orgC",
                documentOrganizationId = "orga",
                explicitOrganizationId = null,
                discoveryIncomplete = false,
            ),
        )
    }

    @Test fun aFailedScanStillListsTheRememberedAndDocumentCompanies() = runTest {
        assertEquals(
            listOf("orgX", "orgR", "orgD"),
            engine.sessionMembershipIds(emptyList(), emptyList(), "orgR", "orgD", "orgX", discoveryIncomplete = true),
        )
    }

    @Test fun theHomeOrganisationIsTheUsersDocumentsOwn() = runTest {
        val user = JsonObject(mapOf("organizationId" to JsonPrimitive("organizations/orgA")))
        assertEquals(true, engine.isHomeOrganization(user, "ORGA"))
        assertEquals(false, engine.isHomeOrganization(user, "orgB"))
        assertEquals(false, engine.isHomeOrganization(JsonObject(emptyMap()), "orgA"))
    }

    @Test fun theFirstNameThatIsNotBlank() = runTest {
        assertEquals("Acme", engine.coalesceOrganizationName(listOf(null, "  ", "Acme", "Other")))
        assertEquals("", engine.coalesceOrganizationName(listOf(null, "")))
        assertEquals("Organisation", engine.displayOrganizationName(""))
    }

    @Test fun missingBillingIsOpenAndACancelledOneIsNot() = runTest {
        val now = 1_796_000_000_000L
        assertEquals(true, engine.hasAccess(null, now))
        assertEquals(true, engine.hasAccess(JsonObject(mapOf("status" to JsonPrimitive("active"))), now))
        assertEquals(false, engine.hasAccess(JsonObject(mapOf("status" to JsonPrimitive("canceled"))), now))
    }

    @Test fun switchingIsOnlineOnly() = runTest {
        assertEquals(OfflineAvailability.ONLINE_ONLY, engine.offlineAvailability("account.switch_organization"))
    }
}
