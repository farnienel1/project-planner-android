package us.projectplanner.android.data

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Known issue #103: the organisation's leave defaults are the document's top-level `annualLeaveDefaults` map, as iOS
 * `organizationSettingsFromOrgDocument` (`data["annualLeaveDefaults"]`) and web `organizationSettings.ts` read it.
 */
class OrganizationLeaveDefaultsTest {
    private fun defaults(days: Int, startMonth: Int) =
        JsonObject(mapOf("daysPerYear" to JsonPrimitive(days), "startMonth" to JsonPrimitive(startMonth), "endMonth" to JsonPrimitive(3)))

    @Test fun theTopLevelMapIsRead() {
        val org = JsonObject(mapOf("name" to JsonPrimitive("Acme Build"), "annualLeaveDefaults" to defaults(28, 4)))
        assertEquals(defaults(28, 4), organizationAnnualLeaveDefaultsMap(org))
    }

    @Test fun theTopLevelMapWinsOverANestedOne() {
        val org = JsonObject(mapOf(
            "annualLeaveDefaults" to defaults(28, 4),
            "settings" to JsonObject(mapOf("annualLeaveDefaults" to defaults(99, 1))),
        ))
        assertEquals(defaults(28, 4), organizationAnnualLeaveDefaultsMap(org))
    }

    /** Neither iOS nor web reads `settings.annualLeaveDefaults`, so it gives nothing (the rulebook's defaults apply). */
    @Test fun aNestedMapAloneIsNotRead() {
        val org = JsonObject(mapOf("settings" to JsonObject(mapOf("annualLeaveDefaults" to defaults(99, 1)))))
        assertNull(organizationAnnualLeaveDefaultsMap(org))
    }

    @Test fun noDocumentOrNoMapGivesNothing() {
        assertNull(organizationAnnualLeaveDefaultsMap(null))
        assertNull(organizationAnnualLeaveDefaultsMap(JsonObject(mapOf("name" to JsonPrimitive("Acme Build")))))
        assertNull(organizationAnnualLeaveDefaultsMap(JsonObject(mapOf("annualLeaveDefaults" to JsonPrimitive("28")))))
    }
}
