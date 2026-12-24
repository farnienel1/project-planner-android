package us.projectplanner.android.data

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine

/**
 * The Organisation settings hub's people lines (parity A70). The canned `isOrganizationSuperAdmin` answers as the packed
 * rulebook does for these people (the creator, or a profile flagged `isSuperAdmin`); its wrapper is tested on the
 * emulator elsewhere.
 */
class OrganisationHubDataTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject
    private fun JsonObject.str(name: String) = (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private val rules: Map<String, (JsonArray) -> JsonElement> = mapOf(
        "isOrganizationSuperAdmin" to { a ->
            val viewer = a[0].jsonObject
            JsonPrimitive(viewer.str("id") == a[1].jsonObject.str("creatorUserId") || viewer["isSuperAdmin"] == JsonPrimitive(true))
        },
        "documentInstantMs" to { a -> if (a[0] == JsonNull) JsonNull else JsonPrimitive(1_727_735_400_000) },
        // 30 Sept 2024 22:30 UTC is 1 October in London.
        "dayKeyInOrganizationZone" to { a -> if (a[1] == JsonPrimitive("Europe/London")) JsonPrimitive("2024-10-01") else JsonPrimitive("2024-09-30") },
    )

    private val ann = json("""{"id":"u1","displayName":"Ann Boss","email":"ann@x.test","organizationId":"o1","isSuperAdmin":false}""")
    private val bea = json("""{"id":"u2","displayName":"Bea Flagged","email":"bea@x.test","organizationId":"o1","isSuperAdmin":true}""")
    private val cal = json("""{"id":"u3","displayName":"","email":"cal@x.test","organizationId":"o1"}""")
    private val session = Session("u2", null, "o1", "Acme", "Europe/London", "admin", JsonObject(emptyMap()), JsonObject(emptyMap()))

    private fun row(segment: String) = RosterRow(json("{}"), segment, "", "")
    private fun lists(vararg people: Pair<String, List<String>>) = PeopleState.Ready(
        lists = people.associate { (kind, segments) -> kind to segments.map(::row) }, viewerIsAdmin = true, viewerManagesOperatives = true,
        missingLineManager = emptyList(), missingLevel = emptyList(), missingLevelMessage = "", organizationHasNoUsers = false, fromCache = false, failedSources = 0,
    )

    private suspend fun hub(
        organization: String? = """{"creatorUserId":"u1","createdAt":{"seconds":1727735400,"nanoseconds":0}}""",
        users: Live = Live.Rows(listOf(bea, ann, cal), fromCache = false, failedSources = 0),
        people: PeopleState = lists(),
        rules: Map<String, (JsonArray) -> JsonElement> = this.rules,
    ) = OrganisationHubData(
        CannedEngine(rules), flowOf(Live.Rows(listOfNotNull(organization?.let(::json)), fromCache = false, failedSources = 0)), flowOf(users), flowOf(people), session,
    ).people.first()

    @Test fun theCreatorIsTheOwnerBeforeAnyoneFlagged() = runTest {
        assertEquals(AccountLoad.Ready(OwnerLine("Ann Boss", isYou = false)), hub().owner)
    }

    @Test fun withoutTheCreatorOnTheRosterTheFlaggedSuperAdminIsNamed() = runTest {
        assertEquals(AccountLoad.Ready(OwnerLine("Bea Flagged", isYou = true)), hub("""{"creatorUserId":"gone"}""").owner)
        assertEquals(AccountLoad.Ready(OwnerLine("Bea Flagged", isYou = true)), hub("{}").owner)
        assertEquals("nobody: iOS shows a dash", AccountLoad.Ready(null), hub("{}", Live.Rows(listOf(ann), false, 0)).owner)
        assertEquals("no name: the email", AccountLoad.Ready(OwnerLine("cal@x.test", isYou = false)), hub("""{"creatorUserId":"u3"}""").owner)
    }

    @Test fun withoutAnAnswerNobodyIsNamed() = runTest {
        assertEquals(AccountLoad.RulesUnavailable, hub(rules = rules - "isOrganizationSuperAdmin").owner)
        assertEquals(AccountLoad.RulesUnavailable, hub(users = Live.RulesUnavailable).owner)
        assertEquals("the organisation is not in yet", AccountLoad.Loading, hub(organization = null).owner)
    }

    @Test fun theRolesAreManageUsersListsWithoutDeactivatedPeople() = runTest {
        val people = lists("admins" to listOf("active"), "managers" to listOf("active", "inactive", "pending"), "operatives" to listOf("active", "active", "inactive"))
        assertEquals(AccountLoad.Ready(RoleCounts(1, 2, 2)), hub(people = people).roles)
        assertEquals(AccountLoad.Loading, hub(people = PeopleState.Loading).roles)
        assertEquals(AccountLoad.RulesUnavailable, hub(people = PeopleState.RulesUnavailable).roles)
    }

    @Test fun sinceIsTheOrganisationsDayAndNothingWithoutAStoredDate() = runTest {
        assertEquals("2024-10-01", hub().sinceDayKey)
        assertNull(hub("""{"creatorUserId":"u1"}""").sinceDayKey)
        assertNull(hub(rules = rules - "documentInstantMs").sinceDayKey)
    }
}
