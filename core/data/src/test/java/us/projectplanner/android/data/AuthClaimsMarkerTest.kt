package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.StoredDocument

/**
 * The auth-claims marker (RULEBOOK 1.32.4 §16), the twin of iOS `AuthClaimsRefreshTests`: a newer marker forces exactly
 * one token refresh and one "refreshed" signal; the same `v` again, an equal marker, no marker or no rulebook answer do
 * nothing; a failed refresh says nothing and is not retried; a refused marker read ends the listener quietly. The
 * listener follows the signed-in account: another account replaces it, sign-out stops it.
 *
 * The engine is canned with web's `authClaimsMarkerPath` and `authClaimsTokenIsStale` (lib/canonical/authClaims.ts) for
 * these cases; the real rulebook is checked on the emulator (core/rulebook `AuthClaimsRulesTest`).
 */
class AuthClaimsMarkerTest {
    /** Web `authClaimsTokenIsStale`: a finite number `v`, and the token's `pp.s` (0 when absent) is not it. */
    private fun stale(args: JsonArray): JsonElement {
        val v = (args[0] as? JsonPrimitive)?.takeUnless { it.isString || it.content == "true" || it.content == "false" }?.doubleOrNull
            ?: return JsonPrimitive(false)
        val pp = ((args[1] as? JsonObject)?.get("pp") as? JsonObject) ?: return JsonPrimitive(true)
        val s = (pp["s"] as? JsonPrimitive)?.doubleOrNull ?: 0.0
        return JsonPrimitive(s != v)
    }

    private val rules: Map<String, (JsonArray) -> JsonElement> = mapOf(
        "authClaimsMarkerPath" to { a -> JsonPrimitive("users/${(a[0] as JsonPrimitive).content.trim()}/private/authClaims") },
        "authClaimsTokenIsStale" to ::stale,
    )

    private fun claims(stamp: Long) = JsonObject(mapOf(
        "pp" to JsonObject(mapOf("v" to JsonPrimitive(1), "s" to JsonPrimitive(stamp), "o" to JsonObject(emptyMap()), "u" to JsonArray(emptyList()))),
        "email" to JsonPrimitive("test-person@example.com"),
    ))

    private class Counters {
        var reads = 0
        var refreshes = 0
        val reloads = mutableListOf<JsonElement>()
    }

    private fun coordinator(
        claims: JsonObject?,
        counters: Counters,
        engine: CannedEngine = CannedEngine(rules),
        refreshFails: Boolean = false,
    ) = AuthClaimsMarkerCoordinator(
        engine = engine,
        readClaims = { counters.reads++; claims },
        forceRefresh = { counters.refreshes++; if (refreshFails) error("offline") },
        didRefresh = { counters.reloads += it },
    )

    private fun v(n: Long) = JsonPrimitive(n)

    // MARK: - Marker snapshots (iOS AuthClaimsRefreshTests)

    @Test fun aNewerMarkerRefreshesExactlyOnce() = runTest {
        val counters = Counters()
        val sut = coordinator(claims(5), counters)
        assertTrue(sut.markerChanged(v(6)))
        // The same `v` again (cache then server snapshot) does not refresh twice.
        assertFalse(sut.markerChanged(v(6)))
        assertEquals(1, counters.refreshes)
        assertEquals(listOf<JsonElement>(v(6)), counters.reloads)
    }

    @Test fun anEqualMarkerDoesNotRefresh() = runTest {
        val counters = Counters()
        assertFalse(coordinator(claims(5), counters).markerChanged(v(5)))
        assertEquals(1, counters.reads)
        assertEquals(0, counters.refreshes)
        assertTrue(counters.reloads.isEmpty())
    }

    @Test fun noMarkerDoesNothingAndAsksNothing() = runTest {
        val counters = Counters()
        val engine = CannedEngine(rules)
        val sut = coordinator(claims(5), counters, engine)
        assertFalse(sut.markerChanged(null))
        assertFalse(sut.markerChanged(JsonNull))
        assertEquals(0, counters.reads)
        assertTrue(engine.calls.isEmpty())
    }

    @Test fun aMarkerThatIsNotANumberIsTheRulebooksCall() = runTest {
        val counters = Counters()
        val engine = CannedEngine(rules)
        val sut = coordinator(claims(5), counters, engine)
        assertFalse(sut.markerChanged(JsonPrimitive(true)))
        assertFalse(sut.markerChanged(JsonPrimitive("6")))
        assertEquals(listOf("authClaimsTokenIsStale", "authClaimsTokenIsStale"), engine.calls)
        assertEquals(0, counters.refreshes)
    }

    @Test fun unreadableTokenClaimsRefreshWhenTheRulebookSaysSo() = runTest {
        val counters = Counters()
        val engine = CannedEngine(rules)
        assertTrue(coordinator(null, counters, engine).markerChanged(v(3)))
        assertEquals(1, counters.refreshes)
        assertEquals(listOf("authClaimsTokenIsStale"), engine.calls)
    }

    @Test fun noRulebookAnswerLeavesTheTokenAlone() = runTest {
        val counters = Counters()
        val sut = coordinator(claims(5), counters, CannedEngine(emptyMap()))
        assertFalse(sut.markerChanged(v(6)))
        assertFalse(coordinator(null, counters, CannedEngine(emptyMap())).markerChanged(v(6)))
        assertEquals(0, counters.refreshes)
    }

    @Test fun aFailedRefreshDoesNotReloadAndIsNotRetriedForTheSameMarker() = runTest {
        val counters = Counters()
        val sut = coordinator(claims(5), counters, refreshFails = true)
        assertFalse(sut.markerChanged(v(6)))
        assertFalse(sut.markerChanged(v(6)))
        assertEquals(1, counters.refreshes)
        assertTrue(counters.reloads.isEmpty())
    }

    @Test fun aMarkerThatStaysNewerNeverLoops() = runTest {
        // The token never catches up (the server gave older claims): one refresh per marker value, never more.
        val counters = Counters()
        val sut = coordinator(claims(5), counters)
        repeat(5) { sut.markerChanged(v(6)) }
        assertEquals(1, counters.refreshes)
        // A later marker is a new change and refreshes once more.
        assertTrue(sut.markerChanged(v(7)))
        assertEquals(2, counters.refreshes)
    }

    // MARK: - The listener (iOS watchAuthClaimsMarker)

    private class FakeListener : PlannedListener {
        val opened = mutableListOf<String>()
        val closed = mutableListOf<String>()
        private val feeds = HashMap<String, MutableSharedFlow<PlannedRows>>()

        fun feed(path: String) = feeds.getOrPut(path) { MutableSharedFlow(extraBufferCapacity = 16) }

        override fun listenDocument(path: String): Flow<PlannedRows> =
            feed(path).onStart { opened += path }.onCompletion { closed += path }

        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> = emptyFlow()
        override fun listenUsers(organizationId: String): Flow<PlannedRows> = emptyFlow()
        override fun listenOrganization(organizationId: String): Flow<PlannedRows> = emptyFlow()
    }

    private class FakeTokens(var stamp: Long) : IdTokenSource {
        val refreshed = mutableListOf<String>()
        var fail = false
        override suspend fun claims(uid: String): JsonObject = JsonObject(mapOf(
            "pp" to JsonObject(mapOf("v" to JsonPrimitive(1), "s" to JsonPrimitive(stamp), "o" to JsonObject(emptyMap()), "u" to JsonArray(emptyList()))),
        ))
        override suspend fun forceRefresh(uid: String) {
            if (fail) error("offline")
            refreshed += uid
        }
    }

    private fun marker(v: Long?) = PlannedRows(
        documents = if (v == null) emptyList() else listOf(StoredDocument("authClaims", JsonObject(mapOf("v" to JsonPrimitive(v))))),
        fromCache = false,
        failedSources = 0,
    )

    private val failedRead = PlannedRows(emptyList(), fromCache = true, failedSources = 1)

    private val u1 = "users/u1/private/authClaims"
    private val u2 = "users/u2/private/authClaims"

    @Test fun itFollowsTheSignedInAccountAndStopsOnSignOut() = runTest(UnconfinedTestDispatcher()) {
        val listener = FakeListener()
        val tokens = FakeTokens(stamp = 5)
        val refreshes = AuthClaimsRefreshes()
        val seen = mutableListOf<AuthClaimsRefresh>()
        backgroundScope.launchCollect(refreshes, seen)
        val uid = MutableStateFlow<String?>(null)
        AuthClaimsMarker(CannedEngine(rules), listener, tokens, refreshes).start(backgroundScope, uid)
        assertTrue("signed out: no listener", listener.opened.isEmpty())

        uid.value = "u1"
        assertEquals(listOf(u1), listener.opened)
        listener.feed(u1).emit(marker(null)) // no marker yet (cache)
        listener.feed(u1).emit(marker(5)) // the token's own claims
        assertTrue(tokens.refreshed.isEmpty())
        listener.feed(u1).emit(marker(6)) // an admin changed the role
        assertEquals(listOf("u1"), tokens.refreshed)
        assertEquals(listOf(AuthClaimsRefresh("u1", JsonPrimitive(6L))), seen)
        listener.feed(u1).emit(marker(6)) // the server's copy of the same marker
        assertEquals(1, tokens.refreshed.size)

        // Another account: the old listener goes first, then the new one.
        uid.value = "u2"
        assertEquals(listOf(u1), listener.closed)
        assertEquals(listOf(u1, u2), listener.opened)

        // Sign-out stops it.
        uid.value = null
        assertEquals(listOf(u1, u2), listener.closed)
        listener.feed(u2).emit(marker(9))
        assertEquals(1, tokens.refreshed.size)
    }

    @Test fun theSameAccountAgainKeepsOneListener() = runTest(UnconfinedTestDispatcher()) {
        // An organisation switch, or the auth listener firing again for the same person, keeps the listener.
        val listener = FakeListener()
        val uid = MutableSharedFlow<String?>(extraBufferCapacity = 4)
        AuthClaimsMarker(CannedEngine(rules), listener, FakeTokens(5), AuthClaimsRefreshes()).start(backgroundScope, uid)
        uid.emit("u1")
        uid.emit("u1")
        assertEquals(listOf(u1), listener.opened)
        assertTrue(listener.closed.isEmpty())
    }

    @Test fun aRefusedMarkerReadIsIgnoredAndTheListenerDropped() = runTest(UnconfinedTestDispatcher()) {
        val listener = FakeListener()
        val tokens = FakeTokens(stamp = 5)
        val refreshes = AuthClaimsRefreshes()
        val seen = mutableListOf<AuthClaimsRefresh>()
        backgroundScope.launchCollect(refreshes, seen)
        AuthClaimsMarker(CannedEngine(rules), listener, tokens, refreshes).start(backgroundScope, MutableStateFlow("u1"))
        listener.feed(u1).emit(failedRead)
        assertEquals(listOf(u1), listener.closed)
        // Nothing reaches the app after the refusal: no refresh, no signal (and nothing signs out: there is no such path).
        listener.feed(u1).emit(marker(6))
        assertTrue(tokens.refreshed.isEmpty())
        assertTrue(seen.isEmpty())
    }

    @Test fun aFailedRefreshSendsNoSignal() = runTest(UnconfinedTestDispatcher()) {
        val listener = FakeListener()
        val tokens = FakeTokens(stamp = 5).apply { fail = true }
        val refreshes = AuthClaimsRefreshes()
        val seen = mutableListOf<AuthClaimsRefresh>()
        backgroundScope.launchCollect(refreshes, seen)
        AuthClaimsMarker(CannedEngine(rules), listener, tokens, refreshes).start(backgroundScope, MutableStateFlow("u1"))
        listener.feed(u1).emit(marker(6))
        assertTrue(seen.isEmpty())
        assertTrue(listener.closed.isEmpty())
    }

    @Test fun noRulebookPathFollowsNothing() = runTest(UnconfinedTestDispatcher()) {
        val listener = FakeListener()
        AuthClaimsMarker(CannedEngine(emptyMap()), listener, FakeTokens(5), AuthClaimsRefreshes())
            .start(backgroundScope, MutableStateFlow("u1"))
        assertTrue(listener.opened.isEmpty())
    }

    @Test fun theMarkerPathIsTheRulebooks() = runTest(UnconfinedTestDispatcher()) {
        val listener = FakeListener()
        val engine = CannedEngine(rules)
        AuthClaimsMarker(engine, listener, FakeTokens(5), AuthClaimsRefreshes()).start(backgroundScope, MutableStateFlow("u1"))
        assertEquals("authClaimsMarkerPath", engine.calls.first())
        assertEquals(listOf(u1), listener.opened)
    }
}

/** Collects every refresh signal into [into], from now on (the test's dispatcher is unconfined). */
private fun CoroutineScope.launchCollect(refreshes: AuthClaimsRefreshes, into: MutableList<AuthClaimsRefresh>) =
    launch { refreshes.refreshes.collect { into += it } }
