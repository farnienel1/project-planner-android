package us.projectplanner.android.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.documentInstantsMs
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.invitationCreateFields
import us.projectplanner.android.rulebook.invitationIsOperativeOnly
import us.projectplanner.android.rulebook.invitationListConstraints
import us.projectplanner.android.rulebook.invitationReadErrorIsSkippable
import us.projectplanner.android.rulebook.parseUserDocument
import us.projectplanner.android.rulebook.permissionLevelOf
import us.projectplanner.android.rulebook.pickOpenInvitation
import us.projectplanner.android.rulebook.resendNoOpenInvitationMessage
import us.projectplanner.android.rulebook.staffAccountRoleOf
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.userMissingLevel
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/** What came of "Resend sign-up email" ([SignUpEmailResending]). */
sealed interface SignUpEmailResult {
    data object Sent : SignUpEmailResult
    data object Offline : SignUpEmailResult

    /** No rulebook answer: "Couldn't load the rules — try again". Nothing sent. */
    data object RulesUnavailable : SignUpEmailResult

    /** No invitation to send again, and nobody waiting here on that email to make one for: [message] is `RESEND_NO_OPEN_INVITATION_MESSAGE`. */
    data class NoInvitation(val message: String) : SignUpEmailResult

    /** Their invitations could not be read, or the email did not go: [why] in plain words, without its full stop. */
    data class NotSent(val why: String) : SignUpEmailResult

    /** They had no open invitation and may not be given a new one here: [message] says why, in Add user's words. */
    data class NotInvited(val message: String) : SignUpEmailResult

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
 * written, so the link of the first email keeps working. Only with none open is a new one written, as the iPhone does
 * (`EditUserView.sendSignUpEmailToUser`); see [invitedAgain].
 *
 * Which invitations are read is `invitationListConstraints` (a refused query is skipped, `invitationReadErrorIsSkippable`),
 * from the server; which one goes is `pickOpenInvitation`, given `createdAt` in milliseconds (`documentInstantMs`). [send] is
 * Add user's own set-up email ([UserAdding.resendSetupEmail]): the server takes the name and the level from the invitation.
 */
class SignUpEmailResender(
    private val engine: RulebookEngine,
    private val reads: UserDeleteReads,
    private val writer: FirestoreWriter,
    private val send: suspend (UnsentInvite) -> String?,
    private val connection: StateFlow<Boolean>,
    private val newId: () -> String,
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
        val id = picked.value?.id ?: when (val made = invitedAgain(session, address)) {
            is NewOne.Made -> made.id
            is NewOne.Not -> return made.result
        }
        return when (val problem = send(UnsentInvite(session.organizationId, address.lowercase(), id))) {
            null -> SignUpEmailResult.Sent
            INVITE_EMAIL_UNCONFIRMED -> SignUpEmailResult.Unconfirmed
            else -> notSent(problem)
        }
    }

    private sealed interface NewOne {
        class Made(val id: String) : NewOne
        class Not(val result: SignUpEmailResult) : NewOne
    }

    /**
     * A new invitation for the person here on [address] who has not set a password, from their users document as the server has
     * it: the iPhone's fields (name, mobile, permissions, employment type) and the line manager, `timesheetsEnabled` and trade
     * they were added with, through `invitationCreateFields`. Never their pay: an invitation is read by link, and accepting
     * keeps what their document has. Checked as Add user's is: a user level (`userMissingLevel`), and operatives only from
     * somebody who is not an administrator (`invitationIsOperativeOnly`, which the security rules ask too).
     */
    private suspend fun invitedAgain(session: Session, address: String): NewOne {
        val rules = NewOne.Not(SignUpEmailResult.RulesUnavailable)
        var waiting: Pair<JsonObject, JsonObject>? = null
        for (email in listOf(address, address.lowercase()).distinct()) {
            when (val read = reads.query(USERS, equals = listOf("organizationId" to session.organizationId, "email" to email))) {
                is ServerRead.Failed -> return NewOne.Not(notSent(read.message))
                is ServerRead.Found -> for (row in read.value) {
                    val person = engine.parseUserDocument(row.id, row.data, annualLeaveDefaults = null, timeZone = session.timeZone) ?: return rules
                    if (waiting == null && person.flag("passwordSet") == false) waiting = JsonObject(row.data + ("id" to JsonPrimitive(row.id))) to person
                }
            }
        }
        val (stored, person) = waiting ?: return NewOne.Not(SignUpEmailResult.NoInvitation(engine.resendNoOpenInvitationMessage() ?: return rules))
        if (engine.userMissingLevel(stored) ?: return rules) return NewOne.Not(SignUpEmailResult.NotInvited(UserAdder.MISSING_LEVEL_MESSAGE))
        val given = listOf(
            "firstName", "surname", "employmentType", "permissions", "mobileNumber", "assignedManagerUserIds", "hasNoLineManager",
            "tradeTypePreset", "tradeTypeCustom", "timesheetsEnabled",
        )
        val invitation = engine.invitationCreateFields(JsonObject(person.filterKeys { it in given } + mapOf(
            "email" to JsonPrimitive(address.lowercase()),
            "organizationId" to JsonPrimitive(session.organizationId),
            "invitedBy" to JsonPrimitive(session.uid),
            "role" to JsonPrimitive(engine.permissionLevelOf(stored) ?: return rules),
            CREATED_AT to JsonNull,
        ))) ?: return rules
        val operativeOnly = engine.invitationIsOperativeOnly(invitation) ?: return rules
        if (session.permissionLevel != ADMIN_LEVEL && !operativeOnly) return NewOne.Not(SignUpEmailResult.NotInvited(UserAdder.OPERATIVES_ONLY_MESSAGE))
        val id = newId()
        val saved = writer.setDocument("$INVITATIONS/$id", invitation, session.uid, SyncWriteTrigger.USER_ACTION, withMetadata = false, serverTimeFields = listOf(CREATED_AT))
        return when (saved) {
            WriteResult.Saved, WriteResult.NothingToWrite -> NewOne.Made(id)
            // Not confirmed: it may still arrive, and is then the open one the next time this is asked.
            WriteResult.PendingSync -> NewOne.Not(SignUpEmailResult.NotSent(UNANSWERED))
            WriteResult.RulesUnavailable -> rules
            WriteResult.NotAllowed -> NewOne.Not(SignUpEmailResult.NotInvited(UserAdder.NOT_ALLOWED_MESSAGE))
            is WriteResult.Refused -> NewOne.Not(notSent(saved.message))
            is WriteResult.Failed -> NewOne.Not(notSent(saved.message))
        }
    }

    private fun JsonObject.flag(name: String): Boolean? = (this[name] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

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
        const val USERS = "users"
        const val ADMIN_LEVEL = "admin"
        const val UNANSWERED = "the server did not confirm the invitation"
        const val CREATED_AT = "createdAt"
    }
}
