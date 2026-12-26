package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * RULEBOOK §1 "Anchored people" against the real packed rulebook: `rosterMembersForOrganization` with the case of web's
 * own test ("1.11.0 rosterMembersForOrganization: anchored people stay"), and `organizationLevelFor` for the documents
 * read for them.
 */
@RunWith(AndroidJUnit4::class)
class OrganizationRosterRulesTest {
    private val engine get() = TestEngine.engine

    private fun obj(vararg pairs: Pair<String, Any>) = JsonObject(pairs.associate { (k, v) ->
        k to when (v) {
            is JsonObject -> v
            is Boolean -> JsonPrimitive(v)
            is Number -> JsonPrimitive(v)
            else -> JsonPrimitive(v.toString())
        }
    })

    private val users = listOf(
        obj("id" to "A", "email" to "a@x", "organizationId" to "ORG", "role" to "admin", "adminAccess" to true),
        obj("id" to "SA", "email" to "sa@x", "organizationId" to "OTHER", "role" to "manager", "manager" to true),
        obj("id" to "M2", "email" to "m2@x", "organizationId" to "organizations/OTHER", "role" to "admin", "adminAccess" to true),
        obj("id" to "STRANGER", "email" to "s@x", "organizationId" to "OTHER", "role" to "admin", "adminAccess" to true),
    )
    private val members = obj("A" to "admin", "SA" to "admin", "M2" to "manager", "GONE" to "manager", "DENIED" to "operative")

    @Test fun everyoneTheCompanyListsIsAnchoredAndAFailedReadIsStillUnread() = runTest {
        val anchors = engine.rosterAnchors("ORG", users, members, "SA", "A", missingIds = listOf("GONE"))!!
        assertEquals(listOf("A", "SA", "M2", "GONE", "DENIED"), anchors.anchoredIds)
        assertEquals(listOf("DENIED"), anchors.unreadIds)
    }

    @Test fun beforeAnyoneIsReadByIdTheOthersAreUnread() = runTest {
        val anchors = engine.rosterAnchors("ORG", users.take(1), members, "CREATOR", "A", missingIds = emptyList())!!
        assertEquals(listOf("SA", "M2", "GONE", "DENIED", "CREATOR"), anchors.unreadIds)
    }

    @Test fun aCompanyWithNoMembersMapHasOnlyItsCreator() = runTest {
        assertEquals(RosterAnchors(listOf("SA"), listOf("SA")), engine.rosterAnchors("ORG", users.take(1), null, "SA", "A", emptyList()))
        assertEquals(RosterAnchors(emptyList(), emptyList()), engine.rosterAnchors("ORG", emptyList(), null, null, "A", emptyList()))
    }

    /** Which company an account names, of the `organizationId` as stored; expected answers: node's of `documentOrganizationId`. */
    @Test fun whichCompanyAnAccountNames() = runTest {
        val stored = listOf(null, JsonNull, JsonPrimitive(""), JsonPrimitive("  "), JsonPrimitive("org1"), JsonPrimitive(" org1 "), JsonPrimitive("organizations/org2"), JsonPrimitive(5), obj("id" to "org3"), obj("path" to "organizations/org4"))
        assertEquals(listOf(null, null, null, null, "org1", "org1", "org2", null, "org3", "org4"), engine.documentOrganizationIds(stored))
        assertEquals(emptyList<String?>(), engine.documentOrganizationIds(emptyList()))
    }

    /** Another company's admin has the level this company's `members` gives them; the creator is its Super Admin. */
    @Test fun theLevelIsThisCompanysOwn() = runTest {
        val elsewhere = obj("organizationId" to "OTHER", "role" to "admin", "adminAccess" to true)
        assertEquals(OrganizationRosterLevel("operative", false, "members"), engine.organizationLevelFor("ORG", "X", elsewhere, "operative", "SA"))
        assertEquals(OrganizationRosterLevel("manager", false, "members"), engine.organizationLevelFor("ORG", "X", elsewhere, "manager", "SA"))
        assertEquals(OrganizationRosterLevel("admin", true, "creator"), engine.organizationLevelFor("ORG", "SA", elsewhere, "manager", "SA"))
        // Their document names this company: its own flags.
        assertEquals(OrganizationRosterLevel("admin", false, "users"), engine.organizationLevelFor("ORG", "A", users[0], "operative", "SA"))
    }

    /**
     * RULEBOOK §14, §16 (1.12.0), the cases of web's own test: a visitor is active here unless their membership of this
     * company says not, whatever their own company's `isActive` says; at home the account's own flag counts too.
     */
    @Test fun aVisitorIsActiveHereUnlessTheirMembershipSaysNot() = runTest {
        val company = JsonObject(obj("creatorUserId" to "SA") + ("members" to members))
        suspend fun active(user: JsonObject, membership: JsonObject?, id: String = "M2") = engine.organizationMemberActive("ORG", id, company, user, membership)
        val visitor = users[2]
        val offAtHome = JsonObject(visitor + ("isActive" to JsonPrimitive(false)))
        assertEquals("no membership of its own", true, active(visitor, null))
        assertEquals(true, active(offAtHome, null))
        assertEquals(true, active(offAtHome, obj("role" to "manager", "accountActive" to true)))
        assertEquals(false, active(visitor, obj("role" to "manager", "accountActive" to false)))
        assertEquals("the older key", false, active(visitor, obj("role" to "manager", "isActive" to false)))
        assertEquals("at home here", false, active(JsonObject(users[0] + ("isActive" to JsonPrimitive(false))), null, id = "A"))
        assertEquals("nobody here", false, active(users[3], null, id = "STRANGER"))
    }

    /** The contract's own samples (`cross-platform-contract.json`), each as the wrapper asks it. */
    private fun samples(function: String): List<JsonObject> = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray
        .map { it.jsonObject }.filter { it.getValue("function").jsonPrimitive.content == function }
    private fun JsonObject.textOrNull(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull

    /** RULEBOOK §11 (1.191.0): Super Admin of the open company is who made it, never the mark of another company. */
    @Test fun theSuperAdminHereIsTheContracts() = runTest {
        val all = samples("isSuperAdminHere").filter { "organizationId" in it.getValue("input").jsonObject }
        assertTrue(all.size >= 6)
        for (one in all) {
            val input = one.getValue("input").jsonObject
            assertEquals(one.textOrNull("name"), one.getValue("expected").jsonPrimitive.boolean, engine.isSuperAdminHere(input.textOrNull("organizationId")!!, input.textOrNull("creatorUserId"), input.getValue("person").jsonObject))
        }
    }

    /** RULEBOOK §11 (1.191.0): their membership here, without it this company's own entries, and for everybody else the account. */
    @Test fun whoIsActiveHereIsTheContracts() = runTest {
        val all = samples("isActiveHere")
        assertTrue(all.size >= 8)
        for (one in all) {
            val input = one.getValue("input").jsonObject
            val rows = (input["staffRows"] as? JsonArray).orEmpty().map { it.jsonObject }
            val answer = engine.isActiveHere(input.textOrNull("organizationId")!!, input.getValue("person").jsonObject, input["membership"] as? JsonObject, rows)
            assertEquals(one.textOrNull("name"), one.getValue("expected").jsonPrimitive.boolean, answer)
        }
    }

    /** The toggles of a level laid over another company's admin read back as that level, also where the flags stood apart. */
    @Test fun theLevelsTogglesReadBackAsThatLevel() = runTest {
        val elsewhere = mapOf<String, JsonPrimitive>("role" to JsonPrimitive("admin"), "adminAccess" to JsonPrimitive(true), "isSuperAdmin" to JsonPrimitive(true), "timesheetSelfSign" to JsonPrimitive(true))
        for (level in listOf("operative", "manager", "admin")) {
            val role = obj("role" to level, "isSuperAdmin" to false)
            val here = JsonObject(elsewhere + role + engine.effectivePermissions(role)!!)
            assertEquals(level, engine.permissionLevelOf(here))
            assertEquals(level, JsonPrimitive(false), here["timesheetSelfSign"])
        }
    }

    /** 1.195.0: somebody whose membership here was read has the level it names, whatever the company's list still says. */
    @Test fun theLevelOnTheirMembershipHere() = runTest {
        val elsewhere = obj("organizationId" to "OTHER")
        for (level in listOf("operative", "manager", "admin")) {
            val membership = obj("role" to level)
            assertEquals(OrganizationRosterLevel(level, false, "membership"), engine.organizationLevelFor("ORG", "X", elsewhere, "operative", "SA", membership))
            assertEquals(level, true, engine.membershipRoleSaysLevel("ORG", "X", membership))
        }
        // The company's creator stays its Super Admin.
        assertEquals("admin" to true, engine.organizationLevelFor("ORG", "SA", elsewhere, "manager", "SA", obj("role" to "operative"))!!.let { it.level to it.isSuperAdmin })
        // A role that names no level: the caller then goes by the company's list, as before.
        for (none in listOf(obj("role" to "member"), obj("role" to ""), obj("accountActive" to true))) assertEquals("$none", false, engine.membershipRoleSaysLevel("ORG", "X", none))
    }

    /** A membership that says no level, by its role or a toggle, gets the level of the company's list; the lowest where that has none. */
    @Test fun aMembershipThatSaysNoLevelGetsTheListsLevel() = runTest {
        for (none in listOf(obj("role" to "member"), obj("role" to ""), obj("accountActive" to true), obj("role" to "member", "permissions" to obj("manager" to false, "materials" to true)))) {
            for ((listed, level) in listOf("admin" to "admin", "manager" to "manager", "operative" to "operative", "member" to "operative", null to "operative")) {
                assertEquals("$none $listed", JsonObject(none + ("role" to JsonPrimitive(level))), engine.membershipWithLevel("ORG", "X", none, listed))
            }
        }
        for (says in listOf(
            obj("role" to "operative"), obj("role" to "admin"), obj("role" to "member", "isSuperAdmin" to true),
            obj("role" to "member", "manager" to true), obj("permissions" to obj("operativeMode" to true)), obj("role" to "member", "permissions" to obj("adminAccess" to true)),
        )) assertEquals("$says", says, engine.membershipWithLevel("ORG", "X", says, "manager"))
    }

    /** The toggles a membership holds, in its `permissions` or beside it; one it does not hold goes by the level. */
    @Test fun theTogglesOnTheirMembershipHere() = runTest {
        val keys = engine.orgMembershipPermissionKeys()!!
        assertTrue("$keys", keys.containsAll(listOf("adminAccess", "manager", "operativeMode", "materials", "siteAudit")))
        val held = engine.membershipTogglesHeld(obj("role" to "manager", "siteAudit" to true, "materials" to true, "accountActive" to true, "permissions" to obj("materials" to false, "projects" to "yes")))!!
        assertEquals(obj("materials" to false, "siteAudit" to true), held)
        val level = obj("role" to "manager", "isSuperAdmin" to false)
        val byLevel = engine.effectivePermissions(level)!!
        val changed = engine.membershipTogglesHeld(obj("role" to "manager", "permissions" to obj("dailyOverview" to false, "annualLeaveSelfBook" to true, "materials" to false)))!!
        val here = engine.effectivePermissions(JsonObject(level + ("permissions" to changed)), "manager")!!
        fun on(permissions: JsonObject, vararg keys: String) = keys.map { (permissions[it] as JsonPrimitive).content.toBoolean() }
        assertEquals("the level's own", listOf(true, false, true), on(byLevel, "dailyOverview", "annualLeaveSelfBook", "materials"))
        assertEquals("theirs here; Materials is always on for a manager", listOf(false, true, true), on(here, "dailyOverview", "annualLeaveSelfBook", "materials"))
        assertEquals("the others as the level has them", byLevel - "dailyOverview" - "annualLeaveSelfBook", here - "dailyOverview" - "annualLeaveSelfBook")
        assertEquals("nothing held: the level's own", byLevel, engine.effectivePermissions(level, "manager"))
    }

    /** RULEBOOK §11 "Names per organisation": the company's entry, matched without case by any id the person goes by. */
    @Test fun aCompanysOwnNameIsLaidOverThePerson() = runTest {
        assertEquals("memberNames", engine.memberNamesCollection())
        val people = listOf(
            obj("id" to "Sam-1", "firstName" to "Samuel", "surname" to "Stone", "displayName" to "Samuel Stone", "email" to "s@x"),
            obj("id" to "ann", "firstName" to "Ann", "surname" to "Ash"),
        )
        val named = engine.withMemberNames(people, listOf(
            StoredDocument("sam-1", obj("firstName" to " Sammy ", "surname" to "Stone")),
            StoredDocument("ann", obj("firstName" to " ", "surname" to "")),
            StoredDocument("nobody", obj("firstName" to "No", "surname" to "One")),
        ))!!
        assertEquals(obj("id" to "Sam-1", "firstName" to "Sammy", "surname" to "Stone", "displayName" to "Sammy Stone", "email" to "s@x"), named[0])
        assertEquals("a blank entry names nobody", people[1], named[1])
        assertEquals(people, engine.withMemberNames(people, emptyList()))
    }

    /** RULEBOOK §8, §11 (1.88.0): a visitor's line manager is this company's record, none without one; at home nothing changes. */
    @Test fun aVisitorsLineManagerIsThisCompanysOwn() = runTest {
        assertEquals("memberLineManagers", engine.memberLineManagersCollection())
        fun person(id: String, home: String) = StoredDocument(id, JsonObject(obj("id" to id, "organizationId" to home, "assignedManagerUserId" to "BOSS") +
            ("assignedManagerUserIds" to JsonArray(listOf(JsonPrimitive("BOSS"))))))
        val record = StoredDocument("v-1", JsonObject(mapOf("assignedManagerUserIds" to JsonArray(listOf(JsonPrimitive("LM"))))))
        val people = listOf(person("V-1", "OTHER"), person("V-2", "OTHER"), person("H", "ORG"))
        val here = engine.withOrganizationLineManagers(people, "ORG", listOf(record))!!
        assertEquals(JsonArray(listOf(JsonPrimitive("LM"))), here[0].data["assignedManagerUserIds"])
        assertEquals(JsonArray(emptyList()), here[1].data["assignedManagerUserIds"])
        assertEquals(people[2], here[2])
    }

    /** Somebody whose document stores no company is at home where they are listed; one that names another company is not. */
    @Test fun aDocumentThatNamesNoCompanyCountsHere() = runTest {
        assertEquals(true, engine.ownDocumentCountsIn("ORG", null))
        assertEquals(true, engine.ownDocumentCountsIn("ORG", JsonPrimitive("")))
        assertEquals(true, engine.ownDocumentCountsIn("ORG", JsonPrimitive("organizations/ORG")))
        assertEquals(false, engine.ownDocumentCountsIn("ORG", JsonPrimitive("OTHER")))
    }

    /** 1.172.0, P23 (one reads "1 op" and none "0 admins" since 1.188.0, point 140): who Organisation settings counts, over the people Manage users lists (an unclaimed invite and the inactive left out). */
    @Test fun roleCounts() = runTest {
        fun person(id: String, role: String, flag: String, active: Boolean = true, passwordSet: Boolean = true, email: String = "$id@x.test") = JsonObject(mapOf(
            "id" to JsonPrimitive(id), "email" to JsonPrimitive(email), "role" to JsonPrimitive(role), "organizationId" to JsonPrimitive("ORG"),
            "isActive" to JsonPrimitive(active), "passwordSet" to JsonPrimitive(passwordSet), "permissions" to obj2(flag),
        ))
        val stored = listOf(
            person("a1", "admin", "adminAccess"), person("m1", "manager", "manager"), person("m2", "manager", "manager"),
            person("o1", "operative", "operativeMode"), person("gone", "manager", "manager", active = false),
        ).map { StoredDocument((it["id"] as JsonPrimitive).content, it) }
        val people = engine.rosterPeople(engine.parseUsers(stored, null, "Europe/London")!!)!!.people!!
        val listed = engine.listedRosterUsers(people, listOf("a1@x.test", "m1@x.test", "m2@x.test", "o1@x.test", "gone@x.test"))!!
        assertEquals("1 admin · 2 managers · 1 op", engine.organisationRoleCountsText(listed))
        assertEquals("0 admins · 0 managers · 0 ops", engine.organisationRoleCountsText(emptyList()))
    }

    /** The owner, 26 Dec: of two accounts on one email every page keeps the admin's, then the signed-in one, then the newest change. */
    @Test fun ofTwoAccountsOnOneEmailTheAdminsIsKept() = runTest {
        fun person(id: String, flag: String, changed: String, passwordSet: Boolean = true) = StoredDocument(id, JsonObject(mapOf(
            "id" to JsonPrimitive(id), "email" to JsonPrimitive("sam@x.test"), "organizationId" to JsonPrimitive("ORG"), "isActive" to JsonPrimitive(true),
            "passwordSet" to JsonPrimitive(passwordSet), "permissions" to obj2(flag), "updatedAt" to JsonPrimitive(changed),
        )))
        suspend fun kept(vararg stored: StoredDocument): Pair<String?, JsonObject?> {
            val roster = engine.rosterPeople(engine.parseUsers(stored.toList(), null, "Europe/London")!!)!!
            assertEquals("the marks are not on the answer", emptySet<String>(), roster.people!!.single().keys intersect setOf("admin", "listed"))
            return roster.people!!.single().text("id") to roster.userIdAliases
        }
        val oldAdmin = person("boss", "adminAccess", "2026-01-05T09:00:00Z")
        val newer = person("ops", "operativeMode", "2026-12-01T09:00:00Z")
        assertEquals("boss" to JsonObject(mapOf("ops" to JsonPrimitive("boss"))), kept(oldAdmin, newer))
        assertEquals("the order they come in does not matter", "boss", kept(newer, oldAdmin).first)
        assertEquals("signed in before newer", "in", kept(person("in", "manager", "2026-01-05T09:00:00Z"), person("out", "manager", "2026-12-01T09:00:00Z", passwordSet = false)).first)
        assertEquals("then the newest change", "new", kept(person("old", "manager", "2026-01-05T09:00:00Z"), person("new", "operativeMode", "2026-12-01T09:00:00Z")).first)
    }

    private fun obj2(flag: String) = JsonObject(mapOf(flag to JsonPrimitive(true)))
}
