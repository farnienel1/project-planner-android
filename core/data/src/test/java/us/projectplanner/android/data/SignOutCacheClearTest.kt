package us.projectplanner.android.data

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The sign-out's clear of this phone's saved copies (owner's request of 23 Dec 2026), with a marker in memory. */
class SignOutCacheClearTest {
    private class MemoryMarker(
        var mark: String? = null,
        val events: MutableList<String> = mutableListOf(),
        var kept: Set<String> = emptySet(),
    ) : CacheClearMarker {
        override fun requested() = mark
        override fun request(uid: String) { mark = uid; events += "mark $uid" }
        override fun done() { mark = null; events += "drop" }
        override fun keptFor() = kept
        override fun keepFor(uids: Set<String>) { kept = uids }
    }

    @Test fun theOrderIsMarkThenSignOutThenRestart() = runTest {
        val marker = MemoryMarker()
        val clear = SignOutCacheClear(marker) { true }
        clear.signOut("u1") { marker.events += "sign out" }
        clear.restartIfMarked { marker.events += "restart" }
        assertEquals(listOf("mark u1", "sign out", "restart"), marker.events)
    }

    @Test fun aWriteStillWaitingKeepsTheCacheRemovesAnOldMarkAndDoesNotRestart() = runTest {
        val marker = MemoryMarker(mark = CacheClearMarker.SIGNED_OUT)
        val clear = SignOutCacheClear(marker) { false }
        clear.signOut("u1") { marker.events += "sign out" }
        clear.restartIfMarked { marker.events += "restart" }
        assertEquals(listOf("drop", "sign out"), marker.events)
        assertNull(marker.mark)
        assertEquals(setOf("u1"), marker.kept)
    }

    @Test fun noAnswerKeepsTheCache() = runTest {
        val marker = MemoryMarker()
        SignOutCacheClear(marker) { throw IllegalStateException("terminated") }.signOut("u1") {}
        assertNull(marker.mark)
    }

    /** Whenever a mark holds a uid, the sign-out step restarts, so the mark never acts on that person later. */
    @Test fun restartsWheneverTheMarkHoldsAUid() {
        var restarts = 0
        SignOutCacheClear(MemoryMarker()) { true }.restartIfMarked { restarts++ }
        SignOutCacheClear(MemoryMarker(mark = CacheClearMarker.SIGNED_OUT)) { true }.restartIfMarked { restarts++ }
        assertEquals("no mark, or one a start already handled", 0, restarts)
        SignOutCacheClear(MemoryMarker(mark = "u2")) { true }.restartIfMarked { restarts++ }
        assertEquals(1, restarts)
    }

    /** Ann's change is still waiting when she signs out; Ben signs in and out cleanly: Ann's change is in the same file. */
    @Test fun anotherAccountsUnsentChangeMeansNoMark() = runTest {
        val marker = MemoryMarker()
        SignOutCacheClear(marker) { false }.signOut("ann") {}
        SignOutCacheClear(marker) { true }.signOut("ben") {}
        assertNull("Ben's sign-out does not mark: clearing would delete Ann's change", marker.mark)
        assertEquals(setOf("ann"), marker.kept)
        // Ann signs in again, her change goes, and she signs out cleanly: she comes off the list and the cache is marked.
        SignOutCacheClear(marker) { true }.signOut("ann") {}
        assertEquals("ann", marker.mark)
        assertEquals(emptySet<String>(), marker.kept)
    }

    /** A sign-out Firebase started itself keeps the cache for that account; ours does not add it. */
    @Test fun aSignOutFirebaseStartedKeepsTheCacheForThatAccount() = runTest {
        val marker = MemoryMarker()
        val clear = SignOutCacheClear(marker) { true }
        clear.signedOut("ann")
        assertEquals(setOf("ann"), marker.kept)
        clear.signOut("ben") {}
        clear.signedOut("ben")
        assertEquals(setOf("ann"), marker.kept)
        assertNull(marker.mark)
    }

    @Test fun anotherAccountSigningInDropsTheMark() {
        val other = MemoryMarker(mark = "u1")
        SignOutCacheClear(other) { true }.signedIn("u2")
        assertNull(other.mark)
        val same = MemoryMarker(mark = "u1")
        SignOutCacheClear(same) { true }.signedIn("u1")
        assertEquals("u1", same.mark)
    }

    // At the next start.

    private class Start(val marker: MemoryMarker, var signedIn: String?, val firestoreOk: Boolean = true) {
        val events = marker.events
        fun run() = CacheClearAtStart.runIfRequested(
            marker,
            signedInUid = { signedIn },
            signOut = { events += "sign out"; signedIn = null },
            clearFiles = { events += "files" },
            clearFirestore = { done -> events += "firestore"; done(firestoreOk) },
            limitMillis = 100,
        )
    }

    @Test fun theSamePersonStillSignedInIsSignedOutThenCleared() {
        val start = Start(MemoryMarker(mark = "u1"), signedIn = "u1")
        assertTrue(start.run())
        assertEquals(listOf("sign out", "mark ", "files", "firestore", "drop"), start.events)
        assertNull(start.signedIn)
    }

    @Test fun nobodySignedInIsCleared() {
        val start = Start(MemoryMarker(mark = "u1"), signedIn = null)
        assertTrue(start.run())
        assertEquals(listOf("mark ", "files", "firestore", "drop"), start.events)
    }

    @Test fun anotherAccountSignedInIsNotClearedAndTheMarkGoes() {
        val start = Start(MemoryMarker(mark = "u1"), signedIn = "u2")
        assertFalse(start.run())
        assertEquals(listOf("drop"), start.events)
        assertEquals("u2", start.signedIn)
    }

    @Test fun aStartThatCannotTellWhoIsSignedInNeverRestartsAgain() {
        val marker = MemoryMarker(mark = "u1")
        assertFalse(
            CacheClearAtStart.runIfRequested(marker, { error("no auth") }, {}, {}, { it(true) }, limitMillis = 100),
        )
        assertEquals(CacheClearMarker.SIGNED_OUT, marker.mark)
    }

    @Test fun noMarkDoesNothing() {
        val start = Start(MemoryMarker(), signedIn = "u1")
        assertFalse(start.run())
        assertTrue(start.events.isEmpty())
    }

    @Test fun aFailedClearIsTriedAgainOnlyWhileNobodyIsSignedIn() {
        val marker = MemoryMarker(mark = "u1")
        assertFalse(Start(marker, signedIn = "u1", firestoreOk = false).run())
        assertEquals(CacheClearMarker.SIGNED_OUT, marker.mark)
        // The same person signs back in before a later start: the mark is not theirs to act on any more.
        assertFalse(Start(marker, signedIn = "u1").run())
        assertNull(marker.mark)
    }
}
