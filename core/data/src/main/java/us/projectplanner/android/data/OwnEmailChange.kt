package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.write.BatchWrite
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SelfEmailChangeAction
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.newEmailRefusal
import us.projectplanner.android.rulebook.organizationIdFromValue
import us.projectplanner.android.rulebook.parseUserEmailClaim
import us.projectplanner.android.rulebook.selfEmailChangeAction
import us.projectplanner.android.rulebook.selfEmailChangeSentMessage
import us.projectplanner.android.rulebook.signInEmailSyncWrites
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import kotlin.coroutines.cancellation.CancellationException

/**
 * The new sign-in address each account asked for on this phone, until the person's record has it (iOS `UserDefaults`
 * `pending_signin_email_{uid}`). It outlives a sign-out: the person signs in with the new address next. Phone only.
 */
interface PendingSignInEmail {
    fun get(uid: String): String?
    fun set(uid: String, email: String)
    fun clear(uid: String)
}

/** The Firebase account behind a sign-in address ([AuthRepository]; a fake in the tests). */
interface SignInEmailAccount {
    /** Firebase's email to [email] with the link that makes it the sign-in address of [uid], who must be signed in now. */
    suspend fun askNewEmail(uid: String, email: String): AuthResult

    /** [uid] as Firebase has them now, with a new ID token that carries it; null when they are not signed in. Throws when Firebase cannot be asked. */
    suspend fun refreshed(uid: String): SignedInUser?
}

/** What asking for another sign-in address came to. Only [Sent] sent anything. */
sealed interface OwnEmailRequest {
    /** The same address, or none typed. */
    data object Unchanged : OwnEmailRequest

    /** The link is on its way; [message] is `selfEmailChangeSentMessage`. */
    data class Sent(val message: String) : OwnEmailRequest

    /** The rulebook's words, or Firebase's as the sign-in and password pages say them. */
    data class Refused(val message: String) : OwnEmailRequest
    data object Offline : OwnEmailRequest
    data object RulesUnavailable : OwnEmailRequest
}

/** Edit user's view of [OwnEmailChange]. */
fun interface OwnEmailAsking {
    suspend fun ask(session: Session, storedEmail: String, typed: String): OwnEmailRequest
}

/**
 * A person's own sign-in email (parity A56, RULEBOOK §14, §16; iOS `UserStore.updateUserIdentityProfile`,
 * `FirebaseBackend.sendVerifyBeforeUpdateEmail` and `syncSignedInEmailToProfileIfNeeded`), in two steps:
 *
 * 1. [ask], from Save on their own page: `selfEmailChangeAction` says whether Firebase is asked to have the new address
 *    confirmed, and `newEmailRefusal` that nobody else in the company has it (1.186.0). No document changes for it.
 * 2. [follow], once they have confirmed it and signed in with it: `signInEmailSyncWrites` moves their record and the
 *    company's claim, in one batch. As on the iPhone only when this phone asked for that very address, so an address an
 *    administrator typed for them is never undone; the website does it whenever the two differ (known issue #1431).
 *
 * No address is ever logged.
 */
class OwnEmailChange(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val reads: UserDeleteReads,
    private val account: SignInEmailAccount,
    private val pending: PendingSignInEmail,
) : OwnEmailAsking {
    override suspend fun ask(session: Session, storedEmail: String, typed: String): OwnEmailRequest {
        when (engine.selfEmailChangeAction(storedEmail, typed)) {
            null -> return OwnEmailRequest.RulesUnavailable
            SelfEmailChangeAction.UNCHANGED -> return OwnEmailRequest.Unchanged
            SelfEmailChangeAction.INVALID -> return engine.textConstant("SELF_EMAIL_INVALID_MESSAGE")?.let { OwnEmailRequest.Refused(it) } ?: OwnEmailRequest.RulesUnavailable
            SelfEmailChangeAction.VERIFY_BEFORE_UPDATE -> Unit
        }
        val address = typed.asAddress()
        val refusal = refusal(session, storedEmail, address) ?: return OwnEmailRequest.RulesUnavailable
        refusal.value?.let { return OwnEmailRequest.Refused(it) }
        // The words come first: with none to say, nothing is sent.
        val told = engine.selfEmailChangeSentMessage(address) ?: return OwnEmailRequest.RulesUnavailable
        // A page closed meanwhile does not part the email from this phone's note of it.
        return withContext(NonCancellable) {
            when (val sent = account.askNewEmail(session.uid, address)) {
                AuthResult.Done -> {
                    pending.set(session.uid, address)
                    OwnEmailRequest.Sent(told)
                }
                AuthResult.Offline -> OwnEmailRequest.Offline
                is AuthResult.Failed -> OwnEmailRequest.Refused(sent.message)
            }
        }
    }

    /** Why [address] may not be theirs (web `ownNewEmailRefusal`): one email belongs to one user of a company. Null: no rulebook answer. */
    private suspend fun refusal(session: Session, storedEmail: String, address: String): Answered<String>? {
        val name = storedTexts(session.user, listOf("firstName", "surname"))
        fun identity(email: String) = JsonObject(mapOf("firstName" to JsonPrimitive(""), "surname" to JsonPrimitive("")) + name + ("email" to JsonPrimitive(email)))
        val person = JsonObject(mapOf(
            "id" to JsonPrimitive(session.uid), "formerUserIds" to (session.user["formerUserIds"] ?: JsonNull),
            "accountName" to JsonObject(storedTexts(session.userDocument, NAME_FIELDS)),
        ))
        val onAddress = whoIsOn(engine, writer, reads, session.organizationId, address, session.uid) ?: return null
        return engine.newEmailRefusal(JsonObject(mapOf("person" to person, "before" to identity(storedEmail), "next" to identity(address)) + onAddress))
    }

    /** [follow] at launch with an account signed in and on every sign-in, in the background: no page waits for it. */
    fun start(scope: CoroutineScope, users: Flow<SignedInUser?>): Job = scope.launch {
        users.distinctUntilChanged().collectLatest { user -> if (user != null) follow(user) }
    }

    /**
     * Moves the record of [user] to the address they signed in with, when they asked for it on this phone. What could not be
     * read, refreshed or written is tried again at the next launch or sign-in (iOS `SIGN_IN_EMAIL_SYNC_SKIPPED`).
     */
    suspend fun follow(user: SignedInUser) {
        val asked = pending.get(user.uid)?.ifBlank { null } ?: return
        if (user.email.orEmpty().asAddress() != asked) return
        val done = try {
            moved(user.uid, asked)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
        if (done) pending.clear(user.uid)
    }

    /** True once the record has the address: written now, or there already. */
    private suspend fun moved(uid: String, asked: String): Boolean {
        // The security rules read the address, and that it is confirmed, from the ID token (web `syncSignInEmail`).
        val now = account.refreshed(uid)?.takeIf { it.email.orEmpty().asAddress() == asked } ?: return false
        val record = (reads.document("users/$uid") as? ServerRead.Found)?.value ?: return false
        // A record can name its company as a path or a reference, as at sign-in ([SessionRepository]).
        val company = engine.organizationIdFromValue(record["organizationId"] ?: JsonNull) ?: return false
        val answer = engine.signInEmailSyncWrites(uid, company.ifEmpty { null }, record.text("email").orEmpty(), asked, now.emailVerified) ?: return false
        // Nothing to write: the record has it, or the address is not confirmed yet, and then it waits.
        val plan = answer.value ?: return now.emailVerified
        val ops = mutableListOf<BatchWrite>(BatchWrite.UpdateDocument("users/$uid", RulebookWrite(plan.userFields), withMetadata = true))
        // The claim is the rule's whole document: whose it is, and nothing else.
        val path = plan.claimPath
        val fields = plan.claimFields
        if (path != null && fields != null) ops += BatchWrite.SetDocument(path, fields, withMetadata = false)
        val old = plan.oldClaimPath
        if (old != null && (isOwnClaim(old, uid) ?: return false)) ops += BatchWrite.DeleteDocument(old)
        // The second half of what they asked for on this phone, not a write of the launch's own (RULEBOOK §1).
        return writer.batch(ops, uid, SyncWriteTrigger.OFFLINE_REPLAY) == WriteResult.Saved
    }

    /** The old address' claim is [uid]'s, so it goes (`signInEmailSyncWrites`: the app checks whose first). Null: not known now. */
    private suspend fun isOwnClaim(path: String, uid: String): Boolean? = when (val read = reads.document(path)) {
        is ServerRead.Found -> engine.parseUserEmailClaim(read.value)?.let { it.value == uid }
        is ServerRead.Failed -> if (read.refused) false else null
    }

    private fun String.asAddress() = trim().lowercase()
}
