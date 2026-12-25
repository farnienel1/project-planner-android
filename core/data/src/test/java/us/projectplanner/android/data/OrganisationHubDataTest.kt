package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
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
        // Two rows of one person fold into the first; the count here is only of the rows handed over.
        "rosterPeople" to { a ->
            val rows = a[0].jsonArray.map { it.jsonObject }.distinctBy { it.str("email") }
            JsonObject(mapOf("people" to JsonArray(rows), "aliasToCanonicalId" to JsonObject(emptyMap())))
        },
        "listedRosterUsers" to { a -> JsonArray(a[0].jsonArray.filter { row -> a[1] == JsonNull || a[1].jsonArray.any { it == row.jsonObject["email"] } }) },
        "organisationRoleCounts" to { a -> json("""{"admins":0,"managers":0,"operatives":0,"text":"${a[0].jsonArray.size} listed"}""") },
    )

    private val ann = json("""{"id":"u1","displayName":"Ann Boss","email":"ann@x.test","organizationId":"o1","isSuperAdmin":false}""")
    private val bea = json("""{"id":"u2","displayName":"Bea Flagged","email":"bea@x.test","organizationId":"o1","isSuperAdmin":true}""")
    private val cal = json("""{"id":"u3","displayName":"","email":"cal@x.test","organizationId":"o1"}""")
    private val session = Session("u2", null, "o1", "Acme", "Europe/London", "admin", JsonObject(emptyMap()), JsonObject(emptyMap()))

    private suspend fun hub(
        organization: String? = """{"creatorUserId":"u1","createdAt":{"seconds":1727735400,"nanoseconds":0}}""",
        users: Live = Live.Rows(listOf(bea, ann, cal), fromCache = false, failedSources = 0),
        rules: Map<String, (JsonArray) -> JsonElement> = this.rules,
        claims: List<String>? = null,
    ) = OrganisationHubData(
        CannedEngine(rules), flowOf(Live.Rows(listOfNotNull(organization?.let(::json)), fromCache = false, failedSources = 0)), flowOf(users), session, flowOf(claims),
    ).people.first { it.roleCounts != AccountLoad.Loading }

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

    @Test fun sinceIsTheOrganisationsDayAndNothingWithoutAStoredDate() = runTest {
        assertEquals("2024-10-01", hub().sinceDayKey)
        assertNull(hub("""{"creatorUserId":"u1"}""").sinceDayKey)
        assertNull(hub(rules = rules - "documentInstantMs").sinceDayKey)
    }

    /** P23: the counts are asked about the people Manage users lists: folded, then with the claimed emails. */
    @Test fun roleCountsFollowTheRoster() = runTest {
        val again = JsonObject(cal + ("id" to JsonPrimitive("u4")))
        val roster = Live.Rows(listOf(bea, ann, cal, again), fromCache = false, failedSources = 0)
        assertEquals("one person's two rows count once", AccountLoad.Ready("3 listed"), hub(users = roster).roleCounts)
        assertEquals("an invite nobody claimed is not listed", AccountLoad.Ready("2 listed"), hub(users = roster, claims = listOf("ann@x.test", "bea@x.test")).roleCounts)
    }

    @Test fun withoutAnAnswerThereAreNoCounts() = runTest {
        for (missing in listOf("rosterPeople", "listedRosterUsers", "organisationRoleCounts")) {
            val hub = hub(rules = rules - missing)
            assertEquals(missing, AccountLoad.RulesUnavailable, hub.roleCounts)
            assertEquals("the owner is still named", AccountLoad.Ready(OwnerLine("Ann Boss", isYou = false)), hub.owner)
        }
        assertEquals(AccountLoad.RulesUnavailable, hub(users = Live.RulesUnavailable).roleCounts)
    }

    /** A read that failed, or the phone's own copy before the server answers, said "0 admin · 0 managers · 0 ops" or part of the people. */
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun thereIsNoFigureUntilTheRosterIsRead() = runTest {
        val users = MutableStateFlow<Live>(Live.Rows(emptyList(), fromCache = true, failedSources = 0))
        var shown: AccountLoad<String>? = null
        backgroundScope.launch { OrganisationHubData(CannedEngine(rules), flowOf(Live.Rows(emptyList(), false, 0)), users, session, flowOf(null)).people.collect { shown = it.roleCounts } }
        fun after(roster: Live): AccountLoad<String>? {
            users.value = roster
            runCurrent()
            return shown
        }
        assertEquals("nothing saved, no answer yet", AccountLoad.Loading, after(users.value))
        assertEquals("only what the phone saved", AccountLoad.Loading, after(Live.Rows(listOf(ann), fromCache = true, failedSources = 0)))
        assertEquals("the read failed", AccountLoad.Loading, after(Live.Rows(emptyList(), fromCache = false, failedSources = 1)))
        assertEquals(AccountLoad.Ready("3 listed"), after(Live.Rows(listOf(bea, ann, cal), fromCache = false, failedSources = 0)))
        assertEquals("a later failure keeps the figure", AccountLoad.Ready("3 listed"), after(Live.Rows(emptyList(), fromCache = false, failedSources = 1)))
        assertEquals("and the next read moves it", AccountLoad.Ready("2 listed"), after(Live.Rows(listOf(bea, ann), fromCache = false, failedSources = 0)))
    }

    /** Known issue #792: an owner with no answer is asked for again on a Try again. */
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun tryAgainAsksForTheOwnerAgain() = runTest {
        val retries = ReadRetries()
        var answering = false
        val engine = CannedEngine(rules + ("isOrganizationSuperAdmin" to { a: JsonArray -> if (answering) rules.getValue("isOrganizationSuperAdmin")(a) else JsonNull }))
        var last: OrganisationHubPeople? = null
        backgroundScope.launch {
            OrganisationHubData(
                engine, flowOf(Live.Rows(listOf(json("""{"creatorUserId":"u1"}""")), false, 0)), flowOf(Live.Rows(listOf(bea, ann), false, 0)), session, flowOf(null),
                asked = retries.asked,
            ).people.collect { last = it }
        }
        runCurrent()
        assertEquals(AccountLoad.RulesUnavailable to AccountLoad.Ready("2 listed"), last!!.owner to last!!.roleCounts)
        answering = true
        retries.askAndWait()
        runCurrent()
        assertEquals(AccountLoad.Ready(OwnerLine("Ann Boss", isYou = false)) to AccountLoad.Ready("2 listed"), last!!.owner to last!!.roleCounts)
    }

    @Test fun theOwnerNeverWaitsForTheCounts() = runTest {
        val people = OrganisationHubData(
            CannedEngine(rules), flowOf(Live.Rows(listOf(json("""{"creatorUserId":"u1"}""")), false, 0)), flowOf(Live.Rows(listOf(ann), false, 0)), session, emptyFlow(),
        ).people.first()
        assertEquals(AccountLoad.Ready(OwnerLine("Ann Boss", isYou = false)), people.owner)
        assertEquals(AccountLoad.Loading, people.roleCounts)
    }
}
