package us.projectplanner.android.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.data.write.FakeSink
import us.projectplanner.android.data.write.FirestoreWriter
import us.projectplanner.android.data.write.PendingWrites
import us.projectplanner.android.data.write.TransactionResult
import us.projectplanner.android.data.write.cannedWriteRules
import us.projectplanner.android.rulebook.LastSeenTimings
import us.projectplanner.android.rulebook.lastSeenTimings

/** iOS `UserStore.recordCurrentUserLastSeenIfDue` + `ContentView`'s `LastSeenHeartbeat` loop; web `recordLastSeenIfDue` (A79). */
class LastSeenHeartbeatTest {
    private val minute = 60_000L

    /** `LAST_SEEN_TIMINGS` as packed: 900 and 120 seconds. */
    private var timings: LastSeenTimings? = LastSeenTimings(intervalMillis = 15 * minute, minGapMillis = 2 * minute)

    @Test fun aSecondBeatWithinTwoMinutesWritesNothing() = runTest {
        var clock = 0L
        val writes = mutableListOf<Pair<String, Long>>()
        val beat = LastSeenHeartbeat({ uid, at -> writes += uid to at }, timings = { timings }, now = { clock })
        beat.recordIfDue("u1")
        clock = 2 * minute - 1
        beat.recordIfDue("u1")
        assertEquals(listOf("u1" to 0L), writes)
        clock = 2 * minute
        beat.recordIfDue(" u1 ")
        assertEquals(listOf("u1" to 0L, "u1" to 2 * minute), writes)
    }

    /** The throttle is per account: switching to another person on the same phone beats for them at once. */
    @Test fun anotherAccountIsNotHeldBackByThePreviousOnesBeat() = runTest {
        var clock = 0L
        val writes = mutableListOf<Pair<String, Long>>()
        val beat = LastSeenHeartbeat({ uid, at -> writes += uid to at }, timings = { timings }, now = { clock })
        beat.recordIfDue("u1")
        clock = minute
        beat.recordIfDue("u2")
        assertEquals(listOf("u1" to 0L, "u2" to minute), writes)
        // Back to u1 a minute later: u2's beat cleared the throttle, so u1 is due again.
        clock = minute + 1
        beat.recordIfDue("u1")
        assertEquals(listOf("u1" to 0L, "u2" to minute, "u1" to minute + 1), writes)
    }

    @Test fun nobodySignedInWritesNothing() = runTest {
        val writes = mutableListOf<String>()
        val beat = LastSeenHeartbeat({ uid, _ -> writes += uid }, timings = { timings })
        beat.recordIfDue(null)
        beat.recordIfDue("  ")
        assertTrue(writes.isEmpty())
    }

    /** As iOS and web, the throttle is set before the write: a failed write also waits, and never stops the app. */
    @Test fun aFailedWriteIsIgnoredAndStillThrottles() = runTest {
        var clock = 0L
        var tries = 0
        val beat = LastSeenHeartbeat({ _, _ -> tries++; error("offline") }, timings = { timings }, now = { clock })
        beat.recordIfDue("u1")
        clock = minute
        beat.recordIfDue("u1")
        assertEquals(1, tries)
    }

    @Test fun aClockSetBackIsDue() = runTest {
        var clock = 10 * minute
        var tries = 0
        val beat = LastSeenHeartbeat({ _, _ -> tries++ }, timings = { timings }, now = { clock })
        beat.recordIfDue("u1")
        clock = minute
        beat.recordIfDue("u1")
        assertEquals(2, tries)
    }

    /** Once on opening, then every 15 minutes while the app stays open; nothing in the background. */
    @Test fun itBeatsOnOpeningAndEveryFifteenMinutesWhileOpen() = runTest(UnconfinedTestDispatcher()) {
        val writes = mutableListOf<Long>()
        val beat = LastSeenHeartbeat({ _, at -> writes += at }, timings = { timings }, now = { testScheduler.currentTime })
        val uid = MutableStateFlow<String?>("u1")
        val open = MutableStateFlow(true)
        val ready = MutableStateFlow(true)
        beat.start(backgroundScope, uid, open, ready)
        testScheduler.runCurrent()
        assertEquals(listOf(0L), writes)

        testScheduler.advanceTimeBy(15 * minute)
        testScheduler.runCurrent()
        assertEquals(listOf(0L, 15 * minute), writes)

        // Left the app: no beat while away.
        open.value = false
        testScheduler.advanceTimeBy(60 * minute)
        testScheduler.runCurrent()
        assertEquals(2, writes.size)

        // Back: one beat at once.
        open.value = true
        testScheduler.runCurrent()
        assertEquals(listOf(0L, 15 * minute, 75 * minute), writes)

        // Back again within 2 minutes: the throttle holds it.
        open.value = false
        testScheduler.advanceTimeBy(minute)
        open.value = true
        testScheduler.runCurrent()
        assertEquals(3, writes.size)

        // Signed out: nothing.
        uid.value = null
        testScheduler.advanceTimeBy(60 * minute)
        testScheduler.runCurrent()
        assertEquals(3, writes.size)
    }

    @Test fun nothingBeatsBeforeTheRulebookRuns() = runTest(UnconfinedTestDispatcher()) {
        val writes = mutableListOf<Long>()
        val beat = LastSeenHeartbeat({ _, at -> writes += at }, timings = { timings }, now = { testScheduler.currentTime })
        val ready = MutableStateFlow(false)
        beat.start(backgroundScope, MutableStateFlow("u1"), MutableStateFlow(true), ready)
        testScheduler.advanceTimeBy(minute)
        testScheduler.runCurrent()
        assertTrue(writes.isEmpty())
        ready.value = true
        testScheduler.runCurrent()
        assertEquals(listOf(minute), writes)
    }

    /** The numbers are the rulebook's: other numbers, other beats; no answer, no beat until the next return to the app. */
    @Test fun howOftenIsTheRulebooks() = runTest(UnconfinedTestDispatcher()) {
        val writes = mutableListOf<Long>()
        val beat = LastSeenHeartbeat({ _, at -> writes += at }, timings = { timings }, now = { testScheduler.currentTime })
        val open = MutableStateFlow(true)
        timings = null
        beat.start(backgroundScope, MutableStateFlow("u1"), open, MutableStateFlow(true))
        testScheduler.advanceTimeBy(60 * minute)
        testScheduler.runCurrent()
        assertTrue(writes.isEmpty())
        open.value = false
        timings = LastSeenTimings(intervalMillis = 5 * minute, minGapMillis = minute)
        open.value = true
        testScheduler.advanceTimeBy(5 * minute)
        testScheduler.runCurrent()
        assertEquals(listOf(60 * minute, 65 * minute), writes)
    }

    @Test fun theTimingsAreReadFromTheRulebooksConstant() = runTest {
        fun engine(answer: String) = CannedEngine(mapOf("LAST_SEEN_TIMINGS" to { _: JsonArray -> Json.parseToJsonElement(answer) }))
        assertEquals(timings, engine("""{"intervalSeconds":900,"minGapSeconds":120}""").lastSeenTimings())
        assertEquals(null, engine("""{"intervalSeconds":900}""").lastSeenTimings())
        assertEquals(null, engine("""{"intervalSeconds":0,"minGapSeconds":120}""").lastSeenTimings())
        assertEquals(null, CannedEngine(emptyMap()).lastSeenTimings())
    }

    // The write itself, through the device-owned entry point.

    private val rules = cannedWriteRules + mapOf(
        "isPushTokenPlaceholderUserId" to { _: JsonArray -> JsonPrimitive(false) },
    )

    private fun writer(sink: FakeSink, signedIn: String? = "u1") =
        FirestoreWriter(CannedEngine(rules), sink, PendingWrites(), waitMillis = 1_000, authUid = { signedIn })

    @Test fun theWriteMergesOnlyLastSeenAtWithMetadata() = runTest {
        val sink = FakeSink()
        sink.docs["users/u1"] = JsonObject(mapOf("firstName" to JsonPrimitive("Ann")))
        assertEquals(TransactionResult.Committed(true), writer(sink).recordLastSeen("u1", 5_000L))
        val (path, fields) = sink.committedMerges.single()
        assertEquals("users/u1", path)
        assertEquals(
            mapOf(
                "lastSeenAt" to "TIMESTAMP(5000)",
                "updatedBy" to "u1",
                "updatedFrom" to "android",
                "updatedAt" to "SERVER_TIME",
            ),
            fields,
        )
    }

    /** A users document that is missing is never made by a heartbeat. */
    @Test fun aMissingUsersDocumentIsNotCreated() = runTest {
        val sink = FakeSink()
        assertEquals(TransactionResult.Committed(false), writer(sink).recordLastSeen("u1", 5_000L))
        assertTrue(sink.committedMerges.isEmpty())
    }

    /** Only the account signed in on this phone: never another person's document. */
    @Test fun anotherAccountIsRefused() = runTest {
        val sink = FakeSink()
        sink.docs["users/u2"] = JsonObject(emptyMap())
        assertEquals(TransactionResult.NotAllowed, writer(sink).recordLastSeen("u2", 5_000L))
        assertTrue(sink.committedMerges.isEmpty())
    }
}
