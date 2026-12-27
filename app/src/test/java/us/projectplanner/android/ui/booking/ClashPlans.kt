package us.projectplanner.android.ui.booking

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import us.projectplanner.android.data.BookingSaveExisting
import us.projectplanner.android.data.BookingSaveInput
import us.projectplanner.android.data.BookingSaveOutcome
import us.projectplanner.android.data.BookingSaveReport
import us.projectplanner.android.rulebook.BookingSavePlan
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.bookingSavePlan

/**
 * `bookingSavePlan` for one person's day as web lib/canonical 1.200.1 answers it (run with node, 27 Dec 2026; never edit an answer
 * by hand), for the tests of the three booking pages: the day holds B-9 when the page opens, and a colleague's B-10 comes in after
 * the answer (RULEBOOK §5, P964). Asked through the app's own wrapper, so an answer sent without its bookings finds nothing here.
 */
internal object ClashPlans {
    /** 08:00–12:00 on C2 Two; both can be replaced. */
    fun there(day: String) = booking("B-9", day, "08:00", "12:00")

    /** 13:00–15:00 on C2 Two. */
    fun cameIn(day: String) = booking("B-10", day, "13:00", "15:00")

    /** The very booking that is asked for, made by a colleague. */
    fun theSame(day: String) = booking("B-11", day, "07:30", "16:00", job = "job-1")

    private fun booking(id: String, day: String, start: String, end: String, job: String = "job-2") =
        BookingSaveExisting(id, "bookings", "OP-1", day, "CUSTOM_HOURS", start, end, locationId = job, mayDelete = true)

    /** The plan for the row [requestId] of [input], 07:30–16:00 on another job. [leave]: the person is on annual leave that day. */
    fun of(input: BookingSaveInput, requestId: String, leave: Boolean = false): BookingSavePlan {
        val day = input.requests.first { it.requestId == requestId }.dayKey
        val existing = JsonArray(input.existing.map { JsonObject(mapOf("id" to JsonPrimitive(it.id))) })
        val decisions = input.decisions.filterKeys { it == requestId }.mapKeys { REQUEST }
        val plan = runBlocking { Recorded.bookingSavePlan(JsonObject(mapOf("existing" to existing, "leave" to JsonPrimitive(leave))), decisions) }!!
        // The request id and the day come back as they were given.
        return plan.copy(
            rows = plan.rows.map { it.copy(requestId = requestId, dayKey = day) },
            skipSame = plan.skipSame.map { requestId },
            unresolvedRequestIds = plan.unresolvedRequestIds.map { requestId },
            droppedDays = plan.droppedDays.map { it.copy(requestId = requestId, dayKey = day) },
            replace = plan.replace.map { it.copy(requestId = requestId) },
        )
    }

    /** What a save answers, as `BookingSaver`: planned on the bookings of that moment, and [otherwise] once nothing is left to answer. */
    fun report(input: BookingSaveInput, requestId: String, otherwise: () -> BookingSaveReport): BookingSaveReport {
        val plan = of(input, requestId)
        return if (plan.unresolvedRequestIds.isEmpty()) otherwise() else BookingSaveReport(BookingSaveOutcome.NotReady(plan))
    }

    private const val REQUEST = "r1"

    private object Recorded : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
            val input = args.single() as JsonObject
            val ids = (if (input["leave"] == JsonPrimitive(true)) "leave " else "") + (input.getValue("existing") as JsonArray).joinToString(",") { ((it as JsonObject).getValue("id") as JsonPrimitive).content }
            return RuleAnswer.Value(Json.parseToJsonElement(PLANS["$ids ${input["decisions"]}"] ?: error("not recorded: $ids ${input["decisions"]}")))
        }
        override suspend fun batch(calls: List<RuleCall>) = calls.map { call(it.function, it.args, memo = false) }
    }

    /** By the bookings there and the answers sent. */
    private val PLANS: Map<String, String> = mapOf(
        """ {}""" to """{"canBook":true,"rows":[],"unresolvedRequestIds":[],"blocks":[],"create":[{"requestId":"r1","personId":"OP-1","dayKey":"2026-12-14","timeSlot":"CUSTOM_HOURS","workStartTime":"07:30","workEndTime":"16:00","locationId":"job-1"}],"skipSame":[],"droppedDays":[],"everyClashingDayDropped":false,"replace":[],"bookedBy":"Sam","bookingGroupId":null}""",
        """ {"r1":{"value":"confirm","bookingIds":["B-9"]}}""" to """{"canBook":true,"rows":[],"unresolvedRequestIds":[],"blocks":[],"create":[{"requestId":"r1","personId":"OP-1","dayKey":"2026-12-14","timeSlot":"CUSTOM_HOURS","workStartTime":"07:30","workEndTime":"16:00","locationId":"job-1"}],"skipSame":[],"droppedDays":[],"everyClashingDayDropped":false,"replace":[],"bookedBy":"Sam","bookingGroupId":null}""",
        """ {"r1":{"value":"confirm","bookingIds":["B-9","B-10"]}}""" to """{"canBook":true,"rows":[],"unresolvedRequestIds":[],"blocks":[],"create":[{"requestId":"r1","personId":"OP-1","dayKey":"2026-12-14","timeSlot":"CUSTOM_HOURS","workStartTime":"07:30","workEndTime":"16:00","locationId":"job-1"}],"skipSame":[],"droppedDays":[],"everyClashingDayDropped":false,"replace":[],"bookedBy":"Sam","bookingGroupId":null}""",
        """ {"r1":{"value":"replace","bookingIds":["B-9"]}}""" to """{"canBook":true,"rows":[],"unresolvedRequestIds":[],"blocks":[],"create":[{"requestId":"r1","personId":"OP-1","dayKey":"2026-12-14","timeSlot":"CUSTOM_HOURS","workStartTime":"07:30","workEndTime":"16:00","locationId":"job-1"}],"skipSame":[],"droppedDays":[],"everyClashingDayDropped":false,"replace":[],"bookedBy":"Sam","bookingGroupId":null}""",
        """ {"r1":{"value":"replace","bookingIds":["B-9","B-10"]}}""" to """{"canBook":true,"rows":[],"unresolvedRequestIds":[],"blocks":[],"create":[{"requestId":"r1","personId":"OP-1","dayKey":"2026-12-14","timeSlot":"CUSTOM_HOURS","workStartTime":"07:30","workEndTime":"16:00","locationId":"job-1"}],"skipSame":[],"droppedDays":[],"everyClashingDayDropped":false,"replace":[],"bookedBy":"Sam","bookingGroupId":null}""",
        """ {"r1":{"value":"drop","bookingIds":["B-9"]}}""" to """{"canBook":true,"rows":[],"unresolvedRequestIds":[],"blocks":[],"create":[{"requestId":"r1","personId":"OP-1","dayKey":"2026-12-14","timeSlot":"CUSTOM_HOURS","workStartTime":"07:30","workEndTime":"16:00","locationId":"job-1"}],"skipSame":[],"droppedDays":[],"everyClashingDayDropped":false,"replace":[],"bookedBy":"Sam","bookingGroupId":null}""",
        """B-9 {}""" to """{"canBook":false,"rows":[{"requestId":"r1","personId":"OP-1","dayKey":"2026-12-14","clashBookingIds":["B-9"],"leave":[],"replaceOffered":true,"replaceRefs":[{"collection":"bookings","bookingId":"B-9"}],"decision":null,"resolved":false}],"unresolvedRequestIds":["r1"],"blocks":[],"create":[],"skipSame":[],"droppedDays":[],"everyClashingDayDropped":false,"replace":[],"bookedBy":"Sam","bookingGroupId":null}""",
        """B-9 {"r1":{"value":"confirm","bookingIds":["B-9"]}}""" to """{"canBook":true,"rows":[{"requestId":"r1","personId":"OP-1","dayKey":"2026-12-14","clashBookingIds":["B-9"],"leave":[],"replaceOffered":true,"replaceRefs":[{"collection":"bookings","bookingId":"B-9"}],"decision":"confirm","resolved":true}],"unresolvedRequestIds":[],"blocks":[],"create":[{"requestId":"r1","personId":"OP-1","dayKey":"2026-12-14","timeSlot":"CUSTOM_HOURS","workStartTime":"07:30","workEndTime":"16:00","locationId":"job-1"}],"skipSame":[],"droppedDays":[],"everyClashingDayDropped":false,"replace":[],"bookedBy":"Sam","bookingGroupId":null}""",
        """B-9 {"r1":{"value":"confirm","bookingIds":["B-9","B-10"]}}""" to """{"canBook":true,"rows":[{"requestId":"r1","personId":"OP-1","dayKey":"2026-12-14","clashBookingIds":["B-9"],"leave":[],"replaceOffered":true,"replaceRefs":[{"collection":"bookings","bookingId":"B-9"}],"decision":"confirm","resolved":true}],"unresolvedRequestIds":[],"blocks":[],"create":[{"requestId":"r1","personId":"OP-1","dayKey":"2026-12-14","timeSlot":"CUSTOM_HOURS","workStartTime":"07:30","workEndTime":"16:00","locationId":"job-1"}],"skipSame":[],"droppedDays":[],"everyClashingDayDropped":false,"replace":[],"bookedBy":"Sam","bookingGroupId":null}""",
        """B-9 {"r1":{"value":"replace","bookingIds":["B-9"]}}""" to """{"canBook":true,"rows":[{"requestId":"r1","personId":"OP-1","dayKey":"2026-12-14","clashBookingIds":["B-9"],"leave":[],"replaceOffered":true,"replaceRefs":[{"collection":"bookings","bookingId":"B-9"}],"decision":"replace","resolved":true}],"unresolvedRequestIds":[],"blocks":[],"create":[],"skipSame":[],"droppedDays":[],"everyClashingDayDropped":false,"replace":[{"requestId":"r1","replacedIds":["B-9"],"replaced":[{"collection":"bookings","bookingId":"B-9"}]}],"bookedBy":"Sam","bookingGroupId":null}""",
        """B-9 {"r1":{"value":"replace","bookingIds":["B-9","B-10"]}}""" to """{"canBook":false,"rows":[{"requestId":"r1","personId":"OP-1","dayKey":"2026-12-14","clashBookingIds":["B-9"],"leave":[],"replaceOffered":true,"replaceRefs":[{"collection":"bookings","bookingId":"B-9"}],"decision":null,"resolved":false}],"unresolvedRequestIds":["r1"],"blocks":[],"create":[],"skipSame":[],"droppedDays":[],"everyClashingDayDropped":false,"replace":[],"bookedBy":"Sam","bookingGroupId":null}""",
        """B-9 {"r1":{"value":"drop","bookingIds":["B-9"]}}""" to """{"canBook":false,"rows":[{"requestId":"r1","personId":"OP-1","dayKey":"2026-12-14","clashBookingIds":["B-9"],"leave":[],"replaceOffered":true,"replaceRefs":[{"collection":"bookings","bookingId":"B-9"}],"decision":"drop","resolved":true}],"unresolvedRequestIds":[],"blocks":[],"create":[],"skipSame":[],"droppedDays":[{"requestId":"r1","personId":"OP-1","dayKey":"2026-12-14"}],"everyClashingDayDropped":true,"replace":[],"bookedBy":"Sam","bookingGroupId":null}""",
        """B-9,B-10 {}""" to """{"canBook":false,"rows":[{"requestId":"r1","personId":"OP-1","dayKey":"2026-12-14","clashBookingIds":["B-9","B-10"],"leave":[],"replaceOffered":true,"replaceRefs":[{"collection":"bookings","bookingId":"B-9"},{"collection":"bookings","bookingId":"B-10"}],"decision":null,"resolved":false}],"unresolvedRequestIds":["r1"],"blocks":[],"create":[],"skipSame":[],"droppedDays":[],"everyClashingDayDropped":false,"replace":[],"bookedBy":"Sam","bookingGroupId":null}""",
        """B-9,B-10 {"r1":{"value":"confirm","bookingIds":["B-9"]}}""" to """{"canBook":false,"rows":[{"requestId":"r1","personId":"OP-1","dayKey":"2026-12-14","clashBookingIds":["B-9","B-10"],"leave":[],"replaceOffered":true,"replaceRefs":[{"collection":"bookings","bookingId":"B-9"},{"collection":"bookings","bookingId":"B-10"}],"decision":null,"resolved":false}],"unresolvedRequestIds":["r1"],"blocks":[],"create":[],"skipSame":[],"droppedDays":[],"everyClashingDayDropped":false,"replace":[],"bookedBy":"Sam","bookingGroupId":null}""",
        """B-9,B-10 {"r1":{"value":"confirm","bookingIds":["B-9","B-10"]}}""" to """{"canBook":true,"rows":[{"requestId":"r1","personId":"OP-1","dayKey":"2026-12-14","clashBookingIds":["B-9","B-10"],"leave":[],"replaceOffered":true,"replaceRefs":[{"collection":"bookings","bookingId":"B-9"},{"collection":"bookings","bookingId":"B-10"}],"decision":"confirm","resolved":true}],"unresolvedRequestIds":[],"blocks":[],"create":[{"requestId":"r1","personId":"OP-1","dayKey":"2026-12-14","timeSlot":"CUSTOM_HOURS","workStartTime":"07:30","workEndTime":"16:00","locationId":"job-1"}],"skipSame":[],"droppedDays":[],"everyClashingDayDropped":false,"replace":[],"bookedBy":"Sam","bookingGroupId":null}""",
        """B-9,B-10 {"r1":{"value":"replace","bookingIds":["B-9"]}}""" to """{"canBook":false,"rows":[{"requestId":"r1","personId":"OP-1","dayKey":"2026-12-14","clashBookingIds":["B-9","B-10"],"leave":[],"replaceOffered":true,"replaceRefs":[{"collection":"bookings","bookingId":"B-9"},{"collection":"bookings","bookingId":"B-10"}],"decision":null,"resolved":false}],"unresolvedRequestIds":["r1"],"blocks":[],"create":[],"skipSame":[],"droppedDays":[],"everyClashingDayDropped":false,"replace":[],"bookedBy":"Sam","bookingGroupId":null}""",
        """B-9,B-10 {"r1":{"value":"replace","bookingIds":["B-9","B-10"]}}""" to """{"canBook":true,"rows":[{"requestId":"r1","personId":"OP-1","dayKey":"2026-12-14","clashBookingIds":["B-9","B-10"],"leave":[],"replaceOffered":true,"replaceRefs":[{"collection":"bookings","bookingId":"B-9"},{"collection":"bookings","bookingId":"B-10"}],"decision":"replace","resolved":true}],"unresolvedRequestIds":[],"blocks":[],"create":[],"skipSame":[],"droppedDays":[],"everyClashingDayDropped":false,"replace":[{"requestId":"r1","replacedIds":["B-9","B-10"],"replaced":[{"collection":"bookings","bookingId":"B-9"},{"collection":"bookings","bookingId":"B-10"}]}],"bookedBy":"Sam","bookingGroupId":null}""",
        """B-9,B-10 {"r1":{"value":"drop","bookingIds":["B-9"]}}""" to """{"canBook":false,"rows":[{"requestId":"r1","personId":"OP-1","dayKey":"2026-12-14","clashBookingIds":["B-9","B-10"],"leave":[],"replaceOffered":true,"replaceRefs":[{"collection":"bookings","bookingId":"B-9"},{"collection":"bookings","bookingId":"B-10"}],"decision":"drop","resolved":true}],"unresolvedRequestIds":[],"blocks":[],"create":[],"skipSame":[],"droppedDays":[{"requestId":"r1","personId":"OP-1","dayKey":"2026-12-14"}],"everyClashingDayDropped":true,"replace":[],"bookedBy":"Sam","bookingGroupId":null}""",
        // A colleague's very same booking has come in beside B-9.
        """B-9,B-11 {}""" to """{"canBook":false,"rows":[],"unresolvedRequestIds":[],"blocks":[],"create":[],"skipSame":["r1"],"droppedDays":[],"everyClashingDayDropped":false,"replace":[],"bookedBy":"Sam","bookingGroupId":null}""",
        """B-9,B-11 {"r1":{"value":"confirm","bookingIds":["B-9"]}}""" to """{"canBook":false,"rows":[],"unresolvedRequestIds":[],"blocks":[],"create":[],"skipSame":["r1"],"droppedDays":[],"everyClashingDayDropped":false,"replace":[],"bookedBy":"Sam","bookingGroupId":null}""",
        """B-9,B-11 {"r1":{"value":"replace","bookingIds":["B-9"]}}""" to """{"canBook":false,"rows":[],"unresolvedRequestIds":[],"blocks":[],"create":[],"skipSame":["r1"],"droppedDays":[],"everyClashingDayDropped":false,"replace":[],"bookedBy":"Sam","bookingGroupId":null}""",
        // Annual leave that day, and then B-9 too.
        """leave  {}""" to """{"canBook":false,"rows":[{"requestId":"r1","personId":"OP-1","dayKey":"2026-12-14","clashBookingIds":[],"leave":[{"personId":"OP-1","dayKey":"2026-12-14","kind":"annual_leave","leaveId":"H-1","leaveSlot":"FULL DAY","status":"approved","label":"Annual leave booked"}],"replaceOffered":false,"replaceRefs":[],"decision":null,"resolved":false}],"unresolvedRequestIds":["r1"],"blocks":[],"create":[],"skipSame":[],"droppedDays":[],"everyClashingDayDropped":false,"replace":[],"bookedBy":"Sam","bookingGroupId":null}""",
        """leave  {"r1":{"value":"confirm","bookingIds":[]}}""" to """{"canBook":true,"rows":[{"requestId":"r1","personId":"OP-1","dayKey":"2026-12-14","clashBookingIds":[],"leave":[{"personId":"OP-1","dayKey":"2026-12-14","kind":"annual_leave","leaveId":"H-1","leaveSlot":"FULL DAY","status":"approved","label":"Annual leave booked"}],"replaceOffered":false,"replaceRefs":[],"decision":"confirm","resolved":true}],"unresolvedRequestIds":[],"blocks":[],"create":[{"requestId":"r1","personId":"OP-1","dayKey":"2026-12-14","timeSlot":"CUSTOM_HOURS","workStartTime":"07:30","workEndTime":"16:00","locationId":"job-1"}],"skipSame":[],"droppedDays":[],"everyClashingDayDropped":false,"replace":[],"bookedBy":"Sam","bookingGroupId":null}""",
        """leave B-9 {"r1":{"value":"confirm","bookingIds":[]}}""" to """{"canBook":false,"rows":[{"requestId":"r1","personId":"OP-1","dayKey":"2026-12-14","clashBookingIds":["B-9"],"leave":[{"personId":"OP-1","dayKey":"2026-12-14","kind":"annual_leave","leaveId":"H-1","leaveSlot":"FULL DAY","status":"approved","label":"Annual leave booked"}],"replaceOffered":true,"replaceRefs":[{"collection":"bookings","bookingId":"B-9"}],"decision":null,"resolved":false}],"unresolvedRequestIds":["r1"],"blocks":[],"create":[],"skipSame":[],"droppedDays":[],"everyClashingDayDropped":false,"replace":[],"bookedBy":"Sam","bookingGroupId":null}""",
        """leave B-9 {"r1":{"value":"confirm","bookingIds":["B-9"]}}""" to """{"canBook":true,"rows":[{"requestId":"r1","personId":"OP-1","dayKey":"2026-12-14","clashBookingIds":["B-9"],"leave":[{"personId":"OP-1","dayKey":"2026-12-14","kind":"annual_leave","leaveId":"H-1","leaveSlot":"FULL DAY","status":"approved","label":"Annual leave booked"}],"replaceOffered":true,"replaceRefs":[{"collection":"bookings","bookingId":"B-9"}],"decision":"confirm","resolved":true}],"unresolvedRequestIds":[],"blocks":[],"create":[{"requestId":"r1","personId":"OP-1","dayKey":"2026-12-14","timeSlot":"CUSTOM_HOURS","workStartTime":"07:30","workEndTime":"16:00","locationId":"job-1"}],"skipSame":[],"droppedDays":[],"everyClashingDayDropped":false,"replace":[],"bookedBy":"Sam","bookingGroupId":null}""",
    )
}

/** An orange row's words for the two, as Schedule booking asks them (`bookingClashRowText`, from the same source). */
internal val CLASH_ROW_ANSWERS: Map<String, String> = mapOf(
    """bookingClashRowText [{"bookings":[{"dayKey":"2026-12-14","timeSlot":"CUSTOM_HOURS","workStartTime":"08:00","workEndTime":"12:00","job":{"jobNumber":"C2","siteName":"Two"}},{"dayKey":"2026-12-14","timeSlot":"CUSTOM_HOURS","workStartTime":"13:00","workEndTime":"15:00","job":{"jobNumber":"C2","siteName":"Two"}}],"day":{"standardDayStart":"07:30","standardDayEnd":"16:00","unpaidBreakMinutes":30,"standardPaidHours":8,"breakWindowStart":"12:00","breakWindowEnd":"12:30","weekdayOutsideStandardMultiplier":1.5,"saturday":{"allHoursAtMultiplierMode":false,"allHoursMultiplier":2,"definedWindowStart":"07:30","definedWindowEnd":"13:00","countsAsStandardHours":8,"outsideWindowMultiplier":2,"sameAsSaturday":false,"breakPaid":true},"sunday":{"allHoursAtMultiplierMode":true,"allHoursMultiplier":2,"definedWindowStart":"07:30","definedWindowEnd":"16:00","countsAsStandardHours":8,"outsideWindowMultiplier":2,"sameAsSaturday":false,"breakPaid":true}}}]""" to """{"lines":["08:00–12:00 · C2 Two","13:00–15:00 · C2 Two"],"detail":"Already booked · 08:00–12:00 · C2 Two · 13:00–15:00 · C2 Two"}""",
)

/** `bookingSaveOutcome` of a save that books nothing (from the same source). */
internal const val NOTHING_TO_SAVE = """{"kind":"nothingToSave","title":"Nothing to save","message":"Nothing new to save. These people are already booked at these times.","clearsSelection":true,"closesScreen":true}"""
