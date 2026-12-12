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
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `visibleSortedInboxNotifications` (known issue #120; iOS `CanonicalBusinessEngine.visibleSortedInboxNotifications`)
 * asks in one engine trip: each row's `inboxNotificationVisibleToUser` call, exactly as the single wrapper sends it, and
 * one sort of `{ createdAt, at }` with the rulebook comparator in the script ([RuleCall.sortWith]). Kotlin only applies
 * the answers, and gives no list when any answer is missing or unreadable. The engine here is canned; the real order is
 * checked on the emulator (`AccountWrappersTest`).
 */
class InboxSortTripTest {
    private class TripEngine(
        private val short: Int = 0,
        private val answer: (RuleCall) -> RuleAnswer,
    ) : RulebookEngine {
        val trips = mutableListOf<List<RuleCall>>()
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer =
            batch(listOf(RuleCall(function, args))).single()
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> {
            trips += calls
            return calls.map(answer).dropLast(short)
        }
    }

    private fun row(id: String, userId: String, createdAtMs: Long?) = JsonObject(mapOf(
        "id" to JsonPrimitive(id),
        "userId" to JsonPrimitive(userId),
        "createdAtMs" to (createdAtMs?.let(::JsonPrimitive) ?: JsonNull),
        "type" to JsonPrimitive("booked_onto_job"),
    ))

    private val rows = listOf(row("a", "sam", 100), row("b", "kim", 300), row("c", "sam", null), row("d", "sam", 200))
    private val ids = listOf("sam")
    private val now = 1_000L

    private fun value(json: JsonElement) = RuleAnswer.Value(json)

    /** Visible unless the row is Kim's; the "sort" answers the canned order [order] (a canned echo, not the rule). */
    private fun canned(order: JsonElement = places(3, 1, 0, 2), visible: (RuleCall) -> RuleAnswer = {
        val owner = ((it.args[0] as JsonObject)["userId"] as JsonPrimitive).content
        value(JsonPrimitive(owner != "kim"))
    }) = TripEngine { call -> if (call.sortWith) value(order) else visible(call) }

    private fun places(vararg at: Int) = JsonArray(at.map { JsonObject(mapOf("at" to JsonPrimitive(it))) })

    @Test fun oneTripKeepsTheVisibleRowsInTheScriptsOrder() = runBlocking<Unit> {
        val engine = canned()
        val sorted = engine.visibleSortedInboxNotifications(rows, ids, now)
        assertEquals(listOf("d", "a", "c"), sorted?.map { (it["id"] as JsonPrimitive).content })
        assertEquals(1, engine.trips.size)
        val trip = engine.trips.single()
        assertEquals(List(4) { "inboxNotificationVisibleToUser" } + "compareInboxNotificationsByCreatedAt", trip.map { it.function })
        assertEquals(listOf(false, false, false, false, true), trip.map { it.sortWith })
    }

    @Test fun eachVisibilityCallIsTheSingleCall() = runBlocking<Unit> {
        val engine = canned(order = places(0))
        engine.inboxNotificationVisibleToUser(rows[0], ids, now)
        engine.visibleSortedInboxNotifications(rows.take(1), ids, now)
        assertEquals(engine.trips[0].single(), engine.trips[1].first())
    }

    @Test fun theSortIsGivenEachRowsTimeAndPlace() = runBlocking<Unit> {
        val engine = canned()
        engine.visibleSortedInboxNotifications(rows, ids, now)
        val sort = engine.trips.single().last()
        assertEquals(
            JsonArray(listOf(JsonArray(listOf(
                JsonObject(mapOf("createdAt" to JsonPrimitive(100), "at" to JsonPrimitive(0))),
                JsonObject(mapOf("createdAt" to JsonPrimitive(300), "at" to JsonPrimitive(1))),
                JsonObject(mapOf("createdAt" to JsonNull, "at" to JsonPrimitive(2))),
                JsonObject(mapOf("createdAt" to JsonPrimitive(200), "at" to JsonPrimitive(3))),
            )))),
            sort.args,
        )
    }

    @Test fun noRowsIsAnEmptyInboxWithoutATrip() = runBlocking<Unit> {
        val engine = canned()
        assertEquals(emptyList<JsonObject>(), engine.visibleSortedInboxNotifications(emptyList(), ids, now))
        assertTrue(engine.trips.isEmpty())
    }

    @Test fun anyMissingOrUnreadableAnswerIsNoList() = runBlocking<Unit> {
        // A visibility call with no answer, or not a yes/no.
        assertNull(canned(visible = { RuleAnswer.NoAnswer("canned") }).visibleSortedInboxNotifications(rows, ids, now))
        assertNull(canned(visible = { value(JsonPrimitive("true")) }).visibleSortedInboxNotifications(rows, ids, now))
        // The sort with no answer (the comparator missing or throwing), or not a list of places.
        assertNull(TripEngine { if (it.sortWith) RuleAnswer.NoAnswer("canned") else value(JsonPrimitive(true)) }
            .visibleSortedInboxNotifications(rows, ids, now))
        assertNull(canned(order = JsonPrimitive("x")).visibleSortedInboxNotifications(rows, ids, now))
        assertNull(canned(order = JsonArray(listOf(JsonPrimitive(0)))).visibleSortedInboxNotifications(rows, ids, now))
        assertNull(canned(order = JsonArray(listOf(JsonObject(mapOf("at" to JsonPrimitive("0")))))).visibleSortedInboxNotifications(rows.take(1), ids, now))
        // Not every row exactly once: a lost row, a repeated row, a place out of range.
        assertNull(canned(order = places(3, 1, 0)).visibleSortedInboxNotifications(rows, ids, now))
        assertNull(canned(order = places(3, 1, 0, 0)).visibleSortedInboxNotifications(rows, ids, now))
        assertNull(canned(order = places(3, 1, 0, 4)).visibleSortedInboxNotifications(rows, ids, now))
        // An engine that answers fewer calls than asked.
        assertNull(TripEngine(short = 1) { value(JsonPrimitive(true)) }.visibleSortedInboxNotifications(rows, ids, now))
    }
}
