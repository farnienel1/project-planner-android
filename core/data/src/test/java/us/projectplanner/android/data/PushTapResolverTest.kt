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
import us.projectplanner.android.data.write.CannedEngine

/**
 * A tapped push with a stand-in engine. The stand-ins follow web `pushPayloadFields` (keeps its own keys),
 * `notificationOrganizationSwitch` (another company the person is in) and `notificationDestination` (a kind per type).
 */
class PushTapResolverTest {
    private val keys = setOf("notificationId", "type", "relatedId", "dayKey", "catalogue", "userId", "organizationId", "deepLinkUserId")

    private val rules: Map<String, (kotlinx.serialization.json.JsonArray) -> kotlinx.serialization.json.JsonElement> = mapOf(
        "pushPayloadFields" to { a -> JsonObject(a[0].jsonObject.filterKeys { it in keys }) },
        "notificationOrganizationSwitch" to { a ->
            val input = a[0].jsonObject
            val row = input["rowOrganizationId"]?.jsonPrimitive?.content.orEmpty()
            val open = input["openOrganizationId"]?.jsonPrimitive?.content.orEmpty()
            val member = input["membershipIds"]!!.jsonArray.any { it.jsonPrimitive.content.equals(row, ignoreCase = true) }
            if (row.isEmpty() || row.equals(open, ignoreCase = true) || !member) JsonNull else JsonPrimitive(row)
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

    private fun resolver(engine: CannedEngine = CannedEngine(rules)) = PushTapResolver(engine)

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

    @Test fun aPushWithNoKnownPageOpensHome() = runTest {
        assertEquals(PushTapResolver.Outcome.Route(null), resolver().resolve(mapOf("type" to "something_new"), session))
    }

    @Test fun aPushFromAnotherCompanyRoutesNothingHere() = runTest {
        assertEquals(
            PushTapResolver.Outcome.OtherCompany("org2"),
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
            PushTapResolver.Outcome.RulesUnavailable,
            resolver(noSwitch).resolve(mapOf("type" to "t", "organizationId" to "org2"), session),
        )
    }
}
