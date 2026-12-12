package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The tones the job page's day list (A29) colours its hours pill from, against the real packed script: one booking's
 * own `scheduleDayCell` (iOS `CanonicalBusinessEngine.scheduleDayCell`) and a firm's booking's own
 * `subcontractorScheduleCell` (iOS `CanonicalBusinessEngine.subcontractorScheduleCell`). No new wrapper: these pin the
 * existing ones' answers the list relies on (`scheduleCellKind`'s "standard", "split", "otOnly", "halfDay").
 */
@RunWith(AndroidJUnit4::class)
class JobDayListRulesTest {
    private val engine get() = TestEngine.engine

    private fun figure(paid: Double, overtime: Double, slot: String) = JsonObject(mapOf(
        "paidHours" to JsonPrimitive(paid),
        "overtimeHours" to JsonPrimitive(overtime),
        "timeSlot" to JsonPrimitive(slot),
    ))

    private suspend fun toneOf(figure: JsonObject): String? =
        engine.scheduleDayCell(JsonObject(mapOf("bookings" to JsonArray(listOf(figure)), "onLeave" to JsonPrimitive(false))))?.value?.text("tone")

    @Test fun oneBookingsToneIsTheRulebooksKind() = runTest {
        assertEquals("standard", toneOf(figure(8.0, 0.0, "FULL_DAY")))
        assertEquals("split", toneOf(figure(11.0, 3.0, "CUSTOM")))
        assertEquals("otOnly", toneOf(figure(3.0, 3.0, "CUSTOM")))
        assertEquals("halfDay", toneOf(figure(4.0, 0.0, "AM")))
    }

    @Test fun aFirmsBookingIsStandard() = runTest {
        val cell = engine.subcontractorScheduleCell(JsonObject(mapOf(
            "bookings" to JsonArray(listOf(JsonObject(mapOf(
                "timeSlot" to JsonPrimitive("CUSTOM"),
                "workStartTime" to JsonPrimitive("07:30"),
                "workEndTime" to JsonPrimitive("16:00"),
            )))),
            "day" to JsonNull,
            "dayKey" to JsonPrimitive("2026-12-08"),
        )))?.value
        assertEquals("standard", cell?.text("tone"))
        assertEquals("07:30–16:00", cell?.text("headline"))
    }
}
