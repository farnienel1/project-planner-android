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

    /** iOS `signatureRemovedNotice`: it stays over the sheet's next changes, until one the person knew they had signed before. */
    @Test fun aSignatureTakenOffIsSaidOverTheNextChanges() {
        val taken = OwnEntriesUi("t1", busy = true).saved("t1", removed = "Signature removed", warned = false)
        assertEquals(OwnEntriesUi("t1", signatureRemoved = "Signature removed"), taken)
        assertEquals("the next form opens", taken, taken.next("t1").copy(busy = true).afterWords(answered = true, noAnswer = "no rules"))
        assertEquals("its words did not come", taken.copy(message = "no rules"), taken.afterWords(answered = false, noAnswer = "no rules"))
        assertEquals("another change, nothing signed since", taken, taken.saved("t1", removed = null, warned = false))
        assertEquals("signed again, and asked before the next change", OwnEntriesUi("t1"), taken.saved("t1", removed = null, warned = true))
        assertEquals("another sheet's", OwnEntriesUi("t2"), taken.next("t2"))
    }
}
