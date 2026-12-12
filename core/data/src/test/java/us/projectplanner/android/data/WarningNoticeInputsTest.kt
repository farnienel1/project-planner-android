package us.projectplanner.android.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * [WarningNoticeInputs] passes the readers' fields as iOS `WarningsComputation.unverifiedRows` / `materialCutOffRows`
 * and web `computeUnverifiedOperativeWarnings` / `computeMissedMaterialOrderWarnings` do. The rows are reader-shaped:
 * what node answered for `parseUserDocument`, `parseOperativeDocument`, `parseMaterialLineDocument` and
 * `parseMaterialSendRecordDocument` (packed rulebook 1.122.2). Node then gave the expected rows for these inputs
 * (`unverifiedOperativeRows`: Ann listed; `materialCutOffWarningRows`: J1 warns until the order record lists M1).
 */
class WarningNoticeInputsTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private val ann = json(
        """{"id":"u1","email":"Ann@X.com","emailKey":"ann@x.com","displayName":"Ann Able","role":"operative","isActive":true,
        "passwordSet":false,"createdAtMs":1796720400000,"ghost":false,"permissions":{"operativeMode":true,"manager":false}}""",
    )
    private val gus = json(
        """{"id":"u2","email":"gus@x.com","role":"operative","isActive":true,"passwordSet":false,"createdAtMs":null,"ghost":true,
        "permissions":{"operativeMode":true}}""",
    )
    private val annRow = json("""{"id":"o1","firstName":"Ann","lastName":"Able","name":"Ann Able","email":"ann@x.com","emailKey":"ann@x.com","isActive":true,"skills":[]}""")
    private val scope = json("""{"kind":"all"}""")

    @Test fun unverifiedPassesTheReadersFieldsAsIosDoes() {
        val input = WarningNoticeInputs.unverified(listOf(annRow), listOf(ann, gus), 1797249600000, "Europe/London", scope)
        val expected = json(
            """{"referenceIso":"2026-12-14T12:00:00Z","timeZone":"Europe/London",
            "operatives":[{"id":"o1","email":"ann@x.com","name":"Ann Able","isActive":true}],
            "people":[
              {"email":"Ann@X.com","isActive":true,"passwordSet":false,"createdAtIso":"2026-12-08T09:00:00Z","isOperativeMode":true,"ghost":false},
              {"email":"gus@x.com","isActive":true,"passwordSet":false,"createdAtIso":"","isOperativeMode":true,"ghost":true}],
            "scope":{"kind":"all"}}""",
        )
        assertEquals(expected, input)
    }

    @Test fun aMissingFieldIsPassedAsNullNeverGuessed() {
        val bare = json("""{"id":"u3"}""")
        val input = WarningNoticeInputs.unverified(listOf(json("""{"id":"o3"}""")), listOf(bare), 0, "Europe/London", null)
        val person = (input["people"] as kotlinx.serialization.json.JsonArray).single().jsonObject
        assertEquals(JsonNull, person["isOperativeMode"])
        assertEquals(JsonNull, person["passwordSet"])
        assertEquals(JsonPrimitive(""), person["createdAtIso"])
        assertEquals(JsonNull, input["scope"])
    }

    private val line = json(
        """{"id":"m1","projectId":"J1","material":"x","dayKey":"2026-12-15","dateMs":1797292800000,"status":"draft","quantity":1}""",
    )
    private val record = json(
        """{"id":"s1","projectId":"J1","requestType":"order","sentAtMs":1796720400000,"recipients":[],
        "lines":[{"materialId":"M1","name":"x","quantity":1,"unit":"Number"}]}""",
    )
    private val clock = json(
        """{"materialOrderCutOff":true,"materialCutOffHour":16,"materialCutOffMinute":0,"materialCutOffOnSaturday":false,"materialCutOffOnSunday":false}""",
    )
    private val job = json("""{"id":"j1","kind":"project","collection":"projects","jobNumber":"C1","siteName":"One","townCity":""}""")

    @Test fun materialCutOffKeysEachLineByTheJobItWasReadFor() {
        val input = WarningNoticeInputs.materialCutOff(
            "Europe/London",
            clock,
            listOf(job),
            listOf(WarningNoticeInputs.MaterialBooking("j1", JsonPrimitive("Confirmed"), "2026-12-15")),
            listOf("j1" to line),
            listOf(record),
            scope,
        )
        val expected = json(
            """{"timeZone":"Europe/London",
            "cutOff":{"materialOrderCutOff":true,"materialCutOffHour":16,"materialCutOffMinute":0,"materialCutOffOnSaturday":false,"materialCutOffOnSunday":false},
            "projects":[{"id":"j1","jobNumber":"C1","siteName":"One"}],
            "bookings":[{"projectId":"j1","status":"Confirmed","dayKey":"2026-12-15"}],
            "materials":[{"id":"m1","projectId":"j1","status":"draft","dayKey":"2026-12-15"}],
            "sendRecords":[{"requestType":"order","lines":[{"materialId":"M1"}]}],
            "scope":{"kind":"all"}}""",
        )
        assertEquals(expected, input)
    }

    @Test fun nowIsAddedAsAnIsoInstant() {
        val input = WarningNoticeInputs.withNow(json("""{"timeZone":"Europe/London"}"""), 1797267600000)
        assertEquals(JsonPrimitive("2026-12-14T17:00:00Z"), input["now"])
        assertEquals(JsonPrimitive("Europe/London"), input["timeZone"])
    }

    @Test fun noJobsMeansEmptyListsNotMissingOnes() {
        val input = WarningNoticeInputs.materialCutOff("Europe/London", null, emptyList(), emptyList(), emptyList(), emptyList(), null)
        assertEquals(json("""{"timeZone":"Europe/London","cutOff":null,"projects":[],"bookings":[],"materials":[],"sendRecords":[],"scope":null}"""), input)
    }
}
