package us.projectplanner.android.ui.people

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import us.projectplanner.android.R
import us.projectplanner.android.data.EditPay
import us.projectplanner.android.data.EditPayChange
import us.projectplanner.android.data.EditUserState
import us.projectplanner.android.data.InvitationFill
import us.projectplanner.android.data.InvitationFilling
import us.projectplanner.android.data.LeaveEntitlement
import us.projectplanner.android.data.LeaveEntitlementChange
import us.projectplanner.android.data.LateReason
import us.projectplanner.android.data.LineManagerPick
import us.projectplanner.android.data.NameEdit
import us.projectplanner.android.data.OwnEmailAsking
import us.projectplanner.android.data.OwnEmailRequest
import us.projectplanner.android.data.PreviousRate
import us.projectplanner.android.data.ProfilePay
import us.projectplanner.android.data.SensitiveFields
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.TradePick
import us.projectplanner.android.data.UserEdit
import us.projectplanner.android.data.UserDeleteResult
import us.projectplanner.android.data.UserDeleter
import us.projectplanner.android.data.UserDeleting
import us.projectplanner.android.data.UserEditSave
import us.projectplanner.android.data.UserEditing
import us.projectplanner.android.data.UserEditor
import us.projectplanner.android.data.payRateRequired
import us.projectplanner.android.data.startedAgain
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.DeleteUserQuestion
import us.projectplanner.android.rulebook.LeaveYearMonths
import us.projectplanner.android.rulebook.LinkedRowActor
import us.projectplanner.android.rulebook.PermissionToggleRow
import us.projectplanner.android.rulebook.ProfileSaveStep
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.TypedAmount
import us.projectplanner.android.rulebook.accountTypePermissions
import us.projectplanner.android.rulebook.addCalendarDayKeys
import us.projectplanner.android.rulebook.canSelfBookAnnualLeave
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.englishDayKeyText
import us.projectplanner.android.rulebook.leaveYearFrom
import us.projectplanner.android.rulebook.leaveYearTo
import us.projectplanner.android.rulebook.lineManagerRequiredError
import us.projectplanner.android.rulebook.memberLineManagerWriteFields
import us.projectplanner.android.rulebook.lineManagerSummaryLabel
import us.projectplanner.android.rulebook.permissionToggleRows
import us.projectplanner.android.rulebook.personSignatureName
import us.projectplanner.android.rulebook.profileSaveStepFailedText
import us.projectplanner.android.rulebook.staffTradeComplete
import us.projectplanner.android.rulebook.staffTradeLabel
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.typedMoney
import us.projectplanner.android.rulebook.validateLeaveYearMonths
import us.projectplanner.android.ui.components.PageState
import us.projectplanner.android.ui.components.swiftDecimals
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.feedback.FeedbackOutcomes
import us.projectplanner.android.ui.feedback.person
import us.projectplanner.android.ui.feedback.personDelete
import us.projectplanner.android.ui.files.asFilled
import us.projectplanner.android.ui.files.readFilled
import us.projectplanner.android.ui.profile.SensitiveDraft
import us.projectplanner.android.ui.session.SendTurn
import java.time.Instant

/*
 * Edit user (parity A56, A60; iOS `EditUserView` in ManageUsersView.swift, `LineManagersMultiSelectSheet`, the Change
 * user type sheet). Plain state over [EditUserState] so it is tested on the JVM with canned rulebook answers. Every rule
 * is the rulebook's: the rows, the line manager summary and requirement, the type sheet's rows; this file only keeps
 * what was typed and tapped.
 */

/** What the screen holds that is not saved yet. A null field was not touched. */
data class EditUserDraft(
    val lineManagers: LineManagerPick? = null,
    /** Toggles the person tapped (field → on); compared with the stored rows. */
    val toggles: Map<String, Boolean> = emptyMap(),
    val annualLeave: Boolean? = null,
    val active: Boolean? = null,
    val vat: SensitiveDraft = SensitiveDraft(),
    val utr: SensitiveDraft = SensitiveDraft(),
    /** The trade as picked and typed (1.146.0, P303). */
    val trade: TradePick? = null,
    /** The leave figures and start date as typed and picked (parity A64), whether or not they differ from the stored ones. */
    val leave: LeaveEntitlementChange = LeaveEntitlementChange(),
    /** The employment type picked, the rate as typed and the name as typed (each null until touched). */
    val employmentType: String? = null,
    val rateText: String? = null,
    val firstName: String? = null,
    val surname: String? = null,
    /** The mobile number and the email as typed (null until touched). */
    val mobile: String? = null,
    val email: String? = null,
    /** "PAYE day rate" has been said on this page. */
    val payeRateTold: Boolean = false,
    /**
     * The last save left the person's own roster row behind (RULEBOOK §11): what the page says about it, and the next
     * Save copies the row again. Null once a save settles it.
     */
    val rowLeft: String? = null,
    /** That save turned them on or off: the row is copied again with their status here ([UserEdit.retryActive]). */
    val rowActive: Boolean = false,
    /** That save changed their email: the one the row may still be on ([UserEdit.retryEmail]). */
    val rowEmail: String? = null,
    /** That save changed their mobile number: the one the row may still have ([UserEdit.retryMobile]). */
    val rowMobile: String? = null,
    /** What each box changed here had when it was first changed ([changedTo]); null while none is, and after a save that wrote or may have. */
    val opened: EditUserDraft? = null,
)

/**
 * This draft changed to [next], less each box that is back at what it had when it was first changed: that is no change, and the box
 * follows what is stored again, so what a colleague saved meanwhile stays (web `EditUserProfile` compares with the form as it was
 * opened). [shown]: what the boxes have that nobody has changed here. The VAT and UTR numbers are typed over an empty box, so there
 * is nothing to go back to.
 */
internal fun EditUserDraft.changedTo(next: EditUserDraft, shown: EditUserDraft): EditUserDraft {
    val before = this
    /** The box as changed and what it had before, or neither. */
    fun <T : Any> box(same: (T, T) -> Boolean = { a, b -> a == b }, of: (EditUserDraft) -> T?): Pair<T?, T?> {
        val value = of(next) ?: return null to null
        val had = before.opened?.takeIf { of(before) != null }?.let(of) ?: of(shown)
        return if (had != null && same(value, had)) null to null else value to had
    }
    val lineManagers = box({ a, b -> a.none == b.none && a.ids.toSet() == b.ids.toSet() }) { it.lineManagers }
    val toggles = next.toggles.keys.associateWith { field -> box { it.toggles[field] } }
    val annualLeave = box { it.annualLeave }
    val active = box { it.active }
    val trade = box { it.trade }
    val days = box { it.leave.daysText }
    val start = box { it.leave.startMonth }
    val end = box { it.leave.endMonth }
    val carriesOver = box { it.leave.carriesOver }
    val startDay = box { it.leave.startDay }
    val type = box { it.employmentType }
    val rate = box { it.rateText }
    val firstName = box { it.firstName }
    val surname = box { it.surname }
    val mobile = box { it.mobile }
    val email = box { it.email }
    fun <T> Map<String, T?>.known() = mapNotNull { (field, on) -> on?.let { field to it } }.toMap()
    val had = EditUserDraft(
        lineManagers.second, toggles.mapValues { it.value.second }.known(), annualLeave.second, active.second, trade = trade.second,
        leave = LeaveEntitlementChange(days.second, start.second, end.second, carriesOver.second, startDay.second),
        employmentType = type.second, rateText = rate.second, firstName = firstName.second, surname = surname.second, mobile = mobile.second, email = email.second,
    )
    return next.copy(
        lineManagers = lineManagers.first, toggles = toggles.mapValues { it.value.first }.known(), annualLeave = annualLeave.first, active = active.first, trade = trade.first,
        leave = LeaveEntitlementChange(days.first, start.first, end.first, carriesOver.first, startDay.first),
        employmentType = type.first, rateText = rate.first, firstName = firstName.first, surname = surname.first, mobile = mobile.first, email = email.first,
        opened = had.takeIf { it != EditUserDraft() },
    )
}

/** Without the texts that are only written another way than what their box had before: spaces around it, "25.0" for "25". */
private fun EditUserDraft.meant(): EditUserDraft {
    val had = opened ?: return this
    fun String?.unless(before: String?) = takeUnless { it != null && before != null && it.trim() == before.trim() }
    return copy(
        firstName = firstName.unless(had.firstName), surname = surname.unless(had.surname), mobile = mobile.unless(had.mobile), email = email.unless(had.email),
        leave = leave.copy(daysText = leave.daysText?.takeUnless { days -> had.leave.daysText?.let { sameFigure(days, it) } == true }),
    )
}

/** What Edit user asks before a change is saved (iOS `EditUserDialogModifier`): nearly always about their pay. */
sealed interface PayQuestion {
    /** "Change Employment Type?" to [type]. */
    data class ConfirmEmployment(val type: String) : PayQuestion

    /** "When should … start?": Today, Tomorrow or a day picked. */
    data class EmploymentStart(val type: String, val days: StartDays) : PayQuestion

    /**
     * "Turn off Annual Leave Management?": the person's new leave becomes a request from this save on (iOS
     * `ManageUsersLeaveCopy.selfBookOffMessage`); Continue saves ([EditUserActions.confirmSelfBookOff]).
     */
    data object SelfBookOff : PayQuestion

    /** "Day rate change": Today or Tomorrow. [employmentDay]: the day just chosen for a new employment type, saved with it. */
    data class RateStart(val days: StartDays, val employmentDay: String? = null) : PayQuestion

    /** "PAYE day rate": a rate was typed for someone who is PAYE. */
    data object PayeRate : PayQuestion

    /** Nothing left to save: the same pay was stored by somebody else while the question was open. */
    data object AlreadySaved : PayQuestion

    /** Entered when Android closed the app and not kept with the page, as they are private ([EditUserController.filled]): to be entered again. */
    data class NotKept(val vat: Boolean, val utr: Boolean, val employmentType: Boolean, val rate: Boolean) : PayQuestion

    /** "Check your email": where the link went that confirms their own new sign-in email. [closes]: the rest is saved, so OK closes the page. */
    data class EmailSent(val message: String, val closes: Boolean) : PayQuestion
}

/** The organisation's today and the day after (`YYYY-MM-DD`), the two days a pay change is offered from. */
data class StartDays(val today: String, val tomorrow: String)

/** The pay rows as shown (iOS `ManageUserDayRateEditRow`, "Employment type", "Employment date", "Previous day rates"). */
data class EditPayUi(
    /** "paye" or "self_employed", the draft's until saved; blank while nobody has chosen one ([typeNotSet]). */
    val employmentType: String,
    val employmentDate: String,
    val hourly: Boolean,
    val rateText: String,
    val currencySymbol: String,
    val canChange: Boolean,
    val saveNote: String,
    /** Red under the rate: `payRateRequiredError` from the last Save. */
    val rateError: String?,
    val previousRates: List<PreviousRate>,
    /** "Not set": what the type says, and the picker offers, while none is stored in this company ([EditPay.typeNotSet]). */
    val typeNotSet: String? = null,
)

/** The Change user type sheet (iOS `changeUserTypeSheet`). [rows] null: no rulebook answer. */
data class TypeSheet(
    val storedKind: String,
    val kind: String,
    val rows: List<PermissionToggleRow>?,
    val toggles: Map<String, Boolean> = emptyMap(),
    /** "Make this user an administrator?" is showing. */
    val confirmPromote: Boolean = false,
    val busy: Boolean = false,
    val message: String? = null,
    /** Another type was tapped and its rows are not here yet: Apply waits, or it would save the type before it. */
    val asking: Boolean = false,
) {
    /** iOS `changeUserTypeIsNoOp`: the same type with every toggle as stored. */
    val isNoOp: Boolean
        get() = kind == storedKind && rows.orEmpty().all { (toggles[it.field] ?: it.value) == it.value }

    /** iOS `isPromotingToAdministrator`. */
    val promotes: Boolean get() = kind == ADMIN && storedKind != ADMIN

    val canApply: Boolean get() = !busy && !asking && !isNoOp && rows != null

    fun value(row: PermissionToggleRow): Boolean = toggles[row.field] ?: row.value

    companion object {
        const val ADMIN = "admin"
        const val MANAGER = "manager"
        const val OPERATIVE = "operative"
        val KINDS = listOf(OPERATIVE, MANAGER, ADMIN)
    }
}

/** Draft-dependent rulebook answers: the engine in the app ([EngineEditUserRules]), canned answers in tests. */
interface EditUserRules {
    /** `lineManagerSummary(person, roster).label` for the person as the draft leaves them. */
    suspend fun lineManagerLabel(person: JsonObject, roster: List<JsonObject>): String?

    /** `lineManagerRequiredError(person, roster)`. */
    suspend fun lineManagerRequired(person: JsonObject, roster: List<JsonObject>): Answered<String>?

    /**
     * The Change user type rows for [kind]: `permissionToggleRows({ level: kind, user, mode: 'edit' })`, visible and
     * editable, over the stored person with `accountTypePermissions(kind, stored)` (the saved toggles kept, only the
     * level flags changed; iOS `applyDraftsForChangeUserTypeSelection`).
     */
    suspend fun typeRows(kind: String, stored: JsonObject, isSelf: Boolean): List<PermissionToggleRow>?

    /** `memberLineManagerWriteFields({ assignedManagerUserIds, hasNoLineManager, writerUserId })`: the fields a pick saves. */
    suspend fun lineManagerFields(ids: List<String>, none: Boolean, writerUserId: String): JsonObject?

    /** `staffTradeLabel(preset, custom)`: the trade row's value ("—" for none). */
    suspend fun tradeLabel(preset: String, custom: String): String?

    /** The trade needs its own words: `staffTradeComplete(preset, "")` is false for a chosen trade ("Other"), as Add user asks. */
    suspend fun tradeNeedsWords(preset: String): Boolean?

    /**
     * [person] was saved, their own roster row was not (RULEBOOK §11): `profileSaveStepFailedText` for "operativesRecord",
     * named by `personSignatureName` as web does; [reason] is the server's own words.
     */
    suspend fun rowNotUpdated(person: JsonObject, reason: String?): String?

    /** The 12-month leave year from [startMonth] (`leaveYearEndMonth`), and to [endMonth] (`leaveYearStartMonth`). */
    suspend fun leaveYearFrom(startMonth: Int): LeaveYearMonths? = null
    suspend fun leaveYearTo(endMonth: Int): LeaveYearMonths? = null

    /** `validateLeaveYearMonths(start, end)`: the sentence under the months, `Answered(null)` when they are a year. */
    suspend fun leaveYearError(startMonth: Int, endMonth: Int): Answered<String>? = null

    /** `englishDayKeyText(dayKey, "dayShortMonthYear")`: "17 Nov 2026". */
    suspend fun dayText(dayKey: String): String? = null

    /** The organisation's today (`dayKeyInOrganizationZone`), never the phone's. */
    suspend fun todayKey(timeZone: String): String? = null

    /** The organisation's today and tomorrow (`dayKeyInOrganizationZone`, `addCalendarDayKeys`). */
    suspend fun startDays(timeZone: String): StartDays? = null

    /**
     * The rate box as typed (`typedMoney`, 1.181.0, P778), over the [stored] rate it opened with (`moneyFieldValue`). Null
     * without an answer.
     */
    suspend fun typedRate(typed: String, stored: Double?): TypedAmount? = null

    /** `payRateRequiredError` for the person as [change] would leave them ([payRateRequired]). */
    suspend fun rateRequired(pay: EditPay?, change: EditPayChange?): Answered<String>? = Answered(null)

    /**
     * The save ends the person booking their own leave as approved: `canSelfBookAnnualLeave` says so of them as stored
     * ([before]) and no longer as the draft leaves them ([after]). iOS `willDisableAnnualLeaveSelfBookOnSave`. Null
     * without an answer.
     */
    suspend fun stopsSelfBooking(before: JsonObject, after: JsonObject, roster: List<JsonObject>): Boolean? = false

    /** The words asked before the person of [loaded] is deleted by the signed-in one ([UserDeleter.question]); null without an answer. */
    suspend fun deleteQuestion(session: Session, loaded: EditUserState.Ready): DeleteUserQuestion? = null
}

class EngineEditUserRules(private val engine: RulebookEngine, private val nowMs: () -> Long = System::currentTimeMillis) : EditUserRules {
    override suspend fun lineManagerLabel(person: JsonObject, roster: List<JsonObject>): String? = engine.lineManagerSummaryLabel(person, roster)

    override suspend fun stopsSelfBooking(before: JsonObject, after: JsonObject, roster: List<JsonObject>): Boolean? {
        if (!(engine.canSelfBookAnnualLeave(before, roster) ?: return null)) return false
        return engine.canSelfBookAnnualLeave(after, roster)?.not()
    }

    override suspend fun deleteQuestion(session: Session, loaded: EditUserState.Ready): DeleteUserQuestion? = UserDeleter.question(engine, session, loaded)

    override suspend fun lineManagerRequired(person: JsonObject, roster: List<JsonObject>): Answered<String>? = engine.lineManagerRequiredError(person, roster)

    override suspend fun typeRows(kind: String, stored: JsonObject, isSelf: Boolean): List<PermissionToggleRow>? {
        val kept = engine.accountTypePermissions(kind, stored) ?: return null
        val toggles = kept.mapNotNull { (key, value) -> (value as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull?.let { key to it } }.toMap()
        val user = UserEditor.withToggles(stored, toggles)
        return engine.permissionToggleRows(kind, user, "edit", isSelf)?.filter { it.visible && it.editable }
    }

    override suspend fun lineManagerFields(ids: List<String>, none: Boolean, writerUserId: String): JsonObject? =
        engine.memberLineManagerWriteFields(ids, none, writerUserId)

    override suspend fun tradeLabel(preset: String, custom: String): String? = engine.staffTradeLabel(preset.ifEmpty { null }, custom.ifEmpty { null })

    override suspend fun tradeNeedsWords(preset: String): Boolean? =
        if (preset.isBlank()) false else engine.staffTradeComplete(preset, "")?.not()

    override suspend fun rowNotUpdated(person: JsonObject, reason: String?): String? =
        engine.profileSaveStepFailedText(ProfileSaveStep.OPERATIVES_RECORD, LinkedRowActor.STAFF, engine.personSignatureName(person) ?: return null, reason)

    override suspend fun leaveYearFrom(startMonth: Int): LeaveYearMonths? = engine.leaveYearFrom(startMonth)
    override suspend fun leaveYearTo(endMonth: Int): LeaveYearMonths? = engine.leaveYearTo(endMonth)
    override suspend fun leaveYearError(startMonth: Int, endMonth: Int): Answered<String>? = engine.validateLeaveYearMonths(startMonth, endMonth)
    override suspend fun dayText(dayKey: String): String? = engine.englishDayKeyText(dayKey, "dayShortMonthYear")
    override suspend fun todayKey(timeZone: String): String? = engine.dayKeyInOrganizationZone(Instant.ofEpochMilli(nowMs()).toString(), timeZone)
    override suspend fun startDays(timeZone: String): StartDays? {
        val today = todayKey(timeZone) ?: return null
        return StartDays(today, engine.addCalendarDayKeys(today, 1) ?: return null)
    }
    override suspend fun typedRate(typed: String, stored: Double?): TypedAmount? = engine.typedMoney(typed, stored)

    override suspend fun rateRequired(pay: EditPay?, change: EditPayChange?): Answered<String>? = payRateRequired(engine, pay, change)
}

/** One Edit user page as shown. */
data class EditUserUi(
    val loaded: EditUserState.Ready,
    val draft: EditUserDraft,
    /** iOS `editNavigationTitle`: "Edit operative" for an operative, else "Edit user". */
    val operative: Boolean,
    /** The rows with the draft's toggles. */
    val rows: List<PermissionToggleRow>,
    /** The line manager summary for the draft; null: no rulebook answer. */
    val lineManagerLabel: String?,
    val selectedLineManagers: List<String>,
    val noLineManager: Boolean,
    val allowanceOn: Boolean,
    val active: Boolean,
    val hasChanges: Boolean,
    val online: Boolean,
    val saving: Boolean,
    /** Red above Save: a refused save's message, else `lineManagerRequiredError` for the draft. */
    val blockingMessage: String?,
    /** `lineManagerRequiredError` for the draft, or null: said inside the page too (iOS `lineManagerValidationMessage`). */
    val lineManagerMessage: String? = null,
    /** The person was saved, their own roster row not ([EditUserDraft.rowLeft]): shown, and Save stays on to retry. */
    val rowNotice: String? = null,
    /**
     * Whether [blockingMessage] turns Save off: always for `lineManagerRequiredError`, and for a missing rate
     * (`payRateRequiredError`) until something is changed, unless a roster row copy is left to retry ([rowNotice]). Any
     * other refused or failed save can be sent again as it is (iOS turns its Save off for no message).
     */
    val saveBlocked: Boolean = blockingMessage != null,
    /** A grey line under Account actions ("User reactivated." / the type change's note). */
    val note: String?,
    val typeSheet: TypeSheet?,
    val confirmDeactivate: Boolean,
    /** The organisation's zone, for "Last active" (never the phone's). */
    val zone: String,
    /** The question before the delete is open, in the rulebook's words ([deleteQuestion]); null words: it gave none, and there is no Delete. */
    val confirmDelete: Boolean = false,
    val deleteQuestion: DeleteUserQuestion? = null,
    /** The trade as the draft leaves it (the stored one until changed). */
    val trade: TradePick = TradePick("", ""),
    /** `staffTradeLabel` of [trade]: the trade row's value. */
    val tradeLabel: String = "",
    /** "Enter trade name" shows: the picked trade needs its own words. */
    val tradeCustomShown: Boolean = false,
    /** A delete is being sent (the button and the dialog's Delete are greyed out). */
    val deleting: Boolean = false,
    /** The leave entitlement editor (parity A64): while the allowance is on, for whoever may change it; else null. */
    val entitlement: LeaveEntitlementUi? = null,
    /** The pay rows, where the viewer may see the person's pay; null hides them (or the pay is still loading). */
    val pay: EditPayUi? = null,
    /** The name as typed, where `canWriteMemberName` lets the viewer change it; null shows it to read only. */
    val name: NameEdit? = null,
    /** The mobile number as typed, where the viewer may change it; null shows it to read only (or not at all, on a ghost). */
    val mobile: String? = null,
    /** The email as typed, where the viewer may change it ([EditUserState.Ready.canChangeEmail], or their own); null as [mobile]. */
    val email: String? = null,
    /** The question before a pay change is saved. */
    val question: PayQuestion? = null,
    /** The details typed when they were invited are filled in and not saved ([InvitationFill.message], 1.195.0). */
    val invitationNotice: String? = null,
    /** [saving] is not this page's Save, but what an earlier page of this person sent, or a change of user type: the foot says so. */
    val waitsForEarlier: Boolean = false,
) {
    /**
     * iOS Edit user's "Delete user" row: shown when [EditUserState.Ready.canDelete] (not the Super Admin,
     * `userDeleteRefusal` null) and this page can delete.
     */
    val showsDelete: Boolean get() = loaded.canDelete

    /** iOS: Save greyed out while saving, with nothing changed, blocked by the line manager rule, offline, or before the pay is read. Never while it could not be read ([EditUserState.Ready.payNotRead]). */
    val canSave: Boolean get() = offersSave && hasChanges && online && !saving && !saveBlocked && !payLoading

    /**
     * The page has a Save: for whoever may edit the person, once their pay is known, and on the page with only the name used here and the
     * qualifications ([EditUserState.Ready.onlyNameAndQualifications]), which are saved on a page of their own.
     */
    val offersSave: Boolean get() = if (loaded.onlyNameAndQualifications) loaded.editsName else loaded.canEdit && loaded.payNotRead == null

    /** iOS `payRecordLoading`: the person's pay is still being read. Nothing on the form can be changed or pressed until it is in. Never on the page that has no pay. */
    val payLoading: Boolean get() = !loaded.onlyNameAndQualifications && loaded.summary.pay is ProfilePay.Loading

    /** Whether the form's boxes take anything: not while saving, nor while [payLoading]. */
    val takesChanges: Boolean get() = !saving && !payLoading
}

/** What Edit user's buttons, switches and sheets do ([EditUserController]; a no-op set in tests). */
interface EditUserActions {
    fun setLineManagers(ids: List<String>, none: Boolean)
    fun setToggle(field: String, on: Boolean)
    fun setAllowance(on: Boolean)
    fun setActive(on: Boolean)
    fun setVat(value: SensitiveDraft)
    fun setUtr(value: SensitiveDraft)
    /** A trade picked from the list: "Other"'s words are kept only when the same trade is picked again (as Add user). */
    fun setTradePreset(value: String) = Unit
    fun setTradeCustom(text: String) = Unit
    /** The leave entitlement editor (parity A64). */
    fun setLeaveDays(text: String) = Unit
    fun setLeaveStartMonth(month: Int) = Unit
    fun setLeaveEndMonth(month: Int) = Unit
    fun setLeaveCarriesOver(on: Boolean) = Unit
    /** "Set start date": the organisation's today. */
    fun setStartDateToday() = Unit
    /** The start date picked (`YYYY-MM-DD`), or null for "Clear". */
    fun setStartDate(dayKey: String?) = Unit
    /** The name fields (§11 "Names per organisation"). */
    fun setFirstName(text: String) = Unit
    fun setSurname(text: String) = Unit
    fun setMobile(text: String) = Unit
    fun setEmail(text: String) = Unit
    /** The employment type picked (blank: "Not set" again) and the rate typed; both are asked about on Save ([PayQuestion]). */
    fun setEmploymentType(type: String) = Unit
    fun setRate(text: String) = Unit
    /** Cancel on a [PayQuestion], or OK on "PAYE day rate". */
    fun closeQuestion() = Unit
    /** Continue on "Turn off Annual Leave Management?": the save goes on. */
    fun confirmSelfBookOff() = Unit
    /** "Confirm Change": asks when the new employment type starts. */
    fun confirmEmployment() = Unit
    /** The day the change starts (`YYYY-MM-DD`): the save goes. */
    fun startPayChange(dayKey: String) = Unit
    fun save()
    fun askDeactivate()
    fun cancelDeactivate()
    fun setActiveNow(active: Boolean)
    fun openTypeSheet()
    fun chooseKind(kind: String)
    fun setTypeToggle(field: String, on: Boolean)
    fun closeTypeSheet()
    fun cancelPromote()
    fun applyType(confirmed: Boolean = false)
    /** iOS "Delete user" → "Delete user?". */
    fun askDelete() = Unit
    fun cancelDelete() = Unit
    /** The alert's Delete: `UserDeleter` (`userDeleteWrites`). */
    fun confirmDelete() = Unit
}

/** Does nothing (Compose tests of one state). */
object NoEditUserActions : EditUserActions {
    override fun setLineManagers(ids: List<String>, none: Boolean) = Unit
    override fun setToggle(field: String, on: Boolean) = Unit
    override fun setAllowance(on: Boolean) = Unit
    override fun setActive(on: Boolean) = Unit
    override fun setVat(value: SensitiveDraft) = Unit
    override fun setUtr(value: SensitiveDraft) = Unit
    override fun save() = Unit
    override fun askDeactivate() = Unit
    override fun cancelDeactivate() = Unit
    override fun setActiveNow(active: Boolean) = Unit
    override fun openTypeSheet() = Unit
    override fun chooseKind(kind: String) = Unit
    override fun setTypeToggle(field: String, on: Boolean) = Unit
    override fun closeTypeSheet() = Unit
    override fun cancelPromote() = Unit
    override fun applyType(confirmed: Boolean) = Unit
}

/**
 * Edit user's state and actions, given the live [states], the writer ([UserEditing]) and the draft-dependent rulebook
 * answers ([EditUserRules]). [closed] turns true when the page should close (a saved edit, as iOS `dismiss()`).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class EditUserController(
    private val scope: CoroutineScope,
    private val session: Session,
    private val editing: UserEditing,
    private val rules: EditUserRules,
    states: Flow<EditUserState>,
    /** Delete user's writes; null where the page cannot delete (the button is then not offered). */
    private val deleting: UserDeleting? = null,
    /** Where a delete's notice goes: told over whatever page is open once Edit user has closed ([UserDeleteNoticeHost]). */
    private val deleteNotices: UserDeleteNotices? = null,
    /** For how long the page listens and asks: the app's until it closes (`whileOpen`). A save runs in [sends], whatever this says. */
    sharing: SharingStarted = SharingStarted.Eagerly,
    /** Somebody pressed Try again ([us.projectplanner.android.data.PlannedListener.retryAsks]): what had no answer is asked again. */
    asked: Flow<Unit>? = null,
    /** Asks Firebase for another sign-in address on the viewer's own page; null: their own email is only to read. */
    private val ownEmail: OwnEmailAsking? = null,
    /** False once the page has closed: this controller outlives it. */
    private val pageOpen: () -> Boolean = { true },
    /** What was typed when somebody of another company was invited, for the page to fill in; null: nothing is. */
    private val invitations: InvitationFilling? = null,
    /**
     * Where Save, Deactivate, Reactivate and Change user type run: each step after the one before it, to the end, when the page's model
     * goes with the viewer's access or their company ([us.projectplanner.android.ui.session.PageSends]; known issue #1747). One at a
     * time for the person edited: the page opened again meanwhile says "Saving…" and takes nothing until the first is over, or their
     * pay would be written twice and a second link sent.
     */
    private val sends: SendTurn = SendTurn(scope),
) : EditUserActions {
    private val draft = MutableStateFlow(EditUserDraft())
    private val saving = MutableStateFlow(false)
    private val refusal = MutableStateFlow<String?>(null)

    /** The last save left their roster row behind: the page's line about it ([EditUserDraft.rowLeft]), for [failed]. */
    private val rowFailed = MutableStateFlow<String?>(null)
    private val note = MutableStateFlow<String?>(null)
    private val sheet = MutableStateFlow<TypeSheet?>(null)
    private val confirmDeactivate = MutableStateFlow(false)
    private val delete = MutableStateFlow(DeleteChrome())
    private val asking = MutableStateFlow(PayChrome())
    private val _closed = MutableStateFlow(false)
    val closed: StateFlow<Boolean> = _closed.asStateFlow()

    private val latest = MutableStateFlow<EditUserState>(EditUserState.Loading)

    /** Read once, when the page first has the person; gone once it is saved. */
    private val invited = MutableStateFlow<InvitationFill?>(null)

    /** The page with [invited] in it; as it is when the rulebook does not answer, and then nothing of that is saved either. */
    private suspend fun withInvitation(state: EditUserState, fill: InvitationFill?): EditUserState =
        if (state is EditUserState.Ready && fill != null) invitations?.filledIn(session, state, fill) ?: state else state

    /** A change of the person is being sent, from this page or another of them. */
    private val busy: Boolean get() = saving.value || sends.underWay.value.isNotEmpty()

    private fun send(work: suspend CoroutineScope.() -> Unit) = sends.begin(scope, what = null).runs(sends.launch(block = work))

    /** "Check your email" while it is open: unread, if the page goes over it. */
    val unread: Flow<LateReason?> = asking.map { pay -> (pay.question as? PayQuestion.EmailSent)?.let { LateReason.Warning(R.string.check_your_email, it.message) } }

    /**
     * What was not saved or deleted, for the app to say once the page has closed ([us.projectplanner.android.ui.nav.SaysWhatFailed]).
     * Before it, where the link for their own new sign-in email went ([unread]): nothing else says that.
     */
    val failed: Flow<LateReason?> = combine(unread, refusal, rowFailed) { link, words, row ->
        val person = personName()
        if (link != null) link else when (words ?: row) {
            null -> null
            RULES_UNAVAILABLE -> LateReason.NoRules(person)
            // The line about the row names them itself.
            else -> if (words != null) LateReason.Words(words, person) else row?.let { LateReason.Words(it) }
        }
    }

    /** The person as the page names them; null until they are read. */
    fun personName(): String? = (latest.value as? EditUserState.Ready)?.let { nameOf(it.person) }

    /** [failed] is said over the app instead: where the link went, the refusal, then the row left behind. */
    fun failedTold() {
        when {
            asking.value.question is PayQuestion.EmailSent -> asking.update { it.copy(question = null) }
            refusal.value != null -> refusal.value = null
            else -> rowFailed.value = null
        }
    }

    private data class DeleteChrome(val confirm: Boolean = false, val busy: Boolean = false, val question: DeleteUserQuestion? = null)

    /** The open [PayQuestion], and the message under the rate field from the last Save. */
    private data class PayChrome(val question: PayQuestion? = null, val rateError: String? = null)

    private data class Chrome(val saving: Boolean, val refusal: String?, val note: String?, val sheet: TypeSheet?, val confirm: Boolean, val pay: PayChrome = PayChrome(), val earlier: Boolean = false)

    private val chrome: Flow<Chrome> = combine(saving, refusal, note, sheet, confirmDeactivate) { s, r, n, t, c -> Chrome(s, r, n, t, c) }
        .combine(asking) { c, pay -> c.copy(pay = pay) }
        .combine(sends.underWay) { c, going -> c.copy(saving = c.saving || going.isNotEmpty(), earlier = !c.saving && going.isNotEmpty()) }

    val ui: StateFlow<PageState<EditUserUi>?> = combine(combine(states, invited, ::Pair).mapLatest { (state, fill) -> withInvitation(state, fill) }, draft, chrome, editing.connection, delete) { state, d, c, online, del -> Quad(state, d, c, online, del) }
        .mapLatest<_, PageState<EditUserUi>?> { (state, d, c, online, del) ->
            latest.value = state
            when (state) {
                EditUserState.Loading -> PageState.Loading
                EditUserState.RulesUnavailable -> PageState.RulesUnavailable
                is EditUserState.NotFound -> null
                is EditUserState.Unread -> PageState.RecordUnread(state.why)
                is EditUserState.Ready -> present(state, d, c, online)
                    ?.let { ui -> ui.copy(loaded = if (deleting == null) ui.loaded.copy(canDelete = false) else ui.loaded, confirmDelete = del.confirm, deleteQuestion = del.question, deleting = del.busy) }
                    ?.let { PageState.Ready(it, state.offline) } ?: PageState.RulesUnavailable
            }
        }
        .startedAgain(asked) { it == PageState.RulesUnavailable || (it is PageState.Ready && it.value.lineManagerLabel == null) }
        .stateIn(scope, sharing, PageState.Loading)

    init {
        // The Change user type sheet's rows, while they had no answer.
        if (asked != null) scope.launch { asked.collect { askRowsAgain() } }
        if (invitations != null) scope.launch { invited.value = invitations.read(session, latest.first { it is EditUserState.Ready } as EditUserState.Ready) }
    }

    private data class Quad(val state: EditUserState, val draft: EditUserDraft, val chrome: Chrome, val online: Boolean, val delete: DeleteChrome)

    private suspend fun present(loaded: EditUserState.Ready, d: EditUserDraft, c: Chrome, online: Boolean): EditUserUi? {
        val rate = readRate(loaded, d) ?: return null
        val edit = edit(loaded, d, rate.change)
        val record = edit.lineManagers?.let { pick -> rules.lineManagerFields(pick.ids, pick.none, session.uid) ?: return null }
        val person = UserEditor.draftPerson(loaded.person, edit, record)
        val label = rules.lineManagerLabel(person, loaded.roster)
        // The page with only their name and qualifications has no line manager on it, and its Save writes none.
        val required = if (loaded.onlyNameAndQualifications) Answered(null) else rules.lineManagerRequired(person, loaded.roster) ?: return null
        val rows = loaded.permissionRows.map { row -> d.toggles[row.field]?.takeIf { row.editable }?.let { row.copy(value = it) } ?: row }
        val trade = d.trade ?: TradePick(loaded.tradePreset, loaded.tradeCustom)
        // Of somebody whose own company is another one a trade this company has not set reads "Not set" (or why it is not known).
        val tradeLabel = loaded.details?.noneText?.takeIf { trade.preset.isBlank() && trade.custom.isBlank() }
            ?: rules.tradeLabel(trade.preset, trade.custom) ?: return null
        val entitlement = leaveShown(loaded, d)?.let { entitlementUi(it, d.leave, loaded.viewerIsAdmin) ?: return null }
        val tradeCustomShown = loaded.sections.trade && (rules.tradeNeedsWords(trade.preset) ?: return null)
        return EditUserUi(
            loaded = loaded,
            draft = d,
            operative = loaded.level == TypeSheet.OPERATIVE,
            rows = rows,
            lineManagerLabel = label,
            selectedLineManagers = d.lineManagers?.ids ?: loaded.selectedLineManagerIds,
            noLineManager = d.lineManagers?.none ?: loaded.hasNoLineManager,
            allowanceOn = d.annualLeave ?: loaded.allowance.on,
            active = d.active ?: loaded.active,
            // A rate that cannot be read is a change too: Save says why it is not saved.
            hasChanges = edit.hasChanges || rate.refused != null,
            online = online,
            saving = c.saving,
            waitsForEarlier = c.earlier,
            blockingMessage = c.refusal ?: required.value,
            lineManagerMessage = required.value,
            rowNotice = d.rowLeft,
            saveBlocked = required.value != null || (c.pay.rateError != null && d.rowLeft == null),
            note = c.note,
            typeSheet = c.sheet,
            confirmDeactivate = c.confirm,
            zone = session.timeZone,
            trade = trade,
            tradeLabel = tradeLabel,
            tradeCustomShown = tradeCustomShown,
            entitlement = entitlement,
            pay = loaded.pay?.let { payUi(it, d, c.pay.rateError) },
            name = if (loaded.editsName) name(loaded, d) else null,
            mobile = if (loaded.canChangeMobile) d.mobile ?: storedMobile(loaded) else null,
            email = if (loaded.canChangeEmail || changesOwnEmail(loaded)) d.email ?: storedEmail(loaded) else null,
            question = c.pay.question,
            invitationNotice = loaded.fromInvitation?.message,
        )
    }

    private fun payUi(pay: EditPay, d: EditUserDraft, rateError: String?) = EditPayUi(
        employmentType = d.employmentType ?: if (pay.typeNotSet == null) pay.terms.type else "",
        employmentDate = pay.employmentDate,
        hourly = pay.amount.basis == HOURLY,
        rateText = d.rateText ?: rateOpened(pay),
        currencySymbol = pay.currencySymbol,
        canChange = pay.canChange,
        saveNote = pay.saveNote,
        rateError = rateError,
        previousRates = pay.previousRates,
        typeNotSet = pay.typeNotSet,
    )

    private fun name(loaded: EditUserState.Ready, d: EditUserDraft): NameEdit =
        NameEdit(d.firstName ?: loaded.person.text("firstName").orEmpty(), d.surname ?: loaded.person.text("surname").orEmpty())

    private fun storedMobile(loaded: EditUserState.Ready) = loaded.person.text("mobileNumber").orEmpty()
    private fun storedEmail(loaded: EditUserState.Ready) = loaded.person.text("email").orEmpty()
    private fun changesOwnEmail(loaded: EditUserState.Ready) = loaded.canChangeOwnEmail && ownEmail != null

    /** The figures the editor shows (iOS `shouldShowAnnualLeaveEntitlementSection`): only while the allowance is on. */
    private fun leaveShown(loaded: EditUserState.Ready, d: EditUserDraft): LeaveEntitlement? =
        loaded.entitlement?.takeIf { d.annualLeave ?: loaded.allowance.on }

    private suspend fun entitlementUi(stored: LeaveEntitlement, change: LeaveEntitlementChange, mayDate: Boolean): LeaveEntitlementUi? {
        val start = change.startMonth ?: stored.startMonth
        val end = change.endMonth ?: stored.endMonth
        val day = change.startDay.let { if (it == null) stored.startDayKey else it.value }
        return LeaveEntitlementUi(
            daysText = change.daysText ?: leaveDaysField(stored.daysPerYear),
            startMonth = start,
            endMonth = end,
            carriesOver = change.carriesOver ?: stored.carriesOver,
            yearError = (rules.leaveYearError(start, end) ?: return null).value,
            startDate = if (mayDate) StartDateUi(day, day?.let { rules.dayText(it) ?: return null }.orEmpty()) else null,
        )
    }

    /**
     * What a save of [draft] writes: only what differs from what was loaded, and only in the sections `editUserAccess` lets
     * the viewer change ([EditUserState.Ready.sections], P226). [rate]: the new rate, as [readRate] read it.
     */
    private fun edit(loaded: EditUserState.Ready, draft: EditUserDraft, rate: Answered<Double>?): UserEdit {
        val d = draft.meant()
        val sections = loaded.sections
        val pick = d.lineManagers?.takeUnless { it.none == loaded.hasNoLineManager && it.ids.toSet() == loaded.selectedLineManagerIds.toSet() }
        val editable = if (sections.permissions) loaded.permissionRows.filter { it.editable } else emptyList()
        val togglesChanged = editable.any { row -> (d.toggles[row.field] ?: row.value) != row.value }
        val toggles = if (togglesChanged) editable.associate { it.field to (d.toggles[it.field] ?: it.value) } else null
        val sensitive = (loaded.sensitive as? SensitiveFields.Shown)?.takeIf { sections.sensitive }?.let { shown ->
            (d.vat.change(shown.vat) to d.utr.change(shown.utr)).takeUnless { it.first == null && it.second == null }
        }
        return UserEdit(
            loaded = loaded,
            lineManagers = pick,
            toggles = toggles,
            annualLeaveEnabled = d.annualLeave?.takeIf { sections.allowance && it != loaded.allowance.on },
            active = d.active?.takeIf { sections.activeAction && it != loaded.active },
            sensitive = sensitive,
            trade = d.trade?.takeIf { sections.trade && it != TradePick(loaded.tradePreset, loaded.tradeCustom) },
            leave = leaveShown(loaded, d)?.let { d.leave.against(it, mayDate = loaded.viewerIsAdmin) },
            retryRow = d.rowLeft != null,
            retryActive = d.rowLeft != null && d.rowActive,
            retryEmail = d.rowEmail.takeIf { d.rowLeft != null },
            retryMobile = d.rowMobile.takeIf { d.rowLeft != null },
            fromInvitation = loaded.fromInvitation?.details,
            pay = loaded.pay?.takeIf { it.canChange }?.let { pay ->
                EditPayChange(
                    // Chosen for the first time in this company, self-employed is a change too (1.189.0).
                    employmentType = d.employmentType?.takeIf { it != pay.terms.type || pay.typeNotSet != null },
                    rate = rate,
                ).takeIf { it.any }
            },
            name = name(loaded, d).takeIf { loaded.editsName && (d.firstName != null || d.surname != null) && !sameName(it, name(loaded, EditUserDraft())) },
            mobile = d.mobile?.takeIf { loaded.canChangeMobile && it.trim() != storedMobile(loaded).trim() },
            // Any other text is sent: whether it is another address (capitals make none) `personIdentityWrites` says.
            email = d.email?.takeIf { loaded.canChangeEmail && it.trim() != storedEmail(loaded).trim() },
            // Your own: what it comes to says `selfEmailChangeAction` ([OwnEmailAsking]).
            ownEmail = d.email?.takeIf { changesOwnEmail(loaded) && it.trim() != storedEmail(loaded).trim() },
            checksRate = loaded.pay?.canChange == true,
        )
    }

    /**
     * The rate box as the rulebook reads it. [change]: the amount typed, or `Answered(null)` when the box was cleared; null when it
     * is the stored one, the one the box had before it was changed, or untouched. [refused]: why the text cannot be read, which never clears the rate.
     */
    private class RateRead(val change: Answered<Double>? = null, val refused: String? = null)

    /** Null without a rulebook answer. */
    private suspend fun readRate(loaded: EditUserState.Ready, d: EditUserDraft): RateRead? {
        val pay = loaded.pay?.takeIf { it.canChange }
        val text = d.rateText
        if (pay == null || text == null) return RateRead()
        val stored = pay.amount.amount
        val had = d.opened?.rateText?.let { rules.typedRate(it, stored) ?: return null } as? TypedAmount.Amount
        val typed = rules.typedRate(text, stored) ?: return null
        if (typed is TypedAmount.Refused) return RateRead(refused = typed.message)
        val amount = (typed as? TypedAmount.Amount)?.value
        return RateRead(change = if (amount == stored || (had != null && amount == had.value)) null else Answered(amount))
    }

    private fun sameName(a: NameEdit, b: NameEdit) = a.firstName.trim() == b.firstName.trim() && a.surname.trim() == b.surname.trim()

    /**
     * The unsaved changes as the page keeps them for when Android closes the app behind the photo's camera or library (known
     * issue #810). Never the VAT and UTR numbers and the rate, which would be written to the phone, nor the employment type,
     * which is saved with its rate: only that they were entered.
     */
    @Serializable
    private data class Filled(
        val lineManagers: List<String>?, val noLineManager: Boolean, val toggles: Map<String, Boolean>, val annualLeave: Boolean?, val active: Boolean?,
        val trade: String?, val tradeWords: String, val leaveDays: String?, val leaveStart: Int?, val leaveEnd: Int?, val carriesOver: Boolean?,
        val startDayPicked: Boolean, val startDay: String?, val firstName: String?, val surname: String?, val mobile: String?, val rowLeft: String?,
        val vatRemoved: Boolean, val utrRemoved: Boolean, val vat: Boolean, val utr: Boolean, val employmentType: Boolean, val rate: Boolean,
        val rowActive: Boolean = false, val email: String? = null, val rowEmail: String? = null, val rowMobile: String? = null,
    )

    /** What the page keeps; null while nothing is changed, and while it is being saved or saved. */
    fun filled(): String? {
        val lost = asking.value.question as? PayQuestion.NotKept
        if (saving.value || _closed.value || (draft.value == EditUserDraft() && lost == null)) return null
        return draft.value.run {
            Filled(
                lineManagers?.ids, lineManagers?.none == true, toggles, annualLeave, active, trade?.preset, trade?.custom.orEmpty(),
                leave.daysText, leave.startMonth, leave.endMonth, leave.carriesOver, leave.startDay != null, leave.startDay?.value, firstName, surname, mobile, rowLeft,
                vatRemoved = vat.removed, utrRemoved = utr.removed, vat = vat.typed.isNotBlank() || lost?.vat == true, utr = utr.typed.isNotBlank() || lost?.utr == true,
                employmentType = employmentType != null || lost?.employmentType == true, rate = rateText != null || lost?.rate == true,
                rowActive = rowActive, email = email, rowEmail = rowEmail, rowMobile = rowMobile,
            ).asFilled()
        }
    }

    /** [filled] back, saying what was not kept. What was changed since stays as it is (the phone was only turned). */
    fun reopen(filled: String) {
        val before = readFilled<Filled>(filled) ?: return
        if (saving.value || draft.value != EditUserDraft()) return
        draft.value = before.run {
            EditUserDraft(
                lineManagers = lineManagers?.let { LineManagerPick(it, noLineManager) }, toggles = toggles, annualLeave = annualLeave, active = active,
                vat = SensitiveDraft(removed = vatRemoved), utr = SensitiveDraft(removed = utrRemoved), trade = trade?.let { TradePick(it, tradeWords) },
                leave = LeaveEntitlementChange(leaveDays, leaveStart, leaveEnd, carriesOver, if (startDayPicked) Answered(startDay) else null),
                firstName = firstName, surname = surname, mobile = mobile, rowLeft = rowLeft, rowActive = rowActive, email = email, rowEmail = rowEmail, rowMobile = rowMobile,
            )
        }
        if (before.run { vat || utr || employmentType || rate }) {
            asking.update { it.copy(question = before.run { PayQuestion.NotKept(vat, utr, employmentType, rate) }) }
        }
    }

    private fun edited(change: (EditUserDraft) -> EditUserDraft) {
        refusal.value = null
        asking.update { it.copy(rateError = null) }
        val loaded = latest.value as? EditUserState.Ready ?: return draft.update(change)
        changed(loaded, change)
    }

    private fun changed(loaded: EditUserState.Ready, change: (EditUserDraft) -> EditUserDraft) = draft.update { it.changedTo(change(it), shown(loaded)) }

    /** What the boxes nobody has changed here show of [loaded]. */
    private fun shown(loaded: EditUserState.Ready) = EditUserDraft(
        lineManagers = LineManagerPick(loaded.selectedLineManagerIds, loaded.hasNoLineManager), toggles = loaded.permissionRows.associate { it.field to it.value },
        annualLeave = loaded.allowance.on, active = loaded.active, trade = TradePick(loaded.tradePreset, loaded.tradeCustom),
        leave = loaded.entitlement?.let { LeaveEntitlementChange(leaveDaysField(it.daysPerYear), it.startMonth, it.endMonth, it.carriesOver, Answered(it.startDayKey)) } ?: LeaveEntitlementChange(),
        // Not set yet: self-employed chosen for the first time is a change too (1.189.0).
        employmentType = loaded.pay?.takeIf { it.typeNotSet == null }?.terms?.type, rateText = loaded.pay?.let(::rateOpened),
        firstName = name(loaded, EditUserDraft()).firstName, surname = name(loaded, EditUserDraft()).surname, mobile = storedMobile(loaded), email = storedEmail(loaded),
    )

    override fun setFirstName(text: String) = edited { it.copy(firstName = text) }
    override fun setSurname(text: String) = edited { it.copy(surname = text) }
    override fun setMobile(text: String) = edited { it.copy(mobile = text) }
    override fun setEmail(text: String) = edited { it.copy(email = text) }
    override fun setEmploymentType(type: String) = edited { it.copy(employmentType = type.ifEmpty { null }) }

    /** The last rate typed, being read for "PAYE day rate". */
    private var payeRate: Job? = null

    /** iOS `ManageUserDayRateEditRow.onChange`: a rate typed for a PAYE person says what it does; here once, not at every key. */
    override fun setRate(text: String) {
        val pay = (latest.value as? EditUserState.Ready)?.pay?.takeIf { it.canChange } ?: return
        edited { it.copy(rateText = text) }
        payeRate?.cancel()
        val d = draft.value
        if (d.payeRateTold || (d.employmentType ?: pay.terms.type) != PAYE) return
        payeRate = scope.launch {
            val typed = rules.typedRate(text, pay.amount.amount) as? TypedAmount.Amount
            if (typed == null || typed.value == pay.amount.amount) return@launch
            draft.update { it.copy(payeRateTold = true) }
            asking.update { it.copy(question = PayQuestion.PayeRate) }
        }
    }

    override fun setLineManagers(ids: List<String>, none: Boolean) = edited { it.copy(lineManagers = LineManagerPick(if (none) emptyList() else ids, none)) }
    override fun setToggle(field: String, on: Boolean) = edited { it.copy(toggles = it.toggles + (field to on)) }
    override fun setAllowance(on: Boolean) = edited { it.copy(annualLeave = on) }
    override fun setActive(on: Boolean) = edited { it.copy(active = on) }
    override fun setVat(value: SensitiveDraft) = edited { it.copy(vat = value) }
    override fun setUtr(value: SensitiveDraft) = edited { it.copy(utr = value) }

    override fun setTradePreset(value: String) {
        val loaded = latest.value as? EditUserState.Ready ?: return
        edited { d ->
            val current = d.trade ?: TradePick(loaded.tradePreset, loaded.tradeCustom)
            d.copy(trade = TradePick(value, if (value == current.preset) current.custom else ""))
        }
    }

    override fun setTradeCustom(text: String) {
        val loaded = latest.value as? EditUserState.Ready ?: return
        edited { d -> d.copy(trade = (d.trade ?: TradePick(loaded.tradePreset, loaded.tradeCustom)).copy(custom = text)) }
    }

    override fun setLeaveDays(text: String) = editedLeave { it.copy(daysText = text) }
    override fun setLeaveCarriesOver(on: Boolean) = editedLeave { it.copy(carriesOver = on) }
    override fun setStartDate(dayKey: String?) = editedLeave { it.copy(startDay = Answered(dayKey)) }

    /** The start month picked: the end follows (`leaveYearEndMonth`), as iOS `startSelection`. */
    override fun setLeaveStartMonth(month: Int) = pickMonth({ it.copy(startMonth = month) }) { rules.leaveYearFrom(month)?.let { year -> { it.copy(endMonth = year.end) } } }

    /** The end month picked: the start follows (`leaveYearStartMonth`), as iOS `endSelection`. */
    override fun setLeaveEndMonth(month: Int) = pickMonth({ it.copy(endMonth = month) }) { rules.leaveYearTo(month)?.let { year -> { it.copy(startMonth = year.start) } } }

    private var monthPick: Job? = null

    /** [other]: the month at the other end. No answer: the picked month stands and the page says the rules could not be loaded; Save checks the year again. */
    private fun pickMonth(picked: (LeaveEntitlementChange) -> LeaveEntitlementChange, other: suspend () -> ((LeaveEntitlementChange) -> LeaveEntitlementChange)?) {
        editedLeave(picked)
        monthPick?.cancel()
        monthPick = scope.launch {
            val follows = other()
            if (follows == null) refusal.value = RULES_UNAVAILABLE else editedLeave(follows)
        }
    }

    override fun setStartDateToday() {
        scope.launch {
            val today = rules.todayKey(session.timeZone)
            if (today == null) refusal.value = RULES_UNAVAILABLE else setStartDate(today)
        }
    }

    private fun editedLeave(change: (LeaveEntitlementChange) -> LeaveEntitlementChange) = edited { it.copy(leave = change(it.leave)) }

    /** iOS `saveChanges`. */
    override fun save() {
        // Its answer would take the place of what Save asks.
        payeRate?.cancel()
        save(selfBookOffTold = false)
    }

    override fun confirmSelfBookOff() {
        if (asking.value.question != PayQuestion.SelfBookOff) return
        closeQuestion()
        save(selfBookOffTold = true)
    }

    private fun save(selfBookOffTold: Boolean) {
        val loaded = latest.value as? EditUserState.Ready ?: return
        if (busy) return
        // Only what the page offers: Save is on (`canSave`: may edit, a change, online, nothing blocking).
        if ((ui.value as? PageState.Ready)?.value?.canSave != true) return
        val d = draft.value
        val withoutRate = edit(loaded, d, rate = null)
        val asksSelfBook = withoutRate.toggles != null && !selfBookOffTold
        // A viewer who may not change the pay has typed no rate: nothing to read.
        if (!withoutRate.checksRate && !asksSelfBook) return run(withoutRate, closeOnSave = true)
        // iOS `saveChanges`: the rate check, their own leave turned off, then what the change starts from, then the save.
        saving.value = true
        scope.launch {
            val rate = readRate(loaded, d)
            val unclear = rate?.refused
            if (rate == null || unclear != null) {
                saving.value = false
                if (unclear != null) refuseRate(unclear) else refusal.value = RULES_UNAVAILABLE
                return@launch
            }
            val edit = edit(loaded, d, rate.change)
            val change = edit.pay
            // From "Not set" to self-employed changes no terms, so there is no day to ask for (as web).
            val newType = change?.employmentType?.takeIf { it != loaded.pay?.terms?.type }
            val required = if (edit.checksRate) rules.rateRequired(loaded.pay, change) else Answered<String>(null)
            val refused = required?.value
            val asksDay = newType != null || change?.rate != null
            val days = if (asksDay) rules.startDays(session.timeZone) else null
            val stopsSelfBook = if (asksSelfBook) rules.stopsSelfBooking(loaded.person, UserEditor.draftPerson(loaded.person, edit, null), loaded.roster) else false
            saving.value = false
            when {
                required == null || stopsSelfBook == null || (asksDay && days == null) -> refusal.value = RULES_UNAVAILABLE
                refused != null -> refuseRate(refused)
                stopsSelfBook == true -> asking.update { it.copy(question = PayQuestion.SelfBookOff) }
                newType != null -> asking.update { it.copy(question = PayQuestion.ConfirmEmployment(newType)) }
                days != null -> asking.update { it.copy(question = PayQuestion.RateStart(days)) }
                else -> run(edit, closeOnSave = true)
            }
        }
    }

    private fun refuseRate(message: String) {
        refusal.value = message
        asking.update { it.copy(rateError = message) }
    }

    override fun closeQuestion() {
        val told = asking.value.question as? PayQuestion.EmailSent
        asking.update { it.copy(question = null) }
        if (told?.closes == true) _closed.value = true
    }

    override fun confirmEmployment() {
        val question = asking.value.question as? PayQuestion.ConfirmEmployment ?: return
        scope.launch {
            val days = rules.startDays(session.timeZone)
            if (days == null) refusal.value = RULES_UNAVAILABLE
            asking.update { it.copy(question = days?.let { d -> PayQuestion.EmploymentStart(question.type, d) }) }
        }
    }

    /**
     * The day chosen on either sheet. With both changed each has its own day, asked one after the other, as the website: the
     * rate starting today unasked could pay days before the new terms at the new rate (the iPhone still does that).
     */
    override fun startPayChange(dayKey: String) {
        val question = asking.value.question
        val loaded = latest.value as? EditUserState.Ready ?: return
        if (busy || (question !is PayQuestion.EmploymentStart && question !is PayQuestion.RateStart)) return
        closeQuestion()
        // Their pay could not be read meanwhile: the page says so, and what was typed is kept for when it can.
        if (loaded.pay?.canChange != true) return
        // As the page stood at the tap: it says "saving" while the rate is read.
        val canSave = (ui.value as? PageState.Ready)?.value?.canSave == true
        val d = draft.value
        saving.value = true
        scope.launch {
            val rate = readRate(loaded, d)
            saving.value = false
            when {
                rate == null -> refusal.value = RULES_UNAVAILABLE
                rate.refused != null -> refuseRate(rate.refused)
                else -> {
                    val edit = edit(loaded, d, rate.change)
                    when {
                        question is PayQuestion.EmploymentStart && edit.pay?.employmentType != null && edit.pay?.rate != null && canSave ->
                            asking.update { it.copy(question = PayQuestion.RateStart(question.days, employmentDay = dayKey)) }
                        question is PayQuestion.EmploymentStart -> startPay(edit, employmentDay = dayKey, rateDay = null, canSave)
                        else -> startPay(edit, (question as? PayQuestion.RateStart)?.employmentDay, rateDay = dayKey, canSave)
                    }
                }
            }
        }
    }

    private fun startPay(edit: UserEdit, employmentDay: String?, rateDay: String?, canSave: Boolean) {
        val pay = edit.pay
        if (pay == null) {
            // Somebody else stored the same pay while the question was open: said, or the rest of the page is saved.
            changed(edit.loaded) { it.copy(employmentType = null, rateText = null) }
            if (!edit.hasChanges) return asking.update { it.copy(question = PayQuestion.AlreadySaved) }
        }
        if (!canSave) return
        run(edit.copy(pay = pay?.copy(employmentStartDay = employmentDay, rateStartDay = rateDay)), closeOnSave = true)
    }

    /** Deactivate user (after "Deactivate user?") or Reactivate user: saved at once, as iOS `toggleActiveStatus`. */
    override fun askDeactivate() { confirmDeactivate.value = true }
    override fun cancelDeactivate() { confirmDeactivate.value = false }

    override fun setActiveNow(active: Boolean) {
        confirmDeactivate.value = false
        val loaded = latest.value as? EditUserState.Ready ?: return
        // Deactivate / Reactivate only where `editUserAccess` offers it (`sections.activeAction`, P226).
        if (busy || !loaded.sections.activeAction || !editing.connection.value) return
        val left = draft.value
        val again = left.rowLeft != null
        run(UserEdit(loaded.copy(repairLevel = null), active = active, retryRow = again, retryActive = again && left.rowActive, retryEmail = left.rowEmail.takeIf { again }, retryMobile = left.rowMobile.takeIf { again }), closeOnSave = true)
    }

    private fun run(edit: UserEdit, closeOnSave: Boolean) {
        // Another page of them has begun one while this one was asking: what was typed stays, and Save is there again after it.
        if (busy) return
        val loaded = edit.loaded
        saving.value = true
        refusal.value = null
        rowFailed.value = null
        val sentLeave = draft.value.leave
        send {
            // Your own new sign-in email first (web's order): refused or unanswered, nothing else is saved and all that was typed stays.
            val request = edit.ownEmail?.let { typed -> ownEmail?.ask(session, storedEmail(loaded), typed) ?: OwnEmailRequest.RulesUnavailable }
            val stopped = when (request) {
                null, OwnEmailRequest.Unchanged, is OwnEmailRequest.Sent -> null
                is OwnEmailRequest.Refused -> request.message
                OwnEmailRequest.Offline -> loaded.onlineOnlyMessage
                OwnEmailRequest.RulesUnavailable -> RULES_UNAVAILABLE
            }
            if (stopped != null) {
                saving.value = false
                Feedback.saved(false)
                refusal.value = stopped
                return@send
            }
            // Settled: the box shows the address they sign in with until then, and a second Save sends no second link.
            if (request != null) changed(loaded) { it.copy(email = null) }
            val sent = request as? OwnEmailRequest.Sent
            val rest = edit.copy(ownEmail = null)
            val result = if (request == null || rest.hasChanges) editing.save(session, rest) else UserEditSave.NothingToSave
            saving.value = false
            if (sent != null && result == UserEditSave.NothingToSave) Feedback.saved(true) else Feedback.saved(FeedbackOutcomes.person(result))
            // The roster row stays "not updated" until a save copies it: only a save that went through with the copy (or
            // a failure after it) settles it; Offline, Refused and no rulebook answer copied nothing, so the line stays.
            val rowLeft = when (result) {
                is UserEditSave.SavedRowNotUpdated -> rowNotUpdated(loaded, result.reason)
                is UserEditSave.Failed -> if (result.rowNotUpdated) draft.value.rowLeft ?: rowNotUpdated(loaded, null) else null
                is UserEditSave.Saved, UserEditSave.NothingToSave, UserEditSave.PendingSync -> null
                else -> draft.value.rowLeft
            }
            // The leave figures went with the person's record: from here the page shows what is stored, whoever changes it.
            val leaveSaved = edit.leave != null && (result is UserEditSave.Saved || result is UserEditSave.SavedRowNotUpdated)
            val wrote = result is UserEditSave.Saved || result is UserEditSave.SavedRowNotUpdated
            // One the server did not confirm may still land.
            val wroteSome = wrote || result == UserEditSave.PendingSync || (result is UserEditSave.Failed && (result.partly || result.message == UserEditor.NOT_CONFIRMED))
            if (wrote && edit.fromInvitation != null) invited.value = null
            draft.update { d ->
                d.copy(rowLeft = rowLeft, rowActive = rowLeft != null && (d.rowActive || edit.active != null), leave = if (leaveSaved && d.leave == sentLeave) LeaveEntitlementChange() else d.leave)
                    .copy(rowEmail = if (rowLeft == null) null else d.rowEmail ?: edit.email?.let { storedEmail(loaded) })
                    .copy(rowMobile = if (rowLeft == null) null else d.rowMobile ?: edit.mobile?.let { storedMobile(loaded) })
                    // So did the pay, the name, the mobile and the email: a second Save (for the roster row) never asks or writes them again.
                    .let { if (wrote && edit.pay != null) it.copy(employmentType = null, rateText = null) else it }
                    .let { if (wrote && edit.name != null) it.copy(firstName = null, surname = null) else it }
                    .let { if (wrote && edit.mobile != null) it.copy(mobile = null) else it }
                    .let { if (wrote && edit.email != null) it.copy(email = null) else it }
                    // A box changed again from here is compared with what is stored now, not with what it had before the save.
                    .let { if (wroteSome) it.copy(opened = null) else it }
            }
            // Pay typed before it could no longer be read was not in this save: the page stays, and says why beside the rate.
            val payWaits = loaded.pay == null && draft.value.run { rateText != null || employmentType != null }
            val closes = closeOnSave && !payWaits
            // The page waits for OK on where the link went, whatever came of the rest.
            val stored = result is UserEditSave.Saved || result == UserEditSave.NothingToSave || result == UserEditSave.PendingSync
            if (sent != null) asking.update { it.copy(question = PayQuestion.EmailSent(sent.message, closes = closes && stored)) }
            val closesNow = closes && sent == null
            when (result) {
                is UserEditSave.Saved, UserEditSave.NothingToSave -> if (closesNow) _closed.value = true
                UserEditSave.PendingSync -> { note.value = loaded.pendingSyncLabel; if (closesNow) _closed.value = true }
                // Saved, but the page stays: it says the Operatives entry was not updated, and Save tries it again.
                is UserEditSave.SavedRowNotUpdated -> Unit
                is UserEditSave.Refused -> if (result.rateField) refuseRate(result.message) else refusal.value = message(result, loaded)
                else -> refusal.value = message(result, loaded)
            }
            // After the refusal, which [failedTold] takes first.
            if (result is UserEditSave.SavedRowNotUpdated || (result is UserEditSave.Failed && result.rowNotUpdated)) rowFailed.value = rowLeft
        }
    }

    override fun askDelete() {
        val loaded = latest.value as? EditUserState.Ready ?: return
        // Try again in the open question asks the rulebook only, so it needs no connection.
        if (deleting == null || !loaded.canDelete || !(editing.connection.value || delete.value.confirm)) return
        refusal.value = null
        questionJob?.cancel()
        questionJob = scope.launch {
            val question = rules.deleteQuestion(session, loaded)
            ensureActive()
            delete.update { it.copy(confirm = true, question = question) }
        }
    }

    /** The words for the delete question, on their way; none once it is cancelled. */
    private var questionJob: Job? = null

    override fun cancelDelete() {
        questionJob?.cancel()
        delete.update { it.copy(confirm = false, question = null) }
    }

    /**
     * iOS `EditUserView.deleteUser`: the delete, then the page always closes (the person is gone, so the page could only
     * say "Person not found"). What was not removed, or not kept, is told over the page it was opened from, whichever that is
     * ([deleteNotices], [UserDeleteNoticeHost]; iOS `deleteStopped` on this page, `userStore.deleteNotice` on `ManageUsersView`).
     * A refused or failed delete keeps the page open with the message above Save (iOS `saveErrorMessage`). One whose end is not known
     * yet leaves it open too, but is told over whatever page is open: this one may say "Person not found" by then.
     */
    override fun confirmDelete() {
        val loaded = latest.value as? EditUserState.Ready ?: return
        val deleter = deleting ?: return
        if (delete.value.busy || delete.value.question == null || !loaded.canDelete || !editing.connection.value) return
        delete.value = DeleteChrome(confirm = false, busy = true)
        scope.launch {
            val result = deleter.delete(session, loaded) { pageOpen() && latest.value is EditUserState.Ready }
            delete.value = DeleteChrome()
            Feedback.saved(FeedbackOutcomes.personDelete(result))
            when (result) {
                is UserDeleteResult.Deleted -> {
                    result.notice?.let { deleteNotices?.post(session, it) }
                    _closed.value = true
                }
                is UserDeleteResult.Refused -> refusal.value = result.message
                is UserDeleteResult.Failed -> refusal.value = result.message
                is UserDeleteResult.Unknown -> if (deleteNotices == null) refusal.value = result.message else deleteNotices.post(session, result.message, UserDeleteNotices.End.UNKNOWN)
                UserDeleteResult.Offline -> refusal.value = loaded.onlineOnlyMessage
                UserDeleteResult.RulesUnavailable -> refusal.value = RULES_UNAVAILABLE
            }
        }
    }

    /** Change user type: opens on the person's stored type (iOS `storedAccountKind`). */
    override fun openTypeSheet() {
        val loaded = latest.value as? EditUserState.Ready ?: return
        if (!loaded.sections.changeUserType || busy) return
        chooseKind(loaded, loaded.level, loaded.level)
    }

    override fun chooseKind(kind: String) {
        val loaded = latest.value as? EditUserState.Ready ?: return
        val current = sheet.value ?: return
        if (current.busy) return
        if (current.kind != kind) return chooseKind(loaded, current.storedKind, kind)
        // Back to the type on the screen before the other one's rows came: they are not waited for any more.
        if (current.asking) {
            rowsJob?.cancel()
            sheet.value = current.copy(asking = false)
        }
    }

    /** The question for the sheet's rows under way: only the last one counts, and none once the sheet has closed. */
    private var rowsJob: Job? = null

    private fun chooseKind(loaded: EditUserState.Ready, storedKind: String, kind: String) {
        rowsJob?.cancel()
        sheet.update { it?.copy(asking = true) }
        rowsJob = scope.launch {
            val rows = rules.typeRows(kind, loaded.beforeTypeChange, loaded.isSelf)
            ensureActive()
            sheet.value = TypeSheet(storedKind = storedKind, kind = kind, rows = rows)
        }
    }

    /**
     * Try again on the open sheet while it has no rows: asked for the type it shows, and written only while it still shows that
     * type without rows. A question already under way (another type was just picked, or a second tap) is left to answer.
     */
    private fun askRowsAgain() {
        val loaded = latest.value as? EditUserState.Ready ?: return
        val open = sheet.value?.takeIf { it.rows == null } ?: return
        if (rowsJob?.isActive == true) return
        rowsJob = scope.launch {
            val rows = rules.typeRows(open.kind, loaded.beforeTypeChange, loaded.isSelf)
            ensureActive()
            sheet.update { if (it != null && it.kind == open.kind && it.rows == null) it.copy(rows = rows) else it }
        }
    }

    override fun setTypeToggle(field: String, on: Boolean) = sheet.update { it?.copy(toggles = it.toggles + (field to on), message = null) }
    override fun closeTypeSheet() {
        rowsJob?.cancel()
        sheet.value = null
    }
    override fun cancelPromote() = sheet.update { it?.copy(confirmPromote = false) }

    /** Apply: an administrator promotion asks first ("Make this user an administrator?"). */
    override fun applyType(confirmed: Boolean) {
        val loaded = latest.value as? EditUserState.Ready ?: return
        if (!loaded.sections.changeUserType) return
        val current = sheet.value ?: return
        val rows = current.rows ?: return
        if (!current.canApply || busy) return
        if (current.promotes && !confirmed) { sheet.value = current.copy(confirmPromote = true); return }
        sheet.value = current.copy(busy = true, confirmPromote = false, message = null)
        send {
            // Only the toggles the admin tapped on the sheet: an untouched row is the rulebook's own value
            // (`accountTypeWritePermissions` starts from `accountTypePermissions`), so nothing in effect is written over it.
            val shown = rows.map { it.field }.toSet()
            val screen = current.toggles.filterKeys { it in shown }
            val result = editing.changeType(session, loaded, current.kind, screen)
            Feedback.saved(FeedbackOutcomes.person(result))
            when (result) {
                is UserEditSave.Saved -> { sheet.value = null; note.value = result.note }
                UserEditSave.PendingSync -> { sheet.value = null; note.value = loaded.pendingSyncLabel }
                // The sheet was closed meanwhile, or its page: said on the page, or over the app ([failed]).
                else -> if (sheet.value != null && scope.isActive && pageOpen()) sheet.update { it?.copy(busy = false, message = message(result, loaded)) } else {
                    sheet.value = null
                    refusal.value = message(result, loaded)
                }
            }
        }
    }

    /** What the page says of a roster row left behind: never nothing, since the line also marks the copy Save still owes. */
    private suspend fun rowNotUpdated(loaded: EditUserState.Ready, reason: String?): String =
        rules.rowNotUpdated(loaded.person, reason) ?: RULES_UNAVAILABLE

    private fun message(result: UserEditSave, loaded: EditUserState.Ready): String? = when (result) {
        is UserEditSave.Refused -> result.message
        is UserEditSave.Failed -> result.message
        UserEditSave.Offline -> loaded.onlineOnlyMessage
        UserEditSave.RulesUnavailable -> RULES_UNAVAILABLE
        else -> null
    }

    companion object {
        /** The app's `engine_failed` words, for a save the rules could not answer. */
        const val RULES_UNAVAILABLE = "Couldn't load the rules — try again"
        private const val PAYE = AddUserForm.PAYE
        private const val HOURLY = AddUserForm.HOURLY

        /** iOS `formatPayrollRateText`: two decimals, blank for no rate. [amount] is in whole pence already ([EditPay.rateShown]). */
        internal fun rateField(amount: Double?): String = amount?.let { swiftDecimals(it, 2) }.orEmpty()

        /**
         * What the rate box opens with: two decimals, or the stored rate as it is when it has more (RULEBOOK §4.2, 1.181.0:
         * 18.375 opens as 18.375), so that `moneyFieldValue` knows it again.
         */
        internal fun rateOpened(pay: EditPay): String {
            val stored = pay.amount.amount
            return if (stored == null || stored == pay.rateShown) rateField(pay.rateShown) else stored.toBigDecimal().toPlainString()
        }
    }
}

/** The profile summary's "Edit profile" / "View full profile" gate (iOS `canOpenEditProfile`, web `canOpenUserEditor`; known issue #150, P226, P968). */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun editGate(state: Flow<EditUserState>): Flow<Boolean?> = state.mapLatest { (it as? EditUserState.Ready)?.opensForEdit }
