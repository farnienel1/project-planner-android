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
 * what the phone holds; of a read that was refused or failed, nothing, though the phone may still hold an old copy.
 */
internal fun visitorsPay(engine: RulebookEngine, listener: PlannedListener, session: Session, people: List<JsonObject>, waitMs: Long): Flow<VisitorsPay> = flow {
    val visitors = engine.visitorsAmong(session, people)
    val collection = engine.textConstant("PAY_PROFILES_COLLECTION")
    if (visitors == null || collection == null) { emit(VisitorsPay.RulesUnavailable); return@flow }
    val ids = visitors.flatMap { engine.personPayProfileIds(it) ?: run { emit(VisitorsPay.RulesUnavailable); return@flow } }
        .filter { it.isNotEmpty() && '/' !in it }.distinct()
    if (ids.isEmpty()) { emit(VisitorsPay.Known(emptyMap(), read = true)); return@flow }
    emit(VisitorsPay.Loading)
    val waited = flow { emit(false); delay(waitMs); emit(true) }
    emitAll(
        combine(listener.listen(session.organizationId, listOf(PlannedQuery.Documents(collection, ids))).distinctUntilChanged(), waited) { rows, over -> rows to over }
            .map { (rows, over) ->
                val answered = rows.failedSources == 0 && !rows.fromCache
                if (!answered && rows.failedSources == 0 && !over) return@map VisitorsPay.Loading
                val unread = ids.filterIndexedTo(HashSet()) { i, _ -> rows.source(i) == SourceAnswer.Failed || rows.source(i) == SourceAnswer.Refused }
                val found = engine.parsePayProfiles(rows.documents.filterNot { it.id in unread }) ?: return@map VisitorsPay.RulesUnavailable
                VisitorsPay.Known(found.associateBy { it.text("subjectId").orEmpty() }, read = answered && ids.indices.all { rows.source(it) == SourceAnswer.Server })
            },
    )
}.distinctUntilChanged()
