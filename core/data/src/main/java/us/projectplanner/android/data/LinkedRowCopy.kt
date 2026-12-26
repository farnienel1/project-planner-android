package us.projectplanner.android.data

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.rulebook.LinkedRosterRow
import us.projectplanner.android.rulebook.LinkedRowActor
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.flag
import us.projectplanner.android.rulebook.linkedRosterRowFor
import us.projectplanner.android.rulebook.linkedRosterRowProfileFields
import us.projectplanner.android.rulebook.parseUserEmailClaim
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.userEmailClaimPath

/** What the stored-row read found (iOS `storedOperativeRow`: the row, nil when gone, or a thrown error). */
sealed interface StoredRowRead {
    /** The row as stored, as the rulebook takes documents ([FirestoreJson.document]). */
    data class Found(val data: JsonObject) : StoredRowRead

    /** The row is gone: a profile save never creates it again (RULEBOOK §1). */
    data object Gone : StoredRowRead

    data class Failed(val message: String) : StoredRowRead
}

/** What the read of the email claims came to ([LinkedRowReads.emailClaims]). */
sealed interface LinkedRowClaims {
    /**
     * `email → userId`. A claim that can't be read is left out; null when none could be read (the rulebook then reads the
     * claim from the users documents).
     */
    data class Read(val claims: Map<String, String>?) : LinkedRowClaims

    /** The rulebook did not say where a claim is or whose it is: nothing is copied. */
    data object RulesUnavailable : LinkedRowClaims
}

/** The two Firestore reads the copy needs (iOS `LinkedRowCopyIO.emailClaims` / `.storedRow`); tests pass fakes. */
interface LinkedRowReads {
    /**
     * iOS `FirebaseBackend.linkedRowEmailClaims` / web `linkedRowEmailClaims`: `organizations/{orgId}/userEmails/{email}`'s
     * `userId` for each email.
     */
    suspend fun emailClaims(organizationId: String, emails: List<String>): LinkedRowClaims

    /** iOS `FirebaseBackend.storedOperativeRow`: `organizations/{orgId}/operatives/{rowId}` as stored. */
    suspend fun storedRow(organizationId: String, rowId: String): StoredRowRead
}

/**
 * The reads through [DocumentReader] (server, else this phone's copy; iOS `getDocument()` does the same). Where a claim is
 * and whose it is are the rulebook's (`userEmailClaimPath`, `parseUserEmailClaim`).
 */
class FirestoreLinkedRowReads(private val engine: RulebookEngine, private val reader: DocumentReader) : LinkedRowReads {
    override suspend fun emailClaims(organizationId: String, emails: List<String>): LinkedRowClaims {
        if (organizationId.isBlank() || emails.isEmpty()) return LinkedRowClaims.Read(null)
        val claims = LinkedHashMap<String, String>()
        var readAny = false
        for (email in emails) {
            val path = engine.userEmailClaimPath(organizationId, email) ?: return LinkedRowClaims.RulesUnavailable
            // No such claim (a "/" in the email): it can't be read, as on iOS where the read throws.
            when (val read = reader.serverThenCache(path.value ?: continue)) {
                is DocumentRead.Found -> {
                    readAny = true
                    val owner = engine.parseUserEmailClaim(FirestoreJson.document(read.data)) ?: return LinkedRowClaims.RulesUnavailable
                    owner.value?.let { claims[email] = it }
                }
                DocumentRead.Missing -> readAny = true
                is DocumentRead.Failed -> Unit
            }
        }
        return LinkedRowClaims.Read(claims.takeIf { readAny })
    }

    override suspend fun storedRow(organizationId: String, rowId: String): StoredRowRead {
        if (organizationId.isBlank() || rowId.isBlank() || '/' in rowId) return StoredRowRead.Gone
        return when (val read = reader.serverThenCache(operativeRowPath(organizationId, rowId))) {
            is DocumentRead.Found -> StoredRowRead.Found(FirestoreJson.document(read.data))
            DocumentRead.Missing -> StoredRowRead.Gone
            is DocumentRead.Failed -> StoredRowRead.Failed(read.error.message ?: read.error.toString())
        }
    }
}

/**
 * What My Profile hands the copy, all from the live documents through rulebook readers ([AccountData.profile]):
 *
 * @param profile the person's `users/{uid}` as `parseUserDocument` reads it (names, email, organisation, ghost,
 *   `permissions.operativeMode`, trade, pay); the new mobile number goes over its `mobileNumber`.
 * @param roster the organisation's `users` documents as `parseUserDocument` reads them (unfolded, as iOS
 *   `unfoldedOrganizationUsers`).
 * @param rows the organisation's `operatives` rows as `parseOperativeDocument` reads them.
 * @param privatePay `securitySwitchOn(platformConfig, org, "privatePay")`, and true while `platformConfig/app` has not
 *   been read (iOS `SecuritySwitchContext.privatePay || !hasRead`: no pay key is written before the switch is known).
 */
data class LinkedRowInputs(
    val profile: JsonObject,
    val roster: List<JsonObject>,
    val rows: List<JsonObject>,
    val privatePay: Boolean,
)

/**
 * What the copy of a staff save needs besides of somebody whose own company is another one (1.195.0): the emails this company
 * gave them ([emailsGivenHere]), and [previousMobile], the number they had here before the save: a row still on it loses it.
 */
data class Visitor(val emailsGivenHere: List<String>, val previousMobile: String?)

/** What the copy did (iOS `LinkedRowCopyResult`). */
sealed interface LinkedRowCopyResult {
    /** Not in operative mode: no row is kept in step (web `syncLinkedOperative`'s guard). */
    data object NotOperative : LinkedRowCopyResult

    /** `linkedRosterRowFor` answered null: no row is theirs. */
    data object NoRow : LinkedRowCopyResult

    /** The row it named is gone: never created again. */
    data class RowGone(val rowId: String) : LinkedRowCopyResult

    /** The row already matches the profile. */
    data class NothingToWrite(val rowId: String) : LinkedRowCopyResult

    data class Written(val rowId: String) : LinkedRowCopyResult

    /** The server did not confirm in time; Firestore holds the write and sends it (Pending sync). */
    data class PendingSync(val rowId: String) : LinkedRowCopyResult

    /** The rulebook did not answer: nothing was written. */
    data object RulesUnavailable : LinkedRowCopyResult

    /** A read or the write failed; [message] is Firestore's or the rulebook's. */
    data class Failed(val message: String) : LinkedRowCopyResult
}

/**
 * The profile → own Operatives row copy after My Profile saved the mobile number (RULEBOOK §11, §16; iOS
 * `UserStore.linkedRowCopy` with `FirebaseBackend+LinkedRosterRow`; web `userStore.syncLinkedOperative`). Same order as
 * iOS: operative mode only → the `userEmails` claims for the signed-in email and the person's email →
 * `linkedRosterRowFor` (actor `self`) → the stored row (gone → nothing) → `linkedRosterRowProfileFields` → one partial
 * update of `organizations/{orgId}/operatives/{rowId}` with `writeMetadataFields(uid, 'android')` and the server
 * `updatedAt` ([FirestoreWriter.update]). Nothing here decides which row or which fields.
 *
 * Web `firestore.rules` (`operatives/{operativeId}`) accepts it from the person: the stored row's email is their
 * signed-in email (which `linkedRosterRowFor` requires for a self save), and the changed keys are within
 * `LINKED_ROW_SELF_FIELDS` plus `updatedAt`, `updatedBy`, `updatedFrom` (`updatedFrom` may be `'android'`).
 *
 * The copy never undoes the profile save; a failed or unanswered copy is reported on the page.
 */
class LinkedRowCopier(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val reads: LinkedRowReads,
) {
    /**
     * My Profile's copy (actor `self`) of [mobileNumber], already saved on `users/{uid}`. [trigger] is `offlineReplay`
     * when the save was a queued change just sent ([us.projectplanner.android.data.offline.OutboxReplayer], known issue
     * #47), else `userAction`. [previousMobile]: the number they had before: in a company that is not their own a row still on it
     * loses it when it was taken off (1.195.0).
     */
    suspend fun copyOwnMobile(
        session: Session,
        inputs: LinkedRowInputs,
        mobileNumber: String,
        trigger: String = SyncWriteTrigger.USER_ACTION,
        previousMobile: String? = null,
    ): LinkedRowCopyResult {
        val trimmed = mobileNumber.trim()
        val profileData = JsonObject(inputs.profile + (MOBILE_NUMBER to (if (trimmed.isEmpty()) JsonNull else JsonPrimitive(trimmed))))
        val signedIn = session.email?.trim()?.lowercase().orEmpty()
        return copy(session, inputs, session.uid, profileData, homeOrganizationOf(session.userDocument), LinkedRowActor.SELF, signedIn, trigger, previousMobile = previousMobile)
    }

    /**
     * Edit user's copy (actor `staff`, 1.146.0 P303: RULEBOOK §11 "The save is `userProfileWriteFields`, then the
     * person's own roster row") after a staff save of [personId]'s profile. [profile] is the person as
     * `parseUserDocument` reads them with what was just saved; web `syncLinkedOperative` with `actor: 'staff'` (no
     * signed-in email; the claims for the person's email). [homeOrganizationId] is the company their account names
     * ([homeOrganizationOf]): of somebody whose own company is another one, `linkedRosterRowProfileFields` copies neither the
     * status nor the pay (1.179.0, P796); the status given here goes on their entries with `staffRowsActiveWrites` ([UserEditor],
     * 1.191.0). [previousEmail]: the email they had before this save, when it changed: their row is still on it. [visitor]: what
     * only somebody whose own company is another one has, whose details are this company's own (1.195.0).
     */
    suspend fun copyStaffSave(
        session: Session, inputs: LinkedRowInputs, personId: String, profile: JsonObject, homeOrganizationId: JsonElement?,
        previousEmail: String? = null, visitor: Visitor? = null,
    ): LinkedRowCopyResult =
        copy(session, inputs, personId, profile, homeOrganizationId, LinkedRowActor.STAFF, signedIn = null, trigger = SyncWriteTrigger.USER_ACTION, previousEmail, visitor)

    private suspend fun copy(
        session: Session,
        inputs: LinkedRowInputs,
        personId: String,
        profileData: JsonObject,
        homeOrganizationId: JsonElement?,
        actor: LinkedRowActor,
        signedIn: String?,
        trigger: String,
        previousEmail: String? = null,
        visitor: Visitor? = null,
        previousMobile: String? = visitor?.previousMobile,
    ): LinkedRowCopyResult {
        if (!copiesARow(profileData)) return LinkedRowCopyResult.NotOperative
        val organizationId = session.organizationId
        val uid = session.uid

        val profile = document(personId, profileData)
        // Every users document of the organisation but the person's own, then the saved profile (iOS `linkedRowCopy`).
        val users = inputs.roster
            .filter { !(it.text(ID) ?: "").equals(personId, ignoreCase = true) }
            .map { document(it.text(ID).orEmpty(), it) } + profile
        // The rows as web passes them: whose each is, and what `preferredOperativeRow` picks between two of one person's by
        // (1.161.0 §11: active, then the most qualifications, then the newest).
        val rows = inputs.rows.mapNotNull { row ->
            val id = row.text(ID)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            document(id, JsonObject(mapOf(
                ID to JsonPrimitive(id),
                EMAIL to (row[EMAIL] ?: JsonNull),
                LINKED_USER_ID to (row[LINKED_USER_ID] ?: JsonNull),
                IS_ACTIVE to (row[IS_ACTIVE] ?: JsonNull),
                "qualifications" to (row["qualifications"] ?: JsonNull),
                "qualificationCertificateURLs" to (row["qualificationCertificateURLs"] ?: JsonNull),
                "qualificationExpiryDates" to (row["qualificationExpiryDates"] ?: JsonNull),
                "updatedAt" to (row["updatedAtMs"] ?: JsonNull),
            )))
        }

        // A staff save asks about somebody of another company as somebody of this one: an entry linked to them, or on an email this
        // company gave them, is theirs too (web `copyProfileOntoOperativeRow`). Their own save stays as it was: the security rules decide it.
        val asked = if (visitor == null) profile else document(personId, JsonObject(profileData + ("organizationId" to JsonPrimitive(organizationId))))
        val linkedToThem = inputs.rows.filter { it.text(LINKED_USER_ID).equals(personId, ignoreCase = true) }
        val onEntries = if (visitor == null) emptyList() else visitor.emailsGivenHere + linkedToThem.map { it.text(EMAIL) }
        val claims = when (val read = reads.emailClaims(organizationId, claimEmails(listOf(signedIn, profileData.text(EMAIL), previousEmail) + onEntries))) {
            is LinkedRowClaims.Read -> read.claims
            LinkedRowClaims.RulesUnavailable -> return LinkedRowCopyResult.RulesUnavailable
        }
        val rowId = when (val answer = engine.linkedRosterRowFor(
            organizationId = organizationId,
            user = asked,
            rows = rows,
            users = users,
            emailClaims = claims,
            actor = actor,
            signedInEmail = signedIn,
            previousEmail = previousEmail,
        )) {
            null -> return LinkedRowCopyResult.RulesUnavailable
            LinkedRosterRow.None -> return LinkedRowCopyResult.NoRow
            is LinkedRosterRow.Row -> answer.id
        }
        val stored = when (val read = reads.storedRow(organizationId, rowId)) {
            StoredRowRead.Gone -> return LinkedRowCopyResult.RowGone(rowId)
            is StoredRowRead.Failed -> return LinkedRowCopyResult.Failed(read.message)
            is StoredRowRead.Found -> read.data
        }
        val answer = engine.linkedRosterRowProfileFields(profileData, stored, actor, inputs.privatePay, organizationId, homeOrganizationId, previousMobile = previousMobile)
            ?: return LinkedRowCopyResult.RulesUnavailable
        val write = RulebookWrite.fromAnswer(answer)?.nullsRemoved() ?: return LinkedRowCopyResult.RulesUnavailable
        if (write.isEmpty) return LinkedRowCopyResult.NothingToWrite(rowId)
        return when (val result = writer.update(
            path = operativeRowPath(organizationId, rowId),
            write = write,
            uid = uid,
            trigger = trigger,
            withMetadata = true,
        )) {
            WriteResult.Saved -> LinkedRowCopyResult.Written(rowId)
            WriteResult.PendingSync -> LinkedRowCopyResult.PendingSync(rowId)
            WriteResult.NothingToWrite -> LinkedRowCopyResult.NothingToWrite(rowId)
            WriteResult.RulesUnavailable -> LinkedRowCopyResult.RulesUnavailable
            // The row was deleted between the read and the write (`editOfMissingDocumentIsRefused`). Kept as Failed,
            // not RowGone: iOS `linkedRowCopy` returns `.rowGone` only when the read finds no row; a write that throws
            // for a missing row lands in its `catch` as `.failed(...)`, so the page says the copy failed there too.
            is WriteResult.Refused -> LinkedRowCopyResult.Failed(result.message)
            is WriteResult.Failed -> LinkedRowCopyResult.Failed(result.message)
            // A trigger the rulebook refuses is a programming mistake; nothing was written.
            WriteResult.NotAllowed -> LinkedRowCopyResult.Failed(NOT_SENT)
        }
    }

    companion object {
        private const val ID = "id"
        private const val EMAIL = "email"
        private const val LINKED_USER_ID = "linkedUserId"
        private const val IS_ACTIVE = "isActive"
        private const val MOBILE_NUMBER = "mobileNumber"
        private const val PERMISSIONS = "permissions"
        private const val OPERATIVE_MODE = "operativeMode"
        private const val NOT_SENT = "This change couldn't be sent."

        private fun document(id: String, data: JsonObject) = JsonObject(mapOf(ID to JsonPrimitive(id), "data" to data))

        /**
         * Whether a save of [profileData] has a roster row to copy at all. Web and iOS:
         * `user.permissions.operativeMode` (here `parseUserDocument`'s permissions, a rulebook answer). Somebody whose own
         * company is another one is on the roster at their level in the open company ([personHere]), so theirs says so here.
         */
        fun copiesARow(profileData: JsonObject): Boolean =
            (profileData[PERMISSIONS] as? JsonObject)?.flag(OPERATIVE_MODE) == true

        /**
         * iOS `LinkedRosterRowContext.claimEmails` (web `linkedRowEmailClaims`'s keys): trimmed, lower case, no blanks, no
         * repeats, in order. Text tidying for the document ids, not a rule.
         */
        fun claimEmails(emails: List<String?>): List<String> =
            emails.mapNotNull { it?.trim()?.lowercase()?.takeIf(String::isNotEmpty) }.distinct()

        /** iOS `applyLinkedOperativeRowWrite`: a `null` in `set` (none expected) is deleted, never written as null. */
        private fun RulebookWrite.nullsRemoved(): RulebookWrite {
            val nulls = set.filterValues { it is JsonNull }.keys
            if (nulls.isEmpty()) return this
            return RulebookWrite(JsonObject(set - nulls), (remove + nulls).distinct())
        }
    }
}

/** `organizations/{orgId}/operatives/{rowId}` (the path iOS and web write; plumbing). */
internal fun operativeRowPath(organizationId: String, rowId: String) = "organizations/$organizationId/operatives/$rowId"
