package us.projectplanner.android.data

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.text

/** Whether the person picked was made an administrator on the way to Super Admin ([AccountHandingOver.handOver]'s `makeAdmin`). */
enum class MadeAdministrator {
    /** Not asked for, or it was not saved. */
    NO,
    YES,
    /** It was sent and no answer came back; Super Admin was then not sent. */
    NOT_KNOWN,
}

/**
 * What passing Super Admin on from Delete my account came to, and what the page may offer now ([AccountHandingOver.check]).
 * [administrator]: what the step before it left behind, whatever came of the rest.
 */
data class HandoverAnswer(val result: SuperAdminTransferResult, val start: DeletionStart?, val administrator: MadeAdministrator = MadeAdministrator.NO)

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
        val start = if (nothingSent) null else check(session, storedRoster)
        HandoverAnswer(result, start, made.administrator(listedNow = (start as? DeletionStart.Handover)?.change?.successors.orEmpty().any { it.id == successorId }))
    }

    /** What the first step left behind. A lost answer is settled by the server's own list, when that has them ([listedNow]). */
    private fun UserEditSave?.administrator(listedNow: Boolean): MadeAdministrator = when {
        this is UserEditSave.Saved || this is UserEditSave.SavedRowNotUpdated || this == UserEditSave.NothingToSave -> MadeAdministrator.YES
        // The user type is the first write of its save: with a part confirmed, that one is.
        this is UserEditSave.Failed && partly -> MadeAdministrator.YES
        this == UserEditSave.PendingSync || (this is UserEditSave.Failed && message == UserEditor.NOT_CONFIRMED) ->
            if (listedNow) MadeAdministrator.YES else MadeAdministrator.NOT_KNOWN
        else -> MadeAdministrator.NO
    }

    /** Null: they are an administrator, and Super Admin may pass on. The transfer reads them again on the server before it writes anything. */
    private fun UserEditSave.stopsTheHandover(): SuperAdminTransferResult? = when (this) {
        is UserEditSave.Saved, is UserEditSave.SavedRowNotUpdated, UserEditSave.NothingToSave -> null
        UserEditSave.PendingSync -> SuperAdminTransferResult.Failed(UserEditor.NOT_CONFIRMED)
        UserEditSave.Offline -> SuperAdminTransferResult.Offline
        UserEditSave.RulesUnavailable -> SuperAdminTransferResult.RulesUnavailable
        is UserEditSave.Refused -> SuperAdminTransferResult.Failed(message)
        is UserEditSave.Failed -> SuperAdminTransferResult.Failed(message)
    }

    override suspend fun check(session: Session, storedRoster: List<JsonObject>): DeletionStart? {
        val org = session.organizationId
        val company = (reads.document("organizations/$org") as? ServerRead.Found)?.value ?: return null
        val listed = (reads.query("users", equals = listOf("organizationId" to org)) as? ServerRead.Found)?.value ?: return null
        // The server's list has nobody whose own company is another one: their account is read by itself, and still names that company.
        val own = listed.firstOrNull { it.id == session.uid }?.data
            ?: (reads.document("users/${session.uid}") as? ServerRead.Found)?.value ?: return null
        val roster = engine.parseAccounts(companyPeople(listed, storedRoster, org, session.uid), session.timeZone) ?: return null
        return deleter.start(
            uid = session.uid,
            viewer = roster.firstOrNull { it.text("id") == session.uid } ?: return null,
            // An account that names no company says so: the open one is not put in its place.
            viewerDocument = JsonObject(mapOf("organizationId" to JsonPrimitive("")) + own + ("id" to JsonPrimitive(session.uid))),
            roster = roster,
            organizationId = org,
            organizationName = session.organizationName,
            organization = company,
        ).takeIf { it != DeletionStart.RulesUnavailable }
    }
}
