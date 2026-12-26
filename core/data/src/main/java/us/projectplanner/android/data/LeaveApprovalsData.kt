package us.projectplanner.android.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.leaveDecisionList
import us.projectplanner.android.rulebook.text

/**
 * The leave waiting for this person's decision: `leaveDecisionList({ id, role }, requests, roster)`, in the rulebook's
 * order (1.196.0: the latest first day of leave on top). Your own requests never wait for you (iOS `decidableRequests` drops `isOwnRequest`), so [own], the records
 * `leaveRecordsForAccount` gave as yours, are left out first. The one place both Annual leave's Team page and the Tasks
 * hub ask. Null: no answer.
 */
internal suspend fun RulebookEngine.leaveWaitingFor(
    uid: String,
    role: JsonElement,
    leave: List<JsonObject>,
    own: List<JsonObject>,
    users: List<JsonObject>,
): List<JsonObject>? = leaveDecisionList(
    JsonObject(mapOf("id" to JsonPrimitive(uid), "role" to role)),
    leave.filter { record -> own.none { it.text("id") == record.text("id") } },
    users,
)

/** "Annual leave approvals" on the Tasks hub (iOS `TasksDetailView.pendingHolidayApprovals`). */
sealed interface LeaveApprovalsState {
    data object Loading : LeaveApprovalsState

    /**
     * No answer for what waits. [approver]: the rulebook did say this person has a Team (`annualLeaveTeamTabVisible`), as
     * the Team page is only there for them; nobody else is told of approvals they may never have.
     */
    data class RulesUnavailable(val approver: Boolean) : LeaveApprovalsState

    /**
     * @property waiting the requests this person may decide ([leaveWaitingFor]), as the reader gave them.
     * @property words each one in the rulebook's words, by record id ([leaveRecordWords]).
     * @property people the operatives, then the users, for the requester's name: under a shared id the account's comes last and wins.
     * @property leaveFailed the leave could not be read (what the phone holds is in [waiting]) and this person decides on
     * some, or has a Team: they are told, as on the Team page ([AnnualLeaveState.Ready.leaveFailed]).
     */
    data class Ready(
        val waiting: List<JsonObject>,
        val words: Map<String, LeaveRecordWords>,
        val people: List<JsonObject>,
        val leaveFailed: Boolean = false,
    ) : LeaveApprovalsState
}

/**
 * The leave requests the Tasks hub lists above its tasks (parity A42), from the session's own leave, users and operatives
 * listeners: the same queue as Annual leave → Team → "Waiting for you". Reading only: a decision is [LeaveDecider]'s.
 */
class LeaveApprovalsData(private val engine: RulebookEngine, org: OrganizationData, private val session: Session) {
    private data class Inputs(val viewer: ViewerState, val users: Live, val operatives: Live, val leave: Live?)

    val state: Flow<LeaveApprovalsState> = combine(org.viewer, org.users, org.operatives, org.leave) { viewer, users, operatives, leave ->
        Inputs(viewer, users, operatives, leave)
    }
        .mapLatestAgain(org.asked, { it is LeaveApprovalsState.RulesUnavailable }) { build(engine, session, it.viewer, it.users, it.operatives, it.leave) }
        .distinctUntilChanged()

    internal companion object {
        suspend fun build(engine: RulebookEngine, session: Session, viewer: ViewerState, users: Live, operatives: Live, leave: Live?): LeaveApprovalsState {
            // Who this person is, or the people, not known: nor is whether they approve anything.
            if (viewer is ViewerState.RulesUnavailable || users is Live.RulesUnavailable || operatives is Live.RulesUnavailable) return LeaveApprovalsState.RulesUnavailable(approver = false)
            if (viewer !is ViewerState.Ready || users !is Live.Rows || operatives !is Live.Rows) return LeaveApprovalsState.Loading
            val read = viewer.viewer
            // Asked only when something is wrong: otherwise the queue's answer says it all.
            suspend fun approver() = LeaveTeam.of(engine, session, read, users.items, operatives.items)?.visible == true
            if (leave is Live.RulesUnavailable) return LeaveApprovalsState.RulesUnavailable(approver())
            if (leave !is Live.Rows) return LeaveApprovalsState.Loading
            val waiting = OwnLeave.records(engine, session, read, operatives.items, leave.items)?.let { own ->
                read.viewer["role"]?.let { role -> engine.leaveWaitingFor(session.uid, role, leave.items, own, users.items) }
            } ?: return LeaveApprovalsState.RulesUnavailable(approver())
            // No bank holidays: the hub's card names the days and never counts them (iOS `HolidayApprovalTaskCard`).
            val words = engine.leaveRecordWords(waiting, session.timeZone, nonWorkingDayKeys = emptyList())
                ?: return LeaveApprovalsState.RulesUnavailable(approver = waiting.isNotEmpty() || approver())
            val failed = leave.failedSources > 0 && (waiting.isNotEmpty() || approver())
            return LeaveApprovalsState.Ready(waiting, words, operatives.items + users.items, failed)
        }
    }
}
