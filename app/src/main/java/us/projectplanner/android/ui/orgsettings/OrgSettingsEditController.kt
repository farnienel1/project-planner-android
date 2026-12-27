package us.projectplanner.android.ui.orgsettings

import us.projectplanner.android.data.SheetDeadlineEdit
import us.projectplanner.android.data.SheetDeadlineRow
import us.projectplanner.android.rulebook.CompanyLogoCopy
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.PaymentRunCoverage
import us.projectplanner.android.ui.feedback.Feedback
import us.projectplanner.android.ui.feedback.FeedbackOutcomes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.CompanyChoices
import us.projectplanner.android.data.CompanyLogoChange
import us.projectplanner.android.data.LOGO_UPLOAD_FAILED_CODE
import us.projectplanner.android.data.LogoPhotoCheck
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.cancellation.CancellationException
import us.projectplanner.android.data.UploadCheckResult
import us.projectplanner.android.data.UploadSource
import us.projectplanner.android.data.write.ServerConfirmation
import us.projectplanner.android.data.CompanyDraft
import us.projectplanner.android.data.CurrencyChoice
import us.projectplanner.android.data.CutOffDraft
import us.projectplanner.android.data.HoursPreview
import us.projectplanner.android.data.LeaveDefaultsDraft
import us.projectplanner.android.data.OrgChoice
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
import us.projectplanner.android.ui.components.ServerWaitState
import us.projectplanner.android.ui.components.followServerAnswer
import us.projectplanner.android.ui.files.FilledFile
import us.projectplanner.android.ui.files.FilledFor
import us.projectplanner.android.ui.files.asFilled
import us.projectplanner.android.ui.files.readFilled
import us.projectplanner.android.ui.session.SendTurn

/** Why a picked logo was not taken (shown under the logo card, as iOS `errorMessage`). */
sealed interface LogoProblem {
    /** `uploadAllowed` / `photoPrepareRefusal`'s words. */
    data class Words(val message: String) : LogoProblem

    /** The picked file could not be copied or read. */
    data object Unreadable : LogoProblem

    /** The photo was opened and the phone cannot draw it (`COMPANY_LOGO_COPY.previewFailed`). */
    data object NotDrawn : LogoProblem

    /** No rulebook answer. */
    data object RulesUnavailable : LogoProblem
}

/** What [LogoRedraw] made of a picked photo. */
sealed interface LogoRedrawResult {
    /** The redrawn copy, to check and keep ([UploadSource.photo] true, its name and type the redraw's). */
    data class Ready(val source: UploadSource) : LogoRedrawResult

    /** Even the smallest redraw is over the logo's cap. */
    data object TooLarge : LogoRedrawResult

    /** The phone could not decode or encode it: refused, never uploaded as picked. */
    data object Failed : LogoRedrawResult
}

/**
 * The phone's redraw of a picked logo photo (RULEBOOK §24: no EXIF or GPS, at most 2560 px, a JPEG stays JPEG and
 * anything else becomes PNG; [PhoneLogoRedraw] in the app, a fake in tests).
 */
fun interface LogoRedraw {
    suspend fun redraw(source: File, sourceType: String?, maxBytes: Long): LogoRedrawResult
}

/** The line under a page's editor after a save. */
sealed interface OrgNote {
    data object Saved : OrgNote
    data object NotAllowed : OrgNote
    data object RulesUnavailable : OrgNote
    /** The rulebook's sentence, the offline message, or the server's refusal. */
    data class Failed(val message: String) : OrgNote
    /** The logo's upload or link failed with Storage's [message] (blank: the page's own words for the logo). */
    data class LogoFailed(val message: String) : OrgNote
    /** Saved on this phone, waiting for the server (known issue #128): amber, [red] after about 90 s. */
    data class WaitingForServer(val red: Boolean) : OrgNote
}

/**
 * The editing state of the Organisation settings pages (wave 6 slice 1). A draft is null while the page follows the
 * server; the first change copies the server's value into it, and a save that went through clears it again. The parts
 * of a draft nobody changed go on following the server ([DraftFollower]). Every choice list, preview and check is a
 * rulebook answer through [OrgSettingsSaves].
 */
data class OrgEditState(
    /** `permissionLevelOf(...) == "admin"`; null until the rulebook answers (the pages stay read only). */
    val mayEdit: Boolean? = null,
    val gates: Map<OrgSettingsSave, ActionGate> = emptyMap(),
    val company: CompanyDraft? = null,
    val companyChoices: CompanyChoices? = null,
    /** How many times more was typed in the abbreviation than it keeps: each shows iOS's message for a moment. */
    val abbreviationLimits: Int = 0,
    /** The abbreviation as last typed, and as the rulebook writes it: its box shows that at once, the only words it takes while typed in. */
    val abbreviationShown: Pair<String, String>? = null,
    /** The same for the office postcode. */
    val postcodeShown: Pair<String, String>? = null,
    /** The logo as changed and not yet saved (iOS `selectedLogoImage` / `selectedLogoPDFData` / `logoRemoved`). */
    val logo: CompanyLogoChange? = null,
    /** True while a picked logo is copied, redrawn and checked: Save waits for it. */
    val logoChecking: Boolean = false,
    val logoProblem: LogoProblem? = null,
    /** The logo card's words, `COMPANY_LOGO_COPY`; null until (or without) an answer. */
    val logoWords: CompanyLogoCopy? = null,
    /** [logoWords] were asked for and did not come. */
    val logoWordsUnanswered: Boolean = false,
    val currency: String? = null,
    val currencies: List<CurrencyChoice>? = null,
    val hours: JsonObject? = null,
    /** The scheduled date as picked (`YYYY-MM-DD`), checked by `payrollTimePolicyScheduleDateError`. */
    val hoursFrom: String = "",
    /** Where the "Effective from" picker starts ([OrgSettingsSaves.firstScheduleDay]); null until (or without) an answer. */
    val firstScheduleDay: String? = null,
    val hoursPreview: HoursPreview? = null,
    /** The rulebook had no answer for the hours shown: the page says so. */
    val hoursUnanswered: Boolean = false,
    val schedule: ScheduleOptionsDraft? = null,
    val newItem: String = "",
    val cutOff: CutOffDraft? = null,
    /** The cut-off times offered; null until (or without) an answer. */
    val cutOffTimes: List<OrgChoice>? = null,
    val leave: LeaveDefaultsDraft? = null,
    val payRuns: PayRunsDraft? = null,
    val payChoices: PayRunChoices? = null,
    val reminderSummary: String? = null,
    /** "At a glance" for the payment runs draft (or the server's value while it is clean); null until it comes. */
    val payRunGlance: PayRunGlance? = null,
    /** The weekly run of the draft in words, under its days ("In arrears: Monday to Sunday (of the previous week)"); null until (or without) an answer. */
    val payRunWeek: String? = null,
    /** The month strip under the draft's date ranges; null until it comes, and for a weekly run. */
    val payRunStrip: PayRunStrip? = null,
    /** What stops the unsaved payment runs from being saved; null when nothing does, or only the PAYE payday was changed. */
    val payRunCheck: PayRunCheck? = null,
    /** The payment runs draft's "Timesheet reminders" rows; null until they come, `Answered(null)` when the rules gave none. */
    val deadlines: Answered<List<SheetDeadlineRow>>? = null,
    val warnings: WarningsDraft? = null,
    /** The Warnings page's answers for the draft (or the server's value while it is clean); null until they come. */
    val warningsPreview: WarningsPreview? = null,
    val saving: OrgSettingsSave? = null,
    val notes: Map<OrgSettingsSave, OrgNote> = emptyMap(),
    /** How many times Working hours were saved or scheduled since the app opened: the page goes back at each, as iOS `dismiss()`. */
    val hoursSaves: Int = 0,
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
            OrgSettingsSave.Leave -> leave != null && base.leave != null && leave != base.leave?.draft
        }
    }
}

/** What the logo's Files picker opens and claims (iOS `fileImporter(allowedContentTypes: [.pdf])`). */
internal const val LOGO_PDF_TYPE = "application/pdf"

/**
 * Drives the Organisation settings pages' editors over [OrgSettingsSaves] (screen state only: who may save, the
 * offline gate, every value written and every refusal are the rulebook's). Lives in the page's view model; plain
 * Kotlin so the JVM tests drive it with a fake.
 */
class OrgSettingsEditController(
    private val saves: OrgSettingsSaves,
    private val scope: CoroutineScope,
    /** A photo logo's redraw; without one every photo is refused (never uploaded as picked). */
    private val logoRedraw: LogoRedraw,
    /**
     * Where a save runs, the logo's upload included: it goes on to its end when the pages' model goes with the person's access or
     * their company ([us.projectplanner.android.ui.session.PageSends]; known issue #1695).
     */
    private val sendScope: CoroutineScope,
    /** The saves of one page in one company, whichever model of it sent them: they go one after the other (known issue #1709). */
    private val turns: (Session, OrgSettingsSave) -> SendTurn = { _, _ -> SendTurn(sendScope) },
    /** The server's answer for a page whose model has gone, so that there is no next visit to say it on: the app says a refusal then. */
    private val late: (Session, OrgSettingsSave, OrgNote) -> Unit = { _, _, _ -> },
) {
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

    private val companyFollower = companyDetailsFollower()
    private val payRunsFollower = paymentRunsFollower()
    private val followers = listOf(companyFollower) + draftFollowers(payRunsFollower)

    /** Bumped by [discard]: a save that ends after it brings back no draft and no note. */
    private var discards = 0
    private var gateJob: Job? = null

    fun open(session: Session) {
        if (this.session != null) return
        this.session = session
        askChoices(session)
        // "At a glance" needs the organisation's zone: asked again once the session is known.
        refreshReminder()
        // A day picked before Android closed the app ([reopen]): its calendar starts where it did.
        if (mutable.value.hoursFrom.isNotBlank()) openSchedule()
        gateJob = scope.launch { saves.online.collect { online -> askGates(online) } }
    }

    /** Who may edit and the choices offered; an answer already here stays. */
    private fun askChoices(session: Session) {
        scope.launch {
            val may = saves.mayEdit(session)
            val currencies = saves.currencyChoices()
            val payChoices = saves.payRunChoices()
            val logoWords = saves.logoCopy()
            val cutOffTimes = saves.cutOffTimes()
            mutable.update {
                it.copy(
                    mayEdit = may ?: it.mayEdit, currencies = currencies ?: it.currencies, payChoices = payChoices ?: it.payChoices,
                    logoWords = logoWords ?: it.logoWords, logoWordsUnanswered = logoWords == null && it.logoWords == null,
                    cutOffTimes = cutOffTimes ?: it.cutOffTimes,
                )
            }
        }
    }

    private suspend fun askGates(online: Boolean) {
        val gates = OrgSettingsSave.entries.associateWith { saves.saveGate(it, online) }
        // The connection changed meanwhile: its own question answers.
        if (saves.online.value == online) mutable.update { it.copy(gates = gates) }
    }

    /** The server's values changed ([OrganisationSettings.edit]). Clean pages follow them, and so does what a draft left as it was ([DraftFollower]). */
    fun baseChanged(edit: OrgSettingsEditBase?) {
        if (edit == base) return
        base = edit
        if (edit != null) mutable.value = followers.fold(mutable.value) { now, page -> page.baseChanged(now, edit) }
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
        leftRunModes.clear()
        // The details while their address is looked up: nothing is written yet, and nothing will be.
        detailsJob?.cancel()
        // The logo: a pick still being made, or an upload not yet handed to Firestore, stops here and writes nothing.
        pickJob?.cancel()
        logoJob?.cancel()
        (mutable.value.logo as? CompanyLogoChange.Upload)?.source?.file?.delete()
        mutable.update {
            val waiting = it.notes.filterValues { note -> note is OrgNote.WaitingForServer }
            OrgEditState(
                mayEdit = it.mayEdit, gates = it.gates, currencies = it.currencies, payChoices = it.payChoices, logoWords = it.logoWords, logoWordsUnanswered = it.logoWordsUnanswered, cutOffTimes = it.cutOffTimes,
                saving = if (waiting.isEmpty()) null else it.saving, notes = waiting, hoursSaves = it.hoursSaves,
            )
        }
        followers.forEach { it.cleared(mutable.value, base) }
        refreshCompanyChoices()
        refreshHoursPreview()
        refreshReminder()
        refreshWarningsPreview()
    }

    private fun clearNote(page: OrgSettingsSave) = mutable.update { it.copy(notes = it.notes - page) }

    /** [page]'s draft [changed] by hand, or put back to what the page was opened with ([DraftFollower.edited]). */
    private fun edited(page: OrgSettingsSave, reminder: Boolean = false, changed: OrgEditState.() -> OrgEditState) {
        val before = mutable.value
        mutable.value = followers.first { it.page == page }.edited(before, before.changed().copy(notes = before.notes - page), base, reminder)
    }

    // MARK: Company details

    fun company(draft: CompanyDraft) {
        edited(OrgSettingsSave.Company) { copy(company = draft) }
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
            if (now.postcode != text || shown == text) return@launch
            mutable.update { it.copy(postcodeShown = text to shown) }
            company(now.copy(postcode = shown))
        }
    }

    /**
     * The abbreviation as typed, then as the rulebook's `normalizeDocumentAbbreviation` stores it: letters and digits,
     * upper case, 3 at most (iOS `handleAbbreviationTyping`). Without an answer the field keeps what was typed.
     */
    fun companyAbbreviation(text: String) {
        val start = currentCompany() ?: return
        company(start.copy(abbreviation = text))
        scope.launch {
            val input = saves.abbreviationInput(text) ?: return@launch
            val now = currentCompany() ?: return@launch
            if (now.abbreviation != text || input.shown == text) return@launch
            mutable.update { it.copy(abbreviationShown = text to input.shown) }
            company(now.copy(abbreviation = input.shown))
            if (input.cutShort) mutable.update { it.copy(abbreviationLimits = it.abbreviationLimits + 1) }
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

    /** Company details as the page keeps them for when Android closes the app behind a logo's picker (known issue #810). */
    @Serializable
    private data class FilledCompany(
        val draft: CompanyDraft?,
        /** What [draft] was started from: the parts nobody changed go on following the server ([DraftFollower]). */
        val from: CompanyDraft?,
        val logo: FilledFile?,
        val logoType: String,
        val logoRemoved: Boolean,
    )

    /** Company details changed and not saved, for `KeepFilledForm`; null while there is nothing, and while a page is saved. */
    fun filledCompany(): String? {
        val now = mutable.value
        if (now.saving != null || (now.company == null && now.logo == null)) return null
        val logo = now.logo as? CompanyLogoChange.Upload
        return FilledCompany(now.company, companyFollower.from, logo?.let { FilledFile.of(it.source) }, logo?.contentType.orEmpty(), now.logo == CompanyLogoChange.Remove).asFilled()
    }

    /** [filledCompany] back after Android closed the app; a logo whose copy is gone from the phone is left out, and said. Changes already here stay. */
    fun reopenCompany(filled: String) {
        val before = readFilled<FilledCompany>(filled) ?: return
        val now = mutable.value
        if (now.saving != null || now.company != null || now.logo != null) return
        val logo = if (before.logoRemoved) CompanyLogoChange.Remove else before.logo?.source()?.let { CompanyLogoChange.Upload(it, before.logoType) }
        if (before.draft != null) companyFollower.startedFrom(before.from)
        val gone = LogoProblem.Unreadable.takeIf { before.logo != null && logo == null }
        mutable.update { it.copy(company = before.draft, logo = logo, logoProblem = gone) }
        base?.let { b -> mutable.update { companyFollower.baseChanged(it, b) } }
        refreshCompanyChoices()
    }

    /** Any other page's changes as it keeps them for when Android closes the app behind another one (known issue #1742). */
    @Serializable
    private data class FilledPage(
        val of: FilledFor,
        val page: OrgSettingsSave,
        val draft: KeptDraft? = null,
        /** Schedule options: the item typed and not added yet. */
        val newItem: String = "",
        /** Payment runs: [leftRunModes]. */
        val leftRunModes: Map<String, PayRunsDraft> = emptyMap(),
        val hours: JsonObject? = null,
        val hoursFrom: String = "",
        /** [hoursBase], of the organisation only its working hours' own fields: what `payrollTimePolicySaveConflict` compares. */
        val hoursOrganization: JsonObject? = null,
        val hoursPolicy: JsonObject? = null,
    )

    /** What is changed on [page] and not saved, for `KeepFilledForm`; null while nothing is, and while a page is saved. Company details: [filledCompany]. */
    fun filled(session: Session, page: OrgSettingsSave): String? {
        val now = mutable.value
        if (now.saving != null) return null
        val of = FilledFor.of(session)
        val kept = when (page) {
            OrgSettingsSave.Hours -> FilledPage(
                of, page, hours = now.hours, hoursFrom = now.hoursFrom,
                hoursOrganization = hoursBase?.first?.let { org -> JsonObject(org.filterKeys { it.startsWith(WORKING_HOURS_FIELDS) }) }, hoursPolicy = hoursBase?.second,
            )
            else -> {
                val follower = followers.first { it.page == page }
                // A choice put back leaves a draft that changes nothing.
                val draft = follower.kept(now).takeIf { base == null || now.dirty(page, base) }
                val modes = if (page == OrgSettingsSave.PayRuns && draft != null) leftRunModes.toMap() else emptyMap()
                FilledPage(of, page, draft, newItem = if (page == OrgSettingsSave.Schedule) now.newItem else "", leftRunModes = modes)
            }
        }
        return kept.takeIf { it != FilledPage(of, page) }?.asFilled()
    }

    /** [filled] back after Android closed the app, to the same person in the same company. Changes already on the page stay; nothing is saved. */
    fun reopen(session: Session, page: OrgSettingsSave, filled: String) {
        val before = readFilled<FilledPage>(filled)?.takeIf { it.of == FilledFor.of(session) && it.page == page } ?: return
        if (filled(session, page) != null || mutable.value.saving != null) return
        val organization = before.hoursOrganization
        val policy = before.hoursPolicy
        if (before.hours != null && organization != null && policy != null) {
            hoursBase = organization to policy
            mutable.update { it.copy(hours = before.hours) }
        }
        mutable.update { it.copy(hoursFrom = before.hoursFrom.ifBlank { it.hoursFrom }, newItem = before.newItem.ifBlank { it.newItem }) }
        leftRunModes += before.leftRunModes
        if (before.draft != null) mutable.value = followers.first { it.page == page }.broughtBack(mutable.value, before.draft, base)
        if (before.hoursFrom.isNotBlank()) openSchedule()
        refreshHoursPreview()
        refreshReminder()
        refreshWarningsPreview()
    }

    private var pickJob: Job? = null
    private var logoJob: Deferred<SettingsSave>? = null

    /** The last save of Company details, which needs the picked logo until it is over. */
    private var companySave: Job? = null

    /** The company's details while their address is looked up; null once the write is handed to Firestore. */
    private var detailsJob: Deferred<SettingsSave>? = null

    /** The save under way waits for the server with its details, and its logo goes up only after that ([thenLogo]). */
    private var logoToCome = false

    /**
     * A logo was picked (iOS `PhotosPicker` / `fileImporter`). [copy] copies it into the app's cache (null: it could not
     * be read). Save waits ([OrgEditState.logoChecking]) until it is ready:
     *
     * 1. a photo: `photoPrepareRefusal` and the type read from its bytes ([OrgSettingsSaves.logoPhotoCheck]), then the
     *    phone's redraw ([LogoRedraw]: no EXIF or GPS, at most 2560 px, JPEG kept or PNG); the picked copy is deleted;
     * 2. the file to upload (the redraw, or a PDF as picked, claimed `application/pdf` as iOS does) is checked with
 *    `uploadAllowed('company_logo')`;
     * 3. allowed, it is kept until Save; refused, the rulebook's words show under the card (iOS `errorMessage`).
     *
     * A new pick replaces one still being made; Discard stops it. Every copy it made and does not keep is deleted.
     */
    fun pickLogo(copy: suspend () -> UploadSource?) {
        if (mutable.value.saving != null) return
        pickJob?.cancel()
        mutable.update { it.copy(logoChecking = true, logoProblem = null, notes = it.notes - OrgSettingsSave.Company) }
        pickJob = scope.launch {
            val made = mutableListOf<File>()
            var kept: File? = null
            try {
                val outcome = preparePick(copy, made)
                ensureActive()
                val replaced = (mutable.value.logo as? CompanyLogoChange.Upload)?.source?.file
                when (outcome) {
                    is PickOutcome.Keep -> {
                        kept = outcome.change.source.file
                        mutable.update { it.copy(logo = outcome.change, logoChecking = false) }
                        if (replaced != kept) replaced?.delete()
                    }
                    is PickOutcome.Problem -> mutable.update { it.copy(logoChecking = false, logoProblem = outcome.problem) }
                }
            } finally {
                made.filter { it != kept }.forEach { it.delete() }
            }
        }
    }

    private sealed interface PickOutcome {
        data class Keep(val change: CompanyLogoChange.Upload) : PickOutcome
        data class Problem(val problem: LogoProblem) : PickOutcome
    }

    /** The change to keep or why not. Adds every file it makes to [made]. */
    private suspend fun preparePick(copy: suspend () -> UploadSource?, made: MutableList<File>): PickOutcome {
        fun problem(p: LogoProblem) = PickOutcome.Problem(p)
        val picked = copy() ?: return problem(LogoProblem.Unreadable)
        made += picked.file
        // From Files it is claimed a PDF, as iOS claims it (`fileImporter(allowedContentTypes: [.pdf])`, then
        // `contentType: "application/pdf"`): the rulebook's byte check (`uploadAllowed`) then refuses anything else
        // (`content_mismatch`), so a photo picked there is never uploaded as picked, location and all.
        val source = if (!picked.photo) picked.copy(declaredType = LOGO_PDF_TYPE) else {
            val ready = when (val c = saves.logoPhotoCheck(picked.file)) {
                is LogoPhotoCheck.Ready -> c
                is LogoPhotoCheck.Refused -> return problem(LogoProblem.Words(c.message))
                LogoPhotoCheck.RulesUnavailable -> return problem(LogoProblem.RulesUnavailable)
            }
            when (val r = logoRedraw.redraw(picked.file, ready.sourceType, ready.maxBytes)) {
                is LogoRedrawResult.Ready -> r.source.also { made += it.file }
                LogoRedrawResult.TooLarge -> return problem(saves.logoTooLarge()?.let { LogoProblem.Words(it) } ?: LogoProblem.RulesUnavailable)
                LogoRedrawResult.Failed -> return problem(LogoProblem.NotDrawn)
            }
        }
        return when (val checked = saves.checkLogo(source)) {
            is UploadCheckResult.Allowed -> PickOutcome.Keep(CompanyLogoChange.Upload(source, checked.contentType))
            is UploadCheckResult.Refused -> problem(LogoProblem.Words(checked.message))
            UploadCheckResult.RulesUnavailable -> problem(LogoProblem.RulesUnavailable)
        }
    }

    /** The view model is gone: a pick still being made stops, and the kept copy is deleted; one being saved, once that save is over ([launchSave]). */
    fun release() {
        pickJob?.cancel()
        if (companySave?.isActive != true) dropLogo()
    }

    private fun dropLogo() {
        logoJob?.cancel()
        (mutable.value.logo as? CompanyLogoChange.Upload)?.source?.file?.delete()
    }

    /** Clear selection (web): the picked file goes and the saved logo is back, with nothing of it left to save. */
    fun clearPickedLogo() {
        val picked = mutable.value.logo as? CompanyLogoChange.Upload ?: return
        if (mutable.value.saving != null) return
        picked.source.file.delete()
        mutable.update { it.copy(logo = null, logoProblem = null, notes = it.notes - OrgSettingsSave.Company) }
    }

    /** Remove logo (iOS: the picks are dropped and `logoRemoved`), saved with Save. */
    fun removeLogo() {
        if (mutable.value.saving != null) return
        pickJob?.cancel()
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

    fun currency(code: String) = edited(OrgSettingsSave.Currency) { copy(currency = code) }

    fun currentCurrency(): String? = mutable.value.currency ?: base?.currencyCode

    // MARK: Working hours

    fun currentHours(): JsonObject? = mutable.value.hours ?: base?.policy

    /** One field of the policy changed ([path] inside it, e.g. `saturday`, `definedWindowStart`). */
    fun hoursField(path: List<String>, value: JsonElement) = hoursFields(listOf(path to value))

    /** Several fields as one change. */
    private fun hoursFields(changed: List<Pair<List<String>, JsonElement>>) {
        val b = base ?: return
        val now = currentHours() ?: return
        if (mutable.value.hours == null) hoursBase = b.organization to b.policy
        // Back to how they were: nothing is changed, so the page follows the server again.
        val next = changed.fold(now) { policy, (path, value) -> policy.with(path, value) }.takeIf { it != hoursBase?.second }
        if (next == null) hoursBase = null
        mutable.update { it.copy(hours = next, notes = it.notes - OrgSettingsSave.Hours) }
        refreshHoursPreview()
    }

    /**
     * "Same setup as Saturday". On: Sunday takes Saturday's rules, lunch break included (RULEBOOK §4.3, 1.19.0; iOS
     * `draft.sunday = draft.saturday`), so it still has them when the switch goes off again.
     */
    fun sundaySameAsSaturday(on: Boolean) {
        val same = JsonPrimitive(on)
        val saturday = (currentHours()?.get("saturday") as? JsonObject)?.takeIf { on }
        if (saturday == null) hoursField(listOf("sunday", "sameAsSaturday"), same)
        else hoursField(listOf("sunday"), JsonObject(saturday + ("sameAsSaturday" to same)))
    }

    /** "Same as Monday–Friday" on [day] (`saturday` / `sunday`), as the rulebook stores it. */
    fun weekendSameAsWeekday(day: String, on: Boolean) = weekendChange(day) { saves.weekendSameAsWeekday(it, on) }

    /** + or − on [day]'s "Counts as". */
    fun weekendCountsAsStep(day: String, up: Boolean) = weekendChange(day) { saves.weekendCountsAsStepped(it, day, up) }

    /** One at a time, each from the draft as the last one left it, so two quick presses are two steps. */
    private val weekendChanges = Mutex()

    private fun weekendChange(day: String, fields: suspend (JsonObject) -> Map<String, JsonElement>?) {
        val generation = discards
        scope.launch {
            weekendChanges.withLock {
                val changed = fields(currentHours() ?: return@launch) ?: return@launch
                // Discarded, or a save began, while the rulebook answered: the press is dropped.
                if (generation != discards || mutable.value.saving != null) return@launch
                hoursFields(changed.map { (name, value) -> listOf(day, name) to value })
            }
        }
    }

    /** "Schedule for a later date" was opened: it starts on the first day a change may start (iOS `firstSchedulableDay`). */
    fun openSchedule() {
        val s = session ?: return
        scope.launch {
            val first = saves.firstScheduleDay(s) ?: return@launch
            mutable.update { it.copy(firstScheduleDay = first, hoursFrom = it.hoursFrom.ifBlank { first }) }
        }
    }

    fun hoursFrom(text: String) = mutable.update { it.copy(hoursFrom = text, notes = it.notes - OrgSettingsSave.Hours) }

    /** Try again: what had no answer on the page shown is asked again, and only that. */
    fun askAgain() {
        val s = session ?: return
        val now = mutable.value
        if (now.hoursUnanswered || now.hoursPreview?.let { it.countsAs.size < WEEKEND_DAYS } == true) refreshHoursPreview()
        if (now.mayEdit == null || now.payChoices == null || now.currencies == null || now.cutOffTimes == null || now.logoWords == null) askChoices(s)
        if (now.payRunGlance == PayRunGlance.RulesUnavailable || now.payRunCheck == PayRunCheck.RulesUnavailable ||
            now.payRunStrip == PayRunStrip.RulesUnavailable || now.deadlines?.let { it.value == null } == true) refreshReminder()
        if (now.gates.values.any { it == ActionGate.RulesUnavailable }) scope.launch { askGates(saves.online.value) }
    }

    private fun refreshHoursPreview() {
        val s = session ?: return
        val policy = currentHours() ?: return
        val loaded = hoursBase?.second ?: base?.policy ?: return
        scope.launch {
            val preview = saves.hoursPreview(policy, loaded, s.timeZone)
            if (currentHours() == policy) mutable.update { it.copy(hoursPreview = preview, hoursUnanswered = preview == null) }
        }
    }

    // MARK: Schedule options

    fun currentSchedule(): ScheduleOptionsDraft? = mutable.value.schedule ?: base?.scheduleOptions

    fun schedule(draft: ScheduleOptionsDraft) = edited(OrgSettingsSave.Schedule) { copy(schedule = draft) }

    fun newItem(text: String) = mutable.update { it.copy(newItem = text) }

    /**
     * Add: the typed item, switched on, then the list as `scheduleOptionsWriteFields` will write it (trimmed, de-duplicated;
     * one already there keeps its own switch). What is changed while the rulebook answers stays: it is asked again with
     * the page as it then is. No answer: the page says so, since the pop-up has closed.
     */
    fun addItem() {
        currentSchedule() ?: return
        val text = mutable.value.newItem
        if (text.isBlank()) return
        // iOS `addCustomItem`: `customItems.sort()` once the new one is in.
        mutable.update { it.copy(newItem = "") }
        val generation = discards
        scope.launch {
            // What a save that began meanwhile wrote, until the organisation's own copy moves on from what it was then: from
            // there it has what somebody else saved too.
            var written: ScheduleOptionsDraft? = null
            var storedThen: ScheduleOptionsDraft? = null
            fun page() = mutable.value.schedule ?: written?.takeIf { base?.scheduleOptions == storedThen } ?: currentSchedule()
            while (true) {
                val now = page() ?: return@launch
                val added = now.copy(customItems = (now.customItems + text.trim()).sorted(), customItemEnabled = mapOf(text.trim() to true) + now.customItemEnabled)
                val cleaned = saves.cleanedScheduleOptions(added)
                // Discarded while the rulebook answered: the item is dropped.
                if (generation != discards) return@launch
                // A save began meanwhile: the item joins the page as the save leaves it, still to be saved.
                if (mutable.value.saving != null) {
                    written = page()
                    storedThen = base?.scheduleOptions
                    mutable.first { it.saving == null }
                    continue
                }
                if (cleaned == null) {
                    mutable.update { it.copy(notes = it.notes + (OrgSettingsSave.Schedule to OrgNote.RulesUnavailable)) }
                    return@launch
                }
                if (page() != now) continue
                schedule(cleaned)
                return@launch
            }
        }
    }

    fun removeItem(item: String) {
        val now = currentSchedule() ?: return
        schedule(now.copy(customItems = now.customItems - item, customItemEnabled = now.customItemEnabled - item))
    }

    // MARK: Cut-off

    fun currentCutOff(): CutOffDraft? = mutable.value.cutOff ?: base?.cutOff

    fun cutOff(draft: CutOffDraft) = edited(OrgSettingsSave.CutOff) { copy(cutOff = draft) }

    // MARK: Annual leave

    fun currentLeave(): LeaveDefaultsDraft? = mutable.value.leave ?: base?.leave?.draft

    fun leave(draft: LeaveDefaultsDraft) = edited(OrgSettingsSave.Leave) { copy(leave = draft) }

    /** "Starts" chose a month: the end follows, so the leave year stays 12 months (`leaveYearEndMonth`). */
    fun leaveStart(month: Int) = moveLeaveYear { saves.withLeaveStart(it, month) }

    /** "Ends" chose a month: the start follows (`leaveYearStartMonth`). */
    fun leaveEnd(month: Int) = moveLeaveYear { saves.withLeaveEnd(it, month) }

    /** No answer: the months stay and the page says "Couldn't load the rules — try again". */
    private fun moveLeaveYear(move: suspend (LeaveDefaultsDraft) -> LeaveDefaultsDraft?) {
        if (mutable.value.saving != null) return
        val now = currentLeave() ?: return
        scope.launch {
            val moved = move(now)
            if (moved == null) {
                mutable.update { it.copy(notes = it.notes + (OrgSettingsSave.Leave to OrgNote.RulesUnavailable)) }
                return@launch
            }
            // What was typed meanwhile stays: only the months are the answer's.
            currentLeave()?.let { leave(it.copy(startMonth = moved.startMonth, endMonth = moved.endMonth)) }
        }
    }

    // MARK: Payment runs

    fun currentPayRuns(): PayRunsDraft? = mutable.value.payRuns ?: base?.payRuns

    /**
     * The payment runs draft changed. The run mode and its payment date setting stay as the draft has them: only
     * [payRunMode] changes them together, through the rulebook, and [payDateMode] the second one, as the person picks it.
     */
    fun payRuns(draft: PayRunsDraft) {
        val current = currentPayRuns() ?: return
        val kept = draft.copy(runMode = current.runMode, payDateMode = current.payDateMode)
        edited(OrgSettingsSave.PayRuns) { copy(payRuns = kept) }
        refreshReminder()
    }

    /** The unsaved choices as each run mode was last left, for its timesheet reminders ([withRemindersLeft]). */
    private val leftRunModes = mutableMapOf<String, PayRunsDraft>()

    /**
     * The other run mode's reminder rows take the place of this one's while they are changed, so a mode chosen again has its own
     * back, as they were left: `paymentRunSettingsAfterModeChange` means switching back to lose nothing. Not when the payday
     * they follow is another one by now, nor once the choices were saved or discarded.
     */
    private fun PayRunsDraft.withRemindersLeft(): PayRunsDraft {
        val left = leftRunModes[runMode] ?: return this
        val samePayday = if (runMode == RUN_RECURRING) left.recurringPayDay == recurringPayDay else left.paymentDates.map(String::trim) == paymentDates.map(String::trim)
        return if (samePayday) copy(timesheetSubmission = left.timesheetSubmission) else this
    }

    /**
     * "How you run pay" chose [mode] (iOS `paymentRunModeButton`): the draft as `paymentRunSettingsAfterModeChange`
     * leaves it (1.146.0, P116). No answer: the draft stays and the page says "Couldn't load the rules — try again".
     */
    fun payRunMode(mode: String) {
        if (mutable.value.saving != null) return
        val now = currentPayRuns() ?: return
        if (mode == now.runMode) return
        scope.launch {
            val switched = saves.withRunMode(now, mode)?.withRemindersLeft()
            val current = currentPayRuns()
            if (current?.runs != now.runs) return@launch
            if (switched == null) {
                mutable.update { it.copy(notes = it.notes + (OrgSettingsSave.PayRuns to OrgNote.RulesUnavailable)) }
                return@launch
            }
            leftRunModes[now.runMode] = now
            edited(OrgSettingsSave.PayRuns) { copy(payRuns = followPayRuns(switched, now, current)) }
            refreshReminder()
        }
    }

    /** Step 3's two ways to set the payment date (iOS `dateModeButton`, web's `paymentDateMode` choice): [mode] as picked. */
    fun payDateMode(mode: String) {
        if (mutable.value.saving != null) return
        val now = currentPayRuns() ?: return
        if (mode == now.payDateMode) return
        edited(OrgSettingsSave.PayRuns) { copy(payRuns = now.copy(payDateMode = mode)) }
        refreshReminder()
    }

    fun paymentDate(index: Int, text: String) {
        val now = currentPayRuns() ?: return
        val typed = now.copy(paymentDates = now.paymentDates.toMutableList().also { while (it.size <= index) it += ""; it[index] = text })
        payDayChanged(now, typed, index, { it.paymentDates.getOrNull(index) }) { saves.withPaymentDate(it, index, text) }
    }

    fun recurringPayDay(weekday: String) {
        val now = currentPayRuns() ?: return
        payDayChanged(now, now.copy(recurringPayDay = weekday), 0, { it.recurringPayDay }) { saves.withRecurringPayDay(it, weekday) }
    }

    /** The runs as [typed], then as the rulebook moves reminder [row] along ([move]): dropped once they are others; what else changed meanwhile stays. */
    private fun payDayChanged(now: PayRunsDraft, typed: PayRunsDraft, row: Int, day: (PayRunsDraft) -> String?, move: suspend (PayRunsDraft) -> PayRunsDraft) {
        payRuns(typed)
        scope.launch {
            val moved = move(now)
            val current = mutable.value.payRuns ?: return@launch
            if (current.runs != typed.runs) return@launch
            payRuns(followPayRuns(moved, typed, current))
            reminderAlongFromSaved(row, day(typed), day, move)
        }
    }

    /**
     * A payment day put back while a colleague saved another is a change of what is saved now ([Tapped]), so reminder [row] goes
     * along with it from what is saved now, unless it was chosen here. Left as opened it would read as no change, and Save would
     * leave the colleague's reminder beside the day put back.
     */
    private suspend fun reminderAlongFromSaved(row: Int, chosen: String?, day: (PayRunsDraft) -> String?, move: suspend (PayRunsDraft) -> PayRunsDraft) {
        while (true) {
            val saved = base?.payRuns ?: return
            val opened = payRunsFollower.from ?: return
            val draft = mutable.value.payRuns ?: return
            val theirs = saved.timesheetSubmission.getOrNull(row) ?: return
            val untouched = opened.timesheetSubmission.getOrNull(row)
            if (day(draft) != chosen || day(draft) == day(opened) || draft.timesheetSubmission.getOrNull(row) != untouched || theirs == untouched) return
            val along = move(saved).timesheetSubmission.getOrNull(row) ?: return
            // Something changed meanwhile: asked again for what is there now.
            val now = mutable.value.payRuns ?: return
            if (now.runs != draft.runs || payRunsFollower.from != opened || base?.payRuns != saved) continue
            fun PayRunsDraft.withRow(reminder: JsonElement) = copy(timesheetSubmission = JsonArray(timesheetSubmission.mapIndexed { i, r -> if (i == row) reminder else r }))
            payRunsFollower.startedFrom(opened.withRow(theirs))
            payRuns(now.withRow(along))
            return
        }
    }

    /** Timesheet reminder [index]: a day or time was chosen, so the row is the admin's own from now on (iOS `customiseTimesheet`). */
    fun deadline(index: Int, edit: SheetDeadlineEdit) = moveDeadlines { saves.withDeadline(it, index, edit) }

    /** "Reset to payment-day defaults" (iOS `resetTimesheet`). */
    fun deadlineReset(index: Int) = moveDeadlines { saves.withDeadlineReset(it, index) }

    private fun moveDeadlines(move: suspend (PayRunsDraft) -> PayRunsDraft?) {
        if (mutable.value.saving != null) return
        val now = currentPayRuns() ?: return
        scope.launch {
            val moved = move(now)
            // The run mode was switched meanwhile: the answer's rows are the old mode's, so they are dropped.
            if (currentPayRuns()?.runMode != now.runMode) return@launch
            if (moved == null) {
                mutable.update { it.copy(notes = it.notes + (OrgSettingsSave.PayRuns to OrgNote.RulesUnavailable)) }
                return@launch
            }
            // What was typed meanwhile stays: only the rows are the answer's.
            val current = currentPayRuns() ?: return@launch
            edited(OrgSettingsSave.PayRuns, reminder = true) { copy(payRuns = current.copy(timesheetSubmission = moved.timesheetSubmission)) }
            refreshReminder()
        }
    }

    /** The payment runs page's answers for the draft: the reminder line, the month strip, "At a glance" and what stops a save. */
    private fun refreshReminder() {
        val draft = currentPayRuns() ?: return
        val days = draft.reminderDays
        scope.launch {
            val line = saves.reminderSummary(days)
            if (currentPayRuns()?.reminderDays == days) mutable.update { it.copy(reminderSummary = line) }
        }
        scope.launch {
            val rows = Answered(saves.deadlineRows(draft))
            if (currentPayRuns() == draft) mutable.update { it.copy(deadlines = rows) }
        }
        // iOS `inlineValidationError`: only once the payment runs differ from the saved ones (its PAYE pick is kept apart).
        val saved = base?.payRuns
        if (saved == null || draft.copy(payePayday = saved.payePayday) == saved) mutable.update { it.copy(payRunCheck = null) }
        else scope.launch {
            val check = when (val answer = saves.payRunCheck(draft)) {
                null -> PayRunCheck.RulesUnavailable
                else -> answer.value?.let { PayRunCheck.Refused(it) }
            }
            if (currentPayRuns() == draft) mutable.update { it.copy(payRunCheck = check) }
        }
        scope.launch {
            val strip = when (val answer = saves.payRunCoverage(draft)) {
                null -> PayRunStrip.RulesUnavailable
                else -> answer.value?.let { PayRunStrip.Days(it) }
            }
            if (currentPayRuns() == draft) mutable.update { it.copy(payRunStrip = strip) }
        }
        val zone = session?.timeZone ?: return
        scope.launch {
            // iOS `glanceLines`: how the unsaved choices read, then `currentRunLine` (`activePaymentRunSummary`, the organisation's zone).
            val lines = saves.payRunGlanceLines(draft)
            val weekly = draft.runMode == RUN_RECURRING
            val week = if (weekly) saves.payRunWeek(draft) else null
            val current = saves.payRunCurrent(draft, zone)
            val glance = if (lines == null || current == null || (weekly && week == null)) PayRunGlance.RulesUnavailable
            else current.value?.let { PayRunGlance.Current(it, lines) } ?: PayRunGlance.NotConfigured
            if (currentPayRuns() == draft) mutable.update { it.copy(payRunGlance = glance, payRunWeek = week) }
        }
    }

    // MARK: Warnings

    fun currentWarnings(): WarningsDraft? = mutable.value.warnings ?: base?.warnings

    /** The warnings draft changed; the scan window and weekend hours are asked again. */
    fun warnings(draft: WarningsDraft) {
        base?.warnings ?: return
        edited(OrgSettingsSave.Warnings) { copy(warnings = draft) }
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
        // The same people as when the page was opened: the order they are ticked in again is no change.
        val opened = opened<WarningsDraft>(OrgSettingsSave.Warnings)?.excluded?.takeIf { it.toSet() == ids.toSet() }
        warnings(now.copy(excluded = opened ?: ids))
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

    /** What [page] showed before anything still unsaved was changed on it: only what differs from it is saved (`settingsWithMyChanges`). */
    private inline fun <reified T> opened(page: OrgSettingsSave): T? = followers.firstOrNull { it.page == page }?.from as? T

    /** A draft on [page] that is not saved, as it is now, the page drawn or not (`UnsavedLeaveGuard`). */
    fun unsaved(page: OrgSettingsSave): Boolean = mutable.value.dirty(page, base)

    /** Save on [page] (for Working hours: apply from today). */
    fun save(page: OrgSettingsSave) {
        val s = session ?: return
        val b = base ?: return
        val st = mutable.value
        if (st.saving != null || !st.dirty(page, b)) return
        when (page) {
            OrgSettingsSave.Company -> {
                // A logo still being copied or checked: Save waits for it (the bar is off meanwhile).
                if (st.logoChecking) return
                val draft = st.company?.takeIf { it != b.company }
                val logo = st.logo
                val opened = opened<CompanyDraft>(page)
                val generation = discards
                launchSave(page) {
                    // iOS `CompanyDetailsEditView.save`: the details first, then the logo.
                    val details = if (draft != null) detailsStep(s, b.companyDetails, draft, opened, generation) else SettingsSave.NothingToSave
                    if (logo == null) details else thenLogo(details) { fallback ->
                        if (draft != null) detailsSaved(generation)
                        logoStep(s, logo, generation, fallback)
                    }
                }
            }
            OrgSettingsSave.Currency -> launchSave(page) { saves.saveCurrency(s, st.currency!!) }
            OrgSettingsSave.Hours -> {
                val (org, loaded) = hoursBase ?: (b.organization to b.policy)
                launchSave(page) { saves.applyHoursNow(s, org, loaded, st.hours!!) }
            }
            OrgSettingsSave.Schedule -> opened<ScheduleOptionsDraft>(page).let { opened -> launchSave(page) { saves.saveScheduleOptions(s, st.schedule!!, opened) } }
            OrgSettingsSave.CutOff -> opened<CutOffDraft>(page).let { opened -> launchSave(page) { saves.saveCutOff(s, b.cutOffClock, st.cutOff!!, opened) } }
            OrgSettingsSave.PayRuns -> {
                val stored = b.payRuns!!
                val draft = st.payRuns!!
                val opened = opened<PayRunsDraft>(page)
                launchSave(page) {
                    saves.savePayRuns(s, draft, opened, reminderChanged = draft.reminderDays != stored.reminderDays, payeChanged = draft.payePayday != stored.payePayday)
                }
            }
            OrgSettingsSave.Warnings -> opened<WarningsDraft>(page).let { opened -> launchSave(page) { saves.saveWarnings(s, st.warnings!!, opened) } }
            OrgSettingsSave.Leave -> opened<LeaveDefaultsDraft>(page).let { opened -> launchSave(page) { saves.saveLeaveDefaults(s, st.leave!!, opened) } }
        }
    }

    /**
     * The details' save, which Discard can stop while the address is looked up: discarded then, it writes nothing. [opened] is of the
     * press, as [draft] is: read once the save has its turn, what a colleague saved meanwhile would count as changed here, and go back.
     */
    private suspend fun detailsStep(session: Session, saved: JsonObject, draft: CompanyDraft, opened: CompanyDraft?, generation: Int): SettingsSave {
        if (generation != discards) return SettingsSave.NothingToSave
        return coroutineScope {
            val job = async(start = CoroutineStart.LAZY) { saves.saveCompany(session, saved, draft, opened) { detailsJob = null } }
            detailsJob = job
            try {
                job.await()
            } catch (e: CancellationException) {
                if (job.isCancelled && isActive) SettingsSave.NothingToSave else throw e
            } finally {
                if (detailsJob === job) detailsJob = null
            }
        }
    }

    /** The details are saved and only the logo is left: nothing typed counts as unsaved, so another try at the logo never writes it again. */
    private fun detailsSaved(generation: Int) {
        if (generation != discards) return
        mutable.update { it.copy(company = null) }
        followers.forEach { it.cleared(mutable.value, base) }
        refreshCompanyChoices()
    }

    /**
     * The logo after the details' answer [details]: only once they are saved (a refusal stops it, as iOS's `throw`);
     * while the details wait for the server the logo follows their late answer, so the page keeps one waiting note.
     * That answer is waited for whatever happens ([followServerAnswer]); the logo goes up only as part of the save that
     * asked for it, so not once the person has signed out.
     */
    private suspend fun thenLogo(details: SettingsSave, logo: suspend (fallback: SettingsSave) -> SettingsSave): SettingsSave {
        val saving = currentCoroutineContext().job
        return when (details) {
            SettingsSave.Saved, SettingsSave.NothingToSave -> logo(details)
            is SettingsSave.WaitingForServer -> SettingsSave.WaitingForServer(
                ServerConfirmation {
                    when (val late = details.confirmation.outcome()) {
                        SettingsSave.Saved, SettingsSave.NothingToSave -> when (val l = withContext(saving) { logo(late) }) {
                            is SettingsSave.WaitingForServer -> l.confirmation.outcome()
                            else -> l
                        }
                        else -> late
                    }
                },
            ).also { logoToCome = true }
            else -> details
        }
    }

    /**
     * The logo's save, which Discard can stop ([discard] cancels it) until its write is handed to Firestore: discarded
     * before it starts or while it runs, it writes nothing and the page gets [fallback] (the details' answer). Its
     * copy is deleted once the logo is saved.
     */
    private suspend fun logoStep(session: Session, logo: CompanyLogoChange, generation: Int, fallback: SettingsSave): SettingsSave {
        if (generation != discards) return fallback
        val file = (logo as? CompanyLogoChange.Upload)?.source?.file
        val result = coroutineScope {
            val job = async { saves.saveCompanyLogo(session, logo) }
            logoJob = job
            try {
                job.await()
            } catch (e: CancellationException) {
                if (job.isCancelled && isActive) fallback else throw e
            } finally {
                if (logoJob === job) logoJob = null
            }
        }
        return when (result) {
            SettingsSave.Saved -> result.also { file?.delete() }
            is SettingsSave.WaitingForServer -> SettingsSave.WaitingForServer(
                ServerConfirmation { result.confirmation.outcome().also { if (it == SettingsSave.Saved) file?.delete() } },
            )
            else -> result
        }
    }

    /** Schedule for a later date: the draft from [OrgEditState.hoursFrom]. A clean draft schedules today's hours as they are. */
    fun scheduleHours() {
        val s = session ?: return
        val b = base ?: return
        val st = mutable.value
        if (st.saving != null) return
        val (org, loaded) = hoursBase ?: (b.organization to b.policy)
        val policy = st.hours ?: b.policy
        launchSave(OrgSettingsSave.Hours, quietOnceLeft = true) { saves.scheduleHours(s, org, loaded, policy, st.hoursFrom.trim()) }
    }

    fun cancelScheduledHours() {
        val s = session ?: return
        val b = base ?: return
        if (mutable.value.saving != null) return
        val org = hoursBase?.first ?: b.organization
        launchSave(OrgSettingsSave.Hours, keepDraft = true) { saves.cancelScheduledHours(s, org) }
    }

    private fun launchSave(page: OrgSettingsSave, keepDraft: Boolean = false, quietOnceLeft: Boolean = false, save: suspend () -> SettingsSave) {
        val generation = discards
        val asker = session ?: return
        logoToCome = false
        mutable.update { it.copy(saving = page, notes = it.notes - page) }
        val turn = turns(asker, page)
        val earlier = turn.underWay.value
        val going = turn.begin(scope, what = null)
        val sent = sendScope.launch {
            try {
                answered(page, generation, keepDraft, quietOnceLeft, asker, going) {
                    if (itsTurn(earlier, page, generation)) save() else SettingsSave.NothingToSave
                }
            } finally {
                // The view model has gone meanwhile ([release]): no page has the picked logo any more. Not while a later save has it.
                if (!scope.isActive && (companySave?.isActive != true || companySave === coroutineContext.job)) dropLogo()
            }
        }
        going.runs(sent)
        if (page == OrgSettingsSave.Company) companySave = sent
    }

    /**
     * Waits for the [earlier] saves of [page], sent before a Discard or by the page as it was before the person's access changed: what
     * was chosen first must not be written last (known issue #1709). False when this one was discarded meanwhile: it writes nothing.
     */
    private suspend fun itsTurn(earlier: List<SendTurn.Going>, page: OrgSettingsSave, generation: Int): Boolean {
        if (earlier.isEmpty()) return true
        earlier.forEach { it.handedOver() }
        if (generation != discards) return false
        // One sent before a Discard here has just taken "Saving…" away.
        mutable.update { it.copy(saving = page) }
        return true
    }

    /** One save to its end: the answer on its page, or over the app once the pages' model has gone. */
    private suspend fun answered(
        page: OrgSettingsSave, generation: Int, keepDraft: Boolean, quietOnceLeft: Boolean, asker: Session, going: SendTurn.Going, save: suspend () -> SettingsSave,
    ) {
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
                if (!logoToCome) going.serverWait.value = ServerWaitState.WAITING
            } else {
                settle(page, generation, keepDraft, r)
            }
        }
        val waiting = result as? SettingsSave.WaitingForServer
        if (waiting == null) {
            // The model has gone with the person's access (known issues #1341, #1695). A page only left says it at its next visit.
            if (!scope.isActive) tellLate(asker, page, result)
            return
        }
        val answer = followServerAnswer(waiting.confirmation) {
            mutable.update { now ->
                if (now.notes[page] is OrgNote.WaitingForServer) now.copy(notes = now.notes + (page to OrgNote.WaitingForServer(red = true))) else now
            }
        }
        Feedback.saved(FeedbackOutcomes.orgSettings(answer))
        if (!scope.isActive || !currentCoroutineContext().isActive) return tellLate(asker, page, answer)
        settle(page, generation, keepDraft, answer, lateAnswer = true, quietOnceLeft = quietOnceLeft)
    }

    private fun tellLate(asker: Session, page: OrgSettingsSave, answer: SettingsSave) = late(asker, page, note(answer))

    /** The page's answer: Save comes back, the note shows it, a kept draft is cleared and the page's previews refreshed. */
    private fun settle(page: OrgSettingsSave, generation: Int, keepDraft: Boolean, r: SettingsSave, lateAnswer: Boolean = false, quietOnceLeft: Boolean = false) {
        mutable.update { now ->
            val kept = r == SettingsSave.Saved || r == SettingsSave.NothingToSave
            // iOS `cancelScheduledChange` ([keepDraft]) says nothing once it is cancelled: the planned change goes from the
            // page. "Working hours saved…" would be untrue, as the hours in use did not change.
            val notes = if (kept && keepDraft) now.notes - page else now.notes + (page to note(r))
            // Discarded since Save: no draft comes back. A late answer still replaces its waiting note (a late refusal
            // is shown, never only a haptic). Hours scheduled for a later date ([quietOnceLeft]) say nothing on the page
            // opened again: "New bookings will use these rules" would be untrue until that day.
            if (generation != discards) {
                return@update when {
                    !lateAnswer -> now.copy(saving = null)
                    kept && quietOnceLeft -> now.copy(saving = null, notes = now.notes - page)
                    else -> now.copy(saving = null, notes = notes)
                }
            }
            var next = now.copy(saving = null, notes = notes)
            if (kept && !keepDraft) next = next.cleared(page)
            // Not after "Cancel scheduled change", which keeps the page open (iOS `cancelScheduledChange`).
            if (kept && !keepDraft && page == OrgSettingsSave.Hours) next = next.copy(hoursSaves = next.hoursSaves + 1)
            next
        }
        if (generation == discards && (r == SettingsSave.Saved || r == SettingsSave.NothingToSave) && !keepDraft) {
            if (page == OrgSettingsSave.Hours) hoursBase = null
            if (page == OrgSettingsSave.PayRuns) leftRunModes.clear()
            followers.forEach { it.cleared(mutable.value, base) }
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
        OrgSettingsSave.Leave -> copy(leave = null)
    }

    private fun note(result: SettingsSave): OrgNote = when (result) {
        SettingsSave.Saved, SettingsSave.NothingToSave -> OrgNote.Saved
        SettingsSave.NotAllowed -> OrgNote.NotAllowed
        SettingsSave.RulesUnavailable -> OrgNote.RulesUnavailable
        is SettingsSave.Offline -> OrgNote.Failed(result.message)
        is SettingsSave.Invalid -> OrgNote.Failed(result.message)
        is SettingsSave.Failed -> if (result.code == LOGO_UPLOAD_FAILED_CODE) OrgNote.LogoFailed(result.message) else OrgNote.Failed(result.message)
        is SettingsSave.WaitingForServer -> OrgNote.WaitingForServer(red = false)
    }
}

/** How the organisation's working-hours fields are named, all of them (`parsePayrollTimePolicyState`). */
private const val WORKING_HOURS_FIELDS = "payrollTimePolicy"

/** iOS `daysStepperBox`: "Minimum 1 day · Maximum 365 days". */
internal const val MIN_DAYS = 1

/** Saturday and Sunday: each has its "counts as" box ([HoursPreview.countsAs]). */
private const val WEEKEND_DAYS = 2
internal const val MAX_DAYS = 365

/** [this] with the value at [path] replaced (a nested map is copied, never merged with another). */
internal fun JsonObject.with(path: List<String>, value: JsonElement): JsonObject {
    val key = path.first()
    if (path.size == 1) return JsonObject(this + (key to value))
    val inner = this[key] as? JsonObject ?: JsonObject(emptyMap())
    return JsonObject(this + (key to inner.with(path.drop(1), value)))
}

/** "At a glance" on the payment runs page (iOS `currentRunLine`): the rulebook's current run for the draft. */
sealed interface PayRunGlance {
    /** `activePaymentRunSummary(...).label`, under a line for each run ([lines], `paymentRunGlanceLines`). */
    data class Current(val label: String, val lines: List<String> = emptyList()) : PayRunGlance
    /** `notConfigured`: the draft has no payment runs. */
    data object NotConfigured : PayRunGlance
    /** No answer: "Couldn't load the rules — try again". */
    data object RulesUnavailable : PayRunGlance
}

/** The month strip under the two date ranges (iOS `PaymentRunMonthStrip`). */
sealed interface PayRunStrip {
    /** `paymentRunMonthCoverage` of the draft. */
    data class Days(val coverage: PaymentRunCoverage) : PayRunStrip
    /** No answer: "Couldn't load the rules — try again". */
    data object RulesUnavailable : PayRunStrip
}

/** What stops the unsaved payment runs from being saved (iOS `inlineValidationError`). */
sealed interface PayRunCheck {
    /** `validateInvoicingSettings`' sentence. */
    data class Refused(val message: String) : PayRunCheck
    /** No answer: "Couldn't load the rules — try again". */
    data object RulesUnavailable : PayRunCheck
}
