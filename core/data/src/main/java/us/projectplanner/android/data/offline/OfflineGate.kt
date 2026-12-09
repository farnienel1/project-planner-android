package us.projectplanner.android.data.offline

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
 * Online, every control works. Offline, an action the rulebook allows offline works (it is queued, from slice 3) and
 * any other is greyed out with `OFFLINE_ONLINE_ONLY_MESSAGE`; an unknown id is the rulebook's answer (online only).
 */
class OfflineGate(private val engine: RulebookEngine) {
    suspend fun gate(actionId: String, online: Boolean): ActionGate {
        val availability = engine.offlineAvailability(actionId) ?: return ActionGate.RulesUnavailable
        if (online || availability == OfflineAvailability.ALLOWED_OFFLINE) return ActionGate.Enabled
        val message = engine.offlineOnlineOnlyMessage() ?: return ActionGate.RulesUnavailable
        return ActionGate.Disabled(message)
    }
}
