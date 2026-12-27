package us.projectplanner.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.write.BatchWrite
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.rulebook.JobManagerRemoval
import us.projectplanner.android.rulebook.AccountTypeChange
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.MemberDetailsHere
import us.projectplanner.android.rulebook.MemberDetailsRead
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.AccountsOnEmail
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.accountTypeChangeWrites
import us.projectplanner.android.rulebook.changeRemovesJobManager
import us.projectplanner.android.rulebook.editUserTradeError
import us.projectplanner.android.rulebook.detailsKeptHere
import us.projectplanner.android.rulebook.homeCompanyEditRefusal
import us.projectplanner.android.rulebook.isHomeOrganization
import us.projectplanner.android.rulebook.isSuperAdminAccount
import us.projectplanner.android.rulebook.isSuperAdminHere
import us.projectplanner.android.rulebook.jobManagerRemovalWrites
import us.projectplanner.android.rulebook.lineManagerChangeBlock
import us.projectplanner.android.rulebook.lineManagerChanged
import us.projectplanner.android.rulebook.lineManagerRequiredError
import us.projectplanner.android.rulebook.memberDetailsFromInvitation
import us.projectplanner.android.rulebook.memberDetailsNotLoadedMessage
import us.projectplanner.android.rulebook.memberLineManagerPath
import us.projectplanner.android.rulebook.memberLineManagerWriteFields
import us.projectplanner.android.rulebook.memberNameValidationError
import us.projectplanner.android.rulebook.membershipTogglesWrite
import us.projectplanner.android.rulebook.orgLineManagerEditTarget
import us.projectplanner.android.rulebook.organizationDetailsPerson
import us.projectplanner.android.rulebook.parseUserDocument
import us.projectplanner.android.rulebook.parseUserEmailClaims
import us.projectplanner.android.rulebook.ownCompanyIsAnother
import us.projectplanner.android.rulebook.permissionsWriteMap
import us.projectplanner.android.rulebook.personAccessChange
import us.projectplanner.android.rulebook.sensitiveProfileDocPath
import us.projectplanner.android.rulebook.staffRowsActiveWrites
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.userActiveWrites
import us.projectplanner.android.rulebook.userProfileWriteFields
import java.time.Instant
import java.util.UUID

/** What an Edit user save or a Change user type came to. The screen words each one; none is a guess. */
sealed interface UserEditSave {
    /** The server confirmed every write. [note] the rulebook's note (`ACCOUNT_TYPE_OTHER_COMPANY_NOTE`), when any. */
    data class Saved(val note: String? = null) : UserEditSave

    /** Nothing had changed: nothing was written (RULEBOOK §1). */
    data object NothingToSave : UserEditSave

    /** Firestore holds it and sends it when it can ("Pending sync"). */
    data object PendingSync : UserEditSave

    /** Offline: Edit user saves online only, as iOS (its Save is disabled offline). Nothing was written. */
    data object Offline : UserEditSave

    /** No rulebook answer: "Couldn't load the rules — try again". Nothing (more) was written. */
    data object RulesUnavailable : UserEditSave

    /**
     * The rulebook refused the change ([message] its words, with the people it names). Nothing was written. [rateField]:
     * the message belongs under the rate field too (`payRateRequiredError`).
     */
    data class Refused(val message: String, val rateField: Boolean = false) : UserEditSave

    /**
     * Everything was saved except the person's own roster row (RULEBOOK §11 `linkedRosterRowProfileFields`): its copy
     * failed ([reason], the server's words) or could not be made (null: no rulebook answer, or the rows not read). A
     * second Save tries the copy again ([UserEdit.retryRow]).
     */
    data class SavedRowNotUpdated(val reason: String?) : UserEditSave

    /**
     * The server refused it or it could not be sent. [partly]: an earlier write of this save was already confirmed.
     * [rowNotUpdated]: the roster row copy did not go through either (a second Save tries it again).
     */
    data class Failed(val message: String, val partly: Boolean = false, val rowNotUpdated: Boolean = false) : UserEditSave
}

/** The trade the picker chose: a `STAFF_TRADE_TYPES` value ("" for none) and "Other"'s own words ("" for none). */
data class TradePick(val preset: String, val custom: String)

/** The line managers the picker chose ([ids] candidate ids; [none] "No line manager"). */
data class LineManagerPick(val ids: List<String>, val none: Boolean)

/**
 * One Edit user save: what the screen loaded ([EditUserState.Ready]) and what changed. A null change was not touched
 * and is not written.
 */
data class UserEdit(
    val loaded: EditUserState.Ready,
    val lineManagers: LineManagerPick? = null,
    /** Every toggle the screen holds (field → on), when any toggle changed. */
    val toggles: Map<String, Boolean>? = null,
    val annualLeaveEnabled: Boolean? = null,
    val active: Boolean? = null,
    /** VAT, then UTR, as typed, when either changed; null for the one that was not touched. */
    val sensitive: Pair<String?, String?>? = null,
    /** The trade, when it was changed (only where `editUserAccess(...).sections.trade`, 1.146.0 P303). */
    val trade: TradePick? = null,
    /** The person's own leave figures that changed (parity A64; only where `editUserAccess(...).sections.allowance`). */
    val leave: LeaveEntitlementChange? = null,
    /** The last save left the person's own roster row behind ([UserEditSave.SavedRowNotUpdated]): copy it again. */
    val retryRow: Boolean = false,
    /** The save that left the row behind turned the person on or off here: their status goes with the copy made again. */
    val retryActive: Boolean = false,
    /** The employment type and rate, where the viewer may change them ([EditPay.canChange]). */
    val pay: EditPayChange? = null,
    /** This company's name for the person, where `canWriteMemberName` lets the viewer change it. */
    val name: NameEdit? = null,
    /** The mobile number as typed, when it changed ("" takes it off); only where [EditUserState.Ready.canChangeMobile]. */
    val mobile: String? = null,
    /** The email as typed, when it changed; only where [EditUserState.Ready.canChangeEmail]. */
    val email: String? = null,
    /** The signed-in person's own email as typed, when it changed: the page asks Firebase first ([OwnEmailAsking]) and takes it off; [UserEditor] never writes it. */
    val ownEmail: String? = null,
    /** With [retryRow]: the email they had before the save that left the row behind, when it changed that: the row may still be on it. */
    val retryEmail: String? = null,
    /** With [retryRow]: the mobile number that save changed here: the row may still have it as its phone (`previousMobile`, 1.195.0). */
    val retryMobile: String? = null,
    /**
     * The details typed when the person was invited, as the page filled them in (`memberDetailsFromInvitation`, 1.195.0) and
     * without those changed on it since: the page's own Save keeps them for this company. Null: none, or nothing was filled in.
     */
    val fromInvitation: JsonObject? = null,
    /**
     * The page's own Save, not Deactivate or Reactivate: a self-employed person with no rate is refused whatever else
     * changed (RULEBOOK §8 `payRateRequiredError`), where the viewer may set their pay.
     */
    val checksRate: Boolean = false,
) {
    val hasChanges: Boolean
        get() = lineManagers != null || toggles != null || annualLeaveEnabled != null || active != null || sensitive != null ||
            trade != null || leave != null || retryRow || pay != null || name != null || mobile != null || email != null || ownEmail != null ||
            fromInvitation != null || loaded.repairLevel != null
}

/**
 * The company the account of [stored], a row of the company's roster, names. The signed-in person's row in a second
 * company is the session's copy (`organizationSessionUser`): its `organizationId` is the open company, and their own is
 * in `homeOrganizationId` (null: the account names none). Nobody else's row has that key. Web `prepareSaveUser` reads the
 * stored account's `organizationId` first, and the copy's `homeOrganizationId` only when that gives nothing.
 */
internal fun homeOrganizationOf(stored: JsonObject): JsonElement? = stored["homeOrganizationId"] ?: stored["organizationId"]

/** [person] with [own], the company their account names ([homeOrganizationOf]), as its `organizationId`, as a rule told of one company reads it. */
internal fun namingOwnCompany(person: JsonObject, own: JsonElement? = homeOrganizationOf(person)): JsonObject =
    own?.let { JsonObject(person + ("organizationId" to it)) } ?: person

/** Edit user's view of [UserEditor], so its controller is tested with a fake. */
interface UserEditing {
    val connection: StateFlow<Boolean>
    suspend fun save(session: Session, edit: UserEdit): UserEditSave
    suspend fun changeType(session: Session, loaded: EditUserState.Ready, kind: String, screen: Map<String, Boolean>): UserEditSave
}

/**
 * Edit user's and Change user type's writes (parity A56; iOS `EditUserView.saveChanges` / `runPersistUserEdits` and
 * `applyChangeUserType`, web `userStore.prepareSaveUser` / `prepareChangeAccountType` / `setUserActive`). Online only.
 * Every field comes from a rulebook builder; this class only routes the answers to [FirestoreWriter]:
 *
 * 1. The line manager lock (`lineManagerChanged`, `canChangeLineManager` → `LINE_MANAGER_LOCKED_MESSAGE`) and
 *    `lineManagerRequiredError` on the person as saved, as iOS checks them first; then `payRateRequiredError`,
 *    `memberNameValidationError` and, for a changed rate, `payRateChangeWrites` (refused while the history has not loaded).
 *    A changed name, email or mobile asks `personIdentityWrites` ([identitySave]; 1.182.0, P776), which reads the other
 *    accounts and rows on their address first: one that cannot be read saves nothing.
 *    Last, `homeCompanyEditRefusal` on the fields step 3 would write on `users/{uid}`: the email of a person whose own
 *    company is another one refuses the whole save, before step 2 (RULEBOOK §11).
 * 2. A partly saved user type is finished (`accountTypeSyncState` repair → `accountTypeChangeWrites`), one batch; in step 3's
 *    for an account that names no company (1.191.0).
 * 3. The profile, one batch: `userProfileWriteFields(stored, next)` on `users/{uid}` with the write metadata, where
 *    `next` holds only the toggles that changed (`permissionsWriteMap` of the stored person against the draft; each as
 *    `{key}` and `permissions.{key}`, iOS `patchChangedUserPermissions`), `annualLeaveEnabled`, the
 *    trade (`tradeTypePreset` / `tradeTypeCustom`, null when cleared; checked first with `editUserTradeError`), the
 *    person's own leave figures and start date ([leaveEntitlementFields], checked first; only what changed) and, in
 *    the person's home organisation (`orgLineManagerEditTarget` "users"), the line manager fields
 *    (`memberLineManagerWriteFields`' three keys); elsewhere ("record") the whole `memberLineManagers/{uid}` record.
 *    A changed employment type or rate goes in the same batch ([payFields], [payWrites]: the users document, the pay
 *    profile, the new history rows and, for a rate, the pay copy `operativeProfiles/{uid}`), and so do a changed
 *    name, email and mobile: `account` on `users/{uid}` and every other document `personIdentityWrites` names (4b copies them
 *    onto their own roster row). While `privatePay` is on, and always for somebody whose own company is another one (1.189.0,
 *    `payKeptInCompanyProfile`), the pay leaves nothing for `users/{uid}`, which is then not written at all, not even with the
 *    write metadata: the account of somebody of another company is not this company's to write. What this company keeps of such a
 *    person (`detailsKeptHere`, 1.195.0) goes elsewhere in the same batch: the mobile, trade, start date, leave settings and
 *    Timesheets switch on its own record of them (`memberDetailsWrites`, [memberDetailsSplit]; nothing is saved while that could
 *    not be read), and the toggles on their membership of it (`orgMembershipWriteFields`, [membershipTogglesOp]).
 * 4. Active: `lineManagerChangeBlock` first (deactivate), then `userActiveWrites` (users documents; the membership
 *    update by admins only, as web); the jobs the person stops managing (`jobManagerRemovalWrites`) come after 4b.
 * 4b. After every save that wrote the profile or Active (and on [UserEdit.retryRow]), the person's own roster row
 *    follows the record as saved ([LinkedRowCopier.copyStaffSave]: `linkedRosterRowFor`, `linkedRosterRowProfileFields`,
 *    actor `staff`; RULEBOOK §11, web `syncLinkedOperative`). The status given here to somebody whose own company is another
 *    one goes on every Operatives and Managers entry of theirs ([staffRows]: `staffRowsActiveWrites`; 1.191.0), in one batch
 *    with the note on their membership of which ones went off. One that does not go through (or is not confirmed) never
 *    stops what follows; the save ends [UserEditSave.SavedRowNotUpdated], or a later failure says the row was left.
 * 4c. A deactivated person comes off their jobs (`jobManagerRemovalWrites`), after the row copy, and the admins are told
 *    ([ManagerRemovedNotices]).
 * 5. VAT and UTR: only the typed number, `sensitiveProfileChangeFields` over the stored `sensitiveProfileDocPath`, then the old copies on the
 *    person's `users/{uid}` removed ([TaxIdsSave]).
 *
 * Each later step runs only once the one before it is confirmed, as web `sequenceProfileSave`.
 *
 * None of it for a manager with Operatives whose own company is another one: their page saves one document ([saveNameHere], 1.201.1).
 */
class UserEditor(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val listener: PlannedListener,
    override val connection: StateFlow<Boolean>,
    private val readWaitMillis: Long = READ_WAIT_MILLIS,
    /** The copy onto the person's own roster row after a save (RULEBOOK §11); null: the row is never copied, and says so. */
    private val rowCopier: LinkedRowCopier? = null,
    /** Where a VAT / UTR save the server confirms late removes the old copies; it outlives the page. */
    private val lateScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val nowMs: () -> Long = System::currentTimeMillis,
    /** The id of a new pay-rate history row. */
    private val newId: () -> String = { UUID.randomUUID().toString() },
    /** Tells the admins when a person came off their jobs, from [lateScope] (web does not wait for it either). */
    private val removed: ManagerRemovedTelling? = null,
    /** The server's accounts and rows ([identitySave]); null: a changed name, email or mobile is not saved. */
    private val reads: UserDeleteReads? = null,
) : UserEditing, ManagedJobsRemoval {
    private val taxIds = TaxIdsSave(engine, writer, lateScope)

    /** A deleted person's jobs ([UserDeleter] step 4): `jobManagerRemovalWrites`, as after a deactivation. */
    override suspend fun remove(session: Session, loaded: EditUserState.Ready, change: JsonObject, onEmail: AccountsOnEmail, only: Set<String>?): UserEditSave =
        removeFromJobs(session, loaded, change, onEmail, only)

    override suspend fun naming(session: Session, loaded: EditUserState.Ready, change: JsonObject, onEmail: AccountsOnEmail): Set<String>? =
        (jobRemovals(session, loaded, change, onEmail) as? JobRemovals.Writes)?.writes?.mapTo(HashSet()) { it.path }

    override suspend fun save(session: Session, edit: UserEdit): UserEditSave {
        if (!edit.hasChanges) return UserEditSave.NothingToSave
        if (!connection.value) return UserEditSave.Offline
        val loaded = edit.loaded
        // A manager with Operatives whose own company is another one: only the name this company uses is on their page (1.201.1, P968).
        if (loaded.onlyNameAndQualifications) return saveNameHere(engine, writer, session, edit, NOT_CONFIRMED, readWaitMillis)
        // What this company pays them is not known: nothing of the page is worked out on it, or saved (1.189.0).
        loaded.payNotRead?.let { return UserEditSave.Refused(it) }
        // The line manager fields as the rulebook writes them (`memberLineManagerWriteFields`), for the checks and the save.
        val lineManagerRecord = edit.lineManagers?.let { pick ->
            engine.memberLineManagerWriteFields(pick.ids, pick.none, session.uid) ?: return UserEditSave.RulesUnavailable
        }
        val draft = draftPerson(loaded.person, edit, lineManagerRecord)

        // 1. The checks iOS runs before any write (`saveChanges` 1–2).
        if (edit.lineManagers != null) {
            val changed = engine.lineManagerChanged(loaded.person, draft) ?: return UserEditSave.RulesUnavailable
            if (changed && !loaded.canChangeLineManager) return UserEditSave.Refused(loaded.lineManagerLockedMessage)
        }
        val required = engine.lineManagerRequiredError(draft, loaded.roster) ?: return UserEditSave.RulesUnavailable
        required.value?.let { return UserEditSave.Refused(it) }
        if (edit.pay != null && loaded.pay?.canChange != true) return UserEditSave.RulesUnavailable
        // The one VAT and UTR document of somebody at home in another company is that company's (P796).
        if (edit.sensitive != null && loaded.sensitive == SensitiveFields.OtherCompanys) return UserEditSave.RulesUnavailable
        if ((edit.email != null && !loaded.canChangeEmail) || edit.ownEmail != null) return UserEditSave.RulesUnavailable
        if (edit.checksRate || edit.pay != null) {
            val rate = payRateRequired(engine, loaded.pay, edit.pay) ?: return UserEditSave.RulesUnavailable
            rate.value?.let { return UserEditSave.Refused(it, rateField = true) }
        }
        edit.name?.let { name ->
            if (!loaded.canWriteName) return UserEditSave.Refused(loaded.nameRefusedMessage)
            val error = engine.memberNameValidationError(name.firstName, name.surname) ?: return UserEditSave.RulesUnavailable
            error.value?.let { return UserEditSave.Refused(it) }
        }
        val payWrite = edit.pay?.let { change ->
            when (val fields = payFields(engine, writer, session, loaded, loaded.pay ?: return UserEditSave.RulesUnavailable, change, Instant.ofEpochMilli(nowMs()).toString())) {
                null -> return UserEditSave.RulesUnavailable
                is PayFields.Refused -> return UserEditSave.Refused(fields.message)
                is PayFields.Fields -> fields
            }
        }
        edit.trade?.let { trade ->
            // 1.146.0 (P303): only a trade the viewer changed is judged.
            val error = engine.editUserTradeError(
                loaded.tradePreset.ifEmpty { null }, loaded.tradeCustom.ifEmpty { null },
                trade.preset.ifEmpty { null }, trade.custom.ifEmpty { null },
            ) ?: return UserEditSave.RulesUnavailable
            error.value?.let { return UserEditSave.Refused(it) }
        }
        val leaveFields = edit.leave?.let { change ->
            val current = loaded.entitlement ?: return UserEditSave.RulesUnavailable
            when (val fields = leaveEntitlementFields(engine, current, change, loaded.leaveDefaults)) {
                null -> return UserEditSave.RulesUnavailable
                is LeaveEntitlementFields.Refused -> return UserEditSave.Refused(fields.message)
                is LeaveEntitlementFields.Fields -> fields.next
            }
        }.orEmpty()
        if (edit.active == false) {
            val block = engine.lineManagerChangeBlock(loaded.stored, loaded.storedRoster, personAccessChange(DEACTIVATE))
                ?: return UserEditSave.RulesUnavailable
            if (block.blocked) return UserEditSave.Refused(blockMessage(block.message, block.reports))
            superAdminStays(session, loaded, edit)?.let { return it }
        }

        // What this company keeps of somebody whose own company is another one, as it is stored now (1.195.0); null: nothing.
        val kept = keptHere(session, loaded) ?: return UserEditSave.RulesUnavailable
        val details = kept.details
        // Their name, email and mobile: who else is on the address is read before anything is written; unread, the rule is told so.
        // The mobile this company keeps of somebody is none of it: it is one of the details of [profileOps] (web `mobileAsOpened`).
        val identified = if (details == null) edit else edit.copy(mobile = null)
        val identity = if (identified.name == null && identified.email == null && identified.mobile == null) null
        else when (val plan = identitySave(engine, writer, reads, session, identified, nowMs())) {
            null -> return UserEditSave.RulesUnavailable
            // A roster row left behind by the save before is still left behind: the next Save tries it again.
            IdentitySave.Unread -> return UserEditSave.Failed(ADDRESS_UNREAD, rowNotUpdated = edit.retryRow)
            is IdentitySave.Refused -> return UserEditSave.Refused(plan.message)
            is IdentitySave.Writes -> plan
        }
        // The whole record as this save leaves it, for the roster row copy (§11): the checks' draft and what else changed.
        // It starts from their account as it is stored ([EditUserData]), which of another company's person has their status there,
        // but never that company's details of them (1.195.0): only what this one keeps goes on its own row.
        val profileNow = loaded.linkedRow?.profile ?: loaded.person
        val profileHere = if (details == null) profileNow
        else engine.organizationDetailsPerson(session.organizationId, profileNow, details, homeOrganizationOf(loaded.stored)) ?: return UserEditSave.RulesUnavailable

        // The person's pay copy is written with a changed rate: read before anything is written, never taken as missing.
        val payCopy = if (payWrite?.changesRate == true) {
            readPayCopy(session, loaded.stored.text("id").orEmpty()) ?: return UserEditSave.Failed(PAY_COPY_UNREAD, rowNotUpdated = edit.retryRow)
        } else null

        // The profile's writes are built, and refused, before anything is sent: a save the rulebook refuses writes nothing.
        val profile = when (val built = profileOps(session, loaded, edit, lineManagerRecord, leaveFields, payWrite, payCopy, identity, details)) {
            null -> return UserEditSave.RulesUnavailable
            is ProfileOps.Refused -> return UserEditSave.Refused(built.message)
            ProfileOps.CompanyUnread -> return companyUnread(edit.retryRow)
            is ProfileOps.Ops -> built
        }
        val saved = savedPerson(draftPerson(JsonObject(profileHere + profile.filledIn), edit, lineManagerRecord), edit, payWrite, identity?.account)

        var partly = false
        // A failure before the roster row copy: when this save already wrote something (or retries the copy), the row
        // was not updated either, so the page keeps saying so and the next Save copies it. So are the entries of somebody of
        // another company, whatever their level, while the status given here is still to go on them.
        fun stopped(out: UserEditSave): UserEditSave {
            val pending = partly || edit.retryRow || (out is UserEditSave.Failed && out.partly)
            return if (pending && out is UserEditSave.Failed && (edit.retryActive || LinkedRowCopier.copiesARow(saved))) out.copy(rowNotUpdated = true) else out
        }
        // 2. Finish a partly saved user type first (web: the type batch before the profile batch). Of somebody whose account names
        // no company it goes in the profile's own batch, so both are stored or neither (1.191.0).
        var typeOps = emptyList<BatchWrite>()
        loaded.repairLevel?.let { level ->
            val plan = when (val planned = typePlan(session, loaded, level, null)) {
                is TypePlan.Stopped -> return stopped(planned.save)
                is TypePlan.Writes -> planned
            }
            if (plan.withTheRest) typeOps = plan.ops
            else when (val out = outcome(writer.batch(plan.ops, session.uid, SyncWriteTrigger.USER_ACTION), partly = false)) {
                is UserEditSave.Saved, UserEditSave.PendingSync -> partly = true
                else -> return stopped(out)
            }
        }

        // 3. The profile batch.
        val together = profile.ops + typeOps
        if (together.isNotEmpty()) {
            when (val out = outcome(writer.batch(together, session.uid, SyncWriteTrigger.USER_ACTION), partly)) {
                is UserEditSave.Saved, UserEditSave.PendingSync -> partly = true
                else -> return stopped(out)
            }
        }

        // 4. Active / inactive: the users documents and memberships (off their jobs is step 4c).
        edit.active?.let { active ->
            when (val out = activeWrites(session, loaded, active, partly)) {
                is UserEditSave.Saved, UserEditSave.PendingSync -> partly = true
                else -> return stopped(out)
            }
        }

        // 4b. RULEBOOK §11: after every save that wrote the profile or Active, and on a retry, the person's own roster
        // row follows the record as saved (web `syncLinkedOperative` off the profile and Active writes). A copy that
        // does not go through never stops what follows; the save then ends saying so, and a second Save tries it again.
        // Then this company's own entries of somebody of another company follow the status given here (1.191.0).
        val copied = if (partly || edit.retryRow) copyRow(session, edit, saved, details) else RowCopy.Done
        val turned = staffRows(session, edit)
        val rowLeft = if (copied is RowCopy.Left) copied else turned
        fun after(out: UserEditSave): UserEditSave =
            if (out is UserEditSave.Failed && rowLeft is RowCopy.Left) out.copy(rowNotUpdated = true) else out

        // 4c. A deactivated person comes off their jobs (web `removeFromManagedJobs`) after the row copy, so a jobs read
        // or write that fails never leaves their Operatives entry active.
        if (edit.active == false) {
            val jobs = removeFromJobs(session, loaded, personAccessChange(DEACTIVATE))
            if (jobs !is UserEditSave.Saved && jobs != UserEditSave.NothingToSave) return after(jobs)
        }

        // 5. VAT and UTR.
        edit.sensitive?.let { (vat, utr) ->
            sensitiveStep(session, loaded, vat, utr, partly)?.let { out -> return after(out) }
        }
        return if (rowLeft is RowCopy.Left) UserEditSave.SavedRowNotUpdated(rowLeft.reason) else UserEditSave.Saved()
    }

    private sealed interface RowCopy {
        data object Done : RowCopy
        /** Not copied: [reason] the server's words, or null (no rulebook answer, or the rows not read). */
        data class Left(val reason: String?) : RowCopy
    }

    /** The person's own roster row from [saved] ([LinkedRowCopier.copyStaffSave], actor `staff`; RULEBOOK §11). */
    private suspend fun copyRow(session: Session, edit: UserEdit, saved: JsonObject, details: MemberDetailsHere?): RowCopy {
        val loaded = edit.loaded
        // Someone with no roster row to copy (not in operative mode) is never told their entry was not updated.
        if (!LinkedRowCopier.copiesARow(saved)) return RowCopy.Done
        val copier = rowCopier ?: return RowCopy.Left(null)
        val inputs = loaded.linkedRow ?: return RowCopy.Left(null)
        val previousEmail = edit.retryEmail ?: edit.email?.let { loaded.person.text("email") }
        val id = loaded.stored.text("id").orEmpty()
        val now = if (edit.active != null || details != null) saved else when (val read = withStatusNow(session, id, saved)) {
            is StatusNow.Unread -> return RowCopy.Left(read.reason)
            is StatusNow.Read -> read.person
        }
        val visitor = if (details == null) null
        else Visitor(emailsGivenHere(session, id) ?: return RowCopy.Left(null), edit.retryMobile ?: details.record?.text("mobileNumber"))
        val copy = copier.copyStaffSave(session, inputs, id, now, homeOrganizationOf(loaded.stored), previousEmail, visitor)
        return when (copy) {
            LinkedRowCopyResult.NotOperative, LinkedRowCopyResult.NoRow, is LinkedRowCopyResult.RowGone,
            is LinkedRowCopyResult.NothingToWrite, is LinkedRowCopyResult.Written -> RowCopy.Done
            // Not confirmed is not done, as every other write of this editor ([outcome]).
            is LinkedRowCopyResult.PendingSync -> RowCopy.Left(NOT_CONFIRMED)
            LinkedRowCopyResult.RulesUnavailable -> RowCopy.Left(null)
            is LinkedRowCopyResult.Failed -> RowCopy.Left(copy.message)
        }
    }

    private sealed interface StatusNow {
        class Read(val person: JsonObject) : StatusNow
        class Unread(val reason: String?) : StatusNow
    }

    /**
     * [saved] with the status their account has now, as a save that does not change it copies it: a colleague may have turned them on
     * or off while this one ran, and the page's older status would turn their Operatives entry back. An account that is gone says nothing.
     */
    private suspend fun withStatusNow(session: Session, personId: String, saved: JsonObject): StatusNow =
        when (val read = reads?.document("$USERS/$personId")) {
            is ServerRead.Failed -> StatusNow.Unread(read.message)
            is ServerRead.Found -> read.value?.let { account ->
                engine.parseUserDocument(personId, account, null, session.timeZone)?.let { StatusNow.Read(JsonObject(saved + (IS_ACTIVE to (it[IS_ACTIVE] ?: JsonNull)))) } ?: StatusNow.Unread(null)
            } ?: StatusNow.Read(saved)
            null -> StatusNow.Read(saved)
        }

    /** The emails this company gave [personId] (`userEmails`, by whom each is claimed); null: they could not be read. */
    private suspend fun emailsGivenHere(session: Session, personId: String): List<String>? {
        val claims = (reads?.query("$ORGANIZATIONS/${session.organizationId}/$STAFF_EMAIL_CLAIMS") as? ServerRead.Found)?.value ?: return null
        val owners = engine.parseUserEmailClaims(claims.map(StoredDocument::data)) ?: return null
        return claims.zip(owners).filter { (_, owner) -> owner.value.equals(personId, ignoreCase = true) }.map { (claim, _) -> claim.id }
    }

    /** Whether this company keeps details of the person ([details]), and what. */
    private class KeptHere(val details: MemberDetailsHere?)

    /** `detailsKeptHere`: their account names another company, so what this one knows of them is its own record, read now. Null: no answer. */
    private suspend fun keptHere(session: Session, loaded: EditUserState.Ready): KeptHere? {
        val org = session.organizationId
        if (!(engine.detailsKeptHere(org, homeOrganizationOf(loaded.stored)) ?: return null)) return KeptHere(null)
        return KeptHere(readMemberDetails(engine, reads, org, loaded.stored.text("id").orEmpty()) ?: return null)
    }

    /** One at a time: Reactivate pressed straight after Deactivate reads what Deactivate wrote (web `staffRowsQueue`). */
    private val staffRowsTurn = Mutex()

    /**
     * The status this save gave somebody of another company here, on this company's own Operatives and Managers entries for them
     * (`staffRowsActiveWrites`; RULEBOOK §11, 1.191.0; web `writeStaffRowsActive`), so that a manager, who may not read their
     * membership, sees it. Which entries went off is noted on the membership in the same batch, so that Reactivate turns on
     * those and no others. The entries, the claims and the membership are read from the server now: one that cannot be read
     * writes nothing, and the page says the entry was not updated. Nothing for anybody else: their account says it.
     */
    private suspend fun staffRows(session: Session, edit: UserEdit): RowCopy {
        val loaded = edit.loaded
        val active = edit.active ?: loaded.active.takeIf { edit.retryActive && loaded.activeKnown } ?: return RowCopy.Done
        val org = session.organizationId
        val home = homeOrganizationOf(loaded.stored)
        if (!(engine.ownCompanyIsAnother(org, home) ?: return RowCopy.Left(null))) return RowCopy.Done
        val reads = reads ?: return RowCopy.Left(null)
        val id = loaded.stored.text("id").orEmpty()
        val membershipPath = "$USERS/$id/$MEMBERSHIPS/$org"
        return staffRowsTurn.withLock {
            val (operatives, managers, claims) = listOf(STAFF_OPERATIVES, STAFF_MANAGERS, STAFF_EMAIL_CLAIMS).map { name ->
                when (val read = reads.query("$ORGANIZATIONS/$org/$name")) {
                    is ServerRead.Found -> read.value
                    is ServerRead.Failed -> return RowCopy.Left(read.message)
                }
            }
            val membership = when (val read = reads.document(membershipPath)) {
                is ServerRead.Found -> read.value
                // Who may not read it notes nothing on it, and the entries are written all the same.
                is ServerRead.Failed -> if (read.refused) null else return RowCopy.Left(read.message)
            }
            val people = loaded.storedRoster.mapNotNull { row -> row.text("id")?.let { StoredDocument(it, row) } }
            val users = engine.ownPeople(org, people) ?: return RowCopy.Left(null)
            val staff = engine.companyStaff(operatives, managers, users, claims) ?: return RowCopy.Left(null)
            val plan = engine.staffRowsActiveWrites(org, home, asStaffOf(org, StoredDocument(id, loaded.stored)), staff, membership, active, loaded.level) ?: return RowCopy.Left(null)
            val ops = mutableListOf<BatchWrite>()
            for (entry in plan.entries) {
                if (entry.collection !in STAFF_LISTS || '/' in entry.id) return RowCopy.Left(NOT_ALLOWED)
                val on = RulebookWrite(JsonObject(mapOf("isActive" to JsonPrimitive(entry.isActive))))
                ops += BatchWrite.UpdateDocument("$ORGANIZATIONS/$org/${entry.collection}/${entry.id}", on, withMetadata = true)
            }
            val note = RulebookWrite(plan.set, plan.remove)
            if (!note.isEmpty) ops += BatchWrite.UpdateDocument(membershipPath, note, withMetadata = false, serverTimeFields = listOf(UPDATED_AT))
            if (ops.isEmpty()) return RowCopy.Done
            when (val out = outcome(writer.batch(ops, session.uid, SyncWriteTrigger.USER_ACTION), partly = false)) {
                is UserEditSave.Saved -> RowCopy.Done
                is UserEditSave.Failed -> RowCopy.Left(out.message)
                else -> RowCopy.Left(null)
            }
        }
    }

    /** What the organisation's document says of its people: its `members` and who made it. */
    private class CompanyList(val members: JsonObject?, val creatorUserId: String?)

    /**
     * [CompanyList] as the page read it, else read from the server now, before somebody whose account is not this company's is
     * turned off or given another level (1.191.0; web `companyListNow`). Null: not read, so nothing may be changed.
     */
    private suspend fun companyList(session: Session, loaded: EditUserState.Ready): CompanyList? {
        if (loaded.members != null && loaded.creatorUserId != null) return CompanyList(loaded.members, loaded.creatorUserId)
        val company = readDocument("$ORGANIZATIONS/${session.organizationId}")?.firstOrNull()?.data ?: return null
        return CompanyList(company["members"] as? JsonObject, company.text("creatorUserId"))
    }

    /**
     * Why somebody whose own company is another one is not turned off here: they are this company's Super Admin
     * (`isSuperAdminHere`: its creator, never for the mark on their account), or who made the company could not be read. Null: they may be.
     * Nobody else's page offers it to a Super Admin (`editUserAccess`).
     */
    private suspend fun superAdminStays(session: Session, loaded: EditUserState.Ready, edit: UserEdit): UserEditSave? {
        val org = session.organizationId
        if (!(engine.ownCompanyIsAnother(org, homeOrganizationOf(loaded.stored)) ?: return UserEditSave.RulesUnavailable)) return null
        val company = companyList(session, loaded) ?: return companyUnread(edit.retryRow)
        return when (engine.isSuperAdminHere(org, company.creatorUserId, namingOwnCompany(loaded.stored))) {
            null -> UserEditSave.RulesUnavailable
            true -> engine.textConstant("SUPER_ADMIN_NOT_DEACTIVATED_MESSAGE")?.let { UserEditSave.Refused(it) } ?: UserEditSave.RulesUnavailable
            false -> null
        }
    }

    /** Nobody knows who made the company, or its admins: nothing was changed, in the rulebook's words (1.194.0). */
    private suspend fun companyUnread(rowNotUpdated: Boolean = false): UserEditSave =
        engine.textConstant("COMPANY_DETAILS_UNREAD_MESSAGE")?.let { UserEditSave.Failed(it, rowNotUpdated = rowNotUpdated) } ?: UserEditSave.RulesUnavailable

    /** The VAT or UTR number that was typed ([TaxIdsSave.change], `sensitiveProfileChangeFields`), then the old copies off. Null: saved. */
    private suspend fun sensitiveStep(session: Session, loaded: EditUserState.Ready, vat: String?, utr: String?, partly: Boolean): UserEditSave? {
        val personId = loaded.stored.text("id").orEmpty()
        val path = engine.sensitiveProfileDocPath(personId) ?: return failedRules(partly)
        return when (val change = taxIds.change(personId, path, vat, utr, session.uid, SyncWriteTrigger.USER_ACTION)) {
            TaxIdsChange.Saved -> null
            is TaxIdsChange.Refused -> UserEditSave.Failed(change.error, partly)
            TaxIdsChange.RulesUnavailable -> failedRules(partly)
            is TaxIdsChange.Failed -> UserEditSave.Failed(change.message, partly)
            TaxIdsChange.NotAllowed, is TaxIdsChange.Overtaken -> UserEditSave.Failed(NOT_CONFIRMED, partly)
        }
    }

    override suspend fun changeType(session: Session, loaded: EditUserState.Ready, kind: String, screen: Map<String, Boolean>): UserEditSave {
        if (!connection.value) return UserEditSave.Offline
        val change = personAccessChange(LEVEL, kind)
        val block = engine.lineManagerChangeBlock(loaded.stored, loaded.storedRoster, change) ?: return UserEditSave.RulesUnavailable
        if (block.blocked) return UserEditSave.Refused(blockMessage(block.message, block.reports))
        val plan = when (val planned = typePlan(session, loaded, kind, JsonObject(screen.mapValues { JsonPrimitive(it.value) }))) {
            is TypePlan.Stopped -> return planned.save
            is TypePlan.Writes -> planned
        }
        val out = when (val sent = outcome(writer.batch(plan.ops, session.uid, SyncWriteTrigger.USER_ACTION), partly = false)) {
            is UserEditSave.Saved -> UserEditSave.Saved(plan.note)
            else -> sent
        }
        if (out !is UserEditSave.Saved && out != UserEditSave.PendingSync) return out
        val jobs = removeFromJobs(session, loaded, change)
        return if (jobs is UserEditSave.Saved || jobs == UserEditSave.NothingToSave) out else jobs
    }

    private sealed interface TypePlan {
        /** [withTheRest]: their account names no company, so these go in one batch with the rest of the save (1.191.0). */
        class Writes(val ops: List<BatchWrite>, val note: String?, val withTheRest: Boolean) : TypePlan
        class Stopped(val save: UserEditSave) : TypePlan
    }

    /**
     * `accountTypeChangeWrites` as one batch (web `prepareChangeAccountType`, iOS `UserStore.changeAccountType`). The plan
     * is built for the id the organisation's `members` map knows for this person ([membersKeyId], iOS `membersKeyId`);
     * the person's other same-email documents of this organisation are in the roster it scans, as iOS reads them. Every
     * write must be one of the plan's kinds on the path it names for this person; anything else is refused unsent.
     *
     * Somebody whose account is not this company's (another's, or it names none): who made the company and who is on its list
     * decide what may change here, so without them nothing is changed ([companyList]; 1.191.0). Nothing is sent here.
     */
    private suspend fun typePlan(session: Session, loaded: EditUserState.Ready, kind: String, screen: JsonObject?): TypePlan {
        fun stopped(save: UserEditSave) = TypePlan.Stopped(save)
        val org = session.organizationId
        val own = namingOwnCompany(loaded.beforeTypeChange)
        val athome = engine.isHomeOrganization(own, org) ?: return stopped(UserEditSave.RulesUnavailable)
        val elsewhere = !athome && (engine.ownCompanyIsAnother(org, homeOrganizationOf(loaded.stored)) ?: return stopped(UserEditSave.RulesUnavailable))
        val company = if (athome) CompanyList(loaded.members, loaded.creatorUserId) else companyList(session, loaded) ?: return stopped(companyUnread())
        val members = company.members
        val storedId = loaded.stored.text("id").orEmpty()
        val planId = membersKeyId(storedId, sameEmailIds(loaded.person), members)
        val person = if (planId == storedId) own else JsonObject(own + ("id" to JsonPrimitive(planId)))
        val roster = loaded.storedRoster.map(::rosterRow).toMutableList()
        for (alias in listOf(storedId) + sameEmailIds(loaded.person)) {
            if (alias.equals(planId, ignoreCase = true) || roster.any { it.text("id").equals(alias, ignoreCase = true) }) continue
            val doc = readUser(alias) ?: continue
            if (engine.isSuperAdminAccount(doc) != false) continue
            val none = engine.accountsNamingNoCompany(listOf(StoredDocument(alias, doc))) ?: return stopped(UserEditSave.RulesUnavailable)
            roster += rosterRow(namingNoCompany(doc, none = none.isNotEmpty()))
        }
        val plan = when (val p = engine.accountTypeChangeWrites(person, kind, org, roster, screen, members, company.creatorUserId)) {
            null -> return stopped(UserEditSave.RulesUnavailable)
            is AccountTypeChange.Refused -> return stopped(UserEditSave.Refused(p.message))
            is AccountTypeChange.Plan -> p
        }
        val profilePaths = (listOf(planId) + roster.mapNotNull { it.text("id") }).map { "$USERS/$it".lowercase() }.toSet()
        val ops = plan.writes.map { w ->
            when (w.kind) {
                USER_PROFILE -> {
                    if (w.path.lowercase() !in profilePaths) return stopped(UserEditSave.Failed(NOT_ALLOWED))
                    BatchWrite.UpdateDocument(w.path, RulebookWrite(w.fields), withMetadata = true)
                }
                ORGANIZATION_MEMBER -> {
                    if (w.path != "$ORGANIZATIONS/$org") return stopped(UserEditSave.Failed(NOT_ALLOWED))
                    BatchWrite.UpdateDocument(w.path, RulebookWrite(w.fields), withMetadata = false)
                }
                MEMBERSHIP -> {
                    if (w.path != "$USERS/$planId/$MEMBERSHIPS/$org") return stopped(UserEditSave.Failed(NOT_ALLOWED))
                    // Not read first: a merge-set of its role and nested permissions (created when missing), as web and
                    // iOS write it. Both come from the plan; none is filled in here.
                    val role = w.role ?: return stopped(UserEditSave.RulesUnavailable)
                    val permissions = w.permissions ?: return stopped(UserEditSave.RulesUnavailable)
                    val fields = JsonObject(mapOf(
                        "organizationId" to JsonPrimitive(org),
                        "role" to JsonPrimitive(role),
                        "permissions" to permissions,
                    ))
                    BatchWrite.SetDocument(w.path, fields, withMetadata = false, merge = true, serverTimeFields = listOf(UPDATED_AT))
                }
                else -> return stopped(UserEditSave.Failed(NOT_ALLOWED))
            }
        }
        return TypePlan.Writes(ops, plan.note, withTheRest = !athome && !elsewhere)
    }

    /** The document at [path] as the server has it (none: an empty list); null when it could not be read in time. */
    private suspend fun readDocument(path: String): List<StoredDocument>? =
        withTimeoutOrNull(readWaitMillis) {
            listener.listenDocument(path).firstOrNull { !it.fromCache || it.failedSources > 0 }
        }?.takeIf { it.failedSources == 0 }?.documents

    /** `users/{id}` as the server has it (with its `id`), or null when it is missing or could not be read in time. */
    private suspend fun readUser(id: String): JsonObject? =
        readDocument("$USERS/$id")?.firstOrNull()?.let { JsonObject(it.data + ("id" to JsonPrimitive(it.id))) }

    /** The person's pay copy (`operativeProfiles/{uid}`) as the server has it; null when it could not be read in time. */
    private suspend fun readPayCopy(session: Session, personId: String): PayCopy? =
        readDocument(payCopyPath(session, personId))?.let { PayCopy(it.firstOrNull()?.data) }

    private sealed interface ProfileOps {
        /** [filledIn]: the invitation's details among them ([UserEdit.fromInvitation]). */
        data class Ops(val ops: List<BatchWrite>, val filledIn: JsonObject = JsonObject(emptyMap())) : ProfileOps
        data class Refused(val message: String) : ProfileOps

        /** Their membership of this company, where a toggle goes, could not be read. */
        data object CompanyUnread : ProfileOps
    }

    /**
     * The profile batch's writes, or the rulebook's refusal of them (null: no rulebook answer). Nothing is sent here. [details]: what
     * this company keeps of somebody whose own company is another one, null for everybody else.
     */
    private suspend fun profileOps(
        session: Session, loaded: EditUserState.Ready, edit: UserEdit, lineManagerRecord: JsonObject?, leave: Map<String, JsonElement>, pay: PayFields.Fields?, payCopy: PayCopy?,
        identity: IdentitySave.Writes?, details: MemberDetailsHere?,
    ): ProfileOps? {
        val id = loaded.stored.text("id").orEmpty()
        val org = session.organizationId
        val home = homeOrganizationOf(loaded.stored)
        val next = LinkedHashMap<String, JsonElement>()
        val ops = mutableListOf<BatchWrite>()
        // An admin's change of a toggle of theirs here goes on their membership; anybody else's is refused as one on the account.
        val onMembership = details != null && loaded.sections.adminMembershipWrite
        edit.toggles?.takeIf { onMembership }?.let { toggles ->
            when (val op = membershipToggles(session, loaded, toggles) ?: return null) {
                MembershipToggles.Unread -> return ProfileOps.CompanyUnread
                is MembershipToggles.Write -> op.op?.let(ops::add)
            }
        }
        edit.toggles?.takeUnless { onMembership }?.let { toggles ->
            // Only the toggles whose rulebook value changed, never one the stored document merely lacks: `firestore.rules`
            // lets a manager with Operatives change a fixed list of an operative's keys, and one key outside it refuses
            // the whole save (known issue #717). Dotted, so another device's change to another toggle stays.
            val before = engine.permissionsWriteMap(loaded.stored, loaded.level) ?: return null
            val after = engine.permissionsWriteMap(withToggles(loaded.stored, toggles), loaded.level) ?: return null
            after.filter { (key, value) -> before[key] != value }.forEach { (key, value) ->
                next[key] = value
                next["permissions.$key"] = value
            }
        }
        // What the invitation said, asked again of the record as it is now: an admin may have set a detail since (web `setHereSinceOpened`).
        val filledIn = edit.fromInvitation?.takeIf { details != null }?.let { filled ->
            if (details?.read != MemberDetailsRead.Loaded) return ProfileOps.Refused(engine.memberDetailsNotLoadedMessage() ?: return null)
            engine.memberDetailsFromInvitation(org, JsonObject(filled + ("organizationId" to JsonPrimitive(org))), details.record) ?: return null
        } ?: JsonObject(emptyMap())
        next.putAll(filledIn)
        edit.annualLeaveEnabled?.let { next["annualLeaveEnabled"] = JsonPrimitive(it) }
        edit.trade?.let { next.putAll(tradeFields(it)) }
        if (details != null) edit.mobile?.let { next.putAll(mobileFields(it)) }
        next.putAll(leave)
        if (edit.lineManagers != null) {
            val record = lineManagerRecord ?: return null
            val target = engine.orgLineManagerEditTarget(org, home) ?: return null
            when (target.value) {
                TARGET_USERS -> LINE_MANAGER_FIELDS.forEach { key -> next[key] = record[key] ?: JsonNull }
                TARGET_RECORD -> {
                    val path = engine.memberLineManagerPath(org, id) ?: return null
                    ops += BatchWrite.SetDocument(path, record, withMetadata = false, serverTimeFields = listOf(UPDATED_AT))
                }
                else -> return ProfileOps.Refused(engine.textConstant("ORG_LINE_MANAGER_HOME_UNKNOWN_MESSAGE") ?: return null)
            }
        }
        identity?.let { ops += it.ops }
        pay?.let { next.putAll(it.next) }
        val own = identity?.account ?: NO_WRITE
        if (next.isNotEmpty() || !own.isEmpty) {
            // A pay change is compared with the record the page started from (this company's pay profile laid over where the pay
            // is kept on it, §8 `payEditorStartingValues`); it differs from the stored document in the pay fields and in naming their own company.
            val opened = if (pay != null) loaded.pay?.record ?: return null else loaded.stored
            // Of somebody whose details are kept here, those of the record as it is now, never the account's (1.195.0).
            val before = if (details == null) opened else engine.organizationDetailsPerson(org, opened, details, home) ?: return null
            val change = if (next.isEmpty()) NO_WRITE else RulebookWrite.fromAnswer(engine.userProfileWriteFields(before, JsonObject(next)) ?: return null) ?: return null
            // With what `personIdentityWrites` changes on it: one update of the document.
            var write = RulebookWrite(JsonObject(change.set + own.set), (change.remove + own.remove).distinct())
            var refused = emptyList<String>()
            if (details != null) {
                // Never against details that were not read: what is not there could not be told from what is empty.
                if (details.read != MemberDetailsRead.Loaded) {
                    val asked = JsonObject(next.filterValues { it !is JsonNull })
                    val touched = split(session, loaded, asked, (next.keys - asked.keys).toList()) ?: return null
                    if (touched.record != null || touched.refused.isNotEmpty()) return ProfileOps.Refused(engine.memberDetailsNotLoadedMessage() ?: return null)
                }
                val split = split(session, loaded, write.set, write.remove) ?: return null
                write = RulebookWrite(split.account.set, split.account.remove)
                refused = split.refused
                split.record?.let(ops::add)
            }
            if (!write.isEmpty || refused.isNotEmpty()) {
                // §11: what is on the account is the person's own company's to change (web `prepareSaveUser`). Asked of the whole
                // change, the pay included: with `privatePay` the rule says whether that is on the account.
                val refusal = engine.homeCompanyEditRefusal(
                    org, home, write.set.keys + write.remove + refused, edit.name?.firstName ?: loaded.person.text("firstName"),
                    loaded.pay?.privatePay, loaded.isSelf,
                ) ?: return null
                refusal.value?.let { return ProfileOps.Refused(it) }
                if (refused.isNotEmpty()) return ProfileOps.Refused(NOT_ALLOWED)
            }
            if (pay != null) {
                val split = payWrites(engine, writer, session, id, loaded.pay?.privatePay ?: return null, write, pay, payCopy, newId) ?: return null
                write = split.onUser
                ops += split.ops
            }
            if (!write.isEmpty) ops.add(0, BatchWrite.UpdateDocument("$USERS/$id", write, withMetadata = true, tokens = pay?.tokens.orEmpty()))
        }
        return ProfileOps.Ops(ops, filledIn)
    }

    private suspend fun split(session: Session, loaded: EditUserState.Ready, set: JsonObject, remove: List<String>): MemberDetailsSplit? =
        memberDetailsSplit(
            engine, writer, session.organizationId, homeOrganizationOf(loaded.stored), loaded.stored.text("id").orEmpty(),
            set, remove, serverTimeFields = emptyList(), writerUserId = session.uid, writerIsAdmin = loaded.sections.adminMembershipWrite,
        )

    private sealed interface MembershipToggles {
        data object Unread : MembershipToggles

        /** [op] null: nothing to write. */
        class Write(val op: BatchWrite?) : MembershipToggles
    }

    /**
     * What [toggles], the page's switches, change on the person's membership of this company (RULEBOOK §14, 1.195.0): only those
     * that differ from what the page showed, over the membership as it is stored now ([membershipTogglesOp]). Null: no answer.
     */
    private suspend fun membershipToggles(session: Session, loaded: EditUserState.Ready, toggles: Map<String, Boolean>): MembershipToggles? {
        val shown = withToggles(loaded.stored, loaded.permissionRows.associate { it.field to it.value })
        val before = engine.permissionsWriteMap(shown, loaded.level) ?: return null
        val after = engine.permissionsWriteMap(withToggles(shown, toggles), loaded.level) ?: return null
        val changed = after.filter { (key, value) -> before[key] != value }
        if (changed.isEmpty()) return MembershipToggles.Write(null)
        val path = "$USERS/${loaded.stored.text("id").orEmpty()}/$MEMBERSHIPS/${session.organizationId}"
        val stored = when (val read = reads?.document(path)) {
            is ServerRead.Found -> read.value
            is ServerRead.Failed, null -> return MembershipToggles.Unread
        }
        val write = engine.membershipTogglesWrite(session.organizationId, stored, changed, after, loaded.level, loaded.active) ?: return null
        return MembershipToggles.Write(write.value?.let { membershipTogglesOp(path, session.organizationId, it) })
    }

    /** `userActiveWrites`, then the jobs a deactivated person stops managing. */
    private suspend fun activeWrites(session: Session, loaded: EditUserState.Ready, active: Boolean, partly: Boolean): UserEditSave {
        val writes = engine.userActiveWrites(session.organizationId, rosterRow(loaded.stored), active, loaded.storedRoster.map(::rosterRow)) ?: return failedRules(partly)
        val profiles = writes.filter { it.kind == USER_PROFILE }
            .map { BatchWrite.UpdateDocument(it.path, RulebookWrite(it.fields), withMetadata = false, serverTimeFields = listOf(UPDATED_AT)) }
        // Web `setUserActive`: memberships are admin writes (`editUserAccess(...).sections.adminMembershipWrite`, 1.128.0
        // P226); a manager with the Operatives toggle writes the users documents only.
        val memberships = if (loaded.sections.adminMembershipWrite) writes.filter { it.kind == MEMBERSHIP } else emptyList()
        var sent = partly
        if (profiles.isNotEmpty()) {
            when (val out = outcome(writer.batch(profiles, session.uid, SyncWriteTrigger.USER_ACTION), sent)) {
                is UserEditSave.Saved, UserEditSave.PendingSync -> sent = true
                else -> return out
            }
        }
        for (m in memberships) {
            // An update, never a create: a missing membership stays missing. With users documents written, its
            // refusal is skipped (web `setUserActive`, iOS).
            val result = writer.update(m.path, RulebookWrite(m.fields), session.uid, SyncWriteTrigger.USER_ACTION, withMetadata = false, serverTimeFields = listOf(UPDATED_AT))
            val out = outcome(result, sent)
            if (out is UserEditSave.Saved || out == UserEditSave.PendingSync) sent = true
            else if (profiles.isEmpty()) return out
        }
        return UserEditSave.Saved()
    }

    /**
     * `jobManagerRemovalWrites` over every job of the organisation, read from the server (web `removeFromManagedJobs`,
     * iOS `UserStore.removeFromManagedJobs`), as one batch. [UserEditSave.NothingToSave] when the person manages none.
     * Once the server has it, the admins get the `job_manager_removed` notice ([ManagerRemovedNotices]). [onEmail], after a
     * delete: somebody else on the same email keeps their jobs. [only]: no other job than these paths.
     */
    private suspend fun removeFromJobs(
        session: Session, loaded: EditUserState.Ready, change: JsonObject, onEmail: AccountsOnEmail? = null, only: Set<String>? = null,
    ): UserEditSave {
        val writes = when (val found = jobRemovals(session, loaded, change, onEmail)) {
            is JobRemovals.Stopped -> return found.save
            is JobRemovals.Writes -> found.writes.filter { only == null || it.path in only }
        }
        if (writes.isEmpty()) return UserEditSave.NothingToSave
        val ops = writes.map { BatchWrite.UpdateDocument(it.path, RulebookWrite(it.set, it.remove), withMetadata = true) }
        val out = outcome(writer.batchInChunks(ops, session.uid, SyncWriteTrigger.USER_ACTION).let { run ->
            run.stoppedWith ?: if (run.pendingSync) WriteResult.PendingSync else WriteResult.Saved
        }, partly = true)
        if (out is UserEditSave.Saved) removed?.let { lateScope.launch { it.tell(session, loaded.stored, writes.size) } }
        return out
    }

    private sealed interface JobRemovals {
        class Writes(val writes: List<JobManagerRemoval>) : JobRemovals
        class Stopped(val save: UserEditSave) : JobRemovals
    }

    private suspend fun jobRemovals(session: Session, loaded: EditUserState.Ready, change: JsonObject, onEmail: AccountsOnEmail?): JobRemovals {
        val noRules = JobRemovals.Stopped(failedRules(true))
        val unread = JobRemovals.Stopped(UserEditSave.Failed(JOBS_UNREAD, partly = true))
        val removes = engine.changeRemovesJobManager(loaded.stored, change) ?: return noRules
        if (!removes) return JobRemovals.Writes(emptyList())
        val org = session.organizationId
        suspend fun read(collection: String): List<StoredDocument>? =
            withTimeoutOrNull(readWaitMillis) {
                listener.listen(org, listOf(PlannedQuery.All(collection))).first { !it.fromCache || it.failedSources > 0 }
            }?.takeIf { it.failedSources == 0 }?.documents
        val projects = read(PROJECTS) ?: return unread
        val smallWorks = read(SMALL_WORKS) ?: return unread
        val managers = read(MANAGERS).orEmpty()
        val jobs = projects.map { job(it, PROJECTS) } + smallWorks.map { job(it, SMALL_WORKS) }
        val roster = loaded.storedRoster
        val rows = managers.map { deleteRow(engine, it) ?: return noRules }
        val writes = engine.jobManagerRemovalWrites(org, loaded.stored, change, jobs, roster, rows, onEmail) ?: return noRules
        return JobRemovals.Writes(writes)
    }

    private fun job(doc: StoredDocument, collection: String) = JsonObject(buildMap {
        put("id", JsonPrimitive(doc.id))
        put("collection", JsonPrimitive(collection))
        JOB_MANAGER_FIELDS.forEach { key -> doc.data[key]?.let { put(key, it) } }
    })

    private fun outcome(result: WriteResult, partly: Boolean): UserEditSave = when (result) {
        WriteResult.Saved -> UserEditSave.Saved()
        WriteResult.NothingToWrite -> UserEditSave.Saved()
        // Online only (RULEBOOK §2): a write the server has not confirmed is not saved, as Add user.
        WriteResult.PendingSync -> UserEditSave.Failed(NOT_CONFIRMED, partly)
        WriteResult.RulesUnavailable -> failedRules(partly)
        WriteResult.NotAllowed -> UserEditSave.Failed(NOT_ALLOWED, partly)
        is WriteResult.Refused -> UserEditSave.Failed(result.message, partly)
        is WriteResult.Failed -> UserEditSave.Failed(result.message, partly)
    }

    private fun failedRules(partly: Boolean): UserEditSave =
        if (partly) UserEditSave.Failed(RULES_UNAVAILABLE, partly = true) else UserEditSave.RulesUnavailable

    companion object {
        /** iOS waits for the server's read of the jobs; the same bound as [FirestoreWriter.DEFAULT_WAIT_MILLIS]. */
        const val READ_WAIT_MILLIS = FirestoreWriter.DEFAULT_WAIT_MILLIS

        private val NO_WRITE = RulebookWrite(JsonObject(emptyMap()))
        private const val USERS = "users"
        private const val USER_PROFILE = "userProfile"
        private const val MEMBERSHIP = "membership"
        private const val ORGANIZATION_MEMBER = "organizationMember"
        private const val ORGANIZATIONS = "organizations"
        private const val MEMBERSHIPS = "orgMemberships"
        private const val UPDATED_AT = "updatedAt"
        private const val IS_ACTIVE = "isActive"
        private const val LEVEL = "level"
        private const val DEACTIVATE = "deactivate"
        private const val TARGET_USERS = "users"
        private const val TARGET_RECORD = "record"
        private const val PROJECTS = "projects"
        private const val SMALL_WORKS = "smallWorks"
        private const val MANAGERS = "managers"
        internal const val RULES_UNAVAILABLE = "Couldn't load the rules — try again"
        const val NOT_ALLOWED = "This change can't be saved."
        const val NOT_CONFIRMED = "The server did not confirm the save. Check your connection and try again."
        private val STAFF_LISTS = setOf(STAFF_OPERATIVES, STAFF_MANAGERS)
        /** Nothing was sent: the person's account could not be read. */
        const val PROFILE_UNREAD = "Their profile could not be read, so nothing was saved. Check your connection and try again."
        internal const val PAY_COPY_UNREAD = "Their pay could not be read, so nothing was saved. Check your connection and save again."
        internal const val ADDRESS_UNREAD = "The other records with this email could not be read, so nothing was saved. Check your connection and save again."
        internal const val JOBS_UNREAD = "Saved, but the jobs this person managed could not be read, so they are still named on them. Try again online."

        /** `LINE_MANAGER_WRITE_GROUP`'s keys, the shape `memberLineManagerWriteFields` gives. */
        val LINE_MANAGER_FIELDS = listOf("assignedManagerUserIds", "assignedManagerUserId", "hasNoLineManager")

        /** The job fields `jobManagerRemovalWrites` reads (`JobManagerRemovalJob`). */
        private val JOB_MANAGER_FIELDS = listOf("managerId", "managerIds", "managerUserIds", "assignedManagerUserIds")

        /** iOS `lineManagerChangeBlockMessage`: the rulebook's message, then each report's name on its own line. */
        internal fun blockMessage(message: String?, reports: List<String>): String {
            val names = reports.joinToString("\n") { "• $it" }
            return listOfNotNull(message, names.ifEmpty { null }).joinToString("\n\n")
        }

        /**
         * iOS `UserStore.membersKeyId`: the id the organisation's `members` map is keyed by — the person's own id when the
         * map has it (or there is no map), else the first of their same-email ids it has. It only picks which of the
         * person's own document ids the plan is built for.
         */
        internal fun membersKeyId(id: String, sameEmailIds: List<String>, members: JsonObject?): String {
            if (members == null || members.isEmpty()) return id
            fun isKey(candidate: String) = members.keys.any { it.trim().equals(candidate, ignoreCase = true) }
            if (isKey(id)) return id
            return sameEmailIds.firstOrNull(::isKey) ?: id
        }

        /** The parsed person's `sameEmailUserIds` (the reader's list; empty when it has none). */
        internal fun sameEmailIds(person: JsonObject): List<String> =
            (person["sameEmailUserIds"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content?.trim()?.ifEmpty { null } }

        /**
         * A person as `userActiveWrites` and `accountTypeChangeWrites` take them: `organizationId` is their account's own company,
         * and a row that says it names none (`accountNamesNoCompany`, 1.197.0) says so here too.
         */
        private fun rosterRow(row: JsonObject) = namingNoCompany(
            JsonObject(mapOf("id" to (row["id"] ?: JsonNull), "email" to (row["email"] ?: JsonNull), "organizationId" to (homeOrganizationOf(row) ?: JsonNull))),
            none = namesNoCompany(row),
        )

        /**
         * The trade as `userProfileWriteFields` takes it: what was typed without the spaces around it, null when cleared
         * (the builder then removes the stored field; RULEBOOK §11).
         */
        internal fun tradeFields(trade: TradePick): Map<String, JsonElement> = mapOf(
            TRADE_PRESET to (trade.preset.trim().ifEmpty { null }?.let(::JsonPrimitive) ?: JsonNull),
            TRADE_CUSTOM to (trade.custom.trim().ifEmpty { null }?.let(::JsonPrimitive) ?: JsonNull),
        )

        /** The mobile number as it is stored, as [tradeFields]: null when cleared. */
        internal fun mobileFields(typed: String): Map<String, JsonElement> =
            mapOf("mobileNumber" to (typed.trim().ifEmpty { null }?.let(::JsonPrimitive) ?: JsonNull))

        private const val TRADE_PRESET = "tradeTypePreset"
        private const val TRADE_CUSTOM = "tradeTypeCustom"

        /** The stored person with the screen's toggles, top level and under `permissions` (the builder's draft). */
        fun withToggles(stored: JsonObject, toggles: Map<String, Boolean>): JsonObject {
            val map = LinkedHashMap((stored["permissions"] as? JsonObject).orEmpty())
            val out = LinkedHashMap<String, JsonElement>(stored)
            toggles.forEach { (key, on) -> map[key] = JsonPrimitive(on); out[key] = JsonPrimitive(on) }
            out["permissions"] = JsonObject(map)
            return JsonObject(out)
        }

        /**
         * The parsed person as this save would leave them (`lineManagerRequiredError`'s input, as iOS passes it): the
         * toggles, the line manager fields exactly as `memberLineManagerWriteFields` answered them ([lineManagerRecord];
         * null leaves them), and Active. The roster row copy adds the allowance and the trade ([savedPerson]).
         */
        fun draftPerson(person: JsonObject, edit: UserEdit, lineManagerRecord: JsonObject?): JsonObject {
            var out = edit.toggles?.let { withToggles(person, it) } ?: person
            lineManagerRecord?.let { record ->
                out = JsonObject(out + LINE_MANAGER_FIELDS.associateWith { key -> record[key] ?: JsonNull })
            }
            edit.active?.let { out = JsonObject(out + ("isActive" to JsonPrimitive(it))) }
            return out
        }

        /**
         * [draft] ([draftPerson]) with this save's allowance, trade, name, mobile, pay and the email [account] leaves on their
         * record: what the roster row copy starts from (§11).
         */
        internal fun savedPerson(draft: JsonObject, edit: UserEdit, pay: PayFields.Fields? = null, account: RulebookWrite? = null): JsonObject {
            var out = draft
            edit.annualLeaveEnabled?.let { out = JsonObject(out + ("annualLeaveEnabled" to JsonPrimitive(it))) }
            edit.trade?.let { out = JsonObject(out + tradeFields(it)) }
            edit.name?.let { out = JsonObject(out + nameFields(it)) }
            edit.mobile?.let { out = JsonObject(out + mobileFields(it)) }
            account?.set?.get("email")?.let { out = JsonObject(out + ("email" to it)) }
            pay?.let { out = JsonObject(out + savedPay(it)) }
            return out
        }
    }
}
