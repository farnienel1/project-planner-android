package us.projectplanner.android.ui.files

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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

    @Test fun aPickedFileComesBackUnlessItIsGoneFromThePhone() {
        val file = File.createTempFile("pick", ".jpg").apply { deleteOnExit(); writeBytes(ByteArray(3)) }
        val source = UploadSource(file, "camera.jpg", null, photo = true)
        val kept = FilledFile(source).asFilled()
        assertEquals(source, readFilled<FilledFile>(kept)!!.source())
        file.delete()
        assertNull(readFilled<FilledFile>(kept)!!.source())
    }

    @Test fun whatCannotBeReadIsNothing() {
        assertNull(readFilled<FilledFile>(null))
        assertNull(readFilled<FilledFile>("{}"))
        assertNull(readFilled<FilledFile>("not json"))
    }
}
