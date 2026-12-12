package us.projectplanner.android.rulebook

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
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
        // The works cards' manager names use the same budget.
        assertEquals(tripSizeCarrying(250_000), managerNamesPerTrip(250_000))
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

    // MARK: - jobVisibleToOperatives

    @Test fun jobVisibilityForManyOperativesCrossesATripWithTheSlimJob() = runBlocking<Unit> {
        val job = JsonObject(mapOf(
            "id" to text("p1"), "name" to text("High St"),
            "hiddenOperativeUserIds" to JsonArray(listOf(text("u7"))),
        ))
        val ids = (0 until 251).map { "u$it" }
        // Canned: the job comes back unless the viewer's one id is u7.
        val engine = TripEngine { c ->
            val viewer = c.args[1] as JsonObject
            val id = ((viewer["ids"] as JsonArray)[0] as JsonPrimitive).content
            JsonArray(if (id == "u7") emptyList() else listOf(c.args[0].let { (it as JsonArray)[0] }))
        }
        assertEquals(ids.map { it != "u7" }, engine.jobVisibleToOperatives(job, ids))
        assertEquals(listOf(250, 1), engine.trips.map { it.size })
        val slim = JsonObject(mapOf("id" to text("p1"), "hiddenOperativeUserIds" to JsonArray(listOf(text("u7")))))
        val last = engine.trips[1].single()
        assertEquals("visibleJobs", last.function)
        assertEquals(JsonArray(listOf(slim)), last.args[0])
        assertEquals(JsonObject(mapOf("deadlineJobIds" to JsonArray(listOf(text("p1"))))), last.args[2])
        assertNull(TripEngine(failAt = 250) { JsonArray(emptyList()) }.jobVisibleToOperatives(job, ids))
        assertNull(TripEngine { JsonNull }.jobVisibleToOperatives(job, ids))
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

    /** The works cards: job-only calls 250 a trip, the manager names as many a trip as the roster allows. */
    @Test fun worksCardsKeepTheRosterBudgetForManagerNames() = runBlocking<Unit> {
        val jobs = (0 until 100).map { JsonObject(mapOf("id" to text("p$it"))) }
        val roster = JsonObject(mapOf("users" to JsonArray(List(1000) { text("x".repeat(248)) }))) // about 250,000 characters
        val answer: (RuleCall) -> JsonElement = { c ->
            when (c.function) {
                "jobWorkStatus" -> text("active")
                "worksCardProgress" -> JsonPrimitive(50)
                "worksCardDeadline" -> JsonObject(mapOf("label" to text("Due"), "tone" to text("green")))
                "jobTypeDisplay" -> JsonObject(mapOf("label" to text("Project"), "swatch" to text("#000")))
                else -> text("manager of " + firstId(c))
            }
        }
        val engine = TripEngine(answer = answer)
        val cards = engine.worksCards(jobs, "2026-12-12T00:00:00Z", "Europe/London", roster)!!
        assertEquals((0 until 100).map { "manager of p$it" }, cards.map { it.manager })
        val perTrip = managerNamesPerTrip(roster.toString().length)
        assertEquals(tripSizeCarrying(roster), perTrip)
        assertEquals(listOf(250, 150) + List(100 / perTrip) { perTrip } + listOfNotNull((100 % perTrip).takeIf { it > 0 }), engine.trips.map { it.size })
        assertTrue(engine.trips.drop(2).flatten().all { it.function == "jobManagerDisplayName" && it.args[1] == roster })
        assertNull(TripEngine(short = 1, answer = answer).worksCards(jobs, "2026-12-12T00:00:00Z", "Europe/London", roster))
        assertNull(TripEngine(failAt = 450, answer = answer).worksCards(jobs, "2026-12-12T00:00:00Z", "Europe/London", roster))
    }
}
