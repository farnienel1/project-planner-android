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
import us.projectplanner.android.data.EditableBooking
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.rulebook.EditSlotChip
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

/**
 * Edit booking as the job grid's manager editor and the subcontractor editor show it (wave 3 slice 3 part C2), against
 * canned rulebook answers. `booking-editor-canned.json` is part C1's (packed `canonical-business.js` 1.122.2, default
 * working hours, Europe/London, Wednesday 2026-12-09); `booking-editor-c2-canned.json` adds, from the same script with
 * node: `parseSubcontractorBookingDocument` (a booking with no `isBreakRemoved`, and one with it true),
 * `parseManagerSiteBookingDocument`, and
 * `subcontractorBookingWriteFields` of the moved-wheel save (it writes `isBreakRemoved` with the times). Nothing here
 * works a figure out.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BookingEditorOptionsTest {
    private fun load(name: String): JsonObject = Json.parseToJsonElement(javaClass.getResource(name)!!.readText()).jsonObject
    private val base = load("/booking-editor-canned.json")
    private val c2 = load("/booking-editor-c2-canned.json")

    private fun byKey(source: JsonObject, name: String, key: String): JsonElement = source[name]!!.jsonObject[key] ?: JsonNull

    /** Every rulebook function the editor asks, by name (and by day or word where the answer depends on it). */
    private val asked = mutableListOf<String>()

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
            asked += function
            val value: JsonElement = when (function) {
                "parseSubcontractorBookingDocument" -> if (breakRemovedStored) c2["parseSubRemoved"]!! else c2["parseSub"]!!
                "parseManagerSiteBookingDocument" -> c2["parseMgr"]!!
                "isWeekendDayKey" -> byKey(base, "weekendDay", day(args, 0))
                "unpaidBreakAppliesOnDay" -> byKey(base, "breakApplies", day(args, 1))
                "bookingBreakText" -> byKey(base, "breakText", day(args, 1))
                "payrollBreakOnDay" -> byKey(base, "dayBreak", day(args, 1))
                "weekendBookingNotes" -> byKey(base, "notes", day(args, 1))
                // `bookingWheelTimes` / `bookingOnSiteHours` (1.127.0, P212 / P211), per times asked (the canned `wheel` /
                // `onSite`; checked against the engine by core:rulebook `BookingWizardHoursRulesTest`).
                "bookingWheelTimes" -> byKey(base, "wheel", "${text(args[0])}|${text(args[1])}")
                "bookingOnSiteHours" -> byKey(base, "onSite", "${text(args[0])}|${text(args[1])}")
                "BOOKING_PERSON_PAYE_NOTE" -> JsonPrimitive(PAYE_WORDS)
                "editSlotChoices", "editSlotSave", "editSlotBreakWarningHours", "editHoursOnlySave" -> EditSlotAnswers.answer(function, args)!!
                "payrollHoursResult" -> base["result"]!!
                "payrollMultipliedHours" -> base["multiplied"]!!
                "bookingHoursCountText" -> base["count"]!!
                "saveHoursLabel" -> base["save"]!!
                "bookingHoursTiles" -> base["tiles"]!!
                "bookingBreakDeductionText" -> base["deduction"]!!
                "bookingHoursBreakdownDays" -> base["breakdown"]!!
                // `customHoursBookingFields` (1.125.0, P196), per times asked (the canned `customFields`, node like the rest).
                "customHoursBookingFields" -> {
                    val b = args[0].jsonObject
                    val key = "${text(b["startTime"])}-${text(b["endTime"])}-${text(b["isBreakRemoved"])}"
                    byKey(base, "customFields", key)
                }
                "customHoursBreakWarning" -> {
                    val b = args[2].jsonObject
                    byKey(base, "warn", "${text(b["workStartTime"])}-${text(b["workEndTime"])}-${text(b["isBreakRemoved"])}")
                }
                // Every eighth of an hour from 0 to 24, as the packed script answers it (the canned `overviewHours`).
                "formatOverviewHours" -> base["overviewHours"]!!.jsonObject.entries
                    .firstOrNull { it.key.toDouble() == text(args[0])!!.toDouble() }?.value ?: JsonNull
                else -> return RuleAnswer.NoAnswer("not canned: $function")
            }
            return RuleAnswer.Value(value)
        }
    }

    /** The subcontractor booking as stored says `isBreakRemoved: true` (an iOS-saved booking). */
    private var breakRemovedStored = false

    private val requests = mutableListOf<BookingEditRequest?>()
    private val scopes = mutableListOf<CoroutineScope>()

    @After fun closeEditors() = scopes.forEach { it.cancel() }

    private fun TestScope.editor(collection: String, doc: String, options: BookingEditOptions): BookingEditorController {
        val target = BookingEditTarget(
            booking = EditableBooking(collection, "s-$doc", byKey(c2, "docs", doc).jsonObject),
            access = BookingAccess(JsonObject(emptyMap()), null, emptyList()),
            dayKey = WEDNESDAY,
            personName = "Acme Sparks",
            initials = "AS",
            subtitle = "Wed 9 Dec",
            place = "J100 High St",
            policy = base["policy"]!!.jsonObject,
            organization = JsonObject(emptyMap()),
            canDelete = true,
            options = options,
        )
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        scopes += scope
        return BookingEditorController(Canned(), target, ZONE, scope) { requests += it }
    }

    private fun TestScope.subcontractor() = editor(
        BookingCollection.SUBCONTRACTOR,
        if (breakRemovedStored) "subRemoved" else "sub",
        BookingEditOptions.SUBCONTRACTOR,
    )

    // MARK: - Subcontractor booking (iOS SubcontractorBookingEditSheet)

    @Test fun theFirmsEditorShowsNoChipsBreakRateOrBreakdown() = runTest {
        val c = subcontractor()
        advanceUntilIdle()
        val ui = c.ui.value
        assertEquals(false, ui.rulesUnavailable)
        assertEquals(emptyList<EditSlotChip>(), ui.slotChips)
        assertNull(ui.breakCard)
        assertNull(ui.rateCard)
        assertNull(ui.glance)
        assertNull(ui.breakdown)
        // No glance: the plain "Save" (iOS `saveHoursLabel` only with the glance).
        assertNull(ui.saveLabel)
        assertTrue(ui.solidTimeline)
        // iOS shows "This user is PAYE and is not paid hourly." whenever the break controls are hidden
        // (`BookingHoursEditSheet.swift:1191`; owner decision 14 Dec, Q21).
        assertEquals(PAYE_WORDS, ui.payeNote)
        assertEquals(false, ui.legendShowsBreak)
        assertTrue(ui.timeline!!.segments.none { it.overtime })
        // A stored FULL DAY with no clock times opens on the rulebook's Full day (`editSlotChoices`).
        assertEquals("07:30" to "16:00", ui.startText to ui.endText)
        // Never asked: the rate, the lunch question, the glance figures.
        assertTrue(asked.none { it in setOf("overtimeRateControl", "customHoursBreakWarning", "bookingHoursTiles", "saveHoursLabel") })
    }

    @Test fun anUntouchedFirmsBookingSendsNothing() = runTest {
        val c = subcontractor()
        advanceUntilIdle()
        c.save()
        advanceUntilIdle()
        val save = requests.single() as BookingEditRequest.Save
        assertEquals(JsonObject(emptyMap()), save.next)
        assertNull(save.rate)
    }

    /**
     * A moved wheel: custom hours and both times (the slot group), plus the hidden switch's state, `isBreakRemoved: true`
     * (iOS writes it on every save of this sheet), and no lunch question.
     */
    @Test fun aMovedWheelSendsCustomHoursAndTheHiddenBreakState() = runTest {
        val c = subcontractor()
        advanceUntilIdle()
        c.setEnd(17 * 60)
        c.save()
        advanceUntilIdle()
        val save = requests.single() as BookingEditRequest.Save
        assertEquals(
            JsonObject(mapOf(
                "timeSlot" to JsonPrimitive("CUSTOM_HOURS"),
                "workStartTime" to JsonPrimitive("07:30"),
                "workEndTime" to JsonPrimitive("17:00"),
                "isBreakRemoved" to JsonPrimitive(true),
            )),
            save.next,
        )
        assertNull(save.rate)
        assertNull(c.ui.value.breakWarning)
        // The builder writes it with the times (`subcontractorBookingWriteFields`, canned).
        assertEquals(save.next, c2["subWriteTimes"]!!.jsonObject["set"])
    }

    /** Stored already removed (as iOS saves it): it stays removed, and goes with the times (RULEBOOK §1). */
    @Test fun aBookingAlreadyWithoutItsBreakKeepsItRemoved() = runTest {
        breakRemovedStored = true
        val c = subcontractor()
        advanceUntilIdle()
        c.setEnd(17 * 60)
        c.save()
        advanceUntilIdle()
        assertEquals(
            JsonObject(mapOf(
                "timeSlot" to JsonPrimitive("CUSTOM_HOURS"),
                "workStartTime" to JsonPrimitive("07:30"),
                "workEndTime" to JsonPrimitive("17:00"),
                "isBreakRemoved" to JsonPrimitive(true),
            )),
            (requests.single() as BookingEditRequest.Save).next,
        )
    }

    /** iOS `deleteDisabledReason`: offline, the trash is greyed out with the rulebook's message and deletes nothing. */
    @Test fun anOnlineOnlyDeleteOfflineIsGreyedOutWithTheMessage() = runTest {
        val c = subcontractor()
        advanceUntilIdle()
        c.setDeleteDisabledReason("Connect to the internet to change this")
        advanceUntilIdle()
        assertEquals("Connect to the internet to change this", c.ui.value.deleteDisabledReason)
        c.requestDelete()
        c.confirmDelete()
        advanceUntilIdle()
        assertEquals(false, c.ui.value.confirmDelete)
        assertEquals(emptyList<BookingEditRequest?>(), requests)
        // Back online: the delete works again.
        c.setDeleteDisabledReason(null)
        c.requestDelete()
        c.confirmDelete()
        advanceUntilIdle()
        assertEquals(listOf<BookingEditRequest?>(BookingEditRequest.Delete), requests)
    }

    // MARK: - The job grid's manager booking (times and break only)

    @Test fun theGridsManagerEditorHasNoRateAndInlineWheels() = runTest {
        val c = editor(BookingCollection.MANAGER_SCHEDULE, "mgr", BookingEditOptions.GRID_MANAGER)
        advanceUntilIdle()
        val ui = c.ui.value
        assertEquals(false, ui.rulesUnavailable)
        assertTrue(ui.inlineWheels)
        assertNull(ui.rateCard)
        assertTrue(ui.breakCard != null)
        // `parseManagerSiteBookingDocument` gives no note, so none shows.
        assertNull(ui.bookingNote)
        // The break controls show, so no PAYE line (iOS :1191) until the person is known to be PAYE ([followPayeNote]).
        assertNull(ui.payeNote)
        c.setPayeNote(PAYE_WORDS)
        advanceUntilIdle()
        assertEquals(PAYE_WORDS, c.ui.value.payeNote)
        assertEquals("08:00" to "16:30", ui.startText to ui.endText)
        assertTrue("overtimeRateControl" !in asked)
    }

    @Test fun theGridsManagerSaveSendsNoRate() = runTest {
        val c = editor(BookingCollection.MANAGER_SCHEDULE, "mgr", BookingEditOptions.GRID_MANAGER)
        advanceUntilIdle()
        c.setStart(7 * 60 + 30)
        c.save()
        advanceUntilIdle()
        // 07:30–16:30 with the break on covers lunch: `customHoursBreakWarning` asks first, as on Daily Overview.
        assertTrue(c.ui.value.breakWarning != null)
        c.keepBreak()
        advanceUntilIdle()
        val save = requests.single() as BookingEditRequest.Save
        assertEquals(hours("CUSTOM_HOURS", "07:30", "16:30", breakRemoved = false), save.next)
        assertNull(save.rate)
        assertTrue(asked.none { it in setOf("overtimeRateCreateControl", "overtimeMultiplierMoveFields", "overtimeMultiplierValidationError") })
    }

    private companion object {
        const val ZONE = "Europe/London"
        const val WEDNESDAY = "2026-12-09"
        const val PAYE_WORDS = "This user is PAYE and is not paid hourly."
    }
}
