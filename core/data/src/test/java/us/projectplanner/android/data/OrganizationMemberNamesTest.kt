package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.text

/**
 * RULEBOOK §11 "Names per organisation" (`LIVE_COLLECTIONS` `memberNames`): the roster shows each person as this company
 * names them, live. iOS `UserStore.listenToMemberNames`. The names the rule gives are canned as web's `memberNames.ts`
 * answers them; the emulator test `OrganizationDataTest` asks the real one.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OrganizationMemberNamesTest {
    private fun obj(vararg pairs: Pair<String, String>) = JsonObject(pairs.associate { (k, v) -> k to JsonPrimitive(v) })

    private val answers: Map<String, (JsonArray) -> JsonElement> = mapOf(
        "MEMBER_NAMES_COLLECTION" to { _ -> JsonPrimitive("memberNames") },
        "parseUserDocument" to { a -> JsonObject(a[1].jsonObject + ("id" to a[0])) },
        "parseMemberNameDocuments" to { a ->
            JsonObject(a[0].jsonArray.associate { row -> row.jsonObject.text("id")!!.lowercase() to row.jsonObject.getValue("data") })
        },
        "applyMemberNames" to { a ->
            JsonArray(a[0].jsonArray.map { person ->
                val name = a[1].jsonObject[person.jsonObject.text("id")!!.lowercase()] as? JsonObject
                if (name == null) person else JsonObject(person.jsonObject + name)
            })
        },
    )

    private class Listener : PlannedListener {
        override val retryAsks = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
        val users = MutableStateFlow<PlannedRows?>(null)
        val names = MutableStateFlow<PlannedRows?>(null)
        val asked = mutableListOf<String>()
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> {
            asked += queries.map { "$organizationId/${it.collection}" }
            return if (queries == listOf(PlannedQuery.All("memberNames"))) names.filterNotNull() else emptyFlow()
        }
        override fun listenUsers(organizationId: String): Flow<PlannedRows> = users.filterNotNull()
        override fun listenOrganization(organizationId: String): Flow<PlannedRows> = emptyFlow()
        override fun listenDocument(path: String): Flow<PlannedRows> = emptyFlow()
    }

    private val session = Session(
        "ann", "ann@test.example", "org-1", "Acme", "Europe/London", "admin", JsonObject(emptyMap()), JsonObject(emptyMap()), null,
    )
    private val listener = Listener()

    private fun rows(vararg documents: StoredDocument, failed: Int = 0) = PlannedRows(documents.toList(), fromCache = false, failedSources = failed)

    private val roster = rows(StoredDocument("Sam", obj("firstName" to "Samuel")), StoredDocument("ann", obj("firstName" to "Ann")))

    private fun TestScope.seen(engine: CannedEngine): List<Any?> {
        val out = mutableListOf<Any?>()
        val org = OrganizationData(engine, listener, session, flowOf(null), flowOf(emptyList()), backgroundScope, nowMs = { 1_800_000_000_000 })
        backgroundScope.launch { org.users.collect { live -> out += (live as? Live.Rows)?.items?.map { it.text("firstName") } ?: live } }
        return out
    }

    /** Where the names are kept had no answer: a pull or Try again asks it again (known issue #1733). Fails without the fix. */
    @Test fun aPullAsksForTheNamesAgain() = runTest {
        val now = answers.toMutableMap()
        val place = now.remove("MEMBER_NAMES_COLLECTION")!!
        val seen = seen(CannedEngine(now))
        listener.users.value = roster
        listener.names.value = rows(StoredDocument("sam", obj("firstName" to "Sammy")))
        runCurrent()
        assertEquals(listOf("Samuel", "Ann"), seen.last())
        now["MEMBER_NAMES_COLLECTION"] = place
        listener.retryAsks.tryEmit(Unit)
        runCurrent()
        assertEquals(listOf("Sammy", "Ann"), seen.last())
    }

    @Test fun theRosterTakesThisCompanysNamesAsTheyArriveAndChange() = runTest {
        val seen = seen(CannedEngine(answers))
        listener.users.value = roster
        runCurrent()
        assertEquals("the names are not waited for", listOf<Any?>(listOf("Samuel", "Ann")), seen)
        listener.names.value = rows(StoredDocument("sam", obj("firstName" to "Sammy")))
        runCurrent()
        assertEquals(listOf("Sammy", "Ann"), seen.last())
        // Renamed on another device.
        listener.names.value = rows(StoredDocument("sam", obj("firstName" to "Sam")))
        runCurrent()
        assertEquals(listOf("Sam", "Ann"), seen.last())
        assertEquals(listOf("org-1/memberNames"), listener.asked)
    }

    /** No entry, or a read the server refuses: the name on the users document, read once and not again. */
    @Test fun withNoEntriesTheUsersDocumentsNamesStay() = runTest {
        val engine = CannedEngine(answers)
        val seen = seen(engine)
        listener.users.value = roster
        listener.names.value = rows(failed = 1)
        runCurrent()
        listener.names.value = rows()
        runCurrent()
        assertEquals(listOf<Any?>(listOf("Samuel", "Ann")), seen)
        assertFalse("applyMemberNames" in engine.calls)
    }

    /** Entries arrived and the rulebook does not answer: never a name that may be the wrong one. */
    @Test fun anUnansweredNameRuleIsRulesUnavailable() = runTest {
        val seen = seen(CannedEngine(answers - "applyMemberNames"))
        listener.users.value = roster
        listener.names.value = rows(StoredDocument("sam", obj("firstName" to "Sammy")))
        runCurrent()
        assertEquals(Live.RulesUnavailable, seen.last())
    }
}
