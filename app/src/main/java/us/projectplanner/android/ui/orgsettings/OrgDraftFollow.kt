package us.projectplanner.android.ui.orgsettings

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.data.CompanyDraft
import us.projectplanner.android.data.CoverDraft
import us.projectplanner.android.data.CutOffDraft
import us.projectplanner.android.data.LeaveDefaultsDraft
import us.projectplanner.android.data.OrgSettingsEditBase
import us.projectplanner.android.data.OrgSettingsSave
import us.projectplanner.android.data.PayRunsDraft
import us.projectplanner.android.data.ScheduleOptionsDraft
import us.projectplanner.android.data.WarningsDraft
import us.projectplanner.android.data.WeekendCoverDraft
import us.projectplanner.android.ui.files.filledJson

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
    private val shape: KSerializer<T>,
    private val draftOf: (OrgEditState) -> T?,
    private val withDraft: OrgEditState.(T?) -> OrgEditState,
    private val savedIn: (OrgSettingsEditBase) -> T?,
    /** What the page was opened with, each choice put back by the last tap ([Tapped]) moved on to what is saved now. */
    private val tapped: (Tapped<T>) -> T,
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
     * The draft was [before], and one of its parts was changed by hand while somebody else had saved something else. A box typed
     * back to what it had, or a list ticked back, is no change: the page follows the server again. A choice put back is what the
     * person wants, so it is a change of what is saved now ([tapped]). Not while this page is saved, as in [baseChanged].
     * [reminder]: see [Tapped.reminder].
     */
    fun edited(before: OrgEditState, state: OrgEditState, base: OrgSettingsEditBase?, reminder: Boolean = false): OrgEditState {
        val now = base?.let(savedIn) ?: return state
        val draft = draftOf(state) ?: return state
        val opened = from ?: return state
        if (now == opened || state.saving == page) return state
        from = tapped(Tapped(opened, draftOf(before) ?: now, draft, now, reminder))
        return baseChanged(state, base)
    }

    /** The draft is one that was started from [saved], before Android closed the app: what was saved since is still followed. */
    fun startedFrom(saved: T?) {
        if (saved != null) from = saved
    }

    /** The page's draft and what it was started from, for the page to keep while Android may close the app; null while there is none. */
    fun kept(state: OrgEditState): KeptDraft? =
        draftOf(state)?.let { draft -> KeptDraft(filledJson.encodeToJsonElement(shape, draft), from?.let { filledJson.encodeToJsonElement(shape, it) }) }

    /** [kept] back on the page, over what is saved by now ([base]; null until it is read). A draft already there stays. */
    fun broughtBack(state: OrgEditState, kept: KeptDraft, base: OrgSettingsEditBase?): OrgEditState {
        if (draftOf(state) != null) return state
        val (draft, started) = runCatching { filledJson.decodeFromJsonElement(shape, kept.draft) to kept.from?.let { filledJson.decodeFromJsonElement(shape, it) } }.getOrNull() ?: return state
        startedFrom(started)
        return state.withDraft(draft).let { if (base == null) it else baseChanged(it, base) }
    }

    /** The draft was saved or thrown away: the next one starts from [base]. */
    fun cleared(state: OrgEditState, base: OrgSettingsEditBase?) {
        if (draftOf(state) == null) from = base?.let(savedIn)
    }
}

/** A page's draft as it is kept, with what the page showed before anything was changed on it ([DraftFollower.from]). */
@Serializable
internal data class KeptDraft(val draft: JsonElement, val from: JsonElement? = null)

/**
 * A page's draft [before] and [after] one change, beside what it was opened with ([from]) and what is saved [now].
 * [reminder]: the change was made in a timesheet reminder itself, not by the rulebook as a payment day or run mode was chosen.
 */
internal class Tapped<T>(val from: T, private val before: T, private val after: T, private val now: T, val reminder: Boolean = false) {
    /** A choice as saved now when this change put it back to what the page was opened with, else as opened. */
    operator fun <V> invoke(choice: (T) -> V): V = if (choice(after) != choice(before) && choice(after) == choice(from)) choice(now) else choice(from)
}

/** Company details': its page has the logo's pickers, so its draft is kept when Android closes the app behind them. */
internal fun companyDetailsFollower() = DraftFollower(OrgSettingsSave.Company, CompanyDraft.serializer(), { it.company }, { copy(company = it) }, { it.company }, { t ->
    t.from.copy(hasOfficeAddress = t { it.hasOfficeAddress }, countryCode = t { it.countryCode }, regionId = t { it.regionId })
}, ::followCompany)

/** The payment runs': a payment day moves its reminder along, which the page asks the rulebook for ([OrgSettingsEditController.paymentDate]). */
internal fun paymentRunsFollower() = DraftFollower(OrgSettingsSave.PayRuns, PayRunsDraft.serializer(), { it.payRuns }, { copy(payRuns = it) }, { it.payRuns }, { t ->
    t.from.copy(
        runMode = t { it.runMode }, payDateMode = t { it.payDateMode },
        ranges = t.from.ranges.mapIndexed { i, run -> t { it.ranges.getOrElse(i) { run }.first } to t { it.ranges.getOrElse(i) { run }.second } },
        paymentDates = t.from.paymentDates.mapIndexed { i, day -> t { it.paymentDates.getOrElse(i) { day } } },
        recurringStart = t { it.recurringStart }, recurringEnd = t { it.recurringEnd }, recurringPayDay = t { it.recurringPayDay },
        reminderDays = t { it.reminderDays }, payePayday = t { it.payePayday },
        // Each day and time chosen in a timesheet reminder is a choice of its own; one that the rulebook moved is none.
        timesheetSubmission = if (!t.reminder) t.from.timesheetSubmission else JsonArray(t.from.timesheetSubmission.mapIndexed { i, row ->
            if (row !is JsonObject) row else JsonObject(row.mapValues { (part, opened) -> t { (it.timesheetSubmission.getOrNull(i) as? JsonObject)?.get(part) } ?: opened })
        }),
    )
}, ::followPayRuns)

/** Every other page with a whole draft. Working hours keep their own base: a save over a newer policy is refused (`payrollTimePolicySaveConflict`). */
internal fun draftFollowers(payRunsFollower: DraftFollower<PayRunsDraft>): List<DraftFollower<*>> = listOf(
    DraftFollower(OrgSettingsSave.Currency, String.serializer(), { it.currency }, { copy(currency = it) }, { it.currencyCode }, { t -> t { it } }) { draft, from, onto -> if (draft == from) onto else draft },
    DraftFollower(OrgSettingsSave.Schedule, ScheduleOptionsDraft.serializer(), { it.schedule }, { copy(schedule = it) }, { it.scheduleOptions }, { t ->
        t.from.copy(
            showOffice = t { it.showOffice }, showWorkingFromHome = t { it.showWorkingFromHome }, showSiteSurvey = t { it.showSiteSurvey },
            customItemEnabled = t.from.customItemEnabled.mapValues { (item, on) -> t { it.customItemEnabled[item] } ?: on },
        )
    }, ::followSchedule),
    DraftFollower(OrgSettingsSave.CutOff, CutOffDraft.serializer(), { it.cutOff }, { copy(cutOff = it) }, { it.cutOff }, { t ->
        CutOffDraft(on = t { it.on }, saturday = t { it.saturday }, sunday = t { it.sunday }, minutes = t { it.minutes })
    }, ::followCutOff),
    payRunsFollower,
    DraftFollower(OrgSettingsSave.Warnings, WarningsDraft.serializer(), { it.warnings }, { copy(warnings = it) }, { it.warnings }, { t ->
        fun day(opened: CoverDraft, of: (WeekendCoverDraft) -> CoverDraft) = opened.copy(enabled = t { it.coverage?.let(of)?.enabled } ?: opened.enabled)
        t.from.copy(
            mode = t { it.mode }, days = t { it.days }, detectClashes = t { it.detectClashes }, includeWeekends = t { it.includeWeekends },
            coverage = t.from.coverage?.let { WeekendCoverDraft(day(it.saturday) { c -> c.saturday }, day(it.sunday) { c -> c.sunday }) },
        )
    }, ::followWarnings),
    DraftFollower(OrgSettingsSave.Leave, LeaveDefaultsDraft.serializer(), { it.leave }, { copy(leave = it) }, { it.leave?.draft }, { t ->
        t.from.copy(startMonth = t { it.startMonth }, endMonth = t { it.endMonth }, carriesOver = t { it.carriesOver }, regionId = t { it.regionId })
    }, ::followLeave),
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
