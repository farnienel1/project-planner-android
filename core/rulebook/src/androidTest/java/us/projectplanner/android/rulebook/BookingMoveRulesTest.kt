package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** The wrappers a job move asks (BookingMoveRules.kt), against the real packed rulebook. */
@RunWith(AndroidJUnit4::class)
class BookingMoveRulesTest {
    private val engine get() = TestEngine.engine

    private fun text(vararg pairs: Pair<String, String?>) = JsonObject(pairs.associate { (k, v) -> k to (v?.let(::JsonPrimitive) ?: JsonNull) })

    @Test fun aBookingStoresTheCollectionItsJobIsIn() = runTest {
        assertEquals(text("jobCollection" to "smallWorks"), engine.bookingJobCollectionFields("bookings", "smallWorks", null))
        assertEquals(text("jobCollection" to "projects"), engine.bookingJobCollectionFields("managerSiteBookings", "projects", "project"))
        // A manager schedule booking that is not on a job stores none.
        assertEquals(text(), engine.bookingJobCollectionFields("managerSiteBookings", "projects", "office"))
    }

    @Test fun onlyBookingsThatOverlapClash() = runTest {
        fun booking(id: String, dayKey: String, start: String, end: String, status: String? = null) =
            text("id" to id, "dayKey" to dayKey, "timeSlot" to "CUSTOM_HOURS", "workStartTime" to start, "workEndTime" to end, "status" to status)
        val policy = JsonObject(mapOf("standardDayStart" to JsonPrimitive("07:30"), "standardDayEnd" to JsonPrimitive("16:00")))
        val clashing = engine.bookingRequestClashIds(
            request = text("dayKey" to "2026-12-09", "timeSlot" to "CUSTOM_HOURS", "workStartTime" to "08:00", "workEndTime" to "12:00"),
            existing = listOf(
                booking("over", "2026-12-09", "11:00", "15:00"),
                booking("touching", "2026-12-09", "12:00", "15:00"),
                booking("cancelled", "2026-12-09", "08:00", "12:00", status = "Cancelled"),
                booking("night-before", "2026-12-08", "22:00", "09:00"),
                booking("day-before", "2026-12-08", "08:00", "12:00"),
            ),
            day = policy,
        )
        assertEquals(listOf("over", "night-before"), clashing)
    }
}
