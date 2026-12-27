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
 * contract's answer; the other answers were taken with node from the same pack (the 1.200.1 ones from web's lib/canonical source). iOS twins: `bookingSavePlan` not yet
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
            val input = e.getValue("input").jsonObject
            val expected = readBookingSavePlan(e.getValue("expected"))!!
            // A choice the contract gives alone goes, as the app sends it, with the bookings of its row (a person who is stopped has none).
            val decisions = (input["decisions"] as? JsonObject).orEmpty().mapValues { (id, given) ->
                if (given is JsonObject) BookingConflictAnswer(given.getValue("value").jsonPrimitive.content, given.getValue("bookingIds").jsonArray.map { it.jsonPrimitive.content })
                else BookingConflictAnswer(given.jsonPrimitive.content, expected.rows.firstOrNull { it.requestId == id }?.clashBookingIds.orEmpty())
            }
            val plan = engine.bookingSavePlan(input, decisions)
            assertNotNull(name, plan)
            assertEquals(name, expected, plan)
        }
    }

    @Test fun aClashIsARowUntilItHasADecision() = runTest {
        val input = obj(
            """{"requests":[{"requestId":"r1","personId":"U-1","dayKey":"2026-12-14","timeSlot":"CUSTOM_HOURS","workStartTime":"07:00","workEndTime":"16:00","locationId":"job-1"}],"existing":[{"id":"B-9","collection":"bookings","personId":"u-1","dayKey":"2026-12-14","timeSlot":"CUSTOM_HOURS","workStartTime":"08:00","workEndTime":"12:00","locationId":"job-2","mayDelete":true}],"booker":{"firstName":"Sam","surname":"Lee"}}""",
        )
        val undecided = engine.bookingSavePlan(input, emptyMap())!!
        assertFalse(undecided.canBook)
        assertEquals(listOf("r1"), undecided.unresolvedRequestIds)
        assertEquals(listOf(BookingRef("bookings", "B-9")), undecided.rows.single().replaceRefs)
        assertEquals("Sam Lee", undecided.bookedBy)

        val replaced = engine.bookingSavePlan(input, mapOf("r1" to BookingConflictAnswer(BookingConflictDecision.REPLACE, listOf("B-9"))))!!
        assertTrue(replaced.canBook)
        assertEquals(listOf(PlannedBookingReplace("r1", listOf("B-9"), listOf(BookingRef("bookings", "B-9")))), replaced.replace)
    }

    /** §5, 1.200.1 (P964): by value, the bookings it was given for and the bookings there now. */
    @Test fun anAnswerHoldsForTheBookingsItWasGivenFor() = runTest {
        fun booking(id: String, start: String, end: String) =
            """{"id":"$id","collection":"bookings","personId":"OP-1","dayKey":"2026-12-14","timeSlot":"CUSTOM_HOURS","workStartTime":"$start","workEndTime":"$end","locationId":"job-2","mayDelete":true}"""
        val first = booking("B-9", "08:00", "12:00")
        val both = "$first,${booking("B-10", "13:00", "15:00")}"
        suspend fun plan(existing: String, value: String, vararg givenFor: String) = engine.bookingSavePlan(
            obj("""{"requests":[{"requestId":"r1","personId":"OP-1","dayKey":"2026-12-14","timeSlot":"CUSTOM_HOURS","workStartTime":"07:30","workEndTime":"16:00","locationId":"job-1"}],"existing":[$existing],"timeZone":"Europe/London"}"""),
            mapOf("r1" to BookingConflictAnswer(value, givenFor.toList())),
        )!!
        suspend fun decision(existing: String, value: String, vararg givenFor: String) =
            plan(existing, value, *givenFor).let { plan -> plan.rows.single().let { it.decision to it.resolved } to plan.canBook }
        val asked = (null to false) to false
        assertEquals(("confirm" to true) to true, decision(first, "confirm", "B-9"))
        assertEquals("one came in", asked, decision(both, "confirm", "B-9"))
        assertEquals("one went again", ("confirm" to true) to true, decision(first, "confirm", "b-9", "B-10"))
        assertEquals(("replace" to true) to true, decision(both, "replace", "B-9", "B-10"))
        assertEquals("one came in", asked, decision(both, "replace", "B-9"))
        assertEquals("Replace is for exactly those", asked, decision(first, "replace", "B-9", "B-10"))
        assertEquals("the day is dropped whatever is there", ("drop" to true) to false, decision(both, "drop", "B-9"))
        assertEquals(emptyList<PlannedBookingReplace>(), plan(both, "replace", "B-9").replace)
        assertEquals(listOf("B-9", "B-10"), plan(both, "replace", "B-9", "B-10").replace.single().replacedIds)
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
