package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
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
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.text

/**
 * 1.199.0 (§11): Vi's own company is another one, and her Operatives entry here is only on the email this company gave her.
 * It is found by the company's email claims, and she gets no second one. The rules are canned from their source
 * (`operativeRowGiver`); the real ones: `QualificationsRulesTest`, `PeopleDataTest`, `MaterialsDataTest` on the emulator.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CompanyClaimsTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject
    private fun s(value: String) = JsonPrimitive(value)
    private fun key(value: String?) = value.orEmpty().trim().lowercase()
    private val create = "create"

    /** Whose [row] is by the [claims], as `operativeRowGiver`: not an entry that is linked to somebody else, nor the email of another account. */
    private fun giver(row: JsonObject, claims: JsonElement?, users: JsonArray): String {
        val claimed = key((claims as? JsonObject)?.text(key(row.text("email"))))
        val link = key(row.text("linkedUserId"))
        val others = users.map { it.jsonObject }.any { key(it.text("email")) == key(row.text("email")) && key(it.text("id")) != claimed }
        return if ((link.isNotEmpty() && link != claimed) || others) "" else claimed
    }

    private val engine = CannedEngine(mapOf(
        "securitySwitchOn" to { _ -> JsonPrimitive(false) },
        "parseUserDocument" to { a -> JsonObject(a[1].jsonObject + ("id" to a[0])) },
        "parseOperativeDocument" to { a -> JsonObject(a[1].jsonObject + ("id" to a[0])) },
        "parseUserEmailClaim" to { a -> a[0].jsonObject["userId"] ?: JsonNull },
        "qualificationRowPlan" to { a ->
            val input = a[0].jsonObject
            val person = input.getValue("person").jsonObject
            val rows = input.getValue("operatives").jsonArray.map { it.jsonObject }
            val operative = input.text("viewerLevel") == "operative"
            val row = rows.firstOrNull { key(it.text("email")) == key(person.text("email")) }
                ?: rows.firstOrNull { !operative && giver(it, input["emailClaims"], input.getValue("users").jsonArray) == key(person.text("id")) }
            JsonObject(mapOf(
                "decision" to s(if (row == null) create else "existing"), "rowId" to s((row ?: person).text("id")!!),
                "viewerMayCreate" to JsonPrimitive(!operative), "message" to if (row == null && operative) s("Ask an admin.") else JsonNull,
            ))
        },
        "operativeRowDuplicateOf" to { a ->
            duplicatesAsked += a[0].jsonObject["companyEmailClaims"] ?: JsonNull
            JsonNull
        },
        "OPERATIVE_ROWS_NOT_LOADED_MESSAGE" to { _ -> s("Still loading.") },
        "rosterPeople" to { a -> JsonObject(mapOf("people" to a[0])) },
        "operativeRowsForPerson" to { a ->
            val input = a[0].jsonObject
            val person = input.getValue("person").jsonObject
            JsonArray(input.getValue("operatives").jsonArray.filter {
                key(it.jsonObject.text("email")) == key(person.text("email")) || giver(it.jsonObject, input["emailClaims"], input.getValue("roster").jsonArray) == key(person.text("id"))
            })
        },
        "personQualifications" to { a -> JsonArray(a[0].jsonObject.getValue("rows").jsonArray.flatMap { (it.jsonObject["qualifications"] as? JsonArray).orEmpty() }) },
        // The profile summary.
        "ownCompanyIsAnother" to { _ -> JsonPrimitive(false) },
        "payKeptInCompanyProfile" to { _ -> JsonPrimitive(false) },
        "canViewPersonPay" to { _ -> JsonPrimitive(false) },
        "userLevelLabel" to { _ -> s("Operative") },
        "ghostBadgeLabel" to { _ -> s("") },
        "rosterSegment" to { _ -> s("active") },
        "staffTradeLabel" to { _ -> s("—") },
        "lineManagerSummary" to { _ -> json("""{"label":"None"}""") },
        "safeExternalUrl" to { _ -> JsonNull },
    ))
    private val duplicatesAsked = mutableListOf<JsonElement>()

    private inner class Listener(val claims: MutableStateFlow<PlannedRows>) : PlannedListener {
        /** How often the claims were listened to. */
        var heard = 0
        val operatives = MutableStateFlow(server(StoredDocument("op1", json("""{"email":"vi@here.test","qualifications":[{"id":"cscs","name":"CSCS"}]}"""))))
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> = when (queries.single().collection) {
            "userEmails" -> claims.onStart { heard++ }
            "operatives" -> operatives
            else -> flowOf(server())
        }
        override fun listenUsers(organizationId: String): Flow<PlannedRows> = flowOf(server(
            StoredDocument("ann", json("""{"email":"ann@here.test"}""")),
            StoredDocument("vi", json("""{"email":"vi@home.test"}""")),
        ))
        override fun listenOrganization(organizationId: String): Flow<PlannedRows> = flowOf(server())
        override fun listenDocument(path: String): Flow<PlannedRows> = flowOf(server())
    }

    private fun server(vararg rows: StoredDocument) = PlannedRows(rows.toList(), fromCache = false, failedSources = 0)
    private val unread = PlannedRows(emptyList(), fromCache = true, failedSources = 0)
    private val failed = PlannedRows(emptyList(), fromCache = true, failedSources = 1, serverAnswered = true)
    private fun claim(email: String, userId: String) = StoredDocument(email, JsonObject(mapOf("userId" to s(userId))))
    private val hers = server(claim("vi@here.test", "vi"), claim("ann@here.test", "ann"))

    private fun session(level: String = "admin") = Session("ann", "ann@here.test", "org-1", "TEST", "Europe/London", level, json("""{"id":"ann","email":"ann@here.test"}"""), JsonObject(emptyMap()))
    private fun TestScope.organization(listener: Listener, session: Session = session()) = OrganizationData(engine, listener, session, flowOf(null), flowOf(emptyList()), backgroundScope)

    /** What [who]'s page says, each time it says something else. */
    private fun TestScope.page(listener: Listener, who: String = "vi", session: Session = session()): List<MyQualifications> {
        val out = mutableListOf<MyQualifications>()
        val data = MyQualificationsData(engine, organization(listener, session), session, who)
        backgroundScope.launch { data.state.collect { state -> (state as? ReadState.Ready)?.let { out += it.value } } }
        runCurrent()
        return out
    }

    @Test fun aVisitorsEntryOnTheEmailUsedHereOpensAndNoSecondOneIsMade() = runTest {
        val listener = Listener(MutableStateFlow(unread))
        val seen = page(listener)
        assertEquals("the page does not wait, and offers no new entry yet", listOf<MyQualifications>(MyQualifications.NotLinked("Still loading.", loading = true)), seen)
        listener.claims.value = hers
        runCurrent()
        val listed = seen.last() as MyQualifications.Listed
        assertEquals(listOf("op1", null), listOf(listed.operativeId, listed.newRowFor))
        assertEquals(listOf("cscs"), listed.items.map { it.row.text("id") })
        assertTrue("no new entry was ever offered", seen.none { it is MyQualifications.Listed && it.newRowFor != null })
        assertEquals("nor asked about", emptyList<JsonElement>(), duplicatesAsked)
    }

    /** The claims could not be read and are tried again: no new entry in that gap. It comes, or the entry opens, once they are read. */
    @Test fun aReadThatFailedOffersNoNewEntry() = runTest {
        for ((read, opens) in listOf(hers to "op1", server(claim("ann@here.test", "ann")) to "vi")) {
            val listener = Listener(MutableStateFlow(failed))
            val seen = page(listener)
            assertEquals(listOf<MyQualifications>(MyQualifications.NotLinked("Still loading.", loading = true)), seen)
            listener.claims.value = read
            runCurrent()
            assertEquals(opens, (seen.last() as MyQualifications.Listed).operativeId)
        }
    }

    /** The rulebook cannot say whose the claims are: the profile says so, never that there are no qualifications. */
    @Test fun noAnswerOnTheClaimsIsNotNoQualifications() = runTest {
        val mute = CannedEngine(engine.answers - "parseUserEmailClaim")
        val listener = Listener(MutableStateFlow(hers))
        val org = OrganizationData(mute, listener, session(), flowOf(null), flowOf(emptyList()), backgroundScope)
        val people = PeopleData(mute, org, listener, session(), flowOf(PlatformConfigSnapshot(null, fromCache = false, failed = false)), backgroundScope)
        val shown = mutableListOf<PersonState>()
        backgroundScope.launch { people.person("vi").collect { shown += it } }
        runCurrent()
        assertNull((shown.last() as PersonState.Ready).qualifications)
    }

    /** The check before a new entry is given the claims too. */
    @Test fun aNewEntryIsCheckedAgainstTheClaims() = runTest {
        val listener = Listener(MutableStateFlow(server(claim("ann@here.test", "ann"))))
        assertEquals("vi", (page(listener).last() as MyQualifications.Listed).newRowFor?.text("id"))
        assertEquals(listOf<JsonElement>(json("""{"ann@here.test":"ann"}""")), duplicatesAsked)
    }

    /** An entry that names a colleague, or stands on a colleague's own email, is never hers, whatever an old claim says. */
    @Test fun aColleaguesOwnEntryIsNeverGivenAway() = runTest {
        for (entry in listOf("""{"email":"vi@here.test","linkedUserId":"kim"}""", """{"email":"ann@here.test"}""")) {
            val listener = Listener(MutableStateFlow(server(claim("vi@here.test", "vi"), claim("ann@here.test", "vi"))))
            listener.operatives.value = server(StoredDocument("op1", json(entry)))
            val listed = page(listener).last() as MyQualifications.Listed
            assertEquals(entry, listOf("vi", "vi"), listOf(listed.operativeId, listed.newRowFor?.text("id")))
        }
    }

    /** Somebody whose entry was found already never waits for the claims. */
    @Test fun anEntryFoundByTheAccountsEmailOpensAtOnce() = runTest {
        val listener = Listener(MutableStateFlow(unread))
        listener.operatives.value = server(StoredDocument("op2", json("""{"email":"vi@home.test"}""")))
        assertEquals(listOf("op2"), page(listener).map { (it as MyQualifications.Listed).operativeId })
    }

    /** An operative is sent to an admin with or without them, so their phone does not ask for them. */
    @Test fun anOperativesPhoneDoesNotAskForTheClaims() = runTest {
        val listener = Listener(MutableStateFlow(hers))
        listener.operatives.value = server()
        assertEquals(MyQualifications.NotLinked("Ask an admin."), page(listener, who = "ann", session = session("operative")).last())
        assertEquals(0, listener.heard)
    }

    /** A later read that fails, or starts again after a while in the background, never makes the entry look as if there were none. */
    @Test fun whatWasReadStays() = runTest {
        val listener = Listener(MutableStateFlow(hers))
        val org = organization(listener)
        val read = CompanyClaims.Read(mapOf("vi@here.test" to "vi", "ann@here.test" to "ann"))
        val first = mutableListOf<CompanyClaims>()
        val job = backgroundScope.launch { org.emailClaims.collect { first += it } }
        runCurrent()
        assertEquals(listOf(CompanyClaims.Loading, read), first)
        listener.claims.value = failed
        runCurrent()
        assertEquals(listOf(CompanyClaims.Loading, read), first)
        job.cancel()
        advanceTimeBy(20_000)
        listener.claims.value = unread
        val again = mutableListOf<CompanyClaims>()
        backgroundScope.launch { org.emailClaims.collect { again += it } }
        runCurrent()
        assertEquals(listOf<CompanyClaims>(read), again)
        listener.claims.value = server(claim("vi@here.test", "ann"))
        runCurrent()
        assertEquals("given to somebody else since", mapOf("vi@here.test" to "ann"), again.last().byEmail)
    }

    /** The profile shows the qualifications of the entry that Edit user opens; one listener for the page and the people lists. */
    @Test fun theProfileShowsTheEntrysQualifications() = runTest {
        val listener = Listener(MutableStateFlow(unread))
        val org = organization(listener)
        val people = PeopleData(engine, org, listener, session(), flowOf(PlatformConfigSnapshot(null, fromCache = false, failed = false)), backgroundScope)
        val shown = mutableListOf<PersonState>()
        backgroundScope.launch { people.person("vi").collect { shown += it } }
        backgroundScope.launch { people.rosterLists.collect { } }
        backgroundScope.launch { MyQualificationsData(engine, org, session(), "vi").state.collect { } }
        runCurrent()
        fun names() = (shown.last() as PersonState.Ready).qualifications?.map { it.id }
        assertEquals("the profile does not wait", emptyList<String>(), names())
        listener.claims.value = hers
        runCurrent()
        assertEquals(listOf("cscs"), names())
        assertEquals("one listener", 1, listener.heard)
    }

    /** The filter by qualification on the Operatives list looks at the same entry, and is told who never accepted an invitation. */
    @Test fun theFilterLooksAtTheSameEntry() = runTest {
        val asked = mutableListOf<JsonObject>()
        val rules = engine.answers + ("operativeRowsForPerson" to { a: JsonArray -> asked += a[0].jsonObject; engine.answers.getValue("operativeRowsForPerson")(a) })
        val vi = json("""{"id":"vi","email":"vi@home.test","passwordSet":true}""")
        val invited = json("""{"id":"inv","email":"old@here.test","passwordSet":false,"status":"pending"}""")
        fun live(vararg rows: JsonObject) = Live.Rows(rows.toList(), fromCache = false, failedSources = 0)
        val entry = json("""{"id":"op1","email":"vi@here.test","qualifications":[{"id":"cscs","name":"CSCS"}]}""")
        suspend fun names(claims: Map<String, String>?): JsonElement? =
            (PeopleFinder(CannedEngine(rules), "org-1", vi, null).staffRecords(listOf(vi), live(vi, invited), live(entry), claims) as FilterFacts.Read).byPerson.getValue("vi")["qualificationNames"]
        assertEquals(JsonArray(emptyList()), names(null))
        assertEquals(JsonArray(listOf(s("CSCS"))), names(mapOf("vi@here.test" to "vi")))
        assertEquals(
            listOf(listOf(JsonPrimitive(true), JsonNull), listOf(JsonPrimitive(false), s("pending"))),
            asked.last().getValue("roster").jsonArray.map { listOf(it.jsonObject["passwordSet"], it.jsonObject["status"]) },
        )
    }
}
