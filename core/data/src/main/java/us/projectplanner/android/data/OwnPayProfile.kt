package us.projectplanner.android.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onStart
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.parsePayProfileDocument
import us.projectplanner.android.rulebook.payProfilePath
import us.projectplanner.android.rulebook.personPayProfile
import us.projectplanner.android.rulebook.personPayProfileIds
import us.projectplanner.android.rulebook.text

/**
 * The pay profile that counts for the person, if they have one. Not [loaded]: it may hold pay nobody has read yet, so
 * nothing is priced. [refused]: because the server refused their own id (web `refused`): this viewer may not have it, and nothing
 * of it is shown. [failed]: because that read failed, so nobody knows whether they have any (web `failed`). Neither: it has not
 * answered yet.
 */
internal data class OwnPay(val profile: JsonObject?, val loaded: Boolean, val refused: Boolean = false, val failed: Boolean = false)

/**
 * Whether this `rateHistoryQueryPlan` reads the rate changes of the person [id]. It leaves out somebody whose pay the viewer may
 * not see: their rate changes are then not known, never "none".
 */
internal fun JsonObject.asksHistoryOf(id: String?): Boolean = text("kind") == "all" ||
    listOf("userIds", "operativeIds").any { name -> (this[name] as? JsonArray).orEmpty().any { (it as? JsonPrimitive)?.content == id } }

/**
 * The person's own private pay, live, wherever it is stored (RULEBOOK §8, P495; web `profileFrom`, iOS's overlay): under
 * their own id, else under a login id they had before. `personPayProfileIds` names the ids and `personPayProfile` picks.
 * The ids the roster's read ([RosterPayProfiles.Read]) neither gave nor answered for are read one by one, only when the
 * answer needs them: also somebody whose pay the plan did not ask for, so the server says whether the viewer may have it.
 *
 * A former id the server refuses has no profile here, as on web (`readOwnPayProfile`) and the iPhone (`ownPayRecord`):
 * its users document is gone, so the security rules hide it from the person, and it is not asked for again
 * ([PlannedListener.listenOldLoginDocument]). Any other id the server did not answer for (their own id refused, a read
 * that failed, or only the phone's copy) is never read as "no profile": the rule is asked with a blank profile in its
 * place, and when it picks that one the pay counts as not loaded.
 *
 * With `privatePay` off that is so only for somebody whose own company is another one ([RosterPayProfiles.Read.kept]): nobody
 * else has a profile that counts.
 */
internal class OwnPayProfile(private val engine: RulebookEngine, private val listener: PlannedListener, private val organizationId: String) {

    /** Null in the flow: no rulebook answer. */
    suspend fun read(person: JsonObject, roster: RosterPayProfiles): Flow<OwnPay?> {
        val read = when (roster) {
            RosterPayProfiles.Off -> return flowOf(OwnPay(null, loaded = true))
            RosterPayProfiles.RulesUnavailable -> return flowOf(null)
            RosterPayProfiles.Loading, RosterPayProfiles.SwitchLoading, is RosterPayProfiles.Unavailable -> return flowOf(OwnPay(null, loaded = false))
            is RosterPayProfiles.Read -> if (roster.offFor(person.text("id"))) return flowOf(OwnPay(null, loaded = true)) else roster
        }
        val known = read.bySubject
        val ids = engine.personPayProfileIds(person) ?: return flowOf(null)
        val others = ids.filterNot { it in known || it in read.answered.orEmpty() }
        val first = pick(person, known.values, others) ?: return flowOf(null)
        if (first.loaded) return flowOf(first)
        if (read.waiting) return flowOf(OwnPay(null, loaded = false))
        val own = person.text("id")
        val reads = others.map { id ->
            val path = engine.payProfilePath(organizationId, id) ?: return flowOf(null)
            if (id == own) listener.listenDocument(path) else listener.listenOldLoginDocument(path)
        }
        return combine(reads) { rows ->
            val answered = rows.map { it.failedSources == 0 && !it.fromCache }
            val found = rows.filter { it.failedSources == 0 && !it.fromCache }.flatMap { it.documents }
                .map { engine.parsePayProfileDocument(it.id, it.data) ?: return@combine null }
            val stopped = rows.filterIndexed { i, r -> r.failedSources > 0 && others[i] == own }
            pick(person, known.values + found, others.filterIndexed { i, _ -> !answered[i] })
                ?.let { if (it.loaded) it else it.copy(refused = stopped.any { r -> r.refused }, failed = stopped.any { r -> !r.refused }) }
        }.onStart { emit(OwnPay(null, loaded = false)) }.distinctUntilChanged()
    }

    private suspend fun pick(person: JsonObject, read: Collection<JsonObject>, unread: List<String>): OwnPay? {
        val blanks = unread.map { JsonObject(mapOf("subjectId" to JsonPrimitive(it), "fields" to JsonObject(emptyMap()))) }
        val chosen = (engine.personPayProfile(person, read + blanks) ?: return null).value
        return if (chosen != null && chosen.text("subjectId") in unread) OwnPay(null, loaded = false) else OwnPay(chosen, loaded = true)
    }
}
