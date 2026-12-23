package us.projectplanner.android.data

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.rulebook.WarningSeverityCounts

/**
 * Warnings' priorities (RULEBOOK §5 "Priorities", 1.137.0, P380) and Home's count (owner report 21 Dec: "the warnings
 * count said 0 when there are many"). The stand-in engine answers with the contract's `warningSeverityCounts` rule call
 * and the rulebook's words; the real engine is checked on the emulator (`WarningSeverityRulesTest`).
 */
class WarningsPrioritiesTest {
    private val legend = "High: operative booking clashes, unbooked labour, and bookings during annual leave (approve clashes for the weekly report) · Medium: manager/admin overlaps and half-day unbooked · Low: materials and qualifications"
    private val emptyTitle = "No active warnings"
    private val emptyText = "High: operative booking clashes and unbooked labour. Medium: manager/admin overlaps (tick for weekly report). Low: materials and qualifications."

    private val clash = ClashCard("b1|b2", "operative", "2026-12-21", "Una", emptyList(), severity = "high")
    private val overlap = ClashCard("mgr-clash-m1", "manager", "2026-12-21", "Max", emptyList(), severity = "medium")
    private val qualification = NoticeRow("qual-op1-cscs", NoticeRow.QUALIFICATION, "2026-12-05", "Qualification expired", "x", severity = "low")

    private fun ready(active: List<WarningRow>, counts: WarningSeverityCounts? = null) =
        WarningsState.Ready(active, emptyList(), null, fromCache = false, failedSources = 0, counts = counts)

    /** The contract's own answer for its `warningSeverityCounts` rule call, in the stand-in. */
    private var countsAsked: JsonArray? = null
    private fun engine(counts: JsonElement? = JsonObject(mapOf("high" to JsonPrimitive(1), "medium" to JsonPrimitive(1), "low" to JsonPrimitive(1), "total" to JsonPrimitive(3)))) =
        CannedEngine(buildMap {
            if (counts != null) put("warningSeverityCounts") { args: JsonArray -> countsAsked = args; counts }
            put("WARNINGS_PRIORITY_LEGEND_TEXT") { _: JsonArray -> JsonPrimitive(legend) }
            put("WARNINGS_EMPTY_TITLE") { _: JsonArray -> JsonPrimitive(emptyTitle) }
            put("WARNINGS_EMPTY_PRIORITY_TEXT") { _: JsonArray -> JsonPrimitive(emptyText) }
        })

    @Test fun theRulebookCountsEveryActiveRowWithItsPriorityAndKey() = runTest {
        val state = WarningsData.withCounts(engine(), ready(listOf(clash, overlap, qualification))) as WarningsState.Ready
        assertEquals(WarningSeverityCounts(high = 1, medium = 1, low = 1, total = 3), state.counts)
        assertEquals(WarningsWords(legend, emptyTitle, emptyText), state.words)
        // Kotlin only passes each row's own `severity` and key; the rule decides what counts.
        fun row(severity: String, key: String) = JsonObject(mapOf("severity" to JsonPrimitive(severity), "resolutionKey" to JsonPrimitive(key)))
        assertEquals(JsonArray(listOf(JsonArray(listOf(row("high", "b1|b2"), row("medium", "mgr-clash-m1"), row("low", "qual-op1-cscs"))))), countsAsked)
    }

    @Test fun aRowWithNoPriorityIsPassedWithoutOne() {
        val plain = WarningsData.severityRows(listOf(qualification.copy(severity = null)))
        assertEquals(JsonNull, plain.single()["severity"])
    }

    @Test fun noAnswerIsCouldNotLoadTheRulesNeverAKotlinCount() = runTest {
        assertEquals(WarningsState.RulesUnavailable("warningSeverityCounts"), WarningsData.withCounts(engine(counts = null), ready(listOf(clash))))
        assertEquals(WarningsState.Loading, WarningsData.withCounts(engine(), WarningsState.Loading))
    }

    /** Review of #331: a missing word keeps the rows and figures; only the words are left off. Failed before: RulesUnavailable. */
    @Test fun missingWordsKeepTheCountsAndRows() = runTest {
        val noLegend = CannedEngine(engine().answers - "WARNINGS_PRIORITY_LEGEND_TEXT")
        val state = WarningsData.withCounts(noLegend, ready(listOf(clash, overlap, qualification))) as WarningsState.Ready
        assertEquals(WarningSeverityCounts(high = 1, medium = 1, low = 1, total = 3), state.counts)
        assertEquals(null, state.words)
        assertEquals(3, state.active.size)
    }

    /** iOS `uniqueActive`: Home's figure is the rulebook's total, so a row repeating a key counts once. Failed before: 2. */
    @Test fun homeCountsTheRulebooksTotalNotTheRowsListed() {
        val twice = ready(listOf(qualification, qualification), WarningSeverityCounts(0, 0, 1, 1))
        assertEquals(HomeWarningsCount.Count(1), homeWarningsCountOf(twice))
    }

    /**
     * Every family is listed since rulebook 1.148.0 (annual leave, P166), so a server's empty list with every check run
     * is a real 0. Before, Home showed "–" for it (known issue #108). A family still loading its leave records or bank
     * holidays gives no figure ("Scanning…", review of #373 L1), whatever the other rows say; one that could not run
     * leaves an empty list unknown ("–").
     */
    @Test fun everyFamilyListedGivesTheRealFigureAndALoadingOneNone() {
        val clear = ready(emptyList(), WarningSeverityCounts(0, 0, 0, 0))
        assertEquals(HomeWarningsCount.Count(0), homeWarningsCountOf(clear))
        assertEquals(HomeWarningsCount.Scanning, homeWarningsCountOf(clear.copy(waiting = listOf(WarningsData.CHECK_ANNUAL_LEAVE))))
        val one = ready(listOf(clash), WarningSeverityCounts(1, 0, 0, 1))
        assertEquals(HomeWarningsCount.Count(1), homeWarningsCountOf(one))
        assertEquals(HomeWarningsCount.Scanning, homeWarningsCountOf(one.copy(waiting = listOf(WarningsData.CHECK_UNBOOKED))))
        assertEquals(HomeWarningsCount.Unavailable, homeWarningsCountOf(clear.copy(skipped = listOf(WarningsData.CHECK_ANNUAL_LEAVE))))
    }
}
