package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.StoredDocument

/**
 * The live roster every page reads ([listenRoster]; known issue #594, RULEBOOK §1 "Anchored people"): somebody in two
 * companies who opened the other one last is still on this company's list. And the names kept of deleted people
 * ([OrganizationData.formerPeople]; known issue #572).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RosterPeopleTest {
    private class Listener : PlannedListener {
        val users = MutableStateFlow<PlannedRows?>(null)
        val organization = MutableStateFlow<PlannedRows?>(null)
        /** `users/{id}` by id, as the server answers; null: not answered yet. */
        val people = MutableStateFlow<PlannedRows?>(null)
        val asked = mutableListOf<List<String>>()
        val collections = mutableListOf<String>()
        var former: Flow<PlannedRows> = emptyFlow()
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> {
            collections += queries.map { (it as PlannedQuery.All).collection }
            return former
        }
        override fun listenUsers(organizationId: String): Flow<PlannedRows> = users.filterNotNull()
        override fun listenOrganization(organizationId: String): Flow<PlannedRows> = organization.filterNotNull()
        override fun listenDocument(path: String): Flow<PlannedRows> = emptyFlow()
        override fun listenPeople(ids: List<String>): Flow<PlannedRows> { asked += ids; return people.filterNotNull() }
    }

    private fun rows(vararg documents: StoredDocument, fromCache: Boolean = false, failed: Int = 0) = PlannedRows(documents.toList(), fromCache, failed)
    private val ada = StoredDocument("ada", figuresObj("organizationId" to "org-1", "email" to "ada@x.test", "dayRate" to 210))
    /** In this company as an operative; an admin of the one they opened last. */
    private val vi = StoredDocument("vi", figuresObj("organizationId" to "org-2", "email" to "vi@x.test", "role" to "admin", "isSuperAdmin" to true, "permissions" to figuresObj("adminAccess" to true)))
    private fun organization(vararg members: Pair<String, String>) =
        rows(StoredDocument("org-1", figuresObj("creatorUserId" to "ada", "members" to JsonObject(members.associate { (id, role) -> id to JsonPrimitive(role) }))))
    private val session = Session("ada", "ada@x.test", "org-1", "TEST", "Europe/London", "admin", JsonObject(emptyMap()), figuresObj("role" to "admin"))
    private val listener = Listener()
    private val engine = ReportEngine(*rosterAnswers)

    private fun TestScope.roster(): List<PlannedRows> {
        val seen = mutableListOf<PlannedRows>()
        backgroundScope.launch { listener.listenRoster(engine, session).collect { seen += it } }
        runCurrent()
        return seen
    }
    private fun ids(rows: PlannedRows) = rows.documents.map { it.id }

    @Test fun somebodyWhoOpenedTheirOtherCompanyLastIsOnTheListAtThisCompanysLevel() = runTest {
        val seen = roster()
        listener.users.value = rows(ada)
        runCurrent()
        assertEquals("the listed people at once", listOf(rows(ada)), seen)
        listener.organization.value = organization("ada" to "admin", "vi" to "operative")
        runCurrent()
        assertEquals(listOf(listOf("vi")), listener.asked)
        assertEquals("a short list is never the whole answer", listOf("ada") to true, ids(seen.last()) to seen.last().fromCache)

        listener.people.value = rows(vi)
        runCurrent()
        assertEquals(listOf("ada", "vi") to false, ids(seen.last()) to seen.last().fromCache)
        assertEquals("a listed person is as stored", ada, seen.last().documents[0])
        val here = seen.last().documents[1].data
        assertEquals("operative", (here["role"] as JsonPrimitive).content)
        assertEquals(JsonPrimitive(false), here["isSuperAdmin"])
        assertEquals("not their level in the other company", JsonPrimitive(false), here.getValue("permissions").jsonObject["adminAccess"])
        assertEquals("nobody's pay is passed to the rule", setOf("id", "organizationId", "email", "formerUserIds"),
            (engine.input("rosterMembersForOrganization").getValue("users") as JsonArray).first().jsonObject.keys)
    }

    /** They open this company again: their document names it, so the list holds them and the read by id stops. */
    @Test fun theyAreNeverListedTwice() = runTest {
        val seen = roster()
        listener.organization.value = organization("vi" to "operative")
        listener.users.value = rows(ada)
        listener.people.value = rows(vi)
        runCurrent()
        assertEquals(listOf("ada", "vi"), ids(seen.last()))
        val home = StoredDocument("vi", JsonObject(vi.data + ("organizationId" to JsonPrimitive("org-1"))))
        listener.users.value = rows(ada, home)
        runCurrent()
        assertEquals(rows(ada, home), seen.last())
        assertTrue(seen.none { ids(it).size != ids(it).distinct().size })
    }

    /** Refused or gone (the server answered, without them): the rest of the company stands and nothing says it is out of date. */
    @Test fun oneTheServerRefusesIsLeftOut() = runTest {
        val seen = roster()
        listener.organization.value = organization("vi" to "operative")
        listener.users.value = rows(ada)
        listener.people.value = rows()
        runCurrent()
        assertEquals(rows(ada), seen.last())
    }

    /** No answer from the rulebook: the listed people, said to be out of date. The organisation document failing: the same list as before. */
    @Test fun noAnswerKeepsTheListedPeople() = runTest {
        engine.answers -= "rosterMembersForOrganization"
        val seen = roster()
        listener.organization.value = rows(fromCache = true, failed = 1)
        listener.users.value = rows(ada)
        runCurrent()
        assertEquals("no organisation document, so nobody to ask about", listOf(rows(ada)), seen)
        listener.organization.value = organization("vi" to "operative")
        runCurrent()
        assertEquals(rows(ada, failed = 1), seen.last())
        assertTrue(listener.asked.isEmpty())

        engine.answers += rosterAnswers.toMap()
        engine.answers -= "organizationLevelFor"
        listener.people.value = rows(vi)
        listener.users.value = rows(ada, StoredDocument("bo", figuresObj("organizationId" to "org-1")))
        runCurrent()
        assertEquals("never at the other company's level", listOf("ada", "bo") to 1, ids(seen.last()) to seen.last().failedSources)
    }

    // MARK: Deleted people

    private fun former(viewerMayBook: Boolean?): ReportEngine = ReportEngine(
        *listOfNotNull(viewerMayBook?.let { may -> "canScheduleOperatives" to { _: JsonArray -> JsonPrimitive(may) } }).toTypedArray(),
        "DELETED_PEOPLE_COLLECTION" to { JsonPrimitive("deletedPeople") },
        "parseFormerPersonDocument" to { args -> if ((args[1] as JsonObject).isEmpty()) JsonNull else JsonObject((args[1] as JsonObject) + ("id" to args[0])) },
    )
    private val jane = StoredDocument("jane", figuresObj("displayName" to "Jane Smith"))
    private fun TestScope.formerOf(engine: ReportEngine): List<List<JsonObject>?> {
        val seen = mutableListOf<List<JsonObject>?>()
        val data = OrganizationData(engine, listener, session, flowOf(null), flowOf(emptyList()), backgroundScope, nowMs = { 1_800_000_000_000 })
        backgroundScope.launch { data.formerPeople.collect { seen += it } }
        runCurrent()
        return seen
    }

    @Test fun staffReadTheNamesKeptOfDeletedPeople() = runTest {
        listener.former = flowOf(rows(jane, StoredDocument("torn", JsonObject(emptyMap()))))
        val named = figuresObj("displayName" to "Jane Smith", "id" to "jane")
        assertEquals("nothing waits for them, and a record nobody can read is left out", listOf(emptyList(), listOf(named)), formerOf(former(true)))
        assertEquals(listOf("deletedPeople"), listener.collections)
    }

    /** The security rules refuse an operative: never asked for. And refused after all: none, and the page goes on. */
    @Test fun nobodyElseAsksForThem() = runTest {
        listener.former = flowOf(rows(jane))
        assertEquals(listOf(emptyList<JsonObject>()), formerOf(former(false)))
        assertEquals(listOf(emptyList<JsonObject>()), formerOf(former(null)))
        assertTrue(listener.collections.isEmpty())
        listener.former = flowOf(rows(fromCache = true, failed = 1))
        assertEquals(listOf(emptyList<JsonObject>()), formerOf(former(true)))
    }

    /** An answer the rulebook could not give is not "nobody was deleted". */
    @Test fun noAnswerIsNotNobody() = runTest {
        listener.former = flowOf(rows(jane))
        assertEquals(null, formerOf(former(true).apply { answers -= "parseFormerPersonDocument" }).last())
    }
}
