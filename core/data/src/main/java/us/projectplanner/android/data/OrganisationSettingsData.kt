package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.mapLatest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.PayrollPolicyHistoryRow
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.activePaymentRunSummary
import us.projectplanner.android.rulebook.bankHolidayCountryTitle
import us.projectplanner.android.rulebook.bankHolidayRegionsForCountry
import us.projectplanner.android.rulebook.defaultBankHolidayRegionForCountry
import us.projectplanner.android.rulebook.materialCutOffClockMinutes
import us.projectplanner.android.rulebook.normalizeBankHolidayRegionId
import us.projectplanner.android.rulebook.suggestedMaxCarryOverDays
import us.projectplanner.android.rulebook.bankHolidayRegionLabel
import us.projectplanner.android.rulebook.capitalizeTimesheetWeekday
import us.projectplanner.android.rulebook.currencyOption
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.displayOrganizationName
import us.projectplanner.android.rulebook.enabledScheduleLocations
import us.projectplanner.android.rulebook.flag
import us.projectplanner.android.rulebook.formatMaterialCutOffClock
import us.projectplanner.android.rulebook.formatMoney
import us.projectplanner.android.rulebook.formatOverviewHours
import us.projectplanner.android.rulebook.formatPayePayrunDay
import us.projectplanner.android.rulebook.lineManagerReminderSummary
import us.projectplanner.android.rulebook.monthDayOrdinal
import us.projectplanner.android.rulebook.parseAnnualLeaveDefaults
import us.projectplanner.android.rulebook.parseCompanyDetails
import us.projectplanner.android.rulebook.parseInvoicing
import us.projectplanner.android.rulebook.parseWarningDetection
import us.projectplanner.android.rulebook.payePayday
import us.projectplanner.android.rulebook.payePaydayBanner
import us.projectplanner.android.rulebook.payePaydayHelp
import us.projectplanner.android.rulebook.payePaydayPendingChange
import us.projectplanner.android.rulebook.payePayrunLabel
import us.projectplanner.android.rulebook.payePayrunPeriod
import us.projectplanner.android.rulebook.payrollPolicyHistoryRows
import us.projectplanner.android.rulebook.payrollTimePolicyTimeline
import us.projectplanner.android.rulebook.resolveMaterialCutOffClock
import us.projectplanner.android.rulebook.resolveOrganizationCurrency
import us.projectplanner.android.rulebook.CompanyLogoBox
import us.projectplanner.android.rulebook.companyLogoBox
import us.projectplanner.android.rulebook.safeExternalUrl
import us.projectplanner.android.rulebook.scheduleOptionsWriteFields
import us.projectplanner.android.rulebook.storedWarningDetection
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.weekdayDayRateNote
import us.projectplanner.android.rulebook.weekdayPaidDayPreview
import us.projectplanner.android.rulebook.weekdayPaidHours
import us.projectplanner.android.rulebook.weekendDayPreview

/** Company details (`parseCompanyDetails`). */
data class CompanyDetailsView(
    val name: String,
    val abbreviation: String?,
    val countryTitle: String,
    /** `bankHolidayRegionLabel(bankHolidayRegionId)`, null when none is stored. */
    val regionLabel: String?,
    val addressLines: List<String>,
)

/** Currency (`resolveOrganizationCurrency`, `currencyOption`, `formatMoney(1250)` as iOS's example). */
data class CurrencyView(val code: String, val title: String, val symbol: String, val example: String)

/** Working hours & overtime: today's policy (`payrollTimePolicyTimeline(...).current`) and the rulebook's previews. */
data class WorkingHoursView(
    val dayStart: String,
    val dayEnd: String,
    /** `weekdayPaidHours` in `formatOverviewHours`'s words, no unit ("8", "7.25"). */
    val paidHours: String,
    /** `weekdayPaidDayPreview(policy).line`. */
    val paidDayLine: String,
    /** `weekdayDayRateNote`. */
    val dayRateNote: String,
    val breakMinutes: Int,
    val breakPaid: Boolean,
    val weekdayMultiplier: Double,
    /** `weekendDayPreview(policy, "saturday" | "sunday").summary`. */
    val saturday: String,
    val sunday: String,
    /** A change is scheduled (`payrollTimePolicyTimeline.scheduled`); its editing is a write and comes later. */
    val scheduledFrom: String?,
    /**
     * The Working hours history (A72): `payrollPolicyHistoryRows({ state: payrollTimePolicyTimeline(...), todayKey })`,
     * newest first, for the admins' card. Null when the rulebook did not answer. Who sees it is the page's
     * (`permissionLevelOf == "admin"`, as iOS `showsHistory: isRosterAdmin`).
     */
    val history: List<PayrollPolicyHistoryRow>? = emptyList(),
)

/** Annual leave defaults (`parseAnnualLeaveDefaults`). */
data class LeaveDefaultsView(
    val daysPerYear: Double,
    val startMonth: Int,
    val endMonth: Int,
    val carriesOver: Boolean,
    val maxCarryOverDays: Double?,
    val regionLabel: String?,
)

/** Warnings (`parseWarningDetection`). */
data class WarningsView(
    /** `parseWarningDetection(...).clashLookaheadMode`: `numberOfDays`, `endOfInvoicingPeriod` or `endOfWorkingWeek`. */
    val mode: String,
    val days: Int,
    val detectClashes: Boolean,
    val includeWeekends: Boolean,
    val saturday: WeekendCoverView,
    val sunday: WeekendCoverView,
    val excludedCount: Int,
    /** `activePaymentRunSummary(...).label` for the invoicing mode, null when not configured. */
    val paymentRun: String?,
)

data class WeekendCoverView(val enabled: Boolean, val start: String?, val end: String?)

/** Material cut-off (`resolveMaterialCutOffClock`, `formatMaterialCutOffClock`). */
data class CutOffView(val on: Boolean, val time: String, val saturday: Boolean, val sunday: Boolean)

/** Payment runs & timesheets (`parseInvoicing`, `activePaymentRunSummary`, `payePayrunPeriod`). */
data class PayRunsView(
    /** `activePaymentRunSummary(...).label`, null when not configured. */
    val current: String?,
    /** `date_ranges` or `recurring_timeframe`. */
    val runMode: String,
    /** "1st – 15th" per range (`monthDayOrdinal`). */
    val ranges: List<String>,
    /** The ranges' start and end days as parsed: what the editor starts from. */
    val rangeDays: List<Pair<Int, Int>>,
    /** Recurring run start and end days ("Monday"), from `capitalizeTimesheetWeekday`. */
    val recurringStart: String,
    val recurringEnd: String,
    /** `specific_dates` or `recurring_weekday`. */
    val payDateMode: String,
    /** "20th" per payment date. */
    val paymentDates: List<String>,
    val recurringPayDay: String,
    /** `lineManagerReminderSummary`. */
    val lineManagerReminder: String,
    val noteToUsers: String,
    /** `payePayrunLabel(payePayrunPeriod(org, today))`, null when no PAYE payday is set. */
    val paye: String?,
    /** `PAYE_PAYDAY_HELP`. */
    val payeHelp: String,
    /** `payePaydayBanner` as an admin sees it while no PAYE payday is set, else null (the page's editor is an admin's). */
    val payeBanner: String? = null,
    /** [rangeDays] without the runs that have a day not set yet ([PaymentRunRange.hasDays]): the hub's "1-15 · 16-31", as iOS. */
    val listedDays: List<Pair<Int, Int>> = rangeDays,
    /** `payePaydayPendingChange`: a PAYE payday saved but not in force yet; null when none waits. */
    val payePending: PaydayPending? = null,
)

/**
 * The day of the month the PAYE payday moves to ("25th", `monthDayOrdinal`) and the day it does so ("26 Nov",
 * `formatPayePayrunDay`), both in the rulebook's words.
 */
data class PaydayPending(val day: String, val from: String)

/** The PAYE payday of [organization] that has not started on [today] (`payePaydayPendingChange`), worded. Answered(null): none waits. Null: no answer. */
internal suspend fun RulebookEngine.paydayPending(organization: JsonObject, today: String): Answered<PaydayPending>? {
    val change = (payePaydayPendingChange(organization, today) ?: return null).value ?: return Answered(null)
    val day = monthDayOrdinal(JsonPrimitive(change.day))?.ifBlank { null } ?: return null
    return Answered(PaydayPending(day, formatPayePayrunDay(change.fromDayKey) ?: return null))
}

/** One run of `parseInvoicing`'s `paymentRunDateRanges`: its days, "1st – 15th", and whether the rulebook has words for both. */
internal data class PaymentRunRange(val days: Pair<Int, Int>, val words: String, val hasDays: Boolean)

/** The runs of [invoicing], each day worded by `monthDayOrdinal`, which is blank for a day not set yet. Null: no answer. */
internal suspend fun RulebookEngine.paymentRunRanges(invoicing: JsonObject): List<PaymentRunRange>? {
    val stored = invoicing["paymentRunDateRanges"] as? JsonArray ?: return null
    return stored.map { range ->
        val run = range as? JsonObject ?: return null
        val start = run["startDay"] ?: return null
        val end = run["endDay"] ?: return null
        val startWords = monthDayOrdinal(start) ?: return null
        val endWords = monthDayOrdinal(end) ?: return null
        val (first, last) = listOf(start, end).map { day -> (day as? JsonPrimitive)?.takeUnless { it.isString }?.content?.toDoubleOrNull()?.toInt() ?: 0 }
        PaymentRunRange(first to last, "$startWords – $endWords", hasDays = startWords.isNotBlank() && endWords.isNotBlank())
    }
}

/**
 * What the saving pages start from (wave 6 slice 1): the stored values as the rulebook's parsers read them, the base of
 * each draft. Display and plumbing only; every value is a rulebook answer.
 */
data class OrgSettingsEditBase(
    /** The organisation document as stored: the working-hours save's conflict base (`payrollTimePolicySaveConflict`). */
    val organization: JsonObject,
    /** `parseCompanyDetails(organisation)`: the saved country and region are the company save's `previous`. */
    val companyDetails: JsonObject,
    val company: CompanyDraft,
    /** `resolveOrganizationCurrency`. */
    val currencyCode: String,
    /** Today's working hours (`payrollTimePolicyTimeline(...).current`), shown as stored (Q42). */
    val policy: JsonObject,
    /** `scheduleOptionsWriteFields(settings.myScheduleOptions)` read back. */
    val scheduleOptions: ScheduleOptionsDraft,
    /** `resolveMaterialCutOffClock(settings)`: the parsed cut-off, whose time is written back when no other was chosen. */
    val cutOffClock: JsonObject,
    val cutOff: CutOffDraft,
    /** The payment runs draft (the rulebook's defaults with no `invoicing` map stored), or null when a starting value had no rulebook answer: the page stays read only. */
    val payRuns: PayRunsDraft?,
    /**
     * The warning settings draft (`parseWarningDetection` of the map `resolveWarningDetectionRaw` picks). A save writes
     * every key to the top-level `warningDetection`, which wins from then on, as on web and iOS. Null: a value of it could not be read,
     * and the page stays read only.
     */
    val warnings: WarningsDraft? = null,
    /** The Annual leave editor's starting values, or null when one had no rulebook answer (the page stays read only). */
    val leave: LeaveDefaultsBase? = null,
)

/** What the logo box shows for the stored logo: [shown] (`companyLogoBox`), and [notLoaded] once the app could not load it. */
data class CompanyLogoBoxes(val shown: CompanyLogoBox, val notLoaded: CompanyLogoBox)

/** The organisation settings hub and its read-only pages (iOS `OrganisationSettingsHubView` and the pages it opens). */
data class OrganisationSettings(
    /** `displayOrganizationName(parseCompanyDetails.name)`. */
    val name: String,
    val countryTitle: String,
    /** `safeExternalUrl(companyLogoURL)`; what its box shows is [logoBox]. */
    val logoUrl: String?,
    val company: CompanyDetailsView,
    val currency: CurrencyView,
    val hours: WorkingHoursView,
    val leave: LeaveDefaultsView,
    /** `enabledScheduleLocations(settings.myScheduleOptions)` titles. */
    val scheduleLocations: List<String>,
    val warnings: WarningsView,
    val cutOff: CutOffView,
    val payRuns: PayRunsView,
    /** The saving pages' starting values; null when the rulebook gave none (the pages stay read only) or on a page drawn for a test. */
    val edit: OrgSettingsEditBase? = null,
    /** The logo box of Company details. */
    val logoBox: CompanyLogoBoxes? = null,
)

/**
 * The organisation document through the rulebook's parsers, read only (A70–A76). The document goes in as stored;
 * every value shown is a parser's or formatter's answer. iOS reads the same fields in `FirebaseBackend` (organisation
 * decode) and `Rulebook+OrganisationSettings.swift`.
 *
 * The hub's owner line, "Since" pill and role counts are [OrganisationHubData]'s. Left out because iOS works it out in
 * Swift (proposal P23): the working-hours clamping (`sanitizePolicy`).
 *
 * Warnings: `parseWarningDetection` of the map `resolveWarningDetectionRaw(warningDetection, settings.warningDetection)`
 * picks (1.157.0), as web and iOS.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OrganisationSettingsData(
    private val engine: RulebookEngine,
    organizationDocument: Flow<Live>,
    private val session: Session,
    private val nowMs: () -> Long = System::currentTimeMillis,
    /** Somebody pressed Try again ([PlannedListener.retryAsks]). */
    asked: Flow<Unit>? = null,
) {
    val state: Flow<AccountLoad<OrganisationSettings>> = combine(
        organizationDocument,
        organizationMidnights(engine, session.timeZone, nowMs),
    ) { doc, now -> doc to now }
        .mapLatest { (doc, now) -> if (doc is Live.Rows) build(doc, now) else AccountLoad.RulesUnavailable }
        .startedAgain(asked) { it == AccountLoad.RulesUnavailable || (it is AccountLoad.Ready && unanswered(it.value)) }
        .distinctUntilChanged()

    /** What a page says "Couldn't load the rules — try again" for while the rest of it stands: the past hours, or an editor's starting values. */
    private fun unanswered(settings: OrganisationSettings): Boolean =
        settings.hours.history == null || settings.edit.let { it == null || it.payRuns == null || it.warnings == null || it.leave == null }

    private fun JsonObject.obj(name: String): JsonObject? = this[name] as? JsonObject

    private fun JsonObject.number(name: String): Double? = (this[name] as? JsonPrimitive)?.takeUnless { it.isString }?.content?.toDoubleOrNull()

    private suspend fun build(doc: Live.Rows, now: Long): AccountLoad<OrganisationSettings> {
        val unavailable = AccountLoad.RulesUnavailable
        // No organisation document: every value here is read from it, so the page has no answer to show ("Couldn't load
        // the rules — try again"), whether the read came from the server, the cache or a failed source. Never a spinner
        // that never ends; a later snapshot with the document replaces this state.
        val org = doc.items.firstOrNull() ?: return unavailable
        val zone = session.timeZone
        val nowIso = DailyOverviewInput.iso(now)
        val today = engine.dayKeyInOrganizationZone(nowIso, zone) ?: return unavailable

        val details = engine.parseCompanyDetails(org) ?: return unavailable
        val name = engine.displayOrganizationName(details.text("name")) ?: return unavailable
        val country = engine.bankHolidayCountryTitle(details.text("countryCode")) ?: return unavailable
        val regionId = details.text("bankHolidayRegionId")?.trim()?.ifEmpty { null }
        val region = regionId?.let { engine.bankHolidayRegionLabel(it) ?: return unavailable }
        val storedLogo = details.text("companyLogoURL")?.ifEmpty { null }
        val logo = engine.safeExternalUrl(storedLogo) ?: return unavailable
        val logoBox = CompanyLogoBoxes(
            engine.companyLogoBox(storedLogo, loadFailed = false) ?: return unavailable,
            engine.companyLogoBox(storedLogo, loadFailed = true) ?: return unavailable,
        )
        val company = CompanyDetailsView(
            name = name,
            abbreviation = details.text("documentAbbreviation")?.trim()?.ifEmpty { null },
            countryTitle = country,
            regionLabel = region,
            addressLines = listOf("officeAddressLine1", "officeAddressLine2", "officeCity", "officeCounty", "officePostcode")
                .mapNotNull { details.text(it)?.trim()?.ifEmpty { null } },
        )

        val code = engine.resolveOrganizationCurrency(org) ?: return unavailable
        val option = engine.currencyOption(code) ?: return unavailable
        val currency = CurrencyView(
            code = option.text("code") ?: code,
            title = option.text("title").orEmpty(),
            symbol = option.text("symbol").orEmpty(),
            example = engine.formatMoney(1250.0, code) ?: return unavailable,
        )

        val timeline = engine.payrollTimePolicyTimeline(org, today, zone) ?: return unavailable
        val policy = timeline.obj("current") ?: return unavailable
        val preview = engine.weekdayPaidDayPreview(policy) ?: return unavailable
        val hours = WorkingHoursView(
            dayStart = policy.text("standardDayStart").orEmpty(),
            dayEnd = policy.text("standardDayEnd").orEmpty(),
            paidHours = engine.formatOverviewHours(engine.weekdayPaidHours(policy) ?: return unavailable) ?: return unavailable,
            paidDayLine = preview.text("line").orEmpty(),
            dayRateNote = engine.weekdayDayRateNote(policy) ?: return unavailable,
            breakMinutes = policy.number("unpaidBreakMinutes")?.toInt() ?: 0,
            breakPaid = policy.flag("breakPaid") == true,
            weekdayMultiplier = policy.number("weekdayOutsideStandardMultiplier") ?: return unavailable,
            saturday = engine.weekendDayPreview(policy, "saturday", zone)?.text("summary") ?: return unavailable,
            sunday = engine.weekendDayPreview(policy, "sunday", zone)?.text("summary") ?: return unavailable,
            scheduledFrom = timeline.obj("scheduled")?.text("effectiveFrom"),
            // iOS passes `payrollPolicyState(document:)`, the same timeline for the organisation's today. No answer
            // holds back only the card, never the page.
            history = engine.payrollPolicyHistoryRows(timeline, today),
        )

        val leaveDefaults = engine.parseAnnualLeaveDefaults(organizationAnnualLeaveDefaultsMap(org)) ?: return unavailable
        val leave = LeaveDefaultsView(
            daysPerYear = leaveDefaults.number("daysPerYear") ?: return unavailable,
            startMonth = leaveDefaults.number("startMonth")?.toInt() ?: return unavailable,
            endMonth = leaveDefaults.number("endMonth")?.toInt() ?: return unavailable,
            carriesOver = leaveDefaults.flag("carriesOver") == true,
            maxCarryOverDays = leaveDefaults.number("maxCarryOverDays"),
            regionLabel = region,
        )

        val settings = org.obj("settings")
        val locations = engine.enabledScheduleLocations(settings?.obj("myScheduleOptions"))?.mapNotNull { it.text("title") } ?: return unavailable

        val invoicingRaw = org.obj("invoicing")
        val summary = engine.activePaymentRunSummary(invoicingRaw, nowIso, zone) ?: return unavailable
        val runLabel = summary.takeUnless { it.flag("notConfigured") == true }?.text("label")

        val storedDetection = (engine.storedWarningDetection(org) ?: return unavailable).value
        val detection = engine.parseWarningDetection(storedDetection) ?: return unavailable
        val coverage = detection.obj("weekendCoverage")
        fun cover(day: String) = coverage?.obj(day).let { WeekendCoverView(it?.flag("enabled") == true, it?.text("start"), it?.text("end")) }
        val warnings = WarningsView(
            mode = detection.text("clashLookaheadMode") ?: return unavailable,
            days = detection.number("clashLookaheadDays")?.toInt() ?: return unavailable,
            detectClashes = detection.flag("detectClashes") == true,
            includeWeekends = detection.flag("includeWeekendsForUnbookedLabour") == true,
            saturday = cover("saturday"),
            sunday = cover("sunday"),
            excludedCount = (detection["excludedUserIdsFromUnbookedWarnings"] as? JsonArray)?.size ?: 0,
            paymentRun = runLabel,
        )

        val clock = engine.resolveMaterialCutOffClock(settings) ?: return unavailable
        val cutOff = CutOffView(
            on = clock.flag("materialOrderCutOff") == true,
            time = engine.formatMaterialCutOffClock(clock) ?: return unavailable,
            saturday = clock.flag("materialCutOffOnSaturday") == true,
            sunday = clock.flag("materialCutOffOnSunday") == true,
        )

        val invoicing = engine.parseInvoicing(invoicingRaw) ?: return unavailable
        val runs = engine.paymentRunRanges(invoicing) ?: return unavailable
        val payDates = (invoicing["paymentDates"] as? JsonArray)?.map { engine.monthDayOrdinal(it) ?: return unavailable } ?: return unavailable
        val payePeriod = engine.payePayrunPeriod(org, today) ?: return unavailable
        val payePending = engine.paydayPending(org, today) ?: return unavailable
        val payRuns = PayRunsView(
            current = runLabel,
            runMode = invoicing.text("paymentRunMode") ?: return unavailable,
            ranges = runs.map { it.words },
            rangeDays = runs.map { it.days },
            recurringStart = engine.capitalizeTimesheetWeekday(invoicing.text("recurringRunStartDay").orEmpty()) ?: return unavailable,
            recurringEnd = engine.capitalizeTimesheetWeekday(invoicing.text("recurringRunEndDay").orEmpty()) ?: return unavailable,
            payDateMode = invoicing.text("paymentDateMode") ?: return unavailable,
            paymentDates = payDates,
            recurringPayDay = engine.capitalizeTimesheetWeekday(invoicing.text("recurringPaymentDay").orEmpty()) ?: return unavailable,
            lineManagerReminder = engine.lineManagerReminderSummary(invoicing["lineManagerReminderDaysBeforePayday"]) ?: return unavailable,
            noteToUsers = invoicing.text("noteToUsers").orEmpty(),
            paye = payePeriod.value?.let { engine.payePayrunLabel(it) ?: return unavailable },
            payeHelp = engine.payePaydayHelp() ?: return unavailable,
            payeBanner = (engine.payePaydayBanner(org, loaded = true, viewerIsAdmin = true) ?: return unavailable).value,
            listedDays = runs.filter { it.hasDays }.map { it.days },
            payePending = payePending.value,
        )

        // The editors' starting values. One with no rulebook answer holds back only its editor (null), never the
        // read-only pages: no schedule options answer → no editors; no payment-run answer → Payment runs stays read only.
        suspend fun payRunsDraft(raw: JsonObject): PayRunsDraft? {
            val paye = engine.payePayday(JsonObject(mapOf("invoicing" to raw))) ?: return null
            return PayRunsDraft(
                runMode = payRuns.runMode,
                payDateMode = payRuns.payDateMode,
                ranges = payRuns.rangeDays.map { (a, b) -> a.toString() to b.toString() },
                paymentDates = (invoicing["paymentDates"] as? JsonArray)?.map { (it as? JsonPrimitive)?.content.orEmpty() } ?: return null,
                recurringStart = invoicing.text("recurringRunStartDay").orEmpty(),
                recurringEnd = invoicing.text("recurringRunEndDay").orEmpty(),
                recurringPayDay = invoicing.text("recurringPaymentDay").orEmpty(),
                note = payRuns.noteToUsers,
                reminderDays = invoicing.number("lineManagerReminderDaysBeforePayday")?.toInt() ?: return null,
                payePayday = paye.value?.toString().orEmpty(),
                timesheetSubmission = invoicing["timesheetSubmission"] as? JsonArray ?: return null,
            )
        }
        // iOS `OrganisationAnnualLeaveDefaultsView.onAppear`: the saved region, its aliases resolved, else the country's default.
        suspend fun leaveBase(): LeaveDefaultsBase? {
            val countryCode = details.text("countryCode").orEmpty()
            val shownRegion = if (regionId != null) (engine.normalizeBankHolidayRegionId(regionId) ?: return null).value ?: regionId
            else (engine.defaultBankHolidayRegionForCountry(countryCode) ?: return null).value
            return LeaveDefaultsBase(
                draft = LeaveDefaultsDraft(
                    days = typedDays(leave.daysPerYear), startMonth = leave.startMonth, endMonth = leave.endMonth, carriesOver = leave.carriesOver,
                    maxCarry = leave.maxCarryOverDays?.let(::typedDays).orEmpty(), regionId = shownRegion.orEmpty(),
                ),
                regions = engine.bankHolidayRegionsForCountry(countryCode)?.map { OrgChoice(it.text("id") ?: return null, it.text("title") ?: return null) } ?: return null,
                savedRegionTitle = shownRegion?.let { engine.bankHolidayRegionLabel(it) ?: return null },
                suggestedMaxCarry = typedDays(engine.suggestedMaxCarryOverDays() ?: return null),
            )
        }
        val edit = engine.scheduleOptionsWriteFields(settings?.obj("myScheduleOptions") ?: JsonObject(emptyMap()))
            ?.let(ScheduleOptionsDraft::of)
            ?.let { scheduleOptions ->
                OrgSettingsEditBase(
                    organization = org,
                    companyDetails = details,
                    company = CompanyDraft.of(details, regionId.orEmpty()),
                    currencyCode = code,
                    policy = policy,
                    scheduleOptions = scheduleOptions,
                    cutOffClock = clock,
                    cutOff = CutOffDraft(on = cutOff.on, saturday = cutOff.saturday, sunday = cutOff.sunday, minutes = engine.materialCutOffClockMinutes(clock)),
                    leave = leaveBase(),
                    payRuns = payRunsDraft(invoicingRaw ?: JsonObject(emptyMap())),
                    warnings = WarningsDraft.of(detection, coverageSaved = storedDetection?.containsKey("weekendCoverage") == true),
                )
            }

        return AccountLoad.Ready(
            OrganisationSettings(
                name = name,
                countryTitle = country,
                logoUrl = logo.value,
                logoBox = logoBox,
                company = company,
                currency = currency,
                hours = hours,
                leave = leave,
                scheduleLocations = locations,
                warnings = warnings,
                cutOff = cutOff,
                payRuns = payRuns,
                edit = edit,
            ),
            offline = doc.failedSources > 0,
        )
    }
}
