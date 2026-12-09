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

    @Test fun everyCompanyOnceTheOpenOneFirstThenByName() = runTest {
        val rows = (list().load("u1", "orgA", "Zed Build") as MembershipList.Ready).rows
        assertEquals(listOf("orgA", "orgB", "orgC"), rows.map { it.id })
        assertEquals(listOf("Zed Build", "Acme", "Organisation"), rows.map { it.name })
        // A blank `members` entry is not a listing: orgB comes from the creator query, as admin.
        assertEquals(listOf("admin", "admin", "manager"), rows.map { it.role })
        assertEquals(listOf(true, false, true), rows.map { it.subscriptionHasAccess })
        assertEquals("only the home company opens on Android", listOf(true, false, false), rows.map { it.opensOnAndroid })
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
        val rows = (list().known("u1", "orgA", "Zed Build") as MembershipList.Ready).rows
        assertEquals(listOf("orgA"), rows.map { it.id })
        assertEquals("Zed Build", rows.single().name)
    }

    @Test fun withoutARulebookAnswerThereIsNoList() = runTest {
        assertEquals(MembershipList.RulesUnavailable, list(CannedEngine(rules - "hasAccess")).load("u1", "orgA", "Zed Build"))
        assertEquals(MembershipList.RulesUnavailable, list(CannedEngine(rules - "sessionMembershipIds")).load("u1", "orgA", null))
    }
}
