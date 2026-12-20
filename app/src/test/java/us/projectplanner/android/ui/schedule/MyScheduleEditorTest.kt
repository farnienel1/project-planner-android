package us.projectplanner.android.ui.schedule

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.BookingAccess
import us.projectplanner.android.data.EditableBooking
import us.projectplanner.android.data.MyScheduleData
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.ui.booking.BookingEditRequest
import us.projectplanner.android.ui.booking.BookingEditOptions
import us.projectplanner.android.ui.booking.BookingEditRouting
import us.projectplanner.android.ui.booking.BookingEditTarget
import us.projectplanner.android.ui.booking.BookingEditorController
import us.projectplanner.android.ui.booking.RateOption

/**
 * My Schedule's Edit booking (wave 3 slice 3 part C3): the options iOS `MyScheduleView` passes, and the editor with
 * them, against canned rulebook answers. `booking-editor-canned.json` (Daily Overview's, 1.122.2) and
 * `my-schedule-edit-canned.json` (`overtimeRateControl`, `timesheetChangeDayLabel`) were both produced by running the
 * packed `canonical-business.js` 1.122.2 with node. Nothing here works a figure out.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MyScheduleEditorTest {
    private fun resource(name: String): JsonObject = Json.parseToJsonElement(javaClass.getResource(name)!!.readText()).jsonObject

    private val canned = resource("/booking-editor-canned.json")
    private val mine = resource("/my-schedule-edit-canned.json")

    private fun section(name: String) = canned[name]!!
    private fun byKey(name: String, key: String): JsonElement = section(name).jsonObject[key] ?: JsonNull

    /** The functions asked, in order. */
    private val asked = mutableListOf<String>()

    /** The functions in each engine trip (one `call`, or one `batch` of many calls), in order. */
    private val trips = mutableListOf<List<String>>()

    private inner class Canned : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
            trips += listOf(function)
            return answer(function, args)
        }
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> {
            trips += calls.map { it.function }
            return calls.map { answer(it.function, it.args) }
        }

        private fun text(e: JsonElement?) = (e as? JsonPrimitive)?.content
        private fun day(args: JsonArray, index: Int): String = when (val e = args[index]) {
            is JsonArray -> text(e.first())!!
            else -> text(e)!!
        }

        private fun answer(function: String, args: JsonArray): RuleAnswer {
            asked += function
            val value: JsonElement = when (function) {
                "parseBookingDocument" -> byKey("parse", text(args[0])!!.removePrefix("b-"))
                "isWeekendDayKey" -> byKey("weekendDay", day(args, 0))
                "allowedTimeSlotsOnDay" -> byKey("allowed", day(args, 0))
                "namedSlotKind" -> byKey("kind", text(args[0])!!)
                "BOOKING_TIME_SLOTS" -> section("slots")
                "unpaidBreakAppliesOnDay" -> byKey("breakApplies", day(args, 1))
                "bookingBreakText" -> byKey("breakText", day(args, 1))
                "payrollBreakOnDay" -> byKey("dayBreak", day(args, 1))
                "weekendBookingNotes" -> byKey("notes", day(args, 1))
                "customHoursPrefillForDays" -> byKey("prefill", day(args, 1))
                // `bookingWheelTimes` / `bookingOnSiteHours` (1.127.0, P212 / P211), per times asked (the canned `wheel` /
                // `onSite`; checked against the engine by core:rulebook `BookingWizardHoursRulesTest`).
                "bookingWheelTimes" -> byKey("wheel", "${text(args[0])}|${text(args[1])}")
                "bookingOnSiteHours" -> byKey("onSite", "${text(args[0])}|${text(args[1])}")
                "halfDayWindows" -> section("windows")
                "formatClockMinutes" -> byKey("clock", text(args[0])!!)
                "payrollHoursResult" -> section("result")
                "payrollMultipliedHours" -> section("multiplied")
                "bookingHoursCountText" -> section("count")
                "saveHoursLabel" -> section("save")
                "bookingHoursTiles" -> section("tiles")
                "bookingBreakDeductionText" -> section("deduction")
                "bookingHoursBreakdownDays" -> section("breakdown")
                "customHoursBreakWarning" -> {
                    val b = args[2].jsonObject
                    byKey("warn", "${text(b["workStartTime"])}-${text(b["workEndTime"])}-${text(b["isBreakRemoved"])}")
                }
                // `customHoursBookingFields` (1.125.0, P196), per times asked (the canned `customFields`, node like the rest).
                "customHoursBookingFields" -> {
                    val b = args[0].jsonObject
                    byKey("customFields", "${text(b["startTime"])}-${text(b["endTime"])}-${text(b["isBreakRemoved"])}")
                }
                "overtimeRateCreateControl" -> section("createControl")
                "overtimeMultiplierMoveFields" -> section("moveKeep")
                "overtimeRateControl" -> mine["rateControl"]!!
                // Every eighth of an hour from 0 to 24, as the packed script answers it (the canned `overviewHours`).
                "formatOverviewHours" -> section("overviewHours").jsonObject.entries
                    .firstOrNull { it.key.toDouble() == (args[0] as JsonPrimitive).content.toDouble() }?.value ?: JsonNull
                else -> return RuleAnswer.NoAnswer("not canned: $function")
            }
            return RuleAnswer.Value(value)
        }
    }

    private val requests = mutableListOf<BookingEditRequest?>()
    private val scopes = mutableListOf<CoroutineScope>()

    @After fun closeEditors() = scopes.forEach { it.cancel() }

    private val dayLabel: String get() = (mine["dayLabel"]!!.jsonObject[WEDNESDAY] as JsonPrimitive).content

    private fun booking(doc: String, collection: String = BookingCollection.LABOUR) =
        EditableBooking(collection, "b-$doc", byKey("docs", doc).jsonObject)

    private fun target(doc: String, collection: String = BookingCollection.LABOUR, name: String? = "Ollie Op", place: String = "J100 High St") =
        MyScheduleEditing.target(
            booking = booking(doc, collection),
            access = BookingAccess(JsonObject(emptyMap()), null, emptyList()),
            dayKey = WEDNESDAY,
            personName = name,
            place = place,
            dayLabel = if (collection == BookingCollection.LABOUR) null else dayLabel,
            policy = section("policy").jsonObject,
            organization = JsonObject(mapOf("payrollTimePolicy" to JsonObject(emptyMap()))),
            canDelete = true,
        )

    private fun TestScope.editor(target: BookingEditTarget): BookingEditorController {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        scopes += scope
        return BookingEditorController(Canned(), target, ZONE, scope) { requests += it }
    }

    // MARK: - The options iOS MyScheduleView passes (no rulebook call)

    @Test fun aLabourRowShowsItsPlaceWithNoDateAndAllowsTheRate() {
        val t = target("custom")
        assertEquals("J100 High St", t.subtitle)
        assertEquals("Ollie Op", t.personName)
        assertEquals("OO", t.initials)
        assertFalse(t.options.showsSlotChips)
        assertTrue(t.options.showsRate)
    }

    @Test fun aLabourRowWithNoJobSaysProjectBooking() {
        assertEquals(MyScheduleData.PROJECT_BOOKING, target("custom", place = MyScheduleData.PROJECT_BOOKING).subtitle)
    }

    @Test fun aManagerScheduleRowShowsTheRulebooksDayAndHasNoRate() {
        val t = target("custom", collection = BookingCollection.MANAGER_SCHEDULE, name = "Mia Man", place = "Office")
        assertEquals("Wed 9 Dec · Office", t.subtitle)
        assertEquals("MM", t.initials)
        assertFalse(t.options.showsSlotChips)
        assertFalse(t.options.showsRate)
    }

    @Test fun noNameFoundShowsBooking() {
        val t = target("custom", name = null)
        assertEquals("Booking", t.personName)
        assertEquals("BO", t.initials)
        assertEquals("?", MyScheduleEditing.initials("  "))
        assertEquals("AB", MyScheduleEditing.initials("ann  bell  cole"))
    }

    @Test fun aDeleteCarriesTheStoredSlotAndTimes() {
        val b = booking("am")
        val summary = MyScheduleEditing.deleteSummary(b, WEDNESDAY, "J100 High St")
        assertEquals(WEDNESDAY, summary.dayKey)
        assertEquals("J100 High St", summary.place)
        assertEquals((b.stored["timeSlot"] as JsonPrimitive).content, summary.timeSlot)
    }

    // MARK: - The editor with those options

    /** `allowedTimeSlotsOnDay` on a Wednesday offers Full day; My Schedule still shows no chip row, as iOS. */
    @Test fun noChipsAndAPickedSlotIsIgnored() = runTest {
        val c = editor(target("am"))
        advanceUntilIdle()
        val before = c.ui.value
        assertEquals(emptyList<String>(), before.slotChips)
        c.selectSlot(BookingEditRouting.FULL_DAY)
        advanceUntilIdle()
        assertEquals(before.selectedSlot, c.ui.value.selectedSlot)
        assertEquals(before.startText to before.endText, c.ui.value.startText to c.ui.value.endText)
    }

    /**
     * Chips off (`BookingEditOptions.showsSlotChips` false): a stored AM booking opens as Custom on the rulebook's AM window
     * (`halfDayWindows.am`, 07:30–12:00), and an untouched Save sends nothing (the stored slot stays AM).
     */
    @Test fun aStoredAmOpensAsCustomOnItsTimesAndAnUntouchedSaveSendsNothing() = runTest {
        val c = editor(target("am"))
        advanceUntilIdle()
        val ui = c.ui.value
        assertEquals(BookingEditRouting.CUSTOM, ui.selectedSlot)
        assertEquals("07:30" to "12:00", ui.startText to ui.endText)
        c.save()
        advanceUntilIdle()
        assertEquals(JsonObject(emptyMap()), (requests.single() as BookingEditRequest.Save).next)
    }

    @Test fun aLabourBookingShowsTheRulebooksRateCard() = runTest {
        val c = editor(target("custom"))
        advanceUntilIdle()
        assertNotNull(c.ui.value.rateCard)
        assertTrue("overtimeRateControl" in asked)
    }

    @Test fun withoutTheRateOptionThereIsNoRateCardAndTheRuleIsNotAsked() = runTest {
        val c = editor(target("custom").copy(options = BookingEditOptions(showsSlotChips = false, showsRate = false)))
        advanceUntilIdle()
        assertNull(c.ui.value.rateCard)
        c.openRateSheet()
        c.pickRate(2.0)
        advanceUntilIdle()
        assertNull(c.ui.value.rateSheet)
        assertFalse("overtimeRateControl" in asked)
        // Untouched: nothing is sent, the stored rate kept.
        c.save()
        advanceUntilIdle()
        val save = requests.single() as BookingEditRequest.Save
        assertEquals(JsonObject(emptyMap()), save.next)
        assertEquals(null, save.rate)
    }

    /**
     * One build of the editor with the rate sheet open (nine rate steps from `overtimeRateControl`): every hour text is
     * one `formatOverviewHours` trip, and the booking's figures plus each rate's are one `payrollHoursResult` trip and one
     * `payrollMultipliedHours` trip. Before, this build took 61 trips (32 for the hour texts, 22 for the figures).
     */
    @Test fun aBuildAsksItsHourTextsAndFiguresInOneTripEach() = runTest {
        val c = editor(target("custom"))
        advanceUntilIdle()
        trips.clear()
        c.openRateSheet()
        advanceUntilIdle()
        val sheet = c.ui.value.rateSheet!!
        assertEquals(9, sheet.custom.size)
        // The texts are still each figure's own answer (canned `overviewHours`): titles, overtime and paid hours.
        assertEquals(RateOption(null, "1.5", "1.25", "1.88"), sheet.organization)
        assertEquals(RateOption(3.0, "3", "1.25", "1.88"), sheet.custom.last())
        assertEquals("1.25", sheet.overtimeClockHours)
        // `bookingOnSiteHours` (1.127.0, P211) for the wheels' 09:15–17:15 (stored 09:10–17:20, `bookingWheelTimes`).
        assertEquals("8h on site", c.ui.value.glance?.onSiteHours)
        assertEquals(1, trips.count { "formatOverviewHours" in it })
        assertEquals(1, trips.count { "payrollHoursResult" in it })
        assertEquals(1, trips.count { "payrollMultipliedHours" in it })
        // The booking itself, then the organisation rate (no override) and each of the nine steps.
        assertEquals(11, trips.single { "payrollHoursResult" in it }.size)
        // overtimeRateControl, the two figure trips, the hour texts, count, tiles, the on-site line, save label, break
        // caption, the sheet's total and the breakdown.
        assertEquals(11, trips.size)
    }

    @Test fun onlyTheBreakIsSentWhenOnlyTheBreakMoved() = runTest {
        val c = editor(target("custom").copy(options = BookingEditOptions(showsSlotChips = false, showsRate = false)))
        advanceUntilIdle()
        c.setBreak(false)
        c.save()
        advanceUntilIdle()
        assertEquals(JsonObject(mapOf("isBreakRemoved" to JsonPrimitive(true))), (requests.single() as BookingEditRequest.Save).next)
    }

    private companion object {
        const val ZONE = "Europe/London"
        const val WEDNESDAY = "2026-12-09"
    }
}
