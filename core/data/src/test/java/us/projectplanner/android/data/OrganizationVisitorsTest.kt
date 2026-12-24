package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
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
import kotlinx.serialization.json.JsonNull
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
 * Known issue #594: somebody in two companies whose users document names the other one stays on this company's roster
 * (RULEBOOK §1 "Anchored people"), live, with this company's line manager (`memberLineManagers`). What the rulebook
 * answers is canned here; `OrganizationDataTest` and `OrganizationRosterRulesTest` ask the real one.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OrganizationVisitorsTest {
    private fun obj(vararg pairs: Pair<String, String>) = JsonObject(pairs.associate { (k, v) -> k to JsonPrimitive(v) })

    private val answers: Map<String, (JsonArray) -> JsonElement> = mapOf(
        "MEMBER_LINE_MANAGERS_COLLECTION" to { _ -> JsonPrimitive("memberLineManagers") },
        "parseUserDocument" to { a -> JsonObject(a[1].jsonObject + ("id" to a[0])) },
        "rosterMembersForOrganization" to { a ->
            val input = a[0].jsonObject
            val read = input.getValue("users").jsonArray.map { it.jsonObject.text("id") }
            val ids = (input.getValue("members").jsonObject.keys + input.text("creatorUserId")).filterNotNull().distinct()
            JsonObject(mapOf("anchoredIds" to JsonArray(ids.map(::JsonPrimitive)), "unreadIds" to JsonArray((ids - read.toSet()).map(::JsonPrimitive))))
        },
        "organizationLevelFor" to { a ->
            JsonObject(mapOf("level" to (a[0].jsonObject["membersRole"] ?: JsonNull), "isSuperAdmin" to JsonPrimitive(false), "source" to JsonPrimitive("members")))
        },
        "effectivePermissions" to { _ -> obj("canBook" to "no") },
        "parseMemberLineManagerDocuments" to { a -> JsonObject(a[0].jsonArray.associate { it.jsonObject.text("id")!!.lowercase() to it.jsonObject.getValue("data") }) },
        "withOrganizationLineManager" to { a ->
            JsonObject(a[0].jsonObject + ("lineManager" to ((a[1].jsonObject["record"] as? JsonObject)?.get("manager") ?: JsonPrimitive("none"))))
        },
    )

    private class Listener : PlannedListener {
        val users = MutableStateFlow<PlannedRows?>(null)
        val organization = MutableStateFlow<PlannedRows?>(null)
        val lineManagers = MutableStateFlow<PlannedRows?>(null)
        val people = HashMap<String, MutableStateFlow<PlannedRows?>>()
        fun person(id: String) = people.getOrPut("users/$id") { MutableStateFlow(null) }
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> =
            if (queries == listOf(PlannedQuery.All("memberLineManagers"))) lineManagers.filterNotNull() else emptyFlow()
        override fun listenUsers(organizationId: String): Flow<PlannedRows> = users.filterNotNull()
        override fun listenOrganization(organizationId: String): Flow<PlannedRows> = organization.filterNotNull()
        override fun listenDocument(path: String): Flow<PlannedRows> = people.getOrPut(path) { MutableStateFlow(null) }.filterNotNull()
    }

    private val session = Session(
        "ann", "ann@test.example", "org-1", "Acme", "Europe/London", "admin", JsonObject(emptyMap()), JsonObject(emptyMap()), null,
    )
    private val listener = Listener()

    private fun rows(vararg documents: StoredDocument, failed: Int = 0) = PlannedRows(documents.toList(), fromCache = false, failedSources = failed)
    private val ann = StoredDocument("ann", obj("organizationId" to "org-1", "role" to "admin"))
    private val sam = StoredDocument("sam", obj("organizationId" to "org-2", "role" to "admin"))
    private fun company(vararg members: Pair<String, String>) =
        rows(StoredDocument("org-1", JsonObject(mapOf("creatorUserId" to JsonPrimitive("ann"), "members" to obj(*members)))))

    private fun TestScope.seen(engine: CannedEngine = CannedEngine(answers)): List<Any?> {
        val out = mutableListOf<Any?>()
        val org = OrganizationData(engine, listener, session, flowOf(null), flowOf(emptyList()), backgroundScope, nowMs = { 1_800_000_000_000 })
        backgroundScope.launch {
            org.users.collect { live -> out += (live as? Live.Rows)?.items?.map { "${it.text("id")} ${it.text("role")} ${it.text("lineManager")}" } ?: live }
        }
        return out
    }

    @Test fun aVisitorIsOnTheRosterAtTheirLevelAndLineManagerHere() = runTest {
        val seen = seen()
        listener.users.value = rows(ann)
        listener.organization.value = company("ann" to "admin", "sam" to "operative")
        runCurrent()
        assertEquals("the roster does not wait", listOf<Any?>(listOf("ann admin null")), seen)
        listener.person("sam").value = rows(sam)
        runCurrent()
        assertEquals(listOf("ann admin null", "sam operative none"), seen.last())
        // An admin here picks their line manager on another device.
        listener.lineManagers.value = rows(StoredDocument("SAM", obj("manager" to "ann")))
        runCurrent()
        assertEquals(listOf("ann admin null", "sam operative ann"), seen.last())
        // They open this company again: their own document names it, and they are listed once.
        listener.users.value = rows(ann, StoredDocument("sam", obj("organizationId" to "org-1", "role" to "operative")))
        runCurrent()
        assertEquals(listOf("ann admin null", "sam operative null"), seen.last())
    }

    /** The server refuses one, another's account is gone: both left out, the others stay (as web). */
    @Test fun someoneRefusedOrGoneIsLeftOut() = runTest {
        val seen = seen()
        listener.users.value = rows(ann)
        listener.organization.value = company("sam" to "manager", "refused" to "operative", "gone" to "operative")
        listener.person("sam").value = rows(sam)
        listener.person("refused").value = rows(failed = 1)
        listener.person("gone").value = rows()
        runCurrent()
        assertEquals(listOf("ann admin null", "sam manager none"), seen.last())
    }

    @Test fun nobodyVisitingAsksForNobody() = runTest {
        val engine = CannedEngine(answers)
        val seen = seen(engine)
        listener.users.value = rows(ann)
        listener.organization.value = company("ann" to "admin")
        runCurrent()
        assertEquals(listOf<Any?>(listOf("ann admin null")), seen)
        assertEquals(emptySet<String>(), listener.people.keys.toSet())
        assertFalse("withOrganizationLineManager" in engine.calls)
    }

    /** Who is on the roster is not known: never a list that may lack somebody, with nothing said. */
    @Test fun withoutTheRulesTheRosterSaysSo() = runTest {
        val seen = seen(CannedEngine(answers - "rosterMembersForOrganization"))
        listener.users.value = rows(ann)
        listener.organization.value = company("sam" to "operative")
        runCurrent()
        assertEquals(Live.RulesUnavailable, seen.last())
    }
}
