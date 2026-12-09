package us.projectplanner.android.data

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.notificationDestination
import us.projectplanner.android.rulebook.notificationOrganizationSwitch
import us.projectplanner.android.rulebook.pushPayloadFields

/**
 * Where a tapped push opens (RULEBOOK §13), as iOS `ContentView` handles `.openNotificationDeepLink`: the payload
 * through `pushPayloadFields`, the company through `notificationOrganizationSwitch`, the page through
 * `notificationDestination` (iOS `NotificationDeepLink.route`). A tap writes nothing: iOS marks a notice read only
 * when its inbox row is tapped.
 */
class PushTapResolver(private val engine: RulebookEngine) {
    sealed interface Outcome {
        /** Open Home, then [destination] (`notificationDestination`; null: Home only, as iOS when no route is found). */
        data class Route(val destination: JsonObject?) : Outcome

        /**
         * The notice belongs to another company. iOS switches company first; Android cannot switch company yet, so the
         * app opens where it is and routes nothing (never another company's notice inside this one).
         */
        data class OtherCompany(val organizationId: String) : Outcome

        /** The launch carried no push (no `type` in the payload): nothing to do. */
        data object NotAPush : Outcome

        /** The engine did not answer: route nothing rather than guess. */
        data object RulesUnavailable : Outcome
    }

    suspend fun resolve(raw: Map<String, String>, session: Session): Outcome {
        val fields = engine.pushPayloadFields(raw) ?: return Outcome.RulesUnavailable
        if (fields["type"].isNullOrEmpty()) return Outcome.NotAPush
        val rowOrganization = fields["organizationId"]
        if (rowOrganization != null) {
            // The push was addressed to this account for that company (the server sends a notice's push only to its
            // recipient there), so the person belongs to it; whether that means a switch is the rulebook's answer.
            val switch = engine.notificationOrganizationSwitch(rowOrganization, session.organizationId, listOf(rowOrganization))
                ?: return Outcome.RulesUnavailable
            switch.value?.let { return Outcome.OtherCompany(it) }
        }
        val row = JsonObject(fields.mapValues { JsonPrimitive(it.value) })
        return Outcome.Route(engine.notificationDestination(row, session.permissionLevel))
    }
}
