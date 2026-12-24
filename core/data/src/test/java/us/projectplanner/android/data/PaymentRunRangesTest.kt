package us.projectplanner.android.data

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine

/**
 * Which payment runs the Organisation settings hub lists (parity A70): those the rulebook has words for. The canned
 * `monthDayOrdinal` is blank for the days it is given as [blank]; the real one is tested on the emulator (`OrganisationSettingsRulesTest`).
 */
class PaymentRunRangesTest {
    private fun engine(vararg blank: String): CannedEngine {
        val words: Map<String, (JsonArray) -> JsonElement> =
            mapOf("monthDayOrdinal" to { a -> JsonPrimitive((a[0] as JsonPrimitive).content.let { if (it in blank) "" else "day $it" }) })
        return CannedEngine(words)
    }

    private fun invoicing(ranges: String) = Json.parseToJsonElement("""{"paymentRunDateRanges":$ranges}""").jsonObject

    @Test fun aRunIsListedWhenTheRulebookHasWordsForBothItsDays() = runTest {
        val stored = invoicing("""[{"startDay":1,"endDay":15},{"startDay":0,"endDay":0},{"startDay":16,"endDay":0},{"startDay":0,"endDay":31}]""")
        val runs = engine("0").paymentRunRanges(stored)!!
        assertEquals(listOf(1 to 15, 0 to 0, 16 to 0, 0 to 31), runs.map { it.days })
        assertEquals(listOf("day 1 – day 15", " – ", "day 16 – ", " – day 31"), runs.map { it.words })
        assertEquals(listOf(true, false, false, false), runs.map { it.hasDays })
    }

    /** The rulebook's words decide, not the number. */
    @Test fun aDayTheRulebookHasNoWordsForIsNotListed() = runTest {
        assertEquals(listOf(false), engine("40").paymentRunRanges(invoicing("""[{"startDay":1,"endDay":40}]"""))!!.map { it.hasDays })
        assertEquals(listOf(true), engine().paymentRunRanges(invoicing("""[{"startDay":0,"endDay":5}]"""))!!.map { it.hasDays })
    }

    @Test fun withoutAnAnswerThereAreNoRuns() = runTest {
        assertNull(CannedEngine(emptyMap()).paymentRunRanges(invoicing("""[{"startDay":1,"endDay":15}]""")))
        assertNull(engine().paymentRunRanges(invoicing("null")))
        assertNull(engine().paymentRunRanges(invoicing("""[{"startDay":1}]""")))
    }
}
