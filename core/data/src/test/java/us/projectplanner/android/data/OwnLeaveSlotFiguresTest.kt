package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.rulebook.MemberDetailsHere
import us.projectplanner.android.rulebook.MemberDetailsRead
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.StoredDocument
import java.time.Instant

/**
 * What a longer day on one of the person's own half days is checked with ([LeaveRequestBasis.slotCheck]), from My leave's own
 * reads: a read that has only taken long is still loading, however long; one the server refused is not waited for; and without
 * the rulebook's answer nothing is saved. The engine is canned.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OwnLeaveSlotFiguresTest {
    private enum class Answer { Given, Silent, Refused }

    /** One silent, refused or answered read of each kind; everything else is there and empty. */
    private class Reads(val adjustments: Answer = Answer.Given, val pay: Answer = Answer.Given, val details: Answer = Answer.Given) : PlannedListener {
        private fun server(vararg rows: StoredDocument): Flow<PlannedRows> = flowOf(PlannedRows(rows.toList(), fromCache = false, failedSources = 0))
        private fun said(answer: Answer, row: StoredDocument): Flow<PlannedRows> = when (answer) {
            Answer.Given -> server(row)
            // A weak signal: the phone holds nothing, and the server says nothing.
            Answer.Silent -> flow { emit(PlannedRows(emptyList(), fromCache = true, failedSources = 0)); awaitCancellation() }
            Answer.Refused -> flowOf(PlannedRows(emptyList(), fromCache = true, failedSources = 1, refused = true))
        }
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> =
            if (queries.any { it.collection == ADJUSTMENTS }) said(adjustments, StoredDocument("a1", figuresObj("days" to 2, "yearKey" to "2026-01-01"))) else server()
        override fun listenUsers(organizationId: String) = server()
        override fun listenOrganization(organizationId: String) = server(StoredDocument("org-1", figuresObj("name" to "TEST")))
        override fun listenDocument(path: String): Flow<PlannedRows> = when {
            "/memberDetails/" in path -> said(details, StoredDocument("ann", figuresObj("annualLeaveEnabled" to true, "annualLeaveDaysPerYear" to 20)))
            "/payProfiles/" in path -> said(pay, StoredDocument("ann", figuresObj("employmentType" to "paye")))
            else -> server()
        }
    }

    private val list = figuresObj("title" to "T", "note" to "N", "emptyText" to "E", "rows" to JsonArray(emptyList()))
    private val none: (JsonArray) -> JsonElement = { JsonArray(emptyList()) }
    private val rules: Map<String, (JsonArray) -> JsonElement> = cannedMemberDetails + mapOf<String, (JsonArray) -> JsonElement>(
        "ANNUAL_LEAVE_ADJUSTMENTS_COLLECTION" to { JsonPrimitive(ADJUSTMENTS) },
        "TEAM_LEAVE_SOON_DAYS" to { JsonPrimitive(14) },
        "parseAnnualLeaveAdjustmentDocument" to { a -> JsonObject(mapOf("id" to a[0]) + a[1].jsonObject) },
        "securitySwitchOn" to { a -> JsonPrimitive((a[0] as? JsonObject)?.get("privatePay") == JsonPrimitive(true) && a[2] == JsonPrimitive("privatePay")) },
        "operativeOwnLeaveEnabled" to { JsonPrimitive(false) },
        "payProfilePath" to { a -> JsonPrimitive("organizations/org-1/payProfiles/" + (a[1] as JsonPrimitive).content) },
        "parsePayProfileDocument" to { a -> figuresObj("subjectId" to a[0], "fields" to a[1]) },
        "annualLeaveEmploymentInput" to { a -> if (a[0].jsonObject["payProfileRead"] == JsonPrimitive(true)) figuresObj("employmentType" to "paye") else JsonNull },
        "parseUserDocument" to { a -> JsonObject(mapOf("id" to a[0]) + a[1].jsonObject) },
        "taskViewerRole" to { figuresObj("isAdmin" to false) },
        "effectivePermissions" to { JsonObject(emptyMap()) },
        "personIdSet" to { JsonArray(listOf(JsonPrimitive("ann"))) },
        "bookingIdsForAccount" to none, "ownReadIdsForAccount" to none, "formerLoginReadIds" to none,
        "leaveQueryPlan" to { figuresObj("queries" to JsonArray(emptyList()), "readsEveryLeave" to false) },
        "dayKeyInOrganizationZone" to { JsonPrimitive("2026-12-08") },
        "addCalendarDayKeys" to { JsonPrimitive("2026-12-22") },
        "organizationDayStartMs" to { JsonPrimitive(1796774400000) },
        "parseHolidayDocuments" to none,
        "MEMBER_NAMES_COLLECTION" to { JsonPrimitive("memberNames") },
        "MEMBER_LINE_MANAGERS_COLLECTION" to { JsonPrimitive("memberLineManagers") },
        "parseAnnualLeaveDefaults" to { figuresObj("daysPerYear" to 25, "startMonth" to 1, "endMonth" to 12, "carriesOver" to false) },
        "leaveYearBounds" to { figuresObj("startDayKey" to "2026-01-01", "endDayKey" to "2026-12-31", "yearKey" to "2026-01-01") },
        "leaveYearLabel" to { JsonPrimitive("Jan 2026 – Dec 2026") },
        "annualLeaveBankHolidayRange" to { figuresObj("years" to JsonArray(listOf(JsonPrimitive(2026)))) },
        "parseCompanyDetails" to { figuresObj("bankHolidayRegionId" to "GB-ENG") },
        "bankHolidayNagerCountry" to { JsonPrimitive("GB") },
        "bankHolidaysForRegion" to { a -> a[0] },
        "rosterPeople" to { a -> figuresObj("people" to a[0], "userIdAliases" to JsonObject(emptyMap())) },
        "catalogueOperativePaySubjects" to none, "annualLeaveTeamPeople" to none, "leaveDecisionList" to none, "leaveRecordsForAccount" to none,
        "annualLeaveTeamTabVisible" to { JsonPrimitive(false) },
        "annualLeaveTeamEmptyMessage" to { JsonPrimitive("Nobody") },
        "canSelfBookAnnualLeave" to { JsonPrimitive(false) },
        "leaveSubmitLabel" to { JsonPrimitive("Submit request") },
        "lineManagerRequiredError" to { JsonNull },
        "leaveRequesterName" to { JsonPrimitive("Ann Lee") },
        "leaveDayKind" to { figuresObj("kind" to "none", "recordId" to null, "isLocked" to false) },
        "leaveCalendarDayColour" to { JsonPrimitive("plain") },
        "isWeekendDayKey" to { JsonPrimitive(false) },
        "englishDayKeyText" to { a -> a[0] },
        "leavePhoneLists" to { figuresObj("upcoming" to list, "requests" to list) },
        "teamLeaveSoon" to { figuresObj("awayTodayIds" to JsonArray(emptyList()), "soonIds" to JsonArray(emptyList()), "awayTodayCount" to 0, "soonCount" to 0, "soonText" to "0 soon") },
        "teamLeaveHero" to {
            figuresObj("eyebrow" to "TEAM", "awayToday" to "0", "awayTodayLabel" to "away today", "ringFraction" to 0.0, "soonText" to "0 soon", "tiles" to JsonArray(emptyList()))
        },
        "annualLeaveBalance" to { figuresObj("hasAllowance" to true, "yearKey" to "2026-01-01") },
        "annualLeaveAdjustmentsCard" to { figuresObj("title" to "Adjustments", "rows" to JsonArray(emptyList())) },
        "annualLeaveBalanceNotes" to { JsonObject(emptyMap()) },
    )

    /** What the check has once the page has waited longer than it waits for anything. [opened]: what the session read of a visitor. */
    private fun TestScope.checkedWith(reads: Reads, opened: MemberDetailsHere? = null, silentRule: String? = null): SlotCheckBasis {
        val engine = CannedEngine(rules - setOfNotNull(silentRule))
        val user = figuresObj("id" to "ann", "organizationId" to "org-1", "annualLeaveEnabled" to true, "annualLeaveDaysPerYear" to 25) +
            if (opened == null) emptyMap() else mapOf("homeOrganizationId" to JsonPrimitive("org-2"))
        val session = Session(
            "ann", "ann@test.example", "org-1", "TEST", "Europe/London", "operative", JsonObject(user), JsonObject(user),
            otherCompany = opened?.let { OrganizationSessionInputs(figuresObj("role" to "operative"), "operative", null, null, details = it) },
        )
        val org = OrganizationData(engine, reads, session, flowOf(null), flowOf(emptyList()), backgroundScope, nowMs = { NOW })
        val config = flowOf(PlatformConfigSnapshot(figuresObj("privatePay" to true), fromCache = false, failed = false))
        val data = AnnualLeaveData(engine, org, reads, session, BankHolidays(engine, { _, _ -> JsonArray(emptyList()) }), config, backgroundScope, { NOW })
        val seen = mutableListOf<AnnualLeaveState>()
        backgroundScope.launch { data.state(0).collect { seen += it } }
        runCurrent()
        advanceTimeBy(60_000)
        runCurrent()
        val last = seen.last()
        assertTrue("$last; no answer: ${engine.calls.toSet() - engine.answers.keys}", last is AnnualLeaveState.Ready)
        return (last as AnnualLeaveState.Ready).request!!.slotCheck
    }

    /** [SlotCheckBasis.Known]: the days a year and the adjustments it is checked with. */
    private fun SlotCheckBasis.figures() = (this as SlotCheckBasis.Known).balance.let { (it["daysPerYear"] as JsonPrimitive).content to (it["adjustments"] as JsonArray).size }

    /** Failed before: after five seconds without an answer a longer day was checked without the adjustments, and saved. */
    @Test fun adjustmentsThatOnlyTakeLongAreStillLoading() = runTest(UnconfinedTestDispatcher()) {
        assertEquals("25" to 1, checkedWith(Reads()).figures())
        assertEquals(SlotCheckBasis.Loading, checkedWith(Reads(adjustments = Answer.Silent)))
        assertEquals("refused: with what is known", "25" to 0, checkedWith(Reads(adjustments = Answer.Refused)).figures())
    }

    @Test fun aPayRecordThatOnlyTakesLongIsStillLoading() = runTest(UnconfinedTestDispatcher()) {
        assertEquals(SlotCheckBasis.Loading, checkedWith(Reads(pay = Answer.Silent)))
        assertEquals("refused: the whole year counts", "25" to 1, checkedWith(Reads(pay = Answer.Refused)).figures())
    }

    /** Failed before: after five seconds the settings counted as not read, and a longer day was saved without the check. */
    @Test fun anotherCompanysSettingsThatOnlyTakeLongAreStillLoading() = runTest(UnconfinedTestDispatcher()) {
        val opened = MemberDetailsHere(figuresObj("annualLeaveEnabled" to true, "annualLeaveDaysPerYear" to 12), MemberDetailsRead.Loaded)
        assertEquals("the live ones", "20" to 1, checkedWith(Reads(), opened).figures())
        assertEquals("the ones the session was opened with", "12" to 1, checkedWith(Reads(details = Answer.Silent), opened).figures())
        assertEquals("12" to 1, checkedWith(Reads(details = Answer.Refused), opened).figures())
        for (unread in listOf(MemberDetailsHere.Failed, MemberDetailsHere.Loading)) {
            assertEquals(SlotCheckBasis.Loading, checkedWith(Reads(details = Answer.Silent), unread))
            assertEquals("the server refused them", SlotCheckBasis.SettingsNotRead, checkedWith(Reads(details = Answer.Refused), unread))
        }
    }

    /** Failed before: no answer to where the settings are counted as "not read", and a longer day was saved without the check. */
    @Test fun aSilentRulebookIsNotASettingNotRead() = runTest(UnconfinedTestDispatcher()) {
        assertEquals(SlotCheckBasis.RulesUnavailable, checkedWith(Reads(), MemberDetailsHere.Failed, silentRule = "memberDetailsPath"))
    }

    private companion object {
        const val ADJUSTMENTS = "annualLeaveAdjustments"
        val NOW = Instant.parse("2026-12-08T09:00:00Z").toEpochMilli()
    }
}
