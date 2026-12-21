package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The leave clash wrappers (BookingLeaveRules.kt, known issue #56) answer from the real packed rulebook: RULEBOOK 1.16.0
 * §5, §9, 1.101.0 §11, 1.104.0. Every expected value was checked with node against canonical-business.js 1.122.2.
 * Wednesday 2026-12-09 on a 07:30–16:00 day (leave halves 07:30–11:45 / 11:45–16:00).
 */
@RunWith(AndroidJUnit4::class)
class BookingLeaveRulesTest {
    private val engine get() = TestEngine.engine
    private val zone = "Europe/London"
    private val day = "2026-12-09"

    private fun obj(vararg pairs: Pair<String, Any?>) = JsonObject(pairs.associate { (k, v) -> k to json(v) })

    private fun json(v: Any?): JsonElement = when (v) {
        null -> JsonNull
        is JsonElement -> v
        is String -> JsonPrimitive(v)
        is Number -> JsonPrimitive(v)
        is Boolean -> JsonPrimitive(v)
        is List<*> -> JsonArray(v.map { json(it) })
        else -> error("unsupported $v")
    }

    private fun leave(id: String, userId: String, slot: String, status: String) = obj(
        "id" to id, "userId" to userId, "operativeId" to null, "startDayKey" to day, "endDayKey" to day, "timeSlot" to slot, "status" to status,
    )

    private val holidays = listOf(
        leave("L1", "u-1", "AM", "approved"),
        leave("L2", "u-2", "FULL DAY", "pending"),
        leave("L3", "u-1", "PM", "rejected"),
        // Older iOS builds stored the account's email as `userId` (1.104.0).
        leave("L4", "Old@X.test", "PM", "approved"),
    )
    private val standardDay = obj("standardDayStart" to "07:30", "standardDayEnd" to "16:00", "breakWindowStart" to "12:00", "breakWindowEnd" to "12:30")
    private val roster = listOf(obj("id" to "u-1", "email" to "ollie@x.test"), obj("id" to "u-2", "email" to "mia@x.test"))
    private val ollie = bookingLeavePerson("op-1", "u-1", listOf("op-1", "u-1"), "ollie@x.test")

    private suspend fun conflicts(person: JsonObject, slot: String?, start: String?, end: String?) = engine.bookingLeaveConflicts(obj(
        "people" to listOf(person),
        "dayKeys" to listOf(day),
        "holidays" to holidays,
        "timeZone" to zone,
        "roster" to roster,
        "day" to standardDay,
        "timeSlot" to slot,
        "workStartTime" to start,
        "workEndTime" to end,
    ))

    @Test fun approvedHalfDayLeaveClashesOnlyWithTimesInThatHalf() = runTest {
        assertEquals(
            listOf(BookingLeaveConflict("op-1", day, "L1", "AM", "approved", "Annual leave booked")),
            conflicts(ollie, "CUSTOM_HOURS", "08:00", "11:00"),
        )
        // 12:00–15:00 misses the AM half; the rejected PM leave never counts.
        assertEquals(emptyList<BookingLeaveConflict>(), conflicts(ollie, "CUSTOM_HOURS", "12:00", "15:00"))
        // A stored full day reaches the AM leave.
        assertEquals(listOf("L1"), conflicts(ollie, "FULL DAY", null, null)!!.map { it.leaveId })
    }

    @Test fun pendingLeaveIsListedAsRequested() = runTest {
        val row = conflicts(bookingLeavePerson("u-2", "u-2", emptyList(), "mia@x.test"), "PM", null, null)!!.single()
        assertEquals(BookingLeaveConflict("u-2", day, "L2", "FULL DAY", "pending", "Annual leave requested"), row)
        assertEquals(true, row.isPending)
    }

    /** Leave is matched under every id the person goes by: the booking's stored id alone finds nothing here. */
    @Test fun thePersonsOtherIdsAndEmailFindTheirLeave() = runTest {
        assertEquals(emptyList<BookingLeaveConflict>(), conflicts(bookingLeavePerson("op-1", null, emptyList(), null), "CUSTOM_HOURS", "08:00", "11:00"))
        assertEquals(
            listOf("L4"),
            conflicts(bookingLeavePerson("x-9", null, emptyList(), "old@x.test"), "CUSTOM_HOURS", "13:00", "15:00")!!.map { it.leaveId },
        )
    }

    @Test fun theHeadingIsTheRulebooks() = runTest {
        assertEquals("Some selected days clash. Tick to confirm, or ✕ to drop that day.", engine.bookingConflictsHeading())
    }

    @Test fun theBookedPersonIsResolvedByTheRulebook() = runTest {
        val people = obj(
            "accounts" to listOf(obj("id" to "u-1", "email" to "ollie@x.test", "formerIds" to emptyList<String>(), "aliasIds" to emptyList<String>())),
            "operatives" to listOf(obj("id" to "op-1", "email" to "ollie@x.test")),
            "managers" to emptyList<String>(),
        )
        assertEquals(obj("accountId" to "u-1", "operativeId" to "op-1", "email" to "ollie@x.test"), engine.resolveBookingPerson("op-1", people))
        assertEquals(listOf("op-1", "u-1"), engine.bookingIdsForPerson("op-1", people))
        assertEquals(obj("accountId" to null, "operativeId" to null, "email" to null), engine.resolveBookingPerson("zz", people))
        assertEquals(listOf("zz"), engine.bookingIdsForPerson("zz", people))
    }

    /**
     * 1.133.0 (P76): a row linked to an account by its stored link counts as that person, both ways; a stale link
     * (another account has the row's email) does not. Expected values worked from the 1.133.0 pack's source.
     */
    @Test fun theLeaveCheckPersonFollowsAStoredLink() = runTest {
        fun account(id: String, email: String) = obj("id" to id, "email" to email, "formerIds" to emptyList<String>(), "aliasIds" to emptyList<String>())
        val linked = obj("accounts" to listOf(account("U", "u@y.test")), "operatives" to listOf(obj("id" to "R", "email" to "r@x.test", "linkedUserId" to "U")))
        assertEquals(LeaveCheckPerson("R", "U", listOf("R", "U"), "r@x.test"), engine.leaveCheckPersonForBooking("R", linked))
        assertEquals(LeaveCheckPerson("U", "U", listOf("U", "R"), "u@y.test"), engine.leaveCheckPersonForBooking("U", linked))
        val stale = obj(
            "accounts" to listOf(account("U", "u@y.test"), account("V", "r@x.test")),
            "operatives" to listOf(obj("id" to "R", "email" to "r@x.test", "linkedUserId" to "U")),
        )
        assertEquals(LeaveCheckPerson("U", "U", listOf("U"), "u@y.test"), engine.leaveCheckPersonForBooking("U", stale))
    }

    @Test fun thePersonPayloadKeepsIosShape() {
        assertEquals(
            obj("id" to "op-1", "operativeIds" to listOf("u-1"), "userId" to null, "email" to null),
            bookingLeavePerson("op-1", "", listOf("u-1"), ""),
        )
    }
}
