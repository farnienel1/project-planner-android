package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.Timestamp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.rulebook.AccountTypeChange
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.accountTypeChangeWrites
import us.projectplanner.android.rulebook.accountTypePermissions
import us.projectplanner.android.rulebook.memberDetailsNotLoadedMessage
import us.projectplanner.android.rulebook.membershipWithLevel
import us.projectplanner.android.rulebook.organizationLevelFor
import us.projectplanner.android.rulebook.organizationSessionUser
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.VisitingManagerAccess
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration.Companion.seconds

/**
 * The people pages and the profile summary from stored documents, through the readers and the people rules (RULEBOOK
 * §5, §8, §11), as the app runs them. Ada is the admin; Mia a manager with Operatives access; Ollie an operative who
 * reports to Mia; Pat a pending operative invite; Gus a ghost operative (no app login). Today is 8 December 2026.
 */
@RunWith(AndroidJUnit4::class)
class PeopleDataTest {
    private val engine get() = TestEngine.engine
    private val zone = "Europe/London"
    private val now = { Instant.parse("2026-12-08T10:00:00Z").toEpochMilli() }
    private fun doc(id: String, vararg pairs: Pair<String, Any?>) = StoredDocument(id, FirestoreJson.document(mapOf(*pairs)))
    private val patMail = "pat@example.test"

    private fun stored() = mapOf(
        "organization" to listOf(doc("orgA", "name" to "Acme Build", "countryCode" to "GB")),
        "users" to listOf(
            doc("ada", "organizationId" to "orgA", "role" to "admin", "adminAccess" to true, "firstName" to "Ada", "surname" to "Admin", "passwordSet" to true, "isActive" to true),
            doc("mia", "organizationId" to "orgA", "role" to "manager", "firstName" to "Mia", "surname" to "Manager", "passwordSet" to true, "isActive" to true, "manager" to true, "operatives" to true, "permissions" to mapOf("manager" to true, "operatives" to true)),
            doc(
                "ollie", "organizationId" to "orgA", "role" to "operative", "firstName" to "Ollie", "surname" to "Op", "passwordSet" to true, "isActive" to true,
                "assignedManagerUserIds" to listOf("mia"), "payBasis" to "day", "dayRate" to 150, "employmentType" to "self_employed",
                "tradeTypePreset" to "Electrician", "mobileNumber" to "07000 000000", "permissions" to mapOf("operativeMode" to true),
            ),
            doc("pat", "organizationId" to "orgA", "role" to "operative", "firstName" to "Pat", "surname" to "Pending", "email" to patMail, "passwordSet" to false, "assignedManagerUserIds" to listOf("mia"), "permissions" to mapOf("operativeMode" to true)),
            doc("gus", "organizationId" to "orgA", "role" to "operative", "firstName" to "Gus", "surname" to "Ghost", "ghost" to true, "isActive" to true, "assignedManagerUserIds" to listOf("mia"), "permissions" to mapOf("operativeMode" to true)),
        ),
        "operatives" to listOf(
            doc(
                "op-ollie", "firstName" to "Ollie", "lastName" to "Op", "linkedUserId" to "ollie", "isActive" to true,
                "qualifications" to listOf(mapOf("id" to "cscs", "name" to "CSCS"), mapOf("id" to "ipaf", "name" to "IPAF")),
                // CSCS expires on 20 December (inside a month), IPAF has no expiry.
                "qualificationExpiryDates" to mapOf("cscs" to Timestamp(Instant.parse("2026-12-20T12:00:00Z").epochSecond, 0)),
            ),
        ),
        "userEmails" to listOf(doc(patMail)),
    )

    /**
     * [failing] collections and document paths whose reads fail (a refused or offline read: no documents, one failed
     * source); [held] single documents that answer only once their gate opens; [retryAsks] says when somebody asks again;
     * [read] gets the name of each collection asked for.
     */
    private class Listener(
        private val stored: Map<String, List<StoredDocument>>,
        private val failing: Set<String> = emptySet(),
        private val held: Map<String, CompletableDeferred<Unit>> = emptyMap(),
        override val retryAsks: Flow<Unit>? = null,
        private val read: MutableList<String>? = null,
        /** The users list was not read and this phone has none of it: so many reads of it failed (0: no signal). */
        private val usersNotRead: Int? = null,
        /** Document paths the security rules refuse. */
        private val refused: Set<String> = emptySet(),
    ) : PlannedListener {
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> {
            read?.addAll(queries.map { it.collection })
            return if (queries.any { it.collection in failing }) flowOf(PlannedRows(emptyList(), false, 1))
            else flowOf(PlannedRows(queries.flatMap { stored[it.collection].orEmpty() }.distinctBy { it.id }, false, 0))
        }
        override fun listenUsers(organizationId: String) =
            flowOf(usersNotRead?.let { PlannedRows(emptyList(), fromCache = true, failedSources = it, serverAnswered = it > 0) } ?: PlannedRows(stored["users"].orEmpty(), false, 0))
        override fun listenOrganization(organizationId: String) = flowOf(PlannedRows(stored["organization"].orEmpty(), false, 0))
        override fun listenDocument(path: String) = flow {
            held[path]?.await()
            emit(if (path in refused) PlannedRows(emptyList(), true, 1, refused = true) else if (path in failing) PlannedRows(emptyList(), true, 1) else PlannedRows(stored[path].orEmpty(), false, 0))
        }
    }

    private suspend fun data(uid: String, docs: Map<String, List<StoredDocument>> = stored(), config: JsonObject? = null, failing: Set<String> = emptySet()): PeopleData =
        pages(uid, docs, config, failing).first

    /** Manage Users' data and Edit user's, on the same roster. */
    private suspend fun pages(
        uid: String,
        docs: Map<String, List<StoredDocument>>,
        config: JsonObject? = null,
        failing: Set<String> = emptySet(),
        held: Map<String, CompletableDeferred<Unit>> = emptyMap(),
        otherCompany: OrganizationSessionInputs? = null,
        rules: RulebookEngine = engine,
        asks: Flow<Unit>? = null,
        read: MutableList<String>? = null,
        usersNotRead: Int? = null,
        refused: Set<String> = emptySet(),
    ): Pair<PeopleData, EditUserData> {
        val account = (docs.getValue("users") + docs["users/$uid"].orEmpty()).first { it.id == uid }.data
        // In a second company the session has the rulebook's copy of them, as the app's own.
        val raw = if (otherCompany == null) account else engine.organizationSessionUser(
            "orgA", uid, account, otherCompany.membership, otherCompany.membersRole, otherCompany.creatorUserId, otherCompany.lineManagerRecord,
        )!!.user
        val person = (engine.call("parseUserDocument", JsonArray(listOf(
            JsonPrimitive(uid), raw, JsonObject(mapOf("timeZone" to JsonPrimitive(zone))),
        ))) as RuleAnswer.Value).json as JsonObject
        val level = (engine.call("permissionLevelOf", JsonArray(listOf(raw))) as RuleAnswer.Value).json.let { (it as JsonPrimitive).content }
        val session = Session(uid, person.text("email"), "orgA", "Acme Build", zone, level, person, raw, otherCompany = otherCompany)
        val listener = Listener(docs, failing, held, asks, read, usersNotRead, refused)
        val scope = CoroutineScope(Dispatchers.Default)
        val org = OrganizationData(rules, listener, session, flowOf(config), flowOf(emptyList()), scope, nowMs = now)
        val people = PeopleData(rules, org, listener, session, flowOf(PlatformConfigSnapshot(config, fromCache = false, failed = false)), scope, nowMs = now)
        return people to EditUserData(rules, listener, session, people, org)
    }

    private suspend fun people(uid: String, docs: Map<String, List<StoredDocument>> = stored()): PeopleState.Ready {
        val result = data(uid, docs).people.first { it !is PeopleState.Loading }
        assertTrue("got $result", result is PeopleState.Ready)
        return result as PeopleState.Ready
    }

    /**
     * On a real clock, as the lists are read: the test's own clock skips the page's wait for the server, and a list that is
     * still being completed then reads as one that could not be read ([NotRead.after]).
     */
    private suspend fun person(viewer: String, id: String, docs: Map<String, List<StoredDocument>> = stored(), config: JsonObject? = null): PersonState {
        val pay = { s: PersonState -> s is PersonState.Ready && s.pay is ProfilePay.Loading }
        val page = data(viewer, docs, config).person(id)
        return withContext(Dispatchers.Default) { page.first { it !is PersonState.Loading && !pay(it) } }
    }

    private fun PeopleState.Ready.ids(kind: String) = lists.getValue(kind).map { it.person.text("id") }

    /** Known issue #1227: Users, Managers and Operatives that were not read are not empty lists. */
    @Test fun peopleWhoWereNotReadAreNotNobody() = runTest(timeout = 120.seconds) {
        for ((failed, said) in listOf(null to null, 0 to NotRead.WAITING, 1 to NotRead.FAILED)) {
            val state = pages("ada", stored(), usersNotRead = failed).first.people.first { it !is PeopleState.Loading }
            assertEquals("failed reads: $failed", said, (state as PeopleState.Ready).unread)
        }
    }

    @Test fun theListsAreTheRulebooks() = runTest(timeout = 120.seconds) {
        val s = people("ada")
        assertEquals(listOf("ada"), s.ids("admins"))
        assertEquals(listOf("mia"), s.ids("managers"))
        // Sorted by name; Pat's invite is claimed, so it stays as a pending row.
        assertEquals(listOf("gus", "ollie", "pat"), s.ids("operatives"))
        assertEquals(listOf("active", "active", "pending"), s.lists.getValue("operatives").map { it.segment })
        assertEquals(listOf("No app login", "", ""), s.lists.getValue("operatives").map { it.ghostBadge })
        // `staffTradeLabel` (1.125.0 P197): the preset, else "—".
        assertEquals(listOf("—", "Electrician", "—"), s.lists.getValue("operatives").map { it.trade })
        assertEquals(true, s.viewerIsAdmin)
    }

    /** Vi's membership of this company, which says whether they are active here. */
    private val visitorMembership = "users/vi/orgMemberships/orgA"

    /** Vi: an admin on 200 a day in her own company, turned off there; an operative here, whose line manager is Mia. */
    private fun withVisitor(membership: StoredDocument? = null, creator: String? = null): Map<String, List<StoredDocument>> {
        val vi = doc(
            "vi", "organizationId" to "orgB", "role" to "admin", "adminAccess" to true, "firstName" to "Vi", "surname" to "Visitor", "email" to "vi@example.test",
            "passwordSet" to true, "isActive" to false, "payBasis" to "day", "dayRate" to 200, "employmentType" to "self_employed",
        )
        return withMembers(mapOf("ada" to "admin", "mia" to "manager", "ollie" to "operative", "vi" to "operative"), creator) + mapOf(
            "users/vi" to listOf(vi), "memberLineManagers" to listOf(doc("vi", "assignedManagerUserIds" to listOf("mia"))),
            visitorMembership to listOfNotNull(membership),
        )
    }

    private suspend fun visitorsPage(
        viewer: String, membership: StoredDocument? = null, creator: String? = null, config: JsonObject = JsonObject(emptyMap()), docs: Map<String, List<StoredDocument>> = emptyMap(),
        failing: Set<String> = emptySet(), refused: Set<String> = emptySet(),
    ): EditUserState.Ready =
        pages(viewer, withVisitor(membership, creator) + docs, config = config, failing = failing, refused = refused).second.state("vi")
            .first { it is EditUserState.Ready && it.linkedRow != null && it.selectedLineManagerIds == listOf("mia") && it.summary.pay !is ProfilePay.Loading } as EditUserState.Ready

    /**
     * Known issues #594 and #734: a member whose users document names another company is on Manage Users at their level
     * here, and an admin opens Edit user for them, as on the website and the iPhone. Active is what their membership of
     * this company says, not their own company's flag.
     */
    @Test fun aMemberFromAnotherCompanyIsListedAndEdited() = runTest(timeout = 120.seconds) {
        val (people, edit) = pages("ada", withVisitor())
        val listed = people.people.first { it is PeopleState.Ready && "vi" in it.ids("operatives") } as PeopleState.Ready
        assertEquals(listOf("ada"), listed.ids("admins"))

        val vi = visitorsPage("ada")
        assertEquals(true to true, vi.canEdit to vi.canWriteName)
        assertEquals("operative", vi.level)
        assertEquals(listOf(true, true, true), listOf(vi.canChangeLineManager, vi.sections.changeUserType, vi.sections.activeAction))
        assertEquals("no membership of its own: active here, off in her own company", true to true, vi.active to vi.activeKnown)
        val off = visitorsPage("ada", doc("orgA", "role" to "operative", "accountActive" to false))
        assertEquals(false to true, off.active to off.activeKnown)
        // Known issue #878: Manage users says the same, never the status in her own company.
        for (here in listOf(true, false)) {
            val rows = pages("ada", withVisitor(doc("orgA", "role" to "operative", "accountActive" to here))).first.people
                .first { it is PeopleState.Ready && "vi" in it.ids("operatives") } as PeopleState.Ready
            assertEquals(JsonPrimitive(here), rows.lists.getValue("operatives").first { it.person.text("id") == "vi" }.person["isActive"])
        }

        // Somebody at home here opens as before, with the visitor in the roster their checks read.
        val ollie = edit.state("ollie").first { it is EditUserState.Ready && it.storedRoster.any { row -> row.text("id") == "vi" } } as EditUserState.Ready
        assertEquals(1, ollie.storedRoster.count { it.text("id") == "ollie" })
    }

    /**
     * The real rules: a change of Vi's user type starts from the toggles her membership of this company holds, not from those an
     * admin reads as on, nor from her own company's. A stored "signs their own timesheet" is kept through manager and back.
     */
    @Test fun aChangeOfAVisitorsTypeKeepsHerMembershipsToggles() = runTest(timeout = 120.seconds) {
        fun toggles(vararg on: Pair<String, Boolean>) = JsonObject(on.associate { (key, value) -> key to JsonPrimitive(value) })
        suspend fun written(role: String, kind: String, held: JsonObject?): Pair<JsonObject, JsonObject> {
            val membership = StoredDocument("orgA", JsonObject(listOfNotNull("role" to JsonPrimitive(role), held?.let { "permissions" to it }).toMap()))
            val vi = visitorsPage("ada", membership)
            val sheet = engine.accountTypePermissions(kind, vi.beforeTypeChange)!!
            val plan = engine.accountTypeChangeWrites(namingOwnCompany(vi.beforeTypeChange), kind, "orgA", emptyList(), null, null, "ada") as AccountTypeChange.Plan
            assertEquals("nothing on her account", listOf("organizationMember", "membership"), plan.writes.map { it.kind })
            return sheet to plan.writes.last().permissions!!
        }
        fun on(permissions: JsonObject, vararg keys: String) = keys.map { permissions[it] == JsonPrimitive(true) }
        val held = toggles("adminAccess" to true, "operatives" to false, "weeklyReports" to false, "projects" to true, "timesheetSelfSign" to true)
        val keys = arrayOf("operatives", "weeklyReports", "projects", "timesheetSelfSign", "manager", "adminAccess")
        val (sheet, demoted) = written("admin", "manager", held)
        assertEquals(sheet, demoted)
        assertEquals(listOf(false, false, true, true, true, false), on(demoted, *keys))
        val (_, promoted) = written("manager", "admin", demoted)
        assertEquals(listOf(false, false, true, true, true, true), on(promoted, *keys))
        val (_, nothingHeld) = written("admin", "manager", null)
        assertEquals("none of her own company's, none by the level", listOf(false, false, false, false, true, false), on(nothingHeld, *keys))
        // A membership whose role names no level: the one on this company's list, with the toggles it holds.
        for (role in listOf("member", "")) {
            val vi = engine.personHere("orgA", withVisitor().getValue("users/vi").single(), "admin", "ada", JsonObject(mapOf("role" to JsonPrimitive(role), "permissions" to toggles("timesheetSelfSign" to true))))!!.document.data
            assertEquals(role, listOf("admin", "true", "true"), listOf("role", "timesheetSelfSign", "adminAccess").map { (vi[it] as JsonPrimitive).content })
        }
        // Unless one of those toggles says a level: then the list and the sign-in have her at the same one.
        for (role in listOf("member", "")) for ((toggle, level) in listOf("manager" to "manager", "adminAccess" to "admin", "projects" to "operative")) {
            val membership = JsonObject(mapOf("role" to JsonPrimitive(role), "permissions" to toggles(toggle to true)))
            val vi = engine.personHere("orgA", withVisitor().getValue("users/vi").single(), "operative", "ada", membership)!!.document.data
            assertEquals("$role $toggle", level, (vi["role"] as JsonPrimitive).content)
            val signsIn = engine.organizationLevelFor("orgA", "vi", JsonObject(mapOf("organizationId" to JsonPrimitive("orgB"))), "operative", "ada", engine.membershipWithLevel("orgA", "vi", membership, "operative"))
            assertEquals("$role $toggle, signed in", level, signsIn!!.level)
        }
        // An account that names no company keeps its own (known issue #1618).
        val account = JsonObject(withVisitor().getValue("users/vi").single().data - "organizationId" + toggles("weeklyReports" to false, "timesheetSelfSign" to true) + ("permissions" to toggles("operatives" to false, "projects" to true)))
        val company = withMembers(mapOf("ada" to "admin", "mia" to "manager", "ollie" to "operative", "vi" to "admin"), "ada")
        val noCompany = pages("ada", company + ("users/vi" to listOf(StoredDocument("vi", account))), config = JsonObject(emptyMap())).second.state("vi").first { it is EditUserState.Ready } as EditUserState.Ready
        assertEquals("admin", noCompany.level)
        assertEquals(listOf(false, false, true, true, true, false), on(engine.accountTypePermissions("manager", noCompany.beforeTypeChange)!!, *keys))
        // On the page itself an admin's are on, as before.
        assertEquals(JsonPrimitive(true), visitorsPage("ada", StoredDocument("orgA", JsonObject(mapOf("role" to JsonPrimitive("admin"), "permissions" to held)))).stored["weeklyReports"])
    }

    /**
     * 1.195.0, the real rules: Vi's number, trade and leave settings are this company's record of her, "Not set" where it has none and
     * "Not loaded" when it could not be read; never her account's. Ollie, whose own company this is, keeps his and has no such words.
     */
    @Test fun whatThisCompanyKeepsOfAVisitorIsItsOwn() = runTest(timeout = 120.seconds) {
        val account = withVisitor().let { docs ->
            val vi = docs.getValue("users/vi").single()
            docs + ("users/vi" to listOf(StoredDocument("vi", JsonObject(vi.data + mapOf("mobileNumber" to JsonPrimitive("07700 900001"), "tradeTypePreset" to JsonPrimitive("Plumber"), "annualLeaveDaysPerYear" to JsonPrimitive(31))))))
        }
        suspend fun edit(docs: Map<String, List<StoredDocument>>, failing: Set<String> = emptySet(), read: String) =
            pages("ada", docs, config = JsonObject(emptyMap()), failing = failing).second.state("vi")
                .first { it is EditUserState.Ready && it.person["detailsHere"] == JsonPrimitive(read) } as EditUserState.Ready
        val none = edit(account, read = "loaded")
        assertEquals(listOf("Not set", "Not set"), listOf(none.summary.mobileText, none.summary.trade))
        assertEquals(MemberDetailsShown("Not set", read = true, failed = null), none.details)
        assertTrue("the company's own days, not her account's", none.entitlement!!.daysPerYear != 31.0)
        val here = edit(account + ("memberDetails" to listOf(doc("vi", "mobileNumber" to "07700 900222", "tradeTypePreset" to "Electrician", "annualLeaveEnabled" to true, "annualLeaveDaysPerYear" to 22))), read = "loaded")
        assertEquals(listOf("07700 900222", "Electrician", 22.0), listOf(here.summary.mobileText, here.summary.trade, here.entitlement!!.daysPerYear))
        val failed = edit(account, failing = setOf("memberDetails"), read = "failed")
        assertEquals(listOf("Not loaded", "Not loaded", null), listOf(failed.summary.mobileText, failed.summary.trade, failed.entitlement))
        assertEquals(MemberDetailsShown("Not loaded", read = false, failed = engine.memberDetailsNotLoadedMessage()), failed.details)
        val ollie = pages("ada", account).second.state("ollie").first { it is EditUserState.Ready } as EditUserState.Ready
        assertEquals(listOf(null, null, "Electrician", "07000 000000"), listOf(ollie.details, ollie.summary.mobileText, ollie.summary.trade, ollie.person.text("mobileNumber")))
    }

    /**
     * Known issue #877 with rulebook 1.179.0 (P796): the rate on Vi's account is her own company's, never shown here (P811). What
     * this company pays her is its own to set, with private pay off too (1.189.0); Delete is not there; her mobile and photo are
     * refused in the rulebook's words when they are sent ([UserEditor], [ProfilePhotoSaver]). VAT and UTR are not shown
     * (`sensitiveProfileBoxesShown`, 1.187.0).
     */
    @Test fun aVisitorsPayTaxNumbersPhotoMobileAndAccountStayWithTheirOwnCompany() = runTest(timeout = 120.seconds) {
        val vi = visitorsPage("ada")
        assertEquals(nothingSet, vi.summary.pay)
        assertEquals(listOf(true, true, "Not set"), vi.pay!!.let { listOf(it.canChange, it.privatePay, it.typeNotSet) })
        assertEquals(listOf(null, null), listOf(vi.pay!!.amount.amount, vi.pay!!.rateShown))
        // Nor is it in the app's own list of people, which every timesheet, report and export here is worked out from (owner, 26 Dec 2026).
        val listed = pages("ada", withVisitor(), config = JsonObject(emptyMap())).first.people.first { it is PeopleState.Ready && "vi" in it.ids("operatives") } as PeopleState.Ready
        assertTrue(listed.lists.getValue("operatives").first { it.person.text("id") == "vi" }.person["dayRate"].let { it == null || it == JsonNull })
        assertEquals(SensitiveFields.OtherCompanys, vi.sensitive)
        assertEquals(listOf(true, true, false, false), listOf(vi.canChangePhoto, vi.canChangeMobile, vi.canDelete, vi.deleteAllowed))
        assertEquals("the row's rule is told what is so here", false to JsonPrimitive(true), vi.linkedRow!!.let { it.privatePay to it.profile["isActive"] })
        assertEquals("nor her email (1.187.0)", false to "Change this in Vi's own company.", vi.canChangeEmail to vi.emailElsewhereMessage)
        // The same company's own operative has every one of them, with the same switches.
        val ollie = pages("ada", withVisitor(), config = JsonObject(emptyMap())).second.state("ollie")
            .first { it is EditUserState.Ready && it.linkedRow != null && it.pay != null } as EditUserState.Ready
        assertTrue(ollie.sensitive is SensitiveFields.Shown)
        assertEquals(listOf(true, true, true, true), listOf(ollie.canChangePhoto, ollie.canChangeMobile, ollie.canDelete, ollie.deleteAllowed))
        assertTrue("an administrator changes their email too (1.182.0, P776)", ollie.canChangeEmail && !ollie.canChangeOwnEmail && ollie.emailElsewhereMessage == null)
        assertEquals(false, ollie.linkedRow!!.privatePay)
        assertEquals("his pay stays on his account", listOf(true, false, null), ollie.pay!!.let { listOf(it.canChange, it.privatePay, it.typeNotSet) })
    }

    /** What this company says of the pay of somebody of another one while it has chosen no type and set no rate. */
    private val nothingSet = ProfilePay.Shown("self_employed", "day", null, typeNotSet = "Not set", rateNotSet = "Rate not set")
    private val noConfig = JsonObject(emptyMap())
    private val visitorsPayProfile = "organizations/orgA/payProfiles/vi"

    /** This company's pay record for Vi. */
    private fun visitorsRecord(vararg pay: Pair<String, Any?>) = mapOf("organizations/orgA/payProfiles/vi" to listOf(doc("vi", "userId" to "vi", *pay)))

    /** 1.189.0: what this company pays Vi is its own record, private pay on or off, and hers to change here. */
    @Test fun aVisitorsPayIsThisCompanysToChange() = runTest(timeout = 120.seconds) {
        for (config in listOf(privatePay, noConfig)) {
            val vi = visitorsPage("ada", config = config, docs = visitorsRecord("employmentType" to "self_employed", "payBasis" to "hourly", "hourlyRate" to 25))
            assertEquals(ProfilePay.Shown("self_employed", "hourly", "£25.00"), vi.summary.pay)
            assertEquals(25.0 to "hourly", vi.pay!!.amount.let { it.amount to it.basis })
            assertEquals(listOf(true, true, null), vi.pay!!.let { listOf(it.canChange, it.privatePay, it.typeNotSet) })
            assertEquals("the row's rule is told the switch itself", config == privatePay, vi.linkedRow!!.privatePay)
        }
        // A rate from before 1.189.0, saved with no type beside it.
        val untyped = visitorsPage("ada", config = noConfig, docs = visitorsRecord("payBasis" to "day", "dayRate" to 90))
        assertEquals(ProfilePay.Shown("self_employed", "day", "£90.00", typeNotSet = "Not set"), untyped.summary.pay)
    }

    /**
     * 1.189.0 (7c): no record is "not set"; refused opens Edit user without her pay, and the rest can be saved; failed opens no
     * editor at all, in the rulebook's words. None of the three is ever taken for another.
     */
    @Test fun missingRefusedAndFailedAreKeptApart() = runTest(timeout = 120.seconds) {
        for (config in listOf(privatePay, noConfig)) {
            val missing = visitorsPage("ada", config = config)
            assertEquals(listOf(nothingSet, null, null), listOf(missing.summary.pay, missing.summary.payUnread, missing.payNotRead))

            val refused = visitorsPage("ada", config = config, refused = setOf(visitorsPayProfile))
            assertEquals(listOf(ProfilePay.Hidden, OtherCompanyPayUnread.Refused, null, null, true), listOf(refused.summary.pay, refused.summary.payUnread, refused.payNotRead, refused.pay, refused.canEdit))

            val failed = visitorsPage("ada", config = config, failing = setOf(visitorsPayProfile))
            assertEquals(
                listOf(ProfilePay.NotLoaded, OtherCompanyPayUnread.Failed, "This person's pay here could not be read. Check your connection and try again.", null),
                listOf(failed.summary.pay, failed.summary.payUnread, failed.payNotRead, failed.pay),
            )
        }
    }

    /**
     * P811: Vi is on 200 a day in her own company. With no rate of hers here, that 200 is neither shown nor what a save starts
     * from, private pay on or off, whether this company has no pay record for her or one without a rate.
     */
    @Test fun theRateOfAVisitorsOwnCompanyIsNeverThisCompanys() = runTest(timeout = 120.seconds) {
        for (config in listOf(privatePay, noConfig)) for ((docs, type) in listOf(emptyMap<String, List<StoredDocument>>() to "self_employed", visitorsRecord("employmentType" to "paye") to "paye")) {
            val vi = visitorsPage("ada", config = config, docs = docs)
            val pay = vi.pay!!
            val notSet = "Not set".takeIf { docs.isEmpty() }
            assertEquals(nothingSet.copy(employmentType = type, typeNotSet = notSet), vi.summary.pay)
            assertEquals(listOf(type, null, null, true, notSet), listOf(pay.terms.type, pay.amount.amount, pay.rateShown, pay.canChange, pay.typeNotSet))
            assertEquals("not in what a save is compared with", emptySet<String>(), pay.record.filterValues { it != JsonNull }.keys intersect setOf("payBasis", "dayRate", "hourlyRate"))
            // A new line manager can be saved; a rate is asked for once their type is changed to one that needs it.
            assertEquals(null, payRateRequired(engine, pay, null)!!.value)
            if (type == "paye") assertTrue(payRateRequired(engine, pay, EditPayChange(employmentType = "self_employed"))!!.value != null)
            else {
                // Nobody has chosen her type here: a rate needs one with it, and one can be saved before the rate.
                val rate = Answered(200.0)
                assertEquals("Choose PAYE or self-employed. The rate is saved together with it.", payRateRequired(engine, pay, EditPayChange(rate = rate))!!.value)
                for (chosen in listOf("paye", "self_employed")) {
                    assertEquals(null, payRateRequired(engine, pay, EditPayChange(employmentType = chosen))!!.value)
                    assertEquals(null, payRateRequired(engine, pay, EditPayChange(employmentType = chosen, rate = rate))!!.value)
                }
            }
        }
    }

    /**
     * Mia made this company, so `editUserAccess` lets her edit Vi though her own user type is manager: the page reads the
     * membership for her as for an admin.
     */
    @Test fun theCompanysCreatorIsToldWhetherAVisitorIsActiveHere() = runTest(timeout = 120.seconds) {
        for (on in listOf(true, false)) {
            val vi = visitorsPage("mia", doc("orgA", "role" to "operative", "accountActive" to on), creator = "mia")
            assertEquals(false to true, vi.viewerIsAdmin to vi.canEdit)
            assertEquals(on to true, vi.active to vi.activeKnown)
        }
    }

    /**
     * Known issue #877: "Change Super Admin" on one's own page. Ada is offered it in her own company, which she made. Cat made
     * this one too, and her own is another: she passes it on from here as well (1.191.0), to somebody of this company; Delete is
     * not there. What this company pays her is an administrator's to set here, so hers as well (`canChangePersonPay`, 1.189.0).
     */
    @Test fun inASecondCompanyItsCreatorIsOfferedChangeSuperAdmin() = runTest(timeout = 120.seconds) {
        val members = mapOf("ada" to "admin", "mia" to "manager", "ollie" to "operative", "cat" to "admin")
        val ada = pages("ada", withMembers(members, creator = "ada")).second.state("ada").first { it is EditUserState.Ready } as EditUserState.Ready
        assertEquals(true to true, ada.superAdmin to (ada.superAdminChange != null))

        val cat = doc(
            "cat", "organizationId" to "orgB", "role" to "operative", "firstName" to "Cat", "surname" to "Creator", "email" to "cat@example.test",
            "passwordSet" to true, "isActive" to true, "payBasis" to "day", "dayRate" to 200, "employmentType" to "self_employed", "permissions" to mapOf("operativeMode" to true),
        )
        val here = OrganizationSessionInputs(membership = null, membersRole = "admin", creatorUserId = "cat", lineManagerRecord = null)
        val own = pages("cat", withMembers(members, creator = "cat") + ("users/cat" to listOf(cat)), config = JsonObject(emptyMap()), otherCompany = here)
            .second.state("cat").first { it is EditUserState.Ready && it.linkedRow != null && it.pay != null } as EditUserState.Ready
        assertEquals(listOf(true, true, true), listOf(own.isSelf, own.superAdmin, own.canEdit))
        assertEquals("her own address is confirmed first (#1431)", false to true, own.canChangeEmail to own.canChangeOwnEmail)
        assertEquals(listOf("ada"), own.superAdminChange?.successors?.map { it.id })
        assertEquals("not her own company's rate", nothingSet, own.summary.pay)
        assertEquals(listOf(true, true, "Not set"), own.pay!!.let { listOf(it.canChange, it.privatePay, it.typeNotSet) })
        assertEquals(false to false, own.canDelete to own.deleteAllowed)
    }

    /**
     * Delete follows the rulebook's answer for an admin of a second company, on Edit user and on the row in Manage users: as for any
     * admin here.
     */
    @Test fun anAdminOfASecondCompanyIsOfferedDeleteAsTheRulebookSays() = runTest(timeout = 120.seconds) {
        val vic = doc(
            "vic", "organizationId" to "orgB", "role" to "operative", "firstName" to "Vic", "surname" to "Visiting", "email" to "vic@example.test",
            "passwordSet" to true, "isActive" to true, "permissions" to mapOf("operativeMode" to true),
        )
        val sue = doc("sue", "organizationId" to "orgA", "role" to "admin", "isSuperAdmin" to true, "firstName" to "Sue", "surname" to "Super", "passwordSet" to true, "isActive" to true)
        val members = mapOf("ada" to "admin", "mia" to "manager", "ollie" to "operative", "sue" to "admin", "vic" to "admin", "vi" to "operative")
        val docs = withVisitor() + withMembers(members, creator = "ada") + mapOf("users/vic" to listOf(vic), "users" to stored().getValue("users") + sue)
        val here = OrganizationSessionInputs(membership = null, membersRole = "admin", creatorUserId = "ada", lineManagerRecord = null)
        val edit = pages("vic", docs, config = JsonObject(emptyMap()), otherCompany = here).second
        suspend fun offered(id: String) = (edit.state(id).first { it is EditUserState.Ready } as EditUserState.Ready).let { it.canDelete to it.deleteAllowed }
        for (id in listOf("ollie", "mia")) assertEquals(id, true to true, offered(id))
        for (id in listOf("ada", "sue", "vi")) assertEquals(id, false to false, offered(id))
    }

    /**
     * 1.201.1 (P968): a manager with Operatives whose own company is another one opens an operative of this company for the name used here and
     * the qualifications: one at home here, one of another company (though an admin there) and one whose account names none. Nobody else (not
     * an operative of this company whose stored account also holds a manager's mark), and nothing else: no Delete, photo, contact details,
     * pay or password email. Without the rule's answer the page guesses nothing.
     */
    @Test fun aManagerOfAnotherCompanyOpensAnOperativeForTheNameAndTheQualifications() = runTest(timeout = 120.seconds) {
        // At home she is the Super Admin; what she is here is on her membership of this company.
        val valerie = doc(
            "val", "organizationId" to "orgC", "role" to "admin", "adminAccess" to true, "isSuperAdmin" to true, "firstName" to "Val", "surname" to "Visiting",
            "email" to "val@example.test", "passwordSet" to true, "isActive" to true,
        )
        val nico = doc("nico", "role" to "manager", "firstName" to "Nico", "surname" to "Nocompany", "passwordSet" to true, "isActive" to true, "permissions" to mapOf("manager" to true))
        val mark = doc("mark", "organizationId" to "orgA", "role" to "operative", "firstName" to "Mark", "surname" to "Marked", "passwordSet" to true, "isActive" to true, "permissions" to mapOf("operativeMode" to true, "manager" to true))
        val members = mapOf(
            "ada" to "admin", "mia" to "manager", "ollie" to "operative", "pat" to "operative", "gus" to "operative", "vi" to "operative", "nico" to "operative", "mark" to "operative", "val" to "manager",
        )
        val docs = withVisitor() + withMembers(members, creator = "ada") + mapOf("users/val" to listOf(valerie), "users/nico" to listOf(nico), "users" to withEmails() + mark)
        val membership = doc("orgA", "role" to "manager", "manager" to true, "operatives" to true).data
        val here = OrganizationSessionInputs(membership = membership, membersRole = "manager", creatorUserId = "ada", lineManagerRecord = null)
        val (people, edit) = pages("val", docs, config = JsonObject(emptyMap()), otherCompany = here)
        suspend fun page(edit: EditUserData, id: String) = edit.state(id).first { it is EditUserState.Ready } as EditUserState.Ready
        for (id in listOf("ollie", "gus", "vi", "nico")) {
            val opened = page(edit, id)
            assertEquals(id, listOf(true, true, true), listOf(opened.onlyNameAndQualifications, opened.editsName, opened.visitor.editsQualifications))
            assertEquals(id, List(7) { false }, opened.run { listOf(canEdit, canDelete, deleteAllowed, canChangePhoto, canChangeMobile, canChangeEmail, canChangeLineManager) })
            assertEquals(id, null to null, opened.pay to opened.payNotRead)
        }
        for (id in listOf("ada", "mia", "val", "mark")) assertEquals(id, false to false, page(edit, id).run { opensForEdit to editsName })
        val silent = object : RulebookEngine by engine {
            override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer =
                if (function == "visitingOperativesManagerAccess") RuleAnswer.NoAnswer("no answer") else engine.call(function, args, memo)
        }
        assertEquals(EditUserState.RulesUnavailable, pages("val", docs, config = JsonObject(emptyMap()), otherCompany = here, rules = silent).second.state("ollie").first { it !is EditUserState.Loading })
        assertNull("no password email of anybody's", withContext(Dispatchers.Default) { withTimeoutOrNull(3_000) { people.passwordResettable.first { it.isNotEmpty() } } })
        // Whoever is in their own company has the page as it was: the manager with Operatives, an admin, and an operative with none.
        for ((viewer, may) in listOf("mia" to true, "ada" to true, "pat" to false)) {
            val own = page(pages(viewer, docs, config = JsonObject(emptyMap())).second, "ollie")
            assertEquals(viewer, listOf(may, false, VisitingManagerAccess.NONE), listOf(own.canEdit, own.onlyNameAndQualifications, own.visitor))
        }
    }

    /**
     * A manager with Operatives may not edit a visitor, nor read their membership: this company's own entries for Vi say whether
     * she is active here (1.191.0), on the page as in the list.
     */
    @Test fun aManagerIsToldByThisCompanysEntriesWhetherAVisitorIsActive() = runTest(timeout = 120.seconds) {
        for (on in listOf(true, false)) {
            val entry = mapOf("operatives" to stored().getValue("operatives") + doc("op-vi", "firstName" to "Vi", "lastName" to "Visitor", "linkedUserId" to "vi", "isActive" to on))
            // The membership says otherwise here: it is not hers to read.
            val said = visitorsPage("mia", doc("orgA", "role" to "operative", "accountActive" to !on), docs = entry)
            assertEquals(Triple(false, on, true), Triple(said.canEdit, said.active, said.activeKnown))
        }
        val vi = visitorsPage("mia")
        assertEquals("no entry of hers: active", true to true, vi.active to vi.activeKnown)
        assertEquals(listOf(false, false, false, false), listOf(vi.canChangePhoto, vi.canChangeMobile, vi.canDelete, vi.deleteAllowed))
        assertEquals(false to false, vi.canChangeEmail to vi.canChangeOwnEmail)
        assertEquals("only administrators set her pay here (1.189.0)", listOf(false, "Not set"), vi.pay!!.let { listOf(it.canChange, it.typeNotSet) })
    }

    /** Whether they are active here could not be read: the page guesses nothing. */
    @Test fun aVisitorWhoseMembershipCannotBeReadIsNotOpened() = runTest(timeout = 120.seconds) {
        // The creator too, whom the security rules refuse it when the company's `members` does not have them as an admin.
        for ((viewer, creator) in listOf("ada" to null, "mia" to "mia")) {
            val page = pages(viewer, withVisitor(creator = creator), failing = setOf(visitorMembership)).second.state("vi")
            assertEquals(EditUserState.RulesUnavailable, page.first { it is EditUserState.RulesUnavailable })
            val opened = withContext(Dispatchers.Default) { withTimeoutOrNull(3_000) { page.first { it is EditUserState.Ready } } }
            assertNull(viewer, opened)
        }
    }

    /**
     * Known issue #462: Mia looks after operatives. Max is a manager who works as an operative: web, the iPhone
     * (`userDeleteRefusal` with `staffAccountRole`) and `firestore.rules` (`manageableOperative`) let her neither edit nor
     * delete him, on his page or on his row in Manage users. Nor Moe, an operative whose Manager permission was left on
     * (P775). Ollie is only an operative: hers to delete on both.
     */
    @Test fun anOperativesManagerDeletesOperativesOnly() = runTest(timeout = 120.seconds) {
        val max = doc(
            "max", "organizationId" to "orgA", "role" to "manager", "firstName" to "Max", "surname" to "Mode", "email" to "max@example.test",
            "passwordSet" to true, "isActive" to true, "permissions" to mapOf("manager" to true, "operativeMode" to true),
        )
        val moe = doc(
            "moe", "organizationId" to "orgA", "role" to "operative", "firstName" to "Moe", "surname" to "Mixed", "email" to "moe@example.test",
            "passwordSet" to true, "isActive" to true, "permissions" to mapOf("manager" to true, "operativeMode" to true),
        )
        val (_, edit) = pages("mia", stored() + ("users" to stored().getValue("users") + max + moe))
        suspend fun ready(id: String) = edit.state(id).first { it is EditUserState.Ready } as EditUserState.Ready
        fun EditUserState.Ready.answers() = Triple(canEdit, canDelete, deleteAllowed)
        assertEquals(Triple(false, false, false), ready("max").answers())
        assertEquals(Triple(false, false, false), ready("moe").answers())
        assertEquals(Triple(true, true, true), ready("ollie").answers())
        // Herself: neither.
        assertEquals(Triple(false, false, false), ready("mia").answers())
    }

    /**
     * Parity A56: the camera on the person's photo. An admin, and nobody else: Mia edits Ollie, but the server refuses her
     * his photo (§24: the person or an admin; proposal P779), so she is not offered it.
     */
    @Test fun anAdminChangesAPersonsPhoto() = runTest(timeout = 120.seconds) {
        suspend fun ready(viewer: String, id: String) = pages(viewer, stored()).second.state(id).first { it is EditUserState.Ready } as EditUserState.Ready
        assertTrue(ready("ada", "ollie").canChangePhoto)
        assertTrue(ready("ada", "mia").canChangePhoto)
        val mia = ready("mia", "ollie")
        assertEquals(true to false, mia.canEdit to mia.canChangePhoto)
        // View only: the person's own page in Manage users (they change it on My Profile), and somebody not theirs to edit.
        assertEquals(false, ready("mia", "mia").canChangePhoto)
        assertEquals(false, ready("mia", "ada").canChangePhoto)
    }

    /**
     * Parity A56: Edit user's pay rows. Their type and rate as stored, what a change starts from, and the previous rates
     * newest first, kept to this person's rows; a history the server refused is never taken for an empty one.
     */
    @Test fun editUsersPayRowsAreTheRulebooks() = runTest(timeout = 120.seconds) {
        fun rate(id: String, user: String, amount: Int, at: String, basis: String? = "day") = doc(
            id, *(listOf("userId" to user, "operativeId" to "", "dayRate" to amount, "effectiveAt" to Timestamp(Instant.parse(at).epochSecond, 0)) + listOfNotNull(basis?.let { "payBasis" to it })).toTypedArray(),
        )
        val rows = listOf(
            rate("r1", "ollie", 150, "2026-09-01T00:00:00Z"), rate("r0", "ollie", 20, "2026-05-11T00:00:00Z", basis = "hourly"),
            // An old row that stores no basis is a day rate.
            rate("r00", "ollie", 130, "2026-02-02T00:00:00Z", basis = null), rate("r9", "gus", 999, "2026-06-01T00:00:00Z"),
        )
        val docs = stored() + ("operativeDayRateHistory" to rows)
        suspend fun pay(viewer: String, docs: Map<String, List<StoredDocument>>, failing: Set<String> = emptySet(), until: (EditPay) -> Boolean): EditPay {
            val state = pages(viewer, docs, failing = failing).second.state("ollie").first { s -> s is EditUserState.Ready && s.pay?.let(until) == true }
            return (state as EditUserState.Ready).pay!!
        }
        val ada = pay("ada", docs) { it.history != null }
        assertEquals("self_employed", ada.terms.type)
        assertEquals("Effective immediately", ada.employmentDate)
        assertEquals(150.0, ada.amount.amount!!, 0.0)
        assertEquals("£", ada.currencySymbol)
        assertTrue(ada.canChange)
        assertEquals(listOf("£150.00" to false, "£20.00" to true, "£130.00" to false), ada.previousRates.map { it.amount to it.hourly })
        assertEquals(listOf("r00", "r0", "r1"), ada.history!!.map { it.text("id") })
        assertTrue("a manager who looks after operatives sets an operative's pay", pay("mia", docs) { true }.canChange)
        val refused = withContext(Dispatchers.Default) {
            withTimeoutOrNull(3_000) { pay("ada", docs, failing = setOf("operativeDayRateHistory")) { it.history != null } }
        }
        assertNull("a refused read is never an empty history", refused)
    }

    /** The people of [stored] and Bo, the Super Admin, each with an email but Gus and Pat. */
    private fun withEmails(): List<StoredDocument> {
        val boss = doc("boss", "organizationId" to "orgA", "role" to "admin", "adminAccess" to true, "isSuperAdmin" to true, "firstName" to "Bo", "surname" to "Boss", "passwordSet" to true, "isActive" to true)
        return (stored().getValue("users") + boss).map { user ->
            if (user.id == "gus" || user.id == "pat") user else StoredDocument(user.id, JsonObject(user.data + ("email" to JsonPrimitive("${user.id}@example.test"))))
        }
    }

    /**
     * Manage Users' password key (`passwordResettable`): the people with a login who have set a password whom Edit user lets
     * the viewer edit, so the list and the page never disagree. Pat has set none, Gus has no login.
     */
    @Test fun thePasswordKeyIsForWhomEditUserLetsTheViewerEdit() = runTest(timeout = 120.seconds) {
        val users = withEmails()
        for (viewer in listOf("ada", "mia")) {
            val (people, edit) = pages(viewer, stored() + ("users" to users))
            val editable = listOf("ada", "boss", "mia", "ollie").filter { id ->
                (edit.state(id).first { it is EditUserState.Ready } as EditUserState.Ready).canEdit
            }.toSet()
            val offered = people.passwordResettable.first { it.isNotEmpty() }
            assertEquals(viewer, editable, offered)
            assertTrue("$viewer: the operative", "ollie" in offered)
            assertFalse("$viewer: never the Super Admin", "boss" in offered)
        }
    }

    /** The rulebook's first answer to who has the password key is missing: nobody has it until somebody asks again. */
    @Test fun aMissingAnswerToThePasswordKeyIsAskedForAgain() = runTest(timeout = 120.seconds) {
        val docs = stored() + ("users" to withEmails())
        val silent = AtomicBoolean(false)
        // Whom the question was last put for: the people on the lists with a login who have set a password.
        val put = MutableStateFlow<Set<String>>(emptySet())
        val rules = object : RulebookEngine by engine {
            override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> {
                val about = calls.filter { it.function == "editUserAccess" }.mapNotNull { (it.args[1] as? JsonObject)?.text("id") }.toSet()
                if (about.isEmpty()) return engine.batch(calls)
                put.value = about
                return if (silent.get()) calls.map { RuleAnswer.NoAnswer("no answer yet") } else engine.batch(calls)
            }
        }
        val whole = pages("ada", docs, rules = rules).first.passwordResettable.first { it.isNotEmpty() }
        val everybody = put.value
        assertTrue("$whole of $everybody", everybody.containsAll(whole))
        silent.set(true)
        put.value = emptySet()
        val asks = MutableSharedFlow<Unit>()
        val people = pages("ada", docs, rules = rules, asks = asks).first
        val offered = MutableStateFlow<Set<String>?>(null)
        val reading = CoroutineScope(Dispatchers.Default)
        reading.launch { people.passwordResettable.collect { offered.value = it } }
        // The lists have arrived once the question is about everybody on them.
        put.first { it.containsAll(everybody) }
        assertEquals("no answer: nobody has the key", emptySet<String>(), offered.first { it != null })
        silent.set(false)
        // An ask before the page listens for one is lost, so somebody asks until the answer is there.
        val asking = reading.launch { while (true) { asks.emit(Unit); delay(100) } }
        assertEquals(whole, offered.first { !it.isNullOrEmpty() })
        asking.cancel()
        reading.cancel()
    }

    /**
     * Known issue #1350: the security rules take an Operatives manager's changes only when Manager and Operatives are stored on
     * her account itself. Stored in its `permissions` alone, she is offered no change that would be refused.
     */
    @Test fun anOperativesManagerTheSecurityRulesRefuseIsOfferedNoChange() = runTest(timeout = 120.seconds) {
        val users = withEmails().map { if (it.id == "mia") StoredDocument(it.id, JsonObject(it.data - "manager" - "operatives")) else it }
        val (people, edit) = pages("mia", stored() + ("users" to users))
        val ollie = edit.state("ollie").first { it is EditUserState.Ready } as EditUserState.Ready
        assertEquals(Triple(false, false, false), Triple(ollie.canEdit, ollie.canDelete, ollie.deleteAllowed))
        assertNull(withContext(Dispatchers.Default) { withTimeoutOrNull(3_000) { people.passwordResettable.first { it.isNotEmpty() } } })
    }

    /**
     * Manage Users' envelope (`signUpResendable`, known issue #685): an administrator's, for a manager or an operative with a
     * login who has set no password. Gus has no login; an Operatives manager has it on Edit user only, as iOS.
     */
    @Test fun theEnvelopeIsForWhoHasNotSetAPassword() = runTest(timeout = 120.seconds) {
        val may = doc("may", "organizationId" to "orgA", "role" to "admin", "adminAccess" to true, "firstName" to "May", "surname" to "Boss", "email" to "may@example.test", "passwordSet" to false)
        val docs = stored() + ("users" to stored().getValue("users") + may)
        val (people, edit) = pages("ada", docs)
        assertEquals("May's is on Edit user only", setOf("pat"), people.signUpResendable.first { it.isNotEmpty() })
        assertTrue((edit.state("may").first { it is EditUserState.Ready } as EditUserState.Ready).canEdit)
        val (others, theirs) = pages("mia", docs)
        assertTrue("she may edit him", (theirs.state("pat").first { it is EditUserState.Ready } as EditUserState.Ready).canEdit)
        assertNull(withContext(Dispatchers.Default) { withTimeoutOrNull(3_000) { others.signUpResendable.first { it.isNotEmpty() } } })
    }

    /**
     * Gus was given app access (`ghostUpgradeWrites`: his email, and still a person without a login until he accepts, with
     * `passwordSet` false as `ghostCreateWrites` stores it; a record with none reads as true): his row
     * has the envelope, as on the iPhone (`ManageUserRowView.signUpActionButton`), and never the key (known issue #886 (6)).
     * Before that he has no email, so nothing (`theEnvelopeIsForWhoHasNotSetAPassword`).
     */
    @Test fun theEnvelopeIsForSomebodyGivenAppAccessToo() = runTest(timeout = 120.seconds) {
        val invited = stored().getValue("users").map { user ->
            if (user.id == "gus") StoredDocument(user.id, JsonObject(user.data + ("email" to JsonPrimitive("gus@example.test")) + ("passwordSet" to JsonPrimitive(false)))) else user
        }
        val docs = stored() + mapOf("users" to invited, "userEmails" to listOf(doc(patMail), doc("gus@example.test")))
        val people = pages("ada", docs).first
        val listed = people.people.first { it is PeopleState.Ready && "gus" in it.ids("operatives") } as PeopleState.Ready
        assertEquals("No app login · Invited", listed.lists.getValue("operatives").single { it.person.text("id") == "gus" }.ghostBadge)
        assertEquals(setOf("gus", "pat"), people.signUpResendable.first { it.size > 1 })
        // A password on a record without a login gives no key: there is no account to reset.
        val keys = withEmails().filterNot { it.id == "gus" } + invited.filter { it.id == "gus" }.map { StoredDocument(it.id, JsonObject(it.data + ("passwordSet" to JsonPrimitive(true)))) }
        assertFalse("gus" in pages("ada", docs + ("users" to keys)).first.passwordResettable.first { it.isNotEmpty() })
    }

    /**
     * A member whose document stores no company is at home here, as on web and iPhone, and Edit user opens. Their level is the
     * one on this company's own list (1.189.0), not what the account says.
     */
    @Test fun aMemberWithNoCompanyStoredIsAtHomeHere() = runTest(timeout = 120.seconds) {
        val nico = doc("nico", "role" to "manager", "firstName" to "Nico", "surname" to "Nocompany", "passwordSet" to true, "isActive" to true, "permissions" to mapOf("manager" to true, "materials" to true))
        val docs = withMembers(mapOf("ada" to "admin", "nico" to "operative")) + mapOf("users/nico" to listOf(nico))
        val (people, edit) = pages("ada", docs)
        val listed = people.people.first { it is PeopleState.Ready && "nico" in it.ids("operatives") } as PeopleState.Ready
        assertFalse("nico" in listed.ids("managers"))
        val ready = edit.state("nico").first { it is EditUserState.Ready } as EditUserState.Ready
        assertEquals("operative", ready.level)
        assertEquals("everything of theirs is here", true to true, ready.deleteAllowed to (ready.sensitive is SensitiveFields.Shown))
    }

    @Test fun anUnclaimedInviteIsALeftover() = runTest(timeout = 120.seconds) {
        val s = people("ada", stored() + ("userEmails" to emptyList()))
        assertEquals(listOf("gus", "ollie"), s.ids("operatives"))
    }

    @Test fun theNoticesAreTheRulebooks() = runTest(timeout = 120.seconds) {
        val s = people("ada")
        val missing = s.missingLineManager.map { it.text("id") }
        assertTrue("got $missing", "mia" in missing && "ollie" !in missing)
        assertEquals(emptyList<String?>(), s.missingLevel.map { it.text("id") })
        assertTrue(s.missingLevelMessage.isNotBlank())
        // Read from the level flags as stored: an operative document with none is listed.
        val bare = stored().getValue("users").map { if (it.id == "ollie") doc("ollie", "organizationId" to "orgA", "role" to "operative", "firstName" to "Ollie", "surname" to "Op", "passwordSet" to true) else it }
        assertEquals(listOf("ollie"), people("ada", stored() + ("users" to bare)).missingLevel.map { it.text("id") })
    }

    /** The people state once the partly-saved user type notice has its answer (parity A55). */
    private suspend fun syncNotice(uid: String, docs: Map<String, List<StoredDocument>>): AccountTypeSyncNotice =
        data(uid, docs).people.first { it is PeopleState.RulesUnavailable || (it is PeopleState.Ready && it.accountTypeSync !is AccountTypeSyncNotice.Loading) }
            .let { (it as PeopleState.Ready).accountTypeSync }

    private fun withMembers(members: Map<String, String>?, creator: String? = null) = stored() + ("organization" to listOf(doc(
        "orgA", *listOfNotNull<Pair<String, Any?>>("name" to "Acme Build", "countryCode" to "GB", members?.let { "members" to it }, creator?.let { "creatorUserId" to it }).toTypedArray(),
    )))

    @Test fun aPartlySavedUserTypeIsTheRulebooks() = runTest(timeout = 120.seconds) {
        // Mia's users document says manager, `members.mia` still says admin: only she is listed (iOS
        // `usersWithAccountTypeOutOfSync`). Pat is pending, so not asked.
        val notice = syncNotice("ada", withMembers(mapOf("ada" to "admin", "mia" to "admin", "ollie" to "operative", "gus" to "operative")))
        assertTrue("got $notice", notice is AccountTypeSyncNotice.Shown)
        notice as AccountTypeSyncNotice.Shown
        assertEquals(listOf("mia"), notice.people.map { it.text("id") })
        assertEquals("This person's user type was only partly saved. Press Save to finish it on every record.", notice.message)
    }

    /** 1.196.0: Edit user finishes a partly saved user type on Save, never a ghost's: the rulebook refuses to change it, and the save would go with it. */
    @Test fun aGhostsUserTypeIsNotPutRightOnSave() = runTest(timeout = 120.seconds) {
        val docs = withMembers(mapOf("ada" to "admin", "mia" to "admin", "ollie" to "operative", "gus" to "operative"), creator = "ada").let { all ->
            all + ("users" to all.getValue("users").map { row -> if (row.id != "gus") row else StoredDocument("gus", JsonObject(row.data + ("role" to JsonPrimitive("manager")) + ("manager" to JsonPrimitive(true)))) })
        }
        suspend fun repair(id: String) = (pages("ada", docs).second.state(id).first { it is EditUserState.Ready } as EditUserState.Ready).let { it.repairLevel to it.outOfSyncMessage }
        assertEquals(null to null, repair("gus"))
        assertEquals("manager" to "This person's user type was only partly saved. Press Save to finish it on every record.", repair("mia"))
    }

    @Test fun everyoneInSyncHidesTheNotice() = runTest(timeout = 120.seconds) {
        assertEquals(
            AccountTypeSyncNotice.Hidden,
            syncNotice("ada", withMembers(mapOf("ada" to "admin", "mia" to "manager", "ollie" to "operative", "gus" to "operative"))),
        )
    }

    @Test fun noMembersMapFlagsNobody() = runTest(timeout = 120.seconds) {
        // 1.132.0 row 5: a document with no `members` map is passed as no map, and the rule flags nobody (iOS passes nil,
        // web shows nothing). Before 1.132.0 Android and iOS passed an empty map and listed Ada.
        assertEquals(AccountTypeSyncNotice.Hidden, syncNotice("ada", withMembers(null)))
    }

    @Test fun aSameEmailDocumentsMembersEntryIsRead() = runTest(timeout = 120.seconds) {
        // 1.132.0 row 5 (P165, known issue #107 (1)): Mia has a second, older users document on her email; the fold keeps
        // "mia", but `members` has only "mia-old", still admin. Her `sameEmailUserIds` (`rosterPeople`) find it.
        val users = stored().getValue("users").map {
            if (it.id != "mia") it
            else doc(
                "mia", "organizationId" to "orgA", "role" to "manager", "firstName" to "Mia", "surname" to "Manager", "email" to "mia@example.test",
                "passwordSet" to true, "isActive" to true, "permissions" to mapOf("manager" to true, "operatives" to true),
            )
        } + doc("mia-old", "organizationId" to "orgA", "role" to "manager", "firstName" to "Mia", "surname" to "Manager", "email" to "mia@example.test", "passwordSet" to false, "isActive" to false, "permissions" to mapOf("manager" to true))
        val docs = withMembers(mapOf("ada" to "admin", "mia-old" to "admin", "ollie" to "operative", "gus" to "operative")) + ("users" to users)
        val notice = syncNotice("ada", docs)
        assertTrue("got $notice", notice is AccountTypeSyncNotice.Shown)
        assertEquals(listOf("mia"), (notice as AccountTypeSyncNotice.Shown).people.map { it.text("id") })
    }

    /** Known issue #392: Bea's `members` entry is under her second account, which is asked for on its own and answers later. */
    @Test fun nobodyIsNamedWhileSomebodyIsStillBeingAskedFor() = runTest(timeout = 120.seconds) {
        fun bea(id: String, org: String) =
            doc(id, "organizationId" to org, "role" to "admin", "adminAccess" to true, "firstName" to "Bea", "surname" to "Boss", "email" to "bea@example.test", "passwordSet" to true, "isActive" to true)
        val docs = withMembers(mapOf("ada" to "admin", "mia" to "manager", "ollie" to "operative", "gus" to "operative", "bea-old" to "admin")) +
            mapOf("users" to stored().getValue("users") + bea("bea", "orgA"), "users/bea-old" to listOf(bea("bea-old", "orgB")))
        val gate = CompletableDeferred<Unit>()
        val people = pages("ada", docs, held = mapOf("users/bea-old" to gate)).first.people
        people.first { it is PeopleState.Ready && "bea" in it.ids("admins") }
        val named = withContext(Dispatchers.Default) {
            withTimeoutOrNull(3_000) { people.first { it is PeopleState.Ready && it.accountTypeSync is AccountTypeSyncNotice.Shown } }
        }
        assertNull("named too early: $named", named)
        gate.complete(Unit)
        val answered = people.first { it is PeopleState.Ready && it.accountTypeSync !is AccountTypeSyncNotice.Loading } as PeopleState.Ready
        assertEquals(AccountTypeSyncNotice.Hidden, answered.accountTypeSync)
    }

    @Test fun noOrganisationDocumentOrANonAdminViewerShowsNothing() = runTest(timeout = 120.seconds) {
        assertEquals(AccountTypeSyncNotice.Hidden, syncNotice("ada", stored() + ("organization" to emptyList())))
        assertEquals(AccountTypeSyncNotice.Hidden, syncNotice("mia", withMembers(mapOf("mia" to "admin"))))
    }

    @Test fun theManagersAndOperativesListsWorkOutNoNotice() = runTest(timeout = 120.seconds) {
        // Known issue #107: the Managers and Operatives pages read `rosterLists`, the same lists with neither Manage
        // Users notice worked out, even for an admin with someone out of sync.
        val docs = withMembers(mapOf("ada" to "admin", "mia" to "admin", "ollie" to "operative", "gus" to "operative"))
        val lists = data("ada", docs).rosterLists.first { it !is PeopleState.Loading } as PeopleState.Ready
        assertEquals(AccountTypeSyncNotice.Loading, lists.accountTypeSync)
        assertEquals(PayRateNotice.Loading, lists.payRate)
        assertEquals(people("ada", docs).lists, lists.lists)
    }

    // MARK: Parity A55, the pay-rate notice (`organizationUsersMissingPayRate` over the roster with its private-pay overlay)

    private suspend fun payNotice(uid: String, docs: Map<String, List<StoredDocument>> = stored(), config: JsonObject? = null, failing: Set<String> = emptySet()): PayRateNotice =
        data(uid, docs, config, failing).people
            .first { it is PeopleState.RulesUnavailable || (it is PeopleState.Ready && it.payRate !is PayRateNotice.Loading) }
            .let { (it as PeopleState.Ready).payRate }

    private fun PayRateNotice.ids() = (this as PayRateNotice.Shown).people.map { it.text("id") }

    /** Ollie's users document with its pay stripped, as private pay keeps it; his rate is on his pay profile. */
    private fun privatePayDocs(profiles: List<StoredDocument>) = stored().let { base ->
        base + ("users" to base.getValue("users").map {
            if (it.id == "ollie") StoredDocument("ollie", JsonObject(it.data - "payBasis" - "dayRate")) else it
        }) + ("payProfiles" to profiles)
    }

    private val privatePay = FirestoreJson.document(mapOf("privatePay" to true))

    @Test fun withPrivatePayOffTheUsersDocumentsHoldThePay() = runTest(timeout = 120.seconds) {
        // Active people with no rate (a missing employment type reads as self-employed); Ollie's day rate covers him;
        // Pat is a pending invite, not active. List order: admins, managers, operatives.
        val notice = payNotice("ada")
        assertEquals(listOf("ada", "mia", "gus"), notice.ids())
        assertEquals("Set a day rate or hourly rate — self-employed people are paid from it.", (notice as PayRateNotice.Shown).message)
        // Stripped and private pay off: nothing else holds his rate, so he is listed (operatives in list order: Gus, Ollie).
        assertEquals(listOf("ada", "mia", "gus", "ollie"), payNotice("ada", privatePayDocs(emptyList())).ids())
    }

    @Test fun withPrivatePayOnTheProfilesAreLaidOverFirst() = runTest(timeout = 120.seconds) {
        val profiles = listOf(doc("ollie", "payBasis" to "hourly", "hourlyRate" to 25), doc("gus", "payBasis" to "day", "dayRate" to 90))
        assertEquals(listOf("ada", "mia"), payNotice("ada", privatePayDocs(profiles), privatePay).ids())
    }

    /** 1.184.0 (P811): Vi's 200 a day is her own company's. Here she has a rate once this company's record says one. */
    @Test fun aRateAtAnotherCompanyIsNoneHere() = runTest(timeout = 120.seconds) {
        val docs = withVisitor().let { all ->
            all + ("users/vi" to all.getValue("users/vi").map { StoredDocument(it.id, JsonObject(it.data + ("isActive" to JsonPrimitive(true)))) })
        }
        suspend fun viIsListed(listed: Boolean, config: JsonObject, vararg records: StoredDocument) = data("ada", docs + ("payProfiles" to records.toList()), config).people.first {
            it is PeopleState.Ready && "vi" in it.ids("operatives") && (it.payRate as? PayRateNotice.Shown)?.people?.any { row -> row.text("id") == "vi" } == listed
        }
        viIsListed(true, privatePay)
        viIsListed(false, privatePay, doc("vi", "payBasis" to "day", "dayRate" to 90))
        // Private pay off: this company's own profile of her counts all the same (1.189.0).
        viIsListed(true, noConfig)
        viIsListed(false, noConfig, doc("vi", "payBasis" to "day", "dayRate" to 90))
        // Hers could not be read: she is not said to have none, and nobody else goes from the notice for it.
        val notice = payNotice("ada", docs, noConfig, failing = setOf("payProfiles"))
        assertEquals(listOf("ada", "mia", "gus"), notice.ids())
        assertFalse((notice as PayRateNotice.Shown).typeNotSet)
    }

    /** Web's title: somebody whose type nobody has chosen here is not called self-employed. */
    @Test fun theNoticeKnowsWhetherAListedTypeWasChosen() = runTest(timeout = 120.seconds) {
        val docs = withVisitor().let { all -> all + ("users/vi" to all.getValue("users/vi").map { StoredDocument(it.id, JsonObject(it.data + ("isActive" to JsonPrimitive(true)))) }) }
        suspend fun typeNotSet(vararg pay: Pair<String, Any?>) = (data("ada", docs + ("payProfiles" to listOf(doc("vi", *pay))), noConfig).people.first {
            it is PeopleState.Ready && "vi" in it.ids("operatives") && (it.payRate as? PayRateNotice.Shown)?.people?.any { row -> row.text("id") == "vi" } == true
        } as PeopleState.Ready).payRate.let { (it as PayRateNotice.Shown).typeNotSet }
        assertEquals(true, typeNotSet())
        assertEquals(false, typeNotSet("employmentType" to "self_employed"))
    }

    @Test fun profilesThatCannotBeReadListNobody() = runTest(timeout = 120.seconds) {
        // iOS drops only the people whose read failed; Android waits for the whole overlay and shows nothing.
        assertEquals(PayRateNotice.Hidden, payNotice("ada", privatePayDocs(emptyList()), privatePay, failing = setOf("payProfiles")))
        // The lists still show.
        val s = data("ada", privatePayDocs(emptyList()), privatePay, setOf("payProfiles")).people.first { it is PeopleState.Ready && it.payRate !is PayRateNotice.Loading } as PeopleState.Ready
        assertEquals(listOf("gus", "ollie", "pat"), s.ids("operatives"))
    }

    @Test fun onlyAdminsSeeThePayRateNotice() = runTest(timeout = 120.seconds) {
        // Mia manages operatives (Manage Operatives mode): no pay-rate notice, as iOS `hasAdminAccess`.
        assertEquals(PayRateNotice.Hidden, payNotice("mia"))
        assertEquals(PayRateNotice.Hidden, payNotice("mia", privatePayDocs(emptyList()), privatePay))
    }

    @Test fun anOperativesManagerIsInManageOperativesMode() = runTest(timeout = 120.seconds) {
        val s = people("mia")
        assertEquals(false, s.viewerIsAdmin)
        assertEquals(true, s.viewerManagesOperatives)
        val o = people("ollie")
        assertEquals(false, o.viewerIsAdmin || o.viewerManagesOperatives)
    }

    @Test fun aProfileShowsTheRulebooksAnswers() = runTest(timeout = 120.seconds) {
        val s = person("ada", "ollie") as PersonState.Ready
        assertEquals("Operative", s.levelLabel)
        assertEquals("", s.ghostBadge)
        assertEquals("active", s.segment)
        assertEquals("Electrician", s.trade)
        assertEquals("Mia Manager", s.lineManager)
        assertEquals(ProfilePay.Shown("self_employed", "day", "£150.00"), s.pay)
        val quals = s.qualifications!!
        assertEquals(setOf("cscs", "ipaf"), quals.map { it.id }.toSet())
        val cscs = quals.first { it.id == "cscs" }
        assertEquals("2026-12-20", cscs.expiryDayKey)
        assertEquals("expiringSoon", cscs.tone)
        assertEquals(null, quals.first { it.id == "ipaf" }.expiryDayKey)
    }

    /** 1.199.0 (§11): Vi's own company is another one, and her entry is on the email this company gave her, by its own claim. */
    @Test fun aVisitorsProfileShowsTheEntryOnTheEmailUsedHere() = runTest(timeout = 120.seconds) {
        val entry = doc("op-vi", "firstName" to "V.", "lastName" to "Visitor", "email" to "vi@acme.test", "isActive" to true, "qualifications" to listOf(mapOf("id" to "cscs", "name" to "CSCS")))
        val docs = withVisitor() + ("operatives" to stored().getValue("operatives") + entry) + ("userEmails" to listOf(doc("vi@acme.test", "userId" to "vi")))
        val shown = pages("ada", docs).first.person("vi").first { it is PersonState.Ready && !it.qualifications.isNullOrEmpty() } as PersonState.Ready
        assertEquals(listOf("cscs"), shown.qualifications!!.map { it.id })
    }

    @Test fun theProfilePhotoIsTheRulebooksSafeLink() = runTest(timeout = 120.seconds) {
        assertEquals(null, (person("ada", "ollie") as PersonState.Ready).photoUrl)
        val withPhoto = stored().let { base ->
            base + ("users" to base.getValue("users").map {
                if (it.id == "ollie") doc("ollie", "organizationId" to "orgA", "role" to "operative", "firstName" to "Ollie", "surname" to "Op", "isActive" to true, "profilePhotoURL" to "https://example.test/ollie.jpg") else it
            })
        }
        assertEquals("https://example.test/ollie.jpg", (person("ada", "ollie", withPhoto) as PersonState.Ready).photoUrl)
        val unsafe = stored().let { base ->
            base + ("users" to base.getValue("users").map {
                if (it.id == "ollie") doc("ollie", "organizationId" to "orgA", "role" to "operative", "firstName" to "Ollie", "surname" to "Op", "isActive" to true, "profilePhotoURL" to "javascript:alert(1)") else it
            })
        }
        assertEquals(null, (person("ada", "ollie", unsafe) as PersonState.Ready).photoUrl)
    }

    @Test fun payIsHiddenWhereTheRulebookSaysSo() = runTest(timeout = 120.seconds) {
        // An operative never sees another person's pay; they see their own.
        assertEquals(ProfilePay.Hidden, (person("ollie", "mia") as PersonState.Ready).pay)
        assertTrue((person("ollie", "ollie") as PersonState.Ready).pay is ProfilePay.Shown)
    }

    @Test fun withPrivatePayTheRateComesFromThePayProfile() = runTest(timeout = 120.seconds) {
        val config = FirestoreJson.document(mapOf("privatePay" to true))
        val docs = stored() + ("organizations/orgA/payProfiles/ollie" to listOf(doc("ollie", "payBasis" to "hourly", "hourlyRate" to 25)))
        val s = person("ada", "ollie", docs, config) as PersonState.Ready
        assertEquals(ProfilePay.Shown("self_employed", "hourly", "£25.00"), s.pay)
    }

    /**
     * Private pay the server refused, or did not answer for in time, is said to be not loaded, never "no rate": Edit
     * user would then start from none and save an hourly person's new amount as a day rate.
     */
    @Test fun payThatCouldNotBeReadIsNeverNoRate() = runTest(timeout = 120.seconds) {
        val config = FirestoreJson.document(mapOf("privatePay" to true))
        val path = "organizations/orgA/payProfiles/ollie"
        val docs = stored() + (path to listOf(doc("ollie", "payBasis" to "hourly", "hourlyRate" to 25)))
        val (people, edit) = pages("ada", docs, config, failing = setOf(path))
        val known = { s: PersonState -> s is PersonState.Ready && s.pay !is ProfilePay.Loading }
        val refused = people.person("ollie").first(known) as PersonState.Ready
        assertEquals(ProfilePay.NotLoaded, refused.pay)
        assertNull(refused.paySource)
        val page = edit.state("ollie").first { it is EditUserState.Ready && it.summary.pay !is ProfilePay.Loading } as EditUserState.Ready
        assertEquals(ProfilePay.NotLoaded, page.summary.pay)
        assertNull("so nothing of it can be saved", page.pay)
        // The same refused read says nothing while the pay is still on the users document.
        val off = pages("ada", docs, failing = setOf(path)).first.person("ollie").first(known) as PersonState.Ready
        assertEquals(ProfilePay.Shown("self_employed", "day", "£150.00"), off.pay)
        // No profile at all, answered by the server: the stored document counts, as before.
        assertTrue((person("ada", "ollie", stored(), config) as PersonState.Ready).pay is ProfilePay.Shown)
    }

    @Test fun aGhostIsMarked() = runTest(timeout = 120.seconds) {
        val s = person("ada", "gus") as PersonState.Ready
        assertEquals("No app login", s.ghostBadge)
        assertEquals(emptyList<ProfileQualification>(), s.qualifications)
    }

    @Test fun someoneNotInTheRosterIsNotFound() = runTest(timeout = 120.seconds) {
        assertEquals(PersonState.NotFound(offline = false), person("ada", "nobody"))
    }

    // MARK: - Finding a person (A58, #251)

    /** Two more operatives and a manager whose pay a manager with Operatives may not see; start dates and pay on their own records. */
    private fun findable() = stored().let { base ->
        base + mapOf(
            "users" to base.getValue("users") + listOf(
                doc("olly", "organizationId" to "orgA", "role" to "operative", "firstName" to "Olly", "surname" to "Annand", "email" to "olly@example.test", "passwordSet" to true, "isActive" to true, "dayRate" to 90, "payBasis" to "day", "permissions" to mapOf("operativeMode" to true)),
                doc("max", "organizationId" to "orgA", "role" to "manager", "firstName" to "Max", "surname" to "Major", "mobileNumber" to "07700 900123", "passwordSet" to true, "isActive" to true, "dayRate" to 150, "payBasis" to "day", "permissions" to mapOf("manager" to true)),
            ),
            "operatives" to listOf(
                doc("op-ollie", "firstName" to "Ollie", "lastName" to "Op", "linkedUserId" to "ollie", "isActive" to true, "startDate" to Timestamp(Instant.parse("2026-01-12T12:00:00Z").epochSecond, 0), "qualifications" to listOf(mapOf("id" to "cscs", "name" to "CSCS"))),
                doc("op-olly", "firstName" to "Olly", "lastName" to "Annand", "linkedUserId" to "olly", "isActive" to true, "startDate" to Timestamp(Instant.parse("2025-02-03T12:00:00Z").epochSecond, 0)),
            ),
        )
    }

    private suspend fun answer(uid: String, ask: PeopleAsk, docs: Map<String, List<StoredDocument>> = findable(), config: JsonObject? = null, manageUsers: Boolean = false): Pair<PeopleAnswer, FoundPeople.Ready> {
        val people = data(uid, docs, config)
        val got = (if (manageUsers) people.manageUsers(flowOf(ask)) else people.roster(flowOf(ask))).first { it.people !is PeopleState.Loading && it.found != FoundPeople.Loading }
        assertTrue("got ${got.found}", got.found is FoundPeople.Ready)
        return got to got.found as FoundPeople.Ready
    }

    private fun FoundPeople.Ready.ids() = rows.map { it.person.text("id") }

    @Test fun theSearchAndTheFilterFindPeopleOnTheirPages() = runTest(timeout = 120.seconds) {
        val operatives = PeopleAsk("operatives", "active", search = "")
        val (all, everybody) = answer("ada", operatives)
        assertEquals(listOf("gus", "ollie", "olly"), everybody.ids())
        assertEquals(null, everybody.line)
        assertEquals("Filter", all.sheet?.title)
        assertEquals(listOf("ollie", "olly"), answer("ada", operatives.copy(search = "ol")).second.ids())
        assertEquals("every word", listOf("olly"), answer("ada", operatives.copy(search = "ann olly")).second.ids())
        // The filter looks at the staff record's start date, on the company's day, and at its qualifications.
        val dated = answer("ada", operatives.copy(field = "startDate", text = "12 Jan 2026")).second
        assertEquals(listOf("ollie") to "Filter: Start Date - 12 Jan 2026", dated.ids() to dated.line)
        assertEquals(listOf("ollie"), answer("ada", operatives.copy(field = "qualifications", text = "cscs")).second.ids())
        assertEquals("the search first, then the filter", emptyList<String>(), answer("ada", operatives.copy(search = "olly", field = "qualifications", text = "cscs")).second.ids())
        assertEquals("Pending: everybody stays in", listOf("pat"), answer("ada", operatives.copy(segment = "pending", field = "qualifications", text = "cscs")).second.ids())
        // Managers: the first field when none is chosen, and the phone number.
        val managers = PeopleAsk("managers", "active")
        assertEquals(listOf("max"), answer("ada", managers.copy(text = "ma")).second.ids())
        assertEquals(listOf("max"), answer("ada", managers.copy(field = "mobileNumber", text = "900123")).second.ids())
        // Manage users has the search alone; somebody who is not an administrator is on Operatives there.
        val (used, found) = answer("ada", PeopleAsk("managers", "active", search = "major"), manageUsers = true)
        assertEquals(listOf("max") to null, found.ids() to used.sheet)
        assertEquals(listOf("ollie", "olly"), answer("mia", PeopleAsk("admins", "active", search = "ol"), manageUsers = true).second.ids())
    }

    @Test fun theRateFilterFindsOnlyPeopleWhosePayTheViewerMaySee() = runTest(timeout = 120.seconds) {
        val rate = PeopleAsk("operatives", "active", search = "", field = "dayRate", text = "150")
        assertEquals(listOf("ollie"), answer("ada", rate).second.ids())
        assertEquals("a manager with Operatives sees an operative's", listOf("ollie"), answer("mia", rate).second.ids())
        // Max has no Operatives permission: nobody's rate is his to look for.
        assertEquals(emptyList<String>(), answer("max", rate).second.ids())
        // With private pay on, the pay profile's rate is the one that counts, not the one still on the users document.
        val withProfile = findable() + ("payProfiles" to listOf(doc("ollie", "payBasis" to "day", "dayRate" to 180)))
        assertEquals(emptyList<String>(), answer("ada", rate, withProfile, privatePay).second.ids())
        assertEquals(listOf("ollie"), answer("ada", rate.copy(text = "180"), withProfile, privatePay).second.ids())
    }

    /** Somebody `members` names is asked for on their own and answers last: their account is gone, and nobody else changed. */
    @Test fun nobodysPayIsReadAgainOnceEverybodyHasBeenAskedFor() = runTest(timeout = 120.seconds) {
        val members = withMembers(mapOf("ada" to "admin", "mia" to "manager", "ollie" to "operative", "gus" to "operative", "gone" to "operative"))
        val docs = findable() + ("organization" to members.getValue("organization")) + ("payProfiles" to listOf(doc("ollie", "payBasis" to "day", "dayRate" to 180)))
        val gate = CompletableDeferred<Unit>()
        val read = CopyOnWriteArrayList<String>()
        val people = pages("ada", docs, privatePay, held = mapOf("users/gone" to gate), read = read).first
        val shown = MutableStateFlow<PeopleAnswer?>(null)
        val page = CoroutineScope(Dispatchers.Default)
        page.launch { people.roster(flowOf(PeopleAsk("operatives", "active", search = "", field = "dayRate", text = "180"))).collect { shown.value = it } }
        shown.first { it?.found is FoundPeople.Ready }
        withContext(Dispatchers.Default) { delay(1_000) }
        val before = read.count { it == "payProfiles" }
        assertTrue("the filter reads the pay", before > 0)
        gate.complete(Unit)
        withContext(Dispatchers.Default) { delay(1_000) }
        assertEquals("the pay read again", before, read.count { it == "payProfiles" })
        assertEquals(listOf("ollie"), (shown.value?.found as FoundPeople.Ready).ids())
        page.cancel()
    }
}
