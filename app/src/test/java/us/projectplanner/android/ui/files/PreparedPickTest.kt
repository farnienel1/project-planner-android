package us.projectplanner.android.ui.files

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.LogoPhotoCheck
import us.projectplanner.android.data.PickChecks
import us.projectplanner.android.data.UploadCheckResult
import us.projectplanner.android.data.UploadSource
import us.projectplanner.android.ui.orgsettings.LogoRedraw
import us.projectplanner.android.ui.orgsettings.LogoRedrawResult
import java.io.File

/**
 * [preparePick], which every page that takes a photo uses: what goes up is the phone's redraw, never the photo as picked, so
 * the place it was taken stays on the phone. The redraw itself is checked with real photos on the emulator (`PickedPhotoPlaceTest`).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PreparedPickTest {
    private val redraw = FakeRedraw()
    /** The type the rulebook reads of each file, by its name. */
    private val checks = pickChecks { UploadCheckResult.Allowed(typeOf(it.fileName)) }
    private fun typeOf(name: String) = when (name.substringAfterLast('.').lowercase()) {
        "pdf" -> "application/pdf"
        "png" -> "image/png"
        "heic" -> "image/heic"
        "webp" -> "image/webp"
        else -> "image/jpeg"
    }

    @Test fun everyPhotoGoesUpRedrawnAndNamedForWhatItIs() = runTest {
        for ((picked, name, type) in listOf(
            Triple("Site.heic", "Site.jpg", "image/jpeg"), Triple("Site.HEIC", "Site.jpg", "image/jpeg"), Triple("Site.webp", "Site.jpg", "image/jpeg"),
            Triple("IMG_1.JPG", "IMG_1.JPG", "image/jpeg"), Triple("Site.jpeg", "Site.jpeg", "image/jpeg"), Triple("Site.png", "Site.png", "image/png"),
            Triple("IMG_1", "IMG_1.jpg", "image/jpeg"), Triple("", "photo.jpg", "image/jpeg"),
        )) {
            val photo = photoWithPlace(picked).copy(takenAtMs = 7)
            val ready = preparePick(photo, checks, redraw) as PreparedPick.Ready
            assertEquals(picked, name to type, ready.source.fileName to ready.contentType)
            assertFalse("$picked goes up without its place", PLACE in ready.source.file.readText())
            assertEquals(redraw.of(photo), ready.source.file)
            assertFalse("the photo as picked is gone from the app", photo.file.exists())
            assertEquals("when it was taken stays known to the app", 7L, ready.source.takenAtMs)
        }
        assertEquals("Site.jpg", (preparePick(photoWithPlace("Site.png"), checks, redraw, jpegOnly = true) as PreparedPick.Ready).source.fileName)
    }

    @Test fun aPhotoThePhoneCannotReadIsNeverUploaded() = runTest {
        redraw.unreadable = { true }
        for (name in listOf("Site.heic", "Site.jpg", "Site.png", "Site.webp")) {
            val photo = photoWithPlace(name)
            assertEquals(name, PreparedPick.Unreadable, preparePick(photo, checks, redraw, keepUnanswered = true))
            assertFalse(name, photo.file.exists())
        }
    }

    /** The two checks disagree on what the file is: a photo as it was picked is refused all the same. */
    @Test fun aPhotoTakenForSomethingElseIsNeverUploadedAsPicked() = runTest {
        val photo = photoWithPlace("Site.pdf")
        val confused = object : PickChecks by checks {
            override suspend fun photo(picked: UploadSource): LogoPhotoCheck? = null
            override suspend fun asUploaded(source: UploadSource) = UploadCheckResult.Allowed("image/heic")
        }
        assertEquals(PreparedPick.Unreadable, preparePick(photo, confused, redraw))
        assertFalse(photo.file.exists())
    }

    @Test fun aPdfGoesAsItIs() = runTest {
        val pdf = UploadSource(File.createTempFile("picked", ".pdf").apply { deleteOnExit(); writeText("%PDF") }, "Policy.pdf", "application/pdf", photo = false)
        assertEquals(PreparedPick.Ready(pdf, "application/pdf"), preparePick(pdf, checks, redraw))
        assertEquals("%PDF", pdf.file.readText())
        assertTrue(redraw.asked.isEmpty())
    }

    /** The cap is for what goes up: a photo over it is redrawn first, as on the iPhone. A PNG too large as one becomes a JPEG. */
    @Test fun theCapIsForTheRedraw() = runTest {
        val small = pickChecks(maxBytes = 40) { if (it.file.length() > 40) UploadCheckResult.Refused("Too large.") else UploadCheckResult.Allowed(typeOf(it.fileName)) }
        val big = object : PickChecks by small {
            override suspend fun photo(picked: UploadSource) = LogoPhotoCheck.Ready(typeOf(picked.fileName), 40)
        }
        val photo = UploadSource(File.createTempFile("picked", ".bin").apply { deleteOnExit(); writeText(PLACE.repeat(9)) }, "Site.jpg", null, photo = true)
        val shrinks = LogoRedraw { _, type, max -> LogoRedrawResult.Ready(UploadSource(File.createTempFile("drawn", ".bin").apply { deleteOnExit(); writeText("R".repeat(max.toInt())) }, "logo.jpg", type, photo = true)) }
        assertEquals(40L, (preparePick(photo, big, shrinks) as PreparedPick.Ready).source.file.length())

        val asked = mutableListOf<Pair<String?, Long>>()
        val noPng = LogoRedraw { file, type, max -> asked += type to max; if (type == "image/png") LogoRedrawResult.TooLarge else redraw.redraw(file, type, max) }
        assertEquals("Plan.jpg", (preparePick(photoWithPlace("Plan.png"), checks, noPng) as PreparedPick.Ready).source.fileName)
        assertEquals("a PNG stays one up to about 2.5 MB", listOf<Pair<String?, Long>>("image/png" to 2_621_440L, "image/jpeg" to 10_485_760L), asked)

        val huge = photoWithPlace("Site.jpg")
        assertEquals(PreparedPick.Refused("Too large."), preparePick(huge, checks, LogoRedraw { _, _, _ -> LogoRedrawResult.TooLarge }))
        assertFalse(huge.file.exists())
    }

    @Test fun aRefusedFileIsDeletedAndOneWithNoAnswerWaitsToBeTriedAgain() = runTest {
        val refused = photoWithPlace("Site.heic")
        assertEquals(PreparedPick.Refused("No."), preparePick(refused, pickChecks { UploadCheckResult.Refused("No.") }, redraw, keepUnanswered = true))
        assertFalse(refused.file.exists())
        // No answer for the file as picked, then none for its redraw.
        val silent = pickChecks { UploadCheckResult.RulesUnavailable }
        val late = object : PickChecks by checks {
            override suspend fun asUploaded(source: UploadSource) = UploadCheckResult.RulesUnavailable
        }
        for (rules in listOf(silent, late)) {
            val waits = photoWithPlace("Site.heic")
            assertEquals(PreparedPick.RulesUnavailable, preparePick(waits, rules, redraw, keepUnanswered = true))
            assertTrue(waits.file.exists())
            assertEquals(PreparedPick.RulesUnavailable, preparePick(waits, rules, redraw))
            assertFalse(waits.file.exists())
        }
    }

    @Test fun nothingIsLeftWhenThePageGoesMeanwhile() = runTest {
        val photo = photoWithPlace("Site.heic")
        val drawn = CompletableDeferred<Unit>()
        val stuck = object : PickChecks by checks {
            override suspend fun asUploaded(source: UploadSource): UploadCheckResult { drawn.complete(Unit); awaitCancellation() }
        }
        val job = launch { preparePick(photo, stuck, redraw) }
        runCurrent()
        assertTrue(drawn.isCompleted)
        job.cancel()
        runCurrent()
        assertFalse(photo.file.exists() || redraw.of(photo).exists())
    }
}
