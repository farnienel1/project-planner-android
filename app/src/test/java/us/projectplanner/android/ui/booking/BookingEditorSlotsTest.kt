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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.BookingAccess
import us.projectplanner.android.data.BookingMove
import us.projectplanner.android.data.BookingMoveChoices
import us.projectplanner.android.data.EditableBooking
import us.projectplanner.android.data.SiteAuditJob
import us.projectplanner.android.data.SiteAuditJobChoice
import us.projectplanner.android.rulebook.BookingCollection
import us.projectplanner.android.rulebook.EditSlotChip
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.ui.components.PageState

/**
 * Edit booking's slot chips and exactly what a save writes for each (rulebook 1.144.0 §4.3 `editSlotChoices` and
 * `editSlotSave`, P74), on Daily Overview's, the job grid's and My Schedule's options. The answers are the packed script's
 * (`booking-edit-slots-canned.json`; the figures `booking-editor-canned.json`); Wednesday 2026-12-09, Europe/London.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BookingEditorSlotsTest {
    private fun load(name: String): JsonObject = Json.parseToJsonElement(javaClass.getResource(name)!!.readText()).jsonObject
    private val base = load("/booking-editor-canned.json")
    private val c2 = load("/booking-editor-c2-canned.json")
    private val slots = EditSlotAnswers.canned

    private fun byKey(section: String, key: String): JsonElement =
        slots[section]?.jsonObject?.get(key) ?: base[section]?.jsonObject?.get(key) ?: JsonNull

    private inner class Canned(private val noAnswer: Set<String>) : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = answer(function, args)
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { answer(it.function, it.args) }

        private fun text(e: JsonElement?) = (e as? JsonPrimitive)?.content
        private fun day(args: JsonArray, index: Int): String = when (val e = args[index]) {
            is JsonArray -> text(e.first())!!
            else -> text(e)!!
        }
        private fun times(b: JsonObject) = "${text(b["workStartTime"])}-${text(b["workEndTime"])}-${text(b["isBreakRemoved"])}"

        private fun answer(function: String, args: JsonArray): RuleAnswer {
            if (function in noAnswer) return RuleAnswer.NoAnswer("no answer: $function")
            if (oddDay) oddDayAnswer(function, args)?.let { return RuleAnswer.Value(it) }
            EditSlotAnswers.answer(function, args)?.let { return RuleAnswer.Value(it) }
            val value: JsonElement = when (function) {
                "parseBookingDocument" -> byKey("parse", text(args[0])!!.removePrefix("b-"))
                "parseManagerSiteBookingDocument" -> c2["parseMgr"]!!
                "isWeekendDayKey" -> byKey("weekendDay", day(args, 0))
                "unpaidBreakAppliesOnDay" -> byKey("breakApplies", day(args, 1))
                "bookingBreakText" -> byKey("breakText", day(args, 1))
                "payrollBreakOnDay" -> byKey("dayBreak", day(args, 1))
                "weekendBookingNotes" -> byKey("notes", day(args, 1))
                "bookingWheelTimes" -> byKey("wheel", "${text(args[0])}|${text(args[1])}")
                "bookingOnSiteHours" -> byKey("onSite", "${text(args[0])}|${text(args[1])}")
                // The packed script's answer for 07:00 to 18:00 as custom hours; the same times as a Full day answer `show` false.
                "overtimeRateControl" -> Json.parseToJsonElement(
                    """{"show":${text(args[0].jsonObject["booking"]!!.jsonObject["timeSlot"]) == "CUSTOM_HOURS"},"organizationMultiplier":1.5,"organizationLabel":"Organisation (×1.5)","customMultiplier":null,"steps":[1,1.25,1.5,1.75,2,2.25,2.5,2.75,3]}""",
                )
                "payrollHoursResult" -> base["result"]!!.also { counted += times(args[0].jsonObject["booking"]!!.jsonObject.let { b -> JsonObject(b + ("isBreakRemoved" to b["timeSlot"]!!)) }) }
                "payrollMultipliedHours" -> base["multiplied"]!!
                "bookingHoursCountText" -> base["count"]!!
                "saveHoursLabel" -> base["save"]!!
                "bookingHoursTiles" -> base["tiles"]!!
                "bookingBreakDeductionText" -> base["deduction"]!!
                "bookingHoursBreakdownDays" -> base["breakdown"]!!
                "customHoursBookingFields" -> args[0].jsonObject.let { byKey("customFields", "${text(it["startTime"])}-${text(it["endTime"])}-${text(it["isBreakRemoved"])}") }
                "customHoursBreakWarning" -> args[2].jsonObject.let { warnedAbout += text(it["timeSlot"]); byKey("warn", times(it)) }
                "formatOverviewHours" -> base["overviewHours"]!!.jsonObject.entries
                    .firstOrNull { it.key.toDouble() == text(args[0])!!.toDouble() }?.value ?: JsonNull
                else -> return RuleAnswer.NoAnswer("not canned: $function")
            }
            return RuleAnswer.Value(value)
        }
    }

    /** The company's day starts at 07:20 instead of 07:30. */
    private var oddDay = false

    /** The answers that start changes: Full day's own times, and the packed script's `bookingWheelTimes` and `bookingOnSiteHours` for them. */
    private fun oddDayAnswer(function: String, args: JsonArray): JsonElement? = when (function) {
        "editSlotChoices" -> args[0].jsonObject.takeIf { (it["storedTimeSlot"] as? JsonPrimitive)?.content == "FULL DAY" }
            ?.let { Json.parseToJsonElement(EditSlotAnswers.answer(function, args).toString().replace("07:30", "07:20")) }
        "bookingWheelTimes" -> """{"start":"07:15","end":"16:00","startMoved":true,"endMoved":false,"midnightFinish":false}""".takeIf { args.toString().startsWith("""["07:20","16:00"""") }?.let(Json::parseToJsonElement)
        "bookingOnSiteHours" -> mapOf("""["07:20","16:00"]""" to """{"hours":8.67,"text":"8.67h on site"}""", """["07:20","17:00"]""" to """{"hours":9.67,"text":"9.67h on site"}""")[args.toString()]?.let(Json::parseToJsonElement)
        else -> null
    }

    /** The hours every figure was asked for: start, end and slot word. */
    private val counted = mutableListOf<String>()

    private val requests = mutableListOf<BookingEditRequest?>()

    /** The slot word each lunch question was asked about. */
    private val warnedAbout = mutableListOf<String?>()
    private val scopes = mutableListOf<CoroutineScope>()

    @After fun closeEditors() = scopes.forEach { it.cancel() }

    private fun TestScope.editor(
        doc: String,
        dayKey: String = WEDNESDAY,
        options: BookingEditOptions = BookingEditOptions(showsRate = false),
        noAnswer: Set<String> = emptySet(),
    ): BookingEditorController {
        val manager = doc == "mgr"
        val target = BookingEditTarget(
            booking = if (manager) EditableBooking(BookingCollection.MANAGER_SCHEDULE, "m-mgr", c2["docs"]!!.jsonObject["mgr"]!!.jsonObject)
            else EditableBooking(BookingCollection.LABOUR, "b-$doc", byKey("docs", doc).jsonObject),
            access = BookingAccess(JsonObject(emptyMap()), null, emptyList()),
            dayKey = dayKey,
            personName = "Ollie Op",
            initials = "OO",
            subtitle = "Wed 9 Dec · J100 High St",
            place = "J100 High St",
            policy = base["policy"]!!.jsonObject,
            organization = JsonObject(emptyMap()),
            canDelete = true,
            options = options,
        )
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        scopes += scope
        val c = BookingEditorController(Canned(noAnswer), target, ZONE, scope) { requests += it }
        advanceUntilIdle()
        return c
    }

    /** Saves and hands back exactly the fields the booking would be written with (`BookingEditor.saveEdit`'s `next`). */
    private fun TestScope.saved(c: BookingEditorController): JsonObject {
        c.save()
        advanceUntilIdle()
        // The lunch question on custom hours that cover it, as on the iPhone: "Keep the break".
        if (c.ui.value.breakWarning != null) {
            c.keepBreak()
            advanceUntilIdle()
        }
        return (requests.single() as BookingEditRequest.Save).next
    }

    /** Nothing to write. */
    private fun fields() = JsonObject(emptyMap())

    private val BookingEditorUi.times get() = startText to endText
    private val BookingEditorUi.chipWords get() = slotChips.map { it.label }

    // MARK: - Opening

    @Test fun aStoredMorningKeepsItsChipAndOpensOnItsOwnTimes() = runTest {
        val ui = editor("am").ui.value
        assertEquals(
            listOf(EditSlotChip("AM", "Morning (AM)"), EditSlotChip("FULL DAY", "Full day"), EditSlotChip("CUSTOM", "Custom hours")),
            ui.slotChips,
        )
        assertEquals("AM", ui.selectedSlot)
        assertEquals("07:30" to "12:00", ui.times)
    }

    @Test fun aStoredFullDayOpensAsFullDay() = runTest {
        val ui = editor("fullDay").ui.value
        assertEquals(listOf("Full day", "Custom hours"), ui.chipWords)
        assertEquals("FULL DAY", ui.selectedSlot)
        assertEquals("07:30" to "16:00", ui.times)
    }

    /** A Saturday offers custom hours only: no row for one chip, but a stored Full day keeps its own chip. */
    @Test fun aSaturdayShowsChipsOnlyForAStoredNamedSlot() = runTest {
        assertEquals(emptyList<EditSlotChip>(), editor("custom", dayKey = SATURDAY).ui.value.slotChips)
        val ui = editor("fullDay", dayKey = SATURDAY).ui.value
        assertEquals(listOf("Full day", "Custom hours"), ui.chipWords)
        assertEquals("FULL DAY" to ("07:30" to "13:00"), ui.selectedSlot to ui.times)
    }

    /** Evening and Overtime are no chip: with times they open as Custom hours, without as Full day. */
    @Test fun aStoredWordThatIsNoChipOpensAsTheRulebookSays() = runTest {
        val evening = editor("evening").ui.value
        assertEquals("CUSTOM" to ("18:00" to "22:00"), evening.selectedSlot to evening.times)
        assertEquals(listOf("Full day", "Custom hours"), evening.chipWords)
        val overtime = editor("overtime").ui.value
        assertEquals("FULL DAY" to ("07:30" to "16:00"), overtime.selectedSlot to overtime.times)
    }

    @Test fun savedUntouchedNothingIsWritten() = runTest {
        for (doc in listOf("custom", "am", "fullDay", "fullDayTimes", "evening", "overtime", "mgr", "midnight")) {
            requests.clear()
            assertEquals(doc, fields(), saved(editor(doc)))
        }
    }

    // MARK: - Picking a chip

    @Test fun pickingFullDayShowsItsTimesAndRemovesTheClockTimes() = runTest {
        val c = editor("custom")
        c.selectSlot("FULL DAY")
        advanceUntilIdle()
        assertEquals("FULL DAY" to ("07:30" to "16:00"), c.ui.value.selectedSlot to c.ui.value.times)
        assertEquals(hours("FULL DAY", null, null), saved(c))
        // "Not synced" would say the booking as it will be.
        val summary = (requests.single() as BookingEditRequest.Save).summary
        assertEquals(Triple("FULL DAY", null, null), Triple(summary.timeSlot, summary.startTime, summary.endTime))
    }

    /** The "Unpaid break" switch is on this screen for a Full day, so its choice is kept (`fullDayBreakRemoved`). */
    @Test fun aFullDayKeepsTheBreakChoiceOnScreen() = runTest {
        val c = editor("custom")
        c.selectSlot("FULL DAY")
        c.setBreak(false)
        assertEquals(
            hours("FULL DAY", null, null, breakRemoved = true),
            saved(c),
        )
    }

    @Test fun aManagerScheduleFullDayIsStoredInItsOwnWord() = runTest {
        val c = editor("mgr", options = BookingEditOptions.GRID_MANAGER)
        c.selectSlot("FULL DAY")
        assertEquals(hours("FULL_DAY", null, null), saved(c))
    }

    @Test fun theStoredChipPickedAgainWritesNothing() = runTest {
        val c = editor("am")
        c.selectSlot("FULL DAY")
        c.selectSlot("AM")
        advanceUntilIdle()
        assertEquals("AM" to ("07:30" to "12:00"), c.ui.value.selectedSlot to c.ui.value.times)
        assertEquals(fields(), saved(c))
    }

    /** RULEBOOK §4.3 (1.160.0): "picking a chip must never alter the times … kept behind it": a look at Full day changes nothing. */
    @Test fun customHoursLeftForFullDayAndPickedAgainWriteNothing() = runTest {
        for (doc in listOf("custom", "evening")) {
            requests.clear()
            val c = editor(doc)
            val opened = c.ui.value.times
            c.selectSlot("FULL DAY")
            advanceUntilIdle()
            assertEquals(doc, "07:30" to "16:00", c.ui.value.times)
            c.selectSlot("CUSTOM")
            advanceUntilIdle()
            assertEquals(doc, "CUSTOM" to opened, c.ui.value.selectedSlot to c.ui.value.times)
            assertEquals(doc, fields(), saved(c))
        }
    }

    @Test fun timesTypedUnderCustomAreStillThereAfterAnotherChip() = runTest {
        val c = editor("evening")
        c.setEnd(23 * 60)
        c.selectSlot("FULL DAY")
        c.selectSlot("CUSTOM")
        advanceUntilIdle()
        assertEquals("CUSTOM" to ("18:00" to "23:00"), c.ui.value.selectedSlot to c.ui.value.times)
        assertEquals(hours("CUSTOM_HOURS", "18:00", "23:00"), saved(c))
    }

    /** Custom picked on a booking with no custom times yet starts from the slot's times on the wheels, as on the iPhone. */
    @Test fun customPickedOnAFullDayStartsFromItsTimes() = runTest {
        val c = editor("fullDay")
        c.selectSlot("CUSTOM")
        advanceUntilIdle()
        assertEquals("CUSTOM" to ("07:30" to "16:00"), c.ui.value.selectedSlot to c.ui.value.times)
        assertEquals(hours("CUSTOM_HOURS", "07:30", "16:00"), saved(c))
    }

    @Test fun aMorningChangedToFullDayWritesNoClockTimes() = runTest {
        val c = editor("am")
        c.selectSlot("FULL DAY")
        assertEquals(hours("FULL DAY", null, null), saved(c))
    }

    @Test fun aSlotNotOfferedCannotBePicked() = runTest {
        val c = editor("custom")
        c.selectSlot("AM")
        advanceUntilIdle()
        assertEquals("CUSTOM", c.ui.value.selectedSlot)
    }

    // MARK: - The wheels and the break on a named slot

    /** iOS `syncSlotWithTimes`: a wheel moved off a named slot's times is custom hours. */
    @Test fun aWheelMovedOnAMorningMakesItCustomHours() = runTest {
        val c = editor("am")
        c.setEnd(13 * 60)
        advanceUntilIdle()
        assertEquals("CUSTOM", c.ui.value.selectedSlot)
        assertEquals(hours("CUSTOM_HOURS", "07:30", "13:00"), saved(c))
    }

    /** RULEBOOK §4.3: a named half never takes the unpaid break, whatever the switch says. */
    @Test fun aMorningNeverStoresTheBreakTurnedOff() = runTest {
        val c = editor("am")
        c.setBreak(false)
        assertEquals(fields(), saved(c))
    }

    /** No lunch question for a named slot; the slot and times nobody touched go with the break as they are stored (RULEBOOK §1). */
    @Test fun aMovedBreakGoesWithTheStoredSlotAndTimes() = runTest {
        for ((doc, written) in listOf(
            "fullDay" to hours("FULL DAY", null, null, breakRemoved = true),
            "fullDayTimes" to hours("FULL DAY", "07:00", "15:00", breakRemoved = true),
            "overtime" to hours("Overtime", null, null, breakRemoved = true),
        )) {
            requests.clear()
            val c = editor(doc)
            c.setBreak(false)
            assertEquals(doc, written, saved(c))
        }
    }

    /** RULEBOOK 1.188.0 (point 145): an Evening keeps its word when only its break moves; the lunch question sees custom hours. */
    @Test fun anEveningWhoseBreakMovedStaysAnEvening() = runTest {
        val c = editor("evening")
        c.setBreak(false)
        assertEquals(hours("Evening", "18:00", "22:00", breakRemoved = true), saved(c))
        assertEquals(listOf<String?>("CUSTOM_HOURS"), warnedAbout)
    }

    /** RULEBOOK 1.188.0 `editSlotBreakWarningHours`: an Evening that only moves to another job is asked about as stored. */
    @Test fun anEveningNobodyChangedIsAskedAboutAsAnEvening() = runTest {
        val job = SiteAuditJob("job-2", "projects", "J200", "Mill Lane")
        val choice = SiteAuditJobChoice(allowed = true, jobs = listOf(job))
        val c = editor("evening")
        c.offerJobs(PageState.Ready(BookingMoveChoices(choice, moves = mapOf(("projects" to "job-2") to BookingMove(JsonObject(emptyMap()), JsonObject(emptyMap()), "J200 Mill Lane")))))
        c.pickJob(job)
        assertEquals(fields(), saved(c))
        assertEquals(listOf<String?>("Evening"), warnedAbout)
    }

    /** Owner, 23 Dec (1.160.0): a booking opened and saved, nothing changed, keeps its slot, times and break, so its pay. */
    @Test fun nothingIsWrittenForHoursNobodyChanged() = runTest {
        for (doc in listOf("fullDay", "fullDayTimes", "evening", "overtime", "am", "custom")) {
            requests.clear()
            assertEquals(doc, fields(), saved(editor(doc)))
        }
    }

    @Test fun anEveningWithANewFinishBecomesCustomHours() = runTest {
        val c = editor("evening")
        c.setEnd(23 * 60)
        assertEquals(hours("CUSTOM_HOURS", "18:00", "23:00"), saved(c))
    }

    /**
     * Review of #395: a tap on the time a named slot already shows moves nothing, so a stored Full day 07:10–18:00 keeps its
     * times (before: they went, and 11.5 paid hours became 8). Its start wheel stands on 07:15 (`bookingWheelTimes`) and is not
     * touched here: the stored 07:10 stays.
     */
    @Test fun aTapOnTheTimeANamedSlotAlreadyShowsWritesNothing() = runTest {
        for (chips in listOf(true, false)) {
            requests.clear()
            val c = editor("fullDayOdd", options = BookingEditOptions(showsSlotChips = chips, showsRate = false))
            assertEquals("FULL DAY" to ("07:10" to "18:00"), c.ui.value.selectedSlot to c.ui.value.times)
            c.setEnd(18 * 60)
            advanceUntilIdle()
            assertEquals("FULL DAY" to ("07:10" to "18:00"), c.ui.value.selectedSlot to c.ui.value.times)
            assertEquals("chips $chips", fields(), saved(c))
        }
    }

    /**
     * Known issue #1707: 07:10 is on the page and its wheel stands on 07:15, so a tap on the 07 or the 15 there is a start of
     * 07:15, not nothing. The same tapped twice, and through another time: on My Schedule (no chips) 07:15 could not be had at all.
     */
    @Test fun aTapOnTheQuarterATimeOffItStandsOnTakesThatQuarter() = runTest {
        for (chips in listOf(true, false)) for (taps in listOf(listOf(15), listOf(15, 15), listOf(30, 15))) {
            requests.clear()
            val c = editor("fullDayOdd", options = BookingEditOptions(showsSlotChips = chips, showsRate = false))
            assertEquals(7 * 60 + 15, c.ui.value.startMinutes)
            taps.forEach { c.setStart(7 * 60 + it) }
            advanceUntilIdle()
            assertEquals("chips $chips, $taps", "CUSTOM" to ("07:15" to "18:00"), c.ui.value.selectedSlot to c.ui.value.times)
            assertEquals("chips $chips, $taps", hours("CUSTOM_HOURS", "07:15", "18:00"), saved(c))
        }
    }

    /** 07:15 typed that way counts as any time typed: back on the stored slot its stored times go (RULEBOOK §4.3), as with another time. */
    @Test fun aQuarterTakenThatWayStillCountsBackOnTheStoredSlot() = runTest {
        val c = editor("fullDayOdd")
        c.setStart(7 * 60 + 15)
        c.selectSlot("FULL DAY")
        advanceUntilIdle()
        assertEquals("FULL DAY" to ("07:30" to "16:00"), c.ui.value.selectedSlot to c.ui.value.times)
        assertEquals(hours("FULL DAY", null, null), saved(c))
    }

    /** A company day from 07:20: Full day shows it, and its start stays 07:20 when only the finish is moved (before: the wheel's 07:15). */
    @Test fun aNamedSlotsOwnTimeOffTheQuarterHourStaysWhenTheFinishMoves() = runTest {
        oddDay = true
        val c = editor("custom")
        c.selectSlot("FULL DAY")
        advanceUntilIdle()
        assertEquals("07:20" to "16:00", c.ui.value.times)
        assertEquals("8.67h on site", c.ui.value.glance?.onSiteHours)
        c.setEnd(17 * 60)
        advanceUntilIdle()
        assertEquals("07:20" to "17:00", c.ui.value.times)
        assertEquals("9.67h on site", c.ui.value.glance?.onSiteHours)
    }

    /** A Morning is paid 4h by its slot; 07:30 to 12:00 as custom hours is 4.5h (the page showed that before). */
    @Test fun aHalfDaysFiguresAreItsSlots() = runTest {
        val c = editor("am")
        assertEquals(setOf("07:30-12:00-AM"), counted.toSet())
        counted.clear()
        c.setEnd(13 * 60)
        advanceUntilIdle()
        assertEquals("$counted", setOf("CUSTOM_HOURS"), counted.map { it.substringAfterLast('-') }.toSet())
    }

    /** A Full day whose own times run into overtime keeps its rate card, as on the iPhone: the card is asked for the times on the wheels. */
    @Test fun aFullDayWithOvertimeKeepsItsRateCard() = runTest {
        val c = editor("fullDayTimes", options = BookingEditOptions(showsRate = true))
        assertEquals("FULL DAY", c.ui.value.selectedSlot)
        assertNotNull(c.ui.value.rateCard)
    }

    /** An Evening stored without times shows the Full day's on the wheels and is counted as the Evening it is and stays. */
    @Test fun anOvertimeWithoutTimesIsCountedAsItIsStored() = runTest {
        val c = editor("overtime")
        assertEquals("07:30" to "16:00", c.ui.value.times)
        assertEquals(setOf("null-null-OVERTIME"), counted.map { it.uppercase() }.map { it.replace("NULL", "null") }.toSet())
    }

    // MARK: - Midnight as a finish (1.166.0, owner 24 Dec)

    /** A stored finish of 24:00 opens the finish wheel on 24:00, not 23:45, and stays 24:00 when only the start moves. */
    @Test fun aStoredMidnightFinishOpensOnMidnightAndStaysIt() = runTest {
        val c = editor("midnight")
        val ui = c.ui.value
        assertEquals("16:00" to "24:00", ui.times)
        assertEquals(24 * 60 to true, ui.endMinutes to ui.midnightFinish)
        assertEquals("8h on site", ui.glance?.onSiteHours)
        c.setStart(15 * 60)
        assertEquals(hours("CUSTOM_HOURS", "15:00", "24:00"), saved(c))
        assertEquals("24:00", (requests.single() as BookingEditRequest.Save).summary.endTime)
    }

    /** Another finish leaves 24:00 on the wheel, and picking it again is what was stored: nothing is written. */
    @Test fun midnightCanBePickedAgain() = runTest {
        val c = editor("midnight")
        c.setEnd(22 * 60)
        advanceUntilIdle()
        assertEquals("22:00" to true, c.ui.value.endText to c.ui.value.midnightFinish)
        assertEquals(hours("CUSTOM_HOURS", "16:00", "22:00"), saved(c))
        requests.clear()
        val again = editor("midnight")
        again.setEnd(22 * 60)
        again.setEnd(24 * 60)
        advanceUntilIdle()
        assertEquals("24:00", again.ui.value.endText)
        assertEquals(fields(), saved(again))
    }

    @Test fun noOtherBookingIsOfferedMidnight() = runTest {
        for (doc in listOf("custom", "am", "fullDay", "evening", "overnight")) assertFalse(doc, editor(doc).ui.value.midnightFinish)
    }

    // MARK: - Times typed, then a named slot again (RULEBOOK §4.3: they "still count after going back to a named slot")

    /** The stored times go, as on web, and the wheels show what is left: the Full day's own times that day. */
    @Test fun timesTypedUnderCustomStillCountBackOnTheStoredSlot() = runTest {
        val c = editor("fullDayTimes")
        c.selectSlot("CUSTOM")
        c.setEnd(17 * 60)
        c.selectSlot("FULL DAY")
        advanceUntilIdle()
        assertEquals("FULL DAY" to ("07:30" to "16:00"), c.ui.value.selectedSlot to c.ui.value.times)
        assertEquals(hours("FULL DAY", null, null), saved(c))
    }

    /** The same for a wheel moved on the stored chip itself, and through another chip: a stored morning 07:00–11:00. */
    @Test fun aWheelMovedOnTheStoredSlotStillCountsAfterOtherChips() = runTest {
        val c = editor("amTimes")
        c.setEnd(13 * 60)
        c.selectSlot("FULL DAY")
        c.selectSlot("AM")
        advanceUntilIdle()
        assertEquals("AM" to ("07:30" to "12:00"), c.ui.value.selectedSlot to c.ui.value.times)
        // Custom still has them.
        c.selectSlot("CUSTOM")
        advanceUntilIdle()
        assertEquals("07:00" to "13:00", c.ui.value.times)
        c.selectSlot("AM")
        assertEquals(hours("AM", null, null), saved(c))
    }

    /**
     * Back on the stored slot after typing, the wheels show the slot's own times: moving one wheel then saves the other
     * as shown, never the stored 07:10 it opened from (review of #395).
     */
    @Test fun aWheelMovedAfterGoingBackSavesBothTimesShown() = runTest {
        val c = editor("fullDayOdd")
        c.setEnd(17 * 60)
        c.selectSlot("FULL DAY")
        c.setEnd(17 * 60)
        advanceUntilIdle()
        assertEquals("CUSTOM" to ("07:30" to "17:00"), c.ui.value.selectedSlot to c.ui.value.times)
        assertEquals(hours("CUSTOM_HOURS", "07:30", "17:00"), saved(c))
    }

    /** Typed and put back: nobody changed the hours, so the stored times are back with the chip. */
    @Test fun timesTypedAndPutBackDoNotCount() = runTest {
        val c = editor("fullDayTimes")
        c.selectSlot("CUSTOM")
        c.setEnd(17 * 60)
        c.setEnd(15 * 60)
        c.selectSlot("FULL DAY")
        advanceUntilIdle()
        assertEquals("FULL DAY" to ("07:00" to "15:00"), c.ui.value.selectedSlot to c.ui.value.times)
        assertEquals(fields(), saved(c))
    }

    /** Chips alone type nothing, whatever times they showed on the way. */
    @Test fun lookingAtOtherChipsTypesNothing() = runTest {
        val c = editor("amTimes")
        c.selectSlot("FULL DAY")
        c.selectSlot("CUSTOM")
        c.selectSlot("AM")
        advanceUntilIdle()
        assertEquals("AM" to ("07:00" to "11:00"), c.ui.value.selectedSlot to c.ui.value.times)
        assertEquals(fields(), saved(c))
    }

    /** A morning with no times of its own stays the morning it was. */
    @Test fun timesTypedOnAMorningLeaveTheMorningAsItWas() = runTest {
        val c = editor("am")
        c.setEnd(13 * 60)
        c.selectSlot("AM")
        advanceUntilIdle()
        assertEquals("AM" to ("07:30" to "12:00"), c.ui.value.selectedSlot to c.ui.value.times)
        assertEquals(fields(), saved(c))
    }

    // MARK: - An editor with no chip row

    @Test fun withoutTheChipRowTheStoredSlotStillStays() = runTest {
        val c = editor("fullDay", options = BookingEditOptions(showsSlotChips = false, showsRate = false))
        assertEquals(emptyList<EditSlotChip>(), c.ui.value.slotChips)
        assertEquals("07:30" to "16:00", c.ui.value.times)
        c.setEnd(17 * 60)
        assertEquals(hours("CUSTOM_HOURS", "07:30", "17:00"), saved(c))
    }

    /** No chip says "Custom" there, so a wheel moved and put back is hours nobody changed: the morning stays 4 hours, not 4.5. */
    @Test fun withoutTheChipRowAWheelPutBackWritesNothing() = runTest {
        for ((doc, end) in listOf("am" to 12 * 60, "fullDay" to 16 * 60, "fullDayTimes" to 15 * 60, "overtime" to 16 * 60)) {
            requests.clear()
            val c = editor(doc, options = BookingEditOptions(showsSlotChips = false, showsRate = false))
            c.setEnd(17 * 60)
            advanceUntilIdle()
            assertEquals(doc, "CUSTOM", c.ui.value.selectedSlot)
            c.setEnd(end)
            assertEquals(doc, fields(), saved(c))
        }
    }

    /**
     * With no chip row a named slot is a start and a finish: a break moved on it asks about leave that day, though the slot
     * stays (iOS `ScheduleBookingEditSave.asksAboutLeave`, `slotsOnWheels`). With the chips, or with nothing changed, it does not.
     */
    @Test fun withoutTheChipRowABreakMovedOnANamedSlotAsksAboutLeave() = runTest {
        fun asks() = (requests.single() as BookingEditRequest.Save).also { assertFalse("the slot and the times stay", it.timesChanged) }.asksLeave
        for (doc in listOf("fullDay", "fullDayTimes")) for (chips in listOf(false, true)) for (moved in listOf(true, false)) {
            requests.clear()
            val c = editor(doc, options = BookingEditOptions(showsSlotChips = chips, showsRate = false))
            if (moved) c.setBreak(false)
            saved(c)
            assertEquals("$doc, chips $chips, break moved $moved", !chips && moved, asks())
        }
    }

    /** Custom hours stored off the quarter hour show as they are stored, so a break moved changes no time and asks nothing about leave. */
    @Test fun customHoursOffTheQuarterHourAskNothingAboutLeaveWhenTheBreakMoves() = runTest {
        val c = editor("custom")
        c.setBreak(false)
        assertEquals(hours("CUSTOM_HOURS", "09:10", "17:20", breakRemoved = true), saved(c))
        assertEquals(false, (requests.single() as BookingEditRequest.Save).asksLeave)
    }

    // MARK: - An overnight booking

    /** RULEBOOK §37: "A stored overnight booking whose times are not changed still saves"; new times are checked as ever. */
    @Test fun anOvernightBookingWhoseTimesStayStillSaves() = runTest {
        assertEquals(fields(), saved(editor("overnight")))
        requests.clear()
        val c = editor("overnight")
        c.setBreak(false)
        assertEquals(hours("CUSTOM_HOURS", "22:00", "06:00", breakRemoved = true), saved(c))
    }

    // MARK: - No rulebook answer

    @Test fun withNoChipsAnswerTheEditorSaysTheRulesDidNotLoad() = runTest {
        val ui = editor("custom", noAnswer = setOf("editSlotChoices")).ui.value
        assertTrue(ui.rulesUnavailable)
        assertEquals(emptyList<EditSlotChip>(), ui.slotChips)
    }

    @Test fun withNoSaveAnswerNothingIsWritten() = runTest {
        val c = editor("custom", noAnswer = setOf("editSlotSave"))
        c.selectSlot("FULL DAY")
        c.save()
        advanceUntilIdle()
        assertEquals(EditorMessage.RulesUnavailable, c.ui.value.error)
        assertEquals(emptyList<BookingEditRequest?>(), requests)
        assertNull(c.ui.value.breakWarning)
        assertTrue("a Full day's figures are for what it would save", c.ui.value.rulesUnavailable)
        c.selectSlot("CUSTOM")
        advanceUntilIdle()
        assertNotNull(c.ui.value.timeline)
    }

    private companion object {
        const val ZONE = "Europe/London"
        const val WEDNESDAY = "2026-12-09"
        const val SATURDAY = "2026-12-12"
    }
}
