package us.projectplanner.android.rulebook

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [readBookingSavePlan] (BookingSavePlanRules.kt): a well-formed plan reads whole; anything malformed is no answer
 * (null), never a save. The well-formed plans are `ruleCalls` answers of CrossPlatformContract.json (rulebook 1.124.0:
 * "clash replaced", "annual leave row confirmed", "two people, one already booked: blocked"); the malformed ones are
 * each a single change of them. The real rulebook gives them on the emulator (RuleCallsContractTest,
 * BookingSavePlanRulesTest).
 */
class BookingSavePlanReaderTest {
    private val replaced =
        """{"canBook":true,"rows":[{"requestId":"r1","personId":"U-1","dayKey":"2026-12-14","clashBookingIds":["B-9"],"leave":[],"replaceOffered":true,"replaceRefs":[{"collection":"bookings","bookingId":"B-9"}],"decision":"replace","resolved":true}],"unresolvedRequestIds":[],"blocks":[],"create":[{"requestId":"r2","personId":"U-1","dayKey":"2026-12-15","timeSlot":"CUSTOM_HOURS","workStartTime":"07:00","workEndTime":"16:00","locationId":"job-1"}],"skipSame":[],"droppedDays":[],"replace":[{"requestId":"r1","replacedIds":["B-9"],"replaced":[{"collection":"bookings","bookingId":"B-9"}]}],"bookedBy":"Unknown User","bookingGroupId":null,"everyClashingDayDropped":false}"""

    private val leave =
        """{"canBook":true,"rows":[{"requestId":"r1","personId":"U-1","dayKey":"2026-12-14","clashBookingIds":[],"leave":[{"personId":"U-1","dayKey":"2026-12-14","kind":"annual_leave","leaveId":"H-1","leaveSlot":"FULL DAY","status":"approved","label":"Annual leave booked"}],"replaceOffered":false,"replaceRefs":[],"decision":"confirm","resolved":true}],"unresolvedRequestIds":[],"blocks":[],"create":[{"requestId":"r1","personId":"U-1","dayKey":"2026-12-14","timeSlot":"CUSTOM_HOURS","workStartTime":"07:00","workEndTime":"16:00","locationId":"job-1"}],"skipSame":[],"droppedDays":[],"replace":[],"bookedBy":"Unknown User","bookingGroupId":null,"everyClashingDayDropped":false}"""

    private val blocked =
        """{"canBook":false,"rows":[],"unresolvedRequestIds":[],"blocks":[{"personKey":"U-2","name":"Bob","dayKeys":["2026-12-14"],"message":"This user already has hours booked for this day. Remove this user from the selection to continue with the booking. The user will have to be booked separately."}],"create":[],"skipSame":[],"droppedDays":[],"replace":[],"bookedBy":"Unknown User","bookingGroupId":"NEW-G","everyClashingDayDropped":false}"""

    private fun obj(text: String) = Json.parseToJsonElement(text).jsonObject

    private fun with(text: String, key: String, value: JsonElement?): JsonObject =
        JsonObject(obj(text).toMutableMap().apply { if (value == null) remove(key) else put(key, value) })

    @Test fun aReplacePlanReadsWhole() {
        val plan = readBookingSavePlan(obj(replaced))!!
        assertTrue(plan.canBook)
        val row = plan.rows.single()
        assertEquals("r1", row.requestId)
        assertEquals(listOf("B-9"), row.clashBookingIds)
        assertTrue(row.replaceOffered)
        assertEquals(listOf(BookingRef("bookings", "B-9")), row.replaceRefs)
        assertEquals(BookingConflictDecision.REPLACE, row.decision)
        assertTrue(row.resolved)
        assertEquals(listOf("r2"), plan.createRequestIds)
        // A create request comes back exactly as it was given.
        assertEquals(obj(replaced)["create"]!!.jsonArray[0], plan.create.single())
        assertEquals(listOf(PlannedBookingReplace("r1", listOf("B-9"), listOf(BookingRef("bookings", "B-9")))), plan.replace)
        assertEquals("Unknown User", plan.bookedBy)
        assertNull(plan.bookingGroupId)
    }

    @Test fun aLeaveRowReadsItsLeave() {
        val row = readBookingSavePlan(obj(leave))!!.rows.single()
        assertEquals("H-1", row.leave.single().leaveId)
        assertEquals("Annual leave booked", row.leave.single().label)
        assertFalse(row.replaceOffered)
        assertEquals(BookingConflictDecision.CONFIRM, row.decision)
    }

    @Test fun aBlockedPlanReadsItsBlocksAndGroup() {
        val plan = readBookingSavePlan(obj(blocked))!!
        assertFalse(plan.canBook)
        assertEquals(MultiPersonBookingBlock("U-2", "Bob", listOf("2026-12-14"), obj(blocked)["blocks"]!!.jsonArray[0].jsonObject["message"]!!.let { (it as JsonPrimitive).content }), plan.blocks.single())
        assertEquals("NEW-G", plan.bookingGroupId)
    }

    @Test fun everyClashingDayDroppedIsThePlans() {
        assertFalse(readBookingSavePlan(obj(replaced))!!.everyClashingDayDropped)
        assertTrue(readBookingSavePlan(with(replaced, "everyClashingDayDropped", JsonPrimitive(true)))!!.everyClashingDayDropped)
        assertNull(readBookingSavePlan(with(replaced, "everyClashingDayDropped", JsonPrimitive("true"))))
    }

    @Test fun anUndecidedRowReadsWithNoDecision() {
        val rows = obj(replaced)["rows"]!!.jsonArray
        val undecided = JsonObject(rows[0].jsonObject + ("decision" to JsonNull) + ("resolved" to JsonPrimitive(false)))
        val plan = readBookingSavePlan(with(replaced, "rows", JsonArray(listOf(undecided))))!!
        assertNull(plan.rows.single().decision)
        assertFalse(plan.rows.single().resolved)
    }

    @Test fun anythingMalformedIsNoAnswer() {
        assertNull(readBookingSavePlan(null))
        assertNull(readBookingSavePlan(JsonNull))
        assertNull(readBookingSavePlan(JsonPrimitive("plan")))
        for (key in listOf("canBook", "rows", "unresolvedRequestIds", "blocks", "create", "skipSame", "droppedDays", "replace", "bookedBy", "everyClashingDayDropped")) {
            assertNull(key, readBookingSavePlan(with(replaced, key, null)))
        }
        assertNull(readBookingSavePlan(with(replaced, "canBook", JsonPrimitive("true"))))
        assertNull(readBookingSavePlan(with(replaced, "bookingGroupId", JsonPrimitive(3))))
        assertNull(readBookingSavePlan(with(replaced, "create", JsonArray(listOf(JsonPrimitive("r2"))))))
        assertNull(readBookingSavePlan(with(replaced, "skipSame", JsonArray(listOf(JsonPrimitive(1))))))
        val row = obj(replaced)["rows"]!!.jsonArray[0].jsonObject
        for (key in listOf("requestId", "personId", "dayKey", "clashBookingIds", "leave", "replaceOffered", "replaceRefs", "resolved")) {
            val broken = JsonObject(row - key)
            assertNull(key, readBookingSavePlan(with(replaced, "rows", JsonArray(listOf(broken)))))
        }
        val badRef = JsonObject(row + ("replaceRefs" to JsonArray(listOf(obj("""{"collection":"bookings"}""")))))
        assertNull(readBookingSavePlan(with(replaced, "rows", JsonArray(listOf(badRef)))))
        val badDecision = JsonObject(row + ("decision" to JsonPrimitive(1)))
        assertNull(readBookingSavePlan(with(replaced, "rows", JsonArray(listOf(badDecision)))))
        assertNull(readBookingSavePlan(with(blocked, "blocks", JsonArray(listOf(obj("""{"personKey":"U-2","name":"Bob","dayKeys":["2026-12-14"]}"""))))))
        assertNull(readBookingSavePlan(with(replaced, "droppedDays", JsonArray(listOf(obj("""{"requestId":"r1","personId":"U-1"}"""))))))
        assertNull(readBookingSavePlan(with(replaced, "replace", JsonArray(listOf(obj("""{"requestId":"r1","replacedIds":["B-9"]}"""))))))
    }
}
