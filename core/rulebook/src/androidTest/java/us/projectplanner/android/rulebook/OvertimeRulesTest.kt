package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Overtime wrappers (OvertimeRules.kt, wave 5 slice 3, parity A68) answer from the real packed rulebook. The expected
 * values are what node answered for the same inputs.
 */
@RunWith(AndroidJUnit4::class)
class OvertimeRulesTest {
    private val engine get() = TestEngine.engine
    private fun <T> answered(value: T?): T = value ?: throw AssertionError("no answer")
    private fun obj(vararg pairs: Pair<String, Any?>) = JsonObject(pairs.associate { (k, v) ->
        k to when (v) {
            null -> JsonNull
            is String -> JsonPrimitive(v)
            is Boolean -> JsonPrimitive(v)
            is JsonObject -> v
            is JsonArray -> v
            else -> error("unsupported")
        }
    })

    @Test fun aTickThenACrossIsTheRulebooksStateMachine() = runTest {
        val ticked = answered(engine.overtimeChoiceAfter(null, obj("kind" to "tick")))
        assertEquals(obj("mark" to "tick", "edit" to null), ticked)
        assertEquals(obj("mark" to "cross", "edit" to null), engine.overtimeChoiceAfter(ticked, obj("kind" to "cross")))
        assertEquals(obj("action" to "approve"), answered(engine.overtimeChoiceDecision(ticked)).value)
    }

    @Test fun theRateStepsAreTheRulebooks() = runTest {
        assertEquals(listOf(1.0, 1.25, 1.5, 1.75, 2.0, 2.25, 2.5, 2.75, 3.0), engine.overtimeMultiplierSteps())
    }

    @Test fun theTwoNoticesAreWordedByTheRulebook() = runTest {
        assertEquals(
            obj("title" to "Overtime request from Sam Smith", "message" to "Sam Smith sent their overtime for Thu 26 Nov – Fri 25 Dec for approval."),
            engine.overtimeRequestSubmittedMessage("Sam Smith", "2026-11-26", "2026-12-25"),
        )
        assertEquals(
            obj("title" to "Overtime returned", "message" to "Your line manager Lee Boss has returned your overtime request"),
            engine.overtimeReturnedMessage("Lee Boss", true),
        )
        assertEquals("overtime_request_submitted", engine.overtimeNoticeType("OVERTIME_REQUEST_SUBMITTED_TYPE"))
        assertEquals("overtime_request_reviewed", engine.overtimeNoticeType("OVERTIME_REQUEST_REVIEWED_TYPE"))
    }

    /** Where an overtime notice opens (iOS `OvertimeDeepLinkView`): this payrun, a past one, the request's own days, or none. */
    @Test fun anOvertimeNoticeNamesItsPayrun() = runTest {
        val org = Json.parseToJsonElement("""{"payePayday":28}""").jsonObject
        suspend fun range(start: String?, end: String?, day: String?) =
            answered(engine.overtimeNotificationRange(org, "2026-12-08", start, end, day)).value?.let { r -> listOf("range", "start", "end").map { r.text(it) } }
        assertEquals(listOf("current", "2026-11-29", "2026-12-28"), range("2026-12-01", "2026-12-07", null))
        assertEquals(listOf("past", "2026-10-29", "2026-11-28"), range(null, null, "2026-11-10"))
        assertEquals(listOf("custom", "2026-11-20", "2026-12-05"), range("2026-11-20", "2026-12-05", null))
        assertNull(range(null, null, null))
    }

    @Test fun aPendingRequestIsWithdrawnAndReturnsWhenEveryReadableLineIsDecided() = runTest {
        val lines = JsonArray(listOf(obj("bookingId" to "b1"), obj("bookingId" to "b2")))
        val request = obj("id" to "r1", "userId" to "sam", "status" to "pending", "rangeStart" to "2026-11-26", "rangeEnd" to "2026-12-25", "lines" to lines)
        assertEquals(obj("status" to "withdrawn"), answered(engine.overtimeRequestWithdrawWriteFields(request)).value)
        val ready = answered(engine.overtimeReturnReady(request, obj("b1" to obj("action" to "approve")), listOf("b2")))
        assertEquals(JsonPrimitive(true), ready["ready"])
    }

    @Test fun theStaleLabelIsTheRulebooks() = runTest {
        assertEquals("Changed since they sent it — it goes back to them to send again.", answered(engine.overtimeLineOutcomeLabel("stale")).value)
    }
}
