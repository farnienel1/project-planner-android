package us.projectplanner.android.data

import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.employmentTypeNotChosen
import us.projectplanner.android.rulebook.organizationUsersMissingPayRate
import us.projectplanner.android.rulebook.payEditorStartingValues
import us.projectplanner.android.rulebook.payRateRequiredMessage
import us.projectplanner.android.rulebook.personPayProfiles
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

    /**
     * [people] the people the rulebook lists, in list order; [message] `PAY_RATE_REQUIRED_MESSAGE`. [typeNotSet]: nobody has
     * chosen the type of one of them in this company (`employmentTypeNotChosen`, 1.189.0), so they are not called self-employed.
     */
    data class Shown(val people: List<JsonObject>, val message: String, val typeNotSet: Boolean = false) : PayRateNotice
}

/**
 * Asks `organizationUsersMissingPayRate` (1.184.0, 1.189.0, P811) of the active people with this company's pay profiles: while
 * `privatePay` is on everybody's, and while it is off those of the people whose own company is another one ([VisitorsPay]), who
 * are listed then only once the server has answered for all of them (`otherCompanyPayRead`). The rule lays each person's profile
 * over them (their own id, else a former id) and counts no rate of another company. Kotlin decides nothing: who is listed is
 * the rulebook's answer. iOS: `PayRateRequiredRulebook`.
 *
 * Unlike iOS, which lists everyone but the people whose own profile read failed (a Swift filter on
 * `rosterPayFailedIds`), nothing is listed until every profile has been read from the server.
 */
internal class PayRateNoticeBuilder(private val engine: RulebookEngine, private val session: Session) {

    /**
     * @param active the parsed `users` rows of the active people on the lists, in list order.
     * @param profiles the roster's pay profiles ([RosterPayOverlay]).
     * @param visitors read only while `privatePay` is off ([RosterPayProfiles.Off]).
     */
    suspend fun notice(active: List<JsonObject>, profiles: RosterPayProfiles, visitors: VisitorsPay = VisitorsPay.Known(emptyMap(), read = false)): PayRateNotice {
        val privatePay = profiles != RosterPayProfiles.Off
        val records = when (profiles) {
            RosterPayProfiles.Loading, RosterPayProfiles.SwitchLoading -> return PayRateNotice.Loading
            RosterPayProfiles.RulesUnavailable -> return PayRateNotice.RulesUnavailable
            is RosterPayProfiles.Unavailable -> return PayRateNotice.Hidden
            RosterPayProfiles.Off -> when (visitors) {
                VisitorsPay.Loading -> return PayRateNotice.Loading
                VisitorsPay.RulesUnavailable -> return PayRateNotice.RulesUnavailable
                is VisitorsPay.Known -> visitors.bySubject.takeIf { visitors.read }
            }
            is RosterPayProfiles.Read -> profiles.bySubject
        }
        if (active.isEmpty()) return PayRateNotice.Hidden
        // The reader keeps no `homeOrganizationId`: the signed-in person's own company comes from their session, as on their page.
        val roster = active.map { if (it.text("id") == session.uid) namingOwnCompany(it, homeOrganizationOf(session.userDocument)) else it }
        val missing = (engine.organizationUsersMissingPayRate(
            session.organizationId, privatePay, roster, records.orEmpty().values.toList(), otherCompanyPayRead = records != null,
        ) ?: return PayRateNotice.RulesUnavailable).toSet()
        val people = active.filter { it.text("id")?.trim() in missing }
        if (people.isEmpty()) return PayRateNotice.Hidden
        val message = engine.payRateRequiredMessage() ?: return PayRateNotice.RulesUnavailable
        val typeNotSet = typeNotSet(roster.filter { it.text("id")?.trim() in missing }, records.orEmpty(), privatePay) ?: return PayRateNotice.RulesUnavailable
        return PayRateNotice.Shown(people, message, typeNotSet)
    }

    /** Whether nobody has chosen the employment type of one of [people] in this company. Null: no answer. */
    private suspend fun typeNotSet(people: List<JsonObject>, records: Map<String, JsonObject>, privatePay: Boolean): Boolean? {
        val visitors = engine.visitorsAmong(session, people)?.ifEmpty { return false } ?: return null
        val profiles = engine.personPayProfiles(visitors, records) ?: return null
        for ((index, person) in visitors.withIndex()) {
            val here = engine.payEditorStartingValues(person, profiles[index], privatePay, session.organizationId) ?: return null
            if (engine.employmentTypeNotChosen(session.organizationId, homeOrganizationOf(person), here.text("employmentType")) ?: return null) return true
        }
        return false
    }
}
