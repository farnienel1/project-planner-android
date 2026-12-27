package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.MemberDetailsHere
import us.projectplanner.android.rulebook.MemberDetailsRead
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.PersonForDetails
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.detailsKeptHere
import us.projectplanner.android.rulebook.memberDetailsCollection
import us.projectplanner.android.rulebook.memberDetailsPath
import us.projectplanner.android.rulebook.organizationDetailsPeople
import us.projectplanner.android.rulebook.organizationDetailsPerson
import us.projectplanner.android.rulebook.text

/*
 * What the open company keeps of the people whose own company is another one (RULEBOOK §11 "Everything but the email is per
 * company", 1.195.0): mobile number, photo, trade, start date, annual leave settings and Timesheets, on
 * `organizations/{orgId}/memberDetails/{uid}`. It is laid over a person once, where the people list, a one-off read of
 * somebody and the signed-in person are made (`organizationDetailsPerson`); nobody else is read, and nobody else changes.
 */

/** What the open company's records said last. [records]: by lower-case users id. */
internal data class MemberDetailsHeld(
    val records: Map<String, JsonObject> = emptyMap(),
    /** The server has answered, so somebody who is not in [records] has none. */
    val answered: Boolean = false,
    /** The read was refused or failed, and is being asked again. */
    val failed: Boolean = false,
    /** Nothing was heard from the server for some seconds. */
    val waited: Boolean = false,
    /** [failed], because the rulebook did not say where the records are. */
    val noRules: Boolean = false,
) {
    /** A record the phone holds counts as read, as every other document does; that there is none only the server says. */
    fun of(userId: String): MemberDetailsHere {
        val record = records[userId.trim().lowercase()]
        return when {
            failed -> MemberDetailsHere.Failed
            answered || record != null -> MemberDetailsHere(record, MemberDetailsRead.Loaded)
            waited -> MemberDetailsHere.Failed
            else -> MemberDetailsHere.Loading
        }
    }
}

/**
 * The live reads of the open company's `memberDetails`: [all] of them beside the people list ([OrganizationData]), or [one]
 * person's own. The first value comes at once ([MemberDetailsRead.Loading]), so no page waits. A read that failed is asked
 * again by the listener, and is not loaded until it answers.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class MemberDetailsSource(
    private val engine: RulebookEngine,
    private val listener: PlannedListener,
    private val organizationId: String,
    private val waitMs: Long = ComplianceData.OFFLINE_WAIT_MS,
) {
    val all: Flow<MemberDetailsHeld> = asked({ engine.memberDetailsCollection() }) { listener.listen(organizationId, listOf(PlannedQuery.All(it))) }

    fun one(userId: String): Flow<MemberDetailsHeld> = asked({ engine.memberDetailsPath(organizationId, userId)?.value }) { listener.listenDocument(it) }

    private fun asked(place: suspend () -> String?, read: (String) -> Flow<PlannedRows>): Flow<MemberDetailsHeld> =
        flowOf(Unit).mapLatestAgain(listener.retryAsks, { it == null }) { place() }
            // Without the rulebook's word for where they are nothing is read, and nothing is said of them.
            .flatMapLatest { at ->
                if (at == null) flowOf(MemberDetailsHeld(failed = true, noRules = true))
                else combine(read(at), flow { emit(false); delay(waitMs); emit(true) }) { rows, waited ->
                    val answered = rows.serverAnswered && rows.failedSources == 0
                    MemberDetailsHeld(
                        rows.documents.associate { it.id.lowercase() to it.data }, answered,
                        failed = rows.failedSources > 0 || rows.refused, waited = waited && !answered,
                    )
                }
            }
            .onStart { emit(MemberDetailsHeld()) }
            .distinctUntilChanged()
}

/** The key of a parsed person's row that says how far the read of their details here is; no such key: they are on the account. */
private const val DETAILS_HERE = "detailsHere"

/** What a row says of the person's leave and Timesheets while nothing of their details here is known: the reader's own defaults. */
private val UNKNOWN_UNTIL_LOADED = setOf("annualLeaveEnabled", "timesheetsEnabled")

/** How far the read of this person's details here is; null: they are on their account, as everybody's whose own company this is. */
val JsonObject.detailsHere: MemberDetailsRead?
    get() = text(DETAILS_HERE)?.let { token -> MemberDetailsRead.entries.firstOrNull { it.token == token } }

/** A parsed row ([person]) with how far the read of their details here is ([read]; null: not kept here, the same row). */
internal fun withDetailsRead(person: JsonObject, read: MemberDetailsRead?): JsonObject = when (read) {
    null -> person
    MemberDetailsRead.Loaded -> JsonObject(person + (DETAILS_HERE to JsonPrimitive(read.token)))
    // As web `withDetailsHere`: the reader gives a default for what is not there, and here it is not known.
    else -> JsonObject(person.filterKeys { it !in UNKNOWN_UNTIL_LOADED } + (DETAILS_HERE to JsonPrimitive(read.token)))
}

/** [withDetailsRead] for each of [people], by [reads] (their id to how far the read is). */
internal fun withDetailsReads(people: List<JsonObject>, reads: Map<String, MemberDetailsRead>): List<JsonObject> =
    if (reads.isEmpty()) people else people.map { withDetailsRead(it, reads[it.text("id")]) }

/** [people] with this company's details over those whose own company is another one ([PersonHere.visiting]). Null: no answer. */
internal suspend fun RulebookEngine.withMemberDetails(organizationId: String, people: List<PersonHere>, held: (String) -> MemberDetailsHere): List<PersonHere>? {
    val visiting = people.filter { it.visiting }
    // Not of an account that names no company, though it is opened as a visitor's.
    val kept = visiting.zip(detailsKeptHere(organizationId, visiting.map { homeOrganizationOf(it.document.data) }) ?: return null).filter { it.second }.map { it.first }
    if (kept.isEmpty()) return people
    val details = kept.map { held(it.document.id) }
    val asked = kept.zip(details) { person, read -> PersonForDetails(person.document.data, read, homeOrganizationOf(person.document.data) ?: JsonNull) }
    val laid = organizationDetailsPeople(organizationId, asked) ?: return null
    val here = kept.indices.associate { i -> kept[i].document.id to kept[i].copy(document = StoredDocument(kept[i].document.id, laid[i]), details = details[i].read) }
    return people.map { here[it.document.id] ?: it }
}

/** [user], the signed-in person as a company that is not their own has them, with its record of them ([details]). Null: no answer. */
internal suspend fun RulebookEngine.withDetailsHere(organizationId: String, user: JsonObject, details: MemberDetailsHere): JsonObject? =
    organizationDetailsPerson(organizationId, user, details, homeOrganizationOf(user) ?: JsonNull)

/** The signed-in person's `users/{uid}` as the session's company has them; [details]: how far the read of their details here is (null: on the account). */
data class OwnDocument(val user: JsonObject, val details: MemberDetailsRead?)

/**
 * The signed-in person's `users/{uid}`, live, as the session's company sees it ([sessionUserDocument]), in a company that is
 * not their own with its record of them laid over. The session's copy until it answers, and when there is no document or no
 * answer from the rulebook. In their own company nothing more is read.
 */
internal fun ownDocument(engine: RulebookEngine, listener: PlannedListener, session: Session): Flow<OwnDocument> {
    val account = listener.listenDocument("users/${session.uid}")
    return combine(account, ownDetails(engine, listener, session)) { rows, details ->
        val stored = rows.documents.firstOrNull()?.data
        val user = when {
            stored != null -> engine.sessionUserDocument(session, stored, details)
            details != null -> engine.withDetailsHere(session.organizationId, session.userDocument, details)
            else -> null
        }
        user?.let { OwnDocument(it, details?.read) } ?: session.ownDocument()
    }.onStart { emit(session.ownDocument()) }.distinctUntilChanged()
}

/**
 * What this company keeps of the signed-in person, live; null, and nothing is read, while their details are on their account.
 * Until it answers, what the session read when it opened.
 */
internal fun ownDetails(engine: RulebookEngine, listener: PlannedListener, session: Session): Flow<MemberDetailsHere?> =
    ownDetailsRead(engine, listener, session).map { it?.here }.distinctUntilChanged()

/**
 * [here]: what every page shows ([ownDetails]). [toCheck]: the same for the check of a change of the person's own leave, which is
 * never made with less than is known: what the session read when it opened stands whenever the live answer is not there, and a read
 * that has only taken long is still loading; [MemberDetailsRead.Failed] is one the server refused, or that failed. [noRules]: the
 * rulebook did not say where the record is.
 */
internal data class OwnDetailsRead(val here: MemberDetailsHere, val toCheck: MemberDetailsHere = here, val noRules: Boolean = false)

/** [ownDetails], with what a change of the person's own leave is checked with. */
internal fun ownDetailsRead(engine: RulebookEngine, listener: PlannedListener, session: Session): Flow<OwnDetailsRead?> {
    val opened = session.otherCompany?.details ?: return flowOf(null)
    val known = opened.takeIf { it.read == MemberDetailsRead.Loaded }
    return MemberDetailsSource(engine, listener, session.organizationId).one(session.uid).map { held ->
        val live = held.of(session.uid)
        val toCheck = if (live.read == MemberDetailsRead.Loaded) live else known ?: if (held.failed) MemberDetailsHere.Failed else MemberDetailsHere.Loading
        OwnDetailsRead(if (live.read == MemberDetailsRead.Loading && known != null) known else live, toCheck, held.noRules)
    }.distinctUntilChanged()
}

/** The session's own copy, with how far the read of the details was when it opened. */
internal fun Session.ownDocument() = OwnDocument(userDocument, otherCompany?.details?.read)
