package us.projectplanner.android.ui

import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.SaverScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.data.OwnEntryRef
import us.projectplanner.android.ui.leave.BookConfirm
import us.projectplanner.android.ui.leave.PersonDayBlocked
import us.projectplanner.android.ui.pay.EntryAsk
import us.projectplanner.android.ui.schedule.ClashMarkerUi

/** The boxes a turned phone opens again: each comes back as it was, and nothing is kept while none is open. */
class KeptQuestionsTest {
    private val anything = SaverScope { true }

    private fun <T, S : Any> Saver<T, S>.kept(value: T): T? = with(this) { anything.save(value) }?.let { restore(it) }

    @Test fun eachQuestionComesBackAsItWas() {
        listOf(BookConfirm.Book("2026-12-22", "22 Dec 2026", "PM"), BookConfirm.Change("h1", "21 Dec 2026", "AM"))
            .forEach { assertEquals(it, BookConfirm.Saver.kept(it)) }
        listOf(PersonDayBlocked.Weekend, PersonDayBlocked.BankHoliday("Boxing Day"))
            .forEach { assertEquals(it, PersonDayBlocked.Saver.kept(it)) }
        listOf(ClashMarkerUi(false, "Clash", "Two bookings at once.", "Open warnings"), ClashMarkerUi(true, "Approved", "Two bookings at once.", null))
            .forEach { assertEquals(it, ClashMarkerUi.Saver.kept(it)) }
        val entry = OwnEntryRef("expense", "e1", late = false)
        listOf(EntryAsk.Add("priceWork", late = true), EntryAsk.Edit(entry), EntryAsk.Delete(entry.copy(late = true)))
            .forEach { assertEquals(it, EntryAsk.Saver.kept(it)) }
    }

    @Test fun nothingIsKeptWhileNoneIsOpen() {
        assertNull(BookConfirm.Saver.kept(null))
        assertNull(PersonDayBlocked.Saver.kept(null))
        assertNull(ClashMarkerUi.Saver.kept(null))
        assertNull(EntryAsk.Saver.kept(null))
    }
}
