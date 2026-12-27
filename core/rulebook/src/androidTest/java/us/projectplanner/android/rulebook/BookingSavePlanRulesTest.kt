package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The booking save plan wrappers (BookingSavePlanRules.kt) answer from the real packed rulebook (1.124.0). Every
 * `bookingSavePlan` entry of CrossPlatformContract.json's `ruleCalls` goes through the wrapper and reads back as the
 * contract's answer; the other answers were taken with node from the same pack. iOS twins: `bookingSavePlan` not yet
 * (iOS hand-off v1.123.0); the others `CanonicalBusinessEngine`'s functions of the same names.
 */
@RunWith(AndroidJUnit4::class)
class BookingSavePlanRulesTest {
    private val engine get() = TestEngine.engine

    private fun obj(text: String) = Json.parseToJsonElement(text).jsonObject

    @Test fun everyContractPlanReadsThroughTheWrapper() = runTest {
        val entries = TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray.map { it.jsonObject }
            .filter { it.getValue("function").jsonPrimitive.content == "bookingSavePlan" }
        assertTrue("bookingSavePlan entries: ${entries.size}", entries.size >= 7)
        for (e in entries) {
            val name = e.getValue("name").jsonPrimitive.content
            val plan = engine.bookingSavePlan(e.getValue("input").jsonObject)
            assertNotNull(name, plan)
            assertEquals(name, readBookingSavePlan(e.getValue("expected")), plan)
        }
    }

    @Test fun aClashIsARowUntilItHasADecision() = runTest {
        val input = obj(
            """{"requests":[{"requestId":"r1","personId":"U-1","dayKey":"2026-12-14","timeSlot":"CUSTOM_HOURS","workStartTime":"07:00","workEndTime":"16:00","locationId":"job-1"}],"existing":[{"id":"B-9","collection":"bookings","personId":"u-1","dayKey":"2026-12-14","timeSlot":"CUSTOM_HOURS","workStartTime":"08:00","workEndTime":"12:00","locationId":"job-2","mayDelete":true}],"booker":{"firstName":"Sam","surname":"Lee"}}""",
        )
        val undecided = engine.bookingSavePlan(input)!!
        assertFalse(undecided.canBook)
        assertEquals(listOf("r1"), undecided.unresolvedRequestIds)
        assertEquals(listOf(BookingRef("bookings", "B-9")), undecided.rows.single().replaceRefs)
        assertEquals("Sam Lee", undecided.bookedBy)

        val replaced = engine.bookingSavePlan(JsonObject(input + ("decisions" to obj("""{"r1":"replace"}"""))))!!
        assertTrue(replaced.canBook)
        assertEquals(listOf(PlannedBookingReplace("r1", listOf("B-9"), listOf(BookingRef("bookings", "B-9")))), replaced.replace)
    }

    @Test fun theSameBookingIsRecognisedWhateverTheTimeAndIdForm() = runTest {
        val a = obj("""{"personId":"U-1","dayKey":"2026-12-14","timeSlot":"CUSTOM_HOURS","workStartTime":"07:00","workEndTime":"16:00","locationId":"job-1"}""")
        assertEquals(true, engine.isSameBookingRequest(a, JsonObject(a + obj("""{"workStartTime":"7:00","locationId":"JOB-1"}"""))))
        assertEquals(false, engine.isSameBookingRequest(a, JsonObject(a + obj("""{"workEndTime":"15:00"}"""))))
        // Saved, then only the break or the overtime rate changed: another booking, so the person is asked about it.
        assertEquals(false, engine.isSameBookingRequest(a, JsonObject(a + obj("""{"isBreakRemoved":true}"""))))
        assertEquals(false, engine.isSameBookingRequest(a, JsonObject(a + obj("""{"otMultiplierOverride":1.5}"""))))
        assertEquals("u-1|2026-12-14|CUSTOM||job-1||420|960|", engine.bookingRequestIdentity(a))
    }

    @Test fun someoneAlreadyBookedBlocksABookingForMoreThanOnePerson() = runTest {
        val bookings = """"dayKeys":["2026-12-14"],"bookings":[{"personId":"U-2","dayKey":"2026-12-14","status":"Confirmed","id":"B-1"}]"""
        val two = engine.multiPersonBookingBlocks(obj(
            """{"people":[{"personKey":"U-1","name":"Ann","ids":["U-1"]},{"personKey":"U-2","name":"Bob","ids":["U-2"]}],$bookings}""",
        ))!!
        assertEquals(listOf(MultiPersonBookingBlock("U-2", "Bob", listOf("2026-12-14"), MESSAGE)), two)
        assertEquals(emptyList<MultiPersonBookingBlock>(), engine.multiPersonBookingBlocks(obj("""{"people":[{"personKey":"U-2","name":"Bob","ids":["U-2"]}],$bookings}""")))
    }

    @Test fun theWordsAreTheRulebooks() = runTest {
        assertEquals(MESSAGE, engine.multiPersonAlreadyBookedMessage())
        assertEquals("Remove", engine.multiPersonAlreadyBookedRemoveLabel())
        assertEquals("Replace", engine.bookingReplaceLabel())
        assertEquals("Replace the existing booking with this one", engine.bookingReplaceHelp())
        assertEquals("replaces the existing booking", engine.bookingReplaceChosenText())
        assertEquals("Saved on this phone. Pending sync — the server has not confirmed it yet.", engine.writeTimedOutMessage())
        // The decision names Kotlin passes are the rulebook's `BOOKING_CONFLICT_DECISIONS`.
        assertEquals(
            listOf(BookingConflictDecision.CONFIRM, BookingConflictDecision.DROP, BookingConflictDecision.REPLACE),
            engine.constantStrings("BOOKING_CONFLICT_DECISIONS"),
        )
    }

    @Test fun aBookingSaveSharesOneShortBudget() = runTest {
        assertEquals(BookingWriteTimings(2.0, 15.0), engine.bookingWriteTimings())
        assertEquals(2.0, engine.bookingWriteWaitSeconds(2.0, 0.0, timedOut = false)!!, 0.0)
        assertEquals(1.0, engine.bookingWriteWaitSeconds(2.0, 3.5, timedOut = false)!!, 0.0)
        assertEquals(1.0, engine.bookingWriteWaitSeconds(2.0, 10.0, timedOut = false)!!, 0.0)
        assertEquals(1.0, engine.bookingWriteWaitSeconds(2.0, 0.0, timedOut = true)!!, 0.0)
    }

    @Test fun aNewLabourBookingIsFiledUnderTheLoginAccountOfItsOperativesRow() = runTest {
        val context = Json.parseToJsonElement(
            """{"organizationId":"o1","operatives":[{"id":"OP-1","data":{"id":"OP-1","email":"ann@x.test","isActive":true}}],""" +
                """"users":[{"id":"U-1","data":{"organizationId":"o1","email":"ann@x.test","ghost":false,"passwordSet":true,""" +
                """"isActive":true,"firstName":"Ann","surname":"Ay"}}],"matchUsersByEmail":true}""",
        ).jsonObject
        assertEquals("U-1", engine.bookingPersonIdForWrite(context, "OP-1"))
        assertEquals("OP-9", engine.bookingPersonIdForWrite(context, "OP-9"))
        assertEquals("", engine.bookingPersonIdForWrite(context, ""))
    }

    private companion object {
        const val MESSAGE =
            "This user already has hours booked for this day. Remove this user from the selection to continue with the booking. The user will have to be booked separately."
    }
}
