package us.projectplanner.android.data

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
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
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.TransactionResult
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.DeleteUserQuestion
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.UserDeleteStep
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
import us.projectplanner.android.rulebook.parseUserEmailClaim
import us.projectplanner.android.rulebook.personAccessChange
import us.projectplanner.android.rulebook.personRosterRowBelongs
import us.projectplanner.android.rulebook.personRosterRowLink
import us.projectplanner.android.rulebook.personRosterRowsReadPlan
import us.projectplanner.android.rulebook.personSignatureName
import us.projectplanner.android.rulebook.staffAccountRoleOf
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.userDeletePerson
import us.projectplanner.android.rulebook.userDeleteRefusal
import us.projectplanner.android.rulebook.userDeleteRefusalText
import us.projectplanner.android.rulebook.userDeleteWrites
import us.projectplanner.android.rulebook.userEmailClaimPath
import java.time.Instant

/** What a person delete came to. The screen words each one; none is a guess. */
sealed interface UserDeleteResult {
    /**
     * The account step and every later step the server accepted are done. [notice] is
     * `FORMER_PERSON_RECORD_SKIPPED_MESSAGE` when a former-person record was due but could not be kept. When a later step
     * was refused ([complete] false) it says first what was not removed, in iOS `PersonDeleteStopped`'s words.
     */
    data class Deleted(val notice: String? = null, val complete: Boolean = true) : UserDeleteResult

    /** Offline: a delete is online only, as iOS (its Delete is disabled offline). Nothing was written. */
    data object Offline : UserDeleteResult

    /** No rulebook answer: "Couldn't load the rules — try again". Nothing was written. */
    data object RulesUnavailable : UserDeleteResult

    /** The rulebook refused it (`userDeleteRefusal`, `lineManagerChangeBlock`): [message] its words. Nothing was written. */
    data class Refused(val message: String) : UserDeleteResult

    /** A read failed, or the server refused the account step: [message] says why. Nothing of the account was removed. */
    data class Failed(val message: String) : UserDeleteResult
}

/** Edit user's view of [UserDeleter], so its controller is tested with a fake. */
interface UserDeleting {
    suspend fun delete(session: Session, loaded: EditUserState.Ready): UserDeleteResult
}

/** Takes a deleted person off the jobs they managed ([UserEditor.removeFromManagedJobs]). */
interface ManagedJobsRemoval {
    suspend fun remove(session: Session, loaded: EditUserState.Ready, change: JsonObject): UserEditSave
}

/**
 * Delete user (parity A55, A56; RULEBOOK §11 "Deleting a person", 1.59.0 "Former people on old bookings"). The twin of
 * iOS `UserStore.deleteUser` and web `userStore.deleteUser`. Online only. Every decision is the rulebook's; this class
 * reads what the plan needs from the server and sends the plan's writes:
 *
 * 1. `userDeleteRefusal` (who may delete whom, in the words of `userDeleteRefusalText`; nobody whose own company is another
 *    one, whose whole account would go) and `lineManagerChangeBlock` (`delete`): nothing is written when either refuses.
 * 2. Server reads, as iOS: the stored `users/{id}` document; whose the company's claim on their email is
 *    (`userEmailClaimPath`, `parseUserEmailClaim`; 1.182.0, P812: two people can share an address, and `userDeleteWrites`
 *    leaves a claim that is somebody else's; unread, `USER_DELETE_EMAIL_UNREAD_MESSAGE`); the person's `operatives` /
 *    `managers` rows, read as `personRosterRowsReadPlan` says and kept when `personRosterRowBelongs` (on their email, or linked to them or filed under
 *    their id with no email); their labour and manager site bookings under their ids and those rows' ids; their
 *    pending invitations (`invitationListConstraints`; a refused query is skipped, `invitationReadErrorIsSkippable`); and
 *    whether they have leave, pay history or timesheets (`formerPersonRecordNeeded`). Any other failed read stops the
 *    delete before anything is written.
 * 3. `formerPersonRecordFields` for the person and each row when a record is needed, then `userDeleteWrites`: one batch
 *    per step, in order (bookings with their tombstones in one transaction each). The account step first, so a refusal
 *    there changes nothing; a later refused step stops the steps after it, and what they held is told. A write the plan
 *    marks `optional` (the former-person record, the `memberNames` and `memberLineManagers` entries) never stops the delete: when the security
 *    rules refuse its batch, the batch runs again without it and a dropped record is told
 *    (`FORMER_PERSON_RECORD_SKIPPED_MESSAGE`). A step the rules refuse because it was saved already, and only its answer
 *    was lost, is done ([settled]). The plan's writes carry no write metadata on web or iOS (deletes, the
 *    `members.{uid}` field delete, tombstones and records with their own server times), so none is added here.
 * 4. The jobs the person managed lose them (`changeRemovesJobManager`, `jobManagerRemovalWrites`), told when it fails, as iOS,
 *    and the admins are told of it ([ManagerRemovedNotices]) and of a deleted operative ([OperativeDeletedNotices]).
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
) : UserDeleting {

    override suspend fun delete(session: Session, loaded: EditUserState.Ready): UserDeleteResult =
        withContext(NonCancellable) { perform(session, loaded) }

    private suspend fun perform(session: Session, loaded: EditUserState.Ready): UserDeleteResult {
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

        // 2. The server reads. A failed read stops the delete (web `getDoc` throws); a record is never built from nothing.
        val stored = when (val r = reads.document("$USERS/$userId")) {
            is ServerRead.Found -> r.value ?: JsonObject(emptyMap())
            is ServerRead.Failed -> return failed(r)
        }
        val ids = deleteReadPersonIds(userId, stored)
        val emailRaw = loaded.person.text("email").orEmpty().trim()
        val emailStored = stored.text("email").orEmpty()
        // Their email: the one on screen, else the stored one, as web. As it is written, their invitations are asked for by
        // it; in small letters it decides which rows are theirs.
        val emailWritten = emailRaw.ifEmpty { emailStored.trim() }
        val email = emailWritten.lowercase()
        // Whose the claim on it is. As the other reads: when it cannot be read, nothing is deleted.
        val claimPath = engine.userEmailClaimPath(org, email) ?: return UserDeleteResult.RulesUnavailable
        val emailClaimUserId = claimPath.value?.let { path ->
            when (val r = reads.document(path)) {
                is ServerRead.Found -> (engine.parseUserEmailClaim(r.value) ?: return UserDeleteResult.RulesUnavailable).value
                is ServerRead.Failed -> return UserDeleteResult.Failed(engine.textConstant(USER_DELETE_EMAIL_UNREAD_MESSAGE) ?: return UserDeleteResult.RulesUnavailable)
            }
        }
        val rowReads = engine.personRosterRowsReadPlan(ids, listOf(emailRaw, emailStored)) ?: return UserDeleteResult.RulesUnavailable
        val operativeRows = when (val r = rosterRows(org, OPERATIVES, rowReads, ids, email)) {
            null -> return UserDeleteResult.RulesUnavailable
            is ServerRead.Found -> r.value
            is ServerRead.Failed -> return failed(r)
        }
        val managerRows = when (val r = rosterRows(org, MANAGERS, rowReads, ids, email)) {
            null -> return UserDeleteResult.RulesUnavailable
            is ServerRead.Found -> r.value
            is ServerRead.Failed -> return failed(r)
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
                is ServerRead.Failed -> return failed(r)
            }
            when (val r = reads.query("$ORGANIZATIONS/$org/$MANAGER_SITE_BOOKINGS", inField = USER_ID, inValues = chunk)) {
                is ServerRead.Found -> r.value.forEach { doc -> siteFound++; bookingRow(doc, USER_ID)?.let(site::add) }
                is ServerRead.Failed -> return failed(r)
            }
        }
        val invitations = mutableListOf<JsonObject>()
        if (emailWritten.isNotEmpty()) {
            val senders = listOfNotNull(session.uid, session.email, session.user.text("email")).map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            val queries = engine.invitationListConstraints(org, emailWritten, senders, managesOperatives) ?: return UserDeleteResult.RulesUnavailable
            val seen = mutableSetOf<String>()
            for (equals in queries) {
                if (equals.isEmpty()) continue
                when (val r = reads.query(INVITATIONS, equals = equals)) {
                    is ServerRead.Found -> r.value.filter { seen.add(it.id) }.forEach { doc ->
                        invitations += JsonObject(mapOf("id" to JsonPrimitive(doc.id), "email" to (doc.data["email"] ?: JsonPrimitive(email))))
                    }
                    is ServerRead.Failed -> {
                        val skip = engine.invitationReadErrorIsSkippable(r.code) ?: return UserDeleteResult.RulesUnavailable
                        if (!skip) return failed(r)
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
        val payHistory = engine.textConstant("PAY_RATE_HISTORY_COLLECTION") ?: return UserDeleteResult.RulesUnavailable
        val keepFormer = engine.formerPersonRecordNeeded(mapOf(
            "bookings" to labourFound,
            "managerSiteBookings" to siteFound,
            "leaveRecords" to leave,
            "payHistoryRows" to anyUnder(org, payHistory, USER_ID, allIds),
            "timesheets" to anyUnder(org, SETTINGS, USER_ID, allIds),
        )) ?: return UserDeleteResult.RulesUnavailable

        // 3. The records and the plan. Every record goes in as the plan's `optional` write; the security rules decide
        // whether this deleter may keep it (an Operatives manager may not keep a placeholder's or a row's, RULEBOOK §11),
        // and a refused one is dropped and told, as iOS tells it.
        var recordSkipped = false
        var formerPerson: JsonObject? = null
        val formerRows = LinkedHashMap<String, JsonElement>()
        if (keepFormer) {
            val record = engine.formerPersonRecordFields(formerPersonUserSource(userId, stored), session.uid)
                ?: return UserDeleteResult.RulesUnavailable
            formerPerson = record.value
            if (formerPerson == null) recordSkipped = true
            for ((collection, rows) in listOf(OPERATIVES to operativeRows, MANAGERS to managerRows)) {
                for (row in rows) {
                    val record = engine.formerPersonRecordFields(formerPersonRowSource(row.id, row.data), session.uid)
                        ?: return UserDeleteResult.RulesUnavailable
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
            "user" to userDeletePerson(JsonObject(loaded.person + ("email" to JsonPrimitive(email))), targetRole),
            "actorUserId" to JsonPrimitive(session.uid),
            "platform" to JsonPrimitive(PLATFORM),
            "roster" to JsonArray(loaded.roster),
            "bookings" to JsonArray(labour),
            "managerSiteBookings" to JsonArray(site),
            "operativeRows" to JsonArray(operativeRows.map { rosterRow(it) ?: return UserDeleteResult.RulesUnavailable }),
            // iOS (review of #490, finding 3): only admins delete `managers` rows (the security rules), so an Operatives
            // manager's plan has none; otherwise its row step is refused after `users/{id}` is gone.
            "managerRows" to JsonArray(if (managesOperatives) emptyList() else managerRows.map { rosterRow(it) ?: return UserDeleteResult.RulesUnavailable }),
            "invitations" to JsonArray(invitations),
            "emailClaimUserId" to (emailClaimUserId?.let(::JsonPrimitive) ?: JsonNull),
            // Every account of the company, the person's too; none while the server's whole list is not in (somebody else's claim then stays).
            "accountIds" to if (loaded.rosterWhole) JsonArray(loaded.storedRoster.mapNotNull { it["id"] }) else JsonNull,
            "listedInMembers" to JsonPrimitive(loaded.members?.containsKey(userId) ?: true),
            "actorManagesOperatives" to JsonPrimitive(managesOperatives),
            "nowIso" to JsonPrimitive(now().toString()),
            "tz" to JsonPrimitive(session.timeZone),
        ))
        val steps = engine.userDeleteWrites(input)?.takeIf { it.isNotEmpty() } ?: return UserDeleteResult.RulesUnavailable

        var stopped: String? = null
        for ((index, step) in steps.withIndex()) {
            when (val sent = sendStep(session, step)) {
                StepOutcome.Done -> Unit
                StepOutcome.DoneWithoutRecord -> recordSkipped = true
                StepOutcome.RulesUnavailable -> {
                    if (index == 0 || step.step == ACCOUNT) return UserDeleteResult.RulesUnavailable
                    stopped = stoppedWords(shownName(loaded, email), steps.drop(index), UserEditor.RULES_UNAVAILABLE)
                    break
                }
                // Any refused `account` step stops the delete (an Operatives manager's account step is several single
                // writes, RULEBOOK 1.31.0); a later step stops the steps after it, the person is deleted.
                is StepOutcome.Failed -> {
                    if (index == 0 || step.step == ACCOUNT) return UserDeleteResult.Failed(sent.message)
                    stopped = stoppedWords(shownName(loaded, email), steps.drop(index), sent.message)
                    break
                }
            }
        }

        // 4. Off their jobs, and the admins are told, of the person as they were (the delete is done; a refusal here is said).
        val jobsLeft = when (val removed = jobs.remove(session, loaded, personAccessChange(DELETE))) {
            is UserEditSave.Failed -> jobsStoppedWords(shownName(loaded, email), if (removed.message == UserEditor.JOBS_UNREAD) JOBS_NOT_READ else removed.message)
            UserEditSave.RulesUnavailable -> jobsStoppedWords(shownName(loaded, email), UserEditor.RULES_UNAVAILABLE)
            else -> null
        }
        deletedNotices.deleted(session, JsonObject(mapOf(
            "id" to JsonPrimitive(userId),
            "firstName" to (loaded.person["firstName"] ?: JsonNull),
            "surname" to (loaded.person["surname"] ?: JsonNull),
            "email" to JsonPrimitive(email),
            "role" to targetRole,
        )))
        val notice = if (recordSkipped) engine.textConstant(FORMER_PERSON_RECORD_SKIPPED_MESSAGE) else null
        // One message, as iOS.
        val told = listOfNotNull(stopped, jobsLeft, notice).joinToString(" ").ifEmpty { null }
        return UserDeleteResult.Deleted(told, complete = stopped == null && jobsLeft == null)
    }

    /** iOS `shownName`: the person's name, else their email. */
    private suspend fun shownName(loaded: EditUserState.Ready, email: String): String =
        engine.personSignatureName(loaded.person)?.ifBlank { null } ?: email

    private sealed interface StepOutcome {
        data object Done : StepOutcome
        data object DoneWithoutRecord : StepOutcome
        data object RulesUnavailable : StepOutcome
        data class Failed(val message: String) : StepOutcome
    }

    /** One step: its writes in one batch; refused by the security rules with an `optional` write in it, again without. */
    private suspend fun sendStep(session: Session, step: UserDeleteStep): StepOutcome {
        when (val first = settled(session, step.writes)) {
            Commit.Ok -> return StepOutcome.Done
            Commit.Rules -> return StepOutcome.RulesUnavailable
            is Commit.Failed -> {
                val optional = step.writes.filter { it.optional }
                if (!first.denied || optional.isEmpty()) return StepOutcome.Failed(first.message)
                val rest = step.writes.filterNot { it.optional }
                if (rest.isNotEmpty()) {
                    when (val again = settled(session, rest)) {
                        Commit.Ok -> Unit
                        Commit.Rules -> return StepOutcome.RulesUnavailable
                        is Commit.Failed -> return StepOutcome.Failed(again.message)
                    }
                }
                return if (optional.any { it.op == UserDeleteWrite.SET }) StepOutcome.DoneWithoutRecord else StepOutcome.Done
            }
        }
    }

    private sealed interface Commit {
        data object Ok : Commit
        data object Rules : Commit
        /** [cutOff]: the signal went, so the server may or may not have it. Only a transaction ends so: Firestore keeps a batch and sends it itself. */
        data class Failed(val message: String, val denied: Boolean, val cutOff: Boolean = false) : Commit
    }

    /**
     * [commit], and for one the security rules refused, the server's own copy: Firestore sends a batch again when only its
     * answer was lost (a weak signal), and the rules refuse the second, as what it deletes is gone. Then it was saved.
     *
     * One the signal cut off, with the person already gone, is not left half done: once the phone is back ([RECONNECT_MILLIS])
     * the server's copy is looked at the same way, and what it does not have is sent once more.
     */
    private suspend fun settled(session: Session, writes: List<UserDeleteWrite>): Commit {
        val sent = commit(session, writes)
        if (sent !is Commit.Failed || !sent.denied && !sent.cutOff) return sent
        if (sent.cutOff) withTimeoutOrNull(RECONNECT_MILLIS) { connection.first { it } } ?: return sent
        // All or nothing, so the writes that must be there answer for the optional ones.
        val needed = writes.filterNot { it.optional }.ifEmpty { writes }
        if (isDone(needed)) return Commit.Ok
        if (!sent.cutOff) return sent
        val again = commit(session, writes)
        // Refused now because the first one did arrive, and only the look at it above had failed.
        return if (again is Commit.Failed && again.denied && isDone(needed)) Commit.Ok else again
    }

    /**
     * Whether the server holds what [writes] leave behind. The rules often show nothing of an account that is gone, not even
     * that it is: a delete that cannot be looked at says nothing, so another of the writes must be seen done.
     */
    private suspend fun isDone(writes: List<UserDeleteWrite>): Boolean {
        var seen = false
        for (w in writes) when (val read = reads.document(w.path)) {
            is ServerRead.Failed -> if (w.op != UserDeleteWrite.DELETE || read.code != PERMISSION_DENIED) return false
            is ServerRead.Found -> {
                val there = read.value
                val done = when (w.op) {
                    UserDeleteWrite.DELETE -> there == null
                    UserDeleteWrite.SET -> there != null
                    else -> there != null && w.deleteFields.none { holds(there, it) }
                }
                if (!done) return false
                seen = true
            }
        }
        return seen
    }

    /** Whether [document] has a value at [field], a path with dots (`members.{uid}`). */
    private fun holds(document: JsonObject, field: String): Boolean {
        var at: JsonElement = document
        for (name in field.split('.')) at = (at as? JsonObject)?.get(name) ?: return false
        return true
    }

    /**
     * Sends [writes] together. A booking is deleted only with its tombstone (RULEBOOK §2), which the writer's plain batch
     * refuses, so a step that deletes bookings runs as one transaction (still all or nothing, as iOS's batch).
     */
    private suspend fun commit(session: Session, writes: List<UserDeleteWrite>): Commit {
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
                TransactionResult.NotAllowed -> Commit.Failed(NOT_ALLOWED, denied = false)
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
        return when (val result = writer.batch(ops, session.uid, SyncWriteTrigger.USER_ACTION, wait = null)) {
            WriteResult.Saved, WriteResult.NothingToWrite -> Commit.Ok
            WriteResult.RulesUnavailable -> Commit.Rules
            // Online only: a delete the server has not confirmed is not done, as every Manage Users change.
            WriteResult.PendingSync -> Commit.Failed(UserEditor.NOT_CONFIRMED, denied = false)
            WriteResult.NotAllowed -> Commit.Failed(NOT_ALLOWED, denied = false)
            is WriteResult.Refused -> Commit.Failed(result.message, denied = false)
            is WriteResult.Failed -> Commit.Failed(result.message, denied = result.code == PERMISSION_DENIED)
        }
    }

    /**
     * The person's rows in [collection]: read as [plan] says, each once, and kept when `personRosterRowBelongs`. A read that
     * fails is the answer, so the delete stops. Null: the rulebook had no answer.
     */
    private suspend fun rosterRows(
        org: String, collection: String, plan: PersonRosterRowsReadPlan, ids: List<String>, email: String,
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
        return ServerRead.Found(found.values.filter { engine.personRosterRowBelongs(it, ids, email) ?: return null })
    }

    /** A `UserDeleteRow { id, email, userId }`, its account link `personRosterRowLink`'s. Null without an answer. */
    private suspend fun rosterRow(row: StoredDocument): JsonObject? = JsonObject(mapOf(
        "id" to JsonPrimitive(row.id),
        "email" to JsonPrimitive(row.data.text("email").orEmpty()),
        "userId" to JsonPrimitive(engine.personRosterRowLink(row) ?: return null),
    ))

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
        private const val ACCOUNT = "account"
        private const val PLATFORM = "android"
        private const val PERMISSION_DENIED = "permission-denied"
        private const val USER_DELETE_EMAIL_UNREAD_MESSAGE = "USER_DELETE_EMAIL_UNREAD_MESSAGE"
        private const val FORMER_PERSON_RECORD_SKIPPED_MESSAGE = "FORMER_PERSON_RECORD_SKIPPED_MESSAGE"
        private const val NOT_ALLOWED = "This change can't be saved."
        private const val JOBS_NOT_READ = "the jobs could not be read."

        private const val FUTURE_BOOKINGS = "their future bookings"

        /** iOS `PersonDeleteStopped.leftWords`: what each step of `userDeleteWrites` after the account step removes. */
        private val LEFT_WORDS = mapOf(
            "bookings" to FUTURE_BOOKINGS,
            "rosterRows" to "their row in the Operatives and Managers lists",
            "invitations" to "their invitation",
        )

        /** iOS `PersonDeleteStopped.after`: [steps] (the refused one and those after it) were not sent. Null when they held nothing. */
        private fun stoppedWords(name: String, steps: List<UserDeleteStep>, reason: String): String? {
            val left = steps.filter { it.writes.isNotEmpty() }.mapNotNull { LEFT_WORDS[it.step] }.distinct()
            if (left.isEmpty()) return null
            val what = if (left.size == 1) left.single() else left.dropLast(1).joinToString(", ") + " and " + left.last()
            val check = if (FUTURE_BOOKINGS in left) " Check the schedule." else ""
            return "$name was deleted, but removing $what failed: ${sentence(reason)}$check"
        }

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
         * The question before [person] is deleted (`deleteUserQuestion`, P483), told the same of the signed-in person as
         * `userDeleteWrites` is, since that decides whether today's bookings go. Null without an answer.
         */
        suspend fun question(engine: RulebookEngine, session: Session, person: JsonObject): DeleteUserQuestion? {
            val actorRole = engine.staffAccountRoleOf(session.userDocument) ?: return null
            return engine.deleteUserQuestion(person, actorManagesOperatives(engine, session, actorRole) ?: return null)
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
