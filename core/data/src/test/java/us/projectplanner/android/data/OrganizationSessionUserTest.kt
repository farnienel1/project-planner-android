package us.projectplanner.android.data

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine

/**
 * Opening a company that is not the person's home one (P46) with a stand-in engine. The stand-in profile echoes what it
 * was given, so these tests check what is read and passed and how the answer reaches the session; the rule itself
 * (`organizationSessionProfile`) is the packed rulebook's, tested on the emulator (core/rulebook
 * OrganizationSessionRulesTest, core/data SessionRepositoryTest).
 */
class OrganizationSessionUserTest {
    private val inputs = mutableListOf<JsonObject>()

    private val profile = JsonObject(mapOf(
        "organizationId" to JsonPrimitive("orgB"),
        "home" to JsonPrimitive(false),
        "level" to JsonPrimitive("manager"),
        "isSuperAdmin" to JsonPrimitive(false),
        "isActive" to JsonPrimitive(true),
        "source" to JsonPrimitive("membership"),
        "permissions" to JsonObject(mapOf("manager" to JsonPrimitive(true), "adminAccess" to JsonPrimitive(false))),
        "annualLeaveSelfBook" to JsonPrimitive(true),
        "timesheetSelfSign" to JsonPrimitive(false),
        "assignedManagerUserIds" to JsonArray(listOf(JsonPrimitive("boss"))),
        "assignedManagerUserId" to JsonPrimitive("boss"),
        "hasNoLineManager" to JsonPrimitive(false),
    ))

    private var answer: JsonElement = profile

    private val rules: Map<String, (JsonArray) -> JsonElement> = mapOf(
        "memberLineManagerPath" to { a ->
            JsonPrimitive("organizations/${(a[0] as JsonPrimitive).content}/memberLineManagers/${(a[1] as JsonPrimitive).content}")
        },
        "organizationSessionProfile" to { a -> inputs += a[0].jsonObject; answer },
        // Web `permissionLevelOf` and `taskViewerRole` for the fields used here.
        "permissionLevelOf" to { a -> JsonPrimitive(level(a[0].jsonObject)) },
        "taskViewerRole" to { a ->
            val u = a[0].jsonObject
            val admin = level(u) == "admin"
            val superAdmin = admin && (u["organizationSuperAdmin"] == JsonPrimitive(true) ||
                (u["organizationSuperAdmin"] != JsonPrimitive(false) && u["isSuperAdmin"] == JsonPrimitive(true)))
            JsonObject(mapOf("isSuperAdmin" to JsonPrimitive(superAdmin), "isAdmin" to JsonPrimitive(admin)))
        },
    )

    private fun level(u: JsonObject): String {
        val role = (u["role"] as? JsonPrimitive)?.content.orEmpty().lowercase()
        return when {
            u["isSuperAdmin"] == JsonPrimitive(true) || u["adminAccess"] == JsonPrimitive(true) || role == "admin" -> "admin"
            u["operativeMode"] == JsonPrimitive(true) || role == "operative" -> "operative"
            else -> "manager"
        }
    }

    private val docs = mutableMapOf<String, DocumentRead>()
    private val reader = object : DocumentReader {
        override suspend fun serverThenCache(path: String) = docs[path] ?: DocumentRead.Missing
        override suspend fun serverOnly(path: String) = docs[path] ?: DocumentRead.Missing
    }

    private val home = JsonObject(mapOf(
        "organizationId" to JsonPrimitive("orgA"),
        "displayName" to JsonPrimitive("Alice"),
        "role" to JsonPrimitive("admin"),
        "adminAccess" to JsonPrimitive(true),
        "isSuperAdmin" to JsonPrimitive(true),
        "assignedManagerUserId" to JsonPrimitive("home-boss"),
        "permissions" to JsonObject(mapOf("isSuperAdmin" to JsonPrimitive(true))),
        "policyAccepted" to JsonPrimitive(true),
    ))
    private val orgB = mapOf<String, Any?>("name" to "Bob's Co", "members" to mapOf("u1" to "manager"), "creatorUserId" to "bob")

    private fun user(engine: CannedEngine = CannedEngine(rules)) = OrganizationSessionUser(engine, reader)

    @Test fun theProfileIsAskedWithTheMembershipTheMembersEntryAndTheLineManagerRecord() = runTest {
        docs["users/u1/orgMemberships/orgB"] = DocumentRead.Found(mapOf("role" to "manager"), fromCache = false)
        docs["organizations/orgB/memberLineManagers/u1"] = DocumentRead.Found(mapOf("assignedManagerUserIds" to listOf("boss")), fromCache = true)
        val ready = user().load("u1", "orgB", home, orgB) as OrganizationSessionUser.Result.Ready
        val input = inputs.single()
        assertEquals(JsonPrimitive("orgB"), input["organizationId"])
        assertEquals(JsonPrimitive("u1"), input["userId"])
        assertEquals(home, input["user"])
        assertEquals(JsonPrimitive("manager"), input["membership"]!!.jsonObject["role"])
        assertEquals(JsonPrimitive("manager"), input["membersRole"])
        assertEquals(JsonPrimitive("bob"), input["creatorUserId"])
        assertEquals(JsonArray(listOf(JsonPrimitive("boss"))), input["lineManagerRecord"]!!.jsonObject["assignedManagerUserIds"])
        assertEquals("manager", ready.profile.level)
    }

    @Test fun theSessionDocumentCarriesTheProfileNotTheHomeCompanysRights() = runTest {
        val doc = (user().load("u1", "orgB", home, orgB) as OrganizationSessionUser.Result.Ready).userDocument
        assertEquals(JsonPrimitive("orgB"), doc["organizationId"])
        assertEquals(JsonPrimitive("manager"), doc["role"])
        assertEquals(JsonPrimitive(false), doc["adminAccess"])
        assertEquals(JsonPrimitive(true), doc["manager"])
        assertEquals(JsonPrimitive(false), doc["isSuperAdmin"])
        assertEquals(JsonPrimitive(false), doc["organizationSuperAdmin"])
        assertEquals(JsonPrimitive(true), doc["isActive"])
        assertEquals(JsonPrimitive(true), doc["annualLeaveSelfBook"])
        assertEquals(JsonPrimitive(false), doc["timesheetSelfSign"])
        // The nested map is the profile's too: the home company's nested isSuperAdmin is gone.
        assertNull(doc["permissions"]!!.jsonObject["isSuperAdmin"])
        assertEquals(JsonPrimitive(true), doc["permissions"]!!.jsonObject["manager"])
        assertEquals(JsonPrimitive("boss"), doc["assignedManagerUserId"])
        // The person's own fields stay.
        assertEquals(JsonPrimitive("Alice"), doc["displayName"])
        assertEquals(JsonPrimitive(true), doc["policyAccepted"])
    }

    @Test fun noLineManagerHereDropsTheHomeCompanysOne() = runTest {
        answer = JsonObject(profile + mapOf("assignedManagerUserIds" to JsonArray(emptyList()), "assignedManagerUserId" to JsonNull))
        val doc = (user().load("u1", "orgB", home, orgB) as OrganizationSessionUser.Result.Ready).userDocument
        assertNull(doc["assignedManagerUserId"])
        assertEquals(JsonArray(emptyList()), doc["assignedManagerUserIds"])
    }

    @Test fun noMembershipAndNoRecordAreSentAsNone() = runTest {
        docs["organizations/orgB/memberLineManagers/u1"] = DocumentRead.Failed(IllegalStateException("offline"))
        user().load("u1", "orgB", home, mapOf("name" to "Bob's Co"))
        val input = inputs.single()
        assertEquals(JsonNull, input["membership"])
        assertEquals("a failed record read is no record, as iOS", JsonNull, input["lineManagerRecord"])
        assertEquals(JsonNull, input["membersRole"])
        assertEquals(JsonNull, input["creatorUserId"])
    }

    @Test fun anUnreadableMembershipOpensNothing() = runTest {
        docs["users/u1/orgMemberships/orgB"] = DocumentRead.Failed(IllegalStateException("offline, nothing cached"))
        assertEquals(OrganizationSessionUser.Result.Unreadable, user().load("u1", "orgB", home, orgB))
        assertEquals("the home company's rights are never used instead", 0, inputs.size)
    }

    @Test fun aMembershipWhoseRoleAndTogglesDisagreeOpensNothing() = runTest {
        // Review H1: role "manager" with `adminAccess` on. The profile says manager; `permissionLevelOf` of the session
        // document says admin. Screens would disagree, so nothing opens.
        answer = JsonObject(profile + mapOf("permissions" to JsonObject(mapOf("manager" to JsonPrimitive(true), "adminAccess" to JsonPrimitive(true)))))
        assertEquals(OrganizationSessionUser.Result.RulesUnavailable, user().load("u1", "orgB", home, orgB))
        // A super admin the profile does not call one (or the other way round) is refused the same way.
        answer = JsonObject(profile + mapOf("level" to JsonPrimitive("admin"), "isSuperAdmin" to JsonPrimitive(false)))
        assertEquals(OrganizationSessionUser.Result.Ready::class, user().load("u1", "orgB", home, orgB)::class)
        answer = JsonObject(profile + mapOf("isSuperAdmin" to JsonPrimitive(true)))
        assertEquals(OrganizationSessionUser.Result.RulesUnavailable, user().load("u1", "orgB", home, orgB))
    }

    @Test fun withoutARulebookAnswerNothingOpens() = runTest {
        assertEquals(OrganizationSessionUser.Result.RulesUnavailable, user(CannedEngine(rules - "organizationSessionProfile")).load("u1", "orgB", home, orgB))
        assertEquals(OrganizationSessionUser.Result.RulesUnavailable, user(CannedEngine(rules - "memberLineManagerPath")).load("u1", "orgB", home, orgB))
        assertEquals(OrganizationSessionUser.Result.RulesUnavailable, user(CannedEngine(rules - "permissionLevelOf")).load("u1", "orgB", home, orgB))
        assertEquals(OrganizationSessionUser.Result.RulesUnavailable, user(CannedEngine(rules - "taskViewerRole")).load("u1", "orgB", home, orgB))
        answer = JsonObject(profile - "level")
        assertEquals(OrganizationSessionUser.Result.RulesUnavailable, user().load("u1", "orgB", home, orgB))
    }
}
