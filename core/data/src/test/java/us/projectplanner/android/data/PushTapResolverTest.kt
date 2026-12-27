package us.projectplanner.android.data

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.data.SessionRepository.SwitchCheck
import us.projectplanner.android.data.write.CannedEngine

/**
 * A tapped push with a stand-in engine. The stand-ins follow web `pushPayloadFields` (keeps its own keys),
 * `notificationOrganizationSwitch` (another company the person is in) and `notificationDestination` (a kind per type).
 */
class PushTapResolverTest {
    private val keys = setOf("notificationId", "type", "relatedId", "dayKey", "catalogue", "userId", "organizationId", "deepLinkUserId", "deepLinkWeekStartMs")

    private val rules: Map<String, (kotlinx.serialization.json.JsonArray) -> kotlinx.serialization.json.JsonElement> = mapOf(
        "pushPayloadFields" to { a -> JsonObject(a[0].jsonObject.filterKeys { it in keys }) },
        "notificationOrganizationSwitch" to { a ->
            val input = a[0].jsonObject
            val row = input["rowOrganizationId"]?.jsonPrimitive?.content.orEmpty()
            val open = input["openOrganizationId"]?.jsonPrimitive?.content.orEmpty()
            val member = input["membershipIds"]!!.jsonArray.any { it.jsonPrimitive.content.equals(row, ignoreCase = true) }
            if (row.isEmpty() || row.equals(open, ignoreCase = true) || !member) JsonNull else JsonPrimitive(row)
        },
        "organizationIdsMatch" to { a ->
            val l = (a[0] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty().trim()
            val r = (a[1] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty().trim()
            JsonPrimitive(l.isNotEmpty() && l.equals(r, ignoreCase = true))
        },
        "notificationDestination" to { a ->
            val type = a[0].jsonObject["type"]?.jsonPrimitive?.content
            if (a[0].jsonObject["deepLinkUserId"].let { it != null && it !is JsonNull }) JsonObject(mapOf("kind" to JsonPrimitive("overtimeUser")))
            else if (type == "holiday_request_approved") JsonObject(mapOf("kind" to JsonPrimitive("annualLeave"))) else JsonNull
        },
    )

    private val session = Session(
        uid = "u1",
        email = null,
        organizationId = "org1",
        organizationName = "Test",
        timeZone = "Europe/London",
        permissionLevel = "operative",
        user = JsonObject(emptyMap()),
        userDocument = JsonObject(emptyMap()),
    )

    /** The person's companies (iOS `fetchOrganizationsForCurrentUser`); null: no rulebook answer. */
    private var companies: List<String>? = listOf("org1", "org2")
    /** False: one of the three company reads failed, so a company may be missing from [companies]. */
    private var complete = true
    private var listReads = 0
    private val memberships = MembershipIdSource { listReads++; companies?.let { MembershipIds(it, complete) } }

    private fun resolver(engine: CannedEngine = CannedEngine(rules)) = PushTapResolver(engine, memberships)

    @Test fun aPushFromTheOpenCompanyRoutesToItsPage() = runTest {
        val outcome = resolver().resolve(mapOf("type" to "holiday_request_approved", "organizationId" to "org1", "from" to "x"), session)
        assertEquals(PushTapResolver.Outcome.Route(JsonObject(mapOf("kind" to JsonPrimitive("annualLeave")))), outcome)
    }

    @Test fun theRecipientIsNeverTakenForThePersonTheNoticeIsAbout() = runTest {
        // iOS `route` asks with `deepLinkUserId` only for a push; the payload's `userId` is the recipient.
        assertEquals(
            PushTapResolver.Outcome.Route(JsonObject(mapOf("kind" to JsonPrimitive("annualLeave")))),
            resolver().resolve(mapOf("type" to "holiday_request_approved", "userId" to "u1"), session),
        )
        assertEquals(
            PushTapResolver.Outcome.Route(JsonObject(mapOf("kind" to JsonPrimitive("overtimeUser")))),
            resolver().resolve(mapOf("type" to "holiday_request_approved", "userId" to "u1", "deepLinkUserId" to "u7"), session),
        )
    }

    /** The week a timesheet push is about travels with its page (`PUSH_PAYLOAD_KEYS`, iOS `weekStart(from:)`). */
    @Test fun theWeekOfATimesheetPushIsKept() = runTest {
        val outcome = resolver().resolve(mapOf("type" to "holiday_request_approved", "deepLinkWeekStartMs" to "1796601600000"), session)
        assertEquals(1_796_601_600_000L, (outcome as PushTapResolver.Outcome.Route).weekStartMs)
    }

    @Test fun aPushWithNoKnownPageOpensHome() = runTest {
        assertEquals(PushTapResolver.Outcome.Route(null), resolver().resolve(mapOf("type" to "something_new"), session))
    }

    @Test fun aPushFromAnotherOfThePersonsCompaniesSwitchesFirst() = runTest {
        assertEquals(
            PushTapResolver.Outcome.OtherCompany("org2"),
            resolver().resolve(mapOf("type" to "holiday_request_approved", "organizationId" to "org2"), session),
        )
    }

    @Test fun aPushFromACompanyThePersonIsNotInRoutesInTheOpenOne() = runTest {
        // As iOS: `notificationOrganizationSwitch` answers null for a company outside the person's list.
        assertEquals(
            PushTapResolver.Outcome.Route(JsonObject(mapOf("kind" to JsonPrimitive("annualLeave")))),
            resolver().resolve(mapOf("type" to "holiday_request_approved", "organizationId" to "org9"), session),
        )
    }

    @Test fun theCompanyListIsReadOnlyForAnotherCompany() = runTest {
        resolver().resolve(mapOf("type" to "holiday_request_approved", "organizationId" to "ORG1"), session)
        assertEquals(0, listReads)
        resolver().resolve(mapOf("type" to "holiday_request_approved", "organizationId" to "org2"), session)
        assertEquals(1, listReads)
    }

    /** Fails without the fix: only Home opened, with nothing said (known issue 1190, point 4). */
    @Test fun aPushFromAnUnlistedCompanyIsNotOpenedAndSaysSoWhileTheListIsIncomplete() = runTest {
        // org9 may be one of the person's companies that a failed read left out: never route its page in org1.
        complete = false
        assertEquals(
            PushTapResolver.Outcome.CompanyNotKnown(SwitchCheck.Unreadable),
            resolver().resolve(mapOf("type" to "holiday_request_approved", "organizationId" to "org9"), session),
        )
        // A listed company still switches, and the open company's own notice still routes to its page.
        assertEquals(
            PushTapResolver.Outcome.OtherCompany("org2"),
            resolver().resolve(mapOf("type" to "holiday_request_approved", "organizationId" to "org2"), session),
        )
        assertEquals(
            PushTapResolver.Outcome.Route(JsonObject(mapOf("kind" to JsonPrimitive("annualLeave")))),
            resolver().resolve(mapOf("type" to "holiday_request_approved", "organizationId" to " ORG1 "), session),
        )
    }

    @Test fun withoutACompanyListNothingIsRouted() = runTest {
        companies = null
        assertEquals(
            PushTapResolver.Outcome.CompanyNotKnown(SwitchCheck.RulesUnavailable),
            resolver().resolve(mapOf("type" to "holiday_request_approved", "organizationId" to "org2"), session),
        )
    }

    @Test fun anOrdinaryLaunchIsNotAPush() = runTest {
        assertEquals(PushTapResolver.Outcome.NotAPush, resolver().resolve(mapOf("from" to "launcher"), session))
    }

    @Test fun withoutARulebookAnswerNothingIsRouted() = runTest {
        assertEquals(PushTapResolver.Outcome.RulesUnavailable, resolver(CannedEngine(emptyMap())).resolve(mapOf("type" to "t"), session))
        val noSwitch = CannedEngine(rules - "notificationOrganizationSwitch")
        assertEquals(
            PushTapResolver.Outcome.CompanyNotKnown(SwitchCheck.RulesUnavailable),
            resolver(noSwitch).resolve(mapOf("type" to "t", "organizationId" to "org2"), session),
        )
        // The open company's own notice: there is no other company to speak of.
        assertEquals(PushTapResolver.Outcome.RulesUnavailable, resolver(noSwitch).resolve(mapOf("type" to "t", "organizationId" to "org1"), session))
    }
}
