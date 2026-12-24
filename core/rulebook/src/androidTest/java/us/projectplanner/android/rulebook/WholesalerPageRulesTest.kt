package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/** The Wholesalers page's wrappers (WholesalerPageRules.kt, parity A51) answer from the real packed rulebook (RULEBOOK §28, 1.156.0). */
@RunWith(AndroidJUnit4::class)
class WholesalerPageRulesTest {
    private val engine get() = TestEngine.engine

    private fun obj(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private val bolt = obj("""{"id":"b","name":"Bolt","trade":"Fixings","address":"1 High St, Leeds, LS1 4AB","contacts":[{"name":"Al","email":"al@bolt.test","phone":"07700 900001"}]}""")
    private val acme = obj("""{"id":"a","name":"acme","trade":null,"address":null,"contacts":[]}""")

    private val order = obj(
        """{"id":"o1","requestType":"order","sentAtMs":1796461200000,"materialsDateMs":1796601600000,"deliveryRequiredAtMs":1796716800000,
            "recipients":[{"email":"AL@bolt.test","wholesalerName":null}],
            "lines":[{"name":"Cable","quantity":2},{"name":"Pipe","quantity":1},{"name":"Tape","quantity":3},{"name":"Clip","quantity":9}]}""",
    )
    private val quote = obj("""{"id":"q1","requestType":"quote","sentAtMs":1796500000000,"recipients":[{"email":"x@y.test","wholesalerName":"BOLT"}],"lines":[]}""")
    private val other = obj("""{"id":"z1","requestType":"order","sentAtMs":1796600000000,"recipients":[{"email":"x@y.test","wholesalerName":"CEF"}],"lines":[]}""")

    @Test fun theListIsByNameAndTheSearchFindsTheTownAndTheContact() = runTest {
        suspend fun names(query: String) = engine.wholesalerList(listOf(bolt, acme), query)!!.map { it.text("name") }
        assertEquals(listOf("acme", "Bolt"), names(""))
        assertEquals(listOf("Bolt"), names("leeds"))
        assertEquals(listOf("Bolt"), names("al@BOLT"))
        assertEquals(listOf("Bolt"), names("fixings"))
        assertEquals(emptyList<String>(), names("cef"))
    }

    @Test fun theTownAndTheAddress() = runTest {
        assertEquals(
            listOf(WholesalerPlace("Leeds", "1 High St, Leeds, LS1 4AB"), WholesalerPlace("", "")),
            engine.wholesalerPlaces(listOf("1 High St, Leeds, ls14ab", null)),
        )
        assertEquals(emptyList<WholesalerPlace>(), engine.wholesalerPlaces(emptyList()))
    }

    @Test fun whatWasSentToAWholesaler() = runTest {
        val sent = engine.wholesalerActivity(bolt, listOf(order, quote, other))!!
        assertEquals(WholesalerActivityAnswer(listOf("q1", "o1"), listOf("q1", "o1"), 1, 1796461200000), sent)
        assertNull(engine.wholesalerActivity(acme, listOf(order))!!.lastOrderMs)
    }

    /** Only an order carries its delivery; four lines are three and "+1 more". */
    @Test fun aSendsWords() = runTest {
        val quoteWithDelivery = JsonObject(quote + ("deliveryRequiredAtMs" to order.getValue("deliveryRequiredAtMs")))
        assertEquals(
            listOf(
                WholesalerSendWords("Order · 4 items", "Cable × 2 · Pipe × 1 · Tape × 3 · +1 more", "Tuesday 8 December at 08:00"),
                WholesalerSendWords("Quote · 0 items", "No line items", ""),
                WholesalerSendWords("Order · 0 items", "No line items", ""),
            ),
            engine.wholesalerSendWords(listOf(order, quoteWithDelivery, other), "Europe/London"),
        )
    }

    /** The materials day, else the day it was sent, in the organisation's zone. */
    @Test fun theHistorysFilters() = runTest {
        suspend fun matches(type: String, day: String? = null, query: String = "") =
            engine.wholesalerHistoryMatches(listOf(order, quote), type, day, query, "Europe/London")
        assertEquals(listOf(true, false), matches("order"))
        assertEquals(listOf(false, true), matches("quote"))
        assertEquals(listOf(true, false), matches("order", day = "2026-12-07"))
        assertEquals(listOf(false, false), matches("order", day = "2026-12-05"))
        assertEquals(listOf(false, true), matches("quote", day = "2026-12-05"))
        assertEquals(listOf(true, false), matches("order", query = "cable"))
        assertEquals(listOf(false, false), matches("order", query = "bulb"))
    }
}
