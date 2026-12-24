package us.projectplanner.android.ui.settings

import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A photo that fails to load is tried again as iOS `ProfilePhotoAvatar` does; before, only a page opened again tried. */
@OptIn(ExperimentalCoroutinesApi::class)
class RemotePhotoRetryTest {
    @Test
    fun aFailedPhotoIsTriedAgainAfter5Then30Then120Seconds() = runTest {
        val tries = mutableListOf<Long>()
        val photo = loadPhotoWithRetries(appInFront = { awaitCancellation() }) {
            tries += currentTime
            if (tries.size < 4) null else "photo"
        }
        assertEquals("photo", photo)
        assertEquals(listOf(0L, 5_000L, 35_000L, 155_000L), tries)
    }

    @Test
    fun afterTheLastWaitOnlyComingBackToTheAppTriesAgain() = runTest {
        val state = MutableStateFlow(Lifecycle.State.RESUMED)
        var tries = 0
        val job = backgroundScope.launch { loadPhotoWithRetries<String>({ state.awaitBackInFront() }) { tries += 1; null } }
        runCurrent()
        advanceTimeBy(24 * 60 * 60_000L)
        assertEquals(4, tries)
        state.value = Lifecycle.State.STARTED
        runCurrent()
        assertEquals(4, tries)
        state.value = Lifecycle.State.RESUMED
        runCurrent()
        assertEquals(5, tries)
        job.cancel()
    }

    @Test
    fun comingBackToTheAppDoesNotWaitForTheTimer() = runTest {
        val state = MutableStateFlow(Lifecycle.State.RESUMED)
        var tries = 0
        backgroundScope.launch { loadPhotoWithRetries<String>({ state.awaitBackInFront() }) { tries += 1; if (tries == 1) null else "photo" } }
        runCurrent()
        assertEquals(1, tries)
        state.value = Lifecycle.State.STARTED
        runCurrent()
        state.value = Lifecycle.State.RESUMED
        runCurrent()
        assertEquals(2, tries)
        assertEquals(0L, currentTime)
    }

    @Test
    fun onlyTheLatestPhotosAreHeld() {
        val recent = RecentPhotos<String>(max = 2)
        recent["a"] = "A"
        recent["b"] = "B"
        assertEquals("A", recent["a"])
        recent["c"] = "C"
        assertNull(recent["b"])
        assertTrue(recent["a"] == "A" && recent["c"] == "C")
        assertFalse(recent["c"] == null)
    }
}
