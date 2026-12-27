package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import us.projectplanner.android.data.write.BatchWrite
import us.projectplanner.android.data.write.CreateGuard
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.LateServerAnswer
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.TransactionResult
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.data.write.afterwardsScope
import us.projectplanner.android.rulebook.AccountsOnEmail
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.DeleteUserQuestion
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.UserDeleteLook
import us.projectplanner.android.rulebook.UserDeleteStep
import us.projectplanner.android.rulebook.UserDeleteStepOutcome
import us.projectplanner.android.rulebook.UserDeleteWrite
import us.projectplanner.android.rulebook.canManageOperatives
import us.projectplanner.android.rulebook.deleteUserQuestion
import us.projectplanner.android.rulebook.formerPersonRecordFields
import us.projectplanner.android.rulebook.formerPersonRecordNeeded
import us.projectplanner.android.rulebook.formerPersonRowSource
import us.projectplanner.android.rulebook.formerPersonUserSource
import us.projectplanner.android.rulebook.invitationListConstraints
import us.projectplanner.android.rulebook.invitationReadErrorIsSkippable
import us.projectplanner.android.rulebook.lineManagerChangeBlock
import us.projectplanner.android.rulebook.PersonRosterRowsReadPlan
import us.projectplanner.android.rulebook.organizationIdFromValue
import us.projectplanner.android.rulebook.ownCompanyIsAnother
import us.projectplanner.android.rulebook.personAccessChange
import us.projectplanner.android.rulebook.personRosterRowBelongs
import us.projectplanner.android.rulebook.personRosterRowLink
import us.projectplanner.android.rulebook.personRosterRowsReadPlan
import us.projectplanner.android.rulebook.personSignatureName
import us.projectplanner.android.rulebook.staffAccountRoleOf
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.userDeleteLeftMessage
import us.projectplanner.android.rulebook.userDeleteLookBack
import us.projectplanner.android.rulebook.userDeletePerson
import us.projectplanner.android.rulebook.userDeleteRefusal
import us.projectplanner.android.rulebook.userDeleteRefusalText
import us.projectplanner.android.rulebook.userDeleteStepOutcome
import us.projectplanner.android.rulebook.userDeleteWrites
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

/** What a person delete came to. The screen words each one; none is a guess. */
sealed interface UserDeleteResult {
    /**
     * The account is gone, and every later step the server accepted is done. [notice] is
     * `FORMER_PERSON_RECORD_SKIPPED_MESSAGE` when a former-person record was due but could not be kept. When a later step
     * did not get there ([complete] false) it says first what is left (`userDeleteLeftMessage`).
     */
    data class Deleted(val notice: String? = null, val complete: Boolean = true) : UserDeleteResult

    /** Offline: a delete is online only, as iOS (its Delete is disabled offline). Nothing was written. */
    data object Offline : UserDeleteResult

    /** No rulebook answer: "Couldn't load the rules — try again". Nothing was written. */
    data object RulesUnavailable : UserDeleteResult

    /** The rulebook refused it (`userDeleteRefusal`, `lineManagerChangeBlock`): [message] its words. Nothing was written. */
    data class Refused(val message: String) : UserDeleteResult

    /** A read failed, or the server refused the account step: [message] says why. The account was not removed. */
    data class Failed(val message: String) : UserDeleteResult

    /** Nobody can say yet whether the account is gone, so never told as failed: [message] says so, and Delete can be pressed again. */
    data class Unknown(val message: String) : UserDeleteResult
}

/** Edit user's view of [UserDeleter], so its controller is tested with a fake. */
interface UserDeleting {
    /** [stillShown]: whether the page still shows them when the words are chosen, so that Delete can be pressed there again. */
    suspend fun delete(session: Session, loaded: EditUserState.Ready, stillShown: suspend () -> Boolean = { true }): UserDeleteResult
}

/** Takes a deleted person off the jobs they managed ([UserEditor.removeFromManagedJobs]). */
interface ManagedJobsRemoval {
    /**
     * [onEmail]: who else in the company has their email, and so keeps their jobs. [only]: the paths of the jobs they may be taken
     * off; null: every one that names them.
     */
    suspend fun remove(session: Session, loaded: EditUserState.Ready, change: JsonObject, onEmail: AccountsOnEmail, only: Set<String>? = null): UserEditSave

    /** The paths of the jobs [remove] would take them off now. Null: the jobs could not be read, or the rulebook had no answer. */
    suspend fun naming(session: Session, loaded: EditUserState.Ready, change: JsonObject, onEmail: AccountsOnEmail): Set<String>?
}

/**
 * Delete user (parity A55, A56; RULEBOOK §11 "Deleting a person", 1.59.0 "Former people on old bookings"). The twin of
 * iOS `UserStore.deleteUser` and web `userStore.deleteUser`. Online only. Every decision is the rulebook's; this class
 * reads what the plan needs from the server and sends the plan's writes:
 *
 * 1. `userDeleteRefusal` (who may delete whom, in the words of `userDeleteRefusalText`; nobody whose own company is another
 *    one, whose whole account would go) and `lineManagerChangeBlock` (`delete`): nothing is written when either refuses.
 * 2. Server reads, as iOS: the stored `users/{id}` document; every account of the company and whose its claim on their email
 *    is ([companyAccounts]; 1.186.0, P812: two people can share an address, and somebody else on it keeps their rows, bookings,
 *    invitation, claim and jobs; unread, `USER_DELETE_EMAIL_UNREAD_MESSAGE`); the person's `operatives` / `managers` rows, read
 *    as `personRosterRowsReadPlan` says and kept when `personRosterRowBelongs` (unread, `USER_DELETE_ROWS_UNREAD_MESSAGE`); their labour and manager site bookings under
 *    their ids and those rows' ids; their pending invitations (`invitationListConstraints`; a refused query is skipped, `invitationReadErrorIsSkippable`); and
 *    whether they have leave, pay history or timesheets (`formerPersonRecordNeeded`). Any other failed read stops the
 *    delete before anything is written.
 * 3. `formerPersonRecordFields` for the person and each row when a record is needed, then `userDeleteWrites`: one batch
 *    per step, in order (bookings with their tombstones in one transaction each). For an admin the first step is this
 *    company's record of their details (`memberDetails/{uid}`, 1.195.0), whose refusal stops nothing. Then the account step, so a
 *    refusal there changes nothing else. A step that was refused or got no answer is looked at on the server first (`userDeleteLookBack`,
 *    `userDeleteStepOutcome`): when only its answer was lost it is done, and the same plan goes on. Else the steps after it
 *    stop, what is left is told (`userDeleteLeftMessage`), and the plan is kept in memory for when Delete is pressed again
 *    ([again]): with the person there on the server it is a new delete; with their account gone everything is read and planned
 *    once more, and only what both plans have is sent; else nothing is. A batch the server has not answered stays in
 *    Firestore's own queue, which shows its deletes in every read as if the server had made them: its answer is waited for,
 *    and nothing is looked at, sent again or sent after it meanwhile. An answer that comes after the press has ended sends
 *    nothing: it is only told ([lateWords]). A write the plan
 *    marks `optional` (the former-person record, the `memberNames` and `memberLineManagers` entries) never stops the delete: when the security
 *    rules refuse its batch, the batch runs again without it and a dropped record is told
 *    (`FORMER_PERSON_RECORD_SKIPPED_MESSAGE`). The plan's writes carry no write metadata on web or iOS (deletes, the
 *    `members.{uid}` field delete, tombstones and records with their own server times), so none is added here.
 * 4. Once, when the account is known to be gone: the jobs the person managed lose them (`changeRemovesJobManager`,
 *    `jobManagerRemovalWrites`), told when it fails, as iOS, and the admins are told of it ([ManagerRemovedNotices]) and of a
 *    deleted operative ([OperativeDeletedNotices]).
 *
 * Runs in [NonCancellable]: leaving the page mid-delete never stops it between steps.
 */
class UserDeleter(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val reads: UserDeleteReads,
    private val jobs: ManagedJobsRemoval,
    val connection: StateFlow<Boolean>,
    private val deletedNotices: OperativeDeletedNotices = OperativeDeletedNotices.None,
    private val now: () -> Instant = Instant::now,
    /** The app's scope: an answer that comes after its press is waited for here. */
    private val afterwards: CoroutineScope = afterwardsScope(),
    /** What such an answer came to, with the person's name, for whichever page is open. */
    private val lateWords: (Session, String, UserDeleteResult) -> Unit = { _, _, _ -> },
    /** Whether the session's person is still the one signed in on this phone. */
    private val signedIn: (Session) -> Boolean = { true },
) : UserDeleting {

    /** The plans that did not get to their end, by who pressed Delete, the company and the person. */
    private val unfinished = ConcurrentHashMap<String, Run>()

    override suspend fun delete(session: Session, loaded: EditUserState.Ready, stillShown: suspend () -> Boolean): UserDeleteResult =
        withContext(NonCancellable) { perform(session, loaded, stillShown) }

    private suspend fun perform(session: Session, loaded: EditUserState.Ready, stillShown: suspend () -> Boolean): UserDeleteResult {
        if (!connection.value) return UserDeleteResult.Offline
        val org = session.organizationId
        val userId = loaded.stored.text("id")?.takeIf { it.isNotBlank() } ?: return UserDeleteResult.RulesUnavailable

        // 1. Who may delete, before any read or write.
        val actorRole = engine.staffAccountRoleOf(session.userDocument) ?: return UserDeleteResult.RulesUnavailable
        val targetRole = engine.staffAccountRoleOf(loaded.stored) ?: return UserDeleteResult.RulesUnavailable
        val managesOperatives = actorManagesOperatives(engine, session, actorRole) ?: return UserDeleteResult.RulesUnavailable
        when (val refusal = refusalMessage(engine, session, loaded.person, homeOrganizationOf(loaded.stored), loaded.roster, loaded.creatorUserId, actorRole, targetRole, managesOperatives, loaded.canEdit)) {
            null -> return UserDeleteResult.RulesUnavailable
            else -> refusal.value?.let { return UserDeleteResult.Refused(it) }
        }
        val block = engine.lineManagerChangeBlock(loaded.stored, loaded.storedRoster, personAccessChange(DELETE))
            ?: return UserDeleteResult.RulesUnavailable
        if (block.blocked) return UserDeleteResult.Refused(UserEditor.blockMessage(block.message, block.reports))

        val actor = Actor(targetRole, managesOperatives)
        val key = "${session.uid}|$org|$userId"
        unfinished[key]?.let { run ->
            run.running.withLock {
                // Pressed while the first press was still running: both have its end.
                if (run.followed && run.next == run.steps.size) return finish(key, run, stopped = null)
                again(key, run, session, actor, stillShown)?.let { return it }
            }
            unfinished.remove(key, run)
        }

        val stored = when (val r = reads.document("$USERS/$userId")) {
            is ServerRead.Found -> r.value ?: JsonObject(emptyMap())
            is ServerRead.Failed -> return failed(r)
        }
        val plan = when (val planned = plan(session, loaded, stored, actor)) {
            is Planned.Steps -> planned
            is Planned.Stopped -> return planned.result
        }
        val run = Run(
            session, loaded, userId, shownName(loaded, plan.email), engine.organizationIdFromValue(stored["organizationId"] ?: JsonNull)?.trim() == org,
            stored, plan.steps, plan.onEmail, plan.recordSkipped,
            // As they were, for the admins' notice.
            person = JsonObject(mapOf(
                "id" to JsonPrimitive(userId),
                "firstName" to (loaded.person["firstName"] ?: JsonNull),
                "surname" to (loaded.person["surname"] ?: JsonNull),
                "email" to JsonPrimitive(plan.email),
                "role" to targetRole,
            )),
            jobs = afterwards.async { jobs.naming(session, loaded, personAccessChange(DELETE), plan.onEmail) },
        )
        unfinished[key] = run
        return run.running.withLock { carryOn(key, run, stillShown) }
    }

    private class Actor(val targetRole: JsonObject, val managesOperatives: Boolean)

    private sealed interface Planned {
        class Steps(val steps: List<UserDeleteStep>, val onEmail: AccountsOnEmail, val email: String, val recordSkipped: Boolean) : Planned
        /** Nothing is written: why. */
        class Stopped(val result: UserDeleteResult) : Planned
    }

    private fun unread(read: ServerRead.Failed) = Planned.Stopped(failed(read))

    /** Their Operatives or Managers rows could not be read: one not seen would stay behind with its bookings (1.188.0, point 81). */
    private suspend fun rowsUnread() =
        Planned.Stopped(engine.textConstant(USER_DELETE_ROWS_UNREAD_MESSAGE)?.let(UserDeleteResult::Failed) ?: UserDeleteResult.RulesUnavailable)

    /**
     * 2. The server reads, and the plan. A failed read stops the delete (web `getDoc` throws); a record is never built from
     * nothing. [stored]: their account as the server had it.
     */
    private suspend fun plan(session: Session, loaded: EditUserState.Ready, stored: JsonObject, actor: Actor): Planned {
        val org = session.organizationId
        val userId = loaded.stored.text("id").orEmpty()
        val targetRole = actor.targetRole
        val managesOperatives = actor.managesOperatives
        val noRules = Planned.Stopped(UserDeleteResult.RulesUnavailable)
        val ids = deleteReadPersonIds(userId, stored)
        val emailRaw = loaded.person.text("email").orEmpty().trim()
        val emailStored = stored.text("email").orEmpty()
        // Their email: the one on screen, else the stored one, as web. As it is written, their invitations are asked for by
        // it; in small letters it decides which rows are theirs.
        val emailWritten = emailRaw.ifEmpty { emailStored.trim() }
        val email = emailWritten.lowercase()
        // Who else in the company has it, and whose its claim is. As the other reads: when it cannot be read, nothing is deleted.
        // Nor while a delete of an account waits in Firestore's queue: every read then says that person is gone, who may not be.
        fun waiting() = unfinished.values.any { it.session.uid == session.uid && it.held?.writes.orEmpty().any { w -> w.path.startsWith("$USERS/") } }
        suspend fun whoIsOnIt() = if (waiting()) CompanyAccounts.Unread else companyAccounts(engine, writer, reads, org, email, userId)?.let { if (waiting()) CompanyAccounts.Unread else it }
        val onEmail = if (email.isEmpty()) AccountsOnEmail(emptyList(), null) else when (val read = whoIsOnIt() ?: return noRules) {
            is CompanyAccounts.Read -> read.onEmail
            CompanyAccounts.Unread -> return Planned.Stopped(UserDeleteResult.Failed(engine.textConstant(USER_DELETE_EMAIL_UNREAD_MESSAGE) ?: return noRules))
        }
        val rowReads = engine.personRosterRowsReadPlan(ids, listOf(emailRaw, emailStored)) ?: return noRules
        val operativeRows = when (val r = rosterRows(org, OPERATIVES, rowReads, ids, email, onEmail)) {
            null -> return noRules
            is ServerRead.Found -> r.value
            is ServerRead.Failed -> return rowsUnread()
        }
        val managerRows = when (val r = rosterRows(org, MANAGERS, rowReads, ids, email, onEmail)) {
            null -> return noRules
            is ServerRead.Found -> r.value
            is ServerRead.Failed -> return rowsUnread()
        }
        val lookup = idSpellings(ids + operativeRows.map { it.id } + managerRows.map { it.id })
        val labour = mutableListOf<JsonObject>()
        val site = mutableListOf<JsonObject>()
        // Every booking found counts towards keeping a former-person record, dated or not (iOS reads an undated booking
        // as the distant past, so it is history); only dated ones go to the plan, which removes from today on.
        var labourFound = 0
        var siteFound = 0
        for (chunk in lookup.chunked(IN_LIMIT)) {
            when (val r = reads.query("$ORGANIZATIONS/$org/$BOOKINGS", inField = OPERATIVE_ID, inValues = chunk)) {
                is ServerRead.Found -> r.value.forEach { doc -> labourFound++; bookingRow(doc, OPERATIVE_ID)?.let(labour::add) }
                is ServerRead.Failed -> return unread(r)
            }
            when (val r = reads.query("$ORGANIZATIONS/$org/$MANAGER_SITE_BOOKINGS", inField = USER_ID, inValues = chunk)) {
                is ServerRead.Found -> r.value.forEach { doc -> siteFound++; bookingRow(doc, USER_ID)?.let(site::add) }
                is ServerRead.Failed -> return unread(r)
            }
        }
        val invitations = mutableListOf<JsonObject>()
        if (emailWritten.isNotEmpty()) {
            val senders = listOfNotNull(session.uid, session.email, session.user.text("email")).map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            val queries = engine.invitationListConstraints(org, emailWritten, senders, managesOperatives) ?: return noRules
            val seen = mutableSetOf<String>()
            for (equals in queries) {
                if (equals.isEmpty()) continue
                when (val r = reads.query(INVITATIONS, equals = equals)) {
                    is ServerRead.Found -> r.value.filter { seen.add(it.id) }.forEach { doc ->
                        invitations += JsonObject(mapOf("id" to JsonPrimitive(doc.id), "email" to (doc.data["email"] ?: JsonPrimitive(email))))
                    }
                    is ServerRead.Failed -> {
                        val skip = engine.invitationReadErrorIsSkippable(r.code) ?: return noRules
                        if (!skip) return unread(r)
                    }
                }
            }
        }

        // Whether a former-person record is kept (`formerPersonRecordNeeded`; a count that could not be read is null).
        val allIds = idSpellings(ids + operativeRows.map { it.id } + managerRows.map { it.id })
        val rowEmails = operativeRows.mapNotNull { it.data.text("email")?.trim()?.ifEmpty { null } }
        val leaveIds = allIds + listOfNotNull(stored.text("email")?.trim()?.ifEmpty { null }) + rowEmails
        val leaveByUser = anyUnder(org, HOLIDAY_BOOKINGS, USER_ID, leaveIds)
        val leaveByOperative = anyUnder(org, HOLIDAY_BOOKINGS, OPERATIVE_ID, allIds)
        val leave = when {
            (leaveByUser ?: 0) > 0 || (leaveByOperative ?: 0) > 0 -> 1
            leaveByUser == null || leaveByOperative == null -> null
            else -> 0
        }
        val payHistory = engine.textConstant("PAY_RATE_HISTORY_COLLECTION") ?: return noRules
        val keepFormer = engine.formerPersonRecordNeeded(mapOf(
            "bookings" to labourFound,
            "managerSiteBookings" to siteFound,
            "leaveRecords" to leave,
            "payHistoryRows" to anyUnder(org, payHistory, USER_ID, allIds),
            "timesheets" to anyUnder(org, SETTINGS, USER_ID, allIds),
        )) ?: return noRules

        // 3. The records and the plan. Every record goes in as the plan's `optional` write; the security rules decide
        // whether this deleter may keep it (an Operatives manager may not keep a placeholder's or a row's, RULEBOOK §11),
        // and a refused one is dropped and told, as iOS tells it.
        var recordSkipped = false
        var formerPerson: JsonObject? = null
        val formerRows = LinkedHashMap<String, JsonElement>()
        if (keepFormer) {
            val record = engine.formerPersonRecordFields(formerPersonUserSource(userId, stored), session.uid)
                ?: return noRules
            formerPerson = record.value
            if (formerPerson == null) recordSkipped = true
            for ((collection, rows) in listOf(OPERATIVES to operativeRows, MANAGERS to managerRows)) {
                for (row in rows) {
                    val record = engine.formerPersonRecordFields(formerPersonRowSource(row.id, row.data), session.uid)
                        ?: return noRules
                    val fields = record.value
                    if (fields == null) recordSkipped = true else formerRows["$collection/${row.id}"] = fields
                }
            }
        }
        val input = JsonObject(mapOf(
            "formerPerson" to (formerPerson ?: JsonNull),
            "formerRows" to JsonObject(formerRows),
            "orgId" to JsonPrimitive(org),
            // With the email that decided the rows, as web: the plan matches a row and the email claim by it.
            "user" to userDeletePerson(JsonObject(loaded.person + ("email" to JsonPrimitive(email))), targetRole, passwordSet = JsonPrimitive(passwordSetOf(stored) == JsonPrimitive(true))),
            "actorUserId" to JsonPrimitive(session.uid),
            "platform" to JsonPrimitive(PLATFORM),
            "roster" to JsonArray(loaded.roster),
            "bookings" to JsonArray(labour),
            "managerSiteBookings" to JsonArray(site),
            "operativeRows" to JsonArray(operativeRows.map { deleteRow(engine, it) ?: return noRules }),
            // iOS (review of #490, finding 3): only admins delete `managers` rows (the security rules), so an Operatives
            // manager's plan has none; otherwise its row step is refused after `users/{id}` is gone.
            "managerRows" to JsonArray(if (managesOperatives) emptyList() else managerRows.map { deleteRow(engine, it) ?: return noRules }),
            "invitations" to JsonArray(invitations),
            "listedInMembers" to JsonPrimitive(loaded.members?.containsKey(userId) ?: true),
            "actorManagesOperatives" to JsonPrimitive(managesOperatives),
            "nowIso" to JsonPrimitive(now().toString()),
            "tz" to JsonPrimitive(session.timeZone),
        ) + onEmail.input())
        val steps = engine.userDeleteWrites(input)?.takeIf { it.isNotEmpty() } ?: return noRules
        return Planned.Steps(steps, onEmail, email, recordSkipped)
    }

    /** iOS `shownName`: the person's name, else their email. */
    private suspend fun shownName(loaded: EditUserState.Ready, email: String): String =
        engine.personSignatureName(loaded.person)?.ifBlank { null } ?: email

    /** A batch in Firestore's queue, and the server's [answer] to it when that comes too late for its press. */
    private class Held(val writes: List<UserDeleteWrite>, val answer: LateServerAnswer)

    /** One delete: its plan and how far it is. */
    private class Run(
        val session: Session,
        var loaded: EditUserState.Ready,
        val userId: String,
        val name: String,
        /** The open company is the one their account names, so its list of accounts shows whether they are there. */
        val listedHere: Boolean,
        /** Their account as the server had it. */
        val stored: JsonObject,
        var steps: List<UserDeleteStep>,
        var onEmail: AccountsOnEmail,
        var recordSkipped: Boolean,
        val person: JsonObject,
        /** The jobs that named them when it was planned; null: not read. */
        val jobs: Deferred<Set<String>?>,
    ) {
        var next = 0
        /** The step with their account in it. */
        val account = steps.firstOrNull { deletesAccount(it.writes) }
        /** The account is known to be deleted. */
        var gone = false
        /** What follows a delete was done, and a record left out was said: once, not at each press. */
        var followed = false
        var recordTold = false
        /** Why it stopped at [next]. */
        var stop = NOT_SENT
        /** Planned at the last press and not before: something of theirs that came later, never sent. */
        var later = emptyList<String>()
        /** Read by the deletes of others too. */
        @Volatile var held: Held? = null
        /** Pressed again: only the [jobs] of then. */
        var again = false
        val running = Mutex()
        fun deletesAccount(writes: List<UserDeleteWrite>) = writes.any { it.op == UserDeleteWrite.DELETE && it.path == "$USERS/$userId" }

        /** What this company keeps of them (`memberDetails`), a step of its own before their account: whatever becomes of it, the delete goes on (1.195.0). */
        fun stopsNothing(writes: List<UserDeleteWrite>) = !gone && writes.all { it.optional && it.op == UserDeleteWrite.DELETE }

        /** The step at [next] is done. */
        fun stepDone() {
            if (deletesAccount(steps[next].writes)) gone = true
            next++
            stop = NOT_SENT
        }
    }

    /** Tells what the server's answer to [held] came to, once its press has ended. Nothing more is sent, unless Delete is pressed again. */
    private fun followLate(run: Run, held: Held) {
        afterwards.launch {
            val error = held.answer.await()
            val result = run.running.withLock { if (run.held === held) lateEnd(run, held, error) else null }
            result?.let { lateWords(run.session, run.name, it) }
        }
    }

    /** What to tell of a late answer; null: no more than was told when the press ended. */
    private suspend fun lateEnd(run: Run, held: Held, error: Throwable?): UserDeleteResult? {
        val end = answered(run, held, error)
        return when {
            run.gone -> stopped(run, stillShown = false)
            // The part before their account is gone, or refused: they are there.
            end.outcome == UserDeleteStepOutcome.DONE -> UserDeleteResult.Failed(UserEditor.NOT_CONFIRMED)
            end.outcome == UserDeleteStepOutcome.NOT_DONE -> UserDeleteResult.Failed(end.message ?: UserEditor.RULES_UNAVAILABLE)
            else -> null
        }
    }

    /** The server's answer to [held], after its press: its step is done, or why it is not. */
    private suspend fun answered(run: Run, held: Held, error: Throwable?): StepEnd {
        run.held = null
        val sent = endOf(run, held.writes, error?.let { refused(held.writes, it) } ?: Commit.Ok)
        val end = if (run.stopsNothing(held.writes)) StepEnd(UserDeleteStepOutcome.DONE) else sent
        if (end.outcome == UserDeleteStepOutcome.DONE) {
            if ((run.steps[run.next].writes - held.writes.toSet()).any { it.op == UserDeleteWrite.SET }) run.recordSkipped = true
            run.stepDone()
        } else run.stop = end
        return end
    }

    /**
     * Delete pressed on a plan that stopped. It is never sent as it was: hours later a booking can be a colleague's under the same
     * id. With the same person signed in and the account gone from the server, what is left is read and planned again, with the
     * person as they were, and only what both plans have is sent. Null: their account is there, so it is a new delete. Anything
     * else: nothing is sent, and what is left is said.
     */
    private suspend fun again(key: String, run: Run, session: Session, actor: Actor, stillShown: suspend () -> Boolean): UserDeleteResult? {
        run.held?.let { held ->
            val answer = withTimeoutOrNull(RECONNECT_MILLIS) { Answered(held.answer.await()) } ?: return stopped(run, stillShown())
            answered(run, held, answer.value)
        }
        if (!signedIn(session)) return stopped(run, stillShown())
        val absent = when (account(run).state) {
            UserDeleteLook.State.FOUND -> return null
            UserDeleteLook.State.MISSING -> true
            UserDeleteLook.State.REFUSED -> endOf(run, run.account?.writes.orEmpty(), Commit.Failed(run.stop.message.orEmpty(), denied = true)).outcome == UserDeleteStepOutcome.DONE
            UserDeleteLook.State.UNREACHED -> false
        }
        if (!absent) return stopped(run, stillShown())
        if (!run.gone) {
            run.gone = true
            run.next = maxOf(run.next, run.steps.indexOfFirst { run.deletesAccount(it.writes) } + 1)
            run.stop = NOT_SENT
        }

        val roster = when (val r = reads.query(USERS, listOf("organizationId" to session.organizationId))) {
            is ServerRead.Found -> r.value.map { JsonObject(it.data + ("id" to JsonPrimitive(it.id))) }
            is ServerRead.Failed -> return stopped(run, stillShown = false)
        }
        val then = run.loaded.copy(roster = roster, storedRoster = roster)
        val now = plan(session, then, run.stored, actor) as? Planned.Steps ?: return stopped(run, stillShown = false)
        val planned = run.steps.drop(run.next).flatMap { it.writes }.map(::same).toSet()
        run.loaded = then
        run.onEmail = now.onEmail
        run.later = now.steps.filter { step -> step.step != run.account?.step && step.writes.any { !it.optional && same(it) !in planned } }.map { it.step }
        run.steps = now.steps.map { step -> step.copy(writes = step.writes.filter { same(it) in planned }) }.filter { step -> step.writes.any { !it.optional } }
        run.next = 0
        run.again = true
        return carryOn(key, run, stillShown)
    }

    /** What makes two writes the same one; the fields of a record come from the last read. */
    private fun same(write: UserDeleteWrite) = Triple(write.op, write.path, write.deleteFields)

    /** The rest of [run]'s plan, step by step, and what follows a delete. Its [Run.running] is held. */
    private suspend fun carryOn(key: String, run: Run, stillShown: suspend () -> Boolean): UserDeleteResult {
        while (run.next < run.steps.size) {
            val writes = run.steps[run.next].writes
            val end = if (signedIn(run.session)) sendStep(run, writes) else NOT_SENT
            if (end.outcome == UserDeleteStepOutcome.DONE || (run.held == null && run.stopsNothing(writes))) {
                run.stepDone()
                continue
            }
            // The person is still there: the refusal is said as it is, and the next press reads everything again.
            if (!run.gone && run.held == null && (end.outcome == UserDeleteStepOutcome.NOT_DONE || !run.deletesAccount(writes))) {
                unfinished -= key
                return if (end.message == null) UserDeleteResult.RulesUnavailable else UserDeleteResult.Failed(end.message)
            }
            run.stop = end
            // The page closes once they are gone; until then its Delete is there to press again while it shows them.
            return if (run.gone) finish(key, run, leftWords(run, canPressAgain = false)) else stopped(run, stillShown())
        }
        val later = if (run.later.isEmpty()) null else leftMessage(run, run.later, StepEnd(UserDeleteStepOutcome.UNKNOWN), canPressAgain = false)
        return finish(key, run, later)
    }

    /** What is not sent yet, in the rulebook's words; null: nothing is left. */
    private suspend fun leftWords(run: Run, canPressAgain: Boolean): String? =
        leftMessage(run, run.steps.drop(run.next).filter { it.writes.isNotEmpty() }.map { it.step }.distinct(), run.stop, canPressAgain)

    private suspend fun leftMessage(run: Run, left: List<String>, stop: StepEnd, canPressAgain: Boolean): String? = engine.userDeleteLeftMessage(
        run.name, run.gone, left, stop.outcome ?: UserDeleteStepOutcome.UNKNOWN, stop.message ?: UserEditor.RULES_UNAVAILABLE, canPressAgain,
    ).let { if (it == null) UserEditor.RULES_UNAVAILABLE else it.value }

    /** Nothing more is sent: what is known of them, and what is left. */
    private suspend fun stopped(run: Run, stillShown: Boolean): UserDeleteResult {
        val left = leftWords(run, canPressAgain = !run.gone && stillShown)
        if (!run.gone) return UserDeleteResult.Unknown(left ?: UserEditor.RULES_UNAVAILABLE)
        val named = if (run.followed) emptySet() else run.jobs.await()
        return told(run, left, if (named == null) jobsStoppedWords(run.name, JOBS_NOT_READ) else if (named.isEmpty()) null else jobsStoppedWords(run.name, UserEditor.NOT_CONFIRMED))
    }

    /**
     * 4. Off their jobs, and the admins are told, of the person as they were (the delete is done; a refusal here is said).
     * [stopped]: what the plan left.
     */
    private suspend fun finish(key: String, run: Run, stopped: String?): UserDeleteResult {
        if (run.next == run.steps.size) unfinished -= key
        var jobsLeft: String? = null
        if (!run.followed) {
            run.followed = true
            val only = if (run.again) run.jobs.await() else null
            val removed = when {
                !signedIn(run.session) -> UserEditSave.Failed(UserEditor.NOT_CONFIRMED)
                run.again && only == null -> UserEditSave.Failed(UserEditor.JOBS_UNREAD)
                else -> jobs.remove(run.session, run.loaded, personAccessChange(DELETE), run.onEmail, only)
            }
            jobsLeft = when (removed) {
                is UserEditSave.Failed -> jobsStoppedWords(run.name, if (removed.message == UserEditor.JOBS_UNREAD) JOBS_NOT_READ else removed.message)
                UserEditSave.RulesUnavailable -> jobsStoppedWords(run.name, UserEditor.RULES_UNAVAILABLE)
                else -> null
            }
            deletedNotices.deleted(run.session, run.person)
        }
        return told(run, stopped, jobsLeft)
    }

    /** One message, as iOS: what is [left], the jobs that still name them, and a record that was not kept. */
    private suspend fun told(run: Run, left: String?, jobsLeft: String?): UserDeleteResult {
        val notice = if (run.recordSkipped && !run.recordTold) engine.textConstant(FORMER_PERSON_RECORD_SKIPPED_MESSAGE) else null
        run.recordTold = run.recordSkipped
        return UserDeleteResult.Deleted(listOfNotNull(left, jobsLeft, notice).joinToString(" ").ifEmpty { null }, complete = left == null && jobsLeft == null)
    }

    /**
     * What became of a step's writes. [outcome] null: no rulebook answer to what the server has of them. [message]: the
     * server's words, null for a missing rulebook answer. [lookedAt]: refused, and seen done on the server.
     */
    private class StepEnd(val outcome: UserDeleteStepOutcome?, val message: String? = null, val denied: Boolean = false, val lookedAt: Boolean = false)

    /** One step: its writes in one batch; refused by the security rules with an `optional` write in it, again without. */
    private suspend fun sendStep(run: Run, writes: List<UserDeleteWrite>): StepEnd {
        val first = settled(run, writes)
        val (optional, rest) = writes.partition { it.optional }
        if (first.outcome == UserDeleteStepOutcome.DONE || !first.denied || optional.isEmpty()) return first
        val again = if (rest.isEmpty()) null else settled(run, rest)
        if (again != null && again.outcome != UserDeleteStepOutcome.DONE) return again
        val record = optional.firstOrNull { it.op == UserDeleteWrite.SET }
        // Refused twice and done all the same: the first batch was the one saved, when its record is there.
        if (record != null && !(again?.lookedAt == true && serverCopy(record).state == UserDeleteLook.State.FOUND)) run.recordSkipped = true
        return StepEnd(UserDeleteStepOutcome.DONE)
    }

    /**
     * [commit], and for one that failed what the server has of it: Firestore sends a batch again when only its answer was lost
     * (a weak signal), and the rules refuse the second, as what it deletes is gone.
     *
     * With no signal it waits for the phone to be back ([RECONNECT_MILLIS]) before it looks. A transaction the signal cut off is
     * then sent once more when the server does not have it (Firestore keeps a batch and sends it itself).
     */
    private suspend fun settled(run: Run, writes: List<UserDeleteWrite>): StepEnd {
        var sent = commit(run, writes)
        if (sent is Commit.Failed && sent.cutOff) {
            val end = lookedBack(run, writes, sent)
            if (end.outcome == UserDeleteStepOutcome.DONE || !connection.value) return end
            sent = commit(run, writes)
        }
        return endOf(run, writes, sent)
    }

    private suspend fun endOf(run: Run, writes: List<UserDeleteWrite>, sent: Commit): StepEnd = when (sent) {
        Commit.Ok -> StepEnd(UserDeleteStepOutcome.DONE)
        Commit.Rules -> StepEnd(UserDeleteStepOutcome.NOT_DONE)
        is Commit.NotSent -> StepEnd(UserDeleteStepOutcome.NOT_DONE, sent.message)
        is Commit.Failed -> lookedBack(run, writes, sent)
    }

    /** What became of [writes], which [failed], from the server's copies the rulebook asks for. */
    private suspend fun lookedBack(run: Run, writes: List<UserDeleteWrite>, failed: Commit.Failed): StepEnd = coroutineScope {
        if (!failed.held) withTimeoutOrNull(RECONNECT_MILLIS) { connection.first { it } }
        val asked = engine.userDeleteLookBack(writes)
        val looks = if (failed.held) asked?.map { UserDeleteLook(it, UserDeleteLook.State.UNREACHED, unsent = true) } else asked?.map { async { if (it.path == "$USERS/${run.userId}") account(run, it) else serverCopy(it) } }?.awaitAll()
        when (val outcome = looks?.let { engine.userDeleteStepOutcome(it) }) {
            null -> StepEnd(null)
            else -> StepEnd(outcome, failed.message, failed.denied, lookedAt = outcome == UserDeleteStepOutcome.DONE)
        }
    }

    private suspend fun serverCopy(write: UserDeleteWrite): UserDeleteLook = when (val read = reads.document(write.path)) {
        is ServerRead.Found -> UserDeleteLook(write, if (read.value == null) UserDeleteLook.State.MISSING else UserDeleteLook.State.FOUND, read.value)
        is ServerRead.Failed -> UserDeleteLook(write, if (read.refused) UserDeleteLook.State.REFUSED else UserDeleteLook.State.UNREACHED)
    }

    /** The person's account as the server has it. The rules refuse a look at one that is gone; the company's list shows it is. */
    private suspend fun account(run: Run, write: UserDeleteWrite = UserDeleteWrite(UserDeleteWrite.DELETE, "$USERS/${run.userId}")): UserDeleteLook {
        val look = serverCopy(write)
        if (look.state != UserDeleteLook.State.REFUSED || !run.listedHere) return look
        val listed = reads.query(USERS, listOf("organizationId" to run.session.organizationId), inField = DOCUMENT_ID, inValues = listOf(run.userId))
        return when {
            listed is ServerRead.Found -> listed.value.firstOrNull().let { UserDeleteLook(write, if (it == null) UserDeleteLook.State.MISSING else UserDeleteLook.State.FOUND, it?.data) }
            (listed as ServerRead.Failed).refused -> look
            else -> UserDeleteLook(write, UserDeleteLook.State.UNREACHED)
        }
    }

    private sealed interface Commit {
        data object Ok : Commit
        data object Rules : Commit
        /** Not a write this app makes: nothing went to the server. */
        data class NotSent(val message: String) : Commit
        /** [cutOff]: the signal went, so the server may or may not have it. Only a transaction ends so: Firestore keeps a batch and sends it itself. */
        data class Failed(val message: String, val denied: Boolean, val cutOff: Boolean = false, /** Firestore still has it in its queue ([Run.held]). */ val held: Boolean = false) : Commit
    }

    /**
     * Sends [writes] together. A booking is deleted only with its tombstone (RULEBOOK §2), which the writer's plain batch
     * refuses, so a step that deletes bookings runs as one transaction (still all or nothing, as iOS's batch).
     *
     * A batch the server does not answer in time stays in Firestore's queue ([Run.held]): its answer is waited for a while
     * longer, and then told when it comes ([followLate]).
     */
    private suspend fun commit(run: Run, writes: List<UserDeleteWrite>): Commit {
        val session = run.session
        val tombstoned = writes.any { it.op == UserDeleteWrite.DELETE && CreateGuard.organizationCollection(it.path) in FirestoreWriter.DELETED_WITH_TOMBSTONE }
        if (tombstoned) {
            val result = writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) {
                for (w in writes) when (w.op) {
                    UserDeleteWrite.DELETE -> delete(w.path)
                    UserDeleteWrite.SET -> create(w.path, w.fields, withMetadata = false, serverTimeFields = w.serverTimestampFields)
                    UserDeleteWrite.UPDATE -> update(w.path, RulebookWrite(JsonObject(emptyMap()), w.deleteFields), withMetadata = false)
                }
            }
            return when (result) {
                is TransactionResult.Committed -> Commit.Ok
                TransactionResult.RulesUnavailable -> Commit.Rules
                TransactionResult.NotAllowed -> Commit.NotSent(NOT_ALLOWED)
                is TransactionResult.Failed -> Commit.Failed(result.message, denied = result.code == PERMISSION_DENIED, cutOff = result.code in CUT_OFF)
            }
        }
        val ops = writes.map { w ->
            when (w.op) {
                UserDeleteWrite.DELETE -> BatchWrite.DeleteDocument(w.path)
                UserDeleteWrite.SET -> BatchWrite.SetDocument(w.path, w.fields, withMetadata = false, serverTimeFields = w.serverTimestampFields)
                else -> BatchWrite.UpdateDocument(w.path, RulebookWrite(JsonObject(emptyMap()), w.deleteFields), withMetadata = false)
            }
        }
        val held = Held(writes, LateServerAnswer())
        // From the moment it is sent: Firestore shows it in every read from then on.
        run.held = held
        val result = writer.batch(ops, session.uid, SyncWriteTrigger.USER_ACTION, wait = null, onSettledAfterTimeout = held.answer.onSettled)
        if (result == WriteResult.PendingSync) {
            val answer = withTimeoutOrNull(RECONNECT_MILLIS) { Answered(held.answer.await()) }
            if (answer == null) {
                followLate(run, held)
                return Commit.Failed(UserEditor.NOT_CONFIRMED, denied = false, held = true)
            }
            run.held = null
            return answer.value?.let { refused(writes, it) } ?: Commit.Ok
        }
        run.held = null
        return commitOf(result)
    }

    /** The server's late refusal of [writes]. */
    private suspend fun refused(writes: List<UserDeleteWrite>, error: Throwable): Commit =
        commitOf(writer.outcomeOf(error, isCreate = writes.none { it.op == UserDeleteWrite.UPDATE }))

    private fun commitOf(result: WriteResult): Commit = when (result) {
        WriteResult.Saved, WriteResult.NothingToWrite -> Commit.Ok
        WriteResult.RulesUnavailable -> Commit.Rules
        // Online only: a delete the server has not confirmed is not done, as every Manage Users change.
        WriteResult.PendingSync -> Commit.Failed(UserEditor.NOT_CONFIRMED, denied = false)
        WriteResult.NotAllowed -> Commit.NotSent(NOT_ALLOWED)
        is WriteResult.Refused -> Commit.Failed(result.message, denied = false)
        is WriteResult.Failed -> Commit.Failed(result.message, denied = result.code == PERMISSION_DENIED)
    }

    /**
     * The person's rows in [collection]: read as [plan] says, each once, and kept when `personRosterRowBelongs`. A read that
     * fails is the answer, so the delete stops. Null: the rulebook had no answer.
     */
    private suspend fun rosterRows(
        org: String, collection: String, plan: PersonRosterRowsReadPlan, ids: List<String>, email: String, onEmail: AccountsOnEmail,
    ): ServerRead<List<StoredDocument>>? {
        val path = "$ORGANIZATIONS/$org/$collection"
        val found = LinkedHashMap<String, StoredDocument>()
        for (query in plan.queries) {
            when (val r = reads.query(path, inField = query.field, inValues = query.values)) {
                is ServerRead.Found -> r.value.forEach { found.putIfAbsent(it.id, it) }
                is ServerRead.Failed -> return r
            }
        }
        for (id in plan.documentIds) {
            if (id in found) continue
            when (val r = reads.document("$path/$id")) {
                is ServerRead.Found -> r.value?.let { found[id] = StoredDocument(id, it) }
                is ServerRead.Failed -> return r
            }
        }
        return ServerRead.Found(found.values.filter { engine.personRosterRowBelongs(it, ids, email, onEmail) ?: return null })
    }

    /** 1 when a document of [collection] has [field] in [values] (30 per query), 0 when none, null when a read failed. */
    private suspend fun anyUnder(org: String, collection: String, field: String, values: List<String>): Int? {
        val spellings = idSpellings(values)
        for (chunk in spellings.chunked(IN_LIMIT)) {
            when (val r = reads.query("$ORGANIZATIONS/$org/$collection", inField = field, inValues = chunk, limit = 1)) {
                is ServerRead.Found -> if (r.value.isNotEmpty()) return 1
                is ServerRead.Failed -> return null
            }
        }
        return 0
    }

    private fun failed(read: ServerRead.Failed): UserDeleteResult = UserDeleteResult.Failed(read.message)

    companion object {
        /** A step nothing was sent of: the server's answer to the one before it did not come in time. */
        private val NOT_SENT = StepEnd(UserDeleteStepOutcome.NOT_DONE, UserEditor.NOT_CONFIRMED)

        private const val USERS = "users"
        private const val ORGANIZATIONS = "organizations"
        private const val OPERATIVES = "operatives"
        private const val MANAGERS = "managers"
        private const val BOOKINGS = "bookings"
        private const val MANAGER_SITE_BOOKINGS = "managerSiteBookings"
        private const val HOLIDAY_BOOKINGS = "holidayBookings"
        private const val SETTINGS = "settings"
        private const val INVITATIONS = "invitations"
        private const val OPERATIVE_ID = "operativeId"
        private const val USER_ID = "userId"
        private const val DELETE = "delete"
        private const val PLATFORM = "android"
        private const val PERMISSION_DENIED = "permission-denied"
        private const val USER_DELETE_EMAIL_UNREAD_MESSAGE = "USER_DELETE_EMAIL_UNREAD_MESSAGE"
        private const val USER_DELETE_ROWS_UNREAD_MESSAGE = "USER_DELETE_ROWS_UNREAD_MESSAGE"
        private const val FORMER_PERSON_RECORD_SKIPPED_MESSAGE = "FORMER_PERSON_RECORD_SKIPPED_MESSAGE"
        private const val NOT_ALLOWED = "This change can't be saved."
        private const val JOBS_NOT_READ = "the jobs could not be read."

        /** Firestore's name for a document's own id in a query (`FieldPath.documentId()`). */
        private const val DOCUMENT_ID = "__name__"

        /** iOS `PersonDeleteStopped.jobsLeft`, the website's own sentence. */
        private fun jobsStoppedWords(name: String, reason: String): String =
            "$name was deleted, but removing them from their jobs failed: ${sentence(reason)} Check their jobs' managers."

        private fun sentence(reason: String): String {
            val words = reason.trim()
            return if (words.isEmpty()) "the server refused it." else if (words.last() in ".!?") words else "$words."
        }

        /** Firestore's codes for a call the network ended, and how long the rest of a delete waits for the phone to be back. */
        private val CUT_OFF = setOf("unavailable", "deadline-exceeded")
        private const val RECONNECT_MILLIS = 30_000L

        /** Firestore's `in` limit (30 values). Not a business rule. */
        private const val IN_LIMIT = 30

        /** `userDeleteRefusal`'s code for an Operatives manager and somebody who is not only an operative. */
        private const val OPERATIVES_ONLY = "operatives_only"

        /**
         * iOS `UserStore.actorManagesOperativesOnly`: a manager (not an admin, not in operative mode) with the Operatives
         * permission, from the rulebook's role (`staffAccountRoleOf`) and `canManageOperatives`. Null without an answer.
         */
        internal suspend fun actorManagesOperatives(engine: RulebookEngine, session: Session, actorRole: JsonObject): Boolean? {
            fun flag(name: String) = (actorRole[name] as? JsonPrimitive)?.takeUnless { it.isString }?.content == "true"
            if (flag("isOperativeMode") || flag("isAdmin") || flag("isSuperAdmin") || !flag("isManager")) return false
            return engine.canManageOperatives(session.userDocument)
        }

        /**
         * The question before the person of [loaded] is deleted (`deleteUserQuestion`, P483), told the same of the signed-in
         * person as `userDeleteWrites` is, since that decides whether today's bookings go, and of the person whether their own
         * company is another one (`ownCompanyIsAnother`), by the company [refusalMessage] goes by. Null without an answer.
         */
        suspend fun question(engine: RulebookEngine, session: Session, loaded: EditUserState.Ready): DeleteUserQuestion? {
            val actorRole = engine.staffAccountRoleOf(session.userDocument) ?: return null
            return engine.deleteUserQuestion(
                loaded.person, actorManagesOperatives(engine, session, actorRole) ?: return null,
                engine.ownCompanyIsAnother(session.organizationId, homeOrganizationOf(loaded.stored)) ?: return null,
            )
        }

        /**
         * `userDeleteRefusal` with its words: `Answered(message)` when the viewer may not delete [person] (the reader's person),
         * `Answered(null)` when they may (`canDeleteUser`). Null without an answer. iOS: `UserStore.userDeleteRefusalMessage`.
         * [homeOrganizationId]: the company [person]'s account names, as it is stored ([homeOrganizationOf]).
         *
         * The rule asks each person's role: `staffAccountRoleOf`, as web and iOS pass their `staffAccountRole`. [canEdit] is
         * `editUserAccess(...).canEdit`: one case still needs it. For the role "operative" with the Manager permission left on,
         * `staffAccountRoleOf` says no manager, while web's `staffAccountRole`, `editUserAccess` and `firestore.rules`
         * (`manageableOperative`) read the stored permission. So an Operatives manager is told `operatives_only` for anybody
         * whose profile is not theirs to change (known issue #462, the rest of P775).
         */
        internal suspend fun refusalMessage(
            engine: RulebookEngine,
            session: Session,
            person: JsonObject,
            homeOrganizationId: JsonElement?,
            roster: List<JsonObject>,
            creatorUserId: String?,
            actorRole: JsonObject,
            targetRole: JsonObject,
            managesOperatives: Boolean,
            canEdit: Boolean,
        ): Answered<String>? {
            val actor = userDeletePerson(JsonObject(session.user + ("id" to JsonPrimitive(session.uid))), actorRole)
            val target = userDeletePerson(person, targetRole, homeOrganizationId)
            val code = engine.userDeleteRefusal(actor, target, roster, creatorUserId, managesOperatives, session.organizationId) ?: return null
            val refused = code.value ?: if (canEdit) return Answered(null) else OPERATIVES_ONLY
            // The name as this company knows them, as on the screen (web).
            return Answered(engine.userDeleteRefusalText(refused, person.text("firstName")) ?: return null)
        }

        /**
         * The ids a delete reads the person's rows and bookings under, as web `deleteUser` and iOS
         * `UserStore.deleteReadPersonIds`: their own id and the stored document's `formerUserIds`, never same-email sibling
         * documents (other people's documents).
         */
        internal fun deleteReadPersonIds(userId: String, stored: JsonObject): List<String> {
            val out = mutableListOf(userId)
            for (value in (stored["formerUserIds"] as? JsonArray).orEmpty()) {
                val id = (value as? JsonPrimitive)?.takeIf { it.isString }?.content ?: continue
                if (id.isNotEmpty() && id !in out) out += id
            }
            return out
        }

        /** iOS `PersonRosterRows.idSpellings`: each id as stored, upper and lower case (stored ids keep their case). */
        internal fun idSpellings(ids: List<String>): List<String> {
            val out = mutableListOf<String>()
            for (id in ids) for (spelling in listOf(id, id.uppercase(), id.lowercase())) {
                if (spelling.isNotEmpty() && spelling !in out) out += spelling
            }
            return out
        }

        /**
         * A `UserDeleteBooking { id, operativeId, dateMs }` ([personField] is the person field: `operativeId`, or a manager
         * site booking's `userId`), with the stored `date` as epoch milliseconds. A booking with no date is on no day, so
         * never "from today on" (iOS reads it as the distant past): it is left out of the plan, but still counted as history.
         */
        private fun bookingRow(doc: StoredDocument, personField: String): JsonObject? {
            val date = doc.data["date"] as? JsonObject ?: return null
            val seconds = (date["seconds"] as? JsonPrimitive)?.longOrNull ?: return null
            val nanos = (date["nanoseconds"] as? JsonPrimitive)?.longOrNull ?: 0L
            return JsonObject(mapOf(
                "id" to JsonPrimitive(doc.id),
                personField to JsonPrimitive(doc.data.text(personField).orEmpty()),
                "dateMs" to JsonPrimitive(seconds * 1000 + nanos / 1_000_000),
            ))
        }
    }
}

/**
 * An Operatives or Managers row for `userDeleteWrites` and `jobManagerRemovalWrites`: its id, email, account link
 * (`personRosterRowLink`) and names, by which the rules tell whose it is. Null without an answer.
 */
internal suspend fun deleteRow(engine: RulebookEngine, row: StoredDocument): JsonObject? = JsonObject(
    storedTexts(row.data, NAME_FIELDS) + mapOf(
        "id" to JsonPrimitive(row.id),
        "email" to JsonPrimitive(row.data.text("email").orEmpty()),
        "userId" to JsonPrimitive(engine.personRosterRowLink(row) ?: return null),
    ),
)
