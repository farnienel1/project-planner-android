package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Following the open session's documents against **web's real security rules**, with the app's own classes and the real
 * rulebook: [SessionAccessWatch] through [FirestorePlannedListener], the gates from [SessionRepository]. Known issue #93.
 *
 * Shown here: the rules let a person listen to their own `users/{uid}`, their company and their own membership of it; the
 * server agreeing with the open session, and a heartbeat, change nothing; a demotion, a promotion, a deactivation and a
 * lapsed company each arrive without the session being opened again; a visitor is stopped by their membership alone.
 *
 * Skipped (not failed) when the emulators are not running. To run it (owner, on the Mac, from the Android folder):
 *
 *     firebase emulators:start --only firestore,auth --project demo-pp-rules --config ../project-planner-web/firebase.json
 *
 * then, in a second Terminal window, `./gradlew :core:data:connectedDebugAndroidTest
 * -Pandroid.testInstrumentationRunnerArguments.class=us.projectplanner.android.data.SessionAccessWatchEmulatorTest`.
 */
@RunWith(AndroidJUnit4::class)
class SessionAccessWatchEmulatorTest {
    private val engine get() = TestEngine.engine

    private suspend fun rig(tag: String): WriterRulesRig {
        assumeTrue(WriterRulesRig.SKIPPED, WriterRulesRig.emulatorsUp)
        return WriterRulesRig(tag)
    }

    /** [who]'s gates from the moment the session opens in [organizationId] (their home company when null). */
    private suspend fun follow(scope: CoroutineScope, who: WriterRulesRig.Person, organizationId: String? = null): Channel<SessionGate> {
        val store = SessionStore(InstrumentationRegistry.getInstrumentation().targetContext)
        store.forgetOrganization()
        store.setOwner(who.uid)
        val reader = FirestoreDocumentReader(who.db)
        val sessions = SessionRepository(engine, reader, store, legalPackVersion = "1.1")
        val watch = SessionAccessWatch(engine, FirestorePlannedListener(who.db), reader, sessions::reopen)
        val user = SignedInUser(who.uid, who.email, emailVerified = true)
        val gates = Channel<SessionGate>(Channel.UNLIMITED)
        scope.launch { watch.gates(user) { sessions.open(user, organizationId) }.collect { gates.send(it) } }
        return gates
    }

    private suspend fun Channel<SessionGate>.next(): SessionGate = withTimeout(30_000) { receive() }

    private suspend fun Channel<SessionGate>.nothing(why: String) = assertNull(why, withTimeoutOrNull(4_000) { receive() })

    private fun level(gate: SessionGate) = (gate as SessionGate.Open).session.permissionLevel

    /** [document] with the customer terms accepted, so the session opens. */
    private fun JsonObject.with(vararg changes: Pair<String, Any?>): Map<String, JsonElement> =
        this + rigObj("policyAccepted" to true, "legalPackVersion" to "1.1") + rigObj(*changes)

    private fun following(block: suspend (CoroutineScope) -> Unit) = runBlocking<Unit> {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            block(scope)
        } finally {
            scope.cancel()
        }
    }

    @Test fun aPersonsAccessFollowsTheirAccount() = following { scope ->
        val rig = rig("access")
        rig.organisation()
        val me = rig.person("mia", "manager")
        fun account(vararg changes: Pair<String, Any?>) = rig.seed("users", me.uid, JsonObject(me.document.with(*changes)))
        account()
        val gates = follow(scope, me)
        assertEquals("manager", level(gates.next()))
        gates.nothing("the server agrees with the open session")
        account("lastSeenAt" to rigObj("__seconds" to 1_796_000_000L))
        gates.nothing("a heartbeat decides nothing")

        account("role" to "operative")
        assertEquals("operative", level(gates.next()))
        account("role" to "manager")
        assertEquals("manager", level(gates.next()))
        account("isActive" to false)
        assertEquals(SessionGate.Deactivated(rig.org), gates.next())
        account()
        assertEquals("manager", level(gates.next()))
        gates.nothing("each change arrives once")
    }

    @Test fun aLapsedCompanyStopsThePersonAndOpensAgain() = following { scope ->
        val rig = rig("lapse")
        rig.organisation()
        val me = rig.person("mia", "manager")
        rig.seed("users", me.uid, JsonObject(me.document.with()))
        val gates = follow(scope, me)
        assertEquals("manager", level(gates.next()))
        val company = rigObj("name" to rig.orgName, "country" to "GB")
        rig.seed("organizations", rig.org, JsonObject(company + rigObj("billing" to rigObj("status" to "canceled"))))
        assertEquals(rig.org, (gates.next() as SessionGate.SubscriptionLapsed).organizationId)
        rig.seed("organizations", rig.org, company)
        assertEquals("manager", level(gates.next()))
    }

    /** In a company that is not the home one, only the membership is written. */
    @Test fun aVisitorIsStoppedByTheirMembershipAlone() = following { scope ->
        val rig = rig("visitor")
        rig.organisation()
        val me = rig.person("vera", "admin")
        rig.seed("users", me.uid, JsonObject(me.document.with()))
        val other = "org-visited-${rig.run}"
        rig.seed("organizations", other, rigObj("name" to "Visited Co", "country" to "GB", "members" to rigObj(me.uid to "manager")))
        val membership = "users/${me.uid}/orgMemberships"
        rig.seed(membership, other, rigObj("role" to "manager", "status" to "active", "accountActive" to true))
        val gates = follow(scope, me, organizationId = other)
        val opened = gates.next()
        assertEquals("manager", level(opened))
        assertEquals(other, (opened as SessionGate.Open).session.organizationId)
        gates.nothing("the server agrees with the open session")
        rig.seed(membership, other, rigObj("role" to "manager", "status" to "active", "accountActive" to false))
        assertEquals(SessionGate.Deactivated(other), gates.next())
    }

    /** Taken off a company, the rules refuse its document, so the last copy still lists the person: they go to their own. */
    @Test fun aPersonTakenOffTheOpenCompanyGoesToTheirOwn() = following { scope ->
        val rig = rig("removed")
        rig.organisation()
        val me = rig.person("vera", "admin")
        rig.seed("users", me.uid, JsonObject(me.document.with()))
        val other = "org-visited-${rig.run}"
        rig.seed("organizations", other, rigObj("name" to "Visited Co", "country" to "GB", "members" to rigObj(me.uid to "manager", "someone" to "admin")))
        val membership = "users/${me.uid}/orgMemberships"
        rig.seed(membership, other, rigObj("role" to "manager", "status" to "active", "accountActive" to true))
        val gates = follow(scope, me, organizationId = other)
        assertEquals(other, (gates.next() as SessionGate.Open).session.organizationId)
        gates.nothing("the server agrees with the open session")
        rig.seed("organizations", other, rigObj("name" to "Visited Co", "country" to "GB", "members" to rigObj("someone" to "admin")))
        rig.remove(membership, other)
        val home = (gates.next() as SessionGate.Open).session
        assertEquals(rig.org to "admin", home.organizationId to home.permissionLevel)
    }
}
