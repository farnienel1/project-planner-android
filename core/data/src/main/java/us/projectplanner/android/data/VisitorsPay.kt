package us.projectplanner.android.data

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.canViewPeoplePay
import us.projectplanner.android.rulebook.canViewPersonPay
import us.projectplanner.android.rulebook.ownCompanyIsAnother
import us.projectplanner.android.rulebook.parsePayProfiles
import us.projectplanner.android.rulebook.personPayProfileIds
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant

/*
 * What this company pays the people whose own company is another one (RULEBOOK §8, 1.189.0 `payKeptInCompanyProfile`): it is
 * on this company's pay profile of them with `privatePay` off too, when nobody else's is read.
 */

/** Why this company's pay for somebody of another company is not on the page. Never "no rate" or "Not set". */
enum class OtherCompanyPayUnread {
    /** The security rules refused it: it is not this viewer's to see. */
    Refused,

    /** The read failed or was not answered: it is not known. */
    Failed,
}

/**
 * The company [person]'s account names. The users reader keeps no `homeOrganizationId`, so the signed-in person's own company
 * comes from their session.
 */
internal fun ownCompanyOf(session: Session, person: JsonObject): JsonElement? =
    homeOrganizationOf(if (person.text("id") == session.uid) session.userDocument else person)

/**
 * `canViewPersonPay` for the person signed in, in the open company: every page asks here, so that none leaves out which company their
 * own account names (1.198.0). [context]: "profile" or "timesheetReview". Null: no answer.
 */
internal suspend fun RulebookEngine.maySeePayOf(session: Session, person: JsonObject, roster: List<JsonObject>, context: String): Boolean? =
    canViewPersonPay(session.user, person, roster, context, session.organizationId, homeOrganizationOf(session.userDocument))

/** [maySeePayOf] for each of [people], in order. */
internal suspend fun RulebookEngine.maySeePayOfEach(session: Session, people: List<JsonObject>, roster: List<JsonObject>, context: String): List<Boolean>? =
    canViewPeoplePay(session.user, people, roster, context, session.organizationId, homeOrganizationOf(session.userDocument))

/** Those of [people] whose own company is not the open one (`ownCompanyIsAnother`, asked once per company). Null: no answer. */
internal suspend fun RulebookEngine.visitorsAmong(session: Session, people: List<JsonObject>): List<JsonObject>? {
    val another = people.map { ownCompanyOf(session, it) }.distinct()
        .associateWith { ownCompanyIsAnother(session.organizationId, it) ?: return null }
    return people.filter { another[ownCompanyOf(session, it)] == true }
}

/** This company's pay profiles of its [visitorsAmong], while `privatePay` is off. */
internal sealed interface VisitorsPay {
    data object Loading : VisitorsPay
    data object RulesUnavailable : VisitorsPay

    /** [bySubject]: `parsePayProfileDocument` answers by `subjectId`. [read] false: the server has not answered for all of them, so nobody is said to have none. */
    data class Known(val bySubject: Map<String, JsonObject>, val read: Boolean) : VisitorsPay
}

/**
 * [VisitorsPay] of the visitors among [people], live; no read at all when there are none. After [waitMs] with no server answer,
 * what the phone holds; of a read that was refused or failed, nothing, though the phone may still hold an old copy. One refused
 * stays so until the server answers it, and a profile under a former login never stands in for one that was not read.
 */
internal fun visitorsPay(engine: RulebookEngine, listener: PlannedListener, session: Session, people: List<JsonObject>, waitMs: Long): Flow<VisitorsPay> = flow {
    val visitors = engine.visitorsAmong(session, people)
    val collection = engine.textConstant("PAY_PROFILES_COLLECTION")
    if (visitors == null || collection == null) { emit(VisitorsPay.RulesUnavailable); return@flow }
    val logins = visitors.map { person ->
        (engine.personPayProfileIds(person) ?: run { emit(VisitorsPay.RulesUnavailable); return@flow }).filter { it.isNotEmpty() && '/' !in it }
    }
    val ids = logins.flatten().distinct()
    if (ids.isEmpty()) { emit(VisitorsPay.Known(emptyMap(), read = true)); return@flow }
    emit(VisitorsPay.Loading)
    val waited = flow { emit(false); delay(waitMs); emit(true) }
    val refused = HashSet<String>()
    emitAll(
        combine(listener.listen(session.organizationId, listOf(PlannedQuery.Documents(collection, ids))).distinctUntilChanged(), waited) { rows, over -> rows to over }
            .map { (rows, over) ->
                val source = ids.withIndex().associate { (i, id) -> id to rows.source(i) }
                for ((id, answer) in source) if (answer == SourceAnswer.Refused) refused += id else if (answer == SourceAnswer.Server) refused -= id
                val answered = rows.failedSources == 0 && !rows.fromCache
                if (!answered && rows.failedSources == 0 && !over) return@map VisitorsPay.Loading
                val unread = ids.filterTo(HashSet()) { it in refused || source[it] == SourceAnswer.Failed }
                val held = rows.documents.mapTo(HashSet()) { it.id } - unread
                // Tried in order: what comes after one that is not known yet is not asked. Refused under a former login: none there.
                val beyond = logins.flatMapTo(HashSet()) { own ->
                    own.drop(1 + (own.withIndex().firstOrNull { (i, id) -> id !in held && source[id] != SourceAnswer.Server && (i == 0 || id !in refused) }?.index ?: own.size))
                }
                val found = engine.parsePayProfiles(rows.documents.filter { it.id in held && it.id !in beyond }) ?: return@map VisitorsPay.RulesUnavailable
                VisitorsPay.Known(found.associateBy { it.text("subjectId").orEmpty() }, read = answered && source.values.all { it == SourceAnswer.Server })
            },
    )
}.distinctUntilChanged()
