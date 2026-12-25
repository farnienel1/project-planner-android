package us.projectplanner.android.data

import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.rulebook.StoredDocument

/** Known issue #1221: a list nobody has read is not an empty one. The pages with the real rulebook: `SiteDataTest` (emulator). */
class NotReadTest {
    private val none = emptyList<StoredDocument>()
    private val one = listOf(StoredDocument("d1", JsonObject(emptyMap())))

    @Test fun nothingInAListIsOnlyNothingOnceItWasRead() {
        assertNull("the server says there is none", PlannedRows(none, fromCache = false, failedSources = 0).notRead())
        assertEquals("no signal, none kept", NotRead.WAITING, PlannedRows(none, fromCache = true, failedSources = 0).notRead())
        assertEquals("refused", NotRead.FAILED, PlannedRows(none, fromCache = true, failedSources = 1, serverAnswered = true).notRead())
        assertNull("this phone's copy of it", PlannedRows(one, fromCache = true, failedSources = 0).notRead())
        assertNull("its copy, and a failed read", PlannedRows(one, fromCache = true, failedSources = 1).notRead())
        assertNull("read as empty before the signal went", PlannedRows(none, fromCache = true, failedSources = 0, serverAnswered = true).notRead())
        assertEquals(NotRead.WAITING, Live.Rows(emptyList(), fromCache = true, failedSources = 0).notRead())
        assertNull(Live.Rows(listOf(JsonObject(emptyMap())), fromCache = true, failedSources = 0).notRead())
    }

    @Test fun aListFromSeveralPlacesIsUnreadWhenOneIs() {
        val read = PlannedRows(none, fromCache = false, failedSources = 0)
        val waiting = PlannedRows(none, fromCache = true, failedSources = 0)
        val failed = PlannedRows(none, fromCache = true, failedSources = 1)
        assertNull(notReadAmong(read, read))
        assertEquals(NotRead.WAITING, notReadAmong(read, waiting))
        assertEquals(NotRead.FAILED, notReadAmong(waiting, failed, read))
    }

    /** The job's page showed "0 open tasks" and a 0 on its tiles for lists nobody had read. */
    @Test fun aJobsPageShowsNoNoughtForAListThatWasNotRead() {
        val noughts = mapOf("tentativeBookings" to 0, "openTasks" to 0, "activeUsers" to 0)
        fun shown(badges: Map<String, Int>, tasks: Boolean, bookings: Boolean) = JobDetailData.knownBadges(badges, tasksUnread = tasks, bookingsUnread = bookings)
        assertEquals(noughts, shown(noughts, tasks = false, bookings = false))
        assertEquals(noughts - "openTasks", shown(noughts, tasks = true, bookings = false))
        assertEquals(mapOf("openTasks" to 0), shown(noughts, tasks = false, bookings = true))
        assertEquals("what is known of", mapOf("activeUsers" to 2), shown(noughts + ("activeUsers" to 2), tasks = true, bookings = true))
    }
}
