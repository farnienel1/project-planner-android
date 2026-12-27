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

    /** A page of one record said "not found" from the phone's own copy of the list: only the server can say so. */
    @Test fun whatIsNotAmongRowsIsOnlyGoneOnceTheServerSaidSo() {
        val rows = listOf(JsonObject(emptyMap()))
        assertNull("the server answered without it", Live.Rows(rows, fromCache = false, failedSources = 0).missingNotRead())
        assertNull("and the signal went after that", Live.Rows(rows, fromCache = true, failedSources = 0, serverAnswered = true).missingNotRead())
        assertEquals("the phone's copy", NotRead.WAITING, Live.Rows(rows, fromCache = true, failedSources = 0).missingNotRead())
        assertEquals("some are still to come", NotRead.WAITING, Live.Rows(rows, fromCache = false, failedSources = 0, moreToCome = true).missingNotRead())
        assertEquals(NotRead.FAILED, Live.Rows(rows, fromCache = true, failedSources = 1).missingNotRead())
        assertEquals("a deadline or a task, the same", NotRead.WAITING, PlannedRows(one, fromCache = true, failedSources = 0).missingNotRead())
        assertNull(PlannedRows(one, fromCache = false, failedSources = 0).missingNotRead())
    }

    /** A variation may stand in any of three reads: one that has said nothing is enough not to know. */
    @Test fun aRecordOfSeveralReadsIsMissedOnlyWhenAllOfThemAnswered() {
        val answered = PlannedRows(emptyList(), fromCache = false, failedSources = 0)
        val silent = PlannedRows(emptyList(), fromCache = true, failedSources = 0)
        val failed = PlannedRows(emptyList(), fromCache = true, failedSources = 1)
        assertNull(missingNotReadAmong(answered, answered, answered))
        assertEquals(NotRead.WAITING, missingNotReadAmong(answered, silent, answered))
        assertEquals("a failed one is said first", NotRead.FAILED, missingNotReadAmong(silent, failed, answered))
    }

    /** Leave is read by several queries: one of them silent, the days taken were counted from the others. */
    @Test fun aFigureWaitsForEveryReadOfItsList() {
        val rows = listOf(JsonObject(emptyMap()))
        assertNull(Live.Rows(rows, fromCache = false, failedSources = 0).wholeNotRead())
        assertEquals(NotRead.WAITING, Live.Rows(rows, fromCache = true, failedSources = 0, serverAnswered = false, everySourceSpoke = false).wholeNotRead())
        assertNull("a list still shows what it has", Live.Rows(rows, fromCache = true, failedSources = 0, serverAnswered = false, everySourceSpoke = false).notRead())
        assertNull("the phone's whole copy", Live.Rows(rows, fromCache = true, failedSources = 0).wholeNotRead())
        assertEquals(NotRead.FAILED, Live.Rows(emptyList(), fromCache = true, failedSources = 1).wholeNotRead())
    }

    /** Bookings: labour and the managers' own are one week to the person. */
    @Test fun twoListsShownAsOneAreNotReadOnlyWhenBothAreEmpty() {
        val read = Live.Rows(emptyList(), fromCache = false, failedSources = 0)
        val waiting = Live.Rows(emptyList(), fromCache = true, failedSources = 0)
        assertNull(notReadAmong(read, read))
        assertEquals(NotRead.WAITING, notReadAmong(read, waiting))
        assertNull(notReadAmong(waiting, Live.Rows(listOf(JsonObject(emptyMap())), fromCache = true, failedSources = 0)))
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
