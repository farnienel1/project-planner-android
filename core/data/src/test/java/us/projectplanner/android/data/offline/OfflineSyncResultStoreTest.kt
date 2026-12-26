package us.projectplanner.android.data.offline

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine

/** "Not synced" records on this phone (iOS `OfflineSyncResultStore`), with canned rulebook answers. */
class OfflineSyncResultStoreTest {
    private val engine = CannedEngine(cannedBookingRules + mapOf(
        // Echoes the input so the test sees exactly what the rule was given.
        "offlineSyncResultRows" to { a ->
            JsonArray((a[0] as JsonArray).map { r ->
                val o = r.jsonObject
                JsonObject(mapOf(
                    "id" to o["id"]!!,
                    "title" to JsonPrimitive(o.toString()),
                    "detail" to JsonPrimitive("d"),
                    "whenText" to JsonPrimitive(""),
                    "dayKey" to JsonNull,
                    "openDayLabel" to JsonPrimitive("Open day"),
                    "dismissLabel" to JsonPrimitive("Got it"),
                ))
            })
        },
    ))
    private val file = MemoryOutboxFile()
    private val store = OfflineSyncResultStore(engine, file, Dispatchers.Unconfined)

    private fun record(id: String, userId: String = "u1", announced: Boolean = false, live: SyncSummaryBooking? = null, liveRead: Boolean = false) =
        OfflineSyncResultRecord(id, "o1", userId, "delete", "changed", SyncSummaryBooking(dayKey = "2026-11-24"), live = live, liveRead = liveRead, atMs = 7L, announced = announced)

    @Test fun recordsAreKeptAcrossARestart() = runTest {
        store.record(record("a"))
        val again = OfflineSyncResultStore(engine, file, Dispatchers.Unconfined)
        again.load()
        assertEquals(listOf("a"), again.records.value.map { it.id })
    }

    @Test fun anotherAccountsRecordsNeverShow() = runTest {
        store.record(record("mine"))
        store.record(record("theirs", userId = "u2"))
        assertEquals(listOf("mine"), store.visible(store.records.value, "u1").map { it.id })
        assertEquals(listOf("mine"), store.rows(store.records.value, "u1", "Europe/London", "o1")!!.map { it.id })
    }

    /** 1.198.0: each row's own company and its zone go to the rule, with the company that is open. */
    @Test fun aRowOfAnotherCompanyIsGivenAsItsOwn() = runTest {
        store.record(record("here"))
        store.record(record("there").copy(organizationId = "o2", timeZone = "Australia/Sydney"))
        assertEquals(
            listOf("o1" to null, "o2" to JsonPrimitive("Australia/Sydney")),
            store.records.value.map { it.ruleInput() }.map { it.getValue("organizationId").jsonPrimitive.content to it["timeZone"] },
        )
        val rows = OfflineSyncResultStore(CannedEngine(cannedBookingRules), MemoryOutboxFile(), Dispatchers.Unconfined)
            .rows(store.records.value, "u1", "Europe/London", "o1")!!
        assertEquals("only the open company's day can be opened", listOf("2026-11-24", null), rows.map { it.dayKey })
        assertEquals(listOf("Europe/London", "Australia/Sydney"), rows.map { it.whenText })
    }

    /** iOS `ruleInput`: `live` only when it was read; read and gone is null. */
    @Test fun theRuleIsGivenLiveOnlyWhenItWasRead() {
        assertFalse("live" in record("a").ruleInput())
        assertEquals(JsonNull, record("b", liveRead = true).ruleInput()["live"])
        assertEquals(
            JsonObject(mapOf("timeSlot" to JsonPrimitive("AM"))),
            record("c", live = SyncSummaryBooking(timeSlot = "AM"), liveRead = true).ruleInput()["live"],
        )
    }

    @Test fun gotItRemovesTheRowAndTheBannerGoesWithTheLast() = runTest {
        store.record(record("a"))
        store.announceNew("u1") { _, _ -> false }
        assertTrue(store.showsBanner.value)
        store.dismiss("a")
        assertTrue(store.records.value.isEmpty())
        assertFalse(store.showsBanner.value)
    }

    @Test fun oneNotificationForNewRecordsOnly() = runTest {
        val shown = mutableListOf<String>()
        store.record(record("a"))
        store.record(record("b"))
        store.announceNew("u1") { _, body -> shown += body; true }
        store.announceNew("u1") { _, body -> shown += body; true }
        assertEquals(listOf("2 changes from this phone were not saved. Tap to see what happened."), shown)
        assertFalse(store.showsBanner.value)
    }

    @Test fun withoutTheRulebooksTextTheBannerShows() = runTest {
        val bare = OfflineSyncResultStore(CannedEngine(emptyMap()), MemoryOutboxFile(), Dispatchers.Unconfined)
        bare.record(record("a"))
        var asked = false
        bare.announceNew("u1") { _, _ -> asked = true; true }
        assertFalse(asked)
        assertTrue(bare.showsBanner.value)
    }

    @Test fun openingThePageHidesTheBanner() = runTest {
        store.record(record("a"))
        store.announceNew("u1") { _, _ -> false }
        store.markSeen()
        assertFalse(store.showsBanner.value)
        assertEquals(1, store.records.value.size)
    }

    @Test fun anUnreadableFileIsKeptAsideNotLost() = runTest {
        file.text = "{not json"
        store.load()
        assertTrue(store.records.value.isEmpty())
        assertEquals("{not json", file.keptAside)
        assertNull(store.rows(emptyList(), "u1", "Europe/London", "o1")?.firstOrNull())
    }
}
