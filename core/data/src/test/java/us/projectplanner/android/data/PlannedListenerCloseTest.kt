package us.projectplanner.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Known issue #130: after [FirestorePlannedListener] closes (removes its registrations, then shuts its worker down),
 * Firestore can still hand the removed listener an event through the executor it was given. A rejection there made
 * Firestore panic ("Internal error in Cloud Firestore") and crashed the app (CI job 150825938093).
 */
class PlannedListenerCloseTest {
    private fun closedWorker() =
        Executors.newSingleThreadScheduledExecutor().apply {
            shutdownNow()
            assertTrue(awaitTermination(5, TimeUnit.SECONDS))
        }

    @Test
    fun theBareWorkerRejectsAnEventAfterTheClose() {
        // The crash path as it was: Firestore's `executor.execute(...)` on the shut-down worker throws.
        var rejected = false
        try {
            closedWorker().execute { }
        } catch (_: RejectedExecutionException) {
            rejected = true
        }
        assertTrue(rejected)
    }

    @Test
    fun anEventAfterTheCloseIsDroppedNotThrownNorDelivered() {
        val delivered = AtomicInteger(0)
        val events = FirestorePlannedListener.dropAfterShutdown(closedWorker())
        // As Firestore's AsyncEventListener.onEvent does for a removed (muted) listener.
        events.execute { delivered.incrementAndGet() }
        events.execute { delivered.incrementAndGet() }
        assertEquals(0, delivered.get())
    }

    @Test
    fun beforeTheCloseEventsRunOnTheWorkerAsBefore() {
        val worker = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "planned-listener") }
        try {
            val ran = CountDownLatch(1)
            var thread: String? = null
            FirestorePlannedListener.dropAfterShutdown(worker).execute {
                thread = Thread.currentThread().name
                ran.countDown()
            }
            assertTrue(ran.await(5, TimeUnit.SECONDS))
            assertEquals("planned-listener", thread)
        } finally {
            worker.shutdownNow()
        }
    }
}
