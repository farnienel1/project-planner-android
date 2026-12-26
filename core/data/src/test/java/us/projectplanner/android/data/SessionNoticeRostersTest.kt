package us.projectplanner.android.data

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.offline.OpenSessionReads
import us.projectplanner.android.data.offline.ReplayBookingAccess
import us.projectplanner.android.data.offline.ReplaySessionContext
import us.projectplanner.android.data.write.CannedEngine

/**
 * The roster a leave request's notices use ([SessionNoticeRosters], iOS `holidayRequestTargets`): the open session's own
 * users list when the request is that organisation's and that account's, else that organisation's users read from the
 * server once through `parseUserDocument` in its own zone. Nothing on a failed or empty read.
 */
class SessionNoticeRostersTest {
    private fun text(e: JsonElement?) = (e as? JsonPrimitive)?.takeIf { it.isString }?.content

    /** The zone each `parseUserDocument` was asked with. */
    private val zonesAsked = mutableListOf<String?>()
    private val engine = CannedEngine(mapOf(
        "parseCompanyDetails" to { a -> JsonObject(mapOf("countryCode" to (a[0].jsonObject["country"] ?: JsonPrimitive("GB")))) },
        "organizationTimeZone" to { a -> JsonPrimitive(if (text(a[0]) == "IE") "Europe/Dublin" else "Europe/London") },
        "parseUserDocument" to { a ->
            zonesAsked += text(a[2].jsonObject["timeZone"])
            JsonObject(mapOf("id" to a[0], "displayName" to (a[1].jsonObject["name"] ?: JsonPrimitive(""))))
        },
    ))

    private val context = ReplaySessionContext()
    private var signedIn: String? = "u1"
    private val orgReads = mutableListOf<String>()
    private var orgDocument: DocumentRead = DocumentRead.Found(mapOf("country" to "IE"), fromCache = false)
    private val people = mutableMapOf<String, DocumentRead>()
    private val reader = object : DocumentReader {
        override suspend fun serverThenCache(path: String): DocumentRead { require(path.count { it == '/' } % 2 == 1) { "$path is no document's, as Firestore says" }; orgReads += path; return if (path.startsWith("organizations/") && path.count { it == '/' } == 1) orgDocument else people[path] ?: DocumentRead.Missing }
        override suspend fun serverOnly(path: String): DocumentRead = serverThenCache(path)
    }
    private val queried = mutableListOf<String>()
    private var usersAnswer: QueryRead = QueryRead.Found(listOf("u7" to mapOf("name" to "Ann Lee"), "u8" to mapOf("name" to "Bo Diaz")))
    /** The company's own lists by name; null: not read. */
    private val lists = mutableMapOf<String, List<Pair<String, Map<String, Any?>>>?>()
    private val query = object : OrganizationUsersQuery {
        override suspend fun users(organizationId: String): QueryRead { queried += organizationId; return usersAnswer }
        override suspend fun list(organizationId: String, name: String): QueryRead =
            if (name in lists && lists[name] == null) QueryRead.Failed(IllegalStateException("offline")) else QueryRead.Found(lists[name].orEmpty())
    }

    private fun rosters() = SessionNoticeRosters(engine, context, { signedIn }, reader, query)

    private fun open(org: String, roster: List<JsonObject>?) = context.opened(object : OpenSessionReads {
        override val session = Session(
            uid = "u1", email = null, organizationId = org, organizationName = "Acme", timeZone = "Europe/London",
            permissionLevel = "manager", user = JsonObject(emptyMap()), userDocument = JsonObject(emptyMap()),
        )
        override suspend fun bookingAccess(): ReplayBookingAccess? = null
        override suspend fun linkedRowInputs(): LinkedRowInputs? = null
        override suspend fun roster(): List<JsonObject>? = roster
    })

    private val sessionRoster = listOf(JsonObject(mapOf("id" to JsonPrimitive("u9"))))

    @Test fun theOpenSessionsRosterIsUsedForItsOwnOrganisation() = runTest {
        open("o1", sessionRoster)
        assertEquals(sessionRoster, rosters().roster(" O1 "))
        assertTrue(queried.isEmpty())
        assertTrue(orgReads.isEmpty())
    }

    @Test fun anotherOrganisationIsReadFromTheServerInItsOwnZone() = runTest {
        open("o1", sessionRoster)
        val roster = rosters().roster("o2")!!
        assertEquals(listOf("u7", "u8"), roster.map { it["id"]!!.jsonPrimitive.content })
        assertEquals(listOf("organizations/o2"), orgReads)
        assertEquals(listOf("o2"), queried)
        assertEquals(listOf("Europe/Dublin", "Europe/Dublin"), zonesAsked)
    }

    @Test fun anotherAccountNeverReadsTheOpenSessionsRoster() = runTest {
        open("o1", sessionRoster)
        signedIn = "u2"
        assertEquals(2, rosters().roster("o1")!!.size)
        assertEquals(listOf("o1"), queried)
    }

    @Test fun anEmptySessionRosterFallsBackToTheServer() = runTest {
        open("o1", emptyList())
        assertEquals(2, rosters().roster("o1")!!.size)
    }

    @Test fun aFailedOrEmptyReadGivesNoRoster() = runTest {
        usersAnswer = QueryRead.Failed(IllegalStateException("offline"))
        assertNull(rosters().roster("o2"))
        usersAnswer = QueryRead.Found(emptyList())
        assertNull(rosters().roster("o2"))
    }

    @Test fun aPathLikeOrganisationIdIsNeverRead() = runTest {
        assertNull(rosters().roster("o1/users"))
        assertNull(rosters().roster("  "))
        assertTrue(queried.isEmpty())
        assertTrue(orgReads.isEmpty())
    }

    private val visitorAnswers: Map<String, (JsonArray) -> JsonElement> = engine.answers + rosterAnswers.toMap() + mapOf(
        "parseUserDocument" to { a -> JsonObject(a[1].jsonObject + ("id" to a[0])) },
        "memberLineManagerPath" to { a -> JsonPrimitive("organizations/${text(a[0])}/memberLineManagers/${text(a[1])}") },
        "parseMemberLineManagerDocuments" to { a -> JsonObject(a[0].jsonArray.associate { text(it.jsonObject["id"])!! to it.jsonObject.getValue("data") }) },
        "withOrganizationLineManager" to { a -> JsonObject(a[0].jsonObject + ("lineManager" to ((a[1].jsonObject["record"] as? JsonObject)?.get("manager") ?: JsonPrimitive("none")))) },
    )

    /**
     * 1.191.0: whether a member is told goes by whether they are active in this company (`isActiveHere`), never by their own one: by
     * their membership here, or without one by this company's own entries. Not known: left out.
     */
    @Test fun aVisitorIsActiveAsThisCompanyHasThem() = runTest {
        orgDocument = DocumentRead.Found(mapOf("country" to "IE", "members" to mapOf("v1" to "manager", "v2" to "manager", "v3" to "manager")), fromCache = false)
        // Off at home, on here; the other way round; and one with no word of it anywhere here.
        for ((id, atHome) in listOf("v1" to false, "v2" to true, "v3" to false)) people["users/$id"] = DocumentRead.Found(mapOf("organizationId" to "o9", "isActive" to atHome), fromCache = false)
        suspend fun active() = SessionNoticeRosters(CannedEngine(visitorAnswers), context, { signedIn }, reader, query).roster("o2")!!
            .filter { text(it["id"])!!.startsWith("v") }.associate { text(it["id"]) to it["isActive"]!!.jsonPrimitive.boolean }
        val expected = mapOf<String?, Boolean>("v1" to true, "v2" to false, "v3" to true)
        for ((id, here) in listOf("v1" to true, "v2" to false)) people["users/$id/orgMemberships/o2"] = DocumentRead.Found(mapOf("role" to "manager", "accountActive" to here), fromCache = false)
        assertEquals(expected, active())

        for (id in listOf("v1", "v2", "v3")) people.remove("users/$id/orgMemberships/o2")
        lists["managers"] = listOf("mg1" to mapOf("userId" to "v1", "isActive" to true), "mg2" to mapOf("userId" to "v2", "isActive" to false))
        assertEquals(expected, active())
        lists["managers"] = null
        assertEquals("the entries are not read", emptyMap<String?, Boolean>(), active())
        for (id in listOf("v1", "v3")) people["users/$id/orgMemberships/o2"] = DocumentRead.Found(mapOf("accountActive" to true), fromCache = false)
        people["users/v2/orgMemberships/o2"] = DocumentRead.Failed(IllegalStateException("offline"))
        assertEquals("one is not known: the others are still told", mapOf<String?, Boolean>("v1" to true, "v3" to true), active())
    }

    /** Known issue #594: an approver whose own document names their other company is told too, as this company has them. */
    @Test fun aVisitingMemberIsOnTheServersRoster() = runTest {
        orgDocument = DocumentRead.Found(mapOf("country" to "IE", "members" to mapOf("u7" to "admin", "v1" to "manager", "gone" to "operative", "off" to "operative", "not/anId" to "operative")), fromCache = false)
        people["users/v1"] = DocumentRead.Found(mapOf("name" to "Vi Vale", "organizationId" to "o9", "role" to "operative", "employmentType" to "paye", "dayRate" to 999), fromCache = false)
        people["users/off"] = DocumentRead.Failed(IllegalStateException("refused"))
        people["organizations/o2/memberLineManagers/v1"] = DocumentRead.Found(mapOf("manager" to "u7"), fromCache = false)
        val answers = visitorAnswers
        val roster = SessionNoticeRosters(CannedEngine(answers), context, { signedIn }, reader, query).roster("o2")!!
        assertEquals(listOf("u7", "u8", "v1"), roster.map { text(it["id"]) })
        assertEquals("manager" to "u7", text(roster.last()["role"]) to text(roster.last()["lineManager"]))
        assertEquals("their other company's pay is not read here", listOf(null, null), listOf(roster.last()["employmentType"], roster.last()["dayRate"]))
        // Who is on the roster is not known: nobody is told, rather than some of them. Nor is anyone's other pay used.
        for (missing in listOf("rosterMembersForOrganization", "organizationPayPerson")) {
            assertNull(missing, SessionNoticeRosters(CannedEngine(answers - missing), context, { signedIn }, reader, query).roster("o2"))
        }
    }
}
