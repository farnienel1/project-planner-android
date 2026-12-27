package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The wrappers of OrganisationSettingsWriteRules.kt that `OrganisationSettingsWriteRulesTest` does not call (bank holiday
 * regions, working hours schedules, payment runs and the PAYE payday), against the real packed rulebook. Every expected
 * value is what node answered for the same input against `canonical-business.js`. The write builders are checked
 * against the exact map the rulebook returns; none of them adds write metadata (the writer adds
 * `writeMetadataFields(uid, 'android')` after). Inputs are shaped as `OrganisationSettingsEditor` builds them.
 */
@RunWith(AndroidJUnit4::class)
class OrganisationSettingsWriteWrappersTest {
    private val engine get() = TestEngine.engine
    private val zone = "Europe/London"
    private val today = "2026-12-12"

    // MARK: - Company details: bank holiday regions

    @Test fun bankHolidayRegionsAreTheCountrys() = runTest {
        assertEquals(
            objsOf(
                """[{"id":"GB-ENG-WLS","title":"England & Wales","countryCode":"GB","subdivisionCodes":["GB-ENG","GB-WLS"]},
                    {"id":"GB-SCT","title":"Scotland","countryCode":"GB","subdivisionCodes":["GB-SCT"]},
                    {"id":"GB-NIR","title":"Northern Ireland","countryCode":"GB","subdivisionCodes":["GB-NIR"]},
                    {"id":"GB","title":"United Kingdom (all nations)","countryCode":"GB"}]""",
            ),
            engine.bankHolidayRegionsForCountry("GB"),
        )
        assertEquals(objsOf("""[{"id":"IE","title":"Ireland","countryCode":"IE"}]"""), engine.bankHolidayRegionsForCountry("ie"))
        assertEquals(emptyList<JsonObject>(), engine.bankHolidayRegionsForCountry("XX"))

        assertEquals(Answered("GB-ENG-WLS"), engine.defaultBankHolidayRegionForCountry("GB"))
        assertEquals(Answered("IE"), engine.defaultBankHolidayRegionForCountry("IE"))
        assertEquals(Answered("DE"), engine.defaultBankHolidayRegionForCountry("de"))
        assertEquals(Answered<String>(null), engine.defaultBankHolidayRegionForCountry("XX"))

        assertEquals(Answered("GB-SCT"), engine.normalizeBankHolidayRegionId("gb-sct"))
        assertEquals(Answered("IE"), engine.normalizeBankHolidayRegionId(" ie "))
        assertEquals(Answered<String>(null), engine.normalizeBankHolidayRegionId("england"))
        assertEquals(Answered<String>(null), engine.normalizeBankHolidayRegionId(null))
    }

    // MARK: - Company details: the map (P111 e)

    private val office = """"hasOfficeAddress":true,"officeAddressLine1":" 1 High Street ","officeAddressLine2":"Unit 4","officeCity":"Leeds","officeCounty":"","officePostcode":"LS1 1AA","countryCode":"GB""""

    @Test fun theWholeOfficeAddressIsLookedUp() = runTest {
        assertEquals(Answered("1 High Street, Unit 4, Leeds, LS1 1AA"), engine.companyMapCentreQuery(objOf("{$office}")))
        assertEquals(Answered<String>(null), engine.companyMapCentreQuery(objOf("""{"hasOfficeAddress":false,"countryCode":"GB"}""")))
    }

    @Test fun aMapStaysOnlyWhileTheAddressAndCountryDo() = runTest {
        val stored = objOf("""{$office,"defaultLatitude":53.79,"defaultLongitude":-1.54}""")
        assertEquals(true, engine.companyMapCentreStays(objOf("{$office}"), stored))
        assertEquals(false, engine.companyMapCentreStays(JsonObject(objOf("{$office}") + ("officeAddressLine1" to JsonPrimitive("2 High Street"))), stored))
        assertEquals(false, engine.companyMapCentreStays(objOf("{$office}"), objOf("{$office}")))
    }

    @Test fun thePlaceFoundIsStoredElseTheCapital() = runTest {
        assertEquals(objOf("""{"latitude":53.79,"longitude":-1.54}"""), engine.companyMapCentre(objOf("""{"latitude":53.79,"longitude":-1.54}"""), "GB"))
        assertEquals(objOf("""{"latitude":51.5074,"longitude":-0.1278}"""), engine.companyMapCentre(null, "GB"))
        assertEquals(objOf("""{"latitude":53.3498,"longitude":-6.2603}"""), engine.companyMapCentre(null, "ie"))
    }

    /** 1.185.0 `companyMapDefaultText` (P837): the line under Country while there is no office address. */
    @Test fun theMapDefaultIsNamed() = runTest {
        assertEquals("Map default: London, UK", engine.companyMapDefaultText("GB"))
        assertEquals("Map default: Dublin, Ireland", engine.companyMapDefaultText("ie"))
        assertEquals("Map default: country capital", engine.companyMapDefaultText("XX"))
        assertEquals("Map default: country capital", engine.companyMapDefaultText(""))
    }

    @Test fun aNewCountryAsksForItsRegion() = runTest {
        val saved = objOf("""{"countryCode":"GB","bankHolidayRegionId":"GB-ENG"}""")
        assertEquals(
            objOf(
                """{"required":true,"choices":[{"id":"IE","title":"Ireland","countryCode":"IE"}],"defaultRegionId":"IE",
                    "message":"Choose the bank holidays for Ireland."}""",
            ),
            engine.companyDetailsRegionPrompt(saved, objOf("""{"countryCode":"IE"}""")),
        )
        // The same country, one with no regions, or a saved region already of the new country: nothing to ask.
        assertEquals(objOf("""{"required":false}"""), engine.companyDetailsRegionPrompt(saved, objOf("""{"countryCode":"gb"}""")))
        assertEquals(objOf("""{"required":false}"""), engine.companyDetailsRegionPrompt(saved, objOf("""{"countryCode":"XX"}""")))
        assertEquals(
            objOf("""{"required":false}"""),
            engine.companyDetailsRegionPrompt(objOf("""{"countryCode":"GB","bankHolidayRegionId":"IE"}"""), objOf("""{"countryCode":"IE"}""")),
        )
        // Nothing saved reads as the UK.
        assertEquals(
            objOf(
                """{"required":true,"choices":[{"id":"US","title":"United States","countryCode":"US"}],"defaultRegionId":"US",
                    "message":"Choose the bank holidays for United States."}""",
            ),
            engine.companyDetailsRegionPrompt(objOf("""{"countryCode":null,"bankHolidayRegionId":null}"""), objOf("""{"countryCode":"US"}""")),
        )
    }

    // MARK: - Working hours

    private val weekend = """"saturday":{"allHoursAtMultiplierMode":false,"allHoursMultiplier":2,"definedWindowStart":"07:30","definedWindowEnd":"13:00",
        "countsAsStandardHours":8,"outsideWindowMultiplier":2,"sameAsSaturday":false,"breakPaid":true"""
    private val sunday = """"sunday":{"allHoursAtMultiplierMode":true,"allHoursMultiplier":2,"definedWindowStart":"07:30","definedWindowEnd":"16:00",
        "countsAsStandardHours":8,"outsideWindowMultiplier":2,"sameAsSaturday":false,"breakPaid":true}"""

    /** `payrollTimePolicyTimeline({}, today, zone).current`, as the page loads it. */
    private val defaultPolicy = objOf(
        """{"standardDayStart":"07:30","standardDayEnd":"16:00","unpaidBreakMinutes":30,"standardPaidHours":8,"breakWindowStart":"12:00",
            "breakWindowEnd":"12:30","weekdayOutsideStandardMultiplier":1.5,$weekend},$sunday}""",
    )

    /** The draft: 08:00–17:00 with an hour's break, a typed 7 paid hours, and Saturday following the weekday. */
    private val draft = objOf(
        """{"standardDayStart":"08:00","standardDayEnd":"17:00","unpaidBreakMinutes":60,"standardPaidHours":7,"breakWindowStart":"12:00",
            "breakWindowEnd":"12:30","weekdayOutsideStandardMultiplier":1.5,$weekend,"countsAsFollowsWeekday":true},$sunday}""",
    )

    /** How the rulebook stores a policy (`payrollPolicyToFirestore`). */
    private val storedDefault = """{"standardDayStart":"07:30","standardDayEnd":"16:00","unpaidBreakMinutes":30,"standardPaidHours":8,
        "breakWindowStart":"12:00","breakWindowEnd":"12:30","weekdayOutsideStandardMultiplier":1.5,
        "saturday":{"allHoursAtMultiplierMode":false,"allHoursMultiplier":2,"useCustomStandardDayWindow":true,"customStandardStart":"07:30",
          "customStandardEnd":"13:00","countsAsHours":8,"outsideStandardWindowMultiplier":2,"breakPaid":true},
        "sunday":{"allHoursAtMultiplierMode":true,"allHoursMultiplier":2,"useCustomStandardDayWindow":false,"customStandardStart":"07:30",
          "customStandardEnd":"16:00","countsAsHours":8,"outsideStandardWindowMultiplier":2,"breakPaid":true},"sundaySameAsSaturday":false,"breakPaid":false}"""
    private val storedDraft = """{"standardDayStart":"08:00","standardDayEnd":"17:00","unpaidBreakMinutes":60,"standardPaidHours":8,"paidHoursDerived":true,
        "breakWindowStart":"12:00","breakWindowEnd":"12:30","weekdayOutsideStandardMultiplier":1.5,
        "saturday":{"allHoursAtMultiplierMode":false,"allHoursMultiplier":2,"useCustomStandardDayWindow":true,"customStandardStart":"07:30",
          "customStandardEnd":"13:00","countsAsHours":8,"countsAsFollowsWeekday":true,"outsideStandardWindowMultiplier":2,"breakPaid":true},
        "sunday":{"allHoursAtMultiplierMode":true,"allHoursMultiplier":2,"useCustomStandardDayWindow":false,"customStandardStart":"07:30",
          "customStandardEnd":"16:00","countsAsHours":8,"outsideStandardWindowMultiplier":2,"breakPaid":true},"sundaySameAsSaturday":false,"breakPaid":false}"""
    private val defaultHistory = """[{"effectiveFrom":"1970-01-01","policy":$storedDefault}]"""

    @Test fun theWeekdayPaidDayIsDerivedBeforeSaving() = runTest {
        // Nine hours less an hour's break is 8, whatever was typed; Saturday follows it.
        assertEquals(
            objOf(
                """{"standardDayStart":"08:00","standardDayEnd":"17:00","unpaidBreakMinutes":60,"standardPaidHours":8,"breakWindowStart":"12:00",
                    "breakWindowEnd":"12:30","weekdayOutsideStandardMultiplier":1.5,$weekend,"countsAsFollowsWeekday":true},$sunday,
                    "paidHoursDerived":true}""",
            ),
            engine.withDerivedWeekdayPaidHours(draft),
        )
        assertEquals(JsonObject(defaultPolicy + ("paidHoursDerived" to JsonPrimitive(true))), engine.withDerivedWeekdayPaidHours(defaultPolicy))
    }

    @Test fun aScheduledChangeWritesThePolicyItsDayTheHistoryAndARevision() = runTest {
        val scheduled = objOf(
            """{"payrollTimePolicyScheduled":{"policy":$storedDraft,"effectiveFrom":"2027-01-04"},"payrollTimePolicyHistory":$defaultHistory,
                "payrollTimePolicyRevision":1}""",
        )
        assertEquals(Answered(scheduled), engine.payrollTimePolicyScheduleWriteFields(objOf("{}"), draft, "2027-01-04", today, zone))
        // A day that is not after today, or not a day key: nothing to write.
        assertEquals(Answered<JsonObject>(null), engine.payrollTimePolicyScheduleWriteFields(objOf("{}"), draft, "2026-12-01", today, zone))
        assertEquals(Answered<JsonObject>(null), engine.payrollTimePolicyScheduleWriteFields(objOf("{}"), draft, "4 Jan", today, zone))
    }

    @Test fun cancellingAScheduleClearsItOrPromotesOneThatIsDue() = runTest {
        val scheduledOrg = objOf(
            """{"payrollTimePolicyScheduled":{"policy":$storedDraft,"effectiveFrom":"2027-01-04"},"payrollTimePolicyHistory":$defaultHistory,
                "payrollTimePolicyRevision":1}""",
        )
        assertEquals(
            objOf("""{"payrollTimePolicyScheduled":null,"payrollTimePolicyHistory":$defaultHistory,"payrollTimePolicyRevision":2}"""),
            engine.payrollTimePolicyCancelScheduleWriteFields(scheduledOrg, today, zone),
        )
        // Nothing stored: the history is written out and the first revision.
        assertEquals(
            objOf("""{"payrollTimePolicyScheduled":null,"payrollTimePolicyHistory":$defaultHistory,"payrollTimePolicyRevision":1}"""),
            engine.payrollTimePolicyCancelScheduleWriteFields(objOf("{}"), today, zone),
        )
        // Already in force on 5 Jan: it is promoted, not cancelled.
        assertEquals(
            objOf(
                """{"payrollTimePolicy":$storedDraft,"payrollTimePolicyPrior":$storedDefault,"payrollTimePolicyEffectiveFrom":"2027-01-04",
                    "payrollTimePolicyScheduled":null,
                    "payrollTimePolicyHistory":[{"effectiveFrom":"1970-01-01","policy":$storedDefault},{"effectiveFrom":"2027-01-04","policy":$storedDraft}],
                    "payrollTimePolicyRevision":2}""",
            ),
            engine.payrollTimePolicyCancelScheduleWriteFields(scheduledOrg, "2027-01-05", zone),
        )
    }

    // MARK: - Payment runs & timesheets

    private val row19 = """{"timesheetDeadlineDay":19,"timesheetDeadlineWeekday":"","timesheetDeadlineHour":17,"timesheetDeadlineMinute":0,"notifyDay":17,
        "notifyWeekday":"","notifyHour":8,"notifyMinute":0,"notifyCustomised":false}"""
    private val row4 = """{"timesheetDeadlineDay":4,"timesheetDeadlineWeekday":"","timesheetDeadlineHour":17,"timesheetDeadlineMinute":0,"notifyDay":2,
        "notifyWeekday":"","notifyHour":8,"notifyMinute":0,"notifyCustomised":false}"""
    private val rowThursday = """{"timesheetDeadlineDay":0,"timesheetDeadlineWeekday":"thursday","timesheetDeadlineHour":17,"timesheetDeadlineMinute":0,
        "notifyDay":0,"notifyWeekday":"tuesday","notifyHour":8,"notifyMinute":0,"notifyCustomised":false}"""

    /** `parseInvoicing(stored)` with no reminder, as `OrganisationSettingsEditor.payRunSettings` hands it over. */
    private suspend fun settings(stored: String): JsonObject =
        JsonObject(answered(engine.parseInvoicing(objOf(stored))) + ("lineManagerReminderDaysBeforePayday" to JsonNull))

    private val dateRanges = """{"paymentRunMode":"date_ranges","paymentDateMode":"specific_dates",
        "paymentRunDateRanges":[{"startDay":1,"endDay":15},{"startDay":16,"endDay":31}],"paymentDates":[20,5],"noteToUsers":"Hi","payePayday":25}"""
    private val recurring = """{"paymentRunMode":"recurring_timeframe","paymentDateMode":"weekly","recurringRunStartDay":"monday",
        "recurringRunEndDay":"sunday","recurringPaymentDay":"friday"}"""

    /**
     * 1.146.0 (P116): `paymentRunSettingsAfterModeChange` through the wrapper for every contract case. The mode and its
     * payment date setting change together; `draft` keeps the reminders, `saved` has them rebuilt for the mode.
     */
    @Test fun aModeSwitchIsTheContracts() = runTest {
        val cases = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray
            .map { it.jsonObject }
            .filter { it.getValue("function").jsonPrimitive.content == "paymentRunSettingsAfterModeChange" }
        assertEquals(3, cases.size)
        for (case in cases) {
            val args = case.getValue("args").jsonArray
            val name = case.getValue("name").jsonPrimitive.content
            val switched = answered(engine.paymentRunSettingsAfterModeChange(args[0].jsonObject, args[1].jsonPrimitive.content))
            val expected = case.getValue("expected").jsonObject
            assertEquals(name, CanonicalJson.write(expected.getValue("draft")), CanonicalJson.write(switched.draft))
            assertEquals(name, CanonicalJson.write(expected.getValue("saved")), CanonicalJson.write(switched.saved))
            for (side in listOf(switched.draft, switched.saved)) {
                val pair = side.getValue("paymentRunMode").jsonPrimitive.content to side.getValue("paymentDateMode").jsonPrimitive.content
                assertTrue(name, pair == ("date_ranges" to "specific_dates") || pair == ("recurring_timeframe" to "recurring_date"))
            }
        }
    }

    @Test fun invoicingSettingsAreCheckedByTheRulebook() = runTest {
        val ranges = settings(dateRanges)
        assertEquals(Answered<String>(null), engine.validateInvoicingSettings(ranges))
        assertEquals(
            Answered("Payment runs must not overlap — run 2 should start the day after run 1 ends (e.g. 1–15 then 16–31)."),
            engine.validateInvoicingSettings(JsonObject(ranges + ("paymentRunDateRanges" to arrOf("""[{"startDay":1,"endDay":15},{"startDay":10,"endDay":31}]""")))),
        )
        assertEquals(
            Answered("Set 2 payment dates — one for each payment run."),
            engine.validateInvoicingSettings(JsonObject(ranges + ("paymentDates" to arrOf("""["20"]""")))),
        )
        assertEquals(
            Answered("Choose 1, 2 or 3 days before payday for the line manager sign-off reminder."),
            engine.validateInvoicingSettings(JsonObject(ranges + ("lineManagerReminderDaysBeforePayday" to JsonPrimitive(9)))),
        )
        val weekly = settings(recurring)
        assertEquals(Answered<String>(null), engine.validateInvoicingSettings(weekly))
        assertEquals(
            Answered("Choose a start day and end day for your recurring payment run."),
            engine.validateInvoicingSettings(JsonObject(weekly + ("recurringRunStartDay" to JsonPrimitive("")))),
        )
        // 1.201.0: a run shorter than a week leaves days on no timesheet.
        assertEquals(
            Answered("The payment run must cover all seven days, for example Monday to Sunday."),
            engine.validateInvoicingSettings(JsonObject(weekly + ("recurringRunEndDay" to JsonPrimitive("friday")))),
        )
    }

    @Test fun invoicingIsWrittenAsTheRulebookStoresIt() = runTest {
        assertEquals(
            objOf(
                """{"paymentRunMode":"date_ranges","paymentDateMode":"specific_dates",
                    "paymentRunDateRanges":[
                      {"startDay":1,"endDay":15,"startDate":1,"endDate":15,"timesheetDeadlineDay":19,"timesheetDeadlineWeekday":"","timesheetDeadlineHour":17,
                       "timesheetDeadlineMinute":0,"notifyDay":17,"notifyWeekday":"","notifyHour":8,"notifyMinute":0,"notifyCustomised":false},
                      {"startDay":16,"endDay":31,"startDate":16,"endDate":31,"timesheetDeadlineDay":4,"timesheetDeadlineWeekday":"","timesheetDeadlineHour":17,
                       "timesheetDeadlineMinute":0,"notifyDay":2,"notifyWeekday":"","notifyHour":8,"notifyMinute":0,"notifyCustomised":false}],
                    "paymentDates":[20,5],"noteToUsers":"Hi","recurringPaymentRunSummary":"In arrears: Monday to Sunday (of the previous week)",
                    "recurringRunStartDay":"monday","recurringRunEndDay":"sunday","recurringPaymentDay":"friday","timesheetSubmission":[$row19,$row4],
                    "paymentRunHistory":[]}""",
            ),
            engine.invoicingToFirestore(settings(dateRanges)),
        )
        // A weekly run also writes its one timesheet row's weekday fields at the top level.
        assertEquals(
            objOf(
                """{"paymentRunMode":"recurring_timeframe","paymentDateMode":"recurring_date",
                    "paymentRunDateRanges":[
                      {"startDay":1,"endDay":15,"startDate":1,"endDate":15,"timesheetDeadlineDay":0,"timesheetDeadlineWeekday":"thursday",
                       "timesheetDeadlineHour":17,"timesheetDeadlineMinute":0,"notifyDay":0,"notifyWeekday":"tuesday","notifyHour":8,"notifyMinute":0,
                       "notifyCustomised":false},
                      {"startDay":16,"endDay":31,"startDate":16,"endDate":31}],
                    "paymentDates":[],
                    "noteToUsers":"If your timesheet displays 0 against your rate, then your day/hourly rate hasn't been set by your line manager",
                    "recurringPaymentRunSummary":"In arrears: Monday to Sunday (of the previous week)","recurringRunStartDay":"monday",
                    "recurringRunEndDay":"sunday","recurringPaymentDay":"friday","timesheetSubmission":[$rowThursday],"paymentRunHistory":[],
                    "timesheetDeadlineWeekday":"thursday","timesheetDeadlineHour":17,"timesheetDeadlineMinute":0,"notifyWeekday":"tuesday",
                    "notifyHour":8,"notifyMinute":0,"notifyCustomised":false}""",
            ),
            engine.invoicingToFirestore(settings(recurring)),
        )
    }

    @Test fun thePaymentRunHistoryKeepsTheWindowThatWasReplaced() = runTest {
        val before = objOf(
            """{"paymentRunMode":"date_ranges","ranges":[{"startDay":1,"endDay":15},{"startDay":16,"endDay":31}],
                "recurringRunStartDay":"monday","recurringRunEndDay":"sunday"}""",
        )
        val after = objOf(
            """{"paymentRunMode":"date_ranges","ranges":[{"startDay":1,"endDay":14},{"startDay":15,"endDay":31}],
                "recurringRunStartDay":"monday","recurringRunEndDay":"sunday"}""",
        )
        // Unchanged: the history as it was.
        assertEquals(arrOf("""[{"x":1}]"""), engine.paymentRunHistoryAfterChange(before, before, arrOf("""[{"x":1}]"""), today))
        val first = arrOf(
            """[{"paymentRunMode":"date_ranges","ranges":[{"startDay":1,"endDay":15},{"startDay":16,"endDay":31}],"recurringRunStartDay":"monday",
                 "recurringRunEndDay":"sunday","recordedAtDayKey":"2026-12-12"}]""",
        )
        assertEquals(first, engine.paymentRunHistoryAfterChange(before, after, JsonArray(emptyList()), today))
        // Changed back the next day: the newest replaced window first.
        assertEquals(
            arrOf(
                """[{"paymentRunMode":"date_ranges","ranges":[{"startDay":1,"endDay":14},{"startDay":15,"endDay":31}],"recurringRunStartDay":"monday",
                     "recurringRunEndDay":"sunday","recordedAtDayKey":"2026-12-13"},
                    {"paymentRunMode":"date_ranges","ranges":[{"startDay":1,"endDay":15},{"startDay":16,"endDay":31}],"recurringRunStartDay":"monday",
                     "recurringRunEndDay":"sunday","recordedAtDayKey":"2026-12-12"}]""",
            ),
            engine.paymentRunHistoryAfterChange(after, before, first, "2026-12-13"),
        )
    }

    @Test fun thePayePaydayIsTheLastInForce() = runTest {
        assertEquals(Answered(25), engine.payePayday(objOf("""{"invoicing":{"payePayday":25}}""")))
        assertEquals(
            Answered(28),
            engine.payePayday(
                objOf("""{"invoicing":{"payePayday":28,"payePaydayHistory":[{"day":25,"effectiveFrom":"2026-01-01"},{"day":28,"effectiveFrom":"2026-12-01"}]}}"""),
            ),
        )
        assertEquals(Answered(15), engine.payePayday(objOf("""{"invoicing":{"payePaydayHistory":[{"day":15,"effectiveFrom":"2026-01-01"}]}}""")))
        assertEquals(Answered<Int>(null), engine.payePayday(objOf("""{"invoicing":{}}""")))
        assertEquals(Answered<Int>(null), engine.payePayday(objOf("{}")))
    }

    @Test fun timesheetRowsMoveWithThePaymentDayUnlessCustomised() = runTest {
        assertEquals(
            objOf(
                """{"timesheetDeadlineDay":9,"timesheetDeadlineWeekday":"","timesheetDeadlineHour":17,"timesheetDeadlineMinute":0,"notifyDay":7,
                    "notifyWeekday":"","notifyHour":8,"notifyMinute":0,"notifyCustomised":false}""",
            ),
            engine.timesheetSubmissionAfterPaymentDayChange(objOf(row19), 10),
        )
        // Paid on the 1st: the deadline is the last day before it.
        assertEquals(
            objOf(
                """{"timesheetDeadlineDay":31,"timesheetDeadlineWeekday":"","timesheetDeadlineHour":17,"timesheetDeadlineMinute":0,"notifyDay":29,
                    "notifyWeekday":"","notifyHour":8,"notifyMinute":0,"notifyCustomised":false}""",
            ),
            engine.timesheetSubmissionAfterPaymentDayChange(objOf(row19), 1),
        )
        val customised = JsonObject(objOf(row19) + mapOf("notifyCustomised" to JsonPrimitive(true), "notifyDay" to JsonPrimitive(3)))
        assertEquals(customised, engine.timesheetSubmissionAfterPaymentDayChange(customised, 20))

        assertEquals(
            objOf(
                """{"timesheetDeadlineDay":0,"timesheetDeadlineWeekday":"sunday","timesheetDeadlineHour":17,"timesheetDeadlineMinute":0,"notifyDay":0,
                    "notifyWeekday":"friday","notifyHour":8,"notifyMinute":0,"notifyCustomised":false}""",
            ),
            engine.timesheetSubmissionAfterPaymentWeekdayChange(objOf(rowThursday), "monday"),
        )
        assertEquals(objOf(rowThursday), engine.timesheetSubmissionAfterPaymentWeekdayChange(objOf(rowThursday), "friday"))
        val customisedWeekly = JsonObject(objOf(rowThursday) + ("notifyCustomised" to JsonPrimitive(true)))
        assertEquals(customisedWeekly, engine.timesheetSubmissionAfterPaymentWeekdayChange(customisedWeekly, "monday"))
    }

    /** The deadline editor's rows: one a run, a payment day's own times until the admin changes them, and what people are sent. */
    @Test fun theTimesheetReminderRowsAndTheirWords() = runTest {
        val list = engine.parseTimesheetSubmissionList(objOf("""{"paymentRunMode":"date_ranges","paymentDates":["20","5"],"recurringPaymentDay":"friday","timesheetSubmission":[$row19]}"""))!!
        assertEquals(2, list.size)
        assertEquals(objOf(row19), list[0])
        assertEquals(engine.defaultTimesheetSubmissionFromPaymentDay(5), list[1])
        assertEquals(1, engine.parseTimesheetSubmissionList(objOf("""{"paymentRunMode":"recurring_timeframe","paymentDates":[],"recurringPaymentDay":"friday","timesheetSubmission":[]}"""))!!.size)
        assertEquals(objOf(rowThursday), engine.defaultTimesheetSubmissionFromPaymentWeekday("friday"))
        assertEquals(
            "Timesheets need to be submitted by close of play on the 19th for payment on the 20th.",
            engine.timesheetSubmissionNoticeCopy(objOf("""{"mode":"date_ranges","deadlineDay":19,"paymentDay":20,"deadlineHour":17,"deadlineMinute":0}""")),
        )
        assertEquals(
            "Please issue timesheets for the previous payment run by 12:30 Thursday, to be paid on Friday.",
            engine.timesheetSubmissionNoticeCopy(objOf("""{"mode":"recurring_timeframe","deadlineWeekday":"thursday","paymentWeekday":"friday","deadlineHour":12,"deadlineMinute":30}""")),
        )
        assertEquals("", engine.timesheetSubmissionNoticeCopy(objOf("""{"mode":"date_ranges","deadlineDay":19,"paymentDay":0}""")))
    }
}
