package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Organisation settings wrappers (OrganisationSettingsRules.kt) against the real packed rulebook; expected values are
 * node's answers. The working-hours policy is the one `OrganisationSettingsData` passes: `payrollTimePolicyTimeline(...).current`.
 */
@RunWith(AndroidJUnit4::class)
class OrganisationSettingsRulesTest {
    private val engine get() = TestEngine.engine
    private val zone = "Europe/London"

    private val org = objOf(
        """{"name":"Acme Electrical","officeAddress":{"addressLine1":"1 High St","town":"Leeds","postcode":"LS1 1AA"},"countryCode":"gb",
           "documentAbbreviation":"ae","bankHolidayRegionId":"GB-ENG-WLS",
           "payrollTimePolicy":{"standardDayStart":"08:00","standardDayEnd":"17:00","unpaidBreakMinutes":30,"breakWindowStart":"12:30",
           "breakWindowEnd":"13:00","weekdayOutsideStandardMultiplier":2}}""",
    )

    private suspend fun policyOf(organization: JsonObject): JsonObject =
        answered(engine.payrollTimePolicyTimeline(organization, "2026-12-12", zone))["current"]!!.jsonObject

    @Test fun companyDetailsReadNestedAndFlatAddresses() = runTest {
        assertEquals(
            objOf(
                """{"name":"Acme Electrical","hasOfficeAddress":true,"officeAddressLine1":"1 High St","officeAddressLine2":"","officeCity":"Leeds",
                   "officeCounty":"","officePostcode":"LS1 1AA","countryCode":"GB","documentAbbreviation":"AE","companyLogoURL":"",
                   "defaultLatitude":null,"defaultLongitude":null,"bankHolidayRegionId":"GB-ENG-WLS"}""",
            ),
            engine.parseCompanyDetails(org),
        )
        // An empty document: GB and its default region.
        assertEquals(
            objOf(
                """{"name":"","hasOfficeAddress":false,"officeAddressLine1":"","officeAddressLine2":"","officeCity":"","officeCounty":"",
                   "officePostcode":"","countryCode":"GB","documentAbbreviation":"","companyLogoURL":"","defaultLatitude":null,
                   "defaultLongitude":null,"bankHolidayRegionId":"GB-ENG-WLS"}""",
            ),
            engine.parseCompanyDetails(objOf("{}")),
        )
    }

    /** The abbreviation while typing: letters and digits, upper case, 3 at most. */
    @Test fun theAbbreviationAsItIsStored() = runTest {
        assertEquals("RAC", engine.normalizeDocumentAbbreviation("r.a c x"))
        assertEquals("A1", engine.normalizeDocumentAbbreviation("a1"))
        assertEquals("", engine.normalizeDocumentAbbreviation(" - "))
    }

    @Test fun countryAndRegionTitles() = runTest {
        assertEquals("United Kingdom", engine.bankHolidayCountryTitle("GB"))
        assertEquals("Ireland", engine.bankHolidayCountryTitle("ie"))
        assertEquals("ZZ", engine.bankHolidayCountryTitle("ZZ"))
        assertEquals("", engine.bankHolidayCountryTitle(null))
        assertEquals("England & Wales", engine.bankHolidayRegionLabel("GB-ENG-WLS"))
        assertEquals("Scotland", engine.bankHolidayRegionLabel(" gb-sct "))
        // Unknown ids are shown as stored.
        assertEquals("nowhere", engine.bankHolidayRegionLabel("nowhere"))
        assertEquals("", engine.bankHolidayRegionLabel(null))
    }

    @Test fun weekdayPaidDayFollowsTheBreak() = runTest {
        val policy = policyOf(org)
        assertEquals(8.5, answered(engine.weekdayPaidHours(policy)), 0.0)
        assertEquals(
            objOf(
                """{"start":"08:00","end":"17:00","dayMinutes":540,"breakMinutes":30,"breakPaid":false,"paidHours":8.5,
                   "line":"08:00–17:00 = 9h − 30 min unpaid break = 8h30m"}""",
            ),
            engine.weekdayPaidDayPreview(policy),
        )
        val paidBreak = JsonObject(policy + ("breakPaid" to JsonPrimitive(true)))
        assertEquals(9.0, answered(engine.weekdayPaidHours(paidBreak)), 0.0)
        assertEquals("08:00–17:00 = 9h, 30 min break paid = 9h", (engine.weekdayPaidDayPreview(paidBreak)!!["line"] as JsonPrimitive).content)
        val noBreak = JsonObject(policy + ("unpaidBreakMinutes" to JsonPrimitive(0)))
        assertEquals("08:00–17:00 = 9h", (engine.weekdayPaidDayPreview(noBreak)!!["line"] as JsonPrimitive).content)
        // No stored policy: the rulebook's default day.
        val standard = policyOf(objOf("{}"))
        assertEquals(8.0, answered(engine.weekdayPaidHours(standard)), 0.0)
        assertEquals("07:30–16:00 = 8h30m − 30 min unpaid break = 8h", (engine.weekdayPaidDayPreview(standard)!!["line"] as JsonPrimitive).content)
    }

    @Test fun dayRateNoteNamesTheOvertimeMultiplier() = runTest {
        val note = "On a day rate, a booking that covers the working day from start to finish is paid one full day. Hours outside it are paid as overtime at "
        assertEquals("${note}×2.", engine.weekdayDayRateNote(policyOf(org)))
        assertEquals("${note}×1.5.", engine.weekdayDayRateNote(objOf("{}")))
    }

    @Test fun weekendPreviewsAndLunchBreaks() = runTest {
        val policy = policyOf(org)
        val saturday = answered(engine.weekendDayPreview(policy, "saturday", zone))
        assertEquals("07:30–13:00 counts as 8h · Paid break 12:30–13:00, 30 min · 8h paid", (saturday["summary"] as JsonPrimitive).content)
        assertEquals(listOf("2026-01-03", "07:30", "13:00"), listOf("dayKey", "start", "end").map { (saturday[it] as JsonPrimitive).content })
        val sunday = answered(engine.weekendDayPreview(policy, "sunday", zone))
        assertEquals("Every hour at ×2 · Paid break 12:30–13:00, 30 min · 18h paid", (sunday["summary"] as JsonPrimitive).content)
        assertEquals(listOf("2026-01-04", "08:00", "17:00"), listOf("dayKey", "start", "end").map { (sunday[it] as JsonPrimitive).content })
        val standard = policyOf(objOf("{}"))
        assertEquals(
            "Every hour at ×2 · Paid break 12:00–12:30, 30 min · 17h paid",
            (engine.weekendDayPreview(standard, "sunday", zone)!!["summary"] as JsonPrimitive).content,
        )
        assertEquals(
            objOf("""{"title":"Lunch break on Saturday","detail":"12:30–13:00, 30 min — the same as your weekday lunch."}"""),
            engine.weekendLunchBreakCopy(policy, "saturday"),
        )
        assertEquals(
            objOf("""{"title":"Lunch break on Sunday","detail":"12:00–12:30, 30 min — the same as your weekday lunch."}"""),
            engine.weekendLunchBreakCopy(standard, "sunday"),
        )
    }

    @Test fun warningDetectionDefaultsClampsAndFallsBack() = runTest {
        assertEquals(
            objOf(
                """{"detectClashes":true,"clashLookaheadMode":"numberOfDays","clashLookaheadDays":7,"includeWeekendsForUnbookedLabour":false,
                   "excludedUserIdsFromUnbookedWarnings":[]}""",
            ),
            engine.parseWarningDetection(null),
        )
        assertEquals(
            objOf(
                """{"detectClashes":false,"clashLookaheadMode":"numberOfDays","clashLookaheadDays":14,"includeWeekendsForUnbookedLabour":true,
                   "excludedUserIdsFromUnbookedWarnings":["u1","u2","u1"],"weekendCoverage":{"saturday":{"enabled":true,"start":null,"end":null},
                   "sunday":{"enabled":true,"start":null,"end":null}}}""",
            ),
            engine.parseWarningDetection(
                objOf("""{"detectClashes":false,"clashLookaheadDays":14,"includeWeekendsForUnbookedLabour":true,"excludedUserIdsFromUnbookedWarnings":["u1"," u2 ","u1"]}"""),
            ),
        )
        val invalid = answered(engine.parseWarningDetection(objOf("""{"clashLookaheadDays":"lots"}""")))
        assertEquals(JsonPrimitive(7), invalid["clashLookaheadDays"])
        assertEquals(JsonPrimitive("lookaheadDaysInvalid"), invalid["clashLookaheadDaysFallback"])
        assertEquals(JsonPrimitive(365), engine.parseWarningDetection(objOf("""{"clashLookaheadDays":999}"""))!!["clashLookaheadDays"])
    }

    /** `resolveWarningDetectionRaw` (1.157.0; known issue #20): the top level wins, the excluded people fill in from the older place. */
    @Test fun warningSettingsInTheOlderPlaceAreRead() = runTest {
        val nested = """{"clashLookaheadDays":14,"excludedUserIdsFromUnbookedWarnings":["u1"]}"""
        assertEquals(Answered<kotlinx.serialization.json.JsonObject>(null), engine.storedWarningDetection(objOf("{}")))
        assertEquals(objOf(nested), engine.storedWarningDetection(objOf("""{"settings":{"warningDetection":$nested}}"""))?.value)
        val both = answered(engine.organizationWarningDetection(objOf("""{"warningDetection":{"clashLookaheadDays":3},"settings":{"warningDetection":$nested}}""")))
        assertEquals(JsonPrimitive(3), both["clashLookaheadDays"])
        assertEquals(kotlinx.serialization.json.JsonArray(listOf(JsonPrimitive("u1"))), both["excludedUserIdsFromUnbookedWarnings"])
    }

    @Test fun materialCutOffClockAndItsTime() = runTest {
        val standard = objOf(
            """{"materialOrderCutOff":true,"materialCutOffHour":16,"materialCutOffMinute":0,"materialCutOffOnSaturday":false,"materialCutOffOnSunday":false}""",
        )
        assertEquals(standard, engine.resolveMaterialCutOffClock(null))
        val set = answered(engine.resolveMaterialCutOffClock(objOf("""{"materialCutOff":{"materialCutOffHour":14,"materialCutOffMinute":30,"materialCutOffOnSaturday":true}}""")))
        assertEquals(
            objOf("""{"materialOrderCutOff":true,"materialCutOffHour":14,"materialCutOffMinute":30,"materialCutOffOnSaturday":true,"materialCutOffOnSunday":false}"""),
            set,
        )
        // Off, and an hour out of range is clamped.
        assertEquals(
            objOf("""{"materialOrderCutOff":false,"materialCutOffHour":23,"materialCutOffMinute":0,"materialCutOffOnSaturday":false,"materialCutOffOnSunday":false}"""),
            engine.resolveMaterialCutOffClock(objOf("""{"materialCutOff":{"materialOrderCutOff":false,"materialCutOffHour":99}}""")),
        )
        assertEquals("14:30", engine.formatMaterialCutOffClock(set))
        assertEquals("16:00", engine.formatMaterialCutOffClock(standard))
    }

    @Test fun activePaymentRunIsTheRulebooks() = runTest {
        // Now goes as ISO-8601 UTC, as iOS (known issue #113); the answers are the ones the epoch-ms form gave.
        val now = "2026-12-12T10:00:00Z"
        assertEquals(objOf("""{"notConfigured":true}"""), engine.activePaymentRunSummary(null, now, zone))
        assertEquals(
            objOf("""{"notConfigured":false,"start":"2026-12-01","end":"2026-12-15","payDate":"2026-12-20","label":"Tue 1 Dec – Tue 15 Dec · paid Sun 20 Dec"}"""),
            engine.activePaymentRunSummary(
                objOf(
                    """{"paymentRunMode":"date_ranges","paymentRunDateRanges":[{"startDay":1,"endDay":15},{"startDay":16,"endDay":31}],
                       "paymentDateMode":"specific_dates","paymentDates":[20,5]}""",
                ),
                now,
                zone,
            ),
        )
    }

    /** A run that a change of the payment runs cut short has its own days, and no pay day (1.204.0, §4.5). */
    @Test fun aRunsNameIsTheRulebooks() = runTest {
        assertEquals("Tue 1 Dec – Tue 15 Dec · paid Sun 20 Dec", engine.paymentRunLabel("2026-12-01", "2026-12-15", "2026-12-20"))
        assertEquals("Tue 1 Dec – Sun 6 Dec", engine.paymentRunLabel("2026-12-01", "2026-12-06", null))
    }

    /** Two runs a month, the second one's days from [second]; each change is one of the rulebook's own cases. */
    private fun payRuns(second: String = """{"startDay":16,"endDay":31}""", dates: String = """["20","5"]""", mode: String = "date_ranges", dateMode: String = "specific_dates") = objOf(
        """{"paymentRunMode":"$mode","paymentDateMode":"$dateMode","recurringRunStartDay":"monday","recurringRunEndDay":"sunday","recurringPaymentDay":"friday",
            "paymentRunDateRanges":[{"startDay":1,"endDay":15},$second],"paymentDates":$dates}""",
    )

    /** "At a glance" on the payment run settings (1.169.0, P586), from an unsaved draft too. */
    @Test fun theRunsAtAGlance() = runTest {
        assertEquals(
            listOf("Run 1: work from the 1st–15th, paid on the 20th", "Run 2: work from the 16th–31st, paid on the 5th"),
            engine.paymentRunGlanceLines(payRuns()),
        )
        assertEquals(
            listOf("Run 1: work from the 1st–15th, paid on the 20th", "Run 2: work from the not set, pay date not set"),
            engine.paymentRunGlanceLines(payRuns(second = """{"startDay":0,"endDay":0}""", dates = """["20",""]""")),
        )
        assertEquals(
            listOf("Weekly in arrears: work Monday to Sunday", "Paid on the Friday after the week ends"),
            engine.paymentRunGlanceLines(payRuns(mode = "recurring_timeframe", dateMode = "recurring_date")),
        )
        assertEquals("Paid on the 20th and the 5th", engine.paymentRunGlanceLines(payRuns(mode = "recurring_timeframe"))!![1])
        assertEquals("Paid on dates not set", engine.paymentRunGlanceLines(payRuns(mode = "recurring_timeframe", dates = "[]"))!![1])
    }

    /** The Weekly report's Invoicing Period card (1.170.0, P773). */
    @Test fun theRunsListedOnTheWeeklyReport() = runTest {
        val first = PaymentRunRow("Period 1", "1st – 15th of each month")
        val both = listOf(first, PaymentRunRow("Period 2", "16th – 31st of each month"))
        assertEquals(both, engine.paymentRunScheduleRows(payRuns()))
        assertEquals("a run with no days has no row", listOf(first), engine.paymentRunScheduleRows(payRuns(second = """{"startDay":0,"endDay":0}""")))
        assertEquals(
            listOf(first, PaymentRunRow("Period 2", "26th – 2nd of the following month")),
            engine.paymentRunScheduleRows(payRuns(second = """{"startDay":26,"endDay":2}""")),
        )
        assertEquals(
            listOf(PaymentRunRow("Schedule", "In arrears: Monday to Sunday (of the previous week)")),
            engine.paymentRunScheduleRows(payRuns(mode = "recurring_timeframe")),
        )
        assertEquals("nothing stored: the default runs", both, engine.paymentRunScheduleRows(engine.parseInvoicing(null)!!))
    }

    @Test fun ordinalsWeekdaysAndReminders() = runTest {
        assertEquals(
            listOf("1st", "2nd", "3rd", "4th", "11th", "12th", "13th", "21st", "22nd", "23rd", "31st"),
            listOf(1, 2, 3, 4, 11, 12, 13, 21, 22, 23, 31).map { engine.monthDayOrdinal(JsonPrimitive(it)) },
        )
        assertEquals("15th", engine.monthDayOrdinal(JsonPrimitive("15")))
        assertEquals("", engine.monthDayOrdinal(JsonPrimitive(0)))
        assertEquals("", engine.monthDayOrdinal(JsonNull))
        assertEquals("Monday", engine.capitalizeTimesheetWeekday("monday"))
        assertEquals("Sunday", engine.capitalizeTimesheetWeekday(" sunday "))
        // Not a weekday: the rulebook's default, Friday.
        assertEquals("Friday", engine.capitalizeTimesheetWeekday(""))
        assertEquals("Friday", engine.capitalizeTimesheetWeekday("blursday"))
        assertEquals("Sent at 08:00, 1 day before payday.", engine.lineManagerReminderSummary(JsonPrimitive(1)))
        assertEquals("Sent at 08:00, 3 days before payday.", engine.lineManagerReminderSummary(JsonPrimitive(3)))
        assertEquals("Sent at 08:00, 2 days before payday.", engine.lineManagerReminderSummary(JsonPrimitive("2")))
        assertEquals("Sent at 08:00, 2 days before payday.", engine.lineManagerReminderSummary(null))
        assertEquals("Sent at 08:00, 2 days before payday.", engine.lineManagerReminderSummary(JsonPrimitive(99)))
    }

    /** Payment runs & timesheets' menus and words (A76): the days of a month, the PAYE payday's days, the reminder's card. */
    @Test fun thePaymentRunsPageTakesItsChoicesAndWordsFromTheRulebook() = runTest {
        val days = (1..31).toList()
        val ordinals = engine.monthDayOrdinals(days)!!
        assertEquals(31, ordinals.size)
        assertEquals("each day's own words, in order", days.map { engine.monthDayOrdinal(JsonPrimitive(it)) }, ordinals)
        assertEquals(emptyList<String>(), engine.monthDayOrdinals(emptyList()))
        assertEquals(days, engine.payePaydayDays())
        assertEquals("Set PAYE payday", engine.payePaydayControlLabel())
        assertEquals(
            LineManagerReminderWords(
                label = "Line manager sign-off reminder",
                daysLabel = "Days before payday",
                help = "At 08:00 on this day, each line manager gets one reminder listing the timesheets of that payment run still waiting for their sign-off. " +
                    "Admins get one for people with no line manager. Nobody is reminded when nothing is waiting.",
                adminNote = "Admins are also reminded about people with no line manager, and about any timesheet still not signed off 24 hours before payday.",
            ),
            engine.lineManagerReminderWords(),
        )
    }

    /** The month strip as a line of letters: run 1, run 2, both (b) and none (-), then its words and whether it is complete. */
    private suspend fun stripOf(vararg runs: Pair<Int, Int>, mode: String = "date_ranges"): Triple<String, String, Boolean>? {
        val ranges = runs.joinToString(",") { (start, end) -> """{"startDay":$start,"endDay":$end}""" }
        val strip = answered(engine.paymentRunMonthCoverage(objOf("""{"paymentRunMode":"$mode","paymentRunDateRanges":[$ranges]}"""))).value ?: return null
        assertEquals("the days of a month, in order", (1..31).toList(), strip.days.map { it.day })
        val letters = mapOf(PAYMENT_RUN_DAY_ONE to '1', PAYMENT_RUN_DAY_TWO to '2', PAYMENT_RUN_DAY_BOTH to 'b', PAYMENT_RUN_DAY_NONE to '-')
        return Triple(strip.days.map { letters.getValue(it.state) }.joinToString(""), strip.text, strip.complete)
    }

    /** P788 (1.178.0), RULEBOOK §4.5: the days 1–31 under the two payment runs. Expected values are the shared fixture's. */
    @Test fun theMonthStripSaysWhichRunEachDayIsIn() = runTest {
        assertEquals(Triple("1111111111111112222222222222222", "✓ Every day covered once", true), stripOf(1 to 15, 16 to 31))
        assertEquals("the runs the other way round", Triple("2222222222222221111111111111111", "✓ Every day covered once", true), stripOf(16 to 31, 1 to 15))
        assertEquals(Triple("11111111111111-2222222222222222", "1 day not covered", false), stripOf(1 to 14, 16 to 31))
        assertEquals(Triple("111111111111111b222222222222222", "1 day in both runs", false), stripOf(1 to 16, 16 to 31))
        assertEquals(Triple("11111111bb2222222222-----------", "11 days not covered · 2 days in both runs", false), stripOf(1 to 10, 9 to 20))
        assertEquals("days not set yet", Triple("---------------2222222222222222", "15 days not covered", false), stripOf(0 to 0, 16 to 31))
        assertEquals("an end before its start", Triple("111111111111111----------------", "16 days not covered", false), stripOf(1 to 15, 31 to 16))
        assertEquals("a weekly run has no strip", null, stripOf(1 to 15, 16 to 31, mode = "recurring_timeframe"))
    }

    /** P788 (1.178.0): the two lines of the PAYE payday card. */
    @Test fun thePaydayCardSaysWhatIsToComeAndWhatAShortMonthDoes() = runTest {
        suspend fun pending(invoicing: String) = answered(engine.payePaydayPendingChange(objOf("""{"invoicing":$invoicing}"""), "2026-11-25")).value
        val old = """{"day":16,"effectiveFrom":"2026-10-26"}"""
        assertEquals(PaydayChange(25, "2026-11-26"), pending("""{"payePayday":25,"payePaydayHistory":[$old,{"day":25,"effectiveFrom":"2026-11-26"}]}"""))
        assertEquals(
            "the last of two",
            PaydayChange(31, "2026-12-26"),
            pending("""{"payePayday":31,"payePaydayHistory":[$old,{"day":25,"effectiveFrom":"2026-11-26"},{"day":31,"effectiveFrom":"2026-12-26"}]}"""),
        )
        assertEquals("from today: it has started", null, pending("""{"payePayday":25,"payePaydayHistory":[$old,{"day":25,"effectiveFrom":"2026-11-25"}]}"""))
        assertEquals("saved without history", null, pending("""{"payePayday":25}"""))
        assertEquals("no payday", null, pending("{}"))
        val note = "In shorter months the payday is the last day of the month."
        assertEquals(mapOf(29 to note, 30 to note, 31 to note), engine.payePaydayShortMonthNotes((1..31).toList()))
        assertEquals(emptyMap<Int, String>(), engine.payePaydayShortMonthNotes(emptyList()))
    }

    @Test fun payePayrunPeriodLabelAndHelp() = runTest {
        val payday28 = objOf("""{"invoicing":{"payePayday":28}}""")
        val run = answered(answered(engine.payePayrunPeriod(payday28, "2026-12-12")).value)
        assertEquals(objOf("""{"start":"2026-11-29","end":"2026-12-28","payDate":"2026-12-28","payday":28}"""), run)
        assertEquals("PAYE payrun: 29 Nov – 28 Dec · paid 28 Dec", engine.payePayrunLabel(run))
        // A payday of the 31st is the last day of a shorter month.
        assertEquals(
            objOf("""{"start":"2026-02-01","end":"2026-02-28","payDate":"2026-02-28","payday":31}"""),
            engine.payePayrunPeriod(objOf("""{"invoicing":{"payePayday":31}}"""), "2026-02-10")?.value,
        )
        // A scheduled change ends the run the day before it applies.
        assertEquals(
            objOf("""{"start":"2026-11-29","end":"2026-12-19","payDate":"2026-12-19","payday":28}"""),
            engine.payePayrunPeriod(
                objOf("""{"invoicing":{"payePaydayHistory":[{"day":28,"effectiveFrom":"2026-01-01"},{"day":15,"effectiveFrom":"2026-12-20"}]}}"""),
                "2026-12-12",
            )?.value,
        )
        // No payday set, or not a day key: answered, with no payrun (not "no answer").
        assertEquals(Answered<JsonObject>(null), engine.payePayrunPeriod(objOf("""{"invoicing":{}}"""), "2026-12-12"))
        assertEquals(Answered<JsonObject>(null), engine.payePayrunPeriod(payday28, "12/12/2026"))
        assertEquals(
            "The day of the month PAYE staff are paid. A payday of the 29th–31st is the last day of shorter months; paydays never move off weekends. A change applies from the next payrun.",
            engine.payePaydayHelp(),
        )
    }

    @Test fun scheduleLocationsFollowTheOptions() = runTest {
        assertEquals(
            objsOf(
                """[{"id":"office","title":"Office","locationType":"office"},{"id":"wfh","title":"Working from home","locationType":"working_from_home"},
                   {"id":"survey","title":"Site survey","locationType":"site_survey"}]""",
            ),
            engine.enabledScheduleLocations(null),
        )
        assertEquals(
            objsOf(
                """[{"id":"wfh","title":"Working from home","locationType":"working_from_home"},{"id":"survey","title":"Site survey","locationType":"site_survey"},
                   {"id":"custom:Training","title":"Training","locationType":"custom","customLocationName":"Training"}]""",
            ),
            engine.enabledScheduleLocations(
                objOf("""{"showOffice":false,"showSiteSurvey":true,"customItems":["Training","Depot"," "],"customItemEnabled":{"Depot":false}}"""),
            ),
        )
    }
}
