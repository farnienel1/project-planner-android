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
import kotlinx.coroutines.test.advanceTimeBy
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
import us.projectplanner.android.rulebook.MemberDetailsRead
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

    private val answers: Map<String, (JsonArray) -> JsonElement> = cannedStatusHere + mapOf(
        "MEMBER_LINE_MANAGERS_COLLECTION" to { _ -> JsonPrimitive("memberLineManagers") },
        "parseUserDocument" to { a -> JsonObject(a[1].jsonObject + ("id" to a[0])) },
        "rosterMembersForOrganization" to { a ->
            val input = a[0].jsonObject
            val read = input.getValue("users").jsonArray.map { it.jsonObject.text("id") }
            val ids = (input.getValue("members").jsonObject.keys + input.text("creatorUserId")).filterNotNull().distinct()
            JsonObject(mapOf("anchoredIds" to JsonArray(ids.map(::JsonPrimitive)), "unreadIds" to JsonArray((ids - read.toSet()).map(::JsonPrimitive))))
        },
        // As the rule: a role that names none is a manager's on a membership and an operative's on the list.
        "organizationLevelFor" to { a ->
            val input = a[0].jsonObject
            val (source, role) = (input["membership"] as? JsonObject)?.let { "membership" to it.text("role") } ?: ("members" to input.text("membersRole"))
            val home = input.getValue("user").jsonObject["organizationId"] == input["organizationId"]
            val level = if (role in setOf("admin", "manager", "operative")) role!! else if (source == "membership") "manager" else "operative"
            JsonObject(mapOf("level" to JsonPrimitive(level), "isSuperAdmin" to JsonPrimitive(false), "source" to JsonPrimitive(if (home) "users" else source)))
        },
        // No toggle that says a level.
        "userMissingLevel" to { a ->
            val toggles = a[0].jsonObject["permissions"] as? JsonObject
            JsonPrimitive(listOf("adminAccess", "manager", "operativeMode").none { toggles?.get(it) == JsonPrimitive(true) })
        },
        // Each toggle as it is stored, the top one first.
        "accountTypePermissions" to { a ->
            val previous = a[1].jsonObject
            JsonObject(listOf("materials", "projects").associateWith { previous[it] ?: (previous["permissions"] as? JsonObject)?.get(it) ?: JsonPrimitive(false) })
        },
        "ORG_MEMBERSHIP_PERMISSION_KEYS" to { _ -> JsonArray(listOf("materials", "projects").map(::JsonPrimitive)) },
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
        /** Their membership of this company (`users/{id}/orgMemberships/org-1`): there is none unless the test gives one. */
        val memberships = HashMap<String, MutableStateFlow<PlannedRows?>>()
        /** This company's `operatives`, `managers`, `userEmails` and `memberDetails`: none unless the test gives them. */
        val staff = HashMap<String, MutableStateFlow<PlannedRows?>>()
        private val none = PlannedRows(emptyList(), fromCache = false, failedSources = 0)
        fun person(id: String) = people.getOrPut("users/$id") { MutableStateFlow(null) }
        fun membership(id: String) = memberships.getOrPut("users/$id/orgMemberships/org-1") { MutableStateFlow(none) }
        fun staff(name: String) = staff.getOrPut(name) { MutableStateFlow(none) }
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> = when (val name = queries.single().collection) {
            "memberLineManagers" -> lineManagers.filterNotNull()
            in setOf("operatives", "managers", "userEmails", "memberDetails") -> staff(name).filterNotNull()
            else -> emptyFlow()
        }
        override fun listenUsers(organizationId: String): Flow<PlannedRows> = users.filterNotNull()
        override fun listenOrganization(organizationId: String): Flow<PlannedRows> = organization.filterNotNull()
        override fun listenDocument(path: String): Flow<PlannedRows> =
            if ("/orgMemberships/" in path) membership(path.split('/')[1]).filterNotNull() else people.getOrPut(path) { MutableStateFlow(null) }.filterNotNull()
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
     * 1.189.0 step 7: Sam's account is saved while the list is open (his name, or his level in his own company). The document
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
        listener.person("sam").value = rows(StoredDocument("sam", obj("organizationId" to "org-2", "role" to "manager", "firstName" to "Samuel")))
        runCurrent()
        assertEquals(listOf("ann admin null", "sam operative none"), seen.last())
        assertEquals("the change itself is there", "operative" to "Samuel", changed.last().let { it.text("role") to it.text("firstName") })
        // A new level here is this company's list's.
        listener.organization.value = company("ann" to "admin", "sam" to "manager")
        runCurrent()
        assertEquals(listOf("ann admin null", "sam manager none"), seen.last())
    }

    /**
     * Sam is PAYE in his own company, from 1 December: nobody's pay here (1.189.0), and since 1.195.0 not what his annual leave
     * goes by either (the type this company chose is on his pay profile here). Somebody at home here: their own, as before.
     */
    @Test fun theirLeaveNeverGoesByTheTypeOnTheirAccount() = runTest {
        val employment = obj("employmentType" to "paye", "employmentTypeTransitionFrom" to "self_employed", "employmentTypeEffectiveAt" to "1 December")
        val reads = "parseUserDocument" to { a: JsonArray ->
            val stored = a[1].jsonObject
            JsonObject(stored + ("id" to a[0]) + ("employmentTypeEffectiveAtMs" to if ("employmentTypeEffectiveAt" in stored) JsonPrimitive(1_796_083_200_000) else JsonNull))
        }
        val people = mutableListOf<List<JsonObject>?>()
        backgroundScope.launch { organization(CannedEngine(answers + reads)).users.collect { people += (it as? Live.Rows)?.items } }
        listener.users.value = rows(StoredDocument("ann", JsonObject(ann.data + employment)))
        listener.organization.value = company("ann" to "admin", "sam" to "operative")
        listener.person("sam").value = rows(StoredDocument("sam", JsonObject(sam.data + employment)))
        listener.staff("memberDetails").value = rows()
        runCurrent()
        val (annHere, samHere) = people.last()!!
        val leave = JsonObject(obj("employmentType" to "paye", "employmentTypeTransitionFrom" to "self_employed") + ("employmentTypeEffectiveAt" to JsonPrimitive(1_796_083_200_000)))
        assertEquals("somebody at home here: their own", leave, LeaveBalanceInputs.storedEmployment(annHere))
        assertEquals("his leave: nothing of his account", JsonObject(emptyMap()), LeaveBalanceInputs.storedEmployment(samHere))
        assertEquals(null, leaveCompanies(session, annHere))
        assertEquals(LeaveCompanies("org-1", JsonPrimitive("org-2")), leaveCompanies(session, samHere.also { assertEquals(MemberDetailsRead.Loaded, it.detailsHere) }))
    }

    private val phone = obj("mobileNumber" to "07700 900001", "tradeTypePreset" to "plumber")

    /** What each person on the list has of [phone], and how far the read of their details here is. */
    private fun TestScope.details(engine: CannedEngine = CannedEngine(answers)): List<List<String>> {
        val out = mutableListOf<List<String>>()
        backgroundScope.launch {
            organization(engine).users.collect { live ->
                (live as? Live.Rows)?.items?.map { "${it.text("id")} ${it.text("mobileNumber")} ${it.text("tradeTypePreset")} ${it.detailsHere}" }?.let { if (out.lastOrNull() != it) out += it }
            }
        }
        return out
    }

    /**
     * 1.195.0: of Sam, whose own company is another one, the list has this company's own details (`memberDetails/{uid}`), live,
     * and never his account's; Ann, at home here, keeps hers and is never asked for. Failed before: his number was the other company's.
     */
    @Test fun aVisitorHasThisCompanysOwnDetails() = runTest {
        val seen = details()
        listener.staff("memberDetails").value = null
        listener.users.value = rows(StoredDocument("ann", JsonObject(ann.data + phone)))
        listener.organization.value = company("ann" to "admin", "sam" to "operative")
        listener.person("sam").value = rows(StoredDocument("sam", JsonObject(sam.data + phone)))
        runCurrent()
        val annHere = "ann 07700 900001 plumber null"
        assertEquals("the list does not wait for the record", listOf(annHere, "sam null null Loading"), seen.last())
        assertFalse("never the account's, not even at first", seen.any { list -> list.any { it.startsWith("sam 07700 900001") } })
        listener.staff("memberDetails").value = rows(StoredDocument("SAM", obj("mobileNumber" to "07700 900222")))
        runCurrent()
        assertEquals(listOf(annHere, "sam 07700 900222 null Loaded"), seen.last())
        // An admin here takes it off; the server says there is no record.
        listener.staff("memberDetails").value = rows()
        runCurrent()
        assertEquals(listOf(annHere, "sam null null Loaded"), seen.last())
        // Refused, then answered again.
        listener.staff("memberDetails").value = rows(failed = 1)
        runCurrent()
        assertEquals(listOf(annHere, "sam null null Failed"), seen.last())
        listener.staff("memberDetails").value = rows(StoredDocument("sam", phone))
        runCurrent()
        assertEquals(listOf(annHere, "sam 07700 900001 plumber Loaded"), seen.last())
    }

    /** Nothing from the server: a record this phone holds counts, and of somebody without one it is not known after a few seconds. */
    @Test fun withoutTheServerOnlyWhatThePhoneHoldsIsKnown() = runTest {
        val seen = details()
        listener.users.value = rows(ann)
        listener.organization.value = company("ann" to "admin", "sam" to "operative", "vi" to "manager")
        for (id in listOf("sam", "vi")) listener.person(id).value = rows(StoredDocument(id, sam.data))
        listener.staff("memberDetails").value = PlannedRows(listOf(StoredDocument("sam", phone)), fromCache = true, failedSources = 0)
        runCurrent()
        assertEquals(listOf("ann null null null", "sam 07700 900001 plumber Loaded", "vi null null Loading"), seen.last())
        advanceTimeBy(ComplianceData.OFFLINE_WAIT_MS + 1)
        assertEquals(listOf("ann null null null", "sam 07700 900001 plumber Loaded", "vi null null Failed"), seen.last())
        listener.staff("memberDetails").value = rows(StoredDocument("sam", phone))
        runCurrent()
        assertEquals("vi null null Loaded", seen.last().last())
    }

    /** Nobody visiting: the records are not read. Without the rulebook's word for them nobody visiting is shown with the account's. */
    @Test fun theRecordsAreReadOnlyForSomebodyVisiting() = runTest {
        details()
        listener.users.value = rows(ann)
        listener.organization.value = company("ann" to "admin")
        runCurrent()
        assertFalse("memberDetails" in listener.staff)
        val out = mutableListOf<Any?>()
        backgroundScope.launch { organization(CannedEngine(answers - "detailsKeptHere")).users.collect { out += it } }
        listener.organization.value = company("ann" to "admin", "sam" to "operative")
        listener.person("sam").value = rows(sam)
        runCurrent()
        assertEquals(Live.RulesUnavailable, out.last())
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

    /** Whoever the server refuses still works here, so the page can say so: not one whose account is gone, or was read before. */
    @Test fun theListNamesWhoTheServerDoesNotShow() = runTest {
        val people = mutableListOf<Live>()
        val org = organization()
        backgroundScope.launch { org.users.collect { people += it } }
        fun hidden() = (people.last() as Live.Rows).hiddenIds
        listener.users.value = rows(ann)
        listener.organization.value = company("sam" to "manager", "refused" to "operative", "failed" to "operative", "gone" to "operative")
        listener.person("sam").value = rows(sam)
        listener.person("refused").value = rows(failed = 1).copy(refused = true)
        listener.person("failed").value = rows(failed = 1)
        listener.person("gone").value = rows()
        runCurrent()
        assertEquals(setOf("refused"), hidden())
        listener.person("sam").value = rows(sam, failed = 1).copy(fromCache = true, refused = true)
        runCurrent()
        assertEquals(setOf("refused"), hidden())
        listener.person("refused").value = rows()
        runCurrent()
        assertEquals(emptySet<String>(), hidden())
    }

    /** Their own company's subscription lapsed, say: the server hides their account, and they still work here. */
    @Test fun someoneReadBeforeAndRefusedNowStaysOnTheList() = runTest {
        val seen = seen()
        listener.users.value = rows(ann)
        listener.organization.value = company("sam" to "manager")
        listener.person("sam").value = rows(sam)
        runCurrent()
        listener.person("sam").value = rows(sam, failed = 1).copy(fromCache = true, refused = true)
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
        // The company's own details of Sam (1.195.0) are not somebody still to come.
        listener.staff("memberDetails").value = null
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

    /** Warnings opens the person behind a card from this list: somebody whose own company is another one is on it too. */
    @Test fun theWarningsPageKnowsAVisitorsAccount() = runTest {
        val sources = ScheduleSources(CannedEngine(answers), organization(), listener, session, backgroundScope, { 1_800_000_000_000 })
        val seen = mutableListOf<List<String>>()
        backgroundScope.launch { WarningsData(CannedEngine(answers), sources, { _, _ -> emptyFlow() }).storedUsers.collect { list -> seen += list.map { it.id } } }
        listener.users.value = rows(ann)
        listener.lineManagers.value = rows()
        listener.organization.value = company("ann" to "admin", "sam" to "operative")
        listener.person("sam").value = rows(sam)
        runCurrent()
        assertEquals(listOf("ann", "sam"), seen.last())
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
        val visiting = session.copy(uid = "sam", otherCompany = OrganizationSessionInputs(JsonObject(obj("role" to "manager") + ("projects" to JsonPrimitive(false))), "operative", "ann", null))
        val org = organization(session = visiting)
        val seen = seen(org.users)
        val stored = mutableListOf<StoredRoster>()
        backgroundScope.launch { org.storedRoster.collect { stored += it } }
        listener.users.value = rows(ann)
        listener.organization.value = company("ann" to "admin", "sam" to "operative", "noco" to "operative")
        listener.person("sam").value = rows(sam)
        listener.person("noco").value = rows(StoredDocument("noco", JsonObject(obj("role" to "manager") + ("materials" to JsonPrimitive(true)))))
        runCurrent()
        assertEquals("with no company on the account the level is the one on this company's list (1.189.0)", listOf("ann admin null", "sam manager none", "noco operative none"), seen.last())
        assertEquals("a document that names no company is at home here", setOf("sam"), stored.last().visitingIds)
        fun toggles(vararg of: Pair<String, Boolean>) = JsonObject(of.associate { (key, on) -> key to JsonPrimitive(on) })
        assertEquals("their session's membership; the account that names no company", mapOf("sam" to toggles("projects" to false), "noco" to toggles("materials" to true, "projects" to false)), stored.last().togglesHeld)
    }

    // MARK: - 1.197.0 (§11, P950): whose account names no company

    /**
     * On the row of every page and on the stored one, worked out again on each read of the account as it is stored: never of
     * somebody whose account names a company, whose read the server refused or that failed, or who is gone.
     */
    @Test fun somebodyWhoseAccountNamesNoCompanyHasItOnTheirRow() = runTest {
        val people = mutableListOf<Live>()
        val stored = mutableListOf<StoredRoster>()
        val org = organization()
        backgroundScope.launch { org.users.collect { people += it } }
        backgroundScope.launch { org.storedRoster.collect { stored += it } }
        fun saying(): Pair<Map<String?, JsonElement?>, Map<String?, JsonElement?>> {
            fun of(rows: List<JsonObject>) = rows.filter { "accountNamesNoCompany" in it }.associate { it.text("id") to it["accountNamesNoCompany"] }
            return of((people.last() as Live.Rows).items) to of(stored.last().people())
        }
        fun these(vararg ids: String) = ids.associate<String, String?, JsonElement?> { it to JsonPrimitive(true) }.let { it to it }
        fun admin(id: String, company: JsonElement? = null) = StoredDocument(id, JsonObject(obj("role" to "admin") + listOfNotNull(company?.let { "organizationId" to it })))

        // Whatever somebody stored under that name says nothing.
        listener.users.value = rows(StoredDocument("ann", JsonObject(ann.data + ("accountNamesNoCompany" to JsonPrimitive(true)))))
        listener.lineManagers.value = rows()
        listener.organization.value = company(*listOf("ann", "none", "null", "blank", "path", "sam", "refused", "failed", "gone").map { it to "admin" }.toTypedArray())
        listener.person("none").value = rows(admin("none"))
        listener.person("null").value = rows(admin("null", JsonNull))
        listener.person("blank").value = rows(admin("blank", JsonPrimitive("  ")))
        listener.person("path").value = rows(admin("path", JsonPrimitive("organizations/org-2")))
        listener.person("sam").value = rows(sam)
        // Refused now, or not read: what is still held is an older copy.
        listener.person("refused").value = rows(admin("refused"), failed = 1).copy(refused = true)
        listener.person("failed").value = rows(admin("failed"), failed = 1)
        listener.person("gone").value = rows()
        runCurrent()
        assertEquals(listOf("ann", "none", "null", "blank", "path", "sam", "refused", "failed"), (people.last() as Live.Rows).items.map { it.text("id") })
        assertEquals(these("none", "null", "blank"), saying())
        assertEquals("everybody once, as stored", stored.last().rows.documents.map { it.id }, stored.last().people().map { it.text("id") })

        // The refused one is read after all, and another's account names a company from now on: this one, or the other.
        listener.person("refused").value = rows(admin("refused"))
        listener.person("none").value = rows(admin("none", JsonPrimitive("org-2")))
        listener.users.value = rows(ann, StoredDocument("blank", obj("organizationId" to "org-1", "role" to "admin")))
        runCurrent()
        assertEquals(these("null", "refused"), saying())

        // The next read of one is refused: it is not known any more.
        listener.person("null").value = rows(admin("null", JsonNull), failed = 1).copy(refused = true)
        runCurrent()
        assertEquals(these("refused"), saying())

        val without = seen(organization(CannedEngine(answers - "documentOrganizationId")).users)
        runCurrent()
        assertEquals("never left out for want of an answer", Live.RulesUnavailable, without.last())
    }

    /** The signed-in person in a company their account does not name: read as stored, before the open company is filled in for them. */
    @Test fun theSignedInPersonsOwnAccountIsReadAsStored() = runTest {
        val on = JsonObject(mapOf("projects" to JsonPrimitive(true)))
        for ((account, expected) in listOf(StoredDocument("sam", JsonObject(obj("role" to "admin") + on)) to setOf("sam"), StoredDocument("sam", JsonObject(sam.data + on)) to emptySet())) {
            val visiting = session.copy(uid = "sam", otherCompany = OrganizationSessionInputs(obj("role" to "manager"), "operative", "ann", null))
            val stored = mutableListOf<StoredRoster>()
            val org = organization(session = visiting)
            val collecting = backgroundScope.launch { org.storedRoster.collect { stored += it } }
            listener.users.value = rows(ann)
            listener.organization.value = company("ann" to "admin", "sam" to "operative")
            listener.person("sam").value = rows(account)
            runCurrent()
            assertEquals("the row names the open company", JsonPrimitive("org-1"), stored.last().people().first { it.text("id") == "sam" }["organizationId"])
            assertEquals(expected, stored.last().namingNoCompany)
            // The toggles kept by a change of user type: the account's where it names no company, else their membership's (none here).
            val held = if (expected.isEmpty()) JsonObject(emptyMap()) else JsonObject(on + ("materials" to JsonPrimitive(false)))
            assertEquals(mapOf("sam" to held), stored.last().togglesHeld)
            collecting.cancel()
        }
    }

    // MARK: - 1.191.0 (§11): whether they are active here

    private fun flagged(id: String, home: String?, isActive: Boolean, vararg more: Pair<String, String>) =
        StoredDocument(id, JsonObject(obj("role" to "manager", *more) + listOfNotNull(home?.let { "organizationId" to JsonPrimitive(it) }) + ("isActive" to JsonPrimitive(isActive))))
    private fun membership(accountActive: Boolean) = rows(StoredDocument("org-1", JsonObject(mapOf("role" to JsonPrimitive("operative"), "accountActive" to JsonPrimitive(accountActive)))))
    private fun entry(id: String, isActive: Boolean, vararg more: Pair<String, String>) = StoredDocument(id, JsonObject(obj(*more) + ("isActive" to JsonPrimitive(isActive))))

    /** Each list in turn: who is on or off on it. A live page of everybody ([OrganizationData.users]) and the stored roster say the same. */
    private fun TestScope.status(session: Session = this@OrganizationVisitorsTest.session): Pair<List<Map<String?, Boolean>>, List<StoredRoster>> {
        val org = organization(session = session)
        val lists = mutableListOf<Map<String?, Boolean>>()
        val stored = mutableListOf<StoredRoster>()
        backgroundScope.launch { org.users.collect { live -> lists += (live as Live.Rows).items.associate { it.text("id") to (it["isActive"] != JsonPrimitive(false)) } } }
        backgroundScope.launch { org.storedRoster.collect { stored += it } }
        listener.lineManagers.value = rows()
        return lists to stored
    }

    private val manager = session.copy(uid = "max", email = "max@test.example", permissionLevel = "manager")

    /** An administrator: their membership here says it, live, and never the status on their account. */
    @Test fun anAdminSeesTheStatusOfTheirMembershipHere() = runTest {
        val (lists, stored) = status()
        listener.users.value = rows(flagged("ann", "org-1", true), flagged("off", "org-1", false))
        listener.organization.value = company("ann" to "admin", "off" to "operative", "sam" to "operative", "kim" to "operative", "noco" to "operative")
        // Sam was turned off here and is on in his own company; Kim the other way round.
        listener.person("sam").value = rows(flagged("sam", "org-2", true))
        listener.membership("sam").value = membership(accountActive = false)
        listener.person("kim").value = rows(flagged("kim", "org-2", false))
        listener.membership("kim").value = membership(accountActive = true)
        // An account that names no company: its own status, as somebody of this company.
        listener.person("noco").value = rows(flagged("noco", null, false))
        runCurrent()
        val expected = mapOf<String?, Boolean>("ann" to true, "off" to false, "sam" to false, "kim" to true, "noco" to false)
        assertEquals(expected, lists.last())
        assertEquals(expected, stored.last().rows.documents.associate { it.id to (it.data["isActive"] != JsonPrimitive(false)) })
        assertEquals(emptyMap<String, StatusUnread>(), stored.last().statusUnread)
        assertFalse("this company's own people have no membership read", "users/off/orgMemberships/org-1" in listener.memberships)
        // Turned on again on another device.
        listener.membership("sam").value = membership(accountActive = true)
        runCurrent()
        assertEquals(true, lists.last()["sam"])
        // A save on his account in his own company changes nothing here.
        listener.person("sam").value = rows(flagged("sam", "org-2", false))
        runCurrent()
        assertEquals(true, lists.last()["sam"])
    }

    /**
     * 1.195.0, step 5: for whoever may read it, the level and the toggles are the ones on their membership here; a role that names
     * no level leaves the level as this company's list has it, with the toggles it holds.
     */
    @Test fun theirLevelAndTogglesAreTheirMemberships() = runTest {
        val rules = answers + mapOf<String, (JsonArray) -> JsonElement>(
            "effectivePermissions" to { a ->
                val held = a[0].jsonObject["permissions"] as? JsonObject
                JsonObject(listOf("materials", "projects").associateWith { held?.get(it) ?: JsonPrimitive(false) })
            },
        )
        val seen = mutableListOf<List<String>>()
        val stored = mutableListOf<StoredRoster>()
        val org = organization(CannedEngine(rules))
        backgroundScope.launch { org.storedRoster.collect { stored += it } }
        backgroundScope.launch {
            org.users.collect { live ->
                seen += (live as Live.Rows).items.filter { it.text("id") != "ann" }.map { "${it.text("id")} ${it.text("role")} ${it["materials"]} ${it["projects"]}" }
            }
        }
        listener.users.value = rows(ann)
        listener.organization.value = company("ann" to "admin", "sam" to "operative", "kim" to "admin", "lee" to "admin", "noa" to "admin")
        listener.person("sam").value = rows(StoredDocument("sam", JsonObject(sam.data + ("projects" to JsonPrimitive(true)))))
        listener.person("kim").value = rows(StoredDocument("kim", sam.data))
        listener.person("lee").value = rows(StoredDocument("lee", sam.data))
        listener.person("noa").value = rows(StoredDocument("noa", JsonObject(mapOf("role" to JsonPrimitive("operative"), "projects" to JsonPrimitive(true)))))
        listener.membership("sam").value = rows(StoredDocument("org-1", JsonObject(mapOf("role" to JsonPrimitive("manager"), "permissions" to JsonObject(mapOf("materials" to JsonPrimitive(true)))))))
        listener.membership("kim").value = rows(StoredDocument("org-1", JsonObject(mapOf("role" to JsonPrimitive("member"), "permissions" to JsonObject(mapOf("materials" to JsonPrimitive(true)))))))
        listener.lineManagers.value = rows()
        runCurrent()
        assertEquals(listOf("sam manager true false", "kim admin true false", "lee admin false false", "noa admin false false"), seen.last())
        // What each holds is kept beside it, for a change of user type: nothing where there is no membership, and the account's own
        // where the account names no company.
        val held = JsonObject(mapOf("materials" to JsonPrimitive(true)))
        assertEquals(mapOf("sam" to held, "kim" to held, "noa" to JsonObject(mapOf("materials" to JsonPrimitive(false), "projects" to JsonPrimitive(true)))), stored.last().togglesHeld)
        listener.membership("sam").value = rows(StoredDocument("org-1", JsonObject(mapOf("role" to JsonPrimitive("manager"), "projects" to JsonPrimitive(false), "permissions" to held))))
        runCurrent()
        assertEquals("live", JsonObject(held + ("projects" to JsonPrimitive(false))), stored.last().togglesHeld["sam"])
    }

    /** RULEBOOK §14: only whoever made this company is Super Admin here. Failed before: a mark on their membership made them it too. */
    @Test fun aMarkOnTheirMembershipMakesNobodySuperAdmin() = runTest {
        val level = answers.getValue("organizationLevelFor")
        // As the rule: its answer has the mark on a membership, and whoever made the company is it.
        val engine = CannedEngine(answers + ("organizationLevelFor" to { a: JsonArray ->
            val ask = a[0].jsonObject
            val marked = (ask["membership"] as? JsonObject)?.get("isSuperAdmin") == JsonPrimitive(true) || ask.text("creatorUserId") == ask.text("userId")
            JsonObject(level(a).jsonObject + ("isSuperAdmin" to JsonPrimitive(marked)))
        }))
        val mark = "isSuperAdmin" to JsonPrimitive(true)
        suspend fun here(creator: String?) =
            engine.personHere("org-1", StoredDocument("sam", JsonObject(sam.data + mark)), "admin", creator, JsonObject(mapOf("role" to JsonPrimitive("admin"), mark)))!!.document.data
        for (creator in listOf("ann", null)) assertEquals("made by $creator", "admin" to JsonPrimitive(false), here(creator).let { it.text("role") to it["isSuperAdmin"] })
        assertEquals(JsonPrimitive(true), here("sam")["isSuperAdmin"])
    }

    /** A manager may not read the membership: it is never asked for, and this company's own entries for them say it. */
    @Test fun aManagerSeesTheStatusOfThisCompanysEntries() = runTest {
        val (lists, stored) = status(manager)
        listener.users.value = rows(flagged("ann", "org-1", true))
        listener.organization.value = company("ann" to "admin", "sam" to "operative", "kim" to "operative", "lee" to "operative", "liv" to "manager", "max2" to "operative")
        listener.person("sam").value = rows(flagged("sam", "org-2", true, "email" to "sam@test.example"))
        // Only the link says that an entry is Liv's, and only the company's claim on another email that one is Max's.
        listener.person("liv").value = rows(flagged("liv", "org-2", true))
        listener.person("max2").value = rows(flagged("max2", "org-2", true, "email" to "new@test.example"))
        listener.person("kim").value = rows(flagged("kim", "org-2", false, "email" to "kim@test.example"))
        listener.person("lee").value = rows(flagged("lee", "org-2", false, "email" to "lee@test.example"))
        listener.staff("operatives").value = rows(entry("op1", false, "email" to "sam@test.example"), entry("op2", false, "email" to "lee@test.example"), entry("op3", false, "email" to "old@test.example"))
        listener.staff("managers").value = rows(entry("mg1", true, "userId" to "kim"), entry("mg2", false, "linkedUserId" to "liv"))
        // The entry on Lee's email is somebody else's by the company's own claim.
        listener.staff("userEmails").value = rows(StoredDocument("lee@test.example", obj("userId" to "ann")), StoredDocument("old@test.example", obj("userId" to "max2")))
        runCurrent()
        assertEquals(mapOf<String?, Boolean>("ann" to true, "sam" to false, "kim" to true, "lee" to true, "liv" to false, "max2" to false), lists.last())
        assertEquals(emptyMap<String, StatusUnread>(), stored.last().statusUnread)
        assertEquals("never asked for", emptySet<String>(), listener.memberships.keys.toSet())
        // An administrator turns him on again.
        listener.staff("operatives").value = rows(entry("op1", true, "email" to "sam@test.example"))
        runCurrent()
        assertEquals(true, lists.last()["sam"])
    }

    /** Whoever made the company may read the memberships, whatever level they have. */
    @Test fun theCreatorReadsTheMemberships() = runTest {
        val (lists, _) = status(manager.copy(uid = "ann"))
        listener.users.value = rows(flagged("ann", "org-1", true))
        listener.organization.value = company("ann" to "manager", "sam" to "operative")
        listener.person("sam").value = rows(flagged("sam", "org-2", true))
        listener.membership("sam").value = membership(accountActive = false)
        runCurrent()
        assertEquals(mapOf<String?, Boolean>("ann" to true, "sam" to false), lists.last())
    }

    /** Still coming: he is not listed with a status nobody has read. Failed: the list says it could not be read, and Edit user which one. */
    @Test fun aStatusStillComingOrNotReadIsSaid() = runTest {
        val (lists, stored) = status()
        listener.membership("sam").value = null
        listener.users.value = rows(flagged("ann", "org-1", true))
        listener.organization.value = company("ann" to "admin", "sam" to "operative")
        listener.person("sam").value = rows(flagged("sam", "org-2", false))
        runCurrent()
        assertEquals("nobody has said", mapOf<String?, Boolean>("ann" to true), lists.last())
        listener.membership("sam").value = PlannedRows(emptyList(), fromCache = true, failedSources = 1)
        runCurrent()
        assertEquals("with neither a membership nor an entry read: the rulebook's own answer", mapOf<String?, Boolean>("ann" to true, "sam" to true), lists.last())
        assertEquals(mapOf("sam" to StatusUnread(fromCache = true, failedSources = 1)), stored.last().statusUnread)
        assertEquals("the page says that something was not read", 1, stored.last().rows.failedSources)
        assertFalse(stored.last().whole)
        // Read after all.
        listener.membership("sam").value = membership(accountActive = false)
        runCurrent()
        assertEquals(false, lists.last()["sam"])
        assertEquals(emptyMap<String, StatusUnread>() to 0, stored.last().let { it.statusUnread to it.rows.failedSources })
    }

    /** The signed-in person's own row has the status of their session, and nothing more is read for it. */
    @Test fun theSignedInVisitorsOwnStatusIsNotAskedFor() = runTest {
        val visiting = session.copy(uid = "sam", permissionLevel = "admin", otherCompany = OrganizationSessionInputs(obj("role" to "admin"), "admin", "ann", null))
        val (lists, _) = status(visiting)
        listener.users.value = rows(flagged("ann", "org-1", true))
        listener.organization.value = company("ann" to "admin", "sam" to "admin")
        listener.person("sam").value = rows(sam)
        runCurrent()
        assertEquals(mapOf<String?, Boolean>("ann" to true, "sam" to true), lists.last())
        assertEquals(emptySet<String>(), listener.memberships.keys.toSet())
    }

    @Test fun withoutTheRulesOnTheStatusNobodyIsShownWithOne() = runTest {
        for (missing in listOf("isActiveHere", "ownStaffRows")) {
            val seen = seen(CannedEngine(answers - missing))
            listener.users.value = rows(ann)
            listener.organization.value = company("ann" to "admin", "sam" to "operative")
            listener.person("sam").value = rows(sam)
            runCurrent()
            assertEquals(missing, Live.RulesUnavailable, seen.last())
        }
    }
}
