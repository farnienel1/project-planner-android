package us.projectplanner.android.ui.booking

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.ui.booking.BookingEditRouting.MessageKind
import us.projectplanner.android.ui.booking.BookingEditRouting.Outcome

/** One notice at a time on Daily Overview and My Schedule (iOS `BookingNotSavedOnceUncovered.due`). */
class BookingNoticesTest {
    private val sam = Outcome.NotSaved("Sam Lee, Wed 9 Dec", Outcome.Message(MessageKind.NOT_ALLOWED))
    private val ann = Outcome.NotSaved("Ann Ay, Thu 10 Dec", Outcome.Message(MessageKind.NOT_ALLOWED))
    private val saved = Outcome.Message(MessageKind.SAVED)

    @Test fun anAlertStaysUntilItsOkWhateverComesMeanwhile() {
        val notices = BookingNotices()
        notices.post(sam)
        notices.post(saved)
        notices.post(ann)
        assertEquals(sam, notices.shown.value?.outcome)
        notices.done(notices.shown.value!!.id)
        assertEquals(saved, notices.shown.value?.outcome)
        notices.done(notices.shown.value!!.id)
        assertEquals(ann, notices.shown.value?.outcome)
        notices.done(notices.shown.value!!.id)
        assertNull(notices.shown.value)
    }

    /** A message is only a sound, or a few seconds of text: the next answer takes its place at once, and its own "shown" is not the next one's. */
    @Test fun aMessageGivesWayToWhatComesNext() {
        val notices = BookingNotices()
        notices.post(saved)
        val first = notices.shown.value!!.id
        notices.post(sam)
        assertEquals(sam, notices.shown.value?.outcome)
        notices.done(first)
        assertEquals(sam, notices.shown.value?.outcome)
    }
}
