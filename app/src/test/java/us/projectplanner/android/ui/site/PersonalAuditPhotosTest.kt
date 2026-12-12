package us.projectplanner.android.ui.site

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import us.projectplanner.android.data.FetchOutcome
import java.io.File

/**
 * The photos on a personal site audit's page (known issue #78 (8); iOS `PersonalSiteAuditDetailView.loadPhotos`): each
 * fetched once, a few at a time, its file deleted once decoded, only a few decoded photos held, and every failure
 * explicit ("This photo could not be read.", or "Couldn't load the rules" with Try again). The fetch is a fake: which
 * reference may be fetched is the rulebook's (`openableStoredFileRefs`, tested with the data).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PersonalAuditPhotosTest {
    @get:Rule val temp = TemporaryFolder()

    private fun fetched(name: String): FetchOutcome.Fetched {
        val file = temp.newFile(name).apply { writeText(name) }
        return FetchOutcome.Fetched(file, name, "image/jpeg")
    }

    @Test
    fun aPhotoIsFetchedOnceDecodedAndItsFileDeleted() = runTest {
        val asked = mutableListOf<String>()
        val files = mutableListOf<File>()
        val photos = PersonalAuditPhotos(this, fetch = { ref -> asked += ref; fetched("$ref.jpg").also { files += it.file } }, decode = { it.readText() })
        photos.request("p1")
        photos.request("p1")
        advanceUntilIdle()
        photos.request("p1")
        advanceUntilIdle()
        assertEquals(listOf("p1"), asked)
        assertEquals(AuditPhoto.Shown("p1.jpg"), photos.photos.value["p1"])
        assertFalse(files.single().exists())
    }

    @Test
    fun onlyAFewAreFetchedAtOnce() = runTest {
        val gates = (1..5).associate { "p$it" to CompletableDeferred<Unit>() }
        var running = 0
        var most = 0
        val photos = PersonalAuditPhotos(this, fetch = { ref ->
            running++
            most = maxOf(most, running)
            gates.getValue(ref).await()
            running--
            fetched("$ref.jpg")
        }, decode = { it.name }, atOnce = 2)
        gates.keys.forEach(photos::request)
        advanceUntilIdle()
        assertEquals(2, running)
        gates.values.forEach { it.complete(Unit) }
        advanceUntilIdle()
        assertEquals(2, most)
        assertEquals(5, photos.photos.value.values.count { it is AuditPhoto.Shown })
    }

    @Test
    fun onlyAFewDecodedPhotosAreHeldTheOldestLetGo() = runTest {
        val asked = mutableListOf<String>()
        val photos = PersonalAuditPhotos(this, fetch = { ref -> asked += ref; fetched("$ref.jpg") }, decode = { it.name }, keep = 2)
        listOf("p1", "p2", "p3").forEach { photos.request(it); advanceUntilIdle() }
        assertNull(photos.photos.value["p1"])
        assertEquals(listOf("p2", "p3"), photos.photos.value.keys.toList())
        // Its row comes back on screen: fetched again.
        photos.request("p1")
        advanceUntilIdle()
        assertEquals(listOf("p1", "p2", "p3", "p1"), asked)
        assertEquals(listOf("p3", "p1"), photos.photos.value.keys.toList())
    }

    @Test
    fun everyFetchFailureSaysThePhotoCouldNotBeRead() = runTest {
        val answers = mapOf(
            "status" to FetchOutcome.HttpStatus(403),
            "offline" to FetchOutcome.Unreachable,
            "refused" to FetchOutcome.CannotOpen,
        )
        val photos = PersonalAuditPhotos(this, fetch = { answers.getValue(it) }, decode = { "never" })
        answers.keys.forEach(photos::request)
        advanceUntilIdle()
        answers.keys.forEach { assertEquals(it, AuditPhoto.Failed, photos.photos.value[it]) }
    }

    @Test
    fun aFileThatCannotBeDecodedFailsAndIsDeleted() = runTest {
        val file = fetched("broken.jpg")
        val photos = PersonalAuditPhotos<String>(this, fetch = { file }, decode = { null })
        photos.request("p1")
        advanceUntilIdle()
        assertEquals(AuditPhoto.Failed, photos.photos.value["p1"])
        assertFalse(file.file.exists())
    }

    @Test
    fun aThrownFetchFails() = runTest {
        val photos = PersonalAuditPhotos<String>(this, fetch = { error("boom") }, decode = { "never" })
        photos.request("p1")
        advanceUntilIdle()
        assertEquals(AuditPhoto.Failed, photos.photos.value["p1"])
    }

    @Test
    fun noRulebookAnswerOffersTryAgain() = runTest {
        var answer: FetchOutcome = FetchOutcome.RulesUnavailable
        val asked = mutableListOf<String>()
        val photos = PersonalAuditPhotos(this, fetch = { asked += it; answer }, decode = { it.name })
        photos.request("p1")
        advanceUntilIdle()
        assertEquals(AuditPhoto.RulesUnavailable, photos.photos.value["p1"])
        // Asked again by its row: not fetched again until Try again.
        photos.request("p1")
        advanceUntilIdle()
        assertEquals(listOf("p1"), asked)
        answer = fetched("p1.jpg")
        photos.retry("p1")
        advanceUntilIdle()
        assertEquals(AuditPhoto.Shown("p1.jpg"), photos.photos.value["p1"])
        // Try again does nothing once it is shown.
        photos.retry("p1")
        advanceUntilIdle()
        assertEquals(listOf("p1", "p1"), asked)
    }

    @Test
    fun aRowThatLeavesCancelsItsWaitingAndRunningFetches() = runTest {
        val started = mutableListOf<String>()
        val cancelled = mutableListOf<String>()
        val parts = mutableMapOf<String, File>()
        val photos = PersonalAuditPhotos<String>(this, fetch = { ref ->
            started += ref
            // A slow server: a part of the file is written, then the fetch waits (the real fetcher deletes its part).
            val part = temp.newFile("$ref.part").also { parts[ref] = it }
            try {
                awaitCancellation()
            } finally {
                cancelled += ref
                part.delete()
            }
        }, decode = { "never" }, atOnce = 2)
        listOf("p1", "p2", "p3").forEach(photos::show)
        advanceUntilIdle()
        // Two fetch at once; p3 waits its turn.
        assertEquals(listOf("p1", "p2"), started)
        // p3's row leaves before its turn: it is never fetched. p1's row leaves mid-fetch: cancelled, its part deleted.
        photos.release("p3")
        photos.release("p1")
        advanceUntilIdle()
        assertEquals(listOf("p1", "p2"), started)
        assertEquals(listOf("p1"), cancelled)
        assertFalse(parts.getValue("p1").exists())
        assertEquals(listOf("p2"), photos.photos.value.keys.toList())
        assertEquals(AuditPhoto.Loading, photos.photos.value["p2"])
        // p1's row comes back: fetched afresh (the turn p1 gave up went to nobody else, p3 having left too).
        photos.show("p1")
        advanceUntilIdle()
        assertEquals(listOf("p1", "p2", "p1"), started)
        photos.release("p1")
        photos.release("p2")
        advanceUntilIdle()
        assertTrue(photos.photos.value.isEmpty())
    }

    @Test
    fun aFetchReleasedWhileWaitingForTheServerIsNeverShown() = runTest {
        val gate = CompletableDeferred<Unit>()
        val photos = PersonalAuditPhotos(this, fetch = { ref -> gate.await(); fetched("$ref.jpg") }, decode = { it.name })
        photos.show("p1")
        advanceUntilIdle()
        photos.release("p1")
        gate.complete(Unit)
        advanceUntilIdle()
        assertNull(photos.photos.value["p1"])
    }

    @Test
    fun aPhotoStillOnScreenIsNotLetGo() = runTest {
        val asked = mutableListOf<String>()
        val photos = PersonalAuditPhotos(this, fetch = { ref -> asked += ref; fetched("$ref.jpg") }, decode = { it.name }, keep = 2)
        // p1's row stays on screen; p2 and p3 were asked for by rows now gone.
        photos.show("p1")
        advanceUntilIdle()
        listOf("p2", "p3").forEach { photos.request(it); advanceUntilIdle() }
        // p1 is the least recently asked, but on screen: p2 (the oldest off screen) goes instead.
        assertEquals(listOf("p1", "p3"), photos.photos.value.keys.toList())
        assertEquals(AuditPhoto.Shown("p1.jpg"), photos.photos.value["p1"])
        // Two rows sharing one photo: it stays until both have left.
        photos.show("p1")
        photos.release("p1")
        photos.request("p4")
        advanceUntilIdle()
        assertEquals(listOf("p1", "p4"), photos.photos.value.keys.toList())
        // Once its last row leaves, it is the first to go.
        photos.release("p1")
        photos.request("p5")
        advanceUntilIdle()
        assertEquals(listOf("p4", "p5"), photos.photos.value.keys.toList())
        assertEquals(listOf("p1", "p2", "p3", "p4", "p5"), asked)
    }

    @Test
    fun morePhotosOnScreenThanTheCapAreAllKeptUntilTheirRowsLeave() = runTest {
        val photos = PersonalAuditPhotos(this, fetch = { ref -> fetched("$ref.jpg") }, decode = { it.name }, keep = 2)
        listOf("p1", "p2", "p3").forEach(photos::show)
        advanceUntilIdle()
        assertEquals(3, photos.photos.value.values.count { it is AuditPhoto.Shown })
        // A row leaves: back under the cap.
        photos.release("p1")
        assertEquals(listOf("p2", "p3"), photos.photos.value.keys.toList())
    }
}
