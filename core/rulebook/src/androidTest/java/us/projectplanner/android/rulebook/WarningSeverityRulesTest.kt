package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The Warnings priority wrappers (WarningSeverityRules.kt, rulebook 1.137.0, P380) and the `severity` the row rules now
 * carry, against the real packed rulebook. Inputs and answers are web's own 1.137.0 test
 * (`canonical.test.ts` "1.137.0 P380") and the contract's `warningSeverityCounts` rule call.
 */
@RunWith(AndroidJUnit4::class)
class WarningSeverityRulesTest {
    private val engine get() = TestEngine.engine
    private fun <T> answered(value: T?): T = value ?: throw AssertionError("no answer")
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject
    private fun JsonObject.severity() = (this["severity"] as? JsonPrimitive)?.content

    @Test fun aRowRepeatingAKeyCountsOnceAndUnknownSeveritiesAreSkipped() = runTest {
        val rows = listOf(
            json("""{"severity":"high","resolutionKey":"b1|b2"}"""),
            json("""{"severity":"high","resolutionKey":"b1|b2"}"""),
            json("""{"severity":"high","resolutionKey":"B1|B2"}"""),
            json("""{"severity":"medium","id":"w1"}"""),
            json("""{"severity":"medium","id":"w1"}"""),
            json("""{"severity":"medium"}"""),
            json("""{"severity":"low"}"""),
            json("""{"severity":"unknown"}"""),
        )
        assertEquals(WarningSeverityCounts(high = 2, medium = 2, low = 1, total = 5), answered(engine.warningSeverityCounts(rows)))
        assertEquals(WarningSeverityCounts(0, 0, 0, 0), answered(engine.warningSeverityCounts(emptyList())))
    }

    @Test fun theLegendAndEmptyWordsAreTheIPhones() = runTest {
        assertEquals(
            "High: operative booking clashes, unbooked labour, and bookings during annual leave (approve clashes for the weekly report) · Medium: manager/admin overlaps and half-day unbooked · Low: materials and qualifications",
            answered(engine.warningsPriorityLegendText()),
        )
        assertEquals("No active warnings", answered(engine.warningsEmptyTitle()))
        assertEquals(
            "High: operative booking clashes and unbooked labour. Medium: manager/admin overlaps (tick for weekly report). Low: materials and qualifications.",
            answered(engine.warningsEmptyPriorityText()),
        )
    }

    @Test fun clashAndUnverifiedRowsCarryTheirPriority() = runTest {
        val operative = answered(engine.operativeClashGroups(json(
            """{"people":{"accounts":[{"id":"U1","email":"u1@x.com"}],"operatives":[]},
            "operativeBookings":[{"id":"b1","operativeId":"U1","dayKey":"2026-12-21","timeSlot":"FULL DAY"},
                                 {"id":"b2","operativeId":"U1","dayKey":"2026-12-21","timeSlot":"AM"}]}""",
        )))
        assertEquals("high", operative.single().severity())
        val manager = answered(engine.managerClashGroups(json(
            """{"managerIds":["M1"],"people":{"accounts":[{"id":"M1","email":"m@x.com"}],"operatives":[]},
            "managerBookings":[{"id":"MB1","userId":"M1","dayKey":"2026-12-21","timeSlot":"AM"},
                               {"id":"MB2","userId":"M1","dayKey":"2026-12-21","timeSlot":"FULL_DAY"}],
            "operativeBookings":[]}""",
        )))
        assertEquals("medium", manager.single().severity())
        val unverified = answered(engine.unverifiedOperativeRows(json(
            """{"referenceIso":"2026-09-18T11:00:00.000Z","operatives":[{"id":"OP","email":"p@x.com","name":"Pat"}],
            "people":[{"email":"p@x.com","passwordSet":false,"createdAtIso":"2026-09-16T11:00:00.000Z","isOperativeMode":true}]}""",
        )))
        assertEquals("low", unverified.single().severity())
    }
}
