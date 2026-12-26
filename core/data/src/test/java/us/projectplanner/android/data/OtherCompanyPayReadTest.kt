package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.StoredDocument

/**
 * 1.189.0: with private pay off this company's pay profiles are read for the people whose own company is another one, and for
 * nobody else ([visitorsPay]); what the server has not answered for is never said to be all there is.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OtherCompanyPayReadTest {
    private val rules = mapOf<String, (JsonArray) -> JsonElement>(
        "PAY_PROFILES_COLLECTION" to { _ -> JsonPrimitive("payProfiles") },
        "ownCompanyIsAnother" to { a -> a[0].jsonObject.let { JsonPrimitive((it["homeOrganizationId"] ?: JsonNull) !in listOf(JsonNull, it["organizationId"])) } },
        "personPayProfileIds" to { a -> JsonArray(listOf(a[0].jsonObject.getValue("id")) + (a[0].jsonObject["formerUserIds"] as? JsonArray).orEmpty()) },
        "parsePayProfileDocument" to { a -> figuresObj("subjectId" to a[0], "fields" to a[1]) },
    )

    private class Listener : PlannedListener {
        val asked = mutableListOf<PlannedQuery>()
        val answer = MutableStateFlow<PlannedRows?>(null)
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> { asked += queries; return answer.filterNotNull() }
        override fun listenUsers(organizationId: String): Flow<PlannedRows> = emptyFlow()
        override fun listenOrganization(organizationId: String): Flow<PlannedRows> = emptyFlow()
        override fun listenDocument(path: String): Flow<PlannedRows> = emptyFlow()
    }

    private val listener = Listener()
    // Ada's own company is org-3: her row here has the open one, her session her account's.
    private val session = Session("ada", "ada@x.test", "org-1", "Acme", "Europe/London", "admin", JsonObject(emptyMap()), figuresObj("organizationId" to "org-1", "homeOrganizationId" to "org-3"))
    private val ada = figuresObj("id" to "ada", "organizationId" to "org-1")
    private val home = figuresObj("id" to "ollie", "organizationId" to "org-1")
    private val noCompany = figuresObj("id" to "noco")
    private val vi = figuresObj("id" to "vi", "organizationId" to "org-2", "formerUserIds" to listOf("inv-vi"))
    private val record = StoredDocument("vi", figuresObj("dayRate" to 150))
    private val parsed = mapOf("vi" to figuresObj("subjectId" to "vi", "fields" to record.data))

    private fun TestScope.read(people: List<JsonObject>, without: String? = null): List<VisitorsPay> {
        val seen = mutableListOf<VisitorsPay>()
        backgroundScope.launch { visitorsPay(CannedEngine(rules - without.orEmpty()), listener, session, people, waitMs = 1_000).collect { seen += it } }
        runCurrent()
        return seen
    }

    @Test fun onlyTheProfilesOfPeopleOfAnotherCompanyAreRead() = runTest {
        val seen = read(listOf(ada, home, noCompany, vi))
        assertEquals(listOf(PlannedQuery.Documents("payProfiles", listOf("ada", "vi", "inv-vi"))), listener.asked)
        assertEquals(listOf(VisitorsPay.Loading), seen)
        listener.answer.value = PlannedRows(listOf(record), fromCache = false, failedSources = 0)
        runCurrent()
        assertEquals(VisitorsPay.Known(parsed, read = true), seen.last())
    }

    @Test fun withNobodyFromAnotherCompanyNothingIsRead() = runTest {
        assertEquals(listOf(VisitorsPay.Known(emptyMap(), read = true)), read(listOf(home, noCompany)))
        assertEquals(emptyList<PlannedQuery>(), listener.asked)
    }

    /** Offline, failed, or refused for one of them: what is there is used, and nobody is said to have none. */
    @Test fun whatTheServerDidNotAnswerForIsNotCalledRead() = runTest {
        val seen = read(listOf(vi))
        listener.answer.value = PlannedRows(listOf(record), fromCache = true, failedSources = 0)
        runCurrent()
        assertEquals("the server is waited for", listOf(VisitorsPay.Loading), seen)
        advanceTimeBy(1_001)
        runCurrent()
        assertEquals(VisitorsPay.Known(parsed, read = false), seen.last())
        listener.answer.value = PlannedRows(listOf(record), fromCache = false, failedSources = 0)
        runCurrent()
        assertEquals(VisitorsPay.Known(parsed, read = true), seen.last())
        listener.answer.value = PlannedRows(emptyList(), fromCache = false, failedSources = 1)
        runCurrent()
        assertEquals(VisitorsPay.Known(emptyMap(), read = false), seen.last())
        listener.answer.value = PlannedRows(listOf(record), fromCache = false, failedSources = 0, sources = listOf(SourceAnswer.Server, SourceAnswer.Refused))
        runCurrent()
        assertEquals(VisitorsPay.Known(parsed, read = false), seen.last())
    }

    @Test fun noAnswerFromTheRulesIsNeverGuessed() = runTest {
        listener.answer.value = PlannedRows(listOf(record), fromCache = false, failedSources = 0)
        for (missing in rules.keys) assertEquals(missing, VisitorsPay.RulesUnavailable, read(listOf(vi), without = missing).last())
    }
}
