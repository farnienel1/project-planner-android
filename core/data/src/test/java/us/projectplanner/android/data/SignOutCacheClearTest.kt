package us.projectplanner.android.data

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The sign-out's clear of this phone's saved copies (owner's request of 23 Dec 2026), with a marker in memory. */
class SignOutCacheClearTest {
    private class MemoryMarker(var mark: String? = null, val events: MutableList<String> = mutableListOf()) : CacheClearMarker {
        override fun requested() = mark
        override fun request(uid: String) { mark = uid; events += "mark $uid" }
        override fun done() { mark = null; events += "drop" }
    }

    @Test fun theOrderIsMarkThenSignOutThenRestart() = runTest {
        val marker = MemoryMarker()
        val clear = SignOutCacheClear(marker) { true }
        clear.signOut("u1") { marker.events += "sign out" }
        clear.restartIfMarked("u1") { marker.events += "restart" }
        assertEquals(listOf("mark u1", "sign out", "restart"), marker.events)
    }

    @Test fun aWriteStillWaitingKeepsTheCacheRemovesAnOldMarkAndDoesNotRestart() = runTest {
        val marker = MemoryMarker(mark = CacheClearMarker.SIGNED_OUT)
        val clear = SignOutCacheClear(marker) { false }
        clear.signOut("u1") { marker.events += "sign out" }
        clear.restartIfMarked("u1") { marker.events += "restart" }
        assertEquals(listOf("drop", "sign out"), marker.events)
        assertNull(marker.mark)
    }

    @Test fun noAnswerKeepsTheCache() = runTest {
        val marker = MemoryMarker()
        SignOutCacheClear(marker) { throw IllegalStateException("terminated") }.signOut("u1") {}
        assertNull(marker.mark)
    }

    @Test fun restartsOnlyForTheSignOutThatMarked() {
        var restarts = 0
        SignOutCacheClear(MemoryMarker()) { true }.restartIfMarked("u1") { restarts++ }
        SignOutCacheClear(MemoryMarker(mark = "u2")) { true }.restartIfMarked("u1") { restarts++ }
        SignOutCacheClear(MemoryMarker(mark = CacheClearMarker.SIGNED_OUT)) { true }.restartIfMarked("u1") { restarts++ }
        assertEquals(0, restarts)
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
