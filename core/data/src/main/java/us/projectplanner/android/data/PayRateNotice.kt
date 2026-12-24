package us.projectplanner.android.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.overlayPayProfiles
import us.projectplanner.android.rulebook.parseUsers
import us.projectplanner.android.rulebook.payRateRequiredMessage
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.usersMissingPayRate

/**
 * The Manage Users notice of self-employed people with no pay rate (parity A55; RULEBOOK 1.14.0 §8, §11
 * `usersMissingPayRate`, `PAY_RATE_REQUIRED_MESSAGE`; iOS `ManageUsersView.usersMissingPayRateNotice`, web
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
 * Lays out `usersMissingPayRate`'s roster as iOS passes it (`PayRateRequiredRulebook.row`: each roster user with the
 * pay the app shows). While `privatePay` is on, each person's stored users document gets their pay profile laid over
 * (`overlayPayProfile`; their own id, else a former id, as iOS `payEditorRecord` and [PayrunSnapshotBuilder]) and is
 * read back by the users reader (`parseUserDocument`), as iOS `overlayRosterPayIfPrivateResult`; while it is off the
 * users rows are passed as read. Kotlin decides nothing: who is listed is the rulebook's answer.
 *
 * Unlike iOS, which lists everyone but the people whose own profile read failed (a Swift filter on
 * `rosterPayFailedIds`), nothing is listed until the whole overlay has been read from the server.
 */
class PayRateNoticeBuilder(private val engine: RulebookEngine, private val timeZone: String) {

    /**
     * @param active the parsed `users` rows of the active people on the lists, in list order.
     * @param stored the organisation's `users` documents as stored (for the overlay).
     * @param profiles the roster's pay profiles ([RosterPayOverlay]).
     * @param annualLeaveDefaults the organisation document's `annualLeaveDefaults` map, for the users reader (#119).
     */
    suspend fun notice(
        active: List<JsonObject>,
        stored: List<StoredDocument>,
        profiles: RosterPayProfiles,
        annualLeaveDefaults: JsonObject?,
    ): PayRateNotice {
        val rows = when (profiles) {
            RosterPayProfiles.Loading, RosterPayProfiles.SwitchLoading -> return PayRateNotice.Loading
            RosterPayProfiles.RulesUnavailable -> return PayRateNotice.RulesUnavailable
            is RosterPayProfiles.Unavailable -> return PayRateNotice.Hidden
            RosterPayProfiles.Off -> active
            is RosterPayProfiles.Read -> when (val laid = overlaid(active, stored, profiles.bySubject, annualLeaveDefaults)) {
                Overlaid.Waiting -> return PayRateNotice.Loading
                Overlaid.NoAnswer -> return PayRateNotice.RulesUnavailable
                is Overlaid.Rows -> laid.rows
            }
        }
        if (rows.isEmpty()) return PayRateNotice.Hidden
        val missing = (engine.usersMissingPayRate(rows) ?: return PayRateNotice.RulesUnavailable).toSet()
        val people = active.filter { it.text("id")?.trim() in missing }
        if (people.isEmpty()) return PayRateNotice.Hidden
        val message = engine.payRateRequiredMessage() ?: return PayRateNotice.RulesUnavailable
        return PayRateNotice.Shown(people, message)
    }

    private sealed interface Overlaid {
        /** A stored document has not arrived yet (the users reader and the stored listener answer apart). */
        data object Waiting : Overlaid
        data object NoAnswer : Overlaid
        data class Rows(val rows: List<JsonObject>) : Overlaid
    }

    /** The active people's stored documents with their pay profiles laid over, read back by the users reader. */
    private suspend fun overlaid(
        active: List<JsonObject>,
        stored: List<StoredDocument>,
        bySubject: Map<String, JsonObject>,
        annualLeaveDefaults: JsonObject?,
    ): Overlaid {
        if (active.isEmpty()) return Overlaid.Rows(emptyList())
        val byId = stored.associateBy { it.id }
        val docs = active.map { person -> byId[person.text("id").orEmpty()] ?: return Overlaid.Waiting }
        val pairs = active.mapIndexed { i, person ->
            val ids = listOfNotNull(person.text("id")) + ((person["formerUserIds"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content } ?: emptyList())
            docs[i].data to ids.firstNotNullOfOrNull { bySubject[it] }
        }
        val laid = engine.overlayPayProfiles(pairs) ?: return Overlaid.NoAnswer
        val read = engine.parseUsers(docs.mapIndexed { i, doc -> StoredDocument(doc.id, laid[i]) }, annualLeaveDefaults, timeZone) ?: return Overlaid.NoAnswer
        return Overlaid.Rows(read)
    }
}
