package us.projectplanner.android.ui.pay.claims

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * [stripPhotoLocation]'s steps with a fake [PhotoLocationTags] (ExifInterface itself is tested on a phone): only JPEG,
 * PNG and WebP are rewritten; a location that cannot be removed, or is still there when the saved file is read again,
 * is [LocationStrip.Failed] so the form refuses the photo; HEIC and PDFs are left untouched.
 */
class PhotoLocationTest {
    private val file = File("photo")

    /** A file's location tags: [located] until removed; [removable] false makes the save throw; [sticky] keeps it. */
    private class Fake(var located: Boolean, val removable: Boolean = true, val sticky: Boolean = false, val unreadable: Boolean = false) {
        var opened = 0
        var removed = 0
        fun open(@Suppress("UNUSED_PARAMETER") f: File): PhotoLocationTags {
            opened++
            if (unreadable) throw java.io.IOException("cannot read")
            return object : PhotoLocationTags {
                override fun hasLocation() = located
                override fun removeLocation() {
                    removed++
                    if (!removable) throw java.io.IOException("cannot save")
                    if (!sticky) located = false
                }
            }
        }
    }

    @Test
    fun aJpegPngOrWebpWithALocationIsCleanedAndCheckedAgain() {
        for (type in listOf("image/jpeg", "image/png", "image/webp")) {
            val fake = Fake(located = true)
            assertEquals(LocationStrip.Clean, stripPhotoLocation(file, type, fake::open))
            assertEquals(1, fake.removed)
            assertEquals("read, rewrite, read again", 3, fake.opened)
        }
    }

    @Test
    fun aPhotoWithNoLocationIsLeftAsItIs() {
        val fake = Fake(located = false)
        assertEquals(LocationStrip.Clean, stripPhotoLocation(file, "image/jpeg", fake::open))
        assertEquals(0, fake.removed)
    }

    @Test
    fun aRewritablePhotoThatCannotBeSavedOrReadOrKeepsItsLocationFails() {
        assertEquals(LocationStrip.Failed, stripPhotoLocation(file, "image/jpeg", Fake(located = true, removable = false)::open))
        assertEquals(LocationStrip.Failed, stripPhotoLocation(file, "image/png", Fake(located = true, unreadable = true)::open))
        // e.g. XMP GPS that ExifInterface could not drop: still there when the saved file is read again.
        assertEquals(LocationStrip.Failed, stripPhotoLocation(file, "image/webp", Fake(located = true, sticky = true)::open))
    }

    @Test
    fun heicAndOtherTypesAreNotTouched() {
        for (type in listOf("image/heic", "image/heif", "application/pdf")) {
            val fake = Fake(located = true)
            assertEquals(LocationStrip.NotRewritable, stripPhotoLocation(file, type, fake::open))
            assertTrue(fake.opened == 0)
        }
    }
}
