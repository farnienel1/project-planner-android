package us.projectplanner.android.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.Timestamp
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import us.projectplanner.android.rulebook.PlannedQuery
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.StoredDocument
import us.projectplanner.android.rulebook.dailyOverviewDay
import us.projectplanner.android.rulebook.text
import java.time.Instant
import kotlin.time.Duration.Companion.seconds

/**
 * Daily Overview from Android's own data (RULEBOOK §6). The golden days prove the one change the input builder makes:
 * bookings in the readers' date shape (`dateMs`) give exactly web's day. (The other lists are web's prepared rows;
 * same-email users are known issue #10.) The live test runs made-up stored
 * documents through the readers and the rulebook, as the app will.
 */
@RunWith(AndroidJUnit4::class)
class DailyOverviewDataTest {
    private val engine get() = TestEngine.engine

    private fun contract(): JsonObject {
        val text = InstrumentationRegistry.getInstrumentation().context.assets.open("CrossPlatformContract.json").bufferedReader().readText()
        return Json.parseToJsonElement(text).jsonObject
    }

    private fun JsonObject.list(key: String): List<JsonObject> = this[key]?.jsonArray?.map { it.jsonObject }.orEmpty()

    @Test fun bookingsInTheReadersDateShapeGiveEveryGoldenDay() = runTest(timeout = 120.seconds) {
        val days = contract().getValue("dailyOverviewDays").jsonArray.map { it.jsonObject }
        assertTrue(days.size >= 15)
        val failures = mutableListOf<String>()
        for (entry in days) {
            val golden = entry.getValue("input").jsonObject
            val settings = golden.getValue("settings").jsonObject
            val input = DailyOverviewInput.build(
                dayKey = golden.getValue("dayKey").jsonPrimitive.content,
                nowMs = Instant.parse(golden.getValue("now").jsonPrimitive.content).toEpochMilli(),
                timeZone = golden.getValue("timeZone").jsonPrimitive.content,
                jobs = golden.list("jobs"),
                // As the readers give them: the stored instant in milliseconds.
                bookings = golden.list("bookings").map(DailyOverviewInput::readerShaped),
                managerSiteBookings = golden.list("managerSiteBookings").map(DailyOverviewInput::readerShaped),
                holidays = golden.list("holidays"),
                users = golden.list("users"),
                userIdAliases = golden["userIdAliases"] as? JsonObject,
                operatives = golden.list("operatives"),
                subcontractorBookings = golden.list("subcontractorBookings").map(DailyOverviewInput::readerShaped),
                subcontractors = golden.list("subcontractors"),
                settings = JsonObject(settings - "bankHolidayDayKeys"),
                bankHolidayDayKeys = settings["bankHolidayDayKeys"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty(),
                viewer = golden["viewer"] as? JsonObject,
                enforcedReads = golden["enforcedReads"]?.jsonPrimitive?.content == "true",
            )
            val day = engine.dailyOverviewDay(input)
            if (day == null) {
                failures += "${entry["name"]}: no answer"
                continue
            }
            // Known issue #8: dayLabel depends on the WebView's date formatting.
            val got = JsonObject(day - "dayLabel")
            val want = JsonObject(entry.getValue("expected").jsonObject - "dayLabel")
            firstDifference("", got, want)?.let { failures += "${entry["name"]}: $it" }
        }
        assertEquals(failures.joinToString("\n"), 0, failures.size)
    }

    // A small live organisation in Auckland: an admin, an operative booked on Tuesday 8 December, a second job.
    private val zone = "Pacific/Auckland"
    private val tuesday = Timestamp(Instant.parse("2026-12-07T19:00:00Z").epochSecond, 0)
    private fun doc(id: String, vararg pairs: Pair<String, Any?>) = StoredDocument(id, FirestoreJson.document(mapOf(*pairs)))
    private val stored = mapOf(
        "organization" to listOf(doc("orgA", "name" to "Acme Build", "countryCode" to "NZ")),
        "users" to listOf(
            doc("admin-uid", "organizationId" to "orgA", "email" to "boss@example.test", "role" to "admin", "firstName" to "Bo", "surname" to "Boss"),
            doc("op-uid", "organizationId" to "orgA", "email" to "op@example.test", "role" to "operative", "firstName" to "Ollie", "surname" to "Op"),
        ),
        "operatives" to emptyList(),
        "managers" to emptyList(),
        "subcontractors" to emptyList(),
        "bookings" to listOf(
            doc("b1", "operativeId" to "op-uid", "projectId" to "job-1", "date" to tuesday, "status" to "Confirmed", "timeSlot" to "FULL DAY"),
        ),
        "managerSiteBookings" to emptyList(),
        "subcontractorBookings" to emptyList(),
        "projects" to listOf(doc("job-1", "jobNumber" to "C1", "siteName" to "One"), doc("job-2", "jobNumber" to "C2", "siteName" to "Two")),
        "smallWorks" to emptyList(),
        "holidayBookings" to emptyList(),
    )

    private class Listener(
        private val stored: Map<String, List<StoredDocument>>,
        /** Collections whose first answer is from the phone's cache and empty (the server has not answered yet). */
        private val cachedEmpty: Set<String> = emptySet(),
    ) : PlannedListener {
        override fun listen(organizationId: String, queries: List<PlannedQuery>, dateFromMs: Long?): Flow<PlannedRows> =
            if (queries.any { it.collection in cachedEmpty }) flowOf(PlannedRows(emptyList(), true, 0))
            else flowOf(PlannedRows(queries.flatMap { stored[it.collection].orEmpty() }.distinctBy { it.id }, false, 0))
        override fun listenUsers(organizationId: String) = flowOf(PlannedRows(stored["users"].orEmpty(), false, 0))
        override fun listenOrganization(organizationId: String) = flowOf(PlannedRows(stored["organization"].orEmpty(), false, 0))
        override fun listenDocument(path: String) = flowOf(PlannedRows(stored[path].orEmpty(), false, 0))
    }

    private suspend fun adminSession(): Session {
        val raw = stored.getValue("users").first().data
        val person = (engine.call("parseUserDocument", JsonArray(listOf(
            JsonPrimitive("admin-uid"), raw, JsonObject(mapOf("timeZone" to JsonPrimitive(zone))),
        ))) as RuleAnswer.Value).json as JsonObject
        return Session("admin-uid", "boss@example.test", "orgA", "Acme Build", zone, "admin", person, raw)
    }

    private fun overview(
        session: Session,
        docs: Map<String, List<StoredDocument>>,
        cachedEmpty: Set<String> = emptySet(),
        nager: NagerDateSource = FakeNagerDate(),
    ): DailyOverviewData {
        val listener = Listener(docs, cachedEmpty)
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default)
        val org = OrganizationData(engine, listener, session, MutableStateFlow(null), flowOf(listOf("2026-12-07", "2026-12-08", "2026-12-09")), scope)
        return DailyOverviewData(engine, org, listener, session, BankHolidays(engine, nager), scope, nowMs = { Instant.parse("2026-12-07T21:00:00Z").toEpochMilli() })
    }

    @Test fun anAdminsTuesdayComesFromTheStoredDocuments() = runTest(timeout = 120.seconds) {
        val state = overview(adminSession(), stored).day("2026-12-08").first { it !is DailyOverviewState.Loading }
        assertTrue("got $state", state is DailyOverviewState.Ready)
        val day = (state as DailyOverviewState.Ready).day
        assertEquals("2026-12-08", day.text("dayKey"))
        assertEquals("true", day["isToday"]?.jsonPrimitive?.content)
        val cards = day.getValue("jobCards").jsonArray.map { it.jsonObject }
        assertEquals(listOf("job-1"), cards.map { it.text("jobId") })
        assertEquals(listOf("b1"), cards.single().getValue("bookingIds").jsonArray.map { it.jsonPrimitive.content })
        assertEquals("Ollie Op", cards.single().getValue("people").jsonArray.single().jsonObject.text("name"))
    }

    // Known issue #9: Ollie is on leave Monday 7 to Wednesday 9 December; Tuesday 8 December is made a bank holiday.
    private val leaveOverTuesday = stored + ("holidayBookings" to listOf(
        doc("h1", "userId" to "op-uid", "status" to "Approved", "timeSlot" to "FULL DAY",
            "startDate" to Timestamp(Instant.parse("2026-12-06T23:00:00Z").epochSecond, 0),
            "endDate" to Timestamp(Instant.parse("2026-12-08T23:00:00Z").epochSecond, 0)),
    ))
    private val tuesdayHoliday = FakeNagerDate(listOf(FakeNagerDate.row("2026-12-08", "Test Day", country = null)))

    private suspend fun ready(docs: Map<String, List<StoredDocument>>, nager: NagerDateSource, dayKey: String = "2026-12-08"): DailyOverviewState.Ready {
        val state = overview(adminSession(), docs, nager = nager).day(dayKey)
            .first { it !is DailyOverviewState.Loading && (it as? DailyOverviewState.Ready)?.bankHolidayStatus != HolidayStatus.Loading }
        assertTrue("got $state", state is DailyOverviewState.Ready)
        return state as DailyOverviewState.Ready
    }

    @Test fun aBankHolidayInsideLeaveIsNotALeaveDay() = runTest(timeout = 120.seconds) {
        val holiday = ready(leaveOverTuesday, tuesdayHoliday)
        assertEquals(listOf("2026-12-08"), holiday.bankHolidayDayKeys)
        assertEquals(HolidayStatus.Loaded, holiday.bankHolidayStatus)
        assertEquals(emptyList<String>(), holiday.day["holidayIds"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty())
        // Control: Wednesday is still a leave day.
        val wednesday = ready(leaveOverTuesday, tuesdayHoliday, "2026-12-09")
        assertEquals(listOf("h1"), wednesday.day["holidayIds"]?.jsonArray?.map { it.jsonPrimitive.content })
    }

    @Test fun nobodyIsUnbookedOnABankHoliday() = runTest(timeout = 120.seconds) {
        val plain = ready(stored, FakeNagerDate(emptyList()))
        assertTrue("Bo is unbooked on a working day", plain.day["unbookedNames"]?.jsonArray.orEmpty().isNotEmpty())
        val holiday = ready(stored, tuesdayHoliday)
        assertEquals(0, holiday.day["unbookedNames"]?.jsonArray?.size ?: 0)
    }

    @Test fun withoutTheBankHolidaysTheDayStillShows() = runTest(timeout = 120.seconds) {
        val state = ready(leaveOverTuesday, FakeNagerDate(failing = true))
        assertEquals(HolidayStatus.Missing, state.bankHolidayStatus)
        assertEquals(emptyList<String>(), state.bankHolidayDayKeys)
        assertEquals(listOf("h1"), state.day["holidayIds"]?.jsonArray?.map { it.jsonPrimitive.content })
    }

    /** Review fix: a slow Nager.Date never holds the day; it shows first and takes the bank holiday when it arrives. */
    @Test fun aSlowBankHolidaySourceNeverHoldsTheDay() = runTest(timeout = 120.seconds) {
        val slow = FakeNagerDate(listOf(FakeNagerDate.row("2026-12-08", "Test Day", country = null)), delayMs = 4_000)
        val day = overview(adminSession(), leaveOverTuesday, nager = slow).day("2026-12-08")
        val first = day.first { it !is DailyOverviewState.Loading } as DailyOverviewState.Ready
        assertEquals(HolidayStatus.Loading, first.bankHolidayStatus)
        val later = day.first { (it as? DailyOverviewState.Ready)?.bankHolidayStatus == HolidayStatus.Loaded } as DailyOverviewState.Ready
        assertEquals(listOf("2026-12-08"), later.bankHolidayDayKeys)
        assertEquals(emptyList<String>(), later.day["holidayIds"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty())
    }

    /** Everything [flow] says in [millis]: a test that something never arrives. */
    private suspend fun <T> said(flow: Flow<T>, millis: Long): List<T> {
        val seen = mutableListOf<T>()
        // Real time, not the test's virtual clock: the engine answers from another process.
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            kotlinx.coroutines.withTimeoutOrNull(millis) { flow.collect { synchronized(seen) { seen += it } } }
        }
        return seen
    }

    @Test fun theDayWaitsForTheOrganisationDocument() = runTest(timeout = 120.seconds) {
        val session = adminSession()
        // Control: with the document the day is Ready within the same time.
        assertTrue(said(overview(session, stored).day("2026-12-08"), 15_000).any { it is DailyOverviewState.Ready })
        val states = said(overview(session, stored + ("organization" to emptyList())).day("2026-12-08"), 15_000)
        assertTrue("got $states", states.isNotEmpty() && states.all { it == DailyOverviewState.Loading })
    }

    @Test fun nobodyIsUnbookedFromAnEmptyCachedBookingList() = runTest(timeout = 120.seconds) {
        val states = said(overview(adminSession(), stored, cachedEmpty = setOf("bookings")).day("2026-12-08"), 15_000)
        assertTrue("got $states", states.isNotEmpty() && states.all { it == DailyOverviewState.Loading })
    }

    /** RULEBOOK §6: the bookings that have come show while the other list is on its way, and nobody is named unbooked meanwhile. */
    @Test fun theBookingsThatHaveComeShowWhileTheOthersAreOnTheirWay() = runTest(timeout = 120.seconds) {
        val half = overview(adminSession(), stored, cachedEmpty = setOf("managerSiteBookings"))
        val tuesday = half.day("2026-12-08").first { it !is DailyOverviewState.Loading } as DailyOverviewState.Ready
        assertEquals(false to false, tuesday.mayPublish to tuesday.unbookedKnown)
        assertEquals(1, tuesday.day.getValue("jobCards").jsonArray.size)
        // A day with nothing on it so far is still loading, never "No bookings".
        val wednesday = said(half.day("2026-12-09"), 15_000)
        assertTrue("got $wednesday", wednesday.isNotEmpty() && wednesday.all { it == DailyOverviewState.Loading })
        assertTrue(ready(stored, FakeNagerDate(emptyList())).unbookedKnown)
    }

    /** The first path where the two differ; numbers compare by value (8 equals 8.0), as `CanonicalJson` does. */
    private fun firstDifference(path: String, got: JsonElement?, want: JsonElement?): String? {
        if (got == want) return null
        if (got is JsonPrimitive && want is JsonPrimitive && !got.isString && !want.isString) {
            val a = got.content.toDoubleOrNull()
            val b = want.content.toDoubleOrNull()
            if (a != null && a == b) return null
        }
        if (got is JsonObject && want is JsonObject) {
            for (key in (got.keys + want.keys).sorted()) firstDifference("$path.$key", got[key], want[key])?.let { return it }
        }
        if (got is JsonArray && want is JsonArray && got.size == want.size) {
            got.indices.forEach { i -> firstDifference("$path[$i]", got[i], want[i])?.let { return it } }
        }
        return "$path: got ${got.toString().take(200)}, expected ${want.toString().take(200)}"
    }
}
