package us.projectplanner.android.rulebook

import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Executors
import kotlin.coroutines.CoroutineContext

/**
 * Known issue #125: the list wrappers that sent a whole list in one engine trip now go through [batchInTrips], in trips
 * of [READ_EACH_PER_TRIP] like [readEach], or fewer per trip when every call carries a large shared argument
 * ([tripSizeCarrying], the roster). Each call is the same JSON as before, the answers keep the list's order across trips,
 * and any missing answer, in any trip, is no list at all. The engine here is canned (it echoes what it was asked); the
 * real answers are checked on the emulator (`ListTripsEngineTest`).
 */
class ListTripsTest {
    /** Records every trip; answers each call with [answer], or no answer for the call at overall position [failAt]. */
    private class TripEngine(
        private val failAt: Int = -1,
        /** Answers this many fewer calls than asked, in every trip (an engine breaking the one-answer-per-call contract). */
        private val short: Int = 0,
        private val answer: (RuleCall) -> JsonElement,
    ) : RulebookEngine {
        val trips = mutableListOf<List<RuleCall>>()
        private var asked = 0
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = batch(listOf(RuleCall(function, args))).single()
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> {
            trips += calls
            return calls.map { c -> if (asked++ == failAt) RuleAnswer.NoAnswer("canned") else RuleAnswer.Value(answer(c)) }.dropLast(short)
        }
    }

    private fun text(s: String) = JsonPrimitive(s)
    private fun obj(vararg pairs: Pair<String, String>) = JsonObject(pairs.associate { (k, v) -> k to JsonPrimitive(v) })
    private fun people(n: Int) = (0 until n).map { obj("id" to "u$it") }
    private fun firstId(c: RuleCall): String = ((c.args[0] as JsonObject)["id"] as JsonPrimitive).content

    // MARK: - The helper

    @Test fun manyCallsGoInTripsOf250InOrder() = runBlocking<Unit> {
        val engine = TripEngine { c -> c.args[0] }
        val calls = (0 until 501).map { RuleCall("f", JsonArray(listOf(JsonPrimitive(it)))) }
        val answers = engine.batchInTrips(calls)
        assertEquals(listOf(250, 250, 1), engine.trips.map { it.size })
        assertEquals(calls, engine.trips.flatten())
        assertEquals((0 until 501).map { RuleAnswer.Value(JsonPrimitive(it)) }, answers)
    }

    @Test fun aSmallerTripSizeIsKeptAndNoCallsIsNoTrip() = runBlocking<Unit> {
        val engine = TripEngine { JsonNull }
        engine.batchInTrips((0 until 7).map { RuleCall("f", JsonArray(emptyList())) }, perTrip = 3)
        assertEquals(listOf(3, 3, 1), engine.trips.map { it.size })
        val idle = TripEngine { JsonNull }
        assertEquals(emptyList<RuleAnswer>(), idle.batchInTrips(emptyList()))
        assertEquals(0, idle.trips.size)
        assertThrows(IllegalArgumentException::class.java) { runBlocking { idle.batchInTrips(listOf(RuleCall("f", JsonArray(emptyList()))), perTrip = 0) } }
    }

    /** A list that counts how often it is walked through. */
    private class Walked(private val rows: List<JsonElement>) : List<JsonElement> by rows {
        var walks = 0
        override fun iterator(): Iterator<JsonElement> {
            walks++
            return rows.iterator()
        }
    }

    /**
     * Known issue #1757: a person's sixty leave records each carry the whole staff list. Failed before: it was walked through once for
     * each record, on the main thread.
     */
    @Test fun anArgumentEveryCallCarriesIsMeasuredOnce() = runBlocking<Unit> {
        val staff = Walked(people(100))
        val all = JsonArray(staff)
        val engine = TripEngine { JsonNull }
        engine.batchInTrips((0 until 60).map { RuleCall("f", JsonArray(listOf(obj("id" to "h$it"), all))) }, perTrip = 9)
        assertEquals("once for all sixty", 1, staff.walks)
        assertEquals(listOf(9, 9, 9, 9, 9, 9, 6), engine.trips.map { it.size })
    }

    /** The same trips as when each call was measured by itself: by the characters of all it carries, the shared argument counted in each. */
    @Test fun aSharedArgumentStillCountsInEveryCall() = runBlocking<Unit> {
        // As it is counted: a text and 3, a list and 2. Each call: its own 1,000, the shared 398,998 and the list, 400,000 in all.
        suspend fun split(own: Int): List<Int> {
            val shared = JsonArray(listOf(text("x".repeat(398_993))))
            val engine = TripEngine { JsonNull }
            engine.batchInTrips((0 until 11).map { RuleCall("f", JsonArray(listOf(text("y".repeat(own - 3)), shared))) })
            return engine.trips.map { it.size }
        }
        assertEquals("five are exactly the most a trip carries", listOf(5, 5, 1), split(own = 1_000))
        assertEquals("one character more, and a trip holds four", listOf(4, 4, 3), split(own = 1_001))
    }

    /** An engine with a thread of its own to measure on, as the real one has. */
    private class Measuring(override val measuresOn: CoroutineContext, private val engine: TripEngine) : RulebookEngine by engine

    /** A list that remembers which threads went through it. */
    private class Threads(private val rows: List<JsonElement>) : List<JsonElement> by rows {
        val names = mutableListOf<String>()
        override fun iterator(): Iterator<JsonElement> {
            names += Thread.currentThread().name.substringBefore(" @")
            return rows.iterator()
        }
    }

    /**
     * Known issue #1761 (3). Failed before: a page that asks from the main thread had the whole roster written out there to size the trips, and gone
     * through once more to fill them.
     */
    @Test fun aLongListIsMeasuredOffThePagesThread() {
        val roster = (0 until 300).map { obj("id" to "u$it", "email" to "person$it@example.test") }
        val here = TripEngine { c -> JsonArray(listOf(text(firstId(c)))) }
        val sets = runBlocking { here.personIdSets(roster, roster) }
        Executors.newSingleThreadExecutor { Thread(it, "measuring") }.asCoroutineDispatcher().use { measuring ->
            val there = TripEngine { c -> JsonArray(listOf(text(firstId(c)))) }
            assertEquals("the same answers", sets, runBlocking { Measuring(measuring, there).personIdSets(roster, roster) })
            assertEquals("in the same trips", here.trips.map { it.size }, there.trips.map { it.size })
            val rows = Threads(roster)
            val all = JsonArray(rows)
            runBlocking { Measuring(measuring, there).batchInTrips(roster.map { RuleCall("f", JsonArray(listOf(it, all))) }, TripSize.carrying(all)) }
            // Once to write it out for the trip's size and once for the most a trip may carry.
            assertEquals(listOf("measuring", "measuring"), rows.names)
        }
    }

    /** A rule that takes one object has the shared list as a field of it. Failed before: it was gone through once for each question. */
    @Test fun aSharedFieldIsMeasuredOnceToo() = runBlocking<Unit> {
        val staff = Walked(people(100))
        val all = JsonArray(staff)
        val engine = TripEngine { JsonNull }
        val calls = (0 until 60).map { RuleCall("f", JsonArray(listOf(JsonObject(mapOf("record" to obj("id" to "h$it"), "staff" to all))))) }
        engine.batchInTrips(calls, perTrip = 9)
        assertEquals("once for all sixty", 1, staff.walks)
        assertEquals(listOf(9, 9, 9, 9, 9, 9, 6), engine.trips.map { it.size })
        // It still counts in every question: five of them are the most a trip carries, as when each was measured by itself.
        suspend fun split(own: Int): List<Int> {
            val shared = JsonArray(listOf(text("x".repeat(398_993))))
            val counted = TripEngine { JsonNull }
            // Each question: the object's 2, "s" and "o" with 5 each, the shared 398,998, its own text and 3, and the arguments' 2.
            counted.batchInTrips((0 until 11).map { RuleCall("f", JsonArray(listOf(JsonObject(mapOf("s" to shared, "o" to text("y".repeat(own))))))) })
            return counted.trips.map { it.size }
        }
        val most = 400_000 - 2 - 5 - 398_998 - 5 - 3 - 2
        assertEquals(listOf(5, 5, 1), split(most))
        assertEquals(listOf(4, 4, 3), split(most + 1))
    }

    /** The timesheet list's trips are sized by its longest input, and the operatives every input carries are gone through once for that. */
    @Test fun theLongestInputSizesTheTripsWithTheListsMeasuredOnce() = runBlocking<Unit> {
        val staff = Walked(people(2_000))
        val all = JsonArray(staff)
        val inputs = (0 until 60).map { JsonObject(mapOf("person" to obj("id" to "u$it", "name" to "n".repeat(it)), "operatives" to all)) }
        val sizes = tripSizeCarrying(inputs.maxOf { it.toString().length })
        assertTrue("several trips", sizes < 60)
        staff.walks = 0
        val engine = TripEngine { JsonObject(emptyMap()) }
        engine.timesheetPayrollLinesEach(inputs)
        assertEquals("once for the size and once to fill the trips", 2, staff.walks)
        assertEquals("as when each was written out", inputs.chunked(sizes).map { it.size }, engine.trips.map { it.size })
    }

    @Test fun aLengthIsThatOfTheTextWithoutWritingIt() {
        val odd = """{"a \"key\"":"line\nbreak \t \\ é 漢 \u0001","none":null,"n":[1,-2.50,1e9,true,"",[],{}],"o":{"x":{"y":[{}]}},"":"€"}"""
        for (json in listOf(odd, "[]", "{}", "null", "\"\"", "[[1],2]", "0.10")) {
            val element = Json.parseToJsonElement(json)
            assertEquals(json, element.toString().length, element.jsonLength())
        }
    }

    // MARK: - One trip for what was asked one at a time (known issues #1720 and #1761)

    /** Each asks what the one-by-one wrapper asks, in trips, and gives the answers in the list's order. */
    @Test fun manyQuestionsInTripsAreTheSingleOnes() = runBlocking<Unit> {
        val many = people(251)
        val shared = obj("shared" to "yes")
        fun echo(c: RuleCall): JsonElement = text(c.toString())
        fun yes(c: RuleCall): JsonElement = JsonPrimitive(c.toString().hashCode() % 2 == 0)
        suspend fun <T> same(answer: (RuleCall) -> JsonElement, one: suspend RulebookEngine.(JsonObject) -> T, each: suspend RulebookEngine.(List<JsonObject>) -> List<T>?) {
            val single = TripEngine(answer = answer)
            val expected = many.map { single.one(it) }
            val engine = TripEngine(answer = answer)
            assertEquals(expected, engine.each(many))
            assertEquals("the same questions", single.trips.flatten(), engine.trips.flatten())
            assertEquals(listOf(250, 1), engine.trips.map { it.size })
            val none = TripEngine(answer = answer)
            assertEquals("nothing to ask", emptyList<T>(), none.each(emptyList()))
            assertEquals(0, none.trips.size)
        }
        same(::echo, { bookingJobId(it) }) { bookingJobIdEach(it) }
        same(::echo, { projectLocalityText(it) }) { projectLocalityTexts(it) }
        same(::echo, { bookingPersonIdForWrite(shared, it.toString()) }) { list -> bookingPersonIdsForWrite(shared, list.map { it.toString() }) }
        same({ c -> JsonArray(listOf(echo(c))) }, { overtimePersonIds(it, listOf(shared), many.take(1)) }) { overtimePersonIdsEach(it, listOf(shared), many.take(1)) }
        same(::yes, { isClashGroupApproved(it, shared) }) { clashGroupsApproved(it, shared) }
        same(::yes, { isClashApproved(it, shared) }) { clashesApproved(it, shared) }
        same(::yes, { canDeleteBooking(shared, it, it.takeIf { row -> row.text("id") != "u3" }, listOf(shared)) }) { list ->
            canDeleteBookings(shared, list.map { it to it.takeIf { row -> row.text("id") != "u3" } }, listOf(shared))
        }
    }

    /** Every question carries the whole approvals, or the whole scope: so many go in a trip as those leave room for. Failed before: 250 went, whatever they carried. */
    @Test fun warningsTripsAreSizedByWhatEveryQuestionCarries() = runBlocking<Unit> {
        val long = JsonObject(mapOf("keys" to JsonArray(List(500) { text("key-$it") })))
        val perTrip = tripSizeCarrying(long)
        assertTrue("several trips", perTrip in 100 until READ_EACH_PER_TRIP)
        val rows = people(251)
        for (each in listOf<suspend (RulebookEngine) -> List<Boolean>?>({ it.isWarningActiveEach(rows, long) }, { it.isWarningRowInScopeEach(long, rows) })) {
            val engine = TripEngine { JsonPrimitive(true) }
            assertEquals(List(251) { true }, each(engine))
            assertEquals(rows.chunked(perTrip).map { it.size }, engine.trips.map { it.size })
            assertNull(each(TripEngine(failAt = 250) { JsonPrimitive(true) }))
        }
    }

    /** One question of many without an answer: no list where a wrong figure or a wrong button would follow, a gap where the page goes on without that one. */
    @Test fun oneMissingAnswerOfMany() = runBlocking<Unit> {
        val many = people(251)
        val shared = obj("shared" to "yes")
        for (at in listOf(0, 250)) {
            val yes = { TripEngine(failAt = at) { JsonPrimitive(true) } }
            val words = { TripEngine(failAt = at) { text("w") } }
            assertNull(yes().clashGroupsApproved(many, shared))
            assertNull(yes().clashesApproved(many, shared))
            assertNull(yes().canDeleteBookings(shared, many.map { it to null }, emptyList()))
            assertNull(TripEngine(failAt = at) { JsonArray(listOf(text("a"))) }.overtimePersonIdsEach(many, many, emptyList()))
            assertNull(words().bookingJobIds(many))
            assertEquals(List(251) { if (it == at) null else Maybe("w") }, words().bookingJobIdEach(many))
            assertEquals(List(251) { if (it == at) null else "w" }, words().projectLocalityTexts(many))
            assertEquals(List(251) { if (it == at) null else "w" }, words().bookingPersonIdsForWrite(shared, many.map { "x" }))
        }
        assertNull("not a yes or no", TripEngine { text("true") }.clashGroupsApproved(many, shared))
        assertEquals("a booking on no job is an answer", listOf(Maybe(null)), TripEngine { JsonNull }.bookingJobIdEach(many.take(1)))
    }

    /** Every booking has its place: one the reader leaves out is null there, and one without an answer is no list, as [parseBookings]. */
    @Test fun bookingsAreReadInTheirPlaces() = runBlocking<Unit> {
        val documents = (0 until 251).map { StoredDocument("b$it", obj("n" to "$it")) }
        val read = { c: RuleCall ->
            val id = (c.args[0] as JsonPrimitive).content
            if (id == "b7") JsonNull else JsonObject(mapOf("ok" to JsonPrimitive(id != "b3"), "booking" to obj("id" to id)))
        }
        for (manager in listOf(false, true)) {
            val single = TripEngine(answer = read)
            val listed = (if (manager) single.parseManagerSiteBookings(documents, "Europe/London") else single.parseBookings(documents, "Europe/London"))!!
            val engine = TripEngine(answer = read)
            val placed = engine.parseBookingsInPlace(documents, manager, "Europe/London")!!
            assertEquals(List(251) { if (it == 3 || it == 7) null else obj("id" to "b$it") }, placed)
            assertEquals(listed, placed.filterNotNull())
            assertEquals("the same questions", single.trips, engine.trips)
            assertNull(TripEngine(failAt = 250, answer = read).parseBookingsInPlace(documents, manager, "Europe/London"))
        }
    }

    /** A trip with fewer answers than calls is no answer for each of its calls, never answers read against the wrong calls. */
    @Test fun aShortTripIsNoAnswerForEachOfItsCalls() = runBlocking<Unit> {
        val answers = TripEngine(short = 1) { JsonPrimitive(1) }.batchInTrips((0 until 3).map { RuleCall("f", JsonArray(emptyList())) })
        assertEquals(3, answers.size)
        assertTrue(answers.all { it is RuleAnswer.NoAnswer })
    }

    @Test fun theTripSizeForASharedArgumentKeepsATripUnderTheLimit() {
        assertEquals(READ_EACH_PER_TRIP, tripSizeCarrying(100))
        assertEquals(READ_EACH_PER_TRIP, tripSizeCarrying(0))
        assertEquals(4, tripSizeCarrying(250_000))
        assertEquals(1, tripSizeCarrying(5_000_000))
        val roster = JsonArray(List(1000) { JsonPrimitive("x".repeat(98)) }) // 100 chars a name plus commas and brackets
        assertEquals(SHARED_ARGUMENT_CHARS_PER_TRIP / roster.toString().length, tripSizeCarrying(roster))
    }

    // MARK: - PayRules `each`

    @Test fun taskViewerRolesCrossATripBoundaryInOrder() = runBlocking<Unit> {
        val engine = TripEngine { c -> JsonObject(mapOf("for" to text(firstId(c)))) }
        val roles = engine.taskViewerRoles(people(251))!!
        assertEquals(listOf(250, 1), engine.trips.map { it.size })
        assertEquals((0 until 251).map { "u$it" }, roles.map { (it["for"] as JsonPrimitive).content })
        // Each call is the single row, as before.
        assertEquals(RuleCall("taskViewerRole", JsonArray(listOf(obj("id" to "u250")))), engine.trips[1].single())
    }

    @Test fun aMissingAnswerInTheSecondTripIsNoList() = runBlocking<Unit> {
        assertNull(TripEngine(failAt = 250) { JsonObject(emptyMap()) }.taskViewerRoles(people(251)))
        assertNull(TripEngine(failAt = 0) { JsonObject(emptyMap()) }.taskViewerRoles(people(251)))
        assertNull(TripEngine(short = 1) { JsonObject(emptyMap()) }.taskViewerRoles(people(251)))
    }

    @Test fun personIdSetsSendTheWholeRosterWithEveryCallInEveryTrip() = runBlocking<Unit> {
        // A roster of about 10 KB: 1,000,000 / 10 KB calls a trip, so 300 people cross several trips.
        val roster = (0 until 300).map { obj("id" to "u$it", "email" to "person$it@example.test") }
        val engine = TripEngine { c -> JsonArray(listOf(text(firstId(c)))) }
        val sets = engine.personIdSets(roster, roster)!!
        val perTrip = tripSizeCarrying(JsonArray(roster))
        assertTrue("several trips", engine.trips.size > 1)
        assertEquals(List(engine.trips.size - 1) { perTrip } + (300 - perTrip * (engine.trips.size - 1)), engine.trips.map { it.size })
        assertTrue(engine.trips.flatten().all { it.args[1] == JsonArray(roster) && it.function == "personIdSet" })
        assertEquals((0 until 300).map { listOf("u$it") }, sets)
    }

    @Test fun lineManagerLabelsKeepOrderAndFailWhole() = runBlocking<Unit> {
        val roster = (0 until 300).map { obj("id" to "u$it", "name" to "Person number $it") }
        val engine = TripEngine { c -> JsonObject(mapOf("label" to text("for " + firstId(c)))) }
        assertEquals((0 until 300).map { "for u$it" }, engine.lineManagerLabels(roster, roster))
        assertTrue(engine.trips.size > 1)
        assertTrue(engine.trips.flatten().all { it.args[1] == JsonArray(roster) })
        assertNull(TripEngine(failAt = 299) { JsonObject(mapOf("label" to text("x"))) }.lineManagerLabels(roster, roster))
    }

    // MARK: - VariationRules `each`

    @Test fun moneyForManyAmountsCrossesATripAndKeepsTheSameArguments() = runBlocking<Unit> {
        val engine = TripEngine { c -> text("£" + (c.args[0] as JsonPrimitive).content) }
        val amounts = (0 until 251).map { it.toDouble() }
        assertEquals(amounts.map { "£$it" }, engine.formatMoneyEach(amounts, "GBP"))
        assertEquals(listOf(250, 1), engine.trips.map { it.size })
        val decimals = JsonObject(mapOf("decimals" to JsonPrimitive(2)))
        assertEquals(RuleCall("formatMoney", JsonArray(listOf(JsonPrimitive(250.0), JsonPrimitive("GBP"), decimals))), engine.trips[1].single())
        assertNull(TripEngine(failAt = 250) { text("£1") }.formatMoneyEach(amounts, "GBP"))
    }

    // MARK: - jobHiddenFromPeople

    @Test fun hiddenFromManyPeopleCrossesATripWithTheStoredList() = runBlocking<Unit> {
        val hidden = JsonArray(listOf(text("u7")))
        val people = (0 until 251).map { listOf("u$it", "u$it-old") }
        // Canned: hidden only when the person's first id is u7.
        val engine = TripEngine { c -> JsonPrimitive(((c.args[1] as JsonArray)[0] as JsonPrimitive).content == "u7") }
        assertEquals(people.map { it[0] == "u7" }, engine.jobHiddenFromPeople(hidden, people))
        assertEquals(listOf(250, 1), engine.trips.map { it.size })
        val last = engine.trips[1].single()
        assertEquals("jobHiddenFromPerson", last.function)
        assertEquals(JsonArray(listOf(hidden, JsonArray(listOf(text("u250"), text("u250-old"))))), last.args)
        assertEquals(emptyList<Boolean>(), TripEngine { JsonNull }.jobHiddenFromPeople(hidden, emptyList()))
        assertNull(TripEngine(failAt = 250) { JsonPrimitive(false) }.jobHiddenFromPeople(hidden, people))
        // Not a true / false answer: no answer.
        assertNull(TripEngine { text("false") }.jobHiddenFromPeople(hidden, people))
    }

    // MARK: - Others moved to trips

    @Test fun theOtherListWrappersCrossATripBoundary() = runBlocking<Unit> {
        val many = people(251)
        suspend fun trips(ask: suspend (RulebookEngine) -> Any?, answer: (RuleCall) -> JsonElement): List<Int> {
            val engine = TripEngine(answer = answer)
            assertTrue(ask(engine) != null)
            return engine.trips.map { it.size }
        }
        val twoTrips = listOf(250, 1)
        assertEquals(twoTrips, trips({ it.userRosterSegments(many) }) { text("active") })
        assertEquals(twoTrips, trips({ it.personDedupeKeys(many) }) { text("k") })
        assertEquals(twoTrips, trips({ it.canEditPayeClaims("u0", many) }) { JsonPrimitive(true) })
        assertEquals(twoTrips, trips({ it.qualificationSearchRecords(many) }) { JsonObject(emptyMap()) })
        assertEquals(twoTrips, trips({ e -> e.parseQualificationDocuments(many.map { StoredDocument("q", it) }) }) { JsonNull })
        assertEquals(twoTrips, trips({ it.catalogueSearchRecords(many) }) { JsonObject(emptyMap()) })
        assertEquals(twoTrips, trips({ it.timesheetSelfSignedAll(many) }) { JsonPrimitive(false) })
        assertEquals(twoTrips, trips({ it.taskAssigneeDisplay(many) }) { JsonObject(mapOf("name" to text("A"), "removed" to JsonPrimitive(false))) })
        assertEquals(twoTrips, trips({ it.personalSiteAuditTitles(many) }) { text("Audit") })
        assertEquals(twoTrips, trips({ it.payrollMultipliedHoursEach(many) }) { JsonNull })
        assertEquals(twoTrips, trips({ it.overtimeChoiceViews(many) }) { JsonObject(emptyMap()) })
        assertEquals(twoTrips, trips({ it.variationTotalsEach(many) }) { JsonObject(emptyMap()) })
        // Three calls a row: 753 calls in trips of 250, and a row's three answers still read together.
        assertEquals(listOf(250, 250, 250, 3), trips({ it.materialTexts(many) }) { text("t") })
        // Every account's call carries every record and the operatives.
        val records = (0 until 400).map { obj("id" to "r$it", "userId" to "u${it % 251}") }
        val engine = TripEngine { JsonArray(emptyList()) }
        assertEquals(251, engine.leaveRecordsForAccounts(records, many, many)!!.size)
        assertEquals(tripSizeCarrying(JsonArray(records), JsonArray(many)), engine.trips.first().size)
        assertTrue(engine.trips.flatten().all { it.args[0] == JsonArray(records) && it.args[2] == JsonArray(many) })
    }

    /**
     * Known issue #1980. Every row of a job's week grid carries the whole staff list. Failed before: all the rows went in one trip, whatever
     * they carried, and past the engine's time limit nobody could be quick added.
     */
    @Test fun quickAddRowsGoInTripsSizedByTheStaffListTheyCarry() = runBlocking<Unit> {
        val staff = JsonArray((0 until 1_000).map { obj("id" to "u$it", "kind" to "operative", "name" to "Person number $it") })
        val rows = (0 until 60).map { JsonObject(mapOf("target" to text("u$it"), "people" to staff)) }
        val perTrip = tripSizeCarrying(rows.maxOf { it.toString().length })
        assertTrue("several trips", perTrip in 1 until 60)
        fun personId(c: RuleCall) = ((c.args[0] as JsonObject)["target"] as JsonPrimitive).content
        // Canned: u59 cannot be quick added, which is an answer.
        val answer: (RuleCall) -> JsonElement = { c ->
            if (personId(c) == "u59") JsonNull
            else JsonObject(mapOf("collection" to text("bookings"), "personId" to text(personId(c)), "showNotes" to JsonPrimitive(false)))
        }
        val engine = TripEngine(answer = answer)
        assertEquals((0 until 59).map { "u$it" } + null, engine.scheduleQuickAddTargets(rows)!!.map { it?.personId })
        assertEquals(rows.chunked(perTrip).map { it.size }, engine.trips.map { it.size })
        assertEquals("the same questions", rows.map { RuleCall("scheduleQuickAddTarget", JsonArray(listOf(it))) }, engine.trips.flatten())
        assertNull(TripEngine(failAt = 59, answer = answer).scheduleQuickAddTargets(rows))
    }

    /** Known issue #1980: a list as long as the company's data. Failed before: each went in one trip. */
    @Test fun emptyDaysHoursAndSuperAdminQuestionsCrossATrip() = runBlocking<Unit> {
        val many = people(251)
        val words = TripEngine { c -> text("empty for " + firstId(c)) }
        assertEquals((0 until 251).map { "empty for u$it" }, words.scheduleEmptyDayLabels(many))
        assertEquals(listOf(250, 1), words.trips.map { it.size })
        assertNull(TripEngine(failAt = 250) { text("x") }.scheduleEmptyDayLabels(many))

        val figures = (0 until 251).map { it.toDouble() }
        val hours = TripEngine { c -> text((c.args[0] as JsonPrimitive).content + "h") }
        assertEquals(figures.map { "${it}h" }, hours.variationHoursTextEach(figures))
        assertEquals(listOf(250, 1), hours.trips.map { it.size })
        assertNull(TripEngine(failAt = 250) { text("x") }.variationHoursTextEach(figures))

        val question = { c: RuleCall -> obj("title" to "for " + firstId(c), "message" to "m", "cancel" to "c", "confirm" to "ok") }
        val asked = TripEngine(answer = question)
        assertEquals((0 until 251).map { "for u$it" }, asked.superAdminChangeQuestions(many, makeAdmin = true)!!.map { it.title })
        assertEquals(listOf(250, 1), asked.trips.map { it.size })
        val makeAdmin = JsonObject(mapOf("makeAdmin" to JsonPrimitive(true)))
        assertEquals(RuleCall("superAdminChangeQuestion", JsonArray(listOf(many[250], makeAdmin))), asked.trips[1].single())
        assertNull(TripEngine(failAt = 250, answer = question).superAdminChangeQuestions(many))
    }

    /** The inbox (every notification of the person): the visibility calls cross trips and the one sort rides last. */
    @Test fun theInboxCrossesATripWithTheSortLast() = runBlocking<Unit> {
        val rows = (0 until 300).map { JsonObject(mapOf("id" to text("n$it"), "userId" to text("u1"), "createdAtMs" to JsonPrimitive(it))) }
        // Canned: every row visible; the "sort" gives the places back newest (largest) first.
        val engine = TripEngine { c -> if (c.sortWith) JsonArray((c.args[0] as JsonArray).reversed()) else JsonPrimitive(true) }
        val sorted = engine.visibleSortedInboxNotifications(rows, listOf("u1"), 0L)!!
        assertEquals(rows.reversed(), sorted)
        assertEquals(listOf(250, 51), engine.trips.map { it.size })
        assertTrue(engine.trips.last().last().sortWith)
        assertEquals(1, engine.trips.flatten().count { it.sortWith })
        assertNull(TripEngine(failAt = 260) { c -> if (c.sortWith) JsonArray((c.args[0] as JsonArray).reversed()) else JsonPrimitive(true) }
            .visibleSortedInboxNotifications(rows, listOf("u1"), 0L))
    }

    // MARK: - The hand-chunked copies now on batchInTrips (after #147)

    private fun ids(n: Int) = (0 until n).map { "id$it" }
    private fun firstText(c: RuleCall): String = (c.args[0] as JsonPrimitive).content

    /** Ids, instants and placeholders: one call per item, same JSON, trips of 250, any missing answer or short trip is no list. */
    @Test fun theOneArgumentListsCrossATripAndFailWhole() = runBlocking<Unit> {
        val many = ids(251)
        val normalized = TripEngine { c -> text(firstText(c).uppercase()) }
        assertEquals(many.map { it.uppercase() }, normalized.normalizeDocumentIds(many))
        assertEquals(listOf(250, 1), normalized.trips.map { it.size })
        assertEquals(RuleCall("normalizeDocumentId", JsonArray(listOf(text("id250")))), normalized.trips[1].single())
        assertNull(TripEngine(failAt = 250) { text("x") }.normalizeDocumentIds(many))
        assertNull(TripEngine(short = 1) { text("x") }.normalizeDocumentIds(many))

        val days = TripEngine { c -> text("day of " + firstText(c)) }
        assertEquals(many.map { "day of $it" }, days.dayKeysInOrganizationZone(many, "Europe/London"))
        assertEquals(listOf(250, 1), days.trips.map { it.size })
        assertEquals(RuleCall("dayKeyInOrganizationZone", JsonArray(listOf(text("id250"), text("Europe/London")))), days.trips[1].single())
        assertNull(TripEngine(failAt = 0) { text("x") }.dayKeysInOrganizationZone(many, "Europe/London"))
        assertNull(TripEngine(short = 1) { text("x") }.dayKeysInOrganizationZone(many, "Europe/London"))

        val placeholders = TripEngine { c -> JsonPrimitive(firstText(c) == "id250") }
        assertEquals(many.map { it == "id250" }, placeholders.isLegacyPlaceholderDocumentIds(many))
        assertEquals(listOf(250, 1), placeholders.trips.map { it.size })
        assertEquals("isLegacyPlaceholderDocumentId", placeholders.trips[1].single().function)
        assertNull(TripEngine(failAt = 250) { JsonPrimitive(true) }.isLegacyPlaceholderDocumentIds(many))
        assertNull(TripEngine(short = 1) { JsonPrimitive(true) }.isLegacyPlaceholderDocumentIds(many))
    }

    @Test fun taskTabKeysCrossATripByTaskId() = runBlocking<Unit> {
        val tasks = people(251)
        val engine = TripEngine { c -> JsonArray(listOf(text("tab of " + firstId(c)))) }
        val tabs = engine.taskTabKeys(tasks, 5L, "Europe/London")!!
        assertEquals(listOf(250, 1), engine.trips.map { it.size })
        assertEquals((0 until 251).associate { "u$it" to listOf("tab of u$it") }, tabs)
        val last = engine.trips[1].single()
        assertEquals(RuleCall("taskTabKeys", JsonArray(listOf(taskRuleRow(tasks[250]), JsonPrimitive(5.0), text("Europe/London")))), last)
        assertNull(TripEngine(failAt = 250) { JsonArray(emptyList()) }.taskTabKeys(tasks, 5L, "Europe/London"))
        // Before, a short trip read past the end of the answers (an exception); now it is no answer.
        assertNull(TripEngine(short = 1) { JsonArray(emptyList()) }.taskTabKeys(tasks, 5L, "Europe/London"))
    }

    @Test fun taskWordsSendSixCallsATaskInTripsOf250AndReadThemTogether() = runBlocking<Unit> {
        val tasks = (0 until 50).map { JsonObject(mapOf("id" to text("t$it"), "status" to text("open"), "priority" to text("high"))) }
        val answer: (RuleCall) -> JsonElement = { c ->
            when (c.function) {
                "taskDueLabel" -> JsonObject(mapOf("label" to text("due " + firstId(c)), "tone" to text("amber"), "overdue" to JsonPrimitive(false)))
                "taskCompleteStep" -> JsonObject(mapOf("total" to JsonPrimitive(3), "done" to JsonPrimitive(1)))
                else -> text(c.function)
            }
        }
        val engine = TripEngine(answer = answer)
        val words = engine.taskWords(tasks, 5L, "Europe/London")!!
        // 300 calls: a task's six may straddle two trips and are still read together.
        assertEquals(listOf(250, 50), engine.trips.map { it.size })
        assertEquals((0 until 50).map { "t$it" }, words.keys.toList())
        assertEquals("due t41", words.getValue("t41").dueLabel)
        assertEquals("taskStatusLabel", words.getValue("t49").statusLabel)
        assertEquals(listOf("taskStatusLabel", "taskStatusTone", "taskPriorityLabel", "taskPriorityTone", "taskDueLabel", "taskCompleteStep"),
            engine.trips.flatten().take(6).map { it.function })
        assertNull(TripEngine(failAt = 299, answer = answer).taskWords(tasks, 5L, "Europe/London"))
        assertNull(TripEngine(short = 1, answer = answer).taskWords(tasks, 5L, "Europe/London"))
    }

    @Test fun deadlinesCrossATripAndAShortTripIsNoList() = runBlocking<Unit> {
        val items = (0 until 251).map { JsonObject(mapOf("id" to text("d$it"), "title" to text("D$it"), "dueMs" to JsonPrimitive(it))) }
        val displays = TripEngine { c -> JsonObject(mapOf("title" to (c.args[0] as JsonObject)["title"]!!)) }
        assertEquals(items.map { it["title"] }, displays.deadlineDisplays(items, 5L, "Europe/London")!!.map { it["title"] })
        assertEquals(listOf(250, 1), displays.trips.map { it.size })
        assertEquals(RuleCall("deadlineDisplay", JsonArray(listOf(deadlineRuleRow(items[250]), JsonPrimitive(5.0), text("Europe/London")))), displays.trips[1].single())
        // Before, a short trip gave a shorter list; now the whole list is no answer.
        assertNull(TripEngine(short = 1) { JsonObject(emptyMap()) }.deadlineDisplays(items, 5L, "Europe/London"))
        assertNull(TripEngine(failAt = 250) { JsonObject(emptyMap()) }.deadlineDisplays(items, 5L, "Europe/London"))

        val notes = TripEngine { text("") }
        assertEquals(List(251) { "" }, notes.deadlineMovedNotes(items, "Europe/London"))
        assertEquals(listOf(250, 1), notes.trips.map { it.size })
        assertEquals(RuleCall("deadlineMovedNote", deadlineMovedNoteArgs(items[250], "Europe/London")), notes.trips[1].single())
        assertNull(TripEngine(short = 1) { text("") }.deadlineMovedNotes(items, "Europe/London"))
    }

    @Test fun accountTypeSyncStatesCrossATripWithTheSameMembersMap() = runBlocking<Unit> {
        val members = mapOf("u0" to "admin", "u250" to "member")
        val engine = TripEngine { JsonObject(mapOf("inSync" to JsonPrimitive(true))) }
        assertEquals(List(251) { AccountTypeSyncState(true, null, null, null) }, engine.accountTypeSyncStates(people(251), "org1", members))
        assertEquals(listOf(250, 1), engine.trips.map { it.size })
        assertEquals(RuleCall("accountTypeSyncState", accountTypeSyncArgs(people(251)[250], "org1", members)), engine.trips[1].single())
        assertNull(TripEngine(short = 1) { JsonObject(mapOf("inSync" to JsonPrimitive(true))) }.accountTypeSyncStates(people(251), "org1", members))
    }

    @Test fun rosterSegmentsAndBadgesKeepTripsOf100() = runBlocking<Unit> {
        val engine = TripEngine { c -> text("seg " + firstId(c)) }
        assertEquals((0 until 201).map { "seg u$it" }, engine.rosterSegments(people(201)))
        assertEquals(listOf(100, 100, 1), engine.trips.map { it.size })
        assertNull(TripEngine(short = 1) { text("x") }.ghostBadgeLabels(people(201)))
        assertNull(TripEngine(failAt = 200) { text("x") }.ghostBadgeLabels(people(201)))
    }

    /** The works cards: up to 250 jobs in one call, the roster once in each, and each call its own trip. */
    @Test fun worksCardsSendTheRosterOnceForUpTo250Jobs() = runBlocking<Unit> {
        val jobs = (0 until 300).map { JsonObject(mapOf("id" to text("p$it"))) }
        val roster = JsonObject(mapOf("users" to JsonArray(List(1000) { text("x".repeat(248)) }))) // about 250,000 characters
        val answer: (RuleCall) -> JsonElement = { c ->
            JsonArray(((c.args[0] as JsonObject)["jobs"] as JsonArray).map { job ->
                JsonObject(mapOf(
                    "status" to text("active"), "progress" to JsonPrimitive(50),
                    "deadline" to JsonObject(mapOf("label" to text("Due"), "tone" to text("green"))),
                    "type" to JsonObject(mapOf("label" to text("Project"), "swatch" to text("#000"))),
                    "managerName" to text("manager of " + ((job as JsonObject)["id"] as JsonPrimitive).content),
                ))
            })
        }
        val engine = TripEngine(answer = answer)
        val cards = engine.worksCards(jobs, "2026-12-12T00:00:00Z", "Europe/London", roster)!!
        assertEquals((0 until 300).map { "manager of p$it" }, cards.map { it.manager })
        assertEquals(listOf(1, 1), engine.trips.map { it.size })
        val asked = engine.trips.flatten().map { it.args[0] as JsonObject }
        assertEquals(listOf(250, 50), asked.map { (it["jobs"] as JsonArray).size })
        assertTrue(engine.trips.flatten().all { it.function == "worksCards" } && asked.all { it["roster"] == roster })
        assertNull(TripEngine(short = 1, answer = answer).worksCards(jobs, "2026-12-12T00:00:00Z", "Europe/London", roster))
        assertNull(TripEngine(failAt = 1, answer = answer).worksCards(jobs, "2026-12-12T00:00:00Z", "Europe/London", roster))
        // Fewer cards than jobs is no list, never cards read against the wrong jobs.
        assertNull(TripEngine { c -> JsonArray((answer(c) as JsonArray).drop(1)) }.worksCards(jobs, "2026-12-12T00:00:00Z", "Europe/London", roster))
    }
}
