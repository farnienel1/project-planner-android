package us.projectplanner.android.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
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
 * timeZone })` through the one wrapper in OvertimeRules.kt (known issue #110) and shows the rulebook's rate rows.
 */
class OvertimeCogStartTest {
    /**
     * Answers `overtimeRateControl` with [control] (null: no answer) and `bookingWheelTimes` with [wheels], and records
     * what was sent.
     */
    private class Recording(private val control: JsonObject?, private val wheels: JsonObject? = null) : RulebookEngine {
        val asked = mutableListOf<RuleCall>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = batch(listOf(RuleCall(function, args))).single()
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map {
            asked += it
            val answer = when (it.function) {
                "overtimeRateControl" -> control
                "bookingWheelTimes" -> wheels
                else -> null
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
        val engine = Recording(control, wheels("07:00", "18:00"))
        val start = OvertimeChoices(engine).cogStart(page, booking)!!
        val sent = engine.asked.single { it.function == "overtimeRateControl" }
        assertEquals(
            JsonArray(listOf(JsonObject(mapOf(
                "booking" to booking,
                "organization" to organization,
                "timeZone" to JsonPrimitive("Europe/London"),
            )))),
            sent.args,
        )
        assertEquals(OvertimeCogStart("07:00", "18:00", 2.0, "Organisation (×1.5)", listOf(1.0, 1.25, 1.5, 1.75, 2.0, 2.25, 2.5, 2.75, 3.0)), start)
    }

    private val control = obj(
        """{"show":true,"organizationMultiplier":1.5,"organizationLabel":"Organisation (×1.5)","customMultiplier":2,
           "steps":[1,1.25,1.5,1.75,2,2.25,2.5,2.75,3]}""",
    )

    private fun wheels(start: String, end: String, midnight: Boolean = false) =
        obj("""{"start":"$start","end":"$end","startMoved":false,"endMoved":$midnight,"midnightFinish":$midnight}""")

    /** The Finish list has 24:00 only when the rulebook says the booking finishes then (`midnightFinish`, 1.166.0). */
    @Test fun finishOffersMidnightOnlyWhenTheRulebookSaysSo() = runTest {
        val midnight = Recording(control, wheels("07:00", "23:45", midnight = true))
        val start = OvertimeChoices(midnight).cogStart(page, JsonObject(booking + ("workEndTime" to JsonPrimitive("24:00"))))!!
        assertEquals("24:00" to true, start.end to start.midnightFinish)
        assertEquals(JsonArray(listOf("07:00", "24:00").map(::JsonPrimitive)), midnight.asked.single { it.function == "bookingWheelTimes" }.args)
        assertEquals(false, OvertimeChoices(Recording(control, wheels("07:00", "18:00"))).cogStart(page, booking)!!.midnightFinish)
    }

    @Test fun noRulebookAnswerGivesNoSheet() = runTest {
        assertNull(OvertimeChoices(Recording(null, wheels("07:00", "18:00"))).cogStart(page, booking))
        assertNull(OvertimeChoices(Recording(control)).cogStart(page, booking))
    }
}
