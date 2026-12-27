package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.rulebook.MemberDetailsHere
import us.projectplanner.android.rulebook.MemberDetailsRead

/**
 * Opening a company that is not the person's home one (P46, P264, P265) with a stand-in engine. The stand-in answers
 * are canned, so these tests check what is read and passed and how the answers reach the session; the rules themselves
 * (`organizationOpenDecision`, `organizationSessionUser`) are the packed rulebook's, tested on the emulator (core/rulebook
 * OrganizationSessionRulesTest, core/data SessionRepositoryTest).
 */
class OrganizationSessionUserTest {
    private val openInputs = mutableListOf<JsonObject>()
    private val userInputs = mutableListOf<JsonObject>()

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

    /** The rulebook's `user`, as canned: the app must use it exactly as given. */
    private var sessionDocument = JsonObject(mapOf(
        "organizationId" to JsonPrimitive("orgB"),
        "role" to JsonPrimitive("manager"),
        "displayName" to JsonPrimitive("Alice"),
    ))

    private var decision: JsonElement = decision("open", "membership")

    private fun decision(decision: String, source: String?, message: String? = null) = JsonObject(mapOf(
        "decision" to JsonPrimitive(decision),
        "source" to (source?.let(::JsonPrimitive) ?: JsonNull),
        "stale" to JsonPrimitive(false),
        "message" to (message?.let(::JsonPrimitive) ?: JsonNull),
    ))

    private val rules: Map<String, (JsonArray) -> JsonElement> = mapOf<String, (JsonArray) -> JsonElement>(
        "memberLineManagerPath" to { a ->
            JsonPrimitive("organizations/${(a[0] as JsonPrimitive).content}/memberLineManagers/${(a[1] as JsonPrimitive).content}")
        },
        "memberNamePath" to { a -> JsonPrimitive("organizations/${(a[0] as JsonPrimitive).content}/memberNames/${(a[1] as JsonPrimitive).content}") },
        "organizationOpenDecision" to { a -> openInputs += a[0].jsonObject; decision },
        "organizationSessionUser" to { a ->
            userInputs += a[0].jsonObject
            JsonObject(mapOf("profile" to profile, "user" to sessionDocument))
        },
        // Web `organizationLevelFor` for somebody of another company who did not make this one, and `userMissingLevel`.
        "organizationLevelFor" to { a ->
            val input = a[0].jsonObject
            fun named(role: JsonElement?) = (role as? JsonPrimitive)?.takeIf { it.isString && it.content in setOf("admin", "manager", "operative") }?.content
            val (source, level) = (input["membership"] as? JsonObject)?.let { "membership" to (named(it["role"]) ?: "manager") } ?: ("members" to (named(input["membersRole"]) ?: "operative"))
            JsonObject(mapOf("level" to JsonPrimitive(level), "isSuperAdmin" to JsonPrimitive(false), "source" to JsonPrimitive(source)))
        },
        "userMissingLevel" to { a ->
            val toggles = a[0].jsonObject["permissions"] as? JsonObject
            JsonPrimitive(listOf("adminAccess", "manager", "operativeMode").none { toggles?.get(it) == JsonPrimitive(true) })
        },
        // Web `permissionLevelOf` for the `role` field only.
        "permissionLevelOf" to { a -> JsonPrimitive((a[0].jsonObject["role"] as? JsonPrimitive)?.content ?: "operative") },
    ) + cannedMemberDetails

    private val docs = mutableMapOf<String, DocumentRead>()
    private val reader = object : DocumentReader {
        override suspend fun serverThenCache(path: String) = docs[path] ?: DocumentRead.Missing
        override suspend fun serverOnly(path: String) = docs[path] ?: DocumentRead.Missing
    }

    private val home = JsonObject(mapOf(
        "organizationId" to JsonPrimitive("orgA"),
        "displayName" to JsonPrimitive("Alice"),
        "role" to JsonPrimitive("admin"),
        "employmentType" to JsonPrimitive("paye"),
    ))
    private val orgB = mapOf<String, Any?>("name" to "Bob's Co", "members" to mapOf("u1" to "manager"), "creatorUserId" to "bob")

    private fun user(engine: CannedEngine = CannedEngine(rules)) = OrganizationSessionUser(engine, reader)

    @Test fun theRulebookIsAskedWithTheMembershipTheMembersEntryAndTheLineManagerRecord() = runTest {
        docs["users/u1/orgMemberships/orgB"] = DocumentRead.Found(mapOf("role" to "manager"), fromCache = false)
        docs["organizations/orgB/memberLineManagers/u1"] = DocumentRead.Found(mapOf("assignedManagerUserIds" to listOf("boss")), fromCache = true)
        val ready = user().load("u1", "orgB", home, orgB) as OrganizationSessionUser.Result.Ready
        val open = openInputs.single()
        assertEquals(JsonPrimitive("orgB"), open["organizationId"])
        assertEquals(JsonPrimitive("u1"), open["userId"])
        assertEquals(home, open["user"])
        assertEquals(JsonPrimitive("loaded"), open["membershipRead"])
        assertEquals(JsonPrimitive("manager"), open["membership"]!!.jsonObject["role"])
        assertEquals(JsonPrimitive("manager"), open["membersRole"])
        assertEquals(JsonPrimitive("bob"), open["creatorUserId"])
        val input = userInputs.single()
        assertEquals(home, input["user"])
        assertEquals(JsonPrimitive("manager"), input["membership"]!!.jsonObject["role"])
        assertEquals(JsonPrimitive("manager"), input["membersRole"])
        assertEquals(JsonPrimitive("bob"), input["creatorUserId"])
        assertEquals(JsonArray(listOf(JsonPrimitive("boss"))), input["lineManagerRecord"]!!.jsonObject["assignedManagerUserIds"])
        assertEquals("manager", ready.profile.level)
        assertEquals(JsonPrimitive("manager"), ready.inputs.membership!!["role"])
        assertEquals("bob", ready.inputs.creatorUserId)
    }

    @Test fun theSessionDocumentIsTheRulebooksAsGiven() = runTest {
        val ready = user().load("u1", "orgB", home, orgB) as OrganizationSessionUser.Result.Ready
        // Review M1: no Kotlin shaping; the home company's `employmentType` is not added back. Of the details of the person,
        // which the document here has none of, nothing is added either (`organizationDetailsPerson`, 1.195.0).
        assertEquals(sessionDocument, ready.userDocument)
        assertNull(ready.userDocument["employmentType"])
    }

    @Test fun howTheMembershipReadWentIsPassedInTheRulebooksWords() = runTest {
        docs["users/u1/orgMemberships/orgB"] = DocumentRead.Found(mapOf("role" to "manager"), fromCache = true)
        user().load("u1", "orgB", home, orgB)
        docs["users/u1/orgMemberships/orgB"] = DocumentRead.Missing
        user().load("u1", "orgB", home, orgB)
        assertEquals(listOf(JsonPrimitive("cached"), JsonPrimitive("loaded")), openInputs.map { it["membershipRead"] })
        assertEquals(JsonNull, openInputs[1]["membership"])
    }

    /**
     * RULEBOOK §11 "Level and toggles": a membership that says no level leaves it to this company's own list, and the lowest one is
     * theirs where that says none either. Failed before: a manager here in every one of these.
     */
    @Test fun aMembershipThatSaysNoLevelHasTheOneOfTheCompanysList() = runTest {
        fun here(listed: String?) = orgB + ("members" to mapOf("u1" to listed))
        suspend fun role(membership: Map<String, Any?>, listed: String?): JsonElement? {
            docs["users/u1/orgMemberships/orgB"] = DocumentRead.Found(membership, fromCache = false)
            val ready = user().load("u1", "orgB", home, here(listed)) as OrganizationSessionUser.Result.Ready
            // Kept with the session, so a later copy of their document gives the same.
            assertEquals(userInputs.last()["membership"], ready.inputs.membership)
            return ready.inputs.membership!!["role"]
        }
        val stub = mapOf("role" to "member", "accountActive" to true)
        for (level in listOf("admin", "manager", "operative")) assertEquals(JsonPrimitive(level), role(stub, listed = level))
        assertEquals("no role at all", JsonPrimitive("admin"), role(mapOf("accountActive" to true), listed = "admin"))
        assertEquals("the list says none either", JsonPrimitive("operative"), role(stub, listed = "member"))
        assertEquals("not on the list", JsonPrimitive("operative"), role(stub, listed = null))
        // One that says it, by its role or by a toggle, is theirs as stored.
        assertEquals(JsonPrimitive("operative"), role(mapOf("role" to "operative"), listed = "admin"))
        assertEquals(JsonPrimitive("member"), role(stub + ("permissions" to mapOf("manager" to true)), listed = "admin"))
    }

    @Test fun noMembershipAndNoRecordAreSentAsNone() = runTest {
        docs["organizations/orgB/memberLineManagers/u1"] = DocumentRead.Failed(IllegalStateException("offline"))
        user().load("u1", "orgB", home, mapOf("name" to "Bob's Co"))
        val input = userInputs.single()
        assertEquals(JsonNull, input["membership"])
        assertEquals("a failed record read is no record, as iOS", JsonNull, input["lineManagerRecord"])
        assertEquals(JsonNull, input["membersRole"])
        assertEquals(JsonNull, input["creatorUserId"])
    }

    /** Owner, 26 Dec 2026: the name somebody signs and sends with here is this company's (`memberName`), also in a later copy of their document. */
    @Test fun theNameThisCompanyHasForThemIsPassed() = runTest {
        val here = JsonObject(mapOf("firstName" to JsonPrimitive("Alicia"), "surname" to JsonPrimitive("Bell")))
        docs["organizations/orgB/memberNames/u1"] = DocumentRead.Found(mapOf("firstName" to "Alicia", "surname" to "Bell"), fromCache = false)
        val ready = user().load("u1", "orgB", home, orgB) as OrganizationSessionUser.Result.Ready
        assertEquals(here, userInputs.single()["memberName"])
        CannedEngine(rules).sessionUserDocument(session(ready.inputs), home)
        assertEquals(here, userInputs.last()["memberName"])
        // No entry, or one that could not be read: the name on their account.
        for (none in listOf(DocumentRead.Missing, DocumentRead.Failed(IllegalStateException("offline")))) {
            docs["organizations/orgB/memberNames/u1"] = none
            assertNull((user().load("u1", "orgB", home, orgB) as OrganizationSessionUser.Result.Ready).inputs.memberName)
            assertEquals(JsonNull, userInputs.last()["memberName"])
        }
    }

    /**
     * 1.195.0: a second company keeps its own mobile number, photo, trade and leave settings of them; none of the account's is
     * left, also in a later copy of their document. Failed before: the other company's number was theirs here too.
     */
    @Test fun theirDetailsHereAreThisCompanys() = runTest {
        val account = JsonObject(mapOf("mobileNumber" to JsonPrimitive("07700 900001"), "annualLeaveDaysPerYear" to JsonPrimitive(30)))
        // As the rulebook's copy: the company their account names is beside the open one.
        val plain = JsonObject(sessionDocument + ("homeOrganizationId" to JsonPrimitive("orgA")))
        sessionDocument = JsonObject(plain + account)
        suspend fun ready() = user().load("u1", "orgB", home, orgB) as OrganizationSessionUser.Result.Ready
        val at = "organizations/orgB/memberDetails/u1"
        docs[at] = DocumentRead.Found(mapOf("mobileNumber" to "07700 900222"), fromCache = false)
        val here = JsonObject(plain + ("mobileNumber" to JsonPrimitive("07700 900222")))
        val opened = ready()
        assertEquals(here to MemberDetailsRead.Loaded, opened.userDocument to opened.inputs.details!!.read)
        assertEquals(here, CannedEngine(rules).sessionUserDocument(session(opened.inputs), home))
        // None there is an answer; one that could not be read is not, and still nothing of the account shows.
        docs[at] = DocumentRead.Missing
        assertEquals(plain to MemberDetailsHere(null, MemberDetailsRead.Loaded), ready().let { it.userDocument to it.inputs.details })
        docs[at] = DocumentRead.Failed(IllegalStateException("offline"))
        assertEquals(plain to MemberDetailsHere.Failed, ready().let { it.userDocument to it.inputs.details })
    }

    /** An account that names no company has its details itself: nothing is read, and the document stays the rulebook's own. */
    @Test fun anAccountThatNamesNoCompanyKeepsItsDetails() = runTest {
        docs["organizations/orgB/memberDetails/u1"] = DocumentRead.Found(mapOf("mobileNumber" to "07700 900222"), fromCache = false)
        val ready = user().load("u1", "orgB", JsonObject(home - "organizationId"), orgB) as OrganizationSessionUser.Result.Ready
        assertNull(ready.inputs.details)
        assertSame(sessionDocument, ready.userDocument)
    }

    /** On a weak signal every read takes the server's whole limit: the membership, then the other two at once. Failed before: 24 seconds. */
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun theLineManagerAndTheNameAreReadTogether() = runTest {
        docs["organizations/orgB/memberLineManagers/u1"] = DocumentRead.Found(mapOf("assignedManagerUserIds" to listOf("boss")), fromCache = true)
        docs["organizations/orgB/memberNames/u1"] = DocumentRead.Found(mapOf("firstName" to "Alicia"), fromCache = true)
        val slow = object : DocumentReader by reader {
            override suspend fun serverThenCache(path: String): DocumentRead {
                delay(8_000)
                return reader.serverThenCache(path)
            }
            override suspend fun serverThenCacheEvenRefused(path: String) = serverThenCache(path)
        }
        val ready = OrganizationSessionUser(CannedEngine(rules), slow).load("u1", "orgB", home, orgB) as OrganizationSessionUser.Result.Ready
        assertEquals(16_000L, currentTime)
        assertEquals(JsonArray(listOf(JsonPrimitive("boss"))), ready.inputs.lineManagerRecord!!["assignedManagerUserIds"])
        assertEquals(JsonPrimitive("Alicia"), ready.inputs.memberName!!["firstName"])
    }

    @Test fun aRefusalShowsTheRulebooksWordsAndOpensNothing() = runTest {
        docs["users/u1/orgMemberships/orgB"] = DocumentRead.Failed(IllegalStateException("offline, nothing cached"))
        decision = decision("refuse", null, "Couldn't load your account in this company. Check the connection and try again.")
        assertEquals(
            OrganizationSessionUser.Result.Refused("Couldn't load your account in this company. Check the connection and try again."),
            user().load("u1", "orgB", home, orgB),
        )
        assertEquals(JsonPrimitive("failed"), openInputs.single()["membershipRead"])
        assertEquals("the home company's rights are never used instead", 0, userInputs.size)
    }

    @Test fun aLevelTheDocumentDisagreesWithOpensNothing() = runTest {
        // Review H1: kept as a guard although the rulebook guarantees `permissionLevelOf(user) === profile.level`.
        sessionDocument = JsonObject(sessionDocument + ("role" to JsonPrimitive("admin")))
        assertEquals(OrganizationSessionUser.Result.RulesUnavailable, user().load("u1", "orgB", home, orgB))
    }

    @Test fun withoutARulebookAnswerNothingOpens() = runTest {
        docs["users/u1/orgMemberships/orgB"] = DocumentRead.Found(mapOf("role" to "member"), fromCache = false)
        for (missing in listOf("organizationLevelFor", "userMissingLevel", "organizationOpenDecision", "organizationSessionUser", "memberLineManagerPath", "memberNamePath", "permissionLevelOf", "detailsKeptHere", "memberDetailsPath", "organizationDetailsPerson")) {
            assertEquals(missing, OrganizationSessionUser.Result.RulesUnavailable, user(CannedEngine(rules - missing)).load("u1", "orgB", home, orgB))
        }
        // "wait" is never asked for; with no words it is no answer.
        decision = decision("wait", null)
        assertEquals(OrganizationSessionUser.Result.RulesUnavailable, user().load("u1", "orgB", home, orgB))
    }

    // Review M2: a live copy of users/{uid} after the session opened.

    private fun session(other: OrganizationSessionInputs?) = Session(
        uid = "u1",
        email = null,
        organizationId = "orgB",
        organizationName = "Bob's Co",
        timeZone = "Europe/London",
        permissionLevel = "manager",
        user = JsonObject(emptyMap()),
        userDocument = sessionDocument,
        otherCompany = other,
    )

    @Test fun aLiveCopyInAnotherCompanyIsReadAsThatCompanySeesIt() = runTest {
        val record = JsonObject(mapOf("assignedManagerUserIds" to JsonArray(listOf(JsonPrimitive("boss")))))
        val inputs = OrganizationSessionInputs(JsonObject(mapOf("role" to JsonPrimitive("manager"))), "manager", "bob", record)
        val live = JsonObject(home + ("mobileNumber" to JsonPrimitive("07000")))
        assertSame(sessionDocument, CannedEngine(rules).sessionUserDocument(session(inputs), live))
        val input = userInputs.single()
        assertEquals(live, input["user"])
        assertEquals(JsonPrimitive("orgB"), input["organizationId"])
        assertEquals(JsonPrimitive("u1"), input["userId"])
        assertEquals(JsonPrimitive("manager"), input["membersRole"])
        assertEquals(record, input["lineManagerRecord"])
        assertNull(CannedEngine(rules - "organizationSessionUser").sessionUserDocument(session(inputs), live))
    }

    @Test fun aLiveCopyInTheHomeCompanyIsAsStored() = runTest {
        val engine = CannedEngine(rules)
        assertSame(home, engine.sessionUserDocument(session(null), home))
        assertEquals(emptyList<String>(), engine.calls)
    }
}
