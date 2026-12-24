package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.gms.tasks.Tasks
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit

/**
 * The real Firestore SDK clearing its on-phone cache at the start after a sign-out (owner's request of 23 Dec 2026):
 * a document kept in the cache is gone once [CacheClearAtStart] ran on a Firestore not yet used. Offline only
 * (the network is turned off), so no emulator is needed.
 */
@RunWith(AndroidJUnit4::class)
class FirestoreCacheClearAtStartTest {
    private class MemoryMarker(var mark: String?) : CacheClearMarker {
        override fun requested() = mark
        override fun request(uid: String) { mark = uid }
        override fun done() { mark = null }
        override fun keptFor(): Set<String> = emptySet()
        override fun keepFor(uids: Set<String>) {}
    }

    /** At a start with nobody signed in. */
    private fun runAtStart(marker: CacheClearMarker, db: FirebaseFirestore) = CacheClearAtStart.runIfRequested(
        marker,
        signedInUid = { null },
        signOut = {},
        clearFiles = {},
        clearFirestore = CacheClearAtStart.firestoreClear { db },
    )

    private val app: FirebaseApp = FirebaseApp.initializeApp(
        InstrumentationRegistry.getInstrumentation().targetContext,
        FirebaseOptions.Builder().setProjectId("demo-cache-clear").setApplicationId("1:1:android:1").setApiKey("demo-api-key")
            .build(),
        "cache-clear-${UUID.randomUUID()}",
    )

    /** A document written offline, then this Firestore closed, as at the end of a process. */
    private fun cacheADocumentAndClose() {
        val db = FirebaseFirestore.getInstance(app)
        Tasks.await(db.disableNetwork(), WAIT, TimeUnit.SECONDS)
        db.document(PATH).set(mapOf("name" to "Previous person"))
        assertEquals("Previous person", Tasks.await(db.document(PATH).get(Source.CACHE), WAIT, TimeUnit.SECONDS).getString("name"))
        Tasks.await(db.terminate(), WAIT, TimeUnit.SECONDS)
    }

    /** The cached copy at the next start, or null when the cache has none. */
    private fun cachedName(db: FirebaseFirestore): String? {
        Tasks.await(db.disableNetwork(), WAIT, TimeUnit.SECONDS)
        return try {
            Tasks.await(db.document(PATH).get(Source.CACHE), WAIT, TimeUnit.SECONDS).getString("name")
        } catch (e: ExecutionException) {
            null // Firestore: "Failed to get document from cache"
        }
    }

    @After fun close() {
        Tasks.await(FirebaseFirestore.getInstance(app).terminate(), WAIT, TimeUnit.SECONDS)
    }

    @Test fun aSignOutsMarkClearsTheCacheAtTheNextStart() {
        cacheADocumentAndClose()
        val marker = MemoryMarker("u1")
        val next = FirebaseFirestore.getInstance(app)
        assertTrue(runAtStart(marker, next))
        assertEquals("the mark is done", null, marker.mark)
        assertEquals(null, cachedName(next))
    }

    @Test fun noMarkKeepsTheCache() {
        cacheADocumentAndClose()
        val next = FirebaseFirestore.getInstance(app)
        assertFalse(runAtStart(MemoryMarker(null), next))
        assertEquals("Previous person", cachedName(next))
    }

    @Test fun aFirestoreAlreadyRunningIsNotClearedAndTheMarkStays() {
        val db = FirebaseFirestore.getInstance(app)
        Tasks.await(db.disableNetwork(), WAIT, TimeUnit.SECONDS)
        db.document(PATH).set(mapOf("name" to "Previous person"))
        val marker = MemoryMarker("u1")
        if (runAtStart(marker, db)) fail("Firestore refuses to clear while it is running")
        assertEquals("tried again at the next start, for nobody signed in", CacheClearMarker.SIGNED_OUT, marker.mark)
        assertEquals("Previous person", cachedName(db))
    }

    private companion object {
        const val PATH = "cacheClearTest/doc"
        const val WAIT = 10L
    }
}
