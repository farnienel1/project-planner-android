package us.projectplanner.android.data.offline

import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.WaitingChange
import us.projectplanner.android.rulebook.WaitingChangesMoment
import us.projectplanner.android.rulebook.WaitingChangesPlan
import us.projectplanner.android.rulebook.waitingChangesPlan

/**
 * What happens to the changes waiting on this phone when somebody signs in or out (RULEBOOK §2 "Signed out by the app",
 * 1.190.0, point 46): `waitingChangesPlan` over the whole queue.
 *
 * @param openOrganizationId the company open now ([ReplaySessionContext.openOrganizationId]); null: none.
 * @param memberOrganizationIds every company the signed-in person belongs to, or null while the whole list is not known.
 *   Read only when a change of theirs is for another company than the open one.
 */
class WaitingChanges(
    private val engine: RulebookEngine,
    private val openOrganizationId: () -> String?,
    private val memberOrganizationIds: suspend () -> List<String>? = { null },
    private val now: () -> Long = System::currentTimeMillis,
) {
    /** [userId]: who is signed in, or who is being signed out. Null without an answer: the queue then stays as it is, unsent. */
    suspend fun plan(moment: WaitingChangesMoment, entries: List<OutboxEntry>, userId: String): WaitingChangesPlan? {
        val open = openOrganizationId()
        val elsewhere = entries.any { it.userId.trim() == userId.trim() && !it.organizationId.trim().equals(open?.trim(), ignoreCase = true) }
        val members = if (moment == WaitingChangesMoment.SIGNED_IN && open != null && elsewhere) memberOrganizationIds() else null
        return engine.waitingChangesPlan(
            moment, entries.map { WaitingChange(it.id, it.organizationId, it.userId, it.keptSinceMs) }, userId, open, members, now(),
        )
    }
}
