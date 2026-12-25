package us.projectplanner.android.data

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
}

fun interface SignUpEmailResending {
    /** Sends the sign-up email of the person on [email] again. */
    suspend fun resendSignUpEmail(session: Session, email: String): SignUpEmailResult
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
    override suspend fun resendSignUpEmail(session: Session, email: String): SignUpEmailResult {
        if (!connection.value) return SignUpEmailResult.Offline
        val rules = SignUpEmailResult.RulesUnavailable
        val address = email.trim()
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
        val problem = send(UnsentInvite(session.organizationId, address.lowercase(), invitation.id))
        return if (problem == null) SignUpEmailResult.Sent else notSent(problem)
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
