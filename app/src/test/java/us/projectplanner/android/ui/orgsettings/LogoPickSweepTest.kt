package us.projectplanner.android.ui.orgsettings

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * Second review of #353: a logo pick discarded while it was copied or redrawn, or left by a crash, is the picked file
 * as it was (a photo's location and all). Opening Organisation settings sweeps such copies older than a day from
 * `company-logo-picks`, as Insurance & accreditations sweeps `compliance-picks`, and never the pick the page holds.
 */
class LogoPickSweepTest {
    private val folder: File = Files.createTempDirectory("company-logo-picks").toFile()
    private val now = 1_700_000_000_000L

    private fun file(name: String, ageMs: Long): File =
        File(folder, name).apply { writeBytes(byteArrayOf(1, 2, 3)); setLastModified(now - ageMs) }

    @Test fun copiesOlderThanADayGoAndTheHeldPickStays() {
        val stale = file("logo-a-IMG_0001.jpg", STALE_LOGO_PICK_MS + 1_000)
        val staleRedraw = file("logo-b-logo.png", 3 * STALE_LOGO_PICK_MS)
        val fresh = file("logo-c-IMG_0002.jpg", 60_000)
        val held = file("logo-d-logo.jpg", 2 * STALE_LOGO_PICK_MS)
        sweepStaleLogoPicks(folder, held, now)
        assertEquals(setOf(fresh.name, held.name), folder.listFiles()!!.map { it.name }.toSet())
        assertEquals(false, stale.exists() || staleRedraw.exists())
        folder.deleteRecursively()
    }

    @Test fun aMissingFolderIsNothingToSweep() {
        folder.deleteRecursively()
        sweepStaleLogoPicks(folder, null, now)
        assertEquals(false, folder.exists())
    }
}
