package us.projectplanner.android.ui.leave

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.AnnualLeaveState
import us.projectplanner.android.data.HolidayStatus
import us.projectplanner.android.data.LeaveBalance
import us.projectplanner.android.data.LeaveRecordRow
import us.projectplanner.android.rulebook.LeavePersonRow
import us.projectplanner.android.rulebook.LeavePersonRows
import us.projectplanner.android.rulebook.TeamLeaveSoon
import us.projectplanner.android.rulebook.OwnLeaveRowAction

/**
 * Parity A61, "Upcoming leave" and "Your requests" from the rulebook's own answer: the rows are `leaveRowsForPerson`'s
 * first case in CrossPlatformContract.json (rulebook 1.145.0), as it gives them. Kotlin adds only each record's note,
 * "Pending sync" and action; it filters, orders and words nothing.
 */
class OwnLeaveListsPresentTest {
    private val approved = LeavePersonRow("a", "Thu 24 Dec – Tue 29 Dec · 2 days", "Thu 24 Dec – Tue 29 Dec", 2.0, "Full day", "approved", "Approved", "green")
    private val pending = LeavePersonRow("b", "Mon 4 Jan", "Mon 4 Jan", 0.5, "AM", "pending", "Awaiting approval", "amber")
    private val cancelling = LeavePersonRow("c", "Wed 30 Dec", "Wed 30 Dec", 0.5, "PM", "cancelling", "Cancellation pending", "amber")
    private val declined = LeavePersonRow("d", "Wed 23 Dec", "Wed 23 Dec", 1.0, "Full day", "rejected", "Declined", "red")

    private fun record(id: String, note: String? = null, queued: Boolean = false, action: String = OwnLeaveRowAction.NONE) =
        LeaveRecordRow(JsonObject(mapOf("id" to JsonPrimitive(id))), 1.0, note, queued, action)

    private fun state(
        lists: LeavePersonRows = LeavePersonRows(listOf(approved, cancelling, pending), listOf(pending, cancelling), listOf(declined), emptyList()),
        // The reader's order, with a finished record ("e") that is in none of the lists.
        mine: List<LeaveRecordRow> = listOf("a", "b", "c", "d", "e").map { record(it) },
    ) = AnnualLeaveState.Ready(
        todayKey = "2026-12-23", yearStartKey = "2026-01-01", yearEndKey = "2026-12-31", mine = mine, monthKey = "2026-12", dayKinds = emptyMap(),
        teamVisible = false, teamPeople = emptyList(), waiting = emptyList(), teamEmptyMessage = "", teamMonthKey = "2026-12", teamDays = emptyMap(),
        teamDayColours = emptyMap(), teamDayTitles = emptyMap(), teamSoon = TeamLeaveSoon(emptyList(), emptyList(), 0, 0, "0 soon"), yearLabel = "", waitingWords = emptyMap(), alsoOff = emptyMap(),
        users = emptyList(), balance = LeaveBalance.Loading, bankHolidays = emptyMap(), bankHolidayStatus = HolidayStatus.Loaded, fromCache = false, failedSources = 0,
        lists = lists, dayColours = emptyMap(),
    )

    @Test fun upcomingIsTheRulebooksListInItsOrderAndWords() {
        val rows = AnnualLeaveViewModel.upcoming(state())
        assertEquals(listOf("a", "c", "b"), rows.map { it.id })
        assertEquals(LeaveListRow("a", "Thu 24 Dec – Tue 29 Dec · 2 days", "Full day", "approved", "Approved", "green"), rows[0])
        assertEquals(listOf("Approved", "Cancellation pending", "Awaiting approval"), rows.map { it.statusText })
    }

    /** What waits, then what was declined, each as the rulebook ordered it: Kotlin sorts nothing. */
    @Test fun yourRequestsIsWhatWaitsThenWhatWasDeclined() {
        assertEquals(listOf("b", "c", "d"), AnnualLeaveViewModel.requests(state()).map { it.id })
        val turned = LeavePersonRows(emptyList(), listOf(cancelling, pending), listOf(declined, approved), emptyList())
        assertEquals(listOf("c", "b", "d", "a"), AnnualLeaveViewModel.requests(state(turned)).map { it.id })
    }

    /** A declined record still asking to cancel is in both of the rulebook's lists: one row, as on the iPhone. */
    @Test fun aRecordInBothListsShowsOnce() {
        val both = LeavePersonRows(emptyList(), listOf(cancelling), listOf(cancelling, declined), emptyList())
        assertEquals(listOf("c", "d"), AnnualLeaveViewModel.requests(state(both)).map { it.id })
    }

    /** "Request cancellation" and "Remove" only where `ownLeaveRowAction` offers them (P272, P300), and only on Upcoming. */
    @Test fun aRowOffersOnlyWhatTheRulebookAnswered() {
        val s = state(mine = listOf(record("a", action = OwnLeaveRowAction.REQUEST_CANCELLATION), record("b", action = OwnLeaveRowAction.REMOVE), record("c")))
        val upcoming = AnnualLeaveViewModel.upcoming(s).associateBy { it.id }
        assertTrue(upcoming.getValue("a").canRequestCancellation)
        assertFalse(upcoming.getValue("a").canRemove)
        assertTrue(upcoming.getValue("b").canRemove)
        assertFalse(upcoming.getValue("b").canRequestCancellation)
        assertFalse(upcoming.getValue("c").canRequestCancellation || upcoming.getValue("c").canRemove)
        assertTrue(AnnualLeaveViewModel.requests(s).none { it.canRequestCancellation || it.canRemove })
    }

    /** Known issue #382: a request still queued on this phone can be removed like any other (it is never sent). */
    @Test fun aQueuedRequestHasNoRemove() {
        val s = state(mine = listOf(record("b", queued = true, action = OwnLeaveRowAction.REMOVE)))
        assertTrue(AnnualLeaveViewModel.upcoming(s).first { it.id == "b" }.canRemove)
    }

    @Test fun pendingSyncIsAskedForEachRowWithWhetherItIsQueued() {
        val s = state(mine = listOf(record("a"), record("b", queued = true), record("c"), record("d")))
        val label = { id: String, queued: Boolean -> if (queued || id == "c") "Pending sync" else null }
        assertEquals(listOf(null, "Pending sync", "Pending sync"), AnnualLeaveViewModel.upcoming(s, label).map { it.pendingSync })
        assertEquals(listOf("Pending sync", "Pending sync", null), AnnualLeaveViewModel.requests(s, label).map { it.pendingSync })
    }

    /** The manager's note (`leaveDecisionNoteText`, 1.133.0 P159) whatever the status, as iOS: no status check in Kotlin. */
    @Test fun eachRowKeepsItsRecordsNote() {
        val s = state(mine = listOf(record("a", "Manager note: Enjoy it"), record("b", "Manager note: Left from before"), record("c"), record("d", "Manager note: Too many off that week")))
        assertEquals(listOf("Manager note: Enjoy it", null, "Manager note: Left from before"), AnnualLeaveViewModel.upcoming(s).map { it.note })
        assertEquals(listOf("Manager note: Left from before", null, "Manager note: Too many off that week"), AnnualLeaveViewModel.requests(s).map { it.note })
    }
}
