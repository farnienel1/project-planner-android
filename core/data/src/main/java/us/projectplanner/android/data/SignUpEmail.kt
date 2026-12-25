package us.projectplanner.android.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.documentInstantsMs
import us.projectplanner.android.rulebook.invitationListConstraints
import us.projectplanner.android.rulebook.invitationReadErrorIsSkippable
import us.projectplanner.android.rulebook.pickOpenInvitation
import us.projectplanner.android.rulebook.resendNoOpenInvitationMessage
import us.projectplanner.android.rulebook.staffAccountRoleOf
import us.projectplanner.android.rulebook.text
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/** What came of "Resend sign-up email" ([SignUpEmailResending]). */
sealed interface SignUpEmailResult {
    data object Sent : SignUpEmailResult
    data object Offline : SignUpEmailResult

    /** No rulebook answer: "Couldn't load the rules — try again". Nothing sent. */
    data object RulesUnavailable : SignUpEmailResult

    /** They have no invitation to send again: [message] is `RESEND_NO_OPEN_INVITATION_MESSAGE`. */
    data class NoInvitation(val message: String) : SignUpEmailResult

    /** Their invitations could not be read, or the email did not go: [why] in plain words, without its full stop. */
    data class NotSent(val why: String) : SignUpEmailResult

    /** The email service did not confirm the send ([INVITE_EMAIL_UNCONFIRMED]): the email may be on its way. */
    data object Unconfirmed : SignUpEmailResult
}

fun interface SignUpEmailResending {
    /**
     * Sends the sign-up email of the person on [email] again. [passedOn]: called before the answer comes back when somebody
     * who asked later gets this same answer: it is theirs to tell.
     */
    suspend fun resendSignUpEmail(session: Session, email: String, passedOn: () -> Unit): SignUpEmailResult
}

/**
 * "Resend sign-up email" for somebody who has not set a password (P694, RULEBOOK §11 "Sending the sign-up email again"),
 * as web `resendInvitationEmail` (`lib/orgSetup/resendInvitation.ts`): their open invitation goes out again and nothing is
 * written, so the link of the first email keeps working. The iPhone writes a new invitation each time.
 *
 * Which invitations are read is `invitationListConstraints` (a refused query is skipped, `invitationReadErrorIsSkippable`),
 * from the server; which one goes is `pickOpenInvitation`, given `createdAt` in milliseconds (`documentInstantMs`). [send] is
 * Add user's own set-up email ([UserAdding.resendSetupEmail]): the server takes the name and the level from the invitation.
 */
class SignUpEmailResender(
    private val engine: RulebookEngine,
    private val reads: UserDeleteReads,
    private val send: suspend (UnsentInvite) -> String?,
    private val connection: StateFlow<Boolean>,
) : SignUpEmailResending {
    /** A sign-up email on its way, who else asked for it meanwhile (in turn), and its answer once it has come. */
    private class OnItsWay(val passedOn: () -> Unit) {
        val waiting = CopyOnWriteArrayList<() -> Unit>()
        val answer = CompletableDeferred<SignUpEmailResult>()

        /** All who get [result] but the last to ask hear that it is passed on, before any of them has it. */
        fun answered(result: SignUpEmailResult) {
            (listOf(passedOn) + waiting).dropLast(1).forEach { it() }
            answer.complete(result)
        }
    }

    /** The emails on their way, by organisation and address. */
    private val onTheirWay = ConcurrentHashMap<Pair<String, String>, OnItsWay>()

    /**
     * One at a time for each address in an organisation, as [UserAdder.giveAppAccess]: Manage users and Edit user both offer
     * it, and a page may be left and opened again while one is on its way. Asked again meanwhile, the answer is that one's.
     * Called on the main thread, as every view model does.
     */
    override suspend fun resendSignUpEmail(session: Session, email: String, passedOn: () -> Unit): SignUpEmailResult {
        if (!connection.value) return SignUpEmailResult.Offline
        val address = email.trim()
        val key = session.organizationId to address.lowercase()
        val mine = OnItsWay(passedOn)
        onTheirWay.putIfAbsent(key, mine)?.let { before ->
            before.waiting += passedOn
            return try { before.answer.await() } finally { before.waiting -= passedOn }
        }
        try {
            return sendAgain(session, address).also(mine::answered)
        } catch (e: Throwable) {
            mine.answer.completeExceptionally(e)
            throw e
        } finally {
            onTheirWay.remove(key, mine)
        }
    }

    private suspend fun sendAgain(session: Session, address: String): SignUpEmailResult {
        val rules = SignUpEmailResult.RulesUnavailable
        val role = engine.staffAccountRoleOf(session.userDocument) ?: return rules
        val managesOperatives = UserDeleter.actorManagesOperatives(engine, session, role) ?: return rules
        val senders = listOfNotNull(session.uid, session.email, session.user.text("email")).map(String::trim).filter(String::isNotEmpty).distinct()
        val queries = engine.invitationListConstraints(session.organizationId, address, senders, managesOperatives) ?: return rules
        val found = LinkedHashMap<String, StoredDocument>()
        for (equals in queries) {
            if (equals.isEmpty()) continue
            when (val read = reads.query(INVITATIONS, equals = equals)) {
                is ServerRead.Found -> read.value.forEach { found[it.id] = it }
                is ServerRead.Failed -> {
                    val skip = engine.invitationReadErrorIsSkippable(read.code) ?: return rules
                    if (!skip) return notSent(read.message)
                }
            }
        }
        val picked = engine.pickOpenInvitation(createdAtInMs(found.values.toList()) ?: return rules) ?: return rules
        val invitation = picked.value ?: return SignUpEmailResult.NoInvitation(engine.resendNoOpenInvitationMessage() ?: return rules)
        return when (val problem = send(UnsentInvite(session.organizationId, address.lowercase(), invitation.id))) {
            null -> SignUpEmailResult.Sent
            INVITE_EMAIL_UNCONFIRMED -> SignUpEmailResult.Unconfirmed
            else -> notSent(problem)
        }
    }

    /** [rows] with `createdAt` in milliseconds; one without a date has none. Null: no rulebook answer. */
    private suspend fun createdAtInMs(rows: List<StoredDocument>): List<StoredDocument>? {
        val moments = engine.documentInstantsMs(rows.map { it.data[CREATED_AT] }) ?: return null
        return rows.mapIndexed { at, row ->
            StoredDocument(row.id, JsonObject(row.data - CREATED_AT + listOfNotNull(moments[at].value?.let { CREATED_AT to JsonPrimitive(it) })))
        }
    }

    private fun notSent(why: String) = SignUpEmailResult.NotSent(why.trimEnd('.'))

    private companion object {
        const val INVITATIONS = "invitations"
        const val CREATED_AT = "createdAt"
    }
}
