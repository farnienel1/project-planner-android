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
import us.projectplanner.android.rulebook.LeavePhoneList
import us.projectplanner.android.rulebook.LeavePhoneLists
import us.projectplanner.android.rulebook.LeavePhoneRow
import us.projectplanner.android.rulebook.OwnLeaveRowAction
import us.projectplanner.android.rulebook.TeamLeaveSoon

/**
 * Parity A61, "Upcoming leave" and "Your requests" from the rulebook's own answer: rows as `leavePhoneLists` gives them in
 * CrossPlatformContract.json (rulebook 1.176.0, "asks for leave"). Kotlin adds only "Pending sync"; it filters, orders and
 * words nothing.
 */
class OwnLeaveListsPresentTest {
    private val approved = LeavePhoneRow("a", "Tue 8 Dec – Wed 9 Dec · 2 days", "Full day", "approved", "Approved", "green", OwnLeaveRowAction.REQUEST_CANCELLATION, "", "")
    private val pending = LeavePhoneRow("am1", "Wed 16 Dec · AM", "AM", "pending", "Pending approval", "amber", OwnLeaveRowAction.NONE, "", "")
    private val asked = LeavePhoneRow(
        "asked", "Wed 23 Dec – Tue 29 Dec · 5 days", "Full day", "cancelling", "Cancellation requested", "green", OwnLeaveRowAction.NONE, "Cancellation pending manager approval", "",
    )
    private val declined = LeavePhoneRow("declined", "Tue 29 Dec", "Full day", "rejected", "Rejected", "red", OwnLeaveRowAction.NONE, "", "Manager note: Too busy")

    private fun list(vararg rows: LeavePhoneRow) = LeavePhoneList("Title", "Note", "Empty", rows.toList())
    private fun record(id: String, queued: Boolean = false) = LeaveRecordRow(JsonObject(mapOf("id" to JsonPrimitive(id))), 1.0, queued)

    private fun state(
        lists: LeavePhoneLists = LeavePhoneLists(list(approved, pending, asked), list(declined, asked, pending)),
        // The reader's order, with a finished record ("over") that is in none of the lists.
        mine: List<LeaveRecordRow> = listOf("over", "a", "am1", "asked", "declined").map { record(it) },
    ) = AnnualLeaveState.Ready(
        todayKey = "2026-12-08", yearStartKey = "2026-01-01", yearEndKey = "2026-12-31", mine = mine, monthKey = "2026-12", dayKinds = emptyMap(),
        teamVisible = false, teamPeople = emptyList(), waiting = emptyList(), teamEmptyMessage = "", teamMonthKey = "2026-12", teamDays = emptyMap(),
        teamDayColours = emptyMap(), teamDayTitles = emptyMap(), teamSoon = TeamLeaveSoon(emptyList(), emptyList(), 0, 0, "0 soon"), yearLabel = "", waitingWords = emptyMap(), alsoOff = emptyMap(),
        users = emptyList(), balance = LeaveBalance.Loading, bankHolidays = emptyMap(), bankHolidayStatus = HolidayStatus.Loaded, fromCache = false, failedSources = 0,
        lists = lists, dayColours = emptyMap(),
    )

    @Test fun upcomingIsTheRulebooksListInItsOrderAndWords() {
        val rows = AnnualLeaveViewModel.upcoming(state())
        assertEquals(listOf("a", "am1", "asked"), rows.map { it.id })
        assertEquals(LeaveListRow("a", "Tue 8 Dec – Wed 9 Dec · 2 days", "Full day", "approved", "Approved", "green", canRequestCancellation = true), rows[0])
        assertEquals(listOf("Approved", "Pending approval", "Cancellation requested"), rows.map { it.statusText })
        val turned = state(LeavePhoneLists(list(asked, approved), list()))
        assertEquals("Kotlin sorts nothing", listOf("asked", "a"), AnnualLeaveViewModel.upcoming(turned).map { it.id })
    }

    /** One list, latest first, as the rulebook orders it. Fails without the fix: Android put what was declined after what waits. */
    @Test fun yourRequestsIsTheRulebooksListInItsOrder() {
        assertEquals(listOf("declined", "asked", "am1"), AnnualLeaveViewModel.requests(state()).map { it.id })
        val turned = state(LeavePhoneLists(list(), list(pending, asked, declined)))
        assertEquals(listOf("am1", "asked", "declined"), AnnualLeaveViewModel.requests(turned).map { it.id })
    }

    /** "Request cancellation" and "Remove" only where the row's `action` offers them (P272, P300). */
    @Test fun aRowOffersOnlyWhatTheRulebookAnswered() {
        val s = state(LeavePhoneLists(list(approved, pending.copy(action = OwnLeaveRowAction.REMOVE), asked), list(declined, asked, pending)))
        val upcoming = AnnualLeaveViewModel.upcoming(s).associateBy { it.id }
        assertTrue(upcoming.getValue("a").canRequestCancellation)
        assertFalse(upcoming.getValue("a").canRemove)
        assertTrue(upcoming.getValue("am1").canRemove)
        assertFalse(upcoming.getValue("am1").canRequestCancellation)
        assertFalse(upcoming.getValue("asked").canRequestCancellation || upcoming.getValue("asked").canRemove)
        assertTrue(AnnualLeaveViewModel.requests(s).none { it.canRequestCancellation || it.canRemove })
    }

    /** Known issue #382: a request still queued on this phone can be removed like any other (it is never sent). */
    @Test fun aQueuedRequestCanBeRemoved() {
        val s = state(LeavePhoneLists(list(pending.copy(action = OwnLeaveRowAction.REMOVE)), list(pending)), mine = listOf(record("am1", queued = true)))
        assertTrue(AnnualLeaveViewModel.upcoming(s).single().canRemove)
    }

    @Test fun pendingSyncIsAskedForEachRowWithWhetherItIsQueued() {
        val s = state(mine = listOf(record("a"), record("am1", queued = true), record("asked"), record("declined")))
        val label = { id: String, queued: Boolean -> if (queued || id == "asked") "Pending sync" else null }
        assertEquals(listOf(null, "Pending sync", "Pending sync"), AnnualLeaveViewModel.upcoming(s, label).map { it.pendingSync })
        assertEquals(listOf(null, "Pending sync", "Pending sync"), AnnualLeaveViewModel.requests(s, label).map { it.pendingSync })
    }

    /** The manager's note (1.133.0 P159) and who a cancellation waits for, as given; an empty one shows nothing. */
    @Test fun eachRowKeepsTheRulebooksNoteAndWaitingWords() {
        val requests = AnnualLeaveViewModel.requests(state())
        assertEquals(listOf("Manager note: Too busy", null, null), requests.map { it.note })
        assertEquals(listOf(null, "Cancellation pending manager approval", null), requests.map { it.waiting })
        assertEquals(listOf(null, null, "Cancellation pending manager approval"), AnnualLeaveViewModel.upcoming(state()).map { it.waiting })
    }
}
