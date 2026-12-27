package us.projectplanner.android.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.cannedWorkDocuments
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.StoredDocument
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * Schedule booking's snapshot says whether its job may be booked (`bookableJobs`, RULEBOOK §21): without it the wizard would
 * confirm a booking on an inactive job. The rules are canned in their own shapes; core/rulebook's BookLabourRulesTest asks the
 * real `bookableJobs`. The zone is UTC.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ScheduleBookingMayBookTest {
    private val now = Instant.parse("2026-12-24T09:00:00Z").toEpochMilli()
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject
    private val session = Session("u1", "ann@example.test", "org-1", "TEST", "UTC", "admin", json("""{"id":"u1"}"""), json("""{"role":"admin"}"""))

    private fun text(a: JsonArray, at: Int) = (a[at] as JsonPrimitive).content
    private fun plan(vararg collections: String) = json(collections.joinToString(",", """{"queries":[""", "]}") { """{"collection":"$it","kind":"all"}""" })
    private val stored = { a: JsonArray -> JsonObject(a[1].jsonObject + ("id" to a[0])) }

    private val rules: Map<String, (JsonArray) -> JsonElement> = mapOf(
        cannedWorkDocuments,
        "normalizeDocumentId" to { a -> JsonPrimitive(text(a, 0).trim().lowercase()) },
        "dayKeyInOrganizationZone" to { a -> JsonPrimitive(text(a, 0).take(10)) },
        "addCalendarDayKeys" to { a -> JsonPrimitive(LocalDate.parse(text(a, 0)).plusDays(text(a, 1).toLong()).toString()) },
        "organizationDayStartMs" to { a -> JsonPrimitive(LocalDate.parse(text(a, 0)).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()) },
        "bookingLoadStart" to { json("""{"startDayKey":null,"reload":false}""") },
        "parseUserDocument" to stored, "parseOperativeDocument" to stored, "parseManagerDocument" to stored,
        "parseJobDocument" to { a -> JsonObject(stored(a) + ("collection" to a[2].jsonObject.getValue("kind"))) },
        "taskViewerRole" to { json("""{"isAdmin":true}""") },
        "effectivePermissions" to { json("{}") },
        "personIdSet" to { JsonArray(listOf(JsonPrimitive("u1"))) },
        "bookingIdsForAccount" to { JsonArray(listOf(JsonPrimitive("u1"))) },
        "ownReadIdsForAccount" to { JsonArray(listOf(JsonPrimitive("u1"))) },
        "formerLoginReadIds" to { JsonArray(emptyList()) },
        "securitySwitchOn" to { JsonPrimitive(false) },
        "operativeOwnLeaveEnabled" to { JsonPrimitive(false) },
        "isLegacyPlaceholderDocumentId" to { JsonPrimitive(false) },
        "bookingQueryPlan" to { plan("bookings", "managerSiteBookings") },
        "jobQueryPlan" to { plan("projects", "smallWorks") },
        "leaveQueryPlan" to { JsonObject(plan("holidayBookings") + ("readsEveryLeave" to JsonPrimitive(true))) },
        "parseHolidayDocuments" to { JsonArray(emptyList()) },
        "MEMBER_NAMES_COLLECTION" to { JsonPrimitive("memberNames") },
        "MEMBER_LINE_MANAGERS_COLLECTION" to { JsonPrimitive("memberLineManagers") },
        "rosterPeople" to { a -> JsonObject(mapOf("people" to a[0], "userIdAliases" to JsonObject(emptyMap()))) },
        "parseCompanyDetails" to { json("""{"bankHolidayRegionId":"GB"}""") },
        "bankHolidayNagerCountry" to { JsonPrimitive("GB") },
        "bankHolidaysForRegion" to { JsonArray(emptyList()) },
        "schedulablePeople" to { JsonArray(emptyList()) },
        // Not inactive; this admin may write on every job.
        "bookableJobs" to { a -> JsonArray((a[0] as JsonArray).filter { it.jsonObject["isLive"] != JsonPrimitive(false) }) },
    )

    private class Listener(private val job: JsonObject, private val bookings: Flow<PlannedRows>?) : PlannedListener {
        private fun server(vararg docs: StoredDocument) = PlannedRows(docs.toList(), fromCache = false, failedSources = 0)
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> =
            bookings?.takeIf { queries.first().collection == "bookings" } ?: flowOf(if (queries.first().collection == "projects") server(StoredDocument("job-1", job)) else server())
        override fun listenUsers(organizationId: String): Flow<PlannedRows> = flowOf(server())
        override fun listenOrganization(organizationId: String): Flow<PlannedRows> = flowOf(server(StoredDocument("org-1", JsonObject(emptyMap()))))
        override fun listenDocument(path: String): Flow<PlannedRows> = flowOf(server())
    }

    private object NoHolidays : NagerDateSource {
        override suspend fun publicHolidays(year: Int, country: String) = JsonArray(emptyList())
    }

    /** The rules the last [shown] had no answer for: only the one a test takes away. */
    private var missed = emptySet<String>()

    private fun TestScope.shown(job: String, rules: Map<String, (JsonArray) -> JsonElement> = this@ScheduleBookingMayBookTest.rules): ScheduleBookingState = opened(job, rules).second()

    /** The wizard's data, and what it shows now. */
    private fun TestScope.opened(
        job: String, rules: Map<String, (JsonArray) -> JsonElement> = this@ScheduleBookingMayBookTest.rules, bookings: Flow<PlannedRows>? = null, online: Flow<Boolean> = flowOf(true),
    ): Pair<ScheduleBookingData, () -> ScheduleBookingState> {
        val engine = CannedEngine(rules)
        val listener = Listener(json(job), bookings)
        val org = OrganizationData(engine, listener, session, flowOf(null), MutableStateFlow(listOf("2026-12-24")), backgroundScope, nowMs = { now })
        val sources = ScheduleSources(engine, org, listener, session, backgroundScope, { now }, online = online)
        val data = ScheduleBookingData(engine, sources, BankHolidays(engine, NoHolidays), "job-1", "projects")
        var state: ScheduleBookingState = ScheduleBookingState.Loading
        backgroundScope.launch { data.state().collect { state = it } }
        runCurrent()
        missed = engine.calls.toSet() - rules.keys
        return data to { state }
    }

    private fun mayBook(state: ScheduleBookingState): Boolean? = (state as? ScheduleBookingState.Ready ?: error("not ready: $state, not answered: $missed")).snapshot.bookable

    @Test fun theWizardKnowsWhetherItsJobMayBeBooked() = runTest {
        assertEquals(true, mayBook(shown("""{"jobNumber":"J1"}""")))
        assertEquals(false, mayBook(shown("""{"jobNumber":"J1","isLive":false}""")))
    }

    /**
     * A day before the loaded bookings: the download starts again and hands over what this phone has saved first, which for that day is
     * nothing. Until the server has answered, "still loading", never "nobody is booked".
     */
    @Test fun nobodyIsFreeWhileTheServerHasNotAnsweredTheBookings() = runTest {
        val phoneOnly = PlannedRows(emptyList(), fromCache = true, failedSources = 0)
        val bookings = MutableStateFlow(phoneOnly)
        val online = MutableStateFlow(true)
        val (data, state) = opened("""{"jobNumber":"J1"}""", bookings = bookings, online = online)
        suspend fun covered(): Boolean? {
            runCurrent()
            return data.covered((state() as ScheduleBookingState.Ready).snapshot, listOf("2026-12-21"))
        }
        assertEquals(false, covered())
        online.value = false
        assertEquals("no signal: what the phone holds", true, covered())
        online.value = true
        assertEquals(false, covered())
        bookings.value = phoneOnly.copy(fromCache = false, serverAnswered = true)
        assertEquals("the server has answered", true, covered())
        bookings.value = phoneOnly
        assertEquals(false, covered())
        advanceTimeBy(BOOKINGS_WAIT_MS + 1)
        assertEquals("a server that stays silent holds nobody up for good", true, covered())
    }

    @Test fun withoutAnAnswerItSaysSo() = runTest {
        assertEquals(ScheduleBookingState.RulesUnavailable, shown("""{"jobNumber":"J1"}""", rules - "bookableJobs"))
        assertEquals(setOf("bookableJobs"), missed)
    }
}
