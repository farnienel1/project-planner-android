package us.projectplanner.android.data

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

class DailyOverviewInputTest {
    @Test fun aReaderBookingGetsItsInstantAsIsoUtc() {
        val row = JsonObject(mapOf("id" to JsonPrimitive("b1"), "dateMs" to JsonPrimitive(1795392000000L)))
        assertEquals(JsonPrimitive("2026-11-23T00:00:00Z"), DailyOverviewInput.withIsoDate(row)["date"])
    }

    @Test fun aBookingWithNoInstantIsOnNoDay() {
        val row = JsonObject(mapOf("id" to JsonPrimitive("b1")))
        assertEquals(JsonPrimitive(""), DailyOverviewInput.withIsoDate(row)["date"])
    }

    @Test fun theReaderShapeRoundTrips() {
        val row = JsonObject(mapOf("id" to JsonPrimitive("b1"), "date" to JsonPrimitive("2026-03-28T23:30:00.000Z")))
        val back = DailyOverviewInput.withIsoDate(DailyOverviewInput.readerShaped(row))
        assertEquals(JsonPrimitive("2026-03-28T23:30:00Z"), back["date"])
    }
}
