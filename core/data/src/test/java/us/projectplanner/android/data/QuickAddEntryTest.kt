package us.projectplanner.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.rulebook.ScheduleQuickAddTarget

/**
 * Quick Add's person is the people-list entry holding the rulebook's `scheduleQuickAddTarget.personId` (else its
 * `accountId`) exactly: Kotlin does not match ids by a rule of its own (no case folding, no trimming).
 */
class QuickAddEntryTest {
    private fun person(key: String, ids: List<String>) = SchedulablePerson(key, ids.first(), ids, key, null, "Operative", null, onJob = false)

    // Two entries a loose comparison could both match: "op-1" and "OP-1".
    private val loose = person("loose", listOf("op-1", "U-9"))
    private val exact = person("exact", listOf("OP-1", "U-1"))
    private val manager = person("manager", listOf("U-2"))
    private val people = listOf(loose, exact, manager)

    @Test
    fun theEntryHoldingTheRulebooksPersonIdExactly() {
        val target = ScheduleQuickAddTarget("bookings", "OP-1", null, showNotes = true, accountId = "U-1")
        assertEquals(exact, quickAddEntry(target, people))
    }

    @Test
    fun elseTheEntryHoldingItsAccountId() {
        val target = ScheduleQuickAddTarget("managerSiteBookings", "M-2", "project", showNotes = false, accountId = "U-2")
        assertEquals(manager, quickAddEntry(target, people))
    }

    @Test
    fun noExactIdNoEntry() {
        assertNull(quickAddEntry(ScheduleQuickAddTarget("bookings", "Op-1", null, showNotes = true, accountId = "u-1"), people))
        assertNull(quickAddEntry(ScheduleQuickAddTarget("bookings", "OP-7", null, showNotes = true, accountId = null), people))
    }
}
