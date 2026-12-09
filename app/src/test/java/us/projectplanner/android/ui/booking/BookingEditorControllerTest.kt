package us.projectplanner.android.ui.booking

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
import org.junit.Test
import us.projectplanner.android.data.BookingAccess
import us.projectplanner.android.data.EditableBooking
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

/**
 * Edit booking's controller against canned rulebook answers. Every answer in `booking-editor-canned.json` was produced by
 * running the packed `canonical-business.js` 1.122.2 with node (default working hours, Europe/London; Wednesday
 * 2026-12-09 and Saturday 2026-12-12). Answers that depend on the times asked (`customHoursBreakWarning`) are canned per
 * times; the figures (`payrollHoursResult` and the texts) are one Wednesday 09:00–17:15 answer, as no test reads them.
 * Nothing here works a figure out. The real engine is tested on the emulator
 * (`BookingEditRulesTest`).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BookingEditorControllerTest {
    private val canned: JsonObject =
        Json.parseToJsonElement(javaClass.getResource("/booking-editor-canned.json")!!.readText()).jsonObject

    private fun section(name: String) = canned[name]!!
    private fun byKey(name: String, key: String): JsonElement = section(name).jsonObject[key] ?: JsonNull

    /** Answers by function name, and by the day or word asked where the answer depends on it. */
    private inner class Canned : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = answer(function, args)
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { answer(it.function, it.args) }

        private fun text(e: JsonElement?) = (e as? JsonPrimitive)?.content
        private fun day(args: JsonArray, index: Int): String = when (val e = args[index]) {
            is JsonArray -> text(e.first())!!
            else -> text(e)!!
        }

        private fun answer(function: String, args: JsonArray): RuleAnswer {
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
                "overtimeRateCreateControl" -> section("createControl")
                "overtimeMultiplierMoveFields" -> section("moveKeep")
                else -> return RuleAnswer.NoAnswer("not canned: $function")
            }
            return RuleAnswer.Value(value)
        }
    }

    private val requests = mutableListOf<BookingEditRequest?>()
    private val scopes = mutableListOf<CoroutineScope>()

    @After fun closeEditors() = scopes.forEach { it.cancel() }

    private fun TestScope.editor(doc: String, dayKey: String = WEDNESDAY, canDelete: Boolean = true): BookingEditorController {
        val stored = byKey("docs", doc).jsonObject
        val target = BookingEditTarget(
            booking = EditableBooking(BookingCollection.LABOUR, "b-$doc", stored),
            access = BookingAccess(JsonObject(emptyMap()), null, emptyList()),
            dayKey = dayKey,
            personName = "Ollie Op",
            initials = "OO",
            subtitle = "Wed 9 Dec · J100 High St",
            place = "J100 High St",
            policy = section("policy").jsonObject,
            organization = JsonObject(mapOf("payrollTimePolicy" to JsonObject(emptyMap()))),
            canDelete = canDelete,
        )
        // On the test's scheduler, so `advanceUntilIdle` runs the editor's work (a `backgroundScope` would not be run).
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        scopes += scope
        return BookingEditorController(Canned(), target, ZONE, scope) { requests += it }
    }

    // MARK: - Slot offering (exactly the rulebook's list, plus Custom)

    @Test fun theChipsAreTheRulebooksSlotsThenCustom() = runTest {
        val c = editor("custom")
        advanceUntilIdle()
        // `allowedTimeSlotsOnDay` on a Wednesday: ["FULL DAY", "CUSTOM"].
        assertEquals(listOf(BookingEditRouting.FULL_DAY, BookingEditRouting.CUSTOM), c.ui.value.slotChips)
        assertEquals(BookingEditRouting.CUSTOM, c.ui.value.selectedSlot)
    }

    @Test fun onASaturdayOnlyCustomIsOffered() = runTest {
        val c = editor("custom", dayKey = SATURDAY)
        advanceUntilIdle()
        assertEquals(listOf(BookingEditRouting.CUSTOM), c.ui.value.slotChips)
    }

    /** Known issue #58: a stored AM on a day the rulebook does not offer AM opens as Custom (iOS adds the AM chip in Swift). */
    @Test fun aStoredSlotTheRulebookDoesNotOfferOpensAsCustom() = runTest {
        val c = editor("am")
        advanceUntilIdle()
        val ui = c.ui.value
        assertEquals(listOf(BookingEditRouting.FULL_DAY, BookingEditRouting.CUSTOM), ui.slotChips)
        assertEquals(BookingEditRouting.CUSTOM, ui.selectedSlot)
        // No stored times: `customHoursPrefillForDays` for the Wednesday (07:30–16:00).
        assertEquals("07:30" to "16:00", ui.startText to ui.endText)

        // Saved untouched: the rulebook's unpaid-break warning first (`customHoursBreakWarning`), then, keeping the break,
        // nothing about the slot, times or break is sent.
        c.save()
        advanceUntilIdle()
        assertEquals(true, c.ui.value.breakWarning != null)
        assertEquals(emptyList<BookingEditRequest?>(), requests)
        c.keepBreak()
        advanceUntilIdle()
        val save = requests.single() as BookingEditRequest.Save
        assertEquals(JsonObject(emptyMap()), save.next)
    }

    // MARK: - Untouched times are never re-saved

    @Test fun onlyTheBreakIsSentWhenOnlyTheBreakMoved() = runTest {
        // Stored 09:10–17:20: the wheels hold quarter hours, so they open on 08:00–16:30 (iOS `clampToQuarterHour`).
        val c = editor("custom")
        advanceUntilIdle()
        assertEquals("08:00" to "16:30", c.ui.value.startText to c.ui.value.endText)
        c.setBreak(false)
        c.save()
        advanceUntilIdle()
        val save = requests.single() as BookingEditRequest.Save
        assertEquals(JsonObject(mapOf("isBreakRemoved" to JsonPrimitive(true))), save.next)
        // The rate was not touched: `overtimeMultiplierMoveFields` answered keep.
        assertEquals(null, save.rate)
    }

    // MARK: - Delete once

    @Test fun aSecondConfirmDoesNotDeleteTwice() = runTest {
        val c = editor("custom", canDelete = true)
        advanceUntilIdle()
        c.requestDelete()
        c.confirmDelete()
        c.confirmDelete()
        c.cancel()
        c.save()
        advanceUntilIdle()
        assertEquals(listOf<BookingEditRequest?>(BookingEditRequest.Delete), requests)
    }

    @Test fun withoutDeleteConfirmDoesNothing() = runTest {
        val c = editor("custom", canDelete = false)
        advanceUntilIdle()
        c.requestDelete()
        c.confirmDelete()
        advanceUntilIdle()
        assertEquals(emptyList<BookingEditRequest?>(), requests)
    }

    private companion object {
        const val ZONE = "Europe/London"
        const val WEDNESDAY = "2026-12-09"
        const val SATURDAY = "2026-12-12"
    }
}
