package us.projectplanner.android.data

import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.organizationUsersMissingPayRate
import us.projectplanner.android.rulebook.payRateRequiredMessage
import us.projectplanner.android.rulebook.text

/**
 * The Manage Users notice of self-employed people with no pay rate (parity A55; RULEBOOK §8, §11
 * `organizationUsersMissingPayRate`, `PAY_RATE_REQUIRED_MESSAGE`; iOS `ManageUsersView.usersMissingPayRateNotice`, web
 * `ManageUsersScreen` "N self-employed people need a pay rate"). Its own state, so the people lists never wait for it
 * or fail with it.
 */
sealed interface PayRateNotice {
    /** The `privatePay` switch or the roster's pay profiles have not answered yet. Nothing shows meanwhile. */
    data object Loading : PayRateNotice

    /** The engine had no answer: the notice says "Couldn't load the rules — try again". Never a guess. */
    data object RulesUnavailable : PayRateNotice

    /**
     * Nobody is missing a rate, the viewer is not an admin, or (while `privatePay` is on) the pay profiles could not
     * be read from the server: a users document without its pay is never read as "no rate".
     */
    data object Hidden : PayRateNotice

    /** [people] the people the rulebook lists, in list order; [message] `PAY_RATE_REQUIRED_MESSAGE`. */
    data class Shown(val people: List<JsonObject>, val message: String) : PayRateNotice
}

/**
 * Asks `organizationUsersMissingPayRate` (1.184.0, P811) of the active people with this company's pay profiles, which are read
 * only while `privatePay` is on. The rule lays each person's profile over them (their own id, else a former id) and counts no
 * rate of another company. Kotlin decides nothing: who is listed is the rulebook's answer. iOS: `PayRateRequiredRulebook`.
 *
 * Unlike iOS, which lists everyone but the people whose own profile read failed (a Swift filter on
 * `rosterPayFailedIds`), nothing is listed until every profile has been read from the server.
 */
class PayRateNoticeBuilder(private val engine: RulebookEngine, private val session: Session) {

    /**
     * @param active the parsed `users` rows of the active people on the lists, in list order.
     * @param profiles the roster's pay profiles ([RosterPayOverlay]).
     */
    suspend fun notice(active: List<JsonObject>, profiles: RosterPayProfiles): PayRateNotice {
        val records = when (profiles) {
            RosterPayProfiles.Loading, RosterPayProfiles.SwitchLoading -> return PayRateNotice.Loading
            RosterPayProfiles.RulesUnavailable -> return PayRateNotice.RulesUnavailable
            is RosterPayProfiles.Unavailable -> return PayRateNotice.Hidden
            RosterPayProfiles.Off -> null
            is RosterPayProfiles.Read -> profiles.bySubject.values.toList()
        }
        if (active.isEmpty()) return PayRateNotice.Hidden
        // The reader keeps no `homeOrganizationId`: the signed-in person's own company comes from their session, as on their page.
        val roster = active.map { if (it.text("id") == session.uid) namingOwnCompany(it, homeOrganizationOf(session.userDocument)) else it }
        val missing = (engine.organizationUsersMissingPayRate(session.organizationId, privatePay = records != null, roster, records.orEmpty())
            ?: return PayRateNotice.RulesUnavailable).toSet()
        val people = active.filter { it.text("id")?.trim() in missing }
        if (people.isEmpty()) return PayRateNotice.Hidden
        val message = engine.payRateRequiredMessage() ?: return PayRateNotice.RulesUnavailable
        return PayRateNotice.Shown(people, message)
    }
}
