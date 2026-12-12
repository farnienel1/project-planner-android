package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.rulebook.parseAuthClaims

/**
 * The auth-claims marker (RULEBOOK 1.32.4 §16) against **web's real security rules** and the Auth emulator, with the
 * app's own classes and the real rulebook: [AuthClaimsMarker] listening through [FirestorePlannedListener], tokens from
 * [FirebaseIdTokenSource], the staleness decision from `authClaimsTokenIsStale` (iOS `AuthClaimsMarkerCoordinator`,
 * `watchAuthClaimsMarker`). The rig plays the Cloud Function: it sets the person's custom claims to the rulebook's
 * `authClaimsForPerson` with a new stamp and writes the marker `{ v }` (`WriterRulesRig.setClaims`,
 * `setAuthClaimsMarker`).
 *
 * Shown here: the person's own marker is readable (`users/{uid}/private/authClaims`, `allow get` for the person); a marker
 * equal to the token's stamp refreshes nothing; a newer one refreshes the token once, the new token carries the new
 * stamp (`parseAuthClaims`), and a read the old token was refused (`organizations/{org}/clients`, `canAccessOrganization`
 * from the claim) is then accepted; a listener that was failing is attached again at once ([AuthClaimsRefreshes]).
 *
 * Skipped (not failed) when the emulators are not running. To run it (owner, on the Mac, from the Android folder):
 *
 *     firebase emulators:start --only firestore,auth --project demo-pp-rules --config ../project-planner-web/firebase.json
 *
 * then, in a second Terminal window, `./gradlew :core:data:connectedDebugAndroidTest
 * -Pandroid.testInstrumentationRunnerArguments.class=us.projectplanner.android.data.AuthClaimsMarkerEmulatorTest`.
 */
@RunWith(AndroidJUnit4::class)
class AuthClaimsMarkerEmulatorTest {
    private val engine get() = TestEngine.engine

    private class Setup(val rig: WriterRulesRig, val me: WriterRulesRig.Person, val auth: FirebaseAuth, val clientPath: String)

    /**
     * An operative of the rig's organisation whose token's claims, stamped 1, name another company (so this one's
     * client is refused), with the marker at 1 (the token is current).
     */
    private suspend fun setUp(tag: String): Setup {
        assumeTrue(WriterRulesRig.SKIPPED, WriterRulesRig.emulatorsUp)
        val rig = WriterRulesRig(tag)
        rig.organisation()
        rig.seed("organizations/${rig.org}/clients", "c1", rigObj("name" to "Client one"))
        val me = rig.person("ollie", "operative")
        val auth = FirebaseAuth.getInstance(me.db.app)
        rig.setClaims(me, homeOrganizationId = "org-elsewhere-${rig.run}", stamp = 1)
        rig.setAuthClaimsMarker(me.uid, 1)
        auth.currentUser!!.getIdToken(true).await()
        return Setup(rig, me, auth, "organizations/${rig.org}/clients/c1")
    }

    private suspend fun stamp(auth: FirebaseAuth): Long? {
        val claims = FirestoreJson.of(auth.currentUser!!.getIdToken(false).await().claims) as JsonObject
        return engine.parseAuthClaims(claims)?.get("stamp")?.jsonPrimitive?.longOrNull
    }

    private suspend fun refused(s: Setup): Boolean = try {
        s.me.db.document(s.clientPath).get(Source.SERVER).await()
        false
    } catch (e: FirebaseFirestoreException) {
        e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED
    }

    @Test fun aNewerMarkerRefreshesTheTokenOnceAndTheRulesSeeTheNewClaims() = runBlocking<Unit> {
        val s = setUp("claims")
        assertEquals(1L, stamp(s.auth))
        assertTrue("the old claims give no access to this company", refused(s))

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val refreshes = AuthClaimsRefreshes()
            val seen = Channel<AuthClaimsRefresh>(Channel.UNLIMITED)
            scope.launch { refreshes.refreshes.collect { seen.send(it) } }
            val marker = AuthClaimsMarker(engine, FirestorePlannedListener(s.me.db), FirebaseIdTokenSource(s.auth), refreshes)
            marker.start(scope, MutableStateFlow(s.me.uid))

            // The marker equals the token's stamp: nothing to do.
            assertNull("an equal marker refreshes nothing", withTimeoutOrNull(4_000) { seen.receive() })

            // An admin gives access back: the function sets claims stamped 2, then writes the marker.
            s.rig.setClaims(s.me, homeOrganizationId = s.rig.org, stamp = 2)
            s.rig.setAuthClaimsMarker(s.me.uid, 2)
            val refresh = withTimeout(20_000) { seen.receive() }
            assertEquals(s.me.uid, refresh.uid)
            assertEquals(2L, (refresh.version as JsonPrimitive).longOrNull)
            assertEquals("the new token carries the marker's claims", 2L, stamp(s.auth))
            assertTrue("the rules accept the read with the new claims", !refused(s))

            // The server's copy of the same marker, or the marker written again unchanged, refreshes nothing more.
            s.rig.setAuthClaimsMarker(s.me.uid, 2)
            assertNull("one refresh per marker", withTimeoutOrNull(4_000) { seen.receive() })
        } finally {
            scope.cancel()
        }
    }

    /**
     * A listener refused under the old claims is waiting longer and longer to try again (2, 4, 8 … seconds). After the
     * refresh it is attached again at once (iOS re-attaches the listeners that dropped), so the client arrives well
     * before its next scheduled try.
     */
    @Test fun aFailingListenerIsAttachedAgainAsSoonAsTheTokenIsRefreshed() = runBlocking<Unit> {
        val s = setUp("reattach")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val refreshes = AuthClaimsRefreshes()
            val seen = Channel<AuthClaimsRefresh>(Channel.UNLIMITED)
            scope.launch { refreshes.refreshes.collect { seen.send(it) } }
            val rows = Channel<PlannedRows>(Channel.UNLIMITED)
            val clients = FirestorePlannedListener(s.me.db, reattachNow = refreshes.refreshes)
            scope.launch { clients.listenDocument(s.clientPath).collect { rows.send(it) } }

            // Three refusals: at about 0, 2 and 6 seconds. The next try is 8 seconds after the third.
            var failures = 0
            withTimeout(20_000) {
                while (failures < 3) if (rows.receive().failedSources > 0) failures++
            }
            val thirdRefusal = System.nanoTime()

            AuthClaimsMarker(engine, FirestorePlannedListener(s.me.db), FirebaseIdTokenSource(s.auth), refreshes)
                .start(scope, MutableStateFlow(s.me.uid))
            s.rig.setClaims(s.me, homeOrganizationId = s.rig.org, stamp = 2)
            s.rig.setAuthClaimsMarker(s.me.uid, 2)
            withTimeout(7_000) { seen.receive() }

            val listed = withTimeout(7_000) {
                var latest = rows.receive()
                while (latest.documents.isEmpty()) latest = rows.receive()
                latest
            }
            val afterRefusalMs = (System.nanoTime() - thirdRefusal) / 1_000_000
            assertEquals(listOf("c1"), listed.documents.map { it.id })
            assertEquals(0, listed.failedSources)
            assertTrue("listed ${afterRefusalMs} ms after the third refusal: before the 8 s retry, so by the re-attach", afterRefusalMs < 7_500)
        } finally {
            scope.cancel()
        }
    }
}
