package us.projectplanner.android.ui.people

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.R
import us.projectplanner.android.data.AddUserContext
import us.projectplanner.android.data.AddUserContextState
import us.projectplanner.android.data.AddUserData
import us.projectplanner.android.data.AddUserResult
import us.projectplanner.android.data.FormerLink
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.LateRefusals
import us.projectplanner.android.data.NewGhost
import us.projectplanner.android.data.NewInvite
import us.projectplanner.android.data.NewLeave
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.UnlinkedRecords
import us.projectplanner.android.data.UnsentInvite
import us.projectplanner.android.data.UserAdder
import us.projectplanner.android.data.UserAdding
import us.projectplanner.android.rulebook.DuplicateNameWords
import us.projectplanner.android.rulebook.FormerPersonOffer
import us.projectplanner.android.rulebook.GhostWords
import us.projectplanner.android.rulebook.LeaveDaysCheck
import us.projectplanner.android.rulebook.LineManagerCandidate
import us.projectplanner.android.rulebook.LineManagerOptions
import us.projectplanner.android.rulebook.PermissionToggleRow
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SameNamePerson
import us.projectplanner.android.rulebook.StaffTradeType
import us.projectplanner.android.rulebook.TypedAmount
import us.projectplanner.android.rulebook.addUserDefaultLineManagers
import us.projectplanner.android.rulebook.addUserLeaveDaysCheck
import us.projectplanner.android.rulebook.addUserPermissionDefaults
import us.projectplanner.android.rulebook.annualLeaveAllowanceCopy
import us.projectplanner.android.rulebook.canChangeLineManager
import us.projectplanner.android.rulebook.duplicateNameWords
import us.projectplanner.android.rulebook.ghostAddFormRows
import us.projectplanner.android.rulebook.ghostCreateError
import us.projectplanner.android.rulebook.ghostWords
import us.projectplanner.android.rulebook.inviteDetailsError
import us.projectplanner.android.rulebook.inviteNeedsTrade
import us.projectplanner.android.rulebook.inviteDraftLineManagerSubject
import us.projectplanner.android.rulebook.leaveAllowanceDaysText
import us.projectplanner.android.rulebook.leaveYearEndMonth
import us.projectplanner.android.rulebook.lineManagerCandidates
import us.projectplanner.android.rulebook.lineManagerOptions
import us.projectplanner.android.rulebook.lineManagerRequiredError
import us.projectplanner.android.rulebook.lineManagerSelectionAfterLevelChange
import us.projectplanner.android.rulebook.lineManagerSummaryLabel
import us.projectplanner.android.rulebook.payRateRequiredError
import us.projectplanner.android.rulebook.payRateRequiredMessage
import us.projectplanner.android.rulebook.permissionToggleRows
import us.projectplanner.android.rulebook.rosterStatusLabel
import us.projectplanner.android.rulebook.sameNamePersonContactLabel
import us.projectplanner.android.rulebook.staffTradeComplete
import us.projectplanner.android.rulebook.staffTradeLabel
import us.projectplanner.android.rulebook.staffTradeTypes
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.typedMoney
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.components.swiftDecimals
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.feedback.FeedbackOutcomes
import us.projectplanner.android.ui.feedback.addUser
import us.projectplanner.android.ui.files.FilledFor
import us.projectplanner.android.ui.files.asFilled
import us.projectplanner.android.ui.files.readFilled
import java.util.UUID

/**
 * What the admin has typed into Add user (iOS `AddUserView`'s `@State`). [level] is "admin", "manager" or "operative";
 * [employmentType] "paye" or "self_employed"; rates and leave days are the text as typed.
 */
data class AddUserForm(
    val step: Int = 1,
    val level: String = AddUserData.MANAGER,
    val ghost: Boolean = false,
    val firstName: String = "",
    val surname: String = "",
    val email: String = "",
    val mobile: String = "",
    val employmentType: String = SELF_EMPLOYED,
    val toggles: Map<String, Boolean> = emptyMap(),
    /** The level [toggles] were last seeded for (`addUserPermissionDefaults`); null before the first seed. */
    val seededLevel: String? = null,
    val lineManagerIds: List<String> = emptyList(),
    val hasNoLineManager: Boolean = false,
    val operativeRate: String = "",
    val managerRate: String = "",
    /** Which rate is asked for, whoever is added ([DAY] or [HOURLY]). The hourly one has its own text, so changing back loses nothing. */
    val payBasis: String = DAY,
    val hourlyRate: String = "",
    val leaveEnabled: Boolean = true,
    val leaveDays: String = "",
    val leaveStart: Int = 1,
    val leaveEnd: Int = 12,
    val leaveCarries: Boolean = false,
    /** The organisation's defaults and the level's toggles were put in (iOS `onAppear`). */
    val seeded: Boolean = false,
    val vat: String = "",
    val utr: String = "",
    /** The trade chosen (a `STAFF_TRADE_TYPES` value); "" for none. */
    val tradePreset: String = "",
    /** "Other"'s own words. */
    val tradeCustom: String = "",
    val saving: Boolean = false,
    /** A refused or failed save's message, shown above the buttons. */
    val errorMessage: String? = null,
    /** `payRateRequiredError`, or `typedMoney`'s sentence, after a refused create, under the rate field. */
    val rateFieldError: String? = null,
    /** The duplicate-name warning's people (`usersWithSameName`). */
    val sameName: List<SameNamePerson>? = null,
    /** A deleted person had this email: whether their old records go to the new person is being asked. */
    val former: FormerPersonOffer? = null,
    /** Saved: the success page. */
    val created: AddUserResult.Created? = null,
    /** The success page is sending the set-up email again. */
    val resending: Boolean = false,
    /** The success page is linking the old records again. */
    val linking: Boolean = false,
    /** PAYE or self-employed was tapped, also the one the form starts on; and so by the day or by the hour. */
    val employmentChosen: Boolean = false,
    val payBasisChosen: Boolean = false,
    /** What was entered when Android closed the app and is not kept, as it is private ([AddUserController.filled]). */
    val lost: PrivateEntries = PrivateEntries(),
) {
    /** The private boxes that are filled in. */
    val entered: PrivateEntries
        get() = PrivateEntries(
            employmentType = employmentChosen || employmentType != SELF_EMPLOYED, payBasis = payBasisChosen || payBasis != DAY,
            rate = listOf(operativeRate, managerRate, hourlyRate).any { it.isNotBlank() }, vat = vat.isNotBlank(), utr = utr.isNotBlank(),
        )

    companion object {
        const val SELF_EMPLOYED = "self_employed"
        const val PAYE = "paye"
        const val DAY = "day"
        const val HOURLY = "hourly"
        const val STEPS = 4
    }
}

/** Which of the private boxes were filled in: never what was in them, which is not written to the phone. */
@Serializable
data class PrivateEntries(
    val employmentType: Boolean = false, val payBasis: Boolean = false, val rate: Boolean = false, val vat: Boolean = false, val utr: Boolean = false,
) {
    val any: Boolean get() = this != PrivateEntries()

    private fun with(o: PrivateEntries, of: (Boolean, Boolean) -> Boolean) =
        PrivateEntries(of(employmentType, o.employmentType), of(payBasis, o.payBasis), of(rate, o.rate), of(vat, o.vat), of(utr, o.utr))

    operator fun plus(more: PrivateEntries) = with(more) { a, b -> a || b }
    operator fun minus(less: PrivateEntries) = with(less) { a, b -> a && !b }

    /** Only the boxes this page has: [employment], [pay] (the basis and the rate) and [tax] (VAT and UTR). */
    fun shown(employment: Boolean, pay: Boolean, tax: Boolean) = with(PrivateEntries(employment, pay, pay, tax, tax)) { a, b -> a && b }
}

/** One permission chip on Review (`permissionToggleRows(…, 'summary')`). */
data class AccessChip(val label: String, val on: Boolean)

/** The page as the rulebook reads the form. */
data class AddUserUi(
    val form: AddUserForm,
    val context: AddUserContext,
    /** Add user opened for an operative only (iOS `managerAddingOperative`). */
    val operativeOnly: Boolean,
    /** `ghostAddFormRows`: the Ghost account toggle shows. */
    val ghostToggleShown: Boolean,
    /** The toggle is on and shown: the ghost form. */
    val ghostMode: Boolean,
    /** `ghostAddFormRows` fields that show ("accountType", "email", "mobileNumber", "permissions", "taxIds" …). */
    val visible: Set<String>,
    val ghostWords: GhostWords,
    val duplicateWords: DuplicateNameWords,
    /** The duplicate-name warning lines (`sameNamePersonContactLabel`). */
    val sameNameLines: List<String>,
    val permissionRows: List<PermissionToggleRow>,
    val summary: List<AccessChip>,
    val candidates: List<LineManagerCandidate>,
    val lineManagerOptions: LineManagerOptions,
    /** `lineManagerSummary` of the invite with its picks. */
    val lineManagerLabel: String,
    /** `canChangeLineManager(viewer, invite, { isCreate: true })`. */
    val mayChangeLineManager: Boolean,
    /** `lineManagerRequiredError` with nobody chosen: whether a line manager is required. */
    val lineManagerRequired: Boolean,
    /** The rulebook's line-manager message on the details step (iOS `lineManagerInlineMessage`). */
    val lineManagerMessage: String?,
    /** `STAFF_TRADE_TYPES`: the trade picker's list (1.128.0, P227). */
    val tradeTypes: List<StaffTradeType> = emptyList(),
    /** The trade picker shows: the ghost form, or an invite whose level needs a trade (`inviteNeedsTrade`; iOS `StaffTradeTypeFormSection`). */
    val tradeShown: Boolean = false,
    /** The chosen trade needs its own words (`staffTradeComplete(preset, "")` is false): the "Other" text field shows. */
    val tradeCustomShown: Boolean = false,
    /**
     * The Review step's Trade row, where the picker showed (`staffTradeLabel`; iOS `reviewRow("Trade")`), and, once a
     * trade is chosen, its chip in the header on every step (iOS `headerChips`); null: neither.
     */
    val tradeReview: String? = null,
    /** The Review step's days a year (`addUserLeaveDaysCheck`: a blank box is the organisation's figure, as iOS `parseAnnualLeaveDaysForInvite`). */
    val leaveDaysReview: String = "",
    /** Why the days a year typed are refused (`addUserLeaveDaysCheck`: below 0 or over 365), said under the box while typing; null: they are not, or the person has no allowance. */
    val leaveDaysError: String? = null,
    /** The adder may set this person's pay (`canChangePersonPay`); the rate field shows only then. */
    val maySetPay: Boolean,
    /** The rate field is required (`payRateRequiredError` with no rate, and the adder may set pay). */
    val rateRequired: Boolean,
    val rateRequiredMessage: String,
    /**
     * A ghost's rate as it stands cannot be read: `typedMoney`'s sentence (1.181.0, P778), said while typing, because a ghost's
     * Next is off without a rate and Create is never reached.
     */
    val rateUnclear: String? = null,
    /** `ANNUAL_LEAVE_ALLOWANCE_COPY`: the toggle's title, description and note. */
    val allowanceTitle: String,
    val allowanceDescription: String,
    val allowanceNote: String,
    val canProceed: Boolean,
    /** `OFFLINE_ONLINE_ONLY_MESSAGE`: creating a user is online only. */
    val onlineOnlyMessage: String,
    /** What the disabled Next says (iOS `nextDisabledTitle`); null when Next is enabled. */
    val disabledTitle: String?,
    val online: Boolean,
    /** Adding by email is on ([UserAdder.INVITES_ON]); while off the Ghost account toggle stays on. */
    val invitesOn: Boolean = true,
    /** The company added to, whose trades the "Other" box offers. */
    val organizationId: String = "",
    /** Entered when Android closed the app, not kept and not entered again yet: Details names them, and waits for the employment type. */
    val enterAgain: PrivateEntries = PrivateEntries(),
) {
    val step: Int get() = form.step

    /** What stands in red under the rate box. */
    val rateError: String? get() = form.rateFieldError ?: rateUnclear
    val review: Boolean get() = form.step == AddUserForm.STEPS
}

/** What the Add user page can do. */
interface AddUserActions {
    fun update(change: (AddUserForm) -> AddUserForm)
    fun selectLevel(level: String)
    fun setGhost(on: Boolean)
    fun setToggle(field: String, on: Boolean)
    fun setLineManagers(ids: List<String>, none: Boolean)
    fun setLeaveStart(month: Int)
    fun setLeaveEnd(month: Int)
    /** On from step [from], the one on the screen: a second quick tap on its Next goes no further. */
    fun next(from: Int)
    fun back()
    fun create(nameConfirmed: Boolean = false)
    fun dismissSameName()
    /** The success page's "Send the email again", after a set-up email that did not go. */
    fun sendEmailAgain() = Unit
    /** The answer about a deleted person who had this email: [link] their old records, or keep them separate; both save. */
    fun answerFormer(link: Boolean) = Unit
    /** Back to the form, nothing saved. */
    fun dismissFormer() = Unit
    /** The success page's button, after a link that did not finish. */
    fun linkAgain() = Unit
}

object NoAddUserActions : AddUserActions {
    override fun update(change: (AddUserForm) -> AddUserForm) = Unit
    override fun selectLevel(level: String) = Unit
    override fun setGhost(on: Boolean) = Unit
    override fun setToggle(field: String, on: Boolean) = Unit
    override fun setLineManagers(ids: List<String>, none: Boolean) = Unit
    override fun setLeaveStart(month: Int) = Unit
    override fun setLeaveEnd(month: Int) = Unit
    override fun next(from: Int) = Unit
    override fun back() = Unit
    override fun create(nameConfirmed: Boolean) = Unit
    override fun dismissSameName() = Unit
}

/**
 * The Add user wizard (parity A57), iOS `AddUserView`: four steps (Type, Details, Access, Review), the Ghost account
 * toggle, the line managers picker and the duplicate-name warning. Every row, lock, message and requirement is a
 * rulebook answer (`ghostAddFormRows`, `permissionToggleRows`, `addUserPermissionDefaults`, `lineManagerCandidates`,
 * `lineManagerOptions`, `lineManagerSummary`, `lineManagerRequiredError`, `lineManagerSelectionAfterLevelChange`,
 * `canChangeLineManager`, `ghostCreateError`, `payRateRequiredError`, `leaveYearEndMonth`, `usersWithSameName`,
 * `sameNamePersonContactLabel`; 1.128.0: `inviteDetailsError`, `STAFF_TRADE_TYPES`, `staffTradeComplete`,
 * `addUserLeaveDaysCheck`, `addUserDefaultLineManagers`); the writes are [UserAdder]'s.
 *
 * @param operativeOnly opened from Operatives (iOS `AddUserMode.managerAddingOperative`); also whenever the viewer is not an admin.
 * @param startAsGhost opened with the Ghost account toggle on (iOS Home "new operative").
 * @param kept what this form held when Android closed the app ([filled]).
 * @param invitesOn adding by email ([UserAdder.INVITES_ON], on since 1.128.0). While off the page is the ghost form only.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AddUserController(
    private val scope: CoroutineScope,
    private val session: Session,
    private val engine: RulebookEngine,
    private val adding: UserAdding,
    contexts: Flow<AddUserContextState>,
    private val operativeOnly: Boolean,
    startAsGhost: Boolean = false,
    private val invitesOn: Boolean = UserAdder.INVITES_ON,
    /** For how long the page listens and asks: the app's until it closes (`whileOpen`). Adding runs in [scope], whatever this says. */
    sharing: SharingStarted = SharingStarted.Eagerly,
    /** Whether the page is still open; once it has closed, what was not saved is [late]'s to tell ([LateRefusals]). */
    private val pageOpen: () -> Boolean = { true },
    private val late: (LateReason) -> Unit = {},
    /** The same for the set-up email of somebody who was added: who they are, why it did not go, and their invitation ([LateInvitations]). */
    private val lateEmail: (person: String, why: String, unsent: UnsentInvite) -> Unit = { _, _, _ -> },
    kept: String? = null,
) : AddUserActions {
    private val startGhost = startAsGhost || !invitesOn
    private val form = MutableStateFlow(
        AddUserForm(level = if (operativeOnly || startGhost) AddUserData.OPERATIVE else AddUserData.MANAGER, ghost = startGhost),
    )
    private var context: AddUserContext? = null

    /** What the form held when Android closed the app, until this one opens ([seed]); somebody else's, or another company's, is dropped. */
    private var before: Filled? = readFilled<Filled>(kept)?.takeIf { it.of == FilledFor.of(session) }

    /** The form as it opened: nothing is kept of one nobody has touched. Null for one brought back. */
    private var untouched: AddUserForm? = null

    /** The one ghost this form can make: the same at every press ([NewGhost.id]), also after Android closed the app between two ([seed]). */
    private var ghostId = UUID.randomUUID().toString()

    private data class Inputs(val context: AddUserContextState, val form: AddUserForm, val online: Boolean)

    val ui: StateFlow<PageState<AddUserUi>> = combine(contexts, form, adding.connection) { c, f, online -> Inputs(c, f, online) }
        .mapLatest<Inputs, PageState<AddUserUi>> { inputs -> page(inputs) }
        .stateIn(scope, sharing, PageState.Loading)

    private suspend fun page(inputs: Inputs): PageState<AddUserUi> = when (val c = inputs.context) {
        AddUserContextState.Loading -> PageState.Loading
        AddUserContextState.RulesUnavailable -> PageState.RulesUnavailable
        is AddUserContextState.Ready -> {
            context = c.context
            if (!inputs.form.seeded) {
                if (seed(c.context)) PageState.Loading else PageState.RulesUnavailable
            } else {
                val ui = derive(c.context, inputs.form, inputs.online)
                if (ui == null) PageState.RulesUnavailable else PageState.Ready(ui)
            }
        }
    }

    private fun operativeOnly(c: AddUserContext) = operativeOnly || !c.viewerIsAdmin

    /**
     * iOS `onAppear`: the organisation's leave year, the level's toggles and the starting line managers
     * (`addUserDefaultLineManagers`, 1.128.0 P231, 1.132.0: a manager or an admin adding an operative, a ghost included,
     * starts with themself).
     */
    private suspend fun seed(c: AddUserContext): Boolean {
        // Not of a type of account this person no longer adds: that form starts anew.
        val back = before?.takeIf { it.level == AddUserData.OPERATIVE || !operativeOnly(c) }
        val f = form.value.let { if (back == null) it else it.copy(level = back.level, ghost = back.ghost) }
        val level = if (operativeOnly(c)) AddUserData.OPERATIVE else f.level
        val toggles = engine.addUserPermissionDefaults(level) ?: return false
        val viewer = JsonObject(session.userDocument + ("id" to JsonPrimitive(session.uid)))
        val lineManagers = if (f.lineManagerIds.isEmpty()) engine.addUserDefaultLineManagers(viewer, level, f.ghost) ?: return false else f.lineManagerIds
        val opened = f.copy(
            level = level,
            toggles = toggles,
            seededLevel = level,
            lineManagerIds = lineManagers,
            leaveEnabled = true,
            leaveDays = daysField(c.leaveDefaults.daysPerYear),
            leaveStart = c.leaveDefaults.startMonth,
            leaveEnd = c.leaveDefaults.endMonth,
            leaveCarries = c.leaveDefaults.carriesOver,
            seeded = true,
        )
        before = null
        if (back != null) ghostId = back.ghostId
        untouched = opened.takeIf { back == null }
        form.value = back?.over(opened) ?: opened
        return true
    }

    /**
     * The form as the page keeps it for when Android closes the app behind another one. Never what is said about pay (the rates,
     * by the day or the hour, PAYE or self-employed) nor the VAT and UTR numbers, which would be written to the phone, as on
     * Edit user: only which of them were entered, for the page to ask for them again ([AddUserUi.enterAgain]).
     */
    @Serializable
    private data class Filled(
        val of: FilledFor, val ghostId: String, val step: Int, val level: String, val ghost: Boolean,
        val firstName: String, val surname: String, val email: String, val mobile: String, val tradePreset: String, val tradeCustom: String,
        val toggles: Map<String, Boolean>, val lineManagerIds: List<String>, val hasNoLineManager: Boolean,
        val leaveEnabled: Boolean, val leaveDays: String, val leaveStart: Int, val leaveEnd: Int, val leaveCarries: Boolean,
        val lost: PrivateEntries,
    ) {
        /** Back on the step it was on, and no further than Details, which asks for what was not kept. */
        fun over(opened: AddUserForm) = opened.copy(
            step = step.coerceIn(1, if (lost.any) DETAILS_STEP else AddUserForm.STEPS), lost = lost,
            firstName = firstName, surname = surname, email = email, mobile = mobile, tradePreset = tradePreset, tradeCustom = tradeCustom,
            toggles = opened.toggles + toggles, lineManagerIds = lineManagerIds, hasNoLineManager = hasNoLineManager,
            leaveEnabled = leaveEnabled, leaveDays = leaveDays, leaveStart = leaveStart, leaveEnd = leaveEnd, leaveCarries = leaveCarries,
        )
    }

    /** What the page keeps; null for a form nobody has touched, while it is being saved and once the person is added. */
    fun filled(): String? {
        val f = form.value
        if (!f.seeded) return before?.asFilled()
        if (f.saving || f.created != null || f == untouched) return null
        return Filled(
            FilledFor.of(session), ghostId, f.step, f.level, f.ghost, f.firstName, f.surname, f.email, f.mobile, f.tradePreset, f.tradeCustom,
            f.toggles, f.lineManagerIds, f.hasNoLineManager, f.leaveEnabled, f.leaveDays, f.leaveStart, f.leaveEnd, f.leaveCarries,
            lost = f.entered + f.lost,
        ).asFilled()
    }

    private suspend fun derive(c: AddUserContext, f: AddUserForm, online: Boolean): AddUserUi? {
        val rows = engine.ghostAddFormRows(f.ghost, c.canCreateGhost, c.ghostAccountsEnabled) ?: return null
        val toggleShown = rows.firstOrNull { it.field == GHOST_TOGGLE }?.visible ?: false
        val visible = rows.filter { it.visible }.map { it.field }.toSet()
        val ghostMode = f.ghost && toggleShown
        // Invites off and no ghost form (`ghostToggleVisible` false): nothing can be added here.
        val nothingToAdd = !invitesOn && !ghostMode
        val ghostWords = engine.ghostWords() ?: return null
        val duplicateWords = engine.duplicateNameWords() ?: return null
        val subject = subject(f) ?: return null
        val picked = withPicks(subject, f)
        val candidates = engine.lineManagerCandidates(subject, c.roster) ?: return null
        val options = engine.lineManagerOptions(subject) ?: return null
        val label = engine.lineManagerSummaryLabel(picked, c.roster) ?: return null
        val viewer = JsonObject(session.userDocument + ("id" to JsonPrimitive(session.uid)))
        val mayChange = engine.canChangeLineManager(viewer, subject, isCreate = true) ?: return null
        val unassigned = JsonObject(subject + ("hasNoLineManager" to JsonPrimitive(false)))
        val required = (engine.lineManagerRequiredError(unassigned, c.roster) ?: return null).value != null
        val draft = UserAdder.permissionDraft(f.level, f.employmentType, f.toggles)
        val permissionRows = (engine.permissionToggleRows(f.level, draft, ADD) ?: return null).filter { it.visible }
        val summary = (engine.permissionToggleRows(f.level, draft, SUMMARY) ?: return null).filter { it.visible }.map { AccessChip(it.label, it.value) }
        val operative = f.level == AddUserData.OPERATIVE || operativeOnly(c)
        val maySetPay = if (operative) c.canSetOperativePay else c.canSetOtherPay
        val rateRequired = maySetPay && (engine.payRateRequiredError(f.employmentType, f.payBasis, null) ?: return null).value != null
        val copy = engine.annualLeaveAllowanceCopy() ?: return null
        val enterAgain = (f.lost - f.entered).shown(employment = !ghostMode, pay = ghostMode || maySetPay, tax = c.canEnterTaxIds && "taxIds" in visible)
        // The trade picker (1.128.0, P227): the list, and whether the choice needs its own words ("Other").
        val tradeTypes = engine.staffTradeTypes() ?: return null
        // A ghost may name a trade (optional, iOS); an invite shows the picker when its level needs one, asked of
        // `inviteNeedsTrade` (1.147.0, P285).
        val tradeShown = ghostMode || (engine.inviteNeedsTrade(f.level) ?: return null)
        val tradeCustomShown = f.tradePreset.isNotBlank() && (engine.staffTradeComplete(f.tradePreset, "") ?: return null) == false

        // The details step's rule (iOS `footerBlockingMessage` / `canProceed`): a ghost's `ghostCreateError`; an invite's
        // `inviteDetailsError` (names, the email, a trade for a non-admin; 1.128.0 P230) and its line manager.
        // A ghost's rate is read at every key: a text that cannot be read is said as that, never as a missing rate (P778).
        val ghostRate = if (ghostMode) (typedRate(f, c, ghost = true) ?: return null) else TypedAmount.Nothing
        val rateUnclear = (ghostRate as? TypedAmount.Refused)?.message
        val leaveDays = leaveDays(f, c) ?: return null
        val leaveDaysError = (leaveDays as? LeaveDaysCheck.Refused)?.message
        val ghost = if (ghostMode) ghostOf(f, ghostRate, leaveOf(f, leaveDays)) else null
        val ghostError = if (ghost != null) {
            (engine.ghostCreateError(UserAdder.ghostDraft(ghost), c.roster) ?: return null).value.let { if (rateUnclear != null && it == ghostWords.rateRequired) rateUnclear else it }
        } else {
            null
        }
        val inviteLineManagerError = if (ghostMode) null else (engine.lineManagerRequiredError(picked, c.roster) ?: return null).value
        val detailsError = if (ghostMode || nothingToAdd || f.step != 2) null else {
            (engine.inviteDetailsError(f.firstName, f.surname, f.email, f.level, f.tradePreset, f.tradeCustom) ?: return null).value
        }
        val lineManagerMessage = when {
            f.errorMessage != null || f.step != 2 -> null
            ghostMode -> ghostError?.takeIf { it == ghostWords.lineManagerRequired || it == ghostWords.lineManagerInvalid }
            detailsError != null -> null
            else -> inviteLineManagerError
        }
        val canProceed = when {
            nothingToAdd -> false
            // A rate typed again without its basis would be taken as a day's.
            f.step == 2 && enterAgain.payBasis -> false
            f.step == 2 -> if (ghostMode) ghostError == null else detailsError == null && inviteLineManagerError == null && !enterAgain.employmentType
            f.step == ACCESS_STEP -> leaveDaysError == null
            else -> true
        }
        val sameNameLines = mutableListOf<String>()
        for (person in f.sameName.orEmpty()) {
            val contact = engine.sameNamePersonContactLabel(person.email, person.ghost) ?: return null
            val parts = mutableListOf(person.displayName)
            if (contact.isNotEmpty()) parts += contact
            // iOS adds the status for someone not active; the word is `rosterStatusLabel`'s for that person's row.
            if (person.segment != ACTIVE) {
                val row = c.roster.firstOrNull { (it["id"] as? JsonPrimitive)?.content == person.id } ?: return null
                parts += engine.rosterStatusLabel(row) ?: return null
            }
            sameNameLines += parts.joinToString(" · ")
        }
        val disabledTitle = when {
            nothingToAdd -> UserAdder.INVITES_OFF_MESSAGE
            canProceed || f.step == AddUserForm.STEPS -> null
            lineManagerMessage != null -> lineManagerMessage
            f.step == ACCESS_STEP && leaveDaysError != null -> leaveDaysError
            ghostMode && f.step == 2 && ghostError != null -> ghostError
            // Everything is filled in and something in it is not right (a misspelled email, no trade): the rulebook's own
            // sentence, as on the web. The iPhone says "Fill in the required fields" here too.
            detailsError != null && listOf(f.firstName, f.surname, f.email).none { it.isBlank() } -> detailsError
            else -> FILL_IN
        }
        return AddUserUi(
            form = f,
            context = c,
            operativeOnly = operativeOnly(c),
            ghostToggleShown = toggleShown,
            ghostMode = ghostMode,
            visible = visible,
            ghostWords = ghostWords,
            duplicateWords = duplicateWords,
            sameNameLines = sameNameLines,
            permissionRows = permissionRows,
            summary = summary,
            candidates = candidates,
            lineManagerOptions = options,
            lineManagerLabel = label,
            mayChangeLineManager = mayChange,
            tradeTypes = tradeTypes,
            tradeShown = tradeShown,
            tradeCustomShown = tradeCustomShown,
            tradeReview = if (tradeShown && (f.step == AddUserForm.STEPS || f.tradePreset.isNotBlank())) engine.staffTradeLabel(f.tradePreset.ifBlank { null }, f.tradeCustom.ifBlank { null }) ?: return null else null,
            leaveDaysReview = if (f.step == AddUserForm.STEPS && leaveDays is LeaveDaysCheck.Days) engine.leaveAllowanceDaysText(leaveDays.days) ?: return null else "",
            leaveDaysError = leaveDaysError,
            lineManagerRequired = required,
            lineManagerMessage = lineManagerMessage,
            maySetPay = maySetPay,
            rateRequired = rateRequired,
            rateRequiredMessage = engine.payRateRequiredMessage() ?: return null,
            rateUnclear = rateUnclear,
            allowanceTitle = copy.textOf("toggleTitle"),
            allowanceDescription = copy.textOf("toggleDescription"),
            allowanceNote = copy.textOf("toggleNote"),
            canProceed = canProceed,
            onlineOnlyMessage = engine.textConstant("OFFLINE_ONLINE_ONLY_MESSAGE") ?: return null,
            disabledTitle = disabledTitle,
            online = online,
            invitesOn = invitesOn,
            organizationId = session.organizationId,
            enterAgain = enterAgain,
        )
    }

    /** `inviteDraftLineManagerSubject` with the draft's toggles, employment and "No line manager" (iOS `inviteDraftUserForValidation`). */
    private suspend fun subject(f: AddUserForm): JsonObject? {
        val base = engine.inviteDraftLineManagerSubject(f.email, f.level) ?: return null
        val flags: Map<String, JsonPrimitive> = f.toggles.mapValues { JsonPrimitive(it.value) }
        val extra = mapOf(
            "permissions" to JsonObject(flags),
            "hasNoLineManager" to JsonPrimitive(f.hasNoLineManager),
            "employmentType" to JsonPrimitive(f.employmentType),
            "annualLeaveEnabled" to JsonPrimitive(f.leaveEnabled),
        )
        return JsonObject(base + flags + extra)
    }

    private fun withPicks(subject: JsonObject, f: AddUserForm): JsonObject {
        val ids = if (f.hasNoLineManager) emptyList() else f.lineManagerIds.sorted()
        val picks = mapOf(
            "assignedManagerUserIds" to JsonArray(ids.map { JsonPrimitive(it) }),
            "assignedManagerUserId" to JsonPrimitive(ids.firstOrNull().orEmpty()),
        )
        return JsonObject(subject + picks)
    }

    override fun update(change: (AddUserForm) -> AddUserForm) {
        form.update { old ->
            var new = change(old)
            // A name change clears a pending warning (iOS `duplicateNameConfirmed`); a rate or employment change the rate error.
            if (new.firstName != old.firstName || new.surname != old.surname) new = new.copy(sameName = null, errorMessage = null)
            if (new.operativeRate != old.operativeRate || new.managerRate != old.managerRate || new.hourlyRate != old.hourlyRate ||
                new.payBasis != old.payBasis || new.employmentType != old.employmentType
            ) {
                new = new.copy(rateFieldError = null)
            }
            new
        }
    }

    override fun selectLevel(level: String) {
        val c = context ?: return
        if (operativeOnly(c) || form.value.level == level) return
        scope.launch { changeLevel(c, level) }
    }

    private suspend fun changeLevel(c: AddUserContext, level: String) {
        val f = form.value
        val toggles = if (f.seededLevel == level) f.toggles else engine.addUserPermissionDefaults(level) ?: return
        val subject = subject(f.copy(level = level, toggles = toggles, seededLevel = level)) ?: return
        val picks = engine.lineManagerSelectionAfterLevelChange(f.lineManagerIds, f.hasNoLineManager, level, c.roster, subject) ?: return
        // The form as it is by now: a Next pressed or a name typed while the rulebook was asked stays.
        form.update { now ->
            val same = now.lineManagerIds == f.lineManagerIds && now.hasNoLineManager == f.hasNoLineManager
            now.copy(
                level = level,
                toggles = toggles,
                seededLevel = level,
                lineManagerIds = if (same) picks.first else now.lineManagerIds,
                hasNoLineManager = if (same) picks.second else now.hasNoLineManager,
                leaveEnabled = true,
                leaveDays = daysField(c.leaveDefaults.daysPerYear),
                leaveStart = c.leaveDefaults.startMonth,
                leaveEnd = c.leaveDefaults.endMonth,
                leaveCarries = c.leaveDefaults.carriesOver,
                errorMessage = null,
            )
        }
    }

    override fun setGhost(on: Boolean) {
        val c = context ?: return
        if (!on && !invitesOn) return
        scope.launch {
            form.update { it.copy(ghost = on, errorMessage = null, rateFieldError = null) }
            if (!on) return@launch
            // A ghost is always an operative, self-employed, with no email or phone (`ghostCreateWrites`).
            if (form.value.level != AddUserData.OPERATIVE) changeLevel(c, AddUserData.OPERATIVE)
            form.update {
                it.copy(
                    employmentType = AddUserForm.SELF_EMPLOYED, employmentChosen = false, email = "", mobile = "", vat = "", utr = "",
                    lost = it.lost.copy(employmentType = false, vat = false, utr = false),
                )
            }
        }
    }

    override fun setToggle(field: String, on: Boolean) {
        form.update { it.copy(toggles = it.toggles + (field to on)) }
    }

    override fun setLineManagers(ids: List<String>, none: Boolean) {
        form.update { it.copy(lineManagerIds = ids, hasNoLineManager = none && ids.isEmpty(), errorMessage = null) }
    }

    override fun setLeaveStart(month: Int) {
        scope.launch {
            val end = engine.leaveYearEndMonth(month) ?: return@launch
            form.update { it.copy(leaveStart = month, leaveEnd = end) }
        }
    }

    /** iOS `endSelection`: the start moves to the month whose `leaveYearEndMonth` is [month], so the year stays 12 months. */
    override fun setLeaveEnd(month: Int) {
        scope.launch {
            val start = (1..12).firstOrNull { engine.leaveYearEndMonth(it) == month } ?: return@launch
            form.update { it.copy(leaveStart = start, leaveEnd = month) }
        }
    }

    override fun next(from: Int) {
        form.update { if (it.step == from && from < AddUserForm.STEPS) it.copy(step = from + 1, errorMessage = null) else it }
    }

    override fun back() {
        val f = form.value
        if (f.step > 1 && !f.saving) form.value = f.copy(step = f.step - 1, errorMessage = null)
    }

    override fun dismissSameName() {
        form.update { it.copy(sameName = null) }
    }

    override fun answerFormer(link: Boolean) {
        val offer = form.value.former ?: return
        // The question comes after the name was checked, as web's.
        save(nameConfirmed = true, former = if (link) FormerLink.Link(offer) else FormerLink.KeepSeparate)
    }

    override fun dismissFormer() {
        form.update { it.copy(former = null) }
    }

    override fun linkAgain() {
        val f = form.value
        val unlinked = f.created?.notLinked ?: return
        if (f.linking) return
        form.value = f.copy(linking = true)
        scope.launch {
            val still = adding.linkOldRecords(session, unlinked)
            Feedback.saved(still == null)
            if (!pageIsThere()) tellNotLinked(still, nameOf(f))
            form.update { now -> now.copy(linking = false, created = now.created?.copy(notLinked = still)) }
        }
    }

    private fun pageIsThere() = scope.isActive && pageOpen()

    private fun nameOf(f: AddUserForm) = "${f.firstName} ${f.surname}".trim()

    private fun tellNotLinked(notLinked: UnlinkedRecords?, name: String) = notLinked?.let { tell(it.why, name) }

    private fun tell(why: String, name: String) = late(if (why == RULES) LateReason.NoRules(name) else LateReason.Words(why, name))

    /** What [result] left unsaved: the page says it itself while it is there. [f]: who was added, or was to be. */
    private fun tellIfLeft(result: AddUserResult, f: AddUserForm, ui: AddUserUi) {
        if (pageIsThere()) return
        val name = nameOf(f)
        when (result) {
            is AddUserResult.Created -> {
                result.notSaved?.let { late(LateReason.Own(R.string.add_user_late_not_saved, result.savedAs ?: name, it)) }
                tellNotLinked(result.notLinked, name)
                result.unsent?.let { lateEmail(name, result.emailProblem.orEmpty(), it) }
            }
            is AddUserResult.SameName, is AddUserResult.FormerPerson -> late(LateReason.Own(R.string.add_user_late_question, name))
            is AddUserResult.Refused -> tell(result.message, name)
            is AddUserResult.Failed -> tell(result.message, name)
            // The next form is another ghost: pressing again there would add them twice.
            is AddUserResult.Unconfirmed -> tell(UserAdder.GHOST_UNCONFIRMED_LEFT_MESSAGE, name)
            AddUserResult.Offline -> tell(ui.onlineOnlyMessage, name)
            AddUserResult.RulesUnavailable -> tell(RULES, name)
        }
    }

    override fun sendEmailAgain() {
        val f = form.value
        val unsent = f.created?.unsent ?: return
        if (f.resending) return
        form.value = f.copy(resending = true)
        scope.launch {
            val problem = withContext(NonCancellable) { adding.resendSetupEmail(unsent) }
            if (problem != null && !pageIsThere()) lateEmail(nameOf(f), problem, unsent)
            form.update { now ->
                val created = now.created ?: return@update now.copy(resending = false)
                now.copy(resending = false, created = created.copy(emailProblem = problem, unsent = unsent.takeIf { problem != null }))
            }
        }
    }

    override fun create(nameConfirmed: Boolean) = save(nameConfirmed, former = null)

    private fun save(nameConfirmed: Boolean, former: FormerLink?) {
        val c = context ?: return
        val f = form.value
        // [AddUserForm.created]: the person is made; a tap before the page has changed would make them again.
        if (f.saving || f.created != null) return
        val ui = (ui.value as? PageState.Ready)?.value ?: return
        form.value = f.copy(saving = true, errorMessage = null, rateFieldError = null, sameName = null, former = null)
        scope.launch {
            val result = try {
                val rate = typedRate(f, c, ui.ghostMode)
                val leaveDays = leaveDays(f, c)
                when {
                    rate == null || leaveDays == null -> AddUserResult.RulesUnavailable
                    rate is TypedAmount.Refused -> AddUserResult.Refused(rate.message, rateField = true)
                    leaveDays is LeaveDaysCheck.Refused -> AddUserResult.Refused(leaveDays.message)
                    ui.ghostMode -> adding.createGhost(session, c, ghostOf(f, rate, leaveOf(f, leaveDays)), nameConfirmed)
                    else -> adding.invite(session, c, inviteOf(f, c, ui.tradeShown, rate, leaveOf(f, leaveDays)), nameConfirmed, former)
                }
            } catch (e: CancellationException) {
                // The company was left before anything was sent: from there on [UserAdding] goes on to its end.
                late(LateReason.Own(R.string.hs_change_not_saved, nameOf(f)))
                throw e
            }
            Feedback.saved(FeedbackOutcomes.addUser(result))
            tellIfLeft(result, f, ui)
            val shown = form.updateAndGet { answered(it, result, ui) }
            // A ghost whose answer is still to come: told when it comes. A form changed meanwhile keeps what it says, and the
            // next press gets that answer.
            val late = (result as? AddUserResult.Unconfirmed)?.later?.invoke() ?: return@launch
            if (form.compareAndSet(shown, answered(shown, late, ui))) {
                Feedback.saved(FeedbackOutcomes.addUser(late))
                tellIfLeft(late, f, ui)
            }
        }
    }

    /** The form once a press of it came to [result]. */
    private fun answered(now: AddUserForm, result: AddUserResult, ui: AddUserUi): AddUserForm {
        val done = now.copy(saving = false)
        return when (result) {
            is AddUserResult.Created -> done.copy(created = result)
            is AddUserResult.SameName -> done.copy(sameName = result.people)
            is AddUserResult.FormerPerson -> done.copy(former = result.offer)
            is AddUserResult.Refused -> done.copy(errorMessage = result.message, rateFieldError = if (result.rateField) result.message else null)
            is AddUserResult.Failed -> done.copy(errorMessage = result.message)
            is AddUserResult.Unconfirmed -> done.copy(errorMessage = result.message)
            AddUserResult.Offline -> done.copy(errorMessage = ui.onlineOnlyMessage)
            AddUserResult.RulesUnavailable -> done.copy(errorMessage = RULES)
        }
    }

    /** The rate box that shows, read by the rulebook (`typedMoney`); nothing typed where the adder may not set pay and sees no box. */
    private suspend fun typedRate(f: AddUserForm, c: AddUserContext, ghost: Boolean): TypedAmount? {
        val operative = f.level == AddUserData.OPERATIVE || operativeOnly(c)
        if (!ghost && !(if (operative) c.canSetOperativePay else c.canSetOtherPay)) return TypedAmount.Nothing
        return engine.typedMoney(
            when {
                f.payBasis == AddUserForm.HOURLY -> f.hourlyRate
                ghost || operative -> f.operativeRate
                else -> f.managerRate
            },
        )
    }

    /**
     * [tradeShown]: the picker showed (`inviteNeedsTrade`); a trade picked for a level that needs none is not sent. [rate]: read
     * by [typedRate]; [create] stops before this for a refused one, or refused days.
     */
    private fun inviteOf(f: AddUserForm, c: AddUserContext, tradeShown: Boolean, rate: TypedAmount, leave: NewLeave): NewInvite {
        return NewInvite(
            firstName = f.firstName.trim(),
            surname = f.surname.trim(),
            email = f.email,
            mobileNumber = f.mobile.trim(),
            level = f.level,
            employmentType = f.employmentType,
            toggles = f.toggles,
            lineManagerIds = if (f.hasNoLineManager) emptyList() else f.lineManagerIds.sorted(),
            hasNoLineManager = f.hasNoLineManager,
            payBasis = f.payBasis,
            rate = (rate as? TypedAmount.Amount)?.value,
            leave = leave,
            vatNumber = if (c.canEnterTaxIds) f.vat else "",
            utrNumber = if (c.canEnterTaxIds) f.utr else "",
            tradeTypePreset = if (tradeShown) f.tradePreset else "",
            tradeTypeCustom = if (tradeShown) f.tradeCustom else "",
        )
    }

    private fun ghostOf(f: AddUserForm, rate: TypedAmount, leave: NewLeave): NewGhost = NewGhost(
        id = ghostId,
        firstName = f.firstName.trim(),
        surname = f.surname.trim(),
        payBasis = f.payBasis,
        rate = (rate as? TypedAmount.Amount)?.value,
        lineManagerIds = f.lineManagerIds,
        leave = leave,
        tradeTypePreset = f.tradePreset,
        tradeTypeCustom = f.tradeCustom,
    )

    /**
     * `addUserLeaveDaysCheck(typed, orgDefaults)` (1.188.0, point 136: blank or words are the organisation's days, 0 is
     * allowed, below 0 and over 365 are refused), for an invite and a ghost alike (iOS `parseAnnualLeaveDaysForInvite`).
     * With the allowance off its box is not on the page, so what was typed there does not count.
     */
    private suspend fun leaveDays(f: AddUserForm, c: AddUserContext): LeaveDaysCheck? =
        engine.addUserLeaveDaysCheck(if (f.leaveEnabled) f.leaveDays else "", c.leaveDefaults.daysPerYear)

    /** The leave fields as typed, with the days of [leaveDays]' answer; none while they are refused, which no save goes on with. */
    private fun leaveOf(f: AddUserForm, days: LeaveDaysCheck): NewLeave = NewLeave(
        enabled = f.leaveEnabled,
        daysPerYear = (days as? LeaveDaysCheck.Days)?.days,
        startMonth = f.leaveStart,
        endMonth = f.leaveEnd,
        carriesOver = f.leaveCarries,
    )

    companion object {
        const val GHOST_TOGGLE = "ghostToggle"
        const val ADD = "add"
        const val SUMMARY = "summary"
        const val DAY = "day"

        /** The names, employment, pay and line managers. */
        private const val DETAILS_STEP = 2

        /** Permissions and leave: where the days a year are typed. */
        private const val ACCESS_STEP = 3

        // iOS wording.
        const val FILL_IN = "Fill in the required fields to continue"
        const val RULES = "Couldn't load the rules — try again"
        /** `rosterSegment`'s word for an active person. */
        const val ACTIVE = "active"

        /** The days a year as the field starts (iOS `resetAnnualLeaveInviteDefaults`): a whole number without a decimal point, else one. */
        fun daysField(value: Double): String = if (value % 1.0 == 0.0) value.toLong().toString() else swiftDecimals(value, 1)

        private fun JsonObject.textOf(key: String): String = (this[key] as? JsonPrimitive)?.content.orEmpty()
    }
}
