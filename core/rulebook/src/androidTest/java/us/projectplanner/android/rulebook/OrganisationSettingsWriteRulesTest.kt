package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The Organisation settings saves' rules (OrganisationSettingsWriteRules.kt, wave 6 slice 1) answer from the real packed
 * rulebook as iOS's wrappers get them (Rulebook+OrganisationSettings.swift, Rulebook+PayrollPolicyState.swift,
 * Rulebook+SignOffReminder.swift, Rulebook+PayeOvertime.swift).
 */
@RunWith(AndroidJUnit4::class)
class OrganisationSettingsWriteRulesTest {
    private val engine get() = TestEngine.engine
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private val company = json(
        """{"name":" Acme ","hasOfficeAddress":true,"countryCode":"GB","documentAbbreviation":"acme","bankHolidayRegionId":"GB-ENG-WLS",
        "officeAddressLine1":"1 High St","officeAddressLine2":"","officeCity":"Leeds","officeCounty":"","officePostcode":" ls1 1aa ",
        "previous":{"countryCode":"GB","bankHolidayRegionId":"GB-ENG-WLS"}}""",
    )

    @Test fun companyDetailsLeaveTheMapCentreAndLogoAndDoNotTidyThePostcode() = runTest {
        val write = engine.companyDetailsWriteFields(company)!!
        val set = write["set"]!!.jsonObject
        assertEquals(JsonPrimitive("Acme"), set["name"])
        assertEquals(JsonPrimitive("ACM"), set["documentAbbreviation"])
        // Spaces trimmed by the rulebook's text rule only: no capitals, no re-spacing (P23 item 25).
        assertEquals(JsonPrimitive("ls1 1aa"), set["officePostcode"])
        assertEquals(JsonPrimitive("GB-ENG-WLS"), set["settings.bankHolidayRegionId"])
        assertFalse("defaultLatitude" in set || "defaultLongitude" in set || "companyLogoURL" in set)
        assertEquals(json("""{"r":["officeAddress","officeAddressLine2","officeCounty"]}""")["r"], write["remove"])
    }

    @Test fun companyDetailsRefusalIsTheRulebooksSentence() = runTest {
        assertNull(engine.companyDetailsValidationError(company)!!.value)
        assertEquals(
            "Name, country, address line 1 and town are required.",
            engine.companyDetailsValidationError(JsonObject(company + ("name" to JsonPrimitive(" "))))!!.value,
        )
        assertEquals(listOf("GB", "IE"), engine.launchCountryOptions("GB")!!.map { (it["code"] as JsonPrimitive).content })
    }

    @Test fun currencyWritesThreeFieldsAndNothingForAnUnknownCode() = runTest {
        assertEquals(
            json("""{"currencyCode":"EUR","currency":"EUR","settings.currencyCode":"EUR"}"""),
            engine.organizationCurrencyWriteFields("EUR")!!.value,
        )
        assertNull(engine.organizationCurrencyWriteFields("XXX")!!.value)
        assertTrue(engine.currencyOptions()!!.any { it["code"] == JsonPrimitive("GBP") })
    }

    @Test fun storedOffStepTimesAreKeptButNewOnesRefused() = runTest {
        val policy = engine.payrollTimePolicyTimeline(JsonObject(emptyMap()), "2026-12-11", "Europe/London")!!["current"]!!.jsonObject
        val offStep = JsonObject(policy + ("standardDayStart" to JsonPrimitive("07:15")))
        assertEquals("Working hours use 30-minute steps (e.g. 07:30).", engine.validatePayrollTimePolicy(offStep, policy)!!.value)
        // Q42: a time stored off the step is shown and saved as stored.
        assertNull(engine.validatePayrollTimePolicy(offStep, offStep)!!.value)
    }

    @Test fun aSecondSaveOnAStaleBaseIsRefused() = runTest {
        val base = json("""{"payrollTimePolicyRevision":1}""")
        assertNull(engine.payrollTimePolicySaveConflict(base, base, "Europe/London")!!.value)
        assertEquals(
            "Someone else changed the working hours while you were editing. Your change was not saved — check the latest working hours and try again.",
            engine.payrollTimePolicySaveConflict(base, json("""{"payrollTimePolicyRevision":2}"""), "Europe/London")!!.value,
        )
    }

    @Test fun applyFromTodayWritesThePolicyItsHistoryAndANewRevision() = runTest {
        val policy = engine.payrollTimePolicyTimeline(JsonObject(emptyMap()), "2026-12-11", "Europe/London")!!["current"]!!.jsonObject
        val fields = engine.payrollTimePolicyApplyNowWriteFields(JsonObject(emptyMap()), policy, "2026-12-11", "Europe/London")!!
        assertEquals(JsonPrimitive("2026-12-11"), fields["payrollTimePolicyEffectiveFrom"])
        assertEquals(JsonPrimitive(1), fields["payrollTimePolicyRevision"])
        assertNotNull(fields["payrollTimePolicy"])
        assertNotNull(fields["payrollTimePolicyHistory"])
        assertEquals("Choose a date after today, or apply the change from today.", engine.payrollTimePolicyScheduleDateError("2026-12-11", "2026-12-11")!!.value)
        assertNull(engine.payrollTimePolicyScheduleDateError("2027-01-04", "2026-12-11")!!.value)
    }

    @Test fun scheduleOptionsAreTrimmedAndDeDuplicated() = runTest {
        val written = engine.scheduleOptionsWriteFields(json(
            """{"showOffice":true,"showWorkingFromHome":false,"showSiteSurvey":true,"customItems":[" Yard ","Yard",""],"customItemEnabled":{" Yard ":false}}""",
        ))
        assertEquals(
            json("""{"showOffice":true,"showWorkingFromHome":false,"showSiteSurvey":true,"customItems":["Yard"],"customItemEnabled":{"Yard":false}}"""),
            written,
        )
    }

    @Test fun theCutOffTimeGoesBackAsStored() = runTest {
        val parsed = engine.parseMaterialCutOff(json("""{"materialOrderCutOff":true,"materialCutOffHour":14,"materialCutOffMinute":30}"""))!!
        assertEquals(
            json("""{"materialOrderCutOff":true,"materialCutOffHour":14,"materialCutOffMinute":30,"materialCutOffOnSaturday":false,"materialCutOffOnSunday":false}"""),
            engine.materialCutOffToFirestore(parsed),
        )
    }

    @Test fun theReminderAndPayeDayAreFieldPathsUnderInvoicing() = runTest {
        assertEquals(listOf(1, 2, 3), engine.lineManagerReminderDaysOptions())
        assertEquals(json("""{"invoicing.lineManagerReminderDaysBeforePayday":3}"""), engine.lineManagerReminderWriteFields(json("""{"lineManagerReminderDaysBeforePayday":2}"""), 3))
        assertEquals(JsonObject(emptyMap()), engine.lineManagerReminderWriteFields(json("""{"lineManagerReminderDaysBeforePayday":3}"""), 3))
        assertEquals("Choose 1, 2 or 3 days before payday for the line manager sign-off reminder.", engine.lineManagerReminderDaysValidationError(5)!!.value)
        val source = json("""{"invoicing":{"payePayday":25}}""")
        assertNull(engine.payePaydayWriteFields(source, 25, "2026-12-11")!!.value)
        val moved = engine.payePaydayWriteFields(source, 28, "2026-12-11")!!.value!!
        assertEquals(JsonPrimitive(28), moved["invoicing.payePayday"])
        assertNotNull(moved["invoicing.payePaydayHistory"])
        assertEquals("Choose a PAYE payday between the 1st and the 31st.", engine.payePaydayValidationError(JsonPrimitive(32))!!.value)
    }

    /** A74: iOS `FirebaseBackend.warningDetectionFirestoreMap` and `OrgWarningDetectionSettings.resolvedWeekendCoverage`. */
    @Test fun warningsAreTheBuildersKeysWithTheDaysClampedAndTheCoverageWhole() = runTest {
        val settings = json(
            """{"detectClashes":false,"clashLookaheadMode":"numberOfDays","clashLookaheadDays":400,"includeWeekendsForUnbookedLabour":true,
            "excludedUserIdsFromUnbookedWarnings":["u2"]}""",
        )
        assertEquals(
            json("""{"detectClashes":false,"clashLookaheadMode":"numberOfDays","clashLookaheadDays":365,"includeWeekendsForUnbookedLabour":true,"excludedUserIdsFromUnbookedWarnings":["u2"]}"""),
            engine.warningDetectionToFirestore(settings),
        )
        val typed = json("""{"saturday":{"enabled":true,"start":"8:00","end":"13:00"},"sunday":{"enabled":true,"start":"17:00","end":"09:00"}}""")
        val coverage = engine.parseWeekendCoverage(typed, includeWeekends = true)!!
        assertEquals(json("""{"saturday":{"enabled":true,"start":"08:00","end":"13:00"},"sunday":{"enabled":true,"start":null,"end":null}}"""), coverage)
        val withCoverage = engine.warningDetectionToFirestore(JsonObject(settings + ("weekendCoverage" to coverage)))!!
        assertEquals(coverage, withCoverage["weekendCoverage"])
        // Nothing saved: each day follows include-weekends.
        assertEquals(json("""{"saturday":{"enabled":false,"start":null,"end":null},"sunday":{"enabled":false,"start":null,"end":null}}"""), engine.parseWeekendCoverage(null, includeWeekends = false))
        val policy = json("""{"standardDayStart":"07:30","standardDayEnd":"16:00"}""")
        assertEquals(json("""{"enabled":true,"start":"08:00","end":"13:00"}"""), engine.resolveWeekendCoverageDay(coverage, true, policy, "saturday"))
        assertEquals(json("""{"enabled":true,"start":"07:30","end":"16:00"}"""), engine.resolveWeekendCoverageDay(coverage, true, policy, "sunday"))
        assertEquals(json("""{"enabled":false,"start":"07:30","end":"16:00"}"""), engine.resolveWeekendCoverageDay(coverage, false, policy, "sunday"))
    }

    @Test fun theCutOffsMinutesAndItsTimes() = runTest {
        assertEquals(14 * 60 + 30, engine.materialCutOffClockMinutes(json("""{"materialCutOffHour":14,"materialCutOffMinute":30}""")))
        assertEquals(
            listOf("00:00", "23:30"),
            engine.formatMaterialCutOffClocks(listOf(json("""{"materialCutOffHour":0,"materialCutOffMinute":0}"""), json("""{"materialCutOffHour":23,"materialCutOffMinute":30}"""))),
        )
        assertEquals(emptyList<String>(), engine.formatMaterialCutOffClocks(emptyList()))
        // P677: every half hour, 00:00 to 23:30.
        assertEquals((0..1410 step 30).toList(), engine.settingsClockOptions())
    }

    /** Every contract case (1.154.0, P111 (a)): the fields to save, or the sentence that refuses them. */
    @Test fun theLeaveDefaultsAreTheContracts() = runTest {
        val cases = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray.map { it.jsonObject }
            .filter { it["function"] == JsonPrimitive("annualLeaveDefaultsWriteFields") }
        assertTrue("cases: ${cases.size}", cases.size >= 6)
        for (c in cases) {
            val (defaults, region) = c.getValue("args").jsonArray
            val expected = c.getValue("expected").jsonObject
            assertEquals(
                c["name"].toString(),
                if (expected["ok"] == JsonPrimitive(true)) LeaveDefaultsWrite.Fields(expected.getValue("set").jsonObject)
                else LeaveDefaultsWrite.Refused((expected["message"] as JsonPrimitive).content),
                engine.annualLeaveDefaultsWriteFields(defaults.jsonObject, (region as JsonPrimitive).content),
            )
        }
    }

    /** Every contract sample of something typed (1.175.0, P678): the days, or the sentence that refuses them. */
    @Test fun theDaysAYearAreTheContracts() = runTest {
        val typed = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray.map { it.jsonObject }
            .filter { it["function"] == JsonPrimitive("annualLeaveDaysPerYearCheck") }
            .filter { (it["input"] as? JsonPrimitive)?.isString == true } // a box always gives text: no number, true or null
        assertTrue("samples: ${typed.size}", typed.size >= 18)
        for (sample in typed) {
            val expected = sample.getValue("expected").jsonObject
            val message = expected.getValue("message") as JsonPrimitive
            assertEquals(
                sample["name"].toString(),
                if (message.isString) LeaveDaysCheck.Refused(message.content) else LeaveDaysCheck.Days((expected.getValue("days") as JsonPrimitive).content.toDouble()),
                engine.annualLeaveDaysPerYearCheck((sample.getValue("input") as JsonPrimitive).content),
            )
        }
        assertEquals(LeaveDaysCheck.Refused(engine.textConstant("LEAVE_DAYS_PER_YEAR_MESSAGE")!!), engine.annualLeaveDaysPerYearCheck(""))
    }

    @Test fun theLeaveYearIsTwelveMonthsWhicheverMonthIsChosen() = runTest {
        for (start in 1..12) assertEquals(start, engine.leaveYearStartMonth(engine.leaveYearEndMonth(start)!!))
        assertEquals(1, engine.leaveYearStartMonth(12))
        assertEquals(4, engine.leaveYearStartMonth(3))
    }

    @Test fun theCapOnDaysCarriedOver() = runTest {
        assertEquals(Answered(5.0), engine.parseMaxCarryOverDays("5"))
        assertEquals(Answered(2.5), engine.parseMaxCarryOverDays(" 2.4 "))
        assertEquals(Answered<Double>(null), engine.parseMaxCarryOverDays(""))
        assertEquals(Answered<Double>(null), engine.parseMaxCarryOverDays("lots"))
        assertEquals(5.0, engine.suggestedMaxCarryOverDays())
    }
}
