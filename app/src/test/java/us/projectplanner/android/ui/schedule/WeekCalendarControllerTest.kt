package us.projectplanner.android.ui.schedule

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import us.projectplanner.android.data.MyScheduleState
import us.projectplanner.android.data.WeekBookings
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import java.io.File

/**
 * "Add this week to Calendar": what one press shares or says, and the file on disk ([WeekCalendarController],
 * [WeekCalendarFiles]). The rule's own answers for real weeks are core/data `WeekCalendarTest`'s.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class WeekCalendarControllerTest {
    @get:Rule val folder = TemporaryFolder()

    /** The rulebook's text: CRLF lines and letters outside ASCII, which the file must keep. */
    private val ics = "BEGIN:VCALENDAR\r\nX-WR-CALNAME:Acmé – My Schedule\r\nEND:VCALENDAR\r\n"

    private inner class Canned(val events: String = """{"events":[{"id":"b1"}],"leftOut":[],"leftOutMessage":""}""", val text: String = ics) : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = when (function) {
            "scheduleCalendarEvents" -> if (events.isEmpty()) RuleAnswer.NoAnswer("no answer") else RuleAnswer.Value(Json.parseToJsonElement(events))
            "scheduleCalendarName" -> RuleAnswer.Value(Json.parseToJsonElement("\"Acmé – My Schedule\""))
            "scheduleCalendarIcs" -> RuleAnswer.Value(kotlinx.serialization.json.JsonPrimitive(text))
            "scheduleCalendarFileName" -> RuleAnswer.Value(Json.parseToJsonElement("\"my-schedule-2026-12-21.ics\""))
            "SCHEDULE_CALENDAR_COPY" -> RuleAnswer.Value(Json.parseToJsonElement("""{"button":"Add this week to Calendar","noBookings":"No bookings this week to add."}"""))
            else -> RuleAnswer.NoAnswer("not canned: $function")
        }
        override suspend fun batch(calls: List<RuleCall>) = calls.map { call(it.function, it.args, false) }
    }

    private val week = MyScheduleState.Ready("2026-12-24", "2026-12-21", "2026-12-27", emptyList(), emptyMap(), emptyMap(), fromCache = false, failedSources = 0, bookings = WeekBookings.Arrived)

    private fun TestScope.press(engine: RulebookEngine = Canned(), writer: WeekCalendarWriter = WeekCalendarWriter { name, _ -> File(name) }) =
        WeekCalendarController(engine, this, writer).also {
            it.export(week, "Acmé", "Europe/London")
            advanceUntilIdle()
        }

    @Test fun aWeekIsSharedOnceUnderTheRulebooksName() = runTest {
        val written = mutableListOf<Pair<String, String>>()
        val c = press(writer = { name, text -> written += name to text; File(name) })
        assertEquals(listOf("my-schedule-2026-12-21.ics" to ics), written)
        assertEquals(WeekCalendarUi(share = File("my-schedule-2026-12-21.ics")), c.ui.value)
        c.shared()
        assertEquals(WeekCalendarUi(sheetOpen = true), c.ui.value)
        c.pageBack()
        assertEquals(WeekCalendarUi(), c.ui.value)
    }

    @Test fun aBookingLeftOutIsSaidAsWellAsTheShare() = runTest {
        val c = press(Canned("""{"events":[{"id":"b1"}],"leftOutMessage":"1 booking was left out"}"""))
        assertEquals(File("my-schedule-2026-12-21.ics"), c.ui.value.share)
        // Still there once the share sheet has the file, until OK.
        c.shared()
        assertEquals(WeekCalendarNotice.Message("1 booking was left out"), c.ui.value.notice)
        c.noticeShown()
        assertNull(c.ui.value.notice)
    }

    @Test fun anEmptyWeekSaysSoAndSharesNothing() = runTest {
        val c = press(Canned("""{"events":[],"leftOutMessage":""}""", text = ""), writer = { _, _ -> error("no file for an empty week") })
        assertEquals(WeekCalendarUi(notice = WeekCalendarNotice.Message("No bookings this week to add.")), c.ui.value)
    }

    @Test fun withNoAnswerNothingIsShared() = runTest {
        val c = press(Canned(events = ""), writer = { _, _ -> error("no file without the rules") })
        assertEquals(WeekCalendarUi(notice = WeekCalendarNotice.RulesUnavailable), c.ui.value)
    }

    @Test fun aFileThatCannotBeWrittenSaysSo() = runTest {
        assertEquals(WeekCalendarUi(notice = WeekCalendarNotice.Failed), press(writer = { _, _ -> null }).ui.value)
    }

    @Test fun aSecondPressWhileItIsMadeDoesNothing() = runTest {
        val gate = CompletableDeferred<Unit>()
        var writes = 0
        val c = press(writer = { name, _ -> writes++; gate.await(); File(name) })
        assertTrue(c.ui.value.preparing)
        c.export(week, "Acmé", "Europe/London")
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(1, writes)
        assertEquals(File("my-schedule-2026-12-21.ics"), c.ui.value.share)
    }

    /** The file is ready before the share sheet has covered the page: a quick second press must not open a second one. */
    @Test fun aSecondPressBeforeThePageIsBackSharesNothing() = runTest {
        var writes = 0
        val c = press(writer = { name, _ -> writes++; File(name) })
        fun pressAgain() { c.export(week, "Acmé", "Europe/London"); advanceUntilIdle() }
        pressAgain()
        c.shared()
        pressAgain()
        assertEquals(1, writes)
        assertNull(c.ui.value.share)
        c.pageBack()
        pressAgain()
        assertEquals("back on the page it works again", 2, writes)
    }

    @Test fun aWeekWhoseBookingsAreStillLoadingSharesAndSaysNothing() = runTest {
        val c = WeekCalendarController(Canned(), this, { _, _ -> error("no file yet") })
        c.export(week.copy(bookings = WeekBookings.Loading), "Acmé", "Europe/London")
        advanceUntilIdle()
        assertEquals(WeekCalendarUi(), c.ui.value)
    }

    private fun TestScope.pressWithSomeMissing(engine: RulebookEngine) = WeekCalendarController(engine, this, { name, _ -> File(name) }).also {
        it.export(week.copy(bookings = WeekBookings.MayBeMissing), "Acmé", "Europe/London")
        advanceUntilIdle()
    }

    /** Offline or after a failed read: said first, and shared only on "Share". */
    @Test fun aWeekThatMayMissBookingsIsSharedOnlyAfterThePersonSaysSo() = runTest {
        val file = File("my-schedule-2026-12-21.ics")
        val c = pressWithSomeMissing(Canned("{\"events\":[{\"id\":\"b1\"}],\"leftOutMessage\":\"1 booking was left out\"}"))
        assertEquals(WeekCalendarUi(notice = WeekCalendarNotice.MayBeMissing(file, "1 booking was left out")), c.ui.value)
        assertTrue("a press under the message does nothing", c.ui.value.busy)
        c.shareAnyway()
        assertEquals(WeekCalendarUi(share = file), c.ui.value)

        val cancelled = pressWithSomeMissing(Canned())
        cancelled.noticeShown()
        assertEquals(WeekCalendarUi(), cancelled.ui.value)
        cancelled.shareAnyway()
        assertEquals("nothing left to share", WeekCalendarUi(), cancelled.ui.value)
    }

    @Test fun anEmptyWeekThatMayMissBookingsIsNeverCalledEmpty() = runTest {
        val c = pressWithSomeMissing(Canned("{\"events\":[],\"leftOutMessage\":\"\"}", text = ""))
        assertEquals(WeekCalendarUi(notice = WeekCalendarNotice.MayBeMissing(null)), c.ui.value)
    }

    @Test fun aNewVisitSharesNothingOfTheLastOne() = runTest {
        val gate = CompletableDeferred<Unit>()
        val c = press(writer = { name, _ -> gate.await(); File(name) })
        c.reset()
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(WeekCalendarUi(), c.ui.value)
    }

    @Test fun theFileHoldsTheRulebooksTextByteForByte() = runTest {
        val file = WeekCalendarFiles { folder.root }.write("my-schedule-2026-12-21.ics", ics)!!
        assertEquals("my-schedule-2026-12-21.ics", file.name)
        assertArrayEquals(ics.toByteArray(Charsets.UTF_8), file.readBytes())
        // Its own folder each time, so a later week never changes a file still being shared.
        assertTrue(WeekCalendarFiles { folder.root }.write(file.name, ics)!!.parentFile != file.parentFile)
    }

    @Test fun aFolderThatCannotBeMadeGivesNoFile() = runTest {
        val notAFolder = folder.newFile("taken")
        assertNull(WeekCalendarFiles { notAFolder }.write("my-schedule-2026-12-21.ics", ics))
    }
}
