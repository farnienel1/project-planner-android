package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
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
import us.projectplanner.android.data.write.cannedWorkDocuments
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.text
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.coroutines.ContinuationInterceptor
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/**
 * Daily Overview while one of the two booking lists is still on its way: what the page may say is
 * `dailyOverviewMayPublish`'s answer (RULEBOOK §6), asked with what each list has. Plumbing only: the rulebook's answers are
 * stand-ins in its shapes (the real ones: core:data `DailyOverviewDataTest`), and the zone is UTC.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DailyOverviewMayPublishTest {
    private val now = Instant.parse("2026-12-24T09:00:00Z").toEpochMilli()
    private val session = Session("u1", "ann@example.test", "org-1", "TEST", "UTC", "admin", obj("id" to "u1"), obj("role" to "admin"))
    private val booking = StoredDocument("b1", obj("operativeId" to "o1", "date" to "2026-12-24", "projectId" to "job-1"))

    private class Engine : RulebookEngine {
        var mayPublish: JsonElement? = JsonPrimitive(true)
        val asked = mutableListOf<JsonObject>()
        /** Where the page's own question was asked from. */
        val askedOn = mutableSetOf<ContinuationInterceptor?>()
        val missed = mutableSetOf<String>()
        /** `rosterPeople`'s answer to the people given; null: each is somebody. */
        var roster: ((JsonElement) -> JsonElement)? = null
        /** Functions with no answer. */
        var silent = emptySet<String>()
        val daysAsked = mutableListOf<JsonObject>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
            if (function == "dailyOverviewMayPublish") {
                asked += args.single().jsonObject
                askedOn += currentCoroutineContext()[ContinuationInterceptor]
                return mayPublish?.let { RuleAnswer.Value(it) } ?: RuleAnswer.NoAnswer("off")
            }
            if (function in silent) return RuleAnswer.NoAnswer("off")
            if (function == "dailyOverviewDay") daysAsked += args.single().jsonObject
            return answer(function, args)?.let { RuleAnswer.Value(it) } ?: RuleAnswer.NoAnswer("not canned: $function").also { missed += function }
        }
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args) }

        private fun answer(function: String, a: JsonArray): JsonElement? = when (function) {
            "dayKeyInOrganizationZone" -> JsonPrimitive((a[0] as JsonPrimitive).content.take(10))
            "addCalendarDayKeys" -> JsonPrimitive(LocalDate.parse((a[0] as JsonPrimitive).content).plusDays((a[1] as JsonPrimitive).content.toLong()).toString())
            "organizationDayStartMs" -> JsonPrimitive(startMs((a[0] as JsonPrimitive).content))
            "bookingLoadStart" -> obj("startDayKey" to "2026-12-24", "reload" to false)
            "parseUserDocument", "parseOperativeDocument", "parseManagerDocument", "parseJobDocument", "parseSubcontractorDocument" ->
                JsonObject(a[1].jsonObject + ("id" to a[0]) + ("collection" to JsonPrimitive("projects")))
            "taskViewerRole" -> obj("isOperativeMode" to false)
            "effectivePermissions" -> obj("projects" to true, "smallWorks" to true)
            "personIdSet", "bookingIdsForAccount", "ownReadIdsForAccount" -> json(listOf("u1"))
            "formerLoginReadIds" -> JsonArray(emptyList())
            "securitySwitchOn", "operativeOwnLeaveEnabled", "isLegacyPlaceholderDocumentId" -> JsonPrimitive(false)
            "bookingQueryPlan" -> plan("bookings", "managerSiteBookings", "subcontractorBookings")
            "jobQueryPlan" -> plan("projects", "smallWorks")
            "leaveQueryPlan" -> JsonObject(plan("holidayBookings") + ("readsEveryLeave" to JsonPrimitive(true)))
            "parseBookingDocument" -> {
                val data = a[1].jsonObject
                obj("ok" to true, "booking" to obj("id" to a[0], "operativeId" to data["operativeId"], "projectId" to data["projectId"], "dateMs" to startMs(data.text("date")!!)))
            }
            "MEMBER_NAMES_COLLECTION" -> JsonPrimitive("memberNames")
            "MEMBER_LINE_MANAGERS_COLLECTION" -> JsonPrimitive("memberLineManagers")
            "parseHolidayDocuments" -> JsonArray(emptyList())
            cannedWorkDocuments.first -> cannedWorkDocuments.second(a)
            "parseCompanyDetails" -> obj("bankHolidayRegionId" to "GB")
            "bankHolidayNagerCountry" -> JsonPrimitive("GB")
            "bankHolidaysForRegion" -> json(emptyList<Any>())
            "rosterPeople" -> roster?.invoke(a[0]) ?: obj("people" to a[0], "userIdAliases" to obj())
            "dailyOverviewSettings" -> obj("payrollPolicy" to null)
            "dailyOverviewDay" -> obj("dayKey" to a[0].jsonObject.text("dayKey"), "unbookedNames" to listOf("Una Booked"))
            else -> null
        }

        private fun plan(vararg collections: String) = obj("queries" to collections.map { obj("collection" to it, "kind" to "all") })
    }

    /** The bookings from the server, the managers' list still the phone's own empty one until [managers] changes. */
    private inner class Listener(private val labour: PlannedRows) : PlannedListener {
        val managers = MutableStateFlow(PlannedRows(emptyList(), fromCache = true, failedSources = 0))
        val firms = MutableStateFlow(server())
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> = when (queries.first().collection) {
            "bookings" -> flowOf(labour)
            "managerSiteBookings" -> managers
            "subcontractorBookings" -> firms
            "projects" -> flowOf(server(StoredDocument("job-1", obj("jobNumber" to "P1"))))
            else -> flowOf(server())
        }
        override fun listenUsers(organizationId: String): Flow<PlannedRows> = flowOf(server(StoredDocument("u1", obj("role" to "admin"))))
        override fun listenOrganization(organizationId: String): Flow<PlannedRows> = flowOf(server(StoredDocument("org-1", obj("name" to "TEST"))))
        override fun listenDocument(path: String): Flow<PlannedRows> = flowOf(server())
    }

    private object NoHolidays : NagerDateSource {
        override suspend fun publicHolidays(year: Int, country: String) = JsonArray(emptyList())
    }

    private class Shown(var state: DailyOverviewState = DailyOverviewState.Loading)

    private fun TestScope.show(engine: Engine, listener: PlannedListener, dayKey: String = "2026-12-24", buildsOn: CoroutineContext = EmptyCoroutineContext): Shown {
        val org = OrganizationData(engine, listener, session, flowOf(null), MutableStateFlow(listOf(dayKey)), backgroundScope, nowMs = { now })
        val data = DailyOverviewData(engine, org, listener, session, BankHolidays(engine, NoHolidays), backgroundScope, nowMs = { now }, buildsOn = buildsOn)
        return Shown().also { shown -> backgroundScope.launch { data.day(dayKey).collect { shown.state = it } }; runCurrent() }
    }

    @Test fun theBookingsThatHaveComeShowAndNobodyIsNamedUnbooked() = runTest {
        val engine = Engine().apply { mayPublish = JsonPrimitive(false) }
        val listener = Listener(server(booking))
        val shown = show(engine, listener)
        val waiting = shown.state
        assertTrue("got $waiting, not canned: ${engine.missed}", waiting is DailyOverviewState.Ready)
        assertEquals(false, (waiting as DailyOverviewState.Ready).unbookedKnown)
        assertEquals(obj("bookingsLoading" to false, "bookingCount" to 1, "managerLoading" to true, "managerBookingCount" to 0), engine.asked.last())

        engine.mayPublish = JsonPrimitive(true)
        listener.managers.value = server()
        runCurrent()
        assertEquals(true, (shown.state as DailyOverviewState.Ready).unbookedKnown)
        assertEquals(obj("bookingsLoading" to false, "bookingCount" to 1, "managerLoading" to false, "managerBookingCount" to 0), engine.asked.last())
    }

    /** Row 1784. The firms' bookings failed, or have not come: the day shows at once, as before, and says that they are not in it. */
    @Test fun firmsBookingsThatWereNotReadAreSaidAndNotWaitedFor() = runTest {
        val listener = Listener(server(booking))
        val shown = show(Engine(), listener)
        fun said() = (shown.state as DailyOverviewState.Ready).subcontractorBookingsUnread
        assertEquals("the server says there are none", null, said())
        for ((failed, why) in listOf(0 to NotRead.WAITING, 1 to NotRead.FAILED)) {
            listener.firms.value = PlannedRows(emptyList(), fromCache = true, failedSources = failed)
            runCurrent()
            assertEquals(why, said())
            assertEquals("nobody's booking waits for them", true, (shown.state as DailyOverviewState.Ready).mayPublish)
        }
    }

    /** No booking of either kind here yet: still loading. A day without any of those that came shows, as on the website. */
    @Test fun withNoBookingAtAllTheDayIsStillLoading() = runTest {
        val engine = Engine().apply { mayPublish = JsonPrimitive(false) }
        assertEquals(DailyOverviewState.Loading, show(engine, Listener(server())).state)
        assertTrue("got ${engine.missed}", show(engine, Listener(server(booking)), "2026-12-25").state is DailyOverviewState.Ready)
        assertTrue("may be said: nobody is booked", show(Engine(), Listener(server())).state is DailyOverviewState.Ready)
    }

    @Test fun withoutTheRulesAnswerNothingIsGuessed() = runTest {
        assertEquals(DailyOverviewState.RulesUnavailable, show(Engine().apply { mayPublish = null }, Listener(server(booking))).state)
    }

    /**
     * No answer for the managers list alone. Failed before: the day showed as ever, and a manager's own rows did not open,
     * without a word and without "Try again".
     */
    @Test fun withoutTheRulesAnswerForTheManagersThePageSaysSo() = runTest {
        val listener = object : PlannedListener by Listener(server(booking)) {
            private val rest = Listener(server(booking))
            override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> =
                if (queries.first().collection == "managers") flowOf(server(StoredDocument("m1", obj("email" to "ann@example.test")))) else rest.listen(organizationId, queries, dateFromMs)
        }
        val read = show(Engine(), listener).state
        assertEquals(listOf("m1"), (read as DailyOverviewState.Ready).managers.map { it.text("id") })
        assertEquals(DailyOverviewState.RulesUnavailable, show(Engine().apply { silent = setOf("parseManagerDocument") }, listener).state)
    }

    /**
     * Ann has two profiles on one email. Fails without the fix: the day was given both, so the one without her bookings counted
     * as somebody with missing hours. The page's own list still has every profile.
     */
    @Test fun theDayIsAskedForOnePersonPerEmail() = runTest {
        val kept = obj("id" to "u1", "sameEmailUserIds" to listOf("u1", "u1-old"))
        val engine = Engine().apply { roster = { obj("people" to listOf(kept), "userIdAliases" to obj("u1-old" to "u1")) } }
        val listener = object : PlannedListener by Listener(server(booking)) {
            override fun listenUsers(organizationId: String): Flow<PlannedRows> =
                flowOf(server(StoredDocument("u1", obj("email" to "ann@example.test")), StoredDocument("u1-old", obj("email" to "ann@example.test"))))
        }
        val shown = show(engine, listener)
        assertEquals(json(listOf(kept)), engine.daysAsked.last()["users"])
        assertEquals(obj("u1-old" to "u1"), engine.daysAsked.last()["userIdAliases"])
        assertEquals(listOf("u1", "u1-old"), (shown.state as DailyOverviewState.Ready).users.map { it.text("id") }.sortedBy { it })
        engine.roster = { obj("userIdAliases" to obj()) }
        assertEquals("no people in the answer: nothing is guessed", DailyOverviewState.RulesUnavailable, show(engine, listener).state)
    }

    /** The day is worked out where the app says: away from the main thread. */
    @Test fun theDayIsWorkedOutWhereTheAppSays() = runTest {
        val elsewhere = StandardTestDispatcher(testScheduler, name = "pages")
        val engine = Engine()
        assertTrue(show(engine, Listener(server(booking)), buildsOn = elsewhere).state is DailyOverviewState.Ready)
        assertEquals(setOf<ContinuationInterceptor?>(elsewhere), engine.askedOn)
    }

    private companion object {
        fun server(vararg rows: StoredDocument) = PlannedRows(rows.toList(), fromCache = false, failedSources = 0, serverAnswered = true)
        fun startMs(dayKey: String) = LocalDate.parse(dayKey).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

        fun json(value: Any?): JsonElement = when (value) {
            null -> JsonNull
            is JsonElement -> value
            is String -> JsonPrimitive(value)
            is Number -> JsonPrimitive(value)
            is Boolean -> JsonPrimitive(value)
            is List<*> -> JsonArray(value.map(::json))
            else -> error("unsupported $value")
        }

        fun obj(vararg pairs: Pair<String, Any?>) = JsonObject(pairs.associate { (k, v) -> k to json(v) })
    }
}
