package us.projectplanner.android.data

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine

/**
 * "Previous rates" on Edit user: each amount is for a day or an hour by its own row, as `parsePayRateHistoryDocuments` reads it
 * (a row with no basis stored is a day rate there; the real reader is asked by `PeopleDataTest` on the emulator).
 */
class PreviousRatesTest {
    private val engine = CannedEngine(mapOf(
        "englishDayKeyText" to { a -> JsonPrimitive("on ${a[0].jsonPrimitive.content}") },
        "formatMoney" to { a -> JsonPrimitive("£${a[0].jsonPrimitive.content}") },
    ))
    private fun row(text: String) = Json.parseToJsonElement(text).jsonObject
    private val rows = listOf(
        row("""{"id":"r0","dayRate":18.5,"payBasis":"hourly","effectiveDayKey":"2026-02-02"}"""),
        row("""{"id":"r1","dayRate":180,"payBasis":"day","effectiveDayKey":"2026-05-11"}"""),
        row("""{"id":"r2","dayRate":null,"cleared":true,"payBasis":null,"effectiveDayKey":"2026-12-01"}"""),
    )

    @Test fun eachAmountIsForADayOrAnHourByItsOwnRow() = runTest {
        assertEquals(
            listOf(PreviousRate("on 2026-12-01", null, hourly = false), PreviousRate("on 2026-05-11", "£180.0", hourly = false), PreviousRate("on 2026-02-02", "£18.5", hourly = true)),
            previousRates(engine, rows, "GBP"),
        )
    }

    @Test fun withoutTheRulebooksWordsThereIsNoList() = runTest {
        assertNull(previousRates(CannedEngine(emptyMap()), rows, "GBP"))
    }
}
