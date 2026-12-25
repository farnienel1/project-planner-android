package us.projectplanner.android.data.offline

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.mapLatest
import us.projectplanner.android.data.startedAgain
import us.projectplanner.android.rulebook.OfflineAvailability
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.offlineAvailability
import us.projectplanner.android.rulebook.offlineOnlineOnlyMessage

/** Whether a control may be used now. */
sealed interface ActionGate {
    /** The control works. */
    data object Enabled : ActionGate

    /** Greyed out, with the rulebook's [message] (`OFFLINE_ONLINE_ONLY_MESSAGE`). */
    data class Disabled(val message: String) : ActionGate

    /** No rulebook answer: "Couldn't load the rules — try again". The control is not offered. */
    data object RulesUnavailable : ActionGate
}

/**
 * The one check every write control asks before it is offered (RULEBOOK §2, parity A16): the rulebook's
 * `offlineAvailability(actionId)` for the stable action id (`OFFLINE_ACTIONS`, e.g. `booking.create`). The twin of iOS
 * `OfflinePolicy` and its `.onlineOnly` modifier (Core/Offline/OfflinePolicyViews.swift).
 *
 * As iOS `offlinePolicy(_:)`: only an action the rulebook calls `onlineOnly` is greyed out offline, with
 * `OFFLINE_ONLINE_ONLY_MESSAGE`; `allowedOffline` and `readOnlyOffline` pass through. An unknown id is the rulebook's
 * answer (online only). Unlike iOS, a control with no rulebook answer is not offered at all, online or not
 * ([ActionGate.RulesUnavailable], AGENTS.md rule 3).
 */
class OfflineGate(private val engine: RulebookEngine) {
    suspend fun gate(actionId: String, online: Boolean): ActionGate {
        val availability = engine.offlineAvailability(actionId) ?: return ActionGate.RulesUnavailable
        if (online || availability != OfflineAvailability.ONLINE_ONLY) return ActionGate.Enabled
        val message = engine.offlineOnlineOnlyMessage() ?: return ActionGate.RulesUnavailable
        return ActionGate.Disabled(message)
    }
}

/** [OfflineGate.gate] for a button on screen: asked whenever [online] changes, and again on a Try again ([asked]) while the table had no answer. */
@OptIn(ExperimentalCoroutinesApi::class)
fun OfflineGate.watch(actionId: String, online: Flow<Boolean>, asked: Flow<Unit>?): Flow<ActionGate> =
    online.mapLatest { gate(actionId, it) }.startedAgain(asked) { it == ActionGate.RulesUnavailable }
