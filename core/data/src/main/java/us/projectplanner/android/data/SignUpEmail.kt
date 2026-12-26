package us.projectplanner.android.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.write.NewRecord
import us.projectplanner.android.data.write.NewRecordSave
import us.projectplanner.android.data.write.NewRecordSaver
import us.projectplanner.android.rulebook.ResendInvitationPlan
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.StoredRow
import us.projectplanner.android.rulebook.documentInstantsMs
import us.projectplanner.android.rulebook.invitationListConstraints
import us.projectplanner.android.rulebook.invitationReadErrorIsSkippable
import us.projectplanner.android.rulebook.inviteEmailOrgLookup
import us.projectplanner.android.rulebook.newInvitationMessage
import us.projectplanner.android.rulebook.pickOpenInvitation
import us.projectplanner.android.rulebook.resendInvitationPlan
import us.projectplanner.android.rulebook.resendInvitationRefusal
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

    /**
     * There is no invitation to send, and none was made: [message] is the rulebook's reason (`RESEND_INVITATION_REFUSALS`),
     * or what became of the new one (`newInvitationMessage`).
     */
    data class NoInvitation(val message: String) : SignUpEmailResult

    /** Their invitations could not be read, or the email did not go: [why] in plain words, without its full stop. */
    data class NotSent(val why: String) : SignUpEmailResult

    /** The email service did not confirm the send ([INVITE_EMAIL_UNCONFIRMED]): the email may be on its way. */
    data object Unconfirmed : SignUpEmailResult
}

/** Who gets the sign-up email again: their row of the people list and its email. */
data class SignUpPerson(val id: String, val email: String)

fun interface SignUpEmailResending {
    /**
     * Sends [person]'s sign-up email again. [passedOn]: called before the answer comes back when somebody
     * who asked later gets this same answer: it is theirs to tell.
     */
    suspend fun resendSignUpEmail(session: Session, person: SignUpPerson, passedOn: () -> Unit): SignUpEmailResult
}

/**
 * "Resend sign-up email" for somebody who has not set a password (P694, RULEBOOK §11 "Sending the sign-up email again"),
 * as web `resendInvitationEmail` (`lib/orgSetup/resendInvitation.ts`): their open invitation goes out again and nothing is
 * written, so the link of the first email keeps working. With none open, `resendInvitationPlan` says whether a new one is
 * made, from what the server has of the person now, and what it holds (1.190.0): the pending person and the email claim stay
 * as they are. The new one is saved once ([NewRecordSaver]), so pressing again never makes a second.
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
    private val newRecords: NewRecordSaver,
    private val nowMs: () -> Long = System::currentTimeMillis,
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
    override suspend fun resendSignUpEmail(session: Session, person: SignUpPerson, passedOn: () -> Unit): SignUpEmailResult {
        if (!connection.value) return SignUpEmailResult.Offline
        val address = person.email.trim()
        val key = session.organizationId to address.lowercase()
        val mine = OnItsWay(passedOn)
        onTheirWay.putIfAbsent(key, mine)?.let { before ->
            before.waiting += passedOn
            return try { before.answer.await() } finally { before.waiting -= passedOn }
        }
        try {
            return sendAgain(session, person.id, address).also(mine::answered)
        } catch (e: Throwable) {
            mine.answer.completeExceptionally(e)
            throw e
        } finally {
            onTheirWay.remove(key, mine)
        }
    }

    private suspend fun sendAgain(session: Session, personId: String, address: String): SignUpEmailResult {
        val rules = SignUpEmailResult.RulesUnavailable
        val role = engine.staffAccountRoleOf(session.userDocument) ?: return rules
        val managesOperatives = UserDeleter.actorManagesOperatives(engine, session, role) ?: return rules
        val senders = listOfNotNull(session.uid, session.email, session.user.text("email")).map(String::trim).filter(String::isNotEmpty).distinct()
        val queries = engine.invitationListConstraints(session.organizationId, address, senders, managesOperatives) ?: return rules
        val found = LinkedHashMap<String, StoredDocument>()
        var everythingRead = queries.isNotEmpty()
        for (equals in queries) {
            if (equals.isEmpty()) continue
            when (val read = reads.query(INVITATIONS, equals = equals)) {
                is ServerRead.Found -> read.value.forEach { found[it.id] = it }
                is ServerRead.Failed -> {
                    val skip = engine.invitationReadErrorIsSkippable(read.code) ?: return rules
                    if (!skip) return notSent(read.message)
                    everythingRead = false
                }
            }
        }
        val invitations = inMs(found.values.toList()) ?: return rules
        val picked = engine.pickOpenInvitation(invitations) ?: return rules
        val invitationId = picked.value?.id ?: when (val made = newInvitation(session, personId, address, invitations, seesAll = !managesOperatives, everythingRead)) {
            is NewInvitation.Send -> made.id
            is NewInvitation.Stopped -> return made.result
        }
        return when (val problem = send(UnsentInvite(session.organizationId, address.lowercase(), invitationId, session.uid))) {
            null -> SignUpEmailResult.Sent
            INVITE_EMAIL_UNCONFIRMED -> SignUpEmailResult.Unconfirmed
            else -> notSent(problem)
        }
    }

    private sealed interface NewInvitation {
        data class Send(val id: String) : NewInvitation
        data class Stopped(val result: SignUpEmailResult) : NewInvitation
    }

    /** None of [invitations] is open: what `resendInvitationPlan` says of the person as the server has them now, done. */
    private suspend fun newInvitation(
        session: Session, personId: String, address: String, invitations: List<StoredDocument>, seesAll: Boolean, invitationsRead: Boolean,
    ): NewInvitation {
        val rules = NewInvitation.Stopped(SignUpEmailResult.RulesUnavailable)
        val person = when (val read = user(personId)) {
            is UserRead.Known -> read.row
            // The rules refuse the pending person's document only when it is gone (as web).
            UserRead.Refused -> null
            is UserRead.Stopped -> return NewInvitation.Stopped(read.result)
        }
        val accounts = when (val read = accounts(session.organizationId, address)) {
            is Accounts.Read -> read
            is Accounts.Stopped -> return NewInvitation.Stopped(read.result)
        }
        val people = inMs(listOfNotNull(person) + accounts.rows) ?: return rules
        val plan = engine.resendInvitationPlan(
            invitations = invitations.map { StoredRow(it.id, it.data) },
            seesAll = seesAll,
            everythingRead = invitationsRead && accounts.everythingRead,
            person = person?.let { StoredRow(people[0].id, people[0].data) },
            accounts = people.drop(if (person == null) 0 else 1).map { StoredRow(it.id, it.data) },
            organizationId = session.organizationId,
            invitedBy = session.uid,
            createdAt = nowMs(),
        )
        val fields = when (plan) {
            null -> return rules
            is ResendInvitationPlan.Refuse -> return NewInvitation.Stopped(SignUpEmailResult.NoInvitation(plan.message))
            is ResendInvitationPlan.Resend -> return NewInvitation.Send(plan.invitation.text("id") ?: return rules)
            is ResendInvitationPlan.Create -> JsonObject(plan.fields - CREATED_AT)
        }
        val saved = newRecords.save(
            NewRecord(
                form = "resend|${session.organizationId}|${address.lowercase()}", folder = INVITATIONS, fields = fields, uid = session.uid,
                withMetadata = false, serverTimeFields = listOf(CREATED_AT),
            ),
        )
        if (saved !is NewRecordSave.Answer) return rules
        val problem = engine.newInvitationMessage(saved.outcome.code) ?: return rules
        problem.text?.let { return NewInvitation.Stopped(SignUpEmailResult.NoInvitation(it)) }
        val made = engine.pickOpenInvitation(inMs(listOf(StoredDocument(saved.id, saved.stored ?: fields))) ?: return rules) ?: return rules
        saved.seen()
        // Used in the meantime: they have signed up.
        return made.value?.let { NewInvitation.Send(it.id) } ?: NewInvitation.Stopped(SignUpEmailResult.NoInvitation(engine.resendInvitationRefusal(JOINED) ?: return rules))
    }

    private sealed interface UserRead {
        /** The `users` document as the server has it; null when it is not there. */
        data class Known(val row: StoredDocument?) : UserRead
        data object Refused : UserRead
        data class Stopped(val result: SignUpEmailResult) : UserRead
    }

    private suspend fun user(id: String): UserRead = when (val read = reads.document("$USERS/$id")) {
        is ServerRead.Found -> UserRead.Known(read.value?.let { StoredDocument(id, it) })
        is ServerRead.Failed -> when (engine.invitationReadErrorIsSkippable(read.code)) {
            null -> UserRead.Stopped(SignUpEmailResult.RulesUnavailable)
            true -> UserRead.Refused
            false -> UserRead.Stopped(notSent(read.message))
        }
    }

    private sealed interface Accounts {
        data class Read(val rows: List<StoredDocument>, val everythingRead: Boolean) : Accounts
        data class Stopped(val result: SignUpEmailResult) : Accounts
    }

    /**
     * Everybody with this email in the company: its own people, and those in its `members` list whose account belongs to
     * another company, each read on its own. The security rules answer for a member of this company whose account is gone, so
     * a refusal is somebody nobody here can speak for (`everythingRead` false).
     */
    private suspend fun accounts(organizationId: String, address: String): Accounts {
        val (organization, email) = engine.inviteEmailOrgLookup(organizationId, address) ?: return Accounts.Stopped(SignUpEmailResult.RulesUnavailable)
        val own = when (val read = reads.query(USERS, equals = listOf("organizationId" to organization))) {
            is ServerRead.Found -> read.value
            is ServerRead.Failed -> return Accounts.Stopped(notSent(read.message))
        }
        val company = when (val read = reads.document("organizations/$organization")) {
            is ServerRead.Found -> read.value
            is ServerRead.Failed -> return Accounts.Stopped(notSent(read.message))
        }
        val here = own.mapTo(HashSet()) { it.id }
        val rows = own.filterTo(ArrayList()) { it.isOn(email) }
        var everythingRead = true
        for (member in (company?.get("members") as? JsonObject)?.keys.orEmpty() - here) {
            when (val read = user(member)) {
                is UserRead.Known -> read.row?.takeIf { it.isOn(email) }?.let(rows::add)
                UserRead.Refused -> everythingRead = false
                is UserRead.Stopped -> return Accounts.Stopped(read.result)
            }
        }
        return Accounts.Read(rows, everythingRead)
    }

    private fun StoredDocument.isOn(email: String) = data.text("email")?.trim()?.lowercase() == email

    /** [rows] with `createdAt` and `usedAt` in milliseconds; one without a date has none. Null: no rulebook answer. */
    private suspend fun inMs(rows: List<StoredDocument>): List<StoredDocument>? {
        val fields = listOf(CREATED_AT, USED_AT)
        val moments = engine.documentInstantsMs(rows.flatMap { row -> fields.map { row.data[it] } }) ?: return null
        return rows.mapIndexed { at, row ->
            StoredDocument(row.id, JsonObject(row.data - fields + fields.mapIndexedNotNull { f, field -> moments[at * fields.size + f].value?.let { field to JsonPrimitive(it) } }))
        }
    }

    private fun notSent(why: String) = SignUpEmailResult.NotSent(why.trimEnd('.'))

    private companion object {
        const val INVITATIONS = "invitations"
        const val USERS = "users"
        const val CREATED_AT = "createdAt"
        const val USED_AT = "usedAt"

        /** `RESEND_INVITATION_REFUSALS`' key for somebody who has signed up. */
        const val JOINED = "joined"
    }
}
