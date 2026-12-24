package us.projectplanner.android.ui.pay

import org.junit.Assert.assertEquals
import org.junit.Test

/** What a timesheet says while a price work or expense form opens (known issue #810). */
class OwnEntriesUiTest {
    /** Android closed the app over the form: no rulebook words at that moment must not lose what was typed. */
    @Test fun aFormBeingBroughtBackWaitsUntilItsWordsCome() {
        val asked = OwnEntriesUi("t1", busy = true, waiting = "typed")
        val waits = asked.afterWords(answered = false, noAnswer = "no rules")
        assertEquals("kept, with Try again and no other words", OwnEntriesUi("t1", waiting = "typed"), waits)
        assertEquals("open again: nothing waits", OwnEntriesUi("t1"), waits.copy(busy = true).afterWords(answered = true, noAnswer = "no rules"))
    }

    @Test fun aNewFormWithNoWordsIsTappedAgain() {
        val asked = OwnEntriesUi("t1", busy = true)
        assertEquals(OwnEntriesUi("t1", message = "no rules"), asked.afterWords(answered = false, noAnswer = "no rules"))
        assertEquals(OwnEntriesUi("t1"), asked.afterWords(answered = true, noAnswer = "no rules"))
        assertEquals("another sheet's form is not this one's", OwnEntriesUi(), OwnEntriesUi("t1", waiting = "typed").forSheet("t2"))
    }
}
