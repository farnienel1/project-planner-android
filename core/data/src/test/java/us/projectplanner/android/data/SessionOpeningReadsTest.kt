package us.projectplanner.android.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.rulebook.OrganizationSwitcherText

/** What the phone remembers, in memory. */
internal class MemoryPreferences : DataStore<Preferences> {
    override val data = MutableStateFlow(emptyPreferences())
    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences = transform(data.value).also { data.value = it }
}

/**
 * The reads between a tap on the icon and Home: how many, in what order, and how long they take when every trip to the server
 * is one [TRIP]. The rulebook is a stand-in with web's answers for the people used here, so each case also says that the gate is
 * the one it was when the reads were made one after the other; the real rules are `SessionRepositoryTest`'s (emulator).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SessionOpeningReadsTest {
    private val account = "users/u1"
    private fun company(id: String) = "organizations/$id"
    private fun membership(id: String) = "users/u1/orgMemberships/$id"

    // MARK: - The server, the phone's copies, and what was asked of them

    private class Answer(val read: DocumentRead, val after: Long = TRIP, val cached: DocumentRead.Found? = null)

    private val server = mutableMapOf<String, Answer>()

    /** Answers for the first times a path is asked for, before [server]'s. */
    private val first = mutableMapOf<String, MutableList<suspend () -> DocumentRead>>()

    /** Every read as it started, with the trip it started on: "0 users/u1". */
    private val asked = mutableListOf<String>()
    private val stopped = mutableListOf<String>()

    private inner class Reader(private val test: TestScope) : DocumentReader {
        private suspend fun ask(path: String): DocumentRead {
            asked += "${test.currentTime / TRIP} $path"
            var done = false
            try {
                first[path]?.removeFirstOrNull()?.let { return it().also { done = true } }
                val answer = server[path] ?: Answer(DocumentRead.Missing)
                delay(answer.after)
                done = true
                return answer.read
            } finally {
                if (!done) stopped += path
            }
        }
        override suspend fun serverOnly(path: String) = ask(path)
        override suspend fun serverThenCache(path: String) = ask(path).let { if (it is DocumentRead.Failed && !it.refused) server[path]?.cached ?: it else it }
        override suspend fun serverThenCacheEvenRefused(path: String) = ask(path).let { if (it is DocumentRead.Failed) server[path]?.cached ?: it else it }
    }

    private fun found(vararg fields: Pair<String, Any?>) = DocumentRead.Found(mapOf(*fields), fromCache = false)
    private fun offline() = DocumentRead.Failed(IllegalStateException("no answer"))
    private fun refused() = DocumentRead.Failed(IllegalStateException("not allowed"), refused = true)

    // MARK: - The rulebook

    private fun text(value: JsonElement?) = (value as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
    private fun json(vararg fields: Pair<String, Any?>) = JsonObject(fields.associate { (key, value) -> key to (value as? JsonElement ?: FirestoreJson.of(value)) })

    private val rules: Map<String, (JsonArray) -> JsonElement> = mapOf<String, (JsonArray) -> JsonElement>(
        "shouldClearRememberedOrganization" to { a -> a[0].jsonObject.let { JsonPrimitive(text(it["signedOutUserId"]).isNotEmpty() && text(it["signedOutUserId"]) != text(it["nextUserId"])) } },
        "organizationIdFromValue" to { a -> JsonPrimitive(text(a[0]).substringAfterLast('/')) },
        "accessProbeFromReadError" to { JsonPrimitive("unknown") },
        "orgAccessProbeFromReads" to { a ->
            val reads = a[0].jsonObject
            val member = text(reads["membershipRead"]) == "active" || reads["listed"] == JsonPrimitive(true) || reads["isCreator"] == JsonPrimitive(true)
            JsonPrimitive(if (member) "allowed" else if (text(reads["orgRead"]) == "loaded" && text(reads["membershipRead"]) == "missing") "denied" else "unknown")
        },
        "chooseSessionOrganization" to { a ->
            val ask = a[0].jsonObject
            fun open(id: String) = id.isNotEmpty() && text(ask.getValue("probes").jsonObject[id]) != "denied"
            val chosen = listOf("explicitOrganizationId", "rememberedOrganizationId").map { text(ask[it]) }.firstOrNull(::open)
            json("organizationId" to (chosen ?: text(ask["documentOrganizationId"])), "persistOrganizationId" to chosen)
        },
        "organizationIdsMatch" to { a -> JsonPrimitive(text(a[0]) == text(a[1])) },
        "trialLoginBlockMessage" to { a ->
            val ask = a[0].jsonObject
            val company = ask.getValue("orgData").jsonObject
            when {
                company["trialAccessBlocked"] == JsonPrimitive(true) -> JsonPrimitive("Call the office.")
                (ask["memberships"] as JsonArray).size > 1 -> JsonPrimitive("Second trial.")
                else -> JsonNull
            }
        },
        "organizationIsTrial" to { a -> JsonPrimitive(a[0].jsonObject["isTrial"] == JsonPrimitive(true)) },
        "parseCompanyDetails" to { json("countryCode" to "GB") },
        "organizationTimeZone" to { JsonPrimitive("Europe/London") },
        "isHomeOrganization" to { a -> JsonPrimitive(text(a[0].jsonObject["organizationId"]) == text(a[1])) },
        "organizationOpenDecision" to { a ->
            val ask = a[0].jsonObject
            val open = ask["membership"] is JsonObject || ask["membersRole"] is JsonPrimitive && ask["membersRole"] != JsonNull
            json("decision" to if (open) "open" else "refuse", "source" to JsonNull, "stale" to (text(ask["membershipRead"]) == "cached"), "message" to if (open) JsonNull else "Refused: ${text(ask["membershipRead"])}.")
        },
        "memberLineManagerPath" to { a -> JsonPrimitive("organizations/${text(a[0])}/memberLineManagers/${text(a[1])}") },
        "memberNamePath" to { a -> JsonPrimitive("organizations/${text(a[0])}/memberNames/${text(a[1])}") },
        // For the memberships here, which all name a level.
        "organizationLevelFor" to { a ->
            val ask = a[0].jsonObject
            json("level" to text((ask["membership"] as? JsonObject)?.get("role") ?: ask["membersRole"]), "isSuperAdmin" to false, "source" to "membership")
        },
        "organizationSessionUser" to { a ->
            val ask = a[0].jsonObject
            val member = ask["membership"] as? JsonObject
            val level = text(member?.get("role")).ifEmpty { text(ask["membersRole"]) }
            val profile = json(
                "organizationId" to ask["organizationId"], "home" to false, "level" to level, "isSuperAdmin" to false, "isActive" to true, "source" to "membership",
                "permissions" to json("manager" to true), "annualLeaveSelfBook" to true, "timesheetSelfSign" to false,
                "assignedManagerUserIds" to JsonArray(emptyList()), "assignedManagerUserId" to JsonNull, "hasNoLineManager" to false,
            )
            val user = ask.getValue("user").jsonObject + ("role" to JsonPrimitive(level)) + listOfNotNull(member?.get("accountActive")?.let { "isActive" to it })
            json("profile" to profile, "user" to JsonObject(user))
        },
        "permissionLevelOf" to { a -> JsonPrimitive(text(a[0].jsonObject["role"]).ifEmpty { "operative" }) },
        "parseUserDocument" to { a -> a[1] },
        "parseOrganizationName" to { a -> JsonPrimitive(text(a[0].jsonObject["name"])) },
        "isVerifiedPlatformOwner" to { JsonPrimitive(false) },
        "organizationDeletionState" to { a -> (a[0].jsonObject["deletion"] != null).let { json("state" to if (it) "scheduled" else "none", "locked" to it, "eraseAfterMs" to JsonNull) } },
        "organizationDeletedMessage" to { JsonPrimitive("Deleted.") },
        "subscriptionAccess" to { a -> JsonPrimitive(if (text((a[0].jsonObject["billing"] as? JsonObject)?.get("status")) == "canceled") "blocked" else "open") },
        "SUBSCRIPTION_LAPSED_MESSAGE" to { JsonPrimitive("Lapsed.") },
        "legalPackNeedsAcceptance" to { a -> JsonPrimitive(a[0].jsonObject["policyAccepted"] != JsonPrimitive(true)) },
    ) + cannedMemberDetails

    // MARK: - The phone

    private val store = SessionStore(MemoryPreferences())
    private val trials = listOf("orgA", "orgT").map { MembershipRow(it, it, "Admin", subscriptionHasAccess = true, canEnter = true, isTrial = true) }
    private val words = OrganizationSwitcherText("", "", "", "", "", "", "", "", "", "", "")

    private fun TestScope.repository(engine: CannedEngine = CannedEngine(rules)) =
        SessionRepository(engine, Reader(this), store, "1.1", companies = { _, _ -> MembershipList.Ready(trials, words) }) { 0L }

    private val user = SignedInUser("u1", "pat@example.test", emailVerified = true)

    /** Pat, a manager whose own company is orgA; also in orgB as an operative. This phone last had [remembered] open. */
    private suspend fun pat(remembered: String?, vararg fields: Pair<String, Any?>) {
        server[account] = Answer(found("organizationId" to "orgA", "role" to "manager", "policyAccepted" to true, *fields))
        server[company("orgA")] = Answer(found("name" to "Acme Build", "members" to mapOf("u1" to "manager")))
        server[membership("orgA")] = Answer(found("role" to "manager"))
        server[company("orgB")] = Answer(found("name" to "Bob's Co", "members" to mapOf("u1" to "operative")))
        server[membership("orgB")] = Answer(found("role" to "operative"))
        store.setOwner("u1")
        remembered?.let { store.rememberOrganization(it) }
    }

    private fun assertOpens(company: String, level: String, gate: SessionGate) {
        val session = (gate as SessionGate.Open).session
        assertEquals(company to level, session.organizationId to session.permissionLevel)
    }

    // MARK: - The company this phone opened last, for somebody no longer in it

    /** The rules refuse its document to somebody who is not in it, so only their membership can say so. */
    private suspend fun offOrgB(copy: DocumentRead.Found? = null) {
        pat("orgB")
        server[company("orgB")] = Answer(DocumentRead.Failed(IllegalStateException("not allowed"), refused = true), cached = copy)
        server.remove(membership("orgB"))
    }

    /** Failed before: "Unreadable" at every Try again and every new sign-in, so their own company could not be opened here. */
    @Test fun somebodyNoLongerInItIsToldSoAndThenOpensTheirOwn() = runTest {
        offOrgB()
        assertEquals(SessionGate.OrganizationRefused("Refused: loaded.", "orgB"), repository().open(user))
        assertEquals(null, store.rememberedOrganizationId())
        assertOpens("orgA", "manager", repository().open(user))
    }

    /** Failed before: this phone's copy still lists them, so the company opened from it. */
    @Test fun thisPhonesCopyOfItDoesNotOpenIt() = runTest {
        offOrgB(DocumentRead.Found(mapOf("name" to "Bob's Co", "members" to mapOf("u1" to "manager")), fromCache = true))
        assertEquals(SessionGate.OrganizationRefused("Refused: loaded.", "orgB"), repository().open(user))
        assertEquals(null, store.rememberedOrganizationId())
    }

    @Test fun onlyTheServersOwnWordForBothSaysSo() = runTest {
        for ((why, change) in listOf<Pair<String, () -> Unit>>(
            "their membership did not answer" to { server[membership("orgB")] = Answer(offline()) },
            "only this phone has a copy of it" to { server[membership("orgB")] = Answer(offline(), cached = DocumentRead.Found(mapOf("role" to "operative"), fromCache = true)) },
            "they are still in it" to { server[membership("orgB")] = Answer(found("role" to "operative")) },
            "invited" to { server[membership("orgB")] = Answer(found("role" to "operative", "status" to "pending")) },
            "the company did not answer" to { server[company("orgB")] = Answer(offline()) },
        )) {
            offOrgB()
            change()
            assertEquals(why, SessionGate.Unreadable("orgB"), repository().open(user))
            assertEquals(why, "orgB", store.rememberedOrganizationId())
        }
    }

    /** Asked while the app is open: closed to them, and what this phone remembers is not touched. */
    @Test fun askedAboutWhileTheAppIsOpenNothingIsForgotten() = runTest {
        offOrgB()
        val sessions = repository()
        assertEquals(SessionGate.OrganizationRefused("Refused: loaded.", "orgB"), sessions.reopen(user, "orgB", Reader(this)))
        assertEquals(CompanyAccess.Closed, CompanyAccessReader(Reader(this), sessions::reopen).read(user, "orgB"))
        assertEquals("orgB", store.rememberedOrganizationId())
    }

    // MARK: - How many trips

    /** Failed before: four trips one after the other, the company's document read twice. */
    @Test fun aNormalOpeningIsOneTrip() = runTest {
        pat("orgA")
        assertOpens("orgA", "manager", repository().open(user))
        assertEquals(listOf("0 $account", "0 ${company("orgA")}", "0 ${membership("orgA")}"), asked)
        assertEquals(TRIP, currentTime)
        assertEquals("orgA", store.rememberedOrganizationId())
    }

    /** The first opening on a phone: which company is only known from the account. */
    @Test fun withNothingRememberedNoCompanyIsReadBeforeTheAccountIs() = runTest {
        pat(null)
        assertOpens("orgA", "manager", repository().open(user))
        assertEquals(listOf("0 $account", "1 ${company("orgA")}", "1 ${membership("orgA")}"), asked)
        assertEquals(2 * TRIP, currentTime)
        assertEquals(null, store.rememberedOrganizationId())
    }

    /** Failed before: eight trips. Their own company is still asked about, as the rulebook chooses between the two. */
    @Test fun anotherCompanyIsThreeTrips() = runTest {
        pat("orgB")
        assertOpens("orgB", "operative", repository().open(user))
        assertEquals(
            listOf(
                "0 $account", "0 ${company("orgB")}", "0 ${membership("orgB")}",
                "1 ${company("orgA")}", "1 ${membership("orgA")}",
                "2 organizations/orgB/memberLineManagers/u1", "2 organizations/orgB/memberNames/u1", "2 organizations/orgB/memberDetails/u1",
            ),
            asked,
        )
        assertEquals(3 * TRIP, currentTime)
    }

    @Test fun aSwitchReadsTheCompanyAskedForOnce() = runTest {
        pat("orgA")
        assertOpens("orgB", "operative", repository().open(user, explicitOrganizationId = "orgB"))
        assertEquals(1, asked.count { it.endsWith(company("orgB")) })
        assertEquals("orgB", store.rememberedOrganizationId())
    }

    /** Step 1 comes first: a company the last person left here is never read for the next one. */
    @Test fun nothingOfTheLastPersonsCompanyIsRead() = runTest {
        pat("orgB")
        store.setOwner("somebody-else")
        assertOpens("orgA", "manager", repository().open(user))
        assertEquals(emptyList<String>(), asked.filter { "orgB" in it })
        assertEquals("u1", store.ownerUserId())
    }

    // MARK: - Every way it can end is the one it was

    @Test fun anAccountThatCannotBeReadEndsAtOnceWhateverTheCompanySays() = runTest {
        pat("orgA")
        server[account] = Answer(offline())
        server[company("orgA")] = Answer(found("trialAccessBlocked" to true), after = 60 * TRIP)
        assertEquals(SessionGate.Unreadable(), repository().open(user))
        assertEquals("not waited for", TRIP, currentTime)
        assertEquals("and let go", listOf(company("orgA"), membership("orgA")), stopped)
        // Also when the rulebook has no answer to which company that is: the account comes first.
        assertEquals(SessionGate.Unreadable(), repository(CannedEngine(rules - "organizationIdFromValue")).open(user))
        assertEquals(SessionGate.RulesUnavailable, run { pat("orgA"); repository(CannedEngine(rules - "organizationIdFromValue")).open(user) })
    }

    @Test fun anAccountFromThisPhonesCopyOpens() = runTest {
        pat("orgA")
        server[account] = Answer(offline(), cached = DocumentRead.Found(mapOf("organizationId" to "orgA", "role" to "manager", "policyAccepted" to true), fromCache = true))
        assertOpens("orgA", "manager", repository().open(user))
    }

    /**
     * What pages read is not taken from this phone once the server has refused it, but the session's own reads are, as before:
     * the account, the company it is in, and the membership of another one, which the rulebook takes at any age (RULEBOOK §14).
     */
    @Test fun aRefusedAccountCompanyAndMembershipStillOpenFromThisPhonesCopies() = runTest {
        pat("orgA")
        server[account] = Answer(refused(), cached = DocumentRead.Found(mapOf("organizationId" to "orgA", "role" to "manager", "policyAccepted" to true), fromCache = true))
        server[company("orgA")] = Answer(refused(), cached = DocumentRead.Found(mapOf("name" to "Acme, kept"), fromCache = true))
        assertEquals("Acme, kept", (repository().open(user) as SessionGate.Open).session.organizationName)
        pat("orgB")
        server[membership("orgB")] = Answer(refused(), cached = DocumentRead.Found(mapOf("role" to "operative"), fromCache = true))
        assertOpens("orgB", "operative", repository().open(user))
    }

    @Test fun aCompanyThatCannotBeReadIsAskedForAgainAndThenTakenFromThisPhone() = runTest {
        pat("orgA")
        server[company("orgA")] = Answer(offline())
        assertEquals(SessionGate.Unreadable("orgA"), repository().open(user))
        // Beside the account, for the probe, and for the session with this phone's copy behind it.
        assertEquals(listOf("0", "1", "2"), asked.filter { it.endsWith(company("orgA")) }.map { it.substringBefore(' ') })
        server[company("orgA")] = Answer(offline(), cached = DocumentRead.Found(mapOf("name" to "Acme, kept"), fromCache = true))
        assertEquals("Acme, kept", (repository().open(user) as SessionGate.Open).session.organizationName)
    }

    @Test fun eachGateIsTheOneItWas() = runTest {
        suspend fun gate(remembered: String?, vararg person: Pair<String, Any?>, change: () -> Unit = {}): SessionGate {
            store.forgetOrganization()
            server.clear()
            pat(remembered, *person)
            change()
            return repository().open(user)
        }
        fun orgA(vararg fields: Pair<String, Any?>) { server[company("orgA")] = Answer(found("name" to "Acme Build", *fields)) }
        for (remembered in listOf("orgA", null)) {
            assertEquals(SessionGate.OrganizationNotFound("orgA"), gate(remembered) { server.remove(company("orgA")) })
            assertEquals(SessionGate.Deactivated("orgA"), gate(remembered, "isActive" to false))
            assertEquals("also when the company cannot be read", SessionGate.Deactivated("orgA"), gate(remembered, "isActive" to false) { server[company("orgA")] = Answer(offline()) })
            assertEquals("a locked company before it", SessionGate.TrialBlocked("Call the office.", "orgA"), gate(remembered, "isActive" to false) { orgA("trialAccessBlocked" to true) })
            assertEquals(SessionGate.TrialBlocked("Second trial.", "orgA"), gate(remembered) { orgA("isTrial" to true) })
            assertEquals(SessionGate.OrganizationDeleted("Acme Build", "Deleted.", "orgA"), gate(remembered) { orgA("deletion" to mapOf("status" to "scheduled"), "billing" to mapOf("status" to "canceled")) })
            assertEquals(SessionGate.SubscriptionLapsed("Lapsed.", "orgA"), gate(remembered) { orgA("billing" to mapOf("status" to "canceled")) })
            assertTrue(gate(remembered, "policyAccepted" to false) is SessionGate.LegalTerms)
        }
        assertEquals(SessionGate.NoOrganization, gate(null) { server.remove(account) })
        // Another company: off it, not there, unreadable, turned off there.
        assertOpens("orgA", "manager", gate("orgB") { server[company("orgB")] = Answer(found("name" to "Bob's Co")); server.remove(membership("orgB")) })
        assertEquals(SessionGate.OrganizationNotFound("orgB"), gate("orgB") { server.remove(company("orgB")) })
        assertEquals(SessionGate.Unreadable("orgB"), gate("orgB") { server[company("orgB")] = Answer(offline()) })
        assertEquals(SessionGate.Deactivated("orgB"), gate("orgB") { server[membership("orgB")] = Answer(found("role" to "operative", "accountActive" to false)) })
        assertEquals(SessionGate.OrganizationRefused("Refused: failed.", "orgB"), gate("orgB") { orgB(); server[membership("orgB")] = Answer(offline()) })
    }

    private fun orgB() { server[company("orgB")] = Answer(found("name" to "Bob's Co")) }

    /** Nothing more of another company is read until the rulebook has said it opens, from this phone's copy too. */
    @Test fun anotherCompanysRecordsWaitForItsAnswer() = runTest {
        pat("orgB")
        orgB()
        server[membership("orgB")] = Answer(offline())
        repository().open(user)
        assertEquals(emptyList<String>(), asked.filter { "/member" in it })
        server[membership("orgB")] = Answer(offline(), cached = DocumentRead.Found(mapOf("role" to "operative"), fromCache = true))
        assertOpens("orgB", "operative", repository().open(user))
    }

    // MARK: - A read started beside the account's that is late, fails or is not needed

    @Test fun aLateCompanyIsWaitedForAndReadOnce() = runTest {
        pat("orgA")
        server[company("orgA")] = Answer(found("name" to "Acme Build", "members" to mapOf("u1" to "manager")), after = 2 * TRIP)
        assertOpens("orgA", "manager", repository().open(user))
        assertEquals(3, asked.size)
        assertEquals(2 * TRIP, currentTime)
    }

    /** The first read of the day also opens the connection, so the 2.5 seconds may not have been enough: it is read again, as before. */
    @Test fun aCompanyThatDidNotAnswerBesideTheAccountIsReadAgain() = runTest {
        for (fault in listOf<suspend () -> DocumentRead>({ offline() }, { error("the reader broke") }, { DocumentRead.Found(mapOf("trialAccessBlocked" to true), fromCache = true) })) {
            pat("orgA")
            asked.clear()
            for (path in listOf(company("orgA"), membership("orgA"))) first[path] = mutableListOf(fault)
            assertOpens("orgA", "manager", repository().open(user))
            assertEquals(5, asked.size)
        }
    }

    /**
     * The account came quickly and the company did not: asked again it has what is left of the 2.5 seconds since the account, not
     * 2.5 of its own (failed before: 6.2 seconds). Then the long read, and nobody is taken off a company over it.
     */
    @Test fun aCompanyReadAgainHasOnlyWhatIsLeftOfTheProbe() = runTest {
        pat("orgB")
        server[account] = Answer(server.getValue(account).read, after = 200)
        server.remove(membership("orgB"))
        orgB()
        first[company("orgB")] = mutableListOf({ delay(2_500); offline() }, { delay(2_500); offline() })
        var probed = 0L
        val reader = object : DocumentReader {
            val asks = Reader(this@runTest)
            override suspend fun serverOnly(path: String) = asks.serverOnly(path)
            override suspend fun serverThenCache(path: String): DocumentRead {
                if (path == company("orgB")) probed = currentTime
                return asks.serverThenCache(path)
            }
        }
        val gate = SessionRepository(CannedEngine(rules), reader, store, "1.1") { 0L }.open(user)
        // A failed probe is "not known", so the company stays: "denied" would have opened orgA.
        assertEquals(SessionGate.OrganizationRefused("Refused: loaded.", "orgB"), gate)
        assertEquals("2.5 seconds after the account, then orgA's probe", 200 + 2_500 + TRIP, probed)
        assertEquals("two for the probe and the long one", 3, asked.count { it.endsWith(company("orgB")) })
        assertEquals("the second was stopped", 1, stopped.count { it == company("orgB") })
    }

    /** What is left is enough: the answer counts, and the long read is not needed. */
    @Test fun aCompanyReadAgainInTimeCounts() = runTest {
        pat("orgA")
        first[company("orgA")] = mutableListOf({ delay(2 * TRIP); offline() })
        assertOpens("orgA", "manager", repository().open(user))
        assertEquals(2, asked.count { it.endsWith(company("orgA")) })
        assertEquals(3 * TRIP, currentTime)
    }

    @Test fun anOpeningThatIsLeftStopsEveryRead() = runTest {
        pat("orgA")
        server[account] = Answer(found("organizationId" to "orgA"), after = 5 * TRIP)
        for (path in listOf(company("orgA"), membership("orgA"))) first[path] = mutableListOf({ awaitCancellation() })
        val opening = launch { repository().open(user) }
        advanceTimeBy(TRIP)
        opening.cancel()
        runCurrent()
        assertTrue(opening.isCompleted)
        assertEquals(setOf(account, company("orgA"), membership("orgA")), stopped.toSet())
        assertEquals(TRIP, currentTime)
    }

    // MARK: - A company asked about while the app is open

    /**
     * There a refused document is itself an answer ([CompanyAccessReader]: they were taken off the company), so it is asked for
     * only once the account is known, as before.
     */
    @Test fun aCompanyIsNotReadAheadWhileTheAppIsOpen() = runTest {
        pat("orgA")
        server[account] = Answer(offline())
        server[company("orgB")] = Answer(DocumentRead.Failed(IllegalStateException("no"), refused = true), after = 0)
        val sessions = repository()
        assertEquals(CompanyAccess.NotKnown, CompanyAccessReader(Reader(this), sessions::reopen).read(user, "orgB"))
        assertEquals(listOf("0 $account"), asked)
        assertEquals("orgA", store.rememberedOrganizationId())
    }

    private companion object {
        const val TRIP = 1_000L
    }
}
