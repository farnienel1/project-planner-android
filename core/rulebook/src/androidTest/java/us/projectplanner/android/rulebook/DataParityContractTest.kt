package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant

/**
 * The data check's wrappers (`DataHealthRules.kt`, wave 6 slice 2, parity A25) against the packed rulebook: each gives
 * what the script gives. iOS twin: `Rulebook+DataParity.swift` (`CanonicalBusinessEngine.dataParityChecks`,
 * `dataParityCheckDue`, `dataParityCheck`, `dataParityConfirm`, `dataParityLogEntry`, `dataParityLogAppend`,
 * `dataParitySumCounts`, `dataParityConfirmDelayMs`, `dataParityMinIntervalMs`).
 */
@RunWith(AndroidJUnit4::class)
class DataParityContractTest {
    private val engine get() = TestEngine.engine

    private suspend fun raw(function: String, vararg args: kotlinx.serialization.json.JsonElement) =
        (engine.call(function, JsonArray(args.toList())) as RuleAnswer.Value).json

    @Test fun checksAndConstantsAreTheScripts() = runTest {
        val checks = engine.dataParityChecks()
        assertNotNull(checks)
        assertEquals(
            listOf("projects", "smallWorks", "users", "operatives", "managers", "clients", "bookings", "managerSiteBookings", "holidayBookings", "tasks"),
            checks!!.map { it.key },
        )
        // The ledger records each list under its collection; the check reads it back by this column.
        assertEquals(checks.map { it.key }, checks.map { it.collection })
        assertEquals("users", checks.single { it.key == "users" }.scope)
        assertEquals(listOf("bookings", "managerSiteBookings"), checks.filter { it.windowed }.map { it.key })
        assertEquals(checks[0], engine.dataParityCheckDefinition("projects")!!.value)
        assertNull(engine.dataParityCheckDefinition("nope")!!.value)
        assertEquals(listOf("open", "foreground", "timer", "manual"), engine.dataParityTriggers())
        val reasons = engine.dataParitySkipReasons()!!
        assertTrue(reasons.keys.containsAll(listOf("notListening", "documentReads", "serverCountUnavailable", "pendingWrites", "awaitingServerSnapshot")))
        assertEquals(600_000L, engine.dataParityMinIntervalMs())
        assertEquals(5_000L, engine.dataParityConfirmDelayMs())
        assertEquals(20L, engine.dataParityLogLimit())
    }

    @Test fun dueIsTheScriptsAnswer() = runTest {
        assertEquals(false, engine.dataParityCheckDue("manual", null, 1_000, online = false))
        assertEquals(true, engine.dataParityCheckDue("manual", 1_000, 1_001, online = true))
        assertEquals(true, engine.dataParityCheckDue("open", null, 1_000, online = true))
        assertEquals(false, engine.dataParityCheckDue("timer", 1_000, 1_000 + 599_999, online = true))
        assertEquals(true, engine.dataParityCheckDue("timer", 1_000, 1_000 + 600_000, online = true))
        assertEquals(false, engine.dataParityCheckDue("somethingElse", null, 1_000, online = true))
    }

    @Test fun checkConfirmAndLogAreTheScripts() = runTest {
        val lists = listOf(
            DataParityListInput("projects", serverCount = 3, localIds = listOf("a", "b"), readerDroppedCount = 1),
            DataParityListInput("operatives", serverCount = 4, localIds = listOf("x", "y", "y")),
            DataParityListInput("clients", skipped = "notListening"),
            DataParityListInput("tasks", serverCount = null, localIds = emptyList()),
        )
        val first = engine.dataParityCheck(lists)!!
        assertEquals(raw("dataParityCheck", JsonObject(mapOf("lists" to JsonArray(lists.map { it.json })))), first.raw)
        assertFalse(first.ok)
        assertEquals(listOf("operatives"), first.reloadKeys)
        assertEquals(listOf("projects", "operatives"), first.checkedKeys)

        // The second look finds it again: confirmed, so the list is reloaded.
        val again = engine.dataParityCheck(listOf(DataParityListInput("operatives", serverCount = 4, localIds = listOf("x"))))!!
        val confirmed = engine.dataParityConfirm(first, again)!!
        assertEquals(raw("dataParityConfirm", JsonObject(mapOf("first" to first.raw, "confirm" to again.raw))), confirmed.raw)
        assertEquals(listOf("operatives"), confirmed.reloadKeys)
        // A second look that matches: nothing is reloaded.
        val matched = engine.dataParityCheck(listOf(DataParityListInput("operatives", serverCount = 4, localIds = listOf("a", "b", "c", "d"))))!!
        assertEquals(emptyList<String>(), engine.dataParityConfirm(first, matched)!!.reloadKeys)
        // No second look: nothing is confirmed.
        assertEquals(emptyList<String>(), engine.dataParityConfirm(first, null)!!.reloadKeys)

        // After the reload the list matches: healed.
        val recheck = engine.dataParityCheck(listOf(DataParityListInput("operatives", serverCount = 4, localIds = listOf("a", "b", "c", "d"))))!!
        val at = Instant.parse("2026-07-08T13:05:00Z").toEpochMilli()
        val entry = engine.dataParityLogEntry(at, "manual", confirmed, recheck)!!
        val mismatch = (entry["mismatches"] as JsonArray).single() as JsonObject
        assertEquals(JsonPrimitive(true), mismatch["healed"])
        assertEquals(JsonPrimitive(true), entry["ok"])
        assertEquals(
            "Data check: 1 list was reloaded and now match (checked 14:05)",
            engine.dataParitySummary(entry, "Europe/London")!!.title,
        )
        val log = engine.dataParityLogAppend(List(20) { JsonObject(mapOf("atMs" to JsonPrimitive(it))) }, entry)!!
        assertEquals(20, log.size)
        assertEquals(entry, log.last())
    }

    @Test fun sumCountsAndPlaceholderAreTheScripts() = runTest {
        assertEquals(7L, engine.dataParitySumCounts(listOf(3L, 4L)))
        assertNull(engine.dataParitySumCounts(listOf(3L, null)))
        assertEquals(0L, engine.dataParitySumCounts(emptyList()))
        assertEquals(listOf(true, false), engine.isLegacyPlaceholderDocumentIds(listOf("INITIAL-PLACEHOLDER", "job-1")))
    }
}
