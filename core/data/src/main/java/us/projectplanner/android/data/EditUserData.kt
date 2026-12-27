package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import us.projectplanner.android.rulebook.parseAnnualLeaveDefaults
import us.projectplanner.android.rulebook.memberDetailsNotLoadedMessage
import us.projectplanner.android.rulebook.memberDetailText
import us.projectplanner.android.rulebook.MemberDetailsRead
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.EditUserAccess
import us.projectplanner.android.rulebook.VisitingManagerAccess
import us.projectplanner.android.rulebook.visitingOperativesManagerAccess
import us.projectplanner.android.rulebook.EditUserSections
import us.projectplanner.android.rulebook.LineManagerCandidate
import us.projectplanner.android.rulebook.LineManagerOptions
import us.projectplanner.android.rulebook.PermissionToggleRow
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SentInvitation
import us.projectplanner.android.rulebook.StaffTradeType
import us.projectplanner.android.rulebook.accountTypeOutOfSyncMessage
import us.projectplanner.android.rulebook.accountTypeSyncState
import us.projectplanner.android.rulebook.annualLeaveAllowanceCopy
import us.projectplanner.android.rulebook.canWriteMemberName
import us.projectplanner.android.rulebook.editUserAccess
import us.projectplanner.android.rulebook.flag
import us.projectplanner.android.rulebook.hasAnnualLeaveAllowance
import us.projectplanner.android.rulebook.homeCompanyEditRefusal
import us.projectplanner.android.rulebook.lineManagerCandidates
import us.projectplanner.android.rulebook.lineManagerOptions
import us.projectplanner.android.rulebook.lineManagerSelectedIds
import us.projectplanner.android.rulebook.maskSensitiveValue
import us.projectplanner.android.rulebook.memberNameWriterManagesOperative
import us.projectplanner.android.rulebook.operativesManagerWritesAccepted
import us.projectplanner.android.rulebook.ownCompanyIsAnother
import us.projectplanner.android.rulebook.payNotReadMessage
import us.projectplanner.android.rulebook.permissionLevelOf
import us.projectplanner.android.rulebook.permissionToggleRows
import us.projectplanner.android.rulebook.resolveSensitiveProfile
import us.projectplanner.android.rulebook.rosterPeople
import us.projectplanner.android.rulebook.sensitiveProfileBoxesShown
import us.projectplanner.android.rulebook.sensitiveValueMax
import us.projectplanner.android.rulebook.staffAccountRoleOf
import us.projectplanner.android.rulebook.staffTradeTypes
import us.projectplanner.android.rulebook.taskViewerRole
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import java.time.Instant

/** The VAT and UTR rows of Edit user (iOS `SensitiveFieldRow` / `HeldByAdmin`). */
sealed interface SensitiveFields {
    /** `sensitiveProfileBoxesShown` is false in their own company: each row reads [copy] (`SENSITIVE_HELD_BY_ADMIN_COPY`). */
    data class HeldByAdmin(val copy: String) : SensitiveFields

    /**
     * The stored values (`resolveSensitiveProfile`), each with its `maskSensitiveValue` text ("" when none), and the
     * field limit `SENSITIVE_VALUE_MAX`.
     */
    data class Shown(val vat: String, val utr: String, val vatMasked: String, val utrMasked: String, val maxLength: Int) : SensitiveFields

    /**
     * The viewer may see them and they could not be read ([TaxIdsRead.NotRead]): the page says so in place of the fields,
     * so a save never sends a number it could not read as blank.
     */
    data object NotLoaded : SensitiveFields

    /**
     * `sensitiveProfileBoxesShown` is false of somebody at home in another company (1.187.0): the one VAT and UTR document of
     * their account is for that company's admins (`firestore.rules` `private/taxIds`). The page has no such section.
     */
    data object OtherCompanys : SensitiveFields
}

/** The rows for a viewer the page shows them to (`sensitiveProfileBoxesShown`), from [read] and the [stored] users document. Null: no rulebook answer. */
internal suspend fun shownSensitiveFields(engine: RulebookEngine, read: TaxIdsRead, stored: JsonObject): SensitiveFields? {
    val document = when (read) {
        TaxIdsRead.RulesUnavailable -> return null
        is TaxIdsRead.NotRead -> return SensitiveFields.NotLoaded
        is TaxIdsRead.Read -> read.document
    }
    val resolved = engine.resolveSensitiveProfile(document, stored) ?: return null
    val vat = resolved.text("vatNumber").orEmpty()
    val utr = resolved.text("utrNumber").orEmpty()
    return SensitiveFields.Shown(
        vat = vat,
        utr = utr,
        vatMasked = if (vat.isEmpty()) "" else engine.maskSensitiveValue(vat) ?: return null,
        utrMasked = if (utr.isEmpty()) "" else engine.maskSensitiveValue(utr) ?: return null,
        maxLength = engine.sensitiveValueMax() ?: return null,
    )
}

/** `ANNUAL_LEAVE_ALLOWANCE_COPY`'s toggle words and the stored switch (`hasAnnualLeaveAllowance`). */
data class AllowanceToggle(val title: String, val description: String, val note: String, val on: Boolean)

/**
 * What Edit user says of somebody whose own company is another one, whose details here are on this company's own record
 * (RULEBOOK §11, 1.195.0). [noneText]: where nothing is set (`memberDetailText`), "Not set", "…" while the record is read or
 * "Not loaded". [read]: false until it is read, and then none of it is changed. [failed]: `MEMBER_DETAILS_NOT_LOADED_MESSAGE`.
 */
data class MemberDetailsShown(val noneText: String, val read: Boolean, val failed: String?)

/** One person's Edit user page (parity A56). */
sealed interface EditUserState {
    data object Loading : EditUserState
    data object RulesUnavailable : EditUserState
    data class NotFound(val offline: Boolean) : EditUserState

    /** Not among the rows this phone has, and nobody can say that it is not there ([missingNotRead]). */
    data class Unread(val why: NotRead) : EditUserState

    data class Ready(
        /** The profile summary's answers (level label, ghost badge, segment, line manager, pay). */
        val summary: PersonState.Ready,
        /** The users document as stored, with its `id`: the builders' `before`. */
        val stored: JsonObject,
        /** The person as `parseUserDocument` reads them. */
        val person: JsonObject,
        /** Every parsed users document of the organisation. */
        val roster: List<JsonObject>,
        /** Every stored users document of the organisation, each once, as [StoredRoster.people] gives them (`accountTypeChangeWrites`, `userActiveWrites`). */
        val storedRoster: List<JsonObject>,
        /** The organisation's `members` map, null when its document has none or was not read. */
        val members: JsonObject?,
        /** `permissionLevelOf(stored)`: "admin", "manager" or "operative". */
        val level: String,
        val isSelf: Boolean,
        /** The viewer's `permissionLevelOf` is "admin" (iOS `canUseAdminAccountTools`: Change user type, Active). */
        val viewerIsAdmin: Boolean,
        /** `parseUserDocument`'s `ghost`: no login, so no permissions, tax ids or contact rows (RULEBOOK §11). */
        val ghost: Boolean,
        /**
         * `editUserAccess(...).targetIsSuperAdmin` (1.147.0, P282): the Super Admin's wording and lock card, the
         * organisation's creator included (display only; who may edit is [canEdit]).
         */
        val superAdmin: Boolean,
        /**
         * `editUserAccess(viewer, stored, { creatorUserId, organizationId }).canEdit` (1.128.0, P226): "Edit profile";
         * false is "View only". The Super Admin, and the organisation's creator, only by themself.
         */
        val canEdit: Boolean,
        /** `editUserAccess(...).sections`: what the viewer may change on the page. */
        val sections: EditUserSections,
        /**
         * `editUserAccess(...).sections.lineManagers` (`canChangeLineManager`): an admin's, or a manager's with Operatives
         * for an operative they invited who has not joined yet ([SentInvitations]); never their own or the Super Admin's.
         */
        val canChangeLineManager: Boolean,
        /** `canWriteMemberName` (the name note). */
        val canWriteName: Boolean,
        /** `permissionToggleRows(level, stored, "edit", isSelf)`. */
        val permissionRows: List<PermissionToggleRow>,
        val candidates: List<LineManagerCandidate>,
        /** `lineManagerSelectedIds(person, roster)`. */
        val selectedLineManagerIds: List<String>,
        val hasNoLineManager: Boolean,
        val lineManagerOptions: LineManagerOptions,
        /** `ACCOUNT_TYPE_OUT_OF_SYNC_MESSAGE` when `accountTypeSyncState` says this person is out of sync (admins only); else null. */
        val outOfSyncMessage: String?,
        /** `accountTypeSyncState(...).repair`: the level Save re-applies with `accountTypeChangeWrites`. */
        val repairLevel: String?,
        val allowance: AllowanceToggle,
        val sensitive: SensitiveFields,
        /** Active in this company: the person's own `isActive`, or [activeHere]'s answer for somebody at home in another company. */
        val active: Boolean,
        /** `LINE_MANAGER_LOCKED_MESSAGE`, `ADMIN_LOCKED_PERMISSION_MESSAGE`, `MEMBER_NAME_REFUSED_MESSAGE`. */
        val lineManagerLockedMessage: String,
        val adminLockedMessage: String,
        val nameRefusedMessage: String,
        /** `OFFLINE_ONLINE_ONLY_MESSAGE` (every Manage Users change is online only, RULEBOOK §2) and `OFFLINE_PENDING_SYNC_LABEL`. */
        val onlineOnlyMessage: String,
        val pendingSyncLabel: String,
        val offline: Boolean,
        /** The organisation's `creatorUserId` (`userDeleteRefusal`'s `creatorUserId`), null when it names none. */
        val creatorUserId: String? = null,
        /**
         * iOS Edit user's "Delete user" button: the person is not the Super Admin (`editUserAccess(...).targetIsSuperAdmin`)
         * and `userDeleteRefusal` is null (`canDeleteUser`; [UserDeleter.refusalMessage]): never somebody whose own company is
         * another one (1.179.0, P796).
         */
        val canDelete: Boolean = false,
        /**
         * Manage users' row "Delete" (iOS `ManageUsersView` `.contextMenu`, `userStore.canDeleteUser(user)`): the rulebook's
         * `userDeleteRefusal` is null ([UserDeleter.refusalMessage]), on the Super Admin's row too.
         */
        val deleteAllowed: Boolean = false,
        /** The stored `tradeTypePreset` and `tradeTypeCustom` as `parseUserDocument` reads them ("" for none). */
        val tradePreset: String = "",
        val tradeCustom: String = "",
        /** `STAFF_TRADE_TYPES`, the trade picker's list, when [EditUserSections.trade] (1.146.0, P303); else empty. */
        val tradeTypes: List<StaffTradeType> = emptyList(),
        /**
         * What the copy onto the person's own roster row needs after a trade is saved (`linkedRosterRowFor`,
         * `linkedRosterRowProfileFields`, actor `staff`; RULEBOOK §11): the organisation's people and `operatives` rows
         * and `privatePay`. Null until the rows are the server's (not cached, no failed source) and `privatePay` has an
         * answer: a save then says the row was not updated.
         */
        val linkedRow: LinkedRowInputs? = null,
        /** The person's own leave figures (parity A64), where [EditUserSections.allowance] lets the viewer change them; else null. */
        val entitlement: LeaveEntitlement? = null,
        /** Of somebody whose own company is another one: how far the read of their details here is. Null: those are on their account. */
        val details: MemberDetailsShown? = null,
        /** The company's stored `annualLeaveDefaults` map, for the days a blank box stands for (`addUserLeaveDaysCheck`). */
        val leaveDefaults: JsonObject? = null,
        /** The person's pay, employment type and previous rates, where the viewer may see them (`canViewPersonPay`); else null. */
        val pay: EditPay? = null,
        /** The open company's name, for the note under the person's name (§11). */
        val organizationName: String = "",
        /** The camera on the person's photo: [canEdit] (iOS `canUploadProfilePhoto`), and [mayReplaceProfilePhoto]. */
        val canChangePhoto: Boolean = false,
        /**
         * The mobile number is typed here (iOS `canEditIdentityDetails`): [canEdit], and somebody with the app. Of somebody
         * whose own company is another one it is this company's own (1.195.0, [UserEditor]).
         */
        val canChangeMobile: Boolean = false,
        /**
         * Their email is typed here: somebody else with the app, for whoever `editUserAccess` lets write as an administrator
         * (web's page; `firestore.rules` refuse it from a manager), and unless it is their own company's to change
         * ([emailElsewhereMessage]). Your own is [canChangeOwnEmail].
         */
        val canChangeEmail: Boolean = false,
        /** Why somebody who may type an email may not type this one ([emailRefusal]): said under it. */
        val emailElsewhereMessage: String? = null,
        /** Your own sign-in email is typed here (iOS `canEditIdentityDetails`): saved by asking Firebase first ([OwnEmailChange]), never by [UserEditor]. */
        val canChangeOwnEmail: Boolean = false,
        /** "Change Super Admin" ([SuperAdminTransfer]); null where it is not offered. */
        val superAdminChange: SuperAdminChange? = null,
        /** False: whether the person is active here could not be read ([ActiveHere.NotTold]), so the page does not say. */
        val activeKnown: Boolean = true,
        /**
         * `PAY_NOT_READ_MESSAGE` (1.189.0): this company's pay for somebody of another company could not be read, so the page
         * is only this and Retry, and nothing is saved ([UserEditor]): what is not known is never "no rate" or "Not set".
         */
        val payNotRead: String? = null,
        /** What the page shows filled in from the person's invitation, and does not have saved ([InvitationDetails.filledIn], 1.195.0). */
        val fromInvitation: InvitationFill? = null,
        /**
         * Of somebody whose account does not name this company: the toggles stored for them ([PersonHere.togglesHeld]), empty where
         * their own company is another one and they have no membership here. Null: [stored] has them as they are stored.
         */
        val togglesHeld: JsonObject? = null,
        /**
         * What a manager with Operatives whose own company is another one may change of this person ([visitingManagerHere], 1.201.1,
         * P968). Asked only while [canEdit] is false, which it is for all of them.
         */
        val visitor: VisitingManagerAccess = VisitingManagerAccess.NONE,
    ) : EditUserState {
        /** The page is only the name this company uses and the qualifications (web `EditOperativeHere`): none of the rest is on it. */
        val onlyNameAndQualifications: Boolean get() = !canEdit && (visitor.editsName || visitor.editsQualifications)

        /** The name is typed here: whoever may edit the person and write the name, or [visitor]. */
        val editsName: Boolean get() = if (canEdit) canWriteName else visitor.editsName

        /** "Edit profile" leads here; false is "View full profile" (web `canOpenUserEditor`). */
        val opensForEdit: Boolean get() = canEdit || onlyNameAndQualifications

        /** [stored] as Change user type takes them: with the toggles as they are stored, never as their level reads them ([holdingOnly]). */
        val beforeTypeChange: JsonObject get() = togglesHeld?.let { holdingOnly(stored, it) } ?: stored
    }
}

/**
 * Edit user's state while the organisation document (the creator, for `editUserAccess`), or what [activeHere]
 * needs, has not been read. Only the phone's cache answered and the server may still: [EditUserState.Loading]. A read
 * failed, or the wait for the server is over ([offline], the person's page shows the offline banner):
 * [EditUserState.RulesUnavailable], "Couldn't load the rules — try again", never a guess. The listener stays open, so the
 * page loads by itself once the server answers.
 */
internal fun withoutOrganization(fromCache: Boolean, failedSources: Int, offline: Boolean): EditUserState =
    if (fromCache && failedSources == 0 && !offline) EditUserState.Loading else EditUserState.RulesUnavailable

/** Whether somebody at home in another company is active in this one. */
internal sealed interface ActiveHere {
    data class Known(val active: Boolean) : ActiveHere

    /** What says it could not be read, and it is not this viewer's to change: the page does not say. */
    data object NotTold : ActiveHere

    /** Not known: the page shows [state] and guesses nothing. */
    data class Waiting(val state: EditUserState) : ActiveHere
}

/**
 * `editUserAccess`, and nothing where the security rules would refuse the save (known issue #1350). The rule gives an Operatives
 * manager an operative of the open company; the security rules take that change only from a manager whose own company it is and
 * whose permissions are stored on their account (`operativesManagerWritesAccepted`). Web asks both (`canEditTargetUser`). An
 * administrator, the creator included, writes as one (`sections.adminMembershipWrite`). Null: one of the two had no answer.
 */
internal suspend fun RulebookEngine.editUserAccessHere(
    viewer: JsonObject,
    target: JsonObject,
    creatorUserId: String?,
    organizationId: String,
    invitation: SentInvitation? = null,
): EditUserAccess? {
    val access = editUserAccess(viewer, target, creatorUserId, organizationId, invitation) ?: return null
    if (!access.canEdit || access.sections.adminMembershipWrite) return access
    val accepted = operativesManagerWritesAccepted(viewer, organizationId) ?: return null
    return if (accepted) access else access.copy(canEdit = false, sections = EditUserSections.NONE)
}

/**
 * `visitingOperativesManagerAccess` (1.201.1, P968) for [stored], a row of [StoredRoster.people]: what a manager with Operatives whose own
 * company is another one may change of them. Both rows have the company their account names and the level, switches and Super Admin
 * mark of the open one ([personHere], `organizationSessionUser`). Where the account names no company the rule is told the open one, as
 * web does. Null: no answer.
 */
internal suspend fun RulebookEngine.visitingManagerHere(viewer: JsonObject, stored: JsonObject, creatorUserId: String?, organizationId: String): VisitingManagerAccess? {
    val person = if (namesNoCompany(stored)) namingOwnCompany(stored, own = JsonPrimitive(organizationId)) else stored
    return visitingOperativesManagerAccess(viewer, person, organizationId, creatorUserId)
}

/**
 * Whether somebody at home in another company is active in this one, as the people list has it ([OrganizationData]:
 * `isActiveHere`, 1.191.0): from their membership here, or, for a viewer who may not read that, this company's own entries for
 * them. [unread]: what of that was not read ([StatusUnread]). Then nothing is guessed: whoever may change it ([mayRead]) waits or
 * is told the page couldn't load, anybody else is only not told.
 */
internal fun activeHere(isActive: Boolean?, mayRead: Boolean, unread: StatusUnread?, offline: Boolean): ActiveHere = when {
    unread != null -> if (mayRead) ActiveHere.Waiting(withoutOrganization(unread.fromCache, unread.failedSources, offline)) else ActiveHere.NotTold
    isActive == null -> ActiveHere.Waiting(EditUserState.RulesUnavailable)
    else -> ActiveHere.Known(isActive)
}

/**
 * `homeCompanyEditRefusal` on the email of somebody else, [stored] (1.187.0: `email`): "Change this in Sam's own company." while
 * another company is open than the one their account names, else `Answered(null)`. Null: no answer. [UserEditor] asks again at save.
 */
internal suspend fun emailRefusal(engine: RulebookEngine, session: Session, stored: JsonObject, firstName: String?): Answered<String>? =
    engine.homeCompanyEditRefusal(session.organizationId, homeOrganizationOf(stored), listOf("email"), firstName, privatePay = null, isSelf = false)

/** What Edit user knows of the person's VAT and UTR document (`users/{id}/private/taxIds`). */
internal sealed interface SensitiveRead {
    data object Unread : SensitiveRead

    /**
     * This viewer is not shown it (`sensitiveProfileBoxesShown`), so it was not asked for: the page says an admin holds it, or
     * has no such section when the person's own company is another one ([EditUserData]).
     */
    data object NotAsked : SensitiveRead

    /** The viewer may see it, or the rulebook gave no answer ([TaxIdsRead.RulesUnavailable]). */
    data class Answered(val read: TaxIdsRead) : SensitiveRead
}

/**
 * [id]'s tax ids for the signed-in viewer, read only when `sensitiveProfileBoxesShown` (1.187.0) says the page shows them:
 * the security rules refuse everyone else, and this company's admins for somebody whose own company, [home], is another one.
 */
internal fun sensitiveRead(engine: RulebookEngine, listener: PlannedListener, session: Session, id: String, home: JsonElement?): Flow<SensitiveRead> = flow {
    when (engine.taskViewerRole(session.userDocument)?.let { engine.sensitiveProfileBoxesShown(session.uid, id, it, session.organizationId, home) }) {
        null -> emit(SensitiveRead.Answered(TaxIdsRead.RulesUnavailable))
        false -> emit(SensitiveRead.NotAsked)
        true -> {
            emit(SensitiveRead.Unread)
            emitAll(taxIdsRead(engine, listener, id).map { SensitiveRead.Answered(it) })
        }
    }
}

/** What is only partly saved of somebody's user type: the page's note and the level Save writes again; both null when nothing is. */
internal data class TypeRepair(val message: String?, val level: String?)

private val NO_REPAIR = TypeRepair(null, null)

/**
 * [person]'s user type against the organisation's `members` (`accountTypeSyncState`). Never for a ghost (1.196.0, as web
 * `EditUserProfile`): nobody may change their type, so `accountTypeChangeWrites` would refuse it, and the whole save with it.
 * Null: no rulebook answer.
 */
internal suspend fun typeRepair(
    engine: RulebookEngine, person: JsonObject, id: String, roster: List<JsonObject>, organizationId: String, members: AccountTypeSyncInput.Members,
): TypeRepair? {
    if (person.flag("ghost") == true) return NO_REPAIR
    // 1.132.0 row 5: the person's same-email ids from the rulebook's fold (iOS `AppUser.sameEmailUserIds`), and no
    // `members` when the organisation stores none.
    val folded = engine.rosterPeople(roster)?.people ?: return null
    val sameEmail = AccountTypeSyncInput.sameEmailIds(folded)[id] ?: JsonArray(emptyList())
    val state = engine.accountTypeSyncState(AccountTypeSyncInput.subject(person, sameEmail), organizationId, members.roles) ?: return null
    return if (state.inSync) NO_REPAIR else TypeRepair(engine.accountTypeOutOfSyncMessage() ?: return null, state.repair)
}

/**
 * Edit user (parity A56; iOS `EditUserView`) for one person, read side: the profile summary ([PeopleData.person]) and
 * what the edit screen asks the rulebook: `editUserAccess` (who may edit and each section, 1.128.0 P226; whether the
 * person is the Super Admin, 1.147.0 P282), `permissionLevelOf`, `permissionToggleRows`, `lineManagerCandidates`, `lineManagerSelectedIds`,
 * `lineManagerOptions`, `canWriteMemberName`, `memberNameWriterManagesOperative`, `accountTypeSyncState`,
 * `ANNUAL_LEAVE_ALLOWANCE_COPY`, `hasAnnualLeaveAllowance`, `sensitiveProfileBoxesShown`, `resolveSensitiveProfile`,
 * `maskSensitiveValue`, `SENSITIVE_VALUE_MAX`, `fileDeletePermission` on the photo, `ownCompanyIsAnother`,
 * `visitingOperativesManagerAccess` (1.201.1, P968); the pay rows are
 * [editPay]'s. Kotlin decides nothing of its own.
 *
 * Somebody at home in another company opens too, as on web and iPhone (`editUserAccess`: an admin and the company's creator
 * edit them, others view): their name, line managers, user type and Active are this company's own to change ([UserEditor]), and
 * the people list says whether they are active here ([activeHere]). What is on their one account stays with their own company
 * (`homeCompanyEditRefusal`, 1.179.0, P796): their email. The toggles, trade, leave settings, mobile and photo are this company's
 * own too (1.195.0; [UserEditor], [ProfilePhotoSaver]). `userDeleteRefusal` keeps Delete away. Their pay is [editPay]'s, this company's own
 * (P811, 1.189.0), and their email is to read, with the same words ([emailRefusal]). Not on the page: their VAT and UTR
 * (`sensitiveProfileBoxesShown`, 1.187.0).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class EditUserData(
    private val engine: RulebookEngine,
    private val listener: PlannedListener,
    private val session: Session,
    private val people: PeopleData,
    private val org: OrganizationData,
    private val nowMs: () -> Long = System::currentTimeMillis,
    /** The invitation the viewer sent the person ([SentInvitations]); null where only who may be edited or deleted is asked. */
    private val invitations: SentInvitationReads? = null,
) {
    /** [payHistory]: read the person's pay-rate history too; off where only who may be edited or deleted is asked. */
    fun state(id: String, payHistory: Boolean = true): Flow<EditUserState> {
        val stored: Flow<StoredPeople?> = org.storedRoster.mapLatest<StoredRoster, StoredPeople?> { roster ->
            val people = roster.people()
            val person = people.firstOrNull { it.text("id") == id }
            StoredPeople(
                person, people, statusUnread = roster.statusUnread[id], togglesHeld = roster.togglesHeld[id],
                elsewhere = person?.let { engine.ownCompanyIsAnother(session.organizationId, homeOrganizationOf(it)) },
            )
        }
            .onStart { emit(null) }
            .distinctUntilChanged()
        val organization: Flow<Live> = listener.listenOrganization(session.organizationId)
            .map { rows -> Live.Rows(rows.documents.map { it.data }, rows.fromCache, rows.failedSources) }
        // Their VAT and UTR document, once the roster says which company their account names.
        val sensitiveDoc: Flow<SensitiveRead> = stored.map { people -> people?.person?.let { Answered(homeOrganizationOf(it)) } }.distinctUntilChanged()
            .flatMapLatest { own -> if (own == null) flowOf(SensitiveRead.Unread) else sensitiveRead(engine, listener, session, id, own.value) }
        // The person's own roster row's inputs (1.146.0, P303): read alongside, never holding the page back.
        val rowInputs: Flow<RowInputs> = combine(
            org.operatives.onStart<Live?> { emit(null) }, org.privatePay,
            if (payHistory) rateHistory(engine, listener, session, org, id) else flowOf(RateHistory.NotRead),
            // An admin changes any line manager, so nobody asks for theirs (iOS `loadSentInvitationForLineManagerLock`).
            if (invitations == null || session.permissionLevel == ADMIN_LEVEL) flowOf<SentInvitation?>(null) else sentInvitation(invitations, session, org.users, id),
        ) { rows, privatePay, history, invitation -> RowInputs(rows, privatePay, history, invitation) }
        val beside = combine(sensitiveDoc, rowInputs) { sensitive, rows -> sensitive to rows }
        return combine(people.person(id), stored, org.users, organization, beside) { summary, docs, users, orgDoc, (sensitive, rows) ->
            Inputs(summary, docs, users, orgDoc, sensitive, rows)
        }
            .mapLatest { build(id, it) }
            .startedAgain(org.asked) { it == EditUserState.RulesUnavailable }
            .distinctUntilChanged()
    }

    /**
     * The `operatives` rows (null: not read yet), `privatePay` (null: no answer), the person's pay-rate history and the
     * invitation the viewer sent them (null: none, or not read yet).
     */
    private data class RowInputs(val rows: Live?, val privatePay: Boolean?, val history: RateHistory, val invitation: SentInvitation?)

    /**
     * [person]: the one edited, null when they are not on the roster; [roster] everyone on it, as stored; [statusUnread]: as
     * [StoredRoster] has it of them, and [togglesHeld]; [elsewhere]: `ownCompanyIsAnother` for them (null: nobody, or no answer).
     */
    private data class StoredPeople(val person: JsonObject?, val roster: List<JsonObject>, val statusUnread: StatusUnread?, val togglesHeld: JsonObject?, val elsewhere: Boolean?)

    /** The signed-in person as `editUserAccess` takes them. */
    private val viewerRow = JsonObject(session.userDocument + ("id" to JsonPrimitive(session.uid)))

    /**
     * Whether the page waits for the person's membership of this company, which says if they are active in it: for an admin, and
     * for whoever else `editUserAccess` lets change it, the company's creator whatever their own user type is.
     */
    private fun readsMembership(access: EditUserAccess): Boolean =
        session.permissionLevel == ADMIN_LEVEL || access.sections.adminMembershipWrite

    private data class Inputs(
        val summary: PersonState,
        val stored: StoredPeople?,
        val users: Live,
        val organization: Live,
        val sensitive: SensitiveRead,
        val rowInputs: RowInputs,
    )

    private suspend fun build(id: String, inputs: Inputs): EditUserState {
        val unavailable = EditUserState.RulesUnavailable
        val summary = when (val s = inputs.summary) {
            PersonState.Loading -> return EditUserState.Loading
            PersonState.RulesUnavailable -> return unavailable
            is PersonState.NotFound -> return EditUserState.NotFound(s.offline)
            is PersonState.Unread -> return EditUserState.Unread(s.why)
            is PersonState.Ready -> s
        }
        if (inputs.users is Live.RulesUnavailable) return unavailable
        val roster = (inputs.users as Live.Rows).items
        val people = inputs.stored ?: return EditUserState.Loading
        val storedRoster = people.roster
        val stored = people.person ?: return EditUserState.NotFound(summary.offline)
        val elsewhere = people.elsewhere ?: return unavailable

        val level = engine.permissionLevelOf(stored) ?: return unavailable
        val isSelf = id == session.uid
        val managesOperative = engine.memberNameWriterManagesOperative(viewerRow, stored) ?: return unavailable
        val viewerIsAdmin = session.permissionLevel == ADMIN_LEVEL

        // Who may edit whom, and each section (1.128.0, P226). The creator is read from the organisation document, a
        // cached copy included (it never changes); with no copy at all nothing is guessed.
        val organization = inputs.organization as? Live.Rows ?: return unavailable
        val creatorDoc = organization.items.firstOrNull()
            ?: return withoutOrganization(organization.fromCache, organization.failedSources, summary.offline)
        val creatorUserId = creatorDoc.text("creatorUserId")
        val access = engine.editUserAccessHere(viewerRow, stored, creatorUserId, session.organizationId, inputs.rowInputs.invitation) ?: return unavailable
        // A manager with Operatives whose own company is another one: the name used here and the qualifications (1.201.1, P968).
        val visitor = if (access.canEdit) VisitingManagerAccess.NONE else engine.visitingManagerHere(viewerRow, stored, creatorUserId, session.organizationId) ?: return unavailable
        val onlyNameHere = visitor.editsName || visitor.editsQualifications
        // 1.147.0 (P282): the Super Admin card and wording are the rulebook's, the creator included (as iOS).
        val superAdmin = access.targetIsSuperAdmin

        // Somebody else whose own company is another one: the people list has whether they are active here, unless what says it
        // was not read. The signed-in person's own row has it from their session (`organizationSessionUser`).
        val away = elsewhere && !isSelf
        val here = if (away) activeHere(stored.flag("isActive"), readsMembership(access), people.statusUnread, summary.offline) else null
        if (here is ActiveHere.Waiting) return here.state
        val person = if (here is ActiveHere.Known) JsonObject(summary.person + ("isActive" to JsonPrimitive(here.active))) else summary.person

        val details = person.detailsHere?.let { read ->
            MemberDetailsShown(
                noneText = engine.memberDetailText(null, read) ?: return unavailable,
                read = read == MemberDetailsRead.Loaded,
                failed = if (read == MemberDetailsRead.Failed) engine.memberDetailsNotLoadedMessage() ?: return unavailable else null,
            )
        }
        val rows = engine.permissionToggleRows(level, stored, "edit", isSelf) ?: return unavailable
        val candidates = engine.lineManagerCandidates(person, roster) ?: return unavailable
        val selected = engine.lineManagerSelectedIds(person, roster) ?: return unavailable
        val options = engine.lineManagerOptions(person) ?: return unavailable
        val canWriteName = engine.canWriteMemberName(session.uid, id, viewerIsAdmin, managesOperative) ?: return unavailable

        val orgDoc = if (organization.failedSources > 0) null else organization.items.firstOrNull()
        val members = AccountTypeSyncInput.members(orgDoc)
        val repair = if (viewerIsAdmin && members != null) typeRepair(engine, person, id, roster, session.organizationId, members) ?: return unavailable else NO_REPAIR

        val copy = engine.annualLeaveAllowanceCopy() ?: return unavailable
        // The reader's `annualLeaveEnabled` (iOS `AppUser.annualLeaveEnabled`), read as on or off by the rulebook.
        val enabled = person.flag("annualLeaveEnabled")
        val allowance = AllowanceToggle(
            title = copy.text("toggleTitle") ?: return unavailable,
            description = copy.text("toggleDescription") ?: return unavailable,
            note = copy.text("toggleNote") ?: return unavailable,
            on = engine.hasAnnualLeaveAllowance(enabled) ?: return unavailable,
        )

        // `sensitiveProfileBoxesShown`'s answer ([sensitiveRead]).
        val sensitive = when (val s = inputs.sensitive) {
            SensitiveRead.Unread -> return EditUserState.Loading
            SensitiveRead.NotAsked ->
                if (away) SensitiveFields.OtherCompanys
                else SensitiveFields.HeldByAdmin(engine.textConstant("SENSITIVE_HELD_BY_ADMIN_COPY") ?: return unavailable)
            is SensitiveRead.Answered -> shownSensitiveFields(engine, s.read, stored) ?: return unavailable
        }

        // Somebody else's email is typed by whoever may write as an administrator; whose it is to change is the rulebook's.
        val typesEmail = access.canEdit && access.sections.adminMembershipWrite && !isSelf && person.flag("ghost") != true
        val emailElsewhere = if (typesEmail) (emailRefusal(engine, session, stored, person.text("firstName")) ?: return unavailable).value else null

        // `userDeleteRefusal` (RULEBOOK §11): it already refuses the viewer themself, the Super Admin and the creator.
        val deleteRefusal = run {
            val actorRole = engine.staffAccountRoleOf(session.userDocument) ?: return unavailable
            val targetRole = engine.staffAccountRoleOf(stored) ?: return unavailable
            val managesOperatives = UserDeleter.actorManagesOperatives(engine, session, actorRole) ?: return unavailable
            UserDeleter.refusalMessage(engine, session, person, homeOrganizationOf(stored), roster, creatorUserId, actorRole, targetRole, managesOperatives, access.canEdit) ?: return unavailable
        }
        // Somebody whose own company is another one is refused too: a delete would take their whole account (1.179.0, P796).
        val deleteAllowed = deleteRefusal.value == null
        // As the iPhone's button (`canDeleteUser`, never on the Super Admin's page; known issue #462).
        val canDelete = !superAdmin && deleteAllowed

        // The trade (1.146.0, P303): the picker's list only where `sections.trade` lets the viewer change it.
        val tradeTypes = if (access.sections.trade) engine.staffTradeTypes() ?: return unavailable else emptyList()
        // Their account as it is stored: what of it goes onto this company's row is `linkedRosterRowProfileFields`'s.
        val linkedRow = linkedRowInputs(summary.person, inputs.users, inputs.rowInputs.rows, inputs.rowInputs.privatePay)

        // Shown where the viewer may see the pay; not while it is still loading, nor on a page that has no pay ([onlyNameHere]).
        val pay = summary.paySource?.takeUnless { onlyNameHere }?.let { source ->
            editPay(engine, session, stored, level, access.canEdit, source, inputs.rowInputs.history, creatorDoc, Instant.ofEpochMilli(nowMs()).toString()) ?: return unavailable
        }

        // As the iPhone's camera; of somebody whose own company is another one [ProfilePhotoSaver] then says whose it is to change.
        val role = engine.taskViewerRole(session.userDocument) ?: return unavailable
        val canChangePhoto = access.canEdit && (mayReplaceProfilePhoto(engine, session, id, role, nowMs()) ?: return unavailable)

        // Asked only on the viewer's own page, the one place the rule offers it: also in a second company, to its creator (1.191.0).
        val superAdminChange = if (isSelf) (superAdminOffer(engine, viewerRow, stored, creatorUserId, roster, session.organizationId) ?: return unavailable).change else null

        return EditUserState.Ready(
            // Pay the security rules refuse is not this viewer's to see (1.189.0): no rate, history or type, and the rest is saved.
            summary = summary.copy(person = person, pay = if (summary.payUnread == OtherCompanyPayUnread.Refused) ProfilePay.Hidden else summary.pay),
            stored = stored,
            person = person,
            roster = roster,
            storedRoster = storedRoster,
            members = orgDoc?.get("members") as? JsonObject,
            level = level,
            isSelf = isSelf,
            viewerIsAdmin = viewerIsAdmin,
            ghost = person.flag("ghost") == true,
            superAdmin = superAdmin,
            canEdit = access.canEdit,
            sections = access.sections,
            canChangeLineManager = access.sections.lineManagers,
            canWriteName = canWriteName,
            permissionRows = rows,
            candidates = candidates,
            selectedLineManagerIds = selected,
            hasNoLineManager = person.flag("hasNoLineManager") == true,
            lineManagerOptions = options,
            outOfSyncMessage = repair.message,
            repairLevel = repair.level,
            allowance = allowance,
            sensitive = sensitive,
            active = here == ActiveHere.NotTold || (person.flag("isActive") ?: return unavailable),
            activeKnown = here != ActiveHere.NotTold,
            lineManagerLockedMessage = engine.textConstant("LINE_MANAGER_LOCKED_MESSAGE") ?: return unavailable,
            adminLockedMessage = engine.textConstant("ADMIN_LOCKED_PERMISSION_MESSAGE") ?: return unavailable,
            nameRefusedMessage = engine.textConstant("MEMBER_NAME_REFUSED_MESSAGE") ?: return unavailable,
            onlineOnlyMessage = engine.textConstant("OFFLINE_ONLINE_ONLY_MESSAGE") ?: return unavailable,
            pendingSyncLabel = engine.textConstant("OFFLINE_PENDING_SYNC_LABEL") ?: return unavailable,
            offline = summary.offline,
            creatorUserId = creatorUserId,
            canDelete = canDelete,
            superAdminChange = superAdminChange,
            deleteAllowed = deleteAllowed,
            tradePreset = person.text("tradeTypePreset").orEmpty(),
            tradeCustom = person.text("tradeTypeCustom").orEmpty(),
            tradeTypes = tradeTypes,
            linkedRow = linkedRow,
            entitlement = if (access.sections.allowance && details?.read != false) entitlement(person, creatorDoc) ?: return unavailable else null,
            details = details,
            leaveDefaults = organizationAnnualLeaveDefaultsMap(creatorDoc),
            pay = pay,
            organizationName = session.organizationName,
            canChangePhoto = canChangePhoto,
            canChangeMobile = access.canEdit && person.flag("ghost") != true,
            canChangeEmail = typesEmail && emailElsewhere == null,
            emailElsewhereMessage = emailElsewhere,
            canChangeOwnEmail = access.canEdit && isSelf && person.flag("ghost") != true,
            payNotRead = if (summary.payUnread == OtherCompanyPayUnread.Failed && !onlyNameHere) engine.payNotReadMessage() ?: return unavailable else null,
            togglesHeld = people.togglesHeld ?: if (elsewhere) JsonObject(emptyMap()) else null,
            visitor = visitor,
        )
    }

    /** Their figures; the carry-over of somebody whose own company is another one is this company's default while it set none. */
    private suspend fun entitlement(person: JsonObject, orgDoc: JsonObject): LeaveEntitlement? {
        if (person.detailsHere == null) return LeaveEntitlement.of(person)
        val defaults = engine.parseAnnualLeaveDefaults(organizationAnnualLeaveDefaultsMap(orgDoc)) ?: return null
        return (LeaveBalanceInputs.withCarryOver(engine, person, defaults) ?: return null).value?.let(LeaveEntitlement::of)
    }

    private fun JsonObject.flag(name: String): Boolean? = (this[name] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

    private companion object {
        const val ADMIN_LEVEL = "admin"
    }
}

/**
 * The roster row copy's inputs (RULEBOOK §11, after every Edit user save), only once the people and the `operatives`
 * rows are the server's and `privatePay` has an answer. A cached or failed read is not "no row": the copy is then not
 * made, and the save says the person's Operatives entry was not updated (review of #372, L2).
 */
internal fun linkedRowInputs(person: JsonObject, users: Live, rows: Live?, privatePay: Boolean?): LinkedRowInputs? {
    fun Live?.served(): Live.Rows? = (this as? Live.Rows)?.takeIf { !it.fromCache && it.failedSources == 0 }
    val people = users.served() ?: return null
    val operatives = rows.served() ?: return null
    return LinkedRowInputs(profile = person, roster = people.items, rows = operatives.items, privatePay = privatePay ?: return null)
}
