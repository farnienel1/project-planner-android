package us.projectplanner.android.data

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.TransactionResult
import us.projectplanner.android.data.write.TransactionWriter
import us.projectplanner.android.rulebook.PathWrite
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.SuperAdminQuestion
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.canChangeSuperAdmin
import us.projectplanner.android.rulebook.memberLineManagerPath
import us.projectplanner.android.rulebook.ownCompanyIsAnother
import us.projectplanner.android.rulebook.superAdminChangeQuestions
import us.projectplanner.android.rulebook.superAdminChangeSubtitle
import us.projectplanner.android.rulebook.superAdminPromotable
import us.projectplanner.android.rulebook.superAdminSuccessorEmptyMessage
import us.projectplanner.android.rulebook.superAdminSuccessors
import us.projectplanner.android.rulebook.superAdminTransferWrites
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.withOrganizationLineManagers
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Somebody who may take over as Super Admin. [name] is empty for a person with no name stored: their [email] stands in.
 * [question]: what is asked before it passes to them ([superAdminOffer] always gives it). [makeAdmin]: not an administrator
 * yet, so the same press makes them one first (Delete my account only).
 */
data class SuperAdminSuccessor(val id: String, val name: String, val email: String, val question: SuperAdminQuestion? = null, val makeAdmin: Boolean = false) {
    /** iOS `rosterDisplayName`. */
    val shownName: String get() = name.ifEmpty { email }
}

/**
 * "Change Super Admin" on the Super Admin's own page: who may take over, in the rulebook's order, or [emptyMessage]; [subtitle]
 * is the line under the button. [promotable]: who may be made an administrator and the Super Admin in one step
 * (`superAdminPromotable`), on Delete my account only; empty everywhere else.
 */
data class SuperAdminChange(
    val successors: List<SuperAdminSuccessor>, val emptyMessage: String, val subtitle: String, val promotable: List<SuperAdminSuccessor> = emptyList(),
)

/** What came of [SuperAdminTransferring.transfer]. */
sealed interface SuperAdminTransferResult {
    data object Changed : SuperAdminTransferResult

    data object Offline : SuperAdminTransferResult

    /** The rulebook did not answer: nothing was changed. */
    data object RulesUnavailable : SuperAdminTransferResult

    /** The rulebook refused it (`superAdminTransferWrites` answered null: a ghost, or an account that names no company): nothing was changed. */
    data object Refused : SuperAdminTransferResult

    /** The person asking is no longer the Super Admin. */
    data object NoLongerSuperAdmin : SuperAdminTransferResult

    /** The person chosen may no longer take over. */
    data object NoLongerASuccessor : SuperAdminTransferResult

    /** It was sent, no answer came back and the server could not be asked afterwards: it may have been passed on. */
    data object Unconfirmed : SuperAdminTransferResult

    /** The server refused it, or it was never sent: nothing was changed. */
    data class Failed(val message: String) : SuperAdminTransferResult
}

/** Passing Super Admin on, so its controller is tested with a fake. */
interface SuperAdminTransferring {
    /** [storedRoster]: everyone on the company's roster as the page that asks holds it ([EditUserState.Ready.storedRoster], [StoredRoster.people]). */
    suspend fun transfer(session: Session, storedRoster: List<JsonObject>, successorId: String): SuperAdminTransferResult
}

/**
 * Everybody once: [listed], the server's list of [organizationId]'s people, and those of [storedRoster] whose account names
 * another company, or none, who are not in it. The signed-in person ([signedInUserId]) is one of them too when their own company
 * is another one: their row is their session's copy, which names the open company (1.191.0). Whose account names no company is on
 * the rows of [storedRoster]; everyone listed was asked for by this company's id, so theirs names it.
 */
internal fun companyPeople(listed: List<StoredDocument>, storedRoster: List<JsonObject>, organizationId: String, signedInUserId: String): List<StoredDocument> {
    val here = listed.map { it.id }.toSet()
    return listed.map { it.copy(data = namingNoCompany(it.data, none = false)) } +
        storedRoster.filter { row -> row.text("id") !in here && (row.text("organizationId") != organizationId || row.text("id") == signedInUserId) }
            .mapNotNull { row -> row.text("id")?.let { StoredDocument(it, row) } }
}

/** The rule's people as the page lists them, each with its question (`superAdminChangeQuestion`); null when one has no id or no question. */
internal suspend fun successorsOf(engine: RulebookEngine, rows: List<JsonObject>, makeAdmin: Boolean = false): List<SuperAdminSuccessor>? {
    val questions = engine.superAdminChangeQuestions(rows, makeAdmin) ?: return null
    return rows.mapIndexed { i, row ->
        SuperAdminSuccessor(row.text("id") ?: return null, row.text("displayName")?.trim().orEmpty(), row.text("email").orEmpty(), questions[i], makeAdmin)
    }
}

/** The outcome of asking whether "Change Super Admin" shows: [change] null when it does not. */
internal class SuperAdminOffer(val change: SuperAdminChange?)

/**
 * "Change Super Admin" on [target]'s page for [viewer]: `canChangeSuperAdmin`, then `superAdminSuccessors` over [roster], every
 * account as read (`parseUserDocument`, whose rows say who is a ghost, and whose account names no company), the people list first
 * ([peopleListFirst]): nobody whose own company is not [organizationId], the open one, nobody whose account names none, and never
 * a ghost. [withMembers]: `superAdminPromotable` over the same people too, for Delete my account. Null: no answer.
 */
internal suspend fun superAdminOffer(
    engine: RulebookEngine, viewer: JsonObject, target: JsonObject, creatorUserId: String?, roster: List<JsonObject>, organizationId: String,
    withMembers: Boolean = false,
): SuperAdminOffer? {
    if (!(engine.canChangeSuperAdmin(viewer, target, creatorUserId, organizationId) ?: return null)) return SuperAdminOffer(null)
    val people = engine.peopleListFirst(roster) ?: return null
    val me = viewer.text("id").orEmpty()
    val rows = engine.superAdminSuccessors(people, me, organizationId) ?: return null
    val members = if (withMembers) engine.superAdminPromotable(people, me, organizationId) ?: return null else emptyList()
    return SuperAdminOffer(SuperAdminChange(
        successorsOf(engine, rows) ?: return null, engine.superAdminSuccessorEmptyMessage() ?: return null, engine.superAdminChangeSubtitle() ?: return null,
        promotable = successorsOf(engine, members, makeAdmin = true) ?: return null,
    ))
}

/**
 * Change Super Admin (parity A56; RULEBOOK §11; iOS `UserStore.transferSuperAdmin`). Online only, and one transaction,
 * which Firestore never keeps on the phone to send later: a batch could land after somebody else was chosen on another
 * phone, and the company would have two. Inside it the organisation (its creator), the person passing it on, the person
 * chosen and everybody else the rule writes are read again, and `canChangeSuperAdmin`, `superAdminSuccessors` and
 * `superAdminTransferWrites` are asked about what was read. The rest of the roster is the server's list from just before;
 * a person at home in another company, or whose account names none, is not in that list, so theirs is the page's own copy
 * ([companyPeople]). Asked from Edit user and from Delete my account ([AccountDeletionHandover]).
 */
class SuperAdminTransfer(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val reads: UserDeleteReads,
    private val connection: StateFlow<Boolean>,
) : SuperAdminTransferring {
    override suspend fun transfer(session: Session, storedRoster: List<JsonObject>, successorId: String): SuperAdminTransferResult =
        withContext(NonCancellable) { perform(session, storedRoster, successorId) }

    private suspend fun perform(session: Session, storedRoster: List<JsonObject>, successorId: String): SuperAdminTransferResult {
        if (!connection.value) return SuperAdminTransferResult.Offline
        val org = session.organizationId
        val listed = when (val read = reads.query(USERS, equals = listOf(ORGANIZATION_ID to org))) {
            is ServerRead.Found -> read.value
            is ServerRead.Failed -> return SuperAdminTransferResult.Failed(read.message)
        }
        val people = companyPeople(listed, storedRoster, org, session.uid)
        // True once a run got as far as its writes: a lost answer may then be a transfer that landed.
        val sent = AtomicBoolean(false)
        // True while the record of the person chosen is being read, and after that read was refused.
        val choosing = AtomicBoolean(false)
        val result = writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) {
            val company = read("$ORGANIZATIONS/$org") ?: return@transaction SuperAdminTransferResult.Failed(NOT_FOUND)
            // Firestore runs this again when the answer to the first run was lost.
            if (sent.get() && company.text(CREATOR) == successorId) return@transaction SuperAdminTransferResult.Changed
            val fresh = LinkedHashMap<String, JsonObject?>()
            fresh[session.uid] = account(session.uid)?.let { withLineManagerHere(org, StoredDocument(session.uid, it)) }
            choosing.set(true)
            fresh[successorId] = account(successorId)
            choosing.set(false)
            pass(session, people, fresh, company.text(CREATOR), successorId) { sent.set(true) }
        }
        return when (result) {
            is TransactionResult.Committed -> result.value
            TransactionResult.RulesUnavailable -> SuperAdminTransferResult.RulesUnavailable
            TransactionResult.NotAllowed -> SuperAdminTransferResult.Failed(NOT_ALLOWED)
            is TransactionResult.Failed -> when {
                // A deleted person's record is refused, not missing. Only theirs: any other refusal is said as it is.
                choosing.get() && result.code == PERMISSION_DENIED -> SuperAdminTransferResult.NoLongerASuccessor
                !sent.get() -> SuperAdminTransferResult.Failed(result.message)
                else -> afterwards(org, successorId, result)
            }
        }
    }

    /** The account of [id] as it is now, saying whether it names no company (1.197.0); null when there is none. */
    private suspend fun TransactionWriter.account(id: String): JsonObject? {
        val stored = read("$USERS/$id") ?: return null
        return namingNoCompany(stored, none = (engine.accountsNamingNoCompany(listOf(StoredDocument(id, stored))) ?: noAnswer()).isNotEmpty())
    }

    /**
     * [person]'s account with this company's line manager in place of their own company's, when that is another one: the rule
     * leaves whoever passes Super Admin on approving their own leave and timesheets only when they have no line manager here.
     * Their record here is read in the transaction, so one that cannot be read ends it as the creator does: nothing changes.
     */
    private suspend fun TransactionWriter.withLineManagerHere(org: String, person: StoredDocument): JsonObject {
        if (!(engine.ownCompanyIsAnother(org, homeOrganizationOf(person.data)) ?: noAnswer())) return person.data
        val record = read(engine.memberLineManagerPath(org, person.id) ?: noAnswer())
        return (engine.withOrganizationLineManagers(listOf(person), org, listOfNotNull(record?.let { StoredDocument(person.id, it) })) ?: noAnswer()).single().data
    }

    /** The transaction gave up after sending: what the server has now says whether it landed. */
    private suspend fun afterwards(org: String, successorId: String, result: TransactionResult.Failed): SuperAdminTransferResult =
        when (val read = reads.document("$ORGANIZATIONS/$org")) {
            is ServerRead.Found -> if (read.value?.text(CREATOR) == successorId) SuperAdminTransferResult.Changed else SuperAdminTransferResult.Failed(result.message)
            is ServerRead.Failed -> if (result.code == PERMISSION_DENIED) SuperAdminTransferResult.Failed(result.message) else SuperAdminTransferResult.Unconfirmed
        }

    /** One run of the transaction, from the records read in it ([fresh]): the rules, then the writes ([sending] first). */
    private suspend fun TransactionWriter.pass(
        session: Session, people: List<StoredDocument>, fresh: MutableMap<String, JsonObject?>, creatorUserId: String?, successorId: String, sending: () -> Unit,
    ): SuperAdminTransferResult {
        val org = session.organizationId
        val known = people.mapTo(HashSet()) { it.id }
        suspend fun readAgain(ids: Collection<String>) = ids.filter { it !in fresh }.onEach { fresh[it] = account(it) }.isNotEmpty()
        while (true) {
            // As read in here where they were, and those who were not listed: somebody can have come into the company since.
            val now = people.mapNotNull { row -> if (row.id in fresh) fresh[row.id]?.let { StoredDocument(row.id, it) } else row } +
                fresh.filterKeys { it !in known }.mapNotNull { (id, account) -> account?.let { StoredDocument(id, it) } }
            val stored = now.map { JsonObject(it.data + ("id" to JsonPrimitive(it.id))) }
            val me = stored.firstOrNull { it.text("id") == session.uid } ?: return SuperAdminTransferResult.NoLongerSuperAdmin
            val roster = engine.parseAccounts(now, session.timeZone) ?: noAnswer()
            val change = (superAdminOffer(engine, me, me, creatorUserId, roster, org) ?: noAnswer()).change ?: return SuperAdminTransferResult.NoLongerSuperAdmin
            if (change.successors.none { it.id == successorId }) return SuperAdminTransferResult.NoLongerASuccessor
            // Each once, with the company their account names: the account of somebody of another company is that company's (1.191.0),
            // and of one that names none only the one who passes it on writes their own (1.197.0).
            val rows = stored.map { JsonObject(it + ("homeOrganizationId" to (homeOrganizationOf(it) ?: JsonNull))) }
            val writes = (engine.superAdminTransferWrites(org, session.uid, successorId, creatorUserId, rows) ?: noAnswer()).value ?: return SuperAdminTransferResult.Refused
            // Somebody the rule writes who was not read here yet: read them, and ask again.
            if (readAgain(writes.filter { it.kind == PROFILE }.map { it.path.removePrefix("$USERS/") })) continue
            sending()
            writes.forEach { write(org, it) }
            return SuperAdminTransferResult.Changed
        }
    }

    /** One of the rule's writes, each kind as iOS writes it. */
    private fun TransactionWriter.write(org: String, write: PathWrite) = when (write.kind) {
        "organization" -> update(write.path, RulebookWrite(write.fields), withMetadata = false, serverTimeFields = listOf(UPDATED_AT))
        PROFILE -> update(write.path, RulebookWrite(write.fields), withMetadata = true)
        // Nobody may read another person's membership: a merge-set of the nested flags, made when missing, as iOS.
        "membership" -> setMerge(write.path, membership(org, write.fields), withMetadata = false, serverTimeFields = listOf(UPDATED_AT))
        else -> noAnswer()
    }

    /** The rule's dotted `permissions.x` keys as the nested map a merge-set needs. */
    private fun membership(org: String, fields: JsonObject): JsonObject {
        val (nested, flat) = fields.entries.partition { it.key.startsWith(PERMISSIONS) }
        return JsonObject(
            flat.associate { it.key to it.value } +
                (ORGANIZATION_ID to JsonPrimitive(org)) +
                ("permissions" to JsonObject(nested.associate { it.key.removePrefix(PERMISSIONS) to it.value })),
        )
    }

    private companion object {
        const val ORGANIZATIONS = "organizations"
        const val USERS = "users"
        const val ORGANIZATION_ID = "organizationId"
        const val CREATOR = "creatorUserId"
        const val PROFILE = "userProfile"
        const val PERMISSIONS = "permissions."
        const val UPDATED_AT = "updatedAt"
        const val PERMISSION_DENIED = "permission-denied"
        const val NOT_ALLOWED = "This change can't be saved."
        const val NOT_FOUND = "The organisation was not found."
    }
}
