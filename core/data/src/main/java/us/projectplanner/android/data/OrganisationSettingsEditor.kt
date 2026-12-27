package us.projectplanner.android.data

import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.LateServerAnswer
import us.projectplanner.android.data.write.ServerConfirmation
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.TransactionResult
import us.projectplanner.android.data.write.TransactionWriter
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.rulebook.parseAnnualLeaveDefaults
import us.projectplanner.android.rulebook.parseCompanyDetails
import us.projectplanner.android.rulebook.parseWarningDetection
import us.projectplanner.android.rulebook.paymentRunGlanceLines
import us.projectplanner.android.rulebook.paymentRunScheduleRows
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.addCalendarDayKeys
import us.projectplanner.android.rulebook.editOfMissingDocumentIsRefused
import us.projectplanner.android.rulebook.formatOverviewHours
import us.projectplanner.android.rulebook.resolveMaterialCutOffClock
import us.projectplanner.android.rulebook.settingsWithMyChanges
import us.projectplanner.android.rulebook.storedWarningDetection
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.LeaveDaysCheck
import us.projectplanner.android.rulebook.LeaveDefaultsWrite
import us.projectplanner.android.rulebook.defaultTimesheetSubmissionFromPaymentDay
import us.projectplanner.android.rulebook.defaultTimesheetSubmissionFromPaymentWeekday
import us.projectplanner.android.rulebook.LineManagerReminderWords
import us.projectplanner.android.rulebook.lineManagerReminderWords
import us.projectplanner.android.rulebook.monthDayOrdinal
import us.projectplanner.android.rulebook.monthDayOrdinals
import us.projectplanner.android.rulebook.payePaydayControlLabel
import us.projectplanner.android.rulebook.payePaydayDays
import us.projectplanner.android.rulebook.payePaydayShortMonthNotes
import us.projectplanner.android.rulebook.PaymentRunCoverage
import us.projectplanner.android.rulebook.paymentRunMonthCoverage
import us.projectplanner.android.rulebook.parseTimesheetSubmissionList
import us.projectplanner.android.rulebook.timesheetSubmissionNoticeCopy
import us.projectplanner.android.rulebook.annualLeaveDaysPerYearCheck
import us.projectplanner.android.rulebook.annualLeaveDefaultsWriteFields
import us.projectplanner.android.rulebook.bankHolidayRegionsForCountry
import us.projectplanner.android.rulebook.formatMaterialCutOffClocks
import us.projectplanner.android.rulebook.leaveYearEndMonth
import us.projectplanner.android.rulebook.leaveYearStartMonth
import us.projectplanner.android.rulebook.parseMaterialCutOff
import us.projectplanner.android.rulebook.parseMaxCarryOverDays
import us.projectplanner.android.rulebook.capitalizeTimesheetWeekday
import us.projectplanner.android.rulebook.companyDetailsRegionPrompt
import us.projectplanner.android.rulebook.currencyOptions
import us.projectplanner.android.rulebook.defaultBankHolidayRegionForCountry
import us.projectplanner.android.rulebook.flag
import us.projectplanner.android.rulebook.formatMoney
import us.projectplanner.android.rulebook.launchCountryOptions
import us.projectplanner.android.rulebook.lineManagerReminderDaysOptions
import us.projectplanner.android.rulebook.lineManagerReminderSummary
import us.projectplanner.android.rulebook.text
import us.projectplanner.android.rulebook.timesheetSubmissionAfterPaymentDayChange
import us.projectplanner.android.rulebook.timesheetSubmissionAfterPaymentWeekdayChange
import us.projectplanner.android.rulebook.weekdayDayRateNote
import us.projectplanner.android.rulebook.weekdayPaidDayPreview
import us.projectplanner.android.rulebook.weekendBreakFor
import us.projectplanner.android.rulebook.weekendCountsAsHours
import us.projectplanner.android.rulebook.weekendDayPreview
import us.projectplanner.android.rulebook.companyDetailsValidationError
import us.projectplanner.android.rulebook.companyDetailsWriteFields
import us.projectplanner.android.rulebook.companyMapCentre
import us.projectplanner.android.rulebook.companyMapCentreQuery
import us.projectplanner.android.rulebook.companyMapCentreStays
import us.projectplanner.android.rulebook.companyMapDefaultText
import us.projectplanner.android.rulebook.COMPANY_LOGO_UPLOAD_KIND
import us.projectplanner.android.rulebook.CompanyLogoCopy
import us.projectplanner.android.rulebook.companyLogoCopy
import us.projectplanner.android.rulebook.companyLogoStoragePath
import us.projectplanner.android.rulebook.companyLogoWriteFields
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import us.projectplanner.android.rulebook.uploadMaxBytes
import us.projectplanner.android.rulebook.uploadRefusalMessage
import java.io.File
import kotlin.coroutines.cancellation.CancellationException
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.invoicingToFirestore
import us.projectplanner.android.rulebook.lineManagerReminderDaysValidationError
import us.projectplanner.android.rulebook.lineManagerReminderWriteFields
import us.projectplanner.android.rulebook.materialCutOffToFirestore
import us.projectplanner.android.rulebook.normalizeBankHolidayRegionId
import us.projectplanner.android.rulebook.organizationCurrencyWriteFields
import us.projectplanner.android.rulebook.parseInvoicing
import us.projectplanner.android.rulebook.paymentRunSettingsAfterModeChange
import us.projectplanner.android.rulebook.activePaymentRunSummary
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.payePayday
import us.projectplanner.android.rulebook.payePaydayValidationError
import us.projectplanner.android.rulebook.payePaydayWriteFields
import us.projectplanner.android.rulebook.paymentRunHistoryAfterChange
import us.projectplanner.android.rulebook.payrollTimePolicyApplyNowWriteFields
import us.projectplanner.android.rulebook.payrollTimePolicyCancelScheduleWriteFields
import us.projectplanner.android.rulebook.payrollTimePolicySaveConflict
import us.projectplanner.android.rulebook.payrollTimePolicyScheduleDateError
import us.projectplanner.android.rulebook.payrollTimePolicyScheduleWriteFields
import us.projectplanner.android.rulebook.permissionLevelOf
import us.projectplanner.android.rulebook.scheduleOptionsWriteFields
import us.projectplanner.android.rulebook.settingsClockOptions
import us.projectplanner.android.rulebook.normalizeDocumentAbbreviation
import us.projectplanner.android.rulebook.postcodeInputValue
import us.projectplanner.android.rulebook.validateInvoicingSettings
import us.projectplanner.android.rulebook.validatePayrollTimePolicy
import us.projectplanner.android.rulebook.weekendDayRateNote
import us.projectplanner.android.rulebook.weekendLunchBreakCopy
import us.projectplanner.android.rulebook.withDerivedWeekdayPaidHours
import us.projectplanner.android.rulebook.clashScanDays
import us.projectplanner.android.rulebook.listedCurrentLabourPeople
import us.projectplanner.android.rulebook.parseWeekendCoverage
import us.projectplanner.android.rulebook.personIdSets
import us.projectplanner.android.rulebook.resolveWeekendCoverageDay
import us.projectplanner.android.rulebook.rosterSegments
import us.projectplanner.android.rulebook.warningDetectionToFirestore
import us.projectplanner.android.rulebook.warningLookaheadFallbackNotice

/** One Organisation settings page that saves (the rulebook's `OFFLINE_ACTIONS` id for each, all online only). */
enum class OrgSettingsSave(val actionId: String) {
    Company("settings.company_details"),
    Currency("settings.currency"),
    Hours("settings.working_hours_overtime"),
    Schedule("settings.schedule_options"),
    CutOff("settings.material_order_cut_off"),
    PayRuns("settings.payment_runs"),
    Warnings("settings.warnings"),
    Leave("settings.annual_leave"),
}

/**
 * A change of the company logo on Company details, kept until Save (iOS `selectedLogoImage` / `selectedLogoPDFData` /
 * `logoRemoved`): a picked file already allowed by `uploadAllowed('company_logo')` ([source]), or Remove logo.
 */
sealed interface CompanyLogoChange {
    /**
     * [source] is the file to upload as it stands: for a photo, the phone's redraw (RULEBOOK §24: no EXIF or GPS, at
     * most 2560 px, JPEG kept or PNG), never the picked file; a PDF as picked.
     */
    data class Upload(val source: UploadSource, val contentType: String) : CompanyLogoChange

    data object Remove : CompanyLogoChange
}

/** What [OrgSettingsSaves.logoPhotoCheck] came to for a picked photo. */
sealed interface LogoPhotoCheck {
    /** It may be redrawn: [sourceType] is the type read from its bytes (null: not known), [maxBytes] the logo's cap. */
    data class Ready(val sourceType: String?, val maxBytes: Long) : LogoPhotoCheck

    /** `photoPrepareRefusal`'s words. */
    data class Refused(val message: String) : LogoPhotoCheck

    data object RulesUnavailable : LogoPhotoCheck
}

/**
 * [SettingsSave.Failed]'s code when the logo's upload or its download link failed (Storage's own words, which may be
 * blank), so the page words only that failure as the logo's.
 */
const val LOGO_UPLOAD_FAILED_CODE = "logo-upload"

/** What one Organisation settings save came to. The page words each one; none of them is a guess. */
sealed interface SettingsSave {
    /** The server confirmed it. */
    data object Saved : SettingsSave

    /** Nothing had changed, so nothing was written (RULEBOOK §1 "Never re-save what you didn't change"). */
    data object NothingToSave : SettingsSave

    /** `permissionLevelOf` is not `admin` (iOS `hasAdminAccess` / `isRosterAdmin`): nothing was written. */
    data object NotAllowed : SettingsSave

    /** No connection and the page is online only; [message] is `OFFLINE_ONLINE_ONLY_MESSAGE`. Nothing was written. */
    data class Offline(val message: String) : SettingsSave

    /** No rulebook answer: "Couldn't load the rules — try again". Nothing was written. */
    data object RulesUnavailable : SettingsSave

    /** The rulebook refused the draft; [message] is its sentence (a validation error, the stale-save message). */
    data class Invalid(val message: String) : SettingsSave

    /** The server refused it or it could not be sent; [message] is why in plain words, [code] its error code text. */
    data class Failed(val message: String, val code: String? = null) : SettingsSave

    /**
     * The server did not answer within `FirestoreWriter.SERVER_ANSWER_LIMIT_MILLIS` (known issue #128): saved on this
     * phone, waiting for the server. [confirmation] gives the final answer ([Saved] or the refusal) when it comes.
     */
    data class WaitingForServer(val confirmation: ServerConfirmation<SettingsSave>) : SettingsSave
}

/**
 * Company details as typed (iOS `CompanyDetailsEditView`'s fields). The postcode is shown while typing as the rulebook's
 * `postcodeInputValue` gives it (iOS `UKPostcodeText.inputValue`) and saved as it then stands, as iOS; the map centre (`defaultLatitude` / `defaultLongitude`) is not part of it (P111 (e); known issue #73) and the
 * logo is saved on its own ([OrgSettingsSaves.saveCompanyLogo], P111 (b)).
 */
@Serializable
data class CompanyDraft(
    val name: String = "",
    val abbreviation: String = "",
    val hasOfficeAddress: Boolean = false,
    val line1: String = "",
    val line2: String = "",
    val city: String = "",
    val county: String = "",
    val postcode: String = "",
    val countryCode: String = "",
    /** The bank holiday region picked ("" when none). */
    val regionId: String = "",
) {
    /** The office address with its switch, one part of the page. */
    val address get() = listOf(hasOfficeAddress, line1, line2, city, county, postcode)

    /** The country and its bank holiday region: one answer. */
    val place get() = countryCode to regionId

    /** The page's fields for `settingsWithMyChanges`, read back with [of]. */
    internal fun json(): JsonObject = JsonObject(
        mapOf(
            "name" to name, "documentAbbreviation" to abbreviation, "officeAddressLine1" to line1, "officeAddressLine2" to line2, "officeCity" to city,
            "officeCounty" to county, "officePostcode" to postcode, "countryCode" to countryCode, "bankHolidayRegionId" to regionId,
        ).mapValues { JsonPrimitive(it.value) } + ("hasOfficeAddress" to JsonPrimitive(hasOfficeAddress)),
    )

    companion object {
        /** `parseCompanyDetails`' answer, or [json], as a draft. */
        internal fun of(details: JsonObject, regionId: String = details.text("bankHolidayRegionId").orEmpty()) = CompanyDraft(
            name = details.text("name").orEmpty(),
            abbreviation = details.text("documentAbbreviation").orEmpty(),
            hasOfficeAddress = (details["hasOfficeAddress"] as? JsonPrimitive)?.content == "true",
            line1 = details.text("officeAddressLine1").orEmpty(),
            line2 = details.text("officeAddressLine2").orEmpty(),
            city = details.text("officeCity").orEmpty(),
            county = details.text("officeCounty").orEmpty(),
            postcode = details.text("officePostcode").orEmpty(),
            countryCode = details.text("countryCode").orEmpty(),
            regionId = regionId,
        )
    }
}

/** Schedule options as edited (iOS `MyScheduleOptions`): the three standard rows and the custom items with their switches. */
@Serializable
data class ScheduleOptionsDraft(
    val showOffice: Boolean = true,
    val showWorkingFromHome: Boolean = true,
    val showSiteSurvey: Boolean = true,
    val customItems: List<String> = emptyList(),
    val customItemEnabled: Map<String, Boolean> = emptyMap(),
) {
    /** The `MyScheduleOptions` shape `scheduleOptionsWriteFields` takes. */
    fun json(): JsonObject = JsonObject(mapOf(
        "showOffice" to JsonPrimitive(showOffice),
        "showWorkingFromHome" to JsonPrimitive(showWorkingFromHome),
        "showSiteSurvey" to JsonPrimitive(showSiteSurvey),
        "customItems" to JsonArray(customItems.map(::JsonPrimitive)),
        "customItemEnabled" to JsonObject(customItemEnabled.mapValues { JsonPrimitive(it.value) }),
    ))

    companion object {
        /** Reads `scheduleOptionsWriteFields`'s answer back into a draft. Null when it is not that shape. */
        fun of(written: JsonObject): ScheduleOptionsDraft? {
            fun flag(key: String) = (written[key] as? JsonPrimitive)?.takeUnless { it.isString }?.content?.toBooleanStrictOrNull()
            val items = (written["customItems"] as? JsonArray)?.map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: return null } ?: return null
            val enabled = (written["customItemEnabled"] as? JsonObject)?.mapValues { (_, v) ->
                (v as? JsonPrimitive)?.takeUnless { it.isString }?.content?.toBooleanStrictOrNull() ?: return null
            } ?: return null
            return ScheduleOptionsDraft(
                showOffice = flag("showOffice") ?: return null,
                showWorkingFromHome = flag("showWorkingFromHome") ?: return null,
                showSiteSurvey = flag("showSiteSurvey") ?: return null,
                customItems = items,
                customItemEnabled = enabled,
            )
        }
    }
}

/** The material cut-off as edited. [minutes]: the time, as minutes of the day; null keeps the stored one. */
@Serializable
data class CutOffDraft(val on: Boolean = true, val saturday: Boolean = false, val sunday: Boolean = false, val minutes: Int? = null)

/** The company's annual leave defaults as edited (iOS `OrganisationAnnualLeaveDefaultsView`). Numbers are kept as typed. */
@Serializable
data class LeaveDefaultsDraft(
    val days: String,
    val startMonth: Int,
    val endMonth: Int,
    val carriesOver: Boolean,
    /** The most days carried over, or blank for no limit. Kept while carrying over is off, never saved then. */
    val maxCarry: String,
    val regionId: String,
)

/** What the Annual leave page's editor starts from. */
data class LeaveDefaultsBase(
    val draft: LeaveDefaultsDraft,
    /** `bankHolidayRegionsForCountry` of the company's country. */
    val regions: List<OrgChoice>,
    /** `bankHolidayRegionLabel` of the saved region (shown when it is not one of [regions]), or null for none. */
    val savedRegionTitle: String?,
    /** `SUGGESTED_MAX_CARRY_OVER_DAYS`, in figures: shown, never saved. */
    val suggestedMaxCarry: String,
)

/** A whole number without its ".0", as the number is typed. */
internal fun typedDays(days: Double): String = days.toBigDecimal().stripTrailingZeros().toPlainString()

/**
 * Payment runs & timesheets as edited (iOS `OrganizationInvoicingSettings` on `OrganisationInvoicingSettingsView`). Days
 * are kept as typed; the rulebook checks them (`validateInvoicingSettings`). [timesheetSubmission] is the rulebook's rows
 * (`parseInvoicing`), moved by `timesheetSubmissionAfterPaymentDayChange` / `…WeekdayChange` when a payment day changes.
 */
@Serializable
data class PayRunsDraft(
    /** `date_ranges` or `recurring_timeframe`: changed only by [OrgSettingsSaves.withRunMode] (1.146.0, P116). */
    val runMode: String = "date_ranges",
    /** `specific_dates` or `recurring_date`: the rulebook's pair for [runMode] when that changes (`paymentRunModeChange`), or as picked in step 3. */
    val payDateMode: String = "specific_dates",
    /** The two runs' start and end days, as typed. */
    val ranges: List<Pair<String, String>> = emptyList(),
    val paymentDates: List<String> = emptyList(),
    /** Stored weekday ids (`monday` …). */
    val recurringStart: String = "monday",
    val recurringEnd: String = "sunday",
    val recurringPayDay: String = "friday",
    val note: String = "",
    /** Days before payday for the line manager reminder (`LINE_MANAGER_REMINDER_DAYS_OPTIONS`). */
    val reminderDays: Int = 2,
    /** The PAYE payday as typed ("" while none is set). */
    val payePayday: String = "",
    val timesheetSubmission: JsonArray = JsonArray(emptyList()),
)

/** One "Timesheet reminders" row as the page shows it (iOS `timesheetRowEditor`): the draft's own rulebook row, with its words. */
data class SheetDeadlineRow(
    /** The payment date as "20th", the payment weekday as "Friday", or null while no payment date is set (nothing can be chosen). */
    val paidOn: String?,
    /** 1–31, or 0; used by date runs. */
    val deadlineDay: Int,
    /** A weekday id (`monday` …), or ""; used by a weekly run. */
    val deadlineWeekday: String,
    val deadlineMinutes: Int,
    val deadlineTime: String,
    val notifyDay: Int,
    val notifyWeekday: String,
    val notifyMinutes: Int,
    val notifyTime: String,
    /** The admin chose their own: a new payment day no longer moves the row, and "Reset" is offered. */
    val customised: Boolean,
    /** `timesheetSubmissionNoticeCopy`, or "". */
    val preview: String,
)

/** One choice on a [SheetDeadlineRow]; null leaves that part alone. Times are minutes of the day. */
data class SheetDeadlineEdit(
    val deadlineDay: Int? = null,
    val deadlineWeekday: String? = null,
    val deadlineMinutes: Int? = null,
    val notifyDay: Int? = null,
    val notifyWeekday: String? = null,
    val notifyMinutes: Int? = null,
) {
    /** The row's own keys (`TimesheetSubmissionSettings`), marked as the admin's (iOS `customiseTimesheet`). */
    internal fun fields(): Map<String, JsonElement> = buildMap {
        deadlineDay?.let { put("timesheetDeadlineDay", JsonPrimitive(it)) }
        deadlineWeekday?.let { put("timesheetDeadlineWeekday", JsonPrimitive(it)) }
        deadlineMinutes?.let { put("timesheetDeadlineHour", JsonPrimitive(it / 60)); put("timesheetDeadlineMinute", JsonPrimitive(it % 60)) }
        notifyDay?.let { put("notifyDay", JsonPrimitive(it)) }
        notifyWeekday?.let { put("notifyWeekday", JsonPrimitive(it)) }
        notifyMinutes?.let { put("notifyHour", JsonPrimitive(it / 60)); put("notifyMinute", JsonPrimitive(it % 60)) }
        put("notifyCustomised", JsonPrimitive(true))
    }
}

/** One weekend day's "Hours to cover" as edited (a day of `parseWeekendCoverage`). Times as typed (`HH:MM`). */
@Serializable
data class CoverDraft(val enabled: Boolean, val start: String? = null, val end: String? = null) {
    /** iOS `OrgWeekendCoverageDay.asFirestoreDictionary`: no time is a null, never a missing key. */
    fun json(): JsonObject = JsonObject(mapOf(
        "enabled" to JsonPrimitive(enabled),
        "start" to (start?.let(::JsonPrimitive) ?: JsonNull),
        "end" to (end?.let(::JsonPrimitive) ?: JsonNull),
    ))

    companion object {
        /** A day of `parseWeekendCoverage`'s answer. Null when it is not that shape. */
        fun of(day: JsonObject?): CoverDraft? {
            day ?: return null
            val enabled = (day["enabled"] as? JsonPrimitive)?.takeUnless { it.isString }?.content?.toBooleanStrictOrNull() ?: return null
            fun time(key: String) = (day[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
            return CoverDraft(enabled, time("start"), time("end"))
        }
    }
}

/** `warningDetection.weekendCoverage` as edited (iOS `OrgWeekendCoverage`). */
@Serializable
data class WeekendCoverDraft(val saturday: CoverDraft, val sunday: CoverDraft) {
    fun day(weekday: String): CoverDraft = if (weekday == SUNDAY) sunday else saturday

    fun with(weekday: String, day: CoverDraft): WeekendCoverDraft = if (weekday == SUNDAY) copy(sunday = day) else copy(saturday = day)

    fun json(): JsonObject = JsonObject(mapOf(SATURDAY to saturday.json(), SUNDAY to sunday.json()))

    companion object {
        const val SATURDAY = "saturday"
        const val SUNDAY = "sunday"

        /** `parseWeekendCoverage`'s answer read back. Null when it is not that shape. */
        fun of(coverage: JsonObject?): WeekendCoverDraft? {
            coverage ?: return null
            return WeekendCoverDraft(CoverDraft.of(coverage[SATURDAY] as? JsonObject) ?: return null, CoverDraft.of(coverage[SUNDAY] as? JsonObject) ?: return null)
        }
    }
}

/**
 * The company warning settings as edited (iOS `OrgWarningDetectionSettings` on `OrganisationWarningsSettingsView`),
 * from `parseWarningDetection`. [coverage] is null until the organisation saved a `weekendCoverage` map or the page
 * changed one (iOS `draft.weekendCoverage` is nil until `setCoverage`), so a save of another setting never writes one.
 */
@Serializable
data class WarningsDraft(
    /** `numberOfDays`, `endOfInvoicingPeriod` or `endOfWorkingWeek`. */
    val mode: String = "numberOfDays",
    val days: Int = 7,
    val detectClashes: Boolean = true,
    val includeWeekends: Boolean = false,
    /** `excludedUserIdsFromUnbookedWarnings`, in their stored order. */
    val excluded: List<String> = emptyList(),
    val coverage: WeekendCoverDraft? = null,
    /** `clashLookaheadDaysFallback` as parsed; a change of mode or days clears it (iOS). */
    val fallback: String? = null,
) {
    /** The `CanonicalWarningDetection` iOS hands `warningDetectionToFirestore`; [coverage] is what goes in as `weekendCoverage`. */
    fun json(coverage: JsonObject?): JsonObject = JsonObject(buildMap {
        put("detectClashes", JsonPrimitive(detectClashes))
        put("clashLookaheadMode", JsonPrimitive(mode))
        put("clashLookaheadDays", JsonPrimitive(days))
        put("includeWeekendsForUnbookedLabour", JsonPrimitive(includeWeekends))
        put("excludedUserIdsFromUnbookedWarnings", JsonArray(excluded.map(::JsonPrimitive)))
        if (coverage != null) put("weekendCoverage", coverage)
    })

    companion object {
        /**
         * `parseWarningDetection`'s answer read back. [coverageSaved] is whether the stored map has a `weekendCoverage`
         * (the parser always answers one). Null when the answer is not that shape.
         */
        fun of(parsed: JsonObject, coverageSaved: Boolean): WarningsDraft? {
            fun flag(key: String) = (parsed[key] as? JsonPrimitive)?.takeUnless { it.isString }?.content?.toBooleanStrictOrNull()
            fun text(key: String) = (parsed[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
            val excluded = (parsed["excludedUserIdsFromUnbookedWarnings"] as? JsonArray)?.map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: return null } ?: return null
            return WarningsDraft(
                mode = text("clashLookaheadMode") ?: return null,
                days = (parsed["clashLookaheadDays"] as? JsonPrimitive)?.content?.toDoubleOrNull()?.toInt() ?: return null,
                detectClashes = flag("detectClashes") ?: return null,
                includeWeekends = flag("includeWeekendsForUnbookedLabour") ?: return null,
                excluded = excluded,
                coverage = if (coverageSaved) WeekendCoverDraft.of(parsed["weekendCoverage"] as? JsonObject) ?: return null else null,
                fallback = text("clashLookaheadDaysFallback"),
            )
        }
    }
}

/** What the Warnings page shows beside its draft, all rulebook answers. */
data class WarningsPreview(
    /** The draft's scan window (`clashScanDays`): its first and last day keys, null when the rulebook gave none. */
    val firstDay: String?,
    val lastDay: String?,
    /** `warningLookaheadFallbackNotice` for the window's fallback reason, else the parsed one; null when none. */
    val fallbackNotice: String?,
    /** `parseWeekendCoverage(draft coverage, includeWeekends)`: each day's switch and stored hours as shown. */
    val shown: WeekendCoverDraft,
    /** `resolveWeekendCoverageDay` per day: the hours that day is checked against. */
    val saturday: CoverDraft,
    val sunday: CoverDraft,
) {
    fun resolved(weekday: String): CoverDraft = if (weekday == WeekendCoverDraft.SUNDAY) sunday else saturday
}

/**
 * One person the warnings may skip (iOS `WarningExcludedUsersPickerView`): the current people of the organisation
 * (`listedCurrentLabourPeople`, `rosterSegment` "active"), with every id they go by (`personIdSet`, trimmed, lower case). [current] false: anybody else on the organisation's
 * list (left, invited, inactive), never offered, only so that a stored id of theirs is shown by name (iOS
 * `removedUserDetail`, `excludedUsersPreview`); [name] is then "" when nothing names them.
 */
data class ExcludablePerson(
    val id: String, val name: String, val email: String, val ids: Set<String>, val current: Boolean = true,
    /** Of this company, but the server does not show their account to the person looking: [name] says nobody knows it. */
    val hidden: Boolean = false,
)

/** One choice of a picker: its stored id and the rulebook's words for it. */
data class OrgChoice(val id: String, val title: String)

/** What the Company details page shows beside the draft, all rulebook answers. */
data class CompanyChoices(
    /** `launchCountryOptions(saved country)`. */
    val countries: List<OrgChoice>,
    /** `bankHolidayRegionsForCountry(draft country)`. */
    val regions: List<OrgChoice>,
    /** `companyDetailsRegionPrompt(saved, draft).message` when a region of the new country is required. */
    val regionPrompt: String?,
    /** `companyDetailsValidationError` refuses the draft's region, so Save is off and [regionPrompt] red (iOS `regionBlocksSave`). */
    val regionBlocksSave: Boolean = false,
    /** `companyMapDefaultText(draft country)`: the line under Country while there is no office address. */
    val mapDefault: String? = null,
)

/** The company abbreviation as `normalizeDocumentAbbreviation` keeps it; [cutShort]: more letters or digits were typed than it keeps. */
data class AbbreviationInput(val shown: String, val cutShort: Boolean)

/** A currency of `CURRENCY_OPTIONS` with the preview iOS shows (`formatMoney(1250, code)`). */
data class CurrencyChoice(val code: String, val title: String, val symbol: String, val example: String)

/** The working-hours page's live answers for the draft: the check and the previews. */
data class HoursPreview(
    /** `validatePayrollTimePolicy(withDerivedWeekdayPaidHours(draft), loaded)`; null when it may be saved. */
    val error: String?,
    /** `weekdayPaidDayPreview(draft).line`, null when the draft has no valid day. */
    val paidDayLine: String?,
    /** `weekendDayPreview(draft, day).summary`. */
    val saturday: String?,
    val sunday: String?,
    /** "Week at a glance"'s hours (A72). */
    val glance: HoursGlance = HoursGlance(),
    /** `weekdayDayRateNote(draft)`. */
    val dayRateNote: String? = null,
    /** `saturday` and `sunday`: the lunch break as the rule reads it, and the day's own note. */
    val weekend: Map<String, WeekendHours> = emptyMap(),
    /** The times and lunch lengths the boxes list; null without an answer (the boxes then list only what is stored). */
    val choices: HoursChoices? = null,
    /** The boxes whose value is off its step ("07:45 (saved)"), by field ("standardDayStart", "saturday.breakMinutes"). */
    val offStep: Set<String> = emptySet(),
    /** `saturday` and `sunday`: "Same as Monday–Friday" and "Counts as". */
    val countsAs: Map<String, WeekendCountsAs> = emptyMap(),
    /** `saturday` and `sunday`: the worked example under the day. */
    val examples: Map<String, WeekendExample> = emptyMap(),
)

/** A weekend day's lunch break (`weekendBreakFor`, worded by `weekendLunchBreakCopy`) and its `weekendDayRateNote`. */
data class WeekendHours(
    val lunchTitle: String,
    val lunchDetail: String?,
    val paid: Boolean,
    val minutes: JsonPrimitive,
    val start: String,
    val end: String,
    val dayRateNote: String?,
)

/** The hours in iOS `weekAtAGlanceCard`, worded by `formatOverviewHours` ("7.25"); null when the rulebook gave none. */
data class HoursGlance(
    /** `weekdayPaidDayPreview(draft).paidHours`. */
    val weekdayPaid: String? = null,
    /** `weekendCountsAsHours(day, draft)`. */
    val saturdayCountsAs: String? = null,
    val sundayCountsAs: String? = null,
)

/** The Payment runs page's choices and the rulebook's words beside them. Null as a whole when one of them had no answer. */
data class PayRunChoices(
    /** `capitalizeTimesheetWeekday`. */
    val weekdays: List<OrgChoice>,
    /** `LINE_MANAGER_REMINDER_DAYS_OPTIONS`. */
    val reminderDays: List<Int>,
    /** The days of a month a run or a payment date may be, worded by `monthDayOrdinal`: id "1", title "1st". */
    val monthDays: List<OrgChoice>,
    val reminder: LineManagerReminderWords,
    /** `PAYE_PAYDAY_CONTROL_LABEL`. */
    val payeLabel: String,
    /** `PAYE_PAYDAY_MIN` to `PAYE_PAYDAY_MAX`. */
    val payeDays: List<Int>,
    /** `payePaydayShortMonthNote` of the days in [payeDays] that not every month has. */
    val payeShortMonthNotes: Map<Int, String>,
)

/** What the Organisation settings pages call ([OrganisationSettingsEditor]; a fake in the app's tests). */
interface OrgSettingsSaves {
    val online: StateFlow<Boolean>

    suspend fun saveGate(page: OrgSettingsSave, online: Boolean): ActionGate

    suspend fun mayEdit(session: Session): Boolean?

    suspend fun companyChoices(saved: JsonObject, draft: CompanyDraft): CompanyChoices?

    /** The region a country change picks first (`defaultBankHolidayRegionForCountry`), "" when none; null without an answer. */
    suspend fun defaultRegion(countryCode: String): String?

    /** The office postcode field while typing (`postcodeInputValue`, iOS `UKPostcodeText.inputValue`); null without an answer. */
    suspend fun postcodeInput(text: String): String?

    /** The company abbreviation while typing (`normalizeDocumentAbbreviation`); null without an answer. */
    suspend fun abbreviationInput(text: String): AbbreviationInput?

    suspend fun currencyChoices(): List<CurrencyChoice>?

    suspend fun hoursPreview(policy: JsonObject, loaded: JsonObject, timeZone: String): HoursPreview?

    /** A weekend day's "Same as Monday–Friday" turned [on] or off: the fields of that day to change. No answer by default (a test's fake). */
    suspend fun weekendSameAsWeekday(policy: JsonObject, on: Boolean): Map<String, JsonElement>? = null

    /** The first day a change may be scheduled from (iOS `firstSchedulableDay`), where the picker starts. No answer by default. */
    suspend fun firstScheduleDay(session: Session): String? = null

    /** One press of + ([up]) or − on [day]'s "Counts as": the fields of that day to change. No answer by default. */
    suspend fun weekendCountsAsStepped(policy: JsonObject, day: String, up: Boolean): Map<String, JsonElement>? = null

    /** The draft as `scheduleOptionsWriteFields` will write it (trimmed, de-duplicated), for the list after Add. */
    suspend fun cleanedScheduleOptions(draft: ScheduleOptionsDraft): ScheduleOptionsDraft?

    suspend fun payRunChoices(): PayRunChoices?

    /** The cut-off times offered (`SETTINGS_CLOCK_OPTIONS`: every half hour), id = minutes of the day, title = `formatMaterialCutOffClock`. */
    suspend fun cutOffTimes(): List<OrgChoice>? = null

    /** [draft] with the leave year starting in [month]: the end follows (`leaveYearEndMonth`). Null: no answer. */
    suspend fun withLeaveStart(draft: LeaveDefaultsDraft, month: Int): LeaveDefaultsDraft? = null

    /** [draft] with the leave year ending in [month]: the start follows (`leaveYearStartMonth`). Null: no answer. */
    suspend fun withLeaveEnd(draft: LeaveDefaultsDraft, month: Int): LeaveDefaultsDraft? = null

    suspend fun saveLeaveDefaults(session: Session, draft: LeaveDefaultsDraft, opened: LeaveDefaultsDraft?): SettingsSave = SettingsSave.RulesUnavailable

    /** `lineManagerReminderSummary(days)`. */
    suspend fun reminderSummary(days: Int): String?

    /** Payment date [index] typed as [text]: the draft with its timesheet row moved (`timesheetSubmissionAfterPaymentDayChange`). */
    suspend fun withPaymentDate(draft: PayRunsDraft, index: Int, text: String): PayRunsDraft

    /** The draft's "Timesheet reminders" rows (`parseTimesheetSubmissionList`, as web `syncedTimesheetSubmission`). Null: no answer. */
    suspend fun deadlineRows(draft: PayRunsDraft): List<SheetDeadlineRow>? = null

    /** [draft] with [edit] made to row [index], now the admin's own (iOS `customiseTimesheet`). Null: no answer. */
    suspend fun withDeadline(draft: PayRunsDraft, index: Int, edit: SheetDeadlineEdit): PayRunsDraft? = null

    /** [draft] with row [index] worked out from its payment day again (iOS `resetTimesheet`). Null: no answer. */
    suspend fun withDeadlineReset(draft: PayRunsDraft, index: Int): PayRunsDraft? = null

    /** The recurring payment weekday changed: the first timesheet row moved (`timesheetSubmissionAfterPaymentWeekdayChange`). */
    suspend fun withRecurringPayDay(draft: PayRunsDraft, weekday: String): PayRunsDraft

    /**
     * "How you run pay" switched to [mode]: the draft as `paymentRunSettingsAfterModeChange(...).draft` leaves it (the
     * payment date setting with it, two ranges and two payment dates for date ranges, the reminders kept). Null: no answer.
     */
    suspend fun withRunMode(draft: PayRunsDraft, mode: String): PayRunsDraft? = null

    /**
     * "At a glance" for the unsaved choices (iOS `currentRunLine` over the draft): `activePaymentRunSummary(...).label`
     * for the run holding the organisation's today in [timeZone]; Answered(null) when the draft has no payment runs
     * (`notConfigured`). Null: no answer.
     */
    suspend fun payRunCurrent(draft: PayRunsDraft, timeZone: String): Answered<String>? = null

    /** A line for each run of the unsaved choices, for "At a glance" (`paymentRunGlanceLines`, iOS `glanceLines`). Null: no answer. */
    suspend fun payRunGlanceLines(draft: PayRunsDraft): List<String>? = null

    /** The run of an unsaved weekly draft in words, under its two days (`paymentRunScheduleRows`, iOS `recurringRunDisplaySummary`). Null: no answer. */
    suspend fun payRunWeek(draft: PayRunsDraft): String? = null

    /**
     * The month strip under the unsaved date ranges (`paymentRunMonthCoverage`, iOS `PaymentRunMonthCoverage`);
     * Answered(null) for a weekly run. Null: no answer.
     */
    suspend fun payRunCoverage(draft: PayRunsDraft): Answered<PaymentRunCoverage>? = null

    /**
     * What stops [draft] from being saved, as the page says it while it is changed (iOS `inlineValidationError`):
     * `validateInvoicingSettings`' sentence, or Answered(null) for nothing. Null: no answer.
     */
    suspend fun payRunCheck(draft: PayRunsDraft): Answered<String>? = null

    /** [beforeWrite] is called once the address has been looked up, just before the write goes to Firestore: until then a cancel writes nothing. */
    suspend fun saveCompany(session: Session, saved: JsonObject, draft: CompanyDraft, opened: CompanyDraft?, beforeWrite: () -> Unit = {}): SettingsSave

    /**
     * Company details' logo as picked: `uploadAllowed('company_logo')` on its bytes (a photo also `photoPrepareRefusal`),
     * through the shared [StorageUploader]. No answer by default (a test's fake).
     */
    suspend fun checkLogo(source: UploadSource): UploadCheckResult = UploadCheckResult.RulesUnavailable

    /** The logo card's words: `COMPANY_LOGO_COPY`. Null without an answer. */
    suspend fun logoCopy(): CompanyLogoCopy? = null

    /**
     * A picked photo before it is redrawn (RULEBOOK §24): `photoPrepareRefusal` (40 MB / 50 megapixels), the type read
     * from its first bytes (`detectUploadContentType`: a JPEG stays JPEG, anything else becomes PNG) and the logo's cap
     * (`UPLOAD_ALLOWED_TYPES.company_logo.maxBytes`). No answer by default (a test's fake).
     */
    suspend fun logoPhotoCheck(file: File): LogoPhotoCheck = LogoPhotoCheck.RulesUnavailable

    /** `uploadRefusalMessage('company_logo', 'too_large')`: a redrawn photo still over the cap. Null without an answer. */
    suspend fun logoTooLarge(): String? = null

    /** Uploads or removes the company logo ([CompanyLogoChange]). No answer by default (a test's fake). */
    suspend fun saveCompanyLogo(session: Session, change: CompanyLogoChange): SettingsSave = SettingsSave.RulesUnavailable

    suspend fun saveCurrency(session: Session, code: String): SettingsSave

    suspend fun applyHoursNow(session: Session, base: JsonObject, previous: JsonObject, policy: JsonObject): SettingsSave

    suspend fun scheduleHours(session: Session, base: JsonObject, previous: JsonObject, policy: JsonObject, effectiveFrom: String): SettingsSave

    suspend fun cancelScheduledHours(session: Session, base: JsonObject): SettingsSave

    suspend fun saveScheduleOptions(session: Session, draft: ScheduleOptionsDraft, opened: ScheduleOptionsDraft?): SettingsSave

    suspend fun saveCutOff(session: Session, stored: JsonObject, draft: CutOffDraft, opened: CutOffDraft?): SettingsSave

    suspend fun savePayRuns(session: Session, draft: PayRunsDraft, opened: PayRunsDraft?, reminderChanged: Boolean, payeChanged: Boolean): SettingsSave

    /** The Warnings page's answers for [draft]: the scan window, the fallback notice and the weekend hours. */
    suspend fun warningsPreview(draft: WarningsDraft, organization: JsonObject, policy: JsonObject, timeZone: String): WarningsPreview?

    /** The people the warnings may skip, then everybody else for their names, from the organisation's users (parsed rows). Null without an answer. */
    suspend fun excludablePeople(users: List<JsonObject>, hiddenIds: Set<String> = emptySet()): List<ExcludablePerson>?

    suspend fun saveWarnings(session: Session, draft: WarningsDraft, opened: WarningsDraft?): SettingsSave
}

/**
 * The Organisation settings saves (wave 6 slice 1, parity A70–A76), the twins of iOS `FirebaseBackend`'s
 * `updateOrganizationCompanyDetails` (:6076), `updateOrganizationCurrencyCode` (:5936),
 * `applyOrganizationPayrollTimePolicyImmediately` / `scheduleOrganizationPayrollTimePolicyChange` /
 * `cancelScheduledOrganizationPayrollTimePolicyChange` (:5621–:5728, through `runPayrollPolicyTransaction`),
 * `updateOrganizationMyScheduleOptions` (:5992), `updateOrganizationMaterialCutOff` (:5965) and
 * `updateOrganizationInvoicingSettings` (:5739). Every save is a partial update of `organizations/{orgId}` with exactly
 * the rulebook builder's fields and `writeMetadataFields(uid, 'android')`; dotted keys go through `update`, never a
 * merge (RULEBOOK §1). This class routes; every value written and every refusal is the rulebook's.
 *
 * Who may save: `permissionLevelOf(users document) == "admin"`, asked of the rulebook at each save (iOS shows the pages
 * only behind `hasAdminAccess()`, the same answer). Web's rules also require an admin (`organizations/{orgId}` update:
 * `members[uid] == 'admin'` or the `H` claim) and refuse any billing key (`billingUnchanged`).
 *
 * Online only: each page's `OFFLINE_ACTIONS` id ([OrgSettingsSave]) answers `onlineOnly`. Each save waits for the server,
 * as iOS awaits `updateData` / `runTransaction`, so a refusal is never shown as saved.
 *
 * `updateOrganizationWarningDetectionSettings` (:5455). The company logo (P111 (b)) is
 * [saveCompanyLogo], the annual leave defaults [saveLeaveDefaults], the map centre (P111 (e)) [mapCentre]. Known issue #73 lists every difference.
 */
class OrganisationSettingsEditor(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val gate: OfflineGate,
    override val online: StateFlow<Boolean>,
    private val nowMs: () -> Long = System::currentTimeMillis,
    /** The company logo's upload and download link (P111 b); without them the logo cannot be changed. */
    private val uploader: StorageUploader? = null,
    private val links: FileLinks? = null,
    /** Where the office address is, for the company's map (P111 e); without it a save leaves the map as stored. */
    private val addresses: AddressSearch? = null,
) : OrgSettingsSaves {
    /** Whether [page]'s Save may be pressed now ([OfflineGate] for its id). */
    override suspend fun saveGate(page: OrgSettingsSave, online: Boolean): ActionGate = gate.gate(page.actionId, online)

    /** `permissionLevelOf(users document)`: true for an admin, false otherwise, null without an answer. */
    override suspend fun mayEdit(session: Session): Boolean? = engine.permissionLevelOf(session.userDocument)?.let { it == ADMIN }

    // MARK: What the pages show beside the drafts

    override suspend fun companyChoices(saved: JsonObject, draft: CompanyDraft): CompanyChoices? {
        val countries = engine.launchCountryOptions(saved.text("countryCode"))?.map { it.choice("code") ?: return null } ?: return null
        val regions = engine.bankHolidayRegionsForCountry(draft.countryCode)?.map { it.choice("id") ?: return null } ?: return null
        val prompt = engine.companyDetailsRegionPrompt(
            JsonObject(mapOf("countryCode" to (saved["countryCode"] ?: JsonNull), "bankHolidayRegionId" to (saved["bankHolidayRegionId"] ?: JsonNull))),
            JsonObject(mapOf("countryCode" to JsonPrimitive(draft.countryCode))),
        ) ?: return null
        val mapDefault = engine.companyMapDefaultText(draft.countryCode) ?: return null
        val message = prompt.text("message")?.takeIf { prompt.flag("required") == true } ?: return CompanyChoices(countries, regions, null, mapDefault = mapDefault)
        // Save's own check with nothing but the region to refuse.
        val regionOnly = companyInput(draft.copy(name = countries.first().title, hasOfficeAddress = false), saved) ?: return null
        val refused = engine.companyDetailsValidationError(regionOnly) ?: return null
        return CompanyChoices(countries, regions, message, regionBlocksSave = refused.value != null, mapDefault = mapDefault)
    }

    private fun JsonObject.choice(idKey: String): OrgChoice? = OrgChoice(text(idKey) ?: return null, text("title") ?: return null)

    override suspend fun defaultRegion(countryCode: String): String? =
        engine.defaultBankHolidayRegionForCountry(countryCode)?.let { it.value.orEmpty() }

    override suspend fun postcodeInput(text: String): String? = engine.postcodeInputValue(text)

    override suspend fun abbreviationInput(text: String): AbbreviationInput? {
        val shown = engine.normalizeDocumentAbbreviation(text) ?: return null
        val first = shown.firstOrNull() ?: return AbbreviationInput(shown, cutShort = false)
        // Asked again without its first letter: an answer that is still as long had more to keep than fits.
        val rest = engine.normalizeDocumentAbbreviation(text.substring(text.indexOf(first, ignoreCase = true) + 1)) ?: return null
        return AbbreviationInput(shown, cutShort = rest.length == shown.length)
    }

    override suspend fun currencyChoices(): List<CurrencyChoice>? = engine.currencyOptions()?.map { o ->
        val code = o.text("code") ?: return null
        CurrencyChoice(code, o.text("title") ?: return null, o.text("symbol") ?: return null, engine.formatMoney(EXAMPLE_AMOUNT, code) ?: return null)
    }

    override suspend fun hoursPreview(policy: JsonObject, loaded: JsonObject, timeZone: String): HoursPreview? {
        val check = hoursError(policy, loaded) ?: return null
        val weekday = engine.weekdayPaidDayPreview(policy)
        val saturday = engine.weekendDayPreview(policy, "saturday", timeZone)
        val sunday = engine.weekendDayPreview(policy, "sunday", timeZone)
        val lunches = listOf("saturday", "sunday").mapNotNull { day -> weekendHours(policy, day)?.let { day to it } }.toMap()
        val choices = hoursChoices ?: WorkingHoursBoxes.choices(engine)?.also { hoursChoices = it }
        suspend fun countsAs(day: String) = (policy[day] as? JsonObject)?.let { engine.weekendCountsAsHours(it, policy) }?.let { engine.formatOverviewHours(it) }
        return HoursPreview(
            error = check.message,
            paidDayLine = weekday?.text("line"),
            saturday = saturday?.text("summary"),
            sunday = sunday?.text("summary"),
            glance = HoursGlance(
                weekdayPaid = (weekday?.get("paidHours") as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull?.let { engine.formatOverviewHours(it) },
                saturdayCountsAs = countsAs("saturday"),
                sundayCountsAs = countsAs("sunday"),
            ),
            dayRateNote = engine.weekdayDayRateNote(policy),
            weekend = lunches,
            choices = choices,
            offStep = choices?.let { WorkingHoursBoxes.offStep(engine, policy, lunches, it) }.orEmpty(),
            countsAs = listOf("saturday", "sunday").mapNotNull { day -> WorkingHoursBoxes.countsAs(engine, policy, day)?.let { day to it } }.toMap(),
            examples = listOf("saturday" to saturday, "sunday" to sunday).mapNotNull { (day, answer) -> WorkingHoursBoxes.example(answer)?.let { day to it } }.toMap(),
        )
    }

    /** The rulebook's steps never change while the app runs: asked for once. */
    @Volatile
    private var hoursChoices: HoursChoices? = null

    override suspend fun weekendSameAsWeekday(policy: JsonObject, on: Boolean): Map<String, JsonElement>? =
        WorkingHoursBoxes.sameAsWeekday(engine, policy, on)

    /** The day after the organisation's today (`addCalendarDayKeys`), once `payrollTimePolicyScheduleDateError` has nothing against it. */
    override suspend fun firstScheduleDay(session: Session): String? {
        val today = today(session) ?: return null
        val next = engine.addCalendarDayKeys(today, 1) ?: return null
        return next.takeIf { engine.payrollTimePolicyScheduleDateError(it, today)?.let { answer -> answer.value == null } == true }
    }

    override suspend fun weekendCountsAsStepped(policy: JsonObject, day: String, up: Boolean): Map<String, JsonElement>? =
        WorkingHoursBoxes.stepped(engine, policy, day, up)

    /** Null without an answer: the page then offers no lunch fields for that day. */
    private suspend fun weekendHours(policy: JsonObject, day: String): WeekendHours? {
        val lunch = engine.weekendBreakFor(policy, policy[day] as? JsonObject ?: return null) ?: return null
        val copy = engine.weekendLunchBreakCopy(policy, day) ?: return null
        return WeekendHours(
            lunchTitle = copy.text("title") ?: return null,
            lunchDetail = copy.text("detail")?.ifBlank { null },
            paid = lunch.flag("paid") ?: return null,
            minutes = lunch["minutes"] as? JsonPrimitive ?: return null,
            start = lunch.text("start").orEmpty(),
            end = lunch.text("end").orEmpty(),
            dayRateNote = engine.weekendDayRateNote(policy, day),
        )
    }

    override suspend fun cleanedScheduleOptions(draft: ScheduleOptionsDraft): ScheduleOptionsDraft? =
        engine.scheduleOptionsWriteFields(draft.json())?.let(ScheduleOptionsDraft::of)

    override suspend fun payRunChoices(): PayRunChoices? {
        val weekdays = WEEKDAYS.map { OrgChoice(it, engine.capitalizeTimesheetWeekday(it) ?: return null) }
        // The month's days as iOS `monthDayMenuRow` lists them.
        val ordinals = engine.monthDayOrdinals(MONTH_DAYS) ?: return null
        val payeDays = engine.payePaydayDays() ?: return null
        return PayRunChoices(
            weekdays = weekdays,
            reminderDays = engine.lineManagerReminderDaysOptions() ?: return null,
            monthDays = MONTH_DAYS.zip(ordinals) { day, title -> OrgChoice(day.toString(), title) },
            reminder = engine.lineManagerReminderWords() ?: return null,
            payeLabel = engine.payePaydayControlLabel() ?: return null,
            payeDays = payeDays,
            payeShortMonthNotes = engine.payePaydayShortMonthNotes(payeDays) ?: return null,
        )
    }

    override suspend fun reminderSummary(days: Int): String? = engine.lineManagerReminderSummary(JsonPrimitive(days))

    override suspend fun payRunCurrent(draft: PayRunsDraft, timeZone: String): Answered<String>? {
        val summary = engine.activePaymentRunSummary(draftSettings(draft), DailyOverviewInput.iso(nowMs()), timeZone) ?: return null
        if (summary.flag("notConfigured") == true) return Answered(null)
        return Answered(summary.text("label") ?: return null)
    }

    override suspend fun payRunGlanceLines(draft: PayRunsDraft): List<String>? = engine.paymentRunGlanceLines(draftSettings(draft))

    override suspend fun payRunWeek(draft: PayRunsDraft): String? = engine.paymentRunScheduleRows(draftSettings(draft))?.singleOrNull()?.text

    override suspend fun payRunCoverage(draft: PayRunsDraft): Answered<PaymentRunCoverage>? = engine.paymentRunMonthCoverage(draftSettings(draft))

    override suspend fun payRunCheck(draft: PayRunsDraft): Answered<String>? = engine.validateInvoicingSettings(draftSettings(draft))

    override suspend fun withPaymentDate(draft: PayRunsDraft, index: Int, text: String): PayRunsDraft {
        val dates = draft.paymentDates.toMutableList()
        while (dates.size <= index) dates += ""
        dates[index] = text
        val moved = draft.copy(paymentDates = dates)
        // The row moves only for a whole number; anything else is refused by `validateInvoicingSettings` on Save.
        val day = text.trim().toIntOrNull() ?: return moved
        val row = draft.timesheetSubmission.getOrNull(index) as? JsonObject ?: return moved
        val next = engine.timesheetSubmissionAfterPaymentDayChange(row, day) ?: return moved
        return moved.copy(timesheetSubmission = JsonArray(draft.timesheetSubmission.toMutableList().also { it[index] = next }))
    }

    /** The rows [draft] has now: one for a weekly run, else the two payment runs'. */
    private suspend fun deadlines(draft: PayRunsDraft): List<JsonObject>? = engine.parseTimesheetSubmissionList(JsonObject(mapOf(
        "paymentRunMode" to JsonPrimitive(draft.runMode),
        "paymentDates" to JsonArray(draft.paymentDates.map { JsonPrimitive(it.trim()) }),
        "recurringPaymentDay" to JsonPrimitive(draft.recurringPayDay),
        "timesheetSubmission" to draft.timesheetSubmission,
    )))

    private fun PayRunsDraft.paymentDay(index: Int): Int = paymentDates.getOrNull(index)?.trim()?.toIntOrNull() ?: 0

    override suspend fun deadlineRows(draft: PayRunsDraft): List<SheetDeadlineRow>? {
        val weekly = draft.runMode == RECURRING_RUNS
        val rows = (deadlines(draft) ?: return null).take(if (weekly) 1 else 2)
        fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.content?.toDoubleOrNull()?.toInt()
        fun JsonObject.minutes(at: String): Int? { return (int("${at}Hour") ?: return null) * 60 + (int("${at}Minute") ?: return null) }
        val clocks = rows.flatMap { listOf(it.minutes(DEADLINE) ?: return null, it.minutes(NOTIFY) ?: return null) }
        val times = engine.formatMaterialCutOffClocks(clocks.map { JsonObject(cutOffClock(it)) }) ?: return null
        return rows.mapIndexed { i, row ->
            val day = draft.paymentDay(i)
            val paidOn = if (weekly) engine.capitalizeTimesheetWeekday(draft.recurringPayDay) ?: return null
            else (engine.monthDayOrdinal(JsonPrimitive(day)) ?: return null).ifEmpty { null }
            SheetDeadlineRow(
                paidOn = paidOn,
                deadlineDay = row.int("${DEADLINE}Day") ?: return null,
                deadlineWeekday = row.text("${DEADLINE}Weekday").orEmpty(),
                deadlineMinutes = clocks[2 * i],
                deadlineTime = times[2 * i],
                notifyDay = row.int("${NOTIFY}Day") ?: return null,
                notifyWeekday = row.text("${NOTIFY}Weekday").orEmpty(),
                notifyMinutes = clocks[2 * i + 1],
                notifyTime = times[2 * i + 1],
                customised = row.flag("notifyCustomised") == true,
                preview = engine.timesheetSubmissionNoticeCopy(JsonObject(mapOf(
                    "mode" to JsonPrimitive(draft.runMode),
                    "deadlineDay" to (row["${DEADLINE}Day"] ?: JsonNull),
                    "paymentDay" to JsonPrimitive(day),
                    "deadlineWeekday" to (row["${DEADLINE}Weekday"] ?: JsonNull),
                    "paymentWeekday" to JsonPrimitive(draft.recurringPayDay),
                    "deadlineHour" to (row["${DEADLINE}Hour"] ?: JsonNull),
                    "deadlineMinute" to (row["${DEADLINE}Minute"] ?: JsonNull),
                ))) ?: return null,
            )
        }
    }

    override suspend fun withDeadline(draft: PayRunsDraft, index: Int, edit: SheetDeadlineEdit): PayRunsDraft? {
        val rows = (deadlines(draft) ?: return null).toMutableList()
        val row = rows.getOrNull(index) ?: return null
        rows[index] = JsonObject(row + edit.fields())
        return draft.copy(timesheetSubmission = JsonArray(rows))
    }

    override suspend fun withDeadlineReset(draft: PayRunsDraft, index: Int): PayRunsDraft? {
        val rows = (deadlines(draft) ?: return null).toMutableList()
        if (index !in rows.indices) return null
        rows[index] = (
            if (draft.runMode == RECURRING_RUNS) engine.defaultTimesheetSubmissionFromPaymentWeekday(draft.recurringPayDay)
            else engine.defaultTimesheetSubmissionFromPaymentDay(draft.paymentDay(index))
            ) ?: return null
        return draft.copy(timesheetSubmission = JsonArray(rows))
    }

    override suspend fun withRunMode(draft: PayRunsDraft, mode: String): PayRunsDraft? {
        val switched = engine.paymentRunSettingsAfterModeChange(draftSettings(draft), mode)?.draft ?: return null
        return fromSettings(draft, switched)
    }

    override suspend fun withRecurringPayDay(draft: PayRunsDraft, weekday: String): PayRunsDraft {
        val moved = draft.copy(recurringPayDay = weekday)
        val row = draft.timesheetSubmission.firstOrNull() as? JsonObject ?: return moved
        val next = engine.timesheetSubmissionAfterPaymentWeekdayChange(row, weekday) ?: return moved
        return moved.copy(timesheetSubmission = JsonArray(draft.timesheetSubmission.toMutableList().also { it[0] = next }))
    }

    private fun path(session: Session) = "organizations/${session.organizationId}"

    /** The checks every save makes first: who, and the connection. Null when the save may go on. */
    private suspend fun refusal(session: Session, page: OrgSettingsSave): SettingsSave? {
        when (mayEdit(session)) {
            null -> return SettingsSave.RulesUnavailable
            false -> return SettingsSave.NotAllowed
            true -> Unit
        }
        return when (val g = saveGate(page, online.value)) {
            ActionGate.RulesUnavailable -> SettingsSave.RulesUnavailable
            is ActionGate.Disabled -> SettingsSave.Offline(g.message)
            ActionGate.Enabled -> null
        }
    }

    private suspend fun write(
        session: Session,
        write: RulebookWrite,
        serverTimeFields: List<String> = emptyList(),
        withMetadata: Boolean = true,
        sentence: String,
        onSending: (() -> Unit)? = null,
    ): SettingsSave {
        val late = LateServerAnswer()
        val r = writer.update(
            path(session), write, session.uid, SyncWriteTrigger.USER_ACTION, withMetadata = withMetadata,
            serverTimeFields = serverTimeFields, wait = null, onSettledAfterTimeout = late.onSettled, onSending = onSending,
        )
        if (r != WriteResult.PendingSync) return answer(r, sentence)
        // No answer within the limit (known issue #128): the page waits for the server's late answer.
        return SettingsSave.WaitingForServer(ServerConfirmation { late.await()?.let { answer(writer.outcomeOf(it), sentence) } ?: SettingsSave.Saved })
    }

    /** [sentence]: the page's own ([NotSaved]), before why the server refused. */
    private suspend fun answer(r: WriteResult, sentence: String): SettingsSave = when (r) {
        WriteResult.Saved -> SettingsSave.Saved
        WriteResult.NothingToWrite -> SettingsSave.NothingToSave
        // Handled by [write] (WaitingForServer); kept so every writer answer has a page answer.
        WriteResult.PendingSync -> SettingsSave.Saved
        WriteResult.RulesUnavailable -> SettingsSave.RulesUnavailable
        WriteResult.NotAllowed -> SettingsSave.NotAllowed
        is WriteResult.Refused -> SettingsSave.Failed(r.message)
        is WriteResult.Failed -> SettingsSave.Failed(engine.failureWords(sentence, r), r.code)
    }

    /** [sentence]: as [answer]'s; null where the page puts its own before the reason (Schedule options). */
    private suspend fun TransactionResult<SettingsSave>.outcome(sentence: String?): SettingsSave = when (this) {
        is TransactionResult.Committed -> value
        TransactionResult.RulesUnavailable -> SettingsSave.RulesUnavailable
        TransactionResult.NotAllowed -> SettingsSave.NotAllowed
        is TransactionResult.Failed -> SettingsSave.Failed(if (sentence == null) message else engine.failureWords(sentence, this), code)
    }

    /** What one page writes over the settings as they are stored now. */
    private sealed interface PageSave {
        data class Write(val write: RulebookWrite) : PageSave
        data class Refused(val message: String) : PageSave
    }

    /**
     * A page saves only what was changed on it (RULEBOOK §1, 1.190.0, point 44): the organisation is read in the transaction
     * that writes, and [build] lays the page's changes over it (`settingsWithMyChanges`), as web `saveOrganizationFields`.
     */
    private suspend fun overStored(session: Session, sentence: String?, build: suspend TransactionWriter.(live: JsonObject) -> PageSave): SettingsSave {
        val path = path(session)
        return writer.transaction<SettingsSave>(session.uid, SyncWriteTrigger.USER_ACTION) {
            val live = read(path) ?: return@transaction (missingOrganisation() ?: noAnswer())
            when (val save = build(live)) {
                is PageSave.Refused -> SettingsSave.Invalid(save.message)
                is PageSave.Write -> if (save.write.isEmpty) SettingsSave.NothingToSave else {
                    update(path, save.write, withMetadata = true)
                    SettingsSave.Saved
                }
            }
        }.outcome(sentence)
    }

    /**
     * The organisation document is gone: the rulebook's refusal (`editOfMissingDocumentIsRefused`,
     * `EDIT_OF_MISSING_DOCUMENT_MESSAGE`), never Kotlin's own words. Null without an answer.
     */
    private suspend fun missingOrganisation(): SettingsSave? {
        if (engine.editOfMissingDocumentIsRefused(isCreate = false, exists = false) != true) return null
        return engine.textConstant(MISSING_MESSAGE)?.let { SettingsSave.Failed(it, NOT_FOUND) }
    }

    private suspend fun today(session: Session): String? =
        engine.dayKeyInOrganizationZone(DailyOverviewInput.iso(nowMs()), session.timeZone)

    // MARK: Company details

    /**
     * The `CompanyDetailsInput` iOS `CanonicalBusinessEngine.companyDetailsInput` builds: the address only with an office
     * address, the region normalised (`normalizeBankHolidayRegionId`), and the saved country and region as `previous`
     * (`companyDetailsRegionPrompt`). No `companyLogoURL`: the builder leaves it as stored. `defaultLatitude` /
     * `defaultLongitude` come from [mapCentre] on the save.
     */
    suspend fun companyInput(draft: CompanyDraft, saved: JsonObject): JsonObject? {
        val region = engine.normalizeBankHolidayRegionId(draft.regionId.ifEmpty { null }) ?: return null
        val fields = linkedMapOf<String, JsonElement>(
            "name" to JsonPrimitive(draft.name),
            "hasOfficeAddress" to JsonPrimitive(draft.hasOfficeAddress),
            "countryCode" to JsonPrimitive(draft.countryCode),
            "documentAbbreviation" to JsonPrimitive(draft.abbreviation),
            "bankHolidayRegionId" to (region.value?.let(::JsonPrimitive) ?: JsonNull),
            "previous" to JsonObject(mapOf(
                "countryCode" to (saved["countryCode"] ?: JsonNull),
                "bankHolidayRegionId" to (saved["bankHolidayRegionId"] ?: JsonNull),
            )),
        )
        if (draft.hasOfficeAddress) {
            fields["officeAddressLine1"] = JsonPrimitive(draft.line1)
            fields["officeAddressLine2"] = JsonPrimitive(draft.line2)
            fields["officeCity"] = JsonPrimitive(draft.city)
            fields["officeCounty"] = JsonPrimitive(draft.county)
            // As the field stands: `postcodeInputValue` while typing (iOS `UKPostcodeText.inputValue`), no further tidying, as iOS.
            fields["officePostcode"] = JsonPrimitive(draft.postcode)
        }
        return JsonObject(fields)
    }

    /**
     * Saves Company details: what the page changed over the company as it is stored now (`settingsWithMyChanges`), then
     * `companyDetailsValidationError` and `companyDetailsWriteFields` → `{ set, remove }`, one partial update. [saved] is
     * `parseCompanyDetails` of the organisation as the page last heard it. As web `companyDetailsWithMyChanges`: the country
     * and its bank holiday region are one answer, and an address edited here is there also when somebody else has just taken
     * the address off. The map centre goes in only with a changed address or place.
     */
    override suspend fun saveCompany(session: Session, saved: JsonObject, draft: CompanyDraft, opened: CompanyDraft?, beforeWrite: () -> Unit): SettingsSave {
        refusal(session, OrgSettingsSave.Company)?.let { return it }
        val input = companyInput(draft, saved) ?: return SettingsSave.RulesUnavailable
        val error = engine.companyDetailsValidationError(input) ?: return SettingsSave.RulesUnavailable
        error.value?.let { return SettingsSave.Invalid(it) }
        val centre = mapCentre(input, saved) ?: return SettingsSave.RulesUnavailable
        beforeWrite()
        return overStored(session, NotSaved.COMPANY) { live ->
            val details = engine.parseCompanyDetails(live) ?: noAnswer()
            val now = CompanyDraft.of(details)
            val merged = engine.settingsWithMyChanges(opened?.json(), now.json(), draft.json())?.let(CompanyDraft::of) ?: noAnswer()
            val newAddress = opened == null || opened.address != draft.address
            val newPlace = opened == null || opened.place != draft.place
            val next = merged.copy(
                name = if (now.name.isEmpty()) draft.name else merged.name,
                hasOfficeAddress = if (newAddress) draft.hasOfficeAddress else merged.hasOfficeAddress,
                countryCode = if (newPlace) draft.countryCode else now.countryCode,
                regionId = if (newPlace) draft.regionId else now.regionId,
            )
            val whole = companyInput(next, details) ?: noAnswer()
            val refused = engine.companyDetailsValidationError(whole) ?: noAnswer()
            refused.value?.let { return@overStored PageSave.Refused(it) }
            val fields = JsonObject(whole + if (newAddress || newPlace) centre else emptyMap())
            PageSave.Write(RulebookWrite.fromAnswer(engine.companyDetailsWriteFields(fields)) ?: noAnswer())
        }
    }

    /**
     * Where the company's map opens after this save (iOS `resolveMapCenter`): nothing when the rulebook leaves it
     * (`companyMapCentreStays`), else the place of the office address (`companyMapCentreQuery`), or the country's capital
     * when the phone finds none (`companyMapCentre`). Null when the engine has no answer.
     */
    private suspend fun mapCentre(input: JsonObject, saved: JsonObject): Map<String, JsonElement>? {
        val search = addresses ?: return emptyMap()
        val country = (input["countryCode"] as? JsonPrimitive)?.content.orEmpty()
        if (engine.companyMapCentreStays(input, saved) ?: return null) return emptyMap()
        val address = engine.companyMapCentreQuery(input) ?: return null
        val place = address.value?.let { search.find(it, country) }
            ?.let { JsonObject(mapOf("latitude" to JsonPrimitive(it.latitude), "longitude" to JsonPrimitive(it.longitude))) }
        val centre = engine.companyMapCentre(place, country) ?: return null
        return mapOf("defaultLatitude" to (centre["latitude"] ?: return null), "defaultLongitude" to (centre["longitude"] ?: return null))
    }

    // MARK: Company logo

    override suspend fun checkLogo(source: UploadSource): UploadCheckResult =
        uploader?.check(COMPANY_LOGO_UPLOAD_KIND, source) ?: UploadCheckResult.RulesUnavailable

    override suspend fun logoCopy(): CompanyLogoCopy? = engine.companyLogoCopy()

    override suspend fun logoPhotoCheck(file: File): LogoPhotoCheck {
        val up = uploader ?: return LogoPhotoCheck.RulesUnavailable
        when (val refused = up.photoPrepareCheck(file)) {
            is UploadCheckResult.Refused -> return LogoPhotoCheck.Refused(refused.message)
            UploadCheckResult.RulesUnavailable -> return LogoPhotoCheck.RulesUnavailable
            null, is UploadCheckResult.Allowed -> Unit
        }
        val type = up.detectedType(file) ?: return LogoPhotoCheck.RulesUnavailable
        val max = engine.uploadMaxBytes(COMPANY_LOGO_UPLOAD_KIND) ?: return LogoPhotoCheck.RulesUnavailable
        return LogoPhotoCheck.Ready(type.value, max)
    }

    override suspend fun logoTooLarge(): String? = engine.uploadRefusalMessage(COMPANY_LOGO_UPLOAD_KIND, "too_large")

    /** The logo did not go up, or its link did not come: the card's own sentence (`COMPANY_LOGO_COPY`) with [reason] after it. */
    private suspend fun logoNotUp(reason: String?): SettingsSave.Failed {
        val own = engine.companyLogoCopy()?.saveFailed
        return SettingsSave.Failed(if (own == null) reason.orEmpty() else engine.failureSentence(own, reason), LOGO_UPLOAD_FAILED_CODE)
    }

    /**
     * The company logo (RULEBOOK §24, P111 b), in iOS's order (`CompanyDetailsEditView.save` after the details:
     * `uploadOrganizationLogo` / `uploadOrganizationLogoFile`, then `updateOrganizationCompanyLogoURL`):
     *
     * 1. the Company details gate (admin, online only: `settings.company_details`);
     * 2. Upload: the file through [StorageUploader] (`uploadAllowed('company_logo')`, its detected type) to
     *    `companyLogoStoragePath({ organizationId, uid, fileName, nowMs })`, a new object every time; then its Storage
     *    download link ([FileLinks], iOS `storageRef.downloadURL()`). Remove: a blank URL;
     * 3. `companyLogoWriteFields(url)` as one partial update of `organizations/{orgId}`: its `set` / `remove`, its
     *    `serverTimeFields` as the server time, and the write metadata.
     *
     * The logo it replaces, or a removed one, stays in Storage (the rulebook: a new object for every upload; iOS deletes
     * none). A failed link or write after a good upload leaves the new file in Storage and the stored URL as it was, as
     * iOS. Cancelling (the page's Discard) stops it at any point before the write is handed to Firestore: nothing is
     * written, and a file already uploaded is deleted again, best effort (its uploader may, within the undo window).
     */
    override suspend fun saveCompanyLogo(session: Session, change: CompanyLogoChange): SettingsSave {
        refusal(session, OrgSettingsSave.Company)?.let { return it }
        val url = when (change) {
            CompanyLogoChange.Remove -> ""
            is CompanyLogoChange.Upload -> {
                val up = uploader ?: return SettingsSave.RulesUnavailable
                val l = links ?: return SettingsSave.RulesUnavailable
                val now = up.momentFor(nowMs())
                // The path is heard just before the bytes go (as the claims do), so a Discard landing as the upload
                // finishes, when its success answer can be lost, still deletes the new file.
                var started: String? = null
                val uploaded = try {
                    up.uploadUnlessStalled(COMPANY_LOGO_UPLOAD_KIND, change.source, onStarting = { started = it }) {
                        engine.companyLogoStoragePath(session.organizationId, session.uid, change.source.fileName, now)
                    }
                } catch (e: CancellationException) {
                    discardStalled(started) { up.deleteEach(listOf(it)) }
                    throw e
                }
                val path = when (uploaded) {
                    is UploadOutcome.Uploaded -> uploaded.path
                    null -> {
                        discardStalled(started) { up.deleteEach(listOf(it)) }
                        return SettingsSave.Failed(engine.uploadStalledWords(change.source.fileName).orEmpty(), LOGO_UPLOAD_FAILED_CODE)
                    }
                    is UploadOutcome.Refused -> return SettingsSave.Invalid(uploaded.message)
                    UploadOutcome.RulesUnavailable -> return SettingsSave.RulesUnavailable
                    is UploadOutcome.Failed -> {
                        // It may still have landed (a lost answer).
                        discardStalled(started) { up.deleteEach(listOf(it)) }
                        return logoNotUp(uploaded.message)
                    }
                }
                var sent = false
                try {
                    val link = try {
                        l.ofSentFile(path) ?: return SettingsSave.Failed(engine.uploadStalledWords(change.source.fileName).orEmpty(), LOGO_UPLOAD_FAILED_CODE)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        return logoNotUp(engine.failureReason(e))
                    }
                    val fields = engine.companyLogoWriteFields(link) ?: return SettingsSave.RulesUnavailable
                    // The last point a Discard can stop it: past here the write is Firestore's.
                    currentCoroutineContext().ensureActive()
                    return write(session, RulebookWrite(fields.set, fields.remove), fields.serverTimeFields, fields.withWriteMetadata, NotSaved.COMPANY) { sent = true }
                } catch (e: CancellationException) {
                    // Only while nothing points at it: once the write is sent, the new link is (or will be) stored.
                    if (!sent) withContext(NonCancellable) { up.deleteEach(listOf(path)) }
                    throw e
                }
            }
        }
        return writeLogo(session, url)
    }

    private suspend fun writeLogo(session: Session, url: String): SettingsSave {
        val fields = engine.companyLogoWriteFields(url) ?: return SettingsSave.RulesUnavailable
        return write(session, RulebookWrite(fields.set, fields.remove), fields.serverTimeFields, fields.withWriteMetadata, NotSaved.COMPANY)
    }

    // MARK: Currency

    /** Saves the currency: `organizationCurrencyWriteFields(code)` (`currencyCode`, `currency`, `settings.currencyCode`). */
    override suspend fun saveCurrency(session: Session, code: String): SettingsSave {
        refusal(session, OrgSettingsSave.Currency)?.let { return it }
        val answer = engine.organizationCurrencyWriteFields(code) ?: return SettingsSave.RulesUnavailable
        // The picker offers only `CURRENCY_OPTIONS`; a code the rulebook does not list has no words of its own, so the
        // page says the rules could not be read rather than iOS's Swift sentence.
        val fields = answer.value ?: return SettingsSave.RulesUnavailable
        return write(session, RulebookWrite(fields), sentence = NotSaved.CURRENCY)
    }

    // MARK: Working hours & overtime

    /**
     * The check iOS makes before a working-hours save (`validateDerivedPayrollTimePolicy`): the policy as it will be
     * saved (`withDerivedWeekdayPaidHours`) against the one the page loaded ([previous]). Null when it may be saved.
     */
    suspend fun hoursError(policy: JsonObject, previous: JsonObject?): HoursCheck? {
        val derived = engine.withDerivedWeekdayPaidHours(policy) ?: return null
        val error = engine.validatePayrollTimePolicy(derived, previous) ?: return null
        return HoursCheck(error.value)
    }

    /** `validatePayrollTimePolicy`'s answer: its sentence, or null when the policy may be saved. */
    data class HoursCheck(val message: String?)

    /**
     * Applies [policy] from today (`payrollTimePolicyApplyNowWriteFields`). [base] is the organisation document the page
     * loaded, [previous] the policy it showed. One transaction, as iOS `runPayrollPolicyTransaction`: read the organisation,
     * refuse when the working hours changed meanwhile (`payrollTimePolicySaveConflict` → `PAYROLL_POLICY_STALE_SAVE_MESSAGE`),
     * build the fields from the fresh document, write them with the metadata.
     */
    override suspend fun applyHoursNow(session: Session, base: JsonObject, previous: JsonObject, policy: JsonObject): SettingsSave {
        refusal(session, OrgSettingsSave.Hours)?.let { return it }
        val check = hoursError(policy, previous) ?: return SettingsSave.RulesUnavailable
        check.message?.let { return SettingsSave.Invalid(it) }
        return hoursTransaction(session, base, NotSaved.HOURS) { live, today ->
            engine.payrollTimePolicyApplyNowWriteFields(live, policy, today, session.timeZone)?.let { Built.Fields(it) } ?: Built.NoAnswer
        }
    }

    /**
     * Schedules [policy] from [effectiveFrom] (`YYYY-MM-DD`, as typed): `payrollTimePolicyScheduleDateError` then
     * `payrollTimePolicyScheduleWriteFields`, in the same transaction as [applyHoursNow].
     */
    override suspend fun scheduleHours(session: Session, base: JsonObject, previous: JsonObject, policy: JsonObject, effectiveFrom: String): SettingsSave {
        refusal(session, OrgSettingsSave.Hours)?.let { return it }
        val check = hoursError(policy, previous) ?: return SettingsSave.RulesUnavailable
        check.message?.let { return SettingsSave.Invalid(it) }
        val day = today(session) ?: return SettingsSave.RulesUnavailable
        val dateError = engine.payrollTimePolicyScheduleDateError(effectiveFrom, day) ?: return SettingsSave.RulesUnavailable
        dateError.value?.let { return SettingsSave.Invalid(it) }
        return hoursTransaction(session, base, NotSaved.HOURS_SCHEDULE) { live, today ->
            val dated = engine.payrollTimePolicyScheduleDateError(effectiveFrom, today) ?: return@hoursTransaction Built.NoAnswer
            dated.value?.let { return@hoursTransaction Built.Refused(it) }
            val answer = engine.payrollTimePolicyScheduleWriteFields(live, policy, effectiveFrom, today, session.timeZone)
                ?: return@hoursTransaction Built.NoAnswer
            answer.value?.let { Built.Fields(it) } ?: Built.NoAnswer
        }
    }

    /** Cancels the scheduled change (`payrollTimePolicyCancelScheduleWriteFields`), in the same transaction. */
    override suspend fun cancelScheduledHours(session: Session, base: JsonObject): SettingsSave {
        refusal(session, OrgSettingsSave.Hours)?.let { return it }
        return hoursTransaction(session, base, NotSaved.HOURS_CANCEL) { live, today ->
            engine.payrollTimePolicyCancelScheduleWriteFields(live, today, session.timeZone)?.let { Built.Fields(it) } ?: Built.NoAnswer
        }
    }

    private sealed interface Built {
        data class Fields(val fields: JsonObject) : Built
        data class Refused(val message: String) : Built
        data object NoAnswer : Built
    }

    private suspend fun hoursTransaction(session: Session, base: JsonObject, sentence: String, build: suspend (JsonObject, String) -> Built): SettingsSave {
        val path = path(session)
        val result = writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) {
            // The organisation is always there while the session is open; a missing one gets the rulebook's words.
            val live = read(path) ?: return@transaction (missingOrganisation() ?: noAnswer())
            val today = today(session) ?: noAnswer()
            val stale = engine.payrollTimePolicySaveConflict(base, live, session.timeZone) ?: noAnswer()
            stale.value?.let { return@transaction SettingsSave.Invalid(it) }
            when (val built = build(live, today)) {
                Built.NoAnswer -> noAnswer()
                is Built.Refused -> SettingsSave.Invalid(built.message)
                is Built.Fields -> {
                    update(path, RulebookWrite(built.fields), withMetadata = true)
                    SettingsSave.Saved
                }
            }
        }
        return result.outcome(sentence)
    }

    // MARK: Schedule options

    /**
     * Saves `settings.myScheduleOptions`: what the page changed over the stored options (`settingsWithMyChanges`; the own
     * places are a set, so one somebody else just added stays), as `scheduleOptionsWriteFields` writes them.
     */
    override suspend fun saveScheduleOptions(session: Session, draft: ScheduleOptionsDraft, opened: ScheduleOptionsDraft?): SettingsSave {
        refusal(session, OrgSettingsSave.Schedule)?.let { return it }
        return overStored(session, sentence = null) { live ->
            val stored = engine.scheduleOptionsWriteFields((live[SETTINGS] as? JsonObject)?.get(MY_SCHEDULE_OPTIONS) as? JsonObject ?: JsonObject(emptyMap())) ?: noAnswer()
            val merged = engine.settingsWithMyChanges(opened?.json(), stored, draft.json(), sets = listOf(CUSTOM_ITEMS)) ?: noAnswer()
            val written = engine.scheduleOptionsWriteFields(merged) ?: noAnswer()
            PageSave.Write(RulebookWrite(JsonObject(mapOf(SCHEDULE_OPTIONS to written))))
        }
    }

    // MARK: Material cut-off

    /**
     * Saves the cut-off at `settings.materialCutOff` (`materialCutOffToFirestore`): what the page changed over the stored one
     * (`settingsWithMyChanges`). [stored] is `resolveMaterialCutOffClock`'s as the page heard it: without a new time its own
     * is not a change. What is written is `parseMaterialCutOff`'s reading of the choice, so the rulebook has the last word on
     * the time.
     */
    override suspend fun saveCutOff(session: Session, stored: JsonObject, draft: CutOffDraft, opened: CutOffDraft?): SettingsSave {
        refusal(session, OrgSettingsSave.CutOff)?.let { return it }
        return overStored(session, NotSaved.CUT_OFF) { live ->
            val now = engine.resolveMaterialCutOffClock(live[SETTINGS] as? JsonObject) ?: noAnswer()
            val merged = engine.settingsWithMyChanges(opened?.over(stored), now, draft.over(stored)) ?: noAnswer()
            val clock = engine.parseMaterialCutOff(merged) ?: noAnswer()
            val written = engine.materialCutOffToFirestore(clock) ?: noAnswer()
            PageSave.Write(RulebookWrite(JsonObject(mapOf(MATERIAL_CUT_OFF to written))))
        }
    }

    /** The cut-off as chosen, over the clock the page started from. */
    private fun CutOffDraft.over(clock: JsonObject) = JsonObject(clock + mapOf(
        "materialOrderCutOff" to JsonPrimitive(on),
        "materialCutOffOnSaturday" to JsonPrimitive(saturday),
        "materialCutOffOnSunday" to JsonPrimitive(sunday),
    ) + minutes?.let(::cutOffClock).orEmpty())

    /** Minutes of the day as the stored hour and minute (iOS `minutes / 60`, `minutes % 60`). */
    private fun cutOffClock(minutes: Int): Map<String, JsonElement> =
        mapOf("materialCutOffHour" to JsonPrimitive(minutes / 60), "materialCutOffMinute" to JsonPrimitive(minutes % 60))

    override suspend fun cutOffTimes(): List<OrgChoice>? {
        val times = engine.settingsClockOptions() ?: return null
        val titles = engine.formatMaterialCutOffClocks(times.map { JsonObject(cutOffClock(it)) }) ?: return null
        return times.zip(titles) { minutes, title -> OrgChoice(minutes.toString(), title) }
    }

    // MARK: Annual leave defaults

    override suspend fun withLeaveStart(draft: LeaveDefaultsDraft, month: Int): LeaveDefaultsDraft? =
        engine.leaveYearEndMonth(month)?.let { draft.copy(startMonth = month, endMonth = it) }

    override suspend fun withLeaveEnd(draft: LeaveDefaultsDraft, month: Int): LeaveDefaultsDraft? =
        engine.leaveYearStartMonth(month)?.let { draft.copy(startMonth = it, endMonth = month) }

    /**
     * Saves the company's leave defaults and bank holiday region: exactly `annualLeaveDefaultsWriteFields`' fields, as web
     * and iOS `updateOrganizationAnnualLeaveSettings`, once `annualLeaveDaysPerYearCheck` has read the days typed (asked
     * first, as web: an empty box is refused, never saved as the default). The cap is `parseMaxCarryOverDays`' and only
     * counts with carrying over on (off writes "no cap", as both apps). Only what the page changed goes over the stored
     * defaults (`settingsWithMyChanges`), and the region only when it was changed here.
     */
    override suspend fun saveLeaveDefaults(session: Session, draft: LeaveDefaultsDraft, opened: LeaveDefaultsDraft?): SettingsSave {
        refusal(session, OrgSettingsSave.Leave)?.let { return it }
        val mine = when (val read = leaveDefaults(draft)) {
            null -> return SettingsSave.RulesUnavailable
            is ReadLeave.Refused -> return SettingsSave.Invalid(read.message)
            is ReadLeave.Defaults -> read.fields
        }
        val before = opened?.let { (leaveDefaults(it) ?: return SettingsSave.RulesUnavailable) as? ReadLeave.Defaults }
        val region = draft.regionId.takeIf { it != opened?.regionId }
        return overStored(session, NotSaved.LEAVE_DEFAULTS) { live ->
            val stored = engine.parseAnnualLeaveDefaults(live[LEAVE_DEFAULTS] as? JsonObject) ?: noAnswer()
            val merged = engine.settingsWithMyChanges(before?.fields, stored, mine) ?: noAnswer()
            when (val fields = engine.annualLeaveDefaultsWriteFields(merged, region.orEmpty())) {
                null -> noAnswer()
                is LeaveDefaultsWrite.Refused -> PageSave.Refused(fields.message)
                is LeaveDefaultsWrite.Fields -> PageSave.Write(RulebookWrite(fields.set))
            }
        }
    }

    private sealed interface ReadLeave {
        data class Defaults(val fields: JsonObject) : ReadLeave
        data class Refused(val message: String) : ReadLeave
    }

    /** The boxes of [draft] as the rulebook reads them; null without an answer. */
    private suspend fun leaveDefaults(draft: LeaveDefaultsDraft): ReadLeave? {
        val days = when (val check = engine.annualLeaveDaysPerYearCheck(draft.days)) {
            null -> return null
            is LeaveDaysCheck.Refused -> return ReadLeave.Refused(check.message)
            is LeaveDaysCheck.Days -> check.days
        }
        val cap = if (draft.carriesOver) engine.parseMaxCarryOverDays(draft.maxCarry.trim().replace(',', '.')) ?: return null else Answered(null)
        return ReadLeave.Defaults(JsonObject(mapOf(
            "daysPerYear" to JsonPrimitive(days),
            "startMonth" to JsonPrimitive(draft.startMonth),
            "endMonth" to JsonPrimitive(draft.endMonth),
            "carriesOver" to JsonPrimitive(draft.carriesOver),
            // Given every time: null is "no cap", so an old cap never stays behind.
            "maxCarryOverDays" to (cap.value?.let(::JsonPrimitive) ?: JsonNull),
        )))
    }

    // MARK: Payment runs & timesheets

    /** A typed day as the rulebook takes it: a whole number when it is one, else the text (which the rulebook refuses). */
    private fun day(text: String): JsonElement = text.trim().toIntOrNull()?.let(::JsonPrimitive) ?: JsonPrimitive(text.trim())

    /** iOS `paymentRunWindow()`: the window `paymentRunHistoryAfterChange` compares. */
    private fun window(settings: JsonObject): JsonObject = JsonObject(mapOf(
        "paymentRunMode" to (settings["paymentRunMode"] ?: JsonNull),
        "ranges" to JsonArray((settings["paymentRunDateRanges"] as? JsonArray).orEmpty().map { r ->
            val o = r as? JsonObject
            JsonObject(mapOf("startDay" to (o?.get("startDay") ?: JsonNull), "endDay" to (o?.get("endDay") ?: JsonNull)))
        }),
        "recurringRunStartDay" to (settings["recurringRunStartDay"] ?: JsonNull),
        "recurringRunEndDay" to (settings["recurringRunEndDay"] ?: JsonNull),
    ))

    /**
     * The page's settings as the rulebook takes them (the draft's fields only), for `paymentRunSettingsAfterModeChange`,
     * `activePaymentRunSummary` (which reads them through `parseInvoicing`), `paymentRunMonthCoverage` and
     * `validateInvoicingSettings` while the page is changed.
     */
    private fun draftSettings(draft: PayRunsDraft): JsonObject = JsonObject(mapOf(
        "paymentRunMode" to JsonPrimitive(draft.runMode),
        "paymentDateMode" to JsonPrimitive(draft.payDateMode),
        "paymentRunDateRanges" to JsonArray(draft.ranges.map { (start, end) -> JsonObject(mapOf("startDay" to day(start), "endDay" to day(end))) }),
        // As Save passes them ([payRunSettings]).
        "paymentDates" to JsonArray(draft.paymentDates.map { JsonPrimitive(it.trim()) }),
        "recurringRunStartDay" to JsonPrimitive(draft.recurringStart),
        "recurringRunEndDay" to JsonPrimitive(draft.recurringEnd),
        "recurringPaymentDay" to JsonPrimitive(draft.recurringPayDay),
        "noteToUsers" to JsonPrimitive(draft.note),
        "timesheetSubmission" to draft.timesheetSubmission,
    ))

    /** [draft] with the switched settings' modes, ranges, payment dates and reminders (days back as text). Null: another shape. */
    private fun fromSettings(draft: PayRunsDraft, settings: JsonObject): PayRunsDraft? {
        fun text(v: JsonElement?): String? = when {
            v is JsonPrimitive && v.isString -> v.content
            v is JsonPrimitive -> v.content.toDoubleOrNull()?.let { d -> if (d % 1.0 == 0.0) d.toLong().toString() else v.content }
            else -> null
        }
        val ranges = (settings["paymentRunDateRanges"] as? JsonArray)?.map { r ->
            val o = r as? JsonObject ?: return null
            (text(o["startDay"]) ?: return null) to (text(o["endDay"]) ?: return null)
        } ?: return null
        return draft.copy(
            runMode = settings.text("paymentRunMode") ?: return null,
            payDateMode = settings.text("paymentDateMode") ?: return null,
            ranges = ranges,
            paymentDates = (settings["paymentDates"] as? JsonArray)?.map { text(it) ?: return null } ?: return null,
            timesheetSubmission = settings["timesheetSubmission"] as? JsonArray ?: return null,
        )
    }

    /**
     * The settings iOS `canonicalInvoicingSettings()` hands the rulebook: [previous] (`parseInvoicing` of the server copy)
     * with the page's choices, and no line manager reminder (iOS's Swift settings do not carry it; it is written by
     * `lineManagerReminderWriteFields`). The run mode and its payment date setting are the draft's, which only
     * `paymentRunSettingsAfterModeChange` changes ([withRunMode]), so the pair always changes together.
     */
    fun payRunSettings(previous: JsonObject, draft: PayRunsDraft): JsonObject = JsonObject(previous + mapOf(
        "paymentRunMode" to JsonPrimitive(draft.runMode),
        "paymentDateMode" to JsonPrimitive(draft.payDateMode),
        "paymentRunDateRanges" to JsonArray(draft.ranges.map { (start, end) -> JsonObject(mapOf("startDay" to day(start), "endDay" to day(end))) }),
        "paymentDates" to JsonArray(draft.paymentDates.map { JsonPrimitive(it.trim()) }),
        "recurringRunStartDay" to JsonPrimitive(draft.recurringStart),
        "recurringRunEndDay" to JsonPrimitive(draft.recurringEnd),
        "recurringPaymentDay" to JsonPrimitive(draft.recurringPayDay),
        "noteToUsers" to JsonPrimitive(draft.note),
        "timesheetSubmission" to draft.timesheetSubmission,
        "lineManagerReminderDaysBeforePayday" to JsonNull,
    ))

    /**
     * Saves Payment runs & timesheets, as iOS `updateOrganizationInvoicingSettings`: the server copy of `invoicing` first,
     * the payment-run history from it (`paymentRunHistoryAfterChange` on today's organisation day), `validateInvoicingSettings`,
     * `invoicingToFirestore`, then the line manager reminder (`lineManagerReminderWriteFields`, only when [reminderChanged])
     * and the PAYE payday (`payePaydayWriteFields`, only when [payeChanged]) in the same partial update.
     *
     * Field paths only (`invoicing.{key}`). With no `invoicing` map on the server yet it is read as an empty one, as web
     * `saveInvoicingSettings`: the paths then make the map iOS writes whole. The server
     * copy is read in a transaction (iOS reads it with `getDocument(source: .server)` and then `updateData`).
     */
    override suspend fun savePayRuns(session: Session, draft: PayRunsDraft, opened: PayRunsDraft?, reminderChanged: Boolean, payeChanged: Boolean): SettingsSave {
        refusal(session, OrgSettingsSave.PayRuns)?.let { return it }
        if (reminderChanged) {
            val reminder = engine.lineManagerReminderDaysValidationError(draft.reminderDays) ?: return SettingsSave.RulesUnavailable
            reminder.value?.let { return SettingsSave.Invalid(it) }
        }
        val payeDay = if (payeChanged) {
            val error = engine.payePaydayValidationError(day(draft.payePayday)) ?: return SettingsSave.RulesUnavailable
            error.value?.let { return SettingsSave.Invalid(it) }
            draft.payePayday.trim().toIntOrNull() ?: return SettingsSave.RulesUnavailable
        } else null
        val path = path(session)
        val result = writer.transaction(session.uid, SyncWriteTrigger.USER_ACTION) {
            val live = read(path) ?: return@transaction (missingOrganisation() ?: noAnswer())
            val stored = live[INVOICING] as? JsonObject ?: JsonObject(emptyMap())
            val today = today(session) ?: noAnswer()
            val previous = engine.parseInvoicing(stored) ?: noAnswer()
            // Only what the page changed, over the runs as they are stored now (1.190.0, point 44).
            val edited = engine.settingsWithMyChanges(
                opened?.let { payRunSettings(previous, it) }, JsonObject(previous + ("lineManagerReminderDaysBeforePayday" to JsonNull)), payRunSettings(previous, draft),
            ) ?: noAnswer()
            val mode = edited.text("paymentRunMode") ?: noAnswer()
            // 1.146.0 (P116): Save always writes `paymentRunSettingsAfterModeChange(...).saved` for the mode saved, the
            // reminders rebuilt for it (web Save: `syncedTimesheetSubmission(draft)` on every save, a switch or not).
            val next = engine.paymentRunSettingsAfterModeChange(edited, mode)?.saved ?: noAnswer()
            val history = engine.paymentRunHistoryAfterChange(
                window(previous), window(next), previous["paymentRunHistory"] as? JsonArray ?: JsonArray(emptyList()), today,
            ) ?: noAnswer()
            val settings = JsonObject(next + mapOf("paymentRunHistory" to history))
            val invalid = engine.validateInvoicingSettings(settings) ?: noAnswer()
            invalid.value?.let { return@transaction SettingsSave.Invalid(it) }
            val written = engine.invoicingToFirestore(settings) ?: noAnswer()
            val fields = LinkedHashMap<String, JsonElement>()
            written.forEach { (key, value) -> fields["$INVOICING.$key"] = value }
            if (reminderChanged) {
                engine.lineManagerReminderWriteFields(stored, draft.reminderDays)?.let(fields::putAll) ?: noAnswer()
            }
            if (payeDay != null) {
                val source = JsonObject(mapOf(INVOICING to stored))
                val payday = engine.payePaydayWriteFields(source, payeDay, today) ?: noAnswer()
                payday.value?.let(fields::putAll) ?: run {
                    // Null also means "already this payday"; anything else is a rule that did not answer (iOS throws).
                    val current = engine.payePayday(source) ?: noAnswer()
                    if (current.value != payeDay) noAnswer()
                }
            }
            update(path, RulebookWrite(JsonObject(fields)), withMetadata = true)
            SettingsSave.Saved
        }
        return result.outcome(NotSaved.PAY_RUNS)
    }

    // MARK: Warnings

    /**
     * The draft's scan window as iOS `warningScanWindow` works it out for the page (`clashScanDays` over the draft's mode
     * and days and the organisation's payment runs), its fallback notice, and each weekend day as shown and as checked.
     */
    override suspend fun warningsPreview(draft: WarningsDraft, organization: JsonObject, policy: JsonObject, timeZone: String): WarningsPreview? {
        val invoicing = engine.parseInvoicing(organization[INVOICING] as? JsonObject) ?: return null
        val window = engine.clashScanDays(JsonObject(mapOf(
            "referenceIso" to JsonPrimitive(DailyOverviewInput.iso(nowMs())),
            "timeZone" to JsonPrimitive(timeZone),
            "clashLookaheadMode" to JsonPrimitive(draft.mode),
            "clashLookaheadDays" to JsonPrimitive(draft.days),
            "paymentRunMode" to (invoicing["paymentRunMode"] ?: JsonNull),
            "ranges" to (invoicing["paymentRunDateRanges"] ?: JsonArray(emptyList())),
            "recurringRunStartDay" to (invoicing["recurringRunStartDay"] ?: JsonNull),
            "recurringRunEndDay" to (invoicing["recurringRunEndDay"] ?: JsonNull),
        )))
        // iOS `warningScanWindow.fallbackReason`: the window's own reason, else the parsed one (`clashLookaheadDaysFallback`).
        val reason = window?.text("fallbackReason") ?: draft.fallback
        val notice = reason?.let { (engine.warningLookaheadFallbackNotice(it) ?: return null).value }
        val parsed = engine.parseWeekendCoverage(draft.coverage?.json(), draft.includeWeekends) ?: return null
        val shown = WeekendCoverDraft.of(parsed) ?: return null
        suspend fun resolved(day: String): CoverDraft? =
            CoverDraft.of(engine.resolveWeekendCoverageDay(parsed, draft.includeWeekends, policy, day))
        return WarningsPreview(
            firstDay = window?.text("startDayKey"),
            lastDay = window?.text("endDayKey"),
            fallbackNotice = notice,
            shown = shown,
            saturday = resolved(WeekendCoverDraft.SATURDAY) ?: return null,
            sunday = resolved(WeekendCoverDraft.SUNDAY) ?: return null,
        )
    }

    /**
     * iOS `WarningExcludedUsersPickerView.currentPeople`: `listedCurrentLabourPeople` (never an anonymised deleted
     * profile), then only `rosterSegment` "active" (never a pending invite or an inactive person), sorted by name; each
     * with `personIdSet` over the whole roster. Unlike iOS, no answer is no list (iOS falls back to the active accounts).
     * After them everybody else in [users], not [ExcludablePerson.current], to name the ids already stored, and [hiddenIds]
     * ([Live.Rows.hiddenIds]) as `UNKNOWN_PERSON_LABEL`: they still work here (web `excludedUsersPickerRows`).
     */
    override suspend fun excludablePeople(users: List<JsonObject>, hiddenIds: Set<String>): List<ExcludablePerson>? {
        val listed = engine.listedCurrentLabourPeople(users) ?: return null
        val segments = engine.rosterSegments(listed) ?: return null
        val current = listed.filterIndexed { i, _ -> segments[i] == ACTIVE }
        val ids = engine.personIdSets(current, users) ?: return null
        fun row(person: JsonObject, ids: List<String>, current: Boolean): ExcludablePerson {
            val id = person.text("id").orEmpty()
            val email = person.text("email").orEmpty()
            return ExcludablePerson(
                id = id,
                name = person.text("displayName")?.trim()?.ifEmpty { null } ?: email,
                email = email,
                ids = (ids + id).map { it.trim().lowercase() }.toSet(),
                current = current,
            )
        }
        val offered = current.mapIndexed { i, person -> row(person, ids[i].toList(), current = true) }.sortedBy { it.name.lowercase() }
        val offeredIds = offered.map { it.id }.toSet()
        val unknown = if (hiddenIds.isEmpty()) "" else engine.textConstant("UNKNOWN_PERSON_LABEL") ?: return null
        return offered + users.filter { it.text("id") !in offeredIds }.map { row(it, emptyList(), current = false) } +
            hiddenIds.map { ExcludablePerson(it, unknown, "", setOf(it.trim().lowercase()), current = false, hidden = true) }
    }

    /**
     * Saves the warning settings, as iOS `updateOrganizationWarningDetectionSettings`: `warningDetectionToFirestore` of
     * what the page changed over the stored settings (`settingsWithMyChanges`), written as `warningDetection.{key}` paths (never the nested `settings.warningDetection`). A changed or
     * saved `weekendCoverage` goes in through `parseWeekendCoverage` first, so a typed time that is not one is never
     * stored (iOS's time field puts the last value back instead).
     */
    override suspend fun saveWarnings(session: Session, draft: WarningsDraft, opened: WarningsDraft?): SettingsSave {
        refusal(session, OrgSettingsSave.Warnings)?.let { return it }
        val mine = detection(draft) ?: return SettingsSave.RulesUnavailable
        val before = opened?.let { detection(it) ?: return SettingsSave.RulesUnavailable }
        return overStored(session, NotSaved.WARNINGS) { live ->
            val raw = (engine.storedWarningDetection(live) ?: noAnswer()).value
            val parsed = engine.parseWarningDetection(raw) ?: noAnswer()
            val now = WarningsDraft.of(parsed, coverageSaved = raw?.containsKey("weekendCoverage") == true)?.let { detection(it) } ?: noAnswer()
            val merged = engine.settingsWithMyChanges(before, now, mine, sets = listOf(EXCLUDED)) ?: noAnswer()
            val written = engine.warningDetectionToFirestore(merged) ?: noAnswer()
            PageSave.Write(RulebookWrite(JsonObject(written.mapKeys { (key, _) -> "$WARNING_DETECTION.$key" })))
        }
    }

    private suspend fun detection(draft: WarningsDraft): JsonObject? {
        val coverage = draft.coverage?.let { engine.parseWeekendCoverage(it.json(), draft.includeWeekends) ?: return null }
        return draft.json(coverage)
    }

    companion object {
        const val ADMIN = "admin"
        const val ACTIVE = "active"
        const val WARNING_DETECTION = "warningDetection"
        const val INVOICING = "invoicing"
        const val SCHEDULE_OPTIONS = "settings.myScheduleOptions"
        const val MATERIAL_CUT_OFF = "settings.materialCutOff"
        const val NOT_FOUND = "not-found"

        private const val SETTINGS = "settings"
        private const val MY_SCHEDULE_OPTIONS = "myScheduleOptions"
        private const val LEAVE_DEFAULTS = "annualLeaveDefaults"

        /** The two lists a page adds to and takes from (`settingsWithMyChanges` `sets`), as web's pages name them. */
        private const val CUSTOM_ITEMS = "customItems"
        private const val EXCLUDED = "excludedUserIdsFromUnbookedWarnings"

        private const val RECURRING_RUNS = "recurring_timeframe"

        /** The two halves of a timesheet reminder row's keys (`timesheetDeadlineDay`, `notifyDay` …). */
        private const val DEADLINE = "timesheetDeadline"
        private const val NOTIFY = "notify"

        private const val MISSING_MESSAGE = "EDIT_OF_MISSING_DOCUMENT_MESSAGE"

        /** iOS's currency preview amount (`OrgMoney.format(1250, …)`). Display only. */
        const val EXAMPLE_AMOUNT = 1250.0

        /** The stored weekday ids of `invoicing` (`recurringRunStartDay` …), Monday first. Ids only; their words are the rulebook's. */
        val WEEKDAYS = listOf("monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday")

        /** The days a payment run or a payment date is picked from (iOS `ForEach(1...31)`). */
        val MONTH_DAYS = (1..31).toList()
    }
}
