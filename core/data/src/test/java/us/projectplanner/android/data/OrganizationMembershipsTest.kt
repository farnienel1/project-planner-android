package us.projectplanner.android.data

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

/**
 * The Switch organisation list with a stand-in engine. The stand-ins follow web `lib/canonical` (`sessionMembershipIds`,
 * `organizationIdsMatch`, `isHomeOrganization`,
 * `organizationIdFromValue`, `organizationSwitcherRows`, `ORGANIZATION_SWITCHER_TEXT`) for the cases used; the real
 * rulebook is tested on the emulator (core/rulebook OrganizationSwitchRulesTest and OrganizationSwitcherRulesTest,
 * core/data SessionRepositoryTest).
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
        // Web `organizationSwitcherRows` for these cases: role, trial, lock, access by "canceled", open first then by name.
        "organizationSwitcherRows" to { a ->
            val i = a[0].jsonObject
            val uid = text(i["userId"])
            val open = text(i["openOrganizationId"]).lowercase()
            val rows = (i["organizations"] as JsonArray).map { it.jsonObject }.map { org ->
                val id = text(org["organizationId"])
                val data = org["data"] as? JsonObject ?: JsonObject(emptyMap())
                val members = data["members"] as? JsonObject
                val role = listOf(
                    text(members?.get(uid)),
                    if (uid.isNotEmpty() && text(data["creatorUserId"]) == uid) "admin" else "",
                    text((org["membership"] as? JsonObject)?.get("role")),
                ).firstOrNull { it.isNotEmpty() } ?: "member"
                val access = text((data["billing"] as? JsonObject)?.get("status")) != "canceled"
                val blocked = data["trialAccessBlocked"] == JsonPrimitive(true)
                JsonObject(mapOf(
                    "organizationId" to JsonPrimitive(id),
                    "name" to JsonPrimitive(text(data["name"]).ifEmpty { "Organisation" }),
                    "role" to JsonPrimitive(role.replaceFirstChar { it.uppercase() }),
                    "current" to JsonPrimitive(id.lowercase() == open),
                    "isTrial" to JsonPrimitive(data["isTrial"] == JsonPrimitive(true)),
                    "trialAccessBlocked" to JsonPrimitive(blocked),
                    "subscriptionHasAccess" to JsonPrimitive(access),
                    "canEnter" to JsonPrimitive(access && !blocked),
                    "note" to if (access) JsonNull else JsonPrimitive("subscription is not active"),
                ))
            }.sortedWith(compareBy<JsonObject>({ it["current"] != JsonPrimitive(true) }, { text(it["name"]).lowercase() }))
            JsonArray(rows)
        },
        "ORGANIZATION_SWITCHER_TEXT" to { _ ->
            JsonObject(listOf(
                "title" to "Work across teams", "intro" to "Choose…", "sectionHeader" to "Your organisations",
                "empty" to "No organisations found", "emptyHelp" to "If you were invited…",
                "newOrganizationsNote" to "New organisations are set up by your company administrator.",
                "loading" to "Loading organisations…", "trialPill" to "Trial", "lockedPill" to "Locked",
                "current" to "Active", "subscriptionInactive" to "subscription is not active",
            ).associate { (k, v) -> k to JsonPrimitive(v) })
        },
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
    // As the real `createdBy` query (where creatorUserId == uid), the documents carry `creatorUserId`: the rulebook reads the creator role from it.
    private var created: QueryRead = QueryRead.Found(listOf("orgB" to mapOf("name" to "Acme", "creatorUserId" to "u1", "billing" to mapOf("status" to "canceled"))))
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
        // A blank `members` entry is not a listing: orgB comes from the creator query, as admin. Roles are the rulebook's words.
        assertEquals(listOf("Admin", "Admin", "Manager"), rows.map { it.role })
        assertEquals(listOf(true, false, true), rows.map { it.subscriptionHasAccess })
        assertEquals(listOf(true, false, true), rows.map { it.canEnter })
        assertEquals(listOf(null, "subscription is not active", null), rows.map { it.note })
        assertEquals("the rulebook's words come with the list", "Trial", result.text.trialPill)
        assertEquals("only the home company opens on Android", listOf(true, false, false), rows.map { it.opensOnAndroid })
    }

    @Test fun rowsAreInTheRulebooksOrder() = runTest {
        // `organizationSwitcherRows` (P47): the open company first, then by name, whatever order the reads found them in.
        listed = QueryRead.Found(listOf(
            "orgB" to mapOf("name" to "Zulu", "members" to mapOf("u1" to "member")),
            "orgA" to mapOf("name" to "Zed Build", "members" to mapOf("u1" to "admin")),
        ))
        memberships = QueryRead.Found(listOf("orgC" to mapOf("role" to "manager")))
        created = QueryRead.Found(emptyList())
        val rows = (list().load("u1", "orgA", "Zed Build") as MembershipList.Ready).rows
        assertEquals(listOf("orgA", "orgC", "orgB"), rows.map { it.id })
        assertEquals(listOf(true, false, false), rows.map { it.isOpen })
    }

    @Test fun trialAndLockComeFromTheRulebook() = runTest {
        listed = QueryRead.Found(listOf(
            "orgA" to mapOf("name" to "Zed Build", "members" to mapOf("u1" to "admin")),
            "orgT" to mapOf("name" to "Trial Co", "members" to mapOf("u1" to "member"), "isTrial" to true),
            "orgL" to mapOf("name" to "Locked Co", "members" to mapOf("u1" to "member"), "isTrial" to true, "trialAccessBlocked" to true),
        ))
        val rows = (list().load("u1", "orgA", "Zed Build") as MembershipList.Ready).rows.associateBy { it.id }
        assertEquals(true, rows.getValue("orgT").isTrial)
        assertEquals(false, rows.getValue("orgT").trialAccessBlocked)
        assertEquals(true, rows.getValue("orgT").canEnter)
        assertEquals(true, rows.getValue("orgL").trialAccessBlocked)
        assertEquals(false, rows.getValue("orgL").canEnter)
        // The rulebook would let orgT in, but it is not the home company: Android still can't open it (P46, #170).
        assertEquals(false, rows.getValue("orgT").opensOnAndroid)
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
        assertEquals(MembershipList.RulesUnavailable, list(CannedEngine(rules - "organizationSwitcherRows")).load("u1", "orgA", "Zed Build"))
        assertEquals(MembershipList.RulesUnavailable, list(CannedEngine(rules - "ORGANIZATION_SWITCHER_TEXT")).load("u1", "orgA", "Zed Build"))
        assertEquals(MembershipList.RulesUnavailable, list(CannedEngine(rules - "organizationSwitcherRows")).known("u1", "orgA", "Zed Build"))
        assertEquals(MembershipList.RulesUnavailable, list(CannedEngine(rules - "sessionMembershipIds")).load("u1", "orgA", null))
    }
}
