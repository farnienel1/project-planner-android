package us.projectplanner.android.ui.site

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
}
