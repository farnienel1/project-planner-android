package us.projectplanner.android.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.rulebook.EngineState
import us.projectplanner.android.rulebook.RuleAnswer
import us.projectplanner.android.rulebook.RuleCall
import us.projectplanner.android.rulebook.RulebookEngine
import us.projectplanner.android.rulebook.StoredDocument

/**
 * RULEBOOK §27 "Cache snapshots", known issue #85: [LiveSnapshotMerge] against every branch of iOS `LiveSnapshotMerge`
 * (Project Planner/Core/OrgLiveListeners.swift) and `DataParityListenerLedger.merge`, with the line each test covers.
 */
class LiveSnapshotMergeTest {
    /** A row with an id and a version, so "updated" can be told from "kept". */
    private data class Row(val id: String, val v: Int = 0)

    private fun rows(vararg ids: String, v: Int = 0) = ids.map { Row(it, v) }

    private fun apply(existing: List<Row>, incoming: List<Row>, fromCache: Boolean, rowCount: Int? = null) =
        LiveSnapshotMerge.apply(existing, incoming, fromCache, Row::id, rowCount)

    // MARK: apply, :156 — a server snapshot is the collection

    @Test fun serverSnapshotReplacesEvenWhenShorter() {
        assertEquals(rows("a"), apply(rows("a", "b", "c"), rows("a"), fromCache = false))
    }

    @Test fun serverSnapshotMayEmptyTheList() {
        assertEquals(emptyList<Row>(), apply(rows("a", "b"), emptyList(), fromCache = false))
    }

    // MARK: apply, :157 — a cache snapshot never empties a list held

    @Test fun emptyCacheSnapshotKeepsTheListHeld() {
        assertNull(apply(rows("a", "b"), emptyList(), fromCache = true))
    }

    @Test fun emptyCacheSnapshotOfAnEmptyListIsEmpty() {
        assertEquals(emptyList<Row>(), apply(emptyList(), emptyList(), fromCache = true))
    }

    // MARK: apply, :158 — a cache snapshot as long as the list, or longer, replaces it (iOS and web alike)

    @Test fun cacheSnapshotAsLongReplaces() {
        assertEquals(rows("a", "x"), apply(rows("a", "b"), rows("a", "x"), fromCache = true))
    }

    @Test fun longerCacheSnapshotReplaces() {
        assertEquals(rows("c", "a", "b"), apply(rows("a", "b"), rows("c", "a", "b"), fromCache = true))
    }

    @Test fun firstCacheSnapshotIsTakenAsItIs() {
        assertEquals(rows("a"), apply(emptyList(), rows("a"), fromCache = true))
    }

    // MARK: apply, :159-167 — a shorter cache snapshot only adds and updates

    @Test fun shorterCacheSnapshotKeepsEveryHeldRowAndUpdatesTheOnesItHas() {
        val merged = apply(rows("a", "b", "c"), listOf(Row("b", 2)), fromCache = true)
        assertEquals(listOf(Row("a"), Row("b", 2), Row("c")), merged)
    }

    @Test fun shorterCacheSnapshotAddsItsNewRowsAfterTheHeldOnes() {
        val merged = apply(rows("a", "b", "c"), listOf(Row("d", 1), Row("a", 1)), fromCache = true)
        assertEquals(listOf(Row("a", 1), Row("b"), Row("c"), Row("d", 1)), merged)
    }

    @Test fun heldDuplicatesKeepTheirFirstCopyAndAppearOnce() {
        // :159 `uniquingKeysWith: { first, _ in first }`, :162 each id once in held order.
        val merged = apply(listOf(Row("a", 1), Row("b"), Row("a", 2), Row("c")), rows("c", v = 3), fromCache = true)
        assertEquals(listOf(Row("a", 1), Row("b"), Row("c", 3)), merged)
    }

    @Test fun incomingDuplicatesTakeTheLastCopy() {
        // :163-166: each incoming row overwrites byId in turn.
        val merged = apply(rows("a", "b", "c", "d"), listOf(Row("e", 1), Row("e", 2)), fromCache = true)
        assertEquals(listOf(Row("a"), Row("b"), Row("c"), Row("d"), Row("e", 2)), merged)
    }

    @Test fun idsThatDifferOnlyInCaseAreTwoRows() {
        // Stored document ids keep their case (the ledger's `merge` on stored ids).
        val merged = apply(rows("F6-ab", "F6-AB", "x"), rows("f6-ab"), fromCache = true)
        assertEquals(rows("F6-ab", "F6-AB", "x", "f6-ab"), merged)
    }

    // MARK: apply, :147-155 with refusesUnreadSnapshot :181, :190 — a reader that made nothing of a snapshot

    @Test fun unreadServerSnapshotKeepsTheListHeld() {
        assertNull(apply(rows("a"), emptyList(), fromCache = false, rowCount = 2))
    }

    @Test fun unreadCacheSnapshotKeepsTheListHeld() {
        assertNull(apply(rows("a", "b"), emptyList(), fromCache = true, rowCount = 1))
    }

    @Test fun unreadSnapshotWithNothingHeldIsPublishedEmpty() {
        assertEquals(emptyList<Row>(), apply(emptyList(), emptyList(), fromCache = false, rowCount = 3))
    }

    @Test fun reallyEmptyServerSnapshotStillEmptiesTheList() {
        assertEquals(emptyList<Row>(), apply(rows("a"), emptyList(), fromCache = false, rowCount = 0))
    }

    @Test fun readerThatMadeSomeRecordsIsNotARefusal() {
        assertEquals(rows("b"), apply(rows("a", "c"), rows("b"), fromCache = false, rowCount = 5))
    }

    @Test fun noRowCountSkipsTheReaderCheck() {
        // Swift `rowCount: Int? = nil`: a server snapshot with nothing is the collection.
        assertEquals(emptyList<Row>(), apply(rows("a"), emptyList(), fromCache = false, rowCount = null))
    }

    @Test fun refusesUnreadSnapshotBranches() {
        assertTrue(LiveSnapshotMerge.refusesUnreadSnapshot(rowCount = 1, parsedCount = 0, existingCount = 1))
        assertFalse("nothing held", LiveSnapshotMerge.refusesUnreadSnapshot(rowCount = 1, parsedCount = 0, existingCount = 0))
        assertFalse("no documents", LiveSnapshotMerge.refusesUnreadSnapshot(rowCount = 0, parsedCount = 0, existingCount = 4))
        assertFalse("some read", LiveSnapshotMerge.refusesUnreadSnapshot(rowCount = 3, parsedCount = 1, existingCount = 4))
    }

    // MARK: readableRowCount, :216-220 — the placeholder job document is not readable; no answer counts every row

    private class PlaceholderEngine(private val answers: Boolean) : RulebookEngine {
        override val state: StateFlow<EngineState> = MutableStateFlow(EngineState.Starting)
        override suspend fun start() = Unit
        override suspend fun call(function: String, args: JsonArray, memo: Boolean): RuleAnswer = batch(listOf(RuleCall(function, args))).single()
        override suspend fun batch(calls: List<RuleCall>): List<RuleAnswer> = calls.map { c ->
            if (answers && c.function == "isLegacyPlaceholderDocumentId") {
                RuleAnswer.Value(JsonPrimitive((c.args[0] as JsonPrimitive).content == "INITIAL-PLACEHOLDER"))
            } else {
                RuleAnswer.NoAnswer("not canned: ${c.function}")
            }
        }
    }

    @Test fun readableRowCountLeavesOutThePlaceholderJob() = runTest {
        assertEquals(2, LiveSnapshotMerge.readableRowCount(PlaceholderEngine(true), listOf("a", "INITIAL-PLACEHOLDER", "b")))
        assertEquals(0, LiveSnapshotMerge.readableRowCount(PlaceholderEngine(true), listOf("INITIAL-PLACEHOLDER")))
        assertEquals(0, LiveSnapshotMerge.readableRowCount(PlaceholderEngine(true), emptyList()))
    }

    @Test fun readableRowCountWithoutARulebookAnswerCountsEveryRow() = runTest {
        assertEquals(2, LiveSnapshotMerge.readableRowCount(PlaceholderEngine(false), listOf("a", "INITIAL-PLACEHOLDER")))
    }

    // MARK: readLive — the refusal as OrganizationData's readers apply it

    private fun doc(id: String) = StoredDocument(id, JsonObject(emptyMap()))

    private fun snapshot(vararg ids: String) = PlannedRows(ids.map(::doc), fromCache = false, failedSources = 0)

    /** A reader stand-in: keeps every document whose id does not start with "bad"; "rules-down" has no answer. */
    private suspend fun reader(docs: List<StoredDocument>): List<JsonObject>? {
        if (docs.any { it.id == "rules-down" }) return null
        return docs.filterNot { it.id.startsWith("bad") }.map { JsonObject(mapOf<String, JsonElement>("id" to JsonPrimitive(it.id))) }
    }

    private fun ids(live: Live) = (live as? Live.Rows)?.items?.map { (it["id"] as JsonPrimitive).content }

    private suspend fun run(refuse: Boolean, vararg snapshots: PlannedRows): List<List<String>?> =
        flowOf(*snapshots)
            .readLive(refuse, rowCount = { it.size }, parse = ::reader) { rows, items -> Live.Rows(items, rows.fromCache, rows.failedSources) }
            .toList()
            .map(::ids)

    @Test fun anUnreadSnapshotIsNotPassedOnWhileRowsAreHeld() = runTest {
        assertEquals(listOf(listOf("a"), listOf("c")), run(true, snapshot("a"), snapshot("bad1", "bad2"), snapshot("c")))
    }

    @Test fun anUnreadFirstSnapshotIsPassedOnEmpty() = runTest {
        assertEquals(listOf(emptyList<String>()), run(true, snapshot("bad1")))
    }

    @Test fun aReallyEmptySnapshotEmptiesTheList() = runTest {
        assertEquals(listOf(listOf("a"), emptyList()), run(true, snapshot("a"), snapshot()))
    }

    @Test fun listsIosDoesNotGuardTakeTheEmptyReading() = runTest {
        // Labour and manager site bookings: iOS passes no `rowCount` (BookingStore, ManagerScheduleStore).
        assertEquals(listOf(listOf("a"), emptyList()), run(false, snapshot("a"), snapshot("bad1")))
    }

    @Test fun noRulebookAnswerIsRulesUnavailableAndTheRowsReadBeforeStayHeld() = runTest {
        val out = flowOf(snapshot("a"), snapshot("rules-down"), snapshot("bad1"), snapshot("c"))
            .readLive(true, rowCount = { it.size }, parse = ::reader) { rows, items -> Live.Rows(items, rows.fromCache, rows.failedSources) }
            .toList()
        // The unread snapshot after "Couldn't load the rules" is refused too: never an empty list in its place.
        assertEquals(3, out.size)
        assertEquals(listOf("a"), ids(out[0]))
        assertEquals(Live.RulesUnavailable, out[1])
        assertEquals(listOf("c"), ids(out[2]))
    }
}
