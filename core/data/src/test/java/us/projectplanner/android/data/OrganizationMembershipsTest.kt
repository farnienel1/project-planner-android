package us.projectplanner.android.data

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine

/**
 * The Switch organisation list with a stand-in engine. The stand-ins follow web `lib/canonical` (`sessionMembershipIds`,
 * `organizationIdsMatch`, `isHomeOrganization`, `parseOrganizationName`, `displayOrganizationName`,
 * `coalesceOrganizationName`, `hasAccess`, `organizationIdFromValue`) for the cases used; the real rulebook is tested on
 * the emulator (core/rulebook OrganizationSwitchRulesTest, core/data SessionRepositoryTest).
 */
class OrganizationMembershipsTest {
    private fun text(e: JsonElement?): String = (e as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty().trim()

    private val rules: Map<String, (JsonArray) -> JsonElement> = mapOf(
        "organizationIdsMatch" to { a -> JsonPrimitive(text(a[0]).isNotEmpty() && text(a[0]).equals(text(a[1]), ignoreCase = true)) },
        "sessionMembershipIds" to { a ->
            val i = a[0].jsonObject
            val all = (i["discoveredIds"] as JsonArray) + (i["previousIds"] as JsonArray) +
                listOf(i["explicitOrganizationId"], i["rememberedOrganizationId"], i["documentOrganizationId"]).map { it ?: JsonPrimitive("") }
            val out = mutableListOf<String>()
            for (e in all) { val id = text(e); if (id.isNotEmpty() && out.none { it.equals(id, true) }) out += id }
            JsonArray(out.map(::JsonPrimitive))
        },
        "organizationIdFromValue" to { a -> JsonPrimitive(text(a[0]).substringAfterLast('/')) },
        "isHomeOrganization" to { a -> JsonPrimitive(text(a[0].jsonObject["organizationId"]).equals(text(a[1]), true) && text(a[1]).isNotEmpty()) },
        "parseOrganizationName" to { a -> JsonPrimitive(text(a[0].jsonObject["name"])) },
        "displayOrganizationName" to { a -> JsonPrimitive(text(a[0]).ifEmpty { "Organisation" }) },
        "coalesceOrganizationName" to { a -> JsonPrimitive(a.map(::text).firstOrNull { it.isNotEmpty() }.orEmpty()) },
        "hasAccess" to { a -> JsonPrimitive((a[0] as? JsonObject)?.get("status")?.let(::text) != "canceled") },
    )

    private val docs = mutableMapOf<String, DocumentRead>("users/u1" to DocumentRead.Found(mapOf("organizationId" to "orgA"), false))
    private val reader = object : DocumentReader {
        override suspend fun serverThenCache(path: String) = docs[path] ?: DocumentRead.Missing
        override suspend fun serverOnly(path: String) = docs[path] ?: DocumentRead.Missing
    }

    private var listed: QueryRead = QueryRead.Found(listOf(
        "orgA" to mapOf("name" to "Zed Build", "members" to mapOf("u1" to "admin")),
        "orgB" to mapOf("name" to "Acme", "members" to mapOf("u1" to " "), "billing" to mapOf("status" to "canceled")),
    ))
    private var created: QueryRead = QueryRead.Found(listOf("orgB" to mapOf("name" to "Acme", "billing" to mapOf("status" to "canceled"))))
    private var memberships: QueryRead = QueryRead.Found(listOf("orgC" to mapOf("role" to "manager")))
    private val queries = object : MembershipQueries {
        override suspend fun listedIn(uid: String) = listed
        override suspend fun createdBy(uid: String) = created
        override suspend fun memberships(uid: String) = memberships
    }

    private var remembered: String? = null
    private fun list(engine: CannedEngine = CannedEngine(rules)) = OrganizationMemberships(engine, reader, queries, { remembered }) { 0L }

    @Test fun everyCompanyOnce() = runTest {
        val result = list().load("u1", "orgA", "Zed Build") as MembershipList.Ready
        assertEquals("all three reads answered", true, result.complete)
        val rows = result.rows
        assertEquals(listOf("orgA", "orgB", "orgC"), rows.map { it.id })
        assertEquals(listOf("Zed Build", "Acme", "Organisation"), rows.map { it.name })
        // A blank `members` entry is not a listing: orgB comes from the creator query, as admin.
        assertEquals(listOf("admin", "admin", "manager"), rows.map { it.role })
        assertEquals(listOf(true, false, true), rows.map { it.subscriptionHasAccess })
        assertEquals("only the home company opens on Android", listOf(true, false, false), rows.map { it.opensOnAndroid })
    }

    @Test fun rowsKeepTheRulebooksOrder() = runTest {
        // iOS sorts the open company first, then by name, in Swift; that order waits on the rulebook (P47), so Android
        // shows `sessionMembershipIds`' order (here the stand-in's: discovered first, as found).
        listed = QueryRead.Found(listOf(
            "orgB" to mapOf("name" to "Acme", "members" to mapOf("u1" to "member")),
            "orgA" to mapOf("name" to "Zed Build", "members" to mapOf("u1" to "admin")),
        ))
        val rows = (list().load("u1", "orgA", "Zed Build") as MembershipList.Ready).rows
        assertEquals(listOf("orgB", "orgA", "orgC"), rows.map { it.id })
        assertEquals(listOf(false, true, false), rows.map { it.isOpen })
    }

    @Test fun aFailedReadMarksTheListIncomplete() = runTest {
        created = QueryRead.Failed(IllegalStateException("took longer than 8s"))
        val result = list().load("u1", "orgA", "Zed Build") as MembershipList.Ready
        assertEquals(false, result.complete)
        assertEquals(MembershipIds(result.rows.map { it.id }, complete = false), list().membershipIds(session()))
    }

    @Test fun theThreeReadsRunTogether() = runTest {
        // Each read waits until all three have started: run one after another, this would never finish.
        val started = kotlinx.coroutines.CompletableDeferred<Unit>()
        var count = 0
        suspend fun read(result: QueryRead): QueryRead {
            if (++count == 3) started.complete(Unit)
            started.await()
            return result
        }
        val (l, c, m) = Triple(listed, created, memberships)
        val parallel = object : MembershipQueries {
            override suspend fun listedIn(uid: String) = read(l)
            override suspend fun createdBy(uid: String) = read(c)
            override suspend fun memberships(uid: String) = read(m)
        }
        val result = OrganizationMemberships(CannedEngine(rules), reader, parallel, { remembered }) { 0L }
            .load("u1", "orgA", "Zed Build") as MembershipList.Ready
        assertEquals(listOf("orgA", "orgB", "orgC"), result.rows.map { it.id })
    }

    @Test fun aGateOffersASwitchOnlyToACompanyAndroidCanOpen() = runTest {
        val source = list()
        val all = source.load("u1", "orgB", null) as MembershipList.Ready
        // On orgB's gate: orgA is the home company, so it can be opened.
        assertEquals(true, source.hasAnotherToOpen(all, "orgB"))
        // On orgA's gate: orgB and orgC are other companies, which Android can't open yet (P46).
        assertEquals(false, source.hasAnotherToOpen(all, "ORGA"))
        // An unreadable account leaves opening undecided: such a row still counts (the switch check decides).
        docs["users/u1"] = DocumentRead.Failed(IllegalStateException("offline"))
        val undecided = source.load("u1", "orgA", null) as MembershipList.Ready
        assertEquals(true, source.hasAnotherToOpen(undecided, "orgA"))
    }

    @Test fun aFailedScanKeepsTheCompaniesThePhoneKnows() = runTest {
        listed = QueryRead.Failed(IllegalStateException("offline"))
        created = QueryRead.Failed(IllegalStateException("offline"))
        memberships = QueryRead.Failed(IllegalStateException("offline"))
        remembered = "orgR"
        val rows = (list().load("u1", "orgA", "Zed Build") as MembershipList.Ready).rows
        assertEquals(setOf("orgA", "orgR"), rows.map { it.id }.toSet())
        assertEquals("Zed Build", rows.first { it.id == "orgA" }.name)
    }

    @Test fun anUnreadableAccountLeavesOpeningUndecided() = runTest {
        docs["users/u1"] = DocumentRead.Failed(IllegalStateException("offline"))
        val rows = (list().load("u1", "orgA", "Zed Build") as MembershipList.Ready).rows
        assertEquals(listOf<Boolean?>(null, null, null), rows.map { it.opensOnAndroid })
    }

    @Test fun theKnownCompaniesPaintWithoutTheScan() = runTest {
        remembered = "orgA"
        val known = list().known("u1", "orgA", "Zed Build") as MembershipList.Ready
        assertEquals(listOf("orgA"), known.rows.map { it.id })
        assertEquals("Zed Build", known.rows.single().name)
        assertEquals("nothing was scanned", false, known.complete)
    }

    private fun session() = Session(
        uid = "u1",
        email = null,
        organizationId = "orgA",
        organizationName = "Zed Build",
        timeZone = "Europe/London",
        permissionLevel = "admin",
        user = JsonObject(emptyMap()),
        userDocument = JsonObject(emptyMap()),
    )

    @Test fun theKnownCompaniesWithoutARulebookAnswerAreNoList() = runTest {
        // No fall back to the companies already known: without `sessionMembershipIds` there is no answer.
        assertEquals(MembershipList.RulesUnavailable, list(CannedEngine(rules - "sessionMembershipIds")).known("u1", "orgA", "Zed Build"))
    }

    @Test fun withoutARulebookAnswerThereIsNoList() = runTest {
        assertEquals(MembershipList.RulesUnavailable, list(CannedEngine(rules - "hasAccess")).load("u1", "orgA", "Zed Build"))
        assertEquals(MembershipList.RulesUnavailable, list(CannedEngine(rules - "sessionMembershipIds")).load("u1", "orgA", null))
    }
}
