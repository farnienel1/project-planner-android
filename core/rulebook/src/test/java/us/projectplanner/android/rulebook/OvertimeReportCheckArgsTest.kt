package us.projectplanner.android.rulebook

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What the 1.194.2 wrappers of the overtime reports hand the rulebook, and that anything but its own answers is no answer. */
class OvertimeReportCheckArgsTest {
    private class Recording(private val answer: (String) -> JsonElement?) : RulebookEngine {
        val calls = mutableListOf<Pair<String, JsonArray>>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer {
            calls += function to args
            return answer(function)?.let(RuleAnswer::Value) ?: RuleAnswer.NoAnswer("silent")
        }
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { call(it.function, it.args, false) }
    }

    private fun json(text: String) = Json.parseToJsonElement(text)
    private fun obj(text: String) = json(text).jsonObject
    private val read = OvertimeReadState.Read
    private val reads = OvertimeReportReads(read, read, OvertimeReadState.Reading, OvertimeReadState.Failed, read, read)

    private suspend fun check(engine: RulebookEngine, reports: List<JsonObject>, organization: JsonObject? = null) = engine.overtimeReportChecks(
        reports, reads, listOf("sam", "s-row"), listOf(obj("""{"id":"b1"}""")), listOf(obj("""{"id":"v1"}""")), listOf(obj("""{"id":"q1"}""")), organization, "Europe/London",
    )

    @Test fun everyReportIsAskedAboutWithTheSameLists() = runTest {
        val engine = Recording { JsonPrimitive("checking") }
        val organization = obj("""{"name":"Acme"}""")
        assertEquals(listOf(OvertimeReportCheck.Checking, OvertimeReportCheck.Checking), check(engine, listOf(obj("""{"id":"r1"}"""), obj("""{"id":"r2"}""")), organization))
        fun expected(id: String) = json(
            """[{"report":{"id":"$id"},"reads":{"workingHours":"read","people":"read","bookings":"reading","managerSiteBookings":"failed","requests":"read","reviews":"read"},
                "personIds":["sam","s-row"],"bookings":[{"id":"b1"}],"reviews":[{"id":"v1"}],"requests":[{"id":"q1"}],"organization":{"name":"Acme"},"timeZone":"Europe/London"}]""",
        )
        assertEquals(listOf("overtimeReportCheck" to expected("r1"), "overtimeReportCheck" to expected("r2")), engine.calls)
        engine.calls.clear()
        check(engine, listOf(obj("""{"id":"r1"}""")))
        assertEquals("no working hours is said as none", JsonNull, engine.calls.single().second[0].jsonObject["organization"])
    }

    @Test fun anUnknownWordOrNoAnswerIsNoAnswer() = runTest {
        for (answer in listOf(JsonPrimitive("maybe"), JsonNull, JsonPrimitive(true), null)) assertNull("$answer", check(Recording { answer }, listOf(obj("{}"))))
        assertEquals("nothing to ask", emptyList<OvertimeReportCheck>(), check(Recording { null }, emptyList()))
    }

    @Test fun whatHasNotAnsweredIsNotReadOnceTheWaitIsOver() {
        assertEquals(OvertimeReportReads(read, read, OvertimeReadState.Failed, OvertimeReadState.Failed, read, read), reads.waited())
        val all = OvertimeReportReads(read, read, read, read, read, read)
        assertEquals(all, all.waited())
        assertEquals(listOf(true, false, false), listOf(all.read, all.reading, all.failed))
        assertEquals(listOf(false, true, true), listOf(reads.read, reads.reading, reads.failed))
    }

    @Test fun theRowsAreAskedWithTheWorkingHoursOnlyWhenThereAreSome() = runTest {
        val engine = Recording { obj("{}") }
        val report = obj("""{"id":"r1"}""")
        engine.overtimeReportRows(report, "Europe/London", null, 5)
        engine.overtimeReportRows(report, "Europe/London", "Sam", 5, obj("""{"name":"Acme"}"""), outOfDate = true)
        assertEquals(
            listOf(
                json("""[{"id":"r1"},{"timeZone":"Europe/London","generatedByName":null,"nowMs":5}]"""),
                json("""[{"id":"r1"},{"timeZone":"Europe/London","generatedByName":"Sam","nowMs":5,"organization":{"name":"Acme"},"outOfDate":true}]"""),
            ),
            engine.calls.map { it.second },
        )
    }

    @Test fun theQuestionIsWholeOrNoAnswer() = runTest {
        val whole = """{"title":"T","message":"M","confirm":"Y","cancel":"N"}"""
        val engine = Recording { json(whole) }
        assertEquals(Answered(OvertimeEarlyWarning("T", "M", "Y", "N")), engine.overtimeReportEarlyWarning("2026-11-25", "2026-11-24"))
        assertEquals(json("""[{"rangeEnd":"2026-11-25","todayKey":"2026-11-24"}]"""), engine.calls.single().second)
        assertEquals("nothing to ask", Answered<OvertimeEarlyWarning>(null), Recording { JsonNull }.overtimeReportEarlyWarning("2026-11-25", "2026-11-26"))
        for (answer in listOf(null, JsonPrimitive("yes"), obj("""{"title":"T","message":"M","confirm":"Y"}"""))) {
            assertNull("$answer", Recording { answer }.overtimeReportEarlyWarning("2026-11-25", "2026-11-24"))
        }
    }

    @Test fun thePartsAreAskedLineByLine() = runTest {
        val engine = Recording { json("""["a","b"]""") }
        assertEquals(listOf(listOf("a", "b"), listOf("a", "b")), engine.overtimePartLines(listOf(obj("""{"parts":[]}"""), null)))
        assertEquals(listOf(json("""[{"parts":[]}]"""), json("[null]")), engine.calls.map { it.second })
        engine.calls.clear()
        assertEquals(listOf(listOf("a", "b")), engine.overtimeRequestPartLines(listOf(obj("""{"bookingId":"b1"}""") to obj("""{"id":"b1"}""")), obj("""{"name":"Acme"}"""), "Europe/London"))
        assertEquals(json("""[{"line":{"bookingId":"b1"},"booking":{"id":"b1"},"organization":{"name":"Acme"},"timeZone":"Europe/London"}]"""), engine.calls.single().second)
        assertNull(Recording { JsonNull }.overtimePartLines(listOf(null)))
        assertNull(Recording { null }.overtimeRequestPartLines(listOf(obj("{}") to null), obj("{}"), "Europe/London"))
    }
}
