package us.projectplanner.android.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine

/**
 * The overtime cog sheet's start (`OvertimeChoices.cogStart`) asks `overtimeRateControl({ booking, organization,
 * timeZone })` through the one wrapper in OvertimeRules.kt (known issue #110) and shows the rulebook's rate rows; the times and
 * rate it opens at are `overtimeCogStart`'s, and what is saved goes to the rulebook with the booking and the request line (1.167.0).
 */
class OvertimeCogStartTest {
    /**
     * Answers `overtimeRateControl` with [control] (null: no answer), `bookingWheelTimes` with [wheels], `overtimeCogStart` with
     * [opens] and the rest with [others], and records what was sent.
     */
    private class Recording(
        private val control: JsonObject?, private val wheels: JsonObject? = null, private val opens: JsonObject? = null, private val others: Map<String, JsonElement> = emptyMap(),
    ) : RulebookEngine {
        val asked = mutableListOf<RuleCall>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = batch(listOf(RuleCall(function, args))).single()
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map {
            asked += it
            val answer = when (it.function) {
                "overtimeRateControl" -> control
                "bookingWheelTimes" -> wheels
                "overtimeCogStart" -> opens
                "formatOverviewHours" -> (it.args.single() as JsonPrimitive).content.let { hours -> others["hours $hours"] ?: JsonPrimitive(hours.removeSuffix(".0")) }
                else -> others[it.function]
            }
            answer?.let { value -> RuleAnswer.Value(value) } ?: RuleAnswer.NoAnswer("test: ${it.function}")
        }
    }

    private fun obj(text: String) = Json.parseToJsonElement(text).jsonObject

    private val booking = obj(
        """{"id":"b1","collection":"bookings","personId":"op1","dayKey":"2026-12-08","timeSlot":"CUSTOM_HOURS","workStartTime":"07:00",
           "workEndTime":"18:00","isBreakRemoved":false,"otMultiplierOverride":2,"status":"Confirmed","jobId":"job1","jobNumber":"J-1","jobName":"Job"}""",
    )
    private val organization = obj("""{"name":"Acme Build","countryCode":"GB"}""")
    private val page = OvertimePage(
        personId = "op1", personName = "Ollie Op", visible = true, mine = true, rangeStart = "2026-11-26", rangeEnd = "2026-12-25",
        rangeTitle = "26 Nov – 25 Dec", organization = organization, timeZone = "Europe/London",
    )

    @Test fun theCogAsksTheRateControlWithTheBookingOrganisationAndZone() = runTest {
        val engine = Recording(control, wheels("07:00", "18:00"), opens("07:00", "18:00", 2.0))
        val start = OvertimeChoices(engine).cogStart(page, booking, null)!!
        val sent = engine.asked.single { it.function == "overtimeRateControl" }
        assertEquals(
            JsonArray(listOf(JsonObject(mapOf(
                "booking" to booking,
                "organization" to organization,
                "timeZone" to JsonPrimitive("Europe/London"),
            )))),
            sent.args,
        )
        assertEquals(JsonArray(listOf(input(null))), engine.asked.single { it.function == "overtimeCogStart" }.args)
        assertEquals(OvertimeCogStart("07:00", "18:00", 2.0, "Organisation (×1.5)", steps, steps.associateWith { "$it".removeSuffix(".0") }, bookingMultiplier = 2.0), start)
    }

    /** The rates read as the rulebook writes them (`formatOverviewHours`; its own answers, node), a stored one that is no step too: 1.005 is "1", not "1.01". */
    @Test fun everyRateIsWrittenByTheRulebook() = runTest {
        for ((stored, text) in listOf(22.125 to "22.13", 22.135 to "22.14", 1.005 to "1")) {
            val engine = Recording(control, wheels("07:00", "18:00"), opens("07:00", "18:00", stored), mapOf("hours $stored" to JsonPrimitive(text)))
            val start = OvertimeChoices(engine).cogStart(page, booking, null)!!
            assertEquals(steps + stored, start.rateTexts.keys.toList())
            assertEquals(listOf(text, "1.25"), listOf(start.rateTexts[stored], start.rateTexts[1.25]))
        }
    }

    private val steps = listOf(1.0, 1.25, 1.5, 1.75, 2.0, 2.25, 2.5, 2.75, 3.0)

    private val control = obj(
        """{"show":true,"organizationMultiplier":1.5,"organizationLabel":"Organisation (×1.5)","customMultiplier":2,
           "steps":[1,1.25,1.5,1.75,2,2.25,2.5,2.75,3]}""",
    )

    /** What the person asked for on the line being decided: other times and rate than the booking's. */
    private val requestLine = obj("""{"bookingId":"b1","action":"edit","proposedStart":"07:10","proposedEnd":"18:50","proposedMultiplier":1.5}""")

    private fun opens(start: String, end: String, multiplier: Double?) = JsonObject(
        mapOf("start" to JsonPrimitive(start), "end" to JsonPrimitive(end), "multiplier" to (multiplier?.let(::JsonPrimitive) ?: JsonNull)),
    )

    private fun input(line: JsonObject?) = JsonObject(mapOf("booking" to booking, "requestLine" to (line ?: JsonNull)))

    private fun wheels(start: String, end: String, midnight: Boolean = false) =
        obj("""{"start":"$start","end":"$end","startMoved":false,"endMoved":$midnight,"midnightFinish":$midnight}""")

    /** The Finish list has 24:00 only when the rulebook says the booking finishes then (`midnightFinish`, 1.166.0). */
    @Test fun finishOffersMidnightOnlyWhenTheRulebookSaysSo() = runTest {
        val midnight = Recording(control, wheels("07:00", "23:45", midnight = true), opens("07:00", "24:00", null))
        val start = OvertimeChoices(midnight).cogStart(page, JsonObject(booking + ("workEndTime" to JsonPrimitive("24:00"))), null)!!
        assertEquals("24:00" to true, start.end to start.midnightFinish)
        assertEquals(JsonArray(listOf("07:00", "24:00").map(::JsonPrimitive)), midnight.asked.single { it.function == "bookingWheelTimes" }.args)
        assertEquals(false, OvertimeChoices(Recording(control, wheels("07:00", "18:00"), opens("07:00", "18:00", null))).cogStart(page, booking, null)!!.midnightFinish)
    }

    /** Whoever decides a request starts at what the person asked for, as the rulebook gives it, not at the booking. */
    @Test fun decidingARequestOpensAtWhatThePersonAskedFor() = runTest {
        val engine = Recording(control, wheels("07:15", "18:45"), opens("07:10", "18:50", 1.5))
        val start = OvertimeChoices(engine).cogStart(page, booking, requestLine)!!
        assertEquals(Triple("07:10", "18:50", 1.5), Triple(start.start, start.end, start.multiplier))
        assertEquals(JsonArray(listOf(input(requestLine))), engine.asked.single { it.function == "overtimeCogStart" }.args)
        assertEquals(JsonArray(listOf("07:10", "18:50").map(::JsonPrimitive)), engine.asked.single { it.function == "bookingWheelTimes" }.args)
    }

    /** The booking's own custom rate stays on offer beside the one the request asks for, both written by the rulebook. */
    @Test fun decidingARequestKeepsTheBookingsOwnRateOnOffer() = runTest {
        val custom = JsonObject(booking + ("otMultiplierOverride" to JsonPrimitive(1.65)))
        val start = OvertimeChoices(Recording(control, wheels("07:15", "18:45"), opens("07:10", "18:50", 1.3))).cogStart(page, custom, requestLine)!!
        assertEquals(1.3 to 1.65, start.multiplier to start.bookingMultiplier)
        assertEquals(listOf("1.65", "1.3"), listOf(start.rateTexts[1.65], start.rateTexts[1.3]))
        val none = OvertimeChoices(Recording(control, wheels("07:15", "18:45"), opens("07:10", "18:50", 1.3))).cogStart(page, JsonObject(booking - "otMultiplierOverride"), requestLine)!!
        assertNull(none.bookingMultiplier)
    }

    /** The preview, the check before saving and the saved choice all get the times the change starts from. */
    @Test fun theRulebookGetsTheTimesTheChangeStartsFrom() = runTest {
        val refused = "Start and finish times go in quarter hours (for example 07:30 or 07:45)."
        val engine = Recording(
            control, others = mapOf(
                "overtimeCogPreview" to JsonObject(emptyMap()), "overtimeEditValidationError" to JsonPrimitive(refused),
                "overtimeChoiceAfter" to obj("""{"mark":"none","edit":null}"""), "overtimeLineChoice" to JsonNull,
            ),
        )
        val choices = OvertimeChoices(engine)
        fun sent(function: String) = engine.asked.last { it.function == function }.args

        choices.cogPreview(page, booking, requestLine, "07:10", "18:50", 2.0)
        assertEquals(requestLine, (sent("overtimeCogPreview").single() as JsonObject)["requestLine"])
        assertEquals(refused, choices.cogError(booking, requestLine, "07:20", "18:50", 2.0)!!.value)
        assertEquals(
            Json.parseToJsonElement("""[{"start":"07:20","end":"18:50","multiplier":2.0},[{"start":"07:00","end":"18:00"},{"start":"07:10","end":"18:50"}]]"""),
            sent("overtimeEditValidationError"),
        )
        choices.cogError(booking, null, "07:20", "18:50", null)
        assertEquals(Json.parseToJsonElement("""[{"start":"07:00","end":"18:00"}]"""), sent("overtimeEditValidationError")[1])

        choices.decideCog(JsonObject(emptyMap()), "b1", booking, requestLine, "07:10", "18:50", 2.0)
        val decided = sent("overtimeChoiceAfter")[1] as JsonObject
        assertEquals(listOf(JsonPrimitive("cog"), booking, requestLine), listOf(decided["kind"], decided["booking"], decided["requestLine"]))
        val line = OvertimeLineItem(obj("""{"bookingId":"b1","collection":"bookings"}"""), booking, OvertimeWork.REQUEST)
        assertEquals(true, choices.cog(line, JsonObject(emptyMap()), "07:15", "18:00", null) is OvertimeChoiceStep.Updated)
        val own = sent("overtimeChoiceAfter")[1] as JsonObject
        assertEquals(listOf(booking, JsonNull), listOf(own["booking"], own["requestLine"]))
    }

    @Test fun noRulebookAnswerGivesNoSheet() = runTest {
        val opens = opens("07:00", "18:00", null)
        assertNull(OvertimeChoices(Recording(null, wheels("07:00", "18:00"), opens)).cogStart(page, booking, null))
        assertNull(OvertimeChoices(Recording(control, null, opens)).cogStart(page, booking, null))
        assertNull("no times of our own", OvertimeChoices(Recording(control, wheels("07:00", "18:00"))).cogStart(page, booking, null))
        assertNull(OvertimeChoices(Recording(control)).cogError(booking, null, "07:00", "18:00", null))
    }
}
