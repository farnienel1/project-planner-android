package us.projectplanner.android.data

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.rulebook.MemberDetailsRead
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import java.time.Instant

/**
 * The "Your figures" card's builder (parity A18): what it passes to `myProfileSummary` (iOS `MyProfileSummaryInput.build`)
 * and when it waits, hides or says "Couldn't load the rules". The rulebook's answers are canned here; the real rulebook
 * is checked by `MyProfileRulesTest` (core:rulebook, emulator).
 */
class MyProfileFiguresBuilderTest {
    private val now = Instant.parse("2026-12-09T09:00:41Z").toEpochMilli()
    private val session = Session("u1", "ann@test.example", "org-1", "TEST", "Europe/London", "operative", JsonObject(emptyMap()), JsonObject(emptyMap()))

    private val organization = obj(
        "name" to "Test",
        // Top level, as iOS and web read it; the `settings` map's copy must not be the one passed.
        "annualLeaveDefaults" to obj("daysPerYear" to 25),
        "settings" to obj("annualLeaveDefaults" to obj("daysPerYear" to 99)),
    )

    private fun inputs(
        employment: LeaveEmploymentRead = LeaveEmploymentRead.Off,
        adjustments: AdjustmentsRead = AdjustmentsRead.Rows(listOf(obj("id" to "a1", "userId" to "u1", "days" to 1, "yearKey" to "2026-01-01", "reason" to "x"))),
        holidays: BankHolidayYears = BankHolidayYears(loaded = mapOf(2025 to emptyList(), 2026 to listOf(BankHoliday("2026-12-25", "Christmas Day")))),
        waitOver: Boolean = false,
        windows: List<DownloadStart.From?> = listOf(DownloadStart.From(null), DownloadStart.From(null)),
        downloadUnanswered: Boolean = false,
        mondayAsked: Boolean = true,
        details: MemberDetailsRead? = null,
    ) = MyProfileFiguresInputs(
        storedUser = obj("email" to "ann@test.example"),
        organization = organization,
        users = listOf(obj("id" to "u1", "email" to "ann@test.example"), obj("id" to "m1", "email" to "mark@test.example")),
        operatives = listOf(obj("id" to "op1", "email" to "Ann@Test.example", "name" to "Ann Smith", "isActive" to true, "qualifications" to listOf<Any>())),
        managers = listOf(obj("id" to "m1", "email" to "mark@test.example", "firstName" to "Mark")),
        leave = listOf(obj("id" to "h1", "userId" to "u1", "startDayKey" to "2026-12-01", "endDayKey" to "2026-12-02", "timeSlot" to "FULL DAY", "status" to "approved")),
        tasks = listOf(obj("id" to "t1", "status" to "todo", "dueDateMs" to 1_796_083_200_000L, "dueDayKey" to "2026-12-01", "assignedOperativeIds" to listOf("op1"), "title" to "Fix")),
        bookings = listOf(obj("id" to "b1", "operativeId" to "op1", "dateMs" to Instant.parse("2026-12-08T00:00:00Z").toEpochMilli(), "status" to "confirmed", "timeSlot" to "FULL DAY", "isBreakRemoved" to false, "projectId" to "p1")),
        managerBookings = listOf(obj("id" to "mb1", "userId" to "u1", "dateMs" to Instant.parse("2026-12-10T00:00:00Z").toEpochMilli(), "timeSlot" to "AM", "workStartTime" to "07:30")),
        employment = employment,
        adjustments = adjustments,
        holidays = holidays,
        holidayWaitOver = waitOver,
        bookingWindows = windows,
        downloadUnanswered = downloadUnanswered,
        mondayAsked = mondayAsked,
        details = details,
    )

    private fun builder(engine: RulebookEngine) = MyProfileFiguresBuilder(engine, session) { now }

    /** In a company that is not their own: no figures before its leave settings of them are read, then by those and the type it chose. */
    @Test fun inAnotherCompanyNoFiguresBeforeItsOwnSettingsAreRead() = runTest {
        fun away(details: MemberDetailsRead) = inputs(employment = LeaveEmploymentRead.PayRecord(null, read = true, privatePay = false), details = details)
        val engine = CannedFiguresEngine()
        val visiting = Session("u1", "ann@test.example", "org-1", "TEST", "Europe/London", "operative", JsonObject(emptyMap()), obj("organizationId" to "org-1", "homeOrganizationId" to "org-2"))
        val here = MyProfileFiguresBuilder(engine, visiting) { now }
        assertEquals(MyProfileFiguresState.Loading, here.build(away(MemberDetailsRead.Loading)).state)
        assertEquals(MyProfileFiguresState.NotShown, here.build(away(MemberDetailsRead.Failed)).state)
        assertTrue("myProfileSummary" !in engine.asked)
        assertTrue(here.build(away(MemberDetailsRead.Loaded)).state is MyProfileFiguresState.Ready)
        val asked = engine.asked.getValue("annualLeaveEmploymentInput").single()[0].jsonObject
        assertEquals(listOf("org-1", "org-2", "false"), listOf("organizationId", "homeOrganizationId", "privatePay").map { (asked[it] as JsonPrimitive).content })
    }

    @Test fun passesWhatIosPassesAndReadsTheAnswer() = runTest {
        val engine = CannedFiguresEngine()
        val built = builder(engine).build(inputs())
        val ready = built.state as MyProfileFiguresState.Ready
        assertEquals(23.0, ready.summary.leave.remaining!!, 0.0)
        assertEquals(listOf("Mark Jones", "Zoe Hart"), ready.summary.lineManagers.map { it.name })
        assertEquals("12", ready.hoursText)
        assertEquals("the days are worded by the rulebook (P160)", "23 days", ready.leave.remaining)
        assertEquals("the years myProfileBankHolidayRange named are asked for", listOf(2025, 2026), built.holidayYears)
        // The leave defaults are the organisation document's top-level map (iOS `data["annualLeaveDefaults"]`).
        assertEquals(obj("daysPerYear" to 25), engine.asked.getValue("parseAnnualLeaveDefaults").single()[0])

        val input = engine.summaryInput()
        assertEquals("now, floored to the minute", JsonPrimitive(Instant.parse("2026-12-09T09:00:00Z").toEpochMilli()), input["nowMs"])
        assertEquals(JsonPrimitive("Europe/London"), input["timeZone"])
        assertEquals(obj("id" to "u1", "email" to "ann@test.example"), input["viewer"])
        val user = input.getValue("user").jsonObject
        assertEquals(JsonPrimitive("2024-03-01"), user["employmentStartDate"])
        assertEquals(json(listOf("u1-alias")), user["sameEmailUserIds"])
        assertEquals(json(listOf("old-u1")), user["formerUserIds"])
        assertEquals(JsonPrimitive("m1"), user["assignedManagerUserId"])
        assertNull("a null allowance is left out, as iOS", user["annualLeaveYearAllowance"])
        assertEquals(JsonPrimitive("paye"), user["employmentType"])
        assertNull("only the fields iOS passes", user["role"])
        assertEquals(json(listOf("2026-12-25")), input["nonWorkingDayKeys"])
        assertEquals(json(listOf(obj("days" to 1, "yearKey" to "2026-01-01"))), input["leaveAdjustments"])
        assertEquals("privatePay off: the users document's fields", obj("employmentType" to "paye"), input["leaveEmployment"])
        assertEquals(json(listOf(obj("id" to "m1", "email" to "mark@test.example"))), input["managers"])
        val operative = (input.getValue("operatives") as JsonArray).single().jsonObject
        assertEquals(JsonPrimitive("op1"), operative["id"])
        assertEquals(1, (operative["expiries"] as JsonArray).size)
        assertEquals("as the other pages pass it (iOS `rulebookQualificationRow`)", JsonPrimitive("ann@test.example"), operative["email"])
        val task = (input.getValue("tasks") as JsonArray).single().jsonObject
        assertEquals(JsonPrimitive(1_796_083_200_000L), task["dueDate"])
        assertNull(task["title"])
        val booking = (input.getValue("bookings") as JsonArray).single().jsonObject
        assertEquals("the organisation day, not the stored moment", JsonPrimitive("2026-12-08"), booking["dayKey"])
        assertEquals(JsonPrimitive("op1"), booking["operativeId"])
        assertNull(booking["dateMs"])
        val manager = (input.getValue("managerSiteBookings") as JsonArray).single().jsonObject
        assertEquals(JsonPrimitive("2026-12-10"), manager["dayKey"])
        assertEquals(JsonPrimitive("07:30"), manager["workStartTime"])
        assertNull("manager bookings carry no status", manager["status"])
        assertEquals("the organisation document, read by the rulebook", organization, input["policyState"])
        assertEquals("the leave records as the reader gave them", JsonArray(inputs().leave), input["holidays"])
    }

    @Test fun waitsForTheBankHolidaysOrTheFewSeconds() = runTest {
        val loading = BankHolidayYears(loaded = mapOf(2026 to emptyList()))
        val waiting = builder(CannedFiguresEngine()).build(inputs(holidays = loading))
        assertEquals(MyProfileFiguresState.Loading, waiting.state)
        assertEquals("the years are still asked for while waiting", listOf(2025, 2026), waiting.holidayYears)
        assertTrue(builder(CannedFiguresEngine()).build(inputs(holidays = loading, waitOver = true)).state is MyProfileFiguresState.Ready)
        val missing = BankHolidayYears(loaded = mapOf(2026 to emptyList()), missing = setOf(2025))
        assertTrue("a year that could not be had does not hold the figures", builder(CannedFiguresEngine()).build(inputs(holidays = missing)).state is MyProfileFiguresState.Ready)
    }

    @Test fun waitsUntilTheBookingsReachBackToMonday() = runTest {
        val today = DownloadStart.From(Instant.parse("2026-12-09T00:00:00Z").toEpochMilli())
        val monday = DownloadStart.From(Instant.parse("2026-12-07T00:00:00Z").toEpochMilli())
        val engine = CannedFiguresEngine()
        assertEquals(
            "a download from today would count too few hours: wait",
            MyProfileFiguresState.Loading, builder(engine).build(inputs(windows = listOf(today, monday))).state,
        )
        val asked = engine.asked.getValue("bookingLoadStart").first()[0].jsonObject
        assertEquals("the rulebook's Monday is what is checked", json(listOf("2026-12-07")), asked["neededDayKeys"])
        assertEquals(JsonPrimitive("2026-12-09"), asked["loadedFromDayKey"])
        assertEquals(MyProfileFiguresState.Loading, builder(CannedFiguresEngine()).build(inputs(windows = listOf(monday, null))).state)
        assertTrue(builder(CannedFiguresEngine()).build(inputs(windows = listOf(monday, monday))).state is MyProfileFiguresState.Ready)
        val noWeek = CannedFiguresEngine().apply { missing += "organizationWeekDayKeys" }
        assertEquals(MyProfileFiguresState.RulesUnavailable, builder(noWeek).build(inputs(windows = listOf(monday, monday))).state)
    }

    /** Known issue #97 a: no answer for moving the download back to Monday is "try again", never loading for ever. */
    @Test fun aDownloadThatCouldNotMoveBackToMondaySaysCouldNotLoadTheRules() = runTest {
        val today = DownloadStart.From(Instant.parse("2026-12-09T00:00:00Z").toEpochMilli())
        val monday = DownloadStart.From(Instant.parse("2026-12-07T00:00:00Z").toEpochMilli())
        assertEquals(
            MyProfileFiguresState.RulesUnavailable,
            builder(CannedFiguresEngine()).build(inputs(windows = listOf(today, monday), downloadUnanswered = true)).state,
        )
        assertTrue(
            "a download that already reaches Monday is not held back by another day's missing answer",
            builder(CannedFiguresEngine()).build(inputs(windows = listOf(monday, monday), downloadUnanswered = true)).state is MyProfileFiguresState.Ready,
        )
        assertEquals(
            "a download not yet known still loads",
            MyProfileFiguresState.Loading,
            builder(CannedFiguresEngine()).build(inputs(windows = listOf(null, monday), downloadUnanswered = true)).state,
        )
        assertEquals(
            "known issue #97 b: Monday was never asked for, so try again",
            MyProfileFiguresState.RulesUnavailable,
            builder(CannedFiguresEngine()).build(inputs(windows = listOf(monday, monday), mondayAsked = false)).state,
        )
        assertEquals(
            "where iOS shows nothing, nothing is shown first",
            MyProfileFiguresState.NotShown,
            builder(CannedFiguresEngine()).build(inputs(adjustments = AdjustmentsRead.Failed, mondayAsked = false)).state,
        )
    }

    @Test fun showsNothingWhereIosShowsNothing() = runTest {
        assertEquals(MyProfileFiguresState.NotShown, builder(CannedFiguresEngine()).build(inputs(adjustments = AdjustmentsRead.Failed)).state)
        assertEquals(MyProfileFiguresState.Loading, builder(CannedFiguresEngine()).build(inputs(employment = LeaveEmploymentRead.Waiting)).state)
        assertEquals(MyProfileFiguresState.Loading, builder(CannedFiguresEngine()).build(inputs(adjustments = AdjustmentsRead.Waiting)).state)
    }

    @Test fun thePayRecordGoesThroughTheRulebook() = runTest {
        val unread = CannedFiguresEngine()
        assertTrue(builder(unread).build(inputs(employment = LeaveEmploymentRead.PayRecord(null, read = false))).state is MyProfileFiguresState.Ready)
        val asked = unread.asked.getValue("annualLeaveEmploymentInput").single()[0].jsonObject
        assertEquals(JsonPrimitive(false), asked["payProfileRead"])
        assertEquals(JsonPrimitive(true), asked["privatePay"])
        assertEquals("unreadable: null, the whole year counts (iOS `.some(nil)`)", JsonNull, unread.summaryInput()["leaveEmployment"])

        val read = CannedFiguresEngine()
        val profile = obj("subjectId" to "u1", "fields" to obj("employmentType" to "self_employed"))
        builder(read).build(inputs(employment = LeaveEmploymentRead.PayRecord(profile, read = true)))
        assertEquals(profile, read.asked.getValue("annualLeaveEmploymentInput").single()[0].jsonObject["payProfile"])
        assertEquals(obj("employmentType" to "self_employed"), read.summaryInput()["leaveEmployment"])
    }

    @Test fun noAnswerSaysCouldNotLoadTheRules() = runTest {
        assertEquals(MyProfileFiguresState.RulesUnavailable, builder(CannedFiguresEngine(null)).build(inputs()).state)
        assertEquals(MyProfileFiguresState.RulesUnavailable, builder(CannedFiguresEngine(obj("dayKey" to "2026-12-09"))).build(inputs()).state)
        assertEquals(
            MyProfileFiguresState.RulesUnavailable,
            builder(CannedFiguresEngine()).build(inputs(holidays = BankHolidayYears(rulesUnavailable = true))).state,
        )
    }

    /**
     * Known issue #117: a booking's organisation day the rulebook answers without text is no answer, so the card says
     * "Couldn't load the rules". Before the fix the booking was passed with no day (`dayKey: null`), as if it had no
     * moment.
     */
    @Test fun aBookingDayWithoutAnAnswerSaysCouldNotLoadTheRules() = runTest {
        val bookingMoment = Instant.parse("2026-12-08T00:00:00Z").toString()
        val inner = CannedFiguresEngine()
        val noDay = object : RulebookEngine by inner {
            override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = batch(listOf(RuleCall(function, args))).single()
            override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = inner.batch(calls).mapIndexed { i, answer ->
                val c = calls[i]
                // Only the labour booking's moment (8 Dec); today's day (9 Dec) is still answered.
                if (c.function == "dayKeyInOrganizationZone" && (c.args[0] as JsonPrimitive).content == bookingMoment) RuleAnswer.Value(JsonNull) else answer
            }
        }
        assertEquals(MyProfileFiguresState.RulesUnavailable, builder(noDay).build(inputs()).state)
        assertTrue(inner.asked.getValue("dayKeyInOrganizationZone").any { (it[0] as JsonPrimitive).content == bookingMoment })
        assertTrue("myProfileSummary" !in inner.asked)
    }

    private companion object {
        fun json(value: Any?): JsonElement = when (value) {
            null -> JsonNull
            is JsonElement -> value
            is String -> JsonPrimitive(value)
            is Number -> JsonPrimitive(value)
            is Boolean -> JsonPrimitive(value)
            is List<*> -> JsonArray(value.map { json(it) })
            else -> error("unsupported $value")
        }

        fun obj(vararg pairs: Pair<String, Any?>) = JsonObject(pairs.associate { (k, v) -> k to json(v) })
    }
}
