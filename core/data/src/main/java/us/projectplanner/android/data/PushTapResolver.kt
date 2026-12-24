package us.projectplanner.android.data

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.notificationDestination
import us.projectplanner.android.rulebook.notificationOrganizationSwitch
import us.projectplanner.android.rulebook.organizationIdsMatch
import us.projectplanner.android.rulebook.pushPayloadFields

/**
 * Where a tapped push opens (RULEBOOK §13), as iOS `ContentView` handles `.openNotificationDeepLink`: the payload
 * through `pushPayloadFields`, the company through `notificationOrganizationSwitch`, the page through
 * `notificationDestination` (iOS `NotificationDeepLink.route`). A tap writes nothing: iOS marks a notice read only
 * when its inbox row is tapped.
 */
class PushTapResolver(private val engine: RulebookEngine, private val memberships: MembershipIdSource) {
    sealed interface Outcome {
        /**
         * Open Home, then [destination] (`notificationDestination`; null: Home only, as iOS when no route is found, and
         * for another company while the person's company list is incomplete). [weekStartMs]: the week a timesheet notice
         * is about (the payload's `deepLinkWeekStartMs`).
         */
        data class Route(val destination: JsonObject?, val weekStartMs: Long? = null) : Outcome

        /**
         * The notice is from [organizationId], another company the person belongs to (`notificationOrganizationSwitch`
         * over their real company list, iOS `fetchOrganizationsForCurrentUser`). As iOS: switch to it first, then route
         * the same tap once that company is open (iOS `pendingAfterOrganizationSwitch`). Never routed inside this one.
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
            // As iOS ContentView: the company list is read only when the notice is not from the open company. A notice
            // from a company the person is not in routes here (the rulebook answers null).
            val sameCompany = engine.organizationIdsMatch(rowOrganization, session.organizationId) ?: return Outcome.RulesUnavailable
            val list = if (sameCompany) {
                MembershipIds(emptyList(), complete = true)
            } else {
                memberships.membershipIds(session) ?: return Outcome.RulesUnavailable
            }
            val switch = engine.notificationOrganizationSwitch(rowOrganization, session.organizationId, list.ids)
                ?: return Outcome.RulesUnavailable
            switch.value?.let { return Outcome.OtherCompany(it) }
            // Another company that is not on a list missing some of the person's companies (a read failed or took too
            // long): it may be one of theirs, so its page is never opened inside this one. Home only.
            if (!sameCompany && !list.complete) return Outcome.Route(null)
        }
        // A push's `userId` is its recipient, never the person the notice is about: iOS `route` asks with
        // `deepLinkUserId` only for a push, so the recipient is left out here.
        val row = JsonObject((fields - "userId").mapValues { JsonPrimitive(it.value) })
        return Outcome.Route(engine.notificationDestination(row, session.permissionLevel), fields["deepLinkWeekStartMs"]?.toLongOrNull())
    }
}
