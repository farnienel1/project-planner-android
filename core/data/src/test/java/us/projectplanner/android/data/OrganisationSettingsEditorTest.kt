package us.projectplanner.android.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.offline.ActionGate
import us.projectplanner.android.data.offline.OfflineGate
import us.projectplanner.android.data.offline.cannedOfflineRules
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.Refusal
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.LineManagerReminderWords
import us.projectplanner.android.rulebook.PaymentRunCoverage
import us.projectplanner.android.rulebook.PaymentRunDay

/*
 * The Organisation settings saves' routing (wave 6 slice 1) with a stand-in engine (WriteFakes.kt, OutboxFakes.kt). The
 * canned builders return the packed rulebook's answers (1.122.2) for the inputs used here only; the real rulebook is
 * checked on the emulator (core/rulebook OrganisationSettingsWriteRulesTest) and against web's rules
 * (core/data OrganisationSettingsEmulatorTest).
 */
class OrganisationSettingsEditorTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private val stale = "Someone else changed the working hours while you were editing. Your change was not saved — check the latest working hours and try again."
    private val asked = mutableMapOf<String, MutableList<JsonArray>>()

    private val daysRefused = "Enter a valid annual leave allowance (a positive number of days, up to 365)."
    private val typedDaysAnswers = mapOf("27,5" to """{"days":27.5,"message":null}""", "365" to """{"days":365,"message":null}""") +
        listOf("", "   ", "0", "-3", "366", "400", "twenty", "NaN").associateWith { """{"days":null,"message":"$daysRefused"}""" }

    private val builders: Map<String, (JsonArray) -> JsonElement> = mapOf(
        "permissionLevelOf" to { a -> JsonPrimitive(if (a[0].jsonObject["adminAccess"] == JsonPrimitive(true)) "admin" else "manager") },
        "OFFLINE_ONLINE_ONLY_MESSAGE" to { _ -> JsonPrimitive("Connect to the internet to change this") },
        "UNKNOWN_PERSON_LABEL" to { _ -> JsonPrimitive("Unknown person") },
        "dayKeyInOrganizationZone" to { _ -> JsonPrimitive("2026-12-11") },
        "normalizeBankHolidayRegionId" to { a -> if (a[0] == JsonPrimitive("GB-ENG")) JsonPrimitive("GB-ENG-WLS") else a[0] },
        "companyDetailsValidationError" to { a ->
            if ((a[0].jsonObject["name"] as JsonPrimitive).content.isBlank()) JsonPrimitive("Name, country, address line 1 and town are required.") else JsonNull
        },
        // As the rulebook answered for this input (no office address lines 2 / county; abbreviation capped to 3).
        "companyDetailsWriteFields" to { _ ->
            json("""{"set":{"name":"Acme","countryCode":"GB","officeAddressLine1":"1 High St","officeCity":"Leeds","officePostcode":"ls1 1aa","documentAbbreviation":"ACM","bankHolidayRegionId":"GB-ENG-WLS","settings.bankHolidayRegionId":"GB-ENG-WLS"},"remove":["officeAddress","officeAddressLine2","officeCounty"]}""")
        },
        // As the rulebook answers for "sw1x 9hr" (x look-alikes become x, letters upper case).
        "postcodeInputValue" to { a -> JsonPrimitive((a[0] as JsonPrimitive).content.uppercase()) },
        "organizationCurrencyWriteFields" to { a ->
            if (a[0] == JsonPrimitive("EUR")) json("""{"currencyCode":"EUR","currency":"EUR","settings.currencyCode":"EUR"}""") else JsonNull
        },
        "withDerivedWeekdayPaidHours" to { a -> JsonObject(a[0].jsonObject + mapOf("paidHoursDerived" to JsonPrimitive(true))) },
        "validatePayrollTimePolicy" to { a ->
            if (a[0].jsonObject["standardDayStart"] == JsonPrimitive("07:15")) JsonPrimitive("Working hours use 30-minute steps (e.g. 07:30).") else JsonNull
        },
        "payrollTimePolicySaveConflict" to { a ->
            if (a[0].jsonObject["payrollTimePolicyRevision"] == a[1].jsonObject["payrollTimePolicyRevision"]) JsonNull else JsonPrimitive(stale)
        },
        "payrollTimePolicyApplyNowWriteFields" to { a ->
            JsonObject(mapOf(
                "payrollTimePolicy" to a[0].jsonObject["policy"]!!,
                "payrollTimePolicyEffectiveFrom" to a[0].jsonObject["todayKey"]!!,
                "payrollTimePolicyRevision" to JsonPrimitive(1),
                "payrollTimePolicyScheduled" to JsonNull,
            ))
        },
        "payrollTimePolicyScheduleDateError" to { a ->
            if ((a[0] as JsonPrimitive).content <= (a[1] as JsonPrimitive).content) JsonPrimitive("Choose a date after today, or apply the change from today.") else JsonNull
        },
        "payrollTimePolicyScheduleWriteFields" to { a ->
            JsonObject(mapOf(
                "payrollTimePolicyScheduled" to JsonObject(mapOf("policy" to a[0].jsonObject["policy"]!!, "effectiveFrom" to a[0].jsonObject["effectiveFrom"]!!)),
                "payrollTimePolicyRevision" to JsonPrimitive(1),
            ))
        },
        "payrollTimePolicyCancelScheduleWriteFields" to { _ -> json("""{"payrollTimePolicyScheduled":null,"payrollTimePolicyRevision":1}""") },
        "scheduleOptionsWriteFields" to { _ ->
            json("""{"showOffice":true,"showWorkingFromHome":false,"showSiteSurvey":true,"customItems":["Yard"],"customItemEnabled":{"Yard":true}}""")
        },
        // The contract's `settingsWithMyChanges` cases (1.190.0): what the page changed, field by field, over what is stored.
        "settingsWithMyChanges" to { a ->
            val o = a[0].jsonObject
            val sets = (o["sets"] as? JsonArray).orEmpty().map { it.jsonPrimitive.content }.toSet()
            if (o["opened"] == JsonNull) o.getValue("draft") else laidOver(o["opened"], o["stored"], o["draft"], sets, "") ?: JsonNull
        },
        "parseCompanyDetails" to { a -> a[0] },
        "parseAnnualLeaveDefaults" to { a -> a[0] as? JsonObject ?: json("""{"daysPerYear":25,"startMonth":1,"endMonth":12,"carriesOver":false,"maxCarryOverDays":null}""") },
        "resolveMaterialCutOffClock" to { a ->
            (a[0].jsonObject["organizationSettings"] as? JsonObject)?.get("materialCutOff") ?: json("""{"materialOrderCutOff":true,"materialCutOffHour":14,"materialCutOffMinute":30,"materialCutOffOnSaturday":false,"materialCutOffOnSunday":false}""")
        },
        "resolveWarningDetectionRaw" to { a -> a[0] },
        "parseWarningDetection" to { a ->
            JsonObject(json("""{"clashLookaheadMode":"numberOfDays","clashLookaheadDays":7,"detectClashes":true,"includeWeekendsForUnbookedLabour":false,"excludedUserIdsFromUnbookedWarnings":[]}""") + (a[0] as? JsonObject).orEmpty())
        },
        "materialCutOffToFirestore" to { a -> a[0] },
        "parseMaterialCutOff" to { a -> a[0] },
        "SETTINGS_CLOCK_OPTIONS" to { _ -> JsonArray((0..1410 step 30).map { JsonPrimitive(it) }) },
        "formatMaterialCutOffClock" to { a ->
            val o = a[0].jsonObject
            JsonPrimitive("%02d:%02d".format(o["materialCutOffHour"]!!.jsonPrimitive.content.toInt(), o["materialCutOffMinute"]!!.jsonPrimitive.content.toInt()))
        },
        "leaveYearEndMonth" to { a -> JsonPrimitive(((a[0] as JsonPrimitive).content.toInt() + 10) % 12 + 1) },
        "leaveYearStartMonth" to { a -> JsonPrimitive((a[0] as JsonPrimitive).content.toInt() % 12 + 1) },
        "parseMaxCarryOverDays" to { a -> (a[0] as JsonPrimitive).content.toDoubleOrNull()?.let(::JsonPrimitive) ?: JsonNull },
        // One row for a weekly run, two otherwise, each as given or an empty one (the shape of `parseTimesheetSubmissionList`).
        "parseTimesheetSubmissionList" to { a ->
            val o = a[0].jsonObject
            val given = o["timesheetSubmission"] as JsonArray
            val count = if (o["paymentRunMode"] == JsonPrimitive("recurring_timeframe")) 1 else 2
            JsonArray((0 until count).map { JsonObject(emptyDeadline + (given.getOrNull(it) as? JsonObject).orEmpty()) })
        },
        "defaultTimesheetSubmissionFromPaymentDay" to { a -> JsonObject(emptyDeadline + ("timesheetDeadlineDay" to JsonPrimitive((a[0] as JsonPrimitive).content.toInt() - 1))) },
        "defaultTimesheetSubmissionFromPaymentWeekday" to { _ -> JsonObject(emptyDeadline + ("timesheetDeadlineWeekday" to JsonPrimitive("thursday"))) },
        "timesheetSubmissionNoticeCopy" to { a -> JsonPrimitive("by ${(a[0].jsonObject["deadlineDay"] as JsonPrimitive).content} for ${(a[0].jsonObject["paymentDay"] as JsonPrimitive).content}") },
        "capitalizeTimesheetWeekday" to { a -> JsonPrimitive((a[0] as JsonPrimitive).content.replaceFirstChar(Char::uppercase)) },
        "monthDayOrdinal" to { a -> JsonPrimitive((a[0] as JsonPrimitive).content.let { if (it == "0") "" else "${it}th" }) },
        // The contract's `annualLeaveDaysPerYearCheck` samples (1.175.0): what was typed, and its answer.
        "annualLeaveDaysPerYearCheck" to { a -> json(typedDaysAnswers.getValue((a[0] as JsonPrimitive).content)) },
        // The contract's `annualLeaveDefaultsWriteFields` cases (1.154.0): the fields, or its sentence for nine months.
        "annualLeaveDefaultsWriteFields" to { a ->
            val d = a[0].jsonObject
            if (d["startMonth"] == JsonPrimitive(4) && d["endMonth"] == JsonPrimitive(12)) {
                json("""{"ok":false,"set":null,"message":"The leave year must be 12 months: it ends the month before it starts."}""")
            } else JsonObject(mapOf(
                "ok" to JsonPrimitive(true), "message" to JsonNull,
                "set" to JsonObject(mapOf("annualLeaveDefaults" to d, "bankHolidayRegionId" to a[1], "settings.bankHolidayRegionId" to a[1])),
            ))
        },
        "parseInvoicing" to { a -> JsonObject(a[0].jsonObject + mapOf("paymentRunHistory" to JsonArray(emptyList()), "lineManagerReminderDaysBeforePayday" to JsonPrimitive(2))) },
        "paymentRunHistoryAfterChange" to { a -> a[0].jsonObject["existingHistory"]!! },
        "validateInvoicingSettings" to { a ->
            val weekly = a[0].jsonObject["paymentRunMode"] == JsonPrimitive("recurring_timeframe")
            // Monday to Sunday is the only whole week these tests set (1.201.0, `recurringRunIsWholeWeek`).
            if (weekly && a[0].jsonObject["recurringRunEndDay"] != JsonPrimitive("sunday")) return@to JsonPrimitive(WHOLE_WEEK)
            val ranges = a[0].jsonObject["paymentRunDateRanges"] as JsonArray
            if (!weekly && (ranges[1].jsonObject["endDay"] as JsonPrimitive).content != "31") JsonPrimitive("Payment run 2 must end on day 31 so all days of the month are covered.") else JsonNull
        },
        "invoicingToFirestore" to { a ->
            val s = a[0].jsonObject
            JsonObject(buildMap {
                put("paymentRunMode", s["paymentRunMode"]!!)
                put("paymentDateMode", s["paymentDateMode"]!!)
                put("paymentRunDateRanges", s["paymentRunDateRanges"]!!)
                put("noteToUsers", s["noteToUsers"]!!)
                s["timesheetSubmission"]?.let { put("timesheetSubmission", it) }
            })
        },
        // The contract's "two date ranges to a set period" and "a set period to date_ranges" (1.146.0, P116): the pair
        // changes together; date ranges get the default ranges and two empty dates only when there are not two
        // (RULEBOOK §4.5); `saved` has the reminders rebuilt (one for a set period, one per date range).
        "paymentRunSettingsAfterModeChange" to { a ->
            val settings = a[0].jsonObject
            val recurring = (a[1] as JsonPrimitive).content == "recurring_timeframe"
            val twoRanges = (settings["paymentRunDateRanges"] as? JsonArray)?.size == 2
            val switched = JsonObject(settings + if (recurring) mapOf(
                "paymentRunMode" to JsonPrimitive("recurring_timeframe"), "paymentDateMode" to JsonPrimitive("recurring_date"),
            ) else mapOf(
                "paymentRunMode" to JsonPrimitive("date_ranges"), "paymentDateMode" to JsonPrimitive("specific_dates"),
            ) + if (recurring || twoRanges) emptyMap() else mapOf(
                "paymentRunDateRanges" to Json.parseToJsonElement("""[{"startDay":1,"endDay":15},{"startDay":16,"endDay":31}]"""),
                "paymentDates" to JsonArray(listOf(JsonPrimitive(""), JsonPrimitive(""))),
            ))
            val reminder = if (recurring) REMINDER_RECURRING else REMINDER_RANGE
            JsonObject(mapOf(
                "draft" to switched,
                "saved" to JsonObject(switched + ("timesheetSubmission" to JsonArray(List(if (recurring) 1 else 2) { reminder }))),
            ))
        },
        // As the rulebook's `activePaymentRunSummary` answers on 1 Jan 1970 (§4.5): `notConfigured` only for settings
        // that are not an object; no date ranges are read as the default two (`parsePaymentRunDateRanges`), so the run
        // is still 1–15 January.
        "activePaymentRunSummary" to { a ->
            val settings = a[0] as? JsonObject
            when ((settings?.get("paymentRunMode") as? JsonPrimitive)?.content) {
                null -> json("""{"notConfigured":true}""")
                "recurring_timeframe" -> json("""{"notConfigured":false,"label":"Mon 29 Dec – Sun 4 Jan · paid Fri 9 Jan"}""")
                else -> json("""{"notConfigured":false,"label":"Thu 1 Jan – Thu 15 Jan · paid Tue 20 Jan"}""")
            }
        },
        "lineManagerReminderDaysValidationError" to { a ->
            if ((a[0] as JsonPrimitive).content in setOf("1", "2", "3")) JsonNull else JsonPrimitive("Choose 1, 2 or 3 days before payday for the line manager sign-off reminder.")
        },
        "lineManagerReminderWriteFields" to { a -> JsonObject(mapOf("invoicing.lineManagerReminderDaysBeforePayday" to a[1])) },
        "payePaydayValidationError" to { a -> if ((a[0] as JsonPrimitive).isString) JsonPrimitive("Choose a PAYE payday between the 1st and the 31st.") else JsonNull },
        "payePaydayWriteFields" to { a ->
            JsonObject(mapOf("invoicing.payePayday" to a[1], "invoicing.payePaydayHistory" to JsonArray(listOf(JsonObject(mapOf("day" to a[1], "effectiveFrom" to JsonPrimitive("2026-12-29")))))))
        },
        "payePayday" to { _ -> JsonNull },
        "timesheetSubmissionAfterPaymentDayChange" to { a -> JsonObject(mapOf("timesheetDeadlineDay" to JsonPrimitive((a[1] as JsonPrimitive).content.toInt() - 1))) },
        // As the packed rulebook's `warningDetectionToFirestore` (1.128.0): the five keys, the days clamped, the coverage when given.
        "warningDetectionToFirestore" to { a ->
            val o = a[0].jsonObject
            val days = (o["clashLookaheadDays"] as JsonPrimitive).content.toInt().coerceIn(1, 365)
            JsonObject(buildMap {
                put("detectClashes", o["detectClashes"]!!)
                put("clashLookaheadMode", o["clashLookaheadMode"]!!)
                put("clashLookaheadDays", JsonPrimitive(days))
                put("includeWeekendsForUnbookedLabour", o["includeWeekendsForUnbookedLabour"]!!)
                put("excludedUserIdsFromUnbookedWarnings", o["excludedUserIdsFromUnbookedWarnings"]!!)
                o["weekendCoverage"]?.let { put("weekendCoverage", it) }
            })
        },
        // As `parseWeekendCoverage` answers a typed "8:00" (padded) and a time that is not one (left out with its pair).
        "parseWeekendCoverage" to { _ ->
            json("""{"saturday":{"enabled":true,"start":"08:00","end":"13:00"},"sunday":{"enabled":false,"start":null,"end":null}}""")
        },
        "listedCurrentLabourPeople" to { a -> JsonArray((a[0] as JsonArray).filter { it.jsonObject["deleted"] != JsonPrimitive(true) }) },
        "rosterSegment" to { a -> JsonPrimitive(if (a[0].jsonObject["pending"] == JsonPrimitive(true)) "pending" else "active") },
        "personIdSet" to { a -> JsonArray(listOf(a[0].jsonObject["id"]!!, JsonPrimitive("INV-" + a[0].jsonObject["id"]!!.jsonPrimitive.content))) },
    )

    private fun engine(silent: Set<String> = emptySet()): CannedEngine {
        val all = (cannedOfflineRules + builders).filterKeys { it !in silent }
        return CannedEngine(all.mapValues { (name, answer) -> { a: JsonArray -> asked.getOrPut(name) { mutableListOf() } += a; answer(a) } })
    }

    private val sink = FakeSink().apply { docs["organizations/o1"] = json("""{"name":"Acme","countryCode":"GB","bankHolidayRegionId":"GB-ENG-WLS"}""") }
    private val online = MutableStateFlow(true)

    private fun editor(e: CannedEngine = engine()) =
        OrganisationSettingsEditor(e, FirestoreWriter(e, sink, PendingWrites(), waitMillis = 1_000), OfflineGate(e), online, nowMs = { 0L })

    private fun session(admin: Boolean = true) = Session(
        uid = "u1", email = null, organizationId = "o1", organizationName = "Acme", timeZone = "Europe/London",
        permissionLevel = if (admin) "admin" else "manager", user = JsonObject(emptyMap()),
        userDocument = JsonObject(if (admin) mapOf("adminAccess" to JsonPrimitive(true)) else emptyMap()),
    )

    private val saved = json("""{"countryCode":"GB","bankHolidayRegionId":"GB-ENG-WLS"}""")
    private val company = CompanyDraft(
        name = " Acme ", abbreviation = "acme", hasOfficeAddress = true, line1 = "1 High St", city = "Leeds",
        postcode = " ls1 1aa ", countryCode = "GB", regionId = "GB-ENG",
    )

    // MARK: the hours preview (A72, "Week at a glance")

    @Test fun theGlanceTakesTheRulebooksHoursAndGuessesNone() = runTest {
        val policy = json("""{"standardDayStart":"08:00","saturday":{"countsAsStandardHours":6.5},"sunday":{"countsAsFollowsWeekday":true}}""")
        val rules = cannedOfflineRules + builders + mapOf<String, (JsonArray) -> JsonElement>(
            "withDerivedWeekdayPaidHours" to { a -> a[0] },
            "validatePayrollTimePolicy" to { _ -> JsonNull },
            "weekdayPaidDayPreview" to { _ -> json("""{"paidHours":7.25,"line":"LINE"}""") },
            "weekendCountsAsHours" to { a -> assertEquals("the whole draft is passed", policy, a[1]); if (a[0] == policy["saturday"]) JsonPrimitive(6.5) else JsonPrimitive(7.25) },
            "formatOverviewHours" to { a -> JsonPrimitive((a[0] as JsonPrimitive).content + " worded") },
        )
        val preview = editor(CannedEngine(rules)).hoursPreview(policy, policy, "Europe/London")!!
        assertEquals(HoursGlance(weekdayPaid = "7.25 worded", saturdayCountsAs = "6.5 worded", sundayCountsAs = "7.25 worded"), preview.glance)
        val silent = editor(CannedEngine(rules - "weekendCountsAsHours" - "weekdayPaidDayPreview")).hoursPreview(policy, policy, "Europe/London")!!
        assertEquals(HoursGlance(), silent.glance)
    }

    @Test fun theWeekendLunchIsTheRulesAndOffersNothingWithoutAnAnswer() = runTest {
        val policy = json("""{"unpaidBreakMinutes":30,"saturday":{"breakMinutes":45},"sunday":{}}""")
        val rules = cannedOfflineRules + builders + mapOf<String, (JsonArray) -> JsonElement>(
            "withDerivedWeekdayPaidHours" to { a -> a[0] },
            "validatePayrollTimePolicy" to { _ -> JsonNull },
            "weekendBreakFor" to { a ->
                assertEquals("the whole draft is passed", policy, a[0])
                if (a[1] == policy["saturday"]) json("""{"paid":false,"minutes":45,"start":"11:30","end":"12:15"}""") else JsonNull
            },
            "weekendLunchBreakCopy" to { a -> json("""{"title":"Lunch break on ${(a[1] as JsonPrimitive).content}","detail":"DETAIL"}""") },
            "weekendDayRateNote" to { a -> if (a[1] == JsonPrimitive("saturday")) JsonPrimitive("SAT NOTE") else JsonNull },
            "weekdayDayRateNote" to { _ -> JsonPrimitive("NOTE") },
        )
        val preview = editor(CannedEngine(rules)).hoursPreview(policy, policy, "Europe/London")!!
        assertEquals("NOTE", preview.dayRateNote)
        assertEquals(mapOf("saturday" to WeekendHours("Lunch break on saturday", "DETAIL", paid = false, JsonPrimitive(45), "11:30", "12:15", "SAT NOTE")), preview.weekend)
    }

    // MARK: the boxes (A72, #742 and #73 (4))

    /** The two steps and the lunch limits as `PAYROLL_*` give them, and the words of `weekendCountsAsCopy`. */
    private fun boxRules(policy: JsonObject) = cannedOfflineRules + builders + mapOf<String, (JsonArray) -> JsonElement>(
        "withDerivedWeekdayPaidHours" to { a -> a[0] },
        "validatePayrollTimePolicy" to { _ -> JsonNull },
        "PAYROLL_POLICY_TIME_STEP_MINUTES" to { _ -> JsonPrimitive(30) },
        "PAYROLL_BREAK_TIME_STEP_MINUTES" to { _ -> JsonPrimitive(15) },
        "PAYROLL_POLICY_LIMITS" to { _ -> json("""{"breakMinutes":{"min":0,"max":60}}""") },
        "payrollPolicyTimeOnStep" to { a -> JsonPrimitive((a[0] as JsonPrimitive).content.takeLast(2) in setOf("00", "30")) },
        "payrollBreakTimeOnStep" to { a -> JsonPrimitive((a[0] as JsonPrimitive).content.takeLast(2) in setOf("00", "15", "30", "45")) },
        "payrollBreakMinutesOnStep" to { a -> JsonPrimitive((a[0] as JsonPrimitive).content.toInt() % 15 == 0) },
        "weekendCountsAsCopy" to { _ -> json("""{"label":"LABEL","sameAsWeekdayLabel":"SAME"}""") },
        "weekendCountsAsHours" to { a ->
            assertEquals("the whole draft is passed", policy, a[1])
            val day = a[0] as JsonObject
            if (day["countsAsFollowsWeekday"] == JsonPrimitive(true)) JsonPrimitive(7.25) else day["countsAsStandardHours"] ?: JsonNull
        },
        "weekendCountsAsMax" to { _ -> JsonPrimitive(7) },
        "weekendCountsAsStep" to { a -> JsonPrimitive((a[0] as JsonPrimitive).content.toDouble() + 0.5 * (a[1] as JsonPrimitive).content.toInt()) },
        "formatOverviewHours" to { a -> JsonPrimitive((a[0] as JsonPrimitive).content + " worded") },
        "weekendDayPreview" to { a ->
            if (a[1] == JsonPrimitive("saturday")) json("""{"summary":"SUM","start":"08:00","end":"13:00","rows":[{"line":"LINE","lines":[{"kind":"standard","label":"L1","value":"V1"},{"kind":"total","label":"L2","value":"V2"}]}]}""")
            else json("""{"summary":"SUN","start":"09:00","end":"12:00","rows":[{"line":"ONLY LINE","lines":[]}]}""")
        },
    )

    private val boxPolicy = json(
        """{"standardDayStart":"07:45","standardDayEnd":"16:00","breakWindowStart":"12:10","breakWindowEnd":"12:45","unpaidBreakMinutes":20,
            "saturday":{"definedWindowStart":"08:00","definedWindowEnd":"13:10","countsAsStandardHours":6.5},"sunday":{"countsAsFollowsWeekday":true}}""",
    )

    @Test fun theBoxesOfferTheRulebooksStepsAndMarkWhatIsOffThem() = runTest {
        val preview = editor(CannedEngine(boxRules(boxPolicy))).hoursPreview(boxPolicy, boxPolicy, "Europe/London")!!
        val choices = preview.choices!!
        assertEquals(listOf("00:00", "00:30", "01:00"), choices.dayTimes.take(3))
        assertEquals("23:30" to 48, choices.dayTimes.last() to choices.dayTimes.size)
        assertEquals("23:45" to 96, choices.breakTimes.last() to choices.breakTimes.size)
        assertEquals(listOf(0, 15, 30, 45, 60), choices.breakMinutes)
        assertEquals(setOf("standardDayStart", "breakWindowStart", "unpaidBreakMinutes", "saturday.definedWindowEnd"), preview.offStep)
    }

    @Test fun countsAsAndTheExampleAreTheRulebooks() = runTest {
        val preview = editor(CannedEngine(boxRules(boxPolicy))).hoursPreview(boxPolicy, boxPolicy, "Europe/London")!!
        assertEquals(WeekendCountsAs("SAME", "LABEL", sameAsWeekday = false, "6.5 worded"), preview.countsAs["saturday"])
        assertEquals(WeekendCountsAs("SAME", "LABEL", sameAsWeekday = true, "7.25 worded"), preview.countsAs["sunday"])
        assertEquals(
            WeekendExample("08:00", "13:00", listOf(WeekendExample.Line("L1", "V1", total = false), WeekendExample.Line("L2", "V2", total = true)), "LINE"),
            preview.examples["saturday"],
        )
        assertEquals(WeekendExample("09:00", "12:00", emptyList(), "ONLY LINE"), preview.examples["sunday"])
    }

    @Test fun withoutTheRulebooksStepsOrWordsNoListAndNoCountsAsIsMadeUp() = runTest {
        val silent = editor(CannedEngine(boxRules(boxPolicy) - "PAYROLL_BREAK_TIME_STEP_MINUTES" - "weekendCountsAsCopy")).hoursPreview(boxPolicy, boxPolicy, "Europe/London")!!
        assertEquals(null, silent.choices)
        assertEquals(emptySet<String>(), silent.offStep)
        assertEquals(emptyMap<String, WeekendCountsAs>(), silent.countsAs)
    }

    /** On: the weekday paid day. Off: the cap. − : one step from what it counts as now. Nothing without an answer. */
    @Test fun sameAsWeekdayAndCountsAsStoreTheRulebooksNumbers() = runTest {
        val e = editor(CannedEngine(boxRules(boxPolicy)))
        assertEquals(mapOf("countsAsFollowsWeekday" to JsonPrimitive(true), "countsAsStandardHours" to JsonPrimitive(7.25)), e.weekendSameAsWeekday(boxPolicy, on = true))
        assertEquals(mapOf("countsAsFollowsWeekday" to JsonPrimitive(false), "countsAsStandardHours" to JsonPrimitive(7)), e.weekendSameAsWeekday(boxPolicy, on = false))
        assertEquals(mapOf("countsAsStandardHours" to JsonPrimitive(6.0)), e.weekendCountsAsStepped(boxPolicy, "saturday", up = false))
        val silent = editor(CannedEngine(boxRules(boxPolicy) - "weekendCountsAsMax" - "weekendCountsAsStep"))
        assertEquals(null, silent.weekendSameAsWeekday(boxPolicy, on = false))
        assertEquals(null, silent.weekendCountsAsStepped(boxPolicy, "saturday", up = true))
    }

    /** The picker's first day: tomorrow in the organisation's zone, when the rulebook has nothing against it. */
    @Test fun theFirstScheduleDayIsTomorrowWhenTheRulebookAllowsIt() = runTest {
        val days = mapOf<String, (JsonArray) -> JsonElement>("dayKeyInOrganizationZone" to { _ -> JsonPrimitive("2026-12-31") }, "addCalendarDayKeys" to { a ->
            assertEquals(listOf("2026-12-31", "1"), a.map { (it as JsonPrimitive).content })
            JsonPrimitive("2027-01-01")
        })
        fun rules(error: JsonElement) = CannedEngine(cannedOfflineRules + builders + days + mapOf<String, (JsonArray) -> JsonElement>(
            "payrollTimePolicyScheduleDateError" to { a -> assertEquals(listOf("2027-01-01", "2026-12-31"), a.map { (it as JsonPrimitive).content }); error },
        ))
        assertEquals("2027-01-01", editor(rules(JsonNull)).firstScheduleDay(session()))
        assertEquals(null, editor(rules(JsonPrimitive("No"))).firstScheduleDay(session()))
    }

    // MARK: who, and the connection

    @Test fun aManagerSavesNothing() = runTest {
        assertEquals(SettingsSave.NotAllowed, editor().saveCompany(session(admin = false), saved, company, null))
        assertEquals(SettingsSave.NotAllowed, editor().saveCurrency(session(admin = false), "EUR"))
        assertTrue(sink.committedUpdates.isEmpty())
        assertEquals(0, sink.transactionRuns)
    }

    @Test fun offlineEveryPageIsGreyedWithTheRulebooksWords() = runTest {
        online.value = false
        val e = editor()
        for (page in OrgSettingsSave.entries) {
            assertEquals(page.name, ActionGate.Disabled("Connect to the internet to change this"), e.saveGate(page, online = false))
        }
        assertEquals(SettingsSave.Offline("Connect to the internet to change this"), e.saveCurrency(session(), "EUR"))
        assertTrue(sink.written.isEmpty())
        assertEquals(listOf("settings.company_details", "settings.currency", "settings.working_hours_overtime", "settings.schedule_options", "settings.material_order_cut_off", "settings.payment_runs", "settings.warnings", "settings.annual_leave"), OrgSettingsSave.entries.map { it.actionId })
    }

    @Test fun noPermissionAnswerOrOfflineAnswerWritesNothing() = runTest {
        assertEquals(SettingsSave.RulesUnavailable, editor(engine(silent = setOf("permissionLevelOf"))).saveCurrency(session(), "EUR"))
        assertEquals(SettingsSave.RulesUnavailable, editor(engine(silent = setOf("offlineAvailability"))).saveCurrency(session(), "EUR"))
        assertTrue(sink.written.isEmpty())
    }

    // MARK: company details

    @Test fun companyDetailsIsOnePartialUpdateOfTheBuildersFields() = runTest {
        assertEquals(SettingsSave.Saved, editor().saveCompany(session(), saved, company, null))
        val (path, fields) = sink.committedUpdates.single()
        assertEquals("organizations/o1", path)
        assertEquals("Acme", fields["name"])
        assertEquals("GB-ENG-WLS", fields["settings.bankHolidayRegionId"])
        assertEquals("DELETE", fields["officeAddressLine2"])
        assertEquals("DELETE", fields["officeAddress"])
        assertEquals("android", fields["updatedFrom"])
        assertEquals("u1", fields["updatedBy"])
        assertEquals("SERVER_TIME", fields["updatedAt"])
        assertFalse("the map centre is left as stored", "defaultLatitude" in fields || "defaultLongitude" in fields)
        assertFalse("the logo is left as stored", "companyLogoURL" in fields)
        assertTrue("never a merge", sink.sets.isEmpty())
    }

    // MARK: the company's map (P111 e)

    private val asksFor = mutableListOf<Pair<String, String>>()

    private fun mapRules(stays: Boolean = false, query: String? = "1 High St, Leeds, LS1 1AA"): Map<String, (JsonArray) -> JsonElement> = mapOf(
        "companyMapCentreStays" to { _ -> JsonPrimitive(stays) },
        "companyMapCentreQuery" to { _ -> query?.let(::JsonPrimitive) ?: JsonNull },
        "companyMapCentre" to { a ->
            val asked = a[0].jsonObject
            assertEquals("GB", asked["countryCode"]!!.jsonPrimitive.content)
            asked["geocoded"] as? JsonObject ?: json("""{"latitude":51.5074,"longitude":-0.1278}""")
        },
    )

    private fun mapEditor(rules: Map<String, (JsonArray) -> JsonElement>, found: FoundPlace?): OrganisationSettingsEditor {
        val e = CannedEngine((cannedOfflineRules + builders + rules).mapValues { (name, answer) -> { a: JsonArray -> asked.getOrPut(name) { mutableListOf() } += a; answer(a) } })
        val search = AddressSearch { address, country -> asksFor += address to country; found }
        return OrganisationSettingsEditor(e, FirestoreWriter(e, sink, PendingWrites(), waitMillis = 1_000), OfflineGate(e), online, nowMs = { 0L }, addresses = search)
    }

    private fun centreGiven() = asked.getValue("companyDetailsWriteFields").single()[0].jsonObject.let { it["defaultLatitude"] to it["defaultLongitude"] }

    @Test fun theOfficeAddressIsLookedUpInTheCompanysCountryAndItsPlaceGoesToTheBuilder() = runTest {
        assertEquals(SettingsSave.Saved, mapEditor(mapRules(), FoundPlace(53.79, -1.54)).saveCompany(session(), saved, company, null))
        assertEquals(listOf("1 High St, Leeds, LS1 1AA" to "GB"), asksFor)
        assertEquals(JsonPrimitive(53.79) to JsonPrimitive(-1.54), centreGiven())
    }

    @Test fun anAddressNotFoundOrNoneAtAllGivesTheRulebooksCapital() = runTest {
        mapEditor(mapRules(), null).saveCompany(session(), saved, company, null)
        assertEquals(JsonPrimitive(51.5074) to JsonPrimitive(-0.1278), centreGiven())
        asked.clear(); asksFor.clear()
        mapEditor(mapRules(query = null), FoundPlace(1.0, 1.0)).saveCompany(session(), saved, company, null)
        assertTrue("nothing to look up", asksFor.isEmpty())
        assertEquals(JsonPrimitive(51.5074) to JsonPrimitive(-0.1278), centreGiven())
    }

    @Test fun aSaveThatLeavesTheAddressAloneLooksNothingUpAndLeavesTheMap() = runTest {
        assertEquals(SettingsSave.Saved, mapEditor(mapRules(stays = true), FoundPlace(53.79, -1.54)).saveCompany(session(), saved, company, null))
        assertTrue(asksFor.isEmpty())
        assertEquals(null to null, centreGiven())
    }

    /** The page can stop the save until then ([OrgSettingsSaves.saveCompany]'s `beforeWrite`). */
    @Test fun thePageIsToldAfterTheAddressIsLookedUpAndBeforeAnythingIsWritten() = runTest {
        var told = 0
        assertEquals(SettingsSave.Saved, mapEditor(mapRules(), FoundPlace(53.79, -1.54)).saveCompany(session(), saved, company, null) {
            told++
            assertEquals("looked up already", 1, asksFor.size)
            assertTrue("nothing written yet", sink.committedUpdates.isEmpty())
        })
        assertEquals(1, told)
        assertEquals(1, sink.committedUpdates.size)
    }

    @Test fun withoutAnAnswerAboutTheMapNothingIsSaved() = runTest {
        for (rule in mapRules().keys) {
            assertEquals(rule, SettingsSave.RulesUnavailable, mapEditor(mapRules() - rule, FoundPlace(53.79, -1.54)).saveCompany(session(), saved, company, null))
        }
        assertTrue(sink.committedUpdates.isEmpty())
    }

    @Test fun theBuilderGetsThePostcodeAsTypedAndTheSavedCountryAsPrevious() = runTest {
        editor().saveCompany(session(), saved, company, null)
        val input = asked.getValue("companyDetailsWriteFields").single()[0].jsonObject
        assertEquals(" ls1 1aa ", input["officePostcode"]!!.jsonPrimitive.content)
        assertEquals("GB-ENG-WLS", input["bankHolidayRegionId"]!!.jsonPrimitive.content)
        assertEquals(saved, input["previous"])
        assertFalse("defaultLatitude" in input)
        assertFalse("companyLogoURL" in input)
    }

    @Test fun thePostcodeFieldIsTheRulebooksInputValue() = runTest {
        assertEquals("SW1X 9HR", editor().postcodeInput("sw1x 9hr"))
        assertEquals(listOf(JsonArray(listOf(JsonPrimitive("sw1x 9hr")))), asked.getValue("postcodeInputValue"))
        assertNull(editor(engine(silent = setOf("postcodeInputValue"))).postcodeInput("sw1x 9hr"))
    }

    /** iOS `showAbbreviationLimitToast`: said only when a letter or digit was left out, not when a space was. */
    @Test fun moreThanTheAbbreviationKeepsIsNoticed() = runTest {
        // As the rulebook answers: letters and digits only, the first three, upper case.
        val keeps = "normalizeDocumentAbbreviation" to { a: JsonArray -> JsonPrimitive(a[0].jsonPrimitive.content.filter(Char::isLetterOrDigit).take(3).uppercase()) }
        val e = editor(CannedEngine(cannedOfflineRules + keeps))
        assertEquals(AbbreviationInput("RAC", cutShort = true), e.abbreviationInput("race"))
        assertEquals(AbbreviationInput("AAA", cutShort = true), e.abbreviationInput("aaaa"))
        assertEquals(AbbreviationInput("RAC", cutShort = false), e.abbreviationInput("r ac-"))
        assertEquals(AbbreviationInput("RA", cutShort = false), e.abbreviationInput("ra"))
        assertEquals(AbbreviationInput("", cutShort = false), e.abbreviationInput(" -"))
        assertNull(editor(engine(silent = setOf("normalizeDocumentAbbreviation"))).abbreviationInput("race"))
    }

    /** iOS `regionBlocksSave`: Save's own check says whether the region stops it, whatever else is still blank. */
    @Test fun aNewCountryWithNoRegionBlocksSave() = runTest {
        val prompt = """{"required":true,"message":"Choose a region","choices":[],"defaultRegionId":null}"""
        fun rules(required: Boolean) = cannedOfflineRules + mapOf<String, (JsonArray) -> JsonElement>(
            "launchCountryOptions" to { _ -> Json.parseToJsonElement("""[{"code":"GB","title":"United Kingdom"},{"code":"IE","title":"Ireland"}]""") },
            "bankHolidayRegionsForCountry" to { _ -> Json.parseToJsonElement("""[{"id":"IE","title":"Ireland"}]""") },
            "companyDetailsRegionPrompt" to { _ -> json(if (required) prompt else """{"required":false}""") },
            "normalizeBankHolidayRegionId" to { a -> a[0] },
            "companyMapDefaultText" to { a -> JsonPrimitive("Map default for ${a[0].jsonPrimitive.content}") },
            "companyDetailsValidationError" to { a ->
                val input = a[0].jsonObject
                assertEquals(JsonPrimitive(false), input["hasOfficeAddress"])
                assertTrue(input["name"]!!.jsonPrimitive.content.isNotBlank())
                if (input["bankHolidayRegionId"] == JsonPrimitive("IE")) JsonNull else JsonPrimitive("Choose a region")
            },
        )
        val ireland = company.copy(name = "", countryCode = "IE", regionId = "")
        val blocked = editor(CannedEngine(rules(required = true))).companyChoices(saved, ireland)!!
        assertEquals("Choose a region", blocked.regionPrompt)
        assertTrue(blocked.regionBlocksSave)
        assertFalse(editor(CannedEngine(rules(required = true))).companyChoices(saved, ireland.copy(regionId = "IE"))!!.regionBlocksSave)
        val same = editor(CannedEngine(rules(required = false))).companyChoices(saved, company)!!
        assertNull(same.regionPrompt)
        assertFalse(same.regionBlocksSave)
        // Rulebook 1.185.0 `companyMapDefaultText` (P837): the country chosen, not the saved one.
        assertEquals("Map default for IE" to "Map default for GB", blocked.mapDefault to same.mapDefault)
        assertNull(editor(CannedEngine(rules(required = false) - "companyMapDefaultText")).companyChoices(saved, company))
        assertNull("no answer is never a free Save", editor(CannedEngine(rules(required = true) - "companyDetailsValidationError")).companyChoices(saved, ireland))
    }

    @Test fun withoutAnOfficeAddressNoAddressGoesIn() = runTest {
        editor().saveCompany(session(), saved, company.copy(hasOfficeAddress = false), null)
        val input = asked.getValue("companyDetailsWriteFields").single()[0].jsonObject
        assertFalse("officeAddressLine1" in input)
        assertFalse("officePostcode" in input)
    }

    @Test fun aRefusedDraftIsTheRulebooksSentenceAndNothingIsWritten() = runTest {
        assertEquals(
            SettingsSave.Invalid("Name, country, address line 1 and town are required."),
            editor().saveCompany(session(), saved, company.copy(name = " "), null),
        )
        assertTrue(sink.committedUpdates.isEmpty())
    }

    @Test fun aServerRefusalIsFailedWithItsCode() = runTest {
        sink.transactionErrors += Refusal("permission-denied")
        val result = editor().saveCompany(session(), saved, company, null)
        assertEquals(SettingsSave.Failed("Could not save the company details. The server refused it.", "permission-denied"), result)
    }

    /** What was not saved, then why, on every page; Schedule options' page puts its own words first itself. */
    @Test fun everyPageSaysWhatWasNotSavedAndWhy() = runTest {
        val e = editor()
        val policy = json("""{"standardDayStart":"08:00","standardDayEnd":"16:00"}""")
        val clock = json("""{"materialOrderCutOff":true,"materialCutOffHour":14,"materialCutOffMinute":30,"materialCutOffOnSaturday":false,"materialCutOffOnSunday":false}""")
        val pages = listOf<Pair<String, suspend () -> SettingsSave>>(
            "Could not save the company details. " to { e.saveCompany(session(), saved, company, null) },
            "Could not save working hours. " to { e.applyHoursNow(session(), base, loaded, policy) },
            "Could not schedule the change. " to { e.scheduleHours(session(), base, loaded, policy, "2027-01-04") },
            "Could not cancel the scheduled change. " to { e.cancelScheduledHours(session(), base) },
            "" to { e.saveScheduleOptions(session(), ScheduleOptionsDraft(showWorkingFromHome = false), null) },
            "Could not save the material cut-off. " to { e.saveCutOff(session(), clock, CutOffDraft(minutes = 9 * 60 + 30), null) },
            "Could not save payment run settings. " to { e.savePayRuns(session(), payRuns, null, reminderChanged = false, payeChanged = false) },
            "Could not save warning settings. " to { e.saveWarnings(session(), warnings, null) },
            "Could not save annual leave defaults. " to { e.saveLeaveDefaults(session(), leave, null) },
        )
        for ((sentence, save) in pages) {
            sink.transactionErrors += Refusal("permission-denied")
            assertEquals(SettingsSave.Failed("${sentence}The server refused it.", "permission-denied"), save())
            sink.transactionErrors += Refusal("aborted")
            assertEquals(SettingsSave.Failed(if (sentence.isEmpty()) "Please try again." else "${sentence}Try again.", "aborted"), save())
        }
        assertTrue(sink.committedUpdates.isEmpty())
    }

    /** Known issue #128: no answer in 15 s is "waiting for the server", then the server's late answer. */
    @Test fun aSaveTheServerDoesNotAnswerWaitsForItsLateAnswer() = runTest {
        sink.answerAtOnce = null
        val waiting = editor().saveCurrency(session(), "EUR") as SettingsSave.WaitingForServer
        assertEquals(FirestoreWriter.SERVER_ANSWER_LIMIT_MILLIS, testScheduler.currentTime)
        sink.finish!!(null)
        assertEquals(SettingsSave.Saved, waiting.confirmation.outcome())
        val refused = editor().saveCurrency(session(), "EUR") as SettingsSave.WaitingForServer
        sink.finish!!(Refusal("permission-denied"))
        assertEquals(SettingsSave.Failed("Could not save settings. The server refused it.", "permission-denied"), refused.confirmation.outcome())
        assertEquals(2, sink.written.size)
    }

    // MARK: currency

    @Test fun currencyWritesTheThreeFields() = runTest {
        assertEquals(SettingsSave.Saved, editor().saveCurrency(session(), "EUR"))
        val fields = sink.written.single().second
        assertEquals("EUR", fields["currencyCode"])
        assertEquals("EUR", fields["currency"])
        assertEquals("EUR", fields["settings.currencyCode"])
    }

    @Test fun aCurrencyTheRulebookDoesNotListIsNotGuessed() = runTest {
        assertEquals(SettingsSave.RulesUnavailable, editor().saveCurrency(session(), "XXX"))
        assertTrue(sink.written.isEmpty())
    }

    // MARK: working hours

    private val loaded = json("""{"standardDayStart":"07:30","standardDayEnd":"16:00"}""")
    private val base = json("""{"name":"Acme","payrollTimePolicyRevision":0}""")

    @Test fun applyFromTodayReadsTheServerCopyAndWritesTheBuildersFields() = runTest {
        sink.docs["organizations/o1"] = base
        val policy = json("""{"standardDayStart":"08:00","standardDayEnd":"16:00"}""")
        assertEquals(SettingsSave.Saved, editor().applyHoursNow(session(), base, loaded, policy))
        val (path, fields) = sink.committedUpdates.single()
        assertEquals("organizations/o1", path)
        assertEquals("2026-12-11", fields["payrollTimePolicyEffectiveFrom"])
        assertEquals(mapOf("standardDayStart" to "08:00", "standardDayEnd" to "16:00"), fields["payrollTimePolicy"])
        assertTrue("payrollTimePolicyScheduled" in fields)
        assertNull(fields["payrollTimePolicyScheduled"])
        assertEquals("android", fields["updatedFrom"])
        assertEquals("SERVER_TIME", fields["updatedAt"])
        // The check is on the policy as it will be saved, against the one the page loaded.
        val check = asked.getValue("validatePayrollTimePolicy").single()
        assertEquals(JsonPrimitive(true), check[0].jsonObject["paidHoursDerived"])
        assertEquals(loaded, check[1])
    }

    @Test fun aStaleSaveIsRefusedWithTheRulebooksMessage() = runTest {
        sink.docs["organizations/o1"] = json("""{"name":"Acme","payrollTimePolicyRevision":3}""")
        val policy = json("""{"standardDayStart":"08:00","standardDayEnd":"16:00"}""")
        assertEquals(SettingsSave.Invalid(stale), editor().applyHoursNow(session(), base, loaded, policy))
        assertTrue(sink.committedUpdates.isEmpty())
    }

    @Test fun anOffStepTimeIsRefusedBeforeAnyRead() = runTest {
        val policy = json("""{"standardDayStart":"07:15","standardDayEnd":"16:00"}""")
        assertEquals(SettingsSave.Invalid("Working hours use 30-minute steps (e.g. 07:30)."), editor().applyHoursNow(session(), base, loaded, policy))
        assertEquals(0, sink.transactionRuns)
    }

    @Test fun scheduleRefusesTodayAndWritesALaterDay() = runTest {
        sink.docs["organizations/o1"] = base
        val policy = json("""{"standardDayStart":"08:00","standardDayEnd":"16:00"}""")
        assertEquals(
            SettingsSave.Invalid("Choose a date after today, or apply the change from today."),
            editor().scheduleHours(session(), base, loaded, policy, "2026-12-11"),
        )
        assertEquals(SettingsSave.Saved, editor().scheduleHours(session(), base, loaded, policy, "2027-01-04"))
        val fields = sink.committedUpdates.single().second
        assertEquals("2027-01-04", (fields["payrollTimePolicyScheduled"] as Map<*, *>)["effectiveFrom"])
    }

    @Test fun cancelScheduledWritesTheBuildersFields() = runTest {
        sink.docs["organizations/o1"] = base
        assertEquals(SettingsSave.Saved, editor().cancelScheduledHours(session(), base))
        assertNull(sink.committedUpdates.single().second["payrollTimePolicyScheduled"])
    }

    @Test fun noBuilderAnswerInsideTheTransactionWritesNothing() = runTest {
        sink.docs["organizations/o1"] = base
        val policy = json("""{"standardDayStart":"08:00","standardDayEnd":"16:00"}""")
        assertEquals(
            SettingsSave.RulesUnavailable,
            editor(engine(silent = setOf("payrollTimePolicyApplyNowWriteFields"))).applyHoursNow(session(), base, loaded, policy),
        )
        assertTrue(sink.committedUpdates.isEmpty())
    }

    // MARK: schedule options, cut-off

    @Test fun scheduleOptionsAreWrittenWholeAtTheirFieldPath() = runTest {
        val draft = ScheduleOptionsDraft(showWorkingFromHome = false, customItems = listOf(" Yard ", "yard"), customItemEnabled = mapOf(" Yard " to true))
        assertEquals(SettingsSave.Saved, editor().saveScheduleOptions(session(), draft, null))
        val fields = sink.committedUpdates.single().second
        assertEquals(listOf("Yard"), (fields["settings.myScheduleOptions"] as Map<*, *>)["customItems"])
        assertEquals(false, (fields["settings.myScheduleOptions"] as Map<*, *>)["showWorkingFromHome"])
        assertEquals(listOf(" Yard ", "yard"), (asked.getValue("scheduleOptionsWriteFields").last()[0].jsonObject["customItems"] as JsonArray).map { it.jsonPrimitive.content })
    }

    @Test fun cutOffWritesTheSwitchesAndKeepsTheStoredTime() = runTest {
        val clock = json("""{"materialOrderCutOff":true,"materialCutOffHour":14,"materialCutOffMinute":30,"materialCutOffOnSaturday":false,"materialCutOffOnSunday":false}""")
        assertEquals(SettingsSave.Saved, editor().saveCutOff(session(), clock, CutOffDraft(on = false, saturday = true, sunday = false), null))
        val map = sink.committedUpdates.single().second["settings.materialCutOff"] as Map<*, *>
        assertEquals(false, map["materialOrderCutOff"])
        assertEquals(true, map["materialCutOffOnSaturday"])
        assertEquals(14L, map["materialCutOffHour"])
        assertEquals(30L, map["materialCutOffMinute"])
    }

    /** A chosen time is written as its hour and minute, through the rulebook's own reading of it. */
    @Test fun cutOffWritesAChosenTime() = runTest {
        val clock = json("""{"materialOrderCutOff":true,"materialCutOffHour":14,"materialCutOffMinute":30,"materialCutOffOnSaturday":false,"materialCutOffOnSunday":false}""")
        assertEquals(SettingsSave.Saved, editor().saveCutOff(session(), clock, CutOffDraft(minutes = 9 * 60 + 30), null))
        val map = sink.committedUpdates.single().second["settings.materialCutOff"] as Map<*, *>
        assertEquals(9L, map["materialCutOffHour"])
        assertEquals(30L, map["materialCutOffMinute"])
        assertEquals(JsonPrimitive(9), asked.getValue("parseMaterialCutOff").single()[0].jsonObject["materialCutOffHour"])
    }

    @Test fun cutOffWithoutTheRulebooksReadingWritesNothing() = runTest {
        assertEquals(SettingsSave.RulesUnavailable, editor(engine(silent = setOf("parseMaterialCutOff"))).saveCutOff(session(), json("{}"), CutOffDraft(minutes = 60), null))
        assertTrue(sink.committedUpdates.isEmpty())
    }

    /** The rulebook's times (P677), each named by the rulebook; no list or no names is no answer, never the app's own list. */
    @Test fun cutOffTimesAreEveryHalfHour() = runTest {
        val times = editor().cutOffTimes()!!
        assertEquals(48, times.size)
        assertEquals(OrgChoice("0", "00:00"), times.first())
        assertEquals(OrgChoice("1410", "23:30"), times.last())
        for (silent in listOf("SETTINGS_CLOCK_OPTIONS", "formatMaterialCutOffClock")) assertNull(silent, editor(engine(silent = setOf(silent))).cutOffTimes())
    }

    // MARK: annual leave defaults

    private val leave = LeaveDefaultsDraft(days = "27,5", startMonth = 4, endMonth = 3, carriesOver = true, maxCarry = "5", regionId = "GB-ENG-WLS")

    /** Exactly the rulebook's fields, with who and when: nothing else on the organisation is touched. */
    @Test fun leaveDefaultsWriteTheRulebooksFields() = runTest {
        assertEquals(SettingsSave.Saved, editor().saveLeaveDefaults(session(), leave, null))
        val fields = sink.committedUpdates.single().second
        assertEquals(mapOf("daysPerYear" to 27.5, "startMonth" to 4L, "endMonth" to 3L, "carriesOver" to true, "maxCarryOverDays" to 5.0), fields["annualLeaveDefaults"])
        assertEquals("GB-ENG-WLS", fields["bankHolidayRegionId"])
        assertEquals("GB-ENG-WLS", fields["settings.bankHolidayRegionId"])
        assertEquals("android", fields["updatedFrom"])
        assertEquals("u1", fields["updatedBy"])
    }

    /** Carrying over off, or a blank cap, writes "no cap" (null), so an old cap never stays behind. */
    @Test fun noCapIsWrittenAsNone() = runTest {
        assertEquals(SettingsSave.Saved, editor().saveLeaveDefaults(session(), leave.copy(carriesOver = false), null))
        assertEquals(SettingsSave.Saved, editor().saveLeaveDefaults(session(), leave.copy(maxCarry = " "), null))
        for ((_, fields) in sink.committedUpdates) {
            val map = fields["annualLeaveDefaults"] as Map<*, *>
            assertTrue("maxCarryOverDays" in map)
            assertNull(map["maxCarryOverDays"])
        }
    }

    /** Known issue #662 (b): 400 days used to be saved here, while the website refused them. */
    @Test fun moreThanTheMostDaysAreRefusedInTheRulebooksWords() = runTest {
        for (days in listOf("366", "400")) assertEquals(days, SettingsSave.Invalid(daysRefused), editor().saveLeaveDefaults(session(), leave.copy(days = days), null))
        assertTrue(sink.committedUpdates.isEmpty())
        assertEquals(SettingsSave.Saved, editor().saveLeaveDefaults(session(), leave.copy(days = "365"), null))
        assertEquals(365.0, (sink.committedUpdates.single().second["annualLeaveDefaults"] as Map<*, *>)["daysPerYear"])
    }

    /** An empty box is refused: it is never written, and never saved as the 25 a missing figure is read as. */
    @Test fun aBlankBoxNeverSavesTheDefault() = runTest {
        for (days in listOf("", "   ")) assertEquals("[$days]", SettingsSave.Invalid(daysRefused), editor().saveLeaveDefaults(session(), leave.copy(days = days), null))
        assertEquals("exactly as typed", listOf("", "   "), asked.getValue("annualLeaveDaysPerYearCheck").map { (it[0] as JsonPrimitive).content })
        assertFalse("the days are asked first", "annualLeaveDefaultsWriteFields" in asked)
        assertTrue(sink.committedUpdates.isEmpty())
    }

    @Test fun leaveDefaultsNeedDaysAboveZeroAndTwelveMonths() = runTest {
        for (days in listOf("0", "-3", "twenty", "NaN")) assertEquals(days, SettingsSave.Invalid(daysRefused), editor().saveLeaveDefaults(session(), leave.copy(days = days), null))
        assertEquals(
            SettingsSave.Invalid("The leave year must be 12 months: it ends the month before it starts."),
            editor().saveLeaveDefaults(session(), leave.copy(endMonth = 12), null),
        )
        assertEquals(SettingsSave.NotAllowed, editor().saveLeaveDefaults(session(admin = false), leave, null))
        for (rule in listOf("annualLeaveDaysPerYearCheck", "annualLeaveDefaultsWriteFields")) {
            assertEquals(rule, SettingsSave.RulesUnavailable, editor(engine(silent = setOf(rule))).saveLeaveDefaults(session(), leave, null))
        }
        assertTrue(sink.committedUpdates.isEmpty())
    }

    /** The leave year stays 12 months whichever month is chosen. */
    @Test fun choosingOneMonthMovesTheOther() = runTest {
        assertEquals(leave.copy(startMonth = 1, endMonth = 12), editor().withLeaveStart(leave, 1))
        assertEquals(leave.copy(startMonth = 9, endMonth = 8), editor().withLeaveEnd(leave, 8))
        assertNull(editor(engine(silent = setOf("leaveYearEndMonth"))).withLeaveStart(leave, 1))
    }

    @Test fun daysAreShownAsTheyAreTyped() {
        assertEquals(listOf("25", "27.5", "100", "0"), listOf(25.0, 27.5, 100.0, 0.0).map(::typedDays))
    }

    // MARK: payment runs

    private val invoicing = json("""{"paymentRunMode":"date_ranges","paymentDateMode":"specific_dates","paymentRunDateRanges":[{"startDay":1,"endDay":15},{"startDay":16,"endDay":31}],"paymentDates":["20","5"],"noteToUsers":"hi"}""")
    private val payRuns = PayRunsDraft(
        ranges = listOf("1" to "15", "16" to "31"), paymentDates = listOf("20", "5"), note = "Hello", reminderDays = 2,
    )

    /** No `invoicing` map yet: read as an empty one and written as the same field paths (web `saveInvoicingSettings`). */
    @Test fun withNoInvoicingMapOnTheServerTheSaveMakesIt() = runTest {
        sink.docs["organizations/o1"] = json("""{"name":"Acme"}""")
        assertEquals(SettingsSave.Saved, editor().savePayRuns(session(), payRuns, null, reminderChanged = false, payeChanged = false))
        assertEquals(JsonObject(emptyMap()), asked.getValue("parseInvoicing").first()[0])
        val written = sink.committedUpdates.single().toString()
        assertTrue(written, "invoicing.noteToUsers=Hello" in written && "invoicing.paymentRunMode=date_ranges" in written)
    }

    @Test fun paymentRunsAreFieldPathsUnderInvoicingWithMetadata() = runTest {
        sink.docs["organizations/o1"] = JsonObject(mapOf("invoicing" to invoicing))
        assertEquals(SettingsSave.Saved, editor().savePayRuns(session(), payRuns, null, reminderChanged = false, payeChanged = false))
        val fields = sink.committedUpdates.single().second
        assertEquals("Hello", fields["invoicing.noteToUsers"])
        assertEquals("date_ranges", fields["invoicing.paymentRunMode"])
        assertFalse("invoicing" in fields)
        assertFalse("the reminder is written only when changed", "invoicing.lineManagerReminderDaysBeforePayday" in fields)
        assertFalse("invoicing.payePayday" in fields)
        assertEquals("android", fields["updatedFrom"])
        // iOS's settings carry no reminder: `invoicingToFirestore` never writes it.
        assertEquals(JsonNull, asked.getValue("invoicingToFirestore").single()[0].jsonObject["lineManagerReminderDaysBeforePayday"])
    }

    /** 1.146.0 (P116): a switched mode goes with its payment date setting, and the reminders are rebuilt for it. */
    @Test fun aSwitchedModeIsSavedWithItsPaymentDateAndItsRebuiltReminders() = runTest {
        sink.docs["organizations/o1"] = JsonObject(mapOf("invoicing" to invoicing))
        val rows = JsonArray(listOf(REMINDER_RANGE, REMINDER_RANGE))
        val switched = editor().withRunMode(payRuns.copy(timesheetSubmission = rows), "recurring_timeframe")!!
        assertEquals("recurring_timeframe" to "recurring_date", switched.runMode to switched.payDateMode)
        assertEquals("the page keeps the reminders while editing", rows, switched.timesheetSubmission)

        assertEquals(SettingsSave.Saved, editor().savePayRuns(session(), switched, null, reminderChanged = false, payeChanged = false))
        val fields = sink.committedUpdates.single().second
        // Exactly what is written: the pair together, the one reminder of a set period, nothing half-changed.
        assertEquals(
            setOf(
                "invoicing.paymentRunMode", "invoicing.paymentDateMode", "invoicing.paymentRunDateRanges", "invoicing.noteToUsers",
                "invoicing.timesheetSubmission", "updatedBy", "updatedFrom",
            ),
            fields.keys - "updatedAt",
        )
        assertEquals("recurring_timeframe", fields["invoicing.paymentRunMode"])
        assertEquals("recurring_date", fields["invoicing.paymentDateMode"])
        assertEquals(1, (fields["invoicing.timesheetSubmission"] as List<*>).size)
        assertEquals("thursday", ((fields["invoicing.timesheetSubmission"] as List<*>).single() as Map<*, *>)["timesheetDeadlineWeekday"])
        // The rulebook's `saved` is what is checked and written.
        val checked = asked.getValue("validateInvoicingSettings").single()[0].jsonObject
        assertEquals(JsonPrimitive("recurring_date"), checked["paymentDateMode"])
        assertEquals(1, (checked["timesheetSubmission"] as JsonArray).size)
        val asks = asked.getValue("paymentRunSettingsAfterModeChange")
        assertEquals(JsonPrimitive("recurring_timeframe"), asks.last()[1])
    }

    @Test fun switchingToDateRangesGivesTheRulebooksTwoRangesAndTwoEmptyDates() = runTest {
        val recurring = payRuns.copy(runMode = "recurring_timeframe", payDateMode = "recurring_date", ranges = emptyList(), paymentDates = emptyList())
        val switched = editor().withRunMode(recurring, "date_ranges")!!
        assertEquals("date_ranges" to "specific_dates", switched.runMode to switched.payDateMode)
        assertEquals(listOf("1" to "15", "16" to "31"), switched.ranges)
        assertEquals(listOf("", ""), switched.paymentDates)
    }

    @Test fun atAGlanceIsTheRulebooksCurrentRunForTheUnsavedChoices() = runTest {
        // Review of #372 (M3): iOS `currentRunLine` over the draft, not the saved settings.
        assertEquals(Answered("Thu 1 Jan – Thu 15 Jan · paid Tue 20 Jan"), editor().payRunCurrent(payRuns, "Europe/London"))
        val (settings, now, zone) = asked.getValue("activePaymentRunSummary").single()
        assertEquals(JsonPrimitive("date_ranges"), settings.jsonObject["paymentRunMode"])
        assertEquals(JsonPrimitive("Hello"), settings.jsonObject["noteToUsers"])
        assertEquals(JsonPrimitive("1970-01-01T00:00:00Z"), now)
        assertEquals(JsonPrimitive("Europe/London"), zone)
        val recurring = payRuns.copy(runMode = "recurring_timeframe", payDateMode = "recurring_date")
        assertEquals(Answered("Mon 29 Dec – Sun 4 Jan · paid Fri 9 Jan"), editor().payRunCurrent(recurring, "Europe/London"))
        // No date ranges typed: the rule reads its default two, so there is still a current run.
        assertEquals(Answered("Thu 1 Jan – Thu 15 Jan · paid Tue 20 Jan"), editor().payRunCurrent(payRuns.copy(ranges = emptyList()), "Europe/London"))
        assertNull(editor(engine(silent = setOf("activePaymentRunSummary"))).payRunCurrent(payRuns, "Europe/London"))
    }

    /** P586: a line for each run of the unsaved choices, not the saved ones. */
    @Test fun atAGlanceListsTheRunsOfTheDraft() = runTest {
        val lines = mapOf<String, (JsonArray) -> JsonElement>(
            "paymentRunGlanceLines" to { a -> JsonArray(a[0].jsonObject.getValue("paymentRunDateRanges").jsonArray.map { JsonPrimitive("to ${it.jsonObject.getValue("endDay")}") }) },
        )
        val draft = payRuns.copy(ranges = listOf("1" to "20", "21" to "31"))
        assertEquals(listOf("to 20", "to 31"), editor(CannedEngine(builders + lines)).payRunGlanceLines(draft))
        assertNull("no answer", editor(CannedEngine(builders)).payRunGlanceLines(draft))
        assertNull("not a line", editor(CannedEngine(builders + ("paymentRunGlanceLines" to { _ -> JsonArray(listOf(JsonPrimitive(1))) }))).payRunGlanceLines(draft))
    }

    /** P773: a weekly draft's own days in words; more than one row is not a weekly run's answer. */
    @Test fun aWeeklyDraftSaysItsWeek() = runTest {
        fun rows(vararg texts: String) = mapOf<String, (JsonArray) -> JsonElement>("paymentRunScheduleRows" to { a ->
            JsonArray(texts.map { JsonObject(mapOf("label" to JsonPrimitive("Schedule"), "text" to JsonPrimitive("$it ${a[0].jsonObject.getValue("recurringRunStartDay").jsonPrimitive.content}"))) })
        })
        val draft = payRuns.copy(runMode = "recurring_timeframe", recurringStart = "tuesday")
        assertEquals("from tuesday", editor(CannedEngine(builders + rows("from"))).payRunWeek(draft))
        assertNull(editor(CannedEngine(builders)).payRunWeek(draft))
        assertNull(editor(CannedEngine(builders + rows("from", "to"))).payRunWeek(draft))
    }

    /** P788: the month strip of the unsaved date ranges; a weekly run's "nothing" is not the same as no answer. */
    @Test fun theStripIsAskedOfTheDraft() = runTest {
        // Its words are the end days as they were handed over: a number bare, a text in quotes.
        fun strip(state: String) = mapOf<String, (JsonArray) -> JsonElement>("paymentRunMonthCoverage" to { a ->
            val given = a[0].jsonObject
            val ends = given.getValue("paymentRunDateRanges").jsonArray.map { it.jsonObject.getValue("endDay").jsonPrimitive }
                .joinToString { if (it.isString) "'${it.content}'" else it.content }
            if (given["paymentRunMode"] == JsonPrimitive("recurring_timeframe")) JsonNull
            else json("""{"days":[{"day":1,"state":"$state"}],"text":"$ends","complete":false}""")
        })
        val draft = payRuns.copy(ranges = listOf("1" to "20", "21" to "31"))
        assertEquals(
            Answered(PaymentRunCoverage(listOf(PaymentRunDay(1, "both")), "20, 31", complete = false)),
            editor(CannedEngine(builders + strip("both"))).payRunCoverage(draft),
        )
        assertEquals(Answered<PaymentRunCoverage>(null), editor(CannedEngine(builders + strip("both"))).payRunCoverage(draft.copy(runMode = "recurring_timeframe")))
        assertNull("no answer", editor(CannedEngine(builders)).payRunCoverage(draft))
        assertNull("a state this app does not know is no answer", editor(CannedEngine(builders + strip("three"))).payRunCoverage(draft))
    }

    /** The words and numbers of the page's cards, as the packed rulebook has them (checked on the emulator in OrganisationSettingsRulesTest). */
    private val pageWords = mapOf<String, (JsonArray) -> JsonElement>(
        "LINE_MANAGER_REMINDER_DAYS_OPTIONS" to { _ -> json("""{"days":[1,2,3]}""")["days"]!! },
        "LINE_MANAGER_REMINDER_LABEL" to { _ -> JsonPrimitive("LABEL") },
        "LINE_MANAGER_REMINDER_DAYS_LABEL" to { _ -> JsonPrimitive("DAYS") },
        "LINE_MANAGER_REMINDER_HELP" to { _ -> JsonPrimitive("HELP") },
        "LINE_MANAGER_REMINDER_ADMIN_NOTE" to { _ -> JsonPrimitive("NOTE") },
        "PAYE_PAYDAY_CONTROL_LABEL" to { _ -> JsonPrimitive("SET") },
        "PAYE_PAYDAY_MIN" to { _ -> JsonPrimitive(3) },
        "PAYE_PAYDAY_MAX" to { _ -> JsonPrimitive(5) },
        "payePaydayShortMonthNote" to { a -> if (a[0] == JsonPrimitive(5)) JsonPrimitive("SHORT") else JsonNull },
    )

    @Test fun thePagesChoicesAndWordsAreTheRulebooks() = runTest {
        val choices = editor(CannedEngine(builders + pageWords)).payRunChoices()!!
        assertEquals(OrgChoice("friday", "Friday"), choices.weekdays[4])
        assertEquals(listOf(1, 2, 3), choices.reminderDays)
        assertEquals("every day of a month, in its words", (1..31).map { OrgChoice("$it", "${it}th") }, choices.monthDays)
        assertEquals(LineManagerReminderWords("LABEL", "DAYS", "HELP", "NOTE"), choices.reminder)
        assertEquals("the rulebook's own first and last day", "SET" to listOf(3, 4, 5), choices.payeLabel to choices.payeDays)
        assertEquals("only the days with a note", mapOf(5 to "SHORT"), choices.payeShortMonthNotes)
        for (missing in pageWords.keys + "monthDayOrdinal" + "capitalizeTimesheetWeekday") {
            assertNull("$missing has no answer", editor(CannedEngine(builders + pageWords - missing)).payRunChoices())
        }
    }

    /** iOS `inlineValidationError`: the page's check of the unsaved choices is the one Save makes, asked before Save. */
    @Test fun theUnsavedChoicesAreCheckedByTheRuleSaveUses() = runTest {
        assertEquals(Answered<String>(null), editor().payRunCheck(payRuns))
        val short = payRuns.copy(ranges = listOf("1" to "15", "16" to "30"))
        assertEquals(Answered("Payment run 2 must end on day 31 so all days of the month are covered."), editor().payRunCheck(short))
        val given = asked.getValue("validateInvoicingSettings").last()[0].jsonObject
        assertEquals("days as numbers", JsonPrimitive(30), (given["paymentRunDateRanges"] as JsonArray)[1].jsonObject["endDay"])
        assertEquals("date_ranges" to "specific_dates", given["paymentRunMode"]!!.jsonPrimitive.content to given["paymentDateMode"]!!.jsonPrimitive.content)
        assertNull(editor(engine(silent = setOf("validateInvoicingSettings"))).payRunCheck(payRuns))
        assertTrue("nothing is written", sink.committedUpdates.isEmpty())
    }

    /** 1.201.0: a weekly payment run shorter than a week is refused in the rulebook's words, under the choices and at Save. */
    @Test fun aWeeklyRunShorterThanAWeekIsRefusedInTheRulebooksWords() = runTest {
        sink.docs["organizations/o1"] = JsonObject(mapOf("invoicing" to invoicing))
        val whole = editor().withRunMode(payRuns, "recurring_timeframe")!!
        val short = whole.copy(recurringStart = "monday", recurringEnd = "friday")
        assertEquals(Answered<String>(null), editor().payRunCheck(whole))
        assertEquals(Answered(WHOLE_WEEK), editor().payRunCheck(short))
        val given = asked.getValue("validateInvoicingSettings").last()[0].jsonObject
        assertEquals("monday" to "friday", given["recurringRunStartDay"]!!.jsonPrimitive.content to given["recurringRunEndDay"]!!.jsonPrimitive.content)
        assertEquals(SettingsSave.Invalid(WHOLE_WEEK), editor().savePayRuns(session(), short, null, reminderChanged = false, payeChanged = false))
        assertTrue("nothing is written", sink.committedUpdates.isEmpty())
        assertEquals(SettingsSave.Saved, editor().savePayRuns(session(), whole, null, reminderChanged = false, payeChanged = false))
    }

    @Test fun anUnswitchedSaveStillWritesTheRulebooksSavedSettings() = runTest {
        // Review of #372 (L1): web's Save always writes the reminders rebuilt for the mode, a switch or not; before,
        // an unswitched Save skipped the rulebook and wrote the page's reminders as they were.
        sink.docs["organizations/o1"] = JsonObject(mapOf("invoicing" to invoicing))
        assertEquals(SettingsSave.Saved, editor().savePayRuns(session(), payRuns, null, reminderChanged = false, payeChanged = false))
        val ask = asked.getValue("paymentRunSettingsAfterModeChange").single()
        assertEquals(JsonPrimitive("date_ranges"), ask[1])
        val fields = sink.committedUpdates.single().second
        assertEquals("date_ranges", fields["invoicing.paymentRunMode"])
        assertEquals("specific_dates", fields["invoicing.paymentDateMode"])
        // `saved`'s reminders (one per date range), and the two ranges as typed.
        assertEquals(2, (fields["invoicing.timesheetSubmission"] as List<*>).size)
        assertEquals(2, (fields["invoicing.paymentRunDateRanges"] as List<*>).size)
    }

    @Test fun noSwitchAnswerChangesAndWritesNothing() = runTest {
        sink.docs["organizations/o1"] = JsonObject(mapOf("invoicing" to invoicing))
        val e = engine(silent = setOf("paymentRunSettingsAfterModeChange"))
        assertNull(editor(e).withRunMode(payRuns, "recurring_timeframe"))
        val switched = payRuns.copy(runMode = "recurring_timeframe", payDateMode = "recurring_date")
        assertEquals(SettingsSave.RulesUnavailable, editor(e).savePayRuns(session(), switched, null, reminderChanged = false, payeChanged = false))
        assertTrue(sink.committedUpdates.isEmpty())
    }

    @Test fun aMissingOrganisationIsTheRulebooksMessage() = runTest {
        sink.docs.clear()
        assertEquals(
            SettingsSave.Failed("This was deleted on another device.", "not-found"),
            editor().savePayRuns(session(), payRuns, null, reminderChanged = false, payeChanged = false),
        )
        assertEquals(
            SettingsSave.Failed("This was deleted on another device.", "not-found"),
            editor().cancelScheduledHours(session(), base),
        )
        assertTrue(sink.committedUpdates.isEmpty())
    }

    @Test fun theReminderAndPayeDayGoInTheSameUpdateWhenChanged() = runTest {
        sink.docs["organizations/o1"] = JsonObject(mapOf("invoicing" to invoicing))
        val draft = payRuns.copy(reminderDays = 3, payePayday = "25")
        assertEquals(SettingsSave.Saved, editor().savePayRuns(session(), draft, null, reminderChanged = true, payeChanged = true))
        val fields = sink.committedUpdates.single().second
        assertEquals(3L, fields["invoicing.lineManagerReminderDaysBeforePayday"])
        assertEquals(25L, fields["invoicing.payePayday"])
        assertTrue("invoicing.payePaydayHistory" in fields)
    }

    @Test fun refusedPaymentRunsAreTheRulebooksSentences() = runTest {
        sink.docs["organizations/o1"] = JsonObject(mapOf("invoicing" to invoicing))
        assertEquals(
            SettingsSave.Invalid("Payment run 2 must end on day 31 so all days of the month are covered."),
            editor().savePayRuns(session(), payRuns.copy(ranges = listOf("1" to "15", "16" to "30")), null, reminderChanged = false, payeChanged = false),
        )
        assertEquals(
            SettingsSave.Invalid("Choose a PAYE payday between the 1st and the 31st."),
            editor().savePayRuns(session(), payRuns.copy(payePayday = "x"), null, reminderChanged = false, payeChanged = true),
        )
        assertTrue(sink.committedUpdates.isEmpty())
    }

    @Test fun aChangedPaymentDateMovesItsTimesheetRow() = runTest {
        val rows = JsonArray(listOf(json("""{"timesheetDeadlineDay":19}"""), json("""{"timesheetDeadlineDay":4}""")))
        val moved = editor().withPaymentDate(payRuns.copy(timesheetSubmission = rows), 0, "22")
        assertEquals(listOf("22", "5"), moved.paymentDates)
        assertEquals(json("""{"timesheetDeadlineDay":21}"""), moved.timesheetSubmission[0])
        assertEquals(rows[1], moved.timesheetSubmission[1])
        // Not a whole number: only the text changes; Save is refused by the rulebook.
        val typed = editor().withPaymentDate(payRuns.copy(timesheetSubmission = rows), 1, "x")
        assertEquals(rows, typed.timesheetSubmission)
    }

    // MARK: warnings (A74)

    private val warnings = WarningsDraft(mode = "endOfWorkingWeek", days = 400, detectClashes = false, includeWeekends = true, excluded = listOf("u2"))

    @Test fun warningsAreTheBuildersKeysAsWarningDetectionPaths() = runTest {
        assertEquals(SettingsSave.Saved, editor().saveWarnings(session(), warnings, null))
        val (path, fields) = sink.committedUpdates.single()
        assertEquals("organizations/o1", path)
        assertEquals("endOfWorkingWeek", fields["warningDetection.clashLookaheadMode"])
        assertEquals(365L, (fields["warningDetection.clashLookaheadDays"] as Number).toLong())
        assertEquals(false, fields["warningDetection.detectClashes"])
        assertEquals(listOf("u2"), fields["warningDetection.excludedUserIdsFromUnbookedWarnings"])
        assertFalse("no coverage map is written when none is saved or changed (iOS)", "warningDetection.weekendCoverage" in fields)
        assertFalse("never the nested map", fields.keys.any { it.startsWith("settings.") })
        assertEquals("android", fields["updatedFrom"])
        assertTrue("never a merge", sink.sets.isEmpty())
    }

    @Test fun aChangedCoverageGoesInThroughTheRulebooksReader() = runTest {
        val typed = warnings.copy(coverage = WeekendCoverDraft(CoverDraft(true, "8:00", "13:00"), CoverDraft(false, "nine", "17:00")))
        editor().saveWarnings(session(), typed, null)
        val input = asked.getValue("parseWeekendCoverage").single()
        assertEquals(typed.coverage!!.json(), input[0])
        val fields = sink.committedUpdates.single().second
        @Suppress("UNCHECKED_CAST")
        val coverage = fields["warningDetection.weekendCoverage"] as Map<String, Map<String, Any?>>
        assertEquals("08:00", coverage.getValue("saturday")["start"])
        assertNull(coverage.getValue("sunday")["start"])
    }

    @Test fun aManagerOrNoAnswerSavesNoWarnings() = runTest {
        assertEquals(SettingsSave.NotAllowed, editor().saveWarnings(session(admin = false), warnings, null))
        assertEquals(SettingsSave.RulesUnavailable, editor(engine(silent = setOf("warningDetectionToFirestore"))).saveWarnings(session(), warnings, null))
        assertTrue(sink.committedUpdates.isEmpty())
    }

    @Test fun theExclusionListIsTheCurrentActivePeopleWithEveryIdTheyGoBy() = runTest {
        val users = listOf(
            json("""{"id":"u3","displayName":"Cal","email":"cal@example.test"}"""),
            json("""{"id":"u2","displayName":"","email":"bea@example.test"}"""),
            json("""{"id":"u4","displayName":"Gone","deleted":true}"""),
            json("""{"id":"u5","displayName":"Pending","pending":true}"""),
        )
        val people = editor().excludablePeople(users)!!
        assertEquals(listOf("u2", "u3"), people.filter { it.current }.map { it.id })
        assertEquals("the others only name an id already stored", listOf("u4" to "Gone", "u5" to "Pending"), people.filterNot { it.current }.map { it.id to it.name })
        assertEquals("bea@example.test", people[0].name)
        assertEquals(setOf("u2", "inv-u2"), people[0].ids)
        assertNull(editor(engine(silent = setOf("rosterSegment"))).excludablePeople(users))
    }

    /** Somebody who works here and whose account the server does not show this person: known by nobody's name, never offered. */
    @Test fun aColleagueWhoseAccountIsNotShownIsUnknownAndNotGone() = runTest {
        val users = listOf(json("""{"id":"u3","displayName":"Cal","email":"cal@example.test"}"""))
        val people = editor().excludablePeople(users, setOf("Away1"))!!
        assertEquals(listOf(ExcludablePerson("Away1", "Unknown person", "", setOf("away1"), current = false, hidden = true)), people.filterNot { it.current })
        assertNull("no words from the rulebook", editor(engine(silent = setOf("UNKNOWN_PERSON_LABEL"))).excludablePeople(users, setOf("Away1")))
    }

    private companion object {
        /** `RECURRING_RUN_WHOLE_WEEK_MESSAGE` (1.201.0; `OrganisationSettingsWriteWrappersTest` has it from the script itself). */
        const val WHOLE_WEEK = "The payment run must cover all seven days, for example Monday to Sunday."
        val REMINDER_RANGE = Json.parseToJsonElement("""{"timesheetDeadlineDay":0,"timesheetDeadlineWeekday":"","timesheetDeadlineHour":17,"timesheetDeadlineMinute":0,"notifyDay":0,"notifyWeekday":"","notifyHour":8,"notifyMinute":0,"notifyCustomised":false}""").jsonObject
        val REMINDER_RECURRING = Json.parseToJsonElement("""{"timesheetDeadlineDay":0,"timesheetDeadlineWeekday":"thursday","timesheetDeadlineHour":17,"timesheetDeadlineMinute":0,"notifyDay":0,"notifyWeekday":"tuesday","notifyHour":8,"notifyMinute":0,"notifyCustomised":false}""").jsonObject
    }

    // MARK: timesheet reminders

    private val emptyDeadline get() = json("""{"timesheetDeadlineDay":0,"timesheetDeadlineWeekday":"","timesheetDeadlineHour":17,"timesheetDeadlineMinute":0,"notifyDay":0,"notifyWeekday":"","notifyHour":8,"notifyMinute":0,"notifyCustomised":false}""")
    private val dated = PayRunsDraft(paymentDates = listOf("20", ""), timesheetSubmission = JsonArray(listOf(json("""{"timesheetDeadlineDay":19,"notifyDay":17}"""))))

    @Test fun eachRunHasItsDeadlineAndReminder() = runTest {
        val rows = editor().deadlineRows(dated)!!
        assertEquals(SheetDeadlineRow("20th", 19, "", 17 * 60, "17:00", 17, "", 8 * 60, "08:00", customised = false, preview = "by 19 for 20"), rows[0])
        assertEquals("no payment date: nothing to choose", null, rows[1].paidOn)
        val weekly = editor().deadlineRows(dated.copy(runMode = "recurring_timeframe", recurringPayDay = "friday"))!!
        assertEquals(listOf<String?>("Friday"), weekly.map { it.paidOn })
        assertNull(editor(engine(silent = setOf("parseTimesheetSubmissionList"))).deadlineRows(dated))
    }

    /** One part changes, the rest of the row stays, and the row is the admin's own. */
    @Test fun aChosenDeadlineIsTheAdminsOwn() = runTest {
        val moved = editor().withDeadline(dated, 0, SheetDeadlineEdit(deadlineMinutes = 12 * 60 + 30))!!
        val row = moved.timesheetSubmission[0].jsonObject
        assertEquals(listOf(19, 12, 30, 17, 8), listOf("timesheetDeadlineDay", "timesheetDeadlineHour", "timesheetDeadlineMinute", "notifyDay", "notifyHour").map { row.getValue(it).jsonPrimitive.content.toInt() })
        assertEquals(JsonPrimitive(true), row["notifyCustomised"])
        assertEquals("only the rows change", dated, moved.copy(timesheetSubmission = dated.timesheetSubmission))
        val notified = editor().withDeadline(dated, 1, SheetDeadlineEdit(notifyDay = 3))!!.timesheetSubmission
        assertEquals(JsonPrimitive(3), notified[1].jsonObject["notifyDay"])
        assertEquals(JsonPrimitive(false), notified[0].jsonObject["notifyCustomised"])
        assertNull(editor().withDeadline(dated, 5, SheetDeadlineEdit(notifyDay = 3)))
    }

    @Test fun resetWorksTheRowOutFromThePaymentDay() = runTest {
        val own = editor().withDeadline(dated, 0, SheetDeadlineEdit(deadlineDay = 2))!!
        assertEquals(JsonPrimitive(19), editor().withDeadlineReset(own, 0)!!.timesheetSubmission[0].jsonObject["timesheetDeadlineDay"])
        val weekly = editor().withDeadlineReset(own.copy(runMode = "recurring_timeframe"), 0)!!
        assertEquals(listOf<JsonElement?>(JsonPrimitive("thursday")), weekly.timesheetSubmission.map { it.jsonObject["timesheetDeadlineWeekday"] })
        assertNull(editor(engine(silent = setOf("defaultTimesheetSubmissionFromPaymentDay"))).withDeadlineReset(own, 0))
    }

    // MARK: only what was changed here is saved (1.190.0, point 44)

    /** What somebody else saved while the page was open, beside the one thing changed on it. */
    private fun storedNow(fields: String) {
        sink.docs["organizations/o1"] = JsonObject(sink.docs.getValue("organizations/o1") + json(fields))
    }

    private fun saved(): Map<String, Any?> = sink.committedUpdates.last().second

    @Test fun companyDetailsKeepWhatSomebodyElseSavedMeanwhile() = runTest {
        val opened = company.copy(name = "Acme", postcode = "LS1 1AA", regionId = "GB-ENG-WLS")
        storedNow("""{"name":"Acme Ltd","documentAbbreviation":"AL","countryCode":"IE","bankHolidayRegionId":"IE","hasOfficeAddress":false}""")
        assertEquals(SettingsSave.Saved, editor().saveCompany(session(), saved, opened.copy(line1 = "2 High St"), opened))
        val given = asked.getValue("companyDetailsWriteFields").single()[0].jsonObject
        assertEquals(listOf("Acme Ltd", "AL", "IE", "IE"), listOf("name", "documentAbbreviation", "countryCode", "bankHolidayRegionId").map { given.getValue(it).jsonPrimitive.content })
        assertEquals("an address edited here is there, though somebody took it off", "true" to "2 High St", given.getValue("hasOfficeAddress").jsonPrimitive.content to given.getValue("officeAddressLine1").jsonPrimitive.content)
        // The country and its region are one answer.
        asked.clear()
        assertEquals(SettingsSave.Saved, editor().saveCompany(session(), saved, opened.copy(regionId = "GB-SCT"), opened))
        val place = asked.getValue("companyDetailsWriteFields").single()[0].jsonObject
        assertEquals("GB", place.getValue("countryCode").jsonPrimitive.content)
        assertEquals("the address nobody touched here stays off", "false", place.getValue("hasOfficeAddress").jsonPrimitive.content)
    }

    @Test fun ownPlacesAddedByTwoPeopleAreBothKept() = runTest {
        storedNow("""{"settings":{"myScheduleOptions":{"showOffice":false,"showWorkingFromHome":true,"showSiteSurvey":true,"customItems":["Yard","Theirs"],"customItemEnabled":{"Yard":true,"Theirs":true}}}}""")
        val opened = ScheduleOptionsDraft(customItems = listOf("Yard"), customItemEnabled = mapOf("Yard" to true))
        // The stored options read as they are, then what is saved.
        val e = CannedEngine((cannedOfflineRules + builders + ("scheduleOptionsWriteFields" to { a: JsonArray -> asked.getOrPut("options") { mutableListOf() } += a; a[0] })))
        assertEquals(SettingsSave.Saved, editor(e).saveScheduleOptions(session(), opened.copy(customItems = listOf("Yard", "Mine"), customItemEnabled = mapOf("Yard" to true, "Mine" to true)), opened))
        val options = saved().getValue("settings.myScheduleOptions") as Map<*, *>
        assertEquals(listOf("Yard", "Theirs", "Mine"), options["customItems"])
        assertEquals("the switch somebody else turned off stays off", false, options["showOffice"])
        assertEquals(setOf("Yard", "Theirs", "Mine"), (options["customItemEnabled"] as Map<*, *>).keys)
    }

    @Test fun theCutOffTimeSomebodyElseChoseStays() = runTest {
        val clock = json("""{"materialOrderCutOff":true,"materialCutOffHour":14,"materialCutOffMinute":30,"materialCutOffOnSaturday":false,"materialCutOffOnSunday":false}""")
        storedNow("""{"settings":{"materialCutOff":{"materialOrderCutOff":true,"materialCutOffHour":11,"materialCutOffMinute":0,"materialCutOffOnSaturday":false,"materialCutOffOnSunday":true}}}""")
        assertEquals(SettingsSave.Saved, editor().saveCutOff(session(), clock, CutOffDraft(saturday = true), CutOffDraft()))
        val map = saved().getValue("settings.materialCutOff") as Map<*, *>
        assertEquals(listOf(11L, true, true), listOf(map["materialCutOffHour"], map["materialCutOffOnSaturday"], map["materialCutOffOnSunday"]))
    }

    @Test fun leaveDefaultsKeepTheOtherBoxesAndTheRegion() = runTest {
        storedNow("""{"annualLeaveDefaults":{"daysPerYear":30,"startMonth":1,"endMonth":12,"carriesOver":true,"maxCarryOverDays":5}}""")
        assertEquals(SettingsSave.Saved, editor().saveLeaveDefaults(session(), leave.copy(maxCarry = "3"), leave))
        val map = saved().getValue("annualLeaveDefaults") as Map<*, *>
        assertEquals(listOf(30L, 1L, 12L, 3.0), listOf(map["daysPerYear"], map["startMonth"], map["endMonth"], map["maxCarryOverDays"]))
        assertEquals("the region was not changed here", "", asked.getValue("annualLeaveDefaultsWriteFields").last()[1].jsonPrimitive.content)
    }

    @Test fun paymentRunsKeepTheNoteAndTheRunNobodyChangedHere() = runTest {
        storedNow("""{"invoicing":{"paymentRunMode":"date_ranges","paymentDateMode":"specific_dates","paymentRunDateRanges":[{"startDay":1,"endDay":10},{"startDay":11,"endDay":31}],"paymentDates":["20","5"],"noteToUsers":"Theirs"}}""")
        assertEquals(SettingsSave.Saved, editor().savePayRuns(session(), payRuns.copy(paymentDates = listOf("22", "5")), payRuns, reminderChanged = false, payeChanged = false))
        val given = asked.getValue("invoicingToFirestore").last()[0].jsonObject
        assertEquals("Theirs", given.getValue("noteToUsers").jsonPrimitive.content)
        assertEquals(listOf("22", "5"), (given["paymentDates"] as JsonArray).map { it.jsonPrimitive.content })
        assertEquals("10", (given["paymentRunDateRanges"] as JsonArray)[0].jsonObject.getValue("endDay").jsonPrimitive.content)
    }

    @Test fun peopleLeftOutByTwoAdminsAreBothLeftOut() = runTest {
        storedNow("""{"warningDetection":{"clashLookaheadMode":"numberOfDays","clashLookaheadDays":21,"excludedUserIdsFromUnbookedWarnings":["u2","theirs"]}}""")
        val opened = WarningsDraft(excluded = listOf("u2"))
        assertEquals(SettingsSave.Saved, editor().saveWarnings(session(), opened.copy(excluded = listOf("u2", "mine")), opened))
        assertEquals(listOf("u2", "theirs", "mine"), saved()["warningDetection.excludedUserIdsFromUnbookedWarnings"])
        assertEquals(21L, (saved().getValue("warningDetection.clashLookaheadDays") as Number).toLong())
        // No answer: nothing is saved.
        val before = sink.committedUpdates.size
        assertEquals(SettingsSave.RulesUnavailable, editor(engine(silent = setOf("settingsWithMyChanges"))).saveWarnings(session(), warnings, opened))
        assertEquals(before, sink.committedUpdates.size)
    }
}

/** What the contract's `settingsWithMyChanges` cases answer: the draft where the page changed it, else what is stored. */
private fun laidOver(opened: JsonElement?, stored: JsonElement?, draft: JsonElement?, sets: Set<String>, key: String): JsonElement? {
    if ((opened ?: JsonNull) == (draft ?: JsonNull)) return stored
    if (opened is JsonObject && stored is JsonObject && draft is JsonObject) {
        return JsonObject((stored.keys + draft.keys).mapNotNull { k -> laidOver(opened[k], stored[k], draft[k], sets, k)?.let { k to it } }.toMap())
    }
    if (opened is JsonArray && stored is JsonArray && draft is JsonArray) {
        if (key in sets) {
            val kept = stored.filter { it in draft || it !in opened }
            return JsonArray(kept + draft.filter { it !in opened && it !in kept })
        }
        if (opened.size == draft.size && stored.size == draft.size) return JsonArray(draft.indices.map { laidOver(opened[it], stored[it], draft[it], sets, "")!! })
    }
    return draft
}
