package us.projectplanner.android.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.leaveDecisionQueue
import us.projectplanner.android.rulebook.text

/**
 * The leave waiting for this person's decision: `leaveDecisionQueue({ id, role }, requests, roster)`, in the rulebook's
 * order. Your own requests never wait for you (iOS `decidableRequests` drops `isOwnRequest`), so [own], the records
 * `leaveRecordsForAccount` gave as yours, are left out first. The one place both Annual leave's Team page and the Tasks
 * hub ask. Null: no answer.
 */
internal suspend fun RulebookEngine.leaveWaitingFor(
    uid: String,
    role: JsonElement,
    leave: List<JsonObject>,
    own: List<JsonObject>,
    users: List<JsonObject>,
): List<JsonObject>? = leaveDecisionQueue(
    JsonObject(mapOf("id" to JsonPrimitive(uid), "role" to role)),
    leave.filter { record -> own.none { it.text("id") == record.text("id") } },
    users,
)

/** "Annual leave approvals" on the Tasks hub (iOS `TasksDetailView.pendingHolidayApprovals`). */
sealed interface LeaveApprovalsState {
    data object Loading : LeaveApprovalsState

    data object RulesUnavailable : LeaveApprovalsState

    /**
     * @property waiting the requests this person may decide ([leaveWaitingFor]), as the reader gave them.
     * @property words each one in the rulebook's words, by record id ([leaveRecordWords]).
     * @property people the users and the operatives, for the requester's name.
     */
    data class Ready(val waiting: List<JsonObject>, val words: Map<String, LeaveRecordWords>, val people: List<JsonObject>) : LeaveApprovalsState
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
        .mapLatestAgain(org.asked, { it == LeaveApprovalsState.RulesUnavailable }) { build(engine, session, it.viewer, it.users, it.operatives, it.leave) }
        .distinctUntilChanged()

    internal companion object {
        suspend fun build(engine: RulebookEngine, session: Session, viewer: ViewerState, users: Live, operatives: Live, leave: Live?): LeaveApprovalsState {
            val unavailable = LeaveApprovalsState.RulesUnavailable
            if (viewer is ViewerState.RulesUnavailable || listOf(users, operatives, leave).any { it is Live.RulesUnavailable }) return unavailable
            if (viewer !is ViewerState.Ready || users !is Live.Rows || operatives !is Live.Rows || leave !is Live.Rows) return LeaveApprovalsState.Loading
            val read = viewer.viewer
            val own = OwnLeave.records(engine, session, read, operatives.items, leave.items) ?: return unavailable
            val waiting = engine.leaveWaitingFor(session.uid, read.viewer["role"] ?: return unavailable, leave.items, own, users.items) ?: return unavailable
            // No bank holidays: the hub's card names the days and never counts them (iOS `HolidayApprovalTaskCard`).
            val words = engine.leaveRecordWords(waiting, session.timeZone, nonWorkingDayKeys = emptyList()) ?: return unavailable
            return LeaveApprovalsState.Ready(waiting, words, users.items + operatives.items)
        }
    }
}
