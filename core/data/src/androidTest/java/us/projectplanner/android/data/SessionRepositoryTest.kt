package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.Timestamp
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.SandboxRulebookEngine
import us.projectplanner.android.rulebook.constant
import kotlin.time.Duration.Companion.seconds

/**
 * The session and its gates, with the real packed rulebook and made-up documents (no Firebase). Each case is one of
 * the iOS root-view outcomes. Nothing here checks a Kotlin rule: every decision under test is the rulebook's.
 */
@RunWith(AndroidJUnit4::class)
class SessionRepositoryTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val store by lazy { SessionStore(context) }
    private val docs = mutableMapOf<String, DocumentRead>()
    private val reader = object : DocumentReader {
        override suspend fun serverThenCache(path: String) = docs[path] ?: DocumentRead.Missing
        override suspend fun serverOnly(path: String) = docs[path] ?: DocumentRead.Missing
    }
    private val now = 1_796_000_000_000L // 1 Dec 2026
    private val repo by lazy { SessionRepository(engine, reader, store, legalPackVersion = "1.1", companies = { uid, id -> memberships.load(uid, id, null) }) { now } }

    /** The person's companies for the one-trial rule: what the `members` query finds. */
    private var listed: QueryRead = QueryRead.Failed(IllegalStateException("not asked for in this test"))
    private val memberships by lazy {
        OrganizationMemberships(
            engine, reader,
            object : MembershipQueries {
                override suspend fun listedIn(uid: String) = listed
                override suspend fun createdBy(uid: String) = QueryRead.Found(emptyList())
                override suspend fun memberships(uid: String) = QueryRead.Found(emptyList())
            },
            store::rememberedOrganizationId,
        ) { now }
    }
    private val alice = SignedInUser("alice-uid", "alice@example.test", emailVerified = true)

    private fun found(vararg pairs: Pair<String, Any?>) = DocumentRead.Found(mapOf(*pairs), fromCache = false)

    private fun org(id: String, name: String, vararg extra: Pair<String, Any?>) {
        docs["organizations/$id"] = found("name" to name, "countryCode" to "NZ", "members" to mapOf("alice-uid" to "admin"), *extra)
    }

    @Before fun reset() = runBlocking {
        docs.clear()
        store.forgetOrganization()
        store.setOwner("")
    }

    private val accepted = arrayOf("policyAccepted" to true, "legalPackVersion" to "1.1")

    @Test fun theDocumentOrganisationOpensInItsOwnZoneAndIsNotRemembered() = runTest(timeout = 60.seconds) {
        docs["users/alice-uid"] = found("organizationId" to "orgA", "displayName" to "Alice", "role" to "admin", *accepted)
        org("orgA", "Acme Build")
        val gate = repo.open(alice) as SessionGate.Open
        assertEquals("orgA", gate.session.organizationId)
        assertEquals("Acme Build", gate.session.organizationName)
        assertEquals("Pacific/Auckland", gate.session.timeZone)
        assertEquals("admin", gate.session.permissionLevel)
        assertNull("the user-document fallback is never remembered", store.rememberedOrganizationId())
        assertEquals("alice-uid", store.ownerUserId())
    }

    @Test fun aDeactivatedAccountStopsFirst() = runTest(timeout = 60.seconds) {
        docs["users/alice-uid"] = found("organizationId" to "orgA", "isActive" to false)
        org("orgA", "Acme Build", "billing" to mapOf("status" to "canceled"))
        assertEquals(SessionGate.Deactivated("orgA"), repo.open(alice))
    }

    @Test fun noOrganisationOnTheAccount() = runTest(timeout = 60.seconds) {
        docs["users/alice-uid"] = found("displayName" to "Alice")
        assertEquals(SessionGate.NoOrganization, repo.open(alice))
    }

    @Test fun aDeletedOrganisationShowsTheRulebookMessage() = runTest(timeout = 60.seconds) {
        docs["users/alice-uid"] = found("organizationId" to "orgA")
        org("orgA", "Acme Build", "deletion" to mapOf("status" to "scheduled", "eraseAfter" to Timestamp(1_798_761_600L, 0)))
        val gate = repo.open(alice) as SessionGate.OrganizationDeleted
        assertEquals("Acme Build", gate.organizationName)
        assertEquals("This organisation has been deleted and will be erased on 1 January 2027.", gate.message)
    }

    @Test fun aLockedCompanySignsThePersonOutWithItsOwnWordsBeforeAnyOtherGate() = runTest(timeout = 60.seconds) {
        docs["users/alice-uid"] = found("organizationId" to "orgA", "isActive" to false)
        org("orgA", "Acme Build", "trialAccessBlocked" to true, "trialAccessBlockedMessage" to "Call the office.", "billing" to mapOf("status" to "canceled"))
        assertEquals(SessionGate.TrialBlocked("Call the office."), repo.open(alice))
        assertEquals(SessionRepository.SwitchCheck.Refused("Call the office."), repo.switchCheck("alice-uid", "orgA"))
    }

    @Test fun onlyThePersonsFirstTrialOpens() = runTest(timeout = 60.seconds) {
        docs["users/alice-uid"] = found("organizationId" to "orgB", *accepted)
        org("orgA", "First Trial", "isTrial" to true, "createdAt" to Timestamp(1_700_000_000L, 0))
        org("orgB", "Second Trial", "isTrial" to true, "createdAt" to Timestamp(1_750_000_000L, 0))
        listed = QueryRead.Found(listOf("orgA", "orgB").map { it to (docs.getValue("organizations/$it") as DocumentRead.Found).data })
        val blocked = "Email info@projectplanner.us to unlock this organisation."
        assertEquals(SessionGate.TrialBlocked(blocked), repo.open(alice))
        assertEquals(SessionRepository.SwitchCheck.Refused(blocked), repo.switchCheck("alice-uid", "orgB"))
        assertEquals(SessionRepository.SwitchCheck.Allowed("orgA"), repo.switchCheck("alice-uid", "orgA"))
    }

    @Test fun aTrialOpensWhenTheOtherCompaniesCantBeRead() = runTest(timeout = 60.seconds) {
        docs["users/alice-uid"] = found("organizationId" to "orgB", *accepted)
        org("orgB", "Second Trial", "isTrial" to true, "createdAt" to Timestamp(1_750_000_000L, 0))
        assertTrue(repo.open(alice) is SessionGate.Open)
    }

    @Test fun aSwitchToALapsedCompanyIsRefusedWithTheRulebooksWords() = runTest(timeout = 60.seconds) {
        docs["users/alice-uid"] = found("organizationId" to "orgA")
        org("orgA", "Acme Build", "billing" to mapOf("status" to "canceled"))
        val lapsed = (engine.constant("SUBSCRIPTION_LAPSED_MESSAGE") as RuleAnswer.Value).json as JsonPrimitive
        assertEquals(SessionRepository.SwitchCheck.Refused(lapsed.content), repo.switchCheck("alice-uid", "orgA"))
    }

    @Test fun aLapsedSubscriptionBlocksAdminsToo() = runTest(timeout = 60.seconds) {
        docs["users/alice-uid"] = found("organizationId" to "orgA", "role" to "admin")
        org("orgA", "Acme Build", "billing" to mapOf("status" to "canceled"))
        val gate = repo.open(alice) as SessionGate.SubscriptionLapsed
        assertTrue(gate.message, gate.message.startsWith("The organisation's Project Planner subscription has lapsed."))
    }

    @Test fun pastDueWithinGraceStaysOpen() = runTest(timeout = 60.seconds) {
        docs["users/alice-uid"] = found("organizationId" to "orgA", *accepted)
        val twoDaysAgo = Timestamp((now / 1000) - 2 * 86_400, 0)
        org("orgA", "Acme Build", "billing" to mapOf("status" to "past_due", "lastPaymentFailedAt" to twoDaysAgo))
        assertTrue(repo.open(alice) is SessionGate.Open)
    }

    @Test fun theRememberedOrganisationWinsWhileItsReadIsUnknown() = runTest(timeout = 60.seconds) {
        store.setOwner("alice-uid")
        store.rememberOrganization("orgB")
        docs["users/alice-uid"] = found("organizationId" to "orgA")
        org("orgA", "Acme Build")
        docs["organizations/orgB"] = DocumentRead.Failed(IllegalStateException("offline"))
        // The probe failed (unknown), so orgB is kept. orgB is not her home company: her rights there need its
        // document (`organizationOpenDecision`, `organizationSessionUser`), which couldn't be read, so nothing is guessed.
        assertEquals(SessionGate.Unreadable, repo.open(alice))
        assertEquals("orgB", store.rememberedOrganizationId())
    }

    @Test fun aRememberedOrganisationThatDeniesFallsBackToTheDocument() = runTest(timeout = 60.seconds) {
        store.setOwner("alice-uid")
        store.rememberOrganization("orgB")
        docs["users/alice-uid"] = found("organizationId" to "orgA", *accepted)
        org("orgA", "Acme Build")
        docs["organizations/orgB"] = found("name" to "Other Co", "members" to mapOf("someone-else" to "admin"))
        val gate = repo.open(alice) as SessionGate.Open
        assertEquals("orgA", gate.session.organizationId)
    }

    @Test fun anotherPersonsRememberedOrganisationIsForgotten() = runTest(timeout = 60.seconds) {
        store.setOwner("bob-uid")
        store.rememberOrganization("orgB")
        docs["users/alice-uid"] = found("organizationId" to "orgA", *accepted)
        org("orgA", "Acme Build")
        org("orgB", "Bob's Co")
        val gate = repo.open(alice) as SessionGate.Open
        assertEquals("orgA", gate.session.organizationId)
        assertEquals("alice-uid", store.ownerUserId())
    }

    @Test fun aMissingOrganisationDocumentIsNotReplacedByAnother() = runTest(timeout = 60.seconds) {
        store.setOwner("alice-uid")
        store.rememberOrganization("orgGone")
        docs["users/alice-uid"] = found("organizationId" to "orgA")
        org("orgA", "Acme Build")
        // orgGone's probe is "unknown" (missing document), so the rulebook keeps it, as iOS does: "Organization not found".
        assertEquals(SessionGate.OrganizationNotFound, repo.open(alice))
    }

    @Test fun aMissingHomeOrganisationDocumentIsNotFound() = runTest(timeout = 60.seconds) {
        docs["users/alice-uid"] = found("organizationId" to "orgGone")
        assertEquals(SessionGate.OrganizationNotFound, repo.open(alice))
    }

    @Test fun deactivatedWinsEvenWhenTheOrganisationCantBeRead() = runTest(timeout = 60.seconds) {
        docs["users/alice-uid"] = found("organizationId" to "orgA", "isActive" to false)
        docs["organizations/orgA"] = DocumentRead.Failed(IllegalStateException("offline"))
        assertEquals(SessionGate.Deactivated("orgA"), repo.open(alice))
    }

    @Test fun theStoredKeyIsTheRulebooksIosKey() = runTest(timeout = 60.seconds) {
        val answer = engine.constant("IOS_SESSION_ORGANIZATION_STORAGE_KEY") as RuleAnswer.Value
        assertEquals(JsonPrimitive(SessionStore.ORGANIZATION_KEY), answer.json)
    }

    @Test fun theTermsComeLastAndAgainForANewVersion() = runTest(timeout = 60.seconds) {
        docs["users/alice-uid"] = found("organizationId" to "orgA", "isSuperAdmin" to true)
        org("orgA", "Acme Build")
        val never = repo.open(alice) as SessionGate.LegalTerms
        assertTrue("a super admin also confirms authority", never.isSuperAdmin)
        assertEquals("Acme Build", never.session.organizationName)
        docs["users/alice-uid"] = found("organizationId" to "orgA", "policyAccepted" to true, "legalPackVersion" to "1.0")
        assertTrue("an older pack is asked again", repo.open(alice) is SessionGate.LegalTerms)
    }

    @Test fun anUnreadableAccountIsNotGuessed() = runTest(timeout = 60.seconds) {
        docs["users/alice-uid"] = DocumentRead.Failed(IllegalStateException("offline, nothing cached"))
        assertEquals(SessionGate.Unreadable, repo.open(alice))
    }

    // Switch organisation (parity A8).

    @Test fun aSwitchToTheHomeOrganisationIsAllowedAndRemembered() = runTest(timeout = 60.seconds) {
        store.setOwner("alice-uid")
        store.rememberOrganization("orgB")
        docs["users/alice-uid"] = found("organizationId" to "orgA", *accepted)
        org("orgA", "Acme Build")
        org("orgB", "Bob's Co")
        assertEquals(SessionRepository.SwitchCheck.Allowed("orgA"), repo.switchCheck("alice-uid", "orgA"))
        val gate = repo.open(alice, explicitOrganizationId = "orgA") as SessionGate.Open
        assertEquals("orgA", gate.session.organizationId)
        assertEquals("an explicit switch is remembered", "orgA", store.rememberedOrganizationId())
    }

    @Test fun aSwitchToAnOrganisationThatDoesNotListThePersonIsRefused() = runTest(timeout = 60.seconds) {
        docs["users/alice-uid"] = found("organizationId" to "orgA", *accepted)
        org("orgA", "Acme Build")
        docs["organizations/orgB"] = found("name" to "Other Co", "members" to mapOf("someone-else" to "admin"))
        assertEquals(SessionRepository.SwitchCheck.NotAMember, repo.switchCheck("alice-uid", "orgB"))
        assertNull(store.rememberedOrganizationId())
    }

    @Test fun aSwitchToAMissingOrganisationIsNotFound() = runTest(timeout = 60.seconds) {
        docs["users/alice-uid"] = found("organizationId" to "orgA", *accepted)
        org("orgA", "Acme Build")
        assertEquals(SessionRepository.SwitchCheck.NotFound, repo.switchCheck("alice-uid", "orgGone"))
    }

    @Test fun anotherCompanyOpensWithItsOwnRightsNotTheHomeCompanys() = runTest(timeout = 60.seconds) {
        docs["users/alice-uid"] = found("organizationId" to "orgA", "role" to "admin", "displayName" to "Alice", "employmentType" to "paye", *accepted)
        org("orgA", "Acme Build")
        // Alice is listed in orgB as an operative: her admin rights from orgA are never used there (P46).
        docs["organizations/orgB"] = found("name" to "Bob's Co", "countryCode" to "NZ", "members" to mapOf("alice-uid" to "operative"))
        assertEquals(SessionRepository.SwitchCheck.Allowed("orgB"), repo.switchCheck("alice-uid", "orgB"))
        val session = (repo.open(alice, explicitOrganizationId = "orgB") as SessionGate.Open).session
        assertEquals("orgB", session.organizationId)
        assertEquals("operative", session.permissionLevel)
        assertEquals(JsonPrimitive("operative"), session.userDocument["role"])
        assertEquals(JsonPrimitive(false), session.userDocument["adminAccess"])
        assertEquals(JsonPrimitive("Alice"), session.userDocument["displayName"])
        // `organizationSessionUser` (P264, review M1): the home company's employment type does not come along.
        assertNull(session.userDocument["employmentType"])
        assertEquals("operative", session.otherCompany?.membersRole)
    }

    @Test fun anotherCompanysMembershipDecidesTheLevelAndActive() = runTest(timeout = 60.seconds) {
        docs["users/alice-uid"] = found("organizationId" to "orgA", "role" to "operative", *accepted)
        org("orgA", "Acme Build")
        docs["organizations/orgB"] = found("name" to "Bob's Co", "countryCode" to "NZ", "members" to mapOf("alice-uid" to "manager"))
        docs["users/alice-uid/orgMemberships/orgB"] = found("role" to "manager", "permissions" to mapOf("manager" to true))
        assertEquals("manager", (repo.open(alice, explicitOrganizationId = "orgB") as SessionGate.Open).session.permissionLevel)
        // Turned off in orgB only (`accountActive`): orgB stops at Deactivated, whatever the users document says.
        docs["users/alice-uid/orgMemberships/orgB"] = found("role" to "manager", "accountActive" to false)
        assertEquals(SessionGate.Deactivated("orgB"), repo.open(alice, explicitOrganizationId = "orgB"))
        // Role and toggles that disagree (manager with adminAccess): `organizationSessionUser` writes the level's own
        // flags, so the session document is a manager's too (review H1, 1.130.0).
        docs["users/alice-uid/orgMemberships/orgB"] = found("role" to "manager", "permissions" to mapOf("adminAccess" to true))
        val mixed = (repo.open(alice, explicitOrganizationId = "orgB") as SessionGate.Open).session
        assertEquals("manager", mixed.permissionLevel)
        assertEquals(JsonPrimitive(false), mixed.userDocument["adminAccess"])
        // A membership's `isSuperAdmin` never makes her the Super Admin there (1.130.1).
        docs["users/alice-uid/orgMemberships/orgB"] = found("role" to "admin", "isSuperAdmin" to true)
        val admin = (repo.open(alice, explicitOrganizationId = "orgB") as SessionGate.Open).session
        assertEquals("admin", admin.permissionLevel)
        assertEquals(JsonPrimitive(false), admin.userDocument["isSuperAdmin"])
        // A membership that can be read neither from the server nor from this phone, with a `members` entry: the
        // rulebook opens at that entry's level (`organizationOpenDecision`, source "members").
        docs["users/alice-uid/orgMemberships/orgB"] = DocumentRead.Failed(IllegalStateException("offline"))
        assertEquals("manager", (repo.open(alice, explicitOrganizationId = "orgB") as SessionGate.Open).session.permissionLevel)
    }

    @Test fun anotherCompanysCreatorIsItsSuperAdmin() = runTest(timeout = 60.seconds) {
        docs["users/alice-uid"] = found("organizationId" to "orgA", "role" to "operative", *accepted)
        org("orgA", "Acme Build")
        docs["organizations/orgB"] = found("name" to "Bob's Co", "countryCode" to "NZ", "creatorUserId" to "alice-uid")
        val session = (repo.open(alice, explicitOrganizationId = "orgB") as SessionGate.Open).session
        assertEquals("admin", session.permissionLevel)
        assertEquals(JsonPrimitive(true), session.userDocument["isSuperAdmin"])
        assertEquals(JsonPrimitive(true), session.userDocument["organizationSuperAdmin"])
    }

    @Test fun anotherCompanyWithNoMembershipNoEntryAndAFailedReadIsRefused() = runTest(timeout = 60.seconds) {
        docs["users/alice-uid"] = found("organizationId" to "orgA", "role" to "admin", *accepted)
        org("orgA", "Acme Build")
        docs["organizations/orgB"] = found("name" to "Bob's Co", "countryCode" to "NZ")
        docs["users/alice-uid/orgMemberships/orgB"] = DocumentRead.Failed(IllegalStateException("offline"))
        // The failed probe is "unknown", so orgB is kept; the rulebook refuses it with its own words, never her orgA rights.
        val message = (engine.constant("ORGANIZATION_OPEN_REFUSED_MESSAGE") as RuleAnswer.Value).json as JsonPrimitive
        assertEquals(SessionGate.OrganizationRefused(message.content, "orgB"), repo.open(alice, explicitOrganizationId = "orgB"))
    }

    @Test fun anotherCompanyIsNotJudgedByTheHomeDocumentsActiveFlag() = runTest(timeout = 60.seconds) {
        // Deactivated in her home company only: in orgB the home document's isActive is not hers (no membership, so
        // `organizationSessionUser` says active), and orgB opens.
        store.setOwner("alice-uid")
        store.rememberOrganization("orgB")
        docs["users/alice-uid"] = found("organizationId" to "orgA", "isActive" to false, *accepted)
        org("orgA", "Acme Build")
        org("orgB", "Bob's Co")
        assertEquals("orgB", (repo.open(alice) as SessionGate.Open).session.organizationId)
        // Her home company still stops at Deactivated.
        assertEquals(SessionGate.Deactivated("orgA"), repo.open(alice, explicitOrganizationId = "orgA"))
    }

    @Test fun anAccountWithNoOrganisationIdOpensACompanyWithThatCompanysRights() = runTest(timeout = 60.seconds) {
        // Known issue #40: with no organisationId on users/{uid} there is no home company, so every company is opened
        // with `organizationSessionUser` (here her `members` entry, admin); the users document's rights are never used.
        store.setOwner("alice-uid")
        store.rememberOrganization("orgB")
        docs["users/alice-uid"] = found("displayName" to "Alice", *accepted)
        org("orgB", "Bob's Co")
        val session = (repo.open(alice) as SessionGate.Open).session
        assertEquals("orgB", session.organizationId)
        assertEquals("admin", session.permissionLevel)
    }

    private val engine get() = TestEngine.engine
}
