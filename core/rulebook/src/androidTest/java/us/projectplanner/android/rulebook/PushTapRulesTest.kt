package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** A tapped push (AccountRules.kt, RULEBOOK §13): the payload fields and the company switch, from the real rulebook. */
@RunWith(AndroidJUnit4::class)
class PushTapRulesTest {
    private val engine get() = TestEngine.engine

    @Test fun thePayloadKeepsOnlyTheRulebooksKeys() = runTest {
        val fields = engine.pushPayloadFields(mapOf(
            "notificationId" to "n1",
            "type" to "holiday_request_approved",
            "dayKey" to "2026-12-09",
            "catalogue" to "everything",
            "organizationId" to "org1",
            "google.message_id" to "0:123",
            "from" to "1234",
        ))
        assertEquals(
            mapOf("notificationId" to "n1", "type" to "holiday_request_approved", "dayKey" to "2026-12-09", "organizationId" to "org1"),
            fields,
        )
    }

    /** A timesheet push keeps the person and the week it is about, which its tap opens. */
    @Test fun aTimesheetPushKeepsItsPersonAndWeek() = runTest {
        val payload = mapOf("type" to "timesheet_signed", "deepLinkUserId" to "u2", "deepLinkWeekStartMs" to "1765152000000")
        assertEquals(payload, engine.pushPayloadFields(payload))
    }

    @Test fun aLaunchWithNoPushHasNoFields() = runTest {
        assertEquals(emptyMap<String, String>(), engine.pushPayloadFields(emptyMap()))
    }

    @Test fun aTapFromTheOpenCompanyRoutesHere() = runTest {
        assertEquals(Answered<String>(null), engine.notificationOrganizationSwitch("ORG1", "org1", listOf("org1", "org2")))
        assertEquals(Answered<String>(null), engine.notificationOrganizationSwitch(null, "org1", listOf("org1")))
    }

    @Test fun aTapFromAnotherOfThePersonsCompaniesSwitchesFirst() = runTest {
        assertEquals(Answered("org2"), engine.notificationOrganizationSwitch("org2", "org1", listOf("org1", "org2")))
    }

    @Test fun aTapFromACompanyThePersonIsNotInRoutesHere() = runTest {
        assertEquals(Answered<String>(null), engine.notificationOrganizationSwitch("org9", "org1", listOf("org1")))
    }
}
