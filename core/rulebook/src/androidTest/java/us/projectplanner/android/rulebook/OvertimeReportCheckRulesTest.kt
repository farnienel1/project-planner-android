package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The overtime reports of 1.194.2 (RULEBOOK §25) against the real packed rulebook: every sample of the contract through its wrapper. */
@RunWith(AndroidJUnit4::class)
class OvertimeReportCheckRulesTest {
    private val engine get() = TestEngine.engine

    private fun samples(function: String, atLeast: Int): List<JsonObject> =
        TestEngine.json("CrossPlatformContract.json").jsonObject.getValue("ruleCalls").jsonArray.map { it.jsonObject }
            .filter { it["function"]?.jsonPrimitive?.content == function }
            .also { assertTrue("$function: ${it.size} samples", it.size >= atLeast) }

    private fun JsonObject.objects(name: String) = getValue(name).jsonArray.map { it.jsonObject }
    private fun JsonElement.texts() = jsonArray.map { it.jsonPrimitive.content }

    private suspend fun check(input: JsonObject): OvertimeReportCheck {
        val reads = input.getValue("reads").jsonObject
        fun read(name: String) = OvertimeReadState.entries.single { it.id == reads.text(name) }
        return engine.overtimeReportChecks(
            listOf(input.getValue("report").jsonObject),
            OvertimeReportReads(read("workingHours"), read("people"), read("bookings"), read("managerSiteBookings"), read("requests"), read("reviews")),
            input.getValue("personIds").texts(), input.objects("bookings"), input.objects("reviews"), input.objects("requests"),
            input.getValue("organization").jsonObject, input.text("timeZone")!!,
        )!!.single()
    }

    @Test fun aSavedReportIsCheckedAsTheContract() = runTest {
        val samples = samples("overtimeReportCheck", 11)
        for (sample in samples) assertEquals(sample.text("name"), sample.text("expected"), check(sample.getValue("input").jsonObject).id)
        assertEquals("every answer is among them", OvertimeReportCheck.entries.map { it.id }.toSet(), samples.map { it.text("expected") }.toSet())
    }

    /** Several reports in one asking, each by its own days; none is no question. */
    @Test fun eachReportGetsItsOwnAnswer() = runTest {
        val input = samples("overtimeReportCheck", 11).first { it.text("expected") == "upToDate" }.getValue("input").jsonObject
        val report = input.getValue("report").jsonObject
        val read = OvertimeReadState.Read
        val reads = OvertimeReportReads(read, read, read, read, read, read)
        suspend fun ask(reports: List<JsonObject>) = engine.overtimeReportChecks(
            reports, reads, input.getValue("personIds").texts(), input.objects("bookings"), input.objects("reviews"), input.objects("requests"),
            input.getValue("organization").jsonObject, input.text("timeZone")!!,
        )
        val otherDays = JsonObject(report + ("rangeStart" to JsonPrimitive("2026-09-26")) + ("rangeEnd" to JsonPrimitive("2026-10-25")))
        assertEquals("its bookings are of other days", listOf(OvertimeReportCheck.UpToDate, OvertimeReportCheck.OutOfDate), ask(listOf(report, otherDays)))
        assertEquals(emptyList<OvertimeReportCheck>(), ask(emptyList()))
    }

    @Test fun theQuestionBeforeAReportReadsAsTheContract() = runTest {
        for (sample in samples("overtimeReportEarlyWarning", 7)) {
            val input = sample.getValue("input").jsonObject
            val expected = (sample["expected"] as? JsonObject)?.let { OvertimeEarlyWarning(it.text("title")!!, it.text("message")!!, it.text("confirm")!!, it.text("cancel")!!) }
            assertEquals(sample.text("name"), Answered(expected), engine.overtimeReportEarlyWarning(input.text("rangeEnd").orEmpty(), input.text("todayKey").orEmpty()))
        }
    }

    @Test fun thePartsOfALineReadAsTheContract() = runTest {
        val samples = samples("overtimePartLines", 4)
        // No figures: null.
        assertEquals(samples.map { it.getValue("expected").texts() }, engine.overtimePartLines(samples.map { it["input"]?.takeUnless { figures -> figures is JsonNull } }))
        assertEquals(emptyList<List<String>>(), engine.overtimePartLines(emptyList()))
    }

    @Test fun thePartsOfARequestLineReadAsTheContract() = runTest {
        for (sample in samples("overtimeRequestPartLines", 7)) {
            val input = sample.getValue("input").jsonObject
            assertEquals(
                sample.text("name"), listOf(sample.getValue("expected").texts()),
                engine.overtimeRequestPartLines(listOf(input.getValue("line").jsonObject to input["booking"] as? JsonObject), input.getValue("organization").jsonObject, input.text("timeZone")!!),
            )
        }
    }

    /** The line goes in whole, so its `figures.parts` reach the words under it. */
    @Test fun theWordsUnderALineReadAsTheContract() = runTest {
        for (sample in samples("overtimeLineDetailText", 10)) {
            val args = sample.getValue("args").jsonArray
            val slot = args[1] as? JsonPrimitive
            if (slot == null || slot is JsonNull) continue
            val line = args[0].jsonObject
            // The wrapper asks `bookingShiftLabel` for the slot's words itself.
            val words = engine.bookingShiftLabels(listOf(line.text("timeSlot")))!!.single()
            if (words != slot.content) continue
            assertEquals(sample.text("name"), listOf(sample.text("expected")), engine.overtimeLineDetailTexts(listOf(line)))
        }
        val both = samples("overtimeLineDetailText", 10).single { " + " in it.text("expected")!! }
        assertEquals(
            "Fri 6 Nov · overtime 06:15–07:00 + 16:00–20:00 · booked 06:15–20:00 · day 07:00–16:00",
            engine.overtimeLineDetailTexts(listOf(both.getValue("args").jsonArray[0].jsonObject))!!.single(),
        )
    }

    /** With the working hours, without them and out of date: the rows, and the note of the PDF. */
    @Test fun theRowsOfAReportReadAsTheContract() = runTest {
        val samples = samples("overtimeReportRows", 8)
        for (sample in samples) {
            val (snapshot, options) = sample.getValue("args").jsonArray.map { it.jsonObject }
            assertEquals(
                sample.text("name"), sample["expected"],
                engine.overtimeReportRows(
                    snapshot, options.text("timeZone")!!, options.text("generatedByName"), options.getValue("nowMs").jsonPrimitive.long,
                    options["organization"] as? JsonObject, outOfDate = options.flag("outOfDate") == true,
                ),
            )
        }
        assertEquals("one of them is out of date", 1, samples.count { it.getValue("args").jsonArray[1].jsonObject.flag("outOfDate") == true })
    }
}
