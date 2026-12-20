package us.projectplanner.android.data

import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.LateServerAnswer
import us.projectplanner.android.data.write.ServerConfirmation
import us.projectplanner.android.data.write.RulebookWrite
import us.projectplanner.android.data.write.TransactionResult
import us.projectplanner.android.data.write.WriteResult
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.SyncWriteTrigger
import us.projectplanner.android.rulebook.editOfMissingDocumentIsRefused
import us.projectplanner.android.rulebook.textConstant
import us.projectplanner.android.rulebook.bankHolidayRegionsForCountry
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
import us.projectplanner.android.rulebook.weekdayPaidDayPreview
import us.projectplanner.android.rulebook.weekendDayPreview
import us.projectplanner.android.rulebook.companyDetailsValidationError
import us.projectplanner.android.rulebook.companyDetailsWriteFields
import us.projectplanner.android.rulebook.dayKeyInOrganizationZone
import us.projectplanner.android.rulebook.invoicingToFirestore
import us.projectplanner.android.rulebook.lineManagerReminderDaysValidationError
import us.projectplanner.android.rulebook.lineManagerReminderWriteFields
import us.projectplanner.android.rulebook.materialCutOffToFirestore
import us.projectplanner.android.rulebook.normalizeBankHolidayRegionId
import us.projectplanner.android.rulebook.organizationCurrencyWriteFields
import us.projectplanner.android.rulebook.parseInvoicing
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
import us.projectplanner.android.rulebook.postcodeInputValue
import us.projectplanner.android.rulebook.validateInvoicingSettings
import us.projectplanner.android.rulebook.validatePayrollTimePolicy
import us.projectplanner.android.rulebook.withDerivedWeekdayPaidHours

/** One Organisation settings page that saves (the rulebook's `OFFLINE_ACTIONS` id for each, all online only). */
enum class OrgSettingsSave(val actionId: String) {
    Company("settings.company_details"),
    Currency("settings.currency"),
    Hours("settings.working_hours_overtime"),
    Schedule("settings.schedule_options"),
    CutOff("settings.material_order_cut_off"),
    PayRuns("settings.payment_runs"),
}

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

    /** Payment runs: the server has no `invoicing` map yet, so the page stays read only until P111 (d). */
    data object ReadOnly : SettingsSave

    /** The server refused it or it could not be sent; [message] is Firestore's, [code] its error code text. */
    data class Failed(val message: String, val code: String? = null) : SettingsSave

    /**
     * The server did not answer within `FirestoreWriter.SERVER_ANSWER_LIMIT_MILLIS` (known issue #128): saved on this
     * phone, waiting for the server. [confirmation] gives the final answer ([Saved] or the refusal) when it comes.
     */
    data class WaitingForServer(val confirmation: ServerConfirmation<SettingsSave>) : SettingsSave
}

/**
 * Company details as typed (iOS `CompanyDetailsEditView`'s fields). The postcode is shown while typing as the rulebook's
 * `postcodeInputValue` gives it (iOS `UKPostcodeText.inputValue`) and saved as it then stands, as iOS; the map centre (`defaultLatitude` / `defaultLongitude`) and the logo are not part of it (P111 (b), (e);
 * known issue #73).
 */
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
)

/** Schedule options as edited (iOS `MyScheduleOptions`): the three standard rows and the custom items with their switches. */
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

/** The material cut-off switches (Q43: the time is kept as stored until P23 item 27). */
data class CutOffDraft(val on: Boolean = true, val saturday: Boolean = false, val sunday: Boolean = false)

/**
 * Payment runs & timesheets as edited (iOS `OrganizationInvoicingSettings` on `OrganisationInvoicingSettingsView`). Days
 * are kept as typed; the rulebook checks them (`validateInvoicingSettings`). [timesheetSubmission] is the rulebook's rows
 * (`parseInvoicing`), moved by `timesheetSubmissionAfterPaymentDayChange` / `…WeekdayChange` when a payment day changes.
 */
data class PayRunsDraft(
    /** `date_ranges` or `recurring_timeframe`, as stored: shown only, never changed on Android (P116, known issue #73). */
    val runMode: String = "date_ranges",
    /** `specific_dates` or `recurring_date`, as stored: shown only, never changed on Android (P116). */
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
)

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
)

/** The Payment runs page's choices: the weekdays (`capitalizeTimesheetWeekday`) and `LINE_MANAGER_REMINDER_DAYS_OPTIONS`. */
data class PayRunChoices(val weekdays: List<OrgChoice>, val reminderDays: List<Int>)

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

    suspend fun currencyChoices(): List<CurrencyChoice>?

    suspend fun hoursPreview(policy: JsonObject, loaded: JsonObject, timeZone: String): HoursPreview?

    /** The draft as `scheduleOptionsWriteFields` will write it (trimmed, de-duplicated), for the list after Add. */
    suspend fun cleanedScheduleOptions(draft: ScheduleOptionsDraft): ScheduleOptionsDraft?

    suspend fun payRunChoices(): PayRunChoices?

    /** `lineManagerReminderSummary(days)`. */
    suspend fun reminderSummary(days: Int): String?

    /** Payment date [index] typed as [text]: the draft with its timesheet row moved (`timesheetSubmissionAfterPaymentDayChange`). */
    suspend fun withPaymentDate(draft: PayRunsDraft, index: Int, text: String): PayRunsDraft

    /** The recurring payment weekday changed: the first timesheet row moved (`timesheetSubmissionAfterPaymentWeekdayChange`). */
    suspend fun withRecurringPayDay(draft: PayRunsDraft, weekday: String): PayRunsDraft

    suspend fun saveCompany(session: Session, saved: JsonObject, draft: CompanyDraft): SettingsSave

    suspend fun saveCurrency(session: Session, code: String): SettingsSave

    suspend fun applyHoursNow(session: Session, base: JsonObject, previous: JsonObject, policy: JsonObject): SettingsSave

    suspend fun scheduleHours(session: Session, base: JsonObject, previous: JsonObject, policy: JsonObject, effectiveFrom: String): SettingsSave

    suspend fun cancelScheduledHours(session: Session, base: JsonObject): SettingsSave

    suspend fun saveScheduleOptions(session: Session, draft: ScheduleOptionsDraft): SettingsSave

    suspend fun saveCutOff(session: Session, stored: JsonObject, draft: CutOffDraft): SettingsSave

    suspend fun savePayRuns(session: Session, draft: PayRunsDraft, reminderChanged: Boolean, payeChanged: Boolean): SettingsSave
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
 * Not here: Warnings (read only until P26 item 38, known issue #20), annual leave defaults (P111 (a), P113), the logo
 * (P111 (b)), the map centre (P111 (e)) and the cut-off time (P23 item 27). Known issue #73 lists every difference.
 */
class OrganisationSettingsEditor(
    private val engine: RulebookEngine,
    private val writer: FirestoreWriter,
    private val gate: OfflineGate,
    override val online: StateFlow<Boolean>,
    private val nowMs: () -> Long = System::currentTimeMillis,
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
        return CompanyChoices(countries, regions, prompt.text("message")?.takeIf { prompt.flag("required") == true })
    }

    private fun JsonObject.choice(idKey: String): OrgChoice? = OrgChoice(text(idKey) ?: return null, text("title") ?: return null)

    override suspend fun defaultRegion(countryCode: String): String? =
        engine.defaultBankHolidayRegionForCountry(countryCode)?.let { it.value.orEmpty() }

    override suspend fun postcodeInput(text: String): String? = engine.postcodeInputValue(text)

    override suspend fun currencyChoices(): List<CurrencyChoice>? = engine.currencyOptions()?.map { o ->
        val code = o.text("code") ?: return null
        CurrencyChoice(code, o.text("title") ?: return null, o.text("symbol") ?: return null, engine.formatMoney(EXAMPLE_AMOUNT, code) ?: return null)
    }

    override suspend fun hoursPreview(policy: JsonObject, loaded: JsonObject, timeZone: String): HoursPreview? {
        val check = hoursError(policy, loaded) ?: return null
        return HoursPreview(
            error = check.message,
            paidDayLine = engine.weekdayPaidDayPreview(policy)?.text("line"),
            saturday = engine.weekendDayPreview(policy, "saturday", timeZone)?.text("summary"),
            sunday = engine.weekendDayPreview(policy, "sunday", timeZone)?.text("summary"),
        )
    }

    override suspend fun cleanedScheduleOptions(draft: ScheduleOptionsDraft): ScheduleOptionsDraft? =
        engine.scheduleOptionsWriteFields(draft.json())?.let(ScheduleOptionsDraft::of)

    override suspend fun payRunChoices(): PayRunChoices? {
        val weekdays = WEEKDAYS.map { OrgChoice(it, engine.capitalizeTimesheetWeekday(it) ?: return null) }
        return PayRunChoices(weekdays, engine.lineManagerReminderDaysOptions() ?: return null)
    }

    override suspend fun reminderSummary(days: Int): String? = engine.lineManagerReminderSummary(JsonPrimitive(days))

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

    private suspend fun write(session: Session, write: RulebookWrite): SettingsSave {
        val late = LateServerAnswer()
        val r = writer.update(
            path(session), write, session.uid, SyncWriteTrigger.USER_ACTION, withMetadata = true, wait = null,
            onSettledAfterTimeout = late.onSettled,
        )
        if (r != WriteResult.PendingSync) return answer(r)
        // No answer within the limit (known issue #128): the page waits for the server's late answer.
        return SettingsSave.WaitingForServer(ServerConfirmation { late.await()?.let { answer(writer.outcomeOf(it)) } ?: SettingsSave.Saved })
    }

    private fun answer(r: WriteResult): SettingsSave = when (r) {
        WriteResult.Saved -> SettingsSave.Saved
        WriteResult.NothingToWrite -> SettingsSave.NothingToSave
        // Handled by [write] (WaitingForServer); kept so every writer answer has a page answer.
        WriteResult.PendingSync -> SettingsSave.Saved
        WriteResult.RulesUnavailable -> SettingsSave.RulesUnavailable
        WriteResult.NotAllowed -> SettingsSave.NotAllowed
        is WriteResult.Refused -> SettingsSave.Failed(r.message)
        is WriteResult.Failed -> SettingsSave.Failed(r.message, r.code)
    }

    private fun TransactionResult<SettingsSave>.outcome(): SettingsSave = when (this) {
        is TransactionResult.Committed -> value
        TransactionResult.RulesUnavailable -> SettingsSave.RulesUnavailable
        TransactionResult.NotAllowed -> SettingsSave.NotAllowed
        is TransactionResult.Failed -> SettingsSave.Failed(message, code)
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
     * (`companyDetailsRegionPrompt`). No `defaultLatitude` / `defaultLongitude` and no `companyLogoURL`: the builder leaves
     * both as stored (known issue #73).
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
     * Saves Company details: `companyDetailsValidationError` then `companyDetailsWriteFields` → `{ set, remove }`, one
     * partial update. [saved] is `parseCompanyDetails` of the live organisation (its country and region are the builder's
     * `previous`).
     */
    override suspend fun saveCompany(session: Session, saved: JsonObject, draft: CompanyDraft): SettingsSave {
        refusal(session, OrgSettingsSave.Company)?.let { return it }
        val input = companyInput(draft, saved) ?: return SettingsSave.RulesUnavailable
        val error = engine.companyDetailsValidationError(input) ?: return SettingsSave.RulesUnavailable
        error.value?.let { return SettingsSave.Invalid(it) }
        val write = RulebookWrite.fromAnswer(engine.companyDetailsWriteFields(input)) ?: return SettingsSave.RulesUnavailable
        return write(session, write)
    }

    // MARK: Currency

    /** Saves the currency: `organizationCurrencyWriteFields(code)` (`currencyCode`, `currency`, `settings.currencyCode`). */
    override suspend fun saveCurrency(session: Session, code: String): SettingsSave {
        refusal(session, OrgSettingsSave.Currency)?.let { return it }
        val answer = engine.organizationCurrencyWriteFields(code) ?: return SettingsSave.RulesUnavailable
        // The picker offers only `CURRENCY_OPTIONS`; a code the rulebook does not list has no words of its own, so the
        // page says the rules could not be read rather than iOS's Swift sentence.
        val fields = answer.value ?: return SettingsSave.RulesUnavailable
        return write(session, RulebookWrite(fields))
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
        return hoursTransaction(session, base) { live, today ->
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
        return hoursTransaction(session, base) { live, today ->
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
        return hoursTransaction(session, base) { live, today ->
            engine.payrollTimePolicyCancelScheduleWriteFields(live, today, session.timeZone)?.let { Built.Fields(it) } ?: Built.NoAnswer
        }
    }

    private sealed interface Built {
        data class Fields(val fields: JsonObject) : Built
        data class Refused(val message: String) : Built
        data object NoAnswer : Built
    }

    private suspend fun hoursTransaction(session: Session, base: JsonObject, build: suspend (JsonObject, String) -> Built): SettingsSave {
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
        return result.outcome()
    }

    // MARK: Schedule options

    /** Saves `settings.myScheduleOptions` whole: exactly `scheduleOptionsWriteFields(draft)`, never merged with the stored list. */
    override suspend fun saveScheduleOptions(session: Session, draft: ScheduleOptionsDraft): SettingsSave {
        refusal(session, OrgSettingsSave.Schedule)?.let { return it }
        val written = engine.scheduleOptionsWriteFields(draft.json()) ?: return SettingsSave.RulesUnavailable
        return write(session, RulebookWrite(JsonObject(mapOf(SCHEDULE_OPTIONS to written))))
    }

    // MARK: Material cut-off

    /**
     * Saves the cut-off switches at `settings.materialCutOff` (`materialCutOffToFirestore`). [stored] is
     * `parseMaterialCutOff` of the stored map: its time goes back unchanged (Q43, until P23 item 27).
     */
    override suspend fun saveCutOff(session: Session, stored: JsonObject, draft: CutOffDraft): SettingsSave {
        refusal(session, OrgSettingsSave.CutOff)?.let { return it }
        val prefs = JsonObject(stored + mapOf(
            "materialOrderCutOff" to JsonPrimitive(draft.on),
            "materialCutOffOnSaturday" to JsonPrimitive(draft.saturday),
            "materialCutOffOnSunday" to JsonPrimitive(draft.sunday),
        ))
        val written = engine.materialCutOffToFirestore(prefs) ?: return SettingsSave.RulesUnavailable
        return write(session, RulebookWrite(JsonObject(mapOf(MATERIAL_CUT_OFF to written))))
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
     * The settings iOS `canonicalInvoicingSettings()` hands the rulebook: [previous] (`parseInvoicing` of the server copy)
     * with the page's choices within the stored modes, and no line manager reminder (iOS's Swift settings do not carry it; it is written by
     * `lineManagerReminderWriteFields`).
     */
    fun payRunSettings(previous: JsonObject, draft: PayRunsDraft): JsonObject = JsonObject(previous + mapOf(
        // The run mode and pay-date mode are never changed here: iOS pairs them and rebuilds the ranges and timesheet
        // rows in Swift when one changes (`ensureTwoDateRanges`, `parseTimesheetSubmissionList`), which has no rulebook
        // export yet (P116, known issue #73). The stored modes are kept whatever the draft says.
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
     * Field paths only (`invoicing.{key}`): when the server has no `invoicing` map yet nothing is written
     * ([SettingsSave.ReadOnly]) — iOS then writes the whole map, an app-code choice that waits for P111 (d). The server
     * copy is read in a transaction (iOS reads it with `getDocument(source: .server)` and then `updateData`).
     */
    override suspend fun savePayRuns(session: Session, draft: PayRunsDraft, reminderChanged: Boolean, payeChanged: Boolean): SettingsSave {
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
            val stored = live[INVOICING] as? JsonObject ?: return@transaction SettingsSave.ReadOnly
            val today = today(session) ?: noAnswer()
            val previous = engine.parseInvoicing(stored) ?: noAnswer()
            val next = payRunSettings(previous, draft)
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
        return result.outcome()
    }

    companion object {
        const val ADMIN = "admin"
        const val INVOICING = "invoicing"
        const val SCHEDULE_OPTIONS = "settings.myScheduleOptions"
        const val MATERIAL_CUT_OFF = "settings.materialCutOff"
        const val NOT_FOUND = "not-found"
        private const val MISSING_MESSAGE = "EDIT_OF_MISSING_DOCUMENT_MESSAGE"

        /** iOS's currency preview amount (`OrgMoney.format(1250, …)`). Display only. */
        const val EXAMPLE_AMOUNT = 1250.0

        /** The stored weekday ids of `invoicing` (`recurringRunStartDay` …), Monday first. Ids only; their words are the rulebook's. */
        val WEEKDAYS = listOf("monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday")
    }
}
