package us.projectplanner.android.ui.leave

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.data.LeaveApprovalsState
import us.projectplanner.android.data.LeaveRecordWords
import us.projectplanner.android.rulebook.LeaveRowStatusAnswer

/** "Annual leave approvals" on the Tasks hub (iOS `TasksDetailView.holidayBannersSection`) from the queue's answer. */
class LeaveApprovalsPresentTest {
    private fun obj(vararg pairs: Pair<String, String>) = JsonObject(pairs.associate { it.first to JsonPrimitive(it.second) })
    private fun words(span: String, days: String, status: String) = LeaveRecordWords(span, days, "", LeaveRowStatusAnswer(status, "", "amber"), 1.0)

    private val byUser = obj("id" to "h1", "userId" to "ollie", "operativeId" to "op-bob", "timeSlot" to "FULL DAY")
    private val byRow = obj("id" to "h2", "operativeId" to "op-bob", "timeSlot" to "PM")
    private val nobody = obj("id" to "h3", "userId" to "gone")
    private val ready = LeaveApprovalsState.Ready(
        waiting = listOf(byUser, byRow, nobody),
        words = mapOf(
            "h1" to words("Mon 7 Dec – Fri 11 Dec", "5 days", "pending"),
            "h2" to words("Wed 30 Dec", "0.5 days", "cancelling"),
            "h3" to words("Thu 31 Dec", "1 day", "pending"),
        ),
        people = listOf(obj("id" to "op-bob", "name" to "Bob Fox"), obj("id" to "ollie", "displayName" to "Ollie Op")),
    )

    /** The rulebook's queue and order, iOS `requesterName`'s names, and the days with a half day's slot but no day count. */
    @Test fun theRowsAreTheQueueInTheRulebooksWords() {
        val shown = LeaveApprovalsUi.of(ready) as LeaveApprovalsUi.Shown
        assertEquals(
            listOf(
                LeaveRow("h1", "Ollie Op", "Mon 7 Dec – Fri 11 Dec", cancellation = false),
                LeaveRow("h2", "Bob Fox", "Wed 30 Dec · PM", cancellation = true),
                LeaveRow("h3", null, "Thu 31 Dec", cancellation = false),
            ),
            shown.rows,
        )
        assertEquals("the reader's own records are what a decision is asked about", mapOf("h1" to byUser, "h2" to byRow, "h3" to nobody), shown.records)
    }

    @Test fun nothingWaitingIsNoSectionAndNoAnswerSaysSo() {
        assertEquals(LeaveApprovalsUi.None, LeaveApprovalsUi.of(LeaveApprovalsState.Loading))
        assertEquals(LeaveApprovalsUi.None, LeaveApprovalsUi.of(ready.copy(waiting = emptyList())))
        assertEquals(LeaveApprovalsUi.RulesUnavailable, LeaveApprovalsUi.of(LeaveApprovalsState.RulesUnavailable(approver = true)))
        assertEquals("nobody known to approve leave is told of approvals", LeaveApprovalsUi.None, LeaveApprovalsUi.of(LeaveApprovalsState.RulesUnavailable(approver = false)))
    }

    @Test fun leaveThatCouldNotBeReadShowsTheSectionWithOrWithoutRows() {
        assertEquals(LeaveApprovalsUi.Shown(emptyList(), emptyMap(), leaveFailed = true), LeaveApprovalsUi.of(ready.copy(waiting = emptyList(), leaveFailed = true)))
        val shown = LeaveApprovalsUi.of(ready.copy(leaveFailed = true)) as LeaveApprovalsUi.Shown
        assertEquals(true to 3, shown.leaveFailed to shown.rows.size)
    }

    /** iOS `requesterName` looks in the accounts first: an operatives row under the same id never renames them. */
    @Test fun underASharedIdTheAccountsNameWins() {
        val people = listOf(obj("id" to "ollie", "name" to "O. Catalogue"), obj("id" to "ollie", "displayName" to "Ollie Op"))
        val shown = LeaveApprovalsUi.of(ready.copy(waiting = listOf(byUser), people = people)) as LeaveApprovalsUi.Shown
        assertEquals("Ollie Op", shown.rows.single().name)
    }
}
