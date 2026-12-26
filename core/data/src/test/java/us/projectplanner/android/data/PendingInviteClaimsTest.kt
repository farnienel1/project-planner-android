package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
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
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.text

/**
 * Somebody just invited is pending on the people lists while this phone does not know which emails the company has claimed:
 * its own copy of `userEmails` is empty or short until the server has answered, and that is never "nobody claimed theirs".
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PendingInviteClaimsTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject
    private val none = JsonArray(emptyList())
    private val session = Session("ann", "ann@test.example", "org-1", "TEST", "Europe/London", "admin", json("""{"id":"ann"}"""), JsonObject(emptyMap()))

    /** The third argument of `rosterListFor`, each time it was asked. */
    private val claimsAsked = mutableListOf<JsonElement>()

    private val engine = CannedEngine(mapOf(
        "securitySwitchOn" to { JsonPrimitive(false) },
        "parseUserDocument" to { a -> JsonObject(a[1].jsonObject + ("id" to a[0])) },
        // As the packed rule: a pending invite is listed while the company holds its email, or when that is not known.
        "rosterListFor" to { a ->
            claimsAsked += a[2]
            val claimed = a[2] as? JsonArray
            if (a[0] != JsonPrimitive("operatives")) none
            else JsonArray(a[1].jsonArray.filter { row -> row.jsonObject["pending"] == null || claimed == null || row.jsonObject["email"] in claimed })
        },
        "rosterSegment" to { a -> JsonPrimitive(if (a[0].jsonObject["pending"] == null) "active" else "pending") },
        "ghostBadgeLabel" to { JsonPrimitive("") },
        "staffTradeLabel" to { JsonPrimitive("—") },
        "canManageOperatives" to { JsonPrimitive(true) },
        "usersMissingLineManager" to { none },
        "usersMissingLevel" to { none },
        "USER_MISSING_LEVEL_MESSAGE" to { JsonPrimitive("No level") },
        // Add user.
        "taskViewerRole" to { json("""{"isAdmin":true}""") },
        "parseAnnualLeaveDefaults" to { json("""{"startMonth":1,"daysPerYear":20,"carriesOver":false}""") },
        "leaveYearEndMonth" to { JsonPrimitive(12) },
        "canCreateGhost" to { JsonPrimitive(false) },
        "ghostAccountsEnabled" to { JsonPrimitive(false) },
        "canViewSensitiveProfile" to { JsonPrimitive(true) },
        "canChangePersonPay" to { JsonPrimitive(true) },
        "SENSITIVE_VALUE_MAX" to { JsonPrimitive(20) },
    ))

    private class Listener(val claims: MutableStateFlow<PlannedRows>) : PlannedListener {
        private fun server(vararg rows: StoredDocument) = PlannedRows(rows.toList(), fromCache = false, failedSources = 0, serverAnswered = true)
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> =
            if (queries.singleOrNull()?.collection == "userEmails") claims else flowOf(server())
        override fun listenUsers(organizationId: String): Flow<PlannedRows> = flowOf(server(
            StoredDocument("ann", JsonObject(mapOf("email" to JsonPrimitive("ann@test.example")))),
            StoredDocument("new", JsonObject(mapOf("email" to JsonPrimitive("new@test.example"), "pending" to JsonPrimitive(true)))),
        ))
        override fun listenOrganization(organizationId: String): Flow<PlannedRows> = flowOf(server())
        override fun listenDocument(path: String): Flow<PlannedRows> = flowOf(server())
    }

    private fun claims(serverAnswered: Boolean, vararg emails: String, failed: Int = 0) =
        PlannedRows(emails.map { StoredDocument(it, JsonObject(emptyMap())) }, fromCache = !serverAnswered, failedSources = failed, serverAnswered = serverAnswered)

    private fun TestScope.organization(listener: Listener) = OrganizationData(engine, listener, session, flowOf(null), flowOf(emptyList()), backgroundScope)

    /** Fails without the fix: "new" was not on Pending, nor in its count, until the phone's copy had their email. */
    @Test fun somebodyJustInvitedIsPendingBeforeTheServerHasAnswered() = runTest {
        val listener = Listener(MutableStateFlow(claims(serverAnswered = false, "ann@test.example")))
        val people = PeopleData(engine, organization(listener), listener, session, flowOf(PlatformConfigSnapshot(null, fromCache = false, failed = false)), backgroundScope)
        val shown = mutableListOf<PeopleState>()
        backgroundScope.launch { people.rosterLists.collect { shown += it } }
        runCurrent()
        fun listed() = (shown.last() as PeopleState.Ready).lists.getValue("operatives").map { it.person.text("id") to it.segment }
        val both = listOf("ann" to "active", "new" to "pending")
        assertEquals("the phone's copy only", both, listed())
        assertEquals("not known is said to the rule as not known", setOf<JsonElement>(JsonNull), claimsAsked.toSet())

        listener.claims.value = claims(serverAnswered = true, "ann@test.example", "new@test.example")
        runCurrent()
        assertEquals("the server has their email", both, listed())
        listener.claims.value = claims(serverAnswered = true, "ann@test.example")
        runCurrent()
        assertEquals("an old invite whose email is nobody's", listOf("ann" to "active"), listed())
        listener.claims.value = claims(serverAnswered = false, failed = 1)
        runCurrent()
        assertEquals("the read failed", both, listed())
    }

    /** Add user's "same name" question is asked with the same list. Fails without the fix: the phone's own copy was given as the whole. */
    @Test fun addUserKnowsNoClaimedEmailsBeforeTheServerHasAnswered() = runTest {
        val listener = Listener(MutableStateFlow(claims(serverAnswered = false, "ann@test.example")))
        val seen = mutableListOf<AddUserContextState>()
        backgroundScope.launch { AddUserData(engine, listener, session, organization(listener), flowOf(null)).context().collect { seen += it } }
        runCurrent()
        fun emails() = (seen.last() as AddUserContextState.Ready).context.claimedEmails
        assertNull(emails())
        listener.claims.value = claims(serverAnswered = true, "new@test.example", "ann@test.example")
        runCurrent()
        assertEquals(listOf("ann@test.example", "new@test.example"), emails())
    }
}
