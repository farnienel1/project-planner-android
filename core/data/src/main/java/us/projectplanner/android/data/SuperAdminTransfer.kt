package us.projectplanner.android.data

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.write.BatchWrite
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.canChangeSuperAdmin
import us.projectplanner.android.rulebook.parseUsers
import us.projectplanner.android.rulebook.rosterPeople
import us.projectplanner.android.rulebook.superAdminSuccessorEmptyMessage
import us.projectplanner.android.rulebook.superAdminSuccessors
import us.projectplanner.android.rulebook.superAdminTransferWrites
import us.projectplanner.android.rulebook.text

/** Somebody who may take over as Super Admin. [name] is empty for a person with no name stored: their [email] stands in. */
data class SuperAdminSuccessor(val id: String, val name: String, val email: String) {
    /** iOS `rosterDisplayName`. */
    val shownName: String get() = name.ifEmpty { email }
}

/** "Change Super Admin" on the Super Admin's own page: who may take over, in the rulebook's order, or [emptyMessage]. */
data class SuperAdminChange(val successors: List<SuperAdminSuccessor>, val emptyMessage: String)

/** What came of [SuperAdminTransferring.transfer]. */
sealed interface SuperAdminTransferResult {
    data object Changed : SuperAdminTransferResult

    data object Offline : SuperAdminTransferResult

    /** The rulebook did not answer: nothing was changed. */
    data object RulesUnavailable : SuperAdminTransferResult

    /** The person asking is no longer the Super Admin. */
    data object NoLongerSuperAdmin : SuperAdminTransferResult

    /** The person chosen may no longer take over. */
    data object NoLongerASuccessor : SuperAdminTransferResult

    /** The server refused it, or did not answer: nothing was changed. */
    data class Failed(val message: String) : SuperAdminTransferResult
}

/** Passing Super Admin on, so its controller is tested with a fake. */
interface SuperAdminTransferring {
    suspend fun transfer(session: Session, loaded: EditUserState.Ready, successorId: String): SuperAdminTransferResult
}

/** The rule's people as the page lists them; null when one has no id. */
internal fun successorsOf(rows: List<JsonObject>): List<SuperAdminSuccessor>? = rows.map { row ->
    SuperAdminSuccessor(row.text("id") ?: return null, row.text("displayName")?.trim().orEmpty(), row.text("email").orEmpty())
}

/** The outcome of asking whether "Change Super Admin" shows: [change] null when it does not. */
internal class SuperAdminOffer(val change: SuperAdminChange?)

/**
 * "Change Super Admin" on [target]'s page for [viewer]: `canChangeSuperAdmin`, then `superAdminSuccessors` over [roster] as
 * read (`parseUserDocument`), folded here (`rosterPeople`). Null: no answer.
 */
internal suspend fun superAdminOffer(engine: RulebookEngine, viewer: JsonObject, target: JsonObject, creatorUserId: String?, roster: List<JsonObject>): SuperAdminOffer? {
    if (!(engine.canChangeSuperAdmin(viewer, target, creatorUserId) ?: return null)) return SuperAdminOffer(null)
    val people = engine.rosterPeople(roster)?.people ?: return null
    val rows = engine.superAdminSuccessors(people, viewer.text("id").orEmpty()) ?: return null
    return SuperAdminOffer(SuperAdminChange(successorsOf(rows) ?: return null, engine.superAdminSuccessorEmptyMessage() ?: return null))
}

/**
 * Change Super Admin (parity A56; RULEBOOK §11; iOS `UserStore.transferSuperAdmin`). Online only. The organisation (its
 * creator) and every users document of it are read again from the server, `canChangeSuperAdmin` and `superAdminSuccessors`
 * are asked again of those, then `superAdminTransferWrites` goes as one batch, each kind written as iOS writes it. A person
 * at home in another company is not in that read, so their document is the page's own copy ([EditUserState.Ready.storedRoster]).
 */
class SuperAdminTransfer(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val reads: UserDeleteReads,
    private val connection: StateFlow<Boolean>,
) : SuperAdminTransferring {
    override suspend fun transfer(session: Session, loaded: EditUserState.Ready, successorId: String): SuperAdminTransferResult =
        withContext(NonCancellable) { perform(session, loaded, successorId) }

    private suspend fun perform(session: Session, loaded: EditUserState.Ready, successorId: String): SuperAdminTransferResult {
        if (!connection.value) return SuperAdminTransferResult.Offline
        val rules = SuperAdminTransferResult.RulesUnavailable
        val org = session.organizationId
        val creatorUserId = when (val read = reads.document("$ORGANIZATIONS/$org")) {
            is ServerRead.Found -> (read.value ?: return SuperAdminTransferResult.Failed(NOT_FOUND)).text("creatorUserId")
            is ServerRead.Failed -> return SuperAdminTransferResult.Failed(read.message)
        }
        val listed = when (val read = reads.query(USERS, equals = listOf(ORGANIZATION_ID to org))) {
            is ServerRead.Found -> read.value
            is ServerRead.Failed -> return SuperAdminTransferResult.Failed(read.message)
        }
        val here = listed.map { it.id }.toSet()
        val visiting = loaded.storedRoster.filter { row -> row.text("id") !in here && row.text(ORGANIZATION_ID) != org }
            .mapNotNull { row -> row.text("id")?.let { StoredDocument(it, row) } }
        val stored = (listed + visiting).map { JsonObject(it.data + ("id" to JsonPrimitive(it.id))) }

        val me = stored.firstOrNull { it.text("id") == session.uid } ?: return SuperAdminTransferResult.NoLongerSuperAdmin
        val roster = engine.parseUsers(listed + visiting, null, session.timeZone) ?: return rules
        val change = (superAdminOffer(engine, me, me, creatorUserId, roster) ?: return rules).change ?: return SuperAdminTransferResult.NoLongerSuperAdmin
        if (change.successors.none { it.id == successorId }) return SuperAdminTransferResult.NoLongerASuccessor

        val writes = engine.superAdminTransferWrites(org, session.uid, successorId, creatorUserId, stored) ?: return rules
        val ops = writes.map { w ->
            when (w.kind) {
                "organization" -> BatchWrite.UpdateDocument(w.path, RulebookWrite(w.fields), withMetadata = false, serverTimeFields = listOf(UPDATED_AT))
                "userProfile" -> BatchWrite.UpdateDocument(w.path, RulebookWrite(w.fields), withMetadata = true)
                // Nobody may read another person's membership: a merge-set of the nested flags, made when missing, as iOS.
                "membership" -> BatchWrite.SetDocument(w.path, membership(org, w.fields), withMetadata = false, merge = true, serverTimeFields = listOf(UPDATED_AT))
                else -> return rules
            }
        }
        return when (val result = writer.batch(ops, session.uid, SyncWriteTrigger.USER_ACTION)) {
            WriteResult.Saved, WriteResult.NothingToWrite -> SuperAdminTransferResult.Changed
            WriteResult.PendingSync -> SuperAdminTransferResult.Failed(UserEditor.NOT_CONFIRMED)
            WriteResult.RulesUnavailable -> rules
            WriteResult.NotAllowed -> SuperAdminTransferResult.Failed(NOT_ALLOWED)
            is WriteResult.Refused -> SuperAdminTransferResult.Failed(result.message)
            is WriteResult.Failed -> SuperAdminTransferResult.Failed(result.message)
        }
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
        const val PERMISSIONS = "permissions."
        const val UPDATED_AT = "updatedAt"
        const val NOT_ALLOWED = "This change can't be saved."
        const val NOT_FOUND = "The organisation was not found."
    }
}
