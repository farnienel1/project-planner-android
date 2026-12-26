package us.projectplanner.android.data

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Whether a company that is not open opens for the person signed in (known issue #1391). The gates are stand-ins; how the real
 * ones are worked out: `SessionRepositoryTest` (emulator).
 */
class CompanyAccessReaderTest {
    private val nobody = JsonObject(emptyMap())
    private val user = SignedInUser("u1", "pat@example.test", emailVerified = true)
    private fun session(organizationId: String, uid: String = "u1") = Session(uid, null, organizationId, "Acme", "Europe/London", "operative", nobody, nobody)

    private var gate: SessionGate = SessionGate.Unreadable("org1")
    private var stored: DocumentRead = DocumentRead.Missing
    private val asked = mutableListOf<Pair<String, String?>>()

    /** What the rulebook's steps are shown of the company's document. */
    private var shown: DocumentRead? = null

    private suspend fun access(): CompanyAccess = CompanyAccessReader(
        object : DocumentReader {
            override suspend fun serverThenCache(path: String) = stored
            override suspend fun serverOnly(path: String) = stored
        },
    ) { who, organizationId, documents ->
        asked += who.uid to organizationId
        shown = documents.serverThenCache("organizations/org1")
        gate
    }.read(user, "org1")

    @Test fun onlyThatCompanyOpensAndOnlyForThatPerson() = runTest {
        val own = session("org1")
        gate = SessionGate.Open(own)
        assertEquals(CompanyAccess.Opens(own), access())
        assertEquals(listOf("u1" to "org1"), asked)
        // Not a member any more: the rulebook goes to their document's company instead.
        for (other in listOf(session("org2"), session("org1", uid = "u2"))) {
            gate = SessionGate.Open(other)
            assertEquals(CompanyAccess.Closed, access())
        }
    }

    @Test fun aClosedCompanyIsToldFromOneThatCouldNotBeRead() = runTest {
        for (closed in listOf(
            SessionGate.Deactivated("org1"), SessionGate.OrganizationDeleted("Acme", "Deleted", "org1"), SessionGate.SubscriptionLapsed("Lapsed", "org1"),
            SessionGate.TrialBlocked("Locked", "org1"), SessionGate.NoOrganization, SessionGate.OrganizationNotFound("org1"),
        )) {
            gate = closed
            assertEquals("$closed", CompanyAccess.Closed, access())
        }
        for (open in listOf(
            SessionGate.Unreadable("org1"), SessionGate.RulesUnavailable, SessionGate.OrganizationRefused("Couldn't load", "org1"),
            SessionGate.LegalTerms(session("org1"), isSuperAdmin = false),
        )) {
            gate = open
            assertEquals("$open", CompanyAccess.NotKnown, access())
        }
        // Taken off it: its rules refuse the document.
        for (off in listOf(SessionGate.Unreadable("org1"), SessionGate.OrganizationRefused("Not a member", "org1"))) {
            gate = off
            stored = DocumentRead.Failed(IllegalStateException("no"), refused = true)
            assertEquals("$off", CompanyAccess.Closed, access())
            stored = DocumentRead.Failed(IllegalStateException("no signal"))
            assertEquals("$off", CompanyAccess.NotKnown, access())
        }
    }

    /** A copy kept on this phone may still say what the company has since taken away. */
    @Test fun thisPhonesOwnCopiesDoNotCount() = runTest {
        stored = DocumentRead.Found(mapOf("name" to "Acme"), fromCache = true)
        assertEquals(CompanyAccess.NotKnown, access())
        assertTrue("got $shown", shown is DocumentRead.Failed)
        stored = DocumentRead.Found(mapOf("name" to "Acme"), fromCache = false)
        access()
        assertEquals(stored, shown)
    }
}
