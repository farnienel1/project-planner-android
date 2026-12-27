package us.projectplanner.android.ui.orgsettings

import us.projectplanner.android.data.CompanyDraft
import us.projectplanner.android.data.CutOffDraft
import us.projectplanner.android.data.LeaveDefaultsDraft
import us.projectplanner.android.data.OrgSettingsEditBase
import us.projectplanner.android.data.OrgSettingsSave
import us.projectplanner.android.data.PayRunsDraft
import us.projectplanner.android.data.ScheduleOptionsDraft
import us.projectplanner.android.data.WarningsDraft

/**
 * One settings page's draft beside the saved value it started from, so a value somebody else saves meanwhile reaches
 * every part of the page nobody changed here (known issue #845). A page saves all its fields, so an untouched one left
 * as it was would put the older value back.
 *
 * iOS holds the PAYE payday this way (`paydayPick`, nil until a day is picked) and follows the server with a whole page
 * while `draft == baseline`.
 */
internal class DraftFollower<T : Any>(
    val page: OrgSettingsSave,
    private val draftOf: (OrgEditState) -> T?,
    private val withDraft: OrgEditState.(T?) -> OrgEditState,
    private val savedIn: (OrgSettingsEditBase) -> T?,
    /** The first value with every part that is still the second's taken from the third. */
    private val follow: (draft: T, from: T, onto: T) -> T,
) {
    /**
     * What the page showed before anything was changed on it, moved on to what is saved now for each part nobody changed here.
     * A part that was changed keeps what it was opened with, whatever is saved meanwhile: a save writes what differs from this
     * (`settingsWithMyChanges`), so somebody else's new row must never read as one taken off here.
     */
    var from: T? = null
        private set

    /** [state] once the server's values are [base]. */
    fun baseChanged(state: OrgEditState, base: OrgSettingsEditBase): OrgEditState {
        val now = savedIn(base) ?: return state
        val draft = draftOf(state)
        val started = from
        if (draft == null || started == null) {
            from = now
            return state
        }
        val next = follow(draft, started, now)
        // The same as what is saved: nothing is left to save. Not while this page is saved, as [now] may be that very save, which
        // the phone can show before the server has decided: if it is refused, what was chosen here is still chosen.
        if (next == now && state.saving != page) {
            from = now
            return state.withDraft(null)
        }
        from = follow(started, draft, now)
        return state.withDraft(next)
    }

    /**
     * What was changed is put back by hand while somebody else saved something else: nothing is changed here, so the page
     * follows the server again (as Working hours'). Not while this page is saved, as in [baseChanged].
     */
    fun putBack(state: OrgEditState, base: OrgSettingsEditBase?): OrgEditState {
        val now = base?.let(savedIn) ?: return state
        if (draftOf(state) != from || now == from || state.saving == page) return state
        from = now
        return state.withDraft(null)
    }

    /** The draft is one that was started from [saved], before Android closed the app: what was saved since is still followed. */
    fun startedFrom(saved: T?) {
        if (saved != null) from = saved
    }

    /** The draft was saved or thrown away: the next one starts from [base]. */
    fun cleared(state: OrgEditState, base: OrgSettingsEditBase?) {
        if (draftOf(state) == null) from = base?.let(savedIn)
    }
}

/** Company details': its page has the logo's pickers, so its draft is kept when Android closes the app behind them. */
internal fun companyDetailsFollower() = DraftFollower(OrgSettingsSave.Company, { it.company }, { copy(company = it) }, { it.company }, ::followCompany)

/** Every other page with a whole draft. Working hours keep their own base: a save over a newer policy is refused (`payrollTimePolicySaveConflict`). */
internal fun draftFollowers(): List<DraftFollower<*>> = listOf(
    DraftFollower(OrgSettingsSave.Currency, { it.currency }, { copy(currency = it) }, { it.currencyCode }) { draft, from, onto -> if (draft == from) onto else draft },
    DraftFollower(OrgSettingsSave.Schedule, { it.schedule }, { copy(schedule = it) }, { it.scheduleOptions }, ::followSchedule),
    DraftFollower(OrgSettingsSave.CutOff, { it.cutOff }, { copy(cutOff = it) }, { it.cutOff }, ::followCutOff),
    DraftFollower(OrgSettingsSave.PayRuns, { it.payRuns }, { copy(payRuns = it) }, { it.payRuns }, ::followPayRuns),
    DraftFollower(OrgSettingsSave.Warnings, { it.warnings }, { copy(warnings = it) }, { it.warnings }, ::followWarnings),
    DraftFollower(OrgSettingsSave.Leave, { it.leave }, { copy(leave = it) }, { it.leave?.draft }, ::followLeave),
)

// Fields that only make sense together follow, or stay, together.

/** The payment runs with their dates and reminders: one choice, which `validateInvoicingSettings` checks as a whole. */
internal val PayRunsDraft.runs: PayRunsDraft get() = copy(note = "", reminderDays = 0, payePayday = "")

internal fun followPayRuns(draft: PayRunsDraft, from: PayRunsDraft, onto: PayRunsDraft): PayRunsDraft =
    (if (draft.runs == from.runs) onto else draft).copy(
        note = if (draft.note == from.note) onto.note else draft.note,
        reminderDays = if (draft.reminderDays == from.reminderDays) onto.reminderDays else draft.reminderDays,
        payePayday = if (draft.payePayday == from.payePayday) onto.payePayday else draft.payePayday,
    )

private fun followCompany(draft: CompanyDraft, from: CompanyDraft, onto: CompanyDraft): CompanyDraft {
    val address = if (draft.address == from.address) onto else draft
    val place = if (draft.place == from.place) onto else draft
    return draft.copy(
        name = if (draft.name == from.name) onto.name else draft.name,
        abbreviation = if (draft.abbreviation == from.abbreviation) onto.abbreviation else draft.abbreviation,
        hasOfficeAddress = address.hasOfficeAddress, line1 = address.line1, line2 = address.line2, city = address.city, county = address.county, postcode = address.postcode,
        countryCode = place.countryCode, regionId = place.regionId,
    )
}

private fun followSchedule(draft: ScheduleOptionsDraft, from: ScheduleOptionsDraft, onto: ScheduleOptionsDraft): ScheduleOptionsDraft {
    val items = if (draft.customItems == from.customItems && draft.customItemEnabled == from.customItemEnabled) onto else draft
    return draft.copy(
        showOffice = if (draft.showOffice == from.showOffice) onto.showOffice else draft.showOffice,
        showWorkingFromHome = if (draft.showWorkingFromHome == from.showWorkingFromHome) onto.showWorkingFromHome else draft.showWorkingFromHome,
        showSiteSurvey = if (draft.showSiteSurvey == from.showSiteSurvey) onto.showSiteSurvey else draft.showSiteSurvey,
        customItems = items.customItems, customItemEnabled = items.customItemEnabled,
    )
}

private fun followCutOff(draft: CutOffDraft, from: CutOffDraft, onto: CutOffDraft) = CutOffDraft(
    on = if (draft.on == from.on) onto.on else draft.on,
    saturday = if (draft.saturday == from.saturday) onto.saturday else draft.saturday,
    sunday = if (draft.sunday == from.sunday) onto.sunday else draft.sunday,
    minutes = if (draft.minutes == from.minutes) onto.minutes else draft.minutes,
)

private fun followLeave(draft: LeaveDefaultsDraft, from: LeaveDefaultsDraft, onto: LeaveDefaultsDraft): LeaveDefaultsDraft {
    val year = if (draft.startMonth == from.startMonth && draft.endMonth == from.endMonth) onto else draft
    val carry = if (draft.carriesOver == from.carriesOver && draft.maxCarry == from.maxCarry) onto else draft
    return draft.copy(
        days = if (draft.days == from.days) onto.days else draft.days,
        startMonth = year.startMonth, endMonth = year.endMonth,
        carriesOver = carry.carriesOver, maxCarry = carry.maxCarry,
        regionId = if (draft.regionId == from.regionId) onto.regionId else draft.regionId,
    )
}

private fun followWarnings(draft: WarningsDraft, from: WarningsDraft, onto: WarningsDraft): WarningsDraft {
    val period = if (draft.mode == from.mode && draft.days == from.days && draft.fallback == from.fallback) onto else draft
    val weekend = if (draft.includeWeekends == from.includeWeekends && draft.coverage == from.coverage) onto else draft
    return draft.copy(
        mode = period.mode, days = period.days, fallback = period.fallback,
        detectClashes = if (draft.detectClashes == from.detectClashes) onto.detectClashes else draft.detectClashes,
        includeWeekends = weekend.includeWeekends, coverage = weekend.coverage,
        excluded = if (draft.excluded == from.excluded) onto.excluded else draft.excluded,
    )
}
