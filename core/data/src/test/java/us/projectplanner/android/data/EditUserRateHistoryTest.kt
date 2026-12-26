package us.projectplanner.android.data

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.data.write.CannedEngine
import us.projectplanner.android.rulebook.PlannedQuery

/** Whose pay-rate history Edit user asks for (parity A56), with the rulebook's canned answers; the real ones: `EditUserRateHistoryRulesTest`. */
class EditUserRateHistoryTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private val mia = json("""{"id":"m1","email":"m@x.test"}""")
    private val roster = listOf(mia, json("""{"id":"o1","email":"o@x.test"}"""), json("""{"id":"O2","email":"o@x.test"}"""), json("""{"id":"p1","email":"p@x.test"}"""))
    private val session = Session("m1", "m@x.test", "org1", "Org", "Europe/London", "manager", mia, mia)

    private fun rules(filed: String) = mapOf<String, (JsonArray) -> JsonElement>(
        "canViewPersonPay" to { _ -> JsonPrimitive(true) },
        "personRateHistoryIds" to { _ -> json(filed) },
        // Pay is private: the viewer's own, and those of the people it is asked about.
        "rateHistoryQueryPlan" to { a ->
            JsonObject(mapOf("kind" to JsonPrimitive("people"), "userIds" to JsonArray(listOf(JsonPrimitive("m1")) + a[1].jsonArray.map { it.jsonObject.getValue("id") }), "operativeIds" to JsonArray(emptyList())))
        },
        "PAY_RATE_HISTORY_COLLECTION" to { _ -> JsonPrimitive("payRateHistory") },
    )

    private suspend fun asked(filed: String) =
        rateHistoryPlan(CannedEngine(rules(filed)), session, "o1", Live.Rows(roster, fromCache = false, failedSources = 0), Live.Rows(emptyList(), fromCache = false, failedSources = 0), privatePay = true)!!
            .queries.map { it as PlannedQuery.Where }.map { "${it.collection} ${it.field} ${it.values.single()}" + if (it.skipRefused) ", or refused" else "" }

    /**
     * Known issue #1563: a rate filed under a second account on their email is read too, as on the website, and nobody else's. If
     * the second account's is refused, their own is read all the same.
     */
    @Test fun theHistoryOfEachOfTheirAccountsIsRead() = runTest {
        assertEquals(listOf("payRateHistory userId m1", "payRateHistory userId o1", "payRateHistory userId O2, or refused"), asked("""{"userIds":["o1","o2"],"operativeIds":[]}"""))
        assertEquals("one account", listOf("payRateHistory userId m1", "payRateHistory userId o1"), asked("""{"userIds":["o1"],"operativeIds":[]}"""))
    }
}
