package us.projectplanner.android.rulebook

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Known issue #824: one stored record the reader fails on is left out of a list that feeds no figure and no check, and
 * every other one stays. A list that feeds one is not read at all then: short of a record it would be wrong and nobody
 * would see it. An engine that gave no answer is no list either way. The engine is canned: it fails on any record that carries `"odd": true`,
 * as the packed readers fail on a date no calendar has (checked on the emulator in `ReadPlanReadersTest`).
 */
class OddRecordsTest {
    private class Engine(private val down: Boolean = false) : RulebookEngine {
        val trips = mutableListOf<List<RuleCall>>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = batch(listOf(RuleCall(function, args))).single()
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> {
            trips += calls
            return calls.map { c ->
                when {
                    down -> RuleAnswer.NoAnswer("timed out")
                    "\"odd\":true" in c.args.toString() -> RuleAnswer.NoAnswer("${c.function} threw: Invalid time value", threw = true)
                    c.function.endsWith("Documents") -> RuleAnswer.Value(JsonArray((c.args[0] as JsonArray).map { row((it as JsonObject)["id"]!!) }))
                    c.function == "parseDeadlineItem" -> RuleAnswer.Value(c.args[0])
                    else -> RuleAnswer.Value(row(c.args[0]))
                }
            }
        }

        private fun row(id: JsonElement) = JsonObject(mapOf("id" to id))
    }

    private fun stored(id: String, odd: Boolean = false, note: String = "") =
        StoredDocument(id, JsonObject(mapOf("odd" to JsonPrimitive(odd), "note" to JsonPrimitive(note))))
    private val documents = listOf(stored("a"), stored("b", odd = true), stored("c"))
    private fun List<JsonObject?>?.ids() = this?.map { it?.text("id") }

    /** The lists that feed no figure and no check, each through the wrapper its page calls. */
    private val tolerant: Map<String, suspend RulebookEngine.(List<StoredDocument>) -> List<JsonObject>?> = mapOf(
        "jobs" to { parseJobs(it, "projects", ZONE) },
        "tasks" to { parseTasks(it, ZONE) },
        "material lines" to { parseMaterialLines(it, ZONE) },
        "material send records" to { parseMaterialSendRecords(it, ZONE) },
        "material catalogue" to { parseMaterialCatalogue(it) },
        "wholesalers" to { parseWholesalers(it) },
        "site audits" to { parseSiteAudits(it, ZONE) },
        "personal site audits" to { parsePersonalSiteAudits(it, ZONE) },
        "variations on the page" to { parseVariationDocuments(it, leaveOutOdd = true) },
        "clients" to { parseClients(it) },
        "notifications" to { parseNotifications(it, ZONE, "org") },
    )

    /** The lists that feed pay, overtime, a clash, a balance or another check. */
    private val strict: Map<String, suspend RulebookEngine.(List<StoredDocument>) -> List<JsonObject>?> = mapOf(
        "pay-rate history" to { parsePayRateHistoryDocuments(it, ZONE) },
        "pay profiles" to { parsePayProfiles(it) },
        "labour bookings" to { parseBookings(it, ZONE) },
        "manager bookings" to { parseManagerSiteBookings(it, ZONE) },
        "sub contractor bookings" to { parseSubcontractorBookings(it, ZONE) },
        "leave" to { parseHolidays(it, ZONE) },
        "leave adjustments" to { parseAnnualLeaveAdjustments(it) },
        "price work" to { parsePayeClaims("priceWork", it, ZONE, "org") },
        "expenses" to { parsePayeClaims("expense", it, ZONE, "org") },
        "claim reviews" to { parsePayeClaimReviews(it) },
        "claim reports" to { parsePayeClaimReports(it) },
        "overtime requests" to { parseOvertimeRequests(it) },
        "overtime reviews" to { parseOvertimeReviews(it) },
        "overtime reports" to { parseOvertimeReports(it) },
        "pay run sheets" to { parsePayrunSnapshotSheets(it, ZONE) },
        "operatives" to { parseOperatives(it, ZONE) },
        "managers" to { parseManagers(it) },
        "sub contractors" to { parseSubcontractors(it) },
        "former people" to { parseFormerPeople(it) },
        "variations a number is checked against" to { parseVariationDocuments(it) },
    )

    @Test fun aListThatFeedsNoFigureKeepsEveryOtherRecord() = runBlocking {
        for ((name, read) in tolerant) assertEquals(name, listOf("a", "c"), Engine().read(documents).ids())
    }

    /** Every record failed: that is a list that was not read, never an empty page. */
    @Test fun aListOfWhichNothingWasReadIsNoList() = runBlocking {
        for ((name, read) in tolerant) assertNull(name, Engine().read(listOf(documents[1])))
        assertNull(Engine().parseQualificationDocuments(listOf(documents[1])))
        assertNull(Engine().parseDeadlineItems(listOf(documents[1].data), "job", ZONE))
    }

    @Test fun aListThatFeedsAFigureIsNotReadWithOneOddRecordInIt() = runBlocking {
        for ((name, read) in strict) assertNull(name, Engine().read(documents))
        assertNull("people", Engine().parseUsers(documents, null, ZONE))
        assertEquals(listOf("a", "c"), Engine().parsePayRateHistoryDocuments(listOf(documents[0], documents[2]), ZONE).ids())
    }

    @Test fun qualificationsAndDeadlinesKeepEveryOtherRow() = runBlocking {
        assertEquals(listOf("a", null, "c"), Engine().parseQualificationDocuments(documents).ids())
        val items = listOf("a" to false, "b" to true, "c" to false).map { (id, odd) -> JsonObject(mapOf("id" to JsonPrimitive(id), "odd" to JsonPrimitive(odd))) }
        assertEquals(listOf("a", "c"), Engine().parseDeadlineItems(items, "job", ZONE)?.map { it.item }.ids())
    }

    /** Never a short list for the engine's own fault: the page says "Couldn't load the rules". */
    @Test fun anEngineThatGivesNoAnswerIsStillNoList() = runBlocking {
        assertNull(Engine(down = true).readEach("parseTaskDocument", documents, leaveOutOdd = true))
        assertNull(Engine(down = true).parseQualificationDocuments(documents))
    }

    /** Records with a signature or a long note each: fewer to a trip, in order, none lost; one too big for a trip goes alone. */
    @Test fun largeRecordsGoInSmallerTrips() = runBlocking {
        val engine = Engine()
        val large = (0 until 50).map { stored("r$it", note = "x".repeat(150_000)) } + stored("huge", note = "x".repeat(CHARS_PER_TRIP + 1)) + stored("last")
        assertEquals(large.map { it.id }, engine.readEach("parseTaskDocument", large).ids())
        assertTrue(engine.trips.filter { it.size > 1 }.all { trip -> trip.sumOf { it.args.toString().length } <= CHARS_PER_TRIP })
        assertEquals(listOf(13, 13, 13, 11, 1, 1), engine.trips.map { it.size })
    }

    private companion object {
        const val ZONE = "Europe/London"
    }
}
