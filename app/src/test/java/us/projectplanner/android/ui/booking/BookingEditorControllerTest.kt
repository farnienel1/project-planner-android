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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.BookingAccess
import us.projectplanner.android.data.BookingEditResult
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

    /**
     * `formatOverviewHours` as the packed script answers it for every eighth of an hour from 0 to 24 (the canned
     * `overviewHours` section, produced with node like the rest). An hour figure outside it has no answer.
     */
    private fun overviewHours(hours: Double): JsonElement =
        section("overviewHours").jsonObject.entries.firstOrNull { it.key.toDouble() == hours }?.value ?: JsonNull

    /** The hours each `formatOverviewHours` call was asked about, in order. */
    private val askedHours = mutableListOf<Double>()

    /** Answers by function name, and by the day or word asked where the answer depends on it. */
    private inner class Canned(private val noAnswer: Set<String> = emptySet()) : RulebookEngine {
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
            if (function in noAnswer) return RuleAnswer.NoAnswer("no answer: $function")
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
                // `customHoursBookingFields` (1.125.0, P196), per times asked (the canned `customFields`, node like the rest).
                "customHoursBookingFields" -> {
                    val b = args[0].jsonObject
                    val key = "${text(b["startTime"])}-${text(b["endTime"])}-${text(b["isBreakRemoved"])}"
                    byKey("customFields", key)
                }
                "customHoursBreakWarning" -> {
                    val b = args[2].jsonObject
                    byKey("warn", "${text(b["workStartTime"])}-${text(b["workEndTime"])}-${text(b["isBreakRemoved"])}")
                }
                "overtimeRateCreateControl" -> section("createControl")
                "overtimeMultiplierMoveFields" -> section("moveKeep")
                "formatOverviewHours" -> (args[0] as JsonPrimitive).content.toDouble().let { askedHours += it; overviewHours(it) }
                else -> return RuleAnswer.NoAnswer("not canned: $function")
            }
            return RuleAnswer.Value(value)
        }
    }

    private val requests = mutableListOf<BookingEditRequest?>()
    private val scopes = mutableListOf<CoroutineScope>()

    @After fun closeEditors() = scopes.forEach { it.cancel() }

    private fun TestScope.editor(
        doc: String,
        dayKey: String = WEDNESDAY,
        canDelete: Boolean = true,
        noAnswer: Set<String> = emptySet(),
        deleteInPlace: (suspend () -> BookingEditResult)? = null,
    ): BookingEditorController {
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
        return BookingEditorController(Canned(noAnswer), target, ZONE, scope, deleteInPlace) { requests += it }
    }

    // MARK: - Slot offering (exactly the rulebook's list, plus Custom)

    @Test fun theChipsAreTheRulebooksSlotsThenCustom() = runTest {
        val c = editor("custom")
        advanceUntilIdle()
        // `allowedTimeSlotsOnDay` on a Wednesday: ["FULL DAY", "CUSTOM"].
        assertEquals(listOf(BookingEditRouting.FULL_DAY, BookingEditRouting.CUSTOM), c.ui.value.slotChips)
        assertEquals(BookingEditRouting.CUSTOM, c.ui.value.selectedSlot)
    }

    /** `allowedTimeSlotsOnDay` on a Saturday: ["CUSTOM"]. Only Custom: no chip row, as iOS (display only). */
    @Test fun onASaturdayThereIsNoChipRow() = runTest {
        val c = editor("custom", dayKey = SATURDAY)
        advanceUntilIdle()
        assertEquals(emptyList<String>(), c.ui.value.slotChips)
        assertEquals(BookingEditRouting.CUSTOM, c.ui.value.selectedSlot)
    }

    /**
     * Known issue #58: a stored AM on a day the rulebook does not offer AM opens as Custom (iOS adds the AM chip in Swift),
     * on the rulebook's AM window (`halfDayWindows.am` 450–720 through `formatClockMinutes`: 07:30–12:00), not a full day.
     */
    @Test fun aStoredSlotTheRulebookDoesNotOfferOpensAsCustomOnItsOwnWindow() = runTest {
        val c = editor("am")
        advanceUntilIdle()
        val ui = c.ui.value
        assertEquals(listOf(BookingEditRouting.FULL_DAY, BookingEditRouting.CUSTOM), ui.slotChips)
        assertEquals(BookingEditRouting.CUSTOM, ui.selectedSlot)
        assertEquals("07:30" to "12:00", ui.startText to ui.endText)
    }

    @Test fun anUntouchedSaveAsksNothingAndSendsNothing() = runTest {
        val c = editor("am")
        advanceUntilIdle()
        c.save()
        advanceUntilIdle()
        assertEquals(null, c.ui.value.breakWarning)
        val save = requests.single() as BookingEditRequest.Save
        assertEquals(JsonObject(emptyMap()), save.next)
        assertEquals(null, save.rate)
    }

    /** 09:10–17:20 with the break on covers lunch; untouched, `customHoursBreakWarning` is not asked. */
    @Test fun noLunchQuestionForAnUntouchedBookingThatCoversLunch() = runTest {
        val c = editor("custom")
        advanceUntilIdle()
        assertEquals("09:15" to "17:15", c.ui.value.startText to c.ui.value.endText)
        c.save()
        advanceUntilIdle()
        assertEquals(null, c.ui.value.breakWarning)
        assertEquals(JsonObject(emptyMap()), (requests.single() as BookingEditRequest.Save).next)
    }

    @Test fun aMovedWheelOverLunchIsAskedAboutFirst() = runTest {
        val c = editor("custom")
        advanceUntilIdle()
        c.setStart(7 * 60 + 30)
        c.save()
        advanceUntilIdle()
        // 07:30 and the untouched stored 17:20 with the break on: `customHoursBreakWarning` answers its text, and nothing
        // is saved yet.
        assertEquals(
            "You are booking custom hours that cover the unpaid lunch break. Turn off Unpaid break to make sure they are paid for this time.",
            c.ui.value.breakWarning?.message,
        )
        assertEquals(emptyList<BookingEditRequest?>(), requests)
    }

    /**
     * The wheels keep any time; Save asks `customHoursBookingFields` (1.125.0, P196) and shows its refusal: an end before
     * the start is `CUSTOM_HOURS_ORDER_MESSAGE`, and nothing is sent. Android has no time-order check of its own.
     */
    @Test fun anEndBeforeTheStartIsRefusedAtSaveInTheRulebooksWords() = runTest {
        val c = editor("custom")
        advanceUntilIdle()
        c.setStart(16 * 60 + 30)
        c.setEnd(8 * 60)
        advanceUntilIdle()
        assertEquals("16:30" to "08:00", c.ui.value.startText to c.ui.value.endText)
        assertNull(c.ui.value.error)
        c.save()
        advanceUntilIdle()
        assertEquals(EditorMessage.Text("Choose an end time after the start time."), c.ui.value.error)
        assertEquals(emptyList<BookingEditRequest?>(), requests)
    }

    /** No `customHoursBookingFields` answer: "Couldn't load the rules — try again", nothing sent. */
    @Test fun noCustomHoursAnswerSendsNothing() = runTest {
        val c = editor("custom", noAnswer = setOf("customHoursBookingFields"))
        advanceUntilIdle()
        c.setStart(7 * 60 + 30)
        c.save()
        advanceUntilIdle()
        assertEquals(EditorMessage.RulesUnavailable, c.ui.value.error)
        assertEquals(emptyList<BookingEditRequest?>(), requests)
    }

    // MARK: - Hours are written by the rulebook (`formatOverviewHours`, known issue #115)

    /** "8h on site" for the wheels' 09:15–17:15: `bookingOnSiteHours`' line (1.127.0, P211), not Kotlin's subtraction. */
    @Test fun onSiteHoursAreTheRulebooksText() = runTest {
        val c = editor("custom")
        advanceUntilIdle()
        assertEquals("09:15" to "17:15", c.ui.value.startText to c.ui.value.endText)
        assertEquals("8h on site", c.ui.value.glance?.onSiteHours)
        c.setStart(7 * 60 + 30)
        advanceUntilIdle()
        assertEquals("9.75h on site", c.ui.value.glance?.onSiteHours)
    }

    /** No `bookingOnSiteHours` answer: "Couldn't load the rules — try again", never a span worked out here. */
    @Test fun noOnSiteAnswerMeansRulesUnavailable() = runTest {
        val c = editor("custom", noAnswer = setOf("bookingOnSiteHours"))
        advanceUntilIdle()
        assertTrue(c.ui.value.rulesUnavailable)
        assertNull(c.ui.value.glance)
    }

    /** No `bookingWheelTimes` answer: the editor does not open on times of its own making. */
    @Test fun noWheelAnswerMeansRulesUnavailable() = runTest {
        val c = editor("custom", noAnswer = setOf("bookingWheelTimes"))
        advanceUntilIdle()
        assertTrue(c.ui.value.rulesUnavailable)
    }

    /** The lunch question's two totals are `formatOverviewHours` of each `totalPaidHours` (canned 8.375 → "8.38"). */
    @Test fun theLunchQuestionsHoursAreTheRulebooksText() = runTest {
        val c = editor("custom")
        advanceUntilIdle()
        c.setStart(7 * 60 + 30)
        askedHours.clear()
        c.save()
        advanceUntilIdle()
        val warning = c.ui.value.breakWarning!!
        assertEquals("8.38" to "8.38", warning.keepHours to warning.payHours)
        assertTrue("asked with the result's totalPaidHours", 8.375 in askedHours)
    }

    /** No `formatOverviewHours` answer for the lunch question's totals: "Couldn't load the rules — try again". */
    @Test fun noHoursTextMeansRulesUnavailable() = runTest {
        val c = editor("custom", noAnswer = setOf("formatOverviewHours"))
        advanceUntilIdle()
        c.setStart(7 * 60 + 30)
        c.save()
        advanceUntilIdle()
        assertEquals(EditorMessage.RulesUnavailable, c.ui.value.error)
        assertNull(c.ui.value.breakWarning)
        assertEquals(emptyList<BookingEditRequest?>(), requests)
    }

    // MARK: - Untouched times are never re-saved

    @Test fun onlyTheBreakIsSentWhenOnlyTheBreakMoved() = runTest {
        // Stored 09:10–17:20: the wheels open on the nearest quarter hours, 09:15–17:15 (`bookingWheelTimes`, 1.127.0
        // P212; iOS before 1.127.0 opened on 08:00–16:30). Untouched, they keep the stored times: only the break is sent.
        val c = editor("custom")
        advanceUntilIdle()
        assertEquals("09:15" to "17:15", c.ui.value.startText to c.ui.value.endText)
        c.setBreak(false)
        c.save()
        advanceUntilIdle()
        val save = requests.single() as BookingEditRequest.Save
        assertEquals(JsonObject(mapOf("isBreakRemoved" to JsonPrimitive(true))), save.next)
        // The rate was not touched: `overtimeMultiplierMoveFields` answered keep.
        assertEquals(null, save.rate)
    }

    /** One wheel moved: its quarter hour is sent, and the untouched one keeps the stored 17:20 (RULEBOOK §37, P212). */
    @Test fun anUntouchedWheelKeepsTheStoredTimeOffTheQuarterHour() = runTest {
        val c = editor("custom")
        advanceUntilIdle()
        c.setStart(7 * 60 + 30)
        c.keepBreak()
        advanceUntilIdle()
        val save = requests.single() as BookingEditRequest.Save
        assertEquals(JsonObject(mapOf("workStartTime" to JsonPrimitive("07:30"))), save.next)
        assertEquals("17:20", save.summary.endTime)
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

    // MARK: - A firm's booking: deleted with the editor open (iOS `SubcontractorBookingEditSheet.swift:150–166`)

    @Test fun aRefusedFirmDeleteKeepsTheEditorOpen() = runTest {
        var deletes = 0
        val c = editor("custom", deleteInPlace = { deletes++; BookingEditResult.OnlineOnly("Connect to the internet to change this") })
        advanceUntilIdle()
        c.requestDelete()
        c.confirmDelete()
        advanceUntilIdle()
        assertEquals(1, deletes)
        assertEquals("still open: nothing handed over", emptyList<BookingEditRequest?>(), requests)
        assertNull("no message in the editor: the refusal sound only", c.ui.value.error)
        // Still usable: Cancel closes it.
        c.cancel()
        assertEquals(listOf<BookingEditRequest?>(null), requests)
    }

    @Test fun aFirmDeleteThatWentAheadClosesTheEditor() = runTest {
        var deletes = 0
        val c = editor("custom", deleteInPlace = { deletes++; BookingEditResult.Confirmed })
        advanceUntilIdle()
        c.requestDelete()
        c.confirmDelete()
        c.confirmDelete()
        advanceUntilIdle()
        assertEquals("once", 1, deletes)
        assertEquals("closed, with nothing more for the screen to do", listOf<BookingEditRequest?>(null), requests)
    }

    @Test fun aFirmDeleteWithNoRulebookAnswerSaysSoInTheEditor() = runTest {
        val c = editor("custom", deleteInPlace = { BookingEditResult.RulesUnavailable })
        advanceUntilIdle()
        c.requestDelete()
        c.confirmDelete()
        advanceUntilIdle()
        assertEquals(emptyList<BookingEditRequest?>(), requests)
        assertEquals(EditorMessage.RulesUnavailable, c.ui.value.error)
    }

    private companion object {
        const val ZONE = "Europe/London"
        const val WEDNESDAY = "2026-12-09"
        const val SATURDAY = "2026-12-12"
    }
}
