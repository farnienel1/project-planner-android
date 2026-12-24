package us.projectplanner.android.ui.files

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.UploadSource

/** What a page keeps of its form for when Android closes the app ([FilledForm]). On screen: `FilledFormScreenTest`. */
class FilledFormTest {
    @Test fun itIsGivenBackOnceAndStaysKeptUntilThen() {
        val form = FilledForm("typed")
        assertEquals("closed again before the form is open", "typed", form.toKeep(null))
        assertEquals("newer", form.toKeep("newer"))
        assertEquals("typed", form.take())
        assertNull(form.take())
        assertNull("saved and closed since: nothing to give back", form.toKeep(null))
    }

    /** Too much kept would stop the app: the form then opens as new, and nothing older comes back in its place. */
    @Test fun aFormTooLongIsNotKept() {
        val form = FilledForm("typed")
        assertEquals(MOST_KEPT, form.toKeep("x".repeat(MOST_KEPT))?.length)
        assertNull(form.toKeep("x".repeat(MOST_KEPT + 1)))
    }

    @Test fun aPickedFileComesBackUnlessItIsGoneFromThePhone() {
        val file = File.createTempFile("pick", ".jpg").apply { deleteOnExit(); writeBytes(ByteArray(3)) }
        val source = UploadSource(file, "camera.jpg", null, photo = true)
        val kept = FilledFile.of(source).asFilled()
        val left = file.lastModified() - System.currentTimeMillis()
        assertTrue("a clean-up of picks a day old leaves it for three days, and no longer: $left", left in DAY_MS..2 * DAY_MS)
        assertEquals(source, readFilled<FilledFile>(kept)!!.source())
        file.delete()
        assertNull(readFilled<FilledFile>(kept)!!.source())
    }

    @Test fun whatCannotBeReadIsNothing() {
        assertNull(readFilled<FilledFile>(null))
        assertNull(readFilled<FilledFile>("{}"))
        assertNull(readFilled<FilledFile>("not json"))
    }

    private companion object {
        const val DAY_MS = 24 * 60 * 60 * 1000L
    }
}
