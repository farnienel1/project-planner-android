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
 * Your own leave changes' wrappers (LeaveOwnChangeRules.kt, RULEBOOK §9 "Your own leave changes", web P57) answer from
 * the real packed rulebook. The expected answers are what node printed from the same packed script (1.125.0, 17 Dec).
 */
@RunWith(AndroidJUnit4::class)
class LeaveOwnChangeRulesTest {
    private val engine get() = TestEngine.engine
    private val zone = "Europe/London"

    private fun obj(text: String) = Json.parseToJsonElement(text).jsonObject

    private val am = obj("""{"id":"H1","startDayKey":"2026-12-21","endDayKey":"2026-12-21","timeSlot":"AM","status":"approved"}""")
    private val otherAm = obj("""{"id":"H2","startDayKey":"2026-12-22","endDayKey":"2026-12-22","timeSlot":"AM","status":"approved"}""")

    @Test fun bothChangesAreOnlineOnly() = runTest {
        assertEquals(OfflineAvailability.ONLINE_ONLY, engine.offlineAvailability(OwnLeaveChangeAction.CANCEL_REQUEST))
        assertEquals(OfflineAvailability.ONLINE_ONLY, engine.offlineAvailability(OwnLeaveChangeAction.CHANGE_SLOT))
    }

    @Test fun aCancellationRequestIsTheMomentAndWhoAsked() = runTest {
        assertEquals(
            Answered(LeaveChangeFields(
                set = JsonObject(mapOf("cancellationRequestedAt" to JsonPrimitive(1797811200000L), "cancellationRequestedByUserId" to JsonPrimitive("uid-ann"))),
                timestampFields = listOf("cancellationRequestedAt"),
                withWriteMetadata = true,
            )),
            engine.holidayCancellationRequestWriteFields("uid-ann", 1797811200000L),
        )
        // No user: the rulebook writes nothing.
        assertEquals(Answered<LeaveChangeFields>(null), engine.holidayCancellationRequestWriteFields("  ", 1797811200000L))
    }

    @Test fun aSlotChangeWritesOnlyTheSlotAndNothingWhenUnchanged() = runTest {
        assertEquals(
            Answered(LeaveChangeFields(JsonObject(mapOf("timeSlot" to JsonPrimitive("PM"))), emptyList(), withWriteMetadata = true)),
            engine.holidaySlotChangeWriteFields(HolidayTimeSlot.PM, HolidayTimeSlot.AM),
        )
        assertEquals(
            Answered(LeaveChangeFields(JsonObject(mapOf("timeSlot" to JsonPrimitive("FULL DAY"))), emptyList(), withWriteMetadata = true)),
            engine.holidaySlotChangeWriteFields(HolidayTimeSlot.FULL_DAY, HolidayTimeSlot.PM),
        )
        assertEquals(Answered<LeaveChangeFields>(null), engine.holidaySlotChangeWriteFields(HolidayTimeSlot.AM, HolidayTimeSlot.AM))
        assertEquals(Answered<LeaveChangeFields>(null), engine.holidaySlotChangeWriteFields("Evening", HolidayTimeSlot.AM))
    }

    @Test fun aLongerDayTheYearHasNoDaysForIsRefused() = runTest {
        val balance = obj("""{"timeZone":"$zone","annualLeaveEnabled":true,"daysPerYear":1}""")
        assertEquals(
            Answered("In Jan 2026 – Dec 2026 you have 0 days of annual leave left; changing to FULL DAY would need 0.5 more days than you have available."),
            engine.leaveSlotIncreaseCheck(am, HolidayTimeSlot.FULL_DAY, listOf(am, otherAm), balance),
        )
        // AM to PM is no longer day: never refused.
        assertEquals(Answered<String>(null), engine.leaveSlotIncreaseCheck(am, HolidayTimeSlot.PM, listOf(am, otherAm), balance))
    }

    @Test fun aLongerDayWithDaysLeftMayBeSaved() = runTest {
        val balance = obj("""{"timeZone":"$zone","annualLeaveEnabled":true,"daysPerYear":20}""")
        assertEquals(Answered<String>(null), engine.leaveSlotIncreaseCheck(am, HolidayTimeSlot.FULL_DAY, listOf(am), balance))
    }

    @Test fun theRefusalsWords() = runTest {
        assertEquals(
            "In Jan 2026 – Dec 2026 you have 0.5 days of annual leave left; changing to FULL DAY would need 1 more days than you have available.",
            engine.leaveSlotIncreaseRefusalText("Jan 2026 – Dec 2026", 0.5, 1.0, HolidayTimeSlot.FULL_DAY),
        )
    }

    @Test fun theApproversCancellationNotice() = runTest {
        val notice = engine.holidayRequestNotice("uid-boss", "H1", "Ann Lee", "2026-12-21", "2026-12-21", cancellation = true)?.value
        assertEquals("Annual Leave Cancellation", notice?.title)
        assertEquals("Ann Lee requested annual leave cancellation 21 Dec 2026 – 21 Dec 2026. Tap to review.", notice?.message)
        assertEquals("H1", notice?.relatedId)
    }
}
