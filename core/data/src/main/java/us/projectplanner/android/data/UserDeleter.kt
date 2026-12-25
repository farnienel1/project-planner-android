package us.projectplanner.android.data

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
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
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.UserDeleteStep
import us.projectplanner.android.rulebook.UserDeleteWrite
import us.projectplanner.android.rulebook.canManageOperatives
import us.projectplanner.android.rulebook.formerPersonRecordFields
import us.projectplanner.android.rulebook.formerPersonRecordNeeded
import us.projectplanner.android.rulebook.formerPersonRowSource
import us.projectplanner.android.rulebook.formerPersonUserSource
import us.projectplanner.android.rulebook.invitationListConstraints
import us.projectplanner.android.rulebook.invitationReadErrorIsSkippable
import us.projectplanner.android.rulebook.lineManagerChangeBlock
import us.projectplanner.android.rulebook.personAccessChange
import us.projectplanner.android.rulebook.staffAccountRoleOf
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.userDeletePerson
import us.projectplanner.android.rulebook.userDeleteRefusal
import us.projectplanner.android.rulebook.userDeleteRefusalMessages
import us.projectplanner.android.rulebook.userDeleteWrites
import java.time.Instant

/** What a person delete came to. The screen words each one; none is a guess. */
sealed interface UserDeleteResult {
    /**
     * The account step and every later step the server accepted are done. [notice] is
     * `FORMER_PERSON_RECORD_SKIPPED_MESSAGE` when a former-person record was due but could not be kept.
     */
    data class Deleted(val notice: String? = null) : UserDeleteResult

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
 * 1. `userDeleteRefusal` (who may delete whom, `USER_DELETE_REFUSAL_MESSAGES`) and `lineManagerChangeBlock` (`delete`):
 *    nothing is written when either refuses.
 * 2. Server reads, as iOS: the stored `users/{id}` document; the person's `operatives` / `managers` rows on their email
 *    (as stored and lower case); their labour and manager site bookings under their ids and those rows' ids; their
 *    pending invitations (`invitationListConstraints`; a refused query is skipped, `invitationReadErrorIsSkippable`); and
 *    whether they have leave, pay history or timesheets (`formerPersonRecordNeeded`). Any other failed read stops the
 *    delete before anything is written.
 * 3. `formerPersonRecordFields` for the person and each row when a record is needed, then `userDeleteWrites`: one batch
 *    per step, in order (bookings with their tombstones in one transaction each). The account step first, so a refusal
 *    there changes nothing; a later refused step stops the steps after it. A write the plan marks `optional` (the
 *    former-person record, the `memberNames` and `memberLineManagers` entries) never stops the delete: when the security
 *    rules refuse its batch, the batch runs again without it and a dropped record is told
 *    (`FORMER_PERSON_RECORD_SKIPPED_MESSAGE`). The plan's writes carry no write metadata on web or iOS (deletes, the
 *    `members.{uid}` field delete, tombstones and records with their own server times), so none is added here.
 * 4. The jobs the person managed lose them (`changeRemovesJobManager`, `jobManagerRemovalWrites`), best effort, as iOS,
 *    and the admins are told of it ([ManagerRemovedNotices]).
 *
 * Runs in [NonCancellable]: leaving the page mid-delete never stops it between steps.
 */
class UserDeleter(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val reads: UserDeleteReads,
    private val jobs: ManagedJobsRemoval,
    val connection: StateFlow<Boolean>,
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
        when (val refusal = refusalMessage(engine, session, loaded.person, loaded.roster, loaded.creatorUserId, actorRole, targetRole, managesOperatives, loaded.canEdit)) {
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
        val emailValues = emailQueryValues(listOf(emailRaw, stored.text("email").orEmpty()))
        // Rows by email only: iOS also reads rows linked by id and keeps them with Swift `PersonRosterRows.belongs`, which
        // has no rulebook export (known issue #380, P480).
        val operativeRows = when (val r = rowsOnEmail(org, OPERATIVES, emailValues)) {
            is ServerRead.Found -> r.value
            is ServerRead.Failed -> return failed(r)
        }
        val managerRows = when (val r = rowsOnEmail(org, MANAGERS, emailValues)) {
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
        if (emailRaw.isNotEmpty()) {
            val senders = listOfNotNull(session.uid, session.email, session.user.text("email")).map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            val queries = engine.invitationListConstraints(org, emailRaw, senders, managesOperatives) ?: return UserDeleteResult.RulesUnavailable
            val seen = mutableSetOf<String>()
            for (equals in queries) {
                if (equals.isEmpty()) continue
                when (val r = reads.query(INVITATIONS, equals = equals)) {
                    is ServerRead.Found -> r.value.filter { seen.add(it.id) }.forEach { doc ->
                        invitations += JsonObject(mapOf("id" to JsonPrimitive(doc.id), "email" to (doc.data["email"] ?: JsonPrimitive(emailRaw.lowercase()))))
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
            "user" to userDeletePerson(loaded.person, targetRole),
            "actorUserId" to JsonPrimitive(session.uid),
            "platform" to JsonPrimitive(PLATFORM),
            "roster" to JsonArray(loaded.roster),
            "bookings" to JsonArray(labour),
            "managerSiteBookings" to JsonArray(site),
            "operativeRows" to JsonArray(operativeRows.map { rosterRow(it) }),
            // iOS (review of #490, finding 3): only admins delete `managers` rows (the security rules), so an Operatives
            // manager's plan has none; otherwise its row step is refused after `users/{id}` is gone.
            "managerRows" to JsonArray(if (managesOperatives) emptyList() else managerRows.map { rosterRow(it) }),
            "invitations" to JsonArray(invitations),
            "listedInMembers" to JsonPrimitive(loaded.members?.containsKey(userId) ?: true),
            "actorManagesOperatives" to JsonPrimitive(managesOperatives),
            "nowIso" to JsonPrimitive(now().toString()),
            "tz" to JsonPrimitive(session.timeZone),
        ))
        val steps = engine.userDeleteWrites(input)?.takeIf { it.isNotEmpty() } ?: return UserDeleteResult.RulesUnavailable

        for ((index, step) in steps.withIndex()) {
            when (val sent = sendStep(session, step)) {
                StepOutcome.Done -> Unit
                StepOutcome.DoneWithoutRecord -> recordSkipped = true
                StepOutcome.RulesUnavailable -> if (index == 0 || step.step == ACCOUNT) return UserDeleteResult.RulesUnavailable else break
                // Any refused `account` step stops the delete (an Operatives manager's account step is several single
                // writes, RULEBOOK 1.31.0); a later step stops the steps after it, the person is deleted.
                is StepOutcome.Failed -> if (index == 0 || step.step == ACCOUNT) return UserDeleteResult.Failed(sent.message) else break
            }
        }

        // 4. Off their jobs (best effort: the delete is done). The admins' `operative_deleted` notice is not sent yet
        // (known issue #381, P481).
        jobs.remove(session, loaded, personAccessChange(DELETE))
        val notice = if (recordSkipped) engine.textConstant(FORMER_PERSON_RECORD_SKIPPED_MESSAGE) else null
        return UserDeleteResult.Deleted(notice)
    }

    private sealed interface StepOutcome {
        data object Done : StepOutcome
        data object DoneWithoutRecord : StepOutcome
        data object RulesUnavailable : StepOutcome
        data class Failed(val message: String) : StepOutcome
    }

    /** One step: its writes in one batch; refused by the security rules with an `optional` write in it, again without. */
    private suspend fun sendStep(session: Session, step: UserDeleteStep): StepOutcome {
        when (val first = commit(session, step.writes)) {
            Commit.Ok -> return StepOutcome.Done
            Commit.Rules -> return StepOutcome.RulesUnavailable
            is Commit.Failed -> {
                val optional = step.writes.filter { it.optional }
                if (!first.denied || optional.isEmpty()) return StepOutcome.Failed(first.message)
                val rest = step.writes.filterNot { it.optional }
                if (rest.isNotEmpty()) {
                    when (val again = commit(session, rest)) {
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
        data class Failed(val message: String, val denied: Boolean) : Commit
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
                is TransactionResult.Failed -> Commit.Failed(result.message, denied = result.code == PERMISSION_DENIED)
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

    /** The `operatives` / `managers` rows on the person's email, each spelling (Firestore compares exactly). */
    private suspend fun rowsOnEmail(org: String, collection: String, emails: List<String>): ServerRead<List<StoredDocument>> {
        if (emails.isEmpty()) return ServerRead.Found(emptyList())
        val found = LinkedHashMap<String, StoredDocument>()
        for (chunk in emails.chunked(IN_LIMIT)) {
            when (val r = reads.query("$ORGANIZATIONS/$org/$collection", inField = EMAIL, inValues = chunk)) {
                is ServerRead.Found -> r.value.forEach { found.putIfAbsent(it.id, it) }
                is ServerRead.Failed -> return r
            }
        }
        return ServerRead.Found(found.values.toList())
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
        private const val EMAIL = "email"
        private const val DELETE = "delete"
        private const val ACCOUNT = "account"
        private const val PLATFORM = "android"
        private const val PERMISSION_DENIED = "permission-denied"
        private const val FORMER_PERSON_RECORD_SKIPPED_MESSAGE = "FORMER_PERSON_RECORD_SKIPPED_MESSAGE"
        private const val NOT_ALLOWED = "This change can't be saved."
        /** Firestore's `in` limit (30 values). Not a business rule. */
        private const val IN_LIMIT = 30

        /** `userDeleteRefusal`'s code for an Operatives manager and somebody who is not only an operative. */
        private const val OPERATIVES_ONLY = "operatives_only"

        /** iOS `UserStore.userDeleteRefusalMessage`'s words when the code has none in `USER_DELETE_REFUSAL_MESSAGES`. */
        private const val REFUSED_FALLBACK = "You do not have permission to delete this user."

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
         * `userDeleteRefusal` with its words: `Answered(message)` when the viewer may not delete [person] (the reader's person),
         * `Answered(null)` when they may (`canDeleteUser`). Null without an answer. iOS: `UserStore.userDeleteRefusalMessage`.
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
            roster: List<JsonObject>,
            creatorUserId: String?,
            actorRole: JsonObject,
            targetRole: JsonObject,
            managesOperatives: Boolean,
            canEdit: Boolean,
        ): Answered<String>? {
            val actor = userDeletePerson(JsonObject(session.user + ("id" to JsonPrimitive(session.uid))), actorRole)
            val target = userDeletePerson(person, targetRole)
            val code = engine.userDeleteRefusal(actor, target, roster, creatorUserId, managesOperatives) ?: return null
            val refused = code.value ?: if (canEdit) return Answered(null) else OPERATIVES_ONLY
            val messages = engine.userDeleteRefusalMessages() ?: return null
            return Answered(messages[refused] ?: REFUSED_FALLBACK)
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

        /** iOS `PersonRosterRows.emailQueryValues`: each email as stored and in lower case, for exact queries. */
        internal fun emailQueryValues(emails: List<String>): List<String> {
            val out = mutableListOf<String>()
            for (raw in emails) {
                val value = raw.trim()
                if (value.isEmpty()) continue
                for (spelling in listOf(value, value.lowercase())) if (spelling !in out) out += spelling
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

        /** A `UserDeleteRow { id, email, userId }`: the row's account link is iOS `PersonRosterRows.link`. */
        private fun rosterRow(row: StoredDocument): JsonObject {
            val link = listOf("linkedUserId", "userId", "uid").firstNotNullOfOrNull { row.data.text(it)?.trim()?.ifEmpty { null } }.orEmpty()
            return JsonObject(mapOf(
                "id" to JsonPrimitive(row.id),
                "email" to JsonPrimitive(row.data.text("email").orEmpty()),
                "userId" to JsonPrimitive(link),
            ))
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
