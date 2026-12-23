package us.projectplanner.android.ui.orgsettings

import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.feedback.FeedbackOutcomes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import us.projectplanner.android.data.CompanyChoices
import us.projectplanner.android.data.CompanyLogoChange
import us.projectplanner.android.data.UploadCheckResult
import us.projectplanner.android.data.UploadSource
import us.projectplanner.android.data.write.ServerConfirmation
import us.projectplanner.android.data.CompanyDraft
import us.projectplanner.android.data.CurrencyChoice
import us.projectplanner.android.data.CutOffDraft
import us.projectplanner.android.data.HoursPreview
import us.projectplanner.android.data.OrgSettingsEditBase
import us.projectplanner.android.data.OrgSettingsSave
import us.projectplanner.android.data.OrgSettingsSaves
import us.projectplanner.android.data.PayRunChoices
import us.projectplanner.android.data.PayRunsDraft
import us.projectplanner.android.data.ScheduleOptionsDraft
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SettingsSave
import us.projectplanner.android.data.CoverDraft
import us.projectplanner.android.data.WarningsDraft
import us.projectplanner.android.data.WarningsPreview
import us.projectplanner.android.data.WeekendCoverDraft
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.ui.components.followServerAnswer

/** Why a picked logo was not taken (shown under the logo card, as iOS `errorMessage`). */
sealed interface LogoProblem {
    /** `uploadAllowed` / `photoPrepareRefusal`'s words. */
    data class Words(val message: String) : LogoProblem

    /** The picked file could not be copied or read. */
    data object Unreadable : LogoProblem

    /** No rulebook answer. */
    data object RulesUnavailable : LogoProblem
}

/** The line under a page's editor after a save. */
sealed interface OrgNote {
    data object Saved : OrgNote
    data object NotAllowed : OrgNote
    data object RulesUnavailable : OrgNote
    /** The server has no `invoicing` map: the page stays read only (P111 (d)). */
    data object ReadOnly : OrgNote
    /** The rulebook's sentence, the offline message, or the server's refusal. */
    data class Failed(val message: String) : OrgNote
    /** Saved on this phone, waiting for the server (known issue #128): amber, [red] after about 90 s. */
    data class WaitingForServer(val red: Boolean) : OrgNote
}

/**
 * The editing state of the Organisation settings pages (wave 6 slice 1). A draft is null while the page follows the
 * server; the first change copies the server's value into it, and a save that went through clears it again. Every
 * choice list, preview and check is a rulebook answer through [OrgSettingsSaves].
 */
data class OrgEditState(
    /** `permissionLevelOf(...) == "admin"`; null until the rulebook answers (the pages stay read only). */
    val mayEdit: Boolean? = null,
    val gates: Map<OrgSettingsSave, ActionGate> = emptyMap(),
    val company: CompanyDraft? = null,
    val companyChoices: CompanyChoices? = null,
    /** The logo as changed and not yet saved (iOS `selectedLogoImage` / `selectedLogoPDFData` / `logoRemoved`). */
    val logo: CompanyLogoChange? = null,
    /** True while a picked logo is checked. */
    val logoChecking: Boolean = false,
    val logoProblem: LogoProblem? = null,
    /** The logo card's footer, `uploadAllowedHint('company_logo')`; null until (or without) an answer. */
    val logoHint: String? = null,
    val currency: String? = null,
    val currencies: List<CurrencyChoice>? = null,
    val hours: JsonObject? = null,
    /** The scheduled date as typed (`YYYY-MM-DD`), checked by `payrollTimePolicyScheduleDateError`. */
    val hoursFrom: String = "",
    val hoursPreview: HoursPreview? = null,
    val schedule: ScheduleOptionsDraft? = null,
    val newItem: String = "",
    val cutOff: CutOffDraft? = null,
    val payRuns: PayRunsDraft? = null,
    val payChoices: PayRunChoices? = null,
    val reminderSummary: String? = null,
    val warnings: WarningsDraft? = null,
    /** The Warnings page's answers for the draft (or the server's value while it is clean); null until they come. */
    val warningsPreview: WarningsPreview? = null,
    val saving: OrgSettingsSave? = null,
    val notes: Map<OrgSettingsSave, OrgNote> = emptyMap(),
) {
    /** Whether [page]'s draft differs from the server's value in [base]. */
    fun dirty(page: OrgSettingsSave, base: OrgSettingsEditBase?): Boolean {
        base ?: return false
        return when (page) {
            OrgSettingsSave.Company -> (company != null && company != base.company) || logo != null
            OrgSettingsSave.Currency -> currency != null && currency != base.currencyCode
            OrgSettingsSave.Hours -> hours != null && hours != base.policy
            OrgSettingsSave.Schedule -> schedule != null && schedule != base.scheduleOptions
            OrgSettingsSave.CutOff -> cutOff != null && cutOff != base.cutOff
            OrgSettingsSave.PayRuns -> payRuns != null && base.payRuns != null && payRuns != base.payRuns
            OrgSettingsSave.Warnings -> warnings != null && base.warnings != null && warnings != base.warnings
        }
    }
}

/**
 * Drives the Organisation settings pages' editors over [OrgSettingsSaves] (screen state only: who may save, the
 * offline gate, every value written and every refusal are the rulebook's). Lives in the page's view model; plain
 * Kotlin so the JVM tests drive it with a fake.
 */
class OrgSettingsEditController(private val saves: OrgSettingsSaves, private val scope: CoroutineScope) {
    private val mutable = MutableStateFlow(OrgEditState())
    val state: StateFlow<OrgEditState> = mutable.asStateFlow()

    private var session: Session? = null
    private var base: OrgSettingsEditBase? = null

    /**
     * The working-hours conflict base and the policy the page showed, kept from the moment the draft was started (iOS
     * keeps `baselineDraft` and the organisation's revision while the draft is changed; the base follows the server
     * only while the draft is clean).
     */
    private var hoursBase: Pair<JsonObject, JsonObject>? = null

    /** Bumped by [discard]: a save that ends after it brings back no draft and no note. */
    private var discards = 0
    private var gateJob: Job? = null

    fun open(session: Session) {
        if (this.session != null) return
        this.session = session
        scope.launch {
            val may = saves.mayEdit(session)
            val currencies = saves.currencyChoices()
            val payChoices = saves.payRunChoices()
            val logoHint = saves.logoHint()
            mutable.update { it.copy(mayEdit = may, currencies = currencies, payChoices = payChoices, logoHint = logoHint) }
        }
        gateJob = scope.launch {
            saves.online.collect { online ->
                val gates = OrgSettingsSave.entries.associateWith { saves.saveGate(it, online) }
                mutable.update { it.copy(gates = gates) }
            }
        }
    }

    /** The server's values changed ([OrganisationSettings.edit]). Clean pages follow them. */
    fun baseChanged(edit: OrgSettingsEditBase?) {
        if (edit == base) return
        base = edit
        refreshCompanyChoices()
        refreshHoursPreview()
        refreshReminder()
        refreshWarningsPreview()
    }

    /**
     * iOS "Unsaved changes" → Continue: every draft and note is thrown away, except a save still waiting for the server
     * (known issue #128): Firestore holds that write, so its note and the lock stay until the server's late answer shows.
     */
    fun discard() {
        discards++
        hoursBase = null
        mutable.update {
            val waiting = it.notes.filterValues { note -> note is OrgNote.WaitingForServer }
            OrgEditState(
                mayEdit = it.mayEdit, gates = it.gates, currencies = it.currencies, payChoices = it.payChoices, logoHint = it.logoHint,
                saving = if (waiting.isEmpty()) null else it.saving, notes = waiting,
            )
        }
        refreshCompanyChoices()
        refreshHoursPreview()
        refreshReminder()
        refreshWarningsPreview()
    }

    private fun clearNote(page: OrgSettingsSave) = mutable.update { it.copy(notes = it.notes - page) }

    // MARK: Company details

    fun company(draft: CompanyDraft) {
        mutable.update { it.copy(company = draft, notes = it.notes - OrgSettingsSave.Company) }
        refreshCompanyChoices()
    }

    /**
     * The office postcode as typed, then as the rulebook's `postcodeInputValue` gives it (iOS `UKPostcodeText.inputValue`:
     * x look-alikes become x, letters upper case). Without an answer the field keeps what was typed.
     */
    fun companyPostcode(text: String) {
        val start = currentCompany() ?: return
        company(start.copy(postcode = text))
        scope.launch {
            val shown = saves.postcodeInput(text) ?: return@launch
            val now = currentCompany() ?: return@launch
            if (now.postcode == text && shown != text) company(now.copy(postcode = shown))
        }
    }

    /** A new country picks its first region (`defaultBankHolidayRegionForCountry`), as iOS `onChange(of: countryCode)`. */
    fun companyCountry(code: String) {
        val start = currentCompany() ?: return
        if (start.countryCode == code) return
        company(start.copy(countryCode = code, regionId = ""))
        scope.launch {
            val region = saves.defaultRegion(code) ?: return@launch
            val now = mutable.value.company
            if (now?.countryCode == code && now.regionId.isEmpty()) company(now.copy(regionId = region))
        }
    }

    /**
     * A logo was picked and copied to [source] (iOS `PhotosPicker` / `fileImporter`): checked at once with
     * `uploadAllowed('company_logo')` (a photo also with `photoPrepareRefusal`), kept until Save when allowed, its
     * refusal shown under the card otherwise (iOS `StorageUploadPolicy.refusal` → `errorMessage`).
     */
    fun logoPicked(source: UploadSource) {
        if (mutable.value.saving != null) {
            source.file.delete()
            return
        }
        mutable.update { it.copy(logoChecking = true, logoProblem = null, notes = it.notes - OrgSettingsSave.Company) }
        scope.launch {
            val checked = saves.checkLogo(source)
            val replaced = (mutable.value.logo as? CompanyLogoChange.Upload)?.source?.file
            when (checked) {
                is UploadCheckResult.Allowed -> {
                    mutable.update { it.copy(logo = CompanyLogoChange.Upload(source, checked.contentType), logoChecking = false) }
                    if (replaced != source.file) replaced?.delete()
                }
                is UploadCheckResult.Refused -> {
                    source.file.delete()
                    mutable.update { it.copy(logoChecking = false, logoProblem = LogoProblem.Words(checked.message)) }
                }
                UploadCheckResult.RulesUnavailable -> {
                    source.file.delete()
                    mutable.update { it.copy(logoChecking = false, logoProblem = LogoProblem.RulesUnavailable) }
                }
            }
        }
    }

    /** The picked logo could not be copied. */
    fun logoUnreadable() = mutable.update { it.copy(logoProblem = LogoProblem.Unreadable) }

    /** Remove logo (iOS: the picks are dropped and `logoRemoved`), saved with Save. */
    fun removeLogo() {
        if (mutable.value.saving != null) return
        (mutable.value.logo as? CompanyLogoChange.Upload)?.source?.file?.delete()
        mutable.update { it.copy(logo = CompanyLogoChange.Remove, logoProblem = null, notes = it.notes - OrgSettingsSave.Company) }
    }

    fun currentCompany(): CompanyDraft? = mutable.value.company ?: base?.company

    private fun refreshCompanyChoices() {
        val b = base ?: return
        val draft = currentCompany() ?: return
        scope.launch {
            val choices = saves.companyChoices(b.companyDetails, draft)
            if (currentCompany() == draft) mutable.update { it.copy(companyChoices = choices) }
        }
    }

    // MARK: Currency

    fun currency(code: String) = mutable.update { it.copy(currency = code, notes = it.notes - OrgSettingsSave.Currency) }

    fun currentCurrency(): String? = mutable.value.currency ?: base?.currencyCode

    // MARK: Working hours

    fun currentHours(): JsonObject? = mutable.value.hours ?: base?.policy

    /** One field of the policy changed ([path] inside it, e.g. `saturday`, `definedWindowStart`). */
    fun hoursField(path: List<String>, value: JsonElement) {
        val b = base ?: return
        val now = currentHours() ?: return
        if (mutable.value.hours == null) hoursBase = b.organization to b.policy
        mutable.update { it.copy(hours = now.with(path, value), notes = it.notes - OrgSettingsSave.Hours) }
        refreshHoursPreview()
    }

    fun hoursFrom(text: String) = mutable.update { it.copy(hoursFrom = text, notes = it.notes - OrgSettingsSave.Hours) }

    private fun refreshHoursPreview() {
        val s = session ?: return
        val policy = currentHours() ?: return
        val loaded = hoursBase?.second ?: base?.policy ?: return
        scope.launch {
            val preview = saves.hoursPreview(policy, loaded, s.timeZone)
            if (currentHours() == policy) mutable.update { it.copy(hoursPreview = preview) }
        }
    }

    // MARK: Schedule options

    fun currentSchedule(): ScheduleOptionsDraft? = mutable.value.schedule ?: base?.scheduleOptions

    fun schedule(draft: ScheduleOptionsDraft) = mutable.update { it.copy(schedule = draft, notes = it.notes - OrgSettingsSave.Schedule) }

    fun newItem(text: String) = mutable.update { it.copy(newItem = text) }

    /** Add: the typed item, switched on, then the list as `scheduleOptionsWriteFields` will write it (trimmed, de-duplicated). */
    fun addItem() {
        val now = currentSchedule() ?: return
        val text = mutable.value.newItem
        if (text.isBlank()) return
        val added = now.copy(customItems = now.customItems + text, customItemEnabled = now.customItemEnabled + (text to true))
        scope.launch {
            val cleaned = saves.cleanedScheduleOptions(added) ?: return@launch
            mutable.update { it.copy(schedule = cleaned, newItem = "", notes = it.notes - OrgSettingsSave.Schedule) }
        }
    }

    fun removeItem(item: String) {
        val now = currentSchedule() ?: return
        schedule(now.copy(customItems = now.customItems - item, customItemEnabled = now.customItemEnabled - item))
    }

    // MARK: Cut-off

    fun currentCutOff(): CutOffDraft? = mutable.value.cutOff ?: base?.cutOff

    fun cutOff(draft: CutOffDraft) = mutable.update { it.copy(cutOff = draft, notes = it.notes - OrgSettingsSave.CutOff) }

    // MARK: Payment runs

    fun currentPayRuns(): PayRunsDraft? = mutable.value.payRuns ?: base?.payRuns

    /**
     * The payment runs draft changed. The run mode and pay-date mode stay as stored: iOS pairs them and rebuilds the
     * ranges and timesheet rows in Swift on a mode change, which has no rulebook export yet (P116, known issue #73).
     */
    fun payRuns(draft: PayRunsDraft) {
        val stored = base?.payRuns ?: return
        val kept = draft.copy(runMode = stored.runMode, payDateMode = stored.payDateMode)
        mutable.update { it.copy(payRuns = kept, notes = it.notes - OrgSettingsSave.PayRuns) }
        refreshReminder()
    }

    fun paymentDate(index: Int, text: String) {
        val now = currentPayRuns() ?: return
        val typed = now.copy(paymentDates = now.paymentDates.toMutableList().also { while (it.size <= index) it += ""; it[index] = text })
        payRuns(typed)
        scope.launch {
            val moved = saves.withPaymentDate(now, index, text)
            if (mutable.value.payRuns == typed) payRuns(moved)
        }
    }

    fun recurringPayDay(weekday: String) {
        val now = currentPayRuns() ?: return
        val typed = now.copy(recurringPayDay = weekday)
        payRuns(typed)
        scope.launch {
            val moved = saves.withRecurringPayDay(now, weekday)
            if (mutable.value.payRuns == typed) payRuns(moved)
        }
    }

    private fun refreshReminder() {
        val days = currentPayRuns()?.reminderDays ?: return
        scope.launch {
            val line = saves.reminderSummary(days)
            if (currentPayRuns()?.reminderDays == days) mutable.update { it.copy(reminderSummary = line) }
        }
    }

    // MARK: Warnings

    fun currentWarnings(): WarningsDraft? = mutable.value.warnings ?: base?.warnings

    /** The warnings draft changed; the scan window and weekend hours are asked again. */
    fun warnings(draft: WarningsDraft) {
        base?.warnings ?: return
        mutable.update { it.copy(warnings = draft, notes = it.notes - OrgSettingsSave.Warnings) }
        refreshWarningsPreview()
    }

    /** iOS `modeOption`: a new detection period clears the saved number of days' fallback. */
    fun warningsMode(mode: String) {
        val now = currentWarnings() ?: return
        warnings(now.copy(mode = mode, fallback = null))
    }

    /** iOS `daysStepperBox`'s − and + (1 to 365 days; the rulebook's builder clamps the same on Save). */
    fun warningsDays(days: Int) {
        val now = currentWarnings() ?: return
        warnings(now.copy(days = days.coerceIn(MIN_DAYS, MAX_DAYS), fallback = null))
    }

    /** iOS: turning "Include weekends" on starts with both days on (RULEBOOK 1.19.0 §4.6). */
    fun includeWeekends(on: Boolean) {
        val now = currentWarnings() ?: return
        if (!on) return warnings(now.copy(includeWeekends = false))
        val shown = shownCoverage(now) ?: return
        warnings(now.copy(includeWeekends = true, coverage = WeekendCoverDraft(shown.saturday.copy(enabled = true), shown.sunday.copy(enabled = true))))
    }

    /** A weekend day's switch (iOS `setCoverage(day) { $0.enabled = value }`). */
    fun coverDay(weekday: String, enabled: Boolean) = setCoverage(weekday) { it.copy(enabled = enabled) }

    /**
     * A weekend day's "Hours to cover" start or end, as typed. As iOS, the other end is filled with the hours the day is
     * checked against now when it has none, so the window is saved whole.
     */
    fun coverTime(weekday: String, start: Boolean, text: String) {
        val resolved = mutable.value.warningsPreview?.resolved(weekday) ?: return
        setCoverage(weekday) { row ->
            if (start) row.copy(start = text, end = row.end ?: resolved.end) else row.copy(end = text, start = row.start ?: resolved.start)
        }
    }

    /** Ticks or unticks [ids] (a person's every id when unticking, as iOS `togglePerson`; the own id when ticking). */
    fun excluded(ids: List<String>) {
        val now = currentWarnings() ?: return
        warnings(now.copy(excluded = ids))
    }

    /** The coverage as shown: the draft's, else `parseWeekendCoverage`'s defaults for the draft (iOS `coverageDay`). */
    private fun shownCoverage(draft: WarningsDraft): WeekendCoverDraft? = draft.coverage ?: mutable.value.warningsPreview?.shown

    private fun setCoverage(weekday: String, change: (CoverDraft) -> CoverDraft) {
        val now = currentWarnings() ?: return
        val shown = shownCoverage(now) ?: return
        warnings(now.copy(coverage = shown.with(weekday, change(shown.day(weekday)))))
    }

    private fun refreshWarningsPreview() {
        val s = session ?: return
        val b = base ?: return
        val draft = currentWarnings() ?: return
        scope.launch {
            val preview = saves.warningsPreview(draft, b.organization, b.policy, s.timeZone)
            if (currentWarnings() == draft) mutable.update { it.copy(warningsPreview = preview) }
        }
    }

    // MARK: Saving

    /** Save on [page] (for Working hours: apply from today). */
    fun save(page: OrgSettingsSave) {
        val s = session ?: return
        val b = base ?: return
        val st = mutable.value
        if (st.saving != null || !st.dirty(page, b)) return
        when (page) {
            OrgSettingsSave.Company -> {
                val draft = st.company?.takeIf { it != b.company }
                val logo = st.logo
                launchSave(page) {
                    // iOS `CompanyDetailsEditView.save`: the details first, then the logo.
                    val details = if (draft != null) saves.saveCompany(s, b.companyDetails, draft) else SettingsSave.NothingToSave
                    if (logo == null) details else thenLogo(details) { saves.saveCompanyLogo(s, logo) }
                }
            }
            OrgSettingsSave.Currency -> launchSave(page) { saves.saveCurrency(s, st.currency!!) }
            OrgSettingsSave.Hours -> {
                val (org, loaded) = hoursBase ?: (b.organization to b.policy)
                launchSave(page) { saves.applyHoursNow(s, org, loaded, st.hours!!) }
            }
            OrgSettingsSave.Schedule -> launchSave(page) { saves.saveScheduleOptions(s, st.schedule!!) }
            OrgSettingsSave.CutOff -> launchSave(page) { saves.saveCutOff(s, b.cutOffClock, st.cutOff!!) }
            OrgSettingsSave.PayRuns -> {
                val stored = b.payRuns!!
                val draft = st.payRuns!!
                launchSave(page) {
                    saves.savePayRuns(s, draft, reminderChanged = draft.reminderDays != stored.reminderDays, payeChanged = draft.payePayday != stored.payePayday)
                }
            }
            OrgSettingsSave.Warnings -> launchSave(page) { saves.saveWarnings(s, st.warnings!!) }
        }
    }

    /**
     * The logo after the details' answer [details]: only once they are saved (a refusal stops it, as iOS's `throw`);
     * while the details wait for the server the logo follows their late answer, so the page keeps one waiting note.
     */
    private suspend fun thenLogo(details: SettingsSave, logo: suspend () -> SettingsSave): SettingsSave = when (details) {
        SettingsSave.Saved, SettingsSave.NothingToSave -> logo()
        is SettingsSave.WaitingForServer -> SettingsSave.WaitingForServer(
            ServerConfirmation {
                when (val late = details.confirmation.outcome()) {
                    SettingsSave.Saved, SettingsSave.NothingToSave -> when (val l = logo()) {
                        is SettingsSave.WaitingForServer -> l.confirmation.outcome()
                        else -> l
                    }
                    else -> late
                }
            },
        )
        else -> details
    }

    /** Schedule for a later date: the draft from [OrgEditState.hoursFrom]. A clean draft schedules today's hours as they are. */
    fun scheduleHours() {
        val s = session ?: return
        val b = base ?: return
        val st = mutable.value
        if (st.saving != null) return
        val (org, loaded) = hoursBase ?: (b.organization to b.policy)
        val policy = st.hours ?: b.policy
        launchSave(OrgSettingsSave.Hours) { saves.scheduleHours(s, org, loaded, policy, st.hoursFrom.trim()) }
    }

    fun cancelScheduledHours() {
        val s = session ?: return
        val b = base ?: return
        if (mutable.value.saving != null) return
        val org = hoursBase?.first ?: b.organization
        launchSave(OrgSettingsSave.Hours, keepDraft = true) { saves.cancelScheduledHours(s, org) }
    }

    private fun launchSave(page: OrgSettingsSave, keepDraft: Boolean = false, save: suspend () -> SettingsSave) {
        val generation = discards
        mutable.update { it.copy(saving = page, notes = it.notes - page) }
        scope.launch {
            var result: SettingsSave = SettingsSave.RulesUnavailable
            try {
                result = save()
                // iOS Organisation settings pages: `Feedback.saved(true)` / `saved(false)` once the save has its answer.
                Feedback.saved(FeedbackOutcomes.orgSettings(result))
            } finally {
                val r = result
                if (r is SettingsSave.WaitingForServer) {
                    // Owner decision 17 Nov: stay on the page, locked, with the amber note until the server answers.
                    mutable.update { it.copy(notes = it.notes + (page to OrgNote.WaitingForServer(red = false))) }
                } else {
                    settle(page, generation, keepDraft, r)
                }
            }
            val waiting = result as? SettingsSave.WaitingForServer ?: return@launch
            val late = followServerAnswer(waiting.confirmation) {
                mutable.update { now ->
                    if (now.notes[page] is OrgNote.WaitingForServer) now.copy(notes = now.notes + (page to OrgNote.WaitingForServer(red = true))) else now
                }
            }
            Feedback.saved(FeedbackOutcomes.orgSettings(late))
            settle(page, generation, keepDraft, late, lateAnswer = true)
        }
    }

    /** The page's answer: Save comes back, the note shows it, a kept draft is cleared and the page's previews refreshed. */
    private fun settle(page: OrgSettingsSave, generation: Int, keepDraft: Boolean, r: SettingsSave, lateAnswer: Boolean = false) {
        mutable.update { now ->
            // Discarded since Save: no draft comes back. A late answer still replaces its waiting note (a late refusal
            // is shown, never only a haptic).
            if (generation != discards) {
                return@update if (lateAnswer) now.copy(saving = null, notes = now.notes + (page to note(r))) else now.copy(saving = null)
            }
            val kept = r == SettingsSave.Saved || r == SettingsSave.NothingToSave
            var next = now.copy(saving = null, notes = now.notes + (page to note(r)))
            if (kept && !keepDraft) next = next.cleared(page)
            next
        }
        if (generation == discards && (r == SettingsSave.Saved || r == SettingsSave.NothingToSave) && !keepDraft) {
            if (page == OrgSettingsSave.Hours) hoursBase = null
            refreshCompanyChoices()
            refreshHoursPreview()
            refreshReminder()
            refreshWarningsPreview()
        }
    }

    private fun OrgEditState.cleared(page: OrgSettingsSave): OrgEditState = when (page) {
        OrgSettingsSave.Company -> copy(company = null, logo = null, logoProblem = null)
        OrgSettingsSave.Currency -> copy(currency = null)
        OrgSettingsSave.Hours -> copy(hours = null, hoursFrom = "")
        OrgSettingsSave.Schedule -> copy(schedule = null, newItem = "")
        OrgSettingsSave.CutOff -> copy(cutOff = null)
        OrgSettingsSave.PayRuns -> copy(payRuns = null)
        OrgSettingsSave.Warnings -> copy(warnings = null)
    }

    private fun note(result: SettingsSave): OrgNote = when (result) {
        SettingsSave.Saved, SettingsSave.NothingToSave -> OrgNote.Saved
        SettingsSave.NotAllowed -> OrgNote.NotAllowed
        SettingsSave.RulesUnavailable -> OrgNote.RulesUnavailable
        SettingsSave.ReadOnly -> OrgNote.ReadOnly
        is SettingsSave.Offline -> OrgNote.Failed(result.message)
        is SettingsSave.Invalid -> OrgNote.Failed(result.message)
        is SettingsSave.Failed -> OrgNote.Failed(result.message)
        is SettingsSave.WaitingForServer -> OrgNote.WaitingForServer(red = false)
    }
}

/** iOS `daysStepperBox`: "Minimum 1 day · Maximum 365 days". */
internal const val MIN_DAYS = 1
internal const val MAX_DAYS = 365

/** [this] with the value at [path] replaced (a nested map is copied, never merged with another). */
internal fun JsonObject.with(path: List<String>, value: JsonElement): JsonObject {
    val key = path.first()
    if (path.size == 1) return JsonObject(this + (key to value))
    val inner = this[key] as? JsonObject ?: JsonObject(emptyMap())
    return JsonObject(this + (key to inner.with(path.drop(1), value)))
}
