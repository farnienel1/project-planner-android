package us.projectplanner.android.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine

/**
 * Who the "Issue toolbox talk" pages offer ([ToolboxIssueData.people], parity A54): "Live" is anybody ever booked on the
 * job, so the pages wait for the whole booking history and never show the people of a shorter download as if they were
 * all (known issue #581).
 */
class ToolboxPeopleTest {
    private fun row(vararg fields: Pair<String, String>) = JsonObject(fields.associate { (k, v) -> k to JsonPrimitive(v) })
    private fun list(vararg rows: JsonObject) = Live.Rows(rows.toList(), fromCache = false, failedSources = 0)
    private val whole = DownloadStart.From(null)
    private fun bookings(window: DownloadStart.From, fromCache: Boolean = false, rows: List<JsonObject> = emptyList()) =
        Live.Rows(rows, fromCache = fromCache, failedSources = 0, window = window)

    private val reader = object : DocumentReader {
        override suspend fun serverThenCache(path: String): DocumentRead = error("not used")
        override suspend fun serverOnly(path: String): DocumentRead = error("not used")
    }
    private var asked = 0
    private val unanswered = MutableStateFlow(false)
    private val lists = MutableStateFlow<List<Live?>>(emptyList())
    private val data = ToolboxIssueData(CannedEngine(emptyMap()), reader, lists, unanswered) { asked++ }

    private fun lists(labour: Live?, manager: Live? = bookings(whole)): List<Live?> =
        listOf(list(row("id" to "u1")), list(row("id" to "op1")), list(row("id" to "m1")), labour, manager)

    @Test fun theWholeBookingHistoryIsAskedForAndWaitedFor() = runTest {
        val old = row("projectId" to "p1", "personId" to "u1", "status" to "Confirmed", "notes" to "long")
        val short = DownloadStart.From(1_797_206_400_000)
        lists.value = lists(bookings(short, rows = listOf(old)))
        assertEquals(ToolboxPeople.Loading, data.people.first())
        assertEquals(1, asked)
        lists.value = lists(bookings(whole), bookings(short))
        assertEquals(ToolboxPeople.Loading, data.people.first())
        lists.value = lists(bookings(whole, rows = listOf(old)))
        val ready = data.people.first() as ToolboxPeople.Ready
        // Only the fields the rule reads.
        assertEquals(listOf(row("projectId" to "p1", "personId" to "u1", "status" to "Confirmed")), ready.sources.bookings.toList())
        assertEquals(listOf(row("id" to "u1")), ready.roster)
        assertEquals(false, ready.offline)
    }

    /** The full download could not be asked for: "Couldn't load the rules", never the shorter list and never loading for ever. */
    @Test fun noAnswerForTheWholeHistoryIsSaid() = runTest {
        lists.value = lists(bookings(DownloadStart.From(1_797_206_400_000)))
        unanswered.value = true
        assertEquals(ToolboxPeople.RulesUnavailable, data.people.first())
        lists.value = lists(bookings(whole))
        assertTrue(data.people.first() is ToolboxPeople.Ready)
    }

    /** Only this phone's copy has answered, so somebody may be missing: the page says it is not up to date. */
    @Test fun aHistoryOnlyThisPhoneHoldsIsSaid() = runTest {
        lists.value = lists(bookings(whole, fromCache = true))
        assertEquals(true, (data.people.first() as ToolboxPeople.Ready).offline)
    }

    @Test fun aListNotReadYetIsWaitedFor() = runTest {
        lists.value = lists(null)
        assertEquals(ToolboxPeople.Loading, data.people.first())
        lists.value = lists(Live.RulesUnavailable)
        assertEquals(ToolboxPeople.RulesUnavailable, data.people.first())
    }
}
