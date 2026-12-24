package us.projectplanner.android.ui.qualifications

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.LogoPhotoCheck
import us.projectplanner.android.data.UploadCheckResult
import us.projectplanner.android.data.UploadSource
import us.projectplanner.android.ui.orgsettings.LogoRedraw
import us.projectplanner.android.ui.orgsettings.LogoRedrawResult
import java.io.File

/** Review of 94ed1862: a photo certificate is redrawn before its 10 MB cap is checked (iOS), a HEIC's location with it. */
class CertificatePickTest {
    private fun file(size: Int) = File.createTempFile("pick", ".bin").apply { deleteOnExit(); writeBytes(ByteArray(size)) }
    private fun picked(name: String, size: Int = 12) = UploadSource(file(size), name, null, photo = false)

    private val asked = mutableListOf<String?>()
    private val redraw = LogoRedraw { _, type, _ ->
        asked += type
        LogoRedrawResult.Ready(UploadSource(file(3), "logo", type, photo = true))
    }

    /** The certificate's cap is 10 here. */
    private suspend fun prepare(source: UploadSource, photo: LogoPhotoCheck?, redraw: LogoRedraw = this.redraw) = prepareCertificate(
        source, { photo }, redraw, { "Too large." },
        { if (it.file.length() > 10) UploadCheckResult.Refused("Too large.") else UploadCheckResult.Allowed("any") },
    )

    @Test fun aPhotoOverTheCapIsRedrawnFirstAndAHeicBecomesAJpeg() = runTest {
        val heic = picked("Card front.heic")
        val ready = prepare(heic, LogoPhotoCheck.Ready("image/heic", 10)) as CertificatePick.Ready
        assertEquals("Card front.jpg", ready.source.fileName)
        assertEquals("the redraw, not the picked bytes", 3L, ready.source.file.length())
        assertFalse(heic.file.exists())
        assertEquals("Card.png", (prepare(picked("Card.png"), LogoPhotoCheck.Ready("image/png", 10)) as CertificatePick.Ready).source.fileName)
        assertEquals(listOf<String?>("image/jpeg", "image/png"), asked)
    }

    @Test fun aPngTooLargeAsAPngIsTriedAsAJpeg() = runTest {
        val ready = prepare(picked("Card.png"), LogoPhotoCheck.Ready("image/png", 10), LogoRedraw { file, type, max -> if (type == "image/png") LogoRedrawResult.TooLarge else redraw.redraw(file, type, max) })
        assertEquals("Card.jpg", (ready as CertificatePick.Ready).source.fileName)
        assertEquals(CertificatePick.Refused("Too large."), prepare(picked("Card.png"), LogoPhotoCheck.Ready("image/png", 10), LogoRedraw { _, _, _ -> LogoRedrawResult.TooLarge }))
    }

    @Test fun aPdfGoesAsItIsAndNothingElseUnread() = runTest {
        val pdf = picked("Card.pdf", size = 5)
        assertEquals(CertificatePick.Ready(pdf), prepare(pdf, null))
        assertTrue(pdf.file.exists())
        val large = picked("Card.pdf")
        assertEquals(CertificatePick.Refused("Too large."), prepare(large, null))
        val photo = picked("Card.heic")
        assertEquals(CertificatePick.Unreadable, prepare(photo, LogoPhotoCheck.Ready("image/heic", 10), LogoRedraw { _, _, _ -> LogoRedrawResult.Failed }))
        assertEquals(listOf(false, false), listOf(large, photo).map { it.file.exists() })
        assertEquals(CertificatePick.Refused("40 MB"), prepare(picked("a.jpg"), LogoPhotoCheck.Refused("40 MB")))
        assertEquals(CertificatePick.RulesUnavailable, prepare(picked("a.jpg"), LogoPhotoCheck.RulesUnavailable))
        assertTrue(asked.isEmpty())
    }
}
