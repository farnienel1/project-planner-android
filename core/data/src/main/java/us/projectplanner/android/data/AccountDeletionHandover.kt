package us.projectplanner.android.data

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.parseUsers
import us.projectplanner.android.rulebook.text

/** What passing Super Admin on from Delete my account came to, and what the page may offer now ([AccountHandingOver.check]). */
data class HandoverAnswer(val result: SuperAdminTransferResult, val start: DeletionStart?)

/** Choosing the next Super Admin on Delete my account, so its controller is tested with a fake. */
interface AccountHandingOver {
    /**
     * Passes Super Admin to [successorId], then looks up what the server has. [storedRoster]: as [SuperAdminTransferring.transfer].
     * [makeAdmin]: makes them an administrator first (Edit user's own change of user type), for somebody who is not one yet; when
     * that was not saved, Super Admin stays where it is.
     */
    suspend fun handOver(session: Session, storedRoster: List<JsonObject>, successorId: String, makeAdmin: (suspend () -> UserEditSave)? = null): HandoverAnswer

    /** What Delete my account offers for the company as the server has it now. Null: it could not be asked. */
    suspend fun check(session: Session, storedRoster: List<JsonObject>): DeletionStart?
}

/**
 * The hand-over a Super Admin needs before their account can go (parity A22; web `HandoverSuperAdminDialog`): the same
 * transfer as "Change Super Admin" ([SuperAdminTransfer]), then `accountDeletionPath` asked again about what is **on the
 * server**, never the phone's copy. A member picked in place of an administrator is made one first, as web's dialog does. Deleting is offered only from that answer, so an account never goes on the strength of
 * a transfer that is not known to have saved.
 */
class AccountDeletionHandover(
    private val engine: RulebookEngine,
    private val deleter: AccountDeleter,
    private val transfers: SuperAdminTransferring,
    private val reads: UserDeleteReads,
) : AccountHandingOver {
    override suspend fun handOver(
        session: Session, storedRoster: List<JsonObject>, successorId: String, makeAdmin: (suspend () -> UserEditSave)?,
    ): HandoverAnswer = withContext(NonCancellable) {
        val made = makeAdmin?.invoke()
        val result = made?.stopsTheHandover() ?: transfers.transfer(session, storedRoster, successorId)
        // Somebody made an administrator is one now, whatever came after it: the choices are looked up again.
        val nothingSent = made.let { it == null || it == UserEditSave.Offline } &&
            (result == SuperAdminTransferResult.Offline || result == SuperAdminTransferResult.RulesUnavailable)
        HandoverAnswer(result, if (nothingSent) null else check(session, storedRoster))
    }

    /** Null: they are an administrator, or may be; the transfer reads them again on the server before it writes anything. */
    private fun UserEditSave.stopsTheHandover(): SuperAdminTransferResult? = when (this) {
        is UserEditSave.Saved, is UserEditSave.SavedRowNotUpdated, UserEditSave.NothingToSave, UserEditSave.PendingSync -> null
        UserEditSave.Offline -> SuperAdminTransferResult.Offline
        UserEditSave.RulesUnavailable -> SuperAdminTransferResult.RulesUnavailable
        is UserEditSave.Refused -> SuperAdminTransferResult.Failed(message)
        is UserEditSave.Failed -> SuperAdminTransferResult.Failed(message)
    }

    override suspend fun check(session: Session, storedRoster: List<JsonObject>): DeletionStart? {
        val org = session.organizationId
        val company = (reads.document("organizations/$org") as? ServerRead.Found)?.value ?: return null
        val listed = (reads.query("users", equals = listOf("organizationId" to org)) as? ServerRead.Found)?.value ?: return null
        val own = listed.firstOrNull { it.id == session.uid } ?: return null
        val roster = engine.parseUsers(companyPeople(listed, storedRoster, org, session.uid), null, session.timeZone) ?: return null
        return deleter.start(
            uid = session.uid,
            viewer = roster.firstOrNull { it.text("id") == session.uid } ?: return null,
            viewerDocument = JsonObject(own.data + ("id" to JsonPrimitive(own.id))),
            roster = roster,
            organizationId = org,
            organizationName = session.organizationName,
            organization = company,
        ).takeIf { it != DeletionStart.RulesUnavailable }
    }
}
