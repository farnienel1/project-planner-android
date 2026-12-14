package us.projectplanner.android.data

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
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
    private val reader = object : DocumentReader {
        override suspend fun serverThenCache(path: String): DocumentRead { orgReads += path; return orgDocument }
        override suspend fun serverOnly(path: String): DocumentRead = serverThenCache(path)
    }
    private val queried = mutableListOf<String>()
    private var usersAnswer: QueryRead = QueryRead.Found(listOf("u7" to mapOf("name" to "Ann Lee"), "u8" to mapOf("name" to "Bo Diaz")))
    private val query = OrganizationUsersQuery { org -> queried += org; usersAnswer }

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
}
