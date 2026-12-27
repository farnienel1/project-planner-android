package us.projectplanner.android.ui.schedule

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import us.projectplanner.android.data.BookingEditor
import us.projectplanner.android.data.MyScheduleState
import us.projectplanner.android.data.MyScheduleWeeks
import us.projectplanner.android.data.PersonTimesheetReads
import us.projectplanner.android.data.PricedBooking
import us.projectplanner.android.data.ReadRetries
import us.projectplanner.android.data.ScheduleDay
import us.projectplanner.android.data.Session
import us.projectplanner.android.data.SignedTimesheetSheets
import us.projectplanner.android.data.WeekBookings
import us.projectplanner.android.data.offline.Connectivity
import us.projectplanner.android.data.offline.OutboxFile
import us.projectplanner.android.data.offline.OutboxStore
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.SinkOp
import us.projectplanner.android.data.write.TransactionScope
import us.projectplanner.android.data.write.WriteSink
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.Maybe
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument
import java.io.File
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import us.projectplanner.android.data.LateRefusals
import us.projectplanner.android.ui.endsWithTheTest

/**
 * "Add this week to Calendar" from the page to the file through [MyScheduleViewModel]: which week it takes, in whose
 * zone, and what it does while that week's bookings are still loading. Stand-in rulebook answers and weeks.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MyScheduleCalendarWiringTest {
    @Before fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun reset() = Dispatchers.resetMain()

    private class Engine : RulebookEngine {
        val calendarInputs = mutableListOf<JsonObject>()
        val names = mutableListOf<JsonElement>()
        /** False: no answer for the words on "Add this week to Calendar". */
        var calendarWords = true

        /** False: no answer for what an empty day says. */
        var emptyDayWords = true

        /** False: somebody who books others (the manager view). */
        var operative = true

        /** The day the clock says (UTC), instead of 24 December always. */
        var byTheClock = false
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun batch(calls: List<RuleCall>) = calls.map { call(it.function, it.args, false) }
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
            val value: JsonElement = when (function) {
                "taskViewerRole" -> JsonObject(mapOf("isOperativeMode" to JsonPrimitive(operative)))
                "canScheduleOperatives" -> JsonPrimitive(true)
                "dayKeyInOrganizationZone" -> JsonPrimitive(if (byTheClock) (args[0] as JsonPrimitive).content.take(10) else "2026-12-24")
                "organizationDayStartMs" -> if (byTheClock) JsonPrimitive(startMs((args[0] as JsonPrimitive).content)) else return RuleAnswer.NoAnswer("not asked by the clock")
                "addCalendarDayKeys" -> JsonPrimitive(day(args[0]).plusDays((args[1] as JsonPrimitive).content.toLong()).toString())
                "organizationWeekDayKeys" -> monday(day(args[0])).let { first ->
                    JsonObject(mapOf("startDayKey" to JsonPrimitive(first.toString()), "endDayKey" to JsonPrimitive(first.plusDays(6).toString()),
                        "dayKeys" to JsonArray((0L..6L).map { JsonPrimitive(first.plusDays(it).toString()) })))
                }
                "scheduleCalendarEvents" -> {
                    calendarInputs += args[0].jsonObject
                    JsonObject(mapOf("events" to JsonArray(listOf(JsonObject(mapOf("id" to JsonPrimitive("b1"))))), "leftOutMessage" to JsonPrimitive("")))
                }
                "scheduleCalendarName" -> JsonPrimitive("Acme – My Schedule").also { names += args[0] }
                "scheduleCalendarIcs" -> JsonPrimitive("BEGIN:VCALENDAR")
                "scheduleCalendarFileName" -> JsonPrimitive("week-${(args[0] as JsonPrimitive).content}.ics")
                "SCHEDULE_CALENDAR_COPY" -> if (!calendarWords) JsonNull else JsonObject(mapOf("button" to JsonPrimitive("Add this week to Calendar"), "noBookings" to JsonPrimitive("No bookings this week to add.")))
                "JOB_SCHEDULE_NO_BOOKINGS_TEXT" -> if (emptyDayWords) JsonPrimitive("No bookings") else JsonNull
                else -> return RuleAnswer.NoAnswer("not canned: $function")
            }
            return RuleAnswer.Value(value)
        }
    }

    /** Each week as the test last set it. */
    private class Weeks : MyScheduleWeeks {
        val shown = mutableMapOf<String, MutableStateFlow<MyScheduleState>>()
        var retries = 0
        var online: Flow<Boolean>? = null
        fun of(monday: String) = shown.getOrPut(monday) { MutableStateFlow(MyScheduleState.Loading) }
        override fun week(dayKey: String, online: Flow<Boolean>): Flow<MyScheduleState> = of(monday(LocalDate.parse(dayKey)).toString()).also { this.online = online }
        override suspend fun personName(state: MyScheduleState.Ready, booking: JsonObject, labour: Boolean): Maybe<String>? = null
        override fun retryDownload() { retries++ }
    }

    private object NoSink : WriteSink {
        override val serverTimestamp: Any = "SERVER_TIME"
        override val deleteField: Any = "DELETE"
        override fun timestamp(epochMs: Long): Any = epochMs
        override fun set(path: String, fields: Map<String, Any?>, merge: Boolean, onComplete: (Throwable?) -> Unit) = error("no write here")
        override fun update(path: String, fields: Map<String, Any?>, onComplete: (Throwable?) -> Unit) = error("no write here")
        override fun runTransaction(body: (TransactionScope) -> Unit, onComplete: (Throwable?) -> Unit) = error("no write here")
        override fun commitBatch(ops: List<SinkOp>, onComplete: (Throwable?) -> Unit) = error("no write here")
        override fun errorCode(error: Throwable): String? = null
    }

    private object NoFile : OutboxFile {
        override fun read(): String? = null
        override fun write(text: String) = Unit
        override fun keepAside(text: String) = Unit
    }

    private object NoReads : PersonTimesheetReads {
        override suspend fun documents(organizationId: String, userIds: List<String>, prefix: String): List<StoredDocument> = emptyList()
    }

    private val session = Session(
        uid = "u1", email = "me@example.test", organizationId = "o1", organizationName = "Acme", timeZone = "Australia/Sydney",
        permissionLevel = "operative", user = JsonObject(emptyMap()), userDocument = JsonObject(emptyMap()),
    )

    private val policy = JsonObject(mapOf("standardDayStart" to JsonPrimitive("06:00")))

    private fun week(monday: String, bookings: WeekBookings = WeekBookings.Arrived, fromCache: Boolean = false, failed: Int = 0) = MyScheduleState.Ready(
        "2026-12-24", monday, LocalDate.parse(monday).plusDays(6).toString(), emptyList(), emptyMap(), emptyMap(),
        fromCache = fromCache, failedSources = failed, policyState = policy, bookings = bookings,
    )

    private inner class Rig(test: TestScope) {
        val engine = Engine()

        /** What the page asks: [engine], but for the days the arrows count, which it can hold back. */
        val rules = LateRulebook(engine, "addCalendarDayKeys")
        val weeks = Weeks()
        val needed = mutableListOf<List<String>>()
        val connection = object : Connectivity { override val isOnline = MutableStateFlow(true) }
        val model: MyScheduleViewModel

        init {
            val outbox = OutboxStore(engine, NoFile, Dispatchers.Unconfined)
            val editor = BookingEditor(engine, FirestoreWriter(engine, NoSink, PendingWrites()), outbox, MutableStateFlow(true))
            model = MyScheduleViewModel(rules, editor, SignedTimesheetSheets(engine, NoReads), outbox, { name, _ -> File(name) }, connection, LateRefusals())
            test.endsWithTheTest(model)
            test.backgroundScope.launch(UnconfinedTestDispatcher(test.testScheduler)) { model.ui.collect {} }
        }

        fun open(asked: Flow<Unit>? = null, nowMs: () -> Long = System::currentTimeMillis) =
            model.open(session, "visit-1", null, need = { needed += it }, asked = asked, nowMs = nowMs) { weeks }
        val page get() = model.ui.value as MyScheduleUi.Ready
        val calendar get() = model.calendarExport.value
    }

    @Test fun thePressSharesTheWeekOnTheScreenInTheOrganisationsZoneAndHours() = runTest {
        val rig = Rig(this)
        rig.weeks.of("2026-12-21").value = week("2026-12-21")
        rig.open()
        assertEquals("Add this week to Calendar", rig.page.calendarButton)
        assertFalse(rig.page.bookingsLoading)

        rig.model.addWeekToCalendar(rig.page.weekStartKey)
        assertEquals(File("week-2026-12-21.ics"), rig.calendar.share)
        val input = rig.engine.calendarInputs.single()
        assertEquals(JsonPrimitive("Australia/Sydney"), input["timeZone"])
        assertEquals(JsonPrimitive("2026-12-21"), input["weekDayKey"])
        assertEquals(policy, input["policyState"])
        assertEquals(listOf<JsonElement>(JsonPrimitive("Acme")), rig.engine.names)
        // The page asks for the day before the week too.
        assertTrue("2026-12-20" in rig.needed.last())
    }

    private fun booked(id: String, note: String?) = PricedBooking(
        JsonObject(listOfNotNull("id" to JsonPrimitive(id), note?.let { "notes" to JsonPrimitive(it) }).toMap()),
        "2026-12-24", JsonObject(emptyMap()), "8h", null, "07:30", "16:00",
    )

    /** Known issue #1602: the reader's note stands on the row (`parseBookingDocument.notes`); a blank one is none. */
    @Test fun aBookingsNoteStandsOnItsRow() = runTest {
        val rig = Rig(this)
        val day = ScheduleDay("2026-12-24", isToday = true, leave = null, attendance = emptyList(),
            onSite = listOf(booked("b1", "Bring keys"), booked("b2", ""), booked("b3", "  "), booked("b4", null)))
        rig.weeks.of("2026-12-21").value = week("2026-12-21").copy(days = listOf(day))
        rig.open()
        assertEquals(listOf("b1" to "Bring keys", "b2" to null, "b3" to null, "b4" to null), rig.page.days.single().onSite.map { it.id to it.note })
    }

    /** Known issue #792: the button's words are asked for again on a Try again; the week on the screen stays. */
    @Test fun tryAgainAsksForTheCalendarButtonAgain() = runTest {
        val rig = Rig(this)
        val retries = ReadRetries()
        rig.engine.calendarWords = false
        rig.weeks.of("2026-12-21").value = week("2026-12-21")
        rig.open(retries.asked)
        assertNull(rig.page.calendarButton)
        rig.engine.calendarWords = true
        retries.askAndWait()
        runCurrent()
        assertEquals("Add this week to Calendar", rig.page.calendarButton)
        assertEquals("2026-12-21", rig.page.weekStartKey)
    }

    /** The same for what an empty day of the operative week says. */
    @Test fun tryAgainAsksForAnEmptyDaysWordsAgain() = runTest {
        val rig = Rig(this)
        val retries = ReadRetries()
        rig.engine.emptyDayWords = false
        rig.weeks.of("2026-12-21").value = week("2026-12-21")
        rig.open(retries.asked)
        assertNull(rig.page.noBookings)
        assertEquals("the rest of the page stands", "Add this week to Calendar", rig.page.calendarButton)
        rig.engine.emptyDayWords = true
        retries.askAndWait()
        runCurrent()
        assertEquals("No bookings", rig.page.noBookings)
    }

    @Test fun aPressFromTheLastWeeksPageNeverSharesTheNextWeek() = runTest {
        val rig = Rig(this)
        rig.weeks.of("2026-12-21").value = week("2026-12-21")
        rig.weeks.of("2026-12-28").value = week("2026-12-28")
        rig.open()
        val drawn = rig.page.weekStartKey
        rig.model.shift(7)

        rig.model.addWeekToCalendar(drawn)
        assertEquals("nothing for the week no longer shown", WeekCalendarUi(), rig.calendar)
        rig.model.addWeekToCalendar(rig.page.weekStartKey)
        assertEquals(File("week-2026-12-28.ics"), rig.calendar.share)
    }

    /** Known issue #1718. */
    @Test fun twoQuickTapsOnTheArrowMoveTwoDays() = runTest {
        val rig = Rig(this)
        rig.weeks.of("2026-12-21").value = week("2026-12-21")
        rig.open()
        assertEquals("2026-12-24", rig.page.selectedKey)
        rig.rules.holds()
        rig.model.shift(1)
        rig.model.shift(1)
        rig.rules.answers()
        assertEquals("2026-12-26", rig.page.selectedKey)
    }

    /** Known issue #1718: a day tapped while the arrow's is being answered is the one shown, and its week the one downloaded. */
    @Test fun aDayTappedRightAfterTheArrowIsTheDayShown() = runTest {
        val rig = Rig(this)
        for (monday in listOf("2026-12-21", "2026-12-28")) rig.weeks.of(monday).value = week(monday)
        rig.open()
        rig.rules.holds()
        rig.model.shift(7)
        rig.model.select("2026-12-22")
        rig.rules.answers()
        assertEquals("2026-12-22", rig.page.selectedKey)
        assertTrue("2026-12-22" in rig.needed.last())
    }

    /**
     * My Schedule opened at ten to midnight on Sunday 27 December, [act] done on it, and used again on the Monday morning: the
     * phone slept, so of those hours only a minute or two was waited for.
     */
    private fun TestScope.overnight(operative: Boolean, act: MyScheduleViewModel.() -> Unit = {}): Rig {
        val rig = Rig(this)
        rig.engine.operative = operative
        rig.engine.byTheClock = true
        for (monday in listOf("2026-12-14", "2026-12-21", "2026-12-28")) rig.weeks.of(monday).value = week(monday)
        val opened = testScheduler.currentTime
        var slept = 0L
        rig.open(nowMs = { startMs("2026-12-27") + (23 * 60 + 50) * 60_000L + testScheduler.currentTime - opened + slept })
        assertEquals("2026-12-27", rig.page.selectedKey)
        rig.model.act()
        val shown = rig.page.selectedKey
        advanceTimeBy(5 * 60_000L)
        assertEquals("not midnight yet", shown, rig.page.selectedKey)
        slept = 8 * 60 * 60_000L
        advanceTimeBy(61_000L)
        return rig
    }

    /** Fails without the fix: the page stayed on the Sunday, and "+ Add booking" booked it. */
    @Test fun theManagersPageLeftOpenOnTodayShowsTheNewDay() = runTest {
        val rig = overnight(operative = false)
        assertEquals("2026-12-28", rig.page.selectedKey)
        assertEquals("2026-12-28", rig.page.weekStartKey)
        assertTrue("its week is downloaded", "2026-12-28" in rig.needed.last())
    }

    @Test fun aDayTheManagerChoseStaysOverMidnight() = runTest {
        assertEquals("2026-12-26", overnight(operative = false) { select("2026-12-26") }.page.selectedKey)
    }

    /** The operative's page is a week: the one that held today moves on, also from another of its days; another week stays. */
    @Test fun theOperativesWeekLeftOpenShowsTheNewWeek() = runTest {
        assertEquals("2026-12-28", overnight(operative = true).page.weekStartKey)
        assertEquals("2026-12-28", overnight(operative = true) { select("2026-12-23") }.page.weekStartKey)
        assertEquals("2026-12-14", overnight(operative = true) { shift(-7); shift(-7) }.page.weekStartKey)
    }

    @Test fun whileTheWeeksBookingsAreLoadingThePageSaysSoAndNothingIsShared() = runTest {
        val rig = Rig(this)
        rig.weeks.of("2026-12-21").value = week("2026-12-21", bookings = WeekBookings.Loading)
        rig.open()
        assertTrue(rig.page.bookingsLoading)
        rig.model.addWeekToCalendar("2026-12-21")
        assertEquals("no file and no \"No bookings\"", WeekCalendarUi(), rig.calendar)
        assertEquals(emptyList<JsonObject>(), rig.engine.calendarInputs)

        rig.weeks.of("2026-12-21").value = week("2026-12-21")
        assertFalse(rig.page.bookingsLoading)
        rig.model.addWeekToCalendar("2026-12-21")
        assertEquals(File("week-2026-12-21.ics"), rig.calendar.share)
    }

    @Test fun withNoAnswerForTheDownloadItSaysSoAndAsksAgain() = runTest {
        val rig = Rig(this)
        rig.weeks.of("2026-12-21").value = week("2026-12-21", bookings = WeekBookings.RulesUnavailable)
        rig.open()
        rig.model.addWeekToCalendar("2026-12-21")
        assertEquals(WeekCalendarNotice.RulesUnavailable, rig.calendar.notice)
        assertNull(rig.calendar.share)
        assertEquals(1, rig.weeks.retries)
    }

    /** The weeks wait for the server only while the phone is online: they get the phone's own connection. */
    @Test fun offlineTheButtonWorksAndSaysSomeMayBeMissingBeforeSharing() = runTest {
        val rig = Rig(this)
        rig.weeks.of("2026-12-21").value = week("2026-12-21", bookings = WeekBookings.MayBeMissing)
        rig.open()
        assertSame(rig.connection.isOnline, rig.weeks.online)
        assertFalse(rig.page.bookingsLoading)
        rig.model.addWeekToCalendar("2026-12-21")
        assertNull("not yet", rig.calendar.share)
        assertEquals(WeekCalendarNotice.MayBeMissing(File("week-2026-12-21.ics")), rig.calendar.notice)
        rig.model.calendarShareAnyway()
        assertEquals(File("week-2026-12-21.ics"), rig.calendar.share)
    }

    /** As Daily Overview: "Last updated" for a failed read, and for rows only this phone has saved. */
    @Test fun savedRowsAndFailedReadsShowLastUpdated() = runTest {
        val rig = Rig(this)
        rig.weeks.of("2026-12-21").value = week("2026-12-21")
        rig.open()
        assertFalse(rig.page.offline)
        rig.weeks.of("2026-12-21").value = week("2026-12-21", fromCache = true)
        assertTrue(rig.page.offline)
        rig.weeks.of("2026-12-21").value = week("2026-12-21", failed = 1)
        assertTrue(rig.page.offline)
        // No answer in time, although the rows still on screen had one: sharing would warn, so the page says so too.
        rig.weeks.of("2026-12-21").value = week("2026-12-21", bookings = WeekBookings.MayBeMissing)
        assertTrue(rig.page.offline)
    }

    private companion object {
        fun day(e: JsonElement): LocalDate = LocalDate.parse((e as JsonPrimitive).content)
        fun startMs(dayKey: String): Long = Instant.parse("${dayKey}T00:00:00Z").toEpochMilli()
        fun monday(day: LocalDate): LocalDate = day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    }
}
