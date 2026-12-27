package us.projectplanner.android.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.LeaveRowStatus
import us.projectplanner.android.rulebook.LeaveRowStatusAnswer
import us.projectplanner.android.rulebook.LeaveTeamRow
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.TeamLeaveHero
import us.projectplanner.android.rulebook.text
import java.time.Instant

/**
 * Hand-off 1.201.0, point 8: "Remaining after" on a request card was today's leave year's. A request for next year is of next
 * year's balance, counted with that year's bank holidays; the person's own balance on the list stays today's. The engine is
 * canned; the real answers are checked on the emulator (`AnnualLeaveDataTest`).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TeamRequestLeaveYearTest {
    /** The balances asked for: the day and the bank holidays given. */
    private val balancesAsked = mutableListOf<Pair<String, List<String>>>()

    private inner class Canned : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = batch(listOf(RuleCall(function, args))).single()
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { c -> answer(c.function, c.args)?.let { RuleAnswer.Value(it) } ?: RuleAnswer.NoAnswer("canned: ${c.function}") }
    }

    private fun answer(function: String, args: JsonArray): JsonElement? {
        val input = args.firstOrNull() as? JsonObject
        val year = input?.text("onDayKey")?.take(4)?.toInt()
        return when (function) {
            "parseCompanyDetails" -> figuresObj("bankHolidayRegionId" to "GB-ENG")
            "bankHolidayNagerCountry" -> JsonPrimitive("GB")
            "bankHolidaysForRegion" -> args[0]
            "securitySwitchOn", "canViewAnnualLeaveAdjustments" -> JsonPrimitive(false)
            "personPayProfileIds" -> JsonArray(listOf(input!!.getValue("id")))
            // As the rulebook: the leave year before this one too, for the carry-over.
            "annualLeaveBankHolidayRange" -> figuresObj("years" to JsonArray(listOf(year!! - 1, year).map(::JsonPrimitive)))
            "annualLeaveBalance" -> {
                balancesAsked += input!!.text("onDayKey")!! to input.getValue("nonWorkingDayKeys").jsonArray.map { it.jsonPrimitive.content }
                figuresObj("hasAllowance" to true, "remaining" to if (year == 2026) 12.0 else 23.0, "taken" to 13.0, "usedThisYear" to 13.0, "allowance" to 25.0)
            }
            "leaveAllowanceDaysText" -> JsonPrimitive(args[0].jsonPrimitive.content.removeSuffix(".0"))
            "leaveRemainingAfterText" -> JsonPrimitive("Remaining after: ${input!!["remaining"]!!.jsonPrimitive.content} of ${input["allowance"]!!.jsonPrimitive.content}${if (input["cancellationRequested"]!!.jsonPrimitive.contentOrNull == "true") " cancelling" else ""}")
            "teamLeaveHero" -> figuresObj(
                "eyebrow" to "TEAM", "awayToday" to "0", "awayTodayLabel" to "away today", "ringFraction" to 0.0, "soonText" to "0 soon", "tiles" to JsonArray(emptyList()),
            )
            else -> null
        }
    }

    private object NoRows : PlannedListener {
        private fun server(vararg rows: StoredDocument): Flow<PlannedRows> = flowOf(PlannedRows(rows.toList(), fromCache = false, failedSources = 0, serverAnswered = true))
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?) = server()
        override fun listenUsers(organizationId: String) = server()
        override fun listenOrganization(organizationId: String) = server(StoredDocument("org-1", figuresObj("name" to "TEST")))
        override fun listenDocument(path: String) = server()
    }

    private val ollie = figuresObj("id" to "ollie", "employmentType" to "paye")
    private fun leave(id: String, day: String) = figuresObj("id" to id, "startDayKey" to day, "endDayKey" to day, "timeSlot" to "FULL DAY", "status" to "pending")
    private fun words(status: String = LeaveRowStatus.PENDING) = LeaveRecordWords("a day", "1 day", "Full day", LeaveRowStatusAnswer(status, "Awaiting approval", "amber"), 1.0)

    private val basis = TeamLeaveBasis(
        viewer = figuresObj("id" to "mia"),
        people = listOf(TeamListPerson("ollie", LeaveTeamRow("Ollie Op", "", "General", "Ollie", "Op"))),
        users = listOf(ollie),
        defaults = figuresObj("daysPerYear" to 25, "startMonth" to 1, "endMonth" to 12),
        todayKey = "2026-12-08",
        records = mapOf("ollie" to listOf(leave("this-year", "2026-12-18"), leave("next-year", "2027-01-04"))),
        waiting = mapOf("this-year" to words(), "next-year" to words(LeaveRowStatus.CANCELLING)),
        hero = TeamLeaveHero("TEAM", "0", "away today", 0.0, "0 soon", emptyList()),
        heroCounts = TeamHeroCounts(0, 0, 2, 1, "Jan 2026 – Dec 2026"),
    )

    /** The Team figures once every year asked for has answered ([noList]: the years whose bank holidays cannot be had). */
    private suspend fun TestScope.figures(noList: Set<Int> = emptySet()): TeamFigures.Ready {
        val engine = Canned()
        val session = Session("mia", "mia@test.example", "org-1", "TEST", "Europe/London", "manager", JsonObject(emptyMap()), JsonObject(emptyMap()))
        val org = OrganizationData(engine, NoRows, session, flowOf(null), flowOf(emptyList()), backgroundScope, nowMs = { NOW })
        val refused = MutableStateFlow(emptySet<Int>())
        val days = NagerDateSource { year, _ -> if (year in noList) null.also { refused.update { it + year } } else JsonArray(listOf(figuresObj("dayKey" to "$year-01-01", "name" to "New Year's Day"))) }
        val data = AnnualLeaveData(engine, org, NoRows, session, BankHolidays(engine, days), flowOf(PlatformConfigSnapshot(JsonObject(emptyMap()), fromCache = false, failed = false)), backgroundScope, { NOW })
        val shown = data.teamFigures(flowOf(basis)).stateIn(backgroundScope)
        // Those years were asked for and refused, and what comes of it is shown (they are read on the phone's own threads).
        refused.first { it.containsAll(noList) }
        if (noList.isNotEmpty()) withContext(Dispatchers.Default) { delay(300) }
        return shown.first { it is TeamFigures.Ready && it.balances.isNotEmpty() && (noList.isNotEmpty() || it.remainingAfter.size == 2) } as TeamFigures.Ready
    }

    @Test fun aRequestForNextYearIsOfNextYearsBalance() = runTest {
        val shown = figures()
        assertEquals(mapOf("this-year" to "Remaining after: 12.0 of 25.0", "next-year" to "Remaining after: 23.0 of 25.0 cancelling"), shown.remainingAfter)
        assertEquals("the person's own balance stays today's", "12", shown.balances.getValue("ollie").figureText)
        assertEquals(true, shown.daysBookedKnown)
        // Next year's balance is counted with next year's bank holidays: never before they are in.
        val nextYears = balancesAsked.filter { it.first == "2027-01-04" }
        assertEquals(true, nextYears.isNotEmpty() && nextYears.all { "2027-01-01" in it.second && "2026-01-01" in it.second })
        assertEquals("each asked for its own day", setOf("2026-12-08", "2026-12-18", "2027-01-04"), balancesAsked.map { it.first }.toSet())
    }

    /** Next year's bank holidays cannot be had: that card has no figure, never one counted without them. The rest stands. */
    @Test fun withoutNextYearsBankHolidaysThatCardHasNoFigure() = runTest {
        val shown = figures(noList = setOf(2027))
        assertEquals(mapOf("this-year" to "Remaining after: 12.0 of 25.0"), shown.remainingAfter)
        assertEquals(true to false, shown.daysBookedKnown to shown.missing)
        assertEquals(emptyList<Any>(), balancesAsked.filter { it.first == "2027-01-04" })
    }

    private companion object {
        val NOW = Instant.parse("2026-12-08T09:00:00Z").toEpochMilli()
    }
}
