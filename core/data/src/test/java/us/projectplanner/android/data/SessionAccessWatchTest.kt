package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.StoredDocument

/**
 * What a change to the open session's own documents does: other access replaces the session, anything else leaves it.
 * The gate itself is a stand-in for `SessionRepository.reopen` that reads the same documents; the real one, with the
 * real rulebook, is `SessionRepositoryTest` (emulator). The three answers compared are web's `taskViewerRole`,
 * `effectivePermissions` and `navigationPages` (lib/canonical) for the people used here.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SessionAccessWatchTest {
    private val user = SignedInUser("u1", "me@example.test", emailVerified = true)
    private val account = "users/u1"
    private val company = "organizations/orgA"
    private val membership = "users/u1/orgMemberships/orgA"

    private fun json(vararg pairs: Pair<String, Any?>) = JsonObject(pairs.associate { (k, v) -> k to FirestoreJson.of(v) })

    private val manager = json("organizationId" to "orgA", "role" to "manager", "isActive" to true)
    private val operative = json("organizationId" to "orgA", "role" to "operative", "isActive" to true)
    private val open = json("name" to "Acme Build", "members" to mapOf("u1" to "manager"))

    /** One flow per listened document; the test says what each snapshot is. */
    private class FakeListener : PlannedListener {
        val rows = mutableMapOf<String, MutableStateFlow<PlannedRows?>>()
        val attached = mutableListOf<String>()
        val removed = mutableListOf<String>()
        fun path(path: String) = rows.getOrPut(path) { MutableStateFlow(null) }
        override fun listenDocument(path: String): Flow<PlannedRows> =
            path(path).filterNotNull().onStart { attached += path }.onCompletion { removed += path }
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> = emptyFlow()
        override fun listenUsers(organizationId: String): Flow<PlannedRows> = emptyFlow()
        override fun listenOrganization(organizationId: String): Flow<PlannedRows> = emptyFlow()
    }

    private val listener = FakeListener()

    /** Documents read, not listened to (another company). */
    private val serverDocuments = mutableMapOf<String, DocumentRead>()
    private val reader = object : DocumentReader {
        override suspend fun serverThenCache(path: String): DocumentRead = error("a cache answer must never be asked for: $path")
        override suspend fun serverOnly(path: String): DocumentRead = serverDocuments[path] ?: DocumentRead.Failed(Exception("offline"))
    }

    private fun answer(path: String, document: JsonObject?, fromCache: Boolean = false, failed: Int = 0, pending: Boolean = false, refused: Boolean = false) {
        listener.path(path).value = PlannedRows(
            listOfNotNull(document?.let { StoredDocument(path.substringAfterLast('/'), it) }), fromCache || pending, failed, pending, refused = refused,
        )
    }

    /** The server's first answer for everything the session was opened from. */
    private fun serverHas(person: JsonObject = manager, organisation: JsonObject = open, member: JsonObject? = null) {
        answer(account, person)
        answer(company, organisation)
        answer(membership, member)
    }

    private fun role(args: JsonArray) = ((args[0] as JsonObject)["role"] as? JsonPrimitive)?.contentOrNull ?: "manager"

    private val rules: Map<String, (JsonArray) -> JsonElement> = mapOf(
        "taskViewerRole" to { a -> json("isAdmin" to (role(a) == "admin"), "isManager" to (role(a) == "manager"), "isOperativeMode" to (role(a) == "operative")) },
        "effectivePermissions" to { a ->
            json("materials" to (role(a) != "operative"), "wholesalersOrderHistory" to ((a[0] as JsonObject)["wholesalersOrderHistory"] == JsonPrimitive(true)))
        },
        "isOrganizationSuperAdmin" to { a -> JsonPrimitive((a[1] as JsonObject)["creatorUserId"] == (a[0] as JsonObject)["id"]) },
        "navigationPages" to { a ->
            val more = when {
                (a[0] as JsonObject)["organizationSuperAdmin"] == JsonPrimitive(true) -> listOf("operatives", "managers", "wholesalers", "subContractors", "help")
                role(a) == "operative" -> emptyList()
                else -> listOf("help")
            }
            JsonArray((listOf("home", "projects", "smallWorks", "annualLeave", "settings") + more).map(::JsonPrimitive))
        },
    )

    /** Web's `USER_DOCUMENT_KEYS`. */
    private val detailKeys: Pair<String, (JsonArray) -> JsonElement> = "USER_DOCUMENT_KEYS" to {
        json(
            "firstName" to listOf("firstName", "givenName"), "surname" to listOf("surname", "lastName", "familyName"),
            "combinedName" to listOf("displayName", "name"), "mobileNumber" to listOf("mobileNumber", "mobile", "phone", "phoneNumber"),
            "profilePhotoURL" to listOf("profilePhotoURL", "photoURL"),
        )
    }
    private var engineAnswers = true
    private val engine = CannedEngine(rules + detailKeys)

    private fun session(person: JsonObject, organizationId: String = "orgA", level: String? = null, creator: String? = null, name: String = "Acme Build", zone: String = "Europe/London") = Session(
        uid = "u1", email = user.email, organizationId = organizationId, organizationName = name, timeZone = zone,
        permissionLevel = level ?: (person["role"] as JsonPrimitive).content, user = person, userDocument = person, organizationCreatorUserId = creator,
    )

    private val asked = mutableListOf<String?>()

    /** Stand-in for `SessionRepository.reopen`, over the documents it is handed. */
    private suspend fun reopen(organizationId: String?, documents: DocumentReader): SessionGate {
        asked += organizationId
        if (!engineAnswers) return SessionGate.RulesUnavailable
        val person = FirestoreJson.document((documents.serverThenCache(account) as DocumentRead.Found).data)
        val id = organizationId ?: (person["organizationId"] as? JsonPrimitive)?.contentOrNull ?: return SessionGate.NoOrganization
        val organisation = when (val read = documents.serverThenCache("organizations/$id")) {
            is DocumentRead.Found -> read.data
            DocumentRead.Missing -> return SessionGate.OrganizationNotFound(id)
            is DocumentRead.Failed -> return SessionGate.Unreadable(id)
        }
        val member = (documents.serverOnly("users/u1/orgMemberships/$id") as? DocumentRead.Found)?.data
        val home = (person["organizationId"] as? JsonPrimitive)?.contentOrNull
        if (id != home && member == null && (organisation["members"] as? Map<*, *>)?.get("u1") == null) {
            return if (home == null) SessionGate.NoOrganization else reopen(home, documents)
        }
        if (person["isActive"] == JsonPrimitive(false) || member?.get("accountActive") == false) return SessionGate.Deactivated(id)
        if ((organisation["deletion"] as? Map<*, *>)?.get("status") == "scheduled") return SessionGate.OrganizationDeleted("Acme Build", "deleted", id)
        if ((organisation["billing"] as? Map<*, *>)?.get("status") == "canceled") return SessionGate.SubscriptionLapsed("lapsed", id)
        val seen = (member?.get("role") as? String)?.let { JsonObject(person + ("role" to JsonPrimitive(it))) } ?: person
        return SessionGate.Open(
            session(
                seen, id, creator = organisation["creatorUserId"] as? String, name = organisation["name"] as? String ?: "Acme Build",
                zone = if (organisation["countryCode"] == "IE") "Europe/Dublin" else "Europe/London",
            ),
        )
    }

    private fun TestScope.follow(opened: SessionGate, engine: CannedEngine = this@SessionAccessWatchTest.engine): List<SessionGate> {
        val seen = mutableListOf<SessionGate>()
        val watch = SessionAccessWatch(engine, listener, reader) { who, id, documents ->
            assertEquals(user, who)
            reopen(id, documents)
        }
        backgroundScope.launch { watch.gates(user) { opened }.collect { seen += it } }
        runCurrent()
        return seen
    }

    private val shown = SessionGate.Open(session(manager))

    // MARK: - Access that changed

    @Test fun aPersonDeactivatedWhileTheAppIsOpenIsStoppedAtOnce() = runTest {
        val seen = follow(shown)
        serverHas()
        runCurrent()
        assertEquals("the server agreeing changes nothing", listOf<SessionGate>(shown), seen)
        answer(account, JsonObject(manager + ("isActive" to JsonPrimitive(false))))
        runCurrent()
        assertEquals(listOf(shown, SessionGate.Deactivated("orgA")), seen)
    }

    @Test fun anAccountMadeActiveAgainOpensWithoutARestart() = runTest {
        val seen = follow(SessionGate.Deactivated("orgA"))
        serverHas(person = JsonObject(manager + ("isActive" to JsonPrimitive(false))))
        runCurrent()
        assertEquals(1, seen.size)
        answer(account, manager)
        runCurrent()
        assertEquals(shown, seen.last())
        assertEquals(2, seen.size)
    }

    @Test fun aManagerMadeAnOperativeGetsTheOperativesSession() = runTest {
        val seen = follow(shown)
        serverHas()
        runCurrent()
        answer(account, operative)
        runCurrent()
        assertEquals(listOf(shown, SessionGate.Open(session(operative))), seen)
    }

    @Test fun anOperativeMadeAManagerGainsTheirPagesToo() = runTest {
        val seen = follow(SessionGate.Open(session(operative)))
        serverHas(person = operative)
        runCurrent()
        answer(account, manager)
        runCurrent()
        assertEquals("manager", (seen.last() as SessionGate.Open).session.permissionLevel)
        assertEquals(2, seen.size)
    }

    @Test fun oneToggleIsEnough() = runTest {
        val seen = follow(shown)
        serverHas()
        runCurrent()
        val toggled = JsonObject(manager + ("wholesalersOrderHistory" to JsonPrimitive(true)))
        answer(account, toggled)
        runCurrent()
        assertEquals(listOf(shown, SessionGate.Open(session(toggled))), seen)
    }

    /** 1.188.0, point 73: the creator has every page with nothing of their own changed, so the pages go when the company is handed over. */
    @Test fun theCompanyHandedToSomebodyElseTakesItsPages() = runTest {
        val founder = SessionGate.Open(session(manager, creator = "u1"))
        val seen = follow(founder)
        serverHas(organisation = JsonObject(open + ("creatorUserId" to JsonPrimitive("u1"))))
        runCurrent()
        assertEquals("nothing changed", listOf<SessionGate>(founder), seen)
        answer(company, JsonObject(open + ("creatorUserId" to JsonPrimitive("u2"))))
        runCurrent()
        val after = SessionGate.Open(session(manager, creator = "u2"))
        assertEquals(listOf(founder, after), seen)
        assertEquals("taken away", true, engine.accessTakenAway(founder.session, after.session))
        assertEquals("given", false, engine.accessTakenAway(after.session, founder.session))
        // From one colleague to another: this person's pages are the same, so the open session stays.
        answer(company, JsonObject(open + ("creatorUserId" to JsonPrimitive("u3"))))
        runCurrent()
        assertEquals(2, seen.size)
        assertEquals(null, CannedEngine(rules - "isOrganizationSuperAdmin").accessTakenAway(founder.session, after.session))
    }

    /** Known issue #713: the pages a person had open are opened again only when nothing was taken away. */
    @Test fun whatWasTakenAwayIsToldFromWhatWasGiven() = runTest {
        val toggled = JsonObject(manager + ("wholesalersOrderHistory" to JsonPrimitive(true)))
        assertEquals("a toggle more", false, engine.accessTakenAway(session(manager), session(toggled)))
        assertEquals("a toggle less", true, engine.accessTakenAway(session(toggled), session(manager)))
        assertEquals("a new name", false, engine.accessTakenAway(session(manager), session(JsonObject(manager + ("firstName" to JsonPrimitive("Mia"))))))
        assertEquals("another level", true, engine.accessTakenAway(session(operative), session(manager)))
        assertEquals("another level, down", true, engine.accessTakenAway(session(manager), session(operative)))
        assertEquals("another company", true, engine.accessTakenAway(session(manager), session(manager, "orgB")))
        // One page fewer with the same level, role and toggles.
        val fewerPages = CannedEngine(rules + ("navigationPages" to { a: JsonArray ->
            JsonArray(if ("less" in (a[0] as JsonObject)) emptyList() else listOf(JsonPrimitive("operatives")))
        }))
        assertEquals(true, fewerPages.accessTakenAway(session(manager), session(JsonObject(manager + ("less" to JsonPrimitive(true))))))
        // No answer is never "nothing was taken away".
        assertEquals(null, CannedEngine(rules - "effectivePermissions").accessTakenAway(session(manager), session(toggled)))
    }

    @Test fun aCompanyDeletedOrLapsedStopsThePersonAndOpensAgain() = runTest {
        val seen = follow(shown)
        serverHas()
        runCurrent()
        answer(company, JsonObject(open + ("billing" to json("status" to "canceled"))))
        runCurrent()
        assertEquals(SessionGate.SubscriptionLapsed("lapsed", "orgA"), seen.last())
        answer(company, open)
        runCurrent()
        assertEquals(shown, seen.last())
        answer(company, JsonObject(open + ("deletion" to json("status" to "scheduled"))))
        runCurrent()
        assertEquals(SessionGate.OrganizationDeleted("Acme Build", "deleted", "orgA"), seen.last())
        assertEquals(4, seen.size)
    }

    /** In a company that is not the home one, only the membership says so. */
    @Test fun aVisitorsMembershipDecidesTheirAccess() = runTest {
        val visitor = JsonObject(manager + ("organizationId" to JsonPrimitive("home")))
        val seen = follow(SessionGate.Open(session(visitor)))
        serverHas(person = visitor, member = json("role" to "manager", "accountActive" to true))
        runCurrent()
        assertEquals(1, seen.size)
        answer(membership, json("role" to "operative", "accountActive" to true))
        runCurrent()
        assertEquals("operative", (seen.last() as SessionGate.Open).session.permissionLevel)
        answer(membership, json("role" to "operative", "accountActive" to false))
        runCurrent()
        assertEquals(SessionGate.Deactivated("orgA"), seen.last())
        assertTrue("the open company is always the one asked about", asked.all { it == "orgA" })
    }

    @Test fun aPersonWithNoCompanyIsLetInWhenTheyAreAddedToOne() = runTest {
        val seen = follow(SessionGate.NoOrganization)
        answer(account, json("role" to "operative"))
        runCurrent()
        assertEquals(1, seen.size)
        assertEquals("only the account is followed", listOf(account), listener.attached)
        answer(account, operative)
        runCurrent()
        advanceTimeBy(600_000)
        assertEquals("their company could not be read yet", 1, seen.size)
        serverDocuments[company] = DocumentRead.Found(mapOf("name" to "Acme Build"), fromCache = false)
        advanceTimeBy(60_001)
        assertEquals(SessionGate.Open(session(operative)), seen.last())
        assertTrue("then that company is followed", listener.attached.containsAll(listOf(company, membership)))
    }

    // MARK: - Taken off the company

    private val visitor = JsonObject(manager + ("organizationId" to JsonPrimitive("home")))

    /** The rules refuse the company to somebody no longer in it, so the copy held still lists them. */
    @Test fun aPersonTakenOffTheCompanyLeavesIt() = runTest {
        serverDocuments["organizations/home"] = DocumentRead.Found(mapOf("name" to "Home"), fromCache = false)
        val seen = follow(SessionGate.Open(session(visitor)))
        serverHas(person = visitor, member = json("role" to "manager"))
        runCurrent()
        answer(company, open, fromCache = true, failed = 1, refused = true)
        runCurrent()
        assertEquals("refused, but still a member", 1, seen.size)
        answer(membership, null, fromCache = true)
        runCurrent()
        assertEquals("the cache's word is not enough", 1, seen.size)
        answer(membership, null)
        runCurrent()
        assertEquals("home", (seen.last() as SessionGate.Open).session.organizationId)
    }

    @Test fun aPersonTakenOffTheirOnlyCompanyBeforeItAnsweredHasNone() = runTest {
        val seen = follow(shown)
        answer(account, json("role" to "manager"))
        answer(membership, null)
        answer(company, open, fromCache = true)
        runCurrent()
        assertEquals(1, seen.size)
        answer(company, open, fromCache = true, failed = 1, refused = true)
        runCurrent()
        assertEquals(SessionGate.NoOrganization, seen.last())
    }

    /** Their own company opens at Try again, not by itself over the page that has just said why; added again, this one opens. */
    @Test fun aPageThatSaysTheyAreNotInItStays() = runTest {
        serverDocuments["organizations/home"] = DocumentRead.Found(mapOf("name" to "Home"), fromCache = false)
        val told = SessionGate.OrganizationRefused("Not a member", "orgA")
        val seen = follow(told)
        answer(account, visitor)
        answer(membership, null)
        answer(company, open, fromCache = true, failed = 1, refused = true)
        runCurrent()
        assertEquals(listOf<SessionGate>(told), seen)
        answer(membership, json("role" to "manager"))
        answer(company, open)
        runCurrent()
        assertEquals("orgA", (seen.last() as SessionGate.Open).session.organizationId)
    }

    @Test fun aFailedReadIsNotARefusal() = runTest {
        val seen = follow(SessionGate.Open(session(visitor)))
        serverHas(person = visitor)
        runCurrent()
        answer(company, open, fromCache = true, failed = 1)
        runCurrent()
        assertEquals(1, seen.size)
        val states = PlannedSourceStates(1)
        states.snapshot(0, listOf(StoredDocument("orgA", open)), fromCache = false, pendingWrites = false, liveMerge = false)
        states.failed(0)
        assertEquals(false, states.rows().refused)
        states.failed(0, denied = true)
        assertEquals(true, states.rows().refused)
        assertEquals("with the copy it held", listOf(StoredDocument("orgA", open)), states.rows().documents)
        states.snapshot(0, emptyList(), fromCache = false, pendingWrites = false, liveMerge = false)
        assertEquals(false, states.rows().refused)
    }

    // MARK: - Nothing about access changed

    @Test fun fieldsThatDecideNothingLeaveTheSessionAlone() = runTest {
        val seen = follow(shown)
        serverHas()
        runCurrent()
        for (change in listOf(
            "lastSeenAt" to json("seconds" to 1_796_000_000L, "nanoseconds" to 0L),
            "updatedAt" to json("seconds" to 1_796_000_001L, "nanoseconds" to 0L),
            "fcmTokens" to JsonArray(listOf(JsonPrimitive("token"))),
            "mobileNumber" to JsonPrimitive("07700 900000"),
            "displayName" to JsonPrimitive("New name"),
            "organizationId" to JsonPrimitive("orgB"),
        )) {
            answer(account, JsonObject(manager + change))
            runCurrent()
        }
        answer(company, JsonObject(open + ("name" to JsonPrimitive("Acme Build Ltd"))))
        answer(membership, json("role" to "manager", "lastSeenAt" to 1L))
        runCurrent()
        assertEquals(listOf<SessionGate>(shown), seen)
        assertTrue("the listeners stay", listener.removed.isEmpty())
    }

    /**
     * Known issue #1164: what the person signs or sends reads their name from the open session, so a corrected one is put
     * into that same session. The pages stay (no other session is given), and nothing else in the document comes along.
     */
    @Test fun aCorrectedNameOrNumberReachesTheOpenSession() = runTest {
        val named = JsonObject(manager + json("firstName" to "Mai", "surname" to "Day", "mobile" to "07700 900111"))
        val opened = SessionGate.Open(session(named))
        val seen = follow(opened)
        serverHas(person = named)
        runCurrent()
        answer(account, JsonObject(manager + json("firstName" to "Mia", "surname" to "Day", "mobileNumber" to "07700 900222", "lastSeenAt" to 1L)))
        runCurrent()
        assertSame("the session that is open, once", opened, seen.single())
        val expected = JsonObject(manager + json("firstName" to "Mia", "surname" to "Day", "mobileNumber" to "07700 900222"))
        assertEquals("the new number, and the old one gone", expected, opened.session.user)
        assertEquals(expected, opened.session.userDocument)
        // Access that changes afterwards still replaces the session.
        answer(account, JsonObject(operative + json("firstName" to "Mia", "surname" to "Day")))
        runCurrent()
        assertEquals(2, seen.size)
        assertEquals("manager", opened.session.permissionLevel)
    }

    /** What is printed and sent next carries the company's new name; the pages stay as they are. */
    @Test fun aRenamedCompanyReachesTheOpenSession() = runTest {
        val opened = SessionGate.Open(session(manager))
        val seen = follow(opened)
        serverHas()
        runCurrent()
        answer(company, JsonObject(open + ("name" to JsonPrimitive("Acme Build Ltd"))))
        runCurrent()
        assertSame("the session that is open, once", opened, seen.single())
        assertEquals("Acme Build Ltd", opened.session.organizationName)
    }

    /** Every page works its days out in the company's zone, so another one starts them all again. */
    @Test fun aCompanyMovedToAnotherCountryGetsItsTimeZoneAtOnce() = runTest {
        val seen = follow(SessionGate.Open(session(manager)))
        serverHas()
        runCurrent()
        answer(company, JsonObject(open + ("countryCode" to JsonPrimitive("IE"))))
        runCurrent()
        assertEquals(listOf("Europe/London", "Europe/Dublin"), seen.map { (it as SessionGate.Open).session.timeZone })
    }

    /** No answer for which fields those are: the session keeps the name it has, and takes the new one with the next change. */
    @Test fun aNameIsNotTakenWithoutTheRules() = runTest {
        val opened = SessionGate.Open(session(manager))
        val seen = follow(opened, CannedEngine(rules))
        serverHas()
        runCurrent()
        answer(account, JsonObject(manager + json("firstName" to "Mia")))
        runCurrent()
        assertEquals(manager, opened.session.user)
        assertEquals(listOf<SessionGate>(opened), seen)
    }

    // MARK: - Only the server's answer counts

    private val deactivated get() = JsonObject(manager + ("isActive" to JsonPrimitive(false)))

    @Test fun theCacheAnUnconfirmedWriteAndAFailedReadChangeNothing() = runTest {
        val seen = follow(shown)
        serverHas()
        runCurrent()
        answer(account, deactivated, fromCache = true)
        runCurrent()
        answer(account, deactivated, pending = true)
        runCurrent()
        answer(account, deactivated, failed = 1)
        runCurrent()
        answer(account, null, fromCache = true, failed = 1)
        answer(company, null, fromCache = true, failed = 1)
        answer(membership, null, fromCache = true, failed = 1)
        runCurrent()
        assertEquals(listOf<SessionGate>(shown), seen)
        answer(account, deactivated)
        runCurrent()
        assertEquals("the server's own answer counts", SessionGate.Deactivated("orgA"), seen.last())
    }

    @Test fun theCacheNeverGivesAccessBack() = runTest {
        val seen = follow(SessionGate.Deactivated("orgA"))
        serverHas(person = deactivated)
        runCurrent()
        answer(account, manager, fromCache = true)
        runCurrent()
        assertEquals(1, seen.size)
    }

    @Test fun nothingIsWorkedOutBeforeTheServerAnsweredForEveryDocument() = runTest {
        val seen = follow(shown)
        answer(account, deactivated)
        answer(company, open)
        answer(membership, null, fromCache = true)
        runCurrent()
        assertTrue(asked.isEmpty())
        answer(membership, null)
        runCurrent()
        assertEquals(SessionGate.Deactivated("orgA"), seen.last())
    }

    /** As web and iOS; a person deleting their own account also stays on that page. */
    @Test fun aMissingAccountDocumentChangesNothing() = runTest {
        val seen = follow(shown)
        serverHas()
        runCurrent()
        answer(account, null)
        advanceTimeBy(60_000)
        assertEquals(listOf<SessionGate>(shown), seen)
    }

    // MARK: - The rulebook does not answer

    @Test fun withoutAnAnswerTheSessionStaysWhileItIsAskedAgain() = runTest {
        val seen = follow(shown)
        serverHas()
        runCurrent()
        engineAnswers = false
        answer(account, operative)
        advanceTimeBy(6_001)
        assertEquals("asked again, nothing shut", listOf<SessionGate>(shown), seen)
        engineAnswers = true
        advanceTimeBy(8_001)
        assertEquals(SessionGate.Open(session(operative)), seen.last())
        assertEquals(2, seen.size)
    }

    /** As iOS keeps its last answer: a heartbeat with no rules must never close a page. */
    @Test fun withNoAnswerForALongTimeTheSessionStillStays() = runTest {
        val seen = follow(shown)
        serverHas()
        runCurrent()
        engineAnswers = false
        answer(account, JsonObject(manager + ("lastSeenAt" to JsonPrimitive(1L))))
        advanceTimeBy(600_000)
        answer(account, operative)
        advanceTimeBy(600_000)
        assertEquals(listOf<SessionGate>(shown), seen)
        assertTrue("the listeners stay", listener.removed.isEmpty())
        engineAnswers = true
        advanceTimeBy(60_001)
        assertEquals(SessionGate.Open(session(operative)), seen.last())
        assertEquals(2, seen.size)
    }

    /** The gates that wait for Try again are not followed (iOS keeps a company that does not exist). */
    @Test fun gatesWithTryAgainAreNotFollowed() = runTest {
        for (gate in listOf(SessionGate.RulesUnavailable, SessionGate.Unreadable("o1"), SessionGate.OrganizationNotFound("o1"))) {
            assertEquals(listOf<SessionGate>(gate), follow(gate))
        }
        assertTrue(listener.attached.isEmpty())
    }

    @Test fun acceptingTheTermsOnAnotherPhoneOpensTheApp() = runTest {
        val seen = follow(SessionGate.LegalTerms(session(manager), isSuperAdmin = false))
        serverHas()
        runCurrent()
        assertEquals(shown, seen.last())
        assertEquals(2, seen.size)
    }
}
