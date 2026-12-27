package us.projectplanner.android.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import us.projectplanner.android.data.write.BatchWrite
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.LookBy
import us.projectplanner.android.data.write.NewRecord
import us.projectplanner.android.data.write.NewRecordSave
import us.projectplanner.android.data.write.NewRecordSaver
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.data.write.afterwardsScope
import us.projectplanner.android.data.write.storedAfterAll
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.FormerPersonOffer
import us.projectplanner.android.rulebook.InvitePlaceholder
import us.projectplanner.android.rulebook.NewRecordOutcome
import us.projectplanner.android.rulebook.PlannedDocument
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SameNamePerson
import us.projectplanner.android.rulebook.SensitiveProfileWrite
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.canChangePersonPay
import us.projectplanner.android.rulebook.canCreateGhost
import us.projectplanner.android.rulebook.canManageOperatives
import us.projectplanner.android.rulebook.canViewSensitiveProfile
import us.projectplanner.android.rulebook.constantText
import us.projectplanner.android.rulebook.currencySymbol
import us.projectplanner.android.rulebook.formerPeopleForEmail
import us.projectplanner.android.rulebook.formerPersonLinkEntry
import us.projectplanner.android.rulebook.formerPersonLinkFailedNote
import us.projectplanner.android.rulebook.formerPersonLinkSaves
import us.projectplanner.android.rulebook.formerPersonOffer
import us.projectplanner.android.rulebook.ghostUpgradeRefusalMessage
import us.projectplanner.android.rulebook.ghostUpgradeWrites
import us.projectplanner.android.rulebook.parseUsers
import us.projectplanner.android.rulebook.resolveOrganizationCurrency
import us.projectplanner.android.rulebook.defaultTimesheetsEnabled
import us.projectplanner.android.rulebook.ghostAccountsEnabled
import us.projectplanner.android.rulebook.ghostCreateError
import us.projectplanner.android.rulebook.ghostCreateWrites
import us.projectplanner.android.rulebook.ghostToggleVisible
import us.projectplanner.android.rulebook.invitationCreateFields
import us.projectplanner.android.rulebook.invitationIsOperativeOnly
import us.projectplanner.android.rulebook.inviteDetailsError
import us.projectplanner.android.rulebook.inviteDraftLineManagerSubject
import us.projectplanner.android.rulebook.inviteEmailOrgLookup
import us.projectplanner.android.rulebook.invitePlaceholderUserCreateFields
import us.projectplanner.android.rulebook.leaveYearEndMonth
import us.projectplanner.android.rulebook.operativeCreatedNotices
import us.projectplanner.android.rulebook.lineManagerRequiredError
import us.projectplanner.android.rulebook.parseAnnualLeaveDefaults
import us.projectplanner.android.rulebook.parseFormerPeople
import us.projectplanner.android.rulebook.parseUserEmailClaim
import us.projectplanner.android.rulebook.payProfilePath
import us.projectplanner.android.rulebook.payProfileWriteFieldsFromProfileWrite
import us.projectplanner.android.rulebook.payRateRequiredError
import us.projectplanner.android.rulebook.permissionsWriteMap
import us.projectplanner.android.rulebook.resolveInviteEmailClaim
import us.projectplanner.android.rulebook.securitySwitchOn
import us.projectplanner.android.rulebook.sensitiveProfileDocPath
import us.projectplanner.android.rulebook.sensitiveProfileWriteFields
import us.projectplanner.android.rulebook.sensitiveValueMax
import us.projectplanner.android.rulebook.sharedDocumentPayWrite
import us.projectplanner.android.rulebook.taskViewerRole
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.userCreateRequiresAgeConfirmation
import us.projectplanner.android.rulebook.userEmailClaimPath
import us.projectplanner.android.rulebook.userMissingLevel
import us.projectplanner.android.rulebook.usersWithSameName
import us.projectplanner.android.rulebook.validateLeaveYearMonths
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * What the Add user wizard reads before it opens (parity A57), as iOS `AddUserView` reads `UserStore`: the roster and
 * the organisation's claimed emails (`lineManagerCandidates`, `usersWithSameName`), the viewer's rights
 * (`canCreateGhost`, `canViewSensitiveProfile`, `canChangePersonPay`), the `platformConfig/app` switches
 * (`ghostAccountsEnabled`, `privatePay` through `securitySwitchOn`) and the organisation's leave defaults
 * (`parseAnnualLeaveDefaults`, `leaveYearEndMonth`).
 */
sealed interface AddUserContextState {
    data object Loading : AddUserContextState
    data object RulesUnavailable : AddUserContextState
    data class Ready(val context: AddUserContext) : AddUserContextState
}

/** The organisation's leave year for a new person (iOS `resetAnnualLeaveInviteDefaults`). */
data class LeaveDefaults(val daysPerYear: Double, val startMonth: Int, val endMonth: Int, val carriesOver: Boolean)

data class AddUserContext(
    /** The organisation's people as `parseUserDocument` reads them (`org.users`). */
    val roster: List<JsonObject>,
    /** `organizations/{org}/userEmails` ids; null when the read failed (`usersWithSameName` then keeps pending invites). */
    val claimedEmails: List<String>?,
    /** The viewer's `permissionLevelOf` is "admin" (iOS `AddUserMode.admin`); else Add user adds an operative only. */
    val viewerIsAdmin: Boolean,
    /** `canManageOperatives(viewer)`: a non-admin may add operatives only with it. */
    val canManageOperatives: Boolean,
    /** `canCreateGhost(viewer)`. */
    val canCreateGhost: Boolean,
    /** `ghostAccountsEnabled(config, org)`. */
    val ghostAccountsEnabled: Boolean,
    /** `securitySwitchOn(config, org, "privatePay")`. */
    val privatePay: Boolean,
    /** `canViewSensitiveProfile(viewer, "")`: the admin half, for a person with no uid yet. */
    val canEnterTaxIds: Boolean,
    /** `canChangePersonPay(viewer, { isOperative: true })` and `{ isOperative: false }`. */
    val canSetOperativePay: Boolean,
    val canSetOtherPay: Boolean,
    val leaveDefaults: LeaveDefaults,
    /** `SENSITIVE_VALUE_MAX`. */
    val sensitiveMax: Int,
    /** The sign beside the rate boxes ([organizationCurrencySymbolOrBlank]); '' shows none. */
    val currencySymbol: String = "",
)

class AddUserData(
    private val engine: RulebookEngine,
    private val listener: PlannedListener,
    private val session: Session,
    private val org: OrganizationData,
    private val platformConfig: Flow<JsonObject?>,
) {
    @OptIn(ExperimentalCoroutinesApi::class)
    fun context(): Flow<AddUserContextState> {
        val claims: Flow<List<String>?> = claimedEmailsOf(listener, session.organizationId).onStart { emit(null) }
        val organization: Flow<JsonObject?> = listener.listenOrganization(session.organizationId)
            .map<PlannedRows, JsonObject?> { it.documents.firstOrNull()?.data }
            .onStart { emit(null) }
        return combine(org.users, claims, platformConfig.onStart { emit(null) }, organization) { users, emails, config, orgDoc ->
            Inputs(users, emails, config, orgDoc)
        }
            .mapLatest { build(it) }
            .startedAgain(org.asked) { it == AddUserContextState.RulesUnavailable }
            .distinctUntilChanged()
    }

    private data class Inputs(val users: Live, val claimedEmails: List<String>?, val config: JsonObject?, val organization: JsonObject?)

    private suspend fun build(inputs: Inputs): AddUserContextState {
        val unavailable = AddUserContextState.RulesUnavailable
        val users = when (val u = inputs.users) {
            Live.RulesUnavailable -> return unavailable
            is Live.Rows -> u.items
        }
        val viewer = JsonObject(session.userDocument + ("id" to JsonPrimitive(session.uid)))
        val level = session.permissionLevel
        val role = engine.taskViewerRole(session.userDocument) ?: return unavailable
        val operatives = engine.canManageOperatives(session.userDocument) ?: return unavailable
        // `canChangePersonPay`'s writer, from the rulebook's answers for the viewer (iOS `canChangePay`).
        val writer = JsonObject(
            mapOf(
                "userId" to JsonPrimitive(session.uid),
                "isAdmin" to JsonPrimitive(level == ADMIN),
                "isManager" to JsonPrimitive(level == MANAGER),
                "hasOperativesAccess" to JsonPrimitive(operatives),
                "isOperativeMode" to JsonPrimitive(level == OPERATIVE),
            ),
        )
        fun subject(operative: Boolean) = JsonObject(mapOf("userId" to JsonPrimitive(""), "isOperative" to JsonPrimitive(operative)))
        val defaults = engine.parseAnnualLeaveDefaults(
            (inputs.organization?.get("annualLeaveDefaults") as? JsonObject) ?: session.annualLeaveDefaults,
        ) ?: return unavailable
        val start = (defaults["startMonth"] as? JsonPrimitive)?.intOrNull ?: return unavailable
        val leave = LeaveDefaults(
            daysPerYear = (defaults["daysPerYear"] as? JsonPrimitive)?.doubleOrNull ?: return unavailable,
            startMonth = start,
            endMonth = engine.leaveYearEndMonth(start) ?: return unavailable,
            carriesOver = (defaults["carriesOver"] as? JsonPrimitive)?.content == "true",
        )
        return AddUserContextState.Ready(
            AddUserContext(
                roster = users,
                claimedEmails = inputs.claimedEmails,
                viewerIsAdmin = level == ADMIN,
                canManageOperatives = operatives,
                canCreateGhost = engine.canCreateGhost(viewer) ?: return unavailable,
                ghostAccountsEnabled = engine.ghostAccountsEnabled(inputs.config, session.organizationId) ?: return unavailable,
                privatePay = engine.securitySwitchOn(inputs.config, session.organizationId, "privatePay") ?: return unavailable,
                canEnterTaxIds = engine.canViewSensitiveProfile(session.uid, "", role) ?: return unavailable,
                canSetOperativePay = engine.canChangePersonPay(writer, subject(true)) ?: return unavailable,
                canSetOtherPay = engine.canChangePersonPay(writer, subject(false)) ?: return unavailable,
                leaveDefaults = leave,
                sensitiveMax = engine.sensitiveValueMax() ?: return unavailable,
                currencySymbol = engine.organizationCurrencySymbolOrBlank(inputs.organization),
            ),
        )
    }

    companion object {
        const val ADMIN = "admin"
        const val MANAGER = "manager"
        const val OPERATIVE = "operative"
    }
}

/**
 * The organisation's currency sign beside Add user's rate boxes (owner's request of 23 Dec 2026): `resolveOrganizationCurrency`
 * of the organisation document, then `currencySymbol` (iOS `OrgMoney.symbol(currencyCode:)`; the Review Timesheet amount
 * box does the same). '' until the document has loaded, or when either gives no answer: no sign is guessed.
 */
suspend fun RulebookEngine.organizationCurrencySymbolOrBlank(organization: JsonObject?): String {
    val code = resolveOrganizationCurrency(organization ?: return "") ?: return ""
    return currencySymbol(code) ?: ""
}

/** The leave year typed on Add user (iOS `annualLeaveInvitationSection`). */
data class NewLeave(
    val enabled: Boolean,
    /** `addUserLeaveDaysCheck(typed, orgDefaults)`: the days to store (1.188.0, point 136). */
    val daysPerYear: Double?,
    val startMonth: Int,
    val endMonth: Int,
    val carriesOver: Boolean,
)

/** An invitation as the wizard typed it (iOS `AddUserView.createUser` → `UserStore.inviteUser`). */
data class NewInvite(
    val firstName: String,
    val surname: String,
    val email: String,
    val mobileNumber: String,
    /** "admin", "manager" or "operative". */
    val level: String,
    /** "paye" or "self_employed". */
    val employmentType: String,
    /** The toggles shown (`permissionToggleRows`), as the admin left them. */
    val toggles: Map<String, Boolean>,
    val lineManagerIds: List<String>,
    val hasNoLineManager: Boolean,
    /** "day" or "hourly" (web `PayBasisFields`), and its rate; null for none. */
    val payBasis: String = "day",
    val rate: Double?,
    val leave: NewLeave,
    val vatNumber: String,
    val utrNumber: String,
    /** The trade chosen (`STAFF_TRADE_TYPES` value, stored as `tradeTypePreset`); "" for none. */
    val tradeTypePreset: String = "",
    /** "Other"'s own words (`tradeTypeCustom`); "" for none. */
    val tradeTypeCustom: String = "",
)

/**
 * A ghost as the wizard typed it (the rulebook's `GhostDraft`).
 *
 * @property id the ghost's own id, made once by the form and the same at every press of it: pressing again after an answer that
 * was lost writes the same ghost, never a second one.
 */
data class NewGhost(
    val id: String,
    val firstName: String,
    val surname: String,
    /** "day" or "hourly". */
    val payBasis: String,
    val rate: Double?,
    val lineManagerIds: List<String>,
    val leave: NewLeave,
    /** The trade chosen (optional for a ghost), as [NewInvite.tradeTypePreset] / [NewInvite.tradeTypeCustom]. */
    val tradeTypePreset: String = "",
    val tradeTypeCustom: String = "",
)

/**
 * Writes the "Operative added" inbox rows `operativeCreatedNotices` gives (each a `notificationCreateDocument` input):
 * [BookingLeaveNotices.companyActivity]. Best effort: the person is added whatever it reports.
 */
fun interface CompanyActivityNotices {
    suspend fun companyActivity(rows: List<JsonObject>, actorUid: String): NoticeReport
}

sealed interface AddUserResult {
    /**
     * Saved. [emailProblem]: why the set-up email was not sent (iOS `lastInviteEmailProblem`); null when sent or a ghost.
     * [notSaved]: the person was added, but their pay details or tax ids were not saved: a sentence for each ([UserAdder.PAY_NOT_SAVED_NOTE]).
     * [unsent]: the invitation whose set-up email was not sent, for [UserAdding.resendSetupEmail].
     * [notLinked]: their old records were to be linked and were not, for [UserAdding.linkOldRecords].
     * [savedAs]: the ghost was stored by an earlier press, under this name and not the one on the form now.
     */
    data class Created(
        val emailProblem: String?, val notSaved: String? = null, val unsent: UnsentInvite? = null, val notLinked: UnlinkedRecords? = null, val savedAs: String? = null,
    ) : AddUserResult
    data object Offline : AddUserResult
    data object RulesUnavailable : AddUserResult
    /** `usersWithSameName` found people: the warning; Add anyway saves with `nameConfirmed`. */
    data class SameName(val people: List<SameNamePerson>) : AddUserResult
    /** A deleted person had this email: the question, before anything is written. The answer is a [FormerLink]. */
    data class FormerPerson(val offer: FormerPersonOffer) : AddUserResult
    /** Refused before anything was written. [rateField]: the message belongs under the rate field too. */
    data class Refused(val message: String, val rateField: Boolean = false) : AddUserResult
    /** The save of the person failed: nobody was added. */
    data class Failed(val message: String) : AddUserResult
    /**
     * A ghost that may or may not have been added: the server's answer was lost. [message] says that pressing again is safe.
     * [later] waits for the answer that is still to come, null when it says nothing new.
     */
    class Unconfirmed(val message: String, val later: suspend () -> AddUserResult?) : AddUserResult
}

/** What the admin chose when somebody is invited on a deleted person's email ([AddUserResult.FormerPerson]). */
sealed interface FormerLink {
    /** The old records of the people in [offer] go to the new person. */
    data class Link(val offer: FormerPersonOffer) : FormerLink
    data object KeepSeparate : FormerLink
}

/**
 * The old records of [offer]'s people, not linked to the person just added ([userId]). [why]: what to say of it, the rulebook's
 * `FORMER_PERSON_LINK_FAILED_NOTE`; [UserAdder.NOT_CONFIRMED_MESSAGE] while the write may still arrive; [UserAdder.RULES_MESSAGE]
 * when the rulebook did not even give its note.
 */
data class UnlinkedRecords(val userId: String, val offer: FormerPersonOffer, val why: String)

/** An invitation whose set-up email is to go, or did not. [senderUid]: who asked for it; it goes under their sign-in only. */
data class UnsentInvite(val organizationId: String, val email: String, val invitationId: String, val senderUid: String)

/** Sends the invitation's set-up email through the same `sendEmail` function iOS calls (template `invite_setup`). */
fun interface InviteEmailSender {
    /** Null when sent; else why not, in plain words (iOS `AppEmailClient.message`). */
    suspend fun send(invite: UnsentInvite): String?
}

interface UserAdding {
    val connection: StateFlow<Boolean>
    /** [former]: the answer to [AddUserResult.FormerPerson]; null while nobody was asked. */
    suspend fun invite(session: Session, context: AddUserContext, invite: NewInvite, nameConfirmed: Boolean, former: FormerLink? = null): AddUserResult
    suspend fun createGhost(session: Session, context: AddUserContext, ghost: NewGhost, nameConfirmed: Boolean): AddUserResult

    /**
     * The set-up email of the invitation just written, again: nothing is written, so there is nothing to choose between
     * (web `resendInvitationEmail`). Null when sent; else why not.
     */
    suspend fun resendSetupEmail(invite: UnsentInvite): String?

    /** The link of [unlinked] once more: ids already on the list are not added twice. Null when saved; else why not, now. */
    suspend fun linkOldRecords(session: Session, unlinked: UnlinkedRecords): UnlinkedRecords? = unlinked
}

/** What "Give app access" came to. */
sealed interface AppAccessResult {
    /** The invitation is written. [emailProblem]: why its set-up email did not go; null when sent. */
    data class Given(val email: String, val emailProblem: String?, val invite: UnsentInvite) : AppAccessResult
    data object Offline : AppAccessResult
    data object RulesUnavailable : AppAccessResult
    /** Nothing was written: the rulebook's refusal, an email already taken, or the save's own words. */
    data class Refused(val message: String) : AppAccessResult
}

/**
 * Hears what came of an invitation the server answered only after the wait, when its page has long said that it was not
 * confirmed: what was done then and what was not, or its refusal. [person]: whose it is.
 */
interface LateInvites {
    /** Add user's: a [AddUserResult.Created] with nothing left undone is not worth a word. */
    fun added(session: Session, person: String, result: AddUserResult) = Unit

    /** "Give app access"'s. */
    fun accessGiven(session: Session, person: String, result: AppAccessResult) = Unit

    companion object {
        val None = object : LateInvites {}
    }
}

/** Edit user's "Give app access" (an admin, a ghost not yet invited). */
interface AppAccessGiving {
    /** [passedOn]: called before the answer comes back when somebody who asked later gets this same answer: it is theirs to tell. */
    suspend fun giveAppAccess(session: Session, ghost: JsonObject, email: String, passedOn: () -> Unit = {}): AppAccessResult
    suspend fun resendSetupEmail(invite: UnsentInvite): String?
}

/**
 * The Add user writes, as iOS `UserStore.inviteUser` → `FirebaseBackend.createUserInvitation` and
 * `UserStore.createGhost`, and web `inviteUserCore`. Every check and every stored field is a rulebook answer:
 * `inviteDetailsError`, `validateLeaveYearMonths`, `payRateRequiredError`, `permissionsWriteMap`, `userMissingLevel`,
 * `lineManagerRequiredError`, `usersWithSameName`, `invitationIsOperativeOnly`, `inviteEmailOrgLookupConstraints`,
 * `resolveInviteEmailClaim`, `userCreateRequiresAgeConfirmation`, `invitationCreateFields`,
 * `invitePlaceholderUserCreateFields`, `defaultTimesheetsEnabled`, `sharedDocumentPayWrite`,
 * `payProfileWriteFieldsFromProfileWrite`, `sensitiveProfileWriteFields`, `operativeCreatedNotices`; a ghost
 * `ghostCreateError` and `ghostCreateWrites`. Online only (RULEBOOK §2: creating a user sends the invitation).
 *
 * The invitation, the placeholder users document and the email claim are one batch (web 1.31.0 §11); the pay profile
 * and the tax ids follow, then the set-up email. The placeholder is the rulebook's whole document
 * (`invitePlaceholderUserCreateFields(invitation, { userId })`, 1.128.0 P229), so web, iOS and Android write the same
 * person. Adding an operative, by invite or as a ghost, tells the admins (`operativeCreatedNotices`, P231; best effort).
 *
 * An admin who invites somebody on the email of a deleted person is asked first whether their old records go to the new
 * person (§11, 1.59.0, web's Add User): `formerPeopleForEmail` over `deletedPeople`, `formerPersonLinkOfferMessage`. The link is
 * written on the new person's own document, `formerPersonLinkSaves`: no booking is changed, the old ids are added to the logins
 * they go by, a few in each save (1.196.1). An id a colleague goes by since is not (1.187.0), nor one that is a colleague's Operatives entry
 * (1.192.0): the company's people and entries are read whole from the server for it, and when they could not be nothing is linked. As web's, the link follows the invitation, and one that fails is told
 * with the success, never instead of it (`FORMER_PERSON_LINK_FAILED_NOTE`).
 *
 * An invitation the server has not answered within the wait is still sent by Firestore: what follows it (pay, tax ids, link,
 * set-up email, the admins) is done once the server has it, and [late] hears what of that was not. Nothing follows under another
 * account. Kept in memory: an app closed before the answer finishes nothing.
 */
class UserAdder(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val listener: PlannedListener,
    override val connection: StateFlow<Boolean>,
    private val email: InviteEmailSender,
    /** The company's people as stored now, for a link of old records. */
    private val reads: UserDeleteReads,
    /** A ghost's own document, whose answer can be lost. */
    private val records: NewRecordSaver,
    private val newId: () -> String,
    private val readWaitMillis: Long = READ_WAIT_MILLIS,
    /** Invites by email ([INVITES_ON]); a test may switch them off to check the off path. */
    private val invitesOn: Boolean = INVITES_ON,
    /** "Operative added" ([CompanyActivityNotices]); none in tests that do not check it. */
    private val notices: CompanyActivityNotices = CompanyActivityNotices { _, _ -> NoticeReport() },
    private val late: LateInvites = LateInvites.None,
    /** The account signed in now; null: not checked. */
    private val signedInUid: (() -> String?)? = null,
    /** Outlives every page: a late answer is followed here. */
    private val afterwards: CoroutineScope = afterwardsScope(),
) : UserAdding, AppAccessGiving {

    /** An invitation of Add user: as it was [sent], and as it was [asked] for at the last press, which may have changed it since. */
    private class Unanswered(val sent: NewInvite?) {
        var asked = sent
    }

    /** The invitations handed to the server and not answered yet: by who sent them, and their email or ghost. */
    private val unanswered = HashMap<String, Unanswered>()

    private fun accountChanged(session: Session): Boolean = signedInUid != null && signedInUid.invoke() != session.uid

    private fun keyOf(session: Session, whose: String) = "${session.uid}|${session.organizationId}|$whose"

    /** [asked]: Add user's form at this press. */
    private fun isUnanswered(key: String, asked: NewInvite? = null) = synchronized(unanswered) {
        unanswered[key]?.also { if (asked != null) it.asked = asked } != null
    }

    /**
     * Writes the [batch] of an invitation known by [keys]. While one of them has no answer nothing is sent a second time, and it is
     * still [WriteResult.PendingSync]. [whenLate]: the server's answer, once, when it comes after that was said; with true when
     * the [invite] was changed and asked for again meanwhile, which was not sent.
     */
    private suspend fun sendOnce(
        session: Session, keys: Set<String>, batch: List<BatchWrite>, invite: NewInvite? = null, whenLate: suspend (Throwable?, changed: Boolean) -> Unit,
    ): WriteResult {
        val sent = Unanswered(invite)
        fun answered(): Boolean = synchronized(unanswered) {
            unanswered -= keys
            sent.asked != sent.sent
        }
        synchronized(unanswered) {
            if (keys.any { isUnanswered(it, invite) }) return WriteResult.PendingSync
            keys.forEach { unanswered[it] = sent }
        }
        var held = false
        try {
            // Not stopped half way: whoever leaves meanwhile has still sent it, and what follows it depends on the answer.
            return withContext(NonCancellable) {
                writer.batch(batch, session.uid, SyncWriteTrigger.USER_ACTION, onSettledAfterTimeout = { error ->
                    val changed = answered()
                    afterwards.launch { whenLate(error, changed) }
                }).also { held = it == WriteResult.PendingSync }
            }
        } finally {
            if (!held) answered()
        }
    }

    override suspend fun invite(session: Session, context: AddUserContext, invite: NewInvite, nameConfirmed: Boolean, former: FormerLink?): AddUserResult {
        if (!invitesOn) return AddUserResult.Refused(INVITES_OFF_MESSAGE)
        if (!connection.value) return AddUserResult.Offline
        val rules = AddUserResult.RulesUnavailable
        val operative = invite.level == AddUserData.OPERATIVE
        // Who may add at all: an admin, or a manager with the Operatives permission (operatives only, checked below).
        if (!context.viewerIsAdmin && !context.canManageOperatives) return AddUserResult.Refused(NOT_ALLOWED_MESSAGE)
        // 0. The details step's check (`inviteDetailsError`, 1.128.0 P230): names, the email, a trade for a non-admin.
        val details = engine.inviteDetailsError(
            invite.firstName, invite.surname, invite.email, invite.level, invite.tradeTypePreset, invite.tradeTypeCustom,
        ) ?: return rules
        details.value?.let { return AddUserResult.Refused(it) }

        // 1. The leave year and the rate (iOS `createUser` before the name check).
        if (invite.leave.enabled) {
            val yearError = engine.validateLeaveYearMonths(invite.leave.startMonth, invite.leave.endMonth) ?: return rules
            yearError.value?.let { return AddUserResult.Refused(it) }
        }
        val maySetPay = if (operative) context.canSetOperativePay else context.canSetOtherPay
        // A rate the adder may not set is never sent (`canChangePersonPay`).
        val rate = invite.rate.takeIf { maySetPay }
        if (maySetPay) {
            val rateError = engine.payRateRequiredError(invite.employmentType, invite.payBasis, invite.rate) ?: return rules
            rateError.value?.let { return AddUserResult.Refused(it, rateField = true) }
        }

        // 2. The toggles stored (`permissionsWriteMap`: an admin's locked toggles on) and the level check.
        val draft = permissionDraft(invite.level, invite.employmentType, invite.toggles)
        val permissions = engine.permissionsWriteMap(draft, invite.level) ?: return rules
        if (engine.userMissingLevel(JsonObject(mapOf("id" to JsonPrimitive("invite"), "email" to JsonPrimitive("invite")) + permissions)) ?: return rules) {
            return AddUserResult.Refused(MISSING_LEVEL_MESSAGE)
        }

        // 3. The line manager (`lineManagerRequiredError` on the invite as it will be saved).
        val subject = engine.inviteDraftLineManagerSubject(invite.email, invite.level) ?: return rules
        val lineManagerDraft = JsonObject(
            subject + permissions + mapOf(
                "employmentType" to JsonPrimitive(invite.employmentType),
                "permissions" to permissions,
                "assignedManagerUserIds" to JsonArray(invite.lineManagerIds.map(::JsonPrimitive)),
                "hasNoLineManager" to JsonPrimitive(invite.hasNoLineManager),
                "annualLeaveEnabled" to JsonPrimitive(invite.leave.enabled),
            ),
        )
        val lineManagerError = engine.lineManagerRequiredError(lineManagerDraft, context.roster) ?: return rules
        lineManagerError.value?.let { return AddUserResult.Refused(it) }

        // 3b. Pressed again before the server has answered: still not known. The phone's own copy has them already, and would say
        // that somebody has this name, or that the email is in use.
        val (organizationId, emailLower) = engine.inviteEmailOrgLookup(session.organizationId, invite.email) ?: return rules
        if (organizationId.isEmpty() || emailLower.isEmpty()) return AddUserResult.Refused(LOOKUP_MESSAGE)
        val key = keyOf(session, emailLower)
        val typed = invite.copy(email = emailLower)
        if (isUnanswered(key, typed)) return AddUserResult.Failed(NOT_CONFIRMED_MESSAGE)

        // 4. Same name (owner decision 10 Nov): a warning; no answer saves nothing.
        sameName(context, invite.firstName, invite.surname, nameConfirmed)?.let { return it }

        // 4b. A deleted person had this email (§11, 1.59.0): ask before anything is written. Admins only, as web: the security
        // rules let nobody else change the logins a person goes by.
        val linking: FormerPersonOffer? = when (former) {
            null -> {
                val offer = if (context.viewerIsAdmin) formerPeopleOf(session.organizationId, invite.email, context.roster) ?: return rules else Answered(null)
                offer.value?.let { return AddUserResult.FormerPerson(it) }
                null
            }
            FormerLink.KeepSeparate -> null
            // Only who still matches the email as it is now, and has an id nobody took meanwhile.
            is FormerLink.Link -> (engine.formerPeopleForEmail(invite.email, former.offer.people, context.roster, operativeEntries(session.organizationId)) ?: return rules)
                .takeIf { it.isNotEmpty() && context.viewerIsAdmin }?.let { former.offer.copy(people = it) }
        }

        // 5. The invitation, then the checks iOS and web make on it before writing.
        val timesheets = engine.defaultTimesheetsEnabled(permissions["operativeMode"].isOn(), invite.employmentType) ?: return rules
        val invitation = engine.invitationCreateFields(
            JsonObject(
                buildMap {
                    put("email", JsonPrimitive(emailLower))
                    put("organizationId", JsonPrimitive(organizationId))
                    put("invitedBy", JsonPrimitive(session.uid))
                    put("firstName", JsonPrimitive(invite.firstName))
                    put("surname", JsonPrimitive(invite.surname))
                    put("employmentType", JsonPrimitive(invite.employmentType))
                    put("permissions", permissions)
                    put("role", JsonPrimitive(invite.level))
                    put("createdAt", JsonNull)
                    put("mobileNumber", JsonPrimitive(invite.mobileNumber))
                    put("assignedManagerUserIds", JsonArray((if (invite.hasNoLineManager) emptyList() else invite.lineManagerIds).map(::JsonPrimitive)))
                    put("hasNoLineManager", JsonPrimitive(invite.hasNoLineManager))
                    if (rate != null) {
                        put("payBasis", JsonPrimitive(invite.payBasis))
                        put(rateField(invite.payBasis), JsonPrimitive(rate))
                    }
                    if (invite.tradeTypePreset.isNotBlank()) put("tradeTypePreset", JsonPrimitive(invite.tradeTypePreset.trim()))
                    if (invite.tradeTypeCustom.isNotBlank()) put("tradeTypeCustom", JsonPrimitive(invite.tradeTypeCustom.trim()))
                    put("timesheetsEnabled", JsonPrimitive(timesheets))
                    put("annualLeaveEnabled", JsonPrimitive(invite.leave.enabled))
                    invite.leave.daysPerYear?.let { put("annualLeaveDaysPerYear", JsonPrimitive(it)) }
                    put("annualLeaveYearStartMonth", JsonPrimitive(invite.leave.startMonth))
                    put("annualLeaveYearEndMonth", JsonPrimitive(invite.leave.endMonth))
                    put("annualLeaveCarriesOver", JsonPrimitive(invite.leave.carriesOver))
                },
            ),
        ) ?: return AddUserResult.Refused(LOOKUP_MESSAGE)
        if (!context.viewerIsAdmin && engine.invitationIsOperativeOnly(invitation) != true) {
            return AddUserResult.Refused(OPERATIVES_ONLY_MESSAGE)
        }

        // 6. Who already has this email (`resolveInviteEmailClaim`, read from the server).
        val claimed = when (val read = claimInput(organizationId, emailLower)) {
            is ClaimInput.Read -> read
            ClaimInput.NotRead -> return AddUserResult.Refused(claimUnreadMessage(emailLower))
            ClaimInput.NoClaim -> return AddUserResult.Refused(LOOKUP_MESSAGE)
            ClaimInput.RulesUnavailable -> return rules
        }
        val claim = engine.resolveInviteEmailClaim(emailLower, claimed.users, claimed.pointer) ?: return rules
        if (claim.action != ALLOW) return AddUserResult.Refused(engine.constantText(EMAIL_ALREADY_USED) ?: return rules)
        val userId = claim.reuseUserId ?: newId()
        if (engine.userCreateRequiresAgeConfirmation(session.uid, userId) ?: return rules) return AddUserResult.Refused(PLACEHOLDER_MESSAGE)

        // 7. The placeholder users document: the rulebook's whole document (`invitePlaceholderUserCreateFields`, P229).
        val plan = when (val built = engine.invitePlaceholderUserCreateFields(invitation, userId)) {
            null -> return rules
            // The refusal's reasons are codes (`missing_id` …), not words for the person: the general rules failure.
            is InvitePlaceholder.Refused -> return rules
            is InvitePlaceholder.Fields -> built
        }
        val placeholder = plan.set
        val shared = engine.sharedDocumentPayWrite(placeholder, context.privatePay) ?: return rules
        val payFields = if (context.privatePay) engine.payProfileWriteFieldsFromProfileWrite(userId, placeholder) ?: return rules else null
        val payPath = if (payFields?.value != null) engine.payProfilePath(organizationId, userId) ?: return rules else null
        val tax = if (context.canEnterTaxIds && (invite.vatNumber.isNotBlank() || invite.utrNumber.isNotBlank())) {
            val path = engine.sensitiveProfileDocPath(userId) ?: return rules
            when (val built = engine.sensitiveProfileWriteFields(invite.utrNumber.trim(), invite.vatNumber.trim(), session.uid)) {
                null -> return rules
                is SensitiveProfileWrite.Refused -> return AddUserResult.Refused(built.error)
                is SensitiveProfileWrite.Fields -> path to built.fields
            }
        } else null

        // 8. One batch: the invitation, the placeholder and the email claim.
        val invitationId = newId()
        val batch = listOf(
            BatchWrite.SetDocument("$INVITATIONS/$invitationId", invitation, withMetadata = false, serverTimeFields = listOf(CREATED_AT)),
            BatchWrite.SetDocument(plan.path, shared, withMetadata = plan.withWriteMetadata, serverTimeFields = plan.serverTimeFields),
            BatchWrite.SetDocument(claimed.path, JsonObject(mapOf("userId" to JsonPrimitive(userId))), withMetadata = false),
        )
        // From here the person is added: a failed pay or tax write is reported with the success, never instead of it,
        // and the set-up email is still sent. Under the account that added them only: the note says what another one left undone.
        suspend fun rest(changed: Boolean = false): AddUserResult.Created {
            val notSaved = mutableListOf<String>()
            // What was typed at a press since was never sent: a rate put right must not be thought saved.
            if (changed) notSaved += SAVED_AS_FIRST_TYPED_NOTE
            if (payPath != null) {
                val op = BatchWrite.SetDocument(payPath, payFields!!.value!!, withMetadata = true, merge = true)
                val result = if (accountChanged(session)) WriteResult.NotAllowed else writer.batch(listOf(op), session.uid, SyncWriteTrigger.USER_ACTION)
                notSaved += listOfNotNull(notSavedNote(result, PAY_NOT_SAVED_NOTE, PAY_UNCONFIRMED_NOTE))
            }
            if (tax != null) {
                val result = if (accountChanged(session)) WriteResult.NotAllowed else writer.setDocument(tax.first, tax.second, session.uid, SyncWriteTrigger.USER_ACTION, withMetadata = false, serverTimeFields = listOf(UPDATED_AT))
                notSaved += listOfNotNull(notSavedNote(result, TAX_IDS_NOT_SAVED_NOTE, TAX_IDS_UNCONFIRMED_NOTE))
            }
            val notLinked = linking?.let { link(session, userId, it) }

            // 9. The set-up email. The invitation stands either way; a failed send is shown, with Send again ([resendSetupEmail]).
            val setupEmail = UnsentInvite(organizationId, emailLower, invitationId, session.uid)
            val emailProblem = email.send(setupEmail)
            // 10. "Operative added" to the admins (iOS `notifyOperativeInvited`, web `notifyOperativeCreated`): only for an
            // operative-only invitation, the rulebook's `invitationIsOperativeOnly` (iOS: operative mode, no manager or admin access).
            if (engine.invitationIsOperativeOnly(invitation) == true) {
                tellAdmins(session, organizationId, context, JsonObject(mapOf(
                    "id" to JsonPrimitive(userId),
                    "firstName" to JsonPrimitive(invite.firstName),
                    "surname" to JsonPrimitive(invite.surname),
                    "email" to JsonPrimitive(emailLower),
                )))
            }
            return AddUserResult.Created(emailProblem, notSaved.joinToString(" ").ifEmpty { null }, if (emailProblem == null) null else setupEmail, notLinked)
        }
        val person = "${invite.firstName} ${invite.surname}".trim()
        // From here to the end whatever becomes of the page, or of the company it was opened in: a person half added, or their old
        // records left unlinked, would be told nowhere.
        return withContext(NonCancellable) {
            val sent = sendOnce(session, setOf(key), batch, typed) { error, changed ->
                late.added(session, person, when (writer.storedAfterAll(engine, error, "$INVITATIONS/$invitationId", invitation)) {
                    true -> rest(changed)
                    false -> failure(writer.outcomeOf(error!!, isCreate = true)) ?: return@sendOnce
                    null -> AddUserResult.Failed(NOT_CONFIRMED_MESSAGE)
                })
            }
            failure(sent) ?: rest()
        }
    }

    /**
     * The offer about the deleted people of [organizationId] who had [email]; `Answered(null)`: nobody to ask about, or their list
     * could not be read, which never holds up an invitation (web `loadFormerPeople`; Data health still names them). Null: no answer.
     */
    private suspend fun formerPeopleOf(organizationId: String, email: String, roster: List<JsonObject>): Answered<FormerPersonOffer>? {
        val collection = engine.textConstant("DELETED_PEOPLE_COLLECTION") ?: return null
        val rows = withTimeoutOrNull(readWaitMillis) {
            listener.listen(organizationId, listOf(PlannedQuery.All(collection))).firstOrNull { !it.fromCache || it.failedSources > 0 }
        }?.takeIf { it.failedSources == 0 } ?: return Answered(null)
        if (rows.documents.isEmpty()) return Answered(null)
        val deleted = engine.parseFormerPeople(rows.documents) ?: return null
        // The Operatives list can only take somebody out of the answer, so nobody waits for it unless there is somebody.
        val found = engine.formerPeopleForEmail(email, deleted, roster, operatives = null) ?: return null
        if (found.isEmpty()) return Answered(null)
        val entries = operativeEntries(organizationId)
        val people = if (entries == null) found else engine.formerPeopleForEmail(email, deleted, roster, entries) ?: return null
        return Answered(if (people.isEmpty()) null else engine.formerPersonOffer(people) ?: return null)
    }

    /** Every Operatives entry of the company, with whose it is, as the server has them now. Null: not read. */
    private suspend fun operativeEntries(organizationId: String): List<JsonObject>? =
        (reads.query("organizations/$organizationId/$STAFF_OPERATIVES") as? ServerRead.Found)?.value?.map(::formerPersonLinkEntry)

    override suspend fun linkOldRecords(session: Session, unlinked: UnlinkedRecords): UnlinkedRecords? =
        if (!connection.value) unlinked else withContext(NonCancellable) { link(session, unlinked.userId, unlinked.offer) }

    /**
     * `formerPersonLinkSaves` onto the person's own document, one after the other: the first that is not saved ends it, and what is
     * linked by then stays. Null when all are saved, or when there is nothing to add.
     */
    private suspend fun link(session: Session, userId: String, offer: FormerPersonOffer): UnlinkedRecords? {
        suspend fun notLinked() = UnlinkedRecords(userId, offer, engine.formerPersonLinkFailedNote() ?: RULES_MESSAGE)
        // Without an answer from the rules the note is said too: "Couldn't load the rules" alone reads as if nobody was added.
        val roster = wholeRoster(session) ?: return notLinked()
        val entries = operativeEntries(session.organizationId)
        val saves = engine.formerPersonLinkSaves(userId, offer.people, roster.value, entries, session.uid) ?: return notLinked()
        if (saves.isEmpty()) return if (roster.value == null || entries == null) notLinked() else null
        for (write in saves) {
            if (accountChanged(session)) return notLinked()
            val tokens = write.arrayUnion.entries.associate { (field, ids) -> "$ARRAY_UNION_TOKEN$field" to writer.arrayUnion(ids) }
            val set = JsonObject(write.set + write.arrayUnion.keys.associateWith { JsonPrimitive("$ARRAY_UNION_TOKEN$it") })
            // The builder's `set` already carries `writeMetadataFields(uid, 'android')`.
            when (writer.update("$USERS/$userId", RulebookWrite(set), session.uid, SyncWriteTrigger.USER_ACTION, withMetadata = false, tokens = tokens, serverTimeFields = listOf(UPDATED_AT))) {
                WriteResult.Saved, WriteResult.NothingToWrite -> Unit
                // The phone still holds it and may yet send it: not "could not be linked".
                WriteResult.PendingSync -> return UnlinkedRecords(userId, offer, NOT_CONFIRMED_MESSAGE)
                else -> return notLinked()
            }
        }
        return null
    }

    /**
     * Every account of the company, each its own row, as the server has them now: its own list, and who it names whose document
     * names another company ([AnchoredPeople]). `Answered(null)`: not read whole, also when the server refused one person's
     * document, as on web: the other ids they go by are not known then, and one of them could be linked away. One it says is not
     * there is nobody's. Null: no answer from the rulebook.
     */
    private suspend fun wholeRoster(session: Session): Answered<List<JsonObject>?>? = coroutineScope {
        val organizationId = session.organizationId
        val list = async { reads.query(USERS, equals = listOf("organizationId" to organizationId)) }
        val company = async { reads.document("organizations/$organizationId") }
        val listed = (list.await() as? ServerRead.Found)?.value
        val organization = (company.await() as? ServerRead.Found)?.value
        if (listed == null || organization == null) return@coroutineScope Answered(null)
        val rows = listed.map { JsonObject(it.data + ("id" to JsonPrimitive(it.id))) }
        val others = AnchoredPeople(engine, reads, organizationId, readsStatus = false, readsDetails = false).readEach(rows, organization, session.uid) ?: return@coroutineScope null
        if (others.unread.isNotEmpty()) return@coroutineScope Answered(null)
        val everyone = listed + others.documents
        val people = engine.parseUsers(everyone, null, session.timeZone) ?: return@coroutineScope null
        // A document its reader turned down is somebody whose ids are not known.
        if (people.size != everyone.size) return@coroutineScope Answered(null)
        // The second logins linked to somebody are ids they go by too, and the reader leaves them out.
        Answered(people.zip(everyone) { person, stored -> (stored.data[SAME_EMAIL_IDS] as? JsonArray)?.let { JsonObject(person + (SAME_EMAIL_IDS to it)) } ?: person })
    }

    override suspend fun resendSetupEmail(invite: UnsentInvite): String? = email.send(invite)

    /**
     * iOS `UserStore.giveGhostAppAccess`: `ghostUpgradeRefusal` with the email, the live-claim check of Add user, then
     * `ghostUpgradeWrites` in one batch (the ghost's email, the invitation, the email claim), then the set-up email.
     * [ghost] is their `users` document as stored, with its `id`.
     *
     * One at a time for each person: the box may be closed, and the page left and opened again, while one is on its way.
     * Asked again meanwhile, the answer is that one's (its email is in it), so nobody is invited twice. The one
     * exception: that one was refused with nothing written, and this is another email. Then this one is sent.
     *
     * Called on the main thread, as every view model does: [Giving.waiting] is a plain list.
     */
    override suspend fun giveAppAccess(session: Session, ghost: JsonObject, email: String, passedOn: () -> Unit): AppAccessResult {
        if (!connection.value) return AppAccessResult.Offline
        val ghostId = ghost.text("id") ?: return AppAccessResult.RulesUnavailable
        val mine = Giving(Ask(email, passedOn))
        while (true) {
            val before = givingAccess.putIfAbsent(ghostId, mine) ?: break
            before.waiting += mine.ask
            val answer = try { before.answer.await() } finally { before.waiting -= mine.ask }
            if (before.answers(mine.ask, answer)) return answer
            givingAccess.remove(ghostId, before)
        }
        try {
            return sendAppAccess(session, ghost, ghostId, email).also(mine::answered)
        } catch (e: Throwable) {
            mine.answer.completeExceptionally(e)
            throw e
        } finally {
            givingAccess.remove(ghostId, mine)
        }
    }

    /** Somebody asking for an invitation: the [email] as typed, and what to call when a later one gets the same answer. */
    private class Ask(val email: String, val passedOn: () -> Unit)

    /** An invitation on its way for [ask], who asked meanwhile (in turn), and its answer once it has come. */
    private class Giving(val ask: Ask) {
        val waiting = CopyOnWriteArrayList<Ask>()
        val answer = CompletableDeferred<AppAccessResult>()

        /** Whether [result] is [other]'s answer too; if not, [other]'s own email is sent now. */
        fun answers(other: Ask, result: AppAccessResult): Boolean {
            // One whose save was not confirmed may still arrive: another beside it could invite the person twice.
            val nothingWritten = result is AppAccessResult.Refused && result.message != NOT_CONFIRMED_MESSAGE
            return !nothingWritten || ask.email == other.email
        }

        /** All who get [result] but the last to ask hear that it is passed on, before any of them has it. */
        fun answered(result: AppAccessResult) {
            (listOf(ask) + waiting.filter { answers(it, result) }).dropLast(1).forEach { it.passedOn() }
            answer.complete(result)
        }
    }

    /** The invitations of [giveAppAccess] on their way, by the ghost's id. */
    private val givingAccess = ConcurrentHashMap<String, Giving>()

    private suspend fun sendAppAccess(session: Session, ghost: JsonObject, ghostId: String, email: String): AppAccessResult {
        val rules = AppAccessResult.RulesUnavailable
        // As Add user's. The ghost has a key of their own as well: with another email they would be invited twice.
        val ghostKey = keyOf(session, "$USERS/$ghostId")
        if (isUnanswered(ghostKey)) return AppAccessResult.Refused(NOT_CONFIRMED_MESSAGE)
        val viewer = JsonObject(session.userDocument + ("id" to JsonPrimitive(session.uid)))
        val refusal = engine.ghostUpgradeRefusalMessage(viewer, ghost, email) ?: return rules
        refusal.value?.let { return AppAccessResult.Refused(it) }
        val (organizationId, emailLower) = engine.inviteEmailOrgLookup(session.organizationId, email) ?: return rules
        if (organizationId.isEmpty() || emailLower.isEmpty()) return AppAccessResult.Refused(LOOKUP_MESSAGE)
        val key = keyOf(session, emailLower)
        if (isUnanswered(key)) return AppAccessResult.Refused(NOT_CONFIRMED_MESSAGE)
        val read = when (val claimed = claimInput(organizationId, emailLower)) {
            is ClaimInput.Read -> claimed
            ClaimInput.NotRead -> return AppAccessResult.Refused(claimUnreadMessage(emailLower))
            ClaimInput.NoClaim -> return AppAccessResult.Refused(LOOKUP_MESSAGE)
            ClaimInput.RulesUnavailable -> return rules
        }
        val claim = engine.resolveInviteEmailClaim(emailLower, read.users, read.pointer) ?: return rules
        if (claim.action != ALLOW) return AppAccessResult.Refused(engine.constantText(EMAIL_ALREADY_USED) ?: return rules)

        val invitationId = newId()
        val plan = engine.ghostUpgradeWrites(viewer, organizationId, ghostId, ghost, email, invitationId, session.uid, session.uid) ?: return rules
        val batch = listOf(
            // The plan's `set` already carries `writeMetadataFields(uid, 'android')`.
            BatchWrite.UpdateDocument(plan.userPath, RulebookWrite(plan.userSet, plan.userRemove), withMetadata = false, serverTimeFields = listOf(UPDATED_AT)),
            BatchWrite.SetDocument(plan.invitationPath, plan.invitation, withMetadata = false, serverTimeFields = listOf(CREATED_AT)),
            BatchWrite.SetDocument(plan.claimPath, plan.claim, withMetadata = false),
        )
        val unsent = UnsentInvite(organizationId, emailLower, invitationId, session.uid)
        suspend fun given() = AppAccessResult.Given(emailLower, this.email.send(unsent), unsent)
        fun refused(failed: AddUserResult) = if (failed is AddUserResult.Failed) AppAccessResult.Refused(failed.message) else rules
        val sent = sendOnce(session, setOf(key, ghostKey), batch) { error, _ ->
            val result = when (writer.storedAfterAll(engine, error, plan.invitationPath, plan.invitation)) {
                true -> given()
                false -> refused(failure(writer.outcomeOf(error!!), NotSaved.APP_ACCESS) ?: return@sendOnce)
                null -> AppAccessResult.Refused(NOT_CONFIRMED_MESSAGE)
            }
            late.accessGiven(session, "${ghost.text("firstName").orEmpty()} ${ghost.text("surname").orEmpty()}".trim(), result)
        }
        return failure(sent, NotSaved.APP_ACCESS)?.let(::refused) ?: given()
    }

    /** `operativeCreatedNotices` written through [notices]; best effort (no answer or a failed row changes nothing saved). */
    private suspend fun tellAdmins(session: Session, organizationId: String, context: AddUserContext, person: JsonObject) {
        val rows = engine.operativeCreatedNotices(person, organizationId, session.uid, session.email, context.roster) ?: return
        if (rows.isNotEmpty() && !accountChanged(session)) notices.companyActivity(rows, session.uid)
    }

    override suspend fun createGhost(session: Session, context: AddUserContext, ghost: NewGhost, nameConfirmed: Boolean): AddUserResult {
        if (!connection.value) return AddUserResult.Offline
        val rules = AddUserResult.RulesUnavailable
        val words = engine.textConstant("GHOST_CREATE_REFUSED_MESSAGE")
        // `ghostToggleVisible`: `canCreateGhost` (the Operatives permission) and the `ghostAccounts` switch, as the form.
        val allowed = engine.ghostToggleVisible(context.canCreateGhost, context.ghostAccountsEnabled) ?: return rules
        if (!allowed) return AddUserResult.Refused(words ?: return rules)
        if (ghost.leave.enabled) {
            val yearError = engine.validateLeaveYearMonths(ghost.leave.startMonth, ghost.leave.endMonth) ?: return rules
            yearError.value?.let { return AddUserResult.Refused(it) }
        }
        // The list of people may show this very ghost already: the write of an earlier press, whose answer was lost.
        val others = context.copy(roster = context.roster.filter { (it["id"] as? JsonPrimitive)?.content != ghost.id })
        val draft = ghostDraft(ghost)
        val error = engine.ghostCreateError(draft, others.roster) ?: return rules
        error.value?.let { return AddUserResult.Refused(it) }
        sameName(others, ghost.firstName, ghost.surname, nameConfirmed)?.let { return it }
        val plan = engine.ghostCreateWrites(session.organizationId, ghost.id, draft, session.uid, context.privatePay, others.roster) ?: return rules
        val rest = ghosts.getOrPut(ghost.id) { GhostRest(session, others) }
        rest.pay = plan.payProfile
        rest.asked += plan.user.fields.keys
        val record = NewRecord(
            form = ghost.id, folder = plan.user.path.substringBeforeLast('/'), fields = plan.user.fields, uid = session.uid, withMetadata = false,
            serverTimeFields = plan.user.serverTimeFields,
            // The security rules refuse a look by id at a person who is not there, and answer the company's own list.
            lookBy = LookBy("organizationId", session.organizationId), id = ghost.id, changedLater = true,
        )
        // Once the ghost is saved the rest of it always follows, also when the page has gone or the answer comes late.
        // It is followed to its answer also when the company was left meanwhile: the app says then what the page cannot.
        val answer = when (val save = withContext(NonCancellable) { records.save(record) { rest.finish(it) } }) {
            NewRecordSave.RulesUnavailable -> return rules
            NewRecordSave.NotAllowed -> return AddUserResult.Failed(NOT_ALLOWED_MESSAGE)
            is NewRecordSave.Answer -> save
        }
        if (answer.outcome == NewRecordOutcome.UNKNOWN) {
            return AddUserResult.Unconfirmed(GHOST_UNCONFIRMED_MESSAGE) { answer.later()?.let { ghostResult(it, rest, plan.user.fields) } }
        }
        return ghostResult(answer, rest, plan.user.fields).also { answer.seen() }
    }

    /**
     * What a press that [asked] for these fields says of [answer], which is known. `newRecordSaveOutcome` compares every text,
     * number and yes/no it is asked about. An earlier try's as well: a list that is not the one stored (the line managers), and
     * what an earlier press asked for and this one left out (a trade cleared), still stored.
     */
    private suspend fun ghostResult(answer: NewRecordSave.Answer, rest: GhostRest, asked: JsonObject): AddUserResult {
        if (!answer.saved) return AddUserResult.Failed(GHOST_NOT_ADDED_MESSAGE)
        val notSaved = withContext(NonCancellable) { rest.finish(answer) }
        val otherLists = asked.any { (field, value) -> value !is JsonPrimitive && answer.stored?.get(field) != value }
        val leftOut = (rest.asked - asked.keys).any { field -> answer.stored?.get(field).let { it != null && it !is JsonNull } }
        val earlier = GHOST_EARLIER_SAVED_MESSAGE.takeIf { answer.outcome == NewRecordOutcome.OTHER_SAVED || otherLists || leftOut }
        fun nameOn(document: JsonObject?) = listOfNotNull(document?.text("firstName"), document?.text("surname")).joinToString(" ").trim()
        val savedAs = nameOn(answer.stored).takeIf { it.isNotEmpty() && it != nameOn(asked) }
        return AddUserResult.Created(null, listOfNotNull(earlier, notSaved).joinToString(" ").ifEmpty { null }, savedAs = savedAs)
    }

    /** What follows the document of each ghost asked for, by its id. */
    private val ghosts = ConcurrentHashMap<String, GhostRest>()

    /**
     * What follows a ghost's own document, whichever press or late answer comes to it first: the pay profile, whose security
     * rules read that document (so the two cannot be one batch: a manager's would be refused), and the word to the admins.
     */
    private inner class GhostRest(private val session: Session, private val context: AddUserContext) {
        /** The last press's pay profile; null when the pay is on the ghost's own document. */
        @Volatile var pay: PlannedDocument? = null

        /** The fields any press of this form asked for on the ghost's own document. */
        val asked: MutableSet<String> = ConcurrentHashMap.newKeySet()
        private val turn = Mutex()
        private var tried: PlannedDocument? = null
        private var problem: String? = null
        private var told = false

        /**
         * What to say when the pay was not saved, null when it was. It is written once for each change of it, and once more after a failure
         * when the button is pressed again ([NewRecordSave.Answer.kept]).
         */
        suspend fun finish(saved: NewRecordSave.Answer): String? = turn.withLock {
            val wanted = pay
            if (wanted != null && (wanted != tried || saved.kept && problem != null)) {
                tried = wanted
                val result = writer.setDocument(wanted.path, wanted.fields, session.uid, SyncWriteTrigger.USER_ACTION, withMetadata = false, serverTimeFields = wanted.serverTimeFields)
                problem = notSavedNote(result, PAY_NOT_SAVED_NOTE, PAY_UNCONFIRMED_NOTE)
            }
            if (!told) {
                told = true
                // A ghost is an operative: the admins are told (iOS `UserStore+Ghosts`, web `createGhostOperative`).
                tellAdmins(session, session.organizationId, context, JsonObject(mapOf(
                    "id" to JsonPrimitive(saved.id),
                    "firstName" to JsonPrimitive(saved.stored?.text("firstName").orEmpty()),
                    "surname" to JsonPrimitive(saved.stored?.text("surname").orEmpty()),
                )))
            }
            problem
        }
    }

    private suspend fun sameName(context: AddUserContext, firstName: String, surname: String, confirmed: Boolean): AddUserResult? {
        val people = engine.usersWithSameName(context.roster, firstName, surname, context.claimedEmails)
            ?: return AddUserResult.Refused(SAME_NAME_UNAVAILABLE_MESSAGE)
        return if (confirmed || people.isEmpty()) null else AddUserResult.SameName(people)
    }

    private sealed interface ClaimInput {
        /** What `resolveInviteEmailClaim` is asked about an email, and [path], its claim document (`userEmailClaimPath`). */
        class Read(val path: String, val users: List<JsonObject>, val pointer: JsonObject) : ClaimInput

        /** The users, the claim, or the user it names could not be read in time. */
        data object NotRead : ClaimInput

        /** `userEmailClaimPath` has no claim for this company and email. */
        data object NoClaim : ClaimInput

        data object RulesUnavailable : ClaimInput
    }

    /**
     * iOS `inviteEmailClaimInput` / web `loadInviteClaimState`: the organisation's users with this email, the
     * claim document (`userEmailClaimPath`) and the user it names (`parseUserEmailClaim`), each the server's first
     * answer. One that could not be read refuses the save ([ClaimInput.NotRead]), as web: asked without the claim and with
     * nobody here on that email, the rulebook answers "allow", and the save would replace somebody's claim (known issue #870).
     * The user it names is let go when the server refuses that read, as the iPhone does: the account is gone.
     */
    private suspend fun claimInput(organizationId: String, email: String): ClaimInput {
        val claim = engine.userEmailClaimPath(organizationId, email) ?: return ClaimInput.RulesUnavailable
        val path = claim.value ?: return ClaimInput.NoClaim
        val users = serverRead(listener.listenUsers(organizationId)) ?: return ClaimInput.NotRead
        val existing = users.documents
            .filter { (it.data["email"] as? JsonPrimitive)?.content == email && (it.data["organizationId"] as? JsonPrimitive)?.content == organizationId }
            .map { claimUser(it.id, it.data) }
            .toMutableList()
        val pointerRows = serverRead(listener.listenDocument(path)) ?: return ClaimInput.NotRead
        val pointerDoc = pointerRows.documents.firstOrNull()
        val pointedId = (engine.parseUserEmailClaim(pointerDoc?.data) ?: return ClaimInput.RulesUnavailable).value.orEmpty()
        // A pointer to a user that could not be read refuses the invite (web `loadInviteClaimState`): nothing is guessed.
        // Refused is the one exception: the security rules hide an account that is gone, so the claim is left over and the
        // rulebook is asked with nobody there (iOS `InviteEmailCheckFailure.readingPointedAccount`).
        val pointedUser = if (pointedId.isNotEmpty()) {
            val rows = answer(listener.listenDocument("$USERS/$pointedId"))?.takeIf { it.failedSources == 0 || it.refused } ?: return ClaimInput.NotRead
            rows.takeUnless { it.refused }?.documents?.firstOrNull()?.let { claimUser(pointedId, it.data) }
        } else null
        if (pointedUser != null && existing.none { (it["userId"] as? JsonPrimitive)?.content == pointedId }) existing += pointedUser
        val pointer = JsonObject(
            buildMap {
                put("exists", JsonPrimitive(pointerDoc != null))
                if (pointedId.isNotEmpty()) put("pointedUserId", JsonPrimitive(pointedId))
                put("pointedUser", pointedUser ?: JsonNull)
            },
        )
        return ClaimInput.Read(path, existing, pointer)
    }

    private suspend fun serverRead(rows: Flow<PlannedRows>): PlannedRows? = answer(rows)?.takeIf { it.failedSources == 0 }

    /** The server's first answer, a failure among them; null when none came in time. */
    private suspend fun answer(rows: Flow<PlannedRows>): PlannedRows? =
        withTimeoutOrNull(readWaitMillis) { rows.first { !it.fromCache || it.failedSources > 0 } }

    /** What is said of a later step of somebody who is added: null when it was saved, [refused] when it was not, [unconfirmed] when no answer came. */
    private fun notSavedNote(result: WriteResult, refused: String, unconfirmed: String): String? = when (result) {
        WriteResult.Saved, WriteResult.NothingToWrite -> null
        WriteResult.PendingSync -> unconfirmed
        else -> refused
    }

    private suspend fun failure(result: WriteResult, sentence: String = NotSaved.ADD_PERSON): AddUserResult? = when (result) {
        WriteResult.Saved, WriteResult.NothingToWrite -> null
        // Online only: a write left waiting for the server did not reach it.
        WriteResult.PendingSync -> AddUserResult.Failed(NOT_CONFIRMED_MESSAGE)
        WriteResult.RulesUnavailable -> AddUserResult.RulesUnavailable
        WriteResult.NotAllowed -> AddUserResult.Failed(NOT_ALLOWED_MESSAGE)
        is WriteResult.Refused -> AddUserResult.Failed(result.message)
        is WriteResult.Failed -> AddUserResult.Failed(engine.failureWords(sentence, result))
    }

    companion object {
        const val READ_WAIT_MILLIS = 8_000L

        /**
         * Invites by email (parity A57): on since rulebook 1.128.0, which gives the whole placeholder users document
         * (`invitePlaceholderUserCreateFields`, P229), the details check (`inviteDetailsError`, P230) and the trade list
         * (`STAFF_TRADE_TYPES`, P227). The set-up email is the `sendEmail` function's `invite_setup` template, rendered by
         * the function from the stored invitation ([FirebaseInviteEmailSender]). What still differs: known issue #151.
         */
        const val INVITES_ON: Boolean = true
        const val INVITES_OFF_MESSAGE = "Adding someone by email is done on the iPhone or web for now."

        private const val ALLOW = "allow"
        private const val USERS = "users"
        private const val SAME_EMAIL_IDS = "sameEmailUserIds"
        private const val INVITATIONS = "invitations"
        private const val CREATED_AT = "createdAt"
        private const val UPDATED_AT = "updatedAt"
        private const val ARRAY_UNION_TOKEN = "\u0000former-person-union:"

        // iOS and web wording.
        const val MISSING_LEVEL_MESSAGE = "Choose a user level (admin, manager or operative) before inviting this person."
        const val OPERATIVES_ONLY_MESSAGE = "Managers can only add operatives."
        const val LOOKUP_MESSAGE = "Organisation and email are required to invite a user."
        const val PLACEHOLDER_MESSAGE = "Could not check the invite placeholder. Try again."
        const val SAME_NAME_UNAVAILABLE_MESSAGE = "Couldn't check this user — try again."
        const val NOT_CONFIRMED_MESSAGE = "The server did not confirm the save. Check your connection and try again."
        // A ghost whose answer was lost. The rulebook has no words for it: these are the app's own (known issue #1550).
        const val GHOST_UNCONFIRMED_MESSAGE = "The connection dropped before this was confirmed, so they may already be added. Check the connection and try again: they won't be added twice."
        /** The same once Add user has closed: its next form is another ghost. */
        const val GHOST_UNCONFIRMED_LEFT_MESSAGE = "The connection dropped before this was confirmed, so they may already be added. Look for them under Operatives before you add them again."
        const val GHOST_NOT_ADDED_MESSAGE = "The server did not take this, so they were not added. Check your connection and try again."

        /** After "<name> was added.", as the two below. */
        const val GHOST_EARLIER_SAVED_MESSAGE = "What you changed after your first try may not be saved. Check their details in Edit user."
        /** The website's words (`INVITE_PAY_NOT_SAVED_NOTE`). Without a pay profile a PAYE person reads as self-employed. */
        const val PAY_NOT_SAVED_NOTE = "Their pay details (PAYE or self-employed, and the rate) were not saved. Open their profile and set them."
        /** The website's words (`INVITE_TAX_IDS_NOT_SAVED_NOTE`). */
        const val TAX_IDS_NOT_SAVED_NOTE = "Their VAT and UTR numbers were not saved. Open their profile and add them."
        /** The app's own words, when no answer came: the save may still arrive. */
        const val PAY_UNCONFIRMED_NOTE = "The connection dropped before their pay details were confirmed. Check them in their profile."
        const val TAX_IDS_UNCONFIRMED_NOTE = "The connection dropped before their VAT and UTR numbers were confirmed. Check them in their profile."
        /** The app's own words (known issue #1752): the form was changed and pressed again before the server had answered the first press. */
        const val SAVED_AS_FIRST_TYPED_NOTE = "What was typed first was saved, not the changes since: check their pay and details in Edit user."
        const val NOT_ALLOWED_MESSAGE = "You don't have permission to add this person."
        const val RULES_MESSAGE = "Couldn't load the rules — try again"

        /** The rulebook's one sentence for an email somebody in the company already has (1.194.2, §11). */
        const val EMAIL_ALREADY_USED = "EMAIL_ALREADY_USED_MESSAGE"

        fun claimUnreadMessage(email: String) = "Could not check whether $email is already in this organisation. Try again."

        /** The permission subject the rules read for an invite (iOS `invitePermissionDraft`). */
        fun permissionDraft(level: String, employmentType: String, toggles: Map<String, Boolean>): JsonObject {
            val flags = toggles.mapValues { JsonPrimitive(it.value) }
            return JsonObject(
                flags + mapOf(
                    "role" to JsonPrimitive(level),
                    "isSuperAdmin" to JsonPrimitive(false),
                    "employmentType" to JsonPrimitive(employmentType),
                    "permissions" to JsonObject(flags),
                ),
            )
        }

        /** The rulebook's `GhostDraft` (iOS `ghostDraft`). */
        fun ghostDraft(ghost: NewGhost): JsonObject = JsonObject(
            buildMap {
                put("firstName", JsonPrimitive(ghost.firstName))
                put("surname", JsonPrimitive(ghost.surname))
                put("payBasis", JsonPrimitive(ghost.payBasis))
                if (ghost.tradeTypePreset.isNotBlank()) put("tradeTypePreset", JsonPrimitive(ghost.tradeTypePreset.trim()))
                if (ghost.tradeTypeCustom.isNotBlank()) put("tradeTypeCustom", JsonPrimitive(ghost.tradeTypeCustom.trim()))
                if (ghost.rate != null) put(rateField(ghost.payBasis), JsonPrimitive(ghost.rate))
                put("lineManagerIds", JsonArray(ghost.lineManagerIds.sorted().map(::JsonPrimitive)))
                put(
                    "annualLeave",
                    JsonObject(
                        buildMap {
                            put("enabled", JsonPrimitive(ghost.leave.enabled))
                            if (ghost.leave.enabled) {
                                ghost.leave.daysPerYear?.let { put("daysPerYear", JsonPrimitive(it)) }
                                put("startMonth", JsonPrimitive(ghost.leave.startMonth))
                                put("endMonth", JsonPrimitive(ghost.leave.endMonth))
                                put("carriesOver", JsonPrimitive(ghost.leave.carriesOver))
                            }
                        },
                    ),
                )
            },
        )

        /** The field a rate of [payBasis] is given in. */
        private fun rateField(payBasis: String): String = if (payBasis == "hourly") "hourlyRate" else "dayRate"

        /** One `InviteEmailClaimUser` row: the document's fields as the rulebook reads them (web `inviteClaimUserFromDoc`). */
        private fun claimUser(id: String, data: JsonObject): JsonObject {
            fun t(key: String): JsonElement = (data[key] as? JsonPrimitive)?.takeIf { it.isString } ?: JsonPrimitive("")
            fun b(key: String): JsonElement = (data[key] as? JsonPrimitive)?.takeUnless { it.isString } ?: JsonNull
            return JsonObject(
                mapOf(
                    "userId" to JsonPrimitive(id),
                    "email" to t("email"), "firstName" to t("firstName"), "surname" to t("surname"), "lastName" to t("lastName"),
                    "name" to t("name"), "displayName" to t("displayName"), "passwordSet" to b("passwordSet"), "isActive" to b("isActive"),
                    "mobileNumber" to t("mobileNumber"), "mobile" to t("mobile"), "phone" to t("phone"),
                ),
            )
        }

        private fun JsonElement?.isOn(): Boolean = (this as? JsonPrimitive)?.content == "true"
    }
}

const val INVITE_EMAIL_UNCONFIRMED = "the email service did not confirm the send — check your inbox before sending again"

/**
 * The `sendEmail` answer in iOS's words (`MaterialRequestEmailPayload.parseResponse`, `AppEmailClient.message`): null
 * when sent, else why not.
 */
fun inviteEmailProblem(status: Int, text: String): String? {
    val json = runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: JsonObject(emptyMap())
    fun flag(key: String) = (json[key] as? JsonPrimitive)?.booleanOrNull == true
    if (status == 409 && flag("inProgress")) return "this email is already being sent"
    if (flag("unconfirmed")) return INVITE_EMAIL_UNCONFIRMED
    if (status != 200) {
        val raw = ((json["error"] as? JsonPrimitive)?.content ?: (json["message"] as? JsonPrimitive)?.content).orEmpty().trim()
        return raw.ifEmpty { "the email service answered $status" }
    }
    val sent = (json["sentCount"] as? JsonPrimitive)?.intOrNull ?: (json["results"] as? JsonArray)?.size ?: 0
    return if (sent > 0) null else "the email service did not confirm delivery"
}
