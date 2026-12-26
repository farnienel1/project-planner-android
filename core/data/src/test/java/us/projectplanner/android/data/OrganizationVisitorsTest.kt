package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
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
            val input = a[0].jsonObject
            val home = input.getValue("user").jsonObject["organizationId"] == input["organizationId"]
            JsonObject(mapOf("level" to (input["membersRole"] ?: JsonNull), "isSuperAdmin" to JsonPrimitive(false), "source" to JsonPrimitive(if (home) "users" else "members")))
        },
        "organizationLineManagerFields" to { a ->
            val home = a[0].jsonObject.getValue("user").jsonObject.text("organizationId")
            obj("source" to if (home == null || home == "org-1") "users" else "none")
        },
        "effectivePermissions" to { _ -> obj("canBook" to "no") },
        cannedOrganizationPayPerson,
        "organizationSessionUser" to { a ->
            val input = a[0].jsonObject
            val role = input.getValue("membership").jsonObject.getValue("role")
            JsonObject(mapOf(
                "profile" to JsonObject(mapOf(
                    "organizationId" to JsonPrimitive("org-1"), "home" to JsonPrimitive(false), "source" to JsonPrimitive("membership"), "level" to role,
                    "isSuperAdmin" to JsonPrimitive(false), "isActive" to JsonPrimitive(true), "permissions" to JsonObject(emptyMap()),
                    "annualLeaveSelfBook" to JsonPrimitive(false), "timesheetSelfSign" to JsonPrimitive(false),
                    "assignedManagerUserIds" to JsonArray(emptyList()), "assignedManagerUserId" to JsonNull, "hasNoLineManager" to JsonPrimitive(false),
                )),
                "user" to JsonObject(input.getValue("user").jsonObject + mapOf("role" to role, "organizationId" to JsonPrimitive("org-1"))),
            ))
        },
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

    private fun TestScope.organization(engine: CannedEngine = CannedEngine(answers), session: Session = this@OrganizationVisitorsTest.session) =
        OrganizationData(engine, listener, session, flowOf(null), flowOf(emptyList()), backgroundScope, nowMs = { 1_800_000_000_000 })

    private fun TestScope.seen(engine: CannedEngine = CannedEngine(answers)): List<Any?> = seen(organization(engine).users)

    /** Each list of people, once: [Live.Rows.moreToCome] is asked on its own below. */
    private fun TestScope.seen(roster: Flow<Live>): List<Any?> {
        val out = mutableListOf<Any?>()
        backgroundScope.launch {
            roster.map { live -> (live as? Live.Rows)?.items?.map { "${it.text("id")} ${it.text("role")} ${it.text("lineManager")}" } ?: live }
                .distinctUntilChanged().collect { out += it }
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

    /**
     * 1.189.0 step 7: Sam's account is saved while the list is open (his mobile, or his level in his own company). The document
     * that comes back has the other company's level again; the list keeps the one he has here.
     */
    @Test fun aSaveOnTheirAccountNeverBringsTheOtherCompanysLevelBack() = runTest {
        val seen = seen()
        listener.users.value = rows(ann)
        listener.organization.value = company("ann" to "admin", "sam" to "operative")
        listener.person("sam").value = rows(sam)
        runCurrent()
        val changed = mutableListOf<JsonObject>()
        backgroundScope.launch { organization().users.collect { live -> (live as? Live.Rows)?.items?.firstOrNull { it.text("id") == "sam" }?.let(changed::add) } }
        listener.person("sam").value = rows(StoredDocument("sam", obj("organizationId" to "org-2", "role" to "manager", "mobileNumber" to "07700 900123")))
        runCurrent()
        assertEquals(listOf("ann admin null", "sam operative none"), seen.last())
        assertEquals("the change itself is there", "operative" to "07700 900123", changed.last().let { it.text("role") to it.text("mobileNumber") })
        // A new level here is this company's list's.
        listener.organization.value = company("ann" to "admin", "sam" to "manager")
        runCurrent()
        assertEquals(listOf("ann admin null", "sam manager none"), seen.last())
    }

    /**
     * Sam is PAYE in his own company, from 1 December. That is nobody's pay here (1.189.0), but his annual leave still goes by it
     * (web `accountEmployment`): kept beside him, for the leave pages alone. Failed before: his leave read him as nothing at all.
     */
    @Test fun theirLeaveStillGoesByTheTypeOnTheirAccount() = runTest {
        val employment = obj("employmentType" to "paye", "employmentTypeTransitionFrom" to "self_employed", "employmentTypeEffectiveAt" to "1 December")
        val reads = "parseUserDocument" to { a: JsonArray ->
            val stored = a[1].jsonObject
            JsonObject(stored + ("id" to a[0]) + ("employmentTypeEffectiveAtMs" to if ("employmentTypeEffectiveAt" in stored) JsonPrimitive(1_796_083_200_000) else JsonNull))
        }
        val people = mutableListOf<List<JsonObject>?>()
        val org = organization(CannedEngine(answers + reads))
        val documents = mutableListOf<StoredDocument>()
        backgroundScope.launch { org.users.collect { people += (it as? Live.Rows)?.items } }
        backgroundScope.launch { org.storedRoster.collect { documents.clear(); documents += it.rows.documents } }
        val paid = JsonObject(ann.data + employment)
        listener.users.value = rows(StoredDocument("ann", paid))
        listener.organization.value = company("ann" to "admin", "sam" to "operative")
        listener.person("sam").value = rows(StoredDocument("sam", JsonObject(sam.data + employment)))
        runCurrent()
        val (annHere, samHere) = people.last()!!
        assertEquals("not his type here", null, samHere["employmentType"])
        val leave = JsonObject(obj("employmentType" to "paye", "employmentTypeTransitionFrom" to "self_employed") + ("employmentTypeEffectiveAt" to JsonPrimitive(1_796_083_200_000)))
        assertEquals("his leave", leave, LeaveBalanceInputs.storedEmployment(samHere))
        assertEquals("somebody at home here: their own", leave, LeaveBalanceInputs.storedEmployment(annHere))
        assertEquals("the stored documents have nothing more in them", listOf("ann" to false, "sam" to false), documents.map { it.id to ("accountEmployment" in it.data) })
        assertEquals(listOf(false, true), listOf(annHere, samHere).map { "accountEmployment" in it })
        // A new type on his account: his leave follows it.
        listener.person("sam").value = rows(StoredDocument("sam", JsonObject(sam.data + ("employmentType" to JsonPrimitive("self_employed")))))
        runCurrent()
        assertEquals(obj("employmentType" to "self_employed"), LeaveBalanceInputs.storedEmployment(people.last()!![1]))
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

    /**
     * The pages have the list at once, and it says that somebody may still come until each visiting member has been asked for:
     * a remembered Tasks filter by one of them is not dropped before that (RULEBOOK §34, P154).
     */
    @Test fun theListSaysWhileSomebodyVisitingIsStillToBeRead() = runTest {
        val seen = mutableListOf<Pair<Int, Boolean>>()
        val org = organization()
        backgroundScope.launch { org.users.collect { live -> (live as Live.Rows).let { seen += it.items.size to it.moreToCome } } }
        listener.users.value = rows(ann)
        listener.lineManagers.value = rows()
        runCurrent()
        assertEquals("nobody knows yet whether there is anybody", listOf(1 to true), seen)
        listener.organization.value = company("ann" to "admin", "sam" to "operative", "refused" to "operative")
        listener.person("sam").value = rows(sam)
        runCurrent()
        assertEquals("one of the two has said nothing", listOf(1 to true), seen)
        listener.person("refused").value = rows(failed = 1)
        runCurrent()
        assertEquals("one refused is asked for no more", listOf(1 to true, 2 to false), seen)
    }

    /**
     * Sam opens his other company, so his document names that one and the users list no longer has him; later Kim is added to
     * the company. Until each has been asked for the list says that somebody may still come. Failed before: from the change until
     * their own document had answered it said that nobody was missing.
     */
    @Test fun theListSaysSoAgainWhenSomebodyLeavesItOrTheCompanyNamesSomebodyMore() = runTest {
        val seen = mutableListOf<Pair<Int, Boolean>>()
        val org = organization()
        backgroundScope.launch { org.users.collect { live -> (live as Live.Rows).let { seen += it.items.size to it.moreToCome } } }
        val whole = seen(org.wholeRoster)
        val samHere = StoredDocument("sam", obj("organizationId" to "org-1", "role" to "operative"))
        listener.users.value = rows(ann, samHere)
        listener.lineManagers.value = rows()
        listener.organization.value = company("ann" to "admin", "sam" to "operative")
        runCurrent()
        assertEquals("both are listed", 2 to false, seen.last())
        // Sam's own photo changes: nobody is missing for that.
        seen.clear()
        listener.users.value = rows(ann, StoredDocument("sam", obj("organizationId" to "org-1", "role" to "operative", "photo" to "new")))
        runCurrent()
        assertEquals("nobody left", emptyList<Pair<Int, Boolean>>(), seen.filter { it.second })

        listener.users.value = rows(ann)
        runCurrent()
        assertEquals("Sam has not been asked for", listOf(1 to true), seen.filter { it.first == 1 })
        listener.person("sam").value = rows(sam)
        runCurrent()
        assertEquals(2 to false, seen.last())

        seen.clear()
        listener.organization.value = company("ann" to "admin", "sam" to "operative", "kim" to "operative")
        runCurrent()
        assertEquals("nor has Kim", listOf(2 to true), seen)
        listener.person("kim").value = rows()
        runCurrent()
        assertEquals("Kim's account is gone", listOf(2 to true, 2 to false), seen)
        assertEquals("who a notice goes to is never worked out without Sam", emptyList<Any?>(), whole.filter { (it as List<*>).size == 1 })
    }

    @Test fun withNobodyVisitingNobodyIsStillToCome() = runTest {
        val seen = mutableListOf<Boolean>()
        val org = organization()
        backgroundScope.launch { org.users.collect { seen += (it as Live.Rows).moreToCome } }
        listener.users.value = rows(ann)
        listener.organization.value = company("ann" to "admin")
        runCurrent()
        assertFalse(seen.last())
    }

    /** Who is on the roster is not known: never a list that may lack somebody, with nothing said. */
    @Test fun withoutTheRulesTheRosterSaysSo() = runTest {
        val seen = seen(CannedEngine(answers - "rosterMembersForOrganization"))
        listener.users.value = rows(ann)
        listener.organization.value = company("sam" to "operative")
        runCurrent()
        assertEquals(Live.RulesUnavailable, seen.last())
    }

    /**
     * Owner, 26 Dec 2026: what another company pays somebody is never used here. The one list every page reads has none of
     * it for a visitor, and the pay of somebody at home here, or whose document names no company, is as stored.
     */
    @Test fun aVisitorsPayInTheirOtherCompanyIsNotOnTheRoster() = runTest {
        val pay = mapOf("employmentType" to JsonPrimitive("paye"), "payBasis" to JsonPrimitive("day"), "dayRate" to JsonPrimitive(999))
        fun StoredDocument.paid() = StoredDocument(id, JsonObject(data + pay))
        fun paidOf(rows: List<JsonObject>) = rows.associate { it.text("id") to it.filterKeys(pay::containsKey) }
        val people = mutableListOf<Live>()
        val stored = mutableListOf<StoredRoster>()
        val org = organization()
        backgroundScope.launch { org.users.collect { people += it } }
        backgroundScope.launch { org.storedRoster.collect { stored += it } }
        listener.users.value = rows(ann.paid())
        listener.lineManagers.value = rows()
        listener.organization.value = company("ann" to "admin", "sam" to "operative", "noco" to "operative")
        listener.person("sam").value = rows(sam.paid())
        listener.person("noco").value = rows(StoredDocument("noco", obj("role" to "operative")).paid())
        runCurrent()
        val expected = mapOf<String?, Map<String, JsonElement>>("ann" to pay, "sam" to emptyMap(), "noco" to pay)
        assertEquals(expected, paidOf((people.last() as Live.Rows).items))
        assertEquals(expected, stored.last().rows.documents.associate { it.id to it.data.filterKeys(pay::containsKey) })

        val without = seen(organization(CannedEngine(answers - "organizationPayPerson")).users)
        runCurrent()
        assertEquals("never the other company's pay instead", Live.RulesUnavailable, without.last())
    }

    /** Who a notice goes to is worked out from one list: it waits for the visitor and their line manager. */
    @Test fun theWholeRosterWaitsForEveryone() = runTest {
        val seen = seen(organization().wholeRoster)
        listener.users.value = rows(ann)
        runCurrent()
        listener.organization.value = company("sam" to "manager", "refused" to "operative")
        listener.lineManagers.value = rows(StoredDocument("sam", obj("manager" to "ann")))
        listener.person("sam").value = rows(sam)
        runCurrent()
        assertEquals(emptyList<Any?>(), seen)
        listener.person("refused").value = rows(failed = 1)
        runCurrent()
        assertEquals(listOf<Any?>(listOf("ann admin null", "sam manager ann")), seen)
    }

    /** With nobody visiting it is the list as it is, and the page never hangs on a rule with no answer. */
    @Test fun theWholeRosterOfOneCompanysPeopleIsTheList() = runTest {
        val seen = seen(organization().wholeRoster)
        listener.users.value = rows(ann)
        listener.organization.value = company("ann" to "admin")
        runCurrent()
        assertEquals(listOf<Any?>(listOf("ann admin null")), seen)
    }

    /** The signed-in person visiting: their row is what their session has (their membership's level), not the `members` level. */
    @Test fun theSignedInVisitorsRowIsTheirSessions() = runTest {
        val visiting = session.copy(uid = "sam", otherCompany = OrganizationSessionInputs(obj("role" to "manager"), "operative", "ann", null))
        val org = organization(session = visiting)
        val seen = seen(org.users)
        val stored = mutableListOf<StoredRoster>()
        backgroundScope.launch { org.storedRoster.collect { stored += it } }
        listener.users.value = rows(ann)
        listener.organization.value = company("ann" to "admin", "sam" to "operative", "noco" to "operative")
        listener.person("sam").value = rows(sam)
        listener.person("noco").value = rows(StoredDocument("noco", obj("role" to "manager")))
        runCurrent()
        assertEquals("with no company on the account the level is the one on this company's list (1.189.0)", listOf("ann admin null", "sam manager none", "noco operative none"), seen.last())
        assertEquals("a document that names no company is at home here", setOf("sam"), stored.last().visitingIds)
    }
}
