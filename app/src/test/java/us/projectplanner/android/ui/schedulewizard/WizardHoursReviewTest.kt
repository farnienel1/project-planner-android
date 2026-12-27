package us.projectplanner.android.ui.schedulewizard

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.RevisedBooking
import us.projectplanner.android.data.ScheduleHoursChoice
import us.projectplanner.android.rulebook.Answered
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.ui.pay.LineHoursSheet
import us.projectplanner.android.ui.booking.EditorMessage

/**
 * The hours sheet as ⚙ on a timesheet's labour line opens it (iOS `TimesheetPayrollLineEditHoursSheet`), with the packed
 * script's recorded answers ([SCHEDULE_WIZARD_ANSWERS]) for 07:30 to 16:00 on Mon 14 Dec 2026.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class WizardHoursReviewTest {
    private val day = "2026-12-14"
    private val recorded = SCHEDULE_WIZARD_ANSWERS + SCHEDULE_WIZARD_HOURS_ANSWERS

    /** The recorded question of [function] for these hours with their break removed, asked for 16:00 to 16:00. */
    private fun sameTimes(function: String): String {
        val hours = """"workStartTime":"07:30","workEndTime":"16:00""""
        return recorded.keys.first { it.startsWith("$function ") && day in it && """$hours,"isBreakRemoved":true,"otMultiplierOverride":null""" in it }
            .replace(hours, """"workStartTime":"16:00","workEndTime":"16:00"""")
    }
    private val sameTimesHours = """{"totalPaidHours":8.5,"standardHours":8.5,"outsideHours":0,"outsideMultiplier":1.5,"workedHours":8.5,"unpaidBreakHours":0,"segments":[{"kind":"standardWindow","clockStart":"07:30","clockEnd":"16:00","baseHours":8.5,"multiplier":1,"paidHours":8.5,"workedHours":8.5}],"standardPartDayHours":8,"overtimePartDayHours":8}"""
    private val answers = recorded + mapOf(
        // What the page shows for 16:00 to 16:00 (node, rulebook 1.167.0).
        sameTimes("payrollHoursResult") to sameTimesHours,
        "payrollMultipliedHours [$sameTimesHours]" to "null",
        sameTimes("bookingHoursBreakdownDays") to "null",
        // `customHoursTimesError(…, { allowOvernight: true })` (node, rulebook 1.167.0).
        """customHoursTimesError ["07:30","16:00",{"allowOvernight":true}]""" to "null",
        """bookingWheelTimes ["07:30","12:00"]""" to """{"start":"07:30","end":"12:00","startMoved":false,"endMoved":false,"midnightFinish":false}""",
        """bookingWheelTimes ["07:40","18:10"]""" to """{"start":"07:45","end":"18:15","startMoved":true,"endMoved":true,"midnightFinish":false}""",
        """customHoursTimesError ["07:40","18:10",{"allowOvernight":true}]""" to "null",
        """customHoursTimesError ["16:00","16:00",{"allowOvernight":true}]""" to "\"Enter a start and a finish time that are different.\"",
    )
    private val policy: JsonObject = answers.keys.first { it.startsWith("unpaidBreakAppliesOnDay ") && day in it }.substringAfter(' ').let { Json.parseToJsonElement(it).jsonArray[0].jsonObject }

    private inner class Recorded : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        private fun answer(key: String): RuleAnswer = if (key.substringBefore(' ') == silent) RuleAnswer.NoAnswer(key) else answers.also { if (key.startsWith("payrollHoursResult ")) figuresAsked += key }[key]?.let { RuleAnswer.Value(Json.parseToJsonElement(it)) } ?: RuleAnswer.NoAnswer(key)
        override suspend fun call(function: String, args: JsonArray, memo: Boolean) = answer("$function $args")
        override suspend fun batch(calls: List<RuleCall>) = calls.map { answer((if (it.constant) "#" else "") + "${it.function} ${it.args}") }
    }

    /** The function the rulebook has no answer for now. */
    private var silent: String? = null

    /** The questions about the hours' figures. */
    private val figuresAsked = mutableListOf<String>()
    private val priced = mutableListOf<ScheduleHoursChoice>()
    private val saved = mutableListOf<ScheduleHoursChoice>()
    private val closed = mutableListOf<ScheduleHoursChoice?>()

    /** The booking with these times as custom hours, as a save with changed times leaves it. */
    private fun custom(typed: ScheduleHoursChoice): JsonObject =
        Json.parseToJsonElement("""{"timeSlot":"CUSTOM_HOURS","workStartTime":"${typed.start}","workEndTime":"${typed.end}","isBreakRemoved":${typed.breakRemoved}}""").jsonObject

    private fun CoroutineScope.sheet(
        overtimeLine: Boolean = false, breakRemoved: Boolean = true, amount: Answered<String>? = Answered("£255.00"), times: Pair<String, String> = "07:30" to "16:00", hours: (ScheduleHoursChoice) -> JsonObject = ::custom, save: suspend (ScheduleHoursChoice) -> String? = { null }, asked: Flow<Unit>? = null,
    ) = WizardHoursSheet(
        Recorded(), "Europe/London", this,
        WizardHoursSheetInput(
            listOf(day), mapOf(day to policy), policy, JsonObject(emptyMap()), emptyList(), "CUSTOM_HOURS", "07:30" to "16:00",
            initial = ScheduleHoursChoice("CUSTOM_HOURS", times.first, times.second, breakRemoved = breakRemoved, rate = null), personName = null,
            review = HoursReview("Mon 14 Dec · J-1", "Saving changes the booking itself.", overtimeLine, revised = { priced += it; amount?.let { a -> Answered(a.value?.let { text -> RevisedBooking(text, hours(it)) }) } }, save = { saved += it; save(it) }),
        ),
        asked,
    ) { closed += it }

    private suspend fun WizardHoursSheet.shown() = ui.first { !it.loading }

    @Test fun aStandardLineShowsItsBreakAndWhatTheBookingWouldPay() = runTest(UnconfinedTestDispatcher()) {
        val ui = backgroundScope.sheet().shown()
        assertEquals(listOf("Mon 14 Dec · J-1", "Saving changes the booking itself.", "£255.00", null, false), ui.review!!.run { listOf(subtitle, note, amount, refusal, saving) })
        assertNull("not a new booking", ui.create)
        assertNull("the button says Save to booking, with no hours", ui.saveLabel)
        assertNotNull(ui.breakCard)
        assertNull("its rate is the overtime line's to change", ui.rateCard)
        assertEquals(ScheduleHoursChoice("CUSTOM_HOURS", "07:30", "16:00", breakRemoved = true, rate = null), priced.last())
    }

    @Test fun anOvertimeLineShowsItsRateAndNoBreak() = runTest(UnconfinedTestDispatcher()) {
        val ui = backgroundScope.sheet(overtimeLine = true).shown()
        assertNull(ui.breakCard)
        assertNotNull(ui.rateCard)
    }

    /** A booking of 07:40 to 18:10 is shown, counted and saved as that; only its wheels stand on 07:45 and 18:15. */
    @Test fun timesOffTheQuarterHourStayAsTheyAre() = runTest(UnconfinedTestDispatcher()) {
        val sheet = backgroundScope.sheet(overtimeLine = true, times = "07:40" to "18:10")
        // The figures for these times are not recorded here, so the sheet says so, with the times in place.
        val ui = sheet.shown()
        assertEquals("07:40" to "18:10", ui.startText to ui.endText)
        assertEquals(7 * 60 + 45 to 18 * 60 + 15, ui.startMinutes to ui.endMinutes)
        assertTrue("$figuresAsked", figuresAsked.isNotEmpty() && figuresAsked.all { """"workStartTime":"07:40","workEndTime":"18:10"""" in it })
        sheet.save()
        advanceUntilIdle()
        assertEquals("07:40" to "18:10", saved.single().let { it.start to it.end })
    }

    /** A Morning nobody changed stays one, so its figures are the Morning's (4h), not 07:30 to 12:00 as custom hours (4.5h). */
    @Test fun aHalfDayIsCountedByItsSlotUntilItsTimesChange() = runTest(UnconfinedTestDispatcher()) {
        val morning = Json.parseToJsonElement("""{"timeSlot":"AM","workStartTime":null,"workEndTime":null,"isBreakRemoved":false}""").jsonObject
        val sheet = backgroundScope.sheet(times = "07:30" to "12:00", breakRemoved = false, hours = { if (it.end == "12:00") morning else custom(it) })
        sheet.shown()
        assertTrue("$figuresAsked", figuresAsked.isNotEmpty() && figuresAsked.all { """"timeSlot":"AM","workStartTime":null,"workEndTime":null,"isBreakRemoved":false""" in it })
        figuresAsked.clear()
        sheet.setEnd(13 * 60)
        advanceUntilIdle()
        assertTrue("$figuresAsked", figuresAsked.isNotEmpty() && figuresAsked.all { """"timeSlot":"CUSTOM_HOURS","workStartTime":"07:30","workEndTime":"13:00"""" in it })
    }

    @Test fun hoursThatCannotBeSavedShowNoAmount() = runTest(UnconfinedTestDispatcher()) {
        assertNull(backgroundScope.sheet(amount = Answered(null)).shown().review!!.amount)
        assertTrue("no rulebook answer", backgroundScope.sheet(amount = null).shown().rulesUnavailable)
    }

    /** Try again under "Couldn't load the rules": asked for once more, whether it is what the sheet opens with or one of its figures. */
    @Test fun tryAgainAsksOnceMoreForWhatHadNoAnswer() = runTest(UnconfinedTestDispatcher()) {
        for (function in listOf("unpaidBreakAppliesOnDay", "payrollHoursResult")) {
            val asks = MutableSharedFlow<Unit>()
            silent = function
            val sheet = backgroundScope.sheet(asked = asks)
            assertTrue(function, sheet.shown().rulesUnavailable)
            silent = null
            asks.emit(Unit)
            advanceUntilIdle()
            assertEquals(function, listOf(false, "07:30", "16:00"), sheet.ui.value.run { listOf(rulesUnavailable, startText, endText) })
        }
    }

    /** Closed while the rules were missing, it went on asking for its figures at each Try again until the page went. */
    @Test fun aClosedSheetHearsNoTryAgain() = runTest(UnconfinedTestDispatcher()) {
        for (function in listOf("unpaidBreakAppliesOnDay", "payrollHoursResult")) {
            val asks = MutableSharedFlow<Unit>()
            silent = function
            val sheet = backgroundScope.sheet(asked = asks)
            assertTrue(function, sheet.shown().rulesUnavailable)
            sheet.cancel()
            silent = null
            priced.clear()
            asks.emit(Unit)
            advanceUntilIdle()
            assertEquals(function, emptyList<ScheduleHoursChoice>(), priced)
            assertEquals(function, 0, asks.subscriptionCount.value)
        }
    }

    /** Edit Hours that goes with its timesheet's page is closed as by Cancel: it hears no Try again of the pages after it. */
    @Test fun theHoursSheetOfAClosedTimesheetHearsNoTryAgain() = runTest(UnconfinedTestDispatcher()) {
        val asks = MutableSharedFlow<Unit>()
        val held = LineHoursSheet("t1", backgroundScope.sheet(asked = asks))
        held.sheet.shown()
        held.pagesClosed(setOf("t2"))
        assertTrue("another sheet's page", asks.subscriptionCount.value > 0 && closed.isEmpty())
        held.pagesClosed(setOf("t1"))
        advanceUntilIdle()
        assertEquals(0, asks.subscriptionCount.value)
        assertEquals(listOf<ScheduleHoursChoice?>(null), closed)
    }

    @Test fun aRefusedSaveKeepsTheSheetOpenAndSaysWhy() = runTest(UnconfinedTestDispatcher()) {
        var answer: String? = "You can't change this booking from the timesheet."
        val sheet = backgroundScope.sheet(save = { answer })
        sheet.shown()
        sheet.save()
        advanceUntilIdle()
        assertEquals(answer, sheet.ui.value.review!!.refusal)
        assertTrue(closed.isEmpty())
        sheet.closeRefusal()
        assertNull(sheet.ui.value.review!!.refusal)

        answer = null
        sheet.save()
        advanceUntilIdle()
        assertEquals(List(2) { ScheduleHoursChoice("CUSTOM_HOURS", "07:30", "16:00", breakRemoved = true, rate = null) }, saved)
        assertEquals(saved.last(), closed.single())
    }

    /** Known issue #1210: Edit Hours goes with its own sheet's page, not with another's, and not while it is being saved. */
    @Test fun theHoursSheetGoesWithItsOwnTimesheet() = runTest(UnconfinedTestDispatcher()) {
        val answer = CompletableDeferred<String?>()
        val held = LineHoursSheet("t1", backgroundScope.sheet(save = { answer.await() }))
        held.sheet.shown()
        assertEquals(held, held.afterClosing(setOf("t2")))
        assertNull(held.afterClosing(setOf("t1")))
        held.sheet.save()
        assertTrue(held.saving)
        assertEquals("its answer is still to come", held, held.afterClosing(setOf("t1")))
        answer.complete("No.")
        assertNull(held.afterClosing(setOf("t1")))
    }

    /** The page goes at the very moment of Save, before the sheet is drawn as saving: it stays for its answer, and the refusal is there to read. */
    @Test fun savingIsKnownBeforeTheSheetIsDrawnAgain() = runTest {
        val answer = CompletableDeferred<String?>()
        val held = LineHoursSheet("t1", backgroundScope.sheet(save = { answer.await() }))
        held.sheet.shown()
        held.sheet.save()
        assertTrue(held.saving)
        held.pagesClosed(setOf("t1"))
        assertTrue("not dropped", closed.isEmpty())
        answer.complete("No.")
        assertEquals("No.", held.sheet.ui.first { it.review?.refusal != null }.review!!.refusal)
    }

    @Test fun timesTheRulebookRefusesAreNotSaved() = runTest(UnconfinedTestDispatcher()) {
        val sheet = backgroundScope.sheet()
        sheet.shown()
        sheet.setStart(16 * 60)
        sheet.save()
        advanceUntilIdle()
        assertEquals(EditorMessage.Text("Enter a start and a finish time that are different."), sheet.ui.value.error)
        assertTrue(saved.isEmpty() && closed.isEmpty())
        sheet.cancel()
        assertEquals(listOf<ScheduleHoursChoice?>(null), closed)
    }
}
