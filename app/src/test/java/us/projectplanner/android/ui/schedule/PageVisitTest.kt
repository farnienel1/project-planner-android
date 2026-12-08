package us.projectplanner.android.ui.schedule

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Page view models outlive their page: a new visit (another job, My Schedule opened again) starts afresh. */
class PageVisitTest {
    @Test fun theSameVisitKeepsItsStateAndANewOneStartsAfresh() {
        val parent = CoroutineScope(SupervisorJob())
        val visits = PageVisit(parent)
        var resets = 0
        assertTrue(visits.start("job-a") { resets++ })
        val first = visits.scope
        // Rotation or back from a page above: the same visit, nothing reset, its work keeps running.
        assertFalse(visits.start("job-a") { resets++ })
        assertEquals(1, resets)
        assertTrue(first.isActive)
        // Another job (or the page opened again): the last visit's work stops and the view model is reset.
        assertTrue(visits.start("job-b") { resets++ })
        assertEquals(2, resets)
        assertFalse(first.isActive)
        assertTrue(visits.scope.isActive)
        assertEquals("job-b", visits.visit.value)
        parent.cancel()
        assertFalse(visits.scope.isActive)
    }
}
