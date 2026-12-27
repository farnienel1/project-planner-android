package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import java.time.Instant
import kotlin.coroutines.ContinuationInterceptor

/**
 * Known issues #1731 and #1732: the rulebook misses one answer behind something several pages share, which keeps its last value.
 * "Try again" and a pull ([PlannedListener.retryAsks]) then ask it again: once an ask, nothing by itself, and nothing that has its
 * answer. Plumbing only: the rulebook's answers are stand-ins.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TryAgainAsksTheRulesTest {
    private val now = Instant.parse("2026-12-08T09:00:00Z").toEpochMilli()
    private val session = Session("ann", "ann@test.example", "org-1", "TEST", "Europe/London", "admin", JsonObject(emptyMap()), JsonObject(emptyMap()))
    private val config = PlatformConfigSnapshot(JsonObject(emptyMap()), fromCache = false, failed = false)

    /** Answers from [rules] (null: none) but for the [silent] ones. */
    private class Engine(private val rules: Map<String, (JsonArray) -> JsonElement?>) : RulebookEngine {
        val silent = mutableSetOf<String>()
        private val calls = mutableListOf<RuleCall>()
        fun asked(function: String, of: (JsonArray) -> Boolean = { true }) = calls.count { it.function == function && of(it.args) }
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = batch(listOf(RuleCall(function, args))).single()
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { c ->
            this.calls += c
            rules[c.function].takeIf { c.function !in silent }?.invoke(c.args)?.let { RuleAnswer.Value(it) } ?: RuleAnswer.NoAnswer("none")
        }
    }

    /** Every list is the server's empty one, but for one leave adjustment, one pay record and the company. */
    private class Listener : PlannedListener {
        override val retryAsks = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
        private fun server(vararg rows: StoredDocument) = PlannedRows(rows.toList(), fromCache = false, failedSources = 0, serverAnswered = true)
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> =
            flowOf(if (queries.firstOrNull()?.collection == "adjustments") server(StoredDocument("a1", figuresObj("days" to 1))) else server())
        override fun listenUsers(organizationId: String): Flow<PlannedRows> = flowOf(server(StoredDocument("ann", figuresObj("name" to "Ann"))))
        override fun listenOrganization(organizationId: String): Flow<PlannedRows> = flowOf(server(StoredDocument("org-1", figuresObj("name" to "TEST"))))
        override fun listenDocument(path: String): Flow<PlannedRows> =
            flowOf(if ("/payProfiles/" in path) server(StoredDocument("ann", figuresObj("employmentType" to "paye"))) else server())
    }

    private object EveryChristmas : NagerDateSource {
        override suspend fun publicHolidays(year: Int, country: String) = JsonArray(listOf(figuresObj("dayKey" to "$year-12-25", "name" to "Christmas Day")))
    }

    /** The years `bankHolidaysForRegion` has no answer for. */
    private val silentYears = mutableSetOf<Int>()
    private fun yearOf(args: JsonArray) = (((args[0] as JsonArray)[0] as JsonObject).getValue("dayKey") as JsonPrimitive).content.take(4).toInt()

    private fun engine() = Engine(mapOf(
        "parseCompanyDetails" to { _ -> figuresObj("bankHolidayRegionId" to "GB-ENG") },
        "bankHolidayNagerCountry" to { _ -> JsonPrimitive("GB") },
        "bankHolidaysForRegion" to { a -> a[0].takeIf { yearOf(a) !in silentYears } },
        "securitySwitchOn" to { _ -> JsonPrimitive(true) },
        "payProfilePath" to { a -> JsonPrimitive("organizations/org-1/payProfiles/" + (a[1] as JsonPrimitive).content) },
        "parsePayProfileDocument" to { a -> figuresObj("subjectId" to a[0], "fields" to a[1]) },
        "ANNUAL_LEAVE_ADJUSTMENTS_COLLECTION" to { _ -> JsonPrimitive("adjustments") },
        "parseAnnualLeaveAdjustmentDocument" to { a -> JsonObject((a[1] as JsonObject) + ("id" to a[0])) },
    ))

    /** What [flow] says, for as long as the test runs. */
    private fun <T> TestScope.watch(flow: Flow<T>): List<T> = mutableListOf<T>().also { seen ->
        backgroundScope.launch { flow.collect { seen += it } }
        runCurrent()
    }

    private fun TestScope.press(asks: MutableSharedFlow<Unit>) {
        asks.tryEmit(Unit)
        runCurrent()
    }

    // MARK: Bank holidays

    @Test fun theRegionIsAskedAgain() = runTest {
        for (rule in listOf("parseCompanyDetails", "bankHolidayNagerCountry")) {
            val engine = engine().apply { silent += rule }
            val asks = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
            val seen = watch(BankHolidays(engine, EveryChristmas).watch(flowOf(JsonObject(emptyMap())), MutableStateFlow(setOf(2026)), asked = asks))
            assertTrue(rule, seen.last().rulesUnavailable)
            press(asks)
            advanceTimeBy(600_000)
            assertEquals("$rule: once an ask, and never by itself", 2, engine.asked(rule))
            assertTrue(rule, seen.last().rulesUnavailable)

            engine.silent.clear()
            press(asks)
            assertEquals(rule, BankHolidayYears(loaded = mapOf(2026 to listOf(BankHoliday("2026-12-25", "Christmas Day")))), seen.last())
            press(asks)
            assertEquals("$rule: it has its answer", 3, engine.asked(rule))
        }
    }

    /** One answer of a year says nothing of another one's, and what has loaded stays and is not asked for again. */
    @Test fun aYearWithNoAnswerIsAskedAgainByItself() = runTest {
        val engine = engine()
        fun asked() = listOf(2026, 2027, 2028).map { year -> engine.asked("bankHolidaysForRegion") { yearOf(it) == year } }
        silentYears += setOf(2026, 2027)
        val asks = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
        val seen = watch(BankHolidays(engine, EveryChristmas).watch(flowOf(JsonObject(emptyMap())), MutableStateFlow(setOf(2026, 2027, 2028)), asked = asks))
        assertEquals(true to setOf(2028), seen.last().let { it.rulesUnavailable to it.loaded.keys })

        silentYears -= 2026
        press(asks)
        advanceTimeBy(600_000)
        assertEquals("2027 still has none", true to setOf(2026, 2028), seen.last().let { it.rulesUnavailable to it.loaded.keys })
        assertEquals(listOf(2, 2, 1), asked())

        silentYears.clear()
        press(asks)
        assertEquals(false to setOf(2026, 2027, 2028), seen.last().let { it.rulesUnavailable to it.loaded.keys })
        press(asks)
        assertEquals("each has its answer", listOf(2, 3, 1), asked())
    }

    /** Failed before: once a year had been without an answer the page said so for good, whatever came later. */
    @Test fun aLaterGoodAnswerIsBelieved() = runTest {
        silentYears += 2026
        val years = MutableStateFlow(setOf(2026))
        val seen = watch(BankHolidays(engine(), EveryChristmas).watch(flowOf(JsonObject(emptyMap())), years))
        assertTrue(seen.last().rulesUnavailable)
        silentYears.clear()
        years.value = setOf(2026, 2027)
        runCurrent()
        assertEquals(false to setOf(2026, 2027), seen.last().let { it.rulesUnavailable to it.loaded.keys })
    }

    /** Every page that keeps the bank holidays for its days, weeks or months hands Try again on to them. */
    @Test fun eachPageAsksForItsRegionAgain() = runTest {
        val pages = mapOf<String, (Engine, OrganizationData, Listener, BankHolidays) -> Flow<Any?>>(
            "My Schedule" to { e, org, l, days -> MyScheduleData(e, ScheduleSources(e, org, l, session, backgroundScope, { now }), days).week("2026-12-08", flowOf(true)) },
            "Daily Overview" to { e, org, l, days -> DailyOverviewData(e, org, l, session, days, backgroundScope, { now }).day("2026-12-08") },
            "Annual leave" to { e, org, l, days -> AnnualLeaveData(e, org, l, session, days, flowOf(config), backgroundScope, { now }).state(0) },
            "a person's leave" to { e, org, l, days -> PersonLeaveData(e, org, l, session, days, flowOf(config), backgroundScope, { now }).state("ann", 0) },
            "the Leave report" to { e, org, l, days -> LeaveReportData(e, org, l, session, flowOf(config), days, backgroundScope, { now }).state("ann", null) },
        )
        for ((name, page) in pages) {
            val engine = engine().apply { silent += "parseCompanyDetails" }
            val listener = Listener()
            watch(page(engine, organization(engine, listener), listener, BankHolidays(engine, EveryChristmas)))
            fun asked() = engine.asked("parseCompanyDetails") to engine.asked("bankHolidayNagerCountry")
            assertEquals(name, 1 to 0, asked())
            press(listener.retryAsks)
            assertEquals(name, 2 to 0, asked())
            engine.silent.clear()
            press(listener.retryAsks)
            assertEquals(name, 3 to 1, asked())
            press(listener.retryAsks)
            assertEquals("$name: it has its answer", 3 to 1, asked())
        }
    }

    private fun TestScope.organization(engine: Engine, listener: Listener) =
        OrganizationData(engine, listener, session, flowOf(null), flowOf(emptyList()), backgroundScope, nowMs = { now })

    // MARK: What a leave balance and a person's pay are read with

    private fun <T> TestScope.balanceRead(rule: String, unanswered: T, answered: (T) -> Boolean, read: LeavePayRecords.() -> Flow<T>) {
        val engine = engine().apply { silent += rule }
        val listener = Listener()
        val records = LeavePayRecords(engine, listener, "org-1", flowOf(config), backgroundScope, waitMs = 5_000)
        // As My leave and a person's page keep it.
        val seen = watch(records.read().shareIn(backgroundScope, SharingStarted.WhileSubscribed(5_000), 1))
        assertEquals(rule, unanswered, seen.last())
        press(listener.retryAsks)
        advanceTimeBy(600_000)
        assertEquals("$rule: once an ask, and never by itself", 2, engine.asked(rule))
        assertEquals(rule, unanswered, seen.last())
        engine.silent.clear()
        press(listener.retryAsks)
        assertTrue("$rule: ${seen.last()}", answered(seen.last()))
        press(listener.retryAsks)
        assertEquals("$rule: it has its answer", 3, engine.asked(rule))
    }

    @Test fun aLeaveBalancesReadsAreAskedForAgain() = runTest {
        for (rule in listOf("securitySwitchOn", "payProfilePath", "parsePayProfileDocument")) {
            balanceRead<LeavePayRecord>(rule, LeavePayRecord.RulesUnavailable, { it is LeavePayRecord.On && it.read && it.profile != null }) { payRecord(listOf("ann")) }
        }
        for (rule in listOf("ANNUAL_LEAVE_ADJUSTMENTS_COLLECTION", "parseAnnualLeaveAdjustmentDocument")) {
            balanceRead<LeaveAdjustments>(rule, LeaveAdjustments.RulesUnavailable, { it is LeaveAdjustments.Rows && !it.failed && it.rows.size == 1 }) { adjustments(listOf("ann")) }
        }
    }

    /** The Leave report and the people pages keep the private pay switch for themselves. */
    @Test fun thePrivatePaySwitchIsAskedForAgain() = runTest {
        val pages = mapOf<String, (Engine, OrganizationData, Listener) -> Flow<Any?>>(
            "the Leave report" to { e, org, l -> LeaveReportData(e, org, l, session, flowOf(config), BankHolidays(e, EveryChristmas), backgroundScope, { now }).state("ann", null) },
            "a person's profile" to { e, org, l -> PeopleData(e, org, l, session, flowOf(config), backgroundScope).person("ann") },
        )
        for ((name, page) in pages) {
            val engine = engine().apply { silent += "securitySwitchOn" }
            val listener = Listener()
            watch(page(engine, organization(engine, listener), listener))
            fun asked() = engine.asked("securitySwitchOn") { it[2] == JsonPrimitive("privatePay") }
            assertEquals(name, 1, asked())
            press(listener.retryAsks)
            assertEquals(name, 2, asked())
            engine.silent.clear()
            press(listener.retryAsks)
            press(listener.retryAsks)
            assertEquals("$name: it has its answer", 3, asked())
        }
    }

    // MARK: Where a list is compared

    /** Known issue #1734: a list is followed, compared and read where the app says (away from the main thread), and collected where its page is. */
    @Test fun aListIsComparedWhereTheAppSays() = runTest {
        val elsewhere = StandardTestDispatcher(testScheduler, name = "reads")
        val snapshots = MutableStateFlow(listOf("sam"))
        val comparedOn = mutableSetOf<ContinuationInterceptor?>()
        val listener = object : PlannedListener by Listener() {
            override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> = snapshots.map { ids ->
                comparedOn += currentCoroutineContext()[ContinuationInterceptor]
                PlannedRows(ids.map { StoredDocument(it, figuresObj("name" to it)) }, fromCache = false, failedSources = 0, serverAnswered = true)
            }
        }
        val engine = Engine(mapOf("parseOperativeDocument" to { a -> JsonObject((a[1] as JsonObject) + ("id" to a[0])) }))
        val lists = OrganizationData(engine, listener, session, flowOf(null), flowOf(emptyList()), backgroundScope, nowMs = { now }, readsOn = elsewhere)
        val seen = watch(lists.operatives)
        snapshots.value = listOf("sam", "zoe")
        runCurrent()
        assertEquals(listOf(listOf("sam"), listOf("sam", "zoe")), seen.filterIsInstance<Live.Rows>().map { rows -> rows.items.map { (it["id"] as JsonPrimitive).content } })
        assertEquals(setOf<ContinuationInterceptor?>(elsewhere), comparedOn)
    }
}
